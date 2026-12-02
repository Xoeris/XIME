package xime.interop.jni.graphics;

/** NGPER upscaling. Output images belong to the upscaler and last until its next output or close. */
public final class Upscaler extends Effect {
    public static final int QUALITY_AUTO = -1;
    public static final int QUALITY_PERFORMANCE = 0;
    public static final int QUALITY_BALANCED = 1;
    public static final int QUALITY_QUALITY = 2;
    public static final int QUALITY_ULTRA = 3;

    private Upscaler(XimeDevice device, long handle) {
        super(device, handle);
    }

    public static Upscaler create(XimeDevice device, int quality) {
        long[] out = new long[1];
        check(nativeCreate(device.handle(), quality, out));
        return new Upscaler(device, out[0]);
    }

    public XimeImage process(XimeImage source, int targetWidth, int targetHeight) {
        long[] out = new long[3];
        check(nativeProcess(handle(), source.handle, source.width, source.height, targetWidth, targetHeight, out));
        return XimeImage.of(out);
    }

    /** Call on a scene cut. */
    public void resetHistory() {
        check(nativeResetHistory(handle()));
    }

    @Override
    void destroy(long handle) {
        nativeDestroy(handle);
    }

    private static native int nativeCreate(long device, int quality, long[] out);

    private static native void nativeDestroy(long upscaler);

    private static native int nativeProcess(long upscaler, long handle, int width, int height, int targetWidth,
            int targetHeight, long[] out);

    private static native int nativeResetHistory(long upscaler);
}
