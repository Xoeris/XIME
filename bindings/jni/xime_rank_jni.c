/* JNI adapter behind xime.media.music.lyrics.LyricsMatching (XIME.Media). Only the media C ABI is used. */
#include <XIME/xime_media.h>

#include <jni.h>
#include <stdint.h>
#include <stdlib.h>

#define FN(name) Java_xime_media_music_lyrics_LyricsMatching_native##name

static void fail(JNIEnv* env, const char* class_name, const char* message) {
    jclass const type = (*env)->FindClass(env, class_name);
    if (type) (*env)->ThrowNew(env, type, message);
}

/* Copies of Java strings, so no JNI references are held across native calls. 0 (and an exception) if out of memory. */
static int copy(JNIEnv* env, jstring s, xime_string* out) {
    size_t const length = s ? (size_t)(*env)->GetStringLength(env, s) : 0;
    uint16_t* const data = malloc((length + 1) * sizeof(*data));
    if (!data) {
        fail(env, "java/lang/OutOfMemoryError", "native lyrics text");
        return 0;
    }
    if (length) (*env)->GetStringRegion(env, s, 0, (jsize)length, (jchar*)data);
    out->data = data;
    out->length = length;
    return 1;
}

static void release(xime_string* s) { free((void*)s->data); }

static int copy_all(JNIEnv* env, jobjectArray strings, xime_string* out, size_t count) {
    for (size_t i = 0; i < count; ++i) {
        jstring s = (jstring)(*env)->GetObjectArrayElement(env, strings, (jsize)i);
        int const ok = copy(env, s, &out[i]);
        (*env)->DeleteLocalRef(env, s);
        if (!ok) return 0;
    }
    return 1;
}

/* The Java string for a result, destroying it. NULL text gives null. */
static jstring finish(JNIEnv* env, xime_status status, xime_text* text) {
    jstring result = NULL;
    if (status == XIME_ERROR_INVALID_ARGUMENT) fail(env, "java/lang/NumberFormatException", "lyrics word time");
    else if (status != XIME_OK) fail(env, "java/lang/OutOfMemoryError", "native lyrics text");
    else if (text) {
        size_t length = 0;
        const uint16_t* data = xime_text_data(text, &length);
        result = (*env)->NewString(env, (const jchar*)data, (jsize)length);
    }
    xime_text_destroy(text);
    return result;
}

typedef xime_status(XIME_CALL* text_function)(const uint16_t*, size_t, xime_text**);

static jstring apply(JNIEnv* env, jstring input, text_function function) {
    xime_string s = {0};
    if (!copy(env, input, &s)) return NULL;
    xime_text* text = NULL;
    xime_status const status = function(s.data, s.length, &text);
    release(&s);
    return finish(env, status, text);
}

JNIEXPORT jstring JNICALL FN(CleanTitle)(JNIEnv* env, jclass type, jstring title) {
    (void)type;
    return apply(env, title, xime_clean_song_title);
}

JNIEXPORT jstring JNICALL FN(CleanArtist)(JNIEnv* env, jclass type, jstring artist) {
    (void)type;
    return apply(env, artist, xime_clean_artist_name);
}

JNIEXPORT jstring JNICALL FN(Normalize)(JNIEnv* env, jclass type, jstring lowercased) {
    (void)type;
    return apply(env, lowercased, xime_normalize_lyrics_text);
}

JNIEXPORT jstring JNICALL FN(Klyric)(JNIEnv* env, jclass type, jstring klyric) {
    (void)type;
    return apply(env, klyric, xime_netease_to_lrc);
}

JNIEXPORT jstring JNICALL FN(FormatTime)(JNIEnv* env, jclass type, jdouble seconds) {
    (void)type;
    xime_text* text = NULL;
    xime_status const status = xime_format_lrc_time(seconds, &text);
    return finish(env, status, text);
}

JNIEXPORT jboolean JNICALL FN(IsSingle)(JNIEnv* env, jclass type, jstring album, jstring title) {
    (void)type;
    xime_string a = {0}, t = {0};
    int32_t single = 0;
    if (copy(env, album, &a) && copy(env, title, &t) && xime_is_single_track(a, t, &single) != XIME_OK)
        fail(env, "java/lang/OutOfMemoryError", "native lyrics text");
    release(&a);
    release(&t);
    return single != 0;
}

/* text holds title, clean title, artist, clean artist and album for the target and then for the candidate. */
JNIEXPORT jint JNICALL FN(MatchScore)(JNIEnv* env, jclass type, jobjectArray text, jint target_sec, jint candidate_sec) {
    (void)type;
    xime_string s[10] = {{0}};
    int32_t score = -1;
    if (copy_all(env, text, s, 10)) {
        xime_lyrics_song const target = {s[0], s[1], s[2], s[3], s[4], target_sec};
        xime_lyrics_song const candidate = {s[5], s[6], s[7], s[8], s[9], candidate_sec};
        if (xime_lyrics_match_score(&target, &candidate, &score) != XIME_OK)
            fail(env, "java/lang/OutOfMemoryError", "native lyrics match");
    }
    for (size_t i = 0; i < 10; ++i) release(&s[i]);
    return score;
}

JNIEXPORT jboolean JNICALL FN(DurationReasonable)(JNIEnv* env, jclass type, jstring lrc, jint duration_sec) {
    (void)type;
    xime_string s = {0};
    if (!copy(env, lrc, &s)) return JNI_FALSE;
    int32_t const result = xime_lrc_duration_reasonable(s.data, s.length, duration_sec);
    release(&s);
    return result != 0;
}

JNIEXPORT jboolean JNICALL FN(IsWordTimed)(JNIEnv* env, jclass type, jstring lrc) {
    (void)type;
    xime_string s = {0};
    if (!copy(env, lrc, &s)) return JNI_FALSE;
    int32_t const result = xime_lrc_is_word_timed(s.data, s.length);
    release(&s);
    return result != 0;
}

JNIEXPORT jint JNICALL FN(QqCreditLines)(JNIEnv* env, jclass type, jobjectArray lines, jstring artists) {
    (void)type;
    xime_string s[25] = {{0}}, a = {0};
    size_t count = (size_t)(*env)->GetArrayLength(env, lines);
    if (count > 25) count = 25;
    int32_t result = 0;
    if (copy_all(env, lines, s, count) && copy(env, artists, &a)) result = xime_qq_credit_lines(s, count, a);
    for (size_t i = 0; i < count; ++i) release(&s[i]);
    release(&a);
    return result;
}
