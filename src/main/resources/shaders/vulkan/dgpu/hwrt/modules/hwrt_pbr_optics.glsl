// =============================================================================
// JingZero HWRT Module: Optical PBR, Multi-Scattering GGX, Fresnel & Normal Guards
// =============================================================================
#ifndef JING_HWRT_PBR_OPTICS_GLSL
#define JING_HWRT_PBR_OPTICS_GLSL

// =============================================================================
// Industry AAA Physically-Based Optics, Multi-Scattering GGX & Normal Safety
// (UE5/Unity HDRP/Filament/Cycles/PBRT v4/Ray Tracing Gems)
// =============================================================================

// Wachter & Binder (Ray Tracing Gems Ch. 6) self-intersection-free ray origin offset
vec3 jzOffsetRay(vec3 p, vec3 n) {
    const float origin = 1.0 / 32.0;
    const float float_scale = 1.0 / 65536.0;
    const float int_scale = 256.0;
    ivec3 of_i = ivec3(int_scale * n.x, int_scale * n.y, int_scale * n.z);
    vec3 p_i = vec3(
        intBitsToFloat(floatBitsToInt(p.x) + ((p.x < 0.0) ? -of_i.x : of_i.x)),
        intBitsToFloat(floatBitsToInt(p.y) + ((p.y < 0.0) ? -of_i.y : of_i.y)),
        intBitsToFloat(floatBitsToInt(p.z) + ((p.z < 0.0) ? -of_i.z : of_i.z)));
    return vec3(
        abs(p.x) < origin ? p.x + float_scale * n.x : p_i.x,
        abs(p.y) < origin ? p.y + float_scale * n.y : p_i.y,
        abs(p.z) < origin ? p.z + float_scale * n.z : p_i.z);
}

// Blender Cycles ensure_valid_reflection / NVIDIA Falcor AdjustShadingNormal:
// Prevents steep normal-mapped grazing faces from flipping underground or turning pitch-black like tar!
vec3 jzEnsureValidShadingNormal(vec3 Ng, vec3 Ns, vec3 V) {
    float ndg = dot(Ns, Ng);
    if (ndg < 0.08) {
        Ns = normalize(mix(Ng, Ns - Ng * min(0.0, ndg), 0.35));
    }
    vec3 R = 2.0 * dot(Ns, V) * Ns - V;
    float threshold = min(0.9 * max(dot(Ng, V), 0.0), 0.01);
    if (dot(Ng, R) >= threshold && dot(Ns, V) > 0.01) {
        return normalize(Ns);
    }
    vec3 Rvalid = normalize(R + Ng * (threshold - dot(Ng, R) + 0.025));
    vec3 H = V + Rvalid;
    float hLen2 = dot(H, H);
    if (hLen2 <= 1e-6) {
        return Ng;
    }
    vec3 fixedN = H * inversesqrt(hLen2);
    return (dot(fixedN, Ng) > 0.05) ? fixedN : Ng;
}

// Estevez, Conty & Kulla (Sony Imageworks / RT Gems) Shadow Terminator Smoothing for Bump/Normal Maps
float jzBumpShadowTerminator(vec3 Ng, vec3 Ns, vec3 L) {
    float cosD = min(abs(dot(Ng, Ns)), 1.0);
    float tan2D = (1.0 - cosD * cosD) / max(cosD * cosD, 1e-4);
    float alpha2 = clamp(0.125 * tan2D, 0.0, 1.0);
    float cosI = max(dot(Ng, L), 1e-4);
    float tan2I = max(0.0, (1.0 - cosI * cosI) / (cosI * cosI));
    return 2.0 / (1.0 + sqrt(1.0 + alpha2 * tan2I));
}

// Karis / Lazarov (UE4-UE5) analytical GGX directional albedo DFG LUT approximation
vec2 jzEnvBRDFApprox(float roughness, float NdotV) {
    const vec4 c0 = vec4(-1.0, -0.0275, -0.572, 0.022);
    const vec4 c1 = vec4(1.0, 0.0425, 1.040, -0.040);
    vec4 r = roughness * c0 + c1;
    float a004 = min(r.x * r.x, exp2(-9.28 * NdotV)) * r.x + r.y;
    return clamp(vec2(-1.04, 1.04) * a004 + r.zw, vec2(0.0), vec2(1.0));
}

// Turquin (2019) / Fdez-Aguera (2019) Multi-Scattering GGX Energy Compensation:
// Restores full ~100% reflectance on rough metals (metallic=1, smoothness=0) without energy loss!
vec3 jzMultiScatterCompensation(vec3 F0, float roughness, float NdotV) {
    vec2 dfg = jzEnvBRDFApprox(roughness, NdotV);
    float Ess = max(dfg.x + dfg.y, 0.08);
    return 1.0 + F0 * ((1.0 / Ess) - 1.0);
}

// Exact Unpolarized Dielectric Fresnel Equations (PBRT v4 / Walter et al. 2007) with exact TIR detection
float jzFresnelDielectric(float cosThetaI, float etaI, float etaT) {
    float ci = clamp(abs(cosThetaI), 0.0, 1.0);
    float sinThetaI2 = max(0.0, 1.0 - ci * ci);
    float eta = etaI / max(etaT, 1e-4);
    float sinThetaT2 = eta * eta * sinThetaI2;
    if (sinThetaT2 >= 1.0) {
        return 1.0; // Total Internal Reflection
    }
    float ct = sqrt(max(0.0, 1.0 - sinThetaT2));
    float rParl = (etaT * ci - etaI * ct) / max(etaT * ci + etaI * ct, 1e-5);
    float rPerp = (etaI * ci - etaT * ct) / max(etaI * ci + etaT * ct, 1e-5);
    return clamp(0.5 * (rParl * rParl + rPerp * rPerp), 0.0, 1.0);
}

// Reoriented Normal Mapping (Barre-Brisebois & Hill 2012) for artifact-free detail/bevel normal blending
vec3 jzCombineNormalsRNM(vec3 n1, vec3 n2) {
    vec3 t = n1 + vec3(0.0, 0.0, 1.0);
    vec3 u = n2 * vec3(-1.0, -1.0, 1.0);
    return normalize(t * (dot(t, u) / max(t.z, 1e-4)) - u);
}

// Exact integer unpacking of Hybrid Meshlet G-Buffer outGbufWorldPosValid.w
void jzDecodeGbufMeta(float rawW, out bool outIsDh, out bool outIsFoliage, out bool outHasExactGeomN, out vec3 outGeomN) {
    uint meta = uint(round(max(0.0, rawW)));
    outIsDh = ((meta & 2u) != 0u);
    outIsFoliage = ((meta & 32u) != 0u);
    uint dirCode = (meta >> 2u) & 7u; // 1=+Y, 2=-Y, 3=+Z, 4=-Z, 5=+X, 6=-X, 7=oblique, 0=legacy
    outHasExactGeomN = (dirCode >= 1u && dirCode <= 6u);
    if (dirCode == 1u)      outGeomN = vec3(0.0, 1.0, 0.0);
    else if (dirCode == 2u) outGeomN = vec3(0.0, -1.0, 0.0);
    else if (dirCode == 3u) outGeomN = vec3(0.0, 0.0, 1.0);
    else if (dirCode == 4u) outGeomN = vec3(0.0, 0.0, -1.0);
    else if (dirCode == 5u) outGeomN = vec3(1.0, 0.0, 0.0);
    else if (dirCode == 6u) outGeomN = vec3(-1.0, 0.0, 0.0);
    else outGeomN = vec3(0.0, 1.0, 0.0);
}

// Shared AAA Direct Cook-Torrance GGX + Turquin Multi-Scattering + Burley Diffuse + Estevez Bump Terminator
void jzEvaluateDirectPBR(
    vec3 N, vec3 Ng, vec3 V, vec3 L,
    vec3 albedo, float roughness, float metalness,
    out vec3 outDiff, out vec3 outSpec) {
    outDiff = vec3(0.0);
    outSpec = vec3(0.0);
    float NdotL = max(0.0, dot(N, L));
    if (NdotL <= 0.0) {
        return;
    }
    float NdotV = max(0.005, dot(N, V));
    vec3 H = normalize(V + L);
    float NdotH = max(0.0, dot(N, H));
    float VdotH = max(0.0, dot(V, H));

    float rEff = clamp(roughness, 0.012, 1.0);
    float alpha = rEff * rEff;
    float alpha2 = max(1e-7, alpha * alpha);
    float den = NdotH * NdotH * (alpha2 - 1.0) + 1.0;
    float D = alpha2 / (PI * den * den + 1e-7);

    vec3 F0 = mix(vec3(0.04), albedo, metalness);
    vec3 F = F0 + (vec3(1.0) - F0) * jzPow5(clamp(1.0 - VdotH, 0.0, 1.0));

    float gV = NdotL * sqrt((-NdotV * alpha2 + NdotV) * NdotV + alpha2);
    float gL = NdotV * sqrt((-NdotL * alpha2 + NdotL) * NdotL + alpha2);
    float G = 0.5 / max(gV + gL, 1e-5);

    vec3 msComp = jzMultiScatterCompensation(F0, rEff, NdotV);
    float termFix = jzBumpShadowTerminator(Ng, N, L);

    // Burley energy-conserving diffuse (reduced strictly to 0 for pure conductors metallic=1)
    float fd90 = 0.5 + 2.0 * VdotH * VdotH * rEff;
    float lightScatter = 1.0 + (fd90 - 1.0) * jzPow5(clamp(1.0 - NdotL, 0.0, 1.0));
    float viewScatter = 1.0 + (fd90 - 1.0) * jzPow5(clamp(1.0 - NdotV, 0.0, 1.0));
    float oneMinusRefl = 0.96 * (1.0 - clamp(metalness, 0.0, 1.0));

    outSpec = D * F * G * msComp * NdotL * termFix;
    outDiff = (vec3(1.0) - F) * oneMinusRefl * (albedo / PI) * lightScatter * viewScatter * NdotL * termFix;
}


// -----------------------------------------------------------------------------
// 3D Cross-Anisotropic (4-Arm) Microfacet Specular Shading (Heitz 2014 / Burley 2012)
// Real 3D surface shading in world-space tangent frame (N, T, B) warped by 1K normal
// map & heightfield relief (0 on matte wool/dirt; blazing 4-arm glare on metals/smooth).
// -----------------------------------------------------------------------------

float smithAnisotropicVisibility(
    float NdotV, float NdotL,
    float dotTV, float dotBV,
    float dotTL, float dotBL,
    float ax, float ay) {
    float lambdaV = NdotL * length(vec3(ax * dotTV, ay * dotBV, NdotV));
    float lambdaL = NdotV * length(vec3(ax * dotTL, ay * dotBL, NdotL));
    return 0.5 / max(lambdaV + lambdaL, 1e-5);
}

vec3 evaluateCrossAnisotropicGlareBRDF(
    vec3 N, vec3 T, vec3 B, vec3 V, vec3 L,
    vec3 albedo, float roughness, float metalness,
    float areaAngularRadius) {
    float NdotL = max(0.0, dot(N, L));
    float NdotV = max(1e-4, dot(N, V));
    if (NdotL <= 0.001) {
        return vec3(0.0);
    }

    float smoothness = clamp(1.0 - roughness, 0.0, 1.0);
    // Strictly gated by KTX2 smoothness & metalness: matte wool/dirt/stone = 0.0; polished metals & smooth crystals = strong
    float glareMask = smoothstep(0.16, 0.56, smoothness) * mix(0.26, 1.0, metalness);
    if (glareMask <= 0.001) {
        return vec3(0.0);
    }

    vec3  H = normalize(V + L);
    float NdotH = max(0.0, dot(N, H));
    float VdotH = max(0.0, dot(V, H));
    float dotTH = dot(T, H);
    float dotBH = dot(B, H);
    float dotTV = dot(T, V);
    float dotBV = dot(B, V);
    float dotTL = dot(T, L);
    float dotBL = dot(B, L);

    float alpha = roughness * roughness;
    // Narrow cross-section width vs elongated tangent/bitangent arm length driven by real 3D roughness & emitter solid angle
    float aNarrow = clamp(alpha * 0.14 + areaAngularRadius * 0.12, 0.0045, 0.24);
    float aWide = clamp(mix(0.52, 0.11, roughness) + areaAngularRadius * 0.42, aNarrow * 2.4, 0.82);

    // Arm Pair 1 (stretched along 3D surface Tangent T, tight along B)
    float d1 = (dotTH * dotTH) / (aWide * aWide) + (dotBH * dotBH) / (aNarrow * aNarrow) + NdotH * NdotH;
    float D1 = 1.0 / (PI * aNarrow * aWide * d1 * d1 + 1e-6);
    float V1 = smithAnisotropicVisibility(NdotV, NdotL, dotTV, dotBV, dotTL, dotBL, aWide, aNarrow);

    // Arm Pair 2 (stretched along 3D surface Bitangent B, tight along T)
    float d2 = (dotTH * dotTH) / (aNarrow * aNarrow) + (dotBH * dotBH) / (aWide * aWide) + NdotH * NdotH;
    float D2 = 1.0 / (PI * aNarrow * aWide * d2 * d2 + 1e-6);
    float V2 = smithAnisotropicVisibility(NdotV, NdotL, dotTV, dotBV, dotTL, dotBL, aNarrow, aWide);

    vec3 F0 = mix(vec3(0.04), albedo, metalness);
    vec3 F = F0 + (vec3(1.0) - F0) * jzPow5(clamp(1.0 - VdotH, 0.0, 1.0));

    vec3 anisoSpec = 0.5 * (D1 * V1 + D2 * V2) * F * NdotL * glareMask;
    // Soft high-energy shoulder preserves vivid metallic specular color without NaN/firefly spikes
    return anisoSpec / (vec3(1.0) + anisoSpec * 0.035);
}


#endif // JING_HWRT_PBR_OPTICS_GLSL
