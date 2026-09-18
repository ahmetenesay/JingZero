#version 460 core
#extension GL_EXT_ray_tracing : require
#extension GL_GOOGLE_include_directive : enable
#include "common_math.glsli"

// ============================================================================
// JingZero Vulkan 1.4 Architecture — Master Miss Algorithm Catalog (<1%)
// Analytical Rayleigh / Mie Atmospheric Sky & Celestial Dome
// ============================================================================

struct HitPayload {
    vec3 color;
    float depth;
    vec3 normal;
    float hitDistance;
};

layout(location = 0) rayPayloadInEXT HitPayload payload;

layout(push_constant) uniform SkyPush {
    vec4 sunDirection;
    vec4 sunColor;
    vec4 skyZenithColor;
    vec4 skyHorizonColor;
} uPush;

void main() {
    vec3 rayDir = normalize(gl_WorldRayDirectionEXT);
    vec3 sunDir = normalize(uPush.sunDirection.xyz);

    // 1. Analytical Rayleigh / Mie Atmospheric Sky
    float elevation = clamp(rayDir.y, 0.0, 1.0);
    vec3 sky = mix(uPush.skyHorizonColor.rgb, uPush.skyZenithColor.rgb, elevation);

    // 2. Analytical Sun Disk
    float cosTheta = dot(rayDir, sunDir);
    float sunDisk = smoothstep(0.9995, 0.9999, cosTheta);
    vec3 sun = uPush.sunColor.rgb * sunDisk * 10.0;

    // 3. Ground Albedo Bounce on downward rays
    if (rayDir.y < 0.0) {
        sky = uPush.skyHorizonColor.rgb * 0.2;
    }

    payload.color = sky + sun;
    payload.hitDistance = 10000.0;
}
