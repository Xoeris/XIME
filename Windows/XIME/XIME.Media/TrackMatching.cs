using System;
using System.Collections.Generic;
using XIME.Core.Models;
using XIME.Interop.PInvoke.Media;

namespace XIME.Media;

/// <summary>
/// Library and playlist track matching backed by XIME's native C++ matcher (<c>xime_find_best_track</c>).
/// </summary>
public static class TrackMatching
{
    public static Track? FindBestReplacement(string? title, string? artist, string? excludeId, IReadOnlyList<Track> candidates)
    {
        if (candidates == null || candidates.Count == 0) return null;
        var entries = new TrackEntry[candidates.Count];
        long excludeNativeId = -1;
        for (int i = 0; i < candidates.Count; i++)
        {
            var c = candidates[i];
            if (!string.IsNullOrEmpty(excludeId) && string.Equals(c.Id, excludeId, StringComparison.Ordinal))
                excludeNativeId = i;
            entries[i] = new TrackEntry(i, c.Title, c.Artist);
        }
        int idx = TrackMatcher.FindBestTrack(title, artist, excludeNativeId, entries);
        return idx >= 0 && idx < candidates.Count ? candidates[idx] : null;
    }

    public static Track? FindBestReplacement(Track target, IReadOnlyList<Track> candidates)
        => FindBestReplacement(target.Title, target.Artist, target.Id, candidates);

    public static string Normalize(string? text) => TrackMatcher.Normalize(text);
}
