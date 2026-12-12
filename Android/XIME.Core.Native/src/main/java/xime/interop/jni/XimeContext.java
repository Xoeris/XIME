package xime.interop.jni;

/** Owns one native xime_context. Close it when done; there is no finalizer. */
public final class XimeContext implements AutoCloseable {
    private long handle;

    private XimeContext(long handle) {
        this.handle = handle;
    }

    public static XimeContext create() {
        return create(Xime.ABI_VERSION);
    }

    /** @throws XimeException if the native library rejects the ABI version or cannot allocate. */
    public static XimeContext create(int abiVersion) {
        Xime.abiVersion(); // loads the native library
        long[] out = new long[1];
        int status = nativeCreate(abiVersion, out);
        if (status != 0) throw new XimeException(status);
        return new XimeContext(out[0]);
    }

    public synchronized boolean isClosed() {
        return handle == 0;
    }

    /** Safe to call more than once. */
    @Override
    public synchronized void close() {
        if (handle != 0) {
            nativeDestroy(handle);
            handle = 0;
        }
    }

    private static native int nativeCreate(int abiVersion, long[] outHandle);

    private static native void nativeDestroy(long handle);
}
