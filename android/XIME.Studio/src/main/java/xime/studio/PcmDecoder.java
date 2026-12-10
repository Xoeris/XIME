package xime.studio;

import android.content.Context;
import android.media.AudioFormat;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.net.Uri;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.ShortBuffer;

import hlib.audio.HlibAudio;

/**
 * Reads the audio track of any media file as 48 kHz stereo 16-bit PCM, starting at a source time, with MediaExtractor
 * and MediaCodec. A file without audio reads as empty.
 */
final class PcmDecoder implements AutoCloseable {
    private static final long TIMEOUT_US = 10_000;

    private final MediaExtractor extractor = new MediaExtractor();
    private final MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
    private MediaCodec codec;
    private HlibAudio.Resampler resampler;
    private final long fromUs;
    private int sampleRate;
    private int channels;
    private boolean floatPcm;
    private boolean inputDone;
    private boolean outputDone;
    private boolean positioned;

    private short[] chunk = new short[0];
    private int chunkAt;
    /** Silence still owed because the audio track starts later than the requested time. */
    private long leadingSamples;

    PcmDecoder(Context context, Uri uri, long fromMs) throws IOException {
        fromUs = fromMs * 1000;
        try {
            extractor.setDataSource(context, uri, null);
            for (int i = 0; i < extractor.getTrackCount(); i++) {
                MediaFormat format = extractor.getTrackFormat(i);
                String mime = format.getString(MediaFormat.KEY_MIME);
                if (mime == null || !mime.startsWith("audio/")) continue;
                extractor.selectTrack(i);
                extractor.seekTo(fromUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
                sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                codec = MediaCodec.createDecoderByType(mime);
                codec.configure(format, null, null, 0);
                codec.start();
                break;
            }
        } catch (IOException | RuntimeException e) {
            close();
            throw e;
        }
        if (codec == null) outputDone = true;
    }

    /** Fills {@code out[offset, offset + count)}; returns how many samples were written, fewer only at the end. */
    int read(short[] out, int offset, int count) {
        int done = 0;
        while (done < count) {
            if (leadingSamples > 0) {
                int n = (int) Math.min(leadingSamples, count - done);
                java.util.Arrays.fill(out, offset + done, offset + done + n, (short) 0);
                leadingSamples -= n;
                done += n;
                continue;
            }
            if (chunkAt < chunk.length) {
                int n = Math.min(chunk.length - chunkAt, count - done);
                System.arraycopy(chunk, chunkAt, out, offset + done, n);
                chunkAt += n;
                done += n;
                continue;
            }
            if (outputDone) break;
            decodeMore();
        }
        return done;
    }

    private void decodeMore() {
        if (!inputDone) {
            int in = codec.dequeueInputBuffer(TIMEOUT_US);
            if (in >= 0) {
                ByteBuffer buffer = codec.getInputBuffer(in);
                int size = extractor.readSampleData(buffer, 0);
                if (size < 0) {
                    codec.queueInputBuffer(in, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                    inputDone = true;
                } else {
                    codec.queueInputBuffer(in, 0, size, extractor.getSampleTime(), 0);
                    extractor.advance();
                }
            }
        }
        int out = codec.dequeueOutputBuffer(info, TIMEOUT_US);
        if (out == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
            MediaFormat format = codec.getOutputFormat();
            sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE);
            channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
            floatPcm = format.containsKey(MediaFormat.KEY_PCM_ENCODING)
                    && format.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT;
            return;
        }
        if (out < 0) return;
        if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outputDone = true;
        if (info.size > 0) accept(codec.getOutputBuffer(out));
        codec.releaseOutputBuffer(out, false);
    }

    private void accept(ByteBuffer buffer) {
        buffer.position(info.offset);
        buffer.limit(info.offset + info.size);
        short[] pcm;
        if (floatPcm) {
            FloatBuffer floats = buffer.order(ByteOrder.nativeOrder()).asFloatBuffer();
            pcm = new short[floats.remaining()];
            for (int i = 0; i < pcm.length; i++) {
                pcm[i] = (short) (Math.max(-1f, Math.min(1f, floats.get())) * 32767f);
            }
        } else {
            ShortBuffer shorts = buffer.order(ByteOrder.nativeOrder()).asShortBuffer();
            pcm = new short[shorts.remaining()];
            shorts.get(pcm);
        }

        // The seek lands on the packet before the requested time: drop what comes earlier.
        int skip = 0;
        if (!positioned) {
            long frames = pcm.length / channels;
            long endUs = info.presentationTimeUs + frames * 1_000_000L / sampleRate;
            if (endUs <= fromUs) return;
            if (info.presentationTimeUs < fromUs) {
                skip = (int) ((fromUs - info.presentationTimeUs) * sampleRate / 1_000_000L) * channels;
            } else {
                leadingSamples = (info.presentationTimeUs - fromUs) * HlibAudio.MIX_RATE / 1_000_000L
                        * HlibAudio.MIX_CHANNELS;
            }
            positioned = true;
        }
        if (skip > 0) pcm = java.util.Arrays.copyOfRange(pcm, Math.min(skip, pcm.length), pcm.length);
        if (resampler == null) resampler = new HlibAudio.Resampler(sampleRate, channels);
        chunk = resampler.process(pcm, pcm.length);
        chunkAt = 0;
    }

    @Override
    public void close() {
        if (codec != null) {
            try {
                codec.stop();
            } catch (IllegalStateException ignored) {
                // already stopped after an error
            }
            codec.release();
            codec = null;
        }
        if (resampler != null) {
            resampler.close();
            resampler = null;
        }
        extractor.release();
    }
}
