#ifdef GL_ES
precision highp float;
#endif

varying vec2 v_texCoord;

uniform sampler2D u_texture;
uniform vec2 u_texelSize;
uniform float u_karis;

float luma(vec3 c) {
    return dot(c, vec3(0.2126, 0.7152, 0.0722));
}

float karisWeight(vec3 c) {
    return 1.0 / (1.0 + luma(c));
}

void main() {
    vec2 t = u_texelSize;

    // 13-tap Jimenez / Call of Duty anti-aliased downsample filter
    vec3 a = texture2D(u_texture, v_texCoord + vec2(-2.0,  2.0) * t).rgb;
    vec3 b = texture2D(u_texture, v_texCoord + vec2( 0.0,  2.0) * t).rgb;
    vec3 c = texture2D(u_texture, v_texCoord + vec2( 2.0,  2.0) * t).rgb;

    vec3 d = texture2D(u_texture, v_texCoord + vec2(-2.0,  0.0) * t).rgb;
    vec3 e = texture2D(u_texture, v_texCoord).rgb;
    vec3 f = texture2D(u_texture, v_texCoord + vec2( 2.0,  0.0) * t).rgb;

    vec3 g = texture2D(u_texture, v_texCoord + vec2(-2.0, -2.0) * t).rgb;
    vec3 h = texture2D(u_texture, v_texCoord + vec2( 0.0, -2.0) * t).rgb;
    vec3 i = texture2D(u_texture, v_texCoord + vec2( 2.0, -2.0) * t).rgb;

    vec3 j = texture2D(u_texture, v_texCoord + vec2(-1.0,  1.0) * t).rgb;
    vec3 k = texture2D(u_texture, v_texCoord + vec2( 1.0,  1.0) * t).rgb;
    vec3 l = texture2D(u_texture, v_texCoord + vec2(-1.0, -1.0) * t).rgb;
    vec3 m = texture2D(u_texture, v_texCoord + vec2( 1.0, -1.0) * t).rgb;

    vec3 g0 = (j + k + l + m) * 0.25;
    vec3 g1 = (a + b + d + e) * 0.25;
    vec3 g2 = (b + c + e + f) * 0.25;
    vec3 g3 = (d + e + g + h) * 0.25;
    vec3 g4 = (e + f + h + i) * 0.25;

    vec3 result;
    if (u_karis > 0.5) {
        float w0 = karisWeight(g0) * 0.5;
        float w1 = karisWeight(g1) * 0.125;
        float w2 = karisWeight(g2) * 0.125;
        float w3 = karisWeight(g3) * 0.125;
        float w4 = karisWeight(g4) * 0.125;
        float sumW = max(w0 + w1 + w2 + w3 + w4, 0.0001);
        result = (g0 * w0 + g1 * w1 + g2 * w2 + g3 * w3 + g4 * w4) / sumW;
    } else {
        result = g0 * 0.5 + (g1 + g2 + g3 + g4) * 0.125;
    }

    gl_FragColor = vec4(result, 1.0);
}
