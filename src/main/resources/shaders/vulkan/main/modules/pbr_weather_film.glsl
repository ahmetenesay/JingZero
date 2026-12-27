// =============================================================================
// JingZero Modular Weather Water Film Engine (Blocks, Slopes, Undersides & Entities)
// Included by 04_terrain_pbr.rchit
// =============================================================================

float weatherHash21(vec2 p) {
    return fract(sin(dot(p, vec2(127.1, 311.7))) * 43758.5453123);
}

float weatherSmin(float a, float b, float k) {
    float h = max(k - abs(a - b), 0.0) / max(k, 1e-4);
    return min(a, b) - h * h * k * 0.25;
}

void evaluateWeatherWaterFilm(
    vec3 worldPos,
    vec3 localPos,
    vec3 geomNormal,
    bool isEntity,
    bool isGlassSurface,
    float rain,
    float thunder,
    int climate,
    float skyOpen,
    float hitDist,
    float timeSec,
    inout vec3 albedo,
    inout float roughness,
    float metalness,
    inout vec3 shadingN,
    out float outCoatStrength,
    out float outCoatRoughness,
    out vec3 outCoatNormal) {
    outCoatStrength = 0.0;
    outCoatRoughness = 0.055;
    outCoatNormal = shadingN;

    if (rain <= 0.02 || skyOpen <= 0.01) {
        return;
    }

    float macroFade = smoothstep(56.0, 10.0, hitDist);
    float microFade = smoothstep(38.0, 5.5, hitDist);

    float windAngle = 0.65 + 0.35 * sin(timeSec * 0.17);
    float windMag = mix(0.08, 0.58, thunder) * rain;
    vec3 windVec = vec3(cos(windAngle) * windMag, 0.0, sin(windAngle) * windMag);
    vec3 forceDir = vec3(windVec.x, -1.0, windVec.z);

    float topFace = smoothstep(0.55, 0.88, geomNormal.y);
    float underFace = smoothstep(-0.18, -0.72, geomNormal.y);
    float slopeW = clamp(1.0 - max(topFace, underFace) * 0.85, 0.0, 1.0);

    if (climate == 1) {
        vec3 windHoriz = (windMag > 0.01) ? normalize(windVec) : vec3(0.8, 0.0, 0.6);
        float windward = clamp(dot(geomNormal, -windHoriz), 0.0, 1.0);
        float frostNoise = volValueNoise2D(worldPos.xz * 0.55 + vec2(worldPos.y * 0.25, 9.1));
        float frostMask = max(topFace, windward * 0.45) * skyOpen * rain * smoothstep(0.24, 0.72, frostNoise) * 0.68;
        albedo = mix(albedo, vec3(0.84, 0.90, 0.98), frostMask);
        roughness = mix(roughness, 0.34, frostMask);
        return;
    }
    if (climate != 0) {
        return;
    }

    float porousness = isGlassSurface ? 0.0 : clamp((1.0 - metalness) * smoothstep(0.26, 0.86, roughness), 0.0, 1.0);
    float adhesion = isGlassSurface ? 0.22 : mix(0.28, 0.95, porousness);
    float hydrophobic = clamp(1.0 - adhesion, 0.0, 1.0);
    float viscosity = mix(0.32, 1.65, porousness * 0.78 + (1.0 - rain) * 0.22);
    float wetFactor = rain * skyOpen;

    if (!isGlassSurface) {
        float soakAmt = wetFactor * adhesion * (0.55 + 0.45 * topFace + 0.22 * slopeW);
        albedo *= mix(1.0, 0.56, clamp(soakAmt * 0.88, 0.0, 0.90));
        roughness = mix(roughness, mix(0.34, 0.065, clamp(wetFactor * (0.35 + 0.65 * topFace), 0.0, 1.0)), wetFactor * (0.42 + 0.58 * topFace));
    }

    vec3 projDown = forceDir - geomNormal * dot(forceDir, geomNormal);
    float slopeMag = length(projDown);
    vec3 flowDownW = (slopeMag > 1e-4)
    ? (projDown / slopeMag)
    : normalize(vec3(1.0, 0.0, 0.0) - geomNormal * geomNormal.x);
    vec3 flowRightW = normalize(cross(geomNormal, flowDownW));

    vec3 samplePos = isEntity ? localPos : worldPos;
    vec3 basisRight = flowRightW;
    vec3 basisDown = flowDownW;
    if (isEntity) {
        vec3 rawR = mat3(gl_WorldToObjectEXT) * flowRightW;
        vec3 rawD = mat3(gl_WorldToObjectEXT) * flowDownW;
        if (length(rawR) > 1e-4 && length(rawD) > 1e-4) {
            basisRight = normalize(rawR);
            basisDown = normalize(rawD);
        }
    }

    vec2 fuv = vec2(dot(samplePos, basisRight), dot(samplePos, basisDown)) * (isEntity ? 2.15 : 1.0);
    vec3 normalDeltaW = vec3(0.0);
    float coatCoverage = wetFactor * (isGlassSurface ? 0.14 : (0.18 + 0.24 * topFace));
    float coatRough = mix(0.072, 0.036, rain);

    float puddleMask = 0.0;
    if (topFace > 0.04 && !isGlassSurface) {
        float puddlePatch = clamp(
            volValueNoise2D(worldPos.xz * 0.16) * 0.68
            + volValueNoise2D(worldPos.xz * 0.48 + vec2(3.7, 1.9)) * 0.32,
            0.0, 1.0);
        float threshLow = mix(0.74, 0.44, rain);
        float threshHigh = 0.79;
        float puddleRaw = smoothstep(threshLow, threshHigh, puddlePatch);
        puddleMask = puddleRaw * topFace * wetFactor * macroFade;

        roughness = mix(roughness, 0.030, puddleMask);
        coatCoverage = max(coatCoverage, puddleMask * 0.92);
        coatRough = mix(coatRough, 0.028, puddleMask);

        if (puddleMask > 0.04 && microFade > 0.01) {
            float px = volValueNoise2D((worldPos.xz + vec2(0.08, 0.0)) * 0.48 + vec2(3.7, 1.9))
            - volValueNoise2D((worldPos.xz - vec2(0.08, 0.0)) * 0.48 + vec2(3.7, 1.9));
            float pz = volValueNoise2D((worldPos.xz + vec2(0.0, 0.08)) * 0.48 + vec2(3.7, 1.9))
            - volValueNoise2D((worldPos.xz - vec2(0.0, 0.08)) * 0.48 + vec2(3.7, 1.9));
            float rimBand = smoothstep(0.03, 0.20, puddleRaw) * (1.0 - smoothstep(0.20, 0.56, puddleRaw));
            normalDeltaW += vec3(-px, 0.0, -pz) * (rimBand * topFace * wetFactor * microFade * 1.45);

            vec2 cIdA = floor(worldPos.xz * 2.2);
            vec2 cUvA = fract(worldPos.xz * 2.2) - vec2(0.5);
            float phA = weatherHash21(cIdA);
            float cyA = fract(timeSec * mix(1.6, 2.8, rain) + phA * 5.0);
            float rA = length(cUvA) * 2.1;
            float ringA = sin((rA - cyA * 1.15) * 26.0) * exp(-abs(rA - cyA * 1.15) * 6.0) * (1.0 - cyA);
            vec2 dirA = (length(cUvA) > 1e-3) ? normalize(cUvA) : vec2(0.0);

            vec2 cIdB = floor(worldPos.xz * 4.1 + vec2(11.3, 7.7));
            vec2 cUvB = fract(worldPos.xz * 4.1 + vec2(11.3, 7.7)) - vec2(0.5);
            float phB = weatherHash21(cIdB);
            float cyB = fract(timeSec * mix(2.5, 4.3, rain) + phB * 7.0);
            float rB = length(cUvB) * 2.2;
            float ringB = sin((rB - cyB * 1.05) * 30.0) * exp(-abs(rB - cyB * 1.05) * 7.5) * (1.0 - cyB);
            vec2 dirB = (length(cUvB) > 1e-3) ? normalize(cUvB) : vec2(0.0);

            vec2 ripSum = (dirA * ringA + dirB * ringB * 0.65) * (puddleMask * microFade * 0.24);
            normalDeltaW += vec3(ripSum.x, 0.0, ripSum.y);
        }
    }

    if (slopeW > 0.06 && microFade > 0.01) {
        float warp = (volValueNoise2D(vec2(fuv.x * 2.4, fuv.y * 0.55)) - 0.5) * 0.42
        + (volValueNoise2D(vec2(fuv.x * 5.2 + 7.3, fuv.y * 1.15)) - 0.5) * 0.16;
        float laneFreq = isEntity ? 3.8 : 2.8;
        float laneCoord = (fuv.x + warp) * laneFreq;
        float laneId = floor(laneCoord);
        float laneLocal = fract(laneCoord) - 0.5;
        float laneRand = weatherHash21(vec2(laneId, isEntity ? 41.0 : 17.0));
        float laneActive = step(mix(0.76, 0.12, rain * (0.62 + 0.38 * hydrophobic)), laneRand);

        if (laneActive > 0.5) {
            float baseSpeed = (0.35 + 1.45 * rain * rain) * (0.45 + 0.85 * slopeMag) / max(viscosity, 0.25);
            float laneSpeed = baseSpeed * (0.72 + 0.56 * fract(laneRand * 13.7));
            float phaseRaw = timeSec * laneSpeed - fuv.y * (isEntity ? 0.95 : 0.72) + laneRand * 19.3;
            float flowPhase = phaseRaw + 0.22 * sin(phaseRaw * 1.9);
            float segCell = floor(flowPhase);
            float segT = fract(flowPhase);

            float lateralJit = (weatherHash21(vec2(laneId * 1.7, segCell * 3.1)) - 0.5) * 0.14;
            float dx = laneLocal - lateralJit;

            float headR = mix(0.11, 0.19, rain) * mix(0.85, 1.18, hydrophobic);
            float dyHead = (segT - 0.14) * 2.6;
            float headDist = length(vec2(dx / max(headR, 0.04), dyHead));
            float headMask = (1.0 - smoothstep(0.65, 1.0, headDist)) * slopeW * wetFactor * microFade;

            float trailWidth = headR * 0.42;
            float trailFade = smoothstep(0.12, 0.22, segT) * (1.0 - smoothstep(0.32, 0.96, segT));
            float trailMask = (1.0 - smoothstep(trailWidth * 0.45, trailWidth, abs(dx))) * trailFade * slopeW * wetFactor * microFade;
            float trackMask = (1.0 - smoothstep(trailWidth * 0.6, trailWidth * 1.35, abs(dx))) * (0.28 + 0.35 * adhesion) * slopeW * wetFactor * microFade;

            float streamCoat = max(headMask * 0.96, max(trailMask * 0.72, trackMask * 0.32));
            if (streamCoat > 0.01) {
                coatCoverage = max(coatCoverage, streamCoat);
                coatRough = mix(coatRough, 0.032, clamp(streamCoat, 0.0, 1.0));
                if (!isGlassSurface) {
                    roughness = mix(roughness, 0.048, clamp(max(headMask, trailMask * 0.85), 0.0, 1.0));
                    albedo *= mix(1.0, 0.78, trackMask * adhesion * 0.6);
                }
                float headGradX = clamp(dx / max(headR, 0.04), -1.0, 1.0) * headMask * 0.68;
                float headGradY = clamp(dyHead, -1.0, 1.0) * headMask * 0.46;
                float trailGradX = clamp(dx / max(trailWidth, 0.03), -1.0, 1.0) * trailMask * 0.26;
                normalDeltaW += flowRightW * (headGradX + trailGradX) + flowDownW * headGradY;
            }
        }
    }

    float beadEnv = clamp((1.0 - puddleMask * 0.9) * (1.0 - underFace * 0.65), 0.0, 1.0)
    * mix(0.26, 1.0, hydrophobic) * clamp(rain * 1.25, 0.0, 1.0) * skyOpen * microFade;
    if (beadEnv > 0.05) {
        float stretchY = mix(1.0, 1.32, slopeMag);
        float freqA = isEntity ? 16.0 : 8.2;
        vec2 gA = vec2(fuv.x * freqA, fuv.y * freqA / stretchY);
        vec2 idA = floor(gA);
        vec2 uvA = fract(gA) - vec2(0.5);
        vec2 jA = vec2(weatherHash21(idA) - 0.5, weatherHash21(idA + vec2(17.3, 9.2)) - 0.5) * 0.42;
        float rA = mix(0.10, 0.22, weatherHash21(idA + vec2(3.1, 29.7))) * mix(0.85, 1.20, rain);
        vec2 dA = uvA - jA;
        float sdA = length(dA) - rA;

        float freqB = isEntity ? 9.5 : 4.8;
        vec2 gB = vec2(fuv.x * freqB + 5.7, fuv.y * freqB / stretchY + 2.3);
        vec2 idB = floor(gB);
        vec2 uvB = fract(gB) - vec2(0.5);
        vec2 jB = vec2(weatherHash21(idB + vec2(4.4, 8.8)) - 0.5, weatherHash21(idB + vec2(21.1, 1.7)) - 0.5) * 0.40;
        float rB = mix(0.08, 0.19, weatherHash21(idB + vec2(13.5, 6.2))) * mix(0.85, 1.25, rain);
        vec2 dB = uvB - jB;
        float sdB = length(dB) - rB;

        float sdCoal = weatherSmin(sdA, sdB, 0.09);
        float beadMask = (1.0 - smoothstep(-0.025, 0.02, sdCoal)) * beadEnv;
        if (beadMask > 0.02) {
            vec2 gradDir = (sdA <= sdB) ? (dA / max(rA, 0.04)) : (dB / max(rB, 0.04));
            normalDeltaW += (flowRightW * gradDir.x + flowDownW * gradDir.y) * (beadMask * 0.58);
            coatCoverage = max(coatCoverage, beadMask * 0.88);
            coatRough = mix(coatRough, 0.032, beadMask);
            if (!isGlassSurface) {
                roughness = mix(roughness, 0.045, beadMask * 0.90);
            }
        }
    }

    if (underFace > 0.05 && microFade > 0.01) {
        float dripFreq = isEntity ? 7.5 : 3.2;
        vec2 dGrid = vec2(dot(samplePos, basisRight), dot(samplePos, basisDown)) * dripFreq;
        vec2 dId = floor(dGrid);
        vec2 dUv = fract(dGrid) - vec2(0.5);
        float dRnd = weatherHash21(dId + vec2(37.1, 13.7));
        if (dRnd > mix(0.72, 0.28, rain)) {
            float cycle = fract(timeSec * mix(0.45, 1.35, rain) / max(viscosity * 0.7, 0.35) + dRnd * 6.0);
            float swell = smoothstep(0.0, 0.78, cycle) * (1.0 - smoothstep(0.84, 0.96, cycle));
            float dripR = mix(0.05, 0.20, swell);
            float distD = length(dUv);
            float dripMask = (1.0 - smoothstep(dripR * 0.55, dripR, distD)) * underFace * wetFactor * microFade;
            if (dripMask > 0.02) {
                vec2 gD = dUv / max(dripR, 0.03);
                normalDeltaW += (flowRightW * gD.x + flowDownW * gD.y) * (dripMask * (0.45 + 0.55 * swell));
                coatCoverage = max(coatCoverage, dripMask * 0.95);
                coatRough = mix(coatRough, 0.028, dripMask);
                if (!isGlassSurface) {
                    roughness = mix(roughness, 0.038, dripMask);
                }
            }
        }
    }

    if (dot(normalDeltaW, normalDeltaW) > 1e-6) {
        shadingN = normalize(shadingN + normalDeltaW);
    }
    outCoatStrength = clamp(coatCoverage, 0.0, 1.0);
    outCoatRoughness = clamp(coatRough, 0.028, 0.14);
    outCoatNormal = shadingN;
}
