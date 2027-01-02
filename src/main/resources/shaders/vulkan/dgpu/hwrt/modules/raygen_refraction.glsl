// =============================================================================
// JingZero HWRT RayGen Module: Optical Dielectric Refraction, Dispersion & TIR
// =============================================================================
// Isolated scoped function minimizing VGPR live-ranges for Water (IOR 1.333),
// Clear/Stained Glass (heightmap bevel refraction + Beer-Lambert medium +
// Walter rough microfacet refraction), and Diamond Block (IOR 2.417, Cauchy RGB
// dispersion, exact Fresnel, and Total Internal Reflection bounces).
// =============================================================================

#ifndef JING_RAYGEN_REFRACTION_GLSL
#define JING_RAYGEN_REFRACTION_GLSL

bool evaluateDielectricRefractionStep(
    ivec2 pixel,
    uint s,
    uint bounce,
    uint transDepth,
    uint frameIdx,
    float glassIor,
    vec3 sunDirNorm,
    vec3 geomN,
    vec3 shadingN,
    vec3 V,
    vec3 hitAlbedo,
    inout uint rngSeed,
    inout vec3 sOrigin,
    inout vec3 sDir,
    inout vec3 sThroughput,
    inout vec3 sampleRad,
    inout float primarySpecHitDist,
    inout bool waterRefractActive,
    inout vec3 waterBiomeColor,
    inout float waterSurfaceSkyLight,
    inout bool glassMediumActive,
    inout vec3 glassMediumSigma,
    inout bool diamondMediumActive) {

    vec3 hitWorldPos = prd.worldPos;
    uint hitTransKind = prd.transKind;
    float hitSurfRough = float(prd.roughness);
    float hitAlpha = float(prd.hitAlpha);
    vec3 hitWaterCol = vec3(prd.waterColor);
    float hitSkyLight = float(prd.skyLight);

    // Nether Portal back-face exit (transKind == 9u): step cleanly through without double emission or darkening
    if (hitTransKind == 9u) {
        sOrigin = jzOffsetRay(hitWorldPos - geomN * 0.005, -geomN);
        return true;
    }

    // Nether Portal dimensional curtain (transKind == 8u):
    // subtle shimmering heat-warp refraction + violet spectral transmission, zero harsh glass mirror glare!
    if (hitTransKind == 8u) {
        vec3 warpOffset = (shadingN - geomN) * 0.14;
        vec3 portalDir = normalize(sDir + warpOffset);
        if (dot(portalDir, geomN) > -0.05) {
            portalDir = sDir;
        }
        float seeThrough = clamp(1.0 - hitAlpha * 0.62, 0.22, 0.58);
        vec3 portalTint = mix(vec3(0.54, 0.18, 0.85), vec3(0.82, 0.42, 1.00), 0.35);
        sThroughput *= portalTint * seeThrough;
        sOrigin = jzOffsetRay(hitWorldPos - geomN * 0.006, -geomN);
        sDir = normalize(portalDir);
        return true;
    }

    bool isWaterEnter = (hitTransKind == 1u);
    bool isWaterExit = (hitTransKind == 3u);
    bool isGlassEnter = (hitTransKind == 2u);
    bool isGlassExit = (hitTransKind == 5u);
    bool isDiamondEnter = (hitTransKind == 6u);
    bool isDiamondExit = (hitTransKind == 7u);
    bool isAnyDiamond = isDiamondEnter || isDiamondExit;

    const float diamondIor = 2.417;
    float maxC = max(hitAlbedo.r, max(hitAlbedo.g, hitAlbedo.b));
    float minC = min(hitAlbedo.r, min(hitAlbedo.g, hitAlbedo.b));
    float glassSat = (maxC > 1e-4) ? ((maxC - minC) / maxC) : 0.0;
    vec3 glassHue = clamp(hitAlbedo / max(maxC, 0.05), vec3(0.03), vec3(1.0));
    bool isColoredGlass = (isGlassEnter || isGlassExit) && (glassSat >= 0.08);
    bool isAchromaticGlass = (isGlassEnter || isGlassExit) && (!isColoredGlass) && (hitAlpha >= 0.12);
    float frameOpacity = (isGlassEnter && !isColoredGlass && !isAchromaticGlass) ? smoothstep(0.78, 0.96, hitAlpha) : 0.0;

    // Diamond Cauchy RGB chromatic dispersion across R(2.407), G(2.417), B(2.451)
    // Uses spatiotemporal blue noise (ZERO diagonal (x+y)%3 RGB stripe checkerboard!) with exact unit-mean weights
    // applied ONCE on diamond entry (never re-multiplied on TIR/exit -> zero 4.4x energy gain!).
    vec3 diamondDispFilter = vec3(1.0);
    float activeDiamondIor = diamondIor;
    if (isAnyDiamond) {
        float uDisp = SpatiotemporalBlueNoise(uvec2(pixel), frameIdx + s * 17u + 5u);
        if (uDisp < 0.333333) {
            activeDiamondIor = 2.407;
            diamondDispFilter = vec3(1.36, 0.82, 0.82);
        } else if (uDisp < 0.666667) {
            activeDiamondIor = 2.417;
            diamondDispFilter = vec3(0.82, 1.36, 0.82);
        } else {
            activeDiamondIor = 2.451;
            diamondDispFilter = vec3(0.82, 0.82, 1.36);
        }
    }

    float etaI = isWaterEnter ? 1.0 : (isWaterExit ? 1.333
    : (isDiamondEnter ? 1.0 : (isDiamondExit ? activeDiamondIor
    : (isGlassEnter ? 1.0 : glassIor))));
    float etaT = isWaterEnter ? 1.333 : (isWaterExit ? 1.0
    : (isDiamondEnter ? activeDiamondIor : (isDiamondExit ? 1.0
    : (isGlassEnter ? glassIor : 1.0))));
    float eta = etaI / max(etaT, 1e-4);

    // Walter et al. (2007) rough microfacet refraction for frosted/textured glass;
    // crisp heightmap-beveled normals for clear glass & faceted diamond blocks
    vec3 microN = shadingN;
    if (hitSurfRough > 0.035 && (isGlassEnter || isGlassExit)) {
        vec2 rSob = OwenScrambledSobol(uvec2(pixel) + uvec2(19u, 37u), s + transDepth, frameIdx);
        microN = SampleGGXMicrofacetNormal(shadingN, V, clamp(hitSurfRough, 0.02, 0.30), rSob.x, rSob.y);
        if (dot(microN, geomN) < 0.05) microN = shadingN;
    }
    float microNdotV = clamp(dot(microN, V), 0.001, 1.0);
    float fresnelS = jzFresnelDielectric(microNdotV, etaI, etaT);

    vec3 refracted = refract(sDir, microN, eta);
    bool rawTir = (dot(refracted, refracted) <= 0.001);
    bool totalInternalRefl = rawTir;
    if (!rawTir && dot(refracted, geomN) > -0.005) {
        vec3 safeRefr = refract(sDir, geomN, eta);
        if (dot(safeRefr, safeRefr) > 0.001) {
            refracted = safeRefr;
        } else {
            totalInternalRefl = true;
            fresnelS = 1.0;
        }
    }

    // Crisp Fresnel specular reflection ray on primary front dielectric boundary
    bool tracedFrontRefl = false;
    if (bounce == 0u && transDepth == 0u && (isWaterEnter || isWaterExit || isGlassEnter || isAnyDiamond)) {
        tracedFrontRefl = true;
        vec2 sobol0 = OwenScrambledSobol(uvec2(pixel), s, frameIdx);
        float reflRough = (isWaterEnter || isWaterExit)
        ? clamp(hitSurfRough, 0.012, 0.06)
        : clamp(hitSurfRough, 0.012, 0.10);
        vec3 reflDir = SampleGGXVNDF(microN, V, reflRough, sobol0.x, sobol0.y);
        if (dot(reflDir, geomN) <= 0.001) {
            reflDir = reflect(sDir, geomN);
        }
        reflDir = normalize(reflDir);

        initHitPayload(prd, hitWorldPos + reflDir * push.rayMaxDist, push.rayMaxDist, reflRough,
            rngSeed ^ 0xA511E9B3u ^ (s * 0x85EBCA6Bu), 1u, 4u, vec3(1.0));

        JZ_TRACE_RADIANCE(gl_RayFlagsNoneEXT,
            jzOffsetRay(hitWorldPos + geomN * 0.005, geomN), 0.004, reflDir, push.rayMaxDist);
        if (s == 0u) {
            primarySpecHitDist = (prd.hitKind != 0u) ? prd.hitT : push.rayMaxDist;
        }

        vec3 reflRad = vec3(prd.radiance);
        if (prd.hitKind != 0u && !isWaterExit) {
            reflRad = applyVolumetricAerialPerspective(
                reflRad, hitWorldPos, reflDir, prd.hitT, push.rayMaxDist,
                sunDirNorm, float(prd.skyLight));
        }
        if (!isWaterExit) {
            float rDist = (prd.hitKind != 0u) ? prd.hitT : push.rayMaxDist;
            if (isOpenVklVolumeActive()) {
                vec4 rVol = evaluateOpenVklSmokeDustFire(
                    hitWorldPos + geomN * 0.02, reflDir, min(rDist, 64.0), sunDirNorm,
                    SpatiotemporalBlueNoise(uvec2(pixel), frameIdx + 13u), camera.camPos.w, 4);
                reflRad = reflRad * rVol.a + rVol.rgb;
            }
            // Reflect active #96dbff Beacon sky-laser beams in water, glass & diamond surfaces!
            reflRad += evaluateBeaconLaserReflection(hitWorldPos + geomN * 0.02, reflDir, rDist, camera.camPos.w);
        }
        float rLum = Luminance(reflRad);
        if (rLum > 56.0) {
            reflRad *= (56.0 / rLum);
        }
        vec3 reflTint = isColoredGlass ? mix(vec3(1.0), glassHue, 0.28)
        : (isAnyDiamond ? mix(vec3(0.86, 0.97, 1.0), diamondDispFilter, 0.28)
        : (isAchromaticGlass ? mix(vec3(0.85), clamp(hitAlbedo, vec3(0.25), vec3(1.0)), 0.35) : vec3(1.0)));
        sampleRad += sThroughput * fresnelS * reflTint * reflRad;
    }

    // True Total Internal Reflection (TIR): bounce internally inside glass/diamond/water
    // NOTE: On grazing entry (tracedFrontRefl && !isDiamondExit && !isGlassExit && !isWaterExit), reflection was
    // ALREADY traced above — stop cleanly to avoid double-counting grazing Fresnel reflections (200% edge flash!).
    if (totalInternalRefl || fresnelS >= 0.995) {
        if (tracedFrontRefl && !isDiamondExit && !isGlassExit && !isWaterExit) {
            return false;
        }
        vec3 tirDir = reflect(sDir, microN);
        if (dot(tirDir, geomN) <= 0.001) {
            tirDir = reflect(sDir, geomN);
        }
        vec3 tirTint = isColoredGlass ? mix(vec3(1.0), glassHue, 0.16)
        : (isAnyDiamond ? vec3(0.92, 0.98, 1.0) : vec3(0.97));
        sThroughput *= tirTint;
        sOrigin = jzOffsetRay(hitWorldPos + geomN * 0.005, geomN);
        sDir = normalize(tirDir);
        return true;
    }
    if (frameOpacity >= 0.95) {
        return false;
    }

    if (isWaterEnter) {
        waterRefractActive = true;
        waterBiomeColor = hitWaterCol;
        waterSurfaceSkyLight = hitSkyLight;
        sThroughput *= (1.0 - fresnelS);
    } else if (isWaterExit) {
        waterRefractActive = false;
        sThroughput *= (1.0 - fresnelS);
    } else if (isDiamondEnter) {
        diamondMediumActive = true;
        vec3 diamondTrans = mix(vec3(0.82, 0.97, 1.0), clamp(hitAlbedo, vec3(0.35), vec3(1.0)), 0.25);
        sThroughput *= diamondTrans * diamondDispFilter * (1.0 - fresnelS);
    } else if (isDiamondExit) {
        diamondMediumActive = false;
        // Dispersion filter was already applied once on entry (prevents compounding >4x energy gain!)
        sThroughput *= (1.0 - fresnelS);
    } else if (isGlassEnter) {
        glassMediumActive = true;
        if (isColoredGlass) {
            vec3 beerCol = clamp(glassHue, vec3(0.03), vec3(1.0));
            glassMediumSigma = -log(beerCol) * clamp(0.65 + hitAlpha * 0.85, 0.65, 1.45);
            sThroughput *= mix(vec3(1.0), beerCol, 0.35) * (1.0 - fresnelS);
        } else if (isAchromaticGlass) {
            vec3 targetTint = clamp(hitAlbedo, vec3(0.08), vec3(0.96));
            glassMediumSigma = -log(targetTint) * clamp(0.55 + hitAlpha * 0.80, 0.55, 1.35);
            float milky = smoothstep(0.55, 0.90, maxC) * clamp(hitAlpha * 0.32, 0.0, 0.22);
            sampleRad += sThroughput * hitAlbedo * (milky * 0.35);
            sThroughput *= (1.0 - fresnelS);
        } else {
            glassMediumSigma = vec3(0.055, 0.020, 0.032);
            sThroughput *= mix(vec3(0.985), hitAlbedo, frameOpacity * 0.4) * (1.0 - frameOpacity * 0.72) * (1.0 - fresnelS);
        }
    } else {
        glassMediumActive = false;
        glassMediumSigma = vec3(0.0);
        sThroughput *= (1.0 - fresnelS);
    }

    sOrigin = jzOffsetRay(hitWorldPos - geomN * 0.005, -geomN);
    sDir = normalize(refracted);
    return true;
}

#endif // JING_RAYGEN_REFRACTION_GLSL
