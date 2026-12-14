package net.chiretallyn.jing_zero.ffm;

import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/**
 * <h1>FfmCallBatchRegistry</h1>
 * Universal Deterministic Fixed Per-Call-Type Batch Policy Registry &amp; Telemetry Bus across
 * <b>ALL 20 Native Libraries</b> in JingZero.
 * <p>
 * Extends the fixed-threshold architecture of {@link net.chiretallyn.jing_zero.vulkan.VulkanBatchCallScheduler}
 * to every single FFM boundary in the engine. For every native call category, this registry defines:
 * <ul>
 *   <li><b>Exact Safety Tier (1..15):</b> Governs {@code Linker.Option.critical(false|true)} vs safepoint downcall.</li>
 *   <li><b>Call-Count vs Data-Per-Call Balance:</b>
 *     <ul>
 *       <li>{@code minItemsToBatch}: Below this count, scalar/direct invocation avoids staging setup overhead.</li>
 *       <li>{@code maxItemsPerFfmCall}: Upper bound of items coalesced into one FFM boundary crossing.</li>
 *       <li>{@code targetBytesPerFfmCall}: Sweet-spot payload per FFM call balancing transition overhead against L1/L2 cache residency.</li>
 *       <li>{@code maxBytesPerBatch}: Hard chunk ceiling ensuring Tier 4–6 critical calls never stall Shenandoah GC TTSP.</li>
 *     </ul>
 *   </li>
 * </ul>
 */
public final class FfmCallBatchRegistry {

    private static final FfmCallBatchRegistry INSTANCE = new FfmCallBatchRegistry();
    private final EnumMap<CallKind, BatchProfile> profiles = new EnumMap<>(CallKind.class);
    private final EnumMap<FfmLibraryId, LibraryTelemetry> telemetry = new EnumMap<>(FfmLibraryId.class);

    private FfmCallBatchRegistry() {
        for (FfmLibraryId lib : FfmLibraryId.values()) {
            telemetry.put(lib, new LibraryTelemetry());
        }

        // 1. Vulkan 1.4 (strictly aligned with VulkanBatchCallScheduler)
        register(CallKind.VK_DRAW_INDEXED, FfmLibraryId.VULKAN, FfmSafetyTier.TIER_03_CMD_RECORD_ICD,
                4, 64, 16_384L, 4L * 1024L * 1024L, 256);
        register(CallKind.VK_MESH_TASKS, FfmLibraryId.VULKAN, FfmSafetyTier.TIER_03_CMD_RECORD_ICD,
                1, 32, 8_192L, 4L * 1024L * 1024L, 16);
        register(CallKind.VK_TEXTURE_SUB_IMAGE, FfmLibraryId.VULKAN, FfmSafetyTier.TIER_06_BATCH_DMA_CODEC,
                1, 32, 262_144L, 16L * 1024L * 1024L, 64);
        register(CallKind.VK_BLAS_BUILD, FfmLibraryId.VULKAN, FfmSafetyTier.TIER_08_BVH_SPATIAL_COMMIT,
                1, 12, 131_072L, 4L * 1024L * 1024L, 12);
        register(CallKind.VK_BLAS_COMPACT, FfmLibraryId.VULKAN, FfmSafetyTier.TIER_08_BVH_SPATIAL_COMMIT,
                1, 8, 4_096L, 65_536L, 8);
        register(CallKind.VK_TLAS_REFIT, FfmLibraryId.VULKAN, FfmSafetyTier.TIER_08_BVH_SPATIAL_COMMIT,
                1, 1, 65_536L, 262_144L, 1);
        register(CallKind.VK_PIPELINE_BARRIER, FfmLibraryId.VULKAN, FfmSafetyTier.TIER_03_CMD_RECORD_ICD,
                1, 16, 1_536L, 32_768L, 16);
        register(CallKind.VK_DESCRIPTOR_WRITE, FfmLibraryId.VULKAN, FfmSafetyTier.TIER_03_CMD_RECORD_ICD,
                1, 32, 2_048L, 65_536L, 12);
        register(CallKind.VK_COMPUTE_DISPATCH, FfmLibraryId.VULKAN, FfmSafetyTier.TIER_03_CMD_RECORD_ICD,
                1, 8, 128L, 4_096L, 8);
        register(CallKind.VK_RAY_TRACE, FfmLibraryId.VULKAN, FfmSafetyTier.TIER_03_CMD_RECORD_ICD,
                1, 1, 192L, 4_096L, 1);
        register(CallKind.VK_FENCE_WAIT_SUBMIT, FfmLibraryId.VULKAN, FfmSafetyTier.TIER_14_SYNC_FENCE_COMMIT,
                1, 1, 128L, 4_096L, 2);

        // 2. Skia 2D & Ganesh Vulkan
        register(CallKind.SKIA_VECTOR_PRIMITIVE, FfmLibraryId.SKIA, FfmSafetyTier.TIER_03_CMD_RECORD_ICD,
                1, 128, 4_096L, 262_144L, 512);
        register(CallKind.SKIA_TEXT_BLOB_RUN, FfmLibraryId.SKIA, FfmSafetyTier.TIER_03_CMD_RECORD_ICD,
                1, 64, 2_048L, 131_072L, 256);
        register(CallKind.SKIA_IMAGE_BLIT, FfmLibraryId.SKIA, FfmSafetyTier.TIER_06_BATCH_DMA_CODEC,
                1, 16, 65_536L, 8L * 1024L * 1024L, 32);
        register(CallKind.SKIA_GANESH_FLUSH, FfmLibraryId.SKIA, FfmSafetyTier.TIER_14_SYNC_FENCE_COMMIT,
                1, 1, 256L, 4_096L, 1);

        // 3. Intel oneTBB & tbbmalloc
        register(CallKind.TBB_MALLOC_LEAF, FfmLibraryId.TBB, FfmSafetyTier.TIER_01_LEAF_REGISTER,
                1, 64, 4_096L, 1024L * 1024L, 128);
        register(CallKind.TBB_PARALLEL_FOR_GRAIN, FfmLibraryId.TBB, FfmSafetyTier.TIER_13_UPCALL_SCHEDULER,
                16, 4096, 65_536L, 16L * 1024L * 1024L, 16);
        register(CallKind.TBB_ARENA_ENQUEUE, FfmLibraryId.TBB, FfmSafetyTier.TIER_13_UPCALL_SCHEDULER,
                1, 32, 256L, 16_384L, 64);

        // 4. Intel oneMKL (BLAS / VML / DFTI / VSL)
        register(CallKind.MKL_VML_MICRO_BATCH, FfmLibraryId.MKL, FfmSafetyTier.TIER_04_SIMD_MICRO_KERNEL,
                16, 4096, 32_768L, 131_072L, 64);
        register(CallKind.MKL_VML_BULK_NOISE, FfmLibraryId.MKL, FfmSafetyTier.TIER_05_SIMD_BULK_COMPUTE,
                64, 16_384, 131_072L, 524_288L, 32);
        register(CallKind.MKL_BLAS_GEMM_TILE, FfmLibraryId.MKL, FfmSafetyTier.TIER_05_SIMD_BULK_COMPUTE,
                8, 4096, 65_536L, 524_288L, 32);
        register(CallKind.MKL_DFTI_FFT_AUDIO, FfmLibraryId.MKL, FfmSafetyTier.TIER_07_AUDIO_REALTIME_DSP,
                1, 2048, 8_192L, 65_536L, 16);
        register(CallKind.MKL_VSL_RNG_BLOCK, FfmLibraryId.MKL, FfmSafetyTier.TIER_04_SIMD_MICRO_KERNEL,
                32, 4096, 32_768L, 131_072L, 16);

        // 5. Intel Embree 4
        register(CallKind.EMBREE_RAY_SCALAR, FfmLibraryId.EMBREE, FfmSafetyTier.TIER_04_SIMD_MICRO_KERNEL,
                1, 4, 256L, 4_096L, 64);
        register(CallKind.EMBREE_RAY_PACKET_8_16, FfmLibraryId.EMBREE, FfmSafetyTier.TIER_05_SIMD_BULK_COMPUTE,
                8, 1024, 65_536L, 262_144L, 32);
        register(CallKind.EMBREE_POINT_QUERY_BATCH, FfmLibraryId.EMBREE, FfmSafetyTier.TIER_13_UPCALL_SCHEDULER,
                1, 128, 8_192L, 131_072L, 16);
        register(CallKind.EMBREE_SCENE_COMMIT, FfmLibraryId.EMBREE, FfmSafetyTier.TIER_08_BVH_SPATIAL_COMMIT,
                1, 4, 65_536L, 4L * 1024L * 1024L, 4);

        // 6. Intel OpenVKL
        register(CallKind.VKL_SAMPLE_PACKET, FfmLibraryId.OPENVKL, FfmSafetyTier.TIER_05_SIMD_BULK_COMPUTE,
                8, 1024, 16_384L, 262_144L, 16);
        register(CallKind.VKL_INTERVAL_STEP, FfmLibraryId.OPENVKL, FfmSafetyTier.TIER_04_SIMD_MICRO_KERNEL,
                4, 256, 8_192L, 131_072L, 16);

        // 7. Intel OIDN 2
        register(CallKind.OIDN_FILTER_EXECUTE, FfmLibraryId.OIDN, FfmSafetyTier.TIER_10_AI_UPSCALER_DENOISER,
                1, 1, 8L * 1024L * 1024L, 64L * 1024L * 1024L, 1);

        // 8. Miniaudio 0.11.26
        register(CallKind.MINIAUDIO_PCM_BLOCK, FfmLibraryId.MINIAUDIO, FfmSafetyTier.TIER_07_AUDIO_REALTIME_DSP,
                64, 1024, 8_192L, 65_536L, 4);
        register(CallKind.MINIAUDIO_VOICE_UPDATE, FfmLibraryId.MINIAUDIO, FfmSafetyTier.TIER_04_SIMD_MICRO_KERNEL,
                1, 64, 2_048L, 32_768L, 16);

        // 9. SDL 3
        register(CallKind.SDL_INPUT_LEAF_STATE, FfmLibraryId.SDL3, FfmSafetyTier.TIER_01_LEAF_REGISTER,
                1, 32, 128L, 4_096L, 16);
        register(CallKind.SDL_EVENT_DRAIN_BATCH, FfmLibraryId.SDL3, FfmSafetyTier.TIER_12_WINDOW_OS_EVENTS,
                1, 64, 8_192L, 32_768L, 1);

        // 10. GLFW 3.4
        register(CallKind.GLFW_INPUT_LEAF_STATE, FfmLibraryId.GLFW, FfmSafetyTier.TIER_01_LEAF_REGISTER,
                1, 32, 128L, 4_096L, 32);
        register(CallKind.GLFW_WINDOW_EVENT_POLL, FfmLibraryId.GLFW, FfmSafetyTier.TIER_12_WINDOW_OS_EVENTS,
                1, 1, 64L, 4_096L, 1);

        // 11. Zstandard
        register(CallKind.ZSTD_CHUNK_COMPRESS, FfmLibraryId.ZSTD, FfmSafetyTier.TIER_06_BATCH_DMA_CODEC,
                1, 16, 65_536L, 262_144L, 16);
        register(CallKind.ZSTD_BULK_SOLID_PACK, FfmLibraryId.ZSTD, FfmSafetyTier.TIER_15_EXTERNAL_IO_INIT,
                4, 512, 1024L * 1024L, 32L * 1024L * 1024L, 1);

        // 12. Brotli
        register(CallKind.BROTLI_STREAM_CHUNK, FfmLibraryId.BROTLI, FfmSafetyTier.TIER_06_BATCH_DMA_CODEC,
                1, 8, 65_536L, 131_072L, 8);

        // 13. KTX2 / BasisU
        register(CallKind.KTX2_MIP_TRANSCODE, FfmLibraryId.KTX2, FfmSafetyTier.TIER_09_SHADER_CODEC_COMPILE,
                1, 4, 1024L * 1024L, 4L * 1024L * 1024L, 4);

        // 14. libshaderc
        register(CallKind.SHADERC_SPIRV_COMPILE, FfmLibraryId.SHADERC, FfmSafetyTier.TIER_09_SHADER_CODEC_COMPILE,
                1, 1, 65_536L, 512_000L, 1);

        // 15. NVIDIA DLSS / Streamline
        register(CallKind.DLSS_EVALUATE_FRAME, FfmLibraryId.DLSS_STREAMLINE, FfmSafetyTier.TIER_10_AI_UPSCALER_DENOISER,
                1, 1, 4_096L, 65_536L, 1);

        // 16. Intel XeSS 2
        register(CallKind.XESS_EXECUTE_FRAME, FfmLibraryId.XESS, FfmSafetyTier.TIER_10_AI_UPSCALER_DENOISER,
                1, 1, 4_096L, 65_536L, 1);

        // 17-19. Profilers (NVTX / VTune / Advisor)
        register(CallKind.NVTX_RANGE_MARKER, FfmLibraryId.NVTX, FfmSafetyTier.TIER_03_CMD_RECORD_ICD,
                1, 16, 64L, 2_048L, 16);
        register(CallKind.VTUNE_ITT_TASK_MARKER, FfmLibraryId.VTUNE, FfmSafetyTier.TIER_03_CMD_RECORD_ICD,
                1, 16, 64L, 2_048L, 16);
        register(CallKind.ADVISOR_ANNOTATE_MARKER, FfmLibraryId.ADVISOR, FfmSafetyTier.TIER_03_CMD_RECORD_ICD,
                1, 16, 64L, 2_048L, 16);

        // 20. SQLite WAL Storage
        register(CallKind.SQLITE_WAL_CHUNK_TX, FfmLibraryId.SQLITE, FfmSafetyTier.TIER_14_SYNC_FENCE_COMMIT,
                1, 64, 524_288L, 4L * 1024L * 1024L, 2);
    }

    public static FfmCallBatchRegistry getInstance() {
        return INSTANCE;
    }

    private void register(
            CallKind kind,
            FfmLibraryId library,
            FfmSafetyTier tier,
            int minItems,
            int maxItems,
            long targetBytes,
            long maxBytes,
            int callsPerFrame) {
        profiles.put(kind, new BatchProfile(kind, library, tier, minItems, maxItems, targetBytes, maxBytes, callsPerFrame));
    }

    public BatchProfile getProfile(CallKind kind) {
        return profiles.get(kind);
    }

    public Map<CallKind, BatchProfile> getAllProfiles() {
        return Collections.unmodifiableMap(profiles);
    }

    public LibraryTelemetry getTelemetry(FfmLibraryId library) {
        return telemetry.get(library);
    }

    public void recordCall(CallKind kind, int items, long bytes, int ffmCallsIssued) {
        BatchProfile p = profiles.get(kind);
        if (p != null) {
            telemetry.get(p.library()).record(items, bytes, ffmCallsIssued);
        }
    }

    public int getRegisteredLibraryCount() {
        int mask = 0;
        for (BatchProfile p : profiles.values()) {
            mask |= (1 << p.library().ordinal());
        }
        return Integer.bitCount(mask);
    }

    /**
     * Canonical per-call-type profile spanning all 20 JingZero native libraries.
     */
    public enum CallKind {
        // --- 1. VULKAN 1.4 ---
        VK_DRAW_INDEXED,
        VK_MESH_TASKS,
        VK_TEXTURE_SUB_IMAGE,
        VK_BLAS_BUILD,
        VK_BLAS_COMPACT,
        VK_TLAS_REFIT,
        VK_PIPELINE_BARRIER,
        VK_DESCRIPTOR_WRITE,
        VK_COMPUTE_DISPATCH,
        VK_RAY_TRACE,
        VK_FENCE_WAIT_SUBMIT,

        // --- 2. SKIA 2D / GANESH ---
        SKIA_VECTOR_PRIMITIVE,
        SKIA_TEXT_BLOB_RUN,
        SKIA_IMAGE_BLIT,
        SKIA_GANESH_FLUSH,

        // --- 3. INTEL oneTBB ---
        TBB_MALLOC_LEAF,
        TBB_PARALLEL_FOR_GRAIN,
        TBB_ARENA_ENQUEUE,

        // --- 4. INTEL oneMKL ---
        MKL_VML_MICRO_BATCH,
        MKL_VML_BULK_NOISE,
        MKL_BLAS_GEMM_TILE,
        MKL_DFTI_FFT_AUDIO,
        MKL_VSL_RNG_BLOCK,

        // --- 5. INTEL EMBREE 4 ---
        EMBREE_RAY_SCALAR,
        EMBREE_RAY_PACKET_8_16,
        EMBREE_POINT_QUERY_BATCH,
        EMBREE_SCENE_COMMIT,

        // --- 6. INTEL OpenVKL ---
        VKL_SAMPLE_PACKET,
        VKL_INTERVAL_STEP,

        // --- 7. INTEL OIDN 2 ---
        OIDN_FILTER_EXECUTE,

        // --- 8. MINIAUDIO ---
        MINIAUDIO_PCM_BLOCK,
        MINIAUDIO_VOICE_UPDATE,

        // --- 9. SDL 3 ---
        SDL_INPUT_LEAF_STATE,
        SDL_EVENT_DRAIN_BATCH,

        // --- 10. GLFW 3.4 ---
        GLFW_INPUT_LEAF_STATE,
        GLFW_WINDOW_EVENT_POLL,

        // --- 11. ZSTD ---
        ZSTD_CHUNK_COMPRESS,
        ZSTD_BULK_SOLID_PACK,

        // --- 12. BROTLI ---
        BROTLI_STREAM_CHUNK,

        // --- 13. KTX2 / BASISU ---
        KTX2_MIP_TRANSCODE,

        // --- 14. SHADERC ---
        SHADERC_SPIRV_COMPILE,

        // --- 15. NVIDIA DLSS / STREAMLINE ---
        DLSS_EVALUATE_FRAME,

        // --- 16. INTEL XeSS 2 ---
        XESS_EXECUTE_FRAME,

        // --- 17-19. PROFILERS (NVTX / VTUNE / ADVISOR) ---
        NVTX_RANGE_MARKER,
        VTUNE_ITT_TASK_MARKER,
        ADVISOR_ANNOTATE_MARKER,

        // --- 20. SQLITE WAL STORAGE ---
        SQLITE_WAL_CHUNK_TX
    }

    public record BatchProfile(
            CallKind kind,
            FfmLibraryId library,
            FfmSafetyTier safetyTier,
            int minItemsToBatch,
            int maxItemsPerFfmCall,
            long targetBytesPerFfmCall,
            long maxBytesPerBatch,
            int targetCallsPerFrame
    ) {
        /**
         * Returns {@code true} if {@code itemCount} justifies native batch/packet dispatch over scalar execution.
         */
        public boolean shouldUseNativeBatch(int itemCount) {
            return itemCount >= minItemsToBatch;
        }

        /**
         * Splits a large payload into deterministic chunks bounded by BOTH {@code maxItemsPerFfmCall}
         * and {@code maxBytesPerBatch} so Tier 4–6 critical downcalls preserve low GC TTSP.
         */
        public int computeOptimalChunkItems(int totalItems, int bytesPerItem) {
            if (totalItems <= 0) return 0;
            int byCount = Math.min(totalItems, Math.max(1, maxItemsPerFfmCall));
            if (bytesPerItem <= 0) return byCount;
            long byBytesLong = Math.max(1L, maxBytesPerBatch / (long) bytesPerItem);
            int byBytes = (byBytesLong > Integer.MAX_VALUE) ? Integer.MAX_VALUE : (int) byBytesLong;
            return Math.max(1, Math.min(byCount, byBytes));
        }
    }

    public static final class LibraryTelemetry {
        private final AtomicLong ffmCalls = new AtomicLong(0L);
        private final AtomicLong totalItems = new AtomicLong(0L);
        private final AtomicLong totalBytes = new AtomicLong(0L);

        public void record(int items, long bytes, int calls) {
            if (calls > 0) ffmCalls.addAndGet(calls);
            if (items > 0) totalItems.addAndGet(items);
            if (bytes > 0L) totalBytes.addAndGet(bytes);
        }

        public long ffmCalls() {
            return ffmCalls.get();
        }

        public long totalItems() {
            return totalItems.get();
        }

        public long totalBytes() {
            return totalBytes.get();
        }

        public double avgBytesPerCall() {
            long c = ffmCalls.get();
            return c > 0L ? (double) totalBytes.get() / (double) c : 0.0;
        }

        public double avgItemsPerCall() {
            long c = ffmCalls.get();
            return c > 0L ? (double) totalItems.get() / (double) c : 0.0;
        }
    }
}
