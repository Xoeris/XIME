package xime.ui.menu;

import android.view.Gravity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.TypedArray;
import android.graphics.Canvas;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;

import androidx.activity.ComponentActivity;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import xime.R;

import xime.core.theme.ThemeManager;
import xime.ui.layout.Layout;
import xime.ui.layout.BlurLayout;
import xime.ui.layout.BlurScrimView;
import xime.ui.layout.LinearLayout;
import xime.ui.layout.RelativeLayout;
import xime.graphics.blur.LegacyBlur;
import xime.ui.view.ImageView;
import xime.ui.view.TextView;
import xime.ui.bar.SearchBar;
import xime.ui.common.IconButton;

public class HeaderMenu extends Layout {
    private BlurLayout mGlassWrapper;
    private TextView bigTitle;
    private RelativeLayout bottomLayout;
    private LinearLayout startIconsContainer;
    private LinearLayout endIconsContainer;
    private int collapsedHeight;
    private int baseToolbarHeight;
    private int statusBarHeight;
    /** The glass sits flush with the top of the screen. */
    public static final int STYLE_FLAT = 1;
    /** The glass is a rounded card that floats below the status bar. */
    public static final int STYLE_FLOATING_CARD = 2;
    private int headerStyle = STYLE_FLOATING_CARD;
    /** How far the floating card is inset from the sides of the screen. */
    private static final int GLASS_SIDE_INSET_DP = 16;
    /** The corner radius of the floating card, matching the player card. */
    private static final int GLASS_CORNER_DP = 20;
    private SearchBar.OnSearchListener globalSearchListener;
    private boolean isCollapsed = false;
    private boolean isFixedCollapsed = false;
    private Integer customItemColor = null;
    private boolean isSearchExpanded = false;
    private int lastScrollY = -1;
    private View linkedSearchView;
    private boolean searchEnabledAttr = false;
    private IconButton searchIcon;
    private TextView smallTitle;
    private RelativeLayout toolbarContainer;
    private SearchBar toolbarSearchControl;
    private LinearLayout topLayout;
    private IconButton floatingMenuTrigger;
    private int[] linkedFloatingIcons;
    private FloatingMenu.OnLayerSelectedListener linkedFloatingListener;
    private FloatingMenu floatingOverlay;
    private Layout floatingContainer;

    /** ThemeManager listener — registered in onAttachedToWindow, removed in onDetachedFromWindow. */
    private final ThemeManager.OnThemeChangedListener mThemeListener = mode -> refreshTheme();
    private boolean contentScrollable = true;
    private boolean checkingScrollability;

    /**
     * Left-edge swipe (left-to-right) navigates back, like On Back Pressed.
     * Installed once per host activity on the decor view as a transparent,
     * never-consuming overlay, so large-title screens without a back button
     * stay navigable. All apps using HeaderMenu get this automatically.
     */
    private static final java.util.WeakHashMap<android.app.Activity, View> sSwipeBackOverlays = new java.util.WeakHashMap<>();

    private static final class SwipeBackOverlay extends android.widget.FrameLayout {
        private final java.lang.ref.WeakReference<android.app.Activity> activityRef;
        private final float density;
        private android.view.VelocityTracker velocityTracker;
        private float downX, downY;
        private long downTime;
        private int activePointer = -1;
        private boolean tracking;

        SwipeBackOverlay(Context context, android.app.Activity activity) {
            super(context);
            this.activityRef = new java.lang.ref.WeakReference<>(activity);
            this.density = context.getResources().getDisplayMetrics().density;
            setClickable(false);
            setFocusable(false);
        }

        @Override
        public boolean onInterceptTouchEvent(MotionEvent event) {
            // Observe only; steal the gesture only once it is unambiguously
            // a rightward fling, so lists, carousels and buttons keep working.
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    if (event.getX() <= 24f * density && !isOverHorizontalScroller(event)) {
                        tracking = true;
                        activePointer = event.getPointerId(0);
                        downX = event.getX();
                        downY = event.getY();
                        downTime = event.getEventTime();
                        if (velocityTracker == null) velocityTracker = android.view.VelocityTracker.obtain();
                        else velocityTracker.clear();
                        velocityTracker.addMovement(event);
                    }
                    return false;
                case MotionEvent.ACTION_POINTER_DOWN:
                    tracking = false;
                    recycleVelocity();
                    return false;
                case MotionEvent.ACTION_MOVE:
                    if (tracking) {
                        velocityTracker.addMovement(event);
                        int idx = event.findPointerIndex(activePointer);
                        if (idx < 0) { tracking = false; return false; }
                        float dx = event.getX(idx) - downX;
                        float dy = event.getY(idx) - downY;
                        if (dx < -8f * density || Math.abs(dy) > Math.max(dx, 0f) * 0.6f + 8f * density) {
                            tracking = false;
                        } else if (dx >= 48f * density) {
                            return true; // unambiguous back fling, take it
                        }
                    }
                    return false;
                default:
                    return false;
            }
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            // Only reached after onInterceptTouchEvent stole the gesture.
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_MOVE:
                    if (tracking && velocityTracker != null) velocityTracker.addMovement(event);
                    return true;
                case MotionEvent.ACTION_UP:
                    if (tracking) {
                        tracking = false;
                        int idx = event.findPointerIndex(activePointer);
                        if (idx >= 0 && velocityTracker != null) {
                            velocityTracker.addMovement(event);
                            velocityTracker.computeCurrentVelocity(1000);
                            float vx = velocityTracker.getXVelocity(activePointer);
                            float vy = velocityTracker.getYVelocity(activePointer);
                            float dx = event.getX(idx) - downX;
                            float dy = event.getY(idx) - downY;
                            long dt = event.getEventTime() - downTime;
                            if (dx >= 96f * density && Math.abs(dy) <= dx * 0.4f && dt <= 600L
                                    && vx >= 1200f && vx > 2f * Math.abs(vy)) {
                                triggerBackPressed();
                            }
                        }
                    }
                    recycleVelocity();
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    tracking = false;
                    recycleVelocity();
                    return true;
                default:
                    return super.onTouchEvent(event);
            }
        }

        private void recycleVelocity() {
            if (velocityTracker != null) {
                velocityTracker.recycle();
                velocityTracker = null;
            }
        }

        /** True when the touch lands on a view that scrolls horizontally:
         *  carousels, pagers and media rows keep the gesture, no back wins. */
        private boolean isOverHorizontalScroller(MotionEvent event) {
            android.app.Activity activity = activityRef.get();
            if (activity == null) return false;
            View content = activity.findViewById(android.R.id.content);
            if (!(content instanceof ViewGroup)) return false;
            return hitsHorizontalScroller((ViewGroup) content, event.getRawX(), event.getRawY());
        }

        private boolean hitsHorizontalScroller(ViewGroup root, float rawX, float rawY) {
            for (int i = root.getChildCount() - 1; i >= 0; i--) {
                View child = root.getChildAt(i);
                if (child == this || child == null || child.getVisibility() != View.VISIBLE) continue;
                int[] loc = new int[2];
                child.getLocationOnScreen(loc);
                if (rawX < loc[0] || rawX > loc[0] + child.getWidth()
                        || rawY < loc[1] || rawY > loc[1] + child.getHeight()) {
                    continue;
                }
                if (child.canScrollHorizontally(-1) || child.canScrollHorizontally(1)) return true;
                if (child instanceof ViewGroup && hitsHorizontalScroller((ViewGroup) child, rawX, rawY)) return true;
                return false;
            }
            return false;
        }

        private void triggerBackPressed() {
            android.app.Activity activity = activityRef.get();
            if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
            if (activity instanceof ComponentActivity) {
                ((ComponentActivity) activity).getOnBackPressedDispatcher().onBackPressed();
            } else {
                activity.onBackPressed();
            }
        }
    }

    private void installSwipeBack() {
        final android.app.Activity activity = getActivity();
        if (activity == null) return;
        synchronized (sSwipeBackOverlays) {
            if (sSwipeBackOverlays.containsKey(activity)) return;
            try {
                View decor = activity.getWindow().getDecorView();
                if (!(decor instanceof ViewGroup)) return;
                SwipeBackOverlay overlay = new SwipeBackOverlay(activity, activity);
                overlay.setLayoutParams(new ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT));
                ((ViewGroup) decor).addView(overlay);
                sSwipeBackOverlays.put(activity, overlay);
            } catch (Exception ignored) {}
        }
    }

    public HeaderMenu(@NonNull Context context) {
        this(context, null);
    }

    public HeaderMenu(@NonNull Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public HeaderMenu(@NonNull Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init(context, attrs);
    }

    private boolean titleBetweenSides = false;

    private void init(Context context, AttributeSet attrs) {
        mGlassWrapper = new BlurLayout(context, attrs);
        super.addView(mGlassWrapper, new LayoutParams(-1, -1));

        mGlassWrapper.setBlurType(BlurLayout.BlurType.GLASS);
        mGlassWrapper.setBlurRadius(18.0f);
        // Floating card geometry is applied after attributes are read.
        mGlassWrapper.setTopCornerRadius(dpToPx(GLASS_CORNER_DP));
        mGlassWrapper.setBottomCornerRadius(dpToPx(GLASS_CORNER_DP));
        setBackgroundColor(0);
        setElevation(0.0f);

        String bigTitleText = null;
        if (attrs != null) {
            TypedArray a = context.obtainStyledAttributes(attrs, R.styleable.HeaderMenu);
            try {
                this.searchEnabledAttr = a.getBoolean(R.styleable.HeaderMenu_xoerisSearchEnabled, false);
                bigTitleText = a.getString(R.styleable.HeaderMenu_xoerisBigTitle);
                this.headerStyle = a.getInt(R.styleable.HeaderMenu_xoerisHeaderStyle, STYLE_FLOATING_CARD);
            } finally {
                a.recycle();
            }
        }

        this.statusBarHeight = getStatusBarHeight(context);
        this.baseToolbarHeight = dpToPx(56);
        this.collapsedHeight = this.baseToolbarHeight + this.statusBarHeight;

        // Expanded Layout
        this.topLayout = new xime.ui.layout.LinearLayout(context);
        this.topLayout.setPadding(dpToPx(24), 0, dpToPx(24), 0);
        this.topLayout.setGravity(android.view.Gravity.START | android.view.Gravity.CENTER_VERTICAL);

        this.bigTitle = new TextView(context);
        this.bigTitle.setTextSize(26.0f);
        this.bigTitle.setTypeface(Typeface.DEFAULT_BOLD);
        this.bigTitle.setTextColor(context.getColor(R.color.xoeris_text_primary));
        if (bigTitleText != null) this.bigTitle.setText(bigTitleText);

        this.topLayout.addView(this.bigTitle, new android.widget.LinearLayout.LayoutParams(-2, -2));
        
        // Fix: Use the same total height as collapsed view and use padding for status bar safety
        this.topLayout.setPadding(dpToPx(24), statusBarHeight, dpToPx(24), 0);
        LayoutParams topLp = new LayoutParams(-1, this.collapsedHeight);
        mGlassWrapper.addView(this.topLayout, topLp);

        // Collapsed Layout
        this.bottomLayout = new RelativeLayout(context);
        LayoutParams bottomLp = new LayoutParams(-1, this.collapsedHeight);

        this.toolbarContainer = new RelativeLayout(context);
        this.toolbarContainer.setId(View.generateViewId());
        RelativeLayout.LayoutParams containerLp = new RelativeLayout.LayoutParams(-1, baseToolbarHeight);
        containerLp.topMargin = statusBarHeight;

        this.startIconsContainer = new LinearLayout(context);
        this.startIconsContainer.setId(View.generateViewId());
        this.startIconsContainer.setOrientation(LinearLayout.HORIZONTAL);
        this.startIconsContainer.setGravity(android.view.Gravity.CENTER_VERTICAL | android.view.Gravity.START);
        RelativeLayout.LayoutParams sicLp = new RelativeLayout.LayoutParams(-2, -1);
        sicLp.addRule(RelativeLayout.ALIGN_PARENT_START);
        this.toolbarContainer.addView(this.startIconsContainer, sicLp);

        this.endIconsContainer = new LinearLayout(context);
        this.endIconsContainer.setId(View.generateViewId());
        this.endIconsContainer.setOrientation(LinearLayout.HORIZONTAL);
        this.endIconsContainer.setGravity(android.view.Gravity.CENTER_VERTICAL | android.view.Gravity.END);
        RelativeLayout.LayoutParams eicLp = new RelativeLayout.LayoutParams(-2, -1);
        eicLp.addRule(RelativeLayout.ALIGN_PARENT_END);
        this.toolbarContainer.addView(this.endIconsContainer, eicLp);

        this.smallTitle = new TextView(context);
        this.smallTitle.setTextSize(17.0f);
        this.smallTitle.setTypeface(Typeface.DEFAULT_BOLD);
        this.smallTitle.setGravity(17);
        this.smallTitle.setAlpha(0.0f);
        this.smallTitle.setTextColor(context.getColor(R.color.xoeris_text_primary));
        this.smallTitle.setSingleLine(true);
        this.smallTitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
        this.smallTitle.setMaxLines(1);
        this.smallTitle.setVisibility(GONE);
        if (bigTitleText != null) this.smallTitle.setText(bigTitleText);

        // Give the title a stable, full-width centering box. A wrap-content
        // TextView centered beside asymmetric toolbar icons can be measured
        // against the remaining width by some RelativeLayout implementations,
        // which clips short titles and shifts them when the header changes state.
        RelativeLayout.LayoutParams smallTitleLp = new RelativeLayout.LayoutParams(-1, -2);
        smallTitleLp.addRule(RelativeLayout.CENTER_IN_PARENT);
        smallTitleLp.leftMargin = dpToPx(56);
        smallTitleLp.rightMargin = dpToPx(56);
        this.toolbarContainer.addView(this.smallTitle, smallTitleLp);

        if (this.searchEnabledAttr) ensureSearchIconExists();

        // The trigger of the floating menu is not made here. Only one icon
        // fits on each side of the header, and the back button is the one
        // that belongs there. The trigger is made when a screen asks for a
        // floating menu, and it goes to the side that is still free.

        this.bottomLayout.addView(this.toolbarContainer, containerLp);
        mGlassWrapper.addView(this.bottomLayout, bottomLp);
        this.bottomLayout.setVisibility(GONE);
    }

    @Override
    public void draw(Canvas canvas) {
        // While a glass panel is capturing its backdrop, nothing of ours may
        // be drawn. Our own content would end up copied into the backdrop and
        // then blurred, which washes the panel out and hides the rim that is
        // supposed to sit on its edge.
        if (getGlassCaptureDepth() > 0) return;
        super.draw(canvas);
    }

    /**
     * Selects the look of the header.
     *
     * <p>{@link #STYLE_FLAT} keeps the glass flush with the top of the
     * screen. {@link #STYLE_FLOATING_CARD} turns it into a rounded card that
     * floats below the status bar, the way the player card does.
     */
    public void setHeaderStyle(int style) {
        this.headerStyle = style;
        if (isAttachedToWindow()) {
            applyGlassGeometry(style == STYLE_FLOATING_CARD
                    && !(getParent() instanceof BlurLayout));
        }
    }

    /** The look the header is currently using. */
    public int getHeaderStyle() {
        return this.headerStyle;
    }

    /**
     * Turns the glass panel into a floating card, the way the cards in the
     * launcher do.
     *
     * <p>The light on a glass panel is strongest at its top left corner, so a
     * panel that is flush with the edge of the display loses the brightest
     * part of its rim, and the edge that is actually on screen is the faint
     * one. Floating the panel - inset from the sides, starting below the
     * status bar, rounded on every corner - puts that corner back where it
     * can be seen.
     *
     * <p>The content does not move: the panel moves down by the status bar
     * and the content moves up by the same amount.
     */
    private void applyGlassGeometry(boolean floating) {
        if (mGlassWrapper == null) return;

        final LayoutParams glassLp = (LayoutParams) mGlassWrapper.getLayoutParams();
        if (glassLp != null) {
            glassLp.leftMargin = floating ? dpToPx(GLASS_SIDE_INSET_DP) : 0;
            glassLp.rightMargin = floating ? dpToPx(GLASS_SIDE_INSET_DP) : 0;
            glassLp.topMargin = floating ? this.statusBarHeight : 0;
            mGlassWrapper.setLayoutParams(glassLp);
        }

        if (floating) {
            mGlassWrapper.setCornerRadius(dpToPx(GLASS_CORNER_DP));
        } else {
            mGlassWrapper.setTopCornerRadius(0f);
            mGlassWrapper.setBottomCornerRadius(dpToPx(28));
        }

        final int contentHeight = floating ? this.baseToolbarHeight : this.collapsedHeight;
        if (this.topLayout != null) {
            // The title is centred in the toolbar row, so the padding above it
            // is only the space the status bar takes up. Anything more and the
            // title sits below the middle of the bar.
            this.topLayout.setPadding(dpToPx(24),
                    floating ? 0 : this.statusBarHeight,
                    dpToPx(24), 0);
            final LayoutParams lp = (LayoutParams) this.topLayout.getLayoutParams();
            if (lp != null) {
                lp.height = contentHeight;
                this.topLayout.setLayoutParams(lp);
            }
        }
        if (this.bottomLayout != null) {
            final LayoutParams lp = (LayoutParams) this.bottomLayout.getLayoutParams();
            if (lp != null) {
                lp.height = contentHeight;
                this.bottomLayout.setLayoutParams(lp);
            }
        }
        if (this.toolbarContainer != null) {
            final ViewGroup.MarginLayoutParams lp =
                    (ViewGroup.MarginLayoutParams) this.toolbarContainer.getLayoutParams();
            if (lp != null) {
                lp.topMargin = floating ? 0 : this.statusBarHeight;
                this.toolbarContainer.setLayoutParams(lp);
            }
        }
        requestLayout();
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
        // A header that sits inside another glass panel - the one in the queue
        // sheet - is already part of a floating surface, so it stays flush.
        // Everything else follows the style it was given.
        applyGlassGeometry(this.headerStyle == STYLE_FLOATING_CARD
                && !(getParent() instanceof BlurLayout));
        refreshTheme();
        try {
            ThemeManager.get().addListener(mThemeListener);
        } catch (IllegalStateException ignored) {
            // ThemeManager not yet initialised, refreshTheme() above used BlurLayout fallback.
        }
        installSwipeBack();
        getViewTreeObserver().addOnGlobalLayoutListener(scrollabilityLayoutListener);
        post(this::refreshContentScrollability);
    }

    @Override
    protected void onDetachedFromWindow() {
        if (getViewTreeObserver().isAlive()) {
            getViewTreeObserver().removeOnGlobalLayoutListener(scrollabilityLayoutListener);
        }
        super.onDetachedFromWindow();
        try {
            ThemeManager.get().removeListener(mThemeListener);
        } catch (IllegalStateException ignored) {}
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

    /**
     * Freezes the backdrop while a screen transition is running. The screen
     * behind the panel is hidden for the length of a morph, so a capture made
     * during it would hold nothing; the panel keeps the picture taken before
     * the morph instead of losing it.
     */
    public void setPauseUpdates(boolean pause) {
        if (mGlassWrapper != null) {
            mGlassWrapper.setPauseUpdates(pause);
        }
    }

    public void refreshTheme() {
        if (mGlassWrapper == null) return;
        boolean isDark;
        try {
            isDark = ThemeManager.get().isDark();
        } catch (IllegalStateException e) {
            // ThemeManager not yet initialised — fall back to BlurLayout's own state.
            isDark = mGlassWrapper.getActiveTheme() == LegacyBlur.ThemeMode.DARK;
        }
        int primaryColor = (this.customItemColor != null)
                ? this.customItemColor
                : getContext().getColor(isDark ? R.color.xoeris_text_primary : android.R.color.black);
        setTitleColor(primaryColor);

        applyTintToContainer(this.startIconsContainer, primaryColor);
        applyTintToContainer(this.endIconsContainer, primaryColor);
    }

    private void applyTintToContainer(ViewGroup container, int color) {
        if (container == null) return;
        ColorStateList csl = ColorStateList.valueOf(color);
        for (int i = 0; i < container.getChildCount(); i++) {
            View child = container.getChildAt(i);
            if (child instanceof ImageView) {
                ((ImageView) child).setImageTintList(csl);
            }
        }
    }

    private void ensureSearchIconExists() {
        if (this.searchIcon != null) return;
        this.searchIcon = new IconButton(getContext());
        this.searchIcon.setImageResource(R.drawable.xoeris_search);
        this.searchIcon.setAlpha(0.0f);
        this.searchIcon.setVisibility(GONE);
        this.searchIcon.setId(View.generateViewId());
        this.searchIcon.setBackground(null);
        this.searchIcon.setPadding(dpToPx(8), dpToPx(8), dpToPx(8), dpToPx(8));
        this.searchIcon.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        
        RelativeLayout.LayoutParams siLp = new RelativeLayout.LayoutParams(dpToPx(40), dpToPx(40));
        siLp.setMarginEnd(dpToPx(16));
        
        this.searchIcon.setOnClickListener(v -> {
            if (!this.isSearchExpanded) expandSearch();
            else collapseSearch();
        });
        addToolbarView(this.searchIcon, true, siLp);
    }

    private void ensureFloatingMenuTriggerExists() {
        if (this.floatingMenuTrigger != null) return;
        this.floatingMenuTrigger = new IconButton(getContext());
        this.floatingMenuTrigger.setAlpha(0.0f);
        this.floatingMenuTrigger.setVisibility(GONE);
        this.floatingMenuTrigger.setId(View.generateViewId());
        this.floatingMenuTrigger.setBackground(null);
        this.floatingMenuTrigger.setPadding(0, 0, 0, 0);
        this.floatingMenuTrigger.setScaleType(ImageView.ScaleType.CENTER_INSIDE);

        RelativeLayout.LayoutParams faLp = new RelativeLayout.LayoutParams(dpToPx(40), dpToPx(40));

        this.floatingMenuTrigger.setOnTouchListener(new OnTouchListener() {
            private final android.os.Handler handler = new android.os.Handler(android.os.Looper.getMainLooper());
            private boolean isLongPressTriggered = false;
            private final Runnable longPressRunnable = () -> {
                if (linkedFloatingIcons != null) {
                    isLongPressTriggered = true;
                    showFloating(linkedFloatingIcons.length, 0, linkedFloatingListener);
                }
            };

            @Override
            public boolean onTouch(View v, android.view.MotionEvent event) {
                switch (event.getAction()) {
                    case android.view.MotionEvent.ACTION_DOWN:
                        if (v.getParent() != null) {
                            v.getParent().requestDisallowInterceptTouchEvent(true);
                        }
                        isLongPressTriggered = false;
                        handler.postDelayed(longPressRunnable, 500);
                        v.animate().scaleX(0.85f).scaleY(0.85f).setDuration(150).start();
                        return true;
                    case android.view.MotionEvent.ACTION_UP:
                    case android.view.MotionEvent.ACTION_CANCEL:
                        if (v.getParent() != null) {
                            v.getParent().requestDisallowInterceptTouchEvent(false);
                        }
                        handler.removeCallbacks(longPressRunnable);
                        v.animate().scaleX(1.0f).scaleY(1.0f).setDuration(200).start();
                        if (isLongPressTriggered) {
                            int selected = floatingOverlay != null && floatingOverlay.isAnchorSelected() ? 0 : (floatingOverlay != null ? floatingOverlay.getSelectedLayer() : 0);
                            if (floatingOverlay != null && linkedFloatingListener != null && !floatingOverlay.isAnchorSelected()) {
                                linkedFloatingListener.onLayerSelected(selected);
                            }
                            hideFloating();
                        } else if (event.getAction() == android.view.MotionEvent.ACTION_UP) {
                            v.performClick();
                        }
                        return true;
                    case android.view.MotionEvent.ACTION_MOVE:
                        if (isLongPressTriggered && floatingOverlay != null) {
                            int[] fLoc = new int[2];
                            floatingOverlay.getLocationOnScreen(fLoc);
                            float fCenterX = fLoc[0] + (floatingOverlay.getWidth() / 2.0f);
                            float fCenterY = fLoc[1] + (floatingOverlay.getHeight() / 2.0f);
                            floatingOverlay.updateSelectionByTouch(event.getRawX() - fCenterX, event.getRawY() - fCenterY);
                        }
                        return true;
                }
                return false;
            }
        });

        addToolbarView(this.floatingMenuTrigger, true, faLp);
    }

    /**
     * The press-and-hold menu opened for another view's gesture: follow it with {@link #updateFloatingMenuTouch} and
     * end it with {@link #finishFloatingMenuTouch}.
     *
     * @param current the option in force, highlighted first so that letting go without moving keeps it
     */
    public void showFloatingMenu(int[] radialIcons, int current, FloatingMenu.OnLayerSelectedListener listener) {
        this.linkedFloatingIcons = radialIcons;
        this.linkedFloatingListener = listener;
        showFloating(radialIcons.length, current, listener);
    }

    public void showFloatingMenu(int iconRes, int[] radialIcons, FloatingMenu.OnLayerSelectedListener listener) {
        this.linkedFloatingIcons = radialIcons;
        this.linkedFloatingListener = listener;
        if (radialIcons != null) {
            showFloating(radialIcons.length, 0, listener);
        }
    }

    public void updateFloatingMenuTouch(float rawX, float rawY) {
        if (floatingOverlay != null) {
            int[] fLoc = new int[2];
            floatingOverlay.getLocationOnScreen(fLoc);
            float fCenterX = fLoc[0] + (floatingOverlay.getWidth() / 2.0f);
            float fCenterY = fLoc[1] + (floatingOverlay.getHeight() / 2.0f);
            floatingOverlay.updateSelectionByTouch(rawX - fCenterX, rawY - fCenterY);
        }
    }

    public void finishFloatingMenuTouch() {
        if (floatingOverlay != null) {
            int selected = floatingOverlay.isAnchorSelected() ? 0 : floatingOverlay.getSelectedLayer();
            if (linkedFloatingListener != null && !floatingOverlay.isAnchorSelected()) {
                linkedFloatingListener.onLayerSelected(selected);
            }
            hideFloating();
        }
    }

    private void showFloating(int totalLayers, int currentLayer, FloatingMenu.OnLayerSelectedListener listener) {
        android.app.Activity activity = getActivity();
        if (activity == null) return;

        ViewGroup root = (ViewGroup) activity.getWindow().getDecorView();
        floatingContainer = new Layout(getContext());
        floatingContainer.setBackgroundColor(android.graphics.Color.TRANSPARENT);
        floatingContainer.setAlpha(0.0f);

        BlurScrimView scrim = new BlurScrimView(getContext());
        scrim.capture(root);
        floatingContainer.addView(scrim, new LayoutParams(-1, -1));

        int menuSize = dpToPx(280);

        floatingOverlay = new FloatingMenu(getContext(), totalLayers, currentLayer, android.graphics.Color.BLUE, linkedFloatingIcons, layer -> {});

        View blurRoot = activity.findViewById(android.R.id.content);
        if (blurRoot != null) floatingOverlay.setBlurRootView(blurRoot);

        Layout.LayoutParams lp = new Layout.LayoutParams(menuSize, menuSize, android.view.Gravity.CENTER);

        floatingContainer.addView(floatingOverlay, lp);
        root.addView(floatingContainer, new ViewGroup.LayoutParams(-1, -1));
        // A header inside an overlay (the fullscreen player) sits high in the window: the menu must go above it.
        View screen = this;
        while (screen.getParent() instanceof View && screen.getParent() != root) screen = (View) screen.getParent();
        floatingContainer.setTranslationZ(screen.getZ() + 1f);
        if (screen.getZ() > 0f) floatingOverlay.setBlurRootView(screen);

        floatingContainer.animate().alpha(1.0f).setDuration(200).start();
        floatingOverlay.setScaleX(0.5f);
        floatingOverlay.setScaleY(0.5f);
        floatingOverlay.animate().scaleX(1.0f).scaleY(1.0f).alpha(1.0f).setDuration(300)
                .setInterpolator(new OvershootInterpolator(1.2f)).start();
    }

    private void hideFloating() {
        if (floatingContainer != null) {
            floatingContainer.animate().alpha(0.0f).setDuration(200).withEndAction(() -> {
                ViewGroup parent = (ViewGroup) floatingContainer.getParent();
                if (parent != null) parent.removeView(floatingContainer);
                floatingContainer = null;
                floatingOverlay = null;
            }).start();
        }
    }

    private void ensureToolbarSearchControlExists() {
        if (this.toolbarSearchControl != null) return;
        ensureSearchIconExists();
        this.toolbarSearchControl = new SearchBar(getContext());
        this.toolbarSearchControl.setVisibility(GONE);
        this.toolbarSearchControl.setId(View.generateViewId());
        this.toolbarSearchControl.setBackgroundColor(0);
        
        RelativeLayout.LayoutParams lp = new RelativeLayout.LayoutParams(-1, -1);
        lp.addRule(RelativeLayout.ALIGN_PARENT_START);
        lp.addRule(RelativeLayout.START_OF, this.endIconsContainer.getId());
        lp.setMarginEnd(dpToPx(8));
        lp.setMarginStart(dpToPx(16));
        
        if (this.globalSearchListener != null) {
            this.toolbarSearchControl.setOnSearchListener(this.globalSearchListener);
        }
        this.toolbarContainer.addView(this.toolbarSearchControl, lp);
    }

    public void expandSearch() {
        if (this.isSearchExpanded || this.toolbarContainer == null || this.searchIcon == null) return;
        this.isSearchExpanded = true;
        ensureToolbarSearchControlExists();
        
        this.endIconsContainer.bringToFront();
        
        this.startIconsContainer.animate().alpha(0.0f).setDuration(200).withEndAction(() -> {
            this.startIconsContainer.setVisibility(GONE);
            this.smallTitle.setVisibility(GONE);
        }).start();
        this.smallTitle.animate().alpha(0.0f).setDuration(200).start();
        
        for (int i = 0; i < this.endIconsContainer.getChildCount(); i++) {
            final View child = this.endIconsContainer.getChildAt(i);
            if (child != this.searchIcon) {
                child.animate().alpha(0.0f).setDuration(200).withEndAction(() -> child.setVisibility(GONE)).start();
            }
        }
        
        this.toolbarSearchControl.setVisibility(VISIBLE);
        this.toolbarSearchControl.setAlpha(0.0f);
        this.toolbarSearchControl.setTranslationX(dpToPx(30));
        this.toolbarSearchControl.animate().alpha(1.0f).translationX(0.0f).setDuration(350).setInterpolator(new DecelerateInterpolator()).start();
        this.toolbarSearchControl.focusSearch();
        
        this.searchIcon.animate().rotation(90.0f).setDuration(300).start();
        this.searchIcon.setImageResource(R.drawable.xoeris_remove);
    }

    public void collapseSearch() {
        if (!this.isSearchExpanded || this.toolbarContainer == null || this.searchIcon == null) return;
        this.isSearchExpanded = false;
        
        this.startIconsContainer.setVisibility(VISIBLE);
        this.startIconsContainer.animate().alpha(1.0f).setDuration(300).start();
        this.smallTitle.setVisibility(VISIBLE);
        this.smallTitle.animate().alpha(1.0f).setDuration(300).start();

        for (int i = 0; i < this.endIconsContainer.getChildCount(); i++) {
            View child = this.endIconsContainer.getChildAt(i);
            if (child != this.searchIcon) {
                child.setVisibility(VISIBLE);
                child.animate().alpha(1.0f).setDuration(300).start();
            }
        }
        
        this.toolbarSearchControl.animate().alpha(0.0f).translationX(dpToPx(30)).setDuration(250).withEndAction(() -> {
            this.toolbarSearchControl.setVisibility(GONE);
            this.toolbarSearchControl.clearQuery();
        }).start();
        
        this.searchIcon.animate().rotation(0.0f).setDuration(300).start();
        this.searchIcon.setImageResource(R.drawable.xoeris_search);
    }

    public void useSearchControl(View searchView) {
        if (this.linkedSearchView != null && this.linkedSearchView != searchView) {
            this.linkedSearchView.setAlpha(1.0f);
            this.linkedSearchView.setTranslationY(0.0f);
        }
        this.linkedSearchView = searchView;
        if (searchView != null) {
            searchView.setAlpha(1.0f);
            searchView.setTranslationY(0.0f);
            this.searchEnabledAttr = true;
            ensureSearchIconExists();
            if (this.isCollapsed) {
                this.searchIcon.setVisibility(VISIBLE);
                this.searchIcon.setAlpha(1.0f);
            }
        } else {
            this.searchEnabledAttr = false;
            if (this.searchIcon != null) {
                this.searchIcon.setVisibility(GONE);
                if (this.isSearchExpanded) collapseSearch();
            }
        }
    }

    public void useFloatingMenu(int iconRes, int[] radialIcons, FloatingMenu.OnLayerSelectedListener listener) {
        this.linkedFloatingIcons = radialIcons;
        this.linkedFloatingListener = listener;
        if (radialIcons != null) {
            ensureFloatingMenuTriggerExists();
            this.floatingMenuTrigger.setImageResource(iconRes);
            if (this.isCollapsed) {
                this.floatingMenuTrigger.setVisibility(VISIBLE);
                this.floatingMenuTrigger.setAlpha(1.0f);
            } else {
                this.floatingMenuTrigger.setVisibility(GONE);
                this.floatingMenuTrigger.setAlpha(0.0f);
            }
        } else if (this.floatingMenuTrigger != null) {
            this.floatingMenuTrigger.setVisibility(GONE);
        }
    }

    private final android.view.ViewTreeObserver.OnGlobalLayoutListener scrollabilityLayoutListener =
            this::refreshContentScrollability;

    private void refreshContentScrollability() {
        if (checkingScrollability || !isAttachedToWindow() || isFixedCollapsed) return;
        checkingScrollability = true;
        try {
            View root = getRootView();
            java.util.Set<View> headerAncestors = java.util.Collections.newSetFromMap(
                    new java.util.IdentityHashMap<>());
            View current = this;
            while (current != null) {
                headerAncestors.add(current);
                current = current.getParent() instanceof View
                        ? (View) current.getParent() : null;
            }
            boolean scrollable = hasScrollableContent(root, headerAncestors);
            if (contentScrollable != scrollable) {
                contentScrollable = scrollable;
                if (!scrollable) {
                    lastScrollY = 0;
                    setCollapsed(true);
                    if (bigTitle != null) bigTitle.setTranslationY(0f);
                    if (smallTitle != null) smallTitle.setTranslationY(0f);
                } else if (lastScrollY <= 0) {
                    lastScrollY = -1;
                    setCollapsed(false);
                }
            }
        } finally {
            checkingScrollability = false;
        }
    }

    private boolean hasScrollableContent(View view, java.util.Set<View> headerAncestors) {
        if (view == null || view == this || view.getVisibility() != VISIBLE) return false;
        // Ignore the scrollability of ancestors that contain this HeaderMenu:
        // a parent ScrollView can scroll because of the header itself even
        // when the page content below it cannot. Inspect actual content views
        // outside the header instead.
        if (!headerAncestors.contains(view)
                && (view.canScrollVertically(1) || view.canScrollVertically(-1))) return true;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                if (hasScrollableContent(group.getChildAt(i), headerAncestors)) return true;
            }
        }
        return false;
    }

    public void updateScroll(int scrollY) {
        if (this.isFixedCollapsed) return;
        refreshContentScrollability();
        if (!contentScrollable) {
            if (scrollY != 0) lastScrollY = 0;
            setCollapsed(true);
            return;
        }
        if (scrollY < 0) scrollY = 0;
        if (scrollY != this.lastScrollY || scrollY == 0) {
            this.lastScrollY = scrollY;

            float threshold = dpToPx(56);
            float fraction = Math.max(0.0f, Math.min(1.0f, scrollY / threshold));
            
            if (mGlassWrapper != null && scrollY % 4 == 0) {
                // The lens gets a little stronger as the content moves under
                // the header.
                mGlassWrapper.crystal.setDistortionAmount((0.05f * fraction) + 0.25f);
                mGlassWrapper.crystal.set3DBevel(0.86f + (0.03f * fraction), 1.5f);
                mGlassWrapper.crystal.setDepthEffect(0.06f + (0.02f * fraction));
            }

            if (fraction < 0.5f) {
                if (this.isCollapsed) {
                    this.isCollapsed = false;
                    this.topLayout.setVisibility(VISIBLE);
                    this.bottomLayout.setVisibility(GONE);
                    this.smallTitle.setVisibility(GONE);
                    if (this.searchIcon != null) {
                        this.searchIcon.setVisibility(GONE);
                    }
                    if (this.floatingMenuTrigger != null) {
                        this.floatingMenuTrigger.setVisibility(GONE);
                    }
                    if (this.isSearchExpanded) collapseSearch();
                }
                this.topLayout.setAlpha(1.0f - (2.0f * fraction));
            } else {
                if (!this.isCollapsed) {
                    this.isCollapsed = true;
                    this.topLayout.setVisibility(GONE);
                    this.bottomLayout.setVisibility(VISIBLE);
                    this.smallTitle.setVisibility(VISIBLE);

                    // Show search icon if enabled
                    if (this.searchIcon != null && (this.linkedSearchView != null || this.searchEnabledAttr)) {
                        this.searchIcon.setVisibility(VISIBLE);
                    }

                    // Show floating trigger if exists
                    if (this.floatingMenuTrigger != null && this.linkedFloatingIcons != null) {
                        this.floatingMenuTrigger.setVisibility(VISIBLE);
                    }

                    // Show any other custom icons
                    for (int i = 0; i < this.startIconsContainer.getChildCount(); i++) {
                        this.startIconsContainer.getChildAt(i).setVisibility(VISIBLE);
                    }
                    for (int i = 0; i < this.endIconsContainer.getChildCount(); i++) {
                        View child = this.endIconsContainer.getChildAt(i);
                        if (child != this.searchIcon && child != this.floatingMenuTrigger) {
                            child.setVisibility(VISIBLE);
                        }
                    }
                }
                float localFraction = (fraction - 0.5f) * 2.0f;
                this.bottomLayout.setAlpha(localFraction);
                localFractionAdjusted(fraction);
            }
            this.bigTitle.setTranslationY(dpToPx(-20) * fraction);
            this.smallTitle.setTranslationY((1.0f - fraction) * dpToPx(20));

            if (this.linkedSearchView != null) {
                float targetAlpha = scrollY > 0 ? Math.max(0.0f, 1.0f - (1.8f * fraction)) : 1.0f;
                float targetTransY = scrollY > 0 ? fraction * dpToPx(-15) : 0.0f;
                this.linkedSearchView.setAlpha(targetAlpha);
                this.linkedSearchView.setTranslationY(targetTransY);
            }
        }
    }

    private void localFractionAdjusted(float fraction) {
        this.smallTitle.setAlpha(1.0f);
        if (this.startIconsContainer != null) {
            this.startIconsContainer.setAlpha(1.0f);
            for (int i = 0; i < this.startIconsContainer.getChildCount(); i++) {
                View child = this.startIconsContainer.getChildAt(i);
                if (!this.isSearchExpanded) child.setAlpha(1.0f);
            }
        }
        if (this.endIconsContainer != null) {
            this.endIconsContainer.setAlpha(1.0f);
            for (int i = 0; i < this.endIconsContainer.getChildCount(); i++) {
                View child = this.endIconsContainer.getChildAt(i);
                if (!this.isSearchExpanded || child == this.searchIcon) {
                    child.setAlpha(1.0f);
                }
            }
        }
    }

    private android.widget.EditText titleEditor;

    /**
     * Makes the title a typed field, such as a file manager's folder path: a tap replaces it with an input holding
     * {@code value}, whose "Go" hands the text to {@code submit}; a long press copies {@code value}. Pass nulls to
     * make it a plain title again.
     */
    public void setTitleEditor(java.util.function.Supplier<String> value,
                               java.util.function.Consumer<String> submit) {
        closeTitleEditor();
        for (TextView title : new TextView[]{this.bigTitle, this.smallTitle}) {
            if (title == null) continue;
            if (value == null || submit == null) {
                title.setOnClickListener(null);
                title.setOnLongClickListener(null);
                title.setClickable(false);
                title.setLongClickable(false);
                continue;
            }
            title.setOnClickListener(v -> openTitleEditor(title, value.get(), submit));
            title.setOnLongClickListener(v -> {
                android.content.ClipboardManager clipboard = (android.content.ClipboardManager)
                        getContext().getSystemService(android.content.Context.CLIPBOARD_SERVICE);
                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Path", value.get()));
                android.widget.Toast.makeText(getContext(), "Copied " + value.get(),
                        android.widget.Toast.LENGTH_SHORT).show();
                return true;
            });
        }
    }

    private void openTitleEditor(TextView title, String text, java.util.function.Consumer<String> submit) {
        closeTitleEditor();
        float density = getResources().getDisplayMetrics().density;
        android.widget.EditText editor = new android.widget.EditText(getContext()) {
            @Override
            public boolean onKeyPreIme(int keyCode, android.view.KeyEvent event) {
                // Back ends the typing, not the screen.
                if (keyCode == android.view.KeyEvent.KEYCODE_BACK) {
                    if (event.getAction() == android.view.KeyEvent.ACTION_UP) closeTitleEditor();
                    return true;
                }
                return super.onKeyPreIme(keyCode, event);
            }
        };
        editor.setSingleLine(true);
        editor.setText(text);
        editor.setSelection(editor.length());
        editor.setTextSize(16);
        editor.setTextColor(0xFFF0F0F5);
        editor.setGravity(Gravity.CENTER_VERTICAL);
        editor.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_URI
                | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        editor.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_GO
                | android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        android.graphics.drawable.GradientDrawable field = new android.graphics.drawable.GradientDrawable();
        field.setColor(0xF21C1C22);
        field.setCornerRadius(20 * density);
        editor.setBackground(field);
        int side = Math.round(16 * density);
        editor.setPadding(side, 0, side, 0);
        editor.setOnEditorActionListener((v, action, event) -> {
            if (action != android.view.inputmethod.EditorInfo.IME_ACTION_GO
                    && (event == null || event.getKeyCode() != android.view.KeyEvent.KEYCODE_ENTER
                    || event.getAction() != android.view.KeyEvent.ACTION_DOWN)) {
                return false;
            }
            String typed = editor.getText().toString().trim();
            closeTitleEditor();
            submit.accept(typed);
            return true;
        });
        editor.setOnFocusChangeListener((v, focused) -> {
            // Posted: a view must not be removed while the focus is still moving.
            if (!focused) post(this::closeTitleEditor);
        });

        // Laid over the title that was tapped, which is the expanded or the collapsed one.
        int[] mine = new int[2];
        int[] theirs = new int[2];
        getLocationInWindow(mine);
        title.getLocationInWindow(theirs);
        int height = Math.round(44 * density);
        xime.ui.layout.Layout.LayoutParams params = new xime.ui.layout.Layout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, height, Gravity.TOP);
        params.topMargin = Math.max(0, theirs[1] - mine[1] + (title.getHeight() - height) / 2);
        params.leftMargin = params.rightMargin = Math.round(12 * density);
        this.titleEditor = editor;
        super.addView(editor, -1, params);
        editor.setElevation(24 * density);
        editor.requestFocus();
        editor.post(() -> {
            android.view.inputmethod.InputMethodManager keyboard = (android.view.inputmethod.InputMethodManager)
                    getContext().getSystemService(android.content.Context.INPUT_METHOD_SERVICE);
            keyboard.showSoftInput(editor, 0);
        });
    }

    private void closeTitleEditor() {
        android.widget.EditText editor = this.titleEditor;
        if (editor == null) return;
        this.titleEditor = null;
        android.view.inputmethod.InputMethodManager keyboard = (android.view.inputmethod.InputMethodManager)
                getContext().getSystemService(android.content.Context.INPUT_METHOD_SERVICE);
        keyboard.hideSoftInputFromWindow(editor.getWindowToken(), 0);
        super.removeView(editor);
    }

    public void setTitle(CharSequence title) {
        String t = title != null ? title.toString() : "";
        if (this.bigTitle != null) this.bigTitle.setText(t);
        if (this.smallTitle != null) this.smallTitle.setText(t);
    }

    public void setBigTitle(CharSequence title) {
        if (this.bigTitle != null) this.bigTitle.setText(title);
    }

    public void setSmallTitle(CharSequence title) {
        if (this.smallTitle != null) this.smallTitle.setText(title);
    }

    public void setTitles(CharSequence bigTitleText, CharSequence smallTitleText) {
        setBigTitle(bigTitleText);
        setSmallTitle(smallTitleText);
    }

    public void setTitleColor(int color) {
        if (this.bigTitle != null) this.bigTitle.setTextColor(color);
        if (this.smallTitle != null) this.smallTitle.setTextColor(color);
    }

    public void setFixedCollapsed(boolean fixed) {
        this.isFixedCollapsed = fixed;
        if (fixed) {
            setCollapsed(true);
        }
    }

    public boolean isFixedCollapsed() {
        return this.isFixedCollapsed;
    }

    public void setItemColor(int color) {
        this.customItemColor = color;
        refreshTheme();
    }

    public void setCollapsed(boolean collapsed) {
        this.isCollapsed = collapsed;
        if (collapsed) {
            if (this.topLayout != null) {
                this.topLayout.setVisibility(GONE);
                this.topLayout.setAlpha(0.0f);
            }
            if (this.bottomLayout != null) {
                this.bottomLayout.setVisibility(VISIBLE);
                this.bottomLayout.setAlpha(1.0f);
            }
            if (this.smallTitle != null) {
                this.smallTitle.setVisibility(VISIBLE);
                this.smallTitle.setAlpha(1.0f);
                this.smallTitle.setTranslationY(0f);
            }
            if (this.startIconsContainer != null) {
                this.startIconsContainer.setVisibility(VISIBLE);
                this.startIconsContainer.setAlpha(1.0f);
                for (int i = 0; i < this.startIconsContainer.getChildCount(); i++) {
                    View child = this.startIconsContainer.getChildAt(i);
                    child.setVisibility(VISIBLE);
                    child.setAlpha(1.0f);
                }
            }
            if (this.endIconsContainer != null) {
                this.endIconsContainer.setVisibility(VISIBLE);
                this.endIconsContainer.setAlpha(1.0f);
                for (int i = 0; i < this.endIconsContainer.getChildCount(); i++) {
                    View child = this.endIconsContainer.getChildAt(i);
                    boolean shouldShow = (child != this.searchIcon || this.linkedSearchView != null || this.searchEnabledAttr)
                            && (child != this.floatingMenuTrigger || this.linkedFloatingIcons != null);
                    child.setVisibility(shouldShow ? VISIBLE : GONE);
                    child.setAlpha(1.0f);
                }
            }
        } else {
            if (this.topLayout != null) {
                this.topLayout.setVisibility(VISIBLE);
                this.topLayout.setAlpha(1.0f);
            }
            if (this.bottomLayout != null) {
                this.bottomLayout.setVisibility(GONE);
                this.bottomLayout.setAlpha(0.0f);
            }
            if (this.smallTitle != null) {
                this.smallTitle.setVisibility(GONE);
            }
            if (this.startIconsContainer != null) {
                for (int i = 0; i < this.startIconsContainer.getChildCount(); i++) {
                    this.startIconsContainer.getChildAt(i).setVisibility(GONE);
                }
            }
            if (this.endIconsContainer != null) {
                for (int i = 0; i < this.endIconsContainer.getChildCount(); i++) {
                    this.endIconsContainer.getChildAt(i).setVisibility(GONE);
                }
            }
        }
    }

    public boolean isCollapsed() {
        return this.isCollapsed;
    }

    public void setOnSearchListener(SearchBar.OnSearchListener listener) {
        this.globalSearchListener = listener;
        if (this.toolbarSearchControl != null) {
            this.toolbarSearchControl.setOnSearchListener(listener);
        }
    }

    public TextView getBigTitle() {
        return this.bigTitle;
    }

    public SearchBar getToolbarSearchControl() {
        ensureToolbarSearchControlExists();
        return this.toolbarSearchControl;
    }

    public IconButton getSearchIcon() {
        return this.searchIcon;
    }

    public TextView getSmallTitle() {
        return this.smallTitle;
    }

    @Override
    public void addView(View child, int index, ViewGroup.LayoutParams params) {
        if (mGlassWrapper != null && child != mGlassWrapper) {
            if (this.toolbarContainer != null && child != this.topLayout && child != this.bottomLayout) {
                RelativeLayout.LayoutParams ap;
                if (params instanceof RelativeLayout.LayoutParams) {
                    ap = new RelativeLayout.LayoutParams((RelativeLayout.LayoutParams) params);
                } else if (params instanceof ViewGroup.MarginLayoutParams) {
                    ap = new RelativeLayout.LayoutParams((ViewGroup.MarginLayoutParams) params);
                } else {
                    ap = new RelativeLayout.LayoutParams(params);
                }
                
                int[] rules = ap.getRules();
                boolean isEnd = (rules[RelativeLayout.ALIGN_PARENT_END] != 0 || rules[11] != 0);
                
                addToolbarView(child, isEnd, ap);
                return;
            }
            mGlassWrapper.addView(child, index, params);
            return;
        }
        super.addView(child, index, params);
    }

    @Override
    public void removeView(View view) {
        if (this.startIconsContainer != null && this.startIconsContainer.indexOfChild(view) != -1) {
            this.startIconsContainer.removeView(view);
            updateTitleConstraints();
            return;
        }
        if (this.endIconsContainer != null && this.endIconsContainer.indexOfChild(view) != -1) {
            this.endIconsContainer.removeView(view);
            updateTitleConstraints();
            return;
        }
        super.removeView(view);
    }

    private void addToolbarView(View view, boolean isEnd, RelativeLayout.LayoutParams lp) {
        if (view.getId() == View.NO_ID) view.setId(View.generateViewId());
        
        if (view.getParent() != null) {
            ((ViewGroup) view.getParent()).removeView(view);
        }

        if (view instanceof IconButton) {
            view.setPadding(dpToPx(8), dpToPx(8), dpToPx(8), dpToPx(8));
        }

        int width = lp.width;
        int height = lp.height;

        // Standardize IconTrigger size in HeaderMenu (e.g. for Filewave left side) to match Musify's 40dp
        if (view instanceof IconButton) {
            if (width > 0 && width < dpToPx(40)) width = dpToPx(40);
            if (height > 0 && height < dpToPx(40)) height = dpToPx(40);
        }

        // A screen with its title between the sides may put a row of actions on one side.
        boolean wraps = this.titleBetweenSides && view instanceof ViewGroup
                && width == ViewGroup.LayoutParams.WRAP_CONTENT;

        LinearLayout.LayoutParams lulp = new LinearLayout.LayoutParams(
                wraps ? width : width > 0 ? width : dpToPx(40),
                height > 0 ? height : dpToPx(40)
        );
        lulp.gravity = android.view.Gravity.CENTER_VERTICAL;
        lulp.setMarginStart(lp.getMarginStart() > 0 ? lp.getMarginStart() : dpToPx(4));
        lulp.setMarginEnd(lp.getMarginEnd() > 0 ? lp.getMarginEnd() : dpToPx(4));

        if (isEnd) {
            // Only one icon on the right. The search icon is the one that
            // belongs there, so it always takes the place, and anything else
            // only comes in when the side is still free.
            if (view == this.searchIcon) {
                this.endIconsContainer.removeAllViews();
                this.endIconsContainer.addView(view, lulp);
            } else if (this.endIconsContainer.getChildCount() == 0) {
                this.endIconsContainer.addView(view, lulp);
            }
        } else {
            // The same on the left. The back button is the one that is there
            // first, so it is the one that stays.
            if (this.startIconsContainer.getChildCount() == 0) {
                this.startIconsContainer.addView(view, lulp);
            }
        }
        
        if (this.isCollapsed) {
            boolean shouldShow = true;
            if (view == this.searchIcon) shouldShow = (this.linkedSearchView != null || this.searchEnabledAttr);
            else if (view == this.floatingMenuTrigger) shouldShow = (this.linkedFloatingIcons != null);

            view.setVisibility(shouldShow ? VISIBLE : GONE);
            view.setAlpha(this.smallTitle != null ? this.smallTitle.getAlpha() : 1.0f);
        } else {
            view.setVisibility(GONE);
        }

        // Apply current theme color
        int primaryColor;
        if (this.customItemColor != null) {
            primaryColor = this.customItemColor;
        } else {
            boolean isDark;
            try {
                isDark = ThemeManager.get().isDark();
            } catch (IllegalStateException e) {
                isDark = mGlassWrapper != null && mGlassWrapper.getActiveTheme() == LegacyBlur.ThemeMode.DARK;
            }
            primaryColor = getContext().getColor(isDark ? R.color.xoeris_text_primary : android.R.color.black);
        }
        if (view instanceof ImageView) {
            ((ImageView) view).setImageTintList(ColorStateList.valueOf(primaryColor));
        }

        updateTitleConstraints();
    }

    private void updateTitleConstraints() {
        if (this.smallTitle == null || this.toolbarContainer == null) return;
        
        // Always center in a full-width box regardless of side icons, so the
        // title stays at the same screen center during header state changes.
        RelativeLayout.LayoutParams titleLp = (RelativeLayout.LayoutParams) this.smallTitle.getLayoutParams();
        titleLp.width = -1;
        titleLp.leftMargin = dpToPx(56);
        titleLp.rightMargin = dpToPx(56);
        titleLp.addRule(RelativeLayout.CENTER_IN_PARENT);
        
        // Remove rules that bind to side containers as they cause pushing when containers have different widths
        titleLp.removeRule(RelativeLayout.END_OF);
        titleLp.removeRule(RelativeLayout.START_OF);

        if (this.titleBetweenSides) {
            titleLp.leftMargin = dpToPx(4);
            titleLp.rightMargin = dpToPx(4);
            titleLp.removeRule(RelativeLayout.CENTER_IN_PARENT);
            titleLp.addRule(RelativeLayout.CENTER_VERTICAL);
            titleLp.addRule(RelativeLayout.END_OF, this.startIconsContainer.getId());
            titleLp.addRule(RelativeLayout.START_OF, this.endIconsContainer.getId());
            this.smallTitle.setGravity(android.view.Gravity.START | android.view.Gravity.CENTER_VERTICAL);
        }

        this.smallTitle.setLayoutParams(titleLp);
    }

    /**
     * Places the title in the room left between the two sides, aligned to the
     * start, instead of centred on the screen. For a header whose end side holds
     * a row of actions, which a centred title would run under. Call it before
     * adding the side views.
     */
    public void setTitleBetweenSides(boolean between) {
        this.titleBetweenSides = between;
        updateTitleConstraints();
    }

    public void setSearchEnabled(boolean enabled) {
        this.searchEnabledAttr = enabled;
        if (this.searchIcon != null) {
            if (enabled && this.isCollapsed && (this.linkedSearchView != null || this.searchEnabledAttr)) {
                this.searchIcon.setVisibility(VISIBLE);
                this.searchIcon.setAlpha(1.0f);
            } else {
                this.searchIcon.setVisibility(GONE);
                if (this.isSearchExpanded) collapseSearch();
            }
        }
    }

    public boolean isSearchExpanded() {
        return this.isSearchExpanded;
    }

    public int getReservedHeight() {
        return getCollapsedHeight();
    }

    public int getCollapsedHeight() {
        return this.collapsedHeight;
    }

    private int getStatusBarHeight(Context context) {
        int resourceId = context.getResources().getIdentifier("status_bar_height", "dimen", "android");
        return resourceId > 0 ? context.getResources().getDimensionPixelSize(resourceId) : 0;
    }

    private int dpToPx(int dp) {
        return (int) (dp * getResources().getDisplayMetrics().density);
    }

    private android.app.Activity getActivity() {
        android.content.Context ctx = getContext();
        while (ctx instanceof android.content.ContextWrapper) {
            if (ctx instanceof android.app.Activity) return (android.app.Activity) ctx;
            ctx = ((android.content.ContextWrapper) ctx).getBaseContext();
        }
        return null;
    }
}

