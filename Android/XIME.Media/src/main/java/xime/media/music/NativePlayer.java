package xime.media.music;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.locks.ReadWriteLock;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/**
 * XIME's C++ playback engine (native/media). It decodes on its own thread; {@link Music} pulls the audio with
 * {@link #render} from one thread. Calls after {@link #close} do nothing.
 */
final class NativePlayer {
    static final int IDLE = 0, PAUSED = 1, PLAYING = 2, ENDED = 3;
    private static final int PLAY = 0, PAUSE = 1, STOP = 2, CLEAR_NEXT = 3;

    static {
        System.loadLibrary("xime_media_jni");
    }

    static final class State {
        private final long[] values = new long[5];
        int state() { return (int) values[0]; }
        long id() { return values[1]; }
        long positionMs() { return values[2]; }
        long durationMs() { return values[3]; }
        long underruns() { return values[4]; }
    }

    // Any call may run beside any other (the engine is thread safe); only close() needs them all out of the way.
    // Opening a file can take a while, so it must not hold up snapshot() on the audio thread.
    private final ReadWriteLock lock = new ReentrantReadWriteLock();
    private volatile long handle = nativeCreate();

    NativePlayer() {
        if (handle == 0) throw new IllegalStateException("The playback engine could not start");
    }

    private interface Call {
        boolean on(long handle);
    }

    private boolean call(Call call) {
        lock.readLock().lock();
        try {
            long current = handle;
            return current != 0 && call.on(current);
        } finally {
            lock.readLock().unlock();
        }
    }

    /** A path, "fd:n" (the engine takes the descriptor over) or a URL. False if it cannot be decoded. */
    boolean load(String source, long id) {
        return call(h -> nativeOpen(h, source.getBytes(StandardCharsets.UTF_8), id, false));
    }

    boolean setNext(String source, long id) {
        return call(h -> nativeOpen(h, source.getBytes(StandardCharsets.UTF_8), id, true));
    }

    void play() { command(PLAY); }
    void pause() { command(PAUSE); }
    void stop() { command(STOP); }
    void clearNext() { command(CLEAR_NEXT); }

    private void command(int command) {
        call(h -> { nativeCommand(h, command); return true; });
    }

    void seek(long ms) {
        call(h -> { nativeSeek(h, ms); return true; });
    }

    void setFades(long fadeMs, long crossfadeMs) {
        call(h -> { nativeFade(h, fadeMs, crossfadeMs); return true; });
    }

    boolean crossfadeToNext() {
        return call(NativePlayer::nativeCrossfadeToNext);
    }

    void setEffects(boolean normalize, float target, boolean resonance, int level) {
        call(h -> { nativeEffects(h, normalize, target, resonance, level); return true; });
    }

    State snapshot(State into) {
        call(h -> { nativeSnapshot(h, into.values); return true; });
        return into;
    }

    /**
     * 16-bit stereo into a direct buffer: the sample rate in the high half, the number of frames in the low. Stop the
     * thread that calls this before close().
     */
    long render(ByteBuffer into) {
        long current = handle;
        return current != 0 ? nativeRender(current, into) : 0;
    }

    void close() {
        lock.writeLock().lock();
        try {
            long current = handle;
            handle = 0;
            if (current != 0) nativeDestroy(current);
        } finally {
            lock.writeLock().unlock();
        }
    }

    private static native long nativeCreate();
    private static native void nativeDestroy(long handle);
    private static native boolean nativeOpen(long handle, byte[] source, long id, boolean next);
    private static native void nativeCommand(long handle, int command);
    private static native void nativeSeek(long handle, long ms);
    private static native void nativeFade(long handle, long fadeMs, long crossfadeMs);
    private static native boolean nativeCrossfadeToNext(long handle);
    private static native void nativeEffects(long handle, boolean normalize, float target, boolean resonance, int level);
    private static native void nativeSnapshot(long handle, long[] out);
    private static native long nativeRender(long handle, ByteBuffer into);
}
