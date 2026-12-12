package xime.studio;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.Handler;
import android.os.HandlerThread;
import android.util.Log;
import android.view.TextureView;
import android.view.View;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Smooth slow-motion preview, laid exactly over a video's TextureView: between two decoded frames it shows in-between
 * pictures warped along the motion between them, the same way as the video viewer in XIME.Media. It draws one source
 * frame behind, and only while turned on.
 */
public final class SlowMotionView extends View {
    private static final int MESH = MotionField.MESH;

    private final TextureView video;
    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final float[] earlierMesh = new float[(MESH + 1) * (MESH + 1) * 2];
    private final float[] laterMesh = new float[(MESH + 1) * (MESH + 1) * 2];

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

    public SlowMotionView(Context context, TextureView video) {
        super(context);
        this.video = video;
    }

    /** Turn on while the video plays slower than normal. */
    public void setActive(boolean on) {
        on = on && !unavailable;
        if (active == on) return;
        active = on;
        if (!on) {
            reset();
        } else if (thread == null) {
            thread = new HandlerThread("XimeSlowMotion");
            thread.start();
            worker = new Handler(thread.getLooper());
        }
    }

    private void reset() {
        generation++;
        earlier = later = incoming = null;
        matching = false;
        laterShownAt = 0;
        invalidate();
    }

    public void release() {
        active = false;
        reset();
        if (thread != null) {
            thread.quitSafely();
            thread = null;
            worker = null;
        }
    }

    /** Call for every frame the video shows; frames that arrive while one is still being matched are passed over. */
    public void onFrame(int videoWidth, int videoHeight) {
        if (!active || matching || worker == null || videoWidth <= 0 || videoHeight <= 0) return;
        float scale = Math.min(1f, MotionField.MAX_SIDE / (float) Math.max(videoWidth, videoHeight));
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
                if (previous != null) MotionField.compute(previous.pixels, next.pixels, width, height);
            } catch (Throwable missing) {
                Log.w("SlowMotionView", "Frame interpolation is unavailable", missing);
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
                invalidate();
            });
        });
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (!active || earlier == null || later == null) return;
        float step = Math.max(0f, Math.min(1f, (System.nanoTime() - laterShownAt) / (float) frameNanos));
        int width = later.bitmap.getWidth();
        int height = later.bitmap.getHeight();
        MotionField.mesh(MESH, MESH, width, height, step, 1f, earlierMesh);
        MotionField.mesh(MESH, MESH, width, height, 1f - step, -1f, laterMesh);

        canvas.save();
        canvas.scale(getWidth() / (float) width, getHeight() / (float) height);
        // The earlier frame solid and the later one fading in over it: an even cross-fade, without dimming.
        paint.setAlpha(255);
        canvas.drawBitmapMesh(earlier.bitmap, MESH, MESH, earlierMesh, 0, null, 0, paint);
        paint.setAlpha(Math.round(255 * step));
        canvas.drawBitmapMesh(later.bitmap, MESH, MESH, laterMesh, 0, null, 0, paint);
        canvas.restore();
        if (step < 1f) postInvalidateOnAnimation();
    }
}
