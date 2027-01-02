// =============================================================================
// JingZero HWRT RayGen Module: Volumetric #96dbff Beacon Laser-Wave Beams
// =============================================================================
// Renders active Minecraft Beacons as extraordinary high-energy thick skyward
// laser-wave beams (default #96dbff linear 0.3050, 0.7084, 1.0000, or exact
// stained-glass beam tint when filtered) with:
//   1. Incandescent plasma core + standing radial breathing oscillation
//   2. Thick undulating multi-harmonic laser-wave envelope
//   3. Dual counter-rotating helical energy ribbons climbing to zenith
//   4. Periodic ascending shock-wave plasma pulse rings
//   5. Volumetric atmospheric Mie bloom halo + base crystal focus flare
// Strictly clipped to opaque world depth (primaryOpaqueHitT) so beams occlude
// behind solid geometry while shining cleanly through glass windows!
// =============================================================================

#ifndef JING_RAYGEN_BEACON_BEAM_GLSL
#define JING_RAYGEN_BEACON_BEAM_GLSL

vec3 jzEvalBeaconLaserInnerDensity(
    vec3 p,
    vec3 bBase,
    float beamH,
    vec3 baseColor,
    float power,
    float timeSec) {

    float h = p.y - bBase.y;
    if (h < -0.15 || h > beamH) {
        return vec3(0.0);
    }

    vec2 dXZ = p.xz - bBase.xz;
    float r = length(dXZ);
    float theta = atan(dXZ.y, dXZ.x);

    // Smooth base entry ramp & high-atmosphere fade
    float baseFade = smoothstep(-0.15, 0.45, h);
    float topFade = 1.0 - smoothstep(beamH * 0.72, beamH, h);
    float heightEnv = baseFade * topFade;

    // 1. Standing multi-harmonic radial wave breathing (thick laser-wave silhouette!)
    float wave1 = sin(h * 0.78 - timeSec * 5.4);
    float wave2 = sin(h * 2.05 - timeSec * 11.2);
    float wave3 = cos(h * 0.31 - timeSec * 2.3);
    float coreRadius = 0.21 + 0.034 * wave1 + 0.015 * wave2;
    float sleeveRadius = 0.46 + 0.100 * wave1 + 0.050 * wave2 + 0.042 * wave3;

    // White-hot incandescent plasma core (#e8fbff tinted by beam color)
    vec3 hotCoreCol = mix(baseColor, vec3(0.92, 0.99, 1.0), 0.72);
    float coreProfile = exp(-jzSqr(r / max(coreRadius, 0.08)) * 2.2);

    // 2. Thick harmonic wave sheath with luminous electric cyan/beam boundary
    float sleeveProfile = exp(-jzSqr(r / max(sleeveRadius, 0.15)) * 1.45);
    float sleeveRim = exp(-jzSqr((r - sleeveRadius * 0.78) / 0.16)) * (0.65 + 0.35 * wave1);

    // 3. Dual counter-rotating helical plasma ribbons spiraling skyward
    float helixA = max(0.0, cos(2.0 * theta - h * 0.65 + timeSec * 4.8));
    float helixB = max(0.0, cos(3.0 * theta + h * 0.48 - timeSec * 3.4));
    float helixEnergy = (jzPow4(helixA) * 0.95 + jzPow4(helixB) * 0.70)
    * exp(-jzSqr((r - (0.36 + 0.075 * wave1)) / 0.22));

    // 4. Ascending shock-wave energy pulse rings surging up into the sky
    float ringPhase = fract(h * 0.052 - timeSec * 0.46);
    float ringSharp = exp(-jzSqr((ringPhase - 0.5) * 14.0));
    float ringExpandR = 0.48 + 0.55 * smoothstep(0.30, 0.70, ringPhase);
    float ringRadial = exp(-jzSqr((r - ringExpandR * 0.55) / 0.30)) + 0.65 * exp(-jzSqr(r / 0.42));
    float pulseRing = ringSharp * ringRadial * 1.40;

    // 5. Base crystal focal flare anchoring the laser to the beacon block
    float baseFlare = exp(-max(0.0, h) * 1.15) * exp(-r * 1.65) * 1.75;

    vec3 coreEnergy = hotCoreCol * (coreProfile * 2.85 + baseFlare * 1.35);
    vec3 waveEnergy = baseColor * (sleeveProfile * 1.25 + sleeveRim * 1.15 + helixEnergy * 1.50 + pulseRing * 1.40);

    return (coreEnergy + waveEnergy) * (heightEnv * power);
}

vec3 jzEvalBeaconMieHalo(
    vec3 p,
    vec3 bBase,
    float beamH,
    vec3 baseColor,
    float power,
    float weatherAirBoost) {
    float h = p.y - bBase.y;
    if (h < -0.15 || h > beamH) {
        return vec3(0.0);
    }
    float r = length(p.xz - bBase.xz);
    float heightEnv = smoothstep(-0.15, 0.45, h) * (1.0 - smoothstep(beamH * 0.72, beamH, h));
    float mieHalo = (0.30 / (0.14 + r * r * 1.15)) * exp(-r * 0.62) * weatherAirBoost;
    return mix(baseColor, vec3(0.45, 0.85, 1.0), 0.20) * (mieHalo * heightEnv * power);
}

vec3 evaluateBeaconLaserWaveBeams(
    vec3 rayOrigin,
    vec3 rayDir,
    float maxOpaqueT,
    float blueNoise,
    float timeSec) {

    if (camera.beaconBeamPosHeight[0].w <= 0.5) {
        return vec3(0.0);
    }

    vec3 totalGlow = vec3(0.0);
    float sunUp = clamp(camera.sunDirection.y, -1.0, 1.0);
    float nightBoost = mix(1.28, 0.92, smoothstep(-0.18, 0.25, sunUp));
    float rainBoost = 1.0 + getFluidRainStrength() * 0.55 + clamp(camera.skyZenith.w * 120.0, 0.0, 0.45);
    float weatherAirBoost = nightBoost * rainBoost;

    const float R_OUTER = 4.2;
    const float R_OUTER_SQ = R_OUTER * R_OUTER;
    const float R_INNER = 1.25;
    const float R_INNER_SQ = R_INNER * R_INNER;
    const int OUTER_STEPS = 3;
    const int INNER_STEPS = 10;

    for (int bi = 0; bi < 8; ++bi) {
        vec4 posH = camera.beaconBeamPosHeight[bi];
        float beamH = posH.w;
        if (beamH <= 0.5) continue;

        vec4 colPow = camera.beaconBeamColorPower[bi];
        float power = colPow.w;
        if (power <= 0.01) continue;

        vec3 bBase = posH.xyz;
        vec3 baseColor = max(colPow.rgb, vec3(0.02));

        // Analytical XZ cylinder ray intersection for outer volumetric Mie envelope (R = 4.2m)
        vec2 ocXZ = rayOrigin.xz - bBase.xz;
        vec2 dXZ = rayDir.xz;
        float a = dot(dXZ, dXZ);

        float t0, t1, tClosest;
        float tIn0 = 1.0, tIn1 = 0.0;
        if (a < 1e-6) {
            float r2 = dot(ocXZ, ocXZ);
            if (r2 > R_OUTER_SQ) continue;
            t0 = 0.05;
            t1 = min(maxOpaqueT, 448.0);
            tClosest = clamp((bBase.y + 4.0 - rayOrigin.y) / ((abs(rayDir.y) > 1e-4) ? rayDir.y : 1.0), t0, t1);
            if (r2 <= R_INNER_SQ) {
                tIn0 = t0;
                tIn1 = t1;
            }
        } else {
            float b = dot(ocXZ, dXZ);
            float cOuter = dot(ocXZ, ocXZ) - R_OUTER_SQ;
            float discOuter = b * b - a * cOuter;
            if (discOuter <= 0.0) continue;
            float sqrtDO = sqrt(discOuter);
            t0 = (-b - sqrtDO) / a;
            t1 = (-b + sqrtDO) / a;
            tClosest = -b / a;

            float cInner = dot(ocXZ, ocXZ) - R_INNER_SQ;
            float discInner = b * b - a * cInner;
            if (discInner > 0.0) {
                float sqrtDI = sqrt(discInner);
                tIn0 = (-b - sqrtDI) / a;
                tIn1 = (-b + sqrtDI) / a;
            }
        }

        // Clip outer ray interval to [0.05, maxOpaqueT] & vertical beam slab [bBase.y - 0.15, bBase.y + beamH]
        float tCap = min(maxOpaqueT, 448.0);
        t0 = max(t0, 0.05);
        t1 = min(t1, tCap);
        float yMinT = 0.05;
        float yMaxT = tCap;
        if (abs(rayDir.y) > 1e-5) {
            float ty0 = (bBase.y - 0.15 - rayOrigin.y) / rayDir.y;
            float ty1 = (bBase.y + beamH - rayOrigin.y) / rayDir.y;
            yMinT = min(ty0, ty1);
            yMaxT = max(ty0, ty1);
            t0 = max(t0, yMinT);
            t1 = min(t1, yMaxT);
        } else if (rayOrigin.y < bBase.y - 0.15 || rayOrigin.y > bBase.y + beamH) {
            continue;
        }
        if (t1 <= t0) continue;

        float jitterB = fract(blueNoise + float(bi) * 0.371);
        vec3 beamAccum = vec3(0.0);

        // Zone 1: Smooth volumetric atmospheric Mie scattering halo across outer cylinder (R = 4.2m)
        float dtOuter = min(t1 - t0, 14.0) / float(OUTER_STEPS);
        for (int k = 0; k < OUTER_STEPS; ++k) {
            float u = (float(k) + jitterB) / float(OUTER_STEPS);
            vec3 p = rayOrigin + rayDir * mix(t0, t1, u);
            beamAccum += jzEvalBeaconMieHalo(p, bBase, beamH, baseColor, power, weatherAirBoost) * dtOuter;
        }

        // Zone 2: High-resolution 10-step march strictly inside inner core/helix/wave cylinder (R = 1.25m, dt ~0.22m!)
        tIn0 = max(tIn0, max(0.05, yMinT));
        tIn1 = min(tIn1, min(tCap, yMaxT));
        if (tIn1 > tIn0) {
            float dtInner = min(tIn1 - tIn0, 10.0) / float(INNER_STEPS);
            float invInner = 1.0 / float(INNER_STEPS);
            for (int k = 0; k < INNER_STEPS; ++k) {
                float u = (float(k) + jitterB) * invInner;
                vec3 p = rayOrigin + rayDir * mix(tIn0, tIn1, u);
                beamAccum += jzEvalBeaconLaserInnerDensity(p, bBase, beamH, baseColor, power, timeSec) * dtInner;
            }
        }

        // Analytical peak sample at exact closest-approach point tClosest prevents thin-core aliasing at 150m+!
        if (tClosest >= t0 && tClosest <= t1) {
            vec3 pPeak = rayOrigin + rayDir * tClosest;
            vec2 peakXZ = pPeak.xz - bBase.xz;
            float rMin = length(peakXZ);
            if (rMin < 0.95) {
                float hPeak = pPeak.y - bBase.y;
                float peakEnv = smoothstep(-0.15, 0.45, hPeak) * (1.0 - smoothstep(beamH * 0.72, beamH, hPeak));
                float wavePeak = sin(hPeak * 0.78 - timeSec * 5.4);
                float crispCore = exp(-jzSqr(rMin / (0.21 + 0.03 * wavePeak)) * 2.4);
                float crispSheath = exp(-jzSqr(rMin / (0.46 + 0.08 * wavePeak)) * 1.6);
                vec3 hotCol = mix(baseColor, vec3(0.94, 0.99, 1.0), 0.75);
                beamAccum += (hotCol * crispCore * 2.3 + baseColor * crispSheath * 1.00) * (peakEnv * power * 0.50);
            }
        }

        // Gentle aerial distance attenuation so distant beacons glow luminously across the horizon
        float distFade = exp(-t0 * 0.0018);
        totalGlow += beamAccum * (0.42 * distFade);
    }

    // Soft HDR knee keeps #96dbff color saturation rich even at blinding plasma core luminance
    float lum = dot(totalGlow, LUMA_WEIGHTS);
    if (lum > 36.0) {
        totalGlow *= (36.0 / lum);
    }
    return totalGlow;
}

// Fast analytical closest-approach Beacon beam evaluator for mirrors & water reflections (zero raymarch steps!)
vec3 evaluateBeaconLaserReflection(vec3 rayOrigin, vec3 rayDir, float maxT, float timeSec) {
    if (camera.beaconBeamPosHeight[0].w <= 0.5) {
        return vec3(0.0);
    }
    vec3 glow = vec3(0.0);
    for (int bi = 0; bi < 8; ++bi) {
        vec4 posH = camera.beaconBeamPosHeight[bi];
        float beamH = posH.w;
        if (beamH <= 0.5) continue;
        vec4 colPow = camera.beaconBeamColorPower[bi];
        if (colPow.w <= 0.01) continue;

        vec3 bBase = posH.xyz;
        vec2 ocXZ = rayOrigin.xz - bBase.xz;
        vec2 dXZ = rayDir.xz;
        float a = dot(dXZ, dXZ);
        if (a < 1e-5) continue;
        float tCl = -dot(ocXZ, dXZ) / a;
        if (tCl <= 0.05 || tCl >= min(maxT, 320.0)) continue;

        vec3 p = rayOrigin + rayDir * tCl;
        float h = p.y - bBase.y;
        if (h < -0.15 || h > beamH) continue;
        float r = length(p.xz - bBase.xz);
        if (r > 2.4) continue;

        float env = smoothstep(-0.15, 0.45, h) * (1.0 - smoothstep(beamH * 0.72, beamH, h));
        float wave = sin(h * 0.78 - timeSec * 5.4);
        float core = exp(-jzSqr(r / (0.22 + 0.03 * wave)) * 2.2);
        float sheath = exp(-jzSqr(r / (0.52 + 0.08 * wave)) * 1.45);
        float halo = (0.22 / (0.16 + r * r)) * exp(-r * 0.85);
        vec3 baseColor = max(colPow.rgb, vec3(0.02));
        vec3 hotCol = mix(baseColor, vec3(0.94, 0.99, 1.0), 0.72);
        glow += (hotCol * core * 3.0 + baseColor * (sheath * 1.4 + halo)) * (env * colPow.w * exp(-tCl * 0.0022) * 0.45);
    }
    return min(glow, vec3(24.0));
}

#endif // JING_RAYGEN_BEACON_BEAM_GLSL
