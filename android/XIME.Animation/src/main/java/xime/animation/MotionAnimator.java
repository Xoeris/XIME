package xime.animation;

import android.view.animation.Interpolator;

/**
 * A motion on a view, with the moves a card or a panel needs.
 *
 * <p>Like {@link Animator}, the moves are collected and turned into one
 * animation when the motion is started, and a view only ever has one motion
 * running: a new one takes the view over from the place it has reached.
 */
public class MotionAnimator extends Animator {

    protected MotionAnimator(Object target) {
        super(target);
    }

    public static MotionAnimator with(Object target) {
        return new MotionAnimator(target);
    }

    public MotionAnimator translationX(float translationX) {
        final android.view.ViewPropertyAnimator a = animator();
        if (a != null) a.translationX(translationX);
        return this;
    }

    public MotionAnimator translationY(float translationY) {
        final android.view.ViewPropertyAnimator a = animator();
        if (a != null) a.translationY(translationY);
        return this;
    }

    public MotionAnimator translationZ(float translationZ) {
        final android.view.ViewPropertyAnimator a = animator();
        if (a != null) a.translationZ(translationZ);
        return this;
    }

    public MotionAnimator rotation(float rotation) {
        final android.view.ViewPropertyAnimator a = animator();
        if (a != null) a.rotation(rotation);
        return this;
    }

    public MotionAnimator rotationX(float rotationX) {
        final android.view.ViewPropertyAnimator a = animator();
        if (a != null) a.rotationX(rotationX);
        return this;
    }

    public MotionAnimator rotationY(float rotationY) {
        final android.view.ViewPropertyAnimator a = animator();
        if (a != null) a.rotationY(rotationY);
        return this;
    }

    @Override
    public MotionAnimator curve(Interpolator interpolator) {
        super.curve(interpolator);
        return this;
    }

    @Override
    public MotionAnimator duration(long duration) {
        super.duration(duration);
        return this;
    }

    @Override
    public MotionAnimator alpha(float alpha) {
        super.alpha(alpha);
        return this;
    }

    @Override
    public MotionAnimator scaleX(float scale) {
        super.scaleX(scale);
        return this;
    }

    @Override
    public MotionAnimator scaleY(float scale) {
        super.scaleY(scale);
        return this;
    }

    @Override
    public MotionAnimator fluid() {
        super.fluid();
        return this;
    }
}
