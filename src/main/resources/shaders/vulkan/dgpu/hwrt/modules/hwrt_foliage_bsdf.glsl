// =============================================================================
// JingZero HWRT Module: Thin-Walled Chlorophyll Foliage SSS & Waxy Cuticle BSDF
// =============================================================================
// Physical Chlorophyll-a/b spectral transmittance: absorbs red (~660nm) & blue
// (~440nm), strongly transmits & scatters emerald-chartreuse green (~545nm) when
// overhead sunlight/sky filters through foliage viewed from beneath, paired with
// smooth waxy leaf-cuticle dielectric GGX specular reflections.
// =============================================================================

#ifndef JING_HWRT_FOLIAGE_BSDF_GLSL
#define JING_HWRT_FOLIAGE_BSDF_GLSL

vec3 evaluateBeerLambertChlorophyllTint(vec3 albedo, float opticalDepth) {
    float maxC = max(albedo.r, max(albedo.g, albedo.b));
    float minC = min(albedo.r, min(albedo.g, albedo.b));
    float sat = (maxC > 1e-4) ? ((maxC - minC) / maxC) : 0.0;
    float greenBias = smoothstep(0.88, 1.08, albedo.g / max(max(albedo.r, albedo.b), 0.015));
    vec3 leafBase = mix(sqrt(max(albedo, vec3(0.01))), clamp(albedo / max(maxC, 0.04), vec3(0.04), vec3(1.0)), 0.42);
    vec3 chloroTrans = exp(-opticalDepth * vec3(2.15, 0.22, 3.25));
    vec3 leafGreen = max(leafBase * vec3(0.55, 1.28, 0.32), vec3(0.04, 0.24, 0.02)) * chloroTrans * 1.65;
    vec3 petalChroma = clamp(albedo / max(maxC, 0.05), vec3(0.04), vec3(1.0));
    vec3 petalAbsorb = exp(-opticalDepth * (vec3(1.0) - petalChroma) * 2.4);
    vec3 petalTrans = sqrt(max(albedo, vec3(0.02))) * petalAbsorb * mix(1.05, 1.48, clamp(sat, 0.0, 1.0));
    return clamp(mix(petalTrans, leafGreen, greenBias), vec3(0.0), vec3(2.2));
}

float evaluateHenyeyGreensteinFoliage(float cosTheta, float g) {
    float g2 = g * g;
    float denom = max(0.06, 1.0 + g2 - 2.0 * g * cosTheta);
    return clamp((1.0 - g2) / (4.0 * PI * denom * sqrt(denom)), 0.0, 3.0);
}

vec3 evaluateAaaFoliageLightTrans(vec3 N, vec3 V, vec3 L, vec3 albedo, vec3 lightColor, float opticalDepth) {
    float cosVL = clamp(dot(-V, L), -1.0, 1.0);
    float hgForward = evaluateHenyeyGreensteinFoliage(cosVL, 0.68);
    float hgBroad = evaluateHenyeyGreensteinFoliage(cosVL, 0.22);
    float backLit = clamp((dot(-N, L) + 0.45) / 1.45, 0.0, 1.0);
    float topThrough = smoothstep(-0.15, 0.65, L.y) * smoothstep(-0.20, 0.65, -V.y);
    float phase = clamp(hgForward * 0.72 + hgBroad * 0.52 + backLit * 0.75 + topThrough * 0.42, 0.0, 2.8);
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
    float a = clamp(cuticleRough, 0.16, 0.34);
    a *= a;
    float a2 = max(1e-4, a * a);
    float den = NdotH * NdotH * (a2 - 1.0) + 1.0;
    float D = a2 / (PI * den * den + 1e-5);
    float F = 0.048 + 0.952 * jzPow5(clamp(1.0 - VdotH, 0.0, 1.0));
    float gV = NdotL * sqrt((-NdotV * a2 + NdotV) * NdotV + a2);
    float gL = NdotV * sqrt((-NdotL * a2 + NdotL) * NdotL + a2);
    float G = 0.5 / max(gV + gL, 1e-5);
    return lightColor * min(D * F * G * NdotL * 1.45, 4.2);
}

vec3 evaluateAaaFoliageSkyCanopy(vec3 N, vec3 V, vec3 albedo, vec3 skyZenith, vec3 skyHorizon, float skyLightNorm, float envAmbient, float cuticleRough) {
    vec3 R = reflect(-V, N);
    float ndv = max(0.03, dot(N, V));
    float fresnel = 0.048 + 0.952 * jzPow5(clamp(1.0 - ndv, 0.0, 1.0));
    vec3 linZen = jzSrgbToLinear(clamp(skyZenith, vec3(0.02), vec3(1.0)));
    vec3 linHor = jzSrgbToLinear(clamp(skyHorizon, vec3(0.02), vec3(1.0)));
    vec3 reflSky = mix(linHor * 0.95, linZen * 1.65, clamp(R.y * 0.55 + 0.45, 0.0, 1.0)) * max(0.32, envAmbient);
    float skyOpen = max(skyLightNorm * skyLightNorm, 0.12);
    vec3 cuticleRefl = reflSky * (fresnel * mix(1.45, 0.55, clamp((cuticleRough - 0.16) / 0.22, 0.0, 1.0)) * skyOpen);

    float upLook = smoothstep(-0.30, 0.65, -V.y);
    float underLeafFace = smoothstep(-0.35, 0.55, -N.y);
    float canopySky = max(skyLightNorm, 0.32);
    vec3 overheadSky = mix(linHor * 0.95, linZen * 1.85, clamp(0.45 + upLook * 0.55, 0.0, 1.0)) * max(0.38, envAmbient);
    vec3 chloroTint = evaluateBeerLambertChlorophyllTint(albedo, 0.68);
    vec3 underCanopyGlow = chloroTint * overheadSky * (canopySky * (0.28 + 0.95 * upLook + 0.48 * underLeafFace) * 0.92);
    return cuticleRefl + underCanopyGlow;
}

#endif // JING_HWRT_FOLIAGE_BSDF_GLSL
