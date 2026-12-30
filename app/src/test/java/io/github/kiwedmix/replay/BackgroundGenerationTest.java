package io.github.kiwedmix.replay;

import android.app.Notification;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.os.Looper;
import android.os.PowerManager;
import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import org.json.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.android.controller.ServiceController;
import org.robolectric.annotation.*;
import org.robolectric.shadows.ShadowPowerManager;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=34,qualifiers="w360dp-h800dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class BackgroundGenerationTest {
    private static final List<String> OPTIONS=List.of("A","B","C","D");
    private static final SecretKey FIXTURE_KEY=new SecretKeySpec(new byte[32],"AES");
    private static final Vault.KeyAccess KEYS=new Vault.KeyAccess(){
        public SecretKey history(boolean create){return FIXTURE_KEY;}
        public SecretKey legacy(){return FIXTURE_KEY;}
    };
    private static void idle(){Shadows.shadowOf(Looper.getMainLooper()).idle();}
    private static Field field(String name)throws Exception{
        Field field=MainActivity.class.getDeclaredField(name);field.setAccessible(true);return field;
    }
    private static Object invoke(MainActivity a,String name,Class<?>[] types,Object... args)throws Exception{
        Method m=MainActivity.class.getDeclaredMethod(name,types);m.setAccessible(true);return m.invoke(a,args);
    }

    @Test public void inFlightMoveContinuesWhileActivityStoppedAndPersistsOnce()throws Exception{
        testMoveWhileStopped(false);
    }
    @Test public void incompleteBackgroundReplyKeepsDraftAndReleasesResources()throws Exception{
        testMoveWhileStopped(true);
    }

    private void testMoveWhileStopped(boolean failure)throws Exception{
        Context context=RuntimeEnvironment.getApplication();
        SharedPreferences prefs=context.getSharedPreferences("replay",Context.MODE_PRIVATE);
        Story.Person person=new Story.Person("Mira","29","Archivist","No one knows her past.");
        Story story=new Story("fixture-story","Archive","1927","A locked room","First",List.of(person),0);
        story.turns.add(new Story.Turn("","First",OPTIONS));story.draft="Wait";story.contextBudgetEnabled=false;
        prefs.edit().clear().putString("stories",new JSONArray().put(story.json()).toString()).putString("provider",Models.GEMINI).commit();
        CountDownLatch entered=new CountDownLatch(1),finish=new CountDownLatch(1);
        AtomicInteger requests=new AtomicInteger();
        Models model=new Models((url,key,request)->{
            requests.incrementAndGet();entered.countDown();
            if(!finish.await(10,TimeUnit.SECONDS))throw new AssertionError("fixture not released");
            if(failure)throw new ChatGPTSession.Failure("stream_incomplete",200,"fixture-request");
            return Story.object("choices",new JSONArray().put(Story.object("message",Story.object("content",
                Story.object("action_prose","Mira waits.","reaction_prose","The lamp flickers.","options",new JSONArray(OPTIONS)).toString()))));
        });
        ActivityController<MainActivity> controller=Robolectric.buildActivity(MainActivity.class).setup();
        MainActivity activity=controller.get();
        ServiceController<GenerationService> serviceController=null;
        long token=0;
        try{
            idle();
            File dir=Files.createTempDirectory(context.getCacheDir().toPath(),"generation-fixture-").toFile();
            Vault vault=new Vault(prefs,dir,KEYS);
            vault.save(Models.GEMINI,"fixture-no-real-key");
            field("vault").set(activity,vault);
            field("models").set(activity,model);
            Story live=((List<Story>)field("stories").get(activity)).get(0);
            invoke(activity,"chat",new Class<?>[]{Story.class},live);
            invoke(activity,"send",new Class<?>[]{Story.class,String.class},live,"Wait");
            assertTrue(entered.await(5,TimeUnit.SECONDS));
            token=field("generationLease").getLong(activity);
            assertTrue(GenerationService.active(token));
            Intent start=Shadows.shadowOf(RuntimeEnvironment.getApplication()).getNextStartedService();
            assertNotNull(start);
            assertEquals(GenerationService.class.getName(),start.getComponent().getClassName());
            assertEquals(1,start.getExtras().size()); // Only opaque process-local lease, not key/prose.
            serviceController=Robolectric.buildService(GenerationService.class).create();
            GenerationService service=serviceController.get();
            assertEquals(android.app.Service.START_NOT_STICKY,service.onStartCommand(start,0,1));
            Notification notification=Shadows.shadowOf(service).getLastForegroundNotification();
            assertNotNull(notification);
            assertEquals(Notification.VISIBILITY_SECRET,notification.visibility);
            assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,service.getForegroundServiceType());
            PowerManager.WakeLock lock=ShadowPowerManager.getLatestWakeLock();
            assertNotNull(lock);assertTrue(lock.isHeld());

            controller.pause().stop();idle();
            assertTrue("Backgrounding must not release an in-flight lease",GenerationService.active(token));
            assertTrue(lock.isHeld());
            finish.countDown();
            ((ExecutorService)field("worker").get(activity)).submit(()->{}).get(5,TimeUnit.SECONDS);
            idle();
            Story saved=Story.read(new JSONArray(prefs.getString("stories","[]")).getJSONObject(0));
            assertEquals(1,requests.get());
            assertEquals(failure?1:2,saved.turns.size());
            assertEquals(failure?"Wait":"",saved.draft);
            if(!failure)assertEquals("Mira waits.\n\nThe lamp flickers.",saved.turns.get(1).scene());
            assertFalse(GenerationService.active(token));
            assertFalse(lock.isHeld());
            assertTrue(Shadows.shadowOf(service).isForegroundStopped());
            controller.restart().start().resume().visible();idle();
            assertEquals(saved.turns.size(),live.turns.size());
        } finally {
            finish.countDown();GenerationService.end(token);
            if(serviceController!=null)serviceController.destroy();
            controller.destroy();
        }
    }

    @Test public void staleServiceStartNeverLeavesForegroundOrWakeLock() {
        Context context=RuntimeEnvironment.getApplication();
        long token=GenerationService.begin(context);
        assertTrue(GenerationService.active(token));
        Intent start=Shadows.shadowOf(RuntimeEnvironment.getApplication()).getNextStartedService();
        assertNotNull(start);
        GenerationService.end(token); // Reply beat delivery of startForegroundService.
        ServiceController<GenerationService> controller=Robolectric.buildService(GenerationService.class).create();
        try {
            GenerationService service=controller.get();
            assertEquals(android.app.Service.START_NOT_STICKY,service.onStartCommand(start,0,1));
            assertFalse(GenerationService.active(token));
            assertTrue(Shadows.shadowOf(service).isForegroundStopped());
        }finally{controller.destroy();}
    }
}
