package xime.studio;

import android.net.Uri;

/** A range of a source video on the main track. Segments play back to back in list order. */
public final class VideoSegment {
    public final Uri uri;
    public final long sourceInMs;
    public final long durationMs;
    /** Volume of the video's own sound, 0..1. */
    public final float volume;

    public final Transform transform;

    public VideoSegment(Uri uri, long sourceInMs, long durationMs, float volume) {
        this(uri, sourceInMs, durationMs, volume, Transform.IDENTITY);
    }

    public VideoSegment(Uri uri, long sourceInMs, long durationMs, float volume, Transform transform) {
        this.transform = transform;
        this.uri = uri;
        this.sourceInMs = sourceInMs;
        this.durationMs = durationMs;
        this.volume = volume;
    }
}
