package xime.ui.tablet;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.util.Log;
import android.util.Pair;
import android.view.View;

import androidx.window.embedding.ActivityEmbeddingController;
import androidx.window.embedding.ActivityFilter;
import androidx.window.embedding.DividerAttributes;
import androidx.window.embedding.EmbeddingAspectRatio;
import androidx.window.embedding.RuleController;
import androidx.window.embedding.SplitAttributes;
import androidx.window.embedding.SplitController;
import androidx.window.embedding.SplitPairFilter;
import androidx.window.embedding.SplitPairRule;
import androidx.window.embedding.SplitPlaceholderRule;
import androidx.window.embedding.SplitRule;

import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Shared side-by-side Tablet Mode manager for all Xoeris Android apps.
 * Uses AndroidX WindowManager Activity Embedding with Portrait & Landscape support
 * and a user-controllable Settings toggle.
 */
public final class TabletModeManager {

    private static final String TAG = "XoerisTabletMode";
    private static final String PREFS_NAME = "xoeris_tablet_mode";
    private static final String KEY_ENABLED = "tablet_mode_enabled";
    private static final int MIN_SPLIT_WIDTH_DP = 600;

    private static String sAppName = "Xoeris";
    private static Class<?> sPrimaryActivity;
    private static Class<?>[] sSecondaryActivities;
    private static List<Pair<Class<?>, Class<?>>> sChainedPairs;
    private static boolean sConfigured = false;

    private TabletModeManager() {}

    public static boolean isEnabled(Context context) {
        if (context == null) return true;
        SharedPreferences sp = context.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        return sp.getBoolean(KEY_ENABLED, true);
    }

    public static void setEnabled(Context context, boolean enabled) {
        if (context == null) return;
        SharedPreferences sp = context.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        sp.edit().putBoolean(KEY_ENABLED, enabled).apply();
        applyRules(context.getApplicationContext());
    }

    public static synchronized void configure(
            Context context,
            String appName,
            Class<?> primaryActivity,
            Class<?>[] secondaryActivities
    ) {
        configure(context, appName, primaryActivity, secondaryActivities, null);
    }

    public static synchronized void configure(
            Context context,
            String appName,
            Class<?> primaryActivity,
            Class<?>[] secondaryActivities,
            List<Pair<Class<?>, Class<?>>> chainedPairs
    ) {
        if (context == null || primaryActivity == null) return;
        sAppName = appName != null ? appName : "Xoeris";
        sPrimaryActivity = primaryActivity;
        sSecondaryActivities = secondaryActivities != null ? secondaryActivities : new Class<?>[0];
        sChainedPairs = chainedPairs;
        sConfigured = true;
        trackPrimary(context.getApplicationContext());
        applyRules(context.getApplicationContext());
    }

    private static java.lang.ref.WeakReference<Activity> sPrimary;
    private static boolean sTracking;

    /** The first pane's screen, if it has been shown. */
    static Activity primaryActivity() {
        return sPrimary == null ? null : sPrimary.get();
    }

    private static void trackPrimary(Context context) {
        if (sTracking || !(context instanceof android.app.Application)) return;
        sTracking = true;
        ((android.app.Application) context).registerActivityLifecycleCallbacks(
                new android.app.Application.ActivityLifecycleCallbacks() {
                    @Override public void onActivityResumed(Activity activity) {
                        if (sPrimaryActivity != null && sPrimaryActivity.isInstance(activity)) {
                            sPrimary = new java.lang.ref.WeakReference<>(activity);
                        }
                    }
                    @Override public void onActivityDestroyed(Activity activity) {
                        if (primaryActivity() == activity) sPrimary = null;
                    }
                    @Override public void onActivityCreated(Activity activity, android.os.Bundle state) { }
                    @Override public void onActivityStarted(Activity activity) {
                        onActivityResumed(activity);
                    }
                    @Override public void onActivityPaused(Activity activity) { }
                    @Override public void onActivityStopped(Activity activity) { }
                    @Override public void onActivitySaveInstanceState(Activity activity, android.os.Bundle out) { }
                });
    }

    public static synchronized void applyRules(Context context) {
        if (context == null) return;
        try {
            Context appCtx = context.getApplicationContext();
            SplitController splitController = SplitController.getInstance(appCtx);
            if (splitController.getSplitSupportStatus() != SplitController.SplitSupportStatus.SPLIT_AVAILABLE) {
                Log.d(TAG, "Activity Embedding not available on this device");
                return;
            }

            RuleController ruleController = RuleController.getInstance(appCtx);
            ruleController.clearRules();

            if (!isEnabled(appCtx) || !sConfigured || sPrimaryActivity == null) {
                Log.i(TAG, "Tablet Mode disabled or unconfigured — rules cleared");
                return;
            }

            String pkg = appCtx.getPackageName();
            ComponentName primaryComp = new ComponentName(pkg, sPrimaryActivity.getName());

            DividerAttributes divider = new DividerAttributes.DraggableDividerAttributes.Builder()
                    .setWidthDp(1)
                    .setColor(0xFF282830)
                    .build();

            SplitAttributes splitAttributes = new SplitAttributes.Builder()
                    .setSplitType(SplitAttributes.SplitType.ratio(0.42f))
                    .setLayoutDirection(SplitAttributes.LayoutDirection.LOCALE)
                    .setDividerAttributes(divider)
                    .build();

            // 1. Placeholder rule (only when app has secondary activities to display on right pane)
            if (sSecondaryActivities != null && sSecondaryActivities.length > 0) {
                Set<ActivityFilter> placeholderFilters = Collections.singleton(new ActivityFilter(primaryComp, null));
                Intent placeholderIntent = new Intent(appCtx, TabletPlaceholderActivity.class);
                placeholderIntent.putExtra(TabletPlaceholderActivity.EXTRA_APP_NAME, sAppName);

                SplitPlaceholderRule placeholderRule = new SplitPlaceholderRule.Builder(placeholderFilters, placeholderIntent)
                        .setMinWidthDp(MIN_SPLIT_WIDTH_DP)
                        .setMinSmallestWidthDp(0)
                        .setMinHeightDp(0)
                        .setMaxAspectRatioInPortrait(EmbeddingAspectRatio.ALWAYS_ALLOW)
                        .setMaxAspectRatioInLandscape(EmbeddingAspectRatio.ALWAYS_ALLOW)
                        .setSticky(false)
                        .setFinishPrimaryWithPlaceholder(SplitRule.FinishBehavior.ADJACENT)
                        .setDefaultSplitAttributes(splitAttributes)
                        .build();
                ruleController.addRule(placeholderRule);

                // 2. Primary -> Secondary activities split rule
                Set<SplitPairFilter> mainFilters = new HashSet<>();
                for (Class<?> sec : sSecondaryActivities) {
                    if (sec == null) continue;
                    mainFilters.add(new SplitPairFilter(
                            primaryComp,
                            new ComponentName(pkg, sec.getName()),
                            null
                    ));
                }
                if (!mainFilters.isEmpty()) {
                    SplitPairRule mainSplitRule = new SplitPairRule.Builder(mainFilters)
                            .setMinWidthDp(MIN_SPLIT_WIDTH_DP)
                            .setMinSmallestWidthDp(0)
                            .setMinHeightDp(0)
                            .setMaxAspectRatioInPortrait(EmbeddingAspectRatio.ALWAYS_ALLOW)
                            .setMaxAspectRatioInLandscape(EmbeddingAspectRatio.ALWAYS_ALLOW)
                            .setClearTop(true)
                            .setFinishPrimaryWithSecondary(SplitRule.FinishBehavior.NEVER)
                            .setFinishSecondaryWithPrimary(SplitRule.FinishBehavior.ALWAYS)
                            .setDefaultSplitAttributes(splitAttributes)
                            .build();
                    ruleController.addRule(mainSplitRule);
                }
            }

            // 3. Optional secondary -> secondary chaining
            if (sChainedPairs != null && !sChainedPairs.isEmpty()) {
                Set<SplitPairFilter> chainedFilters = new HashSet<>();
                for (Pair<Class<?>, Class<?>> pair : sChainedPairs) {
                    if (pair.first == null || pair.second == null) continue;
                    chainedFilters.add(new SplitPairFilter(
                            new ComponentName(pkg, pair.first.getName()),
                            new ComponentName(pkg, pair.second.getName()),
                            null
                    ));
                }
                if (!chainedFilters.isEmpty()) {
                    SplitPairRule chainedRule = new SplitPairRule.Builder(chainedFilters)
                            .setMinWidthDp(MIN_SPLIT_WIDTH_DP)
                            .setMinSmallestWidthDp(0)
                            .setMinHeightDp(0)
                            .setMaxAspectRatioInPortrait(EmbeddingAspectRatio.ALWAYS_ALLOW)
                            .setMaxAspectRatioInLandscape(EmbeddingAspectRatio.ALWAYS_ALLOW)
                            .setClearTop(false)
                            .setFinishPrimaryWithSecondary(SplitRule.FinishBehavior.NEVER)
                            .setFinishSecondaryWithPrimary(SplitRule.FinishBehavior.ADJACENT)
                            .setDefaultSplitAttributes(splitAttributes)
                            .build();
                    ruleController.addRule(chainedRule);
                }
            }

            Log.i(TAG, "Tablet Mode rules active for " + sAppName);
        } catch (Throwable t) {
            Log.w(TAG, "Failed to apply Tablet Mode rules", t);
        }
    }

    public static boolean isTabletSplitMode(Context context) {
        if (context == null || !isEnabled(context)) return false;
        try {
            int widthDp = context.getResources().getConfiguration().screenWidthDp;
            if (widthDp < MIN_SPLIT_WIDTH_DP) return false;
            return SplitController.getInstance(context.getApplicationContext())
                    .getSplitSupportStatus() == SplitController.SplitSupportStatus.SPLIT_AVAILABLE;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * Whether the activity sits in the second pane (right, or left in RTL languages). The first pane alone carries
     * the main footer and the mini player.
     */
    public static boolean isSecondPane(Activity activity) {
        if (!isEmbeddedSecondary(activity)) return false;
        View decor = activity.getWindow().getDecorView();
        int[] at = new int[2];
        decor.getLocationOnScreen(at);
        boolean rtl = decor.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
        return rtl ? at[0] == 0 : at[0] > 0;
    }

    public static boolean isEmbeddedSecondary(Activity activity) {
        if (activity == null) return false;
        if (sPrimaryActivity != null && sPrimaryActivity.isInstance(activity)) return false;
        if (activity instanceof TabletPlaceholderActivity) return true;
        try {
            return ActivityEmbeddingController.getInstance(activity).isActivityEmbedded(activity);
        } catch (Throwable ignored) {
            return false;
        }
    }
}
