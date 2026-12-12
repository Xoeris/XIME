package xime.animation;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;
import android.view.ViewOutlineProvider;

import java.lang.ref.WeakReference;

/**
 * A captured visual element that travels between two views during a card morph.
 *
 * <p>While it travels it must be the only copy on screen, so the morph hides both views from the pictures it draws
 * underneath. The element turns from the source picture into the target one, with the corners of each.
 */
public final class MorphElement {
    private final Bitmap image;
    private final RectF sourceBounds;
    private final float sourceRadius;
    private final WeakReference<View> source;
    private WeakReference<View> target = new WeakReference<>(null);
    private Bitmap targetImage;
    private float targetRadius;
    private final RectF targetBounds = new RectF();
    private final RectF bounds = new RectF();
    private final Path clip = new Path();
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private boolean hasTarget;

    private MorphElement(View source, Bitmap image, RectF sourceBounds) {
        this.source = new WeakReference<>(source);
        this.image = image;
        this.sourceBounds = sourceBounds;
        this.sourceRadius = cornerRadius(source);
    }

    static MorphElement capture(Activity activity, View source) {
        if (source == null || source.getWidth() <= 0 || source.getHeight() <= 0) return null;
        Bitmap image = picture(source);
        if (image == null) return null;
        return new MorphElement(source, image, boundsInDecor(activity, source));
    }

    void setTarget(Activity activity, View view) {
        if (view == null || view.getWidth() <= 0 || view.getHeight() <= 0
                || !view.isAttachedToWindow()) return;
        targetBounds.set(boundsInDecor(activity, view));
        targetRadius = cornerRadius(view);
        target = new WeakReference<>(view);
        hasTarget = true;
    }

    View source() { return source.get(); }

    View target() { return target.get(); }

    /** Takes the target's picture as it looks now; call just before the destination is pictured without it. */
    void captureTarget() {
        View view = target.get();
        if (view == null || view.getWidth() <= 0 || view.getHeight() <= 0) return;
        Bitmap next = picture(view);
        if (next == null) return;
        if (targetImage != null) targetImage.recycle();
        targetImage = next;
    }

    void draw(Canvas canvas, float progress) {
        if (image == null || image.isRecycled()) return;
        RectF end = hasTarget ? targetBounds : sourceBounds;
        float p = Math.max(0f, Math.min(1f, progress));
        bounds.set(
                sourceBounds.left + (end.left - sourceBounds.left) * p,
                sourceBounds.top + (end.top - sourceBounds.top) * p,
                sourceBounds.right + (end.right - sourceBounds.right) * p,
                sourceBounds.bottom + (end.bottom - sourceBounds.bottom) * p);
        float radius = sourceRadius + ((hasTarget ? targetRadius : sourceRadius) - sourceRadius) * p;
        int saved = canvas.save();
        if (radius > 0f) {
            clip.reset();
            clip.addRoundRect(bounds, radius, radius, Path.Direction.CW);
            canvas.clipPath(clip);
        }
        // With nowhere to land it fades away at the end; otherwise it stays solid and becomes the target.
        float fadeStart = 0.72f;
        float fade = hasTarget || p <= fadeStart ? 1f : 1f - (p - fadeStart) / (1f - fadeStart);
        paint.setAlpha(Math.round(255f * fade));
        canvas.drawBitmap(image, null, bounds, paint);
        if (targetImage != null && !targetImage.isRecycled()) {
            paint.setAlpha(Math.round(255f * p));
            canvas.drawBitmap(targetImage, null, bounds, paint);
        }
        canvas.restoreToCount(saved);
    }

    void release() {
        if (image != null && !image.isRecycled()) image.recycle();
        if (targetImage != null && !targetImage.isRecycled()) targetImage.recycle();
    }

    private static Bitmap picture(View view) {
        try {
            Bitmap bitmap = Bitmap.createBitmap(view.getWidth(), view.getHeight(), Bitmap.Config.ARGB_8888);
            view.draw(new Canvas(bitmap));
            return bitmap;
        } catch (RuntimeException | OutOfMemoryError unsupported) {
            // A hardware bitmap cannot be drawn in software.
            return null;
        }
    }

    /** The rounding of the view, or of a same-sized frame around it that does the clipping. */
    private static float cornerRadius(View view) {
        for (View v = view; v != null && v.getWidth() <= view.getWidth() + 2;
                v = v.getParent() instanceof View ? (View) v.getParent() : null) {
            ViewOutlineProvider provider = v.getOutlineProvider();
            if (!v.getClipToOutline() || provider == null) continue;
            Outline outline = new Outline();
            provider.getOutline(v, outline);
            if (outline.getRadius() > 0f) return outline.getRadius();
        }
        return 0f;
    }

    private static RectF boundsInDecor(Activity activity, View view) {
        int[] viewPosition = new int[2];
        int[] decorPosition = new int[2];
        view.getLocationOnScreen(viewPosition);
        activity.getWindow().getDecorView().getLocationOnScreen(decorPosition);
        float left = viewPosition[0] - decorPosition[0];
        float top = viewPosition[1] - decorPosition[1];
        return new RectF(left, top, left + view.getWidth(), top + view.getHeight());
    }
}
