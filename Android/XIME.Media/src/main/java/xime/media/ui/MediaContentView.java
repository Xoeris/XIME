package xime.media.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Movie;
import android.graphics.SurfaceTexture;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.widget.FrameLayout;
import xime.media.MediaFilePlaybackSession;
import xime.media.PlaybackSessionListener;
import xime.media.PlaybackSnapshot;

/** MPW's internal visual renderer; presentation and controls belong to MediaPlayerView. */
final class MediaContentView extends FrameLayout implements TextureView.SurfaceTextureListener {
    private final TextureView texture;
    private final View animation;
    /** Smooths slow motion; idle at normal speed. */
    private final FrameSmoother smoother;
    private MediaFilePlaybackSession session;
    private Surface surface;
    private Matrix contentTransform;
    private final PlaybackSessionListener listener = new PlaybackSessionListener() {
        @Override public void onSnapshotUpdated(PlaybackSnapshot snapshot) { post(MediaContentView.this::refresh); }
        @Override public void onSessionAvailabilityChanged(boolean available) { }
    };

    MediaContentView(Context context) {
        super(context);
        setBackgroundColor(Color.BLACK);
        texture = new TextureView(context);
        texture.setSurfaceTextureListener(this);
        addView(texture, new LayoutParams(-1, -1));
        smoother = new FrameSmoother(context, texture);
        addView(smoother, new LayoutParams(-1, -1));
        animation = new View(context) {
            @Override protected void onDraw(Canvas canvas) {
                if (session == null) return;
                Movie movie = session.getMovie();
                if (movie == null || movie.width() == 0 || movie.height() == 0) return;
                int duration = Math.max(1, movie.duration());
                movie.setTime((int) (session.position() % duration));
                float scale = Math.min(getWidth() / (float) movie.width(), getHeight() / (float) movie.height());
                canvas.save();
                if (contentTransform != null) canvas.concat(contentTransform);
                canvas.translate((getWidth() - movie.width() * scale) / 2f,
                        (getHeight() - movie.height() * scale) / 2f);
                canvas.scale(scale, scale);
                movie.draw(canvas, 0, 0);
                canvas.restore();
                if (session.getSnapshot().isPlaying) postInvalidateOnAnimation();
            }
        };
        addView(animation, new LayoutParams(-1, -1));
    }

    void setContentTransform(Matrix value) {
        contentTransform = value == null ? null : new Matrix(value);
        smoother.setContentTransform(contentTransform);
        fitVideo(); animation.invalidate();
    }

    void bind(MediaFilePlaybackSession next) {
        if (session != null) { session.removeListener(listener); session.clearSurface(this); }
        smoother.setActive(false);
        session = next;
        if (isAttachedToWindow() && session != null) session.addListener(listener);
        refresh();
    }
    private void refresh() {
        if (session == null) return;
        boolean video = session.getKind() == MediaFilePlaybackSession.Kind.VIDEO;
        texture.setVisibility(video ? VISIBLE : GONE);
        animation.setVisibility(session.getKind() == MediaFilePlaybackSession.Kind.GIF ? VISIBLE : GONE);
        if (video && surface != null && surface.isValid()) session.setSurface(this, surface);
        PlaybackSnapshot snapshot = session.getSnapshot();
        smoother.setActive(video && snapshot.isPlaying && snapshot.playbackSpeed < 0.99f);
        fitVideo();
        animation.invalidate();
    }
    private void fitVideo() {
        if (session == null) return;
        int width = texture.getWidth(), height = texture.getHeight();
        int videoWidth = session.getVideoWidth(), videoHeight = session.getVideoHeight();
        if (width <= 0 || height <= 0 || videoWidth <= 0 || videoHeight <= 0) return;
        float scale = Math.min(width / (float) videoWidth, height / (float) videoHeight);
        Matrix matrix = new Matrix();
        matrix.setScale(videoWidth * scale / width, videoHeight * scale / height, width / 2f, height / 2f);
        if (contentTransform != null) matrix.postConcat(contentTransform);
        texture.setTransform(matrix);
    }
    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (session != null) session.addListener(listener);
        refresh();
    }
    @Override protected void onDetachedFromWindow() {
        if (session != null) { session.removeListener(listener); session.clearSurface(this); }
        smoother.release();
        super.onDetachedFromWindow();
    }
    @Override public void onSurfaceTextureAvailable(SurfaceTexture value, int width, int height) {
        if (surface != null) surface.release();
        surface = new Surface(value); refresh();
    }
    @Override public void onSurfaceTextureSizeChanged(SurfaceTexture value, int width, int height) { fitVideo(); }
    @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture value) {
        if (session != null) session.clearSurface(this);
        if (surface != null) { surface.release(); surface = null; }
        return true;
    }
    @Override public void onSurfaceTextureUpdated(SurfaceTexture value) {
        if (session != null) smoother.onFrame(session.getVideoWidth(), session.getVideoHeight());
    }
}
