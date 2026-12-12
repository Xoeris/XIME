package xime.studio;

/** Where a visual item sits on the canvas, relative to its natural size and the centre. Immutable. */
public final class Transform {
    public static final Transform IDENTITY = new Transform(0f, 0f, 1f, 0f, 1f);

    /** Offset of the centre from the canvas centre, as a fraction of the canvas width and height. */
    public final float x;
    public final float y;
    public final float scale;
    /** Clockwise degrees. */
    public final float rotation;
    /** 0..1 */
    public final float opacity;

    /** A 4x5 colour matrix from HLIB.Imaging.Editing (rows red, green, blue, alpha; offset last), or null for none. */
    public final float[] grade;

    /** Share of the picture cut from the left, top, right and bottom (0..1 each), or null for none. */
    public final float[] crop;

    public Transform(float x, float y, float scale, float rotation, float opacity) {
        this(x, y, scale, rotation, opacity, null, null);
    }

    public Transform(float x, float y, float scale, float rotation, float opacity, float[] grade) {
        this(x, y, scale, rotation, opacity, grade, null);
    }

    public Transform(float x, float y, float scale, float rotation, float opacity, float[] grade, float[] crop) {
        this.grade = grade;
        this.crop = crop;
        this.x = x;
        this.y = y;
        this.scale = scale;
        this.rotation = rotation;
        this.opacity = opacity;
    }
}
