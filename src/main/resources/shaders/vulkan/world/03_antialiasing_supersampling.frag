#version 460
#extension GL_GOOGLE_include_directive : enable
#include "common_math.glsli"

layout(location = 0) in vec2 vUV;
layout(location = 0) out vec4 oColor;

layout(set = 0, binding = 0) uniform sampler2D uInputTex;
layout(set = 0, binding = 1) uniform sampler2D uHistoryTex;

layout(push_constant) uniform AAParams {
    vec2 screenSize;
    vec2 invScreenSize;
    int algorithm;
    float subpixelQuality;
} uParams;

// 41. SSAA 4x
vec4 Algo41_SSAA(vec2 uv) {
    vec2 d = uParams.invScreenSize * 0.25;
    vec4 col = texture(uInputTex, uv + vec2(-d.x, -d.y));
    col += texture(uInputTex, uv + vec2( d.x, -d.y));
    col += texture(uInputTex, uv + vec2(-d.x,  d.y));
    col += texture(uInputTex, uv + vec2( d.x,  d.y));
    return col * 0.25;
}

// 42. MSAA Resolve Approximation
vec4 Algo42_MSAA(vec2 uv) {
    vec2 o = uParams.invScreenSize * 0.375;
    return (texture(uInputTex, uv + vec2(-o.x, -o.y)) +
            texture(uInputTex, uv + vec2( o.x, -o.y)) +
            texture(uInputTex, uv + vec2(-o.x,  o.y)) +
            texture(uInputTex, uv + vec2( o.x,  o.y))) * 0.25;
}

// 43. CSAA (Coverage Weighted Resolve)
vec4 Algo43_CSAA(vec2 uv) {
    vec4 center = texture(uInputTex, uv);
    vec4 left = texture(uInputTex, uv - vec2(uParams.invScreenSize.x, 0.0));
    vec4 right = texture(uInputTex, uv + vec2(uParams.invScreenSize.x, 0.0));
    float weight = 0.5 + 0.25 * (length(left.rgb - right.rgb));
    return mix(center, 0.5 * (left + right), clamp(weight, 0.0, 0.5));
}

// 44. EQAA (Enhanced Quality AA)
vec4 Algo44_EQAA(vec2 uv) {
    vec2 d = uParams.invScreenSize * 0.333;
    vec4 c = texture(uInputTex, uv) * 0.4;
    c += texture(uInputTex, uv + vec2(-d.x, 0.0)) * 0.15;
    c += texture(uInputTex, uv + vec2( d.x, 0.0)) * 0.15;
    c += texture(uInputTex, uv + vec2(0.0, -d.y)) * 0.15;
    c += texture(uInputTex, uv + vec2(0.0,  d.y)) * 0.15;
    return c;
}

// 45. FXAA 3.11 Simplified Quality
vec4 Algo45_FXAA(vec2 uv) {
    vec3 rgbM = texture(uInputTex, uv).rgb;
    vec3 rgbNW = texture(uInputTex, uv + vec2(-1.0, -1.0) * uParams.invScreenSize).rgb;
    vec3 rgbNE = texture(uInputTex, uv + vec2( 1.0, -1.0) * uParams.invScreenSize).rgb;
    vec3 rgbSW = texture(uInputTex, uv + vec2(-1.0,  1.0) * uParams.invScreenSize).rgb;
    vec3 rgbSE = texture(uInputTex, uv + vec2( 1.0,  1.0) * uParams.invScreenSize).rgb;

    float lumaM = Luminance(rgbM);
    float lumaNW = Luminance(rgbNW);
    float lumaNE = Luminance(rgbNE);
    float lumaSW = Luminance(rgbSW);
    float lumaSE = Luminance(rgbSE);

    float lumaMin = min(lumaM, min(min(lumaNW, lumaNE), min(lumaSW, lumaSE)));
    float lumaMax = max(lumaM, max(max(lumaNW, lumaNE), max(lumaSW, lumaSE)));
    float range = lumaMax - lumaMin;

    if (range < max(0.05, lumaMax * 0.125)) {
        return vec4(rgbM, 1.0);
    }

    vec2 dir;
    dir.x = -((lumaNW + lumaNE) - (lumaSW + lumaSE));
    dir.y =  ((lumaNW + lumaSW) - (lumaNE + lumaSE));
    float dirReduce = max((lumaNW + lumaNE + lumaSW + lumaSE) * (0.25 * 0.03125), 0.0078125);
    float rcpDirMin = 1.0 / (min(abs(dir.x), abs(dir.y)) + dirReduce);
    dir = min(vec2(8.0), max(vec2(-8.0), dir * rcpDirMin)) * uParams.invScreenSize;

    vec3 rgbA = 0.5 * (texture(uInputTex, uv + dir * (1.0 / 3.0 - 0.5)).rgb +
                       texture(uInputTex, uv + dir * (2.0 / 3.0 - 0.5)).rgb);
    vec3 rgbB = rgbA * 0.5 + 0.25 * (texture(uInputTex, uv + dir * -0.5).rgb +
                                      texture(uInputTex, uv + dir *  0.5).rgb);

    float lumaB = Luminance(rgbB);
    if (lumaB < lumaMin || lumaB > lumaMax) {
        return vec4(rgbA, 1.0);
    }
    return vec4(rgbB, 1.0);
}

// 46. SMAA Edge Blend Weight
vec4 Algo46_SMAA(vec2 uv) {
    vec3 c = texture(uInputTex, uv).rgb;
    vec3 cL = texture(uInputTex, uv - vec2(uParams.invScreenSize.x, 0.0)).rgb;
    vec3 cT = texture(uInputTex, uv - vec2(0.0, uParams.invScreenSize.y)).rgb;
    vec2 delta = vec2(abs(Luminance(c) - Luminance(cL)), abs(Luminance(c) - Luminance(cT)));
    vec2 edges = step(vec2(0.1), delta);
    return mix(vec4(c, 1.0), vec4(0.5 * (cL + cT), 1.0), 0.5 * max(edges.x, edges.y));
}

// 47. MLAA (Morphological Area Discontinuity)
vec4 Algo47_MLAA(vec2 uv) {
    vec4 c = texture(uInputTex, uv);
    vec4 up = texture(uInputTex, uv - vec2(0.0, uParams.invScreenSize.y));
    vec4 down = texture(uInputTex, uv + vec2(0.0, uParams.invScreenSize.y));
    float grad = abs(Luminance(up.rgb) - Luminance(down.rgb));
    return mix(c, 0.5 * (up + down), smoothstep(0.1, 0.3, grad) * 0.5);
}

// 48. TXAA (Temporal + FXAA)
vec4 Algo48_TXAA(vec2 uv) {
    vec4 spatial = Algo45_FXAA(uv);
    vec4 temporal = texture(uHistoryTex, uv);
    return mix(temporal, spatial, 0.2);
}

// 49. TAA Spatial Filter
vec4 Algo49_TAA(vec2 uv) {
    vec4 c = texture(uInputTex, uv);
    vec4 hist = texture(uHistoryTex, uv);
    return mix(hist, c, 0.1);
}

// 50. Morphological AA (Trapezoidal coverage)
vec4 Algo50_MorphologicalAA(vec2 uv) {
    vec4 c = texture(uInputTex, uv);
    vec4 left = texture(uInputTex, uv - vec2(uParams.invScreenSize.x, 0.0));
    vec4 right = texture(uInputTex, uv + vec2(uParams.invScreenSize.x, 0.0));
    float dL = length(c.rgb - left.rgb);
    float dR = length(c.rgb - right.rgb);
    float area = clamp((dL + dR) * 0.5, 0.0, 0.5);
    return mix(c, 0.5 * (left + right), area);
}

// 51. Coverage AA (Analytical Edge Step)
vec4 Algo51_CoverageAA(vec2 uv) {
    vec2 p = uv * uParams.screenSize;
    vec2 f = fract(p);
    float coverage = smoothstep(0.0, 1.0, f.x) * smoothstep(0.0, 1.0, f.y);
    return texture(uInputTex, uv) * coverage;
}

// 52. Subpixel Reconstruction (RGB Stripe LCD)
vec4 Algo52_SubpixelReconstruction(vec2 uv) {
    float dx = uParams.invScreenSize.x * 0.3333;
    float r = texture(uInputTex, uv - vec2(dx, 0.0)).r;
    float g = texture(uInputTex, uv).g;
    float b = texture(uInputTex, uv + vec2(dx, 0.0)).b;
    return vec4(r, g, b, 1.0);
}

// 53. Edge Coverage Reconstruction
vec4 Algo53_EdgeCoverage(vec2 uv) {
    vec4 c = texture(uInputTex, uv);
    vec2 grad = vec2(dFdx(Luminance(c.rgb)), dFdy(Luminance(c.rgb)));
    float edgeDist = length(grad);
    return mix(c, texture(uInputTex, uv - normalize(grad + 1e-5) * uParams.invScreenSize), clamp(edgeDist * 2.0, 0.0, 0.5));
}

// 54. Rotated Grid Super Sampling (RGSS 4-tap)
vec4 Algo54_RGSS(vec2 uv) {
    vec2 d = uParams.invScreenSize;
    vec4 col = texture(uInputTex, uv + vec2( 0.125,  0.375) * d);
    col     += texture(uInputTex, uv + vec2( 0.375, -0.125) * d);
    col     += texture(uInputTex, uv + vec2(-0.125, -0.375) * d);
    col     += texture(uInputTex, uv + vec2(-0.375,  0.125) * d);
    return col * 0.25;
}

// 55. Quincunx Anti-Aliasing (5 taps: center 0.5, 4 corners 0.125)
vec4 Algo55_Quincunx(vec2 uv) {
    vec2 d = uParams.invScreenSize * 0.5;
    vec4 center = texture(uInputTex, uv) * 0.5;
    vec4 corners = (texture(uInputTex, uv + vec2(-d.x, -d.y)) +
                    texture(uInputTex, uv + vec2( d.x, -d.y)) +
                    texture(uInputTex, uv + vec2(-d.x,  d.y)) +
                    texture(uInputTex, uv + vec2( d.x,  d.y))) * 0.125;
    return center + corners;
}

// 56. Sparse Grid Supersampling (8 taps Latin Hypercube)
vec4 Algo56_SparseGrid(vec2 uv) {
    vec2 d = uParams.invScreenSize;
    vec4 col = vec4(0.0);
    for (int i = 0; i < 8; ++i) {
        vec2 offset = Hammersley(uint(i), 8u) - 0.5;
        col += texture(uInputTex, uv + offset * d);
    }
    return col * 0.125;
}

// 57. Ordered Grid Supersampling (4x4)
vec4 Algo57_OrderedGrid(vec2 uv) {
    vec2 d = uParams.invScreenSize * 0.25;
    vec4 col = vec4(0.0);
    for (int y = 0; y < 4; ++y) {
        for (int x = 0; x < 4; ++x) {
            vec2 offset = (vec2(x, y) - 1.5) * d;
            col += texture(uInputTex, uv + offset);
        }
    }
    return col * 0.0625;
}

// 58. Jittered Supersampling
vec4 Algo58_Jittered(vec2 uv) {
    vec2 d = uParams.invScreenSize;
    vec4 col = vec4(0.0);
    for (int i = 0; i < 4; ++i) {
        vec2 jitter = fract(sin(vec2(float(i)*12.9898, float(i)*78.233)) * 43758.5453) - 0.5;
        col += texture(uInputTex, uv + jitter * d);
    }
    return col * 0.25;
}

// 59. Stochastic Supersampling (Poisson Disk 4-tap)
vec4 Algo59_Stochastic(vec2 uv) {
    vec2 d = uParams.invScreenSize;
    vec4 col = texture(uInputTex, uv + vec2(-0.326, -0.406) * d);
    col     += texture(uInputTex, uv + vec2(-0.840, -0.074) * d);
    col     += texture(uInputTex, uv + vec2( 0.699,  0.457) * d);
    col     += texture(uInputTex, uv + vec2( 0.152,  0.842) * d);
    return col * 0.25;
}

// 60. Adaptive Supersampling
vec4 Algo60_Adaptive(vec2 uv) {
    vec2 d = uParams.invScreenSize * 0.5;
    vec4 c0 = texture(uInputTex, uv + vec2(-d.x, -d.y));
    vec4 c1 = texture(uInputTex, uv + vec2( d.x, -d.y));
    vec4 c2 = texture(uInputTex, uv + vec2(-d.x,  d.y));
    vec4 c3 = texture(uInputTex, uv + vec2( d.x,  d.y));
    float variance = length(c0 - c1) + length(c2 - c3);
    if (variance > 0.1) {
        vec4 center = texture(uInputTex, uv);
        return (c0 + c1 + c2 + c3 + center * 4.0) * 0.125;
    }
    return (c0 + c1 + c2 + c3) * 0.25;
}

void main() {
    vec4 col = vec4(0.0);
    switch (uParams.algorithm) {
        case 41: col = Algo41_SSAA(vUV); break;
        case 42: col = Algo42_MSAA(vUV); break;
        case 43: col = Algo43_CSAA(vUV); break;
        case 44: col = Algo44_EQAA(vUV); break;
        case 45: col = Algo45_FXAA(vUV); break;
        case 46: col = Algo46_SMAA(vUV); break;
        case 47: col = Algo47_MLAA(vUV); break;
        case 48: col = Algo48_TXAA(vUV); break;
        case 49: col = Algo49_TAA(vUV); break;
        case 50: col = Algo50_MorphologicalAA(vUV); break;
        case 51: col = Algo51_CoverageAA(vUV); break;
        case 52: col = Algo52_SubpixelReconstruction(vUV); break;
        case 53: col = Algo53_EdgeCoverage(vUV); break;
        case 54: col = Algo54_RGSS(vUV); break;
        case 55: col = Algo55_Quincunx(vUV); break;
        case 56: col = Algo56_SparseGrid(vUV); break;
        case 57: col = Algo57_OrderedGrid(vUV); break;
        case 58: col = Algo58_Jittered(vUV); break;
        case 59: col = Algo59_Stochastic(vUV); break;
        case 60: col = Algo60_Adaptive(vUV); break;
        default: col = Algo45_FXAA(vUV); break;
    }
    oColor = col;
}
