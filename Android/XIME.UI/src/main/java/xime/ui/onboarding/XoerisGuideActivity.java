package xime.ui.onboarding;

import android.Manifest;
import android.app.Activity;
import android.animation.ValueAnimator;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.graphics.PixelFormat;
import android.graphics.PathMeasure;
import android.graphics.ColorFilter;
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
    /** The outline of the panel that holds a page's words. */
    public enum Edge { CHAMFER, WAVE, ARCH, SWEEP, TERMINAL, FLOATING, FILM, RECEIPT }

    /** How progress is marked. */
    public enum Marks { DOTS, SQUARES, LINE, DIAMONDS, PROMPT, ORBIT, FRAMES, STUBS }

    /** What makes one app's guide look like that app. */
    public static final class Look {
        final Edge edge;
        final Marks marks;
        final float corner;
        final Typeface type;
        final int surface;

        public Look(Edge edge, Marks marks, float corner, Typeface type, int surface) {
            this.edge = edge;
            this.marks = marks;
            this.corner = corner;
            this.type = type;
            this.surface = surface;
        }
    }

    public static final class Page {
        final String title, message;
        final int permission;
        final String[] points;

        public Page(String title, String message, String... points) {
            this(NONE, title, message, points);
        }

        private Page(int permission, String title, String message, String[] points) {
            this.permission = permission;
            this.title = title;
            this.message = message;
            this.points = points;
        }

        /** A page that explains one permission and asks for it only when its button is pressed. */
        public static Page ask(int permission, String title, String message, String... points) {
            return new Page(permission, title, message, points);
        }
    }

    private static final String PREFS = "xoeris_guide";
    private static final int REQUEST = 41;

    private final List<Page> pages = new ArrayList<>();
    private Look look;
    private Art art;
    private Indicator indicator;
    private TextView counter, skip, quiet, main;
    private LinearLayout panel, words;
    private EdgeShape panelShape;
    private GradientDrawable mainShape;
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

    protected abstract Look look();

    /** Draws one page's picture on a 320 x 300 sheet. Shapes morph into the next page's in drawing order. */
    protected abstract void draw(Sheet sheet, int page);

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
        look = look();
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
        panelShape = new EdgeShape(look.edge);
        panel.setBackground(panelShape);
        boolean deep = look.edge == Edge.WAVE || look.edge == Edge.ARCH || look.edge == Edge.RECEIPT
                || look.edge == Edge.FILM;
        panel.setPadding(dp(24), dp(deep ? 40 : 22), dp(24), dp(20));
        words = new LinearLayout(this);
        words.setOrientation(LinearLayout.VERTICAL);
        panel.addView(words, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout buttons = new LinearLayout(this);
        quiet = text("", 15, Color.WHITE, true);
        quiet.setGravity(Gravity.CENTER);
        quiet.setSingleLine();
        quiet.setBackground(round(0x22FFFFFF, look.corner));
        buttons.addView(quiet, new LinearLayout.LayoutParams(0, dp(56), 0f));
        main = text("", 16, Color.BLACK, true);
        main.setGravity(Gravity.CENTER);
        mainShape = round(Color.WHITE, look.corner);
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

        indicator.target(index, animate);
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
            row.setBackground(round(0x18FFFFFF, Math.min(look.corner, 16)));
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
        final int[] panelTo = {mix(look.surface, accent, index % 4 == 2 ? 0.16f : index % 4 == 0 ? 0f : 0.07f)};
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
        view.setTypeface(look.type, bold ? Typeface.BOLD : Typeface.NORMAL);
        return view;
    }

    private GradientDrawable round(int color, float radius) {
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

    private static final int POINTS = 72;

    /** One outline, kept as evenly spaced points so that any shape can flow into any other. */
    private static final class Shape {
        final float[] at;
        final int color;

        Shape(float[] at, int color) {
            this.at = at;
            this.color = color;
        }

        static Shape nothing() {
            float[] at = new float[POINTS * 2];
            for (int i = 0; i < POINTS; i++) {
                at[i * 2] = 160;
                at[i * 2 + 1] = 150;
            }
            return new Shape(at, 0);
        }

        static Shape between(Shape a, Shape b, float f) {
            float[] at = new float[POINTS * 2];
            for (int i = 0; i < at.length; i++) at[i] = a.at[i] + (b.at[i] - a.at[i]) * f;
            return new Shape(at, mix(a.color, b.color, Math.max(0f, Math.min(1f, f))));
        }
    }

    private static final class Label {
        final float x, y, size;
        final int color;
        final String value;
        final boolean centred;

        Label(float x, float y, float size, int color, String value, boolean centred) {
            this.x = x;
            this.y = y;
            this.size = size;
            this.color = color;
            this.value = value;
            this.centred = centred;
        }
    }

    /** What an app draws a page with. */
    public static final class Sheet {
        public static final int CARD = 0xFF1C1C1E, HIGH = 0xFF2C2C2E, INK = 0xFF6E6E73, WHITE = 0xFFFFFFFF,
                BLACK = 0xFF000000, BACK = 0xFF0F0F0F;
        public final int accent, soft, faint;
        private final List<Shape> shapes = new ArrayList<>();
        private final List<Label> labels = new ArrayList<>();

        Sheet(int accent) {
            this.accent = accent;
            this.soft = tint(accent, 120);
            this.faint = tint(accent, 45);
        }

        private void add(Path path, int color) {
            PathMeasure measure = new PathMeasure(path, true);
            float length = measure.getLength();
            float[] at = new float[POINTS * 2], point = new float[2];
            for (int i = 0; i < POINTS; i++) {
                measure.getPosTan(length * i / POINTS, point, null);
                at[i * 2] = point[0];
                at[i * 2 + 1] = point[1];
            }
            shapes.add(new Shape(at, color));
        }

        public void box(float x, float y, float w, float h, float r, int color) {
            Path path = new Path();
            path.addRoundRect(x, y, x + w, y + h, r, r, Path.Direction.CW);
            add(path, color);
        }

        public void dot(float x, float y, float r, int color) {
            Path path = new Path();
            path.addCircle(x, y, r, Path.Direction.CW);
            add(path, color);
        }

        /** A closed outline through x, y pairs. */
        public void poly(int color, float... at) {
            Path path = new Path();
            path.moveTo(at[0], at[1]);
            for (int i = 2; i < at.length; i += 2) path.lineTo(at[i], at[i + 1]);
            path.close();
            add(path, color);
        }

        public void hex(float x, float y, float r, int color) {
            float[] at = new float[12];
            for (int i = 0; i < 6; i++) {
                double angle = Math.PI / 3 * i - Math.PI / 2;
                at[i * 2] = x + (float) Math.cos(angle) * r;
                at[i * 2 + 1] = y + (float) Math.sin(angle) * r;
            }
            poly(color, at);
        }

        public void line(float x1, float y1, float x2, float y2, float width, int color) {
            float dx = x2 - x1, dy = y2 - y1, length = (float) Math.max(0.01, Math.hypot(dx, dy));
            float ox = -dy / length * width / 2, oy = dx / length * width / 2;
            poly(color, x1 + ox, y1 + oy, x2 + ox, y2 + oy, x2 - ox, y2 - oy, x1 - ox, y1 - oy);
        }

        /** Part of a ring, or a slice of pie when the thickness equals the radius. */
        public void arc(float x, float y, float r, float thick, float start, float sweep, int color) {
            int steps = 36;
            float[] at = new float[(steps + 1) * 4];
            for (int i = 0; i <= steps; i++) {
                double angle = Math.toRadians(start + sweep * i / steps);
                at[i * 2] = x + (float) Math.cos(angle) * r;
                at[i * 2 + 1] = y + (float) Math.sin(angle) * r;
                int back = at.length - 2 - i * 2;
                at[back] = x + (float) Math.cos(angle) * (r - thick);
                at[back + 1] = y + (float) Math.sin(angle) * (r - thick);
            }
            poly(color, at);
        }

        /** A ribbon that waves from left to right. */
        public void wave(float x, float y, float width, float amplitude, float period, float thick, float phase,
                         int color) {
            int steps = 40;
            float[] at = new float[(steps + 1) * 4];
            for (int i = 0; i <= steps; i++) {
                float px = x + width * i / steps;
                float py = y + (float) Math.sin((px / period + phase) * Math.PI * 2) * amplitude;
                at[i * 2] = px;
                at[i * 2 + 1] = py - thick / 2;
                int back = at.length - 2 - i * 2;
                at[back] = px;
                at[back + 1] = py + thick / 2;
            }
            poly(color, at);
        }

        public void text(float x, float y, float size, int color, String value) {
            labels.add(new Label(x, y, size, color, value, false));
        }

        public void middle(float x, float y, float size, int color, String value) {
            labels.add(new Label(x, y, size, color, value, true));
        }
    }

    private final class Art extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private List<Shape> from = new ArrayList<>(), to = new ArrayList<>();
        private List<Label> oldLabels = new ArrayList<>(), labels = new ArrayList<>();
        private float progress = 1f;
        private ValueAnimator animator;

        Art(Context context) {
            super(context);
        }

        void target(Page page, int index, boolean animate) {
            if (animator != null) animator.cancel();
            from = current();
            oldLabels = labels;
            Sheet sheet = new Sheet(accent);
            XoerisGuideActivity.this.draw(sheet, index);
            to = sheet.shapes;
            labels = sheet.labels;
            setContentDescription(page.title);
            if (!animate) {
                progress = 1f;
                invalidate();
                return;
            }
            progress = 0f;
            animator = ValueAnimator.ofFloat(0f, 1f);
            animator.setDuration(680);
            animator.setInterpolator(new android.view.animation.OvershootInterpolator(0.8f));
            animator.addUpdateListener(a -> {
                progress = (float) a.getAnimatedValue();
                invalidate();
            });
            animator.start();
        }

        private List<Shape> current() {
            List<Shape> now = new ArrayList<>();
            int count = Math.max(from.size(), to.size());
            for (int i = 0; i < count; i++) {
                Shape b = i < to.size() ? to.get(i) : Shape.nothing();
                Shape a = i < from.size() ? from.get(i) : Shape.nothing();
                now.add(progress >= 1f ? b : Shape.between(a, b, progress));
            }
            return now;
        }

        private void write(Canvas canvas, List<Label> words, float alpha) {
            for (Label label : words) {
                paint.setColor(label.color);
                paint.setAlpha(Math.round(Color.alpha(label.color) * alpha));
                paint.setTextSize(label.size);
                paint.setTypeface(Typeface.create(look.type, Typeface.BOLD));
                paint.setTextAlign(label.centred ? Paint.Align.CENTER : Paint.Align.LEFT);
                canvas.drawText(label.value, label.x, label.y, paint);
            }
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float scale = Math.min(getWidth() / 320f, getHeight() / 300f);
            canvas.translate((getWidth() - 320 * scale) / 2f, (getHeight() - 300 * scale) / 2f);
            canvas.scale(scale, scale);
            for (Shape shape : current()) {
                if (Color.alpha(shape.color) == 0) continue;
                paint.setColor(shape.color);
                path.reset();
                path.moveTo(shape.at[0], shape.at[1]);
                for (int i = 2; i < shape.at.length; i += 2) path.lineTo(shape.at[i], shape.at[i + 1]);
                path.close();
                canvas.drawPath(path, paint);
            }
            float f = Math.max(0f, Math.min(1f, progress));
            write(canvas, oldLabels, Math.max(0f, 1f - f * 3f));
            write(canvas, labels, Math.max(0f, (f - 0.55f) / 0.45f));
        }
    }

    /** The words' panel, cut to the app's own outline. */
    private final class EdgeShape extends Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint detail = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final Edge edge;

        EdgeShape(Edge edge) {
            this.edge = edge;
        }

        void setColor(int color) {
            paint.setColor(color);
            invalidateSelf();
        }

        @Override
        public void draw(Canvas canvas) {
            float w = getBounds().width(), h = getBounds().height(), u = dp(1);
            path.reset();
            switch (edge) {
                case CHAMFER:
                    path.moveTo(0, 34 * u);
                    path.lineTo(34 * u, 0);
                    path.lineTo(w * 0.62f, 0);
                    path.lineTo(w * 0.62f + 16 * u, 16 * u);
                    path.lineTo(w, 16 * u);
                    path.lineTo(w, h);
                    path.lineTo(0, h);
                    break;
                case WAVE:
                    path.moveTo(0, 22 * u);
                    path.cubicTo(w * 0.25f, -10 * u, w * 0.45f, 46 * u, w * 0.72f, 22 * u);
                    path.cubicTo(w * 0.86f, 10 * u, w * 0.95f, 10 * u, w, 18 * u);
                    path.lineTo(w, h);
                    path.lineTo(0, h);
                    break;
                case ARCH:
                    path.moveTo(0, 46 * u);
                    path.quadTo(w / 2, -34 * u, w, 46 * u);
                    path.lineTo(w, h);
                    path.lineTo(0, h);
                    break;
                case SWEEP:
                    path.moveTo(0, 110 * u);
                    path.quadTo(0, 0, 130 * u, 0);
                    path.lineTo(w, 0);
                    path.lineTo(w, h);
                    path.lineTo(0, h);
                    break;
                case TERMINAL:
                    path.addRect(0, 0, w, h, Path.Direction.CW);
                    break;
                case FLOATING:
                    path.addRoundRect(12 * u, 0, w - 12 * u, h - 10 * u, 38 * u, 38 * u, Path.Direction.CW);
                    break;
                case FILM:
                    path.addRect(0, 0, w, h, Path.Direction.CW);
                    break;
                case RECEIPT:
                    path.moveTo(0, 14 * u);
                    for (float x = 0; x < w; x += 24 * u) {
                        path.lineTo(x + 12 * u, 0);
                        path.lineTo(x + 24 * u, 14 * u);
                    }
                    path.lineTo(w, h);
                    path.lineTo(0, h);
                    break;
            }
            path.close();
            canvas.drawPath(path, paint);
            if (edge == Edge.TERMINAL) {
                detail.setColor(accent);
                canvas.drawRect(0, 0, w, 2 * u, detail);
            } else if (edge == Edge.FILM) {
                detail.setColor(0xFF0F0F0F);
                for (float x = 10 * u; x < w; x += 26 * u) {
                    canvas.drawRoundRect(x, 9 * u, x + 14 * u, 19 * u, 3 * u, 3 * u, detail);
                }
            }
        }

        @Override
        public void setAlpha(int alpha) {
            paint.setAlpha(alpha);
        }

        @Override
        public void setColorFilter(ColorFilter filter) {
            paint.setColorFilter(filter);
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }

    /** Progress, marked the app's way; the current mark slides and stretches to the next. */
    private final class Indicator extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private float page;
        private ValueAnimator animator;

        Indicator(Context context) {
            super(context);
        }

        void target(int to, boolean animate) {
            if (animator != null) animator.cancel();
            if (!animate) {
                page = to;
                invalidate();
                return;
            }
            animator = ValueAnimator.ofFloat(page, to);
            animator.setDuration(480);
            animator.addUpdateListener(a -> {
                page = (float) a.getAnimatedValue();
                invalidate();
            });
            animator.start();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int total = pages.size(), off = 0xFF3A3A3C;
            float w = getWidth(), mid = getHeight() / 2f, u = dp(1);
            float step = Math.min(18 * u, w / total);
            if (look.marks == Marks.LINE) {
                // A wave that has filled as far as the page reached.
                for (int i = 0; i < 80; i++) {
                    float x = w * i / 80f, next = w * (i + 1) / 80f;
                    paint.setColor(i / 80f <= (page + 1) / total ? accent : off);
                    paint.setStrokeWidth(3 * u);
                    canvas.drawLine(x, mid + (float) Math.sin(x / (7 * u)) * 3 * u,
                            next, mid + (float) Math.sin(next / (7 * u)) * 3 * u, paint);
                }
                return;
            }
            if (look.marks == Marks.PROMPT) {
                paint.setColor(accent);
                paint.setTypeface(Typeface.MONOSPACE);
                paint.setTextSize(13 * u);
                StringBuilder bar = new StringBuilder("$ [");
                for (int i = 0; i < total; i++) bar.append(i <= Math.round(page) ? '#' : '.');
                canvas.drawText(bar.append(']').toString(), 0, mid + 5 * u, paint);
                return;
            }
            if (look.marks == Marks.ORBIT) {
                paint.setColor(off);
                canvas.drawRect(4 * u, mid - u / 2, 4 * u + step * (total - 1), mid + u / 2, paint);
                for (int i = 0; i < total; i++) canvas.drawCircle(4 * u + i * step, mid, 2.5f * u, paint);
                paint.setColor(accent);
                canvas.drawCircle(4 * u + page * step, mid, 6 * u, paint);
                return;
            }
            for (int i = 0; i < total; i++) {
                float near = Math.max(0f, 1f - Math.abs(i - page));
                paint.setColor(mix(off, accent, i < page ? Math.max(near, 0.55f) : near));
                float x = i * step + 5 * u, size = (3.5f + 2 * near) * u;
                switch (look.marks) {
                    case SQUARES:
                        canvas.drawRect(x - size, mid - size, x + size, mid + size, paint);
                        break;
                    case DIAMONDS:
                        path.reset();
                        path.moveTo(x, mid - size * 1.3f);
                        path.lineTo(x + size * 1.3f, mid);
                        path.lineTo(x, mid + size * 1.3f);
                        path.lineTo(x - size * 1.3f, mid);
                        path.close();
                        canvas.drawPath(path, paint);
                        break;
                    case FRAMES:
                        canvas.drawRoundRect(x - 5 * u, mid - size, x + 5 * u, mid + size, u, u, paint);
                        break;
                    case STUBS:
                        canvas.drawRect(x - u - near * 2 * u, mid - 6 * u, x + u + near * 2 * u, mid + 6 * u, paint);
                        break;
                    default:
                        canvas.drawCircle(x, mid, size, paint);
                }
            }
        }
    }
}
