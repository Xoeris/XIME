package xime.ui.layout;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.view.View;

import xime.graphics.blur.LegacyBlur;

/** A one-shot blurred and dimmed snapshot used behind transient menu overlays. */
public final class BlurScrimView extends View {
    private static final int DOWNSCALE = 4;
    private static final int BLUR_RADIUS = 12;
    private static final int DIM_COLOR = 0x52000000;

    private final Paint bitmapPaint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    private final Rect destination = new Rect();
    private Bitmap backdrop;

    public BlurScrimView(Context context) {
        super(context);
        setClickable(true);
        setFocusable(true);
    }

    /** Captures the visible window before the overlay is attached. */
    public void capture(View root) {
        if (root == null || root.getWidth() <= 0 || root.getHeight() <= 0) return;
        releaseBackdrop();
        int width = Math.max(1, root.getWidth() / DOWNSCALE);
        int height = Math.max(1, root.getHeight() / DOWNSCALE);
        Bitmap snapshot = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(snapshot);
        canvas.scale(width / (float) root.getWidth(), height / (float) root.getHeight());
        root.draw(canvas);
        LegacyBlur.stackBlur(snapshot, BLUR_RADIUS);
        backdrop = snapshot;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        destination.set(0, 0, getWidth(), getHeight());
        if (backdrop != null && !backdrop.isRecycled()) {
            canvas.drawBitmap(backdrop, null, destination, bitmapPaint);
        }
        canvas.drawColor(DIM_COLOR);
    }

    @Override
    protected void onDetachedFromWindow() {
        releaseBackdrop();
        super.onDetachedFromWindow();
    }

    private void releaseBackdrop() {
        if (backdrop != null && !backdrop.isRecycled()) backdrop.recycle();
        backdrop = null;
    }
}
