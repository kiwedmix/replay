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
    private static void storyLanguageAndEditor() throws Exception {
        Story.Person actor=new Story.Person("Mira","28","","","","AA==",
                Story.Person.parseLanguages(" English, Deutsch, english, 日本語, "));
        require(actor.languages().equals(List.of("English","Deutsch","日本語")),"Character languages trim and deduplicate without losing arbitrary names");
        require(Story.Person.read(actor.json()).equals(actor)&&!actor.profile().has("avatar"),"Backups keep languages and prompts omit avatar");
        Story novel=new Story("lang","Test","","","Original opening",List.of(actor),0);
        novel.language="en"; novel.formattingEnabled=false;
        List<String> options=List.of("A","B","C","D");
        String literalRule="A **bold** room.\r\n"+StoryEditor.SEPARATOR+"\r\n\\"+StoryEditor.SEPARATOR+"\r\n";
        Story.Turn initial=new Story.Turn("",literalRule,options);
        Story.Turn second=new Story.Turn("Knock","A *quiet* answer.",options);
        Story.Turn alternate=new Story.Turn("Knock","Another answer.",options);
        novel.turns.add(initial);novel.turns.add(second);
        require(novel.addRevision(alternate),"Valid alternate accepted");
        novel.selectRevision(0);
        Story.Revisions original=novel.revisionSnapshot();
        String editor=StoryEditor.exportText(novel);
        StoryEditor.Snapshot storage=StoryEditor.snapshot(novel);
        StoryEditor.apply(novel,editor);
        require(novel.turns.get(0).equals(initial)&&novel.revisionSnapshot().equals(original),"Unchanged editor round-trips CRLF and reserved lines");
        rejects(()->StoryEditor.apply(novel,"First only."));
        rejects(()->StoryEditor.apply(novel,"Missing blank separators.\n"+StoryEditor.SEPARATOR+"\nBroken."));
        rejects(()->StoryEditor.apply(novel,editor+"\n\n"+StoryEditor.SEPARATOR+"\n\nUnwanted extra post."));
        rejects(()->StoryEditor.apply(novel,editor.replace(second.scene(),"")));
        require(novel.turns.get(0).equals(initial)&&novel.revisionSnapshot().equals(original),"Invalid whole text never partially edits");
        StoryEditor.apply(novel,editor.replace(second.scene(),alternate.scene()));
        require(novel.turns.get(1).answer().equals(second.answer())&&novel.turns.get(1).options().equals(options)&&novel.revisionCount()==2,"Edits preserve reply, options and alternate");
        Story restored=Story.read(novel.json());
        require(restored.revisionCount()==2&&restored.language.equals("en")&&!restored.formattingEnabled,"Manual duplicate prose versions persist");
        StoryEditor.restore(novel,storage);
        require(novel.revisionSnapshot().equals(original),"Failed save can restore exact versions");
        StoryEditor.apply(novel,"First.\r\n\r\n"+StoryEditor.SEPARATOR+"\r\n\r\nSecond.");
        require(novel.turns.get(0).scene().equals("First.")&&novel.point.equals("First.")&&novel.turns.get(1).scene().equals("Second."),"Whole-document CRLF separator accepted");
        StoryEditor.restore(novel,storage);
        require(!novel.exportText().contains("**bold**")&&novel.exportMarkdown().contains("**bold**")
                &&novel.json().getJSONArray("turns").getJSONObject(0).getString("scene").contains("**bold**"),"TXT presentation off strips styling only; Markdown/backup preserve raw");
        require(novel.point.equals("Original opening")&&StoryEditor.SEPARATOR.length()==24,"Rollback preserves the original opening; separator fits narrow slots");
        require(novel.exportDetails().contains("Languages: English, Deutsch, 日本語"),"English details list character languages");
        novel.language="de";
        require(novel.exportDetails().contains("Sprachen: English, Deutsch, 日本語"),"German details localize the languages label");
        novel.language="ru";
        require(novel.exportDetails().contains("Языки: English, Deutsch, 日本語"),"Russian details localize the languages label");
        novel.language="en";
        Story legacy=new Story("legacy-editor","Legacy","","","Opening",List.of(new Story.Person("Mira","28","","")),0);
        legacy.turns.add(new Story.Turn("","Opening",options));
        Story.Turn echoed=new Story.Turn("Стучать","Мира действует: «Стучать».\n\nС другой стороны донёсся короткий стук. Кто-то явно пытался привлечь внимание, не выдавая себя.",options);
        legacy.turns.add(echoed);
        String cleanLegacy=StoryEditor.exportText(legacy);
        require(!cleanLegacy.contains("Стучать")&&cleanLegacy.contains("короткий стук"),"Editor shows visible prose without the known legacy echo");
        StoryEditor.apply(legacy,cleanLegacy);
        require(legacy.turns.get(1)==echoed,"Saving unchanged visible legacy prose preserves original raw data");
        require(!legacy.exportDetails().contains("Языки:"),"Details omit languages when none are recorded");
        Story fork=novel.branch("fork-format","Another",2);
        require(fork.language.equals("en")&&!fork.formattingEnabled&&fork.people.get(0).languages().equals(actor.languages()),"Branches retain locale and formatting");
        JSONObject old=novel.json(); old.remove("language");old.remove("formattingEnabled");
        Story defaults=Story.read(old);
        require(defaults.language.equals("ru")&&defaults.formattingEnabled&&Story.Person.read(new JSONObject()).languages().isEmpty(),"Old backups keep safe defaults");

        StoryMarkup.Styled read=StoryMarkup.parse("## Title\n**bold *inside*** and ~~strike~~.\n> Quote\n\\*literal\\*");
        require(read.text().equals("Title\nbold inside and strike.\nQuote\n*literal*"),"Markup rendering plain text and nested emphasis");
        require(read.spans().stream().anyMatch(span->span.kind()==StoryMarkup.Kind.BOLD
                &&read.text().substring(span.start(),span.end()).equals("bold inside")),"Bold uses precise UTF-16 indices");
        require(read.spans().stream().anyMatch(span->span.kind()==StoryMarkup.Kind.ITALIC
                &&read.text().substring(span.start(),span.end()).equals("inside")),"Nested italics use precise offsets");

        Models.Settings d=new Models.Settings(Models.DEMO,"","");
        Models demo=new Models((u,k,r)->{throw new AssertionError("Demo called provider");});
        require(demo.opening(d,novel,"First").options().get(0).equals("Take a close look around"),"Options follow English story, not UI");
        require(demo.next(d,novel,"Сказать: «Guten Morgen»").scene().contains("— Guten Morgen"),"Foreign direct quote survives English story");
        novel.language="de";
        require(demo.next(d,novel,"Fragen, wer da ist").scene().contains("— Wer ist da?"),"German story gets German demonstration dialogue");
        require(demo.generateOpening(d,"Titel","1890","Hafen",List.of(actor),actor,List.of(),"de",false).contains("Regen"),"German opening generation");
        require(demo.randomWorld(d,"test","de").notes().length()>20,"German demo world valid");
        Models mock=new Models((url,key,request)->{
            JSONArray messages=request.getJSONArray("messages");
            String system=messages.getJSONObject(0).getString("content");
            JSONObject input=new JSONObject(messages.getJSONObject(1).getString("content"));
            require(system.contains("немецком (de)")&&system.contains("**полужирный**"),"Provider always receives chosen language and markup instructions");
            JSONObject context=input.getJSONObject("context");
            require(context.getString("language").equals("de")&&!context.has("formattingEnabled"),"Presentation flag not sent to model");
            require(context.getJSONArray("people").getJSONObject(0).getJSONArray("languages").length()==3,"Provider receives character languages");
            return response(Story.object("action_prose","Mira bleibt stehen.","reaction_prose","Es wird *still*.","options",new JSONArray(options)));
        });
        Models.Settings fake=new Models.Settings(Models.GEMINI,"fixture","fake-key");
        require(mock.next(fake,novel,"Abwarten").scene().contains("*still*"),"Provider markdown stays raw while display off");
        // Negated actions in the selected or another language must not be mistaken for spoken dialogue.
        // Another character may still speak in reaction_prose, including on regeneration.
        for(String silent:List.of("Nicht sagen","Nichts sagen","Sag nichts","Schweigen","Do not say anything",
                "Don't say anything","Say nothing","Stay silent")) {
            Story trial=new Story("silence","Test","","","First",List.of(actor),0);
            trial.language="de";
            trial.turns.add(new Story.Turn("","First",options));
            Models quiet=new Models((u,k,r)->response(Story.object("action_prose","Mira schweigt.",
                    "reaction_prose","Lenz blickt sie an.\n\n— Alles in Ordnung?", "options",new JSONArray(options))));
            Story.Turn accepted=quiet.next(fake,trial,silent);
            require(accepted.scene().contains("— Alles in Ordnung?"),"Silent action accepts NPC speech: "+silent);
            trial.turns.add(accepted);
            String before=trial.json().toString();
            Models invented=new Models((u,k,r)->response(Story.object("action_prose","Mira hebt den Kopf.\n\n— Ich bin hier.",
                    "reaction_prose","Lenz bleibt stehen.", "options",new JSONArray(options))));
            try { invented.next(fake,trial,silent); throw new AssertionError("Invented dialogue accepted: "+silent); }
            catch(IOException expected) { require(expected.getMessage().contains("без слов"),"Silent action error: "+silent); }
            try { invented.regenerate(fake,trial); throw new AssertionError("Invented regenerated dialogue accepted: "+silent); }
            catch(IOException expected) { require(expected.getMessage().contains("без слов"),"Silent regeneration error: "+silent); }
            require(trial.json().toString().equals(before),"Rejected generation must not mutate saved story");
            Models variation=new Models((u,k,r)->response(Story.object("action_prose","Mira bleibt wortlos.",
                    "reaction_prose","Lenz nickt.\n\n— Es ist spät.","options",new JSONArray(options))));
            require(variation.regenerate(fake,trial).scene().contains("— Es ist spät."),"Silent regeneration accepts NPC speech: "+silent);
        }
        for(String action:List.of("Sagen: „I’ll be back at dawn.“",
                "Do not answer the guard; say: „I’ll be back at dawn.“")) {
            Models positive=new Models((u,k,r)->response(Story.object("action_prose","Mira spricht.\n\n— I’ll be back at dawn.",
                    "reaction_prose","Lenz nickt.","options",new JSONArray(options))));
            require(positive.next(fake,novel,action).scene().contains("— I’ll be back at dawn."),
                    "Exact foreign dialogue in German story: "+action);
            try { mock.next(fake,novel,action); throw new AssertionError("Missing affirmative dialogue accepted: "+action); }
            catch(IOException expected) { require(expected.getMessage().contains("реплику"),"Affirmative speech still required"); }
            Story trial=new Story("speech","Test","","","First",List.of(actor),0);
            trial.language="de";
            trial.turns.add(new Story.Turn("","First",options));
            trial.turns.add(positive.next(fake,trial,action));
            Models alternateModel=new Models((u,k,r)->response(Story.object("action_prose","Mira flüstert.\n\n— I’ll be back at dawn.",
                    "reaction_prose","Lenz sieht auf.","options",new JSONArray(options))));
            require(alternateModel.regenerate(fake,trial).scene().contains("— I’ll be back at dawn."),
                    "Regeneration preserves exact foreign dialogue");
            String before=trial.json().toString();
            try { mock.regenerate(fake,trial); throw new AssertionError("Missing affirmative regenerated speech accepted"); }
            catch(IOException expected) { require(expected.getMessage().contains("реплику"),"Regenerated affirmative speech still required"); }
            require(trial.json().toString().equals(before),"Rejected affirmative regeneration leaves novel unchanged");
        }

    }

    private static void storyMemoryAndBudget()throws Exception{
        List<String> options=List.of("A","B","C","D");
        Story.Person actor=new Story.Person("Элиас","29","Архивист","Любит тишину");
        require(actor.id().equals("legacy-14bb0515daf95c9d"),"Cross-platform UTF8 FNV1a legacy person id");
        JSONObject oldPerson=actor.json();oldPerson.remove("id");
        require(Story.Person.read(oldPerson).id().equals(actor.id()),"Legacy backup stable ID");
        Story story=new Story("memory","Archive","1927","Old library","Rain",List.of(actor),0);
        story.settingId="world-1";story.contextWindow=8192;story.outputReserve=1024;
        MemoryNote secret=new MemoryNote("secret","Private fact","Marta carries the brass key.",List.of("key"),MemoryNote.CRITICAL,
                List.of(actor.id()),List.of(),List.of(),List.of("author"),true,0);
        MemoryNote relevant=new MemoryNote("ring","Silver ring","The silver ring belongs to Elias.",List.of("silver ring"),MemoryNote.ORDINARY,
                List.of(),List.of("world-1"),List.of(),List.of(actor.id()),true,0);
        MemoryNote irrelevant=new MemoryNote("garden","Garden","Tulips bloom.",List.of("tulip"),MemoryNote.ORDINARY,
                List.of(),List.of(),List.of("memory"),List.of(),true,0);
        MemoryNote manual=new MemoryNote("manual","Unlinked","Sealed envelope.",List.of(),MemoryNote.ORDINARY,
                List.of(),List.of(),List.of(),List.of(),true,0);
        story.snapshotMemory(List.of(secret,relevant,irrelevant,manual));
        require(story.notes.size()==3&&!story.notes.contains(manual),"Automatic snapshot only matches explicit links");
        require(story.importMemory(manual)&&!story.importMemory(manual),"Manual note import deduplicates by ID");
        story.snapshotMemory(List.of(secret.withEnabled(false)));
        require(story.notes.get(0).enabled(),"Refreshing linked library never overwrites local note");
        Story.Person updated=new Story.Person("Элиас II","29","Архивист","Любит тишину");
        story.replacePerson(0,updated);
        require(story.people.get(0).id().equals(actor.id()),"Editing profile preserves linkage ID");
        MemoryNote plot=new MemoryNote("plot","Past summary","The archive door was locked.",List.of(),MemoryNote.PLOT,
                List.of(),List.of(),List.of(),List.of("author"),true,2);
        MemoryNote disabled=new MemoryNote("off","Disabled critical","Disabled text must not be sent.",List.of(),MemoryNote.CRITICAL,
                List.of(),List.of(),List.of(),List.of(),false,0);
        for(int i=0;i<60;i++)story.turns.add(new Story.Turn(i==0?"":"Continue","Post "+i+" "+"A quiet hallway. ".repeat(100),options));
        MemoryNote currentPlot=new MemoryNote("plot-summary:memory:60","Current checkpoint","The wax seal changed.",List.of(),MemoryNote.PLOT,
                List.of(),List.of(),List.of(),List.of("author"),true,story.turns.size());
        MemoryNote olderCheckpoint=new MemoryNote("plot-summary:memory:3","Earlier checkpoint","The ledger was closed.",List.of(),MemoryNote.PLOT,
                List.of(),List.of(),List.of(),List.of("author"),true,3);
        story.importMemory(plot);story.importMemory(disabled);story.importMemory(olderCheckpoint);story.importMemory(currentPlot);
        String action="Inspect the silver ring";
        Models.Settings fake=new Models.Settings(Models.GEMINI,"fixture","dummy-key");
        MemoryContext.Preview preview=Models.previewContext(story,action);
        require(!preview.overBudget()&&preview.excludedPosts()>0&&preview.estimatedTokens()<=story.contextWindow,
                "Bounded context excludes old whole posts");
        JSONObject context=new JSONObject(preview.contextJson()).getJSONObject("context");
        JSONArray history=context.getJSONArray("history"),memory=context.getJSONArray("notes");
        require(history.length()>0&&history.length()+preview.excludedPosts()==story.turns.size(),"Contiguous history suffix");
        for(int i=0;i<history.length();i++)require(history.getJSONObject(i).getString("scene")
                .equals(story.turns.get(i+preview.excludedPosts()).scene()),"Never truncate a retained post");
        String memoryJson=memory.toString();
        require(memoryJson.contains(secret.text())&&memoryJson.contains(relevant.text())&&memoryJson.contains(plot.text())
                &&memoryJson.contains(currentPlot.text())&&!memoryJson.contains(olderCheckpoint.text())
                &&!memoryJson.contains(disabled.text())&&!memoryJson.contains(irrelevant.text()),"Critical, relevant ordinary and eligible plot selected; newest summary only; disabled/unrelated excluded");
        require(memory.getJSONObject(0).getJSONArray("knownBy").getString(0).equals("author")
                &&preview.systemPrompt().contains("Не раскрывай секреты")&&context.getJSONArray("people").getJSONObject(0).getString("id").equals(actor.id()),
                "Character IDs and author-only visibility explicitly encoded");
        String before=story.json().toString();
        int[] requests={0};
        Models mock=new Models((u,k,r)->{
            requests[0]++;
            require(r.getInt("max_tokens")==1024,"Reserved output enforced on Gemini request");
            String system=r.getJSONArray("messages").getJSONObject(0).getString("content");
            String payload=r.getJSONArray("messages").getJSONObject(1).getString("content");
            require(system.equals(preview.systemPrompt())&&payload.equals(preview.contextJson()),"Preview exactly matches live next request");
            return response(Story.object("action_prose","Элиас рассматривает кольцо.","reaction_prose","Дверь открывается.","options",new JSONArray(options)));
        });
        require(mock.next(fake,story,action).options().size()==4&&requests[0]==1&&before.equals(story.json().toString()),"Request does not mutate story or notes");
        Story branch=story.branch("branch-memory","Branch",3);
        require(branch.notes.contains(plot)&&branch.notes.contains(olderCheckpoint)&&!branch.notes.contains(currentPlot)&&branch.notes.contains(secret),"Branch excludes future plot, keeps earlier checkpoint and critical notes");
        require(Models.previewContext(branch,action).contextJson().contains(olderCheckpoint.text()),"Historical branch recovers earlier eligible summary");
        branch.invalidatePlotAfter(0);
        require(!branch.notes.stream().filter(n->n.id().equals(plot.id())).findFirst().orElseThrow().enabled()&&story.notes.contains(plot),
                "Historical edits disable stale summaries only in local story");
        Backlog.Backup backup=Backlog.readBackup(Backlog.backup(List.of(story),List.of(actor),List.of(),List.of(),List.of(secret,relevant)));
        require(backup.notesLibrary().equals(List.of(secret,relevant))&&backup.stories().get(0).notes.equals(story.notes)
                &&backup.stories().get(0).settingId.equals("world-1")&&backup.stories().get(0).contextWindow==8192,
                "Library and story memory round-trip through shared backup");
        Story recovered=Story.read(story.json());recovered.contextWindow=2048;
        MemoryNote oversized=new MemoryNote("huge","Huge mandatory","Секрет. ".repeat(6000),List.of(),MemoryNote.CRITICAL,
                List.of(),List.of(),List.of(),List.of("author"),true,0);
        recovered.importMemory(oversized);
        MemoryContext.Preview overflow=Models.previewContext(recovered,action);
        require(overflow.overBudget()&&overflow.contextJson().contains(oversized.text()),"Critical overflow reports mandatory full text");
        try{mock.next(fake,recovered,action);throw new AssertionError("Oversized mandatory context sent");}
        catch(MemoryContext.BudgetException expected){require(requests[0]==1,"No provider request on mandatory overflow");}
        // User can disable Replay's approximate budget without changing the saved
        // window, reserve, canonical story, or note visibility/eligibility.
        recovered.contextBudgetEnabled=false;
        MemoryContext.Preview full=Models.previewContext(recovered,action);
        require(!full.overBudget()&&full.excludedPosts()==0&&full.estimatedTokens()>recovered.contextWindow,
                "Full-history mode bypasses estimate/mandatory rejection");
        JSONObject fullContext=new JSONObject(full.contextJson()).getJSONObject("context");
        JSONArray all=fullContext.getJSONArray("history");
        require(all.length()==60&&fullContext.getInt("omitted_history_posts")==0,"All sixty canonical posts included");
        for(int i=0;i<all.length();i++)require(all.getJSONObject(i).getString("scene").equals(recovered.turns.get(i).scene()),"Full history kept verbatim");
        require(fullContext.getJSONArray("notes").toString().contains(oversized.text())
                &&!fullContext.getJSONArray("notes").toString().contains(disabled.text())
                &&!fullContext.getJSONArray("notes").toString().contains(olderCheckpoint.text()),"Full mode respects note eligibility");
        Models fullMock=new Models((u,k,r)->{
            requests[0]++;
            require(r.getInt("max_tokens")==1024,"Provider reply reserve unchanged in full mode");
            require(r.getJSONArray("messages").getJSONObject(1).getString("content").equals(full.contextJson()),"Full preview exactly matches request");
            return response(Story.object("action_prose","Элиас осматривает кольцо.","reaction_prose","Письмо падает.","options",new JSONArray(options)));
        });
        require(fullMock.next(fake,recovered,action).scene().contains("Письмо")&&requests[0]==2,"Full request sent exactly once despite local estimate");
        require(!Story.read(recovered.json()).contextBudgetEnabled
                &&!recovered.branch("full-branch","Full branch",3).contextBudgetEnabled
                &&!recovered.prefix(3).contextBudgetEnabled,"Full mode persists and is inherited by branches and prefixes");
        JSONObject legacy=recovered.json();legacy.remove("contextBudgetEnabled");
        require(Story.read(legacy).contextBudgetEnabled,"Legacy story keeps its original budgeting behavior");
        require(!Backlog.readBackup(Backlog.backup(List.of(recovered),List.of(actor))).stories().get(0).contextBudgetEnabled,"Mode survives backup/import");
        recovered.contextBudgetEnabled=true;
        require(Models.previewContext(recovered,action).overBudget(),"Re-enabling restores local gate");
        Models regen=new Models((u,k,r)->{
            JSONObject input=new JSONObject(r.getJSONArray("messages").getJSONObject(1).getString("content"));
            require(input.has("previous_versions")&&!input.getJSONObject("context").getJSONArray("notes").toString().contains(currentPlot.text()),
                    "Historical regeneration does not see a checkpoint covering the regenerated post");
            require(MemoryContext.estimate(r.getJSONArray("messages").getJSONObject(0).getString("content"),input.toString(),r.getInt("max_tokens"))<=story.contextWindow,
                    "Previous versions count within regeneration budget");
            return response(Story.object("action_prose","Элиас рассматривается.","reaction_prose","Тишина.","options",new JSONArray(options)));
        });
        require(regen.regenerate(fake,story).scene().contains("Тишина."),"Historical regeneration bounded");
        Models summary=new Models((u,k,r)->{
            require(r.getInt("max_completion_tokens")==1024,"Reserved output enforced on Groq summary");
            require(r.getJSONArray("messages").getJSONObject(0).getString("content").contains("Не додумывай биографию персонажей"),"Summary never invents biography");
            return response(Story.object("summary","Состояние сюжета: дверь закрыта."));
        });
        require(summary.summarize(new Models.Settings(Models.GROQ,"fixture","dummy"),story).contains("дверь закрыта")
                &&before.equals(story.json().toString()),"Summary suggestion is explicit and never auto-applied");
    }

    private static void responseWordRanges() throws Exception {
        Story.Person actor=new Story.Person("Mira","28","","");
        List<String> options=List.of("A","B","C","D");
        Story novel=new Story("words","Words","","","First",List.of(actor),0);
        Story other=new Story("other-words","Other","","","Other",List.of(actor),0);
        novel.turns.add(new Story.Turn("","First",options));
        other.turns.add(new Story.Turn("","Other",options));
        require(novel.minResponseWords==0&&novel.maxResponseWords==0,"New stories keep unconstrained response length");
        require(!Models.previewContext(novel,"Wait").systemPrompt().contains("Требуемый объём"),
                "No new length instructions with default range");
        require(Story.validResponseWordRange(0,0)&&Story.validResponseWordRange(0,3000)
                &&Story.validResponseWordRange(120,0)&&Story.validResponseWordRange(200,200)
                &&!Story.validResponseWordRange(2,1)&&!Story.validResponseWordRange(-1,0)
                &&!Story.validResponseWordRange(0,3001),"Range validation and independent automatic bounds");
        novel.minResponseWords=120;novel.maxResponseWords=250;
        novel.language="en";novel.outputReserve=1024;
        String oldNarrative=novel.narrative();
        Story restored=Story.read(new JSONObject(novel.json().toString()));
        require(restored.minResponseWords==120&&restored.maxResponseWords==250
                &&restored.narrative().equals(oldNarrative),"Word range round-trips without changing prose");
        require(other.minResponseWords==0&&other.maxResponseWords==0,"Word ranges are isolated by story");
        Story fork=novel.branch("words-fork","Words fork",1);
        require(fork.minResponseWords==120&&fork.maxResponseWords==250
                &&novel.prefix(0).minResponseWords==120,"Branch and historical prefix retain their own bounds");
        fork.maxResponseWords=400;
        require(novel.maxResponseWords==250,"Changing branch bounds never mutates the source");
        Backlog.Backup backup=Backlog.readBackup(new JSONObject(Backlog.backup(List.of(novel,other),List.of(actor)).toString()));
        require(backup.stories().get(0).minResponseWords==120&&backup.stories().get(0).maxResponseWords==250
                &&backup.stories().get(1).minResponseWords==0,"Backup imports per-story bounds");
        JSONObject old=novel.json();old.remove("minResponseWords");old.remove("maxResponseWords");
        require(!Story.read(old).hasResponseWordRange(),"Legacy backups default to automatic length");
        JSONObject invalid=novel.json().put("minResponseWords",900).put("maxResponseWords",200);
        require(!Story.read(invalid).hasResponseWordRange(),"Inverted persisted bounds disable malformed range safely");
        require(Story.read(novel.json().put("minResponseWords",120.5)).minResponseWords==0
                &&Story.read(novel.json().put("maxResponseWords",4000000000000L)).maxResponseWords==0
                &&Story.read(novel.json().put("minResponseWords","120")).minResponseWords==0,
                "Non-integer, overflowing and string bounds are ignored rather than rounded/wrapped");
        Models.Settings fake=new Models.Settings(Models.GEMINI,"fixture","fake-key");
        var preview=Models.previewContext(novel,"Wait");
        require(preview.systemPrompt().contains("минимум 120, максимум 250")
                &&preview.systemPrompt().contains("action_prose и reaction_prose вместе")
                &&preview.systemPrompt().contains("Четыре варианта ответа, служебные поля JSON и прежние посты не входят"),
                "Context preview shows the combined action/reaction prose range, excluding options and other fields");
        int[] calls={0};
        Models next=new Models((u,k,r)->{
            calls[0]++;
            require(r.getInt("max_tokens")==1024,"Word target does not override explicit reserve");
            String system=r.getJSONArray("messages").getJSONObject(0).getString("content");
            require(system.equals(preview.systemPrompt()),"Preview exactly matches the new bounded request");
            return response(Story.object("action_prose","Mira waits.","reaction_prose","The room grows quiet.","options",new JSONArray(options)));
        });
        Story.Turn shortReply=next.next(fake,novel,"Wait");
        require(shortReply.scene().equals("Mira waits.\n\nThe room grows quiet.")&&calls[0]==1,
                "An imperfect count is kept coherent, without cutting text or spending a second request");
        novel.turns.add(shortReply);
        novel.minResponseWords=0;novel.maxResponseWords=42;
        Models regen=new Models((u,k,r)->{
            calls[0]++;
            String system=r.getJSONArray("messages").getJSONObject(0).getString("content");
            require(system.contains("максимум 42")&&!system.contains("минимум 120")&&system.contains("Перегенерируй тот же ход"),
                    "Regeneration uses current settings on reconstructed prefix");
            return response(Story.object("action_prose","Mira pauses.","reaction_prose","A bell rings.","options",new JSONArray(options)));
        });
        require(regen.regenerate(fake,novel).scene().contains("A bell rings.")&&calls[0]==2,
                "Regeneration requests the range once");
        Story first=novel.prefix(0);
        first.minResponseWords=35;first.maxResponseWords=0;
        Models opening=new Models((u,k,r)->{
            String system=r.getJSONArray("messages").getJSONObject(0).getString("content");
            require(system.contains("минимум 35")&&!system.contains("максимум 42"),"Opening prose honors the historical prefix's independent minimum");
            return response(Story.object("scene","A new beginning.","options",new JSONArray(options)));
        });
        require(opening.regenerateOpeningPost(fake,first).scene().equals("A new beginning."),
                "Regenerating the opening prose applies the range; it remains a complete new version");
        require(opening.generateOpening(fake,first).equals("A new beginning.")
                &&opening.improveOpening(fake,first,"Draft").equals("A new beginning."),
                "Draft story opening prose can use the configured target");
        Models optionsOnly=new Models((u,k,r)->{
            String system=r.getJSONArray("messages").getJSONObject(0).getString("content");
            require(!system.contains("Требуемый объём"),"Options-only and summary requests are not prose-length constrained");
            return response(Story.object("options",new JSONArray(List.of("E","F","G","H")),"summary","Compact memory."));
        });
        require(optionsOnly.opening(fake,first,"Fixed text").scene().equals("Fixed text")
                &&optionsOnly.regenerate(fake,first).scene().equals("First")
                &&optionsOnly.summarize(fake,novel).equals("Compact memory."),
                "Author's opening and non-narrative tasks stay unchanged");
    }

    private static void unboundedProse() throws Exception {
        Story.Person actor=new Story.Person("Mira","28","","");
        List<String> options=List.of("A","B","C","D");
        Story novel=new Story("long","Long","","","First",List.of(actor),0);
        novel.turns.add(new Story.Turn("","First",options));
        Models.Settings fake=new Models.Settings(Models.GEMINI,"fixture","fake-key");
        String action="Mira waits.\n\n"+"She observes the room. ".repeat(600).strip();
        String reaction=String.join("\n\n",java.util.Collections.nCopies(12,"The lamps flicker, then steady."));
        int[] calls={0};
        Models fixture=new Models((u,k,r)->{
            calls[0]++;
            return response(Story.object("action_prose",action,"reaction_prose",reaction,"scene",action,"options",new JSONArray(options)));
        });
        Story.Turn turn=fixture.next(fake,novel,"Wait");
        require(turn.scene().equals(action+"\n\n"+reaction)&&calls[0]==1,"Long valid multi-paragraph prose accepted in automatic mode");
        novel.turns.add(turn);
        String regeneratedReaction=reaction+"\n\nThe door opens.";
        Models regen=new Models((u,k,r)->{
            calls[0]++;
            return response(Story.object("action_prose",action,"reaction_prose",regeneratedReaction,"options",new JSONArray(options)));
        });
        require(regen.regenerate(fake,novel).scene().equals(action+"\n\n"+regeneratedReaction)&&calls[0]==2,"Regeneration preserves all paragraphs");
        novel.minResponseWords=50;novel.maxResponseWords=100;
        require(fixture.next(fake,novel,"Wait").scene().equals(turn.scene())&&calls[0]==3,"A word target is still advisory");
        novel.minResponseWords=novel.maxResponseWords=0;
        require(fixture.generateOpening(fake,novel).equals(action)
                &&fixture.generateOpening(fake,novel.title,novel.era,novel.world,novel.people,novel.people.get(0)).equals(action),
                "Automatic opening accepts complete prose beyond the old 4000 character cap");
        Story recovered=Story.read(new JSONObject(novel.json().toString()));
        require(recovered.turns.get(1).scene().equals(turn.scene()),"Long prose survives serialization intact");
    }

    public static void main(String[] args) throws Exception {
        storyMemoryAndBudget();
        responseWordRanges();
        unboundedProse();
        storyLanguageAndEditor();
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
            return response(Story.object("action_prose","Анна разворачивает записку.","reaction_prose","Бумага оказалась пустой.","options",new JSONArray(List.of("A","B","C","D"))));
        });
        Models.Settings groq=new Models.Settings(Models.GROQ,"openai/gpt-oss-120b","fixture-not-a-key");
        Models.Settings router=new Models.Settings(Models.ROUTER,"openrouter/free","fixture-not-a-key");
        Story toned=Story.read(restored.json());toned.tones=List.of("флафф","медленное развитие");
        int[] toneCalls={0};
        Models toneModel=new Models((u,k,r)->{
            JSONArray messages=r.getJSONArray("messages");
            String system=messages.getJSONObject(0).getString("content");
            JSONObject payload=new JSONObject(messages.getJSONObject(1).getString("content"));
            JSONArray tags=payload.has("context")?payload.getJSONObject("context").getJSONArray("tones"):payload.getJSONArray("tones");
            require(tags.length()==2&&tags.getString(1).equals("медленное развитие"),"Arbitrary multiword tone tags sent verbatim");
            require(system.contains("флафф")&&system.contains("ангст")&&system.contains("болезненные темы"),"Prompt makes tone meaningful and includes fluff/angst semantics");
            require(system.contains(Models.CANON_RULES)&&system.indexOf(Models.CANON_RULES)==system.lastIndexOf(Models.CANON_RULES),"One shared canon instruction in each narrative path");
            toneCalls[0]++;
            return response(Story.object("scene","Свет в окне.","action_prose","Анна подошла.","reaction_prose","Ей улыбнулись.","options",new JSONArray(List.of("A","B","C","D"))));
        });
        toneModel.generateOpening(groq,toned.title,toned.era,toned.world,toned.people,p,toned.tones);
        toneModel.generateOpening(groq,toned);
        toneModel.improveOpening(groq,toned.title,toned.era,toned.world,toned.people,p,"Черновик",toned.tones);
        toneModel.improveOpening(groq,toned,"Черновик");
        toneModel.opening(groq,toned,"Начало");
        toneModel.next(groq,toned,"Подойти");
        toneModel.regenerate(groq,toned);
        toneModel.regenerateOpeningPost(groq,toned.prefix(0));
        require(toneCalls[0]==8,"Tones and canon sent in every story generation mode");
        require(demo.next(d,toned,"Подойти").scene().contains("тёплого чая"),"Demo fluff tone reflected in prose");
        toned.tones=List.of("ангст");require(demo.next(d,toned,"Подойти").scene().contains("невысказанных переживаний"),"Demo angst tone reflected in prose");
        stub.check(groq);
        Story.Turn candidate=stub.next(router,restored,"Осмотреть записку");
        require(candidate.options().size()==4 && hits.toString().equals("api.groq.com openrouter.ai "),"Provider routing");
        Models bad=new Models((u,k,r)->{throw new IOException("fixture 429");});
        try {bad.next(groq,restored,restored.draft); throw new AssertionError("Failure did not reach caller");}
        catch(IOException expected) { require(restored.turns.size()==2 && restored.draft.equals("Осмотреть записку"),"Failed request left state intact"); }
        require(candidate.scene().equals("Анна разворачивает записку.\n\nБумага оказалась пустой."),
                "Action prose precedes reaction prose in a single scene");
        require(!candidate.scene().contains(candidate.answer()),"Raw action does not appear in the rendered scene");
        for (JSONObject incomplete : List.of(
                Story.object("action_prose","Есть действие.","reaction_prose"," ", "options",new JSONArray(List.of("A","B","C","D"))),
                Story.object("reaction_prose","Есть реакция.","options",new JSONArray(List.of("A","B","C","D"))),
                Story.object("action_prose","Повтор","reaction_prose","Повтор","options",new JSONArray(List.of("A","B","C","D"))))) {
            try {
                new Models((u,k,r)->response(incomplete)).next(groq,restored,"Ход с черновиком");
                throw new AssertionError("Incomplete turn was accepted");
            } catch(IOException expected) {
                require(restored.turns.size()==2 && restored.draft.equals("Осмотреть записку"),
                        "Invalid response does not write a partial turn or erase the draft");
            }
        }
        Story.Turn asymmetric=new Models((u,k,r)->response(Story.object("action_prose","Раз\n\nДва\n\nТри\n\nЧетыре",
                "reaction_prose","Море отозвалось.", "options",new JSONArray(List.of("A","B","C","D")))))
                .next(groq,restored,"Новый ход");
        require(asymmetric.scene().equals("Раз\n\nДва\n\nТри\n\nЧетыре\n\nМоре отозвалось."),
                "One part can have more paragraphs and blank lines are preserved");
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
        Models.Settings gemini=new Models.Settings(Models.GEMINI,Models.GEMINI_MODEL,"fixture-gemini-key");
        final int[] geminiCalls={0};
        Models fakeGemini=new Models((u,k,r)-> {
            require("generativelanguage.googleapis.com".equals(u.getHost()) &&
                    "/v1beta/openai/chat/completions".equals(u.getPath()) &&
                    !u.toString().contains(k),"Gemini uses the official endpoint and never adds its key to the URL");
            require(k.equals("fixture-gemini-key") && r.getString("model").equals(Models.GEMINI_MODEL),"Selected Gemini key and model");
            JSONObject data=new JSONObject(r.getJSONArray("messages").getJSONObject(1).getString("content"));
            geminiCalls[0]++;
            if(data.optBoolean("check")) {
                require(data.length()==1,"Gemini check does not send any part of the novel");
                return response(Story.object("ok",true));
            }
            require(data.getJSONObject("context").getString("player").equals("Ида"),"Gemini gets the selected persona");
            return response(Story.object("action_prose","Ида поднимает фонарь.","reaction_prose","Свет в башне погас.","options",new JSONArray(List.of("A","B","C","D"))));
        });
        fakeGemini.check(gemini);
        require(fakeGemini.next(gemini,restored,"Поднять фонарь").options().size()==4 &&
                geminiCalls[0]==2,"Gemini mock check and generation");
        require(Models.invalidGoogleKey(Story.object("error",Story.object("details",new JSONArray()
                        .put(Story.object("reason","API_KEY_INVALID"))))),"Gemini accepts typed invalid-key errors");
        String free="Её зовут Лада, ей 27 лет. По профессии картограф. Она боится открытой воды.";
        Story.Person demoCard=demo.analyzeCard(d,new Story.Person("","","",free,"","AA=="));
        require(demoCard.name().equals("Лада") && demoCard.age().equals("27") && demoCard.job().equals("картограф")
                && demoCard.traits().contains("боится") && demoCard.notes().equals(free)
                && demoCard.avatar().equals("AA=="),"Demo fills unstructured text without discarding the source");
        Story.Person upper=demo.analyzeCard(d,new Story.Person("","","",
                "ЕЁ ЗОВУТ Ида Ким. ЕЙ 31 ГОД. ПО ПРОФЕССИИ следователь.\nНе любит шум."));
        require(upper.name().equals("Ида Ким") && upper.age().equals("31") && upper.job().equals("следователь")
                && upper.traits().contains("Не любит шум"),"Cyrillic and mixed-case name recognition");
        Story.Person unchanged=demo.analyzeCard(d,new Story.Person("Лада","38","Врач",free));
        require(unchanged.name().equals("Лада") && unchanged.age().equals("38") && unchanged.job().equals("Врач")
                && unchanged.traits().contains("боится"),"Filled-in card still receives character analysis");
        Story.Person boundary=demo.analyzeCard(d,new Story.Person("","","","Суперей 32 лет. По профессии картограф."));
        require(boundary.age().isBlank(),"Do not match an age pronoun in the middle of Cyrillic text");
        final int[] analyses={0};
        Models tools=new Models((u,k,r)->{
            JSONObject data=new JSONObject(r.getJSONArray("messages").getJSONObject(1).getString("content"));
            if(data.has("notes")) {
                analyses[0]++;
                require(!data.has("avatar") && data.getString("notes").equals(free),"Only text reaches character analysis");
                return response(Story.object("name","Лада","age","27","job","картограф","traits","Осторожна у воды."));
            }
            if(data.has("keywords")) {
                require(data.getString("keywords").equals("мороз, гавань") && data.getString("era").equals("1890"),
                        "Expansion sends only the supplied world clues");
                return response(Story.object("era","19 век","notes","В ледяной гавани опечатывают корабли."));
            }
            require(data.keySet().equals(Set.of("variation","language")) && data.getString("language").equals("ru"),"Random world never sends existing world or prose");
            return response(Story.object("era","XXIII век","notes","Обитаемые воздушные острова."));
        });
        Story.Person full=new Story.Person("Рена","31","Врач",free,"До анализа","AA==");
        Story.Person analyzed=tools.analyzeCard(gemini,full);
        require(analyzed.name().equals(full.name()) && analyzed.age().equals(full.age()) && analyzed.job().equals(full.job())
                && analyzed.traits().equals("Осторожна у воды.") && analyzed.avatar().equals(full.avatar())
                && analyzed.notes().equals(free),"Analysis runs with full fields and updates only the traits");
        Story.Person filled=tools.analyzeCard(gemini,new Story.Person("","","",free));
        require(filled.name().equals("Лада") && filled.age().equals("27") && filled.job().equals("картограф")
                && analyses[0]==2,"Model extracts blanks from unstructured descriptions");
        try {
            new Models((u,k,r)->response(Story.object("name","Лада","traits","")))
                    .analyzeCard(gemini,full);
            throw new AssertionError("Missing analysis was treated as successful");
        } catch(IOException expected) { }
        require(tools.randomWorld(gemini,"new").era().equals("XXIII век"),"Independent world generation");
        Models.World expanded=tools.expandWorld(gemini,"1890","мороз, гавань");
        require(expanded.era().equals("1890") && expanded.notes().contains("гавани"),"Expansion preserves specified era");
        restored.replacePerson(0,analyzed);
        require(restored.context().getJSONArray("people").getJSONObject(0).getString("traits").equals(analyzed.traits())
                && !restored.context().getJSONArray("people").getJSONObject(0).has("avatar"),"Avatar never enters story generation");
        require(Backlog.readBackup(Backlog.backup(List.of(restored),List.of(analyzed))).library().get(0).equals(analyzed)
                && p.avatar().isBlank(),"Avatars and traits survive backup; old cards need no migration");
        require(new Story.Person("","","","","","X".repeat(Story.Person.MAX_AVATAR+1)).avatar().isEmpty(),
                "Oversized backup avatar is ignored");
        String draft=demo.generateOpening(d,"Чужие письма","1907","Порт и маяк",List.of(analyzed),analyzed);
        require(draft.contains("Гавань") && draft.contains(analyzed.name()),"Demo opening uses the available context without a request");
        require(!demo.generateOpening(d,"","","",List.of(),null).isBlank(),"Partial setup can generate a first draft");
        Models openingModel=new Models((u,k,r)->{
            JSONObject data=new JSONObject(r.getJSONArray("messages").getJSONObject(1).getString("content"));
            require(data.getString("title").equals("Чужие письма") && data.getString("era").equals("1907")
                    && data.getString("world").equals("Маяк") && data.getString("player").equals(analyzed.name()),
                    "Opening prompt carries the setup and active character");
            require(!data.getJSONArray("people").getJSONObject(0).has("avatar"),"Opening generation never sends photos");
            return response(Story.object("scene","Скрипнула дверь маяка."));
        });
        require(openingModel.generateOpening(gemini,"Чужие письма","1907","Маяк",List.of(analyzed),analyzed)
                .equals("Скрипнула дверь маяка."),"Opening generator fills only the editable draft");
        try {
            new Models((u,k,r)->response(Story.object("scene"," "))).generateOpening(gemini,"","","",List.of(),null);
            throw new AssertionError("Blank opening accepted");
        } catch(IOException expected) { }
        require(analyzed.description().equals(free+"\n\n"+analyzed.traits())
                && Story.Person.sourceDescription(analyzed.description(),analyzed.traits()).equals(free),
                "Legacy traits appear in the unified editor without dropping original prose");
        require(Story.Person.sourceDescription("Свои правки",analyzed.traits()).equals("Свои правки"),
                "Manual edits to unified description remain source text");
        require(Appearance.DEFAULT.scale()==.90f && Appearance.DEFAULT.accent()==Appearance.CYAN &&
                new Appearance(80,0,10).scale()==.80f && new Appearance(100,0,10).scale()==1f
                && new Appearance(60,0,10).scale()==.60f && new Appearance(93,0,10).scale()==.93f && Appearance.migrateSize(2)==100,
                "Original text size is the upper slider limit; default is smaller and original accent remains");
        for(int hue=0;hue<360;hue+=7) for(int light=10;light<=100;light+=3) {
            Appearance look=new Appearance(90,hue,light);
            require(Appearance.contrast(look.accent(),look.onAccent())>=4.5 &&
                    Appearance.contrast(look.accentOnDark(),0xff2a2a2a)>=4.5,"Readable accents");
        }
        Story versions=new Story("versions","Развилка","","","",List.of(p),0);
        Story.Turn manual=demo.opening(d,versions,first);
        versions.turns.add(manual);
        Story.Turn otherOpening=demo.regenerate(d,versions);
        require(versions.addRevision(otherOpening) && otherOpening.scene().equals(first)
                && !otherOpening.options().equals(manual.options()),"Intro is fixed, only suggestions are regenerated");
        versions.selectRevision(0);
        require(versions.turns.get(0).equals(manual) && versions.revisionCount()==2,"Opening can switch back");
        versions.clearRevisions();
        Story.Turn original=demo.next(d,versions,"Осмотреться");
        versions.turns.add(original);
        versions.draft="Незаконченный черновик";
        Story.Turn changed=demo.regenerate(d,versions);
        require(versions.addRevision(changed) && !changed.scene().equals(original.scene())
                && changed.answer().equals(original.answer()) && versions.revisionIndex()==1,"Regeneration adds a unique version for the same action");
        require(!versions.addRevision(changed) && versions.revisionCount()==2,"Duplicates cannot add a version");
        Story withAlternatives=Story.read(versions.json());
        require(withAlternatives.draft.equals(versions.draft) && withAlternatives.revisionCount()==2,"Versions and draft survive reload");
        withAlternatives.selectRevision(0);
        require(withAlternatives.turns.get(1).equals(original) && !withAlternatives.exportText().contains(changed.scene()),"Export includes only selected prose");
        Story copiedRevision=withAlternatives.branch("fork","Ветка",2);
        require(copiedRevision.revisionCount()==1 && copiedRevision.turns.get(1).equals(original),"New branch preserves just the selected version");
        Story.Revisions snapshot=withAlternatives.revisionSnapshot();
        withAlternatives.clearRevisions(); withAlternatives.turns.add(demo.next(d,withAlternatives,"Шагнуть"));
        require(withAlternatives.revisionCount()==1 && withAlternatives.turns.get(1).equals(original),"Next turn commits selected version");
        withAlternatives.turns.remove(withAlternatives.turns.size()-1); withAlternatives.restoreRevisions(snapshot);
        require(withAlternatives.revisionCount()==2 && withAlternatives.revisionIndex()==0,"Storage-failure rollback brings back alternatives");
        JSONObject damagedVersions=withAlternatives.json().put("selectedRevision",9);
        require(Story.read(damagedVersions).revisionCount()==1,"Malformed optional versions don't erase existing story");
        Models regenMock=new Models((u,k,r)->{
            JSONObject request=new JSONObject(r.getJSONArray("messages").getJSONObject(1).getString("content"));
            JSONArray prefix=request.getJSONObject("context").getJSONArray("history");
            require(prefix.length()==1 && prefix.getJSONObject(0).getString("scene").equals(first)
                    && request.getString("action").equals(original.answer()) && request.has("previous_versions"),
                    "Regeneration uses original action with prefix, not old variants as history");
            return response(Story.object("action_prose","Анна осторожно заглянула за дверь.",
                    "reaction_prose","Свет в дальнем окне мигнул.", "options",new JSONArray(List.of("A","B","C","D"))));
        });
        require(regenMock.regenerate(gemini,versions).scene().contains("Свет в дальнем окне") && versions.revisionCount()==2,
                "Generation is atomic: fetching never mutates story");
        Story historic=Story.read(versions.json());
        historic.turns.add(demo.next(d,historic,"Шагнуть"));
        historic.clearRevisions();
        Story.Turn tail=historic.turns.get(2), oldIntro=historic.turns.get(0);
        Story.Turn editedIntro=new Story.Turn("","Новое вступление",oldIntro.options());
        require(historic.addRevision(0,editedIntro)&&historic.turns.get(2).equals(tail),"Historical revision retains later turns");
        historic.folderId="folder";historic.tones=List.of("Мистика","Драма");
        Story revived=Story.read(historic.json());
        require(revived.revisionCount(0)==2 && revived.turns.get(0).equals(editedIntro)&&revived.turns.get(2).equals(tail),"Historical revisions round trip");
        revived.selectRevision(0,0);
        require(revived.turns.get(0).equals(oldIntro),"Historical selection is reversible");
        Story.Turn edited=new Story.Turn("Изменённый ход","Ручной текст",revived.turns.get(1).options());
        revived.editTurn(1,edited);
        require(revived.turns.get(1).equals(edited)&&!revived.exportText().contains("Изменённый ход"),"Manual action is private, narrative is editable");
        Story fork=revived.branch("newBranch","Новая ветка",2);
        require(fork.folderId.equals(revived.folderId)&&fork.tones.equals(revived.tones)&&fork.turns.size()==2&&revived.turns.size()==3,"Folder and tones inherited; branch doesn't truncate original");
        require(revived.exportDetails().contains(p.name())&&revived.context().getJSONArray("tones").length()==2,"Character/setting export and prompt tone");
        Backlog.Setting setting=new Backlog.Setting("setting","Сеттинг","1900","Порт");
        Backlog.Folder folder=new Backlog.Folder("folder","История");
        Backlog.Backup extended=Backlog.readBackup(Backlog.backup(List.of(revived),List.of(p),List.of(setting),List.of(folder)));
        require(extended.settingsLibrary().equals(List.of(setting))&&extended.folders().equals(List.of(folder)),"New library and folder backup round trip");
        Story dialogue=new Story("dialogue","Сигнал","","","",List.of(p),0);
        dialogue.turns.add(demo.opening(d,dialogue,first));
        Story.Turn spoken=demo.next(d,dialogue,"Спросить, кто рядом");
        require(spoken.scene().contains("\n\n— Кто рядом?"),"Spoken action is direct dialogue");
        require(demo.next(d,dialogue,"Сказать: „Я вернусь к рассвету“").scene().contains("— Я вернусь к рассвету"),
                "Quoted spoken words are preserved");
        for(String silent:List.of("Ничего не говорить","Повесить табличку „Маяк“","Ответить на стук","Посмотреть, кто говорит")) {
            require(!demo.next(d,dialogue,silent).scene().contains("\n\n—"),"No invented player speech for "+silent);
        }
        dialogue.turns.add(spoken);
        require(demo.regenerate(d,dialogue).scene().contains("\n\n— Кто рядом?"),"Regeneration keeps direct speech");
        Models indirect=new Models((u,k,r)->response(Story.object("action_prose","Анна спросила, кто рядом.",
                "reaction_prose","За дверью стихло.","options",new JSONArray(List.of("A","B","C","D")))));
        try { indirect.next(gemini,dialogue,"Спросить, кто рядом"); throw new AssertionError("Indirect speech accepted."); }
        catch(IOException expected) { require(expected.getMessage().contains("реплику"),"Indirect speech has actionable error"); }
        for(String provider:List.of(Models.DEEPSEEK,Models.KIMI,Models.QWEN,Models.NIM,Models.SILICON)) {
            Models compatible=new Models((url,key,request)->{
                String wanted=switch(provider) {
                    case Models.DEEPSEEK -> "api.deepseek.com";
                    case Models.KIMI -> "api.moonshot.ai";
                    case Models.QWEN -> "ap-southeast-1.maas.qwencloudapi.com";
                    case Models.SILICON -> "api.siliconflow.com";
                    default -> "integrate.api.nvidia.com";
                };
                require(url.getHost().equals(wanted) && url.getPath().endsWith("/chat/completions")
                        && "fixture".equals(key) && request.getString("model").equals(Models.defaultModel(provider))
                        && !request.getBoolean("stream") && !request.has("models"),"Fixed authenticated route without fallback: "+provider);
                if(provider.equals(Models.DEEPSEEK)) require("disabled".equals(request.getJSONObject("thinking").getString("type")),"DeepSeek non-thinking");
                if(provider.equals(Models.QWEN)) require(!request.getBoolean("enable_thinking"),"Qwen non-thinking");
                if(provider.equals(Models.NIM)) require("low".equals(request.getString("reasoning_effort")),"NVIDIA Kimi settings");
                return response(Story.object("ok",true));
            });
            compatible.check(new Models.Settings(provider,Models.defaultModel(provider),"fixture"));
        }
        require(Models.nimStatusUrl("safe-Request_17").toString().equals("https://integrate.api.nvidia.com/v1/status/safe-Request_17"),
                "NIM poll keeps the exact authorized domain");
        try {
            Models.nimStatusUrl("../https://unknown.example");
            throw new AssertionError("Malformed poll ID accepted");
        } catch(IOException expected) {}

        Appearance base=new Appearance(90,189,91);
        require(restored.appearance(base).equals(base),"Old novels inherit global appearance");
        Story customAccent=Story.read(restored.json());customAccent.accentHue=315.0;customAccent.accentBrightness=67.0;
        Story colorRestored=Story.read(customAccent.json());require(colorRestored.appearance(base).equals(new Appearance(90,315,67)),"Per-story accent survives serialization");
        require(colorRestored.branch("color-branch","Цветная ветка",1).appearance(base).equals(colorRestored.appearance(base)),"Branches inherit source accent");
        require(Story.read(customAccent.json().put("accentHue","not a number").put("accentBrightness",999)).appearance(base).equals(base),"Malformed optional accent falls back safely");
        require(Backlog.readBackup(Backlog.backup(List.of(colorRestored),List.of())).stories().get(0).appearance(base).equals(colorRestored.appearance(base)),"Backup retains per-story accent");
        colorRestored.accentHue=null;colorRestored.accentBrightness=null;require(colorRestored.appearance(base).equals(base)&&!colorRestored.json().has("accentHue"),"Reset returns to global without storing override");
        for(int hue=0;hue<360;hue+=3)for(int light=10;light<=100;light+=10){
            Appearance a=new Appearance(90,hue,light);
            for(int surface:new int[]{a.glassTop(),a.glassMid(),a.glassBottom(),a.glassGlow(),a.glassSide(-1),a.glassSide(1),a.glassCorner(-1),a.glassCorner(1),a.glassCard(false,false),a.glassCard(true,true)}){
                require(Appearance.contrast(surface,0xffc2c7ca)>=4.5,"Glass surfaces retain readable muted prose");
                require(Appearance.contrast(surface,a.accentOnDark())>=4.5,"Glass surfaces retain readable accent controls");
            }
        }

        for(int hue=0;hue<360;hue+=3)for(int light=10;light<=100;light+=10){
            Appearance a=new Appearance(90,hue,light);
            for(int offset:new int[]{-10,10})for(int mix=0;mix<=100;mix+=5)require(Appearance.contrast(Appearance.mix(a.accent(),a.primaryStop(offset),mix),a.onAccent())>=4.5,"Primary gradient readable");
        }
        Appearance lowGlass=new Appearance(90,204,31),highGlass=new Appearance(90,204,91);
        require(Appearance.contrast(lowGlass.glassTop(),lowGlass.glassGlow())>1.5&&Appearance.contrast(lowGlass.glassGlow(),highGlass.glassGlow())<1.3,"Low brightness preserves ambient glass glow without overriding selected button value");
        require(lowGlass.accent()!=highGlass.accent(),"Brightness still controls accent button color");
        System.out.println("Replay tests passed: manual opening, options, persistence, shared prose and TXT, legacy demo, character retention, mock providers, retry, card parsing/edits, branches, generated opening, Markdown, local backup, Gemini route, accent contrast, avatar privacy, free-text analysis, independent world generation/expansion, and required action/reaction parts.");
    }
}
