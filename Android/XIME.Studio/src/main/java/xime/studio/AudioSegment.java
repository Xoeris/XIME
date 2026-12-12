package xime.studio;

import android.net.Uri;

/** A range of a source's sound (music, voiceover or a video's own audio) placed at a time on the timeline. */
public final class AudioSegment {
    public final Uri uri;
    public final long startMs;
    public final long sourceInMs;
    public final long durationMs;
    /** 0..1 */
    public final float volume;
    /** How fast the source plays; the pitch stays. {@code durationMs} is the length on the timeline. */
    public final float speed;
    /** HLIB voice tool: 0 none, 1 reduce noise, 2 enhance voice, 3 loudness, 4 isolate voice. */
    public int voiceTool = 0;

    public AudioSegment(Uri uri, long startMs, long sourceInMs, long durationMs, float volume) {
        this(uri, startMs, sourceInMs, durationMs, volume, 1f);
    }

    public AudioSegment(Uri uri, long startMs, long sourceInMs, long durationMs, float volume, float speed) {
        this.speed = speed;
        this.uri = uri;
        this.startMs = startMs;
        this.sourceInMs = sourceInMs;
        this.durationMs = durationMs;
        this.volume = volume;
    }
}
