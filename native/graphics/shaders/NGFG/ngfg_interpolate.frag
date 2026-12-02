// Bidirectional motion-compensated frame interpolation with occlusion & anti-ghosting
// Smaller depth = closer to camera (prefer foreground over occluded background)
#ifdef GL_ES
precision highp float;
#endif

varying mediump vec2 v_texCoord;

uniform sampler2D u_prevTexture;
uniform sampler2D u_currTexture;
uniform sampler2D u_motionTexture;
uniform sampler2D u_depthTexture;
uniform vec2 u_texelSize;
uniform float u_maxDisplacement;
uniform float u_phase;
uniform float u_occlusionSensitivity;
uniform float u_ghostingSuppression;
uniform float u_hasMotion;
uniform float u_hasDepth;

void main() {
    float t = clamp(u_phase, 0.0, 1.0);

    if (u_hasMotion < 0.5) {
        vec3 p = texture2D(u_prevTexture, v_texCoord).rgb;
        vec3 c = texture2D(u_currTexture, v_texCoord).rgb;
        gl_FragColor = vec4(mix(p, c, t), 1.0);
        return;
    }

    vec3 motionSample = texture2D(u_motionTexture, v_texCoord).rgb;
    vec2 velPixels = (motionSample.rg * 2.0 - vec2(1.0)) * u_maxDisplacement;
    float confidence = motionSample.b;

    vec2 uvPrev = clamp(v_texCoord - velPixels * t * u_texelSize, vec2(0.0), vec2(1.0));
    vec2 uvCurr = clamp(v_texCoord + velPixels * (1.0 - t) * u_texelSize, vec2(0.0), vec2(1.0));

    vec3 warpPrev = texture2D(u_prevTexture, uvPrev).rgb;
    vec3 warpCurr = texture2D(u_currTexture, uvCurr).rgb;

    // Color consistency check to detect disocclusion / ghosting
    float warpDiff = length(warpPrev - warpCurr);
    float ghostFactor = clamp(warpDiff * 1.8 * u_ghostingSuppression, 0.0, 1.0);

    // Compute adaptive blend weight
    float blendT = t;

    // Optional depth-aware foreground priority during disocclusion
    if (u_hasDepth > 0.5 && ghostFactor > 0.15) {
        float dPrev = texture2D(u_depthTexture, uvPrev).r;
        float dCurr = texture2D(u_depthTexture, uvCurr).r;
        // Smaller depth = closer to camera (prefer foreground over occluded background)
        float depthBias = clamp((dPrev - dCurr) * 15.0, -0.45, 0.45);
        blendT = clamp(blendT + depthBias * ghostFactor, 0.0, 1.0);
    }

    vec3 motionBlended = mix(warpPrev, warpCurr, blendT);

    // Conservative fallback on very low-confidence or strongly disoccluded regions
    float reliability = clamp(confidence * (1.0 - ghostFactor * u_occlusionSensitivity), 0.0, 1.0);
    vec3 fallback = (t < 0.5)
        ? texture2D(u_prevTexture, v_texCoord).rgb
        : texture2D(u_currTexture, v_texCoord).rgb;

    vec3 result = mix(fallback, motionBlended, mix(0.25, 1.0, reliability));
    gl_FragColor = vec4(clamp(result, 0.0, 1.0), 1.0);
}
