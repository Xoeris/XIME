using System.Diagnostics;
using XIME.Core.Models;
using Engine = XIME.Interop.PInvoke.Media;

namespace XIME.Media;

public enum RepeatMode { Off, RepeatAll, RepeatOne }

/// <summary>
/// The desktop apps' player. Playing and the playback rules (next, previous, shuffle, repeat, fades) are XIME's C++
/// engine and transport; this class keeps the track list and turns the engine's state into events. Events arrive on the
/// calling thread or on a background thread.
/// </summary>
public class MediaManager : IMediaManager, IDisposable
{
    private const int TickMs = 30;
    /// <summary>How far the position moves between two reports.</summary>
    private const long PositionStepMs = 100;

    private readonly Engine.Player _player = new();
    private readonly Engine.Transport _transport;
    private readonly object _gate = new();
    private readonly CancellationTokenSource _closing = new();
    private readonly string _applicationName;
    private readonly float _outputGain;

    private List<Track> _queue = new();
    private Track? _currentTrack;
    private Track? _chosen;      // the track of the latest change, kept in case the list is edited before it loads
    private uint _serial;
    private ulong _loads;
    private bool _output;
    private bool _disposed;

    // What the listeners were last told.
    private bool? _toldPlaying = false;
    private long _toldPosition;
    private bool _toldFade;

    public event Action<bool>? PlaybackStatusChanged;
    public event Action<Track?>? TrackChanged;
    public event Action<long>? PositionChanged;
    public event Action<double, int>? CrossfadeProgress;

    [System.Runtime.InteropServices.DllImport("libc")]
    private static extern int setenv(string name, string value, int overwrite);

    public MediaManager(string applicationId = "org.xime.media", string applicationVersion = "1.0.0", string applicationIcon = "audio-x-generic",
        float linuxOutputGain = 1f)
    {
        _applicationName = applicationIcon.Length > 0 && applicationIcon != "audio-x-generic"
            ? char.ToUpperInvariant(applicationIcon[0]) + applicationIcon[1..]
            : applicationId;
        // Fixed gain behind the volume sliders on Linux: sets how loud the app's 100% is.
        _outputGain = OperatingSystem.IsLinux() ? linuxOutputGain : 1f;
        // How desktop mixers recognise the stream. .NET's SetEnvironmentVariable is invisible to native libraries.
        if (OperatingSystem.IsLinux())
            setenv("PULSE_PROP", $"application.id='{applicationId}' application.version='{applicationVersion}' application.icon_name='{applicationIcon}'", 1);
        _transport = new Engine.Transport(_player, (ulong)Random.Shared.NextInt64());
        _transport.SetCrossfade(_crossfadeSeconds * 1000L);
        ApplyVolume();
        _ = Task.Run(TickAsync);
    }

    public bool IsPlaying { get { lock (_gate) return !_disposed && _player.Snapshot().State == Engine.PlaybackState.Playing; } }
    public Track? CurrentTrack => _currentTrack;
    public List<Track> Queue => _queue;
    public int CurrentIndex { get { lock (_gate) return _disposed ? -1 : _transport.Snapshot(Now).Index; } }

    public long Position
    {
        get { lock (_gate) return _disposed ? 0 : _player.Snapshot().PositionMs; }
        set => Run(() => _player.Seek(value));
    }

    /// <summary>0 when nothing is loaded or the file does not say.</summary>
    public long Duration { get { lock (_gate) return _disposed ? 0 : _player.Snapshot().DurationMs; } }

    private int _crossfadeSeconds = 3;
    /// <summary>Seconds: the old song fades out over half of it, then the new one fades in over the other half.</summary>
    public int CrossfadeDuration
    {
        get => _crossfadeSeconds;
        set => Run(() => { _crossfadeSeconds = value; _transport.SetCrossfade(Math.Max(0, value) * 1000L); });
    }

    // The apps' setting is stored here; the engine's normalization is not switched on for it.
    public bool NormalizationEnabled { get; set; } = true;

    private int _masterVolume = 100;
    private int _inAppVolume = 100;
    private bool _remoteMuted;

    public bool IsRemoteMuted => _remoteMuted;

    public void SetRemoteMuted(bool muted) => Run(() => { _remoteMuted = muted; ApplyVolume(); });

    /// <summary>Normalization volume, 0-200 % (above 100 amplifies).</summary>
    public int MasterVolume
    {
        get => _masterVolume;
        set => Run(() => { _masterVolume = Math.Clamp(value, 0, 200); ApplyVolume(); });
    }

    /// <summary>Independent in-app volume adjustment, 0-100 %.</summary>
    public int InAppVolume
    {
        get => _inAppVolume;
        set => Run(() => { _inAppVolume = Math.Clamp(value, 0, 100); ApplyVolume(); });
    }

    // The sliders feel even on a cubic curve, which is also what the previous player used.
    private void ApplyVolume()
    {
        var level = _masterVolume / 100f * (_inAppVolume / 100f);
        _player.SetVolume(_remoteMuted ? 0f : level * level * level * _outputGain);
    }

    private bool _shuffle;
    public bool ShuffleEnabled { get => _shuffle; set => Run(() => { _shuffle = value; ApplyModes(); }); }

    private RepeatMode _repeat;
    public RepeatMode Repeat { get => _repeat; set => Run(() => { _repeat = value; ApplyModes(); }); }

    private void ApplyModes() => _transport.SetModes(_shuffle, _repeat switch
    {
        RepeatMode.RepeatOne => Engine.RepeatMode.One,
        RepeatMode.RepeatAll => Engine.RepeatMode.All,
        _ => Engine.RepeatMode.None,
    });

    public void Play(Track track, IEnumerable<Track>? playlist = null) => Run(() =>
    {
        if (playlist != null)
        {
            _queue = playlist.ToList();
            _transport.Reset(-1);
        }
        else if (!_queue.Contains(track))
        {
            _queue.Add(track);
        }
        var target = _queue.FindIndex(t => t.Path == track.Path);
        _transport.Change(_queue.Count, Math.Max(0, target), Now);
    });

    public void ReplaceQueue(IEnumerable<Track> tracks, Track? currentTrack) => Run(() =>
    {
        _queue = tracks.ToList();
        var index = currentTrack != null ? _queue.FindIndex(t => t.Path == currentTrack.Path) : -1;
        if (index < 0 && _queue.Count > 0) index = 0;
        _transport.Reset(index);
    });

    /// <summary>
    /// Loads <paramref name="track"/> with its queue, paused at <paramref name="positionMs"/>, without starting it, like
    /// Musify Android reopening where it left off. Play (Resume) then starts it from that position.
    /// </summary>
    public void Cue(Track track, IEnumerable<Track> playlist, long positionMs)
    {
        Run(() =>
        {
            _queue = playlist.ToList();
            var index = _queue.FindIndex(t => t.Path == track.Path);
            if (index < 0) { _queue.Insert(0, track); index = 0; }
            _transport.Cue(index);
            _currentTrack = track;
            if (_player.Load(track.Path, ++_loads)) _player.Seek(Math.Max(0, positionMs));
            _toldPlaying = null;
            _toldPosition = -1;
        });
        Raise(() => TrackChanged?.Invoke(track));
    }

    /// <summary>Fades the song out, then pauses it. The play button flips immediately.</summary>
    public void Pause() => Run(() =>
    {
        _transport.Pause();
        _toldPlaying = null;
    });

    /// <summary>Resumes the song and fades it back in.</summary>
    public void Resume() => Run(() =>
    {
        StartOutput();
        _transport.Resume(Now);
        _toldPlaying = null;
    });

    public void Stop() => Run(() =>
    {
        _transport.Stop();
        Spectrum.Spectrum.Instance.Reset();
    });

    public void Next() => Run(() => _transport.Next(_queue.Count, true, Now));

    /// <summary>Restarts the current song past 3 seconds, otherwise goes back one.</summary>
    public void Previous() => Run(() =>
    {
        var before = _transport.Snapshot(Now).Serial;
        StartOutput();
        _transport.Previous(_queue.Count, Now);
        if (_transport.Snapshot(Now).Serial != before) return;
        _toldPlaying = null; // restarted: it plays even if it was paused
        _toldPosition = -1;
    });

    private static long Now => Environment.TickCount64;

    private async Task TickAsync()
    {
        using var timer = new PeriodicTimer(TimeSpan.FromMilliseconds(TickMs));
        try
        {
            while (await timer.WaitForNextTickAsync(_closing.Token))
            {
                try { Run(); }
                catch (Exception ex) { Debug.WriteLine($"[MediaManager] {ex.Message}"); }
            }
        }
        catch (OperationCanceledException) { }
    }

    // Does one thing, moves the transport on, and then tells the listeners what changed, outside the lock.
    private void Run(Action? operation = null)
    {
        var events = new List<Action>();
        lock (_gate)
        {
            if (_disposed) return;
            operation?.Invoke();
            Advance(events);
        }
        foreach (var e in events) Raise(e);
    }

    private static void Raise(Action handler)
    {
        try { handler(); }
        catch (Exception ex) { Debug.WriteLine($"[MediaManager] Event handler: {ex.Message}"); }
    }

    private void Advance(List<Action> events)
    {
        var now = Now;
        var changed = Remember(_transport.Snapshot(now));
        var load = _transport.Tick(_queue.Count, now);
        if (load >= 0)
        {
            changed |= Remember(_transport.Snapshot(now));
            var track = _chosen;
            Spectrum.Spectrum.Instance.Reset();
            var ok = track != null && StartOutput() && _player.Load(track.Path, ++_loads);
            if (track != null)
            {
                _currentTrack = track;
                events.Add(() => TrackChanged?.Invoke(track));
            }
            _transport.Loaded(ok, now);
            _toldPosition = -1;
        }

        var state = _transport.Snapshot(now);
        if (_toldPlaying != state.Playing)
        {
            var playing = state.Playing;
            _toldPlaying = playing;
            Spectrum.Spectrum.Instance.IsPlaybackActive = playing;
            if (playing) Spectrum.SpectrumAudioCapture.Instance.Start();
            else
            {
                Spectrum.SpectrumAudioCapture.Instance.Stop();
                Spectrum.Spectrum.Instance.Reset();
            }
            events.Add(() => PlaybackStatusChanged?.Invoke(playing));
        }

        var heard = _player.Snapshot();
        if (heard.State != Engine.PlaybackState.Idle &&
            (_toldPosition < 0 || heard.PositionMs < _toldPosition || heard.PositionMs - _toldPosition >= PositionStepMs))
        {
            var position = heard.PositionMs;
            _toldPosition = position;
            events.Add(() => PositionChanged?.Invoke(position));
        }

        if (state.FadeProgress >= 0)
        {
            double progress = state.FadeProgress;
            var half = (int)state.HalfFadeMs;
            _toldFade = true;
            events.Add(() => CrossfadeProgress?.Invoke(progress, half));
        }
        else if (_toldFade || changed)
        {
            _toldFade = false;
            events.Add(() => CrossfadeProgress?.Invoke(-1, 0));
        }
    }

    private bool Remember(Engine.TransportState state)
    {
        if (state.Serial == _serial) return false;
        _serial = state.Serial;
        _chosen = state.Index >= 0 && state.Index < _queue.Count ? _queue[state.Index] : null;
        return true;
    }

    // Opened on first use. Without a sound device nothing plays, and the next attempt tries again.
    private bool StartOutput()
    {
        if (_output) return true;
        try
        {
            _player.StartOutput(appName: _applicationName);
            _output = true;
        }
        catch (XIME.Interop.PInvoke.XimeException ex)
        {
            Debug.WriteLine($"[MediaManager] No sound output: {ex.Message}");
        }
        return _output;
    }

    public void Dispose()
    {
        lock (_gate)
        {
            if (_disposed) return;
            _disposed = true;
            _closing.Cancel();
            _transport.Dispose();
            _player.Dispose();
        }
    }
}
