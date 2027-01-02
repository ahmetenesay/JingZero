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

vec3 jzEvalBeaconLaserDensity(
    vec3 p,
    vec3 bBase,
    float beamH,
    vec3 baseColor,
    float power,
    float timeSec,
    float weatherAirBoost) {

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
    float coreRadius = 0.20 + 0.032 * wave1 + 0.014 * wave2;
    float sleeveRadius = 0.44 + 0.095 * wave1 + 0.048 * wave2 + 0.040 * wave3;

    // White-hot incandescent plasma core (#e8fbff tinted by beam color)
    vec3 hotCoreCol = mix(baseColor, vec3(0.92, 0.99, 1.0), 0.72);
    float coreProfile = exp(-jzSqr(r / max(coreRadius, 0.08)) * 2.2);

    // 2. Thick harmonic wave sheath with luminous electric cyan/beam boundary
    float sleeveProfile = exp(-jzSqr(r / max(sleeveRadius, 0.15)) * 1.45);
    float sleeveRim = exp(-jzSqr((r - sleeveRadius * 0.78) / 0.16)) * (0.65 + 0.35 * wave1);

    // 3. Dual counter-rotating helical plasma ribbons spiraling skyward
    float helixA = max(0.0, cos(2.0 * theta - h * 0.65 + timeSec * 4.8));
    float helixB = max(0.0, cos(3.0 * theta + h * 0.48 - timeSec * 3.4));
    float helixEnergy = (jzPow4(helixA) * 0.90 + jzPow4(helixB) * 0.65)
    * exp(-jzSqr((r - (0.34 + 0.07 * wave1)) / 0.22));

    // 4. Ascending shock-wave energy pulse rings surging up into the sky
    float ringPhase = fract(h * 0.052 - timeSec * 0.46);
    float ringSharp = exp(-jzSqr((ringPhase - 0.5) * 14.0));
    float ringExpandR = 0.48 + 0.55 * smoothstep(0.30, 0.70, ringPhase);
    float ringRadial = exp(-jzSqr((r - ringExpandR * 0.55) / 0.32)) + 0.65 * exp(-jzSqr(r / 0.42));
    float pulseRing = ringSharp * ringRadial * 1.35;

    // 5. Soft volumetric atmospheric Mie scattering halo around the beam
    float mieHalo = (0.28 / (0.14 + r * r * 1.15)) * exp(-r * 0.62) * weatherAirBoost;

    // 6. Base crystal focal flare anchoring the laser to the beacon block
    float baseFlare = exp(-max(0.0, h) * 1.15) * exp(-r * 1.65) * 1.65;

    vec3 coreEnergy = hotCoreCol * (coreProfile * 2.85 + baseFlare * 1.35);
    vec3 waveEnergy = baseColor * (sleeveProfile * 1.25 + sleeveRim * 1.10 + helixEnergy * 1.45 + pulseRing * 1.35);
    vec3 haloEnergy = mix(baseColor, vec3(0.45, 0.85, 1.0), 0.20) * mieHalo;

    return (coreEnergy + waveEnergy + haloEnergy) * (heightEnv * power);
}

vec3 evaluateBeaconLaserWaveBeams(
    vec3 rayOrigin,
    vec3 rayDir,
    float maxOpaqueT,
    float blueNoise,
    float timeSec) {

    vec3 totalGlow = vec3(0.0);
    float sunUp = clamp(camera.sunDirection.y, -1.0, 1.0);
    float nightBoost = mix(1.28, 0.92, smoothstep(-0.18, 0.25, sunUp));
    float rainBoost = 1.0 + getFluidRainStrength() * 0.55 + clamp(camera.skyZenith.w * 120.0, 0.0, 0.45);
    float weatherAirBoost = nightBoost * rainBoost;

    const float R_OUTER = 4.2;
    const float R_OUTER_SQ = R_OUTER * R_OUTER;
    const int STEPS = 7;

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
        if (a < 1e-6) {
            // Nearly vertical ray parallel to beam axis
            if (dot(ocXZ, ocXZ) > R_OUTER_SQ) continue;
            t0 = 0.05;
            t1 = min(maxOpaqueT, 384.0);
            tClosest = clamp((bBase.y + 4.0 - rayOrigin.y) / ((abs(rayDir.y) > 1e-4) ? rayDir.y : 1.0), t0, t1);
        } else {
            float b = dot(ocXZ, dXZ);
            float c = dot(ocXZ, ocXZ) - R_OUTER_SQ;
            float disc = b * b - a * c;
            if (disc <= 0.0) continue;
            float sqrtD = sqrt(disc);
            t0 = (-b - sqrtD) / a;
            t1 = (-b + sqrtD) / a;
            tClosest = -b / a;
        }

        // Clip ray interval to [0.05, maxOpaqueT]
        t0 = max(t0, 0.05);
        t1 = min(t1, min(maxOpaqueT, 448.0));
        if (t1 <= t0) continue;

        // Also clip ray interval against vertical beam slab [bBase.y - 0.15, bBase.y + beamH]
        if (abs(rayDir.y) > 1e-5) {
            float ty0 = (bBase.y - 0.15 - rayOrigin.y) / rayDir.y;
            float ty1 = (bBase.y + beamH - rayOrigin.y) / rayDir.y;
            t0 = max(t0, min(ty0, ty1));
            t1 = min(t1, max(ty0, ty1));
            if (t1 <= t0) continue;
        } else {
            if (rayOrigin.y < bBase.y - 0.15 || rayOrigin.y > bBase.y + beamH) continue;
        }

        float segLen = t1 - t0;
        // Clamp effective optical path step for vertical grazing views so brightness stays physical
        float dt = min(segLen, 14.0) / float(STEPS);
        float invSteps = 1.0 / float(STEPS);

        vec3 beamAccum = vec3(0.0);
        for (int k = 0; k < STEPS; ++k) {
            float u = (float(k) + fract(blueNoise + float(bi) * 0.371)) * invSteps;
            float t = mix(t0, t1, u);
            vec3 p = rayOrigin + rayDir * t;
            beamAccum += jzEvalBeaconLaserDensity(p, bBase, beamH, baseColor, power, timeSec, weatherAirBoost) * dt;
        }

        // Analytical peak sample at exact closest-approach point tClosest prevents thin-core aliasing at 100m+!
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
                beamAccum += (hotCol * crispCore * 2.4 + baseColor * crispSheath * 1.05) * (peakEnv * power * 0.55);
            }
        }

        // Gentle aerial distance attenuation so distant beacons glow luminously across the horizon
        float distFade = exp(-t0 * 0.0022);
        totalGlow += beamAccum * (0.42 * distFade);
    }

    // Soft HDR knee keeps #96dbff color saturation rich even at blinding plasma core luminance
    float lum = Luminance(totalGlow);
    if (lum > 36.0) {
        totalGlow *= (36.0 / lum);
    }
    return totalGlow;
}

#endif // JING_RAYGEN_BEACON_BEAM_GLSL
