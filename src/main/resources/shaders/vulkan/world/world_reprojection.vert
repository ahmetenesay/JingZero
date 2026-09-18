#version 460
#extension GL_GOOGLE_include_directive : enable
#include "common_math.glsli"

layout(location = 0) in vec3 inPosition;
layout(location = 1) in vec3 inNormal;
layout(location = 2) in vec2 inUV;

layout(location = 0) out vec2 outUV;
layout(location = 1) out vec3 outNormal;
layout(location = 2) out vec4 outPrevClip;
layout(location = 3) out vec4 outCurClip;

layout(push_constant) uniform VertexTransform {
    mat4 curModelViewProj;
    mat4 prevModelViewProj;
    mat3 normalMatrix;
} uTransform;

// Vertex Reprojection & Normal Reconstruction (Algos 128, 129, 131)
void main() {
    outUV = inUV;
    outNormal = normalize(uTransform.normalMatrix * inNormal);
    vec4 curPos = uTransform.curModelViewProj * vec4(inPosition, 1.0);
    vec4 prevPos = uTransform.prevModelViewProj * vec4(inPosition, 1.0);
    outCurClip = curPos;
    outPrevClip = prevPos;
    gl_Position = curPos;
}
