#version 460 core
#extension GL_GOOGLE_include_directive : enable
#include "common_math.glsli"

layout(location = 0) in vec2 vUV;
layout(location = 0) out vec4 outColor;

layout(set = 0, binding = 0) uniform sampler2D uInputTex;

layout(push_constant) uniform GradePush {
    int algorithm;
    float paramVal;
    float paramA;
    float paramB;
} uPush;

void main() {
    vec4 c = texture(uInputTex, vUV);
    int algo = uPush.algorithm;
    float val = uPush.paramVal;
    vec3 rgb = c.rgb;
    vec3 result = rgb;

    // 1. Exposure Adjustment (EV stops: rgb * 2^val)
    if (algo == 1) {
        result = rgb * exp2(val);
    }
    // 2. Contrast S-Curve (Smoothstep midpoint adjustment)
    else if (algo == 2) {
        float k = (val <= 0.0) ? 1.5 : val;
        result = pow(rgb, vec3(k)) / (pow(rgb, vec3(k)) + pow(vec3(1.0) - rgb, vec3(k)) + EPSILON);
    }
    // 3. Saturation Adjustment (Luma preserved)
    else if (algo == 3) {
        float luma = rgbToLuma(rgb);
        float sat = (val <= 0.0) ? 1.5 : val;
        result = mix(vec3(luma), rgb, sat);
    }
    // 4. Vibrance (Protects skin tones while boosting low saturation)
    else if (algo == 4) {
        float luma = rgbToLuma(rgb);
        float maxC = max(max(rgb.r, rgb.g), rgb.b);
        float minC = min(min(rgb.r, rgb.g), rgb.b);
        float sat = (maxC - minC) / (maxC + EPSILON);
        float vib = (val <= 0.0) ? 0.5 : val;
        float boost = vib * (1.0 - sat);
        result = mix(vec3(luma), rgb, 1.0 + boost);
    }
    // 5. Color Temperature / White Balance (Kelvin simulation)
    else if (algo == 5) {
        float temp = (val == 0.0) ? 0.2 : val; // +warm, -cool
        vec3 balance = vec3(1.0 + temp, 1.0, 1.0 - temp);
        result = rgb * balance;
    }
    // 6. Tint Adjustment (Green-Magenta balance)
    else if (algo == 6) {
        float tint = (val == 0.0) ? 0.2 : val;
        result = rgb * vec3(1.0, 1.0 - tint, 1.0);
    }
    // 7. Highlights / Shadows Recovery
    else if (algo == 7) {
        float shadowBoost = 0.3;
        float highlightCompress = 0.2;
        float luma = rgbToLuma(rgb);
        float shadowMask = 1.0 - smoothstep(0.0, 0.5, luma);
        float highlightMask = smoothstep(0.5, 1.0, luma);
        result = rgb + rgb * shadowMask * shadowBoost - rgb * highlightMask * highlightCompress;
    }
    // 8. Lift-Gamma-Gain (ASC-CDL standard: out = (in * slope + offset)^power)
    else if (algo == 8) {
        vec3 slope = vec3(1.2, 1.0, 0.9);
        vec3 offset = vec3(0.02, 0.0, -0.02);
        vec3 power = vec3(1.1);
        result = pow(max(vec3(0.0), rgb * slope + offset), power);
    }
    // 9. Split Toning (Shadows cyan / Highlights gold)
    else if (algo == 9) {
        float luma = rgbToLuma(rgb);
        vec3 shadowTint = vec3(0.0, 0.1, 0.2);
        vec3 highlightTint = vec3(0.2, 0.15, 0.0);
        result = mix(rgb + shadowTint, rgb + highlightTint, luma);
    }
    // 10. Channel Mixer (RGB Cross-talk)
    else if (algo == 10) {
        const mat3 mixer = mat3(
            0.9, 0.1, 0.0,
            0.05, 0.9, 0.05,
            0.0, 0.1, 0.9
        );
        result = mixer * rgb;
    }
    // 11. Hue Shift (Rodrigues rotation around (1,1,1)/sqrt(3))
    else if (algo == 11) {
        float angle = (val == 0.0) ? 0.5 : val;
        vec3 k = vec3(0.57735);
        float cosA = cos(angle), sinA = sin(angle);
        result = rgb * cosA + cross(k, rgb) * sinA + k * dot(k, rgb) * (1.0 - cosA);
    }
    // 12. Film Tone Emulation (Technicolor 2-strip)
    else if (algo == 12) {
        vec3 redRecord = vec3(rgb.r, (rgb.g + rgb.b) * 0.5, (rgb.g + rgb.b) * 0.5);
        vec3 cyanRecord = vec3((rgb.g + rgb.b) * 0.5, rgb.g, rgb.b);
        result = redRecord * vec3(1.0, 0.3, 0.3) + cyanRecord * vec3(0.0, 0.8, 0.9);
    }
    // 13. Film Tone Emulation (Technicolor 3-strip)
    else if (algo == 13) {
        vec3 r = rgb.r - (rgb.g + rgb.b) * 0.5 + vec3(0.5);
        vec3 g = rgb.g - (rgb.r + rgb.b) * 0.5 + vec3(0.5);
        vec3 b = rgb.b - (rgb.r + rgb.g) * 0.5 + vec3(0.5);
        result = r * g * b * 2.0;
    }
    // 14. Bleach Bypass Effect (Silver retention look)
    else if (algo == 14) {
        float luma = rgbToLuma(rgb);
        vec3 overlay = mix(2.0 * rgb * vec3(luma), 1.0 - 2.0 * (1.0 - rgb) * (1.0 - vec3(luma)), step(vec3(0.5), rgb));
        result = mix(rgb, overlay, 0.6);
    }
    // 15. Cross Processing Effect
    else if (algo == 15) {
        result.r = rgb.r * 1.2;
        result.g = pow(rgb.g, 1.2);
        result.b = rgb.b * 0.8 + 0.1;
    }
    // 16. Vintage / Sepia Tone
    else if (algo == 16) {
        const mat3 sepiaMat = mat3(
            0.393, 0.349, 0.272,
            0.769, 0.686, 0.534,
            0.189, 0.168, 0.131
        );
        result = sepiaMat * rgb;
    }
    // 17. Monochrome / Channel Selective B&W
    else if (algo == 17) {
        vec3 filterWeights = vec3(0.4, 0.5, 0.1); // Green-weighted B&W
        float mono = dot(rgb, filterWeights);
        result = vec3(mono);
    }
    // 18. Vignette (Natural cos^4 optical roll-off)
    else if (algo == 18) {
        vec2 coord = (vUV - 0.5) * 2.0;
        float dist = dot(coord, coord);
        float vig = 1.0 - smoothstep(0.5, 1.5, dist);
        result = rgb * vig;
    }
    // 19. Chromatic Aberration Simulation
    else if (algo == 19) {
        vec2 dir = (vUV - 0.5);
        float rCol = texture(uInputTex, vUV + dir * 0.01).r;
        float gCol = texture(uInputTex, vUV).g;
        float bCol = texture(uInputTex, vUV - dir * 0.01).b;
        result = vec3(rCol, gCol, bCol);
    }
    // 20. 3D LUT Tetrahedral / Trilinear Emulation
    else if (algo == 20) {
        vec3 lutRgb = floor(rgb * 15.0) / 15.0;
        vec3 grade = pow(lutRgb, vec3(1.1)) * vec3(1.05, 1.0, 0.95);
        result = mix(rgb, grade, 0.8);
    }

    outColor = vec4(saturate(result), c.a);
}
