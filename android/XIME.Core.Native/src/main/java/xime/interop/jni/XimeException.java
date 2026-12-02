package xime.interop.jni;

/** A XIME call returned a status other than XIME_OK. */
public final class XimeException extends RuntimeException {
    private final int status;

    public XimeException(int status) {
        super(Xime.statusString(status) + " (status " + status + ")");
        this.status = status;
    }

    public int status() {
        return status;
    }
}
