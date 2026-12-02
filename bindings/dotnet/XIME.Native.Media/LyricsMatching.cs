using System.Runtime.InteropServices;

namespace XIME.Interop.PInvoke.Media;

/// <summary>C# bindings for XIME's native lyrics search cleaning, scoring, and NetEase karaoke conversion.</summary>
public static unsafe class LyricsMatching
{
    public static string CleanSongTitle(string? title)
    {
        if (string.IsNullOrEmpty(title)) return string.Empty;
        IntPtr outText;
        fixed (char* ptr = title)
        {
            NativeLyrics.Check(NativeMethods.xime_clean_song_title(ptr, (nuint)title.Length, out outText));
        }
        return NativeLyrics.TakeText(outText) ?? string.Empty;
    }

    public static string CleanArtistName(string? artist)
    {
        if (string.IsNullOrEmpty(artist)) return string.Empty;
        IntPtr outText;
        fixed (char* ptr = artist)
        {
            NativeLyrics.Check(NativeMethods.xime_clean_artist_name(ptr, (nuint)artist.Length, out outText));
        }
        return NativeLyrics.TakeText(outText) ?? string.Empty;
    }

    public static string Normalize(string? text)
    {
        if (string.IsNullOrEmpty(text)) return string.Empty;
        var lower = text.ToLowerInvariant();
        IntPtr outText;
        fixed (char* ptr = lower)
        {
            NativeLyrics.Check(NativeMethods.xime_normalize_lyrics_text(ptr, (nuint)lower.Length, out outText));
        }
        return NativeLyrics.TakeText(outText) ?? string.Empty;
    }

    public static bool IsSingleTrack(string? album, string? title)
    {
        var aLower = (album ?? string.Empty).ToLowerInvariant();
        var tLower = (title ?? string.Empty).ToLowerInvariant();
        fixed (char* aPtr = aLower)
        fixed (char* tPtr = tLower)
        {
            var aStr = new NativeString { Data = aPtr, Length = (nuint)aLower.Length };
            var tStr = new NativeString { Data = tPtr, Length = (nuint)tLower.Length };
            NativeLyrics.Check(NativeMethods.xime_is_single_track(aStr, tStr, out var single));
            return single != 0;
        }
    }

    public static int MatchScore(
        string? targetTitle, string? targetArtist, string? targetAlbum, int targetDurationSec,
        string? candTitle, string? candArtist, string? candAlbum, int candDurationSec)
    {
        var tTitle = (targetTitle ?? string.Empty).ToLowerInvariant();
        var tCleanTitle = CleanSongTitle(targetTitle).ToLowerInvariant();
        var tArtist = (targetArtist ?? string.Empty).ToLowerInvariant();
        var tCleanArtist = CleanArtistName(targetArtist).ToLowerInvariant();
        var tAlbum = (targetAlbum ?? string.Empty).ToLowerInvariant();

        var cTitle = (candTitle ?? string.Empty).ToLowerInvariant();
        var cCleanTitle = CleanSongTitle(candTitle).ToLowerInvariant();
        var cArtist = (candArtist ?? string.Empty).ToLowerInvariant();
        var cCleanArtist = CleanArtistName(candArtist).ToLowerInvariant();
        var cAlbum = (candAlbum ?? string.Empty).ToLowerInvariant();

        fixed (char* pTT = tTitle)
        fixed (char* pTCT = tCleanTitle)
        fixed (char* pTA = tArtist)
        fixed (char* pTCA = tCleanArtist)
        fixed (char* pTAl = tAlbum)
        fixed (char* pCT = cTitle)
        fixed (char* pCCT = cCleanTitle)
        fixed (char* pCA = cArtist)
        fixed (char* pCCA = cCleanArtist)
        fixed (char* pCAl = cAlbum)
        {
            var target = new NativeLyricsSong
            {
                TitleLower = new NativeString { Data = pTT, Length = (nuint)tTitle.Length },
                CleanTitleLower = new NativeString { Data = pTCT, Length = (nuint)tCleanTitle.Length },
                ArtistLower = new NativeString { Data = pTA, Length = (nuint)tArtist.Length },
                CleanArtistLower = new NativeString { Data = pTCA, Length = (nuint)tCleanArtist.Length },
                AlbumLower = new NativeString { Data = pTAl, Length = (nuint)tAlbum.Length },
                DurationSec = targetDurationSec,
            };
            var cand = new NativeLyricsSong
            {
                TitleLower = new NativeString { Data = pCT, Length = (nuint)cTitle.Length },
                CleanTitleLower = new NativeString { Data = pCCT, Length = (nuint)cCleanTitle.Length },
                ArtistLower = new NativeString { Data = pCA, Length = (nuint)cArtist.Length },
                CleanArtistLower = new NativeString { Data = pCCA, Length = (nuint)cCleanArtist.Length },
                AlbumLower = new NativeString { Data = pCAl, Length = (nuint)cAlbum.Length },
                DurationSec = candDurationSec,
            };
            NativeLyrics.Check(NativeMethods.xime_lyrics_match_score(&target, &cand, out var score));
            return score;
        }
    }

    public static bool DurationReasonable(string? lrc, int durationSec)
    {
        if (string.IsNullOrEmpty(lrc)) return false;
        fixed (char* ptr = lrc)
        {
            return NativeMethods.xime_lrc_duration_reasonable(ptr, (nuint)lrc.Length, durationSec) != 0;
        }
    }

    public static bool IsWordTimed(string? lrc)
    {
        if (string.IsNullOrEmpty(lrc)) return false;
        fixed (char* ptr = lrc)
        {
            return NativeMethods.xime_lrc_is_word_timed(ptr, (nuint)lrc.Length) != 0;
        }
    }

    public static int QqCreditLines(IReadOnlyList<string> lines, string? artists)
    {
        if (lines == null || lines.Count == 0) return 0;
        var lowered = new string[lines.Count];
        var handles = new GCHandle[lines.Count];
        var nativeLines = new NativeString[lines.Count];
        var artistsLower = (artists ?? string.Empty).ToLowerInvariant();
        try
        {
            for (int i = 0; i < lines.Count; i++)
            {
                lowered[i] = (lines[i] ?? string.Empty).Trim().ToLowerInvariant();
                handles[i] = GCHandle.Alloc(lowered[i], GCHandleType.Pinned);
                nativeLines[i] = new NativeString
                {
                    Data = (char*)handles[i].AddrOfPinnedObject(),
                    Length = (nuint)lowered[i].Length,
                };
            }
            fixed (NativeString* linesPtr = nativeLines)
            fixed (char* artPtr = artistsLower)
            {
                var artStr = new NativeString { Data = artPtr, Length = (nuint)artistsLower.Length };
                return NativeMethods.xime_qq_credit_lines(linesPtr, (nuint)nativeLines.Length, artStr);
            }
        }
        finally
        {
            for (int i = 0; i < handles.Length; i++)
            {
                if (handles[i].IsAllocated) handles[i].Free();
            }
        }
    }

    public static string FormatTime(double seconds)
    {
        NativeLyrics.Check(NativeMethods.xime_format_lrc_time(seconds, out var outText));
        return NativeLyrics.TakeText(outText) ?? "00:00.00";
    }

    public static string? NeteaseToLrc(string? klyric)
    {
        if (string.IsNullOrEmpty(klyric)) return null;
        IntPtr outText;
        fixed (char* ptr = klyric)
        {
            var status = NativeMethods.xime_netease_to_lrc(ptr, (nuint)klyric.Length, out outText);
            if (status != 0) return null;
        }
        return NativeLyrics.TakeText(outText);
    }
}
