package xime.media.ui;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ObjectAnimator;
import android.animation.PropertyValuesHolder;
import android.animation.ValueAnimator;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import androidx.transition.Transition;
import androidx.transition.TransitionSet;
import androidx.transition.TransitionValues;
import androidx.transition.Visibility;

/** Geometry-only content changes on the player's interactive timeline. */
final class PlayerContentMorph extends TransitionSet {
    PlayerContentMorph() {
        addTransition(new TextSize());
        addTransition(new ControlScale());
    }

    private static boolean inPlayer(View view) {
        while (!(view instanceof MediaPlayerView)) {
            if (!(view.getParent() instanceof View)) return false;
            view = (View) view.getParent();
        }
        return true;
    }

    private static final class TextSize extends Transition {
        private static final String SIZE = "xime:player:textSize";
        @Override public boolean isSeekingSupported() { return true; }
        @Override public String[] getTransitionProperties() { return new String[] {SIZE}; }
        @Override public void captureStartValues(TransitionValues v) { capture(v); }
        @Override public void captureEndValues(TransitionValues v) { capture(v); }
        private void capture(TransitionValues v) {
            if (v.view instanceof TextView && inPlayer(v.view))
                v.values.put(SIZE, ((TextView) v.view).getTextSize());
        }
        @Override public Animator createAnimator(ViewGroup root, TransitionValues start, TransitionValues end) {
            if (start == null || end == null || !start.values.containsKey(SIZE)
                    || !end.values.containsKey(SIZE)) return null;
            float from = (Float) start.values.get(SIZE), to = (Float) end.values.get(SIZE);
            if (from == to) return null;
            TextView text = (TextView) end.view;
            ValueAnimator animator = ValueAnimator.ofFloat(from, to);
            animator.addUpdateListener(a -> text.setTextSize(TypedValue.COMPLEX_UNIT_PX,
                    (float) a.getAnimatedValue()));
            return animator;
        }
    }

    private static final class ControlScale extends Visibility {
        @Override public boolean isSeekingSupported() { return true; }
        @Override public void captureStartValues(TransitionValues v) {
            if (inPlayer(v.view)) super.captureStartValues(v);
        }
        @Override public void captureEndValues(TransitionValues v) {
            if (inPlayer(v.view)) super.captureEndValues(v);
        }
        @Override public Animator onAppear(ViewGroup root, View view, TransitionValues start, TransitionValues end) {
            return scale(view, 0f, 1f);
        }
        @Override public Animator onDisappear(ViewGroup root, View view, TransitionValues start, TransitionValues end) {
            return scale(view, 1f, 0f);
        }
        private Animator scale(View view, float from, float to) {
            ObjectAnimator animator = ObjectAnimator.ofPropertyValuesHolder(view,
                    PropertyValuesHolder.ofFloat(View.SCALE_X, from, to),
                    PropertyValuesHolder.ofFloat(View.SCALE_Y, from, to));
            animator.addListener(new AnimatorListenerAdapter() {
                @Override public void onAnimationEnd(Animator animation, boolean reverse) {
                    view.setScaleX(1f);
                    view.setScaleY(1f);
                }
            });
            return animator;
        }
    }
}
