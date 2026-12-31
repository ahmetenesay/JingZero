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

// Modularized RayGen helpers (volumetrics, STBN/Sobol, VNDF, ReSTIR DI/GI):
#include "modules/raygen_volumetrics.glsl"
#include "modules/raygen_restir.glsl"

// =============================================================================
// 3. Primary RayGen & Iterative Multi-Bounce Path Tracer
// =============================================================================

void main() {
    const ivec2 pixel = ivec2(gl_LaunchIDEXT.xy);
    const vec2 size = vec2(gl_LaunchSizeEXT.xy);
    const uint frameIdx = camera.screenDim.z;

    bool fmcaa = isFmcaaEnabled();
    vec2 unjitteredCenter = vec2(pixel) + vec2(0.5);
    vec2 unjitteredUV = unjitteredCenter / size;
    vec2 unjitteredD = unjitteredUV * 2.0 - 1.0;

    // Futuristic Multi-Complex AA (FMCAA: FOVAA + RSSAA + SOSAA) primary subpixel placement (NaN/Inf hardened)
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

    // Lock primary subpixel jitter to (0, 0) when Hybrid Meshlet G-Buffer is active so foreground HWRT hits
    // (entities, water, glass) align 1:1 with unjittered terrain meshlets and DLSS/XeSS jitterOffset=(0,0)!
    bool hybridGbufOn = isHybridMeshletGbufferActive();
    vec2 subJitter = hybridGbufOn
    ? vec2(0.0)
    : (fmcaa
    ? clamp((HaltonJitter(frameIdx) * 0.14 + rssaaShift * 0.45 + sosaaShift * 0.45) * fovaaScale, vec2(-0.18), vec2(0.18))
    : (isTaaEnabled() ? (HaltonJitter(frameIdx) * 0.18) : vec2(0.0)));
    if (any(isnan(subJitter)) || any(isinf(subJitter))) {
        subJitter = vec2(0.0);
    }
    vec2 jitteredCenter = vec2(pixel) + vec2(0.5) + subJitter;

    vec2 inUV = jitteredCenter / size;
    vec2 d = inUV * 2.0 - 1.0;

    vec4 origin = camera.viewInverse * vec4(0.0, 0.0, 0.0, 1.0);
    if (!jzIsFiniteVec3(origin.xyz)) {
        origin = vec4(0.0, 64.0, 0.0, 1.0);
    }

    vec4 target = camera.projInverse * vec4(d.x, d.y, 1.0, 1.0);
    float invTw = (abs(target.w) > 1e-6 && !isnan(target.w) && !isinf(target.w)) ? (1.0 / target.w) : 1.0;
    vec3 localDir = jzSanitizeRayDir(target.xyz * invTw);
    vec4 direction = vec4(jzSanitizeRayDir((camera.viewInverse * vec4(localDir, 0.0)).xyz), 0.0);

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

    vec3 radianceAccum = vec3(0.0);
    vec3 throughput = vec3(1.0);
    vec3 rayOrigin = origin.xyz;
    vec3 rayDir = normalize(direction.xyz);

    bool swComputePt = isSoftwareComputePtMode();
    uint maxB = (push.enableGI != 0u) ? min(max(push.maxBounces, 1u), swComputePt ? 1u : 4u) : 0u;
    uint maxTrans = swComputePt ? min(getMaxTransBounces(), 2u) : min(getMaxTransBounces(), 4u);
    uint spp = clamp(push.samplesPerPixel, 1u, 4u);
    uint rgssMode = getRgssMode();
    uint rgssCount = (rgssMode == 2u) ? 4u : ((rgssMode == 1u) ? 2u : 1u);
    // Spatiotemporal Rotated-Grid Supersampling: rotate the subpixel grid cleanly across frames at 1x spp cost
    // so RGSS 2x/4x & FMCAA deliver razor-sharp antialiasing without 4x path-tracing FPS collapse!
    uint dynSamples = spp;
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
        float bounce1DirectScale = 1.0;

        // Iterative Path Tracing Loop with DEDICATED transparent glass/water continuation budget (transDepth):
        // Passing through clear glass, stained glass, ice, or water NEVER burns the opaque GI bounce budget
        // and works 100% cleanly even when GI is disabled!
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

            // Hardware RT Core Any-Hit Bypass: ALL secondary diffuse GI bounces (bounce >= 1) run with
            // gl_RayFlagsOpaqueEXT -> 100% fixed-function RT Core BVH/triangle traversal with ZERO SM context switches
            // through forest leaves/grass! Primary (bounce == 0) keeps exact pixel-accurate cutout Any-Hit.
            uint rayFlags = (bounce >= 1u) ? gl_RayFlagsOpaqueEXT : gl_RayFlagsNoneEXT;
            float tMin = (bounce == 0u && transDepth == 0u) ? push.rayMinDist : 0.006;

            // Faz 2 Hybrid Meshlet Primary G-Buffer Fast-Path:
            // Keep accelerated hardware raster primary visibility active even when RGSS / FMCAA are enabled!
            bool usedHybridPrimaryHit = false;
            if (bounce == 0u && transDepth == 0u && s == 0u && isHybridMeshletGbufferActive()) {
                vec4 gPosValid = textureLod(gbufWorldPosValidSampler, unjitteredUV, 0.0);
                if (gPosValid.w > 0.5 && !any(isnan(gPosValid.xyz)) && !any(isinf(gPosValid.xyz))) {
                    vec3 gWorldPos = gPosValid.xyz;
                    float gDist = length(gWorldPos - sOrigin);
                    bool isDhRasterHit = (gPosValid.w > 1.5);
                    if (gDist > push.rayMinDist && gDist < push.rayMaxDist) {
                        // Foreground water/glass/entity check (mask 0x02 skips ALL static opaque terrain BLASes!):
                        // Translucent water/glass now binds HitGroup 4 (NULL Any-Hit!) -> 0 SM stalls over oceans!
                        // Beyond 72m or DH horizon, force gl_RayFlagsOpaqueEXT so distant entities skip Any-Hit too.
                        float fgMaxDist = min(gDist - 0.04, push.rayMaxDist);
                        if (fgMaxDist > 0.12) {
                            uint fgFlags = (isDhRasterHit || gDist > 72.0) ? gl_RayFlagsOpaqueEXT : rayFlags;
                            JZ_TRACE_RADIANCE_MASK(fgFlags, 0x02, sOrigin, tMin, sDir, fgMaxDist);
                        }
                        if (prd.hitKind == 0u) {
                            vec4 gAlbAo = textureLod(gbufAlbedoAoSampler, unjitteredUV, 0.0);
                            vec4 gNormR = textureLod(gbufNormalRoughSampler, unjitteredUV, 0.0);
                            vec4 gMotM  = textureLod(gbufMotionMetalSampler, unjitteredUV, 0.0);
                            vec3 gN = (dot(gNormR.xyz, gNormR.xyz) > 0.01) ? normalize(gNormR.xyz) : vec3(0.0, 1.0, 0.0);
                            if (dot(gN, sDir) > 0.0) gN = -gN;

                            float cutDist = getAdaptiveRtCutoffDist();
                            float blendW = getAdaptiveRasterBlendWidth();
                            bool useRasterShadingOnly = isDhRasterHit
                            || (isAdaptiveDistRasterEnabled() && gDist >= cutDist);
                            float rTransition = (!useRasterShadingOnly && isAdaptiveDistRasterEnabled())
                            ? smoothstep(cutDist - blendW, cutDist, gDist)
                            : (useRasterShadingOnly ? 1.0 : 0.0);

                            vec3 gAlb = clamp(gAlbAo.rgb, vec3(0.0), vec3(1.0));
                            float gAo = clamp(gAlbAo.a, 0.2, 1.0);
                            float gRough = clamp(gNormR.a, 0.045, 1.0);
                            float gMetal = clamp(gMotM.b, 0.0, 1.0);
                            // Unpack exact FP16-encoded (emissiveBit<<8 | blockLight4<<4 | skyLight4) from gMotM.a
                            uint gPackedLM = uint(max(0.0, floor(gMotM.a + 0.5)));
                            float gEmitM = ((gPackedLM & 256u) != 0u) ? 1.0 : 0.0;
                            float gBlockLight = float((gPackedLM >> 4u) & 15u) * (1.0 / 15.0);
                            float gSkyLight = isDhRasterHit ? 1.0 : (float(gPackedLM & 15u) * (1.0 / 15.0));

                            prd.hitKind = 1u;
                            prd.hitT = gDist;
                            prd.worldPos = gWorldPos;
                            prd.normal = toFp16Norm3(gN);
                            prd.geomNormal = toFp16Norm3(gN);
                            prd.albedo = toFp16Unit3(gAlb);
                            prd.ao = toFp16Unit(gAo);
                            prd.roughness = toFp16Unit(gRough);
                            prd.metallic = toFp16Unit(gMetal);
                            prd.emissiveMask = toFp16Unit(gEmitM);
                            prd.skyLight = toFp16Unit(gSkyLight);
                            prd.blockLight = toFp16Unit(max(gBlockLight, gEmitM));
                            prd.transKind = useRasterShadingOnly ? 11u : 0u;

                            // Direct Sun/Moon PBR + AAA Foliage Cuticle Roughness on Hybrid Meshlet G-Buffer!
                            // (Hybrid G-Buffer shades ALL solid chunks AND alpha-cutout leaves, saplings, grass, flowers & vines!)
                            bool gIsFoliage = !isDhRasterHit && (gMetal < 0.14) && (gEmitM < 0.1)
                            && (((gAlb.g >= gAlb.r * 0.94) && (gAlb.g >= gAlb.b * 1.02) && max(gAlb.r, max(gAlb.g, gAlb.b)) > 0.02)
                            || ((max(gAlb.r, max(gAlb.g, gAlb.b)) - min(gAlb.r, min(gAlb.g, gAlb.b))) > 0.28 * max(max(gAlb.r, max(gAlb.g, gAlb.b)), 0.01)));
                            if (gIsFoliage) {
                                gRough = clamp(min(gRough, 0.30), 0.14, 0.34);
                            }
                            vec3 gV = normalize(-sDir);
                            vec3 gDirect = vec3(0.0);
                            float gSavedSunVis = 0.0;
                            float sunElev = smoothstep(-0.06, 0.10, sunDirNorm.y);
                            if (!isNetherDimension() && !isEndDimension() && camera.sunDirection.w > 0.001 && sunElev > 0.001 && dot(gN, sunDirNorm) > 0.0) {
                                vec3 shTint = vec3(1.0);
                                float horizonVis = smoothstep(-0.08, 0.22, dot(gN, sunDirNorm));
                                float shVis;
                                if (useRasterShadingOnly) {
                                    shVis = horizonVis;
                                } else if (push.enableShadows != 0u) {
                                    bool inShadowBox = false;
                                    vec2 shBlue = spatioTemporalBlueNoise2D(uvec2(gl_LaunchIDEXT.xy), camera.screenDim.z, 19u);
                                    float smVis = sampleSunShadowMapPcf(gWorldPos, gN, gDist, shBlue, true, inShadowBox);
                                    float baseVis = inShadowBox
                                    ? smVis
                                    : ((gDist > 72.0) ? horizonVis : traceVolumetricVisibilityDist(gWorldPos + gN * 0.02, sunDirNorm, 48.0, true, shTint));
                                    shVis = mix(baseVis, horizonVis, rTransition);
                                } else {
                                    shVis = 1.0;
                                }
                                prd.sunVisibility = toFp16Unit(shVis);
                                gSavedSunVis = shVis;
                                if (shVis > 0.01) {
                                    float sunTw = exp(-jzSqr((sunDirNorm.y - 0.04) * (1.0 / 0.16)));
                                    vec3 sunCol = mix(vec3(3.35, 3.12, 2.75), vec3(3.55, 0.96, 0.28), clamp(sunTw * 1.15, 0.0, 1.0))
                                            * camera.sunDirection.w * sunElev * shTint;
                                    vec3 H = normalize(gV + sunDirNorm);
                                    float ndl = max(0.0, dot(gN, sunDirNorm));
                                    float ndv = max(0.01, dot(gN, gV));
                                    float ndh = max(0.0, dot(gN, H));
                                    float vdh = max(0.0, dot(gV, H));
                                    vec3 F0 = mix(vec3(0.04), gAlb, gMetal);
                                    vec3 F = F0 + (vec3(1.0) - F0) * jzPow5(1.0 - vdh);
                                    float a = gRough * gRough;
                                    float a2 = max(1e-5, a * a);
                                    float den = ndh * ndh * (a2 - 1.0) + 1.0;
                                    float D = a2 / (PI * den * den + 1e-6);
                                    float gV_t = ndl * sqrt((-ndv * a2 + ndv) * ndv + a2);
                                    float gL_t = ndv * sqrt((-ndl * a2 + ndl) * ndl + a2);
                                    float G = 0.5 / max(gV_t + gL_t, 1e-5);
                                    vec3 spec = D * F * G;
                                    vec3 diff = (vec3(1.0) - F) * 0.96 * (1.0 - gMetal) * (gAlb / PI);
                                    gDirect = (diff + spec) * ndl * sunCol * shVis * mix(0.84, 1.0, gAo);
                                    if (!useRasterShadingOnly) {
                                        primarySpecularAccum += spec * ndl * sunCol * shVis;
                                    }
                                }
                            } else if (!isNetherDimension() && !isEndDimension() && sunElev < 0.12) {
                                // Nighttime Direct Moonlight PBR with 1K..8K Hardware Meshlet Moon Shadow Map (0 RT rays!)
                                vec3 moonDir = -sunDirNorm;
                                float moonElev = smoothstep(-0.02, 0.14, moonDir.y);
                                float mNdl = dot(gN, moonDir);
                                if (moonElev > 0.01 && mNdl > 0.0) {
                                    vec3 mTint = vec3(1.0);
                                    float mHorVis = smoothstep(-0.08, 0.22, mNdl);
                                    float mVis;
                                    if (useRasterShadingOnly) {
                                        mVis = mHorVis;
                                    } else if (push.enableShadows != 0u) {
                                        bool inMoonBox = false;
                                        vec2 mBlue = spatioTemporalBlueNoise2D(uvec2(gl_LaunchIDEXT.xy), camera.screenDim.z, 23u);
                                        float smM = sampleCelestialShadowMapPcf(gWorldPos, gN, gDist, mBlue, true, true, inMoonBox);
                                        float baseM = inMoonBox
                                        ? smM
                                        : traceVolumetricVisibilityDist(gWorldPos + gN * 0.02, moonDir, 64.0, true, mTint);
                                        mVis = mix(baseM, mHorVis, rTransition);
                                    } else {
                                        mVis = 1.0;
                                    }
                                    if (mVis > 0.01) {
                                        vec3 moonCol = vec3(0.30, 0.40, 0.66) * moonElev * mTint;
                                        vec3 H = normalize(gV + moonDir);
                                        float ndv = max(0.01, dot(gN, gV));
                                        float ndh = max(0.0, dot(gN, H));
                                        float vdh = max(0.0, dot(gV, H));
                                        vec3 F0 = mix(vec3(0.04), gAlb, gMetal);
                                        vec3 F = F0 + (vec3(1.0) - F0) * jzPow5(1.0 - vdh);
                                        float a = gRough * gRough;
                                        float a2 = max(1e-5, a * a);
                                        float den = ndh * ndh * (a2 - 1.0) + 1.0;
                                        float D = a2 / (PI * den * den + 1e-6);
                                        float gV_t = mNdl * sqrt((-ndv * a2 + ndv) * ndv + a2);
                                        float gL_t = ndv * sqrt((-mNdl * a2 + mNdl) * mNdl + a2);
                                        float G = 0.5 / max(gV_t + gL_t, 1e-5);
                                        vec3 spec = D * F * G;
                                        vec3 diff = (vec3(1.0) - F) * 0.96 * (1.0 - gMetal) * (gAlb / PI);
                                        gDirect = (diff + spec) * mNdl * moonCol * mVis * mix(0.84, 1.0, gAo);
                                        if (!useRasterShadingOnly) {
                                            primarySpecularAccum += spec * mNdl * moonCol * mVis;
                                        }
                                    }
                                }
                            }
                            bool gEndDim = isEndDimension();
                            bool gNetherDim = isNetherDimension();
                            float gNightDim = mix(0.14, 1.0, smoothstep(-0.20, 0.22, sunDirNorm.y));
                            float gSkyVisTerm = gEndDim ? 0.85 : (gNetherDim ? 0.42 : (gSkyLight * gSkyLight * gNightDim));
                            float gEnvAmb = gEndDim ? 1.0 : (gNetherDim ? 0.65 : max(0.55, camera.skyHorizon.w));
                            vec3 skyEnv = sampleFastSkyIrradiance(gN, sunDirNorm, gEndDim);
                            float gAmbScale = (push.enableGI != 0u) ? mix(0.52, 0.92, rTransition) : 0.92;
                            vec3 brickIrr = queryIrradianceBrickCache(gWorldPos);
                            float gKd = max(0.04, 0.96 * (1.0 - gMetal));
                            vec3 gIbl = gAlb * gKd * (skyEnv * gEnvAmb * gAmbScale * gSkyVisTerm + brickIrr * 0.26) * gAo;

                            // Cave floor + Night Vision
                            float gNv = getNightVisionStrength();
                            vec3 gCaveFloor = gAlb * gKd * mix(vec3(0.004, 0.0045, 0.006), vec3(0.42, 0.45, 0.52), gNv) * mix(gAo, 1.0, gNv * 0.25);

                            // REAL Radial Inverse-Square Ray-Traced Colored Lighting & Stained Glass Spectral Transmission!
                            // Traces up to 4 nearest dynamic lights (beacon, sea lantern, torches, lava, etc.) through
                            // 07_shadow_alpha.rahit so purple/red/cyan stained glass projects REAL vivid colored light onto terrain!
                            vec3 gDynLight = vec3(0.0);
                            vec3 gFoliageDyn = vec3(0.0);
                            float gColoredCov = 0.0;
                            if (!useRasterShadingOnly && gDist < 72.0) {
                                int gRaysCast = 0;
                                for (int ci = 0; ci < 8; ++ci) {
                                    float cRad = camera.dynLightPosRad[ci].w;
                                    if (cRad <= 0.1) continue;
                                    vec3 toC = camera.dynLightPosRad[ci].xyz - gWorldPos;
                                    float d2C = dot(toC, toC);
                                    if (d2C >= cRad * cRad || d2C < 1e-4) continue;
                                    float distC = sqrt(d2C);
                                    vec3 Lc = toC / distC;
                                    float rawNdl = dot(gN, Lc);
                                    float ndlC = max(0.0, (rawNdl + 0.30) / 1.30);
                                    if (ndlC <= 0.002 && !gIsFoliage) continue;

                                    float cVis = 1.0;
                                    vec3 glassTint = vec3(1.0);
                                    if (push.enableShadows != 0u && gRaysCast < 4 && distC > 0.35) {
                                        // Non-opaque ray invokes 07_shadow_alpha.rahit -> Beer-Lambert stained-glass tint!
                                        cVis = traceVolumetricVisibilityDist(gWorldPos + gN * 0.035, Lc, max(0.15, distC - 0.55), false, glassTint);
                                        gRaysCast++;
                                    }
                                    float cSat = max(glassTint.r, max(glassTint.g, glassTint.b)) - min(glassTint.r, min(glassTint.g, glassTint.b));
                                    float effVis = (cSat > 0.10) ? max(cVis, 0.94) : cVis;
                                    if (effVis <= 0.01) continue;

                                    float normD = distC / cRad;
                                    float winC = max(0.0, 1.0 - normD * normD);
                                    float attC = (winC * winC) / (0.30 + d2C * 0.10);
                                    vec3 lCol = camera.dynLightColPow[ci].rgb * glassTint * (camera.dynLightColPow[ci].w * (cSat > 0.10 ? 2.25 : 1.15));
                                    gDynLight += gAlb * gKd * (1.0 / PI) * lCol * (attC * ndlC * effVis * mix(0.65, 1.0, gAo));
                                    if (ndlC > 0.002) {
                                        vec3 cH = normalize(gV + Lc);
                                        float cNdH = max(0.0, dot(gN, cH));
                                        float cA = gRough * gRough;
                                        float cA2 = max(1e-4, cA * cA);
                                        float cDen = cNdH * cNdH * (cA2 - 1.0) + 1.0;
                                        float cD = cA2 / (PI * cDen * cDen + 1e-5);
                                        vec3 cF0 = mix(vec3(0.04), gAlb, gMetal);
                                        gDynLight += cF0 * min(cD * 0.09, 2.5) * lCol * (attC * effVis * ndlC);
                                    }
                                    if (gIsFoliage) {
                                        gFoliageDyn += evaluateAaaFoliageLightTrans(gN, gV, Lc, gAlb, lCol * (attC * effVis), 0.72) * 0.78;
                                        gFoliageDyn += evaluateAaaFoliageCuticleSpec(gN, gV, Lc, gRough, lCol * (attC * effVis)) * 0.72;
                                    }
                                    gColoredCov = clamp(gColoredCov + attC * effVis * (cSat > 0.10 ? 1.85 : 1.05), 0.0, 1.0);
                                }
                                // Active explosion fireball radial terrain illumination
                                float fRad = camera.vklFireLightPosRad.w;
                                if (fRad > 0.5 && camera.vklFireLightColPow.w > 0.01) {
                                    vec3 toF = camera.vklFireLightPosRad.xyz - gWorldPos;
                                    float distSqF = dot(toF, toF);
                                    if (distSqF < fRad * fRad && distSqF > 1e-3) {
                                        float distF = sqrt(distSqF);
                                        float ndlF = max(0.0, (dot(gN, toF / distF) + 0.35) / 1.35);
                                        float normDF = distF / fRad;
                                        float winF = max(0.0, 1.0 - normDF * normDF);
                                        float attF = (winF * winF) / (0.75 + distSqF * 0.05);
                                        gDynLight += gAlb * gKd * (1.0 / PI) * camera.vklFireLightColPow.rgb
                                        * (camera.vklFireLightColPow.w * attF * ndlF * mix(0.65, 1.0, gAo));
                                    }
                                }
                            }

                            // Suppress Minecraft's ugly Manhattan diamond blockLight floodfill!
                            // Real inverse-square radial RT lights above own all nearby illumination.
                            float gYellowKeep = useRasterShadingOnly ? 0.65 : mix(0.26, 0.0, gColoredCov);
                            float gSmoothB = smoothstep(0.08, 1.0, gBlockLight);
                            vec3 gTorchCol = vec3(2.55, 1.48, 0.62);
                            vec3 gTorchDiff = gAlb * gKd * gTorchCol * (gSmoothB * gSmoothB * gYellowKeep) * gAo;
                            vec3 gTorchSpec = vec3(0.0);
                            if (gBlockLight > 0.04 && gYellowKeep > 0.01) {
                                vec3 tL = normalize(gV + gN * 0.55);
                                vec3 tH = normalize(gV + tL);
                                float tNdH = max(0.0, dot(gN, tH));
                                float tA = gRough * gRough;
                                float tA2 = max(1e-4, tA * tA);
                                float tDen = tNdH * tNdH * (tA2 - 1.0) + 1.0;
                                float tD = tA2 / (PI * tDen * tDen + 1e-5);
                                vec3 tF0 = mix(vec3(0.04), gAlb, gMetal);
                                float tFs = (1.0 / (tA2 + 1.0)) * clamp((1.0 - gRough) * 0.85 + gMetal, 0.04, 1.0);
                                gTorchSpec = tF0 * (tD * 0.070 * tFs) * gTorchCol * (gSmoothB * gSmoothB * gYellowKeep) * mix(0.55, 1.0, gAo);
                            }
                            vec3 gTorchLight = gTorchDiff + gTorchSpec + min(gDynLight, vec3(28.0));

                            // Dynamic Held-Item Light (Main-Hand & Off-Hand Torch/Lantern/Glowstone/Lava Bucket!)
                            vec3 gHeldLight = evaluateHeldItemLight(gWorldPos, gN, gV, gAlb, gRough, gMetal, gAo);

                            // AAA Thin-Walled Foliage BSDF on Hybrid Meshlet G-Buffer (tree leaves, saplings, grass, flowers, vines!)
                            vec3 gFoliageSss = vec3(0.0);
                            if (gIsFoliage) {
                                gFoliageSss += evaluateAaaFoliageSkyCanopy(
                                    gN, gV, gAlb, camera.skyZenith.rgb, camera.skyHorizon.rgb,
                                    gSkyLight, gEnvAmb * max(0.28, gNightDim), gRough);
                                if (!gNetherDim && !gEndDim && sunElev > 0.01) {
                                    float gSunTw = exp(-jzSqr((sunDirNorm.y - 0.04) * (1.0 / 0.16)));
                                    vec3 sssSun = mix(vec3(3.20, 2.98, 2.55), vec3(3.55, 1.08, 0.30), clamp(gSunTw * 1.15, 0.0, 1.0))
                                    * camera.sunDirection.w * sunElev;
                                    gFoliageSss += evaluateAaaFoliageLightTrans(gN, gV, sunDirNorm, gAlb, sssSun * max(gSavedSunVis, gSkyLight * 0.28), 0.82) * 0.85;
                                    gFoliageSss += evaluateAaaFoliageCuticleSpec(gN, gV, sunDirNorm, gRough, sssSun * gSavedSunVis) * 0.78;
                                } else if (!gNetherDim && !gEndDim) {
                                    vec3 mDir = -sunDirNorm;
                                    float mElev = smoothstep(-0.02, 0.14, mDir.y);
                                    if (mElev > 0.01) {
                                        vec3 sssMoon = vec3(0.45, 0.58, 0.96) * mElev * max(gSkyLight * 0.80, 0.18);
                                        gFoliageSss += evaluateAaaFoliageLightTrans(gN, gV, mDir, gAlb, sssMoon, 0.70) * 0.82;
                                        gFoliageSss += evaluateAaaFoliageCuticleSpec(gN, gV, mDir, gRough, sssMoon) * 0.65;
                                    }
                                }
                                if (gBlockLight > 0.05 && gYellowKeep > 0.01) {
                                    vec3 tDir = normalize(vec3(0.0, 0.45, 0.0) - gV * 0.65);
                                    gFoliageSss += evaluateAaaFoliageLightTrans(gN, gV, tDir, gAlb, gTorchCol * (gSmoothB * gSmoothB * gYellowKeep), 0.75) * 0.45;
                                }
                                gFoliageSss += min(gFoliageDyn, vec3(8.0));
                            }

                            vec3 gEmit = (gEmitM > 0.05) ? (gAlb * 2.4 * gEmitM) : vec3(0.0);

                            // Dual-Eye 3-Head Wither Lighthouse Spotlights (up to 12 eyes / 2 Withers!)
                            vec3 gWitherSpot = vec3(0.0);
                            if (camera.witherSpotPosRange[0].w > 0.0 && gDist < 88.0) {
                                const vec3 kSpotCol = vec3(0.5271, 0.5271, 0.5271);
                                const float kSpotOuter = 0.9426415;
                                float bestW = 0.0;
                                vec3 bestL = vec3(0.0, 1.0, 0.0);
                                float bestD = 0.0;
                                for (int wi = 0; wi < 12; ++wi) {
                                    vec4 pr = camera.witherSpotPosRange[wi];
                                    if (pr.w <= 0.0) continue;
                                    vec3 toL = pr.xyz - gWorldPos;
                                    float dSq = dot(toL, toL);
                                    if (dSq >= pr.w * pr.w || dSq < 0.0025) continue;
                                    float dL = sqrt(dSq);
                                    vec3 Ls = toL / dL;
                                    vec4 dc = camera.witherSpotDirCosIn[wi];
                                    float sc = dot(-Ls, normalize(dc.xyz));
                                    if (sc <= kSpotOuter) continue;
                                    float cone = clamp((sc - kSpotOuter) / max(1e-4, dc.w - kSpotOuter), 0.0, 1.0);
                                    cone = cone * cone * (3.0 - 2.0 * cone);
                                    float ndl = max(0.0, dot(gN, Ls));
                                    if (ndl <= 0.001) continue;
                                    float nD = dL / pr.w;
                                    float att = max(0.0, 1.0 - nD * nD);
                                    att = (att * att) / (0.18 + dSq * 0.028);
                                    float wS = ndl * cone * att;
                                    vec3 Hs = normalize(gV + Ls);
                                    float ndh = max(0.0, dot(gN, Hs));
                                    float a2s = max(1e-4, gRough * gRough * gRough * gRough);
                                    float dens = ndh * ndh * (a2s - 1.0) + 1.0;
                                    float Ds = a2s / (PI * dens * dens + 1e-5);
                                    vec3 F0s = mix(vec3(0.04), gAlb, gMetal);
                                    vec3 spS = F0s * min(Ds * 0.08, 2.5);
                                    vec3 dfS = gAlb * (1.0 - gMetal) * (1.0 / PI);
                                    gWitherSpot += (dfS + spS) * kSpotCol * (wS * 18.0 * mix(0.65, 1.0, gAo));
                                    if (wS > bestW) { bestW = wS; bestL = Ls; bestD = dL; }
                                }
                                if (bestW > 0.001 && !useRasterShadingOnly && push.enableShadows != 0u && bestD > 0.35) {
                                    vec3 sTint = vec3(1.0);
                                    float sVis = traceVolumetricVisibilityDist(gWorldPos + gN * 0.035, bestL, max(0.05, bestD - 0.25), true, sTint);
                                    gWitherSpot *= sTint * mix(0.12, 1.0, sVis);
                                }
                            }

                            prd.radiance = toFp16Hdr(gDirect + gWitherSpot + gIbl + gCaveFloor + gTorchLight + gHeldLight + gFoliageSss + gEmit);

                            usedHybridGbufMotion = true;
                            hybridGbufMotion = -gMotM.rg;
                            usedHybridPrimaryHit = true;
                        }
                    }
                }
            }
            if (!usedHybridPrimaryHit) {
                JZ_TRACE_RADIANCE(rayFlags, sOrigin, tMin, sDir, activeRayMax);
            }

            if (prd.hitKind == 0u) {
                vec3 sky = vec3(prd.radiance);
                if (bounce == 0u) {
                    if (!recordedPrimaryGbuf) {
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
                    sampleRad += sThroughput * sky;
                } else {
                    if (waterRefractActive) {
                        vec3 biomeAbsorb = (vec3(1.0) - clamp(waterBiomeColor, vec3(0.08), vec3(0.92))) * 0.32;
                        vec3 sigmaWater = (vec3(0.28, 0.095, 0.055) + biomeAbsorb) / getLiquidWaterClarity();
                        sky *= exp(-sigmaWater * 24.0);
                        waterRefractActive = false;
                    }
                    float maxSky = max(sky.r, max(sky.g, sky.b));
                    if (maxSky > 4.0) {
                        sky *= (4.0 / maxSky);
                    }
                    float skyBounceScale = (bounce == 1u) ? bounce1DirectScale : 1.0;
                    sampleRad += sThroughput * sky * skyBounceScale;
                }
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
                    // For translucent glass/water, keep neutral albedo & mirror roughness (<0.10) in G-Buffer so
                    // SVGF temporal demodulation & A-Trous spatial blur NEVER smear or distort the refracted world behind glass!
                    primaryAlbedo = (prd.hitKind == 2u) ? vec3(1.0) : vec3(prd.albedo);
                    primaryRoughness = (prd.hitKind == 2u) ? min(float(prd.roughness), 0.04) : float(prd.roughness);
                    primaryMetallic = (prd.hitKind == 2u) ? 0.0 : clamp(float(prd.metallic), 0.0, 1.0);
                    primaryHitWasTranslucent = (prd.hitKind == 2u);
                    primaryWorldPos = prd.worldPos;
                    primaryEmissiveMask = float(prd.emissiveMask);
                }
            }

            if (s == 0u && bounce == 0u && !recordedHwrtZ && prd.hitKind == 1u) {
                recordedHwrtZ = true;
                if (prd.transKind == 12u) {
                    primaryHitWasEntity = true;
                }
                vec4 clipZ = camera.currViewProj * vec4(prd.worldPos, 1.0);
                if (abs(clipZ.w) > 1e-5) {
                    hwrtDepthZ = clamp((clipZ.z / clipZ.w) * 0.5 + 0.5, 0.0, 1.0);
                }
            }

            // Underwater Beer-Lambert depth absorption & sunlit caustic shimmer on refracted seafloor hits
            vec3 hitRad = vec3(prd.radiance);
            vec3 hitAlbedo32 = vec3(prd.albedo);
            if (waterRefractActive) {
                float waterDepth = clamp(prd.hitT, 0.0, 64.0);
                vec3 biomeAbsorb = (vec3(1.0) - clamp(waterBiomeColor, vec3(0.08), vec3(0.92))) * 0.32;
                vec3 sigmaWater = (vec3(0.28, 0.095, 0.055) + biomeAbsorb) / getLiquidWaterClarity();
                vec3 beerTint = exp(-sigmaWater * waterDepth);

                float sunElev = smoothstep(-0.04, 0.12, sunDirNorm.y) * clamp(camera.sunDirection.w, 0.0, 1.2);
                float causticStr = getLiquidCausticsStrength();
                float causticGate = float(prd.sunVisibility) * sunElev * smoothstep(0.05, 0.40, waterSurfaceSkyLight) * causticStr;
                if (causticGate > 0.005) {
                    float caustic = evaluateWaterCaustics(prd.worldPos, sunDirNorm, waterDepth, camera.camPos.w);
                    float nDotS = max(0.0, dot(normalize(vec3(prd.normal)), sunDirNorm));
                    float sunTw = exp(-jzSqr((sunDirNorm.y - 0.04) * (1.0 / 0.16)));
                    vec3 sunCausticCol = mix(vec3(2.35, 2.25, 2.05), vec3(2.55, 0.85, 0.30), clamp(sunTw * 1.15, 0.0, 1.0));
                    hitRad += hitAlbedo32 * sunCausticCol * caustic * causticGate * nDotS * 1.15;
                }

                float dayWaterGlow = mix(0.05, 1.0, smoothstep(-0.18, 0.22, sunDirNorm.y));
                vec3 waterScatter = waterBiomeColor * vec3(0.06, 0.16, 0.22) * dayWaterGlow
                * smoothstep(0.05, 0.45, waterSurfaceSkyLight);
                sampleRad += sThroughput * waterScatter * (vec3(1.0) - beerTint);

                sThroughput *= beerTint;
                waterRefractActive = false;
            }

            vec3 contrib = sThroughput * hitRad;
            if (bounce >= 1u) {
                // Deposit 1st-bounce world-space indirect irradiance into 3D Toroidal Irradiance Brick Cache
                if (bounce == 1u && s == 0u && prd.hitKind == 1u) {
                    depositIrradianceBrickCache(prd.worldPos, hitRad);
                } else if (bounce >= 2u && prd.hitKind == 1u) {
                    // Multi-bounce tail acceleration: pull cached 3D irradiance on 2nd+ bounces!
                    vec3 cachedTail = queryIrradianceBrickCache(prd.worldPos);
                    contrib += sThroughput * hitAlbedo32 * (1.0 - float(prd.metallic)) * cachedTail * 0.25;
                }
                float giClamp = mix(5.0, 18.0, float(prd.emissiveMask));
                float cLum = Luminance(contrib);
                if (cLum > giClamp) {
                    contrib *= (giClamp / cLum);
                }
                if (bounce == 1u) {
                    contrib *= bounce1DirectScale;
                }
            }
            sampleRad += contrib;

            // Terminal raster-shaded hit (Distant Horizons rasterization OR beyond resolution-adaptive standard chunk cutoff):
            // Skip secondary GI bounces, RT specular reflection rays, and ReSTIR reservoir passes completely!
            if (prd.transKind == 11u) {
                break;
            }

            vec3 geomN = normalize(vec3(prd.geomNormal));
            vec3 shadingN = normalize(vec3(prd.normal));
            vec3 V = normalize(-sDir);
            if (dot(V, geomN) < 0.0) {
                geomN = -geomN;
            }
            if (dot(shadingN, geomN) < 0.0) {
                shadingN = geomN;
            }

            // =========================================================================
            // REAL TRANSPARENCY: GLASS, COLORED STAINED GLASS, ICE & WATER TRANSMISSION
            // Runs BEFORE the GI bounce termination check so glass is ALWAYS crystal
            // see-through (front + back faces + multi-pane) with colored refraction!
            // =========================================================================
            if (prd.hitKind == 2u && transDepth < maxTrans) {
                vec3 hitWorldPos = prd.worldPos;
                uint hitTransKind = prd.transKind;
                float hitSurfRough = float(prd.roughness);
                vec3 hitAlbedo = hitAlbedo32;
                float hitAlpha = float(prd.hitAlpha);
                vec3 hitWaterCol = vec3(prd.waterColor);
                float hitSkyLight = float(prd.skyLight);

                bool isWaterEnter = (hitTransKind == 1u);
                bool isWaterExit = (hitTransKind == 3u);
                bool isGlassEnter = (hitTransKind == 2u);
                bool isGlassExit = (hitTransKind == 5u);
                bool isDiamondEnter = (hitTransKind == 6u);
                bool isDiamondExit = (hitTransKind == 7u);
                bool isAnyDiamond = isDiamondEnter || isDiamondExit;

                float NdotV = clamp(dot(shadingN, V), 0.001, 1.0);
                float r0Glass = (glassIor - 1.0) / (glassIor + 1.0);
                const float diamondIor = 2.417;
                float r0Diamond = (diamondIor - 1.0) / (diamondIor + 1.0);
                float F0_scalar = (isWaterEnter || isWaterExit) ? 0.02
                        : (isAnyDiamond ? (r0Diamond * r0Diamond) : (r0Glass * r0Glass));
                float fresnelS = F0_scalar + (1.0 - F0_scalar) * jzPow5(1.0 - NdotV);

                // Analyze glass optical class from empirical KTX2 RGBA:
                //   - Clear glass:            alpha ~ 0.015 (<0.12), low saturation -> crystal transparent
                //   - Chromatic stained glass: sat >= 0.08 (red/blue/green/yellow/etc.) -> vivid colored transmission + tinted reflection
                //   - Achromatic tinted glass: alpha >= 0.12, sat < 0.08 (black/gray/white stained glass) -> smoked/frosted Beer-Lambert filter
                float maxC = max(hitAlbedo.r, max(hitAlbedo.g, hitAlbedo.b));
                float minC = min(hitAlbedo.r, min(hitAlbedo.g, hitAlbedo.b));
                float glassSat = (maxC > 1e-4) ? ((maxC - minC) / maxC) : 0.0;
                vec3 glassHue = clamp(hitAlbedo / max(maxC, 0.06), vec3(0.05), vec3(1.0));
                bool isColoredGlass = (isGlassEnter || isGlassExit) && (glassSat >= 0.08);
                bool isAchromaticGlass = (isGlassEnter || isGlassExit) && (!isColoredGlass) && (hitAlpha >= 0.12);
                // Any residual semi-opaque bezel edge below the 0.90 rchit opaque cutoff
                float frameOpacity = (isGlassEnter && !isColoredGlass && !isAchromaticGlass) ? smoothstep(0.72, 0.92, hitAlpha) : 0.0;

                // Physical Snell refraction:
                //   Water:   air->water 1/1.333, water->air 1.333
                //   Glass:   air->glass 1/ior (gentle thin-pane stabilization), glass->air ior
                //   Diamond: IOR 2.417 with RGB Cauchy dispersion across R(2.407), G(2.417), B(2.451)
                float effGlassIor = mix(1.0, glassIor, 0.35);
                vec3 diamondDispFilter = vec3(1.0);
                float activeDiamondIor = diamondIor;
                if (isAnyDiamond) {
                    uint dispChan = (uint(pixel.x) + uint(pixel.y) + s + frameIdx) % 3u;
                    if (dispChan == 0u) {
                        activeDiamondIor = 2.407;
                        diamondDispFilter = vec3(1.22, 0.88, 0.88);
                    } else if (dispChan == 1u) {
                        activeDiamondIor = 2.417;
                        diamondDispFilter = vec3(0.88, 1.22, 0.88);
                    } else {
                        activeDiamondIor = 2.451;
                        diamondDispFilter = vec3(0.88, 0.90, 1.25);
                    }
                }
                float eta = isWaterEnter ? (1.0 / 1.333)
                : (isWaterExit ? 1.333
                : (isDiamondEnter ? (1.0 / activeDiamondIor)
                : (isDiamondExit ? activeDiamondIor
                : (isGlassEnter ? (1.0 / effGlassIor) : effGlassIor))));

                bool isAnyGlass = isGlassEnter || isGlassExit;
                vec3 refracted = refract(sDir, shadingN, eta);
                bool rawTir = (dot(refracted, refracted) <= 0.001);
                bool totalInternalRefl = (!isAnyGlass) && rawTir;
                if (isAnyGlass) {
                    fresnelS = min(fresnelS, 0.82);
                }
                if (rawTir) {
                    if (isAnyGlass) {
                        refracted = sDir;
                    } else {
                        fresnelS = 1.0;
                        if (isAnyDiamond) {
                            refracted = reflect(sDir, shadingN);
                        }
                    }
                } else if (dot(refracted, geomN) > -0.01) {
                    vec3 safeRefr = refract(sDir, geomN, eta);
                    refracted = (dot(safeRefr, safeRefr) > 0.001) ? safeRefr : sDir;
                }

                // Trace crisp Fresnel specular reflection ray on primary front translucent hit (water, glass, or diamond!)
                bool tracedFrontRefl = false;
                if (bounce == 0u && transDepth == 0u && (isWaterEnter || isWaterExit || isGlassEnter || isAnyDiamond)) {
                    tracedFrontRefl = true;
                    vec2 sobol0 = OwenScrambledSobol(uvec2(pixel), s, frameIdx);
                    float reflRough = (isWaterEnter || isWaterExit)
                    ? clamp(hitSurfRough, 0.015, 0.06)
                    : clamp(hitSurfRough, 0.015, 0.08);
                    vec3 reflDir = SampleGGXVNDF(shadingN, V, reflRough, sobol0.x, sobol0.y);
                    if (dot(reflDir, geomN) <= 0.001) {
                        reflDir = reflect(sDir, geomN);
                    }
                    reflDir = normalize(reflDir);

                    initHitPayload(prd, hitWorldPos + reflDir * push.rayMaxDist, push.rayMaxDist, reflRough,
                        rngSeed ^ 0xA511E9B3u ^ (s * 0x85EBCA6Bu), 1u, 4u, vec3(1.0));

                    JZ_TRACE_RADIANCE(gl_RayFlagsNoneEXT,
                    hitWorldPos + geomN * 0.012, 0.008, reflDir, push.rayMaxDist);
if (s == 0u) {
    primarySpecHitDist = (prd.hitKind != 0u) ? prd.hitT : push.rayMaxDist;
}

                    vec3 reflRad = vec3(prd.radiance);
                    if (prd.hitKind != 0u && !isWaterExit) {
                        reflRad = applyVolumetricAerialPerspective(
                            reflRad, hitWorldPos, reflDir, prd.hitT, push.rayMaxDist,
                            sunDirNorm, float(prd.skyLight)
                        );
                    }
                    if (!isWaterExit && isOpenVklVolumeActive()
                        && (((uint(pixel.x) ^ uint(pixel.y) ^ frameIdx) & 1u) == 0u)) {
                        float rDist = min((prd.hitKind != 0u) ? prd.hitT : push.rayMaxDist, 64.0);
                        vec4 rVol = evaluateOpenVklSmokeDustFire(
                            hitWorldPos + geomN * 0.02, reflDir, rDist, sunDirNorm,
                            SpatiotemporalBlueNoise(uvec2(pixel), frameIdx + 13u), camera.camPos.w, 4);
                        reflRad = reflRad * rVol.a + rVol.rgb;
                    }
                    float rLum = Luminance(reflRad);
                    if (rLum > 42.0) {
                        reflRad *= (42.0 / rLum);
                    }
                    // Colored stained glass gives grazing reflection a vivid chromatic dielectric sheen!
                    vec3 reflTint = isColoredGlass ? mix(vec3(1.0), glassHue, 0.32)
                    : (isAchromaticGlass ? mix(vec3(0.85), clamp(hitAlbedo, vec3(0.25), vec3(1.0)), 0.35) : vec3(1.0));
                    sampleRad += sThroughput * fresnelS * reflTint * reflRad;
                }

                // True Total Internal Reflection (TIR): bounce internally instead of breaking to pure black!
                if (totalInternalRefl || fresnelS >= 0.995) {
                    if (tracedFrontRefl) {
                        break;
                    }
                    vec3 tirDir = reflect(sDir, shadingN);
                    if (dot(tirDir, geomN) <= 0.001) {
                        tirDir = reflect(sDir, geomN);
                    }
                    vec3 tirTint = isColoredGlass ? mix(vec3(1.0), glassHue, 0.22) : vec3(0.96);
                    sThroughput *= tirTint;
                    sOrigin = hitWorldPos + geomN * 0.008;
                    sDir = normalize(tirDir);
                    transDepth++;
                    continue;
                }
                if (frameOpacity >= 0.95) {
                    break;
                }

                if (isWaterEnter) {
                    waterRefractActive = true;
                    waterBiomeColor = hitWaterCol;
                    waterSurfaceSkyLight = hitSkyLight;
                    sThroughput *= (1.0 - fresnelS);
                } else if (isWaterExit) {
                    sThroughput *= (1.0 - fresnelS);
                } else if (isAnyDiamond) {
                    vec3 diamondTrans = mix(vec3(0.76, 0.96, 1.0), clamp(hitAlbedo, vec3(0.25), vec3(1.0)), 0.38);
                    sThroughput *= diamondTrans * diamondDispFilter * (1.0 - fresnelS * 0.55);
                } else if (isGlassEnter) {
                    // Entering glass: crystal clear, vivid colored stained glass, or smoked/frosted achromatic glass!
                    vec3 transFilter;
                    if (isColoredGlass) {
                        float tintAmt = clamp(0.62 + hitAlpha * 0.34, 0.62, 0.94);
                        transFilter = mix(vec3(1.0), glassHue, tintAmt) * mix(0.94, 0.78, clamp(hitAlpha * 0.5, 0.0, 1.0));
                    } else if (isAchromaticGlass) {
                        // Black/gray/white stained glass: Beer-Lambert smoked darkening or soft frosted white veil
                        float smokeAmt = clamp(0.45 + hitAlpha * 0.70, 0.45, 0.86);
                        vec3 targetTint = clamp(hitAlbedo, vec3(0.08), vec3(0.96));
                        transFilter = mix(vec3(1.0), targetTint, smokeAmt);
                        // Subtle frosted milky scatter for light-colored white/light-gray stained glass
                        float milky = smoothstep(0.55, 0.90, maxC) * clamp(hitAlpha * 0.32, 0.0, 0.22);
                        sampleRad += sThroughput * hitAlbedo * (milky * 0.35);
                    } else {
                        // Clear glass: ~96% transparent with subtle optical greenish-white glass clarity
                        transFilter = mix(vec3(0.96, 0.985, 0.975), hitAlbedo, frameOpacity * 0.5) * (1.0 - frameOpacity * 0.72);
                    }
                    sThroughput *= transFilter * (1.0 - fresnelS);
                } else {
                    // Exiting glass back-face: minimal second-surface Fresnel loss so double-faced glass blocks stay vivid & clear!
                    vec3 exitTint = isColoredGlass ? mix(vec3(1.0), glassHue, 0.14)
                    : (isAchromaticGlass ? mix(vec3(1.0), clamp(hitAlbedo, vec3(0.35), vec3(0.98)), 0.16) : vec3(0.98));
                    sThroughput *= exitTint * (1.0 - fresnelS * 0.35);
                }

                sOrigin = hitWorldPos - geomN * 0.008;
                sDir = normalize(refracted);
                transDepth++;
                continue;
            }

            if (push.enableGI == 0u || bounce >= maxB) {
                break;
            }

            // Russian Roulette starting from bounce 1
            if (bounce >= 1u) {
                float maxT = max(sThroughput.r, max(sThroughput.g, sThroughput.b));
                float survivalProb = clamp(maxT, 0.15, 0.95);
                if (RandomFloat(rngSeed) > survivalProb) {
                    break;
                }
                sThroughput /= survivalProb;
            }

            // Exact Materialize / Unity BRDF1_Unity_PBS Fresnel split (dielectric F0=0.04, metallic F0=albedo)
            float NdotV_surf = max(0.08, dot(V, shadingN));
            float surfPercepRough = clamp(float(prd.roughness), 0.045, 1.0);
            float surfSmooth = 1.0 - surfPercepRough;
            float surfMetal = clamp(float(prd.metallic), 0.0, 1.0);
            vec3 surfAlbedo = hitAlbedo32;
            float surfAo = float(prd.ao);
            float surfBlockLight = float(prd.blockLight);
            float oneMinusRefl = 0.96 * (1.0 - surfMetal);
            vec3 F0 = mix(vec3(0.04), surfAlbedo, surfMetal);
            float grazingIbl = clamp(surfSmooth + (1.0 - oneMinusRefl), 0.0, 1.0);
            vec3 F_nv = mix(F0, vec3(grazingIbl), jzPow5(1.0 - NdotV_surf));
            float fresnelMax = max(F_nv.r, max(F_nv.g, F_nv.b));

            float rtSpecW = computeRtSpecBlend(surfPercepRough, surfMetal);
            bool tracedPrimaryDeterministicSpec = false;
            vec3 restirCandPos = vec3(0.0);
            vec3 restirCandCol = vec3(0.0);
            bool hasRestirCand = false;
// Deterministic GGX VNDF reflection ray on mirror/glossy surfaces (rough < 0.35):
// NEVER checkerboard-skip close-up entities/metals (<18m)! Beyond 18m, fill skipped parity pixels
// with matched analytical Skybox Specular IBL so rough metals (Iron Golem!) NEVER form a 1x1 checkerboard!
bool doCheckerSpec = (surfPercepRough <= 0.14) || (sPrimaryHitT < 18.0) || (surfMetal > 0.25)
            || (((uint(pixel.x) ^ uint(pixel.y) ^ (frameIdx + 1u)) & 1u) == 0u);
if (rtSpecReflOn && !doCheckerSpec && bounce == 0u && prd.hitKind == 1u && surfPercepRough < 0.35 && rtSpecW > 0.15) {
    float spNight = mix(0.14, 1.0, smoothstep(-0.20, 0.22, sunDirNorm.y));
    float spSkyVis = isEndDimension() ? 0.85 : (isNetherDimension() ? 0.40 : (float(prd.skyLight) * float(prd.skyLight) * spNight));
    vec3 matchedSpecIbl = evaluateSkyboxIBL(shadingN, V, sunDirNorm, surfAlbedo, surfPercepRough, surfMetal, rtSpecW, surfAo)
    * max(0.45, camera.skyHorizon.w) * spSkyVis;
    sampleRad += sThroughput * matchedSpecIbl;
    if (s == 0u) {
        primarySpecularAccum += sThroughput * matchedSpecIbl;
    }
    tracedPrimaryDeterministicSpec = true;
}
            if (rtSpecReflOn && doCheckerSpec && bounce == 0u && prd.hitKind == 1u && surfPercepRough < 0.35 && rtSpecW > 0.15) {
                vec3 savedHitPos = prd.worldPos;
                vec3 savedAlbedo = surfAlbedo;
                float savedRough = surfPercepRough;
                float savedSmooth = surfSmooth;
                float savedMetal = surfMetal;
                float savedAo = surfAo;
                float savedBlockLight = surfBlockLight;
                vec3 rawSurfT = vec3(prd.waterColor);
                vec3 orthoSurfT = rawSurfT - shadingN * dot(rawSurfT, shadingN);
                if (dot(orthoSurfT, orthoSurfT) < 1e-4) {
                    vec3 altA = abs(shadingN.y) < 0.9 ? vec3(0.0, 1.0, 0.0) : vec3(1.0, 0.0, 0.0);
                    orthoSurfT = cross(altA, shadingN);
                }
                vec3 surfT = normalize(orthoSurfT);
                vec3 surfB = normalize(cross(shadingN, surfT));

                vec2 specSobol = OwenScrambledSobol(uvec2(pixel) + uvec2(53u, 97u), s, frameIdx);
                vec3 specDir = SampleGGXVNDF(shadingN, V, savedRough, specSobol.x, specSobol.y);
                if (dot(specDir, geomN) <= 0.001) {
                    specDir = reflect(sDir, geomN);
                }
                specDir = normalize(specDir);

                if (dot(specDir, geomN) > 0.001) {
                    vec3 H = normalize(V + specDir);
                    float VdotH = clamp(dot(V, H), 0.0, 1.0);
                    float NdotL_spec = max(0.05, dot(shadingN, specDir));
                    vec3 specF0 = mix(vec3(0.04), savedAlbedo, savedMetal);
                    float specGrazing = clamp(savedSmooth + (1.0 - 0.96 * (1.0 - savedMetal)), 0.0, 1.0);
                    vec3 F_vh = mix(specF0, vec3(specGrazing), jzPow5(1.0 - VdotH));
                    float alpha = savedRough * savedRough;
                    float a2 = alpha * alpha;
                    float surfRed = 1.0 / (a2 + 1.0);
                    float g1L = (2.0 * NdotL_spec) / max(1e-4, NdotL_spec + sqrt(a2 + (1.0 - a2) * NdotL_spec * NdotL_spec));
                    vec3 specWeight = F_vh * g1L * surfRed * savedAo * rtSpecW;

                    bool foundEmitFace = false;
                    vec3 foundEmitCenter = vec3(0.0);

                    if (max(specWeight.r, max(specWeight.g, specWeight.b)) > 0.008) {
                        float reflMaxDist = mix(min(push.rayMaxDist, 64.0), 16.0, clamp(savedRough * 2.5, 0.0, 1.0));
                        initHitPayload(prd, savedHitPos + specDir * reflMaxDist, reflMaxDist, savedRough,
                            rngSeed ^ 0x6C8E9CF5u ^ (s * 0x85EBCA6Bu), 1u, 4u, vec3(0.0));

                        uint specRayFlags = (savedRough >= 0.12) ? gl_RayFlagsOpaqueEXT : gl_RayFlagsNoneEXT;
                        JZ_TRACE_RADIANCE(specRayFlags,
                        savedHitPos + geomN * 0.012, 0.008, specDir, reflMaxDist);
if (s == 0u) {
    primarySpecHitDist = (prd.hitKind != 0u) ? prd.hitT : reflMaxDist;
}

                        vec3 specRad = vec3(prd.radiance);
                        if (prd.hitKind != 0u) {
                            specRad = applyVolumetricAerialPerspective(
                                specRad, savedHitPos, specDir, prd.hitT, reflMaxDist,
                                sunDirNorm, float(prd.skyLight)
                            );
                        }
                        if (savedRough < 0.14 && isOpenVklVolumeActive()
                            && (((uint(pixel.x) ^ uint(pixel.y) ^ frameIdx) & 1u) == 0u)) {
                            float sDist = min((prd.hitKind != 0u) ? prd.hitT : push.rayMaxDist, 64.0);
                            vec4 sVol = evaluateOpenVklSmokeDustFire(
                                savedHitPos + geomN * 0.02, specDir, sDist, sunDirNorm,
                                SpatiotemporalBlueNoise(uvec2(pixel), frameIdx + 29u), camera.camPos.w, 4);
                            specRad = specRad * sVol.a + sVol.rgb;
                        }
                        if (prd.hitKind != 0u) {
                            vec3 prdWater32 = vec3(prd.waterColor);
                            if (anisoMode > 0u && float(prd.emissiveMask) > 0.01 && max(prdWater32.r, max(prdWater32.g, prdWater32.b)) > 0.01) {
                                vec3 emitN = normalize(vec3(prd.geomNormal));
                                vec3 emitCenter = floor(prd.worldPos - emitN * 0.02) + vec3(0.5) + emitN * 0.5;
                                vec3 toEmit = emitCenter - savedHitPos;
                                float distEmit = max(0.35, length(toEmit));
                                vec3 L_emit = toEmit / distEmit;
                                float areaRad = clamp(0.45 / distEmit, 0.02, 0.28);
                                float distAtten = 1.0 / (1.0 + 0.055 * distEmit * distEmit);
                                vec3 anisoEmit = evaluateCrossAnisotropicGlareBRDF(
                                    shadingN, surfT, surfB, V, L_emit,
                                    savedAlbedo, savedRough, savedMetal, areaRad)
                                * prdWater32 * distAtten * 2.0;
                                sampleRad += sThroughput * anisoEmit;
                                foundEmitFace = true;
                                foundEmitCenter = emitCenter;
                                restirCandPos = emitCenter;
                                restirCandCol = prdWater32;
                                hasRestirCand = true;
                            }
                        }
                        // Relax specular luminance clamp on crisp metallic surfaces so sun/sky metallic peaks
                        // stay razor-sharp & ignite the FH5 screen-space starburst diffraction glare!
                        float sLum = Luminance(specRad);
                        float specPeakCap = mix(24.0, 96.0, savedMetal);
                        if (sLum > specPeakCap) {
                            specRad *= (specPeakCap / sLum);
                        }
                        vec3 specContrib = sThroughput * specWeight * specRad;
                        sampleRad += specContrib;
                        if (s == 0u) {
                            primarySpecularAccum += specContrib;
                        }
                    }

                    // 3D Anisotropic Microfacet Arm Probes for nearby emissive blocks:
// Smoothly clamped & restricted to true mirror/glossy surfaces (rough < 0.22) so rotating
// 4-frame probes NEVER strobe nearby matte/rough walls around torches/glowstone/lava!
                    float anisoScore = step(0.5, float(anisoMode))
                            * (1.0 - float(foundEmitFace))
                    * smoothstep(0.18, 0.30, savedBlockLight)
                    * smoothstep(0.76, 0.88, savedSmooth)
                    * (1.0 - smoothstep(6.0, 10.0, sPrimaryHitT));
                    if (anisoScore > 0.5) {
                        vec3 armAxes[4] = vec3[4](surfT, -surfT, surfB, -surfB);
                        float armTilt = mix(0.24, 0.14, savedRough);
                        int kStart = int((frameIdx + pixelIdx) & 3u);
                        int kEnd = kStart + 1;
                        float armGain = 0.65;
                        for (int k = kStart; k < kEnd; ++k) {
                            vec3 tiltedH = normalize(shadingN + armAxes[k] * armTilt);
                            vec3 probeDir = reflect(-V, tiltedH);
                            if (dot(probeDir, geomN) <= 0.02) {
                                continue;
                            }
                            initHitPayload(prd, savedHitPos + probeDir * 14.0, 14.0, savedRough,
                                rngSeed ^ (0x2F6E2B1u * uint(k + 1)), 1u, 4u, vec3(0.0));

                            vec3 probeOrigin = savedHitPos + geomN * 0.012;
                            if (!jzIsFiniteRay(probeOrigin, probeDir)) {
                                continue;
                            }
                            traceRayEXT(topLevelAS, gl_RayFlagsOpaqueEXT, 0xFF, 0, 2, 0,
                                probeOrigin, 0.01, probeDir, 14.0, 0);

                            vec3 armWater32 = vec3(prd.waterColor);
                            if (prd.hitKind != 0u && float(prd.emissiveMask) > 0.01
                                && max(armWater32.r, max(armWater32.g, armWater32.b)) > 0.01) {
                                vec3 emitN = normalize(vec3(prd.geomNormal));
                                vec3 emitCenter = (prd.transKind == 10u)
                                        ? (prd.worldPos + emitN * 0.03)
                                        : (floor(prd.worldPos - emitN * 0.02) + vec3(0.5) + emitN * 0.5);
                                if (!foundEmitFace || distance(emitCenter, foundEmitCenter) > 0.55) {
                                    vec3 toEmit = emitCenter - savedHitPos;
                                    float distEmit = max(0.35, length(toEmit));
                                    vec3 L_emit = toEmit / distEmit;
                                    float areaRad = clamp(0.45 / distEmit, 0.02, 0.28);
                                    float distAtten = 1.0 / (1.0 + 0.08 * distEmit * distEmit);
                                    vec3 anisoEmit = evaluateCrossAnisotropicGlareBRDF(
                                        shadingN, surfT, surfB, V, L_emit,
                                        savedAlbedo, savedRough, savedMetal, areaRad)
                                    * min(armWater32, vec3(6.0)) * distAtten * armGain;
                                    anisoEmit = min(anisoEmit, vec3(2.2));
                                    sampleRad += sThroughput * anisoEmit;
                                    foundEmitFace = true;
                                    foundEmitCenter = emitCenter;
                                    restirCandPos = emitCenter;
                                    restirCandCol = min(armWater32, vec3(8.0));
                                    hasRestirCand = true;
                                }
                            }
                        }
                    }

                    // Restore primary hit surface properties for subsequent diffuse GI bounce
                    prd.worldPos = savedHitPos;
                    prd.albedo = toFp16Unit3(savedAlbedo);
                    prd.roughness = toFp16Unit(savedRough);
                    prd.metallic = toFp16Unit(savedMetal);
                    prd.ao = toFp16Unit(savedAo);
                    prd.blockLight = toFp16Unit(savedBlockLight);
                    prd.hitKind = 1u;
                    tracedPrimaryDeterministicSpec = true;
                }
            }

            // ReSTIR DI Spatiotemporal Emissive Reservoir Resampling on primary surfaces (zero CPU light lists)
            vec3 rWinPos = vec3(0.0);
            vec3 rWinCol = vec3(0.0);
            float rWeightSum = 0.0;
            float rWinTarget = 0.0;
            float rM = 0.0;
            float rEffW = 0.0;
            if (s == 0u && bounce == 0u && prd.hitKind == 1u) {
                if (hasRestirCand) {
                    float pHat = evalRestirTargetPdf(prd.worldPos, shadingN, restirCandPos, restirCandCol);
                    if (pHat > 1e-4) {
                        rWinPos = restirCandPos;
                        rWinCol = restirCandCol;
                        rWeightSum = pHat;
                        rWinTarget = pHat;
                        rM = 1.0;
                    }
                }

                ivec2 maxPx = ivec2(size) - 1;
                vec4 rPrevClip = camera.prevViewProj * vec4(prd.worldPos, 1.0);
                ivec2 reprojPx = pixel;
                if (abs(rPrevClip.w) > 1e-5) {
                    vec2 rPrevUv = (rPrevClip.xy / rPrevClip.w) * 0.5 + 0.5;
                    reprojPx = clamp(ivec2(floor(rPrevUv * size)), ivec2(0), maxPx);
                }
                ivec2 taps[3] = ivec2[3](
                reprojPx,
                clamp(pixel + ivec2((int(frameIdx & 1u) * 2 - 1) * 3, 2), ivec2(0), maxPx),
                clamp(pixel + ivec2(2, (int((frameIdx >> 1u) & 1u) * 2 - 1) * 3), ivec2(0), maxPx)
                );
                for (int ti = 0; ti < 3; ti++) {
                    RestirReservoir nb = unpackReservoir(loadPrevRestirReservoir(taps[ti], frameIdx));
                    if (nb.W > 1e-4 && nb.M > 0.0) {
                        float pHat = evalRestirTargetPdf(prd.worldPos, shadingN, nb.lightPos, nb.lightColor);
                        float mCap = min(nb.M, (ti == 0) ? 6.0 : 2.0);
                        float wi = pHat * nb.W * mCap;
                        if (wi > 1e-5) {
                            rWeightSum += wi;
                            rM += mCap;
                            if (RandomFloat(rngSeed) * rWeightSum < wi) {
                                rWinPos = nb.lightPos;
                                rWinCol = nb.lightColor;
                                rWinTarget = pHat;
                            }
                        }
                    }
                }

                if (rWinTarget > 1e-4 && rM > 0.0) {
                    rEffW = clamp(rWeightSum / max(rWinTarget * rM, 1e-4), 0.0, 8.0);
                    vec3 toLight = rWinPos - prd.worldPos;
                    float distL = length(toLight);
                    vec3 L_res = toLight / max(distL, 1e-4);
                    // NPU-style branchless shadow-ray eligibility + temporal checkerboard (ReSTIR reservoir reuses history!)
                    bool doCheckerRestirSh = (((uint(pixel.x) ^ uint(pixel.y) ^ frameIdx) & 1u) == 0u);
                    float resScore = step(0.01, dot(geomN, L_res))
                    * step(0.15, distL) * (1.0 - step(12.0, distL))
                    * step(0.15, Luminance(rWinCol))
                    * step(0.08, rEffW);
                    if (resScore > 0.5) {
                        shadowPrd.visibility = float16_t(0.0);
                        shadowPrd.shadowColorTint = f16vec3(1.0);
                        vec3 rShOrigin = prd.worldPos + geomN * 0.015;
                        if (jzIsFiniteRay(rShOrigin, L_res) && distL > 0.08) {
                            traceRayEXT(topLevelAS,
                                gl_RayFlagsSkipClosestHitShaderEXT | gl_RayFlagsTerminateOnFirstHitEXT | gl_RayFlagsOpaqueEXT,
                                0xFF, 1, 2, 1,
                                rShOrigin, 0.004, L_res, distL - 0.06, 1);
                        } else {
                            shadowPrd.visibility = float16_t(1.0);
                        }
                        float vis = float(shadowPrd.visibility);
                        if (vis > 0.02) {
                            float ndl = max(0.0, dot(shadingN, L_res));
                            vec3 directDiff = surfAlbedo * oneMinusRefl * min(rWinCol, vec3(8.0)) * (ndl / max(0.55, distL * distL));
                            vec3 rContrib = sThroughput * directDiff * min(rEffW, 2.5) * vis * vec3(shadowPrd.shadowColorTint) * 0.24;
                            sampleRad += min(rContrib, vec3(4.5));
                        } else {
                            rEffW = 0.0;
                            rWeightSum = 0.0;
                        }
                    }
                    storeCurrRestirReservoir(pixel, frameIdx, packReservoir(rWinPos, rWinCol, rEffW, min(rM, 8.0)));
                } else {
                    storeCurrRestirReservoir(pixel, frameIdx, uvec4(0u));
                }
            }

            // Fresnel specular vs diffuse GI bounce split matching Materialize BRDF1_Unity_PBS
            // 0.12 probability floor prevents 50x inverse-PDF grazing fireflies on rough dielectrics;
            // high-metalness conductors have near-zero diffuse (1 - surfMetal -> 0), so route up to 100%
            // of metallic rays into the GGX specular lobe to eliminate blue-noise halftone black holes!
            bool allowStochasticSpec = (!tracedPrimaryDeterministicSpec) && (fresnelMax > 0.04) && (surfSmooth > 0.28 || surfMetal > 0.15);
            float metalSpecBias = smoothstep(0.45, 0.85, surfMetal);
            float specChance = allowStochasticSpec
            ? mix(clamp(fresnelMax, 0.12, 0.92), 1.0, metalSpecBias)
            : 0.0;

            float uBranch;
            float u1;
            float u2;
            if (bounce == 0u) {
                vec2 sobol = OwenScrambledSobol(uvec2(pixel), s, frameIdx);
                uBranch = SpatiotemporalBlueNoise(uvec2(pixel), frameIdx + s * 29u);
                #ifndef JZ_ENABLE_SER
                // Non-SER GPUs (Ampere RTX 30, Turing, RDNA 2/3/4): 4x4 tile-coherent hemisphere stratification
                // keeps 16-32 warp threads traversing the SAME BVH branches & L1/L2 cache lines while rotating
                // cleanly every frame via Owen-scrambled Sobol + compact per-pixel blue-noise decorrelation!
                vec2 tileSobol = OwenScrambledSobol(uvec2(pixel) >> 2u, s, frameIdx);
                u1 = fract(tileSobol.x + (sobol.x - 0.5) * 0.24);
                u2 = fract(tileSobol.y + (sobol.y - 0.5) * 0.24);
                #else
                u1 = sobol.x;
                u2 = sobol.y;
                #endif
            } else {
                vec2 sobolB = OwenScrambledSobol(uvec2(pixel) + uvec2(bounce * 37u, bounce * 71u), s + bounce * 3u, frameIdx);
                uBranch = SpatiotemporalBlueNoise(uvec2(pixel) + uvec2(bounce * 17u, bounce * 43u), frameIdx + s * 29u + bounce * 11u);
                #ifndef JZ_ENABLE_SER
                vec2 tileSobolB = OwenScrambledSobol((uvec2(pixel) >> 2u) + uvec2(bounce * 13u, bounce * 29u), s + bounce * 3u, frameIdx);
                u1 = fract(tileSobolB.x + (sobolB.x - 0.5) * 0.24);
                u2 = fract(tileSobolB.y + (sobolB.y - 0.5) * 0.24);
                #else
                u1 = sobolB.x;
                u2 = sobolB.y;
                #endif
            }

            vec3 nextDir;
            if (uBranch < specChance) {
                float effRough = surfPercepRough;
                nextDir = SampleGGXVNDF(shadingN, V, effRough, u1, u2);
                float ndg = dot(nextDir, geomN);
                if (ndg <= 0.001) {
                    // Fold grazing/normal-mapped VNDF samples cleanly into the upper geometric hemisphere
                    // instead of aborting the path (prevents ~50% black holes on rough metallic surfaces!).
                    nextDir = normalize(nextDir - (2.0 * ndg) * geomN + geomN * 0.06);
                }
                vec3 H = normalize(V + nextDir);
                float VdotH = clamp(dot(V, H), 0.0, 1.0);
                float NdotL_spec = max(0.05, dot(shadingN, nextDir));
                vec3 F_vh = mix(F0, vec3(grazingIbl), jzPow5(1.0 - VdotH));
                float alpha = effRough * effRough;
                float a2 = alpha * alpha;
                float surfRed = 1.0 / (a2 + 1.0);
                float g1L = (2.0 * NdotL_spec) / max(1e-4, NdotL_spec + sqrt(a2 + (1.0 - a2) * NdotL_spec * NdotL_spec));
                vec3 specFactor = min((F_vh * g1L * surfRed) / specChance, vec3(3.5));
                sThroughput *= specFactor;
                sOrigin = prd.worldPos + geomN * 0.010;
            } else {
                vec3 kD = allowStochasticSpec ? ((1.0 - F_nv) / max(1e-3, 1.0 - specChance)) : (1.0 - F_nv);
                vec3 diffThroughput = surfAlbedo * kD * (1.0 - surfMetal) * surfAo;
                vec3 savedHitPosGi = prd.worldPos;
                float savedBlockL = surfBlockLight;

                bool doCheckerAntithetic = true; // Never alternate 0.5 vs 1.0 bounce scale on checkerboard near light sources!
                if (antitheticOn && doCheckerAntithetic && bounce == 0u && sPrimaryHitT < 10.0 && prd.hitKind == 1u && savedBlockL > 0.12 && max(diffThroughput.r, max(diffThroughput.g, diffThroughput.b)) > 0.01) {
                    vec3 probeDir = CosineWeightedHemisphere(shadingN, fract(u1 + 0.5), fract(u2 + 0.5));
                    if (dot(probeDir, geomN) > 0.001) {
                        float probeMaxDist = min(push.rayMaxDist, 20.0);
                        initHitPayload(prd, savedHitPosGi + probeDir * probeMaxDist, probeMaxDist, 1.0,
                            rngSeed ^ 0x3C6EF372u ^ (s * 0x85EBCA6Bu), 1u, 0u, vec3(1.0));

                        vec3 giOrigin = savedHitPosGi + geomN * 0.010;
                        if (jzIsFiniteRay(giOrigin, probeDir)) {
                            traceRayEXT(topLevelAS, gl_RayFlagsOpaqueEXT, 0xFF, 0, 2, 0,
                                giOrigin, 0.008, probeDir, probeMaxDist, 0);
                        } else {
                            prd.hitKind = 0u;
                        }

                        vec3 probeRad = vec3(prd.radiance);
                        vec3 probeWater32 = vec3(prd.waterColor);
                        float probeEmitM = float(prd.emissiveMask);
                        // ReSTIR GI: feed BOTH emissive hits AND bright indirect bounce hits (sunlit walls/floors)
                        // into the spatiotemporal ReSTIR reservoir so multi-bounce GI converges without extra rays!
                        bool isBrightIndirectGi = (prd.hitKind == 1u && Luminance(probeRad) > 0.35);
                        if (s == 0u && bounce == 0u && prd.hitKind != 0u
                            && ((probeEmitM > 0.05 && max(probeWater32.r, max(probeWater32.g, probeWater32.b)) > 0.02)
                            || isBrightIndirectGi)) {
                            vec3 emitN = normalize(vec3(prd.geomNormal));
                            vec3 candPos = (prd.transKind == 10u)
                                    ? (prd.worldPos + emitN * 0.03)
                            : ((probeEmitM > 0.05)
                                            ? (floor(prd.worldPos - emitN * 0.02) + vec3(0.5) + emitN * 0.5)
                                            : (prd.worldPos + emitN * 0.04));
                            vec3 candCol = (probeEmitM > 0.05) ? min(probeWater32, vec3(8.0)) : min(probeRad * 0.65, vec3(6.0));
                            float pProbe = evalRestirTargetPdf(savedHitPosGi, shadingN, candPos, candCol);
                            if (pProbe > 1e-4) {
                                rWeightSum += pProbe;
                                rM += 1.0;
                                if (RandomFloat(rngSeed) * rWeightSum < pProbe) {
                                    rWinPos = candPos;
                                    rWinCol = candCol;
                                    rWinTarget = pProbe;
                                }
                                float mergedW = (rWinTarget > 1e-4 && rM > 0.0)
                                ? clamp(rWeightSum / max(rWinTarget * rM, 1e-4), 0.0, 8.0)
                                : 0.0;
                                storeCurrRestirReservoir(pixel, frameIdx, packReservoir(rWinPos, rWinCol, mergedW, min(rM, 8.0)));
                            }
                        }
                        if (prd.hitKind == 0u) {
                            float maxP = max(probeRad.r, max(probeRad.g, probeRad.b));
                            if (maxP > 4.0) {
                                probeRad *= (4.0 / maxP);
                            }
                        }
                        vec3 pContrib = sThroughput * diffThroughput * probeRad;
                        float pCap = mix(4.5, 10.0, probeEmitM);
                        float pLum = Luminance(pContrib);
                        if (pLum > pCap) {
                            pContrib *= (pCap / pLum);
                        }
                        sampleRad += pContrib * 0.5;
                        bounce1DirectScale = 0.5;
                    }
                }

                // Temporal checkerboard 1-bounce diffuse GI beyond 16m (never skip close-up entities/mobs/tools
                // where high-frequency normals & motion defeat spatial blurring and expose 1x1 checkerboards!).
                bool doCheckerGiBounce = (sPrimaryHitT < 16.0) || (surfMetal > 0.20)
                || (((uint(pixel.x) ^ uint(pixel.y) ^ frameIdx) & 1u) == 0u);
                if (bounce == 0u && !doCheckerGiBounce) {
                    vec3 cachedGi = queryIrradianceBrickCache(savedHitPosGi);
                    float giNight = mix(0.14, 1.0, smoothstep(-0.20, 0.22, sunDirNorm.y));
                    float giSkyTerm = isEndDimension() ? 0.85 : (isNetherDimension() ? 0.40 : (float(prd.skyLight) * float(prd.skyLight) * giNight));
                    vec3 fallbackSky = sampleFastSkyIrradiance(shadingN, sunDirNorm, isEndDimension())
                    * max(0.50, camera.skyHorizon.w) * 0.72 * giSkyTerm;
                    vec3 approxGi = sThroughput * diffThroughput * (cachedGi * 0.75 + fallbackSky);
                    float agLum = Luminance(approxGi);
                    if (agLum > 5.0) {
                        approxGi *= (5.0 / agLum);
                    }
                    sampleRad += approxGi;
                    break;
                }

                nextDir = CosineWeightedHemisphere(shadingN, u1, u2);
                if (dot(nextDir, geomN) <= 0.001) {
                    nextDir = CosineWeightedHemisphere(geomN, RandomFloat(rngSeed), RandomFloat(rngSeed));
                }
                sThroughput *= diffThroughput;
                sOrigin = savedHitPosGi + geomN * 0.010;
            }

            sDir = normalize(nextDir);
            bounce++;
        }

        // Apply Volumetric Aerial Perspective, Height Fog & Subtle Mie Scattering on primary terrain/water hits
        if (sPrimaryHitT < push.rayMaxDist) {
            sampleRad = applyVolumetricAerialPerspective(
                sampleRad, rayOrigin, sPrimaryDir, sPrimaryHitT, push.rayMaxDist,
                sunDirNorm, sPrimarySkyLight
            );
            // Depth-occluded 3D cloud compositing in front of distant terrain & Distant Horizons alpine peaks!
            // Fast-exits in ~10 ALU ops when hit is closer than cloud deck tEnter (zero noise cost on nearby ground).
            if (sPrimaryHitT > 28.0 && getCloudType() != 2 && !isEndDimension() && !isNetherDimension()) {
                float cTw = exp(-jzSqr((sunDirNorm.y - 0.04) * (1.0 / 0.16)));
                float cDither = SpatiotemporalBlueNoise(uvec2(pixel), frameIdx + s * 17u + 3u);
                sampleRad = evaluateAtmosphereCloudsDepth(
                    rayOrigin, sPrimaryDir, sunDirNorm, sampleRad, cTw, true, false, cDither, sPrimaryHitT);
            }
        }

        radianceAccum += sampleRad;
    }

    // Real 3D Ray-Marched Volumetric Sun & Moon Crepuscular Light Shafts (dynamically controlled via CameraUBO!)
    float volJitter = SpatiotemporalBlueNoise(uvec2(pixel), frameIdx * 7u + 19u);
    vec3 unjitRayDir = normalize(unjitDir.xyz);
    vec3 volShafts = evaluateVolumetricCelestialShafts(
        rayOrigin, unjitRayDir, primaryHitT, primarySkyLightOut, sunDirNorm, volJitter, camera.camPos.w);
    vec3 witherBeams = evaluateWitherVolumetricBeams(
        rayOrigin, unjitRayDir, primaryHitT, volJitter);
    vec4 vklSmokeFire = isOpenVklVolumeActive()
    ? evaluateOpenVklSmokeDustFire(rayOrigin, unjitRayDir, primaryHitT, sunDirNorm, volJitter, camera.camPos.w, 8)
    : vec4(0.0, 0.0, 0.0, 1.0);
    vec3 weatherPrecip = evaluate3DPrecipitationAndLightning(
        rayOrigin, unjitRayDir, primaryHitT, primarySkyLightOut, sunDirNorm, camera.camPos.w);
    vec3 explosionShockFlash = evaluateExplosionShockwaveAndFlash(
        rayOrigin, unjitRayDir, primaryHitT, volJitter);

    vec3 baseRadiance = (radianceAccum / float(dynSamples)) * vklSmokeFire.a + vklSmokeFire.rgb + volShafts + witherBeams + weatherPrecip + explosionShockFlash;
    vec3 finalColor = baseRadiance * push.exposure;
    if (any(isnan(finalColor)) || any(isinf(finalColor))) {
        finalColor = vec3(0.0);
    } else {
        finalColor = clamp(finalColor, vec3(0.0), vec3(64.0));
    }

    // Reproject worldPos with unjittered prevViewProj to compute clean geometric motion vector (hardened against NaN/teleport)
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
    if (any(isnan(motion)) || any(isinf(motion))) {
        motion = vec2(0.0);
    } else {
        motion = clamp(motion, vec2(-1.0), vec2(1.0));
    }

    // NPU-style weighted Reactive Mask [0..0.62] for calm Dual-History GI & XeSS/DLSS:
    // Prevents raw 1-SPP noise from strobing onto water, glass, metals, and emissive edges!
    float motionMagPx = length(motion * size);
    float specLum = Luminance(primarySpecularAccum * push.exposure);
    float metallicPeakReact = smoothstep(0.45, 0.90, primaryMetallic) * smoothstep(1.2, 4.5, specLum);
    float reactiveScore = (primaryHitWasTranslucent ? 0.34 : 0.0)
            + primaryEmissiveMask * 0.28
            + metallicPeakReact * 0.26
            + clamp(motionMagPx * 0.024, 0.0, 0.38);
float reactiveMask = primaryHitWasEntity ? max(clamp(reactiveScore, 0.0, 0.92), 0.92) : clamp(reactiveScore, 0.0, 0.62);
    vec3 finalSpec = primarySpecularAccum * push.exposure;
    if (any(isnan(finalSpec)) || any(isinf(finalSpec))) {
        finalSpec = vec3(0.0);
    } else {
        finalSpec = clamp(finalSpec, vec3(0.0), vec3(64.0));
    }

imageStore(imgRadiance, pixel, vec4(finalColor, 1.0 + clamp(primaryEmissiveMask, 0.0, 1.0) * 8.0));
    imageStore(imgNormalDepth, pixel, vec4(primaryNormal, primaryHitT));
    imageStore(imgHwrtDepth, pixel, vec4(hwrtDepthZ, 0.0, 0.0, 0.0));
    imageStore(imgMotionVector, pixel, vec4(motion, 0.0, 0.0));
    // Encode albedo perceptually (sqrt) in R8G8B8A8_UNORM so dark block textures keep 10x shadow precision
    imageStore(imgAlbedoRoughness, pixel, vec4(sqrt(clamp(primaryAlbedo, vec3(0.0), vec3(1.0))), primaryRoughness));
    imageStore(imgReactiveMask, pixel, vec4(reactiveMask, 0.0, 0.0, 0.0));
    imageStore(imgCurrentSpecular, pixel, vec4(finalSpec, primaryMetallic));

// Dedicated Linear G-Buffer tags for NVIDIA Streamline DLSS Ray Reconstruction (sl::kBufferType*)
// Covers ALL primary hits: blocks (4/5 maps), items (4 maps), entities (3 maps), water, glass, DH & sky!
bool dlssIsSky = (primaryHitT >= push.rayMaxDist) || (dot(primaryNormal, primaryNormal) < 0.01);
vec3 dlssClampedAlb = clamp(primaryAlbedo, vec3(0.0), vec3(1.0));
vec3 dlssDiffAlb = dlssIsSky ? vec3(0.0) : (dlssClampedAlb * (1.0 - primaryMetallic));
vec3 dlssF0 = mix(vec3(0.04), dlssClampedAlb, primaryMetallic);
vec3 dlssSafeN = dlssIsSky ? vec3(0.0, 1.0, 0.0) : normalize(primaryNormal);
float dlssNoV = clamp(dot(dlssSafeN, -unjitRayDir), 0.0, 1.0);
float dlssRough = clamp(primaryRoughness, 0.0, 1.0);
float dlssR2 = dlssRough * dlssRough;
// NVIDIA EnvBRDFApprox2 (ProgrammingGuideDLSS_RR.md Section 4.2.1)
vec4 dlssC0 = vec4(-1.0, -0.0275, -0.572, 0.022);
vec4 dlssC1 = vec4(1.0, 0.0425, 1.04, -0.04);
vec4 dlssR = dlssR2 * dlssC0 + dlssC1;
float dlssA004 = min(dlssR.x * dlssR.x, exp2(-9.28 * dlssNoV)) * dlssR.x + dlssR.y;
vec2 dlssAB = vec2(-1.04, 1.04) * dlssA004 + dlssR.zw;
vec3 dlssSpecAlb = dlssIsSky ? vec3(0.0) : clamp(dlssF0 * dlssAB.x + dlssAB.y, vec3(0.0), vec3(1.0));
vec4 dlssNormRough = dlssIsSky ? vec4(0.0, 0.0, 0.0, 1.0) : vec4(dlssSafeN, dlssRough);
imageStore(imgDlssDiffuseAlbedo, pixel, vec4(dlssDiffAlb, 1.0));
imageStore(imgDlssSpecularAlbedo, pixel, vec4(dlssSpecAlb, 1.0));
imageStore(imgDlssNormalRoughness, pixel, dlssNormRough);
imageStore(imgDlssSpecHitDist, pixel, vec4(dlssIsSky ? 0.0 : clamp(primarySpecHitDist, 0.0, 16384.0), 0.0, 0.0, 0.0));
}
