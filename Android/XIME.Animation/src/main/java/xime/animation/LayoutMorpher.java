package xime.animation;

import android.view.ViewGroup;
import android.view.animation.PathInterpolator;

import androidx.transition.ArcMotion;
import androidx.transition.ChangeBounds;
import androidx.transition.ChangeImageTransform;
import androidx.transition.ChangeTransform;
import androidx.transition.Fade;
import androidx.transition.Transition;
import androidx.transition.TransitionManager;
import androidx.transition.TransitionSet;

public class LayoutMorpher {

    public static final int DEFAULT_DURATION = 350;

    public static void morph(ViewGroup root, Runnable task) {
        morph(root, DEFAULT_DURATION, task);
    }

    public static void morph(ViewGroup root, int duration, Runnable task) {
        if (root == null || task == null) return;
        TransitionManager.beginDelayedTransition(root, createMorphTransition(duration));
        task.run();
    }

    /**
     * The transition a card uses when it opens or closes.
     *
     * <p>It is the same one everywhere: the bounds, the transform and the
     * image transform move together on a curve that settles at the end, the
     * way the player card does. A transition that is started while another
     * one is running takes over from it, so the card turns around instead of
     * jumping.
     */
    public static Transition createContinuousMorph(int duration) {
        TransitionSet set = new TransitionSet();
        set.addTransition(new ChangeBounds());
        set.addTransition(new ChangeTransform());
        set.addTransition(new ChangeImageTransform());

        set.setOrdering(TransitionSet.ORDERING_TOGETHER);
        set.setDuration(duration);
        set.setInterpolator(new PathInterpolator(0.25f, 1.0f, 0.25f, 1.0f));

        return set;
    }

    /**
     * Continuous morph on the Compositor spring: the card overshoots slightly
     * and settles. Use a duration of about 480-560ms so the spring can finish.
     */
    public static Transition createSpringMorph(int duration, float dampingRatio) {
        Transition t = createContinuousMorph(duration);
        t.setInterpolator(new SpringCurve(dampingRatio));
        return t;
    }

    public static Transition createSpringMorph(int duration) {
        return createSpringMorph(duration, SpringCurve.BOUNCY);
    }

    public static Transition createMorphTransition() {
        return createMorphTransition(DEFAULT_DURATION);
    }

    public static Transition createMorphTransition(int duration) {
        TransitionSet set = new TransitionSet();
        set.addTransition(new ChangeBounds());
        set.addTransition(new ChangeTransform());
        set.addTransition(new ChangeImageTransform());
        set.addTransition(new Fade());
        
        set.setOrdering(TransitionSet.ORDERING_TOGETHER);
        set.setDuration(duration);
        set.setInterpolator(new PathInterpolator(0.4f, 0f, 0.2f, 1f));
        set.setPathMotion(new ArcMotion());

        // Enable matching by transitionName for cross-layout morphing
        set.setMatchOrder(Transition.MATCH_NAME, Transition.MATCH_ID, Transition.MATCH_INSTANCE);
        
        return set;
    }

    public static Transition createBounceTransition(int duration) {
        TransitionSet set = new TransitionSet();
        set.addTransition(new ChangeBounds());
        set.addTransition(new ChangeTransform());
        set.addTransition(new ChangeImageTransform());
        set.addTransition(new Fade());
        
        set.setOrdering(TransitionSet.ORDERING_TOGETHER);
        set.setDuration(duration);
        // Fast -> Linear -> Slow curve (FastOutSlowIn)
        set.setInterpolator(new PathInterpolator(0.4f, 0f, 0.2f, 1f));
        set.setPathMotion(new ArcMotion());

        set.setMatchOrder(Transition.MATCH_NAME, Transition.MATCH_ID, Transition.MATCH_INSTANCE);
        
        return set;
    }
}
