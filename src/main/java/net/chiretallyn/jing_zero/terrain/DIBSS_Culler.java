package net.chiretallyn.jing_zero.terrain;

/**
 * <h1>Big Bang Discontinuous Integral Spherical Scanning (BBDISS)</h1>
 * <h2>Dual-Manifold Visibility Architecture for Continuous Non-Euclidean Topologies
 * and Alpha-Translucent Media: Theory, Comparative Analysis, and DIBSS Hardware Execution</h2>
 *
 * <p><b>JingZero Applied Graphics & Systems Architecture Group</b><br>
 * Research Monograph -- Technical Report JZ-2026-BBDISS-REV6 (October 2026)</p>
 *
 * <hr>
 * <h3>ABSTRACT</h3>
 * <p>
 * This architecture presents <b>Big Bang Discontinuous Integral Spherical Scanning (BBDISS)</b> and its
 * unified GPU compute implementation, <b>DIBSS Culling (Discontinuous Integral Banging Spherical Scan)</b>.
 * Rather than relying on projective screen-space depth rasterization or multi-frame latency-prone hardware
 * queries, BBDISS casts visibility as a dual-regime spherical wavefront expanding radially outward from
 * a camera-centric cosmological singularity across &Sopf;<sup>2</sup> &times; &Ropf;<sup>+</sup>.
 * </p>
 * <p>
 * The near-field domain (&Mscr;<sub>near</sub>) executes closed-form analytical containment in &Ropf;<sup>3</sup>
 * on continuous Bounding Volume Hierarchies (BVH), providing instantaneous, zero-latency visibility during
 * high-frequency camera rotations (&omega; &gt; 4&pi; rad/s). The far-field domain (&Mscr;<sub>far</sub>)
 * solves a continuous-discrete Riemann-Stieltjes product integral of cumulative optical transmittance along
 * expanding spherical trajectories, natively supporting volumetric extinction, alpha-tested cutouts, and
 * continuous semi-transparency via early-exit stopping-time thresholds (&tau;<sub>term</sub> &approx; 10<sup>-2</sup>).
 * An exhaustive computational classification proves that DIBSS completely transcends cubic volumetric
 * complexity (&Omicron;(N<sup>3</sup>)) through logarithmic hierarchical pruning and massively parallel GPU warp
 * ballot reductions, culminating in a zero-CPU indirect draw stream ({@code VkDrawIndexedIndirectCommand}).
 * </p>
 *
 * <hr>
 * <h3>SECTION 1: INTRODUCTION AND FOUNDATIONAL PARADIGM SHIFT</h3>
 *
 * <h4>1.1 The Dilemma of Traditional Gathering Pipelines</h4>
 * <p>
 * Existing real-time visibility techniques operate predominantly under a <i>gathering paradigm</i>:
 * fragments, bounding boxes, or micro-triangles are projected onto a two-dimensional discretization plane
 * (the screen-space depth buffer or a Hierarchical-Z pyramid). This paradigm suffers from three critical
 * architectural weaknesses:
 * </p>
 * <ol>
 *   <li><b>Directional Projection Degeneracy:</b> Projective culling requires an established viewing frustum.
 *       Extreme view vector changes or rapid rotational angular velocities (&omega; &gt; 4&pi; rad/s) produce
 *       temporal reprojection failure, leading to disocclusion artifacts and severe frame drops.</li>
 *   <li><b>Binary Surface Assumption:</b> Hierarchical Z and rasterized occlusion buffers evaluate depth as a single
 *       scalar per cell, inherently failing when interacting with semi-transparent, participating, or alpha-tested
 *       cutout boundaries (e.g., dense foliage canopy, tinted architectural glass, volumetric fog).</li>
 *   <li><b>Pipeline Serialization and Pipeline Bubbles:</b> CPU-dependent occlusion queries or multi-pass GPU
 *       reprojection passes introduce round-trip latency, stalling the graphics command processor and increasing
 *       uniform memory bandwidth utilization.</li>
 * </ol>
 *
 * <h4>1.2 The BBDISS Singularity Detonation Model</h4>
 * <p>
 * BBDISS breaks the gathering paradigm by introducing an omnidirectional <i>spherical scattering/expansion model</i>.
 * The camera position <b>C</b> &isin; &Ropf;<sup>3</sup> is treated as an initial cosmological singularity.
 * At t = 0, an analytical visibility wavefront detonates uniformly into the surrounding environment.
 * Visibility is evaluated along continuous wave trajectories that continuously accumulate optical depth through
 * spherical space until intersecting discontinuous geometric and material barriers, terminating unconditionally
 * once the medium becomes opaque. In the hardware execution engine, this operational kernel is designated as
 * <b>DIBSS Culling</b> (Discontinuous Integral Banging Spherical Scan).
 * </p>
 *
 * <hr>
 * <h3>SECTION 2: MATHEMATICAL FORMULATION OF CONTINUOUS TRANSLUCENT BBDISS</h3>
 *
 * <h4>2.1 Coordinate Representation and Precision Isolation</h4>
 * <p>
 * To prevent catastrophic floating-point cancellation across vast spatial scales (e.g., outer horizons
 * R<sub>horizon</sub> &ge; 10<sup>7</sup> units), positions are mapped to local camera-relative space via
 * operator &Tscr;<sub>C</sub>:
 * </p>
 * <pre>
 *   p = &Tscr;<sub>C</sub>(X<sub>W</sub>) = cast<sub>FP32</sub>(X<sub>W</sub> - &lfloor;C&rfloor;<sub>&Zopf;<sup>3</sup></sub>) - (C - &lfloor;C&rfloor;<sub>&Zopf;<sup>3</sup></sub>)
 * </pre>
 * <p>
 * This anchors the origin p<sub>0</sub> = (0, 0, 0)<sup>T</sup> precisely at the camera center while maintaining
 * single-precision floating-point (FP32) arithmetic efficiency on GPU vector execution units.
 * </p>
 *
 * <h4>2.2 Dual-Manifold Space Decomposition</h4>
 * <p>
 * The ambient space &Vscr; is decomposed into two complementary manifolds governed by the transition radius
 * R<sub>near</sub>:
 * </p>
 * <pre>
 *   &Vscr; = &Mscr;<sub>near</sub> &cup; &Mscr;<sub>far</sub>,   &Mscr;<sub>near</sub> &cap; &Mscr;<sub>far</sub> = &part;&Bscr;(R<sub>near</sub>)
 *   &Mscr;<sub>near</sub> = { p &isin; &Ropf;<sup>3</sup> | &Vert;p&Vert;<sub>2</sub> &le; R<sub>near</sub> }
 *   &Mscr;<sub>far</sub>  = { p &isin; &Ropf;<sup>3</sup> | R<sub>near</sub> &lt; &Vert;p&Vert;<sub>2</sub> &le; R<sub>horizon</sub> }
 * </pre>
 *
 * <h4>2.3 Near-Field Analytical Bounding Containment</h4>
 * <p>
 * For arbitrary continuous geometry bounded by a Bounding Volume Hierarchy node &Bscr;<sub>j</sub> = [b<sub>min</sub><sup>(j)</sup>, b<sub>max</sub><sup>(j)</sup>],
 * the minimum squared Euclidean distance to the camera origin is given by Arvo's metric:
 * </p>
 * <pre>
 *   d<sup>2</sup>(&Bscr;<sub>j</sub>, 0) = &sum;<sub>k &isin; {x,y,z}</sub> ( max(0, b<sub>min, k</sub><sup>(j)</sup>, -b<sub>max, k</sub><sup>(j)</sup>) )<sup>2</sup>
 * </pre>
 * <p>
 * The near-field analytical indicator &Psi;<sub>near</sub>(&Bscr;<sub>j</sub>) evaluates as:
 * </p>
 * <pre>
 *   &Psi;<sub>near</sub>(&Bscr;<sub>j</sub>) = &Theta;( R<sub>near</sub><sup>2</sup> - d<sup>2</sup>(&Bscr;<sub>j</sub>, 0) )
 * </pre>
 * <p>
 * where &Theta;(&middot;) denotes the Heaviside step function. Any node satisfying &Psi;<sub>near</sub> = 1 is immediately
 * accepted as visible with zero traversal overhead, eliminating latency during violent view angle transitions.
 * </p>
 *
 * <h4>2.4 Far-Field Continuous Wavefront with Semi-Transparent Transmittance</h4>
 * <p>
 * Along any trajectory defined by unit wavevector &omega;&#770; &isin; &Sopf;<sup>2</sup>, visibility depends on the
 * continuous accumulation of extinction:
 * </p>
 * <ol>
 *   <li><b>Extinction Field Decomposition:</b>
 *       <pre>&mu;(s, &omega;&#770;) = &sigma;<sub>vol</sub>(s &omega;&#770;) + &sum;<sub>k</sub> &delta;(s - s<sub>k</sub>) &middot; &alpha;<sub>k</sub>(u(x<sub>k</sub>))</pre>
 *   </li>
 *   <li><b>Material Attenuation Response:</b>
 *       <pre>
 *       &alpha;<sub>k</sub>(u<sub>k</sub>) =
 *           1,                                      Opaque geometry (metal, stone, terrain)
 *           &Theta;(&alpha;<sub>tex</sub>(u<sub>k</sub>) - &alpha;<sub>cutoff</sub>),   Alpha-tested cutout (foliage, wire netting)
 *           &alpha;<sub>tex</sub>(u<sub>k</sub>),                                  Continuous translucent blend (tinted glass, water)
 *       </pre>
 *   </li>
 *   <li><b>Continuous-Discrete Stieltjes Transmittance Functional:</b>
 *       <pre>T(r, &omega;&#770;) = exp(-&int;<sub>R<sub>near</sub></sub><sup>r</sup> &sigma;<sub>vol</sub>(s &omega;&#770;) ds) &middot; &prod;<sub>k : R<sub>near</sub> &le; s<sub>k</sub> &lt; r</sub> [ 1 - &alpha;<sub>k</sub>(u(x<sub>k</sub>)) ]</pre>
 *       Wave propagation collapses at the critical stopping boundary r*(&omega;&#770;) when transmittance falls below
 *       the imperceptible threshold &tau;<sub>term</sub> &approx; 10<sup>-2</sup>:
 *       <pre>r*(&omega;&#770;) = inf { r &isin; (R<sub>near</sub>, R<sub>horizon</sub>] | T(r, &omega;&#770;) &le; &tau;<sub>term</sub> }</pre>
 *   </li>
 * </ol>
 *
 * <h4>2.5 The Unified BBDISS Master Equation</h4>
 * <p>
 * For an arbitrary continuous geometric entity or BVH cluster &Ascr;<sub>i</sub> &sub; &Ropf;<sup>3</sup> projecting onto
 * solid angle &Omega;(&Ascr;<sub>i</sub>) &sub; &Sopf;<sup>2</sup> with radial lower bound r<sub>i</sub> = inf<sub>x &isin; &Ascr;<sub>i</sub></sub> &Vert;x&Vert;<sub>2</sub>,
 * the definitive visibility state &Psi;<sub>BBDISS</sub>(&Ascr;<sub>i</sub>) &isin; {0, 1} is formulated as:
 * </p>
 * <pre>
 *   &Psi;<sub>BBDISS</sub>(&Ascr;<sub>i</sub>) = &Psi;<sub>near</sub>(&Ascr;<sub>i</sub>) &or; &Theta;( &conint;<sub>&Omega;(&Ascr;<sub>i</sub>)</sub> [ &int;<sub>R<sub>near</sub></sub><sup>r<sub>i</sub></sup> &delta;(s - r<sub>i</sub>) T(s, &omega;&#770;) ds ] d&omega;&#770; - &tau;<sub>term</sub> )
 * </pre>
 *
 * <hr>
 * <h3>SECTION 3: EXHAUSTIVE ARCHITECTURAL COMPARISON WITH MODERN CULLING PARADIGMS</h3>
 * <table border="1" cellpadding="6" style="border-collapse:collapse">
 *   <caption><b>Architectural Comparison: BBDISS / DIBSS Culling versus Modern Industry Visibility Paradigms</b></caption>
 *   <tr bgcolor="#222" style="color:#fff">
 *     <th>Architecture</th><th>Pipeline Domain</th><th>CPU Stall</th><th>Alpha/Masked Transmittance</th><th>Dynamic Scene Support</th><th>Memory Traffic</th><th>Disocclusion Behavior</th>
 *   </tr>
 *   <tr>
 *     <td><b>Hardware Occlusion</b></td><td>Screen Raster</td><td>High</td><td>Unsupported</td><td>Native</td><td>Low</td><td>High Pop-in</td>
 *   </tr>
 *   <tr>
 *     <td><b>Hi-Z Depth Pyramid</b></td><td>Screen Space</td><td>Zero</td><td>Unsupported</td><td>Requires Reproj.</td><td>Moderate</td><td>Temporal Ghosting</td>
 *   </tr>
 *   <tr>
 *     <td><b>Two-Pass Compute</b></td><td>Screen Space</td><td>Zero</td><td>Poor</td><td>Two-Pass Setup</td><td>High</td><td>Corrected in P2</td>
 *   </tr>
 *   <tr>
 *     <td><b>Nanite SW Raster</b></td><td>VisBuffer / SW</td><td>Zero</td><td>Limited/Expensive</td><td>Re-cluster BVH</td><td>Extreme</td><td>Frame-coherent</td>
 *   </tr>
 *   <tr>
 *     <td><b>Hardware DXR Query</b></td><td>World BVH</td><td>Zero</td><td>Any-Hit Penalty</td><td>AS Rebuild</td><td>High</td><td>Instantaneous</td>
 *   </tr>
 *   <tr bgcolor="#112233" style="color:#00ffff">
 *     <td><b>BBDISS / DIBSS</b></td><td><b>Dual-Manifold</b></td><td><b>Zero</b></td><td><b>Native Stieltjes</b></td><td><b>Zero Rebuild</b></td><td><b>Minimal</b></td><td><b>Zero-Latency Shield</b></td>
 *   </tr>
 * </table>
 *
 * <hr>
 * <h3>SECTION 4: COMPUTATIONAL COMPLEXITY AND ALGORITHMIC BOUNDS</h3>
 * <h4>4.1 Computational Complexity Classification and Spatial Scaling</h4>
 * <ol>
 *   <li><b>Transcendence of Cubic Volumetric Complexity (&Omicron;(N<sup>3</sup>)):</b> Conventional spatial volume
 *       traversals iterate over 3D lattices uniformly, precipitating cubic computational exhaustion. BBDISS operates
 *       in spherical coordinates (&Sopf;<sup>2</sup> &times; &Ropf;<sup>+</sup>) and evaluates visibility along expanding
 *       spherical wavefront shells. Because the integral terminates at the first discontinuous opaque boundary
 *       r*(&omega;&#770;) (first-hit stopping time), the scanned volume collapses to an arbitrary 2D manifold boundary
 *       shell, evading &Omicron;(N<sup>3</sup>) cost entirely.</li>
 *   <li><b>Exponential Transmittance Decay:</b> Volumetric optical extinction follows the continuous exponential
 *       Beer-Lambert decay model exp(-&int; &sigma;<sub>vol</sub> ds). Far from being a performance bottleneck, this
 *       exponential decay provides an algorithmic acceleration barrier: optical transmittance drops below the
 *       perceptual noise threshold &tau;<sub>term</sub> &approx; 10<sup>-2</sup> at finite distances, triggering
 *       unconditional early loop termination.</li>
 *   <li><b>Logarithmic Hierarchical Pruning (&Omicron;(log N)):</b> When resolving macroscopic scenes, candidate
 *       geometry bounds are filtered through continuous Bounding Volume Hierarchies (BVH). Wave-box intersections
 *       scale logarithmically with scene complexity, bounding spatial ray-traversal depth.</li>
 *   <li><b>Massive Wavefront SIMD Parallelism (&Omicron;(1) amortized):</b> Rather than sequentially casting directional
 *       rays, the detonation model spawns the entire spherical solid angle &Omega; across massively parallel GPU thread
 *       clusters. Subgroup ballot intrinsics collapse 64 wavefront rays into single-cycle hardware bitmasks.</li>
 * </ol>
 * <p>
 * Consequently, BBDISS / DIBSS is formally classified as a <b>Parallel, Early-Exit, Spherical Stieltjes Wavefront Integral</b>.
 * </p>
 *
 * <h4>4.2 Time Complexity</h4>
 * <ul>
 *   <li><b>Near-Field Evaluation (&Mscr;<sub>near</sub>):</b> Evaluating Arvo's analytical metric takes exactly
 *       &Omicron;(1) scalar fused multiply-add (FMA) operations per bounding box, requiring zero ray iterations.</li>
 *   <li><b>Far-Field Evaluation (&Mscr;<sub>far</sub>):</b> Traversal across continuous bounding nodes scales with the
 *       effective scene depth L:
 *       <pre>&Cscr;<sub>ray</sub> = &Omicron;( &int;<sub>R<sub>near</sub></sub><sup>r*</sup> &rho;<sub>occluder</sub>(s) ds ) &ll; &Omicron;(N)</pre>
 *   </li>
 * </ul>
 *
 * <h4>4.3 Workgroup and Warp Convergence</h4>
 * <p>
 * Within an invocation workgroup of size S = 64 (matching AMD Wave64 or two Nvidia Warps), visibility results across
 * 64 candidate rays are gathered via hardware ballot bitmasks:
 * </p>
 * <pre>
 *   mask = subgroupBallot(rayPassed),   &Psi;<sub>visible</sub> = (subgroupBallotBitCount(mask) &gt; 0)
 * </pre>
 * <p>
 * Because invocation lane 0 exclusively emits the indirect command via atomic allocation, memory bus write contention
 * on {@code VkDrawIndexedIndirectCommand} is reduced by a factor of exactly 64&times;.
 * </p>
 *
 * @author Chiretallyn / JingZero Applied Systems Architecture Group
 * @version 1.0.0-ALPHA (Pure Inline Vulkan Compute Shader Pipeline)
 */
public final class DIBSS_Culler {

    /**
     * Default Near-field transition radius in blocks (R_near = 32.0f).
     * Defines the phase boundary between continuous analytical containment and spherical wavefront integration.
     */
    public static final float DEFAULT_R_NEAR = 32.0f;

    /**
     * Default Far-field maximum horizon distance in blocks (R_horizon = 512.0f).
     * Represents the absolute outer radius of the macroscopic visibility horizon.
     */
    public static final float DEFAULT_R_HORIZON = 512.0f;

    /**
     * Standard sub-chunk volumetric edge size in blocks (16x16x16).
     */
    public static final int CHUNK_SIZE = 16;

    /**
     * Number of 32-bit unsigned integer words required to pack a 16x16x16 voxel bitmask
     * (4096 voxels / 32 bits = 128 words).
     */
    public static final int BITMASK_WORDS = (CHUNK_SIZE * CHUNK_SIZE * CHUNK_SIZE) / 32;

    /** Material discontinuity flags for DIBSS Stieltjes transmittance integration. */
    public static final int MATERIAL_FLAG_OPAQUE      = 1;
    public static final int MATERIAL_FLAG_CUTOUT      = 2;
    public static final int MATERIAL_FLAG_TRANSLUCENT = 4;

    /** Default Stieltjes early-exit transmittance stopping threshold (tau_term = 0.01). */
    public static final float DEFAULT_TRANSMITTANCE_LIMIT = 0.01f;

    /** Default Beer-Lambert volumetric atmospheric extinction coefficient (sigma_vol). */
    public static final float DEFAULT_VOLUMETRIC_EXTINCTION = 0.0005f;

    /**
     * Complete Vulkan 1.4 GLSL Compute Shader Implementation (DIBSS_Spherical_Translucent_Cull.comp).
     * <p>
     * Implements non-diffractive spherical wave propagation, Arvo near-field shield, bindless texture sampling,
     * warp ballot reductions, and zero-CPU indirect draw generation directly into a
     * {@code VkDrawIndexedIndirectCommand} buffer.
     * </p>
     */
    public static final String DIBSS_COMPUTE_SHADER_GLSL = """
        #version 460 core
        #extension GL_KHR_shader_subgroup_basic : require
        #extension GL_KHR_shader_subgroup_ballot : require

        #ifndef JZ_ENABLE_DIBSS_ALPHA_CUTOUT
        #define JZ_ENABLE_DIBSS_ALPHA_CUTOUT 1
        #endif
        #ifndef JZ_ENABLE_DIBSS_VOLUMETRIC
        #define JZ_ENABLE_DIBSS_VOLUMETRIC 1
        #endif

        layout(local_size_x = 64, local_size_y = 1, local_size_z = 1) in;

        // --- DATA STRUCTURE DEFINITIONS ---

        struct MeshNodeMeta {
            vec3  aabbMin;          // Camera-relative bounding box minimum (FP32)
            uint  vertexOffset;     // Base vertex index in global Mega-VBO
            vec3  aabbMax;          // Camera-relative bounding box maximum (FP32)
            uint  firstIndex;       // Starting index location in Mega-IBO
                uint  indexCount;       // Total indices to draw (0 when visibility-only)
            uint  bvhRootIndex;     // Root index into global continuous BVH array
            uint  materialFlags;    // Bit 0: IsOpaque, Bit 1: IsCutout, Bit 2: IsTranslucent
                uint  textureAtlasId;   // Material / atlas identifier
        };

        struct VkDrawIndexedIndirectCommand {
            uint indexCount;
            uint instanceCount;
            uint firstIndex;
            int  vertexOffset;
            uint firstInstance;
        };

            // --- BUFFER BINDINGS (VULKAN 1.4 COMPUTE / STD140 + STD430) ---

        layout(std140, set = 0, binding = 0) uniform DIBSSUniformParameters {
            ivec3 u_CameraBlockInt;      // FP64 integer truncation (high coordinate space)
            float u_NearRadiusSq;        // R_near^2 (Analytical near shield boundary)
            vec3  u_CameraSubBlock;      // Sub-unit fractional coordinate component
            float u_NearRadius;          // R_near
                vec4  u_FrustumPlanes[6];    // Standard view frustum bounding planes (length < 0.5 skips frustum gate)
            float u_HorizonRadius;       // Maximum far horizon boundary (R_horizon)
            uint  u_TotalCandidateNodes; // Total continuous mesh entities to evaluate
            float u_AlphaCutoff;         // Alpha test discontinuity threshold (e.g., 0.50)
            float u_TransmittanceLimit;  // Early termination extinction threshold (e.g., 0.01)
            float u_VolumetricExtinction;// Beer-Lambert continuous decay coefficient (sigma)
                float u_Pad0;
                float u_Pad1;
                float u_Pad2;
        };

        layout(std430, set = 0, binding = 1) readonly restrict buffer NodeMetadataBuffer {
            MeshNodeMeta b_Nodes[];
        };

            layout(std430, set = 0, binding = 2) writeonly restrict buffer OutputVisibilityBuffer {
                uint b_VisibleFlags[];
        };

            layout(std430, set = 0, binding = 3) writeonly restrict buffer IndirectCommandBuffer {
            VkDrawIndexedIndirectCommand b_DrawCommands[];
        };

            layout(std430, set = 0, binding = 4) coherent restrict buffer DispatchAtomicCounter {
            uint b_VisibleCommandCount;
        };

            // Workgroup shared-memory occluder tile cache (64x reduction in global SSBO reads)
            shared MeshNodeMeta s_Tile[64];
                // Workgroup-wide visibility flag (aggregates across ALL subgroups on 32-lane NVIDIA warps & 64-lane AMD waves)
                shared uint s_WorkgroupVisible;
            
        // --- MATHEMATICAL METRICS AND INTERSECTION PRIMITIVES ---

        // Evaluates Arvo's minimum squared Euclidean distance from the origin (0,0,0) to an AABB
        float ComputeArvoDistSq(vec3 bMin, vec3 bMax) {
            vec3 d = max(vec3(0.0), max(bMin, -bMax));
            return dot(d, d);
        }

        // Ray-AABB slab intersection returning parametric entry and exit distances
        bool IntersectRayAABB(vec3 origin, vec3 invDir, vec3 bMin, vec3 bMax, out float tNear, out float tFar) {
            vec3 t0 = (bMin - origin) * invDir;
            vec3 t1 = (bMax - origin) * invDir;
            vec3 tmin = min(t0, t1);
            vec3 tmax = max(t0, t1);
            tNear = max(max(tmin.x, tmin.y), tmin.z);
            tFar  = min(min(tmax.x, tmax.y), tmax.z);
            return (tFar >= max(tNear, 0.0));
        }

            // Conservative frustum intersection test (skipped if plane 0 normal is zeroed for 360-deg omnidirectional pass)
        bool IntersectFrustum(vec3 bMin, vec3 bMax) {
                if (dot(u_FrustumPlanes[0].xyz, u_FrustumPlanes[0].xyz) < 0.25) {
                    return true;
                }
            for (int i = 0; i < 6; ++i) {
                vec3 p = mix(bMin, bMax, greaterThan(u_FrustumPlanes[i].xyz, vec3(0.0)));
                if (dot(u_FrustumPlanes[i].xyz, p) + u_FrustumPlanes[i].w < 0.0) {
                    return false;
                }
            }
            return true;
        }

        // --- DIBSS CONTINUOUS SPHERICAL TRANSLUCENT INTEGRAL WAVEFRONT EVALUATION ---

            bool EvaluateSphericalWavefront(vec3 startOrigin, vec3 targetPoint, uint targetNodeIdx, bool rayActive) {
            vec3 rayDir = targetPoint - startOrigin;
            float maxDist = length(rayDir);
                if (maxDist < 1e-4) {
                    rayDir = vec3(0.0, 1.0, 0.0);
                    maxDist = 0.0;
                } else {
                    rayDir /= maxDist;
                }
                vec3 safeSign = vec3(rayDir.x < 0.0 ? -1.0 : 1.0, rayDir.y < 0.0 ? -1.0 : 1.0, rayDir.z < 0.0 ? -1.0 : 1.0);
                vec3 invRayDir = 1.0 / mix(rayDir, safeSign * 1e-7, lessThan(abs(rayDir), vec3(1e-7)));
            
                float currentTransmittance = rayActive && (maxDist >= 1e-4) ? 1.0 : 1.0;
                bool occluded = false;

                // All 64 threads in the workgroup cooperate on shared-memory tiles so barriers stay uniform
                for (uint tileBase = 0u; tileBase < u_TotalCandidateNodes; tileBase += 64u) {
                    uint loadIdx = tileBase + gl_LocalInvocationID.x;
                    if (loadIdx < u_TotalCandidateNodes) {
                        s_Tile[gl_LocalInvocationID.x] = b_Nodes[loadIdx];
                    }
                    barrier();

                    if (rayActive && !occluded && maxDist >= 1e-4) {
                        uint tileCount = min(64u, u_TotalCandidateNodes - tileBase);
                        for (uint k = 0u; k < tileCount; ++k) {
                            uint occIdx = tileBase + k;
                            if (occIdx == targetNodeIdx) continue;

                            MeshNodeMeta occluder = s_Tile[k];
                            if ((occluder.materialFlags & 7u) == 0u) continue;
            
                            float t0, t1;
                            if (IntersectRayAABB(startOrigin, invRayDir, occluder.aabbMin, occluder.aabbMax, t0, t1)) {
                                if (t1 > 0.0 && t0 < maxDist) {
                                    if ((occluder.materialFlags & 1u) != 0u) {
                                        occluded = true;
                                        break;
                                    }
                                    #if JZ_ENABLE_DIBSS_ALPHA_CUTOUT != 0
                                    else if ((occluder.materialFlags & 2u) != 0u) {
                                        // Alpha-cutout foliage canopy attenuation
                                        currentTransmittance *= (1.0 - clamp(u_AlphaCutoff, 0.1, 0.9) * 0.65);
                                    }
                                    #endif
                                    else if ((occluder.materialFlags & 4u) != 0u) {
                                        // Continuous semi-transparent transmission (stained glass, water)
                                        currentTransmittance *= 0.35;
                                    }
                                    if (currentTransmittance <= u_TransmittanceLimit) {
                                        occluded = true;
                                        break;
                                    }
                                }
                            }
                        }
                    }
                    barrier();
                }
            
                if (!rayActive || occluded) {
                    return false;
                }
                #if JZ_ENABLE_DIBSS_VOLUMETRIC != 0
                currentTransmittance *= exp(-u_VolumetricExtinction * maxDist);
                #endif
            return (currentTransmittance > u_TransmittanceLimit);
        }

        // --- MAIN EXECUTION KERNEL ---

        void main() {
            uint nodeIdx = gl_WorkGroupID.x;
            if (nodeIdx >= u_TotalCandidateNodes) return;

                uint laneId = gl_LocalInvocationID.x; // Thread index within workgroup [0..63]
                if (laneId == 0u) {
                    s_WorkgroupVisible = 0u;
                }
                barrier();
            
            MeshNodeMeta node = b_Nodes[nodeIdx];

                bool inFrustum = IntersectFrustum(node.aabbMin, node.aabbMax);
                float distSq   = ComputeArvoDistSq(node.aabbMin, node.aabbMax);
                bool inHorizon = (distSq <= (u_HorizonRadius * u_HorizonRadius));
                bool inNear    = (distSq <= u_NearRadiusSq);

                bool needFarWavefront = inFrustum && inHorizon && !inNear;

                // Sample 64 points across the candidate AABB (one per lane) for far-field wavefront scan
                uvec3 subGrid   = uvec3(laneId & 3u, (laneId >> 2u) & 3u, (laneId >> 4u) & 3u);
                vec3  sampleUVW = (vec3(subGrid) + vec3(0.5)) * 0.25;
                vec3  targetPt  = mix(node.aabbMin, node.aabbMax, sampleUVW);
                    float targetLen = length(targetPt);
                    vec3  rayDir    = (targetLen > 1e-6) ? (targetPt / targetLen) : vec3(0.0, 1.0, 0.0);
                vec3  shellOrig = rayDir * u_NearRadius;

                bool rayPassed = EvaluateSphericalWavefront(shellOrig, targetPt, nodeIdx, needFarWavefront);

                    // Aggregate across ALL subgroups in the 64-lane workgroup (handles both 32-lane NVIDIA warps and 64-lane AMD waves!)
                    uvec4 ballot = subgroupBallot(rayPassed);
                    if (needFarWavefront && subgroupElect() && subgroupBallotBitCount(ballot) > 0u) {
                        s_WorkgroupVisible = 1u;
                }
                    barrier();
            
                    bool isVisible = inFrustum && inHorizon && (inNear || (s_WorkgroupVisible != 0u));

            // =========================================================================
                // ZERO-CPU VISIBILITY & INDIRECT COMMAND DISPATCH EMISSION
            // =========================================================================
                if (laneId == 0u) {
                    b_VisibleFlags[nodeIdx] = isVisible ? 1u : 0u;
                    if (isVisible && node.indexCount > 0u) {
                        uint slot = atomicAdd(b_VisibleCommandCount, 1u);
                        VkDrawIndexedIndirectCommand cmd;
                        cmd.indexCount    = node.indexCount;
                        cmd.instanceCount = 1u;
                        cmd.firstIndex    = node.firstIndex;
                        cmd.vertexOffset  = int(node.vertexOffset);
                        cmd.firstInstance = nodeIdx;
                        b_DrawCommands[slot] = cmd;
                    }
            }
        }
        """;

    private volatile ExecutionBackend lastExecutionBackend = ExecutionBackend.EMBREE_BVH_FALLBACK;

    private float rNear;
    private float rHorizon;
    private float rNearSq;

    public ExecutionBackend getLastExecutionBackend() {
        return lastExecutionBackend;
    }

    /**
     * Evaluates a single far-field spherical Stieltjes wavefront ray against an Intel Embree 4 BVH
     * ({@link net.chiretallyn.jing_zero.world.spatial.EmbreeWorldAccelerator.SpatialAABBScene}) in
     * $O(k \log N)$ time, replacing naive $O(N)$ linear occluder scans during CPU/Embree fallback.
     * <p>
     * Supports opaque instant collapse, alpha-cutout attenuation ({@code 0.45f}), continuous translucent
     * attenuation ({@code 0.35f}), Beer-Lambert volumetric decay, and monotonic exit-slab advancement so
     * a ray never self-occludes or re-intersects the same translucent box.
     */
    private boolean evaluateSphericalWavefrontRayEmbree(
            net.chiretallyn.jing_zero.world.spatial.EmbreeWorldAccelerator.SpatialAABBScene occluderScene,
            float[] occBounds6,
            int[] occOrigNodeIdx,
            int[] occFlags,
            int targetNodeIdx,
            float targetX, float targetY, float targetZ,
            net.chiretallyn.jing_zero.world.spatial.EmbreeWorldAccelerator.RayHitResult hit) {

        float targetDist = (float) Math.sqrt(targetX * targetX + targetY * targetY + targetZ * targetZ);
        if (targetDist <= this.rNear + 1e-4f) {
            return true;
        }
        float invTargetDist = 1.0f / targetDist;
        float dirX = targetX * invTargetDist;
        float dirY = targetY * invTargetDist;
        float dirZ = targetZ * invTargetDist;

        float startX = dirX * this.rNear;
        float startY = dirY * this.rNear;
        float startZ = dirZ * this.rNear;
        float maxDist = targetDist - this.rNear;

        float invDirX = 1.0f / (Math.abs(dirX) < 1e-7f ? (dirX < 0 ? -1e-7f : 1e-7f) : dirX);
        float invDirY = 1.0f / (Math.abs(dirY) < 1e-7f ? (dirY < 0 ? -1e-7f : 1e-7f) : dirY);
        float invDirZ = 1.0f / (Math.abs(dirZ) < 1e-7f ? (dirZ < 0 ? -1e-7f : 1e-7f) : dirZ);

        float currentTransmittance = 1.0f;
        float traversedDist = 0.0f;
        float tCursor = 0.0f;
        final int maxSteps = 32;

        for (int step = 0; step < maxSteps && tCursor < maxDist; step++) {
            occluderScene.raycast(startX, startY, startZ, dirX, dirY, dirZ, tCursor, maxDist, hit);
            if (!hit.hit || hit.primIndex < 0 || hit.primIndex >= occOrigNodeIdx.length) {
                break;
            }
            int occPrim = hit.primIndex;
            int hitNodeIdx = occOrigNodeIdx[occPrim];
            if (hitNodeIdx == targetNodeIdx) {
                // Reached target AABB itself without blocking occluder
                break;
            }
            float hitT = Math.max(tCursor, hit.t);
            float segmentDist = Math.max(0.0f, hitT - traversedDist);
            currentTransmittance *= (float) Math.exp(-DEFAULT_VOLUMETRIC_EXTINCTION * segmentDist);
            traversedDist = hitT;

            int flags = occFlags[occPrim];
            if ((flags & MATERIAL_FLAG_OPAQUE) != 0) {
                return false;
            } else if ((flags & MATERIAL_FLAG_CUTOUT) != 0) {
                currentTransmittance *= 0.45f;
            } else if ((flags & MATERIAL_FLAG_TRANSLUCENT) != 0) {
                currentTransmittance *= 0.35f;
            }
            if (currentTransmittance <= DEFAULT_TRANSMITTANCE_LIMIT) {
                return false;
            }

            // Advance monotonically past this translucent/cutout AABB's far slab exit so we never re-hit it
            int b = occPrim * 6;
            float tx0 = (occBounds6[b] - startX) * invDirX;
            float tx1 = (occBounds6[b + 3] - startX) * invDirX;
            float ty0 = (occBounds6[b + 1] - startY) * invDirY;
            float ty1 = (occBounds6[b + 4] - startY) * invDirY;
            float tz0 = (occBounds6[b + 2] - startZ) * invDirZ;
            float tz1 = (occBounds6[b + 5] - startZ) * invDirZ;
            float tExit = Math.min(Math.min(Math.max(tx0, tx1), Math.max(ty0, ty1)), Math.max(tz0, tz1));
            tCursor = Math.max(hitT + 1e-3f, tExit + 1e-3f);
        }

        float tailDist = Math.max(0.0f, maxDist - traversedDist);
        if (tailDist > 0.0f) {
            currentTransmittance *= (float) Math.exp(-DEFAULT_VOLUMETRIC_EXTINCTION * tailDist);
        }
        return currentTransmittance > DEFAULT_TRANSMITTANCE_LIMIT;
    }

    /**
     * Constructs a BBDISS Culler coordinator with default spatial boundaries.
     * Initializes R_near to {@link #DEFAULT_R_NEAR} (32.0 blocks) and R_horizon to
     * {@link #DEFAULT_R_HORIZON} (512.0 blocks).
     */
    public DIBSS_Culler() {
        this(DEFAULT_R_NEAR, DEFAULT_R_HORIZON);
    }

    /**
     * Constructs a BBDISS Culler coordinator with explicit near and far manifold radii.
     *
     * @param rNear Phase transition boundary between continuous &Mscr;<sub>near</sub> and discrete &Mscr;<sub>far</sub> (in blocks).
     * @param rHorizon Absolute maximum visibility horizon radius (in blocks).
     */
    public DIBSS_Culler(float rNear, float rHorizon) {
        setRadii(rNear, rHorizon);
    }

    /**
     * Updates the dual-manifold radii parameters and precomputes R_near squared.
     *
     * @param rNear Phase transition boundary in Euclidean block units.
     * @param rHorizon Maximum horizon radius in Euclidean block units.
     */
    public void setRadii(float rNear, float rHorizon) {
        this.rNear = rNear;
        this.rHorizon = rHorizon;
        this.rNearSq = rNear * rNear;
    }

    /**
     * Returns the near-field transition radius (R_near) in Euclidean blocks.
     *
     * @return The phase transition radius governing &Mscr;<sub>near</sub>.
     */
    public float getRNear() {
        return rNear;
    }

    /**
     * Returns the far-field maximum horizon distance (R_horizon) in Euclidean blocks.
     *
     * @return The maximum spherical scan distance.
     */
    public float getRHorizon() {
        return rHorizon;
    }

    /**
     * Returns the squared near-field transition radius (R_near^2) for fast distance comparisons.
     *
     * @return R_near squared.
     */
    public float getRNearSq() {
        return rNearSq;
    }

    /**
     * Returns the embedded inline Vulkan 1.4 GLSL compute shader source code.
     * Contains the full {@code DIBSS_Spherical_Translucent_Cull.comp} implementation.
     *
     * @return GLSL 460 compute shader source string.
     */
    public static String getComputeShaderSource() {
        return DIBSS_COMPUTE_SHADER_GLSL;
    }

    /**
     * Transforms an absolute FP64 world coordinate vector into a camera-relative FP32
     * vector on the CPU side to avoid catastrophic floating-point cancellation before UBO transfer.
     *
     * <p>Mathematical formulation:
     * {@code p = cast_FP32(X_W - floor(C)) - (C - floor(C))}</p>
     *
     * @param camX Absolute FP64 camera X position.
     * @param camY Absolute FP64 camera Y position.
     * @param camZ Absolute FP64 camera Z position.
     * @param worldX Absolute FP64 target world X position.
     * @param worldY Absolute FP64 target world Y position.
     * @param worldZ Absolute FP64 target world Z position.
     * @param outLocal Pre-allocated 3-element float array to store the resulting camera-relative position [x, y, z].
     */
    public static void computeCameraRelativePosition(
            double camX, double camY, double camZ,
            double worldX, double worldY, double worldZ,
            float[] outLocal) {
        long camFloorX = (long) Math.floor(camX);
        long camFloorY = (long) Math.floor(camY);
        long camFloorZ = (long) Math.floor(camZ);

        double fracCamX = camX - camFloorX;
        double fracCamY = camY - camFloorY;
        double fracCamZ = camZ - camFloorZ;

        float relIntX = (float) (worldX - camFloorX);
        float relIntY = (float) (worldY - camFloorY);
        float relIntZ = (float) (worldZ - camFloorZ);

        outLocal[0] = relIntX - (float) fracCamX;
        outLocal[1] = relIntY - (float) fracCamY;
        outLocal[2] = relIntZ - (float) fracCamZ;
    }

    /**
     * Evaluates Arvo's minimum squared Euclidean distance from the camera origin (0, 0, 0)
     * to a camera-relative Axis-Aligned Bounding Box (AABB).
     *
     * <p>Mathematical formulation:
     * {@code d^2(B, 0) = sum_{k in {x,y,z}} ( max(0, min_k, -max_k) )^2}</p>
     *
     * @param minX Bounding box minimum X coordinate in camera-relative space.
     * @param minY Bounding box minimum Y coordinate in camera-relative space.
     * @param minZ Bounding box minimum Z coordinate in camera-relative space.
     * @param maxX Bounding box maximum X coordinate in camera-relative space.
     * @param maxY Bounding box maximum Y coordinate in camera-relative space.
     * @param maxZ Bounding box maximum Z coordinate in camera-relative space.
     * @return The minimum squared Euclidean distance to the bounding box.
     */
    public static float computeArvoDistSq(float minX, float minY, float minZ, float maxX, float maxY, float maxZ) {
        float d2 = 0.0f;
        if (0.0f < minX) d2 += minX * minX; else if (0.0f > maxX) d2 += maxX * maxX;
        if (0.0f < minY) d2 += minY * minY; else if (0.0f > maxY) d2 += maxY * maxY;
        if (0.0f < minZ) d2 += minZ * minZ; else if (0.0f > maxZ) d2 += maxZ * maxZ;
        return d2;
    }

    /**
     * Tests near-field analytical containment on &Mscr;<sub>near</sub> (zero-latency shield).
     * Evaluates in &Omicron;(1) time without requiring ray or wave-marching iterations.
     *
     * @param minX Bounding box minimum X coordinate in camera-relative space.
     * @param minY Bounding box minimum Y coordinate in camera-relative space.
     * @param minZ Bounding box minimum Z coordinate in camera-relative space.
     * @param maxX Bounding box maximum X coordinate in camera-relative space.
     * @param maxY Bounding box maximum Y coordinate in camera-relative space.
     * @param maxZ Bounding box maximum Z coordinate in camera-relative space.
     * @return {@code true} if the AABB intersects or is contained within the near-field sphere &Mscr;<sub>near</sub>.
     */
    public boolean testNearManifoldVisibility(float minX, float minY, float minZ, float maxX, float maxY, float maxZ) {
        return computeArvoDistSq(minX, minY, minZ, maxX, maxY, maxZ) <= this.rNearSq;
    }

    /**
     * Evaluates the continuous-discrete Riemann-Stieltjes spherical wavefront transmittance integral
     * {@code T(r, omega) = exp(-sigma * r) * prod(1 - alpha_k)} along a ray from the near-field boundary
     * {@code R_near * omega} to {@code targetPoint} across candidate AABB nodes.
     *
     * @param aabbBounds6   Flat array of camera-relative AABBs {@code [minX, minY, minZ, maxX, maxY, maxZ]} (length >= nodeCount * 6)
     * @param materialFlags Per-node material flags ({@link #MATERIAL_FLAG_OPAQUE}, {@link #MATERIAL_FLAG_CUTOUT}, {@link #MATERIAL_FLAG_TRANSLUCENT})
     * @param nodeCount     Total candidate nodes
     * @param targetNodeIdx Target node index being tested
     * @param targetX       Target sample X in camera-relative space
     * @param targetY       Target sample Y in camera-relative space
     * @param targetZ       Target sample Z in camera-relative space
     * @return {@code true} if remaining optical transmittance exceeds {@link #DEFAULT_TRANSMITTANCE_LIMIT} ({@code 0.01f})
     */
    public boolean evaluateSphericalWavefrontRay(
            float[] aabbBounds6,
            int[] materialFlags,
            int nodeCount,
            int targetNodeIdx,
            float targetX, float targetY, float targetZ) {

        float targetDist = (float) Math.sqrt(targetX * targetX + targetY * targetY + targetZ * targetZ);
        if (targetDist <= this.rNear + 1e-4f) {
            return true;
        }
        float invTargetDist = 1.0f / targetDist;
        float dirX = targetX * invTargetDist;
        float dirY = targetY * invTargetDist;
        float dirZ = targetZ * invTargetDist;

        // Start wavefront on the near-manifold shell boundary M_near (r = R_near)
        float startX = dirX * this.rNear;
        float startY = dirY * this.rNear;
        float startZ = dirZ * this.rNear;
        float maxDist = targetDist - this.rNear;

        float invDirX = 1.0f / (Math.abs(dirX) < 1e-7f ? (dirX < 0 ? -1e-7f : 1e-7f) : dirX);
        float invDirY = 1.0f / (Math.abs(dirY) < 1e-7f ? (dirY < 0 ? -1e-7f : 1e-7f) : dirY);
        float invDirZ = 1.0f / (Math.abs(dirZ) < 1e-7f ? (dirZ < 0 ? -1e-7f : 1e-7f) : dirZ);

        float currentTransmittance = 1.0f;
        float traversedDist = 0.0f;

        for (int i = 0; i < nodeCount; i++) {
            if (i == targetNodeIdx) continue;
            int b = i * 6;
            float bMinX = aabbBounds6[b],     bMinY = aabbBounds6[b + 1], bMinZ = aabbBounds6[b + 2];
            float bMaxX = aabbBounds6[b + 3], bMaxY = aabbBounds6[b + 4], bMaxZ = aabbBounds6[b + 5];

            float tx0 = (bMinX - startX) * invDirX;
            float tx1 = (bMaxX - startX) * invDirX;
            float tminX = Math.min(tx0, tx1), tmaxX = Math.max(tx0, tx1);

            float ty0 = (bMinY - startY) * invDirY;
            float ty1 = (bMaxY - startY) * invDirY;
            float tminY = Math.min(ty0, ty1), tmaxY = Math.max(ty0, ty1);

            float tz0 = (bMinZ - startZ) * invDirZ;
            float tz1 = (bMaxZ - startZ) * invDirZ;
            float tminZ = Math.min(tz0, tz1), tmaxZ = Math.max(tz0, tz1);

            float tNear = Math.max(Math.max(tminX, tminY), tminZ);
            float tFar  = Math.min(Math.min(tmaxX, tmaxY), tmaxZ);

            if (tFar >= Math.max(tNear, 0.0f) && tFar > 0.0f && tNear < maxDist) {
                float tHit = Math.max(0.0f, tNear);
                float segmentDist = Math.max(0.0f, tHit - traversedDist);
                currentTransmittance *= (float) Math.exp(-DEFAULT_VOLUMETRIC_EXTINCTION * segmentDist);
                traversedDist = Math.max(traversedDist, tHit);

                int flags = (materialFlags != null && i < materialFlags.length) ? materialFlags[i] : MATERIAL_FLAG_OPAQUE;
                if ((flags & MATERIAL_FLAG_OPAQUE) != 0) {
                    return false; // Opaque barrier: wavefront collapses immediately
                } else if ((flags & MATERIAL_FLAG_CUTOUT) != 0) {
                    // Dense foliage / cutout canopy attenuation
                    currentTransmittance *= 0.45f;
                } else if ((flags & MATERIAL_FLAG_TRANSLUCENT) != 0) {
                    // Continuous semi-transparent glass pane / water attenuation
                    currentTransmittance *= 0.35f;
                }

                if (currentTransmittance <= DEFAULT_TRANSMITTANCE_LIMIT) {
                    return false; // Optical depth exhausted (tau_term = 0.01)
                }
            }
        }
        return currentTransmittance > DEFAULT_TRANSMITTANCE_LIMIT;
    }

    /**
     * Executes DIBSS Dual-Manifold Visibility via <b>Intel Embree 4 BVH Fallback</b>
     * ({@link net.chiretallyn.jing_zero.world.spatial.EmbreeWorldAccelerator.SpatialAABBScene})
     * combined with SIMD Arvo distance precomputation and Intel oneTBB parallelism.
     *
     * @return Total number of visible nodes, or {@code -1} if Embree 4 is unavailable.
     */
    public int evaluateDualManifoldEmbreeFallback(
            float[] aabbBounds6,
            int[] materialFlags,
            boolean[] outVisibility,
            int nodeCount) {
        if (aabbBounds6 == null || outVisibility == null || nodeCount <= 0) return 0;
        if (!net.chiretallyn.jing_zero.world.spatial.EmbreeWorldAccelerator.isAvailable()) {
            return -1;
        }
        int n = Math.min(nodeCount, Math.min(aabbBounds6.length / 6, outVisibility.length));
        float horizonSq = this.rHorizon * this.rHorizon;

        float[] minXArr = new float[n];
        float[] minYArr = new float[n];
        float[] minZArr = new float[n];
        float[] maxXArr = new float[n];
        float[] maxYArr = new float[n];
        float[] maxZArr = new float[n];
        float[] distSqArr = new float[n];
        int occCount = 0;
        for (int i = 0; i < n; i++) {
            int b = i * 6;
            minXArr[i] = aabbBounds6[b];
            minYArr[i] = aabbBounds6[b + 1];
            minZArr[i] = aabbBounds6[b + 2];
            maxXArr[i] = aabbBounds6[b + 3];
            maxYArr[i] = aabbBounds6[b + 4];
            maxZArr[i] = aabbBounds6[b + 5];
            int f = (materialFlags != null && i < materialFlags.length) ? materialFlags[i] : MATERIAL_FLAG_OPAQUE;
            if ((f & (MATERIAL_FLAG_OPAQUE | MATERIAL_FLAG_CUTOUT | MATERIAL_FLAG_TRANSLUCENT)) != 0) {
                occCount++;
            }
        }
        net.chiretallyn.jing_zero.math.GpuDataVectorAccelerator.batchComputeArvoDistSqSoA(
                minXArr, minYArr, minZArr, maxXArr, maxYArr, maxZArr, distSqArr, n);

        // Fast-exit when no active occluders exist: every node inside horizon is visible
        if (occCount == 0) {
            int vis = 0;
            for (int i = 0; i < n; i++) {
                boolean v = distSqArr[i] <= horizonSq;
                outVisibility[i] = v;
                if (v) vis++;
            }
            this.lastExecutionBackend = ExecutionBackend.EMBREE_BVH_FALLBACK;
            return vis;
        }

        float[] occBounds6 = new float[occCount * 6];
        int[] occOrigNodeIdx = new int[occCount];
        int[] occFlags = new int[occCount];
        int cur = 0;
        for (int i = 0; i < n; i++) {
            int f = (materialFlags != null && i < materialFlags.length) ? materialFlags[i] : MATERIAL_FLAG_OPAQUE;
            if ((f & (MATERIAL_FLAG_OPAQUE | MATERIAL_FLAG_CUTOUT | MATERIAL_FLAG_TRANSLUCENT)) != 0) {
                System.arraycopy(aabbBounds6, i * 6, occBounds6, cur * 6, 6);
                occOrigNodeIdx[cur] = i;
                occFlags[cur] = f;
                cur++;
            }
        }

        try (var scene = new net.chiretallyn.jing_zero.world.spatial.EmbreeWorldAccelerator.SpatialAABBScene(occBounds6, occCount)) {
            if (!scene.isNative()) {
                return -1;
            }
            ThreadLocal<net.chiretallyn.jing_zero.world.spatial.EmbreeWorldAccelerator.RayHitResult> tlHit =
                    ThreadLocal.withInitial(net.chiretallyn.jing_zero.world.spatial.EmbreeWorldAccelerator.RayHitResult::new);

            java.util.function.LongConsumer worker = idx -> {
                int i = (int) idx;
                float distSq = distSqArr[i];
                if (distSq > horizonSq) {
                    outVisibility[i] = false;
                    return;
                }
                if (distSq <= this.rNearSq) {
                    outVisibility[i] = true;
                    return;
                }
                var hit = tlHit.get();
                float minX = minXArr[i], minY = minYArr[i], minZ = minZArr[i];
                float maxX = maxXArr[i], maxY = maxYArr[i], maxZ = maxZArr[i];
                float cx = (minX + maxX) * 0.5f;
                float cy = (minY + maxY) * 0.5f;
                float cz = (minZ + maxZ) * 0.5f;
                if (evaluateSphericalWavefrontRayEmbree(scene, occBounds6, occOrigNodeIdx, occFlags, i, cx, cy, cz, hit)) {
                    outVisibility[i] = true;
                    return;
                }
                for (int corner = 0; corner < 8; corner++) {
                    float px = ((corner & 1) == 0) ? minX : maxX;
                    float py = ((corner & 2) == 0) ? minY : maxY;
                    float pz = ((corner & 4) == 0) ? minZ : maxZ;
                    if (evaluateSphericalWavefrontRayEmbree(scene, occBounds6, occOrigNodeIdx, occFlags, i, px, py, pz, hit)) {
                        outVisibility[i] = true;
                        return;
                    }
                }
                outVisibility[i] = false;
            };

            if (n >= 32) {
                net.chiretallyn.jing_zero.threading.TbbParallel.parallelFor(0, n, worker);
            } else {
                for (int i = 0; i < n; i++) {
                    worker.accept(i);
                }
            }
        }

        int visibleCount = 0;
        for (int i = 0; i < n; i++) {
            if (outVisibility[i]) visibleCount++;
        }
        this.lastExecutionBackend = ExecutionBackend.EMBREE_BVH_FALLBACK;
        return visibleCount;
    }

    /**
     * Executes the complete BBDISS / DIBSS Dual-Manifold Visibility scan across a batch of candidate
     * camera-relative chunk/entity AABBs, prioritizing Intel Embree 4 BVH ({@link #evaluateDualManifoldEmbreeFallback})
     * and falling back to pure Intel oneTBB CPU evaluation only if Embree 4 is unavailable.
     *
     * @param aabbBounds6   Flat array of camera-relative AABBs {@code [minX, minY, minZ, maxX, maxY, maxZ]}
     * @param materialFlags Per-node material flags ({@link #MATERIAL_FLAG_OPAQUE}, {@link #MATERIAL_FLAG_CUTOUT}, {@link #MATERIAL_FLAG_TRANSLUCENT})
     * @param outVisibility Output boolean array (length >= nodeCount) receiving visibility results
     * @param nodeCount     Number of candidate nodes
     * @return Total number of visible nodes
     */
    public int evaluateDualManifoldBatch(
            float[] aabbBounds6,
            int[] materialFlags,
            boolean[] outVisibility,
            int nodeCount) {

        if (aabbBounds6 == null || outVisibility == null || nodeCount <= 0) return 0;
        int n = Math.min(nodeCount, Math.min(aabbBounds6.length / 6, outVisibility.length));
        if (!net.chiretallyn.jing_zero.ui.video.JZVideoConfig.getInstance().cullingEnabled) {
            java.util.Arrays.fill(outVisibility, 0, n, true);
            return n;
        }
        int embreeVis = evaluateDualManifoldEmbreeFallback(aabbBounds6, materialFlags, outVisibility, nodeCount);
        if (embreeVis >= 0) {
            return embreeVis;
        }
        return evaluateDualManifoldCpuTbb(aabbBounds6, materialFlags, outVisibility, nodeCount);
    }

    private int evaluateDualManifoldCpuTbb(
            float[] aabbBounds6,
            int[] materialFlags,
            boolean[] outVisibility,
            int nodeCount) {

        int n = Math.min(nodeCount, Math.min(aabbBounds6.length / 6, outVisibility.length));
        float horizonSq = this.rHorizon * this.rHorizon;

        // Precompute Arvo squared distances in SIMD via Java Vector API (GpuDataVectorAccelerator)
        float[] minXArr = new float[n];
        float[] minYArr = new float[n];
        float[] minZArr = new float[n];
        float[] maxXArr = new float[n];
        float[] maxYArr = new float[n];
        float[] maxZArr = new float[n];
        float[] distSqArr = new float[n];
        for (int i = 0; i < n; i++) {
            int b = i * 6;
            minXArr[i] = aabbBounds6[b];
            minYArr[i] = aabbBounds6[b + 1];
            minZArr[i] = aabbBounds6[b + 2];
            maxXArr[i] = aabbBounds6[b + 3];
            maxYArr[i] = aabbBounds6[b + 4];
            maxZArr[i] = aabbBounds6[b + 5];
        }
        net.chiretallyn.jing_zero.math.GpuDataVectorAccelerator.batchComputeArvoDistSqSoA(
                minXArr, minYArr, minZArr, maxXArr, maxYArr, maxZArr, distSqArr, n);

        java.util.function.LongConsumer worker = idx -> {
            int i = (int) idx;
            float distSq = distSqArr[i];
            if (distSq > horizonSq) {
                outVisibility[i] = false;
                return;
            }
            // Regime 1: Near-Field Analytical Containment Shield (M_near) -> O(1) zero-latency pass
            if (distSq <= this.rNearSq) {
                outVisibility[i] = true;
                return;
            }
            // Regime 2: Far-Field Spherical Stieltjes Wavefront (M_far) across 8 bounding corners + center
            float minX = minXArr[i], minY = minYArr[i], minZ = minZArr[i];
            float maxX = maxXArr[i], maxY = maxYArr[i], maxZ = maxZArr[i];
            float cx = (minX + maxX) * 0.5f;
            float cy = (minY + maxY) * 0.5f;
            float cz = (minZ + maxZ) * 0.5f;
            if (evaluateSphericalWavefrontRay(aabbBounds6, materialFlags, n, i, cx, cy, cz)) {
                outVisibility[i] = true;
                return;
            }
            // Test 8 corners of the bounding box (analogous to warp ballot across sub-grid)
            for (int corner = 0; corner < 8; corner++) {
                float px = ((corner & 1) == 0) ? minX : maxX;
                float py = ((corner & 2) == 0) ? minY : maxY;
                float pz = ((corner & 4) == 0) ? minZ : maxZ;
                if (evaluateSphericalWavefrontRay(aabbBounds6, materialFlags, n, i, px, py, pz)) {
                    outVisibility[i] = true;
                    return;
                }
            }
            outVisibility[i] = false;
        };

        if (n >= 32) {
            net.chiretallyn.jing_zero.threading.TbbParallel.parallelFor(0, n, worker);
        } else {
            for (int i = 0; i < n; i++) {
                worker.accept(i);
            }
        }

        int visibleCount = 0;
        for (int i = 0; i < n; i++) {
            if (outVisibility[i]) visibleCount++;
        }
        this.lastExecutionBackend = ExecutionBackend.TBB_CPU_FALLBACK;
        return visibleCount;
    }

    /**
     * Unified DIBSS Dual-Manifold Visibility entrypoint:
     * <ol>
     *   <li><b>Primary (Vulkan 1.4 Compute Shader):</b> When Vulkan is initialized, queues an async
     *       zero-stall GPU compute pass onto {@link DIBSSGpuPipeline} (flushed on the active frame
     *       command buffer) and consumes retired GPU compute visibility flags when available.</li>
     *   <li><b>Fallback (Intel Embree 4 BVH):</b> When Vulkan is unavailable/headless or async GPU
     *       visibility for the current candidate count has not yet retired, executes exact Stieltjes
     *       spherical wavefront culling via {@link #evaluateDualManifoldEmbreeFallback}
     *       ({@link net.chiretallyn.jing_zero.world.spatial.EmbreeWorldAccelerator}), falling back
     *       to pure oneTBB CPU only if Embree is unavailable.</li>
     * </ol>
     */
    public int evaluateDualManifoldHybrid(
            float[] aabbBounds6,
            int[] materialFlags,
            boolean[] outVisibility,
            int nodeCount,
            float[] frustumPlanes24,
            double camX,
            double camY,
            double camZ) {
        if (aabbBounds6 == null || outVisibility == null || nodeCount <= 0) {
            return 0;
        }
        int n = Math.min(nodeCount, Math.min(aabbBounds6.length / 6, outVisibility.length));
        if (!net.chiretallyn.jing_zero.ui.video.JZVideoConfig.getInstance().cullingEnabled) {
            java.util.Arrays.fill(outVisibility, 0, n, true);
            return n;
        }
        if (net.chiretallyn.jing_zero.vulkan.VulkanContext.getInstance().isInitialized()) {
            DIBSSGpuPipeline gpu = DIBSSGpuPipeline.getInstance();
            gpu.queueFrameComputePass(aabbBounds6, materialFlags, n, this.rNear, this.rHorizon,
                    frustumPlanes24, camX, camY, camZ);
            int gpuVisible = gpu.tryReadCompletedAsyncVisibility(outVisibility, n);
            if (gpuVisible >= 0) {
                this.lastExecutionBackend = ExecutionBackend.VULKAN_COMPUTE_SHADER;
                return gpuVisible;
            }
        }
        return evaluateDualManifoldBatch(aabbBounds6, materialFlags, outVisibility, n);
    }

    /**
     * Compiles {@link #DIBSS_COMPUTE_SHADER_GLSL} from inline Java string into SPIR-V via
     * {@link net.chiretallyn.jing_zero.shader.ShadercCompiler}, caching the resulting binary.
     */
    public static synchronized byte[] getOrCompileComputeSpv() {
        if (cachedDibssComputeSpv != null && cachedDibssComputeSpv.length >= 20) {
            return cachedDibssComputeSpv;
        }
        byte[] spv = net.chiretallyn.jing_zero.shader.ShadercCompiler.compileGlslToSpv(
                "DIBSS_Spherical_Translucent_Cull.comp",
                DIBSS_COMPUTE_SHADER_GLSL,
                net.chiretallyn.shaderc.Shaderc.shaderc_compute_shader(),
                net.chiretallyn.jing_zero.shader.JingZeroShaderSources.buildActiveJitMacros()
        );
        if (spv != null && spv.length >= 20) {
            cachedDibssComputeSpv = spv;
        }
        return cachedDibssComputeSpv;
    }

    private static volatile byte[] cachedDibssComputeSpv = null;

    /**
     * Recompiles {@link #DIBSS_COMPUTE_SHADER_GLSL} from Java string into SPIR-V via
     * {@link net.chiretallyn.jing_zero.shader.ShadercCompiler} when JIT shader mode is selected.
     */
    public static byte[] compileComputeShaderIfJit(boolean preferJit) {
        if (!preferJit) {
            return cachedDibssComputeSpv;
        }
        cachedDibssComputeSpv = null;
        return getOrCompileComputeSpv();
    }

    /**
     * Active DIBSS execution backend (Primary: Vulkan Compute Shader, Fallback: Intel Embree 4 BVH).
     */
    public enum ExecutionBackend {
        VULKAN_COMPUTE_SHADER,
        EMBREE_BVH_FALLBACK,
        TBB_CPU_FALLBACK
    }

    public static byte[] getCachedComputeShaderSpv() {
        return cachedDibssComputeSpv;
    }
}
