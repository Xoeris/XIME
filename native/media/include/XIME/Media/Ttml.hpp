#pragma once

#include <cstdint>
#include <optional>
#include <string>
#include <string_view>
#include <vector>

namespace XIME::Media {

    /// A run of text; start and end are -1 when untimed.
    struct TtmlUnit {
        std::u16string text;
        std::int64_t start = -1;
        std::int64_t end = -1;
        bool background = false; ///< background vocals
    };

    struct TtmlLine {
        std::int64_t start = 0;
        std::int64_t end = 0;
        std::optional<std::u16string> singer;
        std::optional<std::u16string> section;
        std::vector<TtmlUnit> units;
        std::u16string fullText;
    };

    /// Lines of TTML lyrics. Like the Java parser it replaces, it keeps the lines completed before any XML error.
    std::vector<TtmlLine> parseTtml(std::u16string_view xml);

    enum class LyricsFormat { Plain, Lrc, EnhancedLrc };

    /// Nothing when there are no lines, or for EnhancedLrc when nothing is word timed.
    std::optional<std::u16string> formatTtml(std::vector<TtmlLine> const& lines, LyricsFormat format);

} // namespace XIME::Media
