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

vec3 safeHdrTexLod(vec2 uv, float lod) {
    vec3 c = textureLod(uTexture, uv, lod).rgb;
    if (any(isnan(c)) || any(isinf(c))) {
        return vec3(0.0);
    }
    return max(c, vec3(0.0));
}

// Extracts saturated, slightly brightened HDR light-source color above optical glare threshold
vec3 extractSaturatedOpticalGlare(vec3 hdrCol, float threshold, float satBoost) {
    float l = dot(hdrCol, vec3(0.2126, 0.7152, 0.0722));
    float excess = max(0.0, l - threshold);
    if (excess <= 0.0) {
        return vec3(0.0);
    }
    vec3 satCol = max(mix(vec3(l), hdrCol, satBoost), vec3(0.0));
    return satCol * (excess / max(l, 1e-4));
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
    return clamp(ACESOutputMat * ((v * (v + 0.034)) / (v * (0.983729 * v + 0.4329510) + 0.125)), 0.0, 1.0);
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

        // Real-Life Photographic Multi-Mip Optical Bloom + ONE Grand Continuous 4-Arm Aperture Diffraction Starburst
        // Driven by saturated, brightened HDR light-source diffuse mean colors (Sun glints + Emissive light sources 1..15)
        float bloomScale = clamp(push.colorModulator.b, 0.0, 2.0);
        vec3 hdr = rawHdr;
        if (bloomScale > 0.001) {
            float maxMip = float(max(0, textureQueryLevels(uTexture) - 1));

            // 1. Clean Photographic Multi-Mip Optical Bloom (crisp & controlled so emissive textures stay sharp & readable)
            vec3 bloomAccum = vec3(0.0);
            if (maxMip >= 2.0) {
                vec3 b1 = safeHdrTexLod(safeUv, min(1.5, maxMip));
                vec3 b2 = safeHdrTexLod(safeUv, min(3.0, maxMip));
                vec3 b3 = safeHdrTexLod(safeUv, min(4.5, maxMip));
                bloomAccum += extractSaturatedOpticalGlare(b1, 1.45, 1.28) * 0.080;
                bloomAccum += extractSaturatedOpticalGlare(b2, 1.25, 1.32) * 0.052;
                bloomAccum += extractSaturatedOpticalGlare(b3, 1.05, 1.38) * 0.032;
            } else {
                const vec2 ring4[4] = vec2[4](vec2(2.8, 1.2), vec2(-2.8, -1.2), vec2(-1.2, 2.8), vec2(1.2, -2.8));
                for (int k = 0; k < 4; ++k) {
                    vec3 sIn = safeHdrTex(clamp(safeUv + ring4[k] * texel, uvMin, uvMax));
                    bloomAccum += extractSaturatedOpticalGlare(sIn, 1.45, 1.28) * 0.04;
                }
            }
            hdr += bloomAccum * bloomScale;

            // 2. Real-Life 100% Continuous Nyquist-Overlapped 4-Arm Aperture Diffraction Starburst (ZERO DOTS!)
            //    Every single step satisfies stride <= 0.78 * 2^lod so even a 1-pixel metal glint forms
            //    ONE razor-thin, silky, unbroken optical beam carrying the light source's saturated mean hue!
            const vec2 armDirA = vec2( 0.9703,  0.2419); // 14-degree real camera iris tilt
            const vec2 armDirB = vec2(-0.2419,  0.9703);

            vec3 starburst = vec3(0.0);
            // Tier 1: Razor-thin inner needle (mip 1.5, texel=2.83px, stride=2.1px -> 2.1..21px)
            float lod1 = min(1.5, maxMip);
            for (int i = 1; i <= 10; ++i) {
                float distPx = float(i) * 2.1;
                float w = 0.022 / pow(1.0 + distPx * 0.045, 1.35);
                vec2 offA = armDirA * (distPx * texel);
                vec2 offB = armDirB * (distPx * texel);
                vec3 gA = extractSaturatedOpticalGlare(safeHdrTexLod(clamp(safeUv + offA, uvMin, uvMax), lod1), 2.55, 1.42)
                        + extractSaturatedOpticalGlare(safeHdrTexLod(clamp(safeUv - offA, uvMin, uvMax), lod1), 2.55, 1.42);
                vec3 gB = extractSaturatedOpticalGlare(safeHdrTexLod(clamp(safeUv + offB, uvMin, uvMax), lod1), 2.55, 1.42)
                        + extractSaturatedOpticalGlare(safeHdrTexLod(clamp(safeUv - offB, uvMin, uvMax), lod1), 2.55, 1.42);
                starburst += (gA + gB) * w;
            }
            // Tier 2: Continuous mid optical beam (mip 2.5, texel=5.66px, stride=4.2px -> 25..80px)
            float lod2 = min(2.5, maxMip);
            for (int i = 0; i < 14; ++i) {
                float distPx = 25.0 + float(i) * 4.2;
                float w = 0.028 / pow(1.0 + distPx * 0.045, 1.38);
                vec2 offA = armDirA * (distPx * texel);
                vec2 offB = armDirB * (distPx * texel);
                vec3 gA = extractSaturatedOpticalGlare(safeHdrTexLod(clamp(safeUv + offA, uvMin, uvMax), lod2), 2.05, 1.45)
                        + extractSaturatedOpticalGlare(safeHdrTexLod(clamp(safeUv - offA, uvMin, uvMax), lod2), 2.05, 1.45);
                vec3 gB = extractSaturatedOpticalGlare(safeHdrTexLod(clamp(safeUv + offB, uvMin, uvMax), lod2), 2.05, 1.45)
                        + extractSaturatedOpticalGlare(safeHdrTexLod(clamp(safeUv - offB, uvMin, uvMax), lod2), 2.05, 1.45);
                starburst += (gA + gB) * w;
            }
            // Tier 3: Silky tapered outer diffraction tip (mip 3.2, texel=9.19px, stride=7.0px -> 87..136px)
            float lod3 = min(3.2, maxMip);
            for (int i = 0; i < 8; ++i) {
                float distPx = 87.0 + float(i) * 7.0;
                float tipFade = 1.0 - float(i) / 8.0;
                float w = (0.032 * tipFade) / pow(1.0 + distPx * 0.045, 1.42);
                vec2 offA = armDirA * (distPx * texel);
                vec2 offB = armDirB * (distPx * texel);
                vec3 gA = extractSaturatedOpticalGlare(safeHdrTexLod(clamp(safeUv + offA, uvMin, uvMax), lod3), 1.65, 1.48)
                        + extractSaturatedOpticalGlare(safeHdrTexLod(clamp(safeUv - offA, uvMin, uvMax), lod3), 1.65, 1.48);
                vec3 gB = extractSaturatedOpticalGlare(safeHdrTexLod(clamp(safeUv + offB, uvMin, uvMax), lod3), 1.65, 1.48)
                        + extractSaturatedOpticalGlare(safeHdrTexLod(clamp(safeUv - offB, uvMin, uvMax), lod3), 1.65, 1.48);
                vec3 prismA = vec3(1.06, 0.99, 0.92);
                vec3 prismB = vec3(0.92, 0.99, 1.06);
                starburst += (gA * prismA + gB * prismB) * w;
            }
            starburst = (starburst * 1.15) / (1.0 + starburst * 0.35);
            hdr += starburst * bloomScale;
        }
        hdr *= 1.12;

        vec3 aces = tonemapHdrToAces(hdr);

        // Real 5-Tap AMD RCAS-style Contrast-Adaptive Sharpening
        float sharpness = clamp(push.colorModulator.r, 0.0, 1.0);
        if (sharpness > 0.01) {
            vec3 nN = tonemapHdrToAces(safeHdrTex(clamp(safeUv + vec2(0.0, -texel.y), uvMin, uvMax)) * 1.12);
            vec3 nS = tonemapHdrToAces(safeHdrTex(clamp(safeUv + vec2(0.0,  texel.y), uvMin, uvMax)) * 1.12);
            vec3 nW = tonemapHdrToAces(safeHdrTex(clamp(safeUv + vec2(-texel.x, 0.0), uvMin, uvMax)) * 1.12);
            vec3 nE = tonemapHdrToAces(safeHdrTex(clamp(safeUv + vec2( texel.x, 0.0), uvMin, uvMax)) * 1.12);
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

    if (push.shaderMode == 4) {
        // 1K KTX2 BC7_SRGB block slice (breaking particles TerrainParticle & 2D KTX2 quads):
        // Hardware already decoded BC7_SRGB -> linear, so re-encode exact IEC sRGB for the UNORM swapchain
        vec3 lin     = clamp(texColor.rgb, vec3(0.0), vec3(1.0));
        vec3 sLow    = lin * 12.92;
        vec3 sHigh   = 1.055 * pow(lin, vec3(1.0 / 2.4)) - 0.055;
        vec3 texSrgb = clamp(mix(sLow, sHigh, step(vec3(0.0031308), lin)), 0.0, 1.0);
        vec4 ktxOut  = vec4(texSrgb * fragColor.rgb, texColor.a * fragColor.a);
        if (ktxOut.a < push.alphaCutout) {
            discard;
        }
        outColor = ktxOut;
        return;
    }

    vec4 finalColor = fragColor * texColor;
    if (finalColor.a < push.alphaCutout) {
        discard;
    }
    outColor = finalColor;
}
