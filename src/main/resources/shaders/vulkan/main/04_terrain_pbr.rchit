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

            // Decode per-vertex RGBA8 biome tint + face shading (sRGB -> linear)
            vec3 c0 = vec3(float(v0.packedColor & 0xFFu), float((v0.packedColor >> 8u) & 0xFFu), float((v0.packedColor >> 16u) & 0xFFu)) * (1.0 / 255.0);
            vec3 c1 = vec3(float(v1.packedColor & 0xFFu), float((v1.packedColor >> 8u) & 0xFFu), float((v1.packedColor >> 16u) & 0xFFu)) * (1.0 / 255.0);
            vec3 c2 = vec3(float(v2.packedColor & 0xFFu), float((v2.packedColor >> 8u) & 0xFFu), float((v2.packedColor >> 16u) & 0xFFu)) * (1.0 / 255.0);
            surf.vertexColor = pow(clamp(c0 * w0 + c1 * w1 + c2 * w2, vec3(0.0), vec3(1.0)), vec3(2.2));

            // Decode per-vertex UV2 Minecraft lightmap (bits[7:0] = blockLight 0..240, bits[23:16] = skyLight 0..240)
            // and per-triangle Minesharp KTX2 face slice / shared physics slice / PBR flags
            float b0 = float(v0.packedLight & 0xFFu);
            float b1 = float(v1.packedLight & 0xFFu);
            float b2 = float(v2.packedLight & 0xFFu);
            float s0 = float((v0.packedLight >> 16u) & 0xFFu);
            float s1 = float((v1.packedLight >> 16u) & 0xFFu);
            float s2 = float((v2.packedLight >> 16u) & 0xFFu);
            surf.blockLightNorm = clamp((b0 * w0 + b1 * w1 + b2 * w2) / 240.0, 0.0, 1.0);
            surf.skyLightNorm   = clamp((s0 * w0 + s1 * w1 + s2 * w2) / 240.0, 0.0, 1.0);
            surf.ktx2FaceSlice  = uint(round(max(0.0, float(v0.posAndUvU16.w))));
            surf.ktx2SharedPhys = uint(round(max(0.0, float(v0.normalAndUvV16.w))));
            surf.ktx2PbrFlags   = ((v0.packedLight >> 8u) & 0xFFu) | (((v0.packedLight >> 24u) & 0xFFu) << 8u);
        } else {
            ModelVertex16Buffer vbuf = ModelVertex16Buffer(rec.vertexBufferBDA);
            PackedModelVertex16 v0 = vbuf.vertices[i0];
            PackedModelVertex16 v1 = vbuf.vertices[i1];
            PackedModelVertex16 v2 = vbuf.vertices[i2];

            f16vec3 interpNormal16 = f16BarycentricLerp3(v0.normalAndUv.xyz, v1.normalAndUv.xyz, v2.normalAndUv.xyz, bary16);
            f16vec3 rotatedNormal16 = boneRot16 * interpNormal16;
            f16vec3 worldNorm16 = f16vec3(normalize(gl_ObjectToWorldEXT * vec4(vec3(rotatedNormal16), 0.0)));
            surf.geomNormal16 = f16RenormalizeUnit(worldNorm16);

            f16vec2 uv0 = f16vec2(clamp(v0.posAndScale.w, float16_t(0.0), float16_t(1.0)), clamp(v0.normalAndUv.w, float16_t(0.0), float16_t(1.0)));
            f16vec2 uv1 = f16vec2(clamp(v1.posAndScale.w, float16_t(0.0), float16_t(1.0)), clamp(v1.normalAndUv.w, float16_t(0.0), float16_t(1.0)));
            f16vec2 uv2 = f16vec2(clamp(v2.posAndScale.w, float16_t(0.0), float16_t(1.0)), clamp(v2.normalAndUv.w, float16_t(0.0), float16_t(1.0)));
            surf.uv16 = f16BarycentricLerp2(uv0, uv1, uv2, bary16);
            surf.uv32 = vec2(surf.uv16);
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
    float ao;
    float edge;
    float height;
    float roughness;
    float metalness;
    float pomShadow;
    float pomWorldOffset;
    bool  isWater;
    vec3  waterTint;
};

// Physically calibrated Ray Cone LOD (Ray Tracing Gems Ch. 20) driven by exact viewport pixel spread,
// world hit distance, grazing incidence (NdotV), actual texture resolution (1K/2K/4K PBR or 16px atlas), and GI bounce.
float computeRayConeLod(float hitDist, float NdotV, float texelsPerBlock, float maxMipLod, uint bounceIndex) {
    float screenH = max(1.0, float(camera.screenDim.y));
    float tanHalfFovY = clamp(abs(camera.projInverse[1][1]), 0.25, 2.5);
    float pixelSpreadAngle = (2.0 * tanHalfFovY) / screenH;
    float coneFootprintWorld = (hitDist * pixelSpreadAngle) / max(0.20, NdotV);
    float baseLod = log2(max(1.0, coneFootprintWorld * texelsPerBlock));
    float bounceBias = float(bounceIndex) * 1.5;
    return clamp(baseLod + bounceBias + getMipLodBias(), 0.0, max(0.0, maxMipLod));
}

// True Ray-Cone tangent-space differentials for hardware VkSampler Anisotropic Filtering (1x..16x) in HWRT
void computeRayConeGradients(float hitDist, vec3 V, vec3 geomN, vec3 T, vec3 B, uint bounceIndex,
                             out vec2 dUVdx, out vec2 dUVdy) {
#if JZ_ENABLE_AF == 0
    dUVdx = vec2(0.0);
    dUVdy = vec2(0.0);
    return;
#endif
    float screenH = max(1.0, float(camera.screenDim.y));
    float tanHalfFovY = clamp(abs(camera.projInverse[1][1]), 0.25, 2.5);
    float coneRadius = hitDist * ((2.0 * tanHalfFovY) / screenH);
    vec3 upRef = (abs(V.y) < 0.99) ? vec3(0.0, 1.0, 0.0) : vec3(1.0, 0.0, 0.0);
    vec3 rx = normalize(cross(upRef, V));
    vec3 ry = normalize(cross(V, rx));
    float denom = max(0.12, abs(dot(V, geomN)));
    vec3 pX = (rx - V * (dot(rx, geomN) / denom)) * coneRadius;
    vec3 pY = (ry - V * (dot(ry, geomN) / denom)) * coneRadius;
    float biasScale = exp2(clamp(getMipLodBias(), -1.5, 1.5) + float(bounceIndex) * 1.25);
    if (getTexFilterMode() == 0u) {
        biasScale *= 0.20;
    }
    dUVdx = vec2(dot(pX, T), dot(pX, B)) * biasScale;
    dUVdy = vec2(dot(pY, T), dot(pY, B)) * biasScale;
}

// Materialize-Grade Continuous Relief Ray-March + 6-Step Binary Bisection using RHGSBM.r (Red = Height)
// Exact triangle tangent basis + [0,1] clamp eliminates tile sliding; 24x64 = 1/1536 resolution eliminates 2D layer slicing.
vec2 applyParallaxOcclusionMapping(vec2 uv, float physicsSlice, vec3 viewDirTS, vec3 lightDirTS,
                                   float lod, float distFade, out float outPomShadow, out float outHitDepth) {
    outPomShadow = 1.0;
    outHitDepth  = 0.0;

    float vz          = abs(viewDirTS.z);
    float angleTaper  = smoothstep(0.10, 0.36, vz);
    float heightDepth = 0.078 * distFade * angleTaper;
    if (heightDepth <= 1e-4) {
        return uv;
    }

    vec2 P = (viewDirTS.xy / max(vz, 0.30)) * heightDepth;
    bool unitQuad = (uv.x >= -1e-3 && uv.x <= 1.001 && uv.y >= -1e-3 && uv.y <= 1.001);
    float marchLod = min(lod, 1.25);

    const float H_ANCHOR = 0.90;
    const int MARCH_STEPS = 24;
    float dt = 1.0 / float(MARCH_STEPS);

    float tPrev = 0.0;
    float dPrev = max(0.0, H_ANCHOR - textureLod(BlockRHGSBMTextures, vec3(uv, physicsSlice), marchLod).r);
    float tCurr = 0.0;
    float dCurr = dPrev;

    for (int i = 1; i <= MARCH_STEPS; ++i) {
        if (tCurr >= dCurr) {
            break;
        }
        tPrev = tCurr;
        dPrev = dCurr;
        tCurr = float(i) * dt;
        vec2 sampleUV = uv - P * tCurr;
        if (unitQuad) {
            sampleUV = clamp(sampleUV, vec2(0.001), vec2(0.999));
        }
        dCurr = max(0.0, H_ANCHOR - textureLod(BlockRHGSBMTextures, vec3(sampleUV, physicsSlice), marchLod).r);
    }

    // 6-stage Binary Bisection root refinement on continuous heightfield (converges to 1/1536 depth -> zero 2D steps!)
    float tHit = tCurr;
    if (tCurr >= dCurr) {
        float lo = tPrev;
        float hi = tCurr;
        for (int b = 0; b < 6; ++b) {
            float mid = 0.5 * (lo + hi);
            vec2 midUV = uv - P * mid;
            if (unitQuad) {
                midUV = clamp(midUV, vec2(0.001), vec2(0.999));
            }
            float dMid = max(0.0, H_ANCHOR - textureLod(BlockRHGSBMTextures, vec3(midUV, physicsSlice), marchLod).r);
            if (mid < dMid) {
                lo = mid;
            } else {
                hi = mid;
            }
        }
        tHit = 0.5 * (lo + hi);
    }

    vec2 pomUV = uv - P * tHit;
    if (unitQuad) {
        pomUV = clamp(pomUV, vec2(0.001), vec2(0.999));
    }
    outHitDepth = tHit * heightDepth;

    // 6-Step Directional Horizon Self-Shadowing (gives deep 3D sun shadows inside brick mortar & rock crevices)
    if (lightDirTS.z > 0.04 && tHit > 0.03) {
        const int shadowSteps = 6;
        vec2 lightRayUV = (lightDirTS.xy / max(lightDirTS.z, 0.24)) * heightDepth * tHit;
        float maxOcc = 0.0;
        for (int s = 1; s <= shadowSteps; ++s) {
            float fracS = float(s) / float(shadowSteps);
            vec2  sUV   = pomUV + lightRayUV * fracS;
            if (unitQuad) {
                sUV = clamp(sUV, vec2(0.001), vec2(0.999));
            }
            float surfD = max(0.0, H_ANCHOR - textureLod(BlockRHGSBMTextures, vec3(sUV, physicsSlice), marchLod).r);
            float rayD  = tHit * (1.0 - fracS);
            float diff  = rayD - surfD;
            if (diff > 0.01) {
                maxOcc = max(maxOcc, smoothstep(0.0, 0.28, diff) * (1.0 - fracS * 0.45));
            }
        }
        outPomShadow = clamp(1.0 - maxOcc * 0.78 * distFade, 0.28, 1.0);
    }

    return pomUV;
}

void rehabGenerateMapsFromBindless(uint texId, vec2 uv, float lod, vec2 dUVdx, vec2 dUVdy,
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
    outAlbedo = pow(max(baseSample.rgb, vec3(0.0)), vec3(2.2));
    outAlpha  = baseSample.a;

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
    outHeight    = clamp(centerLum, 0.0, 1.0);
    // Natural matte terrain roughness (0.68..0.96) avoids plastic white specular noise on grass, leaves, dirt & bark
    outRoughness = clamp(0.72 + sqrt(variance) * 0.65, 0.64, 0.96);
    outMetalness = 0.0;
    outAo        = clamp(pow(max(centerLum, 0.02) * 1.35, 0.65), 0.42, 1.0);
    outEdge      = clamp(sqrt(dX * dX + dY * dY) * 0.28, 0.0, 0.55);
}

// Unified 6-Face Directional & Shared-Physics 5-Channel Auto-PBR Sampler
PbrMaterialSample evaluate5ChannelPBR(DecodedSurface16 surf, GeometryInstanceRecord rec, vec3 worldPos, vec3 V, float hitDist) {
    PbrMaterialSample mat;
    mat.isWater        = false;
    mat.waterTint      = vec3(0.15, 0.45, 0.80);
    mat.pomShadow      = 1.0;
    mat.pomWorldOffset = 0.0;

    vec3 geomN = vec3(surf.geomNormal16);
    vec3 T     = vec3(surf.tangent16);
    vec3 B     = vec3(surf.bitangent16);
    vec2 uv    = surf.uv32;

    float NdotV = max(0.001, dot(geomN, V));

    // Resolve directional face slice from hit normal (_top, _bottom, _yy, _vside, _north, _south, _east, _west, _xx, _zz, _hside)
    uint faceSliceId = resolveDirectionalFaceSlice(surf.geomNormal16, rec);
    uint pbrFlags    = rec.materialInfo.y & 0xFFFFu;
    uint sharedPhys  = (rec.materialInfo.y >> 16u) & 0xFFFFu;

    if (surf.ktx2FaceSlice > 0u || (surf.ktx2PbrFlags & PBR_FLAG_HAS_5CH_ARRAY) != 0u) {
        faceSliceId = surf.ktx2FaceSlice;
        sharedPhys  = surf.ktx2SharedPhys;
        pbrFlags    = (pbrFlags & (PBR_FLAG_ALPHA_CUTOUT | PBR_FLAG_TRANSLUCENT)) | surf.ktx2PbrFlags;
    }

    vec2 dUVdx;
    vec2 dUVdy;
    computeRayConeGradients(hitDist, V, geomN, T, B, prd.bounceIndex, dUVdx, dUVdy);

    vec3 tangentNormal;

    if ((pbrFlags & PBR_FLAG_HAS_5CH_ARRAY) != 0u) {
        ivec3 pbrDim   = textureSize(BlockTextures, 0);
        float maxMip   = float(max(1, textureQueryLevels(BlockTextures)) - 1);
        float lod      = computeRayConeLod(hitDist, NdotV, float(max(pbrDim.x, pbrDim.y)), maxMip, prd.bounceIndex);

        float diffuseSlice = float(faceSliceId);
        // For grouped materials (wools, concretes, concrete_powders, glass_panes),
        // Normal/AO/Edge/RHGSBM can point to a shared physics slice!
        float physicsSlice = ((pbrFlags & PBR_FLAG_SHARED_PHYSICS) != 0u && sharedPhys != 0u)
                ? float(sharedPhys)
                : diffuseSlice;

        // Continuous Single-Mesh Pull-Push Relief Displacement using RHGSBM.r (Red = Heightness)
        bool canPom = (JZ_ENABLE_POM != 0) && ((pbrFlags & PBR_FLAG_HAS_RHGSBM) != 0u);
        if (canPom && (isPomEnabled() || (pbrFlags & PBR_FLAG_ENABLE_POM) != 0u) && hitDist < 32.0) {
            float pomDistFade   = 1.0 - smoothstep(18.0, 32.0, hitDist);
            vec3 viewDirTS      = vec3(dot(V, T), dot(V, B), dot(V, geomN));
            vec3 sunDirNorm     = normalize(camera.sunDirection.xyz);
            vec3 lightDirTS     = vec3(dot(sunDirNorm, T), dot(sunDirNorm, B), dot(sunDirNorm, geomN));
            float pomSelfShadow = 1.0;
            float hitDepthWorld = 0.0;
            uv = applyParallaxOcclusionMapping(uv, physicsSlice, viewDirTS, lightDirTS, lod, pomDistFade, pomSelfShadow, hitDepthWorld);
            mat.pomShadow       = pomSelfShadow;
            mat.pomWorldOffset  = hitDepthWorld / max(NdotV, 0.20);
        }

        // 1. Diffuse (_diffuseOriginal - sRGB BC7 + Alpha via hardware Anisotropic textureGrad)
        vec4 diffSample = textureGrad(BlockTextures, vec3(uv, diffuseSlice), dUVdx, dUVdy);
        mat.albedo = diffSample.rgb;
        mat.alpha  = diffSample.a;

        // 2. Normal (_normal - Linear BC7, [0,1] -> [-1,1])
        if ((pbrFlags & PBR_FLAG_HAS_NORMAL) != 0u) {
            vec3 rawNormal = textureGrad(BlockNormalTextures, vec3(uv, physicsSlice), dUVdx, dUVdy).rgb;
            vec2 nXY = (rawNormal.xy * 2.0 - 1.0) * 1.55;
            float nZ = sqrt(max(0.04, 1.0 - clamp(dot(nXY, nXY), 0.0, 0.96)));
            tangentNormal = normalize(vec3(nXY, nZ));
        } else {
            tangentNormal = vec3(0.0, 0.0, 1.0);
        }

        // 3. AO (_ao - Linear BC7 .r; falls back to neutral 1.0 if block lacks _ao)
        if ((pbrFlags & PBR_FLAG_HAS_AO) != 0u) {
            mat.ao = clamp(textureGrad(BlockAoTextures, vec3(uv, physicsSlice), dUVdx, dUVdy).r, 0.05, 1.0);
        } else {
            mat.ao = 1.0;
        }

        // 4. Edge / Cavity (_edge - Linear BC7 .r; falls back to neutral 0.0 if block lacks _edge)
        if ((pbrFlags & PBR_FLAG_HAS_EDGE) != 0u) {
            mat.edge = clamp(textureGrad(BlockEdgeTextures, vec3(uv, physicsSlice), dUVdx, dUVdy).r, 0.0, 1.0);
        } else {
            mat.edge = 0.0;
        }

        // 5. RHGSBM (_rhgsbm - Linear BC7: .r = Red Height, .g = Green Smoothness, .b = Blue Metalness)
        if ((pbrFlags & PBR_FLAG_HAS_RHGSBM) != 0u) {
            vec3 rhgsbm = textureGrad(BlockRHGSBMTextures, vec3(uv, physicsSlice), dUVdx, dUVdy).rgb;
            mat.height = rhgsbm.r;
            float smoothness = clamp(rhgsbm.g, 0.0, 0.985);
            // Non-linear perceptual smoothness -> roughness mapping so smooth/metallic pixels exhibit crisp PBR specular & reflections
            float linRough = 1.0 - smoothness;
            mat.roughness = clamp(linRough * linRough * 0.65 + linRough * 0.35, 0.025, 0.98);
            mat.metalness = clamp(rhgsbm.b, 0.0, 1.0);

            // Derive dual-scale Materialize-grade 3D relief & bevel normals from RHGSBM.r (Red = Height) fused with _normal
            if (hitDist < 36.0) {
                float gradLod = min(lod, 1.0);
                float dimInv  = 1.0 / float(max(pbrDim.x, 256));
                float hFine   = 1.25 * dimInv;
                float hBevel  = 3.25 * dimInv;

                float fR = textureLod(BlockRHGSBMTextures, vec3(uv + vec2(hFine,  0.0), physicsSlice), gradLod).r;
                float fL = textureLod(BlockRHGSBMTextures, vec3(uv - vec2(hFine,  0.0), physicsSlice), gradLod).r;
                float fD = textureLod(BlockRHGSBMTextures, vec3(uv + vec2(0.0, hFine ), physicsSlice), gradLod).r;
                float fU = textureLod(BlockRHGSBMTextures, vec3(uv - vec2(0.0, hFine ), physicsSlice), gradLod).r;

                float bR = textureLod(BlockRHGSBMTextures, vec3(uv + vec2(hBevel, 0.0), physicsSlice), gradLod).r;
                float bL = textureLod(BlockRHGSBMTextures, vec3(uv - vec2(hBevel, 0.0), physicsSlice), gradLod).r;
                float bD = textureLod(BlockRHGSBMTextures, vec3(uv + vec2(0.0, hBevel), physicsSlice), gradLod).r;
                float bU = textureLod(BlockRHGSBMTextures, vec3(uv - vec2(0.0, hBevel), physicsSlice), gradLod).r;

                float reliefFade = 1.0 - smoothstep(20.0, 36.0, hitDist);
                vec2 fineGrad    = vec2(fL - fR, fU - fD) * 2.40;
                vec2 bevelGrad   = vec2(bL - bR, bU - bD) * 1.95;
                tangentNormal    = normalize(vec3(tangentNormal.xy + (fineGrad + bevelGrad) * reliefFade, max(0.18, tangentNormal.z)));
            }

            // Gentle groove cavity AO only in deep crevices (never darkens peaks/dark blocks)
            float heightCavityAo = mix(0.68, 1.0, smoothstep(0.02, 0.36, mat.height));
            mat.ao = clamp(mat.ao * heightCavityAo, 0.08, 1.0);
        } else {
            mat.height    = 0.5;
            mat.roughness = 0.7;
            mat.metalness = 0.0;
        }
    } else {
        float atlasMaxMip = float(max(1, textureQueryLevels(globalTextures[nonuniformEXT(faceSliceId)])) - 1);
        float lod = computeRayConeLod(hitDist, NdotV, 16.0, min(atlasMaxMip, 4.0), prd.bounceIndex);
        rehabGenerateMapsFromBindless(faceSliceId, uv, lod, dUVdx, dUVdy,
                                      mat.albedo, mat.alpha, tangentNormal,
                                      mat.ao, mat.edge,
                                      mat.height, mat.roughness, mat.metalness);
    }

    vec3 biomeTint = surf.vertexColor;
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
    }

    if ((pbrFlags & PBR_FLAG_TRANSLUCENT) != 0u) {
        bool hasWaterTint = (biomeTint.b > biomeTint.r * 1.10) || (biomeTint.g > biomeTint.r * 1.10);
        if (hasWaterTint && mat.alpha > 0.15 && mat.alpha < 0.96) {
            mat.isWater   = true;
            mat.waterTint = clamp(biomeTint, vec3(0.06), vec3(0.95));
            if (isWaterRealistic()) {
                // Seamless animated multi-octave capillary micro-ripples
                vec3 rippleTS = computeWaterMicroRippleNormalTS(worldPos, geomN, T, B, hitDist, camera.camPos.w);
                tangentNormal = ((pbrFlags & PBR_FLAG_HAS_NORMAL) != 0u)
                        ? normalize(mix(tangentNormal, rippleTS, 0.75))
                        : rippleTS;
                mat.roughness = (abs(geomN.y) > 0.72) ? 0.022 : 0.048;
            } else {
                // Blocky voxel water surface profile
                mat.roughness = 0.14;
            }
            mat.ao        = 1.0;
            mat.edge      = 0.0;
            mat.metalness = 0.0;
        }
    }

    // Apply user-configured Ambient Occlusion Strength multiplier
    float aoStr = getAoStrength();
    mat.ao = clamp(1.0 - (1.0 - mat.ao) * aoStr, 0.04, 1.0);

    // Re-normalize tangent normal on 16-bit FP16 ALU and transform to World Space
    f16vec3 tNorm16 = f16RenormalizeUnit(f16vec3(tangentNormal));
    f16vec3 worldN16 = f16RenormalizeUnit(
        surf.tangent16 * tNorm16.x +
        surf.bitangent16 * tNorm16.y +
        surf.geomNormal16 * tNorm16.z
    );
    mat.worldNormal = vec3(worldN16);

    // Apply Edge / Cavity map accentuation & per-vertex biome tint (grass/foliage/water)
    mat.albedo = clamp(mat.albedo * biomeTint * (1.0 + mat.edge * 0.06), vec3(0.0), vec3(1.0));
    if (!mat.isWater) {
        mat.roughness = clamp(mat.roughness - mat.edge * 0.04, 0.025, 1.0);
        if ((pbrFlags & PBR_FLAG_TRANSLUCENT) != 0u) {
            // Ice and stained glass keep crisp glossy reflections
            mat.roughness = min(mat.roughness, 0.06);
        }
    } else {
        // Keep clean water chromaticity in G-Buffer albedo for crisp shoreline denoiser edge stopping
        mat.albedo = clamp(mix(mat.albedo, mat.waterTint * 0.55, 0.50), vec3(0.03), vec3(1.0));
    }

    return mat;
}

// =============================================================================
// 3. OMEGA RENDERER MICROFACET GGX COOK-TORRANCE BRDF (FP32 ALU)
//    Height-Correlated Smith G + Kulla-Conty Multi-Scatter + Disney Diffuse
// =============================================================================

vec3 evaluateOmegaPBR(vec3 N, vec3 V, vec3 L, vec3 albedo, float roughness, float metalness, float edgeMask) {
    vec3 H = normalize(V + L);
    float NdotL = max(0.0, dot(N, L));
    float NdotV = max(1e-5, dot(N, V));
    float NdotH = max(0.0, dot(N, H));
    float VdotH = max(0.0, dot(V, H));

    if (NdotL <= 0.0) {
        return vec3(0.0);
    }

    vec3 dielectricF0 = vec3(0.04 + edgeMask * 0.02);
    vec3 F0 = mix(dielectricF0, albedo, metalness);

    float alpha  = roughness * roughness;
    float alpha2 = max(1e-4, alpha * alpha);
    float denom  = NdotH * NdotH * (alpha2 - 1.0) + 1.0;
    float D      = alpha2 / (PI * denom * denom + 1e-5);

    vec3 F = F0 + (1.0 - F0) * pow(clamp(1.0 - VdotH, 0.0, 1.0), 5.0);

    float lambdaV = NdotL * sqrt((-NdotV * alpha2 + NdotV) * NdotV + alpha2);
    float lambdaL = NdotV * sqrt((-NdotL * alpha2 + NdotL) * NdotL + alpha2);
    float G       = 0.5 / max(lambdaV + lambdaL, 1e-5);

    vec3 specular = D * F * G;

    float E_ss       = exp(-roughness * 1.5) * 0.5 + 0.5;
    vec3  F_avg      = F0 + (1.0 - F0) * 0.047619;
    vec3  fms        = (F_avg * F_avg * E_ss) / max(vec3(1e-4), (1.0 - F_avg * (1.0 - E_ss)));
    vec3  energyComp = 1.0 + fms * (1.0 / E_ss - 1.0) * alpha;
    // Direct solar glint gain on smooth/metallic facets so specular peaks trigger real optical starburst glare
    float solarGlintGain = 1.0 + max(metalness * 4.5, smoothstep(0.45, 0.08, roughness) * 2.4);
    specular *= energyComp * solarGlintGain;

    float fd90         = 0.5 + 2.0 * VdotH * VdotH * roughness;
    float lightScatter = 1.0 + (fd90 - 1.0) * pow(clamp(1.0 - NdotL, 0.0, 1.0), 5.0);
    float viewScatter  = 1.0 + (fd90 - 1.0) * pow(clamp(1.0 - NdotV, 0.0, 1.0), 5.0);
    vec3  diffuse      = (vec3(1.0) - F) * (1.0 - metalness) * (albedo / PI) * lightScatter * viewScatter;

    return (diffuse + specular) * NdotL;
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
    float F      = 0.02 + 0.98 * pow(clamp(1.0 - VdotH, 0.0, 1.0), 5.0);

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

float traceVisibilityRay(vec3 origin, vec3 dir, out vec3 outTint) {
    shadowPrd.visibility      = 0.0;
    shadowPrd.shadowColorTint = vec3(1.0);
    // Do NOT force Opaque or TerminateOnFirstHit globally:
    //   - Solid instances carry INSTANCE_FLAG_SOLID_OPAQUE -> hardware fast-blocks with visibility = 0.0
    //   - Cutout/Translucent instances run 07_shadow_alpha.rahit (HitGroup 3: sbtOffset=1, stride=2)
    //     for dappled leaf shadows & colored stained-glass caustics!
    uint shadowFlags = gl_RayFlagsSkipClosestHitShaderEXT;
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
        512.0,
        1
    );
    outTint = shadowPrd.shadowColorTint;
    return shadowPrd.visibility;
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

    PbrMaterialSample mat = evaluate5ChannelPBR(surf16, rec, worldPos, V, gl_HitTEXT);
    uint pbrFlags = (rec.materialInfo.y & 0xFFFFu) | surf16.ktx2PbrFlags;

    prd.transKind  = 0u;
    prd.hitAlpha   = mat.alpha;
    prd.waterColor = mat.waterTint;
    if ((pbrFlags & PBR_FLAG_TRANSLUCENT) != 0u) {
        prd.hitKind = 2u; // Translucent surface (water / stained glass / ice)
        prd.transKind = mat.isWater ? (enteringFrontFace ? 1u : 3u) : 2u;
    }

    uint packedOverlay = (rec.materialInfo.z >> 16u) & 0xFFFFu;
    if (packedOverlay == 0x0003u) {
        mat.albedo = mix(mat.albedo, vec3(1.0, 0.15, 0.15), 0.55);
    } else if (packedOverlay == 0x0007u) {
        mat.albedo = mix(mat.albedo, vec3(1.0, 1.0, 1.0), 0.75);
    }

    // Ensure shading normal lies in front hemisphere wrt geometric normal
    vec3 shadingN = mat.worldNormal;
    if (dot(shadingN, geomNormal) < 0.0) {
        shadingN = normalize(mix(geomNormal, shadingN - geomNormal * dot(shadingN, geomNormal), 0.5));
    }

    prd.albedo     = mat.albedo;
    prd.roughness  = mat.roughness;
    prd.metallic   = mat.metalness;
    prd.normal     = shadingN;
    prd.geomNormal = geomNormal;
    prd.ao         = mat.ao;

    uint seed = prd.rngSeed ^ uint(gl_PrimitiveID * 1664525u + 1013904223u);
    vec3 shadowOrigin = worldPos + geomNormal * 0.012;

    // Direct Sun NEE (with soft 0.5-deg penumbra jitter on primary hits + sunrise/sunset crimson reddening)
    vec3 sunLight = vec3(0.0);
    float savedSunVis = 0.0;
    float sunElevationFade = smoothstep(-0.06, 0.10, L.y);
    float sunTwilight      = exp(-pow((L.y - 0.04) / 0.16, 2.0));
    if (camera.sunDirection.w > 0.001 && sunElevationFade > 0.001 && dot(shadingN, L) > 0.0) {
        uint sSoft = getShadowSoftness();
        float sunPenumbra = (sSoft == 0u) ? 0.0 : ((sSoft == 2u) ? 0.022 : 0.008);
        vec3 sunShadowDir = (prd.bounceIndex == 0u && sunPenumbra > 0.0)
                ? jitterConeDirection(L, sunPenumbra, rchitRand(seed), rchitRand(seed))
                : L;
        float shadowVisibility = 0.0;
        vec3  shadowTint       = vec3(1.0);
        if (dot(geomNormal, sunShadowDir) > 0.0) {
            if (push.enableShadows != 0u) {
                shadowVisibility = traceVisibilityRay(shadowOrigin, sunShadowDir, shadowTint);
            } else {
                shadowVisibility = 1.0;
            }
        }
        savedSunVis = shadowVisibility * mat.pomShadow;
        if (savedSunVis > 0.01) {
            // Noon warm daylight -> sunrise/sunset fiery amber-crimson sunlight
            vec3 noonSun   = vec3(2.55, 2.40, 2.15);
            vec3 sunsetSun = vec3(2.75, 0.78, 0.24);
            vec3 sunColor  = mix(noonSun, sunsetSun, clamp(sunTwilight * 1.15, 0.0, 1.0))
                           * camera.sunDirection.w * sunElevationFade * shadowTint;
            vec3 pbrDirect = mat.isWater
                    ? evaluateWaterDirectBRDF(shadingN, V, L, mat.roughness, mat.waterTint)
                    : evaluateOmegaPBR(shadingN, V, L, mat.albedo, mat.roughness, mat.metalness, mat.edge);
            sunLight = pbrDirect * sunColor * savedSunVis * mix(0.62, 1.0, mat.ao);
        }
    }

    // Direct Moon NEE (night / twilight illumination)
    vec3 moonLight = vec3(0.0);
    vec3 Lmoon = normalize(-L);
    float moonElevation = smoothstep(-0.02, 0.14, Lmoon.y);
    if (moonElevation > 0.01 && dot(shadingN, Lmoon) > 0.0) {
        float moonVis = 0.0;
        vec3 moonTint = vec3(1.0);
        if (dot(geomNormal, Lmoon) > 0.0) {
            if (push.enableShadows != 0u) {
                moonVis = traceVisibilityRay(shadowOrigin, Lmoon, moonTint);
            } else {
                moonVis = 1.0;
            }
        }
        if (moonVis > 0.01) {
            vec3 moonColor = vec3(0.28, 0.38, 0.62) * moonElevation * moonTint;
            vec3 pbrMoon   = mat.isWater
                    ? evaluateWaterDirectBRDF(shadingN, V, Lmoon, mat.roughness, mat.waterTint)
                    : evaluateOmegaPBR(shadingN, V, Lmoon, mat.albedo, mat.roughness, mat.metalness, mat.edge);
            moonLight = pbrMoon * moonColor * moonVis * mat.pomShadow * mix(0.62, 1.0, mat.ao);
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

    // Caves have skyLightNorm == 0 & blockLightNorm == 0 -> truly dark; Light Level 15 outdoors gets strong sky IBL + fill
    float nightDim   = mix(0.14, 1.0, smoothstep(-0.20, 0.22, L.y));
    float skyVisTerm = skyLightNorm * skyLightNorm * nightDim;
    float specBoost  = max(mat.metalness, 1.0 - mat.roughness);
    float iblScale   = (push.enableGI != 0u) ? mix(0.76, 1.05, specBoost) : 1.32;
    vec3  iblLight   = vec3(0.0);
    if (mat.isWater) {
        // Primary water reflection is traced directly in 01_primary_raygen.rgen when GI is enabled
        if (push.enableGI == 0u || prd.bounceIndex > 0u) {
            iblLight = evaluateSkyboxIBL(shadingN, V, L, mat.waterTint * 0.08, mat.roughness, 0.0, 0.0, 1.0)
                     * max(0.55, camera.skyHorizon.w) * 1.05 * skyVisTerm;
        }
    } else {
        float glassIblAtten = (prd.transKind == 2u && push.enableGI != 0u && prd.bounceIndex == 0u) ? 0.15 : 1.0;
        iblLight = evaluateSkyboxIBL(shadingN, V, L, mat.albedo, mat.roughness, mat.metalness, mat.edge, mat.ao)
                 * max(0.60, camera.skyHorizon.w) * iblScale * skyVisTerm * glassIblAtten * mix(0.72, 1.0, mat.pomShadow);
        // Daylight atmospheric hemisphere bounce ensures dark-albedo blocks remain clear and readable at SkyLight 15
        float nUpFill = 0.65 + 0.35 * max(0.0, shadingN.y);
        vec3  skyTint = mix(vec3(0.70, 0.80, 0.96), pow(clamp(camera.skyHorizon.rgb, vec3(0.1), vec3(1.0)), vec3(2.2)), 0.35);
        iblLight += mat.albedo * skyTint * (0.24 * nUpFill * skyVisTerm * mix(0.65, 1.0, mat.ao) * mix(0.75, 1.0, mat.pomShadow) * glassIblAtten);
    }

    // Ultra-subtle eye-adaptation floor (0.004) so deep caves stay authentically dark without pure #000000 clipping
    float surfaceDiffuseScale = mat.isWater ? 0.12 : 1.0;
    vec3 caveFloor = mat.albedo * vec3(0.004, 0.0045, 0.006) * mat.ao * surfaceDiffuseScale;

    // Local torch / lantern / lava illumination strictly driven by true Minecraft UV2 blockLight
    vec3 torchLight = mat.albedo * vec3(2.5, 1.40, 0.52) * pow(blockLightNorm, 2.4) * mat.ao * surfaceDiffuseScale;

    // Self-luminous blocks (PBR_FLAG_EMISSIVE or max blockLight torches/lava/glowstone) drive real GI bounces in caves!
    vec3 emissive = ((pbrFlags & PBR_FLAG_EMISSIVE) != 0u) ? (mat.albedo * 8.0) : vec3(0.0);
    if (blockLightNorm > 0.90) {
        emissive += mat.albedo * vec3(2.8, 1.8, 0.9) * smoothstep(0.90, 0.98, blockLightNorm) * 2.2;
    }

    prd.skyLight      = skyLightNorm;
    prd.sunVisibility = savedSunVis;
    prd.rngSeed       = seed;
    prd.radiance      = (sunLight + moonLight + iblLight + caveFloor + torchLight + emissive) * prd.transmittanceTint;
}
