#include <XIME/xime_media.h>

#include <XIME/Media/Id3.hpp>
#include <XIME/Media/LyricsSearch.hpp>
#include <algorithm>
#include <XIME/Media/Lyrics.hpp>
#include <XIME/Media/TrackMatch.hpp>
#include <XIME/Media/Ttml.hpp>

#include <new>

using namespace XIME::Media;

struct xime_lyrics {
    Lyrics value;
};
struct xime_ttml {
    std::vector<TtmlLine> lines;
};
struct xime_text {
    std::u16string value;
};

namespace LyricsSearch = XIME::Media::LyricsSearch;

namespace {

    template <class F>
    xime_status guarded(F&& body) noexcept {
        try {
            return body();
        } catch (std::bad_alloc const&) {
            return XIME_ERROR_OUT_OF_MEMORY;
        } catch (...) {
            return XIME_ERROR_BACKEND;
        }
    }

    // uint16_t and char16_t have the same representation.
    std::u16string_view view(const uint16_t* text, size_t length) {
        return length ? std::u16string_view(reinterpret_cast<const char16_t*>(text), length) : std::u16string_view{};
    }
    const uint16_t* data(std::u16string const& s) { return reinterpret_cast<const uint16_t*>(s.data()); }

} // namespace

extern "C" {

xime_status XIME_CALL xime_lyrics_parse(const uint16_t* text, size_t length, xime_lyrics** out) noexcept {
    if (!out) return XIME_ERROR_INVALID_ARGUMENT;
    *out = nullptr;
    if (!text && length) return XIME_ERROR_INVALID_ARGUMENT;
    return guarded([&] {
        *out = new xime_lyrics{parseLrc(view(text, length))};
        return XIME_OK;
    });
}

void XIME_CALL xime_lyrics_destroy(xime_lyrics* lyrics) noexcept { delete lyrics; }

xime_status XIME_CALL xime_lyrics_info(const xime_lyrics* lyrics, int32_t* synced, size_t* line_count) noexcept {
    if (!lyrics || !synced || !line_count) return XIME_ERROR_INVALID_ARGUMENT;
    *synced = lyrics->value.synced;
    *line_count = lyrics->value.lines.size();
    return XIME_OK;
}

xime_status XIME_CALL xime_lyrics_line(const xime_lyrics* lyrics, size_t line, xime_lyric_line* out) noexcept {
    if (!lyrics || !out || line >= lyrics->value.lines.size()) return XIME_ERROR_INVALID_ARGUMENT;
    LyricLine const& l = lyrics->value.lines[line];
    *out = {l.time, l.duration, data(l.text), l.text.size(), l.words.size()};
    return XIME_OK;
}

xime_status XIME_CALL xime_lyrics_word(const xime_lyrics* lyrics, size_t line, size_t word, xime_lyric_word* out) noexcept {
    if (!lyrics || !out || line >= lyrics->value.lines.size() || word >= lyrics->value.lines[line].words.size())
        return XIME_ERROR_INVALID_ARGUMENT;
    LyricWord const& w = lyrics->value.lines[line].words[word];
    *out = {data(w.text), w.text.size(), w.start, w.duration, w.charStart, w.charEnd};
    return XIME_OK;
}

xime_status XIME_CALL xime_ttml_parse(const uint16_t* xml, size_t length, xime_ttml** out) noexcept {
    if (!out) return XIME_ERROR_INVALID_ARGUMENT;
    *out = nullptr;
    if (!xml && length) return XIME_ERROR_INVALID_ARGUMENT;
    return guarded([&] {
        *out = new xime_ttml{parseTtml(view(xml, length))};
        return XIME_OK;
    });
}

void XIME_CALL xime_ttml_destroy(xime_ttml* ttml) noexcept { delete ttml; }

xime_status XIME_CALL xime_ttml_line_count(const xime_ttml* ttml, size_t* out) noexcept {
    if (!ttml || !out) return XIME_ERROR_INVALID_ARGUMENT;
    *out = ttml->lines.size();
    return XIME_OK;
}

xime_status XIME_CALL xime_ttml_get_line(const xime_ttml* ttml, size_t line, xime_ttml_line* out) noexcept {
    if (!ttml || !out || line >= ttml->lines.size()) return XIME_ERROR_INVALID_ARGUMENT;
    TtmlLine const& l = ttml->lines[line];
    *out = {l.start, l.end,
            l.singer ? data(*l.singer) : nullptr, l.singer ? l.singer->size() : 0,
            l.section ? data(*l.section) : nullptr, l.section ? l.section->size() : 0,
            data(l.fullText), l.fullText.size(), l.units.size()};
    return XIME_OK;
}

xime_status XIME_CALL xime_ttml_get_unit(const xime_ttml* ttml, size_t line, size_t unit, xime_ttml_unit* out) noexcept {
    if (!ttml || !out || line >= ttml->lines.size() || unit >= ttml->lines[line].units.size())
        return XIME_ERROR_INVALID_ARGUMENT;
    TtmlUnit const& u = ttml->lines[line].units[unit];
    *out = {data(u.text), u.text.size(), u.start, u.end, u.background};
    return XIME_OK;
}

xime_status XIME_CALL xime_ttml_format(const xime_ttml_source_line* lines, size_t line_count, int32_t format,
                                       xime_text** out) noexcept {
    if (!out) return XIME_ERROR_INVALID_ARGUMENT;
    *out = nullptr;
    if ((!lines && line_count) || format < XIME_LYRICS_PLAIN || format > XIME_LYRICS_ENHANCED_LRC)
        return XIME_ERROR_INVALID_ARGUMENT;
    for (size_t i = 0; i < line_count; ++i) {
        if (!lines[i].units && lines[i].unit_count) return XIME_ERROR_INVALID_ARGUMENT;
        for (size_t j = 0; j < lines[i].unit_count; ++j)
            if (!lines[i].units[j].text && lines[i].units[j].text_length) return XIME_ERROR_INVALID_ARGUMENT;
    }
    return guarded([&] {
        std::vector<TtmlLine> source(line_count);
        for (size_t i = 0; i < line_count; ++i) {
            xime_ttml_source_line const& in = lines[i];
            source[i].start = in.start;
            if (in.section) source[i].section = std::u16string(view(in.section, in.section_length));
            for (size_t j = 0; j < in.unit_count; ++j) {
                xime_ttml_unit const& u = in.units[j];
                source[i].units.push_back({std::u16string(view(u.text, u.text_length)), u.start, u.end, u.background != 0});
            }
        }
        auto text = formatTtml(source, static_cast<LyricsFormat>(format));
        if (text) *out = new xime_text{std::move(*text)};
        return XIME_OK;
    });
}

const uint16_t* XIME_CALL xime_text_data(const xime_text* text, size_t* length) noexcept {
    if (length) *length = text ? text->value.size() : 0;
    return text ? data(text->value) : nullptr;
}

void XIME_CALL xime_text_destroy(xime_text* text) noexcept { delete text; }

xime_status XIME_CALL xime_find_best_track(const xime_track* target, int64_t exclude_id, const xime_track* candidates,
                                           size_t count, int64_t* index) noexcept {
    if (!index) return XIME_ERROR_INVALID_ARGUMENT;
    *index = -1;
    if (!target || (!candidates && count)) return XIME_ERROR_INVALID_ARGUMENT;
    auto valid = [](xime_track const& t) {
        return (t.title || !t.title_length) && (t.artist || !t.artist_length) && (t.title_lower || !t.title_lower_length)
               && (t.artist_lower || !t.artist_lower_length);
    };
    if (!valid(*target)) return XIME_ERROR_INVALID_ARGUMENT;
    for (size_t i = 0; i < count; ++i)
        if (!valid(candidates[i])) return XIME_ERROR_INVALID_ARGUMENT;
    return guarded([&] {
        auto text = [](xime_track const& t) {
            return TrackText{t.id, view(t.title, t.title_length), view(t.artist, t.artist_length),
                             view(t.title_lower, t.title_lower_length), view(t.artist_lower, t.artist_lower_length)};
        };
        std::vector<TrackText> list;
        list.reserve(count);
        for (size_t i = 0; i < count; ++i) list.push_back(text(candidates[i]));
        *index = findBestTrack(text(*target), exclude_id, list);
        return XIME_OK;
    });
}

xime_status XIME_CALL xime_normalize_track_text(const uint16_t* lowercased, size_t length, xime_text** out) noexcept {
    if (!out) return XIME_ERROR_INVALID_ARGUMENT;
    *out = nullptr;
    if (!lowercased && length) return XIME_ERROR_INVALID_ARGUMENT;
    return guarded([&] {
        *out = new xime_text{normalizeTrackText(view(lowercased, length))};
        return XIME_OK;
    });
}

xime_status XIME_CALL xime_clean_song_title(const uint16_t* text, size_t length, xime_text** out) noexcept {
    if (!out || (!text && length)) return XIME_ERROR_INVALID_ARGUMENT;
    *out = nullptr;
    return guarded([&] {
        *out = new xime_text{LyricsSearch::cleanSongTitle(view(text, length))};
        return XIME_OK;
    });
}

xime_status XIME_CALL xime_clean_artist_name(const uint16_t* text, size_t length, xime_text** out) noexcept {
    if (!out || (!text && length)) return XIME_ERROR_INVALID_ARGUMENT;
    *out = nullptr;
    return guarded([&] {
        *out = new xime_text{LyricsSearch::cleanArtistName(view(text, length))};
        return XIME_OK;
    });
}

xime_status XIME_CALL xime_normalize_lyrics_text(const uint16_t* text, size_t length, xime_text** out) noexcept {
    if (!out || (!text && length)) return XIME_ERROR_INVALID_ARGUMENT;
    *out = nullptr;
    return guarded([&] {
        *out = new xime_text{LyricsSearch::normalize(view(text, length))};
        return XIME_OK;
    });
}

xime_status XIME_CALL xime_is_single_track(xime_string album, xime_string title, int32_t* single) noexcept {
    if (!single) return XIME_ERROR_INVALID_ARGUMENT;
    return guarded([&] {
        *single = LyricsSearch::isSingleTrack(view(album.data, album.length), view(title.data, title.length));
        return XIME_OK;
    });
}

xime_status XIME_CALL xime_lyrics_match_score(const xime_lyrics_song* target, const xime_lyrics_song* candidate,
                                              int32_t* score) noexcept {
    if (!target || !candidate || !score) return XIME_ERROR_INVALID_ARGUMENT;
    auto const song = [](xime_lyrics_song const& s) {
        auto const text = [](xime_string const& v) { return view(v.data, v.length); };
        return LyricsSearch::Song{text(s.title_lower), text(s.clean_title_lower), text(s.artist_lower),
                                  text(s.clean_artist_lower), text(s.album_lower), s.duration_sec};
    };
    return guarded([&] {
        *score = LyricsSearch::matchScore(song(*target), song(*candidate));
        return XIME_OK;
    });
}

int32_t XIME_CALL xime_lrc_duration_reasonable(const uint16_t* lrc, size_t length, int32_t duration_sec) noexcept {
    return LyricsSearch::durationReasonable(view(lrc, length), duration_sec);
}

int32_t XIME_CALL xime_lrc_is_word_timed(const uint16_t* lrc, size_t length) noexcept {
    return LyricsSearch::isWordTimed(view(lrc, length));
}

int32_t XIME_CALL xime_qq_credit_lines(const xime_string* lines, size_t count, xime_string artists) noexcept {
    std::u16string_view texts[25];
    size_t const used = lines ? std::min<size_t>(count, 25) : 0;
    for (size_t i = 0; i < used; ++i) texts[i] = view(lines[i].data, lines[i].length);
    return LyricsSearch::qqCreditLines({texts, used}, view(artists.data, artists.length));
}

xime_status XIME_CALL xime_format_lrc_time(double seconds, xime_text** out) noexcept {
    if (!out) return XIME_ERROR_INVALID_ARGUMENT;
    *out = nullptr;
    return guarded([&] {
        *out = new xime_text{LyricsSearch::formatTime(seconds)};
        return XIME_OK;
    });
}

xime_status XIME_CALL xime_netease_to_lrc(const uint16_t* klyric, size_t length, xime_text** out) noexcept {
    if (!out || (!klyric && length)) return XIME_ERROR_INVALID_ARGUMENT;
    *out = nullptr;
    return guarded([&] {
        auto lrc = LyricsSearch::neteaseToLrc(view(klyric, length));
        if (!lrc) return XIME_ERROR_INVALID_ARGUMENT;
        if (!lrc->empty()) *out = new xime_text{std::move(*lrc)};
        return XIME_OK;
    });
}

xime_status XIME_CALL xime_id3_lyrics(const char* path, size_t path_length, xime_text** out) noexcept {
    if (!out || !path) return XIME_ERROR_INVALID_ARGUMENT;
    *out = nullptr;
    return guarded([&] {
        auto text = XIME::Media::Id3::lyrics({path, path_length});
        if (text) *out = new xime_text{std::move(*text)};
        return XIME_OK;
    });
}

}  // extern "C"
