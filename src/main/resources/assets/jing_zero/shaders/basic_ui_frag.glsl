#version 450

layout(location = 0) in vec4 fragColor;
layout(location = 1) in vec2 fragUV;

layout(set = 0, binding = 0) uniform sampler2D uTexture;

layout(push_constant) uniform PushConstants {
    mat4 mvp;
    int hasTexture;
} push;

layout(location = 0) out vec4 outColor;

void main() {
    vec4 texColor = vec4(1.0);
    if (push.hasTexture != 0) {
        texColor = texture(uTexture, fragUV);
    }
    vec4 finalColor = fragColor * texColor;
    if (finalColor.a < 0.05) {
        discard;
    }
    outColor = finalColor;
}
