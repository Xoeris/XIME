package xime.studio;

import android.content.Context;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMetadataRetriever;
import android.media.MediaMuxer;
import android.net.Uri;
import android.os.Build;
import android.os.PerformanceHintManager;
import android.os.Process;
import android.util.Log;
import android.view.Surface;

import hlib.imaging.Transition;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicBoolean;

import hlib.audio.HlibAudio;

/**
 * Renders a timeline to an H.264/AAC MP4 with MediaCodec: video segments back to back with any visual layers over
 * them, and their own sound mixed with any added audio segments. {@link #export} blocks, so call it from a worker
 * thread.
 */
public final class TimelineExporter {

    public static final class Options {
        public int width = 1920;
        public int height = 1080;
        public int frameRate = 30;
        public int videoBitRate = 12_000_000;
        public int audioBitRate = 192_000;
        /** Makes in-between frames from motion wherever the video has fewer frames than the export. */
        public boolean opticalFlow;
    }

    public interface Progress {
        /** @param fraction 0..1 */
        void onProgress(float fraction);
    }

    private static final long TIMEOUT_US = 10_000;

    private final Context context;

    public TimelineExporter(Context context) {
        this.context = context.getApplicationContext();
    }

    /**
     * Writes {@code output}. The export is as long as the video segments; audio past the end is cut off. Throws
     * {@link CancellationException} when {@code cancelled} becomes true. On any failure the file is deleted.
     */
    public void export(List<VideoSegment> video, List<VisualLayer> layers, List<AudioSegment> audio, File output,
                       Options options, Progress progress, AtomicBoolean cancelled) throws IOException {
        if (video.isEmpty()) throw new IllegalArgumentException("Nothing to export");
        long totalMs = 0;
        List<AudioSegment> sound = new ArrayList<>(audio);
        for (VideoSegment v : video) {
            AudioSegment own = new AudioSegment(v.uri, totalMs, v.sourceInMs, v.durationMs, v.volume, v.speed);
            own.voiceTool = v.voiceTool;
            sound.add(own);
            totalMs += v.durationMs;
        }

        final long lengthMs = totalMs;
        File audioFile = File.createTempFile("xime-audio", ".bin", output.getParentFile());
        File videoFile = File.createTempFile("xime-video", ".bin", output.getParentFile());
        // The sound is mixed and encoded on a CPU thread while the chip and the GPU make the picture; each is set
        // aside as packets and the two are woven into the file at the end, which only copies bytes.
        AtomicBoolean stopAudio = new AtomicBoolean();
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "xime-audio");
            t.setDaemon(true);
            return t;
        });
        java.util.concurrent.Future<MediaFormat> sound2 = pool.submit(
                () -> encodeAudio(sound, lengthMs, audioFile, options, cancelled, stopAudio));
        boolean ok = false;
        try {
            MediaFormat videoFormat;
            try {
                videoFormat = encodeVideo(video, layers, totalMs, videoFile, options, progress, cancelled);
            } finally {
                if (Thread.currentThread().isInterrupted()) stopAudio.set(true);
            }
            MediaFormat audioFormat;
            try {
                audioFormat = sound2.get();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new CancellationException("Export cancelled");
            } catch (java.util.concurrent.ExecutionException e) {
                Throwable cause = e.getCause();
                if (cause instanceof IOException) throw (IOException) cause;
                if (cause instanceof RuntimeException) throw (RuntimeException) cause;
                throw new IOException(cause);
            }
            weave(videoFile, audioFile, videoFormat, audioFormat, output);
            progress.onProgress(1f);
            ok = true;
        } finally {
            stopAudio.set(true);
            pool.shutdownNow();
            //noinspection ResultOfMethodCallIgnored
            audioFile.delete();
            //noinspection ResultOfMethodCallIgnored
            videoFile.delete();
            if (!ok) {
                //noinspection ResultOfMethodCallIgnored
                output.delete();
            }
        }
    }

    // ---- audio -----------------------------------------------------------------------------------------------------

    private MediaFormat encodeAudio(List<AudioSegment> segments, long totalMs, File into, Options options,
                                    AtomicBoolean cancelled, AtomicBoolean stop) throws IOException {
        MediaFormat format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, HlibAudio.MIX_RATE,
                HlibAudio.MIX_CHANNELS);
        format.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC);
        format.setInteger(MediaFormat.KEY_BIT_RATE, options.audioBitRate);
        format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, TimelineMixer.BLOCK_SAMPLES * 2);
        MediaCodec encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC);
        MediaFormat result = null;
        try (TimelineMixer mixer = new TimelineMixer(context, segments, 0);
             DataOutputStream out = new DataOutputStream(new BufferedOutputStream(new FileOutputStream(into)))) {
            encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            encoder.start();
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            short[] block = new short[TimelineMixer.BLOCK_SAMPLES];
            long totalFrames = TimelineMixer.frames(totalMs);
            boolean inputDone = false;
            while (true) {
                checkCancelled(cancelled);
                checkCancelled(stop);
                if (!inputDone) {
                    int in = encoder.dequeueInputBuffer(TIMEOUT_US);
                    if (in >= 0) {
                        long at = mixer.position();
                        long pts = at * 1_000_000L / HlibAudio.MIX_RATE;
                        if (at >= totalFrames) {
                            encoder.queueInputBuffer(in, 0, 0, pts, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            inputDone = true;
                        } else {
                            mixer.nextBlock(block);
                            ByteBuffer buffer = encoder.getInputBuffer(in);
                            buffer.clear();
                            buffer.order(ByteOrder.nativeOrder()).asShortBuffer().put(block);
                            encoder.queueInputBuffer(in, 0, block.length * 2, pts, 0);
                        }
                    }
                }
                int index = encoder.dequeueOutputBuffer(info, TIMEOUT_US);
                if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    result = encoder.getOutputFormat();
                } else if (index >= 0) {
                    if ((info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && info.size > 0) {
                        ByteBuffer buffer = encoder.getOutputBuffer(index);
                        byte[] data = new byte[info.size];
                        buffer.position(info.offset);
                        buffer.get(data);
                        out.writeLong(info.presentationTimeUs);
                        out.writeInt(info.flags & ~MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                        out.writeInt(data.length);
                        out.write(data);
                    }
                    encoder.releaseOutputBuffer(index, false);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break;
                }
            }
        } finally {
            encoder.release();
        }
        if (result == null) throw new IOException("The audio encoder produced no output");
        return result;
    }

    /** Writes the two tracks of packets into the file, whichever is earlier first. */
    private static void weave(File videoFile, File audioFile, MediaFormat videoFormat, MediaFormat audioFormat,
                              File output) throws IOException {
        MediaMuxer muxer = new MediaMuxer(output.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
        try (AudioPackets video = new AudioPackets(videoFile); AudioPackets audio = new AudioPackets(audioFile)) {
            int videoTrack = muxer.addTrack(videoFormat);
            int audioTrack = muxer.addTrack(audioFormat);
            muxer.start();
            while (video.next != null || audio.next != null) {
                if (audio.next == null || (video.next != null && video.info.presentationTimeUs <= audio.info.presentationTimeUs)) {
                    video.writeUpTo(Long.MAX_VALUE, muxer, videoTrack, 1);
                } else {
                    audio.writeUpTo(Long.MAX_VALUE, muxer, audioTrack, 1);
                }
            }
            muxer.stop();
        } finally {
            muxer.release();
        }
    }

    /** Feeds the set-aside AAC packets to the muxer in step with the video. */
    private static final class AudioPackets implements AutoCloseable {
        private final DataInputStream in;
        private final MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        private byte[] next;

        AudioPackets(File file) throws IOException {
            in = new DataInputStream(new BufferedInputStream(new FileInputStream(file)));
            advance();
        }

        private void advance() throws IOException {
            if (in.available() <= 0) {
                next = null;
                return;
            }
            long pts = in.readLong();
            int flags = in.readInt();
            byte[] data = new byte[in.readInt()];
            in.readFully(data);
            info.set(0, data.length, pts, flags);
            next = data;
        }

        void writeUpTo(long timeUs, MediaMuxer muxer, int track, int most) throws IOException {
            for (int i = 0; i < most && next != null && info.presentationTimeUs <= timeUs; i++) {
                muxer.writeSampleData(track, ByteBuffer.wrap(next), info);
                advance();
            }
        }

        @Override
        public void close() throws IOException {
            in.close();
        }
    }

    // ---- video -----------------------------------------------------------------------------------------------------

    private static final class Output {
        MediaCodec encoder;
        DataOutputStream packets;
        MediaFormat format;
        final MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();

        /** Moves whatever the encoder has finished into the file; with {@code toEnd}, waits for its last frame. */
        void drain(boolean toEnd, AtomicBoolean cancelled) throws IOException {
            int idle = 0;
            while (true) {
                int index = encoder.dequeueOutputBuffer(info, toEnd ? TIMEOUT_US : 0);
                if (index == MediaCodec.INFO_TRY_AGAIN_LATER) {
                    if (!toEnd) return;
                    checkCancelled(cancelled);
                    if (++idle > 500) throw new IOException("The video encoder did not finish");
                    continue;
                }
                idle = 0;
                if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    format = encoder.getOutputFormat();
                } else if (index >= 0) {
                    if ((info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && info.size > 0) {
                        ByteBuffer buffer = encoder.getOutputBuffer(index);
                        byte[] data = new byte[info.size];
                        buffer.position(info.offset);
                        buffer.get(data);
                        packets.writeLong(info.presentationTimeUs);
                        packets.writeInt(info.flags & ~MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                        packets.writeInt(data.length);
                        packets.write(data);
                    }
                    encoder.releaseOutputBuffer(index, false);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) return;
                }
            }
        }
    }

    /**
     * The best this phone's H.264 encoder offers: High profile and a variable bitrate, so hard scenes get more of it.
     * Refuses a picture the encoder cannot make, and caps the bitrate at what it can write.
     */
    private static void preferQuality(MediaCodec encoder, MediaFormat format, Options o) throws IOException {
        MediaCodecInfo.CodecCapabilities can =
                encoder.getCodecInfo().getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC);
        MediaCodecInfo.VideoCapabilities video = can.getVideoCapabilities();
        if (!video.isSizeSupported(o.width, o.height)) {
            throw new IOException("This phone cannot encode " + o.width + " × " + o.height
                    + ". Choose a lower resolution.");
        }
        format.setInteger(MediaFormat.KEY_BIT_RATE, video.getBitrateRange().clamp(o.videoBitRate));
        runFlat(format);
        MediaCodecInfo.CodecProfileLevel best = null;
        for (MediaCodecInfo.CodecProfileLevel each : can.profileLevels) {
            if (each.profile == MediaCodecInfo.CodecProfileLevel.AVCProfileHigh
                    && (best == null || each.level > best.level)) best = each;
        }
        if (best != null) {
            format.setInteger(MediaFormat.KEY_PROFILE, best.profile);
            format.setInteger(MediaFormat.KEY_LEVEL, best.level);
        }
        MediaCodecInfo.EncoderCapabilities control = can.getEncoderCapabilities();
        if (control.isBitrateModeSupported(MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR)) {
            format.setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR);
        }
    }

    /** Encodes the picture into {@code packets} and returns the format its file needs. */
    private MediaFormat encodeVideo(List<VideoSegment> segments, List<VisualLayer> layers, long totalMs, File packets,
                                    Options o, Progress progress, AtomicBoolean cancelled) throws IOException {
        MediaFormat format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, o.width, o.height);
        format.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
        format.setInteger(MediaFormat.KEY_BIT_RATE, o.videoBitRate);
        format.setInteger(MediaFormat.KEY_FRAME_RATE, o.frameRate);
        format.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);
        format.setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT709);
        format.setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED);
        format.setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_SDR_VIDEO);

        Output out = new Output();
        Boost boost = new Boost();
        long startedNs = System.nanoTime();
        Surface input = null;
        FrameRenderer renderer = null;
        // Decoders of the video layers on screen right now.
        Map<VisualLayer, ClipFrames> overlays = new HashMap<>();
        try {
            out.encoder = createCodec(MediaFormat.MIMETYPE_VIDEO_AVC, true);
            preferQuality(out.encoder, format, o);
            out.encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            input = out.encoder.createInputSurface();
            out.encoder.start();
            out.packets = new DataOutputStream(new BufferedOutputStream(new FileOutputStream(packets), 1 << 20));
            renderer = new FrameRenderer(input, o.width, o.height);

            long totalFrames = Math.max(1, totalMs * o.frameRate / 1000);
            long frame = 0;
            long segmentStartMs = 0;
            boolean effects = false;
            for (VideoSegment segment : segments) effects |= segment.effects != Effects.NONE;
            for (VisualLayer layer : layers) effects |= layer.effects != Effects.NONE;
            // The first frames of the clip and layers that a transition is heading into.
            FrameRenderer.Target after = null;
            Map<VisualLayer, FrameRenderer.Target> layerHeads = new HashMap<>();
            // The item being transitioned, the last frame of the clip before, and of this clip.
            FrameRenderer.Target item = null, before = null, tail = null;
            Map<VisualLayer, FrameRenderer.Target> layerTails = new HashMap<>();
            if (effects) {
                renderer.prepareTransitions();
                item = renderer.newCanvas();
                before = renderer.newCanvas();
                tail = renderer.newCanvas();
                after = renderer.newCanvas();
            }
            for (int index = 0; index < segments.size(); index++) {
                VideoSegment segment = segments.get(index);
                VideoSegment next = index + 1 < segments.size() ? segments.get(index + 1) : null;
                boolean keepTail = next != null && next.effects.between != 0;
                long previousLength = index > 0 ? segments.get(index - 1).durationMs : 0;
                if (keepTail) {
                    try (ClipFrames first = new ClipFrames(next.uri, next.sourceInMs, renderer)) {
                        first.advanceTo(next.sourceInMs * 1000, 1_000_000L / o.frameRate);
                        renderer.into(after);
                        first.draw(next.transform);
                        renderer.screen();
                    }
                }
                long segmentEndMs = segmentStartMs + segment.durationMs;
                try (ClipFrames clip = new ClipFrames(segment.uri, segment.sourceInMs, renderer)) {
                    for (; frame < totalFrames && frame * 1000 / o.frameRate < segmentEndMs; frame++) {
                        checkCancelled(cancelled);
                        long timelineUs = frame * 1_000_000L / o.frameRate;
                        long intoUs = Math.max(0, timelineUs - segmentStartMs * 1000);
                        long sourceUs = segment.sourceInMs * 1000 + (long) (intoUs * (double) segment.speed);
                        long intervalUs = 1_000_000L / o.frameRate;
                        boolean interpolate = o.opticalFlow || (segment.smooth && segment.speed < 1f);
                        boost.frameStarts();
                        Transform animated = segment.transformAt(intoUs / 1000);
                        // Decoding comes before begin(): keeping a frame for interpolation draws off screen.
                        if (interpolate) clip.bracket(sourceUs);
                        else clip.advanceTo(sourceUs, intervalUs);
                        long timelineMs = timelineUs / 1000;
                        Effects.Phase phase = segment.effects.at(intoUs / 1000, segment.durationMs, previousLength,
                                keepTail ? next.effects.between : 0, keepTail ? next.durationMs : 0);
                        renderer.begin();
                        if (keepTail) {
                            renderer.into(tail);
                            if (interpolate) clip.drawBetween(sourceUs, animated);
                            else clip.draw(animated);
                            renderer.screen();
                        }
                        if (phase != null) {
                            renderer.into(item);
                            if (interpolate) clip.drawBetween(sourceUs, animated);
                            else clip.draw(animated);
                            renderer.screen();
                            drawPhase(renderer, phase, item, index > 0 ? before : null, after);
                        } else if (interpolate) {
                            clip.drawBetween(sourceUs, animated);
                        } else {
                            clip.draw(animated);
                        }
                        for (VisualLayer layer : layers) {
                            boolean visible = timelineMs >= layer.startMs
                                    && timelineMs < layer.startMs + layer.durationMs;
                            if (!visible) {
                                ClipFrames done = overlays.remove(layer);
                                if (done != null) done.close();
                                continue;
                            }
                            ClipFrames overlay = null;
                            if (layer.bitmap == null) {
                                overlay = overlays.get(layer);
                                if (overlay == null) {
                                    long into = timelineMs - layer.startMs;
                                    overlay = new ClipFrames(layer.video, layer.sourceInMs + into, renderer);
                                    overlays.put(layer, overlay);
                                }
                                overlay.advanceTo((layer.sourceInMs - layer.startMs) * 1000 + timelineUs, intervalUs);
                            }
                            if (following(layers, layer) != null) {
                                FrameRenderer.Target kept = layerTails.get(layer);
                                if (kept == null) layerTails.put(layer, kept = renderer.newCanvas());
                                renderer.into(kept);
                                drawLayer(renderer, layer, overlay);
                                renderer.screen();
                            }
                            VisualLayer previous = previous(layers, layer);
                            VisualLayer following = following(layers, layer);
                            Effects.Phase effect = layer.effects.at(timelineMs - layer.startMs, layer.durationMs,
                                    previous == null ? 0 : previous.durationMs,
                                    following == null ? 0 : following.effects.between,
                                    following == null ? 0 : following.durationMs);
                            if (effect == null) {
                                drawLayer(renderer, layer, overlay);
                            } else {
                                renderer.into(item);
                                drawLayer(renderer, layer, overlay);
                                renderer.screen();
                                FrameRenderer.Target head = null;
                                if (effect.role == Transition.ROLE_BETWEEN_NEXT) {
                                    head = layerHeads.get(following);
                                    if (head == null) {
                                        layerHeads.put(following, head = renderer.newCanvas());
                                        if (following.bitmap != null) {
                                            renderer.into(head);
                                            drawLayer(renderer, following, null);
                                            renderer.screen();
                                        } else {
                                            try (ClipFrames first = new ClipFrames(following.video, following.sourceInMs,
                                                    renderer)) {
                                                first.advanceTo(following.sourceInMs * 1000, intervalUs);
                                                renderer.into(head);
                                                drawLayer(renderer, following, first);
                                                renderer.screen();
                                            }
                                        }
                                    }
                                }
                                drawPhase(renderer, effect, item,
                                        previous == null ? null : layerTails.get(previous), head);
                            }
                        }
                        renderer.end(timelineUs);
                        out.drain(false, cancelled);
                        boost.frameDone();
                        progress.onProgress(0.98f * frame / totalFrames);
                    }
                }
                if (keepTail) {
                    FrameRenderer.Target swap = before;
                    before = tail;
                    tail = swap;
                }
                segmentStartMs = segmentEndMs;
            }
            out.encoder.signalEndOfInputStream();
            out.drain(true, cancelled);
            out.packets.flush();
            progress.onProgress(0.98f);
            long ms = (System.nanoTime() - startedNs) / 1_000_000;
            Log.i("XimeExport", totalFrames + " frames at " + o.width + "x" + o.height + " in " + ms + " ms, "
                    + (totalFrames * 1000 / Math.max(1, ms)) + " fps, " + out.encoder.getName());
            if (out.format == null) throw new IOException("The video encoder produced no output");
            return out.format;
        } finally {
            boost.close();
            for (ClipFrames overlay : overlays.values()) overlay.close();
            if (renderer != null) renderer.close();
            if (input != null) input.release();
            if (out.encoder != null) out.encoder.release();
            if (out.packets != null) out.packets.close();
        }
    }

    private static void drawPhase(FrameRenderer renderer, Effects.Phase phase, FrameRenderer.Target item,
                                  FrameRenderer.Target before, FrameRenderer.Target after) {
        if (phase.role == Transition.ROLE_OUT) renderer.drawTransition(item, null, phase);
        else if (phase.role == Transition.ROLE_BETWEEN_NEXT) renderer.drawTransition(item, after, phase);
        else renderer.drawTransition(phase.role == Transition.ROLE_BETWEEN ? before : null, item, phase);
    }

    private static void drawLayer(FrameRenderer renderer, VisualLayer layer, ClipFrames frames) {
        if (frames == null) renderer.drawPicture(layer.bitmap, layer.sizing, layer.transform);
        else frames.draw(layer.transform);
    }

    /** The layer that ends where this one starts: what its transition comes from. */
    private static VisualLayer previous(List<VisualLayer> layers, VisualLayer next) {
        for (VisualLayer layer : layers) {
            if (layer != next && Math.abs(layer.startMs + layer.durationMs - next.startMs) <= 100) return layer;
        }
        return null;
    }

    /** The layer with a transition from this one, or null. */
    private static VisualLayer following(List<VisualLayer> layers, VisualLayer layer) {
        for (VisualLayer next : layers) {
            if (next.effects.between != 0 && previous(layers, next) == layer) return next;
        }
        return null;
    }

    /** Decodes one video and keeps its texture on the frame that belongs to the asked source time. */
    private final class ClipFrames implements AutoCloseable {
        private final MediaExtractor extractor = new MediaExtractor();
        private final MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        private final FrameRenderer renderer;
        private FrameRenderer.VideoTexture texture;
        private MediaCodec decoder;
        private volatile boolean inputDone;
        private volatile boolean stopped;
        private Thread feeder;
        private boolean outputDone;
        /** A decoded frame that is not due yet, or -1. */
        private int pending = -1;
        private long pendingUs;

        boolean hasFrame;
        final int width;
        final int height;
        final int rotation;

        ClipFrames(Uri uri, long sourceInMs, FrameRenderer renderer) throws IOException {
            this.renderer = renderer;
            int degrees = 0;
            try (MetadataReader meta = new MetadataReader()) {
                meta.retriever.setDataSource(context, uri);
                String value = meta.retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION);
                if (value != null) degrees = Integer.parseInt(value);
            }
            rotation = ((degrees % 360) + 360) % 360;
            try {
                extractor.setDataSource(context, uri, null);
                MediaFormat format = null;
                for (int i = 0; i < extractor.getTrackCount(); i++) {
                    MediaFormat f = extractor.getTrackFormat(i);
                    String mime = f.getString(MediaFormat.KEY_MIME);
                    if (mime != null && mime.startsWith("video/")) {
                        extractor.selectTrack(i);
                        format = f;
                        break;
                    }
                }
                if (format == null) throw new IOException("No video track in " + uri);
                width = format.getInteger(MediaFormat.KEY_WIDTH);
                height = format.getInteger(MediaFormat.KEY_HEIGHT);
                extractor.seekTo(sourceInMs * 1000, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
                // The renderer turns frames upright itself.
                format.setInteger("rotation-degrees", 0);
                // A file that does not say what its colors are is video range; some decoders assume full range and
                // the picture comes out washed out.
                if (!format.containsKey(MediaFormat.KEY_COLOR_RANGE)) {
                    format.setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED);
                    format.setInteger(MediaFormat.KEY_COLOR_STANDARD, height >= 720
                            ? MediaFormat.COLOR_STANDARD_BT709 : MediaFormat.COLOR_STANDARD_BT601_NTSC);
                    format.setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_SDR_VIDEO);
                }
                // Phones record HDR; ask for it to be tone-mapped, since the export is SDR.
                if (Build.VERSION.SDK_INT >= 31 && isHdr(format)) {
                    format.setInteger(MediaFormat.KEY_COLOR_TRANSFER_REQUEST, MediaFormat.COLOR_TRANSFER_SDR_VIDEO);
                }
                runFlat(format);
                decoder = createCodec(format.getString(MediaFormat.KEY_MIME), false);
                texture = renderer.newVideoTexture();
                decoder.configure(format, texture.surface, null, 0);
                decoder.start();
                // The CPU side, reading and handing over the file's frames, runs beside the chip that decodes them and
                // the GPU that draws them, so neither waits for the next frame to be fed.
                feeder = new Thread(this::feed, "xime-feed");
                feeder.setPriority(Thread.MAX_PRIORITY);
                feeder.setDaemon(true);
                feeder.start();
            } catch (IOException | RuntimeException e) {
                close();
                throw e;
            }
        }

        /** Shows the latest frame at or before {@code timeUs}; frames more than one interval old are skipped. */
        void advanceTo(long timeUs, long intervalUs) throws IOException {
            int idle = 0;
            while (true) {
                if (pending >= 0) {
                    if (pendingUs > timeUs && hasFrame) return;
                    boolean show = pendingUs >= timeUs - intervalUs;
                    decoder.releaseOutputBuffer(pending, show);
                    pending = -1;
                    if (show) {
                        texture.latchFrame();
                        hasFrame = true;
                        if (pendingUs >= timeUs) return;
                    }
                    continue;
                }
                if (outputDone) return;
                idle = pump(idle);
            }
        }

        /** Keeps the decoder's input full until the file ends. */
        private void feed() {
            try {
                Process.setThreadPriority(Process.THREAD_PRIORITY_DISPLAY);
                while (!stopped && !inputDone) {
                    int in = decoder.dequeueInputBuffer(TIMEOUT_US);
                    if (in < 0) continue;
                    int size = extractor.readSampleData(decoder.getInputBuffer(in), 0);
                    if (size < 0) {
                        decoder.queueInputBuffer(in, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                        inputDone = true;
                    } else {
                        decoder.queueInputBuffer(in, 0, size, extractor.getSampleTime(), 0);
                        extractor.advance();
                    }
                }
            } catch (RuntimeException e) {
                // The decoder was released or failed; the reader of its output reports a stall.
                inputDone = true;
            }
        }

        /** Takes the decoder's next frame, if one is ready, into {@code pending}. */
        private int pump(int idle) throws IOException {
            int index = decoder.dequeueOutputBuffer(info, TIMEOUT_US);
            if (index >= 0) {
                if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outputDone = true;
                if (info.size > 0) {
                    pending = index;
                    pendingUs = info.presentationTimeUs;
                } else {
                    decoder.releaseOutputBuffer(index, false);
                }
                return 0;
            }
            if (idle > 500) throw new IOException("The video decoder stalled");
            return idle + 1;
        }

        // For slow motion: the two source frames on either side of the asked time.
        private FrameRenderer.Still earlier;
        private FrameRenderer.Still later;
        private long earlierUs;
        private long laterUs;
        private boolean matched;
        private final float[] earlierMesh = new float[(MotionField.MESH + 1) * (MotionField.MESH + 1) * 2];
        private final float[] laterMesh = new float[(MotionField.MESH + 1) * (MotionField.MESH + 1) * 2];

        /** Decodes until the later kept frame is past {@code timeUs}, or the video ends. */
        void bracket(long timeUs) throws IOException {
            int idle = 0;
            while (later == null || laterUs <= timeUs) {
                if (pending >= 0) {
                    boolean keep = pendingUs >= timeUs - 150_000;
                    decoder.releaseOutputBuffer(pending, keep);
                    pending = -1;
                    if (keep) {
                        texture.latchFrame();
                        FrameRenderer.Still reuse = earlier;
                        earlier = later;
                        earlierUs = laterUs;
                        later = renderer.capture(texture, width, height, rotation, reuse);
                        laterUs = pendingUs;
                        matched = false;
                    }
                    continue;
                }
                if (outputDone) return;
                idle = pump(idle);
            }
        }

        void drawBetween(long timeUs, Transform transform) {
            if (later == null) return;
            if (earlier == null || timeUs >= laterUs) {
                renderer.drawStill(later, transform);
                return;
            }
            if (!matched) {
                MotionField.compute(earlier.pixels, later.pixels, later.matchWidth, later.matchHeight);
                matched = true;
            }
            float step = Math.max(0f, Math.min(1f, (timeUs - earlierUs) / (float) Math.max(1, laterUs - earlierUs)));
            MotionField.mesh(MotionField.MESH, MotionField.MESH, later.matchWidth, later.matchHeight, step, 1f,
                    earlierMesh);
            MotionField.mesh(MotionField.MESH, MotionField.MESH, later.matchWidth, later.matchHeight, 1f - step, -1f,
                    laterMesh);
            renderer.drawBetween(earlier, later, earlierMesh, laterMesh, step, transform);
        }

        void draw(Transform transform) {
            if (hasFrame) renderer.drawVideo(texture, width, height, rotation, transform);
        }

        @Override
        public void close() {
            renderer.release(earlier);
            renderer.release(later);
            earlier = later = null;
            stopped = true;
            if (feeder != null) {
                try {
                    feeder.join(1000);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            if (decoder != null) {
                decoder.release();
                decoder = null;
            }
            if (texture != null) {
                texture.close();
                texture = null;
            }
            extractor.release();
        }
    }

    /** MediaMetadataRetriever is only AutoCloseable from API 29. */
    private static final class MetadataReader implements AutoCloseable {
        final MediaMetadataRetriever retriever = new MediaMetadataRetriever();

        @Override
        public void close() throws IOException {
            retriever.release();
        }
    }

    private static boolean isHdr(MediaFormat format) {
        if (!format.containsKey(MediaFormat.KEY_COLOR_TRANSFER)) return false;
        int transfer = format.getInteger(MediaFormat.KEY_COLOR_TRANSFER);
        return transfer == MediaFormat.COLOR_TRANSFER_HLG || transfer == MediaFormat.COLOR_TRANSFER_ST2084;
    }

    /**
     * Asks a codec to run as fast as it can instead of in real time: an export has no one waiting on each frame, so the
     * chip may use all its clocks and queue deeply.
     */
    private static void runFlat(MediaFormat format) {
        if (Build.VERSION.SDK_INT < 23) return;
        format.setInteger(MediaFormat.KEY_PRIORITY, 0);
        format.setInteger(MediaFormat.KEY_OPERATING_RATE, Short.MAX_VALUE);
    }

    /** A codec on the phone's hardware if it has one, so that decoding and encoding leave the CPU free. */
    private static MediaCodec createCodec(String mime, boolean encoder) throws IOException {
        if (Build.VERSION.SDK_INT >= 29) {
            for (MediaCodecInfo each : new android.media.MediaCodecList(android.media.MediaCodecList.REGULAR_CODECS)
                    .getCodecInfos()) {
                if (each.isEncoder() != encoder || !each.isHardwareAccelerated() || each.isSoftwareOnly()) continue;
                for (String type : each.getSupportedTypes()) {
                    if (!type.equalsIgnoreCase(mime)) continue;
                    try {
                        return MediaCodec.createByCodecName(each.getName());
                    } catch (IOException | RuntimeException ignored) {
                        // Try the next one.
                    }
                }
            }
        }
        return encoder ? MediaCodec.createEncoderByType(mime) : MediaCodec.createDecoderByType(mime);
    }

    /**
     * Tells the system how fast this thread must go, so the big cores stay clocked up for the whole export. The
     * hint is a promise of short frames; the real work time is reported after each one.
     */
    private final class Boost implements AutoCloseable {
        private final int oldPriority = Process.getThreadPriority(Process.myTid());
        private PerformanceHintManager.Session session;
        private long frameStart;

        Boost() {
            try {
                Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_DISPLAY);
            } catch (RuntimeException ignored) {
                // Keeps the normal priority.
            }
            if (Build.VERSION.SDK_INT >= 31) {
                try {
                    PerformanceHintManager manager = context.getSystemService(PerformanceHintManager.class);
                    if (manager != null) session = manager.createHintSession(new int[]{Process.myTid()}, 6_000_000L);
                } catch (RuntimeException ignored) {
                    // No hint on this phone.
                }
            }
        }

        void frameStarts() {
            frameStart = System.nanoTime();
        }

        void frameDone() {
            if (session != null) session.reportActualWorkDuration(System.nanoTime() - frameStart);
        }

        @Override
        public void close() {
            if (session != null) session.close();
            try {
                Process.setThreadPriority(oldPriority);
            } catch (RuntimeException ignored) {
                // Nothing to restore.
            }
        }
    }

    private static void checkCancelled(AtomicBoolean cancelled) {
        if (cancelled.get()) throw new CancellationException("Export cancelled");
    }
}
