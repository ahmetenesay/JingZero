// ==============================================================================
// JingZero iGPU Hybrid Shader Module — Shared Bindings & Low-VGPR FP16 Helpers
// ==============================================================================
// Tailored for modern integrated GPUs (Intel Xe / Xe2, AMD RDNA 2/3/3.5 iGPUs)
// paired with Intel XeSS-SR / XeAA upscaling. Uses compact FP16 intermediates
// and subgroup coherence to keep register pressure low and EU/CU occupancy high.
// ==============================================================================

const float IGPU_PI = 3.14159265358979323846;
const float IGPU_GOLDEN_ANGLE = 2.39996322972865332;

struct CameraData {
    mat4 viewInverse;
    mat4 projInverse;
    mat4 prevViewProj;
    mat4 currViewProj;
    vec4 camPos;
    vec4 sunDirection;
    vec4 skyZenith;
    vec4 skyHorizon;
    uvec4 screenDim;
    vec4 shaderParams0;
    vec4 shaderParams1;
    uvec4 shaderFlags2;
    vec4 shaderParams2;
    vec4 cloudParams0;
    vec4 cloudParams1;
    vec4 liquidParams0;
    vec4 fluidDomain;
    vec4 cloudParams2;
    ivec4 targetedBlockPos;
    vec4 mipAdaptiveParams;
    vec4 enchantGlintConfig;
    vec4 explosionShockSphere;
    vec4 explosionShockParams;
    vec4 explosionCustomColor;
    vec4 hybridRasterParams;
    vec4 witherSpotPosRange[12];
    vec4 witherSpotDirCosIn[12];
    mat4 sunShadowViewProj;
    vec4 sunShadowOriginRadius;
    vec4 sunShadowParams;
    vec4 heldLightPosRadius;
    vec4 heldLightColorPower;
    vec4 vklVolumeOrigin;
    vec4 vklPlumeBoundsMin;
    vec4 vklPlumeBoundsMax;
    vec4 vklFireLightPosRad;
    vec4 vklFireLightColPow;
    vec4 dynLightPosRad[16];
    vec4 dynLightColPow[16];
    vec4 beaconBeamPosHeight[8];
    vec4 beaconBeamColorPower[8];
};

layout(binding = 0, set = 0) uniform accelerationStructureEXT topLevelAS;
layout(binding = 1, set = 0) uniform CameraUBO {
    CameraData camera;
};

layout(binding = 2, set = 0, rgba16f) uniform writeonly image2D imgRadiance;
layout(binding = 3, set = 0, rgba16f) uniform writeonly image2D imgNormalDepth;
layout(binding = 4, set = 0, rg16f)   uniform writeonly image2D imgMotionVector;
layout(binding = 5, set = 0, rgba8)   uniform writeonly image2D imgAlbedoRoughness;

layout(binding = 6, set = 0) uniform sampler2D skyboxDaySampler;
layout(binding = 7, set = 0) uniform sampler2D skyboxNightSampler;
layout(binding = 10, set = 0) uniform sampler2D skyboxEndSampler;

layout(binding = 11, set = 0, r32f)    uniform writeonly image2D imgHwrtDepth;
layout(binding = 15, set = 0, r8)      uniform writeonly image2D imgReactiveMask;
layout(binding = 16, set = 0, rgba16f) uniform writeonly image2D imgCurrentSpecular;

layout(binding = 17, set = 0) uniform sampler2D gbufAlbedoAoSampler;
layout(binding = 18, set = 0) uniform sampler2D gbufNormalRoughSampler;
layout(binding = 19, set = 0) uniform sampler2D gbufMotionMetalSampler;
layout(binding = 20, set = 0) uniform sampler2D gbufWorldPosValidSampler;

layout(binding = 21, set = 0, std430) buffer IrradianceBrickCacheSSBO {
    vec4 irradianceBricks[16384];
};

layout(binding = 23, set = 0) uniform sampler2DShadow sunShadowMapSampler;

layout(push_constant) uniform IgpuHybridPush {
    int maxBounces;
    int samplesPerPixel;
    float rayMinDist;
    float rayMaxDist;
    int enableGI;
    int enableShadows;
    float roughnessThreshold;
    float exposure;
} pc;

float16_t igpuSqr16(float16_t x) { return x * x; }

float16_t igpuPow5_16(float16_t x) {
    float16_t x2 = x * x;
    return x2 * x2 * x;
}

vec3 igpuSanitizeDir(vec3 d) {
    float l2 = dot(d, d);
    if (l2 <= 1e-12 || any(isnan(d)) || any(isinf(d))) {
        return vec3(0.0, 0.0, -1.0);
    }
    return d * inversesqrt(l2);
}

float igpuBlueNoise(uvec2 p, uint frameIdx) {
    uint wf = frameIdx & 255u;
    vec2 q = vec2(p & 1023u) + fract(vec2(0.754877666, 0.569840291) * float(wf)) * 64.0;
    return fract(52.9829189 * fract(0.06711056 * q.x + 0.00583715 * q.y));
}

uint igpuBrickIndex(ivec3 cell) {
    return ((uint(cell.y) & 15u) << 10u) | ((uint(cell.z) & 31u) << 5u) | (uint(cell.x) & 31u);
}

// Fast 1-tap + neighbor-averaged toroidal brick irradiance lookup (keeps iGPU memory bandwidth low)
vec4 igpuSampleIrradianceBrick(vec3 worldPos) {
    ivec3 c = ivec3(floor(worldPos * 0.25));
    vec4 b = irradianceBricks[igpuBrickIndex(c)];
    if (b.a > 0.15 && !any(isnan(b.rgb))) {
        return b;
    }
    return vec4(0.0);
}
