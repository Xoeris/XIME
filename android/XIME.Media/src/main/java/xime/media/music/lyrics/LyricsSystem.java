package xime.media.music.lyrics;

import android.content.Context;
import java.io.File;
import java.io.FileInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Scanner;

import androidx.annotation.NonNull;

import xime.media.Metadata;
import java.util.Collection;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class LyricsSystem {

    // Complete in-memory cache for resolved lyrics (sidecar, smart online, or embedded)
    private static final java.util.Map<String, String> LYRICS_CACHE = new ConcurrentHashMap<>();
    // Dedicated background thread pool for preloading queue lyrics without blocking the main player tasks
    private static final ExecutorService PRELOAD_EXECUTOR = Executors.newFixedThreadPool(2);

    /** Notified when a track that only had line synced lyrics gets a word by word version. */
    public interface LyricsUpgradeListener {
        void onLyricsUpgraded(@NonNull Metadata metadata, @NonNull String lrc);
    }

    private static final java.util.List<LyricsUpgradeListener> UPGRADE_LISTENERS =
            new java.util.concurrent.CopyOnWriteArrayList<>();
    // Keys whose upgrade is already running, so it is not started twice.
    private static final java.util.Set<String> UPGRADE_RUNNING = ConcurrentHashMap.newKeySet();

    public static void addLyricsUpgradeListener(@NonNull LyricsUpgradeListener listener) {
        UPGRADE_LISTENERS.add(listener);
    }

    public static void removeLyricsUpgradeListener(@NonNull LyricsUpgradeListener listener) {
        UPGRADE_LISTENERS.remove(listener);
    }

    private static void notifyLyricsUpgraded(@NonNull Metadata metadata, @NonNull String lrc) {
        for (LyricsUpgradeListener l : UPGRADE_LISTENERS) {
            try {
                l.onLyricsUpgraded(metadata, lrc);
            } catch (Throwable ignored) {}
        }
    }

    public static String getLyricsKey(Metadata metadata) {
        if (metadata == null) return "";
        if (metadata.getPath() != null && !metadata.getPath().trim().isEmpty()) {
            return metadata.getPath().trim();
        }
        String title = metadata.getTitle() != null ? metadata.getTitle().trim() : "";
        String artist = metadata.getArtist() != null ? metadata.getArtist().trim() : "";
        String album = metadata.getAlbum() != null ? metadata.getAlbum().trim() : "";
        long durationSec = metadata.getDuration() / 1000L;
        return title + " - " + artist + " [" + album + "] (" + durationSec + "s)";
    }

    public static boolean hasCachedLyrics(Metadata metadata) {
        if (metadata == null) return false;
        String key = getLyricsKey(metadata);
        return !key.isEmpty() && LYRICS_CACHE.containsKey(key);
    }

    /**
     * Pure in-memory cache lookup safe for the Main UI thread (zero disk or network I/O).
     * If the cached lyrics are only line-synced, automatically schedules a background
     * Word-by-Word upgrade via SmartLyricsRetriever.
     */
    public static String getCachedLyrics(Context context, Metadata metadata) {
        if (metadata == null) return null;
        String key = getLyricsKey(metadata);
        if (key.isEmpty()) return null;
        String cached = LYRICS_CACHE.get(key);
        if (cached != null && !cached.trim().isEmpty()) {
            if (!SmartLyricsRetriever.isWordByWordLrc(cached)) {
                scheduleLyricsUpgrade(context, metadata, key);
            }
            return cached;
        }
        return null;
    }

    /**
     * Throws the resolved lyrics away.
     *
     * <p>Needed when the online lookup is turned on or off: what was
     * resolved before is not what should be served now.
     */
    public static void clearCache() {
        LYRICS_CACHE.clear();
    }

    /**
     * Preloads lyrics asynchronously for a single track (sidecar, online Lyricify/LRCLIB, or embedded).
     */
    public static void preloadLyrics(Context context, Metadata metadata) {
        if (metadata == null || context == null) return;
        String key = getLyricsKey(metadata);
        if (key.isEmpty() || LYRICS_CACHE.containsKey(key)) return;

        Context appCtx = context.getApplicationContext() != null ? context.getApplicationContext() : context;
        PRELOAD_EXECUTOR.submit(() -> {
            try {
                getLyrics(appCtx, metadata, false);
            } catch (Throwable ignored) {}
        });
    }

    /**
     * Preloads lyrics asynchronously for upcoming tracks in a playlist or queue.
     */
    public static void preloadLyrics(Context context, Collection<Metadata> items) {
        if (items == null || items.isEmpty() || context == null) return;
        Context appCtx = context.getApplicationContext() != null ? context.getApplicationContext() : context;
        for (Metadata item : items) {
            preloadLyrics(appCtx, item);
        }
    }

    public static String getLyrics(Context context, Metadata metadata) {
        return getLyrics(context, metadata, false);
    }

    public static String getLyrics(Context context, Metadata metadata, boolean forceDiskReload) {
        if (metadata == null) return null;

        String cacheKey = getLyricsKey(metadata);
        if (!forceDiskReload && !cacheKey.isEmpty() && LYRICS_CACHE.containsKey(cacheKey)) {
            String cached = LYRICS_CACHE.get(cacheKey);
            if (cached != null) {
                // A cached result that is only line synced must not pin the track for
                // the rest of the session. A word by word version may well be
                // available, so the upgrade is looked for in the background and the
                // player is told when it arrives.
                if (!SmartLyricsRetriever.isWordByWordLrc(cached)) {
                    scheduleLyricsUpgrade(context, metadata, cacheKey);
                }
                return cached;
            }
        }

        String result = resolveLyrics(context, metadata, forceDiskReload);
        if (result != null && !result.trim().isEmpty() && !cacheKey.isEmpty()) {
            LYRICS_CACHE.put(cacheKey, result);
        }
        return result;
    }

    /**
     * Looks for a word by word version of lyrics that were only line synced and
     * hands it over as soon as it turns up.
     */
    private static void scheduleLyricsUpgrade(Context context, Metadata metadata, String cacheKey) {
        if (context == null || cacheKey.isEmpty()) return;
        if (!isSmartRetrievalEnabled(context)) return;
        if (!UPGRADE_RUNNING.add(cacheKey)) return;
        final Context appCtx = context.getApplicationContext() != null ? context.getApplicationContext() : context;
        PRELOAD_EXECUTOR.submit(() -> {
            try {
                String fresh = resolveLyrics(appCtx, metadata, true);
                if (fresh != null && !fresh.trim().isEmpty()
                        && SmartLyricsRetriever.isWordByWordLrc(fresh)) {
                    LYRICS_CACHE.put(cacheKey, fresh);
                    notifyLyricsUpgraded(metadata, fresh);
                }
            } catch (Throwable ignored) {
            } finally {
                UPGRADE_RUNNING.remove(cacheKey);
            }
        });
    }

    private static String resolveLyrics(Context context, Metadata metadata, boolean forceDiskReload) {
        String trackPath = metadata.getPath();

        String title = metadata.getTitle() != null ? metadata.getTitle().trim() : "";
        String artist = metadata.getArtist() != null ? metadata.getArtist().trim() : "";
        String album = metadata.getAlbum() != null ? metadata.getAlbum().trim() : "";
        int durationSec = (int) (metadata.getDuration() / 1000L);
        String smartKey = title + " - " + artist + " [" + album + "] (" + durationSec + "s)";

        // 1. External sidecar .lrc/.txt files (Source B)
        // Users often use these for high-quality or hand-synced local corrections.
        // A sidecar that already carries word by word timings is the best possible
        // source, so it is used straight away.
        String sidecar = null;
        try {
            if (trackPath != null && !trackPath.isEmpty()) {
                int lastDot = trackPath.lastIndexOf('.');
                if (lastDot > 0) {
                    String base = trackPath.substring(0, lastDot);

                    File lrcFile = new File(base + ".lrc");
                    if (lrcFile.exists() && lrcFile.length() > 0) {
                        sidecar = readFile(lrcFile);
                    }
                    if (sidecar == null) {
                        File txtFile = new File(base + ".txt");
                        if (txtFile.exists() && txtFile.length() > 0) {
                            sidecar = readFile(txtFile);
                        }
                    }
                }
            }
        } catch (Exception ignored) {}

        if (sidecar != null && !sidecar.trim().isEmpty()
                && SmartLyricsRetriever.isWordByWordLrc(sidecar)) {
            return sidecar;
        }

        // 2. SMART ONLINE RETRIEVAL (word by word first)
        // As requested: "For now override the lyrics if music metadata has already lyrics"
        // Check SmartLyricsRetriever before falling back to embedded metadata.
        // The user can turn the online lookup off, and then the lyrics come
        // from the music file alone: the .lrc next to it, or the lyrics the
        // file carries itself.
        String smartLyrics = null;
        if (isSmartRetrievalEnabled(context) && !title.isEmpty() && !artist.isEmpty()) {
            String cachedSmart = (!forceDiskReload && LYRICS_CACHE.containsKey(smartKey)) ? LYRICS_CACHE.get(smartKey) : null;
            // Only reuse cached smart lyrics if they are ALREADY word-by-word;
            // if the cache only held line-synced lyrics, always re-fetch to replace with word-by-word!
            if (cachedSmart != null && !cachedSmart.isEmpty() && SmartLyricsRetriever.isWordByWordLrc(cachedSmart)) {
                smartLyrics = cachedSmart;
            } else {
                String fetched = SmartLyricsRetriever.fetchLyrics(
                        title, artist, album, durationSec);
                if (fetched != null && !fetched.trim().isEmpty()) {
                    smartLyrics = fetched;
                    LYRICS_CACHE.put(smartKey, fetched);
                    if (SmartLyricsRetriever.isWordByWordLrc(fetched)) {
                        String trackKey = getLyricsKey(metadata);
                        if (!trackKey.isEmpty()) LYRICS_CACHE.put(trackKey, fetched);
                        replaceLineSidecarWithWordLrc(trackPath, sidecar, fetched);
                    }
                } else if (cachedSmart != null && !cachedSmart.isEmpty()) {
                    smartLyrics = cachedSmart;
                }
            }
        }

        // 3. A word by word source always wins over a line synced one, no matter
        // where it came from.
        if (smartLyrics != null && !smartLyrics.trim().isEmpty()
                && SmartLyricsRetriever.isWordByWordLrc(smartLyrics)) {
            return smartLyrics;
        }

        // The lyrics that came with the track can be word by word as well.
        String localLyrics = metadata.getLyrics();
        if (localLyrics != null && !localLyrics.trim().isEmpty()
                && SmartLyricsRetriever.isWordByWordLrc(localLyrics)) {
            return localLyrics;
        }

        // 4. A line synced sidecar still beats everything else that is only
        // line synced.
        if (sidecar != null && !sidecar.trim().isEmpty()) {
            return sidecar;
        }

        if (smartLyrics != null && !smartLyrics.trim().isEmpty()) {
            return smartLyrics;
        }

        // 5. FALLBACK TO MUSIC LOCAL METADATA
        // (a) Pre-loaded metadata lyrics
        if (localLyrics != null && !localLyrics.trim().isEmpty()) {
            return localLyrics;
        }

        // (b) Embedded ID3 USLT frame from local track file
        if (trackPath != null && !trackPath.startsWith("content://")) {
            String binaryLyrics = EmbeddedLyrics.read(trackPath);
            if (binaryLyrics != null && !binaryLyrics.trim().isEmpty()) return binaryLyrics;
        }

        // (c) Deep MediaMetadataRetriever fallback using media URI or file path
        try {
            android.net.Uri uri = metadata.getMediaUri();
            if (uri != null) {
                Metadata deepMeta = Metadata.fromUri(context, uri);
                if (deepMeta != null && deepMeta.getLyrics() != null && !deepMeta.getLyrics().trim().isEmpty()) {
                    return deepMeta.getLyrics();
                }
            } else if (trackPath != null && !trackPath.isEmpty()) {
                Metadata deepMeta = Metadata.fromFile(trackPath);
                if (deepMeta != null && deepMeta.getLyrics() != null && !deepMeta.getLyrics().trim().isEmpty()) {
                    return deepMeta.getLyrics();
                }
            }
        } catch (Exception ignored) {}

        return null;
    }

    /**
     * Whether the lyrics may be looked up on the web.
     *
     * <p>This is the user's choice in the settings. When it is off, nothing
     * is asked of the network and the lyrics come from the music file: the
     * .lrc file next to it, the lyrics the file carries in its metadata, or
     * the lyrics embedded in it.
     */
    public static boolean isSmartRetrievalEnabled(Context context) {
        if (context == null) return true;
        try {
            final Context appCtx = context.getApplicationContext() != null
                    ? context.getApplicationContext() : context;
            return new xime.media.MediaPrefs(appCtx).isSmartLyricsEnabled();
        } catch (Throwable ignored) {
            return true;
        }
    }

    /** If a local sidecar .lrc exists and only holds line-synced lyrics, replace it on disk with word-by-word lyrics. */
    private static void replaceLineSidecarWithWordLrc(String trackPath, String existingSidecar, String wordLrc) {
        if (trackPath == null || trackPath.isEmpty() || trackPath.startsWith("content://")) return;
        if (wordLrc == null || !SmartLyricsRetriever.isWordByWordLrc(wordLrc)) return;
        if (existingSidecar != null && SmartLyricsRetriever.isWordByWordLrc(existingSidecar)) return;
        try {
            int lastDot = trackPath.lastIndexOf('.');
            if (lastDot <= 0) return;
            File lrcFile = new File(trackPath.substring(0, lastDot) + ".lrc");
            if (lrcFile.exists() && lrcFile.canWrite()) {
                try (java.io.FileOutputStream fos = new java.io.FileOutputStream(lrcFile, false)) {
                    fos.write(wordLrc.getBytes(StandardCharsets.UTF_8));
                }
            }
        } catch (Throwable ignored) {}
    }

    private static String readFile(File file) {
        StringBuilder sb = new StringBuilder();
        try (FileInputStream fis = new FileInputStream(file);
             Scanner scanner = new Scanner(fis)) {
            while (scanner.hasNextLine()) {
                sb.append(scanner.nextLine()).append("\n");
            }
        } catch (Exception e) {
            return null;
        }
        return sb.toString();
    }
}
