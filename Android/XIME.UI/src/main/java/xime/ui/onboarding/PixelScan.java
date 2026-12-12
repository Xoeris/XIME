package xime.ui.onboarding;

import android.app.Activity;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RuntimeShader;
import android.graphics.Shader;
import android.os.Build;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.RequiresApi;

/**
 * The Voltrix "Pixel Scan" transition: a glowing front crosses the screen left to right and turns a frozen
 * picture of the outgoing screen into the live one underneath, block by block. The shader is a port of
 * Voltrix's Compositor/src/pixel_scan.frag.
 */
final class PixelScan {
    private static final float SECONDS = 1.15f;
    private static Bitmap outgoing;

    private PixelScan() {}

    static boolean supported() {
        return Build.VERSION.SDK_INT >= 33;
    }

    /** Freezes the screen that the next activity scans away. */
    static void capture(View screen) {
        if (!supported() || screen.getWidth() <= 0 || screen.getHeight() <= 0) return;
        outgoing = Bitmap.createBitmap(screen.getWidth(), screen.getHeight(), Bitmap.Config.ARGB_8888);
        screen.draw(new Canvas(outgoing));
    }

    /** Lays the frozen screen over this activity and scans it away. */
    static void reveal(Activity activity, int tint) {
        Bitmap bitmap = outgoing;
        outgoing = null;
        if (bitmap == null || !supported()) return;
        ((ViewGroup) activity.getWindow().getDecorView())
                .addView(new Scan(activity, bitmap, tint), new ViewGroup.LayoutParams(-1, -1));
    }

    @RequiresApi(33)
    private static final class Scan extends View {
        private final RuntimeShader shader = new RuntimeShader(SOURCE);
        private final Paint paint = new Paint();
        private long start;

        Scan(Context context, Bitmap bitmap, int tint) {
            super(context);
            shader.setInputShader("tex", new BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP));
            shader.setFloatUniform("tint", Color.red(tint) / 255f, Color.green(tint) / 255f, Color.blue(tint) / 255f);
            paint.setShader(shader);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            if (start == 0L) start = SystemClock.uptimeMillis();
            float time = (SystemClock.uptimeMillis() - start) / 1000f;
            if (time >= SECONDS) {
                post(() -> {
                    if (getParent() != null) ((ViewGroup) getParent()).removeView(this);
                });
                return;
            }
            shader.setFloatUniform("size", getWidth(), getHeight());
            shader.setFloatUniform("time", time);
            canvas.drawRect(0, 0, getWidth(), getHeight(), paint);
            postInvalidateOnAnimation();
        }
    }

    private static final String SOURCE = ""
            + "uniform shader tex;\n"
            + "uniform float2 size;\n"
            + "uniform float time;\n"
            + "uniform float3 tint;\n"
            + "const float ROWS = 48.0;\n"
            + "float hash(vec2 p) {\n"
            + "    vec3 q = fract(vec3(p.xyx) * vec3(0.1031, 0.1030, 0.0973));\n"
            + "    q += dot(q, q.yzx + 33.33);\n"
            + "    return fract((q.x + q.y) * q.z);\n"
            + "}\n"
            + "float edgeOf(float k, float row, float cell) { return (k + 0.85 * hash(vec2(k, row))) * cell; }\n"
            + "float blockAt(float x, float row, float cell) {\n"
            + "    float k = floor(x / cell);\n"
            + "    return x < edgeOf(k, row, cell) ? k - 1.0 : k;\n"
            + "}\n"
            + "float frontAt(float t) {\n"
            + "    float p = clamp((t - 0.08) / 1.0, 0.0, 1.0);\n"
            + "    p = mix(p, 0.5 - 0.5 * cos(p * 3.14159265), 0.65);\n"
            + "    return mix(-0.24, 1.30, p);\n"
            + "}\n"
            + "float passed(float k, float row, float cell, float front) {\n"
            + "    float mid = 0.5 * (edgeOf(k, row, cell) + edgeOf(k + 1.0, row, cell)) / size.x;\n"
            + "    float ragged = (hash(vec2(k + 17.0, row + 3.0)) - 0.5) * 0.085 + (hash(vec2(row, 9.0)) - 0.5) * 0.07;\n"
            + "    return front - mid + ragged;\n"
            + "}\n"
            + "float energy(float k, float row, float d) {\n"
            + "    float flick = hash(vec2(k * 3.0 + floor(time * 30.0), row + 41.0));\n"
            + "    if (d < 0.0) {\n"
            + "        float lit = step(0.80, hash(vec2(k + 5.0, row + 71.0)));\n"
            + "        return lit * smoothstep(-0.13, 0.0, d) * (0.35 + 0.5 * flick);\n"
            + "    }\n"
            + "    float hot = exp(-d / 0.022);\n"
            + "    float trail = step(0.62, hash(vec2(k + 29.0, row + 13.0))) * exp(-d / 0.075) * (0.35 + 0.45 * flick);\n"
            + "    return max(hot, trail);\n"
            + "}\n"
            + "vec4 main(vec2 px) {\n"
            + "    float rowH = size.y / ROWS;\n"
            + "    float cell = rowH * 2.4;\n"
            + "    float row = floor(px.y / rowH);\n"
            + "    float front = frontAt(time);\n"
            + "    float k = blockAt(px.x, row, cell);\n"
            + "    float d = passed(k, row, cell, front);\n"
            + "    float coarse = smoothstep(-0.09, -0.005, d);\n"
            + "    vec2 centre = vec2(0.5 * (edgeOf(k, row, cell) + edgeOf(k + 1.0, row, cell)), (row + 0.5) * rowH);\n"
            + "    vec3 old = tex.eval(mix(px, centre, step(0.35, coarse))).rgb;\n"
            + "    old = mix(old, old * 0.55 + tint * 0.25, coarse * 0.6);\n"
            + "    float keep = 1.0 - step(0.0, d);\n"
            + "    vec4 col = vec4(old * keep, keep);\n"
            + "    float left = edgeOf(k, row, cell);\n"
            + "    float right = edgeOf(k + 1.0, row, cell);\n"
            + "    float inside = step(left + 1.0, px.x) * step(px.x, right - 1.0)\n"
            + "                 * step(row * rowH + 1.0, px.y) * step(px.y, (row + 1.0) * rowH - 1.0);\n"
            + "    float e = energy(k, row, d) * inside;\n"
            + "    vec3 face = mix(tint, vec3(1.0), smoothstep(0.55, 1.0, e) * 0.85);\n"
            + "    col = mix(col, vec4(face, 1.0), clamp(e, 0.0, 1.0));\n"
            + "    float tight = 0.0;\n"
            + "    float wide = 0.0;\n"
            + "    float frontPx = front * size.x;\n"
            + "    if (abs(px.x - frontPx) < size.x * 0.32) {\n"
            + "        for (int j = -2; j <= 2; j++) {\n"
            + "            float r = row + float(j);\n"
            + "            float k0 = blockAt(px.x, r, cell);\n"
            + "            for (int i = -2; i <= 2; i++) {\n"
            + "                float kk = k0 + float(i);\n"
            + "                float en = energy(kk, r, passed(kk, r, cell, front));\n"
            + "                if (en < 0.02) continue;\n"
            + "                vec2 lo = vec2(edgeOf(kk, r, cell), r * rowH);\n"
            + "                vec2 hi = vec2(edgeOf(kk + 1.0, r, cell), (r + 1.0) * rowH);\n"
            + "                float dist = length(max(max(lo - px, px - hi), 0.0));\n"
            + "                tight = max(tight, en * exp(-dist / (rowH * 0.22)));\n"
            + "                wide += en * exp(-dist / (rowH * 0.9));\n"
            + "            }\n"
            + "        }\n"
            + "    }\n"
            + "    float haze = exp(-abs(px.x - frontPx) / (size.x * 0.045));\n"
            + "    vec3 light = tint * (tight * 0.45 + min(wide * 0.16, 0.8) + haze * 0.28) + vec3(1.0) * tight * tight * 0.10;\n"
            + "    float fade = 1.0 - smoothstep(1.05, 1.15, time);\n"
            + "    col.rgb += light * (1.0 - e * 0.7) * fade;\n"
            + "    return half4(col * fade);\n"
            + "}\n";
}
