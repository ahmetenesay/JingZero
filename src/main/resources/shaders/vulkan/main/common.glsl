// ==============================================================================
// JingZero Bare-Metal Vulkan 1.4 HWRT & SBT Unified Shader Framework
// Common Definitions, Pure FP16 Model ALU, 6-Face 5-Channel Auto-PBR & Payloads
// ==============================================================================

#ifndef JING_COMMON_HWRT_GLSL
#define JING_COMMON_HWRT_GLSL

#extension GL_EXT_ray_tracing : require
#extension GL_EXT_nonuniform_qualifier : enable
#extension GL_EXT_scalar_block_layout : enable
#extension GL_EXT_buffer_reference : enable
#extension GL_EXT_buffer_reference2 : enable
#extension GL_EXT_shader_explicit_arithmetic_types_float16 : require
#extension GL_EXT_shader_explicit_arithmetic_types_int16 : enable
#extension GL_EXT_shader_explicit_arithmetic_types_int64 : enable
#extension GL_EXT_shader_16bit_storage : require

#define PI 3.14159265358979323846
const vec3 LUMA_WEIGHTS = vec3(0.2126, 0.7152, 0.0722);

// Zero-SFU ALU Fast Math Helpers (replaces expensive SFU OpExtInst Pow on integer/half-integer/sRGB powers)
float jzSqr(float x) { return x * x; }
float jzCube(float x) { return x * x * x; }
float jzPow4(float x) { float x2 = x * x; return x2 * x2; }
float jzPow5(float x) { float x2 = x * x; return x2 * x2 * x; }
float jzPow14(float x) { float x2 = x * x; float x4 = x2 * x2; float x8 = x4 * x4; return x8 * x4 * x2; }
float jzPow18(float x) { float x2 = x * x; float x4 = x2 * x2; float x8 = x4 * x4; return x8 * x8 * x2; }
float jzPow64(float x) { float v = x * x; v *= v; v *= v; v *= v; v *= v; return v * v; }
float jzInvPow15(float x) { float r = inversesqrt(x); return r * r * r; }
float jzSrgbToLinear(float c) { float x = clamp(c, 0.0, 1.0); return x * (x * (x * 0.305306011 + 0.682171111) + 0.012522878); }
vec3 jzSrgbToLinear(vec3 c) { vec3 x = clamp(c, vec3(0.0), vec3(1.0)); return x * (x * (x * 0.305306011 + 0.682171111) + 0.012522878); }
vec3 jzLinearToSrgbApprox(vec3 c) {
    vec3 x = clamp(c, vec3(0.0), vec3(1.0));
    vec3 s1 = sqrt(x);
    vec3 s2 = sqrt(s1);
    vec3 s3 = sqrt(s2);
    return clamp(0.662002687 * s1 + 0.684122060 * s2 - 0.323583601 * s3 - 0.022541147 * x, vec3(0.0), vec3(1.0));
}

// -----------------------------------------------------------------------------
// Material & 5-Channel PBR Feature Flags (GeometryInstanceRecord.materialInfo.y low 16 bits)
// -----------------------------------------------------------------------------
#define PBR_FLAG_HAS_5CH_ARRAY   1u     // Uses 5-channel BC7 sampler2DArray suite
#define PBR_FLAG_ENABLE_POM      2u     // Enables Parallax Occlusion Mapping using RHGSBM.r (Heightness)
#define PBR_FLAG_IS_ENTITY_PART  4u     // Baked Java ModelPart bone instance (uses Pure FP16 Vertex Buffer BDA)
#define PBR_FLAG_EMISSIVE        8u     // Self-luminous block / entity eyes / torch / lava
#define PBR_FLAG_FOLIAGE_TINT    16u    // Biome grass/foliage tinting active
#define PBR_FLAG_HAS_NORMAL      32u    // _normal map present in array (else flat (0,0,1))
#define PBR_FLAG_HAS_AO          64u    // _ao map present in array (else neutral 1.0)
#define PBR_FLAG_HAS_EDGE        128u   // _edge map present in array (else neutral 0.0)
#define PBR_FLAG_HAS_RHGSBM      256u   // _rhgsbm map present in array (else neutral H=0.5, S=0.3, M=0.0)
#define PBR_FLAG_SHARED_PHYSICS  512u   // Uses materialInfo.y[31:16] for Normal/AO/Edge/RHGSBM (wools/concretes/glass_panes)
#define PBR_FLAG_ALPHA_CUTOUT    1024u  // Alpha-cutout block/foliage (oak_leaves, plants, rails: alpha < 0.5 -> ignoreIntersectionEXT)
#define PBR_FLAG_TRANSLUCENT     2048u  // Continuous semi-transparent block (glass_panes, stained_glass, water, ice)
#define PBR_FLAG_LAVA            4096u  // Molten lava surface for Navier-Stokes thermal convection & crust fissures
#define PBR_FLAG_DH_PALETTE_NOISE 8192u // Distant Horizons 64x64 LOD palette-seeded procedural micro-noise mode
#define PBR_FLAG_AAA_FOLIAGE_SSS 16384u // Thin-foliage backlit translucency BSDF (leaves, grass, flowers, paper)
#define PBR_FLAG_CLEARCOAT       32768u // Dielectric clearcoat lacquer layer (glazed/polished/wet blocks)
#define PBR_FLAG_DH_INSTANCE      0x20000000u // Always set on Distant Horizons TLAS instances (prevents FP16 dp1/dp2 corruption at >2km)
#define PBR_FLAG_DH_RASTER_SHADED 0x40000000u // Distant Horizons instance shaded via fast rasterization path (zero RT bounces/shadows)

#define PBR_FLAGS_FULL_5CH (PBR_FLAG_HAS_5CH_ARRAY | PBR_FLAG_HAS_NORMAL | PBR_FLAG_HAS_AO | PBR_FLAG_HAS_RHGSBM)

// =============================================================================
// PURE 16-BIT ALU MODEL / BLOCK / ENTITY GEOMETRY LAYER (OpTypeFloat 16)
// =============================================================================
// Forces the GPU driver (NVIDIA HFMA2 / AMD V_PK_FMA_F16 / Intel Xe HF) to
// execute model/block/entity coordinate, offset, normal, UV, and bone rotation
// math strictly on native 16-bit packed ALUs in the [-1, +1] unit domain,
// while keeping Ray Tracing & PBR BRDF accumulation on 32-bit ALUs.
// =============================================================================

// 16-byte GPU-baked vertex produced from Java ModelPart.Cube (entity parts)
struct PackedModelVertex16 {
    f16vec4 posAndScale;    // xyz = [-1, +1] unit-domain model pos/offset, w = normalized U in FP16
    f16vec4 normalAndUv;    // xyz = S^2 unit normal in FP16, w = normalized V in FP16
};

// 32-byte GPU-baked chunk mesh vertex (FP16 pos/normal + exact FP32 atlas UV + RGBA8 biome color + UV2 lightmap)
struct PackedChunkVertex32 {
    f16vec4 posAndUvU16;    // xyz = local chunk pos, w = FP16 U fallback
    f16vec4 normalAndUvV16; // xyz = S^2 unit geometric normal, w = FP16 V fallback
    vec2    uv32;           // Full FP32 exact atlas UV (zero FP16 texel seam jitter)
    uint    packedColor;    // RGBA8 biome tint + face color
    uint    packedLight;    // low16 = blockLight (0..240), high16 = skyLight (0..240)
};

// Direct Buffer Device Address (BDA) references for zero-CPU vertex fetching in rchit/rahit
layout(buffer_reference, scalar, buffer_reference_align = 16) readonly buffer ModelVertex16Buffer {
    PackedModelVertex16 vertices[];
};

layout(buffer_reference, scalar, buffer_reference_align = 16) readonly buffer ChunkVertex32Buffer {
    PackedChunkVertex32 vertices[];
};

layout(buffer_reference, scalar, buffer_reference_align = 4) readonly buffer ModelIndexBuffer {
    uint indices[];
};

// Hard finite-ray guards preventing VUID-RuntimeSpirv-OpTraceRayKHR-06355 & Ampere RT-core TDR on NaN/Inf rays
bool jzIsFiniteVec3(vec3 v) {
    return !(any(isnan(v)) || any(isinf(v)));
}

bool jzIsFiniteRay(vec3 o, vec3 d) {
    return jzIsFiniteVec3(o) && jzIsFiniteVec3(d) && (dot(d, d) > 1e-12);
}

vec3 jzSanitizeRayDir(vec3 d) {
    if (!jzIsFiniteVec3(d)) {
        return vec3(0.0, 0.0, -1.0);
    }
    float lenSq = dot(d, d);
    if (lenSq <= 1e-12) {
        return vec3(0.0, 0.0, -1.0);
    }
    return d * inversesqrt(lenSq);
}

// Per-TLAS-Instance / Per-ModelPart / Per-Block Record (64 bytes, 16-byte aligned)
// Supports all 6 cardinal face slices:
//   _top (+Y), _bottom (-Y), _north (-Z), _south (+Z), _east (+X), _west (-X)
//   populated from catalog suffixes (_top, _bottom, _yy, _vside, _xx, _zz, _hside, _north, _south, _east, _west)
struct GeometryInstanceRecord {
    uint64_t vertexBufferBDA;        // 0 = analytical voxel cube, >0 = Baked PackedModelVertex16 BDA
    uint64_t indexBufferBDA;         // 0 = sequential triangles, >0 = uint32 index buffer BDA
    f16vec4  boneRotRow0AndPivotX;   // xyz = FP16 rotation row 0, w = unit pivot X
    f16vec4  boneRotRow1AndPivotY;   // xyz = FP16 rotation row 1, w = unit pivot Y
    f16vec4  boneRotRow2AndPivotZ;   // xyz = FP16 rotation row 2, w = unit pivot Z
    u16vec4  horizontalFaceSlices16; // x = North(-Z), y = South(+Z), z = East(+X), w = West(-X) slice IDs
    uvec4    materialInfo;           // x = Top(+Y)[15:0] | Bottom(-Y)[31:16],
                                     // y = pbrFlags[15:0] | sharedPhysicsSlice[31:16],
                                     // z = packedLight[15:0] | packedOverlay[31:16],
                                     // w = tintRGBA8
};

// Resolves the exact texture array slice for the hit face normal from the 6 directional face slots:
//   +Y -> _top / _yy / _vside
//   -Y -> _bottom / _yy / _vside
//   -Z -> _north / _zz / _side_zz / _hside
//   +Z -> _south / _zz / _side_zz / _hside
//   +X -> _east / _xx / _side_xx / _hside
//   -X -> _west / _xx / _side_xx / _hside
uint resolveDirectionalFaceSlice(f16vec3 geomNormal16, GeometryInstanceRecord rec) {
    uint topSlice    = rec.materialInfo.x & 0xFFFFu;
    uint bottomSlice = (rec.materialInfo.x >> 16u) & 0xFFFFu;
    if (bottomSlice == 0u) bottomSlice = topSlice;

    uint northSlice  = uint(rec.horizontalFaceSlices16.x);
    uint southSlice  = uint(rec.horizontalFaceSlices16.y);
    uint eastSlice   = uint(rec.horizontalFaceSlices16.z);
    uint westSlice   = uint(rec.horizontalFaceSlices16.w);

    // If horizontal face slots are unpopulated (0), fall back to topSlice (uniform block/entity)
    if (northSlice == 0u) northSlice = topSlice;
    if (southSlice == 0u) southSlice = northSlice;
    if (eastSlice  == 0u) eastSlice  = northSlice;
    if (westSlice  == 0u) westSlice  = eastSlice;

    f16vec3 absN = abs(geomNormal16);
    if (absN.y >= absN.x && absN.y >= absN.z) {
        return (geomNormal16.y >= float16_t(0.0)) ? topSlice : bottomSlice;
    } else if (absN.x >= absN.z) {
        return (geomNormal16.x >= float16_t(0.0)) ? eastSlice : westSlice;
    } else {
        return (geomNormal16.z >= float16_t(0.0)) ? southSlice : northSlice;
    }
}

// Reconstructs tangent-space unit normal from 2-channel BC5_UNORM RG sample (Z = sqrt(max(0, 1 - x^2 - y^2)))
vec3 jzDecodeNormalBC5(vec2 rg) {
    vec2 xy = rg * 2.0 - 1.0;
    float z = sqrt(max(0.0, 1.0 - dot(xy, xy)));
    return normalize(vec3(xy, z));
}

// Unpacks 2-channel BC5_UNORM packed AO (R) + Edge/Curvature (G)
vec2 jzUnpackAoEdgeBC5(vec2 rg) {
    return clamp(rg, vec2(0.0), vec2(1.0));
}

// In-place 16-bit S^2 unit-vector manifold re-normalization on pure FP16 ALUs
f16vec3 f16RenormalizeUnit(f16vec3 v) {
    float16_t lenSq = dot(v, v);
    return (lenSq > float16_t(0.0))
            ? (v * inversesqrt(lenSq))
            : f16vec3(float16_t(0.0), float16_t(1.0), float16_t(0.0));
}

// Pure 16-bit ALU model vertex + pivot offset + bone rotation transform (staying in [-1, +1] FP16)
f16vec3 f16TransformModelVertex(f16vec3 unitLocalPos, f16vec3 unitPivotOffset, f16mat3 rotMat16) {
    return (rotMat16 * (unitLocalPos - unitPivotOffset)) + unitPivotOffset;
}

// Pure 16-bit ALU barycentric interpolation & packed f16vec2/f16vec4 shading helpers (zero runtime scheduler;
// static FP32 vs packed FP16 separation saturates dual-issue ALUs & cuts VGPR pressure on Blackwell/Ada/RDNA)
f16vec3 f16BarycentricLerp3(f16vec3 v0, f16vec3 v1, f16vec3 v2, f16vec2 bary16) {
    float16_t w0 = float16_t(1.0) - bary16.x - bary16.y;
    return v0 * w0 + v1 * bary16.x + v2 * bary16.y;
}

f16vec2 f16BarycentricLerp2(f16vec2 uv0, f16vec2 uv1, f16vec2 uv2, f16vec2 bary16) {
    float16_t w0 = float16_t(1.0) - bary16.x - bary16.y;
    return uv0 * w0 + uv1 * bary16.x + uv2 * bary16.y;
}

// Packed 4-wide FP16 [roughness, metalness, ao, edge] clamp & blend on dual HFMA2 ALUs
f16vec4 f16ClampUnit4(f16vec4 v) {
    return clamp(v, f16vec4(float16_t(0.0)), f16vec4(float16_t(1.0)));
}

// Packed FP16 perceptual luma for bounded [0,1] SDR/albedo signals (HDR radiance stays strictly FP32)
float16_t f16LumaUnit(f16vec3 c) {
    return dot(c, f16vec3(float16_t(0.2126), float16_t(0.7152), float16_t(0.0722)));
}

// Shared precision-safe Spatiotemporal Blue Noise (IGN + modulo-wrapped R2 Weyl sequence)
// Eliminates white-noise / thermal-sensor salt-and-pepper grain across raygen, soft shadows, and RT IBL.
float spatioTemporalBlueNoise1D(uvec2 pixelCoord, uint frameIndex) {
    uint wrappedFrame = frameIndex & 255u;
    vec2 r2 = fract(vec2(0.7548776662466927, 0.5698402909980532) * float(wrappedFrame));
    vec2 p = vec2(pixelCoord & 1023u) + r2 * 64.0;
    return fract(52.9829189 * fract(0.06711056 * p.x + 0.00583715 * p.y));
}

vec2 spatioTemporalBlueNoise2D(uvec2 pixelCoord, uint frameIndex, uint salt) {
    return vec2(
    spatioTemporalBlueNoise1D(pixelCoord, frameIndex + salt),
    spatioTemporalBlueNoise1D(pixelCoord + uvec2(17u, 31u), frameIndex + salt + 13u)
    );
}

// Fast 24-bit integer multiply-add (V_MAD_U24_U16) voxel chunk section index (x + z*16 + y*256)
uint fastVoxelIndex24(uvec3 localVoxel) {
    return (localVoxel.y & 0xFFu) * 256u + (localVoxel.z & 0xFu) * 16u + (localVoxel.x & 0xFu);
}

// -----------------------------------------------------------------------------
// Uniform Buffer Objects: Scene & Camera Matrices (Set 0)
// -----------------------------------------------------------------------------
struct CameraData {
    mat4 viewInverse;
    mat4 projInverse;
    mat4 prevViewProj;
    mat4 currViewProj;
    vec4 camPos;       // xyz = pos, w = time
    vec4 sunDirection; // xyz = normalized sun dir, w = sun intensity
    vec4 skyZenith;    // rgb = sky color, w = fog density
    vec4 skyHorizon;   // rgb = horizon color, w = ambient light
    uvec4 screenDim;   // x = width, y = height, z = frameIndex, w = flags (bit0=hdr, bits[3:1]=moonPhase, bit4=taa, bits[6:5]=rgssMode, bit7=pom, bit8=waterReal, bits[10:9]=shadowSoft, bits[13:11]=texFilter, bits[17:14]=mipBiasIdx, bits[21:18]=aoStrengthIdx, bit22=fmcaa)
    vec4 shaderParams0;// x = autoExposureKey, y = materializeEdgePower, z = pomHeightDepth, w = baseTextureMip (0..6: 1024px..16px)
    vec4 shaderParams1;// x = endBlackHoleSize (0.35..2.50), y = blackHoleOrbitPhaseRad, z = normalStrength, w = glassIor (1.50)
    uvec4 shaderFlags2;// x = volumetricSteps (0,4,6,8), y = pomQuality (0..3), z = perfFlags (bit0=autoExp, bit1=rtSpecRefl, bit2=rtSkyIbl, bits[4:3]=anisoGlareMode, bits[7:5]=maxTransBounces, bit8=antitheticGi, bit9=materializeEdge, bit10=end, bit11=nether, bit12=endBlackHole, bit13=bhPhase, bit14=endPulsar), w = floatBits(nightVisionStrength)
    vec4 shaderParams2;// x = endPulsarSize (0.35..2.50), y = pulsarOrbitPhaseRad, z = pulsarSpinPhaseRad, w = endPulsarCycleSpeed
    vec4 cloudParams0; // x = altitude (140..640), y = thickness (28..240), z = coverage (0.10..0.90), w = density (0.20..2.50)
    vec4 cloudParams1; // x = clustering (0..1), y = scale (0.40..2.50), z = cloudType (0=Volumetric, 1=Voxel, 2=Off), w = cloudGenus (0..5 WMO genera)
    vec4 liquidParams0;// x = nsWaveStrength (0..2.5), y = causticsStrength (0..2.5), z = foamStrength (0..2.0), w = waterClarity (0.4..2.5)
    vec4 fluidDomain;  // x = worldOriginX, y = worldOriginZ, z = domainSizeMeters (64.0), w = rainStrength (0..1)
    vec4 cloudParams2; // x = dayTimeSec (monotonic 8-day wrap synced to DayTime), y = dayPhaseRad (0..2*PI), z = thunderStrength (0..1), w = reserved
    ivec4 targetedBlockPos; // xyz = crosshair BlockHitResult coords, w = bit0 valid | bit1 isolateMode
    vec4 mipAdaptiveParams; // x = active viewport width, y = active viewport height, z = renderDistanceBlocks, w = tanHalfFovY
    vec4 enchantGlintConfig;// rgb = linear Hex glint color, w = HDR intensity (0.0 .. 2.0)
    vec4 explosionShockSphere; // xyz = world center, w = current 3D sphere radius (<= 0 inactive)
    vec4 explosionShockParams; // x = HDR flash lumen, y = spherical shock alpha, z = power, w = shell thickness (m)
    vec4 explosionCustomColor; // rgb = linear custom blast color (#8000FF etc), w = mode (0=normal, 1=implosion, 2=custom explosion)
    vec4 hybridRasterParams;   // x = adaptiveRtCutoffDist (blocks), y = blendWidth (blocks), z = dhRasterShadingOnly (>0.5), w = displayHeightPx
    vec4 witherSpotPosRange[12];// xyz = Wither eye world pos, w = range (<= 0 inactive) [bytes 592..783]
    vec4 witherSpotDirCosIn[12];// xyz = normalized eye dir, w = cos(innerHalfAngle) [bytes 784..975]
    mat4 sunShadowViewProj;    // Camera-relative texel-snapped ortho Vulkan [0,1] sun shadow matrix [bytes 976..1039]
    vec4 sunShadowOriginRadius;// xyz = exact camPos origin used by sun shadow pass, w = shadow box radius (72m) [bytes 1040..1055]
    vec4 sunShadowParams;      // x = valid (>0.5), y = invMapSize (1/2048), z = shadowSoftness, w = halfDepth (160m) [bytes 1056..1071]
    vec4 heldLightPosRadius;   // xyz = player held light world pos, w = radius in blocks (<= 0 inactive) [bytes 1072..1087]
    vec4 heldLightColorPower;  // rgb = linear light color, w = intensity power [bytes 1088..1103]
    vec4 vklVolumeOrigin;      // xyz = EXACT snapshot min-corner world origin of uploaded 3D texture, w = valid (>0.5) [bytes 1104..1119]
    vec4 vklPlumeBoundsMin;    // xyz = tight active plume/dust world AABB min, w = activePlumeCount [bytes 1120..1135]
    vec4 vklPlumeBoundsMax;    // xyz = tight active plume/dust world AABB max, w = maxExplosionPower [bytes 1136..1151]
    vec4 vklFireLightPosRad;   // xyz = active explosion fireball center, w = radius (<=0 inactive) [bytes 1152..1167]
    vec4 vklFireLightColPow;   // rgb = blackbody RGB color, w = HDR intensity [bytes 1168..1183]
    vec4 dynLightPosRad[8];    // xyz = nearest colored light block world pos, w = radius (<=0 inactive) [bytes 1184..1311]
    vec4 dynLightColPow[8];    // rgb = linear RGB emission tint, w = intensity power [bytes 1312..1439]
};

layout(binding = 0, set = 0) uniform accelerationStructureEXT topLevelAS;
layout(binding = 1, set = 0) uniform CameraUBO {
    CameraData camera;
};

// Compile-time feature specialization macros (1/-1 defaults preserve dynamic UBO control for precompiled .spv;
// overridden via ShadercCompiler in-memory JIT macro definitions when JIT mode is active)
#ifndef JZ_ENABLE_TAA
#define JZ_ENABLE_TAA 1
#endif
#ifndef JZ_ENABLE_FMCAA
#define JZ_ENABLE_FMCAA 1
#endif
#ifndef JZ_RGSS_MODE
#define JZ_RGSS_MODE -1
#endif
#ifndef JZ_ENABLE_POM
#define JZ_ENABLE_POM 1
#endif
#ifndef JZ_ENABLE_AF
#define JZ_ENABLE_AF 1
#endif

// Live Video Setting Flag Helpers packed in camera.screenDim.w & camera.shaderParams0/1 / shaderFlags2 (zero pipeline stall!)
bool  isTaaEnabled()          { return (JZ_ENABLE_TAA != 0) && ((camera.screenDim.w & (1u << 4)) != 0u); }
uint  getRgssMode()           { return (JZ_RGSS_MODE >= 0) ? uint(JZ_RGSS_MODE) : ((camera.screenDim.w >> 5u) & 3u); }  // 0=1x, 1=2x, 2=4x
bool  isPomEnabled()          { return (JZ_ENABLE_POM != 0) && ((camera.screenDim.w & (1u << 7)) != 0u) && (camera.shaderFlags2.y > 0u); }
bool  isWaterRealistic()      { return (camera.screenDim.w & (1u << 8)) != 0u; }
uint  getShadowSoftness()     { return (camera.screenDim.w >> 9u) & 3u; }  // 0=Sharp, 1=Soft, 2=UltraSoft
uint  getTexFilterMode()      { return (camera.screenDim.w >> 11u) & 3u; } // 0=Nearest, 1=Bilinear, 2=Trilinear
float getMipLodBias()         { return (float((camera.screenDim.w >> 14u) & 15u) - 4.0) * 0.25; }
float getAoStrength()         { return float((camera.screenDim.w >> 18u) & 15u) * 0.1; }
bool isFmcaaEnabled() { return (JZ_ENABLE_FMCAA != 0) && ((camera.screenDim.w & (1u << 22)) != 0u); }
float getEnchantGlintRes() { return float(512u + (((camera.screenDim.w >> 23u) & 3u) * 512u)); }
vec3 getEnchantGlintColor() { return max(camera.enchantGlintConfig.rgb, vec3(0.02)); }
float getEnchantGlintIntensity() { return clamp(camera.enchantGlintConfig.w, 0.0, 2.5); }

float getAutoExposureKey()    { return clamp(camera.shaderParams0.x, 0.08, 0.60); }
float getMaterializeEdgePow() { return clamp(camera.shaderParams0.y, 0.0, 2.0); }
float getPomHeightDepth() { return clamp(camera.shaderParams0.z, 0.005, 0.18); }
float getBaseTextureMip()     { return clamp(camera.shaderParams0.w, 0.0, 6.0); }
float getNormalStrength()     { return clamp(camera.shaderParams1.z, 0.0, 2.5); }
float getGlassIor()           { return clamp(camera.shaderParams1.w, 1.05, 2.0); }

uint  getVolumetricSteps()    { return min(camera.shaderFlags2.x, 12u); }
uint  getPomQuality()         { return min(camera.shaderFlags2.y, 3u); }
bool  isAutoExposureEnabled() { return (camera.shaderFlags2.z & 1u) != 0u; }
bool  isRtSpecReflEnabled()   { return (camera.shaderFlags2.z & (1u << 1u)) != 0u; }
bool  isRtSkyIblEnabled()     { return (camera.shaderFlags2.z & (1u << 2u)) != 0u; }
uint  getAnisoGlareMode()     { return (camera.shaderFlags2.z >> 3u) & 3u; } // 0=Off, 1=1-Ray Temporal, 2=Full 4-Arm
uint  getMaxTransBounces()    { return max(1u, (camera.shaderFlags2.z >> 5u) & 7u); }
bool  isAntitheticGiEnabled() { return (camera.shaderFlags2.z & (1u << 8u)) != 0u; }
bool  isMaterializeEdgeOn()   { return (camera.shaderFlags2.z & (1u << 9u)) != 0u; }
bool isEndDimension() { return (camera.shaderFlags2.z & (1u << 10u)) != 0u; }
bool isNetherDimension() { return (camera.shaderFlags2.z & (1u << 11u)) != 0u; }
bool isEndBlackHoleEnabled() { return (camera.shaderFlags2.z & (1u << 12u)) != 0u; }
float getEndBlackHoleSize() { float s = camera.shaderParams1.x; return (s > 0.01) ? clamp(s, 0.35, 2.50) : 1.0; }
bool isEndPulsarEnabled() { return (camera.shaderFlags2.z & (1u << 14u)) != 0u; }
bool isHybridMeshletGbufferActive() { return (camera.shaderFlags2.z & (1u << 15u)) != 0u; }
bool isOpenVklVolumeActive() { return (camera.shaderFlags2.z & (1u << 16u)) != 0u; }
bool isSoftwareComputePtMode() { return (camera.shaderFlags2.z & (1u << 17u)) != 0u; }
bool isDhVolumetricFlowSeamless() { return (camera.shaderFlags2.z & (1u << 18u)) != 0u; }
bool isDhRasterShadingOnly() { return (camera.shaderFlags2.z & (1u << 19u)) != 0u; }
bool isAdaptiveDistRasterEnabled() { return (camera.shaderFlags2.z & (1u << 20u)) != 0u; }
float getAdaptiveRtCutoffDist() { return (camera.hybridRasterParams.x > 1.0) ? camera.hybridRasterParams.x : 1e6; }
float getAdaptiveRasterBlendWidth() { return max(4.0, camera.hybridRasterParams.y); }
float getEndPulsarSize() { float s = camera.shaderParams2.x; return (s > 0.01) ? clamp(s, 0.35, 2.50) : 1.0; }
float getEndPulsarOrbitPhase() { return camera.shaderParams2.y; }
float getEndPulsarSpinPhase() { return camera.shaderParams2.z; }
float getNightVisionStrength() { return clamp(uintBitsToFloat(camera.shaderFlags2.w), 0.0, 1.0); }

float getCloudAltitude() { return clamp(camera.cloudParams0.x > 10.0 ? camera.cloudParams0.x : 220.0, 140.0, 640.0); }
float getCloudThickness() { return clamp(camera.cloudParams0.y > 4.0 ? camera.cloudParams0.y : 76.0, 28.0, 240.0); }
float getCloudCoverage() { return clamp(camera.cloudParams0.z > 0.01 ? camera.cloudParams0.z : 0.48, 0.10, 0.90); }
float getCloudDensity() { return clamp(camera.cloudParams0.w > 0.01 ? camera.cloudParams0.w : 1.0, 0.20, 2.50); }
float getCloudClustering() { return clamp(camera.cloudParams1.x, 0.0, 1.0); }
float getCloudScale() { return clamp(camera.cloudParams1.y > 0.05 ? camera.cloudParams1.y : 1.0, 0.40, 2.50); }
int getCloudType() { return int(clamp(floor(camera.cloudParams1.z + 0.5), 0.0, 2.0)); } // 0=Realistic, 1=Voxel, 2=Off
int getCloudGenus() { return int(clamp(floor(camera.cloudParams1.w + 0.5), 0.0, 5.0)); } // 0=Mixed, 1=Cumulus, 2=Stratocumulus, 3=Altocumulus, 4=Cirrus, 5=Cumulonimbus

float getLiquidWaveStrength() { return clamp(camera.liquidParams0.x, 0.0, 2.5); }
float getLiquidCausticsStrength() { return clamp(camera.liquidParams0.y, 0.0, 2.5); }
float getLiquidFoamStrength() { return clamp(camera.liquidParams0.z, 0.0, 2.0); }
float getLiquidWaterClarity() { return clamp(camera.liquidParams0.w > 0.05 ? camera.liquidParams0.w : 1.0, 0.40, 2.50); }
vec2 getFluidDomainOrigin() { return camera.fluidDomain.xy; }
float getFluidDomainSize() { return max(camera.fluidDomain.z, 16.0); }
float getFluidRainStrength() { return clamp(camera.fluidDomain.w, 0.0, 1.0); }
float getCloudTimeSec() { return camera.cloudParams2.x; }
float getDayPhaseRad() { return camera.cloudParams2.y; }
float getCloudThunderStrength() { return clamp(camera.cloudParams2.z, 0.0, 1.0); }
int getWeatherClimateMode() {
    float p = max(0.0, camera.cloudParams2.w);
    return int(clamp(floor(p * 0.25 + 0.05), 0.0, 2.0)); // 0=Rain/Clear, 1=Snow/Blizzard, 2=Desert Sandstorm
}
float getCloudLightningFlash() {
    float p = max(0.0, camera.cloudParams2.w);
    float m = floor(p * 0.25 + 0.05);
    return clamp(p - m * 4.0, 0.0, 2.0);
}

// G-Buffer Output Storage Images
layout(binding = 2, set = 0, rgba16f) uniform image2D imgRadiance;
layout(binding = 3, set = 0, rgba16f) uniform image2D imgNormalDepth;
layout(binding = 4, set = 0, rg16f)   uniform image2D imgMotionVector;
layout(binding = 5, set = 0, rgba8)   uniform image2D imgAlbedoRoughness;

// Dedicated HDR Skybox & Single Moon Samplers (Set 0)
layout(binding = 6, set = 0) uniform sampler2D skyboxDaySampler;
layout(binding = 7, set = 0) uniform sampler2D skyboxNightSampler;

// Per-Instance / Per-ModelPart Geometry & 6-Face Material Buffer (Set 0, Binding 8)
layout(binding = 8, set = 0, scalar) readonly buffer InstanceGeometrySSBO {
    GeometryInstanceRecord instanceRecords[];
};

// Dedicated 2K BC6H Single Full Moon Sampler (Set 0, Binding 9) & End Panorama Sampler (Set 0, Binding 10)
layout(binding = 9, set = 0) uniform sampler2D moonSampler;
layout (binding = 10, set = 0) uniform sampler2D skyboxEndSampler;
// 32-bit float HWRT Z-Buffer in Vulkan [0, 1] NDC depth (Set 0, Binding 11)
layout (binding = 11, set = 0, r32f) uniform image2D imgHwrtDepth;
// GPU Compute Visual Navier-Stokes Fluid Velocity/Height/Foam Field (Set 0, Binding 12)
layout (binding = 12, set = 0) uniform sampler2D fluidSimSampler;
// ReSTIR DI/GI Spatiotemporal Reservoir Ping-Pong Buffers (Set 0, Bindings 13..14)
layout (binding = 13, set = 0, rgba32ui) uniform uimage2D imgRestirReservoirA;
layout (binding = 14, set = 0, rgba32ui) uniform uimage2D imgRestirReservoirB;
// Reactive Mask & Separated Specular Radiance Buffers for Dual-History Responsive GI & Split Denoising (Set 0, Bindings 15..16)
layout (binding = 15, set = 0, r8)      uniform image2D imgReactiveMask;
layout (binding = 16, set = 0, rgba16f) uniform image2D imgCurrentSpecular;
// Faz 2 Hybrid Meshlet Primary Visibility G-Buffer MRT Samplers (Set 0, Bindings 17..20)
layout (binding = 17, set = 0) uniform sampler2D gbufAlbedoAoSampler;
layout (binding = 18, set = 0) uniform sampler2D gbufNormalRoughSampler;
layout (binding = 19, set = 0) uniform sampler2D gbufMotionMetalSampler;
layout (binding = 20, set = 0) uniform sampler2D gbufWorldPosValidSampler;
// 3D Camera-Anchored Toroidal Irradiance Brick Cache (32x16x32 = 16,384 bricks x 16B = 256 KB) for 2nd-Bounce ReSTIR GI (Set 0, Binding 21)
layout (binding = 21, set = 0, std430) buffer IrradianceBrickCacheSSBO {
    vec4 irradianceBricks[16384]; // rgb = world-space EMA irradiance, a = confidence weight [0..64]
};
// CPU OpenVKL + TBB Low-Frequency 3D Atmospheric/Cloud/Fog Density Volume (Set 0, Binding 22)
layout (binding = 22, set = 0) uniform sampler3D openVklVolumeSampler;
// Hardware Meshlet 2048x2048 D32F Sun Shadow Map with native Hardware PCF (Set 0, Binding 23)
layout (binding = 23, set = 0) uniform sampler2DShadow sunShadowMapSampler;
// Seamless 4K Nether Panorama Skybox (Set 0, Binding 24)
layout (binding = 24, set = 0) uniform sampler2D skyboxNetherSampler;
// Dedicated Linear PBR G-Buffer Outputs for NVIDIA Streamline DLSS Ray Reconstruction (Set 0, Bindings 25..28)
layout (binding = 25, set = 0, rgba16f) uniform image2D imgDlssDiffuseAlbedo;
layout (binding = 26, set = 0, rgba16f) uniform image2D imgDlssSpecularAlbedo;
layout (binding = 27, set = 0, rgba16f) uniform image2D imgDlssNormalRoughness;
layout (binding = 28, set = 0, r32f)    uniform image2D imgDlssSpecHitDist;

// Shared AAA Thin-Walled Foliage BSDF helpers (used by BOTH 04_terrain_pbr.rchit AND primary_raygen_impl.glsl Hybrid Meshlet G-Buffer!)
vec3 evaluateBeerLambertChlorophyllTint(vec3 albedo, float opticalDepth) {
    float maxC = max(albedo.r, max(albedo.g, albedo.b));
    float minC = min(albedo.r, min(albedo.g, albedo.b));
    float sat = (maxC > 1e-4) ? ((maxC - minC) / maxC) : 0.0;
    float greenBias = smoothstep(0.92, 1.14, albedo.g / max(max(albedo.r, albedo.b), 0.02));
    vec3 chloroAbsorb = exp(-opticalDepth * vec3(1.52, 0.30, 2.28));
    vec3 leafGreen = max(albedo, vec3(0.03, 0.08, 0.02)) * chloroAbsorb * 2.25;
    vec3 petalTrans = pow(clamp(albedo, vec3(0.04), vec3(1.0)), vec3(1.0 + opticalDepth * 0.38)) * mix(vec3(1.0), vec3(1.18, 1.12, 1.02), clamp(sat, 0.0, 1.0));
    return clamp(mix(petalTrans, leafGreen, greenBias), vec3(0.0), vec3(1.75));
}

float evaluateHenyeyGreensteinFoliage(float cosTheta, float g) {
    float g2 = g * g;
    float denom = max(0.08, 1.0 + g2 - 2.0 * g * cosTheta);
    return clamp((1.0 - g2) / (4.0 * PI * denom * sqrt(denom)), 0.0, 2.6);
}

vec3 evaluateAaaFoliageLightTrans(vec3 N, vec3 V, vec3 L, vec3 albedo, vec3 lightColor, float opticalDepth) {
    float hg = evaluateHenyeyGreensteinFoliage(clamp(dot(-V, L), -1.0, 1.0), 0.62);
    float backWrap = clamp((dot(-N, L) + 0.55) / 1.55, 0.0, 1.0);
    float frontWrap = clamp((dot(N, L) + 0.35) / 1.35, 0.0, 1.0);
    float phase = clamp(hg * 0.68 + backWrap * 0.55 + frontWrap * 0.18, 0.0, 2.4);
    vec3 tint = evaluateBeerLambertChlorophyllTint(albedo, opticalDepth);
    return tint * lightColor * (phase * (1.0 / PI));
}

vec3 evaluateAaaFoliageCuticleSpec(vec3 N, vec3 V, vec3 L, float cuticleRough, vec3 lightColor) {
    float NdotL = max(0.0, dot(N, L));
    if (NdotL <= 0.001) return vec3(0.0);
    float NdotV = max(0.02, dot(N, V));
    vec3 H = normalize(V + L);
    float NdotH = max(0.0, dot(N, H));
    float VdotH = max(0.0, dot(V, H));
    float a = clamp(cuticleRough, 0.14, 0.38);
    a *= a;
    float a2 = max(1e-4, a * a);
    float den = NdotH * NdotH * (a2 - 1.0) + 1.0;
    float D = a2 / (PI * den * den + 1e-5);
    float F = 0.055 + 0.945 * jzPow5(clamp(1.0 - VdotH, 0.0, 1.0));
    float gV = NdotL * sqrt((-NdotV * a2 + NdotV) * NdotV + a2);
    float gL = NdotV * sqrt((-NdotL * a2 + NdotL) * NdotL + a2);
    float G = 0.5 / max(gV + gL, 1e-5);
    return lightColor * min(D * F * G * NdotL * 1.25, 3.8);
}

vec3 evaluateAaaFoliageSkyCanopy(vec3 N, vec3 V, vec3 albedo, vec3 skyZenith, vec3 skyHorizon, float skyLightNorm, float envAmbient, float cuticleRough) {
    vec3 R = reflect(-V, N);
    float ndv = max(0.03, dot(N, V));
    float fresnel = 0.055 + (1.0 - 0.055) * jzPow5(clamp(1.0 - ndv, 0.0, 1.0));
    vec3 reflSky = mix(skyHorizon * 0.85, skyZenith * 1.35, clamp(R.y * 0.55 + 0.45, 0.0, 1.0)) * max(0.26, envAmbient);
    float skyOpen = max(skyLightNorm * skyLightNorm, 0.08);
    vec3 cuticleRefl = reflSky * (fresnel * mix(1.25, 0.45, clamp((cuticleRough - 0.14) / 0.24, 0.0, 1.0)) * skyOpen);
    float upLook = smoothstep(-0.25, 0.70, -V.y);
    float underLeafFace = smoothstep(-0.55, 0.45, -N.y);
    float canopySky = max(skyLightNorm, 0.26);
    vec3 overheadSky = mix(skyHorizon * 0.80, skyZenith * 1.45, clamp(0.45 + upLook * 0.55, 0.0, 1.0)) * max(0.30, envAmbient);
    vec3 chloroTint = evaluateBeerLambertChlorophyllTint(albedo, 0.74);
    vec3 underCanopyGlow = chloroTint * overheadSky * (canopySky * (0.20 + 0.72 * upLook + 0.34 * underLeafFace) * 0.78);
    return cuticleRefl + underCanopyGlow;
}

// Evaluates Hardware-Rasterized 1K..8K Sun/Moon Shadow Map via native TMU Hardware PCF (0 RT rays!).
// camera.sunShadowParams.x: 0.0 = off, 1.0 = Sun shadow map (day), 2.0 = Moon shadow map (night).
float sampleCelestialShadowMapPcf(
    vec3 worldPos,
    vec3 normalDir,
    float hitDist,
    vec2 blueNoise,
    bool highQualityPcf,
    bool isMoonCaster,
    out bool inShadowBounds) {
    inShadowBounds = false;
    bool modeMatch = isMoonCaster
    ? (camera.sunShadowParams.x > 1.5)
    : (camera.sunShadowParams.x > 0.5 && camera.sunShadowParams.x < 1.5);
    if (!modeMatch) {
        return 1.0;
    }
    // Scale normal offset gently with shadow map resolution (finer bias at 4K/8K, safer bias at 1K)
    float invRes = max(camera.sunShadowParams.y, 1.0 / 8192.0);
    float resScale = clamp(invRes * 2048.0, 0.45, 1.65);
    float nBias = ((highQualityPcf ? 0.085 : 0.14) * resScale) + clamp(hitDist * 0.0012, 0.0, 0.14);
    vec3 relPos = (worldPos + normalDir * nBias) - camera.sunShadowOriginRadius.xyz;
    vec4 sc = camera.sunShadowViewProj * vec4(relPos, 1.0);
    vec2 suv = sc.xy * 0.5 + 0.5;
    float edgeDist = min(min(suv.x, 1.0 - suv.x), min(suv.y, 1.0 - suv.y));
    if (edgeDist <= 0.015 || sc.z <= 0.001 || sc.z >= 0.999) {
        return 1.0;
    }
    inShadowBounds = true;
    float refZ = sc.z - (0.00055 * resScale);
    if (!highQualityPcf) {
        // 1-tap native hardware 2x2 bilinear PCF on TMU (zero RT shadow rays for GI bounces & reflections!)
        return textureLod(sunShadowMapSampler, vec3(suv, refZ), 0.0);
    }
    // 5-tap blue-noise-rotated Vogel disk Hardware PCF (20 hardware depth comparisons -> silky soft penumbras!)
    float sSoft = camera.sunShadowParams.z;
    float radiusTexels = (sSoft < 0.5) ? 0.85 : ((sSoft > 1.5) ? 2.60 : 1.55);
    float filterR = invRes * radiusTexels;
    float rot = blueNoise.x * 6.2831853;
    float cs = cos(rot);
    float sn = sin(rot);
    float acc = textureLod(sunShadowMapSampler, vec3(suv, refZ), 0.0);
    const vec2 pcfDisk[4] = vec2[4](
        vec2(0.54, 0.22),
        vec2(-0.36, 0.66),
        vec2(-0.74, -0.34),
        vec2(0.42, -0.82)
    );
    for (int i = 0; i < 4; i++) {
        vec2 o = pcfDisk[i];
        vec2 ro = vec2(o.x * cs - o.y * sn, o.x * sn + o.y * cs) * filterR;
        acc += textureLod(sunShadowMapSampler, vec3(suv + ro, refZ), 0.0);
    }
    return acc * 0.20;
}

float sampleSunShadowMapPcf(
    vec3 worldPos,
    vec3 normalDir,
    float hitDist,
    vec2 blueNoise,
    bool highQualityPcf,
    out bool inShadowBounds) {
    return sampleCelestialShadowMapPcf(worldPos, normalDir, hitDist, blueNoise, highQualityPcf, false, inShadowBounds);
}

uint computeIrradianceBrickIndex(vec3 worldPos) {
    // 2x2x2m brick grid toroidally wrapped across 32x16x32 around world coordinates
    ivec3 b = ivec3(floor(worldPos * 0.5));
    uvec3 wrapped = uvec3(b.x & 31, b.y & 15, b.z & 31);
    return (wrapped.y << 10u) | (wrapped.z << 5u) | wrapped.x;
}

vec3 queryIrradianceBrickCache(vec3 worldPos) {
    uint idx = computeIrradianceBrickIndex(worldPos);
    vec4 entry = irradianceBricks[idx];
    if (entry.a < 0.25 || any(isnan(entry.rgb)) || any(isinf(entry.rgb))) {
        return vec3(0.0);
    }
    return clamp(entry.rgb, vec3(0.0), vec3(12.0));
}

void depositIrradianceBrickCache(vec3 worldPos, vec3 irr) {
    if (any(isnan(irr)) || any(isinf(irr))) return;
    vec3 clamped = clamp(irr, vec3(0.0), vec3(12.0));
    uint idx = computeIrradianceBrickIndex(worldPos);
    vec4 prev = irradianceBricks[idx];
    if (any(isnan(prev)) || any(isinf(prev)) || prev.a < 0.01) {
        irradianceBricks[idx] = vec4(clamped, 1.0);
    } else {
        float nextW = min(prev.a + 1.0, 24.0);
        float alpha = max(0.08, 1.0 / nextW);
        irradianceBricks[idx] = vec4(mix(prev.rgb, clamped, alpha), nextW);
    }
}

vec4 sampleOpenVklVolumeRGBA(vec3 worldPos) {
    if (!isOpenVklVolumeActive()) return vec4(0.0);
    vec3 rel;
    if (camera.vklVolumeOrigin.w > 0.5) {
        // Anchor strictly to the uploaded 3D volume snapshot's EXACT world origin -> ZERO camera-drag/world-drift!
        rel = (worldPos - camera.vklVolumeOrigin.xyz) / vec3(320.0, 160.0, 320.0);
    } else {
        rel = (worldPos - camera.camPos.xyz) / vec3(320.0, 160.0, 320.0) + vec3(0.5);
    }
    if (any(lessThan(rel, vec3(0.0))) || any(greaterThan(rel, vec3(1.0)))) {
        return vec4(0.0);
    }
    vec4 s = textureLod(openVklVolumeSampler, rel, 0.0);
    return vec4(max(0.0, s.r), max(0.0, s.g), clamp(s.b, 0.04, 0.98), clamp(s.a, -1.0, 1.0));
}

float sampleOpenVklAtmoDensity(vec3 worldPos) {
    return sampleOpenVklVolumeRGBA(worldPos).r;
}

// -----------------------------------------------------------------------------
// Set 1: 5-Channel Auto-PBR Texture Array Suite (1K UASTC -> BC7 KTX2) + Bindless
// -----------------------------------------------------------------------------
//   Binding 0: BlockTextures       -> _diffuseOriginal (VK_FORMAT_BC7_SRGB_BLOCK)
//   Binding 1: BlockNormalTextures -> _normal [0,1] -> *2-1 (VK_FORMAT_BC7_UNORM_BLOCK)
//   Binding 2: BlockAoTextures     -> _ao .r (VK_FORMAT_BC7_UNORM_BLOCK)
//   Binding 3: BlockEdgeTextures   -> _edge .r (VK_FORMAT_BC7_UNORM_BLOCK)
//   Binding 4: BlockRHGSBMTextures -> _rhgsbm: .r=Heightness, .g=Smoothness, .b=Metalness (VK_FORMAT_BC7_UNORM_BLOCK)
//   Binding 5: globalTextures[]    -> Bindless 2D textures for dynamic Entity skins & custom Atlases
// -----------------------------------------------------------------------------
layout(binding = 0, set = 1) uniform sampler2DArray BlockTextures;
layout(binding = 1, set = 1) uniform sampler2DArray BlockNormalTextures;
layout(binding = 2, set = 1) uniform sampler2DArray BlockAoTextures;
layout(binding = 3, set = 1) uniform sampler2DArray BlockEdgeTextures;
layout(binding = 4, set = 1) uniform sampler2DArray BlockRHGSBMTextures;
layout(binding = 5, set = 1) uniform sampler2D globalTextures[];

// Per-slice .ktx2.mcmeta Emissive Hue-Band & Light-Level Config (96 bytes = 6 x vec4)
struct EmissiveSliceConfig {
    vec4 header;      // x = lightLevel/15 (0 = none), y = blindScanWeight, z = darkDamp, w = maxHdrGain
    vec4 band[4];     // x = hueMin/360, y = hueMax/360, z = satMin, w = emission
    vec4 bandValMin;  // valMin for bands 0..3
    vec4 uvBounds;    // xy = (uScale, vScale) for rectangular 1K-base KTX2 inside square 2D array (default 1.0, 1.0)
};

layout(binding = 6, set = 1, std430) readonly buffer EmissiveConfigSSBO {
    EmissiveSliceConfig emissiveConfigs[];
};

vec2 getSliceUvScale(uint sliceId) {
    vec2 raw = emissiveConfigs[int(min(sliceId, 1023u))].uvBounds.xy;
    return vec2(raw.x > 0.01 ? min(raw.x, 1.0) : 1.0, raw.y > 0.01 ? min(raw.y, 1.0) : 1.0);
}
layout (binding = 7, set = 1) uniform sampler2DArray ItemAoEdgeTextures; // Packed BC5_UNORM (.r=AO, .g=Edge)

// Converts perceptual RGB [0,1] to HSV (h in [0,1], s in [0,1], v in [0,1]) for .mcmeta Hue-band emissive matching
vec3 rgbToHsv(vec3 c) {
    vec4 K = vec4(0.0, -1.0 / 3.0, 2.0 / 3.0, -1.0);
    vec4 p = mix(vec4(c.bg, K.wz), vec4(c.gb, K.xy), step(c.b, c.g));
    vec4 q = mix(vec4(p.xyw, c.r), vec4(c.r, p.yzx), step(p.x, c.r));
    float d = q.x - min(q.w, q.y);
    float e = 1.0e-5;
    return vec3(abs(q.z + (q.w - q.y) / (6.0 * d + e)), d / (q.x + e), q.x);
}

// Smooth wrapped circular hue-range membership in [0, 1] with +/-12 deg soft feathering (handles 345..20 deg red wrap!)
float hueBandWeight(float h, float hMin, float hMax) {
    const float feather = 12.0 / 360.0;
    float span = fract(hMax - hMin);
    if (span < 1e-4) return 1.0;
    float distFromMin = fract(h - hMin);
    if (distFromMin <= span) {
        return 1.0;
    }
    float distToMin = 1.0 - distFromMin;
    float distToMax = distFromMin - span;
    float outsideDist = min(distToMin, distToMax);
    return 1.0 - smoothstep(0.0, feather, outsideDist);
}

// -----------------------------------------------------------------------------
// Push Constants (Per-Frame / Per-Dispatch Tuning)
// -----------------------------------------------------------------------------
layout(push_constant) uniform PushConstants {
    uint maxBounces;
    uint samplesPerPixel;
    float rayMinDist;
    float rayMaxDist;
    uint enableGI;
    uint enableShadows;
    float roughnessThreshold;
    float exposure;
} push;

// -----------------------------------------------------------------------------
// Ray Payloads (FP16-Compressed for High SM Warp Occupancy & Zero Register Spills)
// Keeps worldPos + hitT + rngSeed + integer flags in FP32 while packing all unit
// normals, albedo, HDR radiance (<=60000), and material scalars into native FP16.
// -----------------------------------------------------------------------------
struct HitPayload {
    vec3      worldPos;          // Full FP32 world coordinates (supports +/-30M Minecraft coords)
    float     hitT;              // Full FP32 ray distance
    uint      hitKind;           // 0 = miss, 1 = opaque, 2 = translucent
    uint      rngSeed;           // Propagated 32-bit PCG seed
    uint      bounceIndex;       // 0 = primary ray, 1+ = indirect bounces
    uint      transKind;         // 0 = opaque, 1..3/5..7 = water/glass/diamond, 4 = spec refl, 10 = glint, 11 = raster-only
    f16vec3   radiance;          // Clamped HDR radiance (FP16 max ~65504)
    float16_t roughness;         // Perceptual roughness [0.045, 1]
    f16vec3   normal;            // Shading unit normal
    float16_t metallic;          // Metalness [0, 1]
    f16vec3   albedo;            // Linear albedo [0, 1]
    float16_t transmittance;     // Scalar optical transmittance T in [0, 1]
    f16vec3   transmittanceTint; // Cumulative colored transmittance
    float16_t ao;                // Sampled PBR ambient occlusion [0, 1]
    f16vec3   geomNormal;        // True geometric triangle normal
    float16_t skyLight;          // Minecraft UV2 skylight [0, 1]
    f16vec3   waterColor;        // Linear biome water tint / tangent / unified emissive color
    float16_t sunVisibility;     // Direct solar shadow visibility [0, 1]
    float16_t hitAlpha;          // Surface diffuse alpha [0, 1]
    float16_t emissiveMask;      // Soft-knee HDR emissive mask [0, 1]
    float16_t blockLight;        // Minecraft UV2 local block light [0, 1]
};

struct ShadowPayload {
    float16_t visibility;        // 1.0 = fully lit, 0.0 = fully occluded
    f16vec3   shadowColorTint;   // Colored caustic shadow tint from stained glass panes
};

f16vec3 toFp16Hdr(vec3 v) {
    return f16vec3(clamp(v, vec3(0.0), vec3(60000.0)));
}

f16vec3 toFp16Norm3(vec3 v) {
    return f16vec3(clamp(v, vec3(-1.0), vec3(1.0)));
}

f16vec3 toFp16Unit3(vec3 v) {
    return f16vec3(clamp(v, vec3(0.0), vec3(1.0)));
}

float16_t toFp16Unit(float x) {
    return float16_t(clamp(x, 0.0, 1.0));
}

void initHitPayload(out HitPayload p, vec3 farWorldPos, float maxT, float rough, uint seed, uint bounce, uint transKind, vec3 initWaterCol) {
    p.worldPos = farWorldPos;
    p.hitT = maxT;
    p.hitKind = 0u;
    p.rngSeed = seed;
    p.bounceIndex = bounce;
    p.transKind = transKind;
    p.radiance = f16vec3(0.0);
    p.roughness = toFp16Unit(rough);
    p.normal = f16vec3(0.0, 1.0, 0.0);
    p.metallic = float16_t(0.0);
    p.albedo = f16vec3(0.0);
    p.transmittance = float16_t(1.0);
    p.transmittanceTint = f16vec3(1.0);
    p.ao = float16_t(1.0);
    p.geomNormal = f16vec3(0.0, 1.0, 0.0);
    p.skyLight = float16_t(1.0);
    p.waterColor = toFp16Hdr(initWaterCol);
    p.sunVisibility = float16_t(0.0);
    p.hitAlpha = float16_t(1.0);
    p.emissiveMask = float16_t(0.0);
    p.blockLight = float16_t(0.0);
}

// -----------------------------------------------------------------------------
// Shared HDR Skybox Panorama & Image-Based Lighting (IBL) Helpers
// -----------------------------------------------------------------------------

// Maps 3D normalized ray direction to 2D equirectangular UV [0, 1]
vec2 dirToEquirectangularUV(vec3 dir) {
    float phi = atan(dir.z, dir.x); // [-PI, PI]
    float theta = asin(clamp(dir.y, -1.0, 1.0)); // [-PI/2, PI/2]
    float u = phi / (2.0 * PI) + 0.5;
    float v = 0.5 - theta / PI;
    return vec2(u, v);
}

// Inverse equirectangular mapping: UV [0, 1]^2 -> unit 3D world direction
vec3 equirectangularUVToDir(vec2 uv) {
    float phi   = (uv.x - 0.5) * (2.0 * PI);
    float theta = (0.5 - uv.y) * PI;
    float cosT  = cos(theta);
    return vec3(cosT * cos(phi), sin(theta), cosT * sin(phi));
}

// Perceptual + chromatic energy metric (preserves saturated red magma, violet obsidian, cyan sculk & sky colors)
float computeLuminanceEnergy(vec3 linearRgb) {
    float luma = dot(max(linearRgb, vec3(0.0)), LUMA_WEIGHTS);
    float peak = max(linearRgb.r, max(linearRgb.g, linearRgb.b));
    return mix(luma, peak, 0.45);
}

// Soft-knee HDR contrast mask for skybox IBL: gently boosts brightest sky/cloud/horizon pixels & softly damps dark void
vec3 applySoftSkyHdrContrast(vec3 skyRad, float skyMean) {
    float lum = computeLuminanceEnergy(skyRad);
    float rel = lum / max(skyMean, 0.04);
    // Smooth C1 ramp around global mean: dark patches ease to 0.62x, bright sunlit clouds/horizon lift up to 1.42x
    float brightRamp = smoothstep(0.65, 2.20, rel);
    float darkRamp   = smoothstep(0.08, 0.95, rel);
    float gain = mix(0.62, 1.0, darkRamp) * mix(1.0, 1.42, brightRamp);
    return skyRad * gain;
}

// Samples equirectangular HDR KTX2 panorama with explicit textureLod() so atan(dir.z, dir.x)
// never triggers screen-space dFdx mipmap spikes along the -PI/+PI meridian, while hardware
// VK_SAMPLER_ADDRESS_MODE_REPEAT handles seamless horizontal bilinear wrap at u = 0 / 1.
vec3 samplePanoramaLod(sampler2D pano, vec2 uv, float lod) {
    float u = fract(uv.x);
    float v = clamp(uv.y, 0.0005, 0.9995);
    return textureLod(pano, vec2(u, v), lod).rgb;
}

vec3 sampleSeamlessPanorama(sampler2D pano, vec2 uv, float lod) {
    float u = fract(uv.x);
    float d = min(u, 1.0 - u);
    vec3 primary = samplePanoramaLod(pano, vec2(u, uv.y), lod);
    if (d >= 0.035) {
        return primary;
    }
    vec3 opposite = samplePanoramaLod(pano, vec2(1.0 - u, uv.y), lod);
    float w = 0.5 * (1.0 - smoothstep(0.0, 0.035, d));
    return mix(primary, opposite, w);
}

// Evaluates blended Day/Night BC6H HDR Skybox with C-infinity spherical sunrise/sunset reddening
// Skips sampling unused day/night panorama outside twilight transition (cuts skybox texture fetches by 50%)
vec3 samplePanoramicSky(vec3 dir, vec3 sunDir, float skyLod, out float outTwilight) {
    vec2 skyUV = dirToEquirectangularUV(dir);
    if (isNetherDimension()) {
        outTwilight = 0.0;
        // Seamless 4K volcanic Nether panorama blended with subtle atmospheric depth
        vec3 netherTex = sampleSeamlessPanorama(skyboxNetherSampler, skyUV, skyLod);
        float horiz = exp(-abs(dir.y) * 3.2);
        vec3 atmoFloor = mix(vec3(0.08, 0.012, 0.008), vec3(0.32, 0.048, 0.014), horiz);
        return max(netherTex * 1.15, atmoFloor * 0.45);
    }
    if (isEndDimension()) {
        outTwilight = 0.0;
        return sampleSeamlessPanorama(skyboxEndSampler, skyUV, skyLod) * 0.90;
    }
    float rawDay    = smoothstep(-0.22, 0.26, sunDir.y);
    float dayFactor = rawDay * rawDay * (3.0 - 2.0 * rawDay);

    vec3 panoramicSky;
    if (dayFactor >= 0.998) {
        panoramicSky = samplePanoramaLod(skyboxDaySampler, skyUV, skyLod) * 0.58;
    } else if (dayFactor <= 0.002) {
        panoramicSky = sampleSeamlessPanorama(skyboxNightSampler, skyUV, skyLod) * 0.90;
    } else {
        vec3 dayColor   = samplePanoramaLod(skyboxDaySampler, skyUV, skyLod);
        vec3 nightColor = sampleSeamlessPanorama(skyboxNightSampler, skyUV, skyLod);
        panoramicSky    = mix(nightColor * 0.90, dayColor * 0.58, dayFactor);
    }

    outTwilight = exp(-jzSqr((sunDir.y - 0.025) * (1.0 / 0.145)));
    if (outTwilight > 0.004) {
        float cosSun         = dot(dir, sunDir);
        float aboveHorizon   = smoothstep(-0.28, 0.04, dir.y);
        float yPos           = max(0.0, dir.y);
        float horizonBelt    = exp(-(yPos * yPos) * 14.0) * aboveHorizon;
        float midSkyBelt     = exp(-(yPos * yPos) * 3.8)  * aboveHorizon;

        float solarProximity = clamp(0.5 + 0.5 * cosSun, 0.0, 1.0);
        float wideSolarDome  = solarProximity * solarProximity;
        float mieLobe        = exp(-max(0.0, 1.0 - cosSun) * 3.2) * aboveHorizon;

        vec3 cloudWarmTint = mix(vec3(1.0), vec3(1.42, 0.72, 0.46),
                                 outTwilight * (0.35 + 0.65 * wideSolarDome) * aboveHorizon);
        panoramicSky *= cloudWarmTint;

        vec3 sunsetCore    = vec3(1.15, 0.34, 0.09) * mieLobe * (0.55 + 0.45 * horizonBelt);
        vec3 horizonAmber  = vec3(0.75, 0.24, 0.10) * horizonBelt * (0.35 + 0.65 * wideSolarDome);
        vec3 antiSolarRose = vec3(0.32, 0.13, 0.19) * midSkyBelt * (1.0 - 0.5 * wideSolarDome);
        vec3 zenithDusk    = vec3(0.07, 0.04, 0.13) * (1.0 - horizonBelt) * aboveHorizon;

        panoramicSky += (sunsetCore * 0.85 + horizonAmber * 0.60 + antiSolarRose * 0.35 + zenithDusk * 0.25) * outTwilight;
    }
    return panoramicSky;
}

// Fixed orthonormal orbital great-circle basis for The End Black Hole -> C-infinity continuous around all 360 deg (zero zenith/nadir gimbal flip!)
void getEndBlackHoleOrbitBasis(out vec3 orbitU, out vec3 orbitV, out vec3 orbitPole) {
    orbitU = normalize(vec3(0.86, 0.0, -0.44));
    vec3 rawV = vec3(-0.14, 0.92, 0.34);
    orbitV = normalize(rawV - orbitU * dot(rawV, orbitU));
    orbitPole = normalize(cross(orbitU, orbitV));
}

// Returns the orbiting unit world direction of The End cosmic Black Hole driven by live cycles speed
vec3 getEndBlackHoleDir(float timeSec) {
    vec3 orbitU, orbitV, orbitPole;
    getEndBlackHoleOrbitBasis(orbitU, orbitV, orbitPole);
    float phase = ((camera.shaderFlags2.z & (1u << 13u)) != 0u)
    ? camera.shaderParams1.y
    : ((timeSec / 1200.0) * (2.0 * PI) + 0.56);
    return normalize(orbitU * cos(phase) + orbitV * sin(phase));
}

// Smooth orbital Bishop tangent frame (bhDir, bhTangent, orbitPole) anchored away from worldUp +/-Y poles
// so passing directly overhead (zenith) or directly underfoot (nadir) NEVER snaps or twists!
void getEndBlackHoleFrame(vec3 bhDir, out vec3 bhTangent, out vec3 orbitPole, out vec3 diskN, out vec3 diskU, out vec3 diskV) {
    vec3 orbitU, orbitV;
    getEndBlackHoleOrbitBasis(orbitU, orbitV, orbitPole);
    float cPh = dot(bhDir, orbitU);
    float sPh = dot(bhDir, orbitV);
    bhTangent = normalize(orbitV * cPh - orbitU * sPh);
    // Steady ~11 deg accretion inclination inside smooth Bishop frame (iconic Gargantua arches + sleek wings)
    diskN = normalize(bhTangent * 0.95 + bhDir * 0.195 + orbitPole * 0.245);
    diskU = normalize(cross(orbitPole, diskN));
    diskV = cross(diskN, diskU);
}

// Analytical elliptical area-light radiance lobe of the #8000FF accretion disk for Specular IBL & RT Sky IBL
vec3 evaluateEndBlackHoleDiskLighting(vec3 dir, float angularSpread) {
    if (!isEndBlackHoleEnabled()) {
        return vec3(0.0);
    }
    vec3 bhDir = getEndBlackHoleDir(camera.camPos.w);
    vec3 bhTangent, orbitPole, diskN, diskU, diskV;
    getEndBlackHoleFrame(bhDir, bhTangent, orbitPole, diskN, diskU, diskV);

    float cosA = dot(dir, bhDir);
    if (cosA <= -0.35) {
        return vec3(0.0);
    }

    float bhScale = getEndBlackHoleSize();
    float bhDist = 46.0 / bhScale;
    float angMajor = clamp(atan(16.2, bhDist), 0.10, 0.72);
    float angMinor = angMajor * 0.56;

    float spread = max(angularSpread, 0.045);
    float sigU = sqrt(angMajor * angMajor + spread * spread);
    float sigV = sqrt(angMinor * angMinor + spread * spread);

    vec3 rel = dir - bhDir * cosA;
    float uComp = dot(rel, diskU);
    float nComp = dot(rel, diskN);
    float q2 = (uComp * uComp) / (sigU * sigU + 1e-4) + (nComp * nComp) / (sigV * sigV + 1e-4);
    float angPenalty = max(0.0, 0.25 - cosA);
    float lobe = exp(-0.82 * q2 - 4.0 * angPenalty * angPenalty);

    // Subtle shadow notch only when mirror-sharp reflection resolves inside the photon ring
    if (spread < 0.14) {
        float rShadow = clamp(atan(1.65, bhDist), 0.015, 0.18);
        float dAng2 = dot(rel, rel) / (rShadow * rShadow + 1e-5);
        float holeMask = smoothstep(0.55, 1.85, dAng2 + spread * 12.0);
        lobe *= holeMask;
    }

    // Subtle Doppler wing asymmetry along diskU (#4D79FF approaching blueshift vs #8000FF electric purple)
    float wingSide = clamp(uComp / max(sigU, 0.08), -1.0, 1.0);
    vec3 colSpine = vec3(0.280, 0.032, 1.180); // #8000FF linear anchor + slight plasma warmth
    vec3 colHot = vec3(0.680, 0.340, 1.380); // #E0B0FF / lavender accretion core
    vec3 colBlue = vec3(0.085, 0.210, 1.280); // #4D79FF Doppler approaching limb

    vec3 diskTint = mix(colSpine, colBlue, clamp(-wingSide * 0.42, 0.0, 0.48));
    diskTint = mix(diskTint, colHot, exp(-q2 * 1.4) * 0.45);

    float energyScale = (angMajor * angMinor / (sigU * sigV + 1e-4)) * mix(1.05, 2.35, clamp((bhScale - 0.35) / 2.15, 0.0, 1.0));
    return diskTint * lobe * energyScale * 1.55;
}

// Analytical extended spherical-cap + toroidal wrapped irradiance from the accretion disk for End islands Diffuse IBL
vec3 evaluateEndBlackHoleDiffuseIrradiance(vec3 N) {
    if (!isEndBlackHoleEnabled()) {
        return vec3(0.0);
    }
    vec3 bhDir = getEndBlackHoleDir(camera.camPos.w);
    vec3 bhTangent, orbitPole, diskN, diskU, diskV;
    getEndBlackHoleFrame(bhDir, bhTangent, orbitPole, diskN, diskU, diskV);

    float bhScale = getEndBlackHoleSize();
    float bhDist = 46.0 / bhScale;
    float angMajor = clamp(atan(15.2, bhDist), 0.12, 0.72);
    float sinCap = sin(clamp(angMajor * 1.20 + 0.18, 0.22, 0.94));

    float NdotBH = dot(N, bhDir);
    // Wide luminous plasma torus wraps gracefully past strict hemisphere terminator
    float wrapCos = clamp((NdotBH + sinCap * 0.58) / (1.0 + sinCap * 0.58), 0.0, 1.0);
    float directCos = clamp(NdotBH, 0.0, 1.0);
    float irrTerm = pow(wrapCos, 1.35) * 0.78 + directCos * 0.52;

    // Gentle Doppler hue variation across cliffs & curved island slopes
    float sideShift = clamp(-dot(N, diskU), 0.0, 1.0);
    vec3 irrPurple = vec3(0.420, 0.095, 1.240); // Vivid #8000FF / #9D4EDD accretion wash on End stone
    vec3 irrBlue = vec3(0.220, 0.275, 1.320); // #4D79FF approaching Doppler tint
    vec3 irrColor = mix(irrPurple, irrBlue, sideShift * 0.32);

    float sizePower = mix(0.68, 1.48, clamp((bhScale - 0.35) / 2.15, 0.0, 1.0));
    return irrColor * irrTerm * sizePower * 0.86;
}

// Stationary high-altitude celestial anchor for The End Pulsar/Magnetar (fixed sky dome coordinate; cycles -> pulse rate)
vec3 getEndPulsarDir(float timeSec) {
    return normalize(vec3(-0.58, 0.54, 0.61));
}

void getEndPulsarAxes(vec3 pDir, out vec3 spinAxis, out vec3 spinU, out vec3 spinV, out vec3 magAxis) {
    vec3 refAxis = normalize(vec3(0.18, 0.94, 0.28));
    vec3 pRight = normalize(cross(refAxis, pDir));
    vec3 pUp = cross(pDir, pRight);
    spinAxis = normalize(pUp * 0.72 + pRight * 0.66 - pDir * 0.21);
    spinU = normalize(cross(pDir, spinAxis));
    spinV = cross(spinAxis, spinU);
    float spinPh = getEndPulsarSpinPhase();
    vec3 eqDir = spinU * cos(spinPh) + spinV * sin(spinPh);
    // ~42 deg magnetic dipole obliquity keeps bright polar radiation jets dramatically sweeping across view
    magAxis = normalize(spinAxis * 0.74 + eqDir * 0.67);
}

// Analytical #0080FF + #00FF80 Pulsar pulse/sweep surge (0..1) driven by continuous rotation & pulse phase
float evaluateEndPulsarBeamAim(vec3 pDir, vec3 magAxis) {
    float geoAim = pow(abs(dot(magAxis, -pDir)), 2.6);
    float harmonicPulse = 0.5 + 0.5 * cos(getEndPulsarSpinPhase() * 2.0);
    return clamp(geoAim * 0.65 + harmonicPulse * 0.45, 0.0, 1.0);
}

// Analytical #0080FF Magnetar/Pulsar Specular IBL & RT Sky IBL lobe (core + sweeping magnetic jets)
vec3 evaluateEndPulsarSpecLobe(vec3 dir, float angularSpread) {
    if (!isEndPulsarEnabled()) {
        return vec3(0.0);
    }
    vec3 pDir = getEndPulsarDir(camera.camPos.w);
    vec3 spinAxis, spinU, spinV, magAxis;
    getEndPulsarAxes(pDir, spinAxis, spinU, spinV, magAxis);

    float cosA = dot(dir, pDir);
    if (cosA <= -0.35) {
        return vec3(0.0);
    }

    float pScale = getEndPulsarSize();
    float pDist = 62.0 / pScale;
    float spread = max(angularSpread, 0.04);

    // Core spherical flare + elongated magnetic beam alignment
    float angCore = clamp(atan(4.2, pDist), 0.04, 0.36);
    float sigCore = sqrt(angCore * angCore + spread * spread);
    vec3 rel = dir - pDir * cosA;
    float rAng2 = dot(rel, rel) / (sigCore * sigCore + 1e-4);
    float angJet = clamp(atan(18.0, pDist), 0.10, 0.72);
    float sigJet = sqrt(angJet * angJet + spread * spread);
    float jetPara = dot(rel, magAxis);
    float jetPerp = length(rel - magAxis * jetPara);
    float jetLobe = exp(-(jetPara * jetPara) / (sigJet * sigJet + 1e-4)
    - (jetPerp * jetPerp) / ((sigCore * sigCore) * 1.4 + 1e-4));

    float aimSurge = evaluateEndPulsarBeamAim(pDir, magAxis);
    vec3 colCore = vec3(0.2159, 0.5271, 1.0000); // #80C0FF high-energy core
    vec3 colAzure = vec3(0.0000, 0.2159, 1.0000); // #0080FF electric azure spine
    vec3 colTailViolet = vec3(0.0242, 0.0000, 0.2159); // #2B0080 subtle cobalt-violet bridge

    float coreSpot = exp(-0.85 * rAng2);
    vec3 lobeCol = mix(colAzure, colCore, clamp(coreSpot * 0.65 + aimSurge * 0.45, 0.0, 0.90));
    lobeCol = mix(lobeCol, colTailViolet, smoothstep(0.15, 0.75, angularSpread) * 0.18);

    float sizeScale = mix(0.70, 2.05, clamp((pScale - 0.35) / 2.15, 0.0, 1.0));
    float energy = (coreSpot * (0.65 + 0.95 * aimSurge) + jetLobe * 0.58) * (angCore * angCore / (sigCore * sigCore + 1e-4));
    return lobeCol * energy * sizeScale * 1.35;
}

// Analytical #0080FF Pulsar/Magnetar Diffuse Irradiance for End Islands (sweeps dynamically with pulse peaks)
vec3 evaluateEndPulsarDiffuseIrradiance(vec3 N) {
    if (!isEndPulsarEnabled()) {
        return vec3(0.0);
    }
    vec3 pDir = getEndPulsarDir(camera.camPos.w);
    vec3 spinAxis, spinU, spinV, magAxis;
    getEndPulsarAxes(pDir, spinAxis, spinU, spinV, magAxis);

    float pScale = getEndPulsarSize();
    float aimSurge = evaluateEndPulsarBeamAim(pDir, magAxis);
    float sinCap = sin(clamp(atan(18.0, 62.0 / pScale), 0.16, 0.85));

    float NdotP = dot(N, pDir);
    float wrapCos = clamp((NdotP + sinCap * 0.45) / (1.0 + sinCap * 0.45), 0.0, 1.0);
    float directCos = clamp(NdotP, 0.0, 1.0);
    float irrTerm = pow(wrapCos, 1.45) * 0.58 + directCos * 0.62;

    vec3 colBase = vec3(0.005, 0.2159, 1.0000); // #0080FF electric azure
    vec3 colPeak = vec3(0.240, 0.5800, 1.2500); // #80C0FF -> #E6F2FF radiation surge
    vec3 irrCol = mix(colBase, colPeak, aimSurge * 0.65);

    float sizePower = mix(0.55, 1.35, clamp((pScale - 0.35) / 2.15, 0.0, 1.0));
    float pulseAmp = 0.62 + 0.88 * aimSurge;
    return irrCol * irrTerm * sizePower * pulseAmp;
}

// Hierarchical 3-Level GPU Mip-Tree Skybox Importance Sampler (Clarberg/Pharr 2D Warp over 64 sky cells)
// Scans the 4K HDR skybox mip pyramid in 12 L1-cached taps (2.5x faster than 5-level, ideal for diffuse sky IBL!)
void sampleImportanceSkyboxDirection(
        vec3 N, vec3 geomN, vec3 sunDir, float u1, float u2,
        out vec3 outDir, out vec3 outSkyRad, out float outPdf) {
    bool endDim = isEndDimension();
    int skyLevels = max(6, endDim ? textureQueryLevels(skyboxEndSampler) : textureQueryLevels(skyboxDaySampler));
    float unusedTw;
    // Measure global sky dome mean brightness from 1x1 top mip for soft-knee HDR masking
    vec3 skyGlobalAvg = samplePanoramicSky(vec3(0.0, 1.0, 0.0), sunDir, float(skyLevels - 1), unusedTw);
    float skyMeanLum  = max(computeLuminanceEnergy(skyGlobalAvg), 0.04);

    vec2 uvMin  = vec2(0.0, 0.0);
    vec2 uvSpan = vec2(1.0, 1.0);
    float pdfUV = 1.0;

    // 3 binary hierarchical splits in U and V -> 8x8 = 64 luminance-weighted importance cells
    for (int lvl = 0; lvl < 3; ++lvl) {
        float mip = clamp(float(skyLevels - 2 - lvl), 2.0, float(skyLevels - 1));
        vec2 c00 = uvMin + vec2(0.25, 0.25) * uvSpan;
        vec2 c10 = uvMin + vec2(0.75, 0.25) * uvSpan;
        vec2 c01 = uvMin + vec2(0.25, 0.75) * uvSpan;
        vec2 c11 = uvMin + vec2(0.75, 0.75) * uvSpan;

        vec3 d00 = equirectangularUVToDir(c00);
        vec3 d10 = equirectangularUVToDir(c10);
        vec3 d01 = equirectangularUVToDir(c01);
        vec3 d11 = equirectangularUVToDir(c11);

        float cos00 = max(0.05, cos((0.5 - c00.y) * PI));
        float cos10 = max(0.05, cos((0.5 - c10.y) * PI));
        float cos01 = max(0.05, cos((0.5 - c01.y) * PI));
        float cos11 = max(0.05, cos((0.5 - c11.y) * PI));

        // Gently guide coarse splits toward the upper hemisphere of N without hard-clipping boundary lobes
        float hemiEdge = mix(-0.40, -0.05, float(lvl) * 0.5);
        float h00 = 0.06 + 0.94 * smoothstep(hemiEdge, 0.35, dot(d00, N));
        float h10 = 0.06 + 0.94 * smoothstep(hemiEdge, 0.35, dot(d10, N));
        float h01 = 0.06 + 0.94 * smoothstep(hemiEdge, 0.35, dot(d01, N));
        float h11 = 0.06 + 0.94 * smoothstep(hemiEdge, 0.35, dot(d11, N));

        vec3 s00 = samplePanoramicSky(d00, sunDir, mip, unusedTw);
        vec3 s10 = samplePanoramicSky(d10, sunDir, mip, unusedTw);
        vec3 s01 = samplePanoramicSky(d01, sunDir, mip, unusedTw);
        vec3 s11 = samplePanoramicSky(d11, sunDir, mip, unusedTw);
        if (endDim && (isEndBlackHoleEnabled() || isEndPulsarEnabled())) {
            float cellSig = mix(0.45, 0.16, float(lvl) * 0.35);
            if (isEndBlackHoleEnabled()) {
                s00 += evaluateEndBlackHoleDiskLighting(d00, cellSig);
                s10 += evaluateEndBlackHoleDiskLighting(d10, cellSig);
                s01 += evaluateEndBlackHoleDiskLighting(d01, cellSig);
                s11 += evaluateEndBlackHoleDiskLighting(d11, cellSig);
            }
            if (isEndPulsarEnabled()) {
                s00 += evaluateEndPulsarSpecLobe(d00, cellSig);
                s10 += evaluateEndPulsarSpecLobe(d10, cellSig);
                s01 += evaluateEndPulsarSpecLobe(d01, cellSig);
                s11 += evaluateEndPulsarSpecLobe(d11, cellSig);
            }
        }

        float l00 = computeLuminanceEnergy(s00);
        float l10 = computeLuminanceEnergy(s10);
        float l01 = computeLuminanceEnergy(s01);
        float l11 = computeLuminanceEnergy(s11);

        // Soft-knee importance weight: concentrates rays onto brightest sky regions while preserving smooth coverage
        float w00 = max(1e-4, (0.04 * skyMeanLum + pow(max(l00, 0.0), 1.30)) * cos00 * h00);
        float w10 = max(1e-4, (0.04 * skyMeanLum + pow(max(l10, 0.0), 1.30)) * cos10 * h10);
        float w01 = max(1e-4, (0.04 * skyMeanLum + pow(max(l01, 0.0), 1.30)) * cos01 * h01);
        float w11 = max(1e-4, (0.04 * skyMeanLum + pow(max(l11, 0.0), 1.30)) * cos11 * h11);

        float wTop = w00 + w10;
        float wBot = w01 + w11;
        float pTop = clamp(wTop / max(wTop + wBot, 1e-6), 0.01, 0.99);

        float wL, wR;
        uvSpan *= 0.5;
        if (u2 < pTop) {
            u2 = u2 / pTop;
            pdfUV *= 2.0 * pTop;
            wL = w00; wR = w10;
        } else {
            u2 = (u2 - pTop) / (1.0 - pTop);
            uvMin.y += uvSpan.y;
            pdfUV *= 2.0 * (1.0 - pTop);
            wL = w01; wR = w11;
        }

        float pLeft = clamp(wL / max(wL + wR, 1e-6), 0.01, 0.99);
        if (u1 < pLeft) {
            u1 = u1 / pLeft;
            pdfUV *= 2.0 * pLeft;
        } else {
            u1 = (u1 - pLeft) / (1.0 - pLeft);
            uvMin.x += uvSpan.x;
            pdfUV *= 2.0 * (1.0 - pLeft);
        }
    }

    vec2 finalUV = clamp(uvMin + vec2(u1, u2) * uvSpan, vec2(0.0005), vec2(0.9995));
    outDir = equirectangularUVToDir(finalUV);
    float finalCosLat = max(0.08, cos((0.5 - finalUV.y) * PI));
    outPdf = max(0.04, pdfUV / (2.0 * PI * PI * finalCosLat));

    // Sample sky radiance at matched mip footprint and apply soft-knee HDR sky contrast
    vec3 rawSky = samplePanoramicSky(outDir, sunDir, 3.0, unusedTw);
    outSkyRad = applySoftSkyHdrContrast(rawSky, skyMeanLum);
    if (endDim) {
        if (isEndBlackHoleEnabled()) {
            outSkyRad += evaluateEndBlackHoleDiskLighting(outDir, 0.16);
        }
        if (isEndPulsarEnabled()) {
            outSkyRad += evaluateEndPulsarSpecLobe(outDir, 0.14);
        }
    }
}

// Locates the brightest nebula/spiral-galaxy core direction & color directly from skyboxEndSampler
// using a compact 8x3 mip-peak scan (fits in 1 GPU cache line), smoothly steered by the orbiting
// End Black Hole accretion disk when enabled so shadows, IBL & shafts follow its celestial orbit.
vec3 findEndNebulaKeyLight(out vec3 outKeyColor) {
    float scanMip = float(clamp(textureQueryLevels(skyboxEndSampler) - 4, 5, 9));
    vec3 bestDir = normalize(vec3(0.45, 0.62, -0.64));
    vec3 bestCol = vec3(0.62, 0.36, 0.96);
    float bestLum = -1.0;

    for (int iy = 0; iy < 3; ++iy) {
        float v = 0.14 + float(iy) * 0.14; // upper sky latitude band
        for (int ix = 0; ix < 8; ++ix) {
            float u = (float(ix) + 0.5) / 8.0;
            vec3 c = textureLod(skyboxEndSampler, vec2(u, v), scanMip).rgb;
            float l = dot(c, vec3(0.28, 0.52, 0.20));
            if (l > bestLum) {
                bestLum = l;
                bestCol = c;
                bestDir = equirectangularUVToDir(vec2(u, v));
            }
        }
    }
    vec3 nebCol = mix(max(bestCol, vec3(0.18, 0.10, 0.32)), vec3(0.74, 0.42, 1.08), 0.35);
    if (isEndBlackHoleEnabled()) {
        vec3 bhDir = getEndBlackHoleDir(camera.camPos.w);
        // End consists of floating islands: let the orbiting disk cast light both from above and onto cliff undersides
        float bhVis = smoothstep(-0.78, -0.22, bhDir.y);
        if (bhVis > 0.001) {
            bestDir = normalize(mix(bestDir, bhDir, bhVis));
            vec3 diskKey = vec3(0.56, 0.16, 1.48); // Electric #8000FF / plasma-lavender key light
            nebCol = mix(nebCol, diskKey, bhVis * 0.92);
        }
    }
    outKeyColor = nebCol;
    return bestDir;
}

// Fast hemisphere-integrated sky irradiance (upper sky dome + sunlit ground bounce).
// Never samples the black lower half of the equirectangular skybox for vertical walls or overhangs!
vec3 sampleFastSkyIrradiance(vec3 N, vec3 sunDir, bool endDim) {
    if (isNetherDimension()) {
        return vec3(0.32, 0.11, 0.06);
    }
    float unusedTw;
    if (endDim) {
        vec3 irr = samplePanoramicSky(N, sunDir, 6.0, unusedTw);
        vec3 baseEndIrr = irr * 0.54 + vec3(0.018, 0.010, 0.044);
        if (isEndBlackHoleEnabled()) {
            baseEndIrr += evaluateEndBlackHoleDiffuseIrradiance(N);
        }
        if (isEndPulsarEnabled()) {
            baseEndIrr += evaluateEndPulsarDiffuseIrradiance(N);
        }
        return baseEndIrr;
    }
    // Lift lookup into the upper bright sky dome (N.y == 0 vertical cliffs see 50% upper sky + 50% sunlit ground bounce)
    vec3 skyDir = normalize(vec3(N.x, max(0.18, N.y * 0.65 + 0.35), N.z));
    vec3 upperSky = samplePanoramicSky(skyDir, sunDir, 7.0, unusedTw);
    vec3 zenithSky = samplePanoramicSky(vec3(0.0, 1.0, 0.0), sunDir, 7.0, unusedTw);
    float skyHemiVis = clamp(0.50 + 0.50 * N.y, 0.16, 1.0);
    float dayFac = smoothstep(-0.14, 0.20, sunDir.y);
    vec3 horizonFallback = jzSrgbToLinear(clamp(camera.skyHorizon.rgb, vec3(0.03), vec3(1.0))) * mix(0.12, 0.58, dayFac);
    vec3 skyLobe = max(upperSky, horizonFallback * 0.45);
    // Warm sunlit ground bounce illuminating vertical walls and undersides from below
    vec3 groundBounce = (zenithSky * 0.38 + skyLobe * 0.62) * mix(0.24, 0.48, dayFac) * (1.0 - skyHemiVis);
    return skyLobe * mix(0.42, 1.0, skyHemiVis) + groundBounce;
}

// Hardware pre-convolved 3-tap upper-hemisphere panorama irradiance + physical ground bounce.
// Eliminates pitch-black vertical walls when equirectangular skybox has black ground below horizon!
vec3 sampleScannedPanoramaIrradiance(vec3 N, vec3 sunDir, bool endDim) {
    if (isNetherDimension()) {
        return vec3(0.32, 0.11, 0.06);
    }
    float scanMip = endDim ? 5.5 : 6.8;
    float unusedTw;
    if (endDim) {
        vec3 upAxisE = (abs(N.y) < 0.92) ? vec3(0.0, 1.0, 0.0) : vec3(1.0, 0.0, 0.0);
        vec3 TE = normalize(cross(upAxisE, N));
        vec3 BE = cross(N, TE);
        vec3 irrE = samplePanoramicSky(N, sunDir, scanMip, unusedTw) * 0.50
        + samplePanoramicSky(normalize(N * 0.65 + TE * 0.76), sunDir, scanMip, unusedTw) * 0.25
        + samplePanoramicSky(normalize(N * 0.65 - TE * 0.38 + BE * 0.66), sunDir, scanMip, unusedTw) * 0.25;
        vec3 baseEndIrr = irrE * 0.54 + vec3(0.018, 0.010, 0.044);
        if (isEndBlackHoleEnabled()) {
            baseEndIrr += evaluateEndBlackHoleDiffuseIrradiance(N);
        }
        if (isEndPulsarEnabled()) {
            baseEndIrr += evaluateEndPulsarDiffuseIrradiance(N);
        }
        return baseEndIrr;
    }

    // Clamp all 3 diffuse hemisphere probes into the bright upper sky dome, then blend with physical ground bounce
    vec3 skyBiasN = normalize(vec3(N.x, max(0.16, N.y * 0.68 + 0.34), N.z));
    vec3 upAxis = (abs(skyBiasN.y) < 0.92) ? vec3(0.0, 1.0, 0.0) : vec3(1.0, 0.0, 0.0);
    vec3 T = normalize(cross(upAxis, skyBiasN));
    vec3 B = cross(skyBiasN, T);

    vec3 d0 = skyBiasN;
    vec3 d1 = normalize(skyBiasN * 0.68 + T * 0.73);
    vec3 d2 = normalize(skyBiasN * 0.68 - T * 0.36 + B * 0.63);
    d1.y = max(d1.y, 0.12); d1 = normalize(d1);
    d2.y = max(d2.y, 0.12); d2 = normalize(d2);

    vec3 irr = samplePanoramicSky(d0, sunDir, scanMip, unusedTw) * 0.50
    + samplePanoramicSky(d1, sunDir, scanMip, unusedTw) * 0.25
    + samplePanoramicSky(d2, sunDir, scanMip, unusedTw) * 0.25;

    int skyLevels = max(6, textureQueryLevels(skyboxDaySampler));
    vec3 zenithSky = samplePanoramicSky(vec3(0.0, 1.0, 0.0), sunDir, float(skyLevels - 1), unusedTw);
    float skyMean = max(computeLuminanceEnergy(zenithSky), 0.04);
    vec3 skyHdr = applySoftSkyHdrContrast(irr, skyMean);

    float skyHemiVis = clamp(0.50 + 0.50 * N.y, 0.16, 1.0);
    float dayFac = smoothstep(-0.14, 0.20, sunDir.y);
    vec3 horizonFallback = jzSrgbToLinear(clamp(camera.skyHorizon.rgb, vec3(0.03), vec3(1.0))) * mix(0.12, 0.58, dayFac);
    vec3 skyLobe = max(skyHdr, horizonFallback * 0.45);
    vec3 groundBounce = (zenithSky * 0.38 + skyLobe * 0.62) * mix(0.24, 0.48, dayFac) * (1.0 - skyHemiVis);
    return skyLobe * mix(0.45, 1.0, skyHemiVis) + groundBounce;
}

// Dynamic Held-Item Point Light (Torch, Soul Torch, Lantern, Glowstone, Lava Bucket, Redstone Torch, etc.)
vec3 evaluateHeldItemLight(vec3 worldPos, vec3 N, vec3 V, vec3 albedo, float roughness, float metalness, float ao) {
    float radius = camera.heldLightPosRadius.w;
    if (radius <= 0.05) {
        return vec3(0.0);
    }
    vec3 toLight = camera.heldLightPosRadius.xyz - worldPos;
    float distSq = dot(toLight, toLight);
    if (distSq >= radius * radius || distSq < 1e-4) {
        return vec3(0.0);
    }
    float dist = sqrt(distSq);
    vec3 Lh = toLight / dist;
    // Soft wrap diffuse keeps walls/floors right beside player smoothly lit while preserving bump/normal relief
    float rawNdotL = dot(N, Lh);
    float ndl = max(0.0, (rawNdotL + 0.28) / 1.28);
    if (ndl <= 0.001) {
        return vec3(0.0);
    }
    float normD = dist / radius;
    float win = max(0.0, 1.0 - normD * normD);
    float atten = (win * win) / (0.35 + distSq * 0.22);
    float flicker = 0.96 + 0.04 * sin(camera.camPos.w * 7.3) * cos(camera.camPos.w * 11.7);
    vec3 lightCol = camera.heldLightColorPower.rgb * (camera.heldLightColorPower.w * flicker);

    float kD = 0.96 * (1.0 - clamp(metalness, 0.0, 1.0));
    vec3 diff = albedo * kD * (1.0 / PI) * ndl;

    vec3 spec = vec3(0.0);
    if (rawNdotL > 0.0) {
        vec3 H = normalize(V + Lh);
        float ndh = max(0.0, dot(N, H));
        float rEff = clamp(roughness, 0.06, 0.95);
        float a = rEff * rEff;
        float a2 = max(1e-4, a * a);
        float den = ndh * ndh * (a2 - 1.0) + 1.0;
        float D = a2 / (PI * den * den + 1e-5);
        vec3 F0 = mix(vec3(0.04), albedo, metalness);
        spec = F0 * min(D * 0.085, 2.2) * rawNdotL;
    }
    return (diff + spec) * lightCol * atten * mix(0.60, 1.0, ao);
}

// Dynamic RGB Colored Block Lights (Soul Cyan, Redstone Crimson, Sea Lantern Aqua, Amethyst/Portal Violet,
// Torch/Lantern/Lava Warm Amber, Froglight, End Rod, Beacon) + Live Explosion Fireball Illumination!
vec3 evaluateDynamicColoredLights(vec3 worldPos, vec3 N, vec3 V, vec3 albedo, float roughness, float metalness, float ao) {
    vec3 accum = vec3(0.0);
    float kD = 0.96 * (1.0 - clamp(metalness, 0.0, 1.0));
    vec3 F0 = mix(vec3(0.04), albedo, metalness);
    float rEff = clamp(roughness, 0.06, 0.95);
    float a2 = max(1e-4, rEff * rEff * rEff * rEff);
    float aoMix = mix(0.55, 1.0, ao);

    for (int i = 0; i < 8; ++i) {
        float rad = camera.dynLightPosRad[i].w;
        if (rad <= 0.1) continue;
        vec3 toL = camera.dynLightPosRad[i].xyz - worldPos;
        float distSq = dot(toL, toL);
        if (distSq >= rad * rad || distSq < 1e-4) continue;
        float dist = sqrt(distSq);
        vec3 Lc = toL / dist;
        float rawNdl = dot(N, Lc);
        float ndl = max(0.0, (rawNdl + 0.30) / 1.30);
        if (ndl <= 0.002) continue;
        float normD = dist / rad;
        float win = max(0.0, 1.0 - normD * normD);
        float atten = (win * win) / (0.45 + distSq * 0.18);
        vec3 lCol = camera.dynLightColPow[i].rgb * camera.dynLightColPow[i].w;
        vec3 diff = albedo * kD * (1.0 / PI) * ndl;
        vec3 spec = vec3(0.0);
        if (rawNdl > 0.0) {
            vec3 H = normalize(V + Lc);
            float ndh = max(0.0, dot(N, H));
            float den = ndh * ndh * (a2 - 1.0) + 1.0;
            float D = a2 / (PI * den * den + 1e-5);
            spec = F0 * min(D * 0.075, 1.8) * rawNdl;
        }
        accum += (diff + spec) * lCol * atten * aoMix;
    }

    // Active explosion fireball HDR dynamic terrain light (lights ground, walls & smoke crevices!)
    float fRad = camera.vklFireLightPosRad.w;
    if (fRad > 0.5 && camera.vklFireLightColPow.w > 0.01) {
        vec3 toF = camera.vklFireLightPosRad.xyz - worldPos;
        float distSq = dot(toF, toF);
        if (distSq < fRad * fRad && distSq > 1e-3) {
            float dist = sqrt(distSq);
            vec3 Lf = toF / dist;
            float ndl = max(0.0, (dot(N, Lf) + 0.35) / 1.35);
            float normD = dist / fRad;
            float win = max(0.0, 1.0 - normD * normD);
            float atten = (win * win) / (0.85 + distSq * 0.06);
            accum += albedo * kD * (1.0 / PI) * camera.vklFireLightColPow.rgb
            * (camera.vklFireLightColPow.w * atten * ndl * aoMix);
        }
    }
    return min(accum, vec3(24.0));
}

// Unified specular RT-vs-IBL partition weight matching Materialize/Unity perceptual smoothness:
//   - Smooth dielectrics (roughness < 0.50) & conductors (metalness > 0.25) trace deterministic HWRT GGX reflections
//   - Rough matte dielectrics (stone, wood, dirt, wool) rely smoothly on convolved Panorama Specular IBL (zero double-counting!)
float computeRtSpecBlend(float roughness, float metalness) {
    float dielectricW = 1.0 - smoothstep(0.24, 0.50, roughness);
    float conductorW = mix(0.0, mix(1.0, 0.45, smoothstep(0.40, 0.85, roughness)), smoothstep(0.15, 0.45, metalness));
    return clamp(max(dielectricW, conductorW), 0.0, 1.0);
}

// Dual-lobe (Panorama-Scanned Diffuse Irradiance + Roughness-Filtered Specular) Skybox IBL
// 1:1 BoundingBoxSoftware/Materialize SurfacePBS & Unity BRDF1_Unity_PBS formulation:
//   - DiffuseAndSpecularFromMetallic: F0 = mix(0.04, albedo, metalness), oneMinusReflectivity = 0.96 * (1 - metalness)
//   - Unity_GlossyEnvironment mip curve: p * (1.7 - 0.7 * p) * maxMip
//   - surfaceReduction = 1.0 / (alpha^2 + 1.0) & FresnelLerp(F0, grazingTerm, NdotV)
vec3 evaluateSkyboxIBL(vec3 N, vec3 V, vec3 sunDir, vec3 albedo, float roughness, float metalness, float specIblWeight, float ao) {
    bool endDim = isEndDimension();
    float NdotV = max(0.08, dot(N, V));
    vec3 R = reflect(-V, N);
    if (!endDim && R.y < -0.15) {
        R = normalize(vec3(R.x, mix(R.y, 0.02, 0.5), R.z));
    }

    float perceptualRoughness = clamp(roughness, 0.045, 1.0);
    float smoothness = 1.0 - perceptualRoughness;
    float alpha = perceptualRoughness * perceptualRoughness;
    float surfaceReduction = 1.0 / (alpha * alpha + 1.0);

    float oneMinusReflectivity = 0.96 * (1.0 - clamp(metalness, 0.0, 1.0));
    vec3 F0 = mix(vec3(0.04), albedo, metalness);
    float grazingTerm = clamp(smoothness + (1.0 - oneMinusReflectivity), 0.0, 1.0);
    float fresnelGrazing = jzPow5(clamp(1.0 - NdotV, 0.0, 1.0));
    vec3 F_ibl = mix(F0, vec3(grazingTerm), fresnelGrazing);
    vec3 kD = vec3(oneMinusReflectivity);

    vec3 irradiance = sampleScannedPanoramaIrradiance(N, sunDir, endDim);
    vec3 diffuseIBL = kD * albedo * irradiance;

    // Roughness-convolved Specular IBL with horizon fade & Materialize surfaceReduction
    vec3 specularIBL = vec3(0.0);
    if (specIblWeight > 0.001) {
        float unusedTwilight;
        float mipPercep = perceptualRoughness * (1.7 - 0.7 * perceptualRoughness);
        float specMip = clamp(mipPercep * (endDim ? 7.0 : 6.0), 0.0, 7.5);
        vec3 prefilteredSpec;
        if (endDim) {
            prefilteredSpec = samplePanoramicSky(R, sunDir, specMip, unusedTwilight);
            if (isEndBlackHoleEnabled()) {
                prefilteredSpec += evaluateEndBlackHoleDiskLighting(R, clamp(0.05 + perceptualRoughness * 0.65, 0.05, 0.82));
            }
            if (isEndPulsarEnabled()) {
                prefilteredSpec += evaluateEndPulsarSpecLobe(R, clamp(0.04 + perceptualRoughness * 0.62, 0.04, 0.80));
            }
        } else if (isNetherDimension()) {
            prefilteredSpec = mix(vec3(0.18, 0.05, 0.03), vec3(0.42, 0.14, 0.04), smoothstep(-0.4, 0.5, -R.y));
        } else {
            int skyLevels = max(6, textureQueryLevels(skyboxDaySampler));
            float skyMean = max(computeLuminanceEnergy(samplePanoramicSky(vec3(0.0, 1.0, 0.0), sunDir, float(skyLevels - 1), unusedTwilight)), 0.04);
            prefilteredSpec = applySoftSkyHdrContrast(samplePanoramicSky(R, sunDir, specMip, unusedTwilight), skyMean);
        }
        float horizonOcc = clamp(1.0 + dot(R, N), 0.0, 1.0);
        specularIBL = surfaceReduction * prefilteredSpec * F_ibl * (horizonOcc * horizonOcc) * specIblWeight;
    }

    return (diffuseIBL + specularIBL) * ao;
}

// -----------------------------------------------------------------------------
// Volumetric Aerial Perspective, Height Fog & Mie Scattering Helpers
// -----------------------------------------------------------------------------

// Overflow-proof analytical integral of exponential density exp(-(y - refHeight) / scaleHeight) along ray segment
float evaluateExponentialHeightOpticalDepth(float yCam, float yHit, float refHeight, float scaleHeight, float effDist) {
    float h0 = clamp((yCam - refHeight) / scaleHeight, -1.5, 18.0);
    float h1 = clamp((yHit - refHeight) / scaleHeight, -1.5, 18.0);
    float dh = h1 - h0;
    float avgFactor = (abs(dh) > 1e-3)
            ? ((exp(-h0) - exp(-h1)) / dh)
            : exp(-0.5 * (h0 + h1));
    return effDist * max(0.0, avgFactor);
}

float volValueNoise2D(vec2 p);

// Physically-grounded Aerial Perspective + Valley Height Fog + Subtle Mie Sun Scattering.
// Strictly gated by Minecraft UV2 skyLight so dark caves never glow with surface fog.
vec3 applyVolumetricAerialPerspective(
        vec3 sceneRadiance,
        vec3 camPos,
        vec3 rayDir,
        float hitT,
        float rayMaxDist,
        vec3 sunDir,
        float skyLight) {
    if (hitT >= rayMaxDist - 0.5) {
        return sceneRadiance;
    }

    // The End: pure galactic purple depth veil from actual skyboxEndSampler panorama (NO Overworld white sun Mie cone!)
    if (isEndDimension()) {
        float effEndDist = max(0.0, hitT - 12.0);
        if (effEndDist <= 0.01) {
            return sceneRadiance;
        }
        float unusedTw;
        vec3 endHorizonSample = samplePanoramicSky(normalize(vec3(rayDir.x, 0.0, rayDir.z)), sunDir, 6.0, unusedTw);
        vec3 endFogCol = endHorizonSample * 0.28 + vec3(0.015, 0.007, 0.032);
        float sigmaEnd = max(camera.skyZenith.w * 0.45, 0.0012);
        if (isDhVolumetricFlowSeamless()) {
            vec3 hitPosEnd = camPos + rayDir * hitT;
            float tEnd = getCloudTimeSec();
            float wisp = volValueNoise2D(hitPosEnd.xz * 0.0085 + vec2(tEnd * 0.14, -tEnd * 0.10))
            * volValueNoise2D(hitPosEnd.xz * 0.019 - vec2(tEnd * 0.09, tEnd * 0.11));
            sigmaEnd *= mix(0.76, 1.38, wisp);
            endFogCol *= mix(0.88, 1.24, wisp);
        }
        float endFog = clamp(1.0 - exp(-effEndDist * sigmaEnd), 0.0, 0.46);
        return mix(sceneRadiance, endFogCol, endFog);
    }

    // The Nether: warm volcanic basalt / crimson depth haze
    if (isNetherDimension()) {
        float effNethDist = max(0.0, hitT - 4.0);
        if (effNethDist <= 0.01) {
            return sceneRadiance;
        }
        vec3 nethColor = jzSrgbToLinear(clamp(camera.skyHorizon.rgb, vec3(0.02), vec3(1.0))) * 0.45 + vec3(0.14, 0.035, 0.015);
        float sigmaNeth = max(camera.skyZenith.w * 1.4, 0.0045);
        if (isDhVolumetricFlowSeamless()) {
            vec3 hitPosN = camPos + rayDir * hitT;
            float tN = getCloudTimeSec();
            float ash = volValueNoise2D(hitPosN.xz * 0.018 + vec2(tN * 0.22, -tN * 0.16) + hitPosN.y * 0.012);
            sigmaNeth *= mix(0.78, 1.34, ash);
            nethColor *= mix(0.90, 1.22, ash);
        }
        float nethFog = clamp(1.0 - exp(-effNethDist * sigmaNeth), 0.0, 0.74);
        return mix(sceneRadiance, nethColor, nethFog);
    }

    float skyGate = smoothstep(0.02, 0.35, skyLight);
    if (skyGate <= 0.001) {
        return sceneRadiance;
    }

    float effDist = max(0.0, hitT - 4.0);
    if (effDist <= 0.001) {
        return sceneRadiance;
    }

    float yCam = camPos.y;
    float yHit = camPos.y + rayDir.y * hitT;

    float twilight;
    vec3 skyFogDir = normalize(vec3(rayDir.x, max(rayDir.y, 0.015), rayDir.z));
    vec3 skySample = samplePanoramicSky(skyFogDir, sunDir, 6.5, twilight);

    float dayWeight   = smoothstep(-0.20, 0.24, sunDir.y);
    float nightWeight = smoothstep(0.12, -0.18, sunDir.y);

    // Subtle biome sky tinting from CameraUBO while preserving HDR sunset/skybox lighting
    vec3 linearHor = jzSrgbToLinear(camera.skyHorizon.rgb);
    vec3 linearZen = jzSrgbToLinear(camera.skyZenith.rgb);
    vec3 biomeSkyTint = mix(linearHor, linearZen, clamp(max(rayDir.y, 0.0) * 1.8, 0.0, 1.0));
    vec3 aerialColor  = mix(skySample, biomeSkyTint * 0.55 + skySample * 0.45, 0.16 * dayWeight);

    // Subtle baseline forward Henyey-Greenstein Mie atmospheric haze (true 3D volumetric sun/moon shafts are ray-marched in raygen)
    float cosTheta = dot(rayDir, sunDir);
    float gSun     = 0.72;
    float hgSun = ((1.0 - gSun * gSun) * (0.25 / PI)) * jzInvPow15(max(0.05, 1.0 + gSun * gSun - 2.0 * gSun * cosTheta));
    float sunVis   = smoothstep(-0.05, 0.14, sunDir.y) * clamp(camera.sunDirection.w, 0.0, 1.2);
    vec3  mieTint  = mix(vec3(1.05, 0.96, 0.82), vec3(1.40, 0.44, 0.12), clamp(twilight * 1.15, 0.0, 1.0));
    vec3  mieGlow  = mieTint * hgSun * 0.35 * sunVis;

    // Subtle baseline nocturnal lunar haze
    float cosMoon  = dot(rayDir, -sunDir);
    float gMoon    = 0.65;
    float hgMoon = ((1.0 - gMoon * gMoon) * (0.25 / PI)) * jzInvPow15(max(0.07, 1.0 + gMoon * gMoon - 2.0 * gMoon * cosMoon));
    mieGlow += vec3(0.45, 0.62, 0.95) * hgMoon * 0.06 * nightWeight;

    // Layer 1: Large-scale atmospheric Rayleigh/Mie aerial perspective
    float sigmaAir = max(camera.skyZenith.w * 1.8, 0.0014);
    float tauAir = max(0.06 * effDist * sigmaAir,
        evaluateExponentialHeightOpticalDepth(yCam, yHit, 62.0, 185.0, effDist) * sigmaAir);

    // Layer 2: Low-lying valley mist (stronger at dawn/dusk, fading naturally at high alpine snowy peaks)
    float sigmaMist = mix(0.0012, 0.0036, twilight) * mix(0.28, 1.0, dayWeight);
    if (isDhVolumetricFlowSeamless()) {
        // Seamless world-space wind-advected gas/mist wisps bridging loaded chunks -> 8,192m DH horizon
        float tGas = getCloudTimeSec();
        float rainBoost = 1.0 + getFluidRainStrength() * 0.75;
        vec2 midXZ = (camPos.xz + (camPos.xz + rayDir.xz * min(effDist, 2048.0))) * 0.5;
        vec2 windDir = vec2(0.28, -0.14);
        float gas0 = volValueNoise2D(midXZ * 0.0045 - windDir * (tGas * 0.25));
        float gas1 = volValueNoise2D(midXZ * 0.0130 - windDir * (tGas * 0.55) + vec2(17.3, 9.1));
        float gasWisp = mix(0.62, 1.48, gas0 * 0.65 + gas1 * 0.35);
        sigmaMist *= gasWisp * rainBoost;
    }
    float tauMist   = evaluateExponentialHeightOpticalDepth(yCam, yHit, 63.0, 16.0, effDist) * sigmaMist;

    float tauTotal  = (tauAir + tauMist) * skyGate;
    float fogAmount = clamp(1.0 - exp(-tauTotal), 0.0, 0.80);

    vec3 fogInScatter = aerialColor + mieGlow;
    return mix(sceneRadiance, fogInScatter, fogAmount);
}

// -----------------------------------------------------------------------------
// 3D Cross-Anisotropic (4-Arm) Microfacet Specular Shading (Heitz 2014 / Burley 2012)
// Real 3D surface shading in world-space tangent frame (N, T, B) warped by 1K normal
// map & heightfield relief (0 on matte wool/dirt; blazing 4-arm glare on metals/smooth).
// -----------------------------------------------------------------------------

float smithAnisotropicVisibility(
        float NdotV, float NdotL,
        float dotTV, float dotBV,
        float dotTL, float dotBL,
        float ax, float ay) {
    float lambdaV = NdotL * length(vec3(ax * dotTV, ay * dotBV, NdotV));
    float lambdaL = NdotV * length(vec3(ax * dotTL, ay * dotBL, NdotL));
    return 0.5 / max(lambdaV + lambdaL, 1e-5);
}

vec3 evaluateCrossAnisotropicGlareBRDF(
        vec3 N, vec3 T, vec3 B, vec3 V, vec3 L,
        vec3 albedo, float roughness, float metalness,
        float areaAngularRadius) {
    float NdotL = max(0.0, dot(N, L));
    float NdotV = max(1e-4, dot(N, V));
    if (NdotL <= 0.001) {
        return vec3(0.0);
    }

    float smoothness = clamp(1.0 - roughness, 0.0, 1.0);
    // Strictly gated by KTX2 smoothness & metalness: matte wool/dirt/stone = 0.0; polished metals & smooth crystals = strong
    float glareMask = smoothstep(0.16, 0.56, smoothness) * mix(0.26, 1.0, metalness);
    if (glareMask <= 0.001) {
        return vec3(0.0);
    }

    vec3  H     = normalize(V + L);
    float NdotH = max(0.0, dot(N, H));
    float VdotH = max(0.0, dot(V, H));
    float dotTH = dot(T, H);
    float dotBH = dot(B, H);
    float dotTV = dot(T, V);
    float dotBV = dot(B, V);
    float dotTL = dot(T, L);
    float dotBL = dot(B, L);

    float alpha   = roughness * roughness;
    // Narrow cross-section width vs elongated tangent/bitangent arm length driven by real 3D roughness & emitter solid angle
    float aNarrow = clamp(alpha * 0.14 + areaAngularRadius * 0.12, 0.0045, 0.24);
    float aWide   = clamp(mix(0.52, 0.11, roughness) + areaAngularRadius * 0.42, aNarrow * 2.4, 0.82);

    // Arm Pair 1 (stretched along 3D surface Tangent T, tight along B)
    float d1 = (dotTH * dotTH) / (aWide * aWide) + (dotBH * dotBH) / (aNarrow * aNarrow) + NdotH * NdotH;
    float D1 = 1.0 / (PI * aNarrow * aWide * d1 * d1 + 1e-6);
    float V1 = smithAnisotropicVisibility(NdotV, NdotL, dotTV, dotBV, dotTL, dotBL, aWide, aNarrow);

    // Arm Pair 2 (stretched along 3D surface Bitangent B, tight along T)
    float d2 = (dotTH * dotTH) / (aNarrow * aNarrow) + (dotBH * dotBH) / (aWide * aWide) + NdotH * NdotH;
    float D2 = 1.0 / (PI * aNarrow * aWide * d2 * d2 + 1e-6);
    float V2 = smithAnisotropicVisibility(NdotV, NdotL, dotTV, dotBV, dotTL, dotBL, aNarrow, aWide);

    vec3 F0      = mix(vec3(0.04), albedo, metalness);
    vec3 F = F0 + (vec3(1.0) - F0) * jzPow5(clamp(1.0 - VdotH, 0.0, 1.0));

    vec3 anisoSpec = 0.5 * (D1 * V1 + D2 * V2) * F * NdotL * glareMask;
    // Soft high-energy shoulder preserves vivid metallic specular color without NaN/firefly spikes
    return anisoSpec / (vec3(1.0) + anisoSpec * 0.035);
}

// -----------------------------------------------------------------------------
// 3D Volumetric Sun & Moon Crepuscular Light Shafts (Descending Atmospheric God Rays)
// -----------------------------------------------------------------------------

float volHash21(vec2 p) {
    p = fract(p * vec2(123.34, 456.21));
    p += dot(p, p + 45.32);
    return fract(p.x * p.y);
}

float volValueNoise2D(vec2 p) {
    vec2 i = floor(p);
    vec2 f = fract(p);
    vec2 u = f * f * (3.0 - 2.0 * f);
    float a = volHash21(i);
    float b = volHash21(i + vec2(1.0, 0.0));
    float c = volHash21(i + vec2(0.0, 1.0));
    float d = volHash21(i + vec2(1.0, 1.0));
    return mix(mix(a, b, u.x), mix(c, d, u.x), u.y);
}

bool intersectCloudShell(vec3 origin, vec3 dir, float altMin, float altMax, out float tEnter, out float tExit);
void resolveCloudGenusStratum(int genus, float baseAlt, float baseThick, float rain, float thunder, out float outAltMin, out float outAltMax, out float outScaleMult, out float outDensityMult);
float sampleCloudDensity(vec3 p, float altMin, float altMax, int genus, float coverage, float clustering, float scale, float scaleMult, float timeSec, bool detailErosion, out float outHeightFrac, out int outEffGenus);

// Computes true 3D cloud-deck optical transmittance from samplePos along celDir (Sun or Moon)
// using the exact WMO volumetric / voxel cloud field so godrays break realistically through cloud gaps!
float evaluateCloudApertureShaft(vec3 samplePos, vec3 celDir, float timeSec) {
    int cType = getCloudType();
    if (cType == 2 || isEndDimension() || isNetherDimension() || celDir.y <= -0.04) {
        return 1.0;
    }
    int genus = getCloudGenus();
    float altMin, altMax, sMult, dMult;
    resolveCloudGenusStratum(genus, getCloudAltitude(), getCloudThickness(), getFluidRainStrength(), getCloudThunderStrength(),
            altMin, altMax, sMult, dMult);
    float tEnter, tExit;
    if (!intersectCloudShell(samplePos, celDir, altMin, altMax, tEnter, tExit)) {
        return 1.0;
    }
    float slabLen = min(tExit - tEnter, 520.0);
    if (slabLen <= 1.0) {
        return 1.0;
    }

    float coverage = getCloudCoverage();
    float densityScl = getCloudDensity() * dMult;
    float clustering = getCloudClustering();
    float scale = getCloudScale();

    const int SHADOW_TAPS = 3;
    float dt = slabLen / float(SHADOW_TAPS);
    float opticalDepth = 0.0;
    float unusedH;
    int unusedG;

    if (cType == 1) {
        float cellXZ = ((genus == 4) ? 28.0 : (genus == 2 ? 20.0 : 11.0)) * clamp(scale * mix(1.0, sMult, 0.35), 0.4, 3.2);
        float cellY = (genus == 4) ? 5.0 : ((genus == 2) ? 7.0 : 8.5);
        for (int i = 0; i < SHADOW_TAPS; i++) {
            float t = tEnter + (float(i) + 0.5) * dt;
            vec3 p = samplePos + celDir * t;
            vec3 voxelCenter = vec3(
                (floor(p.x / cellXZ) + 0.5) * cellXZ,
                (floor(p.y / cellY) + 0.5) * cellY,
                (floor(p.z / cellXZ) + 0.5) * cellXZ
            );
            float d = sampleCloudDensity(voxelCenter, altMin, altMax, genus, coverage, clustering, scale, sMult, timeSec, false, unusedH, unusedG);
            if (d > 0.14) {
                opticalDepth += d * densityScl * 0.065 * dt;
            }
        }
    } else {
        for (int i = 0; i < SHADOW_TAPS; i++) {
            float t = tEnter + (float(i) + 0.5) * dt;
            vec3 p = samplePos + celDir * t;
            float d = sampleCloudDensity(p, altMin, altMax, genus, coverage, clustering, scale, sMult, timeSec, false, unusedH, unusedG);
            opticalDepth += d * densityScl * 0.048 * dt;
        }
    }
    return clamp(exp(-opticalDepth), 0.0, 1.0);
}

float evaluateHenyeyGreensteinPhase(float cosTheta, float g) {
    float g2 = g * g;
    return ((1.0 - g2) * (0.25 / PI)) * jzInvPow15(max(0.008, 1.0 + g2 - 2.0 * g * cosTheta));
}

// -----------------------------------------------------------------------------
// Rotating The End Gargantua Black Hole: Relativistic Schwarzschild Geodesic Lensing
// + Razor-Crisp Interstellar-Style #8000FF Sheared Accretion Disk + Zero-Snap Bishop Frame
// -----------------------------------------------------------------------------
float bhSmoothFbm(vec2 p) {
    float n = volValueNoise2D(p) * 0.56;
    n += volValueNoise2D(p * 2.13 + vec2(11.7, 5.3)) * 0.29;
    n += volValueNoise2D(p * 4.41 - vec2(4.2, 17.9)) * 0.15;
    return n;
}

vec3 evaluateEndPulsar(vec3 rayDir, vec3 baseSky, float skyLod, float timeSec);

vec3 evaluateEndBlackHole(vec3 rayDir, vec3 baseSky, float skyLod, float timeSec) {
    vec3 bhDir = getEndBlackHoleDir(timeSec);
    float bhScale = getEndBlackHoleSize();
    float bhDist = 48.0 / bhScale;
    const float rInner = 2.15;
    const float rOuter = 16.5;

    float cosA = dot(rayDir, bhDir);
    vec3 perpDir = rayDir - bhDir * cosA;
    float sinA = length(perpDir);
    float theta = atan(sinA, cosA);

    // Circular angular horizon bound guaranteed strictly < 66 deg even at 2.50x size
    float diskOuterAng = atan(rOuter, bhDist);
    float lensMaxAng = clamp(diskOuterAng * 1.48, 0.25, 1.15);
    if (theta >= lensMaxAng) {
        return isEndPulsarEnabled() ? evaluateEndPulsar(rayDir, baseSky, skyLod, timeSec) : baseSky;
    }

    const float R_sim = 26.0;
    const float R_sim2 = R_sim * R_sim;
    vec3 centerRel = bhDir * bhDist;
    float proj = dot(centerRel, rayDir);
    vec3 perpVec = centerRel - rayDir * proj;
    float b2 = dot(perpVec, perpVec);

    vec3 bhTangent, orbitPole, diskN, diskU, diskV;
    getEndBlackHoleFrame(bhDir, bhTangent, orbitPole, diskN, diskU, diskV);

    float tEnter = max(0.0, proj - sqrt(max(0.0, R_sim2 - b2)));
    vec3 pos = -centerRel + rayDir * tEnter;
    vec3 dir = rayDir;
    vec3 hVec = cross(pos, dir);
    float h2 = dot(hVec, hVec);

    bool captured = false;
    float minR = 1e6;
    vec3 diskAccum = vec3(0.0);
    float transmittance = 1.0;

    // Integer-locked harmonics over 1200.0s wrap guarantee smooth orbital shear with zero 20-min pop
    float rotCycle = (timeSec / 1200.0) * (2.0 * PI);
    float blurAtten = 1.0 / (1.0 + skyLod * 0.28);
    float detailAtten = clamp(1.0 / (1.0 + skyLod * 1.45), 0.0, 1.0) * smoothstep(0.28, 0.85, bhScale);

    // Linearized #8000FF thermal spine + #0055FF/#4D79FF Doppler blueshift limb + crisp core crests
    const vec3 colDeepGroove = vec3(0.0250, 0.0000, 0.1850); // Dark absorption lane (#2A0078)
    const vec3 colOuterIndigo = vec3(0.0437, 0.0000, 0.3185); // #3B0099 outer tapering gas
    const vec3 colDeepViolet = vec3(0.1441, 0.0000, 0.9047); // #6A00F4 rich mid groove
    const vec3 colSpine8000FF = vec3(0.2159, 0.0000, 1.0000); // #8000FF electric violet anchor
    const vec3 colPlasmaBright = vec3(0.3800, 0.1100, 0.8600); // #9D4EDD bright orbital stream
    const vec3 colInnerHot = vec3(0.7600, 0.4400, 1.0000); // #E0B0FF blazing stream crest
    const vec3 colIncandCore = vec3(1.2200, 0.9800, 1.4500); // Crisp white-lavender highlight vein
    const vec3 colBlueLow = vec3(0.0000, 0.0908, 1.0000); // #0055FF Doppler blueshift
    const vec3 colBlueHigh = vec3(0.1200, 0.2900, 1.0000); // #4D79FF bright approaching wing

    for (int i = 0; i < 120; ++i) {
        float r2 = dot(pos, pos);
        float r = sqrt(r2);
        minR = min(minR, r);
        if (r <= 1.035) {
            captured = true;
            break;
        }
        if (i > 4 && r > 26.5 && dot(pos, dir) > 0.0) {
            break;
        }

        // Smooth step near equatorial plane & photon sphere; fast progression in far field so rays always exit
        float hAbs = abs(dot(pos, diskN));
        float dtCap = (hAbs < 0.85 || r < 5.5) ? 0.28 : mix(0.45, 1.10, smoothstep(5.5, 18.0, r));
        float dt = clamp(r * 0.088, 0.026, dtCap);

        // Schwarzschild spatial light-bending acceleration tapered cleanly before R_sim to prevent outer rim kinks
        float gravTaper = 1.0 - smoothstep(16.0, 25.0, r);
        vec3 acc = pos * (-1.5 * h2 * gravTaper / (r2 * r2 * r + 1e-4));
        vec3 newPos = pos + dir * dt + acc * (0.5 * dt * dt);
        vec3 newDir = normalize(dir + acc * dt);

        // Clean geodesic intersection with thin, high-definition relativistic accretion plane (no blurry fog!)
        float d0 = dot(pos, diskN);
        float d1 = dot(newPos, diskN);
        if (d0 * d1 <= 0.0) {
            float frac = abs(d0) / max(abs(d0 - d1), 1e-5);
            vec3 hitP = mix(pos, newPos, frac);
            float rD = length(hitP);
            if (rD >= rInner && rD <= rOuter) {
                float rNorm = clamp((rD - rInner) / (rOuter - rInner), 0.0, 1.0);
                float phi = atan(dot(hitP, diskV), dot(hitP, diskU));
                float logR = log(max(rD, 1.0));

                // Differential Keplerian azimuthal advection along seamless periodic polar coords
                float aMacro = phi + 240.0 * rotCycle - 4.2 * logR;
                float aStream = phi + 420.0 * rotCycle - 7.6 * logR;
                vec2 uvMacro = vec2(cos(aMacro), sin(aMacro)) * (1.35 + 0.16 * rD) + vec2(rD * 0.36, -rD * 0.28);
                vec2 uvStream = vec2(cos(aStream), sin(aStream)) * (2.25 + 0.28 * rD) + vec2(-rD * 0.72, rD * 0.58);

                float fMacro = bhSmoothFbm(uvMacro);
                float fStream = bhSmoothFbm(uvStream + vec2(fMacro * 1.25, -fMacro * 0.95));

                // Inner crown stays tightly concentric; outer wing shoulders flare smoothly into sheared plasma wisps
                float warpAmp = mix(0.14, 1.18, smoothstep(0.08, 0.88, rNorm));
                float rFlow = rD + (fMacro - 0.5) * warpAmp + (fStream - 0.5) * (0.30 * warpAmp);

                float bCoarse = 0.5 + 0.5 * cos(rFlow * 3.6 - 60.0 * rotCycle + fMacro * 1.6);
                float bMed = 0.5 + 0.5 * cos(rFlow * 8.4 + 120.0 * rotCycle + phi * 1.0 + fStream * 2.2);
                float bFine = 0.5 + 0.5 * cos(rFlow * 17.5 - 180.0 * rotCycle - phi * 2.0 + fStream * 2.8);
                bFine = mix(0.5, bFine, detailAtten);

                // Concentric luminous shear bands separated by rich violet grooves (silky laminated look)
                float streamRidge = clamp(
                    0.22 + 0.34 * pow(bCoarse, 1.25) + 0.36 * pow(bMed, 1.45) + 0.28 * pow(bFine, 1.75),
                    0.0, 1.35);
                float shearGlow = mix(0.58, 1.38, smoothstep(0.22, 0.86, fMacro * 0.45 + fStream * 0.55));

                float innerRise = smoothstep(0.0, 0.032, rNorm);
                float radFalloff = pow(max(0.0, 1.0 - rNorm), 1.38);
                float azWing = abs(dot(hitP / max(rD, 1e-4), diskU));
                float wingExtent = mix(0.84, 1.20, azWing * smoothstep(0.22, 0.65, rNorm));
                float wingBreak = mix(1.0, smoothstep(0.18, 0.78, fStream * 0.66 + bMed * 0.44), smoothstep(0.36, 0.94, rNorm));

                float plasmaEnergy = innerRise * radFalloff * wingExtent * streamRidge * shearGlow * wingBreak;

                // Relativistic Doppler beaming + gravitational redshift
                float gravRed = sqrt(clamp(1.0 - 1.02 / max(rD, 1.05), 0.16, 1.0));
                float orbBeta = clamp(0.60 / sqrt(max(rD - 1.0, 0.55)), 0.14, 0.62);
                vec3 velOrb = normalize(cross(diskN, hitP)) * orbBeta;
                float lorentz = inversesqrt(max(0.20, 1.0 - dot(velOrb, velOrb)));
                float dopplerD = 1.0 / (lorentz * (1.0 - dot(velOrb, -newDir)));
                float freqShift = clamp(dopplerD * gravRed, 0.44, 1.66);
                float relBeam = pow(freqShift, 1.95);

                // Map local stream brightness across our #8000FF thermal spine (saturated bands + bright incandescent veins)
                float crestMask = smoothstep(0.56, 1.15, streamRidge * shearGlow * (1.12 - rNorm * 0.55));
                vec3 colBand = mix(colDeepGroove, colDeepViolet, smoothstep(0.22, 0.58, streamRidge));
                colBand = mix(colBand, colSpine8000FF, smoothstep(0.42, 0.82, streamRidge));
                colBand = mix(colBand, colPlasmaBright, smoothstep(0.68, 1.05, streamRidge * shearGlow));
                colBand = mix(colBand, colOuterIndigo, smoothstep(0.55, 0.96, rNorm));

                float innerEdge = smoothstep(0.09, 0.006, rNorm);
                vec3 peakVein = mix(colInnerHot, colIncandCore, smoothstep(0.78, 1.25, crestMask + innerEdge * 0.45));
                colBand = mix(colBand, peakVein, clamp(crestMask * 0.72 + innerEdge * 0.68, 0.0, 0.92));

                // Subtle electric #0055FF / #4D79FF blueshift glint on approaching relativistic side
                float appBlend = smoothstep(0.98, 1.54, freqShift);
                vec3 blueLimb = mix(colBlueLow, colBlueHigh, clamp(crestMask + innerEdge * 0.4, 0.0, 1.0));
                vec3 finalCol = mix(
                    colBand * mix(vec3(0.84, 0.70, 0.96), vec3(1.0), smoothstep(0.45, 1.0, freqShift)),
                    mix(colBand, blueLimb * 1.14, 0.36),
                    appBlend);

                // Solid, silky opacity across inner/mid bands so background stars are cleanly veiled (zero cobweb gaps!)
                float baseOpacity = innerRise * mix(0.88, 0.0, pow(rNorm, 1.15)) * wingBreak;
                float aLayer = clamp(max(baseOpacity * 0.86, plasmaEnergy * 0.78) * blurAtten, 0.0, 0.95);
                diskAccum += transmittance * finalCol * (plasmaEnergy * relBeam * 1.45 * blurAtten);
                transmittance *= (1.0 - aLayer);
            }
        }

        pos = newPos;
        dir = newDir;
        if (transmittance < 0.015 && !captured) {
            break;
        }
    }

    vec3 ringGlow = vec3(0.0);
    vec3 bgColor = vec3(0.0);
    if (!captured) {
        // Razor-crisp Einstein photon sphere circle hugging the pure obsidian #000000 event horizon shadow
        float dPhSharp = (minR - 1.498) / 0.015;
        float dPhHalo = (minR - 1.520) / 0.055;
        float ringSharp = exp(-dPhSharp * dPhSharp) * 1.65;
        float ringRim = smoothstep(1.47, 1.52, minR) * exp(-dPhHalo * dPhHalo) * 0.38;
        float photonRing = (ringSharp + ringRim) * blurAtten;
        ringGlow = mix(vec3(0.55, 0.22, 1.28), vec3(1.15, 0.92, 1.45), clamp(ringSharp * 0.62, 0.0, 1.0))
        * photonRing * transmittance;

        float warpBlend = 1.0 - smoothstep(lensMaxAng * 0.52, lensMaxAng * 0.94, theta);
        vec3 lensedDir = normalize(mix(rayDir, dir, warpBlend));
        bgColor = sampleSeamlessPanorama(skyboxEndSampler, dirToEquirectangularUV(lensedDir), skyLod) * 0.90;
        if (isEndPulsarEnabled()) {
            bgColor = evaluateEndPulsar(lensedDir, bgColor, skyLod, timeSec);
        }
    }

    // Hue-preserving highlight rolloff keeps vivid #8000FF electric purple saturation without pastel/steam washout
    vec3 totalDisk = diskAccum + ringGlow;
    float maxCh = max(totalDisk.r, max(totalDisk.g, totalDisk.b));
    if (maxCh > 1.42) {
        float compMax = 1.42 + (maxCh - 1.42) / (1.0 + (maxCh - 1.42) * 0.62);
        totalDisk *= (compMax / maxCh);
    }
    return bgColor * transmittance + totalDisk;
}

// -----------------------------------------------------------------------------
// Rotating The End Magnetar / Pulsar: Textured Neutron Core, Focused Analytical
// Bipolar #0080FF Radiation Cones (+ Controlled #00FF80 Pulse Accents), and
// Crystalline Dipole Field Loops — Depth-Occluded & Lensed by End Black Hole
// -----------------------------------------------------------------------------
vec3 evaluateEndPulsar(vec3 rayDir, vec3 baseSky, float skyLod, float timeSec) {
    vec3 pDir = getEndPulsarDir(timeSec);
    float pScale = getEndPulsarSize();
    float pDist = 50.0 / pScale;
    const float R_pul = 26.0;
    const float R_pul2 = R_pul * R_pul;

    vec3 centerRel = pDir * pDist;
    float proj = dot(centerRel, rayDir);
    if (proj <= 0.0) {
        return baseSky;
    }
    vec3 perpVec = centerRel - rayDir * proj;
    float b2 = dot(perpVec, perpVec);
    if (b2 >= R_pul2) {
        return baseSky;
    }

    vec3 spinAxis, spinU, spinV, magAxis;
    getEndPulsarAxes(pDir, spinAxis, spinU, spinV, magAxis);
    float spinPhase = getEndPulsarSpinPhase();
    float aimSurge = evaluateEndPulsarBeamAim(pDir, magAxis);
    float blurAtten = 1.0 / (1.0 + skyLod * 0.30);

    // #0080FF Magnetar/Pulsar Spine + Restrained High-Energy #00FF80 Pulse Accents
    const vec3 colDeepCrust = vec3(0.0000, 0.0220, 0.1650); // Dark magnetic crust plates (#002B70)
    const vec3 colOuterNavy = vec3(0.0000, 0.0331, 0.2159); // #003380 Soft outer cobalt scatter
    const vec3 colTailNavy = vec3(0.0000, 0.0103, 0.0742); // #001A4D Deep azure-navy tail
    const vec3 colTailIndigo = vec3(0.0242, 0.0000, 0.2159); // #2B0080 Indigo-violet bridge to #8000FF sky
    const vec3 colBeamDeep = vec3(0.0000, 0.1329, 0.6038); // #0066CC Main beam slope
    const vec3 colAzure8000FF = vec3(0.0000, 0.2159, 1.0000); // #0080FF Electric azure spine
    const vec3 colBeamBody = vec3(0.0103, 0.2623, 1.0000); // #1A8CFF High-energy pole jet flow
    const vec3 colCoreIce = vec3(0.2159, 0.5271, 1.0000); // #80C0FF High-energy radiation axis
    const vec3 colCoreBright = vec3(0.7913, 0.8879, 1.0000); // #E6F2FF Polar breakout glow
    const vec3 colWhitePeak = vec3(1.2200, 1.3000, 1.4600); // #FFFFFF Localized pole breakout peak

    // #00FF80 Complementary High-Energy Radiation Accents (thin core/crest, outer rim, tail fade only)
    const vec3 colPulseGreen = vec3(0.0000, 1.0000, 0.2159); // #00FF80 Thin center/crest highlight
    const vec3 colPulseMint = vec3(0.0000, 0.7991, 0.1812); // #00E676 Pulse crest blend
    const vec3 colIonRimHi = vec3(0.0000, 0.6038, 0.1441); // #00CC6A Outer ionized shock rim
    const vec3 colIonRimLo = vec3(0.0000, 0.2159, 0.1169); // #008060 Soft ionized sheath edge
    const vec3 colTailEmerald = vec3(0.0000, 0.0908, 0.0578); // #005544 Decaying ionized tail mid
    const vec3 colTailDeepEm = vec3(0.0000, 0.0103, 0.0273); // #001A2E Deep emerald-navy tail end

    // 1. Textured Magnetar Core Sphere (Zero overexposed whitewash — crisp blue crust fissures & bright polar vents)
    const float rStar = 1.15;
    const float rStar2 = rStar * rStar;
    float starMask = 0.0;
    float tStarHit = 1e9;
    vec3 starCol = vec3(0.0);
    if (b2 < rStar2) {
        tStarHit = proj - sqrt(max(0.0, rStar2 - b2));
        vec3 pHit = -centerRel + rayDir * tStarHit;
        vec3 nStar = normalize(pHit);
        float NdotV = clamp(dot(nStar, -rayDir), 0.04, 1.0);
        float rimFres = pow(1.0 - NdotV, 2.4);
        float poleCap = pow(abs(dot(nStar, magAxis)), 4.6);

        vec3 rU = spinU * cos(spinPhase) + spinV * sin(spinPhase);
        vec3 rV = cross(spinAxis, rU);
        vec3 nLoc = vec3(dot(nStar, rU), dot(nStar, spinAxis), dot(nStar, rV));

        float f1 = bhSmoothFbm(nLoc.xy * 4.4 + vec2(nLoc.z * 2.1, -nLoc.z * 1.4));
        float f2 = bhSmoothFbm(nLoc.zy * 7.4 - vec2(f1 * 2.2, -f1 * 1.7));
        float fissure = pow(clamp(1.0 - abs(f2 * 2.0 - 1.0), 0.0, 1.0), 2.1);
        float plates = smoothstep(0.28, 0.76, f1);

        // High-contrast magnetized crust keeps deep cobalt #003380 plates visible beside bright #0080FF/#80C0FF magma veins
        starCol = mix(colDeepCrust, colBeamDeep * 0.92, plates);
        starCol = mix(starCol, colAzure8000FF * 1.05, fissure * 0.72);
        starCol = mix(starCol, colCoreIce * 1.10, pow(fissure, 2.2) * 0.65);
        starCol += colCoreIce * (rimFres * 0.72);
        // Tight luminous eruption caps strictly around magnetic North & South poles
        starCol = mix(starCol, colWhitePeak, clamp(poleCap * (0.85 + 0.35 * aimSurge), 0.0, 1.0));
        starMask = 1.0;
    }

    // Exterior atmospheric corona glow strictly OUTSIDE star disk edge (never fogs crust texture!)
    float bDist = sqrt(b2);
    float extDist = max(0.0, bDist - rStar * 0.94);
    float extCorona = exp(-extDist * 1.45) * (0.62 + 0.55 * aimSurge) * (1.0 - starMask) * blurAtten;
    float limbHalo = exp(-jzSqr((bDist - rStar * 1.02) * (1.0 / 0.16))) * (1.0 - starMask) * 0.85 * blurAtten;
    vec3 coronaCol = mix(colOuterNavy, colAzure8000FF, exp(-extDist * 2.2)) * extCorona
    + colCoreIce * limbHalo;

    float halfChord = sqrt(max(0.0, R_pul2 - b2));
    float tMinBound = max(0.0, proj - halfChord);
    float tMaxBound = proj + halfChord;

    // 2. Analytic Closest-Interval Polar Jets (20 focused steps strictly inside jet cone — ZERO step skipping!)
    vec3 pProj = -perpVec; // closest-to-origin point along rayDir
    float dDotA = dot(rayDir, magAxis);
    float sin2 = max(1e-4, 1.0 - dDotA * dDotA);
    float deltaC = clamp((dot(pProj, magAxis) * dDotA) / sin2, -R_pul, R_pul);
    float jetHalfSpan = clamp(4.6 / sqrt(sin2), 2.8, R_pul);
    float tJ0 = max(tMinBound, (proj + deltaC) - jetHalfSpan);
    float tJ1 = min(tMaxBound, (proj + deltaC) + jetHalfSpan);

    vec3 jetAccum = vec3(0.0);
    if (tJ1 > tJ0 + 1e-4) {
        const int STEPS_JET = 20;
        float dtJ = (tJ1 - tJ0) / float(STEPS_JET);
        for (int i = 0; i < STEPS_JET; ++i) {
            float tMid = tJ0 + (float(i) + 0.5) * dtJ;
            if (b2 < rStar2 && tMid > tStarHit) {
                continue; // Occluded behind opaque star sphere
            }
            vec3 p = -centerRel + rayDir * tMid;
            float r = length(p);
            if (r < rStar * 0.90) {
                continue;
            }

            // Gentle Parker-spiral sweep curvature as jet propagates away from star
            float sweepLag = max(0.0, r - rStar) * 0.075;
            float retPhase = spinPhase - sweepLag;
            vec3 eqRet = spinU * cos(retPhase) + spinV * sin(retPhase);
            vec3 magAtR = normalize(spinAxis * 0.74 + eqRet * 0.67);

            float zAlong = dot(p, magAtR);
            float sAbs = abs(zAlong);
            vec3 perpAxis = p - magAtR * zAlong;
            float dAxis = length(perpAxis);

            float coneRadius = 0.28 + 0.095 * max(0.0, sAbs - rStar * 0.65);
            float uRad = dAxis / coneRadius;
            if (uRad >= 2.6) {
                continue;
            }

            vec3 dipU = normalize(cross((abs(magAtR.y) < 0.92) ? vec3(0.0, 1.0, 0.0) : vec3(1.0, 0.0, 0.0), magAtR));
            vec3 dipV = cross(magAtR, dipU);
            float azJet = atan(dot(perpAxis, dipV), dot(perpAxis, dipU) + 1e-6);

            // Razor-sharp faceted radiation needles & periodic shock pulses along cone
            float s1 = 0.45 + 0.55 * cos(azJet * 7.0 + r * 0.55 - spinPhase * 2.0);
            float s2 = 0.50 + 0.50 * cos(azJet * 15.0 - r * 1.15 + spinPhase * 3.0);
            float pulseWave = 0.52 + 0.48 * cos(r * 1.55 - spinPhase * 4.0);
            float pulseCrest = smoothstep(0.66, 0.99, pulseWave);
            float poleExitBoost = exp(-max(0.0, r - rStar) * 0.34);
            float axialEnv = smoothstep(R_pul, 7.5, r) * (0.45 + 0.92 * poleExitBoost);

            float profCore = exp(-uRad * uRad * 5.2);
            float profMain = exp(-uRad * uRad * 1.35);
            float profSheath = exp(-uRad * uRad * 0.36);
            float ionShockRim = exp(-jzSqr((uRad - 1.16) * (1.0 / 0.22)));

            // Base #0080FF Jet Palette + Subtle Violet Fringe (#2B0080) + Controlled #00FF80 Accents
            vec3 sheathCol = mix(colOuterNavy, colAzure8000FF, smoothstep(0.10, 0.72, profMain));
            sheathCol = mix(sheathCol, mix(colOuterNavy, colTailIndigo, 0.65), (1.0 - profMain) * 0.42);
            vec3 bodyCol = mix(colBeamDeep, colBeamBody, clamp(profMain * s1, 0.0, 1.0));
            bodyCol = mix(bodyCol, colAzure8000FF, 0.35);

            float coreHot = clamp(profCore * (0.68 + 0.55 * pulseWave + poleExitBoost * 0.85), 0.0, 1.45);
            vec3 coreCol = mix(colCoreIce, colCoreBright, smoothstep(0.38, 0.92, coreHot));
            coreCol = mix(coreCol, colWhitePeak, smoothstep(0.84, 1.32, coreHot));

            // Restrained #00FF80 -> #00E676 ONLY along razor-thin core center line & traveling pulse peaks
            vec3 pulseAccentCol = mix(colPulseMint, colPulseGreen, clamp(poleExitBoost + pulseCrest * 0.65, 0.0, 1.0));
            float centerAccentMask = pow(profCore, 1.75) * (0.28 + 0.72 * pulseCrest) * 0.40;
            coreCol = mix(coreCol, pulseAccentCol * 1.25, centerAccentMask);

            vec3 beamCol = mix(sheathCol, bodyCol, smoothstep(0.08, 0.62, profMain));
            beamCol = mix(beamCol, coreCol, smoothstep(0.24, 0.82, profCore));

            // Thin #00CC6A -> #008060 outer ionized shock rim at low opacity
            vec3 ionRimCol = mix(colIonRimLo, colIonRimHi, clamp(pulseWave, 0.0, 1.0));
            beamCol = mix(beamCol, ionRimCol * 1.15, ionShockRim * 0.18);

            // Swept trailing wake shifts quickly to #005544 -> #001A2E + #2B0080 at outer tail (r > 9.0)
            float tailBlend = smoothstep(8.5, 22.5, r);
            float tailWave = 0.52 + 0.48 * cos(r * 1.25 - spinPhase * 3.0);
            vec3 tailCol = mix(mix(colTailDeepEm, colTailIndigo, 0.45), mix(colTailEmerald, colTailNavy, 0.48), tailWave);
            beamCol = mix(beamCol, tailCol, tailBlend * 0.70);

            float rayMod = 0.58 * s1 + 0.42 * s2;
            float jetDens = (profSheath * 0.20 + profMain * 0.68 + profCore * 1.32 + ionShockRim * 0.14)
            * (0.68 + 0.32 * pulseWave) * rayMod * axialEnv;
            jetAccum += beamCol * (jetDens * dtJ * 0.74 * blurAtten);
        }
    }

    // 3. Focused Dipole Magnetosphere Sphere Marching (28 tight steps strictly inside R_dip = 7.4)
    const float R_dip = 7.4;
    const float R_dip2 = R_dip * R_dip;
    vec3 dipoleAccum = vec3(0.0);
    if (b2 < R_dip2) {
        float halfDip = sqrt(max(0.0, R_dip2 - b2));
        float tD0 = max(0.0, proj - halfDip);
        float tD1 = proj + halfDip;
        if (b2 < rStar2) {
            tD1 = min(tD1, tStarHit); // Front half of magnetosphere arches cleanly in front of star
        }
        if (tD1 > tD0 + 1e-4) {
            const int STEPS_DIP = 28;
            float dtD = (tD1 - tD0) / float(STEPS_DIP);
            vec3 dipU = normalize(cross((abs(magAxis.y) < 0.92) ? vec3(0.0, 1.0, 0.0) : vec3(1.0, 0.0, 0.0), magAxis));
            vec3 dipV = cross(magAxis, dipU);
            for (int i = 0; i < STEPS_DIP; ++i) {
                float tMid = tD0 + (float(i) + 0.5) * dtD;
                vec3 p = -centerRel + rayDir * tMid;
                float r2 = dot(p, p);
                if (r2 < rStar2 * 0.85) {
                    continue;
                }
                float r = sqrt(r2);
                float zA = dot(p, magAxis);
                vec3 perpA = p - magAxis * zA;
                float cosLat2 = clamp(1.0 - (zA * zA) / max(r2, 1e-4), 0.03, 1.0);
                float Lshell = r / cosLat2;

                float ring1 = exp(-jzSqr((Lshell - 2.05) * (1.0 / 0.17)));
                float ring2 = exp(-jzSqr((Lshell - 2.80) * (1.0 / 0.19)));
                float ring3 = exp(-jzSqr((Lshell - 3.70) * (1.0 / 0.22)));
                float ring4 = exp(-jzSqr((Lshell - 4.75) * (1.0 / 0.25)));
                float ring5 = exp(-jzSqr((Lshell - 5.95) * (1.0 / 0.28)));

                float azD = atan(dot(perpA, dipV), dot(perpA, dipU) + 1e-6);
                float arc1 = jzCube(0.5 + 0.5 * cos(azD * 7.0 + 0.8 - spinPhase));
                float arc2 = pow(0.5 + 0.5 * cos(azD * 10.0 + 3.1 - spinPhase * 2.0), 3.4);

                float fInt = (ring1 * (0.28 + 0.72 * arc1)
                + ring2 * (0.25 + 0.75 * arc2) * 0.92
                + ring3 * (0.22 + 0.78 * arc1) * 0.76
                + ring4 * (0.18 + 0.82 * arc2) * 0.58
                + ring5 * (0.14 + 0.86 * arc1) * 0.42)
                * smoothstep(R_dip, 1.6, r);

                vec3 loopCol = mix(colAzure8000FF, colCoreIce, smoothstep(4.2, 1.9, Lshell) * 0.65);
                loopCol = mix(loopCol, mix(colTailIndigo * 2.4, colCoreIce, 0.28), smoothstep(3.4, 5.8, Lshell) * 0.52);
                dipoleAccum += loopCol * (fInt * dtD * 0.62 * blurAtten);
            }
        }
    }

    vec3 totalPulsar = mix(coronaCol, starCol, starMask) + jetAccum + dipoleAccum;
    // Soft hue-preserving peak rolloff protects textured star & keeps #0080FF/#00FF80 vivid under ACES
    float maxP = max(totalPulsar.r, max(totalPulsar.g, totalPulsar.b));
    if (maxP > 1.38) {
        float compP = 1.38 + (maxP - 1.38) / (1.0 + (maxP - 1.38) * 0.56);
        totalPulsar *= (compP / maxP);
    }
    return baseSky + totalPulsar;
}

// -----------------------------------------------------------------------------
// GPU Navier-Stokes Visual Fluid Sampling + Multi-Octave Waves, Foam & Lava
// -----------------------------------------------------------------------------

vec4 sampleFluidNavierStokes(vec2 worldXZ, out vec2 outGradH) {
    vec2 origin = getFluidDomainOrigin();
    float domSize = getFluidDomainSize();
    vec2 uv = (worldXZ - origin) / domSize + vec2(0.5);
    if (uv.x <= 0.02 || uv.x >= 0.98 || uv.y <= 0.02 || uv.y >= 0.98) {
        outGradH = vec2(0.0);
        return vec4(0.0);
    }
    vec2 edgeMask = smoothstep(0.02, 0.12, uv) * smoothstep(0.02, 0.12, 1.0 - uv);
    float wMask = edgeMask.x * edgeMask.y;
    vec2 texel = vec2(1.0 / 256.0);
    vec4 center = textureLod(fluidSimSampler, uv, 0.0);
    float hL = textureLod(fluidSimSampler, uv - vec2(texel.x, 0.0), 0.0).b;
    float hR = textureLod(fluidSimSampler, uv + vec2(texel.x, 0.0), 0.0).b;
    float hD = textureLod(fluidSimSampler, uv - vec2(0.0, texel.y), 0.0).b;
    float hU = textureLod(fluidSimSampler, uv + vec2(0.0, texel.y), 0.0).b;
    if (any(isnan(center)) || any(isinf(center))) {
        outGradH = vec2(0.0);
        return vec4(0.0);
    }
    outGradH = vec2(hR - hL, hU - hD) * (1.85 * wMask);
    return vec4(center.rg * wMask, center.b * wMask, clamp(center.a * wMask, 0.0, 1.0));
}

// Seamless 4-octave directional capillary waves + GPU Navier-Stokes wake & velocity advection in tangent space
vec3 computeWaterMicroRippleNormalTS(vec3 worldPos, vec3 geomNormal, vec3 T, vec3 B, float hitDist, float timeSec) {
    vec2 gradH;
    vec4 ns = sampleFluidNavierStokes(worldPos.xz, gradH);
    float nsWaveAmp = getLiquidWaveStrength();

    bool seamlessFlow = isDhVolumetricFlowSeamless();
    bool isHorizontalWater = abs(geomNormal.y) >= 0.72;
    // Advect surface UVs smoothly by solved Navier-Stokes horizontal flow field + seamless world-space wind drift
    vec2 farFlowW = seamlessFlow ? (vec2(0.28, -0.14) * (timeSec * 0.22)) : vec2(0.0);
    vec2 totalFlowW = ns.xy * (0.28 * nsWaveAmp) + farFlowW;
    vec2 p;
    if (isHorizontalWater) {
        // World-space XZ coordinates eliminate wave-direction seams across rotated loaded-chunk / DH quads
        p = worldPos.xz - totalFlowW;
    } else {
        vec2 flowWarp = vec2(dot(vec3(totalFlowW.x, 0.0, totalFlowW.y), T), dot(vec3(totalFlowW.x, 0.0, totalFlowW.y), B));
        p = vec2(dot(worldPos, T), dot(worldPos, B)) - flowWarp;
        // Vertical / sloped flowing water advection downward
        p.y -= timeSec * 1.35;
    }

    // Angular frequencies chosen as integer multiples of 2*PI/1200 so tick wrap is C-infinity seamless
    const float w0 =  1.7802358; //  340 * 2pi/1200
    const float w1 =  2.3038346; //  440 * 2pi/1200
    const float w2 = -3.0892328; // -590 * 2pi/1200
    const float w3 =  4.1887902; //  800 * 2pi/1200

    const vec2 d0 = vec2( 0.821,  0.571);
    const vec2 d1 = vec2(-0.459,  0.888);
    const vec2 d2 = vec2( 0.929, -0.370);
    const vec2 d3 = vec2(-0.682, -0.731);

    float distAtten = seamlessFlow
    ? max(0.32, 1.0 / (1.0 + hitDist * 0.0022))
    : (1.0 / (1.0 + hitDist * 0.016));
    float oct2Atten = 1.0 / (1.0 + hitDist * 0.038);
    float oct3Atten = 1.0 / (1.0 + hitDist * 0.082);

    vec2 grad = vec2(0.0);
    grad += d0 * (0.048 * cos(dot(p, d0) *  2.35 - w0 * timeSec));
    grad += d1 * (0.054 * cos(dot(p, d1) *  4.15 - w1 * timeSec));
    grad += d2 * (0.060 * cos(dot(p, d2) *  7.90 - w2 * timeSec)) * oct2Atten;
    grad += d3 * (0.056 * cos(dot(p, d3) * 14.50 - w3 * timeSec)) * oct3Atten;

    // Seamless low-frequency ocean swells visible smoothly past loaded-chunk borders out to 8,192m DH water
    if (seamlessFlow) {
        vec2 swell = d0 * (0.032 * cos(dot(p, d0) * 0.38 - w0 * 0.45 * timeSec))
        + d1 * (0.028 * cos(dot(p, d1) * 0.61 - w1 * 0.40 * timeSec));
        grad += swell * smoothstep(24.0, 96.0, hitDist);
    }

    // Project wave gradient (world XZ on horizontal water) & Navier-Stokes height gradient into tangent frame (T, B)
    vec2 gradScaled = grad * clamp(nsWaveAmp, 0.15, 2.5);
    vec2 gradTS = isHorizontalWater
    ? vec2(dot(vec3(gradScaled.x, 0.0, gradScaled.y), T), dot(vec3(gradScaled.x, 0.0, gradScaled.y), B))
    : gradScaled;
    vec2 nsGradTS = vec2(dot(vec3(gradH.x, 0.0, gradH.y), T), dot(vec3(gradH.x, 0.0, gradH.y), B));
    grad = gradTS + nsGradTS * (0.65 * nsWaveAmp);

    grad *= distAtten;
    return normalize(vec3(-grad.x, -grad.y, 1.0));
}

float evaluateNavierStokesWaterFoam(vec3 worldPos, vec3 geomNormal, float timeSec) {
    float foamStr = getLiquidFoamStrength();
    if (foamStr <= 0.005) {
        return 0.0;
    }
    vec2 gradH;
    vec4 ns = sampleFluidNavierStokes(worldPos.xz, gradH);
    float steep = clamp(length(gradH) * 2.2, 0.0, 1.0);
    float farCrest = 0.0;
    if (isDhVolumetricFlowSeamless()) {
        float wDist = length(worldPos.xz - getFluidDomainOrigin());
        float farFade = smoothstep(22.0, 38.0, wDist);
        // Organic non-periodic 2-octave noise swells (replaces sin*cos periodic polka-dot grid!)
        vec2 swUv = worldPos.xz * 0.045 - vec2(timeSec * 0.16, -timeSec * 0.11);
        float swellN = volValueNoise2D(swUv) * 0.65
        + volValueNoise2D(swUv * 2.17 + vec2(11.3, 4.7)) * 0.35;
        farCrest = smoothstep(0.68, 0.90, swellN) * farFade * 0.28;
    }
    float crest = smoothstep(0.05, 0.35, ns.a + steep * 0.45 + farCrest);
    float flowSlope = (abs(geomNormal.y) < 0.72) ? 0.55 : 0.0;

    vec2 fp = worldPos.xz * 2.8 - ns.xy * 0.4 + vec2(timeSec * 0.18, -timeSec * 0.14);
    float cellN = volValueNoise2D(fp) * 0.6 + volValueNoise2D(fp * 2.4 + vec2(5.1, 8.7)) * 0.4;
    float bubbly = smoothstep(0.38, 0.76, cellN + crest * 0.35 + flowSlope * 0.35);
    return clamp((crest + flowSlope * 0.65) * bubbly * foamStr * 0.68, 0.0, 0.85);
}

void evaluateNavierStokesLavaSurface(
    vec3 worldPos,
    vec3 baseAlbedo,
    float waveStr,
    float timeSec,
out vec3 outCrustAlbedo,
out float outLavaRoughness,
out vec3 outLavaRadiance) {
    vec2 gradH;
    vec4 ns = sampleFluidNavierStokes(worldPos.xz, gradH);
    vec2 p = worldPos.xz * 1.45 - ns.xy * (0.35 * max(0.25, waveStr)) + vec2(timeSec * 0.06, -timeSec * 0.04);
    float conv0 = volValueNoise2D(p);
    float conv1 = volValueNoise2D(p * 2.35 + vec2(conv0 * 1.4, -timeSec * 0.09));
    float ridge = 1.0 - abs(conv1 * 2.0 - 1.0);
    float heat = clamp(pow(ridge, 1.65) * 0.82 + abs(ns.z) * 0.25 + max(0.0, conv0 - 0.55) * 0.55, 0.0, 1.0);

    // Basaltic cooling crust vs sharp incandescent magma fissures (high contrast, never blown to flat peach!)
    vec3 basaltCrust = clamp(baseAlbedo * 0.14, vec3(0.015, 0.008, 0.005), vec3(0.09, 0.035, 0.018));
    vec3 deepRed = vec3(0.72, 0.07, 0.01);
    vec3 brightAmber = vec3(1.85, 0.48, 0.04);
    vec3 whiteCore = vec3(2.65, 1.35, 0.25);

    vec3 magmaGlow = mix(deepRed, brightAmber, smoothstep(0.32, 0.72, heat));
    magmaGlow = mix(magmaGlow, whiteCore, smoothstep(0.80, 0.99, heat));

    float crackMask = smoothstep(0.42, 0.88, heat);
    outCrustAlbedo = mix(basaltCrust, clamp(baseAlbedo * 0.95, vec3(0.15), vec3(0.85)), crackMask);
    outLavaRoughness = mix(0.88, 0.26, crackMask);
    outLavaRadiance = magmaGlow * (0.14 + 0.86 * crackMask);
}

vec2 waterHash22(vec2 p) {
    vec3 p3 = fract(vec3(p.xyx) * vec3(0.1031, 0.1030, 0.0973));
    p3 += dot(p3, p3.yzx + 33.33);
    return fract((p3.xx + p3.yz) * p3.zy);
}

// Fast Voronoi cell-boundary distance (F2 - F1) producing sharp organic optical caustic ridges
float waterVoronoiRidge(vec2 x, float phase) {
    vec2 n = floor(x);
    vec2 f = fract(x);

    float md1 = 8.0;
    float md2 = 8.0;
    for (int j = -1; j <= 1; j++) {
        for (int i = -1; i <= 1; i++) {
            vec2 g = vec2(float(i), float(j));
            vec2 o = waterHash22(n + g);
            o = 0.5 + 0.42 * sin(phase + 6.2831853 * o);
            vec2 r = g + o - f;
            float d = dot(r, r);
            if (d < md1) {
                md2 = md1;
                md1 = d;
            } else if (d < md2) {
                md2 = d;
            }
        }
    }
    return sqrt(md2) - sqrt(md1);
}

// Sunlit caustic shimmer projected along -sunDir onto submerged surfaces
float evaluateWaterCaustics(vec3 worldPos, vec3 sunDir, float waterDepth, float timeSec) {
    float depthEnv = smoothstep(0.04, 0.42, waterDepth) * exp(-waterDepth * 0.075);
    if (depthEnv <= 0.002) {
        return 0.0;
    }

    vec2 projXZ = worldPos.xz - sunDir.xz * (waterDepth / max(0.28, abs(sunDir.y)));
    float p0 = 1.25663706 * timeSec; //  240 * 2pi/1200
    float p1 = 1.78023581 * timeSec; //  340 * 2pi/1200

    vec2 warp = 0.22 * vec2(sin(projXZ.y * 1.45 + p0), cos(projXZ.x * 1.45 - p1));
    float rA = waterVoronoiRidge(projXZ * 0.85 + warp, p0);
    float rB = waterVoronoiRidge(projXZ * 1.18 - warp * 0.8 + vec2(3.7, 1.9), -p1);

    float filA = exp(-11.0 * rA);
    float filB = exp(-13.0 * rB);
    float caustic = clamp(filA * 0.58 + filB * 0.52 + filA * filB * 0.65, 0.0, 1.0);
    return caustic * depthEnv;
}

// =============================================================================
// REAL-LIFE WMO MULTI-GENUS VOLUMETRIC & 3D VOXEL CLOUDS (Nubis Perlin-Worley)
// =============================================================================
// Supports:
//   cloudType  : 0 = Realistic Multi-Layer Volumetric, 1 = 3D Crisp Voxel, 2 = Off
//   cloudGenus : 0 = Dynamic Mixed (All WMO levels), 1 = Cumulus, 2 = Stratocumulus/Stratus,
//                3 = Altocumulus, 4 = Cirrus/Cirrostratus, 5 = Cumulonimbus (Anvil/Incus)
//   Dynamic controls: altitude, thickness, coverage, density, clustering, scale

float cloudHash31(vec3 p) {
    p = fract(p * vec3(0.1031, 0.1030, 0.0973));
    p += dot(p, p.yxz + 33.33);
    return fract((p.x + p.y) * p.z);
}

vec3 cloudHash33(vec3 p) {
    p = fract(p * vec3(0.1031, 0.1030, 0.0973));
    p += dot(p, p.yxz + 33.33);
    return fract((p.xxy + p.yxx) * p.zyx);
}

float cloudValueNoise3D(vec3 p) {
    vec3 i = floor(p);
    vec3 f = fract(p);
    vec3 u = f * f * (3.0 - 2.0 * f);
    float n000 = cloudHash31(i + vec3(0.0, 0.0, 0.0));
    float n100 = cloudHash31(i + vec3(1.0, 0.0, 0.0));
    float n010 = cloudHash31(i + vec3(0.0, 1.0, 0.0));
    float n110 = cloudHash31(i + vec3(1.0, 1.0, 0.0));
    float n001 = cloudHash31(i + vec3(0.0, 0.0, 1.0));
    float n101 = cloudHash31(i + vec3(1.0, 0.0, 1.0));
    float n011 = cloudHash31(i + vec3(0.0, 1.0, 1.0));
    float n111 = cloudHash31(i + vec3(1.0, 1.0, 1.0));
    return mix(
        mix(mix(n000, n100, u.x), mix(n010, n110, u.x), u.y),
        mix(mix(n001, n101, u.x), mix(n011, n111, u.x), u.y),
        u.z
    );
}

// Ultra-fast 2x2x2 (8-cell) rounded-offset 3D cellular Worley noise -> 3.375x faster than 3x3x3 (27-cell)
// while preserving smooth, continuous billowing cauliflower domes with zero GPU TDR stalls!
float cloudWorley3D(vec3 p) {
    vec3 n = floor(p - vec3(0.5));
    vec3 f = p - n;
    float dMin = 4.0;
    for (int z = 0; z <= 1; z++) {
        for (int y = 0; y <= 1; y++) {
            for (int x = 0; x <= 1; x++) {
                vec3 g = vec3(float(x), float(y), float(z));
                vec3 rnd = cloudHash33(n + g);
                vec3 r = g + rnd * 0.72 + vec3(0.14) - f;
                dMin = min(dMin, dot(r, r));
            }
        }
    }
    return clamp(1.0 - sqrt(dMin), 0.0, 1.0);
}

// Curvature shell intersection against a spherical planetary slab around camera Y=64
bool intersectCloudShell(vec3 origin, vec3 dir, float altMin, float altMax, out float tEnter, out float tExit) {
    const float R_EARTH = 637100.0;
    vec3 planetCenter = vec3(origin.x, 64.0 - R_EARTH, origin.z);
    vec3 oc = origin - planetCenter;
    float b = dot(oc, dir);

    float rIn = R_EARTH + (altMin - 64.0);
    float rOut = R_EARTH + (altMax - 64.0);
    float cIn = dot(oc, oc) - rIn * rIn;
    float cOut = dot(oc, oc) - rOut * rOut;

    float dOut = b * b - cOut;
    if (dOut <= 0.0) {
        tEnter = 0.0;
        tExit = 0.0;
        return false;
    }
    float sqrtOut = sqrt(dOut);
    float tOutNear = -b - sqrtOut;
    float tOutFar = -b + sqrtOut;
    if (tOutFar <= 0.0) {
        tEnter = 0.0;
        tExit = 0.0;
        return false;
    }

    float rCam = length(oc);
    float dIn = b * b - cIn;
    if (rCam < rIn) {
        // Viewer below cloud deck
        if (dIn < 0.0 || (-b + sqrt(dIn)) < 0.0) {
            tEnter = 0.0;
            tExit = 0.0;
            return false;
        }
        tEnter = max(0.0, -b + sqrt(dIn));
        tExit = min(4200.0, tOutFar);
    } else if (rCam > rOut) {
        // Viewer above cloud deck
        tEnter = max(0.0, tOutNear);
        float tInHit = (dIn >= 0.0 && (-b - sqrt(dIn)) > 0.0) ? (-b - sqrt(dIn)) : tOutFar;
        tExit = min(4200.0, tInHit);
    } else {
        // Viewer inside cloud deck
        tEnter = 0.0;
        float tInHit = (dIn >= 0.0 && (-b - sqrt(dIn)) > 0.0) ? (-b - sqrt(dIn)) : 4200.0;
        tExit = min(4200.0, min(tOutFar, tInHit));
    }
    return tExit > tEnter + 0.5;
}

// Resolves real meteorological altitude bands, scale multipliers & density per WMO cloud genus + live weather
void resolveCloudGenusStratum(
    int genus, float baseAlt, float baseThick, float rain, float thunder,
out float outAltMin, out float outAltMax, out float outScaleMult, out float outDensityMult
) {
    if (genus == 1) {
        // Cumulus: crisp flat base at mid-low altitude; swells vertically into Congestus when rain builds
        outAltMin = baseAlt;
        outAltMax = outAltMin + baseThick * mix(1.25, 1.85, rain);
        outScaleMult = 1.05;
        outDensityMult = 1.10;
    } else if (genus == 2) {
        // Stratocumulus / Nimbostratus: wide, lower rolling overcast blanket sheets
        outAltMin = max(130.0, baseAlt * 0.78);
        outAltMax = outAltMin + clamp(baseThick * mix(0.75, 1.15, rain), 44.0, 130.0);
        outScaleMult = 2.25;
        outDensityMult = mix(0.92, 1.45, rain);
    } else if (genus == 3) {
        // Altocumulus: elevated mid-tropospheric mackerel-sky cellular wavelets
        outAltMin = max(baseAlt + 125.0, 350.0);
        outAltMax = outAltMin + clamp(baseThick * 0.85, 52.0, 110.0);
        outScaleMult = 0.78;
        outDensityMult = 0.85;
    } else if (genus == 4) {
        // Cirrus / Cirrostratus: GIANT high-altitude stratospheric ice-crystal ribbons (3.6x horizontal span!)
        outAltMin = max(baseAlt + 250.0, 535.0);
        outAltMax = outAltMin + clamp(baseThick * 1.10, 80.0, 145.0);
        outScaleMult = 3.60;
        outDensityMult = 0.40;
    } else if (genus == 5) {
        // Cumulonimbus (Storm Anvil / Incus): massive towering vertical supercell from low base to tropopause
        outAltMin = max(125.0, baseAlt * 0.72);
        outAltMax = outAltMin + clamp(baseThick * 3.10 + thunder * 90.0, 210.0, 440.0);
        outScaleMult = 1.65;
        outDensityMult = 1.55;
    } else {
        // Genus 0 lower storm/weather deck: lowers slightly & thickens vertically as storms form
        outAltMin = mix(baseAlt, max(135.0, baseAlt * 0.76), clamp(rain * 0.7 + thunder * 0.3, 0.0, 1.0));
        outAltMax = outAltMin + mix(baseThick * 1.35, clamp(baseThick * 2.9, 190.0, 390.0), max(thunder, rain * 0.55));
        outScaleMult = mix(1.20, 1.95, rain);
        outDensityMult = mix(1.05, 1.48, max(rain, thunder));
    }
}

float cloudHeightProfile(float h, int genus, float rain, float thunder, out float anvilExpand) {
    anvilExpand = 0.0;
    if (genus == 1) {
        // Cumulus: sharp flat convective base, boiling stacked cauliflower turrets
        return smoothstep(0.0, 0.10, h) * smoothstep(1.0, 0.48, h);
    }
    if (genus == 2) {
        // Stratocumulus / Nimbostratus: broad continuous flat sheet
        float virgaBase = (rain > 0.25) ? smoothstep(-0.18, 0.08, h) * (0.38 * rain) : 0.0;
        return max(virgaBase, smoothstep(0.0, 0.09, h) * smoothstep(0.92, 0.30, h));
    }
    if (genus == 3) {
        // Altocumulus: compact mid-deck cellular cushion layer
        return smoothstep(0.12, 0.34, h) * smoothstep(0.96, 0.62, h);
    }
    if (genus == 4) {
        // Cirrus: ethereal high ice streak profile
        return smoothstep(0.10, 0.38, h) * smoothstep(1.0, 0.58, h);
    }
    if (genus == 5) {
        // Cumulonimbus: dense low storm wall + rising updraft column + GIANT flat spreading tropopause anvil!
        float column = smoothstep(0.03, 0.11, h) * smoothstep(0.98, 0.80, h);
        float anvilDisk = smoothstep(0.68, 0.82, h) * smoothstep(1.0, 0.90, h);
        anvilExpand = anvilDisk * (0.48 + 0.18 * thunder);
        float virga = (rain > 0.15) ? smoothstep(0.0, 0.06, h) * 0.15 : 0.0;
        return max(max(column, anvilDisk * 0.95), virga);
    }
    return smoothstep(0.0, 0.12, h) * smoothstep(1.0, 0.58, h);
}

// Samples WMO cloud optical extinction at 3D world position p inside [altMin, altMax]
float sampleCloudDensity(vec3 p, float altMin, float altMax, int genus, float coverage, float clustering, float scale, float scaleMult, float timeSec, bool detailErosion, out float outHeightFrac, out int outEffGenus) {
    const float R_EARTH = 637100.0;
    vec3 planetCenter = vec3(camera.camPos.x, 64.0 - R_EARTH, camera.camPos.z);
    float altAtP = length(p - planetCenter) - R_EARTH + 64.0;
    float h = clamp((altAtP - altMin) / max(1.0, altMax - altMin), 0.0, 1.0);
    outHeightFrac = h;

    float dayPhase = getDayPhaseRad();
    float rain = getFluidRainStrength();
    float thunder = getCloudThunderStrength();
    vec2 windDir = normalize(vec2(0.91, -0.41) + vec2(sin(dayPhase), cos(dayPhase)) * 0.24);
    float windSpeed = mix(2.35, 3.45, 0.5 - 0.5 * cos(dayPhase)) * (1.0 + rain * 0.55 + thunder * 0.75);
    vec2 windVec = windDir * (timeSec * windSpeed);
    float effScale = max(0.30, scale * scaleMult);
    float invScale = 1.0 / effScale;

    // Synoptic weather clustering field (slow broad fronts)
    vec2 clusterXZ = (p.xz + windVec * 0.45) * (0.0020 * invScale);
    vec2 clusterMorph = vec2(-timeSec * 0.014, timeSec * 0.011);
    float macro0 = volValueNoise2D(clusterXZ + clusterMorph);
    float macro1 = volValueNoise2D(clusterXZ * 2.15 + vec2(9.3, 4.7) - clusterMorph * 1.35);
    float weatherCluster = mix(0.55, macro0 * 0.68 + macro1 * 0.32, clustering);

    // Rain & Thunder physically drive synoptic sky coverage outward into overcast decks
    float weatherCovBoost = rain * 0.36 + thunder * 0.28;
    float effCov = clamp(coverage + weatherCovBoost, 0.05, 0.98);
    float localCoverage = clamp(effCov + (weatherCluster - 0.5) * mix(0.16, 0.74, clustering), 0.02, 0.99);

    int effGenus = genus;
    if (genus == 0) {
        if (thunder > 0.25 && weatherCluster > 0.46) {
            effGenus = 5; // Towering storm Cumulonimbus anvils during thunderstorms
        } else if (rain > 0.22) {
            effGenus = (weatherCluster > 0.68 && thunder > 0.05) ? 5 : 2; // Wide brooding gray Stratus/Nimbostratus rain deck
        } else if (weatherCluster > 0.76) {
            effGenus = 5; // Isolated distant anvil towers
        } else if (weatherCluster > 0.44) {
            effGenus = 1; // Classic billowing Cumulus fields
        } else {
            effGenus = 2; // Rolling Stratocumulus shelves
        }
    }
    outEffGenus = effGenus;

    float anvilExpand;
    float hGrad = cloudHeightProfile(h, effGenus, rain, thunder, anvilExpand);
    if (hGrad <= 0.001) {
        return 0.0;
    }

    vec2 shear = windDir * (h * h * mix(18.0, 74.0, (effGenus == 4 || effGenus == 5) ? 1.0 : 0.32));
    float buoyY = timeSec * ((effGenus == 5 || effGenus == 1) ? 0.58 : 0.20);
    vec3 q = (p + vec3(windVec.x + shear.x, -buoyY, windVec.y + shear.y)) * (0.0062 * invScale);

    float waveBandMask = 1.0;
    if (effGenus == 2) {
        // Stratocumulus / Nimbostratus: broad continuous flat sheets
        q.y *= 0.52;
        q.xz *= 0.68;
    } else if (effGenus == 3) {
        // Altocumulus: distinct mackerel-sky gravity wave bands perpendicular to wind!
        vec2 perpDir = vec2(-windDir.y, windDir.x);
        float waveArg = dot(q.xz, perpDir) * 7.5 + sin(dot(q.xz, windDir) * 3.2) * 1.4;
        waveBandMask = smoothstep(-0.35, 0.55, cos(waveArg));
        q.xz *= 1.48;
    } else if (effGenus == 4) {
        // Cirrus / Cirrostratus: HUGE swept jet-stream ice filaments & uncinus hooked tails!
        vec2 jet = vec2(dot(q.xz, windDir), dot(q.xz, vec2(-windDir.y, windDir.x)));
        float hook = sin(jet.x * 2.4 + timeSec * 0.015) * 0.35;
        q.xz = vec2(jet.x * 0.34, (jet.y + hook) * 2.65);
    }

    vec3 warpQ = vec3(
    cloudValueNoise3D(q * 0.72 + vec3(timeSec * 0.020, timeSec * 0.010, 0.0)) - 0.5,
    (cloudValueNoise3D(q * 0.85 + vec3(7.1, timeSec * 0.017, 3.4)) - 0.5) * (effGenus == 2 ? 0.30 : 0.68),
    cloudValueNoise3D(q * 0.72 + vec3(0.0, -timeSec * 0.013, -timeSec * 0.018)) - 0.5
    );
    vec3 qMorphed = q + warpQ * ((effGenus == 4) ? 0.85 : 0.65);

    // Streamlined Perlin-Worley synthesis (1 fast 2x2x2 Worley + 2 Value3D octaves instead of 3x 27-cell Worley loops)
    float perlinBase = cloudValueNoise3D(qMorphed) * 0.64 + cloudValueNoise3D(qMorphed * 2.13 + vec3(5.2, 1.3, 9.7)) * 0.36;
    float worleyWeight = (effGenus == 1 || effGenus == 5) ? 0.56 : ((effGenus == 3) ? 0.48 : ((effGenus == 2) ? 0.26 : 0.12));
    float cauliflower = (worleyWeight > 0.15)
    ? cloudWorley3D(qMorphed * 1.48 + vec3(-timeSec * 0.010, timeSec * 0.008, timeSec * 0.012))
    : perlinBase;

    float baseShape = clamp(mix(perlinBase, cauliflower, worleyWeight) * 1.15, 0.0, 1.0);

    // In Cumulonimbus anvils (h > 0.72), mushroom anvil spreads horizontally across wide sky area
    float shapeWithProfile = baseShape * hGrad * waveBandMask;
    if (effGenus == 5 && anvilExpand > 0.01) {
        shapeWithProfile = max(shapeWithProfile, mix(perlinBase, 0.78, 0.35) * anvilExpand * 1.55);
    }

    float threshold = clamp(1.0 - (localCoverage + anvilExpand), 0.04, 0.90);
    float edgeSoftness = (effGenus == 4) ? 0.38 : ((effGenus == 1 || effGenus == 5) ? 0.26 : 0.34);
    float rawCloud = smoothstep(threshold, min(0.99, threshold + edgeSoftness), shapeWithProfile);
    if (rawCloud <= 0.002) {
        return 0.0;
    }

    if (detailErosion) {
        vec3 erodeFlow = vec3(timeSec * 0.024, timeSec * 0.014, -timeSec * 0.019);
        float detailF = cloudValueNoise3D(qMorphed * 5.4 - erodeFlow * 1.25);
        float rimCrumble = mix(0.18, 0.44, 1.0 - smoothstep(0.05, 0.50, rawCloud));
        rawCloud = clamp(rawCloud - (1.0 - detailF) * rimCrumble, 0.0, 1.0);
    }

    // Virga precipitation curtains dangling slightly below storm cloud bases
    if (detailErosion && rain > 0.25 && (effGenus == 5 || effGenus == 2) && h < 0.14) {
        float virgaStreak = cloudValueNoise3D(vec3(p.xz * 0.065, p.y * 0.012 - timeSec * 0.6));
        rawCloud = max(rawCloud, virgaStreak * smoothstep(0.0, 0.10, h) * rain * 0.22);
    }

    return rawCloud;
}

// Fast 1-tap noise-only shadow density probe (eliminates 6x Worley loops per shaded cloud step!)
float sampleCloudShadowFast(vec3 p, float altMin, float altMax, float coverage, float scale, float scaleMult, float timeSec) {
    const float R_EARTH = 637100.0;
    vec3 planetCenter = vec3(camera.camPos.x, 64.0 - R_EARTH, camera.camPos.z);
    float altAtP = length(p - planetCenter) - R_EARTH + 64.0;
    float h = clamp((altAtP - altMin) / max(1.0, altMax - altMin), 0.0, 1.0);
    float hEnv = smoothstep(0.0, 0.12, h) * smoothstep(1.0, 0.52, h);
    if (hEnv <= 0.002) return 0.0;
    float invScale = 1.0 / max(0.30, scale * scaleMult);
    vec3 q = (p + vec3(timeSec * 2.5, 0.0, -timeSec * 1.1)) * (0.0062 * invScale);
    float n = cloudValueNoise3D(q) * 0.68 + cloudValueNoise3D(q * 2.1 + vec3(4.1, 1.7, 8.3)) * 0.32;
    float thr = clamp(1.0 - coverage, 0.06, 0.88);
    return smoothstep(thr, min(0.99, thr + 0.30), n * hEnv * 1.15);
}

vec3 shadeCloudScatter(vec3 p, float hFrac, float stepDens, vec3 rayDir, vec3 sunDir, float twilight, float altMin, float altMax, int genus, int effGenus, float coverage, float clustering, float scale, float scaleMult, float densityScale, float timeSec) {
    float rain = getFluidRainStrength();
    float thunder = getCloudThunderStrength();
    float flash = getCloudLightningFlash();

    float effCov = clamp(coverage + rain * 0.36 + thunder * 0.28, 0.05, 0.98);
    float sd0 = sampleCloudShadowFast(p + sunDir * 28.0, altMin, altMax, effCov, scale, scaleMult, timeSec);
    float sd1 = sampleCloudShadowFast(p + sunDir * 96.0, altMin, altMax, effCov, scale, scaleMult, timeSec);
    float sunOptical = (sd0 * 0.036 + sd1 * 0.058) * densityScale;

    float cosTheta = dot(rayDir, sunDir);
    float hgFwd = evaluateHenyeyGreensteinPhase(cosTheta, (effGenus == 4) ? 0.84 : 0.74);
    float hgBack = evaluateHenyeyGreensteinPhase(cosTheta, -0.26);
    float phase = mix(hgBack, hgFwd, 0.74) * 3.4 + 0.16;

    // Beer-Lambert + Schneider multi-scattering powder
    float beer = exp(-sunOptical * mix(1.65, 2.35, rain * 0.6 + thunder * 0.4));
    float powder = 1.0 - exp(-sunOptical * 2.2 + 0.12);
    float directTrans = mix(beer, beer * powder * 2.0, (effGenus == 4) ? 0.25 : 0.55);

    // Storm sky attenuates sunlight & shifts clouds toward brooding slate-gray underbellies!
    float stormOvercast = clamp(rain * 0.68 + thunder * 0.32, 0.0, 1.0);
    vec3 noonSunCol = vec3(3.15, 2.98, 2.75);
    vec3 sunsetSunCol = vec3(3.40, 1.05, 0.36);
    vec3 sunCol = mix(noonSunCol, sunsetSunCol, clamp(twilight * 1.15, 0.0, 1.0))
    * smoothstep(-0.08, 0.16, sunDir.y)
    * max(0.28, camera.sunDirection.w)
    * mix(1.0, 0.28, stormOvercast);

    float dayVis = smoothstep(-0.20, 0.25, sunDir.y);
    vec3 clearTop = mix(vec3(0.05, 0.07, 0.14), vec3(0.74, 0.86, 1.06), dayVis);
    vec3 clearBot = mix(vec3(0.02, 0.03, 0.06), vec3(0.28, 0.35, 0.48), dayVis);
    vec3 stormBot = mix(vec3(0.012, 0.015, 0.024), vec3(0.09, 0.105, 0.13), dayVis);
    vec3 stormTop = mix(vec3(0.03, 0.038, 0.06), vec3(0.32, 0.36, 0.44), dayVis);

    vec3 topAmb = mix(clearTop, stormTop, (effGenus == 5 || effGenus == 2) ? max(stormOvercast, 0.48) : stormOvercast * 0.75);
    vec3 botAmb = mix(clearBot, stormBot, (effGenus == 5 || effGenus == 2) ? max(stormOvercast, 0.62) : stormOvercast * 0.82);
    vec3 ambCol = mix(botAmb, topAmb, mix(0.18, 1.0, hFrac));

    // Synchronized volumetric intra-cloud lightning flash glow!
    vec3 lightningGlow = vec3(0.0);
    if (flash > 0.01 && effGenus != 4) {
        float cellBurst = cloudValueNoise3D(p * 0.0085 + vec3(timeSec * 0.4, 0.0, timeSec * 0.3));
        float innerMask = smoothstep(0.25, 0.82, cellBurst) * mix(0.55, 1.35, 1.0 - abs(hFrac - 0.38));
        lightningGlow = vec3(1.55, 1.92, 3.15) * (flash * innerMask * 2.4);
    }

    vec3 moonDir = -sunDir;
    float moonPhaseVis = smoothstep(-0.04, 0.18, moonDir.y);
    vec3 moonLit = vec3(0.16, 0.24, 0.42) * moonPhaseVis * (0.45 + 0.55 * evaluateHenyeyGreensteinPhase(dot(rayDir, moonDir), 0.55)) * exp(-sunOptical * 0.75) * mix(1.0, 0.35, stormOvercast);

    return sunCol * directTrans * phase + ambCol + moonLit + lightningGlow;
}

void raymarchCloudStratum(
    vec3 origin, vec3 rayDir, vec3 sunDir, float twilight,
    int stratumGenus, float altMin, float altMax, float scaleMult, float densityMult,
    float coverage, float clustering, float scale, float densityScl, float timeSec,
    bool isPrimaryRay, bool isSpecRefl, float ditherNoise, float maxHitT,
inout vec3 accumLight, inout float trans
) {
    float tEnter, tExit;
    if (!intersectCloudShell(origin, rayDir, altMin, altMax, tEnter, tExit)) {
        return;
    }
    if (tEnter >= maxHitT - 0.5) {
        return;
    }
    tExit = min(tExit, maxHitT);
    if (tExit <= tEnter + 0.5) {
        return;
    }

    // Skip volumetric cloud raymarching entirely on indirect diffuse GI bounce miss rays!
    if (!isPrimaryRay && !isSpecRefl) {
        return;
    }

    float maxSpan = (stratumGenus == 4) ? 2400.0 : 1900.0;
    int steps = isPrimaryRay ? ((stratumGenus == 4) ? 7 : 18) : 6;
    float marchDist = min(tExit - tEnter, isPrimaryRay ? maxSpan : 1000.0);
    if (marchDist <= 1.0) {
        return;
    }

    float dt = marchDist / float(steps);
    float t = tEnter + dt * ditherNoise;
    float tEnd = tEnter + marchDist;
    float hazeDistRef = tEnter + marchDist * 0.35;
    float horizonFade = exp(-max(0.0, hazeDistRef - 460.0) * 0.00048);

    vec3 stratumLight = vec3(0.0);
    float stratumTrans = 1.0;

    for (int i = 0; i < steps && t < tEnd; i++) {
        vec3 p = origin + rayDir * t;
        float hFrac;
        int effGenus;
        float dens = sampleCloudDensity(p, altMin, altMax, stratumGenus, coverage, clustering, scale, scaleMult, timeSec, isPrimaryRay, hFrac, effGenus);
        if (dens > 0.002) {
            float sigma = dens * densityScl * densityMult * 0.055;
            vec3 stepLight = shadeCloudScatter(p, hFrac, dens, rayDir, sunDir, twilight, altMin, altMax, stratumGenus, effGenus, coverage, clustering, scale, scaleMult, densityScl * densityMult, timeSec);
            float stepTrans = exp(-sigma * dt);
            vec3 integ = stepLight * (1.0 - stepTrans);
            stratumLight += stratumTrans * integ;
            stratumTrans *= stepTrans;
            if (stratumTrans < 0.02) {
                stratumTrans = 0.0;
                break;
            }
            t += dt;
        } else {
            // Empty-space acceleration outside cloud billows
            t += dt * 1.45;
        }
    }

    if (stratumTrans < 0.998) {
        float effAlpha = (1.0 - stratumTrans) * clamp(horizonFade, 0.08, 1.0);
        accumLight += trans * stratumLight * clamp(horizonFade, 0.08, 1.0);
        trans *= (1.0 - effAlpha);
    }
}

vec3 evaluateVolumetricClouds(vec3 origin, vec3 rayDir, vec3 sunDir, vec3 skyBase, float twilight, bool isPrimaryRay, bool isSpecRefl, float ditherNoise, float maxHitT) {
    float baseAlt = getCloudAltitude();
    float baseThick = getCloudThickness();
    float coverage = getCloudCoverage();
    float densityScl = getCloudDensity();
    float clustering = getCloudClustering();
    float scale = getCloudScale();
    int genus = getCloudGenus();
    float timeSec = getCloudTimeSec();
    float rain = getFluidRainStrength();
    float thunder = getCloudThunderStrength();

    vec3 accumLight = vec3(0.0);
    float trans = 1.0;

    if (genus == 0) {
        // True Multi-Stratum Atmosphere:
        //  1) Lower Weather Deck (Cumulus -> Storm Gray Stratus -> Towering Cumulonimbus Anvils)
        float lowMin, lowMax, lowScale, lowDens;
        resolveCloudGenusStratum(0, baseAlt, baseThick, rain, thunder, lowMin, lowMax, lowScale, lowDens);
        raymarchCloudStratum(origin, rayDir, sunDir, twilight, 0, lowMin, lowMax, lowScale, lowDens,
            coverage, clustering, scale, densityScl, timeSec, isPrimaryRay, isSpecRefl, ditherNoise, maxHitT, accumLight, trans);

        //  2) High-Altitude Giant Cirrus Ice Stratum visible above/between lower weather bands!
        if (trans > 0.03 && isPrimaryRay) {
            float hiMin, hiMax, hiScale, hiDens;
            resolveCloudGenusStratum(4, baseAlt, baseThick, rain, thunder, hiMin, hiMax, hiScale, hiDens);
            raymarchCloudStratum(origin, rayDir, sunDir, twilight, 4, hiMin, hiMax, hiScale, hiDens,
                clamp(coverage * 0.85, 0.15, 0.80), clustering, scale, densityScl, timeSec, true, false, ditherNoise, maxHitT, accumLight, trans);
        }
    } else {
        float altMin, altMax, sMult, dMult;
        resolveCloudGenusStratum(genus, baseAlt, baseThick, rain, thunder, altMin, altMax, sMult, dMult);
        raymarchCloudStratum(origin, rayDir, sunDir, twilight, genus, altMin, altMax, sMult, dMult,
            coverage, clustering, scale, densityScl, timeSec, isPrimaryRay, isSpecRefl, ditherNoise, maxHitT, accumLight, trans);
    }

    if (trans > 0.998) {
        return skyBase;
    }
    return accumLight + skyBase * trans;
}

vec3 evaluateVoxelCloudStratum(vec3 origin, vec3 rayDir, vec3 sunDir, vec3 skyBase, float twilight, int stratumGenus, float altMin, float altMax, float scaleMult, float densityMult, float coverage, float clustering, float scale, float densityScl, float timeSec, float maxHitT) {
    float rain = getFluidRainStrength();
    float thunder = getCloudThunderStrength();
    float flash = getCloudLightningFlash();

    float tEnter, tExit;
    if (!intersectCloudShell(origin, rayDir, altMin, altMax, tEnter, tExit)) {
        return skyBase;
    }
    tEnter = max(0.0, tEnter);
    if (tEnter >= maxHitT - 0.5) {
        return skyBase;
    }
    tExit = min(min(tExit, tEnter + 2400.0), maxHitT);
    if (tExit <= tEnter + 0.5) {
        return skyBase;
    }

    // Per-genus crisp 3D Voxel grid dimensions so every cloud type is unmistakably distinct even in Voxel mode!
    float cellXZ = ((stratumGenus == 4) ? 28.0 : (stratumGenus == 2 ? 20.0 : 11.0)) * clamp(scale * mix(1.0, scaleMult, 0.35), 0.4, 3.2);
    float cellY = (stratumGenus == 4) ? 5.0 : ((stratumGenus == 2) ? 7.0 : 8.5);
    vec3 cellSize = vec3(cellXZ, cellY, cellXZ);

    vec3 startPos = origin + rayDir * (tEnter + 0.05);
    vec3 pGrid = startPos / cellSize;
    ivec3 vox = ivec3(floor(pGrid));
    ivec3 stepDir = ivec3(
    (rayDir.x >= 0.0) ? 1 : -1,
    (rayDir.y >= 0.0) ? 1 : -1,
    (rayDir.z >= 0.0) ? 1 : -1);

    vec3 safeInv = vec3(
    (abs(rayDir.x) > 1e-6) ? (1.0 / rayDir.x) : 1e6,
    (abs(rayDir.y) > 1e-6) ? (1.0 / rayDir.y) : 1e6,
    (abs(rayDir.z) > 1e-6) ? (1.0 / rayDir.z) : 1e6);
    vec3 tDelta = abs(cellSize * safeInv);
    vec3 nextBound = vec3(
    (float(vox.x + (stepDir.x > 0 ? 1 : 0))) * cellSize.x,
    (float(vox.y + (stepDir.y > 0 ? 1 : 0))) * cellSize.y,
    (float(vox.z + (stepDir.z > 0 ? 1 : 0))) * cellSize.z);
    vec3 tMax = (nextBound - origin) * safeInv;
    tMax = mix(tMax, vec3(1e9), lessThanEqual(abs(rayDir), vec3(1e-6)));

    vec3 faceNormal = normalize(-rayDir);
    float tCurr = tEnter;
    const int MAX_DDA_STEPS = 56;

    for (int i = 0; i < MAX_DDA_STEPS; i++) {
        vec3 vCenter = (vec3(vox) + vec3(0.5)) * cellSize;
        if (vCenter.y >= altMin - cellY * 0.5 && vCenter.y <= altMax + cellY * 0.5) {
            float hFrac;
            int effGenus;
            float d = sampleCloudDensity(vCenter, altMin, altMax, stratumGenus, coverage, clustering, scale, scaleMult, timeSec, false, hFrac, effGenus);
            if (d > ((stratumGenus == 4) ? 0.10 : 0.14)) {
                float sunOccl = 0.0;
                float uH;
                int uG;
                sunOccl += sampleCloudDensity(vCenter + sunDir * cellXZ * 1.6, altMin, altMax, stratumGenus, coverage, clustering, scale, scaleMult, timeSec, false, uH, uG);
                sunOccl += sampleCloudDensity(vCenter + sunDir * cellXZ * 3.6, altMin, altMax, stratumGenus, coverage, clustering, scale, scaleMult, timeSec, false, uH, uG);
                float selfShadow = exp(-sunOccl * densityScl * densityMult * 1.15);

                float stormDark = clamp(rain * 0.65 + thunder * 0.35, 0.0, 1.0);
                float dayVis = smoothstep(-0.20, 0.25, sunDir.y);
                float ndl = max(0.0, dot(faceNormal, sunDir));
                float faceShade = mix(0.42, 1.0, ndl) * mix(0.68, 1.0, max(0.0, faceNormal.y * 0.5 + 0.5));
                float topBright = mix(0.62, 1.0, hFrac);

                vec3 sunTint = mix(vec3(2.25, 2.15, 2.02), vec3(2.55, 0.94, 0.38), clamp(twilight * 1.15, 0.0, 1.0))
                * max(0.25, camera.sunDirection.w) * dayVis * selfShadow * mix(1.0, 0.35, stormDark);
                vec3 clearAmb = mix(vec3(0.08, 0.11, 0.20), vec3(0.56, 0.65, 0.82), dayVis);
                vec3 stormAmb = mix(vec3(0.03, 0.035, 0.05), vec3(0.22, 0.25, 0.30), dayVis);
                vec3 ambTint = mix(clearAmb, stormAmb, (effGenus == 5 || effGenus == 2) ? max(stormDark, 0.50) : stormDark * 0.8);

                vec3 voxFlash = vec3(0.0);
                if (flash > 0.01 && stratumGenus != 4) {
                    float fCell = cloudHash31(vec3(vox) * 0.21 + vec3(floor(timeSec * 3.0)));
                    voxFlash = vec3(1.1, 1.4, 2.4) * (flash * smoothstep(0.35, 0.9, fCell));
                }

                vec3 voxelCol = (sunTint * (0.35 + 0.65 * faceShade) * topBright + ambTint * (0.64 + 0.36 * max(0.0, faceNormal.y)))
                * clamp(0.72 + 0.28 * d, 0.72, 1.12) + voxFlash;
                float alpha = clamp(d * densityScl * densityMult * ((stratumGenus == 4) ? 0.52 : 0.95), 0.18, 0.97)
                * exp(-max(0.0, tCurr - 460.0) * 0.00048);
                return mix(skyBase, voxelCol, alpha);
            }
        }

        if (tMax.x < tMax.y && tMax.x < tMax.z) {
            tCurr = tMax.x;
            tMax.x += tDelta.x;
            vox.x += stepDir.x;
            faceNormal = vec3(- float(stepDir.x), 0.0, 0.0);
        } else if (tMax.y < tMax.z) {
            tCurr = tMax.y;
            tMax.y += tDelta.y;
            vox.y += stepDir.y;
            faceNormal = vec3(0.0, - float(stepDir.y), 0.0);
        } else {
            tCurr = tMax.z;
            tMax.z += tDelta.z;
            vox.z += stepDir.z;
            faceNormal = vec3(0.0, 0.0, - float(stepDir.z));
        }
        if (tCurr > tExit) {
            break;
        }
    }
    return skyBase;
}

vec3 evaluateVoxelClouds(vec3 origin, vec3 rayDir, vec3 sunDir, vec3 skyBase, float twilight, float maxHitT) {
    float baseAlt = getCloudAltitude();
    float baseThick = getCloudThickness();
    float coverage = getCloudCoverage();
    float densityScl = getCloudDensity();
    float clustering = getCloudClustering();
    float scale = getCloudScale();
    int genus = getCloudGenus();
    float timeSec = getCloudTimeSec();
    float rain = getFluidRainStrength();
    float thunder = getCloudThunderStrength();

    if (genus == 0) {
        // High stratospheric Cirrus voxel streaks first (background), then lower Storm/Cumulus voxel deck!
        float hiMin, hiMax, hiScale, hiDens;
        resolveCloudGenusStratum(4, baseAlt, baseThick, rain, thunder, hiMin, hiMax, hiScale, hiDens);
        vec3 res = evaluateVoxelCloudStratum(origin, rayDir, sunDir, skyBase, twilight, 4, hiMin, hiMax, hiScale, hiDens,
            clamp(coverage * 0.85, 0.15, 0.80), clustering, scale, densityScl, timeSec, maxHitT);

        float lowMin, lowMax, lowScale, lowDens;
        resolveCloudGenusStratum(0, baseAlt, baseThick, rain, thunder, lowMin, lowMax, lowScale, lowDens);
        return evaluateVoxelCloudStratum(origin, rayDir, sunDir, res, twilight, 0, lowMin, lowMax, lowScale, lowDens,
            coverage, clustering, scale, densityScl, timeSec, maxHitT);
    }

    float altMin, altMax, sMult, dMult;
    resolveCloudGenusStratum(genus, baseAlt, baseThick, rain, thunder, altMin, altMax, sMult, dMult);
    return evaluateVoxelCloudStratum(origin, rayDir, sunDir, skyBase, twilight, genus, altMin, altMax, sMult, dMult,
        coverage, clustering, scale, densityScl, timeSec, maxHitT);
}

// Evaluates how much a sky ray passes through opaque clouds vs cloud apertures/fringes for crepuscular godrays
float evaluateCloudDeckCrepuscularAtten(vec3 origin, vec3 rayDir, float jitter) {
    int cType = getCloudType();
    if (cType == 2 || isEndDimension() || isNetherDimension()) {
        return 1.0;
    }
    int genus = getCloudGenus();
    float altMin, altMax, sMult, dMult;
    resolveCloudGenusStratum(genus, getCloudAltitude(), getCloudThickness(), getFluidRainStrength(), getCloudThunderStrength(),
                             altMin, altMax, sMult, dMult);
    float tEnter, tExit;
    if (!intersectCloudShell(origin, rayDir, altMin, altMax, tEnter, tExit)) {
        return 1.0;
    }
    float marchDist = min(tExit - tEnter, 950.0);
    if (marchDist <= 1.0) {
        return 1.0;
    }

    float coverage = getCloudCoverage();
    float densityScl = getCloudDensity();
    float clustering = getCloudClustering();
    float scale = getCloudScale();
    float timeSec = getCloudTimeSec();

    const int STEPS = 4;
    float dt = marchDist / float(STEPS);
    float tau = 0.0;
    float unusedH;
    int unusedG;
    for (int i = 0; i < STEPS; i++) {
        float t = tEnter + (float(i) + jitter) * dt;
        vec3 p = origin + rayDir * t;
        float d = sampleCloudDensity(p, altMin, altMax, genus, coverage, clustering, scale, sMult, timeSec, false, unusedH, unusedG);
        tau += d * densityScl * dMult * 0.048 * dt;
    }
    float viewTrans = exp(-tau);
    return clamp(viewTrans * (1.0 + 0.55 * (1.0 - viewTrans) * viewTrans), 0.04, 1.15);
}

vec3 evaluateAtmosphereCloudsDepth(vec3 origin, vec3 rayDir, vec3 sunDir, vec3 skyBase, float twilight, bool isPrimaryRay, bool isSpecRefl, float ditherNoise, float maxHitT) {
    int cType = getCloudType();
    if (cType == 2 || isEndDimension() || isNetherDimension()) {
        return skyBase;
    }
    if (cType == 1) {
        return evaluateVoxelClouds(origin, rayDir, sunDir, skyBase, twilight, maxHitT);
    }
    return evaluateVolumetricClouds(origin, rayDir, sunDir, skyBase, twilight, isPrimaryRay, isSpecRefl, ditherNoise, maxHitT);
}

vec3 evaluateAtmosphereClouds(vec3 origin, vec3 rayDir, vec3 sunDir, vec3 skyBase, float twilight, bool isPrimaryRay, bool isSpecRefl, float ditherNoise) {
    return evaluateAtmosphereCloudsDepth(origin, rayDir, sunDir, skyBase, twilight, isPrimaryRay, isSpecRefl, ditherNoise, 1e9);
}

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

#endif // JING_COMMON_HWRT_GLSL
