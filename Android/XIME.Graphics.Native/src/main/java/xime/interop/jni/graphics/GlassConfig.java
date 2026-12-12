package xime.interop.jni.graphics;

/** Frosted glass settings. A new instance holds the native defaults. */
public final class GlassConfig {
    static {
        System.loadLibrary("xime_graphics_jni");
    }

    public int iterations;
    public float radius;
    public float downsampleScale;
    public final float[] tintRgba = new float[4];
    public float saturation;
    public float brightness;
    public float noiseIntensity;
    public float cornerRadius;
    public final float[] borderRgba = new float[4];
    public float borderWidth;
    public float opacity;

    public GlassConfig() {
        float[] v = new float[17];
        nativeDefaults(v);
        iterations = (int) v[0];
        radius = v[1];
        downsampleScale = v[2];
        System.arraycopy(v, 3, tintRgba, 0, 4);
        saturation = v[7];
        brightness = v[8];
        noiseIntensity = v[9];
        cornerRadius = v[10];
        System.arraycopy(v, 11, borderRgba, 0, 4);
        borderWidth = v[15];
        opacity = v[16];
    }

    float[] values() {
        return new float[] {iterations, radius, downsampleScale, tintRgba[0], tintRgba[1], tintRgba[2], tintRgba[3],
                saturation, brightness, noiseIntensity, cornerRadius, borderRgba[0], borderRgba[1], borderRgba[2],
                borderRgba[3], borderWidth, opacity};
    }

    private static native void nativeDefaults(float[] out);
}
