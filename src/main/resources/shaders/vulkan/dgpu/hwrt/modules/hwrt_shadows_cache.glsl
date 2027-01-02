// =============================================================================
// JingZero HWRT Module: Celestial Shadow Map PCF, Brick Cache & OpenVKL Samplers
// =============================================================================
#ifndef JING_HWRT_SHADOWS_CACHE_GLSL
#define JING_HWRT_SHADOWS_CACHE_GLSL

// Evaluates Hardware-Rasterized 1K..8K Sun/Moon Shadow Map via native TMU Hardware PCF (0 RT rays!).
// camera.sunShadowParams.x: 0.0 = off, 1.0 = Sun shadow map (day), 2.0 = Moon shadow map (night).
float sampleCelestialShadowMapPcf(
    vec3 worldPos,
    vec3 normalDir,
    float hitDist,
    vec2 blueNoise,
    bool highQualityPcf,
    bool isMoonCaster,
    out bool inShadowBounds) {
    inShadowBounds = false;
    bool modeMatch = isMoonCaster
    ? (camera.sunShadowParams.x > 1.5)
    : (camera.sunShadowParams.x > 0.5 && camera.sunShadowParams.x < 1.5);
    if (!modeMatch) {
        return 1.0;
    }
    // Scale normal offset gently with shadow map resolution (finer bias at 4K/8K, safer bias at 1K)
    float invRes = max(camera.sunShadowParams.y, 1.0 / 8192.0);
    float resScale = clamp(invRes * 2048.0, 0.45, 1.65);
    float nBias = ((highQualityPcf ? 0.085 : 0.14) * resScale) + clamp(hitDist * 0.0012, 0.0, 0.14);
    vec3 relPos = (worldPos + normalDir * nBias) - camera.sunShadowOriginRadius.xyz;
    vec4 sc = camera.sunShadowViewProj * vec4(relPos, 1.0);
    vec2 suv = sc.xy * 0.5 + 0.5;
    float edgeDist = min(min(suv.x, 1.0 - suv.x), min(suv.y, 1.0 - suv.y));
    if (edgeDist <= 0.015 || sc.z <= 0.001 || sc.z >= 0.999) {
        return 1.0;
    }
    inShadowBounds = true;
    float refZ = sc.z - (0.00055 * resScale);
    if (!highQualityPcf) {
        // 1-tap native hardware 2x2 bilinear PCF on TMU (zero RT shadow rays for GI bounces & reflections!)
        return textureLod(sunShadowMapSampler, vec3(suv, refZ), 0.0);
    }
    // 5-tap blue-noise-rotated Vogel disk Hardware PCF (20 hardware depth comparisons -> silky soft penumbras!)
    float sSoft = camera.sunShadowParams.z;
    float radiusTexels = (sSoft < 0.5) ? 0.85 : ((sSoft > 1.5) ? 2.60 : 1.55);
    float filterR = invRes * radiusTexels;
    float rot = blueNoise.x * 6.2831853;
    float cs = cos(rot);
    float sn = sin(rot);
    float acc = textureLod(sunShadowMapSampler, vec3(suv, refZ), 0.0);
    const vec2 pcfDisk[4] = vec2[4](
        vec2(0.54, 0.22),
        vec2(-0.36, 0.66),
        vec2(-0.74, -0.34),
        vec2(0.42, -0.82)
    );
    for (int i = 0; i < 4; i++) {
        vec2 o = pcfDisk[i];
        vec2 ro = vec2(o.x * cs - o.y * sn, o.x * sn + o.y * cs) * filterR;
        acc += textureLod(sunShadowMapSampler, vec3(suv + ro, refZ), 0.0);
    }
    return acc * 0.20;
}

float sampleSunShadowMapPcf(
    vec3 worldPos,
    vec3 normalDir,
    float hitDist,
    vec2 blueNoise,
    bool highQualityPcf,
    out bool inShadowBounds) {
    return sampleCelestialShadowMapPcf(worldPos, normalDir, hitDist, blueNoise, highQualityPcf, false, inShadowBounds);
}

uint computeIrradianceBrickIndex(vec3 worldPos) {
    // 2x2x2m brick grid toroidally wrapped across 32x16x32 around world coordinates
    ivec3 b = ivec3(floor(worldPos * 0.5));
    uvec3 wrapped = uvec3(b.x & 31, b.y & 15, b.z & 31);
    return (wrapped.y << 10u) | (wrapped.z << 5u) | wrapped.x;
}

vec3 queryIrradianceBrickCache(vec3 worldPos) {
    uint idx = computeIrradianceBrickIndex(worldPos);
    vec4 entry = irradianceBricks[idx];
    if (entry.a < 0.25 || any(isnan(entry.rgb)) || any(isinf(entry.rgb))) {
        return vec3(0.0);
    }
    return clamp(entry.rgb, vec3(0.0), vec3(12.0));
}

void depositIrradianceBrickCache(vec3 worldPos, vec3 irr) {
    if (any(isnan(irr)) || any(isinf(irr))) return;
    vec3 clamped = clamp(irr, vec3(0.0), vec3(12.0));
    uint idx = computeIrradianceBrickIndex(worldPos);
    vec4 prev = irradianceBricks[idx];
    if (any(isnan(prev)) || any(isinf(prev)) || prev.a < 0.01) {
        irradianceBricks[idx] = vec4(clamped, 1.0);
    } else {
        float nextW = min(prev.a + 1.0, 24.0);
        float alpha = max(0.08, 1.0 / nextW);
        irradianceBricks[idx] = vec4(mix(prev.rgb, clamped, alpha), nextW);
    }
}

vec4 sampleOpenVklVolumeRGBA(vec3 worldPos) {
    if (!isOpenVklVolumeActive()) return vec4(0.0);
    vec3 rel;
    if (camera.vklVolumeOrigin.w > 0.5) {
        // Anchor strictly to the uploaded 3D volume snapshot's EXACT world origin -> ZERO camera-drag/world-drift!
        rel = (worldPos - camera.vklVolumeOrigin.xyz) / vec3(320.0, 160.0, 320.0);
    } else {
        rel = (worldPos - camera.camPos.xyz) / vec3(320.0, 160.0, 320.0) + vec3(0.5);
    }
    if (any(lessThan(rel, vec3(0.0))) || any(greaterThan(rel, vec3(1.0)))) {
        return vec4(0.0);
    }
    vec4 s = textureLod(openVklVolumeSampler, rel, 0.0);
    return vec4(max(0.0, s.r), max(0.0, s.g), clamp(s.b, 0.04, 0.98), clamp(s.a, -1.0, 1.0));
}

float sampleOpenVklAtmoDensity(vec3 worldPos) {
    return sampleOpenVklVolumeRGBA(worldPos).r;
}

#endif // JING_HWRT_SHADOWS_CACHE_GLSL
