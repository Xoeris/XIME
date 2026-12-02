package xime.ui.menu;

import android.app.Activity;
import android.view.ViewGroup;
import android.view.animation.AccelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.LinearLayout;

import androidx.core.view.ViewCompat;

import xime.R;

/**
 * A second floating {@link FooterMenu} that pops in above the main one while there are options to show.
 * The main footer must sit in a vertical LinearLayout at the bottom of the screen.
 */
public class FooterActionBar {
    private final FooterMenu main;
    private FooterMenu bar;
    private android.view.ViewTreeObserver.OnGlobalLayoutListener paneListener;

    public FooterActionBar(FooterMenu main) {
        this.main = main;
    }

    /** Shows the options; does nothing while the bar is already up. */
    public void show(Activity activity, int menuRes, FooterMenu.OnItemSelectedListener listener) {
        if (bar != null || !(main.getParent() instanceof LinearLayout)) return;
        LinearLayout stack = (LinearLayout) main.getParent();
        float density = main.getResources().getDisplayMetrics().density;
        FooterMenu view = new FooterMenu(activity);
        view.setId(R.id.xoeris_action_bar);
        // Any id that is not -1 keeps the first option from being highlighted as if it were a tab.
        view.setSelectedItemId(android.view.View.NO_ID - 1);
        view.setMenu(menuRes);
        view.setOnItemSelectedListener(listener);
        int side = Math.round(16 * density);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.round(64 * density));
        params.setMargins(side, 0, side, Math.round(8 * density));
        stack.addView(view, stack.indexOfChild(main), params);
        // Attaching makes a footer add the navigation inset below itself; the main footer already has it.
        ViewCompat.setOnApplyWindowInsetsListener(view, (v, insets) -> insets);
        view.setBlurRootView(activity.findViewById(android.R.id.content));
        // When the main footer is hidden (second tablet pane), this bar takes its place instead of floating above it.
        paneListener = () -> {
            int bottom = main.getVisibility() == android.view.View.VISIBLE ? Math.round(8 * density) : -main.getHeight();
            if (params.bottomMargin == bottom) return;
            params.bottomMargin = bottom;
            view.setLayoutParams(params);
        };
        view.getViewTreeObserver().addOnGlobalLayoutListener(paneListener);
        view.setAlpha(0f);
        view.setScaleX(0.85f);
        view.setScaleY(0.85f);
        view.setTranslationY(24 * density);
        view.animate().alpha(1f).scaleX(1f).scaleY(1f).translationY(0f).setDuration(320)
                .setInterpolator(new OvershootInterpolator(1.4f)).start();
        bar = view;
    }

    public void hide() {
        FooterMenu view = bar;
        if (view == null) return;
        bar = null;
        view.getViewTreeObserver().removeOnGlobalLayoutListener(paneListener);
        view.setOnItemSelectedListener(null);
        view.setId(android.view.View.NO_ID);
        float density = view.getResources().getDisplayMetrics().density;
        view.animate().alpha(0f).scaleX(0.85f).scaleY(0.85f).translationY(24 * density).setDuration(200)
                .setInterpolator(new AccelerateInterpolator())
                .withEndAction(() -> {
                    if (view.getParent() instanceof ViewGroup) ((ViewGroup) view.getParent()).removeView(view);
                }).start();
    }
}
