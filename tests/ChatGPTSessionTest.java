package io.github.kiwedmix.replay;

import org.json.*;
import java.util.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.interfaces.RSAPublicKey;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Offline-only acceptance fixtures for the official public OAuth client. */
public final class ChatGPTSessionTest {
    private static void yes(boolean value,String label){if(!value)throw new AssertionError(label);}
    interface Checked {void run()throws Exception;}
    private static void fails(String code,Checked fn)throws Exception{
        try{fn.run();throw new AssertionError("Expected "+code);}
        catch(ChatGPTSession.Failure ex){yes(code.equals(ex.code()),"expected "+code+" got "+ex.code());}
    }
    private static final class MemoryStore implements ChatGPTSession.Store {
        JSONObject state=new JSONObject(); 
        public JSONObject load(){return new JSONObject(state.toString());}
        public void save(JSONObject value){state=new JSONObject(value.toString());}
    }
    private static Map<String,String> form(String data){
        LinkedHashMap<String,String> result=new LinkedHashMap<>();
        for(String pair:data.split("&")){
            String[] p=pair.split("=",2);result.put(URLDecoder.decode(p[0],StandardCharsets.UTF_8),URLDecoder.decode(p[1],StandardCharsets.UTF_8));
        }
        return result;
    }
    private static String sign(KeyPair key,String client,String nonce,String issuer,long exp)throws Exception{
        long now=System.currentTimeMillis()/1000;
        JSONObject jwt=Story.object("iss",issuer,"aud",client,"sub","synthetic-subject","email","fixture@example.invalid",
                "email_verified",true,"iat",now,"exp",exp,"nonce",nonce);
        String h=ChatGPTSession.b64(Story.object("alg","RS256","kid","fixture").toString().getBytes(StandardCharsets.UTF_8));
        String p=ChatGPTSession.b64(jwt.toString().getBytes(StandardCharsets.UTF_8));
        Signature signature=Signature.getInstance("SHA256withRSA");signature.initSign(key.getPrivate());
        signature.update((h+"."+p).getBytes(StandardCharsets.US_ASCII));
        return h+"."+p+"."+ChatGPTSession.b64(signature.sign());
    }
    private static JSONObject jwks(KeyPair key){
        RSAPublicKey pub=(RSAPublicKey)key.getPublic();
        return Story.object("keys",new JSONArray().put(Story.object("kty","RSA","alg","RS256","use","sig","kid","fixture",
                "n",ChatGPTSession.b64(pub.getModulus().toByteArray()),"e",ChatGPTSession.b64(pub.getPublicExponent().toByteArray()))));
    }
    private static final class FakeWire implements ChatGPTSession.Wire {
        final KeyPair key; Map<String,String> auth; String client="oaiapp_fixture";
        String scope=ChatGPTSession.SCOPES;
        int codeCalls,refreshCalls,modelCalls,streams,revokeCalls;
        volatile boolean failStream=false;JSONObject payload;String streamBody="OK";
        FakeWire(KeyPair key){this.key=key;}
        public ChatGPTSession.Reply json(String url,String method,String bearer,String type,String body)throws Exception {
            if(url.equals(ChatGPTSession.TOKEN)){
                yes("POST".equals(method)&&bearer.isEmpty()&&type.equals("application/x-www-form-urlencoded"),"token method no bearer");
                Map<String,String> p=form(body);yes(client.equals(p.get("client_id")),"issued client");
                yes(ChatGPTSession.RESOURCE.equals(p.get("resource"))&&!p.containsKey("client_secret")&&!p.containsKey("scope"),"resource no secret/scope");
                if(p.get("grant_type").equals("authorization_code")){
                    codeCalls++;
                    yes(p.get("redirect_uri").equals(auth.get("redirect_uri")),"exact redirect");
                    yes(ChatGPTSession.challenge(p.get("code_verifier")).equals(auth.get("code_challenge")),"PKCE S256");
                    yes("dummy-code".equals(p.get("code")),"validated code");
                    String signed=sign(key,client,auth.get("nonce"),ChatGPTSession.ISSUER,System.currentTimeMillis()/1000+3600);
                    if(!scope.contains("offline_access"))return ok(Story.object("scope",scope,"id_token",signed));
                    return ok(Story.object("access_token","mock-access","refresh_token","mock-refresh","token_type","Bearer",
                            "expires_in",1,"scope",scope,"id_token",signed));
                }
                yes(p.get("grant_type").equals("refresh_token")&&p.get("refresh_token").equals("mock-refresh"),"refresh form");
                refreshCalls++;return ok(Story.object("access_token","rotated-access","refresh_token","rotated-refresh","token_type","Bearer","expires_in",3600,"scope",scope));
            } 
            if(url.equals(ChatGPTSession.JWKS)){yes(bearer.isEmpty(),"JWKS no token");return ok(jwks(key));}
            if(url.equals(ChatGPTSession.MODELS)){
                modelCalls++;yes("rotated-access".equals(bearer),"rotating bearer");
                return ok(Story.object("models",new JSONArray().put(Story.object("visibility","list","slug","fixture-model","display_name","Visible model"))
                        .put(Story.object("visibility","hidden","slug","hidden","display_name","Hidden model"))));
            }
            if(url.equals(ChatGPTSession.DISCOVERY))return ok(Story.object("issuer",ChatGPTSession.ISSUER,"revocation_endpoint",ChatGPTSession.ISSUER+"/api/accounts/oauth/revoke"));
            if(url.equals(ChatGPTSession.ISSUER+"/api/accounts/oauth/revoke")){
                revokeCalls++;
                Map<String,String> p=form(body);
                yes(client.equals(p.get("client_id"))&&"rotated-refresh".equals(p.get("token"))&&"refresh_token".equals(p.get("token_type_hint")),"revoke rotates");
                return new ChatGPTSession.Reply(200,"","");
            }
            throw new AssertionError("Unexpected endpoint");
        }
        public String stream(String url,String bearer,JSONObject request)throws Exception{
            yes(ChatGPTSession.RESPONSES.equals(url)&&"rotated-access".equals(bearer),"fixed Responses endpoint");
            streams++;payload=request;
            if(failStream)throw new ChatGPTSession.Failure("subscription_sharing_usage_limit_exceeded",429,"request-fixture");
            return streamBody;
        }
        private ChatGPTSession.Reply ok(JSONObject body){return new ChatGPTSession.Reply(200,body.toString(),"");}
    }
    private static void callback(URI uri,String state,String client)throws Exception {
        try(Socket socket=new Socket("127.0.0.1",uri.getPort())){
            socket.setSoTimeout(3000);
            String query="state="+URLEncoder.encode(state,StandardCharsets.UTF_8)+"&code=dummy-code"
                    +(client.isEmpty()?"":"&client_id="+client);
            String request="GET "+uri.getPath()+"?"+query+" HTTP/1.1\r\nHost: 127.0.0.1:"+uri.getPort()+"\r\nConnection: close\r\n\r\n";
            socket.getOutputStream().write(request.getBytes(StandardCharsets.US_ASCII));socket.getOutputStream().flush();
            socket.getInputStream().readAllBytes();
        }
    }
    private static void authorize(ChatGPTSession session,FakeWire wire,boolean fresh,String returnedClient,boolean wrongState)throws Exception{
        URI authorization=URI.create(session.beginSignIn(fresh));
        yes(authorization.getScheme().equals("https")&&authorization.getHost().equals("auth.openai.com"),"official browser only");
        wire.auth=form(authorization.getRawQuery());
        String id=wire.auth.get("client_id");
        yes(id.equals(fresh?"dynamic_agent_client":wire.client),"client registration/reuse");
        yes(ChatGPTSession.SCOPES.equals(wire.auth.get("scope")),"all requested scopes");
        yes("S256".equals(wire.auth.get("code_challenge_method"))&&wire.auth.get("nonce").length()>20,"fresh challenge nonce");
        yes(wire.auth.get("ext_agent_host_id").startsWith("urn:uuid:"),"stable opaque host");
        yes(fresh=="Replay".equals(wire.auth.get("agent_name_hint")),"name hint only dynamic");
        URI cb=URI.create(wire.auth.get("redirect_uri"));
        yes("127.0.0.1".equals(cb.getHost())&&cb.getPath().equals("/auth/callback")&&cb.getPort()>0,"literal loopback");
        FutureTask<Void> task=new FutureTask<>(()->{session.finishSignIn();return null;});
        Thread t=new Thread(task);t.setDaemon(true);t.start();
        try {
            if(wrongState){int count=wire.codeCalls;callback(cb,"invalid-state",returnedClient);yes(wire.codeCalls==count,"bad state never exchanged");}
            callback(cb,wire.auth.get("state"),returnedClient);task.get(5,TimeUnit.SECONDS);
        }finally{session.cancelSignIn();}
    }
    private static String parse(String s)throws Exception{return ChatGPTSession.parseSse(new ByteArrayInputStream(s.getBytes(StandardCharsets.UTF_8)),"test",System.nanoTime()+TimeUnit.SECONDS.toNanos(10));}
    public static void main(String[] args)throws Exception{
        KeyPairGenerator gen=KeyPairGenerator.getInstance("RSA");gen.initialize(2048);KeyPair key=gen.generateKeyPair();
        long now=System.currentTimeMillis()/1000;
        JSONObject claims=ChatGPTSession.verifyIdentity(sign(key,"oaiapp_fixture","nonce",ChatGPTSession.ISSUER,now+60),jwks(key),"oaiapp_fixture","nonce",now);
        yes("synthetic-subject".equals(claims.optString("sub")),"verified JWT");
        fails("invalid_identity",()->ChatGPTSession.verifyIdentity(sign(key,"oaiapp_fixture","nonce",ChatGPTSession.ISSUER,now+60),jwks(key),"oaiapp_fixture","bad",now));
        fails("invalid_identity",()->ChatGPTSession.verifyIdentity(sign(key,"oaiapp_other","nonce",ChatGPTSession.ISSUER,now+60),jwks(key),"oaiapp_fixture","nonce",now));
        fails("invalid_identity",()->ChatGPTSession.verifyIdentity(sign(key,"oaiapp_fixture","nonce",ChatGPTSession.ISSUER,now-100),jwks(key),"oaiapp_fixture","nonce",now));
        KeyPair other=gen.generateKeyPair();
        fails("invalid_identity",()->ChatGPTSession.verifyIdentity(sign(other,"oaiapp_fixture","nonce",ChatGPTSession.ISSUER,now+60),jwks(key),"oaiapp_fixture","nonce",now));
        String delta="data: {\"type\":\"response.output_text.delta\",\"delta\":\"{\\\"ok\\\":\"}\n\n";
        String delta2="data: {\"type\":\"response.output_text.delta\",\"delta\":\"true}\"}\n\n";
        String done="data: {\"type\":\"response.completed\",\"response\":{\"status\":\"completed\"}}\n\n";
        yes("{\"ok\":true}".equals(parse(delta+delta2+done)),"SSE complete");
        yes(ChatGPTSession.INFERENCE_IDLE_MS==180_000 && ChatGPTSession.INFERENCE_DEADLINE_NS==TimeUnit.MINUTES.toNanos(8),"Extended but bounded response deadline");
        fails("stream_timeout",()->ChatGPTSession.parseSse(new ByteArrayInputStream((delta+done).getBytes(StandardCharsets.UTF_8)),"fixture",System.nanoTime()-1));
        fails("stream_timeout",()->ChatGPTSession.parseSse(new InputStream(){
            @Override public int read()throws IOException{throw new java.net.SocketTimeoutException("fixture");}
        },"fixture",System.nanoTime()+TimeUnit.SECONDS.toNanos(5)));
        String canonical="data: "+Story.object("type","response.completed","response",Story.object("status","completed","output",new JSONArray().put(Story.object("type","reasoning")).put(Story.object("type","message","content",new JSONArray().put(Story.object("type","output_text","text","Привет, Astra!")))))).toString()+"\n\n";
        yes("Привет, Astra!".equals(parse(canonical)),"complete output without deltas");
        // More than 2 MiB of valid transport framing is not more than 2 MiB of prose.
        String verbose=(":"+"x".repeat(900_000)+"\n\n").repeat(3);
        yes("Привет, Astra!".equals(parse(verbose+canonical)),"Long valid transport framing survives");
        fails("response_too_large",()->parse((":"+"x".repeat(950_000)+"\n\n").repeat(9)+canonical));
        fails("response_too_large",()->parse("data: "+Story.object("type","response.output_text.delta","delta","x".repeat(1_048_576))+"\n\n"+done));

        yes("Привет, Astra!".equals(parse(delta+canonical)),"authoritative final output replaces delta");
        yes("Привет, Astra!".equals(parse("\uFEFF: heartbeat\r\n\r\nevent: response.completed\r\n"+canonical.replace("\n","\r\n"))),"event name, BOM, CRLF");
        yes("Привет, Astra!".equals(parse(canonical.stripTrailing())),"terminal JSON at EOF");
        yes("Final".equals(parse("data: "+Story.object("type","response.output_text.done","text","Final")+"\n\n"+done)),"done text fallback");
        fails("stream_no_text",()->parse(done));
        fails("stream_malformed",()->parse("<html>not an event stream</html>"));
        fails("stream_malformed",()->parse("data: {bad json\n\n"));
        fails("stream_refusal",()->parse("data: "+Story.object("type","response.refusal.delta","delta","No")+"\n\n"+done));
        fails("stream_refusal",()->parse("data: "+Story.object("type","response.completed","response",Story.object("status","completed","output",new JSONArray().put(Story.object("type","message","content",new JSONArray().put(Story.object("type","refusal","refusal","No"))))))+"\n\n"));
        fails("response_incomplete",()->parse(delta+"data: "+Story.object("type","response.incomplete","response",Story.object("status","incomplete"))+"\n\n"));

        fails("stream_incomplete",()->parse(delta+"data: [DONE]\n\n"));
        fails("subscription_sharing_usage_limit_exceeded",()->parse(delta+"data: {\"type\":\"response.failed\",\"response\":{\"error\":{\"code\":\"subscription_sharing_usage_limit_exceeded\"}}}\n\n"));
        MemoryStore disk=new MemoryStore();FakeWire wire=new FakeWire(key);
        ChatGPTSession session=new ChatGPTSession(disk,wire);
        fails("not_connected",()->session.listModels());
        authorize(session,wire,true,wire.client,true);
        yes(session.isAuthorized()&&session.activeAccountId().equals(wire.client),"grant and profile saved");
        yes(session.consumeFirstUsageNotice()&&!session.consumeFirstUsageNotice(),"welcome once");
        String host=wire.auth.get("ext_agent_host_id");yes(session.listModels().size()==1,"only visible models");
        yes(wire.refreshCalls==1&&disk.state.getJSONObject("profiles").getJSONObject(wire.client).getString("refresh_token").equals("rotated-refresh"),"atomic refresh rotation");
        Models models=new Models((u,k,r)->{throw new AssertionError("Never fallback to key provider");});
        models.setChatGPTSession(session);models.check(new Models.Settings(Models.CHATGPT,"fixture-model",""));
        yes(wire.streams==1&&wire.payload.optBoolean("stream")&&!wire.payload.optBoolean("store",true)
                &&wire.payload.has("instructions")&&wire.payload.optJSONArray("input")!=null&&!wire.payload.has("max_output_tokens")
                &&!wire.payload.has("messages"),"official request only");
        wire.failStream=true;fails("subscription_sharing_usage_limit_exceeded",()->models.check(new Models.Settings(Models.CHATGPT,"fixture-model","")));
        yes(wire.streams==2,"no automatic inference retry");wire.failStream=false;
        // Plan Usage, the user's actual provider path, accepts a long valid scene
        // independently of the 0/0 word range (and without another inference).
        Story.Person player=new Story.Person("Mira","29","","");
        java.util.List<String> options=java.util.List.of("A","B","C","D");
        Story novel=new Story("long-plan","Long plan","","","First",java.util.List.of(player),0);
        novel.turns.add(new Story.Turn("","First",options));
        novel.contextBudgetEnabled=false;novel.contextWindow=2048;
        for(int i=1;i<=5;i++)novel.turns.add(new Story.Turn("Wait","Post "+i+" "+"The archive is quiet. ".repeat(600),options));
        String action="She waits.",reaction=String.join("\n\n",java.util.Collections.nCopies(14,"The rain falls. ".repeat(100).strip()));
        wire.streamBody=Story.object("action_prose",action,"reaction_prose",reaction,"options",new JSONArray(options)).toString();
        Story.Turn longPost=models.next(new Models.Settings(Models.CHATGPT,"fixture-model",""),novel,"Wait");
        yes(longPost.scene().equals(action+"\n\n"+reaction)&&wire.streams==3
                &&!wire.payload.has("max_output_tokens"),"Long Plan Usage reply preserved in one request");
        yes(wire.payload.getString("instructions").contains(Models.CANON_RULES),"Canon rule reaches actual Plan Usage instructions");
        JSONObject fullPayload=new JSONObject(wire.payload.getJSONArray("input").getJSONObject(0).getString("content")).getJSONObject("context");
        yes(fullPayload.getJSONArray("history").length()==6&&fullPayload.getInt("omitted_history_posts")==0,"Plan Usage receives all posts with budgeting off");
        wire.streamBody="OK";

        yes(session.signOut()&&wire.revokeCalls==1&&!session.isAuthorized(),"revoked and disconnected");
        JSONObject saved=disk.state.getJSONObject("profiles").getJSONObject(wire.client);
        yes(!saved.has("refresh_token")&&!saved.has("access_token")&&!saved.has("id_token")&&saved.optString("sub").equals("synthetic-subject"),"logout retains only identity/registration");
        // New runtime preserves host/issued ID. A valid identity with denied direct scope may not infer.
        ChatGPTSession again=new ChatGPTSession(disk,wire);
        wire.scope="openid profile email offline_access resource.invoke";
        authorize(again,wire,false,"",false);
        yes(host.equals(wire.auth.get("ext_agent_host_id"))&&!again.isAuthorized()&&!wire.auth.containsKey("prompt"),"reused registration, withheld permission");
        fails("plan_not_granted",()->again.listModels());yes(wire.streams==3,"no inference on denied scope");
        URI reconsent=URI.create(again.beginSignIn(false));
        yes("consent".equals(form(reconsent.getRawQuery()).get("prompt")),"explicit reconsent after denied scope");again.cancelSignIn();
        wire.scope="openid profile email";
        authorize(again,wire,false,"",false);
        yes(!again.isAuthorized()&&again.email().equals("fixture@example.invalid"),"identity-only sign-in retained");
        System.out.println("ChatGPT OAuth fixtures passed (offline synthetic loopback, RSA verification, scopes, refresh, SSE, revoke).");
    }
}
