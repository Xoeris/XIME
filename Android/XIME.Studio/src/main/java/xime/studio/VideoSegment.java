package xime.studio;

import android.net.Uri;

/** A range of a source video on the main track. Segments play back to back in list order. */
public final class VideoSegment {
    public final Uri uri;
    public final long sourceInMs;
    /** Length on the timeline, after the speed change. */
    public final long durationMs;
    /** Volume of the video's own sound, 0..1. */
    public final float volume;
    public final Transform transform;
    /** How fast the source plays: 0.5 is half speed. */
    public final float speed;
    /** Below normal speed, make in-between frames instead of repeating them. */
    public final boolean smooth;
    public Effects effects = Effects.NONE;
    /** A looping HLIB.Imaging.Editing combo animation; 0 is none. */
    public int combo = 0;
    /** HLIB voice tool for this clip's own sound; 0 is none. */
    public int voiceTool = 0;

    /** The transform [intoMs] into this segment, with any combo animation applied. */
    public Transform transformAt(long intoMs) {
        return combo == 0 ? transform : transform.animated(hlib.imaging.Editing.comboAt(combo, intoMs));
    }

    public VideoSegment(Uri uri, long sourceInMs, long durationMs, float volume) {
        this(uri, sourceInMs, durationMs, volume, Transform.IDENTITY);
    }

    public VideoSegment(Uri uri, long sourceInMs, long durationMs, float volume, Transform transform) {
        this(uri, sourceInMs, durationMs, volume, transform, 1f, false);
    }

    public VideoSegment(Uri uri, long sourceInMs, long durationMs, float volume, Transform transform, float speed,
                        boolean smooth) {
        this.uri = uri;
        this.sourceInMs = sourceInMs;
        this.durationMs = durationMs;
        this.volume = volume;
        this.transform = transform;
        this.speed = speed;
        this.smooth = smooth;
    }
}
