package xime.graphics.blur;

import android.graphics.Bitmap;

import java.util.Random;

/** Android only: native/blur against the Java it replaced, then how long each takes. See BUILDING.md. */
public final class BlurDifferentialRun {
    public static void main(String[] args) {
        Random random = new Random(args.length > 0 ? Long.parseLong(args[0]) : 1);
        int worstTranslucent = 0;
        for (int run = 0; run < 6000; run++) {
            boolean translucent = run % 4 == 3;
            int w = 1 + random.nextInt(run % 100 == 0 ? 400 : 60), h = 1 + random.nextInt(run % 100 == 0 ? 400 : 60);
            int[] pixels = new int[w * h];
            for (int i = 0; i < pixels.length; i++) {
                int alpha = translucent ? 160 + random.nextInt(96) : 255;
                pixels[i] = (alpha << 24) | random.nextInt(1 << 24);
            }
            int radius = 1 + random.nextInt(40);
            Bitmap a = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            a.setPixels(pixels, 0, w, 0, 0, w, h);
            Bitmap b = a.copy(Bitmap.Config.ARGB_8888, true);
            OriginalStackBlur.blur(a, radius);
            if (NativeBlur.blur(b, radius, 1) == 0) throw new AssertionError("not blurred, run " + run);
            int[] x = new int[w * h], y = new int[w * h];
            a.getPixels(x, 0, w, 0, 0, w, h);
            b.getPixels(y, 0, w, 0, 0, w, h);
            for (int i = 0; i < x.length; i++) {
                for (int shift = 0; shift < 32; shift += 8) {
                    int difference = Math.abs(((x[i] >>> shift) & 255) - ((y[i] >>> shift) & 255));
                    // Premultiplied storage rounds translucent colours; opaque ones must be identical.
                    if (difference > (translucent ? 3 : 0)) {
                        throw new AssertionError("run " + run + " " + w + "x" + h + " r" + radius + " pixel " + i + ": "
                                + Integer.toHexString(x[i]) + " / " + Integer.toHexString(y[i]));
                    }
                    if (translucent) worstTranslucent = Math.max(worstTranslucent, difference);
                }
            }
        }
        System.out.println("Blur matches the original: 6000 images, translucent within " + worstTranslucent);
        for (int[] size : new int[][] {{270, 75}, {270, 600}}) {
            Bitmap bitmap = Bitmap.createBitmap(size[0], size[1], Bitmap.Config.ARGB_8888);
            bitmap.eraseColor(0xFF336699);
            for (int warm = 0; warm < 200; warm++) {
                OriginalStackBlur.blur(bitmap, 25);
                NativeBlur.blur(bitmap, 25, 1);
            }
            long start = System.nanoTime();
            for (int i = 0; i < 300; i++) OriginalStackBlur.blur(bitmap, 25);
            long middle = System.nanoTime();
            for (int i = 0; i < 300; i++) NativeBlur.blur(bitmap, 25, 1);
            long end = System.nanoTime();
            System.out.printf("%dx%d: Java %.2f ms, C++ %.2f ms%n", size[0], size[1],
                    (middle - start) / 300e6, (end - middle) / 300e6);
        }
        System.exit(0);
    }
}
