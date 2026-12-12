package xime.interop.jni.graphics;

/** NGFG frame pacing. A new instance holds the native defaults. */
public final class PacingConfig {
    static {
        System.loadLibrary("xime_graphics_jni");
    }

    public float targetRefreshHz;
    public int frameMultiplier;
    public float maxAddedLatencyMs;
    public float minRealFps;
    public float smoothingAlpha;

    public PacingConfig() {
        float[] v = new float[5];
        nativeDefaults(v);
        targetRefreshHz = v[0];
        frameMultiplier = (int) v[1];
        maxAddedLatencyMs = v[2];
        minRealFps = v[3];
        smoothingAlpha = v[4];
    }

    float[] values() {
        return new float[] {targetRefreshHz, frameMultiplier, maxAddedLatencyMs, minRealFps, smoothingAlpha};
    }

    private static native void nativeDefaults(float[] out);
}
