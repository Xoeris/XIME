// Frosted Glass Composite (vibrancy, tint, grain, SDF rounded corners, specular rim)
#ifdef GL_ES
precision mediump float;
#endif

varying vec2 v_texCoord;

uniform sampler2D u_texture;
uniform vec4 u_tintColor;
uniform float u_saturation;
uniform float u_brightness;
uniform float u_noiseIntensity;
uniform vec2 u_size;
uniform float u_cornerRadius;
uniform vec4 u_borderColor;
uniform float u_borderWidth;
uniform float u_opacity;

float hash12(vec2 p) {
    vec3 p3 = fract(vec3(p.xyx) * 0.1031);
    p3 += dot(p3, p3.yzx + 33.33);
    return fract((p3.x + p3.y) * p3.z);
}

float sdRoundedBox(vec2 p, vec2 halfSize, float radius) {
    vec2 q = abs(p) - halfSize + vec2(radius);
    return min(max(q.x, q.y), 0.0) + length(max(q, 0.0)) - radius;
}

void main() {
    vec4 sampled = texture2D(u_texture, v_texCoord);
    vec3 rgb = sampled.rgb;

    // Vibrancy / saturation adjustment
    float luma = dot(rgb, vec3(0.2126, 0.7152, 0.0722));
    rgb = mix(vec3(luma), rgb, u_saturation);

    // Brightness adjustment
    rgb *= u_brightness;

    // Glass tint blend
    rgb = mix(rgb, u_tintColor.rgb, clamp(u_tintColor.a, 0.0, 1.0));

    // Subtle frosted grain
    if (u_noiseIntensity > 0.0) {
        float grain = (hash12(v_texCoord * u_size) - 0.5) * u_noiseIntensity;
        rgb += vec3(grain);
    }

    float alpha = u_opacity;

    // Rounded-rectangle SDF mask and glass rim highlight
    if (u_cornerRadius > 0.0 || u_borderWidth > 0.0) {
        vec2 halfSize = u_size * 0.5;
        vec2 localPos = (v_texCoord - vec2(0.5)) * u_size;
        float clampedRadius = clamp(u_cornerRadius, 0.0, min(halfSize.x, halfSize.y));
        float dist = sdRoundedBox(localPos, halfSize, clampedRadius);

        // Anti-aliased outer edge mask
        float shapeMask = 1.0 - smoothstep(-0.75, 0.75, dist);
        alpha *= shapeMask;

        if (u_borderWidth > 0.0 && u_borderColor.a > 0.0) {
            float innerEdge = smoothstep(-u_borderWidth - 0.75, -u_borderWidth + 0.75, dist);
            float borderFactor = innerEdge * shapeMask * u_borderColor.a;
            rgb = mix(rgb, u_borderColor.rgb, borderFactor);
        }
    }

    gl_FragColor = vec4(clamp(rgb, 0.0, 1.0), clamp(alpha, 0.0, 1.0));
}
