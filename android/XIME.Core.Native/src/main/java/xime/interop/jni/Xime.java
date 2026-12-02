package xime.interop.jni;

/** Java access to the XIME C ABI. See ABI.md. */
public final class Xime {
    /** ABI version these bindings were written against: (major &lt;&lt; 16) | minor. */
    public static final int ABI_VERSION = 2;

    static {
        System.loadLibrary("xime_jni");
    }

    private Xime() {}

    /** ABI version of the loaded native library. */
    public static int abiVersion() {
        return nativeAbiVersion();
    }

    public static String versionString() {
        return nativeVersionString();
    }

    public static String statusString(int status) {
        return nativeStatusString(status);
    }

    private static native int nativeAbiVersion();

    private static native String nativeVersionString();

    private static native String nativeStatusString(int status);
}
