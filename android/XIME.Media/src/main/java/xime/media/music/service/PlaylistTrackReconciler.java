package xime.media.music.service;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import xime.media.dao.PlaylistDao;
import xime.media.dao.TrackDao;
import xime.media.database.MusicDatabase;
import xime.media.entity.PlaylistEntity;
import xime.media.entity.PlaylistTrackEntity;
import xime.media.entity.TrackEntity;

/**
 * Reconciles freshly scanned tracks against the existing Room database so that when music files
 * are replaced (new format, renamed, moved, expanded artist credits like "Alan Walker" ->
 * "Alan Walker, AuRa, Tomine Harket", or reassigned a new MediaStore _id), playlists automatically
 * re-link to the replacement track by Title + Artist instead of losing entries through
 * ON DELETE CASCADE or relying on stale file metadata.
 */
public final class PlaylistTrackReconciler {
    private static final String TAG = "PlaylistTrackReconciler";
    private static final String MANIFEST_PREFS = "musify_playlist_manifest";
    private static volatile Context cachedAppContext;

    private PlaylistTrackReconciler() {}

    public static void recordManifestEntries(Context ctx, String playlistName, List<String[]> titleArtistPairs) {
        if (ctx == null || isBlank(playlistName) || titleArtistPairs == null || titleArtistPairs.isEmpty()) return;
        cachedAppContext = ctx.getApplicationContext();
        String key = manifestKey(playlistName);
        SharedPreferences sp = cachedAppContext.getSharedPreferences(MANIFEST_PREFS, Context.MODE_PRIVATE);
        try {
            JSONArray existing = new JSONArray(sp.getString(key, "[]"));
            Set<String> seen = new HashSet<>();
            for (int i = 0; i < existing.length(); i++) {
                JSONObject o = existing.optJSONObject(i);
                if (o != null) {
                    seen.add(TrackMatcher.normalizeText(o.optString("title")) + "|" + TrackMatcher.normalizeText(o.optString("artist")));
                }
            }
            for (String[] pair : titleArtistPairs) {
                if (pair == null || pair.length == 0 || isBlank(pair[0])) continue;
                String title = pair[0].trim();
                String artist = pair.length > 1 && pair[1] != null ? pair[1].trim() : "";
                String sig = TrackMatcher.normalizeText(title) + "|" + TrackMatcher.normalizeText(artist);
                if (seen.add(sig)) {
                    JSONObject o = new JSONObject();
                    o.put("title", title);
                    o.put("artist", artist);
                    existing.put(o);
                }
            }
            sp.edit().putString(key, existing.toString()).apply();
        } catch (Exception e) {
            Log.w(TAG, "recordManifestEntries failed for " + playlistName, e);
        }
    }

    private static List<String[]> loadManifestEntries(Context ctx, String playlistName) {
        List<String[]> out = new ArrayList<>();
        if (ctx == null || isBlank(playlistName)) return out;
        SharedPreferences sp = ctx.getApplicationContext().getSharedPreferences(MANIFEST_PREFS, Context.MODE_PRIVATE);
        try {
            JSONArray arr = new JSONArray(sp.getString(manifestKey(playlistName), "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                String t = o.optString("title", "");
                String a = o.optString("artist", "");
                if (!isBlank(t)) out.add(new String[]{t, a});
            }
        } catch (Exception ignored) { }
        return out;
    }

    private static String manifestKey(String playlistName) {
        return "pl_" + playlistName.trim().toLowerCase(Locale.ROOT);
    }

    public static void reconcile(MusicDatabase db, List<TrackEntity> scanned) {
        reconcile(cachedAppContext, db, scanned);
    }

    public static void reconcile(Context ctx, MusicDatabase db, List<TrackEntity> scanned) {
        if (ctx != null) cachedAppContext = ctx.getApplicationContext();
        if (db == null || scanned == null) return;
        final Context appCtx = cachedAppContext;
        db.runInTransaction(() -> {
            TrackDao trackDao = db.trackDao();
            PlaylistDao playlistDao = db.playlistDao();

            // 0. Snapshot every playlist's current tracks into the persistent manifest BEFORE any pruning
            //    so if a file is deleted/replaced now and re-downloaded later, it auto-readds cleanly.
            List<PlaylistEntity> allPlaylists = playlistDao.getAllPlaylistsSync();
            if (appCtx != null && allPlaylists != null) {
                for (PlaylistEntity p : allPlaylists) {
                    List<TrackEntity> pTracks = playlistDao.getTracksInPlaylistSync(p.getId());
                    if (pTracks != null && !pTracks.isEmpty()) {
                        List<String[]> pairs = new ArrayList<>();
                        for (TrackEntity pt : pTracks) {
                            if (pt != null && !isBlank(pt.getTitle())) {
                                pairs.add(new String[]{pt.getTitle(), pt.getArtist() != null ? pt.getArtist() : ""});
                            }
                        }
                        recordManifestEntries(appCtx, p.getName(), pairs);
                    }
                }
            }

            List<TrackEntity> existingTracks = trackDao.getAllTracksSync();
            if (existingTracks == null) existingTracks = new ArrayList<>();

            // Build lookup of existing tracks to preserve cached language/lyrics across rescans.
            Map<Long, TrackEntity> existingById = new HashMap<>();
            for (TrackEntity old : existingTracks) {
                existingById.put(old.getId(), old);
            }

            Set<Long> scannedIds = new HashSet<>();
            Set<String> scannedPaths = new HashSet<>();

            for (TrackEntity fresh : scanned) {
                if (fresh == null) continue;
                TrackEntity prev = existingById.get(fresh.getId());
                if (prev == null) {
                    prev = findBestMatch(fresh.getTitle(), fresh.getArtist(), -1L, existingTracks);
                }
                if (prev != null) {
                    if (isBlank(fresh.getLanguage()) && !isBlank(prev.getLanguage())) {
                        fresh.setLanguage(prev.getLanguage());
                    }
                    if (isBlank(fresh.getLyrics()) && !isBlank(prev.getLyrics())) {
                        fresh.setLyrics(prev.getLyrics());
                    }
                    if (isBlank(fresh.getTrackArt()) && !isBlank(prev.getTrackArt())) {
                        fresh.setTrackArt(prev.getTrackArt());
                    }
                }

                scannedIds.add(fresh.getId());
                if (fresh.getPath() != null && !fresh.getPath().isEmpty()) {
                    scannedPaths.add(fresh.getPath().toLowerCase(Locale.ROOT));
                }
            }

            // 1. Upsert all scanned tracks first so new track IDs exist for FK updates.
            if (!scanned.isEmpty()) {
                trackDao.insertTracks(scanned);
            }

            // 2. Re-point playlist entries from obsolete tracks to their Title + Artist replacements
            //    BEFORE deleting obsolete rows (prevents ON DELETE CASCADE from wiping playlists).
            List<Long> idsToDelete = new ArrayList<>();
            int relinked = 0;

            for (TrackEntity old : existingTracks) {
                if (scannedIds.contains(old.getId())) continue;

                String oldPath = old.getPath();
                boolean fileMissing = oldPath == null || oldPath.isEmpty() || !new File(oldPath).exists();
                boolean replacedAtSamePath = !fileMissing && scannedPaths.contains(oldPath.toLowerCase(Locale.ROOT));

                if (!fileMissing && !replacedAtSamePath) {
                    continue;
                }

                TrackEntity replacement = findBestMatch(old.getTitle(), old.getArtist(), old.getId(), scanned);
                if (replacement != null && replacement.getId() != old.getId()) {
                    playlistDao.deleteDuplicatePlaylistTracks(old.getId(), replacement.getId());
                    playlistDao.replaceTrackInPlaylists(old.getId(), replacement.getId());
                    idsToDelete.add(old.getId());
                    relinked++;
                    Log.d(TAG, "Re-linked playlist track \"" + old.getTitle() + "\" (" + old.getId() + " -> " + replacement.getId() + ")");
                } else if (fileMissing || replacedAtSamePath) {
                    idsToDelete.add(old.getId());
                }
            }

            // 3. Delete obsolete tracks by ID (never by path, which would delete same-path replacements).
            if (!idsToDelete.isEmpty()) {
                trackDao.deleteTracksByIds(idsToDelete);
            }

            // 4. Auto-readd / resync any playlist tracks remembered in the persistent manifest
            //    whose matching song file is now present in the library (prevents 0-track playlists).
            int autoReadded = 0;
            List<PlaylistEntity> playlists = playlistDao.getAllPlaylistsSync();
            if (appCtx != null && playlists != null && !playlists.isEmpty()) {
                List<TrackEntity> currentLibrary = trackDao.getAllTracksSync();
                if (currentLibrary != null && !currentLibrary.isEmpty()) {
                    for (PlaylistEntity p : playlists) {
                        List<String[]> manifest = loadManifestEntries(appCtx, p.getName());
                        if (manifest.isEmpty()) continue;
                        List<TrackEntity> inPlaylist = playlistDao.getTracksInPlaylistSync(p.getId());
                        Set<Long> presentIds = new HashSet<>();
                        if (inPlaylist != null) {
                            for (TrackEntity it : inPlaylist) presentIds.add(it.getId());
                        }
                        int nextPos = presentIds.size();
                        List<PlaylistTrackEntity> toAdd = new ArrayList<>();
                        for (String[] entry : manifest) {
                            TrackEntity match = findBestMatch(entry[0], entry[1], -1L, currentLibrary);
                            if (match != null && presentIds.add(match.getId())) {
                                toAdd.add(new PlaylistTrackEntity(p.getId(), match.getId(), nextPos++));
                                autoReadded++;
                            }
                        }
                        if (!toAdd.isEmpty()) {
                            playlistDao.insertPlaylistTracks(toAdd);
                            Log.d(TAG, "Auto-readded " + toAdd.size() + " track(s) to playlist \"" + p.getName() + "\"");
                        }
                    }
                }
            }

            // 5. Keep playlist trackCount metadata in sync after any relink, removal, or auto-readd.
            if (relinked > 0 || !idsToDelete.isEmpty() || autoReadded > 0) {
                if (playlists != null) {
                    long now = System.currentTimeMillis();
                    for (PlaylistEntity p : playlists) {
                        int count = playlistDao.getPlaylistTrackCountSync(p.getId());
                        if (p.getTrackCount() != count) {
                            p.setTrackCount(count);
                            p.setUpdatedAt(now);
                            playlistDao.updatePlaylist(p);
                        }
                    }
                }
            }
        });
    }
    /**
     * Finds the best matching TrackEntity by Title + Artist, supporting multi-artist / featured-artist
     * variations (e.g. "Alan Walker" <-> "Alan Walker, AuRa, Tomine Harket") and "(feat. ...)" titles.
     * See {@link TrackMatcher}.
     */
    public static TrackEntity findBestMatch(String rawTitle, String rawArtist, long excludeId, List<TrackEntity> candidates) {
        return TrackMatcher.findBestMatch(rawTitle, rawArtist, excludeId, candidates);
    }

    private static boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }
}
