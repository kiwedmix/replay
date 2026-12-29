package io.github.kiwedmix.replay;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import java.io.File;
import java.io.FileOutputStream;
import java.util.List;
import java.util.Locale;
import java.util.function.Predicate;
import org.json.JSONArray;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=34,qualifiers="w360dp-h800dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class ProviderGuideUiTest {
    private MainActivity activity;
    private static SharedPreferences prefs(){return RuntimeEnvironment.getApplication().getSharedPreferences("replay",Context.MODE_PRIVATE);}
    private static void idle(){Shadows.shadowOf(Looper.getMainLooper()).idle();}
    private void start(String language){
        prefs().edit().putString("ui.language",language).commit();
        activity=Robolectric.buildActivity(MainActivity.class).setup().get();idle();
    }
    private View screen(){return ((ViewGroup)activity.findViewById(android.R.id.content)).getChildAt(0);}
    private static View find(View view,Predicate<View> filter){
        if(filter.test(view))return view;
        if(view instanceof ViewGroup group)for(int i=0;i<group.getChildCount();i++){View hit=find(group.getChildAt(i),filter);if(hit!=null)return hit;}
        return null;
    }
    private static View described(View root,String value){
        View found=find(root,v->value.contentEquals(v.getContentDescription()==null?"":v.getContentDescription()));
        assertNotNull(value,found);return found;
    }
    private static View textAt(View root,String text){
        View found=find(root,v->v instanceof TextView t&&text.contentEquals(t.getText()));
        assertNotNull(text,found);return found;
    }
    private static EditText field(View root,String label){
        EditText input=(EditText)find(root,v->v instanceof EditText e&&find(root,x->x instanceof TextView t&&t.getLabelFor()==e.getId()&&label.contentEquals(t.getText()))!=null);
        assertNotNull(label,input);return input;
    }
    private String tr(String russian){return ReplayLocale.tr(prefs().getString("ui.language","ru"),russian);}
    private static void tap(View view){assertTrue(view.performClick());idle();}
    private void measureLayout(){
        View root=screen();root.measure(View.MeasureSpec.makeMeasureSpec(360,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(776,View.MeasureSpec.EXACTLY));root.layout(0,0,360,776);
        idle();
    }
    private void capture(String name)throws Exception{
        measureLayout();String dir=System.getProperty("replay.test.atlas");if(dir==null)return;
        Bitmap image=Bitmap.createBitmap(360,776,Bitmap.Config.ARGB_8888);screen().draw(new Canvas(image));
        File file=new File(dir,name+".png");file.getParentFile().mkdirs();try(FileOutputStream out=new FileOutputStream(file)){image.compress(Bitmap.CompressFormat.PNG,100,out);}image.recycle();
    }
    @Test public void apiGuideContainsEveryProviderAndPreservesTheUnsavedFormInAllLanguages()throws Exception{
        String[] providers={Models.DEMO,Models.GROQ,Models.ROUTER,Models.GEMINI,Models.NIM,Models.SILICON,Models.DEEPSEEK,Models.KIMI,Models.QWEN,Models.CHATGPT};
        for(String locale:List.of("ru","en","de")){
            prefs().edit().clear().commit();start(locale);
            tap(described(screen(),tr("Настройки")));
            Spinner provider=(Spinner)described(screen(),tr("Провайдер модели"));
            provider.setSelection(1);idle();
            EditText key=field(screen(),tr("Новый API-ключ"));
            key.setText("mock-unsaved-key");
            View old=screen();
            tap(described(screen(),tr("Как получить API-ключи")));
            assertNotSame(old,screen());textAt(screen(),tr("API-ключи"));
            for(String name:providers){
                ApiKeyGuide.Entry entry=ApiKeyGuide.entry(name);
                textAt(screen(),tr(entry.provider()));textAt(screen(),tr(entry.steps()));
                if(!"ru".equals(locale))assertNotEquals(entry.steps(),tr(entry.steps()));
                if(!entry.url().isEmpty())assertTrue(entry.url().startsWith("https://"));
            }
            assertNull(find(screen(),v->v instanceof EditText));
            if("en".equals(locale))capture("106-api-key-guide-en");
            activity.onBackPressed();idle();assertSame(old,screen());assertEquals("mock-unsaved-key",key.getText().toString());
            assertEquals(1,provider.getSelectedItemPosition());
            assertFalse(prefs().contains("api."+Models.GROQ));
            // Selecting ChatGPT hides the traditional credential inputs; no request is sent until the user expressly acts.
            provider.setSelection(providers.length-1);idle();
            textAt(screen(),tr("Продолжить с ChatGPT"));textAt(screen(),tr("ИСПОЛЬЗОВАНИЕ ПЛАНА CHATGPT"));
            assertFalse(key.isShown());assertFalse(prefs().contains("api."+Models.CHATGPT));
            if("de".equals(locale))capture("107-chatgpt-setup-de");
            activity.finish();idle();
        }
    }
    @Test public void jumpButtonSwitchesDirectionAtBottomAndKeepsDraftAndProse()throws Exception{
        prefs().edit().clear().commit();
        Story.Person person=new Story.Person("Элиас","29","Архивист","");
        Story story=new Story("jump-fixture","Длинная новелла","1927","Архив","",List.of(person),0);
        List<String> options=List.of("Первый","Второй","Третий","Четвёртый");
        for(int i=0;i<14;i++){
            String prose=("Пост "+i+". Длинный абзац текста для прокрутки. ").repeat(12);
            story.turns.add(new Story.Turn(i==0?"":"Ход",prose,options));
        }
        story.draft="Незавершённый ход.";
        prefs().edit().putString("stories",new JSONArray().put(story.json()).toString()).putString("library",new JSONArray().put(person.json()).toString()).commit();
        start("ru");
        tap(textAt(screen(),"Продолжить"));measureLayout();
        ScrollView reader=(ScrollView)find(screen(),v->v instanceof ScrollView && v.getParent() instanceof ViewGroup);
        assertNotNull(reader);
        View arrow=find(screen(),v->"chatJump".equals(v.getTag()));assertNotNull(arrow);
        reader.scrollTo(0,0);idle();
        assertTrue(reader.canScrollVertically(1));assertEquals(tr("В конец чата"),arrow.getContentDescription());capture("108-chat-jump-end");
        tap(arrow);
        assertFalse(reader.canScrollVertically(1));assertTrue(reader.canScrollVertically(-1));
        assertEquals(tr("В начало чата"),arrow.getContentDescription());capture("109-chat-jump-start");
        tap(arrow);
        assertEquals(0,reader.getScrollY());assertEquals(tr("В конец чата"),arrow.getContentDescription());
        assertNotNull(find(screen(),v->v instanceof EditText e && story.draft.contentEquals(e.getText())));
        Story saved=Story.read(new JSONArray(prefs().getString("stories","[]")).getJSONObject(0));
        assertEquals(story.draft,saved.draft);assertEquals(story.turns,saved.turns);
    }
    @Test public void planGenerationFailureDoesNotRetryOrFallback()throws Exception{
        prefs().edit().clear().putString("provider",Models.CHATGPT).commit();start("en");
        java.util.concurrent.atomic.AtomicInteger calls=new java.util.concurrent.atomic.AtomicInteger(),failed=new java.util.concurrent.atomic.AtomicInteger();
        java.lang.reflect.Method launch=MainActivity.class.getDeclaredMethod("launchGeneration",Models.Settings.class,java.util.concurrent.Callable.class,java.util.function.Consumer.class,Runnable.class);
        launch.setAccessible(true);
        java.util.concurrent.Callable<Object> work=()->{calls.incrementAndGet();throw new org.json.JSONException("mock malformed reply");};
        java.util.function.Consumer<Object> done=result->{throw new AssertionError("Unexpected success");};
        launch.invoke(activity,new Models.Settings(Models.CHATGPT,"fixture",""),work,done,(Runnable)failed::incrementAndGet);
        java.lang.reflect.Field field=MainActivity.class.getDeclaredField("worker");field.setAccessible(true);
        java.util.concurrent.ExecutorService worker=(java.util.concurrent.ExecutorService)field.get(activity);
        for(int i=0;i<3;i++){worker.submit(()->{}).get(5,java.util.concurrent.TimeUnit.SECONDS);idle();}
        assertEquals(1,calls.get());assertEquals(1,failed.get());assertEquals(Models.CHATGPT,prefs().getString("provider",""));
    }
    @Test public void retryPolicyNeverResendsAfterUncertainDeliveryOrQuota()throws Exception{
        var method=MainActivity.class.getDeclaredMethod("retryableGenerationFailure",Throwable.class);
        method.setAccessible(true);
        assertEquals(true,method.invoke(null,new java.net.UnknownHostException("mock")));
        assertEquals(true,method.invoke(null,new org.json.JSONException("mock invalid generation")));
        assertEquals(false,method.invoke(null,new java.net.SocketTimeoutException("mock uncertain delivery")));
        assertEquals(false,method.invoke(null,new java.io.IOException("mock HTTP 429")));
        assertEquals(false,method.invoke(null,new ChatGPTSession.Failure("stream_incomplete")));
        assertEquals(false,MainActivity.safeDocumentUri(android.net.Uri.parse("file:///private/fixture")));
        assertEquals(true,MainActivity.safeDocumentUri(android.net.Uri.parse("content://fixture/document")));
    }
    @Test public void expandedGuideAndChatControlsAreLocalized(){
        String[] keys={"API-ключи","Как получить API-ключи","Вернуться к настройкам","Открыть официальный сайт","В начало чата","В конец чата","Продолжить с ChatGPT","Выбрать аккаунт ChatGPT","Используется план ChatGPT","Лимит ChatGPT исчерпан","Управление использованием","Не удалось подтвердить вход в ChatGPT.","Загрузить доступные модели","Резерв ответа","Память новеллы","Редактор текста","Язык приложения","Язык новеллы","Языки персонажа","Форматирование текста"};
        for(String key:keys)for(String locale:List.of("en","de")){
            String translated=ReplayLocale.tr(locale,key);
            assertNotEquals(key+" missing in "+locale,key,translated);
            assertFalse(translated.isBlank());
        }
    }
}
