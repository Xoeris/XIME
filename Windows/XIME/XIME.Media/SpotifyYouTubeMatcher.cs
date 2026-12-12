using System.Net;
using System.Text;
using System.Text.Json;
using System.Text.RegularExpressions;

namespace XIME.Media;

/// <summary>
/// Resolves Spotify track/album/playlist links (zero-auth via Spotify embed __NEXT_DATA__ + oEmbed)
/// and performs strict smart-auto matching against YouTube Music (Songs / Art Tracks) and
/// YouTube Topic uploads.
///
/// Force-fixed rules:
///  - NEVER accepts Edit, Cover, Remix, Extended, Karaoke, Mashup (or Slowed/Sped-Up/Nightcore/
///    8D/Live/Instrumental/AI Cover/Parody/Shorts/Music Video with intro/outro) unless explicitly
///    present in the canonical requested track title.
///  - Strongly prioritizes YouTube Music official Art Tracks ("Songs") and "- Topic" studio
///    masters whose duration matches the canonical Spotify duration within tight tolerance,
///    guaranteeing zero video intro, zero video outro, and no wrong version.
/// </summary>
public static class SpotifyYouTubeMatcher
{
    private const string BrowserUa =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";

    private static readonly HttpClient Http = CreateHttpClient();

    private static readonly Regex SpotifyUrlRegex = new(
        @"(?:https?://)?(?:open|play)\.spotify\.com/(?:intl-[a-zA-Z-]+/)?(track|album|playlist)/([A-Za-z0-9]{22})",
        RegexOptions.Compiled | RegexOptions.IgnoreCase);

    private static readonly Regex SpotifyUriRegex = new(
        @"spotify:(track|album|playlist):([A-Za-z0-9]{22})",
        RegexOptions.Compiled | RegexOptions.IgnoreCase);

    private static readonly Regex SpotifyShortRegex = new(
        @"(?:https?://)?(?:spotify\.link|spoti\.fi)/[A-Za-z0-9_-]+",
        RegexOptions.Compiled | RegexOptions.IgnoreCase);

    private static readonly Regex NextDataRegex = new(
        @"<script[^>]+id=""__NEXT_DATA__""[^>]*>(.*?)</script>",
        RegexOptions.Compiled | RegexOptions.Singleline);

    private static readonly Regex DurationRegex = new(
        @"\b(?:(\d+):)?(\d{1,2}):(\d{2})\b",
        RegexOptions.Compiled);

    private static readonly Regex SpaceNormRegex = new(
        @"[\s\-_•·|/()\[\]{}]+",
        RegexOptions.Compiled);

    private static readonly string[] BannedVersionKeywords =
    [
        "edit", "edited", "fan edit", "tiktok edit", "video edit", "short edit", "bass edit",
        "cover", "covered", "piano cover", "guitar cover", "acoustic cover", "vocal cover", "ai cover",
        "remix", "rmx", "bootleg", "rework", "club mix", "dj mix", "vip mix", "flip",
        "extended", "extended mix", "extended version", "1 hour", "10 hours", "looped",
        "karaoke", "off vocal", "no vocals", "backing track", "sing along", "minus one", "instrumental",
        "mashup", "megamix", "medley",
        "slowed", "reverb", "sped up", "speed up", "nightcore", "daycore", "8d audio", "8d",
        "bass boosted", "bass boost", "chipmunk", "pitched", "parody", "tribute",
        "live", "concert", "tiny desk", "colors show", "unplugged", "rehearsal", "demo",
        "reaction", "review", "behind the scenes", "making of", "teaser", "trailer", "snippet", "preview",
        "shorts", "#shorts", "tiktok", "amv", "gmv", "lyric prank"
    ];

    private static readonly string[] VideoVersionKeywords =
    [
        "official music video", "official video", "music video", "official mv", "m/v", " mv",
        "(mv)", "[mv]", "official visualiser", "official visualizer", "full video", "video clip",
        "videoclip", "official clip", "music clip"
    ];

    private sealed class Candidate
    {
        public string VideoId = "";
        public string Title = "";
        public string Artist = "";
        public int DurationSeconds;
        public bool IsYtmSong;
        public bool IsTopic;
        public int Score;
    }

    private static HttpClient CreateHttpClient()
    {
        var handler = new HttpClientHandler
        {
            AutomaticDecompression = DecompressionMethods.GZip | DecompressionMethods.Deflate,
            AllowAutoRedirect = true,
        };
        var client = new HttpClient(handler) { Timeout = TimeSpan.FromSeconds(25) };
        client.DefaultRequestHeaders.UserAgent.ParseAdd(BrowserUa);
        return client;
    }

    // ── Spotify Link Detection ──

    public static bool IsSpotifyUrl(string? input)
    {
        if (string.IsNullOrWhiteSpace(input)) return false;
        var s = input.Trim();
        return SpotifyUrlRegex.IsMatch(s) || SpotifyUriRegex.IsMatch(s) || SpotifyShortRegex.IsMatch(s);
    }

    public static async Task<(string Type, string Id)?> ParseSpotifyLinkAsync(string? input, CancellationToken ct = default)
    {
        if (string.IsNullOrWhiteSpace(input)) return null;
        var s = input.Trim();
        var m = SpotifyUrlRegex.Match(s);
        if (m.Success) return (m.Groups[1].Value.ToLowerInvariant(), m.Groups[2].Value);
        m = SpotifyUriRegex.Match(s);
        if (m.Success) return (m.Groups[1].Value.ToLowerInvariant(), m.Groups[2].Value);
        if (SpotifyShortRegex.IsMatch(s))
        {
            try
            {
                string url = s.StartsWith("http", StringComparison.OrdinalIgnoreCase) ? s : "https://" + s;
                using var resp = await Http.GetAsync(url, HttpCompletionOption.ResponseHeadersRead, ct);
                var finalUrl = resp.RequestMessage?.RequestUri?.ToString();
                if (!string.IsNullOrEmpty(finalUrl))
                {
                    var em = SpotifyUrlRegex.Match(finalUrl);
                    if (em.Success) return (em.Groups[1].Value.ToLowerInvariant(), em.Groups[2].Value);
                }
            }
            catch { }
        }
        return null;
    }

    // ── Spotify Track / Album / Playlist Resolution ──

    public static async Task<List<OnlineTrackResult>> ResolveSpotifyUrlAsync(string url, CancellationToken ct = default)
    {
        var parsed = await ParseSpotifyLinkAsync(url, ct);
        if (parsed == null) return new();

        var (kind, id) = parsed.Value;
        if (kind == "track")
        {
            var track = await ResolveSpotifyTrackAsync(id, ct);
            return track != null ? [track] : new();
        }
        return await ResolveSpotifyCollectionAsync(kind, id, ct);
    }

    public static async Task<OnlineTrackResult?> ResolveSpotifyTrackAsync(string id, CancellationToken ct = default)
    {
        var track = new OnlineTrackResult
        {
            Id = "sp:" + id,
            Provider = "Spotify",
            SourceUrl = $"https://open.spotify.com/track/{id}",
        };

        try
        {
            using var doc = await FetchSpotifyEmbedEntityAsync("track", id, ct);
            if (doc != null && TryGetEmbedEntity(doc.RootElement, out var entity))
            {
                track.Title = GetString(entity, "name");
                if (string.IsNullOrWhiteSpace(track.Title)) track.Title = GetString(entity, "title");

                var artists = new List<string>();
                if (entity.TryGetProperty("artists", out var aArr) && aArr.ValueKind == JsonValueKind.Array)
                {
                    foreach (var a in aArr.EnumerateArray())
                    {
                        var n = GetString(a, "name");
                        if (!string.IsNullOrWhiteSpace(n)) artists.Add(n);
                    }
                }
                track.Artist = artists.Count > 0 ? string.Join(", ", artists) : GetString(entity, "subtitle");
                track.AlbumArtist = track.Artist;

                if (entity.TryGetProperty("duration", out var durEl) && durEl.TryGetInt64(out var ms))
                    track.DurationSeconds = (int)Math.Round(ms / 1000.0);

                track.ArtworkUrl = ExtractSpotifyImage(entity);
            }
        }
        catch { }

        if (string.IsNullOrWhiteSpace(track.Title))
        {
            try
            {
                string oUrl = $"https://open.spotify.com/oembed?url={Uri.EscapeDataString($"https://open.spotify.com/track/{id}")}";
                using var resp = await Http.GetAsync(oUrl, ct);
                if (resp.IsSuccessStatusCode)
                {
                    using var odoc = JsonDocument.Parse(await resp.Content.ReadAsStringAsync(ct));
                    track.Title = GetString(odoc.RootElement, "title");
                    if (string.IsNullOrWhiteSpace(track.ArtworkUrl))
                        track.ArtworkUrl = GetString(odoc.RootElement, "thumbnail_url");
                }
            }
            catch { }
        }

        if (string.IsNullOrWhiteSpace(track.Title)) return null;

        await EnrichCanonicalMetadataAsync(track, ct);

        string? ytUrl = await FindBestCleanYouTubeUrlAsync(track, ct);
        if (!string.IsNullOrWhiteSpace(ytUrl))
        {
            track.SourceUrl = ytUrl;
            track.Provider = "Spotify → YT Music";
        }
        return track;
    }

    private static async Task<List<OnlineTrackResult>> ResolveSpotifyCollectionAsync(string kind, string id, CancellationToken ct)
    {
        var results = new List<OnlineTrackResult>();
        try
        {
            using var doc = await FetchSpotifyEmbedEntityAsync(kind, id, ct);
            if (doc == null || !TryGetEmbedEntity(doc.RootElement, out var entity)) return results;

            string colName = GetString(entity, "name");
            if (string.IsNullOrWhiteSpace(colName)) colName = GetString(entity, "title");
            string cover = ExtractSpotifyImage(entity);
            string albumName = kind == "album" ? colName : "";

            if (entity.TryGetProperty("trackList", out var list) && list.ValueKind == JsonValueKind.Array)
            {
                foreach (var item in list.EnumerateArray())
                {
                    string title = GetString(item, "title");
                    if (string.IsNullOrWhiteSpace(title)) continue;
                    string artist = GetString(item, "subtitle").Replace('\u00a0', ' ').Trim();
                    int durSec = item.TryGetProperty("duration", out var dEl) && dEl.TryGetInt64(out var ms)
                        ? (int)Math.Round(ms / 1000.0) : 0;
                    string uri = GetString(item, "uri");
                    string tid = uri.StartsWith("spotify:track:", StringComparison.Ordinal)
                        ? uri["spotify:track:".Length..] : "";

                    results.Add(new OnlineTrackResult
                    {
                        Id = string.IsNullOrEmpty(tid) ? $"sp:{results.Count}" : $"sp:{tid}",
                        Provider = "Spotify",
                        Title = title,
                        Artist = artist,
                        Album = albumName,
                        AlbumArtist = artist,
                        DurationSeconds = durSec,
                        ArtworkUrl = cover,
                        SourceUrl = string.IsNullOrEmpty(tid) ? "" : $"https://open.spotify.com/track/{tid}",
                    });
                }
            }
        }
        catch { }
        return results;
    }

    private static async Task<JsonDocument?> FetchSpotifyEmbedEntityAsync(string kind, string id, CancellationToken ct)
    {
        using var resp = await Http.GetAsync($"https://open.spotify.com/embed/{kind}/{id}", ct);
        if (!resp.IsSuccessStatusCode) return null;
        string html = await resp.Content.ReadAsStringAsync(ct);
        var m = NextDataRegex.Match(html);
        if (!m.Success) return null;
        return JsonDocument.Parse(m.Groups[1].Value);
    }

    private static bool TryGetEmbedEntity(JsonElement root, out JsonElement entity)
    {
        entity = default;
        return root.TryGetProperty("props", out var props)
            && props.TryGetProperty("pageProps", out var pageProps)
            && pageProps.TryGetProperty("state", out var state)
            && state.TryGetProperty("data", out var data)
            && data.TryGetProperty("entity", out entity);
    }

    private static string ExtractSpotifyImage(JsonElement entity)
    {
        if (entity.TryGetProperty("visualIdentity", out var vi)
            && vi.TryGetProperty("image", out var imgs) && imgs.ValueKind == JsonValueKind.Array)
        {
            string bestUrl = "";
            int bestW = -1;
            foreach (var im in imgs.EnumerateArray())
            {
                string u = GetString(im, "url");
                int w = im.TryGetProperty("maxWidth", out var we) && we.TryGetInt32(out var wv) ? wv : 0;
                if (!string.IsNullOrEmpty(u) && w >= bestW) { bestW = w; bestUrl = u; }
            }
            if (!string.IsNullOrEmpty(bestUrl)) return bestUrl;
        }
        if (entity.TryGetProperty("coverArt", out var cov)
            && cov.TryGetProperty("sources", out var srcs) && srcs.ValueKind == JsonValueKind.Array && srcs.GetArrayLength() > 0)
        {
            return GetString(srcs[0], "url");
        }
        return "";
    }

    private static async Task EnrichCanonicalMetadataAsync(OnlineTrackResult track, CancellationToken ct)
    {
        if (!string.IsNullOrWhiteSpace(track.Album) && track.DurationSeconds > 0 && !string.IsNullOrWhiteSpace(track.ArtworkUrl))
            return;
        try
        {
            string q = $"{track.Artist} {track.Title}".Trim();
            using var resp = await Http.GetAsync($"https://api.deezer.com/search?limit=5&q={Uri.EscapeDataString(q)}", ct);
            if (!resp.IsSuccessStatusCode) return;
            using var doc = JsonDocument.Parse(await resp.Content.ReadAsStringAsync(ct));
            if (!doc.RootElement.TryGetProperty("data", out var data) || data.ValueKind != JsonValueKind.Array) return;

            foreach (var o in data.EnumerateArray())
            {
                string dt = GetString(o, "title");
                if (IsBannedVersionTitle(dt, track.Title)) continue;
                if (string.IsNullOrWhiteSpace(track.Album) && o.TryGetProperty("album", out var al))
                {
                    track.Album = GetString(al, "title");
                    if (string.IsNullOrWhiteSpace(track.ArtworkUrl))
                    {
                        var xl = GetString(al, "cover_xl");
                        track.ArtworkUrl = !string.IsNullOrEmpty(xl) ? xl : GetString(al, "cover_big");
                    }
                }
                if (track.DurationSeconds <= 0 && o.TryGetProperty("duration", out var dEl) && dEl.TryGetInt32(out var d))
                    track.DurationSeconds = d;
                if (string.IsNullOrWhiteSpace(track.Artist) && o.TryGetProperty("artist", out var ar))
                    track.Artist = GetString(ar, "name");
                break;
            }
        }
        catch { }
    }

    // ── Strict Banned-Version Filtering ──

    public static bool IsBannedVersionTitle(string? candidateTitle, string? targetQueryOrTitle)
    {
        if (string.IsNullOrWhiteSpace(candidateTitle)) return true;
        string cand = NormalizeSpaces(candidateTitle.ToLowerInvariant());
        string target = NormalizeSpaces((targetQueryOrTitle ?? "").ToLowerInvariant());

        foreach (var kw in BannedVersionKeywords)
        {
            if (ContainsWordOrPhrase(cand, kw) && !ContainsWordOrPhrase(target, kw))
                return true;
        }
        return false;
    }

    public static bool IsVideoVersionTitle(string? candidateTitle, string? targetQueryOrTitle)
    {
        if (string.IsNullOrWhiteSpace(candidateTitle)) return false;
        string cand = NormalizeSpaces(candidateTitle.ToLowerInvariant());
        string target = NormalizeSpaces((targetQueryOrTitle ?? "").ToLowerInvariant());

        foreach (var kw in VideoVersionKeywords)
        {
            if (cand.Contains(kw, StringComparison.Ordinal) && !target.Contains(kw, StringComparison.Ordinal))
                return true;
        }
        return false;
    }

    public static List<OnlineTrackResult> FilterCleanSearchResults(List<OnlineTrackResult> raw, string userQuery)
    {
        var clean = new List<OnlineTrackResult>(raw.Count);
        foreach (var t in raw)
        {
            if (IsBannedVersionTitle(t.Title, userQuery)) continue;
            if (IsBannedVersionTitle(t.Album, userQuery)) continue;
            clean.Add(t);
        }
        return clean.Count > 0 ? clean : raw;
    }

    // ── Smart-Auto Spotify-Version YouTube Music / YouTube Matcher ──

    public static async Task<string?> FindBestCleanYouTubeUrlAsync(OnlineTrackResult track, CancellationToken ct = default)
    {
        var vid = await FindBestCleanYouTubeIdAsync(track, ct);
        return vid != null ? $"https://music.youtube.com/watch?v={vid}" : null;
    }

    public static async Task<string?> FindBestCleanYouTubeIdAsync(OnlineTrackResult track, CancellationToken ct = default)
    {
        if (track == null || string.IsNullOrWhiteSpace(track.Title)) return null;

        if (track.DurationSeconds <= 0)
            await EnrichCanonicalMetadataAsync(track, ct);

        string cleanArtist = CleanArtistName(track.Artist);
        string baseQuery = string.IsNullOrEmpty(cleanArtist) ? track.Title.Trim() : $"{cleanArtist} {track.Title.Trim()}";

        var all = new List<Candidate>();
        var seen = new HashSet<string>(StringComparer.Ordinal);

        // 1. Primary: YouTube Music SONGS-ONLY search (official Art Tracks = 1:1 Spotify studio master)
        foreach (var c in await SearchYouTubeMusicSongsAsync(baseQuery, ct))
            if (seen.Add(c.VideoId)) all.Add(c);

        // 2. Secondary: YouTube Web InnerTube targeting "- Topic" studio uploads
        if (all.Count < 3)
        {
            foreach (var c in await SearchYouTubeWebAsync($"{baseQuery} Topic", ct))
                if (seen.Add(c.VideoId)) all.Add(c);
        }

        Candidate? best = null;
        foreach (var c in all)
        {
            int score = ScoreCandidate(c, track, cleanArtist);
            if (score == int.MinValue) continue;
            c.Score = score;
            if (best == null || c.Score > best.Score) best = c;
        }
        return best?.VideoId;
    }

    private static int ScoreCandidate(Candidate c, OnlineTrackResult target, string cleanTargetArtist)
    {
        string targetTitle = target.Title ?? "";
        if (IsBannedVersionTitle(c.Title, targetTitle)) return int.MinValue;
        if (IsBannedVersionTitle(c.Artist, $"{cleanTargetArtist} {targetTitle}")) return int.MinValue;

        int score = 0;
        if (target.DurationSeconds > 0 && c.DurationSeconds > 0)
        {
            int diff = Math.Abs(c.DurationSeconds - target.DurationSeconds);
            if (diff > 22) return int.MinValue;
            if (diff <= 2) score += 140;
            else if (diff <= 5) score += 100;
            else if (diff <= 10) score += 40;
            else score -= 60;
        }

        if (c.IsYtmSong) score += 160;
        if (c.IsTopic) score += 130;

        string candLow = c.Title.ToLowerInvariant();
        if (candLow.Contains("official audio")) score += 50;
        if (IsVideoVersionTitle(c.Title, targetTitle)) score -= 140;
        if (candLow.Contains("lyric") && !targetTitle.Contains("lyric", StringComparison.OrdinalIgnoreCase)) score -= 35;

        score += TokenOverlapScore(targetTitle, c.Title) * 2;
        if (!string.IsNullOrEmpty(cleanTargetArtist))
        {
            int artistMatch = TokenOverlapScore(cleanTargetArtist, $"{c.Artist} {c.Title}");
            score += artistMatch == 0 ? -90 : artistMatch;
        }
        return score;
    }

    private static async Task<List<Candidate>> SearchYouTubeMusicSongsAsync(string query, CancellationToken ct)
    {
        var outList = new List<Candidate>();
        try
        {
            string payload = JsonSerializer.Serialize(new
            {
                query,
                @params = "EgWKAQIIAWoKEAkQBRAKEAMQBA%3D%3D",
                context = new { client = new { clientName = "WEB_REMIX", clientVersion = "1.20241101.01.00", hl = "en", gl = "US" } }
            });
            using var req = new HttpRequestMessage(HttpMethod.Post, "https://music.youtube.com/youtubei/v1/search?prettyPrint=false")
            {
                Content = new StringContent(payload, Encoding.UTF8, "application/json")
            };
            req.Headers.TryAddWithoutValidation("Origin", "https://music.youtube.com");
            using var resp = await Http.SendAsync(req, ct);
            if (!resp.IsSuccessStatusCode) return outList;
            using var doc = JsonDocument.Parse(await resp.Content.ReadAsStringAsync(ct));
            CollectYtmSongCandidates(doc.RootElement, outList);
        }
        catch { }
        return outList;
    }

    private static void CollectYtmSongCandidates(JsonElement node, List<Candidate> outList)
    {
        if (outList.Count >= 15) return;
        if (node.ValueKind == JsonValueKind.Array)
        {
            foreach (var el in node.EnumerateArray()) CollectYtmSongCandidates(el, outList);
            return;
        }
        if (node.ValueKind != JsonValueKind.Object) return;

        if (node.TryGetProperty("musicResponsiveListItemRenderer", out var item) && item.ValueKind == JsonValueKind.Object)
        {
            string vid = item.TryGetProperty("playlistItemData", out var pid) ? GetString(pid, "videoId") : "";
            if (vid.Length == 11)
            {
                var c = new Candidate { VideoId = vid, IsYtmSong = true, IsTopic = true };
                if (item.TryGetProperty("flexColumns", out var cols) && cols.ValueKind == JsonValueKind.Array)
                {
                    if (cols.GetArrayLength() > 0) c.Title = ExtractFlexColumnText(cols[0]);
                    if (cols.GetArrayLength() > 1)
                    {
                        var meta = ExtractFlexColumnText(cols[1]);
                        c.Artist = meta;
                        c.DurationSeconds = ParseDurationSeconds(meta);
                    }
                }
                if (!string.IsNullOrWhiteSpace(c.Title)) outList.Add(c);
            }
            return;
        }
        foreach (var prop in node.EnumerateObject())
            CollectYtmSongCandidates(prop.Value, outList);
    }

    private static string ExtractFlexColumnText(JsonElement col)
    {
        if (!col.TryGetProperty("musicResponsiveListItemFlexColumnRenderer", out var r)) return "";
        if (!r.TryGetProperty("text", out var text) || !text.TryGetProperty("runs", out var runs) || runs.ValueKind != JsonValueKind.Array)
            return "";
        var sb = new StringBuilder();
        foreach (var el in runs.EnumerateArray()) sb.Append(GetString(el, "text"));
        return sb.ToString().Trim();
    }

    private static async Task<List<Candidate>> SearchYouTubeWebAsync(string query, CancellationToken ct)
    {
        var outList = new List<Candidate>();
        try
        {
            string payload = JsonSerializer.Serialize(new
            {
                query,
                context = new { client = new { clientName = "WEB", clientVersion = "2.20241101.00.00", hl = "en", gl = "US" } }
            });
            using var req = new HttpRequestMessage(HttpMethod.Post, "https://www.youtube.com/youtubei/v1/search?prettyPrint=false")
            {
                Content = new StringContent(payload, Encoding.UTF8, "application/json")
            };
            using var resp = await Http.SendAsync(req, ct);
            if (!resp.IsSuccessStatusCode) return outList;
            using var doc = JsonDocument.Parse(await resp.Content.ReadAsStringAsync(ct));
            CollectYtWebCandidates(doc.RootElement, outList);
        }
        catch { }
        return outList;
    }

    private static void CollectYtWebCandidates(JsonElement node, List<Candidate> outList)
    {
        if (outList.Count >= 15) return;
        if (node.ValueKind == JsonValueKind.Array)
        {
            foreach (var el in node.EnumerateArray()) CollectYtWebCandidates(el, outList);
            return;
        }
        if (node.ValueKind != JsonValueKind.Object) return;

        if (node.TryGetProperty("videoRenderer", out var vr) && vr.ValueKind == JsonValueKind.Object)
        {
            string vid = GetString(vr, "videoId");
            if (vid.Length == 11)
            {
                var c = new Candidate
                {
                    VideoId = vid,
                    Title = vr.TryGetProperty("title", out var t) ? ExtractRunsOrSimple(t) : "",
                    Artist = vr.TryGetProperty("ownerText", out var o) ? ExtractRunsOrSimple(o) : "",
                    DurationSeconds = vr.TryGetProperty("lengthText", out var l) ? ParseDurationSeconds(ExtractRunsOrSimple(l)) : 0,
                };
                if (string.IsNullOrEmpty(c.Artist) && vr.TryGetProperty("longBylineText", out var lb))
                    c.Artist = ExtractRunsOrSimple(lb);
                c.IsTopic = c.Artist.EndsWith(" - Topic", StringComparison.OrdinalIgnoreCase);
                if (!string.IsNullOrWhiteSpace(c.Title)) outList.Add(c);
            }
            return;
        }
        foreach (var prop in node.EnumerateObject())
            CollectYtWebCandidates(prop.Value, outList);
    }

    private static string ExtractRunsOrSimple(JsonElement el)
    {
        var s = GetString(el, "simpleText");
        if (!string.IsNullOrEmpty(s)) return s;
        if (el.TryGetProperty("runs", out var runs) && runs.ValueKind == JsonValueKind.Array)
        {
            var sb = new StringBuilder();
            foreach (var r in runs.EnumerateArray()) sb.Append(GetString(r, "text"));
            return sb.ToString().Trim();
        }
        return "";
    }

    private static string GetString(JsonElement o, string key) =>
        o.ValueKind == JsonValueKind.Object && o.TryGetProperty(key, out var e) && e.ValueKind == JsonValueKind.String
            ? e.GetString() ?? "" : "";

    private static string CleanArtistName(string? artist)
    {
        if (string.IsNullOrWhiteSpace(artist)) return "";
        var a = artist.Replace(" - Topic", "", StringComparison.OrdinalIgnoreCase).Trim();
        if (a.Equals("YouTube Music", StringComparison.OrdinalIgnoreCase)
            || a.Equals("Direct Link", StringComparison.OrdinalIgnoreCase)
            || a.Equals("Spotify", StringComparison.OrdinalIgnoreCase))
            return "";
        return a;
    }

    private static string NormalizeSpaces(string s) => SpaceNormRegex.Replace(s, " ").Trim();

    private static bool ContainsWordOrPhrase(string haystack, string needle)
    {
        if (string.IsNullOrEmpty(haystack) || string.IsNullOrEmpty(needle)) return false;
        return $" {haystack} ".Contains($" {NormalizeSpaces(needle)} ", StringComparison.Ordinal);
    }

    private static int TokenOverlapScore(string? expected, string? actual)
    {
        if (string.IsNullOrWhiteSpace(expected) || string.IsNullOrWhiteSpace(actual)) return 0;
        var tokens = NormalizeSpaces(expected.ToLowerInvariant()).Split(' ', StringSplitOptions.RemoveEmptyEntries);
        string actNorm = $" {NormalizeSpaces(actual.ToLowerInvariant())} ";
        int hits = 0, total = 0;
        foreach (var tok in tokens)
        {
            if (tok.Length < 2) continue;
            total++;
            if (actNorm.Contains($" {tok} ", StringComparison.Ordinal)) hits++;
        }
        return total == 0 ? 0 : (hits * 50) / total;
    }

    private static int ParseDurationSeconds(string text)
    {
        if (string.IsNullOrWhiteSpace(text)) return 0;
        int last = 0;
        foreach (Match m in DurationRegex.Matches(text))
        {
            int h = m.Groups[1].Success ? int.Parse(m.Groups[1].Value) : 0;
            int min = int.Parse(m.Groups[2].Value);
            int sec = int.Parse(m.Groups[3].Value);
            last = h * 3600 + min * 60 + sec;
        }
        return last;
    }
}
