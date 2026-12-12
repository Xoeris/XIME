package xime.animation;

import android.app.Activity;
import android.view.View;
import android.view.ViewGroup;

/** Keeps an Activity morph's return target aligned with the currently selected item. */
public final class MorphReturnSource {
    private MorphReturnSource() {}

    /** Finds a source view by transition name in the originating Activity and updates the return morph. */
    public static boolean updateToTransitionName(Activity destination, String transitionName) {
        if (destination == null || transitionName == null || transitionName.isEmpty()) return false;
        Activity source = CardMorpher.getSourceActivity(destination);
        if (source == null || source.isFinishing() || source.isDestroyed()) return false;
        View root = CardMorpher.getSourceSearchRoot(destination);
        View match = root == null ? null : find(root, transitionName);
        if (match == null) match = find(source.getWindow().getDecorView(), transitionName);
        return match != null && CardMorpher.updateReturnSource(destination, match);
    }

    private static View find(View view, String transitionName) {
        if (transitionName.equals(view.getTransitionName())) return view;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                View match = find(group.getChildAt(i), transitionName);
                if (match != null) return match;
            }
        }
        return null;
    }
}
