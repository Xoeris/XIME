package xime.media.music;

import android.content.Context;
import android.media.AudioManager;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.os.ParcelFileDescriptor;
import android.net.Uri;
import android.util.Log;

import android.media.audiofx.Visualizer;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.ShortBuffer;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import xime.media.equalizer.EqualizerAcousticSpace;
import xime.media.equalizer.EqualizerBassDrive;
import xime.media.equalizer.EqualizerEchoSpace;
import xime.media.equalizer.EqualizerResonance;
import xime.media.equalizer.EqualizerSpatializer;
import xime.media.equalizer.EqualizerVolumeBoost;
import xime.media.equalizer.Equalizer;
import xime.media.Media;
import xime.media.Metadata;
import xime.media.Playlist;
import xime.media.Queue;
import xime.media.Signal;
import xime.media.spectrum.Spectrum;

public class Music implements Media {
    private static final String TAG = "XIME-Music";

    public enum PlaybackState { 
        IDLE, BUFFERING, READY, PLAYING, PAUSED, ENDED, ERROR;
        public static final PlaybackState COMPLETED = ENDED;
    }

    private static final int FADE_MS = 600;
    private static final int BLOCK_FRAMES = 1024;
    private static final long PRELOAD_MS = 10_000;

    private final Context context;
    private final Signal<PlaybackState> stateSignal = new Signal<>();
    private final Signal<Progress> progressSignal = new Signal<>();
    private final Signal<Metadata> metadataSignal = new Signal<>();
    private final Signal<Void> preloadNextSignal = new Signal<>();

    private final Queue queue = new Queue();
    private volatile PlaybackState currentState = PlaybackState.IDLE;

    // Decoding, mixing, fades and effects are XIME's C++ engine. This class feeds its output to an AudioTrack.
    private final NativePlayer player = new NativePlayer();
    private final Map<Long, Track> tracks = new ConcurrentHashMap<>();
    private long lastId = 0;
    private volatile Track current;
    private volatile Track next;

    private static final class Track {
        final long id;
        final String source;
        volatile Metadata metadata;

        Track(long id, String source, Metadata metadata) {
            this.id = id;
            this.source = source;
            this.metadata = metadata;
        }
    }

    private volatile AudioTrack audioTrack;
    private Visualizer visualizer;
    private volatile int activeSampleRate;
    private volatile long writtenFrames = 0; // since the playback head was at headAnchor
    private volatile long headAnchor = 0;

    private final ExecutorService preparationExecutor = Executors.newSingleThreadExecutor();
    private volatile Thread outputThread;
    private volatile boolean outputRunning = false;
    private volatile boolean flushOutput = false;
    private volatile boolean pauseRequested = false; // true while a pause is still fading out
    private volatile boolean switching = false;      // fading the old track out for a new one
    private volatile boolean isReleased = false;
    private final Object wake = new Object();
    private volatile boolean remoteMuted = false;
    private volatile long pendingSeekMs = -1; // asked for while nothing was loaded

    private volatile int crossfadeDurationMs = 0;
    private volatile boolean normalizationEnabled = true;
    private volatile float targetLoudness = 0.8f; // Target amplitude [0..1]

    private final float[] spectrumBuffer = new float[64];
    private AudioManager audioManager;

    public static class Progress {
        public final long position;
        public final long duration;
        public Progress(long position, long duration) {
            this.position = position;
            this.duration = duration;
        }
    }

    public Music(Context context) {
        Context appCtx = context.getApplicationContext();
        this.context = (appCtx != null) ? appCtx : context;
        this.audioManager = (AudioManager) this.context.getSystemService(Context.AUDIO_SERVICE);
        player.setFades(FADE_MS, 0);
    }

    public boolean isRemoteMuted() {
        return remoteMuted;
    }

    public void setRemoteMuted(boolean muted) {
        this.remoteMuted = muted;
        AudioTrack track = this.audioTrack;
        if (track != null) {
            try {
                track.setVolume(muted ? 0f : 1f);
            } catch (Exception ignored) {}
        }
    }

    /** The position of what is being heard now. */
    public long getPrecisePositionMs() {
        long pending = pendingSeekMs;
        if (pending >= 0) return pending;
        if (current == null) return 0;
        return audiblePosition(player.snapshot(new NativePlayer.State()));
    }

    // The engine is ahead of the speaker by whatever the AudioTrack still holds.
    private long audiblePosition(NativePlayer.State state) {
        AudioTrack track = audioTrack;
        int rate = activeSampleRate;
        if (track == null || rate <= 0 || flushOutput) return state.positionMs();
        long buffered = 0;
        try {
            buffered = Math.max(0, writtenFrames - playedFrames(track));
        } catch (Exception ignored) {}
        return Math.max(0, state.positionMs() - buffered * 1000 / rate);
    }

    private long playedFrames(AudioTrack track) {
        return ((track.getPlaybackHeadPosition() & 0xFFFFFFFFL) - headAnchor) & 0xFFFFFFFFL;
    }

    public Queue getQueue() { return queue; }

    public Metadata getCurrentMetadata() {
        Track track = current;
        return track != null ? track.metadata : null;
    }

    public boolean isPlaying() { return currentState == PlaybackState.PLAYING && !pauseRequested; }

    public void setCrossfadeDuration(int seconds) {
        this.crossfadeDurationMs = seconds * 1000;
        player.setFades(FADE_MS, crossfadeDurationMs);
    }

    public void setShuffleEnabled(boolean enabled) {
        queue.setShuffleEnabled(enabled);
    }

    public void setPlaylist(Playlist playlist) {
        queue.setPlaylist(playlist);
    }

    public void setPlaylist(List<Metadata> items) {
        queue.setPlaylist(items);
    }

    public void setNormalizationEnabled(boolean enabled) {
        this.normalizationEnabled = enabled;
        applyEffects();
    }

    public void setTargetLoudness(float loudness) {
        this.targetLoudness = Math.max(0.0f, Math.min(2.0f, loudness));
        applyEffects();
    }

    private void applyEffects() {
        EqualizerResonance resonance = EqualizerResonance.getInstance(context);
        player.setEffects(normalizationEnabled, targetLoudness, resonance.isEnabled(), resonance.getLevel());
    }

    @Override
    public void prepare(String dataSource) {
        prepareCurrent(dataSource, null);
    }

    // The engine opens files itself; content URIs are opened here and handed over as a descriptor.
    private String engineSource(String dataSource) throws java.io.IOException {
        if (dataSource.startsWith("content://")) {
            ParcelFileDescriptor file = context.getContentResolver().openFileDescriptor(Uri.parse(dataSource), "r");
            if (file == null) throw new java.io.IOException("Cannot open " + dataSource);
            return "fd:" + file.detachFd();
        }
        if (dataSource.startsWith("file://")) return Uri.parse(dataSource).getPath();
        return dataSource;
    }

    private boolean open(Track track, boolean asNext) {
        try {
            String source = engineSource(track.source);
            return asNext ? player.setNext(source, track.id) : player.load(source, track.id);
        } catch (Exception e) {
            Log.e(TAG, "Failed to open " + track.source, e);
            return false;
        }
    }

    private void prepareCurrent(String dataSource, Metadata metadata) {
        if (dataSource == null || isReleased) return;
        preparationExecutor.execute(() -> {
            if (currentState == PlaybackState.PLAYING) {
                switching = true;
                player.pause(); // fades out
                try { Thread.sleep(500); } catch (InterruptedException e) { return; }
            }

            stopInternal();
            switching = false;
            pauseRequested = false;
            setState(PlaybackState.BUFFERING);

            Track track = new Track(++lastId, dataSource, metadata != null ? metadata : queue.getCurrentItem());
            tracks.put(track.id, track);
            applyEffects();
            if (!open(track, false)) {
                tracks.clear();
                setState(PlaybackState.ERROR);
                return;
            }
            current = track;
            long seek = pendingSeekMs;
            if (seek >= 0) {
                player.seek(seek);
                pendingSeekMs = -1;
            }
            setState(PlaybackState.READY);
            player.play();
            startOutput();
        });
    }

    public void prepareNext(String dataSource, Metadata metadata) {
        if (dataSource == null || isReleased) return;
        preparationExecutor.execute(() -> {
            if (current == null) return;
            Track queued = next;
            if (queued != null && dataSource.equals(queued.source)) {
                if (queued.metadata == null) queued.metadata = metadata;
                return;
            }
            Track track = new Track(++lastId, dataSource, metadata);
            tracks.put(track.id, track);
            if (open(track, true)) {
                next = track;
            } else {
                tracks.remove(track.id);
                player.clearNext();
                next = null;
            }
        });
    }

    private void setupAudioTrack(int sampleRate) {
        if (audioTrack != null && this.activeSampleRate == sampleRate) {
            return;
        }

        releaseVisualizer();

        if (audioTrack != null) {
            try { audioTrack.stop(); audioTrack.release(); } catch (Exception ignored) {}
        }

        this.activeSampleRate = sampleRate;

        // 4x buffer trades a little latency for underrun resistance (no millisecond
        // gaps when the UI bursts on app reopen). Position sync still uses the hardware
        // playback head, so resume accuracy is unaffected.
        int minBufferSize = AudioTrack.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT);
        if (minBufferSize <= 0) minBufferSize = 4096;

        audioTrack = new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build())
                .setAudioFormat(new AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                        .build())
                .setBufferSizeInBytes(minBufferSize * 4)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build();

        if (remoteMuted) {
            try { audioTrack.setVolume(0f); } catch (Exception ignored) {}
        }

        writtenFrames = 0;
        headAnchor = audioTrack.getPlaybackHeadPosition() & 0xFFFFFFFFL;

        setupVisualizer(audioTrack.getAudioSessionId());

        // Apply Equalizer Effects to Audio Session
        int sessionId = audioTrack.getAudioSessionId();
        Equalizer.getInstance(context).applyToSession(sessionId);
        EqualizerBassDrive.getInstance(context).applyToSession(sessionId);
        EqualizerSpatializer.getInstance(context).applyToSession(sessionId);
        EqualizerVolumeBoost.getInstance(context).applyToSession(sessionId);
        EqualizerEchoSpace.getInstance(context).applyToSession(sessionId);
        EqualizerAcousticSpace.getInstance(context).applyToSession(sessionId);
    }

    private void setupVisualizer(int sessionId) {
        try {
            visualizer = new Visualizer(sessionId);
            int captureSize = Visualizer.getCaptureSizeRange()[1];
            visualizer.setCaptureSize(captureSize);
            visualizer.setDataCaptureListener(new Visualizer.OnDataCaptureListener() {
                @Override public void onWaveFormDataCapture(Visualizer v, byte[] waveform, int samplingRate) {}

                @Override
                public void onFftDataCapture(Visualizer v, byte[] fft, int samplingRate) {
                    processFftData(fft);
                }
            }, Visualizer.getMaxCaptureRate(), false, true);
            visualizer.setEnabled(true);
        } catch (Exception e) {
            Log.e(TAG, "Failed to initialize hardware visualizer", e);
        }
    }

    private long lastVisualizerUpdate = 0;

    private void processFftData(byte[] fft) {
        if (fft == null) return;
        lastVisualizerUpdate = System.currentTimeMillis();
        int bands = 64;
        int n = fft.length / 2; // Number of complex bins (Re, Im pairs)
        float sampleRate = activeSampleRate > 0 ? activeSampleRate : 44100;

        for (int i = 0; i < bands; i++) {
            float fraction = (float) i / bands;
            float freq;

            // Musical-Weighted Frequency Distribution
            // Region 1: 0..25% -> Bass (20Hz - 250Hz)
            // Region 2: 25..50% -> Low-Mids (250Hz - 1.2kHz)
            // Region 3: 50..75% -> High-Mids (1.2kHz - 5kHz)
            // Region 4: 75..100% -> Treble (5kHz - 12kHz)

            if (fraction < 0.25f) {
                float f = fraction / 0.25f;
                freq = 20f + f * (250f - 20f);
            } else if (fraction < 0.5f) {
                float f = (fraction - 0.25f) / 0.25f;
                freq = 250f + f * (1200f - 250f);
            } else if (fraction < 0.75f) {
                float f = (fraction - 0.5f) / 0.25f;
                freq = 1200f + f * (5000f - 1200f);
            } else {
                float f = (fraction - 0.75f) / 0.25f;
                freq = 5000f + f * (12000f - 5000f);
            }

            int binIdx = (int) (freq * fft.length / sampleRate);
            if (binIdx < 1) binIdx = 1;
            if (binIdx >= n) binIdx = n - 1;
            
            // Use a small window around the target frequency for stability
            int windowSize = Math.max(1, (int)(2 * (float)i / bands));
            float max = 0;
            for (int k = binIdx; k < binIdx + windowSize && k < n; k++) {
                float r = fft[k * 2];
                float j = fft[k * 2 + 1];
                float mag = (float) Math.sqrt(r * r + j * j);
                if (mag > max) max = mag;
            }
            
            // Normalize with extreme sensitivity for highs
            // High frequencies are naturally attenuated in the FFT output
            float sensitivity = 28f;
            float magnitude = max / sensitivity;
            
            // Dynamic Treble Lift: exponentially increase gain for higher frequencies
            float trebleLift = 1.0f + (float) Math.pow(fraction, 2.0) * 8.0f;

            // Bass normalization: keep the low end from clipping the view
            if (i < 10) trebleLift *= 0.7f;

            float val = magnitude * trebleLift;

            // Compressive reaction curve
            val = (float) Math.sqrt(val);

            // Ensure visual continuity
            spectrumBuffer[i] = Math.max(0.02f, Math.min(1.0f, val));
        }
        Spectrum.getInstance().updateFromAudio(spectrumBuffer);
    }

    private void releaseVisualizer() {
        if (visualizer != null) {
            try {
                visualizer.setEnabled(false);
                visualizer.release();
            } catch (Exception ignored) {}
            visualizer = null;
        }
    }

    public void play(Metadata metadata) {
        if (metadata == null) return;

        int index = queue.getActiveQueue().indexOf(metadata);
        if (index != -1) queue.jumpTo(index);

        Track queued = next;
        // The preloaded track, asked for early: fade into it instead of starting over.
        if (queued != null && metadata.getPath().equals(queued.source) && currentState == PlaybackState.PLAYING
                && player.crossfadeToNext()) {
            metadataSignal.emit(metadata);
            return;
        }

        pendingSeekMs = -1;
        prepareCurrent(metadata.getPath(), metadata);
        metadataSignal.emit(metadata);
    }

    @Override
    public void play() {
        if (isReleased) return;
        if (currentState == PlaybackState.IDLE || currentState == PlaybackState.ERROR) {
            Metadata item = queue.getCurrentItem();
            if (item != null) prepareCurrent(item.getPath(), item);
            return;
        }
        resume();
    }

    public void resume() {
        if (isReleased || current == null) return;
        PlaybackState state = currentState;
        if (state != PlaybackState.PAUSED && state != PlaybackState.ENDED && state != PlaybackState.PLAYING) return;
        pauseRequested = false;
        player.play(); // after the end, starts the last track again
        startOutput();
    }

    @Override
    public void pause() {
        if (currentState == PlaybackState.PLAYING) {
            pauseRequested = true;
            player.pause(); // the output thread reports PAUSED once it has faded out
        }
    }

    @Override
    public void stop() {
        if (!isReleased) preparationExecutor.execute(this::stopInternal);
    }

    private void stopInternal() {
        stopOutput();
        player.stop();
        current = null;
        next = null;
        tracks.clear();
        AudioTrack track = audioTrack;
        if (track != null) {
            try {
                track.pause();
                track.flush();
                track.stop();
            } catch (Exception ignored) {}
            writtenFrames = 0;
            headAnchor = track.getPlaybackHeadPosition() & 0xFFFFFFFFL;
        }
        Spectrum.getInstance().reset();
        setState(PlaybackState.IDLE);
    }

    @Override
    public void seekTo(long positionMs) {
        long duration = 0;
        if (current != null) {
            player.seek(positionMs);
            flushOutput = true; // drop what is buffered for the old position
            duration = player.snapshot(new NativePlayer.State()).durationMs();
            synchronized (wake) { wake.notifyAll(); }
        } else {
            pendingSeekMs = positionMs;
        }
        // Emit immediately so UI and resume-state capture the seek target even while paused.
        if (duration <= 0) {
            Progress last = progressSignal.getLastEvent();
            if (last != null) duration = last.duration;
        }
        progressSignal.emit(new Progress(positionMs, duration));
    }

    /** Pending user seek target in ms, or -1 if none (used for accurate resume saves). */
    public long getPendingSeekMs() {
        return pendingSeekMs;
    }

    @Override
    public void release() {
        if (isReleased) return;
        isReleased = true;
        preparationExecutor.execute(() -> {
            stopInternal();
            releaseVisualizer();
            if (audioTrack != null) { try { audioTrack.release(); } catch (Exception ignored) {} audioTrack = null; }
            player.close();
        });
        preparationExecutor.shutdown();
        stateSignal.clear();
        progressSignal.clear();
        metadataSignal.clear();
        preloadNextSignal.clear();
    }

    private synchronized void startOutput() {
        synchronized (wake) {
            if (outputRunning) {
                setState(PlaybackState.PLAYING);
                wake.notifyAll();
                return;
            }
        }
        joinOutput();
        outputRunning = true;
        setState(PlaybackState.PLAYING);
        outputThread = new Thread(this::runOutput, "Xoeris-Audio-Pipeline");
        outputThread.setPriority(Thread.MAX_PRIORITY);
        outputThread.start();
    }

    private synchronized void stopOutput() {
        outputRunning = false;
        synchronized (wake) { wake.notifyAll(); }
        joinOutput();
    }

    private void joinOutput() {
        Thread thread = outputThread;
        if (thread == null || thread == Thread.currentThread()) return;
        boolean interrupted = false;
        while (thread.isAlive()) {
            try { thread.join(); } catch (InterruptedException e) { interrupted = true; }
        }
        if (interrupted) Thread.currentThread().interrupt();
        outputThread = null;
    }

    private void runOutput() {
        ByteBuffer buffer = ByteBuffer.allocateDirect(BLOCK_FRAMES * 4).order(ByteOrder.nativeOrder());
        NativePlayer.State state = new NativePlayer.State();
        long preloadedFor = 0;
        long lastProgress = 0;
        try {
            while (outputRunning) {
                if (flushOutput) {
                    AudioTrack track = audioTrack;
                    if (track != null) {
                        track.pause();
                        track.flush();
                        writtenFrames = 0;
                        headAnchor = track.getPlaybackHeadPosition() & 0xFFFFFFFFL;
                    }
                    flushOutput = false;
                }
                applyEffects(); // the resonance setting has no change notification

                long rendered = player.render(buffer);
                int frames = (int) rendered;
                int rate = (int) (rendered >>> 32);
                player.snapshot(state);

                Track now = current;
                if (now != null && state.id() != 0 && state.id() != now.id) {
                    Track reached = tracks.get(state.id());
                    if (reached != null) {
                        tracks.remove(now.id);
                        current = reached;
                        if (next == reached) next = null;
                        metadataSignal.emit(reached.metadata);
                        // Sync progress immediately on track change to prevent MediaSession "stuck" progress
                        progressSignal.emit(new Progress(0, state.durationMs()));
                    }
                }

                if (frames > 0) {
                    if (audioTrack == null || rate != activeSampleRate) {
                        drain(); // the previous track's last samples
                        setupAudioTrack(rate);
                    }
                    AudioTrack track = audioTrack;
                    if (track.getPlayState() != AudioTrack.PLAYSTATE_PLAYING) track.play();
                    analyzeAndPushSpectrum(buffer, frames * 4);
                    buffer.clear();
                    buffer.limit(frames * 4);
                    // Never block in write: a stop or a seek must get through while the buffer is full.
                    while (buffer.hasRemaining() && outputRunning && !flushOutput) {
                        int written = track.write(buffer, buffer.remaining(), AudioTrack.WRITE_NON_BLOCKING);
                        if (written < 0) throw new IllegalStateException("AudioTrack write failed: " + written);
                        writtenFrames += written / 4;
                        if (written == 0) Thread.sleep(5);
                    }
                    buffer.clear();

                    long time = System.currentTimeMillis();
                    if (time - lastProgress > 30) {
                        progressSignal.emit(new Progress(audiblePosition(state), state.durationMs()));
                        lastProgress = time;
                    }
                    if (state.id() != preloadedFor && state.durationMs() > 0
                            && state.durationMs() - state.positionMs() < PRELOAD_MS) {
                        preloadedFor = state.id();
                        preloadNextSignal.emit(null);
                    }
                } else if (state.state() == NativePlayer.ENDED) {
                    drain();
                    synchronized (wake) {
                        if (player.snapshot(state).state() != NativePlayer.ENDED) continue; // restarted meanwhile
                        outputRunning = false;
                        progressSignal.emit(new Progress(state.durationMs(), state.durationMs()));
                        setState(PlaybackState.ENDED);
                    }
                } else if (state.state() == NativePlayer.PAUSED) {
                    AudioTrack track = audioTrack;
                    if (track != null && track.getPlayState() == AudioTrack.PLAYSTATE_PLAYING) track.pause();
                    if (currentState == PlaybackState.PLAYING && !switching) {
                        Spectrum.getInstance().reset();
                        progressSignal.emit(new Progress(audiblePosition(state), state.durationMs()));
                        setState(PlaybackState.PAUSED);
                        // play() may have arrived between the snapshot and here.
                        if (player.snapshot(state).state() == NativePlayer.PLAYING) setState(PlaybackState.PLAYING);
                    }
                    synchronized (wake) { wake.wait(50); }
                } else {
                    Thread.sleep(5); // waiting for the decoder
                }
            }
        } catch (InterruptedException ignored) {
        } catch (Exception e) {
            Log.e(TAG, "Failure in the output loop", e);
            outputRunning = false;
            setState(PlaybackState.ERROR);
        }
    }

    // Waits for the speaker to reach the end of what has been written.
    private void drain() throws InterruptedException {
        AudioTrack track = audioTrack;
        if (track == null || track.getPlayState() != AudioTrack.PLAYSTATE_PLAYING) return;
        long left = Math.max(0, writtenFrames - playedFrames(track)) * 1000 / activeSampleRate;
        track.stop(); // in stream mode this plays out the buffer, a part-filled one included
        // stop() resets the playback head at once, so the time left is worked out before it.
        long until = System.currentTimeMillis() + Math.min(2000, left + 20);
        while (outputRunning && !flushOutput && System.currentTimeMillis() < until) {
            Thread.sleep(5);
        }
        track.flush(); // so the playback head starts from zero again
        writtenFrames = 0;
        headAnchor = track.getPlaybackHeadPosition() & 0xFFFFFFFFL;
    }

    private void analyzeAndPushSpectrum(ByteBuffer pcmData, int bytes) {
        if (bytes < 16) return;

        // Use hardware visualizer if it's active
        if (System.currentTimeMillis() - lastVisualizerUpdate < 500) {
            return;
        }

        // Software Fallback: Improved RMS-based binning
        ShortBuffer sb = pcmData.duplicate().order(ByteOrder.nativeOrder()).asShortBuffer();
        int samples = bytes / 2;
        int bands = 64;

        for (int b = 0; b < bands; b++) {
            // Log-scale mapping for software fallback
            float f1 = (float) b / bands;
            float f2 = (float) (b + 1) / bands;
            
            int start = (int) (samples * (Math.pow(10, f1) - 1) / 9.0);
            int end = (int) (samples * (Math.pow(10, f2) - 1) / 9.0);
            
            start = Math.max(0, start);
            end = Math.min(samples, end);
            if (end <= start) end = start + 1;

            float sumSq = 0;
            float maxVal = 0;
            int count = 0;
            
            for (int i = start; i < end && i < samples; i++) {
                float val = Math.abs(sb.get(i)) / 32768f;
                if (val > maxVal) maxVal = val;
                sumSq += val * val;
                count++;
            }
            
            float rms = count > 0 ? (float) Math.sqrt(sumSq / count) : 0f;
            // Weighted blend of Peak and RMS for software visualization
            float magnitude = maxVal * 0.4f + rms * 0.6f;
            
            // Apply gain curve to software fallback
            float boost = 1.0f + 0.5f * (1.0f - (float) b / bands); // Prefer lower frequencies visually
            magnitude *= boost;
            
            spectrumBuffer[b] = Math.max(0.0f, Math.min(1.0f, magnitude * 2.5f));
        }

        Spectrum.getInstance().updateFromAudio(spectrumBuffer);
    }

    public void updateMetadataSync(Metadata metadata, long position, long duration) {
        Track track = current;
        if (track != null) track.metadata = metadata;
        metadataSignal.emit(metadata);
        progressSignal.emit(new Progress(position, duration));
    }

    public void syncState(PlaybackState state) { setState(state); }
    private void setState(PlaybackState state) {
        if (this.currentState != state) {
            this.currentState = state;
            stateSignal.emit(state);
        }
    }

    public Signal<PlaybackState> getStateSignal() { return stateSignal; }
    public Signal<Progress> getProgressSignal() { return progressSignal; }
    public Signal<Metadata> getMetadataSignal() { return metadataSignal; }
    public Signal<Void> getPreloadNextSignal() { return preloadNextSignal; }
    public PlaybackState getCurrentState() { return currentState; }
}
