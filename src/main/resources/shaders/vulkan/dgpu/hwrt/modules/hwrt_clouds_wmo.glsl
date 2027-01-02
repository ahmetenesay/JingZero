// =============================================================================
// JingZero HWRT Module: WMO Multi-Genus Volumetric & 3D DDA Voxel Clouds
// =============================================================================
#ifndef JING_HWRT_CLOUDS_WMO_GLSL
#define JING_HWRT_CLOUDS_WMO_GLSL

// =============================================================================
// REAL-LIFE WMO MULTI-GENUS VOLUMETRIC & 3D VOXEL CLOUDS (Nubis Perlin-Worley)
// =============================================================================
// Supports:
//   cloudType  : 0 = Realistic Multi-Layer Volumetric, 1 = 3D Crisp Voxel, 2 = Off
//   cloudGenus : 0 = Dynamic Mixed (All WMO levels), 1 = Cumulus, 2 = Stratocumulus/Stratus,
//                3 = Altocumulus, 4 = Cirrus/Cirrostratus, 5 = Cumulonimbus (Anvil/Incus)
//   Dynamic controls: altitude, thickness, coverage, density, clustering, scale

float cloudHash31(vec3 p) {
    p = fract(p * vec3(0.1031, 0.1030, 0.0973));
    p += dot(p, p.yxz + 33.33);
    return fract((p.x + p.y) * p.z);
}

vec3 cloudHash33(vec3 p) {
    p = fract(p * vec3(0.1031, 0.1030, 0.0973));
    p += dot(p, p.yxz + 33.33);
    return fract((p.xxy + p.yxx) * p.zyx);
}

float cloudValueNoise3D(vec3 p) {
    vec3 i = floor(p);
    vec3 f = fract(p);
    vec3 u = f * f * (3.0 - 2.0 * f);
    float n000 = cloudHash31(i + vec3(0.0, 0.0, 0.0));
    float n100 = cloudHash31(i + vec3(1.0, 0.0, 0.0));
    float n010 = cloudHash31(i + vec3(0.0, 1.0, 0.0));
    float n110 = cloudHash31(i + vec3(1.0, 1.0, 0.0));
    float n001 = cloudHash31(i + vec3(0.0, 0.0, 1.0));
    float n101 = cloudHash31(i + vec3(1.0, 0.0, 1.0));
    float n011 = cloudHash31(i + vec3(0.0, 1.0, 1.0));
    float n111 = cloudHash31(i + vec3(1.0, 1.0, 1.0));
    return mix(
        mix(mix(n000, n100, u.x), mix(n010, n110, u.x), u.y),
        mix(mix(n001, n101, u.x), mix(n011, n111, u.x), u.y),
        u.z
    );
}

// Ultra-fast 2x2x2 (8-cell) rounded-offset 3D cellular Worley noise -> 3.375x faster than 3x3x3 (27-cell)
// while preserving smooth, continuous billowing cauliflower domes with zero GPU TDR stalls!
float cloudWorley3D(vec3 p) {
    vec3 n = floor(p - vec3(0.5));
    vec3 f = p - n;
    float dMin = 4.0;
    for (int z = 0; z <= 1; z++) {
        for (int y = 0; y <= 1; y++) {
            for (int x = 0; x <= 1; x++) {
                vec3 g = vec3(float(x), float(y), float(z));
                vec3 rnd = cloudHash33(n + g);
                vec3 r = g + rnd * 0.72 + vec3(0.14) - f;
                dMin = min(dMin, dot(r, r));
            }
        }
    }
    return clamp(1.0 - sqrt(dMin), 0.0, 1.0);
}

// Curvature shell intersection against a spherical planetary slab around camera Y=64
bool intersectCloudShell(vec3 origin, vec3 dir, float altMin, float altMax, out float tEnter, out float tExit) {
    const float R_EARTH = 637100.0;
    vec3 planetCenter = vec3(origin.x, 64.0 - R_EARTH, origin.z);
    vec3 oc = origin - planetCenter;
    float b = dot(oc, dir);

    float rIn = R_EARTH + (altMin - 64.0);
    float rOut = R_EARTH + (altMax - 64.0);
    float cIn = dot(oc, oc) - rIn * rIn;
    float cOut = dot(oc, oc) - rOut * rOut;

    float dOut = b * b - cOut;
    if (dOut <= 0.0) {
        tEnter = 0.0;
        tExit = 0.0;
        return false;
    }
    float sqrtOut = sqrt(dOut);
    float tOutNear = -b - sqrtOut;
    float tOutFar = -b + sqrtOut;
    if (tOutFar <= 0.0) {
        tEnter = 0.0;
        tExit = 0.0;
        return false;
    }

    float rCam = length(oc);
    float dIn = b * b - cIn;
    if (rCam < rIn) {
        // Viewer below cloud deck
        if (dIn < 0.0 || (-b + sqrt(dIn)) < 0.0) {
            tEnter = 0.0;
            tExit = 0.0;
            return false;
        }
        tEnter = max(0.0, -b + sqrt(dIn));
        tExit = min(4200.0, tOutFar);
    } else if (rCam > rOut) {
        // Viewer above cloud deck
        tEnter = max(0.0, tOutNear);
        float tInHit = (dIn >= 0.0 && (-b - sqrt(dIn)) > 0.0) ? (-b - sqrt(dIn)) : tOutFar;
        tExit = min(4200.0, tInHit);
    } else {
        // Viewer inside cloud deck
        tEnter = 0.0;
        float tInHit = (dIn >= 0.0 && (-b - sqrt(dIn)) > 0.0) ? (-b - sqrt(dIn)) : 4200.0;
        tExit = min(4200.0, min(tOutFar, tInHit));
    }
    return tExit > tEnter + 0.5;
}

// Resolves real meteorological altitude bands, scale multipliers & density per WMO cloud genus + live weather
void resolveCloudGenusStratum(
    int genus, float baseAlt, float baseThick, float rain, float thunder,
    out float outAltMin, out float outAltMax, out float outScaleMult, out float outDensityMult
) {
    if (genus == 1) {
        // Cumulus: crisp flat base at mid-low altitude; swells vertically into Congestus when rain builds
        outAltMin = baseAlt;
        outAltMax = outAltMin + baseThick * mix(1.25, 1.85, rain);
        outScaleMult = 1.05;
        outDensityMult = 1.10;
    } else if (genus == 2) {
        // Stratocumulus / Nimbostratus: wide, lower rolling overcast blanket sheets
        outAltMin = max(130.0, baseAlt * 0.78);
        outAltMax = outAltMin + clamp(baseThick * mix(0.75, 1.15, rain), 44.0, 130.0);
        outScaleMult = 2.25;
        outDensityMult = mix(0.92, 1.45, rain);
    } else if (genus == 3) {
        // Altocumulus: elevated mid-tropospheric mackerel-sky cellular wavelets
        outAltMin = max(baseAlt + 125.0, 350.0);
        outAltMax = outAltMin + clamp(baseThick * 0.85, 52.0, 110.0);
        outScaleMult = 0.78;
        outDensityMult = 0.85;
    } else if (genus == 4) {
        // Cirrus / Cirrostratus: GIANT high-altitude stratospheric ice-crystal ribbons (3.6x horizontal span!)
        outAltMin = max(baseAlt + 250.0, 535.0);
        outAltMax = outAltMin + clamp(baseThick * 1.10, 80.0, 145.0);
        outScaleMult = 3.60;
        outDensityMult = 0.40;
    } else if (genus == 5) {
        // Cumulonimbus (Storm Anvil / Incus): massive towering vertical supercell from low base to tropopause
        outAltMin = max(125.0, baseAlt * 0.72);
        outAltMax = outAltMin + clamp(baseThick * 3.10 + thunder * 90.0, 210.0, 440.0);
        outScaleMult = 1.65;
        outDensityMult = 1.55;
    } else {
        // Genus 0 lower storm/weather deck: lowers slightly & thickens vertically as storms form
        outAltMin = mix(baseAlt, max(135.0, baseAlt * 0.76), clamp(rain * 0.7 + thunder * 0.3, 0.0, 1.0));
        outAltMax = outAltMin + mix(baseThick * 1.35, clamp(baseThick * 2.9, 190.0, 390.0), max(thunder, rain * 0.55));
        outScaleMult = mix(1.20, 1.95, rain);
        outDensityMult = mix(1.05, 1.48, max(rain, thunder));
    }
}

float cloudHeightProfile(float h, int genus, float rain, float thunder, out float anvilExpand) {
    anvilExpand = 0.0;
    if (genus == 1) {
        // Cumulus: sharp flat convective base, boiling stacked cauliflower turrets
        return smoothstep(0.0, 0.10, h) * smoothstep(1.0, 0.48, h);
    }
    if (genus == 2) {
        // Stratocumulus / Nimbostratus: broad continuous flat sheet
        float virgaBase = (rain > 0.25) ? smoothstep(-0.18, 0.08, h) * (0.38 * rain) : 0.0;
        return max(virgaBase, smoothstep(0.0, 0.09, h) * smoothstep(0.92, 0.30, h));
    }
    if (genus == 3) {
        // Altocumulus: compact mid-deck cellular cushion layer
        return smoothstep(0.12, 0.34, h) * smoothstep(0.96, 0.62, h);
    }
    if (genus == 4) {
        // Cirrus: ethereal high ice streak profile
        return smoothstep(0.10, 0.38, h) * smoothstep(1.0, 0.58, h);
    }
    if (genus == 5) {
        // Cumulonimbus: dense low storm wall + rising updraft column + GIANT flat spreading tropopause anvil!
        float column = smoothstep(0.03, 0.11, h) * smoothstep(0.98, 0.80, h);
        float anvilDisk = smoothstep(0.68, 0.82, h) * smoothstep(1.0, 0.90, h);
        anvilExpand = anvilDisk * (0.48 + 0.18 * thunder);
        float virga = (rain > 0.15) ? smoothstep(0.0, 0.06, h) * 0.15 : 0.0;
        return max(max(column, anvilDisk * 0.95), virga);
    }
    return smoothstep(0.0, 0.12, h) * smoothstep(1.0, 0.58, h);
}

// Samples WMO cloud optical extinction at 3D world position p inside [altMin, altMax]
float sampleCloudDensity(vec3 p, float altMin, float altMax, int genus, float coverage, float clustering, float scale, float scaleMult, float timeSec, bool detailErosion, out float outHeightFrac, out int outEffGenus) {
    const float R_EARTH = 637100.0;
    vec3 planetCenter = vec3(camera.camPos.x, 64.0 - R_EARTH, camera.camPos.z);
    float altAtP = length(p - planetCenter) - R_EARTH + 64.0;
    float h = clamp((altAtP - altMin) / max(1.0, altMax - altMin), 0.0, 1.0);
    outHeightFrac = h;

    float dayPhase = getDayPhaseRad();
    float rain = getFluidRainStrength();
    float thunder = getCloudThunderStrength();
    vec2 windDir = normalize(vec2(0.91, -0.41) + vec2(sin(dayPhase), cos(dayPhase)) * 0.24);
    float windSpeed = mix(2.35, 3.45, 0.5 - 0.5 * cos(dayPhase)) * (1.0 + rain * 0.55 + thunder * 0.75);
    vec2 windVec = windDir * (timeSec * windSpeed);
    float effScale = max(0.30, scale * scaleMult);
    float invScale = 1.0 / effScale;

    // Synoptic weather clustering field (slow broad fronts)
    vec2 clusterXZ = (p.xz + windVec * 0.45) * (0.0020 * invScale);
    vec2 clusterMorph = vec2(-timeSec * 0.014, timeSec * 0.011);
    float macro0 = volValueNoise2D(clusterXZ + clusterMorph);
    float macro1 = volValueNoise2D(clusterXZ * 2.15 + vec2(9.3, 4.7) - clusterMorph * 1.35);
    float weatherCluster = mix(0.55, macro0 * 0.68 + macro1 * 0.32, clustering);

    // Rain & Thunder physically drive synoptic sky coverage outward into overcast decks
    float weatherCovBoost = rain * 0.36 + thunder * 0.28;
    float effCov = clamp(coverage + weatherCovBoost, 0.05, 0.98);
    float localCoverage = clamp(effCov + (weatherCluster - 0.5) * mix(0.16, 0.74, clustering), 0.02, 0.99);

    int effGenus = genus;
    if (genus == 0) {
        if (thunder > 0.25 && weatherCluster > 0.46) {
            effGenus = 5; // Towering storm Cumulonimbus anvils during thunderstorms
        } else if (rain > 0.22) {
            effGenus = (weatherCluster > 0.68 && thunder > 0.05) ? 5 : 2; // Wide brooding gray Stratus/Nimbostratus rain deck
        } else if (weatherCluster > 0.76) {
            effGenus = 5; // Isolated distant anvil towers
        } else if (weatherCluster > 0.44) {
            effGenus = 1; // Classic billowing Cumulus fields
        } else {
            effGenus = 2; // Rolling Stratocumulus shelves
        }
    }
    outEffGenus = effGenus;

    float anvilExpand;
    float hGrad = cloudHeightProfile(h, effGenus, rain, thunder, anvilExpand);
    if (hGrad <= 0.001) {
        return 0.0;
    }

    vec2 shear = windDir * (h * h * mix(18.0, 74.0, (effGenus == 4 || effGenus == 5) ? 1.0 : 0.32));
    float buoyY = timeSec * ((effGenus == 5 || effGenus == 1) ? 0.58 : 0.20);
    vec3 q = (p + vec3(windVec.x + shear.x, -buoyY, windVec.y + shear.y)) * (0.0062 * invScale);

    float waveBandMask = 1.0;
    if (effGenus == 2) {
        // Stratocumulus / Nimbostratus: broad continuous flat sheets
        q.y *= 0.52;
        q.xz *= 0.68;
    } else if (effGenus == 3) {
        // Altocumulus: distinct mackerel-sky gravity wave bands perpendicular to wind!
        vec2 perpDir = vec2(-windDir.y, windDir.x);
        float waveArg = dot(q.xz, perpDir) * 7.5 + sin(dot(q.xz, windDir) * 3.2) * 1.4;
        waveBandMask = smoothstep(-0.35, 0.55, cos(waveArg));
        q.xz *= 1.48;
    } else if (effGenus == 4) {
        // Cirrus / Cirrostratus: HUGE swept jet-stream ice filaments & uncinus hooked tails!
        vec2 jet = vec2(dot(q.xz, windDir), dot(q.xz, vec2(-windDir.y, windDir.x)));
        float hook = sin(jet.x * 2.4 + timeSec * 0.015) * 0.35;
        q.xz = vec2(jet.x * 0.34, (jet.y + hook) * 2.65);
    }

    vec3 warpQ = vec3(
        cloudValueNoise3D(q * 0.72 + vec3(timeSec * 0.020, timeSec * 0.010, 0.0)) - 0.5,
        (cloudValueNoise3D(q * 0.85 + vec3(7.1, timeSec * 0.017, 3.4)) - 0.5) * (effGenus == 2 ? 0.30 : 0.68),
        cloudValueNoise3D(q * 0.72 + vec3(0.0, -timeSec * 0.013, -timeSec * 0.018)) - 0.5
    );
    vec3 qMorphed = q + warpQ * ((effGenus == 4) ? 0.85 : 0.65);

    // Streamlined Perlin-Worley synthesis (1 fast 2x2x2 Worley + 2 Value3D octaves instead of 3x 27-cell Worley loops)
    float perlinBase = cloudValueNoise3D(qMorphed) * 0.64 + cloudValueNoise3D(qMorphed * 2.13 + vec3(5.2, 1.3, 9.7)) * 0.36;
    float worleyWeight = (effGenus == 1 || effGenus == 5) ? 0.56 : ((effGenus == 3) ? 0.48 : ((effGenus == 2) ? 0.26 : 0.12));
    float cauliflower = (worleyWeight > 0.15)
    ? cloudWorley3D(qMorphed * 1.48 + vec3(-timeSec * 0.010, timeSec * 0.008, timeSec * 0.012))
    : perlinBase;

    float baseShape = clamp(mix(perlinBase, cauliflower, worleyWeight) * 1.15, 0.0, 1.0);

    // In Cumulonimbus anvils (h > 0.72), mushroom anvil spreads horizontally across wide sky area
    float shapeWithProfile = baseShape * hGrad * waveBandMask;
    if (effGenus == 5 && anvilExpand > 0.01) {
        shapeWithProfile = max(shapeWithProfile, mix(perlinBase, 0.78, 0.35) * anvilExpand * 1.55);
    }

    float threshold = clamp(1.0 - (localCoverage + anvilExpand), 0.04, 0.90);
    float edgeSoftness = (effGenus == 4) ? 0.38 : ((effGenus == 1 || effGenus == 5) ? 0.26 : 0.34);
    float rawCloud = smoothstep(threshold, min(0.99, threshold + edgeSoftness), shapeWithProfile);
    if (rawCloud <= 0.002) {
        return 0.0;
    }

    if (detailErosion) {
        vec3 erodeFlow = vec3(timeSec * 0.024, timeSec * 0.014, -timeSec * 0.019);
        float detailF = cloudValueNoise3D(qMorphed * 5.4 - erodeFlow * 1.25);
        float rimCrumble = mix(0.18, 0.44, 1.0 - smoothstep(0.05, 0.50, rawCloud));
        rawCloud = clamp(rawCloud - (1.0 - detailF) * rimCrumble, 0.0, 1.0);
    }

    // Virga precipitation curtains dangling slightly below storm cloud bases
    if (detailErosion && rain > 0.25 && (effGenus == 5 || effGenus == 2) && h < 0.14) {
        float virgaStreak = cloudValueNoise3D(vec3(p.xz * 0.065, p.y * 0.012 - timeSec * 0.6));
        rawCloud = max(rawCloud, virgaStreak * smoothstep(0.0, 0.10, h) * rain * 0.22);
    }

    return rawCloud;
}

// Fast 1-tap noise-only shadow density probe (eliminates 6x Worley loops per shaded cloud step!)
float sampleCloudShadowFast(vec3 p, float altMin, float altMax, float coverage, float scale, float scaleMult, float timeSec) {
    const float R_EARTH = 637100.0;
    vec3 planetCenter = vec3(camera.camPos.x, 64.0 - R_EARTH, camera.camPos.z);
    float altAtP = length(p - planetCenter) - R_EARTH + 64.0;
    float h = clamp((altAtP - altMin) / max(1.0, altMax - altMin), 0.0, 1.0);
    float hEnv = smoothstep(0.0, 0.12, h) * smoothstep(1.0, 0.52, h);
    if (hEnv <= 0.002) return 0.0;
    float invScale = 1.0 / max(0.30, scale * scaleMult);
    vec3 q = (p + vec3(timeSec * 2.5, 0.0, -timeSec * 1.1)) * (0.0062 * invScale);
    float n = cloudValueNoise3D(q) * 0.68 + cloudValueNoise3D(q * 2.1 + vec3(4.1, 1.7, 8.3)) * 0.32;
    float thr = clamp(1.0 - coverage, 0.06, 0.88);
    return smoothstep(thr, min(0.99, thr + 0.30), n * hEnv * 1.15);
}

vec3 shadeCloudScatter(vec3 p, float hFrac, float stepDens, vec3 rayDir, vec3 sunDir, float twilight, float altMin, float altMax, int genus, int effGenus, float coverage, float clustering, float scale, float scaleMult, float densityScale, float timeSec) {
    float rain = getFluidRainStrength();
    float thunder = getCloudThunderStrength();
    float flash = getCloudLightningFlash();

    float effCov = clamp(coverage + rain * 0.36 + thunder * 0.28, 0.05, 0.98);
    float sd0 = sampleCloudShadowFast(p + sunDir * 28.0, altMin, altMax, effCov, scale, scaleMult, timeSec);
    float sd1 = sampleCloudShadowFast(p + sunDir * 96.0, altMin, altMax, effCov, scale, scaleMult, timeSec);
    float sunOptical = (sd0 * 0.036 + sd1 * 0.058) * densityScale;

    float cosTheta = dot(rayDir, sunDir);
    float hgFwd = evaluateHenyeyGreensteinPhase(cosTheta, (effGenus == 4) ? 0.84 : 0.74);
    float hgBack = evaluateHenyeyGreensteinPhase(cosTheta, -0.26);
    float phase = mix(hgBack, hgFwd, 0.74) * 3.4 + 0.16;

    // Beer-Lambert + Schneider multi-scattering powder
    float beer = exp(-sunOptical * mix(1.65, 2.35, rain * 0.6 + thunder * 0.4));
    float powder = 1.0 - exp(-sunOptical * 2.2 + 0.12);
    float directTrans = mix(beer, beer * powder * 2.0, (effGenus == 4) ? 0.25 : 0.55);

    // Storm sky attenuates sunlight & shifts clouds toward brooding slate-gray underbellies!
    float stormOvercast = clamp(rain * 0.68 + thunder * 0.32, 0.0, 1.0);
    vec3 noonSunCol = vec3(3.15, 2.98, 2.75);
    vec3 sunsetSunCol = vec3(3.40, 1.05, 0.36);
    vec3 sunCol = mix(noonSunCol, sunsetSunCol, clamp(twilight * 1.15, 0.0, 1.0))
    * smoothstep(-0.08, 0.16, sunDir.y)
    * max(0.28, camera.sunDirection.w)
    * mix(1.0, 0.28, stormOvercast);

    float dayVis = smoothstep(-0.20, 0.25, sunDir.y);
    vec3 clearTop = mix(vec3(0.05, 0.07, 0.14), vec3(0.74, 0.86, 1.06), dayVis);
    vec3 clearBot = mix(vec3(0.02, 0.03, 0.06), vec3(0.28, 0.35, 0.48), dayVis);
    vec3 stormBot = mix(vec3(0.012, 0.015, 0.024), vec3(0.09, 0.105, 0.13), dayVis);
    vec3 stormTop = mix(vec3(0.03, 0.038, 0.06), vec3(0.32, 0.36, 0.44), dayVis);

    vec3 topAmb = mix(clearTop, stormTop, (effGenus == 5 || effGenus == 2) ? max(stormOvercast, 0.48) : stormOvercast * 0.75);
    vec3 botAmb = mix(clearBot, stormBot, (effGenus == 5 || effGenus == 2) ? max(stormOvercast, 0.62) : stormOvercast * 0.82);
    vec3 ambCol = mix(botAmb, topAmb, mix(0.18, 1.0, hFrac));

    // Synchronized volumetric intra-cloud lightning flash glow!
    vec3 lightningGlow = vec3(0.0);
    if (flash > 0.01 && effGenus != 4) {
        float cellBurst = cloudValueNoise3D(p * 0.0085 + vec3(timeSec * 0.4, 0.0, timeSec * 0.3));
        float innerMask = smoothstep(0.25, 0.82, cellBurst) * mix(0.55, 1.35, 1.0 - abs(hFrac - 0.38));
        lightningGlow = vec3(1.55, 1.92, 3.15) * (flash * innerMask * 2.4);
    }

    vec3 moonDir = -sunDir;
    float moonPhaseVis = smoothstep(-0.04, 0.18, moonDir.y);
    vec3 moonLit = vec3(0.16, 0.24, 0.42) * moonPhaseVis * (0.45 + 0.55 * evaluateHenyeyGreensteinPhase(dot(rayDir, moonDir), 0.55)) * exp(-sunOptical * 0.75) * mix(1.0, 0.35, stormOvercast);

    return sunCol * directTrans * phase + ambCol + moonLit + lightningGlow;
}

void raymarchCloudStratum(
    vec3 origin, vec3 rayDir, vec3 sunDir, float twilight,
    int stratumGenus, float altMin, float altMax, float scaleMult, float densityMult,
    float coverage, float clustering, float scale, float densityScl, float timeSec,
    bool isPrimaryRay, bool isSpecRefl, float ditherNoise, float maxHitT,
    inout vec3 accumLight, inout float trans
) {
    float tEnter, tExit;
    if (!intersectCloudShell(origin, rayDir, altMin, altMax, tEnter, tExit)) {
        return;
    }
    if (tEnter >= maxHitT - 0.5) {
        return;
    }
    tExit = min(tExit, maxHitT);
    if (tExit <= tEnter + 0.5) {
        return;
    }

    // Skip volumetric cloud raymarching entirely on indirect diffuse GI bounce miss rays!
    if (!isPrimaryRay && !isSpecRefl) {
        return;
    }

    float maxSpan = (stratumGenus == 4) ? 2400.0 : 1900.0;
    int steps = isPrimaryRay ? ((stratumGenus == 4) ? 7 : 18) : 6;
    float marchDist = min(tExit - tEnter, isPrimaryRay ? maxSpan : 1000.0);
    if (marchDist <= 1.0) {
        return;
    }

    float dt = marchDist / float(steps);
    float t = tEnter + dt * ditherNoise;
    float tEnd = tEnter + marchDist;
    float hazeDistRef = tEnter + marchDist * 0.35;
    float horizonFade = exp(-max(0.0, hazeDistRef - 460.0) * 0.00048);

    vec3 stratumLight = vec3(0.0);
    float stratumTrans = 1.0;

    for (int i = 0; i < steps && t < tEnd; i++) {
        vec3 p = origin + rayDir * t;
        float hFrac;
        int effGenus;
        float dens = sampleCloudDensity(p, altMin, altMax, stratumGenus, coverage, clustering, scale, scaleMult, timeSec, isPrimaryRay, hFrac, effGenus);
        if (dens > 0.002) {
            float sigma = dens * densityScl * densityMult * 0.055;
            vec3 stepLight = shadeCloudScatter(p, hFrac, dens, rayDir, sunDir, twilight, altMin, altMax, stratumGenus, effGenus, coverage, clustering, scale, scaleMult, densityScl * densityMult, timeSec);
            float stepTrans = exp(-sigma * dt);
            vec3 integ = stepLight * (1.0 - stepTrans);
            stratumLight += stratumTrans * integ;
            stratumTrans *= stepTrans;
            if (stratumTrans < 0.02) {
                stratumTrans = 0.0;
                break;
            }
            t += dt;
        } else {
            // Empty-space acceleration outside cloud billows
            t += dt * 1.45;
        }
    }

    if (stratumTrans < 0.998) {
        float effAlpha = (1.0 - stratumTrans) * clamp(horizonFade, 0.08, 1.0);
        accumLight += trans * stratumLight * clamp(horizonFade, 0.08, 1.0);
        trans *= (1.0 - effAlpha);
    }
}

vec3 evaluateVolumetricClouds(vec3 origin, vec3 rayDir, vec3 sunDir, vec3 skyBase, float twilight, bool isPrimaryRay, bool isSpecRefl, float ditherNoise, float maxHitT) {
    float baseAlt = getCloudAltitude();
    float baseThick = getCloudThickness();
    float coverage = getCloudCoverage();
    float densityScl = getCloudDensity();
    float clustering = getCloudClustering();
    float scale = getCloudScale();
    int genus = getCloudGenus();
    float timeSec = getCloudTimeSec();
    float rain = getFluidRainStrength();
    float thunder = getCloudThunderStrength();

    vec3 accumLight = vec3(0.0);
    float trans = 1.0;

    if (genus == 0) {
        // True Multi-Stratum Atmosphere:
        //  1) Lower Weather Deck (Cumulus -> Storm Gray Stratus -> Towering Cumulonimbus Anvils)
        float lowMin, lowMax, lowScale, lowDens;
        resolveCloudGenusStratum(0, baseAlt, baseThick, rain, thunder, lowMin, lowMax, lowScale, lowDens);
        raymarchCloudStratum(origin, rayDir, sunDir, twilight, 0, lowMin, lowMax, lowScale, lowDens,
            coverage, clustering, scale, densityScl, timeSec, isPrimaryRay, isSpecRefl, ditherNoise, maxHitT, accumLight, trans);

        //  2) High-Altitude Giant Cirrus Ice Stratum visible above/between lower weather bands!
        if (trans > 0.03 && isPrimaryRay) {
            float hiMin, hiMax, hiScale, hiDens;
            resolveCloudGenusStratum(4, baseAlt, baseThick, rain, thunder, hiMin, hiMax, hiScale, hiDens);
            raymarchCloudStratum(origin, rayDir, sunDir, twilight, 4, hiMin, hiMax, hiScale, hiDens,
                clamp(coverage * 0.85, 0.15, 0.80), clustering, scale, densityScl, timeSec, true, false, ditherNoise, maxHitT, accumLight, trans);
        }
    } else {
        float altMin, altMax, sMult, dMult;
        resolveCloudGenusStratum(genus, baseAlt, baseThick, rain, thunder, altMin, altMax, sMult, dMult);
        raymarchCloudStratum(origin, rayDir, sunDir, twilight, genus, altMin, altMax, sMult, dMult,
            coverage, clustering, scale, densityScl, timeSec, isPrimaryRay, isSpecRefl, ditherNoise, maxHitT, accumLight, trans);
    }

    if (trans > 0.998) {
        return skyBase;
    }
    return accumLight + skyBase * trans;
}

vec3 evaluateVoxelCloudStratum(vec3 origin, vec3 rayDir, vec3 sunDir, vec3 skyBase, float twilight, int stratumGenus, float altMin, float altMax, float scaleMult, float densityMult, float coverage, float clustering, float scale, float densityScl, float timeSec, float maxHitT) {
    float rain = getFluidRainStrength();
    float thunder = getCloudThunderStrength();
    float flash = getCloudLightningFlash();

    float tEnter, tExit;
    if (!intersectCloudShell(origin, rayDir, altMin, altMax, tEnter, tExit)) {
        return skyBase;
    }
    tEnter = max(0.0, tEnter);
    if (tEnter >= maxHitT - 0.5) {
        return skyBase;
    }
    tExit = min(min(tExit, tEnter + 2400.0), maxHitT);
    if (tExit <= tEnter + 0.5) {
        return skyBase;
    }

    // Per-genus crisp 3D Voxel grid dimensions so every cloud type is unmistakably distinct even in Voxel mode!
    float cellXZ = ((stratumGenus == 4) ? 28.0 : (stratumGenus == 2 ? 20.0 : 11.0)) * clamp(scale * mix(1.0, scaleMult, 0.35), 0.4, 3.2);
    float cellY = (stratumGenus == 4) ? 5.0 : ((stratumGenus == 2) ? 7.0 : 8.5);
    vec3 cellSize = vec3(cellXZ, cellY, cellXZ);

    vec3 startPos = origin + rayDir * (tEnter + 0.05);
    vec3 pGrid = startPos / cellSize;
    ivec3 vox = ivec3(floor(pGrid));
    ivec3 stepDir = ivec3(
        (rayDir.x >= 0.0) ? 1 : -1,
        (rayDir.y >= 0.0) ? 1 : -1,
        (rayDir.z >= 0.0) ? 1 : -1);

    vec3 safeInv = vec3(
        (abs(rayDir.x) > 1e-6) ? (1.0 / rayDir.x) : 1e6,
        (abs(rayDir.y) > 1e-6) ? (1.0 / rayDir.y) : 1e6,
        (abs(rayDir.z) > 1e-6) ? (1.0 / rayDir.z) : 1e6);
    vec3 tDelta = abs(cellSize * safeInv);
    vec3 nextBound = vec3(
        (float(vox.x + (stepDir.x > 0 ? 1 : 0))) * cellSize.x,
        (float(vox.y + (stepDir.y > 0 ? 1 : 0))) * cellSize.y,
        (float(vox.z + (stepDir.z > 0 ? 1 : 0))) * cellSize.z);
    vec3 tMax = (nextBound - origin) * safeInv;
    tMax = mix(tMax, vec3(1e9), lessThanEqual(abs(rayDir), vec3(1e-6)));

    vec3 faceNormal = normalize(-rayDir);
    float tCurr = tEnter;
    const int MAX_DDA_STEPS = 56;

    for (int i = 0; i < MAX_DDA_STEPS; i++) {
        vec3 vCenter = (vec3(vox) + vec3(0.5)) * cellSize;
        if (vCenter.y >= altMin - cellY * 0.5 && vCenter.y <= altMax + cellY * 0.5) {
            float hFrac;
            int effGenus;
            float d = sampleCloudDensity(vCenter, altMin, altMax, stratumGenus, coverage, clustering, scale, scaleMult, timeSec, false, hFrac, effGenus);
            if (d > ((stratumGenus == 4) ? 0.10 : 0.14)) {
                float sunOccl = 0.0;
                float uH;
                int uG;
                sunOccl += sampleCloudDensity(vCenter + sunDir * cellXZ * 1.6, altMin, altMax, stratumGenus, coverage, clustering, scale, scaleMult, timeSec, false, uH, uG);
                sunOccl += sampleCloudDensity(vCenter + sunDir * cellXZ * 3.6, altMin, altMax, stratumGenus, coverage, clustering, scale, scaleMult, timeSec, false, uH, uG);
                float selfShadow = exp(-sunOccl * densityScl * densityMult * 1.15);

                float stormDark = clamp(rain * 0.65 + thunder * 0.35, 0.0, 1.0);
                float dayVis = smoothstep(-0.20, 0.25, sunDir.y);
                float ndl = max(0.0, dot(faceNormal, sunDir));
                float faceShade = mix(0.42, 1.0, ndl) * mix(0.68, 1.0, max(0.0, faceNormal.y * 0.5 + 0.5));
                float topBright = mix(0.62, 1.0, hFrac);

                vec3 sunTint = mix(vec3(2.25, 2.15, 2.02), vec3(2.55, 0.94, 0.38), clamp(twilight * 1.15, 0.0, 1.0))
                * max(0.25, camera.sunDirection.w) * dayVis * selfShadow * mix(1.0, 0.35, stormDark);
                vec3 clearAmb = mix(vec3(0.08, 0.11, 0.20), vec3(0.56, 0.65, 0.82), dayVis);
                vec3 stormAmb = mix(vec3(0.03, 0.035, 0.05), vec3(0.22, 0.25, 0.30), dayVis);
                vec3 ambTint = mix(clearAmb, stormAmb, (effGenus == 5 || effGenus == 2) ? max(stormDark, 0.50) : stormDark * 0.8);

                vec3 voxFlash = vec3(0.0);
                if (flash > 0.01 && stratumGenus != 4) {
                    float fCell = cloudHash31(vec3(vox) * 0.21 + vec3(floor(timeSec * 3.0)));
                    voxFlash = vec3(1.1, 1.4, 2.4) * (flash * smoothstep(0.35, 0.9, fCell));
                }

                vec3 voxelCol = (sunTint * (0.35 + 0.65 * faceShade) * topBright + ambTint * (0.64 + 0.36 * max(0.0, faceNormal.y)))
                * clamp(0.72 + 0.28 * d, 0.72, 1.12) + voxFlash;
                float alpha = clamp(d * densityScl * densityMult * ((stratumGenus == 4) ? 0.52 : 0.95), 0.18, 0.97)
                * exp(-max(0.0, tCurr - 460.0) * 0.00048);
                return mix(skyBase, voxelCol, alpha);
            }
        }

        if (tMax.x < tMax.y && tMax.x < tMax.z) {
            tCurr = tMax.x;
            tMax.x += tDelta.x;
            vox.x += stepDir.x;
            faceNormal = vec3(-float(stepDir.x), 0.0, 0.0);
        } else if (tMax.y < tMax.z) {
            tCurr = tMax.y;
            tMax.y += tDelta.y;
            vox.y += stepDir.y;
            faceNormal = vec3(0.0, -float(stepDir.y), 0.0);
        } else {
            tCurr = tMax.z;
            tMax.z += tDelta.z;
            vox.z += stepDir.z;
            faceNormal = vec3(0.0, 0.0, -float(stepDir.z));
        }
        if (tCurr > tExit) {
            break;
        }
    }
    return skyBase;
}

vec3 evaluateVoxelClouds(vec3 origin, vec3 rayDir, vec3 sunDir, vec3 skyBase, float twilight, float maxHitT) {
    float baseAlt = getCloudAltitude();
    float baseThick = getCloudThickness();
    float coverage = getCloudCoverage();
    float densityScl = getCloudDensity();
    float clustering = getCloudClustering();
    float scale = getCloudScale();
    int genus = getCloudGenus();
    float timeSec = getCloudTimeSec();
    float rain = getFluidRainStrength();
    float thunder = getCloudThunderStrength();

    if (genus == 0) {
        // High stratospheric Cirrus voxel streaks first (background), then lower Storm/Cumulus voxel deck!
        float hiMin, hiMax, hiScale, hiDens;
        resolveCloudGenusStratum(4, baseAlt, baseThick, rain, thunder, hiMin, hiMax, hiScale, hiDens);
        vec3 res = evaluateVoxelCloudStratum(origin, rayDir, sunDir, skyBase, twilight, 4, hiMin, hiMax, hiScale, hiDens,
            clamp(coverage * 0.85, 0.15, 0.80), clustering, scale, densityScl, timeSec, maxHitT);

        float lowMin, lowMax, lowScale, lowDens;
        resolveCloudGenusStratum(0, baseAlt, baseThick, rain, thunder, lowMin, lowMax, lowScale, lowDens);
        return evaluateVoxelCloudStratum(origin, rayDir, sunDir, res, twilight, 0, lowMin, lowMax, lowScale, lowDens,
            coverage, clustering, scale, densityScl, timeSec, maxHitT);
    }

    float altMin, altMax, sMult, dMult;
    resolveCloudGenusStratum(genus, baseAlt, baseThick, rain, thunder, altMin, altMax, sMult, dMult);
    return evaluateVoxelCloudStratum(origin, rayDir, sunDir, skyBase, twilight, genus, altMin, altMax, sMult, dMult,
        coverage, clustering, scale, densityScl, timeSec, maxHitT);
}

// Evaluates how much a sky ray passes through opaque clouds vs cloud apertures/fringes for crepuscular godrays
float evaluateCloudDeckCrepuscularAtten(vec3 origin, vec3 rayDir, float jitter) {
    int cType = getCloudType();
    if (cType == 2 || isEndDimension() || isNetherDimension()) {
        return 1.0;
    }
    int genus = getCloudGenus();
    float altMin, altMax, sMult, dMult;
    resolveCloudGenusStratum(genus, getCloudAltitude(), getCloudThickness(), getFluidRainStrength(), getCloudThunderStrength(),
        altMin, altMax, sMult, dMult);
    float tEnter, tExit;
    if (!intersectCloudShell(origin, rayDir, altMin, altMax, tEnter, tExit)) {
        return 1.0;
    }
    float marchDist = min(tExit - tEnter, 950.0);
    if (marchDist <= 1.0) {
        return 1.0;
    }

    float coverage = getCloudCoverage();
    float densityScl = getCloudDensity();
    float clustering = getCloudClustering();
    float scale = getCloudScale();
    float timeSec = getCloudTimeSec();

    const int STEPS = 4;
    float dt = marchDist / float(STEPS);
    float tau = 0.0;
    float unusedH;
    int unusedG;
    for (int i = 0; i < STEPS; i++) {
        float t = tEnter + (float(i) + jitter) * dt;
        vec3 p = origin + rayDir * t;
        float d = sampleCloudDensity(p, altMin, altMax, genus, coverage, clustering, scale, sMult, timeSec, false, unusedH, unusedG);
        tau += d * densityScl * dMult * 0.048 * dt;
    }
    float viewTrans = exp(-tau);
    return clamp(viewTrans * (1.0 + 0.55 * (1.0 - viewTrans) * viewTrans), 0.04, 1.15);
}

vec3 evaluateAtmosphereCloudsDepth(vec3 origin, vec3 rayDir, vec3 sunDir, vec3 skyBase, float twilight, bool isPrimaryRay, bool isSpecRefl, float ditherNoise, float maxHitT) {
    int cType = getCloudType();
    if (cType == 2 || isEndDimension() || isNetherDimension()) {
        return skyBase;
    }
    if (cType == 1) {
        return evaluateVoxelClouds(origin, rayDir, sunDir, skyBase, twilight, maxHitT);
    }
    return evaluateVolumetricClouds(origin, rayDir, sunDir, skyBase, twilight, isPrimaryRay, isSpecRefl, ditherNoise, maxHitT);
}

vec3 evaluateAtmosphereClouds(vec3 origin, vec3 rayDir, vec3 sunDir, vec3 skyBase, float twilight, bool isPrimaryRay, bool isSpecRefl, float ditherNoise) {
    return evaluateAtmosphereCloudsDepth(origin, rayDir, sunDir, skyBase, twilight, isPrimaryRay, isSpecRefl, ditherNoise, 1e9);
}


#endif // JING_HWRT_CLOUDS_WMO_GLSL
