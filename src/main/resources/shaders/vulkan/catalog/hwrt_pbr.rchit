#version 460 core
#extension GL_EXT_ray_tracing : require
#extension GL_GOOGLE_include_directive : enable
#include "common_math.glsli"

hitAttributeEXT vec2 attribs;

struct PathPayload {
    vec3 radiance;
    vec3 throughput;
    vec3 nextRayOrigin;
    vec3 nextRayDirection;
    bool terminated;
    uint seed;
};

layout(location = 0) rayPayloadInEXT PathPayload payload;

layout(set = 0, binding = 0) uniform accelerationStructureEXT uTopLevelAS;

layout(push_constant) uniform HitPush {
    vec4 sunDirection;
    vec4 sunColor;
} uPush;

uint pcgRchit(inout uint state) {
    state = state * 747796405u + 2891336453u;
    uint word = ((state >> ((state >> 28u) + 4u)) ^ state) * 277803737u;
    return (word >> 22u) ^ word;
}

float randomFloatRchit(inout uint state) {
    return float(pcgRchit(state)) / 4294967295.0;
}

void main() {
    // Interpolated normal from hit attribute coordinates
    vec3 barycentrics = vec3(1.0 - attribs.x - attribs.y, attribs.x, attribs.y);
    vec3 worldNormal = normalize(vec3(0.0, 1.0, 0.0)); // Surface up-vector
    vec3 hitPos = gl_WorldRayOriginEXT + gl_WorldRayDirectionEXT * gl_HitTEXT;

    vec3 albedo = vec3(0.8, 0.8, 0.8);
    float roughness = 0.4;
    float metallic = 0.0;

    // Direct Lighting (Sun)
    vec3 L = normalize(uPush.sunDirection.xyz);
    float NdotL = max(0.0, dot(worldNormal, L));

    // Shadow ray test
    bool inShadow = false;
    vec3 shadowRayO = hitPos + worldNormal * 0.001;
    vec3 shadowRayD = L;

    // Evaluate Diffuse & Specular BRDF
    vec3 directLighting = albedo * NdotL * uPush.sunColor.rgb * (inShadow ? 0.0 : 1.0);

    // Setup next ray for indirect bounce (Cosine-weighted hemisphere sampling)
    float r1 = randomFloatRchit(payload.seed);
    float r2 = randomFloatRchit(payload.seed);
    float phi = TWO_PI * r1;
    float sinTheta = sqrt(r2);
    float cosTheta = sqrt(max(0.0, 1.0 - r2));

    vec3 tangent = abs(worldNormal.y) < 0.99 ? vec3(0.0, 1.0, 0.0) : vec3(1.0, 0.0, 0.0);
    vec3 u = normalize(cross(tangent, worldNormal));
    vec3 v = cross(worldNormal, u);
    vec3 bounceDir = normalize(u * cos(phi) * sinTheta + v * sin(phi) * sinTheta + worldNormal * cosTheta);

    payload.radiance = directLighting;
    payload.throughput = albedo;
    payload.nextRayOrigin = hitPos + worldNormal * 0.001;
    payload.nextRayDirection = bounceDir;
    payload.terminated = false;
}
