package xime.media.music.lyrics;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Random;

/**
 * Compares the C++ backed lyrics classes with copies of the Java originals on random input.
 *
 * <p>On Android (argument "android") everything is compared. On a desktop JVM, TTML parsing is skipped (the original
 * needs Android's XML parser) and LRC input avoids the spaces and digits where Android's regular expressions differ.
 */
public final class LyricsDifferentialRun {
    private static boolean android;
    private static Random random;

    public static void main(String[] args) {
        try {
            run(args);
        } catch (Throwable failure) {
            // stderr is silenced below, and Android's default handler would only kill the process.
            System.out.println("FAILED: " + failure);
            for (StackTraceElement frame : failure.getStackTrace()) System.out.println("  at " + frame);
            System.exit(1);
        }
    }

    // Arguments: "android" or "desktop", then optionally the first seed.
    private static void run(String[] args) {
        android = args.length > 0 && args[0].equals("android");
        int count = android ? 60000 : 150000;
        // The reference parser prints a stack trace for every malformed document.
        System.setErr(new java.io.PrintStream(new java.io.OutputStream() {
            @Override
            public void write(int b) {}
        }));
        long lrcLines = 0, ttmlLines = 0, errors = 0;
        int first = args.length > 1 ? Integer.parseInt(args[1]) : 0;
        for (int seed = first; seed < first + count; seed++) {
            random = new Random(seed);
            lrcLines += compareLrc(randomLrc(), seed);
            compareConverters(randomNode(), seed);
            if (android) ttmlLines += compareTtml(randomTtml(), seed);
        }
        compareLrc(null, -1);
        compareLrc("", -1);
        System.out.println("Lyrics match the originals: " + count + " LRC texts (" + lrcLines + " lines), " + count
                + " converter inputs" + (android ? ", " + count + " TTML documents (" + ttmlLines + " lines)" : ""));
    }

    private static <T> T pick(T[] options) {
        return options[random.nextInt(options.length)];
    }

    private static final String[] ASCII = {"a", "love", "B", "v", "bg", " ", " ", "  ", "\t", "\n", "\n", "\r\n", "\r",
        "[", "]", "<", ">", ":", ".", "-", "0", "1", "5", "9", "12", "123", "v1:", "V22 : ", "BG:", "bg :", "[ar:", "[ti:x]",
        "[offset:5]", "[by:", "[al:", "\u0001", "\u001f", "\f", "é", "語", "🎵", "\ud800", "\udc00", "&", "x"};
    private static final String[] UNICODE = {"\u000b", "\u0085", " ", " ", " ", " ", " ", "　",
        "​", "\u001c", "﻿", "١", "۲", "３", "१", "𝟏", "𐒡", "²", "Ⅰ"};

    private static String digits(int min, int max) {
        StringBuilder b = new StringBuilder();
        int n = min + random.nextInt(max - min + 1);
        for (int i = 0; i < n; i++)
            b.append(android && random.nextInt(25) == 0 ? pick(new String[] {"١", "３", "१", "𝟏"})
                    : String.valueOf(random.nextInt(10)));
        return b.toString();
    }

    private static String stamp(char open, char close) {
        String s = open + digits(random.nextInt(15) == 0 ? 0 : 1, random.nextInt(15) == 0 ? 3 : 2) + ":" + digits(1, 2);
        if (random.nextInt(4) != 0) s += pick(new String[] {".", ".", ":"}) + digits(random.nextInt(15) == 0 ? 0 : 1, 3);
        return s + close;
    }

    private static String randomLrc() {
        StringBuilder b = new StringBuilder();
        int pieces = random.nextInt(60);
        boolean synced = random.nextBoolean();
        for (int i = 0; i < pieces; i++) {
            int kind = random.nextInt(20);
            if (kind < 3 && synced) b.append('\n').append(stamp('[', ']'));
            else if (kind < 4 && synced) b.append(stamp('[', ']'));
            else if (kind < 7) b.append(stamp('<', '>'));
            else if (kind < 9 && android) b.append(pick(UNICODE));
            else b.append(pick(ASCII));
        }
        return b.toString();
    }

    private static int compareLrc(String text, int seed) {
        OriginalLyrics before = new OriginalLyrics();
        Lyrics after = new Lyrics();
        before.parse(text);
        after.parse(text);
        String where = "seed " + seed + " lrc " + escape(text);
        same(before.isSynced(), after.isSynced(), where + " synced");
        same(before.getLines().size(), after.getLines().size(), where + " lines");
        for (int i = 0; i < before.getLines().size(); i++) {
            OriginalLyrics.LyricLine a = before.getLines().get(i);
            Lyrics.LyricLine b = after.getLines().get(i);
            same(a.time, b.time, where + " time " + i);
            same(a.duration, b.duration, where + " duration " + i);
            same(a.text, b.text, where + " text " + i);
            same(a.words.size(), b.words.size(), where + " words " + i);
            for (int j = 0; j < a.words.size(); j++) {
                OriginalLyrics.LyricLine.Word v = a.words.get(j);
                Lyrics.LyricLine.Word w = b.words.get(j);
                same(v.text, w.text, where + " word text");
                same(v.startTime, w.startTime, where + " word start");
                same(v.duration, w.duration, where + " word duration");
                same(v.charStart, w.charStart, where + " charStart");
                same(v.charEnd, w.charEnd, where + " charEnd");
            }
        }
        long probe = random == null ? 0 : random.nextInt(200000) - 1000;
        same(before.getLineIndexForTime(probe), after.getLineIndexForTime(probe), where + " index");
        return before.getLines().size();
    }

    private static long randomTime() {
        switch (random.nextInt(6)) {
            case 0: return -1;
            case 1: return -random.nextInt(100000);
            case 2: return random.nextLong() >> random.nextInt(40);
            default: return random.nextInt(4000000);
        }
    }

    // The same random lines, built once for each set of classes.
    private static void compareConverters(Object[][] lines, int seed) {
        OriginalTtmlLyricsParser.TtmlNode before = new OriginalTtmlLyricsParser.TtmlNode();
        TtmlLyricsParser.TtmlNode after = new TtmlLyricsParser.TtmlNode();
        for (Object[] source : lines) {
            OriginalTtmlLyricsParser.LyricLine a = new OriginalTtmlLyricsParser.LyricLine();
            TtmlLyricsParser.LyricLine b = new TtmlLyricsParser.LyricLine();
            a.startTime = b.startTime = (Long) source[0];
            a.sectionName = b.sectionName = (String) source[1];
            for (int i = 2; i < source.length; i += 4) {
                String text = (String) source[i];
                long start = (Long) source[i + 1], end = (Long) source[i + 2];
                boolean background = (Boolean) source[i + 3];
                a.units.add(new OriginalTtmlLyricsParser.LyricUnit(text, start, end, background));
                b.units.add(new TtmlLyricsParser.LyricUnit(text, start, end, background));
            }
            before.lines.add(a);
            after.lines.add(b);
        }
        convertersAgree(before, after, "seed " + seed + " converter");
    }

    private static Object[][] randomNode() {
        Object[][] lines = new Object[random.nextInt(5)][];
        for (int i = 0; i < lines.length; i++) {
            List<Object> line = new ArrayList<>();
            line.add(randomTime());
            line.add(pick(new String[] {null, null, "Verse", "Chorus", "", "é🎵"}));
            int units = random.nextInt(6);
            for (int j = 0; j < units; j++) {
                line.add(pick(new String[] {"a", "b ", " ", "\n", "", "word-", "語", "\ud800", null, " ", "x]"}));
                line.add(random.nextInt(3) == 0 ? -1L : randomTime());
                line.add(randomTime());
                line.add(random.nextInt(3) == 0);
            }
            lines[i] = line.toArray();
        }
        return lines;
    }

    private static void convertersAgree(OriginalTtmlLyricsParser.TtmlNode before, TtmlLyricsParser.TtmlNode after,
            String where) {
        same(OriginalTtmlLyricsConverter.toPlain(before), TtmlLyricsConverter.toPlain(after), where + " plain");
        same(OriginalTtmlLyricsConverter.toLrc(before), TtmlLyricsConverter.toLrc(after), where + " lrc");
        same(OriginalTtmlLyricsConverter.toElrc(before), TtmlLyricsConverter.toElrc(after), where + " elrc");
    }

    private static final String[] TIMES = {"1.5s", "00:01.200", "1:02:03.5", "12", "", "s", ":", "::", "1:", ":5", "1::2",
        "1:2:3:4", "abc", " 3 ", "1e3", "-5", "+7", "5d", "6F", "NaN", "Infinity", "-Infinity", "0x1p3", "0x10", "1.", ".5",
        ".", "1e", "1_000", "99999999999999999999", "1e400", "ss1ss", "4,5", "١", "2.5 s", "\t8\n"};
    private static final String[] WORDS = {"la", " ", " ", "love-", "\n  ", " ", "　", "&amp;", "&lt;", "&#65;",
        "&#x1F600;", "é", "語", "🎵", "<!-- c -->", "<![CDATA[x<y]]>", "<?pi q?>", "\r\n", "\r", "]]>", ">", "'", "\""};

    private static String attribute(String name, String value) {
        String quote = random.nextBoolean() ? "\"" : "'";
        return " " + name + (random.nextInt(30) == 0 ? " = " : "=") + quote + value + quote;
    }

    private static String time(String name) {
        if (random.nextInt(8) == 0) return "";
        return attribute(name, random.nextInt(3) == 0 ? pick(TIMES) : random.nextInt(300) + "." + random.nextInt(1000) + "s");
    }

    private static void content(StringBuilder b, int depth) {
        int n = random.nextInt(5);
        for (int i = 0; i < n; i++) {
            if (depth < 3 && random.nextInt(3) == 0) {
                String tag = pick(new String[] {"span", "span", "span", "tt:span", "br", "i"});
                b.append('<').append(tag);
                if (random.nextBoolean()) b.append(time("begin")).append(time("end"));
                if (random.nextInt(3) == 0)
                    b.append(attribute(pick(new String[] {"ttm:role", "role"}), pick(new String[] {"x-bg", "x-bg", "x-translation"})));
                if (random.nextInt(8) == 0) {
                    b.append("/>");
                    continue;
                }
                b.append('>');
                content(b, depth + 1);
                b.append("</").append(tag).append('>');
            } else {
                b.append(pick(WORDS));
            }
        }
    }

    private static String randomTtml() {
        StringBuilder b = new StringBuilder();
        if (random.nextBoolean()) b.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        if (random.nextInt(20) == 0) b.append("<!DOCTYPE tt>");
        b.append("<tt xmlns=\"http://www.w3.org/ns/ttml\" xmlns:ttm=\"m\" xmlns:itunes=\"i\" xmlns:tt=\"t\"><body>");
        int divisions = 1 + random.nextInt(2);
        for (int d = 0; d < divisions; d++) {
            b.append("<div");
            if (random.nextBoolean()) b.append(attribute(pick(new String[] {"itunes:songPart", "songPart"}), "Verse"));
            b.append('>');
            int paragraphs = random.nextInt(4);
            for (int p = 0; p < paragraphs; p++) {
                b.append("<p").append(time("begin")).append(time("end"));
                if (random.nextBoolean()) b.append(attribute(pick(new String[] {"ttm:agent", "agent"}), "v1"));
                b.append('>');
                content(b, 0);
                b.append("</p>").append(random.nextBoolean() ? "\n  " : "");
            }
            b.append("</div>");
        }
        b.append("</body></tt>");
        // Damage about half of the documents.
        if (random.nextBoolean()) {
            int edits = 1 + random.nextInt(4);
            for (int i = 0; i < edits && b.length() > 0; i++) {
                int at = random.nextInt(b.length());
                switch (random.nextInt(4)) {
                    case 0: b.deleteCharAt(at); break;
                    case 1: b.insert(at, pick(new String[] {"<", ">", "/", "\"", "'", "&", ";", "=", " ", ":", "-", "!", "?",
                        "[", "]", "x", "<!--", "-->", "--", "</p>", "<p>", "xmlns:q='u' ", "q:", "&#", "</", "/>", "<!",
                        "﻿", "1", "<a b='1'c='2'>", " k", "<x:y/>", "<![CDATA[", "]]>", "<?xml?>", "&nbsp;"})); break;
                    case 2: b.setLength(at); break;
                    default: b.setCharAt(at, pick(new String[] {"<", ">", "/", "\"", "&", " ", "a", "?"}).charAt(0));
                }
            }
        }
        if (random.nextInt(40) == 0) b.insert(0, pick(new String[] {" ", "\n", "junk", "﻿"}));
        if (random.nextInt(40) == 0) b.append(pick(new String[] {" ", "tail", "<p begin='1'>late</p>", "<!--"}));
        return b.toString();
    }

    private static int compareTtml(String xml, int seed) {
        OriginalTtmlLyricsParser.TtmlNode before = OriginalTtmlLyricsParser.parse(xml);
        TtmlLyricsParser.TtmlNode after = TtmlLyricsParser.parse(xml);
        String where = "seed " + seed + " ttml " + escape(xml);
        same(before.lines.size(), after.lines.size(), where + " lines");
        for (int i = 0; i < before.lines.size(); i++) {
            OriginalTtmlLyricsParser.LyricLine a = before.lines.get(i);
            TtmlLyricsParser.LyricLine b = after.lines.get(i);
            same(a.startTime, b.startTime, where + " start");
            same(a.endTime, b.endTime, where + " end");
            same(a.singerId, b.singerId, where + " singer");
            same(a.sectionName, b.sectionName, where + " section");
            same(a.fullText, b.fullText, where + " full");
            same(a.units.size(), b.units.size(), where + " units");
            for (int j = 0; j < a.units.size(); j++) {
                OriginalTtmlLyricsParser.LyricUnit u = a.units.get(j);
                TtmlLyricsParser.LyricUnit v = b.units.get(j);
                same(u.text, v.text, where + " unit text");
                same(u.startTime, v.startTime, where + " unit start");
                same(u.endTime, v.endTime, where + " unit end");
                same(u.isBg, v.isBg, where + " unit bg");
            }
        }
        convertersAgree(before, after, where);
        return before.lines.size();
    }

    private static String escape(String s) {
        if (s == null) return "null";
        StringBuilder b = new StringBuilder("\"");
        for (char c : s.toCharArray()) b.append(c >= 32 && c < 127 ? String.valueOf(c) : String.format("\\u%04x", (int) c));
        return b.append('"').toString();
    }

    private static void same(Object expected, Object actual, String where) {
        if (!Objects.equals(expected, actual))
            throw new AssertionError(where + ": expected " + escape(String.valueOf(expected)) + " got "
                    + escape(String.valueOf(actual)));
    }
}
