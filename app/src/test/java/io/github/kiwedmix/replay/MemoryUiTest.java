package io.github.kiwedmix.replay;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.os.*;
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
public class MemoryUiTest {
    private static final List<String> OPTIONS=List.of("Look around","Ask a question","Wait","Leave");
    private MainActivity activity;
    private SharedPreferences prefs(){return RuntimeEnvironment.getApplication().getSharedPreferences("replay",Context.MODE_PRIVATE);}
    private static void idle(){Shadows.shadowOf(Looper.getMainLooper()).idle();}
    private void start(){activity=Robolectric.buildActivity(MainActivity.class).setup().get();idle();}
    private View screen(){return ((ViewGroup)activity.findViewById(android.R.id.content)).getChildAt(0);}
    private static View find(View view,Predicate<View> filter){if(filter.test(view))return view;if(view instanceof ViewGroup group)for(int i=0;i<group.getChildCount();i++){View v=find(group.getChildAt(i),filter);if(v!=null)return v;}return null;}
    private static TextView textAt(View view,String value){View v=find(view,x->x instanceof TextView t&&value.contentEquals(t.getText()));assertNotNull(value,v);return (TextView)v;}
    private static View described(View view,String value){View v=find(view,x->value.contentEquals(x.getContentDescription()==null?"":x.getContentDescription()));assertNotNull(value,v);return v;}
    private static void tap(View view){assertTrue(view.performClick());idle();}
    private static AlertDialog dialog(){return (AlertDialog)ShadowAlertDialog.getLatestAlertDialog();}
    private static View popup(){assertTrue(dialog().isShowing());return dialog().getWindow().getDecorView();}
    private static EditText fieldNamed(View root,String label){EditText input=(EditText)find(root,v->v instanceof EditText e&&find(root,x->x instanceof TextView t&&t.getLabelFor()==e.getId()&&label.contentEquals(t.getText()))!=null);assertNotNull(label,input);return input;}
    private Story current()throws Exception{Field field=MainActivity.class.getDeclaredField("current");field.setAccessible(true);return (Story)field.get(activity);}
    private List<MemoryNote> readLibrary()throws Exception{return MemoryNote.readNotes(new JSONArray(prefs().getString("notesLibrary","[]")));}
    private void seed()throws Exception{
        Story.Person p=new Story.Person("Мира","29","Архивист","Старый архив").withId("person-01");
        Story s=new Story("story-01","История","1890","Порт","Сцена 1",List.of(p),0);
        s.settingId="setting-01";s.turns.add(new Story.Turn("","Сцена 1",OPTIONS));s.turns.add(new Story.Turn("Look","Сцена 2",OPTIONS));
        prefs().edit().putString("library",new JSONArray().put(p.json()).toString()).putString("stories",new JSONArray().put(s.json()).toString())
                .putString("settingsLibrary",Backlog.settingsJson(List.of(new Backlog.Setting("setting-01","Порт","1890","Мир"))).toString()).commit();
    }
    private void capture(String key,boolean overlay)throws Exception{
        String dir=System.getProperty("replay.test.atlas");if(dir==null)return;
        View root=screen();root.measure(View.MeasureSpec.makeMeasureSpec(360,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(776,View.MeasureSpec.EXACTLY));root.layout(0,0,360,776);
        Bitmap bitmap=Bitmap.createBitmap(360,776,Bitmap.Config.ARGB_8888);Canvas canvas=new Canvas(bitmap);root.draw(canvas);
        if(overlay){canvas.drawColor(0xb0000000);View panel=popup();panel.measure(View.MeasureSpec.makeMeasureSpec(344,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(744,View.MeasureSpec.AT_MOST));panel.layout(0,0,panel.getMeasuredWidth(),panel.getMeasuredHeight());canvas.translate((360-panel.getWidth())/2f,(776-panel.getHeight())/2f);panel.draw(canvas);}
        File out=new File(dir,key+".png");out.getParentFile().mkdirs();try(FileOutputStream file=new FileOutputStream(out)){bitmap.compress(Bitmap.CompressFormat.PNG,100,file);}bitmap.recycle();
    }
    private void createLinkedCritical()throws Exception{
        tap(described(screen(),"Заметки"));capture("100-notes-library-empty",false);
        tap(textAt(screen(),"Новая заметка"));
        fieldNamed(popup(),"Название").setText("Секрет");
        fieldNamed(popup(),"Текст заметки").setText("Мира скрывает письмо от всех.");
        fieldNamed(popup(),"Метки заметки").setText("архив, тайна");
        ((Spinner)described(popup(),"Тип заметки")).setSelection(1);
        ((CheckBox)described(popup(),"Связанные персонажи: Мира")).setChecked(true);
        ((CheckBox)described(popup(),"Связанные сеттинги: Порт")).setChecked(true);
        ((Spinner)described(popup(),"Кому известно")).setSelection(1);
        idle();capture("101-note-editor",true);
        tap(textAt(popup(),"Сохранить"));assertEquals(1,readLibrary().size());capture("102-notes-library-filled",false);
    }
    private void openMemory(){tap(described(screen(),"Новеллы"));tap(textAt(screen(),"Продолжить"));tap(described(screen(),"Настройки новеллы"));tap(textAt(popup(),"Память новеллы"));}
    @Test public void notesAttachAndLocalOverridePersistsWithoutChangingLibrary()throws Exception{
        seed();start();createLinkedCritical();MemoryNote library=readLibrary().get(0);
        assertEquals(MemoryNote.CRITICAL,library.kind());assertEquals(List.of("person-01"),library.personIds());assertEquals(List.of("setting-01"),library.settingIds());assertEquals(List.of("author"),library.knownBy());assertEquals(List.of("архив","тайна"),library.tags());
        openMemory();Story story=current();assertEquals(List.of(library),story.notes);assertNotNull(textAt(screen(),"Секрет"));capture("103-story-memory",false);
        tap(textAt(screen(),"Предпросмотр контекста"));assertNotNull(textAt(popup(),"Данные, выбранные для следующего запроса:"));assertNotNull(textAt(popup(),"Мира скрывает письмо от всех."));capture("104-context-preview",true);tap(textAt(popup(),"Закрыть"));
        tap(textAt(screen(),"Редактировать"));fieldNamed(popup(),"Текст заметки").setText("Локальная версия.");tap(textAt(popup(),"Сохранить"));
        assertEquals("Локальная версия.",story.notes.get(0).text());assertEquals(library.text(),readLibrary().get(0).text());
        Switch include=(Switch)textAt(screen(),"Включать в контекст");include.setChecked(false);idle();assertFalse(story.notes.get(0).enabled());assertTrue(readLibrary().get(0).enabled());
        tap(textAt(screen(),"Подтянуть заметки"));assertEquals("Локальная версия.",story.notes.get(0).text());assertFalse(story.notes.get(0).enabled());
        activity.finish();start();tap(textAt(screen(),"Продолжить"));Story saved=current();assertEquals("Локальная версия.",saved.notes.get(0).text());assertFalse(saved.notes.get(0).enabled());assertEquals("Сцена 1",saved.turns.get(0).scene());assertEquals("Сцена 2",saved.turns.get(1).scene());
    }
    @Test public void fullContextSwitchPersistsAndRestoresBudget()throws Exception{
        seed();start();openMemory();Story story=current();
        story.contextWindow=2048;story.outputReserve=256;
        for(int i=0;i<5;i++)story.turns.add(new Story.Turn("Look","Long "+i+" "+"Архив молчит. ".repeat(700),OPTIONS));
        assertTrue(Models.previewContext(story,"Look").excludedPosts()>0);
        Switch toggle=(Switch)textAt(screen(),"Ограничивать контекст Replay");assertTrue(toggle.isChecked());
        toggle.setChecked(false);idle();assertFalse(current().contextBudgetEnabled);
        assertEquals(0,Models.previewContext(current(),"Look").excludedPosts());capture("0115-full-context",false);
        tap(textAt(screen(),"Предпросмотр контекста"));
        assertNotNull(textAt(popup(),"Ограничение контекста Replay отключено."));
        assertNotNull(textAt(popup(),"Постов в контексте: 7."));capture("0115-full-context-preview",true);tap(textAt(popup(),"Закрыть"));
        activity.finish();start();openMemory();
        assertFalse(current().contextBudgetEnabled);assertEquals(7,current().turns.size());
        toggle=(Switch)textAt(screen(),"Ограничивать контекст Replay");assertFalse(toggle.isChecked());toggle.setChecked(true);idle();
        assertTrue(current().contextBudgetEnabled);assertTrue(Models.previewContext(current(),"Look").excludedPosts()>0);
    }
    private void awaitWorker()throws Exception{Field field=MainActivity.class.getDeclaredField("worker");field.setAccessible(true);var work=(java.util.concurrent.ExecutorService)field.get(activity);work.submit(()->{}).get(5,java.util.concurrent.TimeUnit.SECONDS);idle();}
    @Test public void plotProposalRequiresAcceptanceAndKeepsProse()throws Exception{
        seed();start();openMemory();Story story=current();
        tap(textAt(screen(),"Предложить обновление сюжетной памяти"));awaitWorker();
        assertNotNull(textAt(popup(),"Предложение сюжетной памяти"));assertTrue(story.notes.isEmpty());capture("105-plot-review",true);
        tap(textAt(popup(),"Отклонить"));assertTrue(story.notes.isEmpty());
        tap(textAt(screen(),"Предложить обновление сюжетной памяти"));awaitWorker();
        fieldNamed(popup(),"Текст заметки").setText("Проверенная память.");tap(textAt(popup(),"Принять"));
        assertEquals(1,story.notes.size());assertEquals(MemoryNote.PLOT,story.notes.get(0).kind());assertEquals("Проверенная память.",story.notes.get(0).text());
        assertEquals(2,story.notes.get(0).atTurn());assertEquals("Сцена 1",story.turns.get(0).scene());assertEquals("Сцена 2",story.turns.get(1).scene());
        assertTrue(readLibrary().isEmpty());
    }
}
