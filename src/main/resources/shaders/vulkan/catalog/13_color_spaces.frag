#version 460 core
#extension GL_GOOGLE_include_directive : enable
#include "common_math.glsli"

layout(location = 0) in vec2 vUV;
layout(location = 0) out vec4 outColor;

layout(set = 0, binding = 0) uniform sampler2D uInputTex;

layout(push_constant) uniform ColorPush {
    int algorithm;
    float paramA;
    float paramB;
    float paramC;
} uPush;

// HSV <-> RGB
vec3 rgb2hsv(vec3 c) {
    vec4 K = vec4(0.0, -1.0 / 3.0, 2.0 / 3.0, -1.0);
    vec4 p = mix(vec4(c.bg, K.wz), vec4(c.gb, K.xy), step(c.b, c.g));
    vec4 q = mix(vec4(p.xyw, c.r), vec4(c.r, p.yzx), step(p.x, c.r));
    float d = q.x - min(q.w, q.y);
    float e = 1.0e-10;
    return vec3(abs(q.z + (q.w - q.y) / (6.0 * d + e)), d / (q.x + e), q.x);
}

vec3 hsv2rgb(vec3 c) {
    vec4 K = vec4(1.0, 2.0 / 3.0, 1.0 / 3.0, 3.0);
    vec3 p = abs(fract(c.xxx + K.xyz) * 6.0 - K.www);
    return c.z * mix(K.xxx, clamp(p - K.xxx, 0.0, 1.0), c.y);
}

// HSL <-> RGB
vec3 rgb2hsl(vec3 c) {
    float minVal = min(min(c.r, c.g), c.b);
    float maxVal = max(max(c.r, c.g), c.b);
    float delta = maxVal - minVal;
    float h = 0.0, s = 0.0, l = (maxVal + minVal) * 0.5;
    if (delta > 1e-5) {
        s = l < 0.5 ? delta / (maxVal + minVal) : delta / (2.0 - maxVal - minVal);
        if (c.r >= maxVal) h = (c.g - c.b) / delta + (c.g < c.b ? 6.0 : 0.0);
        else if (c.g >= maxVal) h = (c.b - c.r) / delta + 2.0;
        else h = (c.r - c.g) / delta + 4.0;
        h /= 6.0;
    }
    return vec3(h, s, l);
}

float hue2rgb(float p, float q, float t) {
    if (t < 0.0) t += 1.0;
    if (t > 1.0) t -= 1.0;
    if (t < 1.0/6.0) return p + (q - p) * 6.0 * t;
    if (t < 1.0/2.0) return q;
    if (t < 2.0/3.0) return p + (q - p) * (2.0/3.0 - t) * 6.0;
    return p;
}

vec3 hsl2rgb(vec3 hsl) {
    if (hsl.y < 1e-5) return vec3(hsl.z);
    float q = hsl.z < 0.5 ? hsl.z * (1.0 + hsl.y) : hsl.z + hsl.y - hsl.z * hsl.y;
    float p = 2.0 * hsl.z - q;
    return vec3(hue2rgb(p, q, hsl.x + 1.0/3.0),
                hue2rgb(p, q, hsl.x),
                hue2rgb(p, q, hsl.x - 1.0/3.0));
}

// Oklab <-> Linear RGB
vec3 linearRgb2Oklab(vec3 c) {
    float l = 0.4122214708 * c.r + 0.5363325363 * c.g + 0.0514459929 * c.b;
    float m = 0.2119034982 * c.r + 0.6806995451 * c.g + 0.1073969566 * c.b;
    float s = 0.0883024619 * c.r + 0.2817188376 * c.g + 0.6299787005 * c.b;
    float l_ = pow(max(0.0, l), 1.0 / 3.0);
    float m_ = pow(max(0.0, m), 1.0 / 3.0);
    float s_ = pow(max(0.0, s), 1.0 / 3.0);
    return vec3(
        0.2104542553 * l_ + 0.7936177850 * m_ - 0.0040720468 * s_,
        1.9779984951 * l_ - 2.4285922050 * m_ + 0.4505937099 * s_,
        0.0259040371 * l_ + 0.7827717662 * m_ - 0.8086757660 * s_
    );
}

vec3 oklab2LinearRgb(vec3 lab) {
    float l_ = lab.x + 0.3963377774 * lab.y + 0.2158037573 * lab.z;
    float m_ = lab.x - 0.1055613458 * lab.y - 0.0638541728 * lab.z;
    float s_ = lab.x - 0.0894841775 * lab.y - 1.2914855480 * lab.z;
    float l = l_ * l_ * l_;
    float m = m_ * m_ * m_;
    float s = s_ * s_ * s_;
    return vec3(
        +4.0767434753 * l - 3.3077115913 * m + 0.2309699292 * s,
        -1.2684380046 * l + 2.6097574011 * m - 0.3413193965 * s,
        -0.0041960863 * l - 0.7034186147 * m + 1.7076147010 * s
    );
}

void main() {
    vec4 c = texture(uInputTex, vUV);
    int algo = uPush.algorithm;
    vec3 rgb = c.rgb;
    vec3 result = rgb;

    // 1. sRGB to Linear RGB
    if (algo == 1) {
        result = mix(rgb / 12.92, pow((rgb + 0.055) / 1.055, vec3(2.4)), step(vec3(0.04045), rgb));
    }
    // 2. Linear RGB to sRGB
    else if (algo == 2) {
        result = mix(rgb * 12.92, 1.055 * pow(rgb, vec3(1.0 / 2.4)) - 0.055, step(vec3(0.0031308), rgb));
    }
    // 3. RGB to HSV
    else if (algo == 3) {
        result = rgb2hsv(rgb);
    }
    // 4. HSV to RGB
    else if (algo == 4) {
        result = hsv2rgb(rgb);
    }
    // 5. RGB to HSL
    else if (algo == 5) {
        result = rgb2hsl(rgb);
    }
    // 6. HSL to RGB
    else if (algo == 6) {
        result = hsl2rgb(rgb);
    }
    // 7. RGB to CIE XYZ (D65)
    else if (algo == 7) {
        const mat3 m = mat3(
            0.4124564, 0.2126729, 0.0193339,
            0.3575761, 0.7151522, 0.1191920,
            0.1804375, 0.0721750, 0.9503041
        );
        result = m * rgb;
    }
    // 8. CIE XYZ to RGB (D65)
    else if (algo == 8) {
        const mat3 invM = mat3(
             3.2404542, -0.9692660,  0.0556434,
            -1.5371385,  1.8760108, -0.2040259,
            -0.4985314,  0.0415560,  1.0572252
        );
        result = invM * rgb;
    }
    // 9. CIE XYZ to CIE Lab
    else if (algo == 9) {
        vec3 white = vec3(0.95047, 1.00000, 1.08883);
        vec3 t = rgb / white;
        vec3 f = mix(pow(t, vec3(1.0/3.0)), 7.787 * t + 16.0/116.0, step(t, vec3(0.008856)));
        result = vec3(116.0 * f.y - 16.0, 500.0 * (f.x - f.y), 200.0 * (f.y - f.z));
    }
    // 10. CIE Lab to CIE XYZ
    else if (algo == 10) {
        float fy = (rgb.x + 16.0) / 116.0;
        float fx = rgb.y / 500.0 + fy;
        float fz = fy - rgb.z / 200.0;
        vec3 f3 = vec3(fx*fx*fx, fy*fy*fy, fz*fz*fz);
        vec3 t = mix(f3, (vec3(fx, fy, fz) - 16.0/116.0) / 7.787, step(f3, vec3(0.008856)));
        result = t * vec3(0.95047, 1.00000, 1.08883);
    }
    // 11. CIE Lab to CIE LCh
    else if (algo == 11) {
        float l = rgb.x;
        float cVal = length(rgb.yz);
        float h = atan(rgb.z, rgb.y);
        if (h < 0.0) h += TWO_PI;
        result = vec3(l, cVal, h * 180.0 / PI);
    }
    // 12. CIE LCh to CIE Lab
    else if (algo == 12) {
        float rad = rgb.z * PI / 180.0;
        result = vec3(rgb.x, rgb.y * cos(rad), rgb.y * sin(rad));
    }
    // 13. Linear RGB to Oklab
    else if (algo == 13) {
        result = linearRgb2Oklab(rgb);
    }
    // 14. Oklab to Linear RGB
    else if (algo == 14) {
        result = oklab2LinearRgb(rgb);
    }
    // 15. Oklab to Oklch
    else if (algo == 15) {
        vec3 lab = linearRgb2Oklab(rgb);
        float cVal = length(lab.yz);
        float h = atan(lab.z, lab.y);
        result = vec3(lab.x, cVal, h);
    }
    // 16. Oklch to Oklab
    else if (algo == 16) {
        vec3 lab = vec3(rgb.x, rgb.y * cos(rgb.z), rgb.y * sin(rgb.z));
        result = oklab2LinearRgb(lab);
    }
    // 17. RGB to YCbCr (BT.601)
    else if (algo == 17) {
        float y = 0.299 * rgb.r + 0.587 * rgb.g + 0.114 * rgb.b;
        float cb = -0.168736 * rgb.r - 0.331264 * rgb.g + 0.5 * rgb.b + 0.5;
        float cr = 0.5 * rgb.r - 0.418688 * rgb.g - 0.081312 * rgb.b + 0.5;
        result = vec3(y, cb, cr);
    }
    // 18. YCbCr to RGB (BT.601)
    else if (algo == 18) {
        float y = rgb.x;
        float cb = rgb.y - 0.5;
        float cr = rgb.z - 0.5;
        result = vec3(
            y + 1.402 * cr,
            y - 0.344136 * cb - 0.714136 * cr,
            y + 1.772 * cb
        );
    }
    // 19. RGB to YCoCg
    else if (algo == 19) {
        float y  =  0.25 * rgb.r + 0.5 * rgb.g + 0.25 * rgb.b;
        float co =  0.50 * rgb.r               - 0.50 * rgb.b + 0.5;
        float cg = -0.25 * rgb.r + 0.5 * rgb.g - 0.25 * rgb.b + 0.5;
        result = vec3(y, co, cg);
    }
    // 20. YCoCg to RGB
    else if (algo == 20) {
        float y = rgb.x;
        float co = rgb.y - 0.5;
        float cg = rgb.z - 0.5;
        result = vec3(
            y + co - cg,
            y + cg,
            y - co - cg
        );
    }

    outColor = vec4(result, c.a);
}
