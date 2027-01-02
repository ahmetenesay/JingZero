// =============================================================================
// JingZero HWRT Module: Relativistic End Black Hole & Rotating Pulsar
// =============================================================================
#ifndef JING_HWRT_END_CELESTIALS_GLSL
#define JING_HWRT_END_CELESTIALS_GLSL

// -----------------------------------------------------------------------------
// Rotating The End Gargantua Black Hole: Relativistic Schwarzschild Geodesic Lensing
// + Razor-Crisp Interstellar-Style #8000FF Sheared Accretion Disk + Zero-Snap Bishop Frame
// -----------------------------------------------------------------------------
float bhSmoothFbm(vec2 p) {
    float n = volValueNoise2D(p) * 0.56;
    n += volValueNoise2D(p * 2.13 + vec2(11.7, 5.3)) * 0.29;
    n += volValueNoise2D(p * 4.41 - vec2(4.2, 17.9)) * 0.15;
    return n;
}

vec3 evaluateEndPulsar(vec3 rayDir, vec3 baseSky, float skyLod, float timeSec);

vec3 evaluateEndBlackHole(vec3 rayDir, vec3 baseSky, float skyLod, float timeSec) {
    vec3 bhDir = getEndBlackHoleDir(timeSec);
    float bhScale = getEndBlackHoleSize();
    float bhDist = 48.0 / bhScale;
    const float rInner = 2.15;
    const float rOuter = 16.5;

    float cosA = dot(rayDir, bhDir);
    vec3 perpDir = rayDir - bhDir * cosA;
    float sinA = length(perpDir);
    float theta = atan(sinA, cosA);

    // Circular angular horizon bound guaranteed strictly < 66 deg even at 2.50x size
    float diskOuterAng = atan(rOuter, bhDist);
    float lensMaxAng = clamp(diskOuterAng * 1.48, 0.25, 1.15);
    if (theta >= lensMaxAng) {
        return isEndPulsarEnabled() ? evaluateEndPulsar(rayDir, baseSky, skyLod, timeSec) : baseSky;
    }

    const float R_sim = 26.0;
    const float R_sim2 = R_sim * R_sim;
    vec3 centerRel = bhDir * bhDist;
    float proj = dot(centerRel, rayDir);
    vec3 perpVec = centerRel - rayDir * proj;
    float b2 = dot(perpVec, perpVec);

    vec3 bhTangent, orbitPole, diskN, diskU, diskV;
    getEndBlackHoleFrame(bhDir, bhTangent, orbitPole, diskN, diskU, diskV);

    float tEnter = max(0.0, proj - sqrt(max(0.0, R_sim2 - b2)));
    vec3 pos = -centerRel + rayDir * tEnter;
    vec3 dir = rayDir;
    vec3 hVec = cross(pos, dir);
    float h2 = dot(hVec, hVec);

    bool captured = false;
    float minR = 1e6;
    vec3 diskAccum = vec3(0.0);
    float transmittance = 1.0;

    // Integer-locked harmonics over 1200.0s wrap guarantee smooth orbital shear with zero 20-min pop
    float rotCycle = (timeSec / 1200.0) * (2.0 * PI);
    float blurAtten = 1.0 / (1.0 + skyLod * 0.28);
    float detailAtten = clamp(1.0 / (1.0 + skyLod * 1.45), 0.0, 1.0) * smoothstep(0.28, 0.85, bhScale);

    // Linearized #8000FF thermal spine + #0055FF/#4D79FF Doppler blueshift limb + crisp core crests
    const vec3 colDeepGroove = vec3(0.0250, 0.0000, 0.1850); // Dark absorption lane (#2A0078)
    const vec3 colOuterIndigo = vec3(0.0437, 0.0000, 0.3185); // #3B0099 outer tapering gas
    const vec3 colDeepViolet = vec3(0.1441, 0.0000, 0.9047); // #6A00F4 rich mid groove
    const vec3 colSpine8000FF = vec3(0.2159, 0.0000, 1.0000); // #8000FF electric violet anchor
    const vec3 colPlasmaBright = vec3(0.3800, 0.1100, 0.8600); // #9D4EDD bright orbital stream
    const vec3 colInnerHot = vec3(0.7600, 0.4400, 1.0000); // #E0B0FF blazing stream crest
    const vec3 colIncandCore = vec3(1.2200, 0.9800, 1.4500); // Crisp white-lavender highlight vein
    const vec3 colBlueLow = vec3(0.0000, 0.0908, 1.0000); // #0055FF Doppler blueshift
    const vec3 colBlueHigh = vec3(0.1200, 0.2900, 1.0000); // #4D79FF bright approaching wing

    for (int i = 0; i < 120; ++i) {
        float r2 = dot(pos, pos);
        float r = sqrt(r2);
        minR = min(minR, r);
        if (r <= 1.035) {
            captured = true;
            break;
        }
        if (i > 4 && r > 26.5 && dot(pos, dir) > 0.0) {
            break;
        }

        // Smooth step near equatorial plane & photon sphere; fast progression in far field so rays always exit
        float hAbs = abs(dot(pos, diskN));
        float dtCap = (hAbs < 0.85 || r < 5.5) ? 0.28 : mix(0.45, 1.10, smoothstep(5.5, 18.0, r));
        float dt = clamp(r * 0.088, 0.026, dtCap);

        // Schwarzschild spatial light-bending acceleration tapered cleanly before R_sim to prevent outer rim kinks
        float gravTaper = 1.0 - smoothstep(16.0, 25.0, r);
        vec3 acc = pos * (-1.5 * h2 * gravTaper / (r2 * r2 * r + 1e-4));
        vec3 newPos = pos + dir * dt + acc * (0.5 * dt * dt);
        vec3 newDir = normalize(dir + acc * dt);

        // Clean geodesic intersection with thin, high-definition relativistic accretion plane (no blurry fog!)
        float d0 = dot(pos, diskN);
        float d1 = dot(newPos, diskN);
        if (d0 * d1 <= 0.0) {
            float frac = abs(d0) / max(abs(d0 - d1), 1e-5);
            vec3 hitP = mix(pos, newPos, frac);
            float rD = length(hitP);
            if (rD >= rInner && rD <= rOuter) {
                float rNorm = clamp((rD - rInner) / (rOuter - rInner), 0.0, 1.0);
                float phi = atan(dot(hitP, diskV), dot(hitP, diskU));
                float logR = log(max(rD, 1.0));

                // Differential Keplerian azimuthal advection along seamless periodic polar coords
                float aMacro = phi + 240.0 * rotCycle - 4.2 * logR;
                float aStream = phi + 420.0 * rotCycle - 7.6 * logR;
                vec2 uvMacro = vec2(cos(aMacro), sin(aMacro)) * (1.35 + 0.16 * rD) + vec2(rD * 0.36, -rD * 0.28);
                vec2 uvStream = vec2(cos(aStream), sin(aStream)) * (2.25 + 0.28 * rD) + vec2(-rD * 0.72, rD * 0.58);

                float fMacro = bhSmoothFbm(uvMacro);
                float fStream = bhSmoothFbm(uvStream + vec2(fMacro * 1.25, -fMacro * 0.95));

                // Inner crown stays tightly concentric; outer wing shoulders flare smoothly into sheared plasma wisps
                float warpAmp = mix(0.14, 1.18, smoothstep(0.08, 0.88, rNorm));
                float rFlow = rD + (fMacro - 0.5) * warpAmp + (fStream - 0.5) * (0.30 * warpAmp);

                float bCoarse = 0.5 + 0.5 * cos(rFlow * 3.6 - 60.0 * rotCycle + fMacro * 1.6);
                float bMed = 0.5 + 0.5 * cos(rFlow * 8.4 + 120.0 * rotCycle + phi * 1.0 + fStream * 2.2);
                float bFine = 0.5 + 0.5 * cos(rFlow * 17.5 - 180.0 * rotCycle - phi * 2.0 + fStream * 2.8);
                bFine = mix(0.5, bFine, detailAtten);

                // Concentric luminous shear bands separated by rich violet grooves (silky laminated look)
                float streamRidge = clamp(
                    0.22 + 0.34 * pow(bCoarse, 1.25) + 0.36 * pow(bMed, 1.45) + 0.28 * pow(bFine, 1.75),
                    0.0, 1.35);
                float shearGlow = mix(0.58, 1.38, smoothstep(0.22, 0.86, fMacro * 0.45 + fStream * 0.55));

                float innerRise = smoothstep(0.0, 0.032, rNorm);
                float radFalloff = pow(max(0.0, 1.0 - rNorm), 1.38);
                float azWing = abs(dot(hitP / max(rD, 1e-4), diskU));
                float wingExtent = mix(0.84, 1.20, azWing * smoothstep(0.22, 0.65, rNorm));
                float wingBreak = mix(1.0, smoothstep(0.18, 0.78, fStream * 0.66 + bMed * 0.44), smoothstep(0.36, 0.94, rNorm));

                float plasmaEnergy = innerRise * radFalloff * wingExtent * streamRidge * shearGlow * wingBreak;

                // Relativistic Doppler beaming + gravitational redshift
                float gravRed = sqrt(clamp(1.0 - 1.02 / max(rD, 1.05), 0.16, 1.0));
                float orbBeta = clamp(0.60 / sqrt(max(rD - 1.0, 0.55)), 0.14, 0.62);
                vec3 velOrb = normalize(cross(diskN, hitP)) * orbBeta;
                float lorentz = inversesqrt(max(0.20, 1.0 - dot(velOrb, velOrb)));
                float dopplerD = 1.0 / (lorentz * (1.0 - dot(velOrb, -newDir)));
                float freqShift = clamp(dopplerD * gravRed, 0.44, 1.66);
                float relBeam = pow(freqShift, 1.95);

                // Map local stream brightness across our #8000FF thermal spine (saturated bands + bright incandescent veins)
                float crestMask = smoothstep(0.56, 1.15, streamRidge * shearGlow * (1.12 - rNorm * 0.55));
                vec3 colBand = mix(colDeepGroove, colDeepViolet, smoothstep(0.22, 0.58, streamRidge));
                colBand = mix(colBand, colSpine8000FF, smoothstep(0.42, 0.82, streamRidge));
                colBand = mix(colBand, colPlasmaBright, smoothstep(0.68, 1.05, streamRidge * shearGlow));
                colBand = mix(colBand, colOuterIndigo, smoothstep(0.55, 0.96, rNorm));

                float innerEdge = smoothstep(0.09, 0.006, rNorm);
                vec3 peakVein = mix(colInnerHot, colIncandCore, smoothstep(0.78, 1.25, crestMask + innerEdge * 0.45));
                colBand = mix(colBand, peakVein, clamp(crestMask * 0.72 + innerEdge * 0.68, 0.0, 0.92));

                // Subtle electric #0055FF / #4D79FF blueshift glint on approaching relativistic side
                float appBlend = smoothstep(0.98, 1.54, freqShift);
                vec3 blueLimb = mix(colBlueLow, colBlueHigh, clamp(crestMask + innerEdge * 0.4, 0.0, 1.0));
                vec3 finalCol = mix(
                    colBand * mix(vec3(0.84, 0.70, 0.96), vec3(1.0), smoothstep(0.45, 1.0, freqShift)),
                    mix(colBand, blueLimb * 1.14, 0.36),
                    appBlend);

                // Solid, silky opacity across inner/mid bands so background stars are cleanly veiled (zero cobweb gaps!)
                float baseOpacity = innerRise * mix(0.88, 0.0, pow(rNorm, 1.15)) * wingBreak;
                float aLayer = clamp(max(baseOpacity * 0.86, plasmaEnergy * 0.78) * blurAtten, 0.0, 0.95);
                diskAccum += transmittance * finalCol * (plasmaEnergy * relBeam * 1.45 * blurAtten);
                transmittance *= (1.0 - aLayer);
            }
        }

        pos = newPos;
        dir = newDir;
        if (transmittance < 0.015 && !captured) {
            break;
        }
    }

    vec3 ringGlow = vec3(0.0);
    vec3 bgColor = vec3(0.0);
    if (!captured) {
        // Razor-crisp Einstein photon sphere circle hugging the pure obsidian #000000 event horizon shadow
        float dPhSharp = (minR - 1.498) / 0.015;
        float dPhHalo = (minR - 1.520) / 0.055;
        float ringSharp = exp(-dPhSharp * dPhSharp) * 1.65;
        float ringRim = smoothstep(1.47, 1.52, minR) * exp(-dPhHalo * dPhHalo) * 0.38;
        float photonRing = (ringSharp + ringRim) * blurAtten;
        ringGlow = mix(vec3(0.55, 0.22, 1.28), vec3(1.15, 0.92, 1.45), clamp(ringSharp * 0.62, 0.0, 1.0))
        * photonRing * transmittance;

        float warpBlend = 1.0 - smoothstep(lensMaxAng * 0.52, lensMaxAng * 0.94, theta);
        vec3 lensedDir = normalize(mix(rayDir, dir, warpBlend));
        bgColor = sampleSeamlessPanorama(skyboxEndSampler, dirToEquirectangularUV(lensedDir), skyLod) * 0.90;
        if (isEndPulsarEnabled()) {
            bgColor = evaluateEndPulsar(lensedDir, bgColor, skyLod, timeSec);
        }
    }

    // Hue-preserving highlight rolloff keeps vivid #8000FF electric purple saturation without pastel/steam washout
    vec3 totalDisk = diskAccum + ringGlow;
    float maxCh = max(totalDisk.r, max(totalDisk.g, totalDisk.b));
    if (maxCh > 1.42) {
        float compMax = 1.42 + (maxCh - 1.42) / (1.0 + (maxCh - 1.42) * 0.62);
        totalDisk *= (compMax / maxCh);
    }
    return bgColor * transmittance + totalDisk;
}

// -----------------------------------------------------------------------------
// Rotating The End Magnetar / Pulsar: Textured Neutron Core, Focused Analytical
// Bipolar #0080FF Radiation Cones (+ Controlled #00FF80 Pulse Accents), and
// Crystalline Dipole Field Loops — Depth-Occluded & Lensed by End Black Hole
// -----------------------------------------------------------------------------
vec3 evaluateEndPulsar(vec3 rayDir, vec3 baseSky, float skyLod, float timeSec) {
    vec3 pDir = getEndPulsarDir(timeSec);
    float pScale = getEndPulsarSize();
    float pDist = 50.0 / pScale;
    const float R_pul = 26.0;
    const float R_pul2 = R_pul * R_pul;

    vec3 centerRel = pDir * pDist;
    float proj = dot(centerRel, rayDir);
    if (proj <= 0.0) {
        return baseSky;
    }
    vec3 perpVec = centerRel - rayDir * proj;
    float b2 = dot(perpVec, perpVec);
    if (b2 >= R_pul2) {
        return baseSky;
    }

    vec3 spinAxis, spinU, spinV, magAxis;
    getEndPulsarAxes(pDir, spinAxis, spinU, spinV, magAxis);
    float spinPhase = getEndPulsarSpinPhase();
    float aimSurge = evaluateEndPulsarBeamAim(pDir, magAxis);
    float blurAtten = 1.0 / (1.0 + skyLod * 0.30);

    // #0080FF Magnetar/Pulsar Spine + Restrained High-Energy #00FF80 Pulse Accents
    const vec3 colDeepCrust = vec3(0.0000, 0.0220, 0.1650); // Dark magnetic crust plates (#002B70)
    const vec3 colOuterNavy = vec3(0.0000, 0.0331, 0.2159); // #003380 Soft outer cobalt scatter
    const vec3 colTailNavy = vec3(0.0000, 0.0103, 0.0742); // #001A4D Deep azure-navy tail
    const vec3 colTailIndigo = vec3(0.0242, 0.0000, 0.2159); // #2B0080 Indigo-violet bridge to #8000FF sky
    const vec3 colBeamDeep = vec3(0.0000, 0.1329, 0.6038); // #0066CC Main beam slope
    const vec3 colAzure8000FF = vec3(0.0000, 0.2159, 1.0000); // #0080FF Electric azure spine
    const vec3 colBeamBody = vec3(0.0103, 0.2623, 1.0000); // #1A8CFF High-energy pole jet flow
    const vec3 colCoreIce = vec3(0.2159, 0.5271, 1.0000); // #80C0FF High-energy radiation axis
    const vec3 colCoreBright = vec3(0.7913, 0.8879, 1.0000); // #E6F2FF Polar breakout glow
    const vec3 colWhitePeak = vec3(1.2200, 1.3000, 1.4600); // #FFFFFF Localized pole breakout peak

    // #00FF80 Complementary High-Energy Radiation Accents (thin core/crest, outer rim, tail fade only)
    const vec3 colPulseGreen = vec3(0.0000, 1.0000, 0.2159); // #00FF80 Thin center/crest highlight
    const vec3 colPulseMint = vec3(0.0000, 0.7991, 0.1812); // #00E676 Pulse crest blend
    const vec3 colIonRimHi = vec3(0.0000, 0.6038, 0.1441); // #00CC6A Outer ionized shock rim
    const vec3 colIonRimLo = vec3(0.0000, 0.2159, 0.1169); // #008060 Soft ionized sheath edge
    const vec3 colTailEmerald = vec3(0.0000, 0.0908, 0.0578); // #005544 Decaying ionized tail mid
    const vec3 colTailDeepEm = vec3(0.0000, 0.0103, 0.0273); // #001A2E Deep emerald-navy tail end

    // 1. Textured Magnetar Core Sphere (Zero overexposed whitewash — crisp blue crust fissures & bright polar vents)
    const float rStar = 1.15;
    const float rStar2 = rStar * rStar;
    float starMask = 0.0;
    float tStarHit = 1e9;
    vec3 starCol = vec3(0.0);
    if (b2 < rStar2) {
        tStarHit = proj - sqrt(max(0.0, rStar2 - b2));
        vec3 pHit = -centerRel + rayDir * tStarHit;
        vec3 nStar = normalize(pHit);
        float NdotV = clamp(dot(nStar, -rayDir), 0.04, 1.0);
        float rimFres = pow(1.0 - NdotV, 2.4);
        float poleCap = pow(abs(dot(nStar, magAxis)), 4.6);

        vec3 rU = spinU * cos(spinPhase) + spinV * sin(spinPhase);
        vec3 rV = cross(spinAxis, rU);
        vec3 nLoc = vec3(dot(nStar, rU), dot(nStar, spinAxis), dot(nStar, rV));

        float f1 = bhSmoothFbm(nLoc.xy * 4.4 + vec2(nLoc.z * 2.1, -nLoc.z * 1.4));
        float f2 = bhSmoothFbm(nLoc.zy * 7.4 - vec2(f1 * 2.2, -f1 * 1.7));
        float fissure = pow(clamp(1.0 - abs(f2 * 2.0 - 1.0), 0.0, 1.0), 2.1);
        float plates = smoothstep(0.28, 0.76, f1);

        // High-contrast magnetized crust keeps deep cobalt #003380 plates visible beside bright #0080FF/#80C0FF magma veins
        starCol = mix(colDeepCrust, colBeamDeep * 0.92, plates);
        starCol = mix(starCol, colAzure8000FF * 1.05, fissure * 0.72);
        starCol = mix(starCol, colCoreIce * 1.10, pow(fissure, 2.2) * 0.65);
        starCol += colCoreIce * (rimFres * 0.72);
        // Tight luminous eruption caps strictly around magnetic North & South poles
        starCol = mix(starCol, colWhitePeak, clamp(poleCap * (0.85 + 0.35 * aimSurge), 0.0, 1.0));
        starMask = 1.0;
    }

    // Exterior atmospheric corona glow strictly OUTSIDE star disk edge (never fogs crust texture!)
    float bDist = sqrt(b2);
    float extDist = max(0.0, bDist - rStar * 0.94);
    float extCorona = exp(-extDist * 1.45) * (0.62 + 0.55 * aimSurge) * (1.0 - starMask) * blurAtten;
    float limbHalo = exp(-jzSqr((bDist - rStar * 1.02) * (1.0 / 0.16))) * (1.0 - starMask) * 0.85 * blurAtten;
    vec3 coronaCol = mix(colOuterNavy, colAzure8000FF, exp(-extDist * 2.2)) * extCorona
    + colCoreIce * limbHalo;

    float halfChord = sqrt(max(0.0, R_pul2 - b2));
    float tMinBound = max(0.0, proj - halfChord);
    float tMaxBound = proj + halfChord;

    // 2. Analytic Closest-Interval Polar Jets (20 focused steps strictly inside jet cone — ZERO step skipping!)
    vec3 pProj = -perpVec; // closest-to-origin point along rayDir
    float dDotA = dot(rayDir, magAxis);
    float sin2 = max(1e-4, 1.0 - dDotA * dDotA);
    float deltaC = clamp((dot(pProj, magAxis) * dDotA) / sin2, -R_pul, R_pul);
    float jetHalfSpan = clamp(4.6 / sqrt(sin2), 2.8, R_pul);
    float tJ0 = max(tMinBound, (proj + deltaC) - jetHalfSpan);
    float tJ1 = min(tMaxBound, (proj + deltaC) + jetHalfSpan);

    vec3 jetAccum = vec3(0.0);
    if (tJ1 > tJ0 + 1e-4) {
        const int STEPS_JET = 20;
        float dtJ = (tJ1 - tJ0) / float(STEPS_JET);
        for (int i = 0; i < STEPS_JET; ++i) {
            float tMid = tJ0 + (float(i) + 0.5) * dtJ;
            if (b2 < rStar2 && tMid > tStarHit) {
                continue; // Occluded behind opaque star sphere
            }
            vec3 p = -centerRel + rayDir * tMid;
            float r = length(p);
            if (r < rStar * 0.90) {
                continue;
            }

            // Gentle Parker-spiral sweep curvature as jet propagates away from star
            float sweepLag = max(0.0, r - rStar) * 0.075;
            float retPhase = spinPhase - sweepLag;
            vec3 eqRet = spinU * cos(retPhase) + spinV * sin(retPhase);
            vec3 magAtR = normalize(spinAxis * 0.74 + eqRet * 0.67);

            float zAlong = dot(p, magAtR);
            float sAbs = abs(zAlong);
            vec3 perpAxis = p - magAtR * zAlong;
            float dAxis = length(perpAxis);

            float coneRadius = 0.28 + 0.095 * max(0.0, sAbs - rStar * 0.65);
            float uRad = dAxis / coneRadius;
            if (uRad >= 2.6) {
                continue;
            }

            vec3 dipU = normalize(cross((abs(magAtR.y) < 0.92) ? vec3(0.0, 1.0, 0.0) : vec3(1.0, 0.0, 0.0), magAtR));
            vec3 dipV = cross(magAtR, dipU);
            float azJet = atan(dot(perpAxis, dipV), dot(perpAxis, dipU) + 1e-6);

            // Razor-sharp faceted radiation needles & periodic shock pulses along cone
            float s1 = 0.45 + 0.55 * cos(azJet * 7.0 + r * 0.55 - spinPhase * 2.0);
            float s2 = 0.50 + 0.50 * cos(azJet * 15.0 - r * 1.15 + spinPhase * 3.0);
            float pulseWave = 0.52 + 0.48 * cos(r * 1.55 - spinPhase * 4.0);
            float pulseCrest = smoothstep(0.66, 0.99, pulseWave);
            float poleExitBoost = exp(-max(0.0, r - rStar) * 0.34);
            float axialEnv = smoothstep(R_pul, 7.5, r) * (0.45 + 0.92 * poleExitBoost);

            float profCore = exp(-uRad * uRad * 5.2);
            float profMain = exp(-uRad * uRad * 1.35);
            float profSheath = exp(-uRad * uRad * 0.36);
            float ionShockRim = exp(-jzSqr((uRad - 1.16) * (1.0 / 0.22)));

            // Base #0080FF Jet Palette + Subtle Violet Fringe (#2B0080) + Controlled #00FF80 Accents
            vec3 sheathCol = mix(colOuterNavy, colAzure8000FF, smoothstep(0.10, 0.72, profMain));
            sheathCol = mix(sheathCol, mix(colOuterNavy, colTailIndigo, 0.65), (1.0 - profMain) * 0.42);
            vec3 bodyCol = mix(colBeamDeep, colBeamBody, clamp(profMain * s1, 0.0, 1.0));
            bodyCol = mix(bodyCol, colAzure8000FF, 0.35);

            float coreHot = clamp(profCore * (0.68 + 0.55 * pulseWave + poleExitBoost * 0.85), 0.0, 1.45);
            vec3 coreCol = mix(colCoreIce, colCoreBright, smoothstep(0.38, 0.92, coreHot));
            coreCol = mix(coreCol, colWhitePeak, smoothstep(0.84, 1.32, coreHot));

            // Restrained #00FF80 -> #00E676 ONLY along razor-thin core center line & traveling pulse peaks
            vec3 pulseAccentCol = mix(colPulseMint, colPulseGreen, clamp(poleExitBoost + pulseCrest * 0.65, 0.0, 1.0));
            float centerAccentMask = pow(profCore, 1.75) * (0.28 + 0.72 * pulseCrest) * 0.40;
            coreCol = mix(coreCol, pulseAccentCol * 1.25, centerAccentMask);

            vec3 beamCol = mix(sheathCol, bodyCol, smoothstep(0.08, 0.62, profMain));
            beamCol = mix(beamCol, coreCol, smoothstep(0.24, 0.82, profCore));

            // Thin #00CC6A -> #008060 outer ionized shock rim at low opacity
            vec3 ionRimCol = mix(colIonRimLo, colIonRimHi, clamp(pulseWave, 0.0, 1.0));
            beamCol = mix(beamCol, ionRimCol * 1.15, ionShockRim * 0.18);

            // Swept trailing wake shifts quickly to #005544 -> #001A2E + #2B0080 at outer tail (r > 9.0)
            float tailBlend = smoothstep(8.5, 22.5, r);
            float tailWave = 0.52 + 0.48 * cos(r * 1.25 - spinPhase * 3.0);
            vec3 tailCol = mix(mix(colTailDeepEm, colTailIndigo, 0.45), mix(colTailEmerald, colTailNavy, 0.48), tailWave);
            beamCol = mix(beamCol, tailCol, tailBlend * 0.70);

            float rayMod = 0.58 * s1 + 0.42 * s2;
            float jetDens = (profSheath * 0.20 + profMain * 0.68 + profCore * 1.32 + ionShockRim * 0.14)
            * (0.68 + 0.32 * pulseWave) * rayMod * axialEnv;
            jetAccum += beamCol * (jetDens * dtJ * 0.74 * blurAtten);
        }
    }

    // 3. Focused Dipole Magnetosphere Sphere Marching (28 tight steps strictly inside R_dip = 7.4)
    const float R_dip = 7.4;
    const float R_dip2 = R_dip * R_dip;
    vec3 dipoleAccum = vec3(0.0);
    if (b2 < R_dip2) {
        float halfDip = sqrt(max(0.0, R_dip2 - b2));
        float tD0 = max(0.0, proj - halfDip);
        float tD1 = proj + halfDip;
        if (b2 < rStar2) {
            tD1 = min(tD1, tStarHit); // Front half of magnetosphere arches cleanly in front of star
        }
        if (tD1 > tD0 + 1e-4) {
            const int STEPS_DIP = 28;
            float dtD = (tD1 - tD0) / float(STEPS_DIP);
            vec3 dipU = normalize(cross((abs(magAxis.y) < 0.92) ? vec3(0.0, 1.0, 0.0) : vec3(1.0, 0.0, 0.0), magAxis));
            vec3 dipV = cross(magAxis, dipU);
            for (int i = 0; i < STEPS_DIP; ++i) {
                float tMid = tD0 + (float(i) + 0.5) * dtD;
                vec3 p = -centerRel + rayDir * tMid;
                float r2 = dot(p, p);
                if (r2 < rStar2 * 0.85) {
                    continue;
                }
                float r = sqrt(r2);
                float zA = dot(p, magAxis);
                vec3 perpA = p - magAxis * zA;
                float cosLat2 = clamp(1.0 - (zA * zA) / max(r2, 1e-4), 0.03, 1.0);
                float Lshell = r / cosLat2;

                float ring1 = exp(-jzSqr((Lshell - 2.05) * (1.0 / 0.17)));
                float ring2 = exp(-jzSqr((Lshell - 2.80) * (1.0 / 0.19)));
                float ring3 = exp(-jzSqr((Lshell - 3.70) * (1.0 / 0.22)));
                float ring4 = exp(-jzSqr((Lshell - 4.75) * (1.0 / 0.25)));
                float ring5 = exp(-jzSqr((Lshell - 5.95) * (1.0 / 0.28)));

                float azD = atan(dot(perpA, dipV), dot(perpA, dipU) + 1e-6);
                float arc1 = jzCube(0.5 + 0.5 * cos(azD * 7.0 + 0.8 - spinPhase));
                float arc2 = pow(0.5 + 0.5 * cos(azD * 10.0 + 3.1 - spinPhase * 2.0), 3.4);

                float fInt = (ring1 * (0.28 + 0.72 * arc1)
                + ring2 * (0.25 + 0.75 * arc2) * 0.92
                + ring3 * (0.22 + 0.78 * arc1) * 0.76
                + ring4 * (0.18 + 0.82 * arc2) * 0.58
                + ring5 * (0.14 + 0.86 * arc1) * 0.42)
                * smoothstep(R_dip, 1.6, r);

                vec3 loopCol = mix(colAzure8000FF, colCoreIce, smoothstep(4.2, 1.9, Lshell) * 0.65);
                loopCol = mix(loopCol, mix(colTailIndigo * 2.4, colCoreIce, 0.28), smoothstep(3.4, 5.8, Lshell) * 0.52);
                dipoleAccum += loopCol * (fInt * dtD * 0.62 * blurAtten);
            }
        }
    }

    vec3 totalPulsar = mix(coronaCol, starCol, starMask) + jetAccum + dipoleAccum;
    // Soft hue-preserving peak rolloff protects textured star & keeps #0080FF/#00FF80 vivid under ACES
    float maxP = max(totalPulsar.r, max(totalPulsar.g, totalPulsar.b));
    if (maxP > 1.38) {
        float compP = 1.38 + (maxP - 1.38) / (1.0 + (maxP - 1.38) * 0.56);
        totalPulsar *= (compP / maxP);
    }
    return baseSky + totalPulsar;
}


#endif // JING_HWRT_END_CELESTIALS_GLSL
