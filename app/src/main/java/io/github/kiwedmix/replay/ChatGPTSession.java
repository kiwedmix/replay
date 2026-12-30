package io.github.kiwedmix.replay;

import org.json.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.spec.RSAPublicKeySpec;
import java.math.BigInteger;
import java.util.*;
import java.util.concurrent.TimeUnit;

/**
 * Local public OAuth client for the documented Sign in with ChatGPT OSS flow.
 * No access/refresh/ID tokens leave this class except as credentials to pinned OpenAI endpoints.
 * Android persistence is provided separately by ChatGPTAndroid.
 */
final class ChatGPTSession {
    static final String AUTHORIZE="https://auth.openai.com/api/accounts/authorize";
    static final String TOKEN="https://auth.openai.com/api/accounts/oauth/token";
    static final String ISSUER="https://auth.openai.com", JWKS=ISSUER+"/.well-known/jwks.json";
    static final String DISCOVERY=ISSUER+"/.well-known/openid-configuration";
    static final String RESOURCE="https://api.openai.com/v1";
    static final String MODELS=RESOURCE+"/models", RESPONSES=RESOURCE+"/responses";
    static final String DYNAMIC_CLIENT="dynamic_agent_client";
    static final String DIRECT_SCOPE="chatgpt.tokens.use.direct", INVOKE_SCOPE="resource.invoke";
    static final String SCOPES="openid profile email offline_access resource.invoke chatgpt.tokens.use.direct";
    static final String USAGE_URL="https://chatgpt.com/settings/usage";
    static final String CALLBACK_PATH="/auth/callback";
    private static final SecureRandom RANDOM=new SecureRandom();
    // SSE framing may be many times larger than the actual prose. Bound it separately.
    private static final int MAX_JSON=1_048_576, MAX_SSE=8_388_608;
    // A long reasoning/prose response can take several minutes. Retain bounded
    // inactivity and overall deadlines; a timeout never causes another inference.
    static final int INFERENCE_IDLE_MS=180_000;
    static final long INFERENCE_DEADLINE_NS=TimeUnit.MINUTES.toNanos(8);
    private static final Set<String> INVALID_REFRESH=Set.of("invalid_grant","invalid_refresh_token","token_expired","refresh_token_expired","refresh_token_invalidated","refresh_token_reused","invalid_client");
    record Model(String slug,String displayName) {}
    record Account(String clientId,String label,boolean authorized) {}
    static final class Failure extends IOException {
        private final String code,requestId;
        private final int httpStatus;
        Failure(String code){this(code,0,"");}
        Failure(String code,int status,String requestId){
            super(message(code,status)); this.code=code;this.httpStatus=status;this.requestId=safeId(requestId);
        }
        String code(){return code;} int httpStatus(){return httpStatus;} String requestId(){return requestId;}
        private static String message(String c,int status) {
            return switch(c) {
                case "not_connected","invalid_grant","invalid_refresh_token","token_expired","refresh_token_expired","refresh_token_invalidated","refresh_token_reused","invalid_client","subscription_sharing_invalid_user" -> "Войди в ChatGPT заново.";
                case "plan_not_granted","chatpass_v2_scope_not_authorized","chatpass_v2_invalid_authorization_context" -> "Разреши ChatGPT plan usage при входе.";
                case "model_required","model_not_available" -> "Выбери доступную модель ChatGPT.";
                case "authorization_cancelled" -> "Вход в ChatGPT отменён.";
                case "authorization_expired" -> "Время входа в ChatGPT истекло. Начни заново.";
                case "authorization_failed","invalid_identity" -> "Не удалось безопасно подтвердить вход в ChatGPT.";
                case "storage_error" -> "Не удалось безопасно сохранить подключение ChatGPT.";
                case "subscription_sharing_usage_limit_exceeded" -> "Лимит ChatGPT plan usage достигнут. Проверь использование в настройках ChatGPT.";
                case "subscription_sharing_user_not_eligible" -> "ChatGPT plan usage недоступен для этого аккаунта или рабочего пространства.";
                case "subscription_sharing_usage_unavailable","subscription_sharing_user_unavailable" -> "ChatGPT plan usage временно недоступен. Попробуй позже.";
                case "stream_incomplete","invalid_response" -> "Ответ ChatGPT не завершён или не соответствует формату.";
                case "stream_malformed" -> "Получен некорректный поток ChatGPT.";
                case "response_too_large" -> "Превышен технический предел размера сетевого ответа. Это не ограничение слов.";
                case "stream_no_text" -> "ChatGPT завершил запрос без текста.";
                case "stream_refusal" -> "Модель не предоставила ответ.";
                case "stream_failed","response_incomplete","stream_timeout" -> "ChatGPT не завершил запрос.";
                case "story_json_invalid" -> "Модель ответила, но не вернула JSON новеллы.";
                case "network_error" -> "Не удалось связаться с ChatGPT. Попробуй позже.";
                case "connection_busy" -> "Сначала закончи подключение ChatGPT.";
                case "refresh_not_ready" -> "ChatGPT пока не разрешает обновить подключение. Попробуй чуть позже.";
                default -> "ChatGPT не выполнил запрос"+(status>0?" (HTTP "+status+")":"")+".";
            };
        }
    }

    interface Store { JSONObject load() throws Exception; void save(JSONObject value) throws Exception; }
    interface Wire { Reply json(String url,String method,String bearer,String type,String body)throws Exception;
        String stream(String url,String bearer,JSONObject request)throws Exception; }
    record Reply(int status,String body,String requestId) {}
    private final Store disk;
    private final Wire wire;
    private volatile JSONObject state;
    private volatile boolean storageFailed;
    private volatile Attempt pending;
    private String catalogAccount="";
    private List<Model> catalog=List.of();

    ChatGPTSession(Store store){this(store,new NetworkWire());}
    ChatGPTSession(Store store,Wire wire){
        this.disk=store;this.wire=wire;
        try{
            state=store.load();
            if(state==null)state=new JSONObject();
            if(state.optJSONObject("profiles")==null)state.put("profiles",new JSONObject());
            if(!state.has("active"))state.put("active","");
            if(!state.optString("host").matches("urn:uuid:[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}")){
                state.put("host","urn:uuid:"+UUID.randomUUID());
                store.save(state);
            }
        }catch(Exception e){storageFailed=true;state=Story.object("profiles",new JSONObject(),"active","");}
    }
    private void checkStorage()throws Failure {if(storageFailed)throw new Failure("storage_error");}
    private JSONObject profiles(){return state.optJSONObject("profiles");}
    private JSONObject profile(){JSONObject snapshot=state;return snapshot.optJSONObject("profiles").optJSONObject(snapshot.optString("active"));}
    private static JSONObject copy(JSONObject src){
        try{return new JSONObject(src.toString());}catch(JSONException ex){throw new IllegalArgumentException("Invalid local credentials");}
    }
    private static JSONObject set(JSONObject obj,String key,Object value){
        try{return obj.put(key,value);}catch(JSONException ex){throw new IllegalArgumentException("Invalid local credential field");}
    }
    private void commit(JSONObject next)throws Failure{
        checkStorage();
        try {disk.save(next);state=next;}
        catch(Exception e){storageFailed=true;throw new Failure("storage_error");}
    }
    private JSONObject withProfile(String id,JSONObject entry,boolean select){
        JSONObject next=copy(state);
        set(next.optJSONObject("profiles"),id,entry);
        if(select)set(next,"active",id);
        return next;
    }
    private static boolean granted(JSONObject p){
        if(p==null)return false;
        Set<String> scopes=new HashSet<>(Arrays.asList(p.optString("scope").strip().split("\\s+")));
        return scopes.contains(DIRECT_SCOPE)&&scopes.contains(INVOKE_SCOPE)&&!p.optString("access_token").isBlank()
                &&(!p.optString("refresh_token").isBlank()||p.optLong("expires_at",0)>now());
    }
    boolean isAuthorized(){return !storageFailed&&granted(profile());}
    String email(){JSONObject p=profile();return p==null?"":p.optString("email");}
    String activeAccountId(){return state.optString("active");}
    List<Account> accounts(){
        ArrayList<Account> list=new ArrayList<>();
        JSONObject saved=state.optJSONObject("profiles");
        saved.keys().forEachRemaining(id->{
            JSONObject p=saved.optJSONObject(id);
            if(p!=null)list.add(new Account(id,p.optString("label","ChatGPT"),granted(p)));
        });
        list.sort(Comparator.comparing(Account::label).thenComparing(Account::clientId));
        return List.copyOf(list);
    }
    synchronized void selectAccount(String id)throws Exception{
        checkStorage();if(profiles().optJSONObject(id)==null)throw new Failure("not_connected");
        if(pending!=null)cancelSignIn();
        JSONObject next=copy(state).put("active",id);commit(next);clearCatalog();
    }
    synchronized boolean consumeFirstUsageNotice()throws Exception{
        JSONObject p=profile(); if(!granted(p)||p.optBoolean("welcomed"))return false;
        commit(withProfile(activeAccountId(),copy(p).put("welcomed",true),true));return true;
    }
    private void clearCatalog(){catalogAccount="";catalog=List.of();}
    static String b64(byte[] bytes){return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);}
    private static byte[] unb64(String s)throws Failure{try{return Base64.getUrlDecoder().decode(s);}catch(IllegalArgumentException ex){throw new Failure("invalid_identity");}}
    private static String randomValue(int n){byte[] b=new byte[n];RANDOM.nextBytes(b);return b64(b);}
    static String challenge(String verifier)throws Exception{return b64(MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII)));}
    private static long now(){return System.currentTimeMillis()/1000;}
    private static boolean equal(String a,String b){return MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8),b.getBytes(StandardCharsets.UTF_8));}
    private static String form(Map<String,String> p){
        StringJoiner out=new StringJoiner("&");
        for(var e:p.entrySet())out.add(URLEncoder.encode(e.getKey(),StandardCharsets.UTF_8)+"="+URLEncoder.encode(e.getValue(),StandardCharsets.UTF_8));
        return out.toString();
    }
    private static boolean issued(String id){return !DYNAMIC_CLIENT.equals(id)&&id.matches("[A-Za-z0-9_\\-]{1,200}");}
    private static final class Attempt {
        final ServerSocket listener;
        final String state,nonce,verifier,redirect,client,subject;
        final long deadline;
        final java.util.concurrent.atomic.AtomicInteger phase=new java.util.concurrent.atomic.AtomicInteger(); // 0 pending, 1 cancelled, 2 commit claimed
        boolean claimed;
        boolean cancelled(){return phase.get()==1;}
        Attempt(ServerSocket listener,String client,String subject) {
            this.listener=listener;this.client=client;this.subject=subject;
            state=randomValue(32);nonce=randomValue(32);verifier=randomValue(64);
            redirect="http://127.0.0.1:"+listener.getLocalPort()+CALLBACK_PATH;
            deadline=System.nanoTime()+TimeUnit.MINUTES.toNanos(10);
        }
        void close(){try{listener.close();}catch(IOException ignored){}}
    }
    synchronized String beginSignIn()throws Exception{return beginSignIn(false);}
    synchronized String beginSignIn(boolean newAccount)throws Exception{
        checkStorage();cancelSignIn();
        JSONObject p=newAccount?null:profile();
        String id=p==null?DYNAMIC_CLIENT:activeAccountId();
        if(!DYNAMIC_CLIENT.equals(id)&&!issued(id))throw new Failure("authorization_failed");
        ServerSocket local=new ServerSocket();
        try{
            local.bind(new InetSocketAddress(InetAddress.getByName("127.0.0.1"),0));
            local.setSoTimeout(1000);
            Attempt a=new Attempt(local,id,p==null?"":p.optString("sub"));
            pending=a;
            LinkedHashMap<String,String> params=new LinkedHashMap<>();
            params.put("client_id",id);
            if(DYNAMIC_CLIENT.equals(id))params.put("agent_name_hint","Replay");
            params.put("ext_agent_host_id",state.getString("host"));
            // Optional hints are deliberately omitted: account selector remains available, no token in URL.
            if(p!=null&&p.optBoolean("plan_declined"))params.put("prompt","consent");
            params.put("response_type","code");params.put("redirect_uri",a.redirect);
            params.put("scope",SCOPES);params.put("resource",RESOURCE);
            params.put("state",a.state);params.put("nonce",a.nonce);
            params.put("code_challenge_method","S256");params.put("code_challenge",challenge(a.verifier));
            return AUTHORIZE+"?"+form(params);
        }catch(Exception e){
            try{local.close();}catch(IOException ignored){}
            pending=null;
            throw new Failure("authorization_failed");
        }
    }
    void cancelSignIn(){
        Attempt current=pending;
        // Never block the UI behind a network request. Once the final commit is
        // claimed it is already logically complete; cancellation cannot undo it.
        if(current!=null&&current.phase.compareAndSet(0,1))current.close();
    }
    private record Callback(String code,String client) {}
    void finishSignIn()throws Exception{
        final Attempt a;
        synchronized(this){
            checkStorage();a=pending;
            if(a==null||a.claimed||a.cancelled())throw new Failure("authorization_cancelled");
            a.claimed=true;
        }
        try {
            Callback response=awaitCallback(a);
            String id=response.client;
            synchronized(this) {
                ensureCurrent(a);
                // Keep issued registration even when the code exchange subsequently fails.
                if(DYNAMIC_CLIENT.equals(a.client)&&profiles().optJSONObject(id)==null){
                    JSONObject entry=new JSONObject().put("label",nextLabel("")).put("sub","");
                    commit(withProfile(id,entry,false));
                }
            }
            LinkedHashMap<String,String> body=new LinkedHashMap<>();
            body.put("grant_type","authorization_code");body.put("client_id",id);
            body.put("code",response.code);body.put("code_verifier",a.verifier);
            body.put("redirect_uri",a.redirect);body.put("resource",RESOURCE);
            JSONObject tokens=token(body);
            JSONObject keyset=successfulJson(request(JWKS,"GET","","",""));
            JSONObject claims=verifyIdentity(tokens.optString("id_token"),keyset,id,a.nonce,now());
            synchronized(this){
                ensureCurrent(a);
                JSONObject existing=profiles().optJSONObject(id);
                String sub=claims.getString("sub");
                if(!a.subject.isEmpty()&&!a.subject.equals(sub))throw new Failure("invalid_identity");
                if(existing!=null&&!existing.optString("sub").isEmpty()&&!existing.optString("sub").equals(sub))throw new Failure("invalid_identity");
                String email=claims.optBoolean("email_verified",false)?claims.optString("email"):"";
                String label=existing!=null&&!existing.optString("label").isBlank()&&!existing.optString("sub").isBlank()
                        ?existing.optString("label"):nextLabel(email);
                JSONObject entry=tokenRecord(tokens,new JSONObject().put("sub",sub).put("email",email).put("label",label).put("welcomed",existing!=null&&existing.optBoolean("welcomed")),false);
                if(!a.phase.compareAndSet(0,2))throw new Failure("authorization_cancelled");
                commit(withProfile(id,entry,true));
                clearCatalog();
            }
        }catch(Failure e){throw e;}
        catch(Exception ex){throw new Failure("authorization_failed");}
        finally{
            a.close();
            synchronized(this){if(pending==a)pending=null;}
        }
    }
    private synchronized void ensureCurrent(Attempt a)throws Failure{
        if(a.cancelled()||pending!=a)throw new Failure("authorization_cancelled");
    }
    private String nextLabel(String email){
        String base=email.isBlank()?"ChatGPT":email;
        HashSet<String> used=new HashSet<>();profiles().keys().forEachRemaining(id->used.add(profiles().optJSONObject(id).optString("label")));
        for(int i=1;i<=10000;i++){String v=base+" · "+i;if(!used.contains(v))return v;}
        return base+" · "+UUID.randomUUID();
    }
    private static Map<String,String> query(String query)throws Failure {
        LinkedHashMap<String,String> fields=new LinkedHashMap<>();
        if(query==null||query.length()>8192)throw new Failure("authorization_failed");
        try{
            for(String part:query.split("&")){
                int equals=part.indexOf('=');if(equals<1)continue;
                String key=URLDecoder.decode(part.substring(0,equals),StandardCharsets.UTF_8);
                String val=URLDecoder.decode(part.substring(equals+1),StandardCharsets.UTF_8);
                if(fields.putIfAbsent(key,val)!=null)throw new Failure("authorization_failed");
            }
        }catch(IllegalArgumentException e){throw new Failure("authorization_failed");}
        return fields;
    }
    private static String boundedLine(InputStream in,int max,long deadline)throws IOException{
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        while(bytes.size()<=max){
            if(System.nanoTime()>deadline)throw new SocketTimeoutException("Response deadline");
            int b=in.read();
            if(b<0){if(bytes.size()==0)return null;break;}
            if(b==10)break;
            bytes.write(b);
        }
        if(bytes.size()>max)throw new IOException("line size");
        String line=bytes.toString(StandardCharsets.UTF_8);
        return line.endsWith("\r")?line.substring(0,line.length()-1):line;
    }
    private Callback awaitCallback(Attempt a)throws Exception {
        while(System.nanoTime()<a.deadline){
            if(a.cancelled())throw new Failure("authorization_cancelled");
            try(Socket socket=a.listener.accept()){
                socket.setSoTimeout(2000);
                if(!socket.getInetAddress().isLoopbackAddress())continue;
                InputStream in=new BufferedInputStream(socket.getInputStream());
                long requestDeadline=Math.min(a.deadline,System.nanoTime()+TimeUnit.SECONDS.toNanos(10));
                String line=boundedLine(in,12000,requestDeadline);
                if(line==null)continue;
                String[] parts=line.split(" ",-1);
                if(parts.length!=3||!parts[0].equals("GET")||!parts[1].startsWith(CALLBACK_PATH+"?")){
                    reply(socket,false);continue;
                }
                // Read bounded headers so the browser receives a clean response; reject non-loopback Host.
                String host="";boolean badHeaders=false,headerEnd=false;int headerBytes=0;
                for(int h=0;h<64;h++){
                    String header=boundedLine(in,8192,requestDeadline);
                    if(header==null){badHeaders=true;break;}
                    if(header.isEmpty()){headerEnd=true;break;}
                    headerBytes+=header.length();
                    if(headerBytes>32768){badHeaders=true;break;}
                    if(header.regionMatches(true,0,"Host:",0,5)){
                        if(!host.isEmpty()){badHeaders=true;break;}
                        host=header.substring(5).strip();
                    }
                }
                if(badHeaders||!headerEnd||!host.equals("127.0.0.1:"+a.listener.getLocalPort())){
                    reply(socket,false);continue;
                }
                Map<String,String> fields;
                try{fields=query(parts[1].substring(CALLBACK_PATH.length()+1));}
                catch(Failure e){reply(socket,false);continue;}
                if(!equal(a.state,fields.getOrDefault("state",""))){reply(socket,false);continue;}
                if(fields.containsKey("error")){
                    reply(socket,false);throw new Failure("access_denied".equals(fields.get("error"))?"authorization_cancelled":"authorization_failed");
                }
                String id=fields.getOrDefault("client_id",DYNAMIC_CLIENT.equals(a.client)?"":a.client);
                String code=fields.getOrDefault("code","");
                if(!issued(id)||code.isBlank()||(!DYNAMIC_CLIENT.equals(a.client)&&!a.client.equals(id))){
                    reply(socket,false);throw new Failure("authorization_failed");
                }
                reply(socket,true);
                return new Callback(code,id);
            }catch(SocketTimeoutException e){/* keep waiting */}
            catch(Failure ex){throw ex;}
            catch(IOException e){if(a.cancelled())throw new Failure("authorization_cancelled");}
        }
        throw new Failure("authorization_expired");
    }
    private static void reply(Socket socket,boolean ok){
        try {
            // Fixed text only; callback parameters, codes and tokens never appear in the page.
            String cleanup="history.replaceState(null,\"\",\"/auth/complete\");";
            String scriptHash=Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(cleanup.getBytes(StandardCharsets.UTF_8)));
            String html="<html><head><meta charset=\"utf-8\"><title>Replay</title></head><body>"
                    +(ok?"<h1>Return to Replay</h1><p>Вернись в Replay. Kehre zu Replay zurück.</p>":"<h1>Sign-in was not completed</h1><p>Вход не завершён. Anmeldung nicht abgeschlossen.</p>")
                    +"<script>"+cleanup+"</script></body></html>";
            byte[] data=html.getBytes(StandardCharsets.UTF_8);
            OutputStream out=socket.getOutputStream();
            out.write(("HTTP/1.1 "+(ok?"200 OK":"400 Bad Request")+"\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: "+data.length
                    +"\r\nCache-Control: no-store\r\nReferrer-Policy: no-referrer\r\nContent-Security-Policy: default-src 'none'; script-src 'sha256-"+scriptHash+"'; frame-ancestors 'none'; base-uri 'none'\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            out.write(data);out.flush();
        }catch(Exception ignored){}
    }

    /** Verification uses only OpenAI's configured JWKS URL, never JWT-supplied key locations. */
    static JSONObject verifyIdentity(String raw,JSONObject jwks,String client,String nonce,long now)throws Failure{
        try{
            if(raw.isBlank()||raw.length()>65536)throw new Failure("invalid_identity");
            String[] parts=raw.split("\\.",-1);if(parts.length!=3)throw new Failure("invalid_identity");
            JSONObject h=new JSONObject(JsonGuard.object(new String(unb64(parts[0]),StandardCharsets.UTF_8),65536));
            JSONObject claims=new JSONObject(JsonGuard.object(new String(unb64(parts[1]),StandardCharsets.UTF_8),65536));
            String kid=h.optString("kid");
            if(!"RS256".equals(h.optString("alg"))||kid.isBlank())throw new Failure("invalid_identity");
            JSONArray keys=jwks.getJSONArray("keys");
            JSONObject selected=null;
            for(int i=0;i<keys.length();i++){
                JSONObject k=keys.getJSONObject(i);
                if(kid.equals(k.optString("kid"))){
                    if(selected!=null||!"RSA".equals(k.optString("kty"))||(!k.optString("alg","RS256").equals("RS256"))||(!k.optString("use","sig").equals("sig")))throw new Failure("invalid_identity");
                    JSONArray ops=k.optJSONArray("key_ops");
                    if(ops!=null){boolean verify=false;for(int j=0;j<ops.length();j++)if("verify".equals(ops.optString(j)))verify=true;if(!verify)throw new Failure("invalid_identity");}
                    selected=k;
                }
            }
            if(selected==null)throw new Failure("invalid_identity");
            BigInteger n=new BigInteger(1,unb64(selected.getString("n"))), e=new BigInteger(1,unb64(selected.getString("e")));
            if(n.bitLength()<2048||e.compareTo(BigInteger.valueOf(3))<0||e.bitLength()>31||!e.testBit(0))throw new Failure("invalid_identity");
            Signature sig=Signature.getInstance("SHA256withRSA");
            sig.initVerify(KeyFactory.getInstance("RSA").generatePublic(new RSAPublicKeySpec(n,e)));
            sig.update((parts[0]+"."+parts[1]).getBytes(StandardCharsets.US_ASCII));
            if(!sig.verify(unb64(parts[2])))throw new Failure("invalid_identity");
            Object aud=claims.opt("aud"); boolean audience=client.equals(aud);
            if(aud instanceof JSONArray arr){
                for(int i=0;i<arr.length();i++)if(client.equals(arr.optString(i)))audience=true;
                if(arr.length()>1&&!client.equals(claims.optString("azp")))audience=false;
            }
            if(claims.has("azp")&&!client.equals(claims.optString("azp")))audience=false;
            if(!ISSUER.equals(claims.optString("iss"))||!audience||!(claims.opt("sub") instanceof String sub)||sub.isBlank()
                    ||!(claims.opt("exp") instanceof Number)||!(claims.opt("iat") instanceof Number)
                    ||claims.getLong("exp")<now-5||claims.getLong("iat")>now+5
                    ||(claims.has("nbf")&&(!(claims.opt("nbf") instanceof Number)||claims.getLong("nbf")>now+5))
                    ||(nonce!=null&&(nonce.isBlank()||!(claims.opt("nonce") instanceof String nonceClaim)||!equal(nonce,nonceClaim))))
                throw new Failure("invalid_identity");
            return claims;
        }catch(Failure e){throw e;}catch(Exception e){throw new Failure("invalid_identity");}
    }
    private Reply request(String endpoint,String method,String bearer,String type,String body)throws Failure{
        try{return wire.json(endpoint,method,bearer,type,body);}
        catch(Failure e){throw e;}catch(Exception ex){throw new Failure("network_error");}
    }
    private static JSONObject successfulJson(Reply r)throws Failure{
        if(r.status<200||r.status>=300)throw error(r.status,r.body,r.requestId);
        try{return new JSONObject(JsonGuard.object(r.body,MAX_JSON));}catch(Exception e){throw new Failure("invalid_response",r.status,r.requestId);}
    }
    private JSONObject token(Map<String,String> form)throws Failure{
        return successfulJson(request(TOKEN,"POST","","application/x-www-form-urlencoded",form(form)));
    }
    private static String safeId(String s){return s!=null&&s.matches("[A-Za-z0-9_.\\-]{1,128}")?s:"";}
    static Failure error(int status,String body,String req){
        String code="";
        try{
            JSONObject json=new JSONObject(JsonGuard.object(body,MAX_JSON));
            JSONObject nested=json.optJSONObject("error");
            if(nested!=null)code=nested.optString("code");
            else if(json.opt("error") instanceof String str)code=str;
            if(code.isBlank())code=json.optString("code");
        }catch(Exception ignored){}
        // Only expose documented/sanitized machine-readable codes; never response body or bearer strings.
        if(!Set.of("invalid_grant","invalid_client","invalid_refresh_token","token_expired","refresh_token_expired","refresh_token_invalidated","refresh_token_reused",
                "subscription_sharing_user_not_eligible","subscription_sharing_usage_limit_exceeded","subscription_sharing_usage_unavailable",
                "subscription_sharing_unsupported_capability","subscription_sharing_route_not_supported","subscription_sharing_invalid_user",
                "chatpass_v2_scope_not_authorized","chatpass_v2_invalid_authorization_context","subscription_sharing_user_unavailable").contains(code))code="";
        if(code.isEmpty()&&status==429)code="subscription_sharing_usage_limit_exceeded";
        if(code.isEmpty())code="http_error";
        return new Failure(code,status,req);
    }
    private static long earliestRefresh(JSONObject token){
        Object value=token.opt("earliest_refresh_at");
        if(value instanceof Number number)return Math.max(0,number.longValue());
        if(value instanceof String text)try{return java.time.Instant.parse(text).getEpochSecond();}catch(Exception ignored){}
        return 0;
    }
    private static JSONObject tokenRecord(JSONObject tokens,JSONObject base,boolean refreshing)throws Failure{
        String access=tokens.optString("access_token"),refresh=tokens.optString("refresh_token"),
                scope=tokens.has("scope")?tokens.optString("scope"):refreshing?base.optString("scope"):"",
                id=tokens.optString("id_token");
        if(scope.isBlank()||(!refreshing&&id.isBlank())
                ||(tokens.has("scope")&&!(tokens.opt("scope") instanceof String)))
            throw new Failure("invalid_response");
        Set<String> scopes=new HashSet<>(Arrays.asList(scope.strip().split("\\s+")));
        boolean plan=scopes.contains(DIRECT_SCOPE)&&scopes.contains(INVOKE_SCOPE);
        boolean requireCredentials=refreshing||scopes.contains("offline_access")||scopes.contains(DIRECT_SCOPE);
        JSONObject result=copy(base);
        set(result,"scope",scope);set(result,"plan_declined",!plan);
        if(!refreshing)set(result,"id_token",id);
        // A valid identity-only sign-in may return no API credentials at all.
        if(access.isBlank()){
            if(requireCredentials)throw new Failure("invalid_response");
            return result;
        }
        long seconds=tokens.optLong("expires_in",0);
        if(!(tokens.opt("access_token") instanceof String)||!tokens.optString("token_type").equalsIgnoreCase("Bearer")
                ||!(tokens.opt("expires_in") instanceof Number)||seconds<=0||seconds>7200
                ||((refreshing||scopes.contains("offline_access"))&&refresh.isBlank()))
            throw new Failure("invalid_response");
        set(result,"access_token",access);set(result,"refresh_token",refresh);set(result,"expires_at",now()+seconds);
        set(result,"earliest_refresh_at",earliestRefresh(tokens));
        // A refresh may return a new signed identity; persist its rotation first,
        // but do not use it until the replacement identity is verified.
        if(refreshing&&tokens.has("id_token")){
            if(!(tokens.opt("id_token") instanceof String)||id.isBlank())throw new Failure("invalid_identity");
            set(result,"pending_id_token",id);set(result,"pending_received_at",now());
        }
        return result;
    }
    private static JSONObject clearTokens(JSONObject p){
        JSONObject next=copy(p);for(String k:List.of("access_token","refresh_token","id_token","scope","expires_at","earliest_refresh_at","pending_id_token","pending_received_at"))next.remove(k);return next;
    }
    private JSONObject verifyRenewedIdentity(String client,JSONObject p)throws Failure{
        String nextId=p.optString("pending_id_token");
        if(nextId.isBlank())return p;
        JSONObject keys=successfulJson(request(JWKS,"GET","","",""));
        try{
            JSONObject claims=verifyIdentity(nextId,keys,client,null,p.optLong("pending_received_at",now()));
            if(!p.optString("sub").equals(claims.optString("sub")))throw new Failure("invalid_identity");
        }catch(Failure e){commit(withProfile(client,clearTokens(p),true));clearCatalog();throw e;}
        JSONObject updated=copy(p);
        updated.remove("pending_id_token");updated.remove("pending_received_at");
        set(updated,"id_token",nextId);
        commit(withProfile(client,updated,true));return updated;
    }
    private synchronized String accessToken()throws Exception{
        checkStorage();if(pending!=null&&!pending.cancelled())throw new Failure("connection_busy");JSONObject p=profile();if(p==null)throw new Failure("not_connected");
        if(p.optBoolean("plan_declined"))throw new Failure("plan_not_granted");
        if(p.optString("access_token").isBlank())throw new Failure("not_connected");
        if(!granted(p))throw new Failure("plan_not_granted");
        String id=activeAccountId();
        p=verifyRenewedIdentity(id,p);
        long expires=p.optLong("expires_at",0);
        if(expires>now()+60)return p.getString("access_token");
        if(p.optLong("earliest_refresh_at",0)>now()){
            if(expires>now())return p.getString("access_token");
            throw new Failure("refresh_not_ready");
        }
        String refresh=p.optString("refresh_token");
        if(refresh.isBlank())throw new Failure("not_connected");
        try {
            JSONObject tokens=token(Map.of("grant_type","refresh_token","client_id",id,"refresh_token",refresh,"resource",RESOURCE));
            JSONObject next=tokenRecord(tokens,p,true);
            commit(withProfile(id,next,true)); 
            next=verifyRenewedIdentity(id,next);
            if(!granted(next)){clearCatalog();throw new Failure("plan_not_granted");}
            return next.getString("access_token");
        }catch(Failure ex){
            if(INVALID_REFRESH.contains(ex.code())||"invalid_response".equals(ex.code())||"invalid_identity".equals(ex.code())){
                JSONObject current=profile();
                if(current!=null)commit(withProfile(id,clearTokens(current),true));clearCatalog();
            }
            throw ex;
        }
    }
    synchronized boolean signOut()throws Exception{
        checkStorage();cancelSignIn();JSONObject p=profile();if(p==null)return true;
        String id=activeAccountId(),refresh=p.optString("refresh_token");boolean confirmed=refresh.isBlank()&&p.optString("access_token").isBlank();
        if(!refresh.isBlank()){
            try{
                JSONObject conf=successfulJson(request(DISCOVERY,"GET","","",""));
                String revoke=conf.optString("revocation_endpoint");
                URI u=URI.create(revoke);
                if(!ISSUER.equals(conf.optString("issuer"))||!"https".equals(u.getScheme())||!"auth.openai.com".equals(u.getHost())
                        ||u.getPort()!=-1||u.getUserInfo()!=null||u.getQuery()!=null||u.getFragment()!=null||!revoke.startsWith(ISSUER+"/"))
                    throw new Failure("invalid_response");
                for(int i=0;i<2;i++){
                    boolean retry=false;
                    try{
                        Reply r=request(revoke,"POST","","application/x-www-form-urlencoded",
                                form(Map.of("token",refresh,"token_type_hint","refresh_token","client_id",id)));
                        confirmed=r.status==200;retry=r.status>=500;
                    }catch(Failure ex){retry="network_error".equals(ex.code());}
                    if(confirmed||!retry||i==1)break;
                    try{Thread.sleep(350);}catch(InterruptedException ex){Thread.currentThread().interrupt();break;}
                }
            }catch(Exception ignored){confirmed=false;}
        }
        commit(withProfile(id,clearTokens(p),true));clearCatalog();return confirmed;
    }
    synchronized List<Model> listModels()throws Exception{
        String access=accessToken();
        JSONObject response=successfulJson(request(MODELS,"GET",access,"",""));
        JSONArray values=response.optJSONArray("models");
        if(values==null)throw new Failure("invalid_response");
        List<Model> result=new ArrayList<>();Set<String> slugs=new HashSet<>();
        for(int i=0;i<values.length();i++){
            JSONObject m=values.optJSONObject(i);if(m==null||!"list".equals(m.optString("visibility")))continue;
            String slug=m.optString("slug"),display=m.optString("display_name");
            if(!slug.isBlank()&&slug.length()<=256&&!display.isBlank()&&display.length()<=256&&slugs.add(slug))
                result.add(new Model(slug,display));
        }
        catalog=List.copyOf(result);catalogAccount=activeAccountId();return catalog;
    }
    synchronized String complete(String model,String system,JSONObject userData)throws Exception{
        if(model.isBlank())throw new Failure("model_required");
        String access=accessToken();
        // On restart and account switch, discover for this account; stale catalog never authorizes another account's model.
        if(!catalogAccount.equals(activeAccountId())||catalog.stream().noneMatch(m->m.slug.equals(model)))listModels();
        if(catalog.stream().noneMatch(m->m.slug.equals(model)))throw new Failure("model_not_available");
        access=accessToken();
        JSONObject payload=responsesPayload(model,system,userData);
        try{return wire.stream(RESPONSES,access,payload);}
        catch(Failure ex){
            // An HTTP 401 alone does not establish revocation. Keep credentials and never replay inference automatically.
            // A confirmed terminal OAuth refresh failure clears unusable credentials.
            throw ex;
        }catch(Exception ex){throw new Failure("network_error");}
    }
    static JSONObject responsesPayload(String model,String system,JSONObject data){
        // No unsupported max_output_tokens, conversation, or system-role message; caller's context estimate is advisory.
        return Story.object("model",model,"instructions",system,
                "input",new JSONArray().put(Story.object("role","user","content",data.toString())),
                "store",false,"stream",true);
    }
    private static final class NetworkWire implements Wire {
        private HttpURLConnection connect(String url,String method,String bearer,String contentType,String accept,String body,int readTimeout)throws Exception{
            URL endpoint=new URL(url);
            if(!"https".equals(endpoint.getProtocol())||!Set.of("auth.openai.com","api.openai.com").contains(endpoint.getHost())
                    ||endpoint.getPort()!=-1||endpoint.getUserInfo()!=null)throw new Failure("authorization_failed");
            HttpURLConnection c=(HttpURLConnection)endpoint.openConnection();
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(15000);c.setReadTimeout(readTimeout);c.setRequestMethod(method);
            c.setRequestProperty("Accept",accept);
            if(!bearer.isBlank())c.setRequestProperty("Authorization","Bearer "+bearer);
            if(!body.isEmpty()){
                byte[] bytes=body.getBytes(StandardCharsets.UTF_8);
                c.setRequestProperty("Content-Type",contentType);c.setDoOutput(true);c.setFixedLengthStreamingMode(bytes.length);
                try(OutputStream out=c.getOutputStream()){out.write(bytes);}catch(Exception ex){c.disconnect();throw ex;}
            }
            return c;
        }
        private static String read(InputStream is,int limit)throws IOException{
            if(is==null)return "";
            try(InputStream in=is){
                ByteArrayOutputStream bytes=new ByteArrayOutputStream();
                byte[] buf=new byte[4096];int n;
                long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(45);
                while((n=in.read(buf))!=-1){
                    if(System.nanoTime()>deadline)throw new SocketTimeoutException("Response deadline");
                    if(bytes.size()+n>limit)throw new IOException("response too large");
                    bytes.write(buf,0,n);
                }
                return bytes.toString(StandardCharsets.UTF_8);
            }
        }
        @Override public Reply json(String url,String method,String bearer,String type,String body)throws Exception{
            HttpURLConnection c=connect(url,method,bearer,type,"application/json",body,20000);
            try{
                int status=c.getResponseCode();
                return new Reply(status,read(status>=400?c.getErrorStream():c.getInputStream(),MAX_JSON),safeId(c.getHeaderField("x-request-id")));
            }finally{c.disconnect();}
        }
        @Override public String stream(String url,String bearer,JSONObject request)throws Exception{
            long deadline=System.nanoTime()+INFERENCE_DEADLINE_NS;
            HttpURLConnection c=null;
            int status=0;String requestId="";
            try {
                c=connect(url,"POST",bearer,"application/json; charset=utf-8","text/event-stream",request.toString(),INFERENCE_IDLE_MS);
                status=c.getResponseCode();
                requestId=safeId(c.getHeaderField("x-request-id"));
                if(status!=200)throw error(status,read(c.getErrorStream(),MAX_JSON),requestId);
                // Some gateways omit or mislabel the media type. Validate actual SSE frames and terminal event instead.
                try(InputStream in=c.getInputStream()){return parseSse(in,requestId,deadline);}
            }catch(SocketTimeoutException timeout){throw new Failure("stream_timeout",status,requestId);}
            finally{if(c!=null)c.disconnect();}
        }
    }
    /** Parse only complete Responses SSE events; partial prose is never returned. */
    static String parseSse(InputStream input,String requestId,long deadline)throws Failure{
        StringBuilder text=new StringBuilder(),doneText=new StringBuilder(),data=new StringBuilder();
        long total=0;boolean first=true,sawEvent=false;
        try{
            BufferedInputStream in=new BufferedInputStream(input);
            String line,eventName="";
            while(true){
                try{line=boundedLine(in,MAX_JSON,deadline);}
                catch(IOException ex){if("line size".equals(ex.getMessage()))throw new Failure("response_too_large",200,requestId);throw ex;}
                if(System.nanoTime()>deadline)throw new Failure("stream_timeout",200,requestId);
                boolean eof=line==null;
                if(eof&&data.length()==0)break;
                if(eof)line="";
                if(first){first=false;if(line.startsWith("\uFEFF"))line=line.substring(1);}
                total+=line.getBytes(StandardCharsets.UTF_8).length+1L;
                if(total>MAX_SSE)throw new Failure("response_too_large",200,requestId);
                if(line.isEmpty()){
                    String name=eventName;eventName="";
                    if(data.length()==0){if(eof)break;continue;}
                    String raw=data.toString();data.setLength(0);
                    if(raw.equals("[DONE]"))break; // terminal Completed is required
                    JSONObject event;
                    try{event=new JSONObject(JsonGuard.object(raw,MAX_JSON));}catch(JSONException|IOException ex){throw new Failure("stream_malformed",200,requestId);}
                    String type=event.optString("type",name);
                    if(type.isEmpty()||(!name.isEmpty()&&!name.equals("message")&&!name.equals(type)))throw new Failure("stream_malformed",200,requestId);
                    sawEvent=true;
                    switch(type){
                        case "response.output_text.delta" -> {
                            if(!(event.opt("delta") instanceof String delta))throw new Failure("stream_malformed",200,requestId);
                            if(text.length()+delta.length()>MAX_JSON)throw new Failure("response_too_large",200,requestId);
                            text.append(delta);
                        }
                        case "response.output_text.done" -> {
                            if(event.opt("text") instanceof String finalPart){
                                if(doneText.length()+finalPart.length()>MAX_JSON)throw new Failure("response_too_large",200,requestId);
                                doneText.append(finalPart);
                            }
                        }
                        case "response.refusal.delta","response.refusal.done","response.output_text.refusal.delta" ->
                            throw new Failure("stream_refusal",200,requestId);
                        case "response.failed","response.incomplete","error" -> {
                            JSONObject response=event.optJSONObject("response");
                            JSONObject err=response==null?event.optJSONObject("error"):response.optJSONObject("error");
                            JSONObject fail=err==null?event:new JSONObject().put("error",err);
                            Failure f=error(200,fail.toString(),requestId);
                            if("http_error".equals(f.code()))throw new Failure(type.equals("response.incomplete")?"response_incomplete":"stream_failed",200,requestId);
                            throw f;
                        }
                        case "response.completed" -> {
                            JSONObject r=event.optJSONObject("response");
                            if(r==null||(!r.isNull("status")&&!"completed".equals(r.optString("status"))))
                                throw new Failure("stream_incomplete",200,requestId);
                            StringBuilder result=new StringBuilder();
                            JSONArray output=r.optJSONArray("output");
                            if(output!=null)for(int i=0;i<output.length();i++){
                                JSONObject item=output.optJSONObject(i);
                                if(item==null||!"message".equals(item.optString("type")))continue;
                                JSONArray content=item.optJSONArray("content");
                                if(content!=null)for(int j=0;j<content.length();j++){
                                    JSONObject part=content.optJSONObject(j);
                                    if(part==null)continue;
                                    if("refusal".equals(part.optString("type")))throw new Failure("stream_refusal",200,requestId);
                                    if("output_text".equals(part.optString("type"))&&part.opt("text") instanceof String value)result.append(value);
                                }
                            }
                            String finalText=!result.toString().isBlank()?result.toString():!doneText.toString().isBlank()?doneText.toString():text.toString();
                            if(finalText.isBlank())throw new Failure("stream_no_text",200,requestId);
                            return finalText;
                        }
                        default -> {}
                    }
                    if(eof)break;
                } else if(line.startsWith("data:")){
                    String fragment=line.substring(5);
                    if(fragment.startsWith(" "))fragment=fragment.substring(1);
                    if((long)data.length()+fragment.length()+1>MAX_JSON)throw new Failure("response_too_large",200,requestId);
                    if(data.length()>0)data.append('\n');
                    data.append(fragment);
                } else if(line.startsWith("event:")){
                    eventName=line.substring(6).strip();
                }
            }
            throw new Failure(sawEvent?"stream_incomplete":"stream_malformed",200,requestId);
        }catch(Failure e){throw e;}catch(java.net.SocketTimeoutException e){throw new Failure("stream_timeout",200,requestId);}
        catch(Exception e){throw new Failure("stream_incomplete",200,requestId);}
    }
}
