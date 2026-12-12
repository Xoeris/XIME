package xime.studio;

import android.annotation.SuppressLint;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.media.MediaRecorder;
import android.util.Log;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Records the microphone to an AAC .m4a file with AudioRecord, MediaCodec and MediaMuxer. The caller holds the
 * RECORD_AUDIO permission.
 */
public final class VoiceRecorder {
    private static final int RATE = 48000;

    private AudioRecord record;
    private MediaCodec encoder;
    private MediaMuxer muxer;
    private Thread thread;
    private File file;
    private volatile boolean running;
    private volatile long framesRead;
    private volatile boolean failed;

    @SuppressLint("MissingPermission")
    public void start(File output) throws IOException {
        if (running) throw new IllegalStateException("Already recording");
        file = output;
        framesRead = 0;
        failed = false;
        int min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        try {
            record = new AudioRecord(MediaRecorder.AudioSource.MIC, RATE, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, Math.max(min, 16384));
            if (record.getState() != AudioRecord.STATE_INITIALIZED) throw new IOException("Microphone is unavailable");
            MediaFormat format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, RATE, 1);
            format.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC);
            format.setInteger(MediaFormat.KEY_BIT_RATE, 128_000);
            format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384);
            encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC);
            encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            encoder.start();
            muxer = new MediaMuxer(output.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            record.startRecording();
        } catch (IOException | RuntimeException e) {
            release();
            throw e;
        }
        running = true;
        thread = new Thread(this::run, "xime-voice-recorder");
        thread.start();
    }

    public boolean isRecording() {
        return running;
    }

    /** Stops and finalizes the file. Returns its length in milliseconds, or 0 if nothing usable was recorded. */
    public long stop() {
        if (thread == null) return 0;
        running = false;
        try {
            thread.join();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        thread = null;
        long ms = framesRead * 1000 / RATE;
        release();
        if (failed || ms < 200) {
            if (!file.delete()) Log.w("VoiceRecorder", "Could not delete " + file);
            return 0;
        }
        return ms;
    }

    private void run() {
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        int trackIndex = -1;
        boolean inputDone = false;
        try {
            while (true) {
                if (!inputDone) {
                    int in = encoder.dequeueInputBuffer(10_000);
                    if (in >= 0) {
                        ByteBuffer buffer = encoder.getInputBuffer(in);
                        buffer.clear();
                        long pts = framesRead * 1_000_000L / RATE;
                        if (running) {
                            int bytes = record.read(buffer, Math.min(buffer.capacity(), 4096));
                            if (bytes < 0) throw new IllegalStateException("Microphone read failed: " + bytes);
                            framesRead += bytes / 2;
                            encoder.queueInputBuffer(in, 0, bytes, pts, 0);
                        } else {
                            encoder.queueInputBuffer(in, 0, 0, pts, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            inputDone = true;
                        }
                    }
                }
                int out = encoder.dequeueOutputBuffer(info, inputDone ? 10_000 : 0);
                if (out == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    trackIndex = muxer.addTrack(encoder.getOutputFormat());
                    muxer.start();
                } else if (out >= 0) {
                    boolean config = (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0;
                    if (!config && info.size > 0 && trackIndex >= 0) {
                        muxer.writeSampleData(trackIndex, encoder.getOutputBuffer(out), info);
                    }
                    encoder.releaseOutputBuffer(out, false);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break;
                }
            }
            muxer.stop();
        } catch (RuntimeException e) {
            Log.w("VoiceRecorder", "Recording failed", e);
            failed = true;
        }
    }

    private void release() {
        if (record != null) {
            if (record.getRecordingState() == AudioRecord.RECORDSTATE_RECORDING) record.stop();
            record.release();
            record = null;
        }
        if (encoder != null) {
            encoder.release();
            encoder = null;
        }
        if (muxer != null) {
            muxer.release();
            muxer = null;
        }
    }
}
