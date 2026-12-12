using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using XIME.Interop.PInvoke.Media;

namespace XIME.Media;

public class LyricWord
{
    public string Text { get; set; } = string.Empty;
    public long StartTime { get; set; } = -1;
    public long Duration { get; set; } = -1;
    public int CharStart { get; set; } = -1;
    public int CharEnd { get; set; } = -1;
}

public class LyricLine
{
    public long Time { get; set; }
    public string Text { get; set; } = string.Empty;
    public List<LyricWord> Words { get; set; } = new();
    public long Duration { get; set; } = -1;
}

public class LyricsData
{
    public List<LyricLine> Lines { get; set; } = new();
    public bool IsSynced { get; set; }

    /// <summary>
    /// Parses plain text, LRC, word-timed Enhanced LRC, or TTML XML using XIME's native C++ parser.
    /// </summary>
    public static LyricsData Parse(string? rawLyrics)
    {
        var result = new LyricsData();
        if (string.IsNullOrWhiteSpace(rawLyrics))
            return result;

        var trimmed = rawLyrics.TrimStart();
        string toParse = rawLyrics;
        if (trimmed.StartsWith("<tt", StringComparison.OrdinalIgnoreCase)
            || (trimmed.StartsWith("<?xml", StringComparison.OrdinalIgnoreCase)
                && trimmed.Contains("<tt", StringComparison.OrdinalIgnoreCase)))
        {
            toParse = NativeLyrics.ConvertTtml(rawLyrics, LyricsOutputFormat.EnhancedLrc)
                ?? NativeLyrics.ConvertTtml(rawLyrics, LyricsOutputFormat.Lrc)
                ?? NativeLyrics.ConvertTtml(rawLyrics, LyricsOutputFormat.Plain)
                ?? rawLyrics;
        }

        var parsed = NativeLyrics.ParseLrc(toParse);
        result.IsSynced = parsed.Synced;
        result.Lines = new List<LyricLine>(parsed.Lines.Count);
        foreach (var line in parsed.Lines)
        {
            var words = new List<LyricWord>(line.Words.Count);
            foreach (var w in line.Words)
            {
                words.Add(new LyricWord
                {
                    Text = w.Text,
                    StartTime = w.Start,
                    Duration = w.Duration,
                    CharStart = w.CharStart,
                    CharEnd = w.CharEnd,
                });
            }
            result.Lines.Add(new LyricLine
            {
                Time = line.Time,
                Duration = line.Duration,
                Text = line.Text,
                Words = words,
            });
        }
        return result;
    }

    public int GetLineIndexForTime(long timeMs)
    {
        if (Lines.Count == 0) return -1;
        int low = 0, high = Lines.Count - 1;
        while (low <= high)
        {
            int mid = low + (high - low) / 2;
            if (Lines[mid].Time <= timeMs) low = mid + 1;
            else high = mid - 1;
        }
        return Math.Max(0, low - 1);
    }

    public static bool IsWordTimed(string? rawLyrics) => LyricsMatching.IsWordTimed(rawLyrics);

    /// <summary>
    /// Looks for a sidecar .ttml, .lrc, or .txt lyrics file next to the audio track.
    /// </summary>
    public static string? TryFindLrcFile(string? trackPath)
    {
        if (string.IsNullOrEmpty(trackPath)) return null;
        try
        {
            string? dir = Path.GetDirectoryName(trackPath);
            string baseName = Path.GetFileNameWithoutExtension(trackPath);
            if (string.IsNullOrEmpty(dir) || string.IsNullOrEmpty(baseName)) return null;

            foreach (var ext in new[] { ".ttml", ".lrc", ".txt" })
            {
                string candidate = Path.Combine(dir, baseName + ext);
                if (File.Exists(candidate)) return File.ReadAllText(candidate);
            }

            if (Directory.Exists(dir))
            {
                foreach (var ext in new[] { ".ttml", ".lrc", ".txt" })
                {
                    foreach (var f in Directory.EnumerateFiles(dir))
                    {
                        if (string.Equals(Path.GetExtension(f), ext, StringComparison.OrdinalIgnoreCase)
                            && string.Equals(Path.GetFileNameWithoutExtension(f), baseName, StringComparison.OrdinalIgnoreCase))
                        {
                            return File.ReadAllText(f);
                        }
                    }
                }
            }
        }
        catch { }
        return null;
    }

    /// <summary>
    /// Reads embedded lyrics from an audio file: tries XIME's native ID3v2 USLT reader first,
    /// then falls back to TagLibSharp for FLAC/M4A/Ogg/Opus containers.
    /// </summary>
    public static string? ReadEmbedded(string? trackPath)
    {
        if (string.IsNullOrEmpty(trackPath) || !File.Exists(trackPath)) return null;
        try
        {
            var id3 = NativeLyrics.ReadId3Lyrics(trackPath);
            if (!string.IsNullOrWhiteSpace(id3)) return id3;
        }
        catch { }

        try
        {
            using var tf = TagLib.File.Create(trackPath);
            var embedded = tf.Tag?.Lyrics;
            if (!string.IsNullOrWhiteSpace(embedded)) return embedded;
        }
        catch { }

        return null;
    }

    /// <summary>
    /// Resolves local lyrics for a track using XIME's priority order:
    /// word-timed sidecar > word-timed embedded > line-synced sidecar > line-synced embedded > plain.
    /// </summary>
    public static string? ReadLocal(string? trackPath, string? cachedLyrics = null)
    {
        string? sidecar = TryFindLrcFile(trackPath);
        if (!string.IsNullOrWhiteSpace(sidecar) && IsWordTimed(sidecar))
            return sidecar;

        string? embedded = !string.IsNullOrWhiteSpace(cachedLyrics) ? cachedLyrics : ReadEmbedded(trackPath);
        if (!string.IsNullOrWhiteSpace(embedded) && IsWordTimed(embedded))
            return embedded;

        if (!string.IsNullOrWhiteSpace(sidecar))
        {
            var parsedSidecar = Parse(sidecar);
            if (parsedSidecar.IsSynced) return sidecar;
        }

        if (!string.IsNullOrWhiteSpace(embedded))
        {
            var parsedEmbedded = Parse(embedded);
            if (parsedEmbedded.IsSynced) return embedded;
        }

        return !string.IsNullOrWhiteSpace(sidecar) ? sidecar : embedded;
    }
}
