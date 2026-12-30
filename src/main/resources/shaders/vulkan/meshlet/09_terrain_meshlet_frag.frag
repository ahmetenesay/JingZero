#version 460

// ==============================================================================
// JingZero Mode 2: Best-in-Class Non-Tracing Classic Minecraft Rasterization
// ==============================================================================
// Zero ray tracing — pure hardware meshlet rasterization + screen-space shading:
//   - 8-Tap Rotated Vogel-Disk Hardware PCF Soft Sun/Moon Shadow Map (Set 3)
//   - Screen-Space Derivative Micro-Cavity & Crevice AO + Full 5ch KTX2 PBR
//   - Classic Vibrant Daylight / Cool Sky-Shadow / Warm Candle-Flicker Torchlight
//   - Backlit Foliage Subsurface Translucency & Wet-Weather Rain Puddle Sheen
//   - Height-Attenuated Atmospheric Aerial Perspective + Mie Sun-Haze Glow
//   - Crisp ACES Filmic Tonemap with Classic Minecraft Vibrance Preservation
// ==============================================================================

layout (location = 0) in vec3 inNormal;
layout (location = 1) in vec2 inUv;
layout (location = 2) in vec4 inColor;
layout (location = 3) in vec3 inWorldPos;
layout (location = 4) flat in uvec2 inSliceAndFlags;
layout (location = 5) in vec4 inCurrClipPos;
layout (location = 6) in vec4 inPrevClipPos;
layout (location = 7) in vec2 inBlockSkyLight;

layout (std140, set = 0, binding = 3) uniform Tier3SceneUBO {
    vec4 sunDirIntensity;
    vec4 skyZenithFog;
    vec4 skyHorizonAmbient;
    vec4 camPosTime;
    ivec4 targetedBlockPos;
    vec4 mipAdaptiveParams;
    vec4 dimFlags; // x = 1 if 5ch PBR array ready, y = hizEnabled, z = hizMaxMip, w = prevCamDeltaValid
    mat4 prevViewProj;
    vec4 prevCamDelta; // xyz = deltaCam, w = weatherWindStrength
    mat4 sunShadowViewProj;
    vec4 sunShadowOriginRadius;
    vec4 sunShadowParams; // x = shadowMapValid (>0.5), y = invMapSize, z = softness, w = halfDepth
} scene;

layout (set = 1, binding = 0) uniform sampler2D uBlockAtlas;

layout (set = 2, binding = 0) uniform sampler2DArray BlockTextures;
layout (set = 2, binding = 1) uniform sampler2DArray BlockNormalTextures;
layout (set = 2, binding = 2) uniform sampler2DArray BlockAoTextures;
layout (set = 2, binding = 3) uniform sampler2DArray BlockEdgeTextures;
layout (set = 2, binding = 4) uniform sampler2DArray BlockRHGSBMTextures;

layout (set = 3, binding = 0) uniform sampler2DShadow uSunShadowMap;

layout (location = 0) out vec4 outFragColor;

const float PI = 3.14159265359;
const float GOLDEN_ANGLE = 2.39996322972865332;

float jzSqr(float x) { return x * x; }
float jzPow5(float x) { float x2 = x * x; return x2 * x2 * x; }
float jzSrgbToLinear(float c) { float x = clamp(c, 0.0, 1.0); return x * (x * (x * 0.305306011 + 0.682171111) + 0.012522878); }
vec3 jzSrgbToLinear(vec3 c) { vec3 x = clamp(c, vec3(0.0), vec3(1.0)); return x * (x * (x * 0.305306011 + 0.682171111) + 0.012522878); }
vec3 jzLinearToSrgb(vec3 c) {
    vec3 x = clamp(c, vec3(0.0), vec3(1.0));
    vec3 s1 = sqrt(x); vec3 s2 = sqrt(s1); vec3 s3 = sqrt(s2);
    return clamp(0.662002687 * s1 + 0.684122060 * s2 - 0.323583601 * s3 - 0.022541147 * x, vec3(0.0), vec3(1.0));
}

float ign(vec2 fragCoord) {
    return fract(52.9829189 * fract(0.06711056 * fragCoord.x + 0.00583715 * fragCoord.y));
}

float hash21(vec2 p) {
    p = fract(p * vec2(127.1, 311.7));
    p += dot(p, p + 34.5);
    return fract(p.x * p.y);
}

float smoothNoise2D(vec2 p) {
    vec2 i = floor(p);
    vec2 f = fract(p);
    vec2 u = f * f * (3.0 - 2.0 * f);
    return mix(
        mix(hash21(i), hash21(i + vec2(1.0, 0.0)), u.x),
        mix(hash21(i + vec2(0.0, 1.0)), hash21(i + vec2(1.0, 1.0)), u.x),
        u.y);
}

void main() {
    uint sliceId = inSliceAndFlags.x & 0xFFFFu;
    uint physId = (inSliceAndFlags.x >> 16u) & 0xFFFFu;
    uint pbrFlags = inSliceAndFlags.y;
    bool isDhRaster = ((pbrFlags & 0x40000000u) != 0u);
    bool isFoliage = ((pbrFlags & 16u) != 0u) || ((pbrFlags & 16384u) != 0u);
    bool use5Ch = (scene.dimFlags.x > 0.5) && ((pbrFlags & 1u) != 0u) && (sliceId > 0u);

    float gradScale = exp2(clamp(scene.mipAdaptiveParams.w, -2.0, 0.5)) * 0.7071;
    vec2 dUdx = dFdx(inUv) * gradScale;
    vec2 dUdy = dFdy(inUv) * gradScale;

    vec3 albedo;
    float alpha;
    vec3 geomN = normalize(inNormal);
    vec3 shadingN = geomN;
    float ao = 1.0;
    float edgeHighlight = 0.0;
    float roughness = 0.74;
    float metalness = 0.0;

    if (use5Ch) {
        float diffSlice = float(sliceId);
        float physSlice = ((pbrFlags & 512u) != 0u && physId > 0u) ? float(physId) : diffSlice;
        vec4 diff = textureGrad(BlockTextures, vec3(inUv, diffSlice), dUdx, dUdy);
        albedo = diff.rgb;
        alpha = diff.a;
        float maxC = max(inColor.r, max(inColor.g, inColor.b));
        float minC = min(inColor.r, min(inColor.g, inColor.b));
        if (((pbrFlags & 16u) != 0u && (maxC - minC) > 0.02) || (maxC - minC) > 0.06) {
            vec3 chroma = jzSrgbToLinear(clamp(inColor.rgb / max(maxC, 0.01), vec3(0.0), vec3(1.0)));
            float texMax = max(albedo.r, max(albedo.g, albedo.b));
            float texMin = min(albedo.r, min(albedo.g, albedo.b));
            float texSat = (texMax > 1e-4) ? ((texMax - texMin) / texMax) : 0.0;
            float tintMask = ((pbrFlags & 16u) != 0u) ? (1.0 - smoothstep(0.14, 0.36, texSat)) : 1.0;
            albedo *= mix(vec3(1.0), chroma, tintMask) * mix(0.84, 1.0, sqrt(clamp(maxC, 0.0, 1.0)));
        } else {
            albedo *= mix(0.84, 1.0, sqrt(clamp(maxC, 0.0, 1.0)));
        }

        if ((pbrFlags & 32u) != 0u) {
            vec3 rawN = textureGrad(BlockNormalTextures, vec3(inUv, physSlice), dUdx, dUdy).rgb * 2.0 - 1.0;
            vec3 absN = abs(geomN);
            vec3 T;
            vec3 B;
            if (absN.x > 0.5) {
                T = (geomN.x > 0.0) ? vec3(0.0, 0.0, -1.0) : vec3(0.0, 0.0, 1.0);
                B = vec3(0.0, -1.0, 0.0);
            } else if (absN.z > 0.5) {
                T = (geomN.z > 0.0) ? vec3(1.0, 0.0, 0.0) : vec3(-1.0, 0.0, 0.0);
                B = vec3(0.0, -1.0, 0.0);
            } else {
                T = vec3(1.0, 0.0, 0.0);
                B = (geomN.y > 0.0) ? vec3(0.0, 0.0, 1.0) : vec3(0.0, 0.0, -1.0);
            }
            shadingN = normalize(T * rawN.x + B * rawN.y + geomN * max(0.18, rawN.z));
        }
        if ((pbrFlags & 64u) != 0u) {
            ao = clamp(textureGrad(BlockAoTextures, vec3(inUv, physSlice), dUdx, dUdy).r, 0.25, 1.0);
        }
        if ((pbrFlags & 128u) != 0u) {
            edgeHighlight = clamp(textureGrad(BlockEdgeTextures, vec3(inUv, physSlice), dUdx, dUdy).r - 0.5, -0.35, 0.45);
        }
        if ((pbrFlags & 256u) != 0u) {
            vec3 rhg = textureGrad(BlockRHGSBMTextures, vec3(inUv, physSlice), dUdx, dUdy).rgb;
            roughness = clamp(1.0 - rhg.g, 0.06, 0.96);
            metalness = clamp(rhg.b, 0.0, 1.0);
        }
    } else {
        vec4 texColor = textureGrad(uBlockAtlas, inUv, dUdx, dUdy);
        albedo = jzSrgbToLinear(texColor.rgb * inColor.rgb);
        alpha = texColor.a * inColor.a;
    }

    if (alpha < 0.1) {
        discard;
    }

    // Screen-Space Derivative Micro-Cavity & Crevice Contact AO (sharpens block edges & stone masonry)
    vec3 dNdx = dFdx(shadingN);
    vec3 dNdy = dFdy(shadingN);
    float crease = clamp(length(dNdx) + length(dNdy), 0.0, 0.75);
    float screenCavityAo = clamp(1.0 - crease * 0.22 + edgeHighlight * 0.12, 0.76, 1.08);
    ao = clamp(ao * screenCavityAo, 0.22, 1.08);

    // Classic Rain/Wet-Weather Puddle Sheen on Upward Exposed Surfaces
    float bL = clamp(inBlockSkyLight.x, 0.0, 1.0);
    float sL = isDhRaster ? 1.0 : clamp(inBlockSkyLight.y, 0.0, 1.0);
    float wetFactor = clamp((scene.prevCamDelta.w - 0.55) * 1.6, 0.0, 1.0)
    * smoothstep(0.65, 0.95, geomN.y) * smoothstep(0.75, 0.98, sL);
    if (wetFactor > 0.02) {
        float puddle = smoothstep(0.42, 0.76, smoothNoise2D(inWorldPos.xz * 0.24));
        float wet = wetFactor * (0.35 + 0.65 * puddle);
        albedo *= mix(1.0, 0.78, wet);
        roughness = mix(roughness, 0.10, wet * 0.85);
    }

    vec3 toCam = scene.camPosTime.xyz - inWorldPos;
    float dist = length(toCam);
    vec3 V = toCam / max(dist, 1e-4);
    vec3 rawSun = normalize(scene.sunDirIntensity.xyz);
    float sunInt = max(0.0, scene.sunDirIntensity.w);
    bool isDay = (rawSun.y > 0.02) && (sunInt > 0.01);
    vec3 L = isDay ? rawSun : normalize(-rawSun);
    vec3 H = normalize(V + L);

    float ndl = max(0.0, dot(shadingN, L));
    float ndv = max(0.04, dot(shadingN, V));
    float ndh = max(0.0, dot(shadingN, H));
    float vdh = max(0.0, dot(H, V));

    // 8-Tap Rotated Vogel-Disk Hardware PCF Soft Sun/Moon Shadow Map (Set 3, zero ray tracing!)
    float shadowMapVis = 1.0;
    if (scene.sunShadowParams.x > 0.5) {
        vec3 relShadowPos = (inWorldPos - scene.sunShadowOriginRadius.xyz) + geomN * 0.055;
        vec4 sClip = scene.sunShadowViewProj * vec4(relShadowPos, 1.0);
        if (sClip.w > 1e-5) {
            vec3 sNdc = sClip.xyz / sClip.w;
            vec2 sUv = sNdc.xy * 0.5 + 0.5;
            if (all(greaterThan(sUv, vec2(0.002))) && all(lessThan(sUv, vec2(0.998))) && sNdc.z > 0.0 && sNdc.z < 1.0) {
                float texel = max(scene.sunShadowParams.y, 1.0 / 4096.0);
                float softRad = texel * (1.2 + clamp(scene.sunShadowParams.z, 0.0, 2.0) * 1.15);
                float bias = max(0.00045, 0.0021 * (1.0 - max(0.0, dot(geomN, L))));
                float refZ = clamp(sNdc.z - bias, 0.0, 1.0);
                float rot = ign(gl_FragCoord.xy) * 2.0 * PI;
                float pcf = 0.0;
                for (int i = 0; i < 8; i++) {
                    float r = sqrt((float(i) + 0.5) * 0.125) * softRad;
                    float a = float(i) * GOLDEN_ANGLE + rot;
                    pcf += texture(uSunShadowMap, vec3(sUv + vec2(cos(a), sin(a)) * r, refZ));
                }
                shadowMapVis = pcf * 0.125;
                vec2 edge = min(sUv, 1.0 - sUv);
                float borderFade = smoothstep(0.002, 0.06, min(edge.x, edge.y));
                shadowMapVis = mix(1.0, shadowMapVis, borderFade);
            }
        }
    }

    float horizonSelfShadow = smoothstep(-0.08, 0.22, dot(geomN, L));
    float shadowTerm = horizonSelfShadow * ndl * shadowMapVis;

    // Cook-Torrance GGX Specular + Sky-Horizon Hemisphere Specular Reflection
    vec3 F0 = mix(vec3(0.04), albedo, metalness);
    vec3 F = F0 + (1.0 - F0) * jzPow5(1.0 - vdh);
    float a = roughness * roughness;
    float a2 = max(1e-4, a * a);
    float denom = ndh * ndh * (a2 - 1.0) + 1.0;
    float D = a2 / max(PI * denom * denom, 1e-4);
    float k = jzSqr(roughness + 1.0) * 0.125;
    float G = (ndv / (ndv * (1.0 - k) + k)) * (ndl / (ndl * (1.0 - k) + k));
    vec3 directSpec = (D * G * F) / max(4.0 * ndv * ndl, 0.05);

    // Classic Vibrant Minecraft Sun/Moon Radiance + Cool Atmospheric Shadow Fill
    float sunsetT = smoothstep(0.0, 0.34, rawSun.y);
    vec3 celCol = isDay
    ? mix(vec3(1.22, 0.56, 0.26), vec3(1.24, 1.18, 1.06), sunsetT) * sunInt * 2.35
    : vec3(0.28, 0.38, 0.62) * 0.58;

    // Backlit Subsurface Foliage Translucency (leaves & grass glow warmly when sun shines behind them!)
    vec3 foliageSss = vec3(0.0);
    if (isFoliage && isDay) {
        float backLit = jzPow5(clamp(dot(-V, L) * 0.5 + 0.5, 0.0, 1.0));
        foliageSss = albedo * celCol * (0.28 + 0.55 * backLit) * shadowMapVis * (sL * sL) * 0.42;
    }

    // Hemisphere Sky Ambient + Ground Bounce (shadows stay rich atmospheric blue-slate, never dead grey!)
    vec3 skyZen = scene.skyZenithFog.rgb;
    vec3 skyHor = scene.skyHorizonAmbient.rgb;
    vec3 groundBounce = mix(skyHor * 0.32, vec3(0.24, 0.22, 0.18), isDay ? 0.45 : 0.15);
    vec3 skyAmb = (shadingN.y >= 0.0)
    ? mix(skyHor * 0.58, skyZen * 1.12, shadingN.y)
    : mix(skyHor * 0.52, groundBounce, -shadingN.y);
    float ambFloor = max(0.18, scene.skyHorizonAmbient.w);

    // Smooth Sky-Hemisphere Specular Reflection (wet puddles, metals, glazed blocks shine cleanly!)
    vec3 R = reflect(-V, shadingN);
    vec3 envSky = mix(skyHor * 0.72, skyZen * 1.15, clamp(R.y * 0.5 + 0.5, 0.0, 1.0));
    vec3 fresnelV = F0 + (max(vec3(1.0 - roughness), F0) - F0) * jzPow5(1.0 - ndv);
    vec3 envSpec = envSky * fresnelV * (1.0 - roughness) * (sL * sL) * (0.45 + 0.55 * metalness);

    // Warm Candle-Flicker Torch / Lantern Blackbody Illumination
    float torchFlicker = 0.97 + 0.03 * sin(scene.camPosTime.w * 7.5 + inWorldPos.x * 1.7 + inWorldPos.z * 2.3);
    float bCurve = bL * bL * (0.45 + 0.55 * bL);
    vec3 warmTorch = vec3(2.95, 1.50, 0.50) * bCurve * torchFlicker * ao;

    vec3 kD = (1.0 - F) * (1.0 - metalness);
    vec3 direct = (kD * albedo / PI + directSpec) * celCol * shadowTerm * (sL * sL);
    vec3 indirect = albedo * (skyAmb * ambFloor * ao * (sL * sL) + vec3(0.016) + warmTorch) + envSpec;
    vec3 emissive = ((pbrFlags & 8u) != 0u) ? (albedo * 1.95) : vec3(0.0);

    vec3 color = direct + indirect + foliageSss + emissive;

    // Height-Attenuated Atmospheric Aerial Perspective + Warm Mie Sun-Haze Glow
    float maxDist = max(64.0, scene.mipAdaptiveParams.z);
    float distNorm = dist / maxDist;
    float heightFactor = exp(-max(0.0, inWorldPos.y - 62.0) * 0.004);
    float fogT = clamp((distNorm * distNorm) * max(0.32, scene.skyZenithFog.w * 24.0) * (0.6 + 0.4 * heightFactor), 0.0, 0.92);
    float sunHaze = isDay ? (jzPow5(max(0.0, dot(-V, rawSun))) * 0.45 * sunInt) : 0.0;
    vec3 fogColor = skyHor + mix(vec3(1.1, 0.52, 0.22), vec3(0.95, 0.90, 0.78), sunsetT) * sunHaze;
    color = mix(color, fogColor, fogT);

    // Crisp Crosshair Targeted Block Rim Highlight
    if ((scene.targetedBlockPos.w & 1) != 0) {
        ivec3 hitVoxel = ivec3(floor(inWorldPos - geomN * 0.001));
        if (all(equal(hitVoxel, scene.targetedBlockPos.xyz))) {
            vec3 fracPos = fract(inWorldPos);
            float e = min(min(min(fracPos.x, 1.0 - fracPos.x), min(fracPos.y, 1.0 - fracPos.y)), min(fracPos.z, 1.0 - fracPos.z));
            float rim = 1.0 - smoothstep(0.006, 0.025, e);
            color = color * 1.12 + vec3(0.18, 0.85, 0.96) * rim * 0.38;
        }
    }

    // ACES Filmic Tonemap + Gentle Classic Minecraft Vibrance Lift + IEC sRGB
    color = (color * (2.51 * color + 0.03)) / (color * (2.43 * color + 0.59) + 0.14);
    float luma = dot(color, vec3(0.2126, 0.7152, 0.0722));
    color = mix(vec3(luma), color, 1.08);
    color = jzLinearToSrgb(color);
    outFragColor = vec4(color, alpha);
}
