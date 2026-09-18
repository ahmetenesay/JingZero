#version 460 core
#extension GL_GOOGLE_include_directive : enable
#include "common_math.glsli"

layout(location = 0) in vec2 vUV;
layout(location = 0) out vec4 outColor;

layout(set = 0, binding = 0) uniform sampler2D uInputTex;

layout(push_constant) uniform PbrPush {
    int algorithm;
    float roughness;
    float metallic;
    float paramB;
} uPush;

// GGX NDF
float D_GGX(float NdotH, float roughness) {
    float a = roughness * roughness;
    float a2 = a * a;
    float d = (NdotH * a2 - NdotH) * NdotH + 1.0;
    return a2 / (PI * d * d);
}

// Smith GGX Correlated
float V_SmithGGXCorrelated(float NdotV, float NdotL, float roughness) {
    float a2 = roughness * roughness;
    float gv = NdotL * sqrt(NdotV * (NdotV - a2 * NdotV) + a2);
    float gl = NdotV * sqrt(NdotL * (NdotL - a2 * NdotL) + a2);
    return 0.5 / max(gv + gl, EPSILON);
}

// Schlick Fresnel
vec3 F_Schlick(vec3 F0, float VdotH) {
    return F0 + (vec3(1.0) - F0) * pow(clamp(1.0 - VdotH, 0.0, 1.0), 5.0);
}

void main() {
    vec4 c = texture(uInputTex, vUV);
    int algo = uPush.algorithm;
    float rough = clamp((uPush.roughness <= 0.0) ? 0.3 : uPush.roughness, 0.04, 1.0);
    float metal = clamp(uPush.metallic, 0.0, 1.0);

    vec3 albedo = c.rgb;
    vec3 N = vec3(0.0, 0.0, 1.0);
    vec3 V = normalize(vec3(0.3, 0.3, 1.0));
    vec3 L = normalize(vec3(0.5, 0.5, 0.8));
    vec3 H = normalize(V + L);

    float NdotL = clamp(dot(N, L), 0.001, 1.0);
    float NdotV = clamp(dot(N, V), 0.001, 1.0);
    float NdotH = clamp(dot(N, H), 0.0, 1.0);
    float VdotH = clamp(dot(V, H), 0.0, 1.0);

    vec3 F0 = mix(vec3(0.04), albedo, metal);
    vec3 result = vec3(0.0);

    // 1. Cook-Torrance Microfacet Specular BRDF (D * G * F / (4 * NdotV * NdotL))
    if (algo == 1) {
        float D = D_GGX(NdotH, rough);
        float Vvis = V_SmithGGXCorrelated(NdotV, NdotL, rough);
        vec3 F = F_Schlick(F0, VdotH);
        vec3 spec = D * Vvis * F;
        vec3 diff = (vec3(1.0) - F) * (1.0 - metal) * albedo * INV_PI;
        result = (diff + spec) * NdotL;
    }
    // 2. GGX / Trowbridge-Reitz NDF
    else if (algo == 2) {
        result = vec3(D_GGX(NdotH, rough) * 0.1);
    }
    // 3. Generalized Trowbridge-Reitz (GTR 1 Clearcoat)
    else if (algo == 3) {
        float a = rough;
        float a2 = a * a;
        float gtr1 = (a2 - 1.0) / (PI * log(a2) * (1.0 + (a2 - 1.0) * NdotH * NdotH));
        result = vec3(gtr1 * 0.1);
    }
    // 4. Beckmann Normal Distribution Function
    else if (algo == 4) {
        float a2 = rough * rough;
        float ndoth2 = NdotH * NdotH;
        float beckmann = exp((ndoth2 - 1.0) / (a2 * ndoth2)) / (PI * a2 * ndoth2 * ndoth2);
        result = vec3(beckmann * 0.1);
    }
    // 5. Blinn-Phong Distribution Function
    else if (algo == 5) {
        float power = 2.0 / (rough * rough) - 2.0;
        float bp = (power + 2.0) * INV_TWO_PI * pow(NdotH, power);
        result = vec3(bp * 0.05);
    }
    // 6. Smith GGX Geometric Shadowing-Masking (Separable)
    else if (algo == 6) {
        float a = rough * rough;
        float g1L = (2.0 * NdotL) / (NdotL + sqrt(a + (1.0 - a) * NdotL * NdotL));
        float g1V = (2.0 * NdotV) / (NdotV + sqrt(a + (1.0 - a) * NdotV * NdotV));
        result = vec3(g1L * g1V);
    }
    // 7. Smith GGX Correlated Visibility
    else if (algo == 7) {
        result = vec3(V_SmithGGXCorrelated(NdotV, NdotL, rough) * 4.0 * NdotL * NdotV);
    }
    // 8. Schlick-GGX Approximation
    else if (algo == 8) {
        float k = rough * 0.5;
        float gL = NdotL / (NdotL * (1.0 - k) + k);
        float gV = NdotV / (NdotV * (1.0 - k) + k);
        result = vec3(gL * gV);
    }
    // 9. Kelemen-Szirmay-Kalos Specular Shadowing
    else if (algo == 9) {
        float vKelemen = 0.25 / max(VdotH * VdotH, EPSILON);
        result = vec3(vKelemen * 0.2);
    }
    // 10. Schlick Fresnel Approximation
    else if (algo == 10) {
        result = F_Schlick(F0, VdotH);
    }
    // 11. Cook-Torrance Exact Fresnel (Dielectric n=1.5)
    else if (algo == 11) {
        float eta = 1.5;
        float g = sqrt(max(0.0, eta*eta + VdotH*VdotH - 1.0));
        float fExact = 0.5 * pow((g - VdotH)/(g + VdotH), 2.0) * (1.0 + pow((VdotH*(g + VdotH) - 1.0)/(VdotH*(g - VdotH) + 1.0), 2.0));
        result = vec3(fExact);
    }
    // 12. Disney Principled Diffuse (Burley)
    else if (algo == 12) {
        float f90 = 0.5 + 2.0 * rough * VdotH * VdotH;
        float fL = 1.0 + (f90 - 1.0) * pow(1.0 - NdotL, 5.0);
        float fV = 1.0 + (f90 - 1.0) * pow(1.0 - NdotV, 5.0);
        result = albedo * INV_PI * fL * fV * NdotL;
    }
    // 13. Lambertian Diffuse BRDF
    else if (algo == 13) {
        result = albedo * INV_PI * NdotL;
    }
    // 14. Oren-Nayar Rough Surface Diffuse
    else if (algo == 14) {
        float s2 = rough * rough;
        float A = 1.0 - 0.5 * (s2 / (s2 + 0.33));
        float B = 0.45 * (s2 / (s2 + 0.09));
        result = albedo * INV_PI * (A + B * max(0.0, dot(V, L) - NdotV * NdotL)) * NdotL;
    }
    // 15. Hanrahan-Krueger Subsurface Approximation
    else if (algo == 15) {
        float sss = pow(clamp(dot(V, -L), 0.0, 1.0), 3.0) * 0.5 + 0.5;
        result = albedo * sss * vec3(1.0, 0.3, 0.2);
    }
    // 16. Cloth Microfiber Fuzz BRDF (Charlie Sheen)
    else if (algo == 16) {
        float invR = 1.0 / rough;
        float dCharlie = (2.0 + invR) * pow(sin(acos(NdotH)), invR) / TWO_PI;
        result = vec3(dCharlie * 0.1);
    }
    // 17. Anisotropic GGX Specular BRDF (Ashikhmin)
    else if (algo == 17) {
        vec3 X = vec3(1.0, 0.0, 0.0);
        vec3 Y = vec3(0.0, 1.0, 0.0);
        float ax = rough * 1.5, ay = rough * 0.5;
        float dAniso = 1.0 / (PI * ax * ay * pow(pow(dot(H, X)/ax, 2.0) + pow(dot(H, Y)/ay, 2.0) + NdotH*NdotH, 2.0));
        result = vec3(dAniso * 0.05);
    }
    // 18. Iridescence / Thin-Film Interference BRDF
    else if (algo == 18) {
        float d = 400.0; // film thickness nm
        vec3 phase = cos(vec3(d * 0.02, d * 0.025, d * 0.03) * VdotH);
        result = albedo * (phase * 0.5 + 0.5) * NdotL;
    }
    // 19. Split-Sum Environment BRDF (Karis polynomial approximation)
    else if (algo == 19) {
        const vec4 c0 = vec4(-1.0, -0.0275, -0.572, 0.022);
        const vec4 c1 = vec4(1.0, 0.0425, 1.04, -0.04);
        vec4 rPoly = rough * c0 + c1;
        float a004 = min(rPoly.x * rPoly.x, exp2(-9.28 * NdotV)) * rPoly.x + rPoly.y;
        vec2 envBRDF = vec2(-1.04, 1.04) * a004 + rPoly.zw;
        result = F0 * envBRDF.x + vec3(envBRDF.y);
    }
    // 20. Multi-Bounce PBR Energy Compensation (Fdez-Aguera)
    else if (algo == 20) {
        vec3 fAvg = F0 + (vec3(1.0) - F0) * 0.0476;
        vec3 fMs = (1.0 - fAvg) * (1.0 - fAvg) / (PI * (1.0 - fAvg));
        result = albedo + fMs * 0.1;
    }

    outColor = vec4(saturate(result), c.a);
}
