// =============================================================================
// JingZero HWRT Module: Navier-Stokes Fluid Ripples, Foam, Caustics & Lava
// =============================================================================
#ifndef JING_HWRT_FLUID_WATER_GLSL
#define JING_HWRT_FLUID_WATER_GLSL

// -----------------------------------------------------------------------------
// GPU Navier-Stokes Visual Fluid Sampling + Multi-Octave Waves, Foam & Lava
// -----------------------------------------------------------------------------

vec4 sampleFluidNavierStokes(vec2 worldXZ, out vec2 outGradH) {
    vec2 origin = getFluidDomainOrigin();
    float domSize = getFluidDomainSize();
    vec2 uv = (worldXZ - origin) / domSize + vec2(0.5);
    if (uv.x <= 0.02 || uv.x >= 0.98 || uv.y <= 0.02 || uv.y >= 0.98) {
        outGradH = vec2(0.0);
        return vec4(0.0);
    }
    vec2 edgeMask = smoothstep(0.02, 0.12, uv) * smoothstep(0.02, 0.12, 1.0 - uv);
    float wMask = edgeMask.x * edgeMask.y;
    vec2 texel = vec2(1.0 / 256.0);
    vec4 center = textureLod(fluidSimSampler, uv, 0.0);
    float hL = textureLod(fluidSimSampler, uv - vec2(texel.x, 0.0), 0.0).b;
    float hR = textureLod(fluidSimSampler, uv + vec2(texel.x, 0.0), 0.0).b;
    float hD = textureLod(fluidSimSampler, uv - vec2(0.0, texel.y), 0.0).b;
    float hU = textureLod(fluidSimSampler, uv + vec2(0.0, texel.y), 0.0).b;
    if (any(isnan(center)) || any(isinf(center))) {
        outGradH = vec2(0.0);
        return vec4(0.0);
    }
    outGradH = vec2(hR - hL, hU - hD) * (1.85 * wMask);
    return vec4(center.rg * wMask, center.b * wMask, clamp(center.a * wMask, 0.0, 1.0));
}

// Seamless 4-octave directional capillary waves + GPU Navier-Stokes wake & velocity advection in tangent space
vec3 computeWaterMicroRippleNormalTS(vec3 worldPos, vec3 geomNormal, vec3 T, vec3 B, float hitDist, float timeSec) {
    vec2 gradH;
    vec4 ns = sampleFluidNavierStokes(worldPos.xz, gradH);
    float nsWaveAmp = getLiquidWaveStrength();

    bool seamlessFlow = isDhVolumetricFlowSeamless();
    bool isHorizontalWater = abs(geomNormal.y) >= 0.72;
    // Advect surface UVs smoothly by solved Navier-Stokes horizontal flow field + seamless world-space wind drift
    vec2 farFlowW = seamlessFlow ? (vec2(0.28, -0.14) * (timeSec * 0.22)) : vec2(0.0);
    vec2 totalFlowW = ns.xy * (0.28 * nsWaveAmp) + farFlowW;
    vec2 p;
    if (isHorizontalWater) {
        // World-space XZ coordinates eliminate wave-direction seams across rotated loaded-chunk / DH quads
        p = worldPos.xz - totalFlowW;
    } else {
        vec2 flowWarp = vec2(dot(vec3(totalFlowW.x, 0.0, totalFlowW.y), T), dot(vec3(totalFlowW.x, 0.0, totalFlowW.y), B));
        p = vec2(dot(worldPos, T), dot(worldPos, B)) - flowWarp;
        // Vertical / sloped flowing water advection downward
        p.y -= timeSec * 1.35;
    }

    // Angular frequencies chosen as integer multiples of 2*PI/1200 so tick wrap is C-infinity seamless
    const float w0 = 1.7802358; //  340 * 2pi/1200
    const float w1 = 2.3038346; //  440 * 2pi/1200
    const float w2 = -3.0892328; // -590 * 2pi/1200
    const float w3 = 4.1887902; //  800 * 2pi/1200

    const vec2 d0 = vec2(0.821, 0.571);
    const vec2 d1 = vec2(-0.459, 0.888);
    const vec2 d2 = vec2(0.929, -0.370);
    const vec2 d3 = vec2(-0.682, -0.731);

    float distAtten = seamlessFlow
    ? max(0.32, 1.0 / (1.0 + hitDist * 0.0022))
    : (1.0 / (1.0 + hitDist * 0.016));
    float oct2Atten = 1.0 / (1.0 + hitDist * 0.038);
    float oct3Atten = 1.0 / (1.0 + hitDist * 0.082);

    vec2 grad = vec2(0.0);
    grad += d0 * (0.048 * cos(dot(p, d0) * 2.35 - w0 * timeSec));
    grad += d1 * (0.054 * cos(dot(p, d1) * 4.15 - w1 * timeSec));
    grad += d2 * (0.060 * cos(dot(p, d2) * 7.90 - w2 * timeSec)) * oct2Atten;
    grad += d3 * (0.056 * cos(dot(p, d3) * 14.50 - w3 * timeSec)) * oct3Atten;

    // Seamless low-frequency ocean swells visible smoothly past loaded-chunk borders out to 8,192m DH water
    if (seamlessFlow) {
        vec2 swell = d0 * (0.032 * cos(dot(p, d0) * 0.38 - w0 * 0.45 * timeSec))
        + d1 * (0.028 * cos(dot(p, d1) * 0.61 - w1 * 0.40 * timeSec));
        grad += swell * smoothstep(24.0, 96.0, hitDist);
    }

    // Project wave gradient (world XZ on horizontal water) & Navier-Stokes height gradient into tangent frame (T, B)
    vec2 gradScaled = grad * clamp(nsWaveAmp, 0.15, 2.5);
    vec2 gradTS = isHorizontalWater
    ? vec2(dot(vec3(gradScaled.x, 0.0, gradScaled.y), T), dot(vec3(gradScaled.x, 0.0, gradScaled.y), B))
    : gradScaled;
    vec2 nsGradTS = vec2(dot(vec3(gradH.x, 0.0, gradH.y), T), dot(vec3(gradH.x, 0.0, gradH.y), B));
    grad = gradTS + nsGradTS * (0.65 * nsWaveAmp);

    grad *= distAtten;
    return normalize(vec3(-grad.x, -grad.y, 1.0));
}

float evaluateNavierStokesWaterFoam(vec3 worldPos, vec3 geomNormal, float timeSec) {
    float foamStr = getLiquidFoamStrength();
    if (foamStr <= 0.005) {
        return 0.0;
    }
    vec2 gradH;
    vec4 ns = sampleFluidNavierStokes(worldPos.xz, gradH);
    float steep = clamp(length(gradH) * 2.2, 0.0, 1.0);
    float farCrest = 0.0;
    if (isDhVolumetricFlowSeamless()) {
        float wDist = length(worldPos.xz - getFluidDomainOrigin());
        float farFade = smoothstep(22.0, 38.0, wDist);
        // Organic non-periodic 2-octave noise swells (replaces sin*cos periodic polka-dot grid!)
        vec2 swUv = worldPos.xz * 0.045 - vec2(timeSec * 0.16, -timeSec * 0.11);
        float swellN = volValueNoise2D(swUv) * 0.65
        + volValueNoise2D(swUv * 2.17 + vec2(11.3, 4.7)) * 0.35;
        farCrest = smoothstep(0.68, 0.90, swellN) * farFade * 0.28;
    }
    float crest = smoothstep(0.05, 0.35, ns.a + steep * 0.45 + farCrest);
    float flowSlope = (abs(geomNormal.y) < 0.72) ? 0.55 : 0.0;

    vec2 fp = worldPos.xz * 2.8 - ns.xy * 0.4 + vec2(timeSec * 0.18, -timeSec * 0.14);
    float cellN = volValueNoise2D(fp) * 0.6 + volValueNoise2D(fp * 2.4 + vec2(5.1, 8.7)) * 0.4;
    float bubbly = smoothstep(0.38, 0.76, cellN + crest * 0.35 + flowSlope * 0.35);
    return clamp((crest + flowSlope * 0.65) * bubbly * foamStr * 0.68, 0.0, 0.85);
}

void evaluateNavierStokesLavaSurface(
    vec3 worldPos,
    vec3 baseAlbedo,
    float waveStr,
    float timeSec,
    out vec3 outCrustAlbedo,
    out float outLavaRoughness,
    out vec3 outLavaRadiance) {
    vec2 gradH;
    vec4 ns = sampleFluidNavierStokes(worldPos.xz, gradH);
    vec2 p = worldPos.xz * 1.45 - ns.xy * (0.35 * max(0.25, waveStr)) + vec2(timeSec * 0.06, -timeSec * 0.04);
    float conv0 = volValueNoise2D(p);
    float conv1 = volValueNoise2D(p * 2.35 + vec2(conv0 * 1.4, -timeSec * 0.09));
    float ridge = 1.0 - abs(conv1 * 2.0 - 1.0);
    float heat = clamp(pow(ridge, 1.65) * 0.82 + abs(ns.z) * 0.25 + max(0.0, conv0 - 0.55) * 0.55, 0.0, 1.0);

    // Basaltic cooling crust vs sharp incandescent magma fissures (high contrast, never blown to flat peach!)
    vec3 basaltCrust = clamp(baseAlbedo * 0.14, vec3(0.015, 0.008, 0.005), vec3(0.09, 0.035, 0.018));
    vec3 deepRed = vec3(0.72, 0.07, 0.01);
    vec3 brightAmber = vec3(1.85, 0.48, 0.04);
    vec3 whiteCore = vec3(2.65, 1.35, 0.25);

    vec3 magmaGlow = mix(deepRed, brightAmber, smoothstep(0.32, 0.72, heat));
    magmaGlow = mix(magmaGlow, whiteCore, smoothstep(0.80, 0.99, heat));

    float crackMask = smoothstep(0.42, 0.88, heat);
    outCrustAlbedo = mix(basaltCrust, clamp(baseAlbedo * 0.95, vec3(0.15), vec3(0.85)), crackMask);
    outLavaRoughness = mix(0.88, 0.26, crackMask);
    outLavaRadiance = magmaGlow * (0.14 + 0.86 * crackMask);
}

vec2 waterHash22(vec2 p) {
    vec3 p3 = fract(vec3(p.xyx) * vec3(0.1031, 0.1030, 0.0973));
    p3 += dot(p3, p3.yzx + 33.33);
    return fract((p3.xx + p3.yz) * p3.zy);
}

// Fast Voronoi cell-boundary distance (F2 - F1) producing sharp organic optical caustic ridges
float waterVoronoiRidge(vec2 x, float phase) {
    vec2 n = floor(x);
    vec2 f = fract(x);

    float md1 = 8.0;
    float md2 = 8.0;
    for (int j = -1; j <= 1; j++) {
        for (int i = -1; i <= 1; i++) {
            vec2 g = vec2(float(i), float(j));
            vec2 o = waterHash22(n + g);
            o = 0.5 + 0.42 * sin(phase + 6.2831853 * o);
            vec2 r = g + o - f;
            float d = dot(r, r);
            if (d < md1) {
                md2 = md1;
                md1 = d;
            } else if (d < md2) {
                md2 = d;
            }
        }
    }
    return sqrt(md2) - sqrt(md1);
}

// Sunlit caustic shimmer projected along -sunDir onto submerged surfaces
float evaluateWaterCaustics(vec3 worldPos, vec3 sunDir, float waterDepth, float timeSec) {
    float depthEnv = smoothstep(0.04, 0.42, waterDepth) * exp(-waterDepth * 0.075);
    if (depthEnv <= 0.002) {
        return 0.0;
    }

    vec2 projXZ = worldPos.xz - sunDir.xz * (waterDepth / max(0.28, abs(sunDir.y)));
    float p0 = 1.25663706 * timeSec; //  240 * 2pi/1200
    float p1 = 1.78023581 * timeSec; //  340 * 2pi/1200

    vec2 warp = 0.22 * vec2(sin(projXZ.y * 1.45 + p0), cos(projXZ.x * 1.45 - p1));
    float rA = waterVoronoiRidge(projXZ * 0.85 + warp, p0);
    float rB = waterVoronoiRidge(projXZ * 1.18 - warp * 0.8 + vec2(3.7, 1.9), -p1);

    float filA = exp(-11.0 * rA);
    float filB = exp(-13.0 * rB);
    float caustic = clamp(filA * 0.58 + filB * 0.52 + filA * filB * 0.65, 0.0, 1.0);
    return caustic * depthEnv;
}


#endif // JING_HWRT_FLUID_WATER_GLSL
