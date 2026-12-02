// The noise hash multiplies coordinates by hundreds: at 16-bit mediump it overflows and corrupts the image.
#ifdef GL_ES
precision highp float;
#endif

varying vec2 v_texCoord;

uniform sampler2D u_texture;
uniform vec2 u_texelSize;
uniform vec2 u_resolution;
uniform float u_strength;
uniform float u_frequency;
uniform float u_flatSuppression;

float luma(vec3 c) {
    return dot(c, vec3(0.2126, 0.7152, 0.0722));
}

float hash21(vec2 p) {
    p = fract(p * vec2(123.34, 456.21));
    p += dot(p, p + 45.32);
    return fract(p.x * p.y);
}

float valueNoise(vec2 p) {
    vec2 i = floor(p);
    vec2 f = fract(p);
    vec2 u = f * f * (3.0 - 2.0 * f);
    return mix(
        mix(hash21(i + vec2(0.0, 0.0)), hash21(i + vec2(1.0, 0.0)), u.x),
        mix(hash21(i + vec2(0.0, 1.0)), hash21(i + vec2(1.0, 1.0)), u.x),
        u.y
    );
}

void main() {
    vec3 center = texture2D(u_texture, v_texCoord).rgb;
    vec3 n = texture2D(u_texture, v_texCoord + vec2(0.0,  u_texelSize.y)).rgb;
    vec3 s = texture2D(u_texture, v_texCoord + vec2(0.0, -u_texelSize.y)).rgb;
    vec3 e = texture2D(u_texture, v_texCoord + vec2( u_texelSize.x, 0.0)).rgb;
    vec3 w = texture2D(u_texture, v_texCoord + vec2(-u_texelSize.x, 0.0)).rgb;

    float gx = luma(e) - luma(w);
    float gy = luma(n) - luma(s);
    float grad = sqrt(gx * gx + gy * gy);

    // Only synthesize procedural micro-detail where texture/gradient energy exists
    float detailMask = smoothstep(u_flatSuppression, u_flatSuppression + 0.18, grad);
    // Avoid over-noising extreme highlights or pure black
    float cLuma = luma(center);
    float rangeMask = smoothstep(0.02, 0.12, cLuma) * (1.0 - smoothstep(0.88, 0.99, cLuma));

    vec2 p = v_texCoord * u_resolution * (0.5 * u_frequency);
    float n1 = valueNoise(p) - 0.5;
    float n2 = valueNoise(p * 2.03 + vec2(17.1, 31.7)) - 0.5;
    float microDetail = (n1 * 0.65 + n2 * 0.35);

    vec3 synthesized = center + vec3(microDetail) * (u_strength * 0.12 * detailMask * rangeMask);
    gl_FragColor = vec4(clamp(synthesized, 0.0, 1.0), 1.0);
}
