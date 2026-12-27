#include "common.glsl"

layout (location = 0) rayPayloadEXT HitPayload prd;
layout (location = 1) rayPayloadEXT ShadowPayload shadowPrd;

#ifdef JZ_ENABLE_SER
#define JZ_TRACE_RADIANCE_MASK(rFlags, rMask, rOrigin, rTMin, rDir, rTMax) do { \
    hitObjectNV jzHitObj; \
    hitObjectTraceRayNV(jzHitObj, topLevelAS, (rFlags), (rMask), 0, 2, 0, (rOrigin), (rTMin), (rDir), (rTMax), 0); \
    reorderThreadNV(jzHitObj); \
    hitObjectExecuteShaderNV(jzHitObj, 0); \
} while (false)
#else
#define JZ_TRACE_RADIANCE_MASK(rFlags, rMask, rOrigin, rTMin, rDir, rTMax) \
    traceRayEXT(topLevelAS, (rFlags), (rMask), 0, 2, 0, (rOrigin), (rTMin), (rDir), (rTMax), 0)
#endif
#define JZ_TRACE_RADIANCE(rFlags, rOrigin, rTMin, rDir, rTMax) \
    JZ_TRACE_RADIANCE_MASK((rFlags), 0xFF, (rOrigin), (rTMin), (rDir), (rTMax))

// Traces a fast hardware visibility ray from a 3D air point toward Sun/Moon (handles leaves & stained-glass shafts!)
float traceVolumetricVisibilityDist(vec3 samplePos, vec3 celDir, float maxDist, bool fastOpaqueTerminate, out vec3 outTint) {
    shadowPrd.visibility = float16_t(0.0);
    shadowPrd.shadowColorTint = f16vec3(1.0);
    uint sFlags = fastOpaqueTerminate
    ? (gl_RayFlagsSkipClosestHitShaderEXT | gl_RayFlagsTerminateOnFirstHitEXT | gl_RayFlagsOpaqueEXT)
    : gl_RayFlagsSkipClosestHitShaderEXT;
    traceRayEXT(
        topLevelAS,
        sFlags,
        0xFF,
        1,
        2,
        1,
        samplePos,
        0.05,
        celDir,
        maxDist,
        1
    );
    outTint = vec3(shadowPrd.shadowColorTint);
    return float(shadowPrd.visibility);
}

float traceVolumetricVisibility(vec3 samplePos, vec3 celDir, out vec3 outTint) {
    return traceVolumetricVisibilityDist(samplePos, celDir, 128.0, false, outTint);
}

// Physically-Based 3D Ray-Marched Volumetric Sun & Moon Crepuscular Light Shafts ("YeryÃ¼zÃ¼ne Ä°nen IÅŸÄ±k Huzmeleri")
// Marches through 3D atmospheric volume with real hardware shadow rays (trees, leaves, mountains, stained glass)
// + 3D cloud-deck aperture projection so inclined shafts of sunlight & moonlight descend from sky to earth.
vec3 evaluateVolumetricCelestialShafts(
    vec3 rayOrigin,
    vec3 rayDir,
    float hitT,
    float primarySkyLight,
    vec3 sunDirNorm,
    float jitter,
    float timeSec) {
    // The Nether is enclosed bedrock/netherrack with zero celestial sky â€” no sky godrays!
    if (isNetherDimension()) {
        return vec3(0.0);
    }
    bool endDim = isEndDimension();
    int volSteps = int(getVolumetricSteps());
    if (push.enableShadows == 0u || volSteps <= 0) {
        return vec3(0.0);
    }
    // Early-out inside deep dark caves where neither camera nor hit sees sky light
    if (hitT < push.rayMaxDist - 1.0 && primarySkyLight < 0.02 && !endDim) {
        return vec3(0.0);
    }

    vec3 celDir;
    vec3 shaftBaseColor;
    float hgAniso = 0.78;
    float twilight = 0.0;
    bool useSun = true;

    if (endDim) {
        // The End: direction from brightest galaxy/accretion core, strictly deep cosmic violet hue (zero milky white wash!)
        vec3 endKeyCol = vec3(0.0);
        celDir = findEndNebulaKeyLight(endKeyCol);
        float keyLum = clamp(dot(endKeyCol, LUMA_WEIGHTS), 0.30, 0.85);
        shaftBaseColor = vec3(0.45, 0.14, 0.98) * keyLum * 0.34;
        hgAniso = 0.84;
    } else {
        float sunElev = smoothstep(-0.04, 0.14, sunDirNorm.y);
        float sunPower = sunElev * clamp(camera.sunDirection.w, 0.0, 1.2);

        vec3 moonDir = -sunDirNorm;
        float moonElev = smoothstep(-0.02, 0.16, moonDir.y);
        int moonPhase = int((camera.screenDim.w >> 1u) & 7u);
        float phaseVis = (moonPhase == 4) ? 0.12 : mix(0.45, 1.0, 0.5 + 0.5 * cos((float(moonPhase) / 8.0) * 2.0 * PI));
        float moonPower = moonElev * smoothstep(0.10, -0.12, sunDirNorm.y) * phaseVis;

        useSun = (sunPower >= moonPower);
        float activePower = useSun ? sunPower : moonPower;
        if (activePower <= 0.005) {
            return vec3(0.0);
        }

        celDir = useSun ? sunDirNorm : moonDir;
        hgAniso = useSun ? 0.82 : 0.76;
        twilight = exp(-jzSqr((sunDirNorm.y - 0.03) * (1.0 / 0.16)));
        if (useSun) {
            vec3 noonCol = vec3(1.18, 1.08, 0.90);
            vec3 sunsetCol = vec3(1.65, 0.50, 0.14);
            shaftBaseColor = mix(noonCol, sunsetCol, clamp(twilight * 1.15, 0.0, 1.0)) * activePower;
        } else {
            shaftBaseColor = vec3(0.42, 0.58, 0.95) * activePower * 0.65;
        }
    }

    // Tight physically-based Mie forward-scattering cone so downward pit/cliff views never accumulate fake beams
    float cosTheta = dot(rayDir, celDir);
    float minCos = endDim ? 0.46 : 0.34;
    if (cosTheta <= minCos) {
        return vec3(0.0);
    }
    float phaseFwd = evaluateHenyeyGreensteinPhase(cosTheta, hgAniso);
    float fwdWindow = pow(smoothstep(minCos, 0.90, cosTheta), 1.45);
    float phaseGain = clamp(phaseFwd * 0.75, 0.0, 1.45) * fwdWindow;
    if (phaseGain <= 0.002) {
        return vec3(0.0);
    }

    bool isSkyRay = (hitT >= push.rayMaxDist - 1.0);
    int effectiveSteps = (volSteps <= 1) ? 1 : 2;
    float maxMarchDist = isSkyRay ? (endDim ? 58.0 : 48.0) : min(hitT, endDim ? 58.0 : 48.0);
    float minMarchDist = endDim ? 4.5 : 3.0;
    if (maxMarchDist <= minMarchDist + 0.5) {
        return vec3(0.0);
    }

    float span = maxMarchDist - minMarchDist;
    float prevT = minMarchDist;
    float transmittance = 1.0;
    vec3 inScatter = vec3(0.0);
    float occludedAccum = 0.0;

    float baseFog = max(camera.skyZenith.w * 0.85, 0.00065);
    float mistBoost = useSun ? mix(1.0, 1.40, twilight) : 1.10;
    // Evaluate cloud-deck aperture attenuation ONCE per pixel instead of per march step (cuts 3D cloud noise ALU by ~4x!)
    float midT = minMarchDist + span * 0.55;
    float cloudVis = evaluateCloudApertureShaft(rayOrigin + rayDir * midT, celDir, getCloudTimeSec());

    for (int i = 0; i < effectiveSteps; ++i) {
        float u0 = (float(i) + jitter) / float(effectiveSteps);
        float u1 = (float(i + 1)) / float(effectiveSteps);
        // Near-biased quadratic step placement catches overhangs & cliff lips without coarse slab leaks
        float tSample = minMarchDist + span * (u0 * (0.35 + 0.65 * u0));
        float tEnd = minMarchDist + span * (u1 * (0.35 + 0.65 * u1));
        float dt = max(0.25, tEnd - prevT);
        prevT = tEnd;

        vec3 samplePos = rayOrigin + rayDir * tSample;

        float airDens;
        float mistDens;
        if (endDim) {
            float hAboveVoid = max(0.0, samplePos.y - 45.0);
            airDens = 0.00022 * exp(-hAboveVoid / 80.0);
            mistDens = 0.00018 * exp(-max(0.0, 62.0 - samplePos.y) / 22.0);
        } else {
            float hAboveSea = max(0.0, samplePos.y - 62.0);
            airDens = baseFog * exp(-hAboveSea / 145.0);
            mistDens = (0.00085 * mistBoost) * exp(-hAboveSea / 26.0);
        }
        float vklDens = sampleOpenVklAtmoDensity(samplePos);
        float sigmaS = airDens + mistDens + vklDens * 0.0022;

        vec3 shadowTint = vec3(1.0);
        float geomVis;
        if (!endDim) {
            bool inSm = false;
            float smVis = sampleCelestialShadowMapPcf(samplePos, vec3(0.0), tSample, vec2(jitter, 0.5), false, !useSun, inSm);
            geomVis = inSm ? smVis : traceVolumetricVisibilityDist(samplePos, celDir, 96.0, true, shadowTint);
        } else {
            geomVis = traceVolumetricVisibilityDist(samplePos, celDir, 96.0, true, shadowTint);
        }
        float effVis = geomVis * cloudVis;
        occludedAccum += (1.0 - effVis);
        if (effVis > 0.005) {
            float nearFade = smoothstep(endDim ? 6.5 : 4.0, endDim ? 20.0 : 14.0, tSample);
            vec3 stepLight = shaftBaseColor * shadowTint * (effVis * phaseGain * nearFade);
            inScatter += transmittance * stepLight * (sigmaS * dt);
        }

        transmittance *= exp(-sigmaS * dt * 1.15);
        if (transmittance < 0.05) {
            break;
        }
    }

    float occludedFrac = occludedAccum / float(effectiveSteps);
    float contrastGate;
    if (endDim) {
        // In The End: zero open-sky smudge and zero foreground washout over dark shadowed walls/void pits;
        // subtle violet shafts appear only where silhouette occlusion alternates across islands & pillars.
        float distGate = isSkyRay ? 1.0 : smoothstep(10.0, 28.0, maxMarchDist);
        contrastGate = smoothstep(0.08, 0.40, occludedFrac) * distGate;
    } else if (isSkyRay) {
        float viewCloudAtten = evaluateCloudDeckCrepuscularAtten(rayOrigin, rayDir, jitter);
        contrastGate = mix(0.14, 1.0, smoothstep(0.0, 0.35, occludedFrac)) * viewCloudAtten;
    } else {
        // Prevent open outside air from washing out shadowed cave interiors near the player
        float caveGate = mix(smoothstep(0.02, 0.30, primarySkyLight), 1.0, smoothstep(14.0, 34.0, maxMarchDist));
        contrastGate = caveGate;
    }
    vec3 shafts = (inScatter * 0.65) / (vec3(1.0) + inScatter * 0.55);
    return shafts * contrastGate;
}

// Smooth 3D value-noise FBM for volumetric OpenVKL smoke, mineral dust, and roaring explosion flames
float vklHash31(vec3 p) {
    p = fract(p * 0.1031);
    p += dot(p, p.yzx + 33.33);
    return fract((p.x + p.y) * p.z);
}

float vklNoise3(vec3 p) {
    vec3 i = floor(p);
    vec3 f = fract(p);
    f = f * f * (3.0 - 2.0 * f);
    float n000 = vklHash31(i + vec3(0.0, 0.0, 0.0));
    float n100 = vklHash31(i + vec3(1.0, 0.0, 0.0));
    float n010 = vklHash31(i + vec3(0.0, 1.0, 0.0));
    float n110 = vklHash31(i + vec3(1.0, 1.0, 0.0));
    float n001 = vklHash31(i + vec3(0.0, 0.0, 1.0));
    float n101 = vklHash31(i + vec3(1.0, 0.0, 1.0));
    float n011 = vklHash31(i + vec3(0.0, 1.0, 1.0));
    float n111 = vklHash31(i + vec3(1.0, 1.0, 1.0));
    float nx00 = mix(n000, n100, f.x);
    float nx10 = mix(n010, n110, f.x);
    float nx01 = mix(n001, n101, f.x);
    float nx11 = mix(n011, n111, f.x);
    return mix(mix(nx00, nx10, f.y), mix(nx01, nx11, f.y), f.z);
}

float vklBillowFbm(vec3 p, float t) {
    vec3 q = p * 0.72 - vec3(0.0, t * 1.15, 0.0);
    float a = vklNoise3(q);
    float b = vklNoise3(q * 2.13 + vec3(4.1, -t * 1.7, 2.7));
    float c = vklNoise3(q * 4.31 + vec3(-2.3, -t * 2.4, 5.1));
    return a * 0.56 + b * 0.29 + c * 0.15;
}

// Physical Blackbody radiation ramp: dark crimson ember -> roaring orange flame -> incandescent yellow-white blast
vec3 evaluateBlackbodyFireColor(float temp) {
    float t = max(0.0, temp);
    vec3 crimson = vec3(0.95, 0.08, 0.01);
    vec3 orange  = vec3(2.40, 0.62, 0.06);
    vec3 gold    = vec3(4.80, 2.60, 0.55);
    vec3 white   = vec3(8.50, 7.60, 5.80);
    if (t < 0.45) {
        return mix(vec3(0.0), crimson, smoothstep(0.04, 0.45, t));
    } else if (t < 1.05) {
        return mix(crimson, orange, (t - 0.45) / 0.60);
    } else if (t < 1.75) {
        return mix(orange, gold, (t - 1.05) / 0.70);
    }
    return mix(gold, white, clamp((t - 1.75) / 1.10, 0.0, 1.0));
}

// True 3D Beer-Lambert volumetric integration of OpenVKL RGBA16F smoke, block-colored mineral dust, and internal fire.
// Returns vec4(inScatteredAndFireRGB, transmittance) so bright fire shines visibly THROUGH and BEHIND swirling dark smoke!
vec4 evaluateOpenVklSmokeDustFire(
    vec3 rayOrigin,
    vec3 rayDir,
    float primaryHitT,
    vec3 sunDirNorm,
    float jitter,
    float timeSec,
    int stepCount
) {
    if (!isOpenVklVolumeActive()) {
        return vec4(0.0, 0.0, 0.0, 1.0);
    }

    vec3 boxHalf = vec3(160.0, 80.0, 160.0);
    vec3 boxMin = camera.camPos.xyz - boxHalf;
    vec3 boxMax = camera.camPos.xyz + boxHalf;
    vec3 invDir = 1.0 / mix(rayDir, vec3(1e-6), lessThan(abs(rayDir), vec3(1e-6)));
    vec3 t0s = (boxMin - rayOrigin) * invDir;
    vec3 t1s = (boxMax - rayOrigin) * invDir;
    vec3 tSmall = min(t0s, t1s);
    vec3 tBig   = max(t0s, t1s);
    float tEnter = max(0.20, max(tSmall.x, max(tSmall.y, tSmall.z)));
    float tExit  = min(min(primaryHitT, 240.0), min(tBig.x, min(tBig.y, tBig.z)));
    if (tExit <= tEnter + 0.05) {
        return vec4(0.0, 0.0, 0.0, 1.0);
    }

    int steps = max(4, min(24, stepCount));
    float span = tExit - tEnter;
    float dt = span / float(steps);

    float sunElev = clamp(sunDirNorm.y, -0.25, 1.0);
    float dayFactor = smoothstep(-0.12, 0.25, sunElev);
    vec3 sunCol = mix(vec3(0.09, 0.12, 0.22), mix(vec3(1.15, 0.62, 0.34), vec3(1.35, 1.28, 1.18), smoothstep(0.05, 0.45, sunElev)), dayFactor);
    vec3 ambCol = mix(vec3(0.04, 0.06, 0.11), vec3(0.28, 0.35, 0.48), dayFactor);

    float cosTheta = dot(rayDir, sunDirNorm);
    float hgG = 0.52;
    float hgPhase = (1.0 - hgG * hgG) / (4.0 * 3.14159265 * pow(max(0.05, 1.0 + hgG * hgG - 2.0 * hgG * cosTheta), 1.5));
    float forwardGain = 0.55 + clamp(hgPhase * 2.2, 0.0, 2.2);

    vec3 accumRad = vec3(0.0);
    float transmittance = 1.0;

    for (int i = 0; i < steps; ++i) {
        float t = tEnter + (float(i) + jitter) * dt;
        vec3 p = rayOrigin + rayDir * t;
        // Fast empty-voxel early-out BEFORE evaluating 3x 3D noise warp! (Saves ~1,500 ALU ops/px!)
        vec4 rawProbe = sampleOpenVklVolumeRGBA(p);
        if (rawProbe.r < 0.002 && rawProbe.g < 0.004) {
            continue;
        }
        // Domain-warp only occupied smoke/dust/fire voxels so silhouettes stay organic
        vec3 warp = vec3(
            vklNoise3(p * 0.55 + vec3(0.0, -timeSec * 0.9, 1.3)) - 0.5,
            vklNoise3(p * 0.55 + vec3(3.7, -timeSec * 1.2, 0.0)) - 0.5,
            vklNoise3(p * 0.55 + vec3(0.0, -timeSec * 0.8, 5.9)) - 0.5
        ) * 1.35;
        vec4 vkl = sampleOpenVklVolumeRGBA(p + warp);
        float rawDens = vkl.r;
        float rawFire = vkl.g;
        if (rawDens < 0.004 && rawFire < 0.008) {
            continue;
        }

        // High-frequency 3D animated curl-billow detail so smoke/dust/fire have crisp volumetric silhouettes
        float detail = vklBillowFbm(p + warp * 0.5, timeSec);
        float effDens = rawDens * mix(0.42, 1.62, detail);
        float effFire = rawFire * mix(0.65, 1.75, vklBillowFbm(p * 1.55 + vec3(1.7), timeSec * 1.9));

        // Reconstruct colored mineral dust / dark explosion soot albedo from packed (lum, warmth)
        float lum = vkl.b;
        float warmth = vkl.a;
        vec3 dustTint = vec3(
            clamp(1.0 + warmth * 0.28, 0.65, 1.30),
            clamp(1.0 + warmth * 0.06, 0.80, 1.15),
            clamp(1.0 - warmth * 0.32, 0.58, 1.32)
        );
        vec3 smokeAlbedo = clamp(dustTint * lum, vec3(0.04), vec3(0.96));

        // Lightweight directional self-shadowing along Sun direction inside the 3D volume (1 tap!)
        vec4 sunProbe = sampleOpenVklVolumeRGBA(p + sunDirNorm * 2.2);
        float selfShadow = exp(-sunProbe.r * 1.45);

        // Internal fire-to-smoke scattering: hot blast core glows orange through surrounding smoke billows!
        vec3 fireGlow = evaluateBlackbodyFireColor(effFire);
        vec3 scatterColor = smokeAlbedo * (ambCol + sunCol * (selfShadow * forwardGain) + fireGlow * 0.38);

        float sigmaT = effDens * max(0.24, 1.0 - effFire * 0.45) * 0.64;
        float stepTrans = exp(-sigmaT * dt);
        float scatterWeight = (1.0 - stepTrans);

        // True volumetric composition: foreground smoke attenuates fire behind it via `transmittance`,
        // while roaring flame tongues glow visibly out of and through translucent smoke!
        accumRad += transmittance * (scatterColor * scatterWeight + fireGlow * (effFire * 1.55 * dt));
        transmittance *= stepTrans;

        if (transmittance < 0.02) {
            break;
        }
    }

    return vec4(accumRad, transmittance);
}

/**
 * Evaluates 3D spherical explosion shockwave shell + high-lumen HDR detonation flash.
 * Flash fade duration and spherical shockwave fade duration both scale with explosion power on CPU.
 */
vec3 evaluateExplosionShockwaveAndFlash(
    vec3 rayOrigin,
    vec3 rayDir,
    float primaryHitT,
    float jitter
) {
    float shockRadius = camera.explosionShockSphere.w;
    float flashLumen  = camera.explosionShockParams.x;
    float shockAlpha  = camera.explosionShockParams.y;
    float power       = max(0.5, camera.explosionShockParams.z);
    float thickness   = max(0.35, camera.explosionShockParams.w);
    float customMode = camera.explosionCustomColor.w;
    vec3  customRgb = camera.explosionCustomColor.rgb;

    if (shockRadius <= 0.01 && flashLumen <= 0.001) {
        return vec3(0.0);
    }

    vec3 center = camera.explosionShockSphere.xyz;
    float maxDist = (primaryHitT > 0.0) ? primaryHitT : 1e6;
    vec3 contrib = vec3(0.0);

    // 1. High-lumen HDR detonation flash (superlinear scaling for high-power blasts)
    if (flashLumen > 0.001) {
        vec3 toCenter = center - rayOrigin;
        float tClosest = clamp(dot(toCenter, rayDir), 0.0, maxDist);
        vec3 closestPt = rayOrigin + rayDir * tClosest;
        float dClosest = length(closestPt - center);

        // Occlusion attenuation if terrain blocks direct line-of-sight to blast center
        float tCenter = dot(toCenter, rayDir);
        float occluded = (primaryHitT > 0.0 && tCenter > primaryHitT + 0.5) ? 0.14 : 1.0;

        float coreScale = 1.6 + power * 0.95;
        float coreGlow = exp(-dClosest / coreScale) * 0.90;
        float wideHalo = 0.24 / (1.0 + (dClosest * dClosest) / (coreScale * coreScale * 7.5));
        float flashFactor = flashLumen * occluded * (coreGlow + wideHalo);

        // Hot white-gold core shifting toward pure incandescent white, or custom #8000FF/#FF00FF plasma
        float heatShift = clamp(flashLumen * 0.03, 0.0, 1.0);
        vec3 flashColor = (customMode > 0.5)
        ? mix(customRgb, vec3(0.95, 0.72, 1.0), heatShift * 0.45)
        : mix(vec3(1.0, 0.88, 0.68), vec3(1.0, 0.97, 0.93), heatShift);
        contrib += flashColor * flashFactor;

        // Nearby surface flash bounce illumination
        if (primaryHitT > 0.0 && primaryHitT < 1e5) {
            vec3 hitPos = rayOrigin + rayDir * primaryHitT;
            float distToBlast = length(hitPos - center);
            float bounceRadius = max(12.0, power * 11.0);
            if (distToBlast < bounceRadius) {
                float atten = 1.0 / (1.0 + (distToBlast * distToBlast) / (coreScale * coreScale * 2.5));
                contrib += flashColor * (flashLumen * 0.22 * atten);
            }
        }
    }

    // 2. Shockwave Propagation:
    //    - Low power (<= 4.5): Ground shockwave disk ONLY.
    //    - High power (> 4.5): Leading ground shockwave disk racing ahead, followed by 3D spherical condensation dome.
    if (shockRadius > 0.15 && shockAlpha > 0.001) {
        float isImplosion = (customMode > 0.5 && customMode < 1.5) ? 1.0 : 0.0;
        float sphereWeight = mix(smoothstep(4.5, 8.0, power), 1.0, isImplosion);
        float diskR = mix(shockRadius, shockRadius * 1.24, smoothstep(4.5, 8.0, power));
        float sphereR = (isImplosion > 0.5) ? shockRadius : (shockRadius * 0.86);
        vec3 shockTint = (customMode > 0.5)
        ? mix(customRgb * 1.25, vec3(0.95, 0.72, 1.0), clamp(flashLumen * 0.05, 0.0, 0.45))
        : mix(vec3(0.76, 0.86, 0.98), vec3(1.0, 0.92, 0.80), clamp(flashLumen * 0.06, 0.0, 0.75));
        float jitterMod = 0.92 + 0.16 * jitter;

        // 2a. Leading Ground Shockwave Disk (always active across all explosion powers)
        if (abs(rayDir.y) > 1e-4) {
            float planeY = center.y + 0.12;
            float tDisk = (planeY - rayOrigin.y) / rayDir.y;
            if (tDisk > 0.05 && tDisk < maxDist) {
                vec3 pDisk = rayOrigin + rayDir * tDisk;
                float rDist = length(pDisk.xz - center.xz);
                float ringThick = max(0.55, thickness * 1.55);
                float ringBand = exp(-pow((rDist - diskR) / ringThick, 2.0));
                float innerSweep = 0.10 * smoothstep(diskR, 0.0, rDist) * step(rDist, diskR);
                float diskStrength = shockAlpha * (ringBand * 1.15 + innerSweep);
                contrib += shockTint * (diskStrength * (0.70 + 0.12 * flashLumen) * jitterMod);
            }
        }

        // 2b. Trailing 3D Spherical Shockwave Shell (only for high-power explosions > 4.5)
        if (sphereWeight > 0.01 && sphereR > 0.15) {
            vec3 oc = rayOrigin - center;
            float b = dot(oc, rayDir);
            float c = dot(oc, oc) - sphereR * sphereR;
            float disc = b * b - c;

            if (disc > 0.0) {
                float sqrtDisc = sqrt(disc);
                float tNear = -b - sqrtDisc;
                float tFar  = -b + sqrtDisc;

                float outerR = sphereR + thickness;
                float cOuter = dot(oc, oc) - outerR * outerR;
                float discOuter = max(0.0, b * b - cOuter);
                float shellSpan = abs(sqrt(discOuter) - sqrtDisc);
                float shellDensity = clamp(shellSpan / max(0.25, thickness * 1.8), 0.0, 1.6);

                float hitWeights[2] = float[2](tNear, tFar);
                for (int hi = 0; hi < 2; hi++) {
                    float tHit = hitWeights[hi];
                    if (tHit > 0.05 && tHit < maxDist) {
                        vec3 pHit = rayOrigin + rayDir * tHit;
                        vec3 nHit = normalize(pHit - center);
                        float ndv = abs(dot(rayDir, nHit));
                        float rim = pow(clamp(1.0 - ndv, 0.0, 1.0), 2.35);
                        float contactBoost = (primaryHitT > 0.0)
                            ? exp(-abs(primaryHitT - tHit) / max(0.4, thickness * 0.85)) * 0.85
                            : 0.0;
                        float waveStrength = shockAlpha * sphereWeight * (0.10 + 0.95 * rim + contactBoost) * (0.45 + 0.55 * shellDensity);
                        contrib += shockTint * (waveStrength * (0.65 + 0.14 * flashLumen) * jitterMod);
                    }
                }
            }
        }
    }

    // 3. Far-Field Analytic Volumetric Mushroom & Fireball Plume (120m .. 10,000+ blocks, seamless beyond VKL box)
    float camDist = length(center - camera.camPos.xyz);
    float farBlend = smoothstep(120.0, 165.0, camDist);
    if (farBlend > 0.005 && shockAlpha > 0.001) {
        float plumeR = max(6.0, power * 1.85) * (0.45 + 0.65 * (1.0 - shockAlpha));
        float plumeH = plumeR * 2.2;
        vec3 plumeCenter = center + vec3(0.0, plumeH * 0.45, 0.0);
        vec3 ocP = rayOrigin - plumeCenter;
        float bP = dot(ocP, rayDir);
        float cP = dot(ocP, ocP) - (plumeR * 1.6) * (plumeR * 1.6);
        float discP = bP * bP - cP;
        if (discP > 0.0) {
            float tP = max(0.5, -bP - sqrt(discP));
            if (tP < maxDist) {
                vec3 pHit = rayOrigin + rayDir * tP;
                float rDist = length(pHit - plumeCenter) / (plumeR * 1.6);
                float dome = pow(clamp(1.0 - rDist * rDist, 0.0, 1.0), 1.4);
                vec3 smokeCol = vec3(0.16, 0.16, 0.17) * shockAlpha;
                vec3 fireCol = vec3(1.0, 0.42, 0.08) * (0.65 + 0.25 * flashLumen) * shockAlpha;
                contrib += mix(smokeCol, fireCol, clamp(dome * 0.75, 0.0, 1.0)) * (dome * farBlend * 1.4);
            }
        }
    }

    return contrib;
}

// 3D Parallax Depth-Tested Wind-Tilted Precipitation (Rain Streaks, Fluttering Snowflakes & Desert Sandstorm)
vec3 evaluate3DPrecipitationAndLightning(
    vec3 rayOrigin,
    vec3 rayDir,
    float primaryHitT,
    float primarySkyLight,
    vec3 sunDirNorm,
    float timeSec
) {
    if (isEndDimension() || isNetherDimension()) {
        return vec3(0.0);
    }
    float rain = getFluidRainStrength();
    float flash = getCloudLightningFlash();
    if (rain < 0.02 && flash < 0.02) {
        return vec3(0.0);
    }

    // Roof/cave shelter occlusion: suppress near-eye drops when primary ray hits a dark indoor ceiling/wall close by
    float shelterVis = (primaryHitT < 16.0) ? smoothstep(0.18, 0.65, primarySkyLight) : 1.0;
    if (shelterVis < 0.01) {
        return vec3(0.0);
    }

    int climate = getWeatherClimateMode();
    float thunder = getCloudThunderStrength();
    float dayVis = smoothstep(-0.18, 0.25, sunDirNorm.y);
    float dayPhase = getDayPhaseRad();
    vec2 windDir2D = normalize(vec2(0.91, -0.41) + vec2(sin(dayPhase), cos(dayPhase)) * 0.24);
    float windTilt = (climate == 1 ? 0.52 : (climate == 2 ? 1.15 : 0.34)) * (1.0 + thunder * 0.65);

    // Cylindrical ray intersection on 4 parallax world-anchored shells surrounding the camera
    vec2 horizDir = rayDir.xz;
    float horizLen = length(horizDir);
    if (horizLen < 1e-4) {
        return vec3(0.0);
    }

    float radii[4] = float[4](2.4, 5.2, 9.6, 16.0);
    vec3 precipAccum = vec3(0.0);
    vec3 rainLit = mix(vec3(0.16, 0.22, 0.32), vec3(0.75, 0.84, 0.94), dayVis) + vec3(0.65, 0.85, 1.35) * flash;
    vec3 snowLit = mix(vec3(0.32, 0.42, 0.60), vec3(1.18, 1.24, 1.32), dayVis) + vec3(0.85, 1.0, 1.45) * flash;
    vec3 sandLit = mix(vec3(0.30, 0.22, 0.14), vec3(1.15, 0.88, 0.52), dayVis) * 0.85;

    for (int l = 0; l < 4; l++) {
        float rad = radii[l];
        float tCyl = rad / horizLen;
        if (tCyl >= primaryHitT - 0.15) {
            continue;
        }
        vec3 p = rayOrigin + rayDir * tCyl;
        float theta = atan(p.z - rayOrigin.z, p.x - rayOrigin.x);
        float layerFade = exp(-tCyl * 0.085) * shelterVis;

        if (climate == 0) {
            // Wind-tilted slender rain streaks
            float alongWind = dot(p.xz, windDir2D);
            float u = theta * rad * 1.15 + alongWind * 0.15 + float(l) * 3.7;
            float shearOffset = alongWind * windTilt;
            float v = (p.y + shearOffset) + timeSec * (16.5 + float(l) * 1.8);

            vec2 cell = vec2(u * 4.2, v * 0.62);
            vec2 id = floor(cell);
            vec2 f = fract(cell) - vec2(0.5);
            float h = vklHash31(vec3(id, float(l) * 11.3));
            if (h > mix(0.96, 0.64, rain)) {
                float dx = abs(f.x - (h - 0.8) * 0.15) * 6.5;
                float dy = abs(f.y) * 2.1;
                float streak = exp(-(dx * dx + dy * dy) * 3.5);
                precipAccum += rainLit * (streak * rain * layerFade * 0.22);
            }
        } else if (climate == 1) {
            // Swirling fluttering 3D snowflakes
            float flutter = sin(timeSec * 2.4 + theta * 5.0 + p.y * 0.8 + float(l)) * 0.45;
            float u = theta * rad + flutter + timeSec * windTilt * 1.8 + float(l) * 2.9;
            float v = p.y + timeSec * (2.6 + float(l) * 0.25);

            vec2 cell = vec2(u * 2.4, v * 1.8);
            vec2 id = floor(cell);
            vec2 f = fract(cell) - vec2(0.5);
            float h = vklHash31(vec3(id, float(l) * 7.1));
            if (h > mix(0.95, 0.56, rain)) {
                float d2 = dot(f, f);
                float flake = exp(-d2 * 26.0);
                precipAccum += snowLit * (flake * rain * layerFade * 0.36);
            }
        } else {
            // Swirling golden Desert Sandstorm streaks
            float alongWind = dot(p.xz, windDir2D);
            float u = theta * rad * 0.75 + alongWind * 0.55 - timeSec * (11.0 + windTilt * 3.0);
            float v = p.y * 1.15 + sin(u * 0.35 + timeSec * 2.0) * 0.6;
            float wisp = vklNoise3(vec3(u * 0.8, v * 1.4, float(l) * 5.2));
            float sandAlpha = smoothstep(0.55, 0.88, wisp) * rain * layerFade * 0.14;
            precipAccum += sandLit * sandAlpha;
        }
    }

    return precipAccum;
}

// =============================================================================
// 1. RNG, Spatiotemporal Blue Noise (STBN) & Owen-Scrambled Sobol
// =============================================================================

uint PCGHash(uint seed) {
    uint state = seed * 747796405u + 2891336453u;
    uint word = ((state >> ((state >> 28u) + 4u)) ^ state) * 277803737u;
    return (word >> 22u) ^ word;
}

float HashToFloat(uint hash) {
    return float(hash) / 4294967296.0;
}

float RandomFloat(inout uint seed) {
    seed = PCGHash(seed);
    return HashToFloat(seed);
}

float GoldenRatio1D(uint index) {
    return fract(float(index) * 0.618033988749895);
}

float SpatiotemporalBlueNoise(uvec2 pixelCoord, uint frameIndex) {
    return spatioTemporalBlueNoise1D(pixelCoord, frameIndex);
}

vec2 OwenScrambledSobol(uvec2 pixelCoord, uint sampleIndex, uint frameIndex) {
    // True 2D (0,2)-net Sobol sequence (dim-1 Van der Corput + dim-2 Pascal/Gray recurrence c ^= c >> 1)
    // cranley-patterson shifted by Spatiotemporal Blue Noise (zero diagonal collapse, zero row banding!)
    uint i = ((frameIndex * 4u + sampleIndex) & 255u) + 1u;
    vec2 u;
    u.x = fract(float(bitfieldReverse(i)) / 4294967296.0);

    uint v = 0u;
    uint c = 0x80000000u;
    for (uint tmp = i; tmp != 0u; tmp >>= 1u) {
        if ((tmp & 1u) != 0u) {
            v ^= c;
        }
        c ^= (c >> 1u);
    }
    u.y = fract(float(v) / 4294967296.0);

    vec2 stbn = spatioTemporalBlueNoise2D(pixelCoord, frameIndex, sampleIndex * 19u);
    return fract(u + stbn);
}

vec2 HaltonJitter(uint frameIndex) {
    vec2 alpha = vec2(0.7548776662466927, 0.5698402909980532);
    return fract(alpha * float(frameIndex % 16u)) - 0.5;
}

float Luminance(vec3 c) {
    return dot(c, vec3(0.2126, 0.7152, 0.0722));
}

float PowerHeuristic(float pdfF, float pdfG) {
    float f2 = pdfF * pdfF;
    float g2 = pdfG * pdfG;
    return f2 / (f2 + g2 + 1e-5);
}

// =============================================================================
// 2. Importance Sampling (Cosine Hemisphere & Heitz 2018 Smith-GGX VNDF)
// =============================================================================

vec3 CosineWeightedHemisphere(vec3 normal, float u1, float u2) {
    float phi = 2.0 * PI * u1;
    float cosTheta = sqrt(max(0.0, 1.0 - u2));
    float sinTheta = sqrt(max(0.0, u2));

    vec3 w = normalize(normal);
    vec3 tangent = abs(w.x) > 0.9 ? vec3(0.0, 1.0, 0.0) : vec3(1.0, 0.0, 0.0);
    vec3 u = normalize(cross(tangent, w));
    vec3 v = cross(w, u);

    return normalize(u * (cos(phi) * sinTheta) + v * (sin(phi) * sinTheta) + w * cosTheta);
}

vec3 SampleGGXVNDF(vec3 N, vec3 V, float roughness, float u1, float u2) {
    vec3 up = abs(N.z) < 0.999 ? vec3(0.0, 0.0, 1.0) : vec3(1.0, 0.0, 0.0);
    vec3 T = normalize(cross(up, N));
    vec3 B = cross(N, T);

    vec3 Ve = vec3(dot(V, T), dot(V, B), dot(V, N));
    if (Ve.z < 0.0) {
        Ve = -Ve;
    }

    float alpha = max(0.0001, roughness * roughness);
    vec3 Vh = normalize(vec3(alpha * Ve.x, alpha * Ve.y, Ve.z));

    float lensq = Vh.x * Vh.x + Vh.y * Vh.y;
    vec3 T1 = (lensq > 0.0) ? vec3(-Vh.y, Vh.x, 0.0) * inversesqrt(lensq) : vec3(1.0, 0.0, 0.0);
    vec3 T2 = cross(Vh, T1);

    float r = sqrt(clamp(u1, 0.0, 0.999999));
    float phi = 2.0 * PI * u2;
    float t1 = r * cos(phi);
    float t2 = r * sin(phi);
    float s = 0.5 * (1.0 + Vh.z);
    t2 = (1.0 - s) * sqrt(max(0.0, 1.0 - t1 * t1)) + s * t2;

    vec3 Nh = t1 * T1 + t2 * T2 + sqrt(max(0.0, 1.0 - t1 * t1 - t2 * t2)) * Vh;
    vec3 Ne = normalize(vec3(alpha * Nh.x, alpha * Nh.y, max(0.0, Nh.z)));
    vec3 H = normalize(Ne.x * T + Ne.y * B + Ne.z * N);

    return normalize(reflect(-V, H));
}

// =============================================================================
// 2.5 ReSTIR DI Spatiotemporal Emissive Reservoir Helpers
// =============================================================================

struct RestirReservoir {
    vec3 lightPos;
    vec3 lightColor;
    float W;
    float M;
};

RestirReservoir unpackReservoir(uvec4 raw) {
    RestirReservoir r;
    r.lightPos = vec3(uintBitsToFloat(raw.x), uintBitsToFloat(raw.y), uintBitsToFloat(raw.z));
    vec4 cw = unpackUnorm4x8(raw.w);
    r.lightColor = cw.rgb * 12.0;
    uint meta = (raw.w >> 24u) & 0xFFu;
    uint wBits = meta & 0x1Fu;
    uint mBits = (meta >> 5u) & 0x7u;
    r.W = (wBits > 0u) ? (jzSqr(float(wBits) * (1.0 / 31.0)) * 8.0) : 0.0;
    r.M = (wBits > 0u) ? float(mBits + 1u) : 0.0;
    return r;
}

uvec4 packReservoir(vec3 lightPos, vec3 lightColor, float W, float M) {
    if (W <= 1e-5 || M <= 0.0 || max(lightColor.r, max(lightColor.g, lightColor.b)) <= 1e-4) {
        return uvec4(0u);
    }
    vec3 normC = clamp(lightColor / 12.0, vec3(0.0), vec3(1.0));
    uint wBits = uint(clamp(round(sqrt(clamp(W, 0.0, 8.0) / 8.0) * 31.0), 1.0, 31.0));
    uint mBits = uint(clamp(round(M), 1.0, 8.0)) - 1u;
    uint meta = (wBits & 0x1Fu) | ((mBits & 0x7u) << 5u);
    uint packedRgb = packUnorm4x8(vec4(normC, 0.0)) & 0x00FFFFFFu;
    return uvec4(
    floatBitsToUint(lightPos.x),
    floatBitsToUint(lightPos.y),
    floatBitsToUint(lightPos.z),
    packedRgb | (meta << 24u)
    );
}

uvec4 loadPrevRestirReservoir(ivec2 coord, uint frameIdx) {
    if ((frameIdx & 1u) == 0u) {
        return imageLoad(imgRestirReservoirB, coord);
    } else {
        return imageLoad(imgRestirReservoirA, coord);
    }
}

void storeCurrRestirReservoir(ivec2 coord, uint frameIdx, uvec4 val) {
    if ((frameIdx & 1u) == 0u) {
        imageStore(imgRestirReservoirA, coord, val);
    } else {
        imageStore(imgRestirReservoirB, coord, val);
    }
}

float evalRestirTargetPdf(vec3 surfPos, vec3 surfN, vec3 lightPos, vec3 lightColor) {
    vec3 toL = lightPos - surfPos;
    float d2 = max(0.35, dot(toL, toL));
    if (d2 > 484.0) return 0.0; // 22m emissive reach
    vec3 L = toL * inversesqrt(d2);
    float ndl = max(0.0, dot(surfN, L));
    return Luminance(lightColor) * ndl / d2;
}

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

    // Subtle subpixel jitter so 1K KTX2 textures remain razor-sharp and locked while stationary or moving
    vec2 subJitter = fmcaa
    ? clamp((HaltonJitter(frameIdx) * 0.14 + rssaaShift * 0.45 + sosaaShift * 0.45) * fovaaScale, vec2(-0.18), vec2(0.18))
    : (isTaaEnabled() ? (HaltonJitter(frameIdx) * 0.18) : vec2(0.0));
    if (any(isnan(subJitter)) || any(isinf(subJitter))) {
        subJitter = vec2(0.0);
    }
    vec2 jitteredCenter = vec2(pixel) + vec2(0.5) + subJitter;

    vec2 inUV = jitteredCenter / size;
    vec2 d = inUV * 2.0 - 1.0;

    vec4 origin = camera.viewInverse * vec4(0.0, 0.0, 0.0, 1.0);

    vec4 target = camera.projInverse * vec4(d.x, d.y, 1.0, 1.0);
    vec4 direction = camera.viewInverse * vec4(normalize(target.xyz / target.w), 0.0);

    vec4 unjitTarget = camera.projInverse * vec4(unjitteredD.x, unjitteredD.y, 1.0, 1.0);
    vec4 unjitDir = camera.viewInverse * vec4(normalize(unjitTarget.xyz / unjitTarget.w), 0.0);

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
    bool usedHybridGbufMotion = false;
    vec2 hybridGbufMotion = vec2(0.0);
    vec3 primarySpecularAccum = vec3(0.0);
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
            float activeRayMax = (bounce >= 1u) ? min(push.rayMaxDist, 64.0) : push.rayMaxDist;
            if (iter > 0u && max(sThroughput.r, max(sThroughput.g, sThroughput.b)) < 0.03) {
                break;
            }
            initHitPayload(prd, sOrigin + sDir * activeRayMax, activeRayMax, 1.0,
                rngSeed ^ (bounce * 0x9E3779B9u) ^ (transDepth * 0x27D4EB2Du) ^ (s * 0x85EBCA6Bu),
                bounce, 0u, vec3(1.0));

            uint rayFlags = gl_RayFlagsNoneEXT;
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
                        // Fast entity/translucent/cutout foreground check (mask 0x02 skips ALL static solid terrain BLASes!)
                        // Cap foreground water/glass/entity check (cutout foliage 0x04 already rasterized in MeshletGBuffer!)
                        float fgMaxDist = isDhRasterHit ? min(gDist - 0.04, 48.0) : min(gDist - 0.04, 64.0);
                        if (fgMaxDist > 0.12) {
                            JZ_TRACE_RADIANCE_MASK(rayFlags, 0x02, sOrigin, tMin, sDir, fgMaxDist);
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
                            float gEmitM = clamp(gMotM.a, 0.0, 1.0);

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
                            prd.skyLight = float16_t(1.0);
                            prd.blockLight = toFp16Unit(gEmitM);
                            prd.transKind = useRasterShadingOnly ? 11u : 0u;

                            // Direct Sun/Moon PBR:
                            //   - Near HWRT chunks: real hardware shadow ray + smooth transition across blendW
                            //   - Distant Horizons (w==2.0) or past resolution-adaptive cutoff: analytical raster shading (0 RT rays!)
                            vec3 gV = normalize(-sDir);
                            vec3 gDirect = vec3(0.0);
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
                                    : traceVolumetricVisibilityDist(gWorldPos + gN * 0.02, sunDirNorm, 64.0, true, shTint);
                                    shVis = mix(baseVis, horizonVis, rTransition);
                                } else {
                                    shVis = 1.0;
                                }
                                prd.sunVisibility = toFp16Unit(shVis);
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
                            vec3 skyEnv = sampleFastSkyIrradiance(gN, sunDirNorm, isEndDimension());
                            float gAmbScale = (push.enableGI != 0u) ? mix(0.34, 0.85, rTransition) : 0.85;
                            vec3 brickIrr = queryIrradianceBrickCache(gWorldPos);
                            vec3 gIbl = gAlb * (1.0 - gMetal) * (skyEnv * gAmbScale + brickIrr * 0.24) * gAo;
                            vec3 gEmit = (gEmitM > 0.05) ? (gAlb * 2.4 * gEmitM) : vec3(0.0);
                            prd.radiance = toFp16Hdr(gDirect + gIbl + gEmit);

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

                    vec3 reflRad = vec3(prd.radiance);
                    if (prd.hitKind != 0u && !isWaterExit) {
                        reflRad = applyVolumetricAerialPerspective(
                            reflRad, hitWorldPos, reflDir, prd.hitT, push.rayMaxDist,
                            sunDirNorm, float(prd.skyLight)
                        );
                    }
                    if (!isWaterExit && isOpenVklVolumeActive()) {
                        float rDist = (prd.hitKind != 0u) ? prd.hitT : push.rayMaxDist;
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
            // Deterministic GGX VNDF reflection ray on glossy dielectrics & conductors (zero double-counting with IBL!)
            // Full-rate on smooth mirrors (rough <= 0.20); temporal checkerboard on rough-glossy (0.20..0.55)
            bool doCheckerSpec = (surfPercepRough <= 0.20)
            || (((uint(pixel.x) ^ uint(pixel.y) ^ (frameIdx + 1u)) & 1u) == 0u);
            if (rtSpecReflOn && doCheckerSpec && bounce == 0u && prd.hitKind == 1u && surfPercepRough < 0.55 && rtSpecW > 0.12) {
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
                        float reflMaxDist = mix(min(push.rayMaxDist, 160.0), 24.0, clamp(savedRough, 0.0, 1.0));
                        initHitPayload(prd, savedHitPos + specDir * reflMaxDist, reflMaxDist, savedRough,
                            rngSeed ^ 0x6C8E9CF5u ^ (s * 0x85EBCA6Bu), 1u, 4u, vec3(0.0));

                        JZ_TRACE_RADIANCE(gl_RayFlagsNoneEXT,
                        savedHitPos + geomN * 0.012, 0.008, specDir, reflMaxDist);

                        vec3 specRad = vec3(prd.radiance);
                        if (prd.hitKind != 0u) {
                            specRad = applyVolumetricAerialPerspective(
                                specRad, savedHitPos, specDir, prd.hitT, reflMaxDist,
                                sunDirNorm, float(prd.skyLight)
                            );
                        }
                        if (savedRough < 0.14 && isOpenVklVolumeActive()) {
                            float sDist = (prd.hitKind != 0u) ? prd.hitT : push.rayMaxDist;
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
                    // NPU-style branchless readiness score gates strictly 1 temporally-rotated arm per frame
                    // (eliminates 4-ray warp divergence spikes while SVGF accumulates all 4 arms smoothly!)
                    float anisoScore = step(0.5, float(anisoMode))
                            * (1.0 - float(foundEmitFace))
                            * smoothstep(0.06, 0.14, savedBlockLight)
                    * smoothstep(0.55, 0.65, savedSmooth)
                    * (1.0 - smoothstep(8.0, 12.0, sPrimaryHitT));
                    if (anisoScore > 0.5) {
                        vec3 armAxes[4] = vec3[4](surfT, -surfT, surfB, -surfB);
                        float armTilt = mix(0.30, 0.18, savedRough);
                        int kStart = int((frameIdx + pixelIdx) & 3u);
                        int kEnd = kStart + 1;
                        float armGain = 2.4;
                        for (int k = kStart; k < kEnd; ++k) {
                            vec3 tiltedH = normalize(shadingN + armAxes[k] * armTilt);
                            vec3 probeDir = reflect(-V, tiltedH);
                            if (dot(probeDir, geomN) <= 0.02) {
                                continue;
                            }
                            initHitPayload(prd, savedHitPos + probeDir * 14.0, 14.0, savedRough,
                                rngSeed ^ (0x2F6E2B1u * uint(k + 1)), 1u, 4u, vec3(0.0));

                            traceRayEXT(topLevelAS, gl_RayFlagsNoneEXT, 0xFF, 0, 2, 0,
                                        savedHitPos + geomN * 0.012, 0.01, probeDir, 14.0, 0);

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
                                    float distAtten = 1.0 / (1.0 + 0.055 * distEmit * distEmit);
                                    vec3 anisoEmit = evaluateCrossAnisotropicGlareBRDF(
                                        shadingN, surfT, surfB, V, L_emit,
                                        savedAlbedo, savedRough, savedMetal, areaRad)
                                    * armWater32 * distAtten * armGain;
                                    sampleRad += sThroughput * anisoEmit;
                                    foundEmitFace = true;
                                    foundEmitCenter = emitCenter;
                                    restirCandPos = emitCenter;
                                    restirCandCol = armWater32;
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
                            * step(0.15, distL) * (1.0 - step(16.0, distL))
                            * step(0.05, rEffW);
                    if (resScore > 0.5 && doCheckerRestirSh) {
                        shadowPrd.visibility = float16_t(0.0);
                        shadowPrd.shadowColorTint = f16vec3(1.0);
                        traceRayEXT(topLevelAS,
                            gl_RayFlagsSkipClosestHitShaderEXT | gl_RayFlagsTerminateOnFirstHitEXT | gl_RayFlagsOpaqueEXT,
                            0xFF, 1, 2, 1,
                                    prd.worldPos + geomN * 0.015, 0.004, L_res, distL - 0.06, 1);
                        float vis = float(shadowPrd.visibility);
                        if (vis > 0.02) {
                            float ndl = max(0.0, dot(shadingN, L_res));
                            vec3 directDiff = surfAlbedo * oneMinusRefl * rWinCol * (ndl / max(0.40, distL * distL));
                            sampleRad += sThroughput * directDiff * min(rEffW, 3.0) * vis * vec3(shadowPrd.shadowColorTint) * 0.28;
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
            // 0.12 probability floor prevents 50x inverse-PDF grazing fireflies on rough dielectrics
            bool allowStochasticSpec = (!tracedPrimaryDeterministicSpec) && (fresnelMax > 0.04) && (surfSmooth > 0.28 || surfMetal > 0.15);
            float specChance = allowStochasticSpec ? clamp(fresnelMax, 0.12, 0.92) : 0.0;

            float uBranch;
            float u1;
            float u2;
            if (bounce == 0u) {
                vec2 sobol = OwenScrambledSobol(uvec2(pixel), s, frameIdx);
                uBranch = SpatiotemporalBlueNoise(uvec2(pixel), frameIdx + s * 29u);
                u1 = sobol.x;
                u2 = sobol.y;
            } else {
                vec2 sobolB = OwenScrambledSobol(uvec2(pixel) + uvec2(bounce * 37u, bounce * 71u), s + bounce * 3u, frameIdx);
                uBranch = SpatiotemporalBlueNoise(uvec2(pixel) + uvec2(bounce * 17u, bounce * 43u), frameIdx + s * 29u + bounce * 11u);
                u1 = sobolB.x;
                u2 = sobolB.y;
            }

            vec3 nextDir;
            if (uBranch < specChance) {
                float effRough = surfPercepRough;
                nextDir = SampleGGXVNDF(shadingN, V, effRough, u1, u2);
                if (dot(nextDir, geomN) <= 0.001) {
                    break;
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

                bool doCheckerAntithetic = (((uint(pixel.x) ^ uint(pixel.y) ^ frameIdx) & 1u) == 0u);
                if (antitheticOn && doCheckerAntithetic && bounce == 0u && sPrimaryHitT < 18.0 && prd.hitKind == 1u && savedBlockL > 0.12 && max(diffThroughput.r, max(diffThroughput.g, diffThroughput.b)) > 0.01) {
                    vec3 probeDir = CosineWeightedHemisphere(shadingN, fract(u1 + 0.5), fract(u2 + 0.5));
                    if (dot(probeDir, geomN) > 0.001) {
                        float probeMaxDist = min(push.rayMaxDist, 20.0);
                        initHitPayload(prd, savedHitPosGi + probeDir * probeMaxDist, probeMaxDist, 1.0,
                            rngSeed ^ 0x3C6EF372u ^ (s * 0x85EBCA6Bu), 1u, 0u, vec3(1.0));

                        traceRayEXT(topLevelAS, gl_RayFlagsNoneEXT, 0xFF, 0, 2, 0,
                            savedHitPosGi + geomN * 0.010, 0.008, probeDir, probeMaxDist, 0);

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
                            vec3 candCol = (probeEmitM > 0.05) ? probeWater32 : min(probeRad * 0.65, vec3(6.0));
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
                        float pCap = mix(5.0, 18.0, probeEmitM);
                        float pLum = Luminance(pContrib);
                        if (pLum > pCap) {
                            pContrib *= (pCap / pLum);
                        }
                        sampleRad += pContrib * 0.5;
                        bounce1DirectScale = 0.5;
                    }
                }

                // Temporal checkerboard 1-bounce diffuse GI: halves bounce+shadow ray count (~2M rays/frame saved!)
                // while skipped pixels pull continuous 3D Irradiance Brick Cache + fast sky bounce for zero flicker.
                bool doCheckerGiBounce = (((uint(pixel.x) ^ uint(pixel.y) ^ frameIdx) & 1u) == 0u);
                if (bounce == 0u && !doCheckerGiBounce) {
                    vec3 cachedGi = queryIrradianceBrickCache(savedHitPosGi);
                    vec3 fallbackSky = sampleFastSkyIrradiance(shadingN, sunDirNorm, isEndDimension())
                    * max(0.35, camera.skyHorizon.w) * 0.55 * float(prd.skyLight);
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
        }

        radianceAccum += sampleRad;
    }

    // Real 3D Ray-Marched Volumetric Sun & Moon Crepuscular Light Shafts (dynamically controlled via CameraUBO!)
    float volJitter = SpatiotemporalBlueNoise(uvec2(pixel), frameIdx * 7u + 19u);
    vec3 unjitRayDir = normalize(unjitDir.xyz);
    vec3 volShafts = evaluateVolumetricCelestialShafts(
        rayOrigin, unjitRayDir, primaryHitT, primarySkyLightOut, sunDirNorm, volJitter, camera.camPos.w);
    vec4 vklSmokeFire = isOpenVklVolumeActive()
    ? evaluateOpenVklSmokeDustFire(rayOrigin, unjitRayDir, primaryHitT, sunDirNorm, volJitter, camera.camPos.w, 12)
    : vec4(0.0, 0.0, 0.0, 1.0);
    vec3 weatherPrecip = evaluate3DPrecipitationAndLightning(
        rayOrigin, unjitRayDir, primaryHitT, primarySkyLightOut, sunDirNorm, camera.camPos.w);
    vec3 explosionShockFlash = evaluateExplosionShockwaveAndFlash(
        rayOrigin, unjitRayDir, primaryHitT, volJitter);

    vec3 baseRadiance = (radianceAccum / float(dynSamples)) * vklSmokeFire.a + vklSmokeFire.rgb + volShafts + weatherPrecip + explosionShockFlash;
    vec3 finalColor = baseRadiance * push.exposure;
    if (any(isnan(finalColor)) || any(isinf(finalColor))) {
        finalColor = vec3(0.0);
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
    float reactiveMask = clamp(reactiveScore, 0.0, 0.62);
    vec3 finalSpec = primarySpecularAccum * push.exposure;
    if (any(isnan(finalSpec)) || any(isinf(finalSpec))) {
        finalSpec = vec3(0.0);
    }

    imageStore(imgRadiance, pixel, vec4(finalColor, 1.0 + primaryEmissiveMask * 8.0));
    imageStore(imgNormalDepth, pixel, vec4(primaryNormal, primaryHitT));
    imageStore(imgHwrtDepth, pixel, vec4(hwrtDepthZ, 0.0, 0.0, 0.0));
    imageStore(imgMotionVector, pixel, vec4(motion, 0.0, 0.0));
    // Encode albedo perceptually (sqrt) in R8G8B8A8_UNORM so dark block textures keep 10x shadow precision
    imageStore(imgAlbedoRoughness, pixel, vec4(sqrt(clamp(primaryAlbedo, vec3(0.0), vec3(1.0))), primaryRoughness));
    imageStore(imgReactiveMask, pixel, vec4(reactiveMask, 0.0, 0.0, 0.0));
    imageStore(imgCurrentSpecular, pixel, vec4(finalSpec, primaryMetallic));
}
