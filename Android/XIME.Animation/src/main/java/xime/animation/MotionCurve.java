package xime.animation;

import android.view.animation.Interpolator;
import android.view.animation.PathInterpolator;

public class MotionCurve {
    public static final Interpolator FLUID = new PathInterpolator(0.4f, 0f, 0.2f, 1f);

    /**
     * STANDARD — Standard Material-like curve.
     */
    public static final Interpolator STANDARD = new PathInterpolator(0.4f, 0f, 0.2f, 1f);

    /** Compositor-style bounce: overshoots a little and settles. */
    public static final Interpolator SPRING_BOUNCY = new SpringCurve(SpringCurve.BOUNCY);

    /** Compositor-style firm spring for resizes and state hops. */
    public static final Interpolator SPRING_FIRM = new SpringCurve(SpringCurve.FIRM);
}
