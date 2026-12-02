package xime.media.music.service;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

import xime.media.entity.TrackEntity;

/** The matching code of the original Java PlaylistTrackReconciler, kept as the reference for the differential test. */
public final class OriginalTrackMatcher {
    private static final Pattern WHITESPACE = Pattern.compile("\\s+");
    private static final Pattern PAREN_QUALIFIER = Pattern.compile(
            "\\s*[(\\[][^)\\]]*(?:feat\\.?|ft\\.?|featuring|official|audio|video|lyric|hd|hq|remaster|version|edit)[^)\\]]*[)\\]]",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern TRAILING_FEAT = Pattern.compile(
            "\\s+(?:feat\\.?|ft\\.?|featuring)\\s+.*$",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern ARTIST_SPLIT = Pattern.compile(
            "\\s*(?:,|;|&|/|\\+|\\||\\bfeat\\.?\\b|\\bft\\.?\\b|\\bfeaturing\\b|\\band\\b|\\bx\\b|\\bwith\\b|\\bvs\\.?\\b)\\s*",
            Pattern.CASE_INSENSITIVE);

    /**
     * Finds the best matching TrackEntity by Title + Artist, supporting multi-artist / featured-artist
     * variations (e.g. "Alan Walker" <-> "Alan Walker, AuRa, Tomine Harket") and "(feat. ...)" titles.
     */
    public static TrackEntity findBestMatch(String rawTitle, String rawArtist, long excludeId, List<TrackEntity> candidates) {
        if (candidates == null || candidates.isEmpty()) return null;

        String[] eff = effectiveTitleAndArtist(rawTitle, rawArtist);
        String normTitle = normalizeText(eff[0]);
        String baseTitle = baseTitle(eff[0]);
        if (normTitle.isEmpty() && baseTitle.isEmpty()) return null;

        String targetArtistNorm = isUnknownArtist(eff[1]) ? "" : normalizeText(eff[1]);
        Set<String> targetTokens = artistTokens(eff[1]);

        TrackEntity best = null;
        int bestScore = 0;

        for (TrackEntity cand : candidates) {
            if (cand == null) continue;
            if (excludeId >= 0 && cand.getId() == excludeId) continue;

            String[] cEff = effectiveTitleAndArtist(cand.getTitle(), cand.getArtist());
            String cNormTitle = normalizeText(cEff[0]);
            String cBaseTitle = baseTitle(cEff[0]);

            boolean exactTitle = !normTitle.isEmpty() && normTitle.equals(cNormTitle);
            boolean sameBaseTitle = !baseTitle.isEmpty() && baseTitle.equals(cBaseTitle);
            if (!exactTitle && !sameBaseTitle) continue;

            String cArtistNorm = isUnknownArtist(cEff[1]) ? "" : normalizeText(cEff[1]);
            Set<String> cTokens = artistTokens(cEff[1]);

            int score = 0;
            if (exactTitle && !targetArtistNorm.isEmpty() && targetArtistNorm.equals(cArtistNorm)) {
                return cand; // Tier 1: exact normalized title + exact normalized artist
            }
            if (exactTitle && hasArtistOverlap(targetTokens, cTokens)) {
                score = 300; // Tier 2: exact title + overlapping artist
            } else if (sameBaseTitle && hasArtistOverlap(targetTokens, cTokens)) {
                score = 200; // Tier 3: base title (ignoring feat./parens) + overlapping artist
            } else if ((targetTokens.isEmpty() || cTokens.isEmpty()) && (exactTitle || sameBaseTitle)) {
                score = exactTitle ? 110 : 100; // Tier 4: one side has unknown artist, title matches
            }

            if (score > bestScore) {
                bestScore = score;
                best = cand;
            }
        }

        return best;
    }

    private static String[] effectiveTitleAndArtist(String title, String artist) {
        String t = title != null ? title.trim() : "";
        String a = artist != null ? artist.trim() : "";
        if (isUnknownArtist(a)) {
            int dash = t.indexOf(" - ");
            if (dash > 0 && dash + 3 < t.length()) {
                a = t.substring(0, dash).trim();
                t = t.substring(dash + 3).trim();
            }
        }
        return new String[]{t, a};
    }

    private static boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }

    private static boolean isUnknownArtist(String artist) {
        if (artist == null) return true;
        String trimmed = artist.trim();
        return trimmed.isEmpty()
                || trimmed.equalsIgnoreCase("Unknown Artist")
                || trimmed.equalsIgnoreCase("<unknown>");
    }

    public static String normalizeText(String s) {
        if (s == null) return "";
        String trimmed = s.trim().toLowerCase(Locale.ROOT);
        if (trimmed.isEmpty()) return "";
        return WHITESPACE.matcher(trimmed).replaceAll(" ");
    }

    private static String baseTitle(String title) {
        String s = normalizeText(title);
        if (s.isEmpty()) return "";
        s = PAREN_QUALIFIER.matcher(s).replaceAll("");
        s = TRAILING_FEAT.matcher(s).replaceAll("");
        return normalizeText(s);
    }

    private static Set<String> artistTokens(String artist) {
        Set<String> result = new HashSet<>();
        if (isUnknownArtist(artist)) return result;
        String[] parts = ARTIST_SPLIT.split(artist.toLowerCase(Locale.ROOT));
        for (String raw : parts) {
            String tok = normalizeText(raw);
            if (!tok.isEmpty() && !isUnknownArtist(tok)) {
                result.add(tok);
            }
        }
        return result;
    }

    private static boolean hasArtistOverlap(Set<String> a, Set<String> b) {
        if (a.isEmpty() || b.isEmpty()) return false;
        for (String tok : a) {
            if (b.contains(tok)) return true;
        }
        return false;
    }
}
