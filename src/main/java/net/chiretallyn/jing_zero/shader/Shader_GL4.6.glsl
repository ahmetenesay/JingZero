#version 460
#pragma shader_stage(compute)
#extension GL_GOOGLE_include_directive : enable
#extension GL_EXT_scalar_block_layout : enable

layout(local_size_x = 8, local_size_y = 8, local_size_z = 1) in;

// ============================================================================
// Shader_GL4.6.glsl â€” Minesharp Voxel Path Tracer (OpenGL 4.6 Compute Shader)
// Direct OpenGL GLSL port of Shader_DX11.hlsl
// DDA ray marching, 5-bounce path tracing, day/night cycle with moon phases,
// Ã -trous wavelet denoiser, temporal accumulation with anti-ghosting, ACES.
// ============================================================================

// ---------------------------------------------------------------------------
// Constants
// ---------------------------------------------------------------------------
#define PI               3.14159265358979323846
#define WORLD_WIDTH      1024
#define WORLD_HEIGHT     753
#define WORLD_DEPTH      1024
#define MAX_RAY_STEPS    (int(GameSettings.x))
#define MAX_SHADOW_STEPS (int(GameSettings.y))
#define MAX_BOUNCES      (int(GameSettings.z))

const vec3 LUMA_WEIGHTS = vec3(0.2126, 0.7152, 0.0722);

// ---------------------------------------------------------------------------
// CBuffer â€” must match C# side exactly
// ---------------------------------------------------------------------------
layout(binding = 0, std140) uniform CameraBuffer
{
    vec4 CameraPosition;   // xyz = position,       w = frameIndex
    vec4 CameraForward;    // xyz = forward,        w = accumCount
    vec4 CameraRight;      // xyz = right,          w = flySpeed
    vec4 CameraUp;         // xyz = up,             w = isSpectator
    vec4 ScreenSize;       // x = width, y = height, z = timeOfDay, w = dayNightBlend
    vec4 SunDirection;     // xyz = normalized sun dir, w = sunIntensity
    vec4 MoonDirection;    // xyz = normalized moon dir, w = moonOpacity
    vec4 WorldOffset;      // x = chunkOffsetX, y = chunkOffsetZ, z = moonPhase(0-7), w = reserved
    vec4 PrevCameraPosition;
    vec4 PrevCameraForward;
    vec4 PrevCameraRight;
    vec4 PrevCameraUp;
    vec4 GameSettings;     // x = RaySteps, y = ShadowSteps, z = MaxBounces, w = DenoiseIterations
    vec4 PanoramaParams;   // x = RaySteps, y = ShadowSteps, z = MaxBounces, w = DenoiseIterations
};

// ---------------------------------------------------------------------------
// Resources
// ---------------------------------------------------------------------------
layout(binding = 0) uniform usampler3D WorldTexture;
layout(binding = 1) uniform sampler2DArray BlockTextures; // _diffuseOriginal (albedo, RGB) + alpha
layout(binding = 2) uniform sampler2D SkyboxDay;
layout(binding = 3) uniform sampler2D MoonTexture;
layout(binding = 4) uniform sampler2D SkyboxNight;
layout(binding = 5, std430) readonly buffer BlockPropertiesBuffer {
    uvec4 BlockProperties[];
};
layout(binding = 6) uniform sampler2D PrevReservoirA;
layout(binding = 7) uniform sampler2D PrevReservoirB;
layout(binding = 8, std430) readonly buffer SVO_NodesBuffer {
    uvec2 SVO_Nodes[];
};
layout(binding = 9) uniform sampler3D IrradianceCache;

layout(binding = 10) uniform sampler2DArray BlockNormalTextures; // _normal
layout(binding = 11) uniform sampler2DArray BlockAoTextures;     // _ao
layout(binding = 12) uniform sampler2DArray BlockRHGSBMTextures; // .r = height/depth, .g = roughness, .b = metal
layout(binding = 13) uniform usampler3D MacroGrid;                // Hierarchical DDA: 64x95x64, 1=occupied, 0=empty
layout(binding = 14) uniform sampler2DArray BlockEdgeTextures;   // _edge
layout(binding = 15) uniform sampler2DArray BlockUvmTextures;    // L2 UVM Shared System RAM texture fallback

// Image Storage (UAVs)
layout(binding = 0, rgba32f) uniform image2D AccumulationTexture;
layout(binding = 1, rgba8)   uniform image2D BackbufferTexture;
layout(binding = 2, rgba32f) uniform image2D NormalDepthBuffer;
layout(binding = 3, rgba32f) uniform image2D CurrentReservoirA;
layout(binding = 4, rgba32f) uniform image2D CurrentReservoirB;
layout(binding = 5, rg32f)   uniform image2D MotionVectorBuffer; // Velocity Buffer
layout(binding = 6, r32f)    uniform image2D DlssDepthBuffer;    // Single-channel R32_Float depth for DLSS/XeSS

// Feature toggles
#define USE_SVO_TRAVERSAL 0
#define MACRO_CELL_SIZE  8
#define MACRO_WIDTH      (WORLD_WIDTH  / MACRO_CELL_SIZE) // 64
#define MACRO_HEIGHT     ((WORLD_HEIGHT + MACRO_CELL_SIZE - 1) / MACRO_CELL_SIZE) // 95
#define MACRO_DEPTH      (WORLD_DEPTH  / MACRO_CELL_SIZE) // 64
#define USE_DDGI_CACHE 0
#define USE_RAY_CONES 1

// ============================================================================
// 1. Random Number Generation
// ============================================================================

uint PCGHash(uint seed)
{
    uint state = seed * 747796405u + 2891336453u;
    uint word  = ((state >> ((state >> 28u) + 4u)) ^ state) * 277803737u;
    return (word >> 22u) ^ word;
}

float HashToFloat(uint hash)
{
    return float(hash) / 4294967296.0;
}

float RandomFloat(inout uint seed)
{
    seed = PCGHash(seed);
    return HashToFloat(seed);
}

float GoldenRatio1D(uint index)
{
    return fract(float(index) * 0.618033988749895);
}

float SpatiotemporalBlueNoise(uvec2 pixelCoord, uint frameIndex)
{
    uint x = pixelCoord.x & 1023u;
    uint y = pixelCoord.y & 1023u;
    uint morton = 0u;
    for (uint i = 0u; i < 10u; i++) {
        morton |= ((x & (1u << i)) << i) | ((y & (1u << i)) << (i + 1u));
    }
    float spatial = fract(float(morton) * 0.000000000000001);
    
    vec2 alpha = vec2(0.7548776662466927, 0.5698402909980532);
    vec2 r2 = fract(alpha * float(frameIndex));
    
    vec3 magic = vec3(0.06711056, 0.00583715, 52.9829189);
    float ign = fract(magic.z * fract(magic.x * float(pixelCoord.x) + magic.y * float(pixelCoord.y)));
    
    return fract(ign + r2.x + r2.y);
}

vec2 OwenScrambledSobol(uint pixelIndex, uint sampleIndex, uint frameIndex)
{
    vec2 u;
    uint i = sampleIndex;
    
    u.x = fract(float(bitfieldReverse(i)) / 4294967296.0);
    
    uint v = 0u;
    for (uint b = 0u; i != 0u; b++, i >>= 1u) {
        if ((i & 1u) != 0u) v ^= (1u << (31u - b));
    }
    u.y = fract(float(v) / 4294967296.0);
    
    vec2 stbn;
    stbn.x = SpatiotemporalBlueNoise(uvec2(pixelIndex % 1024u, pixelIndex / 1024u), frameIndex);
    stbn.y = SpatiotemporalBlueNoise(uvec2(pixelIndex % 1024u, pixelIndex / 1024u), frameIndex + 13u);
    
    return fract(u + stbn);
}

vec2 HaltonJitter(uint frameIndex)
{
    vec2 alpha = vec2(0.7548776662466927, 0.5698402909980532);
    return fract(alpha * float(frameIndex % 16u)) - 0.5;
}

bool ProjectToPreviousScreen(vec3 currWorldPos, float dx_offset, float dz_offset,
                             vec3 prevCamPos, vec3 prevCamFwd, vec3 prevCamRight, vec3 prevCamUp,
                             float screenW, float screenH, out vec2 prevPixelCoord)
{
    vec3 prevWorldPos = currWorldPos + vec3(dx_offset, 0.0, dz_offset);
    vec3 v = prevWorldPos - prevCamPos;
    float s = dot(v, prevCamFwd);
    if (s <= 0.0001)
    {
        prevPixelCoord = vec2(-1.0, -1.0);
        return false;
    }
    float fov = 60.0 * PI / 180.0;
    float tanHalfFov = tan(fov * 0.5);
    float aspectRatio = screenW / screenH;
    vec2 ndc = vec2(
        dot(v, prevCamRight) / s,
        dot(v, prevCamUp) / s
    );
    prevPixelCoord = vec2(
        0.5 * screenW * (1.0 + ndc.x / (aspectRatio * tanHalfFov)) - 0.5,
        0.5 * screenH * (1.0 - ndc.y / tanHalfFov) - 0.5
    );
    return (prevPixelCoord.x >= 0.0 && prevPixelCoord.x < screenW &&
            prevPixelCoord.y >= 0.0 && prevPixelCoord.y < screenH);
}

// ============================================================================
// 2. Ray-Voxel Intersection â€” Amanatides-Woo DDA
// ============================================================================

struct RayHit
{
    vec3 hitPos;
    vec3 hitNormal;
    uint blockType;
    uint blockState;
    float hitDist;
    bool hit;
    bool hitFluid;
    uint fluidType;
    float fluidDist;
    vec3 fluidPos;
    vec3 fluidNormal;
};

uint SampleWorld(ivec3 voxelCoord)
{
    voxelCoord.x -= int(WorldOffset.x);
    voxelCoord.z -= int(WorldOffset.y);

    if (voxelCoord.x < 0 || voxelCoord.x >= WORLD_WIDTH  ||
        voxelCoord.y < 0 || voxelCoord.y >= WORLD_HEIGHT ||
        voxelCoord.z < 0 || voxelCoord.z >= WORLD_DEPTH)
    {
        return 0u;
    }
    return texelFetch(WorldTexture, voxelCoord, 0).r;
}

bool SampleMacro(ivec3 macroCoord)
{
    macroCoord.x -= int(WorldOffset.x) / MACRO_CELL_SIZE;
    macroCoord.z -= int(WorldOffset.y) / MACRO_CELL_SIZE;

    if (macroCoord.x < 0 || macroCoord.x >= MACRO_WIDTH  ||
        macroCoord.y < 0 || macroCoord.y >= MACRO_HEIGHT ||
        macroCoord.z < 0 || macroCoord.z >= MACRO_DEPTH)
    {
        return false;
    }
    return texelFetch(MacroGrid, macroCoord, 0).r != 0u;
}

bool IntersectAABB(vec3 ro, vec3 rd, vec3 boxMin, vec3 boxMax, out float tHit, out vec3 normal)
{
    vec3 invDir = 1.0 / rd;
    vec3 t0 = (boxMin - ro) * invDir;
    vec3 t1 = (boxMax - ro) * invDir;
    vec3 tmin = min(t0, t1);
    vec3 tmax = max(t0, t1);
    
    float tNear = max(tmin.x, max(tmin.y, tmin.z));
    float tFar = min(tmax.x, min(tmax.y, tmax.z));
    
    if (tNear <= tFar && tFar > 0.0)
    {
        tHit = max(tNear, 0.0);
        if (tNear == tmin.x) normal = vec3(-sign(rd.x), 0.0, 0.0);
        else if (tNear == tmin.y) normal = vec3(0.0, -sign(rd.y), 0.0);
        else normal = vec3(0.0, 0.0, -sign(rd.z));
        return true;
    }
    return false;
}

bool IntersectSubVoxel(vec3 ro, vec3 rd, ivec3 mapPos, uint blockType, uint state, out float tHit, out vec3 normal)
{
    vec3 localRo = ro - vec3(mapPos);
    tHit = 1e6;
    normal = vec3(0.0, 0.0, 0.0);
    
    uint shape = BlockProperties[blockType].w;
    
    if (shape == 0u || shape == 7u || shape == 8u || shape == 9u)
    {
        return IntersectAABB(localRo, rd, vec3(0.0, 0.0, 0.0), vec3(1.0, 1.0, 1.0), tHit, normal);
    }
    
    if (shape == 1u) // Slab
    {
        vec3 bMin = (state == 1u) ? vec3(0.0, 0.5, 0.0) : vec3(0.0, 0.0, 0.0);
        vec3 bMax = (state == 1u) ? vec3(1.0, 1.0, 1.0) : vec3(1.0, 0.5, 1.0);
        return IntersectAABB(localRo, rd, bMin, bMax, tHit, normal);
    }
    
    if (shape == 2u) // Stair
    {
        vec3 baseMin = (state >= 4u) ? vec3(0.0, 0.5, 0.0) : vec3(0.0, 0.0, 0.0);
        vec3 baseMax = (state >= 4u) ? vec3(1.0, 1.0, 1.0) : vec3(1.0, 0.5, 1.0);
        
        uint dir = state & 3u;
        bool isTop = (state >= 4u);
        vec3 stepMin, stepMax;
        
        if (dir == 0u)
        {
            stepMin = isTop ? vec3(0.0, 0.0, 0.0) : vec3(0.0, 0.5, 0.0);
            stepMax = isTop ? vec3(1.0, 0.5, 0.5) : vec3(1.0, 1.0, 0.5);
        }
        else if (dir == 1u)
        {
            stepMin = isTop ? vec3(0.5, 0.0, 0.0) : vec3(0.5, 0.5, 0.0);
            stepMax = isTop ? vec3(1.0, 0.5, 1.0) : vec3(1.0, 1.0, 1.0);
        }
        else if (dir == 2u)
        {
            stepMin = isTop ? vec3(0.0, 0.0, 0.5) : vec3(0.0, 0.5, 0.5);
            stepMax = isTop ? vec3(1.0, 0.5, 1.0) : vec3(1.0, 1.0, 1.0);
        }
        else
        {
            stepMin = isTop ? vec3(0.0, 0.0, 0.0) : vec3(0.0, 0.5, 0.0);
            stepMax = isTop ? vec3(0.5, 0.5, 1.0) : vec3(0.5, 1.0, 1.0);
        }
        
        float t0, t1;
        vec3 n0, n1;
        bool h0 = IntersectAABB(localRo, rd, baseMin, baseMax, t0, n0);
        bool h1 = IntersectAABB(localRo, rd, stepMin, stepMax, t1, n1);
        
        if (h0 && h1)
        {
            if (t0 < t1) { tHit = t0; normal = n0; }
            else { tHit = t1; normal = n1; }
            return true;
        }
        if (h0) { tHit = t0; normal = n0; return true; }
        if (h1) { tHit = t1; normal = n1; return true; }
        return false;
    }
    
    if (shape == 3u) // Fence
    {
        float tMin = 1e6;
        vec3 norm = vec3(0.0, 0.0, 0.0);
        bool hitAny = false;
        
        float t; vec3 n;
        if (IntersectAABB(localRo, rd, vec3(0.375, 0.0, 0.375), vec3(0.625, 1.0, 0.625), t, n))
        {
            tMin = t; norm = n; hitAny = true;
        }
        
        uint nN = SampleWorld(mapPos + ivec3(0, 0, -1)) & 255u;
        if (nN != 0u && nN != 5u)
        {
            if (IntersectAABB(localRo, rd, vec3(0.375, 0.375, 0.0), vec3(0.625, 0.625, 0.375), t, n))
            {
                if (t < tMin) { tMin = t; norm = n; hitAny = true; }
            }
        }
        
        uint nS = SampleWorld(mapPos + ivec3(0, 0, 1)) & 255u;
        if (nS != 0u && nS != 5u)
        {
            if (IntersectAABB(localRo, rd, vec3(0.375, 0.375, 0.625), vec3(0.625, 0.625, 1.0), t, n))
            {
                if (t < tMin) { tMin = t; norm = n; hitAny = true; }
            }
        }
        
        uint nW = SampleWorld(mapPos + ivec3(-1, 0, 0)) & 255u;
        if (nW != 0u && nW != 5u)
        {
            if (IntersectAABB(localRo, rd, vec3(0.0, 0.375, 0.375), vec3(0.375, 0.625, 0.625), t, n))
            {
                if (t < tMin) { tMin = t; norm = n; hitAny = true; }
            }
        }
        
        uint nE = SampleWorld(mapPos + ivec3(1, 0, 0)) & 255u;
        if (nE != 0u && nE != 5u)
        {
            if (IntersectAABB(localRo, rd, vec3(0.625, 0.375, 0.375), vec3(1.0, 0.625, 0.625), t, n))
            {
                if (t < tMin) { tMin = t; norm = n; hitAny = true; }
            }
        }
        
        if (hitAny) { tHit = tMin; normal = norm; return true; }
        return false;
    }
    
    if (shape == 4u) // Wall
    {
        float tMin = 1e6;
        vec3 norm = vec3(0.0, 0.0, 0.0);
        bool hitAny = false;
        
        float t; vec3 n;
        if (IntersectAABB(localRo, rd, vec3(0.25, 0.0, 0.25), vec3(0.75, 1.0, 0.75), t, n))
        {
            tMin = t; norm = n; hitAny = true;
        }
        
        uint nN = SampleWorld(mapPos + ivec3(0, 0, -1)) & 255u;
        if (nN != 0u && nN != 5u)
        {
            if (IntersectAABB(localRo, rd, vec3(0.25, 0.0, 0.0), vec3(0.75, 0.85, 0.25), t, n))
            {
                if (t < tMin) { tMin = t; norm = n; hitAny = true; }
            }
        }
        
        uint nS = SampleWorld(mapPos + ivec3(0, 0, 1)) & 255u;
        if (nS != 0u && nS != 5u)
        {
            if (IntersectAABB(localRo, rd, vec3(0.25, 0.0, 0.75), vec3(0.75, 0.85, 1.0), t, n))
            {
                if (t < tMin) { tMin = t; norm = n; hitAny = true; }
            }
        }
        
        uint nW = SampleWorld(mapPos + ivec3(-1, 0, 0)) & 255u;
        if (nW != 0u && nW != 5u)
        {
            if (IntersectAABB(localRo, rd, vec3(0.0, 0.0, 0.25), vec3(0.25, 0.85, 0.75), t, n))
            {
                if (t < tMin) { tMin = t; norm = n; hitAny = true; }
            }
        }
        
        uint nE = SampleWorld(mapPos + ivec3(1, 0, 0)) & 255u;
        if (nE != 0u && nE != 5u)
        {
            if (IntersectAABB(localRo, rd, vec3(0.75, 0.0, 0.25), vec3(1.0, 0.85, 0.75), t, n))
            {
                if (t < tMin) { tMin = t; norm = n; hitAny = true; }
            }
        }
        
        if (hitAny) { tHit = tMin; normal = norm; return true; }
        return false;
    }
    
    if (shape == 5u) // Door
    {
        uint dir = state & 3u;
        bool isOpen = (state >= 4u);
        vec3 bMin, bMax;
        
        if (!isOpen)
        {
            if (dir == 0u) { bMin = vec3(0.0, 0.0, 0.0); bMax = vec3(1.0, 1.0, 0.1875); }
            else if (dir == 1u) { bMin = vec3(0.8125, 0.0, 0.0); bMax = vec3(1.0, 1.0, 1.0); }
            else if (dir == 2u) { bMin = vec3(0.0, 0.0, 0.8125); bMax = vec3(1.0, 1.0, 1.0); }
            else { bMin = vec3(0.0, 0.0, 0.0); bMax = vec3(0.1875, 1.0, 1.0); }
        }
        else
        {
            if (dir == 0u) { bMin = vec3(0.0, 0.0, 0.0); bMax = vec3(0.1875, 1.0, 1.0); }
            else if (dir == 1u) { bMin = vec3(0.0, 0.0, 0.0); bMax = vec3(1.0, 1.0, 0.1875); }
            else if (dir == 2u) { bMin = vec3(0.8125, 0.0, 0.0); bMax = vec3(1.0, 1.0, 1.0); }
            else { bMin = vec3(0.0, 0.0, 0.8125); bMax = vec3(1.0, 1.0, 1.0); }
        }
        return IntersectAABB(localRo, rd, bMin, bMax, tHit, normal);
    }
    
    if (shape == 6u) // Trapdoor
    {
        vec3 bMin, bMax;
        if (state == 0u) { bMin = vec3(0.0, 0.0, 0.0); bMax = vec3(1.0, 0.1875, 1.0); }
        else if (state == 1u) { bMin = vec3(0.0, 0.8125, 0.0); bMax = vec3(1.0, 1.0, 1.0); }
        else if (state == 2u) { bMin = vec3(0.0, 0.0, 0.0); bMax = vec3(1.0, 1.0, 0.1875); }
        else if (state == 3u) { bMin = vec3(0.8125, 0.0, 0.0); bMax = vec3(1.0, 1.0, 1.0); }
        else if (state == 4u) { bMin = vec3(0.0, 0.0, 0.8125); bMax = vec3(1.0, 1.0, 1.0); }
        else { bMin = vec3(0.0, 0.0, 0.0); bMax = vec3(0.1875, 1.0, 1.0); }
        return IntersectAABB(localRo, rd, bMin, bMax, tHit, normal);
    }

    if (shape == 10u) // Torch
    {
        vec3 bMin, bMax;
        if (state == 1u)
        {
            bMin = vec3(0.0, 0.2, 0.35);
            bMax = vec3(0.3, 0.8, 0.65);
        }
        else if (state == 2u)
        {
            bMin = vec3(0.7, 0.2, 0.35);
            bMax = vec3(1.0, 0.8, 0.65);
        }
        else if (state == 3u)
        {
            bMin = vec3(0.35, 0.2, 0.0);
            bMax = vec3(0.65, 0.8, 0.3);
        }
        else if (state == 4u)
        {
            bMin = vec3(0.35, 0.2, 0.7);
            bMax = vec3(0.65, 0.8, 1.0);
        }
        else
        {
            bMin = vec3(0.4375, 0.0, 0.4375);
            bMax = vec3(0.5625, 0.6, 0.5625);
        }
        return IntersectAABB(localRo, rd, bMin, bMax, tHit, normal);
    }
    
    return false;
}

void ComputeBlockUVAndSlice(uint blockType, uint blockState, vec3 hitPos, vec3 hitNormal, out vec2 uv, out int textureSlice)
{
    uvec4 props = BlockProperties[blockType];
    uint texTop = props.x;
    uint texBottom = props.y;
    uint texSides = props.z;
    uint shape = props.w;

    textureSlice = int(texSides);

    if (shape == 7u) // Log
    {
        uint rot = blockState & 3u;
        if (rot == 0u)
        {
            if (abs(hitNormal.y) > 0.5) textureSlice = int(texTop);
            else textureSlice = int(texSides);
        }
        else if (rot == 1u)
        {
            if (abs(hitNormal.x) > 0.5) textureSlice = int(texTop);
            else textureSlice = int(texSides);
        }
        else
        {
            if (abs(hitNormal.z) > 0.5) textureSlice = int(texTop);
            else textureSlice = int(texSides);
        }
    }
    else
    {
        if (hitNormal.y > 0.5)
            textureSlice = int(texTop);
        else if (hitNormal.y < -0.5)
            textureSlice = int(texBottom);
        else
            textureSlice = int(texSides);
    }

    vec3 absNormal = abs(hitNormal);

    if (blockType == 24u)
    {
        vec3 bMin, bMax;
        if (blockState == 1u) { bMin = vec3(0.0, 0.2, 0.35); bMax = vec3(0.3, 0.8, 0.65); }
        else if (blockState == 2u) { bMin = vec3(0.7, 0.2, 0.35); bMax = vec3(1.0, 0.8, 0.65); }
        else if (blockState == 3u) { bMin = vec3(0.35, 0.2, 0.0); bMax = vec3(0.65, 0.8, 0.3); }
        else if (blockState == 4u) { bMin = vec3(0.35, 0.2, 0.7); bMax = vec3(0.65, 0.8, 1.0); }
        else { bMin = vec3(0.4375, 0.0, 0.4375); bMax = vec3(0.5625, 0.6, 0.5625); }

        vec3 localHitPos = hitPos - floor(hitPos - hitNormal * 0.001);
        vec3 localHit = clamp((localHitPos - bMin) / (bMax - bMin + 1e-6), vec3(0.0), vec3(1.0));
        if (absNormal.x > 0.5)
        {
            float localU = hitNormal.x > 0.0 ? localHit.z : (1.0 - localHit.z);
            uv.x = 0.4375 + localU * 0.125;
            uv.y = 1.0 - localHit.y;
        }
        else if (absNormal.z > 0.5)
        {
            float localU = hitNormal.z > 0.0 ? (1.0 - localHit.x) : localHit.x;
            uv.x = 0.4375 + localU * 0.125;
            uv.y = 1.0 - localHit.y;
        }
        else if (hitNormal.y > 0.5)
        {
            uv.x = 0.4375 + localHit.x * 0.125;
            uv.y = localHit.z * 0.25;
        }
        else
        {
            uv.x = 0.4375 + localHit.x * 0.125;
            uv.y = 0.8 + localHit.z * 0.2;
        }
    }
    else
    {
        if (absNormal.x > 0.5)
        {
            uv.x = hitNormal.x > 0.0 ? fract(hitPos.z) : (1.0 - fract(hitPos.z));
            uv.y = 1.0 - fract(hitPos.y);
        }
        else if (absNormal.z > 0.5)
        {
            uv.x = hitNormal.z > 0.0 ? (1.0 - fract(hitPos.x)) : fract(hitPos.x);
            uv.y = 1.0 - fract(hitPos.y);
        }
        else
        {
            uv.x = fract(hitPos.x);
            uv.y = hitNormal.y > 0.0 ? fract(hitPos.z) : (1.0 - fract(hitPos.z));
        }
    }
}

float GetVoxelAlpha(uint blockType, uint blockState, vec3 hitPos, vec3 hitNormal)
{
    vec2 uv; int textureSlice;
    ComputeBlockUVAndSlice(blockType, blockState, hitPos, hitNormal, uv, textureSlice);
    return textureLod(BlockTextures, vec3(uv, float(textureSlice)), 0).a;
}

RayHit CastRay(vec3 origin, vec3 dir, bool isSpectator)
{
    RayHit result;
    result.hitPos    = vec3(0.0, 0.0, 0.0);
    result.hitNormal = vec3(0.0, 0.0, 0.0);
    result.blockType = 0u;
    result.hitDist   = 0.0;
    result.hit       = false;
    result.hitFluid  = false;
    result.fluidType = 0u;
    result.fluidDist = 0.0;
    result.fluidPos  = vec3(0,0,0);
    result.fluidNormal = vec3(0,0,0);

    vec3 safeDir;
    safeDir.x = (abs(dir.x) < 1e-8) ? 1e-8 : dir.x;
    safeDir.y = (abs(dir.y) < 1e-8) ? 1e-8 : dir.y;
    safeDir.z = (abs(dir.z) < 1e-8) ? 1e-8 : dir.z;

    vec3 invDir = 1.0 / safeDir;
    ivec3 mapPos = ivec3(floor(origin));

    ivec3 stepDir;
    stepDir.x = (safeDir.x >= 0.0) ? 1 : -1;
    stepDir.y = (safeDir.y >= 0.0) ? 1 : -1;
    stepDir.z = (safeDir.z >= 0.0) ? 1 : -1;

    vec3 mapPosF = vec3(mapPos);
    vec3 isPositiveDir = vec3(stepDir) * 0.5 + 0.5;
    vec3 tMax = mix(origin - mapPosF, mapPosF + 1.0 - origin, isPositiveDir) * abs(invDir);
    vec3 tDelta = abs(invDir);
    bool skipStart = isSpectator;

    for (int i = 0; i < MAX_RAY_STEPS; i++)
    {
        if (!skipStart)
        {
            uint rawVal = SampleWorld(mapPos);
            if (rawVal != 0u)
            {
                uint blockType = rawVal & 255u;
                uint blockState = (rawVal >> 8u) & 255u;
                float tHit;
                vec3 normal;
                if (IntersectSubVoxel(origin, dir, mapPos, blockType, blockState, tHit, normal))
                {
                    vec3 hitPos = origin + dir * tHit;
                    if (blockType == 5u || blockType == 24u)
                    {
                        float alpha = GetVoxelAlpha(blockType, blockState, hitPos, normal);
                        if (alpha >= 0.5)
                        {
                            result.hit = true;
                            result.blockType = blockType;
                            result.blockState = blockState;
                            result.hitDist = tHit;
                            result.hitPos = hitPos;
                            result.hitNormal = normal;
                            return result;
                        }
                    }
                    else
                    {
                        result.hit = true;
                        result.blockType = blockType;
                        result.blockState = blockState;
                        result.hitDist = tHit;
                        result.hitPos = hitPos;
                        result.hitNormal = normal;
                        return result;
                    }
                }
            }
        }
        skipStart = false;
        
        // Hierarchical DDA / Standard DDA step
        if (!SampleMacro(mapPos / MACRO_CELL_SIZE))
        {
            int distX = (stepDir.x > 0) ? (MACRO_CELL_SIZE - (mapPos.x % MACRO_CELL_SIZE)) : (mapPos.x % MACRO_CELL_SIZE + 1);
            int distY = (stepDir.y > 0) ? (MACRO_CELL_SIZE - (mapPos.y % MACRO_CELL_SIZE)) : (mapPos.y % MACRO_CELL_SIZE + 1);
            int distZ = (stepDir.z > 0) ? (MACRO_CELL_SIZE - (mapPos.z % MACRO_CELL_SIZE)) : (mapPos.z % MACRO_CELL_SIZE + 1);
            
            float tx = tMax.x + float(distX - 1) * tDelta.x;
            float ty = tMax.y + float(distY - 1) * tDelta.y;
            float tz = tMax.z + float(distZ - 1) * tDelta.z;
            
            float tHitMacro = min(tx, min(ty, tz)) + 0.0001;
            vec3 newPos = origin + dir * tHitMacro;
            mapPos = ivec3(floor(newPos));
            
            vec3 mapPosF = vec3(mapPos);
            tMax = mix(origin - mapPosF, mapPosF + 1.0 - origin, isPositiveDir) * abs(invDir);
        }
        else
        {
            if (tMax.x < tMax.y)
            {
                if (tMax.x < tMax.z) { mapPos.x += stepDir.x; tMax.x += tDelta.x; }
                else                 { mapPos.z += stepDir.z; tMax.z += tDelta.z; }
            }
            else
            {
                if (tMax.y < tMax.z) { mapPos.y += stepDir.y; tMax.y += tDelta.y; }
                else                 { mapPos.z += stepDir.z; tMax.z += tDelta.z; }
            }
        }
        
        if (mapPos.x < 0 || mapPos.x >= WORLD_WIDTH  ||
            mapPos.y < 0 || mapPos.y >= WORLD_HEIGHT ||
            mapPos.z < 0 || mapPos.z >= WORLD_DEPTH)
        {
            return result;
        }
    }
    return result;
}

float CastShadowRay(vec3 origin, vec3 dir, float maxDist)
{
    vec3 safeDir;
    safeDir.x = (abs(dir.x) < 1e-8) ? 1e-8 : dir.x;
    safeDir.y = (abs(dir.y) < 1e-8) ? 1e-8 : dir.y;
    safeDir.z = (abs(dir.z) < 1e-8) ? 1e-8 : dir.z;

    vec3 invDir = 1.0 / safeDir;
    ivec3 mapPos = ivec3(floor(origin));

    ivec3 stepDir;
    stepDir.x = (safeDir.x >= 0.0) ? 1 : -1;
    stepDir.y = (safeDir.y >= 0.0) ? 1 : -1;
    stepDir.z = (safeDir.z >= 0.0) ? 1 : -1;

    vec3 mapPosF = vec3(mapPos);
    vec3 isPositiveDir = vec3(stepDir) * 0.5 + 0.5;
    vec3 tMax = mix(origin - mapPosF, mapPosF + 1.0 - origin, isPositiveDir) * abs(invDir);
    vec3 tDelta = abs(invDir);
    float transmittance = 1.0;

    for (int i = 0; i < MAX_SHADOW_STEPS; i++)
    {
        float currentT;
        if (!SampleMacro(mapPos / MACRO_CELL_SIZE))
        {
            int distX = (stepDir.x > 0) ? (MACRO_CELL_SIZE - (mapPos.x % MACRO_CELL_SIZE)) : (mapPos.x % MACRO_CELL_SIZE + 1);
            int distY = (stepDir.y > 0) ? (MACRO_CELL_SIZE - (mapPos.y % MACRO_CELL_SIZE)) : (mapPos.y % MACRO_CELL_SIZE + 1);
            int distZ = (stepDir.z > 0) ? (MACRO_CELL_SIZE - (mapPos.z % MACRO_CELL_SIZE)) : (mapPos.z % MACRO_CELL_SIZE + 1);
            
            float tx = tMax.x + float(distX - 1) * tDelta.x;
            float ty = tMax.y + float(distY - 1) * tDelta.y;
            float tz = tMax.z + float(distZ - 1) * tDelta.z;
            
            float tHitMacro = min(tx, min(ty, tz)) + 0.0001;
            vec3 newPos = origin + dir * tHitMacro;
            mapPos = ivec3(floor(newPos));
            
            vec3 mapPosF = vec3(mapPos);
            tMax = mix(origin - mapPosF, mapPosF + 1.0 - origin, isPositiveDir) * abs(invDir);
            currentT = tHitMacro;
        }
        else
        {
            if (tMax.x < tMax.y)
            {
                if (tMax.x < tMax.z) { currentT = tMax.x; mapPos.x += stepDir.x; tMax.x += tDelta.x; }
                else                 { currentT = tMax.z; mapPos.z += stepDir.z; tMax.z += tDelta.z; }
            }
            else
            {
                if (tMax.y < tMax.z) { currentT = tMax.y; mapPos.y += stepDir.y; tMax.y += tDelta.y; }
                else                 { currentT = tMax.z; mapPos.z += stepDir.z; tMax.z += tDelta.z; }
            }
        }
        
        if (currentT > maxDist) return transmittance;
        
        if (mapPos.x < 0 || mapPos.x >= WORLD_WIDTH  ||
            mapPos.y < 0 || mapPos.y >= WORLD_HEIGHT ||
            mapPos.z < 0 || mapPos.z >= WORLD_DEPTH)
        {
            return transmittance;
        }
        
        uint rawVal = SampleWorld(mapPos);
        if (rawVal != 0u)
        {
            uint blockType = rawVal & 255u;
            uint blockState = (rawVal >> 8u) & 255u;
            float tHit;
            vec3 normal;
            if (IntersectSubVoxel(origin, dir, mapPos, blockType, blockState, tHit, normal))
            {
                if (currentT + tHit <= maxDist)
                {
                    if (blockType == 5u)
                    {
                        vec3 hitPos = origin + dir * tHit;
                        float alpha = GetVoxelAlpha(blockType, blockState, hitPos, normal);
                        if (alpha >= 0.5) transmittance *= 0.5;
                    }
                    else if (blockType == 24u)
                    {
                        transmittance *= 0.9;
                    }
                    else
                    {
                        return 0.0;
                    }
                    if (transmittance < 0.05) return 0.0;
                }
            }
        }
    }
    return transmittance;
}

vec3 GetSkyColor(vec3 dir, vec3 sunDir, float sunIntensity, vec3 moonDir,
                   float moonOpacity, float dayNightBlend, float moonPhase)
{
    float u = 0.5 + atan(dir.z, dir.x) / (2.0 * PI);
    float v = 0.5 - asin(clamp(dir.y, -1.0, 1.0)) / PI;
    vec2 skyUV = vec2(u, v);

    vec3 daySky   = textureLod(SkyboxDay, skyUV, 0).rgb;
    vec3 nightSky = textureLod(SkyboxNight, skyUV, 0).rgb;

    daySky = daySky * 0.9;
    daySky = max((daySky - 0.5) * 1.05 + 0.5, vec3(0.0));

    bool isHDR = (WorldOffset.w > 0.5);
    if (!isHDR)
    {
        daySky = clamp(daySky, vec3(0.0), vec3(1.0));
        nightSky = clamp(nightSky, vec3(0.0), vec3(1.0));
    }

    vec3 skyColor = mix(daySky, nightSky, dayNightBlend);

    float sunDot = dot(dir, sunDir);
    float sunDiskThreshold = cos(0.08 * PI / 180.0);
    if (sunDot > sunDiskThreshold)
    {
        skyColor = vec3(50.0, 45.0, 35.0) * sunIntensity;
    }

    if (sunDot > 0.0)
    {
        vec3 glow = vec3(8.0, 6.5, 4.0) * pow(sunDot, 500.0)
                  + vec3(2.0, 1.5, 1.0) * pow(sunDot, 40.0);
        skyColor += glow * sunIntensity;
    }

    const float moonRadiusRad = 2.0 * PI / 180.0;
    float moonDiskThreshold = cos(moonRadiusRad);
    float moonDot = dot(dir, moonDir);
    if (moonDot > moonDiskThreshold && moonOpacity > 0.001)
    {
        vec3 moonUp = abs(moonDir.y) < 0.999 ? vec3(0, 1, 0) : vec3(1, 0, 0);
        vec3 moonRight = normalize(cross(moonUp, moonDir));
        moonUp = normalize(cross(moonDir, moonRight));

        vec3 delta = normalize(dir) - moonDir;
        float moonU = dot(delta, moonRight);
        float moonV = dot(delta, moonUp);

        float moonAngularRadius = sqrt(1.0 - moonDiskThreshold * moonDiskThreshold);
        float texU = (moonU / moonAngularRadius) * 0.5 + 0.5;
        float texV = (moonV / moonAngularRadius) * 0.5 + 0.5;

        vec3 moonColor = textureLod(MoonTexture, vec2(texU, texV), 0).rgb;

        float cx = (texU - 0.5) * 2.0;
        float cy = (texV - 0.5) * 2.0;
        float cz = sqrt(max(0.0, 1.0 - cx * cx - cy * cy));
        vec3 moonNormal = vec3(cx, cy, cz);

        float phaseAngle = (moonPhase / 8.0) * 2.0 * PI;
        vec3 moonLightDir = vec3(sin(phaseAngle), 0.0, -cos(phaseAngle));

        float diffuse = dot(moonNormal, moonLightDir);
        float phaseMask = smoothstep(-0.1, 0.3, diffuse);

        if (moonPhase < 0.5 || moonPhase > 7.5)
        {
            phaseMask = 0.0;
        }

        vec3 litMoon = moonColor;
        vec3 darkMoon = skyColor * vec3(0.15, 0.15, 0.15) + moonColor * vec3(0.015, 0.015, 0.018);
        vec3 blendedMoonColor = mix(darkMoon, litMoon, phaseMask);

        float moonMask = smoothstep(moonDiskThreshold, moonDiskThreshold + 0.0002, moonDot);
        skyColor = mix(skyColor, blendedMoonColor, moonMask * moonOpacity);
    }

    return max(skyColor, vec3(0.0));
}

vec3 GetVoxelColor(uint blockType, uint blockState, vec3 hitPos, vec3 hitNormal, inout uint rngSeed, float hitDist)
{
    vec2 uv; int textureSlice;
    ComputeBlockUVAndSlice(blockType, blockState, hitPos, hitNormal, uv, textureSlice);

#if USE_RAY_CONES
    float coneAngle = 0.005; 
    float lod = max(0.0, log2(max(1.0, hitDist) * coneAngle * 16.0));
    vec3 texColor = textureLod(BlockTextures, vec3(uv, float(textureSlice)), lod).rgb;
#else
    vec3 texColor = textureLod(BlockTextures, vec3(uv, float(textureSlice)), 0).rgb;
#endif

    if (blockType == 5u)
    {
        float gray = dot(texColor, vec3(0.299, 0.587, 0.114));
        float variation = 0.85 + 0.3 * RandomFloat(rngSeed);
        vec3 leafGreen = vec3(0.12, 0.48, 0.08) * variation;
        texColor = gray * leafGreen;
    }
    else if (blockType == 1u)
    {
        if (hitNormal.y > 0.5)
        {
            float gray = dot(texColor, vec3(0.299, 0.587, 0.114));
            vec3 grassGreen = vec3(0.24, 0.58, 0.12);
            texColor = gray * grassGreen;
        }
        else if (abs(hitNormal.y) < 0.5)
        {
            float diff = max(max(texColor.r, texColor.g), texColor.b) - min(min(texColor.r, texColor.g), texColor.b);
            if (diff < 0.08 && texColor.g > 0.2)
            {
                float gray = dot(texColor, vec3(0.299, 0.587, 0.114));
                vec3 grassGreen = vec3(0.24, 0.58, 0.12);
                texColor = gray * grassGreen;
            }
        }
    }

    return texColor;
}

struct PBRSample
{
    vec3 tangentNormal;
    float ao;
    float edge;
    float height;
    float roughness;
    float metalness;
};

PBRSample SampleBlockPBR(uint blockType, uint blockState, vec3 hitPos, vec3 hitNormal, float hitDist)
{
    vec2 uv; int textureSlice;
    ComputeBlockUVAndSlice(blockType, blockState, hitPos, hitNormal, uv, textureSlice);

#if USE_MIPMAPPING_FOR_MATERIALS
    float coneAngle = 0.005;
    float lod = max(0.0, log2(max(1.0, hitDist) * coneAngle * 16.0));
    vec4 normalSample = textureLod(BlockNormalTextures, vec3(uv, float(textureSlice)), lod);
    vec4 aoSample = textureLod(BlockAoTextures, vec3(uv, float(textureSlice)), lod);
    vec4 edgeSample = textureLod(BlockEdgeTextures, vec3(uv, float(textureSlice)), lod);
    vec4 aoEdgeSample = vec4(aoSample.r, edgeSample.r, 0, 0);
    vec4 rhgsbmSample = textureLod(BlockRHGSBMTextures, vec3(uv, float(textureSlice)), lod);
#else
    vec4 normalSample = textureLod(BlockNormalTextures, vec3(uv, float(textureSlice)), 0);
    vec4 aoSample = textureLod(BlockAoTextures, vec3(uv, float(textureSlice)), 0);
    vec4 edgeSample = textureLod(BlockEdgeTextures, vec3(uv, float(textureSlice)), 0);
    vec4 aoEdgeSample = vec4(aoSample.r, edgeSample.r, 0, 0);
    vec4 rhgsbmSample = textureLod(BlockRHGSBMTextures, vec3(uv, float(textureSlice)), 0);
#endif

    PBRSample result;
    result.tangentNormal = (length(normalSample.rgb) < 0.05) ? vec3(0.0, 0.0, 1.0) : (normalSample.rgb * 2.0 - 1.0);
    result.ao = (aoEdgeSample.r < 0.01) ? 1.0 : aoEdgeSample.r;
    result.edge = aoEdgeSample.g;
    result.height = rhgsbmSample.r;
    result.roughness = (rhgsbmSample.g < 0.01) ? 0.8 : rhgsbmSample.g;
    result.metalness = rhgsbmSample.b;
    return result;
}

vec3 TransformBlockTangentNormal(vec3 tangentNormal, vec3 hitNormal)
{
    vec3 absNormal = abs(hitNormal);
    vec3 tangent, bitangent;
    if (absNormal.x > 0.5)
    {
        tangent = hitNormal.x > 0.0 ? vec3(0,0,1) : vec3(0,0,-1);
        bitangent = vec3(0,-1,0);
    }
    else if (absNormal.z > 0.5)
    {
        tangent = hitNormal.z > 0.0 ? vec3(-1,0,0) : vec3(1,0,0);
        bitangent = vec3(0,-1,0);
    }
    else
    {
        tangent = vec3(1,0,0);
        bitangent = hitNormal.y > 0.0 ? vec3(0,0,1) : vec3(0,0,-1);
    }
    vec3 bumpedNormal = tangent * tangentNormal.x + bitangent * tangentNormal.y + hitNormal * tangentNormal.z;
    return normalize(bumpedNormal);
}

vec3 CosineWeightedHemisphere(vec3 normal, inout uint seed)
{
    float r1 = RandomFloat(seed);
    float r2 = RandomFloat(seed);

    float phi = 2.0 * PI * r1;
    float cosTheta = sqrt(1.0 - r2);
    float sinTheta = sqrt(r2);

    vec3 w = normal;
    vec3 tangent = abs(w.x) > 0.9 ? vec3(0, 1, 0) : vec3(1, 0, 0);
    vec3 u = normalize(cross(tangent, w));
    vec3 v = cross(w, u);

    vec3 direction = u * (cos(phi) * sinTheta) + v * (sin(phi) * sinTheta) + w * cosTheta;
    return normalize(direction);
}

vec3 ACESFilmic(vec3 x)
{
    float a = 2.51;
    float b = 0.03;
    float c = 2.43;
    float d = 0.59;
    float e = 0.14;
    return clamp((x * (a * x + b)) / (x * (c * x + d) + e), vec3(0.0), vec3(1.0));
}

float Luminance(vec3 c)
{
    return dot(c, vec3(0.2126, 0.7152, 0.0722));
}

struct Material
{
    vec3 albedo;
    float roughness;
    float metalness;
    vec3 emissive;
    vec3 worldNormal;
    float ao;
    float edge;
    float height;
};

Material GetMaterial(uint blockType, uint blockState, vec3 hitPos, vec3 hitNormal, inout uint rngSeed, float hitDist)
{
    Material mat;
    vec3 col = GetVoxelColor(blockType, blockState, hitPos, hitNormal, rngSeed, hitDist);
    mat.albedo = col;

    PBRSample pbr = SampleBlockPBR(blockType, blockState, hitPos, hitNormal, hitDist);
    mat.roughness = pbr.roughness;
    mat.metalness = pbr.metalness;
    mat.ao = pbr.ao;
    mat.edge = pbr.edge;
    mat.height = pbr.height;
    mat.worldNormal = TransformBlockTangentNormal(pbr.tangentNormal, hitNormal);
    mat.emissive = vec3(0.0, 0.0, 0.0);
    
    if (blockType == 13u) // Fire
    {
        mat.roughness = 1.0;
        mat.emissive = vec3(15.0, 6.0, 1.5);
    }
    else if (blockType == 24u) // Torch
    {
        float localY = hitPos.y - floor(hitPos.y);
        bool isWall = (blockState >= 1u && blockState <= 4u);
        bool isFlame = isWall ? (localY > 0.55) : (localY > 0.4);
        if (isFlame)
        {
            mat.roughness = 1.0;
            mat.emissive = vec3(240.0, 100.0, 20.0);
        }
        else
        {
            mat.emissive = vec3(0.0, 0.0, 0.0);
        }
    }
    else if (blockType == 34u) // Lava
    {
        mat.roughness = 0.9;
        mat.emissive = vec3(15.0, 5.0, 0.5);
    }
    else if (blockType == 69u) // OrangeSulphur
    {
        mat.emissive = vec3(2.5, 1.0, 0.0);
    }
    else if (blockType == 76u) // RedSulphur
    {
        mat.emissive = vec3(2.5, 0.0, 0.0);
    }
    else if (blockType == 82u) // YellowSulphur
    {
        mat.emissive = vec3(2.0, 2.0, 0.0);
    }
    
    return mat;
}

vec3 EvaluatePBR(vec3 N, vec3 V, vec3 L, vec3 albedo, float roughness, float metalness)
{
    vec3 H = normalize(V + L);
    float NdotL = max(0.0, dot(N, L));
    float NdotV = max(1e-5, dot(N, V));
    float NdotH = max(0.0, dot(N, H));
    float VdotH = max(0.0, dot(V, H));
    
    vec3 F0 = mix(vec3(0.04, 0.04, 0.04), albedo, metalness);
    
    float alpha = roughness * roughness;
    float alpha2 = max(1e-4, alpha * alpha);
    float denom = NdotH * NdotH * (alpha2 - 1.0) + 1.0;
    float D = alpha2 / (PI * denom * denom + 1e-5);
    
    vec3 F = F0 + (1.0 - F0) * pow(max(0.0, 1.0 - VdotH), 5.0);
    
    float lambdaV = NdotL * sqrt((-NdotV * alpha2 + NdotV) * NdotV + alpha2);
    float lambdaL = NdotV * sqrt((-NdotL * alpha2 + NdotL) * NdotL + alpha2);
    float G = 0.5 / max(lambdaV + lambdaL, 1e-5);
    
    vec3 specular = D * F * G;
    
    float E_ss = exp(-roughness * 1.5) * 0.5 + 0.5;
    vec3 F_avg = F0 + (1.0 - F0) * 0.047619;
    vec3 fms = (F_avg * F_avg * E_ss) / (1.0 - F_avg * (1.0 - E_ss));
    vec3 energyComp = 1.0 + fms * (1.0 / E_ss - 1.0) * alpha;
    
    specular *= energyComp;
    
    float fd90 = 0.5 + 2.0 * VdotH * VdotH * roughness;
    float lightScatter = 1.0 + (fd90 - 1.0) * pow(max(0.0, 1.0 - NdotL), 5.0);
    float viewScatter = 1.0 + (fd90 - 1.0) * pow(max(0.0, 1.0 - NdotV), 5.0);
    vec3 diffuse = (1.0 - F) * (1.0 - metalness) * (albedo / PI) * lightScatter * viewScatter;
    
    return (diffuse + specular) * NdotL;
}

vec3 SampleGGXVNDF(vec3 N, vec3 V, float roughness, float u1, float u2)
{
    vec3 up = abs(N.z) < 0.999 ? vec3(0, 0, 1) : vec3(1, 0, 0);
    vec3 T = normalize(cross(up, N));
    vec3 B = cross(N, T);

    vec3 Ve = vec3(dot(V, T), dot(V, B), dot(V, N));
    if (Ve.z < 0.0) Ve = -Ve;

    float alpha = roughness * roughness;

    vec3 Vh = normalize(vec3(alpha * Ve.x, alpha * Ve.y, Ve.z));

    float lensq = Vh.x * Vh.x + Vh.y * Vh.y;
    vec3 T1 = lensq > 0.0 ? vec3(-Vh.y, Vh.x, 0.0) * inversesqrt(lensq) : vec3(1.0, 0.0, 0.0);
    vec3 T2 = cross(Vh, T1);

    float r = sqrt(u1);
    float phi = 2.0 * PI * u2;
    float t1 = r * cos(phi);
    float t2 = r * sin(phi);
    float s = 0.5 * (1.0 + Vh.z);
    t2 = (1.0 - s) * sqrt(max(0.0, 1.0 - t1 * t1)) + s * t2;

    vec3 Nh = t1 * T1 + t2 * T2 + sqrt(max(0.0, 1.0 - t1 * t1 - t2 * t2)) * Vh;

    vec3 Ne = normalize(vec3(alpha * Nh.x, alpha * Nh.y, max(0.0, Nh.z)));

    vec3 H = Ne.x * T + Ne.y * B + Ne.z * N;

    return normalize(reflect(-V, H));
}

struct Reservoir
{
    vec3 dir;
    vec3 radiance;
    float wSum;
    float M;
    float W;
    float age;
};

void CombineReservoirs(inout Reservoir dest, Reservoir src, float targetPDF, float randomVal)
{
    float weight = targetPDF * src.W * src.M;
    dest.wSum += weight;
    dest.M += src.M;
    if (randomVal * dest.wSum < weight)
    {
        dest.dir = src.dir;
        dest.radiance = src.radiance;
        dest.age = src.age;
    }
}

float CastShadowRayFast(vec3 origin, vec3 dir, float maxDist);

#include "renderers/compute/Liquids.glsli"
#include "renderers/compute/Fluids.glsli"
#include "renderers/compute/Photons.glsli"

float CastShadowRayFast(vec3 origin, vec3 dir, float maxDist)
{
    vec3 safeDir;
    safeDir.x = (abs(dir.x) < 1e-8) ? 1e-8 : dir.x;
    safeDir.y = (abs(dir.y) < 1e-8) ? 1e-8 : dir.y;
    safeDir.z = (abs(dir.z) < 1e-8) ? 1e-8 : dir.z;

    vec3 invDir = 1.0 / safeDir;
    ivec3 mapPos = ivec3(floor(origin));

    ivec3 stepDir;
    stepDir.x = (safeDir.x >= 0.0) ? 1 : -1;
    stepDir.y = (safeDir.y >= 0.0) ? 1 : -1;
    stepDir.z = (safeDir.z >= 0.0) ? 1 : -1;

    vec3 mapPosF = vec3(mapPos);
    vec3 isPositiveDir = vec3(stepDir) * 0.5 + 0.5;
    vec3 tMax = mix(origin - mapPosF, mapPosF + 1.0 - origin, isPositiveDir) * abs(invDir);
    vec3 tDelta = abs(invDir);
    float transmittance = 1.0;

    for (int i = 0; i < 32; i++)
    {
        float currentT;
        if (tMax.x < tMax.y)
        {
            if (tMax.x < tMax.z)
            {
                currentT  = tMax.x;
                mapPos.x += stepDir.x;
                tMax.x   += tDelta.x;
            }
            else
            {
                currentT  = tMax.z;
                mapPos.z += stepDir.z;
                tMax.z   += tDelta.z;
            }
        }
        else
        {
            if (tMax.y < tMax.z)
            {
                currentT  = tMax.y;
                mapPos.y += stepDir.y;
                tMax.y   += tDelta.y;
            }
            else
            {
                currentT  = tMax.z;
                mapPos.z += stepDir.z;
                tMax.z   += tDelta.z;
            }
        }

        if (currentT > maxDist) return transmittance;

        if (mapPos.x < 0 || mapPos.x >= WORLD_WIDTH  ||
            mapPos.y < 0 || mapPos.y >= WORLD_HEIGHT ||
            mapPos.z < 0 || mapPos.z >= WORLD_DEPTH)
        {
            return transmittance;
        }

        uint rawVal = SampleWorld(mapPos);
        if (rawVal != 0u)
        {
            uint blockType = rawVal & 255u;
            uint blockState = (rawVal >> 8u) & 255u;
            float tHit; vec3 normal;
            if (IntersectSubVoxel(origin, dir, mapPos, blockType, blockState, tHit, normal))
            {
                if (currentT + tHit <= maxDist)
                {
                    if (blockType == 5u)
                    {
                        vec3 hitPos = origin + dir * tHit;
                        float alpha = GetVoxelAlpha(blockType, blockState, hitPos, normal);
                        if (alpha >= 0.5) transmittance *= 0.5;
                    }
                    else if (blockType == 24u)
                    {
                        transmittance *= 0.9;
                    }
                    else
                    {
                        return 0.0;
                    }

                    if (transmittance < 0.05) return 0.0;
                }
            }
        }
    }
    return transmittance;
}

vec2 OctEncode(vec3 v)
{
    float l1norm = abs(v.x) + abs(v.y) + abs(v.z);
    vec2 result = v.xy * (1.0 / l1norm);
    if (v.z < 0.0)
    {
        result = (1.0 - abs(result.yx)) * vec2(result.x >= 0.0 ? 1.0 : -1.0, result.y >= 0.0 ? 1.0 : -1.0);
    }
    return result;
}

vec3 OctDecode(vec2 e)
{
    vec3 v = vec3(e, 1.0 - abs(e.x) - abs(e.y));
    if (v.z < 0.0)
    {
        v.xy = (1.0 - abs(v.yx)) * vec2(v.x >= 0.0 ? 1.0 : -1.0, v.y >= 0.0 ? 1.0 : -1.0);
    }
    return normalize(v);
}

Reservoir LoadReservoir(uvec2 pixelCoord)
{
    vec4 resA = textureLod(PrevReservoirA, vec2(pixelCoord), 0);
    vec4 resB = textureLod(PrevReservoirB, vec2(pixelCoord), 0);
    
    Reservoir r;
    r.dir = OctDecode(resA.xy);
    r.wSum = resA.z;
    r.M = resA.w;
    r.radiance = resB.xyz;
    r.W = resB.w;
    r.age = 0.0;
    return r;
}

void SaveReservoir(uvec2 pixelCoord, Reservoir r)
{
    vec2 octDir = OctEncode(r.dir);
    imageStore(CurrentReservoirA, ivec2(pixelCoord), vec4(octDir, r.wSum, r.M));
    imageStore(CurrentReservoirB, ivec2(pixelCoord), vec4(r.radiance, r.W));
}

vec3 GetRayDirection(uvec2 coord, float screenW, float screenH, vec3 camFwd, vec3 camRight, vec3 camUp)
{
    if (PanoramaParams.x > 0.5)
    {
        float u = (float(coord.x) + 0.5) / screenW;
        float v = (float(coord.y) + 0.5) / screenH;
        float theta = u * 2.0 * PI;
        float phi = (0.5 - v) * PI;
        return vec3(cos(phi) * sin(theta), sin(phi), cos(phi) * cos(theta));
    }

    float fov = 60.0 * PI / 180.0;
    float tanHalfFov = tan(fov * 0.5);
    float aspectRatio = screenW / screenH;
    vec2 ndc = vec2(
        (2.0 * (float(coord.x) + 0.5) / screenW - 1.0) * aspectRatio * tanHalfFov,
        (1.0 - 2.0 * (float(coord.y) + 0.5) / screenH) * tanHalfFov
    );
    return normalize(camFwd + camRight * ndc.x + camUp * ndc.y);
}

void main()
{
    uvec2 pixelCoord = gl_GlobalInvocationID.xy;
    float screenW = ScreenSize.x;
    float screenH = ScreenSize.y;

    if (pixelCoord.x >= uint(screenW) || pixelCoord.y >= uint(screenH))
        return;

    vec3 camPos     = CameraPosition.xyz;
    float frameIndex = CameraPosition.w;
    vec3 camFwd     = CameraForward.xyz;
    float accumCount = CameraForward.w;
    vec3 camRight   = CameraRight.xyz;
    vec3 camUp      = CameraUp.xyz;
    float isSpectator = CameraUp.w;

    float dayNightBlend = ScreenSize.w;
    vec3 sunDir        = normalize(SunDirection.xyz);
    float sunIntensity  = SunDirection.w;
    vec3 moonDir       = normalize(MoonDirection.xyz);
    float moonOpacity   = MoonDirection.w;
    float moonPhase     = WorldOffset.z;

    uint rngSeed = pixelCoord.x + pixelCoord.y * 65536u + uint(frameIndex) * 719393u;
    rngSeed = PCGHash(rngSeed);

    vec2 jitter = HaltonJitter(uint(frameIndex));

    float fov = 60.0 * PI / 180.0;
    float tanHalfFov = tan(fov * 0.5);
    float aspectRatio = screenW / screenH;

    vec2 ndc = vec2(
        (2.0 * (float(pixelCoord.x) + 0.5 + jitter.x) / screenW - 1.0) * aspectRatio * tanHalfFov,
        (1.0 - 2.0 * (float(pixelCoord.y) + 0.5 + jitter.y) / screenH) * tanHalfFov
    );

    vec3 rayDir = normalize(camFwd + camRight * ndc.x + camUp * ndc.y);
    vec3 rayOrigin = camPos;

    vec3 accumColor = vec3(0, 0, 0);
    vec3 throughput = vec3(1, 1, 1);

    vec3 firstHitNormal = vec3(0, 0, 0);
    float firstHitDist   = 1e6;

    bool isSpectatorMode = (isSpectator > 0.5);

    RayHit hit = CastRay(rayOrigin, rayDir, isSpectatorMode);

    firstHitNormal = hit.hit ? hit.hitNormal : vec3(0.0, 0.0, 0.0);
    firstHitDist   = hit.hit ? hit.hitDist   : 1e6;

    vec3 prevCamPos   = PrevCameraPosition.xyz;
    float dx_offset    = PrevCameraPosition.w;
    vec3 prevCamFwd   = PrevCameraForward.xyz;
    float dz_offset    = PrevCameraForward.w;
    vec3 prevCamRight = PrevCameraRight.xyz;
    vec3 prevCamUp    = PrevCameraUp.xyz;

    vec3 currentHitWorldPos = hit.hit ? (camPos + rayDir * firstHitDist) : (camPos + rayDir * 1000.0);

    vec2 prevPixelCoord;
    bool hasPrevPixel = (PanoramaParams.x > 0.5) ? false : ProjectToPreviousScreen(currentHitWorldPos, dx_offset, dz_offset,
                                                prevCamPos, prevCamFwd, prevCamRight, prevCamUp,
                                                screenW, screenH, prevPixelCoord);

    if (hasPrevPixel) {
        vec2 currentPixelCoord = vec2(pixelCoord);
        vec2 velocity = (currentPixelCoord - prevPixelCoord) / vec2(screenW, screenH);
        imageStore(MotionVectorBuffer, ivec2(pixelCoord), vec4(velocity, 0.0, 0.0));
    } else {
        imageStore(MotionVectorBuffer, ivec2(pixelCoord), vec4(0.0));
    }

    vec4 prevND = vec4(0.0);
    vec3 prevNormal = vec3(0.0);
    float prevDepth = 0.0;
    imageStore(DlssDepthBuffer, ivec2(pixelCoord), vec4(firstHitDist, 0.0, 0.0, 0.0));
    bool prevIsSky = true;

    if (hasPrevPixel)
    {
        prevND = imageLoad(NormalDepthBuffer, ivec2(prevPixelCoord));
        prevNormal = prevND.xyz;
        prevDepth = prevND.w;
        prevIsSky = (dot(prevNormal, prevNormal) < 0.01);
    }

    bool currentIsSky = !hit.hit;
    bool geometryChanged = false;

    if (!hasPrevPixel)
    {
        geometryChanged = true;
    }
    else
    {
        if (currentIsSky != prevIsSky)
        {
            geometryChanged = true;
        }
        else if (!currentIsSky)
        {
            if (dot(firstHitNormal, prevNormal) < 0.85)
            {
                geometryChanged = true;
            }
            else
            {
                vec3 prevWorldPos = currentHitWorldPos + vec3(dx_offset, 0.0, dz_offset);
                float currentDistInPrevFrame = length(prevWorldPos - prevCamPos);
                float depthDiff = abs(currentDistInPrevFrame - prevDepth);
                if (depthDiff > (0.15 + currentDistInPrevFrame * 0.03))
                    geometryChanged = true;
            }
        }
    }

    Reservoir r;
    r.dir = vec3(0, 0, 0);
    r.radiance = vec3(0, 0, 0);
    r.wSum = 0.0;
    r.M = 0.0;
    r.W = 0.0;
    r.age = 0.0;

    if (!hit.hit)
    {
        accumColor = GetSkyColor(rayDir, sunDir, sunIntensity, moonDir,
                                 moonOpacity, dayNightBlend, moonPhase);
        SaveReservoir(pixelCoord, r);
    }
    else
    {
        Material mat = GetMaterial(hit.blockType, hit.blockState, hit.hitPos, hit.hitNormal, rngSeed, hit.hitDist);
        vec3 shadingNormal = mat.worldNormal;

        vec3 directLight = mat.emissive;
        vec3 V = -rayDir;

        float NdotSun = dot(shadingNormal, sunDir);
        if (NdotSun > 0.0 && sunIntensity > 0.001)
        {
            vec3 shadowOrigin = hit.hitPos + hit.hitNormal * 0.001;
            float sunTrans = CastShadowRay(shadowOrigin, sunDir, 512.0);
            if (sunTrans > 0.01)
            {
                vec3 sunColor = CreateSunSpectrum(1.0).visible;
                vec3 pbrColor = EvaluatePBR(shadingNormal, V, sunDir, mat.albedo, mat.roughness, mat.metalness);
                directLight += pbrColor * sunColor * sunIntensity * sunTrans * mat.ao;
            }
        }

        float NdotMoon = dot(shadingNormal, moonDir);
        if (NdotMoon > 0.0 && moonOpacity > 0.001)
        {
            vec3 shadowOrigin = hit.hitPos + hit.hitNormal * 0.001;
            float moonTrans = CastShadowRay(shadowOrigin, moonDir, 512.0);
            if (moonTrans > 0.01)
            {
                vec3 moonColor = vec3(0.5, 0.6, 0.8);
                vec3 pbrColor = EvaluatePBR(shadingNormal, V, moonDir, mat.albedo, mat.roughness, mat.metalness);
                directLight += pbrColor * moonColor * moonOpacity * 0.15 * moonTrans * mat.ao;
            }
        }

        {
            vec3 probeOrigin = hit.hitPos + hit.hitNormal * 0.001;
            vec3 upDir = vec3(0, 1, 0);
            float skyTrans = CastShadowRay(probeOrigin, upDir, 512.0);
            if (skyTrans > 0.01)
            {
                vec3 dayAmbient   = vec3(0.6, 0.7, 1.0);
                vec3 nightAmbient = vec3(0.02, 0.02, 0.05);
                vec3 ambientColor = 0.08 * mix(dayAmbient, nightAmbient, dayNightBlend) * skyTrans;
                directLight += mat.albedo * ambientColor * mat.ao;
            }
        }

        vec3 F0 = mix(vec3(0.04, 0.04, 0.04), mat.albedo, mat.metalness);
        vec3 F = F0 + (1.0 - F0) * pow(max(0.0, 1.0 - dot(V, hit.hitNormal)), 5.0);
        float specChance = clamp(max(F.x, max(F.y, F.z)), 0.04, 0.9);

        if (RandomFloat(rngSeed) < specChance)
        {
            vec3 specDir = SampleGGXVNDF(hit.hitNormal, V, mat.roughness, RandomFloat(rngSeed), RandomFloat(rngSeed));
            if (dot(specDir, hit.hitNormal) < 0.0)
                specDir = CosineWeightedHemisphere(hit.hitNormal, rngSeed);

            vec3 specThroughput = F / specChance;
            vec3 specOrigin = hit.hitPos + hit.hitNormal * 0.002;
            
            vec3 specRadiance = vec3(0, 0, 0);

            for (int specBounce = 1; specBounce < MAX_BOUNCES; specBounce++)
            {
                RayHit specHit = CastRay(specOrigin, specDir, false);
                if (!specHit.hit)
                {
                    vec3 sky = GetSkyColor(specDir, sunDir, sunIntensity, moonDir,
                                             moonOpacity, dayNightBlend, moonPhase);
                    float maxSky = max(sky.x, max(sky.y, sky.z));
                    if (maxSky > 10.0) sky *= 10.0 / maxSky;
                    specRadiance += specThroughput * sky;
                    break;
                }

                Material sMat = GetMaterial(specHit.blockType, specHit.blockState, specHit.hitPos, specHit.hitNormal, rngSeed, specHit.hitDist);
                specRadiance += specThroughput * sMat.emissive;
                vec3 sShadingNormal = sMat.worldNormal;

                float sNdotSun = dot(sShadingNormal, sunDir);
                if (sNdotSun > 0.0 && sunIntensity > 0.001)
                {
                    vec3 shadowOrigin = specHit.hitPos + specHit.hitNormal * 0.001;
                    float sunTrans = CastShadowRay(shadowOrigin, sunDir, 512.0);
                    if (sunTrans > 0.01)
                    {
                        vec3 sunColor = CreateSunSpectrum(1.0).visible;
                        vec3 pbrColor = EvaluatePBR(sShadingNormal, -specDir, sunDir, sMat.albedo, sMat.roughness, sMat.metalness);
                        specRadiance += specThroughput * pbrColor * sunColor * sunIntensity * sunTrans * sMat.ao;
                    }
                }

                float sNdotMoon = dot(sShadingNormal, moonDir);
                if (sNdotMoon > 0.0 && moonOpacity > 0.001)
                {
                    vec3 shadowOrigin = specHit.hitPos + specHit.hitNormal * 0.001;
                    float moonTrans = CastShadowRay(shadowOrigin, moonDir, 512.0);
                    if (moonTrans > 0.01)
                    {
                        vec3 moonColor = vec3(0.5, 0.6, 0.8);
                        vec3 pbrColor = EvaluatePBR(sShadingNormal, -specDir, moonDir, sMat.albedo, sMat.roughness, sMat.metalness);
                        specRadiance += specThroughput * pbrColor * moonColor * moonOpacity * 0.15 * moonTrans * sMat.ao;
                    }
                }

                float maxT = max(specThroughput.x, max(specThroughput.y, specThroughput.z));
                float survivalProb = clamp(maxT, 0.15, 0.95);
                if (RandomFloat(rngSeed) > survivalProb)
                    break;
                specThroughput /= survivalProb;

                vec3 sF0 = mix(vec3(0.04, 0.04, 0.04), sMat.albedo, sMat.metalness);
                vec3 sF = sF0 + (1.0 - sF0) * pow(max(0.0, 1.0 - dot(-specDir, specHit.hitNormal)), 5.0);
                float sSpecChance = clamp(max(sF.x, max(sF.y, sF.z)), 0.04, 0.9);

                vec3 nextSpecDir;
                if (RandomFloat(rngSeed) < sSpecChance)
                {
                    nextSpecDir = SampleGGXVNDF(specHit.hitNormal, -specDir, sMat.roughness, RandomFloat(rngSeed), RandomFloat(rngSeed));
                    specThroughput *= sF / sSpecChance;
                }
                else
                {
                    nextSpecDir = CosineWeightedHemisphere(specHit.hitNormal, rngSeed);
                    specThroughput *= sMat.albedo * (1.0 - sF) * (1.0 - sMat.metalness) / (1.0 - sSpecChance);
                }

                if (dot(nextSpecDir, specHit.hitNormal) < 0.0)
                    nextSpecDir = CosineWeightedHemisphere(specHit.hitNormal, rngSeed);

                specOrigin = specHit.hitPos + specHit.hitNormal * 0.002;
                specDir = nextSpecDir;
            }

            accumColor = directLight + specRadiance;
            SaveReservoir(pixelCoord, r);
        }
        else
        {
            vec3 diffuseDir = CosineWeightedHemisphere(hit.hitNormal, rngSeed);
            vec3 diffThroughput = vec3(1.0, 1.0, 1.0);
            vec3 diffOrigin = hit.hitPos + hit.hitNormal * 0.002;
            vec3 indirectRadiance = vec3(0, 0, 0);

            for (int diffBounce = 1; diffBounce < MAX_BOUNCES; diffBounce++)
            {
                RayHit diffHit = CastRay(diffOrigin, diffuseDir, false);
                if (!diffHit.hit)
                {
                    vec3 sky = GetSkyColor(diffuseDir, sunDir, sunIntensity, moonDir,
                                             moonOpacity, dayNightBlend, moonPhase);
                    float maxSky = max(sky.x, max(sky.y, sky.z));
                    if (maxSky > 10.0) sky *= 10.0 / maxSky;
                    indirectRadiance += diffThroughput * sky;
                    break;
                }

                Material dMat = GetMaterial(diffHit.blockType, diffHit.blockState, diffHit.hitPos, diffHit.hitNormal, rngSeed, diffHit.hitDist);
                indirectRadiance += diffThroughput * dMat.emissive;
                vec3 dShadingNormal = dMat.worldNormal;

                float dNdotSun = dot(dShadingNormal, sunDir);
                if (dNdotSun > 0.0 && sunIntensity > 0.001)
                {
                    vec3 shadowOrigin = diffHit.hitPos + diffHit.hitNormal * 0.001;
                    float sunTrans = CastShadowRay(shadowOrigin, sunDir, 512.0);
                    if (sunTrans > 0.01)
                    {
                        vec3 sunColor = CreateSunSpectrum(1.0).visible;
                        vec3 pbrColor = EvaluatePBR(dShadingNormal, -diffuseDir, sunDir, dMat.albedo, dMat.roughness, dMat.metalness);
                        indirectRadiance += diffThroughput * pbrColor * sunColor * sunIntensity * sunTrans * dMat.ao;
                    }
                }

                float dNdotMoon = dot(dShadingNormal, moonDir);
                if (dNdotMoon > 0.0 && moonOpacity > 0.001)
                {
                    vec3 shadowOrigin = diffHit.hitPos + diffHit.hitNormal * 0.001;
                    float moonTrans = CastShadowRay(shadowOrigin, moonDir, 512.0);
                    if (moonTrans > 0.01)
                    {
                        vec3 moonColor = vec3(0.5, 0.6, 0.8);
                        vec3 pbrColor = EvaluatePBR(dShadingNormal, -diffuseDir, moonDir, dMat.albedo, dMat.roughness, dMat.metalness);
                        indirectRadiance += diffThroughput * pbrColor * moonColor * moonOpacity * 0.15 * moonTrans * dMat.ao;
                    }
                }

                float maxT = max(diffThroughput.x, max(diffThroughput.y, diffThroughput.z));
                float survivalProb = clamp(maxT, 0.15, 0.95);
                if (RandomFloat(rngSeed) > survivalProb)
                    break;
                diffThroughput /= survivalProb;

                vec3 dF0 = mix(vec3(0.04, 0.04, 0.04), dMat.albedo, dMat.metalness);
                vec3 dF = dF0 + (1.0 - dF0) * pow(max(0.0, 1.0 - dot(-diffuseDir, diffHit.hitNormal)), 5.0);
                float dSpecChance = clamp(max(dF.x, max(dF.y, dF.z)), 0.04, 0.9);

                vec3 nextDiffDir;
                if (RandomFloat(rngSeed) < dSpecChance)
                {
                    nextDiffDir = SampleGGXVNDF(diffHit.hitNormal, -diffuseDir, dMat.roughness, RandomFloat(rngSeed), RandomFloat(rngSeed));
                    diffThroughput *= dF / dSpecChance;
                }
                else
                {
                    nextDiffDir = CosineWeightedHemisphere(diffHit.hitNormal, rngSeed);
                    diffThroughput *= dMat.albedo * (1.0 - dF) * (1.0 - dMat.metalness) / (1.0 - dSpecChance);
                }

                if (dot(nextDiffDir, diffHit.hitNormal) < 0.0)
                    nextDiffDir = CosineWeightedHemisphere(diffHit.hitNormal, rngSeed);

                diffOrigin = diffHit.hitPos + diffHit.hitNormal * 0.002;
                diffuseDir = nextDiffDir;
            }

            float p_hat = Luminance(indirectRadiance * mat.albedo);
            Reservoir r_initial;
            r_initial.dir = diffuseDir;
            r_initial.radiance = indirectRadiance;
            r_initial.M = 1.0;
            r_initial.wSum = p_hat * PI;
            r_initial.W = p_hat > 0.0 ? PI : 0.0;
            r_initial.age = 0.0;

            r = r_initial;

            if (hasPrevPixel && !geometryChanged)
            {
                Reservoir prevRes = LoadReservoir(uvec2(prevPixelCoord));
                prevRes.M = min(prevRes.M, 30.0);
                float prev_p_hat = Luminance(prevRes.radiance * mat.albedo);
                float rnd = RandomFloat(rngSeed);
                CombineReservoirs(r, prevRes, prev_p_hat, rnd);
            }

            int numSpatialSamples = 4;
            for (int i = 0; i < numSpatialSamples; i++)
            {
                float angle = RandomFloat(rngSeed) * 2.0 * PI;
                float radius = RandomFloat(rngSeed) * 8.0;
                ivec2 offset = ivec2(cos(angle) * radius, sin(angle) * radius);
                ivec2 neighborCoord = ivec2(pixelCoord) + offset;
                
                if (neighborCoord.x >= 0 && neighborCoord.x < int(screenW) &&
                    neighborCoord.y >= 0 && neighborCoord.y < int(screenH))
                {
                    vec4 neighborND = imageLoad(NormalDepthBuffer, neighborCoord);
                    vec3 neighborNormal = neighborND.xyz;
                    float neighborDepth = neighborND.w;
                    bool neighborIsSky = (dot(neighborNormal, neighborNormal) < 0.01);
                    
                    if (neighborIsSky == currentIsSky)
                    {
                        bool neighborConsistent = true;
                        if (!currentIsSky)
                        {
                            if (dot(firstHitNormal, neighborNormal) < 0.9)
                                neighborConsistent = false;
                            if (abs(firstHitDist - neighborDepth) > (0.2 + firstHitDist * 0.04))
                                neighborConsistent = false;
                        }
                        
                        if (neighborConsistent)
                        {
                            Reservoir neighborRes = LoadReservoir(uvec2(neighborCoord));
                            neighborRes.M = min(neighborRes.M, 30.0);
                            float neighbor_p_hat = Luminance(neighborRes.radiance * mat.albedo);
                            float rnd = RandomFloat(rngSeed);
                            CombineReservoirs(r, neighborRes, neighbor_p_hat, rnd);
                        }
                    }
                }
            }

            float final_p_hat = Luminance(r.radiance * mat.albedo);
            r.W = final_p_hat > 0.0 ? (r.wSum / max(1e-5, r.M * final_p_hat)) : 0.0;

            vec3 diffuseIndirect = r.radiance * r.W * mat.albedo * (1.0 - F) * (1.0 - mat.metalness) / (1.0 - specChance);
            
            accumColor = directLight + diffuseIndirect;
            SaveReservoir(pixelCoord, r);
        }
    }

    if (hit.hitFluid)
    {
        accumColor = ApplyFluidVolumetrics(hit, accumColor, rayDir, sunDir, sunIntensity, moonDir, moonOpacity, dayNightBlend, moonPhase, uint(frameIndex));
    }

    accumColor = ApplyVolumetricFog(camPos, rayDir, firstHitDist, accumColor, sunDir,
                                    sunIntensity, moonDir, moonOpacity, dayNightBlend, rngSeed);

    if (any(isnan(accumColor)) || any(isinf(accumColor)))
        accumColor = vec3(0, 0, 0);

    vec4 prevAccum = vec4(0.0);
    if (hasPrevPixel)
    {
        prevAccum = imageLoad(AccumulationTexture, ivec2(prevPixelCoord));
    }
    vec3 prevColor = prevAccum.rgb;
    float prevLocalCount = prevAccum.a;

    if (any(isnan(prevColor)) || any(isinf(prevColor)) || isnan(prevLocalCount) || isinf(prevLocalCount) || prevLocalCount < 0.5)
    {
        prevColor = vec3(0, 0, 0);
        prevLocalCount = 0.0;
    }

    vec3 finalAccum;
    float localCount;

    if (!hasPrevPixel || geometryChanged)
    {
        finalAccum = accumColor;
        localCount = 1.0;
    }
    else
    {
        vec3 cMin = accumColor;
        vec3 cMax = accumColor;
        vec3 m1 = accumColor;
        vec3 m2 = accumColor * accumColor;
        float wSum = 1.0;
        
        for (int ny = -1; ny <= 1; ny++)
        {
            for (int nx = -1; nx <= 1; nx++)
            {
                if (nx == 0 && ny == 0) continue;
                ivec2 nCoord = ivec2(pixelCoord) + ivec2(nx, ny);
                if (nCoord.x >= 0 && nCoord.x < int(screenW) && nCoord.y >= 0 && nCoord.y < int(screenH))
                {
                    vec3 sampleCol = imageLoad(BackbufferTexture, nCoord).rgb;
                    cMin = min(cMin, sampleCol);
                    cMax = max(cMax, sampleCol);
                    m1 += sampleCol;
                    m2 += sampleCol * sampleCol;
                    wSum += 1.0;
                }
            }
        }
        
        m1 /= wSum;
        m2 /= wSum;
        vec3 variance = abs(m2 - m1 * m1);
        vec3 stdDev = sqrt(variance);
        
        float gamma = 1.5;
        vec3 clipMin = m1 - gamma * stdDev;
        vec3 clipMax = m1 + gamma * stdDev;
        
        clipMin = max(clipMin, cMin);
        clipMax = min(clipMax, cMax);
        
        prevColor = clamp(prevColor, clipMin, clipMax);

        localCount = min(prevLocalCount + 1.0, 64.0);
        float lumNew = Luminance(accumColor);
        float lumOld = Luminance(prevColor);
        float lumDiff = abs(lumNew - lumOld) / (max(lumNew, max(lumOld, 0.1)));
        
        if (lumDiff > 0.4)
        {
            localCount = max(1.0, localCount * 0.2);
        }

        float weight = 1.0 / localCount;
        finalAccum = mix(prevColor, accumColor, weight);
    }

    imageStore(AccumulationTexture, ivec2(pixelCoord), vec4(finalAccum, localCount));
    imageStore(NormalDepthBuffer, ivec2(pixelCoord), vec4(firstHitNormal, firstHitDist));

    float filterStrength = max(0.25, 1.0 - localCount / 24.0);
    vec3 denoised = finalAccum;

    if (filterStrength >= 0.05)
    {
        vec3 centerColor  = finalAccum;
        
        vec3 colorMean = centerColor;
        vec3 colorMean2 = centerColor * centerColor;
        float colorWSum = 1.0;
        for (int cy = -1; cy <= 1; cy++)
        {
            for (int cx = -1; cx <= 1; cx++)
            {
                if (cx == 0 && cy == 0) continue;
                ivec2 sampleCoord = ivec2(pixelCoord) + ivec2(cx, cy);
                if (sampleCoord.x >= 0 && sampleCoord.x < int(screenW) &&
                    sampleCoord.y >= 0 && sampleCoord.y < int(screenH))
                {
                    vec3 col = imageLoad(AccumulationTexture, sampleCoord).rgb;
                    colorMean += col;
                    colorMean2 += col * col;
                    colorWSum += 1.0;
                }
            }
        }
        colorMean /= colorWSum;
        colorMean2 /= colorWSum;
        vec3 colorVariance = max(vec3(0.0), colorMean2 - colorMean * colorMean);
        vec3 colorStdDev = sqrt(colorVariance);
        centerColor = clamp(centerColor, colorMean - 2.0 * colorStdDev, colorMean + 2.0 * colorStdDev);
        
        float  centerLum    = Luminance(centerColor);
        vec4 centerND     = imageLoad(NormalDepthBuffer, ivec2(pixelCoord));
        vec3 centerNormal = centerND.xyz;
        float  centerDepth  = centerND.w;

        float meanLum = centerLum;
        float meanLum2 = centerLum * centerLum;
        float wSum = 1.0;
        
        for (int y = -1; y <= 1; y++)
        {
            for (int x = -1; x <= 1; x++)
            {
                if (x == 0 && y == 0) continue;
                ivec2 sampleCoord = ivec2(pixelCoord) + ivec2(x, y);
                if (sampleCoord.x >= 0 && sampleCoord.x < int(screenW) &&
                    sampleCoord.y >= 0 && sampleCoord.y < int(screenH))
                {
                    vec3 col = imageLoad(AccumulationTexture, sampleCoord).rgb;
                    float l = Luminance(col);
                    meanLum += l;
                    meanLum2 += l * l;
                    wSum += 1.0;
                }
            }
        }
        meanLum /= wSum;
        meanLum2 /= wSum;
        float variance = max(0.0, meanLum2 - meanLum * meanLum);

        float edgeSharpness = mix(25.0, 48.0, clamp(localCount / 12.0, 0.0, 1.0));

        vec3 filtered = centerColor;

        const float kernelWeights[3] = float[3]( 1.0, 0.6, 0.3 );

        int numDenoiseIters = max(1, int(GameSettings.w));
        for (int iter = 0; iter < numDenoiseIters; iter++)
        {
            int stepSize = 1 << iter;

            vec3 colorSum = filtered;
            float  weightSum = 1.0;

            const ivec2 offsets[8] = ivec2[8](
                ivec2( 1,  0), ivec2(-1,  0), ivec2( 0,  1), ivec2( 0, -1),
                ivec2( 2,  0), ivec2(-2,  0), ivec2( 0,  2), ivec2( 0, -2)
            );

            for (int s = 0; s < 8; s++)
            {
                ivec2 offset = offsets[s] * stepSize;
                ivec2 sampleCoord = ivec2(pixelCoord) + offset;

                if (sampleCoord.x < 0 || sampleCoord.x >= int(screenW) ||
                    sampleCoord.y < 0 || sampleCoord.y >= int(screenH))
                    continue;

                vec3 neighborColor = imageLoad(AccumulationTexture, sampleCoord).rgb;
                vec4 neighborND    = imageLoad(NormalDepthBuffer, sampleCoord);
                vec3 neighborNorm  = neighborND.xyz;
                float  neighborDepth = neighborND.w;

                vec3 colorDiff = neighborColor - centerColor;
                float  colorDist2 = dot(colorDiff, colorDiff) / (centerLum * centerLum + 0.005);
                float  colorWeight = exp(-colorDist2 / (edgeSharpness * max(1e-5, variance) + 0.005));

                float  normalWeight = 1.0;
                if (dot(centerNormal, centerNormal) > 0.01 && dot(neighborNorm, neighborNorm) > 0.01)
                {
                    float normalDot = max(0.0, dot(centerNormal, neighborNorm));
                    normalWeight = pow(normalDot, 64.0);
                }
                else if (dot(centerNormal, centerNormal) > 0.01 || dot(neighborNorm, neighborNorm) > 0.01)
                {
                    normalWeight = 0.0;
                }

                float  depthWeight = 1.0;
                if (centerDepth < 1e5 && neighborDepth < 1e5)
                {
                    vec3 neighborRayDir = GetRayDirection(uvec2(sampleCoord), screenW, screenH, camFwd, camRight, camUp);
                    vec3 centerPos = camPos + rayDir * centerDepth;
                    vec3 neighborPos = camPos + neighborRayDir * neighborDepth;
                    float planeDist = dot(centerNormal, neighborPos - centerPos);
                    depthWeight = exp(-abs(planeDist) / (0.04 + centerDepth * 0.015));
                }
                else if (centerDepth < 1e5 || neighborDepth < 1e5)
                {
                    depthWeight = 0.0;
                }

                float spatialW = (s < 4) ? kernelWeights[1] : kernelWeights[2];

                float w = colorWeight * normalWeight * depthWeight * spatialW;
                colorSum  += neighborColor * w;
                weightSum += w;
            }

            filtered = colorSum / weightSum;
        }

        denoised = mix(finalAccum, filtered, filterStrength);
    }

    vec3 toneMapped = ACESFilmic(denoised);
    vec3 gammaOut = pow(max(toneMapped, vec3(0.0)), vec3(1.0 / 2.2));

    if (any(isnan(gammaOut)) || any(isinf(gammaOut)))
        gammaOut = vec3(0, 0, 0);

    imageStore(BackbufferTexture, ivec2(pixelCoord), vec4(gammaOut, 1.0));
}

