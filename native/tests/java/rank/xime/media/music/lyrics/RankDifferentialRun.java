package xime.media.music.lyrics;

import java.util.Random;
import java.util.function.Supplier;

/**
 * Runs random text through the C++ backed lyrics matching and a copy of the original Java, and compares them. Desktop
 * Java's regular expressions treat non-ASCII spaces, digits and case differently from Android's, so those characters
 * are only generated on Android.
 */
public final class RankDifferentialRun {
    private static final boolean ANDROID = "Dalvik".equals(System.getProperty("java.vm.name"));
    private static Random random;
    private static int seed, crashes;

    private static final String[] TOKENS = {
        "a", "b", "Song", "song", "x", "1", "2", "07", "123", "1234", " ", " ", " ", "  ", "\t", "\n", "\r\n", "(", ")",
        "[", "]", "<", ">", ":", ".", ",", "&", "/", "-", " - single", "(Single)", "[single]", "single version",
        "official", "Official", " video", "video", "audio", "music", "lyric", "lyrics", "s", "d", "hd", "4K", "mv",
        "remaster", "remastered", "visualizer", "feat", "ft", "featuring", "vs", "with", " feat. ", " FT ", " Featuring ",
        " vs. ", " with ", "unknown", "中文", "かな", "한", "：", "é", "É", "Σ", "!", "'"
    };
    private static final String[] ANDROID_TOKENS = {
        " ", " ", "　", "\u0085", " ", "\u000B", "\f", "\u001C", "​", "᠎",
        "١", "２", "𝟏", "ﬀ", "ﬁ", "ﬂ", "ﬃ", "ﬄ", "ﬅ", "ﬆ",
        "ſ", "K", "İ", "ı", "́", "‍", "🎵", "\uD800", "\uDC00", "oﬃcial",
        "ofﬁcial", "oﬀicial", "remasteﬅ", "ß", "ＨＤ"
    };

    private static String pick(String[] from) { return from[random.nextInt(from.length)]; }

    private static String text() {
        if (random.nextInt(25) == 0) return random.nextBoolean() ? null : "";
        StringBuilder s = new StringBuilder();
        for (int i = random.nextInt(random.nextBoolean() ? 5 : 14); i >= 0; i--) {
            if (ANDROID && random.nextInt(6) == 0) s.append(pick(ANDROID_TOKENS));
            else if (random.nextInt(8) == 0) s.append(tag());
            else s.append(pick(TOKENS));
        }
        return s.toString();
    }

    private static String tag() {
        String[] words = {"official", "video", "audio", "music", "lyric", "lyrics", "hd", "4k", "mv", "remaster", "ed",
            "remastered", "visualizer", "s", " ", ""};
        StringBuilder s = new StringBuilder(random.nextBoolean() ? "(" : "[");
        for (int i = random.nextInt(4); i >= 0; i--) {
            String w = pick(words);
            w = random.nextBoolean() ? w : w.toUpperCase(java.util.Locale.ROOT);
            s.append(ANDROID && random.nextInt(3) == 0 ? lookalike(w) : w);
        }
        return s.append(random.nextInt(8) == 0 ? "" : random.nextBoolean() ? ")" : "]").toString();
    }

    /** One letter, or pair, swapped for a character that may or may not match it ignoring case. */
    private static String lookalike(String word) {
        String[][] swaps = {{"ffi", "ﬃ"}, {"ff", "ﬀ"}, {"fi", "ﬁ"}, {"fl", "ﬂ"}, {"st", "ﬅ"},
            {"st", "ﬆ"}, {"s", "ſ"}, {"k", "K"}, {"K", "K"}, {"i", "İ"}, {"i", "ı"},
            {"I", "İ"}, {"I", "ı"}, {"a", "ａ"}};
        for (int tries = 0; tries < 12; tries++) {
            String[] swap = swaps[random.nextInt(swaps.length)];
            if (word.contains(swap[0])) return word.replaceFirst(swap[0], swap[1]);
        }
        return word;
    }

    private static String digits() {
        switch (random.nextInt(14)) {
            case 0: return "";
            case 1: return "9223372036854775807";
            case 2: return "99999999999999999999";
            case 3: return ANDROID ? "١２" : "0009";
            case 4: return ANDROID ? "𝟏" : "00";
            case 5: return random.nextBoolean() ? "-5" : "+7";
            case 6: case 7: return String.valueOf(random.nextInt(100));
            case 8: return String.format(java.util.Locale.ROOT, "%02d", random.nextInt(100));
            default: return String.valueOf(random.nextInt(400000));
        }
    }

    private static String small(int width) {
        if (random.nextInt(10) == 0) return digits();
        StringBuilder s = new StringBuilder(String.valueOf(random.nextInt(random.nextInt(5) == 0 ? 1000 : 60)));
        while (s.length() < width && random.nextInt(4) != 0) s.insert(0, '0');
        return s.toString();
    }

    private static String lyrics() {
        if (random.nextInt(25) == 0) return random.nextBoolean() ? null : " \n ";
        StringBuilder s = new StringBuilder();
        for (int i = random.nextInt(6); i >= 0; i--) {
            switch (random.nextInt(6)) {
                case 0: s.append('[').append(small(2)).append(':').append(small(2))
                        .append(random.nextBoolean() ? "." : ":").append(small(2)).append(']'); break;
                case 1: s.append('<').append(small(1)).append(':').append(small(1))
                        .append(random.nextBoolean() ? "." : ":").append(small(1)).append('>'); break;
                case 2: case 3: {
                    s.append(random.nextInt(6) == 0 ? " " : "").append('[').append(digits());
                    if (random.nextInt(6) != 0) s.append(',').append(digits());
                    if (random.nextInt(10) != 0) s.append(']');
                    for (int w = random.nextInt(5); w > 0; w--) {
                        if (random.nextBoolean()) s.append(pick(TOKENS));
                        boolean round = random.nextBoolean();
                        s.append(round ? '(' : '<').append(digits()).append(',').append(digits());
                        if (random.nextInt(12) != 0) s.append(",0");
                        s.append(round ? ')' : '>');
                        if (random.nextBoolean()) s.append(pick(TOKENS));
                    }
                    break;
                }
                default: s.append(text());
            }
            if (random.nextInt(3) == 0) s.append(random.nextBoolean() ? "\n" : "\r\n");
        }
        return s.toString();
    }

    private static int duration() {
        switch (random.nextInt(10)) {
            case 0: return 0;
            case 1: return -random.nextInt(5);
            case 2: return Integer.MAX_VALUE - random.nextInt(20);
            case 3: case 4: case 5: return 200 + random.nextInt(14);
            default: return random.nextInt(4000);
        }
    }

    private static String outcome(Supplier<Object> call) {
        try {
            return "=" + call.get();
        } catch (RuntimeException e) {
            return "!" + e.getClass().getSimpleName();
        }
    }

    private static void same(String what, Supplier<Object> original, Supplier<Object> shared, String input) {
        String expected = outcome(original), actual = outcome(shared);
        // The original threw for an artist made only of separators; the port returns an empty name.
        if (expected.equals("!ArrayIndexOutOfBoundsException") && (what.equals("artist") || what.equals("score"))) {
            crashes++;
            return;
        }
        if (!expected.equals(actual))
            throw new AssertionError("seed " + seed + " " + what + " input " + escape(input) + ": expected "
                    + escape(expected) + " got " + escape(actual));
    }

    private static String escape(String s) {
        StringBuilder out = new StringBuilder();
        for (char c : String.valueOf(s).toCharArray())
            if (c >= 32 && c < 127) out.append(c);
            else out.append(String.format("\\u%04X", (int) c));
        return out.toString();
    }

    public static void main(String[] args) {
        try {
            run(args.length > 0 ? Integer.parseInt(args[0]) : 0, 150000);
        } catch (Throwable failure) {
            System.out.println("FAILED: " + failure);
            System.exit(1);
        }
    }

    private static void expect(String lyrics, String lrc) {
        String actual = LyricsMatching.convertNeteaseKlyricToEnhancedLrc(lyrics);
        if (!java.util.Objects.equals(lrc, actual))
            throw new AssertionError("netease " + escape(lyrics) + ": expected " + escape(lrc) + " got " + escape(actual));
    }

    private static void netease() {
        // "yrc" as served: absolute times, metadata lines in JSON, every word keeps its own time, the last one too.
        expect("{\"t\":0,\"c\":[]}\n[33530,2160](33530,240,0)Me (33770,120,0)and (33890,500,0)friends\n",
                "[00:33.53]<00:33.53>Me <00:33.77>and <00:33.89>friends<00:34.39>\n");
        // Offsets from the line start, in either bracket.
        expect("[49330,900]<0,300,0>one<300,600,0>two", "[00:49.33]<00:49.33>one<00:49.63>two<00:50.23>\n");
        // Brackets that are lyrics, not tags; text before the first tag is not a word.
        expect("[1000,500]x(1000,500,0)(oh) <3", "[00:01.00]<00:01.00>(oh) <3<00:01.50>\n");
        expect("[1000,500](1000,500,0)", null);
        expect("[00:01.00]plain", null);
        expect("", null);
        expect(null, null);
    }

    private static void run(int from, int count) {
        netease();
        int scored = 0, converted = 0;
        for (seed = from; seed < from + count; seed++) {
            random = new Random(seed);
            String a = text();
            same("title", () -> OriginalLyricsMatching.cleanSongTitle(a), () -> LyricsMatching.cleanSongTitle(a), a);
            same("artist", () -> OriginalLyricsMatching.cleanArtistName(a), () -> LyricsMatching.cleanArtistName(a), a);
            same("normalize", () -> OriginalLyricsMatching.normalize(a), () -> LyricsMatching.normalize(a), a);
            String b = text();
            same("single", () -> OriginalLyricsMatching.isSingleTrack(a, b), () -> LyricsMatching.isSingleTrack(a, b), a + "|" + b);

            // Candidates are usually variations of the target, so that most branches are reached.
            String[] t = {text(), text(), text()};
            String[] c = new String[3];
            for (int i = 0; i < 3; i++) {
                int how = random.nextInt(6);
                c[i] = how == 0 ? text() : how == 1 ? t[i] + pick(TOKENS) + (random.nextBoolean() ? pick(TOKENS) : "")
                        : how == 2 ? tag() + t[i] : how == 3 ? t[i] + tag() : t[i];
            }
            int td = duration(), cd = random.nextBoolean() ? td + random.nextInt(23) - 11 : duration();
            int[] score = {-1};
            same("score", () -> score[0] = OriginalLyricsMatching.matchScore(t[0], t[1], t[2], td, c[0], c[1], c[2], cd),
                    () -> LyricsMatching.matchScore(t[0], t[1], t[2], td, c[0], c[1], c[2], cd),
                    String.join("|", t[0], t[1], t[2], c[0], c[1], c[2]) + " " + td + " " + cd);
            if (score[0] >= 0) scored++;

            String l = lyrics();
            int d = duration();
            same("duration", () -> OriginalLyricsMatching.isLyricsDurationReasonable(l, d),
                    () -> LyricsMatching.isLyricsDurationReasonable(l, d), l + " " + d);
            same("wordTimed", () -> OriginalLyricsMatching.isWordByWordLrc(l), () -> LyricsMatching.isWordByWordLrc(l), l);
            // No reference for the NetEase conversion (the Java one was wrong): random input must only not break it.
            String converted_ = outcome(() -> LyricsMatching.convertNeteaseKlyricToEnhancedLrc(l));
            if (converted_.startsWith("=[")) converted++;
            else if (!converted_.equals("=null") && !converted_.equals("!NumberFormatException"))
                throw new AssertionError("seed " + seed + " netease " + escape(l) + " gave " + escape(converted_));

            double seconds = random.nextInt(8) == 0 ? new double[] {Double.NaN, Double.POSITIVE_INFINITY,
                    -Double.MIN_VALUE, -0.005, 59.995, 1e300, -1e300, 0.125}[random.nextInt(8)]
                    : random.nextBoolean() ? random.nextInt(2000000) / 1000.0 - 100 : random.nextInt(100000) / 200.0;
            same("time", () -> OriginalLyricsMatching.formatTimeLrc(seconds), () -> LyricsMatching.formatTimeLrc(seconds),
                    String.valueOf(seconds));

            String artists = random.nextInt(8) == 0 ? "/" : random.nextBoolean() ? "" : text() + "/" + text() + "/";
            String names = artists == null ? "" : artists;
            String[] lines = new String[random.nextInt(30)];
            String[] parts = names.split("/");
            for (int i = 0; i < lines.length; i++) {
                int how = random.nextInt(5);
                String line = how == 0 || parts.length == 0 ? "" : how == 1 ? " " + pick(parts) + " " : how == 2 ? "Song" : text();
                lines[i] = line == null ? "" : line;
            }
            same("qq", () -> OriginalLyricsMatching.qqCreditLineCount(lines, names),
                    () -> LyricsMatching.qqCreditLineCount(lines, names), String.join("|", lines) + " ; " + names);
        }
        System.out.println("Lyrics matching matches the original: " + count + " cases (" + scored + " scored, " + converted
                + " converted, " + crashes + " original crashes skipped), android=" + ANDROID);
    }
}
