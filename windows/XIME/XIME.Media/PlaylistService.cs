using System.Text.Json;
using System.Text.Json.Serialization;
using XIME.Core.Models;
using System.Diagnostics;

namespace XIME.Media;

public class PlaylistService
{
    private static readonly string PlaylistDir = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "Musify", "Playlists");
    private readonly JsonSerializerOptions _jsonOptions;

    public PlaylistService()
    {
        if (!Directory.Exists(PlaylistDir)) Directory.CreateDirectory(PlaylistDir);

        _jsonOptions = new JsonSerializerOptions
        {
            PropertyNameCaseInsensitive = true,
            NumberHandling = JsonNumberHandling.AllowReadingFromString,
            DefaultIgnoreCondition = JsonIgnoreCondition.WhenWritingNull,
            WriteIndented = true
        };
    }

    public class PlaylistData
    {
        public string? Name { get; set; }
        public string? Description { get; set; }
        public string? CreatedDate { get; set; }
        public string? ExportedDate { get; set; }
        public int TrackCount { get; set; }
        public List<TrackData>? Tracks { get; set; }

        public class TrackData
        {
            public string? Title { get; set; }
            public string? Artist { get; set; }
            public string? Album { get; set; }
            public string? FilePath { get; set; }
            public string? AlbumArt { get; set; }
            public long Duration { get; set; }
        }
    }

    public class LibraryExportData
    {
        public string? ExportedDate { get; set; }
        public List<PlaylistData>? Playlists { get; set; }
    }

    public void Export(Playlist playlist, List<Track> tracks, string filePath)
    {
        var data = new PlaylistData
        {
            Name = playlist.Name,
            Description = playlist.Description,
            CreatedDate = DateTimeOffset.FromUnixTimeMilliseconds(playlist.CreatedAt).ToString("yyyy-MM-dd HH:mm:ss"),
            ExportedDate = DateTime.Now.ToString("yyyy-MM-dd HH:mm:ss"),
            TrackCount = tracks.Count,
            Tracks = tracks.Select(t => new PlaylistData.TrackData
            {
                Title = t.Title,
                Artist = t.Artist,
                Album = t.Album,
                FilePath = t.Path,
                AlbumArt = t.AlbumArt ?? string.Empty,
                Duration = t.Duration
            }).ToList()
        };

        var json = JsonSerializer.Serialize(data, _jsonOptions);
        File.WriteAllText(filePath, json);
    }

    public List<PlaylistData> Import(string filePath)
    {
        var result = new List<PlaylistData>();
        try
        {
            if (!File.Exists(filePath)) return result;
            var json = File.ReadAllText(filePath);

            Debug.WriteLine($"[PlaylistService] Parsing JSON from: {filePath}");

            using var doc = JsonDocument.Parse(json);
            var root = doc.RootElement;

            if (root.ValueKind == JsonValueKind.Array)
            {
                // Format: [ { playlist1 }, { playlist2 } ]
                var list = JsonSerializer.Deserialize<List<PlaylistData>>(json, _jsonOptions);
                if (list != null) result.AddRange(list);
            }
            else if (root.ValueKind == JsonValueKind.Object)
            {
                // Check if it's a Library (root has "playlists" array)
                if (root.TryGetProperty("playlists", out _) || root.TryGetProperty("Playlists", out _))
                {
                    var library = JsonSerializer.Deserialize<LibraryExportData>(json, _jsonOptions);
                    if (library?.Playlists != null) result.AddRange(library.Playlists);
                }
                else
                {
                    // Format: { single playlist }
                    var single = JsonSerializer.Deserialize<PlaylistData>(json, _jsonOptions);
                    if (single != null && (!string.IsNullOrEmpty(single.Name) || (single.Tracks != null && single.Tracks.Count > 0)))
                    {
                        result.Add(single);
                    }
                }
            }

            Debug.WriteLine($"[PlaylistService] Successfully imported {result.Count} playlists.");
        }
        catch (Exception ex)
        {
            Debug.WriteLine($"[PlaylistService] Critical parsing error: {ex.Message}");
        }
        return result;
    }
}
