#version 460 core
#extension GL_EXT_ray_tracing : require
#extension GL_GOOGLE_include_directive : enable
#include "common_math.glsli"

struct PathPayload {
    vec3 radiance;
    vec3 throughput;
    vec3 nextRayOrigin;
    vec3 nextRayDirection;
    bool terminated;
    uint seed;
};

layout(location = 0) rayPayloadInEXT PathPayload payload;

layout(push_constant) uniform SkyPush {
    vec4 sunDirection;
    vec4 sunColor;
    vec4 skyZenithColor;
    vec4 skyHorizonColor;
} uPush;

void main() {
    vec3 rayDir = normalize(gl_WorldRayDirectionEXT);
    vec3 sunDir = normalize(uPush.sunDirection.xyz);

    // Atmospheric gradient
    float elevation = clamp(rayDir.y, 0.0, 1.0);
    vec3 skyColor = mix(uPush.skyHorizonColor.rgb, uPush.skyZenithColor.rgb, elevation);

    // Sun disk
    float cosTheta = dot(rayDir, sunDir);
    float sunDisk = smoothstep(0.9995, 0.9999, cosTheta);
    vec3 sunLight = uPush.sunColor.rgb * sunDisk * 10.0;

    payload.radiance = skyColor + sunLight;
    payload.terminated = true; // Terminate ray on miss
}
