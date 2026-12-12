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

    public Transform(float x, float y, float scale, float rotation, float opacity) {
        this(x, y, scale, rotation, opacity, null);
    }

    public Transform(float x, float y, float scale, float rotation, float opacity, float[] grade) {
        this.grade = grade;
        this.x = x;
        this.y = y;
        this.scale = scale;
        this.rotation = rotation;
        this.opacity = opacity;
    }
}
