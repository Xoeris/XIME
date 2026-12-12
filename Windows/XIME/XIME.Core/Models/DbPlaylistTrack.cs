namespace XIME.Core.Models;

public class DbPlaylistTrack
{
    public int Id { get; set; }
    public int PlaylistId { get; set; }
    public DbPlaylist Playlist { get; set; } = null!;
    
    public string TrackId { get; set; } = string.Empty;
    public Track Track { get; set; } = null!;
    
    public int Order { get; set; }
}
