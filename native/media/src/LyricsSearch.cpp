#include <XIME/Media/LyricsSearch.hpp>

#include "JavaText.hpp"

#include <algorithm>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <limits>

namespace XIME::Media::LyricsSearch {

    namespace JavaText = XIME::Utilities::JavaText;

    namespace {

        using View = std::u16string_view;
        constexpr size_t none = View::npos;

        bool spaceAt(View s, size_t at) { return at < s.size() && JavaText::isSpace(s[at]); }

        size_t skipSpaces(View s, size_t at) {
            while (spaceAt(s, at)) ++at;
            return at;
        }

        // What "." does not match.
        bool lineEnd(char16_t c) { return (c >= 10 && c <= 13) || c == 0x85 || c == 0x2028 || c == 0x2029; }

        /*
         * Matches an ASCII literal ignoring case as Android's regular expressions do: long s, the Kelvin sign and the
         * Latin ligatures count as the letters they fold to. Returns the end, or none.
         */
        size_t literal(View s, size_t at, View word) {
            if (at == none) return none;
            for (size_t i = 0; i < word.size(); ++at) {
                if (at >= s.size()) return none;
                char16_t c = s[at];
                View ligature;
                switch (c) {
                    case 0xFB00: ligature = u"ff"; break;
                    case 0xFB01: ligature = u"fi"; break;
                    case 0xFB02: ligature = u"fl"; break;
                    case 0xFB03: ligature = u"ffi"; break;
                    case 0xFB04: ligature = u"ffl"; break;
                    case 0xFB05:
                    case 0xFB06: ligature = u"st"; break;
                    case 0x17F: c = u's'; break;
                    case 0x212A: c = u'k'; break;
                    default:
                        if (c >= u'A' && c <= u'Z') c = static_cast<char16_t>(c + 32);
                }
                if (!ligature.empty()) {
                    if (word.substr(i, ligature.size()) != ligature) return none;
                    i += ligature.size();
                } else {
                    if (c != word[i]) return none;
                    ++i;
                }
            }
            return at;
        }

        bool closes(View s, size_t at) { return at != none && at < s.size() && (s[at] == u']' || s[at] == u')'); }

        // The end of a tag such as "[Official Music Video]" whose bracket opens at `open`, or none.
        size_t videoTag(View s, size_t open) {
            if (open >= s.size() || (s[open] != u'[' && s[open] != u'(')) return none;
            size_t const at = open + 1;
            if (size_t p = literal(s, at, u"official"); p != none) {
                p = skipSpaces(s, p);
                for (View option : {u"video", u"audio"})
                    if (size_t const end = literal(s, p, option); closes(s, end)) return end + 1;
                for (View first : {u"music", u"lyric"}) {
                    size_t const word = literal(s, p, first);
                    if (word == none) continue;
                    if (size_t const end = literal(s, skipSpaces(s, word), u"video"); closes(s, end)) return end + 1;
                }
                if (closes(s, p)) return p + 1;
            }
            for (auto [word, optional] : {std::pair<View, View>{u"lyric", u"s"}, {u"remastere", u"d"}}) {
                size_t const end = literal(s, at, word);
                if (size_t const longer = literal(s, end, optional); closes(s, longer)) return longer + 1;
                if (closes(s, end)) return end + 1;
            }
            for (View word : {u"hd", u"4k", u"mv", u"audio", u"visualizer"})
                if (size_t const end = literal(s, at, word); closes(s, end)) return end + 1;
            return none;
        }

        std::u16string removeVideoTags(View s) {
            std::u16string out;
            for (size_t at = 0; at < s.size();) {
                if (size_t const end = videoTag(s, skipSpaces(s, at)); end != none) at = end;
                else out += s[at++];
            }
            return out;
        }

        // Removes " feat. Someone" (and for artists "vs" and "with") up to the end of the line.
        std::u16string removeFeatured(View s, bool artist) {
            struct Word { View text; bool dot, artistOnly; };
            static constexpr Word words[] = {{u"feat", true, false}, {u"ft", true, false}, {u"featuring", false, false},
                                             {u"vs", true, true}, {u"with", false, true}};
            std::u16string out;
            for (size_t at = 0; at < s.size();) {
                size_t cut = none;
                if (spaceAt(s, at)) {
                    size_t const start = skipSpaces(s, at);
                    for (Word const& word : words) {
                        if (word.artistOnly && !artist) continue;
                        size_t end = literal(s, start, word.text);
                        if (end == none) continue;
                        if (word.dot && end < s.size() && s[end] == u'.') ++end;
                        if (!spaceAt(s, end)) continue;
                        cut = skipSpaces(s, end);
                        while (cut < s.size() && !lineEnd(s[cut])) ++cut;
                        break;
                    }
                }
                if (cut != none) at = cut;
                else out += s[at++];
            }
            return out;
        }

        bool contains(View s, View part) { return s.find(part) != none; }

        // Up to `most` digits (any script, as \d) from `at`; returns the end, or none if fewer than `least`.
        size_t digits(View s, size_t at, size_t least, size_t most) {
            size_t count = 0;
            while (count < most && at < s.size()) {
                size_t units = 0;
                if (!JavaText::isDigit(JavaText::codePoint(s, at, units))) break;
                at += units;
                ++count;
            }
            return count >= least ? at : none;
        }

        size_t expect(View s, size_t at, View any) {
            return at != none && at < s.size() && any.find(s[at]) != none ? at + 1 : none;
        }

        // Long.parseLong
        std::optional<std::int64_t> parseLong(View s) {
            bool const negative = !s.empty() && s[0] == u'-';
            if (!s.empty() && (s[0] == u'-' || s[0] == u'+')) s.remove_prefix(1);
            if (s.empty()) return std::nullopt;
            std::uint64_t const limit =
                static_cast<std::uint64_t>(std::numeric_limits<std::int64_t>::max()) + (negative ? 1 : 0);
            std::uint64_t value = 0;
            for (char16_t c : s) {
                int const digit = JavaText::digitValue(c);
                if (digit < 0 || value > (limit - static_cast<unsigned>(digit)) / 10) return std::nullopt;
                value = value * 10 + static_cast<unsigned>(digit);
            }
            return static_cast<std::int64_t>(negative ? 0 - value : value);
        }

        // Java's (int) of a double.
        int toInt(double v) {
            if (std::isnan(v)) return 0;
            if (v >= 2147483647.0) return std::numeric_limits<int>::max();
            if (v <= -2147483648.0) return std::numeric_limits<int>::min();
            return static_cast<int>(v);
        }

        struct WordTag {
            size_t start, end;
            View offset, duration;
        };

        // The next (offset,duration,n) or <offset,duration,n> at or after `from`.
        std::optional<WordTag> nextTag(View s, size_t from) {
            for (size_t at = s.find_first_of(u"(<", from); at != none; at = s.find_first_of(u"(<", at + 1)) {
                size_t const first = digits(s, at + 1, 1, none);
                size_t const second = expect(s, first, u",");
                size_t const third = second == none ? none : digits(s, second, 1, none);
                size_t const fourth = expect(s, third, u",");
                size_t const fifth = fourth == none ? none : digits(s, fourth, 1, none);
                size_t const end = expect(s, fifth, s[at] == u'(' ? u")" : u">");
                if (end != none) return WordTag{at, end, s.substr(at + 1, first - at - 1), s.substr(second, third - second)};
            }
            return std::nullopt;
        }

    } // namespace

    std::u16string cleanSongTitle(View title) {
        std::u16string const text = removeFeatured(removeVideoTags(title), false);
        View rest = text;
        size_t number = 0;
        while (number < 3 && number < rest.size() && rest[number] >= u'0' && rest[number] <= u'9') ++number;
        auto const separator = [&](size_t at) {
            return at < rest.size() && (rest[at] == u'.' || rest[at] == u'-' || JavaText::isSpace(rest[at]));
        };
        if (number > 0 && separator(number)) {
            while (separator(number)) ++number;
            rest.remove_prefix(number);
        }
        return std::u16string(JavaText::trim(rest));
    }

    std::u16string cleanArtistName(View artist) {
        std::u16string const text = removeFeatured(artist, true);
        View first = text;
        if (size_t separator = first.find_first_of(u",&/"); separator != none) {
            while (separator > 0 && JavaText::isSpace(first[separator - 1])) --separator;
            first = first.substr(0, separator);
        }
        return std::u16string(JavaText::trim(first));
    }

    std::u16string normalize(View s) {
        std::u16string out;
        bool space = false;
        for (size_t at = 0; at < s.size();) {
            char16_t c = s[at];
            if (c == u'[' || c == u'(') {
                size_t close = at + 1;
                while (close < s.size() && s[close] != u']' && s[close] != u')' && !lineEnd(s[close])) ++close;
                if (closes(s, close)) {
                    space = true;
                    at = close + 1;
                    continue;
                }
            }
            ++at;
            bool const kept = (c >= u'a' && c <= u'z') || (c >= u'0' && c <= u'9') || (c >= 0x4E00 && c <= 0x9FA5)
                              || (c >= 0x3040 && c <= 0x30FF) || (c >= 0xAC00 && c <= 0xD7AF);
            if (!kept) {
                space = true;
                continue;
            }
            if (space && !out.empty()) out += u' ';
            space = false;
            out += c;
        }
        return out;
    }

    bool isSingleTrack(View albumLower, View titleLower) {
        std::u16string text(albumLower);
        text += u' ';
        text += titleLower;
        for (View mark : {u" - single", u"(single)", u"[single]", u"single version"})
            if (contains(text, mark)) return true;
        return false;
    }

    int matchScore(Song const& target, Song const& candidate) {
        auto const title = normalize(target.titleLower);
        auto const other = normalize(candidate.titleLower);
        if (title.empty() || other.empty()) return -1;

        // normalize() drops "(... Remix)", so a remix or live cut would otherwise score as the exact title.
        auto const hasWord = [](View s, View word) {
            for (size_t at = s.find(word); at != none; at = s.find(word, at + 1)) {
                size_t const end = at + word.size();
                bool const startOk = at == 0 || !((s[at - 1] >= u'a' && s[at - 1] <= u'z') || (s[at - 1] >= u'0' && s[at - 1] <= u'9'));
                bool const endOk = end >= s.size() || !((s[end] >= u'a' && s[end] <= u'z') || (s[end] >= u'0' && s[end] <= u'9'));
                if (startOk && endOk) return true;
            }
            return false;
        };
        for (View tag : {u"remix", u"live", u"acoustic", u"instrumental", u"karaoke", u"sped up", u"slowed",
                         u"nightcore", u"cover", u"demo", u"extended mix", u"club mix", u"rework", u"bootleg"})
            if (hasWord(candidate.titleLower, tag) && !hasWord(target.titleLower, tag)) return -1;

        int score = 0;
        if (title == other) {
            score = 45;
        } else {
            auto const clean = normalize(target.cleanTitleLower);
            auto const cleanOther = normalize(candidate.cleanTitleLower);
            if (!clean.empty() && clean == cleanOther) score = 40;
            else if (contains(title, other) || contains(other, title)) score = 30;
            else if (!clean.empty() && (contains(clean, cleanOther) || contains(cleanOther, clean))) score = 25;
            else return -1;
        }

        auto const artist = normalize(target.artistLower);
        auto const otherArtist = normalize(candidate.artistLower);
        if (artist.empty()) {
            score += 20;
        } else if (otherArtist.empty()) {
            score += 10;
        } else if (artist == otherArtist) {
            score += 30;
        } else {
            auto const clean = normalize(target.cleanArtistLower);
            auto const cleanOther = normalize(candidate.cleanArtistLower);
            if (!clean.empty() && clean == cleanOther) score += 28;
            else if (contains(artist, otherArtist) || contains(otherArtist, artist)) score += 20;
            else if (!clean.empty() && (contains(clean, cleanOther) || contains(cleanOther, clean))) score += 18;
            else return -1;
        }

        if (target.durationSec > 0 && candidate.durationSec > 0) {
            int const difference = std::abs(target.durationSec - candidate.durationSec);
            if (difference <= 1) score += 25;
            else if (difference <= 3) score += 20;
            else if (difference <= 5) score += 12;
            else if (difference <= 8) score += 5;
            else return -1;
        } else {
            score += 15;
        }

        auto const album = normalize(target.albumLower);
        auto const otherAlbum = normalize(candidate.albumLower);
        if (!album.empty() && !otherAlbum.empty()) {
            if (album == otherAlbum) score += 10;
            else if (contains(album, otherAlbum) || contains(otherAlbum, album)) score += 5;
        }
        if (isSingleTrack(target.albumLower, target.titleLower)
            && isSingleTrack(candidate.albumLower, candidate.titleLower))
            score += 5;
        return std::min(100, score);
    }

    bool durationReasonable(View lrc, std::int32_t durationSec) noexcept {
        if (JavaText::trim(lrc).empty() || durationSec <= 0) return true;
        double latest = -1;
        for (size_t at = lrc.find(u'['); at != none; at = lrc.find(u'[', at)) {
            size_t const minutes = digits(lrc, at + 1, 2, 2);
            size_t const colon = expect(lrc, minutes, u":");
            size_t const seconds = colon == none ? none : digits(lrc, colon, 2, 2);
            size_t const dot = expect(lrc, seconds, u".:");
            size_t const fraction = dot == none ? none : digits(lrc, dot, 2, 3);
            size_t const end = expect(lrc, fraction, u"]");
            if (end == none) {
                ++at;
                continue;
            }
            auto const m = parseLong(lrc.substr(at + 1, minutes - at - 1));
            auto const s = parseLong(lrc.substr(colon, seconds - colon));
            if (m && s) latest = std::max(latest, static_cast<double>(*m * 60 + *s));
            at = end;
        }
        if (latest <= 0) return true;
        // Java's int addition wraps.
        auto const limit = static_cast<std::int32_t>(static_cast<std::uint32_t>(durationSec) + 15u);
        if (latest > limit) return false;
        return !(durationSec > 60 && latest < durationSec * 0.35);
    }

    bool isWordTimed(View lrc) noexcept {
        for (size_t at = lrc.find(u'<'); at != none; at = lrc.find(u'<', at + 1)) {
            size_t const minutes = digits(lrc, at + 1, 1, 2);
            size_t const colon = expect(lrc, minutes, u":");
            size_t const seconds = colon == none ? none : digits(lrc, colon, 1, 2);
            size_t const dot = expect(lrc, seconds, u".:");
            size_t const fraction = dot == none ? none : digits(lrc, dot, 1, 3);
            if (expect(lrc, fraction, u">") != none) return true;
        }
        return false;
    }

    int qqCreditLines(std::span<View const> textsLower, View artistsLower) noexcept {
        // Whether `text` is one of artists.split("/"), which drops trailing empty names.
        auto const named = [&](View text) {
            if (artistsLower.empty()) return text.empty();
            View names = artistsLower;
            while (!names.empty() && names.back() == u'/') names.remove_suffix(1);
            if (names.empty()) return false;
            for (size_t from = 0;;) {
                size_t const slash = names.find(u'/', from);
                if (names.substr(from, slash == none ? none : slash - from) == text) return true;
                if (slash == none) return false;
                from = slash + 1;
            }
        };
        int count = 0;
        for (int i = 0; i < static_cast<int>(std::min<size_t>(25, textsLower.size())); ++i) {
            View const text = textsLower[static_cast<size_t>(i)];
            if (contains(text, u"/") || contains(text, u"：") || named(text) || (text.empty() && count == i && i > 0))
                count = i + 1;
        }
        return count;
    }

    std::u16string formatTime(double seconds) {
        int const minutes = toInt(seconds / 60);
        int const whole = toInt(std::fmod(seconds, 60.0));
        // Math.round: half goes up.
        double const hundredths = std::fmod(seconds, 1.0) * 100.0;
        double rounded = std::floor(hundredths);
        if (hundredths - rounded >= 0.5) rounded += 1;
        int const fraction = std::min(99, toInt(rounded));
        char text[48];
        int const length = std::snprintf(text, sizeof text, "%02d:%02d.%02d", minutes, whole, fraction);
        return std::u16string(text, text + length);
    }

    std::optional<std::u16string> neteaseToLrc(View klyric) {
        std::u16string out;
        for (size_t from = 0; from < klyric.size();) {
            size_t const newline = klyric.find(u'\n', from);
            View const line = JavaText::trim(klyric.substr(from, newline == none ? none : newline - from));
            from = newline == none ? klyric.size() : newline + 1;
            if (line.empty() || line.front() != u'[') continue;
            size_t const headerEnd = line.find(u']');
            if (headerEnd == none) continue;
            View header = line.substr(1, headerEnd - 1);
            View const body = line.substr(headerEnd + 1);
            if (size_t const comma = header.find(u','); comma != none && comma > 0) header = header.substr(0, comma);
            auto const lineStart = parseLong(JavaText::trim(header));
            if (!lineStart || *lineStart < 0) continue;

            auto tag = nextTag(body, 0);
            if (!tag) continue;
            auto const firstOffset = parseLong(tag->offset);
            if (!firstOffset) return std::nullopt;
            bool const absolute = *firstOffset >= *lineStart; // else offsets from the line start

            std::u16string words = u"[" + formatTime(static_cast<double>(*lineStart) / 1000.0) + u"]";
            double lastEnd = static_cast<double>(*lineStart) / 1000.0;
            bool wrote = false;
            do {
                auto const next = nextTag(body, tag->end);
                View const text = body.substr(tag->end, (next ? next->start : body.size()) - tag->end);
                auto const offset = parseLong(tag->offset);
                auto const duration = parseLong(tag->duration);
                if (!offset || !duration) return std::nullopt;
                auto const start = absolute ? *offset
                    : static_cast<std::int64_t>(static_cast<std::uint64_t>(*lineStart) + static_cast<std::uint64_t>(*offset));
                double const wordStart = static_cast<double>(start) / 1000.0;
                double const wordEnd = wordStart + static_cast<double>(*duration) / 1000.0;
                if (!text.empty()) {
                    words += u"<" + formatTime(wordStart) + u">";
                    words += text;
                    lastEnd = wordEnd;
                    wrote = true;
                }
                tag = next;
            } while (tag);

            if (!wrote) continue;
            out += words + u"<" + formatTime(lastEnd) + u">\n";
        }
        return out;
    }

} // namespace XIME::Media::LyricsSearch
