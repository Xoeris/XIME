/*
 * XIME media C ABI: playback logic for C and foreign-function callers. Rules are in ABI.md.
 * The library does not depend on xime_core; xime.h only supplies the status codes and macros.
 */
#ifndef XIME_XIME_MEDIA_H
#define XIME_XIME_MEDIA_H

#include <XIME/xime.h>

#include <stddef.h>

#if defined(_WIN32)
#  if defined(XIME_MEDIA_BUILD)
#    define XIME_MEDIA_API __declspec(dllexport)
#  else
#    define XIME_MEDIA_API __declspec(dllimport)
#  endif
#else
#  define XIME_MEDIA_API __attribute__((visibility("default")))
#endif

#ifdef __cplusplus
extern "C" {
#endif

#define XIME_MEDIA_ABI_VERSION_MAJOR 0u
#define XIME_MEDIA_ABI_VERSION_MINOR 9u
#define XIME_MEDIA_ABI_VERSION ((XIME_MEDIA_ABI_VERSION_MAJOR << 16) | XIME_MEDIA_ABI_VERSION_MINOR)

#define XIME_REPEAT_NONE 0
#define XIME_REPEAT_ONE 1
#define XIME_REPEAT_ALL 2

/*
 * A playback queue. Items are ids chosen by the caller; 0 means "no item". Calls on one queue are serialized
 * internally; do not destroy it while another thread uses it.
 */
typedef struct xime_queue xime_queue;

XIME_MEDIA_API uint32_t XIME_CALL xime_media_abi_version(void) XIME_NOEXCEPT;

/* seed drives shuffling (same order as java.util.Collections.shuffle with java.util.Random(seed)). */
XIME_MEDIA_API xime_status XIME_CALL xime_queue_create(uint32_t abi_version, int64_t seed, xime_queue** out) XIME_NOEXCEPT;
XIME_MEDIA_API void XIME_CALL xime_queue_destroy(xime_queue* queue) XIME_NOEXCEPT;

/* items may be NULL when count is 0. The current item stays current if present, else the index becomes -1. */
XIME_MEDIA_API xime_status XIME_CALL xime_queue_set_items(xime_queue* queue, const uint64_t* items, size_t count) XIME_NOEXCEPT;
/* reorder != 0 rebuilds the playing order now; 0 only records the setting. */
XIME_MEDIA_API xime_status XIME_CALL xime_queue_set_shuffle(xime_queue* queue, int32_t enabled, int32_t reorder) XIME_NOEXCEPT;
XIME_MEDIA_API xime_status XIME_CALL xime_queue_set_repeat(xime_queue* queue, int32_t mode) XIME_NOEXCEPT;
/* Out-of-range indexes are ignored. */
XIME_MEDIA_API xime_status XIME_CALL xime_queue_jump_to(xime_queue* queue, int32_t index) XIME_NOEXCEPT;

XIME_MEDIA_API xime_status XIME_CALL xime_queue_current_index(xime_queue* queue, int32_t* out) XIME_NOEXCEPT;
XIME_MEDIA_API xime_status XIME_CALL xime_queue_current(xime_queue* queue, uint64_t* out) XIME_NOEXCEPT;
/* next and previous move; peek_* do not. *out is 0 when there is no item. */
XIME_MEDIA_API xime_status XIME_CALL xime_queue_next(xime_queue* queue, uint64_t* out) XIME_NOEXCEPT;
XIME_MEDIA_API xime_status XIME_CALL xime_queue_previous(xime_queue* queue, uint64_t* out) XIME_NOEXCEPT;
XIME_MEDIA_API xime_status XIME_CALL xime_queue_peek_next(xime_queue* queue, uint64_t* out) XIME_NOEXCEPT;
XIME_MEDIA_API xime_status XIME_CALL xime_queue_peek_previous(xime_queue* queue, uint64_t* out) XIME_NOEXCEPT;

/* XIME_ERROR_INVALID_ARGUMENT for a position outside the queue. */
XIME_MEDIA_API xime_status XIME_CALL xime_queue_remove(xime_queue* queue, int32_t position) XIME_NOEXCEPT;
XIME_MEDIA_API xime_status XIME_CALL xime_queue_move(xime_queue* queue, int32_t from, int32_t to) XIME_NOEXCEPT;

/*
 * Copies the playing order. *count receives the number of items; they are written only if capacity is at least that
 * (call with items NULL and capacity 0 to ask for the size).
 */
XIME_MEDIA_API xime_status XIME_CALL xime_queue_items(xime_queue* queue, uint64_t* items, size_t capacity,
                                                       size_t* count) XIME_NOEXCEPT;

/*
 * Lyrics (since 0.2). All text is UTF-16 (lengths and offsets count 16-bit units) and is not NUL-terminated. Pointers
 * returned in structs stay valid until their object is destroyed. A parsed object may be read from several threads.
 * Times are in milliseconds.
 */
typedef struct xime_lyrics xime_lyrics; /* plain, LRC or word-timed LRC */
typedef struct xime_ttml xime_ttml;

typedef struct xime_lyric_line {
    int64_t time;
    int64_t duration;
    const uint16_t* text;
    size_t text_length;
    size_t word_count;
} xime_lyric_line;

typedef struct xime_lyric_word {
    const uint16_t* text;
    size_t text_length;
    int64_t start;    /* -1 if unknown */
    int64_t duration; /* -1 if unknown */
    int32_t char_start; /* position in the line's text */
    int32_t char_end;
} xime_lyric_word;

/* text may be NULL when length is 0. */
XIME_MEDIA_API xime_status XIME_CALL xime_lyrics_parse(const uint16_t* text, size_t length, xime_lyrics** out) XIME_NOEXCEPT;
XIME_MEDIA_API void XIME_CALL xime_lyrics_destroy(xime_lyrics* lyrics) XIME_NOEXCEPT;
/* *synced is 1 if the text had at least one [mm:ss] time. */
XIME_MEDIA_API xime_status XIME_CALL xime_lyrics_info(const xime_lyrics* lyrics, int32_t* synced, size_t* line_count) XIME_NOEXCEPT;
XIME_MEDIA_API xime_status XIME_CALL xime_lyrics_line(const xime_lyrics* lyrics, size_t line, xime_lyric_line* out) XIME_NOEXCEPT;
XIME_MEDIA_API xime_status XIME_CALL xime_lyrics_word(const xime_lyrics* lyrics, size_t line, size_t word,
                                                       xime_lyric_word* out) XIME_NOEXCEPT;

typedef struct xime_ttml_unit {
    const uint16_t* text;
    size_t text_length;
    int64_t start; /* -1 if untimed */
    int64_t end;
    int32_t background; /* background vocals */
} xime_ttml_unit;

typedef struct xime_ttml_line {
    int64_t start;
    int64_t end;
    const uint16_t* singer; /* NULL if absent */
    size_t singer_length;
    const uint16_t* section; /* NULL if absent */
    size_t section_length;
    const uint16_t* full_text;
    size_t full_text_length;
    size_t unit_count;
} xime_ttml_line;

/* Keeps the lines completed before any XML error. */
XIME_MEDIA_API xime_status XIME_CALL xime_ttml_parse(const uint16_t* xml, size_t length, xime_ttml** out) XIME_NOEXCEPT;
XIME_MEDIA_API void XIME_CALL xime_ttml_destroy(xime_ttml* ttml) XIME_NOEXCEPT;
XIME_MEDIA_API xime_status XIME_CALL xime_ttml_line_count(const xime_ttml* ttml, size_t* out) XIME_NOEXCEPT;
XIME_MEDIA_API xime_status XIME_CALL xime_ttml_get_line(const xime_ttml* ttml, size_t line, xime_ttml_line* out) XIME_NOEXCEPT;
XIME_MEDIA_API xime_status XIME_CALL xime_ttml_get_unit(const xime_ttml* ttml, size_t line, size_t unit,
                                                         xime_ttml_unit* out) XIME_NOEXCEPT;

#define XIME_LYRICS_PLAIN 0
#define XIME_LYRICS_LRC 1
#define XIME_LYRICS_ENHANCED_LRC 2

/* A line to be written out. */
typedef struct xime_ttml_source_line {
    int64_t start;
    const uint16_t* section; /* NULL if absent */
    size_t section_length;
    const xime_ttml_unit* units;
    size_t unit_count;
} xime_ttml_source_line;

typedef struct xime_text xime_text;

/* XIME_OK with *out NULL means there is nothing to write (no lines, or no word times for enhanced LRC). */
XIME_MEDIA_API xime_status XIME_CALL xime_ttml_format(const xime_ttml_source_line* lines, size_t line_count, int32_t format,
                                                       xime_text** out) XIME_NOEXCEPT;
XIME_MEDIA_API const uint16_t* XIME_CALL xime_text_data(const xime_text* text, size_t* length) XIME_NOEXCEPT;
XIME_MEDIA_API void XIME_CALL xime_text_destroy(xime_text* text) XIME_NOEXCEPT;

/*
 * Track matching (since 0.3). Text is UTF-16. The caller supplies each string as stored and lowercased with full
 * Unicode lowercasing in the root locale (Java toLowerCase(Locale.ROOT), .NET ToLowerInvariant is close but simple).
 */
typedef struct xime_track {
    int64_t id;
    const uint16_t* title;
    size_t title_length;
    const uint16_t* artist;
    size_t artist_length;
    const uint16_t* title_lower;
    size_t title_lower_length;
    const uint16_t* artist_lower;
    size_t artist_lower_length;
} xime_track;

/*
 * *index receives the candidate that is the same song as the target by title and artist, or -1. The target's id is
 * ignored. Candidates with id exclude_id are skipped when it is not negative.
 */
XIME_MEDIA_API xime_status XIME_CALL xime_find_best_track(const xime_track* target, int64_t exclude_id,
                                                           const xime_track* candidates, size_t count,
                                                           int64_t* index) XIME_NOEXCEPT;
/* Trims and collapses whitespace in an already lowercased string. */
XIME_MEDIA_API xime_status XIME_CALL xime_normalize_track_text(const uint16_t* lowercased, size_t length,
                                                                xime_text** out) XIME_NOEXCEPT;

/*
 * Swipe decisions for opening and closing a player (since 0.4). Pixels and milliseconds. The caller owns the motion
 * state; start it zeroed. NULL state is ignored (queries return 0).
 */
typedef struct xime_swipe_motion {
    float last_y;
    float turning_point;
    float segment_start;
    int32_t direction; /* 1 down, -1 up, 0 not yet moved */
    int64_t last_motion_time;
} xime_swipe_motion;

XIME_MEDIA_API void XIME_CALL xime_swipe_reset(xime_swipe_motion* motion, float y, int64_t time_ms) XIME_NOEXCEPT;
XIME_MEDIA_API void XIME_CALL xime_swipe_add(xime_swipe_motion* motion, float y, int64_t time_ms, float slop) XIME_NOEXCEPT;
/* 1 after 100 ms without movement. */
XIME_MEDIA_API int32_t XIME_CALL xime_swipe_stopped(const xime_swipe_motion* motion, int64_t now_ms) XIME_NOEXCEPT;
/* Direction of the last movement, or 0 if it was shorter than twice the slop. */
XIME_MEDIA_API int32_t XIME_CALL xime_swipe_release_direction(const xime_swipe_motion* motion, float slop) XIME_NOEXCEPT;
XIME_MEDIA_API int32_t XIME_CALL xime_swipe_can_start(float dx, float dy, float slop) XIME_NOEXCEPT;
/* 0 to 1. */
XIME_MEDIA_API float XIME_CALL xime_swipe_progress(float offset_y, float travel, int32_t started_collapsed) XIME_NOEXCEPT;
XIME_MEDIA_API int32_t XIME_CALL xime_swipe_should_commit(int32_t cancelled, float progress, float directed_velocity,
                                                           float horizontal_velocity, float minimum_velocity,
                                                           float distance, float slop) XIME_NOEXCEPT;

/*
 * Ranking and converting lyrics search results (since 0.5). "Lower" text is already lowercased (full Unicode, root
 * locale) by the caller. Results in *out are freed with xime_text_destroy.
 */
typedef struct xime_string {
    const uint16_t* data;
    size_t length;
} xime_string;

typedef struct xime_lyrics_song {
    xime_string title_lower;
    xime_string clean_title_lower;  /* xime_clean_song_title of the title, lowercased */
    xime_string artist_lower;
    xime_string clean_artist_lower; /* xime_clean_artist_name of the artist, lowercased */
    xime_string album_lower;
    int32_t duration_sec;           /* 0 or less if unknown */
} xime_lyrics_song;

XIME_MEDIA_API xime_status XIME_CALL xime_clean_song_title(const uint16_t* title, size_t length, xime_text** out) XIME_NOEXCEPT;
XIME_MEDIA_API xime_status XIME_CALL xime_clean_artist_name(const uint16_t* artist, size_t length, xime_text** out) XIME_NOEXCEPT;
XIME_MEDIA_API xime_status XIME_CALL xime_normalize_lyrics_text(const uint16_t* lowercased, size_t length,
                                                                 xime_text** out) XIME_NOEXCEPT;
XIME_MEDIA_API xime_status XIME_CALL xime_is_single_track(xime_string album_lower, xime_string title_lower,
                                                           int32_t* single) XIME_NOEXCEPT;
/* *score is 0 to 100, or -1 when the candidate is not the same song. */
XIME_MEDIA_API xime_status XIME_CALL xime_lyrics_match_score(const xime_lyrics_song* target,
                                                              const xime_lyrics_song* candidate, int32_t* score) XIME_NOEXCEPT;
XIME_MEDIA_API int32_t XIME_CALL xime_lrc_duration_reasonable(const uint16_t* lrc, size_t length,
                                                              int32_t duration_sec) XIME_NOEXCEPT;
XIME_MEDIA_API int32_t XIME_CALL xime_lrc_is_word_timed(const uint16_t* lrc, size_t length) XIME_NOEXCEPT;
/* How many opening QQ Music lines are credits; the lines are trimmed and lowercased. */
XIME_MEDIA_API int32_t XIME_CALL xime_qq_credit_lines(const xime_string* lines_lower, size_t count,
                                                      xime_string artists_lower) XIME_NOEXCEPT;
/* mm:ss.cc */
XIME_MEDIA_API xime_status XIME_CALL xime_format_lrc_time(double seconds, xime_text** out) XIME_NOEXCEPT;
/* OK with *out NULL when no line has word times; INVALID_ARGUMENT when a word time is too large to read. */
XIME_MEDIA_API xime_status XIME_CALL xime_netease_to_lrc(const uint16_t* klyric, size_t length, xime_text** out) XIME_NOEXCEPT;

/*
 * Lyrics inside an audio file: the first ID3v2 USLT frame, trimmed (since 0.6). `path` is UTF-8. OK with *out NULL when
 * the file cannot be read or holds none. Free *out with xime_text_destroy.
 */
XIME_MEDIA_API xime_status XIME_CALL xime_id3_lyrics(const char* path, size_t path_length, xime_text** out) XIME_NOEXCEPT;

/*
 * The playback engine (since 0.7). It decodes on its own thread; the caller pulls audio with xime_player_render and
 * sends it to a sound device. Control calls may come from any thread; render from one thread, and it never blocks.
 * Do not destroy a player while another thread uses it. Ids are chosen by the caller and reported back.
 */
typedef struct xime_player xime_player;

#define XIME_PLAYER_IDLE 0
#define XIME_PLAYER_PAUSED 1
#define XIME_PLAYER_PLAYING 2
#define XIME_PLAYER_ENDED 3

typedef struct xime_player_state {
    int32_t state;       /* XIME_PLAYER_* */
    int32_t reserved;
    uint64_t id;         /* the track being heard */
    int64_t position_ms;
    int64_t duration_ms; /* 0 when the file does not say */
    uint64_t underruns;  /* times render ran out of decoded audio while playing */
} xime_player_state;

/* sample_rate 0 plays every track at its own rate, reported by render. */
XIME_MEDIA_API xime_status XIME_CALL xime_player_create(uint32_t abi_version, uint32_t sample_rate, xime_player** out) XIME_NOEXCEPT;
XIME_MEDIA_API void XIME_CALL xime_player_destroy(xime_player* player) XIME_NOEXCEPT;
/*
 * `path` is UTF-8; on Android also "fd:<n>" (the descriptor is taken over) or a URL. XIME_ERROR_UNSUPPORTED, changing
 * nothing, when it cannot be decoded; set_next also returns it when nothing is loaded.
 */
XIME_MEDIA_API xime_status XIME_CALL xime_player_load(xime_player* player, const char* path, size_t length, uint64_t id) XIME_NOEXCEPT;
XIME_MEDIA_API xime_status XIME_CALL xime_player_set_next(xime_player* player, const char* path, size_t length, uint64_t id) XIME_NOEXCEPT;
XIME_MEDIA_API xime_status XIME_CALL xime_player_clear_next(xime_player* player) XIME_NOEXCEPT;
XIME_MEDIA_API xime_status XIME_CALL xime_player_play(xime_player* player) XIME_NOEXCEPT;
XIME_MEDIA_API xime_status XIME_CALL xime_player_pause(xime_player* player) XIME_NOEXCEPT;
XIME_MEDIA_API xime_status XIME_CALL xime_player_stop(xime_player* player) XIME_NOEXCEPT;
XIME_MEDIA_API xime_status XIME_CALL xime_player_seek(xime_player* player, int64_t position_ms) XIME_NOEXCEPT;
XIME_MEDIA_API xime_status XIME_CALL xime_player_set_fade(xime_player* player, int64_t milliseconds) XIME_NOEXCEPT;
XIME_MEDIA_API xime_status XIME_CALL xime_player_set_crossfade(xime_player* player, int64_t milliseconds) XIME_NOEXCEPT;
XIME_MEDIA_API xime_status XIME_CALL xime_player_crossfade_to_next(xime_player* player, int32_t* started) XIME_NOEXCEPT;
/* target is 0 to 2, the peak level aimed for. */
XIME_MEDIA_API xime_status XIME_CALL xime_player_set_normalization(xime_player* player, int32_t enabled, float target) XIME_NOEXCEPT;
/* level is 0 to 100. */
XIME_MEDIA_API xime_status XIME_CALL xime_player_set_resonance(xime_player* player, int32_t enabled, int32_t level) XIME_NOEXCEPT;
XIME_MEDIA_API xime_status XIME_CALL xime_player_snapshot(xime_player* player, xime_player_state* out) XIME_NOEXCEPT;
/*
 * Writes up to `frames` frames of interleaved stereo float, zero past the returned count, and their sample rate. It
 * returns fewer where the rate changes, and 0 while paused or when nothing is decoded.
 */
XIME_MEDIA_API size_t XIME_CALL xime_player_render(xime_player* player, float* out, size_t frames, uint32_t* sample_rate) XIME_NOEXCEPT;
/*
 * Since 0.8. Plays on the system's default sound output until stop_output or destroy; do not call render meanwhile.
 * `silent` discards the audio, for tests. Needs a player with a fixed sample rate. XIME_ERROR_BACKEND when no device
 * starts; XIME_ERROR_UNSUPPORTED on Android, where the app plays what render returns. `app_name` (UTF-8, may be NULL)
 * is what a system mixer shows.
 */
XIME_MEDIA_API xime_status XIME_CALL xime_player_start_output(xime_player* player, int32_t silent, const char* app_name) XIME_NOEXCEPT;
XIME_MEDIA_API xime_status XIME_CALL xime_player_stop_output(xime_player* player) XIME_NOEXCEPT;
/* Since 0.9. A gain of 0 to 8; above 1 amplifies and clips at full scale. */
XIME_MEDIA_API xime_status XIME_CALL xime_player_set_volume(xime_player* player, float volume) XIME_NOEXCEPT;

/*
 * Since 0.9. The playback rules over a player: next, previous, shuffle, repeat and the song change that fades the old
 * song out and then the new one in. See XIME/Media/Transport.hpp. The caller keeps the list of tracks and names them by
 * position; when tick sets `load` (otherwise -1) it loads that track into the player and calls loaded. `now_ms` is any
 * steady clock. Calls on one transport, and that loading, must not overlap. Destroy it before its player.
 */
typedef struct xime_transport xime_transport;

typedef struct xime_transport_state {
    int32_t index;        /* the current track, -1 if none */
    int32_t playing;      /* 1 from starting a song until pause, stop or the end */
    uint32_t serial;      /* goes up with every change of song */
    float fade_progress;  /* of the new song's fade in, 0 to 1; -1 when none */
    int64_t half_fade_ms;
} xime_transport_state;

XIME_MEDIA_API xime_status XIME_CALL xime_transport_create(xime_player* player, uint64_t seed, xime_transport** out) XIME_NOEXCEPT;
XIME_MEDIA_API void XIME_CALL xime_transport_destroy(xime_transport* transport) XIME_NOEXCEPT;
/* The whole crossfade: half fading out, half fading in. */
XIME_MEDIA_API xime_status XIME_CALL xime_transport_set_crossfade(xime_transport* transport, int64_t milliseconds) XIME_NOEXCEPT;
XIME_MEDIA_API xime_status XIME_CALL xime_transport_set_modes(xime_transport* transport, int32_t shuffle, int32_t repeat) XIME_NOEXCEPT;
XIME_MEDIA_API xime_status XIME_CALL xime_transport_reset(xime_transport* transport, int32_t index) XIME_NOEXCEPT;
XIME_MEDIA_API xime_status XIME_CALL xime_transport_cue(xime_transport* transport, int32_t index) XIME_NOEXCEPT;
XIME_MEDIA_API xime_status XIME_CALL xime_transport_change(xime_transport* transport, int32_t count, int32_t index, int64_t now_ms) XIME_NOEXCEPT;
XIME_MEDIA_API xime_status XIME_CALL xime_transport_next(xime_transport* transport, int32_t count, int32_t manual, int64_t now_ms) XIME_NOEXCEPT;
XIME_MEDIA_API xime_status XIME_CALL xime_transport_previous(xime_transport* transport, int32_t count, int64_t now_ms) XIME_NOEXCEPT;
XIME_MEDIA_API xime_status XIME_CALL xime_transport_pause(xime_transport* transport) XIME_NOEXCEPT;
XIME_MEDIA_API xime_status XIME_CALL xime_transport_resume(xime_transport* transport, int64_t now_ms) XIME_NOEXCEPT;
XIME_MEDIA_API xime_status XIME_CALL xime_transport_stop(xime_transport* transport) XIME_NOEXCEPT;
XIME_MEDIA_API xime_status XIME_CALL xime_transport_tick(xime_transport* transport, int32_t count, int64_t now_ms, int32_t* load) XIME_NOEXCEPT;
XIME_MEDIA_API xime_status XIME_CALL xime_transport_loaded(xime_transport* transport, int32_t ok, int64_t now_ms) XIME_NOEXCEPT;
XIME_MEDIA_API xime_status XIME_CALL xime_transport_snapshot(xime_transport* transport, int64_t now_ms, xime_transport_state* out) XIME_NOEXCEPT;

#ifdef __cplusplus
}
#endif
#endif
