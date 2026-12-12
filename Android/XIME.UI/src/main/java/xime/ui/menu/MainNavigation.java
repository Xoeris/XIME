package xime.ui.menu;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import xime.ui.tablet.TabletModeManager;

import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

/**
 * The app's main footer on screens other than its home screen. The app declares it once in its manifest:
 * meta-data {@code xime.navigation.menu} (menu resource), {@code xime.navigation.home} (home activity class name)
 * and {@code xime.navigation.tab} (id of the tab to highlight). Tapping a tab returns home with
 * {@link #EXTRA_OPEN_TAB}.
 */
public final class MainNavigation {
    private MainNavigation() {
    }

    public static final String EXTRA_OPEN_TAB = "xime.open_tab";

    /** A screen with unsaved work asks the user before {@code leave} runs. */
    public interface LeaveGuard {
        void leaveThen(Runnable leave);
    }

    /** The configured footer, or null when the app declares none. */
    public static FooterMenu create(Activity activity) {
        Bundle meta;
        try {
            meta = activity.getPackageManager()
                    .getApplicationInfo(activity.getPackageName(), PackageManager.GET_META_DATA).metaData;
        } catch (PackageManager.NameNotFoundException e) {
            return null;
        }
        if (meta == null) return null;
        int menu = meta.getInt("xime.navigation.menu");
        String home = meta.getString("xime.navigation.home");
        if (menu == 0 || home == null) return null;
        FooterMenu footer = new FooterMenu(activity);
        // The same id as on the home screen, so a docked mini player treats this footer the same way.
        int id = activity.getResources().getIdentifier("bottom_navigation", "id", activity.getPackageName());
        if (id != 0) footer.setId(id);
        footer.setMenu(menu);
        footer.setSelectedItemId(meta.getInt("xime.navigation.tab"));
        footer.setOnItemSelectedListener(item -> {
            Runnable go = () -> activity.startActivity(new Intent()
                    .setClassName(activity, home)
                    .putExtra(EXTRA_OPEN_TAB, item.getItemId())
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP));
            if (activity instanceof LeaveGuard) ((LeaveGuard) activity).leaveThen(go);
            else go.run();
            return false;
        });
        // Checked on every layout: the pane an activity sits in is only known once shown, and can change.
        footer.getViewTreeObserver().addOnGlobalLayoutListener(() -> {
            int visibility = TabletModeManager.isSecondPane(activity) ? View.INVISIBLE : View.VISIBLE;
            if (footer.getVisibility() == visibility) return;
            footer.setVisibility(visibility);
            ViewCompat.requestApplyInsets(footer);
        });
        return footer;
    }

    /** Adds the footer under the activity's own layout. Call after {@code setContentView}. */
    public static void attach(Activity activity) {
        ViewGroup content = activity.findViewById(android.R.id.content);
        FooterMenu footer = create(activity);
        if (footer == null || content.getChildCount() == 0) return;
        // The screen keeps its own padding and insets; a wrapper makes room for the footer.
        View screen = content.getChildAt(0);
        content.removeView(screen);
        FrameLayout wrapper = new FrameLayout(activity);
        wrapper.setBackgroundColor(0xFF0F0F0F);
        wrapper.addView(screen, new FrameLayout.LayoutParams(-1, -1));
        content.addView(wrapper, 0, new FrameLayout.LayoutParams(-1, -1));

        float density = activity.getResources().getDisplayMetrics().density;
        LinearLayout stack = new LinearLayout(activity);
        stack.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, Math.round(64 * density));
        params.leftMargin = params.rightMargin = Math.round(16 * density);
        stack.addView(footer, params);
        content.addView(stack, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        footer.setBlurRootView(wrapper);

        // The footer steps aside for the keyboard.
        content.getViewTreeObserver().addOnGlobalLayoutListener(() -> {
            WindowInsetsCompat insets = ViewCompat.getRootWindowInsets(content);
            boolean typing = insets != null && insets.isVisible(WindowInsetsCompat.Type.ime());
            int visibility = typing ? View.GONE : View.VISIBLE;
            if (stack.getVisibility() != visibility) stack.setVisibility(visibility);
            int room = typing || footer.getVisibility() != View.VISIBLE ? 0 : stack.getHeight();
            if (wrapper.getPaddingBottom() != room) wrapper.setPadding(0, 0, 0, room);
        });
    }
}
