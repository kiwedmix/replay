package io.github.kiwedmix.replay;

import java.util.*;
import org.json.*;

/** One reusable author note or immutable story-local snapshot. Only the local copy is edited in play. */
record MemoryNote(String id,String title,String text,List<String> tags,String kind,
                  List<String> personIds,List<String> settingIds,List<String> storyIds,
                  List<String> knownBy,boolean enabled,int atTurn) {
    static final String ORDINARY="ordinary",CRITICAL="critical",PLOT="plot",AUTHOR="author";
    MemoryNote {
        if(id==null||id.isBlank()||title==null||title.isBlank()||text==null||text.isBlank())
            throw new IllegalArgumentException("Заметке нужны название и текст.");
        id=id.strip();title=title.strip();
        kind=switch(kind==null?"":kind.toLowerCase(Locale.ROOT)) {case CRITICAL -> CRITICAL;case PLOT -> PLOT;default -> ORDINARY;};
        tags=clean(tags,true);personIds=clean(personIds,false);settingIds=clean(settingIds,false);
        storyIds=clean(storyIds,false);knownBy=clean(knownBy,false);
        if(knownBy.stream().anyMatch(AUTHOR::equalsIgnoreCase))knownBy=List.of(AUTHOR);
        atTurn=Math.max(0,atTurn);
    }
    private static List<String> clean(List<String> list,boolean ignoreCase) {
        LinkedHashMap<String,String> seen=new LinkedHashMap<>();
        if(list!=null)for(String item:list)if(item!=null&&!item.isBlank()){
            String value=item.strip();seen.putIfAbsent(ignoreCase?value.toLowerCase(Locale.ROOT):value,value);
        }
        return List.copyOf(seen.values());
    }
    MemoryNote withEnabled(boolean enabled) {
        return new MemoryNote(id,title,text,tags,kind,personIds,settingIds,storyIds,knownBy,enabled,atTurn);
    }
    MemoryNote withAtTurn(int turn) {
        return new MemoryNote(id,title,text,tags,kind,personIds,settingIds,storyIds,knownBy,enabled,turn);
    }
    boolean matchesStory(Story story) {
        return storyIds.contains(story.id)||(!story.settingId.isBlank()&&settingIds.contains(story.settingId))
                ||story.people.stream().anyMatch(p->personIds.contains(p.id()));
    }
    JSONObject json() {
        return Story.object("id",id,"title",title,"text",text,"tags",new JSONArray(tags),"kind",kind,
                "personIds",new JSONArray(personIds),"settingIds",new JSONArray(settingIds),"storyIds",new JSONArray(storyIds),
                "knownBy",new JSONArray(knownBy),"enabled",enabled,"atTurn",atTurn);
    }
    private static List<String> list(JSONObject x,String key) {
        JSONArray array=x.optJSONArray(key);ArrayList<String> values=new ArrayList<>();
        if(array!=null)for(int i=0;i<array.length();i++)if(array.opt(i) instanceof String value)values.add(value);
        return values;
    }
    static MemoryNote read(JSONObject x) {
        return new MemoryNote(x.optString("id"),x.optString("title"),x.optString("text"),list(x,"tags"),
                x.optString("kind",ORDINARY),list(x,"personIds"),list(x,"settingIds"),list(x,"storyIds"),list(x,"knownBy"),
                x.optBoolean("enabled",true),x.optInt("atTurn",0));
    }
    static JSONArray notesJson(List<MemoryNote> notes) {
        JSONArray a=new JSONArray();notes.forEach(n->a.put(n.json()));return a;
    }
    static List<MemoryNote> readNotes(JSONArray a) {
        ArrayList<MemoryNote> result=new ArrayList<>();Set<String> seen=new HashSet<>();
        if(a!=null)for(int i=0;i<a.length();i++){
            JSONObject x=a.optJSONObject(i);if(x==null)continue;
            try{MemoryNote n=read(x);if(seen.add(n.id()))result.add(n);}
            catch(IllegalArgumentException ignored){/* A broken optional note never erases a novel. */}
        }
        return List.copyOf(result);
    }
}
