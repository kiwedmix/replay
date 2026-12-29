package io.github.kiwedmix.replay;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;
import org.json.*;

/** Synthetic hostile inputs only; no live provider and no private story data. */
public final class JsonGuardTest {
    interface Checked{void run()throws Exception;}
    static void yes(boolean condition,String name){if(!condition)throw new AssertionError(name);}
    static void reject(Checked action,String name)throws Exception{
        try{action.run();throw new AssertionError("accepted "+name);}
        catch(IOException expected){}
    }
    static String nested(int n){
        return "{\"value\":"+"[".repeat(n)+"null"+"]".repeat(n)+"}";
    }
    public static void main(String[] args)throws Exception{
        yes(nested(63).equals(JsonGuard.object(nested(63),1024)),"depth64 accepted");
        reject(()->JsonGuard.object(nested(64),1024),"depth65");
        String hostile=nested(10000);
        reject(()->JsonGuard.object(hostile,1_048_576),"deep nesting within byte budget");
        String valid=" {\"story\":\"[ { } ] \\\" \\\\ \\u00df \\n\", \"n\": -1.2e+2, \"b\":true,\"z\":null} ";
        yes(JsonGuard.object(valid,1024).equals(valid),"ignore quoted braces; valid escapes and number");
        yes(JsonGuard.object("\uFEFF{\"ok\":true}",1024).equals("{\"ok\":true}"),"optional BOM");
        for(String invalid:new String[]{
            "{\"x\":\"unfinished}", "{\"x\":\"\\q\"}", "{\"x\":\"\\u12xx\"}", "{\"x\":\"".concat("\n").concat("\"}"),
            "{\"x\": [1}}", "{'hidden\"': [[ ]]}","{/* comment */ \"x\":0}","{#x\n\"x\":0}","{\"ok\":true}{}","[]","{}x"
        })reject(()->JsonGuard.object(invalid,1024),"malformed input");
        reject(()->JsonGuard.object(valid,8),"character budget");
        reject(()->JsonGuard.object("{\"n\":"+"9".repeat(1001)+"}",4096),"numeric literal budget");
        yes(JsonGuard.object("{\"n\":1e-123}",1024).contains("1e-123"),"normal numeric exponent");
        // Exercise the precise SSE parser entry point before JSONObject allocation.
        String event="data: "+hostile+"\n\n";
        try{
            ChatGPTSession.parseSse(new ByteArrayInputStream(event.getBytes(StandardCharsets.UTF_8)),"synthetic",System.nanoTime()+TimeUnit.SECONDS.toNanos(2));
            throw new AssertionError("hostile SSE accepted");
        }catch(ChatGPTSession.Failure e){yes("stream_malformed".equals(e.code()),"safe SSE failure");}
        Models malicious=new Models((url,key,request)->Story.object("choices",new JSONArray().put(
                Story.object("message",Story.object("content",hostile)))));
        reject(()->malicious.check(new Models.Settings(Models.GROQ,"mock-model","mock-key")),"provider model JSON");
        Models legitimate=new Models((url,key,request)->Story.object("choices",new JSONArray().put(
                Story.object("message",Story.object("content","{\"ok\":true}")))));
        legitimate.check(new Models.Settings(Models.GROQ,"mock-model","mock-key"));
        System.out.println("JSON guard fixtures passed (bounded depths, quoted syntax, provider JSON, hostile SSE).");
    }
}
