package xime.studio;

/** The one rule for how big content is on the canvas, shared by previews and the exporter so they match. */
public final class Placement {
    /** Short side of the canvas that {@link Sizing#PIXELS} content is drawn for. */
    public static final int REFERENCE = 1080;

    public enum Sizing {
        /** At scale 1 the content fits inside the canvas (video, photos). */
        FIT,
        /** At scale 1 one content pixel is one pixel of a 1080 canvas (text). */
        PIXELS
    }

    private Placement() {
    }

    /** Returns {width, height} on a canvas of the given size. */
    public static float[] size(Sizing sizing, float contentWidth, float contentHeight,
                               float canvasWidth, float canvasHeight, float scale) {
        if (contentWidth <= 0 || contentHeight <= 0) return new float[]{0, 0};
        float unit = sizing == Sizing.FIT
                ? Math.min(canvasWidth / contentWidth, canvasHeight / contentHeight)
                : Math.min(canvasWidth, canvasHeight) / REFERENCE;
        return new float[]{contentWidth * unit * scale, contentHeight * unit * scale};
    }
}
