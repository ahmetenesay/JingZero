#version 460
#extension GL_EXT_ray_tracing : require
#extension GL_GOOGLE_include_directive : enable

#include "common.glsl"

layout(location = 0) rayPayloadInEXT HitPayload prd;

// Smooth sunrise/sunset crimson-orange solar flare, blazing HDR core & Fraunhofer diffraction huzmeleri
vec3 computeSolarFlare(vec3 rayDir, vec3 sunDir, float twilightFactor) {
    float cosTheta = dot(rayDir, sunDir);
    float sunVis   = smoothstep(-0.06, 0.12, sunDir.y);
    if (sunVis <= 0.001) {
        return vec3(0.0);
    }

    // 1. Blazing Pure-White Solar Core Disc (scaled to genuine HDR intensity ~36.0)
    float discCore = smoothstep(0.9994, 0.99985, cosTheta) * 36.0 * max(0.35, camera.sunDirection.w);
    float discEdge = smoothstep(0.9985, 0.9994, cosTheta)  * 9.0  * max(0.35, camera.sunDirection.w);

    // 2. High-Order Mie Forward Scattering Corona
    float mieG = 0.86;
    float miePhase = (1.5 * (1.0 - mieG * mieG) * (1.0 + cosTheta * cosTheta)) /
                     ((2.0 + mieG * mieG) * pow(max(0.0005, 1.0 + mieG * mieG - 2.0 * mieG * cosTheta), 1.5));
    float sunCoronaInner = pow(max(0.0, cosTheta), 72.0) * 3.6;
    float sunCoronaOuter = pow(max(0.0, cosTheta), 14.0) * mix(0.65, 1.35, twilightFactor);

    // Shift solar disc & corona from crisp warm-white at noon to deep red-orange at sunrise/sunset
    vec3 noonTint   = vec3(1.00, 0.94, 0.82);
    vec3 sunsetTint = vec3(1.45, 0.42, 0.10);
    vec3 flareTint  = mix(noonTint, sunsetTint, clamp(twilightFactor * 1.15, 0.0, 1.0));

    // 3. Fraunhofer Solar Diffraction Huzmeleri (Radial Sun Beams & Starburst)
    vec3 upRef = abs(sunDir.y) < 0.96 ? vec3(0.0, 1.0, 0.0) : vec3(0.0, 0.0, 1.0);
    vec3 sunU  = normalize(cross(upRef, sunDir));
    vec3 sunV  = cross(sunDir, sunU);
    vec3 delta = rayDir - sunDir * cosTheta;
    float sunAngle = atan(dot(delta, sunV), dot(delta, sunU));

    // 4 primary cardinal diffraction spikes + 4 diagonal spikes + micro-streaks
    float spike4     = pow(abs(cos(sunAngle * 2.0 + 0.38)), 24.0);
    float spikeDiag  = pow(abs(cos(sunAngle * 2.0 + 1.16)), 32.0) * 0.55;
    float spikeMicro = pow(abs(cos(sunAngle * 4.0 + 0.10)), 16.0) * 0.35;
    float angDist    = max(0.0, 1.0 - cosTheta);
    float beamFalloff = exp(-angDist * 48.0) * 0.80 + exp(-angDist * 8.5) * 0.35 + exp(-angDist * 1.5) * 0.12;
    vec3  solarBeams  = flareTint * (spike4 + spikeDiag + spikeMicro) * beamFalloff * (12.5 * sunVis);

    // 4. Crepuscular Light Shafts streaming across atmospheric dust & humidity
    float shaftNoise = (sin(sunAngle * 6.0 + camera.camPos.w * 0.03) * 0.5 + 0.5)
                     * (cos(sunAngle * 11.0 - camera.camPos.w * 0.02) * 0.5 + 0.5);
    float crepuscular = pow(max(0.0, cosTheta), 10.0) * (0.60 + 0.80 * shaftNoise) * mix(0.75, 1.95, twilightFactor);
    vec3  shaftColor  = flareTint * crepuscular * (1.8 * sunVis);

    vec3 directSun = vec3(discCore) + flareTint * (discEdge + miePhase * mix(0.08, 0.16, twilightFactor) + sunCoronaInner + sunCoronaOuter);
    return (directSun + solarBeams + shaftColor) * sunVis;
}

// Single 2K BC6H Full Moon + Spherical Phase Terminator Shadow, Lunar Beams & Ethereal Aureole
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
        vec3 moonTex = pow(max(textureLod(moonSampler, moonUV, 0.0).rgb, vec3(0.0)), vec3(2.2));
        float discMask = 1.0 - smoothstep(0.97, 1.0, r2);

        vec3 earthshine = baseSky * 0.15 + moonTex * vec3(0.03, 0.04, 0.06);
        vec3 litMoon = moonTex * 9.5; // Genuine HDR lunar luminance
        vec3 shadedMoon = mix(earthshine, litMoon, terminator);

        float moonAlpha = mix(0.08, 1.0, terminator) * discMask;
        result = mix(result, shadedMoon, moonAlpha * nightWeight);
    }

    // Lunar Diffraction Starburst Huzmeleri (Radial Moon Beams & Aureole)
    float moonAngle = atan(p.y, p.x);
    float mSpike4   = pow(abs(cos(moonAngle * 2.0 + 0.45)), 22.0);
    float mSpike8   = pow(abs(cos(moonAngle * 4.0 + 0.15)), 28.0) * 0.50;
    float mDist     = max(0.0, dist - 0.90);
    float mBeamFalloff = exp(-mDist * 5.5) * 0.85 + exp(-mDist * 1.4) * 0.28;
    vec3  lunarBeams   = vec3(0.65, 0.80, 1.15) * (mSpike4 + mSpike8) * mBeamFalloff * 5.4 * max(0.20, terminator) * nightWeight;

    float aureole = exp(-max(0.0, dist - 0.90) * 2.8) * 1.55 * max(0.20, terminator);
    return result + (vec3(0.60, 0.78, 1.10) * aureole + lunarBeams) * nightWeight;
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
