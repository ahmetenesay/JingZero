package net.chiretallyn.jing_zero.ffm;

import java.lang.foreign.Linker;

/**
 * <h1>FfmSafetyTier (Levels 1..15)</h1>
 * Universal 15-Level Panama FFM Safety, Safepoint, Upcall, and HotSpot C2-Inlining Classification Matrix
 * applied across ALL 20 native libraries in JingZero.
 * <p>
 * <ul>
 *   <li><b>Tiers 1–6 (Critical Fast-Path):</b> Zero JVM upcalls, zero OS/driver blocking, strictly bounded
 *       execution time (&le; 500 &mu;s) so Shenandoah GC Time-To-Safepoint (TTSP) is never degraded.
 *       Uses {@code Linker.Option.critical(false)} (or {@code critical(true)} strictly for Tier 2
 *       &le; 4 KB primitive heap leaf calls) with {@code static final MethodHandle} / {@code MutableCallSite}
 *       for full C2 JIT constant-folding and zero-box primitive {@code long} pointer passing.</li>
 *   <li><b>Tiers 7–12 (Safepoint-Safe Native):</b> Real-time DSP, BVH commits, shader/codec compiles,
 *       AI upscaler/denoiser dispatches, object lifecycles, and OS event loops. Standard safepoint-enabled
 *       downcalls guarantee safe JVM GC preemption.</li>
 *   <li><b>Tiers 13–15 (Upcall / Sync / Blocking I/O):</b> Strictly non-critical downcalls permitted to
 *       invoke Java upcall stubs (oneTBB, Embree callbacks, Miniaudio), block on GPU fences/SQLite WAL,
 *       or perform unbounded driver/OS initialization.</li>
 * </ul>
 */
public enum FfmSafetyTier {

    TIER_01_LEAF_REGISTER(
            1, "Leaf Pure Register", true, false, false, false, 50L,
            "STATIC_FINAL_EXACT_CRITICAL_NO_HEAP",
            "Pure stateless native leaf getters/version/status checks (<50ns, zero memory dereference)"),

    TIER_02_LEAF_HEAP_PIN(
            2, "Leaf Bounded Heap Access", true, true, false, false, 500L,
            "STATIC_FINAL_EXACT_CRITICAL_HEAP_4KB",
            "Ultra-short leaf native copy/query touching pinned Java primitive arrays (<=4KB, zero upcall)"),

    TIER_03_CMD_RECORD_ICD(
            3, "GPU/2D Command Record", true, false, false, false, 2_000L,
            "MUTABLE_CALLSITE_ICD_CRITICAL_NO_HEAP",
            "Non-blocking command recording (vkCmd*, SkCanvas/SkPaint, NVTX/ITT markers) via direct ICD/C2"),

    TIER_04_SIMD_MICRO_KERNEL(
            4, "SIMD Micro-Kernel", true, false, false, false, 15_000L,
            "THREAD_LOCAL_SCRATCH_CRITICAL_NO_HEAP",
            "Bounded short SIMD/math/ray/input micro-kernels (MKL <=4K, Embree Ray1/4/8, VKL, GLFW/SDL getters)"),

    TIER_05_SIMD_BULK_COMPUTE(
            5, "SIMD Bulk Compute Chunk", true, false, false, false, 200_000L,
            "CHUNKED_OFFHEAP_CRITICAL_NO_HEAP",
            "Chunked bulk vector/BLAS/VML/Ray16 compute capped per chunk to keep GC TTSP < 250us"),

    TIER_06_BATCH_DMA_CODEC(
            6, "Batch DMA & Codec Chunk", true, false, false, false, 500_000L,
            "OFFHEAP_STAGING_CHUNK_CRITICAL",
            "Off-heap bounded compression/staging chunks (Zstd <=256KB, Brotli <=128KB, KTX2 row/mip)"),

    TIER_07_AUDIO_REALTIME_DSP(
            7, "Real-Time Audio DSP", false, false, false, true, 1_500_000L,
            "STATIC_FINAL_SAFEPOINT_LOCKFREE",
            "Deterministic real-time audio mixing & MKL FFT RIR convolution blocks (512/1024 frames)"),

    TIER_08_BVH_SPATIAL_COMMIT(
            8, "BVH & Spatial Commit", false, false, false, true, 5_000_000L,
            "STATIC_FINAL_SAFEPOINT_OFFHEAP",
            "Embree rtcCommitScene, OpenVKL volume commit, Vulkan bulk descriptor/AS metadata updates"),

    TIER_09_SHADER_CODEC_COMPILE(
            9, "Shader & Codec Compile", false, false, false, true, 50_000_000L,
            "ASYNC_WORKER_SAFEPOINT_DOWNCALL",
            "Runtime libshaderc SPIR-V compilation, Vulkan pipeline compilation, KTX2 BasisU UASTC->BC7"),

    TIER_10_AI_UPSCALER_DENOISER(
            10, "AI Upscaler / Denoiser", false, false, false, true, 25_000_000L,
            "FRAME_GATED_SAFEPOINT_DOWNCALL",
            "Per-frame AI inference dispatches (Intel XeSS, NVIDIA DLSS/Streamline, Intel OIDN)"),

    TIER_11_ALLOCATOR_LIFECYCLE(
            11, "Native Object Lifecycle", false, false, false, true, 10_000_000L,
            "LIFECYCLE_SAFEPOINT_CLEANER_GUARDED",
            "Native allocation/creation/destruction (vkCreate/Destroy, VMA, SkSurface, SkTextBlob)"),

    TIER_12_WINDOW_OS_EVENTS(
            12, "Window & OS Event Loop", false, false, true, true, 10_000_000L,
            "MAIN_THREAD_SAFEPOINT_EVENT_BATCH",
            "OS message pump & swapchain presentation (glfwPollEvents, SDL_PollEvent, vkAcquire/Present)"),

    TIER_13_UPCALL_SCHEDULER(
            13, "Upcall Scheduler Bridge", false, false, true, true, 100_000_000L,
            "STRICT_NON_CRITICAL_UPCALL_BRIDGE",
            "Native functions that invoke Java upcall stubs (oneTBB arena/parallel_for, Embree/Miniaudio callbacks)"),

    TIER_14_SYNC_FENCE_COMMIT(
            14, "GPU Fence & Storage Sync", false, false, false, true, 5_000_000_000L,
            "STRICT_NON_CRITICAL_BLOCKING_SYNC",
            "Blocking queue/fence/semaphore waits & SQLite WAL transaction commits (full GC preemption)"),

    TIER_15_EXTERNAL_IO_INIT(
            15, "External I/O & Driver Init", false, false, true, true, Long.MAX_VALUE,
            "ISOLATED_ASYNC_NON_CRITICAL_IO",
            "Library loading, GPU/upscaler context init (slInit, xessVKCreateContext), NVML/PDH, file/PNG I/O");

    private static final Linker.Option[] OPT_CRITICAL_NO_HEAP = {Linker.Option.critical(false)};
    private static final Linker.Option[] OPT_CRITICAL_ALLOW_HEAP = {Linker.Option.critical(true)};
    private static final Linker.Option[] OPT_STANDARD = new Linker.Option[0];

    private final int level;
    private final String title;
    private final boolean criticalEligible;
    private final boolean heapAccessAllowed;
    private final boolean upcallPermitted;
    private final boolean safepointEnabled;
    private final long maxCallDurationNs;
    private final String c2Strategy;
    private final String rationale;

    FfmSafetyTier(
            int level,
            String title,
            boolean criticalEligible,
            boolean heapAccessAllowed,
            boolean upcallPermitted,
            boolean safepointEnabled,
            long maxCallDurationNs,
            String c2Strategy,
            String rationale) {
        this.level = level;
        this.title = title;
        this.criticalEligible = criticalEligible;
        this.heapAccessAllowed = heapAccessAllowed;
        this.upcallPermitted = upcallPermitted;
        this.safepointEnabled = safepointEnabled;
        this.maxCallDurationNs = maxCallDurationNs;
        this.c2Strategy = c2Strategy;
        this.rationale = rationale;
    }

    public static FfmSafetyTier fromLevel(int level) {
        int clamped = Math.max(1, Math.min(15, level));
        return values()[clamped - 1];
    }

    public int level() {
        return level;
    }

    public String title() {
        return title;
    }

    public boolean isCriticalEligible() {
        return criticalEligible;
    }

    public boolean isHeapAccessAllowed() {
        return heapAccessAllowed;
    }

    public boolean isUpcallPermitted() {
        return upcallPermitted;
    }

    public boolean isSafepointEnabled() {
        return safepointEnabled;
    }

    public long maxCallDurationNs() {
        return maxCallDurationNs;
    }

    public String c2Strategy() {
        return c2Strategy;
    }

    public String rationale() {
        return rationale;
    }

    /**
     * Returns the exact {@link Linker.Option} array legally permitted for this safety tier.
     */
    public Linker.Option[] linkerOptions() {
        if (!criticalEligible) {
            return OPT_STANDARD;
        }
        return heapAccessAllowed ? OPT_CRITICAL_ALLOW_HEAP : OPT_CRITICAL_NO_HEAP;
    }
}
