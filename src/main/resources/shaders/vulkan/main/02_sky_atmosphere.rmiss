#version 460
#extension GL_EXT_ray_tracing : require
#extension GL_GOOGLE_include_directive : enable

#include "common.glsl"

layout(location = 0) rayPayloadInEXT HitPayload prd;

// Smooth sunrise/sunset crimson-orange solar flare & tight Mie corona
vec3 computeSolarFlare(vec3 rayDir, vec3 sunDir, float twilightFactor) {
    float cosTheta = dot(rayDir, sunDir);
    float sunVis   = smoothstep(-0.06, 0.12, sunDir.y);
    if (sunVis <= 0.001) {
        return vec3(0.0);
    }

    float sunDisc = smoothstep(0.9990, 0.9997, cosTheta) * 3.8 * max(0.25, camera.sunDirection.w);
    float mieG = 0.84;
    float miePhase = (1.5 * (1.0 - mieG * mieG) * (1.0 + cosTheta * cosTheta)) /
                     ((2.0 + mieG * mieG) * pow(max(0.001, 1.0 + mieG * mieG - 2.0 * mieG * cosTheta), 1.5));
    float sunCorona = pow(max(0.0, cosTheta), 36.0) * mix(0.42, 0.85, twilightFactor);

    // Shift solar disc & corona from crisp warm-white at noon to deep red-orange at sunrise/sunset
    vec3 noonTint   = vec3(1.00, 0.93, 0.78);
    vec3 sunsetTint = vec3(1.30, 0.34, 0.09);
    vec3 flareTint  = mix(noonTint, sunsetTint, clamp(twilightFactor * 1.15, 0.0, 1.0));

    return flareTint * (miePhase * mix(0.055, 0.11, twilightFactor) + sunCorona + sunDisc) * sunVis;
}

// Single 2K BC6H Full Moon + Spherical Phase Terminator Shadow & Soft Transparency
vec3 compositeLunarDisc(vec3 baseSky, vec3 rayDir, vec3 sunDir) {
    vec3 moonDir = -sunDir;
    float moonDot = dot(rayDir, moonDir);
    float nightWeight = smoothstep(0.14, -0.18, sunDir.y);
    if (nightWeight <= 0.001 || moonDot <= 0.96) {
        return baseSky;
    }

    // Orbit-pole tangent basis prevents zenith gimbal flip when moon passes overhead
    vec3 orbitalPole = abs(moonDir.z) < 0.95 ? vec3(0.0, 0.0, 1.0) : vec3(0.0, 1.0, 0.0);
    vec3 moonTangentU = normalize(cross(orbitalPole, moonDir));
    vec3 moonTangentV = normalize(cross(moonDir, moonTangentU));

    vec3 delta = rayDir - moonDir * moonDot;
    float diskRadiusSin = sin(3.0 * PI / 180.0);
    vec2 p = vec2(dot(delta, moonTangentV), -dot(delta, moonTangentU)) / diskRadiusSin;
    float r2 = dot(p, p);
    float dist = sqrt(r2);

    int moonPhase = int((camera.screenDim.w >> 1u) & 7u);
    float phaseAngle = (float(moonPhase) / 8.0) * 2.0 * PI;
    vec3 lightDir = vec3(-sin(phaseAngle), 0.0, cos(phaseAngle));

    float nz = sqrt(max(0.0, 1.0 - r2));
    vec3 moonNormal = vec3(p, nz);
    float terminator = smoothstep(-0.08, 0.08, dot(moonNormal, lightDir));
    if (moonPhase == 0) {
        terminator = 1.0;
    } else if (moonPhase == 4) {
        terminator = 0.0;
    }

    vec3 result = baseSky;
    if (r2 < 1.02) {
        vec2 moonUV = p * 0.5 + vec2(0.5);
        vec3 moonTex = pow(max(textureLod(moonSampler, moonUV, 0.0).rgb, vec3(0.0)), vec3(2.2));
        float discMask = 1.0 - smoothstep(0.97, 1.0, r2);

        vec3 earthshine = baseSky * 0.15 + moonTex * vec3(0.03, 0.04, 0.06);
        vec3 litMoon = moonTex * 2.2;
        vec3 shadedMoon = mix(earthshine, litMoon, terminator);

        float moonAlpha = mix(0.08, 1.0, terminator) * discMask;
        result = mix(result, shadedMoon, moonAlpha * nightWeight);
    }

    float aureole = exp(-max(0.0, dist - 0.92) * 3.2) * 0.42 * max(0.12, terminator);
    return result + vec3(0.65, 0.78, 1.0) * aureole * nightWeight;
}

void main() {
    vec3 rayDir = normalize(gl_WorldRayDirectionEXT);
    vec3 sunDir = normalize(camera.sunDirection.xyz);

    bool isSpecReflection = (prd.transKind == 4u);
    float skyLod = isSpecReflection ? clamp(prd.roughness * prd.roughness * 5.0, 0.0, 4.0) : ((prd.bounceIndex == 0u) ? 0.0 : 3.5);

    float twilightFactor;
    vec3 panoramicSky = samplePanoramicSky(rayDir, sunDir, skyLod, twilightFactor);

    if (isSpecReflection) {
        // Restore vivid HDR dynamic range in mirror/metallic sky reflections (clouds, horizon, zenith)
        int skyLevels = max(6, textureQueryLevels(skyboxDaySampler));
        float unusedTw;
        float skyMean = max(computeLuminanceEnergy(samplePanoramicSky(vec3(0.0, 1.0, 0.0), sunDir, float(skyLevels - 1), unusedTw)), 0.04);
        panoramicSky = applySoftSkyHdrContrast(panoramicSky, skyMean) * 1.45;
    }

    vec3 skyWithSun = panoramicSky;
    if (prd.bounceIndex == 0u || isSpecReflection) {
        vec3 solar = computeSolarFlare(rayDir, sunDir, twilightFactor);
        if (isSpecReflection) {
            // Smooth metals & glass reflect a vivid solar corona & razor-sharp blazing HDR solar disc
            float smoothSpec = pow(clamp(1.0 - prd.roughness, 0.0, 1.0), 1.6);
            float sunAlign   = smoothstep(0.990, 0.9995, dot(rayDir, sunDir));
            float sunBoost   = mix(0.65, 5.2, sunAlign * smoothSpec);
            solar *= sunBoost;
        }
        skyWithSun += solar;
    } else {
        // Indirect GI bounces rely on NEE in rchit for direct sunlight; add only soft corona to avoid sun-disc fireflies
        float cosTheta = dot(rayDir, sunDir);
        float sunVis   = smoothstep(-0.06, 0.12, sunDir.y);
        float corona   = pow(max(0.0, cosTheta), 18.0) * 0.18 * sunVis;
        vec3 flareTint = mix(vec3(1.00, 0.93, 0.78), vec3(1.30, 0.34, 0.09), clamp(twilightFactor * 1.15, 0.0, 1.0));
        skyWithSun += flareTint * corona;
    }
    vec3 finalSky   = compositeLunarDisc(skyWithSun, rayDir, sunDir) * prd.transmittanceTint;

    prd.radiance = finalSky;
    prd.hitT = 10000.0;
    prd.normal = -rayDir;
    prd.roughness = 1.0;
    prd.albedo = vec3(0.0);
    prd.metallic = 0.0;
    prd.worldPos = gl_WorldRayOriginEXT + rayDir * 10000.0;
    prd.hitKind = 0u; // Miss
    prd.skyLight = 1.0;
    prd.sunVisibility = 1.0;
    prd.transKind = 0u;
    prd.hitAlpha = 1.0;
    prd.waterColor = vec3(1.0);
    prd.emissiveMask = 0.0;
    prd.blockLight = 0.0;
}
