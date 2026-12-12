package xime.studio;

import android.content.Context;
import android.media.Image;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.net.Uri;
import android.os.Build;

import hlib.imaging.Editing;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

/**
 * Bakes a range of a video into a new file with it reversed, steadied (motion tracked with HLIB.Imaging.Editing and
 * the shake removed) and/or de-flickered (each frame's brightness pulled toward its neighbours'). The result is a
 * plain video, so the preview and the export play the very same pictures.
 */
public final class ClipRepair {
    public interface Progress {
        void update(float fraction);
    }

    private interface Sink {
        void frame(byte[] i420, long ptsUs) throws IOException;
    }

    private static final long TIMEOUT_US = 10_000;

    private final Context context;
    private final Uri uri;
    private MediaExtractor extractor;
    private MediaFormat format;
    private int width;
    private int height;
    private int rotation;

    private ClipRepair(Context context, Uri uri) {
        this.context = context.getApplicationContext();
        this.uri = uri;
    }

    /**
     * Writes {@code [inMs, inMs + lengthMs)} of {@code uri} to {@code out}. The sound is kept unless the clip is
     * reversed.
     */
    public static void run(Context context, Uri uri, long inMs, long lengthMs, boolean reverse, boolean stabilize,
                           boolean deflicker, File out, Progress progress) throws IOException {
        new ClipRepair(context, uri).bake(inMs * 1000, (inMs + lengthMs) * 1000, reverse, stabilize, deflicker, out,
                progress);
    }

    private void open() throws IOException {
        extractor = new MediaExtractor();
        extractor.setDataSource(context, uri, null);
        for (int i = 0; i < extractor.getTrackCount(); i++) {
            MediaFormat f = extractor.getTrackFormat(i);
            String mime = f.getString(MediaFormat.KEY_MIME);
            if (mime != null && mime.startsWith("video/")) {
                extractor.selectTrack(i);
                format = f;
                break;
            }
        }
        if (format == null) throw new IOException("No video track");
        width = format.getInteger(MediaFormat.KEY_WIDTH) & ~1;
        height = format.getInteger(MediaFormat.KEY_HEIGHT) & ~1;
        rotation = format.containsKey(MediaFormat.KEY_ROTATION) ? format.getInteger(MediaFormat.KEY_ROTATION) : 0;
    }

    private void bake(long inUs, long endUs, boolean reverse, boolean stabilize, boolean deflicker, File out,
                      Progress progress) throws IOException {
        open();
        try {
            // Sync frames inside the range, plus the one before it: each starts a group that decodes on its own.
            List<Long> groups = new ArrayList<>();
            extractor.seekTo(inUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
            groups.add(Math.max(0, extractor.getSampleTime()));
            while (extractor.getSampleTime() >= 0 && extractor.getSampleTime() < endUs) {
                if ((extractor.getSampleFlags() & MediaExtractor.SAMPLE_FLAG_SYNC) != 0
                        && extractor.getSampleTime() > groups.get(groups.size() - 1)) {
                    groups.add(extractor.getSampleTime());
                }
                if (!extractor.advance()) break;
            }
            long end = groups.get(groups.size() - 1);

            // Analysis: how bright and how displaced each frame is.
            final List<Long> times = new ArrayList<>();
            final List<Float> means = new ArrayList<>();
            final List<float[]> motions = new ArrayList<>();
            decode(groups.get(0), inUs, endUs, new Sink() {
                byte[] previous;

                @Override
                public void frame(byte[] frame, long pts) {
                    times.add(pts);
                    means.add(Editing.videoMean(frame, width, height));
                    motions.add(previous == null || !stabilize ? new float[2]
                            : Editing.videoMotion(previous, frame, width, height));
                    previous = frame.clone();
                }
            });
            if (progress != null) progress.update(0.3f);
            final int count = times.size();
            if (count == 0) throw new IOException("No frames in range");

            final float[] gain = new float[count];
            final float[][] shift = new float[count][2];
            java.util.Arrays.fill(gain, 1f);
            if (deflicker) {
                for (int i = 0; i < count; i++) {
                    float sum = 0;
                    int n = 0;
                    for (int j = Math.max(0, i - 4); j <= Math.min(count - 1, i + 4); j++, n++) sum += means.get(j);
                    float want = sum / n;
                    gain[i] = Math.min(1.4f, Math.max(0.7f, want / Math.max(1f, means.get(i))));
                }
            }
            final float zoom = stabilize ? 1.1f : 1f;
            if (stabilize) {
                float[] pathX = new float[count];
                float[] pathY = new float[count];
                float x = 0;
                float y = 0;
                for (int i = 0; i < count; i++) {
                    x += motions.get(i)[0];
                    y += motions.get(i)[1];
                    pathX[i] = x;
                    pathY[i] = y;
                }
                float limitX = width * 0.045f;
                float limitY = height * 0.045f;
                for (int i = 0; i < count; i++) {
                    float sx = 0;
                    float sy = 0;
                    int n = 0;
                    for (int j = Math.max(0, i - 10); j <= Math.min(count - 1, i + 10); j++, n++) {
                        sx += pathX[j];
                        sy += pathY[j];
                    }
                    shift[i][0] = Math.min(limitX, Math.max(-limitX, sx / n - pathX[i]));
                    shift[i][1] = Math.min(limitY, Math.max(-limitY, sy / n - pathY[i]));
                }
            }

            long span = Math.max(1, times.get(count - 1) - times.get(0));
            int fps = Math.max(1, Math.round(count * 1_000_000f / (span + span / count)));
            Output sink = new Output(out, fps);
            if (!reverse) sink.setAudio(audioFormat());
            final long first = times.get(0);
            final long last = times.get(count - 1);
            final byte[] work = new byte[width * height * 3 / 2];
            try {
                if (!reverse) {
                    final int[] at = {0};
                    decode(groups.get(0), inUs, endUs, (frame, pts) -> {
                        int i = Math.min(count - 1, at[0]++);
                        Editing.videoTransform(frame, work, width, height, shift[i][0], shift[i][1], zoom, gain[i]);
                        sink.write(work, pts - first);
                        if (progress != null && i % 8 == 0) progress.update(0.3f + 0.7f * i / count);
                    });
                } else {
                    final int[] emitted = {0};
                    File scratch = File.createTempFile("xime-reverse", ".raw", out.getParentFile());
                    try (RandomAccessFile raf = new RandomAccessFile(scratch, "rw")) {
                        int frameBytes = width * height * 3 / 2;
                        byte[] read = new byte[frameBytes];
                        for (int g = groups.size() - 1; g >= 0; g--) {
                            long from = Math.max(inUs, groups.get(g));
                            long to = g + 1 < groups.size() ? groups.get(g + 1) : endUs;
                            raf.setLength(0);
                            final int[] n = {0};
                            decode(groups.get(g), from, to, (frame, pts) -> {
                                raf.seek((long) n[0]++ * frameBytes);
                                raf.write(frame);
                            });
                            for (int k = n[0] - 1; k >= 0; k--) {
                                raf.seek((long) k * frameBytes);
                                raf.readFully(read);
                                int i = Math.max(0, Math.min(count - 1, count - 1 - emitted[0]));
                                Editing.videoTransform(read, work, width, height, shift[i][0], shift[i][1], zoom, gain[i]);
                                sink.write(work, last - times.get(i));
                                emitted[0]++;
                            }
                            if (progress != null) progress.update(0.3f + 0.7f * emitted[0] / count);
                        }
                    } finally {
                        scratch.delete();
                    }
                }
                sink.finish(reverse ? null : extractor, uri, inUs, endUs);
            } catch (IOException | RuntimeException e) {
                sink.abort();
                throw e;
            }
        } finally {
            extractor.release();
        }
    }

    private MediaFormat audioFormat() {
        MediaExtractor audio = new MediaExtractor();
        try {
            audio.setDataSource(context, uri, null);
            for (int i = 0; i < audio.getTrackCount(); i++) {
                MediaFormat f = audio.getTrackFormat(i);
                String mime = f.getString(MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith("audio/")) return f;
            }
        } catch (IOException ignored) {
        } finally {
            audio.release();
        }
        return null;
    }

    /** Decodes the frames with presentation time in [fromUs, toUs), starting from the sync frame at {@code syncUs}. */
    private void decode(long syncUs, long fromUs, long toUs, Sink sink) throws IOException {
        MediaCodec decoder = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME));
        try {
            MediaFormat f = new MediaFormat();
            for (String key : new String[]{MediaFormat.KEY_MIME, MediaFormat.KEY_WIDTH, MediaFormat.KEY_HEIGHT}) {
                if (key.equals(MediaFormat.KEY_MIME)) f.setString(key, format.getString(key));
                else f.setInteger(key, format.getInteger(key));
            }
            for (String key : new String[]{"csd-0", "csd-1"}) {
                if (format.containsKey(key)) f.setByteBuffer(key, format.getByteBuffer(key));
            }
            f.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible);
            decoder.configure(f, null, null, 0);
            decoder.start();
            extractor.seekTo(syncUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC);
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            boolean inputDone = false;
            boolean outputDone = false;
            int idle = 0;
            while (!outputDone) {
                if (!inputDone) {
                    int in = decoder.dequeueInputBuffer(TIMEOUT_US);
                    if (in >= 0) {
                        long time = extractor.getSampleTime();
                        // B-frames can show earlier than they are stored, so read a little past the end.
                        int size = time < 0 || time >= toUs + 600_000 ? -1
                                : extractor.readSampleData(decoder.getInputBuffer(in), 0);
                        if (size < 0) {
                            decoder.queueInputBuffer(in, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            inputDone = true;
                        } else {
                            decoder.queueInputBuffer(in, 0, size, time, 0);
                            extractor.advance();
                        }
                    }
                }
                int index = decoder.dequeueOutputBuffer(info, TIMEOUT_US);
                if (index >= 0) {
                    idle = 0;
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outputDone = true;
                    if (info.size > 0 && info.presentationTimeUs >= fromUs && info.presentationTimeUs < toUs) {
                        Image image = decoder.getOutputImage(index);
                        if (image != null) {
                            sink.frame(pack(image), info.presentationTimeUs);
                            image.close();
                        }
                    }
                    decoder.releaseOutputBuffer(index, false);
                } else if (++idle > 1500) {
                    throw new IOException("The video decoder stalled");
                }
            }
        } finally {
            try {
                decoder.stop();
            } catch (RuntimeException ignored) {
            }
            decoder.release();
        }
    }

    /** Copies a decoded image into one packed I420 array, cropped to the even picture size. */
    private byte[] pack(Image image) {
        byte[] out = new byte[width * height * 3 / 2];
        int at = 0;
        Image.Plane[] planes = image.getPlanes();
        for (int p = 0; p < 3; p++) {
            int w = p == 0 ? width : width / 2;
            int h = p == 0 ? height : height / 2;
            ByteBuffer buffer = planes[p].getBuffer();
            int row = planes[p].getRowStride();
            int pixel = planes[p].getPixelStride();
            for (int y = 0; y < h; y++) {
                int base = y * row;
                if (pixel == 1) {
                    buffer.position(base);
                    buffer.get(out, at, w);
                    at += w;
                } else {
                    for (int x = 0; x < w; x++) out[at++] = buffer.get(base + x * pixel);
                }
            }
        }
        return out;
    }

    /** The encoder and muxer of the baked file. */
    private final class Output {
        private final File file;
        private final MediaCodec encoder;
        private final MediaMuxer muxer;
        private final MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        private int track = -1;
        private boolean started;
        private final long frameUs;

        Output(File file, int fps) throws IOException {
            this.file = file;
            frameUs = 1_000_000L / fps;
            MediaFormat f = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height);
            f.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible);
            f.setInteger(MediaFormat.KEY_BIT_RATE, Math.max(4_000_000, width * height * 6));
            f.setInteger(MediaFormat.KEY_FRAME_RATE, fps);
            f.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);
            encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC);
            encoder.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            encoder.start();
            muxer = new MediaMuxer(file.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            muxer.setOrientationHint(rotation);
        }

        void write(byte[] i420, long ptsUs) throws IOException {
            int in;
            while ((in = encoder.dequeueInputBuffer(TIMEOUT_US)) < 0) drain(false);
            Image image = encoder.getInputImage(in);
            int at = 0;
            Image.Plane[] planes = image.getPlanes();
            for (int p = 0; p < 3; p++) {
                int w = p == 0 ? width : width / 2;
                int h = p == 0 ? height : height / 2;
                ByteBuffer buffer = planes[p].getBuffer();
                int row = planes[p].getRowStride();
                int pixel = planes[p].getPixelStride();
                for (int y = 0; y < h; y++) {
                    int base = y * row;
                    if (pixel == 1) {
                        buffer.position(base);
                        buffer.put(i420, at, w);
                        at += w;
                    } else {
                        for (int x = 0; x < w; x++) buffer.put(base + x * pixel, i420[at++]);
                    }
                }
            }
            image.close();
            encoder.queueInputBuffer(in, 0, width * height * 3 / 2, Math.max(0, ptsUs), 0);
            drain(false);
        }

        private void drain(boolean end) throws IOException {
            while (true) {
                int index = encoder.dequeueOutputBuffer(info, end ? TIMEOUT_US : 0);
                if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    track = muxer.addTrack(encoder.getOutputFormat());
                    started = true;
                    audioTrack = pendingAudio();
                    muxer.start();
                } else if (index >= 0) {
                    ByteBuffer data = encoder.getOutputBuffer(index);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) info.size = 0;
                    if (info.size > 0 && started) muxer.writeSampleData(track, data, info);
                    encoder.releaseOutputBuffer(index, false);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) return;
                } else if (!end) {
                    return;
                } else if (index == MediaCodec.INFO_TRY_AGAIN_LATER && ++stall > 1500) {
                    throw new IOException("The video encoder stalled");
                }
            }
        }

        private int stall;
        private int audioTrack = -1;
        private MediaFormat audioFormat;

        /** Registers the source's sound before the muxer starts, so it can be copied once the picture is done. */
        private int pendingAudio() {
            return audioFormat == null ? -1 : muxer.addTrack(audioFormat);
        }

        void setAudio(MediaFormat f) {
            audioFormat = f;
        }

        void finish(MediaExtractor unused, Uri source, long inUs, long endUs) throws IOException {
            int in;
            while ((in = encoder.dequeueInputBuffer(TIMEOUT_US)) < 0) drain(false);
            encoder.queueInputBuffer(in, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
            drain(true);
            encoder.stop();
            encoder.release();
            if (audioTrack >= 0 && started) copyAudio(source, inUs, endUs);
            muxer.stop();
            muxer.release();
        }

        private void copyAudio(Uri source, long inUs, long endUs) throws IOException {
            MediaExtractor audio = new MediaExtractor();
            try {
                audio.setDataSource(context, source, null);
                for (int i = 0; i < audio.getTrackCount(); i++) {
                    String mime = audio.getTrackFormat(i).getString(MediaFormat.KEY_MIME);
                    if (mime != null && mime.startsWith("audio/")) {
                        audio.selectTrack(i);
                        break;
                    }
                }
                audio.seekTo(inUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
                ByteBuffer buffer = ByteBuffer.allocate(1 << 18);
                MediaCodec.BufferInfo bi = new MediaCodec.BufferInfo();
                while (true) {
                    long time = audio.getSampleTime();
                    if (time < 0 || time >= endUs) break;
                    int size = audio.readSampleData(buffer, 0);
                    if (size < 0) break;
                    if (time >= inUs) {
                        bi.set(0, size, time - inUs, audio.getSampleFlags());
                        muxer.writeSampleData(audioTrack, buffer, bi);
                    }
                    audio.advance();
                }
            } finally {
                audio.release();
            }
        }

        void abort() {
            try {
                encoder.stop();
            } catch (RuntimeException ignored) {
            }
            encoder.release();
            try {
                if (started) muxer.stop();
            } catch (RuntimeException ignored) {
            }
            muxer.release();
            file.delete();
        }
    }
}
