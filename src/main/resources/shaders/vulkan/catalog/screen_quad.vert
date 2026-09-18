#version 460 core

layout(location = 0) out vec2 outUV;

void main() {
    // Fullscreen triangle generated from vertex ID (0, 1, 2)
    vec2 pos = vec2((gl_VertexIndex << 1) & 2, gl_VertexIndex & 2);
    gl_Position = vec4(pos * 2.0 - 1.0, 0.0, 1.0);
    outUV = pos;
}
