package xime.media;

import android.content.Context;
import android.graphics.Movie;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Surface;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** One file session for MPW. Source changes never change the view's presentation state. */
public final class MediaFilePlaybackSession implements PlaybackSession {
    public enum Kind { AUDIO, VIDEO, GIF }
    private static MediaFilePlaybackSession instance;
    public static synchronized MediaFilePlaybackSession get(Context context) {
        if (instance == null) instance = new MediaFilePlaybackSession(context.getApplicationContext());
        return instance;
    }

    private final Context context;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService decoder = Executors.newSingleThreadExecutor();
    private final Set<PlaybackSessionListener> listeners = new LinkedHashSet<>();
    private final List<Uri> queue = new ArrayList<>();
    private MediaPlayer player;
    private Uri uri;
    private Kind kind = Kind.AUDIO;
    private Movie movie;
    private Metadata metadata;
    private android.graphics.Bitmap artwork;
    private boolean shuffle;
    private Queue.RepeatMode repeat = Queue.RepeatMode.NONE;
    private final List<Uri> originalQueue = new ArrayList<>();
    private String title = "", error;
    private boolean prepared, playing, playWhenReady, muted;
    private float speed = 1f;
    private long gifPosition, gifStarted;
    private int generation;
    private int queueRevision;
    public int getQueueRevision() { return queueRevision; }
    private Surface surface;
    private Object surfaceOwner;
    private final AudioManager.OnAudioFocusChangeListener focusListener = change -> {
        if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) pause();
        else if (player != null && prepared) {
            float volume = muted ? 0f : (change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK ? .2f : 1f);
            player.setVolume(volume, volume);
        }
    };
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            publish();
            if (!listeners.isEmpty()) handler.postDelayed(this, 250);
        }
    };

    private MediaFilePlaybackSession(Context context) { this.context = context; }
    public boolean isActive() { return uri != null; }
    public Uri getUri() { return uri; }
    public Kind getKind() { return kind; }
    public Movie getMovie() { return movie; }
    public MediaPlayer getMediaPlayer() { return player; }
    public int getVideoWidth() { return prepared && player != null ? player.getVideoWidth() : 0; }
    public int getVideoHeight() { return prepared && player != null ? player.getVideoHeight() : 0; }

    public static boolean supports(String path) {
        return path != null && path.toLowerCase(Locale.ROOT).matches(".*\\.(mp3|m4a|aac|flac|wav|ogg|opus|wma|amr|aiff|alac|mp4|m4v|mkv|webm|avi|mov|3gp|ts|mpeg|mpg|gif)$");
    }

    public void setQueue(List<Uri> sources) {
        queueRevision++; queue.clear(); originalQueue.clear();
        if (sources != null) { queue.addAll(sources); originalQueue.addAll(sources); }
        if (shuffle) java.util.Collections.shuffle(queue);
        publish();
    }

    public void open(Uri source, String displayName, boolean autoplay) {
        if (source == null) throw new IllegalArgumentException("source cannot be null");
        generation++;
        final int request = generation;
        if (player != null) { player.release(); player = null; }
        prepared = false; playing = false; playWhenReady = autoplay;
        movie = null; metadata = null; artwork = null; gifPosition = 0; error = null; uri = source;
        title = displayName == null ? source.getLastPathSegment() : displayName;
        String mime = null;
        try { mime = context.getContentResolver().getType(source); } catch (Exception ignored) { }
        String name = (displayName == null ? source.toString() : displayName).toLowerCase(Locale.ROOT);
        kind = "image/gif".equals(mime) || name.endsWith(".gif") ? Kind.GIF
                : (mime != null && mime.startsWith("video/")) || name.matches(".*\\.(mp4|m4v|mkv|webm|avi|mov|3gp|ts|mpeg|mpg)$") ? Kind.VIDEO : Kind.AUDIO;
        if (kind != Kind.GIF) decoder.execute(() -> {
            Metadata details = null;
            android.graphics.Bitmap cover = null;
            try {
                details = Metadata.fromUri(context, source);
                if (details != null && details.getArtBytes() != null) {
                    byte[] bytes = details.getArtBytes();
                    android.graphics.BitmapFactory.Options options = new android.graphics.BitmapFactory.Options();
                    options.inSampleSize = 2;
                    cover = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options);
                }
            } catch (Exception ignored) { }
            final Metadata result = details;
            final android.graphics.Bitmap resultCover = cover;
            handler.post(() -> {
                if (request != generation) return;
                metadata = result; artwork = resultCover; publish();
            });
        });
        if (kind == Kind.GIF) {
            decoder.execute(() -> {
                Movie decoded = null;
                try (InputStream input = context.getContentResolver().openInputStream(source)) {
                    if (input != null) decoded = Movie.decodeStream(input);
                } catch (Exception ignored) { }
                final Movie result = decoded;
                handler.post(() -> {
                    if (request != generation) return;
                    movie = result; prepared = result != null;
                    if (!prepared) error = "Unable to decode GIF";
                    if (prepared && playWhenReady) play();
                    publish();
                });
            });
        } else {
            try {
                MediaPlayer media = new MediaPlayer();
                player = media;
                media.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build());
                media.setDataSource(context, source);
                if (surface != null && surface.isValid() && kind == Kind.VIDEO) media.setSurface(surface);
                media.setOnPreparedListener(ready -> {
                    if (request != generation || ready != player) return;
                    prepared = true;
                    ready.setVolume(muted ? 0 : 1, muted ? 0 : 1);
                    if (playWhenReady) play();
                    publish();
                });
                media.setOnVideoSizeChangedListener((mp, w, h) -> publish());
                media.setOnCompletionListener(done -> {
                    playing = false; playWhenReady = false;
                    int index = queue.indexOf(uri);
                    if (repeat == Queue.RepeatMode.ONE) { seekTo(0); play(); }
                    else if (index >= 0 && (index + 1 < queue.size() || repeat == Queue.RepeatMode.ALL)) next();
                    else publish();
                });
                media.setOnErrorListener((failed, what, extra) -> {
                    if (request == generation) {
                        playing = false; prepared = false; playWhenReady = false;
                        error = "Unable to play this file (" + what + ", " + extra + ")"; publish();
                    }
                    return true;
                });
                media.prepareAsync();
            } catch (Exception failure) {
                if (player != null) { player.release(); player = null; }
                error = "Unable to open this media file";
            }
        }
        publish();
    }

    public void setSurface(Object owner, Surface next) {
        surfaceOwner = owner; surface = next;
        if (player != null && kind == Kind.VIDEO) {
            try { player.setSurface(next); } catch (IllegalStateException ignored) { }
        }
    }
    public void clearSurface(Object owner) {
        if (surfaceOwner == owner) setSurface(null, null);
    }
    public void setMuted(boolean value) {
        muted = value;
        if (player != null && prepared) player.setVolume(value ? 0 : 1, value ? 0 : 1);
    }
    public void setSpeed(float value) {
        if (!(value > 0) || Float.isInfinite(value)) throw new IllegalArgumentException("Invalid playback speed");
        gifPosition = position(); gifStarted = SystemClock.uptimeMillis(); speed = value;
        if (player != null && prepared) {
            boolean resume = playing;
            try {
                player.setPlaybackParams(player.getPlaybackParams().setSpeed(value));
                if (!resume) player.pause();
            } catch (IllegalArgumentException | IllegalStateException ignored) { }
        }
        publish();
    }
    public long position() {
        if (kind == Kind.GIF) return gifPosition + (playing ? (long) ((SystemClock.uptimeMillis() - gifStarted) * speed) : 0);
        try { return prepared && player != null ? player.getCurrentPosition() : 0; }
        catch (IllegalStateException ignored) { return 0; }
    }
    private long duration() {
        if (kind == Kind.GIF) return movie == null ? 0 : Math.max(1, movie.duration());
        try { return prepared && player != null ? player.getDuration() : 0; }
        catch (IllegalStateException ignored) { return 0; }
    }
    @Override public PlaybackSnapshot getSnapshot() {
        long duration = duration(), position = position();
        if (kind == Kind.GIF && duration > 0) position %= duration;
        return new PlaybackSnapshot.Builder().setTitle(metadata != null && metadata.getTitle() != null ? metadata.getTitle() : title)
                .setArtist(error != null ? error : metadata != null && metadata.getArtist() != null ? metadata.getArtist() : kind.name())
                .setMetadata(metadata).setArtwork(artwork)
                .setPlaying(playing).setPositionMs(position).setDurationMs(duration).setPlaybackSpeed(speed).build();
    }
    private void publish() {
        PlaybackSnapshot snapshot = getSnapshot();
        for (PlaybackSessionListener listener : new ArrayList<>(listeners)) listener.onSnapshotUpdated(snapshot);
    }
    @Override public void attach() { handler.removeCallbacks(tick); handler.post(tick); }
    @Override public void detach() { if (listeners.isEmpty()) handler.removeCallbacks(tick); }
    @Override public void addListener(PlaybackSessionListener listener) { listeners.add(listener); }
    @Override public void removeListener(PlaybackSessionListener listener) { listeners.remove(listener); }
    @Override public void play() {
        playWhenReady = true;
        if (!prepared) return;
        if (kind == Kind.GIF) {
            if (!playing) gifStarted = SystemClock.uptimeMillis();
        } else if (player != null) {
            AudioManager audio = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
            if (audio != null && audio.requestAudioFocus(focusListener, AudioManager.STREAM_MUSIC,
                    AudioManager.AUDIOFOCUS_GAIN) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return;
            try { player.start(); player.setPlaybackParams(player.getPlaybackParams().setSpeed(speed)); }
            catch (IllegalArgumentException | IllegalStateException failure) { error = "Unable to start playback"; publish(); return; }
        }
        playing = true; publish();
    }
    @Override public void pause() {
        playWhenReady = false;
        if (kind == Kind.GIF) gifPosition = position();
        else if (player != null && prepared) {
            try { player.pause(); } catch (IllegalStateException ignored) { }
        }
        playing = false; publish();
    }
    public void close() {
        pause(); generation++; uri = null; movie = null; prepared = false;
        if (player != null) { player.release(); player = null; }
        AudioManager audio = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        if (audio != null) audio.abandonAudioFocus(focusListener);
        publish();
    }
    public Metadata getMetadata() {
        if (metadata != null) return metadata;
        return uri == null ? null : new Metadata.Builder().setMediaUri(uri).setPath(uri.toString()).setTitle(title).build();
    }
    public List<Metadata> getQueueMetadata() {
        List<Metadata> items = new ArrayList<>();
        for (Uri source : queue) items.add(new Metadata.Builder().setMediaUri(source)
                .setPath(source.toString()).setTitle(source.getLastPathSegment()).build());
        return items;
    }
    public void openAt(int position) {
        if (position >= 0 && position < queue.size()) open(queue.get(position), null, true);
    }
    public boolean isShuffleEnabled() { return shuffle; }
    public Queue.RepeatMode getRepeatMode() { return repeat; }
    public void toggleShuffle() {
        queueRevision++; shuffle = !shuffle;
        queue.clear(); queue.addAll(originalQueue);
        if (shuffle) java.util.Collections.shuffle(queue);
        publish();
    }
    public void cycleRepeatMode() {
        Queue.RepeatMode[] modes = Queue.RepeatMode.values();
        repeat = modes[(repeat.ordinal() + 1) % modes.length]; publish();
    }
    @Override public void next() { move(1); }
    @Override public void previous() { move(-1); }
    private void move(int direction) {
        int index = queue.indexOf(uri) + direction;
        if (!queue.isEmpty() && repeat == Queue.RepeatMode.ALL) index = (index + queue.size()) % queue.size();
        if (index >= 0 && index < queue.size()) open(queue.get(index), null, true);
    }
    @Override public void seekTo(long ms) {
        if (kind == Kind.GIF) { gifPosition = Math.max(0, ms); gifStarted = SystemClock.uptimeMillis(); }
        else if (prepared && player != null) player.seekTo((int) Math.max(0, Math.min(Integer.MAX_VALUE, ms)));
        publish();
    }
    @Override public boolean supportsSeek() { return true; }
    @Override public boolean supportsNextPrevious() { return queue.size() > 1; }
}
