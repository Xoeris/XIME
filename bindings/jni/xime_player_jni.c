/* JNI adapter behind xime.media.music.NativePlayer (XIME.Media). Only the media C ABI is used. */
#include <XIME/xime_media.h>

#include <jni.h>
#include <stdint.h>

#define FN(name) Java_xime_media_music_NativePlayer_native##name
#define PLAYER(handle) ((xime_player*)(intptr_t)(handle))
#define BLOCK 1024

JNIEXPORT jlong JNICALL FN(Create)(JNIEnv* env, jclass type) {
    (void)env; (void)type;
    xime_player* player = NULL;
    if (xime_player_create(XIME_MEDIA_ABI_VERSION, 0, &player) != XIME_OK) return 0;
    return (jlong)(intptr_t)player;
}

JNIEXPORT void JNICALL FN(Destroy)(JNIEnv* env, jclass type, jlong handle) {
    (void)env; (void)type;
    xime_player_destroy(PLAYER(handle));
}

/* path: UTF-8 bytes. */
JNIEXPORT jboolean JNICALL FN(Open)(JNIEnv* env, jclass type, jlong handle, jbyteArray path, jlong id, jboolean next) {
    (void)type;
    jsize const length = (*env)->GetArrayLength(env, path);
    jbyte* bytes = (*env)->GetByteArrayElements(env, path, NULL);
    if (!bytes) return JNI_FALSE;
    xime_status const status = next
        ? xime_player_set_next(PLAYER(handle), (const char*)bytes, (size_t)length, (uint64_t)id)
        : xime_player_load(PLAYER(handle), (const char*)bytes, (size_t)length, (uint64_t)id);
    (*env)->ReleaseByteArrayElements(env, path, bytes, JNI_ABORT);
    return status == XIME_OK;
}

enum { PLAY, PAUSE, STOP, CLEAR_NEXT };

JNIEXPORT void JNICALL FN(Command)(JNIEnv* env, jclass type, jlong handle, jint command) {
    (void)env; (void)type;
    xime_player* player = PLAYER(handle);
    if (command == PLAY) xime_player_play(player);
    else if (command == PAUSE) xime_player_pause(player);
    else if (command == STOP) xime_player_stop(player);
    else if (command == CLEAR_NEXT) xime_player_clear_next(player);
}

JNIEXPORT void JNICALL FN(Seek)(JNIEnv* env, jclass type, jlong handle, jlong ms) {
    (void)env; (void)type;
    xime_player_seek(PLAYER(handle), ms);
}

JNIEXPORT void JNICALL FN(Fade)(JNIEnv* env, jclass type, jlong handle, jlong fadeMs, jlong crossfadeMs) {
    (void)env; (void)type;
    xime_player_set_fade(PLAYER(handle), fadeMs);
    xime_player_set_crossfade(PLAYER(handle), crossfadeMs);
}

JNIEXPORT jboolean JNICALL FN(CrossfadeToNext)(JNIEnv* env, jclass type, jlong handle) {
    (void)env; (void)type;
    int32_t started = 0;
    xime_player_crossfade_to_next(PLAYER(handle), &started);
    return started != 0;
}

JNIEXPORT void JNICALL FN(Effects)(JNIEnv* env, jclass type, jlong handle, jboolean normalize, jfloat target,
                                   jboolean resonance, jint level) {
    (void)env; (void)type;
    xime_player_set_normalization(PLAYER(handle), normalize, target);
    xime_player_set_resonance(PLAYER(handle), resonance, level);
}

/* out: state, id, position ms, duration ms, underruns. */
JNIEXPORT void JNICALL FN(Snapshot)(JNIEnv* env, jclass type, jlong handle, jlongArray out) {
    (void)type;
    xime_player_state s;
    if (xime_player_snapshot(PLAYER(handle), &s) != XIME_OK) return;
    jlong const values[5] = {s.state, (jlong)s.id, s.position_ms, s.duration_ms, (jlong)s.underruns};
    (*env)->SetLongArrayRegion(env, out, 0, 5, values);
}

/* Writes 16-bit stereo into a direct buffer. Returns the sample rate in the high half, the frame count in the low. */
JNIEXPORT jlong JNICALL FN(Render)(JNIEnv* env, jclass type, jlong handle, jobject buffer) {
    (void)type;
    int16_t* out = (int16_t*)(*env)->GetDirectBufferAddress(env, buffer);
    jlong const bytes = (*env)->GetDirectBufferCapacity(env, buffer);
    if (!out || bytes < 4) return 0;
    size_t frames = (size_t)(bytes / 4);
    if (frames > BLOCK) frames = BLOCK;
    float samples[BLOCK * 2];
    uint32_t rate = 0;
    size_t const filled = xime_player_render(PLAYER(handle), samples, frames, &rate);
    for (size_t i = 0; i < filled * 2; ++i) {
        float v = samples[i] * 32768.0f;
        v = v > 32767.0f ? 32767.0f : v < -32768.0f ? -32768.0f : v;
        out[i] = (int16_t)v;
    }
    return (jlong)(((uint64_t)rate << 32) | (uint64_t)filled);
}
