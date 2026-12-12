package xime.media.music.service;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import xime.media.entity.TrackEntity;

/** Title and artist matching, done by XIME's shared C++ (native/media). */
final class TrackMatcher {

    static {
        System.loadLibrary("xime_media_jni");
    }

    private TrackMatcher() {}

    static TrackEntity findBestMatch(String rawTitle, String rawArtist, long excludeId, List<TrackEntity> candidates) {
        if (candidates == null || candidates.isEmpty()) return null;

        List<TrackEntity> present = new ArrayList<>(candidates.size());
        for (TrackEntity candidate : candidates) {
            if (candidate != null) present.add(candidate);
        }
        // Per track: title, artist, and both lowercased (Unicode case mapping is the platform's job). The target is first.
        String[] text = new String[(present.size() + 1) * 4];
        long[] ids = new long[present.size()];
        put(text, 0, rawTitle, rawArtist);
        for (int i = 0; i < ids.length; i++) {
            TrackEntity candidate = present.get(i);
            ids[i] = candidate.getId();
            put(text, (i + 1) * 4, candidate.getTitle(), candidate.getArtist());
        }
        int best = nativeFindBestMatch(excludeId, ids, text);
        return best < 0 ? null : present.get(best);
    }

    /** Lowercased, trimmed, with runs of whitespace collapsed to one space. */
    static String normalizeText(String s) {
        return s == null ? "" : nativeNormalize(s.toLowerCase(Locale.ROOT));
    }

    private static void put(String[] text, int at, String title, String artist) {
        text[at] = title != null ? title : "";
        text[at + 1] = artist != null ? artist : "";
        text[at + 2] = text[at].toLowerCase(Locale.ROOT);
        text[at + 3] = text[at + 1].toLowerCase(Locale.ROOT);
    }

    private static native int nativeFindBestMatch(long excludeId, long[] ids, String[] text);

    private static native String nativeNormalize(String lowercased);
}
