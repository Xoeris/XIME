namespace XIME.Core.Models;

public class Playlist
{
    public string Id { get; set; } = string.Empty;
    public string Name { get; set; } = string.Empty;
    public string? Description { get; set; }
    public string? Language { get; set; }
    public long CreatedAt { get; set; }
    public long UpdatedAt { get; set; }
    public int TrackCount { get; set; }
    public string? BackgroundImageUri { get; set; }
    public List<Track> Tracks { get; set; } = new();

    /// <summary>Up to 4 distinct album-art paths for mosaic cover rendering.</summary>
    public List<string> CoverArts
    {
        get
        {
            if (!string.IsNullOrEmpty(BackgroundImageUri))
                return new List<string> { BackgroundImageUri };
            return Tracks
                .Select(t => t.AlbumArt)
                .Where(a => !string.IsNullOrEmpty(a))
                .Distinct(StringComparer.OrdinalIgnoreCase)
                .Take(4)
                .ToList()!;
        }
    }

    public string? CoverArt => CoverArts.Count > 0 ? CoverArts[0] : null;

    public bool HasCoverArt => CoverArts.Count > 0;
}
