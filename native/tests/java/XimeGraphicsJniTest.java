import xime.interop.jni.XimeException;
import xime.interop.jni.graphics.FrameGenerator;
import xime.interop.jni.graphics.Glass;
import xime.interop.jni.graphics.GlassConfig;
import xime.interop.jni.graphics.PacingConfig;
import xime.interop.jni.graphics.Upscaler;
import xime.interop.jni.graphics.XimeDevice;
import xime.interop.jni.graphics.XimeImage;

public final class XimeGraphicsJniTest {
    private static native boolean initContext(int size);

    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }

    private static void fails(int status, Runnable call, String what) {
        try {
            call.run();
        } catch (XimeException e) {
            check(e.status() == status, what + ": status " + e.status());
            return;
        }
        throw new AssertionError(what + ": did not throw");
    }

    private static boolean isColour(XimeDevice device, XimeImage image, int r, int g, int b, int tolerance) {
        byte[] p = new byte[image.width * image.height * 4];
        device.readImage(image, p);
        for (int i = 0; i < p.length; i += 4)
            if (Math.abs((p[i] & 255) - r) > tolerance || Math.abs((p[i + 1] & 255) - g) > tolerance
                    || Math.abs((p[i + 2] & 255) - b) > tolerance) return false;
        return true;
    }

    public static void main(String[] args) throws InterruptedException {
        System.loadLibrary("xime_test_egl");
        fails(5, () -> XimeDevice.create(), "no context");
        if (!initContext(64)) {
            System.out.println("SKIP: no EGL OpenGL ES context");
            System.exit(77);
        }
        try (XimeDevice vulkan = XimeDevice.create(XimeDevice.BACKEND_VULKAN)) {
            XimeImage a = vulkan.createImage(32, 32, null);
            check(Upscaler.create(vulkan, Upscaler.QUALITY_AUTO).process(a, 64, 64).width == 64, "NGPER on Vulkan");
            FrameGenerator.create(vulkan).submit(a);
            Glass glass = Glass.create(vulkan);
            glass.composite(glass.blur(a), a);
        } catch (XimeException e) {
            check(e.status() == 4 || e.status() == 5, "Vulkan unavailable: " + e.status());
            System.out.println("Vulkan not tested: " + e.getMessage());
        }

        XimeDevice device = XimeDevice.create();
        check(device.capabilities().maxImageSize >= 2048 && !device.capabilities().deviceName.isEmpty(), "capabilities");

        byte[] pixels = new byte[64 * 64 * 4];
        for (int i = 0; i < pixels.length; i += 4) {
            pixels[i] = 102;
            pixels[i + 1] = (byte) 153;
            pixels[i + 2] = 51;
            pixels[i + 3] = (byte) 255;
        }
        XimeImage source = device.createImage(64, 64, pixels);
        check(isColour(device, source, 102, 153, 51, 0), "round trip");
        fails(1, () -> device.createImage(64, 64, new byte[4]), "short pixels");
        fails(1, () -> device.readImage(source, new byte[4]), "short read");

        Upscaler upscaler = Upscaler.create(device, Upscaler.QUALITY_AUTO);
        XimeImage big = upscaler.process(source, 128, 96);
        check(big.width == 128 && big.height == 96 && isColour(device, big, 102, 153, 51, 24), "upscale");
        fails(1, () -> upscaler.process(XimeImage.NONE, 128, 96), "no source");
        upscaler.resetHistory();

        PacingConfig pacing = new PacingConfig();
        check(pacing.frameMultiplier == 2 && pacing.targetRefreshHz == 120.0f, "pacing defaults");
        FrameGenerator generator = FrameGenerator.create(device, pacing);
        fails(6, () -> generator.generate(0.5f), "not ready");
        generator.submit(source);
        Thread.sleep(33);
        check(generator.submit(source).shouldGenerate, "pacing");
        check(isColour(device, generator.generate(0.5f), 102, 153, 51, 6), "generated");
        generator.reset();

        GlassConfig config = new GlassConfig();
        check(config.iterations == 3 && config.opacity == 1.0f, "glass defaults");
        config.tintRgba[0] = 1;
        config.tintRgba[1] = 0;
        config.tintRgba[2] = 0;
        config.tintRgba[3] = 1;
        config.noiseIntensity = 0;
        Glass glass = Glass.create(device, config);
        XimeImage target = device.createImage(64, 64, new byte[64 * 64 * 4]);
        glass.composite(glass.blur(source), target);
        check(!isColour(device, target, 0, 0, 0, 8), "composite");

        upscaler.close();
        upscaler.close();
        try {
            upscaler.resetHistory();
            check(false, "use after close");
        } catch (IllegalStateException expected) {
        }
        device.destroyImage(target);
        device.close(); // closes the remaining effects
        check(generator.isClosed() && glass.isClosed() && device.isClosed(), "device closes effects");
        System.out.println("JNI graphics binding ok");
    }
}
