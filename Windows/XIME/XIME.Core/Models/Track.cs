namespace XIME.Core.Models;

public class Track
{
    public string Id { get; set; } = string.Empty;
    public string Title { get; set; } = string.Empty;
    public string Artist { get; set; } = string.Empty;
    public string Album { get; set; } = string.Empty;
    public string Path { get; set; } = string.Empty;
    public string Language { get; set; } = string.Empty;
    public long Duration { get; set; }
    public string? AlbumArt { get; set; }
    public string? TrackArt { get; set; }
    public string? Genre { get; set; }
    public int? Year { get; set; }
    public int? TrackNumber { get; set; }
    public int? TrackCount { get; set; }
    public int? DiscNumber { get; set; }
    public int? DiscTotal { get; set; }
    public string? Composer { get; set; }
    public string? AlbumArtist { get; set; }
    public string? Lyrics { get; set; }
    public string? Comment { get; set; }
    public int? Bitrate { get; set; }
    public long DateAdded { get; set; }
    public long Size { get; set; }

    public string FormattedDuration
    {
        get
        {
            var t = TimeSpan.FromMilliseconds(Duration);
            return $"{(int)t.TotalMinutes}:{t.Seconds:D2}";
        }
    }

    // EF Core / Persistence properties
    public bool IsLiked { get; set; } = false;
    public int PlayCount { get; set; } = 0;
    public DateTime? LastPlayedAt { get; set; }
}
