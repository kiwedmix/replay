package io.github.kiwedmix.replay;

import android.content.ContentResolver;
import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.util.Base64;
import android.util.LruCache;
import java.io.ByteArrayOutputStream;
import java.io.IOException;

final class Avatar {
    private static final int SIZE=512, LEGACY_SIZE=144, MAX_DECODE=2048;
    private static final int[] OUTPUT_EDGES={SIZE,448,384,320,256,192,LEGACY_SIZE};
    private static final int[] QUALITIES={94,88,84,80};

    static String fromPhoto(ContentResolver resolver,Uri photo) throws IOException {
        // ImageDecoder normalizes orientation before the square crop. Bound the decode of large originals.
        Bitmap image=ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver,photo),(d,info,src)->{
            int w=info.getSize().getWidth(), h=info.getSize().getHeight(), longest=Math.max(w,h);
            if(longest>MAX_DECODE) d.setTargetSize((int)Math.max(1,(long)w*MAX_DECODE/longest),
                    (int)Math.max(1,(long)h*MAX_DECODE/longest));
            d.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
        });
        try { return encode(image); }
        finally { image.recycle(); }
    }

    static String encode(Bitmap image) throws IOException {
        int side=Math.min(image.getWidth(),image.getHeight());
        int left=(image.getWidth()-side)/2, top=(image.getHeight()-side)/2;
        Rect crop=new Rect(left,top,left+side,top+side);
        Paint filter=new Paint(Paint.FILTER_BITMAP_FLAG);
        ByteArrayOutputStream bytes=new ByteArrayOutputStream(64*1024);
        for(int edge:OUTPUT_EDGES) {
            Bitmap square=Bitmap.createBitmap(edge,edge,Bitmap.Config.ARGB_8888);
            try {
                Canvas canvas=new Canvas(square);
                canvas.drawColor(ReplayUi.GRAPHITE);
                canvas.drawBitmap(image,crop,new Rect(0,0,edge,edge),filter);
                for(int quality:QUALITIES) {
                    bytes.reset();
                    if(!square.compress(Bitmap.CompressFormat.JPEG,quality,bytes)) continue;
                    int length=((bytes.size()+2)/3)*4;
                    if(length>0 && length<=Story.Person.MAX_AVATAR)
                        return Base64.encodeToString(bytes.toByteArray(),Base64.NO_WRAP);
                }
            } finally { square.recycle(); }
        }
        throw new IOException("Не удалось подготовить аватарку.");
    }

    private record Small(String encoded,int sample) {}
    private static final LruCache<Small,Bitmap> bitmaps=new LruCache<>(8*1024*1024) {
        @Override protected int sizeOf(Small key,Bitmap image) { return image.getAllocationByteCount(); }
    };
    static Bitmap view(String encoded) { return view(encoded,1); }
    private static Bitmap view(String encoded,int sample) {
        if(encoded.isEmpty() || encoded.length()>Story.Person.MAX_AVATAR) return null;
        Small key=new Small(encoded,sample);
        Bitmap cached=bitmaps.get(key); if(cached!=null) return cached;
        try {
            byte[] data=Base64.decode(encoded,Base64.DEFAULT);
            BitmapFactory.Options size=new BitmapFactory.Options();
            size.inJustDecodeBounds=true;
            BitmapFactory.decodeByteArray(data,0,data.length,size);
            int edge=size.outWidth;
            if(edge!=size.outHeight || edge<LEGACY_SIZE || edge>SIZE) return null;
            size.inJustDecodeBounds=false;
            int goal=sample==4?128:256, actual=1;
            while(actual*2<=sample && edge/(actual*2)>=goal) actual*=2;
            size.inSampleSize=actual;
            Bitmap decoded=BitmapFactory.decodeByteArray(data,0,data.length,size);
            if(decoded!=null) bitmaps.put(key,decoded);
            return decoded;
        } catch(IllegalArgumentException ex) { return null; }
    }

    // Decode at first visible draw, not when constructing every card in the library.
    static Drawable drawable(String encoded) {
        return new Drawable() {
            final Paint paint=new Paint(Paint.FILTER_BITMAP_FLAG);
            @Override public void draw(Canvas c) {
                Rect r=getBounds();
                int edge=Math.max(r.width(),r.height());
                if(edge==0 || c.quickReject(r.left,r.top,r.right,r.bottom,Canvas.EdgeType.AA)) return;
                int sample=edge<=128?4:edge<=256?2:1;
                Bitmap image=view(encoded,sample);
                if(image==null) return; // the card's initial remains underneath if the image is unsupported
                float left=r.exactCenterX()-edge/2f,top=r.exactCenterY()-edge/2f;
                c.save(); c.clipRect(r); c.drawBitmap(image,null,new RectF(left,top,left+edge,top+edge),paint); c.restore();
            }
            @Override public void setAlpha(int a) { paint.setAlpha(a); invalidateSelf(); }
            @Override public void setColorFilter(ColorFilter f) { paint.setColorFilter(f); invalidateSelf(); }
            @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
        };
    }
}
