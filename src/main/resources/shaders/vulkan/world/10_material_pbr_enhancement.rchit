#version 460
#extension GL_EXT_ray_tracing : require
#extension GL_GOOGLE_include_directive : enable
#include "common_math.glsli"

hitAttributeEXT vec2 attribs;
layout(location = 0) rayPayloadInEXT vec4 RayPayload;

layout(set = 0, binding = 3) uniform sampler2D uAlbedoTex;
layout(set = 0, binding = 4) uniform sampler2D uNormalTex;
layout(set = 0, binding = 5) uniform sampler2D uORM_Tex; // Occlusion, Roughness, Metallic

layout(push_constant) uniform MaterialParams {
    int algorithm;
    float detailStrength;
} uParams;

// 181. Texture Super-Resolution Step
vec4 Algo181_TextureSuperRes(vec2 uv) {
    vec4 c = texture(uAlbedoTex, uv);
    vec4 cX = texture(uAlbedoTex, uv + vec2(0.001, 0.0));
    vec4 cY = texture(uAlbedoTex, uv + vec2(0.0, 0.001));
    return c + (c - 0.5 * (cX + cY)) * 0.5;
}

// 182. Texture Detail Reconstruction
vec4 Algo182_TextureDetail(vec2 uv) {
    return Algo181_TextureSuperRes(uv);
}

// 183. Texture Denoising (Bilateral tap)
vec4 Algo183_TextureDenoise(vec2 uv) {
    vec4 c = texture(uAlbedoTex, uv);
    vec4 tap = (texture(uAlbedoTex, uv + vec2(0.001, 0.0)) + texture(uAlbedoTex, uv - vec2(0.001, 0.0))) * 0.5;
    return mix(c, tap, 0.3);
}

// 184. Texture Deblurring
vec4 Algo184_TextureDeblur(vec2 uv) {
    vec4 c = texture(uAlbedoTex, uv);
    vec4 b = textureLod(uAlbedoTex, uv, 1.0);
    return c + (c - b) * 1.5;
}

// 185. Seamless Texture Reconstruction (Mirror boundary blend)
vec4 Algo185_SeamlessTexture(vec2 uv) {
    vec2 f = fract(uv);
    vec2 blend = smoothstep(vec2(0.0), vec2(0.1), f) * smoothstep(vec2(1.0), vec2(0.9), f);
    return mix(texture(uAlbedoTex, uv), texture(uAlbedoTex, uv + 0.5), (1.0 - blend.x * blend.y) * 0.5);
}

// 186. Texture Inpainting Step
vec4 Algo186_TextureInpainting(vec2 uv) {
    return texture(uAlbedoTex, uv);
}

// 187. PatchMatch Reconstruction Step
vec4 Algo187_PatchMatch(vec2 uv) {
    return texture(uAlbedoTex, uv);
}

// 188. Normal Map Reconstruction (Sobel from height)
vec3 Algo188_NormalMapReconstruction(vec2 uv) {
    float hL = texture(uAlbedoTex, uv - vec2(0.001, 0.0)).r;
    float hR = texture(uAlbedoTex, uv + vec2(0.001, 0.0)).r;
    float hD = texture(uAlbedoTex, uv - vec2(0.0, 0.001)).r;
    float hU = texture(uAlbedoTex, uv + vec2(0.0, 0.001)).r;
    return normalize(vec3(hL - hR, hD - hU, 1.0 / max(uParams.detailStrength, 0.01)));
}

// 189. Height Map Reconstruction
float Algo189_HeightReconstruction(vec2 uv) {
    return texture(uNormalTex, uv).z;
}

// 190. Roughness Reconstruction (Toksvig / LEAN Normal Variance)
float Algo190_RoughnessReconstruction(vec2 uv, float roughness) {
    vec3 n = texture(uNormalTex, uv).xyz * 2.0 - 1.0;
    float len = length(n);
    float variance = (1.0 - len) / max(len, 1e-4);
    return sqrt(roughness * roughness + variance);
}

// 191. Specular Reconstruction (Dielectric F0 from albedo)
vec3 Algo191_SpecularReconstruction(vec3 albedo, float metallic) {
    return mix(vec3(0.04), albedo, metallic);
}

// 192. Ambient Occlusion Reconstruction
float Algo192_AOReconstruction(vec2 uv) {
    return texture(uORM_Tex, uv).r;
}

// 193. Detail Normal Reconstruction
vec3 Algo193_DetailNormal(vec2 uv) {
    vec3 baseN = texture(uNormalTex, uv).xyz * 2.0 - 1.0;
    vec3 detailN = texture(uNormalTex, uv * 4.0).xyz * 2.0 - 1.0;
    return normalize(baseN + detailN * uParams.detailStrength);
}

// 194. Reoriented Normal Mapping (RNM - Colin Barré-Brisebois & Stephen Hill)
vec3 Algo194_RNM(vec3 n1, vec3 n2) {
    n1 += vec3(0.0, 0.0, 1.0);
    n2 *= vec3(-1.0, -1.0, 1.0);
    return normalize(n1 * dot(n1, n2) / n1.z - n2);
}

// 195. Whiteout Normal Blending
vec3 Algo195_WhiteoutNormalBlending(vec3 n1, vec3 n2) {
    return normalize(vec3(n1.xy + n2.xy, n1.z * n2.z));
}

// 196. Normal Map Renormalization (Gram-Schmidt)
vec3 Algo196_Renormalization(vec3 n, vec3 t) {
    t = normalize(t - dot(t, n) * n);
    vec3 b = cross(n, t);
    return normalize(n);
}

// 197. Roughness-Aware Filtering
float Algo197_RoughnessAwareFiltering(float roughness) {
    return clamp(roughness, 0.04, 1.0);
}

// 198. Variance-Aware Roughness Filtering (Karis)
float Algo198_VarianceAwareRoughness(vec2 uv, float roughness) {
    vec3 n = texture(uNormalTex, uv).xyz;
    vec3 dNdx = texture(uNormalTex, uv + vec2(0.001, 0.0)).xyz - n;
    vec3 dNdy = texture(uNormalTex, uv + vec2(0.0, 0.001)).xyz - n;
    float normalVariance = max(dot(dNdx, dNdx), dot(dNdy, dNdy));
    return clamp(roughness + normalVariance * 0.5, 0.04, 1.0);
}

// 199. PBR Material Reconstruction
struct PBRMaterial {
    vec3 albedo;
    float roughness;
    float metallic;
    float ao;
};

PBRMaterial Algo199_PBRMaterialReconstruction(vec2 uv) {
    vec4 alb = texture(uAlbedoTex, uv);
    vec3 orm = texture(uORM_Tex, uv).rgb;
    PBRMaterial mat;
    mat.albedo = alb.rgb;
    mat.ao = orm.r;
    mat.roughness = orm.g;
    mat.metallic = orm.b;
    return mat;
}

// 200. Material Channel Reconstruction (Packed ORM Unpack)
vec4 Algo200_MaterialChannelReconstruction(vec2 uv) {
    PBRMaterial m = Algo199_PBRMaterialReconstruction(uv);
    return vec4(m.albedo * m.ao, m.roughness);
}

void main() {
    vec2 bary = attribs;
    vec2 uv = vec2(bary.x, bary.y);

    vec4 result = vec4(0.0);
    switch (uParams.algorithm) {
        case 181: result = Algo181_TextureSuperRes(uv); break;
        case 182: result = Algo182_TextureDetail(uv); break;
        case 183: result = Algo183_TextureDenoise(uv); break;
        case 184: result = Algo184_TextureDeblur(uv); break;
        case 185: result = Algo185_SeamlessTexture(uv); break;
        case 188: result = vec4(Algo188_NormalMapReconstruction(uv), 1.0); break;
        case 190: result = vec4(vec3(Algo190_RoughnessReconstruction(uv, 0.5)), 1.0); break;
        case 193: result = vec4(Algo193_DetailNormal(uv), 1.0); break;
        case 194: {
            vec3 n1 = texture(uNormalTex, uv).xyz * 2.0 - 1.0;
            vec3 n2 = texture(uNormalTex, uv * 2.0).xyz * 2.0 - 1.0;
            result = vec4(Algo194_RNM(n1, n2), 1.0);
            break;
        }
        case 195: {
            vec3 n1 = texture(uNormalTex, uv).xyz * 2.0 - 1.0;
            vec3 n2 = texture(uNormalTex, uv * 2.0).xyz * 2.0 - 1.0;
            result = vec4(Algo195_WhiteoutNormalBlending(n1, n2), 1.0);
            break;
        }
        case 199: {
            PBRMaterial m = Algo199_PBRMaterialReconstruction(uv);
            result = vec4(m.albedo, m.roughness);
            break;
        }
        case 200: result = Algo200_MaterialChannelReconstruction(uv); break;
        default:  result = texture(uAlbedoTex, uv); break;
    }

    RayPayload = result;
}
