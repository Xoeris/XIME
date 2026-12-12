using System.Collections.Generic;

namespace XIME.Core.Models;

public class DbPlaylist
{
    public int Id { get; set; }
    public string Name { get; set; } = string.Empty;
    public string? Description { get; set; }
    public string? CoverImagePath { get; set; }
    
    public List<DbPlaylistTrack> Tracks { get; set; } = new();
}
