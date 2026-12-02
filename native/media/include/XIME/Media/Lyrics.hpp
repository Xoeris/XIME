#pragma once

#include <cstdint>
#include <string>
#include <string_view>
#include <vector>

namespace XIME::Media {

    /// Times and durations are in milliseconds; -1 means unknown. Offsets count UTF-16 units of the line's text.
    struct LyricWord {
        std::u16string text;
        std::int64_t start = -1;
        std::int64_t duration = -1;
        std::int32_t charStart = -1;
        std::int32_t charEnd = -1;
    };

    struct LyricLine {
        std::int64_t time = -1;
        std::int64_t duration = -1;
        std::u16string text;
        std::vector<LyricWord> words;
    };

    struct Lyrics {
        std::vector<LyricLine> lines;
        bool synced = false; ///< the text had at least one [mm:ss] time
    };

    /// Parses plain, LRC or word-timed (enhanced) LRC lyrics and fills in missing timings.
    Lyrics parseLrc(std::u16string_view text);

} // namespace XIME::Media
