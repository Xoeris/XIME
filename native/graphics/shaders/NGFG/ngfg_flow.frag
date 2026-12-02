// Gradient-based optical flow with optional depth-edge weighting
#ifdef GL_ES
precision highp float;
#endif

varying mediump vec2 v_texCoord;

uniform sampler2D u_srcTexture;
uniform sampler2D u_dstTexture;
uniform sampler2D u_depthTexture;
uniform vec2 u_texelSize;
uniform float u_maxDisplacement;
uniform float u_regularization;
uniform float u_hasDepth;

float luma(vec3 c) {
    return dot(c, vec3(0.299, 0.587, 0.114));
}

void main() {
    // 3x3 windowed Lucas-Kanade structure tensor for smoother, more reliable optical flow
    float sumIx2 = 0.0;
    float sumIy2 = 0.0;
    float sumIxIy = 0.0;
    float sumIxIt = 0.0;
    float sumIyIt = 0.0;

    float centerDepth = (u_hasDepth > 0.5) ? texture2D(u_depthTexture, v_texCoord).r : 0.0;

    for (int y = -1; y <= 1; ++y) {
        for (int x = -1; x <= 1; ++x) {
            vec2 uv = v_texCoord + vec2(float(x), float(y)) * u_texelSize;
            float w = 1.0;

            if (u_hasDepth > 0.5) {
                float d = texture2D(u_depthTexture, uv).r;
                w = exp(-abs(d - centerDepth) * 40.0);
            }

            float srcL = luma(texture2D(u_srcTexture, uv).rgb);
            float dstL = luma(texture2D(u_dstTexture, uv).rgb);
            float it = dstL - srcL;

            float r = luma(texture2D(u_dstTexture, uv + vec2(u_texelSize.x, 0.0)).rgb);
            float l = luma(texture2D(u_dstTexture, uv - vec2(u_texelSize.x, 0.0)).rgb);
            float u = luma(texture2D(u_dstTexture, uv + vec2(0.0, u_texelSize.y)).rgb);
            float d = luma(texture2D(u_dstTexture, uv - vec2(0.0, u_texelSize.y)).rgb);

            float ix = (r - l) * 0.5;
            float iy = (u - d) * 0.5;

            sumIx2  += w * ix * ix;
            sumIy2  += w * iy * iy;
            sumIxIy += w * ix * iy;
            sumIxIt += w * ix * it;
            sumIyIt += w * iy * it;
        }
    }

    float a = sumIx2 + u_regularization;
    float b = sumIxIy;
    float c = sumIy2 + u_regularization;
    float det = a * c - b * b;

    vec2 velPixels = vec2(0.0);
    if (abs(det) > 0.00001) {
        velPixels.x = (-c * sumIxIt + b * sumIyIt) / det;
        velPixels.y = ( b * sumIxIt - a * sumIyIt) / det;
    }

    vec2 normVel = clamp(velPixels / max(u_maxDisplacement, 1.0), vec2(-1.0), vec2(1.0));
    float gradEnergy = clamp(sqrt(sumIx2 + sumIy2) * 2.5, 0.0, 1.0);
    float confidence = gradEnergy * clamp(det / (det + 0.001), 0.0, 1.0);

    gl_FragColor = vec4(normVel * 0.5 + vec2(0.5), confidence, 1.0);
}
