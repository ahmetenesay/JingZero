// =============================================================================
// JingZero HWRT Module: Pure FP16 BDA Geometry Decoding & Tangent Basis
// =============================================================================
#ifndef JING_PBR_GEOM_DECODE_GLSL
#define JING_PBR_GEOM_DECODE_GLSL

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


#endif // JING_PBR_GEOM_DECODE_GLSL
