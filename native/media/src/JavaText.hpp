#pragma once

/*
 * The text rules the Java parsers relied on, as Android behaves (its regular expressions use ICU, so \s and \d cover
 * Unicode; measured on Android 16). Text is UTF-16, so offsets and lengths mean the same as in Java.
 */
#include <cstddef>
#include <string>
#include <string_view>

namespace XIME::Utilities::JavaText {

    inline bool isSpace(char32_t c) noexcept { // \s
        return (c >= 9 && c <= 13) || c == 0x20 || c == 0x85 || c == 0xA0 || c == 0x1680 || (c >= 0x2000 && c <= 0x200A)
               || c == 0x2028 || c == 0x2029 || c == 0x202F || c == 0x205F || c == 0x3000;
    }

    // Value of a decimal digit in the basic plane (what Long.parseLong accepts one char at a time), else -1.
    inline int digitValue(char32_t c) noexcept {
        static constexpr char32_t zeros[] = {
            0x30, 0x660, 0x6F0, 0x7C0, 0x966, 0x9E6, 0xA66, 0xAE6, 0xB66, 0xBE6, 0xC66, 0xCE6, 0xD66, 0xDE6, 0xE50,
            0xED0, 0xF20, 0x1040, 0x1090, 0x17E0, 0x1810, 0x1946, 0x19D0, 0x1A80, 0x1A90, 0x1B50, 0x1BB0, 0x1C40,
            0x1C50, 0xA620, 0xA8D0, 0xA900, 0xA9D0, 0xA9F0, 0xAA50, 0xABF0, 0xFF10};
        for (char32_t zero : zeros)
            if (c >= zero && c < zero + 10) return static_cast<int>(c - zero);
        return -1;
    }

    inline bool isDigit(char32_t c) noexcept { // \d, including the supplementary planes
        if (digitValue(c) >= 0) return true;
        static constexpr char32_t ranges[][2] = {
            {0x104A0, 0x104A9}, {0x10D30, 0x10D39}, {0x10D40, 0x10D49}, {0x11066, 0x1106F}, {0x110F0, 0x110F9},
            {0x11136, 0x1113F}, {0x111D0, 0x111D9}, {0x112F0, 0x112F9}, {0x11450, 0x11459}, {0x114D0, 0x114D9},
            {0x11650, 0x11659}, {0x116C0, 0x116C9}, {0x116D0, 0x116E3}, {0x11730, 0x11739}, {0x118E0, 0x118E9},
            {0x11950, 0x11959}, {0x11BF0, 0x11BF9}, {0x11C50, 0x11C59}, {0x11D50, 0x11D59}, {0x11DA0, 0x11DA9},
            {0x11F50, 0x11F59}, {0x16130, 0x16139}, {0x16A60, 0x16A69}, {0x16AC0, 0x16AC9}, {0x16B50, 0x16B59},
            {0x16D70, 0x16D79}, {0x1CCF0, 0x1CCF9}, {0x1D7CE, 0x1D7FF}, {0x1E140, 0x1E149}, {0x1E2F0, 0x1E2F9},
            {0x1E4F0, 0x1E4F9}, {0x1E5F1, 0x1E5FA}, {0x1E950, 0x1E959}, {0x1FBF0, 0x1FBF9}};
        for (auto const& r : ranges)
            if (c >= r[0] && c <= r[1]) return true;
        return false;
    }

    // The code point at `at` (< size) and how many UTF-16 units it takes.
    inline char32_t codePoint(std::u16string_view s, size_t at, size_t& units) noexcept {
        char16_t const high = s[at];
        if (high >= 0xD800 && high <= 0xDBFF && at + 1 < s.size() && s[at + 1] >= 0xDC00 && s[at + 1] <= 0xDFFF) {
            units = 2;
            return 0x10000 + ((static_cast<char32_t>(high - 0xD800) << 10) | (s[at + 1] - 0xDC00));
        }
        units = 1;
        return high;
    }

    inline std::u16string_view trim(std::u16string_view s) noexcept { // String.trim
        while (!s.empty() && s.front() <= u' ') s.remove_prefix(1);
        while (!s.empty() && s.back() <= u' ') s.remove_suffix(1);
        return s;
    }

} // namespace XIME::Utilities::JavaText
