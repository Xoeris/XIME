namespace XIME.Interop.PInvoke.Graphics;

/// <summary>NGPER upscaling. Outputs belong to the upscaler and last until its next output or disposal.</summary>
public sealed class Upscaler : XimeEffect
{
    private Upscaler(XimeDevice device, IntPtr handle) : base(device, handle) { }

    public static Upscaler Create(XimeDevice device, UpscalerQuality quality = UpscalerQuality.Auto)
    {
        Check(NativeMethods.xime_upscaler_create(device.NativeHandle, (int)quality, out var handle));
        return new Upscaler(device, handle);
    }

    public XimeImage Process(XimeImage source, int targetWidth, int targetHeight)
    {
        Check(NativeMethods.xime_upscaler_process(Handle, source, targetWidth, targetHeight, out var image));
        return image;
    }

    /// <summary>Call on a scene cut.</summary>
    public void ResetHistory() => Check(NativeMethods.xime_upscaler_reset_history(Handle));

    private protected override void Destroy(IntPtr handle) => NativeMethods.xime_upscaler_destroy(handle);
}

/// <summary>NGFG frame generation. Outputs belong to the generator and last until its next output or disposal.</summary>
public sealed class FrameGenerator : XimeEffect
{
    private FrameGenerator(XimeDevice device, IntPtr handle) : base(device, handle) { }

    public static FrameGenerator Create(XimeDevice device, FramePacingConfig? config = null)
    {
        var pacing = config ?? FramePacingConfig.Default();
        Check(NativeMethods.xime_frame_generator_create(device.NativeHandle, in pacing, out var handle));
        return new FrameGenerator(device, handle);
    }

    public unsafe PacingDecision Submit(XimeImage color, XimeImage motionVectors = default, XimeImage depth = default)
    {
        PacingDecision decision = default;
        decision.StructSize = (uint)sizeof(PacingDecision);
        Check(NativeMethods.xime_frame_generator_submit(Handle, color, motionVectors, depth, &decision));
        return decision;
    }

    /// <summary>Phase in (0, 1). Throws NotReady until two frames of one size have been submitted.</summary>
    public XimeImage Generate(float phase = 0.5f)
    {
        Check(NativeMethods.xime_frame_generator_generate(Handle, phase, out var image));
        return image;
    }

    public void Reset() => Check(NativeMethods.xime_frame_generator_reset(Handle));

    private protected override void Destroy(IntPtr handle) => NativeMethods.xime_frame_generator_destroy(handle);
}

/// <summary>Frosted glass blur.</summary>
public sealed class Glass : XimeEffect
{
    private Glass(XimeDevice device, IntPtr handle) : base(device, handle) { }

    public static Glass Create(XimeDevice device, GlassConfig? config = null)
    {
        var settings = config ?? GlassConfig.Default();
        Check(NativeMethods.xime_glass_create(device.NativeHandle, in settings, out var handle));
        return new Glass(device, handle);
    }

    /// <summary>The blurred source at downsampled size; valid until the next Blur or disposal.</summary>
    public XimeImage Blur(XimeImage source)
    {
        Check(NativeMethods.xime_glass_blur(Handle, source, out var image));
        return image;
    }

    /// <summary>Alpha-blends the frosted look of <paramref name="blurred"/> over all of the target.</summary>
    public void Composite(XimeImage blurred, XimeImage target) =>
        Check(NativeMethods.xime_glass_composite(Handle, blurred, target));

    private protected override void Destroy(IntPtr handle) => NativeMethods.xime_glass_destroy(handle);
}
