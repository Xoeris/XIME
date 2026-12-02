using System.Runtime.InteropServices;

namespace XIME.Interop.PInvoke.Graphics;

/// <summary>
/// A native handle that is destroyed once and never used afterwards. There is deliberately no finalizer:
/// destruction calls OpenGL and must happen on the thread that owns the context.
/// </summary>
public abstract class XimeGraphicsObject : IDisposable
{
    private IntPtr _handle;

    private protected XimeGraphicsObject(IntPtr handle) => _handle = handle;

    public bool IsClosed => _handle == IntPtr.Zero;

    private protected IntPtr Handle
    {
        get
        {
            ObjectDisposedException.ThrowIf(IsClosed, this);
            return _handle;
        }
    }

    private protected abstract void Destroy(IntPtr handle);

    public virtual void Dispose()
    {
        if (IsClosed) return;
        Destroy(_handle);
        _handle = IntPtr.Zero;
    }

    private protected static void Check(int status)
    {
        if (status != 0) throw new XimeException((XimeStatus)status);
    }
}

/// <summary>An object made from a device; disposing the device disposes it first.</summary>
public abstract class XimeEffect : XimeGraphicsObject
{
    private readonly XimeDevice _device;

    private protected XimeEffect(XimeDevice device, IntPtr handle) : base(handle)
    {
        _device = device;
        device.Effects.Add(this);
    }

    public override void Dispose()
    {
        base.Dispose();
        _device.Effects.Remove(this);
    }
}

/// <summary>
/// XIME graphics device (OpenGL ES). Use it and everything made from it on the thread whose GL context is
/// current. Not thread-safe. The xime_graphics_c native library must be loadable.
/// </summary>
public sealed class XimeDevice : XimeGraphicsObject
{
    /// <summary>Graphics ABI version these bindings were written against.</summary>
    public const uint AbiVersion = 1;

    internal List<XimeEffect> Effects { get; } = [];

    private XimeDevice(IntPtr handle) : base(handle) { }

    public static XimeDevice Create(XimeBackend backend = XimeBackend.OpenGLES)
    {
        Check(NativeMethods.xime_device_create(AbiVersion, (int)backend, out var handle));
        return new XimeDevice(handle);
    }

    public unsafe Capabilities GetCapabilities()
    {
        NativeCapabilities c = default;
        c.StructSize = (uint)sizeof(NativeCapabilities);
        Check(NativeMethods.xime_device_get_capabilities(Handle, &c));
        return new Capabilities((XimeBackend)c.Backend, c.MaxImageSize,
            Marshal.PtrToStringUTF8((IntPtr)c.DeviceName)!, Marshal.PtrToStringUTF8((IntPtr)c.ApiVersion)!);
    }

    /// <summary>Tightly packed RGBA8 of width * height * 4 bytes, or empty to leave the contents undefined.</summary>
    public unsafe XimeImage CreateImage(int width, int height, ReadOnlySpan<byte> pixels = default)
    {
        fixed (byte* data = pixels) // null for an empty span
        {
            Check(NativeMethods.xime_image_create(Handle, width, height, data, (nuint)pixels.Length, out var image));
            return image;
        }
    }

    /// <summary>Wraps a host-owned RGBA8 GL_TEXTURE_2D; the host keeps ownership. The name is not checked.</summary>
    public static XimeImage FromTexture(uint texture, int width, int height) => new(texture, width, height);

    /// <summary>Frees an image from CreateImage; effect outputs and host textures are left alone.</summary>
    public void DestroyImage(XimeImage image) => NativeMethods.xime_image_destroy(Handle, image);

    /// <summary>Output must be exactly width * height * 4 bytes. Slow: waits for the GPU.</summary>
    public unsafe void ReadImage(XimeImage image, Span<byte> output)
    {
        fixed (byte* data = output)
            Check(NativeMethods.xime_image_read(Handle, image, data, (nuint)output.Length));
    }

    /// <summary>Disposes every effect made from this device, then the device.</summary>
    public override void Dispose()
    {
        foreach (var effect in Effects.ToArray()) effect.Dispose();
        base.Dispose();
    }

    internal IntPtr NativeHandle => Handle;

    private protected override void Destroy(IntPtr handle) => NativeMethods.xime_device_destroy(handle);
}
