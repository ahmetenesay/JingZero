// =============================================================================
// JingZero HWRT RayGen Module: Hybrid Meshlet Primary G-Buffer Shading
// =============================================================================
// Isolated scoped function to bound peak VGPR register pressure across primary
// visibility, direct Sun/Moon + mask-0x02 stained-glass caustics, multi-scattering
// IBL, 16 radial colored lights, foliage chlorophyll SSS, and Wither spotlights.
// Included by primary_raygen_impl.glsl after JZ_TRACE_RADIANCE_MASK & helpers.
// =============================================================================

#ifndef JING_RAYGEN_HYBRID_GBUF_GLSL
#define JING_RAYGEN_HYBRID_GBUF_GLSL

bool evaluateHybridGbufPrimaryHit(
    vec2 unjitteredUV,
    vec3 sOrigin,
    vec3 sDir,
    uint rayFlags,
    float tMin,
    vec3 sunDirNorm,
    bool rtSpecReflOn,
    inout vec3 primarySpecularAccum,
    out vec2 hybridGbufMotion) {
    hybridGbufMotion = vec2(0.0);
    vec4 gPosValid = textureLod(gbufWorldPosValidSampler, unjitteredUV, 0.0);
    if (gPosValid.w <= 0.5 || any(isnan(gPosValid.xyz)) || any(isinf(gPosValid.xyz))) {
        return false;
    }

    vec3 gWorldPos = gPosValid.xyz;
    float gDist = length(gWorldPos - sOrigin);
    if (gDist <= push.rayMinDist || gDist >= push.rayMaxDist) {
        return false;
    }

    bool isDhRasterHit = false;
    bool gFlagFoliage = false;
    bool gHasExactGeomN = false;
    vec3 gGeomN = vec3(0.0, 1.0, 0.0);
    jzDecodeGbufMeta(gPosValid.w, isDhRasterHit, gFlagFoliage, gHasExactGeomN, gGeomN);

    // Foreground water/glass/diamond/entity check (mask 0x02 skips ALL static opaque terrain BLASes!)
    // Always preserve non-opaque rayFlags so nearby foreground alpha-cutout entities & stained glass
    // render cleanly even when the opaque background behind them is Distant Horizons or >72m away!
    float fgMaxDist = min(gDist - 0.04, push.rayMaxDist);
    if (fgMaxDist > 0.12) {
        JZ_TRACE_RADIANCE_MASK(rayFlags, 0x02, sOrigin, tMin, sDir, fgMaxDist);
    }
    if (prd.hitKind != 0u) {
        return true; // Foreground translucent/diamond/entity ray already populated prd
    }

    vec4 gAlbAo = textureLod(gbufAlbedoAoSampler, unjitteredUV, 0.0);
    vec4 gNormR = textureLod(gbufNormalRoughSampler, unjitteredUV, 0.0);
    vec4 gMotM = textureLod(gbufMotionMetalSampler, unjitteredUV, 0.0);
    vec3 gV = normalize(-sDir);
    vec3 rawGbufN = (dot(gNormR.xyz, gNormR.xyz) > 0.01) ? normalize(gNormR.xyz) : vec3(0.0, 1.0, 0.0);
    if (!gHasExactGeomN) {
        gGeomN = (dot(rawGbufN, gV) < 0.0) ? -rawGbufN : rawGbufN;
    } else if (dot(gGeomN, gV) < 0.0 && gFlagFoliage) {
        gGeomN = -gGeomN;
    }
    // Reflection-safe shading normal (Cycles/Falcor): NEVER flips normal-mapped floors/walls underground!
    vec3 gN = jzEnsureValidShadingNormal(gGeomN, rawGbufN, gV);

    float cutDist = getAdaptiveRtCutoffDist();
    float blendW = getAdaptiveRasterBlendWidth();
    bool useRasterShadingOnly = isDhRasterHit
    || (isAdaptiveDistRasterEnabled() && gDist >= cutDist);
    float rTransition = (!useRasterShadingOnly && isAdaptiveDistRasterEnabled())
    ? smoothstep(cutDist - blendW, cutDist, gDist)
    : (useRasterShadingOnly ? 1.0 : 0.0);

    vec3 gAlb = clamp(gAlbAo.rgb, vec3(0.0), vec3(1.0));
    float gAo = clamp(gAlbAo.a, 0.2, 1.0);
    float gRough = clamp(gNormR.a, 0.012, 1.0);
    float gMetal = clamp(gMotM.b, 0.0, 1.0);
    uint gPackedLM = uint(max(0.0, floor(gMotM.a + 0.5)));
    float gEmitM = ((gPackedLM & 256u) != 0u) ? 1.0 : 0.0;
    float gBlockLight = float((gPackedLM >> 4u) & 15u) * (1.0 / 15.0);
    float gSkyLight = isDhRasterHit ? 1.0 : (float(gPackedLM & 15u) * (1.0 / 15.0));

    // Calibrate botanical foliage waxy cuticle roughness BEFORE storing prd.roughness!
    bool gIsFoliage = !isDhRasterHit && (gMetal < 0.14) && (gEmitM < 0.1) && gFlagFoliage;
    if (gIsFoliage) {
        gRough = clamp(min(gRough, 0.28), 0.16, 0.32);
    }

    prd.hitKind = 1u;
    prd.hitT = gDist;
    prd.worldPos = gWorldPos;
    prd.normal = toFp16Norm3(gN);
    prd.geomNormal = toFp16Norm3(gGeomN);
    prd.albedo = toFp16Unit3(gAlb);
    prd.ao = toFp16Unit(gAo);
    prd.roughness = toFp16Unit(gRough);
    prd.metallic = toFp16Unit(gMetal);
    prd.emissiveMask = toFp16Unit(gEmitM);
    prd.skyLight = toFp16Unit(gSkyLight);
    prd.blockLight = toFp16Unit(max(gBlockLight, gEmitM));
    prd.transKind = useRasterShadingOnly ? 11u : 0u;

    vec3 gShadowOrig = jzOffsetRay(gWorldPos + gGeomN * 0.010, gGeomN);
    vec3 gDirect = vec3(0.0);
    float gSavedSunVis = 0.0;
    float sunElev = smoothstep(-0.06, 0.10, sunDirNorm.y);
    bool gBackLitFoliage = gIsFoliage && (dot(gGeomN, sunDirNorm) <= 0.0);
    if (!isNetherDimension() && !isEndDimension() && camera.sunDirection.w > 0.001 && sunElev > 0.001
        && (dot(gN, sunDirNorm) > 0.0 || gBackLitFoliage)) {
        vec3 shTint = vec3(1.0);
        float horizonVis = gBackLitFoliage ? 1.0 : smoothstep(-0.08, 0.22, dot(gGeomN, sunDirNorm));
        float shVis;
        if (useRasterShadingOnly) {
            shVis = horizonVis;
        } else if (push.enableShadows != 0u) {
            bool inShadowBox = false;
            vec2 shBlue = spatioTemporalBlueNoise2D(uvec2(gl_LaunchIDEXT.xy), camera.screenDim.z, 19u);
            vec3 smProbeN = gBackLitFoliage ? -gGeomN : gGeomN;
            vec3 trOrig = gBackLitFoliage ? jzOffsetRay(gWorldPos - gGeomN * 0.012, -gGeomN) : gShadowOrig;
            float smVis = sampleSunShadowMapPcf(gWorldPos, smProbeN, gDist, shBlue, true, inShadowBox);
            if (inShadowBox) {
                float baseVis = smVis;
                if (smVis > 0.01 && gDist < 56.0 && !gBackLitFoliage) {
                    vec3 trTint = vec3(1.0);
                    float trVis = traceTranslucentShadowMask02(trOrig, sunDirNorm, 48.0, trTint);
                    shTint *= trTint;
                    baseVis *= trVis;
                }
                shVis = mix(baseVis, horizonVis, rTransition);
            } else {
                float baseVis = (gDist > 72.0)
                ? horizonVis
                : traceColoredLightShadowRay(trOrig, sunDirNorm, 64.0, shTint);
                shVis = mix(baseVis, horizonVis, rTransition);
            }
        } else {
            shVis = 1.0;
        }
        prd.sunVisibility = toFp16Unit(shVis);
        gSavedSunVis = shVis;
        if (shVis > 0.01 && dot(gN, sunDirNorm) > 0.0) {
            float sunTw = exp(-jzSqr((sunDirNorm.y - 0.04) * (1.0 / 0.16)));
            vec3 sunCol = mix(vec3(3.35, 3.12, 2.75), vec3(3.55, 0.96, 0.28), clamp(sunTw * 1.15, 0.0, 1.0))
            * camera.sunDirection.w * sunElev * shTint;
            vec3 gDiff, gSpec;
            jzEvaluateDirectPBR(gN, gGeomN, gV, sunDirNorm, gAlb, gRough, gMetal, gDiff, gSpec);
            float specAo = mix(gAo, 1.0, (1.0 - gRough) * gMetal * 0.72);
            gDirect = (gDiff * mix(0.84, 1.0, gAo) + gSpec * specAo) * sunCol * shVis;
            if (!useRasterShadingOnly) {
                primarySpecularAccum += gSpec * specAo * sunCol * shVis;
            }
        }
    } else if (!isNetherDimension() && !isEndDimension() && sunElev < 0.12) {
        vec3 moonDir = -sunDirNorm;
        float moonElev = smoothstep(-0.02, 0.14, moonDir.y);
        float mNdl = dot(gN, moonDir);
        if (moonElev > 0.01 && mNdl > 0.0) {
            vec3 mTint = vec3(1.0);
            float mHorVis = smoothstep(-0.08, 0.22, dot(gGeomN, moonDir));
            float mVis;
            if (useRasterShadingOnly) {
                mVis = mHorVis;
            } else if (push.enableShadows != 0u) {
                bool inMoonBox = false;
                vec2 mBlue = spatioTemporalBlueNoise2D(uvec2(gl_LaunchIDEXT.xy), camera.screenDim.z, 23u);
                float smM = sampleCelestialShadowMapPcf(gWorldPos, gGeomN, gDist, mBlue, true, true, inMoonBox);
                if (inMoonBox) {
                    float baseM = smM;
                    if (smM > 0.01 && gDist < 56.0) {
                        vec3 mTrTint = vec3(1.0);
                        float mTrVis = traceTranslucentShadowMask02(gShadowOrig, moonDir, 48.0, mTrTint);
                        mTint *= mTrTint;
                        baseM *= mTrVis;
                    }
                    mVis = mix(baseM, mHorVis, rTransition);
                } else {
                    float baseM = traceColoredLightShadowRay(gShadowOrig, moonDir, 64.0, mTint);
                    mVis = mix(baseM, mHorVis, rTransition);
                }
            } else {
                mVis = 1.0;
            }
            if (mVis > 0.01) {
                vec3 moonCol = vec3(0.30, 0.40, 0.66) * moonElev * mTint;
                vec3 mDiff, mSpec;
                jzEvaluateDirectPBR(gN, gGeomN, gV, moonDir, gAlb, gRough, gMetal, mDiff, mSpec);
                float specAo = mix(gAo, 1.0, (1.0 - gRough) * gMetal * 0.72);
                gDirect = (mDiff * mix(0.84, 1.0, gAo) + mSpec * specAo) * moonCol * mVis;
                if (!useRasterShadingOnly) {
                    primarySpecularAccum += mSpec * specAo * moonCol * mVis;
                }
            }
        }
    }

    bool gEndDim = isEndDimension();
    bool gNetherDim = isNetherDimension();
    float gNightDim = mix(0.14, 1.0, smoothstep(-0.20, 0.22, sunDirNorm.y));
    float gSkyVisTerm = gEndDim ? 0.85 : (gNetherDim ? 0.42 : (gSkyLight * gSkyLight * gNightDim));
    float gEnvAmb = gEndDim ? 1.0 : (gNetherDim ? 0.65 : max(0.55, camera.skyHorizon.w));
    float gAmbScale = (push.enableGI != 0u) ? mix(0.52, 0.92, rTransition) : 0.92;
    vec3 brickIrr = queryIrradianceBrickCache(gWorldPos);
    float gKd = max(0.04, 0.96 * (1.0 - gMetal));
    float gRtSpecBlend = computeRtSpecBlend(gRough, gMetal);
    float gMinRoughMetalIbl = gMetal * smoothstep(0.18, 0.55, gRough) * 0.85;
    float gSpecIblW = (push.enableGI != 0u && rtSpecReflOn && !useRasterShadingOnly)
    ? max(1.0 - gRtSpecBlend, gMinRoughMetalIbl)
    : 1.0;
    vec3 gIbl = evaluateSkyboxIBL(gN, gGeomN, gV, sunDirNorm, gAlb, gRough, gMetal, gSpecIblW, gAo)
    * (gEnvAmb * gAmbScale * gSkyVisTerm)
    + gAlb * gKd * brickIrr * (0.26 * gAo);

    float gNv = getNightVisionStrength();
    vec3 gCaveFloor = gAlb * gKd * mix(vec3(0.004, 0.0045, 0.006), vec3(0.42, 0.45, 0.52), gNv) * mix(gAo, 1.0, gNv * 0.25);

    // 16 Radial Inverse-Square Ray-Traced Colored Lights + Stained-Glass Beer-Lambert Transmission
    // Selects up to 8 closest in-range emitters relative to gWorldPos and traces shadow rays for ALL selected
    // emitters (zero unshadowed white light leak through stained glass or walls!).
    vec3 gDynLight = vec3(0.0);
    vec3 gFoliageDyn = vec3(0.0);
    float gColoredCov = 0.0;
    bool gAnyDynInRange = false;
    if (!useRasterShadingOnly && gDist < 76.0) {
        int gTopIdx[8] = int[8](-1, -1, -1, -1, -1, -1, -1, -1);
        float gTopD2[8] = float[8](1e9, 1e9, 1e9, 1e9, 1e9, 1e9, 1e9, 1e9);
        int gTopCount = 0;
        for (int ci = 0; ci < 16; ++ci) {
            float cRad = camera.dynLightPosRad[ci].w;
            if (cRad <= 0.1) continue;
            vec3 toC = camera.dynLightPosRad[ci].xyz - gWorldPos;
            float d2C = dot(toC, toC);
            if (d2C >= cRad * cRad || d2C < 1e-4) continue;
            gAnyDynInRange = true;
            if (gTopCount < 8) {
                gTopIdx[gTopCount] = ci;
                gTopD2[gTopCount] = d2C;
                gTopCount++;
            } else {
                int worstSlot = 0;
                for (int k = 1; k < 8; ++k) {
                    if (gTopD2[k] > gTopD2[worstSlot]) worstSlot = k;
                }
                if (d2C < gTopD2[worstSlot]) {
                    gTopIdx[worstSlot] = ci;
                    gTopD2[worstSlot] = d2C;
                }
            }
        }
        for (int ti = 0; ti < gTopCount; ++ti) {
            int ci = gTopIdx[ti];
            float cRad = camera.dynLightPosRad[ci].w;
            vec3 lPos = camera.dynLightPosRad[ci].xyz;
            vec3 toC = lPos - gWorldPos;
            float d2C = gTopD2[ti];
            float distC = sqrt(d2C);
            vec3 Lc = toC / distC;
            float rawNdl = dot(gN, Lc);
            float geomNdl = dot(gGeomN, Lc);
            if (rawNdl <= 0.001 && geomNdl <= 0.001 && !gIsFoliage) continue;

            float cVis = 1.0;
            vec3 glassTint = vec3(1.0);
            if (push.enableShadows != 0u) {
                bool isCubeCentered = (abs(fract(lPos.y) - 0.5) < 0.05);
                float lightHalfExtent = isCubeCentered
                ? (0.5 / max(abs(Lc.x), max(abs(Lc.y), abs(Lc.z))))
                : 0.04;
                float traceLen = distC - lightHalfExtent - 0.03;
                if (traceLen > 0.015) {
                    vec3 cOrigin = (geomNdl >= 0.0) ? gShadowOrig : jzOffsetRay(gWorldPos - gGeomN * 0.012, -gGeomN);
                    cVis = traceColoredLightShadowRay(cOrigin, Lc, traceLen, glassTint);
                }
            }
            if (cVis <= 0.005) continue;

            float cMax = max(glassTint.r, max(glassTint.g, glassTint.b));
            float cMin = min(glassTint.r, min(glassTint.g, glassTint.b));
            float cSat = (cMax > 1e-4) ? ((cMax - cMin) / cMax) : 0.0;
            float normD = distC / cRad;
            float winC = max(0.0, 1.0 - normD * normD);
            float attC = (winC * winC) / (0.28 + d2C * 0.12);
            vec3 lCol = camera.dynLightColPow[ci].rgb * glassTint * (camera.dynLightColPow[ci].w * (cSat > 0.12 ? 2.15 : 1.25));
            vec3 cDiff, cSpec;
            jzEvaluateDirectPBR(gN, gGeomN, gV, Lc, gAlb, gRough, gMetal, cDiff, cSpec);
            gDynLight += (cDiff * mix(0.65, 1.0, gAo) + cSpec) * lCol * (attC * cVis);
            if (gIsFoliage) {
                gFoliageDyn += evaluateAaaFoliageLightTrans(gN, gV, Lc, gAlb, lCol * (attC * cVis), 0.70) * 0.88;
                gFoliageDyn += evaluateAaaFoliageCuticleSpec(gN, gV, Lc, gRough, lCol * (attC * cVis)) * 0.82;
            }
            gColoredCov = clamp(gColoredCov + attC * cVis * (cSat > 0.12 ? 2.2 : 1.35), 0.0, 1.0);
        }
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

    float gYellowKeep = useRasterShadingOnly ? 0.55 : (gAnyDynInRange ? 0.0 : mix(0.10, 0.0, gColoredCov));
    float gSmoothB = smoothstep(0.08, 1.0, gBlockLight);
    vec3 gTorchCol = vec3(2.55, 1.48, 0.62);
    vec3 gTorchLight = gAlb * gKd * gTorchCol * (gSmoothB * gSmoothB * gYellowKeep) * gAo + min(gDynLight, vec3(32.0));
    vec3 gHeldLight = evaluateHeldItemLight(gWorldPos, gN, gV, gAlb, gRough, gMetal, gAo);

    // Botanical Foliage SSS & Cuticle Specular
    vec3 gFoliageSss = vec3(0.0);
    if (gIsFoliage) {
        gFoliageSss += evaluateAaaFoliageSkyCanopy(
            gN, gV, gAlb, camera.skyZenith.rgb, camera.skyHorizon.rgb,
            gSkyLight, gEnvAmb * max(0.28, gNightDim), gRough);
        if (!gNetherDim && !gEndDim && sunElev > 0.01) {
            float gSunTw = exp(-jzSqr((sunDirNorm.y - 0.04) * (1.0 / 0.16)));
            vec3 sssSun = mix(vec3(3.20, 2.98, 2.55), vec3(3.55, 1.08, 0.30), clamp(gSunTw * 1.15, 0.0, 1.0))
            * camera.sunDirection.w * sunElev;
            float sssSunVis = max(gSavedSunVis, gSkyLight * 0.38);
            gFoliageSss += evaluateAaaFoliageLightTrans(gN, gV, sunDirNorm, gAlb, sssSun * sssSunVis, 0.72) * 1.15;
            gFoliageSss += evaluateAaaFoliageCuticleSpec(gN, gV, sunDirNorm, gRough, sssSun * gSavedSunVis) * 0.92;
        } else if (!gNetherDim && !gEndDim) {
            vec3 mDir = -sunDirNorm;
            float mElev = smoothstep(-0.02, 0.14, mDir.y);
            if (mElev > 0.01) {
                vec3 sssMoon = vec3(0.45, 0.58, 0.96) * mElev * max(gSkyLight * 0.80, 0.18);
                gFoliageSss += evaluateAaaFoliageLightTrans(gN, gV, mDir, gAlb, sssMoon, 0.70) * 0.92;
                gFoliageSss += evaluateAaaFoliageCuticleSpec(gN, gV, mDir, gRough, sssMoon) * 0.72;
            }
        }
        if (gBlockLight > 0.05 && gYellowKeep > 0.01) {
            vec3 tDir = normalize(vec3(0.0, 0.45, 0.0) - gV * 0.65);
            gFoliageSss += evaluateAaaFoliageLightTrans(gN, gV, tDir, gAlb, gTorchCol * (gSmoothB * gSmoothB * gYellowKeep), 0.75) * 0.45;
        }
        gFoliageSss += min(gFoliageDyn, vec3(10.0));
    }

    vec3 gEmit = (gEmitM > 0.05) ? (gAlb * 2.4 * gEmitM) : vec3(0.0);

    // Dual-Eye 3-Head Wither Lighthouse Spotlights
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
            float sVis = traceColoredLightShadowRay(gShadowOrig, bestL, max(0.05, bestD - 0.25), sTint);
            gWitherSpot *= sTint * mix(0.12, 1.0, sVis);
        }
    }

    prd.radiance = toFp16Hdr(gDirect + gWitherSpot + gIbl + gCaveFloor + gTorchLight + gHeldLight + gFoliageSss + gEmit);
    hybridGbufMotion = -gMotM.rg;
    return true;
}

#endif // JING_RAYGEN_HYBRID_GBUF_GLSL
