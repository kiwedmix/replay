package io.github.kiwedmix.replay;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.AtomicFile;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import javax.crypto.*;
import javax.crypto.spec.GCMParameterSpec;
import org.json.JSONObject;

/** Android-only encrypted credential file. It is not in SharedPreferences or Replay backups. */
final class ChatGPTAndroid {
    private static ChatGPTSession local;
    private static final String KEY_ALIAS="replay_siwc_credentials_v1";
    private static final byte[] AAD="Replay Sign in with ChatGPT local credentials v1".getBytes(StandardCharsets.US_ASCII);
    private ChatGPTAndroid(){}
    static synchronized ChatGPTSession open(Context context){
        if(local==null)local=new ChatGPTSession(new EncryptedStore(context.getApplicationContext()));
        return local;
    }
    private static final class EncryptedStore implements ChatGPTSession.Store {
        private final AtomicFile file;
        EncryptedStore(Context context){
            file=new AtomicFile(new File(context.getNoBackupFilesDir(),"replay_chatgpt_credentials_v1"));
        }
        private SecretKey key(boolean allowCreate)throws Exception{
            KeyStore store=KeyStore.getInstance("AndroidKeyStore");store.load(null);
            KeyStore.Entry entry=store.getEntry(KEY_ALIAS,null);
            if(entry instanceof KeyStore.SecretKeyEntry e)return e.getSecretKey();
            if(entry!=null||!allowCreate)throw new IOException("Missing protected key");
            KeyGenerator generator=KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore");
            generator.init(new KeyGenParameterSpec.Builder(KEY_ALIAS,KeyProperties.PURPOSE_ENCRYPT|KeyProperties.PURPOSE_DECRYPT)
                    .setKeySize(256).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setRandomizedEncryptionRequired(true).build());
            return generator.generateKey();
        }
        @Override public JSONObject load()throws Exception{
            if(!file.getBaseFile().exists()&&!new File(file.getBaseFile()+".bak").exists())return new JSONObject();
            byte[] data;
            try(FileInputStream in=file.openRead()){data=in.readNBytes(2_097_153);}
            if(data.length<30||data.length>2_097_152||data[0]!=1||data[1]!=12)throw new IOException("Invalid credential file");
            Cipher c=Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE,key(false),new GCMParameterSpec(128,data,2,12));c.updateAAD(AAD);
            byte[] plain=c.doFinal(data,14,data.length-14);
            try{return new JSONObject(new String(plain,StandardCharsets.UTF_8));}
            finally{java.util.Arrays.fill(plain,(byte)0);}
        }
        @Override public void save(JSONObject value)throws Exception{
            byte[] plain=value.toString().getBytes(StandardCharsets.UTF_8);
            try{
                if(plain.length>2_000_000)throw new IOException("Credential file too large");
                Cipher c=Cipher.getInstance("AES/GCM/NoPadding");
                c.init(Cipher.ENCRYPT_MODE,key(true));c.updateAAD(AAD);
                byte[] iv=c.getIV();if(iv.length!=12)throw new IOException("Invalid nonce");
                byte[] encrypted=c.doFinal(plain);
                FileOutputStream out=null;
                try {
                    out=file.startWrite();
                    out.write(1);out.write(iv.length);out.write(iv);out.write(encrypted);
                    file.finishWrite(out);out=null;
                    // AtomicFile's platform implementation can log a rename/fsync failure rather than throw.
                    if(!load().toString().equals(value.toString()))throw new IOException("Credential save not verified");
                }catch(Exception e){if(out!=null)file.failWrite(out);throw e;}
            }finally{java.util.Arrays.fill(plain,(byte)0);}
        }
    }
}
