#version 460

layout (location = 0) in vec3 inNormal;
layout (location = 1) in vec2 inUv;
layout (location = 2) in vec4 inColor;

layout (set = 1, binding = 0) uniform sampler2D uBlockAtlas;

layout (location = 0) out vec4 outFragColor;

void main() {
    vec4 texColor = texture(uBlockAtlas, inUv);
    if (texColor.a < 0.1) {
        discard;
    }
    vec3 n = normalize(inNormal);
    vec3 sunDir = normalize(vec3(0.45, 0.82, 0.35));
    float ndl = max(dot(n, sunDir), 0.0);
    vec3 lit = texColor.rgb * inColor.rgb * (0.32 + 0.68 * ndl);
    outFragColor = vec4(lit, texColor.a * inColor.a);
}
