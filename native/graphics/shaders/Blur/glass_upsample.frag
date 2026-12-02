// 8-tap Dual Kawase Upsample
#ifdef GL_ES
precision mediump float;
#endif

varying vec2 v_texCoord;

uniform sampler2D u_texture;
uniform vec2 u_halfPixel;
uniform float u_offset;

void main() {
    vec2 uv = v_texCoord;
    vec2 o = u_halfPixel * u_offset;

    vec4 sum = texture2D(u_texture, uv + vec2(-o.x * 2.0, 0.0));
    sum += texture2D(u_texture, uv + vec2(-o.x, o.y)) * 2.0;
    sum += texture2D(u_texture, uv + vec2(0.0, o.y * 2.0));
    sum += texture2D(u_texture, uv + vec2(o.x, o.y)) * 2.0;
    sum += texture2D(u_texture, uv + vec2(o.x * 2.0, 0.0));
    sum += texture2D(u_texture, uv + vec2(o.x, -o.y)) * 2.0;
    sum += texture2D(u_texture, uv + vec2(0.0, -o.y * 2.0));
    sum += texture2D(u_texture, uv + vec2(-o.x, -o.y)) * 2.0;

    gl_FragColor = sum / 12.0;
}
