package io.github.kiwedmix.replay;

import android.content.ContentResolver;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.graphics.Typeface;
import android.graphics.fonts.Font;
import android.graphics.fonts.FontFamily;
import android.net.Uri;
import android.provider.OpenableColumns;
import java.io.*;
import java.util.UUID;

final class ReaderFont {
    static final String BOOK="book", SYSTEM="system", SERIF="serif", MONO="mono", CUSTOM="file";
    static final String CHOICE="ui.readerTypeface", FILE="ui.readerFontFile", LABEL="ui.readerFontLabel";
    private static final long LIMIT=24L*1024*1024;
    private static final String NAME_PATTERN="replay-font-[a-f0-9-]{36}[.]font";
    record Imported(File file,String name,Typeface face) {}
    static String choice(SharedPreferences prefs) {
        String key=prefs.getString(CHOICE,BOOK);
        return switch(key==null?"":key) {
            case SYSTEM,SERIF,MONO,CUSTOM -> key;
            default -> BOOK;
        };
    }
    static Typeface builtIn(String key) {
        return switch(key) {
            case SERIF -> Typeface.SERIF;
            case MONO -> Typeface.MONOSPACE;
            default -> Typeface.DEFAULT;
        };
    }
    static File selectedFile(File files,SharedPreferences prefs) {
        String name=prefs.getString(FILE,"");
        return name!=null && name.matches(NAME_PATTERN)?new File(new File(files,"reader-fonts"),name):null;
    }
    static Typeface custom(File file) {
        if(file==null || !file.isFile()) return null;
        try {
            Font font=new Font.Builder(file).build();
            return new Typeface.CustomFallbackBuilder(new FontFamily.Builder(font).build())
                    .setSystemFallback("sans-serif").build();
        } catch(IOException | RuntimeException unsupported) { return null; }
    }
    static Imported importFont(ContentResolver resolver,Uri uri,File files) throws IOException {
        File directory=new File(files,"reader-fonts");
        if(!directory.isDirectory() && !directory.mkdirs()) throw new IOException("Не удалось сохранить шрифт.");
        File copy=new File(directory,"replay-font-"+UUID.randomUUID()+".font");
        try {
            try(InputStream input=resolver.openInputStream(uri); OutputStream out=new FileOutputStream(copy)) {
                if(input==null) throw new IOException("Не удалось открыть файл шрифта.");
                byte[] signature=input.readNBytes(4);
                if(signature.length!=4 || !isFontSignature(signature))
                    throw new IOException("Выбери файл шрифта .ttf, .otf или .ttc.");
                out.write(signature);
                byte[] buffer=new byte[32768]; int n; long total=4;
                while((n=input.read(buffer))!=-1) {
                    total+=n;
                    if(total>LIMIT) throw new IOException("Файл шрифта больше 24 МБ.");
                    out.write(buffer,0,n);
                }
            }
            Typeface type=custom(copy);
            if(type==null) throw new IOException("Android не смог открыть этот шрифт.");
            return new Imported(copy,label(resolver,uri),type);
        } catch(IOException | RuntimeException failure) {
            copy.delete();
            if(failure instanceof IOException recognized) throw recognized;
            throw new IOException("Не удалось прочитать файл шрифта.",failure);
        }
    }
    private static boolean isFontSignature(byte[] b) {
        int value=(b[0]&255)<<24 | (b[1]&255)<<16 | (b[2]&255)<<8 | (b[3]&255);
        return value==0x00010000 || value==0x4f54544f || value==0x74746366 || value==0x74727565;
    }
    private static String label(ContentResolver resolver,Uri uri) {
        try(Cursor result=resolver.query(uri,new String[]{OpenableColumns.DISPLAY_NAME},null,null,null)) {
            if(result!=null && result.moveToFirst()) {
                String s=result.getString(0);
                if(s!=null) {
                    String cleaned=s.replaceAll("[\\p{Cntrl}]+"," ").strip();
                    if(!cleaned.isEmpty()) return cleaned.substring(0,Math.min(cleaned.length(),72));
                }
            }
        } catch(RuntimeException ignored) {}
        return "Шрифт с устройства";
    }
}
