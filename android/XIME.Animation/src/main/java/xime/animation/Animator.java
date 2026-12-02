package xime.animation;

import android.view.animation.Interpolator;

/**
 * A motion on a view.
 *
 * <p>The properties are collected and turned into one animation when the
 * motion is started, the same way the morph and the transitions of the
 * player work: one motion owns the view at a time.
 *
 * <p>A view only ever has one of these running. Starting a new one while
 * another is still going takes the view over - the running motion is
 * cancelled and the new one starts from the place the view has reached, so
 * the motion turns around instead of jumping back to where it started.
 */
public class Animator {

    protected final Object target;
    protected Interpolator interpolator;
    protected long duration = 300;
    /**
     * The animation that is going on for this view.
     *
     * <p>A view has one of these, so a new motion takes the place of the one
     * that was running.
     */
    private android.view.ViewPropertyAnimator animator;

    protected Animator(Object target) {
        this.target = target;
    }

    public static Animator with(Object target) {
        return new Animator(target);
    }

    /**
     * The animation of the view.
     *
     * <p>It is the view's own animator, so a motion that is started while
     * another one is running replaces it rather than running beside it.
     */
    protected android.view.ViewPropertyAnimator animator() {
        if (!(target instanceof android.view.View)) return null;
        if (this.animator == null) {
            this.animator = ((android.view.View) target).animate();
        }
        return this.animator;
    }

    public Animator curve(Interpolator interpolator) {
        this.interpolator = interpolator;
        return this;
    }

    public Animator duration(long duration) {
        this.duration = duration;
        return this;
    }

    public Animator alpha(float alpha) {
        final android.view.ViewPropertyAnimator a = animator();
        if (a != null) a.alpha(alpha);
        return this;
    }

    public Animator scaleX(float scale) {
        final android.view.ViewPropertyAnimator a = animator();
        if (a != null) a.scaleX(scale);
        return this;
    }

    public Animator scaleY(float scale) {
        final android.view.ViewPropertyAnimator a = animator();
        if (a != null) a.scaleY(scale);
        return this;
    }

    public Animator fluid() {
        this.interpolator = MotionCurve.FLUID;
        return this;
    }

    /**
     * Starts the motion.
     *
     * <p>Everything that was asked for moves together, and a motion that was
     * already running on the view is replaced by this one.
     */
    public void start() {
        final android.view.ViewPropertyAnimator a = animator();
        if (a == null) return;
        a.setDuration(duration);
        if (interpolator != null) a.setInterpolator(interpolator);
        a.start();
    }

    /** True while the view is moving. */
    public boolean isRunning() {
        return animator != null;
    }

    /** Stops the motion where it is. */
    public void cancel() {
        if (animator != null) animator.cancel();
    }

    public void popIn() {
        final android.view.ViewPropertyAnimator a = animator();
        if (a == null) return;
        final android.view.View v = (android.view.View) target;
        v.setAlpha(0f);
        v.setScaleX(0.8f);
        v.setScaleY(0.8f);
        a.alpha(1f).scaleX(1f).scaleY(1f)
                .setDuration(duration)
                .setInterpolator(interpolator)
                .start();
    }
}
