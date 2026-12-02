using XIME.Core.Models;
using System.Diagnostics;

namespace XIME.Media;

public class LibraryScanner
{
    private static readonly string[] SupportedExtensions = { ".mp3", ".flac", ".wav", ".m4a", ".ogg" };
    private readonly MetadataService _metadataService = new();

    public async Task<List<Track>> ScanAsync(IEnumerable<string>? customDirectories = null)
    {
        var tracks = new List<Track>();
        var dirs = new List<string>();

        // Add Windows default Music folder
        try { dirs.Add(Environment.GetFolderPath(Environment.SpecialFolder.MyMusic)); } catch { }

        // Add common User directories if MyMusic is empty or restricted
        string userProfile = Environment.GetFolderPath(Environment.SpecialFolder.UserProfile);
        dirs.Add(Path.Combine(userProfile, "Music"));
        dirs.Add(Path.Combine(userProfile, "Downloads")); // People often have music here

        if (customDirectories != null) dirs.AddRange(customDirectories);

        var uniqueDirs = dirs.Distinct().Where(d => !string.IsNullOrEmpty(d) && Directory.Exists(d)).ToList();
        Debug.WriteLine($"[Scanner] Starting scan in: {string.Join(", ", uniqueDirs)}");

        foreach (var dir in uniqueDirs)
        {
            try
            {
                var files = Directory.EnumerateFiles(dir, "*.*", SearchOption.AllDirectories)
                    .Where(file => SupportedExtensions.Contains(Path.GetExtension(file).ToLowerInvariant()))
                    .ToList();

                // PERFORMANCE: Process files in parallel to speed up metadata extraction
                var tasks = files.Select(async file =>
                {
                    try
                    {
                        var track = await _metadataService.GetTrackMetadataAsync(file);
                        if (track != null)
                        {
                            lock (tracks)
                            {
                                tracks.Add(track);
                            }
                        }
                    }
                    catch (Exception ex)
                    {
                        Debug.WriteLine($"[Scanner] Failed to parse {file}: {ex.Message}");
                    }
                });

                await Task.WhenAll(tasks);
            }
            catch (Exception ex)
            {
                Debug.WriteLine($"[Scanner] Error scanning directory {dir}: {ex.Message}");
            }
        }

        return tracks;
    }
}
