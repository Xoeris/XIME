/* JNI adapter behind xime.media.music.lyrics.EmbeddedLyrics (XIME.Media). Only the media C ABI is used. */
#include <XIME/xime_media.h>

#include <jni.h>

JNIEXPORT jstring JNICALL Java_xime_media_music_lyrics_EmbeddedLyrics_nativeRead(JNIEnv* env, jclass type,
                                                                                 jbyteArray path) {
    (void)type;
    jbyte* const bytes = (*env)->GetByteArrayElements(env, path, NULL);
    if (!bytes) return NULL;
    xime_text* text = NULL;
    xime_status const status = xime_id3_lyrics((const char*)bytes, (size_t)(*env)->GetArrayLength(env, path), &text);
    (*env)->ReleaseByteArrayElements(env, path, bytes, JNI_ABORT);
    jstring result = NULL;
    if (status != XIME_OK) {
        jclass const memory = (*env)->FindClass(env, "java/lang/OutOfMemoryError");
        if (memory) (*env)->ThrowNew(env, memory, "native embedded lyrics");
    } else if (text) {
        size_t length = 0;
        const uint16_t* data = xime_text_data(text, &length);
        result = (*env)->NewString(env, (const jchar*)data, (jsize)length);
    }
    xime_text_destroy(text);
    return result;
}
