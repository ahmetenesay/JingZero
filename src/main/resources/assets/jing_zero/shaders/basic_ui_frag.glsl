#version 450

#ifndef JZ_ENABLE_POST_AA
#define JZ_ENABLE_POST_AA 1
#endif
#ifndef JZ_ENABLE_HYPER_AA
#define JZ_ENABLE_HYPER_AA 1
#endif
#ifndef JZ_ENABLE_FXAA
#define JZ_ENABLE_FXAA 1
#endif

layout(location = 0) in vec4 fragColor;
layout(location = 1) in vec2 fragUV;

layout(set = 0, binding = 0) uniform sampler2D uTexture;

layout(push_constant) uniform PushConstants {
    mat4 mvp;
    vec4 colorModulator; // For shaderMode==3: r=rcasSharpness, g=vignetteStrength, b=bloomIntensity, a=fxaaEnabled
    int hasTexture;
    int shaderMode; // 0 = Standard, 1 = Sun Celestial + Rays, 2 = Moon Celestial + Halo, 3 = HDR RT Composite
    float timeSec;
    float alphaCutout; // For shaderMode==3: contrast multiplier (default 1.0)
} push;

layout(location = 0) out vec4 outColor;

vec3 safeHdrTex(vec2 uv) {
    vec3 c = texture(uTexture, uv).rgb;
    if (any(isnan(c)) || any(isinf(c))) {
        return vec3(0.0);
    }
    return max(c, vec3(0.0));
}

float hdrPerceptualLuma(vec3 c) {
    float l = dot(c, vec3(0.2126, 0.7152, 0.0722));
    return l / (1.0 + l);
}

// 1-Pass Luma-Guided FXAA OR JZ-HyperAA (RSSAA + SOSAA + NSSAA + VASAA + FOVAA) inside HDR composite buffer
vec3 sampleHdrWithPostAA(vec2 uv, vec2 texel, vec2 uvMin, vec2 uvMax, float aaPostMode) {
    vec3 rgbM = safeHdrTex(uv);
#if JZ_ENABLE_POST_AA == 0
    return rgbM;
#else
    if (aaPostMode < 0.5) {
        return rgbM;
    }

#if JZ_ENABLE_HYPER_AA != 0
    if (aaPostMode >= 1.5) {
        // JZ-HyperAA Screen-Space Stack: FOVAA + SOSAA + RSSAA + NSSAA (Negative Inversion Sampling) + VASAA
        vec2  ndcPos    = uv * 2.0 - 1.0;
        float radNorm   = clamp(length(ndcPos) * 0.70710678, 0.0, 1.0);
        float fovMask   = mix(1.0, 0.45, radNorm * radNorm);

        // SOSAA: Spatial Orthographic axis-aligned cardinal samples
        vec3 rgbN = safeHdrTex(clamp(uv + vec2(0.0, -texel.y), uvMin, uvMax));
        vec3 rgbS = safeHdrTex(clamp(uv + vec2(0.0,  texel.y), uvMin, uvMax));
        vec3 rgbW = safeHdrTex(clamp(uv + vec2(-texel.x, 0.0), uvMin, uvMax));
        vec3 rgbE = safeHdrTex(clamp(uv + vec2( texel.x, 0.0), uvMin, uvMax));

        // RSSAA: Radial Shift Sampling inward & outward from fovea center
        vec2 radDir   = normalize(ndcPos + vec2(1e-4, -1e-4));
        vec2 radStep  = radDir * texel * mix(0.65, 1.05, radNorm);
        vec3 rgbRadIn = safeHdrTex(clamp(uv - radStep, uvMin, uvMax));
        vec3 rgbRadOt = safeHdrTex(clamp(uv + radStep, uvMin, uvMax));

        // NSSAA: Negative Screen-Space Color Inversion Contrast Sampling (catches crisp HDR shimmering seams)
        float invM     = 1.0 - hdrPerceptualLuma(rgbM);
        float invN     = 1.0 - hdrPerceptualLuma(rgbN);
        float invS     = 1.0 - hdrPerceptualLuma(rgbS);
        float invW     = 1.0 - hdrPerceptualLuma(rgbW);
        float invE     = 1.0 - hdrPerceptualLuma(rgbE);
        float invRIn   = 1.0 - hdrPerceptualLuma(rgbRadIn);
        float invROt   = 1.0 - hdrPerceptualLuma(rgbRadOt);

        float gradH = abs(invE - invW);
        float gradV = abs(invS - invN);
        float gradR = abs(invROt - invRIn);
        float nssaaContrast = max(max(gradH, gradV), gradR);
        float dirAniso = abs(gradH - gradV);
        float spikeM = abs(0.25 * (invN + invS + invW + invE) - invM);
        float nssaaEnergy = max(dirAniso, spikeM * 1.15);

        // High threshold & directional anisotropy check so interior 1K KTX2 block textures stay 100% unblurred
        if (nssaaContrast < 0.085 || nssaaEnergy < 0.065) {
            return rgbM;
        }

        // VASAA: Angular tangent weighting — smooth strictly along the edge contour, never across it
        float wHorizLine = exp(-gradH * 9.0);
        float wVertLine  = exp(-gradV * 9.0);
        float wRadLine   = exp(-gradR * 9.0);
        float wNormSum   = max(wHorizLine + wVertLine + wRadLine, 1e-4);

        vec3 sosaaHoriz = 0.5 * (rgbW + rgbE);
        vec3 sosaaVert  = 0.5 * (rgbN + rgbS);
        vec3 rssaaPair  = 0.5 * (rgbRadIn + rgbRadOt);
        vec3 hyperTarget = (sosaaHoriz * wHorizLine + sosaaVert * wVertLine + rssaaPair * wRadLine) / wNormSum;

        // Clamp residual safely into neighbor bounds & scale by FOVAA + NSSAA energy
        vec3 localMin = min(rgbM, min(min(rgbN, rgbS), min(rgbW, rgbE)));
        vec3 localMax = max(rgbM, max(max(rgbN, rgbS), max(rgbW, rgbE)));
        hyperTarget   = clamp(hyperTarget, localMin, localMax);
        float blendW  = clamp((nssaaEnergy - 0.065) * 1.15 * fovMask, 0.0, 0.24);
        return mix(rgbM, hyperTarget, blendW);
    }
#endif

#if JZ_ENABLE_FXAA != 0
    vec3 rgbNW = safeHdrTex(clamp(uv + vec2(-0.75, -0.75) * texel, uvMin, uvMax));
    vec3 rgbNE = safeHdrTex(clamp(uv + vec2( 0.75, -0.75) * texel, uvMin, uvMax));
    vec3 rgbSW = safeHdrTex(clamp(uv + vec2(-0.75,  0.75) * texel, uvMin, uvMax));
    vec3 rgbSE = safeHdrTex(clamp(uv + vec2( 0.75,  0.75) * texel, uvMin, uvMax));

    float lumaNW = hdrPerceptualLuma(rgbNW);
    float lumaNE = hdrPerceptualLuma(rgbNE);
    float lumaSW = hdrPerceptualLuma(rgbSW);
    float lumaSE = hdrPerceptualLuma(rgbSE);
    float lumaM  = hdrPerceptualLuma(rgbM);

    float lumaMin = min(lumaM, min(min(lumaNW, lumaNE), min(lumaSW, lumaSE)));
    float lumaMax = max(lumaM, max(max(lumaNW, lumaNE), max(lumaSW, lumaSE)));
    float lumaRange = lumaMax - lumaMin;
    if (lumaRange < max(0.0312, lumaMax * 0.125)) {
        return rgbM;
    }

    vec2 dir;
    dir.x = -((lumaNW + lumaNE) - (lumaSW + lumaSE));
    dir.y =  ((lumaNW + lumaSW) - (lumaNE + lumaSE));

    float dirReduce = max((lumaNW + lumaNE + lumaSW + lumaSE) * 0.03125, 1.0 / 128.0);
    float rcpDirMin = 1.0 / (min(abs(dir.x), abs(dir.y)) + dirReduce);
    dir = clamp(dir * rcpDirMin, vec2(-6.0), vec2(6.0)) * texel;

    vec3 rgbA = 0.5 * (
        safeHdrTex(clamp(uv + dir * (1.0 / 3.0 - 0.5), uvMin, uvMax)) +
        safeHdrTex(clamp(uv + dir * (2.0 / 3.0 - 0.5), uvMin, uvMax))
    );
    vec3 rgbB = rgbA * 0.5 + 0.25 * (
        safeHdrTex(clamp(uv + dir * -0.5, uvMin, uvMax)) +
        safeHdrTex(clamp(uv + dir *  0.5, uvMin, uvMax))
    );
    float lumaB = hdrPerceptualLuma(rgbB);
    return (lumaB < lumaMin || lumaB > lumaMax) ? rgbA : rgbB;
#else
    return rgbM;
#endif
#endif
}

// Soft highlight shoulder + Stephen Hill fitted ACES AP1 RRT+ODT
vec3 tonemapHdrToAces(vec3 hdr) {
    float hdrLum = dot(hdr, vec3(0.2126, 0.7152, 0.0722));
    if (hdrLum > 1.8) {
        float softLum = 1.8 + (hdrLum - 1.8) / (1.0 + 0.35 * (hdrLum - 1.8));
        hdr *= (softLum / hdrLum);
    }
    const mat3 ACESInputMat = mat3(
        0.59719, 0.07600, 0.02840,
        0.35458, 0.90834, 0.13383,
        0.04823, 0.01566, 0.83777
    );
    const mat3 ACESOutputMat = mat3(
         1.60475, -0.10208, -0.00327,
        -0.53108,  1.10813, -0.07276,
        -0.07367, -0.00605,  1.07602
    );
    vec3 v = ACESInputMat * hdr;
    // Balanced dark-toe constant (0.088 vs 0.16) keeps rich highlights while preserving dark-block surface detail
    return clamp(ACESOutputMat * ((v * (v + 0.036)) / (v * (0.983729 * v + 0.4329510) + 0.088)), 0.0, 1.0);
}

void main() {
    vec4 texColor = vec4(1.0);
    if (push.hasTexture != 0) {
        texColor = texture(uTexture, fragUV);
    }

    if (push.shaderMode == 1) {
        // Pure Procedural Sun: zero dependency on static texture, emit optical solar core, dynamic corona rays & halo
        vec2 p = fragUV - vec2(0.5);
        float dist = length(p);
        float angle = atan(p.y, p.x);

        float coreDisc = 1.0 - smoothstep(0.06, 0.12, dist);

        float rayA = pow(max(0.0, cos(angle * 4.0 + push.timeSec * 0.25)), 6.0);
        float rayB = pow(max(0.0, cos(angle * 8.0 - push.timeSec * 0.15 + 1.1)), 10.0);
        float angularRays = 0.55 + 0.45 * (rayA * 0.65 + rayB * 0.35);

        float edgeFade = smoothstep(0.48, 0.18, dist);
        float corona = exp(-dist * 8.5) * 1.35 * angularRays * edgeFade;
        float innerHalo = exp(-dist * 18.0) * 1.10 * edgeFade;

        vec3 sunGlow = vec3(1.0, 0.88, 0.58) * corona + vec3(1.0, 0.96, 0.85) * innerHalo;
        vec3 sunCore = vec3(1.0, 0.98, 0.92) * coreDisc * 2.5;
        vec3 rgb = (sunCore + sunGlow) * fragColor.rgb * fragColor.a;
        float a = clamp((coreDisc + (corona + innerHalo) * 0.95) * fragColor.a * edgeFade, 0.0, 1.0);
        if (a < 0.002) {
            discard;
        }
        outColor = vec4(rgb, a);
        return;
    }

    if (push.shaderMode == 2) {
        // Moon: Single Full Moon texture with procedural spherical phase shading & smooth shadow terminator
        // Decode moon phase (0-7) from Minecraft's UV atlas grid mapping
        int col = int(clamp(floor(fragUV.x * 4.0), 0.0, 3.0));
        int row = int(clamp(floor(fragUV.y * 2.0), 0.0, 1.0));
        int phase = col + row * 4;

        // Map local quad UV to [0, 1] across the single full moon texture
        vec2 localUV = fract(fragUV * vec2(4.0, 2.0));
        vec4 moonTex = texture(uTexture, localUV);

        // Disc coordinates centered at (0, 0), radius ~0.48
        vec2 p = localUV - vec2(0.5);
        float dist = length(p);
        float normRadius = 0.475;
        vec2 normXY = p / normRadius;
        float r2 = dot(normXY, normXY);

        // Anti-aliased outer circular disc rim
        float discMask = 1.0 - smoothstep(0.97, 1.0, r2);

        // 3D Sphere normal on the moon hemisphere facing camera
        float nz = sqrt(max(0.0, 1.0 - r2));
        vec3 moonNormal = vec3(normXY, nz);

        // Celestial light direction vector based on lunar phase (0: Full, 2: Last Quarter, 4: New, 6: First Quarter)
        // Phase angle rotates from 0 to 2*PI across the 8 phases
        float phaseAngle = (float(phase) / 8.0) * 6.28318530718;
        vec3 lightDir = vec3(-sin(phaseAngle), 0.0, cos(phaseAngle));

        // Diffuse illumination & soft terminator penumbra transition
        float diffuse = dot(moonNormal, lightDir);
        float terminator = smoothstep(-0.08, 0.08, diffuse);

        // Phase overrides: Full moon is completely lit, New moon is dark
        if (phase == 0) {
            terminator = 1.0;
        } else if (phase == 4) {
            terminator = 0.0;
        }

        // Ashen glow / Earthshine on the unlit lunar hemisphere
        vec3 earthshine = moonTex.rgb * vec3(0.035, 0.045, 0.065);
        vec3 litMoon = moonTex.rgb * 1.35;
        vec3 moonColor = mix(earthshine, litMoon, terminator);

        // Dynamic lunar aureole & silver rays around lit perimeter
        float angle = atan(p.y, p.x);
        float rayPattern = 0.75 + 0.25 * pow(max(0.0, cos(angle * 4.0 - push.timeSec * 0.10)), 8.0);
        float aureoleFade = exp(-max(0.0, dist - 0.40) * 14.0) * rayPattern * terminator;
        vec3 silverAureole = vec3(0.70, 0.82, 1.0) * aureoleFade * 0.65;

        // Quad edge fade to eliminate square boundary box
        float quadFade = smoothstep(0.495, 0.44, dist);

        // Transparency: lit side has full opacity, shadow side has subtle translucent earthshine
        float moonAlpha = mix(0.05, 1.0, terminator) * discMask;
        float totalAlpha = clamp((moonAlpha + aureoleFade * 0.5) * quadFade * fragColor.a, 0.0, 1.0);

        if (totalAlpha < 0.002) {
            discard;
        }

        vec3 finalRgb = (moonColor * discMask + silverAureole) * quadFade * fragColor.rgb * fragColor.a;
        outColor = vec4(finalRgb, totalAlpha);
        return;
    }

    if (push.shaderMode == 3) {
        // HDR Ray-Traced & Denoised Radiance -> Optional Luma FXAA + Bloom Veil + ACES AP1 + RCAS Sharpening + Contrast/Vignette + IEC sRGB
        vec2 texSize = vec2(max(textureSize(uTexture, 0), ivec2(1)));
        vec2 texel   = 1.0 / texSize;
        vec2 uvMin   = texel * 0.5;
        vec2 uvMax   = 1.0 - uvMin;
        vec2 safeUv  = clamp(fragUV, uvMin, uvMax);

        vec3 rawHdr = sampleHdrWithPostAA(safeUv, texel, uvMin, uvMax, push.colorModulator.a);

        // Configurable HDR Optical Bloom + 4-Arm Diffraction Starburst Glare on intense metallic/specular/solar peaks
        float bloomScale = clamp(push.colorModulator.b, 0.0, 2.0);
        vec3 hdr = rawHdr;
        if (bloomScale > 0.001) {
            vec2 d1 = texel * vec2( 2.2,  1.2);
            vec2 d2 = texel * vec2(-1.2,  2.2);
            vec3 tapA = safeHdrTex(clamp(safeUv + d1, uvMin, uvMax));
            vec3 tapB = safeHdrTex(clamp(safeUv - d1, uvMin, uvMax));
            vec3 tapC = safeHdrTex(clamp(safeUv + d2, uvMin, uvMax));
            vec3 tapD = safeHdrTex(clamp(safeUv - d2, uvMin, uvMax));
            vec3 avgHalo = 0.25 * (tapA + tapB + tapC + tapD);
            float haloLum = dot(avgHalo, vec3(0.2126, 0.7152, 0.0722));
            vec3 highlightGlow = avgHalo * (max(0.0, haloLum - 1.35) / max(haloLum, 1e-4));
            hdr += highlightGlow * (0.065 * bloomScale);

            // 4-Arm Optical Diffraction Starburst (+ cross rotated slightly by 10 deg for cinematic camera flare)
            const vec2 armDirA = vec2( 0.9848,  0.1736);
            const vec2 armDirB = vec2(-0.1736,  0.9848);
            const float armRadii[6] = float[6](2.5, 6.0, 11.0, 18.0, 27.0, 38.0);
            vec3 starburst = vec3(0.0);
            for (int r = 0; r < 6; ++r) {
                float radPx   = armRadii[r];
                float falloff = exp(-float(r) * 0.42) * 0.11;
                vec2 offA     = armDirA * (radPx * texel);
                vec2 offB     = armDirB * (radPx * texel);

                vec3 s1 = safeHdrTex(clamp(safeUv + offA, uvMin, uvMax));
                vec3 s2 = safeHdrTex(clamp(safeUv - offA, uvMin, uvMax));
                vec3 s3 = safeHdrTex(clamp(safeUv + offB, uvMin, uvMax));
                vec3 s4 = safeHdrTex(clamp(safeUv - offB, uvMin, uvMax));

                float l1 = dot(s1, vec3(0.2126, 0.7152, 0.0722));
                float l2 = dot(s2, vec3(0.2126, 0.7152, 0.0722));
                float l3 = dot(s3, vec3(0.2126, 0.7152, 0.0722));
                float l4 = dot(s4, vec3(0.2126, 0.7152, 0.0722));

                vec3 g1 = s1 * (max(0.0, l1 - 2.15) / max(l1, 1e-4));
                vec3 g2 = s2 * (max(0.0, l2 - 2.15) / max(l2, 1e-4));
                vec3 g3 = s3 * (max(0.0, l3 - 2.15) / max(l3, 1e-4));
                vec3 g4 = s4 * (max(0.0, l4 - 2.15) / max(l4, 1e-4));

                starburst += (g1 + g2 + g3 + g4) * falloff;
            }
            hdr += starburst * (0.65 * bloomScale);
        }
        hdr *= 1.24;

        vec3 aces = tonemapHdrToAces(hdr);

        // Real 5-Tap AMD RCAS-style Contrast-Adaptive Sharpening
        float sharpness = clamp(push.colorModulator.r, 0.0, 1.0);
        if (sharpness > 0.01) {
            vec3 nN = tonemapHdrToAces(safeHdrTex(clamp(safeUv + vec2(0.0, -texel.y), uvMin, uvMax)) * 1.24);
            vec3 nS = tonemapHdrToAces(safeHdrTex(clamp(safeUv + vec2(0.0,  texel.y), uvMin, uvMax)) * 1.24);
            vec3 nW = tonemapHdrToAces(safeHdrTex(clamp(safeUv + vec2(-texel.x, 0.0), uvMin, uvMax)) * 1.24);
            vec3 nE = tonemapHdrToAces(safeHdrTex(clamp(safeUv + vec2( texel.x, 0.0), uvMin, uvMax)) * 1.24);
            vec3 mn = min(aces, min(min(nN, nS), min(nW, nE)));
            vec3 mx = max(aces, max(max(nN, nS), max(nW, nE)));
            vec3 hitMin = min(mn, 1.0 - mx);
            float lobe  = -1.0 / mix(9.0, 5.0, sharpness);
            float lumC  = dot(hitMin, vec3(0.2126, 0.7152, 0.0722));
            float mxLum = max(dot(mx, vec3(0.2126, 0.7152, 0.0722)), 1e-4);
            float w     = clamp(lumC / (4.0 * mxLum), 0.0, 1.0) * lobe;
            vec3 sharpened = (aces + (nN + nS + nW + nE) * w) / max(1.0 + 4.0 * w, 1e-3);
            aces = clamp(sharpened, mn * 0.90, min(vec3(1.0), mx * 1.08));
        }

        // Configurable Contrast + Optical Lens Vignette
        float contrastCtrl = (push.alphaCutout > 0.05) ? clamp(push.alphaCutout, 0.65, 1.45) : 1.0;
        aces = clamp((aces - 0.5) * contrastCtrl + 0.5, 0.0, 1.0);
        aces = mix(aces, aces * aces * (3.0 - 2.0 * aces), 0.08);

        float vigStrength = clamp(push.colorModulator.g, 0.0, 0.75);
        if (vigStrength > 0.001) {
            vec2 ndc = fragUV * 2.0 - 1.0;
            aces *= max(0.0, 1.0 - vigStrength * dot(ndc, ndc));
        }

        // Exact IEC 61966-2-1 Linear-to-sRGB transfer function
        vec3 srgbLow  = aces * 12.92;
        vec3 srgbHigh = 1.055 * pow(max(aces, vec3(0.0)), vec3(1.0 / 2.4)) - 0.055;
        vec3 srgb     = clamp(mix(srgbLow, srgbHigh, step(vec3(0.0031308), aces)), 0.0, 1.0);
        outColor = vec4(srgb, 1.0);
        return;
    }

    vec4 finalColor = fragColor * texColor;
    if (finalColor.a < push.alphaCutout) {
        discard;
    }
    outColor = finalColor;
}
