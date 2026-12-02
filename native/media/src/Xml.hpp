#pragma once

/*
 * A small pull parser for the XML that TTML lyrics use. It accepts and rejects what Android's parser (KXmlParser with
 * namespaces, the previous implementation) does, as far as lyrics are concerned; the differential test compares them.
 * Document type definitions are skipped, so entities they declare are not supported.
 */
#include <string>
#include <string_view>
#include <utility>
#include <vector>

namespace XIME::Utilities::Xml {

    struct Attribute {
        std::u16string name; // local name
        std::u16string value;
    };

    enum class Event { Start, End, Text, Done, Error };

    class Parser {
    public:
        explicit Parser(std::u16string_view input) : m_in(input) {}
        Event next();
        std::u16string const& name() const { return m_name; } // local name of a Start or End
        std::u16string const& text() const { return m_text; }
        std::vector<Attribute> const& attributes() const { return m_attributes; }

    private:
        bool startsWith(std::u16string_view s) const { return m_in.substr(m_at).starts_with(s); }
        void spaces();
        bool readName(std::u16string& out);
        bool reference(std::u16string& out);
        bool skipPast(std::u16string_view end);
        bool quoted(std::u16string& out); // an attribute value
        bool instruction(); // after "<?"
        bool doctype();     // after "<!DOCTYPE"
        Event startTag();
        Event endTag();

        struct Open {
            std::u16string qualified;
            size_t prefixes; // how many namespace prefixes were declared outside it
        };

        std::u16string_view m_in;
        size_t m_at = 0;
        std::u16string m_name, m_text;
        std::vector<Attribute> m_attributes;
        std::vector<Open> m_open;
        std::vector<std::u16string> m_prefixes;
        bool m_selfClosed = false, m_sawRoot = false;
    };

} // namespace XIME::Utilities::Xml
