// =============================================================================
// JingZero HWRT Module: Volumetric Aerial Perspective, Height Fog & Mie Phase
// =============================================================================
#ifndef JING_HWRT_AERIAL_ATMO_GLSL
#define JING_HWRT_AERIAL_ATMO_GLSL

// -----------------------------------------------------------------------------
// Volumetric Aerial Perspective, Height Fog & Mie Scattering Helpers
// -----------------------------------------------------------------------------

// Overflow-proof analytical integral of exponential density exp(-(y - refHeight) / scaleHeight) along ray segment
float evaluateExponentialHeightOpticalDepth(float yCam, float yHit, float refHeight, float scaleHeight, float effDist) {
    float h0 = clamp((yCam - refHeight) / scaleHeight, -1.5, 18.0);
    float h1 = clamp((yHit - refHeight) / scaleHeight, -1.5, 18.0);
    float dh = h1 - h0;
    float avgFactor = (abs(dh) > 1e-3)
    ? ((exp(-h0) - exp(-h1)) / dh)
    : exp(-0.5 * (h0 + h1));
    return effDist * max(0.0, avgFactor);
}

float volValueNoise2D(vec2 p);

// Physically-grounded Aerial Perspective + Valley Height Fog + Subtle Mie Sun Scattering.
// Strictly gated by Minecraft UV2 skyLight so dark caves never glow with surface fog.
vec3 applyVolumetricAerialPerspective(
    vec3 sceneRadiance,
    vec3 camPos,
    vec3 rayDir,
    float hitT,
    float rayMaxDist,
    vec3 sunDir,
    float skyLight) {
    if (hitT >= rayMaxDist - 0.5) {
        return sceneRadiance;
    }

    // The End: pure galactic purple depth veil from actual skyboxEndSampler panorama (NO Overworld white sun Mie cone!)
    if (isEndDimension()) {
        float effEndDist = max(0.0, hitT - 12.0);
        if (effEndDist <= 0.01) {
            return sceneRadiance;
        }
        float unusedTw;
        vec3 endHorizonSample = samplePanoramicSky(normalize(vec3(rayDir.x, 0.0, rayDir.z)), sunDir, 6.0, unusedTw);
        vec3 endFogCol = endHorizonSample * 0.28 + vec3(0.015, 0.007, 0.032);
        float sigmaEnd = max(camera.skyZenith.w * 0.45, 0.0012);
        if (isDhVolumetricFlowSeamless()) {
            vec3 hitPosEnd = camPos + rayDir * hitT;
            float tEnd = getCloudTimeSec();
            float wisp = volValueNoise2D(hitPosEnd.xz * 0.0085 + vec2(tEnd * 0.14, -tEnd * 0.10))
            * volValueNoise2D(hitPosEnd.xz * 0.019 - vec2(tEnd * 0.09, tEnd * 0.11));
            sigmaEnd *= mix(0.76, 1.38, wisp);
            endFogCol *= mix(0.88, 1.24, wisp);
        }
        float endFog = clamp(1.0 - exp(-effEndDist * sigmaEnd), 0.0, 0.46);
        return mix(sceneRadiance, endFogCol, endFog);
    }

    // The Nether: warm volcanic basalt / crimson depth haze
    if (isNetherDimension()) {
        float effNethDist = max(0.0, hitT - 4.0);
        if (effNethDist <= 0.01) {
            return sceneRadiance;
        }
        vec3 nethColor = jzSrgbToLinear(clamp(camera.skyHorizon.rgb, vec3(0.02), vec3(1.0))) * 0.45 + vec3(0.14, 0.035, 0.015);
        float sigmaNeth = max(camera.skyZenith.w * 1.4, 0.0045);
        if (isDhVolumetricFlowSeamless()) {
            vec3 hitPosN = camPos + rayDir * hitT;
            float tN = getCloudTimeSec();
            float ash = volValueNoise2D(hitPosN.xz * 0.018 + vec2(tN * 0.22, -tN * 0.16) + hitPosN.y * 0.012);
            sigmaNeth *= mix(0.78, 1.34, ash);
            nethColor *= mix(0.90, 1.22, ash);
        }
        float nethFog = clamp(1.0 - exp(-effNethDist * sigmaNeth), 0.0, 0.74);
        return mix(sceneRadiance, nethColor, nethFog);
    }

    float skyGate = smoothstep(0.02, 0.35, skyLight);
    if (skyGate <= 0.001) {
        return sceneRadiance;
    }

    float effDist = max(0.0, hitT - 4.0);
    if (effDist <= 0.001) {
        return sceneRadiance;
    }

    float yCam = camPos.y;
    float yHit = camPos.y + rayDir.y * hitT;

    float twilight;
    vec3 skyFogDir = normalize(vec3(rayDir.x, max(rayDir.y, 0.015), rayDir.z));
    vec3 skySample = samplePanoramicSky(skyFogDir, sunDir, 6.5, twilight);

    float dayWeight = smoothstep(-0.20, 0.24, sunDir.y);
    float nightWeight = smoothstep(0.12, -0.18, sunDir.y);

    // Subtle biome sky tinting from CameraUBO while preserving HDR sunset/skybox lighting
    vec3 linearHor = jzSrgbToLinear(camera.skyHorizon.rgb);
    vec3 linearZen = jzSrgbToLinear(camera.skyZenith.rgb);
    vec3 biomeSkyTint = mix(linearHor, linearZen, clamp(max(rayDir.y, 0.0) * 1.8, 0.0, 1.0));
    vec3 aerialColor = mix(skySample, biomeSkyTint * 0.55 + skySample * 0.45, 0.16 * dayWeight);

    // Subtle baseline forward Henyey-Greenstein Mie atmospheric haze (true 3D volumetric sun/moon shafts are ray-marched in raygen)
    float cosTheta = dot(rayDir, sunDir);
    float gSun = 0.72;
    float hgSun = ((1.0 - gSun * gSun) * (0.25 / PI)) * jzInvPow15(max(0.05, 1.0 + gSun * gSun - 2.0 * gSun * cosTheta));
    float sunVis = smoothstep(-0.05, 0.14, sunDir.y) * clamp(camera.sunDirection.w, 0.0, 1.2);
    vec3  mieTint = mix(vec3(1.05, 0.96, 0.82), vec3(1.40, 0.44, 0.12), clamp(twilight * 1.15, 0.0, 1.0));
    vec3  mieGlow = mieTint * hgSun * 0.35 * sunVis;

    // Subtle baseline nocturnal lunar haze
    float cosMoon = dot(rayDir, -sunDir);
    float gMoon = 0.65;
    float hgMoon = ((1.0 - gMoon * gMoon) * (0.25 / PI)) * jzInvPow15(max(0.07, 1.0 + gMoon * gMoon - 2.0 * gMoon * cosMoon));
    mieGlow += vec3(0.45, 0.62, 0.95) * hgMoon * 0.06 * nightWeight;

    // Layer 1: Large-scale atmospheric Rayleigh/Mie aerial perspective
    float sigmaAir = max(camera.skyZenith.w * 1.8, 0.0014);
    float tauAir = max(0.06 * effDist * sigmaAir,
        evaluateExponentialHeightOpticalDepth(yCam, yHit, 62.0, 185.0, effDist) * sigmaAir);

    // Layer 2: Low-lying valley mist (stronger at dawn/dusk, fading naturally at high alpine snowy peaks)
    float sigmaMist = mix(0.0012, 0.0036, twilight) * mix(0.28, 1.0, dayWeight);
    if (isDhVolumetricFlowSeamless()) {
        // Seamless world-space wind-advected gas/mist wisps bridging loaded chunks -> 8,192m DH horizon
        float tGas = getCloudTimeSec();
        float rainBoost = 1.0 + getFluidRainStrength() * 0.75;
        vec2 midXZ = (camPos.xz + (camPos.xz + rayDir.xz * min(effDist, 2048.0))) * 0.5;
        vec2 windDir = vec2(0.28, -0.14);
        float gas0 = volValueNoise2D(midXZ * 0.0045 - windDir * (tGas * 0.25));
        float gas1 = volValueNoise2D(midXZ * 0.0130 - windDir * (tGas * 0.55) + vec2(17.3, 9.1));
        float gasWisp = mix(0.62, 1.48, gas0 * 0.65 + gas1 * 0.35);
        sigmaMist *= gasWisp * rainBoost;
    }
    float tauMist = evaluateExponentialHeightOpticalDepth(yCam, yHit, 63.0, 16.0, effDist) * sigmaMist;

    float tauTotal = (tauAir + tauMist) * skyGate;
    float fogAmount = clamp(1.0 - exp(-tauTotal), 0.0, 0.80);

    vec3 fogInScatter = aerialColor + mieGlow;
    return mix(sceneRadiance, fogInScatter, fogAmount);
}


// -----------------------------------------------------------------------------
// 3D Volumetric Sun & Moon Crepuscular Light Shafts (Descending Atmospheric God Rays)
// -----------------------------------------------------------------------------

bool intersectCloudShell(vec3 origin, vec3 dir, float altMin, float altMax, out float tEnter, out float tExit);
void resolveCloudGenusStratum(int genus, float baseAlt, float baseThick, float rain, float thunder, out float outAltMin, out float outAltMax, out float outScaleMult, out float outDensityMult);
float sampleCloudDensity(vec3 p, float altMin, float altMax, int genus, float coverage, float clustering, float scale, float scaleMult, float timeSec, bool detailErosion, out float outHeightFrac, out int outEffGenus);

// Computes true 3D cloud-deck optical transmittance from samplePos along celDir (Sun or Moon)
// using the exact WMO volumetric / voxel cloud field so godrays break realistically through cloud gaps!
float evaluateCloudApertureShaft(vec3 samplePos, vec3 celDir, float timeSec) {
    int cType = getCloudType();
    if (cType == 2 || isEndDimension() || isNetherDimension() || celDir.y <= -0.04) {
        return 1.0;
    }
    int genus = getCloudGenus();
    float altMin, altMax, sMult, dMult;
    resolveCloudGenusStratum(genus, getCloudAltitude(), getCloudThickness(), getFluidRainStrength(), getCloudThunderStrength(),
        altMin, altMax, sMult, dMult);
    float tEnter, tExit;
    if (!intersectCloudShell(samplePos, celDir, altMin, altMax, tEnter, tExit)) {
        return 1.0;
    }
    float slabLen = min(tExit - tEnter, 520.0);
    if (slabLen <= 1.0) {
        return 1.0;
    }

    float coverage = getCloudCoverage();
    float densityScl = getCloudDensity() * dMult;
    float clustering = getCloudClustering();
    float scale = getCloudScale();

    const int SHADOW_TAPS = 3;
    float dt = slabLen / float(SHADOW_TAPS);
    float opticalDepth = 0.0;
    float unusedH;
    int unusedG;

    if (cType == 1) {
        float cellXZ = ((genus == 4) ? 28.0 : (genus == 2 ? 20.0 : 11.0)) * clamp(scale * mix(1.0, sMult, 0.35), 0.4, 3.2);
        float cellY = (genus == 4) ? 5.0 : ((genus == 2) ? 7.0 : 8.5);
        for (int i = 0; i < SHADOW_TAPS; i++) {
            float t = tEnter + (float(i) + 0.5) * dt;
            vec3 p = samplePos + celDir * t;
            vec3 voxelCenter = vec3(
                (floor(p.x / cellXZ) + 0.5) * cellXZ,
                (floor(p.y / cellY) + 0.5) * cellY,
                (floor(p.z / cellXZ) + 0.5) * cellXZ
            );
            float d = sampleCloudDensity(voxelCenter, altMin, altMax, genus, coverage, clustering, scale, sMult, timeSec, false, unusedH, unusedG);
            if (d > 0.14) {
                opticalDepth += d * densityScl * 0.065 * dt;
            }
        }
    } else {
        for (int i = 0; i < SHADOW_TAPS; i++) {
            float t = tEnter + (float(i) + 0.5) * dt;
            vec3 p = samplePos + celDir * t;
            float d = sampleCloudDensity(p, altMin, altMax, genus, coverage, clustering, scale, sMult, timeSec, false, unusedH, unusedG);
            opticalDepth += d * densityScl * 0.048 * dt;
        }
    }
    return clamp(exp(-opticalDepth), 0.0, 1.0);
}

float evaluateHenyeyGreensteinPhase(float cosTheta, float g) {
    float g2 = g * g;
    return ((1.0 - g2) * (0.25 / PI)) * jzInvPow15(max(0.008, 1.0 + g2 - 2.0 * g * cosTheta));
}


#endif // JING_HWRT_AERIAL_ATMO_GLSL
