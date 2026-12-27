#version 460
#extension GL_EXT_ray_tracing : require
#extension GL_GOOGLE_include_directive : enable

#include "common.glsl"

hitAttributeEXT vec2 attribs;

layout(location = 0) rayPayloadInEXT HitPayload prd;
layout(location = 1) rayPayloadEXT ShadowPayload shadowPrd;

// =============================================================================
// 1. PURE 16-BIT ALU GEOMETRY, BONE & TANGENT BASIS EVALUATION
// =============================================================================

struct DecodedSurface16 {
    f16vec3 geomNormal16;
    f16vec3 tangent16;
    f16vec3 bitangent16;
    f16vec2 uv16;
    vec2    uv32;
    vec3    vertexColor;
    float   blockLightNorm;
    float   skyLightNorm;
    uint    ktx2FaceSlice;
    uint    ktx2SharedPhys;
    uint    ktx2PbrFlags;
    uint cornerEdgeMask; // bits[3:0]: u=0(1), u=1(2), v=0(4), v=1(8) true 90-degree cube corners for seamless edge stitching
};

// Builds an orthonormal tangent/bitangent basis aligned with Minecraft cube face UV projection on FP16 ALUs
// Matches exact Minecraft face UV directions (+U left->right looking at face, +V top->bottom)
void buildCubeFaceTangentBasis16(f16vec3 n16, out f16vec3 tangent16, out f16vec3 bitangent16) {
    f16vec3 absN = abs(n16);
    if (absN.x > float16_t(0.5)) {
        tangent16   = (n16.x > float16_t(0.0)) ? f16vec3(0.0, 0.0, -1.0) : f16vec3(0.0, 0.0, 1.0);
        bitangent16 = f16vec3(0.0, -1.0, 0.0);
    } else if (absN.z > float16_t(0.5)) {
        tangent16   = (n16.z > float16_t(0.0)) ? f16vec3(1.0, 0.0, 0.0) : f16vec3(-1.0, 0.0, 0.0);
        bitangent16 = f16vec3(0.0, -1.0, 0.0);
    } else {
        tangent16   = f16vec3(1.0, 0.0, 0.0);
        bitangent16 = (n16.y > float16_t(0.0)) ? f16vec3(0.0, 0.0, 1.0) : f16vec3(0.0, 0.0, -1.0);
    }
}

// Planar UV projection for voxel cube faces in FP16 unit domain
f16vec2 computeCubeFaceUV16(vec3 worldPos, f16vec3 geomNormal16) {
    vec3 fracPos = fract(worldPos);
    f16vec3 fp16 = f16vec3(fracPos);
    f16vec3 absN = abs(geomNormal16);
    if (absN.x > float16_t(0.5)) {
        float16_t u = (geomNormal16.x > float16_t(0.0)) ? (float16_t(1.0) - fp16.z) : fp16.z;
        return f16vec2(u, float16_t(1.0) - fp16.y);
    } else if (absN.z > float16_t(0.5)) {
        float16_t u = (geomNormal16.z > float16_t(0.0)) ? fp16.x : (float16_t(1.0) - fp16.x);
        return f16vec2(u, float16_t(1.0) - fp16.y);
    } else {
        float16_t v = (geomNormal16.y > float16_t(0.0)) ? fp16.z : (float16_t(1.0) - fp16.z);
        return f16vec2(fp16.x, v);
    }
}

// Evaluates vertex/bone geometry strictly on 16-bit FP16 ALUs from either BDA PackedModelVertex16 or analytical voxel
DecodedSurface16 evaluateGeometryFP16(GeometryInstanceRecord rec, vec3 worldPos, f16vec2 bary16) {
    DecodedSurface16 surf;

    // Construct 16-bit Bone Rotation Matrix from instance record
    f16mat3 boneRot16 = f16mat3(
        rec.boneRotRow0AndPivotX.xyz,
        rec.boneRotRow1AndPivotY.xyz,
        rec.boneRotRow2AndPivotZ.xyz
    );
    float16_t detCheck = dot(boneRot16[0], boneRot16[0]) + dot(boneRot16[1], boneRot16[1]) + dot(boneRot16[2], boneRot16[2]);
    if (detCheck < float16_t(0.001)) {
        boneRot16 = f16mat3(
            f16vec3(1.0, 0.0, 0.0),
            f16vec3(0.0, 1.0, 0.0),
            f16vec3(0.0, 0.0, 1.0)
        );
    }

    surf.vertexColor    = vec3(1.0);
    surf.blockLightNorm = 0.0;
    surf.skyLightNorm   = 1.0;
    surf.ktx2FaceSlice  = 0u;
    surf.ktx2SharedPhys = 0u;
    surf.ktx2PbrFlags   = 0u;
    surf.cornerEdgeMask = 0u;

    bool hasExactTriBasis = false;
    uint pbrFlags = rec.materialInfo.y & 0xFFFFu;

    if (rec.vertexBufferBDA != 0ul) {
        uint i0 = uint(gl_PrimitiveID) * 3u;
        uint i1 = i0 + 1u;
        uint i2 = i0 + 2u;
        if (rec.indexBufferBDA != 0ul) {
            ModelIndexBuffer ibuf = ModelIndexBuffer(rec.indexBufferBDA);
            i0 = ibuf.indices[i0];
            i1 = ibuf.indices[i1];
            i2 = ibuf.indices[i2];
        }

        float w0 = 1.0 - float(bary16.x) - float(bary16.y);
        float w1 = float(bary16.x);
        float w2 = float(bary16.y);

        if ((pbrFlags & PBR_FLAG_IS_ENTITY_PART) == 0u) {
            ChunkVertex32Buffer cbuf = ChunkVertex32Buffer(rec.vertexBufferBDA);
            PackedChunkVertex32 v0 = cbuf.vertices[i0];
            PackedChunkVertex32 v1 = cbuf.vertices[i1];
            PackedChunkVertex32 v2 = cbuf.vertices[i2];

            f16vec3 interpNormal16 = f16BarycentricLerp3(v0.normalAndUvV16.xyz, v1.normalAndUvV16.xyz, v2.normalAndUvV16.xyz, bary16);
            f16vec3 rotatedNormal16 = boneRot16 * interpNormal16;
            f16vec3 worldNorm16 = f16vec3(normalize(gl_ObjectToWorldEXT * vec4(vec3(rotatedNormal16), 0.0)));
            surf.geomNormal16 = f16RenormalizeUnit(worldNorm16);

            surf.uv32 = v0.uv32 * w0 + v1.uv32 * w1 + v2.uv32 * w2;
            surf.uv16 = f16vec2(surf.uv32);

            // Compute exact world-space tangent basis directly from triangle positions & UVs (handles all faces & rotations)
            vec3 dp1  = vec3(v1.posAndUvU16.xyz) - vec3(v0.posAndUvU16.xyz);
            vec3 dp2  = vec3(v2.posAndUvU16.xyz) - vec3(v0.posAndUvU16.xyz);
            vec2 duv1 = v1.uv32 - v0.uv32;
            vec2 duv2 = v2.uv32 - v0.uv32;
            float uvDet = duv1.x * duv2.y - duv2.x * duv1.y;
            if (abs(uvDet) > 1e-7) {
                float invDet = 1.0 / uvDet;
                vec3 objT = (dp1 * duv2.y - dp2 * duv1.y) * invDet;
                vec3 objB = (dp2 * duv1.x - dp1 * duv2.x) * invDet;
                if (dot(objT, objT) > 1e-6 && dot(objB, objB) > 1e-6) {
                    vec3 wN = vec3(surf.geomNormal16);
                    vec3 wT = (gl_ObjectToWorldEXT * vec4(vec3(boneRot16 * f16vec3(normalize(objT))), 0.0)).xyz;
                    vec3 wB = (gl_ObjectToWorldEXT * vec4(vec3(boneRot16 * f16vec3(normalize(objB))), 0.0)).xyz;
                    wT -= wN * dot(wT, wN);
                    wB -= wN * dot(wB, wN);
                    if (dot(wT, wT) > 1e-5 && dot(wB, wB) > 1e-5) {
                        surf.tangent16   = f16RenormalizeUnit(f16vec3(normalize(wT)));
                        surf.bitangent16 = f16RenormalizeUnit(f16vec3(normalize(wB)));
                        hasExactTriBasis = true;
                    }
                }
            }

            // Decode per-vertex RGBA8 biome tint + face shading on packed FP16 ALUs (sRGB -> linear)
            const float16_t inv255_16 = float16_t(1.0 / 255.0);
            f16vec3 c0_16 = f16vec3(float16_t(v0.packedColor & 0xFFu), float16_t((v0.packedColor >> 8u) & 0xFFu), float16_t((v0.packedColor >> 16u) & 0xFFu)) * inv255_16;
            f16vec3 c1_16 = f16vec3(float16_t(v1.packedColor & 0xFFu), float16_t((v1.packedColor >> 8u) & 0xFFu), float16_t((v1.packedColor >> 16u) & 0xFFu)) * inv255_16;
            f16vec3 c2_16 = f16vec3(float16_t(v2.packedColor & 0xFFu), float16_t((v2.packedColor >> 8u) & 0xFFu), float16_t((v2.packedColor >> 16u) & 0xFFu)) * inv255_16;
            f16vec3 cLerp16 = clamp(f16BarycentricLerp3(c0_16, c1_16, c2_16, bary16), f16vec3(float16_t(0.0)), f16vec3(float16_t(1.0)));
            surf.vertexColor = jzSrgbToLinear(vec3(cLerp16));

            // Decode per-vertex UV2 Minecraft lightmap on packed f16vec2 ALUs (blockLight + skyLight simultaneously!)
            const float16_t inv240_16 = float16_t(1.0 / 240.0);
            f16vec2 lm0_16 = f16vec2(float16_t(v0.packedLight & 0xFFu), float16_t((v0.packedLight >> 16u) & 0xFFu)) * inv240_16;
            f16vec2 lm1_16 = f16vec2(float16_t(v1.packedLight & 0xFFu), float16_t((v1.packedLight >> 16u) & 0xFFu)) * inv240_16;
            f16vec2 lm2_16 = f16vec2(float16_t(v2.packedLight & 0xFFu), float16_t((v2.packedLight >> 16u) & 0xFFu)) * inv240_16;
            f16vec2 lm16 = clamp(f16BarycentricLerp2(lm0_16, lm1_16, lm2_16, bary16), f16vec2(float16_t(0.0)), f16vec2(float16_t(1.0)));
            surf.blockLightNorm = float(lm16.x);
            surf.skyLightNorm   = float(lm16.y);
            surf.ktx2FaceSlice  = uint(round(max(0.0, float(v0.posAndUvU16.w))));
            surf.ktx2SharedPhys = uint(round(max(0.0, float(v0.normalAndUvV16.w))));
            surf.ktx2PbrFlags   = ((v0.packedLight >> 8u) & 0xFFu) | (((v0.packedLight >> 24u) & 0xFFu) << 8u);
uint edgeTagByte = (v0.packedColor >> 24u) & 0xFFu;
surf.cornerEdgeMask = ((edgeTagByte & 0xF0u) == 0xA0u) ? (edgeTagByte & 0x0Fu): 0u;
        } else {
            ModelVertex16Buffer vbuf = ModelVertex16Buffer(rec.vertexBufferBDA);
            PackedModelVertex16 v0 = vbuf.vertices[i0];
            PackedModelVertex16 v1 = vbuf.vertices[i1];
            PackedModelVertex16 v2 = vbuf.vertices[i2];

            f16vec3 interpNormal16 = f16BarycentricLerp3(v0.normalAndUv.xyz, v1.normalAndUv.xyz, v2.normalAndUv.xyz, bary16);
            f16vec3 rotatedNormal16 = boneRot16 * interpNormal16;
            // Use inverse-transpose (transpose(mat3(gl_WorldToObjectEXT))) so non-uniform/mirrored bone scales never skew normals
            vec3 worldNorm32 = normalize(transpose(mat3(gl_WorldToObjectEXT)) * vec3(rotatedNormal16));
            // Flip backfacing entity bone quads toward incoming ray to eliminate dark self-shadowing stripes
            if (dot(worldNorm32, -gl_WorldRayDirectionEXT) < 0.0) {
                worldNorm32 = -worldNorm32;
            }
            surf.geomNormal16 = f16RenormalizeUnit(f16vec3(worldNorm32));

            f16vec2 uv0 = f16vec2(clamp(v0.posAndScale.w, float16_t(0.0), float16_t(1.0)), clamp(v0.normalAndUv.w, float16_t(0.0), float16_t(1.0)));
            f16vec2 uv1 = f16vec2(clamp(v1.posAndScale.w, float16_t(0.0), float16_t(1.0)), clamp(v1.normalAndUv.w, float16_t(0.0), float16_t(1.0)));
            f16vec2 uv2 = f16vec2(clamp(v2.posAndScale.w, float16_t(0.0), float16_t(1.0)), clamp(v2.normalAndUv.w, float16_t(0.0), float16_t(1.0)));
            surf.uv16 = f16BarycentricLerp2(uv0, uv1, uv2, bary16);
            surf.uv32 = vec2(surf.uv16);

            // Derive exact UV-aligned world-space tangent/bitangent for rotated entity bones & dynamic 3D ropes
            vec3 dp1  = vec3(v1.posAndScale.xyz) - vec3(v0.posAndScale.xyz);
            vec3 dp2  = vec3(v2.posAndScale.xyz) - vec3(v0.posAndScale.xyz);
            vec2 duv1 = vec2(uv1) - vec2(uv0);
            vec2 duv2 = vec2(uv2) - vec2(uv0);
            float uvDet = duv1.x * duv2.y - duv2.x * duv1.y;
            if (abs(uvDet) > 1e-7) {
                float invDet = 1.0 / uvDet;
                vec3 objT = (dp1 * duv2.y - dp2 * duv1.y) * invDet;
                vec3 objB = (dp2 * duv1.x - dp1 * duv2.x) * invDet;
                if (dot(objT, objT) > 1e-6 && dot(objB, objB) > 1e-6) {
                    vec3 wN = vec3(surf.geomNormal16);
                    vec3 wT = (gl_ObjectToWorldEXT * vec4(vec3(boneRot16 * f16vec3(normalize(objT))), 0.0)).xyz;
                    vec3 wB = (gl_ObjectToWorldEXT * vec4(vec3(boneRot16 * f16vec3(normalize(objB))), 0.0)).xyz;
                    wT -= wN * dot(wT, wN);
                    wB -= wN * dot(wB, wN);
                    if (dot(wT, wT) > 1e-5 && dot(wB, wB) > 1e-5) {
                        surf.tangent16   = f16RenormalizeUnit(f16vec3(normalize(wT)));
                        surf.bitangent16 = f16RenormalizeUnit(f16vec3(normalize(wB)));
                        hasExactTriBasis = true;
                    }
                }
            }

uint entLight = rec.materialInfo.z & 0xFFFFu;
surf.blockLightNorm = clamp(float(entLight & 0xFFu) / 240.0, 0.0, 1.0);
surf.skyLightNorm = clamp(float((entLight >> 8u) & 0xFFu) / 240.0, 0.0, 1.0);
        }
    } else {
        vec3 localPos = fract(worldPos + vec3(0.0001)) - vec3(0.5);
        vec3 absP = abs(localPos);
        f16vec3 faceN16;
        if (absP.x >= absP.y && absP.x >= absP.z) {
            faceN16 = f16vec3(sign(localPos.x), 0.0, 0.0);
        } else if (absP.y >= absP.x && absP.y >= absP.z) {
            faceN16 = f16vec3(0.0, sign(localPos.y), 0.0);
        } else {
            faceN16 = f16vec3(0.0, 0.0, sign(localPos.z));
        }
        surf.geomNormal16 = f16RenormalizeUnit(boneRot16 * faceN16);
        surf.uv16 = computeCubeFaceUV16(worldPos, surf.geomNormal16);
        surf.uv32 = vec2(surf.uv16);
    }

    if (!hasExactTriBasis) {
        buildCubeFaceTangentBasis16(surf.geomNormal16, surf.tangent16, surf.bitangent16);
    }
    return surf;
}

// =============================================================================
// 2. 6-FACE DIRECTIONAL 5-CHANNEL AUTO-PBR SAMPLING + POM + REHAB FALLBACK
// =============================================================================

struct PbrMaterialSample {
    vec3  albedo;
    float alpha;
    vec3  worldNormal;
    vec3  worldTangent;
    vec3  worldBitangent;
    float ao;
    float edge;
    float height;
    float roughness;
    float metalness;
    float pomShadow;
    float pomWorldOffset;
    bool  isWater;
    vec3  waterTint;
    uint  emissiveSliceId;
    bool  is5ChEmissive;
    vec2  emissiveUv;
};

// Screen-Space Resolution-Adaptive Ray Cone LOD (Ray Tracing Gems Ch. 20 + FHD/QHD/UHD pixel footprint):
// Dynamically scales mip pyramid utilization with active viewport resolution, FOV, grazing NdotV,
// render distance, user Base Mip ceiling (1024px..16px), and bounce depth — zero fixed near cutoffs.
float computeRayConeLod(float hitDist, float NdotV, float texelsPerBlock, float maxMipLod, uint bounceIndex) {
    float baseResMip = getBaseTextureMip();
    float screenW = max(1.0, camera.mipAdaptiveParams.x > 1.0 ? camera.mipAdaptiveParams.x : float(camera.screenDim.x));
    float screenH = max(1.0, camera.mipAdaptiveParams.y > 1.0 ? camera.mipAdaptiveParams.y : float(camera.screenDim.y));
    float renderDist = max(32.0, camera.mipAdaptiveParams.z);
    float tanHalfFovY = clamp(camera.mipAdaptiveParams.w > 0.05 ? camera.mipAdaptiveParams.w : abs(camera.projInverse[1][1]), 0.25, 2.5);
    float aspect = clamp(screenW / screenH, 0.5, 4.0);
    float pixelPitchRad = (2.0 * tanHalfFovY) / sqrt(screenH * (screenW / aspect));
    float coneFootprintWorld = (hitDist * pixelPitchRad) / max(0.18, NdotV);
    float effTexels = max(16.0, texelsPerBlock * exp2(-baseResMip));
    float projectedLod = log2(max(1.0, coneFootprintWorld * effTexels));
    float distPyramidRamp = clamp(hitDist / renderDist, 0.0, 1.0) * 1.25;
    float bounceBias = float(bounceIndex) * 1.5;
    return clamp(baseResMip + projectedLod + distPyramidRamp + bounceBias + getMipLodBias(), baseResMip, max(baseResMip, maxMipLod));
}

// True Resolution-Adaptive Ray-Cone tangent-space differentials for hardware VkSampler Anisotropic Filtering
void computeRayConeGradients(float hitDist, vec3 V, vec3 geomN, vec3 T, vec3 B, uint bounceIndex,
                             out vec2 dUVdx, out vec2 dUVdy) {
#if JZ_ENABLE_AF == 0
    dUVdx = vec2(0.0);
    dUVdy = vec2(0.0);
    return;
#endif
    float screenW = max(1.0, camera.mipAdaptiveParams.x > 1.0 ? camera.mipAdaptiveParams.x : float(camera.screenDim.x));
float screenH = max(1.0, camera.mipAdaptiveParams.y > 1.0 ? camera.mipAdaptiveParams.y : float(camera.screenDim.y));
float tanHalfFovY = clamp(camera.mipAdaptiveParams.w > 0.05 ? camera.mipAdaptiveParams.w : abs(camera.projInverse[1][1]), 0.25, 2.5);
float resNorm = sqrt(max(1.0, screenW * screenH)) / sqrt(1920.0 * 1080.0);
float coneRadius = hitDist * ((2.0 * tanHalfFovY) / screenH) * clamp(1.0 / max(0.5, sqrt(resNorm)), 0.65, 1.35);
    vec3 upRef = (abs(V.y) < 0.99) ? vec3(0.0, 1.0, 0.0) : vec3(1.0, 0.0, 0.0);
    vec3 rx = normalize(cross(upRef, V));
    vec3 ry = normalize(cross(V, rx));
    float denom = max(0.12, abs(dot(V, geomN)));
    vec3 pX = (rx - V * (dot(rx, geomN) / denom)) * coneRadius;
    vec3 pY = (ry - V * (dot(ry, geomN) / denom)) * coneRadius;
float distRampScale = 1.0 + clamp(hitDist / max(32.0, camera.mipAdaptiveParams.z), 0.0, 1.0) * 0.65;
float biasScale = exp2(clamp(getMipLodBias(), -1.5, 1.5) + float(bounceIndex) * 1.25) * distRampScale;
    if (getTexFilterMode() == 0u) {
        biasScale *= 0.20;
    }
    dUVdx = vec2(dot(pX, T), dot(pX, B)) * biasScale;
    dUVdy = vec2(dot(pY, T), dot(pY, B)) * biasScale;
}

// Clamps POM ray UVs strictly against exposed 90-degree cube corners within the unit block tile
// so both 1x1 faces AND macro-greedy WxH tiled quads keep hardware REPEAT intact without stretching!
vec2 clampUvToExposedCorners(vec2 sampleUV, vec2 tileBase, uint cornerEdgeMask) {
    vec2 localUV = sampleUV - tileBase;
    if ((cornerEdgeMask & 1u) != 0u) localUV.x = max(0.001, localUV.x);
    if ((cornerEdgeMask & 2u) != 0u) localUV.x = min(0.999, localUV.x);
    if ((cornerEdgeMask & 4u) != 0u) localUV.y = max(0.001, localUV.y);
    if ((cornerEdgeMask & 8u) != 0u) localUV.y = min(0.999, localUV.y);
    return tileBase + localUV;
}

float sampleStitchedHeight(vec2 sampleUV, vec2 tileBase, float physicsSlice, float sampleMip, uint cornerEdgeMask, float bevelW) {
    vec2 clampedUV = clampUvToExposedCorners(sampleUV, tileBase, cornerEdgeMask);
    float rawH = textureLod(BlockRHGSBMTextures, vec3(clampedUV, physicsSlice), sampleMip).r;
    if (cornerEdgeMask == 0u) {
        return rawH;
    }
    vec2 localClamped = clampedUV - tileBase;
    float cornerDist = 1.0;
    if ((cornerEdgeMask & 1u) != 0u) cornerDist = min(cornerDist, clamp(localClamped.x, 0.0, 1.0));
    if ((cornerEdgeMask & 2u) != 0u) cornerDist = min(cornerDist, clamp(1.0 - localClamped.x, 0.0, 1.0));
    if ((cornerEdgeMask & 4u) != 0u) cornerDist = min(cornerDist, clamp(localClamped.y, 0.0, 1.0));
    if ((cornerEdgeMask & 8u) != 0u) cornerDist = min(cornerDist, clamp(1.0 - localClamped.y, 0.0, 1.0));
    float edgeStitch = smoothstep(0.0, bevelW, cornerDist);
    return mix(0.5, rawH, edgeStitch);
}

// 50%-Centered Real-World Heightmap Relief / Parallax Occlusion Mapping (Materialize RHGSBM.r):
//   - h == 0.50 (50% gray):  EXACTLY flush with the Minecraft block bounding box face (displacement = 0)
//   - h <  0.50 (<50% dark): Recessed INWARD below the block bounding box (valleys / mortar / cracks)
//   - h >  0.50 (>50% light): Protruding OUTWARD above the block bounding box (3D raised peaks / sculpted bevels)
// Watertight across 90-degree cube edges via cornerEdgeMask; fast linear + binary-refinement raymarch.
vec2 applyParallaxOcclusionMapping(vec2 uv, float physicsSlice, vec3 viewDirTS, vec3 lightDirTS,
                                   float lod, float distFade, uint cornerEdgeMask,
                                   out float outPomShadow, out vec3 outPatchNormalTS,
                                   out bool outHitSteepWall, out float outWorldOffset) {
    outPomShadow     = 1.0;
    outPatchNormalTS = vec3(0.0, 0.0, 1.0);
    outHitSteepWall  = false;
    outWorldOffset   = 0.0;

    uint pomQual = getPomQuality();
    if (pomQual == 0u) {
        return uv;
    }

    float vz          = abs(viewDirTS.z);
    float angleTaper = smoothstep(0.08, 0.28, vz);
    float heightDepth = getPomHeightDepth() * distFade * angleTaper;
    if (heightDepth <= 1e-4) {
        return uv;
    }

    int numLevels = max(1, textureQueryLevels(BlockRHGSBMTextures));
    float baseMip = getBaseTextureMip();
    // Neutralize negative DLSS/XeSS upscale mip bias and keep heightfield search march L2-cache resident
    float unbiasLod = lod - min(0.0, getMipLodBias());
    float sampleMip = clamp(max(unbiasLod + 0.5, 1.0), baseMip, float(numLevels - 1));
    float bevelW = clamp(heightDepth * 1.10, 0.032, 0.13);

    // Full UV shift across height domain h in [1.0 (peak +0.5*depth) .. 0.0 (valley -0.5*depth)]
    vec2 dirUV = vec2(-viewDirTS.x, -viewDirTS.y) * (heightDepth / max(vz, 0.28));
    // Cap maximum grazing parallax span so a single step never leaps dozens of texels across steep slopes
    float maxShift = max(0.08, heightDepth * 3.0) * distFade;
    float shiftLen = length(dirUV);
    if (shiftLen > maxShift) {
        dirUV *= (maxShift / shiftLen);
    }

    // 50%-CENTERED ENVELOPE:
    vec2 tileBase = floor(uv);
    vec2 uvTop = uv - dirUV * 0.5;

    // Angle-, distance- & L2-cache-friendly linear steps (final albedo/normal stay crisp full MIP!)
    int maxLinSteps = (pomQual >= 3u) ? 16 : ((pomQual == 2u) ? 10 : 6);
    int minLinSteps = (pomQual >= 3u) ? 8 : ((pomQual == 2u) ? 5 : 4);
    float baseLin   = mix(float(maxLinSteps), float(minLinSteps), clamp(vz, 0.0, 1.0));
    int linearSteps = max(4, int(mix(4.0, baseLin, clamp(distFade, 0.0, 1.0))));
    int binarySteps = 2;
    int shadowSteps = (pomQual >= 3u) ? 2 : 1;

    float dt    = 1.0 / float(linearSteps);
    // Avoid per-frame temporal blue-noise dither when TAA/DLSS/XeSS is active to prevent temporal layer slicing
    float dither = isTaaEnabled() ? 0.5 : spatioTemporalBlueNoise1D(uvec2(gl_LaunchIDEXT.xy), camera.screenDim.z * 5u + 13u);
    float tPrev = 0.0;
    float tCurr = 0.0;
    float hPrev = sampleStitchedHeight(uvTop, tileBase, physicsSlice, sampleMip, cornerEdgeMask, bevelW);
    float hCurr = hPrev;
    float rayHPrev = 1.0;
    bool  hit   = (hPrev >= 1.0 - 1e-4);

    if (!hit) {
        for (int i = 1; i <= linearSteps; ++i) {
            tCurr = clamp((float(i) - 0.5 + dither) * dt, 0.0, 1.0);
            float rayH = 1.0 - tCurr;
            hCurr = sampleStitchedHeight(uvTop + dirUV * tCurr, tileBase, physicsSlice, sampleMip, cornerEdgeMask, bevelW);
            if (hCurr >= rayH) {
                hit = true;
                break;
            }
            tPrev = tCurr;
            hPrev = hCurr;
            rayHPrev = rayH;
        }
    }

    float tHit = hit ? tCurr : 1.0;
    float hitH = clamp(1.0 - tHit, 0.0, 1.0);

    // Binary search + exact secant interpolation eliminates 2D contour stepping across 8-bit heightfields
    if (hit && tCurr > tPrev) {
        float lo = tPrev;
        float hi = tCurr;
        float loDiff = hPrev - rayHPrev;
        float hiDiff = hCurr - (1.0 - tCurr);
        for (int b = 0; b < binarySteps; ++b) {
            float denom = hiDiff - loDiff;
            float fracSec = (abs(denom) > 1e-4) ? clamp(-loDiff / denom, 0.15, 0.85) : 0.5;
            float mid  = mix(lo, hi, fracSec);
            float rayH = 1.0 - mid;
            float hMid = sampleStitchedHeight(uvTop + dirUV * mid, tileBase, physicsSlice, sampleMip, cornerEdgeMask, bevelW);
            float diffM = hMid - rayH;
            if (diffM >= 0.0) {
                hi = mid;
                hiDiff = diffM;
                hitH = hMid;
            } else {
                lo = mid;
                loDiff = diffM;
            }
        }
        float finalDen = hiDiff - loDiff;
        float finalSec = (abs(finalDen) > 1e-4) ? clamp(-loDiff / finalDen, 0.0, 1.0) : 0.5;
        tHit = mix(lo, hi, finalSec);
        hitH = clamp(1.0 - tHit, 0.0, 1.0);
    }

    vec2 pomUV = clampUvToExposedCorners(uvTop + dirUV * tHit, tileBase, cornerEdgeMask);
    // Signed 3D world offset relative to Minecraft block bounding box:
    outWorldOffset = (hitH - 0.5) * heightDepth;

    // Smoothed 2-texel continuous finite-difference normal prevents 8-bit contour card banding
    ivec2 hDim = max(textureSize(BlockRHGSBMTextures, int(sampleMip)).xy, ivec2(16));
    vec2  texStep = 1.5 / vec2(hDim);
    float hR = sampleStitchedHeight(pomUV + vec2(texStep.x, 0.0), tileBase, physicsSlice, sampleMip, cornerEdgeMask, bevelW);
    float hL = sampleStitchedHeight(pomUV - vec2(texStep.x, 0.0), tileBase, physicsSlice, sampleMip, cornerEdgeMask, bevelW);
    float hD = sampleStitchedHeight(pomUV + vec2(0.0, texStep.y), tileBase, physicsSlice, sampleMip, cornerEdgeMask, bevelW);
    float hU = sampleStitchedHeight(pomUV - vec2(0.0, texStep.y), tileBase, physicsSlice, sampleMip, cornerEdgeMask, bevelW);
    float slopeScale = float(hDim.x) * heightDepth * 0.38;
    outPatchNormalTS = normalize(vec3(-(hR - hL) * slopeScale, -(hD - hU) * slopeScale, 1.0));
    outHitSteepWall = (abs(hitH - 0.5) > 0.015) || (length(outPatchNormalTS.xy) > 0.08);

    // Crisp Heightfield Horizon Self-Shadowing toward Sun (lightDirTS): skip past mid-fade or Low POM
    if (pomQual >= 2u && distFade >= 0.45 && lightDirTS.z > 0.05 && hitH < 0.98) {
        vec2 sunUVSpan = (lightDirTS.xy / max(lightDirTS.z, 0.24)) * heightDepth * (1.0 - hitH);
        float shadow = 1.0;
        for (int s = 1; s <= shadowSteps; ++s) {
            float fracS = float(s) / float(shadowSteps);
            vec2  sUV   = pomUV + sunUVSpan * fracS;
            float rayH  = mix(hitH, 1.0, fracS);
            float surfH = sampleStitchedHeight(sUV, tileBase, physicsSlice, sampleMip, cornerEdgeMask, bevelW);
            float occ   = surfH - rayH;
            if (occ > 0.010) {
                float penumbra = clamp(1.0 - (occ * 4.5) / max(fracS, 0.18), 0.15, 1.0);
                shadow = min(shadow, penumbra);
            }
        }
        outPomShadow = mix(1.0, shadow, distFade);
    }

    return pomUV;
}

void rehabGenerateMapsFromBindless(uint texId, vec2 uv, float lod, vec2 dUVdx, vec2 dUVdy, bool isEntityPart,
                                   out vec3 outAlbedo, out float outAlpha, out vec3 outTangentNormal,
                                   out float outAo, out float outEdge,
                                   out float outHeight, out float outRoughness, out float outMetalness) {
    ivec2 texDim = max(textureSize(globalTextures[nonuniformEXT(texId)], 0), ivec2(16));
    vec2 pixelSize = 1.0 / vec2(texDim);

#if JZ_ENABLE_AF != 0
    // For single-mip packed Minecraft atlases (blocks.png-atlas), cap hardware AF gradient footprint
    // to ~1.25 texels so grazing angles never bleed across neighbor sprite borders into white/snow tiles.
    bool isSingleMipAtlas = (textureQueryLevels(globalTextures[nonuniformEXT(texId)]) <= 1);
    vec2 maxGradAtlas = isSingleMipAtlas ? (1.25 / vec2(texDim)) : vec2(0.015);
    vec2 dUVdxAtlas = clamp(dUVdx * (16.0 / vec2(texDim)), -maxGradAtlas, maxGradAtlas);
    vec2 dUVdyAtlas = clamp(dUVdy * (16.0 / vec2(texDim)), -maxGradAtlas, maxGradAtlas);
    vec4 baseSample = textureGrad(globalTextures[nonuniformEXT(texId)], uv, dUVdxAtlas, dUVdyAtlas);
#else
    vec4 baseSample = textureLod(globalTextures[nonuniformEXT(texId)], uv, lod);
#endif
    // Decode sRGB atlas byte values (UNORM) into linear light space before PBR shading to avoid double-gamma washout
    outAlbedo = jzSrgbToLinear(baseSample.rgb);
    outAlpha  = baseSample.a;

    // Fast path for secondary/GI bounces: 1 texture sample instead of 9 Sobel samples (cuts secondary bandwidth 8x!)
    if (prd.bounceIndex > 0u) {
        outTangentNormal = vec3(0.0, 0.0, 1.0);
        outHeight = 0.5;
        outRoughness = isEntityPart ? 0.55 : 0.80;
        outMetalness = 0.0;
        outAo = 0.85;
        outEdge = 0.5;
        return;
    }

    float l00 = dot(textureLod(globalTextures[nonuniformEXT(texId)], uv + vec2(-1.0, -1.0) * pixelSize, lod).rgb, LUMA_WEIGHTS);
    float l10 = dot(textureLod(globalTextures[nonuniformEXT(texId)], uv + vec2( 0.0, -1.0) * pixelSize, lod).rgb, LUMA_WEIGHTS);
    float l20 = dot(textureLod(globalTextures[nonuniformEXT(texId)], uv + vec2( 1.0, -1.0) * pixelSize, lod).rgb, LUMA_WEIGHTS);
    float l01 = dot(textureLod(globalTextures[nonuniformEXT(texId)], uv + vec2(-1.0,  0.0) * pixelSize, lod).rgb, LUMA_WEIGHTS);
    float l21 = dot(textureLod(globalTextures[nonuniformEXT(texId)], uv + vec2( 1.0,  0.0) * pixelSize, lod).rgb, LUMA_WEIGHTS);
    float l02 = dot(textureLod(globalTextures[nonuniformEXT(texId)], uv + vec2(-1.0,  1.0) * pixelSize, lod).rgb, LUMA_WEIGHTS);
    float l12 = dot(textureLod(globalTextures[nonuniformEXT(texId)], uv + vec2( 0.0,  1.0) * pixelSize, lod).rgb, LUMA_WEIGHTS);
    float l22 = dot(textureLod(globalTextures[nonuniformEXT(texId)], uv + vec2( 1.0,  1.0) * pixelSize, lod).rgb, LUMA_WEIGHTS);

    float dX = clamp((l20 + 2.0 * l21 + l22) - (l00 + 2.0 * l01 + l02), -1.2, 1.2);
    float dY = clamp((l02 + 2.0 * l12 + l22) - (l00 + 2.0 * l10 + l20), -1.2, 1.2);

    const float normalStrength = 0.36;
    outTangentNormal = normalize(vec3(-dX * normalStrength, -dY * normalStrength, 1.0));

    float mean = (l00 + l10 + l20 + l01 + l21 + l02 + l12 + l22) * 0.125;
    float variance = ((l00 - mean) * (l00 - mean) + (l10 - mean) * (l10 - mean) + (l20 - mean) * (l20 - mean) +
                      (l01 - mean) * (l01 - mean) + (l21 - mean) * (l21 - mean) +
                      (l02 - mean) * (l02 - mean) + (l12 - mean) * (l12 - mean) + (l22 - mean) * (l22 - mean)) * 0.125;

    float centerLum = dot(outAlbedo, LUMA_WEIGHTS);
    float maxC = max(outAlbedo.r, max(outAlbedo.g, outAlbedo.b));
    float minC = min(outAlbedo.r, min(outAlbedo.g, outAlbedo.b));
    float chromaSat = (maxC > 1e-4) ? ((maxC - minC) / maxC) : 0.0;
    float edgeMag = sqrt(dX * dX + dY * dY);
    outHeight    = clamp(centerLum, 0.0, 1.0);
    if (isEntityPart) {
        // Materialize Blit_Metallic / Blit_Smoothness style heuristic for entity armor/tools/golems/equipment:
        // crisp bright neutral steel/silver trims & bright high-chroma gems get genuine metallic/glossy response,
        // while low-lum/earthy mobs & organic textures remain naturally matte.
        float steelSig = smoothstep(0.42, 0.78, centerLum) * (1.0 - smoothstep(0.08, 0.22, chromaSat));
        float goldCyanSig = smoothstep(0.45, 0.85, maxC) * smoothstep(0.48, 0.82, chromaSat) * (1.0 - smoothstep(0.25, 0.65, outAlbedo.g < outAlbedo.r ? 0.0 : outAlbedo.g - outAlbedo.b));
        outMetalness = clamp(steelSig * 0.78 + goldCyanSig * 0.45, 0.0, 0.85);
        outRoughness = clamp(0.76 - smoothstep(0.30, 0.82, maxC) * 0.36 - outMetalness * 0.24 + sqrt(variance) * 0.25, 0.20, 0.92);
    } else {
        // Natural matte terrain roughness (0.64..0.96) avoids plastic white specular noise on grass, leaves, dirt & bark
        outRoughness = clamp(0.72 + sqrt(variance) * 0.65, 0.64, 0.96);
        outMetalness = 0.0;
    }
    outAo        = clamp(pow(max(centerLum, 0.02) * 1.35, 0.65), 0.42, 1.0);
    outEdge      = clamp(0.5 + (edgeMag - 0.12) * 0.45, 0.25, 0.78);
}

// Unified 6-Face Directional & Shared-Physics 5-Channel Auto-PBR Sampler
PbrMaterialSample evaluate5ChannelPBR(DecodedSurface16 surf, GeometryInstanceRecord rec, vec3 worldPos, vec3 V, float hitDist, bool fastDiffuseOnly) {
    PbrMaterialSample mat;
    mat.isWater         = false;
    mat.waterTint       = vec3(0.15, 0.45, 0.80);
    mat.pomShadow       = 1.0;
    mat.pomWorldOffset  = 0.0;
    mat.emissiveSliceId = 0u;
    mat.is5ChEmissive   = false;
    mat.emissiveUv      = surf.uv32;

    vec3 geomN = vec3(surf.geomNormal16);
    vec3 T     = vec3(surf.tangent16);
    vec3 B     = vec3(surf.bitangent16);
    vec2 uv    = surf.uv32;

    float NdotV = max(0.001, dot(geomN, V));

    // Resolve directional face slice from hit normal (_top, _bottom, _yy, _vside, _north, _south, _east, _west, _xx, _zz, _hside)
    uint faceSliceId = resolveDirectionalFaceSlice(surf.geomNormal16, rec);
    uint pbrFlags    = rec.materialInfo.y & 0xFFFFu;
    uint sharedPhys  = (rec.materialInfo.y >> 16u) & 0x7FFFu;

    if (surf.ktx2FaceSlice > 0u || (surf.ktx2PbrFlags & PBR_FLAG_HAS_5CH_ARRAY) != 0u) {
        faceSliceId = surf.ktx2FaceSlice;
        sharedPhys  = surf.ktx2SharedPhys;
        pbrFlags    = (pbrFlags & (PBR_FLAG_ALPHA_CUTOUT | PBR_FLAG_TRANSLUCENT)) | surf.ktx2PbrFlags;
    } else if ((surf.ktx2PbrFlags & PBR_FLAG_DH_PALETTE_NOISE) != 0u) {
        faceSliceId = 0u;
        sharedPhys  = 0u;
        pbrFlags    = (pbrFlags & (PBR_FLAG_ALPHA_CUTOUT | PBR_FLAG_TRANSLUCENT)) | surf.ktx2PbrFlags;
    }

    vec2 dUVdx;
    vec2 dUVdy;
    computeRayConeGradients(hitDist, V, geomN, T, B, prd.bounceIndex, dUVdx, dUVdy);

    vec3 tangentNormal;

    if ((pbrFlags & PBR_FLAG_DH_PALETTE_NOISE) != 0u) {
        // Distant Horizons 64x64 Quadtree Mode: triplanar micro-noise (zero cliff striping!)
        // plus optional seamless continuous liquid flow matching loaded chunks.
        vec2 wp = (abs(geomN.y) > 0.5) ? worldPos.xz : ((abs(geomN.x) > 0.5) ? worldPos.zy : worldPos.xy);
        float n1 = fract(sin(dot(floor(wp * 0.5), vec2(127.1, 311.7))) * 43758.5453);
        float n2 = fract(sin(dot(floor(wp * 2.0), vec2(269.5, 183.3))) * 43758.5453);
        float micro = (n1 - 0.5) * 0.14 + (n2 - 0.5) * 0.08;
        if ((pbrFlags & PBR_FLAG_TRANSLUCENT) != 0u) {
            mat.isWater = true;
            mat.waterTint = clamp(surf.vertexColor, vec3(0.06), vec3(0.95));
            mat.alpha = 0.72;
            mat.ao = 1.0;
            mat.height = 0.5;
            mat.metalness = 0.0;
            if (isWaterRealistic() && isDhVolumetricFlowSeamless()) {
                vec3 rippleTS = computeWaterMicroRippleNormalTS(worldPos, geomN, T, B, hitDist, camera.camPos.w);
                float nsFoam = evaluateNavierStokesWaterFoam(worldPos, geomN, camera.camPos.w);
                mat.worldNormal = normalize(T * rippleTS.x + B * rippleTS.y + geomN * rippleTS.z);
                mat.roughness = mix((abs(geomN.y) > 0.72) ? 0.022 : 0.048, 0.42, nsFoam);
                mat.edge = nsFoam;
                vec3 waveAlb = mix(mat.waterTint, vec3(0.88, 0.94, 0.98), nsFoam);
                mat.albedo = clamp(mix(waveAlb, mat.waterTint * 0.55, 0.50), vec3(0.03), vec3(1.0));
            } else {
                // Static Sampling or Voxel Water mode: fast static flat distant liquid
                mat.worldNormal = geomN;
                mat.roughness = 0.14;
                mat.edge = 0.0;
                vec3 staticAlb = clamp(mat.waterTint * (1.0 + micro * 0.25), vec3(0.03), vec3(1.0));
                mat.albedo = clamp(mix(staticAlb, mat.waterTint * 0.55, 0.50), vec3(0.03), vec3(1.0));
            }
            mat.worldTangent = T;
            mat.worldBitangent = B;
            return mat;
        }
        mat.albedo = clamp(surf.vertexColor * (1.0 + micro), vec3(0.02), vec3(1.0));
        mat.alpha = 1.0;
        mat.ao = clamp(0.88 + (n1 - 0.5) * 0.16, 0.55, 1.0);
        mat.edge = 0.5;
        mat.height = clamp(0.5 + micro, 0.0, 1.0);
        mat.roughness = clamp(0.76 + (n2 - 0.5) * 0.18, 0.50, 0.96);
        mat.metalness = 0.0;
        tangentNormal = normalize(vec3((n1 - 0.5) * 0.16, (n2 - 0.5) * 0.16, 1.0));
        mat.worldNormal = normalize(T * tangentNormal.x + B * tangentNormal.y + geomN * tangentNormal.z);
        mat.worldTangent = T;
        mat.worldBitangent = B;
        return mat;
    } else if ((pbrFlags & PBR_FLAG_HAS_5CH_ARRAY) != 0u) {
        ivec3 pbrDim   = textureSize(BlockTextures, 0);
        float maxMip   = float(max(1, textureQueryLevels(BlockTextures)) - 1);
        float lod      = computeRayConeLod(hitDist, NdotV, float(max(pbrDim.x, pbrDim.y)), maxMip, prd.bounceIndex);

        float diffuseSlice = float(faceSliceId);
        // For grouped materials (wools, concretes, concrete_powders, glass_panes),
        // Normal/AO/Edge/RHGSBM can point to a shared physics slice!
        float physicsSlice = ((pbrFlags & PBR_FLAG_SHARED_PHYSICS) != 0u && sharedPhys != 0u)
                ? float(sharedPhys)
                : diffuseSlice;

        // Exact 50%-Centered Heightfield Relief/POM Displacement using RHGSBM.r (Red = Height)
        // Skip POM on translucent glass/water, alpha-cutout foliage, and entity/item parts so silhouettes never march into alpha=0 black texels
        bool isEntityOrItem = ((rec.materialInfo.y & PBR_FLAG_IS_ENTITY_PART) != 0u);
        bool canPom = !fastDiffuseOnly && (JZ_ENABLE_POM != 0) && !isEntityOrItem && ((pbrFlags & PBR_FLAG_HAS_RHGSBM) != 0u) && ((pbrFlags & (PBR_FLAG_TRANSLUCENT | PBR_FLAG_ALPHA_CUTOUT)) == 0u);
        vec3 pomPatchNormalTS = vec3(0.0, 0.0, 1.0);
        bool hitPomWall = false;
        if (canPom && isPomEnabled() && prd.bounceIndex == 0u && hitDist < 10.0) {
            float pomDistFade   = 1.0 - smoothstep(5.5, 10.0, hitDist);
            vec3 viewDirTS      = vec3(dot(V, T), dot(V, B), dot(V, geomN));
            vec3 sunDirNorm     = normalize(camera.sunDirection.xyz);
            vec3 lightDirTS     = vec3(dot(sunDirNorm, T), dot(sunDirNorm, B), dot(sunDirNorm, geomN));
            float pomSelfShadow = 1.0;
            float pomOff        = 0.0;
            uv = applyParallaxOcclusionMapping(uv, physicsSlice, viewDirTS, lightDirTS, lod, pomDistFade,
                                               surf.cornerEdgeMask, pomSelfShadow, pomPatchNormalTS, hitPomWall, pomOff);
            mat.pomShadow      = pomSelfShadow;
            mat.pomWorldOffset = pomOff;
        }

        // Clamp opaque/cutout item & entity UVs inside half-texel border and un-fringe transparent-border RGB at activeMip
        bool isItemCutout = isEntityOrItem && ((pbrFlags & PBR_FLAG_TRANSLUCENT) == 0u);
        if (isItemCutout) {
            int maxMipC = max(0, textureQueryLevels(BlockTextures) - 1);
            int actMipC = clamp(int(round(getBaseTextureMip())), 0, maxMipC);
            vec2 actDim = max(vec2(textureSize(BlockTextures, actMipC).xy), vec2(1.0));
            vec2 halfTexel = 0.5 / actDim;
            uv = clamp(uv, halfTexel, vec2(1.0) - halfTexel);
        }

        // 1. Diffuse (_diffuseOriginal - sRGB BC7 + Alpha via hardware Anisotropic textureGrad; hardware VkSampler.minLod enforces base resolution mip)
        bool fastBounceLod = fastDiffuseOnly || (prd.bounceIndex > 0u && prd.transKind != 4u);
        bool isItemSideWall = isItemCutout && (abs(geomN.z) < 0.35);
        vec4 diffSample = fastBounceLod
                ? textureLod(BlockTextures, vec3(uv, diffuseSlice), max(getBaseTextureMip() + 1.5, 2.0))
                : (isItemSideWall
                    ? textureLod(BlockTextures, vec3(uv, diffuseSlice), getBaseTextureMip())
                    : textureGrad(BlockTextures, vec3(uv, diffuseSlice), dUVdx, dUVdy));
        vec3 resolvedAlbedo = diffSample.rgb;
        float resolvedAlpha = diffSample.a;
        if (isItemCutout) {
            // Un-fringe black-diluted transparent-border RGB at the EXACT active baseTextureMip resolution (16px..1024px)
            if (diffSample.a < 0.96) {
                int maxMip = max(0, textureQueryLevels(BlockTextures) - 1);
                int activeMip = clamp(int(round(getBaseTextureMip())), 0, maxMip);
                ivec2 dim = max(textureSize(BlockTextures, activeMip).xy, ivec2(1));
                ivec2 px = clamp(ivec2(floor(uv * vec2(dim))), ivec2(0), dim - ivec2(1));
                int sIdx = int(faceSliceId);
                vec4 mipA = texelFetch(BlockTextures, ivec3(px, sIdx), activeMip);
                if (mipA.a >= 0.5) {
                    resolvedAlbedo = mipA.rgb;
                } else {
                    vec3 acc = vec3(0.0);
                    float wSum = 0.0;
                    const ivec2 offs4[4] = ivec2[4](ivec2(1, 0), ivec2(-1, 0), ivec2(0, 1), ivec2(0, -1));
                    for (int ni = 0; ni < 4; ++ni) {
                        ivec2 np = clamp(px + offs4[ni], ivec2(0), dim - ivec2(1));
                        vec4 ns = texelFetch(BlockTextures, ivec3(np, sIdx), activeMip);
                        if (ns.a >= 0.5) {
                            acc += ns.rgb;
                            wSum += 1.0;
                        }
                    }
                    if (wSum < 0.5) {
                        const ivec2 offsD[4] = ivec2[4](ivec2(1, 1), ivec2(-1, 1), ivec2(1, -1), ivec2(-1, -1));
                        for (int ni = 0; ni < 4; ++ni) {
                            ivec2 np = clamp(px + offsD[ni], ivec2(0), dim - ivec2(1));
                            vec4 ns = texelFetch(BlockTextures, ivec3(np, sIdx), activeMip);
                            if (ns.a >= 0.5) {
                                acc += ns.rgb;
                                wSum += 1.0;
                            }
                        }
                    }
                    if (wSum >= 0.5) {
                        resolvedAlbedo = acc / wSum;
                    } else if (diffSample.a > 0.05) {
                        resolvedAlbedo = clamp(diffSample.rgb / max(diffSample.a, 0.25), vec3(0.0), vec3(1.0));
                    }
                }
            }
            resolvedAlpha = 1.0;
        }
        mat.albedo          = resolvedAlbedo;
        mat.alpha           = resolvedAlpha;
        mat.emissiveSliceId = faceSliceId;
        mat.is5ChEmissive   = true;
        mat.emissiveUv      = uv;

        if (fastBounceLod) {
            // Secondary diffuse GI bounce / DH / distant raster fast-path: skip Normal/AO/Edge/RHGSBM 4-channel texture fetches (4x faster!)
            tangentNormal = vec3(0.0, 0.0, 1.0);
            mat.ao        = 1.0;
            mat.edge      = 0.5;
            mat.height    = 0.5;
            mat.roughness = 0.78;
            mat.metalness = 0.0;
        } else {
            // 2. Normal (_normal - Linear BC7, empirically verified +R=+U, +G=+V DirectX tangent basis)
            float normalStr = getNormalStrength();
            if ((pbrFlags & PBR_FLAG_HAS_NORMAL) != 0u) {
                vec3 rawNormal = textureGrad(BlockNormalTextures, vec3(uv, physicsSlice), dUVdx, dUVdy).rgb;
                vec3 mapN = normalize(vec3((rawNormal.xy * 2.0 - 1.0) * normalStr, max(0.08, rawNormal.z * 2.0 - 1.0)));
                if (hitPomWall) {
                    // Clean Whiteout RNM fusion of authored 1K Materialize normal map and stitched 50%-centered 3D relief/bevel normal
                    tangentNormal = normalize(vec3(mapN.xy + pomPatchNormalTS.xy * 0.65, max(0.15, mapN.z * pomPatchNormalTS.z)));
                } else {
                    tangentNormal = mapN;
                }
            } else {
                tangentNormal = hitPomWall ? pomPatchNormalTS : vec3(0.0, 0.0, 1.0);
            }

            // 3 & 4. AO & Edge: use packed BC5_UNORM ItemAoEdgeTextures (.r=AO, .g=Edge) when header.z < -0.5, else BC7 BlockAo/BlockEdge
            bool usePackedBc5AoEdge = (emissiveConfigs[int(physicsSlice)].header.z < -0.5);
            if (usePackedBc5AoEdge) {
                vec2 aoEdge = textureGrad(ItemAoEdgeTextures, vec3(uv, physicsSlice), dUVdx, dUVdy).rg;
                mat.ao = ((pbrFlags & PBR_FLAG_HAS_AO) != 0u) ? clamp(aoEdge.r, 0.0, 1.0) : 1.0;
                mat.edge = ((pbrFlags & PBR_FLAG_HAS_EDGE) != 0u) ? clamp(aoEdge.g, 0.0, 1.0) : 0.5;
            } else {
                if ((pbrFlags & PBR_FLAG_HAS_AO) != 0u) {
                    mat.ao = clamp(textureGrad(BlockAoTextures, vec3(uv, physicsSlice), dUVdx, dUVdy).r, 0.0, 1.0);
                } else {
                    mat.ao = 1.0;
                }

                if ((pbrFlags & PBR_FLAG_HAS_EDGE) != 0u) {
                    mat.edge = clamp(textureGrad(BlockEdgeTextures, vec3(uv, physicsSlice), dUVdx, dUVdy).r, 0.0, 1.0);
                } else {
                    mat.edge = 0.5;
                }
            }

            // 5. RHGSBM (_rhgsbm - 1:1 Materialize / Unity Standard PBS encoding: R=Height [0.5=flush], G=Smoothness, B=Metalness)
            if ((pbrFlags & PBR_FLAG_HAS_RHGSBM) != 0u) {
                vec3 rhgsbm   = textureGrad(BlockRHGSBMTextures, vec3(uv, physicsSlice), dUVdx, dUVdy).rgb;
                mat.height    = rhgsbm.r;
                float smoothG = clamp(rhgsbm.g, 0.0, 1.0);
                float metalB  = clamp(rhgsbm.b, 0.0, 1.0);
                // Exact Materialize / Unity Standard linear perceptualRoughness = 1.0 - Smoothness (zero distortion!)
                mat.roughness = clamp(1.0 - smoothG, 0.045, 1.0);
                mat.metalness = metalB;
            } else {
                mat.height    = 0.5;
                mat.roughness = 0.72;
                mat.metalness = 0.0;
            }
            if (isItemCutout) {
                mat.ao = max(mat.ao, 0.35);
            }
        }
    } else {
        float atlasMaxMip = float(max(1, textureQueryLevels(globalTextures[nonuniformEXT(faceSliceId)])) - 1);
        float lod = computeRayConeLod(hitDist, NdotV, 16.0, min(atlasMaxMip, 4.0), prd.bounceIndex);
        bool isEnt = ((pbrFlags & PBR_FLAG_IS_ENTITY_PART) != 0u);
        rehabGenerateMapsFromBindless(faceSliceId, uv, lod, dUVdx, dUVdy, isEnt,
                                      mat.albedo, mat.alpha, tangentNormal,
                                      mat.ao, mat.edge,
                                      mat.height, mat.roughness, mat.metalness);
        mat.emissiveSliceId = faceSliceId;
        mat.is5ChEmissive   = false;
        mat.emissiveUv      = uv;
    }

    vec3 rawVertexTint = surf.vertexColor;
    vec3 biomeTint = rawVertexTint;
    if ((pbrFlags & PBR_FLAG_HAS_5CH_ARRAY) != 0u) {
        // Minesharp KTX2 diffuse textures already carry authored color (including green grass & leaves);
        // keep only gentle vertex AO without vanilla grayscale-template green tinting or darkening dark blocks
        float vAo = clamp(max(biomeTint.r, max(biomeTint.g, biomeTint.b)), 0.0, 1.0);
        biomeTint = vec3(mix(0.90, 1.0, sqrt(vAo)));
    }
    uint packedTint = rec.materialInfo.w;
    if (packedTint != 0u && packedTint != 0xFFFFFFFFu) {
        vec3 tint = vec3(
            float(packedTint & 0xFFu),
            float((packedTint >> 8u) & 0xFFu),
            float((packedTint >> 16u) & 0xFFu)
        ) * (1.0 / 255.0);
        biomeTint *= tint;
        rawVertexTint *= tint;
    }

    if ((pbrFlags & PBR_FLAG_TRANSLUCENT) != 0u) {
        bool hasWaterTint = (rawVertexTint.b > rawVertexTint.r * 1.10) || (rawVertexTint.g > rawVertexTint.r * 1.10);
        if (hasWaterTint && mat.alpha > 0.15 && mat.alpha < 0.96) {
            mat.isWater   = true;
            mat.waterTint = clamp(rawVertexTint, vec3(0.06), vec3(0.95));
            if (isWaterRealistic()) {
                // Seamless animated multi-octave capillary micro-ripples + GPU Navier-Stokes wake advection
                vec3 rippleTS = computeWaterMicroRippleNormalTS(worldPos, geomN, T, B, hitDist, camera.camPos.w);
                tangentNormal = ((pbrFlags & PBR_FLAG_HAS_NORMAL) != 0u)
                ? normalize(mix(tangentNormal, rippleTS, 0.78))
                        : rippleTS;
                float nsFoam = evaluateNavierStokesWaterFoam(worldPos, geomN, camera.camPos.w);
                mat.roughness = mix((abs(geomN.y) > 0.72) ? 0.022 : 0.048, 0.42, nsFoam);
                mat.edge = nsFoam; // Stash visual Navier-Stokes foam mask in unused water edge slot
                mat.albedo = mix(mat.waterTint, vec3(0.88, 0.94, 0.98), nsFoam);
            } else {
                // Blocky voxel water surface profile
                mat.roughness = 0.14;
                mat.edge = 0.0;
            }
            mat.ao = 1.0;
            mat.metalness = 0.0;
        }
    }

    // Exact Materialize SurfacePBS_Tess.shader Edge & AO formulation (verified from BoundingBoxSoftware/Materialize):
    //   texDiffuse *= (texEdge - 0.5) * _EdgePower + 1.0;
    //   texAO = saturate(texAO * (texEdge + 0.5));
    //   o.Occlusion = pow(texAO, max(_AOPower, 0.001));
    if (!fastDiffuseOnly && !mat.isWater && (pbrFlags & PBR_FLAG_TRANSLUCENT) == 0u && isMaterializeEdgeOn()) {
        float edgePow = getMaterializeEdgePow();
        if (edgePow > 0.001) {
            mat.albedo = clamp(mat.albedo * ((mat.edge - 0.5) * edgePow + 1.0), vec3(0.0), vec3(1.0));
        }
        mat.ao = clamp(mat.ao * clamp(mat.edge + 0.5, 0.0, 1.0), 0.0, 1.0);
    }
    float aoPow = max(getAoStrength(), 0.001);
    mat.ao = clamp(pow(max(mat.ao, 1e-4), aoPow), 0.04, 1.0);

    // Re-normalize tangent normal on 16-bit FP16 ALU and transform to World Space
    f16vec3 tNorm16 = f16RenormalizeUnit(f16vec3(tangentNormal));
    f16vec3 worldN16 = f16RenormalizeUnit(
        surf.tangent16 * tNorm16.x +
        surf.bitangent16 * tNorm16.y +
        surf.geomNormal16 * tNorm16.z
    );
    mat.worldNormal = vec3(worldN16);

    // Construct real 3D normal-mapped & relief-warped surface tangent frame (T, B) orthogonal to mat.worldNormal
    // Every 1K normal-map bevel, groove, dent, and heightfield slope physically bends & twists T and B in 3D space!
    vec3 surfT0 = vec3(surf.tangent16);
    vec3 orthoT = surfT0 - mat.worldNormal * dot(surfT0, mat.worldNormal);
    if (dot(orthoT, orthoT) < 1e-5) {
        vec3 altAxis = abs(mat.worldNormal.y) < 0.9 ? vec3(0.0, 1.0, 0.0) : vec3(1.0, 0.0, 0.0);
        orthoT = cross(altAxis, mat.worldNormal);
    }
    orthoT = normalize(orthoT);
    vec3 orthoB = normalize(cross(mat.worldNormal, orthoT));
    // Local 1K normal deflection + heightfield curvature smoothly warp microfacet groove orientation on the 3D surface
    float microTwist = (tangentNormal.x * 0.62 - tangentNormal.y * 0.54) + (mat.height - 0.5) * 0.42;
    float cosTw = cos(microTwist);
    float sinTw = sin(microTwist);
    mat.worldTangent   = orthoT * cosTw + orthoB * sinTw;
    mat.worldBitangent = -orthoT * sinTw + orthoB * cosTw;

    // Apply per-vertex biome tint without altering KTX2 albedo or authored RHGSBM roughness
    mat.albedo = clamp(mat.albedo * biomeTint, vec3(0.0), vec3(1.0));
    if (!mat.isWater) {
        if ((pbrFlags & PBR_FLAG_TRANSLUCENT) != 0u && (pbrFlags & PBR_FLAG_HAS_RHGSBM) == 0u) {
            mat.roughness = min(mat.roughness, 0.06);
        }
    } else {
        // Keep clean water chromaticity in G-Buffer albedo for crisp shoreline denoiser edge stopping
        mat.albedo = clamp(mix(mat.albedo, mat.waterTint * 0.55, 0.50), vec3(0.03), vec3(1.0));
    }

    return mat;
}

// =============================================================================
// 3. AAA BRDF / BSDF / BSSRDF PACKAGE (FP32 ALU)
//    - Full Kulla-Conty Multi-Scattering GGX + Dielectric Clearcoat
//    - Universal Player Skin Palette & Semantic Classifier (Skin / Hair / Cloth / Metal)
//    - Dual-Lobe Burley / Random-Walk Skin & Snow Subsurface Scattering (BSSRDF)
//    - Marschner / Chiang Anisotropic Hair BSDF (R, TT, TRT lobes)
//    - Estevez-Kulla Charlie Sheen Microfiber Cloth / Wool / Cape BRDF
//    - Thin-Foliage Double-Sided Backlit Translucency BSDF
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
        // Universal Human Skin Melanin Palette Classifier (Fitzpatrick Types I..VI, porcelain to deep ebony):
        // Warm red-orange-ochre skin hue window [342 deg .. 46 deg], moderate saturation, R >= G >= B*0.88
        float skinHueW = hueBandWeight(hsv.x, 342.0 / 360.0, 46.0 / 360.0);
        float skinSatW = smoothstep(0.10, 0.22, hsv.y) * (1.0 - smoothstep(0.58, 0.78, hsv.y));
        float skinValW = smoothstep(0.06, 0.14, hsv.z) * (1.0 - smoothstep(0.96, 1.0, hsv.z));
        float warmOrder = (srgb.r >= srgb.g * 0.94 && srgb.g >= srgb.b * 0.86) ? 1.0 : 0.0;
        float nonMetal = 1.0 - smoothstep(0.15, 0.45, metalness);
        w.skinSss = clamp(skinHueW * skinSatW * skinValW * warmOrder * nonMetal * 0.85, 0.0, 0.85);
        // Deep melanin skins scatter warmer crimson-amber; pale skins scatter soft peach-hemoglobin
        w.sssTint = mix(vec3(0.95, 0.22, 0.10), vec3(1.0, 0.44, 0.24), smoothstep(0.15, 0.72, hsv.z));

        // Hair BSDF classifier: low-to-medium luminance or blonde/auburn/silver fibrous regions with edge contrast
        float hairDarkOrBlonde = (1.0 - smoothstep(0.18, 0.44, luma))
                + smoothstep(0.08, 0.15, hsv.x) * (1.0 - smoothstep(0.16, 0.22, hsv.x)) * smoothstep(0.25, 0.65, hsv.y) * 0.75;
        float strandContrast = smoothstep(0.46, 0.68, edgeCurv);
        w.hairAniso = clamp(hairDarkOrBlonde * (0.45 + 0.55 * strandContrast) * (1.0 - w.skinSss) * nonMetal * 0.75, 0.0, 0.75);

        // Cloth & Cape Charlie Sheen: remaining matte organic fabric pixels on player/mob skins
        float matteCloth = smoothstep(0.45, 0.78, roughness) * nonMetal;
        w.clothSheen = clamp(matteCloth * (1.0 - w.skinSss) * (1.0 - w.hairAniso) * 0.72, 0.0, 0.72);
    } else {
        // World Terrain Semantic Classifiers:
        // 1. Thin-Foliage Translucency (leaves, grass, ferns, flowers, crops)
        if (isFoliage && (pbrFlags & PBR_FLAG_TRANSLUCENT) == 0u) {
            w.foliageTrans = isCutout ? 0.78 : 0.35;
        }
        // 2. Snow / Marble / Calcite / Wax volumetric subsurface scatter
        if ((pbrFlags & PBR_FLAG_TRANSLUCENT) == 0u && metalness < 0.05 && hsv.y < 0.12 && luma > 0.62 && roughness > 0.35) {
            w.skinSss = clamp(smoothstep(0.62, 0.85, luma) * (1.0 - hsv.y * 6.0) * 0.55, 0.0, 0.55);
            w.sssTint = vec3(0.68, 0.84, 1.0); // Cool icy snow/marble scatter
        }
        // 3. Wool / Carpet / Banners (shared physics matte rough blocks) -> Charlie Microfiber Sheen
        if ((pbrFlags & PBR_FLAG_SHARED_PHYSICS) != 0u && roughness > 0.72 && metalness < 0.05) {
            w.clothSheen = 0.68;
        }
    }

    // 4. Dielectric Clearcoat (glazed/polished blocks + live rain surface wetness!)
    float rainWetCoat = getFluidRainStrength() * smoothstep(0.15, 0.65, 1.0 - roughness) * 0.55;
    if ((pbrFlags & PBR_FLAG_CLEARCOAT) != 0u) {
        w.clearcoat = 0.85;
    } else {
        w.clearcoat = clamp(rainWetCoat, 0.0, 0.65);
    }
    return w;
}

// Dual-Lobe Burley / Random-Walk Skin & Snow Subsurface Scattering (BSSRDF)
vec3 evaluateBurleySSS(vec3 N, vec3 V, vec3 L, vec3 albedo, vec3 sssTint, float sssWeight) {
    if (sssWeight <= 0.005) return vec3(0.0);
    float rawNdotL = dot(N, L);
    // Dual-lobe wrapped diffuse: narrow epidermis + wide dermis/hemoglobin scattering across terminator
    float wrapNarrow = clamp((rawNdotL + 0.35) / 1.35, 0.0, 1.0);
    float wrapWide   = clamp((rawNdotL + 0.68) / 1.68, 0.0, 1.0);
    float terminator = smoothstep(-0.55, 0.25, rawNdotL) * (1.0 - smoothstep(0.15, 0.85, rawNdotL));
    vec3 wrapScatter = (sssTint * (wrapWide * 0.55 + terminator * 0.42) + vec3(wrapNarrow * 0.25)) * (albedo / PI);
    // Back-lit view-dependent transmission (ears/fingers/snow edges lit from behind)
    float backDot = clamp(dot(V, -L + N * 0.35), 0.0, 1.0);
    vec3 backTrans = sssTint * albedo * (pow(backDot, 3.2) * 0.45);
    return (wrapScatter + backTrans) * sssWeight;
}

// Marschner / Chiang Anisotropic Hair BSDF (R primary + TT backlit + TRT melanin secondary lobe)
vec3 evaluateMarschnerHairBSDF(vec3 N, vec3 T, vec3 V, vec3 L, vec3 albedo, float roughness, float hairWeight) {
    if (hairWeight <= 0.005) return vec3(0.0);
    float sinThetaI = clamp(dot(L, T), -0.99, 0.99);
    float sinThetaO = clamp(dot(V, T), -0.99, 0.99);
    float cosThetaI = sqrt(max(1e-4, 1.0 - sinThetaI * sinThetaI));
    float cosThetaO = sqrt(max(1e-4, 1.0 - sinThetaO * sinThetaO));
    float sinThetaH = clamp(sinThetaI + sinThetaO, -1.0, 1.0);

    float betaR = max(0.08, roughness * 0.38);
    float betaTRT = betaR * 2.0;
    float shiftR = -0.07; // Cuticle scale tilt
    float shiftTRT = 0.10;

    // Longitudinal Gaussian lobes M_R and M_TRT
    float dR = sinThetaH - shiftR;
    float M_R = exp(-(dR * dR) / max(1e-4, 2.0 * betaR * betaR)) / max(0.08, betaR * 2.5066);
    float dTRT = sinThetaH - shiftTRT;
    float M_TRT = exp(-(dTRT * dTRT) / max(1e-4, 2.0 * betaTRT * betaTRT)) / max(0.12, betaTRT * 2.5066);

    // Azimuthal alignment & forward TT transmission rim
    vec3 Lperp = normalize(L - T * sinThetaI + N * 1e-4);
    vec3 Vperp = normalize(V - T * sinThetaO + N * 1e-4);
    float cosPhi = dot(Lperp, Vperp);
    float F_hair = 0.046 + 0.954 * jzPow5(clamp(1.0 - max(0.0, dot(N, V)), 0.0, 1.0));

    vec3 lobeR   = vec3(0.28) * F_hair * M_R * (0.5 + 0.5 * max(0.0, cosPhi));
    vec3 lobeTRT = (albedo * albedo) * (1.0 - F_hair) * M_TRT * 0.55;
    float ttRim  = jzPow4(clamp(-cosPhi, 0.0, 1.0)) * (1.0 - F_hair);
    vec3 lobeTT  = sqrt(max(albedo, vec3(0.02))) * ttRim * 0.38;

    return (lobeR + lobeTRT + lobeTT) * (cosThetaI * cosThetaO) * hairWeight * 0.65;
}

// Estevez & Kulla (SPI 2017) Charlie Sheen Microfiber Cloth / Wool / Cape BRDF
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

// Thin-Foliage Double-Sided Backlit Translucency BSDF (leaves, grass, flowers, paper lanterns)
vec3 evaluateThinFoliageTranslucency(vec3 N, vec3 V, vec3 L, vec3 albedo, float foliageWeight) {
    if (foliageWeight <= 0.005) return vec3(0.0);
    float backLit = pow(clamp(dot(V, -L + N * 0.42), 0.0, 1.0), 3.2);
    float sideWrap = clamp((dot(-N, L) + 0.45) / 1.45, 0.0, 1.0);
    vec3 warmLeafTint = albedo * vec3(1.12, 1.18, 0.72);
    return warmLeafTint * (backLit * 0.62 + sideWrap * 0.22) * (1.0 / PI) * foliageWeight;
}

vec3 evaluateOmegaPBR(vec3 N, vec3 T, vec3 B, vec3 V, vec3 L, vec3 albedo, float roughness, float metalness, float edgeMask, uint pbrFlags) {
    SemanticMaterialWeights sem = classifySemanticMaterial(albedo, roughness, metalness, edgeMask, pbrFlags);

    vec3 H = normalize(V + L);
    float NdotL = max(0.0, dot(N, L));
    float NdotV = max(1e-5, dot(N, V));
    float NdotH = max(0.0, dot(N, H));
    float VdotH = max(0.0, dot(V, H));

    // Allow wrapped SSS & backlit thin-foliage translucency even on back-lit terminator faces (NdotL <= 0)!
    vec3 sssTerm = evaluateBurleySSS(N, V, L, albedo, sem.sssTint, sem.skinSss);
    vec3 foliageTerm = evaluateThinFoliageTranslucency(N, V, L, albedo, sem.foliageTrans);
    if (NdotL <= 0.0) {
        return sssTerm + foliageTerm;
    }

    float perceptualRoughness = clamp(roughness, 0.045, 1.0);
    vec3 F0 = mix(vec3(0.04), albedo, metalness);

    float alpha  = perceptualRoughness * perceptualRoughness;
    float alpha2 = max(1e-6, alpha * alpha);
    float denom  = NdotH * NdotH * (alpha2 - 1.0) + 1.0;
    float D      = alpha2 / (PI * denom * denom + 1e-7);

    vec3 F = F0 + (vec3(1.0) - F0) * jzPow5(clamp(1.0 - VdotH, 0.0, 1.0));

    float lambdaV = NdotL * sqrt((-NdotV * alpha2 + NdotV) * NdotV + alpha2);
    float lambdaL = NdotV * sqrt((-NdotL * alpha2 + NdotL) * NdotL + alpha2);
    float G       = 0.5 / max(lambdaV + lambdaL, 1e-5);

    vec3 specular = D * F * G;

    // Full Kulla-Conty Multi-Scattering Energy Conservation (eliminates rough-metal darkening!)
    float E_ss       = clamp(1.0 - perceptualRoughness * (0.28 + 0.52 * perceptualRoughness * (1.0 - NdotV)), 0.18, 1.0);
    vec3  F_avg      = F0 + (1.0 - F0) * 0.047619;
    vec3  fms        = (F_avg * F_avg * E_ss) / max(vec3(1e-4), (1.0 - F_avg * (1.0 - E_ss)));
    vec3  energyComp = 1.0 + fms * ((1.0 - E_ss) / E_ss);
    specular *= energyComp;

    float fd90         = 0.5 + 2.0 * VdotH * VdotH * perceptualRoughness;
    float lightScatter = 1.0 + (fd90 - 1.0) * jzPow5(clamp(1.0 - NdotL, 0.0, 1.0));
    float viewScatter  = 1.0 + (fd90 - 1.0) * jzPow5(clamp(1.0 - NdotV, 0.0, 1.0));
    float oneMinusReflectivity = 0.96 * (1.0 - clamp(metalness, 0.0, 1.0));
    vec3  diffuse      = (vec3(1.0) - F) * oneMinusReflectivity * (albedo / PI) * lightScatter * viewScatter;
    // Conserve energy between standard Lambert/Disney diffuse and dual-lobe Burley SSS
    diffuse *= (1.0 - sem.skinSss * 0.52);

    // Optional Dielectric Clearcoat Layer (glazed/polished blocks + rain-slicked wetness)
    vec3 clearcoatSpec = vec3(0.0);
    float clearcoatAtten = 1.0;
    if (sem.clearcoat > 0.01) {
        const float ccAlpha = 0.0064; // roughness_cc = 0.08
        float ccAlpha2 = ccAlpha * ccAlpha;
        float ccDenom = NdotH * NdotH * (ccAlpha2 - 1.0) + 1.0;
        float D_cc = ccAlpha2 / (PI * ccDenom * ccDenom + 1e-6);
        float F_cc = (0.04 + 0.96 * jzPow5(clamp(1.0 - VdotH, 0.0, 1.0))) * sem.clearcoat;
        float G_cc = 0.25 / max(VdotH * VdotH, 0.08);
        clearcoatSpec = vec3(D_cc * F_cc * G_cc * NdotL);
        clearcoatAtten = 1.0 - F_cc * 0.75;
    }

    vec3 hairTerm  = evaluateMarschnerHairBSDF(N, T, V, L, albedo, perceptualRoughness, sem.hairAniso);
    vec3 sheenTerm = evaluateCharlieSheenBRDF(N, V, L, albedo, perceptualRoughness, sem.clothSheen);

    // Optional 3D Cross-Anisotropic (4-Arm) Microfacet Specular Glare (live toggleable via CameraUBO)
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

// Physically-grounded Glass / Stained Glass Direct Surface Specular BRDF (IOR 1.50 dielectric glint + faint frosted scatter)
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
    float r0  = (ior - 1.0) / (ior + 1.0);
    float F0  = r0 * r0; // 0.04 for IOR 1.50 glass
    float effR   = clamp(roughness, 0.025, 0.22);
    float alpha  = effR * effR;
    float alpha2 = max(1e-5, alpha * alpha);
    float denom  = NdotH * NdotH * (alpha2 - 1.0) + 1.0;
    float D      = alpha2 / (PI * denom * denom + 1e-5);
    float F      = F0 + (1.0 - F0) * jzPow5(clamp(1.0 - VdotH, 0.0, 1.0));

    float lambdaV = NdotL * sqrt((-NdotV * alpha2 + NdotV) * NdotV + alpha2);
    float lambdaL = NdotV * sqrt((-NdotL * alpha2 + NdotL) * NdotL + alpha2);
    float G       = 0.5 / max(lambdaV + lambdaL, 1e-5);

    // Subtle colored dielectric glint on stained glass + tiny frosted diffuse on opaque glass frame edges
    float maxC = max(glassAlbedo.r, max(glassAlbedo.g, glassAlbedo.b));
    float minC = min(glassAlbedo.r, min(glassAlbedo.g, glassAlbedo.b));
    float sat  = (maxC > 1e-4) ? ((maxC - minC) / maxC) : 0.0;
    vec3 specTint = mix(vec3(1.0), glassAlbedo / max(maxC, 0.08), sat * 0.28);
    vec3 specular = specTint * (D * F * G);
    // Frosted/border frame visibility (high-alpha frame pixels show crisp solid lighting; low-alpha glass pane stays crystal clear)
    float frameMask = smoothstep(0.55, 0.92, glassAlpha);
    vec3 frameDiff  = glassAlbedo * (frameMask * 0.65 / PI) * (1.0 - F);
    return (specular + frameDiff) * NdotL;
}

// Physically-grounded Water Surface Direct BRDF (IOR 1.333 F0=0.02 GGX glint + faint subsurface scatter)
vec3 evaluateWaterDirectBRDF(vec3 N, vec3 V, vec3 L, float roughness, vec3 waterTint) {
    vec3 H = normalize(V + L);
    float NdotL = max(0.0, dot(N, L));
    float NdotV = max(1e-5, dot(N, V));
    float NdotH = max(0.0, dot(N, H));
    float VdotH = max(0.0, dot(V, H));
    if (NdotL <= 0.0) {
        return vec3(0.0);
    }

    float alpha  = roughness * roughness;
    float alpha2 = max(1e-5, alpha * alpha);
    float denom  = NdotH * NdotH * (alpha2 - 1.0) + 1.0;
    float D      = alpha2 / (PI * denom * denom + 1e-5);
    float F      = 0.02 + 0.98 * jzPow5(clamp(1.0 - VdotH, 0.0, 1.0));

    float lambdaV = NdotL * sqrt((-NdotV * alpha2 + NdotV) * NdotV + alpha2);
    float lambdaL = NdotV * sqrt((-NdotL * alpha2 + NdotL) * NdotL + alpha2);
    float G       = 0.5 / max(lambdaV + lambdaL, 1e-5);

    vec3 specular   = vec3(D * F * G);
    vec3 subScatter = waterTint * (0.035 / PI) * (1.0 - F);
    return (specular + subScatter) * NdotL;
}

uint rchitPcgHash(uint seed) {
    uint state = seed * 747796405u + 2891336453u;
    uint word  = ((state >> ((state >> 28u) + 4u)) ^ state) * 277803737u;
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
    float r   = sinHalfAngle * sqrt(u2);
    return normalize(w + t * (cos(phi) * r) + b * (sin(phi) * r));
}

// Scans the emissive block's diffuse texture brightness distribution & global mean color
// (4x4 mip grid + 1x1 mean for 1K KTX2 or 3x3 sprite grid for vanilla atlas)
// and computes a smooth soft-knee HDR emissive mask infused with the light source's saturated, brightened diffuse mean color!
void evaluateScannedEmissive(
        PbrMaterialSample mat,
        out vec3 outEmissive,
        out float outEmissiveMask,
        out float outDarkDamp,
        out vec3 outUnifiedMeanColor,
        out float outUnifiedLightNorm) {
    float pixEnergy = computeLuminanceEnergy(mat.albedo);
    float texMin    = 1.0;
    float texMax    = 0.0;
    float texMean   = pixEnergy;
    vec3  meanColor = mat.albedo;

    if (mat.is5ChEmissive) {
        int numLevels = max(1, textureQueryLevels(BlockTextures));
        int maxMip    = numLevels - 1;
        // 2x2 mip (4 texels instead of 16) + 1x1 global average: 4x faster emissive analysis per closest-hit!
        int scanMip   = max(0, maxMip - 1);
        ivec2 scanDim = max(textureSize(BlockTextures, scanMip).xy, ivec2(1));
        int sliceIdx  = int(mat.emissiveSliceId);

        float sumE = 0.0;
        float cnt  = 0.0;
        int sxMax  = min(scanDim.x, 2);
        int syMax  = min(scanDim.y, 2);
        for (int sy = 0; sy < syMax; ++sy) {
            for (int sx = 0; sx < sxMax; ++sx) {
                vec3 c = texelFetch(BlockTextures, ivec3(sx, sy, sliceIdx), scanMip).rgb;
                float e = computeLuminanceEnergy(c);
                texMin = min(texMin, e);
                texMax = max(texMax, e);
                sumE  += e;
                cnt   += 1.0;
            }
        }
        vec3 globalAvg = textureLod(BlockTextures, vec3(0.5, 0.5, float(mat.emissiveSliceId)), float(maxMip)).rgb;
        float globalE  = computeLuminanceEnergy(globalAvg);
        texMean   = mix(sumE / max(cnt, 1.0), globalE, 0.5);
        meanColor = globalAvg;
    } else {
        // Vanilla atlas emissive sprite (5-tap X kernel instead of 9-tap 3x3)
        ivec2 texDim = max(textureSize(globalTextures[nonuniformEXT(mat.emissiveSliceId)], 0), ivec2(16));
        vec2 stepUV  = 3.5 / vec2(texDim);
        vec2 taps[5] = vec2[5](vec2(0.0), vec2(-1.0, -1.0), vec2(1.0, -1.0), vec2(-1.0, 1.0), vec2(1.0, 1.0));
        float sumE   = 0.0;
        vec3  sumCol = vec3(0.0);
        for (int ti = 0; ti < 5; ++ti) {
            vec2 tapUV = clamp(mat.emissiveUv + taps[ti] * stepUV, vec2(0.0), vec2(1.0));
            vec3 srgb  = textureLod(globalTextures[nonuniformEXT(mat.emissiveSliceId)], tapUV, 0.0).rgb;
            vec3 lin   = jzSrgbToLinear(srgb);
            float e    = computeLuminanceEnergy(lin);
            texMin = min(texMin, e);
            texMax = max(texMax, e);
            sumE  += e;
            sumCol += lin;
        }
        texMean   = sumE * 0.20;
        meanColor = sumCol * 0.20;
    }

    // Smooth adaptive soft-knee HDR mask (never harsh binary: preserves smooth glow gradients and dark structural detail)
    float dynRange  = max(texMax - texMin, 0.0);
    float lowKnee   = mix(texMin, texMean, 0.72);
    float highKnee  = max(mix(texMean, texMax, 0.85), lowKnee + 0.14);
    float relRange  = clamp((pixEnergy - lowKnee) / max(highKnee - lowKnee, 0.10), 0.0, 1.0);
    // Smooth fallback for uniform light blocks (e.g. bright end_rod / beacon core where dynRange is narrow)
    float uniformW  = 1.0 - smoothstep(0.04, 0.14, dynRange);
    float rel       = mix(relRange, smoothstep(0.18, 0.82, pixEnergy), uniformW);

    // Smooth C1 blind luminance scan mask (used alone for vanilla emissives or combined with .ktx2.mcmeta hue_bands)
    float blindMask = rel * rel * (3.0 - 2.0 * rel);

    float lightNorm    = 1.0;
    float darkDampMin  = 0.42;
    float maxHdrGain   = 3.6;
    float finalMask    = blindMask;

    // Check .ktx2.mcmeta per-slice Hue-range & light-level (1..15) emissive config in EmissiveConfigSSBO
    if (mat.is5ChEmissive && mat.emissiveSliceId > 0u && mat.emissiveSliceId < 1024u) {
        EmissiveSliceConfig cfg = emissiveConfigs[mat.emissiveSliceId];
        if (cfg.header.x > 0.001) {
            lightNorm   = clamp(cfg.header.x, 0.0, 1.0);
            float blindW = clamp(cfg.header.y, 0.0, 1.0);
            darkDampMin = clamp(cfg.header.z, 0.05, 1.0);
            maxHdrGain  = clamp(cfg.header.w, 0.5, 10.0);

            // Convert perceptual sRGB albedo to HSV so .mcmeta hue_min/hue_max degrees match image editors 1:1
            vec3 srgbPix = jzLinearToSrgbApprox(mat.albedo);
            vec3 hsv     = rgbToHsv(srgbPix);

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

    // Gently damp dark non-glowing regions (darkDampMin..1.0) so frames & crust contrast crisply without crushing to flat black
    outDarkDamp     = mix(darkDampMin, 1.0, smoothstep(texMin, max(texMean, texMin + 0.06), pixEnergy));

    // Slightly brightened & saturated diffuse-map mean color drives the unified glowing light-source hue & 3D reflection glare
    float meanLuma    = max(dot(meanColor, LUMA_WEIGHTS), 1e-4);
    vec3  satMean     = max(mix(vec3(meanLuma), meanColor, 1.44), vec3(0.0));
    float satMeanE    = max(computeLuminanceEnergy(satMean), 0.05);
    vec3  normSatMean = satMean * (pixEnergy / satMeanE);
    vec3  emissiveCol = mix(mat.albedo, normSatMean, 0.40);

    // Unified block-level light color (slightly brightened & saturated diffuse-map mean scaled by light level 1..15)
    vec3  unifiedNormCol = satMean * (max(texMean, 0.24) / satMeanE);
    outUnifiedMeanColor  = unifiedNormCol * lightNorm * maxHdrGain * 1.35;
    outUnifiedLightNorm  = lightNorm;

    // Calibrated HDR emission gain (preserves crisp 1K texture readability without bleaching emissive blocks flat white!)
    float hdrGain   = finalMask * lightNorm * maxHdrGain;

    outEmissive     = emissiveCol * hdrGain;
    outEmissiveMask = clamp(finalMask * lightNorm, 0.0, 1.0);
}

float traceVisibilityRay(vec3 origin, vec3 dir, out vec3 outTint);

// 3-head Wither lighthouse spotlights (#C0C0C0 silver-white, 20 deg inner / 39 deg outer cone)
vec3 evaluateWitherSpotlights(vec3 worldPos, vec3 shadingN, vec3 V, vec3 albedo, float roughness, float metalness, float ao, bool castShadowRay) {
    const vec3 kSpotLinearColor = vec3(0.5271, 0.5271, 0.5271); // linear #C0C0C0
    const float kCosOuter = 0.9426415; // cos(39 deg / 2)
    vec3 accum = vec3(0.0);
    for (int i = 0; i < 6; ++i) {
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
        float vis = 1.0;
        vec3 tint = vec3(1.0);
        if (castShadowRay && dist > 0.35) {
            vis = traceVisibilityRay(worldPos + shadingN * 0.035, Lspot, tint);
            if (vis <= 0.001) continue;
        }
        vec3 H = normalize(V + Lspot);
        float ndh = max(0.0, dot(shadingN, H));
        float rough = max(0.06, roughness);
        float a2 = rough * rough * rough * rough;
        float denom = ndh * ndh * (a2 - 1.0) + 1.0;
        float D = a2 / (PI * denom * denom + 1e-5);
        vec3 F0 = mix(vec3(0.04), albedo, metalness);
        vec3 spec = F0 * min(D * 0.08, 2.5);
        vec3 diff = albedo * (1.0 - metalness) * (1.0 / PI);
        accum += (diff + spec) * kSpotLinearColor * tint * (ndl * cone * atten * vis * 18.0 * mix(0.65, 1.0, ao));
    }
    return accum;
}

float traceVisibilityRayDist(vec3 origin, vec3 dir, float maxShadowDist, bool fastOpaqueTerminate, out vec3 outTint) {
    shadowPrd.visibility      = float16_t(0.0);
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
    // Near primary rays keep dappled leaf/stained-glass .rahit caustics; distant & bounce rays fast-terminate!
    bool fastOpaque = (prd.bounceIndex > 0u) || (gl_HitTEXT > 16.0);
    float maxShadowDist = (prd.bounceIndex > 0u) ? 48.0 : 96.0;
    return traceVisibilityRayDist(origin, dir, maxShadowDist, fastOpaque, outTint);
}

// ==============================================================================
// Physically-Inspired Weather Water Film Engine (Blocks, Slopes, Undersides & Entities)
// Models adhesion/contact angle, effective viscosity, cohesion/surface tension,
// stick-slip Nusselt meandering rivulets, wet wake trails, hydrophobic beaded
// droplets with smooth-min coalescence, dual-octave puddle ripples + meniscus rim,
// and Rayleigh-Taylor pendant hanging drips under overhangs.
// ==============================================================================
float weatherHash21(vec2 p) {
    return fract(sin(dot(p, vec2(127.1, 311.7))) * 43758.5453123);
}

float weatherSmin(float a, float b, float k) {
    float h = max(k - abs(a - b), 0.0) / max(k, 1e-4);
    return min(a, b) - h * h * k * 0.25;
}

void evaluateWeatherWaterFilm(
        vec3 worldPos,
        vec3 localPos,
        vec3 geomNormal,
        bool isEntity,
        bool isGlassSurface,
        float rain,
        float thunder,
        int climate,
        float skyOpen,
        float hitDist,
        float timeSec,
        inout vec3 albedo,
        inout float roughness,
        float metalness,
        inout vec3 shadingN,
        out float outCoatStrength,
        out float outCoatRoughness,
        out vec3 outCoatNormal) {
    outCoatStrength  = 0.0;
    outCoatRoughness = 0.055;
    outCoatNormal    = shadingN;

    if (rain <= 0.02 || skyOpen <= 0.01) {
        return;
    }

    float macroFade = smoothstep(56.0, 10.0, hitDist);
    float microFade = smoothstep(38.0, 5.5, hitDist);

    // Wind shear vector coupled to thunderstorm intensity
    float windAngle = 0.65 + 0.35 * sin(timeSec * 0.17);
    float windMag   = mix(0.08, 0.58, thunder) * rain;
    vec3 windVec    = vec3(cos(windAngle) * windMag, 0.0, sin(windAngle) * windMag);
    vec3 forceDir   = vec3(windVec.x, -1.0, windVec.z);

    float topFace   = smoothstep(0.55, 0.88, geomNormal.y);
    float underFace = smoothstep(-0.18, -0.72, geomNormal.y);
    float slopeW    = clamp(1.0 - max(topFace, underFace) * 0.85, 0.0, 1.0);

    if (climate == 1) {
        // Cold Biome / Blizzard: windward + upward frost/snow rime accumulation
        vec3 windHoriz = (windMag > 0.01) ? normalize(windVec) : vec3(0.8, 0.0, 0.6);
        float windward = clamp(dot(geomNormal, -windHoriz), 0.0, 1.0);
        float frostNoise = volValueNoise2D(worldPos.xz * 0.55 + vec2(worldPos.y * 0.25, 9.1));
        float frostMask = max(topFace, windward * 0.45) * skyOpen * rain * smoothstep(0.24, 0.72, frostNoise) * 0.68;
        albedo = mix(albedo, vec3(0.84, 0.90, 0.98), frostMask);
        roughness = mix(roughness, 0.34, frostMask);
        return;
    }
    if (climate != 0) {
        return;
    }

    // Adhesion (contact angle wettability) & effective viscosity (roughness/porosity drag)
    float porousness  = isGlassSurface ? 0.0 : clamp((1.0 - metalness) * smoothstep(0.26, 0.86, roughness), 0.0, 1.0);
    float adhesion    = isGlassSurface ? 0.22 : mix(0.28, 0.95, porousness);
    float hydrophobic = clamp(1.0 - adhesion, 0.0, 1.0);
    float viscosity   = mix(0.32, 1.65, porousness * 0.78 + (1.0 - rain) * 0.22);
    float wetFactor   = rain * skyOpen;

    // 1. Porous soaking darkening & base wet-film roughness reduction
    if (!isGlassSurface) {
        float soakAmt = wetFactor * adhesion * (0.55 + 0.45 * topFace + 0.22 * slopeW);
        albedo *= mix(1.0, 0.56, clamp(soakAmt * 0.88, 0.0, 0.90));
        roughness = mix(roughness, mix(0.34, 0.065, clamp(wetFactor * (0.35 + 0.65 * topFace), 0.0, 1.0)), wetFactor * (0.42 + 0.58 * topFace));
    }

    // Project gravity + wind onto surface tangent plane for physically-correct downhill flow
    vec3 projDown   = forceDir - geomNormal * dot(forceDir, geomNormal);
    float slopeMag  = length(projDown);
    vec3 flowDownW  = (slopeMag > 1e-4)
            ? (projDown / slopeMag)
            : normalize(vec3(1.0, 0.0, 0.0) - geomNormal * geomNormal.x);
    vec3 flowRightW = normalize(cross(geomNormal, flowDownW));

    // Anchor droplets on moving entities/items in object space while keeping world-gravity flow direction
    vec3 samplePos  = isEntity ? localPos : worldPos;
    vec3 basisRight = flowRightW;
    vec3 basisDown  = flowDownW;
    if (isEntity) {
        vec3 rawR = mat3(gl_WorldToObjectEXT) * flowRightW;
        vec3 rawD = mat3(gl_WorldToObjectEXT) * flowDownW;
        if (length(rawR) > 1e-4 && length(rawD) > 1e-4) {
            basisRight = normalize(rawR);
            basisDown  = normalize(rawD);
        }
    }

    vec2 fuv = vec2(dot(samplePos, basisRight), dot(samplePos, basisDown)) * (isEntity ? 2.15 : 1.0);
    vec3 normalDeltaW = vec3(0.0);
    float coatCoverage = wetFactor * (isGlassSurface ? 0.14 : (0.18 + 0.24 * topFace));
    float coatRough    = mix(0.072, 0.036, rain);

    // 2. Upward Horizontal Surfaces: world-space puddles + capillary meniscus rim + dual-octave splash ripples
    float puddleMask = 0.0;
    if (topFace > 0.04 && !isGlassSurface) {
        float puddlePatch = clamp(
                volValueNoise2D(worldPos.xz * 0.16) * 0.68
              + volValueNoise2D(worldPos.xz * 0.48 + vec2(3.7, 1.9)) * 0.32,
                0.0, 1.0);
        float threshLow  = mix(0.74, 0.44, rain);
        float threshHigh = 0.79;
        float puddleRaw  = smoothstep(threshLow, threshHigh, puddlePatch);
        puddleMask = puddleRaw * topFace * wetFactor * macroFade;

        roughness    = mix(roughness, 0.030, puddleMask);
        coatCoverage = max(coatCoverage, puddleMask * 0.92);
        coatRough    = mix(coatRough, 0.028, puddleMask);

        if (puddleMask > 0.04 && microFade > 0.01) {
            // Capillary meniscus curve around puddle boundary
            float px = volValueNoise2D((worldPos.xz + vec2(0.08, 0.0)) * 0.48 + vec2(3.7, 1.9))
                     - volValueNoise2D((worldPos.xz - vec2(0.08, 0.0)) * 0.48 + vec2(3.7, 1.9));
            float pz = volValueNoise2D((worldPos.xz + vec2(0.0, 0.08)) * 0.48 + vec2(3.7, 1.9))
                     - volValueNoise2D((worldPos.xz - vec2(0.0, 0.08)) * 0.48 + vec2(3.7, 1.9));
            float rimBand = smoothstep(0.03, 0.20, puddleRaw) * (1.0 - smoothstep(0.20, 0.56, puddleRaw));
            normalDeltaW += vec3(-px, 0.0, -pz) * (rimBand * topFace * wetFactor * microFade * 1.45);

            // Octave A: wider slow splashes
            vec2 cIdA = floor(worldPos.xz * 2.2);
            vec2 cUvA = fract(worldPos.xz * 2.2) - vec2(0.5);
            float phA = weatherHash21(cIdA);
            float cyA = fract(timeSec * mix(1.6, 2.8, rain) + phA * 5.0);
            float rA  = length(cUvA) * 2.1;
            float ringA = sin((rA - cyA * 1.15) * 26.0) * exp(-abs(rA - cyA * 1.15) * 6.0) * (1.0 - cyA);
            vec2 dirA = (length(cUvA) > 1e-3) ? normalize(cUvA) : vec2(0.0);

            // Octave B: tighter fast secondary ripples
            vec2 cIdB = floor(worldPos.xz * 4.1 + vec2(11.3, 7.7));
            vec2 cUvB = fract(worldPos.xz * 4.1 + vec2(11.3, 7.7)) - vec2(0.5);
            float phB = weatherHash21(cIdB);
            float cyB = fract(timeSec * mix(2.5, 4.3, rain) + phB * 7.0);
            float rB  = length(cUvB) * 2.2;
            float ringB = sin((rB - cyB * 1.05) * 30.0) * exp(-abs(rB - cyB * 1.05) * 7.5) * (1.0 - cyB);
            vec2 dirB = (length(cUvB) > 1e-3) ? normalize(cUvB) : vec2(0.0);

            vec2 ripSum = (dirA * ringA + dirB * ringB * 0.65) * (puddleMask * microFade * 0.24);
            normalDeltaW += vec3(ripSum.x, 0.0, ripSum.y);
        }
    }

    // 3. Cohesive Meandering Rivulets + Stick-Slip Gravity Flow + Wet Wake Trails (Walls, Slopes, Roofs, Entities)
    if (slopeW > 0.06 && microFade > 0.01) {
        float warp = (volValueNoise2D(vec2(fuv.x * 2.4, fuv.y * 0.55)) - 0.5) * 0.42
                   + (volValueNoise2D(vec2(fuv.x * 5.2 + 7.3, fuv.y * 1.15)) - 0.5) * 0.16;
        float laneFreq  = isEntity ? 3.8 : 2.8;
        float laneCoord = (fuv.x + warp) * laneFreq;
        float laneId    = floor(laneCoord);
        float laneLocal = fract(laneCoord) - 0.5;
        float laneRand  = weatherHash21(vec2(laneId, isEntity ? 41.0 : 17.0));
        float laneActive = step(mix(0.76, 0.12, rain * (0.62 + 0.38 * hydrophobic)), laneRand);

        if (laneActive > 0.5) {
            float baseSpeed = (0.35 + 1.45 * rain * rain) * (0.45 + 0.85 * slopeMag) / max(viscosity, 0.25);
            float laneSpeed = baseSpeed * (0.72 + 0.56 * fract(laneRand * 13.7));
            float phaseRaw  = timeSec * laneSpeed - fuv.y * (isEntity ? 0.95 : 0.72) + laneRand * 19.3;
            // Stick-slip hesitation pulse (droplet pauses briefly, coalesces, then accelerates downward)
            float flowPhase = phaseRaw + 0.22 * sin(phaseRaw * 1.9);
            float segCell   = floor(flowPhase);
            float segT      = fract(flowPhase); // 0 = leading teardrop meniscus, 1 = tail wake

            float lateralJit = (weatherHash21(vec2(laneId * 1.7, segCell * 3.1)) - 0.5) * 0.14;
            float dx = laneLocal - lateralJit;

            // Teardrop head profile (fat meniscus bead near segT=0.14) + narrow cohesive capillary trail
            float headR    = mix(0.11, 0.19, rain) * mix(0.85, 1.18, hydrophobic);
            float dyHead   = (segT - 0.14) * 2.6;
            float headDist = length(vec2(dx / max(headR, 0.04), dyHead));
            float headMask = (1.0 - smoothstep(0.65, 1.0, headDist)) * slopeW * wetFactor * microFade;

            float trailWidth = headR * 0.42;
            float trailFade  = smoothstep(0.12, 0.22, segT) * (1.0 - smoothstep(0.32, 0.96, segT));
            float trailMask  = (1.0 - smoothstep(trailWidth * 0.45, trailWidth, abs(dx))) * trailFade * slopeW * wetFactor * microFade;

            // Persistent thin glossy track left behind by repeated rivulets (adhesion hysteresis)
            float trackMask  = (1.0 - smoothstep(trailWidth * 0.6, trailWidth * 1.35, abs(dx))) * (0.28 + 0.35 * adhesion) * slopeW * wetFactor * microFade;

            float streamCoat = max(headMask * 0.96, max(trailMask * 0.72, trackMask * 0.32));
            if (streamCoat > 0.01) {
                coatCoverage = max(coatCoverage, streamCoat);
                coatRough    = mix(coatRough, 0.032, clamp(streamCoat, 0.0, 1.0));
                if (!isGlassSurface) {
                    roughness = mix(roughness, 0.048, clamp(max(headMask, trailMask * 0.85), 0.0, 1.0));
                    albedo   *= mix(1.0, 0.78, trackMask * adhesion * 0.6);
                }
                // Convex liquid meniscus normal perturbation (bulging teardrop lens + curved trail ridge)
                float headGradX = clamp(dx / max(headR, 0.04), -1.0, 1.0) * headMask * 0.68;
                float headGradY = clamp(dyHead, -1.0, 1.0) * headMask * 0.46;
                float trailGradX = clamp(dx / max(trailWidth, 0.03), -1.0, 1.0) * trailMask * 0.26;
                normalDeltaW += flowRightW * (headGradX + trailGradX) + flowDownW * headGradY;
            }
        }
    }

    // 4. Hydrophobic Beaded Micro-Droplets with Smooth-Min Coalescence (stronger on metals, glass, diamond & armor)
    float beadEnv = clamp((1.0 - puddleMask * 0.9) * (1.0 - underFace * 0.65), 0.0, 1.0)
                  * mix(0.26, 1.0, hydrophobic) * clamp(rain * 1.25, 0.0, 1.0) * skyOpen * microFade;
    if (beadEnv > 0.05) {
        float stretchY = mix(1.0, 1.32, slopeMag);
        // Layer A: fine beads
        float freqA = isEntity ? 16.0 : 8.2;
        vec2 gA  = vec2(fuv.x * freqA, fuv.y * freqA / stretchY);
        vec2 idA = floor(gA);
        vec2 uvA = fract(gA) - vec2(0.5);
        vec2 jA  = vec2(weatherHash21(idA) - 0.5, weatherHash21(idA + vec2(17.3, 9.2)) - 0.5) * 0.42;
        float rA = mix(0.10, 0.22, weatherHash21(idA + vec2(3.1, 29.7))) * mix(0.85, 1.20, rain);
        vec2 dA  = uvA - jA;
        float sdA = length(dA) - rA;

        // Layer B: slightly larger coalescing drops
        float freqB = isEntity ? 9.5 : 4.8;
        vec2 gB  = vec2(fuv.x * freqB + 5.7, fuv.y * freqB / stretchY + 2.3);
        vec2 idB = floor(gB);
        vec2 uvB = fract(gB) - vec2(0.5);
        vec2 jB  = vec2(weatherHash21(idB + vec2(4.4, 8.8)) - 0.5, weatherHash21(idB + vec2(21.1, 1.7)) - 0.5) * 0.40;
        float rB = mix(0.08, 0.19, weatherHash21(idB + vec2(13.5, 6.2))) * mix(0.85, 1.25, rain);
        vec2 dB  = uvB - jB;
        float sdB = length(dB) - rB;

        // Smooth-min surface-tension neck coalescence between overlapping droplets
        float sdCoal = weatherSmin(sdA, sdB, 0.09);
        float beadMask = (1.0 - smoothstep(-0.025, 0.02, sdCoal)) * beadEnv;
        if (beadMask > 0.02) {
            vec2 gradDir = (sdA <= sdB) ? (dA / max(rA, 0.04)) : (dB / max(rB, 0.04));
            normalDeltaW += (flowRightW * gradDir.x + flowDownW * gradDir.y) * (beadMask * 0.58);
            coatCoverage = max(coatCoverage, beadMask * 0.88);
            coatRough    = mix(coatRough, 0.032, beadMask);
            if (!isGlassSurface) {
                roughness = mix(roughness, 0.045, beadMask * 0.90);
            }
        }
    }

    // 5. Underside / Overhang Rayleigh-Taylor Pendant Hanging Drips
    if (underFace > 0.05 && microFade > 0.01) {
        float dripFreq = isEntity ? 7.5 : 3.2;
        vec2 dGrid = vec2(dot(samplePos, basisRight), dot(samplePos, basisDown)) * dripFreq;
        vec2 dId   = floor(dGrid);
        vec2 dUv   = fract(dGrid) - vec2(0.5);
        float dRnd = weatherHash21(dId + vec2(37.1, 13.7));
        if (dRnd > mix(0.72, 0.28, rain)) {
            float cycle = fract(timeSec * mix(0.45, 1.35, rain) / max(viscosity * 0.7, 0.35) + dRnd * 6.0);
            // Slow gravitational swelling -> abrupt pinch-off release
            float swell = smoothstep(0.0, 0.78, cycle) * (1.0 - smoothstep(0.84, 0.96, cycle));
            float dripR = mix(0.05, 0.20, swell);
            float distD = length(dUv);
            float dripMask = (1.0 - smoothstep(dripR * 0.55, dripR, distD)) * underFace * wetFactor * microFade;
            if (dripMask > 0.02) {
                vec2 gD = dUv / max(dripR, 0.03);
                normalDeltaW += (flowRightW * gD.x + flowDownW * gD.y) * (dripMask * (0.45 + 0.55 * swell));
                coatCoverage = max(coatCoverage, dripMask * 0.95);
                coatRough    = mix(coatRough, 0.028, dripMask);
                if (!isGlassSurface) {
                    roughness = mix(roughness, 0.038, dripMask);
                }
            }
        }
    }

    if (dot(normalDeltaW, normalDeltaW) > 1e-6) {
        shadingN = normalize(shadingN + normalDeltaW);
    }
    outCoatStrength  = clamp(coatCoverage, 0.0, 1.0);
    outCoatRoughness = clamp(coatRough, 0.028, 0.14);
    outCoatNormal    = shadingN;
}

void main() {
    prd.hitT    = gl_HitTEXT;
    prd.hitKind = 1u;

    vec3 worldPos = gl_WorldRayOriginEXT + gl_WorldRayDirectionEXT * gl_HitTEXT;
    prd.worldPos  = worldPos;

    uint instanceIdx = uint(max(0, gl_InstanceCustomIndexEXT));
    GeometryInstanceRecord rec = instanceRecords[instanceIdx];

    f16vec2 bary16 = f16vec2(attribs);
    DecodedSurface16 surf16 = evaluateGeometryFP16(rec, worldPos, bary16);

    vec3 geomNormal = normalize(vec3(surf16.geomNormal16));
    bool enteringFrontFace = (dot(geomNormal, gl_WorldRayDirectionEXT) <= 0.0);
    if (!enteringFrontFace) {
        geomNormal = -geomNormal;
    }

    vec3 V = normalize(-gl_WorldRayDirectionEXT);
    vec3 L = normalize(camera.sunDirection.xyz);

    uint pbrFlags = (rec.materialInfo.y & 0xFFFFu) | surf16.ktx2PbrFlags;
    bool incomingSpecRefl = (prd.transKind == 4u);
    bool isDhInstance = ((rec.materialInfo.y & PBR_FLAG_DH_RASTER_SHADED) != 0u)
                     || ((pbrFlags & PBR_FLAG_DH_PALETTE_NOISE) != 0u);
    bool isEntityPart = ((rec.materialInfo.y & PBR_FLAG_IS_ENTITY_PART) != 0u);
    bool isFastDiffuseBounce = (prd.bounceIndex > 0u && !incomingSpecRefl);
    bool useRasterShadeOnly = (isDhRasterShadingOnly() && isDhInstance)
            || (isAdaptiveDistRasterEnabled() && prd.bounceIndex == 0u && !incomingSpecRefl
                && !isEntityPart && gl_HitTEXT >= getAdaptiveRtCutoffDist());

    PbrMaterialSample mat = evaluate5ChannelPBR(surf16, rec, worldPos, V, gl_HitTEXT, isFastDiffuseBounce || useRasterShadeOnly);

    prd.transKind  = 0u;
    prd.hitAlpha   = toFp16Unit(mat.alpha);
    prd.waterColor = toFp16Unit3(mat.waterTint);
    bool isGlass = false;
    if ((pbrFlags & PBR_FLAG_TRANSLUCENT) != 0u) {
        if (mat.isWater) {
            prd.hitKind = 2u; // Water surface
            prd.transKind = enteringFrontFace ? 1u : 3u;
        } else if (mat.alpha >= 0.90) {
            // Solid opaque glass frame/bezel border (alpha ~ 255 in glass_panes/*.ktx2):
            // Render as solid opaque Materialize 5-channel PBR so frames have crisp metal/stone relief!
            prd.hitKind = 1u;
            isGlass = false;
        } else {
            // Crystal-clear or stained glass pane interior (alpha ~ 4..77 in glass_panes/*.ktx2):
            // Keep smooth optical dielectric roughness so reflections & refracted world stay razor-sharp!
            isGlass = true;
            prd.hitKind = 2u;
            prd.transKind = enteringFrontFace ? 2u : 5u; // 2=entering glass/ice, 5=exiting glass/ice
            mat.roughness = min(mat.roughness, 0.05);
            mat.metalness = 0.0;
        }
    } else if ((pbrFlags & PBR_FLAG_CLEARCOAT) != 0u && mat.roughness < 0.14 && mat.metalness < 0.05) {
        // Diamond IOR (2.417) + Transmission + Spectral Dispersion (only glossy diamond pixels; matte wood handles stay opaque!)
        prd.hitKind = 2u;
        prd.transKind = enteringFrontFace ? 6u : 7u;
        mat.roughness = min(mat.roughness, 0.025);
        mat.metalness = 0.0;
    }

    uint packedOverlay = (rec.materialInfo.z >> 16u) & 0xFFFFu;
    if (packedOverlay == 0x0003u) {
        mat.albedo = mix(mat.albedo, vec3(1.0, 0.15, 0.15), 0.55);
    } else if (packedOverlay == 0x0007u) {
        mat.albedo = mix(mat.albedo, vec3(1.0, 1.0, 1.0), 0.75);
    }

    vec3 shadingN = mat.worldNormal;
    if (dot(shadingN, geomNormal) < 0.0) {
        shadingN = normalize(mix(geomNormal, shadingN - geomNormal * dot(shadingN, geomNormal), 0.5));
    }

    // -------------------------------------------------------------------------
    // FAST PATH A: Secondary Diffuse GI Bounce (prd.bounceIndex > 0 && !specRefl)
    // Cuts register pressure & shader cost ~4x with zero visible GI loss!
    // -------------------------------------------------------------------------
    if (isFastDiffuseBounce) {
        uint packedL = rec.materialInfo.z & 0xFFFFu;
        float bLight = surf16.blockLightNorm;
        float sLight = surf16.skyLightNorm;
        if (packedL != 0u) {
            bLight = max(bLight, float(packedL & 0xFFu) / 240.0);
            sLight = min(sLight, float((packedL >> 8u) & 0xFFu) / 240.0);
        }
        bool endD = isEndDimension();
        bool netherD = isNetherDimension();
        vec3 bounceRad = vec3(0.0);
        float sunElevF = smoothstep(-0.06, 0.10, L.y);
        if (!endD && !netherD && camera.sunDirection.w > 0.001 && sunElevF > 0.001 && dot(geomNormal, L) > 0.0) {
            vec3 shT = vec3(1.0);
            float vis = 1.0;
            if (push.enableShadows != 0u) {
                bool inSm = false;
                float smVis = sampleSunShadowMapPcf(worldPos, geomNormal, gl_HitTEXT, vec2(0.25, 0.75), false, inSm);
                vis = inSm ? smVis : traceVisibilityRayDist(worldPos + geomNormal * 0.015, L, 48.0, true, shT);
            }
            if (vis > 0.01) {
                float tw = exp(-jzSqr((L.y - 0.04) * (1.0 / 0.16)));
                vec3 sCol = mix(vec3(3.35, 3.12, 2.75), vec3(3.55, 0.96, 0.28), clamp(tw * 1.15, 0.0, 1.0))
                          * camera.sunDirection.w * sunElevF * shT;
                bounceRad += (mat.albedo / PI) * dot(geomNormal, L) * sCol * vis;
            }
        }
        float nightD = mix(0.12, 1.0, smoothstep(-0.20, 0.22, L.y));
        float skyTerm = endD ? 0.85 : (netherD ? 0.35 : (sLight * sLight * nightD));
        vec3 fastSky = sampleFastSkyIrradiance(geomNormal, L, endD);
        bounceRad += mat.albedo * fastSky * max(0.45, camera.skyHorizon.w) * 0.85 * skyTerm;
        bounceRad += mat.albedo * vec3(2.4, 1.38, 0.54) * pow(bLight, 2.3);
        float emitM = 0.0;
        if ((pbrFlags & PBR_FLAG_EMISSIVE) != 0u) {
            float eLum = computeLuminanceEnergy(mat.albedo);
            bounceRad += mat.albedo * max(1.8, 3.4 * eLum);
            emitM = clamp(0.65 + eLum * 0.5, 0.0, 1.0);
            prd.waterColor = toFp16Hdr(mat.albedo * 2.2);
        }
        prd.albedo = toFp16Unit3(mat.albedo);
        prd.roughness = toFp16Unit(mat.roughness);
        prd.metallic = toFp16Unit(mat.metalness);
        prd.normal = toFp16Norm3(geomNormal);
        prd.geomNormal = toFp16Norm3(geomNormal);
        prd.ao = toFp16Unit(mat.ao);
        prd.skyLight = toFp16Unit(sLight);
        prd.blockLight = toFp16Unit(bLight);
        prd.emissiveMask = toFp16Unit(emitM);
        prd.sunVisibility = float16_t(0.0);
        prd.radiance = toFp16Hdr(bounceRad * vec3(prd.transmittanceTint));
        return;
    }

    // -------------------------------------------------------------------------
    // FAST PATH B: Distant Horizons Rasterization Shading OR Resolution-Adaptive
    // Distant Standard Chunk Rasterization Shading (ZERO RT shadow/GI/refl rays!)
    // -------------------------------------------------------------------------
    if (useRasterShadeOnly) {
        uint packedL = rec.materialInfo.z & 0xFFFFu;
        float bLight = surf16.blockLightNorm;
        float sLight = surf16.skyLightNorm;
        if (packedL != 0u) {
            bLight = max(bLight, float(packedL & 0xFFu) / 240.0);
            sLight = min(sLight, float((packedL >> 8u) & 0xFFu) / 240.0);
        }
        bool endD = isEndDimension();
        bool netherD = isNetherDimension();
        float sunElevF = smoothstep(-0.06, 0.10, L.y);
        float sunTw = exp(-jzSqr((L.y - 0.04) * (1.0 / 0.16)));
        float nightD = mix(0.12, 1.0, smoothstep(-0.20, 0.22, L.y));
        float ndl = max(0.0, dot(shadingN, L));
        float horizonShadow = smoothstep(-0.08, 0.22, dot(geomNormal, L));

        vec3 direct = vec3(0.0);
        if (!endD && !netherD && camera.sunDirection.w > 0.001 && sunElevF > 0.001 && ndl > 0.0) {
            vec3 sunCol = mix(vec3(3.35, 3.12, 2.75), vec3(3.55, 0.96, 0.28), clamp(sunTw * 1.15, 0.0, 1.0))
                        * camera.sunDirection.w * sunElevF;
            vec3 H = normalize(V + L);
            float ndv = max(0.05, dot(shadingN, V));
            float ndh = max(0.0, dot(shadingN, H));
            float vdh = max(0.0, dot(V, H));
            vec3 F0 = mat.isWater ? vec3(0.02) : mix(vec3(0.04), mat.albedo, mat.metalness);
            vec3 F = F0 + (vec3(1.0) - F0) * jzPow5(1.0 - vdh);
            float rEff = clamp(mat.roughness, 0.06, 0.96);
            float a = rEff * rEff;
            float a2 = max(1e-4, a * a);
            float den = ndh * ndh * (a2 - 1.0) + 1.0;
            float D = a2 / (PI * den * den + 1e-5);
            float k = (rEff + 1.0) * (rEff + 1.0) * 0.125;
            float G = (ndv / (ndv * (1.0 - k) + k)) * (ndl / (ndl * (1.0 - k) + k));
            vec3 spec = (D * G * F) / max(4.0 * ndv * ndl, 0.05);
            vec3 diff = (vec3(1.0) - F) * 0.96 * (1.0 - mat.metalness) * (mat.albedo / PI);
            direct = (diff + spec) * ndl * sunCol * horizonShadow * mix(0.84, 1.0, mat.ao);
        }

        float skyTerm = endD ? 0.85 : (netherD ? 0.35 : (sLight * sLight * nightD));
        vec3 fastSky = sampleFastSkyIrradiance(shadingN, L, endD);
        vec3 brickIrr = queryIrradianceBrickCache(worldPos);
        vec3 indirect = mat.albedo * (1.0 - mat.metalness) * (fastSky * max(0.45, camera.skyHorizon.w) * 0.85 * skyTerm + brickIrr * 0.25) * mat.ao;
        if (mat.isWater) {
            float ndvW = max(0.04, dot(shadingN, V));
            float fW = 0.02 + 0.98 * jzPow5(1.0 - ndvW);
            vec3 rW = reflect(-V, shadingN);
            float unusedT;
            vec3 skyRefl = samplePanoramicSky(normalize(vec3(rW.x, max(0.02, rW.y), rW.z)), L, 2.5, unusedT);
            indirect = mix(mat.waterTint * fastSky * 0.65 * skyTerm, skyRefl, clamp(fW * 1.15, 0.08, 0.88));
        }
        vec3 torchL = mat.albedo * vec3(2.4, 1.38, 0.54) * pow(bLight, 2.3) * mat.ao;
        vec3 witherSpotL = evaluateWitherSpotlights(worldPos, shadingN, V, mat.albedo, mat.roughness, mat.metalness, mat.ao, false);
        vec3 emitL = ((pbrFlags & PBR_FLAG_EMISSIVE) != 0u) ? (mat.albedo * 2.4) : vec3(0.0);

        prd.hitKind = 1u;
        prd.transKind = 11u; // Raster-shaded terminal hit -> RayGen skips secondary GI/refl/ReSTIR!
        prd.albedo = toFp16Unit3(mat.albedo);
        prd.roughness = toFp16Unit(mat.roughness);
        prd.metallic = toFp16Unit(mat.metalness);
        prd.normal = toFp16Norm3(shadingN);
        prd.geomNormal = toFp16Norm3(geomNormal);
        prd.ao = toFp16Unit(mat.ao);
        prd.skyLight = toFp16Unit(sLight);
        prd.blockLight = toFp16Unit(bLight);
        prd.emissiveMask = float16_t(((pbrFlags & PBR_FLAG_EMISSIVE) != 0u) ? 0.85 : 0.0);
        prd.sunVisibility = toFp16Unit(horizonShadow);
        prd.radiance = toFp16Hdr((direct + indirect + torchL + witherSpotL + emitL) * vec3(prd.transmittanceTint));
        return;
    }

    // Dynamic Weather Water Film (adhesion, viscosity, cohesion, rivulets, wet trails, beads, ripples, drips) & Lightning
    vec3 weatherLightningAdd = vec3(0.0);
    float weatherCoatStrength = 0.0;
    float weatherCoatRoughness = 0.055;
    vec3 weatherCoatNormal = shadingN;
    float weatherSkyOpen = 0.0;
    if (!isEndDimension() && !isNetherDimension() && !mat.isWater) {
        float rain = getFluidRainStrength();
        float flash = getCloudLightningFlash();
        if (rain > 0.02 || flash > 0.01) {
            float thunder = getCloudThunderStrength();
            int climate = getWeatherClimateMode();
            float weatherSkyNorm = surf16.skyLightNorm;
            uint weatherPackedLight = rec.materialInfo.z & 0xFFFFu;
            if (weatherPackedLight != 0u) {
                weatherSkyNorm = min(weatherSkyNorm, float((weatherPackedLight >> 8u) & 0xFFu) / 240.0);
            }
            weatherSkyOpen = smoothstep(0.48, 0.90, weatherSkyNorm);
            if (rain > 0.02 && weatherSkyOpen > 0.01) {
                vec3 localHitPos = isEntityPart ? (gl_ObjectRayOriginEXT + gl_ObjectRayDirectionEXT * gl_HitTEXT) : worldPos;
                evaluateWeatherWaterFilm(
                        worldPos, localHitPos, geomNormal, isEntityPart, isGlass,
                        rain, thunder, climate, weatherSkyOpen, gl_HitTEXT, camera.camPos.w,
                        mat.albedo, mat.roughness, mat.metalness, shadingN,
                        weatherCoatStrength, weatherCoatRoughness, weatherCoatNormal);
            }
            if (flash > 0.01 && weatherSkyOpen > 0.02) {
                float skyFacing = clamp(shadingN.y * 0.5 + 0.5, 0.15, 1.0);
                weatherLightningAdd = mat.albedo * vec3(0.95, 1.25, 2.05) * (flash * weatherSkyOpen * skyFacing * 0.65);
            }
        }
    }

    // Ensure shading normal lies in front hemisphere wrt geometric normal
    if (dot(shadingN, geomNormal) < 0.0) {
        shadingN = normalize(mix(geomNormal, shadingN - geomNormal * dot(shadingN, geomNormal), 0.5));
    }

    prd.albedo     = toFp16Unit3(mat.albedo);
    prd.roughness  = toFp16Unit(mat.roughness);
    prd.metallic   = toFp16Unit(mat.metalness);
    prd.normal     = toFp16Norm3(shadingN);
    prd.geomNormal = toFp16Norm3(geomNormal);
    prd.ao         = toFp16Unit(mat.ao);

    uint seed = prd.rngSeed ^ uint(gl_PrimitiveID * 1664525u + 1013904223u);
    // True 50%-centered 3D world-space & G-Buffer depth displacement:
    //   h > 50% -> pomWorldOffset > 0 -> protrudes OUTWARD past the Minecraft bounding box (closer hitT)
    //   h == 50% -> pomWorldOffset == 0 -> flush with exact Minecraft bounding box
    //   h < 50% -> pomWorldOffset < 0 -> recessed INWARD below the bounding box (further hitT)
    float clampedPomOff = clamp(mat.pomWorldOffset, -0.095, 0.095);
    vec3 displacedOrigin = worldPos + geomNormal * clampedPomOff;
    if (abs(clampedPomOff) > 1e-4) {
        prd.worldPos = displacedOrigin;
        prd.hitT = max(push.rayMinDist, gl_HitTEXT - clampedPomOff / max(abs(dot(V, geomNormal)), 0.22));
    }
    // Larger shadow origin bias on FP16-quantized entity bones prevents horizontal black shadow-acne striping
    float shadowBias = isEntityPart ? 0.042 : 0.012;
    vec3 shadowOrigin = displacedOrigin + geomNormal * shadowBias;

    bool endDim = isEndDimension();
    bool netherDim = isNetherDimension();
    bool hasCelestial = !endDim && !netherDim;

    // Direct Sun / Moon NEE (Overworld) OR Directional Spiral-Galaxy / Accretion + Pulsar Key Light (The End)
    vec3 sunLight = vec3(0.0);
    float savedSunVis = 0.0;
    float savedPulsarVis = 0.0;
    float sunElevationFade = smoothstep(-0.06, 0.10, L.y);
    float sunTwilight      = exp(-jzSqr((L.y - 0.04) * (1.0 / 0.16)));
    if (endDim) {
        vec3 endKeyCol;
        vec3 endKeyDir = findEndNebulaKeyLight(endKeyCol);
        if (dot(shadingN, endKeyDir) > 0.0) {
            uint sSoft = getShadowSoftness();
            float endPenumbra = isEndBlackHoleEnabled()
            ? clamp(0.024 + 0.034 * getEndBlackHoleSize(), 0.024, 0.090)
            : ((sSoft == 0u) ? 0.0 : ((sSoft == 2u) ? 0.025 : 0.010));
            vec3 endShadowDir = (prd.bounceIndex == 0u && endPenumbra > 0.0)
            ? jitterConeDirection(endKeyDir, endPenumbra, rchitRand(seed), rchitRand(seed))
            : endKeyDir;
            float endVis = 0.0;
            vec3 endTint = vec3(1.0);
            if (dot(geomNormal, endShadowDir) > 0.0) {
                endVis = (push.enableShadows != 0u) ? traceVisibilityRay(shadowOrigin, endShadowDir, endTint) : 1.0;
            }
            savedSunVis = endVis * mat.pomShadow;
            if (savedSunVis > 0.01) {
                float bhKeyScale = isEndBlackHoleEnabled()
                ? mix(2.60, 4.45, clamp((getEndBlackHoleSize() - 0.35) / 2.15, 0.0, 1.0))
                : 2.15;
                vec3 cosmicKey = endKeyCol * endTint * bhKeyScale;
                vec3 pbrEnd = mat.isWater
                ? evaluateWaterDirectBRDF(shadingN, V, endKeyDir, mat.roughness, mat.waterTint)
                : (isGlass
                ? evaluateGlassDirectBRDF(shadingN, V, endKeyDir, mat.roughness, mat.albedo, mat.alpha)
                : evaluateOmegaPBR(shadingN, mat.worldTangent, mat.worldBitangent, V, endKeyDir,
                                   mat.albedo, mat.roughness, mat.metalness, mat.edge));
                sunLight = pbrEnd * cosmicKey * savedSunVis * mix(0.75, 1.0, mat.ao);
            }
        }
        if (isEndPulsarEnabled()) {
            vec3 pDir = getEndPulsarDir(camera.camPos.w);
            if (dot(shadingN, pDir) > 0.0) {
                float pScale = getEndPulsarSize();
                float pPenumbra = clamp(0.012 + 0.018 * pScale, 0.012, 0.048);
                vec2 pBlue = spatioTemporalBlueNoise2D(uvec2(gl_LaunchIDEXT.xy), camera.screenDim.z, 37u);
                vec3 pShadowDir = (prd.bounceIndex == 0u && pPenumbra > 0.0)
                ? jitterConeDirection(pDir, pPenumbra, pBlue.x, pBlue.y)
                : pDir;
                float pVis = 0.0;
                vec3 pTint = vec3(1.0);
                if (dot(geomNormal, pShadowDir) > 0.0) {
                    pVis = (push.enableShadows != 0u) ? traceVisibilityRay(shadowOrigin, pShadowDir, pTint) : 1.0;
                }
                savedPulsarVis = pVis * mat.pomShadow;
                if (savedPulsarVis > 0.01) {
                    vec3 sAxis, sU, sV, mAxis;
                    getEndPulsarAxes(pDir, sAxis, sU, sV, mAxis);
                    float aimSurge = evaluateEndPulsarBeamAim(pDir, mAxis);
                    float pKeyScale = mix(1.45, 3.10, clamp((pScale - 0.35) / 2.15, 0.0, 1.0)) * (0.65 + 1.05 * aimSurge);
                    vec3 pulsarKeyCol = mix(vec3(0.010, 0.280, 1.380), vec3(0.320, 0.660, 1.550), aimSurge * 0.70) * pTint * pKeyScale;
                    vec3 pbrPulsar = mat.isWater
                    ? evaluateWaterDirectBRDF(shadingN, V, pDir, mat.roughness, mat.waterTint)
                    : (isGlass
                    ? evaluateGlassDirectBRDF(shadingN, V, pDir, mat.roughness, mat.albedo, mat.alpha)
                    : evaluateOmegaPBR(shadingN, mat.worldTangent, mat.worldBitangent, V, pDir,
                                       mat.albedo, mat.roughness, mat.metalness, mat.edge, pbrFlags));
                    sunLight += pbrPulsar * pulsarKeyCol * savedPulsarVis * mix(0.75, 1.0, mat.ao);
                }
            }
        }
    } else if (hasCelestial && camera.sunDirection.w > 0.001 && sunElevationFade > 0.001
            && (dot(shadingN, L) > -0.45 || (pbrFlags & (PBR_FLAG_ALPHA_CUTOUT | PBR_FLAG_FOLIAGE_TINT | PBR_FLAG_IS_ENTITY_PART)) != 0u)) {
        uint sSoft = getShadowSoftness();
        float sunPenumbraBase = (sSoft == 0u) ? 0.0 : ((sSoft == 2u) ? 0.022 : 0.008);
        // Distance-tapered penumbra keeps soft contact shadows close up while distant rays stay warp-coherent!
        float sunPenumbra = sunPenumbraBase * smoothstep(28.0, 6.0, gl_HitTEXT);
        vec2 sunBlue = spatioTemporalBlueNoise2D(uvec2(gl_LaunchIDEXT.xy), camera.screenDim.z, 11u);
        vec3 sunShadowDir = (prd.bounceIndex == 0u && sunPenumbra > 0.0)
                ? jitterConeDirection(L, sunPenumbra, sunBlue.x, sunBlue.y)
                : L;
        float shadowVisibility = 0.0;
        vec3  shadowTint       = vec3(1.0);
        bool backLitFoliage = ((pbrFlags & (PBR_FLAG_ALPHA_CUTOUT | PBR_FLAG_FOLIAGE_TINT)) != 0u) && (dot(geomNormal, sunShadowDir) <= 0.0);
        float adaptiveBlend = 0.0;
        bool useAdaptiveBlend = isAdaptiveDistRasterEnabled() && prd.bounceIndex == 0u && !incomingSpecRefl && !isEntityPart;
        if (useAdaptiveBlend) {
            float cutD = getAdaptiveRtCutoffDist();
            float blendW = getAdaptiveRasterBlendWidth();
            adaptiveBlend = smoothstep(cutD - blendW, cutD, gl_HitTEXT);
        }
        float horizonSh = smoothstep(-0.08, 0.22, dot(geomNormal, L));
        if (useAdaptiveBlend && adaptiveBlend >= 0.99) {
            shadowVisibility = horizonSh;
        } else if (dot(geomNormal, sunShadowDir) > 0.0 || backLitFoliage) {
            if (push.enableShadows != 0u) {
                bool inSm = false;
                vec3 smNormal = backLitFoliage ? -geomNormal : geomNormal;
                float smVis = sampleSunShadowMapPcf(worldPos, smNormal, gl_HitTEXT, sunBlue, prd.bounceIndex == 0u, inSm);
                if (inSm) {
                    shadowVisibility = smVis;
                } else {
                    vec3 traceOrig = backLitFoliage ? (displacedOrigin - geomNormal * 0.015) : shadowOrigin;
                    shadowVisibility = traceVisibilityRay(traceOrig, sunShadowDir, shadowTint);
                }
            } else {
                shadowVisibility = 1.0;
            }
        }
        savedSunVis = shadowVisibility * (backLitFoliage ? 1.0 : mat.pomShadow);
        if (useAdaptiveBlend && adaptiveBlend > 0.001 && adaptiveBlend < 0.99) {
            savedSunVis = mix(savedSunVis, horizonSh, adaptiveBlend);
        }
        if (savedSunVis > 0.01) {
            vec3 noonSun   = vec3(3.35, 3.12, 2.75);
            vec3 sunsetSun = vec3(3.55, 0.96, 0.28);
            vec3 sunColor  = mix(noonSun, sunsetSun, clamp(sunTwilight * 1.15, 0.0, 1.0))
                           * camera.sunDirection.w * sunElevationFade * shadowTint;
            vec3 pbrDirect = mat.isWater
                    ? evaluateWaterDirectBRDF(shadingN, V, L, mat.roughness, mat.waterTint)
                    : (isGlass
                            ? evaluateGlassDirectBRDF(shadingN, V, L, mat.roughness, mat.albedo, mat.alpha)
                            : evaluateOmegaPBR(shadingN, mat.worldTangent, mat.worldBitangent, V, L, mat.albedo, mat.roughness, mat.metalness, mat.edge, pbrFlags));
            sunLight = pbrDirect * sunColor * savedSunVis * mix(0.84, 1.0, mat.ao);
        }
    }

    // Direct Moon NEE (Overworld night only; skip dual Sun+Moon visibility rays during bright twilight!)
    vec3 moonLight = vec3(0.0);
    vec3 Lmoon = normalize(-L);
    float moonElevation = smoothstep(-0.02, 0.14, Lmoon.y);
    if (hasCelestial && sunElevationFade < 0.12 && moonElevation > 0.01 && dot(shadingN, Lmoon) > 0.0) {
        float moonVis = 0.0;
        vec3 moonTint = vec3(1.0);
        if (dot(geomNormal, Lmoon) > 0.0) {
            if (push.enableShadows != 0u) {
                bool inMoonSm = false;
                vec2 mBlue = spatioTemporalBlueNoise2D(uvec2(gl_LaunchIDEXT.xy), camera.screenDim.z, 29u);
                float smMoon = sampleCelestialShadowMapPcf(worldPos, geomNormal, gl_HitTEXT, mBlue, prd.bounceIndex == 0u, true, inMoonSm);
                moonVis = inMoonSm
                        ? smMoon
                        : traceVisibilityRayDist(shadowOrigin, Lmoon, 128.0, (prd.bounceIndex > 0u) || (gl_HitTEXT > 40.0), moonTint);
            } else {
                moonVis = 1.0;
            }
        }
        if (moonVis > 0.01) {
            vec3 moonColor = vec3(0.30, 0.40, 0.66) * moonElevation * moonTint;
            vec3 pbrMoon   = mat.isWater
                    ? evaluateWaterDirectBRDF(shadingN, V, Lmoon, mat.roughness, mat.waterTint)
                    : (isGlass
                            ? evaluateGlassDirectBRDF(shadingN, V, Lmoon, mat.roughness, mat.albedo, mat.alpha)
                            : evaluateOmegaPBR(shadingN, mat.worldTangent, mat.worldBitangent, V, Lmoon, mat.albedo, mat.roughness, mat.metalness, mat.edge, pbrFlags));
            moonLight = pbrMoon * moonColor * moonVis * mat.pomShadow * mix(0.84, 1.0, mat.ao);
        }
    }

    // Real per-vertex Minecraft UV2 lightmap (zero fake 0xF0F0 fullbright washout!)
    uint packedLight     = rec.materialInfo.z & 0xFFFFu;
    float blockLightNorm = surf16.blockLightNorm;
    float skyLightNorm   = surf16.skyLightNorm;
    if (packedLight != 0u) {
        blockLightNorm = max(blockLightNorm, float(packedLight & 0xFFu) / 240.0);
        skyLightNorm   = min(skyLightNorm, float((packedLight >> 8u) & 0xFFu) / 240.0);
    }

    // Energy-conserving Panorama-Scanned IBL:
    //   - Overworld: modulated by true UV2 skyLight & day/night luminance
    //   - The End:   strictly driven by scanned skyboxEndSampler cosmic purple galaxies & nebulae (zero Overworld ambient boost!)
    //   - The Nether: dim volcanic cavern ambient
    float nightDim   = mix(0.12, 1.0, smoothstep(-0.20, 0.22, L.y));
    // In The End: accretion disk, pulsar & nebula sky bathe exposed island faces strongly while overhangs carve deep indigo contrast
    bool bhActive = endDim && (isEndBlackHoleEnabled() || isEndPulsarEnabled());
    float endOpenVis = max(skyLightNorm, max(savedSunVis, savedPulsarVis) * 0.85);
    float skyVisTerm = endDim
    ? (bhActive ? mix(0.58, 0.96, endOpenVis) : mix(0.32, 0.62, skyLightNorm))
    : (netherDim ? 0.35 : (skyLightNorm * skyLightNorm * nightDim));
    float envAmbient = endDim ? 1.0 : (netherDim ? 0.65 : max(0.45, camera.skyHorizon.w));
    float iblScale = endDim
    ? ((push.enableGI != 0u && prd.bounceIndex == 0u) ? (bhActive ? 0.92 : 0.62) : (bhActive ? 1.08 : 0.85))
    : ((push.enableGI != 0u && prd.bounceIndex == 0u) ? 0.36 : (incomingSpecRefl ? 1.15 : 0.92));
    vec3  iblLight   = vec3(0.0);
    if (mat.isWater) {
        if (push.enableGI == 0u || prd.bounceIndex > 0u) {
            iblLight = evaluateSkyboxIBL(shadingN, V, L, mat.waterTint * 0.08, mat.roughness, 0.0, 1.0, 1.0)
            * envAmbient * 0.95 * skyVisTerm;
        }
    } else if (isGlass) {
        // Glass interior lets transmitted world light pass cleanly; only subtle frosted/border ambient scatter
        float frameMask = smoothstep(0.55, 0.92, mat.alpha);
        if (frameMask > 0.01) {
            iblLight = evaluateSkyboxIBL(shadingN, V, L, mat.albedo, mat.roughness, 0.0, 0.0, mat.ao)
            * envAmbient * 0.55 * skyVisTerm * frameMask;
        }
    } else {
        // Exact non-overlapping partition: rtSpecBlend + specIblWeight == 1.0 (zero double-counting!)
        float specIblWeight = (push.enableGI != 0u && prd.bounceIndex == 0u && isRtSpecReflEnabled())
        ? (1.0 - computeRtSpecBlend(mat.roughness, mat.metalness))
        : 1.0;
        vec3 baseIbl = evaluateSkyboxIBL(shadingN, V, L, mat.albedo, mat.roughness, mat.metalness, specIblWeight, mat.ao)
        * envAmbient * iblScale * skyVisTerm;

        if (isRtSkyIblEnabled() && push.enableGI != 0u && prd.bounceIndex == 0u && (endDim || skyLightNorm > 0.02)) {
            bool doCheckerSkyIbl = (((gl_LaunchIDEXT.x ^ gl_LaunchIDEXT.y ^ camera.screenDim.z) & 1u) == 0u);
            if (!doCheckerSkyIbl) {
                iblLight = baseIbl;
            } else {
                vec3  iblDir;
                vec3  iblSkyRad;
                float iblPdf;
                vec2 iblBlue = spatioTemporalBlueNoise2D(uvec2(gl_LaunchIDEXT.xy), camera.screenDim.z, 73u);
                sampleImportanceSkyboxDirection(shadingN, geomNormal, L, iblBlue.x, iblBlue.y, iblDir, iblSkyRad, iblPdf);
                vec3 rtSkyIbl = vec3(0.0);
                float nDotIbl = dot(shadingN, iblDir);
                if (nDotIbl > 0.01 && dot(geomNormal, iblDir) > 0.01) {
                    vec3 skyTint = vec3(1.0);
                    // Temporal checkerboard 18m fast-terminating sky AO ray (2x fewer divergent hemisphere rays!)
                    float skyVis = (push.enableShadows != 0u) ? traceVisibilityRayDist(shadowOrigin, iblDir, 18.0, true, skyTint) : 1.0;
                    if (skyVis > 0.01) {
                        vec3 kD_ibl = vec3(0.96 * (1.0 - clamp(mat.metalness, 0.0, 1.0)));
                        vec3 rawSample = kD_ibl * (mat.albedo / PI) * iblSkyRad * skyTint * nDotIbl * skyVis / max(iblPdf, 0.06);
                        float maxS = max(rawSample.r, max(rawSample.g, rawSample.b));
                        if (maxS > 6.5) {
                            rawSample *= (6.5 / maxS);
                        }
                        float rtEnvFactor = endDim ? skyVisTerm : max(0.45, camera.skyHorizon.w);
                        rtSkyIbl = rawSample * mat.ao * rtEnvFactor * (endDim ? 0.58 : 0.42);
                    }
                }
                iblLight = endDim ? (rtSkyIbl * 0.42 + baseIbl * 0.78) : (rtSkyIbl * 0.45 + baseIbl * 0.55);
            }
        } else {
            iblLight = baseIbl;
        }
    }

    // Ultra-subtle eye-adaptation floor (0.004) + Materialize metallic energy conservation
    // + microfacet GGX catchlights in local block/torchlight so metals & polished blocks gleam indoors.
    float nvStrength = getNightVisionStrength();
    float kD_local = max(0.04, 0.96 * (1.0 - clamp(mat.metalness, 0.0, 1.0)));
    float surfaceDiffuseScale = mat.isWater ? mix(0.12, 0.85, clamp(mat.edge, 0.0, 1.0)) : (isGlass ? smoothstep(0.55, 0.92, mat.alpha) * 0.6 : 1.0);
    vec3 baseCaveFloor = mix(vec3(0.004, 0.0045, 0.006), vec3(0.42, 0.45, 0.52), nvStrength);
    vec3 caveFloor = mat.albedo * kD_local * baseCaveFloor * mix(mat.ao, 1.0, nvStrength * 0.25) * surfaceDiffuseScale;

    // Local torch / lantern / lava illumination strictly driven by UV2 blockLight (diffuse + metallic/crystal GGX sheen)
    vec3 torchCol = vec3(2.4, 1.38, 0.54);
    float torchFalloff = pow(blockLightNorm, 2.3) * surfaceDiffuseScale;
    vec3 torchDiffuse = mat.albedo * kD_local * torchCol * torchFalloff * mat.ao;
    vec3 torchSpec = vec3(0.0);
    if (blockLightNorm > 0.02 && !isGlass) {
        vec3 torchL = normalize(V + shadingN * 0.55);
        vec3 torchH = normalize(V + torchL);
        float tNdotH = max(0.0, dot(shadingN, torchH));
        float tRough = clamp(mat.roughness, 0.06, 0.95);
        float tAlpha = tRough * tRough;
        float tAlpha2 = max(1e-4, tAlpha * tAlpha);
        float tDen = tNdotH * tNdotH * (tAlpha2 - 1.0) + 1.0;
        float tD = tAlpha2 / (PI * tDen * tDen + 1e-5);
        vec3 tF0 = mix(vec3(0.04), mat.albedo, mat.metalness);
        float tF_scale = (1.0 / (tAlpha2 + 1.0)) * clamp((1.0 - tRough) * 0.85 + mat.metalness, 0.04, 1.0);
        torchSpec = tF0 * (tD * 0.065 * tF_scale) * torchCol * pow(blockLightNorm, 1.9) * mix(0.55, 1.0, mat.ao) * surfaceDiffuseScale;
    }
    vec3 torchLight = torchDiffuse + torchSpec;

    // Diffuse-Scanned Soft-Knee HDR Emissive Masking: amplifies ONLY the brightest pixels on primary view
    // while exporting unified diffuse-mean color & light level (1..15) for secondary reflection & 3D anisotropic glare!
    vec3  emissive         = vec3(0.0);
    float emissiveMask     = 0.0;
    float darkDamp         = 1.0;
    vec3  unifiedMeanColor = vec3(0.0);
    float unifiedLightNorm = 0.0;
    bool  isEmissiveBlock  = ((pbrFlags & PBR_FLAG_EMISSIVE) != 0u);
    bool  isEnchantGlint   = ((rec.materialInfo.y & 0x80000000u) != 0u);
    if (isEmissiveBlock) {
        evaluateScannedEmissive(mat, emissive, emissiveMask, darkDamp, unifiedMeanColor, unifiedLightNorm);
        if ((pbrFlags & PBR_FLAG_LAVA) != 0u && isWaterRealistic()
                && ((pbrFlags & PBR_FLAG_DH_PALETTE_NOISE) == 0u || isDhVolumetricFlowSeamless())) {
            vec3 lavaCrustAlb;
            float lavaRough;
            vec3 lavaRad;
            evaluateNavierStokesLavaSurface(worldPos, mat.albedo, getLiquidWaveStrength(), camera.camPos.w, lavaCrustAlb, lavaRough, lavaRad);
            mat.albedo = lavaCrustAlb;
            mat.roughness = lavaRough;
            emissive = mix(emissive, lavaRad, 0.78);
            unifiedMeanColor = mix(unifiedMeanColor, vec3(1.15, 0.36, 0.06), 0.50);
            darkDamp = max(darkDamp, 0.35);
        }
        // Vivid hot-focal contrast in The End (End rods, beacons, portals, crying obsidian, amethyst)
        if (endDim) {
            emissive *= vec3(1.15, 1.02, 1.28);
        }
    }
    if (isEnchantGlint) {
        float glintIntensity = getEnchantGlintIntensity();
        if (glintIntensity > 0.005) {
            vec3 glintCol = getEnchantGlintColor();
            float glintFresnel = pow(clamp(1.0 - max(0.0, dot(shadingN, V)), 0.0, 1.0), 1.65);
            vec2 viewShift = vec2(dot(V, mat.worldTangent), dot(V, mat.worldBitangent));
            vec2 glintUv = mix(mat.emissiveUv, fract(vec2(dot(worldPos, mat.worldTangent), dot(worldPos, mat.worldBitangent)) * 0.85), 0.35);
            vec3 glintHdr = vec3(0.0);
            float glintEnergy = 0.0;
            evaluateStormVortexGlint(glintUv, glintFresnel, viewShift, camera.camPos.w, getEnchantGlintRes(), glintCol, glintIntensity, glintHdr, glintEnergy);
            emissive += glintHdr;
            emissiveMask = max(emissiveMask, clamp(glintEnergy * 0.95 + 0.35 * glintIntensity, 0.0, 1.0));
            unifiedMeanColor = max(unifiedMeanColor, glintCol * clamp(0.95 * glintIntensity, 0.15, 2.5));
            unifiedLightNorm = max(unifiedLightNorm, clamp(0.85 * glintIntensity, 0.0, 1.0));
        }
    }

    if (prd.bounceIndex == 0u && !mat.isWater) {
        // Export real 3D normal-mapped & relief-twisted surface tangent into unused waterColor slot for raygen anisotropic reflection shading
        prd.waterColor = toFp16Norm3(mat.worldTangent);
    } else if (prd.bounceIndex > 0u && (isEmissiveBlock || isEnchantGlint)) {
        // Export unified, slightly brightened & saturated diffuse-map mean color across the entire 1x1 block face
        prd.waterColor = toFp16Hdr(unifiedMeanColor);
        emissiveMask   = max(emissiveMask, unifiedLightNorm);
        // Smooth, non-blotchy colored illumination onto neighboring GI surfaces
        if (!incomingSpecRefl) {
            emissive = mix(emissive, unifiedMeanColor * (isEnchantGlint ? 2.2 : 1.0), 0.72);
        }
        if (isEnchantGlint) {
            prd.transKind = 10u;
        }
    }

    vec3 vklFireBounce = vec3(0.0);
    if (isOpenVklVolumeActive()) {
        vec4 vklProbe = sampleOpenVklVolumeRGBA(worldPos + geomNormal * 1.35);
        if (vklProbe.g > 0.01) {
            float fireGain = min(3.8, vklProbe.g * 1.45);
            vklFireBounce = mat.albedo * (1.0 - mat.metalness * 0.65) * vec3(1.85, 0.62, 0.14) * fireGain * mix(0.85, 1.0, mat.ao);
        }
    }

    // Crisp dielectric water-film Fresnel clearcoat (F0 = 0.02, IOR = 1.333) so rivulets, beads, trails,
    // puddle rims, and hanging drips visibly catch sky, sun, and moon reflections across ALL blocks & entities!
    vec3 weatherCoatAdd = vec3(0.0);
    if (weatherCoatStrength > 0.01) {
        vec3 wcN = weatherCoatNormal;
        if (dot(wcN, geomNormal) < 0.0) {
            wcN = shadingN;
        }
        float wcNdotV = max(0.001, dot(wcN, V));
        float fWater  = 0.02 + 0.98 * jzPow5(clamp(1.0 - wcNdotV, 0.0, 1.0));
        vec3 wcRefl   = reflect(-V, wcN);
        float skyUp   = clamp(wcRefl.y * 0.85 + 0.15, 0.0, 1.0);
        vec3 skyEnv   = mix(camera.skyHorizon.rgb, camera.skyZenith.rgb, skyUp) * max(0.22, nightDim) * weatherSkyOpen;
        float roughFade = mix(1.0, 0.55, clamp((weatherCoatRoughness - 0.028) / 0.10, 0.0, 1.0));
        weatherCoatAdd = skyEnv * (fWater * weatherCoatStrength * roughFade * 1.15);

        // Direct specular GGX water catchlight from sun (day) or moon (night)
        vec3 wcKeyDir = (sunElevationFade >= 0.12) ? L : Lmoon;
        float wcKeyVis = (sunElevationFade >= 0.12) ? (savedSunVis * sunElevationFade) : (moonElevation * 0.35);
        float wcNdotL = dot(wcN, wcKeyDir);
        if (hasCelestial && wcKeyVis > 0.01 && wcNdotL > 0.0) {
            vec3 wcH     = normalize(V + wcKeyDir);
            float wcNdH  = max(0.0, dot(wcN, wcH));
            float wcA    = max(0.03, weatherCoatRoughness * weatherCoatRoughness);
            float wcA2   = wcA * wcA;
            float wcDen  = wcNdH * wcNdH * (wcA2 - 1.0) + 1.0;
            float wcD    = wcA2 / (PI * wcDen * wcDen + 1e-5);
            vec3 wcKeyCol = (sunElevationFade >= 0.12)
                    ? (mix(vec3(2.8, 2.7, 2.5), vec3(3.1, 1.0, 0.35), clamp(sunTwilight, 0.0, 1.0)) * camera.sunDirection.w)
                    : vec3(0.45, 0.58, 0.90);
            weatherCoatAdd += wcKeyCol * (min(wcD * fWater * wcNdotL, 3.2) * wcKeyVis * weatherCoatStrength * 0.65);
        }
    }

    vec3 witherSpotLight = evaluateWitherSpotlights(worldPos, shadingN, V, mat.albedo, mat.roughness, mat.metalness, mat.ao, prd.bounceIndex == 0u);
    vec3 finalRadiance = ((sunLight + moonLight + iblLight + caveFloor + torchLight + witherSpotLight + vklFireBounce + weatherLightningAdd + weatherCoatAdd) * darkDamp + emissive) * vec3(prd.transmittanceTint);

    // Fast GPU Crosshair Targeted Block Isolation (0 ms CPU chunk rebuild cost)
    if (prd.bounceIndex == 0u && (camera.targetedBlockPos.w & 1) != 0) {
        ivec3 hitVoxel = ivec3(floor(worldPos - geomNormal * 0.001));
        bool isTargetBlock = all(equal(hitVoxel, camera.targetedBlockPos.xyz));
        if (isTargetBlock) {
            vec2 faceLocal = fract(vec2(dot(worldPos, vec3(surf16.tangent16)), dot(worldPos, vec3(surf16.bitangent16))));
            float edgeDist = min(min(faceLocal.x, 1.0 - faceLocal.x), min(faceLocal.y, 1.0 - faceLocal.y));
            float rimMask = 1.0 - smoothstep(0.006, 0.024, edgeDist);
            finalRadiance = finalRadiance * 1.12 + vec3(0.18, 0.85, 0.96) * rimMask * 0.42;
        } else if ((camera.targetedBlockPos.w & 2) != 0) {
            finalRadiance *= 0.22;
        }
    }

    prd.skyLight      = toFp16Unit(skyLightNorm);
    prd.blockLight    = toFp16Unit(blockLightNorm);
    prd.emissiveMask  = toFp16Unit(emissiveMask);
    prd.sunVisibility = toFp16Unit(savedSunVis);
    prd.rngSeed       = seed;
    prd.radiance      = toFp16Hdr(finalRadiance);
}
