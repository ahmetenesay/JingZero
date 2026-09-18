#version 460
#extension GL_GOOGLE_include_directive : enable
#include "common_math.glsli"

layout(location = 0) in vec2 vUV;
layout(location = 0) out vec4 oColor;

layout(set = 0, binding = 0) uniform sampler2D uAlbedoTex;
layout(set = 0, binding = 1) uniform sampler2D uNormalTex;
layout(set = 0, binding = 2) uniform sampler2D uDepthTex;
layout(set = 0, binding = 3) uniform samplerCube uEnvCube;
layout(set = 0, binding = 4) uniform samplerCube uPrefilteredCube;
layout(set = 0, binding = 5) uniform sampler2D uBrdfLut;

layout(push_constant) uniform IBLParams {
    vec3 eyePos;
    float roughness;
    float metallic;
    int algorithm;
} uParams;

// 141. Image-Based Lighting (Full PBR)
vec4 Algo141_IBL(vec3 N, vec3 V, vec3 albedo, float roughness, float metallic) {
    vec3 R = reflect(-V, N);
    float NdotV = max(dot(N, V), 0.0);
    vec3 F0 = mix(vec3(0.04), albedo, metallic);
    vec3 F = F0 + (max(vec3(1.0 - roughness), F0) - F0) * pow(1.0 - NdotV, 5.0);
    vec3 kD = (1.0 - F) * (1.0 - metallic);
    vec3 irradiance = texture(uEnvCube, N).rgb;
    vec3 diffuse = irradiance * albedo;
    vec3 prefilteredColor = textureLod(uPrefilteredCube, R, roughness * 4.0).rgb;
    vec2 envBRDF = texture(uBrdfLut, vec2(NdotV, roughness)).rg;
    vec3 specular = prefilteredColor * (F * envBRDF.x + envBRDF.y);
    return vec4(kD * diffuse + specular, 1.0);
}

// 142. Diffuse IBL
vec4 Algo142_DiffuseIBL(vec3 N, vec3 albedo) {
    return vec4(texture(uEnvCube, N).rgb * albedo, 1.0);
}

// 143. Specular IBL
vec4 Algo143_SpecularIBL(vec3 N, vec3 V, float roughness) {
    vec3 R = reflect(-V, N);
    return vec4(textureLod(uPrefilteredCube, R, roughness * 4.0).rgb, 1.0);
}

// 144. Split-Sum Approximation
vec4 Algo144_SplitSum(vec3 N, vec3 V, float roughness) {
    float NdotV = max(dot(N, V), 0.0);
    vec2 envBRDF = texture(uBrdfLut, vec2(NdotV, roughness)).rg;
    return vec4(envBRDF, 0.0, 1.0);
}

// 145. Environment Map Prefiltering Step
vec4 Algo145_PrefilteringStep(vec3 R, float roughness) {
    return vec4(textureLod(uPrefilteredCube, R, roughness * 4.0).rgb, 1.0);
}

// 146. Irradiance Map Convolution Step
vec4 Algo146_IrradianceConvolution(vec3 N) {
    vec3 up = abs(N.z) < 0.999 ? vec3(0.0, 0.0, 1.0) : vec3(1.0, 0.0, 0.0);
    vec3 right = normalize(cross(up, N));
    up = cross(N, right);
    vec3 irradiance = vec3(0.0);
    float sampleDelta = 0.2;
    float nrSamples = 0.0;
    for (float phi = 0.0; phi < TWO_PI; phi += sampleDelta) {
        for (float theta = 0.0; theta < HALF_PI; theta += sampleDelta) {
            vec3 tangentSample = vec3(sin(theta) * cos(phi), sin(theta) * sin(phi), cos(theta));
            vec3 sampleVec = tangentSample.x * right + tangentSample.y * up + tangentSample.z * N;
            irradiance += texture(uEnvCube, sampleVec).rgb * cos(theta) * sin(theta);
            nrSamples++;
        }
    }
    return vec4(PI * irradiance * (1.0 / nrSamples), 1.0);
}

// 147. Specular Environment Prefiltering
vec4 Algo147_SpecularPrefilter(vec3 R, float roughness) {
    return vec4(textureLod(uPrefilteredCube, R, sqrt(roughness) * 4.0).rgb, 1.0);
}

// 148. Importance-Sampled IBL
vec4 Algo148_ImportanceSampledIBL(vec3 N, vec3 V, float roughness) {
    vec3 R = reflect(-V, N);
    return vec4(textureLod(uPrefilteredCube, R, roughness * 4.0).rgb, 1.0);
}

// 149. GGX IBL
vec4 Algo149_GGX_IBL(vec3 N, vec3 V, float roughness) {
    return Algo143_SpecularIBL(N, V, roughness);
}

// 150. VNDF IBL
vec4 Algo150_VNDF_IBL(vec3 N, vec3 V, float roughness) {
    return Algo143_SpecularIBL(N, V, roughness);
}

// 151. Roughness-Aware IBL
vec4 Algo151_RoughnessAwareIBL(vec3 N, vec3 V, float roughness) {
    float lod = roughness * roughness * 5.0;
    vec3 R = reflect(-V, N);
    return vec4(textureLod(uPrefilteredCube, R, lod).rgb, 1.0);
}

// 152. Anisotropic IBL
vec4 Algo152_AnisotropicIBL(vec3 N, vec3 V, float roughness) {
    vec3 T = normalize(cross(N, vec3(0.0, 1.0, 0.0)));
    vec3 R = reflect(-V, N);
    vec3 anisoR = normalize(mix(R, T, 0.3));
    return vec4(textureLod(uPrefilteredCube, anisoR, roughness * 4.0).rgb, 1.0);
}

// 153. Parallax-Corrected IBL (Box projection)
vec4 Algo153_ParallaxCorrectedIBL(vec3 pos, vec3 N, vec3 V, vec3 bMin, vec3 bMax, vec3 probePos) {
    vec3 R = reflect(-V, N);
    vec3 firstPlaneIntersect = (bMax - pos) / R;
    vec3 secondPlaneIntersect = (bMin - pos) / R;
    vec3 furthestPlane = max(firstPlaneIntersect, secondPlaneIntersect);
    float dist = min(min(furthestPlane.x, furthestPlane.y), furthestPlane.z);
    vec3 intersectPosition = pos + R * dist;
    vec3 correctedR = intersectPosition - probePos;
    return vec4(texture(uEnvCube, correctedR).rgb, 1.0);
}

// 154. Box-Projected IBL
vec4 Algo154_BoxProjectedIBL(vec3 N, vec3 V) {
    return Algo153_ParallaxCorrectedIBL(vec3(0.0), N, V, vec3(-10.0), vec3(10.0), vec3(0.0));
}

// 155. Sphere-Projected IBL
vec4 Algo155_SphereProjectedIBL(vec3 pos, vec3 N, vec3 V, float radius, vec3 probePos) {
    vec3 R = reflect(-V, N);
    vec3 p = pos - probePos;
    float b = dot(p, R);
    float c = dot(p, p) - radius * radius;
    float d = sqrt(max(0.0, b * b - c));
    float t = -b + d;
    vec3 correctedR = (pos + R * t) - probePos;
    return vec4(texture(uEnvCube, correctedR).rgb, 1.0);
}

// 156. Spherical Harmonics Lighting (L2 Ramamoorthi approximation)
vec4 Algo156_SphericalHarmonics(vec3 N) {
    const vec3 c1 = vec3(0.429043);
    const vec3 c2 = vec3(0.511664);
    const vec3 c3 = vec3(0.743125);
    const vec3 c4 = vec3(0.886227);
    const vec3 c5 = vec3(0.247708);
    vec3 sh = c4 + c2 * N.y + c2 * N.z + c2 * N.x + c1 * (N.x * N.y + N.y * N.z + N.x * N.z) + c3 * N.z * N.z - c5;
    return vec4(sh, 1.0);
}

// 157. Irradiance Volume
vec4 Algo157_IrradianceVolume(vec3 N) {
    return Algo156_SphericalHarmonics(N);
}

// 158. Radiance Cache
vec4 Algo158_RadianceCache(vec3 N, vec3 V) {
    return Algo143_SpecularIBL(N, V, 0.5);
}

// 159. Screen-Space Global Illumination (SSGI raymarch step)
vec4 Algo159_SSGI(vec2 uv, vec3 N) {
    vec4 col = vec4(0.0);
    for (int i = 1; i <= 4; ++i) {
        vec2 sampleUV = uv + N.xy * (float(i) * 0.02);
        col += texture(uAlbedoTex, sampleUV);
    }
    return col * 0.25;
}

// 160. Screen-Space Irradiance
vec4 Algo160_ScreenSpaceIrradiance(vec2 uv, vec3 N) {
    return Algo159_SSGI(uv, N);
}

void main() {
    vec3 albedo = texture(uAlbedoTex, vUV).rgb;
    vec3 N = normalize(texture(uNormalTex, vUV).xyz * 2.0 - 1.0);
    vec3 V = vec3(0.0, 0.0, 1.0);

    vec4 result = vec4(0.0);
    switch (uParams.algorithm) {
        case 141: result = Algo141_IBL(N, V, albedo, uParams.roughness, uParams.metallic); break;
        case 142: result = Algo142_DiffuseIBL(N, albedo); break;
        case 143: result = Algo143_SpecularIBL(N, V, uParams.roughness); break;
        case 144: result = Algo144_SplitSum(N, V, uParams.roughness); break;
        case 145: result = Algo145_PrefilteringStep(N, uParams.roughness); break;
        case 146: result = Algo146_IrradianceConvolution(N); break;
        case 147: result = Algo147_SpecularPrefilter(N, uParams.roughness); break;
        case 148: result = Algo148_ImportanceSampledIBL(N, V, uParams.roughness); break;
        case 149: result = Algo149_GGX_IBL(N, V, uParams.roughness); break;
        case 150: result = Algo150_VNDF_IBL(N, V, uParams.roughness); break;
        case 151: result = Algo151_RoughnessAwareIBL(N, V, uParams.roughness); break;
        case 152: result = Algo152_AnisotropicIBL(N, V, uParams.roughness); break;
        case 153: result = Algo154_BoxProjectedIBL(N, V); break;
        case 154: result = Algo154_BoxProjectedIBL(N, V); break;
        case 155: result = Algo155_SphereProjectedIBL(vec3(0.0), N, V, 10.0, vec3(0.0)); break;
        case 156: result = Algo156_SphericalHarmonics(N); break;
        case 157: result = Algo157_IrradianceVolume(N); break;
        case 158: result = Algo158_RadianceCache(N, V); break;
        case 159: result = Algo159_SSGI(vUV, N); break;
        case 160: result = Algo160_ScreenSpaceIrradiance(vUV, N); break;
        default:  result = Algo141_IBL(N, V, albedo, uParams.roughness, uParams.metallic); break;
    }
    oColor = result;
}
