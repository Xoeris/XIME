#include <XIME/Media/Id3.hpp>

#include "JavaText.hpp"

#include <cstdint>
#include <filesystem>
#include <fstream>
#include <vector>

namespace XIME::Media::Id3 {

    namespace JavaText = XIME::Utilities::JavaText;

    namespace {

        using Bytes = std::vector<std::uint8_t>;
        constexpr char16_t replacement = 0xFFFD;

        std::uint32_t syncSafe(std::uint8_t const* b) {
            return (b[0] & 0x7Fu) << 21 | (b[1] & 0x7Fu) << 14 | (b[2] & 0x7Fu) << 7 | (b[3] & 0x7Fu);
        }

        void append(std::u16string& out, char32_t c) {
            if (c < 0x10000) {
                out += static_cast<char16_t>(c);
            } else {
                out += static_cast<char16_t>(0xD800 + ((c - 0x10000) >> 10));
                out += static_cast<char16_t>(0xDC00 + ((c - 0x10000) & 0x3FF));
            }
        }

        // Decoding as Android does: malformed input becomes one U+FFFD per longest valid prefix.
        std::u16string utf8(std::uint8_t const* b, size_t size) {
            std::u16string out;
            for (size_t at = 0; at < size;) {
                std::uint8_t const lead = b[at++];
                if (lead < 0x80) {
                    out += static_cast<char16_t>(lead);
                    continue;
                }
                int more = 0;
                std::uint8_t low = 0x80, high = 0xBF;
                char32_t c = 0;
                if (lead >= 0xC2 && lead <= 0xDF) {
                    more = 1;
                    c = lead & 0x1F;
                } else if (lead >= 0xE0 && lead <= 0xEF) {
                    more = 2;
                    c = lead & 0x0F;
                    if (lead == 0xE0) low = 0xA0;
                    if (lead == 0xED) high = 0x9F;
                } else if (lead >= 0xF0 && lead <= 0xF4) {
                    more = 3;
                    c = lead & 0x07;
                    if (lead == 0xF0) low = 0x90;
                    if (lead == 0xF4) high = 0x8F;
                }
                bool valid = more > 0;
                for (; valid && more > 0; --more) {
                    if (at >= size || b[at] < low || b[at] > high) {
                        valid = false;
                        break;
                    }
                    c = c << 6 | (b[at++] & 0x3F);
                    low = 0x80;
                    high = 0xBF;
                }
                if (valid) append(out, c);
                else out += replacement;
            }
            return out;
        }

        std::u16string utf16(std::uint8_t const* b, size_t size, bool little) {
            std::u16string out;
            auto const unit = [&](size_t at) {
                return static_cast<char16_t>(little ? b[at] | b[at + 1] << 8 : b[at] << 8 | b[at + 1]);
            };
            size_t at = 0;
            while (at + 1 < size) {
                char16_t const c = unit(at);
                at += 2;
                if (c < 0xD800 || c > 0xDFFF) {
                    out += c;
                } else if (c <= 0xDBFF && at + 1 < size && unit(at) >= 0xDC00 && unit(at) <= 0xDFFF) {
                    out += c;
                    out += unit(at);
                    at += 2;
                } else {
                    out += replacement; // an unpaired surrogate; what follows is read on its own
                    if (c <= 0xDBFF && at + 1 >= size) return out; // except a leftover byte after a high one
                }
            }
            if (at < size) out += replacement;
            return out;
        }

        // Frame body: encoding, three letters of language, a zero-terminated description, then the text.
        std::optional<std::u16string> uslt(Bytes const& payload) {
            if (payload.size() < 5) return std::nullopt;
            int const encoding = payload[0];
            size_t start = 4;
            if (encoding == 1 || encoding == 2) {
                auto const bomAt = [&](size_t at) {
                    return at + 1 < payload.size() && ((payload[at] == 0xFF && payload[at + 1] == 0xFE)
                                                       || (payload[at] == 0xFE && payload[at + 1] == 0xFF));
                };
                if (payload[4] == 0 && payload.size() > 5 && payload[5] != 0 && (encoding == 1 || bomAt(5))) {
                    start = 5; // some writers end an empty description with a single zero
                } else {
                    // A zero code unit ends the description; its characters have zero bytes of their own.
                    while (start + 1 < payload.size() && (payload[start] != 0 || payload[start + 1] != 0)) start += 2;
                    start += 2;
                }
            } else {
                while (start < payload.size() && payload[start] != 0) ++start;
                ++start;
            }
            if (start >= payload.size()) return std::nullopt;

            std::uint8_t const* text = payload.data() + start;
            size_t size = payload.size() - start;
            std::u16string out;
            if (encoding == 1) { // UTF-16 with a byte order mark, big endian without one
                bool little = false;
                if (size == 1) size = 0; // Android reads a lone byte as nothing
                if (size >= 2 && ((text[0] == 0xFF && text[1] == 0xFE) || (text[0] == 0xFE && text[1] == 0xFF))) {
                    little = text[0] == 0xFF;
                    text += 2;
                    size -= 2;
                }
                out = utf16(text, size, little);
            } else if (encoding == 2) {
                out = utf16(text, size, false);
            } else if (encoding == 3) {
                out = utf8(text, size);
            } else {
                out.assign(text, text + size); // ISO 8859-1
            }
            return std::u16string(JavaText::trim(out));
        }

    } // namespace

    std::optional<std::u16string> lyrics(std::string_view path) {
        std::ifstream file(std::filesystem::path(std::u8string(path.begin(), path.end())), std::ios::binary);
        if (!file) return std::nullopt;
        auto const read = [&](std::uint8_t* to, size_t size) {
            file.read(reinterpret_cast<char*>(to), static_cast<std::streamsize>(size));
            return file.gcount() == static_cast<std::streamsize>(size);
        };

        std::uint8_t header[10];
        if (!read(header, 10) || header[0] != 'I' || header[1] != 'D' || header[2] != '3') return std::nullopt;
        std::uint8_t const version = header[3];
        std::int64_t const tagSize = syncSafe(header + 6);

        for (std::int64_t done = 0; done < tagSize;) {
            std::uint8_t frame[10];
            if (!read(frame, 10)) break;
            done += 10;
            if (frame[0] == 0) break; // padding
            std::int64_t const size = version == 4
                ? static_cast<std::int64_t>(syncSafe(frame + 4))
                : static_cast<std::int32_t>(static_cast<std::uint32_t>(frame[4]) << 24 | frame[5] << 16 | frame[6] << 8 | frame[7]);
            if (size <= 0 || size > tagSize - done) break;
            if (frame[0] == 'U' && frame[1] == 'S' && frame[2] == 'L' && frame[3] == 'T') {
                // Not allocated unless the file really is that long: the size comes from the file.
                auto const from = file.tellg();
                file.seekg(0, std::ios::end);
                auto const end = file.tellg();
                file.seekg(from);
                if (from < 0 || end < 0 || end - from < size) break;
                Bytes payload(static_cast<size_t>(size));
                if (!read(payload.data(), payload.size())) break;
                return uslt(payload);
            }
            file.seekg(size, std::ios::cur);
            if (!file) break;
            done += size;
        }
        return std::nullopt;
    }

} // namespace XIME::Media::Id3
