// =============================================================================
// JingZero HWRT Module: Storm-Vortex Electric Enchantment Glint
// =============================================================================
#ifndef JING_HWRT_ENCHANT_GLINT_GLSL
#define JING_HWRT_ENCHANT_GLINT_GLSL

// Smooth 2D value noise & ridged multifractal plasma evaluator for Storm-Vortex Electric Enchantment Glint
float jzGlintHash21(vec2 p) {
    p = fract(p * vec2(234.34, 435.345));
    p += dot(p, p + 34.23);
    return fract(p.x * p.y);
}

float jzGlintNoise(vec2 p) {
    vec2 i = floor(p);
    vec2 f = fract(p);
    vec2 u = f * f * (3.0 - 2.0 * f);
    float a = jzGlintHash21(i);
    float b = jzGlintHash21(i + vec2(1.0, 0.0));
    float c = jzGlintHash21(i + vec2(0.0, 1.0));
    float d = jzGlintHash21(i + vec2(1.0, 1.0));
    return mix(mix(a, b, u.x), mix(c, d, u.x), u.y);
}

float jzGlintRidged(vec2 p, int octaves) {
    float sum = 0.0;
    float amp = 0.56;
    float norm = 0.0;
    mat2 rot = mat2(0.80, -0.60, 0.60, 0.80);
    for (int i = 0; i < 5; i++) {
        if (i >= octaves) break;
        float n = 1.0 - abs(jzGlintNoise(p) * 2.0 - 1.0);
        sum += (n * n) * amp;
        norm += amp;
        p = rot * p * 2.05 + vec2(1.73, 9.21);
        amp *= 0.52;
    }
    return sum / max(norm, 1e-4);
}

void evaluateStormVortexGlint(
    vec2 uv,
    float fresnel,
    vec2 viewShift,
    float timeSec,
    float glintRes,
    vec3 glintColor,
    float glintIntensity,
    out vec3 outEmissive,
    out float outEnergy
) {
    // High-contrast, dramatic dual-scrolling diagonal & spiral arcane energy bands
    // with prismatic spectral shift (deep violet -> electric cyan -> hot silver-white core)
    // and clean dark troughs so the underlying sword/armor pixel texture always shines through!
    vec2 p = uv * 2.4 + viewShift * 0.45;
    float warp = jzGlintNoise(p * 2.2 + vec2(timeSec * 0.45, -timeSec * 0.35)) * 0.85;

    // Primary crisp flowing diagonal arcane ribbon (classic MC sheen elevated to true plasma waves)
    float diagA = fract((p.x * 1.15 + p.y * 0.85) * 1.35 + warp * 0.45 - timeSec * 0.55);
    float bandA = pow(max(0.0, 1.0 - abs(diagA * 2.0 - 1.0)), 6.5);

    // Counter-scrolling steeper secondary shimmer wave
    float diagB = fract((p.x * -0.75 + p.y * 1.45) * 1.80 - warp * 0.38 + timeSec * 0.72);
    float bandB = pow(max(0.0, 1.0 - abs(diagB * 2.0 - 1.0)), 8.5) * 0.85;

    // Fine crackling high-frequency energy veins riding inside the bands
    float ridge = jzGlintRidged(p * 4.5 + vec2(timeSec * 0.8, -timeSec * 1.1), 4);
    float veins = smoothstep(0.62, 0.94, ridge);

    float bandMask = clamp(bandA + bandB, 0.0, 1.0);
    float energy = clamp(bandMask * (0.48 + 0.88 * veins) + pow(clamp(fresnel, 0.0, 1.0), 3.0) * 0.28, 0.0, 1.0);

    // Prismatic iridescent sweep across each ribbon
    float huePhase = fract(diagA + timeSec * 0.18 + p.y * 0.25);
    vec3 prismShift = mix(glintColor * vec3(1.15, 0.55, 1.35), vec3(0.22, 0.88, 1.30), smoothstep(0.2, 0.8, sin(huePhase * 6.28318) * 0.5 + 0.5));
    vec3 coreWhite = mix(prismShift, vec3(1.0, 0.97, 1.0), 0.72) * pow(clamp(bandMask * veins, 0.0, 1.0), 1.6) * 2.1;

    outEmissive = (prismShift * (bandMask * 1.35 + energy * 0.85) + coreWhite) * clamp(glintIntensity, 0.1, 2.0);
    outEnergy = clamp(energy * 0.85, 0.0, 1.0);
}


#endif // JING_HWRT_ENCHANT_GLINT_GLSL
