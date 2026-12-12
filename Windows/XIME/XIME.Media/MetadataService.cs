using XIME.Core.Models;
using System.Diagnostics;

namespace XIME.Media;

public class MetadataService
{
    private static readonly string CacheDir = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "Musify", "ArtCache");

    public MetadataService()
    {
        try { if (!Directory.Exists(CacheDir)) Directory.CreateDirectory(CacheDir); } catch { }
    }

    public Task<Track> GetTrackMetadataAsync(string path)
    {
        return Task.Run(() => ExtractMetadata(path));
    }

    public Track ExtractMetadata(string path)
    {
        try
        {
            using var tfile = TagLib.File.Create(path);
            var track = new Track
            {
                Path = path,
                Title = tfile.Tag?.Title ?? Path.GetFileNameWithoutExtension(path),
                Artist = tfile.Tag?.FirstPerformer ?? "Unknown Artist",
                Album = tfile.Tag?.Album ?? "Unknown Album",
                Duration = (long)(tfile.Properties?.Duration.TotalMilliseconds ?? 0),
                Genre = tfile.Tag?.FirstGenre,
                Year = (int)(tfile.Tag?.Year ?? 0),
                TrackNumber = (int)(tfile.Tag?.Track ?? 0),
                Composer = tfile.Tag?.FirstComposer,
                Lyrics = tfile.Tag?.Lyrics,
                Bitrate = tfile.Properties?.AudioBitrate ?? 0,
                Size = new FileInfo(path).Length,
                DateAdded = DateTimeOffset.Now.ToUnixTimeSeconds()
            };

            // Extract Album Art
            if (tfile.Tag?.Pictures != null && tfile.Tag.Pictures.Length > 0)
            {
                try
                {
                    var pic = tfile.Tag.Pictures[0];
                    // PERFORMANCE: Use a hash of the picture data to avoid redundant writes and duplicates
                    string hash = GetHash(pic.Data.Data);
                    string artPath = Path.Combine(CacheDir, hash + ".jpg");

                    if (!File.Exists(artPath))
                    {
                        File.WriteAllBytes(artPath, pic.Data.Data);
                    }
                    track.AlbumArt = artPath;
                }
                catch (Exception ex)
                {
                    Debug.WriteLine($"[Metadata] Failed to extract art for {path}: {ex.Message}");
                }
            }

            return track;
        }
        catch (Exception ex)
        {
            Debug.WriteLine($"[Metadata] Error parsing {path}: {ex.Message}");
            return new Track
            {
                Path = path,
                Title = Path.GetFileNameWithoutExtension(path),
                Artist = "Unknown",
                Album = "Unknown"
            };
        }
    }

    private static string GetHash(byte[] data)
    {
        using var sha1 = System.Security.Cryptography.SHA1.Create();
        var hash = sha1.ComputeHash(data);
        return BitConverter.ToString(hash).Replace("-", "").ToLowerInvariant();
    }
}
