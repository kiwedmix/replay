package io.github.kiwedmix.replay;

import org.json.*;
import java.util.*;

final class Story {
    record Person(String name, String age, String job, String notes) {
        JSONObject json() { return object("name", name, "age", age, "job", job, "notes", notes); }
        static Person read(JSONObject x) {
            return new Person(x.optString("name"), x.optString("age"), x.optString("job"), x.optString("notes"));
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
    final List<Person> people;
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
    String exportText() {
        StringBuilder t = new StringBuilder(title).append("\n\n");
        for (Turn v : turns) {
            if (!v.answer.isBlank()) t.append(people.get(player).name()).append(": ").append(v.answer).append("\n\n");
            t.append(v.scene()).append("\n\n");
        }
        return t.toString().stripTrailing() + "\n";
    }
    JSONObject context() {
        JSONObject x = json(); x.remove("id"); x.remove("draft");
        JSONArray history = new JSONArray();
        for (Turn t : turns) history.put(object("answer", t.answer(), "scene", t.scene()));
        return object("title", title, "era", era, "world", world, "point", point,
                "people", x.opt("people"), "player", people.get(player).name(), "history", history);
    }
    static JSONObject object(Object... input) {
        try {
            JSONObject x = new JSONObject();
            for (int i=0; i<input.length; i+=2) x.put((String) input[i], input[i+1]);
            return x;
        } catch (JSONException e) { throw new IllegalArgumentException(e); }
    }
}
