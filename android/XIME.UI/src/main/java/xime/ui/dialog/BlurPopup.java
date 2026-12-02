package xime.ui.dialog;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.ContextWrapper;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;

import androidx.core.content.ContextCompat;
import xime.ui.layout.BlurLayout;

import xime.R;

/**
 * Backdrop blur for popup windows. On Android 12+ the system blurs, live and on the GPU, whatever is behind
 * the window's rounded background. Where it cannot (older Android, blur switched off, or a GPU without it), a
 * {@link BlurLayout} blurs the Activity behind the popup; without an Activity the background is nearly opaque.
 */
public final class BlurPopup {
    private BlurPopup() {
    }

    /** Shows a dialog with its own panel on the blur, e.g. {@code BlurPopup.show(builder.create())}. */
    public static <T extends Dialog> T show(T dialog) {
        // The system only blurs translucent windows, and reads this when the window is first built.
        dialog.getContext().getTheme().applyStyle(R.style.XimeTranslucentWindow, true);
        dialog.show();
        apply(dialog, 0.35f);
        Window window = dialog.getWindow();
        if (window != null) {
            // The blur fills the whole window, so the side margin has to be outside the window.
            DisplayMetrics metrics = dialog.getContext().getResources().getDisplayMetrics();
            // The activity's window, not the display: in a split pane a wider popup is cut off.
            Activity host = activityOf(dialog.getContext());
            int room = host != null && host.getWindow().getDecorView().getWidth() > 0
                    ? host.getWindow().getDecorView().getWidth() : metrics.widthPixels;
            int width = Math.min(room - Math.round(32 * metrics.density),
                    Math.round(560 * metrics.density));
            window.setLayout(width, WindowManager.LayoutParams.WRAP_CONTENT);
        }
        return dialog;
    }

    public static void apply(Dialog dialog, float dim) {
        Window window = dialog.getWindow();
        if (window == null) {
            return;
        }
        Context context = dialog.getContext();
        float density = context.getResources().getDisplayMetrics().density;
        boolean night = isNight(context);
        boolean blur = Build.VERSION.SDK_INT >= 31
                && context.getSystemService(WindowManager.class).isCrossWindowBlurEnabled()
                && deviceCanBlurWindows();

        GradientDrawable shape = new GradientDrawable();
        shape.setColor(night ? (blur ? 0x99101016 : 0xF21C1C22) : (blur ? 0xB3FFFFFF : 0xF2F7F7FA));
        shape.setCornerRadius(24 * density);
        shape.setStroke(Math.max(1, Math.round(density)), night ? 0x26FFFFFF : 0x1A000000);
        window.setBackgroundDrawable(shape);
        window.setDimAmount(dim);
        if (blur) {
            window.setBackgroundBlurRadius(Math.round(24 * density));
        } else {
            blurActivityBehind(window, context, 24 * density);
        }
    }

    /**
     * Some tablets report window blur as enabled although their compositor cannot do it, and then draw the
     * backdrop sharp. This property is what the system's own check should have used.
     */
    private static boolean deviceCanBlurWindows() {
        try {
            Object value = Class.forName("android.os.SystemProperties").getMethod("get", String.class)
                    .invoke(null, "ro.surface_flinger.supports_background_blur");
            return !"0".equals(value);
        } catch (ReflectiveOperationException unreadable) {
            return true;
        }
    }

    /** Puts a panel under the popup's content that blurs the Activity. The window background stays as fallback. */
    private static void blurActivityBehind(Window window, Context context, float radius) {
        Activity activity = activityOf(context);
        if (activity == null) return;
        ViewGroup decor = (ViewGroup) window.getDecorView();
        if (decor.findViewWithTag(BlurPopup.class) != null) return;
        BlurLayout glass = new BlurLayout(context);
        glass.setTag(BlurPopup.class);
        glass.setCornerRadius(radius);
        glass.setBlurRootView(activity.getWindow().getDecorView());
        decor.addView(glass, 0, new FrameLayout.LayoutParams(-1, -1));
    }

    /** The Activity a view's or popup's context belongs to, or null. */
    public static Activity activityOf(Context context) {
        while (context instanceof ContextWrapper && !(context instanceof Activity)) {
            context = ((ContextWrapper) context).getBaseContext();
        }
        return context instanceof Activity ? (Activity) context : null;
    }

    /** Dark backdrop when the theme writes light text, whatever mode the system is in. */
    public static boolean isNight(Context context) {
        TypedValue text = new TypedValue();
        if (!context.getTheme().resolveAttribute(android.R.attr.textColorPrimary, text, true)) {
            return true;
        }
        int color = text.resourceId != 0 ? ContextCompat.getColor(context, text.resourceId) : text.data;
        return (Color.red(color) * 299 + Color.green(color) * 587 + Color.blue(color) * 114) / 1000 > 128;
    }
}
