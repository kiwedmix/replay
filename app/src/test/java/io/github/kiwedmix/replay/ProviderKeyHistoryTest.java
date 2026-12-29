package io.github.kiwedmix.replay;

import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.Looper;
import android.util.Base64;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.Spinner;
import android.widget.TextView;
import java.io.*;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import java.util.function.Predicate;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import org.robolectric.shadows.ShadowAlertDialog;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=34,qualifiers="w360dp-h800dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class ProviderKeyHistoryTest {
    private static final String A="gsk_fixture_alpha_0001",B="sk-or-fixture-bravo-0002",C="gsk_fixture_charlie_0003",D="gsk_fixture_draft_0004";
    private static final SecretKey LEGACY=new SecretKeySpec(new byte[32],"AES");
    private static final SecretKey HISTORY;
    static {byte[] bytes=new byte[32];Arrays.fill(bytes,(byte)47);HISTORY=new SecretKeySpec(bytes,"AES");}
    private static final Vault.KeyAccess KEYS=new Vault.KeyAccess(){
        public SecretKey history(boolean create){return HISTORY;}
        public SecretKey legacy(){return LEGACY;}
    };
    private Context context(){return RuntimeEnvironment.getApplication();}
    private SharedPreferences prefs(String name){return context().getSharedPreferences(name,Context.MODE_PRIVATE);}
    private File directory()throws IOException{return Files.createTempDirectory(context().getCacheDir().toPath(),"key-history-").toFile();}
    private static String legacyBlob(String p,String secret)throws Exception{
        Cipher c=Cipher.getInstance("AES/GCM/NoPadding");c.init(Cipher.ENCRYPT_MODE,LEGACY);
        c.updateAAD(p.getBytes(StandardCharsets.UTF_8));
        return Base64.encodeToString(c.getIV(),Base64.NO_WRAP)+":"+Base64.encodeToString(c.doFinal(secret.getBytes(StandardCharsets.UTF_8)),Base64.NO_WRAP);
    }
    private static void noRaw(byte[] bytes,String ... secrets){
        String content=new String(bytes,StandardCharsets.ISO_8859_1);
        for(String secret:secrets)assertFalse("Raw fixture credential in output",content.contains(secret));
    }
    @Test public void migrateSwitchReplaceRestartDedupeAndDeleteWithoutResurrection()throws Exception{
        SharedPreferences prefs=prefs("fixture-core");prefs.edit().clear().commit();File dir=directory();
        String old=legacyBlob(Models.GROQ,A);
        prefs.edit().putString("provider",Models.GROQ).putString("api."+Models.GROQ,old).commit();
        Vault vault=new Vault(prefs,dir,KEYS);
        vault.migrateAll();
        assertFalse(prefs.contains("api."+Models.GROQ));assertEquals(A,vault.read(Models.GROQ));
        Vault.Snapshot migrated=vault.snapshot(Models.GROQ);assertEquals(1,migrated.keys().size());
        String idA=migrated.selectedId();
        vault.save(Models.ROUTER,B);assertEquals(A,vault.read(Models.GROQ));
        vault.save(Models.GROQ,C);Vault.Snapshot replaced=vault.snapshot(Models.GROQ);
        assertEquals(2,replaced.keys().size());String idC=replaced.selectedId();assertNotEquals(idA,idC);
        assertEquals(B,vault.read(Models.ROUTER));assertEquals(C,vault.read(Models.GROQ));
        assertThrows(IOException.class,()->vault.save(Models.GROQ,"bad\nkey"));assertThrows(IOException.class,()->vault.save(Models.GROQ,"bad"+(char)0+"key"));assertEquals(C,vault.read(Models.GROQ));assertEquals(2,vault.snapshot(Models.GROQ).keys().size());
        assertEquals("••••0001",replaced.keys().get(0).masked());assertFalse(replaced.toString().contains(A));
        vault.select(Models.GROQ,idA);assertEquals(A,vault.read(Models.GROQ));
        Vault reopened=new Vault(prefs,dir,KEYS);assertEquals(A,reopened.read(Models.GROQ));assertEquals(B,reopened.read(Models.ROUTER));
        reopened.save(Models.GROQ,A);assertEquals(2,reopened.snapshot(Models.GROQ).keys().size());assertEquals(idA,reopened.snapshot(Models.GROQ).selectedId());
        reopened.remove(Models.GROQ,idA);assertEquals("",reopened.read(Models.GROQ));
        assertEquals(1,reopened.snapshot(Models.GROQ).keys().size());assertEquals(B,reopened.read(Models.ROUTER));
        // Simulate a stale legacy field surviving preference cleanup. It must not restore a deleted key.
        prefs.edit().putString("api."+Models.GROQ,old).commit();
        Vault restored=new Vault(prefs,dir,KEYS);assertEquals("",restored.read(Models.GROQ));
        assertEquals(1,restored.snapshot(Models.GROQ).keys().size());assertFalse(prefs.contains("api."+Models.GROQ));
        restored.select(Models.GROQ,idC);assertEquals(C,restored.read(Models.GROQ));
        byte[] ciphertext=Files.readAllBytes(new File(dir,"replay_provider_key_history_v1").toPath());noRaw(ciphertext,A,B,C);
        String backup=Backlog.backup(List.of(),List.of(),List.of(),List.of(),List.of()).toString();
        noRaw(backup.getBytes(StandardCharsets.UTF_8),A,B,C,old);assertFalse(backup.contains("api."));
        assertThrows(IllegalArgumentException.class,()->restored.save(Models.CHATGPT,A));
    }
    @Test public void plaintextRecoveryAndCorruptLegacyDoNotEraseBeforeVerifiedMigration()throws Exception{
        SharedPreferences prefs=prefs("fixture-plain");prefs.edit().clear().commit();File dir=directory();
        String opaque="opaque-keystore-ciphertext-fixture",fresh="AIza_fixture_0000000000000000";
        prefs.edit().putString("api."+Models.GROQ,A).putString("api."+Models.GEMINI,opaque).commit();
        Vault vault=new Vault(prefs,dir,KEYS);
        assertEquals(A,vault.read(Models.GROQ));assertFalse(prefs.contains("api."+Models.GROQ));
        assertTrue(vault.snapshot(Models.GEMINI).legacyUnavailable());assertEquals(opaque,prefs.getString("api."+Models.GEMINI,""));
        vault.save(Models.GEMINI,fresh);assertEquals(fresh,vault.read(Models.GEMINI));
        assertEquals(opaque,prefs.getString("api."+Models.GEMINI,""));assertTrue(vault.snapshot(Models.GEMINI).legacyUnavailable());
        SharedPreferences failPrefs=prefs("fixture-migration-failure");failPrefs.edit().clear().putString("api."+Models.GROQ,A).commit();
        File failDir=directory();
        Vault broken=new Vault(failPrefs,failDir,new Vault.KeyAccess(){
            public SecretKey history(boolean create){return create?HISTORY:LEGACY;}
            public SecretKey legacy(){return LEGACY;}
        });
        assertThrows(Exception.class,()->broken.snapshot(Models.GROQ));
        assertEquals(A,failPrefs.getString("api."+Models.GROQ,""));
        Vault verified=new Vault(failPrefs,failDir,KEYS);
        assertEquals(A,verified.read(Models.GROQ));assertFalse(failPrefs.contains("api."+Models.GROQ));
    }
    @Test public void twoVaultInstancesCannotLoseConcurrentKeys()throws Exception{
        SharedPreferences prefs=prefs("fixture-concurrent");prefs.edit().clear().commit();File dir=directory();
        Vault first=new Vault(prefs,dir,KEYS),second=new Vault(prefs,dir,KEYS);
        java.util.concurrent.ExecutorService pool=java.util.concurrent.Executors.newFixedThreadPool(2);
        java.util.concurrent.CountDownLatch start=new java.util.concurrent.CountDownLatch(1);
        try{
            var a=pool.submit(()->{start.await();first.save(Models.GROQ,A);return true;});
            var c=pool.submit(()->{start.await();second.save(Models.GROQ,C);return true;});
            start.countDown();assertTrue(a.get(5,java.util.concurrent.TimeUnit.SECONDS));assertTrue(c.get(5,java.util.concurrent.TimeUnit.SECONDS));
            assertEquals(2,first.snapshot(Models.GROQ).keys().size());
        }finally{pool.shutdownNow();}
    }
    @Test public void unreadableHistoryIsNotOverwritten()throws Exception{
        SharedPreferences prefs=prefs("fixture-corrupt");prefs.edit().clear().commit();File dir=directory();
        Vault vault=new Vault(prefs,dir,KEYS);vault.save(Models.GROQ,A);
        File file=new File(dir,"replay_provider_key_history_v1");byte[] bytes=Files.readAllBytes(file.toPath());
        bytes[bytes.length-1]^=1;Files.write(file.toPath(),bytes);
        assertThrows(Exception.class,()->vault.save(Models.GROQ,C));
        assertArrayEquals(bytes,Files.readAllBytes(file.toPath()));
    }
    private MainActivity activity;
    private static void idle(){Shadows.shadowOf(Looper.getMainLooper()).idle();}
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
    private static void tap(View view){assertTrue(view.performClick());idle();}
    private void settings(){tap(described(screen(),"Настройки"));}
    private Spinner provider(){return (Spinner)described(screen(),"Провайдер модели");}
    private Spinner keys(){return (Spinner)described(screen(),"Сохранённые API-ключи");}
    private EditText newKey(){return field(screen(),"Новый API-ключ");}
    private void choose(int p){provider().setSelection(p);idle();}
    private void save(){tap(textAt(screen(),"Сохранить"));}
    private void screenshot()throws Exception{
        String output=System.getProperty("replay.test.atlas");if(output==null)return;
        View root=screen();root.measure(View.MeasureSpec.makeMeasureSpec(360,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(776,View.MeasureSpec.EXACTLY));root.layout(0,0,360,776);idle();
        Bitmap image=Bitmap.createBitmap(360,776,Bitmap.Config.ARGB_8888);root.draw(new Canvas(image));
        File file=new File(output,"110-saved-api-keys.png");file.getParentFile().mkdirs();try(FileOutputStream out=new FileOutputStream(file)){image.compress(Bitmap.CompressFormat.PNG,100,out);}image.recycle();
    }
    @Test public void uiSelectionRequiresSaveAndDeletionRequiresConfirmation()throws Exception{
        SharedPreferences prefs=prefs("replay");prefs.edit().clear().commit();File dir=directory();
        activity=Robolectric.buildActivity(MainActivity.class).setup().get();idle();
        Vault vault=new Vault(prefs,dir,KEYS);
        Field f=MainActivity.class.getDeclaredField("vault");f.setAccessible(true);f.set(activity,vault);
        settings();choose(1);newKey().setText(A);save();assertEquals(A,vault.read(Models.GROQ));
        settings();choose(2);newKey().setText(B);save();assertEquals(B,vault.read(Models.ROUTER));
        settings();choose(1);assertEquals("",newKey().getText().toString());assertEquals(1,keys().getSelectedItemPosition());
        newKey().setText(C);save();assertEquals(C,vault.read(Models.GROQ));assertEquals(2,vault.snapshot(Models.GROQ).keys().size());
        settings();assertEquals(2,keys().getSelectedItemPosition());assertEquals("",newKey().getText().toString());screenshot();
        keys().setSelection(1);idle();assertEquals(C,vault.read(Models.GROQ));save();assertEquals(A,vault.read(Models.GROQ));
        settings();newKey().setText(D);choose(2);choose(1);
        assertEquals("",newKey().getText().toString());assertEquals(2,vault.snapshot(Models.GROQ).keys().size());
        tap(textAt(screen(),"Удалить выбранный ключ"));
        AlertDialog confirm=(AlertDialog)ShadowAlertDialog.getLatestAlertDialog();assertTrue(confirm.isShowing());
        assertEquals(A,vault.read(Models.GROQ));
        tap(textAt(confirm.getWindow().getDecorView(),"Удалить"));
        assertEquals("",vault.read(Models.GROQ));assertEquals(1,vault.snapshot(Models.GROQ).keys().size());
        assertEquals(0,keys().getSelectedItemPosition());
        Vault restarted=new Vault(prefs,dir,KEYS);assertEquals("",restarted.read(Models.GROQ));assertEquals(B,restarted.read(Models.ROUTER));
        assertFalse(prefs.contains("api."+Models.GROQ));assertFalse(prefs.contains("api."+Models.ROUTER));
    }
}
