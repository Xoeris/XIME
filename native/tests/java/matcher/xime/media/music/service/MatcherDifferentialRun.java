package xime.media.music.service;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Random;

import xime.media.entity.TrackEntity;

/**
 * Compares the C++ backed track matching with the original Java on random libraries. With the argument "android" the
 * text includes everything; on a desktop JVM it avoids characters where Android's regular expressions differ.
 */
public final class MatcherDifferentialRun {
    private static Random random;
    private static boolean android;

    public static void main(String[] args) {
        try {
            run(args);
        } catch (Throwable failure) {
            System.out.println("FAILED: " + failure);
            System.exit(1);
        }
    }

    private static final String[] WORDS = {"love", "Love", "LOVE", "night", "x", "X", "and", "And", "with", "vs", "vs.", "VS",
        "feat", "feat.", "Feat.", "ft", "ft.", "featuring", "official", "Official", "audio", "video", "lyric", "lyrics", "hd",
        "HQ", "remaster", "Remastered", "version", "edit", "credits", "andy", "box", "softly", "A", "b", "Alan Walker",
        "AuRa", "Unknown Artist", "unknown artist", "<unknown>", "<Unknown>"};
    private static final String[] SEPARATORS = {" ", " ", " ", " ", "  ", "", ",", ", ", ";", " & ", "/", " + ", "|", " - ",
        " - ", "-", "(", ")", " (", ") ", " [", "] ", ".", "'", "!", "_", "\t", "\n"};
    private static final String[] UNICODE = {"é", "É", "İ", "ı", "ſ", "K", "Σ", "σ",
        "ς", " ", "　", " ", "́", "‍", "​", "­", "﻿", "語", "١",
        "ｘ", "ﬀ", "ﬁ", "ﬃ", "ﬅ", "ﬆ", "ß", "🎵", "𐐀", "\ud800",
        "\udc00", "‿", "̀x", "ẞ", "’", "・", "，"};

    // Keywords written with ligatures and long s, and next to characters word boundaries look through.
    private static final String[] TRICKY = {"o\ufb03cial", "o\ufb00icial", "of\ufb01cial", "rema\ufb05er", "rema\ufb06er",
        "ver\u017fion", "v\u017f", "v\u017f.", "(o\ufb03cial)", "[rema\ufb05er]", "and\u00ad", "\u00adand", "x\ufeff",
        "\u200dwith", "and\u0301", "\u0301x", "ft\u200b", "feat\u2060.", "vs\u00ad.", "a\u00adand", "andb\u00ad"};

    private static String pick(String[] options) {
        return options[random.nextInt(options.length)];
    }

    private static String text(int pieces) {
        StringBuilder b = new StringBuilder();
        int n = random.nextInt(pieces + 1);
        for (int i = 0; i < n; i++) {
            if (android && random.nextInt(9) == 0) b.append(pick(UNICODE));
            else if (android && random.nextInt(7) == 0) b.append(pick(TRICKY));
            else b.append(pick(WORDS));
            b.append(pick(SEPARATORS));
            if (android && random.nextInt(14) == 0) b.append(pick(UNICODE));
        }
        return b.toString();
    }

    // A small vocabulary of titles and artists per library, so that matches actually happen.
    private static String vary(String s) {
        if (s == null) return random.nextBoolean() ? null : "x";
        switch (random.nextInt(12)) {
            case 0: return s.toUpperCase();
            case 1: return s + " (" + text(3) + ")";
            case 2: return s + " [" + text(2) + "]";
            case 3: return s + pick(SEPARATORS) + text(2);
            case 4: return s + " feat. " + text(2);
            case 5: return " " + s + (android ? pick(UNICODE) : "  ");
            case 6: return text(2) + pick(SEPARATORS) + s;
            case 7: return s.replace(" ", "  ");
            default: return s;
        }
    }

    private static void run(String[] args) {
        android = args.length > 0 && args[0].equals("android");
        int first = args.length > 1 ? Integer.parseInt(args[1]) : 0;
        int libraries = android ? 20000 : 60000;
        long queries = 0, matches = 0;
        for (int seed = first; seed < first + libraries; seed++) {
            random = new Random(seed);
            String[] titles = {text(4), text(3), text(2)};
            String[] artists = {text(3), text(2), "", null, "Unknown Artist", "<unknown>", text(1)};
            List<TrackEntity> library = new ArrayList<>();
            int size = random.nextInt(12);
            for (int i = 0; i < size; i++) {
                if (random.nextInt(20) == 0) {
                    library.add(null);
                    continue;
                }
                String title = pick(titles), artist = artists[random.nextInt(artists.length)];
                if (random.nextInt(5) == 0) title = artist + " - " + title;
                library.add(new TrackEntity(random.nextInt(8) - 1, vary(title), vary(artist)));
            }
            for (int q = 0; q < 8; q++) {
                String title = vary(pick(titles)), artist = vary(artists[random.nextInt(artists.length)]);
                if (random.nextInt(6) == 0) title = artist + " - " + title;
                if (random.nextInt(25) == 0) title = null;
                long exclude = random.nextInt(10) - 2;
                TrackEntity expected = OriginalTrackMatcher.findBestMatch(title, artist, exclude, library);
                TrackEntity actual = TrackMatcher.findBestMatch(title, artist, exclude, library);
                if (expected != actual)
                    throw new AssertionError("seed " + seed + " title " + escape(title) + " artist " + escape(artist)
                            + " exclude " + exclude + " library " + escape(String.valueOf(library)) + " expected "
                            + escape(String.valueOf(expected)) + " got " + escape(String.valueOf(actual)));
                queries++;
                if (expected != null) matches++;
                String a = OriginalTrackMatcher.normalizeText(title), b = TrackMatcher.normalizeText(title);
                if (!Objects.equals(a, b))
                    throw new AssertionError("seed " + seed + " normalize " + escape(title) + ": " + escape(a) + " / " + escape(b));
            }
        }
        if (TrackMatcher.findBestMatch("a", "b", -1, null) != null) throw new AssertionError("null library");
        System.out.println("Matching agrees with the original: " + queries + " queries, " + matches + " with a match");
        time();
    }

    // One search through a large library, old and new.
    private static void time() {
        random = new Random(1);
        List<TrackEntity> library = new ArrayList<>();
        for (int i = 0; i < 3000; i++)
            library.add(new TrackEntity(i, "Song number " + i + " (Official Video)", "Artist " + (i % 97) + ", Other"));
        for (int round = 0; round < 2; round++) {
            long start = System.nanoTime();
            for (int i = 0; i < 40; i++) OriginalTrackMatcher.findBestMatch("missing " + i, "Artist 3", -1, library);
            long middle = System.nanoTime();
            for (int i = 0; i < 40; i++) TrackMatcher.findBestMatch("missing " + i, "Artist 3", -1, library);
            if (round == 1)
                System.out.printf("search of 3000 tracks: original %.1f ms, C++ %.1f ms%n", (middle - start) / 40e6,
                        (System.nanoTime() - middle) / 40e6);
        }
    }

    private static String escape(String s) {
        if (s == null) return "null";
        StringBuilder b = new StringBuilder("\"");
        for (char c : s.toCharArray()) b.append(c >= 32 && c < 127 ? String.valueOf(c) : String.format("\\u%04x", (int) c));
        return b.append('"').toString();
    }
}
