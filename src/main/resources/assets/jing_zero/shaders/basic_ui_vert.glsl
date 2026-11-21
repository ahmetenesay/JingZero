#version 450

layout(location = 0) in vec3 inPosition;
layout(location = 1) in vec4 inColor;
layout(location = 2) in vec2 inUV;

layout(push_constant) uniform PushConstants {
    mat4 mvp;
    vec4 colorModulator;
    int hasTexture;
    int shaderMode;
    float timeSec;
    float alphaCutout;
} push;

layout(location = 0) out vec4 fragColor;
layout(location = 1) out vec2 fragUV;

void main() {
    gl_Position = push.mvp * vec4(inPosition, 1.0);
    fragColor = inColor * push.colorModulator;
    fragUV = inUV;
}
