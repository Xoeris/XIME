import xime.interop.jni.Xime;
import xime.interop.jni.XimeContext;
import xime.interop.jni.XimeException;

public final class XimeJniTest {
    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }

    public static void main(String[] args) {
        check(Xime.abiVersion() == Xime.ABI_VERSION, "ABI version");
        check(Xime.versionString().equals("0.2.0"), "version string");
        check(Xime.statusString(3).equals("ABI version mismatch"), "status string");

        XimeContext context = XimeContext.create();
        check(!context.isClosed(), "open");
        context.close();
        context.close();
        check(context.isClosed(), "closed");

        try {
            XimeContext.create(1 << 16);
            check(false, "mismatch must throw");
        } catch (XimeException e) {
            check(e.status() == 3, "mismatch status");
        }
        System.out.println("JNI binding ok");
    }
}
