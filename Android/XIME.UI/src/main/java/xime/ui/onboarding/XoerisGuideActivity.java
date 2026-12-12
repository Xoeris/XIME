package xime.ui.onboarding;

import android.Manifest;
import android.app.Activity;
import android.animation.ValueAnimator;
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
    private Art art;
    private Indicator indicator;
    private TextView counter, skip, quiet, main;
    private LinearLayout panel, words;
    private GradientDrawable panelShape, mainShape;
    private View root;
    private ValueAnimator morph;
    private int panelColor, mainColor, backTint;
    private float quietWeight;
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
        build();
        show(false);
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
            show(true);
        }
    }

    private void finishGuide() {
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean("seen", true).apply();
        // Whatever opened the app (a file, a link) still reaches it.
        startActivity(new Intent(getIntent()).setClass(this, home()));
        finish();
    }

    // ── Page ──────────────────────────────────────────────────────────────────
    // One set of views stays on screen and each page morphs them into its own shape.

    private void build() {
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setFitsSystemWindows(true);

        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(24), dp(16), dp(20), 0);
        indicator = new Indicator(this);
        header.addView(indicator, new LinearLayout.LayoutParams(0, dp(12), 1f));
        counter = text("", 14, 0xFFB3B3B3, true);
        counter.setPadding(dp(12), 0, dp(8), 0);
        header.addView(counter);
        skip = text("Skip", 14, 0xFFB3B3B3, true);
        skip.setPadding(dp(8), dp(8), dp(4), dp(8));
        // Skipping the tour asks for nothing.
        skip.setOnClickListener(v -> finishGuide());
        header.addView(skip);
        column.addView(header, new LinearLayout.LayoutParams(-1, dp(56)));

        art = new Art(this);
        column.addView(art, new LinearLayout.LayoutParams(-1, 0, 1f));

        panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(24), dp(22), dp(24), dp(20));
        panelShape = round(0xFF1C1C1E, 32);
        panel.setBackground(panelShape);
        words = new LinearLayout(this);
        words.setOrientation(LinearLayout.VERTICAL);
        panel.addView(words, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout buttons = new LinearLayout(this);
        quiet = text("", 15, Color.WHITE, true);
        quiet.setGravity(Gravity.CENTER);
        quiet.setSingleLine();
        quiet.setBackground(round(0x22FFFFFF, 28));
        buttons.addView(quiet, new LinearLayout.LayoutParams(0, dp(56), 0f));
        main = text("", 16, Color.BLACK, true);
        main.setGravity(Gravity.CENTER);
        mainShape = round(Color.WHITE, 28);
        main.setBackground(mainShape);
        buttons.addView(main, new LinearLayout.LayoutParams(0, dp(56), 2f));
        panel.addView(buttons, below(18));
        column.addView(panel, new LinearLayout.LayoutParams(-1, -2));

        root = column;
        root.setBackgroundColor(0xFF0F0F0F);
        setContentView(column);
    }

    private void show(boolean animate) {
        Page page = pages.get(index);
        boolean asking = page.permission != NONE && !granted(page.permission);
        boolean last = index == pages.size() - 1;
        final int oldHeight = panel.getHeight();
        if (morph != null) morph.cancel();

        indicator.target(index, index % 3 == 1, animate);
        counter.setText((index + 1) + " / " + pages.size());
        skip.setVisibility(last ? View.INVISIBLE : View.VISIBLE);
        art.target(page, index, animate);

        words.removeAllViews();
        boolean centred = index % 3 == 0;
        TextView title = text(page.title, 28, Color.WHITE, true);
        TextView message = text(page.message, 15, 0xFFB3B3B3, false);
        title.setGravity(centred ? Gravity.CENTER : Gravity.START);
        message.setGravity(centred ? Gravity.CENTER : Gravity.START);
        words.addView(title, below(0));
        words.addView(message, below(8));
        for (String point : page.points) {
            TextView row = text(point, 14, Color.WHITE, false);
            row.setPadding(dp(16), dp(10), dp(16), dp(10));
            row.setBackground(round(0x18FFFFFF, 16));
            words.addView(row, below(10));
        }

        main.setText(asking ? "Allow access" : last ? "Get started" : "Continue");
        main.setOnClickListener(v -> {
            if (asking) request(page.permission);
            else go(1);
        });
        String secondary = asking ? "Not now" : index > 0 ? "Back" : null;
        if (secondary != null) quiet.setText(secondary);
        quiet.setOnClickListener(v -> go(asking ? 1 : -1));

        // Where the shapes are heading.
        final int[] panelTo = {mix(0xFF1C1C1E, accent, index % 4 == 2 ? 0.16f : index % 4 == 0 ? 0f : 0.07f)};
        final int mainTo = index % 4 == 0 ? Color.WHITE : accent;
        final float quietTo = secondary == null ? 0f : 1f;
        final int tintTo = tint(accent, 30 + (index % 4) * 10);
        final int panelFrom = panelColor == 0 ? panelTo[0] : panelColor;
        final int mainFrom = mainColor == 0 ? mainTo : mainColor;
        final float quietFrom = quietWeight;
        final int tintFrom = backTint;

        LinearLayout.LayoutParams size = (LinearLayout.LayoutParams) panel.getLayoutParams();
        size.height = LinearLayout.LayoutParams.WRAP_CONTENT;
        panel.measure(View.MeasureSpec.makeMeasureSpec(getResources().getDisplayMetrics().widthPixels,
                View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED);
        final int newHeight = panel.getMeasuredHeight();

        morph = ValueAnimator.ofFloat(animate ? 0f : 1f, 1f);
        morph.setDuration(animate ? 560 : 0);
        morph.setInterpolator(new android.view.animation.DecelerateInterpolator(1.6f));
        morph.addUpdateListener(animation -> {
            float f = (float) animation.getAnimatedValue();
            if (animate && oldHeight > 0) {
                size.height = f < 1f ? Math.round(oldHeight + (newHeight - oldHeight) * f)
                        : LinearLayout.LayoutParams.WRAP_CONTENT;
                panel.setLayoutParams(size);
            }
            panelColor = mix(panelFrom, panelTo[0], f);
            panelShape.setColor(panelColor);
            mainColor = mix(mainFrom, mainTo, f);
            mainShape.setColor(mainColor);
            backTint = f >= 1f ? tintTo : mix(tintFrom, tintTo, f);
            root.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{mix(0xFF0F0F0F, backTint | 0xFF000000, Color.alpha(backTint) / 255f), 0xFF0F0F0F}));
            quietWeight = quietFrom + (quietTo - quietFrom) * f;
            LinearLayout.LayoutParams side = (LinearLayout.LayoutParams) quiet.getLayoutParams();
            side.weight = quietWeight;
            side.setMarginEnd(Math.round(dp(10) * quietWeight));
            quiet.setLayoutParams(side);
            quiet.setAlpha(quietWeight);
            quiet.setVisibility(quietWeight > 0.01f ? View.VISIBLE : View.GONE);
            // Lines of text arrive one after another inside the reshaping panel.
            for (int i = 0; i < words.getChildCount(); i++) {
                float own = !animate ? 1f : Math.max(0f, Math.min(1f, (f - 0.15f - 0.12f * i) / 0.45f));
                words.getChildAt(i).setAlpha(own);
                words.getChildAt(i).setTranslationY((1f - own) * dp(26));
            }
        });
        morph.start();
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

    private static int mix(int from, int to, float f) {
        return Color.argb(
                Math.round(Color.alpha(from) + (Color.alpha(to) - Color.alpha(from)) * f),
                Math.round(Color.red(from) + (Color.red(to) - Color.red(from)) * f),
                Math.round(Color.green(from) + (Color.green(to) - Color.green(from)) * f),
                Math.round(Color.blue(from) + (Color.blue(to) - Color.blue(from)) * f));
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

    /** A rounded, possibly turned piece of a preview. Every drawing is a list of these, so one can become another. */
    private static final class Piece {
        float x, y, w, h, r, turn, point;
        int color;

        Piece(float x, float y, float w, float h, float r, float turn, float point, int color) {
            this.x = x;
            this.y = y;
            this.w = w;
            this.h = h;
            this.r = r;
            this.turn = turn;
            this.point = point;
            this.color = color;
        }

        static Piece between(Piece a, Piece b, float f) {
            return new Piece(a.x + (b.x - a.x) * f, a.y + (b.y - a.y) * f, a.w + (b.w - a.w) * f,
                    a.h + (b.h - a.h) * f, a.r + (b.r - a.r) * f, a.turn + (b.turn - a.turn) * f,
                    a.point + (b.point - a.point) * f, mix(a.color, b.color, f));
        }

        /** Where a piece comes from or goes to when the other drawing has none for it. */
        static Piece gone() {
            return new Piece(160, 150, 0, 0, 0, 0, 0, 0x001C1C1E);
        }
    }

    /** A drawn preview of the screen the page talks about, on a 320 x 300 sheet, morphing between pages. */
    private final class Art extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private List<Piece> from = new ArrayList<>(), to = new ArrayList<>(), building;
        private float progress = 1f;
        private ValueAnimator animator;

        Art(Context context) {
            super(context);
        }

        void target(Page page, int seed, boolean animate) {
            if (animator != null) animator.cancel();
            from = current();
            to = pieces(page, seed);
            setContentDescription(page.title);
            if (!animate) {
                progress = 1f;
                invalidate();
                return;
            }
            progress = 0f;
            animator = ValueAnimator.ofFloat(0f, 1f);
            animator.setDuration(640);
            animator.setInterpolator(new android.view.animation.OvershootInterpolator(0.9f));
            animator.addUpdateListener(a -> {
                progress = (float) a.getAnimatedValue();
                invalidate();
            });
            animator.start();
        }

        private List<Piece> current() {
            List<Piece> now = new ArrayList<>();
            int count = Math.max(from.size(), to.size());
            float colorSafe = progress;
            for (int i = 0; i < count; i++) {
                Piece a = i < from.size() ? from.get(i) : Piece.gone();
                Piece b = i < to.size() ? to.get(i) : Piece.gone();
                Piece piece = Piece.between(a, b, colorSafe);
                // The shape may overshoot; its colour must not.
                piece.color = mix(a.color, b.color, Math.max(0f, Math.min(1f, colorSafe)));
                now.add(piece);
            }
            return now;
        }

        private void box(float x, float y, float w, float h, float r, int color) {
            building.add(new Piece(x, y, w, h, r, 0, 0, color));
        }

        private void dot(float x, float y, float r, int color) {
            building.add(new Piece(x - r, y - r, r * 2, r * 2, r, 0, 0, color));
        }

        private void line(float x1, float y1, float x2, float y2, float width, int color) {
            float length = (float) Math.hypot(x2 - x1, y2 - y1) + width;
            float turn = (float) Math.toDegrees(Math.atan2(y2 - y1, x2 - x1));
            building.add(new Piece((x1 + x2 - length) / 2, (y1 + y2 - width) / 2, length, width, width / 2,
                    turn, 0, color));
        }

        private void triangle(float x, float y, float size, int color) {
            building.add(new Piece(x - size * 0.4f, y - size * 0.6f, size, size * 1.2f, 0, 0, 1, color));
        }

        private List<Piece> pieces(Page page, int seed) {
            building = new ArrayList<>();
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
                    box(114, 40, 92, 90, 44, accent);
                    box(132, 58, 56, 70, 28, card);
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
            return building;
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float scale = Math.min(getWidth() / 320f, getHeight() / 300f);
            canvas.translate((getWidth() - 320 * scale) / 2f, (getHeight() - 300 * scale) / 2f);
            canvas.scale(scale, scale);
            for (Piece piece : current()) {
                if (piece.w <= 0 || piece.h <= 0) continue;
                paint.setColor(piece.color);
                canvas.save();
                canvas.rotate(piece.turn, piece.x + piece.w / 2, piece.y + piece.h / 2);
                if (piece.point > 0.5f) {
                    path.reset();
                    path.moveTo(piece.x, piece.y);
                    path.lineTo(piece.x + piece.w, piece.y + piece.h / 2);
                    path.lineTo(piece.x, piece.y + piece.h);
                    path.close();
                    canvas.drawPath(path, paint);
                } else {
                    float r = Math.max(0, Math.min(piece.r, Math.min(piece.w, piece.h) / 2));
                    canvas.drawRoundRect(piece.x, piece.y, piece.x + piece.w, piece.y + piece.h, r, r, paint);
                }
                canvas.restore();
            }
        }
    }

    /** Page dots that stretch into segments and back. */
    private final class Indicator extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float page, segments;
        private ValueAnimator animator;

        Indicator(Context context) {
            super(context);
        }

        void target(int to, boolean asSegments, boolean animate) {
            if (animator != null) animator.cancel();
            float fromPage = page, fromShape = segments, toShape = asSegments ? 1f : 0f;
            if (!animate) {
                page = to;
                segments = toShape;
                invalidate();
                return;
            }
            animator = ValueAnimator.ofFloat(0f, 1f);
            animator.setDuration(480);
            animator.addUpdateListener(a -> {
                float f = (float) a.getAnimatedValue();
                page = fromPage + (to - fromPage) * f;
                segments = fromShape + (toShape - fromShape) * f;
                invalidate();
            });
            animator.start();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int total = pages.size();
            float gap = dp(5), dot = dp(8), wide = dp(22), height = dot - segments * dp(3);
            float segment = (getWidth() - gap * (total - 1)) / total;
            float x = 0, y = (getHeight() - height) / 2f;
            for (int i = 0; i < total; i++) {
                float near = Math.max(0f, 1f - Math.abs(i - page));
                float asDot = dot + (wide - dot) * near;
                float width = asDot + (segment - asDot) * segments;
                float lit = near + (Math.max(near, i < page ? 1f : 0f) - near) * segments;
                paint.setColor(mix(0xFF3A3A3C, accent, lit));
                canvas.drawRoundRect(x, y, x + width, y + height, height / 2, height / 2, paint);
                x += width + gap;
            }
        }
    }
}
