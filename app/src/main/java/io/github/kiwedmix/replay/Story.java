package io.github.kiwedmix.replay;

import org.json.*;
import java.util.*;

final class Story {
    record Person(String name, String age, String job, String notes, String traits, String avatar, List<String> languages, String id) {
        static final int MAX_AVATAR = 196_608;
        Person(String name, String age, String job, String notes) { this(name, age, job, notes, "", "", List.of()); }
        Person(String name,String age,String job,String notes,String traits,String avatar) {
            this(name,age,job,notes,traits,avatar,List.of());
        }
        Person(String name,String age,String job,String notes,String traits,String avatar,List<String> languages) {
            this(name,age,job,notes,traits,avatar,languages,"");
        }
        Person {
            id=id==null||id.isBlank()?legacyId(name,age,job,notes,traits):id.strip();
            languages=normalizeLanguages(languages);
            if (avatar.length() > MAX_AVATAR || (!avatar.isEmpty() && !avatar.matches("[A-Za-z0-9+/]+={0,2}")))
                avatar = "";
        }
        // FNV-1a on raw UTF-8 bytes: exactly the same legacy migration on Android/iOS.
        static String legacyId(String name,String age,String job,String notes,String traits) {
            byte[] data=String.join("\u001f",name,age,job,notes,traits).getBytes(java.nio.charset.StandardCharsets.UTF_8);
            long hash=0xcbf29ce484222325L;
            for(byte b:data){hash^=b&255;hash*=0x100000001b3L;}
            return "legacy-"+String.format(Locale.ROOT,"%016x",hash);
        }
        Person withId(String stableId){return new Person(name,age,job,notes,traits,avatar,languages,stableId);}
        static List<String> parseLanguages(String value) {
            return normalizeLanguages(Arrays.asList(value.split(",",-1)));
        }
        private static List<String> normalizeLanguages(List<String> supplied) {
            if(supplied==null) return List.of();
            Map<String,String> names=new LinkedHashMap<>();
            for(String item:supplied) if(item!=null&&!item.isBlank()) {
                String name=item.strip();
                names.putIfAbsent(name.toLowerCase(Locale.ROOT),name);
            }
            return List.copyOf(names.values());
        }
        static boolean isAdultAge(String text) {
            String value=text.strip();
            if(value.isEmpty() || !value.chars().allMatch(ch->ch>='0' && ch<='9')) return false;
            int first=0;
            while(first<value.length() && value.charAt(first)=='0') first++;
            int digits=value.length()-first;
            return digits>2 || (digits==2 && (value.charAt(first)-'0')*10+value.charAt(first+1)-'0'>=18);
        }
        static boolean canSaveAge(String entered,String initial) {
            return entered.isBlank() || entered.equals(initial) || isAdultAge(entered);
        }
        static String generatedAge(String value,String fallback) {
            if(isAdultAge(value)) return value.strip();
            return isAdultAge(fallback)?fallback.strip():"";
        }
        String description() { return mergeDescription(notes,traits); }
        static String mergeDescription(String notes,String traits) {
            String tail=traits.strip();
            if(tail.isBlank() || notes.contains(tail)) return notes;
            return notes.isBlank()?tail:notes.stripTrailing()+"\n\n"+tail;
        }
        static String sourceDescription(String editor,String priorTraits) {
            String tail=priorTraits.strip();
            if(tail.isBlank() || !editor.endsWith("\n\n"+tail)) return editor;
            return editor.substring(0,editor.length()-tail.length()-2);
        }
        JSONObject profile() {
            return object("id",id,"name",name,"age",age,"job",job,"notes",notes,
                    "traits",traits.isBlank()?null:traits,
                    "languages",languages.isEmpty()?null:new JSONArray(languages));
        }
        JSONObject json() {
            JSONObject result=profile();
            if(!avatar.isEmpty()) try { result.put("avatar",avatar); }
            catch(JSONException e) { throw new IllegalStateException(e); }
            return result;
        }
        static Person read(JSONObject x) {
            List<String> languages=new ArrayList<>();
            JSONArray values=x.optJSONArray("languages");
            if(values!=null) {
                for(int i=0;i<values.length();i++) if(values.opt(i) instanceof String name) languages.add(name);
            } else if(x.opt("languages") instanceof String joined) {
                languages=parseLanguages(joined);
            }
            return new Person(x.optString("name"), x.optString("age"), x.optString("job"), x.optString("notes"),
                    x.optString("traits"), x.optString("avatar"),languages,x.optString("id"));
        }
    }
    record Turn(String answer, String scene, List<String> options) {
        Turn {
            options = List.copyOf(options);
            if (scene.isBlank() || options.size() != 4 || options.stream().anyMatch(String::isBlank)
                    || options.stream().map(String::strip).distinct().count() != 4)
                throw new IllegalArgumentException("Продолжение должно содержать сцену и ровно четыре разных варианта.");
        }
        JSONObject json() { return object("answer", answer, "scene", scene, "options", new JSONArray(options)); }
        static Turn read(JSONObject x) {
            JSONArray a = x.optJSONArray("options");
            List<String> o = new ArrayList<>();
            if (a != null) for (int i = 0; i < a.length(); i++) {
                Object val = a.opt(i);
                if (!(val instanceof String s)) throw new IllegalArgumentException("Некорректный вариант ответа.");
                o.add(s);
            }
            return new Turn(x.optString("answer"), x.optString("scene"), o);
        }
    }
    final String id, title;
    String era, world, point, folderId="";
    List<String> tones=List.of();
    String language="ru";
    boolean formattingEnabled=true;
    List<MemoryNote> notes=List.of();
    String settingId="";
    int contextWindow=MemoryContext.DEFAULT_WINDOW,outputReserve=MemoryContext.DEFAULT_RESERVE;
    boolean contextBudgetEnabled=true; // Legacy stories retain their previous budgeting mode.
    // Per-story target length of generated prose. Zero leaves that end of the range unspecified.
    static final int MAX_RESPONSE_WORDS=3000;
    int minResponseWords=0,maxResponseWords=0;
    static boolean validResponseWordRange(int min,int max) {
        return min>=0&&min<=MAX_RESPONSE_WORDS&&max>=0&&max<=MAX_RESPONSE_WORDS
                &&(min==0||max==0||min<=max);
    }
    boolean hasResponseWordRange() {
        return validResponseWordRange(minResponseWords,maxResponseWords)&&(minResponseWords!=0||maxResponseWords!=0);
    }
    private static int readResponseWords(JSONObject source,String key) {
        Object value=source.opt(key);
        if(!(value instanceof Number n))return 0;
        double v=n.doubleValue();
        return Double.isFinite(v)&&v>=0&&v<=MAX_RESPONSE_WORDS&&v==(int)v?(int)v:0;
    }
    void copyResponseWordRangeTo(Story target) {
        boolean valid=validResponseWordRange(minResponseWords,maxResponseWords);
        target.minResponseWords=valid?minResponseWords:0;
        target.maxResponseWords=valid?maxResponseWords:0;
    }
    /** Add library snapshots matching explicit links, never replace local versions. */
    void snapshotMemory(List<MemoryNote> library){
        ArrayList<MemoryNote> merged=new ArrayList<>(notes);
        HashSet<String> seen=new HashSet<>();merged.forEach(n->seen.add(n.id()));
        for(MemoryNote n:library)if(n.matchesStory(this)&&seen.add(n.id()))merged.add(n);
        notes=List.copyOf(merged);
    }
    boolean importMemory(MemoryNote note){
        if(notes.stream().anyMatch(n->n.id().equals(note.id())))return false;
        ArrayList<MemoryNote> merged=new ArrayList<>(notes);merged.add(note);notes=List.copyOf(merged);return true;
    }
    /** A memory checkpoint covering a changed post is stale, but remains editable for the author. */
    void invalidatePlotAfter(int postIndex){
        notes=notes.stream().map(n->n.kind().equals(MemoryNote.PLOT)&&n.atTurn()>postIndex&&n.enabled()?n.withEnabled(false):n).toList();
    }
    void copyMemoryTo(Story target,int keepTurns){
        target.settingId=settingId;target.contextBudgetEnabled=contextBudgetEnabled;target.contextWindow=MemoryContext.window(contextWindow);target.outputReserve=MemoryContext.reserve(outputReserve,target.contextWindow);
        target.notes=notes.stream().filter(n->!n.kind().equals(MemoryNote.PLOT)||n.atTurn()<=keepTurns).toList();
    }
    static String normalizeLanguage(String supplied) {
        if(supplied==null) return "ru";
        return switch(supplied.strip().toLowerCase(Locale.ROOT)) {
            case "en" -> "en";
            case "de" -> "de";
            default -> "ru";
        };
    }
    Double accentHue,accentBrightness;
    Appearance appearance(Appearance base){return new Appearance(base.size(),accentHue==null?base.hue():(int)Math.round(accentHue),accentBrightness==null?base.brightness():(int)Math.round(accentBrightness),base.monochrome());}
    private static Double readAccent(JSONObject x,String key,double min,double max){Object value=x.opt(key);if(!(value instanceof Number n))return null;double v=n.doubleValue();return Double.isFinite(v)&&v>=min&&v<=max?v:null;}
    final Map<Integer,Revisions> historicalRevisions=new HashMap<>();
    List<Person> people;
    final int player;
    final ArrayList<Turn> turns = new ArrayList<>();
    String draft = "";
    static final int MAX_REVISIONS=20;
    private final ArrayList<Turn> alternatives=new ArrayList<>();
    private int selectedRevision;
    record Revisions(Turn selected,List<Turn> inactive,int index) {}

    Revisions revisionAt(int i) { return i==turns.size()-1?revisionSnapshot():historicalRevisions.getOrDefault(i,new Revisions(turns.get(i),List.of(),0)); }
    void restoreAt(int i,Revisions r) { if(i==turns.size()-1) restoreRevisions(r); else { turns.set(i,r.selected()); historicalRevisions.put(i,r); } }
    int revisionCount(int i){return revisionAt(i).inactive().size()+1;}
    int revisionIndex(int i){return revisionAt(i).index();}
    void selectRevision(int post,int index){ Revisions prior=revisionAt(post); if(index<0||index>=revisionCount(post)) throw new IndexOutOfBoundsException(index); ArrayList<Turn> v=new ArrayList<>(prior.inactive()); v.add(prior.index(),prior.selected()); Turn selected=v.remove(index); restoreAt(post,new Revisions(selected,List.copyOf(v),index)); }
    boolean addRevision(int post,Turn next){ Revisions prior=revisionAt(post); if(prior.inactive().size()+1>=MAX_REVISIONS || equivalentRevision(prior.selected(),next) || prior.inactive().stream().anyMatch(t->equivalentRevision(t,next))) return false; ArrayList<Turn> v=new ArrayList<>(prior.inactive());v.add(prior.index(),prior.selected());restoreAt(post,new Revisions(next,List.copyOf(v),v.size()));return true;}
    void editTurn(int post, Turn value){Revisions old=revisionAt(post);restoreAt(post,new Revisions(value,old.inactive(),old.index()));}
    Story prefix(int post){Story copy=branch(id,title,post+1);copy.restoreRevisions(revisionAt(post));return copy;}
    int revisionCount() { return turns.isEmpty()?0:alternatives.size()+1; }
    int revisionIndex() { return selectedRevision; }
    private Turn lastTurn() { return turns.get(turns.size()-1); }
    boolean hasEquivalentRevision(Turn candidate) {
        if(turns.isEmpty()) return false;
        if(equivalentRevision(lastTurn(),candidate)) return true;
        for(Turn other:alternatives) if(equivalentRevision(other,candidate)) return true;
        return false;
    }
    private static boolean equivalentRevision(Turn a,Turn b) {
        if(a.answer().isBlank() && b.answer().isBlank())
            return revisionFingerprint(a.scene()).equals(revisionFingerprint(b.scene())) && a.options().stream().map(Story::revisionFingerprint).collect(java.util.stream.Collectors.toSet())
                    .equals(b.options().stream().map(Story::revisionFingerprint).collect(java.util.stream.Collectors.toSet()));
        return revisionFingerprint(a.scene()).equals(revisionFingerprint(b.scene()));
    }
    private static String revisionFingerprint(String s) {
        return s.strip().toLowerCase(Locale.ROOT).replaceAll("\\s+"," ");
    }
    private boolean matchesLastTurn(Turn candidate) {
        Turn current=lastTurn();
        return true; // manual edits and initial-post regeneration may change both fields
    }
    void selectRevision(int index) {
        if(index<0 || index>=revisionCount()) throw new IndexOutOfBoundsException(index);
        if(index==selectedRevision) return;
        alternatives.add(selectedRevision,lastTurn());
        turns.set(turns.size()-1,alternatives.remove(index));
        selectedRevision=index;
    }
    boolean addRevision(Turn next) {
        if(turns.isEmpty() || revisionCount()>=MAX_REVISIONS || !matchesLastTurn(next)
                || hasEquivalentRevision(next)) return false;
        alternatives.add(selectedRevision,lastTurn());
        turns.set(turns.size()-1,next);
        selectedRevision=alternatives.size();
        return true;
    }
    void clearRevisions() { alternatives.clear(); selectedRevision=0; }
    Revisions revisionSnapshot() {
        return new Revisions(turns.isEmpty()?null:lastTurn(),List.copyOf(alternatives),selectedRevision);
    }
    void restoreRevisions(Revisions prior) {
        clearRevisions();
        if(!turns.isEmpty() && prior.selected()!=null) {
            turns.set(turns.size()-1,prior.selected());
            alternatives.addAll(prior.inactive());
            selectedRevision=prior.index();
        }
    }
    List<Turn> revisionVersions() {
        if(turns.isEmpty()) return List.of();
        ArrayList<Turn> versions=new ArrayList<>(alternatives);
        versions.add(selectedRevision,lastTurn());
        return List.copyOf(versions);
    }
    private void readRevisions(JSONObject source) {
        JSONArray data=source.optJSONArray("alternatives");
        Object storedIndex=source.opt("selectedRevision");
        if(turns.isEmpty() || data==null || data.length()==0 || data.length()>=MAX_REVISIONS ||
                !(storedIndex instanceof Number n)) return;
        int index=n.intValue();
        if(index<0 || index>data.length() || index!=n.doubleValue()) return;
        ArrayList<Turn> parsed=new ArrayList<>();
        try {
            for(int i=0;i<data.length();i++) {
                Turn alternate=Turn.read(data.getJSONObject(i));
                // Manual prose edits may intentionally converge on an inactive scene.
                if(!matchesLastTurn(alternate)) return;
                parsed.add(alternate);
            }
        } catch(JSONException | IllegalArgumentException ignored) { return; }
        alternatives.addAll(parsed);
        selectedRevision=index;
    }
    Story(String id, String title, String era, String world, String point, List<Person> people, int player) {
        this.id = id; this.title = title; this.era = era; this.world = world; this.point = point;
        this.people = List.copyOf(people); this.player = player;
        if (title.isBlank() || player < 0 || player >= people.size()) throw new IllegalArgumentException("Укажи название и своего персонажа.");
    }
    JSONObject json() {
        JSONArray p = new JSONArray(), t = new JSONArray();
        people.forEach(a -> p.put(a.json())); turns.forEach(a -> t.put(a.json()));
        JSONObject result=object("id",id,"title",title,"era",era,"world",world,"point",point,"people",p,
                "player",player,"turns",t,"draft",draft);
        try {
            result.put("folderId",folderId); result.put("tones",new JSONArray(tones)); result.put("language",normalizeLanguage(language)); result.put("formattingEnabled",formattingEnabled);
            result.put("notes",MemoryNote.notesJson(notes));if(!settingId.isBlank())result.put("settingId",settingId);
            boolean validWords=validResponseWordRange(minResponseWords,maxResponseWords);
            result.put("minResponseWords",validWords?minResponseWords:0);
            result.put("maxResponseWords",validWords?maxResponseWords:0);
            result.put("contextBudgetEnabled",contextBudgetEnabled);result.put("contextWindow",MemoryContext.window(contextWindow));result.put("outputReserve",MemoryContext.reserve(outputReserve,MemoryContext.window(contextWindow))); if(accentHue!=null)result.put("accentHue",accentHue);if(accentBrightness!=null)result.put("accentBrightness",accentBrightness);
            JSONObject history=new JSONObject();
            for(var entry:historicalRevisions.entrySet()) { Revisions r=entry.getValue(); if(!r.inactive().isEmpty()) { JSONArray a=new JSONArray();r.inactive().forEach(v->a.put(v.json()));history.put(String.valueOf(entry.getKey()),object("alternatives",a,"selectedRevision",r.index())); } }
            result.put("historicalRevisions",history);
        } catch(JSONException e){throw new IllegalStateException(e);}
        if(!alternatives.isEmpty()) {
            JSONArray others=new JSONArray();
            alternatives.forEach(a->others.put(a.json()));
            try {
                result.put("alternatives",others);
                result.put("selectedRevision",selectedRevision);
            } catch(JSONException impossible) { throw new IllegalStateException(impossible); }
        }
        return result;
    }
    static Story read(JSONObject x) throws JSONException {
        JSONArray a = x.getJSONArray("people"), b = x.getJSONArray("turns");
        List<Person> p = new ArrayList<>();
        for (int i=0; i<a.length(); i++) p.add(Person.read(a.getJSONObject(i)));
        Story s = new Story(x.getString("id"), x.getString("title"), x.optString("era"), x.optString("world"),
                x.optString("point"), p, x.getInt("player"));
        for (int i=0; i<b.length(); i++) s.turns.add(Turn.read(b.getJSONObject(i)));
        s.draft = x.optString("draft");
        s.language=normalizeLanguage(x.optString("language","ru"));
        s.formattingEnabled=x.optBoolean("formattingEnabled",true);
        s.settingId=x.optString("settingId");
        s.contextBudgetEnabled=!(x.opt("contextBudgetEnabled") instanceof Boolean enabled) || enabled;
        s.contextWindow=MemoryContext.window(x.optInt("contextWindow",MemoryContext.DEFAULT_WINDOW));
        s.outputReserve=MemoryContext.reserve(x.optInt("outputReserve",MemoryContext.DEFAULT_RESERVE),s.contextWindow);
        s.minResponseWords=readResponseWords(x,"minResponseWords");
        s.maxResponseWords=readResponseWords(x,"maxResponseWords");
        if(!validResponseWordRange(s.minResponseWords,s.maxResponseWords))s.minResponseWords=s.maxResponseWords=0;
        s.notes=MemoryNote.readNotes(x.optJSONArray("notes"));
        s.readRevisions(x);
        s.accentHue=readAccent(x,"accentHue",0,359); s.accentBrightness=readAccent(x,"accentBrightness",10,100);
        s.folderId=x.optString("folderId"); JSONArray tones=x.optJSONArray("tones"); if(tones!=null){ArrayList<String> tags=new ArrayList<>();for(int i=0;i<tones.length();i++)if(!tones.optString(i).isBlank())tags.add(tones.optString(i));s.tones=List.copyOf(tags);}
        JSONObject history=x.optJSONObject("historicalRevisions"); if(history!=null)for(Iterator<String> keys=history.keys();keys.hasNext();){String key=keys.next();try { int i=Integer.parseInt(key);if(i<0||i>=s.turns.size()-1)continue;JSONObject h=history.getJSONObject(key);JSONArray variants=h.getJSONArray("alternatives");int index=h.getInt("selectedRevision");if(variants.length()>=MAX_REVISIONS||index<0||index>variants.length())continue;ArrayList<Turn> v=new ArrayList<>();for(int j=0;j<variants.length();j++)v.add(Turn.read(variants.getJSONObject(j)));s.historicalRevisions.put(i,new Revisions(s.turns.get(i),List.copyOf(v),index));}catch(Exception ignored){}}

        return s;
    }
    void replacePerson(int index, Person card) {
        ArrayList<Person> changed = new ArrayList<>(people);
        changed.set(index, card.withId(changed.get(index).id()));
        people = List.copyOf(changed);
    }
    Story branch(String newId, String name, int keepTurns) {
        if (keepTurns < 1 || keepTurns > turns.size()) throw new IllegalArgumentException("Некорректный ход.");
        Story copy = new Story(newId,name,era,world,point,people,player);
        copy.turns.addAll(turns.subList(0,keepTurns));
        copy.folderId=folderId;copy.tones=tones;copy.language=normalizeLanguage(language);copy.formattingEnabled=formattingEnabled;copy.accentHue=accentHue;copy.accentBrightness=accentBrightness;
        copyMemoryTo(copy,keepTurns);copyResponseWordRangeTo(copy);
        historicalRevisions.forEach((i,r)->{if(i<keepTurns-1)copy.historicalRevisions.put(i,r);});
        return copy;
    }
    List<String> scenes() {
        List<String> pages = new ArrayList<>();
        for (Turn v : turns) pages.add(prose(v));
        return List.copyOf(pages);
    }
    String narrative() { return String.join("\n\n", scenes()); }
    String exportText() { String raw=narrative(); return title+"\n\n"+(formattingEnabled?raw:StoryMarkup.parse(raw).text())+"\n"; }
    String exportDetails() {
        StringBuilder out=new StringBuilder(title+"\n\nСеттинг\n"+era+"\n"+world+"\nТон: "+String.join(", ",tones)+"\n\nПерсонажи\n");
        String languagesLabel=switch(normalizeLanguage(language)) {
            case "en" -> "Languages: ";
            case "de" -> "Sprachen: ";
            default -> "Языки: ";
        };
        for(Person p:people) {
            out.append(p.name()).append(" · ").append(p.age()).append(" · ").append(p.job()).append("\n");
            if(!p.languages().isEmpty()) out.append(languagesLabel).append(String.join(", ",p.languages())).append("\n");
            out.append(p.description()).append("\n\n");
        }
        return out.toString();
    }
    String exportMarkdown() {
        String heading = title.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;");
        return "# " + heading + "\n\n" + narrative() + "\n";
    }

    private String prose(Turn turn) {
        // Replay 0.1.0 demo prefixed these three fixed passages with a verbatim echo of the action.
        // Remove only that exact fixture; don't rewrite user-authored or generated prose.
        String scene = turn.scene();
        if (turn.answer().isBlank()) return scene;
        String marker = " действует: «" + turn.answer() + "».\n\n";
        int pos = scene.indexOf(marker);
        if (pos < 1 || scene.substring(0,pos).contains("\n")) return scene;
        String rest = scene.substring(pos + marker.length());
        return switch (rest) {
            case "С другой стороны донёсся короткий стук. Кто-то явно пытался привлечь внимание, не выдавая себя.",
                 "Собеседник замолчал и положил на стол сложенную записку. На полях повторялось одно и то же имя.",
                 "Всё стихло. Остался след, который можно проверить сейчас, пока о нём не узнал никто другой." -> rest;
            default -> scene;
        };
    }
    JSONObject context() {
        return context(turns,notes.stream().filter(n->n.enabled()&&(!n.kind().equals(MemoryNote.PLOT)||n.atTurn()<=turns.size())).toList(),0,true);
    }
    JSONObject promptTurn(Turn t){return object("answer",t.answer(),"scene",prose(t));}
    JSONObject context(List<Turn> selected,List<MemoryNote> remembered,int omittedPosts,boolean includePoint){
        JSONArray profiles = new JSONArray();
        people.forEach(p -> profiles.put(p.profile()));
        JSONArray history = new JSONArray();
        for (Turn t : selected) history.put(promptTurn(t));
        return object("title", title, "era", era, "world", world, "point", includePoint?point:null,
                "people", profiles, "player", people.get(player).name(), "playerId",people.get(player).id(),
                "history", history,"omitted_history_posts",omittedPosts,"notes",MemoryNote.notesJson(remembered),
                "tones",new JSONArray(tones),"language",normalizeLanguage(language));
    }
    static JSONObject object(Object... input) {
        try {
            JSONObject x = new JSONObject();
            for (int i=0; i<input.length; i+=2) x.put((String) input[i], input[i+1]);
            return x;
        } catch (JSONException e) { throw new IllegalArgumentException(e); }
    }
}
