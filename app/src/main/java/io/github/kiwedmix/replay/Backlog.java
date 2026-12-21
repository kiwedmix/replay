package io.github.kiwedmix.replay;

import org.json.*;
import java.util.*;
import java.util.regex.*;

final class Backlog {
    private static final Pattern FIELD = Pattern.compile(
            "^\\h*(?:[-*•]\\h*)?(имя|возраст|профессия|занятие|name|age|occupation|profession|job)\\h*[:=—–]\\h*(.+?)\\h*$",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE | Pattern.MULTILINE);
    private static final Pattern WORD = Pattern.compile("[\\p{L}\\p{N}]+");
    private static final Set<String> COMMON = Set.of("этого","своего","которая","который","снова","того",
            "только","после","чтобы","теперь","перед","there","their","about","after","these","through");

    static Story.Person parseCard(Story.Person current) {
        String name=current.name(), age=current.age(), job=current.job();
        Matcher m=FIELD.matcher(current.notes());
        while(m.find()) {
            String value=m.group(2).strip();
            switch (m.group(1).toLowerCase(Locale.ROOT)) {
                case "имя", "name" -> { if(name.isBlank()) name=value; }
                case "возраст", "age" -> { if(age.isBlank()) age=value; }
                default -> { if(job.isBlank()) job=value; }
            }
        }
        // Keep the entire paste so the user can check it and nothing is discarded.
        return new Story.Person(name,age,job,current.notes(),current.traits(),current.avatar());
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
        return new Story.Person(guess(current.name(),text,NAME),guess(current.age(),text,AGE),
                guess(current.job(),text,JOB),text,traits,current.avatar());
    }
    private static String guess(String existing, String text, Pattern pattern) {
        if (!existing.isBlank()) return existing;
        Matcher match = pattern.matcher(text);
        return match.find()?match.group(1).strip():"";
    }

    record Match(Story story, int score, String reason) {}
    static List<Match> similar(Story source,List<Story> all) {
        List<Match> result=new ArrayList<>();
        Set<String> cast=castNames(source), world=words(source.world+" "+source.point);
        for(Story candidate:all) {
            if(source.id.equals(candidate.id)) continue;
            Set<String> overlap=castNames(candidate);
            overlap.retainAll(cast);
            Set<String> topic=words(candidate.world+" "+candidate.point);
            topic.retainAll(world);
            String epoch=source.era.strip();
            boolean sameEra=!epoch.isBlank() && epoch.equalsIgnoreCase(candidate.era.strip());
            int score=Math.min(3,overlap.size())*4+(sameEra?3:0)+Math.min(3,topic.size()/2);
            if(score==0) continue;
            List<String> reasons=new ArrayList<>();
            if(!overlap.isEmpty()) reasons.add("общие персонажи");
            if(sameEra) reasons.add("та же эпоха");
            if(topic.size()>=2) reasons.add("похожее описание мира");
            result.add(new Match(candidate,score,String.join(", ",reasons)));
        }
        result.sort(Comparator.comparingInt(Match::score).reversed().thenComparing(m->m.story().title,String.CASE_INSENSITIVE_ORDER));
        return result;
    }
    private static Set<String> castNames(Story s) {
        Set<String> result=new HashSet<>();
        for(Story.Person p:s.people) if(!p.name().isBlank()) result.add(p.name().strip().toLowerCase(Locale.ROOT));
        return result;
    }
    private static Set<String> words(String s) {
        Set<String> result=new HashSet<>(); Matcher m=WORD.matcher(s.toLowerCase(Locale.ROOT));
        while(m.find() && result.size()<300) {
            String w=m.group();
            if(w.length()>=4 && !COMMON.contains(w)) result.add(w);
        }
        return result;
    }

    record Backup(List<Story> stories, List<Story.Person> library) {}
    static JSONObject backup(List<Story> stories,List<Story.Person> library) {
        JSONArray s=new JSONArray(), l=new JSONArray();
        stories.forEach(x->s.put(x.json())); library.forEach(x->l.put(x.json()));
        return Story.object("format","replay-local-backup","version",1,"stories",s,"library",l);
    }
    static Backup readBackup(JSONObject doc) throws JSONException {
        if(!"replay-local-backup".equals(doc.optString("format")) || doc.optInt("version")!=1)
            throw new IllegalArgumentException("Это не поддерживаемая копия Replay.");
        JSONArray sa=doc.getJSONArray("stories"), la=doc.getJSONArray("library");
        if(sa.length()>5000 || la.length()>5000) throw new IllegalArgumentException("Слишком много записей.");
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
        return new Backup(List.copyOf(stories),List.copyOf(library));
    }
}
