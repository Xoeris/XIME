// Directional FXAA/contour-guided edge reconstruction shader
#ifdef GL_ES
precision highp float;
#endif

varying vec2 v_texCoord;

uniform sampler2D u_texture;
uniform vec2 u_texelSize;
uniform float u_edgeThreshold;
uniform float u_spanMax;
uniform float u_subpixelBlend;

float luma(vec3 rgb) {
    return dot(rgb, vec3(0.299, 0.587, 0.114));
}

void main() {
    vec3 rgbM  = texture2D(u_texture, v_texCoord).rgb;
    vec3 rgbNW = texture2D(u_texture, v_texCoord + vec2(-1.0,  1.0) * u_texelSize).rgb;
    vec3 rgbNE = texture2D(u_texture, v_texCoord + vec2( 1.0,  1.0) * u_texelSize).rgb;
    vec3 rgbSW = texture2D(u_texture, v_texCoord + vec2(-1.0, -1.0) * u_texelSize).rgb;
    vec3 rgbSE = texture2D(u_texture, v_texCoord + vec2( 1.0, -1.0) * u_texelSize).rgb;

    float lumaM  = luma(rgbM);
    float lumaNW = luma(rgbNW);
    float lumaNE = luma(rgbNE);
    float lumaSW = luma(rgbSW);
    float lumaSE = luma(rgbSE);

    float lumaMin = min(lumaM, min(min(lumaNW, lumaNE), min(lumaSW, lumaSE)));
    float lumaMax = max(lumaM, max(max(lumaNW, lumaNE), max(lumaSW, lumaSE)));
    float lumaRange = lumaMax - lumaMin;

    if (lumaRange < max(u_edgeThreshold, lumaMax * 0.125)) {
        gl_FragColor = vec4(rgbM, 1.0);
        return;
    }

    vec2 dir;
    dir.x = -((lumaNW + lumaNE) - (lumaSW + lumaSE));
    dir.y =  ((lumaNW + lumaSW) - (lumaNE + lumaSE));

    float dirReduce = max((lumaNW + lumaNE + lumaSW + lumaSE) * 0.03125, 0.0078125);
    float rcpDirMin = 1.0 / (min(abs(dir.x), abs(dir.y)) + dirReduce);
    dir = clamp(dir * rcpDirMin, vec2(-u_spanMax), vec2(u_spanMax)) * u_texelSize;

    vec3 rgbA = 0.5 * (
        texture2D(u_texture, v_texCoord + dir * (1.0 / 3.0 - 0.5)).rgb +
        texture2D(u_texture, v_texCoord + dir * (2.0 / 3.0 - 0.5)).rgb
    );
    vec3 rgbB = rgbA * 0.5 + 0.25 * (
        texture2D(u_texture, v_texCoord + dir * -0.5).rgb +
        texture2D(u_texture, v_texCoord + dir *  0.5).rgb
    );

    float lumaB = luma(rgbB);
    vec3 aaColor = (lumaB < lumaMin || lumaB > lumaMax) ? rgbA : rgbB;
    vec3 finalColor = mix(rgbM, aaColor, u_subpixelBlend);

    gl_FragColor = vec4(finalColor, 1.0);
}
