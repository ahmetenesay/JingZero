// =============================================================================
// JingZero Modular PBR Surface Geometry, Ray-Cone LOD/Grad, POM & 5-Ch Sampler
// Included by 04_terrain_pbr.rchit
// =============================================================================

// =============================================================================
// 1. PURE 16-BIT ALU GEOMETRY, BONE & TANGENT BASIS EVALUATION
// =============================================================================

struct DecodedSurface16 {
    f16vec3 geomNormal16;
    f16vec3 tangent16;
    f16vec3 bitangent16;
    f16vec2 uv16;
    vec2    uv32;
    vec2    uvPerMeter; // Exact world-space UV density (dU/m, dV/m): 1.0 for blocks, ~0.125 for 1K entity sheets!
    vec3    vertexColor;
    float   blockLightNorm;
    float   skyLightNorm;
    uint    ktx2FaceSlice;
    uint    ktx2SharedPhys;
    uint    ktx2PbrFlags;
    uint    cornerEdgeMask; // bits[3:0]: u=0(1), u=1(2), v=0(4), v=1(8) true 90-degree cube corners for seamless edge stitching
};

// Builds an orthonormal tangent/bitangent basis aligned with Minecraft cube face UV projection on FP16 ALUs
// Matches exact Minecraft face UV directions (+U left->right looking at face, +V top->bottom)
void buildCubeFaceTangentBasis16(f16vec3 n16, out f16vec3 tangent16, out f16vec3 bitangent16) {
    f16vec3 absN = abs(n16);
    if (absN.x > float16_t(0.5)) {
        tangent16 = (n16.x > float16_t(0.0)) ? f16vec3(0.0, 0.0, -1.0) : f16vec3(0.0, 0.0, 1.0);
        bitangent16 = f16vec3(0.0, -1.0, 0.0);
    } else if (absN.z > float16_t(0.5)) {
        tangent16 = (n16.z > float16_t(0.0)) ? f16vec3(1.0, 0.0, 0.0) : f16vec3(-1.0, 0.0, 0.0);
        bitangent16 = f16vec3(0.0, -1.0, 0.0);
    } else {
        tangent16 = f16vec3(1.0, 0.0, 0.0);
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

    surf.vertexColor = vec3(1.0);
    surf.uvPerMeter = vec2(1.0);
    surf.blockLightNorm = 0.0;
    surf.skyLightNorm = 1.0;
    surf.ktx2FaceSlice = 0u;
    surf.ktx2SharedPhys = 0u;
    surf.ktx2PbrFlags = 0u;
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
            // Skip FP16 dp1/dp2 derivation for Distant Horizons (>2km FP16 quantization collapses dp1 -> NaN/flipped normals/neon edges!)
            bool isDhChunkVert = ((rec.materialInfo.y & (PBR_FLAG_DH_INSTANCE | PBR_FLAG_DH_PALETTE_NOISE | PBR_FLAG_DH_RASTER_SHADED)) != 0u);
            if (isDhChunkVert) {
                surf.uvPerMeter = vec2(0.25);
            }
            vec3 dp1 = vec3(v1.posAndUvU16.xyz) - vec3(v0.posAndUvU16.xyz);
            vec3 dp2 = vec3(v2.posAndUvU16.xyz) - vec3(v0.posAndUvU16.xyz);
            vec2 duv1 = v1.uv32 - v0.uv32;
            vec2 duv2 = v2.uv32 - v0.uv32;
            float uvDet = duv1.x * duv2.y - duv2.x * duv1.y;
            if (!isDhChunkVert && abs(uvDet) > 1e-7) {
                float invDet = 1.0 / uvDet;
                vec3 objT = (dp1 * duv2.y - dp2 * duv1.y) * invDet;
                vec3 objB = (dp2 * duv1.x - dp1 * duv2.x) * invDet;
                if (dot(objT, objT) > 1e-6 && dot(objB, objB) > 1e-6) {
                    mat3 boneRot32 = mat3(boneRot16);
                    vec3 wT_raw = (gl_ObjectToWorldEXT * vec4(boneRot32 * objT, 0.0)).xyz;
                    vec3 wB_raw = (gl_ObjectToWorldEXT * vec4(boneRot32 * objB, 0.0)).xyz;
                    float lenT = length(wT_raw);
                    float lenB = length(wB_raw);
                    if (lenT > 1e-4 && lenB > 1e-4) {
                        surf.uvPerMeter = clamp(vec2(1.0 / lenT, 1.0 / lenB), vec2(0.002), vec2(16.0));
                    }
                    vec3 wN = vec3(surf.geomNormal16);
                    vec3 wT = wT_raw - wN * dot(wT_raw, wN);
                    vec3 wB = wB_raw - wN * dot(wB_raw, wN);
                    if (dot(wT, wT) > 1e-5 && dot(wB, wB) > 1e-5) {
                        surf.tangent16 = f16RenormalizeUnit(f16vec3(normalize(wT)));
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
            surf.skyLightNorm = float(lm16.y);
            surf.ktx2FaceSlice = uint(round(max(0.0, float(v0.posAndUvU16.w))));
            surf.ktx2SharedPhys = uint(round(max(0.0, float(v0.normalAndUvV16.w))));
            surf.ktx2PbrFlags = ((v0.packedLight >> 8u) & 0xFFu) | (((v0.packedLight >> 24u) & 0xFFu) << 8u);
            uint edgeTagByte = (v0.packedColor >> 24u) & 0xFFu;
            surf.cornerEdgeMask = (!isDhChunkVert && ((edgeTagByte & 0xF0u) == 0xA0u)) ? (edgeTagByte & 0x0Fu) : 0u;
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
            vec3 dp1 = vec3(v1.posAndScale.xyz) - vec3(v0.posAndScale.xyz);
            vec3 dp2 = vec3(v2.posAndScale.xyz) - vec3(v0.posAndScale.xyz);
            vec2 duv1 = vec2(uv1) - vec2(uv0);
            vec2 duv2 = vec2(uv2) - vec2(uv0);
            float uvDet = duv1.x * duv2.y - duv2.x * duv1.y;
            if (abs(uvDet) > 1e-7) {
                float invDet = 1.0 / uvDet;
                vec3 objT = (dp1 * duv2.y - dp2 * duv1.y) * invDet;
                vec3 objB = (dp2 * duv1.x - dp1 * duv2.x) * invDet;
                if (dot(objT, objT) > 1e-6 && dot(objB, objB) > 1e-6) {
                    mat3 boneRot32 = mat3(boneRot16);
                    vec3 wT_raw = (gl_ObjectToWorldEXT * vec4(boneRot32 * objT, 0.0)).xyz;
                    vec3 wB_raw = (gl_ObjectToWorldEXT * vec4(boneRot32 * objB, 0.0)).xyz;
                    float lenT = length(wT_raw);
                    float lenB = length(wB_raw);
                    if (lenT > 1e-4 && lenB > 1e-4) {
                        surf.uvPerMeter = clamp(vec2(1.0 / lenT, 1.0 / lenB), vec2(0.002), vec2(16.0));
                    }
                    vec3 wN = vec3(surf.geomNormal16);
                    vec3 wT = wT_raw - wN * dot(wT_raw, wN);
                    vec3 wB = wB_raw - wN * dot(wB_raw, wN);
                    if (dot(wT, wT) > 1e-5 && dot(wB, wB) > 1e-5) {
                        surf.tangent16 = f16RenormalizeUnit(f16vec3(normalize(wT)));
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

// True Display-Resolution Perceptual Ray Cone LOD:
// Drops a mip ONLY when the projected display-pixel footprint genuinely exceeds texel resolution (imperceptible to human eye!).
float computeRayConeLod(float hitDist, float NdotV, float texelsPerUv, vec2 uvPerMeter, float maxMipLod, uint bounceIndex) {
    float baseResMip = getBaseTextureMip();
    float renderH = max(1.0, camera.mipAdaptiveParams.y > 1.0 ? camera.mipAdaptiveParams.y : float(camera.screenDim.y));
    float dispH = max(renderH, camera.hybridRasterParams.w);
    float tanHalfFovY = clamp(camera.mipAdaptiveParams.w > 0.05 ? camera.mipAdaptiveParams.w : abs(camera.projInverse[1][1]), 0.25, 2.5);
    float pixelPitchRad = (2.0 * tanHalfFovY) / dispH;
    // Use gentle sqrt(NdotV) for isotropic LOD so glancing floor tiles rely on AF instead of dropping 3 extra mips
    float coneFootprintWorld = (hitDist * pixelPitchRad * 0.70) / max(0.32, sqrt(max(0.04, NdotV)));
    float uvScale = max(uvPerMeter.x, uvPerMeter.y);
    float effTexels = max(1.0, texelsPerUv * uvScale * exp2(-baseResMip));
    float projectedLod = log2(max(1.0, coneFootprintWorld * effTexels));
    float bounceBias = float(bounceIndex) * 1.5;
    return clamp(baseResMip + projectedLod + bounceBias + getMipLodBias(), baseResMip, max(baseResMip, maxMipLod));
}

// True Display-Resolution Ray-Cone tangent-space differentials for hardware 16x Anisotropic Filtering.
// Multiplies by exact surf.uvPerMeter so 1K entity sheets (Iron Golem, Villager, Warden, Tools) sample true Mip 0!
// NOTE: VkSampler on BlockTextures ALREADY applies minLod(baseMip) and mipLodBias, so we NEVER double-apply them here!
void computeRayConeGradients(float hitDist, vec3 V, vec3 geomN, vec3 T, vec3 B, vec2 uvPerMeter, uint bounceIndex,
    out vec2 dUVdx, out vec2 dUVdy) {
    #if JZ_ENABLE_AF == 0
    dUVdx = vec2(0.0);
    dUVdy = vec2(0.0);
    return;
    #endif
    float renderH = max(1.0, camera.mipAdaptiveParams.y > 1.0 ? camera.mipAdaptiveParams.y : float(camera.screenDim.y));
    float dispH = max(renderH, camera.hybridRasterParams.w);
    float tanHalfFovY = clamp(camera.mipAdaptiveParams.w > 0.05 ? camera.mipAdaptiveParams.w : abs(camera.projInverse[1][1]), 0.25, 2.5);
    // Display-pixel pitch * 0.68 (-0.55 mip perceptual threshold): keeps 1K textures razor-sharp until mip transition is imperceptible
    float pixelWorld = hitDist * ((2.0 * tanHalfFovY) / dispH) * 0.68;
    vec3 upRef = (abs(V.y) < 0.99) ? vec3(0.0, 1.0, 0.0) : vec3(1.0, 0.0, 0.0);
    vec3 rx = normalize(cross(upRef, V));
    vec3 ry = normalize(cross(V, rx));
    float denom = max(0.14, abs(dot(V, geomN)));
    vec3 pX = (rx - V * (dot(rx, geomN) / denom)) * pixelWorld;
    vec3 pY = (ry - V * (dot(ry, geomN) / denom)) * pixelWorld;
    float bounceScale = exp2(float(bounceIndex) * 1.25);
    if (getTexFilterMode() == 0u) {
        bounceScale *= 0.20;
    }
    dUVdx = vec2(dot(pX, T), dot(pX, B)) * uvPerMeter * bounceScale;
    dUVdy = vec2(dot(pY, T), dot(pY, B)) * uvPerMeter * bounceScale;
}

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

// 50%-Centered Real-World Heightmap Relief / Parallax Occlusion Mapping (Materialize RHGSBM.r)
vec2 applyParallaxOcclusionMapping(vec2 uv, float physicsSlice, vec3 viewDirTS, vec3 lightDirTS,
    float lod, float distFade, uint cornerEdgeMask,
    out float outPomShadow, out vec3 outPatchNormalTS,
    out bool outHitSteepWall, out float outWorldOffset) {
    outPomShadow = 1.0;
    outPatchNormalTS = vec3(0.0, 0.0, 1.0);
    outHitSteepWall = false;
    outWorldOffset = 0.0;

    uint pomQual = getPomQuality();
    if (pomQual == 0u) {
        return uv;
    }

    float vz = abs(viewDirTS.z);
    float angleTaper = smoothstep(0.08, 0.28, vz);
    float heightDepth = getPomHeightDepth() * distFade * angleTaper;
    if (heightDepth <= 1e-4) {
        return uv;
    }

    int numLevels = max(1, textureQueryLevels(BlockRHGSBMTextures));
    float baseMip = getBaseTextureMip();
    float unbiasLod = lod - min(0.0, getMipLodBias());
    float sampleMip = clamp(max(unbiasLod + 0.5, 1.0), baseMip, float(numLevels - 1));
    float bevelW = clamp(heightDepth * 1.10, 0.032, 0.13);

    vec2 dirUV = vec2(-viewDirTS.x, -viewDirTS.y) * (heightDepth / max(vz, 0.28));
    float maxShift = max(0.08, heightDepth * 3.0) * distFade;
    float shiftLen = length(dirUV);
    if (shiftLen > maxShift) {
        dirUV *= (maxShift / shiftLen);
    }

    vec2 tileBase = floor(uv);
    vec2 uvTop = uv - dirUV * 0.5;

    int maxLinSteps = (pomQual >= 3u) ? 16 : ((pomQual == 2u) ? 10 : 6);
    int minLinSteps = (pomQual >= 3u) ? 8 : ((pomQual == 2u) ? 5 : 4);
    float baseLin = mix(float(maxLinSteps), float(minLinSteps), clamp(vz, 0.0, 1.0));
    int linearSteps = max(4, int(mix(4.0, baseLin, clamp(distFade, 0.0, 1.0))));
    int binarySteps = 2;
    int shadowSteps = (pomQual >= 3u) ? 2 : 1;

    float dt = 1.0 / float(linearSteps);
    float dither = isTaaEnabled() ? 0.5 : spatioTemporalBlueNoise1D(uvec2(gl_LaunchIDEXT.xy), camera.screenDim.z * 5u + 13u);
    float tPrev = 0.0;
    float tCurr = 0.0;
    float hPrev = sampleStitchedHeight(uvTop, tileBase, physicsSlice, sampleMip, cornerEdgeMask, bevelW);
    float hCurr = hPrev;
    float rayHPrev = 1.0;
    bool  hit = (hPrev >= 1.0 - 1e-4);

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

    if (hit && tCurr > tPrev) {
        float lo = tPrev;
        float hi = tCurr;
        float loDiff = hPrev - rayHPrev;
        float hiDiff = hCurr - (1.0 - tCurr);
        for (int b = 0; b < binarySteps; ++b) {
            float denom = hiDiff - loDiff;
            float fracSec = (abs(denom) > 1e-4) ? clamp(-loDiff / denom, 0.15, 0.85) : 0.5;
            float mid = mix(lo, hi, fracSec);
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
    outWorldOffset = (hitH - 0.5) * heightDepth;

    ivec2 hDim = max(textureSize(BlockRHGSBMTextures, int(sampleMip)).xy, ivec2(16));
    vec2  texStep = 1.5 / vec2(hDim);
    float hR = sampleStitchedHeight(pomUV + vec2(texStep.x, 0.0), tileBase, physicsSlice, sampleMip, cornerEdgeMask, bevelW);
    float hL = sampleStitchedHeight(pomUV - vec2(texStep.x, 0.0), tileBase, physicsSlice, sampleMip, cornerEdgeMask, bevelW);
    float hD = sampleStitchedHeight(pomUV + vec2(0.0, texStep.y), tileBase, physicsSlice, sampleMip, cornerEdgeMask, bevelW);
    float hU = sampleStitchedHeight(pomUV - vec2(0.0, texStep.y), tileBase, physicsSlice, sampleMip, cornerEdgeMask, bevelW);
    float slopeScale = float(hDim.x) * heightDepth * 0.38;
    outPatchNormalTS = normalize(vec3(-(hR - hL) * slopeScale, -(hD - hU) * slopeScale, 1.0));
    outHitSteepWall = (abs(hitH - 0.5) > 0.015) || (length(outPatchNormalTS.xy) > 0.08);

    if (pomQual >= 2u && distFade >= 0.45 && lightDirTS.z > 0.05 && hitH < 0.98) {
        vec2 sunUVSpan = (lightDirTS.xy / max(lightDirTS.z, 0.24)) * heightDepth * (1.0 - hitH);
        float shadow = 1.0;
        for (int s = 1; s <= shadowSteps; ++s) {
            float fracS = float(s) / float(shadowSteps);
            vec2  sUV = pomUV + sunUVSpan * fracS;
            float rayH = mix(hitH, 1.0, fracS);
            float surfH = sampleStitchedHeight(sUV, tileBase, physicsSlice, sampleMip, cornerEdgeMask, bevelW);
            float occ = surfH - rayH;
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
    uint safeTexId = min(texId, 4095u);
    ivec2 texDim = max(textureSize(globalTextures[nonuniformEXT(safeTexId)], 0), ivec2(16));
    vec2 pixelSize = 1.0 / vec2(texDim);

    #if JZ_ENABLE_AF != 0
    bool isSingleMipAtlas = (textureQueryLevels(globalTextures[nonuniformEXT(safeTexId)]) <= 1);
    vec2 maxGradAtlas = isSingleMipAtlas ? (1.25 / vec2(texDim)) : vec2(0.06);
    // dUVdx / dUVdy are ALREADY scaled by exact surf.uvPerMeter in texture UV space!
    vec2 dUVdxAtlas = clamp(dUVdx, -maxGradAtlas, maxGradAtlas);
    vec2 dUVdyAtlas = clamp(dUVdy, -maxGradAtlas, maxGradAtlas);
    vec4 baseSample = textureGrad(globalTextures[nonuniformEXT(safeTexId)], uv, dUVdxAtlas, dUVdyAtlas);
    #else
    vec4 baseSample = textureLod(globalTextures[nonuniformEXT(safeTexId)], uv, lod);
    #endif
    outAlbedo = jzSrgbToLinear(baseSample.rgb);
    outAlpha = baseSample.a;

    if (prd.bounceIndex > 0u) {
        outTangentNormal = vec3(0.0, 0.0, 1.0);
        outHeight = 0.5;
        outRoughness = isEntityPart ? 0.55 : 0.80;
        outMetalness = 0.0;
        outAo = 0.85;
        outEdge = 0.5;
        return;
    }

    float l00 = dot(textureLod(globalTextures[nonuniformEXT(safeTexId)], uv + vec2(-1.0, -1.0) * pixelSize, lod).rgb, LUMA_WEIGHTS);
    float l10 = dot(textureLod(globalTextures[nonuniformEXT(safeTexId)], uv + vec2(0.0, -1.0) * pixelSize, lod).rgb, LUMA_WEIGHTS);
    float l20 = dot(textureLod(globalTextures[nonuniformEXT(safeTexId)], uv + vec2(1.0, -1.0) * pixelSize, lod).rgb, LUMA_WEIGHTS);
    float l01 = dot(textureLod(globalTextures[nonuniformEXT(safeTexId)], uv + vec2(-1.0, 0.0) * pixelSize, lod).rgb, LUMA_WEIGHTS);
    float l21 = dot(textureLod(globalTextures[nonuniformEXT(safeTexId)], uv + vec2(1.0, 0.0) * pixelSize, lod).rgb, LUMA_WEIGHTS);
    float l02 = dot(textureLod(globalTextures[nonuniformEXT(safeTexId)], uv + vec2(-1.0, 1.0) * pixelSize, lod).rgb, LUMA_WEIGHTS);
    float l12 = dot(textureLod(globalTextures[nonuniformEXT(safeTexId)], uv + vec2(0.0, 1.0) * pixelSize, lod).rgb, LUMA_WEIGHTS);
    float l22 = dot(textureLod(globalTextures[nonuniformEXT(safeTexId)], uv + vec2(1.0, 1.0) * pixelSize, lod).rgb, LUMA_WEIGHTS);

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
    outHeight = clamp(centerLum, 0.0, 1.0);
    if (isEntityPart) {
        float steelSig = smoothstep(0.42, 0.78, centerLum) * (1.0 - smoothstep(0.08, 0.22, chromaSat));
        float goldCyanSig = smoothstep(0.45, 0.85, maxC) * smoothstep(0.48, 0.82, chromaSat) * (1.0 - smoothstep(0.25, 0.65, outAlbedo.g < outAlbedo.r ? 0.0 : outAlbedo.g - outAlbedo.b));
        outMetalness = clamp(steelSig * 0.78 + goldCyanSig * 0.45, 0.0, 0.85);
        outRoughness = clamp(0.76 - smoothstep(0.30, 0.82, maxC) * 0.36 - outMetalness * 0.24 + sqrt(variance) * 0.25, 0.20, 0.92);
    } else {
        outRoughness = clamp(0.72 + sqrt(variance) * 0.65, 0.64, 0.96);
        outMetalness = 0.0;
    }
    outAo = clamp(pow(max(centerLum, 0.02) * 1.35, 0.65), 0.42, 1.0);
    outEdge = clamp(0.5 + (edgeMag - 0.12) * 0.45, 0.25, 0.78);
}

// Unified 6-Face Directional & Shared-Physics 5-Channel Auto-PBR Sampler
PbrMaterialSample evaluate5ChannelPBR(DecodedSurface16 surf, GeometryInstanceRecord rec, vec3 worldPos, vec3 V, float hitDist, bool fastDiffuseOnly) {
    PbrMaterialSample mat;
    mat.isWater = false;
    mat.waterTint = vec3(0.15, 0.45, 0.80);
    mat.pomShadow = 1.0;
    mat.pomWorldOffset = 0.0;
    mat.emissiveSliceId = 0u;
    mat.is5ChEmissive = false;
    mat.emissiveUv = surf.uv32;

    vec3 geomN = vec3(surf.geomNormal16);
    vec3 T = vec3(surf.tangent16);
    vec3 B = vec3(surf.bitangent16);
    vec2 uv = surf.uv32;

    float NdotV = max(0.001, dot(geomN, V));

    uint faceSliceId = resolveDirectionalFaceSlice(surf.geomNormal16, rec);
    uint pbrFlags = rec.materialInfo.y & 0xFFFFu;
    uint sharedPhys = (rec.materialInfo.y >> 16u) & 0x7FFFu;

    if (surf.ktx2FaceSlice > 0u || (surf.ktx2PbrFlags & PBR_FLAG_HAS_5CH_ARRAY) != 0u) {
        faceSliceId = surf.ktx2FaceSlice;
        sharedPhys = surf.ktx2SharedPhys;
        pbrFlags = (pbrFlags & (PBR_FLAG_ALPHA_CUTOUT | PBR_FLAG_TRANSLUCENT)) | surf.ktx2PbrFlags;
    } else if ((surf.ktx2PbrFlags & PBR_FLAG_DH_PALETTE_NOISE) != 0u) {
        faceSliceId = 0u;
        sharedPhys = 0u;
        pbrFlags = (pbrFlags & (PBR_FLAG_ALPHA_CUTOUT | PBR_FLAG_TRANSLUCENT)) | surf.ktx2PbrFlags;
    }

    vec2 dUVdx;
    vec2 dUVdy;
    computeRayConeGradients(hitDist, V, geomN, T, B, surf.uvPerMeter, prd.bounceIndex, dUVdx, dUVdy);

    vec3 tangentNormal;

    if ((pbrFlags & PBR_FLAG_DH_PALETTE_NOISE) != 0u) {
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
        ivec3 pbrDim = textureSize(BlockTextures, 0);
        float maxMip = float(max(1, textureQueryLevels(BlockTextures)) - 1);
        float lod = computeRayConeLod(hitDist, NdotV, float(max(pbrDim.x, pbrDim.y)), surf.uvPerMeter, maxMip, prd.bounceIndex);

        float diffuseSlice = float(faceSliceId);
        float physicsSlice = ((pbrFlags & PBR_FLAG_SHARED_PHYSICS) != 0u && sharedPhys != 0u)
        ? float(sharedPhys)
        : diffuseSlice;

        bool isEntityOrItem = ((rec.materialInfo.y & PBR_FLAG_IS_ENTITY_PART) != 0u);
        bool isDhTerrainInst = ((rec.materialInfo.y & (PBR_FLAG_DH_INSTANCE | PBR_FLAG_DH_RASTER_SHADED)) != 0u);
        bool canPom = !fastDiffuseOnly && !isDhTerrainInst && (JZ_ENABLE_POM != 0) && !isEntityOrItem && ((pbrFlags & PBR_FLAG_HAS_RHGSBM) != 0u) && ((pbrFlags & (PBR_FLAG_TRANSLUCENT | PBR_FLAG_ALPHA_CUTOUT)) == 0u);
        vec3 pomPatchNormalTS = vec3(0.0, 0.0, 1.0);
        bool hitPomWall = false;
        if (canPom && isPomEnabled() && prd.bounceIndex == 0u && hitDist < 10.0) {
            float pomDistFade = 1.0 - smoothstep(5.5, 10.0, hitDist);
            vec3 viewDirTS = vec3(dot(V, T), dot(V, B), dot(V, geomN));
            vec3 sunDirNorm = normalize(camera.sunDirection.xyz);
            vec3 lightDirTS = vec3(dot(sunDirNorm, T), dot(sunDirNorm, B), dot(sunDirNorm, geomN));
            float pomSelfShadow = 1.0;
            float pomOff = 0.0;
            uv = applyParallaxOcclusionMapping(uv, physicsSlice, viewDirTS, lightDirTS, lod, pomDistFade,
                surf.cornerEdgeMask, pomSelfShadow, pomPatchNormalTS, hitPomWall, pomOff);
            mat.pomShadow = pomSelfShadow;
            mat.pomWorldOffset = pomOff;
        }

        // Clamp opaque/cutout item & entity UVs inside half-texel border of the slice's populated rect
        // (supporting rectangular 1K-base entity KTX2 sheets like 1024x512, 1024x576, 576x1024!)
        vec2 sliceUvScale = getSliceUvScale(faceSliceId);
        bool isRectSlice = (sliceUvScale.x < 0.999 || sliceUvScale.y < 0.999);
        bool isEntityCutout = isEntityOrItem && ((pbrFlags & PBR_FLAG_TRANSLUCENT) == 0u);
        if (isEntityCutout || isRectSlice) {
            vec2 safeEntUv = (uv.x < 0.0 || uv.x > 1.0 || uv.y < 0.0 || uv.y > 1.0) ? fract(uv) : uv;
            int maxMipC = max(0, textureQueryLevels(BlockTextures) - 1);
            int actMipC = clamp(int(round(getBaseTextureMip())), 0, maxMipC);
            vec2 actDim = max(vec2(textureSize(BlockTextures, actMipC).xy), vec2(1.0));
            vec2 halfTexel = 0.5 / actDim;
            uv = clamp(safeEntUv * sliceUvScale, halfTexel, max(halfTexel, sliceUvScale - halfTexel));
            dUVdx *= sliceUvScale;
            dUVdy *= sliceUvScale;
        }

        // 1. Diffuse (_diffuseOriginal - sRGB BC7 + Alpha via full hardware Anisotropic textureGrad on all 6 faces)
        bool fastBounceLod = fastDiffuseOnly || (prd.bounceIndex > 0u && prd.transKind != 4u);
        vec4 diffSample = fastBounceLod
        ? textureLod(BlockTextures, vec3(uv, diffuseSlice), max(getBaseTextureMip() + 1.5, 2.0))
        : textureGrad(BlockTextures, vec3(uv, diffuseSlice), dUVdx, dUVdy);
        vec3 resolvedAlbedo = diffSample.rgb;
        float resolvedAlpha = diffSample.a;
        if (isEntityCutout) {
            if (diffSample.a < 0.96) {
                int maxMip = max(0, textureQueryLevels(BlockTextures) - 1);
                int activeMip = clamp(int(round(getBaseTextureMip())), 0, maxMip);
                ivec2 dim = max(textureSize(BlockTextures, activeMip).xy, ivec2(1));
                ivec2 px = clamp(ivec2(floor(uv * vec2(dim))), ivec2(0), dim - ivec2(1));
                int sIdx = int(faceSliceId);
                vec4 mipA = texelFetch(BlockTextures, ivec3(px, sIdx), activeMip);
                if (mipA.a >= 0.12) {
                    resolvedAlbedo = mipA.rgb;
                } else {
                    vec3 acc = vec3(0.0);
                    float wSum = 0.0;
                    const ivec2 offs4[4] = ivec2[4](ivec2(1, 0), ivec2(-1, 0), ivec2(0, 1), ivec2(0, -1));
                    for (int ni = 0; ni < 4; ++ni) {
                        ivec2 np = clamp(px + offs4[ni], ivec2(0), dim - ivec2(1));
                        vec4 ns = texelFetch(BlockTextures, ivec3(np, sIdx), activeMip);
                        if (ns.a >= 0.12) {
                            acc += ns.rgb;
                            wSum += 1.0;
                        }
                    }
                    if (wSum < 0.5) {
                        const ivec2 offsD[4] = ivec2[4](ivec2(1, 1), ivec2(-1, 1), ivec2(1, -1), ivec2(-1, -1));
                        for (int ni = 0; ni < 4; ++ni) {
                            ivec2 np = clamp(px + offsD[ni], ivec2(0), dim - ivec2(1));
                            vec4 ns = texelFetch(BlockTextures, ivec3(np, sIdx), activeMip);
                            if (ns.a >= 0.12) {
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
        mat.albedo = resolvedAlbedo;
        mat.alpha = resolvedAlpha;
        mat.emissiveSliceId = faceSliceId;
        mat.is5ChEmissive = true;
        mat.emissiveUv = uv;

        if (fastBounceLod) {
            tangentNormal = vec3(0.0, 0.0, 1.0);
            mat.ao = 1.0;
            mat.edge = 0.5;
            mat.height = 0.5;
            mat.roughness = 0.78;
            mat.metalness = 0.0;
        } else {
            float normalStr = getNormalStrength();
            if ((pbrFlags & PBR_FLAG_HAS_NORMAL) != 0u) {
                vec3 rawNormal = textureGrad(BlockNormalTextures, vec3(uv, physicsSlice), dUVdx, dUVdy).rgb;
                vec3 mapN = normalize(vec3((rawNormal.xy * 2.0 - 1.0) * normalStr, max(0.08, rawNormal.z * 2.0 - 1.0)));
                if (hitPomWall) {
                    tangentNormal = normalize(vec3(mapN.xy + pomPatchNormalTS.xy * 0.65, max(0.15, mapN.z * pomPatchNormalTS.z)));
                } else {
                    tangentNormal = mapN;
                }
            } else {
                tangentNormal = hitPomWall ? pomPatchNormalTS : vec3(0.0, 0.0, 1.0);
            }

            bool usePackedBc5AoEdge = (emissiveConfigs[clamp(int(physicsSlice), 0, 1023)].header.z < -0.5);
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

            if ((pbrFlags & PBR_FLAG_HAS_RHGSBM) != 0u) {
                vec3 rhgsbm = textureGrad(BlockRHGSBMTextures, vec3(uv, physicsSlice), dUVdx, dUVdy).rgb;
                mat.height = rhgsbm.r;
                float smoothG = clamp(rhgsbm.g, 0.0, 1.0);
                float metalB = clamp(rhgsbm.b, 0.0, 1.0);
                mat.roughness = clamp(1.0 - smoothG, 0.045, 1.0);
                mat.metalness = metalB;
            } else {
                mat.height = 0.5;
                mat.roughness = 0.72;
                mat.metalness = 0.0;
            }
            if (isEntityCutout) {
                mat.ao = max(mat.ao, 0.35);
            }
            if (isDhTerrainInst && (pbrFlags & PBR_FLAG_TRANSLUCENT) == 0u) {
                // Prevent grazing-angle specular fireflies / chromatic neon quad outlines on distant DH terrain at night
                mat.roughness = max(mat.roughness, 0.62);
                mat.metalness = min(mat.metalness, 0.08);
                mat.edge = 0.5;
            }
        }
    } else {
        uint safeFaceTexId = min(faceSliceId, 4095u);
        ivec2 bindDim = max(textureSize(globalTextures[nonuniformEXT(safeFaceTexId)], 0), ivec2(16));
        float atlasMaxMip = float(max(1, textureQueryLevels(globalTextures[nonuniformEXT(safeFaceTexId)])) - 1);
        float lod = computeRayConeLod(hitDist, NdotV, float(max(bindDim.x, bindDim.y)), surf.uvPerMeter, min(atlasMaxMip, 5.0), prd.bounceIndex);
        bool isEnt = ((pbrFlags & PBR_FLAG_IS_ENTITY_PART) != 0u);
        rehabGenerateMapsFromBindless(faceSliceId, uv, lod, dUVdx, dUVdy, isEnt,
            mat.albedo, mat.alpha, tangentNormal,
            mat.ao, mat.edge,
            mat.height, mat.roughness, mat.metalness);
        mat.emissiveSliceId = faceSliceId;
        mat.is5ChEmissive = false;
        mat.emissiveUv = uv;
    }

    vec3 rawVertexTint = surf.vertexColor;
    vec3 biomeTint = rawVertexTint;
    if ((pbrFlags & PBR_FLAG_HAS_5CH_ARRAY) != 0u) {
        float vAo = clamp(max(rawVertexTint.r, max(rawVertexTint.g, rawVertexTint.b)), 0.0, 1.0);
        float vMin = min(rawVertexTint.r, min(rawVertexTint.g, rawVertexTint.b));
        if ((pbrFlags & PBR_FLAG_FOLIAGE_TINT) != 0u && (vAo - vMin) > 0.02) {
            vec3 chroma = clamp(rawVertexTint / max(vAo, 0.01), vec3(0.0), vec3(1.0));
            // Preserve non-gray accents (yellow lemons on jungle_leaves) AND warm brown dirt on grass_block_side!
            float texMax = max(mat.albedo.r, max(mat.albedo.g, mat.albedo.b));
            float texMin = min(mat.albedo.r, min(mat.albedo.g, mat.albedo.b));
            float texSat = (texMax > 1e-4) ? ((texMax - texMin) / texMax) : 0.0;
            bool isWarmDirt = (mat.albedo.r > mat.albedo.g * 1.045) && (mat.albedo.g >= mat.albedo.b * 0.95);
            float tintMask = isWarmDirt ? 0.0 : (1.0 - smoothstep(0.10, 0.26, texSat));
            biomeTint = mix(vec3(1.0), chroma, tintMask) * mix(0.90, 1.0, sqrt(vAo));
        } else {
            biomeTint = vec3(mix(0.90, 1.0, sqrt(vAo)));
        }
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
        bool hasWaterTint = (rawVertexTint.b > rawVertexTint.r * 1.06) || (rawVertexTint.g > rawVertexTint.r * 1.06);
        bool isVanillaOrDhWater = ((pbrFlags & PBR_FLAG_HAS_5CH_ARRAY) == 0u) || ((pbrFlags & PBR_FLAG_DH_PALETTE_NOISE) != 0u);
        if (hasWaterTint && ((isVanillaOrDhWater && mat.alpha > 0.05) || (mat.alpha > 0.15 && mat.alpha < 0.96))) {
            mat.isWater = true;
            mat.waterTint = clamp(rawVertexTint, vec3(0.06), vec3(0.95));
            if (isWaterRealistic()) {
                vec3 rippleTS = computeWaterMicroRippleNormalTS(worldPos, geomN, T, B, hitDist, camera.camPos.w);
                tangentNormal = ((pbrFlags & PBR_FLAG_HAS_NORMAL) != 0u)
                ? normalize(mix(tangentNormal, rippleTS, 0.78))
                : rippleTS;
                float nsFoam = evaluateNavierStokesWaterFoam(worldPos, geomN, camera.camPos.w);
                mat.roughness = mix((abs(geomN.y) > 0.72) ? 0.022 : 0.048, 0.42, nsFoam);
                mat.edge = nsFoam;
                mat.albedo = mix(mat.waterTint, vec3(0.88, 0.94, 0.98), nsFoam);
            } else {
                mat.roughness = 0.14;
                mat.edge = 0.0;
            }
            mat.ao = 1.0;
            mat.metalness = 0.0;
        }
    }

    bool isDhNoEdge = ((rec.materialInfo.y & (PBR_FLAG_DH_INSTANCE | PBR_FLAG_DH_PALETTE_NOISE | PBR_FLAG_DH_RASTER_SHADED)) != 0u);
    if (!fastDiffuseOnly && !isDhNoEdge && !mat.isWater && (pbrFlags & PBR_FLAG_TRANSLUCENT) == 0u && isMaterializeEdgeOn()) {
        float edgePow = getMaterializeEdgePow();
        if (edgePow > 0.001) {
            mat.albedo = clamp(mat.albedo * ((mat.edge - 0.5) * edgePow + 1.0), vec3(0.0), vec3(1.0));
        }
        mat.ao = clamp(mat.ao * clamp(mat.edge + 0.5, 0.0, 1.0), 0.0, 1.0);
    }
    float aoPow = max(getAoStrength(), 0.001);
    mat.ao = clamp(pow(max(mat.ao, 1e-4), aoPow), 0.04, 1.0);

    f16vec3 tNorm16 = f16RenormalizeUnit(f16vec3(tangentNormal));
    f16vec3 worldN16 = f16RenormalizeUnit(
        surf.tangent16 * tNorm16.x +
        surf.bitangent16 * tNorm16.y +
        surf.geomNormal16 * tNorm16.z
    );
    mat.worldNormal = vec3(worldN16);

    vec3 surfT0 = vec3(surf.tangent16);
    vec3 orthoT = surfT0 - mat.worldNormal * dot(surfT0, mat.worldNormal);
    if (dot(orthoT, orthoT) < 1e-5) {
        vec3 altAxis = abs(mat.worldNormal.y) < 0.9 ? vec3(0.0, 1.0, 0.0) : vec3(1.0, 0.0, 0.0);
        orthoT = cross(altAxis, mat.worldNormal);
    }
    orthoT = normalize(orthoT);
    vec3 orthoB = normalize(cross(mat.worldNormal, orthoT));
    float microTwist = (tangentNormal.x * 0.62 - tangentNormal.y * 0.54) + (mat.height - 0.5) * 0.42;
    float cosTw = cos(microTwist);
    float sinTw = sin(microTwist);
    mat.worldTangent = orthoT * cosTw + orthoB * sinTw;
    mat.worldBitangent = -orthoT * sinTw + orthoB * cosTw;

    mat.albedo = clamp(mat.albedo * biomeTint, vec3(0.0), vec3(1.0));
    if (!mat.isWater) {
        if ((pbrFlags & PBR_FLAG_TRANSLUCENT) != 0u && (pbrFlags & PBR_FLAG_HAS_RHGSBM) == 0u) {
            mat.roughness = min(mat.roughness, 0.06);
        }
    } else {
        mat.albedo = clamp(mix(mat.albedo, mat.waterTint * 0.55, 0.50), vec3(0.03), vec3(1.0));
    }

    return mat;
}
