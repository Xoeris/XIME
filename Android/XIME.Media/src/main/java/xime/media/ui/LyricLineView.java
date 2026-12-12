package xime.media.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.util.TypedValue;
import android.view.View;

import java.util.ArrayList;
import java.util.List;

import xime.media.R;
import xime.media.music.lyrics.Lyrics;

/**
 * One lyric line drawn word-by-word on a canvas.
 *
 * Active line: every word zooms in, lifts and glows while it is sung, a soft gradient
 * sweeps across it, then it eases back. Time is extrapolated per frame so the animation
 * stays smooth between the ~30ms playback ticks.
 *
 * Interlude: when the gap before this line is long, a header with three dots fills in
 * one by one across the gap, breathes, then pops out right as the line begins.
 */
public class LyricLineView extends View {

    private static final int FUTURE = 0x66FFFFFF;
    private static final int SUNG = 0xFFFFFFFF;
    /** Max ms the clock is extrapolated past the last playback tick (freezes on pause/stall). */
    private static final long MAX_EXTRAPOLATE_MS = 150;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float dp;
    private final float padH;
    private final float padV;
    private final float headerH;
    private int glowColor = 0xFF00FFFF;

    private Lyrics.LyricLine line;
    private String[] tok = new String[0];
    private long[] tStart = new long[0];
    private long[] tDur = new long[0];
    private float[] tx = new float[0];
    private float[] tw = new float[0];
    private int[] tRow = new int[0];
    private int rows = 1;
    private float rowH;

    private long gapStart = -1;
    private long gapEnd = -1;
    private boolean active;
    /** Dim factor for the text only, so interlude dots in the same view stay bright. */
    private float textAlpha = 1f;

    private long baseTime = -1;
    private long baseStamp;
    private boolean looping;

    private final Runnable frame = new Runnable() {
        @Override
        public void run() {
            looping = false;
            invalidate();
            ensureLoop();
        }
    };

    public LyricLineView(Context context) {
        super(context);
        dp = context.getResources().getDisplayMetrics().density;
        padH = 24 * dp;
        padV = 12 * dp;
        headerH = 56 * dp;
        paint.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 26,
                context.getResources().getDisplayMetrics()));
        Typeface tf = null;
        try {
            tf = androidx.core.content.res.ResourcesCompat.getFont(context, R.font.montserrat_bold);
        } catch (Exception ignored) {}
        if (tf == null) {
            tf = Typeface.create("sans-serif-medium", Typeface.BOLD);
        }
        paint.setTypeface(tf);
        dotPaint.setStyle(Paint.Style.FILL);
        Paint.FontMetrics fm = paint.getFontMetrics();
        rowH = (fm.descent - fm.ascent) * 1.18f;
    }

    public void setGlowColor(int color) {
        this.glowColor = color;
    }

    public void setLine(Lyrics.LyricLine newLine, long gapStart, long gapEnd) {
        if (newLine == this.line && gapStart == this.gapStart && gapEnd == this.gapEnd) return;
        this.line = newLine;
        this.gapStart = gapStart;
        this.gapEnd = gapEnd;
        buildTokens();
        requestLayout();
        invalidate();
    }

    public void setTextAlpha(float a) {
        if (this.textAlpha == a) return;
        this.textAlpha = a;
        invalidate();
    }

    public void setActive(boolean active) {
        if (this.active == active) return;
        this.active = active;
        invalidate();
        ensureLoop();
    }

    public interface OnWordClickListener {
        void onWordClick(Lyrics.LyricLine line, int wordIndex, long targetTimeMs);
    }
    private OnWordClickListener wordClickListener;

    public void setOnWordClickListener(OnWordClickListener listener) {
        this.wordClickListener = listener;
    }

    private float downX, downY;

    @Override
    public boolean onTouchEvent(android.view.MotionEvent event) {
        switch (event.getActionMasked()) {
            case android.view.MotionEvent.ACTION_DOWN:
                downX = event.getX();
                downY = event.getY();
                return true;
            case android.view.MotionEvent.ACTION_UP:
                float dx = Math.abs(event.getX() - downX);
                float dy = Math.abs(event.getY() - downY);
                float slop = 8f * dp;
                if (dx <= slop && dy <= slop) {
                    handleClick(event.getX(), event.getY());
                    performClick();
                    return true;
                }
                break;
        }
        return super.onTouchEvent(event);
    }

    @Override
    public boolean performClick() {
        return super.performClick();
    }

    private void handleClick(float x, float y) {
        if (line == null) return;
        float top = gapStart >= 0 ? headerH : 0;
        
        // Check if clicked in header dots area
        if (gapStart >= 0 && y < headerH) {
            if (wordClickListener != null) {
                wordClickListener.onWordClick(line, -1, gapStart);
            }
            return;
        }

        // Check if any word was touched
        int hitIndex = -1;
        for (int i = 0; i < tok.length; i++) {
            float rowTop = top + padV + tRow[i] * rowH;
            float rowBottom = rowTop + rowH;
            float wordLeft = tx[i] - 4f * dp;
            float wordRight = tx[i] + tw[i] + 4f * dp;

            if (y >= rowTop && y <= rowBottom && x >= wordLeft && x <= wordRight) {
                hitIndex = i;
                break;
            }
        }

        if (wordClickListener != null) {
            if (hitIndex >= 0 && hitIndex < tStart.length && tStart[hitIndex] >= 0) {
                wordClickListener.onWordClick(line, hitIndex, tStart[hitIndex]);
            } else {
                // If clicked the line area outside specific word bounds, seek to line start
                wordClickListener.onWordClick(line, -1, line.time >= 0 ? line.time : 0);
            }
        }
    }

    /** Feeds the playback position (ms). */
    public void setClock(long timeMs) {
        baseTime = timeMs;
        baseStamp = SystemClock.uptimeMillis();
        ensureLoop();
        invalidate();
    }

    private long now() {
        if (baseTime < 0) return -1;
        long el = SystemClock.uptimeMillis() - baseStamp;
        return baseTime + Math.min(el, MAX_EXTRAPOLATE_MS);
    }

    private boolean inGap(long t) {
        return gapStart >= 0 && t >= gapStart && t <= gapEnd + 450;
    }

    private void ensureLoop() {
        if (looping || !isAttachedToWindow() || baseTime < 0) return;
        long sinceTick = SystemClock.uptimeMillis() - baseStamp;
        if (sinceTick > 600) return;
        if (!active && !inGap(now())) return;
        looping = true;
        postOnAnimation(frame);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        ensureLoop();
    }

    @Override
    protected void onDetachedFromWindow() {
        removeCallbacks(frame);
        looping = false;
        super.onDetachedFromWindow();
    }

    private boolean hasWordSync = false;

    private void buildTokens() {
        List<String> ts = new ArrayList<>();
        List<Long> starts = new ArrayList<>();
        List<Long> durs = new ArrayList<>();
        hasWordSync = false;
        if (line != null) {
            String text = line.text == null ? "" : line.text;

            // Detect if this line has real word-by-word timestamps
            if (line.words != null && !line.words.isEmpty()) {
                for (Lyrics.LyricLine.Word w : line.words) {
                    if (w.startTime != -1) {
                        hasWordSync = true;
                        break;
                    }
                }
            }

            if (hasWordSync) {
                for (Lyrics.LyricLine.Word w : line.words) {
                    if (w.text == null || w.text.isEmpty()) continue;
                    ts.add(w.text);
                    starts.add(w.startTime);
                    durs.add(w.duration);
                }
            } else {
                // Line-synced only: split text by words preserving whitespace so lines wrap naturally
                java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\S+\\s*").matcher(text);
                while (m.find()) {
                    String part = m.group();
                    if (!part.isEmpty()) {
                        ts.add(part);
                        starts.add(line.time);
                        durs.add(Math.max(50L, line.duration));
                    }
                }
            }

            if (ts.isEmpty() && !text.isEmpty()) {
                ts.add(text);
                starts.add(line.time);
                durs.add(Math.max(50L, line.duration));
            }
        }
        int n = ts.size();
        tok = ts.toArray(new String[0]);
        tStart = new long[n];
        tDur = new long[n];
        tx = new float[n];
        tw = new float[n];
        tRow = new int[n];
        for (int i = 0; i < n; i++) {
            tStart[i] = starts.get(i);
            tDur[i] = durs.get(i);
        }
    }

    private static boolean endsWithWs(String s) {
        return !s.isEmpty() && Character.isWhitespace(s.charAt(s.length() - 1));
    }

    private static String stripEnd(String s) {
        int e = s.length();
        while (e > 0 && Character.isWhitespace(s.charAt(e - 1))) e--;
        return s.substring(0, e);
    }

    private void layoutTokens(float avail) {
        int n = tok.length;
        float[] fw = new float[n];
        float spaceW = paint.measureText(" ");
        for (int i = 0; i < n; i++) {
            tw[i] = paint.measureText(stripEnd(tok[i]));
            if (endsWithWs(tok[i])) {
                fw[i] = paint.measureText(tok[i]);
            } else if (i < n - 1 && !tok[i].endsWith("-")) {
                fw[i] = tw[i] + spaceW;
            } else {
                fw[i] = tw[i];
            }
        }
        int row = 0;
        float cur = 0;
        int i = 0;
        while (i < n) {
            int j = i;
            float unitW = 0;
            while (true) {
                unitW += fw[j];
                if (endsWithWs(tok[j]) || !tok[j].endsWith("-") || j == n - 1) break;
                j++;
            }
            float unitFit = unitW - (fw[j] - tw[j]);
            if (cur > 0 && cur + unitFit > avail) {
                row++;
                cur = 0;
            }
            for (int k = i; k <= j; k++) {
                tRow[k] = row;
                tx[k] = cur;
                cur += fw[k];
            }
            i = j + 1;
        }
        rows = n == 0 ? 1 : row + 1;
        for (int k = 0; k < n; k++) tx[k] += padH;
    }

    private float lastLayoutWidth = -1f;

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (w > 0 && w != oldw && Math.abs(w - lastLayoutWidth) > 1f) {
            lastLayoutWidth = w;
            layoutTokens(Math.max(1f, w - 2 * padH));
            post(this::requestLayout);
            invalidate();
        }
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        int w = MeasureSpec.getSize(widthSpec);
        if (w <= 0) w = (int) (320 * dp);
        lastLayoutWidth = w;
        layoutTokens(Math.max(1f, w - 2 * padH));
        float h = rows * rowH + 2 * padV + (gapStart >= 0 ? headerH : 0);
        setMeasuredDimension(w, (int) Math.ceil(h));
    }

    private static float clamp01(float v) {
        return v < 0 ? 0 : (v > 1 ? 1 : v);
    }

    private static float easeOut(float x) {
        float inv = 1f - x;
        return 1f - inv * inv * inv;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        long t = now();
        float top = 0;
        if (gapStart >= 0) {
            drawDots(canvas, t);
            top = headerH;
        }
        Paint.FontMetrics fm = paint.getFontMetrics();
        float baseOff = rowH / 2f - (fm.ascent + fm.descent) / 2f;

        for (int i = 0; i < tok.length; i++) {
            float rowTop = top + padV + tRow[i] * rowH;
            float baseline = rowTop + baseOff;
            float x = tx[i];

            if (!active || t < 0) {
                paint.clearShadowLayer();
                paint.setShader(null);
                paint.setColor(FUTURE);
                paint.setAlpha((int) (paint.getAlpha() * textAlpha));
                canvas.drawText(tok[i], x, baseline, paint);
                continue;
            }

            if (!hasWordSync) {
                // Line-synced only: the entire active line is cleanly highlighted and slightly scaled
                canvas.save();
                float cx = x + tw[i] / 2f;
                float cy = rowTop + rowH / 2f;
                canvas.scale(1.04f, 1.04f, cx, cy);
                canvas.translate(0, -2f * dp);
                paint.setShadowLayer(10f * dp, 0, 0,
                        Color.argb(140, Color.red(glowColor), Color.green(glowColor), Color.blue(glowColor)));
                paint.setColor(SUNG);
                paint.setShader(null);
                paint.setAlpha((int) (paint.getAlpha() * textAlpha));
                canvas.drawText(tok[i], x, baseline, paint);
                canvas.restore();
                continue;
            }

            long dur = Math.max(60L, tDur[i]);
            float p = clamp01((t - tStart[i]) / (float) dur);
            float rise = easeOut(clamp01((t - tStart[i]) / (float) Math.max(120L, Math.min(dur, 450L))));
            float fall = clamp01((t - (tStart[i] + dur)) / 450f);
            float bump = rise * (1f - fall);

            canvas.save();
            float cx = x + tw[i] / 2f;
            float cy = rowTop + rowH / 2f;
            float sc = 1f + 0.10f * bump;
            canvas.scale(sc, sc, cx, cy);
            canvas.translate(0, -3f * dp * bump);

            if (bump > 0.01f) {
                int a = (int) (210 * bump);
                paint.setShadowLayer(14f * dp * bump, 0, 0,
                        Color.argb(a, Color.red(glowColor), Color.green(glowColor), Color.blue(glowColor)));
            } else {
                paint.clearShadowLayer();
            }

            if (p <= 0f) {
                paint.setShader(null);
                paint.setColor(FUTURE);
            } else if (p >= 1f) {
                paint.setShader(null);
                paint.setColor(SUNG);
            } else {
                float soft = 0.35f;
                float a = clamp01(p * (1f + soft) - soft);
                float b = clamp01(p * (1f + soft));
                paint.setShader(new LinearGradient(x, 0, x + Math.max(1f, tw[i]), 0,
                        new int[]{SUNG, SUNG, FUTURE, FUTURE},
                        new float[]{0f, a, b, 1f}, Shader.TileMode.CLAMP));
            }
            paint.setAlpha((int) (paint.getAlpha() * textAlpha));
            canvas.drawText(tok[i], x, baseline, paint);
            canvas.restore();
        }
        paint.setShader(null);
        paint.clearShadowLayer();
    }

    private static float smooth(float x) {
        x = clamp01(x);
        return x * x * (3f - 2f * x);
    }

    /**
     * Sequential jumping per dot (Spotify style):
     * Each segment of the pause gap is timed to count down to the next lyric line:
     * - Dot 0 jumps, lands, stays glowing/full.
     * - Dot 1 jumps, lands, stays glowing/full.
     * - Dot 2 jumps, lands, stays glowing/full.
     * - All 3 dots then float away upward as the upcoming line begins.
     */
    private void drawDots(Canvas canvas, long t) {
        float span = Math.max(1f, gapEnd - gapStart);
        float p = t < 0 ? 0f : clamp01((t - gapStart) / span);
        float enter = t < 0 ? 0f : smooth((t - (gapStart - 300)) / 300f);
        float exit = t < 0 ? 0f : smooth((t - (gapEnd - 350)) / 350f);
        float presence = enter * (1f - exit);

        float cy = headerH / 2f;
        float spacing = 20f * dp;
        float r0 = 4.5f * dp;
        float cx = padH + spacing;

        for (int k = 0; k < 3; k++) {
            // Fraction of interval dedicated to dot k's jump window
            // e.g., dot 0 jumps during [0.0, 0.33], dot 1 during [0.33, 0.66], dot 2 during [0.66, 1.0]
            float segStart = k / 3f;
            float segEnd = (k + 1) / 3f;
            float segProgress = clamp01((p - segStart) / (segEnd - segStart));

            // Jump only occurs during the first 65% of its designated segment; then lands and settles
            float jumpFrac = clamp01(segProgress / 0.65f);
            float jumpCurve = (float) Math.sin(Math.PI * jumpFrac); // 0 -> 1 -> 0 parabola

            // Has this dot finished its jump? Once jumped, it stays filled (active)
            boolean hasJumped = p >= segStart;
            boolean isLanded = p >= segStart + (segEnd - segStart) * 0.65f;

            // Jump height: jumps up by 8dp at peak
            float jumpY = 8.5f * dp * jumpCurve * presence;
            // Float away upwards at exit
            float exitY = 18f * dp * exit;
            float y = cy - jumpY - exitY;
            float x = cx + (k - 1) * spacing;

            // Scale & alpha:
            // Unfilled/idle dot: smaller (0.75x) and dim (alpha ~0.35)
            // While jumping & landed: grows to 1.15x / 1.0x and full bright white (1.0)
            float fillProgress = smooth(clamp01(segProgress / 0.5f));
            float baseAlpha = 0.32f + 0.15f * enter;
            float alpha = (baseAlpha + (1f - baseAlpha) * fillProgress) * (1f - exit);

            float baseScale = 0.75f + 0.25f * fillProgress;
            // While at peak of jump, slight expansion
            float jumpScale = 0.18f * jumpCurve;
            float r = r0 * (baseScale + jumpScale) * (1f + 0.25f * exit);

            // Radiant white glow / halo when active or mid-jump
            float haloStrength = fillProgress * presence * (1f - exit);
            if (haloStrength > 0.02f) {
                dotPaint.setColor(Color.argb((int) (45 * haloStrength), 255, 255, 255));
                canvas.drawCircle(x, y, r * 2.3f, dotPaint);
                dotPaint.setColor(Color.argb((int) (80 * haloStrength), 255, 255, 255));
                canvas.drawCircle(x, y, r * 1.5f, dotPaint);
            }

            dotPaint.setColor(Color.argb((int) (255 * clamp01(alpha)), 255, 255, 255));
            canvas.drawCircle(x, y, r, dotPaint);
        }
    }
}
