// =============================================================================
// JingZero Modular Semantic AAA BRDFs, Emissive Scanner & Visibility Helpers
// Included by 04_terrain_pbr.rchit
// =============================================================================

struct SemanticMaterialWeights {
    float skinSss;      // Universal human/mob skin melanin SSS weight
    float hairAniso;    // Marschner/Chiang anisotropic hair strand weight
    float clothSheen;   // Charlie microfiber sheen (wool/carpet/clothes/capes)
    float foliageTrans; // Thin-foliage backlit translucency (leaves/grass/flowers)
    float clearcoat;    // Dielectric lacquer / rain-wet sheen coat
    vec3  sssTint;      // Hemoglobin warm red-orange (skin) or cool scatter (snow/ice)
};

SemanticMaterialWeights classifySemanticMaterial(
    vec3 linearAlbedo, float roughness, float metalness, float edgeCurv, uint pbrFlags) {
    SemanticMaterialWeights w;
    w.skinSss = 0.0;
    w.hairAniso = 0.0;
    w.clothSheen = 0.0;
    w.foliageTrans = 0.0;
    w.clearcoat = 0.0;
    w.sssTint = vec3(1.0, 0.36, 0.18);

    vec3 srgb = jzLinearToSrgbApprox(linearAlbedo);
    vec3 hsv = rgbToHsv(srgb);
    float luma = dot(linearAlbedo, LUMA_WEIGHTS);

    bool isEntity = (pbrFlags & PBR_FLAG_IS_ENTITY_PART) != 0u;
    bool isCutout = (pbrFlags & PBR_FLAG_ALPHA_CUTOUT) != 0u;
    bool isFoliage = isCutout || ((pbrFlags & (PBR_FLAG_FOLIAGE_TINT | PBR_FLAG_AAA_FOLIAGE_SSS)) != 0u);

    if (isEntity) {
        float skinHueW = hueBandWeight(hsv.x, 342.0 / 360.0, 46.0 / 360.0);
        float skinSatW = smoothstep(0.10, 0.22, hsv.y) * (1.0 - smoothstep(0.58, 0.78, hsv.y));
        float skinValW = smoothstep(0.06, 0.14, hsv.z) * (1.0 - smoothstep(0.96, 1.0, hsv.z));
        float warmOrder = (srgb.r >= srgb.g * 0.94 && srgb.g >= srgb.b * 0.86) ? 1.0 : 0.0;
        float nonMetal = 1.0 - smoothstep(0.15, 0.45, metalness);
        w.skinSss = clamp(skinHueW * skinSatW * skinValW * warmOrder * nonMetal * 0.85, 0.0, 0.85);
        w.sssTint = mix(vec3(0.95, 0.22, 0.10), vec3(1.0, 0.44, 0.24), smoothstep(0.15, 0.72, hsv.z));

        float hairDarkOrBlonde = (1.0 - smoothstep(0.18, 0.44, luma))
        + smoothstep(0.08, 0.15, hsv.x) * (1.0 - smoothstep(0.16, 0.22, hsv.x)) * smoothstep(0.25, 0.65, hsv.y) * 0.75;
        float strandContrast = smoothstep(0.46, 0.68, edgeCurv);
        w.hairAniso = clamp(hairDarkOrBlonde * (0.45 + 0.55 * strandContrast) * (1.0 - w.skinSss) * nonMetal * 0.75, 0.0, 0.75);

        float matteCloth = smoothstep(0.45, 0.78, roughness) * nonMetal;
        w.clothSheen = clamp(matteCloth * (1.0 - w.skinSss) * (1.0 - w.hairAniso) * 0.72, 0.0, 0.72);
    } else {
        if (isFoliage && (pbrFlags & PBR_FLAG_TRANSLUCENT) == 0u) {
            w.foliageTrans = isCutout ? 0.78 : 0.35;
        }
        if ((pbrFlags & PBR_FLAG_TRANSLUCENT) == 0u && metalness < 0.05 && hsv.y < 0.12 && luma > 0.62 && roughness > 0.35) {
            w.skinSss = clamp(smoothstep(0.62, 0.85, luma) * (1.0 - hsv.y * 6.0) * 0.55, 0.0, 0.55);
            w.sssTint = vec3(0.68, 0.84, 1.0);
        }
        if ((pbrFlags & PBR_FLAG_SHARED_PHYSICS) != 0u && roughness > 0.72 && metalness < 0.05) {
            w.clothSheen = 0.68;
        }
    }

    float rainWetCoat = getFluidRainStrength() * smoothstep(0.15, 0.65, 1.0 - roughness) * 0.55;
    if ((pbrFlags & PBR_FLAG_CLEARCOAT) != 0u) {
        w.clearcoat = 0.85;
    } else {
        w.clearcoat = clamp(rainWetCoat, 0.0, 0.65);
    }
    return w;
}

vec3 evaluateBurleySSS(vec3 N, vec3 V, vec3 L, vec3 albedo, vec3 sssTint, float sssWeight) {
    if (sssWeight <= 0.005) return vec3(0.0);
    float rawNdotL = dot(N, L);
    float wrapNarrow = clamp((rawNdotL + 0.35) / 1.35, 0.0, 1.0);
    float wrapWide = clamp((rawNdotL + 0.68) / 1.68, 0.0, 1.0);
    float terminator = smoothstep(-0.55, 0.25, rawNdotL) * (1.0 - smoothstep(0.15, 0.85, rawNdotL));
    vec3 wrapScatter = (sssTint * (wrapWide * 0.55 + terminator * 0.42) + vec3(wrapNarrow * 0.25)) * (albedo / PI);
    float backDot = clamp(dot(V, -L + N * 0.35), 0.0, 1.0);
    vec3 backTrans = sssTint * albedo * (pow(backDot, 3.2) * 0.45);
    return (wrapScatter + backTrans) * sssWeight;
}

vec3 evaluateMarschnerHairBSDF(vec3 N, vec3 T, vec3 V, vec3 L, vec3 albedo, float roughness, float hairWeight) {
    if (hairWeight <= 0.005) return vec3(0.0);
    float sinThetaI = clamp(dot(L, T), -0.99, 0.99);
    float sinThetaO = clamp(dot(V, T), -0.99, 0.99);
    float cosThetaI = sqrt(max(1e-4, 1.0 - sinThetaI * sinThetaI));
    float cosThetaO = sqrt(max(1e-4, 1.0 - sinThetaO * sinThetaO));
    float sinThetaH = clamp(sinThetaI + sinThetaO, -1.0, 1.0);

    float betaR = max(0.08, roughness * 0.38);
    float betaTRT = betaR * 2.0;
    float shiftR = -0.07;
    float shiftTRT = 0.10;

    float dR = sinThetaH - shiftR;
    float M_R = exp(-(dR * dR) / max(1e-4, 2.0 * betaR * betaR)) / max(0.08, betaR * 2.5066);
    float dTRT = sinThetaH - shiftTRT;
    float M_TRT = exp(-(dTRT * dTRT) / max(1e-4, 2.0 * betaTRT * betaTRT)) / max(0.12, betaTRT * 2.5066);

    vec3 Lperp = normalize(L - T * sinThetaI + N * 1e-4);
    vec3 Vperp = normalize(V - T * sinThetaO + N * 1e-4);
    float cosPhi = dot(Lperp, Vperp);
    float F_hair = 0.046 + 0.954 * jzPow5(clamp(1.0 - max(0.0, dot(N, V)), 0.0, 1.0));

    vec3 lobeR = vec3(0.28) * F_hair * M_R * (0.5 + 0.5 * max(0.0, cosPhi));
    vec3 lobeTRT = (albedo * albedo) * (1.0 - F_hair) * M_TRT * 0.55;
    float ttRim = jzPow4(clamp(-cosPhi, 0.0, 1.0)) * (1.0 - F_hair);
    vec3 lobeTT = sqrt(max(albedo, vec3(0.02))) * ttRim * 0.38;

    return (lobeR + lobeTRT + lobeTT) * (cosThetaI * cosThetaO) * hairWeight * 0.65;
}

vec3 evaluateCharlieSheenBRDF(vec3 N, vec3 V, vec3 L, vec3 albedo, float roughness, float clothWeight) {
    if (clothWeight <= 0.005) return vec3(0.0);
    float NdotL = max(0.0, dot(N, L));
    float NdotV = max(1e-4, dot(N, V));
    if (NdotL <= 0.0) return vec3(0.0);
    vec3 H = normalize(V + L);
    float NdotH = clamp(dot(N, H), 0.0, 1.0);
    float sin2H = max(1e-4, 1.0 - NdotH * NdotH);
    float invR = 1.0 / clamp(roughness * roughness, 0.12, 1.0);
    float D_charlie = (2.0 + invR) * pow(sin2H, invR * 0.5) / (2.0 * PI);
    float V_ashikhmin = 1.0 / max(4.0 * (NdotL + NdotV - NdotL * NdotV), 0.05);
    vec3 sheenCol = mix(vec3(1.0), sqrt(max(albedo, vec3(0.04))), 0.45);
    return sheenCol * (D_charlie * V_ashikhmin * NdotL * 0.22 * clothWeight);
}

vec3 evaluateThinFoliageTranslucency(vec3 N, vec3 V, vec3 L, vec3 albedo, float foliageWeight) {
    if (foliageWeight <= 0.005) return vec3(0.0);
    float backLit = pow(clamp(dot(V, -L + N * 0.42), 0.0, 1.0), 3.2);
    float sideWrap = clamp((dot(-N, L) + 0.45) / 1.45, 0.0, 1.0);
    vec3 warmLeafTint = albedo * vec3(1.08, 1.18, 0.68);
    return warmLeafTint * (backLit * 0.36 + sideWrap * 0.14) * (1.0 / PI) * foliageWeight;
}

// True Beer-Lambert chlorophyll absorption transmittance for leaves/grass,
// smoothly preserving petal hue for non-green flowers & Nether vines.
vec3 evaluateBeerLambertChlorophyllTint(vec3 albedo, float opticalDepth) {
    float maxC = max(albedo.r, max(albedo.g, albedo.b));
    float minC = min(albedo.r, min(albedo.g, albedo.b));
    float sat = (maxC > 1e-4) ? ((maxC - minC) / maxC) : 0.0;
    float greenBias = smoothstep(0.92, 1.14, albedo.g / max(max(albedo.r, albedo.b), 0.02));
    vec3 chloroAbsorb = exp(-opticalDepth * vec3(1.52, 0.30, 2.28));
    vec3 leafGreen = max(albedo, vec3(0.03, 0.08, 0.02)) * chloroAbsorb * 2.15;
    vec3 petalTrans = pow(clamp(albedo, vec3(0.04), vec3(1.0)), vec3(1.0 + opticalDepth * 0.38)) * mix(vec3(1.0), vec3(1.18, 1.12, 1.02), clamp(sat, 0.0, 1.0));
    return clamp(mix(petalTrans, leafGreen, greenBias), vec3(0.0), vec3(1.65));
}

float evaluateHenyeyGreensteinFoliage(float cosTheta, float g) {
    float g2 = g * g;
    float denom = max(0.08, 1.0 + g2 - 2.0 * g * cosTheta);
    return clamp((1.0 - g2) / (4.0 * PI * denom * sqrt(denom)), 0.0, 2.6);
}

bool isBotanicalFoliageSurface(vec3 albedo, float metalness, float roughness, uint pbrFlags, bool isEntityPart) {
    if (isEntityPart || metalness >= 0.14) {
        return false;
    }
    if ((pbrFlags & (PBR_FLAG_FOLIAGE_TINT | PBR_FLAG_AAA_FOLIAGE_SSS)) != 0u) {
        return true;
    }
    if ((pbrFlags & PBR_FLAG_ALPHA_CUTOUT) == 0u || roughness < 0.20) {
        return false;
    }
    float maxC = max(albedo.r, max(albedo.g, albedo.b));
    float minC = min(albedo.r, min(albedo.g, albedo.b));
    float sat = (maxC > 1e-4) ? ((maxC - minC) / maxC) : 0.0;
    bool isGreenish = (albedo.g >= albedo.r * 0.94) && (albedo.g >= albedo.b * 1.02) && (maxC > 0.025);
    bool isVibrantBotanical = (sat >= 0.26) && (maxC > 0.08);
    return isGreenish || isVibrantBotanical;
}

vec3 evaluateAaaFoliageLightTrans(vec3 N, vec3 V, vec3 L, vec3 albedo, vec3 lightColor, float opticalDepth) {
    // Forward scattering through thin leaf blade toward viewer (-V aligned with light dir -L? Actually ray from light is -L, view ray from eye is -V)
    float hg = evaluateHenyeyGreensteinFoliage(clamp(dot(-V, L), -1.0, 1.0), 0.62);
    float backWrap = clamp((dot(-N, L) + 0.55) / 1.55, 0.0, 1.0);
    float frontWrap = clamp((dot(N, L) + 0.35) / 1.35, 0.0, 1.0);
    float phase = clamp(hg * 0.62 + backWrap * 0.50 + frontWrap * 0.16, 0.0, 2.2);
    vec3 tint = evaluateBeerLambertChlorophyllTint(albedo, opticalDepth);
    return tint * lightColor * (phase * (1.0 / PI));
}

vec3 evaluateAaaFoliageCuticleSpec(vec3 N, vec3 V, vec3 L, float cuticleRough, vec3 lightColor) {
    float NdotL = max(0.0, dot(N, L));
    if (NdotL <= 0.001) return vec3(0.0);
    float NdotV = max(0.02, dot(N, V));
    vec3 H = normalize(V + L);
    float NdotH = max(0.0, dot(N, H));
    float VdotH = max(0.0, dot(V, H));
    float a = clamp(cuticleRough, 0.16, 0.42);
    a *= a;
    float a2 = max(1e-4, a * a);
    float den = NdotH * NdotH * (a2 - 1.0) + 1.0;
    float D = a2 / (PI * den * den + 1e-5);
    float F = 0.048 + 0.952 * jzPow5(clamp(1.0 - VdotH, 0.0, 1.0));
    float gV = NdotL * sqrt((-NdotV * a2 + NdotV) * NdotV + a2);
    float gL = NdotV * sqrt((-NdotL * a2 + NdotL) * NdotL + a2);
    float G = 0.5 / max(gV + gL, 1e-5);
    // Soft waxy specular peak + dielectric micro-sheen
    return lightColor * min(D * F * G * NdotL, 3.2);
}

vec3 evaluateAaaFoliageSkyCanopy(vec3 N, vec3 V, vec3 albedo, vec3 skyZenith, vec3 skyHorizon, float skyLightNorm, float envAmbient, float cuticleRough) {
    vec3 R = reflect(-V, N);
    float ndv = max(0.03, dot(N, V));
    float fresnel = 0.048 + (1.0 - 0.048) * jzPow5(clamp(1.0 - ndv, 0.0, 1.0));
    // Waxy cuticle specular sky reflection across all viewing angles
    vec3 reflSky = mix(skyHorizon * 0.85, skyZenith * 1.25, clamp(R.y * 0.55 + 0.45, 0.0, 1.0)) * max(0.22, envAmbient);
    float skyOpen = max(skyLightNorm * skyLightNorm, 0.05);
    vec3 cuticleRefl = reflSky * (fresnel * mix(1.0, 0.35, clamp((cuticleRough - 0.18) / 0.24, 0.0, 1.0)) * skyOpen * 0.88);
    // Looking UP from underneath a canopy (-V.y > 0): luminous emerald Beer-Lambert sky light bleeding through leaves!
    float upLook = smoothstep(-0.22, 0.72, -V.y);
    float underLeafFace = smoothstep(-0.55, 0.45, -N.y);
    float canopySky = max(skyLightNorm, 0.22);
    vec3 overheadSky = mix(skyHorizon * 0.75, skyZenith * 1.35, clamp(0.45 + upLook * 0.55, 0.0, 1.0)) * max(0.28, envAmbient);
    vec3 chloroTint = evaluateBeerLambertChlorophyllTint(albedo, 0.78);
    vec3 underCanopyGlow = chloroTint * overheadSky * (canopySky * (0.16 + 0.62 * upLook + 0.28 * underLeafFace) * 0.68);
    return cuticleRefl + underCanopyGlow;
}

vec3 evaluateOmegaPBR(vec3 N, vec3 T, vec3 B, vec3 V, vec3 L, vec3 albedo, float roughness, float metalness, float edgeMask, uint pbrFlags) {
    SemanticMaterialWeights sem = classifySemanticMaterial(albedo, roughness, metalness, edgeMask, pbrFlags);

    vec3 H = normalize(V + L);
    float NdotL = max(0.0, dot(N, L));
    float NdotV = max(1e-5, dot(N, V));
    float NdotH = max(0.0, dot(N, H));
    float VdotH = max(0.0, dot(V, H));

    vec3 sssTerm = evaluateBurleySSS(N, V, L, albedo, sem.sssTint, sem.skinSss);
    vec3 foliageTerm = evaluateThinFoliageTranslucency(N, V, L, albedo, sem.foliageTrans);
    if (NdotL <= 0.0) {
        return sssTerm + foliageTerm;
    }

    float perceptualRoughness = clamp(roughness, 0.045, 1.0);
    vec3 F0 = mix(vec3(0.04), albedo, metalness);

    float alpha = perceptualRoughness * perceptualRoughness;
    float alpha2 = max(1e-6, alpha * alpha);
    float denom = NdotH * NdotH * (alpha2 - 1.0) + 1.0;
    float D = alpha2 / (PI * denom * denom + 1e-7);

    vec3 F = F0 + (vec3(1.0) - F0) * jzPow5(clamp(1.0 - VdotH, 0.0, 1.0));

    float lambdaV = NdotL * sqrt((-NdotV * alpha2 + NdotV) * NdotV + alpha2);
    float lambdaL = NdotV * sqrt((-NdotL * alpha2 + NdotL) * NdotL + alpha2);
    float G = 0.5 / max(lambdaV + lambdaL, 1e-5);

    vec3 specular = D * F * G;

    float E_ss = clamp(1.0 - perceptualRoughness * (0.28 + 0.52 * perceptualRoughness * (1.0 - NdotV)), 0.18, 1.0);
    vec3  F_avg = F0 + (1.0 - F0) * 0.047619;
    vec3  fms = (F_avg * F_avg * E_ss) / max(vec3(1e-4), (1.0 - F_avg * (1.0 - E_ss)));
    vec3  energyComp = 1.0 + fms * ((1.0 - E_ss) / E_ss);
    specular *= energyComp;

    float fd90 = 0.5 + 2.0 * VdotH * VdotH * perceptualRoughness;
    float lightScatter = 1.0 + (fd90 - 1.0) * jzPow5(clamp(1.0 - NdotL, 0.0, 1.0));
    float viewScatter = 1.0 + (fd90 - 1.0) * jzPow5(clamp(1.0 - NdotV, 0.0, 1.0));
    float oneMinusReflectivity = 0.96 * (1.0 - clamp(metalness, 0.0, 1.0));
    vec3  diffuse = (vec3(1.0) - F) * oneMinusReflectivity * (albedo / PI) * lightScatter * viewScatter;
    diffuse *= (1.0 - sem.skinSss * 0.52);

    vec3 clearcoatSpec = vec3(0.0);
    float clearcoatAtten = 1.0;
    if (sem.clearcoat > 0.01) {
        const float ccAlpha = 0.0064;
        float ccAlpha2 = ccAlpha * ccAlpha;
        float ccDenom = NdotH * NdotH * (ccAlpha2 - 1.0) + 1.0;
        float D_cc = ccAlpha2 / (PI * ccDenom * ccDenom + 1e-6);
        float F_cc = (0.04 + 0.96 * jzPow5(clamp(1.0 - VdotH, 0.0, 1.0))) * sem.clearcoat;
        float G_cc = 0.25 / max(VdotH * VdotH, 0.08);
        clearcoatSpec = vec3(D_cc * F_cc * G_cc * NdotL);
        clearcoatAtten = 1.0 - F_cc * 0.75;
    }

    vec3 hairTerm = evaluateMarschnerHairBSDF(N, T, V, L, albedo, perceptualRoughness, sem.hairAniso);
    vec3 sheenTerm = evaluateCharlieSheenBRDF(N, V, L, albedo, perceptualRoughness, sem.clothSheen);

    vec3 anisoGlare = vec3(0.0);
    if (getAnisoGlareMode() > 0u) {
        anisoGlare = evaluateCrossAnisotropicGlareBRDF(N, T, B, V, L, albedo, roughness, metalness, 0.008) * 1.35;
    }

    return ((diffuse + specular) * NdotL + sssTerm + foliageTerm + hairTerm + sheenTerm) * clearcoatAtten
    + clearcoatSpec + anisoGlare;
}

vec3 evaluateOmegaPBR(vec3 N, vec3 T, vec3 B, vec3 V, vec3 L, vec3 albedo, float roughness, float metalness, float edgeMask) {
    return evaluateOmegaPBR(N, T, B, V, L, albedo, roughness, metalness, edgeMask, 0u);
}

vec3 evaluateGlassDirectBRDF(vec3 N, vec3 V, vec3 L, float roughness, vec3 glassAlbedo, float glassAlpha) {
    vec3 H = normalize(V + L);
    float NdotL = max(0.0, dot(N, L));
    float NdotV = max(1e-5, dot(N, V));
    float NdotH = max(0.0, dot(N, H));
    float VdotH = max(0.0, dot(V, H));
    if (NdotL <= 0.0) {
        return vec3(0.0);
    }

    float ior = getGlassIor();
    float r0 = (ior - 1.0) / (ior + 1.0);
    float F0 = r0 * r0;
    float effR = clamp(roughness, 0.025, 0.22);
    float alpha = effR * effR;
    float alpha2 = max(1e-5, alpha * alpha);
    float denom = NdotH * NdotH * (alpha2 - 1.0) + 1.0;
    float D = alpha2 / (PI * denom * denom + 1e-5);
    float F = F0 + (1.0 - F0) * jzPow5(clamp(1.0 - VdotH, 0.0, 1.0));

    float lambdaV = NdotL * sqrt((-NdotV * alpha2 + NdotV) * NdotV + alpha2);
    float lambdaL = NdotV * sqrt((-NdotL * alpha2 + NdotL) * NdotL + alpha2);
    float G = 0.5 / max(lambdaV + lambdaL, 1e-5);

    float maxC = max(glassAlbedo.r, max(glassAlbedo.g, glassAlbedo.b));
    float minC = min(glassAlbedo.r, min(glassAlbedo.g, glassAlbedo.b));
    float sat = (maxC > 1e-4) ? ((maxC - minC) / maxC) : 0.0;
    vec3 specTint = mix(vec3(1.0), glassAlbedo / max(maxC, 0.08), sat * 0.28);
    vec3 specular = specTint * (D * F * G);
    float frameMask = smoothstep(0.55, 0.92, glassAlpha);
    vec3 frameDiff = glassAlbedo * (frameMask * 0.65 / PI) * (1.0 - F);
    return (specular + frameDiff) * NdotL;
}

vec3 evaluateWaterDirectBRDF(vec3 N, vec3 V, vec3 L, float roughness, vec3 waterTint) {
    vec3 H = normalize(V + L);
    float NdotL = max(0.0, dot(N, L));
    float NdotV = max(1e-5, dot(N, V));
    float NdotH = max(0.0, dot(N, H));
    float VdotH = max(0.0, dot(V, H));
    if (NdotL <= 0.0) {
        return vec3(0.0);
    }

    float alpha = roughness * roughness;
    float alpha2 = max(1e-5, alpha * alpha);
    float denom = NdotH * NdotH * (alpha2 - 1.0) + 1.0;
    float D = alpha2 / (PI * denom * denom + 1e-5);
    float F = 0.02 + 0.98 * jzPow5(clamp(1.0 - VdotH, 0.0, 1.0));

    float lambdaV = NdotL * sqrt((-NdotV * alpha2 + NdotV) * NdotV + alpha2);
    float lambdaL = NdotV * sqrt((-NdotL * alpha2 + NdotL) * NdotL + alpha2);
    float G = 0.5 / max(lambdaV + lambdaL, 1e-5);

    vec3 specular = vec3(D * F * G);
    vec3 subScatter = waterTint * (0.035 / PI) * (1.0 - F);
    return (specular + subScatter) * NdotL;
}

uint rchitPcgHash(uint seed) {
    uint state = seed * 747796405u + 2891336453u;
    uint word = ((state >> ((state >> 28u) + 4u)) ^ state) * 277803737u;
    return (word >> 22u) ^ word;
}

float rchitRand(inout uint seed) {
    seed = rchitPcgHash(seed);
    return float(seed) / 4294967296.0;
}

vec3 jitterConeDirection(vec3 dir, float sinHalfAngle, float u1, float u2) {
    vec3 w = normalize(dir);
    vec3 up = abs(w.y) < 0.999 ? vec3(0.0, 1.0, 0.0) : vec3(1.0, 0.0, 0.0);
    vec3 t = normalize(cross(up, w));
    vec3 b = cross(w, t);
    float phi = 2.0 * PI * u1;
    float r = sinHalfAngle * sqrt(u2);
    return normalize(w + t * (cos(phi) * r) + b * (sin(phi) * r));
}

void evaluateScannedEmissive(
    PbrMaterialSample mat,
    out vec3 outEmissive,
    out float outEmissiveMask,
    out float outDarkDamp,
    out vec3 outUnifiedMeanColor,
    out float outUnifiedLightNorm) {
    float pixEnergy = computeLuminanceEnergy(mat.albedo);
    float texMin = 1.0;
    float texMax = 0.0;
    float texMean = pixEnergy;
    vec3  meanColor = mat.albedo;

    if (mat.is5ChEmissive) {
        int numLevels = max(1, textureQueryLevels(BlockTextures));
        int maxMip = numLevels - 1;
        int scanMip = max(0, maxMip - 1);
        ivec2 scanDim = max(textureSize(BlockTextures, scanMip).xy, ivec2(1));
        int sliceIdx = int(mat.emissiveSliceId);

        float sumE = 0.0;
        float cnt = 0.0;
        int sxMax = min(scanDim.x, 2);
        int syMax = min(scanDim.y, 2);
        for (int sy = 0; sy < syMax; ++sy) {
            for (int sx = 0; sx < sxMax; ++sx) {
                vec3 c = texelFetch(BlockTextures, ivec3(sx, sy, sliceIdx), scanMip).rgb;
                float e = computeLuminanceEnergy(c);
                texMin = min(texMin, e);
                texMax = max(texMax, e);
                sumE += e;
                cnt += 1.0;
            }
        }
        vec3 globalAvg = textureLod(BlockTextures, vec3(0.5, 0.5, float(mat.emissiveSliceId)), float(maxMip)).rgb;
        float globalE = computeLuminanceEnergy(globalAvg);
        texMean = mix(sumE / max(cnt, 1.0), globalE, 0.5);
        meanColor = globalAvg;
    } else {
        uint safeEmTexId = min(mat.emissiveSliceId, 4095u);
        ivec2 texDim = max(textureSize(globalTextures[nonuniformEXT(safeEmTexId)], 0), ivec2(16));
        vec2 stepUV = 3.5 / vec2(texDim);
        vec2 taps[5] = vec2[5](vec2(0.0), vec2(-1.0, -1.0), vec2(1.0, -1.0), vec2(-1.0, 1.0), vec2(1.0, 1.0));
        float sumE = 0.0;
        vec3  sumCol = vec3(0.0);
        for (int ti = 0; ti < 5; ++ti) {
            vec2 tapUV = clamp(mat.emissiveUv + taps[ti] * stepUV, vec2(0.0), vec2(1.0));
            vec3 srgb = textureLod(globalTextures[nonuniformEXT(safeEmTexId)], tapUV, 0.0).rgb;
            vec3 lin = jzSrgbToLinear(srgb);
            float e = computeLuminanceEnergy(lin);
            texMin = min(texMin, e);
            texMax = max(texMax, e);
            sumE += e;
            sumCol += lin;
        }
        texMean = sumE * 0.20;
        meanColor = sumCol * 0.20;
    }

    float dynRange = max(texMax - texMin, 0.0);
    float lowKnee = mix(texMin, texMean, 0.72);
    float highKnee = max(mix(texMean, texMax, 0.85), lowKnee + 0.14);
    float relRange = clamp((pixEnergy - lowKnee) / max(highKnee - lowKnee, 0.10), 0.0, 1.0);
    float uniformW = 1.0 - smoothstep(0.04, 0.14, dynRange);
    float rel = mix(relRange, smoothstep(0.18, 0.82, pixEnergy), uniformW);
    float blindMask = rel * rel * (3.0 - 2.0 * rel);

    float lightNorm = 1.0;
    float darkDampMin = 0.42;
    float maxHdrGain = 3.6;
    float finalMask = blindMask;

    if (mat.is5ChEmissive && mat.emissiveSliceId > 0u && mat.emissiveSliceId < 1024u) {
        EmissiveSliceConfig cfg = emissiveConfigs[mat.emissiveSliceId];
        if (cfg.header.x > 0.001) {
            lightNorm = clamp(cfg.header.x, 0.0, 1.0);
            float blindW = clamp(cfg.header.y, 0.0, 1.0);
            darkDampMin = clamp(cfg.header.z, 0.05, 1.0);
            maxHdrGain = clamp(cfg.header.w, 0.5, 10.0);

            vec3 srgbPix = jzLinearToSrgbApprox(mat.albedo);
            vec3 hsv = rgbToHsv(srgbPix);

            float hueEmit = 0.0;
            bool hasBands = false;
            float valMins[4] = float[4](cfg.bandValMin.x, cfg.bandValMin.y, cfg.bandValMin.z, cfg.bandValMin.w);
            for (int b = 0; b < 4; ++b) {
                float bandEm = cfg.band[b].w;
                if (bandEm <= 0.001) continue;
                hasBands = true;
                float hw = hueBandWeight(hsv.x, cfg.band[b].x, cfg.band[b].y);
                float sw = smoothstep(max(0.0, cfg.band[b].z - 0.12), cfg.band[b].z + 0.08, hsv.y);
                float vw = smoothstep(max(0.0, valMins[b] - 0.14), valMins[b] + 0.10, hsv.z);
                hueEmit = max(hueEmit, hw * sw * vw * bandEm);
            }
            if (hasBands) {
                finalMask = clamp(max(hueEmit, blindMask * blindW), 0.0, 1.5);
            } else {
                finalMask = blindMask;
            }
        }
    }

    outDarkDamp = mix(darkDampMin, 1.0, smoothstep(texMin, max(texMean, texMin + 0.06), pixEnergy));

    float meanLuma = max(dot(meanColor, LUMA_WEIGHTS), 1e-4);
    vec3  satMean = max(mix(vec3(meanLuma), meanColor, 1.44), vec3(0.0));
    float satMeanE = max(computeLuminanceEnergy(satMean), 0.05);
    vec3  normSatMean = satMean * (pixEnergy / satMeanE);
    vec3  emissiveCol = mix(mat.albedo, normSatMean, 0.40);

    vec3  unifiedNormCol = satMean * (max(texMean, 0.24) / satMeanE);
    outUnifiedMeanColor = unifiedNormCol * lightNorm * maxHdrGain * 1.35;
    outUnifiedLightNorm = lightNorm;

    float hdrGain = finalMask * lightNorm * maxHdrGain;
    outEmissive = emissiveCol * hdrGain;
    outEmissiveMask = clamp(finalMask * lightNorm, 0.0, 1.0);
}

float traceVisibilityRayDist(vec3 origin, vec3 dir, float maxShadowDist, bool fastOpaqueTerminate, out vec3 outTint) {
    if (!jzIsFiniteRay(origin, dir) || !(maxShadowDist > 0.004) || isinf(maxShadowDist)) {
        outTint = vec3(1.0);
        return 1.0;
    }
    shadowPrd.visibility = float16_t(0.0);
    shadowPrd.shadowColorTint = f16vec3(1.0);
    uint shadowFlags = fastOpaqueTerminate
    ? (gl_RayFlagsSkipClosestHitShaderEXT | gl_RayFlagsTerminateOnFirstHitEXT | gl_RayFlagsOpaqueEXT)
    : gl_RayFlagsSkipClosestHitShaderEXT;
    traceRayEXT(
        topLevelAS,
        shadowFlags,
        0xFF,
        1,
        2,
        1,
        origin,
        0.004,
        dir,
        maxShadowDist,
        1
    );
    outTint = vec3(shadowPrd.shadowColorTint);
    float vis = float(shadowPrd.visibility);
    float vklVis = 1.0;
    if (vis > 0.005 && isOpenVklVolumeActive()) {
        float d1 = sampleOpenVklAtmoDensity(origin + dir * 2.2);
        float d2 = sampleOpenVklAtmoDensity(origin + dir * 5.8);
        vklVis = exp(-(d1 + d2) * 1.35);
    }
    return vis * vklVis;
}

float traceVisibilityRay(vec3 origin, vec3 dir, out vec3 outTint) {
    bool fastOpaque = (prd.bounceIndex > 0u) || (gl_HitTEXT > 16.0);
    float maxShadowDist = (prd.bounceIndex > 0u) ? 48.0 : 96.0;
    return traceVisibilityRayDist(origin, dir, maxShadowDist, fastOpaque, outTint);
}

// 3-head Wither lighthouse spotlights (#C0C0C0 silver-white, 20 deg inner / 39 deg outer cone)
// Traces AT MOST 1 checkerboard fast-opaque shadow ray clamped strictly to the dominant spotlight distance
// (prevents 6x 96m per-pixel ray explosions when multiple Withers are active!).
vec3 evaluateWitherSpotlights(vec3 worldPos, vec3 shadingN, vec3 V, vec3 albedo, float roughness, float metalness, float ao, bool castShadowRay) {
    if (camera.witherSpotPosRange[0].w <= 0.0) {
        return vec3(0.0);
    }
    const vec3 kSpotLinearColor = vec3(0.5271, 0.5271, 0.5271);
    const float kCosOuter = 0.9426415;
    vec3 accum = vec3(0.0);
    float bestWeight = 0.0;
    vec3 bestLspot = vec3(0.0, 1.0, 0.0);
    float bestDist = 0.0;

    for (int i = 0; i < 12; ++i) {
        vec4 pr = camera.witherSpotPosRange[i];
        if (pr.w <= 0.0) continue;
        vec3 toLight = pr.xyz - worldPos;
        float distSq = dot(toLight, toLight);
        float maxDist = pr.w;
        if (distSq >= maxDist * maxDist || distSq < 0.0025) continue;
        float dist = sqrt(distSq);
        vec3 Lspot = toLight / dist;
        vec4 dc = camera.witherSpotDirCosIn[i];
        float spotCos = dot(-Lspot, normalize(dc.xyz));
        if (spotCos <= kCosOuter) continue;
        float cone = clamp((spotCos - kCosOuter) / max(1e-4, dc.w - kCosOuter), 0.0, 1.0);
        cone = cone * cone * (3.0 - 2.0 * cone);
        float ndl = max(0.0, dot(shadingN, Lspot));
        if (ndl <= 0.001) continue;
        float normDist = dist / maxDist;
        float atten = max(0.0, 1.0 - normDist * normDist);
        atten = (atten * atten) / (0.18 + distSq * 0.028);
        float weight = ndl * cone * atten;

        vec3 H = normalize(V + Lspot);
        float ndh = max(0.0, dot(shadingN, H));
        float rough = max(0.06, roughness);
        float a2 = rough * rough * rough * rough;
        float denom = ndh * ndh * (a2 - 1.0) + 1.0;
        float D = a2 / (PI * denom * denom + 1e-5);
        vec3 F0 = mix(vec3(0.04), albedo, metalness);
        vec3 spec = F0 * min(D * 0.08, 2.5);
        vec3 diff = albedo * (1.0 - metalness) * (1.0 / PI);
        accum += (diff + spec) * kSpotLinearColor * (weight * 18.0 * mix(0.65, 1.0, ao));

        if (weight > bestWeight) {
            bestWeight = weight;
            bestLspot = Lspot;
            bestDist = dist;
        }
    }

    if (bestWeight > 0.001 && castShadowRay && bestDist > 0.35 && gl_HitTEXT < 64.0) {
        vec3 tint = vec3(1.0);
        float vis = traceVisibilityRayDist(worldPos + shadingN * 0.035, bestLspot, max(0.05, bestDist - 0.25), true, tint);
        accum *= tint * mix(0.12, 1.0, vis);
    }
    return accum;
}
