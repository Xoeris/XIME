package xime.media.music.lyrics;

import java.util.ArrayList;
import java.util.List;

/**
 * High-precision Lyrics Engine.
 * Token-based word synchronization for absolute accuracy.
 */
public class Lyrics {

    static {
        System.loadLibrary("xime_media_jni");
    }

    public static class LyricLine {
        public long time;
        public String text = "";
        public final List<Word> words = new ArrayList<>();
        public long duration = -1;

        public LyricLine(long time) {
            this.time = time;
        }

        public static class Word {
            public final String text;
            public long startTime = -1;
            public long duration = -1;
            public int charStart = -1;
            public int charEnd = -1;

            public Word(String text, long startTime) {
                this.text = text;
                this.startTime = startTime;
            }
        }
    }

    private final List<LyricLine> lines = new ArrayList<>();
    private boolean isSynced = false;

    /** Plain, LRC or word-timed LRC, parsed by XIME's shared C++ parser (native/media). */
    public void parse(String rawLyrics) {
        lines.clear();
        isSynced = false;
        if (rawLyrics == null) return;

        Object[] parsed = nativeParse(rawLyrics);
        if (parsed == null) throw new OutOfMemoryError("lyrics");
        long[] numbers = (long[]) parsed[0];
        String[] strings = (String[]) parsed[1];
        isSynced = numbers[0] != 0;
        int n = 2, t = 0;
        for (int i = 0; i < numbers[1]; i++) {
            LyricLine line = new LyricLine(numbers[n++]);
            line.duration = numbers[n++];
            long words = numbers[n++];
            line.text = strings[t++];
            for (int j = 0; j < words; j++) {
                LyricLine.Word word = new LyricLine.Word(strings[t++], numbers[n++]);
                word.duration = numbers[n++];
                word.charStart = (int) numbers[n++];
                word.charEnd = (int) numbers[n++];
                line.words.add(word);
            }
            lines.add(line);
        }
    }

    private static native Object[] nativeParse(String text);

    public List<LyricLine> getLines() { return lines; }

    public boolean isSynced() { 
        if (isSynced) return true;
        // Even if not originally synced, if we have line timings (from ASR), it counts
        return !lines.isEmpty() && lines.get(0).time != -1;
    }

    public int getLineIndexForTime(long timeMs) {
        if (!isSynced() || lines.isEmpty()) return -1;
        int low = 0, high = lines.size() - 1;
        while (low <= high) {
            int mid = (low + high) >>> 1;
            if (lines.get(mid).time < timeMs) low = mid + 1;
            else if (lines.get(mid).time > timeMs) high = mid - 1;
            else return mid;
        }
        return low - 1;
    }
}

