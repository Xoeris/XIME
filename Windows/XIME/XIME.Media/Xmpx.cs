using System;
using System.Collections.Generic;
using System.Linq;
using System.Text.Json;
using System.Text.RegularExpressions;
using XIME.Core.Models;

namespace XIME.Media;

/// <summary>
/// Reader and writer for Xoeris Music Playlist Exchange (.xmpx) files,
/// compatible with Musify Android's AsyncPlaylistImporter / PlaylistExporter.
/// </summary>
public static class Xmpx
{
    public record TrackRef(string? Title, string? Artist, string? Album, string? Path, long Duration);
    public record PlaylistRef(string Name, string? Description, List<TrackRef> Tracks);

    private static readonly JsonDocumentOptions ReadOpts = new()
    {
        AllowTrailingCommas = true,
        CommentHandling = JsonCommentHandling.Skip
    };

    private static readonly JsonSerializerOptions WriteOpts = new() { WriteIndented = true };

    public static List<PlaylistRef> Parse(string json)
    {
        var result = new List<PlaylistRef>();
        if (string.IsNullOrWhiteSpace(json)) return result;

        using var doc = JsonDocument.Parse(json, ReadOpts);
        var root = doc.RootElement;

        if (root.ValueKind == JsonValueKind.Array)
        {
            foreach (var item in root.EnumerateArray())
                if (ReadPlaylist(item) is { } p) result.Add(p);
        }
        else if (root.ValueKind == JsonValueKind.Object)
        {
            if (TryProp(root, "playlists", out var arr) && arr.ValueKind == JsonValueKind.Array)
            {
                foreach (var item in arr.EnumerateArray())
                    if (ReadPlaylist(item) is { } p) result.Add(p);
            }
            else if (ReadPlaylist(root) is { } single)
            {
                result.Add(single);
            }
        }
        return result;
    }

    private static PlaylistRef? ReadPlaylist(JsonElement el)
    {
        if (el.ValueKind != JsonValueKind.Object) return null;
        var name = Str(el, "name") ?? Str(el, "playlistName");
        if (string.IsNullOrWhiteSpace(name)) return null;
        var desc = Str(el, "description") ?? Str(el, "playlistDescription");
        var tracks = new List<TrackRef>();
        if ((TryProp(el, "tracks", out var arr) || TryProp(el, "trackEntityEntities", out arr))
            && arr.ValueKind == JsonValueKind.Array)
        {
            foreach (var t in arr.EnumerateArray())
            {
                if (t.ValueKind != JsonValueKind.Object) continue;
                tracks.Add(new TrackRef(
                    Str(t, "title"),
                    Str(t, "artist"),
                    Str(t, "album"),
                    Str(t, "path") ?? Str(t, "filePath"),
                    Long(t, "duration")));
            }
        }
        return new PlaylistRef(name.Trim(), desc, tracks);
    }

    public static string WritePlaylist(Playlist p) =>
        JsonSerializer.Serialize(ToWire(p), WriteOpts);

    public static string WriteLibrary(IEnumerable<Playlist> playlists) =>
        JsonSerializer.Serialize(new
        {
            exportedDate = DateTime.Now.ToString("yyyy-MM-dd HH:mm:ss"),
            playlists = playlists.Select(ToWire).ToList()
        }, WriteOpts);

    private static object ToWire(Playlist p) => new
    {
        name = p.Name,
        description = p.Description ?? "",
        createdDate = p.CreatedAt.ToString("yyyy-MM-dd HH:mm:ss"),
        exportedDate = DateTime.Now.ToString("yyyy-MM-dd HH:mm:ss"),
        trackCount = p.Tracks.Count,
        tracks = p.Tracks.Select(t => new
        {
            title = t.Title ?? "",
            artist = t.Artist ?? "",
            album = t.Album ?? "",
            filePath = t.Path ?? "",
            albumArt = t.AlbumArt ?? "",
            duration = t.Duration
        }).ToList()
    };

    public static string FileName(string name) =>
        Regex.Replace(name, "[^a-zA-Z0-9._-]", "_") + "_" + DateTime.Now.ToString("yyyyMMdd_HHmmss") + ".xmpx";

    public sealed class Matcher
    {
        private readonly IReadOnlyList<Track> _all;
        private readonly Dictionary<string, Track> _byPath = new(StringComparer.OrdinalIgnoreCase);
        private readonly Dictionary<string, Track> _byMeta = new(StringComparer.OrdinalIgnoreCase);

        public Matcher(IEnumerable<Track> library)
        {
            var list = library as IReadOnlyList<Track> ?? library.ToList();
            _all = list;
            foreach (var t in list)
            {
                if (!string.IsNullOrEmpty(t.Path)) _byPath.TryAdd(t.Path, t);
                if (!string.IsNullOrEmpty(t.Title))
                    _byMeta.TryAdd(MetaKey(t.Title, t.Artist), t);
            }
        }

        public Track? Find(TrackRef r)
        {
            if (!string.IsNullOrEmpty(r.Title))
            {
                if (_byMeta.TryGetValue(MetaKey(r.Title, r.Artist), out var hit)) return hit;
                if (TrackMatching.FindBestReplacement(r.Title, r.Artist, null, _all) is { } fuzzy) return fuzzy;
            }
            if (!string.IsNullOrEmpty(r.Path))
            {
                if (_byPath.TryGetValue(r.Path, out var hit)) return hit;
                var alt = r.Path.Replace("/sdcard/", "/storage/emulated/0/");
                if (_byPath.TryGetValue(alt, out hit)) return hit;
                alt = r.Path.Replace("/storage/emulated/0/", "/sdcard/");
                if (_byPath.TryGetValue(alt, out hit)) return hit;
            }
            return null;
        }

        private static string MetaKey(string? title, string? artist) =>
            $"{(title ?? "").Trim().ToLowerInvariant()}|{(artist ?? "").Trim().ToLowerInvariant()}";
    }

    private static bool TryProp(JsonElement obj, string name, out JsonElement val)
    {
        if (obj.TryGetProperty(name, out val)) return true;
        foreach (var p in obj.EnumerateObject())
            if (p.Name.Equals(name, StringComparison.OrdinalIgnoreCase)) { val = p.Value; return true; }
        val = default;
        return false;
    }

    private static string? Str(JsonElement obj, string name) =>
        TryProp(obj, name, out var v) && v.ValueKind == JsonValueKind.String ? v.GetString() : null;

    private static long Long(JsonElement obj, string name)
    {
        if (!TryProp(obj, name, out var v)) return 0;
        if (v.ValueKind == JsonValueKind.Number && v.TryGetInt64(out var n)) return n;
        if (v.ValueKind == JsonValueKind.String && long.TryParse(v.GetString(), out n)) return n;
        return 0;
    }
}
