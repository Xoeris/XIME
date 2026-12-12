package xime.ui.menu;

import android.view.View;

import androidx.activity.ComponentActivity;
import androidx.activity.OnBackPressedCallback;

import com.google.android.material.navigation.NavigationBarView;

/** What the system's Back does on an app's main screen. */
public final class BackNavigation {
    private BackNavigation() {
    }

    /**
     * Back on another tab returns to the home tab; on the home tab it leaves the app as usual. Call this before
     * {@code super.onCreate}: callbacks added later are asked first, so selections, folders and players keep
     * precedence over changing tabs.
     *
     * @param navigationId the id of the screen's {@link FooterMenu} or Material navigation bar
     */
    public static void toHomeTab(ComponentActivity activity, int navigationId, int homeId) {
        activity.getOnBackPressedDispatcher().addCallback(activity, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                View navigation = activity.findViewById(navigationId);
                if (navigation instanceof FooterMenu && ((FooterMenu) navigation).getSelectedItemId() != homeId) {
                    ((FooterMenu) navigation).performItemSelection(homeId);
                } else if (navigation instanceof NavigationBarView
                        && ((NavigationBarView) navigation).getSelectedItemId() != homeId) {
                    ((NavigationBarView) navigation).setSelectedItemId(homeId);
                } else {
                    setEnabled(false);
                    activity.getOnBackPressedDispatcher().onBackPressed();
                    setEnabled(true);
                }
            }
        });
    }
}
