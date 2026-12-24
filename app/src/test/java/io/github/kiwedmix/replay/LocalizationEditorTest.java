package io.github.kiwedmix.replay;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.os.*;
import android.text.Spanned;
import android.text.style.StyleSpan;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.lang.reflect.Field;
import java.util.*;
import java.util.function.Predicate;
import org.json.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import org.robolectric.shadows.ShadowAlertDialog;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=34,qualifiers="w360dp-h800dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class LocalizationEditorTest {
    private static final List<String> OPTIONS=List.of("Look around","Ask a question","Wait","Leave");
    private MainActivity activity;
    private SharedPreferences prefs(){return RuntimeEnvironment.getApplication().getSharedPreferences("replay",Context.MODE_PRIVATE);}
    private void start(){activity=Robolectric.buildActivity(MainActivity.class).setup().get();idle();}
    private static void idle(){Shadows.shadowOf(Looper.getMainLooper()).idle();}
    private View screen(){return ((ViewGroup)activity.findViewById(android.R.id.content)).getChildAt(0);}
    private static View find(View view,Predicate<View> filter){if(filter.test(view))return view;if(view instanceof ViewGroup group)for(int i=0;i<group.getChildCount();i++){View v=find(group.getChildAt(i),filter);if(v!=null)return v;}return null;}
    private static TextView textAt(View view,String value){View v=find(view,x->x instanceof TextView t&&value.contentEquals(t.getText()));assertNotNull(value,v);return (TextView)v;}
    private static View described(View view,String value){View v=find(view,x->value.contentEquals(x.getContentDescription()==null?"":x.getContentDescription()));assertNotNull(value,v);return v;}
    private static void tap(View view){assertTrue(view.performClick());idle();}
    private static AlertDialog dialog(){return (AlertDialog)ShadowAlertDialog.getLatestAlertDialog();}
    private static View popup(){assertTrue(dialog().isShowing());return dialog().getWindow().getDecorView();}
    private static EditText fieldNamed(View root,String label){EditText input=(EditText)find(root,v->v instanceof EditText e&&find(root,x->x instanceof TextView t&&t.getLabelFor()==e.getId()&&label.contentEquals(t.getText()))!=null);assertNotNull(label,input);return input;}
    private String tr(String russian){return ReplayLocale.tr(prefs().getString("ui.language","ru"),russian);}
    private void seed() throws Exception{
        Story.Person person=new Story.Person("Персонажи","29","Архивист","Описание автора","","",List.of("Deutsch"));
        Story s=new Story("fixture","Настройки","1890","Порт","",List.of(person),0);s.language="de";s.formattingEnabled=true;
        s.turns.add(new Story.Turn("","**Bold** opening.",OPTIONS));
        s.turns.add(new Story.Turn("Look","_Quiet_ second.",OPTIONS));
        assertTrue(s.addRevision(1,new Story.Turn("Look","**Bold** chosen.",OPTIONS)));
        prefs().edit().putString("library",new JSONArray().put(person.json()).toString()).putString("stories",new JSONArray().put(s.json()).toString()).commit();
    }
    private Story current()throws Exception{Field field=MainActivity.class.getDeclaredField("current");field.setAccessible(true);return (Story)field.get(activity);}
    private void changeInterface(int index){
        tap(described(screen(),tr("Настройки")));Spinner language=(Spinner)described(screen(),tr("Язык приложения"));language.setSelection(index);idle();tap(textAt(screen(),tr("Применить язык")));
    }
    private void awaitWorker()throws Exception{Field field=MainActivity.class.getDeclaredField("worker");field.setAccessible(true);var work=(java.util.concurrent.ExecutorService)field.get(activity);work.submit(()->{}).get(5,java.util.concurrent.TimeUnit.SECONDS);idle();}
    private void capture(String key,boolean overlay)throws Exception{
        String dir=System.getProperty("replay.test.atlas");if(dir==null)return;View root=screen();root.measure(View.MeasureSpec.makeMeasureSpec(360,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(776,View.MeasureSpec.EXACTLY));root.layout(0,0,360,776);
        Bitmap bitmap=Bitmap.createBitmap(360,776,Bitmap.Config.ARGB_8888);Canvas canvas=new Canvas(bitmap);root.draw(canvas);
        if(overlay){canvas.drawColor(0xb0000000);View panel=popup();panel.measure(View.MeasureSpec.makeMeasureSpec(344,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(744,View.MeasureSpec.AT_MOST));panel.layout(0,0,panel.getMeasuredWidth(),panel.getMeasuredHeight());canvas.translate((360-panel.getWidth())/2f,(776-panel.getHeight())/2f);panel.draw(canvas);}
        File out=new File(dir,key+".png");out.getParentFile().mkdirs();try(FileOutputStream file=new FileOutputStream(out)){bitmap.compress(Bitmap.CompressFormat.PNG,100,file);}bitmap.recycle();
    }
    @Test public void interfaceLanguagesPersistIndependentlyAndDoNotTranslateUserData()throws Exception{
        seed();start();changeInterface(1);assertEquals("en",prefs().getString("ui.language",""));assertNotEquals("Настройки",tr("Настройки"));assertNotNull(textAt(screen(),tr("Настройки")));capture("90-interface-english",false);
        tap(described(screen(),tr("Новеллы")));assertNotNull(textAt(screen(),"Настройки"));tap(textAt(screen(),tr("Продолжить")));Story story=current();assertEquals("de",story.language);assertEquals("Настройки",story.title);assertNotNull(textAt(screen(),"Настройки"));assertNotNull(textAt(screen(),"Персонажи"));
        tap(described(screen(),tr("Настройки новеллы")));tap(textAt(popup(),tr("Сеттинг и тон")));Spinner storyLanguage=(Spinner)described(popup(),tr("Язык новеллы"));assertEquals(2,storyLanguage.getSelectedItemPosition());storyLanguage.setSelection(1);tap(textAt(popup(),tr("Сохранить")));assertEquals("en",story.language);assertEquals("en",prefs().getString("ui.language",""));
        activity.onBackPressed();idle();changeInterface(2);assertEquals("de",prefs().getString("ui.language",""));assertNotEquals("Настройки",tr("Настройки"));capture("91-interface-german",false);activity.finish();start();
        tap(described(screen(),tr("Персонажи")));tap(described(screen(),"Персонажи, Архивист, 29"));
        fieldNamed(popup(),tr("Языки персонажа")).setText("Русский, English, Deutsch, English");tap(textAt(popup(),tr("Сохранить")));
        Story.Person saved=Story.Person.read(new JSONArray(prefs().getString("library","[]")).getJSONObject(0));assertEquals(List.of("Русский","English","Deutsch"),saved.languages());assertEquals("Персонажи",saved.name());
        tap(described(screen(),tr("Новеллы")));tap(textAt(screen(),tr("Продолжить")));assertEquals("en",current().language);assertEquals("de",prefs().getString("ui.language",""));assertEquals("Настройки",current().title);
    }
    @Test public void creationPersistsDifferentStoryLanguageAndFormattingDefault()throws Exception{
        seed();prefs().edit().putString("ui.language","en").commit();start();tap(textAt(screen(),tr("К звёздам и безднам")));
        fieldNamed(screen(),tr("Название новеллы")).setText("Neue Geschichte");fieldNamed(screen(),tr("Первый абзац или сцена")).setText("Ein ruhiger Morgen.");
        Spinner language=(Spinner)described(screen(),tr("Язык новеллы"));language.setSelection(2);
        Switch formatting=(Switch)textAt(screen(),tr("Форматирование текста"));assertTrue(formatting.isChecked());tap(textAt(screen(),tr("Выбрать из библиотеки")));tap(described(popup(),"Персонажи, Архивист, 29"));capture("92-story-language-setup",false);
        tap(textAt(screen(),tr("Создать историю")));awaitWorker();Story s=current();assertNotNull(s);assertEquals("Neue Geschichte",s.title);assertEquals("de",s.language);assertTrue(s.formattingEnabled);assertEquals("en",prefs().getString("ui.language",""));assertEquals(List.of("Deutsch"),s.people.get(0).languages());
    }
    private void editor(){tap(described(screen(),tr("Настройки новеллы")));tap(textAt(popup(),tr("Редактор текста")));}
    private boolean bold(View root,String text){TextView v=textAt(root,text);return v.getText() instanceof Spanned spans&&spans.getSpans(0,spans.length(),StyleSpan.class).length>0;}
    private EditText post(int number){return (EditText)described(screen(),String.format(Locale.ROOT,tr("Редактировать пост %d"),number));}
    private View divider(){View v=find(screen(),x->"storyEditorSeparator".equals(x.getTag()));assertNotNull(v);return v;}
    @Test public void wholeStoryEditorProtectsSeparatorsAndKeepsVariantsAndFormattingReversible()throws Exception{
        seed();start();tap(textAt(screen(),"Продолжить"));Story s=current();
        assertTrue(bold(screen(),"Bold chosen."));Story.Revisions old=s.revisionAt(1);String first=s.turns.get(0).scene();
        editor();EditText opening=post(1),input=post(2);String original=input.getText().toString();View line=divider();
        assertFalse(line instanceof TextView);assertFalse(line.isFocusable());assertFalse(line.isClickable());
        assertFalse(original.contains(StoryEditor.SEPARATOR));assertEquals(first,opening.getText().toString());capture("93-whole-story-editor",false);
        // Select-all/delete in either field cannot select or remove the separate divider view.
        opening.getText().delete(0,opening.length());input.getText().delete(0,input.length());
        assertSame(line,divider());assertNotNull(line.getParent());
        tap(textAt(screen(),"Сохранить"));assertNotNull(opening.getError());assertEquals(first,s.turns.get(0).scene());assertEquals(old.selected(),s.turns.get(1));
        opening.setText(first);input.setText(original.replace("**Bold** chosen.","**Bold** revised."));tap(textAt(screen(),"Сохранить"));
        assertEquals(first,s.turns.get(0).scene());assertEquals("**Bold** revised.",s.turns.get(1).scene());assertEquals(old.selected().answer(),s.turns.get(1).answer());assertEquals(old.selected().options(),s.turns.get(1).options());assertEquals(old.inactive(),s.revisionAt(1).inactive());assertEquals(old.index(),s.revisionIndex(1));assertTrue(bold(screen(),"Bold revised."));
        editor();input=post(2);input.setText("Unsaved content");tap(textAt(screen(),"Отмена"));tap(textAt(popup(),"Закрыть"));assertEquals("**Bold** revised.",s.turns.get(1).scene());
        tap(described(screen(),"Настройки новеллы"));tap(textAt(popup(),"Сеттинг и тон"));Switch formatting=(Switch)textAt(popup(),"Форматирование текста");formatting.setChecked(false);tap(textAt(popup(),"Сохранить"));assertFalse(s.formattingEnabled);assertEquals("**Bold** revised.",s.turns.get(1).scene());assertFalse(bold(screen(),"Bold revised."));capture("94-formatting-disabled",false);
        tap(described(screen(),"Настройки новеллы"));tap(textAt(popup(),"Сеттинг и тон"));formatting=(Switch)textAt(popup(),"Форматирование текста");formatting.setChecked(true);tap(textAt(popup(),"Сохранить"));assertTrue(s.formattingEnabled);assertTrue(bold(screen(),"Bold revised."));capture("95-formatting-enabled",false);
    }
    @Test public void literalDividerTextInsidePostIsPreservedThroughEditorAndDisk()throws Exception{
        seed();prefs().edit().putString("ui.language","de").commit();start();tap(textAt(screen(),tr("Продолжить")));Story s=current();
        Story.Revisions second=s.revisionAt(1);
        editor();String updated="Opening changed.\n\n"+StoryEditor.SEPARATOR+"\n\nStill the first post.";
        post(1).setText(updated);assertFalse(divider() instanceof EditText);
        post(2).setText("Second edited.");
        tap(textAt(screen(),tr("Сохранить")));assertEquals(updated,s.point);assertEquals(updated,s.turns.get(0).scene());assertEquals("Second edited.",s.turns.get(1).scene());
        assertEquals(second.inactive(),s.revisionAt(1).inactive());assertEquals(second.index(),s.revisionIndex(1));
        Story saved=Story.read(new JSONArray(prefs().getString("stories","[]")).getJSONObject(0));
        assertEquals(updated,saved.point);assertEquals(updated,saved.turns.get(0).scene());assertEquals("Second edited.",saved.turns.get(1).scene());
        editor();assertEquals(updated,post(1).getText().toString());assertEquals("Second edited.",post(2).getText().toString());assertNotNull(divider());
        activity.onBackPressed();idle();assertEquals(updated,s.turns.get(0).scene());
    }

}
