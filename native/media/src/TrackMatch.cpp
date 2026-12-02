#include <XIME/Media/TrackMatch.hpp>

#include "JavaText.hpp"
#include "WordTables.hpp"

#include <algorithm>
#include <iterator>
#include <vector>

namespace XIME::Media {

    namespace JavaText = XIME::Utilities::JavaText;

    namespace {

        template <std::size_t N>
        bool contains(JavaText::Range const (&ranges)[N], char32_t c) {
            auto const* after = std::upper_bound(std::begin(ranges), std::end(ranges), c,
                                                 [](char32_t v, JavaText::Range const& r) { return v < r.first; });
            return after != std::begin(ranges) && c <= (after - 1)->last;
        }

        // \b as Android's regular expressions see it.
        bool boundary(std::u16string_view s, size_t at) {
            bool word = false;
            if (at < s.size()) {
                size_t units = 0;
                char32_t const c = JavaText::codePoint(s, at, units);
                if (contains(JavaText::kTransparentRanges, c)) return false;
                word = contains(JavaText::kWordRanges, c);
            }
            bool previous = false;
            while (at > 0) {
                --at;
                if (at > 0 && s[at] >= 0xDC00 && s[at] <= 0xDFFF && s[at - 1] >= 0xD800 && s[at - 1] <= 0xDBFF) --at;
                size_t units = 0;
                char32_t const c = JavaText::codePoint(s, at, units);
                if (contains(JavaText::kTransparentRanges, c)) continue;
                previous = contains(JavaText::kWordRanges, c);
                break;
            }
            return word != previous;
        }

        // Case folding as far as the ASCII keywords can notice it, ligatures included.
        std::u16string fold(std::u16string_view s) {
            std::u16string out;
            for (char16_t c : s) {
                switch (c) {
                    case 0x17F: out += u's'; break;
                    case 0xFB00: out += u"ff"; break;
                    case 0xFB01: out += u"fi"; break;
                    case 0xFB02: out += u"fl"; break;
                    case 0xFB03: out += u"ffi"; break;
                    case 0xFB04: out += u"ffl"; break;
                    case 0xFB05:
                    case 0xFB06: out += u"st"; break;
                    default: out += c >= u'A' && c <= u'Z' ? static_cast<char16_t>(c + 32) : c;
                }
            }
            return out;
        }

        bool keywordAt(std::u16string_view s, size_t at, std::u16string_view keyword) {
            if (s.size() - at < keyword.size()) return false;
            for (size_t i = 0; i < keyword.size(); ++i) {
                char16_t const c = s[at + i];
                char16_t const k = keyword[i];
                if (c != k && !(c >= u'A' && c <= u'Z' && c + 32 == k) && !(k == u's' && c == 0x17F)) return false;
            }
            return true;
        }

        size_t skipSpaces(std::u16string_view s, size_t at) {
            while (at < s.size() && JavaText::isSpace(s[at])) ++at;
            return at;
        }

        // Equal ignoring case, as String.equalsIgnoreCase for an ASCII word.
        bool is(std::u16string_view s, std::u16string_view word) {
            if (s.size() != word.size()) return false;
            for (size_t i = 0; i < s.size(); ++i) {
                char16_t c = s[i];
                if (c == 0x212A) c = u'k';
                else if (c == 0x130 || c == 0x131) c = u'i';
                else if (c == 0x17F) c = u's';
                else if (c >= u'A' && c <= u'Z') c = static_cast<char16_t>(c + 32);
                if (c != word[i]) return false;
            }
            return true;
        }

        bool unknownArtist(std::u16string_view artist) {
            auto const trimmed = JavaText::trim(artist);
            return trimmed.empty() || is(trimmed, u"unknown artist") || is(trimmed, u"<unknown>");
        }

        // Removes bracketed qualifiers such as " (feat. X)" or " [Official Video]".
        std::u16string removeQualifiers(std::u16string_view s) {
            static constexpr std::u16string_view keywords[] = {u"feat", u"ft", u"featuring", u"official", u"audio",
                u"video", u"lyric", u"hd", u"hq", u"remaster", u"version", u"edit"};
            std::u16string out;
            for (size_t at = 0; at < s.size();) {
                size_t const open = skipSpaces(s, at);
                if (open < s.size() && (s[open] == u'(' || s[open] == u'[')) {
                    size_t const close = s.find_first_of(u")]", open + 1);
                    if (close != std::u16string_view::npos) {
                        std::u16string const inside = fold(s.substr(open + 1, close - open - 1));
                        if (std::any_of(std::begin(keywords), std::end(keywords),
                                        [&](auto k) { return inside.find(k) != std::u16string::npos; })) {
                            at = close + 1;
                            continue;
                        }
                    }
                }
                out += s[at++];
            }
            return out;
        }

        // Cuts " feat. Someone ..." off the end.
        std::u16string_view removeTrailingFeature(std::u16string_view s) {
            for (size_t at = 0; at < s.size(); ++at) {
                if (!JavaText::isSpace(s[at])) continue;
                size_t const word = skipSpaces(s, at);
                for (std::u16string_view keyword : {u"feat", u"ft", u"featuring"}) {
                    if (!keywordAt(s, word, keyword)) continue;
                    size_t end = word + keyword.size();
                    if (keyword != u"featuring" && end < s.size() && s[end] == u'.') ++end;
                    if (end < s.size() && JavaText::isSpace(s[end])) return s.substr(0, at);
                }
            }
            return s;
        }

        std::u16string baseTitle(std::u16string_view titleLower) {
            std::u16string const normal = normalizeTrackText(titleLower);
            if (normal.empty()) return normal;
            std::u16string const bare = removeQualifiers(normal);
            return normalizeTrackText(removeTrailingFeature(bare));
        }

        // Where an artist separator that starts at `at` (spaces included) ends, or `at` if there is none.
        size_t separatorEnd(std::u16string_view s, size_t at) {
            size_t const start = skipSpaces(s, at);
            if (start >= s.size()) return at;
            if (std::u16string_view(u",;&/+|").find(s[start]) != std::u16string_view::npos) return skipSpaces(s, start + 1);
            if (!boundary(s, start)) return at;
            struct Word {
                std::u16string_view text;
                bool dot;
            };
            static constexpr Word words[] = {{u"feat", true}, {u"ft", true}, {u"featuring", false}, {u"and", false},
                                             {u"x", false}, {u"with", false}, {u"vs", true}};
            for (auto const& word : words) {
                if (!keywordAt(s, start, word.text)) continue;
                size_t const end = start + word.text.size();
                if (word.dot && end < s.size() && s[end] == u'.' && boundary(s, end + 1)) return skipSpaces(s, end + 1);
                if (boundary(s, end)) return skipSpaces(s, end);
            }
            return at;
        }

        std::vector<std::u16string> artistTokens(std::u16string_view artist, std::u16string_view lower) {
            std::vector<std::u16string> tokens;
            if (unknownArtist(artist)) return tokens;
            auto add = [&](std::u16string_view part) {
                std::u16string token = normalizeTrackText(part);
                if (!token.empty() && !unknownArtist(token)) tokens.push_back(std::move(token));
            };
            size_t from = 0;
            for (size_t at = 0; at < lower.size();) {
                size_t const end = separatorEnd(lower, at);
                if (end == at) {
                    ++at;
                    continue;
                }
                add(lower.substr(from, at - from));
                from = at = end;
            }
            add(lower.substr(from));
            return tokens;
        }

        bool overlap(std::vector<std::u16string> const& a, std::vector<std::u16string> const& b) {
            return std::any_of(a.begin(), a.end(),
                               [&](auto const& token) { return std::find(b.begin(), b.end(), token) != b.end(); });
        }

        // What two tracks are compared by. "Artist - Title" is split when the artist is unknown.
        struct Comparable {
            std::u16string title, base, artist;
            std::vector<std::u16string> tokens;
        };

        Comparable comparable(TrackText const& track) {
            auto title = JavaText::trim(track.title), artist = JavaText::trim(track.artist);
            auto titleLower = JavaText::trim(track.titleLower), artistLower = JavaText::trim(track.artistLower);
            if (unknownArtist(artist)) {
                size_t const dash = title.find(u" - ");
                size_t const lowerDash = titleLower.find(u" - ");
                if (dash != std::u16string_view::npos && dash > 0 && dash + 3 < title.size()
                    && lowerDash != std::u16string_view::npos) {
                    artist = JavaText::trim(title.substr(0, dash));
                    artistLower = JavaText::trim(titleLower.substr(0, lowerDash));
                    titleLower = JavaText::trim(titleLower.substr(lowerDash + 3));
                }
            }
            return {normalizeTrackText(titleLower), baseTitle(titleLower),
                    unknownArtist(artist) ? std::u16string() : normalizeTrackText(artistLower),
                    artistTokens(artist, artistLower)};
        }

    } // namespace

    std::u16string normalizeTrackText(std::u16string_view lowercased) {
        std::u16string out;
        bool space = false;
        for (char16_t c : JavaText::trim(lowercased)) {
            if (JavaText::isSpace(c)) {
                if (!space) out += u' ';
                space = true;
            } else {
                out += c;
                space = false;
            }
        }
        return out;
    }

    std::ptrdiff_t findBestTrack(TrackText const& target, std::int64_t excludeId, std::span<TrackText const> candidates) {
        if (candidates.empty()) return -1;
        Comparable const wanted = comparable(target);
        if (wanted.title.empty() && wanted.base.empty()) return -1;

        std::ptrdiff_t best = -1;
        int bestScore = 0;
        for (std::size_t i = 0; i < candidates.size(); ++i) {
            if (excludeId >= 0 && candidates[i].id == excludeId) continue;
            Comparable const other = comparable(candidates[i]);
            bool const exact = !wanted.title.empty() && wanted.title == other.title;
            bool const sameBase = !wanted.base.empty() && wanted.base == other.base;
            if (!exact && !sameBase) continue;
            // The same title and artist: take it at once.
            if (exact && !wanted.artist.empty() && wanted.artist == other.artist) return static_cast<std::ptrdiff_t>(i);

            int score = 0;
            if (overlap(wanted.tokens, other.tokens)) score = exact ? 300 : 200;
            else if (wanted.tokens.empty() || other.tokens.empty()) score = exact ? 110 : 100; // an unknown artist
            if (score > bestScore) {
                bestScore = score;
                best = static_cast<std::ptrdiff_t>(i);
            }
        }
        return best;
    }

} // namespace XIME::Media
