package xime.ui.onboarding;

import android.app.Activity;
import android.app.ActivityOptions;
import android.content.Intent;
import android.view.Gravity;
import android.view.animation.OvershootInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;

/** The launch screen of every app: its own icon popping up, then a Pixel Scan into onboarding. */
public final class IconSplash {
    private static final int BACKGROUND = 0xFF0E0F12;
    private static final long SHOWN_MS = 800L;

    private IconSplash() {}

    public static void show(Activity activity, Class<?> onboarding) {
        float dp = activity.getResources().getDisplayMetrics().density;
        FrameLayout root = new FrameLayout(activity);
        root.setBackgroundColor(BACKGROUND);
        ImageView icon = new ImageView(activity);
        icon.setImageDrawable(activity.getApplicationInfo().loadIcon(activity.getPackageManager()));
        int size = Math.round(112 * dp);
        root.addView(icon, new FrameLayout.LayoutParams(size, size, Gravity.CENTER));
        activity.setContentView(root);
        activity.getWindow().setStatusBarColor(BACKGROUND);
        activity.getWindow().setNavigationBarColor(BACKGROUND);
        icon.setScaleX(0.3f);
        icon.setScaleY(0.3f);
        icon.setAlpha(0f);
        icon.animate().scaleX(1f).scaleY(1f).alpha(1f).setStartDelay(50L).setDuration(500L)
                .setInterpolator(new OvershootInterpolator(2f)).start();
        root.postDelayed(() -> {
            if (activity.isFinishing() || activity.isDestroyed()) return;
            PixelScan.capture(root);
            open(activity, onboarding);
        }, SHOWN_MS);
    }

    /** Onboarding without the animation, for apps where the user has switched the splash off. */
    public static void open(Activity activity, Class<?> onboarding) {
        // With a picture to scan away, the next screen must simply be there underneath it.
        int fade = PixelScan.supported() ? 0 : android.R.anim.fade_in;
        activity.startActivity(new Intent(activity, onboarding),
                ActivityOptions.makeCustomAnimation(activity, fade, 0).toBundle());
        activity.finish();
    }
}
