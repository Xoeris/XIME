package xime.studio;

import android.graphics.Bitmap;
import android.net.Uri;

/** A picture, text or video drawn over the main track for part of the timeline. */
public final class VisualLayer {
    public final long startMs;
    public final long durationMs;
    public final Transform transform;
    /** Set for pictures and text; null for video. */
    public final Bitmap bitmap;
    /** Set for video; null otherwise. */
    public final Uri video;
    public final long sourceInMs;
    public final Placement.Sizing sizing;
    public Effects effects = Effects.NONE;

    private VisualLayer(long startMs, long durationMs, Transform transform, Bitmap bitmap, Uri video,
                        long sourceInMs, Placement.Sizing sizing) {
        this.startMs = startMs;
        this.durationMs = durationMs;
        this.transform = transform;
        this.bitmap = bitmap;
        this.video = video;
        this.sourceInMs = sourceInMs;
        this.sizing = sizing;
    }

    public static VisualLayer picture(Bitmap bitmap, Placement.Sizing sizing, long startMs, long durationMs,
                                      Transform transform) {
        return new VisualLayer(startMs, durationMs, transform, bitmap, null, 0, sizing);
    }

    public static VisualLayer video(Uri uri, long sourceInMs, long startMs, long durationMs, Transform transform) {
        return new VisualLayer(startMs, durationMs, transform, null, uri, sourceInMs, Placement.Sizing.FIT);
    }
}
