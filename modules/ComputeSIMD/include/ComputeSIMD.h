#ifndef COMPUTESIMD_H
#define COMPUTESIMD_H

#include <stdint.h>
#include <stddef.h>
#include <stdbool.h>

#ifdef _WIN32
    #ifdef COMPUTESIMD_EXPORTS
        #define COMPUTESIMD_API __declspec(dllexport)
    #else
        #define COMPUTESIMD_API __declspec(dllimport)
    #endif
#else
    #define COMPUTESIMD_API __attribute__((visibility("default")))
#endif

#ifdef __cplusplus
extern "C" {
#endif

/* ========================================================================= */
/*                              DATA STRUCTURES                              */
/* ========================================================================= */

typedef struct ComputeSIMD_vec2 {
    float x, y;
} ComputeSIMD_vec2;

typedef struct ComputeSIMD_vec3 {
    float x, y, z;
} ComputeSIMD_vec3;

typedef struct ComputeSIMD_vec4 {
    float x, y, z, w;
} ComputeSIMD_vec4;

typedef struct ComputeSIMD_dvec2 {
    double x, y;
} ComputeSIMD_dvec2;

typedef struct ComputeSIMD_dvec3 {
    double x, y, z;
} ComputeSIMD_dvec3;

typedef struct ComputeSIMD_dvec4 {
    double x, y, z, w;
} ComputeSIMD_dvec4;

/**
 * 4x4 float matrix stored in column-major order (OpenGL/Vulkan standard).
 * m[0..3] = column 0, m[4..7] = column 1, m[8..11] = column 2, m[12..15] = column 3.
 */
typedef struct ComputeSIMD_mat4 {
    float m[16];
} ComputeSIMD_mat4;

typedef struct ComputeSIMD_quat {
    float x, y, z, w;
} ComputeSIMD_quat;

typedef struct ComputeSIMD_aabb {
    ComputeSIMD_vec3 min;
    ComputeSIMD_vec3 max;
} ComputeSIMD_aabb;

typedef struct ComputeSIMD_plane {
    float a, b, c, d; /* ax + by + cz + d = 0 */
} ComputeSIMD_plane;

typedef struct ComputeSIMD_frustum {
    ComputeSIMD_plane planes[6]; /* 0: Left, 1: Right, 2: Bottom, 3: Top, 4: Near, 5: Far */
} ComputeSIMD_frustum;

typedef struct ComputeSIMD_ray {
    ComputeSIMD_vec3 origin;
    ComputeSIMD_vec3 dir;
    ComputeSIMD_vec3 inv_dir;
    int32_t sign[3];
} ComputeSIMD_ray;

/* CPU Feature bit flags (Legacy/Basic) */
#define ComputeSIMD_CPU_FEATURE_SCALAR   (1U << 0)
#define ComputeSIMD_CPU_FEATURE_SSE42    (1U << 1)
#define ComputeSIMD_CPU_FEATURE_AVX      (1U << 2)
#define ComputeSIMD_CPU_FEATURE_AVX2     (1U << 3)
#define ComputeSIMD_CPU_FEATURE_FMA      (1U << 4)
#define ComputeSIMD_CPU_FEATURE_AVX512F  (1U << 5)
#define ComputeSIMD_CPU_FEATURE_NEON     (1U << 6)

/* Comprehensive CPU ISA Feature Info */
typedef struct ComputeSIMD_cpu_info {
    // x86-64 Base & Integer
    bool x86_cmov;
    bool x86_cmpxchg16b;
    bool x86_lahf;
    bool x86_syscall;
    bool x86_sysenter;
    bool x86_fsgsbase;
    bool x86_bmi1;
    bool x86_bmi2;
    bool x86_adx;
    bool x86_popcnt;
    bool x86_lzcnt;
    bool x86_movbe;

    // x86-64 SIMD / Vector
    bool x86_mmx;
    bool x86_3dnow;
    bool x86_sse;
    bool x86_sse2;
    bool x86_sse3;
    bool x86_ssse3;
    bool x86_sse41;
    bool x86_sse42;
    bool x86_avx;
    bool x86_avx2;
    bool x86_fma;
    bool x86_avx512f;
    bool x86_avx512cd;
    bool x86_avx512er;
    bool x86_avx512pf;
    bool x86_avx512bw;
    bool x86_avx512dq;
    bool x86_avx512vl;
    bool x86_avx512ifma;
    bool x86_avx512vbmi;
    bool x86_avx512vbmi2;
    bool x86_avx512vnni;
    bool x86_avx512bitalg;
    bool x86_avx512vpopcntdq;
    bool x86_avx512_4vnniw;
    bool x86_avx512_4fmaps;
    bool x86_avx512_bf16;
    bool x86_avx512_fp16;
    bool x86_amx_tile;
    bool x86_amx_int8;
    bool x86_amx_bf16;
    bool x86_amx_fp16;

    // x86-64 Crypto & Security
    bool x86_aes;
    bool x86_pclmulqdq;
    bool x86_sha;
    bool x86_rdrand;
    bool x86_rdseed;
    bool x86_cet;
    bool x86_sgx;
    bool x86_smep;
    bool x86_smap;
    bool x86_pku;
    bool x86_mpx;
    bool x86_tme;
    bool x86_gfni;
    bool x86_vaes;
    bool x86_vpclmulqdq;
    bool x86_vnni;
    bool x86_sev;
    bool x86_sev_es;
    bool x86_sev_snp;

    // ARM64 Base
    bool arm_v8;
    bool arm_v8_1a;
    bool arm_v8_2a;
    bool arm_v8_3a;
    bool arm_v8_4a;
    bool arm_v8_5a;
    bool arm_v8_6a;
    bool arm_v8_7a;
    bool arm_v8_8a;
    bool arm_v8_9a;
    bool arm_v9a;
    bool arm_v9_1a;
    bool arm_v9_2a;
    bool arm_v9_3a;
    bool arm_v9_4a;
    bool arm_v9_5a;
    bool arm_v9_6a;

    // ARM64 SIMD / Vector
    bool arm_neon;
    bool arm_sve;
    bool arm_sve2;
    bool arm_sve2_1;
    bool arm_sme;
    bool arm_sme2;
    bool arm_sme2_1;

    // ARM64 Math / Floating point
    bool arm_fp16;
    bool arm_fp16fml;
    bool arm_fp16_arith;
    bool arm_bf16;
    bool arm_dotprod;
    bool arm_i8mm;
    bool arm_fhm;
    bool arm_fcma;
    bool arm_jscvt;

    // ARM64 Crypto / Integer
    bool arm_crc32;
    bool arm_sha1;
    bool arm_sha2;
    bool arm_sha3;
    bool arm_aes;
    bool arm_pmull;
    bool arm_bitperm;
    bool arm_rdm;
    bool arm_matmul;

    // ARM64 Security / Architecture
    bool arm_pac;
    bool arm_bti;
    bool arm_mte;
    bool arm_ras;
    bool arm_trustzone;
    bool arm_rme;
    bool arm_cca;

    // ARM64 Virtualization
    bool arm_sel2;
    bool arm_vhe;
    bool arm_nested_virt;
    bool arm_stage2;

    // ARM64 Atomics / Memory
    bool arm_lse;
    bool arm_lse2;
    bool arm_rcpc;
    bool arm_rcpc2;
    bool arm_tme;
    bool arm_enhanced_barriers;
} ComputeSIMD_cpu_info;

/* ========================================================================= */
/*                          INITIALIZATION & SYSTEM                          */
/* ========================================================================= */

COMPUTESIMD_API void ComputeSIMD_init(void);
COMPUTESIMD_API uint32_t ComputeSIMD_get_cpu_features(void);
COMPUTESIMD_API void ComputeSIMD_get_cpu_info(ComputeSIMD_cpu_info* out_info);
COMPUTESIMD_API const char* ComputeSIMD_get_backend_name(void);
COMPUTESIMD_API const char* ComputeSIMD_get_version(void);

/* ========================================================================= */
/*                                VECTOR MATH                                */
/* ========================================================================= */

COMPUTESIMD_API float ComputeSIMD_vec3_dot(const ComputeSIMD_vec3* a, const ComputeSIMD_vec3* b);
COMPUTESIMD_API void ComputeSIMD_vec3_cross(const ComputeSIMD_vec3* a, const ComputeSIMD_vec3* b, ComputeSIMD_vec3* out);
COMPUTESIMD_API float ComputeSIMD_vec3_length(const ComputeSIMD_vec3* in);
COMPUTESIMD_API void ComputeSIMD_vec3_normalize(const ComputeSIMD_vec3* in, ComputeSIMD_vec3* out);

COMPUTESIMD_API float ComputeSIMD_vec4_dot(const ComputeSIMD_vec4* a, const ComputeSIMD_vec4* b);
COMPUTESIMD_API float ComputeSIMD_vec4_length(const ComputeSIMD_vec4* in);
COMPUTESIMD_API void ComputeSIMD_vec4_normalize(const ComputeSIMD_vec4* in, ComputeSIMD_vec4* out);

/* Batch Vector Operations */
COMPUTESIMD_API void ComputeSIMD_vec3_batch_add(const ComputeSIMD_vec3* a, const ComputeSIMD_vec3* b, ComputeSIMD_vec3* out, size_t count);
COMPUTESIMD_API void ComputeSIMD_vec3_batch_sub(const ComputeSIMD_vec3* a, const ComputeSIMD_vec3* b, ComputeSIMD_vec3* out, size_t count);
COMPUTESIMD_API void ComputeSIMD_vec3_batch_mul(const ComputeSIMD_vec3* a, const ComputeSIMD_vec3* b, ComputeSIMD_vec3* out, size_t count);
COMPUTESIMD_API void ComputeSIMD_vec3_batch_scale(const ComputeSIMD_vec3* in, float scalar, ComputeSIMD_vec3* out, size_t count);
COMPUTESIMD_API void ComputeSIMD_vec3_batch_lerp(const ComputeSIMD_vec3* a, const ComputeSIMD_vec3* b, float t, ComputeSIMD_vec3* out, size_t count);
COMPUTESIMD_API void ComputeSIMD_vec3_batch_dot(const ComputeSIMD_vec3* a, const ComputeSIMD_vec3* b, float* out_dots, size_t count);
COMPUTESIMD_API void ComputeSIMD_vec3_batch_normalize(const ComputeSIMD_vec3* in, ComputeSIMD_vec3* out, size_t count);

COMPUTESIMD_API void ComputeSIMD_vec4_batch_add(const ComputeSIMD_vec4* a, const ComputeSIMD_vec4* b, ComputeSIMD_vec4* out, size_t count);
COMPUTESIMD_API void ComputeSIMD_vec4_batch_scale(const ComputeSIMD_vec4* in, float scalar, ComputeSIMD_vec4* out, size_t count);
COMPUTESIMD_API void ComputeSIMD_vec4_batch_dot(const ComputeSIMD_vec4* a, const ComputeSIMD_vec4* b, float* out_dots, size_t count);

/* ========================================================================= */
/*                                MATRIX MATH                                */
/* ========================================================================= */

COMPUTESIMD_API void ComputeSIMD_mat4_identity(ComputeSIMD_mat4* out);
COMPUTESIMD_API void ComputeSIMD_mat4_mul(const ComputeSIMD_mat4* a, const ComputeSIMD_mat4* b, ComputeSIMD_mat4* out);
COMPUTESIMD_API void ComputeSIMD_mat4_transpose(const ComputeSIMD_mat4* in, ComputeSIMD_mat4* out);
COMPUTESIMD_API bool ComputeSIMD_mat4_inverse(const ComputeSIMD_mat4* in, ComputeSIMD_mat4* out);
COMPUTESIMD_API float ComputeSIMD_mat4_determinant(const ComputeSIMD_mat4* in);

COMPUTESIMD_API void ComputeSIMD_mat4_perspective(float fovY_rad, float aspect, float zNear, float zFar, ComputeSIMD_mat4* out);
COMPUTESIMD_API void ComputeSIMD_mat4_ortho(float left, float right, float bottom, float top, float zNear, float zFar, ComputeSIMD_mat4* out);
COMPUTESIMD_API void ComputeSIMD_mat4_look_at(const ComputeSIMD_vec3* eye, const ComputeSIMD_vec3* center, const ComputeSIMD_vec3* up, ComputeSIMD_mat4* out);

COMPUTESIMD_API void ComputeSIMD_mat4_transform_vec4(const ComputeSIMD_mat4* m, const ComputeSIMD_vec4* v, ComputeSIMD_vec4* out);
COMPUTESIMD_API void ComputeSIMD_mat4_transform_vec3_point(const ComputeSIMD_mat4* m, const ComputeSIMD_vec3* p, ComputeSIMD_vec3* out);
COMPUTESIMD_API void ComputeSIMD_mat4_transform_vec3_vector(const ComputeSIMD_mat4* m, const ComputeSIMD_vec3* v, ComputeSIMD_vec3* out);

COMPUTESIMD_API void ComputeSIMD_transform_vertices_mat4(const ComputeSIMD_vec3* in_vertices, ComputeSIMD_vec3* out_vertices, size_t count, const ComputeSIMD_mat4* m);

/* ========================================================================= */
/*                             QUATERNION MATH                               */
/* ========================================================================= */

COMPUTESIMD_API void ComputeSIMD_quat_identity(ComputeSIMD_quat* out);
COMPUTESIMD_API void ComputeSIMD_quat_mul(const ComputeSIMD_quat* q1, const ComputeSIMD_quat* q2, ComputeSIMD_quat* out);
COMPUTESIMD_API void ComputeSIMD_quat_slerp(const ComputeSIMD_quat* q1, const ComputeSIMD_quat* q2, float t, ComputeSIMD_quat* out);
COMPUTESIMD_API void ComputeSIMD_quat_to_mat4(const ComputeSIMD_quat* q, ComputeSIMD_mat4* out);
COMPUTESIMD_API void ComputeSIMD_quat_from_axis_angle(const ComputeSIMD_vec3* axis, float angle_rad, ComputeSIMD_quat* out);
COMPUTESIMD_API void ComputeSIMD_quat_rotate_vec3(const ComputeSIMD_quat* q, const ComputeSIMD_vec3* v, ComputeSIMD_vec3* out);

/* ========================================================================= */
/*                          SPATIAL & CULLING MATH                           */
/* ========================================================================= */

COMPUTESIMD_API void ComputeSIMD_frustum_from_mat4(const ComputeSIMD_mat4* view_proj, ComputeSIMD_frustum* out_frustum, bool normalize_planes);
COMPUTESIMD_API bool ComputeSIMD_frustum_cull_aabb(const ComputeSIMD_frustum* frustum, const ComputeSIMD_aabb* aabb);

/**
 * High-speed SIMD Frustum Culling for thousands of AABBs.
 * out_visibility_mask[i] = 1 if visible, 0 if culled.
 */
COMPUTESIMD_API size_t ComputeSIMD_frustum_cull_aabbs(const ComputeSIMD_frustum* frustum, const ComputeSIMD_aabb* aabbs, size_t count, uint8_t* out_visibility_mask);

COMPUTESIMD_API void ComputeSIMD_ray_init(ComputeSIMD_ray* ray, const ComputeSIMD_vec3* origin, const ComputeSIMD_vec3* dir);
COMPUTESIMD_API bool ComputeSIMD_ray_aabb_intersect(const ComputeSIMD_ray* ray, const ComputeSIMD_aabb* aabb, float* out_t_min, float* out_t_max);
COMPUTESIMD_API size_t ComputeSIMD_ray_aabb_intersect_batch(const ComputeSIMD_ray* ray, const ComputeSIMD_aabb* aabbs, size_t count, float* out_t_hits, uint8_t* out_hit_mask);

COMPUTESIMD_API bool ComputeSIMD_aabb_contains_point(const ComputeSIMD_aabb* box, const ComputeSIMD_vec3* point);
COMPUTESIMD_API bool ComputeSIMD_aabb_intersects_aabb(const ComputeSIMD_aabb* a, const ComputeSIMD_aabb* b);

/* ========================================================================= */
/*                     PROCEDURAL, NOISE & FAST TRIG                         */
/* ========================================================================= */

COMPUTESIMD_API float ComputeSIMD_noise_perlin_2d(float x, float y);
COMPUTESIMD_API float ComputeSIMD_noise_perlin_3d(float x, float y, float z);
COMPUTESIMD_API float ComputeSIMD_noise_simplex_2d(float x, float y);
COMPUTESIMD_API float ComputeSIMD_noise_simplex_3d(float x, float y, float z);

COMPUTESIMD_API void ComputeSIMD_noise_perlin_2d_batch(const float* xs, const float* ys, float* out_noise, size_t count);
COMPUTESIMD_API void ComputeSIMD_noise_perlin_3d_batch(const float* xs, const float* ys, const float* zs, float* out_noise, size_t count);

COMPUTESIMD_API uint64_t ComputeSIMD_coord_hash_3d(int32_t x, int32_t y, int32_t z, uint64_t seed);
COMPUTESIMD_API void ComputeSIMD_coord_hash_3d_batch(const int32_t* xs, const int32_t* ys, const int32_t* zs, uint64_t* out_hashes, size_t count, uint64_t seed);

COMPUTESIMD_API void ComputeSIMD_fast_sin_batch(const float* angles_rad, float* out_sin, size_t count);
COMPUTESIMD_API void ComputeSIMD_fast_cos_batch(const float* angles_rad, float* out_cos, size_t count);
COMPUTESIMD_API void ComputeSIMD_fast_sincos_batch(const float* angles_rad, float* out_sin, float* out_cos, size_t count);

/* ========================================================================= */
/*                   ADVANCED COMPUTE & SPATIAL CULLING                      */
/* ========================================================================= */

/* Converts 32-bit floats to 16-bit floats in bulk using F16C/NEON */
COMPUTESIMD_API void ComputeSIMD_float_to_half_batch(const float* in_f32, uint16_t* out_f16, size_t count);
COMPUTESIMD_API void ComputeSIMD_half_to_float_batch(const uint16_t* in_f16, float* out_f32, size_t count);

/* Non-temporal fast stream copy bypassing CPU cache (Write-combining for VRAM uploads) */
COMPUTESIMD_API void ComputeSIMD_stream_copy(void* dst, const void* src, size_t size_bytes);

/* 
 * 3D Grid Visibility / Face Culling
 * Given a 3D dense grid of opacities (1 byte per cell, >0 means solid),
 * evaluates the 6 neighbors of each solid cell. If a cell is completely surrounded
 * by other solid cells, it is marked as 0 (hidden) in the output grid.
 */
COMPUTESIMD_API void ComputeSIMD_grid_cull_3d(const uint8_t* in_grid, uint8_t* out_grid, size_t dim_x, size_t dim_y, size_t dim_z);

/* 
 * Software Depth Map Occlusion Culling
 * Culls AABBs against a 2D depth map (usually downsampled).
 * Returns the number of visible AABBs.
 */
COMPUTESIMD_API size_t ComputeSIMD_depth_cull_aabbs(const float* depth_buffer, int32_t width, int32_t height, 
                                           const ComputeSIMD_mat4* view_proj, const ComputeSIMD_aabb* aabbs, 
                                           size_t count, uint8_t* out_mask);

/* ========================================================================= */
/*                          END-GAME HORIZON APIs                            */
/* ========================================================================= */

/* 1. BVH / Octree Ray Traversal */
typedef struct ComputeSIMD_bvh_node {
    ComputeSIMD_aabb bounds;
    int32_t left_child;  /* -1 if leaf */
    int32_t right_child; /* -1 if leaf */
    int32_t prim_index;  /* Valid only if leaf */
} ComputeSIMD_bvh_node;
COMPUTESIMD_API size_t ComputeSIMD_bvh_ray_intersect_batch(const ComputeSIMD_bvh_node* nodes, size_t root_index, const ComputeSIMD_ray* rays, size_t ray_count, float* out_t, int32_t* out_prim);

/* 2. Software Rasterization (Triangles to Depth Buffer) */
COMPUTESIMD_API void ComputeSIMD_rasterize_triangles_depth(const ComputeSIMD_vec4* clip_verts, const uint32_t* indices, size_t tri_count, float* depth_buffer, int32_t width, int32_t height);

/* 3. Advanced Physics: GJK Convex Hull Collision */
COMPUTESIMD_API bool ComputeSIMD_gjk_intersect(const ComputeSIMD_vec3* hull_a, size_t count_a, const ComputeSIMD_vec3* hull_b, size_t count_b);

/* 4. Skeletal Animation (Linear Blend Skinning) */
typedef struct ComputeSIMD_ivec4 { int32_t x, y, z, w; } ComputeSIMD_ivec4;
COMPUTESIMD_API void ComputeSIMD_skin_vertices_batch(const ComputeSIMD_vec3* in_pos, const ComputeSIMD_vec3* in_norm, const ComputeSIMD_ivec4* bone_ids, const ComputeSIMD_vec4* bone_weights, const ComputeSIMD_mat4* bone_matrices, size_t count, ComputeSIMD_vec3* out_pos, ComputeSIMD_vec3* out_norm);

/* 5. Particle Kinematics (Euler Integration) */
COMPUTESIMD_API void ComputeSIMD_simulate_particles_batch(ComputeSIMD_vec3* pos, ComputeSIMD_vec3* vel, float* lifetime, size_t count, const ComputeSIMD_vec3* gravity, float dt);

/* 6. Audio DSP / Water Ocean Simulation (FFT) */
typedef struct ComputeSIMD_complex { float r, i; } ComputeSIMD_complex;
COMPUTESIMD_API void ComputeSIMD_fft_1d(ComputeSIMD_complex* data, size_t n, bool inverse);
COMPUTESIMD_API void ComputeSIMD_fft_2d(ComputeSIMD_complex* data, size_t width, size_t height, bool inverse);

/* 7. Texture Compression (BC1/DXT1 Block Compression) */
COMPUTESIMD_API void ComputeSIMD_compress_bc1_block(const uint8_t* rgba_4x4, uint8_t* out_8bytes);
COMPUTESIMD_API void ComputeSIMD_compress_bc1_image(const uint8_t* rgba, int32_t width, int32_t height, uint8_t* out_blocks);

/* ========================================================================= */
/*                          MEGA-EXPANSION APIs                              */
/* ========================================================================= */

/* 1. Procedural Generation & Noise */
COMPUTESIMD_API void ComputeSIMD_noise_cellular_3d_batch(const ComputeSIMD_vec3* positions, float* out_distances, size_t count);
COMPUTESIMD_API void ComputeSIMD_noise_fbm_3d_batch(const ComputeSIMD_vec3* positions, int octaves, float persistence, float lacunarity, float* out_noise, size_t count);

/* 2. Advanced Physics Narrow & Broadphase */
COMPUTESIMD_API size_t ComputeSIMD_frustum_cull_spheres(const ComputeSIMD_frustum* frustum, const ComputeSIMD_vec4* spheres_xyzr, size_t count, uint8_t* out_mask);
COMPUTESIMD_API void ComputeSIMD_aabb_sweep_batch(const ComputeSIMD_aabb* moving_box, const ComputeSIMD_vec3* velocity, const ComputeSIMD_aabb* static_boxes, size_t count, float* out_t_hits, ComputeSIMD_vec3* out_normals);
COMPUTESIMD_API void ComputeSIMD_sphere_vs_aabb_batch(const ComputeSIMD_vec4* spheres, const ComputeSIMD_aabb* boxes, size_t count, uint8_t* out_intersects);

/* 3. Spline and Camera Paths */
COMPUTESIMD_API void ComputeSIMD_spline_bezier_batch(const ComputeSIMD_vec3* p0, const ComputeSIMD_vec3* p1, const ComputeSIMD_vec3* p2, const ComputeSIMD_vec3* p3, const float* t, ComputeSIMD_vec3* out_pos, size_t count);
COMPUTESIMD_API void ComputeSIMD_spline_catmull_rom_batch(const ComputeSIMD_vec3* p0, const ComputeSIMD_vec3* p1, const ComputeSIMD_vec3* p2, const ComputeSIMD_vec3* p3, const float* t, ComputeSIMD_vec3* out_pos, size_t count);

/* 4. Color Space & Imaging */
COMPUTESIMD_API void ComputeSIMD_color_srgb_to_linear_batch(const ComputeSIMD_vec4* in_srgb, ComputeSIMD_vec4* out_linear, size_t count);
COMPUTESIMD_API void ComputeSIMD_color_linear_to_srgb_batch(const ComputeSIMD_vec4* in_linear, ComputeSIMD_vec4* out_srgb, size_t count);

/* 5. Scene Graph Transforms */
COMPUTESIMD_API void ComputeSIMD_calc_global_transforms_batch(const ComputeSIMD_mat4* local_matrices, const int32_t* parent_indices, ComputeSIMD_mat4* out_global_matrices, size_t count);

/* 6. Matrix & Camera Generators */
COMPUTESIMD_API void ComputeSIMD_mat4_perspective(float fov_y_rad, float aspect, float z_near, float z_far, ComputeSIMD_mat4* out_mat);
COMPUTESIMD_API void ComputeSIMD_mat4_ortho(float left, float right, float bottom, float top, float z_near, float z_far, ComputeSIMD_mat4* out_mat);
COMPUTESIMD_API void ComputeSIMD_mat4_lookat(const ComputeSIMD_vec3* eye, const ComputeSIMD_vec3* center, const ComputeSIMD_vec3* up, ComputeSIMD_mat4* out_mat);

/* Quaternion Extras */
COMPUTESIMD_API void ComputeSIMD_quat_from_euler(float pitch, float yaw, float roll, ComputeSIMD_quat* out_quat);

/* 7. Grid Topology Muscles (Greedy Meshing for Voxel/Data Grids) */
typedef struct ComputeSIMD_quad {
    int32_t x, y, z;
    int32_t w, h;     /* Width and Height of the merged quad */
    uint32_t id;      /* The identifier/value of the merged region */
} ComputeSIMD_quad;

/* 
 * Extracts merged rectangles (Greedy Meshing) for a 3D numerical grid.
 * axis: 0 for X, 1 for Y, 2 for Z.
 * dir: 1 for positive facing, -1 for negative facing.
 */
COMPUTESIMD_API void ComputeSIMD_grid_extract_faces_greedy(const uint32_t* grid, int32_t size_x, int32_t size_y, int32_t size_z, int axis, int dir, ComputeSIMD_quad* out_quads, size_t* out_count);

/* ========================================================================= */
/*                   AiO EXPANSION: THE GOD-TIER ENGINES                     */
/* ========================================================================= */

/* 1. 3D A-Star Pathfinding (Grid Based) */
typedef struct ComputeSIMD_ivec3 { int32_t x, y, z; } ComputeSIMD_ivec3;
/* Returns number of nodes in path. Returns 0 if no path. */
COMPUTESIMD_API size_t ComputeSIMD_pathfind_astar_3d(const uint8_t* grid_solids, int32_t sx, int32_t sy, int32_t sz, ComputeSIMD_ivec3 start, ComputeSIMD_ivec3 end, ComputeSIMD_ivec3* out_path, size_t max_path_len);

/* 2. Fluid Dynamics (Eulerian Grid - Stable Fluids) */
/* Solves incompressible fluid simulation step for a cubic grid of 'size' */
COMPUTESIMD_API void ComputeSIMD_simulate_fluid_grid_3d(float* density, ComputeSIMD_vec3* velocity, int32_t size, float dt, float diffusion, float viscosity, int iterations);

/* 3. Rigid Body Physics (Sequential Impulse Constraint Solver) */
typedef struct ComputeSIMD_rigid_body {
    ComputeSIMD_vec3 pos, vel;
    float inv_mass;
} ComputeSIMD_rigid_body;

typedef struct ComputeSIMD_distance_constraint {
    int32_t body_a, body_b;
    float target_distance;
    float stiffness;
} ComputeSIMD_distance_constraint;
COMPUTESIMD_API void ComputeSIMD_solve_constraints_distance(ComputeSIMD_rigid_body* bodies, const ComputeSIMD_distance_constraint* constraints, size_t constraint_count, float dt, int iterations);

/* 4. Software Path Tracing (Monte Carlo Global Illumination) */
typedef struct ComputeSIMD_material {
    ComputeSIMD_vec3 albedo;
    ComputeSIMD_vec3 emission;
} ComputeSIMD_material;
COMPUTESIMD_API void ComputeSIMD_pathtrace_bvh_batch(const ComputeSIMD_bvh_node* nodes, size_t root_index, const ComputeSIMD_material* materials, const ComputeSIMD_ray* camera_rays, size_t ray_count, int max_bounces, uint32_t seed, ComputeSIMD_vec3* out_colors);

/* ========================================================================= */
/*                   AiO DESSERTS: THE ÜBER HORIZON                          */
/* ========================================================================= */

/* 1. Über Graphics & Math: Microfacet PBR & Spherical Harmonics */
COMPUTESIMD_API ComputeSIMD_vec3 ComputeSIMD_brdf_cook_torrance(ComputeSIMD_vec3 light_dir, ComputeSIMD_vec3 view_dir, ComputeSIMD_vec3 normal, ComputeSIMD_vec3 albedo, float roughness, float metallic);
COMPUTESIMD_API ComputeSIMD_vec3 ComputeSIMD_spherical_harmonics_eval(const ComputeSIMD_vec3* sh_coeffs_9, ComputeSIMD_vec3 normal);

/* 2. Über CPU RT: Spatial Bilateral Denoising Filter */
COMPUTESIMD_API void ComputeSIMD_denoise_spatial_bilateral(const ComputeSIMD_vec3* in_color, const ComputeSIMD_vec3* normals, const float* depth, int32_t width, int32_t height, ComputeSIMD_vec3* out_color);

/* 3. Über Logic: Behavior Tree Evaluator */
typedef enum { ComputeSIMD_BT_SUCCESS, ComputeSIMD_BT_FAILURE, ComputeSIMD_BT_RUNNING } ComputeSIMD_bt_status;
typedef struct ComputeSIMD_bt_node {
    int type; /* 0=Selector, 1=Sequence, 2=Action */
    int child_start;
    int child_count;
    int (*action_func)(void* user_data);
} ComputeSIMD_bt_node;
COMPUTESIMD_API ComputeSIMD_bt_status ComputeSIMD_behavior_tree_tick(const ComputeSIMD_bt_node* nodes, int current_node, void* user_data);

/* 4. Über AI: Neural Network (MLP) Forward Pass with ReLU */
COMPUTESIMD_API void ComputeSIMD_nn_mlp_forward(const float* input, const float* weights, const float* biases, float* output, int in_dim, int out_dim, bool use_relu);

/* ========================================================================= */
/*           HARDWARE WHISPERER: BRANCHLESS & TEMPORAL CAPSULES              */
/* ========================================================================= */

/* Compiler-level Branch Predictor Hinters */
#if defined(__GNUC__) || defined(__clang__)
    #define ComputeSIMD_LIKELY(x)   __builtin_expect(!!(x), 1)
    #define ComputeSIMD_UNLIKELY(x) __builtin_expect(!!(x), 0)
#else
    #define ComputeSIMD_LIKELY(x)   (x)
    #define ComputeSIMD_UNLIKELY(x) (x)
#endif

/* Branchless Programming Utilities (Zero Pipeline Stalls) */
static inline int32_t ComputeSIMD_branchless_select(int32_t cond, int32_t a, int32_t b) {
    int32_t c = -(!(!cond)); /* 0xFFFFFFFF if true, 0x00000000 if false */
    return (a & c) | (b & ~c);
}

static inline float ComputeSIMD_branchless_fsel(float cond, float a, float b) {
    return (cond >= 0.0f) ? a : b; /* Compiles to modern fsel / cmov without branches */
}

/* Chronological Hint Capsule (Temporal Coherence & State Accumulator) */
typedef struct ComputeSIMD_temporal_capsule {
    float probability;     /* Exponential Moving Average of historical success (0.0 to 1.0) */
    uint32_t sample_count; /* Number of historical updates */
    int32_t last_hit_id;   /* Warm-starting spatial ID (e.g. last Raycast hit node) */
} ComputeSIMD_temporal_capsule;

COMPUTESIMD_API void ComputeSIMD_capsule_init(ComputeSIMD_temporal_capsule* cap);
COMPUTESIMD_API bool ComputeSIMD_capsule_predict(const ComputeSIMD_temporal_capsule* cap);
COMPUTESIMD_API void ComputeSIMD_capsule_update(ComputeSIMD_temporal_capsule* cap, bool actual_result, int32_t hit_id);

/* Pure Muscle AI: Markov Chain & Fuzzy Logic Matrix Evaluator */
COMPUTESIMD_API void ComputeSIMD_markov_fuzzy_think(const float* state_vector, const float* transition_matrix, float* out_next_state, int states);

/* ========================================================================= */
/*       ÜBER ADAPTIVE DISPATCHER (VOLATILITY-BASED WORKLOAD ROUTING)        */
/* ========================================================================= */

typedef struct ComputeSIMD_adaptive_dispatcher {
    float entropy_score;        /* 0.0 (Absolute Order) to 1.0 (Absolute Chaos) */
    float volatility_threshold; /* The limit where Predictor fails and Muscle takes over */
    float learning_rate;        /* EMA Alpha: How fast it adapts to sudden chaos */
} ComputeSIMD_adaptive_dispatcher;

COMPUTESIMD_API void ComputeSIMD_adaptive_init(ComputeSIMD_adaptive_dispatcher* disp, float threshold, float learning_rate);

/* Feed the engine: Did the entity change its state/target this frame? */
COMPUTESIMD_API void ComputeSIMD_adaptive_feed(ComputeSIMD_adaptive_dispatcher* disp, bool state_changed);

/* 
 * Returns 0: Route to Predictor/Cached Path (Low Entropy, Stable)
 * Returns 1: Route to Pure SIMD/Muscle Path (High Entropy, Chaotic)
 */
COMPUTESIMD_API int32_t ComputeSIMD_adaptive_route(const ComputeSIMD_adaptive_dispatcher* disp);

/* ========================================================================= */
/*      TiNi ALLOY: THE HYDRAULIC PRESS (EXTREME HARDWARE AGGRESSION)        */
/* ========================================================================= */

/* 1. Aggressive Cache Forcing & Highway Control */
COMPUTESIMD_API void ComputeSIMD_prefetch_l1(const void* ptr);  /* Spor Araba: Acil kullanım, L1'e kadar getir */
COMPUTESIMD_API void ComputeSIMD_prefetch_l2(const void* ptr);  /* Otobüs: L2'de beklet, L1'i tıkama */
COMPUTESIMD_API void ComputeSIMD_prefetch_l3(const void* ptr);  /* Tır Parkı: Sadece L3'e al */
COMPUTESIMD_API void ComputeSIMD_prefetch_nta(const void* ptr); /* Kullan-At (Non-Temporal): Cache'i hiç kirletme */

/* RAM'e Doğrudan Tır Göndermek (Bypass L1/L2/L3) */
COMPUTESIMD_API void ComputeSIMD_stream_write_batch(float* dst, const float* src, int count);

/* 2. Black Magic Math: Quake III Fast Inverse Square Root (0x5f3759df) */
/* Bypasses FPU division latency using IEEE-754 bit-shifting trickery */
COMPUTESIMD_API float ComputeSIMD_fast_inv_sqrt(float number);
COMPUTESIMD_API void ComputeSIMD_fast_inv_sqrt_batch(const float* in, float* out, int count); /* SIMD Accelerated */

/* 3. TiNi Shape-Memory Arena */
/* Violently snaps memory back together (Swap-and-Pop) when entities die, 
   ensuring 0% fragmentation for SIMD ingestion. */
typedef struct ComputeSIMD_tini_arena {
    void* data;
    size_t element_size;
    size_t active_count;
    size_t capacity;
} ComputeSIMD_tini_arena;

COMPUTESIMD_API void ComputeSIMD_tini_init(ComputeSIMD_tini_arena* arena, size_t element_size, size_t capacity);
COMPUTESIMD_API void ComputeSIMD_tini_destroy(ComputeSIMD_tini_arena* arena);
/* Returns a pointer to the new element */
COMPUTESIMD_API void* ComputeSIMD_tini_add(ComputeSIMD_tini_arena* arena);
/* Heals the array by swapping the last element into the deleted slot */
COMPUTESIMD_API void ComputeSIMD_tini_heal_remove(ComputeSIMD_tini_arena* arena, size_t index);

/* ========================================================================= */
/*      EXECUTION PORT BALANCER (HETEROGENEOUS FPU/ALU ROUTING AI)           */
/* ========================================================================= */

/* Fixed-Point Type for ALU (Integer) Math (16.16 format) */
typedef int32_t ComputeSIMD_fixed32_t;

/* Convert between FPU (float) and ALU (fixed32) with bounds clamping to prevent UB overflow */
static inline ComputeSIMD_fixed32_t ComputeSIMD_float_to_fixed_clamped(float f) {
    if (f > 32767.0f) f = 32767.0f;
    else if (f < -32767.0f) f = -32767.0f;
    return (ComputeSIMD_fixed32_t)(f * 65536.0f);
}
#define ComputeSIMD_FLOAT_TO_FIXED(f) ComputeSIMD_float_to_fixed_clamped(f)
#define ComputeSIMD_FIXED_TO_FLOAT(x) ((float)(x) / 65536.0f)

typedef struct ComputeSIMD_hetero_dispatcher {
    float fpu_pressure;       /* 0.0 (FPU Idle) to 1.0 (FPU Choking) */
    float pressure_threshold; /* e.g. 0.7. If above, route to ALU */
} ComputeSIMD_hetero_dispatcher;

COMPUTESIMD_API void ComputeSIMD_hetero_init(ComputeSIMD_hetero_dispatcher* disp, float threshold);
COMPUTESIMD_API void ComputeSIMD_hetero_feed_pressure(ComputeSIMD_hetero_dispatcher* disp, float current_fpu_load);

/* Returns 0: Route to FPU (Float Math). Returns 1: Route to ALU (Integer Fixed-Point Math) */
COMPUTESIMD_API int32_t ComputeSIMD_hetero_route(const ComputeSIMD_hetero_dispatcher* disp);

/* Alternative ALU (Integer) Physics Resolver to bypass FPU */
COMPUTESIMD_API void ComputeSIMD_physics_resolve_alu_batch(const ComputeSIMD_fixed32_t* pos, const ComputeSIMD_fixed32_t* vel, ComputeSIMD_fixed32_t* out_pos, int count);

/* ========================================================================= */
/*      THREAD DIRECTOR & TBB (P-CORE / E-CORE TASK ARENAS)                  */
/* ========================================================================= */

typedef enum ComputeSIMD_core_type {
    ComputeSIMD_CORE_PERFORMANCE = 0, /* P-Cores: SIMD, AI, Path Tracing, Heavy Physics */
    ComputeSIMD_CORE_EFFICIENT = 1    /* E-Cores: Voxel Meshing, I/O, Background Streaming */
} ComputeSIMD_core_type;

/* Initialize the TBB Engine and configure Thread Director hints */
COMPUTESIMD_API void ComputeSIMD_tbb_init();

/* Executes the ALU Physics batch using TBB Multi-threading mapped to P/E Cores */
COMPUTESIMD_API void ComputeSIMD_physics_resolve_alu_tbb(const ComputeSIMD_fixed32_t* pos, const ComputeSIMD_fixed32_t* vel, ComputeSIMD_fixed32_t* out_pos, int count, ComputeSIMD_core_type core_preference);

/* Executes the Fast Inverse Sqrt using TBB Multi-threading */
COMPUTESIMD_API void ComputeSIMD_fast_inv_sqrt_tbb(const float* in, float* out, int count, ComputeSIMD_core_type core_preference);

/* ========================================================================= */
/*      HARDWARE TELEMETRY DIRECTOR (IPC & CACHE SATURATION ROUTING)         */
/* ========================================================================= */

typedef struct ComputeSIMD_telemetry_snapshot {
    float current_ipc;            /* Instructions Per Cycle (e.g. 0.5 to 4.0+) */
    float l3_cache_saturation;    /* 0.0 to 1.0 (How full the LLC is) */
    float memory_bandwidth_usage; /* 0.0 to 1.0 (Bus saturation) */
} ComputeSIMD_telemetry_snapshot;

typedef enum ComputeSIMD_optimal_route {
    ComputeSIMD_ROUTE_NORMAL,        /* Highway is clear, use standard caches (L1/L2) */
    ComputeSIMD_ROUTE_NTA_STREAMING, /* L3 is choking! Bypass caches, use Non-Temporal Trucks */
    ComputeSIMD_ROUTE_E_CORE_OFFLOAD,/* Bandwidth is maxed, offload to E-Cores (Separate L2) */
    ComputeSIMD_ROUTE_BRUTE_FORCE    /* IPC is crashing (Branch stall)! Switch to branchless SIMD */
} ComputeSIMD_optimal_route;

/* Evaluates real-time PMU (Performance Monitoring Unit) stats and dictates engine routing */
COMPUTESIMD_API ComputeSIMD_optimal_route ComputeSIMD_telemetry_evaluate_route(const ComputeSIMD_telemetry_snapshot* stats);

/* ========================================================================= */
/*      ZERO-COPY I/O & VIRTUAL FILE MAPPING (VFS)                           */
/* ========================================================================= */

typedef struct ComputeSIMD_mmap_handle {
    void* data;             /* The zero-copy pointer directly mapped to the file's disk sectors */
    size_t size;            /* Exact size of the file in bytes */
    void* os_internal_fd;   /* OS-specific file descriptor/handle */
    void* os_internal_map;  /* OS-specific mapping object */
} ComputeSIMD_mmap_handle;

/* Maps any generic file directly into Virtual Memory (Zero-Copy OS bypass) */
COMPUTESIMD_API bool ComputeSIMD_mmap_file_open(const char* filepath, ComputeSIMD_mmap_handle* out_handle);
COMPUTESIMD_API void ComputeSIMD_mmap_file_close(ComputeSIMD_mmap_handle* handle);

/* ========================================================================= */
/*      QUANTUM-LEVEL MULTI-THREADING (FALSE SHARING PREVENTION)             */
/* ========================================================================= */

#define ComputeSIMD_CACHE_LINE_SIZE 64 /* Standard L1 Cache Line size on x86/ARM */

#if defined(_MSC_VER)
    #define ComputeSIMD_ALIGN_64 __declspec(align(64))
#else
    #define ComputeSIMD_ALIGN_64 __attribute__((aligned(64)))
#endif

/* Allocates purely aligned memory to prevent threads from destroying each other's Cache Lines */
COMPUTESIMD_API void* ComputeSIMD_aligned_malloc(size_t size, size_t alignment);
COMPUTESIMD_API void ComputeSIMD_aligned_free(void* ptr);

/* A generic, cache-line isolated accumulator for multi-threaded counters without False Sharing */
typedef struct ComputeSIMD_ALIGN_64 ComputeSIMD_isolated_counter {
    int64_t value;
    uint8_t padding[ComputeSIMD_CACHE_LINE_SIZE - sizeof(int64_t)]; /* Force struct to take exactly one entire Cache Line */
} ComputeSIMD_isolated_counter;

/* ========================================================================= */
/*      BEPU-STYLE ARCHITECTURE (ROSS NORDBY LEVEL OPTIMIZATIONS)            */
/* ========================================================================= */

/* 1. AoSoA (Array of Structures of Arrays) 8-Wide AVX Bundles */
/* Memory is packed EXACTLY to match 256-bit AVX lanes for zero-overhead loading */
typedef struct ComputeSIMD_ALIGN_64 ComputeSIMD_aosoa_bundle8 {
    float x[8];
    float y[8];
    float z[8];
    float inv_mass[8];
    int32_t active_mask[8]; /* SIMD execution mask */
} ComputeSIMD_aosoa_bundle8;

COMPUTESIMD_API void ComputeSIMD_physics_step_aosoa_avx(ComputeSIMD_aosoa_bundle8* pos, const ComputeSIMD_aosoa_bundle8* vel);

/* 2. Constraint Islands & Sleeping (Bypassing SIMD entirely for static objects) */
typedef struct ComputeSIMD_physics_island {
    uint32_t* bundle_indices;
    size_t count;
    bool is_awake;
    float cumulative_kinetic_energy;
} ComputeSIMD_physics_island;

COMPUTESIMD_API void ComputeSIMD_island_evaluate_sleep(ComputeSIMD_physics_island* island, float sleep_threshold_energy);
COMPUTESIMD_API void ComputeSIMD_island_wake_up(ComputeSIMD_physics_island* island);

/* 3. Incremental BVH Refit (Bottom-Up Tree Stretching without Rebuilding) */
/* Requires the user's BVH nodes to have 'int32_t parent_index' configured. */
typedef struct ComputeSIMD_bvh_node_ext {
    ComputeSIMD_aabb bounds;
    int32_t left_child;
    int32_t right_child;
    int32_t parent_index; /* The critical link for Bottom-Up Refit */
    bool is_leaf;
} ComputeSIMD_bvh_node_ext;

COMPUTESIMD_API void ComputeSIMD_bvh_refit_bottom_up(ComputeSIMD_bvh_node_ext* nodes, int32_t leaf_index, const ComputeSIMD_aabb* new_bounds);

/* ========================================================================= */
/*      TEARDOWN-STYLE ARCHITECTURE (VOXEL FRACTURING & SVDAG)               */
/* ========================================================================= */

/* 1. Voxel Fracturing (Dynamic Grid Splitting via Connected Components) */
typedef struct ComputeSIMD_fracture_context {
    uint8_t* voxel_grid;     /* 3D Array of voxel states (0 = air, >0 = solid) */
    int32_t size_x, size_y, size_z;
    uint32_t* visited_mask;  /* Working memory for Flood Fill */
} ComputeSIMD_fracture_context;

/* Scans the grid after destruction. Returns the number of disconnected sub-grids found. */
COMPUTESIMD_API int32_t ComputeSIMD_voxel_evaluate_fracture(ComputeSIMD_fracture_context* ctx);

/* 2. Sparse Voxel Directed Acyclic Graph (SVDAG) Compression */
/* Instead of 3D Arrays, we compress identical voxel chunks into shared nodes */
typedef uint32_t ComputeSIMD_svdag_node; /* 32-bit Node: Top 8 bits = Child Mask, Bottom 24 bits = Child Pointer Index */

typedef struct ComputeSIMD_svdag_tree {
    ComputeSIMD_svdag_node* nodes;
    size_t node_count;
} ComputeSIMD_svdag_tree;

/* Raycasts directly against the heavily compressed SVDAG for instant Path Tracing */
COMPUTESIMD_API bool ComputeSIMD_svdag_raycast(const ComputeSIMD_svdag_tree* tree, const float* ray_origin, const float* ray_dir, float* out_t);

/* ========================================================================= */
/*      PROJECTED GAUSS-SEIDEL (PGS) RIGID BODY SOLVER                       */
/* ========================================================================= */

/**
 * @struct ComputeSIMD_pgs_body
 * @brief Projected Gauss-Seidel (PGS) Rigid Body State.
 * @details Holds the 6-DOF physical state of an entity. 64-byte aligned to prevent False Sharing across CPU cores.
 */
typedef struct ComputeSIMD_ALIGN_64 ComputeSIMD_pgs_body {
    float pos[3];
    float quat[4];
    float lin_vel[3];
    float ang_vel[3];
    float inv_mass;
    float inv_inertia_tensor[9]; // 3x3 Inverse Inertia Matrix
} ComputeSIMD_pgs_body;

/**
 * @struct ComputeSIMD_pgs_constraint
 * @brief Jacobian Constraint Row for the PGS Solver.
 * @details Resolves physical collisions, friction, and joint limits between two rigid bodies using Warm-Starting and Baumgarte Stabilization.
 */
typedef struct ComputeSIMD_pgs_constraint {
    int32_t body_a_idx;
    int32_t body_b_idx;
    
    // Jacobian rows for linear and angular
    float J_va[3], J_wa[3];
    float J_vb[3], J_wb[3];
    
    float bias;               // Penetration recovery (Baumgarte stabilization)
    float effective_mass;     // Cached effective mass (1.0 / (J * M^-1 * J^T))
    float accumulated_impulse; // Warm-starting accumulator
    
    float lower_limit;        // For clamping (e.g., 0 for contacts)
    float upper_limit;        // Infinity for contacts, friction limits for friction
} ComputeSIMD_pgs_constraint;

/* Executes one iteration of the PGS solver over all constraints */
COMPUTESIMD_API void ComputeSIMD_pgs_solve_iteration(ComputeSIMD_pgs_body* bodies, ComputeSIMD_pgs_constraint* constraints, int32_t constraint_count);

/* ========================================================================= */
/*      THE FINAL 4 BOSS MODULES (PROCEDURAL, SKELETAL, I/O, AUDIO)          */
/* ========================================================================= */

/* 1. Procedural Universe Generation (Simplex Noise for Voxel Terrain) */
/* Generates 3D Simplex/Perlin noise using AVX to calculate 8 coordinates at once */
COMPUTESIMD_API void ComputeSIMD_noise_simplex3d_batch(const float* x, const float* y, const float* z, float* out_noise, int32_t count, int32_t seed);

/* 2. Skeletal Animations (Dual Quaternions for Gimbal-Lock-Free Skinning) */
typedef struct ComputeSIMD_ALIGN_64 ComputeSIMD_dual_quat {
    ComputeSIMD_quat real; /* Rotation */
    ComputeSIMD_quat dual; /* Translation */
} ComputeSIMD_dual_quat;

/**
 * @brief Blends two dual quaternions for Gimbal-Lock-Free Skeletal Skinning.
 * @param dq1 The first dual quaternion (Bone A).
 * @param dq2 The second dual quaternion (Bone B).
 * @param blend_factor The interpolation weight (0.0 to 1.0).
 * @param out_dq The resulting interpolated dual quaternion.
 * @param count The number of vertices to process in parallel.
 */
COMPUTESIMD_API void ComputeSIMD_skeleton_blend_dual_quat_batch(const ComputeSIMD_dual_quat* dq1, const ComputeSIMD_dual_quat* dq2, float blend_factor, ComputeSIMD_dual_quat* out_dq, int32_t count);

/* 3. Ultra-Fast Hashing & Compression (LZ4/Murmur3 style Data Pipeline) */
/* Hashing for Procedural Seeds and Voxel Chunk ID lookups */
COMPUTESIMD_API uint32_t ComputeSIMD_fast_hash32(const void* data, size_t length, uint32_t seed);
/**
 * @brief Zero-Copy LZ-style decompression.
 * @details Decompresses data directly from memory-mapped files (SPV/JAR) straight into OpenGL/Vulkan VRAM or CPU RAM.
 * @param compressed_data Pointer to the compressed stream.
 * @param compressed_size Size of the compressed stream.
 * @param out_buffer Destination buffer.
 * @param max_out_size Maximum allowed output size to prevent overflows.
 * @return The uncompressed size in bytes.
 */
COMPUTESIMD_API size_t ComputeSIMD_fast_lz_decompress(const uint8_t* compressed_data, size_t compressed_size, uint8_t* out_buffer, size_t max_out_size);

/* 4. Spatial Audio DSP (3D HRTF, Doppler Shift, Distance Attenuation) */
typedef struct ComputeSIMD_audio_source {
    float pos[3];
    float vel[3];
    float base_pitch;
    float volume_multiplier;
} ComputeSIMD_audio_source;

typedef struct ComputeSIMD_audio_listener {
    float pos[3];
    float vel[3];
    float forward[3];
    float up[3];
} ComputeSIMD_audio_listener;

/* Processes raw PCM audio samples into 3D space with Doppler and Volume Attenuation */
COMPUTESIMD_API void ComputeSIMD_audio_process_spatial_batch(
    const float* in_pcm_samples, float* out_left_channel, float* out_right_channel, int32_t sample_count,
    const ComputeSIMD_audio_source* source, const ComputeSIMD_audio_listener* listener, float speed_of_sound);

/* ========================================================================= */
/*      HARDWARE ENTROPY & ULTRA-FAST RNG (RDRAND, RDSEED, ARM RNDR)         */
/* ========================================================================= */

/* Reads True Quantum/Thermal Entropy directly from Silicon (x86 RDSEED / ARM RNDRRS) */
COMPUTESIMD_API bool ComputeSIMD_hw_rdseed64(uint64_t* out_seed);

/* Reads hardware cryptographic pseudo-random number (x86 RDRAND / ARM RNDR) */
COMPUTESIMD_API bool ComputeSIMD_hw_rdrand64(uint64_t* out_val);

/* Fills an arbitrary buffer with raw hardware entropy */
COMPUTESIMD_API void ComputeSIMD_rng_fill_hardware(void* buffer, size_t size_bytes);

/* Ultra-Fast PRNG (Xoshiro128++) state for high-speed simulation */
typedef struct ComputeSIMD_xoshiro128_state {
    uint32_t s[4];
} ComputeSIMD_xoshiro128_state;

/* Initializes the fast PRNG state using a True Hardware Seed */
COMPUTESIMD_API void ComputeSIMD_rng_init(ComputeSIMD_xoshiro128_state* state, uint64_t hw_seed);

/* Generates a batch of high-quality random floats (0.0 to 1.0) using SIMD/Vectorization */
COMPUTESIMD_API void ComputeSIMD_rng_next_float_batch(ComputeSIMD_xoshiro128_state* state, float* out_randoms, int32_t count);

/* 64-bit High-Throughput PRNG (Xoshiro256** - 2^256-1 period) */
typedef struct ComputeSIMD_xoshiro256_state {
    uint64_t s[4];
} ComputeSIMD_xoshiro256_state;

COMPUTESIMD_API void ComputeSIMD_rng256_init(ComputeSIMD_xoshiro256_state* state, uint64_t hw_seed);
COMPUTESIMD_API uint64_t ComputeSIMD_rng256_next_u64(ComputeSIMD_xoshiro256_state* state);
COMPUTESIMD_API void ComputeSIMD_rng256_next_float_batch(ComputeSIMD_xoshiro256_state* state, float* out_randoms, size_t count);

/* ========================================================================= */
/*      HARDWARE CRYPTOGRAPHY (AES-NI, ARMV8 CRYPTO, SHA-NI)                 */
/* ========================================================================= */

/* Hardware Accelerated AES-128 in Counter (CTR) Mode (Symmetric Encrypt/Decrypt) */
COMPUTESIMD_API void ComputeSIMD_aes128_ctr_crypt(const uint8_t key[16], const uint8_t iv[16], const uint8_t* in, uint8_t* out, size_t length);

/* Hardware Accelerated AES-256 in Counter (CTR) Mode (Symmetric Encrypt/Decrypt) */
COMPUTESIMD_API void ComputeSIMD_aes256_ctr_crypt(const uint8_t key[32], const uint8_t iv[16], const uint8_t* in, uint8_t* out, size_t length);

/* Hardware Accelerated SHA-256 Digest (Intel SHA-NI / ARMv8 SHA-256 / Fast Fallback) */
COMPUTESIMD_API void ComputeSIMD_sha256(const uint8_t* data, size_t length, uint8_t out_hash[32]);

/* ========================================================================= */
/*      HARDWARE MATH & CACHE BYPASS (x86 AVX & ARM NEON PARITY)             */
/* ========================================================================= */

/* Fast Inverse Square Root (Quake 3 style but directly in Silicon) */
/* Calculates 1.0f / sqrt(x) across a massive batch of floats simultaneously */
COMPUTESIMD_API void ComputeSIMD_math_rsqrt_batch(const float* in_values, float* out_values, int32_t count);
/* Streams data directly into RAM, entirely bypassing the L1/L2/L3 Caches */
/* Used for dumping massive Voxel chunks or Telemetry data without cache pollution */
COMPUTESIMD_API void ComputeSIMD_stream_write_batch(float* dst_ram, const float* src_data, int32_t count);


/* ========================================================================= */
/*      ALU PRECISION CASCADE (DYNAMIC MULTIPLEXING & FALLBACK)              */
/* ========================================================================= */

/* Reads PMU saturation. If FP64 is full, cascades 64-bit math to 2x 32-bit or 4x 16-bit ALUs */
COMPUTESIMD_API void ComputeSIMD_precision_cascade_add_f64_batch(const double* a, const double* b, double* out_result, int32_t count, float fp64_saturation_level);

/* ========================================================================= */
/*      STATIC TINY-ML MICRO-INFERENCE ENGINE (ZERO-DEPENDENCY FALLBACK)     */
/* ========================================================================= */

typedef struct ComputeSIMD_static_ai_model {
    float hidden_weights[8][3];  /* 3 inputs -> 8 hidden neurons */
    float hidden_biases[8];
    float output_weights[8];     /* 8 hidden -> 1 predicted saturation */
    float output_bias;
    float calibration_scale;
} ComputeSIMD_static_ai_model;

COMPUTESIMD_API void ComputeSIMD_static_ai_init_default(ComputeSIMD_static_ai_model* model);
COMPUTESIMD_API float ComputeSIMD_static_ai_predict(const ComputeSIMD_static_ai_model* model, float fpu_load, float l3_miss_rate, float action_intensity);

/* ========================================================================= */
/*      HARDWARE TELEMETRY & REAL-TIME LATENCY SAMPLER                       */
/* ========================================================================= */

typedef struct ComputeSIMD_telemetry_tracker {
    uint64_t last_tick_timestamp_ns;
    float avg_tick_duration_ms;
    float tick_duration_variance;
    float estimated_fpu_stress;
    uint32_t total_ticks_sampled;
} ComputeSIMD_telemetry_tracker;

COMPUTESIMD_API void ComputeSIMD_telemetry_init(ComputeSIMD_telemetry_tracker* tracker);
COMPUTESIMD_API void ComputeSIMD_telemetry_record_tick(ComputeSIMD_telemetry_tracker* tracker, float frame_delta_seconds, int32_t entity_count);
COMPUTESIMD_API float ComputeSIMD_telemetry_get_fpu_stress(const ComputeSIMD_telemetry_tracker* tracker);

/* ========================================================================= */
/*      JINGZERO HIGH-LEVEL ENGINE LIFECYCLE                                 */
/* ========================================================================= */

/**
 * @brief Wakes up the entire C++ Autonomous Engine.
 * @details Internally handles OpenVINO NPU dynamic generation, Intel TBB Task Arenas, and Zero-Copy OS Allocators.
 * @return true if the hardware backend (NPU/TBB) initialized successfully.
 */
COMPUTESIMD_API bool ComputeSIMD_engine_startup(void);

/**
 * @brief Shuts down the engine safely.
 * @details Frees NPU models, shuts down TBB Arenas, and releases all system memory.
 */
COMPUTESIMD_API void ComputeSIMD_engine_shutdown(void);

/**
 * @brief Submits a massive batch of Java Entities or Voxels to the engine for asynchronous processing.
 * @details The C++ backend autonomously reads PMU telemetry, queries the NPU for bottleneck predictions, and routes the data via TBB Flow Graphs to either AVX/NEON P-Cores or Cascade E-Cores.
 * @param entity_data Pointer to the raw off-heap entity buffer.
 * @param entity_count Number of entities to process.
 */
COMPUTESIMD_API void ComputeSIMD_update_world(void* entity_data, int32_t entity_count);

#ifdef __cplusplus
}
#endif

#endif /* COMPUTESIMD_H */
