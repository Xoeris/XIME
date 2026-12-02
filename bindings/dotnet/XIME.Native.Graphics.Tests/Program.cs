using System.Runtime.CompilerServices;
using System.Runtime.InteropServices;
using XIME.Interop.PInvoke;
using XIME.Interop.PInvoke.Graphics;

static void Check(bool ok, string what)
{
    if (!ok) throw new Exception("FAIL: " + what);
}

static void Fails(XimeStatus status, Action call, string what)
{
    try { call(); }
    catch (XimeException e) { Check(e.Status == status, $"{what}: {e.Status}"); return; }
    throw new Exception($"FAIL: {what}: did not throw");
}

static bool IsColour(XimeDevice device, XimeImage image, int r, int g, int b, int tolerance)
{
    var p = new byte[image.Width * image.Height * 4];
    device.ReadImage(image, p);
    for (var i = 0; i < p.Length; i += 4)
        if (Math.Abs(p[i] - r) > tolerance || Math.Abs(p[i + 1] - g) > tolerance || Math.Abs(p[i + 2] - b) > tolerance)
            return false;
    return true;
}

// The structs must have the C layout (64-bit).
Check(Unsafe.SizeOf<XimeImage>() == 16 && Unsafe.SizeOf<FramePacingConfig>() == 24
      && Unsafe.SizeOf<PacingDecision>() == 24 && Unsafe.SizeOf<GlassConfig>() == 72, "struct sizes");

Fails(XimeStatus.BackendFailure, () => XimeDevice.Create(), "no context");
if (TestEgl.xime_test_init_context(64) == 0)
{
    Console.WriteLine("SKIP: no EGL OpenGL ES context");
    return 77;
}
try
{
    using var vulkan = XimeDevice.Create(XimeBackend.Vulkan);
    var a = vulkan.CreateImage(32, 32);
    Check(Upscaler.Create(vulkan).Process(a, 64, 64).Width == 64, "NGPER on Vulkan");
    FrameGenerator.Create(vulkan).Submit(a);
    var frosted = Glass.Create(vulkan);
    frosted.Composite(frosted.Blur(a), a);
}
catch (XimeException e) when (e.Status is XimeStatus.Unsupported or XimeStatus.BackendFailure)
{
    Console.WriteLine("Vulkan not tested: " + e.Message);
}

var device = XimeDevice.Create();
var caps = device.GetCapabilities();
Check(caps.MaxImageSize >= 2048 && caps.DeviceName.Length > 0, "capabilities");

var pixels = new byte[64 * 64 * 4];
for (var i = 0; i < pixels.Length; i += 4)
    (pixels[i], pixels[i + 1], pixels[i + 2], pixels[i + 3]) = (102, 153, 51, 255);
var source = device.CreateImage(64, 64, pixels);
Check(IsColour(device, source, 102, 153, 51, 0), "round trip");
Fails(XimeStatus.InvalidArgument, () => device.CreateImage(64, 64, new byte[4]), "short pixels");
Fails(XimeStatus.InvalidArgument, () => device.ReadImage(source, new byte[4]), "short read");

var upscaler = Upscaler.Create(device);
var big = upscaler.Process(source, 128, 96);
Check(big is { Width: 128, Height: 96 } && IsColour(device, big, 102, 153, 51, 24), "upscale");
Fails(XimeStatus.InvalidArgument, () => upscaler.Process(XimeImage.None, 128, 96), "no source");
upscaler.ResetHistory();

var pacing = FramePacingConfig.Default();
Check(pacing is { FrameMultiplier: 2, TargetRefreshHz: 120 }, "pacing defaults");
var generator = FrameGenerator.Create(device, pacing);
Fails(XimeStatus.NotReady, () => generator.Generate(), "not ready");
generator.Submit(source);
Thread.Sleep(33); // stays on this thread, which owns the GL context
Check(generator.Submit(source).ShouldGenerate, "pacing");
Check(IsColour(device, generator.Generate(), 102, 153, 51, 6), "generated");
generator.Reset();

var config = GlassConfig.Default();
Check(config is { Iterations: 3, Opacity: 1 }, "glass defaults");
config.Tint = new Rgba(1, 0, 0, 1);
config.NoiseIntensity = 0;
var glass = Glass.Create(device, config);
var target = device.CreateImage(64, 64, new byte[64 * 64 * 4]);
glass.Composite(glass.Blur(source), target);
Check(!IsColour(device, target, 0, 0, 0, 8), "composite");

upscaler.Dispose();
upscaler.Dispose();
try { upscaler.ResetHistory(); Check(false, "use after dispose"); }
catch (ObjectDisposedException) { }
device.DestroyImage(target);
device.Dispose(); // disposes the remaining effects
Check(generator.IsClosed && glass.IsClosed && device.IsClosed, "device disposes effects");
Console.WriteLine("P/Invoke graphics binding ok");
return 0;

internal static partial class TestEgl
{
    [LibraryImport("xime_test_egl")]
    internal static partial int xime_test_init_context(int size);
}
