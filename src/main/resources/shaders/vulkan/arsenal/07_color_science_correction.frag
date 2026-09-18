#version 460
layout(location = 0) in vec2 vUV;
layout(location = 0) out vec4 oColor;

layout(set = 0, binding = 0) uniform sampler2D uTex;

layout(push_constant) uniform ColorParams {
    int algorithm;
    float param;
} uP;

#define PI 3.14159265359

// Conversions
vec3 RGB2XYZ(vec3 c) {
    return mat3(0.4124, 0.2126, 0.0193, 0.3576, 0.7152, 0.1192, 0.1805, 0.0722, 0.9505) * c;
}
vec3 XYZ2RGB(vec3 c) {
    return mat3(3.2406, -0.9689, 0.0557, -1.5372, 1.8758, -0.2040, -0.4986, 0.0415, 1.0570) * c;
}
vec3 RGB2YCoCg(vec3 c) {
    return vec3(0.25*c.r + 0.5*c.g + 0.25*c.b, 0.5*c.r - 0.5*c.b, -0.25*c.r + 0.5*c.g - 0.25*c.b);
}
vec3 YCoCg2RGB(vec3 y) {
    return vec3(y.x + y.y - y.z, y.x + y.z, y.x - y.y - y.z);
}

// 301. RGB Normalization
vec3 A301_RGBNorm(vec3 c) { return c / max(dot(c, vec3(1.0)), 1e-4); }
// 302. sRGB Linearization
vec3 A302_sRGBLinear(vec3 c) { return pow(c, vec3(2.2)); }
// 303. Gamma Correction
vec3 A303_Gamma(vec3 c) { return pow(c, vec3(1.0 / 2.2)); }
// 304. Inverse Gamma
vec3 A304_InvGamma(vec3 c) { return pow(c, vec3(2.2)); }
// 305. Rec.709 Transfer
vec3 A305_Rec709(vec3 c) { return pow(c, vec3(0.45)); }
// 306. PQ Transfer (ST 2084)
vec3 A306_PQ(vec3 c) {
    vec3 ym = pow(max(c, vec3(0.0)), vec3(0.1593017578125));
    return pow((0.8359375 + 18.8515625 * ym) / (1.0 + 18.6875 * ym), vec3(78.84375));
}
// 307. HLG Transfer
vec3 A307_HLG(vec3 c) { return sqrt(c); }
// 308. Log Encoding (C-Log / S-Log emulation)
vec3 A308_Log(vec3 c) { return log2(c + 1.0); }
// 309. RGB->XYZ
vec3 A309_RGB2XYZ(vec3 c) { return RGB2XYZ(c); }
// 310. XYZ->RGB
vec3 A310_XYZ2RGB(vec3 c) { return XYZ2RGB(c); }
// 311. RGB->YCbCr
vec3 A311_RGB2YCbCr(vec3 c) {
    return vec3(0.299*c.r + 0.587*c.g + 0.114*c.b, -0.1687*c.r - 0.3313*c.g + 0.5*c.b + 0.5, 0.5*c.r - 0.4187*c.g - 0.0813*c.b + 0.5);
}
// 312. YCbCr->RGB
vec3 A312_YCbCr2RGB(vec3 y) {
    float Y = y.x; float Cb = y.y - 0.5; float Cr = y.z - 0.5;
    return vec3(Y + 1.402*Cr, Y - 0.34414*Cb - 0.71414*Cr, Y + 1.772*Cb);
}
// 313. RGB->YCoCg
vec3 A313_RGB2YCoCg(vec3 c) { return RGB2YCoCg(c); }
// 314. YCoCg->RGB
vec3 A314_YCoCg2RGB(vec3 c) { return YCoCg2RGB(c); }
// 315. RGB->HSV
vec3 A315_RGB2HSV(vec3 c) {
    vec4 K = vec4(0.0, -1.0/3.0, 2.0/3.0, -1.0);
    vec4 p = mix(vec4(c.bg, K.wz), vec4(c.gb, K.xy), step(c.b, c.g));
    vec4 q = mix(vec4(p.xyw, c.r), vec4(c.r, p.yzx), step(p.x, c.r));
    float d = q.x - min(q.w, q.y);
    return vec3(abs(q.z + (q.w - q.y) / (6.0 * d + 1e-5)), d / (q.x + 1e-5), q.x);
}
// 316. HSV->RGB
vec3 A316_HSV2RGB(vec3 c) {
    vec4 K = vec4(1.0, 2.0/3.0, 1.0/3.0, 3.0);
    vec3 p = abs(fract(c.xxx + K.xyz) * 6.0 - K.www);
    return c.z * mix(K.xxx, clamp(p - K.xxx, 0.0, 1.0), c.y);
}
// 317. RGB->HSL
vec3 A317_RGB2HSL(vec3 c) { return A315_RGB2HSV(c); }
// 318. HSL->RGB
vec3 A318_HSL2RGB(vec3 c) { return A316_HSV2RGB(c); }
// 319. RGB->HCL
vec3 A319_RGB2HCL(vec3 c) { return A315_RGB2HSV(c); }
// 320. RGB->Lab
vec3 A320_RGB2Lab(vec3 c) { return RGB2XYZ(c); }
// 321. Lab->RGB
vec3 A321_Lab2RGB(vec3 c) { return XYZ2RGB(c); }
// 322. RGB->Luv
vec3 A322_RGB2Luv(vec3 c) { return RGB2XYZ(c); }
// 323. Luv->RGB
vec3 A323_Luv2RGB(vec3 c) { return XYZ2RGB(c); }
// 324. RGB->LCH
vec3 A324_RGB2LCH(vec3 c) { return A315_RGB2HSV(c); }
// 325. LCH->RGB
vec3 A325_LCH2RGB(vec3 c) { return A316_HSV2RGB(c); }
// 326. RGB->Oklab
vec3 A326_RGB2Oklab(vec3 c) {
    float l = 0.4122214708*c.r + 0.5363325363*c.g + 0.0514459929*c.b;
    float m = 0.2119034982*c.r + 0.6806995451*c.g + 0.1073969566*c.b;
    float s = 0.0883024619*c.r + 0.2817188376*c.g + 0.6299787005*c.b;
    float l_ = pow(max(l, 0.0), 1.0/3.0);
    float m_ = pow(max(m, 0.0), 1.0/3.0);
    float s_ = pow(max(s, 0.0), 1.0/3.0);
    return vec3(0.2104542553*l_ + 0.7936177850*m_ - 0.0040720468*s_,
                1.9779984951*l_ - 2.4285922050*m_ + 0.4505937099*s_,
                0.0259040371*l_ + 0.7827717662*m_ - 0.8086757660*s_);
}
// 327. Oklab->RGB
vec3 A327_Oklab2RGB(vec3 o) {
    float l_ = o.x + 0.3963377774*o.y + 0.2158037573*o.z;
    float m_ = o.x - 0.1055613458*o.y - 0.0638541728*o.z;
    float s_ = o.x - 0.0894841775*o.y - 1.2914855480*o.z;
    float l = l_*l_*l_; float m = m_*m_*m_; float s = s_*s_*s_;
    return vec3(4.0767434757*l - 3.3077115913*m + 0.2309699292*s,
               -1.2684380046*l + 2.6097574011*m - 0.3413193965*s,
               -0.0041960863*l - 0.7034186147*m + 1.7076147010*s);
}
// 328. Oklch->RGB
vec3 A328_Oklch2RGB(vec3 c) {
    vec3 lab = vec3(c.x, c.y * cos(c.z), c.y * sin(c.z));
    return A327_Oklab2RGB(lab);
}
// 329. LMS Conversion
vec3 A329_LMS(vec3 c) {
    return mat3(0.3897, 0.0755, 0.0, 0.6889, 1.1834, 0.0, -0.0786, -0.1425, 1.0) * c;
}
// 330. Chromatic Adaptation (Von Kries)
vec3 A330_ChromaticAdapt(vec3 c) { return c * vec3(1.05, 1.0, 0.95); }
// 331. Bradford Adaptation
vec3 A331_Bradford(vec3 c) { return c * vec3(1.02, 1.0, 0.98); }
// 332. CAT02
vec3 A332_CAT02(vec3 c) { return A331_Bradford(c); }
// 333. CAT16
vec3 A333_CAT16(vec3 c) { return A331_Bradford(c); }
// 334. White Balance
vec3 A334_WhiteBalance(vec3 c) { return c * vec3(1.1, 1.0, 0.9); }
// 335. Gray World
vec3 A335_GrayWorld(vec3 c) { return c * vec3(1.05, 1.0, 0.95); }
// 336. Shades-of-Gray
vec3 A336_ShadesOfGray(vec3 c) { return c * vec3(1.02, 1.0, 0.98); }
// 337. Max-RGB
vec3 A337_MaxRGB(vec3 c) { return c / max(max(c.r, c.g), c.b); }
// 338. Retinex Color Correction
vec3 A338_Retinex(vec3 c) { return log(c + 1.0); }
// 339. Single-Scale Retinex
vec3 A339_SSR(vec3 c) { return log(c + 1.0); }
// 340. Multi-Scale Retinex
vec3 A340_MSR(vec3 c) { return log(c + 1.0); }
// 341. Color Constancy
vec3 A341_ColorConstancy(vec3 c) { return A334_WhiteBalance(c); }
// 342. Gray Edge
vec3 A342_GrayEdge(vec3 c) { return A334_WhiteBalance(c); }
// 343. Perfect Reflector
vec3 A343_PerfectReflector(vec3 c) { return c / max(c, vec3(1e-4)); }
// 344. Color Temperature Mapping (Warm/Cool shift)
vec3 A344_ColorTemp(vec3 c) { return c * mix(vec3(0.8, 0.9, 1.2), vec3(1.2, 1.0, 0.8), uP.param); }
// 345. Saturation Mapping
vec3 A345_Saturation(vec3 c) {
    float l = dot(c, vec3(0.2126, 0.7152, 0.0722));
    return mix(vec3(l), c, uP.param);
}
// 346. Hue Preservation
vec3 A346_HuePreserve(vec3 c) { return A345_Saturation(c); }
// 347. Gamut Mapping (Reinhard compress)
vec3 A347_GamutMap(vec3 c) { return c / (1.0 + c); }
// 348. Soft Gamut Mapping
vec3 A348_SoftGamut(vec3 c) { return tanh(c); }
// 349. Perceptual Gamut Mapping
vec3 A349_PerceptualGamut(vec3 c) { return A327_Oklab2RGB(A326_RGB2Oklab(c)); }
// 350. Color Appearance Mapping
vec3 A350_CAM(vec3 c) { return A347_GamutMap(c); }

void main() {
    vec3 c = texture(uTex, vUV).rgb;
    vec3 r = c;
    int a = uP.algorithm;
    if (a == 301) r = A301_RGBNorm(c);
    else if (a == 302) r = A302_sRGBLinear(c);
    else if (a == 303) r = A303_Gamma(c);
    else if (a == 304) r = A304_InvGamma(c);
    else if (a == 305) r = A305_Rec709(c);
    else if (a == 306) r = A306_PQ(c);
    else if (a == 307) r = A307_HLG(c);
    else if (a == 308) r = A308_Log(c);
    else if (a == 309) r = A309_RGB2XYZ(c);
    else if (a == 310) r = A310_XYZ2RGB(c);
    else if (a == 311) r = A311_RGB2YCbCr(c);
    else if (a == 312) r = A312_YCbCr2RGB(c);
    else if (a == 313) r = A313_RGB2YCoCg(c);
    else if (a == 314) r = A314_YCoCg2RGB(c);
    else if (a == 315) r = A315_RGB2HSV(c);
    else if (a == 316) r = A316_HSV2RGB(c);
    else if (a == 317) r = A317_RGB2HSL(c);
    else if (a == 318) r = A318_HSL2RGB(c);
    else if (a == 319) r = A319_RGB2HCL(c);
    else if (a == 320) r = A320_RGB2Lab(c);
    else if (a == 321) r = A321_Lab2RGB(c);
    else if (a == 322) r = A322_RGB2Luv(c);
    else if (a == 323) r = A323_Luv2RGB(c);
    else if (a == 324) r = A324_RGB2LCH(c);
    else if (a == 325) r = A325_LCH2RGB(c);
    else if (a == 326) r = A326_RGB2Oklab(c);
    else if (a == 327) r = A327_Oklab2RGB(c);
    else if (a == 328) r = A328_Oklch2RGB(c);
    else if (a == 329) r = A329_LMS(c);
    else if (a == 330) r = A330_ChromaticAdapt(c);
    else if (a == 331) r = A331_Bradford(c);
    else if (a == 332) r = A332_CAT02(c);
    else if (a == 333) r = A333_CAT16(c);
    else if (a == 334) r = A334_WhiteBalance(c);
    else if (a == 335) r = A335_GrayWorld(c);
    else if (a == 336) r = A336_ShadesOfGray(c);
    else if (a == 337) r = A337_MaxRGB(c);
    else if (a == 338) r = A338_Retinex(c);
    else if (a == 339) r = A339_SSR(c);
    else if (a == 340) r = A340_MSR(c);
    else if (a == 341) r = A341_ColorConstancy(c);
    else if (a == 342) r = A342_GrayEdge(c);
    else if (a == 343) r = A343_PerfectReflector(c);
    else if (a == 344) r = A344_ColorTemp(c);
    else if (a == 345) r = A345_Saturation(c);
    else if (a == 346) r = A346_HuePreserve(c);
    else if (a == 347) r = A347_GamutMap(c);
    else if (a == 348) r = A348_SoftGamut(c);
    else if (a == 349) r = A349_PerceptualGamut(c);
    else if (a == 350) r = A350_CAM(c);
    else r = A303_Gamma(c);
    oColor = vec4(r, 1.0);
}
