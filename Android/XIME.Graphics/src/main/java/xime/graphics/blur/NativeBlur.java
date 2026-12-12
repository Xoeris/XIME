package xime.graphics.blur;

import android.graphics.Bitmap;

/** XIME's C++ stack blur (native/blur), working directly on a bitmap's pixels. */
final class NativeBlur {
    static {
        System.loadLibrary("xime_blur_jni");
    }

    private NativeBlur() {}

    /**
     * Blurs an ARGB_8888 bitmap in place; with scale above 1 a shrunk copy is blurred and stretched back. Returns a
     * hash of the pixels as they were, or 0 if nothing was done.
     */
    static long blur(Bitmap bitmap, int radius, int scale) {
        if (bitmap == null || bitmap.isRecycled() || radius < 1) return 0;
        if (!bitmap.isMutable()) throw new IllegalStateException("The bitmap to blur must be mutable");
        return nativeBlur(bitmap, Math.min(radius, LegacyBlur.MAX_RADIUS), Math.max(1, Math.min(scale, 64)));
    }

    private static native long nativeBlur(Bitmap bitmap, int radius, int scale);
}
