package xime.interop.jni.graphics;

import xime.interop.jni.XimeException;

/** A native handle that is destroyed once and never used afterwards. No finalizer: GL work needs its thread. */
abstract class NativeObject implements AutoCloseable {
    static {
        System.loadLibrary("xime_graphics_jni");
    }

    private long handle;

    NativeObject(long handle) {
        this.handle = handle;
    }

    final long handle() {
        if (handle == 0) throw new IllegalStateException(getClass().getSimpleName() + " is closed");
        return handle;
    }

    public final boolean isClosed() {
        return handle == 0;
    }

    abstract void destroy(long handle);

    @Override
    public void close() {
        if (handle != 0) {
            destroy(handle);
            handle = 0;
        }
    }

    static void check(int status) {
        if (status != 0) throw new XimeException(status);
    }
}
