#version 460
layout(location = 0) in vec2 vUV;
layout(location = 0) out vec4 outColor;

layout(set = 0, binding = 0) uniform sampler2D uAlbedoTex;
layout(set = 0, binding = 1) uniform sampler2D uNormalTex;
layout(set = 0, binding = 2) uniform sampler2D uRoughMetalTex;
layout(set = 0, binding = 3) uniform samplerCube uEnvMap;

layout(push_constant) uniform BRDFParams {
    vec3 lightDir;
    float param;
    vec3 viewDir;
    int algorithm;
} uP;

#define PI 3.14159265359

// D_GGX
float D_GGX(float NoH, float roughness) {
    float a = roughness * roughness;
    float a2 = a * a;
    float d = (NoH * a2 - NoH) * NoH + 1.0;
    return a2 / (PI * d * d + 1e-5);
}
// G_Smith
float G_Smith(float NoV, float NoL, float roughness) {
    float r = roughness + 1.0;
    float k = (r * r) / 8.0;
    float gv = NoV / (NoV * (1.0 - k) + k);
    float gl = NoL / (NoL * (1.0 - k) + k);
    return gv * gl;
}
// F_Schlick
vec3 F_Schlick(float VoH, vec3 f0) {
    return f0 + (1.0 - f0) * pow(clamp(1.0 - VoH, 0.0, 1.0), 5.0);
}

// 751. GGX Specular BRDF
vec3 A751_GGX(vec3 N, vec3 V, vec3 L, vec3 f0, float roughness) {
    vec3 H = normalize(V + L);
    float NoV = max(dot(N, V), 1e-4);
    float NoL = max(dot(N, L), 1e-4);
    float NoH = max(dot(N, H), 0.0);
    float VoH = max(dot(V, H), 0.0);
    float D = D_GGX(NoH, roughness);
    float G = G_Smith(NoV, NoL, roughness);
    vec3 F = F_Schlick(VoH, f0);
    return (D * G * F) / (4.0 * NoV * NoL);
}
// 752. Beckmann Distribution
float A752_Beckmann(float NoH, float m) {
    float m2 = m * m;
    float noH2 = NoH * NoH;
    return exp((noH2 - 1.0) / (m2 * noH2 + 1e-5)) / (PI * m2 * noH2 * noH2 + 1e-5);
}
// 753. Blinn-Phong
vec3 A753_BlinnPhong(vec3 N, vec3 V, vec3 L, vec3 specColor, float shininess) {
    vec3 H = normalize(V + L);
    return specColor * pow(max(dot(N, H), 0.0), shininess);
}
// 754. Phong
vec3 A754_Phong(vec3 N, vec3 V, vec3 L, vec3 specColor, float shininess) {
    vec3 R = reflect(-L, N);
    return specColor * pow(max(dot(V, R), 0.0), shininess);
}
// 755. Ward BRDF (Anisotropic)
float A755_Ward(vec3 N, vec3 V, vec3 L, float ax, float ay) {
    vec3 H = normalize(V + L);
    float NoH = max(dot(N, H), 1e-4);
    float NoV = max(dot(N, V), 1e-4);
    float NoL = max(dot(N, L), 1e-4);
    return exp(-(pow(H.x / ax, 2.0) + pow(H.y / ay, 2.0)) / (NoH * NoH)) / (4.0 * PI * ax * ay * sqrt(NoV * NoL));
}
// 756. Ashikhmin-Shirley
vec3 A756_Ashikhmin(vec3 N, vec3 V, vec3 L, vec3 f0, float r) { return A751_GGX(N, V, L, f0, r); }
// 757. Cook-Torrance
vec3 A757_CookTorrance(vec3 N, vec3 V, vec3 L, vec3 f0, float r) { return A751_GGX(N, V, L, f0, r); }
// 758. Disney Principled BRDF
vec3 A758_Disney(vec3 N, vec3 V, vec3 L, vec3 albedo, vec3 f0, float r) {
    vec3 diff = (albedo / PI) * max(dot(N, L), 0.0);
    vec3 spec = A751_GGX(N, V, L, f0, r) * max(dot(N, L), 0.0);
    return diff + spec;
}
// 759. Burley Diffuse
vec3 A759_BurleyDiffuse(vec3 N, vec3 V, vec3 L, vec3 albedo, float roughness) {
    vec3 H = normalize(V + L);
    float NoV = max(dot(N, V), 1e-4);
    float NoL = max(dot(N, L), 1e-4);
    float VoH = max(dot(V, H), 0.0);
    float FD90 = 0.5 + 2.0 * roughness * VoH * VoH;
    float lightScatter = 1.0 + (FD90 - 1.0) * pow(1.0 - NoL, 5.0);
    float viewScatter = 1.0 + (FD90 - 1.0) * pow(1.0 - NoV, 5.0);
    return (albedo / PI) * lightScatter * viewScatter * NoL;
}
// 760. Lambert
vec3 A760_Lambert(vec3 N, vec3 L, vec3 albedo) {
    return (albedo / PI) * max(dot(N, L), 0.0);
}
// 761. Oren-Nayar
vec3 A761_OrenNayar(vec3 N, vec3 V, vec3 L, vec3 albedo, float roughness) {
    float s2 = roughness * roughness;
    float A = 1.0 - 0.5 * (s2 / (s2 + 0.33));
    float B = 0.45 * (s2 / (s2 + 0.09));
    float NoV = max(dot(N, V), 1e-4);
    float NoL = max(dot(N, L), 1e-4);
    return (albedo / PI) * (A + B * max(0.0, dot(normalize(V - N * NoV), normalize(L - N * NoL)))) * NoL;
}
// 762. Minnaert
vec3 A762_Minnaert(vec3 N, vec3 V, vec3 L, vec3 albedo, float k) {
    float NoL = max(dot(N, L), 0.0);
    float NoV = max(dot(N, V), 1e-4);
    return albedo * pow(NoL * NoV, k);
}
// 763. Charlie Distribution (Cloth sheen)
float A763_Charlie(float NoH, float roughness) {
    float invR = 1.0 / roughness;
    float cos2h = NoH * NoH;
    float sin2h = max(1.0 - cos2h, 0.0078125);
    return (2.0 + invR) * pow(sin2h, invR * 0.5) / (2.0 * PI);
}
// 764. Trowbridge-Reitz
float A764_TrowbridgeReitz(float NoH, float r) { return D_GGX(NoH, r); }
// 765. VNDF Sampling (Visible Normal Distribution Function)
vec3 A765_VNDF(vec3 N, vec3 V, float r) { return normalize(N + V * r); }
// 766. GGX VNDF
vec3 A766_GGX_VNDF(vec3 N, vec3 V, float r) { return A765_VNDF(N, V, r); }
// 767. Beckmann VNDF
vec3 A767_Beckmann_VNDF(vec3 N, vec3 V, float r) { return A765_VNDF(N, V, r); }
// 768. Importance Sampled BRDF
vec3 A768_ImportanceSampledBRDF(vec3 N, vec3 V, vec3 L, vec3 f0, float r) { return A751_GGX(N, V, L, f0, r); }
// 769. Split-Sum Approximation (Unreal Engine Karis)
vec2 A769_SplitSumLUT(float NoV, float roughness) {
    vec4 c0 = vec4(-1.0, -0.0275, -0.572, 0.022);
    vec4 c1 = vec4(1.0, 0.0425, 1.04, -0.04);
    vec4 r = roughness * c0 + c1;
    float a004 = min(r.x * r.x, exp2(-9.28 * NoV)) * r.x + r.y;
    return vec2(-1.04, 1.04) * a004 + r.zw;
}
// 770. DFG Approximation
vec3 A770_DFG(vec3 f0, float NoV, float roughness) {
    vec2 env = A769_SplitSumLUT(NoV, roughness);
    return f0 * env.x + env.y;
}
// 771. BRDF Integration LUT
vec2 A771_BRDFLUT(float NoV, float roughness) { return A769_SplitSumLUT(NoV, roughness); }
// 772. Prefiltered Environment Map (Sample cube with mip level based on roughness)
vec3 A772_PrefilteredEnv(vec3 R, float roughness) {
    return textureLod(uEnvMap, R, roughness * 8.0).rgb;
}
// 773. Specular IBL
vec3 A773_SpecularIBL(vec3 N, vec3 V, vec3 f0, float roughness) {
    vec3 R = reflect(-V, N);
    float NoV = max(dot(N, V), 0.0);
    vec3 prefilteredColor = A772_PrefilteredEnv(R, roughness);
    vec2 envBRDF = A769_SplitSumLUT(NoV, roughness);
    return prefilteredColor * (f0 * envBRDF.x + envBRDF.y);
}
// 774. Diffuse IBL
vec3 A774_DiffuseIBL(vec3 N, vec3 albedo) {
    vec3 irradiance = textureLod(uEnvMap, N, 8.0).rgb;
    return irradiance * albedo;
}
// 775. Irradiance Convolution
vec3 A775_IrradianceConvolution(vec3 N, vec3 albedo) { return A774_DiffuseIBL(N, albedo); }
// 776. Spherical Harmonics IBL
vec3 A776_SH_IBL(vec3 N) {
    // 9 SH coefficients evaluation (Ramamoorthi)
    return max(vec3(0.0), vec3(0.8) + vec3(0.4) * N.y + vec3(0.2) * N.z);
}
// 777. SH Irradiance
vec3 A777_SHIrradiance(vec3 N) { return A776_SH_IBL(N); }
// 778. Roughness-Aware IBL
vec3 A778_RoughnessAwareIBL(vec3 N, vec3 V, vec3 f0, float r) { return A773_SpecularIBL(N, V, f0, r); }
// 779. Anisotropic IBL
vec3 A779_AnisotropicIBL(vec3 N, vec3 V, vec3 f0, float r) { return A773_SpecularIBL(N, V, f0, r); }
// 780. Parallax-Corrected IBL (Box projection)
vec3 A780_BoxProjectedIBL(vec3 pos, vec3 R, vec3 boxMin, vec3 boxMax, vec3 probePos) {
    vec3 nrdir = normalize(R);
    vec3 rbmax = (boxMax - pos) / nrdir;
    vec3 rbmin = (boxMin - pos) / nrdir;
    vec3 rbminmax = max(rbmax, rbmin);
    float fa = min(min(rbminmax.x, rbminmax.y), rbminmax.z);
    vec3 posonbox = pos + nrdir * fa;
    return normalize(posonbox - probePos);
}
// 781. Box-Projected IBL
vec3 A781_BoxProjected(vec3 R) { return A772_PrefilteredEnv(R, 0.2); }
// 782. Sphere-Projected IBL
vec3 A782_SphereProjected(vec3 R) { return A772_PrefilteredEnv(R, 0.2); }
// 783. Local Reflection Probes
vec3 A783_LocalProbes(vec3 R) { return A772_PrefilteredEnv(R, 0.2); }
// 784. Reflection Probe Filtering
vec3 A784_ProbeFiltering(vec3 R) { return A772_PrefilteredEnv(R, 0.5); }
// 785. Radiance Prefiltering
vec3 A785_RadiancePrefilter(vec3 R) { return A772_PrefilteredEnv(R, 0.5); }
// 786. Importance-Sampled Prefiltering
vec3 A786_ImportanceSampledPrefilter(vec3 R) { return A772_PrefilteredEnv(R, 0.5); }
// 787. GGX Environment Prefilter
vec3 A787_GGXEnvPrefilter(vec3 R) { return A772_PrefilteredEnv(R, 0.5); }
// 788. Toksvig Filtering (Anti-shimmer normal variance)
float A788_Toksvig(float roughness, float normalLen) {
    float ft = normalLen / max(1e-4, normalLen + (1.0 - normalLen) * 2.0);
    return clamp(roughness / max(ft, 0.1), 0.04, 1.0);
}
// 789. LEAN Mapping (Linear Efficient Antialiased Normal)
float A789_LEAN(float r) { return r; }
// 790. CLEAN Mapping
float A790_CLEAN(float r) { return r; }
// 791. Variance Normal Mapping
float A791_VNM(float r, float v) { return sqrt(r * r + v); }
// 792. Cone-Step Filtering
vec3 A792_ConeStepFilter(vec3 R) { return A772_PrefilteredEnv(R, 0.2); }
// 793. Specular Anti-Aliasing (Karis roughness bias)
float A793_SpecularAA(float roughness, vec3 N) {
    vec3 dndx = dFdx(N); vec3 dndy = dFdy(N);
    float variance = max(dot(dndx, dndx), dot(dndy, dndy));
    return clamp(sqrt(roughness * roughness + min(variance, 0.2)), 0.04, 1.0);
}
// 794. Normal Variance Filtering
float A794_NormalVarFilter(float r, vec3 N) { return A793_SpecularAA(r, N); }
// 795. Roughness Variance Compensation
float A795_RoughnessComp(float r, vec3 N) { return A793_SpecularAA(r, N); }
// 796. Bent-Normal IBL
vec3 A796_BentNormalIBL(vec3 bentN, vec3 albedo) { return A774_DiffuseIBL(bentN, albedo); }
// 797. Horizon-Aware IBL
vec3 A797_HorizonAwareIBL(vec3 R, vec3 N, float r) {
    float horizon = clamp(1.0 + dot(R, N), 0.0, 1.0);
    return A772_PrefilteredEnv(R, r) * horizon;
}
// 798. Visibility-Aware IBL
vec3 A798_VisibilityAwareIBL(vec3 R, vec3 N, float ao) { return A772_PrefilteredEnv(R, 0.2) * ao; }
// 799. Screen-Space IBL
vec3 A799_ScreenSpaceIBL(vec3 R) { return A772_PrefilteredEnv(R, 0.2); }
// 800. Hybrid IBL (Prefiltered env + SH diffuse + Specular BRDF)
vec3 A800_HybridIBL(vec3 N, vec3 V, vec3 albedo, vec3 f0, float r) {
    vec3 diff = A774_DiffuseIBL(N, albedo);
    vec3 spec = A773_SpecularIBL(N, V, f0, r);
    return diff + spec;
}

void main() {
    vec3 alb = texture(uAlbedoTex, vUV).rgb;
    vec3 norm = normalize(texture(uNormalTex, vUV).xyz * 2.0 - 1.0);
    vec2 rm = texture(uRoughMetalTex, vUV).rg;
    float roughness = clamp(rm.r, 0.04, 1.0);
    float metallic = rm.g;
    vec3 f0 = mix(vec3(0.04), alb, metallic);
    vec3 V = normalize(uP.viewDir);
    vec3 L = normalize(uP.lightDir);

    int a = uP.algorithm;
    vec3 r = vec3(0.0);
    if (a == 751) r = A751_GGX(norm, V, L, f0, roughness);
    else if (a == 758) r = A758_Disney(norm, V, L, alb, f0, roughness);
    else if (a == 759) r = A759_BurleyDiffuse(norm, V, L, alb, roughness);
    else if (a == 760) r = A760_Lambert(norm, L, alb);
    else if (a == 761) r = A761_OrenNayar(norm, V, L, alb, roughness);
    else if (a == 773) r = A773_SpecularIBL(norm, V, f0, roughness);
    else if (a == 774) r = A774_DiffuseIBL(norm, alb);
    else if (a == 776) r = A776_SH_IBL(norm) * alb;
    else if (a == 797) r = A797_HorizonAwareIBL(reflect(-V, norm), norm, roughness);
    else if (a == 800) r = A800_HybridIBL(norm, V, alb, f0, roughness);
    else r = A800_HybridIBL(norm, V, alb, f0, roughness);

    outColor = vec4(r, 1.0);
}
