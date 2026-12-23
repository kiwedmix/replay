package io.github.kiwedmix.replay;
import android.content.*;
import android.text.Spanned;
import android.text.style.StyleSpan;
import android.view.*;
import android.widget.*;
import java.util.*;
import java.util.function.Predicate;
import org.json.JSONArray;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=34,qualifiers="w360dp-h800dp-mdpi")
public class LocaleRichTest {
    private static View find(View view, Predicate<View> test) {
        if (test.test(view)) return view;
        if (view instanceof ViewGroup group)
            for(int i=0;i<group.getChildCount();i++) {
                View result=find(group.getChildAt(i),test);
                if (result!=null) return result;
            }
        return null;
    }
    private static View tree(MainActivity a) { return a.findViewById(android.R.id.content); }
    private static TextView text(MainActivity a, String expected) {
        View node=find(tree(a),v->v instanceof TextView t && expected.contentEquals(t.getText()));
        assertNotNull(expected,node);
        return (TextView)node;
    }
    private static SharedPreferences prefs() {
        return RuntimeEnvironment.getApplication().getSharedPreferences("replay",Context.MODE_PRIVATE);
    }
    @Test public void actualNovelRenderingIsIndependentFromAppLocaleAndRetainsRaw() throws Exception {
        String raw="**Bold** and *italic*.";
        Story story=new Story("story-id","Новая новелла","1900","World",raw,List.of(new Story.Person("Mira","29","","")),0);
        story.language="de"; story.formattingEnabled=true;
        story.turns.add(new Story.Turn("",raw,List.of("One","Two","Three","Four")));
        String initial=new JSONArray().put(story.json()).toString();
        prefs().edit().putString("ui.language","en").putString("stories",initial).commit();
        MainActivity a=Robolectric.buildActivity(MainActivity.class).setup().get();
        text(a,"Personal library");
        text(a,"Новая новелла");
        assertTrue(text(a,"Continue").performClick());
        TextView rich=text(a,"Bold and italic.");
        assertTrue(rich.isTextSelectable());
        assertTrue(rich.getText() instanceof Spanned);
        assertEquals(2,((Spanned)rich.getText()).getSpans(0,rich.length(),StyleSpan.class).length);
        assertEquals(raw,Story.read(new JSONArray(prefs().getString("stories","[]")).getJSONObject(0)).turns.get(0).scene());
        a.finish();
        story.formattingEnabled=false;
        prefs().edit().remove("ui.resume").putString("ui.language","de").putString("stories",new JSONArray().put(story.json()).toString()).commit();
        MainActivity b=Robolectric.buildActivity(MainActivity.class).setup().get();
        text(b,"Persönliche Bibliothek");
        assertTrue(text(b,"Fortsetzen").performClick());
        TextView plain=text(b,"Bold and italic.");
        assertTrue(plain.isTextSelectable());
        if (plain.getText() instanceof Spanned spans) assertEquals(0,spans.getSpans(0,plain.length(),StyleSpan.class).length);
        assertEquals(raw,Story.read(new JSONArray(prefs().getString("stories","[]")).getJSONObject(0)).turns.get(0).scene());
    }
}
