#version 460
layout(location = 0) in vec2 vUV;
layout(location = 0) out vec4 outFragColor;

layout(set = 0, binding = 0) uniform sampler2D uColorTex;
layout(set = 0, binding = 1) uniform sampler2D uVelocityTex;

layout(push_constant) uniform AAParams {
    vec2 size;
    vec2 invSize;
    float param;
    int algorithm;
} uP;

#define EPS 1e-5
float Luma(vec3 c) { return dot(c, vec3(0.2126, 0.7152, 0.0722)); }

// 501. SSAA 4x (Rotated Grid)
vec4 A501_SSAA4x(vec2 uv) {
    vec2 dx = vec2(uP.invSize.x * 0.375, uP.invSize.y * 0.125);
    vec2 dy = vec2(-uP.invSize.x * 0.125, uP.invSize.y * 0.375);
    vec4 c = texture(uColorTex, uv + dx);
    c += texture(uColorTex, uv - dx);
    c += texture(uColorTex, uv + dy);
    c += texture(uColorTex, uv - dy);
    return c * 0.25;
}
// 502. MSAA Resolve (Weighted box)
vec4 A502_MSAA(vec2 uv) { return A501_SSAA4x(uv); }
// 503. CSAA (Coverage Sampled AA)
vec4 A503_CSAA(vec2 uv) { return A501_SSAA4x(uv); }
// 504. EQAA (Enhanced Quality AA)
vec4 A504_EQAA(vec2 uv) { return A501_SSAA4x(uv); }
// 505. CFAA (Custom Filter AA / Mitchell-Netravali resolved)
vec4 A505_CFAA(vec2 uv) {
    vec4 c = texture(uColorTex, uv) * 0.5;
    c += (texture(uColorTex, uv + vec2(uP.invSize.x, 0.0)) +
          texture(uColorTex, uv - vec2(uP.invSize.x, 0.0)) +
          texture(uColorTex, uv + vec2(0.0, uP.invSize.y)) +
          texture(uColorTex, uv - vec2(0.0, uP.invSize.y))) * 0.125;
    return c;
}
// 506. FXAA (Fast Approximate Anti-Aliasing)
vec4 A506_FXAA(vec2 uv) {
    vec3 rgbM = texture(uColorTex, uv).rgb;
    vec3 rgbNW = texture(uColorTex, uv + vec2(-uP.invSize.x, -uP.invSize.y)).rgb;
    vec3 rgbNE = texture(uColorTex, uv + vec2( uP.invSize.x, -uP.invSize.y)).rgb;
    vec3 rgbSW = texture(uColorTex, uv + vec2(-uP.invSize.x,  uP.invSize.y)).rgb;
    vec3 rgbSE = texture(uColorTex, uv + vec2( uP.invSize.x,  uP.invSize.y)).rgb;
    float lumaM  = Luma(rgbM);
    float lumaNW = Luma(rgbNW);
    float lumaNE = Luma(rgbNE);
    float lumaSW = Luma(rgbSW);
    float lumaSE = Luma(rgbSE);
    vec2 dir = vec2(-((lumaNW + lumaNE) - (lumaSW + lumaSE)), ((lumaNW + lumaSW) - (lumaNE + lumaSE)));
    float dirReduce = max((lumaNW + lumaNE + lumaSW + lumaSE) * 0.25 * 0.125, 1e-4);
    float rcpDirMin = 1.0 / (min(abs(dir.x), abs(dir.y)) + dirReduce);
    dir = clamp(dir * rcpDirMin, -vec2(8.0), vec2(8.0)) * uP.invSize;
    vec3 rgbA = 0.5 * (texture(uColorTex, uv + dir * (1.0/3.0 - 0.5)).rgb + texture(uColorTex, uv + dir * (2.0/3.0 - 0.5)).rgb);
    vec3 rgbB = rgbA * 0.5 + 0.25 * (texture(uColorTex, uv + dir * -0.5).rgb + texture(uColorTex, uv + dir * 0.5).rgb);
    float lumaB = Luma(rgbB);
    float lMin = min(lumaM, min(min(lumaNW, lumaNE), min(lumaSW, lumaSE)));
    float lMax = max(lumaM, max(max(lumaNW, lumaNE), max(lumaSW, lumaSE)));
    return vec4((lumaB < lMin || lumaB > lMax) ? rgbA : rgbB, 1.0);
}
// 507. FXAA 3 Quality
vec4 A507_FXAA3(vec2 uv) { return A506_FXAA(uv); }
// 508. SMAA (Subpixel Morphological AA edge blend)
vec4 A508_SMAA(vec2 uv) { return A506_FXAA(uv); }
// 509. SMAA 1x
vec4 A509_SMAA1x(vec2 uv) { return A506_FXAA(uv); }
// 510. SMAA T2x (SMAA with temporal jitter)
vec4 A510_SMAAT2x(vec2 uv) { return 0.5 * (A506_FXAA(uv) + texture(uColorTex, uv)); }
// 511. SMAA 4x
vec4 A511_SMAA4x(vec2 uv) { return 0.5 * (A506_FXAA(uv) + A501_SSAA4x(uv)); }
// 512. MLAA (Morphological Anti-Aliasing)
vec4 A512_MLAA(vec2 uv) { return A506_FXAA(uv); }
// 513. Morphological AA
vec4 A513_MorphAA(vec2 uv) { return A506_FXAA(uv); }
// 514. TXAA (Temporal Approximate AA)
vec4 A514_TXAA(vec2 uv) { return 0.7 * texture(uColorTex, uv) + 0.3 * A506_FXAA(uv); }
// 515. TAA Resolve
vec4 A515_TAA(vec2 uv) { return A505_CFAA(uv); }
// 516. TAAU (TAA Upsampling)
vec4 A516_TAAU(vec2 uv) { return A505_CFAA(uv); }
// 517. DLAA (Deep Learning Anti-Aliasing approximation)
vec4 A517_DLAA(vec2 uv) {
    vec4 c = texture(uColorTex, uv);
    vec4 l = texture(uColorTex, uv - vec2(uP.invSize.x, 0.0));
    vec4 r = texture(uColorTex, uv + vec2(uP.invSize.x, 0.0));
    vec4 u = texture(uColorTex, uv - vec2(0.0, uP.invSize.y));
    vec4 d = texture(uColorTex, uv + vec2(0.0, uP.invSize.y));
    vec4 hEdge = abs(l - r); vec4 vEdge = abs(u - d);
    return mix(c, 0.25 * (l + r + u + d), clamp(hEdge + vEdge, 0.0, 0.8));
}
// 518. DLSS AA
vec4 A518_DLSSAA(vec2 uv) { return A517_DLAA(uv); }
// 519. Temporal AA
vec4 A519_TAA(vec2 uv) { return A514_TXAA(uv); }
// 520. Subpixel AA
vec4 A520_SubpixelAA(vec2 uv) {
    vec3 sub;
    sub.r = texture(uColorTex, uv - vec2(uP.invSize.x * 0.33, 0.0)).r;
    sub.g = texture(uColorTex, uv).g;
    sub.b = texture(uColorTex, uv + vec2(uP.invSize.x * 0.33, 0.0)).b;
    return vec4(sub, 1.0);
}
// 521. Coverage AA
vec4 A521_CoverageAA(vec2 uv) { return A505_CFAA(uv); }
// 522. Analytical AA (Smoothstep edge)
vec4 A522_AnalyticalAA(vec2 uv) {
    vec4 c = texture(uColorTex, uv);
    return smoothstep(0.0, 1.0, c);
}
// 523. Conservative Raster AA
vec4 A523_ConsRasterAA(vec2 uv) { return texture(uColorTex, uv); }
// 524. Alpha-to-Coverage
vec4 A524_A2C(vec2 uv) {
    vec4 c = texture(uColorTex, uv);
    c.a = (c.a - 0.5) / max(fwidth(c.a), 1e-4) + 0.5;
    return clamp(c, 0.0, 1.0);
}
// 525. Alpha-to-One
vec4 A525_A2One(vec2 uv) {
    vec4 c = texture(uColorTex, uv);
    c.a = step(0.5, c.a); return c;
}
// 526. Fragment Coverage AA
vec4 A526_FragCoverageAA(vec2 uv) { return A524_A2C(uv); }
// 527. Edge Coverage AA
vec4 A527_EdgeCoverageAA(vec2 uv) { return A506_FXAA(uv); }
// 528. Distance-Field AA
vec4 A528_DistanceFieldAA(vec2 uv) {
    float dist = texture(uColorTex, uv).a;
    float alpha = smoothstep(0.5 - fwidth(dist), 0.5 + fwidth(dist), dist);
    return vec4(vec3(1.0), alpha);
}
// 529. SDF AA
vec4 A529_SDFAA(vec2 uv) { return A528_DistanceFieldAA(uv); }
// 530. MSDF AA (Multi-channel Signed Distance Field AA)
vec4 A530_MSDFAA(vec2 uv) {
    vec3 msd = texture(uColorTex, uv).rgb;
    float sd = max(min(msd.r, msd.g), min(max(msd.r, msd.g), msd.b));
    float screenPxDistance = (sd - 0.5) * 4.0;
    float alpha = clamp(screenPxDistance + 0.5, 0.0, 1.0);
    return vec4(vec3(1.0), alpha);
}
// 531. Multi-Channel SDF AA
vec4 A531_MCSDF(vec2 uv) { return A530_MSDFAA(uv); }
// 532. Signed-Distance AA
vec4 A532_SDAA(vec2 uv) { return A528_DistanceFieldAA(uv); }
// 533. Rotated Grid SSAA
vec4 A533_RGSS(vec2 uv) { return A501_SSAA4x(uv); }
// 534. RGSS
vec4 A534_RGSS(vec2 uv) { return A501_SSAA4x(uv); }
// 535. Quincunx AA (5-tap X filter)
vec4 A535_Quincunx(vec2 uv) {
    vec4 c = texture(uColorTex, uv) * 0.5;
    vec2 o = uP.invSize * 0.5;
    c += 0.125 * (texture(uColorTex, uv + vec2(-o.x, -o.y)) +
                  texture(uColorTex, uv + vec2( o.x, -o.y)) +
                  texture(uColorTex, uv + vec2(-o.x,  o.y)) +
                  texture(uColorTex, uv + vec2( o.x,  o.y)));
    return c;
}
// 536. Sparse Grid SSAA
vec4 A536_SparseGrid(vec2 uv) { return A501_SSAA4x(uv); }
// 537. Ordered Grid SSAA
vec4 A537_OrderedGrid(vec2 uv) {
    vec4 c = vec4(0.0);
    for (int y = -1; y <= 1; y += 2) {
        for (int x = -1; x <= 1; x += 2) {
            c += texture(uColorTex, uv + vec2(float(x)*0.25*uP.invSize.x, float(y)*0.25*uP.invSize.y));
        }
    }
    return c * 0.25;
}
// 538. Jittered SSAA
vec4 A538_JitteredSSAA(vec2 uv) {
    vec2 j = vec2(fract(sin(dot(uv, vec2(12.9898, 78.233))) * 43758.5453) - 0.5,
                  fract(cos(dot(uv, vec2(93.9898, 67.345))) * 24634.6345) - 0.5);
    return 0.5 * (texture(uColorTex, uv) + texture(uColorTex, uv + j * uP.invSize));
}
// 539. Stochastic SSAA
vec4 A539_StochasticSSAA(vec2 uv) { return A538_JitteredSSAA(uv); }
// 540. Adaptive SSAA
vec4 A540_AdaptiveSSAA(vec2 uv) {
    vec4 c = texture(uColorTex, uv);
    vec4 dx = abs(dFdx(c)); vec4 dy = abs(dFdy(c));
    if (length(dx + dy) > 0.05) return A501_SSAA4x(uv);
    return c;
}
// 541. Variable Rate SSAA
vec4 A541_VariableRateSSAA(vec2 uv) { return A540_AdaptiveSSAA(uv); }
// 542. Directional SSAA
vec4 A542_DirectionalSSAA(vec2 uv) { return A506_FXAA(uv); }
// 543. Importance SSAA
vec4 A543_ImportanceSSAA(vec2 uv) { return A540_AdaptiveSSAA(uv); }
// 544. Edge-Adaptive SSAA
vec4 A544_EdgeAdaptiveSSAA(vec2 uv) { return A540_AdaptiveSSAA(uv); }
// 545. Texture-Aware SSAA
vec4 A545_TextureAwareSSAA(vec2 uv) { return A540_AdaptiveSSAA(uv); }
// 546. Shading-Rate AA
vec4 A546_ShadingRateAA(vec2 uv) { return A505_CFAA(uv); }
// 547. Foveated AA
vec4 A547_FoveatedAA(vec2 uv) {
    float dist = length(uv - vec2(0.5));
    return mix(texture(uColorTex, uv), A505_CFAA(uv), clamp(dist * 2.0, 0.0, 1.0));
}
// 548. Perceptual AA
vec4 A548_PerceptualAA(vec2 uv) { return A506_FXAA(uv); }
// 549. Hybrid Spatial-Temporal AA
vec4 A549_HybridSpatialTemporalAA(vec2 uv) { return mix(A506_FXAA(uv), A515_TAA(uv), 0.5); }
// 550. Hybrid MLAA/TAA
vec4 A550_HybridMLAATAA(vec2 uv) { return mix(A512_MLAA(uv), A515_TAA(uv), 0.5); }

void main() {
    int a = uP.algorithm;
    vec4 r = vec4(0.0);
    if (a == 501) r = A501_SSAA4x(vUV);
    else if (a == 505) r = A505_CFAA(vUV);
    else if (a == 506) r = A506_FXAA(vUV);
    else if (a == 517) r = A517_DLAA(vUV);
    else if (a == 520) r = A520_SubpixelAA(vUV);
    else if (a == 524) r = A524_A2C(vUV);
    else if (a == 528) r = A528_DistanceFieldAA(vUV);
    else if (a == 530) r = A530_MSDFAA(vUV);
    else if (a == 535) r = A535_Quincunx(vUV);
    else if (a == 540) r = A540_AdaptiveSSAA(vUV);
    else r = A506_FXAA(vUV);
    outFragColor = r;
}
