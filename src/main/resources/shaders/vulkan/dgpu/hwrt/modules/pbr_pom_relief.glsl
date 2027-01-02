// =============================================================================
// JingZero HWRT Module: Ray Cone LOD & Parallax Occlusion Mapping Relief
// =============================================================================
#ifndef JING_PBR_POM_RELIEF_GLSL
#define JING_PBR_POM_RELIEF_GLSL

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
    // Resolution-invariant physical slope scale (fixes 1K texture hDim=512 -> 15.56 extreme normal tilt causing black faces!)
    float slopeScale = clamp(heightDepth * 4.5, 0.04, 0.48);
    outPatchNormalTS = normalize(vec3(-(hR - hL) * slopeScale, -(hD - hU) * slopeScale, 1.0));
    outHitSteepWall = (abs(hitH - 0.5) > 0.015) || (length(outPatchNormalTS.xy) > 0.06);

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


#endif // JING_PBR_POM_RELIEF_GLSL
