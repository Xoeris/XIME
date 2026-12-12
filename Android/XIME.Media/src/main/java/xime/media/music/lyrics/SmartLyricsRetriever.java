package xime.media.music.lyrics;

import android.util.Log;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

/**
 * Smart lyrics retriever implementing WordByWord's multi-source architecture:
 * 1. Primary: LRCLIB (direct syncedLyrics LRC via exact and search endpoints)
 * 2. Secondary: LyricsPlus Apple Music word-by-word synced endpoint
 * 3. Fallback: Apple Music TTML via paxsenix proxy
 */
public class SmartLyricsRetriever {

    private static final String TAG = "SmartLyricsRetriever";

    private static final String LRCLIB_GET_URL = "https://lrclib.net/api/get";
    private static final String LRCLIB_SEARCH_URL = "https://lrclib.net/api/search?q=";
    private static final String[] LYRICS_PLUS_MIRRORS = new String[]{
            "https://lyricsplus.prjktla.my.id",
            "https://lyricsplus.prjktla.workers.dev",
            "https://lyrics-plus-backend.vercel.app",
            "https://lyricsplus.onrender.com"
    };
    private static final String ITUNES_SEARCH_URL = "https://itunes.apple.com/search?entity=song&limit=5&term=";
    private static final String PAXSENIX_TTML_URL = "https://lyrics.paxsenix.org/apple-music/lyrics?ttml=true&id=";
    // The /api/search/get/web endpoint answers with an encrypted blob, so the
    // search has to use the endpoint that still returns plain JSON.
    private static final String NETEASE_SEARCH_URL = "https://music.163.com/api/search/get";
    private static final String NETEASE_LYRIC_URL = "https://music.163.com/api/song/lyric?os=pc&id=";
    private static final String QQ_SEARCH_URL = "https://c.y.qq.com/soso/fcgi-bin/client_search_cp?format=json&n=5&p=1&w=";
    private static final String QQ_LYRIC_URL = "https://c.y.qq.com/lyric/fcgi-bin/fcg_query_lyric_new.fcg?format=json&songmid=";
    private static final String USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) Xoeris/1.0";

    /**
     * Word by word timing tag of an Enhanced LRC line. It has to be exactly as
     * permissive as the tag the lyrics parser understands, otherwise word by word
     * lyrics are mistaken for plain line synced lyrics.
     */

    // The LyricsPlus mirrors are a fleet and they can be gone or overloaded for a
    // while. When none of them answers, the group is skipped for a while instead
    // of asking every mirror for every track.
    private static final java.util.concurrent.atomic.AtomicLong lyricsPlusDownUntil =
            new java.util.concurrent.atomic.AtomicLong(0);
    private static final long LYRICS_PLUS_COOLDOWN_MS = 10 * 60 * 1000L;

    private static final OkHttpClient CLIENT = buildClient(10, 12);
    /**
     * The same client with much tighter budgets. A slow provider costs
     * seconds instead of minutes, which is what a batch run over hundreds of
     * songs needs. The providers and the matching are the same.
     */
    private static final OkHttpClient FAST_CLIENT = buildClient(3, 5);

    /**
     * Whether a batch run should use the tighter budgets. Off by default, so
     * a single track still gets the full time.
     */
    private static volatile boolean fastMode = false;
    /**
     * Whether the retrieval keeps going through the providers after one of
     * them answers. On by default, because a later provider may hold the word
     * by word version of a song the first one only had line synced.
     */
    private static volatile boolean tryEveryProvider = true;

    private static OkHttpClient buildClient(int connectSeconds, int readSeconds) {
        return new OkHttpClient.Builder()
                .connectTimeout(connectSeconds, TimeUnit.SECONDS)
                .readTimeout(readSeconds, TimeUnit.SECONDS)
                .addInterceptor(chain -> {
                    Request original = chain.request();
                    Request request = original.newBuilder()
                            .header("User-Agent", USER_AGENT)
                            .build();
                    return chain.proceed(request);
                })
                .build();
    }

    /** The client to use for the current run. */
    private static OkHttpClient client() {
        return fastMode ? FAST_CLIENT : CLIENT;
    }

    /**
     * Turns the tighter budgets on or off. A batch run sets it while it works
     * and turns it back off when it is done.
     */
    public static void setFastMode(boolean enabled) {
        fastMode = enabled;
    }

    public static boolean isFastMode() {
        return fastMode;
    }

    /**
     * Whether the retrieval keeps going through the providers after one of
     * them answers.
     */
    public static void setTryEveryProvider(boolean enabled) {
        tryEveryProvider = enabled;
    }

    public static boolean isTryEveryProvider() {
        return tryEveryProvider;
    }

    /**
     * Synchronously retrieves lyrics in LRC/ELRC format for the given title and artist.
     */
    public static String fetchLyrics(String title, String artist) {
        return fetchLyrics(title, artist, null, 0);
    }

    /**
     * Synchronously retrieves lyrics in LRC/ELRC format with optional album and duration.
     * Prioritizes word-by-word (Enhanced LRC) across all providers.
     *
     * @param title Song title
     * @param artist Song artist
     * @param album Optional album name
     * @param durationSec Optional track duration in seconds (0 if unknown)
     * @return LRC/ELRC string if found, or null
     */
    public static String fetchLyrics(String title, String artist, String album, int durationSec) {
        if (title == null || title.trim().isEmpty()) {
            return null;
        }
        // Never attempt blocking network I/O on Android's main UI thread (prevents NetworkOnMainThreadException
        // from poisoning the LyricsPlus mirror cooldown for 10 minutes).
        try {
            if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
                return null;
            }
        } catch (Throwable ignored) {}

        String t = title.trim();
        String a = (artist != null) ? artist.trim() : "";
        String alb = (album != null) ? album.trim() : "";

        // Fallback holder for plain/line-by-line synced lyrics if no word-by-word lyrics are found
        String lineSyncedFallback = null;

        // 1. PRIORITY 1: Word-by-Word Enhanced Lyrics via LyricsPlus (Apple Music & Musixmatch word sync)
        try {
            String lrc = fetchFromLyricsPlusSources(a, t, alb, durationSec, "apple", "musixmatch-word");
            if (lrc != null && !lrc.trim().isEmpty()) {
                if (isWordByWordLrc(lrc)) {
                    return lrc; // Immediately return syllable/word-by-word lyrics!
                } else if (lineSyncedFallback == null) {
                    lineSyncedFallback = lrc;                    if (!tryEveryProvider) return lineSyncedFallback;
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "LyricsPlus word fetch failed: " + e.getMessage());
        }

        // 2. PRIORITY 2: Apple Music TTML with rich word-by-word syllables via paxsenix
        try {
            String trackId = searchTrackId(t, a, alb, durationSec);
            if (trackId != null && !trackId.isEmpty()) {
                String lrc = fetchPaxsenixAppleLyrics(trackId, durationSec);
                if (lrc != null && !lrc.trim().isEmpty()) {
                    if (isWordByWordLrc(lrc)) {
                        return lrc; // Word-by-word synced!
                    } else if (lineSyncedFallback == null) {
                        lineSyncedFallback = lrc;                        if (!tryEveryProvider) return lineSyncedFallback;
                    }
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "Paxsenix Apple fallback failed: " + e.getMessage());
        }

        // 3. PRIORITY 3: LyricsPlus alternative sources (Kugou, Netease syllable/word sync)
        try {
            String lrc = fetchFromLyricsPlusSources(a, t, alb, durationSec, "qq", "kugou", "netease");
            if (lrc != null && !lrc.trim().isEmpty()) {
                if (isWordByWordLrc(lrc)) {
                    return lrc; // Word-by-word synced!
                } else if (lineSyncedFallback == null) {
                    lineSyncedFallback = lrc;                    if (!tryEveryProvider) return lineSyncedFallback;
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "LyricsPlus alternate sources failed: " + e.getMessage());
        }

        // 4. PRIORITY 4: LRCLIB (Check for synced lyrics)
        try {
            String lrc = fetchFromLrclib(a, t, alb, durationSec);
            if (lrc != null && !lrc.trim().isEmpty()) {
                if (isWordByWordLrc(lrc)) {
                    return lrc;
                } else if (lineSyncedFallback == null) {
                    lineSyncedFallback = lrc;                    if (!tryEveryProvider) return lineSyncedFallback;
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "LRCLIB fetch failed: " + e.getMessage());
        }

        // 5. PRIORITY 5: Netease Cloud Music (Direct synced lyrics API - excellent coverage)
        try {
            String lrc = fetchFromNetease(a, t, alb, durationSec);
            if (lrc != null && !lrc.trim().isEmpty()) {
                if (isWordByWordLrc(lrc)) {
                    return lrc;
                } else if (lineSyncedFallback == null) {
                    lineSyncedFallback = lrc;                    if (!tryEveryProvider) return lineSyncedFallback;
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "Netease fetch failed: " + e.getMessage());
        }

        // 6. PRIORITY 6: QQ Music (Direct synced lyrics API fallback)
        try {
            String lrc = fetchFromQQMusic(a, t, alb, durationSec);
            if (lrc != null && !lrc.trim().isEmpty()) {
                if (isWordByWordLrc(lrc)) {
                    return lrc;
                } else if (lineSyncedFallback == null) {
                    lineSyncedFallback = lrc;                    if (!tryEveryProvider) return lineSyncedFallback;
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "QQ Music fetch failed: " + e.getMessage());
        }

        // 7. PRIORITY 7: Normalized title/artist retry across LRCLIB and Netease
        String cleanedTitle = cleanSongTitle(t);
        if (!cleanedTitle.equalsIgnoreCase(t) && !cleanedTitle.isEmpty()) {
            try {
                String lrc = fetchFromLrclib(a, cleanedTitle, alb, durationSec);
                if (lrc != null && !lrc.trim().isEmpty()) {
                    if (isWordByWordLrc(lrc)) return lrc;
                    if (lineSyncedFallback == null) lineSyncedFallback = lrc;
                }
            } catch (Exception ignored) {}

            try {
                String lrc = fetchFromNetease(a, cleanedTitle, alb, durationSec);
                if (lrc != null && !lrc.trim().isEmpty()) {
                    if (isWordByWordLrc(lrc)) return lrc;
                    if (lineSyncedFallback == null) lineSyncedFallback = lrc;
                }
            } catch (Exception ignored) {}
        }

        // If no word-by-word lyrics were found, return the line-synced fallback
        if (lineSyncedFallback != null && !lineSyncedFallback.trim().isEmpty()) {
            return lineSyncedFallback;
        }

        return null;
    }

    /**
     * Normalizes song title by stripping extraneous video tags, bracketed commentary,
     * and file metadata noise (e.g., "[Official Music Video]", "(Lyrics)", "(HD)", etc.).
     */
    public static String cleanSongTitle(String title) {
        return LyricsMatching.cleanSongTitle(title);
    }
    public static String normalize(String str) {
        return LyricsMatching.normalize(str);
    }

    /**
     * Checks if title or album indicates a Single release.
     */
    public static boolean isSingleTrack(String album, String title) {
        return LyricsMatching.isSingleTrack(album, title);
    }

    /**
     * Multi-attribute matching algorithm:
     * Calculates compatibility score (0-100) using Title, Artist, Album, Single status, and Duration.
     * Returns -1 if candidates fundamentally mismatch (different artist/title or duration delta > 8s).
     */
    public static int matchScore(String targetTitle, String targetArtist, String targetAlbum, int targetDurationSec,
                                  String candTitle, String candArtist, String candAlbum, int candDurationSec) {
        return LyricsMatching.matchScore(targetTitle, targetArtist, targetAlbum, targetDurationSec,
                candTitle, candArtist, candAlbum, candDurationSec);
    }

    /**
     * Validates that lyrics timestamp progression is consistent with expected track duration.
     * Prevents truncated lyrics or lyrics from longer/shorter alternate versions.
     */
    public static boolean isLyricsDurationReasonable(String lrc, int durationSec) {
        return LyricsMatching.isLyricsDurationReasonable(lrc, durationSec);
    }

    /**
     * Direct Netease Cloud Music lyrics provider with strict scoring.
     */
    private static String fetchFromNetease(String artist, String title, String album, int durationSec) {
        try {
            String query = (artist != null && !artist.isEmpty()) ? (artist + " " + title) : title;
            okhttp3.RequestBody formBody = new okhttp3.FormBody.Builder()
                    .add("s", query)
                    .add("type", "1")
                    .add("offset", "0")
                    .add("limit", "10")
                    .add("total", "true")
                    .build();

            Request searchReq = new Request.Builder()
                    .url(NETEASE_SEARCH_URL)
                    .addHeader("Referer", "https://music.163.com")
                    .post(formBody)
                    .build();

            long bestSongId = 0;
            int bestScore = -1;

            try (Response response = client().newCall(searchReq).execute()) {
                if (response.isSuccessful() && response.body() != null) {
                    JSONObject root = new JSONObject(response.body().string());
                    JSONObject result = root.optJSONObject("result");
                    if (result != null) {
                        JSONArray songs = result.optJSONArray("songs");
                        if (songs != null) {
                            for (int i = 0; i < songs.length(); i++) {
                                JSONObject s = songs.getJSONObject(i);
                                String candTitle = s.optString("name", "");
                                String candArtist = "";
                                JSONArray artistsArr = s.optJSONArray("artists");
                                if (artistsArr != null && artistsArr.length() > 0) {
                                    candArtist = artistsArr.getJSONObject(0).optString("name", "");
                                }
                                String candAlbum = "";
                                JSONObject albObj = s.optJSONObject("album");
                                if (albObj != null) {
                                    candAlbum = albObj.optString("name", "");
                                }
                                int candDurationSec = (int) (s.optLong("duration", 0) / 1000);

                                int score = matchScore(title, artist, album, durationSec,
                                        candTitle, candArtist, candAlbum, candDurationSec);

                                if (score > bestScore && score >= 60) {
                                    bestScore = score;
                                    bestSongId = s.optLong("id", 0);
                                }
                            }
                        }
                    }
                }
            }

            if (bestSongId > 0) {
                Request lyricReq = new Request.Builder()
                        .url(NETEASE_LYRIC_URL + bestSongId + "&lv=-1&kv=-1&tv=-1&yv=-1")
                        .addHeader("Referer", "https://music.163.com")
                        .get()
                        .build();

                try (Response response = client().newCall(lyricReq).execute()) {
                    if (response.isSuccessful() && response.body() != null) {
                        JSONObject root = new JSONObject(response.body().string());

                        // Word by word timings: "yrc" is what Netease serves now, "klyric" the older field.
                        for (String field : new String[]{"yrc", "klyric"}) {
                            JSONObject words = root.optJSONObject(field);
                            if (words == null) continue;
                            String elrc = LyricsMatching.convertNeteaseKlyricToEnhancedLrc(words.optString("lyric", null));
                            if (elrc != null && !elrc.trim().isEmpty()
                                    && isWordByWordLrc(elrc)
                                    && isLyricsDurationReasonable(elrc, durationSec)) {
                                return elrc; // Word by word always wins.
                            }
                        }

                        JSONObject lrcObj = root.optJSONObject("lrc");
                        if (lrcObj != null) {
                            String lrc = lrcObj.optString("lyric", null);
                            if (lrc != null && !lrc.trim().isEmpty() && !lrc.contains("纯音乐，请欣赏")) {
                                if (isLyricsDurationReasonable(lrc, durationSec)) {
                                    return lrc;
                                }
                            }
                        }
                    }
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "Netease fetch exception: " + e.getMessage());
        }
        return null;
    }

    /**
     * Direct QQ Music lyrics provider with strict scoring and Base64 decoding.
     */
    private static String fetchFromQQMusic(String artist, String title, String album, int durationSec) {
        try {
            String query = (artist != null && !artist.isEmpty()) ? (artist + " " + title) : title;
            String searchUrl = QQ_SEARCH_URL + URLEncoder.encode(query, StandardCharsets.UTF_8.name());

            Request searchReq = new Request.Builder()
                    .url(searchUrl)
                    .addHeader("Referer", "https://y.qq.com")
                    .get()
                    .build();

            String bestSongMid = null;
            int bestScore = -1;

            try (Response response = client().newCall(searchReq).execute()) {
                if (response.isSuccessful() && response.body() != null) {
                    String body = response.body().string().trim();
                    if (body.startsWith("callback(") && body.endsWith(")")) {
                        body = body.substring(9, body.length() - 1);
                    }
                    JSONObject root = new JSONObject(body);
                    JSONObject data = root.optJSONObject("data");
                    if (data != null) {
                        JSONObject song = data.optJSONObject("song");
                        if (song != null) {
                            JSONArray list = song.optJSONArray("list");
                            if (list != null) {
                                for (int i = 0; i < list.length(); i++) {
                                    JSONObject item = list.getJSONObject(i);
                                    String candTitle = item.optString("songname", "");
                                    String candArtist = "";
                                    JSONArray singerArr = item.optJSONArray("singer");
                                    if (singerArr != null && singerArr.length() > 0) {
                                        candArtist = singerArr.getJSONObject(0).optString("name", "");
                                    }
                                    String candAlbum = item.optString("albumname", "");
                                    int candDurationSec = item.optInt("interval", 0);

                                    int score = matchScore(title, artist, album, durationSec,
                                            candTitle, candArtist, candAlbum, candDurationSec);

                                    if (score > bestScore && score >= 60) {
                                        bestScore = score;
                                        bestSongMid = item.optString("songmid", null);
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (bestSongMid != null && !bestSongMid.isEmpty()) {
                String lyricUrl = QQ_LYRIC_URL + URLEncoder.encode(bestSongMid, StandardCharsets.UTF_8.name()) + "&nobase64=0";
                Request lyricReq = new Request.Builder()
                        .url(lyricUrl)
                        .addHeader("Referer", "https://y.qq.com")
                        .get()
                        .build();

                try (Response response = client().newCall(lyricReq).execute()) {
                    if (response.isSuccessful() && response.body() != null) {
                        String body = response.body().string().trim();
                        if (body.startsWith("callback(") && body.endsWith(")")) {
                            body = body.substring(9, body.length() - 1);
                        } else if (body.startsWith("MusicJsonCallback(") && body.endsWith(")")) {
                            body = body.substring(18, body.length() - 1);
                        }
                        JSONObject root = new JSONObject(body);
                        String base64Lrc = root.optString("lyric", null);
                        if (base64Lrc != null && !base64Lrc.trim().isEmpty()) {
                            byte[] decoded = android.util.Base64.decode(base64Lrc, android.util.Base64.DEFAULT);
                            String lrc = new String(decoded, StandardCharsets.UTF_8).trim();
                            if (!lrc.isEmpty() && isLyricsDurationReasonable(lrc, durationSec)) {
                                return lrc;
                            }
                        }
                    }
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "QQ Music fetch exception: " + e.getMessage());
        }
        return null;
    }

    /**
     * Checks if the lyrics string contains Enhanced LRC word-by-word timing tags like <00:12.34>.
     */
    public static boolean isWordByWordLrc(String lrc) {
        return LyricsMatching.isWordByWordLrc(lrc);
    }

    /**
     * Cleans artist name by stripping featured artists and splitters.
     */
    public static String cleanArtistName(String artist) {
        return LyricsMatching.cleanArtistName(artist);
    }

    /**
     * Fetch from LRCLIB with strict candidate validation.
     */
    private static String fetchFromLrclib(String artist, String title, String album, int durationSec) {
        String lineSyncedFallback = null;
        List<String> artistsToTry = new ArrayList<>();
        artistsToTry.add(artist);
        String cleaned = cleanArtistName(artist);
        if (!cleaned.isEmpty() && !cleaned.equalsIgnoreCase(artist)) {
            artistsToTry.add(cleaned);
        }

        for (String art : artistsToTry) {
            try {
                // 1. Try exact get
                StringBuilder urlBuilder = new StringBuilder(LRCLIB_GET_URL);
                urlBuilder.append("?artist_name=").append(URLEncoder.encode(art, StandardCharsets.UTF_8.name()));
                urlBuilder.append("&track_name=").append(URLEncoder.encode(title, StandardCharsets.UTF_8.name()));
                if (!album.isEmpty()) {
                    urlBuilder.append("&album_name=").append(URLEncoder.encode(album, StandardCharsets.UTF_8.name()));
                }
                if (durationSec > 0) {
                    urlBuilder.append("&duration=").append(durationSec);
                }

                Request request = new Request.Builder().url(urlBuilder.toString()).build();
                try (Response response = client().newCall(request).execute()) {
                    if (response.isSuccessful() && response.body() != null) {
                        JSONObject json = new JSONObject(response.body().string());
                        String candTitle = json.optString("trackName", "");
                        String candArtist = json.optString("artistName", "");
                        String candAlbum = json.optString("albumName", "");
                        int candDuration = (int) Math.round(json.optDouble("duration", 0));

                        int score = matchScore(title, artist, album, durationSec,
                                candTitle, candArtist, candAlbum, candDuration);

                        if (score >= 60) {
                            String synced = json.optString("syncedLyrics", null);
                            if (synced != null && !synced.trim().isEmpty() && isLyricsDurationReasonable(synced, durationSec)) {
                                if (isWordByWordLrc(synced)) {
                                    return synced;
                                }
                                if (lineSyncedFallback == null) {
                                    lineSyncedFallback = synced;                                    if (!tryEveryProvider) return lineSyncedFallback;
                                }
                            }
                        }
                    }
                }

                // 2. Search fallback with multi-attribute scoring
                String query = (art.isEmpty() ? title : art + " " + title);
                Request searchRequest = new Request.Builder()
                        .url(LRCLIB_SEARCH_URL + URLEncoder.encode(query, StandardCharsets.UTF_8.name()))
                        .build();

                try (Response response = client().newCall(searchRequest).execute()) {
                    if (response.isSuccessful() && response.body() != null) {
                        JSONArray array = new JSONArray(response.body().string());
                        String bestLrc = null;
                        String bestWordByWordLrc = null;
                        int bestScore = -1;
                        int bestWordByWordScore = -1;

                        for (int i = 0; i < array.length(); i++) {
                            JSONObject item = array.getJSONObject(i);
                            String synced = item.optString("syncedLyrics", null);
                            if (synced == null || synced.trim().isEmpty()) {
                                continue;
                            }

                            String candTitle = item.optString("trackName", "");
                            String candArtist = item.optString("artistName", "");
                            String candAlbum = item.optString("albumName", "");
                            int candDuration = (int) Math.round(item.optDouble("duration", 0));

                            int score = matchScore(title, artist, album, durationSec,
                                    candTitle, candArtist, candAlbum, candDuration);

                            if (score < 60 || !isLyricsDurationReasonable(synced, durationSec)) {
                                continue;
                            }
                            if (isWordByWordLrc(synced)) {
                                // Word by word always wins, so it is tracked on its own.
                                if (score > bestWordByWordScore) {
                                    bestWordByWordScore = score;
                                    bestWordByWordLrc = synced;
                                }
                            } else if (score > bestScore) {
                                bestScore = score;
                                bestLrc = synced;
                            }
                        }

                        if (bestWordByWordLrc != null) {
                            return bestWordByWordLrc;
                        }
                        if (bestLrc != null && lineSyncedFallback == null) {
                            lineSyncedFallback = bestLrc;                            if (!tryEveryProvider) return lineSyncedFallback;
                        }
                    }
                }
            } catch (Exception e) {
                Log.w(TAG, "LRCLIB error for " + art + " - " + title + ": " + e.getMessage());
            }
        }
        return lineSyncedFallback;
    }

    /**
     * Fetch from LyricsPlus mirrors with duration parameter and verification.
     *
     * The mirrors serve the same lyrics, so the first one that answers is used.
     * Which source of a group holds the word by word version is decided by
     * fetchFromLyricsPlusSources, which asks for every source on its own.
     */
    private static String fetchFromLyricsPlus(String artist, String title, String album, int durationSec, String source) {
        List<String> artistsToTry = new ArrayList<>();
        artistsToTry.add(artist);
        String cleaned = cleanArtistName(artist);
        if (!cleaned.isEmpty() && !cleaned.equalsIgnoreCase(artist)) {
            artistsToTry.add(cleaned);
        }

        boolean anyMirrorAlive = false;
        for (String art : artistsToTry) {
            for (String mirror : LYRICS_PLUS_MIRRORS) {
                try {
                    StringBuilder urlBuilder = new StringBuilder(mirror);
                    urlBuilder.append("/v2/lyrics/get?artist=").append(URLEncoder.encode(art, StandardCharsets.UTF_8.name()));
                    urlBuilder.append("&title=").append(URLEncoder.encode(title, StandardCharsets.UTF_8.name()));
                    if (!album.isEmpty()) {
                        urlBuilder.append("&album=").append(URLEncoder.encode(album, StandardCharsets.UTF_8.name()));
                    }
                    if (durationSec > 0) {
                        urlBuilder.append("&duration=").append(durationSec);
                    }
                    urlBuilder.append("&source=").append(source != null ? source : "apple,musixmatch-word");

                    Request request = new Request.Builder().url(urlBuilder.toString()).build();
                    try (Response response = client().newCall(request).execute()) {
                        if (response.isSuccessful() && response.body() != null) {
                            anyMirrorAlive = true;
                            JSONObject json = new JSONObject(response.body().string());
                            if (json.has("lyrics")) {
                                String enhancedLrc = convertLyricsPlusToEnhancedLrc(json);
                                if (enhancedLrc != null && !enhancedLrc.trim().isEmpty() && isLyricsDurationReasonable(enhancedLrc, durationSec)) {
                                    return enhancedLrc;
                                }
                            }
                        }
                        // "Not found" is an answer: only a silent or broken service earns the cooldown.
                        else if (response.code() == 404 && response.body() != null
                                && response.body().string().contains("Lyrics not found")) {
                            anyMirrorAlive = true;
                        }
                    }
                } catch (Exception e) {
                    Log.w(TAG, "LyricsPlus mirror " + mirror + " error: " + e.getMessage());
                }
            }
        }
        // A cancelled lookup (track changed) says nothing about the service.
        if (!anyMirrorAlive && !Thread.currentThread().isInterrupted()) {
            // None of the mirrors answered. The service is gone or overloaded, so
            // the group is skipped for a while instead of asking every mirror for
            // every track, which only delays the sources that still work.
            lyricsPlusDownUntil.set(System.currentTimeMillis() + LYRICS_PLUS_COOLDOWN_MS);
        }
        return null;
    }

    /**
     * Asks every source of a group on its own and keeps the word by word result.
     *
     * Asking a group such as "apple,musixmatch-word" in one request lets the
     * service pick which of the two it answers with, and a line synced variant
     * can hide the word by word one. Asking for each source separately makes
     * sure the word by word version is found whenever it exists.
     */
    private static String fetchFromLyricsPlusSources(String artist, String title, String album,
                                                      int durationSec, String... sources) {
        if (System.currentTimeMillis() < lyricsPlusDownUntil.get()) {
            return null; // The service did not answer the last time, skip it.
        }
        String lineSyncedFallback = null;
        for (String source : sources) {
            String lrc = fetchFromLyricsPlus(artist, title, album, durationSec, source);
            if (lrc == null || lrc.trim().isEmpty()) continue;
            if (isWordByWordLrc(lrc)) {
                return lrc; // Word by word always wins.
            }
            if (lineSyncedFallback == null) {
                lineSyncedFallback = lrc;                if (!tryEveryProvider) return lineSyncedFallback;
            }
        }
        return lineSyncedFallback;
    }

    /**
     * Converts WordByWord JSON structure to Enhanced LRC string format.
     */
    private static String convertLyricsPlusToEnhancedLrc(JSONObject data) {
        try {
            JSONArray lyrics = data.optJSONArray("lyrics");
            if (lyrics == null || lyrics.length() == 0) return null;

            int first = 0;
            JSONObject meta = data.optJSONObject("metadata");
            if (meta != null && meta.optString("source").startsWith("QQ")) {
                String[] texts = new String[lyrics.length()];
                for (int i = 0; i < texts.length; i++) texts[i] = lyrics.getJSONObject(i).optString("text", "");
                first = LyricsMatching.qqCreditLineCount(texts, meta.optString("artist"));
            }

            StringBuilder sb = new StringBuilder();
            for (int i = first; i < lyrics.length(); i++) {
                JSONObject line = lyrics.getJSONObject(i);
                boolean lineUsesMs = !line.has("begin") && line.has("time");
                double lineBegin = lineUsesMs ? (line.optDouble("time", 0.0) / 1000.0) : line.optDouble("begin", 0.0);
                if (!lineUsesMs && lineBegin > 1000.0) lineBegin /= 1000.0;

                JSONArray rawWords = line.optJSONArray("words");
                if (rawWords == null) {
                    rawWords = line.optJSONArray("syllabus");
                }

                sb.append("[").append(LyricsMatching.formatTimeLrc(lineBegin)).append("]");

                if (rawWords != null && rawWords.length() > 0) {
                    JSONObject firstWord = rawWords.getJSONObject(0);
                    boolean wordUsesMs = !firstWord.has("begin") && firstWord.has("time");
                    double firstWordBegin = wordUsesMs ? (firstWord.optDouble("time", 0.0) / 1000.0) : firstWord.optDouble("begin", 0.0);
                    if (!wordUsesMs && firstWordBegin > 1000.0) firstWordBegin /= 1000.0;
                    boolean hasOffsetBug = (firstWordBegin >= lineBegin + 2.0);

                    double lastWordEnd = lineBegin;
                    for (int w = 0; w < rawWords.length(); w++) {
                        JSONObject wordObj = rawWords.getJSONObject(w);
                        boolean wMs = !wordObj.has("begin") && wordObj.has("time");
                        double wordBegin;
                        double wordEnd;
                        if (wMs) {
                            double wt = wordObj.optDouble("time", 0.0);
                            double wd = wordObj.optDouble("duration", 0.0);
                            wordBegin = wt / 1000.0;
                            wordEnd = (wt + wd) / 1000.0;
                        } else {
                            wordBegin = wordObj.optDouble("begin", wordObj.optDouble("time", 0.0));
                            wordEnd = wordObj.optDouble("end", wordObj.optDouble("time", 0.0) + wordObj.optDouble("duration", 0.0));
                            if (wordBegin > 1000.0) wordBegin /= 1000.0;
                            if (wordEnd > 1000.0) wordEnd /= 1000.0;
                        }

                        if (hasOffsetBug) {
                            wordBegin = lineBegin + (wordBegin - firstWordBegin);
                            wordEnd = lineBegin + (wordEnd - firstWordBegin);
                        }
                        if (wordBegin < lineBegin) wordBegin = lineBegin;
                        if (wordEnd < wordBegin) wordEnd = wordBegin + 0.5;

                        String text = wordObj.optString("text", "");
                        sb.append("<").append(LyricsMatching.formatTimeLrc(wordBegin)).append(">").append(text);
                        lastWordEnd = wordEnd;
                    }
                    sb.append("<").append(LyricsMatching.formatTimeLrc(lastWordEnd)).append(">");
                } else {
                    sb.append(line.optString("text", ""));
                }
                sb.append("\n");
            }
            return sb.toString();
        } catch (Exception e) {
            Log.w(TAG, "Enhanced LRC convert error: " + e.getMessage());
            return null;
        }
    }

    /**
     * Search iTunes API for trackId using multi-attribute matching.
     */
    private static String searchTrackId(String title, String artist, String album, int durationSec) {
        try {
            String query = (artist != null && !artist.trim().isEmpty())
                    ? title.trim() + " " + artist.trim()
                    : title.trim();

            String encodedQuery = URLEncoder.encode(query, StandardCharsets.UTF_8.name());
            Request request = new Request.Builder()
                    .url(ITUNES_SEARCH_URL + encodedQuery)
                    .build();

            try (Response response = client().newCall(request).execute()) {
                if (!response.isSuccessful() || response.body() == null) {
                    return null;
                }

                String responseData = response.body().string();
                JSONObject root = new JSONObject(responseData);
                JSONArray results = root.optJSONArray("results");
                if (results != null && results.length() > 0) {
                    String bestTrackId = null;
                    int bestScore = -1;

                    for (int i = 0; i < results.length(); i++) {
                        JSONObject item = results.getJSONObject(i);
                        String candTitle = item.optString("trackName", "");
                        String candArtist = item.optString("artistName", "");
                        String candAlbum = item.optString("collectionName", "");
                        int candDurationSec = (int) (item.optLong("trackTimeMillis", 0) / 1000);

                        int score = matchScore(title, artist, album, durationSec,
                                candTitle, candArtist, candAlbum, candDurationSec);

                        if (score > bestScore && score >= 60) {
                            bestScore = score;
                            bestTrackId = item.optString("trackId", null);
                        }
                    }

                    if (bestTrackId != null) {
                        return bestTrackId;
                    }
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "iTunes search failed: " + e.getMessage());
        }
        return null;
    }

    /**
     * Retrieve lyrics from paxsenix Apple Music TTML proxy with duration sanity check.
     */
    private static String fetchPaxsenixAppleLyrics(String trackId, int durationSec) {
        try {
            Request request = new Request.Builder()
                    .url(PAXSENIX_TTML_URL + trackId)
                    .build();

            try (Response response = client().newCall(request).execute()) {
                if (!response.isSuccessful() || response.body() == null) {
                    return null;
                }

                String responseData = response.body().string();
                JSONObject root = new JSONObject(responseData);
                String ttml = root.optString("ttmlContent", "");
                if (ttml.isEmpty()) {
                    ttml = root.optString("content", "");
                }
                if (!ttml.isEmpty()) {
                    String lrc = convertTtmlToLrc(ttml);
                    if (lrc != null && isLyricsDurationReasonable(lrc, durationSec)) {
                        return lrc;
                    }
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "Paxsenix TTML fetch error for trackId " + trackId + ": " + e.getMessage());
        }
        return null;
    }

    /**
     * Converts TTML content into LRC / ELRC.
     */
    private static String convertTtmlToLrc(String ttmlContent) {
        try {
            TtmlLyricsParser.TtmlNode node = TtmlLyricsParser.parse(ttmlContent);
            if (node == null || node.lines.isEmpty()) {
                return null;
            }

            String elrc = TtmlLyricsConverter.toElrc(node);
            if (elrc != null && !elrc.trim().isEmpty()) {
                return elrc;
            }

            return TtmlLyricsConverter.toLrc(node);
        } catch (Exception e) {
            Log.w(TAG, "Failed to parse/convert TTML: " + e.getMessage());
            return null;
        }
    }
}
