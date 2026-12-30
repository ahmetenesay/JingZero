// ==============================================================================
// JingZero iGPU Hybrid Shader Module — Lightweight Sky Dome & Aerial Fog
// ==============================================================================

vec2 igpuDirToEquirectUv(vec3 d) {
    return vec2(atan(d.z, d.x) * (0.5 / IGPU_PI) + 0.5, acos(clamp(d.y, -1.0, 1.0)) / IGPU_PI);
}

vec3 igpuSampleSky(vec3 dir) {
    bool isEnd = (camera.shaderFlags2.z & (1u << 10u)) != 0u;
    bool isNether = (camera.shaderFlags2.z & (1u << 11u)) != 0u;
    if (isNether) {
        return mix(vec3(0.24, 0.055, 0.022), vec3(0.055, 0.014, 0.010), clamp(abs(dir.y), 0.0, 1.0));
    }
    vec2 uv = igpuDirToEquirectUv(dir);
    if (isEnd) {
        return textureLod(skyboxEndSampler, uv, 0.0).rgb * 0.85 + vec3(0.03, 0.012, 0.06);
    }

    vec3 sunDir = igpuSanitizeDir(camera.sunDirection.xyz);
    float dayW = smoothstep(-0.10, 0.24, sunDir.y);
    float sunsetW = smoothstep(-0.12, 0.06, sunDir.y) * (1.0 - smoothstep(0.06, 0.36, sunDir.y));
    float rain = clamp(camera.fluidDomain.w, 0.0, 1.0);

    float16_t up = float16_t(clamp(dir.y, 0.0, 1.0));
    float16_t horizPow = igpuPow5_16(float16_t(1.0) - up);
    vec3 zenith = mix(vec3(0.016, 0.030, 0.068), vec3(0.14, 0.37, 0.82), dayW);
    vec3 horizon = mix(vec3(0.04, 0.06, 0.12), vec3(0.58, 0.76, 0.96), dayW);
    horizon = mix(horizon, vec3(1.12, 0.48, 0.18), sunsetW * 0.82);
    vec3 sky = mix(zenith, horizon, float(horizPow));

    // Lightweight Mie sun halo
    float sunDot = dot(dir, sunDir);
    float g = 0.74;
    float denom = max(0.08, 1.0 + g * g - 2.0 * g * sunDot);
    float mie = (1.0 - g * g) / (4.0 * IGPU_PI * denom * sqrt(denom));
    vec3 sunCol = mix(vec3(1.22, 0.50, 0.18), vec3(1.12, 1.06, 0.96), smoothstep(0.0, 0.32, sunDir.y));
    sky += sunCol * mie * (0.24 + 0.65 * sunsetW) * max(0.0, camera.sunDirection.w) * (1.0 - rain * 0.65);

    // Blend KTX2 HDR skybox cleanly
    vec3 ktx = mix(textureLod(skyboxNightSampler, uv, 0.0).rgb * 0.38,
        textureLod(skyboxDaySampler, uv, 0.0).rgb * 1.04, dayW);
    sky = mix(sky, ktx, 0.42);
    sky = mix(sky, vec3(dot(sky, vec3(0.3, 0.59, 0.11))) * vec3(0.60, 0.66, 0.75), rain * 0.52);

    if (sunDir.y > -0.06 && sunDot > 0.9982) {
        sky += sunCol * 20.0 * smoothstep(0.9982, 0.9996, sunDot) * max(0.0, camera.sunDirection.w) * (1.0 - rain * 0.85);
    } else if (sunDir.y < 0.08 && dot(dir, -sunDir) > 0.9982) {
        sky += vec3(2.0, 2.2, 2.8) * smoothstep(0.9982, 0.9995, dot(dir, -sunDir)) * (1.0 - rain * 0.80);
    }
    return max(sky, vec3(0.0));
}

vec3 igpuApplyAerialFog(vec3 rad, vec3 worldPos, vec3 rayDir, float hitDist) {
    float maxDist = max(64.0, camera.mipAdaptiveParams.z);
    float dNorm = hitDist / maxDist;
    float hAtten = exp(-max(0.0, worldPos.y - 62.0) * 0.0045);
    float fogT = clamp(dNorm * dNorm * max(0.05, camera.skyZenith.w * 18.0) * (0.55 + 0.45 * hAtten), 0.0, 0.88);
    if (fogT <= 1e-3) return rad;
    return mix(rad, igpuSampleSky(rayDir), fogT);
}
