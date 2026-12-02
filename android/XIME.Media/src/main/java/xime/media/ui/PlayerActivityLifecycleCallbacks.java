package xime.media.ui;

import android.app.Activity;
import android.app.Application;
import android.os.Bundle;
import android.view.View;

/** Keeps an app's shared MediaPlayerView available when navigating between activities. */
public final class PlayerActivityLifecycleCallbacks implements Application.ActivityLifecycleCallbacks {
    public interface PlayerHost {
        boolean isMediaPlayerVisible();
    }

    public static boolean isPlayerEnabled(Activity activity) {
        if (activity == null || activity.getClass().getSimpleName().endsWith("AuthActivity")) return false;
        // In Tablet Mode the first pane already has the player; a second one would sit on the other pane's footer.
        return activity instanceof PlayerHost && ((PlayerHost) activity).isMediaPlayerVisible()
                && !xime.ui.tablet.TabletModeManager.isSecondPane(activity);
    }

    public interface Host {
        boolean shouldShowPlayer(Activity activity);
        void showPlayer(Activity activity);
        void hidePlayer(Activity activity);
    }

    private final Host host;
    private final java.util.Set<Activity> resumed = java.util.Collections.newSetFromMap(new java.util.WeakHashMap<Activity, Boolean>());

    public PlayerActivityLifecycleCallbacks(Host host) {
        if (host == null) throw new IllegalArgumentException("host cannot be null");
        this.host = host;
    }

    @Override public void onActivityCreated(Activity activity, Bundle state) {}
    @Override public void onActivityStarted(Activity activity) {}

    @Override
    public void onActivityResumed(Activity activity) {
        resumed.add(activity);
        if (!isPlayerEnabled(activity) || !host.shouldShowPlayer(activity)) {
            host.hidePlayer(activity);
            return;
        }
        View decor = activity.getWindow() == null ? null : activity.getWindow().getDecorView();
        if (decor == null) return;
        decor.post(() -> {
            if (!resumed.contains(activity) || activity.isFinishing() || activity.isDestroyed()) return;
            if (isPlayerEnabled(activity) && host.shouldShowPlayer(activity)) host.showPlayer(activity);
            else host.hidePlayer(activity);
        });
    }

    @Override public void onActivityPaused(Activity activity) {
        resumed.remove(activity);
        host.hidePlayer(activity);
    }
    @Override public void onActivityStopped(Activity activity) {}
    @Override public void onActivitySaveInstanceState(Activity activity, Bundle state) {}
    @Override public void onActivityDestroyed(Activity activity) { resumed.remove(activity); }
}
