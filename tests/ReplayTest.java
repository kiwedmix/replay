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
        require(exported.equals(s.title + "\n\n" + restored.narrative() + "\n"), "Screen and export use the same prose");
        require(exported.contains(first) && !exported.contains("Подслушать разговор")
                && !exported.contains(s.draft) && !exported.contains("Внимательно осмотреться"), "Export hides chosen and unchosen actions");
        require(!demo.next(d,s,"Подслушать разговор").scene().equals(demo.next(d,s,"Покинуть место").scene()),
                "Demo uses the action even though it doesn't echo it");
        ArrayList<Story.Person> library = new ArrayList<>(List.of(p));
        Story savedCast = new Story("snapshot","Снимок","1907","Порт","",library,0);
        library.clear();
        require(savedCast.people.get(0).equals(p), "Existing novel retains a card removed from the library");
        String oldDemoSuffix = "Всё стихло. Остался след, который можно проверить сейчас, пока о нём не узнал никто другой.";
        String oldScene = "Анна действует: «Нажать».\n\n" + oldDemoSuffix;
        savedCast.turns.add(new Story.Turn("Нажать",oldScene,List.of("A","B","C","D")));
        require(savedCast.narrative().equals(oldDemoSuffix), "Legacy demo echo hidden without editing stored history");
        require(savedCast.turns.get(0).scene().equals(oldScene), "Legacy stored data unchanged");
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
        String paste="Имя: Ида\n- Возраст — 31\nПрофессия: следователь\nПредыстория: выросла у маяка.";
        Story.Person parsed=Backlog.parseCard(new Story.Person("","30","",paste));
        require(parsed.name().equals("Ида") && parsed.age().equals("30") && parsed.job().equals("следователь")
                && parsed.notes().equals(paste),"Card parser only fills blank fields and preserves original text");
        Story.Person unknown=Backlog.parseCard(new Story.Person("","","","Она долго жила в порту."));
        require(unknown.name().isBlank() && unknown.age().isBlank(),"No invented fields");
        String before=restored.narrative();
        Story branch=restored.branch("branch","Другая ветка",1);
        require(branch.turns.size()==1 && branch.draft.isEmpty() && restored.narrative().equals(before),"Branch truncates only the new copy");
        restored.replacePerson(0,parsed);
        require(restored.context().getString("player").equals("Ида") && restored.narrative().equals(before)
                && branch.people.get(0).equals(p), "Story-only card edit preserves prose, cast snapshot and branch");
        var matches=Backlog.similar(s,List.of(s,branch,restored,new Story("other","Где-то","2300","Пустыня","",List.of(parsed),0)));
        require(matches.size()==1 && matches.get(0).story()==branch && matches.get(0).reason().contains("эпоха"),
                "Similarity excludes self and unrelated novels");
        require(restored.exportMarkdown().startsWith("# Чужие письма\n\n") && restored.exportMarkdown().contains(before)
                && !restored.exportMarkdown().contains("Подслушать разговор"),"Markdown contains only prose and title");
        JSONObject backup=Backlog.backup(List.of(restored,branch),List.of(parsed));
        Backlog.Backup decoded=Backlog.readBackup(new JSONObject(backup.toString()));
        require(decoded.stories().get(0).narrative().equals(before)
                && decoded.library().equals(List.of(parsed)) && !backup.toString().contains("fixture-not-a-key"),"Backup round-trip without keys");
        try {
            Backlog.readBackup(Story.object("format","different","version",1));
            throw new AssertionError("Invalid backup was accepted");
        } catch(IllegalArgumentException expected) { }
        System.out.println("Replay tests passed: manual opening, options, persistence, shared prose and TXT, legacy demo, character retention, mock providers, retry, card parsing/edits, branches, similarity, Markdown, local backup.");
    }
}
