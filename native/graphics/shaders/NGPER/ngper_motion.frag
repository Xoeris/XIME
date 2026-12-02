// Lucas-Kanade gradient optical flow encoded into RGBA8 (RG = velocity, B = confidence)
#ifdef GL_ES
precision highp float;
#endif

varying highp vec2 v_texCoord;

uniform sampler2D u_texture;
uniform sampler2D u_prevTexture;
uniform vec2 u_texelSize;
uniform float u_maxDisplacement;
uniform float u_regularization;

float luma(vec3 c) {
    return dot(c, vec3(0.299, 0.587, 0.114));
}

void main() {
    float curC  = luma(texture2D(u_texture, v_texCoord).rgb);
    float prevC = luma(texture2D(u_prevTexture, v_texCoord).rgb);
    float it = curC - prevC;

    float curR = luma(texture2D(u_texture, v_texCoord + vec2(u_texelSize.x, 0.0)).rgb);
    float curL = luma(texture2D(u_texture, v_texCoord - vec2(u_texelSize.x, 0.0)).rgb);
    float curU = luma(texture2D(u_texture, v_texCoord + vec2(0.0, u_texelSize.y)).rgb);
    float curD = luma(texture2D(u_texture, v_texCoord - vec2(0.0, u_texelSize.y)).rgb);

    float ix = (curR - curL) * 0.5;
    float iy = (curU - curD) * 0.5;

    float gradMag2 = ix * ix + iy * iy;
    float denom = gradMag2 + u_regularization;

    // Velocity in pixels
    vec2 velPixels = -vec2(ix, iy) * (it / denom);
    vec2 normVel = clamp(velPixels / max(u_maxDisplacement, 1.0), vec2(-1.0), vec2(1.0));

    float confidence = clamp(sqrt(gradMag2) * 4.0, 0.0, 1.0) * (1.0 - clamp(abs(it) * 2.0, 0.0, 0.85));

    gl_FragColor = vec4(normVel * 0.5 + vec2(0.5), confidence, 1.0);
}
