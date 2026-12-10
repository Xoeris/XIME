package xime.animation;

import android.view.animation.Interpolator;

/**
 * Underdamped spring from 0 to 1 over input 0..1, the same curve the Voltrix
 * Compositor uses for window open, maximize and snap. It overshoots a little,
 * settles, and is exactly 1 at the end.
 */
public class SpringCurve implements Interpolator {
    /** Window open and card expand: a visible bounce. */
    public static final float BOUNCY = 0.76f;
    /** Resize, maximize and snap: a firmer spring. */
    public static final float FIRM = 0.82f;
    /** Spring response times an animation spans; by then the spring is at rest. */
    private static final double SPAN = 1.45;

    private final double damping;
    private final boolean clamped;

    public SpringCurve() { this(BOUNCY); }

    public SpringCurve(float dampingRatio) { this(dampingRatio, false); }

    /** A clamped spring has the spring's quick rise and soft settle but never passes 1. */
    public SpringCurve(float dampingRatio, boolean clamped) {
        this.damping = Math.min(0.99, Math.max(0.1, dampingRatio));
        this.clamped = clamped;
    }

    /** Spring for layouts that cannot take overshoot. */
    public static SpringCurve clamped(float dampingRatio) { return new SpringCurve(dampingRatio, true); }

    @Override
    public float getInterpolation(float input) {
        if (input >= 1f) return 1f;
        if (input <= 0f) return 0f;
        double omega = 2.0 * Math.PI;
        double time = input * SPAN;
        double root = Math.sqrt(1.0 - damping * damping);
        double decay = Math.exp(-damping * omega * time);
        double phase = omega * root * time;
        float v = (float) (1.0 - decay * (Math.cos(phase) + damping / root * Math.sin(phase)));
        return clamped ? Math.min(1f, v) : v;
    }
}
