#version 460

layout (location = 0) in vec3 inNormal;
layout (location = 1) in vec2 inUv;
layout (location = 2) in vec4 inColor;
layout (location = 3) in vec3 inWorldPos;
layout (location = 4) flat in uvec2 inSliceAndFlags;
layout (location = 5) in vec4 inCurrClipPos;
layout (location = 6) in vec4 inPrevClipPos;
layout (location = 7) in vec2 inBlockSkyLight;

layout (std140, set = 0, binding = 3) uniform Tier3SceneUBO {
    vec4 sunDirIntensity;
    vec4 skyZenithFog;
    vec4 skyHorizonAmbient;
    vec4 camPosTime;
    ivec4 targetedBlockPos;
    vec4 mipAdaptiveParams;
    vec4 dimFlags; // x = 1 if 5ch PBR array ready, y = hizEnabled, z = hizMaxMip, w = prevCamDeltaValid
    mat4 prevViewProj;
    vec4 prevCamDelta;
    mat4 sunShadowViewProj;
    vec4 sunShadowOriginRadius;
    vec4 sunShadowParams; // x = shadowMapValid (>0.5), y = invMapSize, z = softness, w = halfDepth
} scene;

layout (set = 1, binding = 0) uniform sampler2D uBlockAtlas;

layout (set = 2, binding = 0) uniform sampler2DArray BlockTextures;
layout (set = 2, binding = 1) uniform sampler2DArray BlockNormalTextures;
layout (set = 2, binding = 2) uniform sampler2DArray BlockAoTextures;
layout (set = 2, binding = 3) uniform sampler2DArray BlockEdgeTextures;
layout (set = 2, binding = 4) uniform sampler2DArray BlockRHGSBMTextures;

layout (set = 3, binding = 0) uniform sampler2DShadow uSunShadowMap;

layout (location = 0) out vec4 outFragColor;

const float PI = 3.14159265359;

float jzPow5(float x) { float x2 = x * x; return x2 * x2 * x; }
float jzSrgbToLinear(float c) { float x = clamp(c, 0.0, 1.0); return x * (x * (x * 0.305306011 + 0.682171111) + 0.012522878); }
vec3 jzSrgbToLinear(vec3 c) { vec3 x = clamp(c, vec3(0.0), vec3(1.0)); return x * (x * (x * 0.305306011 + 0.682171111) + 0.012522878); }
vec3 jzLinearToSrgb(vec3 c) {
    vec3 x = clamp(c, vec3(0.0), vec3(1.0));
    vec3 s1 = sqrt(x); vec3 s2 = sqrt(s1); vec3 s3 = sqrt(s2);
    return clamp(0.662002687 * s1 + 0.684122060 * s2 - 0.323583601 * s3 - 0.022541147 * x, vec3(0.0), vec3(1.0));
}

void main() {
    uint sliceId = inSliceAndFlags.x & 0xFFFFu;
    uint physId = (inSliceAndFlags.x >> 16u) & 0xFFFFu;
    uint pbrFlags = inSliceAndFlags.y;
    bool use5Ch = (scene.dimFlags.x > 0.5) && ((pbrFlags & 1u) != 0u) && (sliceId > 0u);

    float gradScale = exp2(clamp(scene.mipAdaptiveParams.w, -2.0, 0.5)) * 0.7071;
    vec2 dUdx = dFdx(inUv) * gradScale;
    vec2 dUdy = dFdy(inUv) * gradScale;

    vec3 albedo;
    float alpha;
    vec3 geomN = normalize(inNormal);
    vec3 shadingN = geomN;
    float ao = 1.0;
    float roughness = 0.72;
    float metalness = 0.0;

    if (use5Ch) {
        float diffSlice = float(sliceId);
        float physSlice = ((pbrFlags & 512u) != 0u && physId > 0u) ? float(physId) : diffSlice;
        vec4 diff = textureGrad(BlockTextures, vec3(inUv, diffSlice), dUdx, dUdy);
        albedo = diff.rgb;
        alpha = diff.a;
        float maxC = max(inColor.r, max(inColor.g, inColor.b));
        float minC = min(inColor.r, min(inColor.g, inColor.b));
        if ((pbrFlags & 16u) == 0u && (maxC - minC) > 0.06) {
            albedo *= jzSrgbToLinear(clamp(inColor.rgb / max(maxC, 0.01), vec3(0.0), vec3(1.0))) * mix(0.86, 1.0, sqrt(clamp(maxC, 0.0, 1.0)));
        } else {
            albedo *= mix(0.86, 1.0, sqrt(clamp(maxC, 0.0, 1.0)));
        }

        if ((pbrFlags & 32u) != 0u) {
            vec3 rawN = textureGrad(BlockNormalTextures, vec3(inUv, physSlice), dUdx, dUdy).rgb * 2.0 - 1.0;
            vec3 upRef = abs(geomN.y) < 0.9 ? vec3(0.0, 1.0, 0.0) : vec3(1.0, 0.0, 0.0);
            vec3 T = normalize(cross(upRef, geomN));
            vec3 B = cross(geomN, T);
            shadingN = normalize(T * rawN.x + B * rawN.y + geomN * max(0.15, rawN.z));
        }
        if ((pbrFlags & 64u) != 0u) {
            ao = clamp(textureGrad(BlockAoTextures, vec3(inUv, physSlice), dUdx, dUdy).r, 0.25, 1.0);
        }
        if ((pbrFlags & 256u) != 0u) {
            vec3 rhg = textureGrad(BlockRHGSBMTextures, vec3(inUv, physSlice), dUdx, dUdy).rgb;
            roughness = clamp(1.0 - rhg.g, 0.06, 0.96);
            metalness = clamp(rhg.b, 0.0, 1.0);
        }
    } else {
        vec4 texColor = textureGrad(uBlockAtlas, inUv, dUdx, dUdy);
        albedo = jzSrgbToLinear(texColor.rgb * inColor.rgb);
        alpha = texColor.a * inColor.a;
    }

    if (alpha < 0.1) {
        discard;
    }

    // Tier 3 PBR Lighting: Sun Directional BRDF + Skybox Hemisphere IBL + Horizon Fog
    vec3 V = normalize(scene.camPosTime.xyz - inWorldPos);
    vec3 L = normalize(scene.sunDirIntensity.xyz);
    float sunInt = max(0.0, scene.sunDirIntensity.w);
    vec3 H = normalize(V + L);

    float ndl = max(0.0, dot(shadingN, L));
    float ndv = max(0.05, dot(shadingN, V));
    float ndh = max(0.0, dot(shadingN, H));
    float vdh = max(0.0, dot(H, V));

    // Self-shadowing normal horizon falloff + 4-tap Hardware PCF Sun Shadow Map (Mode 2 Fast Rasterization!)
    float shadowMapVis = 1.0;
    if (scene.sunShadowParams.x > 0.5) {
        vec3 relShadowPos = (inWorldPos - scene.sunShadowOriginRadius.xyz) + geomN * 0.06;
        vec4 sClip = scene.sunShadowViewProj * vec4(relShadowPos, 1.0);
        if (sClip.w > 1e-5) {
            vec3 sNdc = sClip.xyz / sClip.w;
            vec2 sUv = sNdc.xy * 0.5 + 0.5;
            if (all(greaterThan(sUv, vec2(0.002))) && all(lessThan(sUv, vec2(0.998))) && sNdc.z > 0.0 && sNdc.z < 1.0) {
                float texel = max(scene.sunShadowParams.y, 1.0 / 4096.0);
                float bias = max(0.0006, 0.0022 * (1.0 - max(0.0, dot(geomN, L))));
                float refZ = clamp(sNdc.z - bias, 0.0, 1.0);
                float pcf = 0.0;
                pcf += texture(uSunShadowMap, vec3(sUv + vec2(-texel, -texel), refZ));
                pcf += texture(uSunShadowMap, vec3(sUv + vec2(texel, -texel), refZ));
                pcf += texture(uSunShadowMap, vec3(sUv + vec2(-texel, texel), refZ));
                pcf += texture(uSunShadowMap, vec3(sUv + vec2(texel, texel), refZ));
                shadowMapVis = pcf * 0.25;
            }
        }
    }
    float shadowTerm = smoothstep(-0.08, 0.22, dot(geomN, L)) * ndl * shadowMapVis;
    vec3 F0 = mix(vec3(0.04), albedo, metalness);
    vec3 F = F0 + (1.0 - F0) * jzPow5(1.0 - vdh);
    float a = roughness * roughness;
    float a2 = max(1e-4, a * a);
    float denom = ndh * ndh * (a2 - 1.0) + 1.0;
    float D = a2 / max(PI * denom * denom, 1e-4);
    float k = (roughness + 1.0) * (roughness + 1.0) * 0.125;
    float G = (ndv / (ndv * (1.0 - k) + k)) * (ndl / (ndl * (1.0 - k) + k));
    vec3 spec = (D * G * F) / max(4.0 * ndv * ndl, 0.05);

    vec3 sunCol = mix(vec3(1.05, 0.62, 0.34), vec3(1.18, 1.12, 1.02), smoothstep(0.0, 0.35, L.y)) * sunInt * 2.2;
    vec3 skyAmb = mix(scene.skyHorizonAmbient.rgb * 0.45, scene.skyZenithFog.rgb, clamp(shadingN.y * 0.5 + 0.5, 0.0, 1.0));
    float ambFloor = max(0.18, scene.skyHorizonAmbient.w);

    float bL = clamp(inBlockSkyLight.x, 0.0, 1.0);
    float sL = clamp(inBlockSkyLight.y, 0.0, 1.0);
    vec3 kD = (1.0 - F) * (1.0 - metalness);
    vec3 direct = (kD * albedo / PI + spec) * sunCol * shadowTerm * (sL * sL);
    vec3 indirect = albedo * (skyAmb * ambFloor * ao * (sL * sL) + vec3(0.015) + vec3(2.6, 1.48, 0.56) * pow(bL, 2.0) * ao);
    vec3 emissive = ((pbrFlags & 8u) != 0u) ? (albedo * 1.65) : vec3(0.0);

    vec3 color = direct + indirect + emissive;

    // Atmospheric distance fog matching sky horizon
    float dist = length(scene.camPosTime.xyz - inWorldPos);
    float maxDist = max(64.0, scene.mipAdaptiveParams.z);
    float distNorm = dist / maxDist;
    float fogT = clamp((distNorm * distNorm) * max(0.35, scene.skyZenithFog.w * 24.0), 0.0, 0.92);
    color = mix(color, scene.skyHorizonAmbient.rgb, fogT);

    // Fast GPU Crosshair Targeted Block Isolation on Tier 3 Meshlets
    if ((scene.targetedBlockPos.w & 1) != 0) {
        ivec3 hitVoxel = ivec3(floor(inWorldPos - geomN * 0.001));
        if (all(equal(hitVoxel, scene.targetedBlockPos.xyz))) {
            vec3 fracPos = fract(inWorldPos);
            float e = min(min(min(fracPos.x, 1.0 - fracPos.x), min(fracPos.y, 1.0 - fracPos.y)), min(fracPos.z, 1.0 - fracPos.z));
            float rim = 1.0 - smoothstep(0.006, 0.025, e);
            color = color * 1.15 + vec3(0.18, 0.85, 0.96) * rim * 0.40;
        }
    }

    // ACES filmic + IEC sRGB output (zero SFU Pow)
    color = (color * (2.51 * color + 0.03)) / (color * (2.43 * color + 0.59) + 0.14);
    color = jzLinearToSrgb(color);
    outFragColor = vec4(color, alpha);
}
