// Structure-tensor guided anisotropic texture reconstruction
#ifdef GL_ES
precision highp float;
#endif

varying vec2 v_texCoord;

uniform sampler2D u_texture;
uniform vec2 u_texelSize;
uniform float u_strength;
uniform float u_anisotropy;

float luma(vec3 c) {
    return dot(c, vec3(0.2126, 0.7152, 0.0722));
}

void main() {
    vec3 c  = texture2D(u_texture, v_texCoord).rgb;
    vec3 n  = texture2D(u_texture, v_texCoord + vec2(0.0,  u_texelSize.y)).rgb;
    vec3 s  = texture2D(u_texture, v_texCoord + vec2(0.0, -u_texelSize.y)).rgb;
    vec3 e  = texture2D(u_texture, v_texCoord + vec2( u_texelSize.x, 0.0)).rgb;
    vec3 w  = texture2D(u_texture, v_texCoord + vec2(-u_texelSize.x, 0.0)).rgb;

    // Gradient & tangent vector (dominant texture orientation)
    float gx = luma(e) - luma(w);
    float gy = luma(n) - luma(s);
    float gLen = length(vec2(gx, gy));

    vec2 normalDir = (gLen > 0.001) ? vec2(gx, gy) / gLen : vec2(1.0, 0.0);
    vec2 tangentDir = vec2(-normalDir.y, normalDir.x);

    // Sample along tangent (coherentColor texture flow) and across normal (sharp transition)
    vec3 tPos = texture2D(u_texture, v_texCoord + tangentDir * u_texelSize).rgb;
    vec3 tNeg = texture2D(u_texture, v_texCoord - tangentDir * u_texelSize).rgb;
    vec3 nPos = texture2D(u_texture, v_texCoord + normalDir * u_texelSize).rgb;
    vec3 nNeg = texture2D(u_texture, v_texCoord - normalDir * u_texelSize).rgb;

    vec3 coherentColor = (c * 2.0 + tPos + tNeg) * 0.25;
    vec3 crossAvg = (nPos + nNeg) * 0.5;

    // Enhance high-frequency texture contrast across the gradient while smoothing along tangent
    float coherence = clamp(gLen * 3.5, 0.0, 1.0) * u_anisotropy;
    vec3 reconstructed = mix(c, coherentColor, coherence * 0.35) + (c - crossAvg) * (u_strength * 0.35);

    vec3 minC = min(c, min(min(n, s), min(e, w)));
    vec3 maxC = max(c, max(max(n, s), max(e, w)));
    reconstructed = clamp(reconstructed, minC - vec3(0.02), maxC + vec3(0.02));

    gl_FragColor = vec4(clamp(reconstructed, 0.0, 1.0), 1.0);
}
