package xime.ui.common;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.AttributeSet;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import xime.R;
import xime.haptic.HapticEngine;
import xime.ui.menu.BlurPopupMenu;

/**
 * Premium Dark Glassmorphic Dropdown component for XIME.UI framework.
 */
public class Dropdown extends xime.ui.layout.LinearLayout {

    public interface OnItemSelectedListener {
        void onItemSelected(int position, String item);
    }

    private TextView mSelectedTextView;
    private TextView mArrowIcon;
    private List<String> mItems = new ArrayList<>();
    private int mSelectedIndex = 0;
    private OnItemSelectedListener mListener;
    private HapticEngine mHapticEngine;

    public Dropdown(@NonNull Context context) {
        super(context);
        init(context, null);
    }

    public Dropdown(@NonNull Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        init(context, attrs);
    }

    public Dropdown(@NonNull Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init(context, attrs);
    }

    private void init(Context context, AttributeSet attrs) {
        setOrientation(HORIZONTAL);
        setGravity(Gravity.CENTER_VERTICAL);
        setClickable(true);
        setFocusable(true);
        mHapticEngine = new HapticEngine(context);

        DisplayMetrics dm = context.getResources().getDisplayMetrics();
        float density = dm.density;

        int paddingH = (int) (16 * density);
        int paddingV = (int) (12 * density);
        setPadding(paddingH, paddingV, paddingH, paddingV);

        GradientDrawable bg = new GradientDrawable();
        bg.setColor(ContextCompat.getColor(context, R.color.xoeris_dropdown_surface));
        bg.setCornerRadius(16 * density);
        bg.setStroke((int) (1 * density), ContextCompat.getColor(context, R.color.xoeris_dropdown_stroke));
        setBackground(bg);

        mSelectedTextView = new TextView(context);
        mSelectedTextView.setTextSize(14f);
        mSelectedTextView.setTextColor(ContextCompat.getColor(context, R.color.xoeris_dropdown_text));
        mSelectedTextView.setTypeface(null, Typeface.BOLD);
        LayoutParams textLp = new LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        addView(mSelectedTextView, textLp);

        mArrowIcon = new TextView(context);
        mArrowIcon.setText("▼");
        mArrowIcon.setTextSize(12f);
        mArrowIcon.setTextColor(ContextCompat.getColor(context, R.color.xoeris_dropdown_indicator));
        mArrowIcon.setPadding((int) (8 * density), 0, 0, 0);
        addView(mArrowIcon);

        setOnClickListener(v -> showOptions(context));
    }

    public void setItems(String[] items) {
        if (items != null) {
            setItems(Arrays.asList(items));
        }
    }

    public void setItems(List<String> items) {
        if (items != null && !items.isEmpty()) {
            this.mItems = new ArrayList<>(items);
            if (mSelectedIndex < 0 || mSelectedIndex >= mItems.size()) {
                mSelectedIndex = 0;
            }
            mSelectedTextView.setText(mItems.get(mSelectedIndex));
        }
    }

    public void setSelection(int index) {
        if (index >= 0 && index < mItems.size()) {
            this.mSelectedIndex = index;
            mSelectedTextView.setText(mItems.get(index));
        }
    }

    public int getSelectedIndex() {
        return mSelectedIndex;
    }

    public String getSelectedItem() {
        if (mSelectedIndex >= 0 && mSelectedIndex < mItems.size()) {
            return mItems.get(mSelectedIndex);
        }
        return null;
    }

    public void setOnItemSelectedListener(OnItemSelectedListener listener) {
        this.mListener = listener;
    }

    @Override
    public void setEnabled(boolean enabled) {
        super.setEnabled(enabled);
        setClickable(enabled);
        setFocusable(enabled);
        setAlpha(enabled ? 1.0f : 0.4f);
    }

    private void showOptions(Context context) {
        if (mItems.isEmpty()) return;
        mHapticEngine.triggerClick();
        BlurPopupMenu menu = new BlurPopupMenu(context, this);
        for (int i = 0; i < mItems.size(); i++) {
            menu.getMenu().add(0, i, i, mItems.get(i)).setCheckable(true).setChecked(i == mSelectedIndex);
        }
        menu.setMatchAnchorWidth(true);
        menu.setOnMenuItemClickListener(item -> {
            int index = item.getItemId();
            mHapticEngine.triggerClick();
            setSelection(index);
            if (mListener != null) {
                mListener.onItemSelected(index, mItems.get(index));
            }
            return true;
        });
        menu.setOnDismissListener(() -> mArrowIcon.animate().rotation(0f).setDuration(180L).start());
        mArrowIcon.animate().rotation(180f).setDuration(180L).start();
        menu.show();
    }
}
