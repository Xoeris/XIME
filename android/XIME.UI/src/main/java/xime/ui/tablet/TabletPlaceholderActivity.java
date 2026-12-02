package xime.ui.tablet;

import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.view.WindowCompat;

/**
 * Clean adaptive right-pane placeholder displayed in Tablet Mode before a detail screen is opened.
 */
public class TabletPlaceholderActivity extends AppCompatActivity {

    public static final String EXTRA_APP_NAME = "extra_app_name";

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarColor(Color.TRANSPARENT);

        boolean dark = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
        int bg = dark ? 0xFF0F0F0F : 0xFFFCFCFF;
        int titleColor = dark ? 0xFFE4E3DB : 0xFF191C1E;
        int subColor = dark ? 0x99E4E3DB : 0x99191C1E;
        int accent = 0xFFFFD600;

        String appName = getIntent() != null ? getIntent().getStringExtra(EXTRA_APP_NAME) : null;
        if (appName == null || appName.trim().isEmpty()) {
            CharSequence label = getApplicationInfo().loadLabel(getPackageManager());
            appName = label != null ? label.toString() : "Xoeris";
        }

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        root.setBackgroundColor(bg);
        int pad = dpToPx(32);
        root.setPadding(pad, pad, pad, pad);

        View accentDot = new View(this);
        android.graphics.drawable.GradientDrawable pill = new android.graphics.drawable.GradientDrawable();
        pill.setShape(android.graphics.drawable.GradientDrawable.RECTANGLE);
        pill.setCornerRadius(dpToPx(16));
        pill.setColor(accent);
        accentDot.setBackground(pill);
        LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(dpToPx(44), dpToPx(6));
        dotLp.bottomMargin = dpToPx(18);
        root.addView(accentDot, dotLp);

        TextView title = new TextView(this);
        title.setText(appName);
        title.setTextSize(22f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(titleColor);
        title.setGravity(Gravity.CENTER);
        root.addView(title);

        TextView subtitle = new TextView(this);
        subtitle.setText("Select an item on the left to open it here");
        subtitle.setTextSize(14f);
        subtitle.setTextColor(subColor);
        subtitle.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        subLp.topMargin = dpToPx(8);
        root.addView(subtitle, subLp);

        setContentView(root);
    }

    /**
     * The empty pane has nowhere to go back to. Closing it would close the whole app, so the press belongs to the
     * first pane, which may have a selection or a folder to leave.
     */
    @Override
    @android.annotation.SuppressLint("MissingSuperCall")
    public void onBackPressed() {
        android.app.Activity primary = TabletModeManager.primaryActivity();
        if (primary != null && !primary.isFinishing()) primary.onBackPressed();
        else super.onBackPressed();
    }

    private int dpToPx(int dp) {
        return Math.round(dp * getResources().getDisplayMetrics().density);
    }
}
