package android.util;

/** Compile-time stand-in so the reference parser builds on a desktop JVM; it is never called there. */
public final class Xml {
    public static org.xmlpull.v1.XmlPullParser newPullParser() {
        throw new UnsupportedOperationException("Android only");
    }
}
