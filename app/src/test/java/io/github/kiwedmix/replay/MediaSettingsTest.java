package io.github.kiwedmix.replay;

import android.app.Activity;
import android.content.*;
import android.graphics.*;
import android.net.Uri;
import android.os.Looper;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.concurrent.*;
import java.util.function.Predicate;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=34,qualifiers="w360dp-h800dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class MediaSettingsTest {
    @Test public void pictureIsSharplyCroppedAndLegacyDataStillLoads() throws Exception {
        Bitmap source=Bitmap.createBitmap(900,600,Bitmap.Config.ARGB_8888);
        Canvas canvas=new Canvas(source);
        Paint paint=new Paint();
        canvas.drawColor(Color.RED);
        paint.setColor(Color.GREEN); canvas.drawRect(140,0,750,600,paint);
        paint.setColor(Color.BLUE); canvas.drawRect(180,120,680,480,paint);
        String photo=Avatar.encode(source);
        Bitmap square=Avatar.view(photo);
        assertNotNull(square);
        assertEquals(512,square.getWidth()); assertEquals(512,square.getHeight());
        assertTrue(Color.blue(square.getPixel(256,256))>235);
        assertTrue(Color.green(square.getPixel(4,4))>235);
        assertTrue(photo.length()<=Story.Person.MAX_AVATAR);
        var p=new Story.Person("Лада","19","Автор","","",photo);
        assertEquals(p,Story.Person.read(p.json()));
        Bitmap old=Bitmap.createBitmap(144,144,Bitmap.Config.ARGB_8888);
        ByteArrayOutputStream data=new ByteArrayOutputStream();
        old.compress(Bitmap.CompressFormat.JPEG,72,data);
        Bitmap decoded=Avatar.view(android.util.Base64.encodeToString(data.toByteArray(),android.util.Base64.NO_WRAP));
        assertEquals(144,decoded.getWidth());
        assertNull(Avatar.view("ZZ=="));
    }
    private static View find(View v,Predicate<View> pred) {
        if(pred.test(v))return v;
        if(v instanceof ViewGroup g)for(int i=0;i<g.getChildCount();i++){
            View found=find(g.getChildAt(i),pred);if(found!=null)return found;
        }
        return null;
    }
    private static View text(View root,String label) {
        View target=find(root,v->v instanceof TextView t && label.contentEquals(t.getText()));
        assertNotNull(label,target);return target;
    }
    private static void idle() { Shadows.shadowOf(Looper.getMainLooper()).idle(); }
    @Test public void changingReaderTypefaceStaysLocalAndPersists() throws Exception {
        MainActivity activity=Robolectric.buildActivity(MainActivity.class).setup().get();
        View root=activity.findViewById(android.R.id.content);
        View settings=find(root,v->"Настройки".equals(v.getContentDescription()));
        assertNotNull(settings);settings.performClick();idle();
        root=activity.findViewById(android.R.id.content);
        Spinner selector=root.findViewById(((TextView)text(root,"Шрифт новеллы")).getLabelFor());
        TextView sample=(TextView)text(root,"На лестнице тихо отсчитывали шаги.");
        TextView heading=(TextView)text(root,"ОФОРМЛЕНИЕ");
        assertEquals(ReplayUi.Heading.SECTION.sp,(Float)heading.getTag(R.id.base_text_size),0f);
        Typeface pixel=heading.getTypeface();
        Typeface book=sample.getTypeface();
        selector.setSelection(1); idle(); text(root,"Применить оформление").performClick(); idle();
        SharedPreferences prefs=activity.getSharedPreferences("replay",Activity.MODE_PRIVATE);
        assertEquals(ReaderFont.SYSTEM,ReaderFont.choice(prefs));
        assertEquals(Typeface.DEFAULT,sample.getTypeface()); assertNotEquals(book,sample.getTypeface());
        assertEquals(pixel,heading.getTypeface());
        File ttf=new File(activity.getCacheDir(),"fixture.ttf");
        try(InputStream in=activity.getResources().openRawResource(R.font.replay_signal);
            OutputStream out=new FileOutputStream(ttf)) { in.transferTo(out); }
        assertFalse(MainActivity.safeDocumentUri(Uri.fromFile(ttf)));
        Uri chosen=Uri.parse("content://fixture/font");
        Shadows.shadowOf(activity.getContentResolver()).registerInputStream(chosen,new FileInputStream(ttf));
        activity.onActivityResult(6,Activity.RESULT_OK,new Intent().setData(chosen));
        var field=MainActivity.class.getDeclaredField("worker"); field.setAccessible(true);
        ((ExecutorService)field.get(activity)).submit(()->{}).get(5,TimeUnit.SECONDS); idle();
        assertEquals(ReaderFont.CUSTOM,ReaderFont.choice(prefs));
        File copied=ReaderFont.selectedFile(activity.getFilesDir(),prefs);
        assertNotNull(copied); assertTrue(copied.isFile()); assertNotEquals(ttf,copied);
        assertNotNull(ReaderFont.custom(copied));
        activity.finish();
        MainActivity restored=Robolectric.buildActivity(MainActivity.class).setup().get();idle();
        assertEquals(ReaderFont.CUSTOM,ReaderFont.choice(restored.getSharedPreferences("replay",Activity.MODE_PRIVATE)));
    }
}
