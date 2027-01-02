// =============================================================================
// JingZero HWRT Module: Nether Portal Cross-Pixel Optical-Flow + Bicubic Shader
// =============================================================================
// Elevates the user's upscaled multi-frame Nether Portal texture
// (Set 0 Binding 29: sampler2DArray netherPortalFrames) far beyond vanilla
// Minecraft's in-place same-pixel .mcmeta crossfade:
//   1. Spatial Cross-Pixel Catmull-Rom Bicubic Filtering (9 optimized hardware
//      bilinear taps = exact 16-texel C1 cubic spline across neighboring pixels)
//   2. Inter-Frame Cross-Pixel Optical-Flow Motion Compensation (real-time 3x3
//      Lucas-Kanade structure tensor between Frame f0 and f1, warping f0 forward
//      and f1 backward so pixels smoothly flow INTO neighboring pixels!)
//   3. 3-Layer Parallax Dimensional Rift Depth + Swirling Arcane HDR Glow +
//      Fresnel Violet-Indigo Iridescence + Heat-Warp Refractive Normal
// =============================================================================

#ifndef JING_HWRT_NETHER_PORTAL_GLSL
#define JING_HWRT_NETHER_PORTAL_GLSL

// Mip-aware 9-tap hardware-accelerated Catmull-Rom bicubic interpolation (MJP / GPU Gems 2):
// eliminates pixel staircase & smoothly interpolates across neighboring texels without mid-range mip-0 aliasing!
vec4 jzSamplePortalCatmullRom(vec2 uv, float layer, float lodLevel) {
    int iLod = clamp(int(floor(lodLevel)), 0, max(0, textureQueryLevels(netherPortalFrames) - 1));
    vec2 texSize = vec2(max(textureSize(netherPortalFrames, iLod).xy, ivec2(1)));
    vec2 invTexSize = 1.0 / texSize;
    float fLod = float(iLod);

    vec2 samplePos = uv * texSize;
    vec2 texPos1 = floor(samplePos - 0.5) + 0.5;
    vec2 f = samplePos - texPos1;

    vec2 w0 = f * (-0.5 + f * (1.0 - 0.5 * f));
    vec2 w1 = 1.0 + f * f * (-2.5 + 1.5 * f);
    vec2 w2 = f * (0.5 + f * (2.0 - 1.5 * f));
    vec2 w3 = f * f * (-0.5 + 0.5 * f);

    vec2 w12 = w1 + w2;
    vec2 offset12 = w2 / max(w12, vec2(1e-5));

    vec2 texPos0 = (texPos1 - 1.0) * invTexSize;
    vec2 texPos3 = (texPos1 + 2.0) * invTexSize;
    vec2 texPos12 = (texPos1 + offset12) * invTexSize;

    vec4 res = vec4(0.0);
    res += textureLod(netherPortalFrames, vec3(texPos0.x, texPos0.y, layer), fLod) * (w0.x * w0.y);
    res += textureLod(netherPortalFrames, vec3(texPos12.x, texPos0.y, layer), fLod) * (w12.x * w0.y);
    res += textureLod(netherPortalFrames, vec3(texPos3.x, texPos0.y, layer), fLod) * (w3.x * w0.y);

    res += textureLod(netherPortalFrames, vec3(texPos0.x, texPos12.y, layer), fLod) * (w0.x * w12.y);
    res += textureLod(netherPortalFrames, vec3(texPos12.x, texPos12.y, layer), fLod) * (w12.x * w12.y);
    res += textureLod(netherPortalFrames, vec3(texPos3.x, texPos12.y, layer), fLod) * (w3.x * w12.y);

    res += textureLod(netherPortalFrames, vec3(texPos0.x, texPos3.y, layer), fLod) * (w0.x * w3.y);
    res += textureLod(netherPortalFrames, vec3(texPos12.x, texPos3.y, layer), fLod) * (w12.x * w3.y);
    res += textureLod(netherPortalFrames, vec3(texPos3.x, texPos3.y, layer), fLod) * (w3.x * w3.y);

    return max(res, vec4(0.0));
}

float jzPortalFrameLumaLod(vec2 uv, float layer, float lodLevel) {
    vec3 c = textureLod(netherPortalFrames, vec3(uv, layer), lodLevel).rgb;
    return dot(c, LUMA_WEIGHTS);
}

// Prefiltered 3x3 Lucas-Kanade Structure-Tensor Cross-Pixel Optical Flow estimator:
// Evaluates on Lanczos4 mip 2 (256x256, naturally Gaussian-prefiltered so derivatives have zero mip-0 aliasing!)
// using a shared 5x5 grid with 21 unique sample sites (42 fast L1-cached fetches vs 54 scattered mip-0 fetches!).
vec2 jzEstimatePortalOpticalFlow(vec2 uv, float f0, float f1) {
    int maxLvl = max(0, textureQueryLevels(netherPortalFrames) - 1);
    float flowLod = float(min(2, maxLvl));
    vec2 flowTexSize = vec2(max(textureSize(netherPortalFrames, int(flowLod)).xy, ivec2(16)));
    vec2 hStep = max(1.5 / flowTexSize, vec2(0.0055));

    // Shared 5x5 stencil cache: only 21 cells needed (corners of 5x5 unused by inner 3x3 central diffs)
    float mAvg[25];
    float dTime[9];
    for (int gy = -2; gy <= 2; ++gy) {
        for (int gx = -2; gx <= 2; ++gx) {
            if (abs(gx) == 2 && abs(gy) == 2) continue;
            vec2 p = uv + vec2(float(gx), float(gy)) * hStep;
            float l0 = jzPortalFrameLumaLod(p, f0, flowLod);
            float l1 = jzPortalFrameLumaLod(p, f1, flowLod);
            int idx5 = (gy + 2) * 5 + (gx + 2);
            mAvg[idx5] = 0.5 * (l0 + l1);
            if (abs(gx) <= 1 && abs(gy) <= 1) {
                dTime[(gy + 1) * 3 + (gx + 1)] = l1 - l0;
            }
        }
    }

    float a11 = 0.0, a12 = 0.0, a22 = 0.0;
    float b1 = 0.0, b2 = 0.0;
    for (int oy = -1; oy <= 1; ++oy) {
        for (int ox = -1; ox <= 1; ++ox) {
            int cx = ox + 2;
            int cy = oy + 2;
            float Ix = (mAvg[cy * 5 + (cx + 1)] - mAvg[cy * 5 + (cx - 1)]) * 0.5;
            float Iy = (mAvg[(cy + 1) * 5 + cx] - mAvg[(cy - 1) * 5 + cx]) * 0.5;
            float It = dTime[(oy + 1) * 3 + (ox + 1)];
            a11 += Ix * Ix;
            a12 += Ix * Iy;
            a22 += Iy * Iy;
            b1 += Ix * It;
            b2 += Iy * It;
        }
    }

    // Tikhonov regularization suppresses noise in flat regions while preserving clean swirl motion
    const float reg = 0.010;
    a11 += reg;
    a22 += reg;
    float det = a11 * a22 - a12 * a12;
    vec2 flowUnits = vec2(0.0);
    if (det > 1e-6) {
        float invDet = 1.0 / det;
        flowUnits = vec2(
            -(a22 * b1 - a12 * b2) * invDet,
            -(-a12 * b1 + a11 * b2) * invDet
        );
    }
    vec2 flowUv = flowUnits * hStep;
    float maxDisp = 0.028; // Clamp smoothly within +/- ~28 texels per frame transition
    float flowLen = length(flowUv);
    if (flowLen > maxDisp) {
        flowUv *= (maxDisp / flowLen);
    }
    return flowUv;
}

// Evaluates bidirectional motion-compensated Catmull-Rom cross-pixel interpolated portal frame
vec4 jzSamplePortalOpticalFlowFrame(vec2 uv, float phaseFrames, ivec3 texDims, float hitDist, bool fullOpticalFlow) {
    float nFrames = float(max(texDims.z, 1));

    float wrapped = mod(phaseFrames, nFrames);
    float f0 = floor(wrapped);
    float f1 = mod(f0 + 1.0, nFrames);
    float fracT = fract(wrapped);
    float smoothFrac = fracT * fracT * (3.0 - 2.0 * fracT);

    if (texDims.x <= 2) {
        // Fallback procedural arcane vortex if external KTX2 was missing
        float s1 = volValueNoise2D(uv * 5.0 + vec2(phaseFrames * 0.25, -phaseFrames * 0.18));
        float s2 = volValueNoise2D(uv * 11.0 - vec2(phaseFrames * 0.35, phaseFrames * 0.28));
        float v = clamp(0.35 + 0.65 * (s1 * 0.6 + s2 * 0.4), 0.0, 1.0);
        return vec4(mix(vec3(0.16, 0.02, 0.34), vec3(0.86, 0.24, 1.00), v), 0.78);
    }

    float distLod = clamp(log2(max(1.0, hitDist * 0.14)), 0.0, 4.0);
    bool useNearBicubic = fullOpticalFlow && (hitDist < 20.0);
    vec2 flow = (fullOpticalFlow && hitDist < 48.0)
    ? jzEstimatePortalOpticalFlow(uv, f0, f1)
    : vec2(0.0);
    vec2 uv0 = uv - flow * smoothFrac;
    vec2 uv1 = uv + flow * (1.0 - smoothFrac);

    vec4 c0 = useNearBicubic
    ? jzSamplePortalCatmullRom(uv0, f0, distLod)
    : textureLod(netherPortalFrames, vec3(uv0, f0), distLod);
    vec4 c1 = useNearBicubic
    ? jzSamplePortalCatmullRom(uv1, f1, distLod)
    : textureLod(netherPortalFrames, vec3(uv1, f1), distLod);

    return mix(c0, c1, smoothFrac);
}

void evaluateNetherPortalShader(
    vec3 worldPos,
    vec3 geomN,
    vec3 T,
    vec3 B,
    vec3 V,
    float hitDist,
    float timeSec,
    bool isFastBounce,
    out vec3 outAlbedo,
    out vec3 outEmissive,
    out vec3 outShadingN,
    out float outAlpha,
    out float outEmissiveMask) {

    ivec3 texDims = textureSize(netherPortalFrames, 0);

    // Seamless continuous world-space UV across multi-block portal apertures (zero block-edge seams!)
    vec2 baseUv = vec2(dot(worldPos, T), -dot(worldPos, B));
    float ndvAbs = max(abs(dot(V, geomN)), 0.28);
    vec2 viewTan = vec2(dot(V, T), -dot(V, B)) / ndvAbs;

    // Gentle fluid curl-wave distortion linking adjacent pixels smoothly in real time
    float wA = sin(baseUv.y * 6.28318 + timeSec * 1.45) * 0.012;
    float wB = cos(baseUv.x * 6.28318 - timeSec * 1.15) * 0.012;
    vec2 curlDrift = vec2(wA, wB);

    // Continuous smooth frame clock (~3.6 frames/sec across the 8 upscaled KTX2 frames, seamless loop)
    float basePhase = timeSec * 3.6;

    // Layer 1 (Front Veil): full 3x3 Lucas-Kanade optical-flow + 9-tap Catmull-Rom bicubic interpolation!
    vec2 uvFront = baseUv + curlDrift + vec2(0.0, -timeSec * 0.045);
    vec4 frontSample = jzSamplePortalOpticalFlowFrame(uvFront, basePhase, texDims, hitDist, !isFastBounce);

    // Layer 2 (Mid Dimensional Rift Parallax): counter-drifting parallax swirl
    vec2 uvMid = baseUv * 1.12 - viewTan * 0.14 - curlDrift * 1.35 + vec2(timeSec * 0.032, timeSec * 0.055);
    vec4 midSample = jzSamplePortalOpticalFlowFrame(uvMid, basePhase + 2.7, texDims, hitDist + 4.0, false);

    // Layer 3 (Deep Abyssal Core): deep 3D rift illusion behind the veil
    vec2 uvDeep = baseUv * 0.78 - viewTan * 0.30 + vec2(-timeSec * 0.022, -timeSec * 0.038);
    vec4 deepSample = isFastBounce ? midSample : jzSamplePortalOpticalFlowFrame(uvDeep, basePhase + 5.3, texDims, hitDist + 8.0, false);

    // Combine front upscaled cross-pixel swirl with deep dimensional rift layers
    vec3 colFront = frontSample.rgb;
    vec3 colMid = midSample.rgb;
    vec3 colDeep = deepSample.rgb;

    float frontEnergy = dot(colFront, LUMA_WEIGHTS);
    float midEnergy = dot(colMid, LUMA_WEIGHTS);
    float deepEnergy = dot(colDeep, LUMA_WEIGHTS);

    vec3 layeredCol = colFront * 0.64 + colMid * 0.24 + colDeep * 0.18;

    // Electric magenta-violet core filaments where overlapping energy peaks align
    float filamentMask = smoothstep(0.18, 0.72, frontEnergy * 0.65 + midEnergy * 0.45);
    vec3 electricFilament = mix(vec3(0.58, 0.10, 1.00), vec3(1.00, 0.42, 0.98), smoothstep(0.45, 0.90, frontEnergy));

    // Grazing Fresnel arcane indigo-violet iridescence
    float fresnel = jzPow4(clamp(1.0 - max(0.0, dot(geomN, V)), 0.0, 1.0));
    vec3 fresnelRim = mix(vec3(0.42, 0.16, 1.00), vec3(0.95, 0.38, 1.00), 0.5 + 0.5 * sin(timeSec * 2.4 + baseUv.y * 5.0));

    // Breathing dimensional pulse
    float pulse = 0.92 + 0.10 * sin(timeSec * 2.8 + (baseUv.x + baseUv.y) * 3.14159);

    outAlbedo = clamp(layeredCol * 1.15, vec3(0.04, 0.01, 0.08), vec3(1.0));
    outEmissive = (layeredCol * 2.35 + electricFilament * (filamentMask * 1.85) + fresnelRim * (fresnel * 1.65)) * pulse;
    outEmissive = clamp(outEmissive, vec3(0.0), vec3(14.0));

    // Subtle heat-warp dimensional normal ripple for shimmering see-through refraction
    float gradX = sin(baseUv.x * 14.0 + timeSec * 2.6) * 0.08 + (frontEnergy - midEnergy) * 0.22;
    float gradY = cos(baseUv.y * 14.0 - timeSec * 2.2) * 0.08 + (midEnergy - deepEnergy) * 0.22;
    outShadingN = normalize(geomN + T * gradX + B * gradY);

    // Rich translucent curtain: glowing filaments denser, darker vortex troughs more transparent
    outAlpha = clamp(mix(0.48, 0.86, clamp(frontSample.a * 0.55 + filamentMask * 0.45 + fresnel * 0.22, 0.0, 1.0)), 0.45, 0.88);
    outEmissiveMask = clamp(0.78 + filamentMask * 0.18, 0.72, 0.96);
}

#endif // JING_HWRT_NETHER_PORTAL_GLSL
