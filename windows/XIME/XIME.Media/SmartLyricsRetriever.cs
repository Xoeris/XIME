using System;
using System.Collections.Concurrent;
using System.Collections.Generic;
using System.Globalization;
using System.Net.Http;
using System.Text;
using System.Text.Json;
using System.Text.RegularExpressions;
using System.Threading;
using System.Threading.Tasks;
using XIME.Interop.PInvoke.Media;

namespace XIME.Media;

/// <summary>
/// Multi-provider lyrics retriever backed by XIME's native C++ matching, TTML, and NetEase karaoke engines.
/// </summary>
public static class SmartLyricsRetriever
{
    private static readonly string[] LyricsPlusMirrors =
    {
        "https://lyricsplus.prjktla.my.id",
        "https://lyricsplus.prjktla.workers.dev",
        "https://lyrics-plus-backend.vercel.app",
        "https://lyricsplus.onrender.com",
    };

    private static readonly string[] LyricsPlusGroup1 = { "apple", "musixmatch-word" };
    private static readonly string[] LyricsPlusGroup2 = { "qq", "kugou", "netease" };

    private static readonly HttpClient Http = CreateClient();
    private static readonly ConcurrentDictionary<string, string> Cache = new(StringComparer.OrdinalIgnoreCase);

    private static long _lyricsPlusDownUntilMs;
    private const long LyricsPlusCooldownMs = 10L * 60 * 1000;

    private static HttpClient CreateClient()
    {
        var client = new HttpClient { Timeout = TimeSpan.FromSeconds(10) };
        client.DefaultRequestHeaders.TryAddWithoutValidation("User-Agent", "Musify/1.0 (XIME)");
        return client;
    }

    public static bool IsWordByWord(string? lrc) => LyricsMatching.IsWordTimed(lrc);
    public static bool IsWordByWordLrc(string? lrc) => LyricsMatching.IsWordTimed(lrc);

    public static Task<string?> FetchLyricsAsync(
        string? title,
        string? artist,
        string? album,
        double durationSec,
        CancellationToken ct)
        => FetchLyricsAsync(title, artist, album, durationSec, true, ct);

    public static string StripTimestamps(string lrc)
    {
        if (string.IsNullOrWhiteSpace(lrc)) return string.Empty;
        var parsed = NativeLyrics.ParseLrc(lrc);
        if (parsed.Lines.Count == 0) return string.Empty;
        var sb = new StringBuilder();
        foreach (var line in parsed.Lines)
        {
            if (sb.Length > 0) sb.Append('\n');
            sb.Append(line.Text);
        }
        return sb.ToString();
    }

    public static async Task<string?> FetchLyricsAsync(
        string? title,
        string? artist,
        string? album = null,
        double durationSec = 0,
        bool preferWordByWord = true,
        CancellationToken ct = default)
    {
        if (string.IsNullOrWhiteSpace(title)) return null;

        string t = title.Trim();
        string a = (artist ?? "").Trim();
        string al = (album ?? "").Trim();
        int dur = (int)Math.Round(durationSec);

        string cacheKey = $"{t.ToLowerInvariant()}|{a.ToLowerInvariant()}|{dur / 5}";
        if (Cache.TryGetValue(cacheKey, out var cached) && !string.IsNullOrWhiteSpace(cached))
            return cached;

        string? bestFallback = null;

        // Priority 1: LyricsPlus Group 1 (Apple Music, Musixmatch Word)
        try
        {
            var lp1 = await FetchFromLyricsPlusAsync(t, a, al, dur, LyricsPlusGroup1, ct);
            if (!string.IsNullOrWhiteSpace(lp1))
            {
                if (IsWordByWord(lp1) || !preferWordByWord) { Cache[cacheKey] = lp1; return lp1; }
                bestFallback ??= lp1;
            }
        }
        catch { }

        // Priority 2: Apple Music TTML via iTunes + Paxsenix
        try
        {
            var am = await FetchFromAppleMusicAsync(t, a, al, dur, ct);
            if (!string.IsNullOrWhiteSpace(am))
            {
                if (IsWordByWord(am) || !preferWordByWord) { Cache[cacheKey] = am; return am; }
                bestFallback ??= am;
            }
        }
        catch { }

        // Priority 3: LyricsPlus Group 2 (QQ, Kugou, NetEase)
        try
        {
            var lp2 = await FetchFromLyricsPlusAsync(t, a, al, dur, LyricsPlusGroup2, ct);
            if (!string.IsNullOrWhiteSpace(lp2))
            {
                if (IsWordByWord(lp2) || !preferWordByWord) { Cache[cacheKey] = lp2; return lp2; }
                bestFallback ??= lp2;
            }
        }
        catch { }

        // Priority 4: LRCLIB (exact + scored search)
        try
        {
            var lrc = await FetchFromLrclibAsync(t, a, al, dur, ct);
            if (!string.IsNullOrWhiteSpace(lrc))
            {
                if (IsWordByWord(lrc) || !preferWordByWord) { Cache[cacheKey] = lrc; return lrc; }
                bestFallback ??= lrc;
            }
        }
        catch { }

        // Priority 5: NetEase Cloud Music (supports yrc/klyric word-by-word via native NeteaseToLrc)
        try
        {
            var ne = await FetchFromNeteaseAsync(t, a, al, dur, ct);
            if (!string.IsNullOrWhiteSpace(ne))
            {
                if (IsWordByWord(ne) || !preferWordByWord) { Cache[cacheKey] = ne; return ne; }
                bestFallback ??= ne;
            }
        }
        catch { }

        // Priority 6: QQ Music direct
        try
        {
            var qq = await FetchFromQqMusicAsync(t, a, al, dur, ct);
            if (!string.IsNullOrWhiteSpace(qq))
            {
                if (IsWordByWord(qq) || !preferWordByWord) { Cache[cacheKey] = qq; return qq; }
                bestFallback ??= qq;
            }
        }
        catch { }

        // Priority 7: Cleaned-title retry on LRCLIB + NetEase
        string cleanedTitle = LyricsMatching.CleanSongTitle(t);
        if (!string.IsNullOrWhiteSpace(cleanedTitle) && !string.Equals(cleanedTitle, t, StringComparison.OrdinalIgnoreCase))
        {
            try
            {
                var lrc = await FetchFromLrclibAsync(cleanedTitle, a, al, dur, ct);
                if (!string.IsNullOrWhiteSpace(lrc))
                {
                    if (IsWordByWord(lrc) || !preferWordByWord) { Cache[cacheKey] = lrc; return lrc; }
                    bestFallback ??= lrc;
                }
            }
            catch { }

            try
            {
                var ne = await FetchFromNeteaseAsync(cleanedTitle, a, al, dur, ct);
                if (!string.IsNullOrWhiteSpace(ne))
                {
                    if (IsWordByWord(ne) || !preferWordByWord) { Cache[cacheKey] = ne; return ne; }
                    bestFallback ??= ne;
                }
            }
            catch { }
        }

        if (!string.IsNullOrWhiteSpace(bestFallback))
            Cache[cacheKey] = bestFallback;
        return bestFallback;
    }

    private static async Task<string?> FetchFromLyricsPlusAsync(
        string title, string artist, string album, int durationSec, string[] sources, CancellationToken ct)
    {
        if (Environment.TickCount64 < Interlocked.Read(ref _lyricsPlusDownUntilMs))
            return null;

        string srcParam = string.Join(",", sources);
        var qs = new StringBuilder();
        qs.Append("title=").Append(Uri.EscapeDataString(title));
        if (!string.IsNullOrWhiteSpace(artist)) qs.Append("&artist=").Append(Uri.EscapeDataString(artist));
        if (!string.IsNullOrWhiteSpace(album)) qs.Append("&album=").Append(Uri.EscapeDataString(album));
        if (durationSec > 0) qs.Append("&duration=").Append(durationSec);
        qs.Append("&source=").Append(Uri.EscapeDataString(srcParam));

        int failedMirrors = 0;
        foreach (var mirror in LyricsPlusMirrors)
        {
            if (ct.IsCancellationRequested) return null;
            try
            {
                using var cts = CancellationTokenSource.CreateLinkedTokenSource(ct);
                cts.CancelAfter(TimeSpan.FromSeconds(7));
                using var resp = await Http.GetAsync($"{mirror}/v2/lyrics/get?{qs}", cts.Token);
                if (!resp.IsSuccessStatusCode)
                {
                    if ((int)resp.StatusCode >= 500 || (int)resp.StatusCode == 429) failedMirrors++;
                    continue;
                }
                string body = await resp.Content.ReadAsStringAsync(cts.Token);
                if (string.IsNullOrWhiteSpace(body)) continue;
                var converted = ParseLyricsPlusJson(body, title, artist, durationSec);
                if (!string.IsNullOrWhiteSpace(converted)) return converted;
            }
            catch (OperationCanceledException) when (!ct.IsCancellationRequested) { failedMirrors++; }
            catch (HttpRequestException) { failedMirrors++; }
            catch { }
        }

        if (failedMirrors >= LyricsPlusMirrors.Length)
            Interlocked.Exchange(ref _lyricsPlusDownUntilMs, Environment.TickCount64 + LyricsPlusCooldownMs);

        return null;
    }

    private static readonly string[] VariantKeywords =
    {
        "remix", "bootleg", "vip", "rework", "mashup", "nightcore",
        "sped up", "speed up", "slowed", "reverb", "acoustic", "live",
        "instrumental", "karaoke", "cover", "8d", "lofi", "lo-fi",
        "dj ", " edit", "(edit", "[edit", " mix", "(mix", "[mix"
    };

    private static bool HasVariantMismatch(string requestedTitle, string candidateTitle)
    {
        if (string.IsNullOrWhiteSpace(candidateTitle)) return false;
        var req = requestedTitle.ToLowerInvariant();
        var cand = candidateTitle.ToLowerInvariant();
        foreach (var kw in VariantKeywords)
        {
            if (cand.Contains(kw, StringComparison.Ordinal) && !req.Contains(kw, StringComparison.Ordinal))
                return true;
        }
        return false;
    }

    private static string? ParseLyricsPlusJson(string json, string requestedTitle, string artist, int durationSec)
    {
        using var doc = JsonDocument.Parse(json);
        var root = doc.RootElement;
        if (root.ValueKind != JsonValueKind.Object) return null;

        string source = "";
        if (root.TryGetProperty("metadata", out var meta) && meta.ValueKind == JsonValueKind.Object)
        {
            if (meta.TryGetProperty("source", out var srcEl) && srcEl.ValueKind == JsonValueKind.String)
                source = srcEl.GetString() ?? "";

            string metaTitle = meta.TryGetProperty("title", out var mtEl) && mtEl.ValueKind == JsonValueKind.String
                ? mtEl.GetString() ?? "" : "";
            string metaArtist = meta.TryGetProperty("artist", out var maEl) && maEl.ValueKind == JsonValueKind.String
                ? maEl.GetString() ?? "" : "";

            if (HasVariantMismatch(requestedTitle, metaTitle))
                return null;

            if (!string.IsNullOrWhiteSpace(metaTitle))
            {
                double metaDurRaw = GetDouble(meta, "duration");
                int metaDurSec = metaDurRaw > 10000 ? (int)Math.Round(metaDurRaw / 1000.0) : (int)Math.Round(metaDurRaw);
                if (durationSec > 0 && metaDurSec > 0 && Math.Abs(metaDurSec - durationSec) > 4)
                    return null;
                if (!string.IsNullOrWhiteSpace(artist) && !string.IsNullOrWhiteSpace(metaArtist))
                {
                    double score = LyricsMatching.MatchScore(requestedTitle, artist, "", durationSec, metaTitle, metaArtist, "", metaDurSec);
                    if (score < 0.45)
                        return null;
                }
            }
        }

        if (!root.TryGetProperty("lyrics", out var lyricsArr) || lyricsArr.ValueKind != JsonValueKind.Array)
            return null;

        var rawLines = new List<JsonElement>();
        var plainTexts = new List<string>();
        foreach (var item in lyricsArr.EnumerateArray())
        {
            if (item.ValueKind != JsonValueKind.Object) continue;
            rawLines.Add(item);
            string text = item.TryGetProperty("text", out var tEl) && tEl.ValueKind == JsonValueKind.String
                ? tEl.GetString() ?? "" : "";
            plainTexts.Add(text);
        }
        if (rawLines.Count == 0) return null;

        int skip = source.Contains("qq", StringComparison.OrdinalIgnoreCase)
            ? LyricsMatching.QqCreditLines(plainTexts, artist)
            : 0;

        var sb = new StringBuilder();
        for (int i = skip; i < rawLines.Count; i++)
        {
            var line = rawLines[i];
            double lineTime = GetDouble(line, "time") / 1000.0;
            string lineText = line.TryGetProperty("text", out var tEl) && tEl.ValueKind == JsonValueKind.String
                ? tEl.GetString() ?? "" : "";

            JsonElement wordsArr = default;
            bool hasWords = (line.TryGetProperty("syllabus", out wordsArr) && wordsArr.ValueKind == JsonValueKind.Array && wordsArr.GetArrayLength() > 0)
                || (line.TryGetProperty("words", out wordsArr) && wordsArr.ValueKind == JsonValueKind.Array && wordsArr.GetArrayLength() > 0);

            if (hasWords)
            {
                double firstBegin = GetDouble(wordsArr[0], "time") / 1000.0;
                bool hasOffsetBug = firstBegin >= lineTime + 2.0 && lineTime > 0;
                double baseTime = hasOffsetBug ? firstBegin : lineTime;

                sb.Append('[').Append(LyricsMatching.FormatTime(baseTime)).Append(']');
                double lastEnd = baseTime;
                foreach (var w in wordsArr.EnumerateArray())
                {
                    double wStart = GetDouble(w, "time") / 1000.0;
                    double wDur = GetDouble(w, "duration") / 1000.0;
                    string wText = w.TryGetProperty("text", out var wt) && wt.ValueKind == JsonValueKind.String
                        ? wt.GetString() ?? "" : "";
                    sb.Append('<').Append(LyricsMatching.FormatTime(wStart)).Append('>').Append(wText);
                    if (wStart + wDur > lastEnd) lastEnd = wStart + wDur;
                }
                sb.Append('<').Append(LyricsMatching.FormatTime(lastEnd)).Append(">\n");
            }
            else if (!string.IsNullOrWhiteSpace(lineText))
            {
                sb.Append('[').Append(LyricsMatching.FormatTime(lineTime)).Append(']').Append(lineText).Append('\n');
            }
        }

        string result = sb.ToString().Trim();
        if (string.IsNullOrEmpty(result)) return null;
        if (durationSec > 0 && !LyricsMatching.DurationReasonable(result, durationSec)) return null;
        return result;
    }

    private static async Task<string?> FetchFromAppleMusicAsync(
        string title, string artist, string album, int durationSec, CancellationToken ct)
    {
        string term = string.IsNullOrWhiteSpace(artist) ? title : $"{artist} {title}";
        using var resp = await Http.GetAsync(
            $"https://itunes.apple.com/search?entity=song&limit=5&term={Uri.EscapeDataString(term)}", ct);
        if (!resp.IsSuccessStatusCode) return null;

        using var doc = JsonDocument.Parse(await resp.Content.ReadAsStringAsync(ct));
        if (!doc.RootElement.TryGetProperty("results", out var results) || results.ValueKind != JsonValueKind.Array)
            return null;

        long bestId = 0;
        int bestScore = 59;
        foreach (var item in results.EnumerateArray())
        {
            if (!item.TryGetProperty("trackId", out var idEl) || !idEl.TryGetInt64(out var trackId)) continue;
            string cTitle = item.TryGetProperty("trackName", out var tn) ? tn.GetString() ?? "" : "";
            string cArtist = item.TryGetProperty("artistName", out var an) ? an.GetString() ?? "" : "";
            string cAlbum = item.TryGetProperty("collectionName", out var cn) ? cn.GetString() ?? "" : "";
            int cDur = item.TryGetProperty("trackTimeMillis", out var tm) && tm.TryGetInt64(out var ms) ? (int)(ms / 1000) : 0;

            int score = LyricsMatching.MatchScore(title, artist, album, durationSec, cTitle, cArtist, cAlbum, cDur);
            if (score > bestScore)
            {
                bestScore = score;
                bestId = trackId;
            }
        }
        if (bestId == 0) return null;

        using var paxResp = await Http.GetAsync(
            $"https://lyrics.paxsenix.org/apple-music/lyrics?ttml=true&id={bestId}", ct);
        if (!paxResp.IsSuccessStatusCode) return null;

        string body = await paxResp.Content.ReadAsStringAsync(ct);
        if (string.IsNullOrWhiteSpace(body)) return null;

        string? ttml = null;
        string trimmed = body.TrimStart();
        if (trimmed.StartsWith("<tt", StringComparison.OrdinalIgnoreCase) || trimmed.StartsWith("<?xml", StringComparison.OrdinalIgnoreCase))
        {
            ttml = body;
        }
        else if (trimmed.StartsWith('{'))
        {
            using var pdoc = JsonDocument.Parse(body);
            var root = pdoc.RootElement;
            if (root.TryGetProperty("ttmlContent", out var c1) && c1.ValueKind == JsonValueKind.String) ttml = c1.GetString();
            else if (root.TryGetProperty("ttml", out var c2) && c2.ValueKind == JsonValueKind.String) ttml = c2.GetString();
            else if (root.TryGetProperty("content", out var c3) && c3.ValueKind == JsonValueKind.String) ttml = c3.GetString();
        }

        if (string.IsNullOrWhiteSpace(ttml)) return null;
        string? lrc = NativeLyrics.ConvertTtml(ttml, LyricsOutputFormat.EnhancedLrc)
            ?? NativeLyrics.ConvertTtml(ttml, LyricsOutputFormat.Lrc);
        if (!string.IsNullOrWhiteSpace(lrc) && (durationSec <= 0 || LyricsMatching.DurationReasonable(lrc, durationSec)))
            return lrc;
        return null;
    }

    private static async Task<string?> FetchFromLrclibAsync(
        string title, string artist, string album, int durationSec, CancellationToken ct)
    {
        // Exact lookup first
        if (!string.IsNullOrWhiteSpace(artist))
        {
            var qs = new StringBuilder();
            qs.Append("track_name=").Append(Uri.EscapeDataString(title));
            qs.Append("&artist_name=").Append(Uri.EscapeDataString(artist));
            if (!string.IsNullOrWhiteSpace(album)) qs.Append("&album_name=").Append(Uri.EscapeDataString(album));
            if (durationSec > 0) qs.Append("&duration=").Append(durationSec);
            try
            {
                using var resp = await Http.GetAsync($"https://lrclib.net/api/get?{qs}", ct);
                if (resp.IsSuccessStatusCode)
                {
                    using var doc = JsonDocument.Parse(await resp.Content.ReadAsStringAsync(ct));
                    var synced = doc.RootElement.TryGetProperty("syncedLyrics", out var sl) && sl.ValueKind == JsonValueKind.String
                        ? sl.GetString() : null;
                    if (!string.IsNullOrWhiteSpace(synced) && (durationSec <= 0 || LyricsMatching.DurationReasonable(synced, durationSec)))
                        return synced;
                }
            }
            catch { }
        }

        // Scored search fallback
        string q = string.IsNullOrWhiteSpace(artist) ? title : $"{artist} {title}";
        using var sResp = await Http.GetAsync($"https://lrclib.net/api/search?q={Uri.EscapeDataString(q)}", ct);
        if (!sResp.IsSuccessStatusCode) return null;

        using var sDoc = JsonDocument.Parse(await sResp.Content.ReadAsStringAsync(ct));
        if (sDoc.RootElement.ValueKind != JsonValueKind.Array) return null;

        string? bestWbw = null; int bestWbwScore = 59;
        string? bestLine = null; int bestLineScore = 59;

        foreach (var item in sDoc.RootElement.EnumerateArray())
        {
            var synced = item.TryGetProperty("syncedLyrics", out var sl) && sl.ValueKind == JsonValueKind.String
                ? sl.GetString() : null;
            if (string.IsNullOrWhiteSpace(synced)) continue;
            if (durationSec > 0 && !LyricsMatching.DurationReasonable(synced, durationSec)) continue;

            string cTitle = item.TryGetProperty("trackName", out var tn) ? tn.GetString() ?? "" : "";
            string cArtist = item.TryGetProperty("artistName", out var an) ? an.GetString() ?? "" : "";
            string cAlbum = item.TryGetProperty("albumName", out var cn) ? cn.GetString() ?? "" : "";
            int cDur = item.TryGetProperty("duration", out var dEl) && dEl.TryGetDouble(out var dVal) ? (int)Math.Round(dVal) : 0;

            int score = LyricsMatching.MatchScore(title, artist, album, durationSec, cTitle, cArtist, cAlbum, cDur);
            if (IsWordByWord(synced))
            {
                if (score > bestWbwScore) { bestWbwScore = score; bestWbw = synced; }
            }
            else if (score > bestLineScore)
            {
                bestLineScore = score; bestLine = synced;
            }
        }
        return bestWbw ?? bestLine;
    }

    private static async Task<string?> FetchFromNeteaseAsync(
        string title, string artist, string album, int durationSec, CancellationToken ct)
    {
        string q = string.IsNullOrWhiteSpace(artist) ? title : $"{artist} {title}";
        using var req = new HttpRequestMessage(HttpMethod.Get,
            $"https://music.163.com/api/search/get?s={Uri.EscapeDataString(q)}&type=1&limit=5");
        req.Headers.TryAddWithoutValidation("Referer", "https://music.163.com");
        using var resp = await Http.SendAsync(req, ct);
        if (!resp.IsSuccessStatusCode) return null;

        using var doc = JsonDocument.Parse(await resp.Content.ReadAsStringAsync(ct));
        if (!doc.RootElement.TryGetProperty("result", out var res)
            || !res.TryGetProperty("songs", out var songs)
            || songs.ValueKind != JsonValueKind.Array)
            return null;

        long bestId = 0;
        int bestScore = 59;
        foreach (var song in songs.EnumerateArray())
        {
            if (!song.TryGetProperty("id", out var idEl) || !idEl.TryGetInt64(out var id)) continue;
            string cTitle = song.TryGetProperty("name", out var nEl) ? nEl.GetString() ?? "" : "";
            string cArtist = "";
            if (song.TryGetProperty("artists", out var aArr) && aArr.ValueKind == JsonValueKind.Array && aArr.GetArrayLength() > 0)
                cArtist = aArr[0].TryGetProperty("name", out var an) ? an.GetString() ?? "" : "";
            string cAlbum = song.TryGetProperty("album", out var alEl) && alEl.ValueKind == JsonValueKind.Object
                && alEl.TryGetProperty("name", out var aln) ? aln.GetString() ?? "" : "";
            int cDur = song.TryGetProperty("duration", out var dEl) && dEl.TryGetInt64(out var ms) ? (int)(ms / 1000) : 0;

            int score = LyricsMatching.MatchScore(title, artist, album, durationSec, cTitle, cArtist, cAlbum, cDur);
            if (score > bestScore) { bestScore = score; bestId = id; }
        }
        if (bestId == 0) return null;

        using var lReq = new HttpRequestMessage(HttpMethod.Get,
            $"https://music.163.com/api/song/lyric?os=pc&id={bestId}&lv=-1&kv=-1&tv=-1&yv=-1");
        lReq.Headers.TryAddWithoutValidation("Referer", "https://music.163.com");
        using var lResp = await Http.SendAsync(lReq, ct);
        if (!lResp.IsSuccessStatusCode) return null;

        using var lDoc = JsonDocument.Parse(await lResp.Content.ReadAsStringAsync(ct));
        var root = lDoc.RootElement;

        // Try word-timed yrc / klyric first via native NeteaseToLrc
        foreach (var field in new[] { "yrc", "klyric" })
        {
            if (root.TryGetProperty(field, out var obj) && obj.ValueKind == JsonValueKind.Object
                && obj.TryGetProperty("lyric", out var lEl) && lEl.ValueKind == JsonValueKind.String)
            {
                var raw = lEl.GetString();
                if (!string.IsNullOrWhiteSpace(raw) && !raw.Contains("纯音乐，请欣赏"))
                {
                    var converted = LyricsMatching.NeteaseToLrc(raw);
                    if (!string.IsNullOrWhiteSpace(converted) && (durationSec <= 0 || LyricsMatching.DurationReasonable(converted, durationSec)))
                        return converted;
                }
            }
        }

        if (root.TryGetProperty("lrc", out var lrcObj) && lrcObj.ValueKind == JsonValueKind.Object
            && lrcObj.TryGetProperty("lyric", out var lrcEl) && lrcEl.ValueKind == JsonValueKind.String)
        {
            var raw = lrcEl.GetString();
            if (!string.IsNullOrWhiteSpace(raw) && !raw.Contains("纯音乐，请欣赏")
                && (durationSec <= 0 || LyricsMatching.DurationReasonable(raw, durationSec)))
                return raw;
        }
        return null;
    }

    private static async Task<string?> FetchFromQqMusicAsync(
        string title, string artist, string album, int durationSec, CancellationToken ct)
    {
        string q = string.IsNullOrWhiteSpace(artist) ? title : $"{artist} {title}";
        using var req = new HttpRequestMessage(HttpMethod.Get,
            $"https://c.y.qq.com/soso/fcgi-bin/client_search_cp?w={Uri.EscapeDataString(q)}&format=json&n=5");
        req.Headers.TryAddWithoutValidation("Referer", "https://y.qq.com/");
        using var resp = await Http.SendAsync(req, ct);
        if (!resp.IsSuccessStatusCode) return null;

        using var doc = JsonDocument.Parse(await resp.Content.ReadAsStringAsync(ct));
        if (!doc.RootElement.TryGetProperty("data", out var data)
            || !data.TryGetProperty("song", out var songObj)
            || !songObj.TryGetProperty("list", out var list)
            || list.ValueKind != JsonValueKind.Array)
            return null;

        string? bestMid = null;
        int bestScore = 59;
        foreach (var item in list.EnumerateArray())
        {
            string? mid = item.TryGetProperty("songmid", out var mEl) ? mEl.GetString() : null;
            if (string.IsNullOrWhiteSpace(mid)) continue;
            string cTitle = item.TryGetProperty("songname", out var nEl) ? nEl.GetString() ?? "" : "";
            string cArtist = "";
            if (item.TryGetProperty("singer", out var sArr) && sArr.ValueKind == JsonValueKind.Array && sArr.GetArrayLength() > 0)
                cArtist = sArr[0].TryGetProperty("name", out var sn) ? sn.GetString() ?? "" : "";
            string cAlbum = item.TryGetProperty("albumname", out var alEl) ? alEl.GetString() ?? "" : "";
            int cDur = item.TryGetProperty("interval", out var dEl) && dEl.TryGetInt32(out var sec) ? sec : 0;

            int score = LyricsMatching.MatchScore(title, artist, album, durationSec, cTitle, cArtist, cAlbum, cDur);
            if (score > bestScore) { bestScore = score; bestMid = mid; }
        }
        if (string.IsNullOrWhiteSpace(bestMid)) return null;

        using var lReq = new HttpRequestMessage(HttpMethod.Get,
            $"https://c.y.qq.com/lyric/fcgi-bin/fcg_query_lyric_new.fcg?songmid={Uri.EscapeDataString(bestMid)}&format=json&nobase64=0");
        lReq.Headers.TryAddWithoutValidation("Referer", "https://y.qq.com/");
        using var lResp = await Http.SendAsync(lReq, ct);
        if (!lResp.IsSuccessStatusCode) return null;

        using var lDoc = JsonDocument.Parse(await lResp.Content.ReadAsStringAsync(ct));
        if (!lDoc.RootElement.TryGetProperty("lyric", out var b64El) || b64El.ValueKind != JsonValueKind.String)
            return null;
        var b64 = b64El.GetString();
        if (string.IsNullOrWhiteSpace(b64)) return null;

        string decoded = Encoding.UTF8.GetString(Convert.FromBase64String(b64));
        if (string.IsNullOrWhiteSpace(decoded)) return null;
        if (durationSec > 0 && !LyricsMatching.DurationReasonable(decoded, durationSec)) return null;
        return decoded;
    }

    private static double GetDouble(JsonElement el, string prop)
    {
        if (!el.TryGetProperty(prop, out var v)) return 0;
        if (v.ValueKind == JsonValueKind.Number && v.TryGetDouble(out var d)) return d;
        if (v.ValueKind == JsonValueKind.String && double.TryParse(v.GetString(), NumberStyles.Float, CultureInfo.InvariantCulture, out d)) return d;
        return 0;
    }
}
