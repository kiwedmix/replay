package io.github.kiwedmix.replay;

import org.json.*;
import java.util.*;
import java.util.regex.*;

final class Backlog {
    private static final Pattern FIELD = Pattern.compile(
            "^\\h*(?:[-*•]\\h*)?(имя|возраст|профессия|занятие|name|age|occupation|profession|job)\\h*[:=—–]\\h*(.+?)\\h*$",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE | Pattern.MULTILINE);
    static Story.Person parseCard(Story.Person current) {
        String name=current.name(), age=current.age(), job=current.job();
        Matcher m=FIELD.matcher(current.notes());
        while(m.find()) {
            String value=m.group(2).strip();
            switch (m.group(1).toLowerCase(Locale.ROOT)) {
                case "имя", "name" -> { if(name.isBlank()) name=value; }
                case "возраст", "age" -> { if(age.isBlank()) age=Story.Person.generatedAge(value.replaceFirst("(?iu)\\s+(?:лет|года?|years?(?: old)?)$",""),""); }
                default -> { if(job.isBlank()) job=value; }
            }
        }
        // Keep the entire paste so the user can check it and nothing is discarded.
        return new Story.Person(name,age,job,current.notes(),current.traits(),current.avatar(),current.languages(),current.id());
    }

    // Android's ICU-backed Pattern rejects UNICODE_CHARACTER_CLASS. Define word edges
    // explicitly to keep Cyrillic matching identical on Android and the desktop JVM.
    private static final int FLAGS = Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE;
    private static final String WORD_START = "(?<![\\p{L}\\p{M}\\p{N}_])";
    private static final String WORD_END = "(?![\\p{L}\\p{M}\\p{N}_])";
    private static final Pattern NAME = Pattern.compile(
            WORD_START + "(?i:(?:меня|его|е[её])\\s+зовут|(?:my|his|her) name is)"
            + "\\s+([\\p{Lu}][\\p{L}’'\\-]*(?:\\s+[\\p{Lu}][\\p{L}’'\\-]*){0,2})",
            Pattern.UNICODE_CASE);
    private static final Pattern AGE = Pattern.compile(
            "(?:" + WORD_START + "(?:мне|ему|ей)\\s+|[,—]\\s*)(\\p{Nd}{1,3})\\s*(?:лет|года?|years? old)"
            + WORD_END,FLAGS);
    private static final Pattern JOB = Pattern.compile(
            WORD_START + "(?:работает как|работаю как|по профессии|works as(?: an?)?|work as(?: an?)?)"
            + "\\s+([^.!?;\\n,]{1,60})",FLAGS);
    private static final Pattern CHARACTER = Pattern.compile(
            WORD_START + "(?:характер\\p{L}*|любит|боится|старается|предпочитает|мечтает|привык\\p{L}*|говорит|ненавидит|"
            + "упрям\\p{L}*|тих\\p{L}*|осторож\\p{L}*|спокой\\p{L}*|loner|wants|fears|loves|prefers|avoids)"
            + WORD_END,FLAGS);

    static Story.Person analyzeLocally(Story.Person current) {
        String text = current.notes();
        String traits = Arrays.stream(text.split("(?<=[.!?])\\s+|\\R+"))
                .map(String::strip).filter(line->line.length()<=360 && CHARACTER.matcher(line).find())
                .distinct().limit(3).reduce((a,b)->a+" "+b).orElse("В описании не нашлось явных черт характера.");
        return new Story.Person(guess(current.name(),text,NAME),current.age().isBlank()?Story.Person.generatedAge(guess("",text,AGE),""):current.age(),
                guess(current.job(),text,JOB),text,traits,current.avatar(),current.languages(),current.id());
    }
    private static String guess(String existing, String text, Pattern pattern) {
        if (!existing.isBlank()) return existing;
        Matcher match = pattern.matcher(text);
        return match.find()?match.group(1).strip():"";
    }

    record Setting(String id,String title,String era,String world){}
    record Folder(String id,String name){}
    static JSONArray settingsJson(List<Setting> entries){JSONArray a=new JSONArray();entries.forEach(x->a.put(Story.object("id",x.id(),"title",x.title(),"era",x.era(),"world",x.world())));return a;}
    static JSONArray foldersJson(List<Folder> entries){JSONArray a=new JSONArray();entries.forEach(x->a.put(Story.object("id",x.id(),"name",x.name())));return a;}
    static List<Setting> readSettings(JSONArray a)throws JSONException{ArrayList<Setting> out=new ArrayList<>();Set<String> seen=new HashSet<>();if(a!=null)for(int i=0;i<a.length();i++){JSONObject x=a.getJSONObject(i);String id=x.getString("id"),title=x.getString("title");if(!id.isBlank()&&!title.isBlank()&&seen.add(id))out.add(new Setting(id,title,x.optString("era"),x.optString("world")));}return out;}
    static List<Folder> readFolders(JSONArray a)throws JSONException{ArrayList<Folder> out=new ArrayList<>();Set<String> seen=new HashSet<>();if(a!=null)for(int i=0;i<a.length();i++){JSONObject x=a.getJSONObject(i);String id=x.getString("id"),name=x.getString("name");if(!id.isBlank()&&!name.isBlank()&&seen.add(id))out.add(new Folder(id,name));}return out;}
    record Backup(List<Story> stories,List<Story.Person> library,List<Setting> settingsLibrary,List<Folder> folders,List<MemoryNote> notesLibrary) {
        Backup(List<Story> stories,List<Story.Person> library){this(stories,library,List.of(),List.of(),List.of());}
        Backup(List<Story> stories,List<Story.Person> library,List<Setting> settingsLibrary,List<Folder> folders){this(stories,library,settingsLibrary,folders,List.of());}
    }
    static JSONObject backup(List<Story> stories,List<Story.Person> library,List<Setting> settings,List<Folder> folders,List<MemoryNote> notesLibrary){
        JSONObject doc=backup(stories,library,settings,folders);
        try{doc.put("notesLibrary",MemoryNote.notesJson(notesLibrary));}catch(JSONException e){throw new IllegalStateException(e);}return doc;
    }
    static JSONObject backup(List<Story> stories,List<Story.Person> library,List<Setting> settings,List<Folder> folders){JSONObject doc=backup(stories,library);try{doc.put("settingsLibrary",settingsJson(settings));doc.put("folders",foldersJson(folders));}catch(JSONException e){throw new IllegalStateException(e);}return doc;}
    static JSONObject backup(List<Story> stories,List<Story.Person> library) {
        JSONArray s=new JSONArray(), l=new JSONArray();
        stories.forEach(x->s.put(x.json())); library.forEach(x->l.put(x.json()));
        return Story.object("format","replay-local-backup","version",1,"stories",s,"library",l);
    }
    static Backup readBackup(JSONObject doc) throws JSONException {
        if(!"replay-local-backup".equals(doc.optString("format")) || doc.optInt("version")!=1)
            throw new IllegalArgumentException("Это не поддерживаемая копия Replay.");
        JSONArray sa=doc.getJSONArray("stories"), la=doc.getJSONArray("library");
        JSONArray notes=doc.optJSONArray("notesLibrary");
        if(sa.length()>5000 || la.length()>5000 || (notes!=null&&notes.length()>5000)) throw new IllegalArgumentException("Слишком много записей.");
        List<Story> stories=new ArrayList<>(); List<Story.Person> library=new ArrayList<>();
        Set<String> seen=new HashSet<>();
        for(int i=0;i<sa.length();i++) {
            Story s=Story.read(sa.getJSONObject(i));
            if(s.id.isBlank() || s.turns.isEmpty() || !seen.add(s.id)) throw new IllegalArgumentException("Некорректная новелла.");
            stories.add(s);
        }
        for(int i=0;i<la.length();i++) {
            Story.Person p=Story.Person.read(la.getJSONObject(i));
            if(p.name().isBlank()) throw new IllegalArgumentException("Карточка без имени.");
            library.add(p);
        }
        return new Backup(List.copyOf(stories),List.copyOf(library),readSettings(doc.optJSONArray("settingsLibrary")),readFolders(doc.optJSONArray("folders")),MemoryNote.readNotes(notes));
    }
}
