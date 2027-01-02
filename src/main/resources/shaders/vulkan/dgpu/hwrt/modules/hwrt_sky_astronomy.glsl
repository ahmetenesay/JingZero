// =============================================================================
// JingZero HWRT Module: Panoramic Skyboxes, Astronomy & Hemisphere Irradiance
// =============================================================================
#ifndef JING_HWRT_SKY_ASTRONOMY_GLSL
#define JING_HWRT_SKY_ASTRONOMY_GLSL

// -----------------------------------------------------------------------------
// Shared HDR Skybox Panorama & Image-Based Lighting (IBL) Helpers
// -----------------------------------------------------------------------------

// Maps 3D normalized ray direction to 2D equirectangular UV [0, 1]
vec2 dirToEquirectangularUV(vec3 dir) {
    float phi = atan(dir.z, dir.x); // [-PI, PI]
    float theta = asin(clamp(dir.y, -1.0, 1.0)); // [-PI/2, PI/2]
    float u = phi / (2.0 * PI) + 0.5;
    float v = 0.5 - theta / PI;
    return vec2(u, v);
}

// Inverse equirectangular mapping: UV [0, 1]^2 -> unit 3D world direction
vec3 equirectangularUVToDir(vec2 uv) {
    float phi = (uv.x - 0.5) * (2.0 * PI);
    float theta = (0.5 - uv.y) * PI;
    float cosT = cos(theta);
    return vec3(cosT * cos(phi), sin(theta), cosT * sin(phi));
}

// Perceptual + chromatic energy metric (preserves saturated red magma, violet obsidian, cyan sculk & sky colors)
float computeLuminanceEnergy(vec3 linearRgb) {
    float luma = dot(max(linearRgb, vec3(0.0)), LUMA_WEIGHTS);
    float peak = max(linearRgb.r, max(linearRgb.g, linearRgb.b));
    return mix(luma, peak, 0.45);
}

// Soft-knee HDR contrast mask for skybox IBL: gently boosts brightest sky/cloud/horizon pixels & softly damps dark void
vec3 applySoftSkyHdrContrast(vec3 skyRad, float skyMean) {
    float lum = computeLuminanceEnergy(skyRad);
    float rel = lum / max(skyMean, 0.04);
    // Smooth C1 ramp around global mean: dark patches ease to 0.62x, bright sunlit clouds/horizon lift up to 1.42x
    float brightRamp = smoothstep(0.65, 2.20, rel);
    float darkRamp = smoothstep(0.08, 0.95, rel);
    float gain = mix(0.62, 1.0, darkRamp) * mix(1.0, 1.42, brightRamp);
    return skyRad * gain;
}

// Samples equirectangular HDR KTX2 panorama with explicit textureLod() so atan(dir.z, dir.x)
// never triggers screen-space dFdx mipmap spikes along the -PI/+PI meridian, while hardware
// VK_SAMPLER_ADDRESS_MODE_REPEAT handles seamless horizontal bilinear wrap at u = 0 / 1.
vec3 samplePanoramaLod(sampler2D pano, vec2 uv, float lod) {
    float u = fract(uv.x);
    float v = clamp(uv.y, 0.0005, 0.9995);
    return textureLod(pano, vec2(u, v), lod).rgb;
}

vec3 sampleSeamlessPanorama(sampler2D pano, vec2 uv, float lod) {
    float u = fract(uv.x);
    float d = min(u, 1.0 - u);
    vec3 primary = samplePanoramaLod(pano, vec2(u, uv.y), lod);
    if (d >= 0.035) {
        return primary;
    }
    vec3 opposite = samplePanoramaLod(pano, vec2(1.0 - u, uv.y), lod);
    float w = 0.5 * (1.0 - smoothstep(0.0, 0.035, d));
    return mix(primary, opposite, w);
}

// Evaluates blended Day/Night BC6H HDR Skybox with C-infinity spherical sunrise/sunset reddening
// Skips sampling unused day/night panorama outside twilight transition (cuts skybox texture fetches by 50%)
vec3 samplePanoramicSky(vec3 dir, vec3 sunDir, float skyLod, out float outTwilight) {
    vec2 skyUV = dirToEquirectangularUV(dir);
    if (isNetherDimension()) {
        outTwilight = 0.0;
        // Seamless 4K volcanic Nether panorama blended with subtle atmospheric depth
        vec3 netherTex = sampleSeamlessPanorama(skyboxNetherSampler, skyUV, skyLod);
        float horiz = exp(-abs(dir.y) * 3.2);
        vec3 atmoFloor = mix(vec3(0.08, 0.012, 0.008), vec3(0.32, 0.048, 0.014), horiz);
        return max(netherTex * 1.15, atmoFloor * 0.45);
    }
    if (isEndDimension()) {
        outTwilight = 0.0;
        return sampleSeamlessPanorama(skyboxEndSampler, skyUV, skyLod) * 0.90;
    }
    float rawDay = smoothstep(-0.22, 0.26, sunDir.y);
    float dayFactor = rawDay * rawDay * (3.0 - 2.0 * rawDay);

    vec3 panoramicSky;
    if (dayFactor >= 0.998) {
        panoramicSky = samplePanoramaLod(skyboxDaySampler, skyUV, skyLod) * 0.58;
    } else if (dayFactor <= 0.002) {
        panoramicSky = sampleSeamlessPanorama(skyboxNightSampler, skyUV, skyLod) * 0.90;
    } else {
        vec3 dayColor = samplePanoramaLod(skyboxDaySampler, skyUV, skyLod);
        vec3 nightColor = sampleSeamlessPanorama(skyboxNightSampler, skyUV, skyLod);
        panoramicSky = mix(nightColor * 0.90, dayColor * 0.58, dayFactor);
    }

    outTwilight = exp(-jzSqr((sunDir.y - 0.025) * (1.0 / 0.145)));
    if (outTwilight > 0.004) {
        float cosSun = dot(dir, sunDir);
        float aboveHorizon = smoothstep(-0.28, 0.04, dir.y);
        float yPos = max(0.0, dir.y);
        float horizonBelt = exp(-(yPos * yPos) * 14.0) * aboveHorizon;
        float midSkyBelt = exp(-(yPos * yPos) * 3.8) * aboveHorizon;

        float solarProximity = clamp(0.5 + 0.5 * cosSun, 0.0, 1.0);
        float wideSolarDome = solarProximity * solarProximity;
        float mieLobe = exp(-max(0.0, 1.0 - cosSun) * 3.2) * aboveHorizon;

        vec3 cloudWarmTint = mix(vec3(1.0), vec3(1.42, 0.72, 0.46),
            outTwilight * (0.35 + 0.65 * wideSolarDome) * aboveHorizon);
        panoramicSky *= cloudWarmTint;

        vec3 sunsetCore = vec3(1.15, 0.34, 0.09) * mieLobe * (0.55 + 0.45 * horizonBelt);
        vec3 horizonAmber = vec3(0.75, 0.24, 0.10) * horizonBelt * (0.35 + 0.65 * wideSolarDome);
        vec3 antiSolarRose = vec3(0.32, 0.13, 0.19) * midSkyBelt * (1.0 - 0.5 * wideSolarDome);
        vec3 zenithDusk = vec3(0.07, 0.04, 0.13) * (1.0 - horizonBelt) * aboveHorizon;

        panoramicSky += (sunsetCore * 0.85 + horizonAmber * 0.60 + antiSolarRose * 0.35 + zenithDusk * 0.25) * outTwilight;
    }
    return panoramicSky;
}

// Fixed orthonormal orbital great-circle basis for The End Black Hole -> C-infinity continuous around all 360 deg (zero zenith/nadir gimbal flip!)
void getEndBlackHoleOrbitBasis(out vec3 orbitU, out vec3 orbitV, out vec3 orbitPole) {
    orbitU = normalize(vec3(0.86, 0.0, -0.44));
    vec3 rawV = vec3(-0.14, 0.92, 0.34);
    orbitV = normalize(rawV - orbitU * dot(rawV, orbitU));
    orbitPole = normalize(cross(orbitU, orbitV));
}

// Returns the orbiting unit world direction of The End cosmic Black Hole driven by live cycles speed
vec3 getEndBlackHoleDir(float timeSec) {
    vec3 orbitU, orbitV, orbitPole;
    getEndBlackHoleOrbitBasis(orbitU, orbitV, orbitPole);
    float phase = ((camera.shaderFlags2.z & (1u << 13u)) != 0u)
    ? camera.shaderParams1.y
    : ((timeSec / 1200.0) * (2.0 * PI) + 0.56);
    return normalize(orbitU * cos(phase) + orbitV * sin(phase));
}

// Smooth orbital Bishop tangent frame (bhDir, bhTangent, orbitPole) anchored away from worldUp +/-Y poles
// so passing directly overhead (zenith) or directly underfoot (nadir) NEVER snaps or twists!
void getEndBlackHoleFrame(vec3 bhDir, out vec3 bhTangent, out vec3 orbitPole, out vec3 diskN, out vec3 diskU, out vec3 diskV) {
    vec3 orbitU, orbitV;
    getEndBlackHoleOrbitBasis(orbitU, orbitV, orbitPole);
    float cPh = dot(bhDir, orbitU);
    float sPh = dot(bhDir, orbitV);
    bhTangent = normalize(orbitV * cPh - orbitU * sPh);
    // Steady ~11 deg accretion inclination inside smooth Bishop frame (iconic Gargantua arches + sleek wings)
    diskN = normalize(bhTangent * 0.95 + bhDir * 0.195 + orbitPole * 0.245);
    diskU = normalize(cross(orbitPole, diskN));
    diskV = cross(diskN, diskU);
}

// Analytical elliptical area-light radiance lobe of the #8000FF accretion disk for Specular IBL & RT Sky IBL
vec3 evaluateEndBlackHoleDiskLighting(vec3 dir, float angularSpread) {
    if (!isEndBlackHoleEnabled()) {
        return vec3(0.0);
    }
    vec3 bhDir = getEndBlackHoleDir(camera.camPos.w);
    vec3 bhTangent, orbitPole, diskN, diskU, diskV;
    getEndBlackHoleFrame(bhDir, bhTangent, orbitPole, diskN, diskU, diskV);

    float cosA = dot(dir, bhDir);
    if (cosA <= -0.35) {
        return vec3(0.0);
    }

    float bhScale = getEndBlackHoleSize();
    float bhDist = 46.0 / bhScale;
    float angMajor = clamp(atan(16.2, bhDist), 0.10, 0.72);
    float angMinor = angMajor * 0.56;

    float spread = max(angularSpread, 0.045);
    float sigU = sqrt(angMajor * angMajor + spread * spread);
    float sigV = sqrt(angMinor * angMinor + spread * spread);

    vec3 rel = dir - bhDir * cosA;
    float uComp = dot(rel, diskU);
    float nComp = dot(rel, diskN);
    float q2 = (uComp * uComp) / (sigU * sigU + 1e-4) + (nComp * nComp) / (sigV * sigV + 1e-4);
    float angPenalty = max(0.0, 0.25 - cosA);
    float lobe = exp(-0.82 * q2 - 4.0 * angPenalty * angPenalty);

    // Subtle shadow notch only when mirror-sharp reflection resolves inside the photon ring
    if (spread < 0.14) {
        float rShadow = clamp(atan(1.65, bhDist), 0.015, 0.18);
        float dAng2 = dot(rel, rel) / (rShadow * rShadow + 1e-5);
        float holeMask = smoothstep(0.55, 1.85, dAng2 + spread * 12.0);
        lobe *= holeMask;
    }

    // Subtle Doppler wing asymmetry along diskU (#4D79FF approaching blueshift vs #8000FF electric purple)
    float wingSide = clamp(uComp / max(sigU, 0.08), -1.0, 1.0);
    vec3 colSpine = vec3(0.280, 0.032, 1.180); // #8000FF linear anchor + slight plasma warmth
    vec3 colHot = vec3(0.680, 0.340, 1.380); // #E0B0FF / lavender accretion core
    vec3 colBlue = vec3(0.085, 0.210, 1.280); // #4D79FF Doppler approaching limb

    vec3 diskTint = mix(colSpine, colBlue, clamp(-wingSide * 0.42, 0.0, 0.48));
    diskTint = mix(diskTint, colHot, exp(-q2 * 1.4) * 0.45);

    float energyScale = (angMajor * angMinor / (sigU * sigV + 1e-4)) * mix(1.05, 2.35, clamp((bhScale - 0.35) / 2.15, 0.0, 1.0));
    return diskTint * lobe * energyScale * 1.55;
}

// Analytical extended spherical-cap + toroidal wrapped irradiance from the accretion disk for End islands Diffuse IBL
vec3 evaluateEndBlackHoleDiffuseIrradiance(vec3 N) {
    if (!isEndBlackHoleEnabled()) {
        return vec3(0.0);
    }
    vec3 bhDir = getEndBlackHoleDir(camera.camPos.w);
    vec3 bhTangent, orbitPole, diskN, diskU, diskV;
    getEndBlackHoleFrame(bhDir, bhTangent, orbitPole, diskN, diskU, diskV);

    float bhScale = getEndBlackHoleSize();
    float bhDist = 46.0 / bhScale;
    float angMajor = clamp(atan(15.2, bhDist), 0.12, 0.72);
    float sinCap = sin(clamp(angMajor * 1.20 + 0.18, 0.22, 0.94));

    float NdotBH = dot(N, bhDir);
    // Wide luminous plasma torus wraps gracefully past strict hemisphere terminator
    float wrapCos = clamp((NdotBH + sinCap * 0.58) / (1.0 + sinCap * 0.58), 0.0, 1.0);
    float directCos = clamp(NdotBH, 0.0, 1.0);
    float irrTerm = pow(wrapCos, 1.35) * 0.78 + directCos * 0.52;

    // Gentle Doppler hue variation across cliffs & curved island slopes
    float sideShift = clamp(-dot(N, diskU), 0.0, 1.0);
    vec3 irrPurple = vec3(0.420, 0.095, 1.240); // Vivid #8000FF / #9D4EDD accretion wash on End stone
    vec3 irrBlue = vec3(0.220, 0.275, 1.320); // #4D79FF approaching Doppler tint
    vec3 irrColor = mix(irrPurple, irrBlue, sideShift * 0.32);

    float sizePower = mix(0.68, 1.48, clamp((bhScale - 0.35) / 2.15, 0.0, 1.0));
    return irrColor * irrTerm * sizePower * 0.86;
}

// Stationary high-altitude celestial anchor for The End Pulsar/Magnetar (fixed sky dome coordinate; cycles -> pulse rate)
vec3 getEndPulsarDir(float timeSec) {
    return normalize(vec3(-0.58, 0.54, 0.61));
}

void getEndPulsarAxes(vec3 pDir, out vec3 spinAxis, out vec3 spinU, out vec3 spinV, out vec3 magAxis) {
    vec3 refAxis = normalize(vec3(0.18, 0.94, 0.28));
    vec3 pRight = normalize(cross(refAxis, pDir));
    vec3 pUp = cross(pDir, pRight);
    spinAxis = normalize(pUp * 0.72 + pRight * 0.66 - pDir * 0.21);
    spinU = normalize(cross(pDir, spinAxis));
    spinV = cross(spinAxis, spinU);
    float spinPh = getEndPulsarSpinPhase();
    vec3 eqDir = spinU * cos(spinPh) + spinV * sin(spinPh);
    // ~42 deg magnetic dipole obliquity keeps bright polar radiation jets dramatically sweeping across view
    magAxis = normalize(spinAxis * 0.74 + eqDir * 0.67);
}

// Analytical #0080FF + #00FF80 Pulsar pulse/sweep surge (0..1) driven by continuous rotation & pulse phase
float evaluateEndPulsarBeamAim(vec3 pDir, vec3 magAxis) {
    float geoAim = pow(abs(dot(magAxis, -pDir)), 2.6);
    float harmonicPulse = 0.5 + 0.5 * cos(getEndPulsarSpinPhase() * 2.0);
    return clamp(geoAim * 0.65 + harmonicPulse * 0.45, 0.0, 1.0);
}

// Analytical #0080FF Magnetar/Pulsar Specular IBL & RT Sky IBL lobe (core + sweeping magnetic jets)
vec3 evaluateEndPulsarSpecLobe(vec3 dir, float angularSpread) {
    if (!isEndPulsarEnabled()) {
        return vec3(0.0);
    }
    vec3 pDir = getEndPulsarDir(camera.camPos.w);
    vec3 spinAxis, spinU, spinV, magAxis;
    getEndPulsarAxes(pDir, spinAxis, spinU, spinV, magAxis);

    float cosA = dot(dir, pDir);
    if (cosA <= -0.35) {
        return vec3(0.0);
    }

    float pScale = getEndPulsarSize();
    float pDist = 62.0 / pScale;
    float spread = max(angularSpread, 0.04);

    // Core spherical flare + elongated magnetic beam alignment
    float angCore = clamp(atan(4.2, pDist), 0.04, 0.36);
    float sigCore = sqrt(angCore * angCore + spread * spread);
    vec3 rel = dir - pDir * cosA;
    float rAng2 = dot(rel, rel) / (sigCore * sigCore + 1e-4);
    float angJet = clamp(atan(18.0, pDist), 0.10, 0.72);
    float sigJet = sqrt(angJet * angJet + spread * spread);
    float jetPara = dot(rel, magAxis);
    float jetPerp = length(rel - magAxis * jetPara);
    float jetLobe = exp(-(jetPara * jetPara) / (sigJet * sigJet + 1e-4)
    - (jetPerp * jetPerp) / ((sigCore * sigCore) * 1.4 + 1e-4));

    float aimSurge = evaluateEndPulsarBeamAim(pDir, magAxis);
    vec3 colCore = vec3(0.2159, 0.5271, 1.0000); // #80C0FF high-energy core
    vec3 colAzure = vec3(0.0000, 0.2159, 1.0000); // #0080FF electric azure spine
    vec3 colTailViolet = vec3(0.0242, 0.0000, 0.2159); // #2B0080 subtle cobalt-violet bridge

    float coreSpot = exp(-0.85 * rAng2);
    vec3 lobeCol = mix(colAzure, colCore, clamp(coreSpot * 0.65 + aimSurge * 0.45, 0.0, 0.90));
    lobeCol = mix(lobeCol, colTailViolet, smoothstep(0.15, 0.75, angularSpread) * 0.18);

    float sizeScale = mix(0.70, 2.05, clamp((pScale - 0.35) / 2.15, 0.0, 1.0));
    float energy = (coreSpot * (0.65 + 0.95 * aimSurge) + jetLobe * 0.58) * (angCore * angCore / (sigCore * sigCore + 1e-4));
    return lobeCol * energy * sizeScale * 1.35;
}

// Analytical #0080FF Pulsar/Magnetar Diffuse Irradiance for End Islands (sweeps dynamically with pulse peaks)
vec3 evaluateEndPulsarDiffuseIrradiance(vec3 N) {
    if (!isEndPulsarEnabled()) {
        return vec3(0.0);
    }
    vec3 pDir = getEndPulsarDir(camera.camPos.w);
    vec3 spinAxis, spinU, spinV, magAxis;
    getEndPulsarAxes(pDir, spinAxis, spinU, spinV, magAxis);

    float pScale = getEndPulsarSize();
    float aimSurge = evaluateEndPulsarBeamAim(pDir, magAxis);
    float sinCap = sin(clamp(atan(18.0, 62.0 / pScale), 0.16, 0.85));

    float NdotP = dot(N, pDir);
    float wrapCos = clamp((NdotP + sinCap * 0.45) / (1.0 + sinCap * 0.45), 0.0, 1.0);
    float directCos = clamp(NdotP, 0.0, 1.0);
    float irrTerm = pow(wrapCos, 1.45) * 0.58 + directCos * 0.62;

    vec3 colBase = vec3(0.005, 0.2159, 1.0000); // #0080FF electric azure
    vec3 colPeak = vec3(0.240, 0.5800, 1.2500); // #80C0FF -> #E6F2FF radiation surge
    vec3 irrCol = mix(colBase, colPeak, aimSurge * 0.65);

    float sizePower = mix(0.55, 1.35, clamp((pScale - 0.35) / 2.15, 0.0, 1.0));
    float pulseAmp = 0.62 + 0.88 * aimSurge;
    return irrCol * irrTerm * sizePower * pulseAmp;
}

// Hierarchical 3-Level GPU Mip-Tree Skybox Importance Sampler (Clarberg/Pharr 2D Warp over 64 sky cells)
// Scans the 4K HDR skybox mip pyramid in 12 L1-cached taps (2.5x faster than 5-level, ideal for diffuse sky IBL!)
void sampleImportanceSkyboxDirection(
    vec3 N, vec3 geomN, vec3 sunDir, float u1, float u2,
    out vec3 outDir, out vec3 outSkyRad, out float outPdf) {
    bool endDim = isEndDimension();
    int skyLevels = max(6, endDim ? textureQueryLevels(skyboxEndSampler) : textureQueryLevels(skyboxDaySampler));
    float unusedTw;
    // Measure global sky dome mean brightness from 1x1 top mip for soft-knee HDR masking
    vec3 skyGlobalAvg = samplePanoramicSky(vec3(0.0, 1.0, 0.0), sunDir, float(skyLevels - 1), unusedTw);
    float skyMeanLum = max(computeLuminanceEnergy(skyGlobalAvg), 0.04);

    vec2 uvMin = vec2(0.0, 0.0);
    vec2 uvSpan = vec2(1.0, 1.0);
    float pdfUV = 1.0;

    // 3 binary hierarchical splits in U and V -> 8x8 = 64 luminance-weighted importance cells
    for (int lvl = 0; lvl < 3; ++lvl) {
        float mip = clamp(float(skyLevels - 2 - lvl), 2.0, float(skyLevels - 1));
        vec2 c00 = uvMin + vec2(0.25, 0.25) * uvSpan;
        vec2 c10 = uvMin + vec2(0.75, 0.25) * uvSpan;
        vec2 c01 = uvMin + vec2(0.25, 0.75) * uvSpan;
        vec2 c11 = uvMin + vec2(0.75, 0.75) * uvSpan;

        vec3 d00 = equirectangularUVToDir(c00);
        vec3 d10 = equirectangularUVToDir(c10);
        vec3 d01 = equirectangularUVToDir(c01);
        vec3 d11 = equirectangularUVToDir(c11);

        float cos00 = max(0.05, cos((0.5 - c00.y) * PI));
        float cos10 = max(0.05, cos((0.5 - c10.y) * PI));
        float cos01 = max(0.05, cos((0.5 - c01.y) * PI));
        float cos11 = max(0.05, cos((0.5 - c11.y) * PI));

        // Gently guide coarse splits toward the upper hemisphere of N without hard-clipping boundary lobes
        float hemiEdge = mix(-0.40, -0.05, float(lvl) * 0.5);
        float h00 = 0.06 + 0.94 * smoothstep(hemiEdge, 0.35, dot(d00, N));
        float h10 = 0.06 + 0.94 * smoothstep(hemiEdge, 0.35, dot(d10, N));
        float h01 = 0.06 + 0.94 * smoothstep(hemiEdge, 0.35, dot(d01, N));
        float h11 = 0.06 + 0.94 * smoothstep(hemiEdge, 0.35, dot(d11, N));

        vec3 s00 = samplePanoramicSky(d00, sunDir, mip, unusedTw);
        vec3 s10 = samplePanoramicSky(d10, sunDir, mip, unusedTw);
        vec3 s01 = samplePanoramicSky(d01, sunDir, mip, unusedTw);
        vec3 s11 = samplePanoramicSky(d11, sunDir, mip, unusedTw);
        if (endDim && (isEndBlackHoleEnabled() || isEndPulsarEnabled())) {
            float cellSig = mix(0.45, 0.16, float(lvl) * 0.35);
            if (isEndBlackHoleEnabled()) {
                s00 += evaluateEndBlackHoleDiskLighting(d00, cellSig);
                s10 += evaluateEndBlackHoleDiskLighting(d10, cellSig);
                s01 += evaluateEndBlackHoleDiskLighting(d01, cellSig);
                s11 += evaluateEndBlackHoleDiskLighting(d11, cellSig);
            }
            if (isEndPulsarEnabled()) {
                s00 += evaluateEndPulsarSpecLobe(d00, cellSig);
                s10 += evaluateEndPulsarSpecLobe(d10, cellSig);
                s01 += evaluateEndPulsarSpecLobe(d01, cellSig);
                s11 += evaluateEndPulsarSpecLobe(d11, cellSig);
            }
        }

        float l00 = computeLuminanceEnergy(s00);
        float l10 = computeLuminanceEnergy(s10);
        float l01 = computeLuminanceEnergy(s01);
        float l11 = computeLuminanceEnergy(s11);

        // Soft-knee importance weight: concentrates rays onto brightest sky regions while preserving smooth coverage
        float w00 = max(1e-4, (0.04 * skyMeanLum + pow(max(l00, 0.0), 1.30)) * cos00 * h00);
        float w10 = max(1e-4, (0.04 * skyMeanLum + pow(max(l10, 0.0), 1.30)) * cos10 * h10);
        float w01 = max(1e-4, (0.04 * skyMeanLum + pow(max(l01, 0.0), 1.30)) * cos01 * h01);
        float w11 = max(1e-4, (0.04 * skyMeanLum + pow(max(l11, 0.0), 1.30)) * cos11 * h11);

        float wTop = w00 + w10;
        float wBot = w01 + w11;
        float pTop = clamp(wTop / max(wTop + wBot, 1e-6), 0.01, 0.99);

        float wL, wR;
        uvSpan *= 0.5;
        if (u2 < pTop) {
            u2 = u2 / pTop;
            pdfUV *= 2.0 * pTop;
            wL = w00; wR = w10;
        } else {
            u2 = (u2 - pTop) / (1.0 - pTop);
            uvMin.y += uvSpan.y;
            pdfUV *= 2.0 * (1.0 - pTop);
            wL = w01; wR = w11;
        }

        float pLeft = clamp(wL / max(wL + wR, 1e-6), 0.01, 0.99);
        if (u1 < pLeft) {
            u1 = u1 / pLeft;
            pdfUV *= 2.0 * pLeft;
        } else {
            u1 = (u1 - pLeft) / (1.0 - pLeft);
            uvMin.x += uvSpan.x;
            pdfUV *= 2.0 * (1.0 - pLeft);
        }
    }

    vec2 finalUV = clamp(uvMin + vec2(u1, u2) * uvSpan, vec2(0.0005), vec2(0.9995));
    outDir = equirectangularUVToDir(finalUV);
    float finalCosLat = max(0.08, cos((0.5 - finalUV.y) * PI));
    outPdf = max(0.04, pdfUV / (2.0 * PI * PI * finalCosLat));

    // Sample sky radiance at matched mip footprint and apply soft-knee HDR sky contrast
    vec3 rawSky = samplePanoramicSky(outDir, sunDir, 3.0, unusedTw);
    outSkyRad = applySoftSkyHdrContrast(rawSky, skyMeanLum);
    if (endDim) {
        if (isEndBlackHoleEnabled()) {
            outSkyRad += evaluateEndBlackHoleDiskLighting(outDir, 0.16);
        }
        if (isEndPulsarEnabled()) {
            outSkyRad += evaluateEndPulsarSpecLobe(outDir, 0.14);
        }
    }
}

// Locates the brightest nebula/spiral-galaxy core direction & color directly from skyboxEndSampler
// using a compact 8x3 mip-peak scan (fits in 1 GPU cache line), smoothly steered by the orbiting
// End Black Hole accretion disk when enabled so shadows, IBL & shafts follow its celestial orbit.
vec3 findEndNebulaKeyLight(out vec3 outKeyColor) {
    float scanMip = float(clamp(textureQueryLevels(skyboxEndSampler) - 4, 5, 9));
    vec3 bestDir = normalize(vec3(0.45, 0.62, -0.64));
    vec3 bestCol = vec3(0.62, 0.36, 0.96);
    float bestLum = -1.0;

    for (int iy = 0; iy < 3; ++iy) {
        float v = 0.14 + float(iy) * 0.14; // upper sky latitude band
        for (int ix = 0; ix < 8; ++ix) {
            float u = (float(ix) + 0.5) / 8.0;
            vec3 c = textureLod(skyboxEndSampler, vec2(u, v), scanMip).rgb;
            float l = dot(c, vec3(0.28, 0.52, 0.20));
            if (l > bestLum) {
                bestLum = l;
                bestCol = c;
                bestDir = equirectangularUVToDir(vec2(u, v));
            }
        }
    }
    vec3 nebCol = mix(max(bestCol, vec3(0.18, 0.10, 0.32)), vec3(0.74, 0.42, 1.08), 0.35);
    if (isEndBlackHoleEnabled()) {
        vec3 bhDir = getEndBlackHoleDir(camera.camPos.w);
        // End consists of floating islands: let the orbiting disk cast light both from above and onto cliff undersides
        float bhVis = smoothstep(-0.78, -0.22, bhDir.y);
        if (bhVis > 0.001) {
            bestDir = normalize(mix(bestDir, bhDir, bhVis));
            vec3 diskKey = vec3(0.56, 0.16, 1.48); // Electric #8000FF / plasma-lavender key light
            nebCol = mix(nebCol, diskKey, bhVis * 0.92);
        }
    }
    outKeyColor = nebCol;
    return bestDir;
}

// Fast hemisphere-integrated sky irradiance (upper sky dome + sunlit ground bounce).
// Never samples the black lower half of the equirectangular skybox for vertical walls or overhangs!
vec3 sampleFastSkyIrradiance(vec3 N, vec3 sunDir, bool endDim) {
    if (isNetherDimension()) {
        return vec3(0.32, 0.11, 0.06);
    }
    float unusedTw;
    if (endDim) {
        vec3 irr = samplePanoramicSky(N, sunDir, 6.0, unusedTw);
        vec3 baseEndIrr = irr * 0.54 + vec3(0.018, 0.010, 0.044);
        if (isEndBlackHoleEnabled()) {
            baseEndIrr += evaluateEndBlackHoleDiffuseIrradiance(N);
        }
        if (isEndPulsarEnabled()) {
            baseEndIrr += evaluateEndPulsarDiffuseIrradiance(N);
        }
        return baseEndIrr;
    }
    // Lift lookup into the upper bright sky dome (N.y == 0 vertical cliffs see 50% upper sky + 50% sunlit ground bounce)
    vec3 skyDir = normalize(vec3(N.x, max(0.18, N.y * 0.65 + 0.35), N.z));
    vec3 upperSky = samplePanoramicSky(skyDir, sunDir, 7.0, unusedTw);
    vec3 zenithSky = samplePanoramicSky(vec3(0.0, 1.0, 0.0), sunDir, 7.0, unusedTw);
    float skyHemiVis = clamp(0.50 + 0.50 * N.y, 0.16, 1.0);
    float dayFac = smoothstep(-0.14, 0.20, sunDir.y);
    vec3 horizonFallback = jzSrgbToLinear(clamp(camera.skyHorizon.rgb, vec3(0.03), vec3(1.0))) * mix(0.12, 0.58, dayFac);
    vec3 skyLobe = max(upperSky, horizonFallback * 0.45);
    // Warm sunlit ground bounce illuminating vertical walls and undersides from below
    vec3 groundBounce = (zenithSky * 0.38 + skyLobe * 0.62) * mix(0.24, 0.48, dayFac) * (1.0 - skyHemiVis);
    return skyLobe * mix(0.42, 1.0, skyHemiVis) + groundBounce;
}

// Hardware pre-convolved 3-tap upper-hemisphere panorama irradiance + physical ground bounce.
// Eliminates pitch-black vertical walls when equirectangular skybox has black ground below horizon!
vec3 sampleScannedPanoramaIrradiance(vec3 N, vec3 sunDir, bool endDim) {
    if (isNetherDimension()) {
        return vec3(0.32, 0.11, 0.06);
    }
    float scanMip = endDim ? 5.5 : 6.8;
    float unusedTw;
    if (endDim) {
        vec3 upAxisE = (abs(N.y) < 0.92) ? vec3(0.0, 1.0, 0.0) : vec3(1.0, 0.0, 0.0);
        vec3 TE = normalize(cross(upAxisE, N));
        vec3 BE = cross(N, TE);
        vec3 irrE = samplePanoramicSky(N, sunDir, scanMip, unusedTw) * 0.50
        + samplePanoramicSky(normalize(N * 0.65 + TE * 0.76), sunDir, scanMip, unusedTw) * 0.25
        + samplePanoramicSky(normalize(N * 0.65 - TE * 0.38 + BE * 0.66), sunDir, scanMip, unusedTw) * 0.25;
        vec3 baseEndIrr = irrE * 0.54 + vec3(0.018, 0.010, 0.044);
        if (isEndBlackHoleEnabled()) {
            baseEndIrr += evaluateEndBlackHoleDiffuseIrradiance(N);
        }
        if (isEndPulsarEnabled()) {
            baseEndIrr += evaluateEndPulsarDiffuseIrradiance(N);
        }
        return baseEndIrr;
    }

    // Clamp all 3 diffuse hemisphere probes into the bright upper sky dome, then blend with physical ground bounce
    vec3 skyBiasN = normalize(vec3(N.x, max(0.16, N.y * 0.68 + 0.34), N.z));
    vec3 upAxis = (abs(skyBiasN.y) < 0.92) ? vec3(0.0, 1.0, 0.0) : vec3(1.0, 0.0, 0.0);
    vec3 T = normalize(cross(upAxis, skyBiasN));
    vec3 B = cross(skyBiasN, T);

    vec3 d0 = skyBiasN;
    vec3 d1 = normalize(skyBiasN * 0.68 + T * 0.73);
    vec3 d2 = normalize(skyBiasN * 0.68 - T * 0.36 + B * 0.63);
    d1.y = max(d1.y, 0.12); d1 = normalize(d1);
    d2.y = max(d2.y, 0.12); d2 = normalize(d2);

    vec3 irr = samplePanoramicSky(d0, sunDir, scanMip, unusedTw) * 0.50
    + samplePanoramicSky(d1, sunDir, scanMip, unusedTw) * 0.25
    + samplePanoramicSky(d2, sunDir, scanMip, unusedTw) * 0.25;

    int skyLevels = max(6, textureQueryLevels(skyboxDaySampler));
    vec3 zenithSky = samplePanoramicSky(vec3(0.0, 1.0, 0.0), sunDir, float(skyLevels - 1), unusedTw);
    float skyMean = max(computeLuminanceEnergy(zenithSky), 0.04);
    vec3 skyHdr = applySoftSkyHdrContrast(irr, skyMean);

    float skyHemiVis = clamp(0.50 + 0.50 * N.y, 0.16, 1.0);
    float dayFac = smoothstep(-0.14, 0.20, sunDir.y);
    vec3 horizonFallback = jzSrgbToLinear(clamp(camera.skyHorizon.rgb, vec3(0.03), vec3(1.0))) * mix(0.12, 0.58, dayFac);
    vec3 skyLobe = max(skyHdr, horizonFallback * 0.45);
    vec3 groundBounce = (zenithSky * 0.38 + skyLobe * 0.62) * mix(0.24, 0.48, dayFac) * (1.0 - skyHemiVis);
    return skyLobe * mix(0.45, 1.0, skyHemiVis) + groundBounce;
}

#endif // JING_HWRT_SKY_ASTRONOMY_GLSL
