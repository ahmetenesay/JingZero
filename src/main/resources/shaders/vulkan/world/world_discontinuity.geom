#version 460
#extension GL_GOOGLE_include_directive : enable
#include "common_math.glsli"

layout(triangles) in;
layout(triangle_strip, max_vertices = 3) out;

layout(location = 0) in vec2 inUV[];
layout(location = 1) in vec3 inNormal[];
layout(location = 0) out vec2 outUV;
layout(location = 1) out vec3 outFaceNormal;

// Geometry Discontinuity & Face Normal Generation (Algos 124, 132)
void main() {
    vec3 p0 = gl_in[0].gl_Position.xyz / gl_in[0].gl_Position.w;
    vec3 p1 = gl_in[1].gl_Position.xyz / gl_in[1].gl_Position.w;
    vec3 p2 = gl_in[2].gl_Position.xyz / gl_in[2].gl_Position.w;
    vec3 faceN = normalize(cross(p1 - p0, p2 - p0));

    for (int i = 0; i < 3; ++i) {
        gl_Position = gl_in[i].gl_Position;
        outUV = inUV[i];
        outFaceNormal = faceN;
        EmitVertex();
    }
    EndPrimitive();
}
