package xime.ui.layout;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.RuntimeShader;
import androidx.annotation.RequiresApi;

/** The cached bitmap's exact light field, evaluated on the GPU from the first draw. */
@RequiresApi(33)
final class CrystalRimShader {
    private final RuntimeShader shader = new RuntimeShader(SOURCE);
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    CrystalRimShader() { paint.setShader(shader); }
    void draw(Canvas canvas, RectF bounds, float tl, float tr, float br, float bl,
            float ptl, float ptr, float pbl, float pbr, float density) {
        float w = bounds.width(), h = bounds.height();
        float scale = 1f;
        if (tl + tr > 0) scale = Math.min(scale, w / (tl + tr));
        if (bl + br > 0) scale = Math.min(scale, w / (bl + br));
        if (tl + bl > 0) scale = Math.min(scale, h / (tl + bl));
        if (tr + br > 0) scale = Math.min(scale, h / (tr + br));
        shader.setFloatUniform("size", w, h);
        shader.setFloatUniform("radii", Math.max(0,tl*scale), Math.max(0,tr*scale),
                Math.max(0,br*scale), Math.max(0,bl*scale));
        shader.setFloatUniform("profile", ptl, ptr, pbl, pbr);
        float sampling = Math.max(1f, Math.min(2f, 2048f / Math.max(w,h)));
        shader.setFloatUniform("falloff", Math.min(7f*density,Math.min(w,h)*0.13f),
                Math.max(0.65f*density,1f/sampling));
        // BlurLayout's existing antialiased mask supplies the sole boundary coverage.
        canvas.drawRect(bounds, paint);
    }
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
}
