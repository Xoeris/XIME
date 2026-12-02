using System.Runtime.InteropServices;

namespace XIME.Interop.PInvoke.Graphics;

// These structs mirror xime_graphics.h field for field.

/// <summary>An RGBA8 image on the GPU. For OpenGL ES, Handle is the texture name.</summary>
[StructLayout(LayoutKind.Sequential)]
public readonly record struct XimeImage(ulong Handle, int Width, int Height)
{
    public static XimeImage None => default;
}

public enum XimeBackend
{
    OpenGLES = 0,
    Vulkan = 1,
}

public enum UpscalerQuality
{
    Auto = -1,
    Performance = 0,
    Balanced = 1,
    Quality = 2,
    Ultra = 3,
}

[StructLayout(LayoutKind.Sequential)]
public struct Rgba(float r, float g, float b, float a)
{
    public float R = r, G = g, B = b, A = a;
}

/// <summary>NGFG frame pacing. Start from <see cref="Default"/>.</summary>
[StructLayout(LayoutKind.Sequential)]
public struct FramePacingConfig
{
    internal uint StructSize;
    public float TargetRefreshHz;
    public int FrameMultiplier;
    public float MaxAddedLatencyMs;
    public float MinRealFps;
    public float SmoothingAlpha;

    public static FramePacingConfig Default()
    {
        NativeMethods.xime_frame_pacing_config_init(out var config);
        return config;
    }
}

[StructLayout(LayoutKind.Sequential)]
public struct PacingDecision
{
    internal uint StructSize;
    private int _shouldGenerate;
    public int GeneratedFramesToEmit;
    public float InterpolationPhase;
    public double TargetIntervalMs;

    public readonly bool ShouldGenerate => _shouldGenerate != 0;
}

/// <summary>Frosted glass settings. Start from <see cref="Default"/>.</summary>
[StructLayout(LayoutKind.Sequential)]
public struct GlassConfig
{
    internal uint StructSize;
    public int Iterations;
    public float Radius;
    public float DownsampleScale;
    public Rgba Tint;
    public float Saturation;
    public float Brightness;
    public float NoiseIntensity;
    public float CornerRadius;
    public Rgba Border;
    public float BorderWidth;
    public float Opacity;

    public static GlassConfig Default()
    {
        NativeMethods.xime_glass_config_init(out var config);
        return config;
    }
}

[StructLayout(LayoutKind.Sequential)]
internal unsafe struct NativeCapabilities
{
    public uint StructSize;
    public int Backend;
    public int MaxImageSize;
    public fixed byte DeviceName[128];
    public fixed byte ApiVersion[128];
}

public sealed record Capabilities(XimeBackend Backend, int MaxImageSize, string DeviceName, string ApiVersion);
