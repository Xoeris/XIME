using System.Runtime.CompilerServices;
using System.Runtime.InteropServices;

namespace XIME.Interop.PInvoke.Graphics;

internal static unsafe partial class NativeMethods
{
    private const string Library = "xime_graphics_c";

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial int xime_device_create(uint abiVersion, int backend, out IntPtr device);

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial void xime_device_destroy(IntPtr device);

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial int xime_device_get_capabilities(IntPtr device, NativeCapabilities* capabilities);

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial int xime_image_create(IntPtr device, int width, int height, byte* pixels, nuint size, out XimeImage image);

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial void xime_image_destroy(IntPtr device, XimeImage image);

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial int xime_image_read(IntPtr device, XimeImage image, byte* output, nuint size);

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial int xime_upscaler_create(IntPtr device, int quality, out IntPtr upscaler);

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial void xime_upscaler_destroy(IntPtr upscaler);

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial int xime_upscaler_process(IntPtr upscaler, XimeImage source, int targetWidth, int targetHeight, out XimeImage image);

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial int xime_upscaler_reset_history(IntPtr upscaler);

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial void xime_frame_pacing_config_init(out FramePacingConfig config);

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial int xime_frame_generator_create(IntPtr device, in FramePacingConfig config, out IntPtr generator);

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial void xime_frame_generator_destroy(IntPtr generator);

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial int xime_frame_generator_submit(IntPtr generator, XimeImage color, XimeImage motionVectors, XimeImage depth, PacingDecision* decision);

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial int xime_frame_generator_generate(IntPtr generator, float phase, out XimeImage image);

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial int xime_frame_generator_reset(IntPtr generator);

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial void xime_glass_config_init(out GlassConfig config);

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial int xime_glass_create(IntPtr device, in GlassConfig config, out IntPtr glass);

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial void xime_glass_destroy(IntPtr glass);

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial int xime_glass_blur(IntPtr glass, XimeImage source, out XimeImage image);

    [LibraryImport(Library)]
    [UnmanagedCallConv(CallConvs = [typeof(CallConvCdecl)])]
    internal static partial int xime_glass_composite(IntPtr glass, XimeImage blurred, XimeImage target);
}
