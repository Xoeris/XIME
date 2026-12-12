package xime.ui.onboarding;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * A small, faithful screen of an app, stacked from real views: rows never gap or overlap because layout places
 * them. Every block is a surface that can morph into the next page's block.
 */
public final class GuideScreen {
    private static final int WHITE = 0xFFFFFFFF, MUTED = 0xFF9A9AA5, LINE = 0x22FFFFFF;

    private final Context context;
    private final int accent, surface;
    private final float corner;
    private final Typeface type;
    final Block window;
    final List<Block> blocks = new ArrayList<>();
    private final LinearLayout stack;

    GuideScreen(Context context, int accent, int surface, float corner, Typeface type) {
        this.context = context;
        this.accent = accent;
        this.surface = surface;
        this.corner = corner;
        this.type = type;
        window = new Block(context, surface, dp(Math.min(corner + 4, 28)));
        stack = column();
        stack.setPadding(dp(12), dp(12), dp(12), dp(12));
        window.addView(stack, new FrameLayout.LayoutParams(-1, -2));
    }

    /** A rounded surface that can be drawn anywhere between an earlier block's outline and its own. */
    static final class Block extends FrameLayout {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path clip = new Path();
        private final RectF rect = new RectF();
        final int color;
        final float radius;
        /** Where the morph starts, relative to this block; null when it has no predecessor. */
        RectF from;
        int fromColor;
        float fromRadius;
        float progress = 1f;

        Block(Context context, int color, float radius) {
            super(context);
            this.color = color;
            this.radius = radius;
            setWillNotDraw(false);
            setClipChildren(false);
            setClipToPadding(false);
        }

        void morph(float f) {
            progress = f;
            float content = Math.max(0f, Math.min(1f, (f - 0.1f) / 0.6f));
            for (int i = 0; i < getChildCount(); i++) {
                View child = getChildAt(i);
                // The window's own child holds the other blocks, which fade themselves.
                if (child.getTag() != null) continue;
                child.setAlpha(content);
                child.setTranslationY((1f - f) * 18 * getResources().getDisplayMetrics().density);
            }
            if (from == null) {
                float s = 0.86f + 0.14f * f;
                setScaleX(s);
                setScaleY(s);
                setAlpha(Math.max(0f, Math.min(1f, f * 1.4f)));
            }
            invalidate();
        }

        @Override
        public void draw(Canvas canvas) {
            float f = progress, r = radius;
            int fill = color;
            if (from == null) {
                rect.set(0, 0, getWidth(), getHeight());
            } else {
                rect.set(from.left * (1 - f), from.top * (1 - f),
                        from.right + (getWidth() - from.right) * f, from.bottom + (getHeight() - from.bottom) * f);
                r = fromRadius + (radius - fromRadius) * f;
                fill = mix(fromColor, color, Math.max(0f, Math.min(1f, f)));
            }
            paint.setColor(fill);
            canvas.drawRoundRect(rect, r, r, paint);
            int save = canvas.save();
            clip.reset();
            clip.addRoundRect(rect, r, r, Path.Direction.CW);
            canvas.clipPath(clip);
            super.draw(canvas);
            canvas.restoreToCount(save);
        }
    }

    static int mix(int a, int b, float f) {
        return Color.argb(Math.round(Color.alpha(a) + (Color.alpha(b) - Color.alpha(a)) * f),
                Math.round(Color.red(a) + (Color.red(b) - Color.red(a)) * f),
                Math.round(Color.green(a) + (Color.green(b) - Color.green(a)) * f),
                Math.round(Color.blue(a) + (Color.blue(b) - Color.blue(a)) * f));
    }

    // ── Pieces ────────────────────────────────────────────────────────────────

    private int dp(float value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(context);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setClipChildren(false);
        layout.setClipToPadding(false);
        layout.setTag("stack");
        return layout;
    }

    private LinearLayout line() {
        LinearLayout layout = new LinearLayout(context);
        layout.setGravity(Gravity.CENTER_VERTICAL);
        return layout;
    }

    private TextView text(String value, float size, int color, boolean bold) {
        TextView view = new TextView(context);
        view.setText(value);
        // The picture keeps its proportions whatever the system font size.
        view.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, size);
        view.setTextColor(color);
        view.setTypeface(type, bold ? Typeface.BOLD : Typeface.NORMAL);
        view.setSingleLine();
        view.setEllipsize(TextUtils.TruncateAt.END);
        view.setIncludeFontPadding(false);
        // Only as wide as the words, so centred columns centre them.
        view.setLayoutParams(new LinearLayout.LayoutParams(-2, -2));
        return view;
    }

    private ImageView icon(int res, int color) {
        ImageView view = new ImageView(context);
        view.setImageResource(res);
        view.setColorFilter(color);
        return view;
    }

    private View badge(int res, int fill, int tint, int size) {
        ImageView view = icon(res, tint);
        int pad = dp(size * 0.23f);
        view.setPadding(pad, pad, pad, pad);
        android.graphics.drawable.GradientDrawable back = new android.graphics.drawable.GradientDrawable();
        back.setColor(fill);
        back.setCornerRadius(dp(Math.min(corner, size / 2f)));
        view.setBackground(back);
        view.setLayoutParams(new LinearLayout.LayoutParams(dp(size), dp(size)));
        return view;
    }

    private LinearLayout.LayoutParams fill(int width) {
        return new LinearLayout.LayoutParams(width, -2, width == 0 ? 1f : 0f);
    }

    private Block add(View content, int color, int padX, int padY) {
        Block block = new Block(context, color, dp(Math.min(corner, 18)));
        content.setPadding(dp(padX), dp(padY), dp(padX), dp(padY));
        block.addView(content, new FrameLayout.LayoutParams(-1, -2));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        if (!blocks.isEmpty()) params.topMargin = dp(8);
        stack.addView(block, params);
        blocks.add(block);
        return block;
    }

    private int raised() {
        return mix(surface, WHITE, 0.06f);
    }

    private int soft() {
        return mix(surface, accent, 0.28f);
    }

    /** The screen's title bar. */
    public void top(int icon, String title, int action) {
        LinearLayout row = line();
        row.addView(badge(icon, accent, Color.BLACK, 30));
        TextView name = text(title, 16, WHITE, true);
        LinearLayout.LayoutParams params = fill(0);
        params.setMarginStart(dp(10));
        row.addView(name, params);
        if (action != 0) row.addView(icon(action, MUTED), new LinearLayout.LayoutParams(dp(20), dp(20)));
        add(row, 0x00000000 | (surface & 0x00FFFFFF), 2, 2);
    }

    public void search(String hint) {
        LinearLayout row = line();
        row.addView(icon(xime.R.drawable.xoeris_search, MUTED), new LinearLayout.LayoutParams(dp(18), dp(18)));
        TextView t = text(hint, 13, MUTED, false);
        t.setPadding(dp(8), 0, 0, 0);
        row.addView(t, fill(0));
        add(row, raised(), 14, 10);
    }

    public void row(int icon, String title, String detail, String trailing) {
        LinearLayout row = line();
        row.addView(badge(icon, soft(), accent, 36));
        LinearLayout words = new LinearLayout(context);
        words.setOrientation(LinearLayout.VERTICAL);
        words.addView(text(title, 13.5f, WHITE, true));
        TextView sub = text(detail, 11.5f, MUTED, false);
        sub.setPadding(0, dp(4), 0, 0);
        words.addView(sub);
        LinearLayout.LayoutParams params = fill(0);
        params.setMargins(dp(10), 0, dp(8), 0);
        row.addView(words, params);
        if (trailing != null) row.addView(text(trailing, 11.5f, accent, true));
        add(row, raised(), 10, 8);
    }

    /** A grid of labelled tiles. */
    public void tiles(int columns, int[] icons, String[] labels) {
        LinearLayout grid = new LinearLayout(context);
        grid.setOrientation(LinearLayout.VERTICAL);
        LinearLayout row = null;
        for (int i = 0; i < icons.length; i++) {
            if (i % columns == 0) {
                row = new LinearLayout(context);
                grid.addView(row, new LinearLayout.LayoutParams(-1, -2));
            }
            LinearLayout cell = new LinearLayout(context);
            cell.setOrientation(LinearLayout.VERTICAL);
            cell.setGravity(Gravity.CENTER_HORIZONTAL);
            cell.setPadding(dp(2), dp(6), dp(2), dp(6));
            cell.addView(badge(icons[i], i == 0 ? accent : soft(), i == 0 ? Color.BLACK : accent, 44));
            TextView label = text(labels[i], 11, WHITE, false);
            label.setGravity(Gravity.CENTER);
            label.setPadding(0, dp(6), 0, 0);
            cell.addView(label, new LinearLayout.LayoutParams(-1, -2));
            row.addView(cell, new LinearLayout.LayoutParams(0, -2, 1f));
        }
        add(grid, raised(), 6, 6);
    }

    /** A gallery grid; bit i of {@code selected} ticks photo i. */
    public void photos(int columns, int rows, int selected, int seed) {
        LinearLayout grid = new LinearLayout(context);
        grid.setOrientation(LinearLayout.VERTICAL);
        for (int r = 0; r < rows; r++) {
            LinearLayout row = new LinearLayout(context);
            for (int c = 0; c < columns; c++) {
                int i = r * columns + c;
                LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, dp(rows > 2 ? 64 : 76), 1f);
                params.setMargins(dp(2), dp(2), dp(2), dp(2));
                row.addView(new Photo(context, seed + i, (selected >> i & 1) == 1, false), params);
            }
            grid.addView(row);
        }
        add(grid, raised(), 4, 4);
    }

    /** A video frame with a play button. */
    public void video(int seed, String caption) {
        LinearLayout column = new LinearLayout(context);
        column.setOrientation(LinearLayout.VERTICAL);
        column.addView(new Photo(context, seed, false, true), new LinearLayout.LayoutParams(-1, dp(132)));
        if (caption != null) {
            TextView t = text(caption, 11.5f, MUTED, false);
            t.setPadding(dp(4), dp(8), 0, dp(2));
            column.addView(t);
        }
        add(column, raised(), 6, 6);
    }

    /** Source code with line numbers; words in {@code marks} take the accent. */
    public void code(String file, String[] lines, String... marks) {
        LinearLayout column = new LinearLayout(context);
        column.setOrientation(LinearLayout.VERTICAL);
        TextView name = text(file, 11, accent, true);
        name.setPadding(0, 0, 0, dp(6));
        column.addView(name);
        for (int i = 0; i < lines.length; i++) {
            SpannableString value = new SpannableString(lines[i]);
            for (String mark : marks) {
                for (int at = lines[i].indexOf(mark); at >= 0; at = lines[i].indexOf(mark, at + mark.length())) {
                    value.setSpan(new ForegroundColorSpan(accent), at, at + mark.length(),
                            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
            }
            LinearLayout row = line();
            TextView number = text(String.valueOf(i + 1), 10.5f, 0xFF5C5C66, false);
            number.setTypeface(Typeface.MONOSPACE);
            row.addView(number, new LinearLayout.LayoutParams(dp(22), -2));
            TextView code = text("", 11.5f, 0xFFE4E4EA, false);
            code.setTypeface(Typeface.MONOSPACE);
            code.setText(value);
            row.addView(code, fill(0));
            row.setPadding(0, dp(3), 0, dp(3));
            column.addView(row);
        }
        add(column, 0xFF0B0D11, 12, 10);
    }

    public void terminal(String... lines) {
        LinearLayout column = new LinearLayout(context);
        column.setOrientation(LinearLayout.VERTICAL);
        for (String value : lines) {
            TextView t = text(value, 11.5f, value.startsWith("$") ? accent : 0xFFD0D0D8, false);
            t.setTypeface(Typeface.MONOSPACE);
            t.setPadding(0, dp(3), 0, dp(3));
            column.addView(t);
        }
        add(column, 0xFF050507, 12, 10);
    }

    public void player(String title, String artist, int seed) {
        LinearLayout column = new LinearLayout(context);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setGravity(Gravity.CENTER_HORIZONTAL);
        column.addView(new Photo(context, seed, false, false), new LinearLayout.LayoutParams(dp(116), dp(116)));
        TextView name = text(title, 15, WHITE, true);
        name.setPadding(0, dp(10), 0, 0);
        column.addView(name);
        TextView by = text(artist, 12, MUTED, false);
        by.setPadding(0, dp(4), 0, dp(8));
        column.addView(by);
        column.addView(new Bar(context, 0.42f), new LinearLayout.LayoutParams(-1, dp(5)));
        LinearLayout controls = line();
        controls.setGravity(Gravity.CENTER);
        controls.setPadding(0, dp(8), 0, 0);
        int[] icons = {xime.R.drawable.xoeris_shuffle, xime.R.drawable.xoeris_skip_previous,
                xime.R.drawable.xoeris_pause, xime.R.drawable.xoeris_skip_next, xime.R.drawable.xoeris_repeat};
        for (int i = 0; i < icons.length; i++) {
            View button = i == 2 ? badge(icons[i], accent, Color.BLACK, 40) : icon(icons[i], WHITE);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(dp(i == 2 ? 40 : 22), dp(i == 2 ? 40 : 22));
            params.setMargins(dp(11), 0, dp(11), 0);
            controls.addView(button, params);
        }
        column.addView(controls);
        add(column, raised(), 14, 12);
    }

    public void lyrics(int current, String... lines) {
        LinearLayout column = new LinearLayout(context);
        column.setOrientation(LinearLayout.VERTICAL);
        for (int i = 0; i < lines.length; i++) {
            TextView t = text(lines[i], i == current ? 17 : 13, i == current ? accent : MUTED, i == current);
            t.setPadding(0, dp(7), 0, dp(7));
            column.addView(t);
        }
        add(column, raised(), 16, 8);
    }

    /** Stacked video, text and sound tracks with a playhead. */
    public void timeline() {
        add(new Timeline(context), raised(), 0, 0);
    }

    public void amount(String payee, String value, String action) {
        LinearLayout column = new LinearLayout(context);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setGravity(Gravity.CENTER_HORIZONTAL);
        column.addView(badge(xime.R.drawable.xoeris_person, soft(), accent, 46));
        TextView name = text(payee, 13, MUTED, false);
        name.setPadding(0, dp(10), 0, dp(6));
        column.addView(name);
        column.addView(text(value, 27, WHITE, true));
        TextView pay = text(action, 13, Color.BLACK, true);
        pay.setGravity(Gravity.CENTER);
        android.graphics.drawable.GradientDrawable back = new android.graphics.drawable.GradientDrawable();
        back.setColor(accent);
        back.setCornerRadius(dp(Math.min(corner, 20)));
        pay.setBackground(back);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, dp(40));
        params.topMargin = dp(14);
        column.addView(pay, params);
        add(column, raised(), 16, 14);
    }

    /** A payment code inside the scanner's corners. */
    public void scanner(String caption) {
        LinearLayout column = new LinearLayout(context);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setGravity(Gravity.CENTER_HORIZONTAL);
        column.addView(new Code(context), new LinearLayout.LayoutParams(dp(164), dp(164)));
        TextView t = text(caption, 12, MUTED, false);
        t.setPadding(0, dp(8), 0, 0);
        column.addView(t);
        add(column, 0xFF08080A, 12, 14);
    }

    public void keypad(String title) {
        LinearLayout column = new LinearLayout(context);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setGravity(Gravity.CENTER_HORIZONTAL);
        column.addView(icon(xime.R.drawable.xoeris_guard_lock, accent), new LinearLayout.LayoutParams(dp(30), dp(30)));
        TextView name = text(title, 13, WHITE, true);
        name.setPadding(0, dp(8), 0, dp(8));
        column.addView(name);
        LinearLayout dots = line();
        for (int i = 0; i < 4; i++) {
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(dp(11), dp(11));
            params.setMargins(dp(5), 0, dp(5), dp(6));
            dots.addView(icon(i < 2 ? xime.R.drawable.xoeris_guard_pin_dot
                    : xime.R.drawable.xoeris_guard_pin_dot_empty, accent), params);
        }
        column.addView(dots, new LinearLayout.LayoutParams(-2, -2));
        String[][] keys = {{"1", "2", "3"}, {"4", "5", "6"}, {"7", "8", "9"}, {"0"}};
        for (String[] digits : keys) {
            LinearLayout row = line();
            for (String digit : digits) {
                TextView key = text(digit, 16, WHITE, false);
                key.setGravity(Gravity.CENTER);
                android.graphics.drawable.GradientDrawable back = new android.graphics.drawable.GradientDrawable();
                back.setColor(LINE);
                back.setCornerRadius(dp(Math.min(corner, 19)));
                key.setBackground(back);
                LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(dp(38), dp(38));
                params.setMargins(dp(8), dp(4), dp(8), dp(4));
                row.addView(key, params);
            }
            column.addView(row, new LinearLayout.LayoutParams(-2, -2));
        }
        add(column, raised(), 12, 12);
    }

    public void notice(int icon, String app, String title, String detail) {
        LinearLayout row = line();
        row.addView(badge(icon, accent, Color.BLACK, 34));
        LinearLayout words = new LinearLayout(context);
        words.setOrientation(LinearLayout.VERTICAL);
        words.addView(text(app + "  •  now", 10.5f, MUTED, false));
        TextView t = text(title, 13, WHITE, true);
        t.setPadding(0, dp(4), 0, dp(3));
        words.addView(t);
        words.addView(text(detail, 11.5f, MUTED, false));
        LinearLayout.LayoutParams params = fill(0);
        params.setMarginStart(dp(10));
        row.addView(words, params);
        add(row, raised(), 12, 10);
    }

    public void progress(String label, int percent) {
        LinearLayout column = new LinearLayout(context);
        column.setOrientation(LinearLayout.VERTICAL);
        LinearLayout row = line();
        row.addView(text(label, 12.5f, WHITE, true), fill(0));
        row.addView(text(percent + "%", 12, accent, true));
        column.addView(row);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, dp(5));
        params.topMargin = dp(8);
        column.addView(new Bar(context, percent / 100f), params);
        add(column, raised(), 12, 11);
    }

    /** Buttons of a toolbar. */
    public void actions(int[] icons, String[] labels) {
        LinearLayout row = new LinearLayout(context);
        for (int i = 0; i < icons.length; i++) {
            LinearLayout cell = new LinearLayout(context);
            cell.setOrientation(LinearLayout.VERTICAL);
            cell.setGravity(Gravity.CENTER_HORIZONTAL);
            cell.addView(icon(icons[i], accent), new LinearLayout.LayoutParams(dp(20), dp(20)));
            TextView t = text(labels[i], 10, WHITE, false);
            t.setPadding(0, dp(5), 0, 0);
            cell.addView(t);
            row.addView(cell, new LinearLayout.LayoutParams(0, -2, 1f));
        }
        add(row, raised(), 6, 10);
    }

    /** One clear statement, for welcomes and endings. */
    public void hero(int icon, String title, String detail) {
        LinearLayout column = new LinearLayout(context);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setGravity(Gravity.CENTER_HORIZONTAL);
        column.addView(badge(icon, accent, Color.BLACK, 72));
        TextView t = text(title, 20, WHITE, true);
        t.setPadding(0, dp(12), 0, dp(5));
        column.addView(t);
        column.addView(text(detail, 12, MUTED, false));
        add(column, raised(), 16, 20);
    }

    // ── Drawn content ─────────────────────────────────────────────────────────

    /** A landscape, different for every seed, standing in for a photo or cover. */
    private final class Photo extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path(), clip = new Path();
        private final int seed;
        private final boolean ticked, play;

        Photo(Context context, int seed, boolean ticked, boolean play) {
            super(context);
            this.seed = seed;
            this.ticked = ticked;
            this.play = play;
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth(), h = getHeight();
            int[][] skies = {{0xFF2B5876, 0xFF4E4376}, {0xFFFF9966, 0xFFFF5E62}, {0xFF56CCF2, 0xFF2F80ED},
                    {0xFF134E5E, 0xFF71B280}, {0xFF41295A, 0xFF2F0743}, {0xFFF2994A, 0xFFF2C94C}};
            int[] sky = skies[seed % skies.length];
            clip.reset();
            clip.addRoundRect(0, 0, w, h, dp(8), dp(8), Path.Direction.CW);
            canvas.clipPath(clip);
            paint.setShader(new LinearGradient(0, 0, 0, h, sky[0], sky[1], Shader.TileMode.CLAMP));
            canvas.drawRect(0, 0, w, h, paint);
            paint.setShader(null);
            paint.setColor(0xDDFFF4C2);
            canvas.drawCircle(w * (0.25f + (seed % 3) * 0.25f), h * 0.3f, Math.min(w, h) * 0.11f, paint);
            for (int layer = 0; layer < 2; layer++) {
                paint.setColor(layer == 0 ? 0x66000000 : 0xAA000000);
                float base = h * (0.66f + layer * 0.14f);
                path.reset();
                path.moveTo(0, h);
                path.lineTo(0, base);
                path.quadTo(w * (0.2f + (seed % 4) * 0.08f), base - h * 0.26f, w * 0.52f, base);
                path.quadTo(w * (0.68f + (seed % 3) * 0.06f), base - h * 0.2f, w, base - h * 0.04f);
                path.lineTo(w, h);
                path.close();
                canvas.drawPath(path, paint);
            }
            if (play) {
                paint.setColor(0x99000000);
                canvas.drawCircle(w / 2, h / 2, dp(22), paint);
                paint.setColor(WHITE);
                path.reset();
                path.moveTo(w / 2 - dp(7), h / 2 - dp(10));
                path.lineTo(w / 2 + dp(11), h / 2);
                path.lineTo(w / 2 - dp(7), h / 2 + dp(10));
                path.close();
                canvas.drawPath(path, paint);
            }
            if (ticked) {
                paint.setColor(0x55000000);
                canvas.drawRect(0, 0, w, h, paint);
                paint.setColor(accent);
                canvas.drawCircle(w - dp(12), dp(12), dp(8), paint);
                paint.setColor(Color.BLACK);
                paint.setStrokeWidth(dp(2));
                paint.setStrokeCap(Paint.Cap.ROUND);
                canvas.drawLine(w - dp(16), dp(12), w - dp(13), dp(15), paint);
                canvas.drawLine(w - dp(13), dp(15), w - dp(8), dp(9), paint);
            }
        }
    }

    private final class Bar extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float value;

        Bar(Context context, float value) {
            super(context);
            this.value = value;
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float h = getHeight();
            paint.setColor(LINE);
            canvas.drawRoundRect(0, 0, getWidth(), h, h / 2, h / 2, paint);
            paint.setColor(accent);
            canvas.drawRoundRect(0, 0, getWidth() * value, h, h / 2, h / 2, paint);
        }
    }

    private final class Timeline extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        Timeline(Context context) {
            super(context);
        }

        @Override
        protected void onMeasure(int width, int height) {
            setMeasuredDimension(MeasureSpec.getSize(width), dp(126));
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth();
            paint.setTextSize(dp(9));
            for (int i = 0; i < 5; i++) {
                paint.setColor(MUTED);
                canvas.drawText("00:0" + i * 2, dp(10) + i * (w - dp(20)) / 5, dp(14), paint);
            }
            // Clips butt against each other, as on a real timeline.
            float x = dp(10), clip = (w - dp(20)) / 3f;
            int[] tints = {0xFF4E4376, 0xFF2F80ED, 0xFF134E5E};
            for (int i = 0; i < 3; i++) {
                paint.setColor(tints[i]);
                canvas.drawRoundRect(x + i * clip + dp(1), dp(22), x + (i + 1) * clip - dp(1), dp(60), dp(5), dp(5), paint);
            }
            paint.setColor(accent);
            canvas.drawRoundRect(x + clip * 0.6f, dp(66), x + clip * 1.9f, dp(86), dp(5), dp(5), paint);
            paint.setColor(Color.BLACK);
            canvas.drawText("Summer trip", x + clip * 0.6f + dp(8), dp(79), paint);
            paint.setColor(0xFF2E7D5B);
            canvas.drawRoundRect(x, dp(92), w - dp(10), dp(116), dp(5), dp(5), paint);
            paint.setColor(0xCCFFFFFF);
            paint.setStrokeWidth(dp(2));
            for (float at = x + dp(6); at < w - dp(14); at += dp(5)) {
                float half = dp(2) + Math.abs((float) Math.sin(at * 0.13f) * dp(7));
                canvas.drawLine(at, dp(104) - half, at, dp(104) + half, paint);
            }
            paint.setColor(WHITE);
            canvas.drawRect(w * 0.46f, dp(18), w * 0.46f + dp(2), dp(120), paint);
        }
    }

    /** A payment code with its three corner squares. */
    private final class Code extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        Code(Context context) {
            super(context);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth(), edge = dp(14), inner = w - edge * 2, cell = inner / 21f;
            paint.setColor(WHITE);
            canvas.drawRoundRect(edge - dp(6), edge - dp(6), w - edge + dp(6), w - edge + dp(6), dp(8), dp(8), paint);
            paint.setColor(Color.BLACK);
            for (int y = 0; y < 21; y++) {
                for (int x = 0; x < 21; x++) {
                    boolean corner = x < 8 && y < 8 || x > 12 && y < 8 || x < 8 && y > 12;
                    boolean on;
                    if (corner) {
                        int cx = x > 12 ? x - 14 : x, cy = y > 12 ? y - 14 : y;
                        on = cx >= 0 && cy >= 0 && cx < 7 && cy < 7
                                && (cx == 0 || cy == 0 || cx == 6 || cy == 6 || cx > 1 && cx < 5 && cy > 1 && cy < 5);
                    } else {
                        on = (x * 7 + y * 13 + x * y) % 5 < 2;
                    }
                    if (on) canvas.drawRect(edge + x * cell, edge + y * cell, edge + (x + 1) * cell + 0.5f,
                            edge + (y + 1) * cell + 0.5f, paint);
                }
            }
            paint.setColor(accent);
            float len = dp(22), t = dp(4);
            for (int i = 0; i < 4; i++) {
                float x = i % 2 == 0 ? 0 : w - len, y = i < 2 ? 0 : w - t;
                canvas.drawRect(x, y, x + len, y + t, paint);
                float vx = i % 2 == 0 ? 0 : w - t, vy = i < 2 ? 0 : w - len;
                canvas.drawRect(vx, vy, vx + t, vy + len, paint);
            }
        }
    }
}
