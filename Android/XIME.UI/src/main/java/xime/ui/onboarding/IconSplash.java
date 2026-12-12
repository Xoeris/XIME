package xime.ui.onboarding;

import android.app.Activity;
import android.app.ActivityOptions;
import android.content.Context;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CompoundButton;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.appcompat.widget.SwitchCompat;

import java.util.ArrayList;
import java.util.List;
import android.content.Intent;
import android.graphics.Path;
import android.graphics.drawable.AdaptiveIconDrawable;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.view.Gravity;
import android.widget.FrameLayout;
import android.widget.ImageView;

/** The launch screen of every app: its own icon uncovered by a Pixel Scan, then onboarding. */
public final class IconSplash {
    private static final int BACKGROUND = 0xFF0E0F12;
    private static final long SHOWN_MS = 1500L;

    private IconSplash() {}

    public static boolean enabled(Context context) {
        return context.getSharedPreferences("xoeris_splash", Context.MODE_PRIVATE).getBoolean("enabled", true);
    }

    public static void setEnabled(Context context, boolean enabled) {
        context.getSharedPreferences("xoeris_splash", Context.MODE_PRIVATE).edit().putBoolean("enabled", enabled).apply();
    }

    /** Adds a "Splash screen" row under another switch's row, styled like that row. */
    public static void addSettingAfter(View anchor) {
        if (anchor == null || !(anchor.getParent() instanceof ViewGroup)) return;
        ViewGroup model = (ViewGroup) anchor.getParent();
        if (!(model.getParent() instanceof ViewGroup)) return;
        ViewGroup list = (ViewGroup) model.getParent();
        Context context = anchor.getContext();
        List<TextView> texts = new ArrayList<>();
        collect(model, texts);
        LinearLayout row = new LinearLayout(context);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(model.getPaddingLeft(), model.getPaddingTop(), model.getPaddingRight(), model.getPaddingBottom());
        LinearLayout column = new LinearLayout(context);
        column.setOrientation(LinearLayout.VERTICAL);
        column.addView(label(context, "Splash screen", texts, 0));
        column.addView(label(context, "Show the icon animation when the app opens", texts, 1));
        row.addView(column, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        CompoundButton toggle;
        try {
            toggle = (CompoundButton) anchor.getClass().getConstructor(Context.class).newInstance(context);
        } catch (ReflectiveOperationException e) {
            toggle = new SwitchCompat(context);
        }
        bind(toggle);
        row.addView(toggle);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = Math.round(16 * context.getResources().getDisplayMetrics().density);
        list.addView(row, list.indexOfChild(model) + 1, params);
    }

    /** Makes a switch show and change the setting. */
    public static void bind(CompoundButton toggle) {
        toggle.setOnCheckedChangeListener(null);
        toggle.setChecked(enabled(toggle.getContext()));
        toggle.setOnCheckedChangeListener((button, checked) -> setEnabled(button.getContext(), checked));
    }

    private static void collect(View view, List<TextView> into) {
        if (view instanceof CompoundButton) return;
        if (view instanceof TextView) into.add((TextView) view);
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) collect(group.getChildAt(i), into);
        }
    }

    private static TextView label(Context context, String text, List<TextView> models, int index) {
        TextView label = new TextView(context);
        label.setText(text);
        if (index < models.size()) {
            TextView model = models.get(index);
            label.setTextColor(model.getTextColors());
            label.setTextSize(TypedValue.COMPLEX_UNIT_PX, model.getTextSize());
            label.setTypeface(model.getTypeface());
        }
        return label;
    }

    public static void show(Activity activity, Class<?> onboarding) {
        if (!enabled(activity)) {
            open(activity, onboarding);
            return;
        }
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
        if (PixelScan.supported()) {
            int accent = activity.getResources().getIdentifier("xoeris_accent", "color", activity.getPackageName());
            PixelScan scan = new PixelScan(activity, BACKGROUND, accent != 0 ? activity.getColor(accent) : 0xFFFFFFFF);
            // Exactly over the icon and cut to its shape, so the effect is never larger than the icon.
            Drawable drawable = icon.getDrawable();
            if (Build.VERSION.SDK_INT >= 26 && drawable instanceof AdaptiveIconDrawable) {
                drawable.setBounds(0, 0, size, size);
                scan.clipTo(new Path(((AdaptiveIconDrawable) drawable).getIconMask()));
            }
            root.addView(scan, new FrameLayout.LayoutParams(size, size, Gravity.CENTER));
        } else {
            icon.setAlpha(0f);
            icon.animate().alpha(1f).setDuration(600L).start();
        }
        root.postDelayed(() -> {
            if (!activity.isFinishing() && !activity.isDestroyed()) open(activity, onboarding);
        }, SHOWN_MS);
    }

    /** Onboarding without the animation, for when the splash is switched off. */
    public static void open(Activity activity, Class<?> onboarding) {
        activity.startActivity(new Intent(activity, onboarding),
                ActivityOptions.makeCustomAnimation(activity, android.R.anim.fade_in, 0).toBundle());
        activity.finish();
    }
}
