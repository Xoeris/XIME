package xime.media;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/**
 * The playback queue. The logic is XIME's shared C++ queue (native/media); this class keeps the tracks, mirrors the
 * playing order and emits {@link #getQueueSignal()}. Like before, use it from one thread.
 */
public class Queue {
    public enum RepeatMode { NONE, ONE, ALL }

    static {
        System.loadLibrary("xime_media_jni");
    }

    private static final int CURRENT = 0, NEXT = 1, PREVIOUS = 2, PEEK_NEXT = 3, PEEK_PREVIOUS = 4;

    // The native queue works on ids; 0 stands for a null track.
    private Map<Metadata, Long> ids = new IdentityHashMap<>();
    private Map<Long, Metadata> tracks = new HashMap<>();
    private long lastId = 0;
    private final List<Metadata> activeQueue = new ArrayList<>(); // mirrors the native playing order
    private final long handle;

    private boolean shuffleEnabled = false;
    private RepeatMode repeatMode = RepeatMode.NONE;

    private String playlistName = "Queue";

    private final Signal<Void> queueSignal = new Signal<>();

    public Queue() {
        this(new java.util.Random().nextLong());
    }

    /** A fixed seed makes shuffles reproducible, for tests. */
    Queue(long shuffleSeed) {
        handle = nativeCreate(shuffleSeed);
        if (handle == 0) throw new OutOfMemoryError("native queue");
    }

    @Override
    @SuppressWarnings("deprecation") // java.lang.ref.Cleaner needs API 33
    protected void finalize() throws Throwable {
        try {
            nativeDestroy(handle);
        } finally {
            super.finalize();
        }
    }

    public Signal<Void> getQueueSignal() {
        return queueSignal;
    }

    public void setPlaylist(List<Metadata> list) {
        setPlaylist(list, "Queue");
    }

    public void setPlaylist(List<Metadata> list, String name) {
        this.playlistName = (name != null ? name : "Queue");
        int size = list != null ? list.size() : 0;
        long[] order = new long[size];
        Map<Metadata, Long> newIds = new IdentityHashMap<>();
        Map<Long, Metadata> newTracks = new HashMap<>();
        for (int i = 0; i < size; i++) {
            Metadata track = list.get(i);
            if (track == null) continue;
            Long id = newIds.get(track);
            if (id == null) {
                id = ids.get(track); // a track keeps its id, so the current one is found again
                if (id == null) id = ++lastId;
                newIds.put(track, id);
                newTracks.put(id, track);
            }
            order[i] = id;
        }
        tracks = newTracks;
        ids = newIds;
        check(nativeSetItems(handle, order));
        mirror();
        queueSignal.emit(null);
    }

    public void setPlaylist(Playlist playlist) {
        if (playlist != null) {
            setPlaylist(playlist.getItems(), playlist.getName());
        }
    }

    public String getPlaylistName() {
        return playlistName;
    }

    public int getCurrentIndex() {
        return nativeCurrentIndex(handle);
    }

    public void setShuffle(boolean enabled) {
        this.shuffleEnabled = enabled;
        check(nativeSetShuffle(handle, enabled, true));
        mirror();
        queueSignal.emit(null);
    }

    public void setShuffleEnabled(boolean enabled) {
        setShuffle(enabled);
    }

    // Silent setters for per-context switches – avoid reshuffling old list before playlist replacement
    public void setShuffleEnabledSilently(boolean enabled) {
        this.shuffleEnabled = enabled;
        check(nativeSetShuffle(handle, enabled, false));
    }

    public void setRepeatModeSilently(RepeatMode mode) {
        this.repeatMode = mode;
        nativeSetRepeat(handle, mode != null ? mode.ordinal() : RepeatMode.NONE.ordinal());
    }

    public boolean isShuffleEnabled() { return shuffleEnabled; }

    public void setRepeatMode(RepeatMode mode) {
        setRepeatModeSilently(mode);
        queueSignal.emit(null);
    }

    public RepeatMode getRepeatMode() {
        return repeatMode;
    }

    public void jumpTo(int index) {
        nativeJumpTo(handle, index);
    }

    public Metadata peekNext() {
        return track(PEEK_NEXT);
    }

    /** Returns the item before the current one without changing the queue position. */
    public Metadata peekPrevious() {
        return track(PEEK_PREVIOUS);
    }

    public Metadata next() {
        return track(NEXT);
    }

    public Metadata previous() {
        return track(PREVIOUS);
    }

    public Metadata getCurrentItem() {
        return track(CURRENT);
    }

    public List<Metadata> getActiveQueue() {
        return Collections.unmodifiableList(activeQueue);
    }

    public void remove(int position) {
        if (nativeRemove(handle, position)) {
            activeQueue.remove(position);
            queueSignal.emit(null);
        }
    }

    public void move(int from, int to) {
        if (nativeMove(handle, from, to)) {
            activeQueue.add(to, activeQueue.remove(from));
            queueSignal.emit(null);
        }
    }

    private Metadata track(int operation) {
        long id = nativeItem(handle, operation);
        return id == 0 ? null : tracks.get(id);
    }

    private void mirror() {
        long[] order = nativeItems(handle);
        if (order == null) throw new OutOfMemoryError("native queue");
        activeQueue.clear();
        for (long id : order) activeQueue.add(id == 0 ? null : tracks.get(id));
    }

    private static void check(int status) {
        if (status != 0) throw new IllegalStateException("native queue failed with status " + status);
    }

    private native long nativeCreate(long seed);
    private native void nativeDestroy(long handle);
    private native int nativeSetItems(long handle, long[] ids);
    private native int nativeSetShuffle(long handle, boolean enabled, boolean reorder);
    private native void nativeSetRepeat(long handle, int mode);
    private native void nativeJumpTo(long handle, int index);
    private native int nativeCurrentIndex(long handle);
    private native long nativeItem(long handle, int operation);
    private native boolean nativeRemove(long handle, int position);
    private native boolean nativeMove(long handle, int from, int to);
    private native long[] nativeItems(long handle);
}
