#version 460
#extension GL_EXT_ray_tracing : require
#extension GL_GOOGLE_include_directive : enable

#include "common.glsl"

hitAttributeEXT vec2 attribs;

layout(location = 0) rayPayloadInEXT HitPayload prd;
layout(location = 1) rayPayloadEXT ShadowPayload shadowPrd;

// Modularized shader subsystems for lower register/VGPR pressure & clean maintenance:
#include "modules/pbr_surface_geom.glsl"
#include "modules/pbr_brdf_lighting.glsl"
#include "modules/pbr_weather_film.glsl"

vec3 sanitizeHdrRadiance(vec3 r) {
    if (any(isnan(r)) || any(isinf(r))) {
        return vec3(0.0);
    }
    return clamp(r, vec3(0.0), vec3(64.0));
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
    bool isDhInstance = ((rec.materialInfo.y & (PBR_FLAG_DH_INSTANCE | PBR_FLAG_DH_RASTER_SHADED)) != 0u)
                     || ((pbrFlags & PBR_FLAG_DH_PALETTE_NOISE) != 0u);
    bool isEntityPart = ((rec.materialInfo.y & PBR_FLAG_IS_ENTITY_PART) != 0u);
    bool isFastSecondaryBounce = (prd.bounceIndex > 0u);
    bool useRasterShadeOnly = (isDhRasterShadingOnly() && isDhInstance)
            || (isAdaptiveDistRasterEnabled() && prd.bounceIndex == 0u && !incomingSpecRefl
                && !isEntityPart && gl_HitTEXT >= getAdaptiveRtCutoffDist());

    PbrMaterialSample mat = evaluate5ChannelPBR(surf16, rec, worldPos, V, gl_HitTEXT, isFastSecondaryBounce || useRasterShadeOnly);

    prd.transKind  = 0u;
    prd.hitAlpha   = toFp16Unit(mat.alpha);
    prd.waterColor = toFp16Unit3(mat.waterTint);
    bool isGlass = false;
    if ((pbrFlags & PBR_FLAG_TRANSLUCENT) != 0u) {
        if (mat.isWater) {
            prd.hitKind = 2u; // Water surface
            prd.transKind = enteringFrontFace ? 1u : 3u;
        } else if (mat.alpha >= 0.90) {
            prd.hitKind = 1u;
            isGlass = false;
        } else {
            isGlass = true;
            prd.hitKind = 2u;
            prd.transKind = enteringFrontFace ? 2u : 5u;
            mat.roughness = min(mat.roughness, 0.05);
            mat.metalness = 0.0;
        }
    } else if ((pbrFlags & PBR_FLAG_CLEARCOAT) != 0u && mat.roughness < 0.14 && mat.metalness < 0.05) {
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

    // Calibrate AAA waxy cuticle roughness BEFORE direct sun/moon/torch/colored lighting & IBL
    // so EVERY leaf, flower, grass blade, and vine catches real crisp GGX specular highlights!
    bool isFoliageMat = !mat.isWater && !isGlass
            && isBotanicalFoliageSurface(mat.albedo, mat.metalness, mat.roughness, pbrFlags, isEntityPart);
    if (isFoliageMat) {
        mat.roughness = clamp(min(mat.roughness, 0.30), 0.14, 0.34);
    }

    // -------------------------------------------------------------------------
    // FAST PATH A: Secondary Diffuse GI & Specular Reflection Bounces (prd.bounceIndex > 0)
    // Uses 0 secondary RT shadow rays (samples hardware sun shadow map PCF or analytical horizon)
    // and skips primary-only POM/weather-film/Wither passes -> cuts RTX 3060 HWRT_TraceRays time >2x!
    // -------------------------------------------------------------------------
    if (isFastSecondaryBounce) {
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
            float vis = 1.0;
            if (push.enableShadows != 0u) {
                bool inSm = false;
                float smVis = sampleSunShadowMapPcf(worldPos, geomNormal, gl_HitTEXT, vec2(0.25, 0.75), false, inSm);
                vis = inSm ? smVis : smoothstep(-0.08, 0.22, dot(geomNormal, L));
            }
            if (vis > 0.01) {
                float tw = exp(-jzSqr((L.y - 0.04) * (1.0 / 0.16)));
                vec3 sCol = mix(vec3(3.35, 3.12, 2.75), vec3(3.55, 0.96, 0.28), clamp(tw * 1.15, 0.0, 1.0))
                          * camera.sunDirection.w * sunElevF;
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
        prd.radiance = toFp16Hdr(sanitizeHdrRadiance(bounceRad * vec3(prd.transmittanceTint)));
        return;
    }

    // -------------------------------------------------------------------------
    // FAST PATH B: Distant Horizons Rasterization Shading, Adaptive Distant
    // Standard Chunks, OR Distant Water (> 72m) Terminal Shading (0 extra RT rays!)
    // Guarantees distant oceans & rivers stay vividly visible all the way to horizon!
    // -------------------------------------------------------------------------
    bool isDistantWaterTerminal = mat.isWater && prd.bounceIndex == 0u && !incomingSpecRefl && gl_HitTEXT > 72.0;
    if (useRasterShadeOnly || isDistantWaterTerminal) {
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
        vec3 torchL = mat.albedo * vec3(2.85, 1.58, 0.60) * pow(bLight, 2.0) * mat.ao;
        vec3 heldL = evaluateHeldItemLight(worldPos, shadingN, V, mat.albedo, mat.roughness, mat.metalness, mat.ao);
        vec3 witherSpotL = (gl_HitTEXT < 80.0)
                ? evaluateWitherSpotlights(worldPos, shadingN, V, mat.albedo, mat.roughness, mat.metalness, mat.ao, false)
                : vec3(0.0);
        vec3 emitL = ((pbrFlags & PBR_FLAG_EMISSIVE) != 0u) ? (mat.albedo * 2.4) : vec3(0.0);

        prd.hitKind = 1u;
        prd.transKind = 11u; // Terminal hit -> RayGen skips secondary GI/refl/ReSTIR!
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
        prd.radiance = toFp16Hdr(sanitizeHdrRadiance((direct + indirect + torchL + heldL + witherSpotL + emitL) * vec3(prd.transmittanceTint)));
        return;
    }

    // Dynamic Weather Water Film (primary near-field rays only: skips secondary reflections & far terrain!)
    vec3 weatherLightningAdd = vec3(0.0);
    float weatherCoatStrength = 0.0;
    float weatherCoatRoughness = 0.055;
    vec3 weatherCoatNormal = shadingN;
    float weatherSkyOpen = 0.0;
    if (prd.bounceIndex == 0u && gl_HitTEXT < 120.0 && !isEndDimension() && !isNetherDimension() && !mat.isWater) {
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
            weatherSkyOpen = smoothstep(0.40, 0.88, weatherSkyNorm);
            if (rain > 0.02 && gl_HitTEXT < 44.0 && weatherSkyOpen > 0.01) {
                vec3 localHitPos = isEntityPart ? (gl_ObjectRayOriginEXT + gl_ObjectRayDirectionEXT * gl_HitTEXT) : worldPos;
                evaluateWeatherWaterFilm(
                        worldPos, localHitPos, geomNormal, isEntityPart, isGlass,
                        rain, thunder, climate, weatherSkyOpen, gl_HitTEXT, camera.camPos.w,
                        mat.albedo, mat.roughness, mat.metalness, shadingN,
                        weatherCoatStrength, weatherCoatRoughness, weatherCoatNormal);
            }
            if (flash > 0.01 && weatherSkyOpen > 0.02) {
                // Physical O2/N2 atmospheric ionization spectrum: pale cyan-blue-purple flash!
                float skyFacing = clamp(shadingN.y * 0.5 + 0.5, 0.22, 1.0);
                vec3 ionizedCol = mix(vec3(0.48, 0.86, 1.0), vec3(0.76, 0.54, 1.0), 0.36);
                weatherLightningAdd = mat.albedo * ionizedCol * (flash * weatherSkyOpen * skyFacing * 1.45);
            }
        }
    }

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
    float clampedPomOff = clamp(mat.pomWorldOffset, -0.095, 0.095);
    vec3 displacedOrigin = worldPos + geomNormal * clampedPomOff;
    if (abs(clampedPomOff) > 1e-4) {
        prd.worldPos = displacedOrigin;
        prd.hitT = max(push.rayMinDist, gl_HitTEXT - clampedPomOff / max(abs(dot(V, geomNormal)), 0.22));
    }
    float shadowBias = isEntityPart ? 0.042 : 0.012;
    vec3 shadowOrigin = displacedOrigin + geomNormal * shadowBias;

    bool endDim = isEndDimension();
    bool netherDim = isNetherDimension();
    bool hasCelestial = !endDim && !netherDim;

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

    uint packedLight     = rec.materialInfo.z & 0xFFFFu;
    float blockLightNorm = surf16.blockLightNorm;
    float skyLightNorm   = surf16.skyLightNorm;
    if (packedLight != 0u) {
        blockLightNorm = max(blockLightNorm, float(packedLight & 0xFFu) / 240.0);
        skyLightNorm   = min(skyLightNorm, float((packedLight >> 8u) & 0xFFu) / 240.0);
    }

    float nightDim   = mix(0.12, 1.0, smoothstep(-0.20, 0.22, L.y));
    bool bhActive = endDim && (isEndBlackHoleEnabled() || isEndPulsarEnabled());
    float endOpenVis = max(skyLightNorm, max(savedSunVis, savedPulsarVis) * 0.85);
    float skyVisTerm = endDim
    ? (bhActive ? mix(0.58, 0.96, endOpenVis) : mix(0.32, 0.62, skyLightNorm))
    : (netherDim ? 0.78 : (skyLightNorm * skyLightNorm * nightDim));
    float envAmbient = endDim ? 1.0 : (netherDim ? 0.95 : max(0.45, camera.skyHorizon.w));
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
        float frameMask = smoothstep(0.55, 0.92, mat.alpha);
        if (frameMask > 0.01) {
            iblLight = evaluateSkyboxIBL(shadingN, V, L, mat.albedo, mat.roughness, 0.0, 0.0, mat.ao)
            * envAmbient * 0.55 * skyVisTerm * frameMask;
        }
    } else {
        float rtSpecBlend = computeRtSpecBlend(mat.roughness, mat.metalness);
        // Keep brushed/rough metals (rough > 0.18, e.g. Iron Golem, wrought iron) supplied with soft sky IBL
        // so indirect metallic faces never collapse to pitch black when bounce rays hit shadowed ground.
        float minRoughMetalIbl = mat.metalness * smoothstep(0.14, 0.50, mat.roughness) * 0.48;
        float specIblWeight = (push.enableGI != 0u && prd.bounceIndex == 0u && isRtSpecReflEnabled())
        ? max(1.0 - rtSpecBlend, minRoughMetalIbl)
        : 1.0;
        vec3 baseIbl = evaluateSkyboxIBL(shadingN, V, L, mat.albedo, mat.roughness, mat.metalness, specIblWeight, mat.ao)
        * envAmbient * iblScale * skyVisTerm;

        if (isRtSkyIblEnabled() && push.enableGI != 0u && prd.bounceIndex == 0u && gl_HitTEXT < 56.0 && (endDim || skyLightNorm > 0.02)) {
            // Trace cleanly for all primary pixels within 56m (NO 50%-pixel checkerboard skip!)
            // eliminating the 100%-vs-55% alternating-pixel checkerboard across shadowed surfaces.
            vec3  iblDir;
            vec3  iblSkyRad;
            float iblPdf;
            vec2 iblBlue = spatioTemporalBlueNoise2D(uvec2(gl_LaunchIDEXT.xy), camera.screenDim.z, 73u);
            sampleImportanceSkyboxDirection(shadingN, geomNormal, L, iblBlue.x, iblBlue.y, iblDir, iblSkyRad, iblPdf);
            vec3 rtSkyIbl = vec3(0.0);
            float nDotIbl = dot(shadingN, iblDir);
            if (nDotIbl > 0.01 && dot(geomNormal, iblDir) > 0.01) {
                vec3 skyTint = vec3(1.0);
                float skyVis = (push.enableShadows != 0u) ? traceVisibilityRayDist(shadowOrigin, iblDir, 14.0, true, skyTint) : 1.0;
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
        } else {
            iblLight = baseIbl;
        }
    }

    float nvStrength = getNightVisionStrength();
    float kD_local = max(0.04, 0.96 * (1.0 - clamp(mat.metalness, 0.0, 1.0)));
    float surfaceDiffuseScale = mat.isWater ? mix(0.12, 0.85, clamp(mat.edge, 0.0, 1.0)) : (isGlass ? smoothstep(0.55, 0.92, mat.alpha) * 0.6 : 1.0);
    vec3 baseCaveFloor = netherDim
            ? mix(vec3(0.085, 0.032, 0.022), vec3(0.48, 0.44, 0.42), nvStrength)
            : mix(vec3(0.018, 0.020, 0.026), vec3(0.42, 0.45, 0.52), nvStrength);
    vec3 caveFloor = mat.albedo * kD_local * baseCaveFloor * mix(mat.ao, 1.0, nvStrength * 0.25) * surfaceDiffuseScale;

    vec3 torchCol = vec3(2.85, 1.58, 0.60);
    float torchFalloff = pow(blockLightNorm, 2.0) * surfaceDiffuseScale;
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
        torchSpec = tF0 * (tD * 0.070 * tF_scale) * torchCol * pow(blockLightNorm, 1.8) * mix(0.55, 1.0, mat.ao) * surfaceDiffuseScale;
    }
    // True Ray-Traced Colored Lighting & Stained Glass Spectral Transmission!
    // Trace up to 3 nearest dynamic colored lights through 07_shadow_alpha.rahit so light passing
    // through purple/red/cyan stained glass casts REAL vivid colored light onto terrain & grass!
    vec3 coloredDynLight = vec3(0.0);
    vec3 foliageDynTrans = vec3(0.0);
    float coloredCoverage = 0.0;
    if (prd.bounceIndex == 0u && gl_HitTEXT < 64.0) {
        int raysCast = 0;
        for (int ci = 0; ci < 8; ++ci) {
            float cRad = camera.dynLightPosRad[ci].w;
            if (cRad <= 0.1) continue;
            vec3 toC = camera.dynLightPosRad[ci].xyz - worldPos;
            float d2C = dot(toC, toC);
            if (d2C >= cRad * cRad || d2C < 1e-4) continue;
            float distC = sqrt(d2C);
            vec3 Lc = toC / distC;
            float rawNdl = dot(shadingN, Lc);
            float ndlC = max(0.0, (rawNdl + 0.32) / 1.32);
            if (ndlC <= 0.002 && !isFoliageMat) continue;

            float cVis = 1.0;
            vec3 glassTint = vec3(1.0);
            if (push.enableShadows != 0u && raysCast < 3 && distC > 0.35) {
                // Non-opaque trace invokes 07_shadow_alpha.rahit -> Beer-Lambert stained glass tint!
                cVis = traceVisibilityRayDist(shadowOrigin, Lc, max(0.15, distC - 0.55), false, glassTint);
                raysCast++;
            }
            float cSat = max(glassTint.r, max(glassTint.g, glassTint.b)) - min(glassTint.r, min(glassTint.g, glassTint.b));
            // When stained glass transmits chromatic light, let tinted rays pass clearly through the glass!
            float effVis = (cSat > 0.10) ? max(cVis, 0.94) : cVis;
            if (effVis <= 0.01) continue;

            float normD = distC / cRad;
            float winC = max(0.0, 1.0 - normD * normD);
            float attC = (winC * winC) / (0.32 + d2C * 0.11);
            vec3 lCol = camera.dynLightColPow[ci].rgb * glassTint * (camera.dynLightColPow[ci].w * (cSat > 0.10 ? 2.15 : 1.15));
            coloredDynLight += mat.albedo * kD_local * (1.0 / PI) * lCol * (attC * ndlC * effVis * mix(0.65, 1.0, mat.ao));
            if (isFoliageMat) {
                foliageDynTrans += evaluateAaaFoliageLightTrans(shadingN, V, Lc, mat.albedo, lCol * (attC * effVis), 0.72) * 0.72;
                foliageDynTrans += evaluateAaaFoliageCuticleSpec(shadingN, V, Lc, mat.roughness, lCol * (attC * effVis)) * 0.65;
            }
            coloredCoverage = clamp(coloredCoverage + attC * effVis * (cSat > 0.12 ? 1.6 : 0.85), 0.0, 1.0);
        }
        // Active explosion fireball terrain illumination
        float fRad = camera.vklFireLightPosRad.w;
        if (fRad > 0.5 && camera.vklFireLightColPow.w > 0.01) {
            vec3 toF = camera.vklFireLightPosRad.xyz - worldPos;
            float distSqF = dot(toF, toF);
            if (distSqF < fRad * fRad && distSqF > 1e-3) {
                float distF = sqrt(distSqF);
                float ndlF = max(0.0, (dot(shadingN, toF / distF) + 0.35) / 1.35);
                float normDF = distF / fRad;
                float winF = max(0.0, 1.0 - normDF * normDF);
                float attF = (winF * winF) / (0.75 + distSqF * 0.05);
                coloredDynLight += mat.albedo * kD_local * (1.0 / PI) * camera.vklFireLightColPow.rgb
                        * (camera.vklFireLightColPow.w * attF * ndlF * mix(0.65, 1.0, mat.ao));
            }
        }
    }
    // Suppress vanilla Manhattan-diamond blockLight wash wherever real radial inverse-square RT lights are active!
    float yellowKeep = mix(0.30, 0.0, coloredCoverage);
    vec3 torchLight = (torchDiffuse + torchSpec) * yellowKeep
            + evaluateHeldItemLight(worldPos, shadingN, V, mat.albedo, mat.roughness, mat.metalness, mat.ao) * surfaceDiffuseScale
            + min(coloredDynLight, vec3(24.0)) * surfaceDiffuseScale;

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
            emissive = lavaRad;
            unifiedMeanColor = mix(unifiedMeanColor, vec3(1.15, 0.36, 0.06), 0.50);
            darkDamp = max(darkDamp, 0.35);
        }
        if (endDim) {
            emissive *= vec3(1.15, 1.02, 1.28);
        }
        // Modulate entity emissive layers (Warden heartbeat, bioluminescent pulse, pulsating spots)
        // by per-instance alpha (rec.materialInfo.w bits 24..31) so Warden's heart visibly beats!
        if (isEntityPart && rec.materialInfo.w != 0u) {
            float entAlpha = float((rec.materialInfo.w >> 24u) & 0xFFu) * (1.0 / 255.0);
            emissive *= entAlpha;
            emissiveMask *= entAlpha;
            unifiedMeanColor *= entAlpha;
            unifiedLightNorm *= entAlpha;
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
            emissive += min(glintHdr * 0.85, vec3(2.8));
            emissiveMask = max(emissiveMask, clamp(glintEnergy * 0.85, 0.0, 0.95));
            unifiedMeanColor = max(unifiedMeanColor, glintCol * clamp(0.95 * glintIntensity, 0.15, 2.5));
            unifiedLightNorm = max(unifiedLightNorm, clamp(0.85 * glintIntensity, 0.0, 1.0));
        }
    }

    if (prd.bounceIndex == 0u && !mat.isWater) {
        prd.waterColor = toFp16Norm3(mat.worldTangent);
    } else if (prd.bounceIndex > 0u && (isEmissiveBlock || isEnchantGlint)) {
        prd.waterColor = toFp16Hdr(unifiedMeanColor);
        emissiveMask   = max(emissiveMask, unifiedLightNorm);
        if (!incomingSpecRefl) {
            emissive = mix(emissive, unifiedMeanColor * (isEnchantGlint ? 2.2 : 1.0), 0.72);
        }
        if (isEnchantGlint) {
            prd.transKind = 10u;
        }
    }

    vec3 vklFireBounce = vec3(0.0);
    if (isOpenVklVolumeActive()) {
        vec4 vklProbe = sampleOpenVklVolumeRGBA(worldPos + geomNormal * 1.15);
        if (vklProbe.g > 0.01) {
            float fireGain = min(4.2, vklProbe.g * 1.55);
            vklFireBounce = mat.albedo * (1.0 - mat.metalness * 0.65) * vec3(2.10, 0.72, 0.14) * fireGain * mix(0.85, 1.0, mat.ao);
        }
    }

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
    // AAA Thin-Walled Foliage BSDF: Beer-Lambert chlorophyll absorption + Henyey-Greenstein forward scattering
    // + dual-lobe waxy cuticle GGX specular across ALL lights (sun, moon, sky under-canopy, colored, held, torch)!
    vec3 foliageSssAdd = vec3(0.0);
    if (isFoliageMat) {
        // 1. Overhead sky zenith green glow (looking UP from beneath canopies!) + waxy cuticle skybox reflection
        foliageSssAdd += evaluateAaaFoliageSkyCanopy(
                shadingN, V, mat.albedo, camera.skyZenith.rgb, camera.skyHorizon.rgb,
                skyLightNorm, envAmbient * max(0.24, nightDim), mat.roughness);
        // 2. Sunlight backlit chlorophyll translucency + crisp cuticle sheen
        if (hasCelestial && sunElevationFade > 0.01) {
            vec3 sssSun = mix(vec3(3.20, 2.98, 2.55), vec3(3.55, 1.08, 0.30), clamp(sunTwilight * 1.15, 0.0, 1.0))
                        * camera.sunDirection.w * sunElevationFade;
            float sssVis = max(savedSunVis, skyLightNorm * 0.28);
            foliageSssAdd += evaluateAaaFoliageLightTrans(shadingN, V, L, mat.albedo, sssSun * sssVis, 0.82) * 0.85;
            foliageSssAdd += evaluateAaaFoliageCuticleSpec(shadingN, V, L, mat.roughness, sssSun * savedSunVis) * 0.72;
        }
        // 3. Moonlight filtering through canopy at night (fixes pitch-black tree silhouettes!)
        if (hasCelestial && sunElevationFade < 0.20 && moonElevation > 0.01) {
            vec3 sssMoon = vec3(0.42, 0.56, 0.92) * moonElevation;
            float mVisEst = max(skyLightNorm * 0.75, 0.14);
            foliageSssAdd += evaluateAaaFoliageLightTrans(shadingN, V, Lmoon, mat.albedo, sssMoon * mVisEst, 0.70) * 0.78;
            foliageSssAdd += evaluateAaaFoliageCuticleSpec(shadingN, V, Lmoon, mat.roughness, sssMoon * mVisEst) * 0.58;
        }
        // 4. Held torch/lantern backlit translucency & cuticle glint
        if (camera.heldLightPosRadius.w > 0.25) {
            vec3 toH = camera.heldLightPosRadius.xyz - worldPos;
            float d2H = dot(toH, toH);
            float rH = camera.heldLightPosRadius.w;
            if (d2H < rH * rH && d2H > 1e-4) {
                float distH = sqrt(d2H);
                vec3 Lh = toH / distH;
                float winH = max(0.0, 1.0 - (distH / rH) * (distH / rH));
                float attH = (winH * winH) / (0.35 + d2H * 0.20);
                vec3 hCol = camera.heldLightColorPower.rgb * (camera.heldLightColorPower.w * attH);
                foliageSssAdd += evaluateAaaFoliageLightTrans(shadingN, V, Lh, mat.albedo, hCol, 0.65) * 0.68;
                foliageSssAdd += evaluateAaaFoliageCuticleSpec(shadingN, V, Lh, mat.roughness, hCol) * 0.52;
            }
        }
        // 5. Placed torch/block light warm backlit translucency (respects colored light suppression)
        if (blockLightNorm > 0.04) {
            vec3 tDir = normalize(vec3(0.0, 0.45, 0.0) - V * 0.65);
            vec3 tCol = vec3(2.85, 1.58, 0.60) * (pow(blockLightNorm, 1.9) * yellowKeep);
            foliageSssAdd += evaluateAaaFoliageLightTrans(shadingN, V, tDir, mat.albedo, tCol, 0.75) * 0.46;
        }
        // 6. Ray-traced colored dynamic lights (sea lantern + stained glass!)
        foliageSssAdd += min(foliageDynTrans, vec3(8.0));
    }
    vec3 finalRadiance = ((sunLight + moonLight + iblLight + caveFloor + torchLight + witherSpotLight + vklFireBounce + foliageSssAdd + weatherLightningAdd + weatherCoatAdd) * darkDamp + emissive) * vec3(prd.transmittanceTint);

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
    if (prd.bounceIndex == 0u && isEntityPart && prd.transKind == 0u) {
        // Tag primary moving entity hits so RayGen boosts reactiveMask (eliminates DLSS/SVGF entity ghosting)
        prd.transKind = 12u;
    }
    prd.rngSeed       = seed;
    prd.radiance      = toFp16Hdr(sanitizeHdrRadiance(finalRadiance));
}
