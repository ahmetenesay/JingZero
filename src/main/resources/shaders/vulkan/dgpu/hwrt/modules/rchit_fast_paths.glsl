// =============================================================================
// JingZero HWRT Closest-Hit Module: Fast Secondary Bounce & Distant Terminal Paths
// =============================================================================
// Scoped VGPR-isolated fast paths for:
//   - Path A: Secondary GI / Specular Bounce shading (0 extra RT shadow rays,
//     radial 16-light illumination with zero Manhattan diagonal blockLight wash)
//   - Path B: Distant Horizons & Adaptive Distant Terminal Shading (0 RT bounces)
// =============================================================================

#ifndef JING_RCHIT_FAST_PATHS_GLSL
#define JING_RCHIT_FAST_PATHS_GLSL

void evaluateFastSecondaryBounceHit(
    GeometryInstanceRecord rec,
    DecodedSurface16 surf16,
    PbrMaterialSample mat,
    vec3 worldPos,
    vec3 geomNormal,
    vec3 L,
    uint pbrFlags) {

    uint packedL = rec.materialInfo.z & 0xFFFFu;
    float bLight = surf16.blockLightNorm;
    float sLight = surf16.skyLightNorm;
    if (packedL != 0u) {
        bLight = max(bLight, float(packedL & 0xFFu) / 240.0);
        sLight = min(sLight, float((packedL >> 8u) & 0xFFu) / 240.0);
    }
    bool endD = isEndDimension();
    bool netherD = isNetherDimension();
    vec3 bounceRad = vec3(0.0);
    float sunElevF = smoothstep(-0.06, 0.10, L.y);
    if (!endD && !netherD && camera.sunDirection.w > 0.001 && sunElevF > 0.001 && dot(geomNormal, L) > 0.0) {
        float vis = 1.0;
        if (push.enableShadows != 0u) {
            bool inSm = false;
            float smVis = sampleSunShadowMapPcf(worldPos, geomNormal, gl_HitTEXT, vec2(0.25, 0.75), false, inSm);
            vis = inSm ? smVis : smoothstep(-0.08, 0.22, dot(geomNormal, L));
        }
        if (vis > 0.01) {
            float tw = exp(-jzSqr((L.y - 0.04) * (1.0 / 0.16)));
            vec3 sCol = mix(vec3(3.35, 3.12, 2.75), vec3(3.55, 0.96, 0.28), clamp(tw * 1.15, 0.0, 1.0))
            * camera.sunDirection.w * sunElevF;
            bounceRad += (mat.albedo / PI) * dot(geomNormal, L) * sCol * vis;
        }
    }
    float nightD = mix(0.12, 1.0, smoothstep(-0.20, 0.22, L.y));
    float skyTerm = endD ? 0.85 : (netherD ? 0.35 : (sLight * sLight * nightD));
    vec3 fastSky = sampleFastSkyIrradiance(geomNormal, L, endD);
    bounceRad += mat.albedo * fastSky * max(0.45, camera.skyHorizon.w) * 0.85 * skyTerm;

    // True shadowed & stained-glass-tinted radial colored lights on GI bounces & mirror reflections!
    // Traces a non-opaque Beer-Lambert visibility ray for the closest 1 (GI) or 2 (mirror reflection) lights
    // so secondary GI bounces, mirrors, and the 3D irradiance brick cache NEVER leak unshadowed white light
    // through purple stained glass or solid walls!
    vec3 bounceDyn = vec3(0.0);
    float bDynCov = 0.0;
    bool bAnyDynInRange = false;
    bool isSpecBounce = (prd.transKind == 4u);
    int maxBounceLights = isSpecBounce ? 2 : 1;
    int nearIdx[2] = int[2](-1, -1);
    float nearD2[2] = float[2](1e9, 1e9);
    for (int bi = 0; bi < 16; ++bi) {
        float bRad = camera.dynLightPosRad[bi].w;
        if (bRad <= 0.1) continue;
        vec3 toB = camera.dynLightPosRad[bi].xyz - worldPos;
        float d2B = dot(toB, toB);
        if (d2B >= bRad * bRad || d2B < 1e-4) continue;
        bAnyDynInRange = true;
        if (d2B < nearD2[0]) {
            nearD2[1] = nearD2[0]; nearIdx[1] = nearIdx[0];
            nearD2[0] = d2B; nearIdx[0] = bi;
        } else if (d2B < nearD2[1]) {
            nearD2[1] = d2B; nearIdx[1] = bi;
        }
    }
    vec3 bShadowOrig = jzOffsetRay(worldPos + geomNormal * 0.012, geomNormal);
    for (int k = 0; k < maxBounceLights; ++k) {
        int bi = nearIdx[k];
        if (bi < 0) continue;
        float bRad = camera.dynLightPosRad[bi].w;
        vec3 lPos = camera.dynLightPosRad[bi].xyz;
        vec3 toB = lPos - worldPos;
        float d2B = nearD2[k];
        float distB = sqrt(d2B);
        vec3 Lb = toB / distB;
        float ndlB = max(0.0, dot(geomNormal, Lb));
        if (ndlB <= 0.002) continue;

        float bVis = 1.0;
        vec3 bTint = vec3(1.0);
        if (push.enableShadows != 0u) {
            bool isCubeCentered = (abs(fract(lPos.y) - 0.5) < 0.05);
            float halfExt = isCubeCentered ? (0.5 / max(abs(Lb.x), max(abs(Lb.y), abs(Lb.z)))) : 0.04;
            float bTraceLen = distB - halfExt - 0.03;
            if (bTraceLen > 0.015) {
                bVis = traceVisibilityRayDist(bShadowOrig, Lb, bTraceLen, false, bTint);
            }
        }
        if (bVis <= 0.005) continue;

        float bMax = max(bTint.r, max(bTint.g, bTint.b));
        float bMin = min(bTint.r, min(bTint.g, bTint.b));
        float bSat = (bMax > 1e-4) ? ((bMax - bMin) / bMax) : 0.0;
        float normB = distB / bRad;
        float winB = max(0.0, 1.0 - normB * normB);
        float attB = (winB * winB) / (0.30 + d2B * 0.12);
        bounceDyn += (mat.albedo / PI) * camera.dynLightColPow[bi].rgb * bTint
        * (camera.dynLightColPow[bi].w * (bSat > 0.12 ? 2.10 : 1.25) * attB * ndlB * bVis);
        bDynCov = clamp(bDynCov + attB * bVis * 1.4, 0.0, 1.0);
    }
    bounceRad += min(bounceDyn, vec3(16.0));
    float bYellowKeep = bAnyDynInRange ? 0.0 : mix(0.10, 0.0, bDynCov);
    bounceRad += mat.albedo * vec3(1.8, 1.12, 0.48) * pow(bLight, 2.6) * bYellowKeep;

    float emitM = 0.0;
    if ((pbrFlags & PBR_FLAG_EMISSIVE) != 0u) {
        float eLum = computeLuminanceEnergy(mat.albedo);
        bounceRad += mat.albedo * max(1.8, 3.4 * eLum);
        emitM = clamp(0.65 + eLum * 0.5, 0.0, 1.0);
        prd.waterColor = toFp16Hdr(mat.albedo * 2.2);
    }
    prd.albedo = toFp16Unit3(mat.albedo);
    prd.roughness = toFp16Unit(mat.roughness);
    prd.metallic = toFp16Unit(mat.metalness);
    prd.normal = toFp16Norm3(geomNormal);
    prd.geomNormal = toFp16Norm3(geomNormal);
    prd.ao = toFp16Unit(mat.ao);
    prd.skyLight = toFp16Unit(sLight);
    prd.blockLight = toFp16Unit(bLight);
    prd.emissiveMask = toFp16Unit(emitM);
    prd.sunVisibility = float16_t(0.0);
    prd.radiance = toFp16Hdr(clamp(any(isnan(bounceRad)) || any(isinf(bounceRad)) ? vec3(0.0) : (bounceRad * vec3(prd.transmittanceTint)), vec3(0.0), vec3(64.0)));
}

void evaluateDistantTerminalHit(
    GeometryInstanceRecord rec,
    DecodedSurface16 surf16,
    PbrMaterialSample mat,
    vec3 worldPos,
    vec3 geomNormal,
    vec3 shadingN,
    vec3 V,
    vec3 L,
    uint pbrFlags) {

    uint packedL = rec.materialInfo.z & 0xFFFFu;
    float bLight = surf16.blockLightNorm;
    float sLight = surf16.skyLightNorm;
    if (packedL != 0u) {
        bLight = max(bLight, float(packedL & 0xFFu) / 240.0);
        sLight = min(sLight, float((packedL >> 8u) & 0xFFu) / 240.0);
    }
    bool endD = isEndDimension();
    bool netherD = isNetherDimension();
    float sunElevF = smoothstep(-0.06, 0.10, L.y);
    float sunTw = exp(-jzSqr((L.y - 0.04) * (1.0 / 0.16)));
    float nightD = mix(0.12, 1.0, smoothstep(-0.20, 0.22, L.y));
    float ndl = max(0.0, dot(shadingN, L));
    float horizonShadow = smoothstep(-0.08, 0.22, dot(geomNormal, L));

    vec3 direct = vec3(0.0);
    if (!endD && !netherD && camera.sunDirection.w > 0.001 && sunElevF > 0.001 && ndl > 0.0) {
        vec3 sunCol = mix(vec3(3.35, 3.12, 2.75), vec3(3.55, 0.96, 0.28), clamp(sunTw * 1.15, 0.0, 1.0))
        * camera.sunDirection.w * sunElevF;
        vec3 dDiff, dSpec;
        jzEvaluateDirectPBR(shadingN, geomNormal, V, L, mat.albedo, mat.roughness, mat.metalness, dDiff, dSpec);
        direct = (dDiff * mix(0.84, 1.0, mat.ao) + dSpec) * sunCol * horizonShadow;
    }

    float skyTerm = endD ? 0.85 : (netherD ? 0.35 : (sLight * sLight * nightD));
    vec3 fastSky = sampleFastSkyIrradiance(shadingN, L, endD);
    vec3 brickIrr = queryIrradianceBrickCache(worldPos);
    vec3 indirect = mat.albedo * (1.0 - mat.metalness) * (fastSky * max(0.45, camera.skyHorizon.w) * 0.85 * skyTerm + brickIrr * 0.25) * mat.ao;
    if (mat.isWater) {
        float ndvW = max(0.04, dot(shadingN, V));
        float fW = 0.02 + 0.98 * jzPow5(1.0 - ndvW);
        vec3 rW = reflect(-V, shadingN);
        float unusedT;
        vec3 skyRefl = samplePanoramicSky(normalize(vec3(rW.x, max(0.02, rW.y), rW.z)), L, 2.5, unusedT);
        indirect = mix(mat.waterTint * fastSky * 0.65 * skyTerm, skyRefl, clamp(fW * 1.15, 0.08, 0.88));
    }
    vec3 torchL = mat.albedo * vec3(2.85, 1.58, 0.60) * pow(bLight, 2.0) * mat.ao;
    vec3 heldL = evaluateHeldItemLight(worldPos, shadingN, V, mat.albedo, mat.roughness, mat.metalness, mat.ao);
    vec3 witherSpotL = (gl_HitTEXT < 80.0)
    ? evaluateWitherSpotlights(worldPos, shadingN, V, mat.albedo, mat.roughness, mat.metalness, mat.ao, false)
    : vec3(0.0);
    vec3 emitL = ((pbrFlags & PBR_FLAG_EMISSIVE) != 0u) ? (mat.albedo * 2.4) : vec3(0.0);
    vec3 totalRad = (direct + indirect + torchL + heldL + witherSpotL + emitL) * vec3(prd.transmittanceTint);

    prd.hitKind = 1u;
    prd.transKind = 11u;
    prd.albedo = toFp16Unit3(mat.albedo);
    prd.roughness = toFp16Unit(mat.roughness);
    prd.metallic = toFp16Unit(mat.metalness);
    prd.normal = toFp16Norm3(shadingN);
    prd.geomNormal = toFp16Norm3(geomNormal);
    prd.ao = toFp16Unit(mat.ao);
    prd.skyLight = toFp16Unit(sLight);
    prd.blockLight = toFp16Unit(bLight);
    prd.emissiveMask = float16_t(((pbrFlags & PBR_FLAG_EMISSIVE) != 0u) ? 0.85 : 0.0);
    prd.sunVisibility = toFp16Unit(horizonShadow);
    prd.radiance = toFp16Hdr(clamp(any(isnan(totalRad)) || any(isinf(totalRad)) ? vec3(0.0) : totalRad, vec3(0.0), vec3(64.0)));
}

#endif // JING_RCHIT_FAST_PATHS_GLSL
