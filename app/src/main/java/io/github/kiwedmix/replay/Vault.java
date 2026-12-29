package io.github.kiwedmix.replay;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.AtomicFile;
import android.util.Base64;
import org.json.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;
import javax.crypto.*;
import javax.crypto.spec.GCMParameterSpec;

/** Provider-scoped API key history, independent of ChatGPT OAuth credentials. */
final class Vault {
    private static final String LEGACY_ALIAS="replay.provider.keys";
    private static final String HISTORY_ALIAS="replay.provider.key.history.v1";
    private static final byte[] AAD="Replay provider API key history v1".getBytes(StandardCharsets.US_ASCII);
    private static final int MAX_FILE=8*1024*1024,MAX_TOKEN=8192;
    // AtomicFile is not a mutual-exclusion primitive. Serialize across Activity/Vault instances.
    private static final Object HISTORY_LOCK=new Object();
    private static final List<String> PROVIDERS=List.of(Models.GROQ,Models.ROUTER,Models.GEMINI,Models.NIM,
            Models.SILICON,Models.DEEPSEEK,Models.KIMI,Models.QWEN);
    private final SharedPreferences prefs;
    private final AtomicFile file;
    private final KeyAccess keys;

    /** Only masked identifiers and stable ordinal labels leave the vault for presentation. */
    record KeyInfo(String id,int number,String masked){}
    record Snapshot(List<KeyInfo> keys,String selectedId,boolean legacyUnavailable){}
    interface KeyAccess { SecretKey history(boolean create)throws Exception; SecretKey legacy()throws Exception; }
    Vault(Context context,SharedPreferences prefs) {
        this(prefs,context.getNoBackupFilesDir(),new KeyAccess(){
            public SecretKey history(boolean create)throws Exception{return androidKey(HISTORY_ALIAS,create);}
            public SecretKey legacy()throws Exception{return androidKey(LEGACY_ALIAS,false);}
        });
    }
    // Offline tests supply independent fixture AES keys; production never uses a software key.
    Vault(SharedPreferences prefs,File noBackupDirectory,KeyAccess keys){
        this.prefs=prefs;this.keys=keys;
        file=new AtomicFile(new File(noBackupDirectory,"replay_provider_key_history_v1"));
    }
    private static SecretKey androidKey(String alias,boolean create)throws Exception{
        KeyStore ks=KeyStore.getInstance("AndroidKeyStore");ks.load(null);
        KeyStore.Entry entry=ks.getEntry(alias,null);
        if(entry instanceof KeyStore.SecretKeyEntry secret)return secret.getSecretKey();
        if(entry!=null||!create)throw new IOException("Protected key unavailable");
        KeyGenerator gen=KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore");
        gen.init(new KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_ENCRYPT|KeyProperties.PURPOSE_DECRYPT)
            .setKeySize(256).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setRandomizedEncryptionRequired(true).build());
        return gen.generateKey();
    }
    private static void provider(String p){if(!PROVIDERS.contains(p))throw new IllegalArgumentException("Invalid provider");}
    /** API credentials travel in an HTTP Authorization header; reject whitespace/control/non-ASCII. */
    static boolean validToken(String token){
        if(token==null||token.isEmpty()||token.length()>MAX_TOKEN)return false;
        for(int i=0;i<token.length();i++){char c=token.charAt(i);if(c<0x21||c>0x7e)return false;}
        return true;
    }
    private static JSONObject fresh()throws JSONException{return new JSONObject().put("version",1).put("providers",new JSONObject());}
    private boolean exists(){return file.getBaseFile().exists()||new File(file.getBaseFile()+".bak").exists();}
    private byte[] decryptHistory()throws Exception{
        byte[] bytes;
        try(FileInputStream in=file.openRead()){bytes=in.readNBytes(MAX_FILE+1);}
        if(bytes.length<30||bytes.length>MAX_FILE||bytes[0]!=1||bytes[1]!=12)throw new IOException("Invalid history");
        Cipher c=Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE,keys.history(false),new GCMParameterSpec(128,bytes,2,12));c.updateAAD(AAD);
        return c.doFinal(bytes,14,bytes.length-14);
    }
    private JSONObject load()throws Exception{
        if(!exists())return fresh();
        byte[] plain=decryptHistory();
        try{
            JSONObject root=new JSONObject(new String(plain,StandardCharsets.UTF_8));validate(root);return root;
        }finally{Arrays.fill(plain,(byte)0);}
    }
    private static void validate(JSONObject root)throws Exception{
        if(root.getInt("version")!=1)throw new IOException("Unknown history version");
        JSONObject ps=root.getJSONObject("providers");
        Iterator<String> providers=ps.keys();
        while(providers.hasNext()){
            String p=providers.next();provider(p);
            JSONObject r=ps.getJSONObject(p);JSONArray entries=r.getJSONArray("entries");
            Set<String> ids=new HashSet<>(),values=new HashSet<>();Set<Integer> numbers=new HashSet<>();int max=0;
            for(int i=0;i<entries.length();i++){
                JSONObject e=entries.getJSONObject(i);
                String id=e.getString("id"),secret=e.getString("secret");int number=e.getInt("number");
                if(id.isBlank()||!ids.add(id)||!validToken(secret)||!values.add(secret)||number<1||!numbers.add(number))
                    throw new IOException("Invalid provider history");
                max=Math.max(max,number);
            }
            String selected=r.getString("selected"),legacy=r.getString("legacy");
            if((!selected.isEmpty()&&!ids.contains(selected))||r.getInt("next")<=max||
                    !List.of("","migrated","unavailable","none").contains(legacy))
                throw new IOException("Invalid provider history selection");
        }
    }
    private void saveState(JSONObject state)throws Exception{
        validate(state);
        byte[] plain=state.toString().getBytes(StandardCharsets.UTF_8);
        try{
            if(plain.length>MAX_FILE-64)throw new IOException("Provider history too large");
            Cipher c=Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE,keys.history(true));c.updateAAD(AAD);
            byte[] iv=c.getIV();if(iv.length!=12)throw new IOException("Invalid nonce");
            byte[] encrypted=c.doFinal(plain);
            FileOutputStream out=null;
            try{
                out=file.startWrite();out.write(1);out.write(iv.length);out.write(iv);out.write(encrypted);
                file.finishWrite(out);out=null;
                // Never remove the old value unless the newly written encrypted bytes have been read back and verified.
                byte[] verified=decryptHistory();
                try{if(!MessageDigest.isEqual(plain,verified))throw new IOException("Provider history save not verified");}
                finally{Arrays.fill(verified,(byte)0);}
            }catch(Exception e){if(out!=null)file.failWrite(out);throw e;}
        }finally{Arrays.fill(plain,(byte)0);}
    }
    private static JSONObject record(JSONObject state,String p,boolean create)throws JSONException{
        JSONObject ps=state.getJSONObject("providers");JSONObject r=ps.optJSONObject(p);
        if(r==null&&create){r=new JSONObject().put("entries",new JSONArray()).put("selected","").put("next",1).put("legacy","").put("legacyDigest","");ps.put(p,r);}
        return r;
    }
    private static JSONObject entry(JSONObject r,String id)throws JSONException{
        if(r==null||id==null||id.isEmpty())return null;
        JSONArray a=r.getJSONArray("entries");for(int i=0;i<a.length();i++){JSONObject e=a.getJSONObject(i);if(id.equals(e.getString("id")))return e;}
        return null;
    }
    private static String add(JSONObject r,String secret)throws JSONException{
        JSONArray a=r.getJSONArray("entries");
        for(int i=0;i<a.length();i++){JSONObject e=a.getJSONObject(i);if(e.getString("secret").equals(secret))return e.getString("id");}
        int number=r.getInt("next");if(number==Integer.MAX_VALUE)throw new IllegalStateException("History ordinal exhausted");
        String id=UUID.randomUUID().toString();
        a.put(new JSONObject().put("id",id).put("number",number).put("secret",secret));r.put("next",number+1);
        return id;
    }
    private String old(String p){return prefs.getString("api."+p,"");}
    private static String digest(String value)throws Exception{
        return Base64.encodeToString(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)),Base64.NO_WRAP);
    }
    private static boolean recognizedPlaintext(String provider,String value){
        // No historical Android build used plaintext; recognize only explicit known provider key shapes
        // in case a pre-release build did. Never mistake an opaque/corrupt encrypted value for a usable key.
        if(value.length()<16||value.length()>MAX_TOKEN||!value.matches("[A-Za-z0-9._-]+"))return false;
        return switch(provider){
            case Models.GROQ -> value.startsWith("gsk_");
            case Models.ROUTER -> value.startsWith("sk-or-");
            case Models.GEMINI -> value.startsWith("AIza")||value.startsWith("AQ.");
            case Models.NIM -> value.startsWith("nvapi-");
            case Models.SILICON,Models.DEEPSEEK,Models.KIMI,Models.QWEN -> value.startsWith("sk-");
            default -> false;
        };
    }
    private String oldSecret(String p,String blob)throws Exception{
        if(recognizedPlaintext(p,blob))return blob;
        String[] parts=blob.split(":",2);if(parts.length!=2)throw new IOException("Legacy key unavailable");
        byte[] iv=Base64.decode(parts[0],Base64.NO_WRAP),ct=Base64.decode(parts[1],Base64.NO_WRAP);
        if(iv.length!=12||ct.length<16)throw new IOException("Legacy key unavailable");
        Cipher c=Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE,keys.legacy(),new GCMParameterSpec(128,iv));c.updateAAD(p.getBytes(StandardCharsets.UTF_8));
        byte[] plain=c.doFinal(ct);
        try{
            String secret=new String(plain,StandardCharsets.UTF_8);
            if(!validToken(secret))throw new IOException("Legacy key unavailable");
            return secret;
        }finally{Arrays.fill(plain,(byte)0);}
    }
    /** Cleanup is independent from history saving; a persisted marker prevents re-import after deletion
     * even if SharedPreferences cleanup fails or a stale legacy field remains. */
    private void cleanup(String p,JSONObject r,String blob)throws Exception{
        if("migrated".equals(r.optString("legacy"))&&!blob.isBlank()&&r.optString("legacyDigest").equals(digest(blob))
                &&blob.equals(old(p)))prefs.edit().remove("api."+p).commit();
    }
    /** Called under this vault's lock. Returns true only when an older value exists but could not be decrypted. */
    private boolean migrate(JSONObject state,String p)throws Exception{
        String blob=old(p);JSONObject r=record(state,p,false);
        if(r!=null&&!r.optString("legacy").isEmpty()){
            cleanup(p,r,blob);return "unavailable".equals(r.optString("legacy"))&&!blob.isBlank();
        }
        if(blob.isBlank())return false;
        String secret;
        try{secret=oldSecret(p,blob);}
        catch(Exception unavailable){return true;}
        if(r==null)r=record(state,p,true);
        String id=add(r,secret);
        if(r.optString("selected").isEmpty())r.put("selected",id);
        r.put("legacy","migrated").put("legacyDigest",digest(blob));
        saveState(state);cleanup(p,r,blob);
        return false;
    }
    synchronized void migrateAll(){
        synchronized(HISTORY_LOCK){
            for(String p:PROVIDERS)try{if(!old(p).isBlank())migrate(load(),p);}catch(Exception unavailable){
                // Preserve the original value untouched. Settings will show the inaccessible state; never log secrets.
            }
        }
    }
    private static String mask(String secret){
        if(secret.length()>=12){
            String tail=secret.substring(secret.length()-4);
            if(tail.matches("[A-Za-z0-9_-]{4}"))return "••••"+tail;
        }
        return "••••";
    }
    synchronized Snapshot snapshot(String p)throws Exception{
        synchronized(HISTORY_LOCK){
            provider(p);JSONObject state=load();boolean unavailable=migrate(state,p);
            JSONObject r=record(state,p,false);if(r==null)return new Snapshot(List.of(),"",unavailable);
            ArrayList<KeyInfo> out=new ArrayList<>();JSONArray a=r.getJSONArray("entries");
            for(int i=0;i<a.length();i++){JSONObject e=a.getJSONObject(i);out.add(new KeyInfo(e.getString("id"),e.getInt("number"),mask(e.getString("secret"))));}
            return new Snapshot(List.copyOf(out),r.getString("selected"),unavailable);
        }
    }
    synchronized void save(String p,String token)throws Exception{
        synchronized(HISTORY_LOCK){
            provider(p);if("".equals(token))return;if(!validToken(token))throw new IOException("Invalid key input");
            JSONObject state=load();boolean inaccessible=migrate(state,p);
            JSONObject r=record(state,p,true);
            if(r.optString("legacy").isEmpty()){
                String blob=old(p);
                r.put("legacy",inaccessible?"unavailable":"none").put("legacyDigest",blob.isBlank()?"":digest(blob));
            }
            // A newly entered key is selected deliberately. Identical keys reuse their original entry.
            r.put("selected",add(r,token));saveState(state);
        }
    }
    synchronized void select(String p,String id)throws Exception{
        synchronized(HISTORY_LOCK){
            provider(p);JSONObject state=load();migrate(state,p);JSONObject r=record(state,p,false);
            if(r==null&&id.isEmpty())return;
            if(!id.isEmpty()&&entry(r,id)==null)throw new IOException("Unknown saved key");
            if(id.equals(r.getString("selected")))return;
            r.put("selected",id);saveState(state);
        }
    }
    synchronized String key(String p,String id)throws Exception{
        synchronized(HISTORY_LOCK){
            provider(p);JSONObject state=load();migrate(state,p);
            if(id==null||id.isEmpty())return "";
            JSONObject e=entry(record(state,p,false),id);
            if(e==null)throw new IOException("Unknown saved key");return e.getString("secret");
        }
    }
    synchronized String read(String p)throws Exception{
        synchronized(HISTORY_LOCK){
            provider(p);JSONObject state=load();boolean inaccessible=migrate(state,p);JSONObject r=record(state,p,false);
            if(r==null||r.getString("selected").isEmpty()){
                if(inaccessible)throw new IOException("Legacy key unavailable");return "";
            }
            JSONObject e=entry(r,r.getString("selected"));
            if(e==null)throw new IOException("Unknown saved key");return e.getString("secret");
        }
    }
    synchronized void remove(String p,String id)throws Exception{
        synchronized(HISTORY_LOCK){
            provider(p);JSONObject state=load();migrate(state,p);JSONObject r=record(state,p,false);
            if(entry(r,id)==null)throw new IOException("Unknown saved key");
            JSONArray a=r.getJSONArray("entries"),kept=new JSONArray();
            for(int i=0;i<a.length();i++){JSONObject e=a.getJSONObject(i);if(!id.equals(e.getString("id")))kept.put(e);}
            r.put("entries",kept);
            // No silent credential fallback: removing the active key leaves no selected key.
            if(id.equals(r.getString("selected")))r.put("selected","");
            saveState(state);
        }
    }
}
