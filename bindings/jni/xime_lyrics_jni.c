/*
 * JNI adapter behind xime.media.music.lyrics (XIME.Media). Only the media C ABI is used. Results cross as one long[]
 * of numbers and one String[], in the order documented at each function.
 */
#include <XIME/xime_media.h>

#include <jni.h>
#include <stdint.h>
#include <stdlib.h>

#define FN(cls, name) Java_xime_media_music_lyrics_##cls##_native##name

static void put(JNIEnv* env, jobjectArray strings, jsize at, const uint16_t* text, size_t length) {
    if (!text) return;
    jstring s = (*env)->NewString(env, (const jchar*)text, (jsize)length);
    (*env)->SetObjectArrayElement(env, strings, at, s);
    (*env)->DeleteLocalRef(env, s);
}

/* {long[] numbers, String[] strings}; the caller fills them. */
static jobjectArray result(JNIEnv* env, jsize numbers, jsize strings, jlongArray* n, jobjectArray* s) {
    *n = (*env)->NewLongArray(env, numbers);
    jclass string = (*env)->FindClass(env, "java/lang/String");
    if (!*n || !string) return NULL;
    *s = (*env)->NewObjectArray(env, strings, string, NULL);
    jclass object = (*env)->FindClass(env, "java/lang/Object");
    if (!*s || !object) return NULL;
    jobjectArray pair = (*env)->NewObjectArray(env, 2, object, NULL);
    if (!pair) return NULL;
    (*env)->SetObjectArrayElement(env, pair, 0, *n);
    (*env)->SetObjectArrayElement(env, pair, 1, *s);
    return pair;
}

static void number(JNIEnv* env, jlongArray numbers, jsize* at, int64_t value) {
    jlong const v = value;
    (*env)->SetLongArrayRegion(env, numbers, (*at)++, 1, &v);
}

/* numbers: synced, lines, then per line: time, duration, words, and per word: start, duration, charStart, charEnd.
 * strings: per line its text, then its words' texts. Returns null if out of memory. */
JNIEXPORT jobjectArray JNICALL FN(Lyrics, Parse)(JNIEnv* env, jclass type, jstring text) {
    (void)type;
    const jchar* chars = (*env)->GetStringChars(env, text, NULL);
    if (!chars) return NULL;
    xime_lyrics* lyrics = NULL;
    xime_lyrics_parse((const uint16_t*)chars, (size_t)(*env)->GetStringLength(env, text), &lyrics);
    (*env)->ReleaseStringChars(env, text, chars);
    if (!lyrics) return NULL;

    int32_t synced = 0;
    size_t lines = 0, words = 0;
    xime_lyrics_info(lyrics, &synced, &lines);
    for (size_t i = 0; i < lines; ++i) {
        xime_lyric_line line;
        xime_lyrics_line(lyrics, i, &line);
        words += line.word_count;
    }
    jlongArray numbers = NULL;
    jobjectArray strings = NULL;
    jobjectArray out = result(env, (jsize)(2 + lines * 3 + words * 4), (jsize)(lines + words), &numbers, &strings);
    if (out) {
        jsize n = 0, s = 0;
        number(env, numbers, &n, synced);
        number(env, numbers, &n, (int64_t)lines);
        for (size_t i = 0; i < lines; ++i) {
            xime_lyric_line line;
            xime_lyrics_line(lyrics, i, &line);
            number(env, numbers, &n, line.time);
            number(env, numbers, &n, line.duration);
            number(env, numbers, &n, (int64_t)line.word_count);
            put(env, strings, s++, line.text, line.text_length);
            for (size_t j = 0; j < line.word_count; ++j) {
                xime_lyric_word word;
                xime_lyrics_word(lyrics, i, j, &word);
                number(env, numbers, &n, word.start);
                number(env, numbers, &n, word.duration);
                number(env, numbers, &n, word.char_start);
                number(env, numbers, &n, word.char_end);
                put(env, strings, s++, word.text, word.text_length);
            }
        }
    }
    xime_lyrics_destroy(lyrics);
    return out;
}

/* numbers: lines, then per line: start, end, units, and per unit: start, end, background.
 * strings: per line singer, section, full text, then its units' texts. */
JNIEXPORT jobjectArray JNICALL FN(TtmlLyricsParser, Parse)(JNIEnv* env, jclass type, jstring xml) {
    (void)type;
    const jchar* chars = (*env)->GetStringChars(env, xml, NULL);
    if (!chars) return NULL;
    xime_ttml* ttml = NULL;
    xime_ttml_parse((const uint16_t*)chars, (size_t)(*env)->GetStringLength(env, xml), &ttml);
    (*env)->ReleaseStringChars(env, xml, chars);
    if (!ttml) return NULL;

    size_t lines = 0, units = 0;
    xime_ttml_line_count(ttml, &lines);
    for (size_t i = 0; i < lines; ++i) {
        xime_ttml_line line;
        xime_ttml_get_line(ttml, i, &line);
        units += line.unit_count;
    }
    jlongArray numbers = NULL;
    jobjectArray strings = NULL;
    jobjectArray out = result(env, (jsize)(1 + lines * 3 + units * 3), (jsize)(lines * 3 + units), &numbers, &strings);
    if (out) {
        jsize n = 0, s = 0;
        number(env, numbers, &n, (int64_t)lines);
        for (size_t i = 0; i < lines; ++i) {
            xime_ttml_line line;
            xime_ttml_get_line(ttml, i, &line);
            number(env, numbers, &n, line.start);
            number(env, numbers, &n, line.end);
            number(env, numbers, &n, (int64_t)line.unit_count);
            put(env, strings, s++, line.singer, line.singer_length);
            put(env, strings, s++, line.section, line.section_length);
            put(env, strings, s++, line.full_text, line.full_text_length);
            for (size_t j = 0; j < line.unit_count; ++j) {
                xime_ttml_unit unit;
                xime_ttml_get_unit(ttml, i, j, &unit);
                number(env, numbers, &n, unit.start);
                number(env, numbers, &n, unit.end);
                number(env, numbers, &n, unit.background);
                put(env, strings, s++, unit.text, unit.text_length);
            }
        }
    }
    xime_ttml_destroy(ttml);
    return out;
}

/* numbers: lines, then per line: start, units, and per unit: start, end, background.
 * strings: per line its section (may be null), then its units' texts (not null). */
JNIEXPORT jstring JNICALL FN(TtmlLyricsConverter, Format)(JNIEnv* env, jclass type, jlongArray numbers,
                                                          jobjectArray strings, jint format) {
    (void)type;
    jsize const string_count = (*env)->GetArrayLength(env, strings);
    jlong* n = (*env)->GetLongArrayElements(env, numbers, NULL);
    if (!n) return NULL;
    size_t const lines = (size_t)n[0];
    jstring out = NULL;

    /* Copy every string, so no JNI references are held across the call. */
    uint16_t** texts = calloc((size_t)string_count + 1, sizeof(*texts));
    size_t* lengths = calloc((size_t)string_count + 1, sizeof(*lengths));
    xime_ttml_source_line* source = calloc(lines + 1, sizeof(*source));
    xime_ttml_unit* units = calloc((size_t)string_count + 1, sizeof(*units));
    int ok = texts && lengths && source && units;
    for (jsize i = 0; ok && i < string_count; ++i) {
        jstring s = (jstring)(*env)->GetObjectArrayElement(env, strings, i);
        if (!s) continue;
        jsize const length = (*env)->GetStringLength(env, s);
        texts[i] = malloc(((size_t)length + 1) * sizeof(uint16_t));
        if (texts[i]) (*env)->GetStringRegion(env, s, 0, length, (jchar*)texts[i]);
        else ok = 0;
        lengths[i] = (size_t)length;
        (*env)->DeleteLocalRef(env, s);
    }
    if (ok) {
        size_t at = 1, string = 0, unit = 0;
        for (size_t i = 0; i < lines; ++i) {
            source[i].start = n[at++];
            source[i].unit_count = (size_t)n[at++];
            source[i].section = texts[string];
            source[i].section_length = lengths[string];
            ++string;
            source[i].units = units + unit;
            for (size_t j = 0; j < source[i].unit_count; ++j, ++unit, ++string) {
                units[unit].text = texts[string];
                units[unit].text_length = lengths[string];
                units[unit].start = n[at++];
                units[unit].end = n[at++];
                units[unit].background = (int32_t)n[at++];
            }
        }
        xime_text* text = NULL;
        if (xime_ttml_format(source, lines, format, &text) == XIME_OK && text) {
            size_t length = 0;
            const uint16_t* data = xime_text_data(text, &length);
            out = (*env)->NewString(env, (const jchar*)data, (jsize)length);
        }
        xime_text_destroy(text);
    }
    if (texts)
        for (jsize i = 0; i < string_count; ++i) free(texts[i]);
    free(texts);
    free(lengths);
    free(source);
    free(units);
    (*env)->ReleaseLongArrayElements(env, numbers, n, JNI_ABORT);
    return out;
}
