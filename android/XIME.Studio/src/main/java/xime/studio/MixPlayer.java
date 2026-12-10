package xime.studio;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.util.Log;

import java.util.List;

import hlib.audio.HlibAudio;

/** Preview playback of mixed audio segments from a timeline position, through an AudioTrack on its own thread. */
public final class MixPlayer {
    private final Context context;
    private Thread thread;
    private volatile boolean running;

    public MixPlayer(Context context) {
        this.context = context.getApplicationContext();
    }

    /** Starts playing at {@code fromMs}, stopping at {@code endMs}. */
    public void play(List<AudioSegment> segments, long fromMs, long endMs) {
        stop();
        if (segments.isEmpty()) return;
        List<AudioSegment> copy = new java.util.ArrayList<>(segments);
        running = true;
        thread = new Thread(() -> run(copy, fromMs, endMs), "xime-mix-player");
        thread.start();
    }

    public void stop() {
        running = false;
        if (thread != null) {
            try {
                thread.join(500);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            thread = null;
        }
    }

    private void run(List<AudioSegment> segments, long fromMs, long endMs) {
        Thread self = Thread.currentThread();
        int minBytes = AudioTrack.getMinBufferSize(HlibAudio.MIX_RATE, AudioFormat.CHANNEL_OUT_STEREO,
                AudioFormat.ENCODING_PCM_16BIT);
        AudioTrack track = null;
        try (TimelineMixer mixer = new TimelineMixer(context, segments, fromMs)) {
            track = new AudioTrack.Builder()
                    .setAudioAttributes(new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build())
                    .setAudioFormat(new AudioFormat.Builder()
                            .setSampleRate(HlibAudio.MIX_RATE)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                    .setBufferSizeInBytes(Math.max(minBytes, TimelineMixer.BLOCK_SAMPLES * 4))
                    .build();
            track.play();
            short[] block = new short[TimelineMixer.BLOCK_SAMPLES];
            long end = TimelineMixer.frames(endMs);
            while (running && thread == self && mixer.position() < end) {
                mixer.nextBlock(block);
                track.write(block, 0, block.length);
            }
        } catch (RuntimeException e) {
            Log.w("MixPlayer", "Preview audio stopped", e);
        } finally {
            if (track != null) {
                track.pause();
                track.flush();
                track.release();
            }
        }
    }
}
