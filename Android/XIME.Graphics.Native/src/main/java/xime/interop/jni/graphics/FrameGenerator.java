package xime.interop.jni.graphics;

/** NGFG frame generation. Output images belong to the generator and last until its next output or close. */
public final class FrameGenerator extends Effect {
    public static final class PacingDecision {
        public final boolean shouldGenerate;
        public final int generatedFramesToEmit;
        public final float interpolationPhase;
        public final double targetIntervalMs;

        private PacingDecision(double[] v) {
            shouldGenerate = v[0] != 0;
            generatedFramesToEmit = (int) v[1];
            interpolationPhase = (float) v[2];
            targetIntervalMs = v[3];
        }
    }

    private FrameGenerator(XimeDevice device, long handle) {
        super(device, handle);
    }

    public static FrameGenerator create(XimeDevice device) {
        return create(device, new PacingConfig());
    }

    public static FrameGenerator create(XimeDevice device, PacingConfig config) {
        long[] out = new long[1];
        check(nativeCreate(device.handle(), config.values(), out));
        return new FrameGenerator(device, out[0]);
    }

    public PacingDecision submit(XimeImage color) {
        return submit(color, XimeImage.NONE, XimeImage.NONE);
    }

    /** Records a real frame. Pass {@link XimeImage#NONE} for missing motion vectors or depth. */
    public PacingDecision submit(XimeImage color, XimeImage motionVectors, XimeImage depth) {
        long[] images = {color.handle, color.width, color.height, motionVectors.handle, motionVectors.width,
                motionVectors.height, depth.handle, depth.width, depth.height};
        double[] decision = new double[4];
        check(nativeSubmit(handle(), images, decision));
        return new PacingDecision(decision);
    }

    /**
     * @param phase in (0, 1), between the last two submitted frames.
     * @throws xime.interop.jni.XimeException NOT_READY until two frames of one size have been submitted.
     */
    public XimeImage generate(float phase) {
        long[] out = new long[3];
        check(nativeGenerate(handle(), phase, out));
        return XimeImage.of(out);
    }

    public void reset() {
        check(nativeReset(handle()));
    }

    @Override
    void destroy(long handle) {
        nativeDestroy(handle);
    }

    private static native int nativeCreate(long device, float[] config, long[] out);

    private static native void nativeDestroy(long generator);

    private static native int nativeSubmit(long generator, long[] images, double[] decision);

    private static native int nativeGenerate(long generator, float phase, long[] out);

    private static native int nativeReset(long generator);
}
