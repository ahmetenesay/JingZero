#version 460

layout (location = 0) in vec3 inNormal;
layout (location = 1) in vec2 inUv;
layout (location = 2) in vec4 inColor;

layout (location = 0) out vec4 outFragColor;

void main() {
    vec3 n = normalize(inNormal);
    vec3 sunDir = normalize(vec3(0.45, 0.82, 0.35));
    float ndl = max(dot(n, sunDir), 0.0);
    vec3 lit = inColor.rgb * (0.28 + 0.72 * ndl);
    outFragColor = vec4(lit, inColor.a);
}
