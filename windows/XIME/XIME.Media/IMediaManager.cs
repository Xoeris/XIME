using XIME.Core.Models;

namespace XIME.Media;

public interface IMediaManager
{
    event Action<bool>? PlaybackStatusChanged;
    event Action<Track?>? TrackChanged;
    event Action<long>? PositionChanged;
    /// <summary>Track-change crossfade progress: (0..1, fade length in ms) while fading, then (-1, 0) when it ends or is interrupted.</summary>
    event Action<double, int>? CrossfadeProgress;

    void Play(Track track, IEnumerable<Track>? playlist = null);
    void ReplaceQueue(IEnumerable<Track> tracks, Track? currentTrack);
    /// <summary>Loads a song and its queue paused at a position without playing (restoring the last session).</summary>
    void Cue(Track track, IEnumerable<Track> playlist, long positionMs);
    void Pause();
    void Resume();
    void Stop();
    void Next();
    void Previous();

    bool IsPlaying { get; }
    Track? CurrentTrack { get; }
    List<Track> Queue { get; }
    int CurrentIndex { get; }
    long Position { get; set; }
    long Duration { get; }

    int CrossfadeDuration { get; set; } // in seconds
    bool NormalizationEnabled { get; set; }
    /// <summary>Normalization volume, 0-200 % (above 100 amplifies). Fades scale to it.</summary>
    int MasterVolume { get; set; }
    /// <summary>Independent in-app volume adjustment, 0-100 %. Applied separately from normalization and fades.</summary>
    int InAppVolume { get; set; }
    bool IsRemoteMuted { get; }
    void SetRemoteMuted(bool muted);

    bool ShuffleEnabled { get; set; }
    RepeatMode Repeat { get; set; }
}
