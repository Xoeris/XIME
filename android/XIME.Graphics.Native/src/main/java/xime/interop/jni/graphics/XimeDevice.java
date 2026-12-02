package xime.interop.jni.graphics;

import java.util.ArrayList;
import java.util.List;

/**
 * XIME graphics device. Create it, use it and everything made from it, and close it on one thread; for OpenGL ES
 * that is the thread whose GL context is current. These classes are not thread-safe.
 */
public final class XimeDevice extends NativeObject {
    /** Graphics ABI version these bindings were written against. */
    public static final int ABI_VERSION = 1;

    public static final int BACKEND_OPENGL_ES = 0;
    public static final int BACKEND_VULKAN = 1;

    public static final class Capabilities {
        public final int backend;
        public final int maxImageSize;
        public final String deviceName;
        public final String apiVersion;

        private Capabilities(int[] numbers, String[] names) {
            backend = numbers[0];
            maxImageSize = numbers[1];
            deviceName = names[0];
            apiVersion = names[1];
        }
    }

    final List<Effect> effects = new ArrayList<>();

    private XimeDevice(long handle) {
        super(handle);
    }

    public static XimeDevice create() {
        return create(BACKEND_OPENGL_ES);
    }

    /** @throws xime.interop.jni.XimeException if the backend is unsupported or no GL context is current. */
    public static XimeDevice create(int backend) {
        long[] out = new long[1];
        check(nativeCreate(ABI_VERSION, backend, out));
        return new XimeDevice(out[0]);
    }

    public Capabilities capabilities() {
        int[] numbers = new int[2];
        String[] names = new String[2];
        check(nativeCapabilities(handle(), numbers, names));
        return new Capabilities(numbers, names);
    }

    /** @param pixels tightly packed RGBA8 of width * height * 4 bytes, or null to leave the contents undefined. */
    public XimeImage createImage(int width, int height, byte[] pixels) {
        long[] out = new long[3];
        check(nativeCreateImage(handle(), width, height, pixels, out));
        return XimeImage.of(out);
    }

    /** Frees an image from createImage; effect outputs and host textures are left alone. */
    public void destroyImage(XimeImage image) {
        nativeDestroyImage(handle(), image.handle, image.width, image.height);
    }

    /** @param out exactly width * height * 4 bytes. Slow: waits for the GPU. */
    public void readImage(XimeImage image, byte[] out) {
        check(nativeReadImage(handle(), image.handle, image.width, image.height, out));
    }

    /** Closes every effect made from this device, then the device. */
    @Override
    public void close() {
        for (Effect effect : new ArrayList<>(effects)) effect.close();
        super.close();
    }

    @Override
    void destroy(long handle) {
        nativeDestroy(handle);
    }

    private static native int nativeCreate(int abiVersion, int backend, long[] out);

    private static native void nativeDestroy(long device);

    private static native int nativeCapabilities(long device, int[] numbers, String[] names);

    private static native int nativeCreateImage(long device, int width, int height, byte[] pixels, long[] out);

    private static native void nativeDestroyImage(long device, long handle, int width, int height);

    private static native int nativeReadImage(long device, long handle, int width, int height, byte[] out);
}
