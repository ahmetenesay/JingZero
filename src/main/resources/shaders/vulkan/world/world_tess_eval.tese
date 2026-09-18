#version 460
layout(triangles, equal_spacing, ccw) in;

layout(location = 0) in vec2 inUV[];
layout(location = 0) out vec2 outUV;

layout(set = 0, binding = 0) uniform sampler2D uDisplacementMap;

// Continuous LOD Displacement Evaluation (Algos 188, 189)
void main() {
    vec3 bary = gl_TessCoord;
    vec4 pos = bary.x * gl_in[0].gl_Position + bary.y * gl_in[1].gl_Position + bary.z * gl_in[2].gl_Position;
    vec2 uv = bary.x * inUV[0] + bary.y * inUV[1] + bary.z * inUV[2];
    outUV = uv;
    float disp = texture(uDisplacementMap, uv).r * 0.1;
    gl_Position = pos + vec4(0.0, disp, 0.0, 0.0);
}
