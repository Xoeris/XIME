package xime.media.music.lyrics;

import java.util.Locale;

/**
 * How lyrics search results are cleaned, ranked and converted. The rules are XIME's shared C++ (native/media,
 * LyricsSearch.hpp); lowercasing (root locale) stays here.
 */
final class LyricsMatching {
    static {
        System.loadLibrary("xime_media_jni");
    }

    private LyricsMatching() {}

    static String cleanSongTitle(String title) {
        return title == null || title.isEmpty() ? "" : nativeCleanTitle(title);
    }

    static String cleanArtistName(String artist) {
        return artist == null || artist.isEmpty() ? "" : nativeCleanArtist(artist);
    }

    static String normalize(String str) {
        return str == null ? "" : nativeNormalize(lower(str));
    }

    static boolean isSingleTrack(String album, String title) {
        return nativeIsSingle(lower(album), lower(title));
    }

    static int matchScore(String targetTitle, String targetArtist, String targetAlbum, int targetDurationSec,
                          String candTitle, String candArtist, String candAlbum, int candDurationSec) {
        String[] text = {
            lower(targetTitle), lower(cleanSongTitle(targetTitle)), lower(targetArtist),
            lower(cleanArtistName(targetArtist)), lower(targetAlbum),
            lower(candTitle), lower(cleanSongTitle(candTitle)), lower(candArtist),
            lower(cleanArtistName(candArtist)), lower(candAlbum)
        };
        return nativeMatchScore(text, targetDurationSec, candDurationSec);
    }

    static boolean isLyricsDurationReasonable(String lrc, int durationSec) {
        return lrc == null || nativeDurationReasonable(lrc, durationSec);
    }

    static boolean isWordByWordLrc(String lrc) {
        return lrc != null && nativeIsWordTimed(lrc);
    }

    /** QQ Music opens with title, writer and publisher lines: counts them, up to the last marked one. */
    static int qqCreditLineCount(String[] texts, String artists) {
        String[] lowered = new String[Math.min(25, texts.length)];
        for (int i = 0; i < lowered.length; i++) lowered[i] = lower(texts[i].trim());
        return nativeQqCreditLines(lowered, lower(artists));
    }

    static String formatTimeLrc(double seconds) {
        return nativeFormatTime(seconds);
    }

    /**
     * Converts Netease's word-timed lyrics into Enhanced LRC, or null if no line has word timings. Lines look like
     * {@code [start,duration](start,duration,0)word(...)word}, each tag timing the word after it; {@code <...>} tags and
     * offsets from the line start are read too. Throws NumberFormatException for a word time too large to read.
     */
    static String convertNeteaseKlyricToEnhancedLrc(String klyric) {
        return klyric == null ? null : nativeKlyric(klyric);
    }

    private static String lower(String s) {
        return s == null ? "" : s.toLowerCase(Locale.ROOT);
    }

    private static native String nativeCleanTitle(String title);
    private static native String nativeCleanArtist(String artist);
    private static native String nativeNormalize(String lowercased);
    private static native boolean nativeIsSingle(String albumLower, String titleLower);
    private static native int nativeMatchScore(String[] text, int targetDurationSec, int candidateDurationSec);
    private static native boolean nativeDurationReasonable(String lrc, int durationSec);
    private static native boolean nativeIsWordTimed(String lrc);
    private static native int nativeQqCreditLines(String[] textsLower, String artistsLower);
    private static native String nativeFormatTime(double seconds);
    private static native String nativeKlyric(String klyric);
}
