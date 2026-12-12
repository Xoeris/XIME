package xime.studio;

import java.nio.ByteBuffer;

/**
 * Frame interpolation's motion search (XIME.Core's lucine-interpolator): find how blocks moved between two frames,
 * then get meshes that warp each frame part of the way towards the other. One motion field is held at a time.
 */
public final class MotionField {
    /** Cells across and down the warp mesh. */
    public static final int MESH = 24;
    /** Longer side of the frames that are compared. */
    public static final int MAX_SIDE = 960;

    static {
        System.loadLibrary("lucine-interpolator");
    }

    private MotionField() {
    }

    /** Both buffers are direct and hold RGB_565 pixels, top row first. */
    public static native void compute(ByteBuffer earlier, ByteBuffer later, int width, int height);

    /**
     * Fills {@code out} with (meshWidth + 1) * (meshHeight + 1) points of a {@code width} by {@code height} frame,
     * moved {@code alpha} of the way along the motion; {@code direction} is 1 for the earlier frame, -1 for the later.
     */
    public static native void mesh(int meshWidth, int meshHeight, float width, float height, float alpha,
                                   float direction, float[] out);
}
