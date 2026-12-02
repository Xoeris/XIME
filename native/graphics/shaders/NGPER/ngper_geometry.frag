// Silhouette & curvature-guided geometric contour reconstruction
#ifdef GL_ES
precision highp float;
#endif

varying vec2 v_texCoord;

uniform sampler2D u_texture;
uniform vec2 u_texelSize;
uniform float u_contourStrength;
uniform float u_curvatureWeight;

float luma(vec3 c) {
    return dot(c, vec3(0.2126, 0.7152, 0.0722));
}

void main() {
    vec3 c  = texture2D(u_texture, v_texCoord).rgb;
    vec3 nw = texture2D(u_texture, v_texCoord + vec2(-1.0,  1.0) * u_texelSize).rgb;
    vec3 n  = texture2D(u_texture, v_texCoord + vec2( 0.0,  1.0) * u_texelSize).rgb;
    vec3 ne = texture2D(u_texture, v_texCoord + vec2( 1.0,  1.0) * u_texelSize).rgb;
    vec3 w  = texture2D(u_texture, v_texCoord + vec2(-1.0,  0.0) * u_texelSize).rgb;
    vec3 e  = texture2D(u_texture, v_texCoord + vec2( 1.0,  0.0) * u_texelSize).rgb;
    vec3 sw = texture2D(u_texture, v_texCoord + vec2(-1.0, -1.0) * u_texelSize).rgb;
    vec3 s  = texture2D(u_texture, v_texCoord + vec2( 0.0, -1.0) * u_texelSize).rgb;
    vec3 se = texture2D(u_texture, v_texCoord + vec2( 1.0, -1.0) * u_texelSize).rgb;

    // Sobel geometric silhouette gradient
    float gx = -luma(nw) - 2.0 * luma(w) - luma(sw) + luma(ne) + 2.0 * luma(e) + luma(se);
    float gy = -luma(sw) - 2.0 * luma(s) - luma(se) + luma(nw) + 2.0 * luma(n) + luma(ne);
    float silhouette = clamp(sqrt(gx * gx + gy * gy), 0.0, 1.0);

    // Local 2nd-order curvature (Laplacian of luma) to reinforce crisp shape boundaries
    float lC = luma(c);
    float lap = 4.0 * lC - (luma(n) + luma(s) + luma(e) + luma(w));

    // Push blurred edge transitions closer to sharp geometric silhouette step
    vec3 minN = min(c, min(min(n, s), min(e, w)));
    vec3 maxN = max(c, max(max(n, s), max(e, w)));

    vec3 snapped = (lap >= 0.0) ? maxN : minN;
    float factor = silhouette * smoothstep(0.02, 0.25, abs(lap)) * u_contourStrength * u_curvatureWeight * 0.45;

    vec3 outColor = mix(c, snapped, clamp(factor, 0.0, 0.65));
    gl_FragColor = vec4(clamp(outColor, 0.0, 1.0), 1.0);
}
