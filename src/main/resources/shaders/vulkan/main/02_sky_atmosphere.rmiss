#version 460
#extension GL_EXT_ray_tracing : require
#extension GL_GOOGLE_include_directive : enable

#include "common.glsl"

layout(location = 0) rayPayloadInEXT HitPayload prd;

// Smooth sunrise/sunset crimson-orange solar flare & tight Mie corona
vec3 computeSolarFlare(vec3 rayDir, vec3 sunDir, float twilightFactor) {
    float cosTheta = dot(rayDir, sunDir);
    float sunVis   = smoothstep(-0.06, 0.12, sunDir.y);
    if (sunVis <= 0.001) {
        return vec3(0.0);
    }

    float sunDisc = smoothstep(0.9990, 0.9997, cosTheta) * 3.8 * max(0.25, camera.sunDirection.w);
    float mieG = 0.84;
    float miePhase = (1.5 * (1.0 - mieG * mieG) * (1.0 + cosTheta * cosTheta)) /
                     ((2.0 + mieG * mieG) * pow(max(0.001, 1.0 + mieG * mieG - 2.0 * mieG * cosTheta), 1.5));
    float sunCorona = pow(max(0.0, cosTheta), 36.0) * mix(0.42, 0.85, twilightFactor);

    // Shift solar disc & corona from crisp warm-white at noon to deep red-orange at sunrise/sunset
    vec3 noonTint   = vec3(1.00, 0.93, 0.78);
    vec3 sunsetTint = vec3(1.30, 0.34, 0.09);
    vec3 flareTint  = mix(noonTint, sunsetTint, clamp(twilightFactor * 1.15, 0.0, 1.0));

    return flareTint * (miePhase * mix(0.055, 0.11, twilightFactor) + sunCorona + sunDisc) * sunVis;
}

// Single 2K BC6H Full Moon + Spherical Phase Terminator Shadow & Soft Transparency
vec3 compositeLunarDisc(vec3 baseSky, vec3 rayDir, vec3 sunDir) {
    vec3 moonDir = -sunDir;
    float moonDot = dot(rayDir, moonDir);
    float nightWeight = smoothstep(0.14, -0.18, sunDir.y);
    if (nightWeight <= 0.001 || moonDot <= 0.96) {
        return baseSky;
    }

    // Orbit-pole tangent basis prevents zenith gimbal flip when moon passes overhead
    vec3 orbitalPole = abs(moonDir.z) < 0.95 ? vec3(0.0, 0.0, 1.0) : vec3(0.0, 1.0, 0.0);
    vec3 moonTangentU = normalize(cross(orbitalPole, moonDir));
    vec3 moonTangentV = normalize(cross(moonDir, moonTangentU));

    vec3 delta = rayDir - moonDir * moonDot;
    float diskRadiusSin = sin(3.0 * PI / 180.0);
    vec2 p = vec2(dot(delta, moonTangentV), -dot(delta, moonTangentU)) / diskRadiusSin;
    float r2 = dot(p, p);
    float dist = sqrt(r2);

    int moonPhase = int((camera.screenDim.w >> 1u) & 7u);
    float phaseAngle = (float(moonPhase) / 8.0) * 2.0 * PI;
    vec3 lightDir = vec3(-sin(phaseAngle), 0.0, cos(phaseAngle));

    float nz = sqrt(max(0.0, 1.0 - r2));
    vec3 moonNormal = vec3(p, nz);
    float terminator = smoothstep(-0.08, 0.08, dot(moonNormal, lightDir));
    if (moonPhase == 0) {
        terminator = 1.0;
    } else if (moonPhase == 4) {
        terminator = 0.0;
    }

    vec3 result = baseSky;
    if (r2 < 1.02) {
        vec2 moonUV = p * 0.5 + vec2(0.5);
        vec3 moonTex = pow(max(textureLod(moonSampler, moonUV, 0.0).rgb, vec3(0.0)), vec3(2.2));
        float discMask = 1.0 - smoothstep(0.97, 1.0, r2);

        vec3 earthshine = baseSky * 0.15 + moonTex * vec3(0.03, 0.04, 0.06);
        vec3 litMoon = moonTex * 2.2;
        vec3 shadedMoon = mix(earthshine, litMoon, terminator);

        float moonAlpha = mix(0.08, 1.0, terminator) * discMask;
        result = mix(result, shadedMoon, moonAlpha * nightWeight);
    }

    float aureole = exp(-max(0.0, dist - 0.92) * 3.2) * 0.42 * max(0.12, terminator);
    return result + vec3(0.65, 0.78, 1.0) * aureole * nightWeight;
}

// Maps 3D normalized ray direction to 2D equirectangular UV [0, 1]
vec2 dirToEquirectangularUV(vec3 dir) {
    float phi = atan(dir.z, dir.x); // [-PI, PI]
    float theta = asin(clamp(dir.y, -1.0, 1.0)); // [-PI/2, PI/2]
    float u = phi / (2.0 * PI) + 0.5;
    float v = 0.5 - theta / PI;
    return vec2(u, v);
}

// Samples equirectangular HDR KTX2 panorama with explicit textureLod() so atan(dir.z, dir.x)
// never triggers screen-space dFdx mipmap spikes along the -PI/+PI meridian, while hardware
// VK_SAMPLER_ADDRESS_MODE_REPEAT handles seamless horizontal bilinear wrap at u = 0 / 1.
vec3 samplePanoramaLod(sampler2D pano, vec2 uv, float lod) {
    float u = fract(uv.x);
    float v = clamp(uv.y, 0.0005, 0.9995);
    return textureLod(pano, vec2(u, v), lod).rgb;
}

void main() {
    vec3 rayDir = normalize(gl_WorldRayDirectionEXT);
    vec3 sunDir = normalize(camera.sunDirection.xyz);

    // Explicit LOD: full 4K detail on primary sky rays, smooth pre-filtered sky on GI bounces
    float skyLod = (prd.bounceIndex == 0u) ? 0.0 : 3.5;

    // Sample Equirectangular HDR KTX2 Panoramas seamlessly across the 360-degree wrap boundary
    vec2 skyUV      = dirToEquirectangularUV(rayDir);
    vec3 dayColor   = samplePanoramaLod(skyboxDaySampler, skyUV, skyLod);
    vec3 nightColor = samplePanoramaLod(skyboxNightSampler, skyUV, skyLod);

    // 1. Ultra-smooth C2 S-curve day/night cycle transition across the entire dawn & dusk twilight window
    float rawDay    = smoothstep(-0.22, 0.26, sunDir.y);
    float dayFactor = rawDay * rawDay * (3.0 - 2.0 * rawDay);

    // Preserve cloud contrast in daytime & starry depth at night
    vec3 panoramicSky = mix(nightColor * 0.90, dayColor * 0.54, dayFactor);

    // 2. Smooth 3D Spherical Sunrise & Sunset Reddening (C-infinity Rayleigh/Mie optical depth)
    // Uses pure 3D dot(rayDir, sunDir) & Gaussian horizon airmass — ZERO abs(y) kink, ZERO triangular peak!
    float twilightFactor = exp(-pow((sunDir.y - 0.025) / 0.145, 2.0));
    if (twilightFactor > 0.002) {
        float cosSun         = dot(rayDir, sunDir);
        float aboveHorizon   = smoothstep(-0.28, 0.04, rayDir.y);
        float yPos           = max(0.0, rayDir.y);
        float horizonBelt    = exp(-(yPos * yPos) * 14.0) * aboveHorizon;
        float midSkyBelt     = exp(-(yPos * yPos) * 3.8)  * aboveHorizon;

        // Strictly spherical 3D solar halo (circular/elliptical dome — cannot form triangles!)
        float solarProximity = clamp(0.5 + 0.5 * cosSun, 0.0, 1.0);
        float wideSolarDome  = solarProximity * solarProximity;
        float mieLobe        = exp(-max(0.0, 1.0 - cosSun) * 3.2) * aboveHorizon;

        // Warm tint on panorama clouds (fiery amber/pink underlighting near sunrise/sunset)
        vec3 cloudWarmTint = mix(vec3(1.0), vec3(1.42, 0.72, 0.46), twilightFactor * (0.35 + 0.65 * wideSolarDome) * aboveHorizon);
        panoramicSky *= cloudWarmTint;

        // Silky spherical sunset core + broad crimson-amber horizon + subtle rose/violet dusk
        vec3 sunsetCore    = vec3(1.15, 0.34, 0.09) * mieLobe * (0.55 + 0.45 * horizonBelt);
        vec3 horizonAmber  = vec3(0.75, 0.24, 0.10) * horizonBelt * (0.35 + 0.65 * wideSolarDome);
        vec3 antiSolarRose = vec3(0.32, 0.13, 0.19) * midSkyBelt * (1.0 - 0.5 * wideSolarDome);
        vec3 zenithDusk    = vec3(0.07, 0.04, 0.13) * (1.0 - horizonBelt) * aboveHorizon;

        panoramicSky += (sunsetCore * 0.85 + horizonAmber * 0.60 + antiSolarRose * 0.35 + zenithDusk * 0.25) * twilightFactor;
    }

    vec3 solarFlare = computeSolarFlare(rayDir, sunDir, twilightFactor);
    vec3 skyWithSun = panoramicSky + solarFlare;
    vec3 finalSky   = compositeLunarDisc(skyWithSun, rayDir, sunDir) * prd.transmittanceTint;

    prd.radiance = finalSky;
    prd.hitT = 10000.0;
    prd.normal = -rayDir;
    prd.roughness = 1.0;
    prd.albedo = vec3(0.0);
    prd.metallic = 0.0;
    prd.worldPos = gl_WorldRayOriginEXT + rayDir * 10000.0;
    prd.hitKind = 0u; // Miss
}
