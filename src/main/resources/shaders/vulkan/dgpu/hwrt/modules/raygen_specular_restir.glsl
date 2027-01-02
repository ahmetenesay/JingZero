// =============================================================================
// JingZero HWRT RayGen Module: Deterministic Specular, Aniso Glare & ReSTIR DI
// =============================================================================
// Scoped VGPR-isolated phase helpers for:
//   1. Deterministic Bounded-VNDF mirror & glossy reflections (RHGSBM exact
//      silver mirror G=255,B=255 & crisp dark dielectric G=255,B=0) + aniso probes
//   2. Spatiotemporal ReSTIR DI/GI reservoir resampling with stained-glass shadows
// =============================================================================

#ifndef JING_RAYGEN_SPECULAR_RESTIR_GLSL
#define JING_RAYGEN_SPECULAR_RESTIR_GLSL

bool evaluatePrimaryDeterministicSpec(
    ivec2 pixel,
    uint pixelIdx,
    uint s,
    uint frameIdx,
    uint anisoMode,
    float sPrimaryHitT,
    vec3 sunDirNorm,
    vec3 sDir,
    vec3 V,
    vec3 geomN,
    vec3 shadingN,
    float NdotV_surf,
    float rtSpecW,
    vec3 sThroughput,
    inout uint rngSeed,
    inout vec3 sampleRad,
    inout vec3 primarySpecularAccum,
    inout float primarySpecHitDist,
    out bool hasRestirCand,
    out vec3 restirCandPos,
    out vec3 restirCandCol) {

    hasRestirCand = false;
    restirCandPos = vec3(0.0);
    restirCandCol = vec3(0.0);

    vec3 savedHitPos = prd.worldPos;
    vec3 savedAlbedo = vec3(prd.albedo);
    float savedRough = clamp(float(prd.roughness), 0.012, 1.0);
    float savedSmooth = 1.0 - savedRough;
    float savedMetal = clamp(float(prd.metallic), 0.0, 1.0);
    float savedAo = float(prd.ao);
    float savedBlockLight = float(prd.blockLight);

    vec3 rawSurfT = vec3(prd.waterColor);
    vec3 orthoSurfT = rawSurfT - shadingN * dot(rawSurfT, shadingN);
    if (dot(orthoSurfT, orthoSurfT) < 1e-4) {
        vec3 altA = abs(shadingN.y) < 0.9 ? vec3(0.0, 1.0, 0.0) : vec3(1.0, 0.0, 0.0);
        orthoSurfT = cross(altA, shadingN);
    }
    vec3 surfT = normalize(orthoSurfT);
    vec3 surfB = normalize(cross(shadingN, surfT));

    vec2 specSobol = OwenScrambledSobol(uvec2(pixel) + uvec2(53u, 97u), s, frameIdx);
    float vndfBoundW = 1.0;
    vec3 specDir = SampleGGXVNDFBounded(shadingN, V, savedRough, specSobol.x, specSobol.y, vndfBoundW);
    if (dot(specDir, geomN) <= 0.001) {
        specDir = reflect(sDir, geomN);
        vndfBoundW = 1.0;
    }
    specDir = normalize(specDir);

    if (dot(specDir, geomN) <= 0.001) {
        return false;
    }

    vec3 H = normalize(V + specDir);
    float VdotH = clamp(dot(V, H), 0.0, 1.0);
    vec3 specF0 = mix(vec3(0.04), savedAlbedo, savedMetal);
    vec3 F_vh = specF0 + (vec3(1.0) - specF0) * jzPow5(1.0 - VdotH);
    vec3 msComp = jzMultiScatterCompensation(specF0, savedRough, NdotV_surf);
    // Preserve crisp dark dielectric reflections on smooth non-metals (G=255, B=0) and full reflectivity on mirrors (G=255, B=255)
    float specAo = mix(savedAo, 1.0, (1.0 - savedRough) * mix(0.55, 0.85, savedMetal));
    vec3 specWeight = min(F_vh * vndfBoundW * msComp, vec3(1.25)) * specAo * rtSpecW;

    bool foundEmitFace = false;
    vec3 foundEmitCenter = vec3(0.0);

    if (max(specWeight.r, max(specWeight.g, specWeight.b)) > 0.004) {
        float reflMaxDist = mix(min(push.rayMaxDist, 160.0), 22.0, clamp(savedRough * 2.0, 0.0, 1.0));
        initHitPayload(prd, savedHitPos + specDir * reflMaxDist, reflMaxDist, savedRough,
            rngSeed ^ 0x6C8E9CF5u ^ (s * 0x85EBCA6Bu), 1u, 4u, vec3(0.0));

        uint specRayFlags = (savedRough >= 0.14) ? gl_RayFlagsOpaqueEXT : gl_RayFlagsNoneEXT;
        JZ_TRACE_RADIANCE(specRayFlags,
            jzOffsetRay(savedHitPos + geomN * 0.006, geomN), 0.004, specDir, reflMaxDist);
        if (s == 0u) {
            primarySpecHitDist = (prd.hitKind != 0u) ? prd.hitT : reflMaxDist;
        }

        vec3 specRad = vec3(prd.radiance);
        if (prd.hitKind != 0u) {
            specRad = applyVolumetricAerialPerspective(
                specRad, savedHitPos, specDir, prd.hitT, reflMaxDist,
                sunDirNorm, float(prd.skyLight));
        }
        if (savedRough < 0.16) {
            float sDist = (prd.hitKind != 0u) ? prd.hitT : reflMaxDist;
            if (isOpenVklVolumeActive()) {
                vec4 sVol = evaluateOpenVklSmokeDustFire(
                    savedHitPos + geomN * 0.02, specDir, min(sDist, 64.0), sunDirNorm,
                    SpatiotemporalBlueNoise(uvec2(pixel), frameIdx + 29u), camera.camPos.w, 4);
                specRad = specRad * sVol.a + sVol.rgb;
            }
            // Reflect active #96dbff Beacon sky-laser beams in smooth mirrors & polished dielectrics!
            specRad += evaluateBeaconLaserReflection(savedHitPos + geomN * 0.02, specDir, sDist, camera.camPos.w);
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

    float anisoScore = step(0.5, float(anisoMode))
    * (1.0 - float(foundEmitFace))
    * smoothstep(0.18, 0.30, savedBlockLight)
    * smoothstep(0.76, 0.88, savedSmooth)
    * (1.0 - smoothstep(6.0, 10.0, sPrimaryHitT));
    if (anisoScore > 0.5) {
        vec3 armAxes[4] = vec3[4](surfT, -surfT, surfB, -surfB);
        float armTilt = mix(0.24, 0.14, savedRough);
        int k = int((frameIdx + pixelIdx) & 3u);
        vec3 tiltedH = normalize(shadingN + armAxes[k] * armTilt);
        vec3 probeDir = reflect(-V, tiltedH);
        if (dot(probeDir, geomN) > 0.02) {
            initHitPayload(prd, savedHitPos + probeDir * 14.0, 14.0, savedRough,
                rngSeed ^ (0x2F6E2B1u * uint(k + 1)), 1u, 4u, vec3(0.0));
            vec3 probeOrigin = jzOffsetRay(savedHitPos + geomN * 0.008, geomN);
            if (jzIsFiniteRay(probeOrigin, probeDir)) {
                traceRayEXT(topLevelAS, gl_RayFlagsOpaqueEXT, 0xFF, 0, 2, 0,
                    probeOrigin, 0.006, probeDir, 14.0, 0);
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
                        * min(armWater32, vec3(6.0)) * distAtten * 0.65;
                        sampleRad += sThroughput * min(anisoEmit, vec3(2.2));
                        restirCandPos = emitCenter;
                        restirCandCol = min(armWater32, vec3(8.0));
                        hasRestirCand = true;
                    }
                }
            }
        }
    }

    // Restore primary hit surface properties cleanly for downstream ReSTIR & GI bounce
    prd.worldPos = savedHitPos;
    prd.albedo = toFp16Unit3(savedAlbedo);
    prd.roughness = toFp16Unit(savedRough);
    prd.metallic = toFp16Unit(savedMetal);
    prd.ao = toFp16Unit(savedAo);
    prd.blockLight = toFp16Unit(savedBlockLight);
    prd.hitKind = 1u;
    return true;
}

void evaluatePrimaryRestirDi(
    ivec2 pixel,
    vec2 size,
    uint frameIdx,
    vec3 surfPos,
    vec3 geomN,
    vec3 shadingN,
    vec3 surfAlbedo,
    float oneMinusRefl,
    vec3 sThroughput,
    bool hasRestirCand,
    vec3 restirCandPos,
    vec3 restirCandCol,
    inout uint rngSeed,
    inout vec3 sampleRad,
    out vec3 rWinPos,
    out vec3 rWinCol,
    out float rWeightSum,
    out float rWinTarget,
    out float rM) {

    rWinPos = vec3(0.0);
    rWinCol = vec3(0.0);
    rWeightSum = 0.0;
    rWinTarget = 0.0;
    rM = 0.0;

    if (hasRestirCand) {
        float pHat = evalRestirTargetPdf(surfPos, shadingN, restirCandPos, restirCandCol);
        if (pHat > 1e-4) {
            rWinPos = restirCandPos;
            rWinCol = restirCandCol;
            rWeightSum = pHat;
            rWinTarget = pHat;
            rM = 1.0;
        }
    }

    ivec2 maxPx = ivec2(size) - 1;
    vec4 rPrevClip = camera.prevViewProj * vec4(surfPos, 1.0);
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
            float pHat = evalRestirTargetPdf(surfPos, shadingN, nb.lightPos, nb.lightColor);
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
        float rEffW = clamp(rWeightSum / max(rWinTarget * rM, 1e-4), 0.0, 8.0);
        vec3 toLight = rWinPos - surfPos;
        float distL = length(toLight);
        vec3 L_res = toLight / max(distL, 1e-4);
        float resScore = step(0.01, dot(geomN, L_res))
        * step(0.15, distL) * (1.0 - step(12.0, distL))
        * step(0.15, Luminance(rWinCol))
        * step(0.08, rEffW);
        if (resScore > 0.5) {
            shadowPrd.visibility = float16_t(0.0);
            shadowPrd.shadowColorTint = f16vec3(1.0);
            vec3 rShOrigin = jzOffsetRay(surfPos + geomN * 0.008, geomN);
            float rLightHalf = 0.5 / max(abs(L_res.x), max(abs(L_res.y), abs(L_res.z)));
            float rTraceDist = distL - rLightHalf - 0.04;
            if (jzIsFiniteRay(rShOrigin, L_res) && rTraceDist > 0.02) {
                traceRayEXT(topLevelAS,
                    gl_RayFlagsSkipClosestHitShaderEXT,
                    0xFF, 1, 2, 1,
                    rShOrigin, 0.004, L_res, rTraceDist, 1);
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

#endif // JING_RAYGEN_SPECULAR_RESTIR_GLSL
