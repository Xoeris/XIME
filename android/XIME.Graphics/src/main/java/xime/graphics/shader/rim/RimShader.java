package xime.graphics.shader.rim;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.os.Build;

import androidx.annotation.RequiresApi;

/**
 * Standalone rounded-rectangle rim lighting renderer.
 *
 * <p>Call {@link #draw(Canvas, RectF, float[], float, float)} from a custom View's
 * {@code onDraw()} after drawing its surface. Corner radii use Android's eight-value
 * order: top-left x/y, top-right x/y, bottom-right x/y, bottom-left x/y.</p>
 *
 * <p>Android 13+ hardware canvases use a soft GPU bevel shader. Other canvases use a
 * lightweight stroked rim so callers can use the same API on older Android versions.</p>
 */
public final class RimShader {
    private final Paint fallbackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path fallbackPath = new Path();
    private GpuRenderer gpuRenderer;
    private boolean gpuUnavailable;
    private float rimWidthDp = 7f;
    private float strokeWidthDp = 1.4f;
    private int fallbackColor = Color.WHITE;
    private float profileTopLeft = 0.58f;
    private float profileTopRight = 0.39f;
    private float profileBottomLeft = 0.19f;
    private float profileBottomRight = 0.09f;

    /** Sets the outer glow width in dp. Defaults to 7dp. */
    public RimShader setRimWidthDp(float widthDp) {
        rimWidthDp = Math.max(1f, widthDp);
        return this;
    }

    /** Sets the fallback outline width in dp. Defaults to 1.4dp. */
    public RimShader setStrokeWidthDp(float widthDp) {
        strokeWidthDp = Math.max(0.5f, widthDp);
        return this;
    }

    /** Sets the outline color used when the GPU shader is unavailable. */
    public RimShader setFallbackColor(int color) {
        fallbackColor = color;
        return this;
    }

    /** Sets directional light strength at the four corners, clamped to 0..1. */
    public RimShader setLightProfile(float topLeft, float topRight,
                                     float bottomLeft, float bottomRight) {
        profileTopLeft = clamp(topLeft);
        profileTopRight = clamp(topRight);
        profileBottomLeft = clamp(bottomLeft);
        profileBottomRight = clamp(bottomRight);
        return this;
    }

    private static float clamp(float value) { return Math.max(0f, Math.min(1f, value)); }

    /**
     * Draws a softly lit rim around a rounded rectangle.
     *
     * @param canvas destination canvas
     * @param bounds shape bounds in canvas coordinates
     * @param cornerRadii eight radii in Android {@code Path.addRoundRect} order
     * @param intensity opacity from 0 (hidden) to 1 (full strength)
     * @param density display density, usually {@code getResources().getDisplayMetrics().density}
     */
    public void draw(Canvas canvas, RectF bounds, float[] cornerRadii,
                     float intensity, float density) {
        if (canvas == null || bounds == null || bounds.isEmpty() || cornerRadii == null
                || cornerRadii.length < 8) return;
        float alpha = Math.max(0f, Math.min(1f, intensity));
        if (alpha <= 0f) return;
        float safeDensity = Math.max(0.1f, density);
        if (Build.VERSION.SDK_INT >= 33 && canvas.isHardwareAccelerated() && !gpuUnavailable) {
            try {
                if (gpuRenderer == null) gpuRenderer = new GpuRenderer();
                gpuRenderer.draw(canvas, bounds, cornerRadii, alpha,
                        Math.min(rimWidthDp * safeDensity, Math.min(bounds.width(), bounds.height()) * 0.13f),
                        profileTopLeft, profileTopRight, profileBottomLeft, profileBottomRight);
                return;
            } catch (IllegalArgumentException | UnsupportedOperationException failure) {
                gpuUnavailable = true;
            }
        }
        fallbackPaint.setShader(null);
        fallbackPaint.setColor(fallbackColor);
        fallbackPaint.setAlpha(Math.round(Color.alpha(fallbackColor) * alpha));
        fallbackPaint.setStyle(Paint.Style.STROKE);
        fallbackPaint.setStrokeWidth(Math.max(1f, strokeWidthDp * safeDensity));
        fallbackPaint.setStrokeJoin(Paint.Join.ROUND);
        fallbackPaint.setStrokeCap(Paint.Cap.ROUND);
        fallbackPath.reset();
        fallbackPath.addRoundRect(bounds, cornerRadii, Path.Direction.CW);
        canvas.drawPath(fallbackPath, fallbackPaint);
    }

    /** Convenience overload for a uniform radius on all four corners. */
    public void draw(Canvas canvas, RectF bounds, float radiusPx, float intensity, float density) {
        float radius = Math.max(0f, radiusPx);
        draw(canvas, bounds, new float[]{radius, radius, radius, radius,
                radius, radius, radius, radius}, intensity, density);
    }

    @RequiresApi(33)
    private static final class GpuRenderer {
        private static final String SOURCE =
                "uniform float2 size;\n" +
                "uniform float4 radii;\n" +
                "uniform float4 profile;\n" +
                "uniform float2 falloff;\n" +
                "float sq(float x) { return x*x; }\n" +
                "half4 main(float2 p) {\n" +
                " float d=min(min(p.x,size.x-p.x),min(p.y,size.y-p.y));\n" +
                " float2 q=p;\n" +
                " if(q.x<radii.x && q.y<radii.x) d=radii.x-length(q-float2(radii.x));\n" +
                " q=float2(size.x-p.x,p.y);\n" +
                " if(q.x<radii.y && q.y<radii.y) d=radii.y-length(q-float2(radii.y));\n" +
                " q=size-p;\n" +
                " if(q.x<radii.z && q.y<radii.z) d=radii.z-length(q-float2(radii.z));\n" +
                " q=float2(p.x,size.y-p.y);\n" +
                " if(q.x<radii.w && q.y<radii.w) d=radii.w-length(q-float2(radii.w));\n" +
                " if(d < -falloff.y || d > falloff.x*3.0) return half4(0);\n" +
                " d=max(0.0,d);\n" +
                " float2 uv=p/size;\n" +
                " float light=max(0.0,mix(mix(profile.x,profile.y,uv.x),mix(profile.z,profile.w,uv.x),uv.y));\n" +
                " float edge=exp(-sq(d/falloff.y));\n" +
                " float shoulder=exp(-d/max(1.0,falloff.x));\n" +
                " float cyan=exp(-sq((uv.x-0.91)/0.16)-sq((uv.y-0.72)/0.32));\n" +
                " float violet=exp(-sq((uv.x-0.94)/0.15)-sq((uv.y-0.17)/0.22));\n" +
                " float a=min(0.95,light*(1.62*edge+0.264*shoulder));\n" +
                " float tint=min(0.65,cyan+violet);\n" +
                " return half4(half3(1.0-120.0/255.0*cyan*tint,1.0-125.0/255.0*violet*tint,1.0)*a,a);\n" +
                "}\n";

        private final android.graphics.RuntimeShader shader = new android.graphics.RuntimeShader(SOURCE);
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        GpuRenderer() { paint.setShader(shader); }

        void draw(Canvas canvas, RectF bounds, float[] cornerRadii, float alpha, float rimWidth,
                  float profileTopLeft, float profileTopRight,
                  float profileBottomLeft, float profileBottomRight) {
            float width = bounds.width(), height = bounds.height();
            if (width <= 0f || height <= 0f) return;
            float tl = cornerRadii[0], tr = cornerRadii[2];
            float br = cornerRadii[4], bl = cornerRadii[6];
            float scale = 1f;
            if (tl + tr > 0f) scale = Math.min(scale, width / (tl + tr));
            if (bl + br > 0f) scale = Math.min(scale, width / (bl + br));
            if (tl + bl > 0f) scale = Math.min(scale, height / (tl + bl));
            if (tr + br > 0f) scale = Math.min(scale, height / (tr + br));
            shader.setFloatUniform("size", width, height);
            shader.setFloatUniform("radii", tl * scale, tr * scale, br * scale, bl * scale);
            shader.setFloatUniform("profile", profileTopLeft, profileTopRight,
                    profileBottomLeft, profileBottomRight);
            shader.setFloatUniform("falloff", rimWidth, 1f);
            paint.setAlpha(Math.round(255f * alpha));
            int save = canvas.save();
            canvas.translate(bounds.left, bounds.top);
            canvas.drawRect(0f, 0f, width, height, paint);
            canvas.restoreToCount(save);
        }
    }
}
