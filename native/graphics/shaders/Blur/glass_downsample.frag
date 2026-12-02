// 5-tap Dual Kawase Downsample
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

    vec4 sum = texture2D(u_texture, uv) * 4.0;
    sum += texture2D(u_texture, uv - o);
    sum += texture2D(u_texture, uv + o);
    sum += texture2D(u_texture, uv + vec2(o.x, -o.y));
    sum += texture2D(u_texture, uv - vec2(o.x, -o.y));

    gl_FragColor = sum / 8.0;
}
