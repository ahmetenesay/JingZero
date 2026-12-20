#version 450

#ifndef JZ_ENABLE_POST_AA
#define JZ_ENABLE_POST_AA 1
#endif
#ifndef JZ_ENABLE_FMCAA
#define JZ_ENABLE_FMCAA 1
#endif
#ifndef JZ_ENABLE_FXAA
#define JZ_ENABLE_FXAA 1
#endif

layout(location = 0) in vec4 fragColor;
layout(location = 1) in vec2 fragUV;

layout(set = 0, binding = 0) uniform sampler2D uTexture;
layout (set = 0, binding = 1) uniform sampler2D uDepthTexture;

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

// 1-Pass Luma-Guided FXAA OR Futuristic Multi-Complex AA (FMCAA: RSSAA + SOSAA + NSSAA + VASAA + FOVAA) inside HDR composite buffer
vec3 sampleHdrWithPostAA(vec2 uv, vec2 texel, vec2 uvMin, vec2 uvMax, float aaPostMode) {
    vec3 rgbM = safeHdrTex(uv);
#if JZ_ENABLE_POST_AA == 0
    return rgbM;
#else
    if (aaPostMode < 0.5) {
        return rgbM;
    }

    #if JZ_ENABLE_FMCAA != 0
    if (aaPostMode >= 1.5) {
        // Futuristic Multi-Complex AA (FMCAA) Screen-Space Stack: FOVAA + SOSAA + RSSAA + NSSAA (Negative Inversion Sampling) + VASAA
        vec2  ndcPos    = uv * 2.0 - 1.0;
        float radNorm   = clamp(length(ndcPos) * 0.70710678, 0.0, 1.0);
        float fovMask   = mix(1.0, 0.45, radNorm * radNorm);

        // SOSAA: Spatial Orthographic axis-aligned cardinal samples
        vec3 rgbN = safeHdrTex(clamp(uv + vec2(0.0, -texel.y), uvMin, uvMax));
        vec3 rgbS = safeHdrTex(clamp(uv + vec2(0.0,  texel.y), uvMin, uvMax));
        vec3 rgbW = safeHdrTex(clamp(uv + vec2(-texel.x, 0.0), uvMin, uvMax));
        vec3 rgbE = safeHdrTex(clamp(uv + vec2( texel.x, 0.0), uvMin, uvMax));

        // RSSAA: Radial Shift Sampling inward & outward from fovea center (NaN-proof at exact center)
        float ndcLen  = length(ndcPos);
        vec2 radDir   = (ndcLen > 1e-4) ? (ndcPos / ndcLen) : vec2(0.70710678, 0.70710678);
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
    gl_FragDepth = gl_FragCoord.z;
    vec4 texColor = vec4(1.0);
    if (push.hasTexture != 0) {
        texColor = texture(uTexture, fragUV);
    }

    if (push.shaderMode == 1) {
        // Pure Procedural Sun: crisp solar core & smooth radial atmospheric corona
        vec2 p = fragUV - vec2(0.5);
        float dist = length(p);

        float coreDisc = 1.0 - smoothstep(0.06, 0.12, dist);
        float edgeFade = smoothstep(0.48, 0.18, dist);
        float corona = exp(-dist * 8.5) * 1.15 * edgeFade;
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

        // Smooth circular lunar aureole around lit perimeter
        float aureoleFade = exp(-max(0.0, dist - 0.40) * 14.0) * terminator;
        vec3 silverAureole = vec3(0.70, 0.82, 1.0) * aureoleFade * 0.55;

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

        // Dynamic Surface-Warped, Depth-Occluded 4-Arm Optical Glare & Multi-Mip Bloom are now computed in
        // GPU Compute (05_spatio_temporal_denoiser.comp stepSize == -2) with full G-Buffer Normal/Depth/Roughness access.
        vec3 hdr = rawHdr * 1.12;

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

        // Exact IEC 61966-2-1 Linear-to-sRGB transfer function (NaN-proof on 0.0 black pixels)
        vec3 srgbLow  = aces * 12.92;
        vec3 srgbHigh = 1.055 * pow(max(aces, vec3(0.0031308)), vec3(1.0 / 2.4)) - 0.055;
        vec3 srgb     = clamp(mix(srgbLow, srgbHigh, step(vec3(0.0031308), aces)), 0.0, 1.0);
        float hwrtZ = textureLod(uDepthTexture, safeUv, 0.0).r;
        gl_FragDepth = (isnan(hwrtZ) || isinf(hwrtZ)) ? 1.0 : clamp(hwrtZ, 0.0, 1.0);
        outColor = vec4(srgb, 1.0);
        return;
    }

    if (push.shaderMode == 4 || push.shaderMode == 5) {
        // shaderMode == 4: 1K KTX2 BC7_SRGB block slice (linear -> sRGB) with Studio IBL + PBR Specular
        // shaderMode == 5: Inventory/Hotbar 2D/3D Item & Equipment with Studio IBL + GGX Specular PBR
        float rawAlpha = texColor.a * fragColor.a;
        if (rawAlpha < push.alphaCutout) {
            discard;
        }
        vec3 tClamped = clamp(texColor.rgb, vec3(0.0), vec3(1.0));
        vec3 linBase = (push.shaderMode == 4)
        ? tClamped
        : tClamped * (tClamped * (tClamped * 0.305306011 + 0.682171111) + 0.012522878);
        vec3 fClamped = clamp(fragColor.rgb, vec3(0.0), vec3(1.0));
        vec3 linTint = fClamped * (fClamped * (fClamped * 0.305306011 + 0.682171111) + 0.012522878);
        vec3 albedo = linBase * linTint;

        // Micro-normal relief derived from local texture height/luma gradients for crisp GUI PBR bevels
        float lC = dot(linBase, vec3(0.2126, 0.7152, 0.0722));
        float gx = dFdx(lC);
        float gy = dFdy(lC);
        vec3 N = normalize(vec3(-gx * 3.8, gy * 3.8, 1.0));
        vec3 V = vec3(0.0, 0.0, 1.0);
        vec3 L = normalize(vec3(-0.45, 0.72, 0.52));
        vec3 H = normalize(L + V);

        float maxC = max(linBase.r, max(linBase.g, linBase.b));
        float minC = min(linBase.r, min(linBase.g, linBase.b));
        float sat = (maxC > 1e-4) ? ((maxC - minC) / maxC) : 0.0;
        // Infer smoothness & subtle metallic sheen for bright/saturated ores, tools & polished blocks
        float metalness = clamp(smoothstep(0.45, 0.85, lC) * 0.45 + smoothstep(0.55, 0.90, sat) * 0.25, 0.0, 0.75);
        float roughness = clamp(mix(0.52, 0.16, lC * 0.7 + sat * 0.3), 0.14, 0.65);

        float NdotL = max(0.0, dot(N, L));
        float NdotV = max(0.05, dot(N, V));
        float NdotH = max(0.0, dot(N, H));
        float VdotH = max(0.0, dot(H, V));

        vec3 F0 = mix(vec3(0.04), albedo, metalness);
        float omv = 1.0 - VdotH; float omv2 = omv * omv;
        vec3 F = F0 + (vec3(1.0) - F0) * (omv2 * omv2 * omv);
        float alpha = roughness * roughness;
        float a2 = max(1e-4, alpha * alpha);
        float surfaceReduction = 1.0 / (a2 + 1.0);
        float oneMinusReflectivity = 0.96 * (1.0 - metalness);
        float grazingTerm = clamp((1.0 - roughness) + (1.0 - oneMinusReflectivity), 0.0, 1.0);
        float omn = 1.0 - NdotV; float omn2 = omn * omn;
        vec3 F_ibl = mix(F0, vec3(grazingTerm), omn2 * omn2 * omn);

        float denom = (NdotH * NdotH) * (a2 - 1.0) + 1.0;
        float D = a2 / max(3.14159265 * denom * denom, 1e-4);
        float k = (roughness + 1.0) * (roughness + 1.0) * 0.125;
        float G = (NdotV / (NdotV * (1.0 - k) + k)) * (NdotL / (NdotL * (1.0 - k) + k));
        vec3 specDirect = (D * G * F) / max(4.0 * NdotV * NdotL, 0.05);

        // Studio + Sky IBL hemisphere reflection matching Materialize BRDF1_Unity_PBS
        vec3 skyTop = vec3(0.76, 0.85, 1.02);
        vec3 gndBot = vec3(0.28, 0.26, 0.24);
        vec3 iblDiff = mix(gndBot, skyTop, N.y * 0.5 + 0.5);
        vec3 R = reflect(-V, N);
        vec3 iblSpec = mix(vec3(0.32, 0.36, 0.44), vec3(1.05, 1.02, 0.98), smoothstep(-0.3, 0.8, R.y));

        vec3 litLin = albedo * oneMinusReflectivity * (iblDiff * 0.62 + vec3(0.95, 0.92, 0.86) * NdotL * 0.52)
        + specDirect * NdotL * vec3(1.10, 1.06, 0.98) * 0.35
        + surfaceReduction * iblSpec * F_ibl * 0.52;
        litLin = clamp(litLin, vec3(0.0), vec3(1.6));
        litLin = litLin / (vec3(1.0) + litLin * 0.22);

        vec3 sLow = litLin * 12.92;
        vec3 sHigh = 1.055 * pow(max(litLin, vec3(0.0031308)), vec3(1.0 / 2.4)) - 0.055;
        vec3 outSrgb = clamp(mix(sLow, sHigh, step(vec3(0.0031308), litLin)), 0.0, 1.0);
        outColor = vec4(outSrgb, rawAlpha);
        return;
    }

    // Mode 6: Procedural Storm-Vortex Electric Enchantment Glint (mirrors EnchantmentGlintShader.java)
    // push.alphaCutout carries the independent virtual glint resolution (512.0 .. 2048.0).
    if (push.shaderMode == 6) {
        float t = push.timeSec;
        float glintRes = (push.alphaCutout >= 256.0) ? clamp(push.alphaCutout, 512.0, 2048.0) : 1024.0;
        float resNorm = glintRes / 512.0;
        int octaves = (glintRes >= 1536.0) ? 5 : 4;

        // Item-resolution-independent virtual UV grid snapped cleanly to glintRes x glintRes
        vec2 rawUv = fract(fragUV);
        vec2 uv = (floor(rawUv * glintRes) + 0.5) / glintRes;
        vec2 c = uv - 0.5;
        float r = length(c);
        float theta = atan(c.y, c.x);

        // Domain warp for organic storm cyclone swirl
        vec2 wi = floor(c * 4.5 + vec2(t * 0.55, -t * 0.42));
        vec2 wf = fract(c * 4.5 + vec2(t * 0.55, -t * 0.42));
        wf = wf * wf * (3.0 - 2.0 * wf);
        float warp = mix(
            mix(fract(sin(dot(wi, vec2(127.1, 311.7))) * 43758.5453), fract(sin(dot(wi + vec2(1.0, 0.0), vec2(127.1, 311.7))) * 43758.5453), wf.x),
            mix(fract(sin(dot(wi + vec2(0.0, 1.0), vec2(127.1, 311.7))) * 43758.5453), fract(sin(dot(wi + vec2(1.0, 1.0), vec2(127.1, 311.7))) * 43758.5453), wf.x),
            wf.y) - 0.5;

        float swirlA = theta * 3.0 + log(r + 0.055) * 7.2 - t * 2.8;
        float swirlB = -theta * 2.0 + log(r + 0.095) * 5.4 + t * 2.05;
        vec2 vA = vec2(cos(swirlA + warp * 1.1), sin(swirlA + warp * 1.1)) * (r * 4.2 + 0.35) + vec2(t * 0.45, -t * 0.34);
        vec2 vB = vec2(cos(swirlB - warp * 0.9), sin(swirlB - warp * 0.9)) * (r * 3.4 + 0.28) + vec2(-t * 0.38, t * 0.31);

        vec2 iA = floor(vA * 2.6); vec2 fA = fract(vA * 2.6); fA = fA * fA * (3.0 - 2.0 * fA);
        float nA = mix(
            mix(fract(sin(dot(iA, vec2(127.1, 311.7))) * 43758.5453), fract(sin(dot(iA + vec2(1.0, 0.0), vec2(127.1, 311.7))) * 43758.5453), fA.x),
            mix(fract(sin(dot(iA + vec2(0.0, 1.0), vec2(127.1, 311.7))) * 43758.5453), fract(sin(dot(iA + vec2(1.0, 1.0), vec2(127.1, 311.7))) * 43758.5453), fA.x),
            fA.y);
        float stormSwirl = 0.5 + 0.5 * sin(swirlA + nA * 3.6);
        float counterBand = 0.5 + 0.5 * cos(swirlB - nA * 3.1);
        float eyeFade = smoothstep(0.02, 0.14, r);
        float funnelEnergy = smoothstep(0.28, 0.92, stormSwirl * 0.62 + counterBand * 0.52) * (0.65 + 0.35 * eyeFade);

        float rSumA = 0.0; float rSumB = 0.0; float amp = 0.56; float rNorm = 0.0;
        vec2 pA = vA * (2.6 + resNorm * 0.25) + vec2(0.0, t * 1.9);
        vec2 pB = vB * (3.3 + resNorm * 0.30) - vec2(t * 1.6, 0.0);
        mat2 rot = mat2(0.80, -0.60, 0.60, 0.80);
        for (int oct = 0; oct < 5; oct++) {
            if (oct >= octaves) break;
            vec2 ia = floor(pA); vec2 fa = fract(pA); fa = fa * fa * (3.0 - 2.0 * fa);
            float va = mix(
                mix(fract(sin(dot(ia, vec2(127.1, 311.7))) * 43758.5453), fract(sin(dot(ia + vec2(1.0, 0.0), vec2(127.1, 311.7))) * 43758.5453), fa.x),
                mix(fract(sin(dot(ia + vec2(0.0, 1.0), vec2(127.1, 311.7))) * 43758.5453), fract(sin(dot(ia + vec2(1.0, 1.0), vec2(127.1, 311.7))) * 43758.5453), fa.x),
                fa.y);
            float na = 1.0 - abs(va * 2.0 - 1.0);
            rSumA += na * na * amp;

            vec2 ib = floor(pB); vec2 fb = fract(pB); fb = fb * fb * (3.0 - 2.0 * fb);
            float vb = mix(
                mix(fract(sin(dot(ib, vec2(269.5, 183.3))) * 43758.5453), fract(sin(dot(ib + vec2(1.0, 0.0), vec2(269.5, 183.3))) * 43758.5453), fb.x),
                mix(fract(sin(dot(ib + vec2(0.0, 1.0), vec2(269.5, 183.3))) * 43758.5453), fract(sin(dot(ib + vec2(1.0, 1.0), vec2(269.5, 183.3))) * 43758.5453), fb.x),
                fb.y);
            float nb = 1.0 - abs(vb * 2.0 - 1.0);
            rSumB += nb * nb * amp;

            rNorm += amp;
            pA = rot * pA * 2.18 + vec2(1.73, 9.21);
            pB = rot * pB * 2.18 + vec2(5.31, 2.84);
            amp *= 0.52;
        }
        float boltPower = mix(6.5, 11.5, clamp((resNorm - 1.0) / 3.0, 0.0, 1.0));
        float arcPrimary = pow(clamp(rSumA / max(rNorm, 1e-4), 0.0, 1.0), boltPower);
        float arcBranch = pow(clamp(rSumB / max(rNorm, 1e-4), 0.0, 1.0), boltPower + 2.0) * 0.92;
        float pulse = 0.72 + 0.28 * sin(t * 8.2 + r * 11.0 - theta * 3.0);
        float sparkFreq = 10.0 + resNorm * 4.5;
        float spark = pow(fract(sin(dot(floor(vA * sparkFreq + vec2(t * 5.2, -t * 4.1)), vec2(12.9898, 78.233))) * 43758.5453), 11.0) * 2.6;

        vec3 userHex = max(push.colorModulator.rgb, vec3(0.04));
        float intensity = clamp(push.colorModulator.a, 0.0, 2.5);
        vec3 nebulaCol = userHex * 0.26 * funnelEnergy;
        vec3 arcGlow = userHex * (arcPrimary * 2.4 + arcBranch * 1.8) * pulse;
        vec3 whiteCore = mix(userHex, vec3(1.0, 0.99, 1.0), 0.90)
        * (pow(clamp(arcPrimary + arcBranch, 0.0, 1.0), 1.8) * 2.8 + spark);
        vec3 glintRgb = (nebulaCol + arcGlow + whiteCore) * intensity;
        float glintAlpha = clamp((funnelEnergy * 0.24 + (arcPrimary + arcBranch) * 0.95 + spark * 0.55) * intensity, 0.0, 0.96);
        if (glintAlpha < 0.015) {
            discard;
        }
        outColor = vec4(glintRgb, glintAlpha);
        return;
    }

    vec4 finalColor = fragColor * texColor;
    if (finalColor.a < push.alphaCutout) {
        discard;
    }
    outColor = finalColor;
}
