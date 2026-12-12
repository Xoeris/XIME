package xime.ui.dialog;

import android.app.Activity;
import android.content.Context;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.NumberPicker;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import com.google.android.material.button.MaterialButton;

import xime.R;
import xime.haptic.HapticEngine;
import xime.ui.layout.BlurLayout;
import xime.ui.layout.LinearLayout;
import xime.ui.utils.Window;
import xime.ui.view.TextView;

/** Reusable XIME glass dialog for choosing an integer value and unit. */
public class NumberPickerDialog {
    public interface OnNumberSelectedListener {
        void onNumberSelected(int value);
    }

    private Dialog mDialog;
    private Runnable mOnDismissListener;
    private HapticEngine mHapticEngine;
    private boolean mSelectionMade;

    public NumberPickerDialog(@NonNull Context context) {
        mHapticEngine = new HapticEngine(context);
    }

    public void setOnDismissListener(@Nullable Runnable listener) {
        mOnDismissListener = listener;
    }

    public void showDialog(@NonNull Context context, @NonNull String title, @NonNull String unit,
                           int minValue, int maxValue, int initialValue,
                           @Nullable OnNumberSelectedListener listener) {
        if (!(context instanceof Activity) || minValue > maxValue) return;
        Activity activity = (Activity) context;
        DisplayMetrics dm = context.getResources().getDisplayMetrics();
        float density = dm.density;
        int pad = (int) (24 * density);

        BlurLayout glassCard = new BlurLayout(context);
        glassCard.setCornerRadius(Dialog.getStandardCardCornerRadiusPx(context));
        glassCard.setBlurRadius(25f);
        glassCard.setGlassTint(ContextCompat.getColor(context, R.color.xoeris_popup_surface));
        glassCard.setShowBorder(true);
        glassCard.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(pad, (int) (20 * density), pad, pad);

        TextView titleView = new TextView(context);
        titleView.setText(title);
        titleView.setTextSize(20f);
        titleView.setTypeface(null, android.graphics.Typeface.BOLD);
        titleView.setTextColor(ContextCompat.getColor(context, R.color.xoeris_dropdown_text));
        content.addView(titleView, new LinearLayout.LayoutParams(-1, -2));

        NumberPicker picker = new NumberPicker(context);
        picker.setMinValue(minValue);
        picker.setMaxValue(maxValue);
        picker.setWrapSelectorWheel(false);
        picker.setValue(Math.max(minValue, Math.min(maxValue, initialValue)));
        LinearLayout.LayoutParams pickerParams = new LinearLayout.LayoutParams(-1, (int) (176 * density));
        pickerParams.topMargin = (int) (8 * density);
        content.addView(picker, pickerParams);

        TextView unitView = new TextView(context);
        unitView.setText(unit);
        unitView.setTextSize(14f);
        unitView.setGravity(Gravity.CENTER);
        unitView.setTextColor(ContextCompat.getColor(context, R.color.xoeris_dropdown_indicator));
        content.addView(unitView, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout actions = new LinearLayout(context);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setPadding(0, (int) (16 * density), 0, 0);
        MaterialButton cancel = new MaterialButton(context);
        cancel.setText("Cancel");
        cancel.setAllCaps(false);
        cancel.setTextColor(ContextCompat.getColor(context, R.color.xoeris_dropdown_text));
        cancel.setBackgroundColor(ContextCompat.getColor(context, R.color.xoeris_control_surface));
        MaterialButton select = new MaterialButton(context);
        select.setText("Select");
        select.setAllCaps(false);
        select.setTextColor(ContextCompat.getColor(context, R.color.xoeris_on_primary));
        select.setBackgroundColor(ContextCompat.getColor(context, R.color.xoeris_primary));
        LinearLayout.LayoutParams actionParams = new LinearLayout.LayoutParams(0, (int) (48 * density), 1f);
        actionParams.setMargins((int) (4 * density), 0, (int) (4 * density), 0);
        actions.addView(cancel, actionParams);
        LinearLayout.LayoutParams selectParams = new LinearLayout.LayoutParams(0, (int) (48 * density), 1f);
        selectParams.setMargins((int) (4 * density), 0, (int) (4 * density), 0);
        actions.addView(select, selectParams);
        content.addView(actions);
        glassCard.addView(content);

        mSelectionMade = false;
        mDialog = new Dialog(context);
        mDialog.setContentView(glassCard);
        mDialog.setToken(activity.getWindow().getDecorView().getWindowToken());
        mDialog.setPadding((int) (8 * density), 0, (int) (8 * density), 0);
        cancel.setOnClickListener(v -> {
            if (mHapticEngine != null) mHapticEngine.triggerClick();
            mDialog.dismiss();
        });
        select.setOnClickListener(v -> {
            if (mHapticEngine != null) mHapticEngine.triggerClick();
            mSelectionMade = true;
            if (listener != null) listener.onNumberSelected(picker.getValue());
            mDialog.dismiss();
        });
        mDialog.setOnDismissListener(ignored -> {
            if (!mSelectionMade && mOnDismissListener != null) mOnDismissListener.run();
        });
        mDialog.show();
        glassCard.post(glassCard::refreshImmediately);
        Window.applyGlassToPanel(glassCard, activity.getWindow().getDecorView());
    }
}
