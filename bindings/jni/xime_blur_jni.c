/* JNI adapter behind xime.graphics.blur.NativeBlur (XIME.Graphics). Android only: it locks Bitmap pixels. */
#include <XIME/xime_blur.h>

#include <android/bitmap.h>
#include <jni.h>

/* Returns a hash of the pixels as given, never 0; 0 if the bitmap cannot be blurred. */
JNIEXPORT jlong JNICALL Java_xime_graphics_blur_NativeBlur_nativeBlur(JNIEnv* env, jclass type, jobject bitmap,
                                                                             jint radius, jint scale) {
    (void)type;
    AndroidBitmapInfo info;
    void* pixels = NULL;
    if (AndroidBitmap_getInfo(env, bitmap, &info) != ANDROID_BITMAP_RESULT_SUCCESS
        || info.format != ANDROID_BITMAP_FORMAT_RGBA_8888)
        return 0;
    if (AndroidBitmap_lockPixels(env, bitmap, &pixels) != ANDROID_BITMAP_RESULT_SUCCESS) return 0;
    uint64_t hash = 0;
    xime_status const status = xime_blur_rgba8888(pixels, info.width, info.height, info.stride, radius, scale, &hash);
    AndroidBitmap_unlockPixels(env, bitmap); /* also marks the bitmap changed */
    if (status != XIME_OK) return 0;
    return (jlong)(hash ? hash : 1);
}
