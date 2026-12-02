#pragma once

#include <cstdint>
#include <optional>
#include <span>
#include <string>
#include <string_view>

// Cleaning, ranking and converting lyrics search results. Text is UTF-16. "Lower" arguments are already lowercased
// (full Unicode lowercasing, root locale) by the caller's platform.
namespace XIME::Media::LyricsSearch {

    /// Drops "(Official Video)"-style tags, a trailing "feat. ..." and a leading track number.
    std::u16string cleanSongTitle(std::u16string_view title);

    /// The first artist, without featured ones.
    std::u16string cleanArtistName(std::u16string_view artist);

    /// Letters, digits and CJK only, brackets removed, single spaces.
    std::u16string normalize(std::u16string_view lowercased);

    bool isSingleTrack(std::u16string_view albumLower, std::u16string_view titleLower);

    struct Song {
        std::u16string_view titleLower;
        std::u16string_view cleanTitleLower;  ///< cleanSongTitle of the title, lowercased
        std::u16string_view artistLower;
        std::u16string_view cleanArtistLower; ///< cleanArtistName of the artist, lowercased
        std::u16string_view albumLower;
        std::int32_t durationSec = 0;         ///< 0 or less if unknown
    };

    /// 0 to 100, or -1 for a different title or artist, or durations more than 8 s apart.
    int matchScore(Song const& target, Song const& candidate);

    /// Whether the last [mm:ss.xx] time fits a track of this length.
    bool durationReasonable(std::u16string_view lrc, std::int32_t durationSec) noexcept;

    /// Whether there are <mm:ss.xx> word times.
    bool isWordTimed(std::u16string_view lrc) noexcept;

    /// How many opening QQ Music lines are credits. `textsLower` are trimmed lines.
    int qqCreditLines(std::span<std::u16string_view const> textsLower, std::u16string_view artistsLower) noexcept;

    /// mm:ss.cc
    std::u16string formatTime(double seconds);

    /**
     * NetEase word-timed lyrics ("yrc" or "klyric", each tag timing the word after it) as word-timed LRC. Empty if no line has word times; no value if a word time is too large
     * to read.
     */
    std::optional<std::u16string> neteaseToLrc(std::u16string_view klyric);

} // namespace XIME::Media::LyricsSearch
