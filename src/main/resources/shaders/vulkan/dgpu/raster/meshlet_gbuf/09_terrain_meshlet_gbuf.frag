#version 460

// ==============================================================================
// JingZero Hybrid Meshlet Primary Visibility G-Buffer Fragment Shader (4-MRT)
// ==============================================================================
// Executes opaque primary terrain visibility directly on RTX hardware rasterizers
// (paired with 08_terrain_meshlet_task/mesh + Hi-Z occlusion culling), outputting
// Albedo+AO, WorldNormal+Roughness, Exact MotionVectors+Metal+Emissive, and
// WorldPos+ValidMask so HWRT RayGen can skip primary traceRayEXT for raster hits!
// ==============================================================================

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
    vec4 dimFlags;
    mat4 prevViewProj;
    vec4 prevCamDelta;
} scene;

layout (set = 1, binding = 0) uniform sampler2D uBlockAtlas;

layout (set = 2, binding = 0) uniform sampler2DArray BlockTextures;
layout (set = 2, binding = 1) uniform sampler2DArray BlockNormalTextures;
layout (set = 2, binding = 2) uniform sampler2DArray BlockAoTextures;
layout (set = 2, binding = 3) uniform sampler2DArray BlockEdgeTextures;
layout (set = 2, binding = 4) uniform sampler2DArray BlockRHGSBMTextures;

layout (location = 0) out vec4 outGbufAlbedoAo;      // RGBA16F: rgb = linear albedo, a = AO
layout (location = 1) out vec4 outGbufNormalRough;   // RGBA16F: rgb = world shading normal, a = roughness
layout (location = 2) out vec4 outGbufMotionMetal;   // RGBA16F: rg = screen-space UV motion (prevUV - currUV), b = metalness, a = emissiveFlag
layout (location = 3) out vec4 outGbufWorldPosValid; // RGBA32F: xyz = exact world position, w = 1.0 (valid raster primary hit)

float jzSrgbToLinear(float c) { float x = clamp(c, 0.0, 1.0); return x * (x * (x * 0.305306011 + 0.682171111) + 0.012522878); }
vec3 jzSrgbToLinear(vec3 c) { vec3 x = clamp(c, vec3(0.0), vec3(1.0)); return x * (x * (x * 0.305306011 + 0.682171111) + 0.012522878); }

void main() {
    uint sliceId = inSliceAndFlags.x & 0xFFFFu;
    uint physId = (inSliceAndFlags.x >> 16u) & 0xFFFFu;
    uint pbrFlags = inSliceAndFlags.y;
    bool isDhRaster = ((pbrFlags & 0x40000000u) != 0u);
    bool isDhPalette = ((pbrFlags & 8192u) != 0u);
    bool use5Ch = (scene.dimFlags.x > 0.5) && ((pbrFlags & 1u) != 0u) && (sliceId > 0u) && !isDhPalette;

    // Discard translucent glass/water (2048u) AND optical dielectric crystals like Diamond Block (32768u)
    // so they traverse exact HWRT primary refraction/dispersion/TIR; solid opaque & 3D foliage rasterize on hardware!
    if (!isDhRaster && (pbrFlags & (2048u | 32768u)) != 0u) {
        discard;
    }

    int pomQuality = (scene.targetedBlockPos.w >> 2) & 3;
    int baseTexMip = (scene.targetedBlockPos.w >> 4) & 15;
    float pomHeightDepth = clamp(float((scene.targetedBlockPos.w >> 8) & 255) * 0.001, 0.005, 0.18);

    // True display-resolution perceptual mip footprint: VkSampler ALREADY applies minLod(baseTexMip) & mipLodBias!
    // scene.mipAdaptiveParams.w passes log2(renderHeight / displayHeight) (0 at native, -1 at 0.5x DLSS),
    // and 0.707 (-0.5 mip) keeps textures razor-sharp until the mip drop is genuinely imperceptible on screen!
    float gradScale = exp2(clamp(scene.mipAdaptiveParams.w, -2.0, 0.5)) * 0.7071;
    vec2 dUdx = dFdx(inUv) * gradScale;
    vec2 dUdy = dFdy(inUv) * gradScale;

    vec3 albedo;
    float alpha;
    vec3 geomN = normalize(inNormal);
    if (!gl_FrontFacing) {
        geomN = -geomN;
    }
    vec3 shadingN = geomN;
    float ao = 1.0;
    float roughness = 0.72;
    float metalness = 0.0;

    if (isDhPalette) {
        vec3 baseLin = jzSrgbToLinear(inColor.rgb);
        float microH = fract(sin(dot(floor(inWorldPos.xz * 0.5), vec2(12.9898, 78.233))) * 43758.5453);
        albedo = clamp(baseLin * (0.90 + 0.20 * microH), vec3(0.01), vec3(1.0));
        alpha = 1.0;
        roughness = 0.84;
    } else if (use5Ch) {
        float diffSlice = float(sliceId);
        float physSlice = ((pbrFlags & 512u) != 0u && physId > 0u) ? float(physId) : diffSlice;
        vec2 uv = inUv;
        // Exact Minecraft cube face tangent basis matching 04_terrain_pbr.rchit, Gram-Schmidt orthogonalized
        // so oblique 45-degree 3D cross plants & angled geometry NEVER get non-orthogonal corrupted normals!
        vec3 absN = abs(geomN);
        vec3 T;
        vec3 B;
        if (absN.x > 0.5) {
            T = (geomN.x > 0.0) ? vec3(0.0, 0.0, -1.0) : vec3(0.0, 0.0, 1.0);
            B = vec3(0.0, -1.0, 0.0);
        } else if (absN.z > 0.5) {
            T = (geomN.z > 0.0) ? vec3(1.0, 0.0, 0.0) : vec3(-1.0, 0.0, 0.0);
            B = vec3(0.0, -1.0, 0.0);
        } else {
            T = vec3(1.0, 0.0, 0.0);
            B = (geomN.y > 0.0) ? vec3(0.0, 0.0, 1.0) : vec3(0.0, 0.0, -1.0);
        }
        T = T - geomN * dot(T, geomN);
        if (dot(T, T) < 1e-5) {
            T = cross((abs(geomN.y) < 0.9) ? vec3(0.0, 1.0, 0.0) : vec3(1.0, 0.0, 0.0), geomN);
        }
        T = normalize(T);
        B = B - geomN * dot(B, geomN) - T * dot(B, T);
        B = (dot(B, B) > 1e-5) ? normalize(B) : normalize(cross(geomN, T));
        vec3 viewW = scene.camPosTime.xyz - inWorldPos;
        float hitDist = length(viewW);

        // Respect Video Settings pomEnabled/pomQuality cleanly (tight L2-friendly close-up range)
        // NEVER run POM on ALPHA_CUTOUT (1024u: flowers, tulips, daisies, grass, twisting_vines!)
        // or TRANSLUCENT (2048u) — marching transparent height cliffs shreds petals & leaves holes!
        if (!isDhRaster && pomQuality > 0 && (pbrFlags & 256u) != 0u && (pbrFlags & 3072u) == 0u && hitDist < 10.0) {
            int rhgLevels = max(1, textureQueryLevels(BlockRHGSBMTextures));
            ivec2 rhgDim = max(textureSize(BlockRHGSBMTextures, 0).xy, ivec2(16));
            vec2 rawDdx = dFdx(inUv) * vec2(rhgDim);
            vec2 rawDdy = dFdy(inUv) * vec2(rhgDim);
            float rawRho2 = max(dot(rawDdx, rawDdx), dot(rawDdy, rawDdy));
            float pomLod = clamp(max(float(baseTexMip), 0.5 * log2(max(rawRho2, 1.0)) + 0.5), 0.0, float(rhgLevels - 1));

            vec3 Vw = viewW / max(hitDist, 1e-4);
            vec3 viewTS = vec3(dot(Vw, T), dot(Vw, B), dot(Vw, geomN));
            float vz = abs(viewTS.z);
            float distFade = 1.0 - smoothstep(5.5, 10.0, hitDist);
            float angleTaper = smoothstep(0.08, 0.28, vz);
            float depthPom = pomHeightDepth * 0.85 * distFade * angleTaper;
            if (depthPom > 1e-4) {
                vec2 dirUV = vec2(-viewTS.x, -viewTS.y) * (depthPom / max(vz, 0.28));
                float maxShift = 0.22 * distFade;
                float shiftLen = length(dirUV);
                if (shiftLen > maxShift) {
                    dirUV *= (maxShift / shiftLen);
                }
                vec2 uvTop = uv - dirUV * 0.5;
                float maxQSteps = (pomQuality == 1) ? 6.0 : ((pomQuality == 2) ? 10.0 : 14.0);
                int steps = int(mix(maxQSteps, 4.0, clamp(vz, 0.0, 1.0)));
                float dt = 1.0 / float(steps);
                float tPrev = 0.0;
                float tCurr = 0.0;
                float hPrev = textureLod(BlockRHGSBMTextures, vec3(uvTop, physSlice), pomLod).r;
                float hCurr = hPrev;
                bool hit = (hPrev >= 1.0 - 1e-4);
                if (!hit) {
                    for (int s = 1; s <= steps; ++s) {
                        tCurr = float(s) * dt;
                        hCurr = textureLod(BlockRHGSBMTextures, vec3(uvTop + dirUV * tCurr, physSlice), pomLod).r;
                        if (hCurr >= (1.0 - tCurr)) { hit = true; break; }
                        tPrev = tCurr;
                        hPrev = hCurr;
                    }
                }
                float tHit = hit ? tCurr : 1.0;
                if (hit && tCurr > tPrev) {
                    float lo = tPrev;
                    float hi = tCurr;
                    float loDiff = hPrev - (1.0 - tPrev);
                    float hiDiff = hCurr - (1.0 - tCurr);
                    for (int b = 0; b < 2; ++b) {
                        float den = hiDiff - loDiff;
                        float sec = (abs(den) > 1e-4) ? clamp(-loDiff / den, 0.15, 0.85) : 0.5;
                        float mid = mix(lo, hi, sec);
                        float hM = textureLod(BlockRHGSBMTextures, vec3(uvTop + dirUV * mid, physSlice), pomLod).r;
                        float diffM = hM - (1.0 - mid);
                        if (diffM >= 0.0) {
                            hi = mid;
                            hiDiff = diffM;
                        } else {
                            lo = mid;
                            loDiff = diffM;
                        }
                    }
                    float finalDen = hiDiff - loDiff;
                    float finalSec = (abs(finalDen) > 1e-4) ? clamp(-loDiff / finalDen, 0.0, 1.0) : 0.5;
                    tHit = mix(lo, hi, finalSec);
                }
                uv = uvTop + dirUV * tHit;
            }
        }

        vec4 diff = textureGrad(BlockTextures, vec3(uv, diffSlice), dUdx, dUdy);
        albedo = diff.rgb;
        alpha = diff.a;
        // Preserve authentic biome tinting & soft corner AO, but do NOT double-darken vertical cliffs
        // with Minecraft's fake 0.5/0.6 directional shading (0.6^2.2 = 0.32 crushed sunlit/shadowed stone!).
        float maxC = max(inColor.r, max(inColor.g, inColor.b));
        float minC = min(inColor.r, min(inColor.g, inColor.b));
        if (((pbrFlags & 16u) != 0u && (maxC - minC) > 0.02) || (maxC - minC) > 0.06) {
            // Apply Minecraft biome/foliage/dyed vertex tint chroma + gentle AO,
            // strictly rejecting warm brown dirt (grass_block_side) and saturated details (e.g. yellow lemons on jungle_leaves!)
            vec3 chroma = jzSrgbToLinear(clamp(inColor.rgb / max(maxC, 0.01), vec3(0.0), vec3(1.0)));
            float texMax = max(albedo.r, max(albedo.g, albedo.b));
            float texMin = min(albedo.r, min(albedo.g, albedo.b));
            float texSat = (texMax > 1e-4) ? ((texMax - texMin) / texMax) : 0.0;
            bool isWarmDirt = (albedo.r > albedo.g * 1.045) && (albedo.g >= albedo.b * 0.95);
            float tintMask = ((pbrFlags & 16u) != 0u) ? (isWarmDirt ? 0.0 : (1.0 - smoothstep(0.10, 0.26, texSat))) : 1.0;
            albedo *= mix(vec3(1.0), chroma, tintMask) * mix(0.86, 1.0, sqrt(clamp(maxC, 0.0, 1.0)));
        } else {
            // Neutral grayscale MC directional/AO shading: keep gentle AO only, let PBR/RT handle lighting!
            albedo *= mix(0.86, 1.0, sqrt(clamp(maxC, 0.0, 1.0)));
        }

        if (!isDhRaster && hitDist < 48.0) {
            float toksvigVar = 0.0;
            if ((pbrFlags & 32u) != 0u) {
                vec3 rawN = textureGrad(BlockNormalTextures, vec3(uv, physSlice), dUdx, dUdy).rgb * 2.0 - 1.0;
                float nLen = clamp(length(rawN), 0.20, 1.0);
                toksvigVar = clamp((1.0 - nLen) / max(nLen, 0.25), 0.0, 0.35);
                shadingN = normalize(T * rawN.x + B * rawN.y + geomN * max(0.18, rawN.z));
            }
            if ((pbrFlags & 64u) != 0u) {
                ao = clamp(textureGrad(BlockAoTextures, vec3(uv, physSlice), dUdx, dUdy).r, 0.25, 1.0);
            }
            if ((pbrFlags & 256u) != 0u) {
                vec3 rhg = textureGrad(BlockRHGSBMTextures, vec3(uv, physSlice), dUdx, dUdy).rgb;
                // Exact RHGSBM smoothness floor 0.012 -> G=255 becomes a razor-sharp mirror!
                float baseR = clamp(1.0 - rhg.g, 0.012, 1.0);
                float tokW = smoothstep(0.03, 0.14, baseR);
                roughness = clamp(sqrt(baseR * baseR + toksvigVar * tokW * 0.25), 0.012, 1.0);
                metalness = clamp(rhg.b, 0.0, 1.0);
            }
        } else {
            roughness = 0.82;
        }
        // Reflection-safe shading normal (Blender Cycles ensure_valid_reflection): prevents pitch-black grazing faces!
        vec3 gV = normalize(viewW);
        vec3 refR = 2.0 * dot(shadingN, gV) * shadingN - gV;
        float rThresh = min(0.9 * max(dot(geomN, gV), 0.0), 0.01);
        if (dot(geomN, refR) < rThresh || dot(shadingN, gV) <= 0.01) {
            vec3 rValid = normalize(refR + geomN * (rThresh - dot(geomN, refR) + 0.025));
            vec3 hFix = gV + rValid;
            if (dot(hFix, hFix) > 1e-6) {
                vec3 fixedN = normalize(hFix);
                shadingN = (dot(fixedN, geomN) > 0.05) ? fixedN : geomN;
            } else {
                shadingN = geomN;
            }
        }
    } else if (isDhRaster) {
        albedo = jzSrgbToLinear(inColor.rgb);
        alpha = 1.0;
        roughness = 0.84;
    } else {
        vec4 texColor = textureGrad(uBlockAtlas, inUv, dUdx, dUdy);
        albedo = jzSrgbToLinear(texColor.rgb * inColor.rgb);
        alpha = texColor.a * inColor.a;
    }

    if (alpha < 0.5) {
        discard;
    }

    // Analytical Screen-Space Motion Vector (prevUV - currUV) for Zero-Ghosting Reprojection & XeSS/DLSS
    vec2 motionUv = vec2(0.0);
    if (scene.dimFlags.w > 0.5 && abs(inCurrClipPos.w) > 1e-5 && abs(inPrevClipPos.w) > 1e-5) {
        vec2 currNdc = inCurrClipPos.xy / inCurrClipPos.w;
        vec2 prevNdc = inPrevClipPos.xy / inPrevClipPos.w;
        vec2 currUv = vec2(currNdc.x * 0.5 + 0.5, 0.5 - currNdc.y * 0.5);
        vec2 prevUv = vec2(prevNdc.x * 0.5 + 0.5, 0.5 - prevNdc.y * 0.5);
        vec2 mv = prevUv - currUv;
        motionUv = all(equal(mv, mv)) ? clamp(mv, vec2(-1.0), vec2(1.0)) : vec2(0.0);
    }

    // Lossless FP16 exact integer packing (0..511 are 100% exact in IEEE-754 half precision!):
    //   bit 8      = emissiveHint (0 or 1)
    //   bits 7..4  = Minecraft blockLight (0..15)
    //   bits 3..0  = Minecraft skyLight   (0..15)
    uint eBit = ((pbrFlags & 8u) != 0u && !isDhRaster) ? 1u : 0u;
    uint b4 = isDhRaster ? 0u : uint(clamp(round(inBlockSkyLight.x * 15.0), 0.0, 15.0));
    uint s4 = isDhRaster ? 15u : uint(clamp(round(inBlockSkyLight.y * 15.0), 0.0, 15.0));
    float packedLightEmit = float(eBit * 256u + b4 * 16u + s4);

    // Pack exact integer metadata into FP32 outGbufWorldPosValid.w (always >= 1.0 for valid hits!):
    //   bit 0 (1):   valid raster hit
    //   bit 1 (2):   isDhRaster
    //   bits 4..2:   cardinal geometric normal (1=+Y, 2=-Y, 3=+Z, 4=-Z, 5=+X, 6=-X, 7=oblique/cross)
    //   bit 5 (32):  isFoliage (PBR_FLAG_AAA_FOLIAGE_SSS 16384u or PBR_FLAG_FOLIAGE_TINT 16u)
    uint dirCode = 7u;
    if (geomN.y > 0.95)       dirCode = 1u;
    else if (geomN.y < -0.95) dirCode = 2u;
    else if (geomN.z > 0.95)  dirCode = 3u;
    else if (geomN.z < -0.95) dirCode = 4u;
    else if (geomN.x > 0.95)  dirCode = 5u;
    else if (geomN.x < -0.95) dirCode = 6u;
    uint foliageBit = (!isDhRaster && ((pbrFlags & (16384u | 16u)) != 0u) && (pbrFlags & 1024u) != 0u) ? 32u : 0u;
    // Also mark non-cutout botanical tags explicitly marked with PBR_FLAG_AAA_FOLIAGE_SSS (16384u)
    if (!isDhRaster && (pbrFlags & 16384u) != 0u) {
        foliageBit = 32u;
    }
    uint packedPosMeta = 1u | (isDhRaster ? 2u : 0u) | (dirCode << 2u) | foliageBit;

    outGbufAlbedoAo = vec4(max(albedo, vec3(0.0)), ao);
    outGbufNormalRough = vec4(normalize(shadingN), roughness);
    outGbufMotionMetal = vec4(motionUv, metalness, packedLightEmit);
    outGbufWorldPosValid = vec4(inWorldPos, float(packedPosMeta));
}
