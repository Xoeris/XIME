package xime.ui.menu;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.Menu;
import android.view.MenuInflater;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.core.content.ContextCompat;

import xime.R;
import xime.ui.dialog.BlurPopup;

/** Drop-in for {@code PopupMenu} (flat menus, text only) drawn on a blurred backdrop; also the dropdown list. */
public class BlurPopupMenu {
    private final View anchor;
    // Only holds the Menu and its inflater; it is never shown.
    private final PopupMenu holder;
    private MenuItem.OnMenuItemClickListener listener;
    private Runnable dismissListener;
    private boolean matchAnchorWidth;

    public BlurPopupMenu(Context context, View anchor) {
        this.anchor = anchor;
        this.holder = new PopupMenu(context, anchor);
    }

    public Menu getMenu() {
        return holder.getMenu();
    }

    public MenuInflater getMenuInflater() {
        return holder.getMenuInflater();
    }

    public void setOnMenuItemClickListener(MenuItem.OnMenuItemClickListener listener) {
        this.listener = listener;
    }

    public void setOnDismissListener(Runnable dismissListener) {
        this.dismissListener = dismissListener;
    }

    /** Dropdown style: the list is as wide as the field it opens from. */
    public void setMatchAnchorWidth(boolean matchAnchorWidth) {
        this.matchAnchorWidth = matchAnchorWidth;
    }

    public void show() {
        Context context = anchor.getContext();
        Dialog dialog = new Dialog(context, R.style.XimeBlurPopup);
        LinearLayout list = new LinearLayout(context);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(0, dp(8), 0, dp(8));

        TypedValue ripple = new TypedValue();
        context.getTheme().resolveAttribute(android.R.attr.selectableItemBackground, ripple, true);
        int textColor = BlurPopup.isNight(context) ? 0xFFFFFFFF : 0xFF15151A;
        Menu menu = holder.getMenu();
        View checked = null;
        for (int i = 0; i < menu.size(); i++) {
            MenuItem item = menu.getItem(i);
            if (!item.isVisible()) {
                continue;
            }
            TextView row = new TextView(context);
            row.setText(item.getTitle());
            row.setTextSize(16);
            row.setTextColor(textColor);
            row.setTextDirection(View.TEXT_DIRECTION_LOCALE); // keeps right-to-left names in line with the rest
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setMinHeight(dp(48));
            row.setPadding(dp(20), dp(8), dp(24), dp(8));
            row.setBackgroundResource(ripple.resourceId);
            row.setEnabled(item.isEnabled());
            row.setAlpha(item.isEnabled() ? 1f : 0.4f);
            LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            if (item.isChecked()) {
                GradientDrawable highlight = new GradientDrawable();
                highlight.setColor(ContextCompat.getColor(context, R.color.xoeris_primary));
                highlight.setCornerRadius(dp(16));
                row.setBackground(highlight);
                row.setTextColor(ContextCompat.getColor(context, R.color.xoeris_on_primary));
                row.setTypeface(null, Typeface.BOLD);
                row.setSelected(true);
                row.setPadding(dp(12), dp(8), dp(16), dp(8));
                rowParams.setMargins(dp(8), 0, dp(8), 0);
                checked = row;
            }
            row.setOnClickListener(v -> {
                dialog.dismiss();
                if (listener != null) {
                    listener.onMenuItemClick(item);
                }
            });
            list.addView(row, rowParams);
        }
        if (list.getChildCount() == 0) {
            return;
        }
        ScrollView scroll = new ScrollView(context);
        scroll.addView(list);

        Rect screen = new Rect();
        anchor.getWindowVisibleDisplayFrame(screen);
        int gap = dp(8);
        int[] at = new int[2];
        anchor.getLocationOnScreen(at);
        // A popup is placed inside the Activity's window, which in a split pane (Tablet Mode) is only part of the
        // display and need not start at its corner.
        Activity host = BlurPopup.activityOf(context);
        if (host != null && host.getWindow().getDecorView().getWidth() > 0) {
            View decor = host.getWindow().getDecorView();
            int[] origin = new int[2];
            decor.getLocationOnScreen(origin);
            Rect pane = new Rect(origin[0], origin[1], origin[0] + decor.getWidth(), origin[1] + decor.getHeight());
            if (!screen.intersect(pane)) screen.set(pane);
            screen.offset(-origin[0], -origin[1]);
            at[0] -= origin[0];
            at[1] -= origin[1];
        }
        int offset = dp(4);
        int anchorY = at[1] - offset;
        int anchorHeight = anchor.getHeight() + 2 * offset;
        int maxWidth = screen.width() - 2 * gap;
        int maxHeight = screen.height() - 2 * gap;
        if (anchorHeight <= screen.height() / 2) {
            // Stay clear of the anchor: the larger of the room below it and above it.
            maxHeight = Math.max(screen.bottom - gap - anchorY - anchorHeight, anchorY - screen.top - gap);
        }
        scroll.measure(View.MeasureSpec.makeMeasureSpec(maxWidth, View.MeasureSpec.AT_MOST),
                View.MeasureSpec.makeMeasureSpec(maxHeight, View.MeasureSpec.AT_MOST));
        int wanted = matchAnchorWidth ? anchor.getWidth() : Math.max(scroll.getMeasuredWidth(), dp(196));
        int width = Math.min(wanted, maxWidth);
        int height = scroll.getMeasuredHeight();
        int[] position = place(at[0], anchorY, anchor.getWidth(), anchorHeight, width, height,
                screen.left, screen.top, screen.right, screen.bottom, gap);

        dialog.setContentView(scroll);
        Window window = dialog.getWindow();
        WindowManager.LayoutParams params = window.getAttributes();
        params.gravity = Gravity.TOP | Gravity.LEFT;
        params.x = position[0];
        params.y = position[1];
        params.width = width;
        params.height = height;
        params.flags |= WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS;
        if (Build.VERSION.SDK_INT >= 30) {
            params.setFitInsetsTypes(0); // x/y count from the window's corner, bars included
        }
        window.setAttributes(params);
        BlurPopup.apply(dialog, 0.15f);
        dialog.setCanceledOnTouchOutside(true);

        View.OnAttachStateChangeListener anchorGone = new View.OnAttachStateChangeListener() {
            @Override
            public void onViewAttachedToWindow(View v) {
            }

            @Override
            public void onViewDetachedFromWindow(View v) {
                dialog.dismiss();
            }
        };
        anchor.addOnAttachStateChangeListener(anchorGone);
        dialog.setOnDismissListener(d -> {
            anchor.removeOnAttachStateChangeListener(anchorGone);
            if (dismissListener != null) {
                dismissListener.run();
            }
        });
        dialog.show();
        if (checked != null) {
            View current = checked;
            scroll.post(() -> scroll.scrollTo(0, current.getTop() - (scroll.getHeight() - current.getHeight()) / 2));
        }
    }

    /**
     * Under the anchor with right edges aligned, above it when there is no room, always inside the screen.
     * An anchor taller than half the screen (a whole list) gets a centered menu.
     */
    public static int[] place(int anchorX, int anchorY, int anchorWidth, int anchorHeight, int width, int height,
                              int left, int top, int right, int bottom, int gap) {
        if (anchorHeight > (bottom - top) / 2) {
            return new int[]{left + (right - left - width) / 2, top + (bottom - top - height) / 2};
        }
        int x = anchorX + anchorWidth - width;
        int y = anchorY + anchorHeight;
        if (y + height > bottom - gap) {
            y = anchorY - height;
        }
        x = Math.max(left + gap, Math.min(x, right - gap - width));
        y = Math.max(top + gap, Math.min(y, bottom - gap - height));
        return new int[]{x, y};
    }

    private int dp(int value) {
        return Math.round(value * anchor.getResources().getDisplayMetrics().density);
    }
}
