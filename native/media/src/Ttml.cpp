#include <XIME/Media/Ttml.hpp>

#include "JavaText.hpp"
#include "Xml.hpp"

#include <algorithm>
#include <cerrno>
#include <clocale>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <limits>

namespace XIME::Media {

    namespace JavaText = XIME::Utilities::JavaText;
    namespace Xml = XIME::Utilities::Xml;

    namespace {

        // Double.parseDouble, independent of the C locale.
        bool javaDouble(std::u16string_view s, double& out) {
            s = JavaText::trim(s);
            std::string t;
            for (char16_t c : s) {
                if (c > 0x7F || c == 0) return false;
                t.push_back(static_cast<char>(c));
            }
            size_t at = 0;
            auto peek = [&](char const* set) { return at < t.size() && std::string_view(set).find(t[at]) != std::string_view::npos; };
            auto run = [&](char const* set) {
                size_t const from = at;
                while (peek(set)) ++at;
                return at - from;
            };
            bool const negative = peek("-");
            if (peek("+-")) ++at;
            std::string_view const rest = std::string_view(t).substr(at);
            if (rest == "NaN") {
                out = std::numeric_limits<double>::quiet_NaN();
                return true;
            }
            if (rest == "Infinity") {
                out = negative ? -std::numeric_limits<double>::infinity() : std::numeric_limits<double>::infinity();
                return true;
            }
            bool const hex = rest.starts_with("0x") || rest.starts_with("0X");
            char const* const digits = hex ? "0123456789abcdefABCDEF" : "0123456789";
            if (hex) at += 2;
            size_t count = run(digits);
            size_t dot = std::string::npos;
            if (peek(".")) {
                dot = at++;
                count += run(digits);
            }
            if (count == 0) return false;
            if (peek(hex ? "pP" : "eE")) {
                ++at;
                if (peek("+-")) ++at;
                if (run("0123456789") == 0) return false;
            } else if (hex) {
                return false;
            }
            size_t const number = at;
            if (peek("dDfF")) ++at;
            if (at != t.size()) return false;
            t.resize(number);
            if (dot != std::string::npos) t.replace(dot, 1, std::localeconv()->decimal_point);
            out = std::strtod(t.c_str(), nullptr);
            return true;
        }

        // False where the Java code threw something other than NumberFormatException, which ended the parse.
        bool parseTime(std::u16string_view const* value, std::int64_t& out) {
            out = 0;
            if (!value || value->empty()) return true;
            std::u16string text;
            for (char16_t c : *value)
                if (c != u's') text.push_back(c);
            std::vector<std::u16string_view> parts;
            std::u16string_view const all = text;
            for (size_t from = 0;;) {
                size_t const colon = all.find(u':', from);
                parts.push_back(all.substr(from, colon == std::u16string_view::npos ? colon : colon - from));
                if (colon == std::u16string_view::npos) break;
                from = colon + 1;
            }
            // String.split drops trailing empty parts (but "" itself gives one empty part).
            if (parts.size() > 1)
                while (!parts.empty() && parts.back().empty()) parts.pop_back();
            if (parts.empty()) return false;

            double seconds = 0, value1 = 0;
            size_t const used = parts.size() == 3 || parts.size() == 2 ? parts.size() : 1;
            double const scale[3] = {used == 3 ? 3600.0 : used == 2 ? 60.0 : 1.0, used == 3 ? 60.0 : 1.0, 1.0};
            for (size_t i = 0; i < used; ++i) {
                if (!javaDouble(parts[i], value1)) return true;
                seconds += value1 * scale[i];
            }
            double const ms = seconds * 1000;
            // Java's double to long conversion.
            if (std::isnan(ms)) out = 0;
            else if (ms >= 9.2233720368547758e18) out = std::numeric_limits<std::int64_t>::max();
            else if (ms <= -9.2233720368547758e18) out = std::numeric_limits<std::int64_t>::min();
            else out = static_cast<std::int64_t>(ms);
            return true;
        }

        std::u16string const* attribute(Xml::Parser const& parser, std::u16string_view name) {
            for (auto const& a : parser.attributes())
                if (a.name == name) return &a.value;
            return nullptr;
        }

        // Also finds a name that kept a colon after its namespace prefix ("ttm::agent" has the local name ":agent").
        std::u16string const* lenientAttribute(Xml::Parser const& parser, std::u16string_view name) {
            if (auto const* exact = attribute(parser, name)) return exact;
            for (std::u16string_view prefix : {u"ttm:", u"itunes:"})
                if (auto const* found = attribute(parser, std::u16string(prefix) + std::u16string(name))) return found;
            for (auto const& a : parser.attributes())
                if (a.name.ends_with(u':' + std::u16string(name))) return &a.value;
            return nullptr;
        }

        bool time(Xml::Parser const& parser, std::u16string_view name, std::int64_t& out) {
            std::u16string const* value = attribute(parser, name);
            std::u16string_view view = value ? std::u16string_view(*value) : std::u16string_view{};
            return parseTime(value ? &view : nullptr, out);
        }

        std::u16string collapseSpaces(std::u16string_view text) { // \s+ -> " "
            std::u16string out;
            bool space = false;
            for (char16_t c : text) {
                if (JavaText::isSpace(c)) {
                    if (!space) out.push_back(u' ');
                    space = true;
                } else {
                    out.push_back(c);
                    space = false;
                }
            }
            return out;
        }

        std::u16string stamp(std::int64_t ms, char open, char close) {
            char buffer[96];
            std::snprintf(buffer, sizeof(buffer), "%c%02lld:%02lld.%03lld%c", open,
                          static_cast<long long>(ms / 1000 / 60), static_cast<long long>(ms / 1000 % 60),
                          static_cast<long long>(ms % 1000), close);
            std::string_view const narrow = buffer;
            return {narrow.begin(), narrow.end()};
        }

        std::u16string trimmed(std::u16string const& s) { return std::u16string(JavaText::trim(s)); }

        std::u16string plain(std::vector<TtmlLine> const& lines) {
            std::u16string out;
            std::optional<std::u16string> section;
            for (auto const& line : lines) {
                if (line.section && line.section != section) {
                    if (!out.empty()) out += u'\n';
                    out += u'[' + *line.section + u"]\n";
                    section = line.section;
                }
                bool background = false;
                for (auto const& unit : line.units) {
                    if (unit.background != background) {
                        out += u'\n';
                        background = unit.background;
                    }
                    out += unit.text;
                }
                out += u'\n';
            }
            return trimmed(out);
        }

        std::u16string lrc(std::vector<TtmlLine> const& lines) {
            std::u16string out;
            for (auto const& line : lines) {
                out += stamp(line.start, '[', ']');
                bool background = false;
                for (auto const& unit : line.units) {
                    if (unit.background != background) {
                        out += u'\n';
                        out += stamp(unit.start != -1 ? unit.start : line.start, '[', ']');
                        background = unit.background;
                    }
                    out += unit.text;
                }
                out += u'\n';
            }
            return trimmed(out);
        }

        // One voice of a line: word times before each timed unit, and the end time after the last timed one.
        void voice(std::u16string& out, TtmlLine const& line, bool background) {
            for (size_t i = 0; i < line.units.size(); ++i) {
                TtmlUnit const& unit = line.units[i];
                if (unit.background != background) continue;
                if (unit.start == -1) {
                    out += unit.text;
                    continue;
                }
                out += stamp(unit.start, '<', '>');
                out += unit.text;
                bool const later = std::any_of(line.units.begin() + static_cast<long>(i) + 1, line.units.end(),
                    [&](TtmlUnit const& u) { return u.background == background && u.start != -1; });
                if (!later) out += stamp(unit.end, '<', '>');
            }
        }

        std::u16string enhanced(std::vector<TtmlLine> const& lines) {
            std::u16string out;
            for (auto const& line : lines) {
                out += stamp(line.start, '[', ']');
                voice(out, line, false);
                if (std::any_of(line.units.begin(), line.units.end(), [](TtmlUnit const& u) { return u.background; })) {
                    out += u"\n[bg: ";
                    voice(out, line, true);
                    out += u']';
                }
                out += u'\n';
            }
            return trimmed(out);
        }

    } // namespace

    std::vector<TtmlLine> parseTtml(std::u16string_view xml) {
        std::vector<TtmlLine> lines;
        Xml::Parser parser(xml);
        std::optional<TtmlLine> line;
        std::optional<std::u16string> section;
        bool insideSpan = false;
        int depth = 0, backgroundDepth = -1;
        std::int64_t spanStart = -1, spanEnd = -1;
        auto copy = [](std::u16string const* s) { return s ? std::optional<std::u16string>(*s) : std::nullopt; };

        for (;;) {
            switch (parser.next()) {
                case Xml::Event::Start:
                    if (parser.name() == u"div") {
                        section = copy(lenientAttribute(parser, u"songPart"));
                    } else if (parser.name() == u"p") {
                        TtmlLine next;
                        if (!time(parser, u"begin", next.start) || !time(parser, u"end", next.end)) return lines;
                        next.singer = copy(lenientAttribute(parser, u"agent"));
                        next.section = section;
                        line = std::move(next);
                        backgroundDepth = -1;
                        depth = 0;
                    } else if (parser.name() == u"span") {
                        ++depth;
                        std::u16string const* role = lenientAttribute(parser, u"role");
                        if (role && *role == u"x-bg" && backgroundDepth == -1) backgroundDepth = depth;
                        if (attribute(parser, u"begin")) {
                            insideSpan = true;
                            if (!time(parser, u"begin", spanStart) || !time(parser, u"end", spanEnd)) return lines;
                        }
                    }
                    break;
                case Xml::Event::Text:
                    if (line) {
                        std::u16string text = collapseSpaces(parser.text());
                        if (!line->units.empty() && line->units.back().text.ends_with(u'-') && text.starts_with(u' '))
                            text.erase(0, 1);
                        if (!text.empty())
                            line->units.push_back({std::move(text), insideSpan ? spanStart : -1,
                                                   insideSpan ? spanEnd : -1, backgroundDepth != -1});
                    }
                    break;
                case Xml::Event::End:
                    if (parser.name() == u"div") {
                        section.reset();
                    } else if (parser.name() == u"span") {
                        insideSpan = false;
                        if (depth == backgroundDepth) backgroundDepth = -1;
                        --depth;
                    } else if (parser.name() == u"p" && line) {
                        std::u16string full;
                        for (auto const& unit : line->units) full += unit.text;
                        line->fullText = trimmed(full);
                        if (!line->fullText.empty()) lines.push_back(std::move(*line));
                        line.reset();
                    }
                    break;
                case Xml::Event::Done:
                case Xml::Event::Error:
                    return lines;
            }
        }
    }

    std::optional<std::u16string> formatTtml(std::vector<TtmlLine> const& lines, LyricsFormat format) {
        if (format == LyricsFormat::EnhancedLrc) {
            for (auto const& line : lines)
                for (auto const& unit : line.units)
                    if (unit.start != -1) return enhanced(lines);
            return std::nullopt;
        }
        if (lines.empty()) return std::nullopt;
        return format == LyricsFormat::Plain ? plain(lines) : lrc(lines);
    }

} // namespace XIME::Media
