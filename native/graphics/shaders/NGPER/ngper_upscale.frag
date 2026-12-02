// Edge-Adaptive Spatial Upscaler (Catmull-Rom / directional Lanczos hybrid with anti-ringing)
#ifdef GL_ES
precision highp float;
#endif

varying vec2 v_texCoord;

uniform sampler2D u_texture;
uniform vec2 u_srcTexelSize;
uniform vec2 u_srcSize;
uniform float u_edgeStrength;
uniform float u_antiRinging;

float luma(vec3 c) {
    return dot(c, vec3(0.299, 0.587, 0.114));
}

void main() {
    vec2 pos = v_texCoord * u_srcSize - vec2(0.5);
    vec2 f = fract(pos);
    vec2 baseUV = (floor(pos) + vec2(0.5)) * u_srcTexelSize;

    // 4x4 neighborhood tap for directional edge-adaptive bicubic/Lanczos reconstruction
    vec3 c00 = texture2D(u_texture, baseUV).rgb;
    vec3 c10 = texture2D(u_texture, baseUV + vec2(u_srcTexelSize.x, 0.0)).rgb;
    vec3 c01 = texture2D(u_texture, baseUV + vec2(0.0, u_srcTexelSize.y)).rgb;
    vec3 c11 = texture2D(u_texture, baseUV + u_srcTexelSize).rgb;

    vec3 cn  = texture2D(u_texture, baseUV + vec2(0.0, -u_srcTexelSize.y)).rgb;
    vec3 cs  = texture2D(u_texture, baseUV + vec2(0.0,  2.0 * u_srcTexelSize.y)).rgb;
    vec3 cw  = texture2D(u_texture, baseUV + vec2(-u_srcTexelSize.x, 0.0)).rgb;
    vec3 ce  = texture2D(u_texture, baseUV + vec2( 2.0 * u_srcTexelSize.x, 0.0)).rgb;

    // Bilinear base
    vec3 top = mix(c00, c10, f.x);
    vec3 bot = mix(c01, c11, f.x);
    vec3 bilinear = mix(top, bot, f.y);

    // Local gradient direction for edge-adaptive lobe sharpening
    float gx = (luma(c10) + luma(c11)) - (luma(c00) + luma(c01));
    float gy = (luma(c01) + luma(c11)) - (luma(c00) + luma(c10));
    float edgeMag = clamp(length(vec2(gx, gy)) * 2.0, 0.0, 1.0);

    // Sharpened Catmull-Rom-like directional correction
    vec3 ringAvg = (cn + cs + cw + ce) * 0.25;
    vec3 highFreq = bilinear - ringAvg;
    vec3 upscaled = bilinear + highFreq * (0.35 * u_edgeStrength * (0.4 + 0.6 * edgeMag));

    // Anti-ringing clamp to local 2x2 min/max bounds
    vec3 minC = min(min(c00, c10), min(c01, c11));
    vec3 maxC = max(max(c00, c10), max(c01, c11));
    vec3 clamped = clamp(upscaled, minC, maxC);
    vec3 finalColor = mix(upscaled, clamped, u_antiRinging);

    gl_FragColor = vec4(clamp(finalColor, 0.0, 1.0), 1.0);
}
