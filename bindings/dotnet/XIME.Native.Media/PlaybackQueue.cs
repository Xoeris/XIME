using Microsoft.Win32.SafeHandles;

namespace XIME.Interop.PInvoke.Media;

public enum RepeatMode
{
    None = 0,
    One = 1,
    All = 2,
}

/// <summary>
/// XIME's playback queue. Items are ids you map to your tracks; 0 means "no item". Dispose it when done.
/// The xime_media_c native library must be loadable.
/// </summary>
public sealed class PlaybackQueue : IDisposable
{
    /// <summary>Media ABI version these bindings were written against.</summary>
    public const uint AbiVersion = 1;

    private readonly QueueHandle _handle;

    public PlaybackQueue(long? shuffleSeed = null)
    {
        var status = NativeMethods.xime_queue_create(AbiVersion, shuffleSeed ?? Random.Shared.NextInt64(), out _handle);
        Check(status);
    }

    public unsafe void SetItems(ReadOnlySpan<ulong> items)
    {
        fixed (ulong* data = items)
            Check(NativeMethods.xime_queue_set_items(_handle, data, (nuint)items.Length));
    }

    /// <summary>With reorder false the setting applies at the next rebuild.</summary>
    public void SetShuffle(bool enabled, bool reorder = true) =>
        Check(NativeMethods.xime_queue_set_shuffle(_handle, enabled ? 1 : 0, reorder ? 1 : 0));

    public void SetRepeat(RepeatMode mode) => Check(NativeMethods.xime_queue_set_repeat(_handle, (int)mode));

    /// <summary>Out-of-range indexes are ignored.</summary>
    public void JumpTo(int index) => Check(NativeMethods.xime_queue_jump_to(_handle, index));

    public int CurrentIndex
    {
        get
        {
            Check(NativeMethods.xime_queue_current_index(_handle, out var index));
            return index;
        }
    }

    public ulong Current => Get(NativeMethods.xime_queue_current);
    public ulong Next() => Get(NativeMethods.xime_queue_next);
    public ulong Previous() => Get(NativeMethods.xime_queue_previous);
    public ulong PeekNext() => Get(NativeMethods.xime_queue_peek_next);
    public ulong PeekPrevious() => Get(NativeMethods.xime_queue_peek_previous);

    /// <summary>False if the position is outside the queue.</summary>
    public bool Remove(int position) => Changed(NativeMethods.xime_queue_remove(_handle, position));

    /// <summary>False if either position is outside the queue.</summary>
    public bool Move(int from, int to) => Changed(NativeMethods.xime_queue_move(_handle, from, to));

    /// <summary>A copy of the playing order.</summary>
    public unsafe ulong[] Items()
    {
        while (true)
        {
            Check(NativeMethods.xime_queue_items(_handle, null, 0, out var count));
            var items = new ulong[(int)count];
            fixed (ulong* data = items)
                Check(NativeMethods.xime_queue_items(_handle, data, (nuint)items.Length, out count));
            if (count == (nuint)items.Length) return items;
        }
    }

    public void Dispose() => _handle.Dispose();

    private delegate int Query(QueueHandle queue, out ulong item);

    private ulong Get(Query query)
    {
        Check(query(_handle, out var item));
        return item;
    }

    private static bool Changed(int status)
    {
        if ((XimeStatus)status == XimeStatus.InvalidArgument) return false;
        Check(status);
        return true;
    }

    private static void Check(int status)
    {
        if (status != 0) throw new XimeException((XimeStatus)status);
    }
}

// A SafeHandle keeps the queue alive during calls and frees it if the owner forgets to.
internal sealed class QueueHandle : SafeHandleZeroOrMinusOneIsInvalid
{
    public QueueHandle() : base(ownsHandle: true) { }

    protected override bool ReleaseHandle()
    {
        NativeMethods.xime_queue_destroy(handle);
        return true;
    }
}
