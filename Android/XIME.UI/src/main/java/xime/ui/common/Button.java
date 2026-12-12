package xime.ui.common;

import android.content.Context;
import android.os.Build;
import android.util.AttributeSet;
import com.google.android.material.button.MaterialButton;
import xime.R;
import xime.haptic.HapticEngine;

public class Button extends MaterialButton {
    private HapticEngine HapticEngine;
    private boolean hasExplicitTextColor;
    private boolean hasExplicitIconTint;

    public Button(Context context) {
        this(context, null);
    }

    public Button(Context context, AttributeSet attrs) {
        this(context, attrs, com.google.android.material.R.attr.materialButtonStyle);
    }

    public Button(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init(context, attrs, defStyleAttr);
    }

    private void init(Context context, AttributeSet attrs, int defStyleAttr) {
        HapticEngine = new HapticEngine(context);
        // Disable system haptics
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.CUPCAKE) {
            setHapticFeedbackEnabled(false);
        }

        // Detect explicit XML colors so we never override developer choice
        // (e.g. android:textColor / app:iconTint set for a destructive action).
        if (attrs != null) {
            hasExplicitTextColor = attrs.getAttributeValue(
                    "http://schemas.android.com/apk/res/android", "textColor") != null;
            hasExplicitIconTint = attrs.getAttributeValue(
                    "http://schemas.android.com/apk/res-auto", "iconTint") != null;
        }

        if (attrs != null) {
            android.content.res.TypedArray a = context.obtainStyledAttributes(attrs, xime.haptic.R.styleable.Trigger, defStyleAttr, 0);
            String text = a.getString(xime.haptic.R.styleable.Trigger_xoerisText);
            if (text != null) setText(text);
        
            int iconRes = a.getResourceId(xime.haptic.R.styleable.Trigger_xoerisTriggerIcon, 0);
            if (iconRes != 0) {
                setIconResource(iconRes);
            }
        
            a.recycle();
        }

        // Apply theme-aware colors after inflation when backgroundTint/style is resolved.
        post(this::applyThemedButtonColors);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        applyThemedButtonColors();
    }

    @Override
    protected void onConfigurationChanged(android.content.res.Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        applyThemedButtonColors();
    }

    /**
     * Fixes TextButton/OutlinedButton theming (e.g. "Reset to Default" invisible
     * as black-on-dark). Filled variants keep Material defaults (colorOnPrimary).
     * For transparent-background variants, picks brand colorPrimary when it has
     * enough contrast on the surface, otherwise falls back to colorOnSurface so
     * the button stays readable in both light and dark mode across all apps.
     */
    private void applyThemedButtonColors() {
        if (hasExplicitTextColor && hasExplicitIconTint) return;
        if (!isTextOrOutlinedVariant()) return;

        int contentColor = resolveReadableTextButtonColor();
        android.content.res.ColorStateList colors = buildButtonContentColors(contentColor);
        if (!hasExplicitTextColor) setTextColor(colors);
        if (!hasExplicitIconTint) setIconTint(colors);
    }

    private boolean isTextOrOutlinedVariant() {
        // OutlinedButton always has a stroke; TextButton and OutlinedButton share
        // a transparent background tint while Filled/Tonal/Elevated do not.
        if (getStrokeWidth() > 0) return true;
        try {
            android.content.res.ColorStateList bg = getBackgroundTintList();
            if (bg != null) {
                return android.graphics.Color.alpha(bg.getDefaultColor()) == 0;
            }
        } catch (Exception ignored) {
        }
        return false;
    }

    private int resolveReadableTextButtonColor() {
        int primary = resolveThemeColor(
                androidx.appcompat.R.attr.colorPrimary, 0xFFFFD600);
        int onSurface = resolveThemeColor(
                com.google.android.material.R.attr.colorOnSurface, isDarkMode() ? 0xFFE4E3DB : 0xFF191C1E);
        int surface = resolveThemeColor(
                com.google.android.material.R.attr.colorSurface, isDarkMode() ? 0xFF0F0F0F : 0xFFFCFCFF);

        // Prefer brand color when readable (dark mode yellow-on-dark ~12:1),
        // otherwise use onSurface (light mode yellow-on-white ~1.4:1 -> near-black).
        return contrastRatio(primary, surface) >= 3.0 ? primary : onSurface;
    }

    private boolean isDarkMode() {
        int night = getResources().getConfiguration().uiMode
                & android.content.res.Configuration.UI_MODE_NIGHT_MASK;
        return night == android.content.res.Configuration.UI_MODE_NIGHT_YES;
    }

    private int resolveThemeColor(int attr, int fallback) {
        try {
            android.util.TypedValue tv = new android.util.TypedValue();
            if (getContext().getTheme().resolveAttribute(attr, tv, true)) {
                if (tv.type >= android.util.TypedValue.TYPE_FIRST_COLOR_INT
                        && tv.type <= android.util.TypedValue.TYPE_LAST_COLOR_INT) {
                    return tv.data;
                }
                try {
                    return androidx.core.content.ContextCompat.getColor(getContext(), tv.resourceId);
                } catch (Exception ignored) {
                }
            }
        } catch (Exception ignored) {
        }
        return fallback;
    }

    private static android.content.res.ColorStateList buildButtonContentColors(int enabledColor) {
        int disabled = (enabledColor & 0x00FFFFFF) | 0x61000000;
        return new android.content.res.ColorStateList(
                new int[][]{new int[]{-android.R.attr.state_enabled}, new int[]{}},
                new int[]{disabled, enabledColor});
    }

    private static double contrastRatio(int fg, int bg) {
        double l1 = relativeLuminance(fg);
        double l2 = relativeLuminance(bg);
        double lighter = Math.max(l1, l2);
        double darker = Math.min(l1, l2);
        return (lighter + 0.05) / (darker + 0.05);
    }

    private static double relativeLuminance(int color) {
        double r = android.graphics.Color.red(color) / 255.0;
        double g = android.graphics.Color.green(color) / 255.0;
        double b = android.graphics.Color.blue(color) / 255.0;
        r = r <= 0.03928 ? r / 12.92 : Math.pow((r + 0.055) / 1.055, 2.4);
        g = g <= 0.03928 ? g / 12.92 : Math.pow((g + 0.055) / 1.055, 2.4);
        b = b <= 0.03928 ? b / 12.92 : Math.pow((b + 0.055) / 1.055, 2.4);
        return 0.2126 * r + 0.7152 * g + 0.0722 * b;
    }

    @Override
    public boolean performClick() {
        if (HapticEngine != null) {
            HapticEngine.onTap();
        }
        return super.performClick();
    }
}

