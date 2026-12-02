/* The media C ABI from a C consumer: argument checks and the basic queue behaviour (parity is tested from Java). */
#include <string.h>
#include <XIME/xime_media.h>

#include <stdio.h>

static int failures = 0;
#define CHECK(x) do { if (!(x)) { printf("FAIL line %d: %s\n", __LINE__, #x); ++failures; } } while (0)

/* Lyrics through the C ABI: argument checks and one document of each kind (parity is tested from Java). */
static void lyrics(void) {
    static const uint16_t lrc[] = u"[00:01.00]one two\n[00:03.00]three";
    xime_lyrics* parsed = NULL;
    xime_lyric_line line;
    xime_lyric_word word;
    int32_t synced = 0;
    size_t lines = 0;
    CHECK(xime_lyrics_parse(NULL, 3, &parsed) == XIME_ERROR_INVALID_ARGUMENT && parsed == NULL);
    CHECK(xime_lyrics_parse(lrc, sizeof(lrc) / 2 - 1, &parsed) == XIME_OK);
    CHECK(xime_lyrics_info(parsed, &synced, &lines) == XIME_OK && synced == 1 && lines == 2);
    CHECK(xime_lyrics_line(parsed, 0, &line) == XIME_OK && line.time == 1000 && line.duration == 2000 && line.word_count == 2);
    CHECK(xime_lyrics_word(parsed, 0, 0, &word) == XIME_OK && word.char_start == 0 && word.char_end == 3);
    CHECK(xime_lyrics_line(parsed, 2, &line) == XIME_ERROR_INVALID_ARGUMENT);
    CHECK(xime_lyrics_word(parsed, 0, 2, &word) == XIME_ERROR_INVALID_ARGUMENT);
    xime_lyrics_destroy(parsed);
    xime_lyrics_destroy(NULL);

    static const uint16_t credits[] = u"[00:00.00]作词 : A\n[00:00.50]Produced by: B\n[00:01.00]he said: go";
    CHECK(xime_lyrics_parse(credits, sizeof(credits) / 2 - 1, &parsed) == XIME_OK);
    CHECK(xime_lyrics_info(parsed, &synced, &lines) == XIME_OK && lines == 1);
    xime_lyrics_destroy(parsed);

    static const uint16_t xml[] = u"<tt><body><p begin='1s' end='2s'><span begin='1s' end='2s'>hi</span></p></body></tt>";
    xime_ttml* ttml = NULL;
    xime_ttml_line timed;
    xime_ttml_unit unit;
    CHECK(xime_ttml_parse(xml, sizeof(xml) / 2 - 1, &ttml) == XIME_OK);
    CHECK(xime_ttml_line_count(ttml, &lines) == XIME_OK && lines == 1);
    CHECK(xime_ttml_get_line(ttml, 0, &timed) == XIME_OK && timed.start == 1000 && timed.singer == NULL && timed.unit_count == 1);
    CHECK(xime_ttml_get_unit(ttml, 0, 0, &unit) == XIME_OK && unit.text_length == 2 && unit.end == 2000);
    CHECK(xime_ttml_get_unit(ttml, 0, 1, &unit) == XIME_ERROR_INVALID_ARGUMENT);

    xime_ttml_source_line const source = {1000, NULL, 0, &unit, 1};
    xime_text* text = NULL;
    size_t length = 0;
    CHECK(xime_ttml_format(&source, 1, XIME_LYRICS_LRC, &text) == XIME_OK && text != NULL);
    CHECK(xime_text_data(text, &length) != NULL && length == 13); /* [00:01.000]hi, final newline trimmed */
    xime_text_destroy(text);
    CHECK(xime_ttml_format(&source, 1, 9, &text) == XIME_ERROR_INVALID_ARGUMENT && text == NULL);
    CHECK(xime_ttml_format(NULL, 0, XIME_LYRICS_PLAIN, &text) == XIME_OK && text == NULL);
    xime_ttml_destroy(ttml);
    xime_text_destroy(NULL);
}

static void matching(void) {
    static const uint16_t song[] = u"song (official video)", artist[] = u"a, b", other[] = u"b", bare[] = u"song";
    xime_track const target = {0, bare, 4, other, 1, bare, 4, other, 1};
    xime_track candidates[1] = {{7, song, 21, artist, 4, song, 21, artist, 4}};
    int64_t index = 5;
    CHECK(xime_find_best_track(&target, -1, candidates, 1, &index) == XIME_OK && index == 0);
    CHECK(xime_find_best_track(&target, 7, candidates, 1, &index) == XIME_OK && index == -1);
    CHECK(xime_find_best_track(&target, -1, NULL, 0, &index) == XIME_OK && index == -1);
    CHECK(xime_find_best_track(&target, -1, NULL, 1, &index) == XIME_ERROR_INVALID_ARGUMENT);
    candidates[0].title = NULL;
    CHECK(xime_find_best_track(&target, -1, candidates, 1, &index) == XIME_ERROR_INVALID_ARGUMENT);
    xime_text* text = NULL;
    size_t length = 0;
    static const uint16_t spaced[] = u"  a \t b ";
    CHECK(xime_normalize_track_text(spaced, 8, &text) == XIME_OK && xime_text_data(text, &length) && length == 3);
    xime_text_destroy(text);
}

static void swiping(void) {
    xime_swipe_motion m = {0, 0, 0, 0, 0};
    xime_swipe_reset(&m, 100.0f, 1000);
    xime_swipe_add(&m, 60.0f, 1010, 8.0f);
    CHECK(m.direction == -1 && xime_swipe_release_direction(&m, 8.0f) == -1);
    CHECK(!xime_swipe_stopped(&m, 1050) && xime_swipe_stopped(&m, 1110));
    CHECK(xime_swipe_can_start(0, 20, 8) && !xime_swipe_can_start(20, 20, 8));
    CHECK(xime_swipe_progress(-50, 100, 1) == 0.5f);
    CHECK(xime_swipe_should_commit(0, 0.6f, 0, 0, 100, 40, 8) && !xime_swipe_should_commit(1, 0.9f, 0, 0, 100, 40, 8));
    xime_swipe_add(NULL, 1, 1, 1);
    CHECK(xime_swipe_release_direction(NULL, 1) == 0);
}

static void ranking(void) {
    static const uint16_t title[] = {'s', 'o', 'n', 'g'}, tagged[] = {'S', 'o', ' ', '(', 'H', 'D', ')'};
    static const uint16_t timed[] = {'<', '0', ':', '1', '.', '5', '>'};
    xime_text* text = NULL;
    size_t length = 0;
    CHECK(xime_clean_song_title(tagged, 7, &text) == XIME_OK);
    CHECK(xime_text_data(text, &length) != NULL && length == 2);
    xime_text_destroy(text);
    xime_lyrics_song song = {{title, 4}, {title, 4}, {title, 4}, {title, 4}, {NULL, 0}, 100};
    int32_t score = 0;
    CHECK(xime_lyrics_match_score(&song, &song, &score) == XIME_OK && score == 100);
    CHECK(xime_lyrics_match_score(&song, NULL, &score) == XIME_ERROR_INVALID_ARGUMENT);
    CHECK(xime_lrc_is_word_timed(timed, 7) && !xime_lrc_is_word_timed(title, 4));
    CHECK(xime_lrc_duration_reasonable(title, 4, 100));
    text = NULL;
    CHECK(xime_netease_to_lrc(title, 4, &text) == XIME_OK && text == NULL);
    static const uint16_t yrc[] = {'[', '0', ',', '9', ']', '(', '0', ',', '9', ',', '0', ')', 'a'};
    CHECK(xime_netease_to_lrc(yrc, 13, &text) == XIME_OK && text != NULL);
    xime_text_destroy(text);
    text = NULL;
    CHECK(xime_format_lrc_time(61.5, &text) == XIME_OK && xime_text_data(text, &length)[1] == '1' && length == 8);
    xime_text_destroy(text);
}

static void embedded(void) {
    const char* path = "xime_id3_test.mp3";
    static const unsigned char file[] = {'I', 'D', '3', 3, 0, 0, 0, 0, 0, 17,
                                         'U', 'S', 'L', 'T', 0, 0, 0, 7, 0, 0,
                                         0, 'e', 'n', 'g', 0, 'l', 'a'};
    FILE* out = fopen(path, "wb");
    CHECK(out != NULL);
    if (!out) return;
    fwrite(file, 1, sizeof file, out);
    fclose(out);
    xime_text* text = NULL;
    size_t length = 0;
    CHECK(xime_id3_lyrics(path, strlen(path), &text) == XIME_OK && text != NULL);
    CHECK(xime_text_data(text, &length)[0] == 'l' && length == 2);
    xime_text_destroy(text);
    remove(path);
    text = NULL;
    CHECK(xime_id3_lyrics(path, strlen(path), &text) == XIME_OK && text == NULL);
    CHECK(xime_id3_lyrics(NULL, 0, &text) == XIME_ERROR_INVALID_ARGUMENT);
}

/* UTF-16 lyrics after each kind of description (frame body: encoding, "eng", description, text). */
static void embedded_utf16(const unsigned char* body, size_t size, const char* expected) {
    const char* path = "xime_id3_utf16.mp3";
    unsigned char head[20] = {'I', 'D', '3', 3, 0, 0, 0, 0, 0, 0, 'U', 'S', 'L', 'T', 0, 0, 0, 0, 0, 0};
    head[9] = (unsigned char)(size + 10);
    head[17] = (unsigned char)size;
    FILE* out = fopen(path, "wb");
    CHECK(out != NULL);
    if (!out) return;
    fwrite(head, 1, sizeof head, out);
    fwrite(body, 1, size, out);
    fclose(out);
    xime_text* text = NULL;
    size_t length = 0;
    CHECK(xime_id3_lyrics(path, strlen(path), &text) == XIME_OK);
    if (!expected) {
        CHECK(text == NULL);
    } else {
        CHECK(text != NULL);
        const uint16_t* data = text ? xime_text_data(text, &length) : NULL;
        CHECK(length == strlen(expected));
        for (size_t i = 0; data && i < length && i < strlen(expected); ++i) CHECK(data[i] == (unsigned char)expected[i]);
    }
    xime_text_destroy(text);
    remove(path);
}

#define UTF16_CASE(expected, ...)                                \
    do {                                                         \
        static const unsigned char body[] = {__VA_ARGS__};       \
        embedded_utf16(body, sizeof body, expected);             \
    } while (0)

static void embedded_descriptions(void) {
    /* little endian with a description "ab" */
    UTF16_CASE("hi", 1, 'e', 'n', 'g', 0xFF, 0xFE, 'a', 0, 'b', 0, 0, 0, 0xFF, 0xFE, 'h', 0, 'i', 0);
    /* big endian without a byte order mark, description "ab" */
    UTF16_CASE("hi", 2, 'e', 'n', 'g', 0, 'a', 0, 'b', 0, 0, 0, 'h', 0, 'i');
    /* empty description, properly ended, with and without its own mark */
    UTF16_CASE("hi", 1, 'e', 'n', 'g', 0, 0, 0xFF, 0xFE, 'h', 0, 'i', 0);
    UTF16_CASE("hi", 1, 'e', 'n', 'g', 0xFF, 0xFE, 0, 0, 0xFF, 0xFE, 'h', 0, 'i', 0);
    /* empty description ended by a single zero */
    UTF16_CASE("hi", 1, 'e', 'n', 'g', 0, 0xFF, 0xFE, 'h', 0, 'i', 0);
    /* a description that never ends */
    UTF16_CASE(NULL, 1, 'e', 'n', 'g', 0xFF, 0xFE, 'a', 0, 'b', 0);
}

static void test_player(void) {
    xime_player* player = NULL;
    xime_player_state state;
    float audio[256 * 2];
    uint32_t rate = 0;
    int32_t started = 1;
    CHECK(xime_player_create(XIME_MEDIA_ABI_VERSION, 1, &player) == XIME_ERROR_INVALID_ARGUMENT && player == NULL);
    CHECK(xime_player_create(XIME_MEDIA_ABI_VERSION, 0, &player) == XIME_OK && player != NULL);
    CHECK(xime_player_load(player, "no such file", 12, 1) == XIME_ERROR_UNSUPPORTED);
    CHECK(xime_player_load(player, NULL, 0, 1) == XIME_ERROR_INVALID_ARGUMENT);
    CHECK(xime_player_set_next(NULL, "x", 1, 2) == XIME_ERROR_INVALID_ARGUMENT);
    CHECK(xime_player_play(player) == XIME_OK && xime_player_seek(player, 5) == XIME_OK);
    CHECK(xime_player_set_fade(player, 10) == XIME_OK && xime_player_set_crossfade(player, 10) == XIME_OK);
    CHECK(xime_player_set_normalization(player, 1, 0.8f) == XIME_OK && xime_player_set_resonance(player, 1, 50) == XIME_OK);
    CHECK(xime_player_crossfade_to_next(player, &started) == XIME_OK && started == 0);
    CHECK(xime_player_snapshot(player, &state) == XIME_OK && state.state == XIME_PLAYER_IDLE);
    CHECK(xime_player_render(player, audio, 256, &rate) == 0 && audio[0] == 0.0f);
    CHECK(xime_player_pause(player) == XIME_OK && xime_player_clear_next(player) == XIME_OK && xime_player_stop(player) == XIME_OK);
    xime_player_destroy(player);
    xime_player_destroy(NULL);
}

int main(void) {
    test_player();
    xime_queue* q = NULL;
    CHECK(xime_media_abi_version() == XIME_MEDIA_ABI_VERSION);
    CHECK(xime_queue_create(1u << 16, 1, &q) == XIME_ERROR_ABI_MISMATCH && q == NULL);
    CHECK(xime_queue_create(XIME_MEDIA_ABI_VERSION, 1, NULL) == XIME_ERROR_INVALID_ARGUMENT);
    CHECK(xime_queue_create(XIME_MEDIA_ABI_VERSION, 1, &q) == XIME_OK && q != NULL);

    uint64_t item = 99, items[4] = {0};
    size_t count = 99;
    int32_t index = 99;
    CHECK(xime_queue_current_index(q, &index) == XIME_OK && index == -1);
    CHECK(xime_queue_next(q, &item) == XIME_OK && item == 0);
    CHECK(xime_queue_set_items(q, NULL, 2) == XIME_ERROR_INVALID_ARGUMENT);
    uint64_t const list[] = {10, 20, 30};
    CHECK(xime_queue_set_items(q, list, 3) == XIME_OK);
    CHECK(xime_queue_current(q, &item) == XIME_OK && item == 10);
    CHECK(xime_queue_next(q, &item) == XIME_OK && item == 20);
    CHECK(xime_queue_peek_next(q, &item) == XIME_OK && item == 30);
    CHECK(xime_queue_set_repeat(q, 7) == XIME_ERROR_INVALID_ARGUMENT);
    CHECK(xime_queue_set_repeat(q, XIME_REPEAT_ALL) == XIME_OK);
    CHECK(xime_queue_next(q, &item) == XIME_OK && item == 30);
    CHECK(xime_queue_next(q, &item) == XIME_OK && item == 10);
    CHECK(xime_queue_previous(q, &item) == XIME_OK && item == 30);
    CHECK(xime_queue_peek_previous(q, &item) == XIME_OK && item == 20);
    CHECK(xime_queue_move(q, 0, 2) == XIME_OK && xime_queue_remove(q, 5) == XIME_ERROR_INVALID_ARGUMENT);
    CHECK(xime_queue_items(q, NULL, 0, &count) == XIME_OK && count == 3);
    CHECK(xime_queue_items(q, items, 4, &count) == XIME_OK && items[0] == 20 && items[2] == 10);
    items[0] = 7;
    CHECK(xime_queue_items(q, items, 1, &count) == XIME_OK && count == 3 && items[0] == 7);
    CHECK(xime_queue_remove(q, 0) == XIME_OK && xime_queue_items(q, items, 4, &count) == XIME_OK && count == 2);
    CHECK(xime_queue_set_shuffle(q, 1, 1) == XIME_OK && xime_queue_items(q, items, 4, &count) == XIME_OK && count == 3);
    CHECK(xime_queue_set_items(q, NULL, 0) == XIME_OK && xime_queue_current_index(q, &index) == XIME_OK && index == -1);
    CHECK(xime_queue_next(NULL, &item) == XIME_ERROR_INVALID_ARGUMENT && item == 0);
    CHECK(xime_queue_current(q, NULL) == XIME_ERROR_INVALID_ARGUMENT);
    xime_queue_destroy(q);
    xime_queue_destroy(NULL);
    lyrics();
    matching();
    swiping();
    ranking();
    embedded();
    embedded_descriptions();
    printf("%d failure(s)\n", failures);
    return failures == 0 ? 0 : 1;
}
