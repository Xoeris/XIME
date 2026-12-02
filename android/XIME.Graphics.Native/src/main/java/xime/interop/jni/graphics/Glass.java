package xime.interop.jni.graphics;

/** Frosted glass blur. */
public final class Glass extends Effect {
    private Glass(XimeDevice device, long handle) {
        super(device, handle);
    }

    public static Glass create(XimeDevice device) {
        return create(device, new GlassConfig());
    }

    public static Glass create(XimeDevice device, GlassConfig config) {
        long[] out = new long[1];
        check(nativeCreate(device.handle(), config.values(), out));
        return new Glass(device, out[0]);
    }

    /** The blurred source at downsampled size; owned by this object until the next blur or close. */
    public XimeImage blur(XimeImage source) {
        long[] out = new long[3];
        check(nativeBlur(handle(), source.handle, source.width, source.height, out));
        return XimeImage.of(out);
    }

    /** Alpha-blends the frosted look of {@code blurred} over all of {@code target}. */
    public void composite(XimeImage blurred, XimeImage target) {
        check(nativeComposite(handle(), blurred.handle, blurred.width, blurred.height, target.handle, target.width,
                target.height));
    }

    @Override
    void destroy(long handle) {
        nativeDestroy(handle);
    }

    private static native int nativeCreate(long device, float[] config, long[] out);

    private static native void nativeDestroy(long glass);

    private static native int nativeBlur(long glass, long handle, int width, int height, long[] out);

    private static native int nativeComposite(long glass, long blurred, int blurredWidth, int blurredHeight,
            long target, int targetWidth, int targetHeight);
}
