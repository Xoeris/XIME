package xime.media.music.lyrics;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.util.Objects;
import java.util.Random;

/** Reads random, often damaged, ID3 files with the C++ backed reader and a copy of the original Java, and compares. */
public final class Id3DifferentialRun {
    // Desktop Java replaces broken surrogates differently from Android, so those bytes are only generated on Android.
    private static final boolean ANDROID = "Dalvik".equals(System.getProperty("java.vm.name"));
    private static Random random;

    private static void bytes(ByteArrayOutputStream out, int... values) {
        for (int v : values) out.write(v);
    }

    private static void size(ByteArrayOutputStream out, int size, boolean syncSafe) {
        if (syncSafe) bytes(out, size >> 21 & 127, size >> 14 & 127, size >> 7 & 127, size & 127);
        else bytes(out, size >>> 24, size >> 16, size >> 8, size);
    }

    /** Bytes that matter to the decoders: ASCII, spaces, zeros, byte order marks, UTF-8 and surrogate pieces. */
    private static void text(ByteArrayOutputStream out, int length) {
        int[] pieces = {0, 0, 9, 10, 32, 'a', 'z', '[', 0x7F, 0x80, 0x8F, 0x90, 0x9F, 0xA0, 0xBF, 0xC0, 0xC2, 0xDF, 0xE0,
            0xE4, 0xED, 0xEF, 0xF0, 0xF4, 0xF5, 0xD8, 0xDB, 0xDC, 0xDF, 0xFE, 0xFF};
        for (int i = 0; i < length; i++) {
            int b = random.nextInt(5) == 0 ? random.nextInt(256) : pieces[random.nextInt(pieces.length)];
            if (!ANDROID && ((b >= 0xD8 && b <= 0xDF) || b == 0xED)) b = 0xE4;
            out.write(b);
        }
    }

    private static byte[] file() {
        ByteArrayOutputStream frames = new ByteArrayOutputStream();
        int version = random.nextInt(8) == 0 ? random.nextInt(256) : random.nextBoolean() ? 3 : 4;
        for (int n = random.nextInt(4); n >= 0; n--) {
            ByteArrayOutputStream body = new ByteArrayOutputStream();
            boolean uslt = random.nextInt(3) != 0;
            if (uslt) {
                int encoding = random.nextInt(8) == 0 ? random.nextInt(256) : random.nextInt(4);
                bytes(body, encoding, 'e', 'n', 'g');
                if ((encoding == 1 || encoding == 2) && random.nextBoolean()) { // a well formed UTF-16 description
                    if (encoding == 1) bytes(body, 0xFF, 0xFE);
                    for (int i = random.nextInt(5); i > 0; i--) {
                        int c = 'a' + random.nextInt(26);
                        if (encoding == 1) bytes(body, c, 0);
                        else bytes(body, 0, c);
                    }
                    bytes(body, 0);
                } else {
                    text(body, random.nextInt(3) == 0 ? random.nextInt(6) : 0);
                }
                if (random.nextInt(8) != 0) bytes(body, 0);
                if (random.nextBoolean()) bytes(body, 0);
                if (random.nextInt(3) == 0) bytes(body, 0xFF, 0xFE);
                else if (random.nextInt(3) == 0) bytes(body, 0xFE, 0xFF);
                text(body, random.nextInt(12) == 0 ? 120 + random.nextInt(400) : random.nextInt(40)); // sizes above 127
            } else {
                text(body, random.nextInt(20));
            }
            String id = random.nextInt(20) == 0 ? "\0\0\0\0" : uslt ? "USLT" : random.nextBoolean() ? "TIT2" : "APIC";
            for (char c : id.toCharArray()) frames.write(c);
            int declared = body.size();
            if (random.nextInt(10) == 0)
                declared = random.nextBoolean() ? random.nextInt() : declared + random.nextInt(9) - 4;
            size(frames, declared, version == 4);
            bytes(frames, 0, 0);
            frames.write(body.toByteArray(), 0, body.size());
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        bytes(out, 'I', 'D', random.nextInt(30) == 0 ? '4' : '3', version, 0, 0);
        int tag = frames.size();
        if (random.nextInt(8) == 0) tag = random.nextBoolean() ? random.nextInt(1 << 20) : Math.max(0, tag - random.nextInt(30));
        size(out, tag, true);
        out.write(frames.toByteArray(), 0, frames.size());
        byte[] all = out.toByteArray();
        return random.nextInt(8) == 0 ? java.util.Arrays.copyOf(all, random.nextInt(all.length + 1)) : all;
    }

    private static String escape(String s) {
        if (s == null) return "null";
        StringBuilder out = new StringBuilder("\"");
        for (char c : s.toCharArray())
            if (c >= 32 && c < 127) out.append(c);
            else out.append(String.format("<%04X>", (int) c));
        return out.append('"').toString();
    }

    private static String hex(byte[] data) {
        StringBuilder out = new StringBuilder();
        for (byte b : data) out.append(String.format("%02X ", b & 255));
        return out.toString();
    }

    public static void main(String[] args) {
        try {
            run(new File(args[0]), args.length > 1 ? Integer.parseInt(args[1]) : 0, 100000);
        } catch (Throwable failure) {
            System.out.println("FAILED: " + failure);
            System.exit(1);
        }
    }

    private static void run(File directory, int from, int count) throws Exception {
        // A name outside ASCII and outside the basic plane, as music files have.
        File file = new File(directory, "id3 \u00e9 \u97f3 \ud83c\udfb5.mp3");
        int found = 0;
        for (int seed = from; seed < from + count; seed++) {
            random = new Random(seed);
            byte[] data = file();
            try (FileOutputStream out = new FileOutputStream(file)) {
                out.write(data);
            }
            String expected = OriginalEmbeddedLyrics.extractLyricsBinary(file.getPath());
            String actual = EmbeddedLyrics.read(file.getPath());
            // A lone byte of UTF-16 text is nothing on Android and U+FFFD on desktop Java.
            boolean loneByte = !ANDROID && "\uFFFD".equals(expected) && "".equals(actual);
            if (!loneByte && !Objects.equals(expected, actual))
                throw new AssertionError("seed " + seed + " file " + hex(data) + ": expected " + escape(expected)
                        + " got " + escape(actual));
            if (actual != null) found++;
        }
        file.delete();
        for (String path : new String[] {file.getPath(), directory.getPath(), "", null})
            if (!Objects.equals(OriginalEmbeddedLyrics.extractLyricsBinary(path), EmbeddedLyrics.read(path)))
                throw new AssertionError("path " + path);
        System.out.println("Embedded lyrics match the original: " + count + " files, " + found + " with lyrics, android=" + ANDROID);
    }
}
