#version 460 core

layout(location = 0) in vec3 inPosition;
layout(location = 1) in vec4 inColor;
layout(location = 2) in vec2 inUV;
layout(location = 3) in vec3 inNormal;

layout(location = 0) out vec4 outColor;
layout(location = 1) out vec2 outUV;
layout(location = 2) out vec3 outWorldPos;
layout(location = 3) out vec3 outNormal;

layout(push_constant) uniform ModelViewProj {
    mat4 mvp;
    mat4 model;
} uPush;

void main() {
    vec4 worldPos = uPush.model * vec4(inPosition, 1.0);
    gl_Position = uPush.mvp * vec4(inPosition, 1.0);
    outColor = inColor;
    outUV = inUV;
    outWorldPos = worldPos.xyz;
    outNormal = mat3(uPush.model) * inNormal;
}
