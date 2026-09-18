#version 460
#extension GL_EXT_ray_tracing : require
#extension GL_GOOGLE_include_directive : enable
#include "common_math.glsli"

layout(location = 0) rayPayloadInEXT vec4 RayPayload;
layout(set = 0, binding = 3) uniform samplerCube uSkyEnvCube;

// Sky Irradiance & Environment Sampling (Algos 145, 146, 156)
void main() {
    vec3 dir = gl_WorldRayDirectionEXT;
    vec3 skyColor = texture(uSkyEnvCube, dir).rgb;
    // Analytical atmospheric gradient fallback
    float t = clamp(dir.y * 0.5 + 0.5, 0.0, 1.0);
    vec3 gradient = mix(vec3(0.7, 0.8, 0.9), vec3(0.2, 0.4, 0.8), t);
    RayPayload = vec4(skyColor + gradient * 0.1, 1.0);
}
