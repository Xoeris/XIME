/* JNI adapter behind xime.media.music.service.TrackMatcher (XIME.Media). Only the media C ABI is used. */
#include <XIME/xime_media.h>

#include <jni.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>

#define FN(name) Java_xime_media_music_service_TrackMatcher_native##name

/* text holds title, artist, title lowercased, artist lowercased for the target and then for each candidate. */
JNIEXPORT jint JNICALL FN(FindBestMatch)(JNIEnv* env, jclass type, jlong excludeId, jlongArray ids, jobjectArray text) {
    (void)type;
    size_t const count = (size_t)(*env)->GetArrayLength(env, ids);
    size_t const strings = (count + 1) * 4;
    if ((size_t)(*env)->GetArrayLength(env, text) != strings) return -1;

    /* Copy all text into one buffer, so no JNI references are held across the call. */
    size_t total = 0;
    size_t* offsets = malloc((strings + 1) * sizeof(*offsets));
    xime_track* tracks = calloc(count + 1, sizeof(*tracks));
    uint16_t* buffer = NULL;
    int64_t best = -1;
    jclass const memory = (*env)->FindClass(env, "java/lang/OutOfMemoryError");
    if (!offsets || !tracks) goto failed;
    for (size_t i = 0; i < strings; ++i) {
        jstring s = (jstring)(*env)->GetObjectArrayElement(env, text, (jsize)i);
        offsets[i] = total;
        total += s ? (size_t)(*env)->GetStringLength(env, s) : 0;
        (*env)->DeleteLocalRef(env, s);
    }
    offsets[strings] = total;
    buffer = malloc((total + 1) * sizeof(*buffer));
    if (!buffer) goto failed;
    for (size_t i = 0; i < strings; ++i) {
        jstring s = (jstring)(*env)->GetObjectArrayElement(env, text, (jsize)i);
        if (s) (*env)->GetStringRegion(env, s, 0, (jsize)(offsets[i + 1] - offsets[i]), (jchar*)buffer + offsets[i]);
        (*env)->DeleteLocalRef(env, s);
    }
    for (size_t t = 0; t <= count; ++t) {
        size_t const* at = offsets + t * 4;
        xime_track* track = &tracks[t];
        track->title = buffer + at[0];
        track->title_length = at[1] - at[0];
        track->artist = buffer + at[1];
        track->artist_length = at[2] - at[1];
        track->title_lower = buffer + at[2];
        track->title_lower_length = at[3] - at[2];
        track->artist_lower = buffer + at[3];
        track->artist_lower_length = at[4] - at[3];
        if (t > 0) {
            jlong id = 0;
            (*env)->GetLongArrayRegion(env, ids, (jsize)(t - 1), 1, &id);
            track->id = id;
        }
    }
    if (xime_find_best_track(&tracks[0], excludeId, tracks + 1, count, &best) != XIME_OK) goto failed;
    free(buffer);
    free(tracks);
    free(offsets);
    return (jint)best;

failed:
    /* Returning "no match" would let the caller delete tracks it could have relinked. */
    free(buffer);
    free(tracks);
    free(offsets);
    if (memory) (*env)->ThrowNew(env, memory, "native track matching");
    return -1;
}

JNIEXPORT jstring JNICALL FN(Normalize)(JNIEnv* env, jclass type, jstring lowercased) {
    (void)type;
    const jchar* chars = (*env)->GetStringChars(env, lowercased, NULL);
    if (!chars) return NULL;
    xime_text* text = NULL;
    xime_normalize_track_text((const uint16_t*)chars, (size_t)(*env)->GetStringLength(env, lowercased), &text);
    (*env)->ReleaseStringChars(env, lowercased, chars);
    size_t length = 0;
    const uint16_t* data = xime_text_data(text, &length);
    jstring result = text ? (*env)->NewString(env, (const jchar*)data, (jsize)length) : NULL;
    if (!text) {
        jclass const memory = (*env)->FindClass(env, "java/lang/OutOfMemoryError");
        if (memory) (*env)->ThrowNew(env, memory, "native track text");
    }
    xime_text_destroy(text);
    return result;
}
