#version 450
// One triangle covering the target; texture row 0 lands on image row 0, as in the OpenGL ES backend.
layout(location = 0) out vec2 v_texCoord;

void main() {
    v_texCoord = vec2((gl_VertexIndex << 1) & 2, gl_VertexIndex & 2);
    gl_Position = vec4(v_texCoord * 2.0 - 1.0, 0.0, 1.0);
}
