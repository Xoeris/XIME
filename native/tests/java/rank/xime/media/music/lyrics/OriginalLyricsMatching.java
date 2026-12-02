package xime.media.music.lyrics;

import java.util.List;
import java.util.Locale;

/** The lyrics matching rules as they were in Java (SmartLyricsRetriever), kept as the reference for the C++ port. */
final class OriginalLyricsMatching {
    private static final java.util.regex.Pattern WORD_TIME_TAG =
            java.util.regex.Pattern.compile("<\\d{1,2}:\\d{1,2}[.:]\\d{1,3}>");

    static String cleanSongTitle(String title) {
        if (title == null || title.isEmpty()) return "";
        return title
                .replaceAll("(?i)\\s*[\\[\\(](?:official\\s*(?:video|audio|music\\s*video|lyric\\s*video)?|lyrics?|hd|4k|mv|remastered?|audio|visualizer)[\\]\\)]", "")
                .replaceAll("(?i)\\s+(?:feat\\.?|ft\\.?|featuring)\\s+.*", "")
                .replaceAll("^[0-9]{1,3}[.\\-\\s]+", "") // Leading track numbers
                .trim();
    }

    static String normalize(String str) {
        if (str == null) return "";
        return str.toLowerCase(Locale.ROOT)
                .replaceAll("[\\[\\(].*?[\\]\\)]", " ")
                .replaceAll("[^a-z0-9\\u4e00-\\u9fa5\\u3040-\\u30ff\\uac00-\\ud7af ]", " ")
                .replaceAll("\\s+", " ")
                .trim();
    }

    static boolean isSingleTrack(String album, String title) {
        String s = ((album != null ? album : "") + " " + (title != null ? title : "")).toLowerCase(Locale.ROOT);
        return s.contains(" - single") || s.contains("(single)") || s.contains("[single]") || s.contains("single version");
    }

    static int matchScore(String targetTitle, String targetArtist, String targetAlbum, int targetDurationSec,
                                  String candTitle, String candArtist, String candAlbum, int candDurationSec) {
        String normT = normalize(targetTitle);
        String normC = normalize(candTitle);

        if (normT.isEmpty() || normC.isEmpty()) {
            return -1;
        }

        // 1. Title matching (Max 45 points)
        int titlePoints = 0;
        if (normT.equals(normC)) {
            titlePoints = 45;
        } else {
            String cleanT = normalize(cleanSongTitle(targetTitle));
            String cleanC = normalize(cleanSongTitle(candTitle));
            if (!cleanT.isEmpty() && cleanT.equals(cleanC)) {
                titlePoints = 40;
            } else if (normT.contains(normC) || normC.contains(normT)) {
                titlePoints = 30;
            } else if (!cleanT.isEmpty() && (cleanT.contains(cleanC) || cleanC.contains(cleanT))) {
                titlePoints = 25;
            } else {
                return -1; // Completely different title
            }
        }

        // 2. Artist matching (Max 30 points)
        int artistPoints = 0;
        String normA = normalize(targetArtist);
        String normCA = normalize(candArtist);
        if (!normA.isEmpty()) {
            if (normCA.isEmpty()) {
                artistPoints = 10; // Unknown candidate artist, penalize but don't reject yet
            } else if (normA.equals(normCA)) {
                artistPoints = 30;
            } else {
                String cleanA = normalize(cleanArtistName(targetArtist));
                String cleanCA = normalize(cleanArtistName(candArtist));
                if (!cleanA.isEmpty() && cleanA.equals(cleanCA)) {
                    artistPoints = 28;
                } else if (normA.contains(normCA) || normCA.contains(normA)) {
                    artistPoints = 20;
                } else if (!cleanA.isEmpty() && (cleanA.contains(cleanCA) || cleanCA.contains(cleanA))) {
                    artistPoints = 18;
                } else {
                    return -1; // Different artist! Immediate reject
                }
            }
        } else {
            artistPoints = 20; // No target artist specified
        }

        // 3. Duration matching (Max 25 points)
        int durationPoints = 0;
        if (targetDurationSec > 0 && candDurationSec > 0) {
            int diff = Math.abs(targetDurationSec - candDurationSec);
            if (diff <= 1) {
                durationPoints = 25;
            } else if (diff <= 3) {
                durationPoints = 20;
            } else if (diff <= 5) {
                durationPoints = 12;
            } else if (diff <= 8) {
                durationPoints = 5;
            } else {
                return -1; // Duration differs by more than 8s (e.g. remix, live version, or wrong track)
            }
        } else {
            durationPoints = 15; // Unknown duration
        }

        // 4. Album & Single matching bonuses
        int bonus = 0;
        String normAlb = normalize(targetAlbum);
        String normCAlb = normalize(candAlbum);
        if (!normAlb.isEmpty() && !normCAlb.isEmpty()) {
            if (normAlb.equals(normCAlb)) {
                bonus += 10;
            } else if (normAlb.contains(normCAlb) || normCAlb.contains(normAlb)) {
                bonus += 5;
            }
        }

        boolean targetIsSingle = isSingleTrack(targetAlbum, targetTitle);
        boolean candIsSingle = isSingleTrack(candAlbum, candTitle);
        if (targetIsSingle && candIsSingle) {
            bonus += 5;
        }

        return Math.min(100, titlePoints + artistPoints + durationPoints + bonus);
    }

    static boolean isLyricsDurationReasonable(String lrc, int durationSec) {
        if (lrc == null || lrc.trim().isEmpty() || durationSec <= 0) {
            return true;
        }

        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\[(\\d{2}):(\\d{2})[.:](\\d{2,3})\\]").matcher(lrc);
        double maxTime = -1;
        while (m.find()) {
            try {
                int min = Integer.parseInt(m.group(1));
                int sec = Integer.parseInt(m.group(2));
                double total = min * 60 + sec;
                if (total > maxTime) {
                    maxTime = total;
                }
            } catch (Exception ignored) {}
        }

        if (maxTime <= 0) {
            return true; // Unsynced or untimed
        }

        // Lyrics timestamps should not extend far beyond the actual track duration (> 15 seconds)
        if (maxTime > durationSec + 15) {
            return false;
        }

        // For tracks longer than 60s, lyrics shouldn't stop in the first 35% of the song
        if (durationSec > 60 && maxTime < durationSec * 0.35) {
            return false;
        }

        return true;
    }

    static boolean isWordByWordLrc(String lrc) {
        if (lrc == null || lrc.isEmpty()) return false;
        return WORD_TIME_TAG.matcher(lrc).find();
    }

    static String cleanArtistName(String artist) {
        if (artist == null || artist.isEmpty()) return "";
        return artist
                .replaceAll("(?i)\\s+(?:feat\\.?|ft\\.?|featuring|vs\\.?|with)\\s+.*", "")
                .split("\\s*[,&/]\\s*")[0]
                .trim();
    }

    static int qqCreditLineCount(String[] texts, String artists) {
        List<String> names = java.util.Arrays.asList(artists.toLowerCase(Locale.ROOT).split("/"));
        int count = 0;
        for (int i = 0; i < Math.min(25, texts.length); i++) {
            String text = texts[i].trim();
            if (text.contains("/") || text.contains("\uFF1A") || names.contains(text.toLowerCase(Locale.ROOT))
                    || (text.isEmpty() && count == i && i > 0)) {
                count = i + 1;
            }
        }
        return count;
    }

    static String formatTimeLrc(double seconds) {
        int m = (int) (seconds / 60);
        int s = (int) (seconds % 60);
        int ms = (int) Math.round((seconds % 1.0) * 100.0);
        if (ms >= 100) {
            ms = 99;
        }
        return String.format(Locale.US, "%02d:%02d.%02d", m, s, ms);
    }
}
