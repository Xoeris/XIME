#pragma once

#include <cstddef>
#include <cstdint>
#include <span>
#include <string>
#include <string_view>

namespace XIME::Media {

    /**
     * A track's title and artist, both as stored and lowercased (full Unicode lowercasing, root locale, done by the
     * caller's platform).
     */
    struct TrackText {
        std::int64_t id = 0;
        std::u16string_view title, artist;
        std::u16string_view titleLower, artistLower;
    };

    /**
     * The candidate that is the same song as the target by title and artist, allowing for featured or additional
     * artists, "(Official Video)"-style qualifiers and "Artist - Title" names without an artist tag. Candidates with
     * id `excludeId` are skipped when it is not negative. Returns an index, or -1.
     */
    std::ptrdiff_t findBestTrack(TrackText const& target, std::int64_t excludeId, std::span<TrackText const> candidates);

    /// Trims and collapses runs of whitespace in an already lowercased string.
    std::u16string normalizeTrackText(std::u16string_view lowercased);

} // namespace XIME::Media
