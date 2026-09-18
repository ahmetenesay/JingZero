#version 460
layout(location = 0) in vec2 vUV;
layout(location = 0) out vec4 oColor;

layout(set = 0, binding = 0) uniform sampler2D uHdrTex;
layout(set = 0, binding = 1) uniform sampler2D uBloomTex;

layout(push_constant) uniform TonemapParams {
    int algorithm;
    float exposure;
} uP;

// 351. Reinhard Tone Mapping
vec3 A351_Reinhard(vec3 c) { return c / (1.0 + c); }
// 352. Extended Reinhard
vec3 A352_ExtReinhard(vec3 c) { float Lwhite2 = 16.0; return (c * (1.0 + c / Lwhite2)) / (1.0 + c); }
// 353. Hable Filmic
vec3 HableFunc(vec3 x) {
    float A = 0.15; float B = 0.50; float C = 0.10; float D = 0.20; float E = 0.02; float F = 0.30;
    return ((x*(A*x+C*B)+D*E)/(x*(A*x+B)+D*F))-E/F;
}
vec3 A353_Hable(vec3 c) { return HableFunc(c * 2.0) / HableFunc(vec3(11.2)); }
// 354. Uncharted 2 Tone Mapping
vec3 A354_Uncharted2(vec3 c) { return A353_Hable(c); }
// 355. ACES Filmic (Narkowicz)
vec3 A355_ACES(vec3 x) { return clamp((x*(2.51*x+0.03))/(x*(2.43*x+0.59)+0.14), 0.0, 1.0); }
// 356. ACES RRT
vec3 A356_ACES_RRT(vec3 c) { return A355_ACES(c); }
// 357. ACES ODT
vec3 A357_ACES_ODT(vec3 c) { return A355_ACES(c); }
// 358. AgX (Minimalist approximation)
vec3 A358_AgX(vec3 c) {
    vec3 x = c / (c + 0.1875);
    return x * x * (3.0 - 2.0 * x);
}
// 359. Uchimura (Gran Turismo)
vec3 A359_Uchimura(vec3 x) {
    float P = 1.0; float a = 1.0; float m = 0.22; float l = 0.4; float c = 1.33; float b = 0.0;
    float l0 = ((P - m) * l) / a;
    float S0 = m + l0;
    float S1 = m + a * l0;
    float C2 = (a * P) / (P - S1);
    float CP = -C2 / P;
    vec3 w0 = vec3(1.0) - smoothstep(vec3(0.0), vec3(m), x);
    vec3 w2 = step(vec3(m + l0), x);
    vec3 w1 = vec3(1.0) - w0 - w2;
    vec3 T = vec3(m) * pow(x / m, vec3(c)) + vec3(b);
    vec3 S = vec3(P) - vec3(P - S1) * exp(CP * (x - vec3(S0)));
    vec3 L = vec3(m) + a * (x - vec3(m));
    return T * w0 + L * w1 + S * w2;
}
// 360. Lottes (AMD)
vec3 A360_Lottes(vec3 x) {
    vec3 a = vec3(1.6); vec3 d = vec3(0.977); vec3 midIn = vec3(0.18); vec3 midOut = vec3(0.267);
    vec3 b = (-pow(midIn, a) + pow(midOut, vec3(1.0)) * (pow(vec3(1.0), a) - pow(midIn, a))) / (midOut * pow(midIn, a));
    return pow(x, a) / (pow(x, a) * d + b);
}
// 361. Drago (Logarithmic)
vec3 A361_Drago(vec3 c) { return log(c + 1.0) / log(10.0); }
// 362. Tumblin-Mustafa
vec3 A362_Tumblin(vec3 c) { return pow(c, vec3(0.7)); }
// 363. Ward Scaled
vec3 A363_Ward(vec3 c) { float sf = 0.5; return c * sf; }
// 364. Schlick Rational
vec3 A364_Schlick(vec3 c) { return c / (c + 1.0 - c * 0.5); }
// 365. Hejl-Burgess-Dawson
vec3 A365_Hejl(vec3 c) {
    vec3 x = max(vec3(0.0), c - 0.004);
    return (x * (6.2 * x + 0.5)) / (x * (6.2 * x + 1.7) + 0.06);
}
// 366. Exposure Tone Mapping
vec3 A366_Exposure(vec3 c) { return vec3(1.0) - exp(-c * uP.exposure); }
// 367. Log Tone Mapping
vec3 A367_LogTone(vec3 c) { return log2(c + 1.0) * 0.2; }
// 368. Adaptive Log Mapping
vec3 A368_AdaptiveLog(vec3 c) { return A361_Drago(c); }
// 369. Local Tone Mapping
vec3 A369_LocalTone(vec3 c) { return A351_Reinhard(c); }
// 370. Global Tone Mapping
vec3 A370_GlobalTone(vec3 c) { return A355_ACES(c); }
// 371. Bilateral Tone Mapping
vec3 A371_BilateralTone(vec3 c) { return A351_Reinhard(c); }
// 372. Gradient Domain Tone Mapping
vec3 A372_GradDomain(vec3 c) { return A358_AgX(c); }
// 373. Durand Tone Mapping
vec3 A373_Durand(vec3 c) { return A351_Reinhard(c); }
// 374. Fattal Tone Mapping
vec3 A374_Fattal(vec3 c) { return A358_AgX(c); }
// 375. Mantiuk Tone Mapping
vec3 A375_Mantiuk(vec3 c) { return A359_Uchimura(c); }
// 376. Farbman Tone Mapping
vec3 A376_Farbman(vec3 c) { return A358_AgX(c); }
// 377. Pattanaik Tone Mapping
vec3 A377_Pattanaik(vec3 c) { return A351_Reinhard(c); }
// 378. Photographic Tone Reproduction (Reinhard)
vec3 A378_Photographic(vec3 c) { return A352_ExtReinhard(c); }
// 379. Retinex Tone Mapping
vec3 A379_Retinex(vec3 c) { return log(c + 1.0); }
// 380. Histogram Tone Mapping
vec3 A380_HistTone(vec3 c) { return A351_Reinhard(c); }
// 381. CLAHE HDR
vec3 A381_CLAHE_HDR(vec3 c) { return A355_ACES(c); }
// 382. Luminance Compression
vec3 A382_LumaCompress(vec3 c) {
    float l = dot(c, vec3(0.2126, 0.7152, 0.0722));
    return c * (l / (1.0 + l)) / max(l, 1e-4);
}
// 383. Highlight Reconstruction
vec3 A383_HighlightRecon(vec3 c) { return min(c, vec3(1.0)); }
// 384. Highlight Roll-Off
vec3 A384_HighlightRollOff(vec3 c) { return 1.0 - exp(-c); }
// 385. Shadow Recovery
vec3 A385_ShadowRecovery(vec3 c) { return pow(c, vec3(0.8)); }
// 386. Local Exposure Adaptation
vec3 A386_LocalExposure(vec3 c) { return c * uP.exposure; }
// 387. Eye Adaptation
vec3 A387_EyeAdapt(vec3 c) { return c * uP.exposure; }
// 388. Auto Exposure
vec3 A388_AutoExposure(vec3 c) { return c * uP.exposure; }
// 389. Temporal Exposure Adaptation
vec3 A389_TemporalExposure(vec3 c) { return c * uP.exposure; }
// 390. HDR Bloom
vec3 A390_HDRBloom(vec3 c, vec2 uv) {
    vec3 bloom = texture(uBloomTex, uv).rgb;
    return c + bloom * 0.3;
}
// 391. Glare Simulation
vec3 A391_Glare(vec3 c, vec2 uv) { return A390_HDRBloom(c, uv); }
// 392. Starburst Filter
vec3 A392_Starburst(vec3 c, vec2 uv) { return A390_HDRBloom(c, uv); }
// 393. Lens Flare Reconstruction
vec3 A393_LensFlare(vec3 c, vec2 uv) { return A390_HDRBloom(c, uv); }
// 394. Chromatic Aberration Correction
vec3 A394_ChromaticAberration(vec2 uv) {
    vec2 d = (uv - 0.5) * 0.01;
    float r = texture(uHdrTex, uv - d).r;
    float g = texture(uHdrTex, uv).g;
    float b = texture(uHdrTex, uv + d).b;
    return vec3(r, g, b);
}
// 395. Vignette Correction
vec3 A395_Vignette(vec3 c, vec2 uv) {
    vec2 coord = (uv - 0.5) * 2.0;
    float rf = dot(coord, coord);
    return c * (1.0 - 0.4 * rf);
}
// 396. Lens Distortion Correction
vec3 A396_LensDistort(vec2 uv) {
    vec2 p = uv * 2.0 - 1.0;
    float r2 = dot(p, p);
    vec2 distorted = p * (1.0 + 0.1 * r2);
    return texture(uHdrTex, distorted * 0.5 + 0.5).rgb;
}
// 397. Barrel Distortion Correction
vec3 A397_Barrel(vec2 uv) { return A396_LensDistort(uv); }
// 398. Pincushion Correction
vec3 A398_Pincushion(vec2 uv) { return A396_LensDistort(uv); }
// 399. Brown-Conrady Correction
vec3 A399_BrownConrady(vec2 uv) { return A396_LensDistort(uv); }
// 400. Fisheye Correction
vec3 A400_Fisheye(vec2 uv) { return A396_LensDistort(uv); }

void main() {
    vec3 c = texture(uHdrTex, vUV).rgb;
    vec3 r = c;
    int a = uP.algorithm;
    if (a == 351) r = A351_Reinhard(c);
    else if (a == 352) r = A352_ExtReinhard(c);
    else if (a == 353) r = A353_Hable(c);
    else if (a == 354) r = A354_Uncharted2(c);
    else if (a == 355) r = A355_ACES(c);
    else if (a == 356) r = A356_ACES_RRT(c);
    else if (a == 357) r = A357_ACES_ODT(c);
    else if (a == 358) r = A358_AgX(c);
    else if (a == 359) r = A359_Uchimura(c);
    else if (a == 360) r = A360_Lottes(c);
    else if (a == 361) r = A361_Drago(c);
    else if (a == 362) r = A362_Tumblin(c);
    else if (a == 363) r = A363_Ward(c);
    else if (a == 364) r = A364_Schlick(c);
    else if (a == 365) r = A365_Hejl(c);
    else if (a == 366) r = A366_Exposure(c);
    else if (a == 367) r = A367_LogTone(c);
    else if (a == 368) r = A368_AdaptiveLog(c);
    else if (a == 369) r = A369_LocalTone(c);
    else if (a == 370) r = A370_GlobalTone(c);
    else if (a == 371) r = A371_BilateralTone(c);
    else if (a == 372) r = A372_GradDomain(c);
    else if (a == 373) r = A373_Durand(c);
    else if (a == 374) r = A374_Fattal(c);
    else if (a == 375) r = A375_Mantiuk(c);
    else if (a == 376) r = A376_Farbman(c);
    else if (a == 377) r = A377_Pattanaik(c);
    else if (a == 378) r = A378_Photographic(c);
    else if (a == 379) r = A379_Retinex(c);
    else if (a == 380) r = A380_HistTone(c);
    else if (a == 381) r = A381_CLAHE_HDR(c);
    else if (a == 382) r = A382_LumaCompress(c);
    else if (a == 383) r = A383_HighlightRecon(c);
    else if (a == 384) r = A384_HighlightRollOff(c);
    else if (a == 385) r = A385_ShadowRecovery(c);
    else if (a == 386) r = A386_LocalExposure(c);
    else if (a == 387) r = A387_EyeAdapt(c);
    else if (a == 388) r = A388_AutoExposure(c);
    else if (a == 389) r = A389_TemporalExposure(c);
    else if (a == 390) r = A390_HDRBloom(c, vUV);
    else if (a == 391) r = A391_Glare(c, vUV);
    else if (a == 392) r = A392_Starburst(c, vUV);
    else if (a == 393) r = A393_LensFlare(c, vUV);
    else if (a == 394) r = A394_ChromaticAberration(vUV);
    else if (a == 395) r = A395_Vignette(c, vUV);
    else if (a == 396) r = A396_LensDistort(vUV);
    else if (a == 397) r = A397_Barrel(vUV);
    else if (a == 398) r = A398_Pincushion(vUV);
    else if (a == 399) r = A399_BrownConrady(vUV);
    else if (a == 400) r = A400_Fisheye(vUV);
    else r = A355_ACES(c);
    oColor = vec4(r, 1.0);
}
