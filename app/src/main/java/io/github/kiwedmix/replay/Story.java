package io.github.kiwedmix.replay;

import org.json.*;
import java.util.*;

final class Story {
    record Person(String name, String age, String job, String notes, String traits, String avatar) {
        static final int MAX_AVATAR = 32_768;
        Person(String name, String age, String job, String notes) { this(name, age, job, notes, "", ""); }
        Person {
            if (avatar.length() > MAX_AVATAR || (!avatar.isEmpty() && !avatar.matches("[A-Za-z0-9+/]+={0,2}")))
                avatar = "";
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
            return traits.isBlank()?object("name", name, "age", age, "job", job, "notes", notes)
                    :object("name", name, "age", age, "job", job, "notes", notes, "traits", traits);
        }
        JSONObject json() {
            if (avatar.isEmpty()) return profile();
            return object("name", name, "age", age, "job", job, "notes", notes, "traits", traits, "avatar", avatar);
        }
        static Person read(JSONObject x) {
            return new Person(x.optString("name"), x.optString("age"), x.optString("job"), x.optString("notes"),
                    x.optString("traits"), x.optString("avatar"));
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
    final String id, title, era, world, point;
    List<Person> people;
    final int player;
    final ArrayList<Turn> turns = new ArrayList<>();
    String draft = "";
    Story(String id, String title, String era, String world, String point, List<Person> people, int player) {
        this.id = id; this.title = title; this.era = era; this.world = world; this.point = point;
        this.people = List.copyOf(people); this.player = player;
        if (title.isBlank() || player < 0 || player >= people.size()) throw new IllegalArgumentException("Укажи название и своего персонажа.");
    }
    JSONObject json() {
        JSONArray p = new JSONArray(), t = new JSONArray();
        people.forEach(a -> p.put(a.json())); turns.forEach(a -> t.put(a.json()));
        return object("id", id, "title", title, "era", era, "world", world, "point", point, "people", p,
                "player", player, "turns", t, "draft", draft);
    }
    static Story read(JSONObject x) throws JSONException {
        JSONArray a = x.getJSONArray("people"), b = x.getJSONArray("turns");
        List<Person> p = new ArrayList<>();
        for (int i=0; i<a.length(); i++) p.add(Person.read(a.getJSONObject(i)));
        Story s = new Story(x.getString("id"), x.getString("title"), x.optString("era"), x.optString("world"),
                x.optString("point"), p, x.getInt("player"));
        for (int i=0; i<b.length(); i++) s.turns.add(Turn.read(b.getJSONObject(i)));
        s.draft = x.optString("draft");
        return s;
    }
    void replacePerson(int index, Person card) {
        ArrayList<Person> changed = new ArrayList<>(people);
        changed.set(index, card);
        people = List.copyOf(changed);
    }
    Story branch(String newId, String name, int keepTurns) {
        if (keepTurns < 1 || keepTurns > turns.size()) throw new IllegalArgumentException("Некорректный ход.");
        Story copy = new Story(newId,name,era,world,point,people,player);
        copy.turns.addAll(turns.subList(0,keepTurns));
        return copy;
    }
    List<String> scenes() {
        List<String> pages = new ArrayList<>();
        for (Turn v : turns) pages.add(prose(v));
        return List.copyOf(pages);
    }
    String narrative() { return String.join("\n\n", scenes()); }
    String exportText() { return title + "\n\n" + narrative() + "\n"; }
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
        JSONArray profiles = new JSONArray();
        people.forEach(p -> profiles.put(p.profile()));
        JSONArray history = new JSONArray();
        for (Turn t : turns) history.put(object("answer", t.answer(), "scene", prose(t)));
        return object("title", title, "era", era, "world", world, "point", point,
                "people", profiles, "player", people.get(player).name(), "history", history);
    }
    static JSONObject object(Object... input) {
        try {
            JSONObject x = new JSONObject();
            for (int i=0; i<input.length; i+=2) x.put((String) input[i], input[i+1]);
            return x;
        } catch (JSONException e) { throw new IllegalArgumentException(e); }
    }
}
