#version 460
#extension GL_EXT_ray_tracing : require
#extension GL_GOOGLE_include_directive : enable

// Minimal sky-stage includes (skips PBR BRDF, foliage SSS, glint & fluid modules for minimal VGPR pressure)
#include "modules/hwrt_core_types.glsl"
#include "modules/hwrt_sky_astronomy.glsl"
#include "modules/hwrt_aerial_atmo.glsl"
#include "modules/hwrt_end_celestials.glsl"
#include "modules/hwrt_clouds_wmo.glsl"

layout(location = 0) rayPayloadInEXT HitPayload prd;

// Physically-grounded solar disc & smooth radial Mie forward-scattering atmospheric corona
// (Volumetric crepuscular light shafts descending to earth are ray-marched in 3D in 01_primary_raygen.rgen)
vec3 computeSolarFlare(vec3 rayDir, vec3 sunDir, float twilightFactor) {
    float cosTheta = dot(rayDir, sunDir);
    float sunVis   = smoothstep(-0.06, 0.12, sunDir.y);
    if (sunVis <= 0.001) {
        return vec3(0.0);
    }

    // Crisp physical solar disc (~0.55 deg radius) with authentic HDR core
    float discCore = smoothstep(0.99945, 0.99985, cosTheta) * 16.0 * max(0.35, camera.sunDirection.w);
    float discEdge = smoothstep(0.9986,  0.99945, cosTheta) * 4.2  * max(0.35, camera.sunDirection.w);

    // Smooth isotropic Henyey-Greenstein Mie atmospheric corona (zero fake 4-arm billboard spikes)
    float mieG = 0.85;
    float miePhase = ((1.5 * (1.0 - mieG * mieG)) / (2.0 + mieG * mieG)) * (1.0 + cosTheta * cosTheta) *
                     jzInvPow15(max(0.0008, 1.0 + mieG * mieG - 2.0 * mieG * cosTheta));
    float sunCoronaInner = jzPow64(max(0.0, cosTheta)) * 1.45;
    float sunCoronaOuter = jzPow14(max(0.0, cosTheta)) * mix(0.38, 0.95, twilightFactor);

    // Shift solar disc & corona from crisp warm-white at noon to deep red-orange at sunrise/sunset
    vec3 noonTint   = vec3(1.00, 0.94, 0.82);
    vec3 sunsetTint = vec3(1.42, 0.40, 0.10);
    vec3 flareTint  = mix(noonTint, sunsetTint, clamp(twilightFactor * 1.15, 0.0, 1.0));

    vec3 directSun = vec3(discCore) + flareTint * (discEdge + miePhase * mix(0.06, 0.13, twilightFactor) + sunCoronaInner + sunCoronaOuter);
    return directSun * sunVis;
}

// Single 2K BC6H Full Moon + Spherical Phase Terminator Shadow & Smooth Circular Atmospheric Aureole
vec3 compositeLunarDisc(vec3 baseSky, vec3 rayDir, vec3 sunDir) {
    vec3 moonDir = -sunDir;
    float moonDot = dot(rayDir, moonDir);
    float nightWeight = smoothstep(0.14, -0.18, sunDir.y);
    if (nightWeight <= 0.001 || moonDot <= 0.94) {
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
        vec3 moonTex = jzSrgbToLinear(textureLod(moonSampler, moonUV, 0.0).rgb);
        float discMask = 1.0 - smoothstep(0.97, 1.0, r2);

        vec3 earthshine = baseSky * 0.15 + moonTex * vec3(0.03, 0.04, 0.06);
        vec3 litMoon = moonTex * 4.2;
        vec3 shadedMoon = mix(earthshine, litMoon, terminator);

        float moonAlpha = mix(0.08, 1.0, terminator) * discMask;
        result = mix(result, shadedMoon, moonAlpha * nightWeight);
    }

    // Smooth circular nocturnal atmospheric aureole (volumetric moon shafts are ray-marched in 3D in 01_primary_raygen.rgen)
    float aureole = exp(-max(0.0, dist - 0.92) * 3.0) * 0.72 * max(0.15, terminator);
    return result + vec3(0.60, 0.78, 1.08) * aureole * nightWeight;
}

void main() {
    vec3 rayDir = normalize(gl_WorldRayDirectionEXT);
    vec3 sunDir = normalize(camera.sunDirection.xyz);

    bool isSpecReflection = (prd.transKind == 4u);
    float prdRough = float(prd.roughness);
    vec3 prdTint = vec3(prd.transmittanceTint);
    float skyLod = isSpecReflection ? clamp(prdRough * prdRough * 5.0, 0.0, 4.0) : ((prd.bounceIndex == 0u) ? 0.0 : 3.5);

    float twilightFactor;
    vec3 panoramicSky = samplePanoramicSky(rayDir, sunDir, skyLod, twilightFactor);

    if (isEndDimension()) {
        if (isEndBlackHoleEnabled()) {
            panoramicSky = evaluateEndBlackHole(rayDir, panoramicSky, skyLod, camera.camPos.w);
        } else if (isEndPulsarEnabled()) {
            panoramicSky = evaluateEndPulsar(rayDir, panoramicSky, skyLod, camera.camPos.w);
        }
        if (isSpecReflection) {
            int skyLevels = max(6, textureQueryLevels(skyboxEndSampler));
            float unusedTw;
            float skyMean = max(computeLuminanceEnergy(samplePanoramicSky(vec3(0.0, 1.0, 0.0), sunDir, float(skyLevels - 1), unusedTw)), 0.04);
            panoramicSky = applySoftSkyHdrContrast(panoramicSky, skyMean) * 1.25;
        }
    } else if (isSpecReflection) {
        // Restore vivid HDR dynamic range in mirror/metallic sky reflections (clouds, horizon, zenith)
        int skyLevels = max(6, textureQueryLevels(skyboxDaySampler));
        float unusedTw;
        float skyMean = max(computeLuminanceEnergy(samplePanoramicSky(vec3(0.0, 1.0, 0.0), sunDir, float(skyLevels - 1), unusedTw)), 0.04);
        panoramicSky = applySoftSkyHdrContrast(panoramicSky, skyMean) * 1.45;
    }

    vec3 finalSky;
    if (isNetherDimension()) {
        finalSky = panoramicSky * prdTint;
    } else if (isEndDimension()) {
        finalSky = panoramicSky * prdTint;
    } else {
        vec3 skyWithSun = panoramicSky;
        if (prd.bounceIndex == 0u || isSpecReflection) {
            vec3 solar = computeSolarFlare(rayDir, sunDir, twilightFactor);
            if (isSpecReflection) {
                // Smooth metals & glass reflect a vivid solar corona & razor-sharp blazing HDR solar disc
                float smoothSpec = pow(clamp(1.0 - prdRough, 0.0, 1.0), 1.6);
                float sunAlign = smoothstep(0.990, 0.9995, dot(rayDir, sunDir));
                float sunBoost = mix(0.65, 5.2, sunAlign * smoothSpec);
                solar *= sunBoost;
            }
            skyWithSun += solar;
        } else {
            // Indirect GI bounces rely on NEE in rchit for direct sunlight; add only soft corona to avoid sun-disc fireflies
            float cosTheta = dot(rayDir, sunDir);
            float sunVis = smoothstep(-0.06, 0.12, sunDir.y);
            float corona = jzPow18(max(0.0, cosTheta)) * 0.18 * sunVis;
            vec3 flareTint = mix(vec3(1.00, 0.93, 0.78), vec3(1.30, 0.34, 0.09), clamp(twilightFactor * 1.15, 0.0, 1.0));
            skyWithSun += flareTint * corona;
        }
        vec3 preCloudSky = compositeLunarDisc(skyWithSun, rayDir, sunDir);
        float cloudDither = fract(sin(dot(gl_LaunchIDEXT.xy, vec2(12.9898, 78.233)) + float(camera.screenDim.z & 63u) * 0.6180339) * 43758.5453);
        vec3 cloudedSky = evaluateAtmosphereClouds(gl_WorldRayOriginEXT, rayDir, sunDir, preCloudSky, twilightFactor, (prd.bounceIndex == 0u), isSpecReflection, cloudDither);
        finalSky = cloudedSky * prdTint;
    }

    prd.radiance = toFp16Hdr(finalSky);
    prd.hitT = 10000.0;
    prd.normal = toFp16Norm3(-rayDir);
    prd.roughness = float16_t(1.0);
    prd.albedo = f16vec3(0.0);
    prd.metallic = float16_t(0.0);
    prd.worldPos = gl_WorldRayOriginEXT + rayDir * 10000.0;
    prd.hitKind = 0u; // Miss
    prd.skyLight = float16_t(1.0);
    prd.sunVisibility = float16_t(1.0);
    prd.transKind = 0u;
    prd.hitAlpha = float16_t(1.0);
    prd.waterColor = f16vec3(1.0);
    prd.emissiveMask = float16_t(0.0);
    prd.blockLight = float16_t(0.0);
}
