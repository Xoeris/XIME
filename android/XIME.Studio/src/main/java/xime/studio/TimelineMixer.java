package xime.studio;

import android.content.Context;
import android.util.Log;

import java.util.ArrayList;
import java.util.List;

import hlib.audio.HlibAudio;

/** Mixes the audio segments of a timeline into consecutive blocks, opening each source only while it is audible. */
final class TimelineMixer implements AutoCloseable {
    static final int BLOCK_FRAMES = 1024;
    static final int BLOCK_SAMPLES = BLOCK_FRAMES * HlibAudio.MIX_CHANNELS;

    private static final class Voice {
        final AudioSegment segment;
        final long startFrame;
        final long endFrame;
        PcmDecoder decoder;
        boolean finished;

        Voice(AudioSegment segment) {
            this.segment = segment;
            startFrame = frames(segment.startMs);
            endFrame = frames(segment.startMs + segment.durationMs);
        }
    }

    private final Context context;
    private final List<Voice> voices = new ArrayList<>();
    private final float[] bus = new float[BLOCK_SAMPLES];
    private final short[] scratch = new short[BLOCK_SAMPLES];
    private long frame;

    TimelineMixer(Context context, List<AudioSegment> segments, long fromMs) {
        this.context = context.getApplicationContext();
        frame = frames(fromMs);
        for (AudioSegment s : segments) {
            if (s.volume > 0f && s.durationMs > 0) voices.add(new Voice(s));
        }
    }

    static long frames(long ms) {
        return ms * HlibAudio.MIX_RATE / 1000;
    }

    /** Timeline position, in frames, of the next block. */
    long position() {
        return frame;
    }

    /** Writes the next {@link #BLOCK_SAMPLES} samples to {@code out}. */
    void nextBlock(short[] out) {
        java.util.Arrays.fill(bus, 0f);
        long blockEnd = frame + BLOCK_FRAMES;
        for (Voice v : voices) {
            if (v.finished || v.startFrame >= blockEnd) continue;
            if (v.endFrame <= frame) {
                finish(v);
                continue;
            }
            int offset = (int) Math.max(0, v.startFrame - frame);
            int count = (int) (Math.min(blockEnd, v.endFrame) - frame) - offset;
            try {
                if (v.decoder == null) {
                    long into = Math.max(0, frame - v.startFrame) * 1000 / HlibAudio.MIX_RATE;
                    v.decoder = new PcmDecoder(context, v.segment.uri, v.segment.sourceInMs + into);
                }
                int got = v.decoder.read(scratch, 0, count * HlibAudio.MIX_CHANNELS);
                HlibAudio.mixAdd(bus, offset * HlibAudio.MIX_CHANNELS, scratch, 0, got, v.segment.volume);
            } catch (Exception e) {
                Log.w("TimelineMixer", "Skipping unreadable audio " + v.segment.uri, e);
                finish(v);
            }
        }
        HlibAudio.limit(bus, out, BLOCK_SAMPLES);
        frame = blockEnd;
    }

    private void finish(Voice v) {
        v.finished = true;
        if (v.decoder != null) {
            v.decoder.close();
            v.decoder = null;
        }
    }

    @Override
    public void close() {
        for (Voice v : voices) finish(v);
    }
}
