#version 460
layout(vertices = 3) out;

layout(location = 0) in vec2 inUV[];
layout(location = 0) out vec2 outUV[];

// Adaptive Distance & Screen-Space Error Tessellation (Algos 125, 189)
void main() {
    outUV[gl_InvocationID] = inUV[gl_InvocationID];
    if (gl_InvocationID == 0) {
        float d0 = length(gl_in[0].gl_Position.xyz);
        float d1 = length(gl_in[1].gl_Position.xyz);
        float d2 = length(gl_in[2].gl_Position.xyz);
        float avgDist = (d0 + d1 + d2) / 3.0;
        float lod = clamp(32.0 / max(avgDist * 0.1, 1.0), 1.0, 16.0);
        gl_TessLevelOuter[0] = lod;
        gl_TessLevelOuter[1] = lod;
        gl_TessLevelOuter[2] = lod;
        gl_TessLevelInner[0] = lod;
    }
    gl_out[gl_InvocationID].gl_Position = gl_in[gl_InvocationID].gl_Position;
}
