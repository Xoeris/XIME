using System.Runtime.InteropServices;

namespace XIME.Interop.PInvoke.Media;

public readonly record struct TrackEntry(long Id, string? Title, string? Artist);

/// <summary>C# bindings for XIME's native playlist/library track matcher.</summary>
public static unsafe class TrackMatcher
{
    public static int FindBestTrack(string? targetTitle, string? targetArtist, long excludeId, IReadOnlyList<TrackEntry> candidates)
    {
        if (candidates == null || candidates.Count == 0) return -1;

        var tTitle = targetTitle ?? string.Empty;
        var tArtist = targetArtist ?? string.Empty;
        var tTitleLow = tTitle.ToLowerInvariant();
        var tArtistLow = tArtist.ToLowerInvariant();

        var nativeCandidates = new NativeTrack[candidates.Count];
        var pinned = new List<GCHandle>(candidates.Count * 4);

        try
        {
            for (int i = 0; i < candidates.Count; i++)
            {
                var c = candidates[i];
                var ct = c.Title ?? string.Empty;
                var ca = c.Artist ?? string.Empty;
                var ctl = ct.ToLowerInvariant();
                var cal = ca.ToLowerInvariant();

                var h1 = GCHandle.Alloc(ct, GCHandleType.Pinned); pinned.Add(h1);
                var h2 = GCHandle.Alloc(ca, GCHandleType.Pinned); pinned.Add(h2);
                var h3 = GCHandle.Alloc(ctl, GCHandleType.Pinned); pinned.Add(h3);
                var h4 = GCHandle.Alloc(cal, GCHandleType.Pinned); pinned.Add(h4);

                nativeCandidates[i] = new NativeTrack
                {
                    Id = c.Id,
                    Title = (char*)h1.AddrOfPinnedObject(),
                    TitleLength = (nuint)ct.Length,
                    Artist = (char*)h2.AddrOfPinnedObject(),
                    ArtistLength = (nuint)ca.Length,
                    TitleLower = (char*)h3.AddrOfPinnedObject(),
                    TitleLowerLength = (nuint)ctl.Length,
                    ArtistLower = (char*)h4.AddrOfPinnedObject(),
                    ArtistLowerLength = (nuint)cal.Length,
                };
            }

            fixed (char* pTT = tTitle)
            fixed (char* pTA = tArtist)
            fixed (char* pTTL = tTitleLow)
            fixed (char* pTAL = tArtistLow)
            fixed (NativeTrack* candPtr = nativeCandidates)
            {
                var target = new NativeTrack
                {
                    Id = -1,
                    Title = pTT,
                    TitleLength = (nuint)tTitle.Length,
                    Artist = pTA,
                    ArtistLength = (nuint)tArtist.Length,
                    TitleLower = pTTL,
                    TitleLowerLength = (nuint)tTitleLow.Length,
                    ArtistLower = pTAL,
                    ArtistLowerLength = (nuint)tArtistLow.Length,
                };
                NativeLyrics.Check(NativeMethods.xime_find_best_track(&target, excludeId, candPtr, (nuint)nativeCandidates.Length, out var index));
                return (int)index;
            }
        }
        finally
        {
            foreach (var h in pinned)
            {
                if (h.IsAllocated) h.Free();
            }
        }
    }

    public static string Normalize(string? text)
    {
        if (string.IsNullOrEmpty(text)) return string.Empty;
        var lower = text.ToLowerInvariant();
        IntPtr outText;
        fixed (char* ptr = lower)
        {
            NativeLyrics.Check(NativeMethods.xime_normalize_track_text(ptr, (nuint)lower.Length, out outText));
        }
        return NativeLyrics.TakeText(outText) ?? string.Empty;
    }
}
