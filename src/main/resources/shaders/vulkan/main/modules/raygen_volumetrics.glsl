// =============================================================================
// JingZero Modular RayGen Volumetrics: Celestial Shafts, OpenVKL, Shockwave & Weather
// Included by primary_raygen_impl.glsl
// =============================================================================

float traceVolumetricVisibilityDist(vec3 samplePos, vec3 celDir, float maxDist, bool fastOpaqueTerminate, out vec3 outTint) {
    if (!jzIsFiniteRay(samplePos, celDir) || !(maxDist > 0.05) || isinf(maxDist)) {
        outTint = vec3(1.0);
        return 1.0;
    }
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

vec3 evaluateVolumetricCelestialShafts(
    vec3 rayOrigin,
    vec3 rayDir,
    float hitT,
    float primarySkyLight,
    vec3 sunDirNorm,
    float jitter,
    float timeSec) {
    if (isNetherDimension()) {
        return vec3(0.0);
    }
    bool endDim = isEndDimension();
    int volSteps = int(getVolumetricSteps());
    if (push.enableShadows == 0u || volSteps <= 0) {
        return vec3(0.0);
    }
    if (hitT < push.rayMaxDist - 1.0 && primarySkyLight < 0.02 && !endDim) {
        return vec3(0.0);
    }

    vec3 celDir;
    vec3 shaftBaseColor;
    float hgAniso = 0.78;
    float twilight = 0.0;
    bool useSun = true;

    if (endDim) {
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
    float midT = minMarchDist + span * 0.55;
    float cloudVis = evaluateCloudApertureShaft(rayOrigin + rayDir * midT, celDir, getCloudTimeSec());

    for (int i = 0; i < effectiveSteps; ++i) {
        float u0 = (float(i) + jitter) / float(effectiveSteps);
        float u1 = (float(i + 1)) / float(effectiveSteps);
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
        float distGate = isSkyRay ? 1.0 : smoothstep(10.0, 28.0, maxMarchDist);
        contrastGate = smoothstep(0.08, 0.40, occludedFrac) * distGate;
    } else if (isSkyRay) {
        float viewCloudAtten = evaluateCloudDeckCrepuscularAtten(rayOrigin, rayDir, jitter);
        contrastGate = mix(0.14, 1.0, smoothstep(0.0, 0.35, occludedFrac)) * viewCloudAtten;
    } else {
        float caveGate = mix(smoothstep(0.02, 0.30, primarySkyLight), 1.0, smoothstep(14.0, 34.0, maxMarchDist));
        contrastGate = caveGate;
    }
    vec3 shafts = (inScatter * 0.65) / (vec3(1.0) + inScatter * 0.55);
    return shafts * contrastGate;
}

// 3-Head Wither Volumetric Lighthouse Headlight Cones (#C0C0C0 silver-white, 20 deg inner / 39 deg outer)
// Ray-marches strictly inside each active spotlight's bounding sphere along the camera ray (zero cost when no Wither!).
vec3 evaluateWitherVolumetricBeams(vec3 rayOrigin, vec3 rayDir, float primaryHitT, float jitter) {
    if (camera.witherSpotPosRange[0].w <= 0.0) {
        return vec3(0.0);
    }
    const vec3 kBeamCol = vec3(0.76, 0.80, 0.86); // Crisp silver-white #C0C0C0 headlight haze
    const float kCosOuter = 0.9426415;            // cos(19.5 deg)
    float maxT = min(primaryHitT, 112.0);
    vec3 accum = vec3(0.0);

    for (int i = 0; i < 6; ++i) {
        vec4 pr = camera.witherSpotPosRange[i];
        float maxRange = pr.w;
        if (maxRange <= 0.0) continue;

        vec3 spotPos = pr.xyz;
        vec4 dc = camera.witherSpotDirCosIn[i];
        vec3 spotDir = normalize(dc.xyz);
        float cosIn = dc.w;

        // Bound the cone by a tight sphere centered halfway along its axis (radius = 0.58 * maxRange)
        vec3 sphereCenter = spotPos + spotDir * (maxRange * 0.5);
        float sphereRad = maxRange * 0.58;
        vec3 oc = rayOrigin - sphereCenter;
        float b = dot(oc, rayDir);
        float c = dot(oc, oc) - sphereRad * sphereRad;
        float disc = b * b - c;
        if (disc <= 0.0) continue;

        float sqrtD = sqrt(disc);
        float tEnter = max(0.15, -b - sqrtD);
        float tExit = min(maxT, -b + sqrtD);
        if (tExit <= tEnter + 0.05) continue;

        const int kSteps = 8;
        float dt = (tExit - tEnter) / float(kSteps);
        float phase = evaluateHenyeyGreensteinPhase(dot(rayDir, spotDir), 0.42);
        vec3 beamSum = vec3(0.0);

        for (int s = 0; s < kSteps; ++s) {
            float tS = tEnter + (float(s) + jitter) * dt;
            vec3 p = rayOrigin + rayDir * tS;
            vec3 fromHead = p - spotPos;
            float distSq = dot(fromHead, fromHead);
            if (distSq < 0.04 || distSq > maxRange * maxRange) continue;
            float dist = sqrt(distSq);
            vec3 toSample = fromHead / dist;
            float cosAng = dot(toSample, spotDir);
            if (cosAng <= kCosOuter) continue;

            float angFade = clamp((cosAng - kCosOuter) / max(1e-4, cosIn - kCosOuter), 0.0, 1.0);
            angFade = angFade * angFade * (3.0 - 2.0 * angFade);
            float normD = dist / maxRange;
            float radFade = max(0.0, 1.0 - normD * normD);
            radFade = (radFade * radFade) / (0.35 + dist * 0.14);

            // Fast opaque occlusion check from sample back to Wither head so walls/terrain clip the headlight beam cleanly
            float vis = 1.0;
            if (push.enableShadows != 0u && (s & 1) == 0 && dist > 0.65) {
                vec3 shTint = vec3(1.0);
                vis = traceVolumetricVisibilityDist(p, -toSample, max(0.05, dist - 0.55), true, shTint);
            }
            beamSum += kBeamCol * (angFade * radFade * vis * (0.65 + 0.85 * phase) * dt * 0.052);
        }
        accum += beamSum;
    }
    return min(accum, vec3(2.8));
}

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
    return a * 0.65 + b * 0.35;
}

vec3 evaluateBlackbodyFireColor(float temp) {
    float t = max(0.0, temp);
    vec3 crimson = vec3(0.95, 0.08, 0.01);
    vec3 orange = vec3(2.40, 0.62, 0.06);
    vec3 gold = vec3(4.80, 2.60, 0.55);
    vec3 white = vec3(8.50, 7.60, 5.80);
    if (t < 0.45) {
        return mix(vec3(0.0), crimson, smoothstep(0.04, 0.45, t));
    } else if (t < 1.05) {
        return mix(crimson, orange, (t - 0.45) / 0.60);
    } else if (t < 1.75) {
        return mix(orange, gold, (t - 1.05) / 0.70);
    }
    return mix(gold, white, clamp((t - 1.75) / 1.10, 0.0, 1.0));
}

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
    vec3 tBig = max(t0s, t1s);
    float tEnter = max(0.20, max(tSmall.x, max(tSmall.y, tSmall.z)));
    float tExit = min(min(primaryHitT, 240.0), min(tBig.x, min(tBig.y, tBig.z)));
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
        vec4 rawProbe = sampleOpenVklVolumeRGBA(p);
        if (rawProbe.r < 0.002 && rawProbe.g < 0.004) {
            continue;
        }
        // Fast trigonometric curl warp + 2-octave billow (cuts per-step noise ALU ~4.5x during Wither blast barrages!)
        vec3 wp = p * 0.52 + vec3(0.0, -timeSec * 0.95, 0.0);
        vec3 warp = vec3(
            sin(wp.y * 1.7 + cos(wp.z * 1.3)),
            cos(wp.x * 1.5 - sin(wp.z * 1.4)),
            sin(wp.x * 1.3 + cos(wp.y * 1.6))
        ) * 0.75;
        vec4 vkl = sampleOpenVklVolumeRGBA(p + warp);
        float rawDens = vkl.r;
        float rawFire = vkl.g;
        if (rawDens < 0.004 && rawFire < 0.008) {
            continue;
        }

        float detail = vklBillowFbm(p + warp * 0.5, timeSec);
        float effDens = rawDens * mix(0.42, 1.62, detail);
        float fireRipple = (rawFire > 0.008) ? (0.5 + 0.5 * sin(p.y * 2.1 - timeSec * 7.5 + detail * 4.2)) : 0.0;
        float effFire = rawFire * mix(0.65, 1.75, fireRipple);

        float lum = vkl.b;
        float warmth = vkl.a;
        vec3 dustTint = vec3(
            clamp(1.0 + warmth * 0.28, 0.65, 1.30),
            clamp(1.0 + warmth * 0.06, 0.80, 1.15),
            clamp(1.0 - warmth * 0.32, 0.58, 1.32)
        );
        vec3 smokeAlbedo = clamp(dustTint * lum, vec3(0.04), vec3(0.96));

        vec4 sunProbe = sampleOpenVklVolumeRGBA(p + sunDirNorm * 2.2);
        float selfShadow = exp(-sunProbe.r * 1.45);

        vec3 fireGlow = evaluateBlackbodyFireColor(effFire);
        vec3 scatterColor = smokeAlbedo * (ambCol + sunCol * (selfShadow * forwardGain) + fireGlow * 0.38);

        float sigmaT = effDens * max(0.24, 1.0 - effFire * 0.45) * 0.64;
        float stepTrans = exp(-sigmaT * dt);
        float scatterWeight = (1.0 - stepTrans);

        accumRad += transmittance * (scatterColor * scatterWeight + fireGlow * (effFire * 1.55 * dt));
        transmittance *= stepTrans;

        if (transmittance < 0.02) {
            break;
        }
    }

    return vec4(accumRad, transmittance);
}

vec3 evaluateExplosionShockwaveAndFlash(
    vec3 rayOrigin,
    vec3 rayDir,
    float primaryHitT,
    float jitter
) {
    float shockRadius = camera.explosionShockSphere.w;
    float flashLumen = camera.explosionShockParams.x;
    float shockAlpha = camera.explosionShockParams.y;
    float power = max(0.5, camera.explosionShockParams.z);
    float thickness = max(0.35, camera.explosionShockParams.w);
    float customMode = camera.explosionCustomColor.w;
    vec3  customRgb = camera.explosionCustomColor.rgb;

    if (shockRadius <= 0.01 && flashLumen <= 0.001) {
        return vec3(0.0);
    }

    vec3 center = camera.explosionShockSphere.xyz;
    float maxDist = (primaryHitT > 0.0) ? primaryHitT : 1e6;
    vec3 contrib = vec3(0.0);

    if (flashLumen > 0.001) {
        vec3 toCenter = center - rayOrigin;
        float tClosest = clamp(dot(toCenter, rayDir), 0.0, maxDist);
        vec3 closestPt = rayOrigin + rayDir * tClosest;
        float dClosest = length(closestPt - center);

        float tCenter = dot(toCenter, rayDir);
        float occluded = (primaryHitT > 0.0 && tCenter > primaryHitT + 0.5) ? 0.14 : 1.0;

        float coreScale = 1.6 + power * 0.95;
        float coreGlow = exp(-dClosest / coreScale) * 0.90;
        float wideHalo = 0.24 / (1.0 + (dClosest * dClosest) / (coreScale * coreScale * 7.5));
        float flashFactor = flashLumen * occluded * (coreGlow + wideHalo);

        float heatShift = clamp(flashLumen * 0.03, 0.0, 1.0);
        vec3 flashColor = (customMode > 0.5)
        ? mix(customRgb, vec3(0.95, 0.72, 1.0), heatShift * 0.45)
        : mix(vec3(1.0, 0.88, 0.68), vec3(1.0, 0.97, 0.93), heatShift);
        contrib += flashColor * flashFactor;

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

    if (shockRadius > 0.15 && shockAlpha > 0.001) {
        float isImplosion = (customMode > 0.5 && customMode < 1.5) ? 1.0 : 0.0;
        float sphereWeight = mix(smoothstep(4.5, 8.0, power), 1.0, isImplosion);
        float diskR = mix(shockRadius, shockRadius * 1.24, smoothstep(4.5, 8.0, power));
        float sphereR = (isImplosion > 0.5) ? shockRadius : (shockRadius * 0.86);
        vec3 shockTint = (customMode > 0.5)
        ? mix(customRgb * 1.25, vec3(0.95, 0.72, 1.0), clamp(flashLumen * 0.05, 0.0, 0.45))
        : mix(vec3(0.76, 0.86, 0.98), vec3(1.0, 0.92, 0.80), clamp(flashLumen * 0.06, 0.0, 0.75));
        float jitterMod = 0.92 + 0.16 * jitter;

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

        if (sphereWeight > 0.01 && sphereR > 0.15) {
            vec3 oc = rayOrigin - center;
            float b = dot(oc, rayDir);
            float c = dot(oc, oc) - sphereR * sphereR;
            float disc = b * b - c;

            if (disc > 0.0) {
                float sqrtDisc = sqrt(disc);
                float tNear = -b - sqrtDisc;
                float tFar = -b + sqrtDisc;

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
