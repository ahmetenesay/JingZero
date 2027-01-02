#include "common.glsl"

layout (location = 0) rayPayloadEXT HitPayload prd;
layout (location = 1) rayPayloadEXT ShadowPayload shadowPrd;

#ifdef JZ_ENABLE_SER
#define JZ_TRACE_RADIANCE_MASK(rFlags, rMask, rOrigin, rTMin, rDir, rTMax) do { \
    if (jzIsFiniteRay((rOrigin), (rDir))) { \
        hitObjectNV jzHitObj; \
        hitObjectTraceRayNV(jzHitObj, topLevelAS, (rFlags), (rMask), 0, 2, 0, (rOrigin), (rTMin), (rDir), (rTMax), 0); \
        reorderThreadNV(jzHitObj); \
        hitObjectExecuteShaderNV(jzHitObj, 0); \
 } else { \
        prd.hitKind = 0u; prd.hitT = (rTMax); \
 } \
 } while (false)
#else
#define JZ_TRACE_RADIANCE_MASK(rFlags, rMask, rOrigin, rTMin, rDir, rTMax) do { \
    if (jzIsFiniteRay((rOrigin), (rDir))) { \
        traceRayEXT(topLevelAS, (rFlags), (rMask), 0, 2, 0, (rOrigin), (rTMin), (rDir), (rTMax), 0); \
 } else { \
        prd.hitKind = 0u; prd.hitT = (rTMax); \
 } \
 } while (false)
#endif
#define JZ_TRACE_RADIANCE(rFlags, rOrigin, rTMin, rDir, rTMax) \
    JZ_TRACE_RADIANCE_MASK((rFlags), 0xFF, (rOrigin), (rTMin), (rDir), (rTMax))

// Single-purpose VGPR-isolated RayGen phase modules:
#include "modules/raygen_volumetrics.glsl"
#include "modules/raygen_restir.glsl"
#include "modules/raygen_hybrid_gbuf.glsl"
#include "modules/raygen_refraction.glsl"
#include "modules/raygen_specular_restir.glsl"
#include "modules/raygen_beacon_beam.glsl"

// =============================================================================
// Primary RayGen & Iterative Multi-Bounce Path Tracer Orchestrator
// =============================================================================

void main() {
    const ivec2 pixel = ivec2(gl_LaunchIDEXT.xy);
    const vec2 size = vec2(gl_LaunchSizeEXT.xy);
    const uint frameIdx = camera.screenDim.z;

    bool fmcaa = isFmcaaEnabled();
    vec2 unjitteredCenter = vec2(pixel) + vec2(0.5);
    vec2 unjitteredUV = unjitteredCenter / size;
    vec2 unjitteredD = unjitteredUV * 2.0 - 1.0;

    // Futuristic Multi-Complex AA (FMCAA: FOVAA + RSSAA + SOSAA) primary subpixel placement
    float radialNorm = clamp(length(unjitteredD) * 0.70710678, 0.0, 1.0);
    float foveaMask = mix(1.0, 0.48, radialNorm * radialNorm);
    float rawProjY = abs(camera.projInverse[1][1]);
    float tanHalfFov = (rawProjY == rawProjY && rawProjY > 1e-4) ? clamp(rawProjY, 0.25, 2.5) : 1.0;
    float fovTightness = clamp(0.75 / tanHalfFov, 0.65, 1.35);
    float fovaaScale = clamp(foveaMask * fovTightness, 0.45, 1.30);

    vec2 radRaw = unjitteredD + vec2(1e-4, -1e-4);
    float radLenSq = dot(radRaw, radRaw);
    vec2 radialDir = (radLenSq > 1e-10) ? (radRaw * inversesqrt(radLenSq)) : vec2(1.0, 0.0);
    float parity = ((pixel.x + pixel.y + int(frameIdx)) & 1) == 0 ? 1.0 : -1.0;
    vec2 rssaaShift = radialDir * (0.08 * parity * fovaaScale);
    vec2 sosaaShift = (((pixel.x ^ int(frameIdx)) & 1) == 0)
    ? vec2(0.07 * parity, 0.0)
    : vec2(0.0, 0.07 * parity);

    bool hybridGbufOn = isHybridMeshletGbufferActive();
    vec2 subJitter = hybridGbufOn
    ? vec2(0.0)
    : (fmcaa
    ? clamp((HaltonJitter(frameIdx) * 0.14 + rssaaShift * 0.45 + sosaaShift * 0.45) * fovaaScale, vec2(-0.18), vec2(0.18))
    : (isTaaEnabled() ? (HaltonJitter(frameIdx) * 0.18) : vec2(0.0)));
    if (any(isnan(subJitter)) || any(isinf(subJitter))) {
        subJitter = vec2(0.0);
    }

    vec4 origin = camera.viewInverse * vec4(0.0, 0.0, 0.0, 1.0);
    if (!jzIsFiniteVec3(origin.xyz)) {
        origin = vec4(0.0, 64.0, 0.0, 1.0);
    }

    vec4 unjitTarget = camera.projInverse * vec4(unjitteredD.x, unjitteredD.y, 1.0, 1.0);
    float invUtw = (abs(unjitTarget.w) > 1e-6 && !isnan(unjitTarget.w) && !isinf(unjitTarget.w)) ? (1.0 / unjitTarget.w) : 1.0;
    vec3 localUnjitDir = jzSanitizeRayDir(unjitTarget.xyz * invUtw);
    vec4 unjitDir = vec4(jzSanitizeRayDir((camera.viewInverse * vec4(localUnjitDir, 0.0)).xyz), 0.0);

    uint pixelIdx = uint(pixel.y) * max(1u, camera.screenDim.x) + uint(pixel.x);
    uint rngSeed = PCGHash(pixelIdx ^ PCGHash(frameIdx * 747796405u + 131071u));

    vec3 primaryNormal = vec3(0.0);
    float primaryHitT = push.rayMaxDist;
    float primarySkyLightOut = 1.0;
    vec3 primaryAlbedo = vec3(0.0);
    float primaryRoughness = 1.0;
    float primaryMetallic = 0.0;
    vec3 primaryWorldPos = origin.xyz + normalize(unjitDir.xyz) * 512.0;
    float primaryEmissiveMask = 0.0;
    bool primaryHitWasTranslucent = false;
    bool primaryHitWasEntity = false;
    bool usedHybridGbufMotion = false;
    vec2 hybridGbufMotion = vec2(0.0);
    vec3 primarySpecularAccum = vec3(0.0);
    float primarySpecHitDist = 0.0;
    bool recordedHwrtZ = false;
    float hwrtDepthZ = 1.0;
    float primaryOpaqueHitT = push.rayMaxDist;

    vec3 radianceAccum = vec3(0.0);
    vec3 rayOrigin = origin.xyz;

    bool swComputePt = isSoftwareComputePtMode();
    uint maxB = (push.enableGI != 0u) ? min(max(push.maxBounces, 1u), swComputePt ? 1u : 4u) : 0u;
    uint maxTrans = swComputePt ? min(getMaxTransBounces(), 3u) : clamp(max(getMaxTransBounces(), 6u), 4u, 8u);
    uint dynSamples = clamp(push.samplesPerPixel, 1u, 4u);
    uint rgssMode = getRgssMode();
    uint rgssCount = (rgssMode == 2u) ? 4u : ((rgssMode == 1u) ? 2u : 1u);
    vec3 sunDirNorm = normalize(camera.sunDirection.xyz);
    bool rtSpecReflOn = isRtSpecReflEnabled();
    uint anisoMode = getAnisoGlareMode();
    bool antitheticOn = isAntitheticGiEnabled();
    float glassIor = getGlassIor();

    for (uint s = 0u; s < dynSamples; s++) {
        uint rgssIdx = (s + frameIdx + uint((pixel.x & 1) ^ ((pixel.y & 1) << 1))) % rgssCount;
        vec2 rgssOffset = vec2(0.0);
        if (rgssMode == 1u) {
            rgssOffset = ((rgssIdx & 1u) == 0u) ? vec2(-0.25, 0.25) : vec2(0.25, -0.25);
        } else if (rgssMode == 2u) {
            if (rgssIdx == 0u) rgssOffset = vec2(0.375, 0.125);
            else if (rgssIdx == 1u) rgssOffset = vec2(-0.125, 0.375);
            else if (rgssIdx == 2u) rgssOffset = vec2(-0.375, -0.125);
            else rgssOffset = vec2(0.125, -0.375);
        }
        vec2 activeSubOffset = (rgssMode > 0u)
        ? clamp(subJitter * 0.25 + rgssOffset, vec2(-0.48), vec2(0.48))
        : subJitter;
        vec2 sUV = (vec2(pixel) + vec2(0.5) + activeSubOffset) / size;
        vec2 sD = sUV * 2.0 - 1.0;
        vec4 sTarget = camera.projInverse * vec4(sD.x, sD.y, 1.0, 1.0);
        vec3 sPrimaryDir = normalize((camera.viewInverse * vec4(normalize(sTarget.xyz / sTarget.w), 0.0)).xyz);

        vec3 sampleRad = vec3(0.0);
        vec3 sThroughput = vec3(1.0);
        vec3 sOrigin = rayOrigin;
        vec3 sDir = sPrimaryDir;
        float sPrimaryHitT = push.rayMaxDist;
        float sPrimarySkyLight = 1.0;
        bool recordedPrimaryGbuf = false;
        bool waterRefractActive = false;
        vec3 waterBiomeColor = vec3(0.15, 0.45, 0.80);
        float waterSurfaceSkyLight = 1.0;
        bool glassMediumActive = false;
        vec3 glassMediumSigma = vec3(0.0);
        bool diamondMediumActive = false;
        float bounce1DirectScale = 1.0;

        uint bounce = 0u;
        uint transDepth = 0u;
        uint maxIters = maxB + maxTrans + 2u;

        for (uint iter = 0u; iter < maxIters; iter++) {
            float activeRayMax = (bounce >= 1u) ? min(push.rayMaxDist, 32.0) : push.rayMaxDist;
            if (iter > 0u && max(sThroughput.r, max(sThroughput.g, sThroughput.b)) < 0.03) {
                break;
            }
            initHitPayload(prd, sOrigin + sDir * activeRayMax, activeRayMax, 1.0,
                rngSeed ^ (bounce * 0x9E3779B9u) ^ (transDepth * 0x27D4EB2Du) ^ (s * 0x85EBCA6Bu),
                bounce, 0u, vec3(1.0));

            uint rayFlags = (bounce >= 1u) ? gl_RayFlagsOpaqueEXT : gl_RayFlagsNoneEXT;
            float tMin = (bounce == 0u && transDepth == 0u) ? push.rayMinDist : 0.006;

            // Phase 1: Hybrid Meshlet Primary G-Buffer (VGPR-isolated module)
            bool usedHybridPrimaryHit = false;
            if (bounce == 0u && transDepth == 0u && s == 0u && hybridGbufOn) {
                vec2 gMotion = vec2(0.0);
                usedHybridPrimaryHit = evaluateHybridGbufPrimaryHit(
                    unjitteredUV, sOrigin, sDir, rayFlags, tMin, sunDirNorm, rtSpecReflOn,
                    primarySpecularAccum, gMotion);
                if (usedHybridPrimaryHit && prd.hitKind == 1u) {
                    usedHybridGbufMotion = true;
                    hybridGbufMotion = gMotion;
                }
            }
            if (!usedHybridPrimaryHit) {
                JZ_TRACE_RADIANCE(rayFlags, sOrigin, tMin, sDir, activeRayMax);
}

if (prd.hitKind == 0u) {
    vec3 sky = vec3(prd.radiance);
    if (bounce == 0u && !recordedPrimaryGbuf) {
        sPrimaryHitT = push.rayMaxDist;
        sPrimarySkyLight = 1.0;
        if (s == 0u) {
            primaryNormal = vec3(0.0);
            primaryHitT = push.rayMaxDist;
            primarySkyLightOut = 1.0;
            primaryAlbedo = vec3(0.0);
            primaryRoughness = 1.0;
            primaryWorldPos = origin.xyz + normalize(unjitDir.xyz) * 512.0;
        }
    }
    if (waterRefractActive) {
        vec3 biomeAbsorb = (vec3(1.0) - clamp(waterBiomeColor, vec3(0.08), vec3(0.92))) * 0.32;
        vec3 sigmaWater = (vec3(0.28, 0.095, 0.055) + biomeAbsorb) / getLiquidWaterClarity();
        sky *= exp(-sigmaWater * 24.0);
        waterRefractActive = false;
    }
    if (bounce > 0u) {
        float maxSky = max(sky.r, max(sky.g, sky.b));
        if (maxSky > 4.0) sky *= (4.0 / maxSky);
        sky *= (bounce == 1u) ? bounce1DirectScale : 1.0;
    }
    sampleRad += sThroughput * sky;
    break;
}

if (bounce == 0u && !recordedPrimaryGbuf) {
    recordedPrimaryGbuf = true;
    sPrimaryHitT = prd.hitT;
    sPrimarySkyLight = float(prd.skyLight);
    if (s == 0u) {
        primaryNormal = vec3(prd.normal);
        primaryHitT = prd.hitT;
        primarySkyLightOut = float(prd.skyLight);
        primaryAlbedo = (prd.hitKind == 2u) ? vec3(1.0) : vec3(prd.albedo);
        primaryRoughness = (prd.hitKind == 2u) ? min(float(prd.roughness), 0.02) : float(prd.roughness);
        primaryMetallic = (prd.hitKind == 2u) ? 0.0 : clamp(float(prd.metallic), 0.0, 1.0);
        primaryHitWasTranslucent = (prd.hitKind == 2u);
        primaryWorldPos = prd.worldPos;
        primaryEmissiveMask = float(prd.emissiveMask);
    }
}

if (s == 0u && bounce == 0u && !recordedHwrtZ && prd.hitKind == 1u) {
    recordedHwrtZ = true;
    primaryOpaqueHitT = length(prd.worldPos - rayOrigin);
    if (prd.transKind == 12u) {
        primaryHitWasEntity = true;
    }
    vec4 clipZ = camera.currViewProj * vec4(prd.worldPos, 1.0);
    if (abs(clipZ.w) > 1e-5) {
        hwrtDepthZ = clamp((clipZ.z / clipZ.w) * 0.5 + 0.5, 0.0, 1.0);
    }
}

// Volumetric Beer-Lambert medium attenuation (water + underwater caustics, thick glass, diamond)
vec3 hitRad = vec3(prd.radiance);
vec3 hitAlbedo32 = vec3(prd.albedo);
if (waterRefractActive) {
    float waterDepth = clamp(prd.hitT, 0.0, 64.0);
    vec3 biomeAbsorb = (vec3(1.0) - clamp(waterBiomeColor, vec3(0.08), vec3(0.92))) * 0.32;
    vec3 sigmaWater = (vec3(0.28, 0.095, 0.055) + biomeAbsorb) / getLiquidWaterClarity();
    vec3 beerTint = exp(-sigmaWater * waterDepth);

    float sunElev = smoothstep(-0.04, 0.12, sunDirNorm.y) * clamp(camera.sunDirection.w, 0.0, 1.2);
    float causticGate = float(prd.sunVisibility) * sunElev * smoothstep(0.05, 0.40, waterSurfaceSkyLight) * getLiquidCausticsStrength();
    if (causticGate > 0.005) {
        float caustic = evaluateWaterCaustics(prd.worldPos, sunDirNorm, waterDepth, camera.camPos.w);
        float nDotS = max(0.0, dot(normalize(vec3(prd.normal)), sunDirNorm));
        float sunTw = exp(-jzSqr((sunDirNorm.y - 0.04) * (1.0 / 0.16)));
        vec3 sunCausticCol = mix(vec3(2.35, 2.25, 2.05), vec3(2.55, 0.85, 0.30), clamp(sunTw * 1.15, 0.0, 1.0));
        hitRad += hitAlbedo32 * sunCausticCol * caustic * causticGate * nDotS * 1.15;
    }
    float dayWaterGlow = mix(0.05, 1.0, smoothstep(-0.18, 0.22, sunDirNorm.y));
    vec3 waterScatter = waterBiomeColor * vec3(0.06, 0.16, 0.22) * dayWaterGlow * smoothstep(0.05, 0.45, waterSurfaceSkyLight);
    sampleRad += sThroughput * waterScatter * (vec3(1.0) - beerTint);
    sThroughput *= beerTint;
    waterRefractActive = false;
}
if (glassMediumActive) {
    sThroughput *= exp(-glassMediumSigma * clamp(prd.hitT, 0.0, 8.0));
}
if (diamondMediumActive) {
    sThroughput *= exp(-vec3(0.14, 0.028, 0.012) * clamp(prd.hitT, 0.0, 6.0));
}

vec3 contrib = sThroughput * hitRad;
if (bounce >= 1u) {
    if (bounce == 1u && s == 0u && prd.hitKind == 1u) {
        depositIrradianceBrickCache(prd.worldPos, hitRad);
    } else if (bounce >= 2u && prd.hitKind == 1u) {
        vec3 cachedTail = queryIrradianceBrickCache(prd.worldPos);
        contrib += sThroughput * hitAlbedo32 * (1.0 - float(prd.metallic)) * cachedTail * 0.25;
    }
    float giClamp = mix(5.0, 18.0, float(prd.emissiveMask));
    float cLum = Luminance(contrib);
    if (cLum > giClamp) contrib *= (giClamp / cLum);
    if (bounce == 1u) contrib *= bounce1DirectScale;
}
sampleRad += contrib;

if (prd.transKind == 11u) {
    break;
}

vec3 geomN = normalize(vec3(prd.geomNormal));
vec3 shadingN = normalize(vec3(prd.normal));
vec3 V = normalize(-sDir);
if (dot(V, geomN) < 0.0) geomN = -geomN;
shadingN = jzEnsureValidShadingNormal(geomN, shadingN, V);

// Phase 2: Optical Dielectric Refraction, Dispersion & TIR (VGPR-isolated module)
if (prd.hitKind == 2u && transDepth < maxTrans) {
    bool contTrans = evaluateDielectricRefractionStep(
        pixel, s, bounce, transDepth, frameIdx, glassIor, sunDirNorm,
        geomN, shadingN, V, hitAlbedo32,
        rngSeed, sOrigin, sDir, sThroughput, sampleRad, primarySpecHitDist,
        waterRefractActive, waterBiomeColor, waterSurfaceSkyLight,
        glassMediumActive, glassMediumSigma, diamondMediumActive);
    if (!contTrans) break;
    transDepth++;
    continue;
}

if (push.enableGI == 0u || bounce >= maxB) {
    break;
}

if (bounce >= 1u) {
    float maxT = max(sThroughput.r, max(sThroughput.g, sThroughput.b));
    float survivalProb = clamp(maxT, 0.15, 0.95);
    if (RandomFloat(rngSeed) > survivalProb) break;
    sThroughput /= survivalProb;
}

float NdotV_surf = max(0.02, dot(V, shadingN));
float surfPercepRough = clamp(float(prd.roughness), 0.012, 1.0);
float surfSmooth = 1.0 - surfPercepRough;
float surfMetal = clamp(float(prd.metallic), 0.0, 1.0);
vec3 surfAlbedo = hitAlbedo32;
float surfAo = float(prd.ao);
float surfBlockLight = float(prd.blockLight);
float oneMinusRefl = 0.96 * (1.0 - surfMetal);
vec3 F0 = mix(vec3(0.04), surfAlbedo, surfMetal);
vec3 F_nv = F0 + (vec3(1.0) - F0) * jzPow5(clamp(1.0 - NdotV_surf, 0.0, 1.0));
float fresnelMax = max(F_nv.r, max(F_nv.g, F_nv.b));
float rtSpecW = computeRtSpecBlend(surfPercepRough, surfMetal);

// Phase 3: Deterministic Specular Reflection + Aniso Glare + ReSTIR DI (VGPR-isolated module)
bool tracedPrimaryDeterministicSpec = false;
bool hasRestirCand = false;
vec3 restirCandPos = vec3(0.0);
vec3 restirCandCol = vec3(0.0);
if (rtSpecReflOn && bounce == 0u && prd.hitKind == 1u && surfPercepRough < 0.48 && rtSpecW > 0.12) {
    tracedPrimaryDeterministicSpec = evaluatePrimaryDeterministicSpec(
        pixel, pixelIdx, s, frameIdx, anisoMode, sPrimaryHitT, sunDirNorm,
        sDir, V, geomN, shadingN, NdotV_surf, rtSpecW, sThroughput,
        rngSeed, sampleRad, primarySpecularAccum, primarySpecHitDist,
        hasRestirCand, restirCandPos, restirCandCol);
}

vec3 rWinPos = vec3(0.0);
vec3 rWinCol = vec3(0.0);
float rWeightSum = 0.0;
float rWinTarget = 0.0;
float rM = 0.0;
if (s == 0u && bounce == 0u && prd.hitKind == 1u) {
    evaluatePrimaryRestirDi(
        pixel, size, frameIdx, prd.worldPos, geomN, shadingN,
        surfAlbedo, oneMinusRefl, sThroughput,
        hasRestirCand, restirCandPos, restirCandCol,
        rngSeed, sampleRad, rWinPos, rWinCol, rWeightSum, rWinTarget, rM);
}

// Phase 4: Next-Bounce Multi-Scattering Specular vs Diffuse GI (zero checkerboard!)
bool allowStochasticSpec = (!tracedPrimaryDeterministicSpec) && (fresnelMax > 0.04) && (surfSmooth > 0.28 || surfMetal > 0.15);
float specChance = allowStochasticSpec
? mix(clamp(fresnelMax, 0.12, 0.92), 1.0, smoothstep(0.45, 0.85, surfMetal))
: 0.0;

vec2 sobol = (bounce == 0u)
? OwenScrambledSobol(uvec2(pixel), s, frameIdx)
: OwenScrambledSobol(uvec2(pixel) + uvec2(bounce * 37u, bounce * 71u), s + bounce * 3u, frameIdx);
float uBranch = (bounce == 0u)
? SpatiotemporalBlueNoise(uvec2(pixel), frameIdx + s * 29u)
: SpatiotemporalBlueNoise(uvec2(pixel) + uvec2(bounce * 17u, bounce * 43u), frameIdx + s * 29u + bounce * 11u);

vec3 nextDir;
if (uBranch < specChance) {
    nextDir = SampleGGXVNDF(shadingN, V, surfPercepRough, sobol.x, sobol.y);
    float ndg = dot(nextDir, geomN);
    if (ndg <= 0.001) {
        nextDir = normalize(nextDir - (2.0 * ndg) * geomN + geomN * 0.06);
    }
    vec3 H = normalize(V + nextDir);
    float VdotH = clamp(dot(V, H), 0.0, 1.0);
    float NdotL_spec = max(0.03, dot(shadingN, nextDir));
    vec3 F_vh = F0 + (vec3(1.0) - F0) * jzPow5(1.0 - VdotH);
    float a = surfPercepRough * surfPercepRough;
    float a2 = a * a;
    float g1L = (2.0 * NdotL_spec) / max(1e-4, NdotL_spec + sqrt(a2 + (1.0 - a2) * NdotL_spec * NdotL_spec));
    vec3 msCompB = jzMultiScatterCompensation(F0, surfPercepRough, NdotV_surf);
    sThroughput *= min((F_vh * g1L * msCompB) / specChance, vec3(3.5));
    sOrigin = jzOffsetRay(prd.worldPos + geomN * 0.006, geomN);
} else {
    vec3 kD = allowStochasticSpec ? ((1.0 - F_nv) / max(1e-3, 1.0 - specChance)) : (1.0 - F_nv);
    vec3 diffThroughput = surfAlbedo * kD * (1.0 - surfMetal) * surfAo;
    vec3 savedHitPosGi = prd.worldPos;

    if (antitheticOn && bounce == 0u && sPrimaryHitT < 10.0 && prd.hitKind == 1u && surfBlockLight > 0.12
        && max(diffThroughput.r, max(diffThroughput.g, diffThroughput.b)) > 0.01) {
        vec3 probeDir = CosineWeightedHemisphere(shadingN, fract(sobol.x + 0.5), fract(sobol.y + 0.5));
        if (dot(probeDir, geomN) > 0.001) {
            float probeMaxDist = min(push.rayMaxDist, 20.0);
            initHitPayload(prd, savedHitPosGi + probeDir * probeMaxDist, probeMaxDist, 1.0,
                rngSeed ^ 0x3C6EF372u ^ (s * 0x85EBCA6Bu), 1u, 0u, vec3(1.0));
            vec3 giOrigin = jzOffsetRay(savedHitPosGi + geomN * 0.006, geomN);
            if (jzIsFiniteRay(giOrigin, probeDir)) {
                traceRayEXT(topLevelAS, gl_RayFlagsOpaqueEXT, 0xFF, 0, 2, 0,
                    giOrigin, 0.005, probeDir, probeMaxDist, 0);
            } else {
                prd.hitKind = 0u;
            }
            vec3 probeRad = vec3(prd.radiance);
            vec3 probeWater32 = vec3(prd.waterColor);
            float probeEmitM = float(prd.emissiveMask);
            bool isBrightIndirectGi = (prd.hitKind == 1u && Luminance(probeRad) > 0.35);
            if (s == 0u && bounce == 0u && prd.hitKind != 0u
                && ((probeEmitM > 0.05 && max(probeWater32.r, max(probeWater32.g, probeWater32.b)) > 0.02)
                    || isBrightIndirectGi)) {
                vec3 emitN = normalize(vec3(prd.geomNormal));
                vec3 candPos = (prd.transKind == 10u) ? (prd.worldPos + emitN * 0.03)
                : ((probeEmitM > 0.05) ? (floor(prd.worldPos - emitN * 0.02) + vec3(0.5) + emitN * 0.5) : (prd.worldPos + emitN * 0.04));
                vec3 candCol = (probeEmitM > 0.05) ? min(probeWater32, vec3(8.0)) : min(probeRad * 0.65, vec3(6.0));
                float pProbe = evalRestirTargetPdf(savedHitPosGi, shadingN, candPos, candCol);
                if (pProbe > 1e-4) {
                    rWeightSum += pProbe;
                    rM += 1.0;
                    if (RandomFloat(rngSeed) * rWeightSum < pProbe) {
                        rWinPos = candPos; rWinCol = candCol; rWinTarget = pProbe;
                    }
                    float mergedW = (rWinTarget > 1e-4 && rM > 0.0) ? clamp(rWeightSum / max(rWinTarget * rM, 1e-4), 0.0, 8.0) : 0.0;
                    storeCurrRestirReservoir(pixel, frameIdx, packReservoir(rWinPos, rWinCol, mergedW, min(rM, 8.0)));
                }
            }
            if (prd.hitKind == 0u) {
                float maxP = max(probeRad.r, max(probeRad.g, probeRad.b));
                if (maxP > 4.0) probeRad *= (4.0 / maxP);
            }
            vec3 pContrib = sThroughput * diffThroughput * probeRad;
            float pCap = mix(4.5, 10.0, probeEmitM);
            float pLum = Luminance(pContrib);
            if (pLum > pCap) pContrib *= (pCap / pLum);
            sampleRad += pContrib * 0.5;
            bounce1DirectScale = 0.5;
        }
    }

    nextDir = CosineWeightedHemisphere(shadingN, sobol.x, sobol.y);
    if (dot(nextDir, geomN) <= 0.001) {
        nextDir = CosineWeightedHemisphere(geomN, RandomFloat(rngSeed), RandomFloat(rngSeed));
    }
    sThroughput *= diffThroughput;
    sOrigin = jzOffsetRay(savedHitPosGi + geomN * 0.006, geomN);
}

sDir = normalize(nextDir);
bounce++;
}

if (sPrimaryHitT < push.rayMaxDist) {
    sampleRad = applyVolumetricAerialPerspective(
        sampleRad, rayOrigin, sPrimaryDir, sPrimaryHitT, push.rayMaxDist, sunDirNorm, sPrimarySkyLight);
    if (sPrimaryHitT > 28.0 && getCloudType() != 2 && !isEndDimension() && !isNetherDimension()) {
        float cTw = exp(-jzSqr((sunDirNorm.y - 0.04) * (1.0 / 0.16)));
        float cDither = SpatiotemporalBlueNoise(uvec2(pixel), frameIdx + s * 17u + 3u);
        sampleRad = evaluateAtmosphereCloudsDepth(
            rayOrigin, sPrimaryDir, sunDirNorm, sampleRad, cTw, true, false, cDither, sPrimaryHitT);
    }
}
radianceAccum += sampleRad;
}

// Phase 5: Volumetric Godrays, OpenVKL Smoke/Fire, Weather & Shockwave Composite
float volJitter = SpatiotemporalBlueNoise(uvec2(pixel), frameIdx * 7u + 19u);
vec3 unjitRayDir = normalize(unjitDir.xyz);
vec3 volShafts = evaluateVolumetricCelestialShafts(
    rayOrigin, unjitRayDir, primaryHitT, primarySkyLightOut, sunDirNorm, volJitter, camera.camPos.w);
vec3 witherBeams = evaluateWitherVolumetricBeams(rayOrigin, unjitRayDir, primaryHitT, volJitter);
vec3 beaconBeams = evaluateBeaconLaserWaveBeams(rayOrigin, unjitRayDir, primaryOpaqueHitT, volJitter, camera.camPos.w);
vec4 vklSmokeFire = isOpenVklVolumeActive()
? evaluateOpenVklSmokeDustFire(rayOrigin, unjitRayDir, primaryHitT, sunDirNorm, volJitter, camera.camPos.w, 8)
: vec4(0.0, 0.0, 0.0, 1.0);
vec3 weatherPrecip = evaluate3DPrecipitationAndLightning(
    rayOrigin, unjitRayDir, primaryHitT, primarySkyLightOut, sunDirNorm, camera.camPos.w);
vec3 explosionShockFlash = evaluateExplosionShockwaveAndFlash(rayOrigin, unjitRayDir, primaryHitT, volJitter);

vec3 baseRadiance = (radianceAccum / float(dynSamples)) * vklSmokeFire.a + vklSmokeFire.rgb
+ volShafts + witherBeams + beaconBeams + weatherPrecip + explosionShockFlash;
vec3 finalColor = baseRadiance * push.exposure;
finalColor = (any(isnan(finalColor)) || any(isinf(finalColor))) ? vec3(0.0) : clamp(finalColor, vec3(0.0), vec3(64.0));

vec2 motion = vec2(0.0);
if (usedHybridGbufMotion) {
    motion = hybridGbufMotion;
} else {
    vec4 prevClip = camera.prevViewProj * vec4(primaryWorldPos, 1.0);
    if (abs(prevClip.w) > 1e-5) {
        vec2 prevUV = (prevClip.xy / prevClip.w) * 0.5 + 0.5;
        motion = unjitteredUV - prevUV;
    }
}
motion = (any(isnan(motion)) || any(isinf(motion))) ? vec2(0.0) : clamp(motion, vec2(-1.0), vec2(1.0));

float motionMagPx = length(motion * size);
float specLum = Luminance(primarySpecularAccum * push.exposure);
float metallicPeakReact = smoothstep(0.45, 0.90, primaryMetallic) * smoothstep(1.2, 4.5, specLum);
float beaconReactBoost = smoothstep(0.15, 1.6, Luminance(beaconBeams)) * 0.42;
float reactiveScore = (primaryHitWasTranslucent ? 0.34 : 0.0)
+ primaryEmissiveMask * 0.28 + metallicPeakReact * 0.26 + beaconReactBoost + clamp(motionMagPx * 0.024, 0.0, 0.38);
float reactiveMask = primaryHitWasEntity ? max(clamp(reactiveScore, 0.0, 0.92), 0.92) : clamp(reactiveScore, 0.0, 0.62);
vec3 finalSpec = primarySpecularAccum * push.exposure;
finalSpec = (any(isnan(finalSpec)) || any(isinf(finalSpec))) ? vec3(0.0) : clamp(finalSpec, vec3(0.0), vec3(64.0));

imageStore(imgRadiance, pixel, vec4(finalColor, 1.0 + clamp(primaryEmissiveMask, 0.0, 1.0) * 8.0));
imageStore(imgNormalDepth, pixel, vec4(primaryNormal, primaryHitT));
imageStore(imgHwrtDepth, pixel, vec4(hwrtDepthZ, 0.0, 0.0, 0.0));
imageStore(imgMotionVector, pixel, vec4(motion, 0.0, 0.0));
imageStore(imgAlbedoRoughness, pixel, vec4(sqrt(clamp(primaryAlbedo, vec3(0.0), vec3(1.0))), primaryRoughness));
imageStore(imgReactiveMask, pixel, vec4(reactiveMask, 0.0, 0.0, 0.0));
imageStore(imgCurrentSpecular, pixel, vec4(finalSpec, primaryMetallic));

// Dedicated Linear G-Buffer tags for NVIDIA Streamline DLSS Ray Reconstruction
bool dlssIsSky = (primaryHitT >= push.rayMaxDist) || (dot(primaryNormal, primaryNormal) < 0.01);
vec3 dlssClampedAlb = clamp(primaryAlbedo, vec3(0.0), vec3(1.0));
vec3 dlssDiffAlb = dlssIsSky ? vec3(0.0) : (dlssClampedAlb * (1.0 - primaryMetallic));
vec3 dlssF0 = mix(vec3(0.04), dlssClampedAlb, primaryMetallic);
vec3 dlssSafeN = dlssIsSky ? vec3(0.0, 1.0, 0.0) : normalize(primaryNormal);
float dlssNoV = clamp(dot(dlssSafeN, -unjitRayDir), 0.0, 1.0);
float dlssRough = clamp(primaryRoughness, 0.0, 1.0);
vec2 dlssAB = jzEnvBRDFApprox(dlssRough * dlssRough, dlssNoV);
vec3 dlssSpecAlb = dlssIsSky ? vec3(0.0) : clamp(dlssF0 * dlssAB.x + dlssAB.y, vec3(0.0), vec3(1.0));
vec4 dlssNormRough = dlssIsSky ? vec4(0.0, 0.0, 0.0, 1.0) : vec4(dlssSafeN, dlssRough);
imageStore(imgDlssDiffuseAlbedo, pixel, vec4(dlssDiffAlb, 1.0));
imageStore(imgDlssSpecularAlbedo, pixel, vec4(dlssSpecAlb, 1.0));
imageStore(imgDlssNormalRoughness, pixel, dlssNormRough);
imageStore(imgDlssSpecHitDist, pixel, vec4(dlssIsSky ? 0.0 : clamp(primarySpecHitDist, 0.0, 16384.0), 0.0, 0.0, 0.0));
}
