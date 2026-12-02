#ifdef GL_ES
precision highp float;
#endif

varying vec2 v_texCoord;

uniform sampler2D u_texture;
uniform sampler2D u_referenceTexture;
uniform vec2 u_texelSize;
uniform float u_detailRecovery;
uniform float u_edgePreservation;
uniform float u_hasReference;

float luma(vec3 c) {
    return dot(c, vec3(0.2126, 0.7152, 0.0722));
}

void main() {
    vec3 center = texture2D(u_texture, v_texCoord).rgb;
    vec3 n = texture2D(u_texture, v_texCoord + vec2(0.0,  u_texelSize.y)).rgb;
    vec3 s = texture2D(u_texture, v_texCoord + vec2(0.0, -u_texelSize.y)).rgb;
    vec3 e = texture2D(u_texture, v_texCoord + vec2( u_texelSize.x, 0.0)).rgb;
    vec3 w = texture2D(u_texture, v_texCoord + vec2(-u_texelSize.x, 0.0)).rgb;

    vec3 localMean = (n + s + e + w) * 0.25;
    vec3 laplacian = center - localMean;

    // Edge-weighted detail boost so flat areas stay clean while contours sharpen
    float edgeEnergy = abs(luma(n) - luma(s)) + abs(luma(e) - luma(w));
    float edgeWeight = mix(1.0, clamp(edgeEnergy * 3.0, 0.15, 1.0), u_edgePreservation);

    vec3 reconstructed = center + laplacian * (u_detailRecovery * edgeWeight);

    if (u_hasReference > 0.5) {
        vec3 refColor = texture2D(u_referenceTexture, v_texCoord).rgb;
        float diff = length(reconstructed - refColor);
        float blend = clamp(diff * 2.0, 0.0, 0.35);
        reconstructed = mix(reconstructed, refColor, blend);
    }

    vec3 minN = min(center, min(min(n, s), min(e, w)));
    vec3 maxN = max(center, max(max(n, s), max(e, w)));
    reconstructed = clamp(reconstructed, minN - vec3(0.03), maxN + vec3(0.03));

    gl_FragColor = vec4(clamp(reconstructed, 0.0, 1.0), 1.0);
}
