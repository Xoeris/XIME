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
    /** Longer side of the captured frames: sharp enough to watch, and the matcher keeps up. */
    private static final int MAX_SIDE = 960;
    private static final int MESH = 24;

    private final TextureView video;
    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final float[] earlierMesh = new float[(MESH + 1) * (MESH + 1) * 2];
    private final float[] laterMesh = new float[(MESH + 1) * (MESH + 1) * 2];
    private final Matrix fit = new Matrix();
    private Matrix contentTransform;

    /** Two frames on screen and a third being captured; they rotate, so nothing is read while it is written. */
    private Frame earlier, later, incoming;
    private HandlerThread thread;
    private Handler worker;
    private boolean active, matching, unavailable;
    private long laterShownAt, frameNanos = 33_000_000L;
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
        float scale = Math.min(1f, MAX_SIDE / (float) Math.max(videoWidth, videoHeight));
        int width = Math.max(32, Math.round(videoWidth * scale));
        int height = Math.max(32, Math.round(videoHeight * scale));
        if (later != null && !later.fits(width, height)) reset();
        if (incoming == null || !incoming.fits(width, height)) incoming = new Frame(width, height);
        video.getBitmap(incoming.bitmap);
        incoming.pixels.rewind();
        incoming.bitmap.copyPixelsToBuffer(incoming.pixels);
        incoming.pixels.rewind();

        Frame previous = later;
        Frame next = incoming;
        long arrived = System.nanoTime();
        int request = generation;
        matching = true;
        worker.post(() -> {
            boolean ok = true;
            try {
                if (previous != null) {
                    VideoInterpolation.nativeComputeMotionField(previous.pixels, next.pixels, width, height);
                }
            } catch (Throwable missing) {
                // The host app does not ship the native library.
                Log.w("FrameSmoother", "Frame smoothing is unavailable", missing);
                ok = false;
            }
            boolean matched = ok;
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
                if (laterShownAt != 0) {
                    long gap = arrived - laterShownAt;
                    // A pause or a seek is not a frame rate.
                    if (gap > 0 && gap < 500_000_000L) frameNanos = (frameNanos + gap) / 2;
                }
                laterShownAt = arrived;
                if (earlier != null) {
                    setVisibility(VISIBLE);
                    invalidate();
                }
            });
        });
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (!active || earlier == null || later == null) return;
        float step = Math.max(0f, Math.min(1f, (System.nanoTime() - laterShownAt) / (float) frameNanos));
        int width = later.bitmap.getWidth();
        int height = later.bitmap.getHeight();
        VideoInterpolation.nativeFillFlowMeshFromMotion(MESH, MESH, width, height, step, 1f, earlierMesh);
        VideoInterpolation.nativeFillFlowMeshFromMotion(MESH, MESH, width, height, 1f - step, -1f, laterMesh);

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
