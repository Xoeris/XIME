// Fuses bidirectional optical flow, optional engine motion vectors, and depth disocclusion
#ifdef GL_ES
precision highp float;
#endif

varying mediump vec2 v_texCoord;

uniform sampler2D u_fwdFlow;
uniform sampler2D u_bwdFlow;
uniform sampler2D u_engineMotion;
uniform sampler2D u_depthTexture;
uniform vec2 u_texelSize;
uniform float u_engineTrust;
uniform float u_spatialSmoothing;
uniform float u_depthSensitivity;
uniform float u_hasEngineMotion;
uniform float u_hasDepth;

void main() {
    vec3 fwd = texture2D(u_fwdFlow, v_texCoord).rgb;
    vec3 bwd = texture2D(u_bwdFlow, v_texCoord).rgb;

    vec2 fwdVel = fwd.rg * 2.0 - vec2(1.0);
    vec2 bwdVel = bwd.rg * 2.0 - vec2(1.0);

    // Forward-backward consistency: ideal bidirectional flow satisfies fwdVel + bwdVel ~= 0
    float fbError = length(fwdVel + bwdVel);
    float consistency = 1.0 - clamp(fbError * 1.5, 0.0, 1.0);

    // Symmetrized velocity estimate
    vec2 refinedVel = (fwdVel - bwdVel) * 0.5;

    // 4-neighbor spatial smoothing to suppress noisy outlier vectors
    if (u_spatialSmoothing > 0.0) {
        vec2 n = texture2D(u_fwdFlow, v_texCoord + vec2(0.0,  u_texelSize.y)).rg * 2.0 - vec2(1.0);
        vec2 s = texture2D(u_fwdFlow, v_texCoord + vec2(0.0, -u_texelSize.y)).rg * 2.0 - vec2(1.0);
        vec2 e = texture2D(u_fwdFlow, v_texCoord + vec2( u_texelSize.x, 0.0)).rg * 2.0 - vec2(1.0);
        vec2 w = texture2D(u_fwdFlow, v_texCoord + vec2(-u_texelSize.x, 0.0)).rg * 2.0 - vec2(1.0);
        vec2 avgVel = (n + s + e + w) * 0.25;
        refinedVel = mix(refinedVel, avgVel, u_spatialSmoothing * 0.5);
    }

    // Fuse optional engine-supplied motion vectors
    if (u_hasEngineMotion > 0.5) {
        vec2 engVel = texture2D(u_engineMotion, v_texCoord).rg * 2.0 - vec2(1.0);
        refinedVel = mix(refinedVel, engVel, u_engineTrust);
        consistency = mix(consistency, 1.0, u_engineTrust * 0.6);
    }

    // Penalize confidence along strong depth discontinuities (disocclusion boundaries)
    float confidence = fwd.b * consistency;
    if (u_hasDepth > 0.5) {
        float dC = texture2D(u_depthTexture, v_texCoord).r;
        float dR = texture2D(u_depthTexture, v_texCoord + vec2(u_texelSize.x, 0.0)).r;
        float dU = texture2D(u_depthTexture, v_texCoord + vec2(0.0, u_texelSize.y)).r;
        float depthEdge = clamp((abs(dC - dR) + abs(dC - dU)) * 25.0 * u_depthSensitivity, 0.0, 0.85);
        confidence *= (1.0 - depthEdge);
    }

    gl_FragColor = vec4(clamp(refinedVel * 0.5 + vec2(0.5), 0.0, 1.0), clamp(confidence, 0.0, 1.0), 1.0);
}
