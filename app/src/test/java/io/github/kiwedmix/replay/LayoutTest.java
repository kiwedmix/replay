package io.github.kiwedmix.replay;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.os.*;
import android.util.Base64;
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
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.*;
import org.robolectric.shadows.ShadowAlertDialog;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=34,qualifiers="w360dp-h800dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class LayoutTest {
    private static final String SCENE="Северный порт молчал. Волны ворочались у самых ступеней, и только фонарь у причала не давал улицам раствориться в тумане. За дверью мелькнул свет. Мира Вейл остановилась и прислушалась.";
    private static final List<String> OPTIONS=List.of("Осмотреть дверь и оставить метку на косяке","Окликнуть незнакомца","Проверить окна со двора","Спрятаться за колонной");

    private MainActivity activity;
    private SharedPreferences prefs() {
        return RuntimeEnvironment.getApplication().getSharedPreferences("replay",Context.MODE_PRIVATE);
    }
    private void start() { activity=Robolectric.buildActivity(MainActivity.class).setup().get(); idle(); }
    private View screen() {
        return ((ViewGroup)activity.findViewById(android.R.id.content)).getChildAt(0);
    }
    private static void idle() { Shadows.shadowOf(Looper.getMainLooper()).idle(); }
    private static View find(View view, Predicate<View> filter) {
        if(filter.test(view)) return view;
        if(view instanceof ViewGroup group) for(int i=0;i<group.getChildCount();i++) {
            View found=find(group.getChildAt(i),filter); if(found!=null)return found;
        }
        return null;
    }
    private static TextView textAt(View view,String text) {
        View target=find(view,x->x instanceof TextView t && text.contentEquals(t.getText()));
        assertNotNull(text,target); return (TextView)target;
    }
    private static View described(View view,String text) {
        View target=find(view,x->text.contentEquals(x.getContentDescription()==null?"":x.getContentDescription()));
        assertNotNull(text,target); return target;
    }
    private static void tap(View view) { assertTrue(view.performClick()); idle(); }
    private static AlertDialog dialog() {
        return (AlertDialog)ShadowAlertDialog.getLatestAlertDialog();
    }
    private static View popup() {
        assertTrue(dialog().isShowing()); return dialog().getWindow().getDecorView();
    }
    private static void close() { dialog().dismiss(); idle(); }
    private static String avatar(int shade) {
        Bitmap image=Bitmap.createBitmap(144,144,Bitmap.Config.ARGB_8888);
        Canvas c=new Canvas(image); Paint p=new Paint(); c.drawColor(shade);
        c.scale(1.5f,1.5f); p.setColor(0xffe4cbb9); c.drawCircle(49,33,16,p);
        p.setColor(0xff293541); c.drawRoundRect(23,51,76,108,14,14,p);
        ByteArrayOutputStream data=new ByteArrayOutputStream(); image.compress(Bitmap.CompressFormat.JPEG,80,data);
        image.recycle(); return Base64.encodeToString(data.toByteArray(),Base64.NO_WRAP);
    }
    private void seed() throws Exception {
        Story.Person mira=new Story.Person("Мира Вейл","29","Архивист","Ищет письма из закрытых архивов.","",avatar(0xff385961));
        Story.Person lis=new Story.Person("Лис Морро","34","Инженер","Умеет ремонтировать старые маяки.","",avatar(0xff655050));
        Story.Person zoya=new Story.Person("Зоя Рэй","23","Метеоролог","Следит за приливами.","","");
        prefs().edit().putString("library",new JSONArray().put(mira.json()).put(lis.json()).put(zoya.json()).toString()).commit();
        JSONArray stories=new JSONArray();
        for(String title:List.of("Сигнал маяка","Карта приливов","Дом на краю ночи","Город под стеклом")){
            Story s=new Story(title,title,"1890-е годы","Северный порт под туманом.",SCENE,List.of(mira,lis,zoya),0);
            s.turns.add(new Story.Turn("",SCENE,OPTIONS));
            s.turns.add(new Story.Turn("Подойти","Мира сделала шаг вперёд. Туман расступился, и на камне блеснул ключ. На лестнице тихо отсчитывали шаги.",OPTIONS));
            stories.put(s.json());
        }
        prefs().edit().putString("stories",stories.toString()).commit();
    }
    private static void measure(View v,int w,int h,boolean exact) {
        v.measure(View.MeasureSpec.makeMeasureSpec(w,View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(h,exact?View.MeasureSpec.EXACTLY:View.MeasureSpec.AT_MOST));
        v.layout(0,0,v.getMeasuredWidth(),v.getMeasuredHeight());
    }
    private static final int WIDTH=360,HEIGHT=776;
    private void saveBitmap(Bitmap bitmap,String dir,String key)throws Exception{
        File output=new File(dir,key+".png"); output.getParentFile().mkdirs();
        try(FileOutputStream file=new FileOutputStream(output)){bitmap.compress(Bitmap.CompressFormat.PNG,100,file);}
        bitmap.recycle();
    }
    private void print(String key,boolean overlay) throws Exception {
        String dir=System.getProperty("replay.test.atlas");if(dir==null)return;
        View root=screen();measure(root,WIDTH,HEIGHT,true);
        Bitmap viewport=Bitmap.createBitmap(WIDTH,HEIGHT,Bitmap.Config.ARGB_8888);
        Canvas live=new Canvas(viewport);root.draw(live);
        if(overlay){
            live.drawColor(0xb0000000);View dialog=popup();measure(dialog,344,HEIGHT-32,false);
            live.translate((WIDTH-dialog.getWidth())/2f,(HEIGHT-dialog.getHeight())/2f);dialog.draw(live);
            saveBitmap(viewport,dir,key);return;
        }
        ScrollView scroll=(ScrollView)find(root,v->v instanceof ScrollView && v.getParent() instanceof LinearLayout l && l.getParent()==root);
        if(scroll==null)scroll=(ScrollView)find(root,v->v instanceof ScrollView);
        if(scroll==null||scroll.getChildCount()==0){saveBitmap(viewport,dir,key);return;}
        View content=scroll.getChildAt(0);int extra=Math.max(0,content.getHeight()-scroll.getHeight());
        if(extra==0){saveBitmap(viewport,dir,key);return;}
        saveBitmap(viewport,dir,key+"-viewport");
        Bitmap full=Bitmap.createBitmap(WIDTH,HEIGHT+extra,Bitmap.Config.ARGB_8888);Canvas c=new Canvas(full);
        android.graphics.drawable.Drawable backdrop=root.getBackground();
        if(backdrop!=null){android.graphics.Rect old=new android.graphics.Rect(backdrop.getBounds());backdrop.setBounds(0,0,WIDTH,HEIGHT+extra);backdrop.draw(c);backdrop.setBounds(old);root.setBackground(null);}else c.drawColor(ReplayUi.BG);
        try{
            int[] location=new int[2];scroll.getLocationInWindow(location);
            c.save();c.clipRect(0,0,WIDTH,scroll.getTop());root.draw(c);c.restore();
            c.save();c.clipRect(0,scroll.getTop(),WIDTH,scroll.getBottom()+extra);c.translate(location[0],scroll.getTop());content.draw(c);c.restore();
            c.save();c.clipRect(0,scroll.getBottom()+extra,WIDTH,full.getHeight());c.translate(0,extra);root.draw(c);c.restore();
        }finally{if(backdrop!=null)root.setBackground(backdrop);}
        saveBitmap(full,dir,key);
    }
    @Test public void actualScreensAndEntryPoints() throws Exception {
        start(); print("06-empty-shelf",false);
        assertNull(find(screen(),v->v instanceof TextView t&&"Как долго ты готов продолжать?".contentEquals(t.getText())));
        measure(screen(),WIDTH,HEIGHT,true);
        TextView heading=textAt(screen(),"Личная библиотека");
        float scaledDp=activity.getResources().getDisplayMetrics().scaledDensity;
        assertEquals(48*new Appearance(Appearance.DEFAULT_SIZE,Appearance.DEFAULT_HUE,Appearance.DEFAULT_BRIGHTNESS).scale()*scaledDp,heading.getTextSize(),.01f);
        assertTrue(heading.getLineCount()>0);
        assertEquals(0,heading.getLayout().getEllipsisCount(heading.getLineCount()-1));
        View navIcon=described(screen(),"Новеллы");
        FrameLayout nav=(FrameLayout)((View)navIcon.getParent()).getParent();
        assertEquals(328,nav.getWidth());
        assertEquals(46,nav.getChildAt(0).getWidth());
        ViewGroup navItems=(ViewGroup)nav.getChildAt(1);assertEquals(5,navItems.getChildCount());
        assertEquals("Новеллы",navItems.getChildAt(0).getContentDescription());assertEquals("Персонажи",navItems.getChildAt(1).getContentDescription());assertEquals("Библиотека сеттингов",navItems.getChildAt(2).getContentDescription());assertEquals("Заметки",navItems.getChildAt(3).getContentDescription());assertEquals("Настройки",navItems.getChildAt(4).getContentDescription());
        tap(described(screen(),"Персонажи")); print("07-empty-people",false);
        seed(); activity.finish(); start();
        print("01-shelf",false);
        tap(described(screen(),"Персонажи")); print("17-people",false);
        measure(screen(),WIDTH,HEIGHT,true);
        View tile=described(screen(),"Мира Вейл, Архивист, 29");
        assertEquals(Math.round(tile.getWidth()*4f/3),tile.getHeight());
        tap(tile); print("03-character",true);
        TextView cancel=textAt(popup(),"Отмена"), save=textAt(popup(),"Сохранить");
        assertTrue(((ViewGroup)save.getParent()).indexOfChild(cancel)<((ViewGroup)save.getParent()).indexOfChild(save));
        close(); assertTrue(tile.performLongClick()); print("18-delete-card",true); close();
        tap(textAt(screen(),"Новый персонаж")); print("19-new-character",true);
        View wrap=popup();
        EditText first=(EditText)find(wrap,v->v instanceof EditText);
        first.setText("Анна");
        EditText age=(EditText)find(wrap,v->v instanceof EditText e && "Например, 29".contentEquals(e.getHint()));
        age.setText("нет"); assertEquals("",age.getText().toString());
        age.setText("17"); tap(textAt(wrap,"Добавить")); assertTrue(dialog().isShowing()); assertNotNull(age.getError());
        age.setText("18"); tap(textAt(wrap,"Добавить")); assertFalse(dialog().isShowing());
        tap(described(screen(),"Новеллы")); tap(textAt(screen(),"К звёздам и безднам")); print("08-new-story",false);
        assertNull(find(screen(),v->v instanceof TextView t && "Назад".contentEquals(t.getText())));
        tap(textAt(screen(),"Выбрать из библиотеки")); print("09-pick-character",true);
        tap(described(popup(),"Мира Вейл, Архивист, 29")); print("02-story-setup",false);
        EditText epoch=(EditText)find(screen(),v->v instanceof EditText e && ((TextView)find(screen(),label->
                label instanceof TextView t && t.getLabelFor()==e.getId() && "Эпоха".contentEquals(t.getText())))!=null);
        assertNotNull(epoch); epoch.setText("1890-е годы");
        tap(described(screen(),"Помощь ИИ: сеттинг")); assertNotNull(textAt(popup(),"Полный рандом")); assertNotNull(textAt(popup(),"Улучшить текст")); print("11-world-wand",true); close();
        EditText opening=(EditText)find(screen(),v->v instanceof EditText e && find(screen(),label->
                label instanceof TextView t && t.getLabelFor()==e.getId() && "Первый абзац или сцена".contentEquals(t.getText()))!=null);
        assertNotNull(opening); opening.setText(SCENE);
        measure(screen(),WIDTH,HEIGHT,true);
        View wand=described(screen(),"Помощь ИИ: отправная точка");
        assertSame(opening.getParent(),((View)wand.getParent()).getParent());
        assertEquals(48,wand.getWidth()); assertTrue(opening.getPaddingEnd()>wand.getWidth());
        tap(wand); assertNotNull(textAt(popup(),"Полный рандом")); assertNotNull(textAt(popup(),"Улучшить текст")); print("12-opening-wand",true); close();
        tap(described(screen(),"Убрать персонажа: Мира Вейл")); print("10-remove-character",true); close();
        tap(textAt(screen(),"Создать нового персонажа"));
        ((EditText)find(popup(),v->v instanceof EditText)).setText("Илара");
        tap(textAt(popup(),"Добавить")); print("20-save-to-library",true);
        TextView decline=textAt(popup(),"Отменить"), keep=textAt(popup(),"Сохранить");
        assertEquals("secondary",decline.getTag(R.id.appearance_role));
        assertEquals("primary",keep.getTag(R.id.appearance_role));
        tap(decline);
        activity.onBackPressed(); idle();
        tap(textAt(screen(),"Продолжить")); print("04-chat",false);
        assertNotNull(described(screen(),"Отправить вариант 4"));
        tap(described(screen(),"Вставить вариант 1 для правки"));
        View input=find(screen(),x->x instanceof EditText);
        assertEquals(OPTIONS.get(0),((EditText)input).getText().toString());
        // Capture the waiting view deterministically before a fast demo reply can arrive.
        Field active=MainActivity.class.getDeclaredField("current"); active.setAccessible(true);
        var pending=MainActivity.class.getDeclaredMethod("chatPending",Story.class,boolean.class);
        pending.setAccessible(true); pending.invoke(activity,active.get(activity),true);
        print("13-waiting",false); pending.invoke(activity,active.get(activity),false);
        tap(described(screen(),"Настройки новеллы")); print("05-story-menu",true);
        for(String action:new String[]{"Редактировать персонажей","Сеттинг и тон","Скачать .txt","Скачать .md","Экспорт персонажей и сеттинга","Переместить в папку","Удалить новеллу","Акцент новеллы"}){Button b=(Button)textAt(popup(),action);assertNotNull(b.getCompoundDrawablesRelative()[0]);assertNull(b.getCompoundDrawablesRelative()[1]);assertEquals(Gravity.CENTER,b.getGravity());}
        TextView close=textAt(popup(),"Закрыть");
        assertEquals("primary",close.getTag(R.id.appearance_role));
        tap(textAt(popup(),"Редактировать персонажей")); print("14-story-cast",true);
        View selected=described(popup(),"Мира Вейл, Архивист, 29"); assertTrue(selected.isSelected()); tap(selected);print("53-edit-story-character",true);close();
        View gear=described(screen(),"Настройки новеллы"); measure(screen(),WIDTH,HEIGHT,true); assertTrue(gear.getLeft()>0);
        tap(gear); assertNull(find(popup(),v->v instanceof TextView t && "Создать ветку".contentEquals(t.getText())));tap(textAt(popup(),"Удалить новеллу"));print("54-delete-novel-confirmation",true);close();
        assertNotNull(described(screen(),"Создать ветку после поста 1"));
        assertNotNull(described(screen(),"Редактировать пост 1"));
        Story prior=(Story)active.get(activity);
        int turnCount=prior.turns.size();
        tap(described(screen(),"Отправить вариант 1"));
        Field executor=MainActivity.class.getDeclaredField("worker"); executor.setAccessible(true);
        var work=(java.util.concurrent.ExecutorService)executor.get(activity);
        work.submit(()->{}).get(5,java.util.concurrent.TimeUnit.SECONDS);
        idle();
        assertEquals(turnCount+1,prior.turns.size());
        String delivered=prior.turns.get(turnCount).scene();
        assertEquals(2,delivered.split("\n\n").length);
        assertFalse(delivered.contains(OPTIONS.get(0)));
        assertNotNull(textAt(screen(),delivered));
        print("25-new-post",false);
        activity.onBackPressed(); idle();
        tap(described(screen(),"Настройки")); print("21-settings",false);
        tap(described(screen(),"Что входит в резервную копию")); print("23-backup-help",true); close();
        var importPreview=MainActivity.class.getDeclaredMethod("confirmImport",Backlog.Backup.class);
        importPreview.setAccessible(true);
        importPreview.invoke(activity,new Backlog.Backup(List.of(),List.of(new Story.Person("Аврора","22","Фонарщик",""))));
        print("24-import",true); close();
        prefs().edit().putString("provider",Models.GEMINI).commit();
        activity.onBackPressed(); idle(); tap(described(screen(),"Настройки")); print("22-gemini",false);
    }
    @Test public void regeneratingPreviewingAndBranchingLatestResponse() throws Exception {
        seed(); start();
        tap(textAt(screen(),"Продолжить"));
        Field active=MainActivity.class.getDeclaredField("current"); active.setAccessible(true);
        var original=(Story)active.get(activity);
        String oldScene=original.turns.get(original.turns.size()-1).scene();
        View regen=described(screen(),"Перегенерировать");
        View one=textAt((View)regen.getParent(),"Версия 1 из 1");
        assertSame(one.getParent(),regen.getParent());
        measure(screen(),WIDTH,HEIGHT,true);
        assertTrue(one.getRight()<=regen.getLeft());
        assertTrue(regen.getLeft()>=0 && regen.getRight()<=((View)regen.getParent()).getWidth());
        tap(described(screen(),"Вставить вариант 1 для правки"));
        String userDraft=original.draft;
        View send=described(screen(),"Отправить вариант 1"), copy=described(screen(),"Вставить вариант 1 для правки");
        assertSame(send.getParent(),copy.getParent());
        assertEquals(0,((ViewGroup)send.getParent()).indexOfChild(send));
        assertEquals(2,((ViewGroup)copy.getParent()).indexOfChild(copy));
        assertTrue(((ImageButton)copy).getDrawable().getIntrinsicWidth() < ((ImageButton)send).getDrawable().getIntrinsicWidth());
        tap(described(screen(),"Перегенерировать")); awaitWorker();
        assertEquals(2,original.revisionCount());
        assertEquals(1,original.revisionIndex());
        assertEquals(userDraft,original.draft);
        assertNotEquals(oldScene,original.turns.get(original.turns.size()-1).scene());
        assertNotNull(textAt(screen(),"Версия 2 из 2"));print("26-response-versions",false);
        assertNull(find(screen(),v->"Предыдущая версия поста".equals(v.getContentDescription())));
        View post=find(screen(),v->"Версия 2 из 2".equals(v.getStateDescription()));
        assertNotNull(post);
        measure(screen(),WIDTH,HEIGHT,true);
        swipe(post,30,125,24,24);
        assertEquals(oldScene,original.turns.get(original.turns.size()-1).scene());
        View firstVersion=find(screen(),v->"Версия 1 из 2".equals(v.getStateDescription()));
        assertNotNull(firstVersion);
        measure(screen(),WIDTH,HEIGHT,true);
        swipe(firstVersion,135,35,24,24);
        assertEquals(1,original.revisionIndex());
        View secondVersion=find(screen(),v->"Версия 2 из 2".equals(v.getStateDescription()));
        assertNotNull(secondVersion); measure(screen(),WIDTH,HEIGHT,true);
        swipe(secondVersion,45,145,10,105);
        assertEquals("Diagonal scroll must not switch revision",1,original.revisionIndex());
        swipe(secondVersion,30,125,24,24);
        assertEquals(oldScene,original.turns.get(original.turns.size()-1).scene());
        tap(described(screen(),"Создать ветку"));
        var branch=(Story)active.get(activity);print("27-branch-reader",false);
        assertNotEquals(original.id,branch.id);
        assertEquals(oldScene,branch.turns.get(branch.turns.size()-1).scene());
        assertEquals(1,branch.revisionCount()); assertEquals(2,original.revisionCount());
        activity.onBackPressed(); idle();
        View shelf=screen();
        assertNotEquals("",original.folderId);assertEquals(original.folderId,branch.folderId);
        assertEquals("2",((TextView)described(shelf,"Новелл: 2")).getText().toString());assertNull(find(shelf,v->v.getContentDescription()!=null&&v.getContentDescription().toString().startsWith("Новелла в папке:")));print("38-folder-preview",false);
        tap(described(shelf,"Папка: "+original.title)); shelf=screen();print("39-folder-branches",false);
        java.util.ArrayList<View> buttons=new java.util.ArrayList<>();
        find(shelf,v->{ if(v instanceof Button b && "Открыть".contentEquals(b.getText())) buttons.add(v); return false; });
        tap(buttons.get(0));
        var parent=(Story)active.get(activity);
        assertEquals(original.id,parent.id);
        tap(described(screen(),"Отправить вариант 1")); awaitWorker();
        assertEquals(1,parent.revisionCount());
        assertEquals(oldScene,parent.turns.get(parent.turns.size()-2).scene());
        assertEquals(3,parent.turns.size());
    }

    private static void swipe(View view,float start,float end,float yStart,float yEnd) {
        long now=SystemClock.uptimeMillis();
        int[] actions={MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP};
        for(int i=0;i<actions.length;i++) {
            float t=i/2f;
            MotionEvent event=MotionEvent.obtain(now,now+i*50,actions[i],start+(end-start)*t,yStart+(yEnd-yStart)*t,0);
            view.dispatchTouchEvent(event); event.recycle();
        }
        idle();
    }
    private void awaitWorker() throws Exception {
        Field executor=MainActivity.class.getDeclaredField("worker"); executor.setAccessible(true);
        var work=(java.util.concurrent.ExecutorService)executor.get(activity);
        work.submit(()->{}).get(5,java.util.concurrent.TimeUnit.SECONDS);
        idle();
    }

    @Test public void deleteOnlySelectedNovelFromGear() throws Exception {
        Story.Person person=new Story.Person("Мира","29","Архивист","Собирает письма.");
        Story selected=new Story("delete-only","Одинаковое название","","","",List.of(person),0);
        Story sameTitle=new Story("keep-same-title",selected.title,"","","",List.of(person),0);
        Story.Turn opening=new Story.Turn("",SCENE,OPTIONS);
        selected.turns.add(opening); sameTitle.turns.add(opening);
        Story branch=selected.branch("keep-branch","Самостоятельная ветка",1);
        String stored=new JSONArray().put(selected.json()).put(sameTitle.json()).put(branch.json()).toString();
        String characterData=new JSONArray().put(person.json()).toString();
        prefs().edit().putString("stories",stored).putString("library",characterData)
                .putString("ui.resume",selected.id).putString("provider","Демо").commit();
        start(); tap(textAt(screen(),"Продолжить"));
        tap(described(screen(),"Настройки новеллы")); tap(textAt(popup(),"Удалить новеллу"));
        assertNotNull(textAt(popup(),"Удалить новеллу?"));
        tap(textAt(popup(),"Отмена"));
        assertEquals(stored,prefs().getString("stories",null));
        assertEquals(selected.id,prefs().getString("ui.resume",null));
        tap(described(screen(),"Настройки новеллы")); tap(textAt(popup(),"Удалить новеллу"));
        tap(textAt(popup(),"Удалить"));
        assertNotNull(textAt(screen(),"Личная библиотека"));
        assertFalse(prefs().contains("ui.resume"));
        JSONArray surviving=new JSONArray(prefs().getString("stories","[]"));
        assertEquals(2,surviving.length());
        assertEquals(sameTitle.id,surviving.getJSONObject(0).getString("id"));
        assertEquals(branch.id,surviving.getJSONObject(1).getString("id"));
        assertEquals(characterData,prefs().getString("library",null));
        assertEquals("Демо",prefs().getString("provider",null));
        activity.finish(); start();
        assertNotNull(textAt(screen(),sameTitle.title));
        assertNotNull(textAt(screen(),branch.title));
        assertEquals(surviving.toString(),prefs().getString("stories",null));
    }

    @Test public void openingNewVersionDoesNotRewritePersistedData() throws Exception {
        seed();
        prefs().edit().putString("provider",Models.GEMINI).putString("model."+Models.GEMINI,"gemini-fixture")
            .putString("api."+Models.GEMINI,"opaque-keystore-ciphertext-fixture")
            .putInt("ui.textSize",74).putInt("ui.accentHue",211).putInt("ui.accentBrightness",71)
            .putString("ui.resume","Сигнал маяка").commit();
        Map<String,?> before=prefs().getAll();
        start(); tap(described(screen(),"Настройки")); activity.finish(); start();
        assertEquals(before,prefs().getAll());
    }

    @Test public void historicalPostEditAndBranch() throws Exception {
        seed();start();tap(textAt(screen(),"Продолжить"));
        Field active=MainActivity.class.getDeclaredField("current");active.setAccessible(true);
        Story original=(Story)active.get(activity);String tail=original.turns.get(original.turns.size()-1).scene();
        tap(described(screen(),"Редактировать пост 1"));print("28-edit-older-post",true);EditText scene=(EditText)find(popup(),v->v instanceof EditText e&&e.getVisibility()==View.VISIBLE);
        scene.setText("Ручное вступление");tap(textAt(popup(),"Сохранить"));assertEquals("Ручное вступление",original.turns.get(0).scene());assertEquals(tail,original.turns.get(original.turns.size()-1).scene());
        tap(described(screen(),"Перегенерировать пост 1"));awaitWorker();print("29-older-versions",false);assertEquals(2,original.revisionCount(0));assertEquals(tail,original.turns.get(original.turns.size()-1).scene());
        tap(described(screen(),"Создать ветку после поста 1"));print("30-older-branch",false);Story branch=(Story)active.get(activity);assertEquals(1,branch.turns.size());assertEquals(2,original.turns.size());assertEquals(branch.folderId,original.folderId);
    }

    @Test public void toneChipsAcceptArbitraryTagsAndPersist() throws Exception {
        seed();start();tap(textAt(screen(),"Продолжить"));tap(described(screen(),"Настройки новеллы"));tap(textAt(popup(),"Сеттинг и тон"));print("31-story-setting",true);
        EditText input=(EditText)described(popup(),"Новая метка тона");
        input.setText("флафф, медленное развитие,ангст");tap(described(popup(),"Добавить метку тона"));print("32-story-tone-tags",true);
        assertNotNull(described(popup(),"Убрать метку: флафф"));assertNotNull(described(popup(),"Убрать метку: медленное развитие"));assertEquals(LinearLayout.HORIZONTAL,((LinearLayout)described(popup(),"Убрать метку: флафф").getParent()).getOrientation());
        tap(described(popup(),"Убрать метку: флафф"));
        input.setText("светлая комедия");input.onEditorAction(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);idle();
        tap(textAt(popup(),"Сохранить"));
        Field active=MainActivity.class.getDeclaredField("current");active.setAccessible(true);Story story=(Story)active.get(activity);
        assertEquals(List.of("медленное развитие","ангст","светлая комедия"),story.tones);
        tap(described(screen(),"Настройки новеллы"));tap(textAt(popup(),"Сеттинг и тон"));assertNotNull(described(popup(),"Убрать метку: светлая комедия"));close();
    }

    @Test public void storyAccentIsLocalAndCanReset() throws Exception {
        seed();start();tap(textAt(screen(),"Продолжить"));
        Field active=MainActivity.class.getDeclaredField("current");active.setAccessible(true);Story original=(Story)active.get(activity);
        int sharedHue=prefs().getInt("ui.accentHue",Appearance.DEFAULT_HUE);
        tap(described(screen(),"Настройки новеллы"));tap(textAt(popup(),"Акцент новеллы"));print("33-story-accent-inherited",true);
        Switch own=(Switch)find(popup(),v->v instanceof Switch);assertNotNull(own);assertFalse(own.isChecked());own.setChecked(true);idle();
        SeekBar hue=(SeekBar)find(popup(),v->v instanceof SeekBar bar&&bar.getMax()==359);
        SeekBar bright=(SeekBar)find(popup(),v->v instanceof SeekBar bar&&bar.getMax()==100);
        hue.setProgress(312);bright.setProgress(74);print("34-story-accent-custom",true);tap(textAt(popup(),"Сохранить"));print("35-custom-accent-reader",false);
        assertEquals(312.0,original.accentHue,0);assertEquals(74.0,original.accentBrightness,0);
        assertEquals(sharedHue,prefs().getInt("ui.accentHue",Appearance.DEFAULT_HUE));
        Field uiField=MainActivity.class.getDeclaredField("ui");uiField.setAccessible(true);Field appearance=ReplayUi.class.getDeclaredField("appearance");appearance.setAccessible(true);
        assertEquals(312,((Appearance)appearance.get(uiField.get(activity))).hue());
        activity.onBackPressed();idle();assertEquals(sharedHue,((Appearance)appearance.get(uiField.get(activity))).hue());
        tap(textAt(screen(),"Продолжить"));assertEquals(312,((Appearance)appearance.get(uiField.get(activity))).hue());
        tap(described(screen(),"Настройки новеллы"));tap(textAt(popup(),"Акцент новеллы"));
        own=(Switch)find(popup(),v->v instanceof Switch);assertTrue(own.isChecked());own.setChecked(false);tap(textAt(popup(),"Сохранить"));
        assertNull(original.accentHue);assertNull(original.accentBrightness);assertEquals(sharedHue,((Appearance)appearance.get(uiField.get(activity))).hue());
    }

    @Test public void foldersSettingsLibraryAndSetupAlignment() throws Exception {
        seed();start();measure(screen(),WIDTH,HEIGHT,true);
        View fresh=described(screen(),"Новая папка");assertEquals(Math.round(fresh.getWidth()*4f/3),fresh.getHeight());assertEquals(Gravity.START,textAt(fresh,"Новая папка").getGravity()&Gravity.RELATIVE_HORIZONTAL_GRAVITY_MASK);assertNull(find(fresh,v->v instanceof TextView t&&"Собрать новеллы".contentEquals(t.getText())));
        tap(fresh);print("36-new-folder-dialog",true);((EditText)find(popup(),v->v instanceof EditText)).setText("Коллекция");tap(textAt(popup(),"Создать"));
        View folder=described(screen(),"Папка: Коллекция");measure(screen(),WIDTH,HEIGHT,true);assertEquals(Math.round(folder.getWidth()*4f/3),folder.getHeight());
        tap(folder);print("37-empty-folder",false);tap(described(screen(),"Назад к папкам"));tap(textAt(screen(),"Продолжить"));
        tap(described(screen(),"Настройки новеллы"));tap(textAt(popup(),"Переместить в папку"));print("40-move-to-folder",true);tap(textAt(popup(),"Коллекция"));
        activity.onBackPressed();idle();assertEquals("1",((TextView)described(screen(),"Новелл: 1")).getText().toString());
        tap(described(screen(),"Библиотека сеттингов"));print("41-settings-library-empty",false);
        tap(textAt(screen(),"Новый сеттинг"));print("42-new-setting",true);
        ArrayList<EditText> fields=new ArrayList<>();find(popup(),v->{if(v instanceof EditText e)fields.add(e);return false;});
        fields.get(0).setText("Северный порт");fields.get(1).setText("1890-е");fields.get(2).setText("Старый маяк, туманная гавань и город у моря.");tap(textAt(popup(),"Сохранить"));
        print("43-settings-library-filled",false);View tile=described(screen(),"Сеттинг: Северный порт");measure(screen(),WIDTH,HEIGHT,true);assertTrue(tile.getHeight()<=Math.round(tile.getWidth()*3f/4));
        tap(textAt(screen(),"Редактировать"));print("44-setting-editor",true);AlertDialog editor=dialog();tap(described(popup(),"Помощь ИИ: сеттинг"));print("45-library-wand",true);close();editor.dismiss();idle();
        // Return through the nav if the underlying editor dialog was dismissed by the shadow.
        if(find(screen(),v->"Библиотека сеттингов".contentEquals(v.getContentDescription()==null?"":v.getContentDescription()))==null){activity.onBackPressed();idle();tap(described(screen(),"Библиотека сеттингов"));}
        tap(textAt(screen(),"Удалить"));print("46-delete-setting",true);close();
        tap(described(screen(),"Новеллы"));tap(textAt(screen(),"К звёздам и безднам"));measure(screen(),WIDTH,HEIGHT,true);
        View toneInput=described(screen(),"Новая метка тона"),plus=described(screen(),"Добавить метку тона");assertEquals(toneInput.getHeight(),plus.getHeight());
        View save=described(screen(),"Сохранить сеттинг в библиотеке"),library=textAt(screen(),"Из библиотеки");assertEquals(save.getHeight(),library.getHeight());assertEquals(save.getWidth(),library.getWidth(),1);
        View create=textAt(screen(),"Создать нового персонажа"),choose=textAt(screen(),"Выбрать из библиотеки");assertEquals(create.getHeight(),choose.getHeight());assertEquals("secondary",create.getTag(R.id.appearance_role));assertEquals("primary",choose.getTag(R.id.appearance_role));
        tap(library);print("47-setting-chooser",true);measure(popup(),344,HEIGHT-32,false);assertTrue(textAt(popup(),"Северный порт").getHeight()>0);tap(textAt(popup(),"Северный порт"));assertEquals("1890-е",fieldNamed(screen(),"Эпоха").getText().toString());assertEquals("Старый маяк, туманная гавань и город у моря.",fieldNamed(screen(),"Описание мира").getText().toString());assertNotSame(((View)toneInput.getParent()).getParent(),fieldNamed(screen(),"Эпоха").getParent());((EditText)toneInput).setText("флафф, медленное развитие");tap(plus);print("48-setup-with-setting-and-tones",false);
    }
    @Test public void lowBrightnessGlassAtlas()throws Exception{
        seed();prefs().edit().putInt("ui.accentHue",204).putInt("ui.accentBrightness",31).commit();start();
        print("49-low-brightness-shelf",false);tap(textAt(screen(),"К звёздам и безднам"));tap(textAt(screen(),"Выбрать из библиотеки"));tap(described(popup(),"Мира Вейл, Архивист, 29"));((EditText)described(screen(),"Новая метка тона")).setText("флафф, медленное развитие");tap(described(screen(),"Добавить метку тона"));print("50-low-brightness-setup",false);
        activity.onBackPressed();idle();tap(textAt(screen(),"Продолжить"));print("51-low-brightness-reader",false);
        activity.onBackPressed();idle();tap(described(screen(),"Настройки"));print("52-low-brightness-settings",false);
    }

    private static EditText fieldNamed(View root,String label){
        EditText input=(EditText)find(root,v->v instanceof EditText e&&find(root,x->x instanceof TextView t&&t.getLabelFor()==e.getId()&&label.contentEquals(t.getText()))!=null);assertNotNull(label,input);return input;
    }
    @Test public void setupAccentPersistsAndNarrowTagsStayHorizontal()throws Exception{
        seed();start();tap(textAt(screen(),"К звёздам и безднам"));tap(textAt(screen(),"Выбрать из библиотеки"));tap(described(popup(),"Мира Вейл, Архивист, 29"));
        fieldNamed(screen(),"Название новеллы").setText("Цветная история");fieldNamed(screen(),"Первый абзац или сцена").setText(SCENE);
        String longTag="Очень длинная произвольная метка с несколькими словами для проверки";
        EditText input=(EditText)described(screen(),"Новая метка тона");input.setText(longTag);tap(described(screen(),"Добавить метку тона"));
        measure(screen(),280,HEIGHT,true);idle();measure(screen(),280,HEIGHT,true);
        View remove=described(screen(),"Убрать метку: "+longTag);LinearLayout chip=(LinearLayout)remove.getParent();View tag=chip.getChildAt(0);
        assertEquals(LinearLayout.HORIZONTAL,chip.getOrientation());assertTrue(tag.getRight()<=remove.getLeft());assertTrue(remove.getRight()<=chip.getWidth());
        assertTrue(chip.getWidth()<=((View)chip.getParent().getParent()).getWidth());
        measure(screen(),WIDTH,HEIGHT,true);tap(textAt(screen(),"Настроить акцент новеллы"));print("55-setup-accent-inherited",true);
        Switch own=(Switch)find(popup(),v->v instanceof Switch);assertFalse(own.isChecked());own.setChecked(true);idle();
        SeekBar hue=(SeekBar)find(popup(),v->v instanceof SeekBar bar&&bar.getMax()==359),bright=(SeekBar)find(popup(),v->v instanceof SeekBar bar&&bar.getMax()==100);
        hue.setProgress(312);bright.setProgress(74);print("56-setup-accent-custom",true);
        tap(textAt(popup(),"Сохранить"));assertNotNull(textAt(screen(),"Оттенок 312° • Яркость 74%"));print("57-setup-accent-summary",false);
        tap(textAt(screen(),"Создать историю"));awaitWorker();
        Field active=MainActivity.class.getDeclaredField("current");active.setAccessible(true);Story story=(Story)active.get(activity);assertNotNull(story);
        assertEquals(312.0,story.accentHue,0);assertEquals(74.0,story.accentBrightness,0);assertEquals(List.of(longTag),story.tones);assertEquals(Appearance.DEFAULT_HUE,prefs().getInt("ui.accentHue",Appearance.DEFAULT_HUE));print("58-created-custom-accent-reader",false);
        assertEquals(312.0,Story.read(story.json()).accentHue,0);
    }

    @Test public void bottomGlowHasMirroredGeometryWithoutCenterStacking()throws Exception{
        start();ReplayUi palette=new ReplayUi(activity,new Appearance(90,204,31));
        for(int[] size:new int[][]{{360,776},{280,720},{344,540}}){
            int w=size[0],h=size[1];Bitmap bitmap=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);
            android.graphics.drawable.Drawable glow=palette.bottomGlow();glow.setBounds(0,0,w,h);glow.draw(new Canvas(bitmap));
            int[] pixels=new int[w*h];bitmap.getPixels(pixels,0,w,0,0,w,h);bitmap.recycle();
            long error=0,samples=0,left=0,right=0;int maximum=0;
            for(int y=0;y<h;y++)for(int x=0;x<w/2;x++){
                int a=Color.alpha(pixels[y*w+x]),b=Color.alpha(pixels[y*w+(w-1-x)]);
                error+=Math.abs(a-b);samples++;left+=a;right+=b;maximum=Math.max(maximum,Math.max(a,b));
            }
            assertTrue("Both mirrored lobes have real visible alpha",maximum>80&&left>0&&right>0);
            assertTrue("Mirrored alpha mean error="+(double)error/samples,error<=samples*2);
            assertEquals("Upper canvas remains unaffected",0,Color.alpha(pixels[0]));
            for(int y=h-30;y<h;y++)assertTrue("Center seam has no double-bright overlap",Math.abs(Color.alpha(pixels[y*w+w/2])-Color.alpha(pixels[y*w+w/2-1]))<=8);
        }
    }

    @Test public void renameFolderPreservesIdAndStoryAndSurvivesRestart()throws Exception{
        seed();start();tap(described(screen(),"Новая папка"));((EditText)find(popup(),v->v instanceof EditText)).setText("Старая папка");tap(textAt(popup(),"Создать"));
        JSONArray originalFolders=new JSONArray(prefs().getString("folders","[]"));String id=originalFolders.getJSONObject(0).getString("id");
        tap(textAt(screen(),"Продолжить"));Field active=MainActivity.class.getDeclaredField("current");active.setAccessible(true);Story story=(Story)active.get(activity);String originalId=story.id;
        tap(described(screen(),"Настройки новеллы"));tap(textAt(popup(),"Переместить в папку"));tap(textAt(popup(),"Старая папка"));activity.onBackPressed();idle();
        View tile=described(screen(),"Папка: Старая папка");assertEquals("1",((TextView)described(tile,"Новелл: 1")).getText().toString());print("59-folder-count",false);
        tap(tile);tap(described(screen(),"Переименовать папку"));print("60-rename-folder",true);
        EditText name=(EditText)find(popup(),v->v instanceof EditText);name.setText("   ");tap(textAt(popup(),"Сохранить"));assertNotNull(name.getError());
        name.setText("Новая коллекция");tap(textAt(popup(),"Сохранить"));assertNotNull(textAt(screen(),"Новая коллекция"));print("61-renamed-folder-content",false);
        JSONArray renamed=new JSONArray(prefs().getString("folders","[]"));assertEquals(id,renamed.getJSONObject(0).getString("id"));assertEquals("Новая коллекция",renamed.getJSONObject(0).getString("name"));
        assertEquals(id,story.folderId);tap(described(screen(),"Назад к папкам"));View renamedTile=described(screen(),"Папка: Новая коллекция");assertEquals("1",((TextView)described(renamedTile,"Новелл: 1")).getText().toString());assertNull(find(renamedTile,v->v instanceof TextView t&&story.title.contentEquals(t.getText())));
        assertTrue(renamedTile.performLongClick());idle();assertEquals("Новая коллекция",((EditText)find(popup(),v->v instanceof EditText)).getText().toString());close();
        activity.finish();start();tap(described(screen(),"Папка: Новая коллекция"));tap(textAt(screen(),"Продолжить"));Story reopened=(Story)active.get(activity);assertEquals(originalId,reopened.id);assertEquals(id,reopened.folderId);
        print("62-frosted-reader",false);
    }
    @Test public void matteSurfacesAndLargeFolderCountsFitNarrowCards()throws Exception{
        start();ReplayUi palette=new ReplayUi(activity,new Appearance(90,204,31));
        View chrome=new View(activity);palette.chrome(chrome,true);android.graphics.drawable.Drawable background=chrome.getBackground();
        assertEquals(PixelFormat.TRANSLUCENT,background.getOpacity());
        Bitmap plate=Bitmap.createBitmap(280,70,Bitmap.Config.ARGB_8888);background.setBounds(0,0,280,70);background.draw(new Canvas(plate));
        int a=Color.alpha(plate.getPixel(140,35));assertTrue("Glass remains visibly translucent",a>80&&a<250);plate.recycle();
        for(int count:new int[]{1,17,999,9999}){
            FrameLayout box=new FrameLayout(activity);palette.folderCount(box,count);measure(box,92,76,true);idle();measure(box,92,76,true);
            TextView number=(TextView)described(box,"Новелл: "+count);assertEquals(Integer.toString(count),number.getText().toString());assertEquals(255,Color.alpha(number.getCurrentTextColor()));
            assertTrue("Folder number fits narrow tile: "+count,number.getPaint().measureText(number.getText().toString())<=number.getWidth()+1);
            assertTrue(number.getLayout()==null||number.getLayout().getEllipsisCount(0)==0);
            assertEquals(2,box.getChildCount());
        }
        View header=find(screen(),v->"glassHeader".equals(v.getTag(R.id.appearance_role)));
        View footer=find(screen(),v->"glassNav".equals(v.getTag(R.id.appearance_role)));
        assertNotNull(header);assertNotNull(footer);assertEquals(PixelFormat.TRANSLUCENT,header.getBackground().getOpacity());assertEquals(PixelFormat.TRANSLUCENT,footer.getBackground().getOpacity());
        print("63-frosted-home",false);
    }

    @Test public void headingScaleIsLivePersistentAndOpticallyCentered()throws Exception{
        start();tap(described(screen(),"Настройки"));
        SeekBar size=(SeekBar)find(screen(),v->v instanceof SeekBar b&&b.getMin()==Appearance.MIN_SIZE&&b.getMax()==Appearance.MAX_SIZE);
        assertNotNull(size);float density=activity.getResources().getDisplayMetrics().scaledDensity;
        TextView header=textAt(screen(),"Настройки"),section=textAt(screen(),"ОФОРМЛЕНИЕ");
        int prior=prefs().getInt("ui.textSize",Appearance.DEFAULT_SIZE);
        size.setProgress(60);idle();assertEquals(48*.60f*density,header.getTextSize(),.01f);assertEquals(26*.60f*density,section.getTextSize(),.01f);
        assertEquals(prior,prefs().getInt("ui.textSize",Appearance.DEFAULT_SIZE));print("64-live-small-headings",false);
        size.setProgress(100);idle();assertEquals(48*density,header.getTextSize(),.01f);assertEquals(26*density,section.getTextSize(),.01f);print("65-live-large-headings",false);
        tap(textAt(screen(),"Применить оформление"));assertEquals(100,prefs().getInt("ui.textSize",0));tap(described(screen(),"Новеллы"));measure(screen(),WIDTH,HEIGHT,true);
        TextView library=textAt(screen(),"Личная библиотека"),mark=textAt(screen(),"Replay");
        assertEquals(48*density,library.getTextSize(),.01f);assertEquals(48*density,mark.getTextSize(),.01f);
        for(TextView t:new TextView[]{library,mark}){assertFalse(t.getIncludeFontPadding());assertTrue(Math.abs(t.getTranslationY())<=4*activity.getResources().getDisplayMetrics().density);Rect ink=new Rect();String glyphs=t.getText().toString();t.getPaint().getTextBounds(glyphs,0,glyphs.length(),ink);Paint.FontMetricsInt fm=t.getPaint().getFontMetricsInt();float center=(fm.ascent+fm.descent)*.5f,actual=(ink.top+ink.bottom)*.5f+t.getTranslationY();assertTrue("Optical center within font metrics",Math.abs(actual-center)<=6*density);}
        View headerBar=(View)library.getParent();assertEquals(headerBar.getPaddingTop(),headerBar.getPaddingBottom());print("66-centered-large-home",false);
    }
    private static int centerAlpha(View v,int w,int h){
        android.graphics.drawable.Drawable background=v.getBackground();Rect old=new Rect(background.getBounds());Bitmap frame=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);background.setBounds(0,0,w,h);background.draw(new Canvas(frame));int alpha=Color.alpha(frame.getPixel(w/2,h/2));background.setBounds(old);frame.recycle();return alpha;
    }
    @Test public void darkerUpperPaletteComposerTransparencyAndFolderArrow()throws Exception{
        seed();prefs().edit().putInt("ui.accentHue",120).putInt("ui.accentBrightness",91).commit();start();
        Appearance green=new Appearance(90,120,91);assertTrue(Color.blue(green.upperShade())>Color.green(green.upperShade()));assertTrue(Color.blue(green.upperShade())>Color.red(green.upperShade()));
        ReplayUi palette=new ReplayUi(activity,green);Bitmap frame=Bitmap.createBitmap(360,776,Bitmap.Config.ARGB_8888);android.graphics.drawable.Drawable backdrop=palette.sceneBackground();backdrop.setBounds(0,0,360,776);backdrop.draw(new Canvas(frame));
        int upper=frame.getPixel(180,270),lower=frame.getPixel(180,640);frame.recycle();
        assertTrue("Upper half is darker than lower ambient",Color.red(upper)+Color.green(upper)+Color.blue(upper)<Color.red(lower)+Color.green(lower)+Color.blue(lower));assertTrue("Green accent has a dark blue upper shade",Color.blue(upper)>=Color.green(upper));
        print("67-green-dark-upper-home",false);
        tap(described(screen(),"Новая папка"));((EditText)find(popup(),v->v instanceof EditText)).setText("Проверка стрелки");tap(textAt(popup(),"Создать"));tap(described(screen(),"Папка: Проверка стрелки"));
        View arrow=described(screen(),"Назад к папкам");assertTrue(arrow instanceof ImageButton);assertNull(find(screen(),v->v instanceof TextView t&&"Все папки".contentEquals(t.getText())));print("68-folder-pixel-back",false);tap(arrow);assertNotNull(described(screen(),"Папка: Проверка стрелки"));
        tap(textAt(screen(),"Продолжить"));EditText composer=(EditText)find(screen(),v->v instanceof EditText);
        View footer=(View)composer.getParent();assertEquals("composerEdit",composer.getTag(R.id.appearance_role));assertEquals("composerChrome",footer.getTag(R.id.appearance_role));
        int fieldAlpha=centerAlpha(composer,200,48),footerAlpha=centerAlpha(footer,328,62);
        assertTrue("Both glass layers are actually translucent",fieldAlpha>0&&fieldAlpha<190&&footerAlpha>0&&footerAlpha<190);
        assertTrue("Stacked layers leave meaningful transparency",255-(255-fieldAlpha)*(255-footerAlpha)/255<215);
        assertEquals(255,Color.alpha(composer.getCurrentTextColor()));assertEquals(255,Color.alpha(composer.getHintTextColors().getDefaultColor()));print("69-green-translucent-reader",false);
    }

    @Test public void compactHeroAndCenteredFolderSymbol()throws Exception{
        start();measure(screen(),WIDTH,HEIGHT,true);
        TextView heading=textAt(screen(),"Новая новелла");LinearLayout hero=(LinearLayout)heading.getParent();
        int expected=hero.getPaddingTop()+hero.getPaddingBottom();
        for(int i=0;i<hero.getChildCount();i++){View child=hero.getChildAt(i);LinearLayout.LayoutParams lp=(LinearLayout.LayoutParams)child.getLayoutParams();expected+=child.getMeasuredHeight()+lp.topMargin+lp.bottomMargin;}
        assertEquals("Hero fits content without a forced height",expected,hero.getHeight());assertEquals(0,hero.getMinimumHeight());
        View tile=described(screen(),"Новая папка");View symbol=find(tile,v->"folderSymbol".equals(v.getTag(R.id.appearance_role)));assertNotNull(symbol);TextView title=textAt(tile,"Новая папка");
        assertEquals(Gravity.START,title.getGravity()&Gravity.RELATIVE_HORIZONTAL_GRAVITY_MASK);
        int[] optical=folderInk(symbol);assertTrue("Visual mass centered horizontally",Math.abs(optical[0]-symbol.getWidth()/2)<=2);assertTrue("Visual mass centered on whole tile",Math.abs(optical[1]-symbol.getHeight()/2)<=3);assertTrue("Folder glyph clears title",optical[2]>=title.getBottom()-1);
        print("70-compact-hero-centered-folder",false);
        measure(screen(),280,HEIGHT,true);idle();measure(screen(),280,HEIGHT,true);optical=folderInk(symbol);
        assertTrue("Narrow glyph remains below title",optical[2]>=title.getBottom()-1);assertTrue(Math.abs(optical[0]-symbol.getWidth()/2)<=2);assertTrue(optical[3]<symbol.getHeight());
    }
    private static int[] folderInk(View symbol){
        Bitmap frame=Bitmap.createBitmap(symbol.getWidth(),symbol.getHeight(),Bitmap.Config.ARGB_8888);symbol.draw(new Canvas(frame));
        long sum=0,sx=0,sy=0;int top=frame.getHeight(),bottom=-1;for(int y=0;y<frame.getHeight();y++)for(int x=0;x<frame.getWidth();x++){int a=Color.alpha(frame.getPixel(x,y));if(a>0){sum+=a;sx+=(long)a*x;sy+=(long)a*y;top=Math.min(top,y);bottom=Math.max(bottom,y);}}
        frame.recycle();assertTrue("Folder symbol actually drawn",sum>0);return new int[]{(int)Math.round((double)sx/sum),(int)Math.round((double)sy/sum),top,bottom};
    }
    @Test public void settingCardsWrapShortContentAndCapLongContentWithoutDataLoss()throws Exception{
        start();tap(described(screen(),"Библиотека сеттингов"));
        tap(textAt(screen(),"Новый сеттинг"));fieldNamed(popup(),"Название").setText("Краткий");fieldNamed(popup(),"Эпоха").setText("1890-е");fieldNamed(popup(),"Описание мира").setText("Порт.");tap(textAt(popup(),"Сохранить"));
        String longWorld="Старый маяк, туманная гавань и город у моря. ".repeat(120).strip();
        tap(textAt(screen(),"Новый сеттинг"));fieldNamed(popup(),"Название").setText("Длинный");fieldNamed(popup(),"Эпоха").setText("Будущее");fieldNamed(popup(),"Описание мира").setText(longWorld);tap(textAt(popup(),"Сохранить"));measure(screen(),WIDTH,HEIGHT,true);
        View small=described(screen(),"Сеттинг: Краткий"),large=described(screen(),"Сеттинг: Длинный");int cap=Math.round(large.getWidth()*3f/4);
        assertEquals(large.getWidth(),small.getWidth());assertTrue("Short preview wraps, not fixed 4:3",small.getHeight()<cap);assertTrue(large.getHeight()<=cap);assertTrue(large.getHeight()>small.getHeight());
        TextView description=textAt(large,longWorld);assertTrue("Long preview remains ellipsized",description.getLayout().getEllipsisCount(description.getLayout().getLineCount()-1)>0);
        Button edit=(Button)textAt(large,"Редактировать");assertTrue(edit.getHeight()>=dpForTest(48));assertTrue(((View)edit.getParent()).getBottom()<=large.getHeight()-large.getPaddingBottom());
        print("71-adaptive-setting-cards",false);tap(edit);assertEquals(longWorld.strip(),fieldNamed(popup(),"Описание мира").getText().toString());print("72-long-setting-edit-full",true);close();
        assertSettingActionSpacing(small);
        measure(screen(),280,HEIGHT,true);idle();measure(screen(),280,HEIGHT,true);assertTrue(small.getHeight()<=Math.round(small.getWidth()*3f/4));assertTrue(large.getHeight()<=Math.round(large.getWidth()*3f/4));assertTrue(textAt(large,"Редактировать").getHeight()>0);
        assertSettingActionSpacing(small);
    }
    private void assertSettingActionSpacing(View firstTile){
        View action=textAt(screen(),"Новый сеттинг");
        assertEquals("primary",action.getTag(R.id.appearance_role));
        assertSame(action.getParent(),firstTile.getParent());
        assertTrue("Creation button must clear the first tile, including on narrow screens",firstTile.getTop()-action.getBottom()>=dpForTest(ReplayUi.GAP));
        Bitmap plate=Bitmap.createBitmap(action.getWidth(),action.getHeight(),Bitmap.Config.ARGB_8888);
        action.getBackground().setBounds(0,0,plate.getWidth(),plate.getHeight());action.getBackground().draw(new Canvas(plate));
        assertEquals("Primary background remains opaque in its interior",255,Color.alpha(plate.getPixel(plate.getWidth()/2,plate.getHeight()/2)));
        plate.recycle();
    }
    private int dpForTest(int value){return Math.round(value*activity.getResources().getDisplayMetrics().density);}
    @Test public void backgroundCraftGrainIsVisibleNeutralAndStatic(){
        start();ReplayUi palette=new ReplayUi(activity,Appearance.DEFAULT);
        int original=0xff4a7896;int[] first=null;
        for(int pass=0;pass<2;pass++){Bitmap bitmap=Bitmap.createBitmap(96,96,Bitmap.Config.ARGB_8888);bitmap.eraseColor(original);palette.drawBackdropNoise(new Canvas(bitmap),new Rect(0,0,96,96));int[] pixels=new int[96*96];bitmap.getPixels(pixels,0,96,0,0,96,96);bitmap.recycle();
            if(first!=null)assertArrayEquals("Noise pattern must not animate",first,pixels);else first=pixels;
            Set<Integer> values=new HashSet<>();long blue=0;boolean brighter=false,darker=false;
            for(int p:pixels){values.add(p);assertEquals(255,Color.alpha(p));int delta=Color.blue(p)-Color.blue(original);blue+=Color.blue(p);
                brighter|=delta>=4;darker|=delta<=-4;assertTrue("Grain must not overwhelm the palette",Math.abs(delta)<=48);}
            assertTrue("Visible signed grain breaks flat quantization bands",values.size()>8&&brighter&&darker);
            assertTrue("Neutral overlay preserves the original mean color",Math.abs(blue/(double)pixels.length-Color.blue(original))<5);
        }
    }

    @Test public void responseWordTargetsArePerStoryAndEditable()throws Exception{
        seed();start();tap(textAt(screen(),"К звёздам и безднам"));tap(textAt(screen(),"Выбрать из библиотеки"));tap(described(popup(),"Мира Вейл, Архивист, 29"));
        fieldNamed(screen(),"Название новеллы").setText("Интервал слов");fieldNamed(screen(),"Первый абзац или сцена").setText(SCENE);
        EditText min=fieldNamed(screen(),"Минимум слов"),max=fieldNamed(screen(),"Максимум слов");
        assertEquals("",min.getText().toString());assertEquals("",max.getText().toString());
        String originalStories=prefs().getString("stories","");
        min.setText("301");max.setText("300");tap(textAt(screen(),"Создать историю"));assertNotNull(max.getError());assertEquals(originalStories,prefs().getString("stories",""));
        min.setText("3001");max.setText("0");tap(textAt(screen(),"Создать историю"));assertNotNull(min.getError());assertEquals(originalStories,prefs().getString("stories",""));
        min.setText("90");max.setText("180");min.setError(null);max.setError(null);
        print("0113-setup-word-targets",false);tap(textAt(screen(),"Создать историю"));awaitWorker();
        Field active=MainActivity.class.getDeclaredField("current");active.setAccessible(true);Story story=(Story)active.get(activity);assertNotNull(story);
        assertEquals(90,story.minResponseWords);assertEquals(180,story.maxResponseWords);
        JSONArray saved=new JSONArray(prefs().getString("stories","[]"));assertEquals(5,saved.length());
        for(int i=1;i<saved.length();i++){Story untouched=Story.read(saved.getJSONObject(i));assertEquals(0,untouched.minResponseWords);assertEquals(0,untouched.maxResponseWords);}
        tap(described(screen(),"Настройки новеллы"));tap(textAt(popup(),"Длина ответа"));min=fieldNamed(popup(),"Минимум слов");max=fieldNamed(popup(),"Максимум слов");
        assertEquals("90",min.getText().toString());assertEquals("180",max.getText().toString());print("0113-edit-word-targets",true);
        min.setText("181");tap(textAt(popup(),"Сохранить"));assertNotNull(max.getError());assertEquals(90,story.minResponseWords);assertEquals(180,story.maxResponseWords);
        min.setText("");max.setText("0");tap(textAt(popup(),"Сохранить"));assertEquals(0,story.minResponseWords);assertEquals(0,story.maxResponseWords);
        tap(described(screen(),"Настройки новеллы"));tap(textAt(popup(),"Длина ответа"));min=fieldNamed(popup(),"Минимум слов");max=fieldNamed(popup(),"Максимум слов");
        assertEquals("",min.getText().toString());assertEquals("",max.getText().toString());
        min.setText("260");tap(textAt(popup(),"Сохранить"));assertEquals(260,story.minResponseWords);assertEquals(0,story.maxResponseWords);
        Story persisted=Story.read(new JSONArray(prefs().getString("stories","[]")).getJSONObject(0));
        assertEquals(260,persisted.minResponseWords);assertEquals(0,persisted.maxResponseWords);
        tap(described(screen(),"Настройки новеллы"));tap(textAt(popup(),"Длина ответа"));
        fieldNamed(popup(),"Минимум слов").setText("42");tap(textAt(popup(),"Отмена"));assertEquals(260,story.minResponseWords);
    }

    private static boolean gray(int rgb){return Color.red(rgb)==Color.green(rgb)&&Color.green(rgb)==Color.blue(rgb);}
    private Appearance activeAppearance()throws Exception{
        Field f=MainActivity.class.getDeclaredField("ui");f.setAccessible(true);Field a=ReplayUi.class.getDeclaredField("appearance");a.setAccessible(true);
        return (Appearance)a.get(f.get(activity));
    }
    @Test public void monochromePersistsWithoutLosingStoryHueOrImages()throws Exception{
        seed();JSONArray stored=new JSONArray(prefs().getString("stories","[]"));Story colored=Story.read(stored.getJSONObject(0));
        colored.accentHue=312.0;colored.accentBrightness=74.0;String originalAvatar=colored.people.get(0).avatar();stored.put(0,colored.json());
        prefs().edit().putString("stories",stored.toString()).putInt("ui.accentHue",204).putInt("ui.accentBrightness",31).commit();
        start();tap(described(screen(),"Настройки"));Switch mono=(Switch)textAt(screen(),"Монохромный режим");assertFalse(mono.isChecked());
        SeekBar hue=(SeekBar)find(screen(),v->v instanceof SeekBar b&&b.getMax()==359);assertNotNull(hue);assertEquals(204,hue.getProgress());
        mono.setChecked(true);idle();assertFalse(hue.isEnabled());assertFalse(prefs().getBoolean("ui.monochrome",false));
        tap(textAt(screen(),"Применить оформление"));assertTrue(prefs().getBoolean("ui.monochrome",false));assertEquals(204,prefs().getInt("ui.accentHue",0));
        assertTrue(activeAppearance().monochrome());print("0113-monochrome-settings",false);
        tap(described(screen(),"Новеллы"));tap(textAt(screen(),"Продолжить"));Appearance palette=activeAppearance();
        assertTrue(palette.monochrome());assertEquals(312,palette.hue());assertEquals(74,palette.brightness());
        for(int color:new int[]{palette.accent(),palette.accentOnDark(),palette.upperShade(),palette.glassTop(),palette.glassMid(),palette.glassBottom(),palette.glassGlow(),palette.glassSide(-1),palette.glassSide(1),palette.glassCorner(-1),palette.glassCorner(1),palette.glassCard(true,true),palette.glassEdge(true),palette.primaryStop(-10),palette.primaryStop(10),palette.color(ReplayUi.LINE)})assertTrue("Monochrome palette must be neutral",gray(color));
        assertTrue(Appearance.contrast(palette.onAccent(),palette.accent())>=4.5);
        assertTrue(Appearance.contrast(palette.accentOnDark(),Appearance.glassContrastCeiling())>=4.5);
        ReplayUi paint=new ReplayUi(activity,palette);Bitmap backdrop=Bitmap.createBitmap(120,260,Bitmap.Config.ARGB_8888);
        android.graphics.drawable.Drawable background=paint.sceneBackground();background.setBounds(0,0,120,260);background.draw(new Canvas(backdrop));
        for(int y=0;y<260;y+=7)for(int x=0;x<120;x+=7)assertTrue("Background and corner glow are neutral",gray(backdrop.getPixel(x,y)));
        backdrop.recycle();print("0113-monochrome-reader",false);
        tap(described(screen(),"Настройки новеллы"));tap(textAt(popup(),"Акцент новеллы"));
        SeekBar storyHue=(SeekBar)find(popup(),v->v instanceof SeekBar b&&b.getMax()==359);assertNotNull(storyHue);assertFalse(storyHue.isEnabled());assertEquals(312,storyHue.getProgress());close();
        activity.finish();idle();start();tap(described(screen(),"Настройки"));mono=(Switch)textAt(screen(),"Монохромный режим");assertTrue(mono.isChecked());
        hue=(SeekBar)find(screen(),v->v instanceof SeekBar b&&b.getMax()==359);assertEquals(204,hue.getProgress());assertFalse(hue.isEnabled());
        mono.setChecked(false);idle();assertTrue(hue.isEnabled());tap(textAt(screen(),"Применить оформление"));assertFalse(prefs().getBoolean("ui.monochrome",true));
        tap(described(screen(),"Новеллы"));tap(textAt(screen(),"Продолжить"));palette=activeAppearance();
        assertFalse(palette.monochrome());assertEquals(312,palette.hue());assertEquals(74,palette.brightness());assertFalse(gray(palette.accent()));
        Story after=Story.read(new JSONArray(prefs().getString("stories","[]")).getJSONObject(0));assertEquals(originalAvatar,after.people.get(0).avatar());
    }

    @Test public void postActionsAndToneChipsHaveClearSpacingAndBranchIsRotated()throws Exception{
        seed();start();tap(textAt(screen(),"Продолжить"));measure(screen(),WIDTH,HEIGHT,true);
        View actions=find(screen(),v->"revisionControlRow".equals(v.getTag()));assertNotNull(actions);
        LinearLayout messages=(LinearLayout)actions.getParent();int index=messages.indexOfChild(actions);
        View post=messages.getChildAt(index-1),following=messages.getChildAt(index+1);
        assertTrue("A small visible gap between bubble and controls",actions.getTop()-post.getBottom()>=2);
        assertTrue("Controls closer to owning message than the following one",actions.getTop()-post.getBottom()<following.getTop()-actions.getBottom());
        View branch=described(actions,"Создать ветку после поста 1");assertEquals(48,branch.getHeight());assertTrue(branch.getPaddingBottom()>=8);
        String[] old={"............","..##....##..","..##....##..","..#......#..","..#......#..","..#.....##..","..#....##...","..#..###....","..####......","..#.........","..##........","..##........"};
        for(int row=0;row<old.length;row++)assertEquals(new StringBuilder(old[old.length-1-row]).reverse().toString(),ReplayUi.Glyph.BRANCH.cells[row]);
        print("0113-reader-post-spacing",false);
        tap(described(screen(),"Настройки новеллы"));tap(textAt(popup(),"Сеттинг и тон"));
        EditText input=(EditText)described(popup(),"Новая метка тона");View inputRow=(View)input.getParent();LinearLayout tonePanel=(LinearLayout)inputRow.getParent();
        View chips=tonePanel.getChildAt(tonePanel.indexOfChild(inputRow)-1);assertEquals(View.GONE,chips.getVisibility());
        input.setText("ангст, флафф");tap(described(popup(),"Добавить метку тона"));measure(popup(),344,HEIGHT-32,false);
        assertEquals(View.VISIBLE,chips.getVisibility());assertTrue("At least 8dp between chips and entry row",inputRow.getTop()-chips.getBottom()>=8);
        print("0113-tone-chip-spacing",true);tap(described(popup(),"Убрать метку: ангст"));tap(described(popup(),"Убрать метку: флафф"));assertEquals(View.GONE,chips.getVisibility());
    }
}
