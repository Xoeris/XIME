package xime.media.music.lyrics;

import java.nio.charset.StandardCharsets;

/** Lyrics stored inside an audio file (the first ID3v2 USLT frame), read by XIME's shared C++ (native/media). */
final class EmbeddedLyrics {
    static {
        System.loadLibrary("xime_media_jni");
    }

    private EmbeddedLyrics() {}

    /** The lyrics, or null if the file cannot be read or holds none. */
    static String read(String path) {
        return path == null ? null : nativeRead(path.getBytes(StandardCharsets.UTF_8));
    }

    private static native String nativeRead(byte[] pathUtf8);
}
