package xime.media.music.lyrics;

import java.util.ArrayList;
import java.util.List;

/**
 * TTML XML Parser adapted from Lyricify.
 * Extracts lines, word tokens, timestamps, and background vocal flags.
 */
public class TtmlLyricsParser {

    public static class LyricUnit {
        public String text;
        public long startTime; // -1 if untimed
        public long endTime;   // -1 if untimed
        public boolean isBg;   // Background Vocal Flag

        public LyricUnit(String text, long startTime, long endTime, boolean isBg) {
            this.text = text;
            this.startTime = startTime;
            this.endTime = endTime;
            this.isBg = isBg;
        }

        public boolean isTimed() {
            return startTime != -1;
        }
    }

    public static class LyricLine {
        public long startTime;
        public long endTime;
        public String singerId;
        public String sectionName;
        public List<LyricUnit> units = new ArrayList<>();
        public String fullText;
    }

    public static class TtmlNode {
        public List<LyricLine> lines = new ArrayList<>();
    }

    static {
        System.loadLibrary("xime_media_jni");
    }

    /** Parsed by XIME's shared C++ parser. Keeps the lines completed before any XML error. */
    public static TtmlNode parse(String ttmlContent) {
        TtmlNode node = new TtmlNode();
        if (ttmlContent == null || ttmlContent.isEmpty()) return node;

        Object[] parsed = nativeParse(ttmlContent);
        if (parsed == null) throw new OutOfMemoryError("lyrics");
        long[] numbers = (long[]) parsed[0];
        String[] strings = (String[]) parsed[1];
        int n = 1, t = 0;
        for (int i = 0; i < numbers[0]; i++) {
            LyricLine line = new LyricLine();
            line.startTime = numbers[n++];
            line.endTime = numbers[n++];
            long units = numbers[n++];
            line.singerId = strings[t++];
            line.sectionName = strings[t++];
            line.fullText = strings[t++];
            for (int j = 0; j < units; j++) {
                long start = numbers[n++], end = numbers[n++];
                boolean background = numbers[n++] != 0;
                line.units.add(new LyricUnit(strings[t++], start, end, background));
            }
            node.lines.add(line);
        }
        return node;
    }

    private static native Object[] nativeParse(String xml);
}
