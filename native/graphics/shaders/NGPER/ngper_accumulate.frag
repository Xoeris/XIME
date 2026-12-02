// Temporal reprojection + 3x3 neighborhood variance clamping (anti-ghosting TAA)
#ifdef GL_ES
precision highp float;
#endif

varying highp vec2 v_texCoord;

uniform sampler2D u_texture;
uniform sampler2D u_historyTexture;
uniform sampler2D u_motionTexture;
uniform vec2 u_texelSize;
uniform float u_historyWeight;
uniform float u_varianceGamma;
uniform float u_maxDisplacement;
uniform float u_hasHistory;
uniform float u_hasMotion;

void main() {
    vec3 current = texture2D(u_texture, v_texCoord).rgb;

    if (u_hasHistory < 0.5) {
        gl_FragColor = vec4(current, 1.0);
        return;
    }

    vec2 reprojUV = v_texCoord;
    float confidence = 1.0;

    if (u_hasMotion > 0.5) {
        vec3 m = texture2D(u_motionTexture, v_texCoord).rgb;
        vec2 velPixels = (m.rg * 2.0 - vec2(1.0)) * u_maxDisplacement;
        reprojUV = v_texCoord - velPixels * u_texelSize;
        confidence = m.b;
    }

    // Reject out-of-bounds reprojection
    if (reprojUV.x < 0.0 || reprojUV.x > 1.0 || reprojUV.y < 0.0 || reprojUV.y > 1.0) {
        gl_FragColor = vec4(current, 1.0);
        return;
    }

    vec3 history = texture2D(u_historyTexture, reprojUV).rgb;

    // 3x3 neighborhood mean & standard deviation for variance clamping
    vec3 m1 = vec3(0.0);
    vec3 m2 = vec3(0.0);
    for (int y = -1; y <= 1; ++y) {
        for (int x = -1; x <= 1; ++x) {
            vec3 s = texture2D(u_texture, v_texCoord + vec2(float(x), float(y)) * u_texelSize).rgb;
            m1 += s;
            m2 += s * s;
        }
    }
    vec3 mean = m1 / 9.0;
    vec3 sigma = sqrt(max(m2 / 9.0 - mean * mean, vec3(0.0)));
    vec3 boxMin = mean - sigma * u_varianceGamma;
    vec3 boxMax = mean + sigma * u_varianceGamma;

    vec3 clampedHistory = clamp(history, boxMin, boxMax);

    float clampDiff = length(history - clampedHistory);
    float weight = u_historyWeight * mix(0.35, 1.0, confidence) * (1.0 - clamp(clampDiff * 3.0, 0.0, 0.85));

    vec3 accumulated = mix(current, clampedHistory, clamp(weight, 0.0, 0.95));
    gl_FragColor = vec4(clamp(accumulated, 0.0, 1.0), 1.0);
}
