// =============================================================================
// JingZero HWRT Module: 5-Channel KTX2 PBR Sampling, Toksvig & Bevel Normals
// =============================================================================
#ifndef JING_PBR_MATERIAL_SAMPLE_GLSL
#define JING_PBR_MATERIAL_SAMPLE_GLSL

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

    vec3 outwardGeomN = vec3(surf.geomNormal16);
    bool isBackFacing = (dot(outwardGeomN, V) < 0.0);
    vec3 geomN = isBackFacing ? -outwardGeomN : outwardGeomN;
    vec3 T = vec3(surf.tangent16);
    vec3 B = vec3(surf.bitangent16);
    vec2 uv = surf.uv32;

    float NdotV = max(0.001, dot(geomN, V));

    // Resolve directional face slice using true outward cube face normal (never inverted on glass/diamond exit!)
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
            float toksvigRoughBoost = 0.0;
            if ((pbrFlags & PBR_FLAG_HAS_NORMAL) != 0u) {
                vec3 rawNormalSample = textureGrad(BlockNormalTextures, vec3(uv, physicsSlice), dUVdx, dUVdy).rgb;
                vec3 unnormN = rawNormalSample * 2.0 - 1.0;
                // Toksvig / Kaplanyan mip-filtered normal variance -> prevents sparkling specular aliasing & checkerboards!
                float nLen = clamp(length(unnormN), 0.20, 1.0);
                toksvigRoughBoost = clamp((1.0 - nLen) / max(nLen, 0.25), 0.0, 0.35);
                vec3 mapN = normalize(vec3(unnormN.xy * normalStr, max(0.18, unnormN.z)));
                if (hitPomWall) {
                    tangentNormal = jzCombineNormalsRNM(mapN, pomPatchNormalTS);
                } else {
                    tangentNormal = mapN;
                }
            } else {
                tangentNormal = hitPomWall ? pomPatchNormalTS : vec3(0.0, 0.0, 1.0);
            }

            // Glass & Optical Crystal (Diamond Block) Multi-Scale Heightmap Edge-Bevel Refraction Normals!
            // Samples fine + macro RHGSBM.r heightmap slopes so 1K beveled glass edges & diamond facets visibly bend light
            // on BOTH entry and exit boundaries (skips water surfaces which use Navier-Stokes ripples).
            bool looksLikeWater = ((pbrFlags & PBR_FLAG_TRANSLUCENT) != 0u)
            && ((pbrFlags & PBR_FLAG_CLEARCOAT) == 0u)
            && ((surf.vertexColor.b > surf.vertexColor.r * 1.06) || (surf.vertexColor.g > surf.vertexColor.r * 1.06));
            bool isOpticalRefractor = !isEntityOrItem && !isDhTerrainInst && !looksLikeWater
            && ((pbrFlags & PBR_FLAG_HAS_RHGSBM) != 0u)
            && (((pbrFlags & PBR_FLAG_TRANSLUCENT) != 0u) || ((pbrFlags & PBR_FLAG_CLEARCOAT) != 0u))
            && (hitDist < 56.0);
            if (isOpticalRefractor) {
                int hMaxMip = max(0, textureQueryLevels(BlockRHGSBMTextures) - 1);
                float hLodFine = clamp(lod, getBaseTextureMip(), float(hMaxMip));
                float hLodMacro = clamp(max(hLodFine + 2.0, 2.0), getBaseTextureMip(), float(hMaxMip));
                ivec2 hDimO = max(textureSize(BlockRHGSBMTextures, int(hLodFine)).xy, ivec2(16));
                vec2 hStepF = 2.0 / vec2(hDimO);
                vec2 hStepM = vec2(0.012);
                vec2 tileBaseO = floor(uv);
                vec2 uvR_f = tileBaseO + clamp(uv - tileBaseO + vec2(hStepF.x, 0.0), vec2(0.001), vec2(0.999));
                vec2 uvL_f = tileBaseO + clamp(uv - tileBaseO - vec2(hStepF.x, 0.0), vec2(0.001), vec2(0.999));
                vec2 uvD_f = tileBaseO + clamp(uv - tileBaseO + vec2(0.0, hStepF.y), vec2(0.001), vec2(0.999));
                vec2 uvU_f = tileBaseO + clamp(uv - tileBaseO - vec2(0.0, hStepF.y), vec2(0.001), vec2(0.999));
                float gxF = textureLod(BlockRHGSBMTextures, vec3(uvR_f, physicsSlice), hLodFine).r
                - textureLod(BlockRHGSBMTextures, vec3(uvL_f, physicsSlice), hLodFine).r;
                float gyF = textureLod(BlockRHGSBMTextures, vec3(uvD_f, physicsSlice), hLodFine).r
                - textureLod(BlockRHGSBMTextures, vec3(uvU_f, physicsSlice), hLodFine).r;

                vec2 uvR_m = tileBaseO + clamp(uv - tileBaseO + vec2(hStepM.x, 0.0), vec2(0.001), vec2(0.999));
                vec2 uvL_m = tileBaseO + clamp(uv - tileBaseO - vec2(hStepM.x, 0.0), vec2(0.001), vec2(0.999));
                vec2 uvD_m = tileBaseO + clamp(uv - tileBaseO + vec2(0.0, hStepM.y), vec2(0.001), vec2(0.999));
                vec2 uvU_m = tileBaseO + clamp(uv - tileBaseO - vec2(0.0, hStepM.y), vec2(0.001), vec2(0.999));
                float gxM = textureLod(BlockRHGSBMTextures, vec3(uvR_m, physicsSlice), hLodMacro).r
                - textureLod(BlockRHGSBMTextures, vec3(uvL_m, physicsSlice), hLodMacro).r;
                float gyM = textureLod(BlockRHGSBMTextures, vec3(uvD_m, physicsSlice), hLodMacro).r
                - textureLod(BlockRHGSBMTextures, vec3(uvU_m, physicsSlice), hLodMacro).r;

                float bevelGain = ((pbrFlags & PBR_FLAG_CLEARCOAT) != 0u) ? 2.65 : 2.15;
                vec2 gradH = (vec2(gxF, gyF) * 0.55 + vec2(gxM, gyM) * 0.75) * bevelGain;
                vec3 heightBevelN = normalize(vec3(-gradH.x, -gradH.y, 1.0));
                tangentNormal = jzCombineNormalsRNM(tangentNormal, heightBevelN);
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
                float baseRough = clamp(1.0 - smoothG, 0.012, 1.0);
                float tokWeight = smoothstep(0.03, 0.14, baseRough);
                mat.roughness = clamp(sqrt(baseRough * baseRough + toksvigRoughBoost * tokWeight * 0.25), 0.012, 1.0);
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

    // On back-facing exits (e.g. exiting glass/diamond block), negate the entire outward perturbed normal (-N_out)
    // so heightmap bevel slopes & diamond facets bend exiting rays with exact Snell physical orientation!
    f16vec3 tNorm16 = f16RenormalizeUnit(f16vec3(tangentNormal));
    f16vec3 worldOutN16 = f16RenormalizeUnit(
        surf.tangent16 * tNorm16.x +
        surf.bitangent16 * tNorm16.y +
        surf.geomNormal16 * tNorm16.z
    );
    vec3 signedWorldN = isBackFacing ? -vec3(worldOutN16) : vec3(worldOutN16);
    mat.worldNormal = jzEnsureValidShadingNormal(geomN, signedWorldN, V);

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

#endif // JING_PBR_MATERIAL_SAMPLE_GLSL
