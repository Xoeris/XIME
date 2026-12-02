using System.Runtime.InteropServices;
using Microsoft.Win32.SafeHandles;

namespace XIME.Interop.PInvoke.Media;

/// <summary>Where playback stands. FadeProgress is -1 when no song is fading in.</summary>
[StructLayout(LayoutKind.Sequential)]
public readonly struct TransportState
{
    public readonly int Index;
    private readonly int _playing;
    /// <summary>Goes up with every change of song.</summary>
    public readonly uint Serial;
    public readonly float FadeProgress;
    public readonly long HalfFadeMs;

    public bool Playing => _playing != 0;
}

/// <summary>
/// The playback rules over a <see cref="Player"/>: next, previous, shuffle, repeat and the song change that fades the
/// old song out and then the new one in. You keep the track list and name tracks by position; when <see cref="Tick"/>
/// returns a position, load that track into the player and call <see cref="Loaded"/>. Times are milliseconds from a
/// steady clock. Calls, and that loading, must not overlap.
/// </summary>
public sealed class Transport : IDisposable
{
    private readonly TransportHandle _handle;

    public Transport(Player player, ulong seed)
    {
        // The transport uses the player until it is destroyed, so it holds on to it.
        var added = false;
        player.Handle.DangerousAddRef(ref added);
        var status = NativeMethods.xime_transport_create(player.Handle, seed, out _handle);
        if (status != 0)
        {
            player.Handle.DangerousRelease();
            throw new XimeException((XimeStatus)status);
        }
        _handle.Player = player.Handle;
    }

    /// <summary>The whole crossfade: half fading out, half fading in.</summary>
    public void SetCrossfade(long milliseconds) => Check(NativeMethods.xime_transport_set_crossfade(_handle, milliseconds));

    public void SetModes(bool shuffle, RepeatMode repeat) =>
        Check(NativeMethods.xime_transport_set_modes(_handle, shuffle ? 1 : 0, (int)repeat));

    /// <summary>The list was replaced; <paramref name="index"/> is the current track's position, or -1.</summary>
    public void Reset(int index) => Check(NativeMethods.xime_transport_reset(_handle, index));

    /// <summary>Stops and makes <paramref name="index"/> current; load it and seek yourself.</summary>
    public void Cue(int index) => Check(NativeMethods.xime_transport_cue(_handle, index));

    public void Change(int count, int index, long now) => Check(NativeMethods.xime_transport_change(_handle, count, index, now));
    public void Next(int count, bool manual, long now) =>
        Check(NativeMethods.xime_transport_next(_handle, count, manual ? 1 : 0, now));
    public void Previous(int count, long now) => Check(NativeMethods.xime_transport_previous(_handle, count, now));
    public void Pause() => Check(NativeMethods.xime_transport_pause(_handle));
    public void Resume(long now) => Check(NativeMethods.xime_transport_resume(_handle, now));
    public void Stop() => Check(NativeMethods.xime_transport_stop(_handle));

    /// <summary>The position to load now, or -1. Call it every few tens of milliseconds.</summary>
    public int Tick(int count, long now)
    {
        Check(NativeMethods.xime_transport_tick(_handle, count, now, out var load));
        return load;
    }

    public void Loaded(bool ok, long now) => Check(NativeMethods.xime_transport_loaded(_handle, ok ? 1 : 0, now));

    public TransportState Snapshot(long now)
    {
        Check(NativeMethods.xime_transport_snapshot(_handle, now, out var state));
        return state;
    }

    public void Dispose() => _handle.Dispose();

    private static void Check(int status)
    {
        if (status != 0) throw new XimeException((XimeStatus)status);
    }
}

internal sealed class TransportHandle : SafeHandleZeroOrMinusOneIsInvalid
{
    public TransportHandle() : base(ownsHandle: true) { }

    internal PlayerHandle? Player { get; set; }

    protected override bool ReleaseHandle()
    {
        NativeMethods.xime_transport_destroy(handle);
        Player?.DangerousRelease();
        return true;
    }
}
