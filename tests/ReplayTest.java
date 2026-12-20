package io.github.kiwedmix.replay;

import java.io.IOException;
import java.util.*;
import org.json.*;

final class ReplayTest {
    private static void require(boolean good,String name) {
        if(!good) throw new AssertionError(name);
    }
    private static JSONObject response(JSONObject data) {
        return Story.object("choices",new JSONArray().put(Story.object("message",Story.object("content",data.toString()))));
    }
    private static void rejects(Runnable x) {
        try {x.run();} catch (IllegalArgumentException expected) {return;}
        throw new AssertionError("Invalid response was accepted");
    }
    public static void main(String[] args) throws Exception {
        Story.Person p=new Story.Person("Анна","28","Архивист","Говорит коротко.");
        Story s=new Story("novel-1","Чужие письма","1907","Ночной порт","Встреча в архиве",List.of(p),0);
        Models demo=new Models((u,k,r)->{throw new AssertionError("Demo called the network");});
        Models.Settings d=new Models.Settings(Models.DEMO,"","");
        String first="За дверью шептались.";
        s.turns.add(demo.opening(d,s,first));
        require(s.turns.get(0).scene().equals(first), "Manual first post preserved");
        require(s.turns.get(0).options().size()==4,"Four opening options");
        s.turns.add(demo.next(d,s,"Подслушать разговор"));
        s.draft="Осмотреть записку";
        Story restored=Story.read(new JSONObject(s.json().toString()));
        require(restored.draft.equals(s.draft) && restored.turns.equals(s.turns),"Round-trip and draft");
        require(restored.people.get(0).equals(p), "Round-trip character fields");
        String exported=restored.exportText();
        require(exported.contains(first) && exported.contains("Подслушать разговор")
                && !exported.contains(s.draft) && !exported.contains("Внимательно осмотреться"), "Export only completed narrative");
        rejects(()->new Story.Turn("","scene",List.of("A","B","C")));
        rejects(()->new Story.Turn("","scene",List.of("A","B","C","A")));
        rejects(()->new Story.Turn("","scene",List.of("A","B","C"," ")));
        StringBuilder hits=new StringBuilder();
        Models stub=new Models((u,k,r)->{
            hits.append(u.getHost()).append(" ");
            require(k.equals("fixture-not-a-key"),"Fixture key");
            String content=r.getJSONArray("messages").getJSONObject(1).getString("content");
            if(content.contains("\"check\"")){
                require(!content.contains("Анна") && !content.contains("писем"),"Health check sends no story");
                return response(Story.object("ok",true));
            }
            require(content.contains("Анна") && content.contains("Подслушать"), "Context preserved after switching provider");
            return response(Story.object("scene","Записка оказалась пустой.","options",new JSONArray(List.of("A","B","C","D"))));
        });
        Models.Settings groq=new Models.Settings(Models.GROQ,"openai/gpt-oss-120b","fixture-not-a-key");
        Models.Settings router=new Models.Settings(Models.ROUTER,"openrouter/free","fixture-not-a-key");
        stub.check(groq);
        Story.Turn candidate=stub.next(router,restored,"Осмотреть записку");
        require(candidate.options().size()==4 && hits.toString().equals("api.groq.com openrouter.ai "),"Provider routing");
        Models bad=new Models((u,k,r)->{throw new IOException("fixture 429");});
        try {bad.next(groq,restored,restored.draft); throw new AssertionError("Failure did not reach caller");}
        catch(IOException expected) { require(restored.turns.size()==2 && restored.draft.equals("Осмотреть записку"),"Failed request left state intact"); }
        restored.turns.add(candidate);
        require(restored.turns.size()==3,"Retry adds only the successful turn");
        System.out.println("Replay tests passed: manual opening, options, persistence, plaintext export, mock provider routing, private health check, failure and retry.");
    }
}
