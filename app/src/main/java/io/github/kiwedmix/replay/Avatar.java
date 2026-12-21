package io.github.kiwedmix.replay;

import android.content.ContentResolver;
import android.graphics.*;
import android.net.Uri;
import android.util.Base64;
import java.io.ByteArrayOutputStream;
import java.io.IOException;

final class Avatar {
    private static final int SIZE = 144;

    static String fromPhoto(ContentResolver resolver, Uri photo) throws IOException {
        // ImageDecoder normalizes orientation before we center-crop. Decode a bounded thumbnail,
        // never the original full-resolution image, and keep only a flattened square.
        Bitmap image = ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, photo), (decoder, info, src) -> {
            int longest = Math.max(info.getSize().getWidth(),info.getSize().getHeight());
            decoder.setTargetSampleSize(Math.max(1,(longest-1)/1440+1));
            decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
        });
        Bitmap square = Bitmap.createBitmap(SIZE,SIZE,Bitmap.Config.ARGB_8888);
        try {
            int side = Math.min(image.getWidth(),image.getHeight());
            int left = (image.getWidth()-side)/2, top = (image.getHeight()-side)/2;
            Canvas canvas = new Canvas(square);
            canvas.drawColor(ReplayUi.GRAPHITE);
            canvas.drawBitmap(image,new Rect(left,top,left+side,top+side),new Rect(0,0,SIZE,SIZE),
                    new Paint(Paint.FILTER_BITMAP_FLAG));
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            for(int quality : new int[]{85,72,55,35}) {
                bytes.reset(); square.compress(Bitmap.CompressFormat.JPEG,quality,bytes);
                String encoded = Base64.encodeToString(bytes.toByteArray(),Base64.NO_WRAP);
                if (!encoded.isEmpty() && encoded.length() <= Story.Person.MAX_AVATAR) return encoded;
            }
            throw new IOException("Не удалось уменьшить фото.");
        } finally {
            square.recycle();
            image.recycle();
        }
    }

    static Bitmap view(String encoded) {
        if (encoded.isEmpty()) return null;
        try {
            byte[] data = Base64.decode(encoded,Base64.DEFAULT);
            BitmapFactory.Options size = new BitmapFactory.Options();
            size.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(data,0,data.length,size);
            if (size.outWidth != SIZE || size.outHeight != SIZE) return null;
            return BitmapFactory.decodeByteArray(data,0,data.length);
        } catch(IllegalArgumentException ex) { return null; }
    }
}
