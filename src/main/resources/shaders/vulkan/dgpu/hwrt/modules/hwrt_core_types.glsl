// =============================================================================
// JingZero HWRT Module: Core Types, FP16 Vertex BDA, UBO, Bindings & Payloads
// =============================================================================
#ifndef JING_HWRT_CORE_TYPES_GLSL
#define JING_HWRT_CORE_TYPES_GLSL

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
#define PBR_FLAG_NETHER_PORTAL_MASK (PBR_FLAG_TRANSLUCENT | PBR_FLAG_LAVA)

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
    uint topSlice = rec.materialInfo.x & 0xFFFFu;
    uint bottomSlice = (rec.materialInfo.x >> 16u) & 0xFFFFu;
    if (bottomSlice == 0u) bottomSlice = topSlice;

    uint northSlice = uint(rec.horizontalFaceSlices16.x);
    uint southSlice = uint(rec.horizontalFaceSlices16.y);
    uint eastSlice = uint(rec.horizontalFaceSlices16.z);
    uint westSlice = uint(rec.horizontalFaceSlices16.w);

    // If horizontal face slots are unpopulated (0), fall back to topSlice (uniform block/entity)
    if (northSlice == 0u) northSlice = topSlice;
    if (southSlice == 0u) southSlice = northSlice;
    if (eastSlice == 0u) eastSlice = northSlice;
    if (westSlice == 0u) westSlice = eastSlice;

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

// Shared low-cost 2D value noise primitive (used by fluids, weather water film, clouds & End black hole)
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
    vec4 dynLightPosRad[16];   // xyz = nearest colored light block world pos, w = radius (<=0 inactive) [bytes 1184..1439]
    vec4 dynLightColPow[16];   // rgb = linear RGB emission tint, w = intensity power [bytes 1440..1695]
    vec4 beaconBeamPosHeight[8];  // xyz = active beacon top-center world pos, w = beam height (<=0 inactive) [bytes 1696..1823]
    vec4 beaconBeamColorPower[8]; // rgb = linear beam color (default #96dbff = 0.3050,0.7084,1.0), w = power [bytes 1824..1951]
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
#define JZ_RGSS_MODE - 1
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
// Upscaled Multi-Frame Nether Portal 2D Array for Cross-Pixel Optical-Flow Interpolation (Set 0, Binding 29)
layout (binding = 29, set = 0) uniform sampler2DArray netherPortalFrames;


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


#endif // JING_HWRT_CORE_TYPES_GLSL
