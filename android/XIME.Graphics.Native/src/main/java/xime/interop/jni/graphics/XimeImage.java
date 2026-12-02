package xime.interop.jni.graphics;

/** An RGBA8 image on the GPU. For OpenGL ES, {@code handle} is the texture name. */
public final class XimeImage {
    public static final XimeImage NONE = new XimeImage(0, 0, 0);

    public final long handle;
    public final int width;
    public final int height;

    private XimeImage(long handle, int width, int height) {
        this.handle = handle;
        this.width = width;
        this.height = height;
    }

    /** Wraps a host-owned RGBA8 GL_TEXTURE_2D; the host keeps ownership. The name is not checked. */
    public static XimeImage fromTexture(int texture, int width, int height) {
        return new XimeImage(Integer.toUnsignedLong(texture), width, height);
    }

    static XimeImage of(long[] values) {
        return new XimeImage(values[0], (int) values[1], (int) values[2]);
    }
}
