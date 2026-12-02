// RCAS-inspired Robust Contrast-Adaptive Sharpening + micro-contrast & vibrancy
#ifdef GL_ES
precision highp float;
#endif

varying vec2 v_texCoord;

uniform sampler2D u_texture;
uniform vec2 u_texelSize;
uniform float u_sharpness;
uniform float u_localContrast;
uniform float u_vibrancy;
uniform float u_exposure;

void main() {
    vec3 e = texture2D(u_texture, v_texCoord).rgb;
    vec3 b = texture2D(u_texture, v_texCoord + vec2(0.0,  u_texelSize.y)).rgb;
    vec3 h = texture2D(u_texture, v_texCoord + vec2(0.0, -u_texelSize.y)).rgb;
    vec3 d = texture2D(u_texture, v_texCoord + vec2(-u_texelSize.x, 0.0)).rgb;
    vec3 f = texture2D(u_texture, v_texCoord + vec2( u_texelSize.x, 0.0)).rgb;

    // RCAS-style adaptive sharpening kernel weight bounded by local dynamic range
    vec3 minRGB = min(e, min(min(b, h), min(d, f)));
    vec3 maxRGB = max(e, max(max(b, h), max(d, f)));

    vec3 rcpMax = vec3(1.0) / max(maxRGB, vec3(0.0001));
    vec3 amp = clamp(min(minRGB, vec3(1.0) - maxRGB) * rcpMax, 0.0, 1.0);
    amp = sqrt(amp);

    float peak = -1.0 / mix(8.0, 5.0, u_sharpness);
    vec3 w = amp * peak;
    vec3 sharpened = (e + (b + h + d + f) * w) / max(vec3(1.0) + 4.0 * w, vec3(0.0001));

    // Subtle local micro-contrast
    vec3 localAvg = (b + h + d + f) * 0.25;
    vec3 color = sharpened + (sharpened - localAvg) * (u_localContrast * 0.35);

    // Exposure & vibrancy
    color *= u_exposure;
    float luma = dot(color, vec3(0.2126, 0.7152, 0.0722));
    color = mix(vec3(luma), color, u_vibrancy);

    gl_FragColor = vec4(clamp(color, 0.0, 1.0), 1.0);
}
