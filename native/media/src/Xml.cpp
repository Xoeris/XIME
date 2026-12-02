#include "Xml.hpp"

#include <algorithm>
#include <cstdint>

namespace XIME::Utilities::Xml {

    namespace {

        bool isBlank(char16_t c) { return c <= u' '; }

        bool nameStart(char16_t c) {
            return (c >= u'a' && c <= u'z') || (c >= u'A' && c <= u'Z') || c == u'_' || c == u':' || c >= 0xC0;
        }

        bool nameChar(char16_t c) {
            return nameStart(c) || (c >= u'0' && c <= u'9') || c == u'.' || c == u'-' || c >= 0xB7;
        }

        std::u16string_view prefixOf(std::u16string_view name) {
            size_t const colon = name.find(u':');
            return colon == std::u16string_view::npos ? std::u16string_view{} : name.substr(0, colon);
        }

        std::u16string localName(std::u16string_view name) {
            size_t const colon = name.find(u':');
            return std::u16string(colon == std::u16string_view::npos ? name : name.substr(colon + 1));
        }

        // Appends one input character, turning \r\n and \r into \n.
        void appendLine(std::u16string& out, std::u16string_view in, size_t& at) {
            char16_t const c = in[at++];
            if (c != u'\r') {
                out.push_back(c);
                return;
            }
            if (at < in.size() && in[at] == u'\n') ++at;
            out.push_back(u'\n');
        }

    } // namespace

    void Parser::spaces() {
        while (m_at < m_in.size() && isBlank(m_in[m_at])) ++m_at;
    }

    bool Parser::readName(std::u16string& out) {
        if (m_at >= m_in.size() || !nameStart(m_in[m_at])) return false;
        size_t const from = m_at;
        while (m_at < m_in.size() && nameChar(m_in[m_at])) ++m_at;
        out.assign(m_in.substr(from, m_at - from));
        return true;
    }

    // At '&'.
    bool Parser::reference(std::u16string& out) {
        size_t const end = m_in.find(u';', m_at + 1);
        if (end == std::u16string_view::npos) return false;
        std::u16string_view const name = m_in.substr(m_at + 1, end - m_at - 1);
        m_at = end + 1;
        if (name == u"lt") out.push_back(u'<');
        else if (name == u"gt") out.push_back(u'>');
        else if (name == u"amp") out.push_back(u'&');
        else if (name == u"apos") out.push_back(u'\'');
        else if (name == u"quot") out.push_back(u'"');
        else if (name.size() > 1 && name[0] == u'#') {
            bool const hex = name[1] == u'x';
            std::uint32_t value = 0;
            size_t i = hex ? 2 : 1;
            if (i >= name.size()) return false;
            for (; i < name.size(); ++i) {
                char16_t const c = name[i];
                int digit = -1;
                if (c >= u'0' && c <= u'9') digit = c - u'0';
                else if (hex && c >= u'a' && c <= u'f') digit = c - u'a' + 10;
                else if (hex && c >= u'A' && c <= u'F') digit = c - u'A' + 10;
                if (digit < 0) return false;
                value = value * (hex ? 16 : 10) + static_cast<std::uint32_t>(digit);
                if (value > 0x10FFFF) return false;
            }
            if (value >= 0x10000) {
                value -= 0x10000;
                out.push_back(static_cast<char16_t>(0xD800 + (value >> 10)));
                out.push_back(static_cast<char16_t>(0xDC00 + (value & 0x3FF)));
            } else {
                out.push_back(static_cast<char16_t>(value));
            }
        } else {
            return false;
        }
        return true;
    }

    bool Parser::quoted(std::u16string& out) {
        if (m_at >= m_in.size() || (m_in[m_at] != u'"' && m_in[m_at] != u'\'')) return false;
        char16_t const quote = m_in[m_at++];
        while (m_at < m_in.size() && m_in[m_at] != quote) {
            if (m_in[m_at] == u'<') return false;
            if (m_in[m_at] == u'&') {
                if (!reference(out)) return false;
            } else {
                appendLine(out, m_in, m_at);
                if (out.back() == u'\n') out.back() = u' ';
            }
        }
        if (m_at >= m_in.size()) return false;
        ++m_at;
        return true;
    }

    bool Parser::skipPast(std::u16string_view end) {
        size_t const found = m_in.find(end, m_at);
        if (found == std::u16string_view::npos) return false;
        m_at = found + end.size();
        return true;
    }

    // Processing instructions are skipped. The XML declaration must open the document and be well formed.
    bool Parser::instruction() {
        size_t const open = m_at - 2;
        std::u16string target;
        readName(target); // may be empty
        auto lower = [](char16_t c) { return c >= u'A' && c <= u'Z' ? static_cast<char16_t>(c + 32) : c; };
        bool const reserved = target.size() == 3 && lower(target[0]) == u'x' && lower(target[1]) == u'm'
                              && lower(target[2]) == u'l';
        // "<?xml?>" with nothing after the name is an ordinary instruction.
        if (!reserved || m_at >= m_in.size() || m_in[m_at] > u' ') return skipPast(u"?>");
        if (open != 0 || target != u"xml") return false;
        // version, then optionally encoding and standalone
        int stage = 0;
        for (;;) {
            spaces();
            if (startsWith(u"?>")) {
                m_at += 2;
                return stage > 0;
            }
            std::u16string key;
            if (!readName(key)) return false;
            spaces();
            if (m_at >= m_in.size() || m_in[m_at] != u'=') return false;
            ++m_at;
            spaces();
            std::u16string value;
            if (!quoted(value)) return false;
            if (stage == 0 && key == u"version") stage = 1;
            else if (stage == 1 && key == u"encoding") stage = 2;
            else if ((stage == 1 || stage == 2) && key == u"standalone" && (value == u"yes" || value == u"no")) stage = 3;
            else return false;
        }
    }

    // name, optional SYSTEM or PUBLIC identifier, optional [internal subset], '>'
    bool Parser::doctype() {
        spaces();
        std::u16string root;
        if (!readName(root)) return false;
        spaces();
        auto literal = [this] {
            spaces();
            if (m_at >= m_in.size() || (m_in[m_at] != u'"' && m_in[m_at] != u'\'')) return false;
            ++m_at;
            return skipPast(m_in.substr(m_at - 1, 1));
        };
        if (startsWith(u"SYSTEM")) {
            m_at += 6;
            if (!literal()) return false;
        } else if (startsWith(u"PUBLIC")) {
            m_at += 6;
            if (!literal() || !literal()) return false;
        }
        spaces();
        if (m_at < m_in.size() && m_in[m_at] == u'[') {
            for (++m_at; m_at < m_in.size() && m_in[m_at] != u']';) {
                if (startsWith(u"<!--")) {
                    m_at += 4;
                    if (!skipPast(u"-->")) return false;
                } else if (m_in[m_at] == u'"' || m_in[m_at] == u'\'') {
                    ++m_at;
                    if (!skipPast(m_in.substr(m_at - 1, 1))) return false;
                } else {
                    ++m_at;
                }
            }
            if (m_at >= m_in.size()) return false;
            ++m_at;
            spaces();
        }
        if (m_at >= m_in.size() || m_in[m_at] != u'>') return false;
        ++m_at;
        return true;
    }

    Event Parser::startTag() {
        ++m_at; // '<'
        std::u16string qualified;
        if (!readName(qualified)) return Event::Error;
        std::vector<std::pair<std::u16string, std::u16string>> raw;
        for (;;) {
            spaces();
            if (m_at >= m_in.size()) return Event::Error;
            if (m_in[m_at] == u'>') {
                ++m_at;
                break;
            }
            if (m_in[m_at] == u'/') {
                ++m_at;
                spaces();
                if (m_at >= m_in.size() || m_in[m_at] != u'>') return Event::Error;
                ++m_at;
                m_selfClosed = true;
                break;
            }
            std::u16string key, value;
            if (!readName(key)) return Event::Error;
            spaces();
            if (m_at >= m_in.size() || m_in[m_at] != u'=') return Event::Error;
            ++m_at;
            spaces();
            if (!quoted(value)) return Event::Error;
            raw.emplace_back(std::move(key), std::move(value));
        }

        // Namespaces: declarations apply to this element and its content; an undeclared prefix is an error.
        size_t const outer = m_prefixes.size();
        for (auto const& [key, value] : raw)
            if (prefixOf(key) == u"xmlns") {
                if (value.empty()) return Event::Error;
                m_prefixes.push_back(localName(key));
            }
        auto declared = [&](std::u16string_view prefix) {
            return prefix.empty() || prefix == u"xml"
                   || std::find(m_prefixes.begin(), m_prefixes.end(), prefix) != m_prefixes.end();
        };
        m_attributes.clear();
        for (auto& [key, value] : raw) {
            if (key == u"xmlns" || prefixOf(key) == u"xmlns") continue;
            if (key.starts_with(u':') || !declared(prefixOf(key))) return Event::Error;
            m_attributes.push_back({localName(key), std::move(value)});
        }
        if (qualified.starts_with(u':') || !declared(prefixOf(qualified))) return Event::Error;
        m_name = localName(qualified);
        m_open.push_back({std::move(qualified), outer});
        m_sawRoot = true;
        return Event::Start;
    }

    Event Parser::endTag() {
        m_at += 2; // "</"
        std::u16string qualified;
        if (!readName(qualified)) return Event::Error;
        spaces();
        if (m_at >= m_in.size() || m_in[m_at] != u'>') return Event::Error;
        ++m_at;
        if (m_open.empty() || m_open.back().qualified != qualified) return Event::Error;
        m_prefixes.resize(m_open.back().prefixes);
        m_open.pop_back();
        m_name = localName(qualified);
        return Event::End;
    }

    Event Parser::next() {
        if (m_selfClosed) {
            m_selfClosed = false;
            m_name = localName(m_open.back().qualified);
            m_prefixes.resize(m_open.back().prefixes);
            m_open.pop_back();
            return Event::End;
        }
        m_text.clear();
        // Text runs across comments, processing instructions and CDATA sections until the next tag.
        while (m_at < m_in.size()) {
            if (m_in[m_at] != u'<') {
                if (m_open.empty()) {
                    if (!isBlank(m_in[m_at])) return Event::Error;
                    ++m_at;
                } else if (m_in[m_at] == u'&') {
                    if (!reference(m_text)) return Event::Error;
                } else if (startsWith(u"]]>")) {
                    return Event::Error;
                } else {
                    appendLine(m_text, m_in, m_at);
                }
                continue;
            }
            if (startsWith(u"<!--")) {
                m_at += 4;
                size_t const dashes = m_in.find(u"--", m_at);
                if (dashes == std::u16string_view::npos || dashes + 2 >= m_in.size() || m_in[dashes + 2] != u'>')
                    return Event::Error;
                m_at = dashes + 3;
            } else if (startsWith(u"<![CDATA[")) {
                if (m_open.empty()) return Event::Error;
                m_at += 9;
                size_t const end = m_in.find(u"]]>", m_at);
                if (end == std::u16string_view::npos) return Event::Error;
                while (m_at < end) appendLine(m_text, m_in, m_at);
                m_at = end + 3;
            } else if (startsWith(u"<?")) {
                m_at += 2;
                if (!instruction()) return Event::Error;
            } else if (startsWith(u"<!DOCTYPE")) {
                m_at += 9;
                if (m_sawRoot || !doctype()) return Event::Error;
            } else if (startsWith(u"<!")) {
                return Event::Error;
            } else {
                if (!m_text.empty()) return Event::Text;
                return startsWith(u"</") ? endTag() : startTag();
            }
        }
        if (!m_text.empty()) return Event::Text;
        return Event::Done;
    }

} // namespace XIME::Utilities::Xml
