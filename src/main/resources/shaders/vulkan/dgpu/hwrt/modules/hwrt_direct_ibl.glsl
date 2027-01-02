// =============================================================================
// JingZero HWRT Module: Dynamic Colored Lights & Multi-Scattering Skybox IBL
// =============================================================================
// Single-purpose lighting module:
//   - Dynamic Held-Item Point Light (Main-Hand & Off-Hand)
//   - 16 Radial Inverse-Square Dynamic Colored Block Lights + Explosion Fireball
//   - Fdez-Aguera (2019) / Google Filament Multi-Scattering GGX Skybox IBL
//     matching exact RHGSBM Smoothness (G) & Metallicity (B) optical physics.
// =============================================================================

#ifndef JING_HWRT_DIRECT_IBL_GLSL
#define JING_HWRT_DIRECT_IBL_GLSL

vec3 evaluateHeldItemLight(vec3 worldPos, vec3 N, vec3 V, vec3 albedo, float roughness, float metalness, float ao) {
    float radius = camera.heldLightPosRadius.w;
    if (radius <= 0.05) {
        return vec3(0.0);
    }
    vec3 toLight = camera.heldLightPosRadius.xyz - worldPos;
    float distSq = dot(toLight, toLight);
    if (distSq >= radius * radius || distSq < 1e-4) {
        return vec3(0.0);
    }
    float dist = sqrt(distSq);
    vec3 Lh = toLight / dist;
    float rawNdotL = dot(N, Lh);
    float ndl = max(0.0, (rawNdotL + 0.28) / 1.28);
    if (ndl <= 0.001) {
        return vec3(0.0);
    }
    float normD = dist / radius;
    float win = max(0.0, 1.0 - normD * normD);
    float atten = (win * win) / (0.35 + distSq * 0.22);
    float flicker = 0.96 + 0.04 * sin(camera.camPos.w * 7.3) * cos(camera.camPos.w * 11.7);
    vec3 lightCol = camera.heldLightColorPower.rgb * (camera.heldLightColorPower.w * flicker);

    float kD = 0.96 * (1.0 - clamp(metalness, 0.0, 1.0));
    vec3 diff = albedo * kD * (1.0 / PI) * ndl;

    vec3 spec = vec3(0.0);
    if (rawNdotL > 0.0) {
        vec3 H = normalize(V + Lh);
        float ndh = max(0.0, dot(N, H));
        float rEff = clamp(roughness, 0.012, 1.0);
        float a = rEff * rEff;
        float a2 = max(1e-6, a * a);
        float den = ndh * ndh * (a2 - 1.0) + 1.0;
        float D = a2 / (PI * den * den + 1e-6);
        vec3 F0 = mix(vec3(0.04), albedo, metalness);
        spec = F0 * min(D * 0.085, 2.5) * jzMultiScatterCompensation(F0, rEff, max(0.02, dot(N, V))) * rawNdotL;
    }
    return (diff + spec) * lightCol * atten * mix(0.60, 1.0, ao);
}

vec3 evaluateDynamicColoredLights(vec3 worldPos, vec3 N, vec3 V, vec3 albedo, float roughness, float metalness, float ao) {
    vec3 accum = vec3(0.0);
    float kD = 0.96 * (1.0 - clamp(metalness, 0.0, 1.0));
    vec3 F0 = mix(vec3(0.04), albedo, metalness);
    float rEff = clamp(roughness, 0.012, 1.0);
    float a = rEff * rEff;
    float a2 = max(1e-6, a * a);
    float aoMix = mix(0.55, 1.0, ao);

    for (int i = 0; i < 16; ++i) {
        float rad = camera.dynLightPosRad[i].w;
        if (rad <= 0.1) continue;
        vec3 toL = camera.dynLightPosRad[i].xyz - worldPos;
        float distSq = dot(toL, toL);
        if (distSq >= rad * rad || distSq < 1e-4) continue;
        float dist = sqrt(distSq);
        vec3 Lc = toL / dist;
        float rawNdl = dot(N, Lc);
        float ndl = max(0.0, (rawNdl + 0.30) / 1.30);
        if (ndl <= 0.002) continue;
        float normD = dist / rad;
        float win = max(0.0, 1.0 - normD * normD);
        float atten = (win * win) / (0.45 + distSq * 0.18);
        vec3 lCol = camera.dynLightColPow[i].rgb * camera.dynLightColPow[i].w;
        vec3 diff = albedo * kD * (1.0 / PI) * ndl;
        vec3 spec = vec3(0.0);
        if (rawNdl > 0.0) {
            vec3 H = normalize(V + Lc);
            float ndh = max(0.0, dot(N, H));
            float den = ndh * ndh * (a2 - 1.0) + 1.0;
            float D = a2 / (PI * den * den + 1e-6);
            spec = F0 * min(D * 0.075, 2.2) * jzMultiScatterCompensation(F0, rEff, max(0.02, dot(N, V))) * rawNdl;
        }
        accum += (diff + spec) * lCol * atten * aoMix;
    }

    float fRad = camera.vklFireLightPosRad.w;
    if (fRad > 0.5 && camera.vklFireLightColPow.w > 0.01) {
        vec3 toF = camera.vklFireLightPosRad.xyz - worldPos;
        float distSq = dot(toF, toF);
        if (distSq < fRad * fRad && distSq > 1e-3) {
            float dist = sqrt(distSq);
            vec3 Lf = toF / dist;
            float ndl = max(0.0, (dot(N, Lf) + 0.35) / 1.35);
            float normD = dist / fRad;
            float win = max(0.0, 1.0 - normD * normD);
            float atten = (win * win) / (0.85 + distSq * 0.06);
            accum += albedo * kD * (1.0 / PI) * camera.vklFireLightColPow.rgb
            * (camera.vklFireLightColPow.w * atten * ndl * aoMix);
        }
    }
    return min(accum, vec3(24.0));
}

float computeRtSpecBlend(float roughness, float metalness) {
    float dielectricW = 1.0 - smoothstep(0.28, 0.56, roughness);
    float conductorW = mix(0.0, mix(1.0, 0.35, smoothstep(0.42, 0.88, roughness)), smoothstep(0.15, 0.45, metalness));
    return clamp(max(dielectricW, conductorW), 0.0, 1.0);
}

vec3 evaluateSkyboxIBL(vec3 N, vec3 Ng, vec3 V, vec3 sunDir, vec3 albedo, float roughness, float metalness, float specIblWeight, float ao) {
    bool endDim = isEndDimension();
    float NdotV = clamp(dot(N, V), 0.02, 1.0);
    vec3 R = reflect(-V, N);
    if (!endDim && R.y < -0.15) {
        R = normalize(vec3(R.x, mix(R.y, 0.02, 0.5), R.z));
    }

    float perceptualRoughness = clamp(roughness, 0.012, 1.0);
    float metal = clamp(metalness, 0.0, 1.0);
    vec3 F0 = mix(vec3(0.04), albedo, metal);

    // Exact Karis/Lazarov DFG LUT + Fdez-Aguera (2019) multi-scattering energy conservation:
    // FssEss uses base F0 directly (dfg.x/y already integrate Schlick Fresnel over the hemisphere;
    // passing Fresnel-warped kS would double-apply Fresnel and break energy conservation!).
    vec2 dfg = jzEnvBRDFApprox(perceptualRoughness, NdotV);
    vec3 FssEss = F0 * dfg.x + vec3(dfg.y);
    float Ess = dfg.x + dfg.y;
    float Ems = max(0.0, 1.0 - Ess);
    vec3 Favg = F0 + (vec3(1.0) - F0) * (1.0 / 21.0);
    vec3 Fms = FssEss * Favg / max(vec3(1e-4), vec3(1.0) - Favg * Ems);
    vec3 FmsEms = Fms * Ems;
    vec3 kD = max(vec3(0.0), vec3(1.0) - (FssEss + FmsEms)) * (1.0 - metal);

    vec3 irradiance = sampleScannedPanoramaIrradiance(N, sunDir, endDim);
    vec3 diffuseIBL = (kD * albedo + FmsEms) * irradiance;

    vec3 specularIBL = vec3(0.0);
    if (specIblWeight > 0.001) {
        float unusedTwilight;
        float mipPercep = perceptualRoughness * (1.7 - 0.7 * perceptualRoughness);
        float specMip = clamp(mipPercep * (endDim ? 7.0 : 6.5), 0.0, 7.5);
        vec3 prefilteredSpec;
        if (endDim) {
            prefilteredSpec = samplePanoramicSky(R, sunDir, specMip, unusedTwilight);
            if (isEndBlackHoleEnabled()) {
                prefilteredSpec += evaluateEndBlackHoleDiskLighting(R, clamp(0.04 + perceptualRoughness * 0.65, 0.04, 0.82));
            }
            if (isEndPulsarEnabled()) {
                prefilteredSpec += evaluateEndPulsarSpecLobe(R, clamp(0.03 + perceptualRoughness * 0.62, 0.03, 0.80));
            }
        } else if (isNetherDimension()) {
            prefilteredSpec = mix(vec3(0.18, 0.05, 0.03), vec3(0.42, 0.14, 0.04), smoothstep(-0.4, 0.5, -R.y));
        } else {
            int skyLevels = max(6, textureQueryLevels(skyboxDaySampler));
            float skyMean = max(computeLuminanceEnergy(samplePanoramicSky(vec3(0.0, 1.0, 0.0), sunDir, float(skyLevels - 1), unusedTwilight)), 0.04);
            prefilteredSpec = applySoftSkyHdrContrast(samplePanoramicSky(R, sunDir, specMip, unusedTwilight), skyMean);
        }
        // True geometric horizon occlusion against Ng (prevents reflected normal-mapped rays from leaking beneath the triangle)
        float horizonOcc = clamp(1.0 + dot(R, Ng), 0.0, 1.0);
        float specAo = mix(ao, 1.0, (1.0 - perceptualRoughness) * mix(0.45, 0.78, metal));
        specularIBL = prefilteredSpec * FssEss * (horizonOcc * horizonOcc) * specIblWeight * specAo;
    }

    return diffuseIBL * ao + specularIBL;
}

vec3 evaluateSkyboxIBL(vec3 N, vec3 V, vec3 sunDir, vec3 albedo, float roughness, float metalness, float specIblWeight, float ao) {
    return evaluateSkyboxIBL(N, N, V, sunDir, albedo, roughness, metalness, specIblWeight, ao);
}

#endif // JING_HWRT_DIRECT_IBL_GLSL
