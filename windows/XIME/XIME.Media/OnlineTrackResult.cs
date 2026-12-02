namespace XIME.Media;

public sealed class OnlineTrackResult
{
    public string Id { get; set; } = "";
    public string Provider { get; set; } = "Deezer";
    public string Title { get; set; } = "";
    public string Artist { get; set; } = "";
    public string Album { get; set; } = "";
    public string AlbumArtist { get; set; } = "";
    public string Genre { get; set; } = "";
    public string Year { get; set; } = "";
    public int TrackNumber { get; set; }
    public int DurationSeconds { get; set; }
    public string ArtworkUrl { get; set; } = "";
    public string SourceUrl { get; set; } = "";
    public string Isrc { get; set; } = "";

    public string DurationText => DurationSeconds > 0
        ? $"{DurationSeconds / 60}:{DurationSeconds % 60:D2}"
        : "--:--";

    public string Subtitle => string.IsNullOrWhiteSpace(Album)
        ? Artist
        : $"{Artist}  ·  {Album}";
}
