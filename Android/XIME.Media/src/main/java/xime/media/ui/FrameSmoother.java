package xime.media.ui;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.os.Handler;
import android.os.HandlerThread;
import android.util.Log;
import android.view.TextureView;
import android.view.View;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import xime.media.utils.VideoInterpolation;

/**
 * Slow-motion smoothing laid over a video TextureView: between two decoded frames it shows in-between pictures warped
 * along the motion found by XIME's block matcher (lucine-interpolator). It draws one source frame behind, and only
 * while the host turns it on, so playback at normal speed is the untouched video.
 */
final class FrameSmoother extends View {
    /**
     * Longer side of the captured frames. It follows what this device can capture and match in the time between two
     * frames: larger is sharper, smaller is smoother.
     */
    private static final int MAX_SIDE = 960, START_SIDE = 640, MIN_SIDE = 384;
    private static final int MESH = 24;

    private final TextureView video;
    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final float[] earlierMesh = new float[(MESH + 1) * (MESH + 1) * 2];
    private final float[] laterMesh = new float[(MESH + 1) * (MESH + 1) * 2];
    /** Where each mesh point of the shown pair travels to, as an offset from its resting place. */
    private float[] motion = new float[(MESH + 1) * (MESH + 1) * 2];
    private final Matrix fit = new Matrix();
    private Matrix contentTransform;

    /** Two frames on screen and a third being captured; they rotate, so nothing is read while it is written. */
    private Frame earlier, later, incoming;
    private HandlerThread thread;
    private Handler worker;
    private boolean active, matching, unavailable;
    private long laterArrivedAt, rampStartedAt, frameNanos = 33_000_000L;
    private int side = START_SIDE;
    private long costNanos, captureCostNanos;
    private int measured, roomyFrames;
    /** Raised whenever the frames are thrown away, so a result still on its way is ignored. */
    private int generation;

    private static final class Frame {
        final Bitmap bitmap;
        final ByteBuffer pixels;

        Frame(int width, int height) {
            bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.RGB_565);
            pixels = ByteBuffer.allocateDirect(width * height * 2).order(ByteOrder.nativeOrder());
        }

        boolean fits(int width, int height) {
            return bitmap.getWidth() == width && bitmap.getHeight() == height;
        }
    }

    FrameSmoother(Context context, TextureView video) {
        super(context);
        this.video = video;
        setVisibility(INVISIBLE);
    }

    void setContentTransform(Matrix value) {
        contentTransform = value;
        invalidate();
    }

    /** Turned on while a video plays slower than normal. */
    void setActive(boolean on) {
        on = on && !unavailable;
        if (active == on) return;
        active = on;
        if (!on) {
            reset();
        } else if (thread == null) {
            thread = new HandlerThread("XimeFrameSmoother");
            thread.start();
            worker = new Handler(thread.getLooper());
        }
    }

    private void reset() {
        generation++;
        earlier = later = incoming = null;
        matching = false;
        laterArrivedAt = 0;
        setVisibility(INVISIBLE);
    }

    void release() {
        active = false;
        reset();
        if (thread != null) {
            thread.quitSafely();
            thread = null;
            worker = null;
        }
    }

    /** Called for every decoded frame; frames that arrive while one is still being matched are passed over. */
    void onFrame(int videoWidth, int videoHeight) {
        if (!active || matching || worker == null || videoWidth <= 0 || videoHeight <= 0) return;
        float scale = Math.min(1f, side / (float) Math.max(videoWidth, videoHeight));
        int width = Math.max(32, Math.round(videoWidth * scale));
        int height = Math.max(32, Math.round(videoHeight * scale));
        if (later != null && !later.fits(width, height)) reset();
        if (incoming == null || !incoming.fits(width, height)) incoming = new Frame(width, height);
        long arrived = System.nanoTime();
        video.getBitmap(incoming.bitmap);
        incoming.pixels.rewind();
        incoming.bitmap.copyPixelsToBuffer(incoming.pixels);
        incoming.pixels.rewind();

        Frame previous = later;
        Frame next = incoming;
        long captureNanos = System.nanoTime() - arrived;
        int request = generation;
        matching = true;
        worker.post(() -> {
            boolean ok = true;
            long started = System.nanoTime();
            // Read the motion out here, with the pair it belongs to: the matcher keeps only one field, and the
            // next pair overwrites it while this one is still on screen.
            float[] found = new float[(MESH + 1) * (MESH + 1) * 2];
            try {
                if (previous != null) {
                    VideoInterpolation.nativeComputeMotionField(previous.pixels, next.pixels, width, height);
                    VideoInterpolation.nativeFillFlowMeshFromMotion(MESH, MESH, width, height, 1f, 1f, found);
                    for (int y = 0, i = 0; y <= MESH; y++) {
                        for (int x = 0; x <= MESH; x++) {
                            found[i++] -= x * width / (float) MESH;
                            found[i++] -= y * height / (float) MESH;
                        }
                    }
                }
            } catch (Throwable missing) {
                // The host app does not ship the native library.
                Log.w("FrameSmoother", "Frame smoothing is unavailable", missing);
                ok = false;
            }
            boolean matched = ok;
            long matchNanos = System.nanoTime() - started;
            post(() -> {
                if (request != generation) return;
                matching = false;
                if (!matched) {
                    unavailable = true;
                    setActive(false);
                    return;
                }
                Frame spare = earlier;
                earlier = previous;
                later = next;
                incoming = spare;
                if (laterArrivedAt != 0) {
                    long gap = arrived - laterArrivedAt;
                    // A pause or a seek is not a frame rate.
                    if (gap > 0 && gap < 500_000_000L) frameNanos = (frameNanos * 3 + gap) / 4;
                }
                laterArrivedAt = arrived;
                // The ramp starts when the pair can first be drawn. Counting from the frame's arrival made every
                // pair begin part of the way through, by however long matching took: a visible jump.
                rampStartedAt = System.nanoTime();
                motion = found;
                if (earlier != null) {
                    setVisibility(VISIBLE);
                    invalidate();
                    adapt(captureNanos, matchNanos);
                }
            });
        });
    }

    /** Shrinks the captured frames when they cost too much of the time between frames, and grows them back. */
    private void adapt(long captureNanos, long matchNanos) {
        long cost = captureNanos + matchNanos;
        costNanos = costNanos == 0 ? cost : (costNanos * 3 + cost) / 4;
        captureCostNanos = captureCostNanos == 0 ? captureNanos : (captureCostNanos * 7 + captureNanos) / 8;
        if (++measured % 60 == 0) {
            Log.d("FrameSmoother", "side " + side + ", capture " + captureNanos / 1_000_000 + "ms, match "
                    + matchNanos / 1_000_000 + "ms, frame " + frameNanos / 1_000_000 + "ms");
        }
        if (measured < 8) return;
        // Capture runs on the UI thread, so it has a limit of its own.
        // Both limits use averages: a single late frame must not cost the picture its sharpness.
        boolean slow = costNanos > frameNanos * 0.75 || captureCostNanos > 11_000_000L;
        boolean roomy = costNanos < frameNanos * 0.45 && captureCostNanos < 7_000_000L;
        roomyFrames = roomy ? roomyFrames + 1 : 0;
        int next = side;
        if (slow) next = Math.max(MIN_SIDE, side * 4 / 5);
        else if (roomyFrames > 90) next = Math.min(MAX_SIDE, side * 5 / 4);
        if (next == side) return;
        Log.d("FrameSmoother", "side " + side + " -> " + next + " (cost " + costNanos / 1_000_000 + "ms, frame "
                + frameNanos / 1_000_000 + "ms)");
        side = next;
        costNanos = captureCostNanos = 0;
        measured = roomyFrames = 0;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (!active || earlier == null || later == null) return;
        float step = Math.max(0f, Math.min(1f, (System.nanoTime() - rampStartedAt) / (float) frameNanos));
        int width = later.bitmap.getWidth();
        int height = later.bitmap.getHeight();
        for (int y = 0, i = 0; y <= MESH; y++) {
            for (int x = 0; x <= MESH; x++, i += 2) {
                float px = x * width / (float) MESH, py = y * height / (float) MESH;
                earlierMesh[i] = px + motion[i] * step;
                earlierMesh[i + 1] = py + motion[i + 1] * step;
                laterMesh[i] = px - motion[i] * (1f - step);
                laterMesh[i + 1] = py - motion[i + 1] * (1f - step);
            }
        }

        float scale = Math.min(getWidth() / (float) width, getHeight() / (float) height);
        fit.setScale(scale, scale);
        fit.postTranslate((getWidth() - width * scale) / 2f, (getHeight() - height * scale) / 2f);
        if (contentTransform != null) fit.postConcat(contentTransform);
        canvas.save();
        canvas.concat(fit);
        // The earlier frame solid and the later one fading in over it: an even cross-fade, without dimming.
        paint.setAlpha(255);
        canvas.drawBitmapMesh(earlier.bitmap, MESH, MESH, earlierMesh, 0, null, 0, paint);
        paint.setAlpha(Math.round(255 * step));
        canvas.drawBitmapMesh(later.bitmap, MESH, MESH, laterMesh, 0, null, 0, paint);
        canvas.restore();
        if (step < 1f) postInvalidateOnAnimation();
    }
}
