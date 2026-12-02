#include <XIME/Media/Lyrics.hpp>

#include "JavaText.hpp"

#include <algorithm>
#include <optional>

namespace XIME::Media {

    namespace JavaText = XIME::Utilities::JavaText;

    namespace {

        using JavaText::codePoint;

        struct Stamp {
            size_t begin, end;
            std::int64_t ms;
        };

        // Between `least` and `most` digits from `at`, greedily; the text, or nothing.
        std::optional<std::u16string_view> digits(std::u16string_view s, size_t& at, int least, int most) {
            size_t const from = at;
            int count = 0;
            while (count < most && at < s.size()) {
                size_t units = 0;
                if (!JavaText::isDigit(codePoint(s, at, units))) break;
                at += units;
                ++count;
            }
            if (count < least) return std::nullopt;
            return s.substr(from, at - from);
        }

        // Long.parseLong; fails on digits outside the basic plane.
        bool number(std::u16string_view s, std::int64_t& out) {
            out = 0;
            for (char16_t c : s) {
                int const value = JavaText::digitValue(c);
                if (value < 0) return false;
                out = out * 10 + value;
            }
            return true;
        }

        std::int64_t timestamp(std::u16string_view minutes, std::u16string_view seconds, std::u16string_view fraction) {
            std::int64_t min = 0, sec = 0, ms = 0;
            if (!number(minutes, min) || !number(seconds, sec) || !number(fraction, ms)) return 0;
            if (fraction.size() == 1) ms *= 100;
            else if (fraction.size() == 2) ms *= 10;
            return min * 60000 + sec * 1000 + ms;
        }

        // [mm:ss], [mm:ss.xxx] with word == false; <mm:ss.xxx> with word == true.
        std::optional<Stamp> stampAt(std::u16string_view s, size_t begin, bool word) {
            if (s[begin] != (word ? u'<' : u'[')) return std::nullopt;
            char16_t const close = word ? u'>' : u']';
            size_t at = begin + 1;
            auto const minutes = digits(s, at, 1, 2);
            if (!minutes || at >= s.size() || s[at++] != u':') return std::nullopt;
            auto const seconds = digits(s, at, 1, 2);
            if (!seconds) return std::nullopt;
            std::u16string_view fraction;
            if (at < s.size() && (s[at] == u'.' || s[at] == u':')) {
                ++at;
                auto const found = digits(s, at, 1, 3);
                if (!found) return std::nullopt;
                fraction = *found;
            } else if (word) {
                return std::nullopt;
            }
            if (at >= s.size() || s[at] != close) return std::nullopt;
            return Stamp{begin, at + 1, timestamp(*minutes, *seconds, fraction)};
        }

        std::optional<Stamp> findStamp(std::u16string_view s, size_t from, bool word) {
            for (size_t i = from; i < s.size(); ++i)
                if (auto stamp = stampAt(s, i, word)) return stamp;
            return std::nullopt;
        }

        size_t skipSpaces(std::u16string_view s, size_t at) {
            while (at < s.size() && JavaText::isSpace(s[at])) ++at; // every space is a single unit
            return at;
        }

        // Removes a leading singer tag: (?i)^(?:v\d+|bg)\s*:\s*
        std::u16string_view stripAgentPrefix(std::u16string_view s) {
            auto lower = [](char16_t c) { return c >= u'A' && c <= u'Z' ? static_cast<char16_t>(c + 32) : c; };
            size_t at = 0;
            if (s.size() > 1 && lower(s[0]) == u'v') {
                at = 1;
                if (!digits(s, at, 1, static_cast<int>(s.size()))) return s;
            } else if (s.size() > 1 && lower(s[0]) == u'b' && lower(s[1]) == u'g') {
                at = 2;
            } else {
                return s;
            }
            at = skipSpaces(s, at);
            if (at >= s.size() || s[at] != u':') return s;
            return s.substr(skipSpaces(s, at + 1));
        }

        std::u16string removeAngleTags(std::u16string_view s) { // <[^>]*>
            std::u16string out;
            size_t at = 0;
            while (at < s.size()) {
                size_t const open = s.find(u'<', at);
                size_t const close = open == std::u16string_view::npos ? open : s.find(u'>', open + 1);
                if (close == std::u16string_view::npos) break;
                out.append(s.substr(at, open - at));
                at = close + 1;
            }
            out.append(s.substr(at));
            return out;
        }

        void addWord(LyricLine& line, std::u16string_view text, std::int64_t start) {
            line.words.push_back({std::u16string(text), start});
        }

        std::optional<LyricLine> lineTokens(std::int64_t time, std::u16string_view content) {
            if (JavaText::trim(content).empty()) return std::nullopt;
            content = stripAgentPrefix(JavaText::trim(content));
            if (content.empty()) return std::nullopt;

            LyricLine line;
            line.time = time;
            std::u16string full;
            size_t last = 0;
            std::int64_t wordTime = time;
            bool stripped = false;
            while (auto const stamp = findStamp(content, last, true)) {
                auto segment = content.substr(last, stamp->begin - last);
                if (!segment.empty()) {
                    if (!stripped) {
                        segment = stripAgentPrefix(segment);
                        stripped = true;
                    }
                    if (!segment.empty()) {
                        addWord(line, segment, wordTime);
                        full.append(segment);
                    }
                }
                wordTime = stamp->ms;
                last = stamp->end;
            }
            auto tail = content.substr(last);
            if (!tail.empty()) {
                if (!stripped) tail = stripAgentPrefix(tail);
                if (!tail.empty()) {
                    addWord(line, tail, wordTime);
                    full.append(tail);
                }
            }

            if (last != 0 && !line.words.empty()) {
                line.text = std::move(full);
                return line;
            }
            // No word times (or nothing but them): split on whitespace, and finalizeTimings estimates each word.
            std::u16string const bare = line.words.empty() ? removeAngleTags(content) : full;
            line.words.clear();
            line.text = std::u16string(JavaText::trim(bare));
            std::u16string_view const text = line.text;
            for (size_t at = skipSpaces(text, 0); at < text.size(); at = skipSpaces(text, at)) {
                size_t end = at;
                while (end < text.size() && !JavaText::isSpace(text[end])) ++end;
                auto const part = text.substr(at, end - at);
                if (!JavaText::trim(part).empty()) addWord(line, part, -1);
                at = end;
            }
            return line;
        }

        // A song credit such as "作词 : Name" or "Produced by: Name": a role, then a colon. Not something to sing.
        bool isCredit(std::u16string_view line) {
            size_t const colon = line.find_first_of(u":\uFF1A");
            if (colon == std::u16string_view::npos) return false;
            std::u16string label(JavaText::trim(line.substr(0, colon)));
            if (label.empty() || label.size() > 30) return false;
            for (char16_t& c : label)
                if (c >= u'A' && c <= u'Z') c = static_cast<char16_t>(c - u'A' + u'a');
            for (auto role : {u"lyrics", u"lyrics by", u"lyricist", u"music", u"music by", u"composer", u"composed by",
                              u"written by", u"writer", u"writers", u"producer", u"producers", u"produced by", u"arranger",
                              u"arranged by", u"mixed by", u"mastered by", u"mixing engineer", u"mastering engineer",
                              u"recorded by", u"vocals by", u"backing vocals", u"op", u"sp"})
                if (label == role) return true;
            if (label.size() > 12) return false;
            for (auto role : {u"词", u"詞", u"曲", u"制作", u"製作", u"监制", u"監製", u"混音", u"母带", u"母帶", u"录音",
                              u"錄音", u"和声", u"和聲", u"吉他", u"贝斯", u"貝斯", u"键盘", u"鍵盤", u"弦乐", u"弦樂",
                              u"出品", u"发行", u"發行", u"版权", u"版權", u"企划", u"企劃", u"统筹", u"統籌", u"配唱"})
                if (label.find(role) != std::u16string::npos) return true;
            return false;
        }

        bool isMetadata(std::u16string_view line) {
            for (auto prefix : {u"[ar:", u"[ti:", u"[al:", u"[by:", u"[offset:"})
                if (line.starts_with(prefix)) return true;
            return false;
        }

        void finalizeTimings(std::vector<LyricLine>& lines) {
            for (size_t i = 0; i < lines.size(); ++i) {
                LyricLine& current = lines[i];
                if (current.time == -1) current.time = static_cast<std::int64_t>(i) * 5000;
                std::int64_t next = current.time + 5000;
                if (i + 1 < lines.size()) {
                    next = lines[i + 1].time;
                    if (next == -1) next = static_cast<std::int64_t>(i + 1) * 5000;
                }
                current.duration = std::max<std::int64_t>(50, next - current.time);
                auto& words = current.words;
                if (words.empty()) continue;

                if (std::any_of(words.begin(), words.end(), [](LyricWord const& w) { return w.start != -1; })) {
                    for (size_t j = 0; j < words.size(); ++j) {
                        LyricWord& w = words[j];
                        if (w.start == -1) w.start = current.time;
                        std::int64_t end = current.time + current.duration;
                        if (j + 1 < words.size() && words[j + 1].start != -1) end = words[j + 1].start;
                        w.duration = std::max<std::int64_t>(0, end - w.start);
                        // The last word must not stretch across a long instrumental gap.
                        if (j + 1 == words.size()) w.duration = std::min<std::int64_t>(w.duration, 1500);
                    }
                } else {
                    std::int64_t characters = 0;
                    for (auto const& w : words) characters += static_cast<std::int64_t>(w.text.size());
                    if (characters > 0) {
                        // Estimated singing span, bounded so long gaps stay instrumental.
                        std::int64_t const span = std::min(current.duration, std::max<std::int64_t>(2000, characters * 110));
                        std::int64_t elapsed = 0;
                        for (auto& w : words) {
                            w.start = current.time + elapsed;
                            w.duration = span * static_cast<std::int64_t>(w.text.size()) / characters;
                            elapsed += w.duration;
                        }
                    }
                }

                size_t offset = 0;
                for (auto& w : words) {
                    size_t const found = current.text.find(w.text, offset);
                    size_t const start = found != std::u16string::npos ? found : offset;
                    w.charStart = static_cast<std::int32_t>(start);
                    w.charEnd = static_cast<std::int32_t>(start + w.text.size());
                    offset = start + w.text.size();
                }
            }
        }

    } // namespace

    Lyrics parseLrc(std::u16string_view text) {
        Lyrics lyrics;
        if (JavaText::trim(text).empty()) return lyrics;

        for (size_t begin = 0; begin <= text.size();) {
            size_t end = text.find(u'\n', begin);
            if (end == std::u16string_view::npos) end = text.size();
            std::u16string_view const line = JavaText::trim(text.substr(begin, end - begin));
            begin = end + 1;
            if (line.empty()) continue; // instrumental gaps are shown by the UI

            std::vector<std::int64_t> times;
            size_t last = 0;
            while (auto const stamp = findStamp(line, last, false)) {
                lyrics.synced = true;
                times.push_back(stamp->ms);
                last = stamp->end;
            }
            if (!times.empty()) {
                auto const content = JavaText::trim(line.substr(last));
                if (content.empty()) continue;
                for (std::int64_t time : times)
                    if (auto parsed = lineTokens(time, content); parsed && !isCredit(parsed->text))
                        lyrics.lines.push_back(std::move(*parsed));
            } else if (!lyrics.synced && !isMetadata(line) && !isCredit(line)) {
                LyricLine plain;
                plain.text = std::u16string(line);
                // Words even without timings: every whitespace character is its own token.
                for (size_t at = 0; at < line.size();) {
                    size_t stop = at + 1;
                    if (!JavaText::isSpace(line[at]))
                        while (stop < line.size() && !JavaText::isSpace(line[stop])) ++stop;
                    addWord(plain, line.substr(at, stop - at), -1);
                    at = stop;
                }
                lyrics.lines.push_back(std::move(plain));
            }
        }

        if (lyrics.synced)
            std::stable_sort(lyrics.lines.begin(), lyrics.lines.end(),
                             [](LyricLine const& a, LyricLine const& b) { return a.time < b.time; });
        finalizeTimings(lyrics.lines);
        return lyrics;
    }

} // namespace XIME::Media
