package xime.media.music.lyrics;

/**
 * Converts parsed TTML node into LRC or ELRC format, mirroring Lyricify's LyricsConverter. The formatting is XIME's
 * shared C++ (native/media).
 */
public class TtmlLyricsConverter {

    static {
        System.loadLibrary("xime_media_jni");
    }

    private static final int PLAIN = 0, LRC = 1, ENHANCED_LRC = 2;

    public static String toPlain(TtmlLyricsParser.TtmlNode node) {
        return format(node, PLAIN);
    }

    public static String toLrc(TtmlLyricsParser.TtmlNode node) {
        return format(node, LRC);
    }

    public static String toElrc(TtmlLyricsParser.TtmlNode node) {
        return format(node, ENHANCED_LRC);
    }

    private static String format(TtmlLyricsParser.TtmlNode node, int format) {
        int units = 0;
        for (TtmlLyricsParser.LyricLine line : node.lines) units += line.units.size();
        long[] numbers = new long[1 + node.lines.size() * 2 + units * 3];
        String[] strings = new String[node.lines.size() + units];
        int n = 0, t = 0;
        numbers[n++] = node.lines.size();
        for (TtmlLyricsParser.LyricLine line : node.lines) {
            numbers[n++] = line.startTime;
            numbers[n++] = line.units.size();
            strings[t++] = line.sectionName;
            for (TtmlLyricsParser.LyricUnit unit : line.units) {
                numbers[n++] = unit.startTime;
                numbers[n++] = unit.endTime;
                numbers[n++] = unit.isBg ? 1 : 0;
                strings[t++] = String.valueOf(unit.text);
            }
        }
        return nativeFormat(numbers, strings, format);
    }

    private static native String nativeFormat(long[] numbers, String[] strings, int format);
}
