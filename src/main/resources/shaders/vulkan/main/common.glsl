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

#define PBR_FLAGS_FULL_5CH (PBR_FLAG_HAS_5CH_ARRAY | PBR_FLAG_HAS_NORMAL | PBR_FLAG_HAS_AO | PBR_FLAG_HAS_EDGE | PBR_FLAG_HAS_RHGSBM)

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

// Pure 16-bit ALU barycentric interpolation for triangle attributes
f16vec3 f16BarycentricLerp3(f16vec3 v0, f16vec3 v1, f16vec3 v2, f16vec2 bary16) {
    float16_t w0 = float16_t(1.0) - bary16.x - bary16.y;
    return v0 * w0 + v1 * bary16.x + v2 * bary16.y;
}

f16vec2 f16BarycentricLerp2(f16vec2 uv0, f16vec2 uv1, f16vec2 uv2, f16vec2 bary16) {
    float16_t w0 = float16_t(1.0) - bary16.x - bary16.y;
    return uv0 * w0 + uv1 * bary16.x + uv2 * bary16.y;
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
    vec4 camPos;       // xyz = pos, w = time
    vec4 sunDirection; // xyz = normalized sun dir, w = sun intensity
    vec4 skyZenith;    // rgb = sky color, w = fog density
    vec4 skyHorizon;   // rgb = horizon color, w = ambient light
    uvec4 screenDim;   // x = width, y = height, z = frameIndex, w = flags (bit0 = hdr, bits[3:1] = moonPhase 0..7)
};

layout(binding = 0, set = 0) uniform accelerationStructureEXT topLevelAS;
layout(binding = 1, set = 0) uniform CameraUBO {
    CameraData camera;
};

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

// Dedicated 2K BC6H Single Full Moon Sampler (Set 0, Binding 9)
layout(binding = 9, set = 0) uniform sampler2D moonSampler;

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
// Ray Payloads
// -----------------------------------------------------------------------------
struct HitPayload {
    vec3 radiance;
    float hitT;
    vec3 normal;
    float roughness;
    vec3 albedo;
    float metallic;
    vec3 worldPos;
    uint hitKind;           // 0 = miss, 1 = opaque, 2 = translucent
    vec3 transmittanceTint; // Cumulative Stieltjes colored transmittance through glass_panes / translucent media
    float transmittance;    // Scalar optical transmittance T in [0, 1] (collapses at tau_term = 0.01)
    vec3 geomNormal;        // True geometric triangle normal (for safe bounce origin offsets & sampling)
    float ao;               // Sampled PBR ambient occlusion [0, 1]
    uint rngSeed;           // Propagated PCG seed for jittered NEE soft shadows
    uint bounceIndex;       // 0 = primary ray, 1+ = indirect bounces
};

struct ShadowPayload {
    float visibility;       // 1.0 = fully lit, 0.0 = fully occluded, (0..1) = partial translucent shadow
    vec3  shadowColorTint;  // Colored caustic shadow tint from stained glass panes
};

#endif // JING_COMMON_HWRT_GLSL
