package xime.ui.onboarding;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.Settings;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * Data-driven first run for Xoeris apps, styled after MOVA's: a dark page per idea, a drawn preview of the
 * real screen, a header and footer that change from page to page, and permissions asked only from the page
 * that explains them.
 */
public abstract class XoerisGuideActivity extends Activity {
    /** What a page's main button asks for. */
    public static final int NONE = 0, FILES = 1, PHOTOS = 2, MUSIC = 3, NOTIFICATIONS = 4, CAMERA = 5,
            MICROPHONE = 6;
    /** The preview drawn on a page. */
    public static final int GRID = 0, LIST = 1, PLAYER = 2, CODE = 3, TIMELINE = 4, BROWSER = 5, CARD = 6,
            LOCK = 7, ALERT = 8, DONE = 9, CHART = 10, WAVE = 11;

    public static final class Page {
        final String title, message;
        final int art, permission;
        final String[] points;

        public Page(int art, String title, String message, String... points) {
            this(art, NONE, title, message, points);
        }

        private Page(int art, int permission, String title, String message, String[] points) {
            this.art = art;
            this.permission = permission;
            this.title = title;
            this.message = message;
            this.points = points;
        }

        /** A page that explains one permission and asks for it only when its button is pressed. */
        public static Page ask(int permission, String title, String message, String... points) {
            int art = permission == NOTIFICATIONS ? ALERT : permission == FILES ? LIST
                    : permission == PHOTOS ? GRID : permission == MUSIC ? PLAYER
                    : permission == CAMERA ? CARD : WAVE;
            return new Page(art, permission, title, message, points);
        }
    }

    private static final String PREFS = "xoeris_guide";
    private static final int REQUEST = 41;

    private final List<Page> pages = new ArrayList<>();
    private FrameLayout stage;
    private int index;
    private int accent;
    private float downX;
    private boolean waiting;

    protected abstract List<Page> pages();

    protected abstract int accent();

    /** Where the guide leads. */
    protected abstract Class<? extends Activity> home();

    public static boolean seen(Context context) {
        return context.getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean("seen", false);
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        pages.addAll(pages());
        accent = accent();
        if (state != null) index = state.getInt("page");
        getWindow().setStatusBarColor(0xFF0F0F0F);
        getWindow().setNavigationBarColor(0xFF0F0F0F);
        stage = new FrameLayout(this);
        stage.setFitsSystemWindows(true);
        stage.setBackgroundColor(0xFF0F0F0F);
        setContentView(stage);
        show(0);
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt("page", index);
    }

    @Override
    protected void onResume() {
        super.onResume();
        // Back from a system settings screen.
        if (waiting) {
            waiting = false;
            if (granted(pages.get(index).permission)) go(1);
        }
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        if (code == REQUEST && results.length > 0) go(1);
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        if (index > 0) go(-1);
        else super.onBackPressed();
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent event) {
        if (event.getAction() == MotionEvent.ACTION_DOWN) downX = event.getX();
        if (event.getAction() == MotionEvent.ACTION_UP) {
            float moved = event.getX() - downX;
            // A swipe turns the page; it never skips a permission page's own buttons by accident.
            if (Math.abs(moved) > dp(80)) {
                event.setAction(MotionEvent.ACTION_CANCEL);
                super.dispatchTouchEvent(event);
                if (moved < 0 && index < pages.size() - 1) go(1);
                else if (moved > 0 && index > 0) go(-1);
                return true;
            }
        }
        return super.dispatchTouchEvent(event);
    }

    private void go(int by) {
        int next = index + by;
        if (next >= pages.size()) {
            finishGuide();
        } else if (next >= 0) {
            index = next;
            show(by);
        }
    }

    private void finishGuide() {
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean("seen", true).apply();
        // Whatever opened the app (a file, a link) still reaches it.
        startActivity(new Intent(getIntent()).setClass(this, home()));
        finish();
    }

    // ── Page ──────────────────────────────────────────────────────────────────

    private void show(int direction) {
        Page page = pages.get(index);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(24), dp(16), dp(24), dp(20));
        root.setBackground(backdrop(index));

        root.addView(header(index % 5), new LinearLayout.LayoutParams(-1, dp(44)));
        root.addView(new Art(this, page, index), new LinearLayout.LayoutParams(-1, 0, 1f));

        boolean centred = index % 3 == 0;
        TextView title = text(page.title, 30, Color.WHITE, true);
        TextView message = text(page.message, 15, 0xFFB3B3B3, false);
        title.setGravity(centred ? Gravity.CENTER : Gravity.START);
        message.setGravity(centred ? Gravity.CENTER : Gravity.START);
        root.addView(title, below(8));
        root.addView(message, below(8));
        if (page.points.length > 0) {
            LinearLayout chips = new LinearLayout(this);
            chips.setOrientation(LinearLayout.VERTICAL);
            for (String point : page.points) {
                TextView row = text(point, 14, Color.WHITE, false);
                row.setPadding(dp(16), dp(10), dp(16), dp(10));
                row.setBackground(round(0xFF1C1C1E, 16));
                chips.addView(row, below(6));
            }
            root.addView(chips, below(8));
        }
        root.addView(footer(page), below(18));

        stage.removeAllViews();
        stage.addView(root, new FrameLayout.LayoutParams(-1, -1));
        root.setAlpha(0f);
        root.setTranslationX(dp(48) * direction);
        root.animate().alpha(1f).translationX(0).setDuration(260).start();
    }

    private View header(int style) {
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        int total = pages.size();
        View indicator;
        if (style == 1 || style == 4) {
            // One segment per page.
            LinearLayout segments = new LinearLayout(this);
            for (int i = 0; i < total; i++) {
                View segment = new View(this);
                segment.setBackground(round(i <= index ? accent : 0xFF2C2C2E, 3));
                LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, dp(5), 1f);
                params.setMarginEnd(dp(4));
                segments.addView(segment, params);
            }
            indicator = segments;
        } else if (style == 2) {
            LinearLayout dots = new LinearLayout(this);
            for (int i = 0; i < total; i++) {
                View dot = new View(this);
                dot.setBackground(round(i == index ? accent : 0xFF3A3A3C, 4));
                LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(dp(i == index ? 22 : 8), dp(8));
                params.setMarginEnd(dp(6));
                dots.addView(dot, params);
            }
            indicator = dots;
        } else {
            TextView count = text(style == 3 ? String.valueOf(index + 1) : (index + 1) + " / " + total,
                    style == 3 ? 30 : 15, style == 3 ? accent : 0xFFB3B3B3, true);
            indicator = count;
        }
        bar.addView(indicator, new LinearLayout.LayoutParams(0, -2, 1f));
        if (index < total - 1) {
            TextView skip = text("Skip", 14, 0xFFB3B3B3, true);
            skip.setPadding(dp(16), dp(8), dp(4), dp(8));
            // Skipping the tour asks for nothing.
            skip.setOnClickListener(v -> finishGuide());
            bar.addView(skip);
        }
        return bar;
    }

    private View footer(Page page) {
        boolean asking = page.permission != NONE && !granted(page.permission);
        boolean last = index == pages.size() - 1;
        String primary = asking ? "Allow access" : last ? "Get started" : "Continue";
        View.OnClickListener forward = v -> {
            if (asking) request(page.permission);
            else go(1);
        };
        int style = index % 4;
        LinearLayout footer = new LinearLayout(this);
        footer.setOrientation(style == 1 ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        footer.setGravity(Gravity.CENTER);

        TextView main = pill(primary, style == 0 ? Color.WHITE : accent, Color.BLACK, forward);
        String secondary = asking ? "Not now" : index > 0 ? "Back" : null;
        View.OnClickListener other = v -> go(asking ? 1 : -1);
        TextView quiet = secondary == null ? null
                : style == 1 || style == 3 ? pill(secondary, 0xFF1C1C1E, Color.WHITE, other)
                : pill(secondary, Color.TRANSPARENT, 0xFFB3B3B3, other);

        if (style == 1) {
            if (quiet != null) footer.addView(quiet, new LinearLayout.LayoutParams(0, dp(56), 1f));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, dp(56), 2f);
            if (quiet != null) params.setMarginStart(dp(10));
            footer.addView(main, params);
        } else {
            footer.addView(main, new LinearLayout.LayoutParams(-1, dp(56)));
            if (quiet != null) {
                LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(style == 3 ? -1 : -2, dp(48));
                params.topMargin = dp(8);
                footer.addView(quiet, params);
            }
        }
        return footer;
    }

    // ── Permissions ───────────────────────────────────────────────────────────

    private String[] runtime(int permission) {
        int sdk = Build.VERSION.SDK_INT;
        switch (permission) {
            case PHOTOS:
                return sdk >= 33 ? new String[]{Manifest.permission.READ_MEDIA_IMAGES,
                        Manifest.permission.READ_MEDIA_VIDEO, "android.permission.ACCESS_MEDIA_LOCATION"}
                        : new String[]{Manifest.permission.READ_EXTERNAL_STORAGE};
            case MUSIC:
                return new String[]{sdk >= 33 ? Manifest.permission.READ_MEDIA_AUDIO
                        : Manifest.permission.READ_EXTERNAL_STORAGE};
            case NOTIFICATIONS:
                return sdk >= 33 ? new String[]{Manifest.permission.POST_NOTIFICATIONS} : new String[0];
            case CAMERA:
                return new String[]{Manifest.permission.CAMERA};
            case MICROPHONE:
                return new String[]{Manifest.permission.RECORD_AUDIO};
            case FILES:
                return sdk >= 30 ? new String[0] : new String[]{Manifest.permission.READ_EXTERNAL_STORAGE,
                        Manifest.permission.WRITE_EXTERNAL_STORAGE};
            default:
                return new String[0];
        }
    }

    private boolean granted(int permission) {
        if (permission == FILES && Build.VERSION.SDK_INT >= 30) return Environment.isExternalStorageManager();
        String[] needed = runtime(permission);
        // The first one decides; extras such as photo location are optional.
        return needed.length == 0 || checkSelfPermission(needed[0]) == PackageManager.PERMISSION_GRANTED;
    }

    private void request(int permission) {
        if (permission == FILES && Build.VERSION.SDK_INT >= 30) {
            waiting = true;
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                        Uri.parse("package:" + getPackageName())));
            } catch (Exception e) {
                startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
            }
            return;
        }
        requestPermissions(runtime(permission), REQUEST);
    }

    // ── Looks ─────────────────────────────────────────────────────────────────

    private GradientDrawable backdrop(int page) {
        GradientDrawable.Orientation[] from = {GradientDrawable.Orientation.TOP_BOTTOM,
                GradientDrawable.Orientation.BL_TR, GradientDrawable.Orientation.BOTTOM_TOP,
                GradientDrawable.Orientation.TL_BR};
        return new GradientDrawable(from[page % 4],
                new int[]{tint(accent, 46), 0xFF0F0F0F, 0xFF0F0F0F});
    }

    private TextView pill(String label, int background, int foreground, View.OnClickListener click) {
        TextView view = text(label, 16, foreground, true);
        view.setGravity(Gravity.CENTER);
        view.setPadding(dp(20), 0, dp(20), 0);
        view.setBackground(round(background, 28));
        view.setOnClickListener(click);
        return view;
    }

    private TextView text(String value, int size, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        if (bold) view.setTypeface(Typeface.DEFAULT_BOLD);
        return view;
    }

    private GradientDrawable round(int color, int radius) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(radius));
        return drawable;
    }

    private LinearLayout.LayoutParams below(int top) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(top);
        return params;
    }

    private static int tint(int color, int alpha) {
        return (color & 0x00FFFFFF) | (alpha << 24);
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    /** A drawn preview of the screen the page talks about, on a 320 x 300 sheet. */
    private final class Art extends View {
        private final Page page;
        private final int seed;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private Canvas canvas;

        Art(Context context, Page page, int seed) {
            super(context);
            this.page = page;
            this.seed = seed;
            setContentDescription(page.title);
        }

        private void box(float x, float y, float w, float h, float r, int color) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(color);
            canvas.drawRoundRect(x, y, x + w, y + h, r, r, paint);
        }

        private void dot(float x, float y, float r, int color) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(color);
            canvas.drawCircle(x, y, r, paint);
        }

        private void line(float x1, float y1, float x2, float y2, float width, int color) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeWidth(width);
            paint.setColor(color);
            canvas.drawLine(x1, y1, x2, y2, paint);
        }

        private void triangle(float x, float y, float size, int color) {
            Path path = new Path();
            path.moveTo(x - size * 0.4f, y - size * 0.6f);
            path.lineTo(x + size * 0.6f, y);
            path.lineTo(x - size * 0.4f, y + size * 0.6f);
            path.close();
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(color);
            canvas.drawPath(path, paint);
        }

        @Override
        protected void onDraw(Canvas c) {
            canvas = c;
            float scale = Math.min(getWidth() / 320f, getHeight() / 300f);
            c.translate((getWidth() - 320 * scale) / 2f, (getHeight() - 300 * scale) / 2f);
            c.scale(scale, scale);
            final int card = 0xFF1C1C1E, high = 0xFF2C2C2E, ink = 0xFF6E6E73;
            final int soft = tint(accent, 110);
            box(36, 8, 248, 284, 30, card);
            switch (page.art) {
                case GRID:
                    box(56, 28, 110, 12, 6, high);
                    for (int i = 0; i < 12; i++) {
                        float x = 56 + (i % 3) * 71, y = 52 + (i / 3) * 56;
                        box(x, y, 66, 51, 10, (i + seed) % 4 == 0 ? accent : (i + seed) % 3 == 0 ? soft : high);
                    }
                    break;
                case LIST:
                    box(56, 28, 208, 30, 15, high);
                    for (int i = 0; i < 4; i++) {
                        float y = 72 + i * 50;
                        box(56, y, 38, 38, 11, i == seed % 4 ? accent : soft);
                        box(106, y + 6, 100 + (i * 23 + seed * 11) % 50, 10, 5, ink);
                        box(106, y + 24, 60 + (i * 17) % 40, 8, 4, high);
                    }
                    break;
                case PLAYER:
                    box(90, 30, 140, 140, 24, soft);
                    dot(160, 100, 34, accent);
                    dot(160, 100, 9, card);
                    box(80, 186, 160, 12, 6, ink);
                    box(110, 208, 100, 8, 4, high);
                    box(60, 234, 200, 6, 3, high);
                    box(60, 234, 60 + (seed * 29) % 120, 6, 3, accent);
                    dot(160, 266, 18, Color.WHITE);
                    triangle(161, 266, 14, Color.BLACK);
                    triangle(214, 266, 12, ink);
                    triangle(106, 266, 12, ink);
                    break;
                case CODE:
                    dot(58, 32, 5, accent);
                    dot(74, 32, 5, soft);
                    dot(90, 32, 5, high);
                    for (int i = 0; i < 10; i++) {
                        float y = 56 + i * 22, indent = ((i + seed) % 4) * 16;
                        box(56, y, 10, 8, 3, high);
                        box(78 + indent, y, 36 + (i * 31) % 60, 8, 4, i % 3 == 0 ? accent : soft);
                        box(122 + indent + (i * 31) % 60, y, 20 + (i * 13) % 40, 8, 4, ink);
                    }
                    break;
                case TIMELINE:
                    box(56, 28, 208, 130, 14, high);
                    triangle(162, 93, 34, Color.WHITE);
                    for (int i = 0; i < 3; i++) {
                        float y = 176 + i * 34;
                        box(56 + i * 22, y, 96 + i * 18, 26, 8, i == 0 ? accent : soft);
                        box(166 + i * 30, y, 90 - i * 24, 26, 8, high);
                    }
                    line(150 + seed * 6, 168, 150 + seed * 6, 276, 3, Color.WHITE);
                    break;
                case BROWSER:
                    box(56, 28, 208, 30, 15, high);
                    dot(74, 43, 6, accent);
                    box(90, 39, 110, 8, 4, ink);
                    box(56, 72, 208, 80, 16, soft);
                    for (int i = 0; i < 8; i++) {
                        float x = 80 + (i % 4) * 53, y = 186 + (i / 4) * 58;
                        dot(x, y, 18, (i + seed) % 3 == 0 ? accent : high);
                        box(x - 16, y + 24, 32, 6, 3, ink);
                    }
                    break;
                case CARD:
                    box(56, 34, 208, 112, 18, accent);
                    box(74, 54, 34, 26, 6, tint(Color.WHITE, 190));
                    box(74, 108, 110, 9, 4, tint(Color.BLACK, 140));
                    for (int i = 0; i < 49; i++) {
                        if ((i * 7 + seed * 3) % 5 < 3) box(118 + (i % 7) * 12, 168 + (i / 7) * 12, 10, 10, 2, Color.WHITE);
                    }
                    line(96, 168, 96, 250, 4, accent);
                    line(224, 168, 224, 250, 4, accent);
                    break;
                case LOCK:
                    paint.setStyle(Paint.Style.STROKE);
                    paint.setStrokeWidth(16);
                    paint.setColor(accent);
                    canvas.drawArc(122, 44, 198, 130, 180, 180, false, paint);
                    line(122, 87, 122, 112, 16, accent);
                    line(198, 87, 198, 112, 16, accent);
                    box(100, 104, 120, 92, 20, accent);
                    dot(160, 148, 13, card);
                    for (int i = 0; i < 4; i++) dot(112 + i * 32, 240, 9, i < 2 + seed % 3 ? Color.WHITE : high);
                    break;
                case ALERT:
                    for (int i = 0; i < 3; i++) {
                        float y = 48 + i * 74;
                        box(52, y, 216, 62, 18, high);
                        dot(82, y + 31, 15, i == 0 ? accent : soft);
                        box(108, y + 17, 110 - i * 14, 10, 5, ink);
                        box(108, y + 36, 140 - i * 20, 8, 4, tint(Color.WHITE, 40));
                    }
                    break;
                case CHART:
                    box(56, 28, 120, 12, 6, high);
                    for (int i = 0; i < 6; i++) {
                        float h = 50 + ((i + seed) * 47) % 150;
                        box(60 + i * 34, 250 - h, 24, h, 8, i == seed % 6 ? accent : soft);
                    }
                    line(56, 264, 264, 264, 3, high);
                    break;
                case WAVE:
                    for (int i = 0; i < 17; i++) {
                        float h = 14 + ((i + seed) * 37) % 96;
                        line(64 + i * 12, 150 - h / 2, 64 + i * 12, 150 + h / 2, 7, i % 3 == 0 ? accent : soft);
                    }
                    break;
                default:
                    dot(160, 138, 84, soft);
                    dot(160, 138, 60, accent);
                    line(132, 140, 152, 160, 13, Color.BLACK);
                    line(152, 160, 192, 118, 13, Color.BLACK);
                    box(90, 250, 140, 10, 5, high);
            }
        }
    }
}
