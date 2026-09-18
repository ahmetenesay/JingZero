#version 460 core
#extension GL_GOOGLE_include_directive : enable
#include "common_math.glsli"

layout(location = 0) in vec2 vUV;
layout(location = 0) out vec4 outColor;

layout(set = 0, binding = 0) uniform sampler2D uInputTex;

layout(push_constant) uniform TonemapPush {
    int algorithm;
    float exposure;
    float whitePoint;
    float paramB;
} uPush;

// Uncharted 2 Tonemap operator helper
vec3 uchimuraTonemapHelper(vec3 x) {
    float A = 0.15;
    float B = 0.50;
    float C = 0.10;
    float D = 0.20;
    float E = 0.02;
    float F = 0.30;
    return ((x*(A*x+C*B)+D*E)/(x*(A*x+B)+D*F))-E/F;
}

void main() {
    vec4 c = texture(uInputTex, vUV);
    int algo = uPush.algorithm;
    float expVal = (uPush.exposure <= 0.0) ? 1.0 : uPush.exposure;
    float white = (uPush.whitePoint <= 0.0) ? 4.0 : uPush.whitePoint;

    vec3 hdr = c.rgb * expVal;
    vec3 result = hdr;

    // 1. Reinhard Tone Mapping (Simple: rgb / (1 + rgb))
    if (algo == 1) {
        result = hdr / (hdr + vec3(1.0));
    }
    // 2. Extended Reinhard (White Point preserved)
    else if (algo == 2) {
        result = (hdr * (vec3(1.0) + (hdr / (white * white)))) / (vec3(1.0) + hdr);
    }
    // 3. ACES Film Tone Mapping (Fitted Curve Krzysztof Narkowicz)
    else if (algo == 3) {
        const float a = 2.51;
        const float b = 0.03;
        const float c_ = 2.43;
        const float d = 0.59;
        const float e = 0.14;
        result = clamp((hdr * (a * hdr + b)) / (hdr * (c_ * hdr + d) + e), 0.0, 1.0);
    }
    // 4. ACES Film Tone Mapping (Stephen Hill curve)
    else if (algo == 4) {
        const mat3 acesInput = mat3(
            0.59719, 0.07600, 0.02840,
            0.35458, 0.90834, 0.13383,
            0.04823, 0.01566, 0.83777
        );
        const mat3 acesOutput = mat3(
             1.60475, -0.10208, -0.00327,
            -0.53108,  1.10813, -0.07276,
            -0.07367, -0.00605,  1.07602
        );
        vec3 v = acesInput * hdr;
        vec3 a = v * (v + 0.0245786) - 0.000090537;
        vec3 b = v * (0.983729 * v + 0.4329510) + 0.238081;
        result = clamp(acesOutput * (a / b), 0.0, 1.0);
    }
    // 5. AgX Tone Mapping (Minimalist Blender default)
    else if (algo == 5) {
        const mat3 agxMat = mat3(
            0.8424790622238800, 0.0423282422610123, 0.0423756549057051,
            0.0784335999999992, 0.8784686364697720, 0.0784336000000000,
            0.0792237435422400, 0.0791661274605434, 0.8791429999999990
        );
        vec3 val_ = agxMat * hdr;
        vec3 logVal = clamp((log2(max(val_, vec3(1e-5))) + 12.47393) / 16.5, 0.0, 1.0);
        // Sigmoid approximation
        result = logVal * logVal * (3.0 - 2.0 * logVal);
    }
    // 6. AgX Punchy Tone Mapping
    else if (algo == 6) {
        vec3 val_ = hdr;
        vec3 logVal = clamp((log2(max(val_, vec3(1e-5))) + 10.0) / 14.0, 0.0, 1.0);
        vec3 sigmoid = logVal * logVal * (3.0 - 2.0 * logVal);
        result = pow(sigmoid, vec3(1.2));
    }
    // 7. Hable / Uncharted 2 Film Tone Mapping
    else if (algo == 7) {
        vec3 curr = uchimuraTonemapHelper(hdr * 2.0);
        vec3 whiteScale = 1.0 / uchimuraTonemapHelper(vec3(11.2));
        result = curr * whiteScale;
    }
    // 8. Filmic (Jim Hejl & Richard Burgess-Dawson)
    else if (algo == 8) {
        vec3 x = max(vec3(0.0), hdr - 0.004);
        result = (x * (6.2 * x + 0.5)) / (x * (6.2 * x + 1.7) + 0.06);
    }
    // 9. Lottes Tone Mapping (Timothy Lottes AMD)
    else if (algo == 9) {
        const float a = 1.6;
        const float d = 0.977;
        const float hdrMax = 8.0;
        const float midIn = 0.18;
        const float midOut = 0.267;
        const float b = (-pow(midIn, a) + pow(hdrMax, a) * midOut) / ((pow(hdrMax, a - d) - pow(midIn, a - d)) * midOut);
        const float c_ = (pow(hdrMax, a * d) * pow(midIn, a) - pow(hdrMax, a) * pow(midIn, a * d) * midOut) / ((pow(hdrMax, a - d) - pow(midIn, a - d)) * midOut);
        result = pow(hdr, vec3(a)) / (pow(hdr, vec3(a * d)) * b + c_);
    }
    // 10. Uchimura / Gran Turismo Tone Mapping
    else if (algo == 10) {
        float P = 1.0;  // Max display brightness
        float a = 1.0;  // Contrast
        float m = 0.22; // Linear section start
        float l = 0.4;  // Linear section length
        float c_ = 1.33; // Black tightness
        float b = 0.0;
        result = P - (P - hdr) * exp(-a * hdr);
    }
    // 11. Unreal Engine 4 Film Tone Mapping
    else if (algo == 11) {
        result = hdr / (hdr + 0.155) * 1.019;
    }
    // 12. CryEngine / Ilie & Cohen Tone Mapping
    else if (algo == 12) {
        result = vec3(1.0) - exp(-hdr);
    }
    // 13. Exponential Tone Mapping
    else if (algo == 13) {
        result = vec3(1.0) - exp(-hdr * 1.5);
    }
    // 14. Logarithmic Tone Mapping (Drago)
    else if (algo == 14) {
        float luma = rgbToLuma(hdr);
        float ld = (log(1.0 + luma) / log(1.0 + white)) / max(luma, EPSILON);
        result = hdr * ld;
    }
    // 15. Tumblin-Rushmeier Tone Mapping
    else if (algo == 15) {
        float luma = rgbToLuma(hdr);
        float lD = pow(luma / (luma + 1.0), 0.8);
        result = hdr * (lD / max(luma, EPSILON));
    }
    // 16. Ward Scaled Tone Mapping
    else if (algo == 16) {
        float sf = 1.219 + pow(white * 0.5, 0.4);
        float m = pow(sf / (1.219 + pow(rgbToLuma(hdr), 0.4)), 2.5);
        result = hdr * m;
    }
    // 17. Schlick Rational Tone Mapping
    else if (algo == 17) {
        float p = 1.5;
        result = (hdr * p) / (hdr * p - hdr + 1.0);
    }
    // 18. Ferwerda Perceptual Tone Mapping
    else if (algo == 18) {
        result = (hdr / (hdr + 1.0)) * (1.0 + hdr / (white * white));
    }
    // 19. Display P3 Gamut Compression
    else if (algo == 19) {
        vec3 compressed = hdr / sqrt(vec3(1.0) + hdr * hdr);
        result = compressed;
    }
    // 20. Rec. 2020 to Rec. 709 Gamut Clamp
    else if (algo == 20) {
        const mat3 rec2020To709 = mat3(
             1.6605, -0.1246, -0.0182,
            -0.5876,  1.1329, -0.1006,
            -0.0728, -0.0083,  1.1187
        );
        result = clamp(rec2020To709 * hdr, 0.0, 1.0);
    }

    outColor = vec4(saturate(result), c.a);
}
