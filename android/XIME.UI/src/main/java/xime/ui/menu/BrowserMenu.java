package xime.ui.menu;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.util.AttributeSet;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.OvershootInterpolator;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.view.ViewCompat;

import xime.R;
import xime.haptic.HapticEngine;
import xime.graphics.blur.LegacyBlur;

import xime.ui.layout.Layout;
import xime.ui.layout.BlurLayout;
import xime.ui.layout.LinearLayout;
import xime.ui.view.ImageView;
import xime.ui.view.TextView;

/**
 * Browser-style bottom toolbar: back / forward / address-bar pill / duplicate-tab / add-tab,
 * hosted inside the same blurred-glass shell used by {@link FooterMenu} so browser chrome stays
 * visually consistent with the rest of the XIME-based apps.
 */
public class BrowserMenu extends Layout {
    private BlurLayout mGlassWrapper;
    private HapticEngine hapticEngine;
    private int inactiveColor;
    private int selectedIconColor;

    private ImageView backIcon;
    private ImageView forwardIcon;
    private TextView addressLabel;
    private ImageView duplicateIcon;
    private ImageView addIcon;

    private boolean backEnabled = false;
    private boolean forwardEnabled = false;

    private OnBrowserActionListener listener;

    public interface OnBrowserActionListener {
        void onBack();
        void onForward();
        void onAddressBarClick();
        void onDuplicateTab();
        void onAddTab();
    }

    public BrowserMenu(@NonNull Context context) {
        this(context, null);
    }

    public BrowserMenu(@NonNull Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public BrowserMenu(@NonNull Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);

        mGlassWrapper = new BlurLayout(context, attrs, defStyleAttr);
        super.addView(mGlassWrapper, new LayoutParams(-1, -1));

        this.hapticEngine = new HapticEngine(context);

        mGlassWrapper.setBlurType(BlurLayout.BlurType.GLASS);

        mGlassWrapper.setCornerRadius(dpToPx(32));

        boolean isDark = (context.getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES;
        if (isDark) {
            this.inactiveColor = Color.parseColor("#A0FFFFFF");
            this.selectedIconColor = ViewCompat.MEASURED_STATE_MASK;
        } else {
            this.inactiveColor = ViewCompat.MEASURED_STATE_MASK;
            this.selectedIconColor = Color.WHITE;
        }

        buildContent(context);
        applyDefaultTacticalLayout();
    }

    private void buildContent(Context context) {
        backIcon = createIconView(context, R.drawable.xoeris_arrow_back);
        backIcon.setOnClickListener(v -> {
            if (!backEnabled) return;
            if (hapticEngine != null) hapticEngine.onTap();
            if (listener != null) listener.onBack();
        });
        addView(backIcon, new LinearLayout.LayoutParams(0, -1, 1.0f));

        forwardIcon = createIconView(context, R.drawable.xoeris_arrow_forward);
        forwardIcon.setOnClickListener(v -> {
            if (!forwardEnabled) return;
            if (hapticEngine != null) hapticEngine.onTap();
            if (listener != null) listener.onForward();
        });
        addView(forwardIcon, new LinearLayout.LayoutParams(0, -1, 1.0f));

        Layout addressPill = new Layout(context);
        addressPill.setClickable(true);
        addressPill.setFocusable(true);

        LinearLayout addressContent = new LinearLayout(context);
        addressContent.setOrientation(LinearLayout.HORIZONTAL);
        addressContent.setGravity(Gravity.CENTER);

        ImageView micIcon = new ImageView(context);
        micIcon.setImageResource(R.drawable.xoeris_mic);
        micIcon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        micIcon.setImageTintList(ColorStateList.valueOf(this.inactiveColor));
        LinearLayout.LayoutParams micLp = new LinearLayout.LayoutParams(dpToPx(20), dpToPx(20));
        micLp.rightMargin = dpToPx(8);
        addressContent.addView(micIcon, micLp);

        addressLabel = new TextView(context);
        addressLabel.setText(context.getString(R.string.xoeris_browser_menu_address_hint));
        addressLabel.setTextColor(this.inactiveColor);
        addressLabel.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 15);
        addressContent.addView(addressLabel, new LinearLayout.LayoutParams(-2, -2));

        addressPill.addView(addressContent, new LayoutParams(-2, -2, 17));
        addressPill.setOnClickListener(v -> {
            if (hapticEngine != null) hapticEngine.onTap();
            if (listener != null) listener.onAddressBarClick();
        });
        LinearLayout.LayoutParams addressPillLp = new LinearLayout.LayoutParams(0, -1, 2.0f);
        addView(addressPill, addressPillLp);

        duplicateIcon = createIconView(context, R.drawable.xoeris_tab_duplicate);
        duplicateIcon.setOnClickListener(v -> {
            if (hapticEngine != null) hapticEngine.onTap();
            if (listener != null) listener.onDuplicateTab();
        });
        addView(duplicateIcon, new LinearLayout.LayoutParams(0, -1, 1.0f));

        addIcon = createIconView(context, R.drawable.xoeris_add);
        addIcon.setOnClickListener(v -> {
            if (hapticEngine != null) hapticEngine.onTap();
            if (listener != null) listener.onAddTab();
        });
        addView(addIcon, new LinearLayout.LayoutParams(0, -1, 1.0f));

        setBackEnabled(false);
        setForwardEnabled(false);
    }

    private ImageView createIconView(Context context, int drawableRes) {
        ImageView icon = new ImageView(context);
        icon.setImageResource(drawableRes);
        icon.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        icon.setImageTintList(ColorStateList.valueOf(this.inactiveColor));
        icon.setClickable(true);
        icon.setFocusable(true);
        icon.setOnTouchListener(new PressFeedbackTouchListener());
        return icon;
    }

    private static class PressFeedbackTouchListener implements OnTouchListener {
        @Override
        public boolean onTouch(View v, MotionEvent event) {
            switch (event.getAction()) {
                case MotionEvent.ACTION_DOWN:
                    v.animate().scaleX(0.85f).scaleY(0.85f).setDuration(150).start();
                    return false;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    v.animate().scaleX(1.0f).scaleY(1.0f).setDuration(200)
                            .setInterpolator(new OvershootInterpolator(2.0f)).start();
                    return false;
            }
            return false;
        }
    }

    private void applyDefaultTacticalLayout() {
        ViewGroup.LayoutParams params = getLayoutParams();
        if (params == null) return;

        params.width = ViewGroup.LayoutParams.MATCH_PARENT;

        if (params instanceof ViewGroup.MarginLayoutParams) {
            ViewGroup.MarginLayoutParams mlp = (ViewGroup.MarginLayoutParams) params;
            if (mlp.leftMargin == 0 && mlp.rightMargin == 0 && mlp.bottomMargin == 0) {
                int margin = dpToPx(16);
                mlp.setMargins(margin, margin, margin, margin);
            }
        }
    }

    @Override
    public void addView(View child, int index, ViewGroup.LayoutParams params) {
        if (mGlassWrapper != null && child != mGlassWrapper) {
            mGlassWrapper.addView(child, index, params);
        } else {
            super.addView(child, index, params);
        }
    }

    @Override
    public void removeAllViews() {
        if (mGlassWrapper != null) {
            mGlassWrapper.removeAllViews();
        } else {
            super.removeAllViews();
        }
    }

    @Override
    public int getChildCount() {
        return mGlassWrapper != null ? mGlassWrapper.getChildCount() : super.getChildCount();
    }

    @Override
    public View getChildAt(int index) {
        return mGlassWrapper != null ? mGlassWrapper.getChildAt(index) : super.getChildAt(index);
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int widthSize = View.MeasureSpec.getSize(widthMeasureSpec);
        int height = dpToPx(64);

        if (mGlassWrapper != null) {
            mGlassWrapper.measure(View.MeasureSpec.makeMeasureSpec(widthSize, MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY));
        }
        setMeasuredDimension(widthSize, height);
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        if (mGlassWrapper != null) {
            mGlassWrapper.layout(0, 0, r - l, b - t);
        }
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        setClipToPadding(false);
        setClipChildren(false);
        if (mGlassWrapper != null) {
            mGlassWrapper.setClipToPadding(false);
            mGlassWrapper.setClipChildren(false);
        }
        applyDefaultTacticalLayout();
        refreshTheme();
    }

    public void setBlurRootView(View view) {
        if (mGlassWrapper != null) {
            mGlassWrapper.setBlurRootView(view);
        }
    }

    public void refreshImmediately() {
        if (mGlassWrapper != null) {
            mGlassWrapper.refreshImmediately();
        }
    }

    public void refreshTheme() {
        boolean isDark = false;
        if (mGlassWrapper == null) return;

        LegacyBlur.ThemeMode myTheme = mGlassWrapper.getActiveTheme();
        if (myTheme == LegacyBlur.ThemeMode.DARK) {
            isDark = true;
        }

        if (isDark) {
            this.inactiveColor = Color.parseColor("#A0FFFFFF");
            this.selectedIconColor = ViewCompat.MEASURED_STATE_MASK;
        } else {
            this.inactiveColor = ViewCompat.MEASURED_STATE_MASK;
            this.selectedIconColor = Color.WHITE;
        }

        if (addressLabel != null) addressLabel.setTextColor(this.inactiveColor);
        setBackEnabled(this.backEnabled);
        setForwardEnabled(this.forwardEnabled);
        if (duplicateIcon != null) duplicateIcon.setImageTintList(ColorStateList.valueOf(this.inactiveColor));
        if (addIcon != null) addIcon.setImageTintList(ColorStateList.valueOf(this.inactiveColor));
    }

    public void setOnBrowserActionListener(OnBrowserActionListener listener) {
        this.listener = listener;
    }

    public void setAddressText(CharSequence text) {
        if (addressLabel != null) addressLabel.setText(text);
    }

    public void setBackEnabled(boolean enabled) {
        this.backEnabled = enabled;
        if (backIcon != null) {
            backIcon.setAlpha(enabled ? 1.0f : 0.4f);
            backIcon.setImageTintList(ColorStateList.valueOf(this.inactiveColor));
        }
    }

    public void setForwardEnabled(boolean enabled) {
        this.forwardEnabled = enabled;
        if (forwardIcon != null) {
            forwardIcon.setAlpha(enabled ? 1.0f : 0.4f);
            forwardIcon.setImageTintList(ColorStateList.valueOf(this.inactiveColor));
        }
    }

    public int getReservedHeight() {
        if (getVisibility() != VISIBLE) return 0;
        int h = getHeight() > 0 ? getHeight() : getMeasuredHeight();
        if (h <= 0) h = dpToPx(64);
        ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) getLayoutParams();
        int bottomMargin = lp != null ? lp.bottomMargin : 0;
        return h + bottomMargin;
    }

    private int dpToPx(int dp) {
        return (int) (dp * getResources().getDisplayMetrics().density);
    }
}
