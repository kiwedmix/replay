package io.github.kiwedmix.replay;

import java.util.*;
import java.util.regex.Pattern;

/** Lossless text view of the selected post versions; reply metadata never enters the editor. */
final class StoryEditor {
    static final String SEPARATOR="—".repeat(24);
    private static final String BOUNDARY="\n\n"+SEPARATOR+"\n\n";
    private static final Pattern BOUNDARIES=Pattern.compile("\\r?\\n\\r?\\n"+Pattern.quote(SEPARATOR)+"\\r?\\n\\r?\\n");

    record Snapshot(String point,List<Story.Turn> turns,Map<Integer,Story.Revisions> historical,Story.Revisions latest) {}
    static Snapshot snapshot(Story story) {
        return new Snapshot(story.point,List.copyOf(story.turns),Map.copyOf(story.historicalRevisions),story.revisionSnapshot());
    }
    static void restore(Story story,Snapshot state) {
        story.point=state.point();
        story.turns.clear();
        story.turns.addAll(state.turns());
        story.historicalRevisions.clear();
        story.historicalRevisions.putAll(state.historical());
        story.restoreRevisions(state.latest());
    }
    static String exportText(Story story) {
        StringJoiner text=new StringJoiner(BOUNDARY);
        for(String scene:story.scenes()) text.add(reservedLines(scene,true));
        return text.toString();
    }
    static void apply(Story story,String text) {
        int count=story.turns.size();
        if(count==0&&text.isBlank()) return;
        String[] parts=BOUNDARIES.split(text,-1);
        if(parts.length!=count) throw new IllegalArgumentException("Число постов изменилось. Не удаляй и не добавляй линии-разделители.");
        List<String> scenes=new ArrayList<>(parts.length);
        for(String part:parts)scenes.add(reservedLines(part,false));
        applyParts(story,scenes);
    }
    /** Native structured editor supplies raw per-post prose; arbitrary lines inside posts are ordinary text. */
    static void applyParts(Story story,List<String> parts) {
        int count=story.turns.size();
        if(parts.size()!=count) throw new IllegalArgumentException("Число постов изменилось. Не удаляй и не добавляй линии-разделители.");
        List<String> visible=story.scenes();
        List<Story.Turn> changes=new ArrayList<>(count);
        for(int i=0;i<count;i++) {
            String scene=parts.get(i);
            if(scene.isBlank()) throw new IllegalArgumentException("Пост "+(i+1)+" не может быть пустым.");
            Story.Turn old=story.turns.get(i);
            changes.add(scene.equals(visible.get(i))?old:new Story.Turn(old.answer(),scene,old.options()));
        }
        // Validate the entire document first, so even the first post survives a later error.
        for(int i=0;i<count;i++) if(changes.get(i)!=story.turns.get(i)) {
            story.editTurn(i,changes.get(i));
            if(i==0) story.point=changes.get(i).scene();
        }
    }
    private static String reservedLines(String text,boolean escape) {
        String[] lines=text.split("\n",-1);
        for(int i=0;i<lines.length;i++) {
            String line=lines[i];
            int leading=0;
            while(leading<line.length()&&line.charAt(leading)=='\\') leading++;
            int end=line.length()-(line.endsWith("\r")?1:0);
            if(leading>end || !line.substring(leading,end).equals(SEPARATOR)) continue;
            if(escape) lines[i]="\\"+line;
            else if(leading>0) lines[i]=line.substring(1);
            else throw new IllegalArgumentException("Сохрани пустую строку по обе стороны каждой линии-разделителя.");
        }
        return String.join("\n",lines);
    }
}
