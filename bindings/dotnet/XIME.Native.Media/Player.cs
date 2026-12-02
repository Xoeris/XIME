using System.Runtime.InteropServices;
using System.Text;
using Microsoft.Win32.SafeHandles;

namespace XIME.Interop.PInvoke.Media;

public enum PlaybackState
{
    Idle = 0,
    Paused = 1,
    Playing = 2,
    Ended = 3,
}

/// <summary>What is being heard now. DurationMs is 0 when the file does not say.</summary>
[StructLayout(LayoutKind.Sequential)]
public readonly struct PlayerState
{
    private readonly int _state;
    private readonly int _reserved;

    public readonly ulong Id;
    public readonly long PositionMs;
    public readonly long DurationMs;
    /// <summary>Times the output ran out of decoded audio while playing.</summary>
    public readonly ulong Underruns;

    public PlaybackState State => (PlaybackState)_state;
}

/// <summary>
/// XIME's playback engine: decodes files, joins tracks without a gap or with a crossfade, and plays them on the default
/// sound output (desktop only). Ids are yours; they are reported back by Snapshot. Calls may come from any thread.
/// Dispose it when done. The xime_media_c native library must be loadable.
/// </summary>
public sealed class Player : IDisposable
{
    /// <summary>Media ABI version these bindings were written against.</summary>
    public const uint AbiVersion = 9;

    private readonly PlayerHandle _handle;

    internal PlayerHandle Handle => _handle;

    public Player(uint sampleRate = 48000) =>
        Check(NativeMethods.xime_player_create(AbiVersion, sampleRate, out _handle));

    /// <summary>Starts the sound output. <paramref name="silent"/> discards the audio, for tests.
    /// <paramref name="appName"/> is what a system mixer shows.</summary>
    public void StartOutput(bool silent = false, string? appName = null) =>
        Check(NativeMethods.xime_player_start_output(_handle, silent ? 1 : 0, appName));

    /// <summary>A gain of 0 to 8; above 1 amplifies and clips at full scale.</summary>
    public void SetVolume(float volume) => Check(NativeMethods.xime_player_set_volume(_handle, volume));

    public void StopOutput() => Check(NativeMethods.xime_player_stop_output(_handle));

    /// <summary>Replaces the current and next tracks. False, changing nothing, if the file cannot be decoded.</summary>
    public unsafe bool Load(string path, ulong id) => Open(path, id, &NativeLoad);

    /// <summary>The track to continue with. False if nothing is loaded or the file cannot be decoded.</summary>
    public unsafe bool SetNext(string path, ulong id) => Open(path, id, &NativeSetNext);

    public void ClearNext() => Check(NativeMethods.xime_player_clear_next(_handle));
    public void Play() => Check(NativeMethods.xime_player_play(_handle));
    public void Pause() => Check(NativeMethods.xime_player_pause(_handle));
    /// <summary>Forgets the tracks.</summary>
    public void Stop() => Check(NativeMethods.xime_player_stop(_handle));
    public void Seek(long positionMs) => Check(NativeMethods.xime_player_seek(_handle, positionMs));
    /// <summary>How long play, pause and a newly loaded track take to fade; 0 switches at once.</summary>
    public void SetFade(long milliseconds) => Check(NativeMethods.xime_player_set_fade(_handle, milliseconds));
    /// <summary>Overlap between a track and the next one; 0 turns it off.</summary>
    public void SetCrossfade(long milliseconds) => Check(NativeMethods.xime_player_set_crossfade(_handle, milliseconds));

    /// <summary>False if there was no crossfade to start.</summary>
    public bool CrossfadeToNext()
    {
        Check(NativeMethods.xime_player_crossfade_to_next(_handle, out var started));
        return started != 0;
    }

    /// <summary><paramref name="target"/> is 0 to 2, the peak level aimed for.</summary>
    public void SetNormalization(bool enabled, float target) =>
        Check(NativeMethods.xime_player_set_normalization(_handle, enabled ? 1 : 0, target));

    /// <summary><paramref name="level"/> is 0 to 100.</summary>
    public void SetResonance(bool enabled, int level) =>
        Check(NativeMethods.xime_player_set_resonance(_handle, enabled ? 1 : 0, level));

    public PlayerState Snapshot()
    {
        Check(NativeMethods.xime_player_snapshot(_handle, out var state));
        return state;
    }

    public void Dispose() => _handle.Dispose();

    private static unsafe int NativeLoad(PlayerHandle player, byte* path, nuint length, ulong id) =>
        NativeMethods.xime_player_load(player, path, length, id);

    private static unsafe int NativeSetNext(PlayerHandle player, byte* path, nuint length, ulong id) =>
        NativeMethods.xime_player_set_next(player, path, length, id);

    private unsafe bool Open(string path, ulong id, delegate*<PlayerHandle, byte*, nuint, ulong, int> open)
    {
        ArgumentException.ThrowIfNullOrEmpty(path);
        var utf8 = Encoding.UTF8.GetBytes(path);
        int status;
        fixed (byte* data = utf8)
            status = open(_handle, data, (nuint)utf8.Length, id);
        if ((XimeStatus)status == XimeStatus.Unsupported) return false;
        Check(status);
        return true;
    }

    private static void Check(int status)
    {
        if (status != 0) throw new XimeException((XimeStatus)status);
    }
}

// A SafeHandle keeps the player alive during calls and frees it if the owner forgets to.
internal sealed class PlayerHandle : SafeHandleZeroOrMinusOneIsInvalid
{
    public PlayerHandle() : base(ownsHandle: true) { }

    protected override bool ReleaseHandle()
    {
        NativeMethods.xime_player_destroy(handle);
        return true;
    }
}
