package xime.ui.menu;

import android.content.Context;
import android.content.res.TypedArray;
import android.graphics.Outline;
import android.util.AttributeSet;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;

import androidx.annotation.DrawableRes;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import xime.R;
import xime.ui.layout.BlurLayout;
import xime.ui.layout.Layout;
import xime.ui.view.ImageView;

/**
 * A compact, standalone glass action that docks beside a {@link HeaderMenu}.
 *
 * <p>Use it for a profile/avatar button or another single header action. Call
 * {@link #dockTo(HeaderMenu, Side)} after inflating the screen; this reserves
 * space in the header and positions this view at the matching screen edge.
 */
public class SideHeaderMenu extends Layout {
    public enum Side { LEFT, RIGHT }

    private static final int DEFAULT_SIZE_DP = 56;
    private static final int DEFAULT_ICON_PADDING_DP = 8;
    private static final int EDGE_INSET_DP = 16;
    private static final int HEADER_GAP_DP = 8;

    private final BlurLayout glass;
    private final ImageView icon;
    private HeaderMenu dockedHeader;
    private Side dockSide = Side.RIGHT;
    private boolean headerBaseMarginsCaptured;
    private int headerBaseStartMargin;
    private int headerBaseEndMargin;
    private int iconPadding;
    private float blurRadius = 18f;
    private View blurRoot;

    public SideHeaderMenu(@NonNull Context context) {
        this(context, null);
    }

    public SideHeaderMenu(@NonNull Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public SideHeaderMenu(@NonNull Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        setBackgroundColor(android.graphics.Color.TRANSPARENT);
        setClipChildren(false);
        setClipToPadding(false);
        setClickable(true);
        setFocusable(true);

        int iconRes = 0;
        if (attrs != null) {
            TypedArray a = context.obtainStyledAttributes(attrs, R.styleable.SideHeaderMenu, defStyleAttr, 0);
            try {
                iconRes = a.getResourceId(R.styleable.SideHeaderMenu_xoerisSideHeaderIcon, 0);
                blurRadius = a.getFloat(R.styleable.SideHeaderMenu_xoerisSideHeaderBlurRadius, blurRadius);
                iconPadding = a.getDimensionPixelSize(R.styleable.SideHeaderMenu_xoerisSideHeaderIconPadding,
                        dpToPx(DEFAULT_ICON_PADDING_DP));
                dockSide = a.getInt(R.styleable.SideHeaderMenu_xoerisSideHeaderSide, 1) == 0
                        ? Side.LEFT : Side.RIGHT;
            } finally {
                a.recycle();
            }
        } else {
            iconPadding = dpToPx(DEFAULT_ICON_PADDING_DP);
        }

        glass = new BlurLayout(context);
        glass.setBlurType(BlurLayout.BlurType.GLASS);
        glass.setBlurRadius(blurRadius);
        glass.setCornerRadius(dpToPx(DEFAULT_SIZE_DP) / 2f);
        glass.setBevelProfile(0.50f, 0.35f, 0.15f, 0.05f);
        glass.setClipChildren(false);
        glass.setClipToPadding(false);
        addView(glass, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        icon = new ImageView(context);
        icon.setScaleType(ImageView.ScaleType.CENTER_CROP);
        icon.setPadding(iconPadding, iconPadding, iconPadding, iconPadding);
        icon.setClipToOutline(true);
        icon.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setOval(0, 0, view.getWidth(), view.getHeight());
            }
        });
        LayoutParams iconLp = new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER);
        int inset = dpToPx(4);
        iconLp.setMargins(inset, inset, inset, inset);
        addView(icon, iconLp);
        if (iconRes != 0) icon.setImageResource(iconRes);
        setContentDescription(getContentDescription() == null ? "Profile" : getContentDescription());
    }

    /** Docks this action beside the header and reserves enough room to prevent overlap. */
    public void dockTo(@NonNull HeaderMenu header, @NonNull Side side) {
        dockedHeader = header;
        dockSide = side;
        applyDocking();
    }

    /** Docks this action on the side selected by XML or {@link #setDockSide(Side)}. */
    public void dockTo(@NonNull HeaderMenu header) {
        dockTo(header, dockSide);
    }

    public void setDockSide(@NonNull Side side) {
        dockSide = side;
        applyDocking();
    }

    public Side getDockSide() {
        return dockSide;
    }

    private void applyDocking() {
        if (dockedHeader == null) return;
        ViewGroup parent = (ViewGroup) dockedHeader.getParent();
        if (parent == null || getParent() != parent) return;

        ViewGroup.LayoutParams rawHeaderParams = dockedHeader.getLayoutParams();
        if (!(rawHeaderParams instanceof ViewGroup.MarginLayoutParams)) return;
        ViewGroup.MarginLayoutParams headerParams = (ViewGroup.MarginLayoutParams) rawHeaderParams;
        if (!headerBaseMarginsCaptured) {
            headerBaseStartMargin = headerParams.getMarginStart();
            headerBaseEndMargin = headerParams.getMarginEnd();
            headerBaseMarginsCaptured = true;
        }
        int reserve = dpToPx(DEFAULT_SIZE_DP + HEADER_GAP_DP);
        int sideInset = dpToPx(EDGE_INSET_DP);
        headerParams.setMarginStart(headerBaseStartMargin);
        headerParams.setMarginEnd(headerBaseEndMargin);
        if (dockSide == Side.RIGHT) {
            headerParams.setMarginEnd(headerBaseEndMargin + reserve);
        } else {
            headerParams.setMarginStart(headerBaseStartMargin + reserve);
        }
        dockedHeader.setLayoutParams(headerParams);

        ViewGroup.LayoutParams rawSideParams = getLayoutParams();
        if (rawSideParams instanceof android.widget.RelativeLayout.LayoutParams) {
            android.widget.RelativeLayout.LayoutParams lp =
                    (android.widget.RelativeLayout.LayoutParams) rawSideParams;
            lp.width = dpToPx(DEFAULT_SIZE_DP);
            lp.height = dpToPx(DEFAULT_SIZE_DP);
            lp.topMargin = getStatusBarHeight() + dpToPx(0);
            lp.addRule(android.widget.RelativeLayout.ALIGN_PARENT_TOP, 0);
            lp.addRule(android.widget.RelativeLayout.ALIGN_PARENT_START, 0);
            lp.addRule(android.widget.RelativeLayout.ALIGN_PARENT_END, 0);
            lp.addRule(android.widget.RelativeLayout.ALIGN_PARENT_TOP);
            if (dockSide == Side.RIGHT) {
                lp.addRule(android.widget.RelativeLayout.ALIGN_PARENT_END);
                lp.setMarginEnd(sideInset);
                lp.setMarginStart(0);
            } else {
                lp.addRule(android.widget.RelativeLayout.ALIGN_PARENT_START);
                lp.setMarginStart(sideInset);
                lp.setMarginEnd(0);
            }
            setLayoutParams(lp);
        }
        requestLayout();
    }

    public void setImageResource(@DrawableRes int resourceId) {
        icon.setImageResource(resourceId);
    }

    public ImageView getIconView() {
        return icon;
    }

    public void setBlurRootView(@Nullable View view) {
        blurRoot = view;
        glass.setBlurRootView(view);
        glass.setExcludedContentViews(icon);
    }

    public void refreshImmediately() {
        glass.refreshImmediately();
    }

    public void setBlurRadius(float radius) {
        blurRadius = Math.max(0f, radius);
        glass.setBlurRadius(blurRadius);
    }

    public void setIconPadding(int paddingPx) {
        iconPadding = Math.max(0, paddingPx);
        icon.setPadding(iconPadding, iconPadding, iconPadding, iconPadding);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (blurRoot != null) setBlurRootView(blurRoot);
        if (dockedHeader != null) post(this::applyDocking);
    }

    private int dpToPx(float dp) {
        return (int) (dp * getResources().getDisplayMetrics().density + 0.5f);
    }

    private int getStatusBarHeight() {
        int resourceId = getResources().getIdentifier("status_bar_height", "dimen", "android");
        return resourceId > 0 ? getResources().getDimensionPixelSize(resourceId) : 0;
    }
}
