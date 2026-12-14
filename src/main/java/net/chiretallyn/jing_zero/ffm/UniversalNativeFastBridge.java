package net.chiretallyn.jing_zero.ffm;

import net.chiretallyn.glfw.GlfwLoader;
import net.chiretallyn.nvtx.NvtxLoader;
import net.chiretallyn.sdl.SdlLoader;
import net.chiretallyn.zstd.ZstdLoader;

import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;

/**
 * <h1>UniversalNativeFastBridge</h1>
 * Lazy-holder HotSpot C2-Inlined Panama FFM Fast-Paths across JingZero's non-Vulkan native libraries
 * (<b>GLFW 3.4, SDL 3, Zstandard 1.5, NVIDIA NVTX 3</b>), strictly governed by {@link FfmSafetyTier}
 * (Levels 1..15) and {@link FfmCallBatchRegistry} fixed call-count vs data-per-call thresholds.
 * <p>
 * Each native library lives in its own isolated static holder class so invoking one library never
 * loads or initializes unrelated native DLLs/SOs. Every handle is {@code static final} and bound
 * through {@link FfmFastHandleBinder}, allowing C2 JIT to constant-fold the native jump target with
 * zero {@code MemorySegment} boxing.
 */
public final class UniversalNativeFastBridge {

    private static final long ZSTD_CRITICAL_MAX_BYTES =
            FfmCallBatchRegistry.getInstance()
                    .getProfile(FfmCallBatchRegistry.CallKind.ZSTD_CHUNK_COMPRESS)
                    .maxBytesPerBatch();

    private UniversalNativeFastBridge() {
    }

    public static boolean isGlfwFastAvailable() {
        return GlfwHolder.MH_GET_KEY != null;
    }

    public static int glfwGetKey(long windowHandle, int key) {
        if (windowHandle == 0L || GlfwHolder.MH_GET_KEY == null) return 0;
        try {
            FfmCallBatchRegistry.getInstance().recordCall(FfmCallBatchRegistry.CallKind.GLFW_INPUT_LEAF_STATE, 1, 12L, 1);
            return (int) GlfwHolder.MH_GET_KEY.invokeExact(windowHandle, key);
        } catch (Throwable t) {
            return 0;
        }
    }

    public static int glfwGetMouseButton(long windowHandle, int button) {
        if (windowHandle == 0L || GlfwHolder.MH_GET_MOUSE_BUTTON == null) return 0;
        try {
            FfmCallBatchRegistry.getInstance().recordCall(FfmCallBatchRegistry.CallKind.GLFW_INPUT_LEAF_STATE, 1, 12L, 1);
            return (int) GlfwHolder.MH_GET_MOUSE_BUTTON.invokeExact(windowHandle, button);
        } catch (Throwable t) {
            return 0;
        }
    }

    public static double glfwGetTime() {
        if (GlfwHolder.MH_GET_TIME == null) return System.nanoTime() * 1e-9;
        try {
            return (double) GlfwHolder.MH_GET_TIME.invokeExact();
        } catch (Throwable t) {
            return System.nanoTime() * 1e-9;
        }
    }

    public static boolean glfwWindowShouldClose(long windowHandle) {
        if (windowHandle == 0L || GlfwHolder.MH_WINDOW_SHOULD_CLOSE == null) return false;
        try {
            return ((int) GlfwHolder.MH_WINDOW_SHOULD_CLOSE.invokeExact(windowHandle)) != 0;
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean isSdlFastAvailable() {
        return SdlHolder.MH_GET_TICKS_NS != null;
    }

    public static long sdlGetTicksNs() {
        if (SdlHolder.MH_GET_TICKS_NS == null) return System.nanoTime();
        try {
            return (long) SdlHolder.MH_GET_TICKS_NS.invokeExact();
        } catch (Throwable t) {
            return System.nanoTime();
        }
    }

    public static short sdlGetGamepadAxis(long gamepadPtr, int axis) {
        if (gamepadPtr == 0L || SdlHolder.MH_GET_GAMEPAD_AXIS == null) return 0;
        try {
            FfmCallBatchRegistry.getInstance().recordCall(FfmCallBatchRegistry.CallKind.SDL_INPUT_LEAF_STATE, 1, 12L, 1);
            return (short) SdlHolder.MH_GET_GAMEPAD_AXIS.invokeExact(gamepadPtr, axis);
        } catch (Throwable t) {
            return 0;
        }
    }

    public static boolean sdlGetGamepadButton(long gamepadPtr, int button) {
        if (gamepadPtr == 0L || SdlHolder.MH_GET_GAMEPAD_BUTTON == null) return false;
        try {
            FfmCallBatchRegistry.getInstance().recordCall(FfmCallBatchRegistry.CallKind.SDL_INPUT_LEAF_STATE, 1, 12L, 1);
            return ((byte) SdlHolder.MH_GET_GAMEPAD_BUTTON.invokeExact(gamepadPtr, button)) != 0;
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean isZstdFastAvailable() {
        return ZstdHolder.MH_COMPRESS_CRITICAL != null && ZstdHolder.MH_DECOMPRESS_CRITICAL != null;
    }

    public static long zstdCompressBound(long srcSize) {
        if (ZstdHolder.MH_COMPRESS_BOUND == null) return srcSize + (srcSize >>> 8) + 128L;
        try {
            return (long) ZstdHolder.MH_COMPRESS_BOUND.invokeExact(srcSize);
        } catch (Throwable t) {
            return srcSize + (srcSize >>> 8) + 128L;
        }
    }

    public static boolean zstdIsError(long code) {
        if (ZstdHolder.MH_IS_ERROR == null) return code < 0L;
        try {
            return ((int) ZstdHolder.MH_IS_ERROR.invokeExact(code)) != 0;
        } catch (Throwable t) {
            return true;
        }
    }

    public static long zstdGetFrameContentSize(long srcAddr, long srcSize) {
        if (srcAddr == 0L || ZstdHolder.MH_GET_FRAME_CONTENT_SIZE == null) return -1L;
        try {
            return (long) ZstdHolder.MH_GET_FRAME_CONTENT_SIZE.invokeExact(srcAddr, srcSize);
        } catch (Throwable t) {
            return -1L;
        }
    }

    /**
     * Automatically selects Tier 6 {@code critical(false)} for bounded chunks (&le; 256 KB &amp; level &le; 6)
     * and Tier 15 safepoint-enabled downcall for larger or ultra-high-level packs so Shenandoah GC TTSP stays &lt; 250&mu;s!
     */
    public static long zstdCompressOffHeap(long dstAddr, long dstCap, long srcAddr, long srcSize, int level) {
        boolean useCritical = srcSize <= ZSTD_CRITICAL_MAX_BYTES && level <= 6
                && ZstdHolder.MH_COMPRESS_CRITICAL != null;
        MethodHandle mh = useCritical ? ZstdHolder.MH_COMPRESS_CRITICAL : ZstdHolder.MH_COMPRESS_SAFEPOINT;
        if (mh == null) return -1L;
        try {
            long written = (long) mh.invokeExact(dstAddr, dstCap, srcAddr, srcSize, level);
            FfmCallBatchRegistry.getInstance().recordCall(
                    useCritical ? FfmCallBatchRegistry.CallKind.ZSTD_CHUNK_COMPRESS
                            : FfmCallBatchRegistry.CallKind.ZSTD_BULK_SOLID_PACK,
                    1, srcSize, 1);
            return written;
        } catch (Throwable t) {
            return -1L;
        }
    }

    public static long zstdDecompressOffHeap(long dstAddr, long dstCap, long srcAddr, long srcSize) {
        boolean useCritical = dstCap <= ZSTD_CRITICAL_MAX_BYTES && ZstdHolder.MH_DECOMPRESS_CRITICAL != null;
        MethodHandle mh = useCritical ? ZstdHolder.MH_DECOMPRESS_CRITICAL : ZstdHolder.MH_DECOMPRESS_SAFEPOINT;
        if (mh == null) return -1L;
        try {
            long read = (long) mh.invokeExact(dstAddr, dstCap, srcAddr, srcSize);
            FfmCallBatchRegistry.getInstance().recordCall(
                    useCritical ? FfmCallBatchRegistry.CallKind.ZSTD_CHUNK_COMPRESS
                            : FfmCallBatchRegistry.CallKind.ZSTD_BULK_SOLID_PACK,
                    1, Math.max(srcSize, read > 0L ? read : 0L), 1);
            return read;
        } catch (Throwable t) {
            return -1L;
        }
    }

    public static boolean isNvtxFastAvailable() {
        return NvtxHolder.MH_RANGE_PUSH_A != null && NvtxHolder.MH_RANGE_POP != null;
    }

    public static void nvtxPushAscii(long cStrAddr) {
        if (cStrAddr == 0L || NvtxHolder.MH_RANGE_PUSH_A == null) return;
        try {
            int ignored = (int) NvtxHolder.MH_RANGE_PUSH_A.invokeExact(cStrAddr);
            FfmCallBatchRegistry.getInstance().recordCall(FfmCallBatchRegistry.CallKind.NVTX_RANGE_MARKER, 1, 64L, 1);
        } catch (Throwable ignored) {
        }
    }

    public static void nvtxPop() {
        if (NvtxHolder.MH_RANGE_POP == null) return;
        try {
            int ignored = (int) NvtxHolder.MH_RANGE_POP.invokeExact();
        } catch (Throwable ignored) {
        }
    }

    // =========================================================================
    // 1. GLFW 3.4 — Tier 1 Leaf Critical Handles (zero safepoint, zero box)
    // =========================================================================
    private static final class GlfwHolder {
        static final MethodHandle MH_GET_KEY;
        static final MethodHandle MH_GET_MOUSE_BUTTON;
        static final MethodHandle MH_GET_TIME;
        static final MethodHandle MH_WINDOW_SHOULD_CLOSE;

        static {
            SymbolLookup lk = null;
            try {
                GlfwLoader.ensureLoaded();
                if (GlfwLoader.isLoaded()) {
                    lk = GlfwLoader.getLookup();
                }
            } catch (Throwable ignored) {
            }
            MH_GET_KEY = FfmFastHandleBinder.bindOrNull(lk, "glfwGetKey",
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT),
                    FfmSafetyTier.TIER_01_LEAF_REGISTER);
            MH_GET_MOUSE_BUTTON = FfmFastHandleBinder.bindOrNull(lk, "glfwGetMouseButton",
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT),
                    FfmSafetyTier.TIER_01_LEAF_REGISTER);
            MH_GET_TIME = FfmFastHandleBinder.bindOrNull(lk, "glfwGetTime",
                    FunctionDescriptor.of(ValueLayout.JAVA_DOUBLE),
                    FfmSafetyTier.TIER_01_LEAF_REGISTER);
            MH_WINDOW_SHOULD_CLOSE = FfmFastHandleBinder.bindOrNull(lk, "glfwWindowShouldClose",
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG),
                    FfmSafetyTier.TIER_01_LEAF_REGISTER);
        }
    }

    // =========================================================================
    // 2. SDL 3 — Tier 1 Leaf Critical Input / Clock Handles
    // =========================================================================
    private static final class SdlHolder {
        static final MethodHandle MH_GET_TICKS_NS;
        static final MethodHandle MH_GET_GAMEPAD_AXIS;
        static final MethodHandle MH_GET_GAMEPAD_BUTTON;

        static {
            SymbolLookup lk = null;
            try {
                SdlLoader.ensureLoaded();
                if (SdlLoader.isLoaded()) {
                    lk = SdlLoader.getLookup();
                }
            } catch (Throwable ignored) {
            }
            MH_GET_TICKS_NS = FfmFastHandleBinder.bindOrNull(lk, "SDL_GetTicksNS",
                    FunctionDescriptor.of(ValueLayout.JAVA_LONG),
                    FfmSafetyTier.TIER_01_LEAF_REGISTER);
            MH_GET_GAMEPAD_AXIS = FfmFastHandleBinder.bindOrNull(lk, "SDL_GetGamepadAxis",
                    FunctionDescriptor.of(ValueLayout.JAVA_SHORT, ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT),
                    FfmSafetyTier.TIER_01_LEAF_REGISTER);
            MH_GET_GAMEPAD_BUTTON = FfmFastHandleBinder.bindOrNull(lk, "SDL_GetGamepadButton",
                    FunctionDescriptor.of(ValueLayout.JAVA_BYTE, ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT),
                    FfmSafetyTier.TIER_01_LEAF_REGISTER);
        }
    }

    // =========================================================================
    // 3. Zstandard 1.5 — Tier 1 Leaf + Tier 6 Bounded Chunk Critical / Tier 15 Bulk
    // =========================================================================
    private static final class ZstdHolder {
        static final MethodHandle MH_COMPRESS_BOUND;
        static final MethodHandle MH_IS_ERROR;
        static final MethodHandle MH_GET_FRAME_CONTENT_SIZE;
        static final MethodHandle MH_COMPRESS_CRITICAL;
        static final MethodHandle MH_COMPRESS_SAFEPOINT;
        static final MethodHandle MH_DECOMPRESS_CRITICAL;
        static final MethodHandle MH_DECOMPRESS_SAFEPOINT;

        static {
            SymbolLookup lk = null;
            try {
                ZstdLoader.ensureLoaded();
                if (ZstdLoader.isLoaded()) {
                    lk = ZstdLoader.getLookup();
                }
            } catch (Throwable ignored) {
            }
            MH_COMPRESS_BOUND = FfmFastHandleBinder.bindOrNull(lk, "ZSTD_compressBound",
                    FunctionDescriptor.of(ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG),
                    FfmSafetyTier.TIER_01_LEAF_REGISTER);
            MH_IS_ERROR = FfmFastHandleBinder.bindOrNull(lk, "ZSTD_isError",
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG),
                    FfmSafetyTier.TIER_01_LEAF_REGISTER);
            MH_GET_FRAME_CONTENT_SIZE = FfmFastHandleBinder.bindOrNull(lk, "ZSTD_getFrameContentSize",
                    FunctionDescriptor.of(ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG),
                    FfmSafetyTier.TIER_01_LEAF_REGISTER);

            FunctionDescriptor compDesc = FunctionDescriptor.of(
                    ValueLayout.JAVA_LONG,
                    ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG,
                    ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT);
            MH_COMPRESS_CRITICAL = FfmFastHandleBinder.bindOrNull(lk, "ZSTD_compress", compDesc,
                    FfmSafetyTier.TIER_06_BATCH_DMA_CODEC);
            MH_COMPRESS_SAFEPOINT = FfmFastHandleBinder.bindOrNull(lk, "ZSTD_compress", compDesc,
                    FfmSafetyTier.TIER_15_EXTERNAL_IO_INIT);

            FunctionDescriptor decompDesc = FunctionDescriptor.of(
                    ValueLayout.JAVA_LONG,
                    ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG,
                    ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG);
            MH_DECOMPRESS_CRITICAL = FfmFastHandleBinder.bindOrNull(lk, "ZSTD_decompress", decompDesc,
                    FfmSafetyTier.TIER_06_BATCH_DMA_CODEC);
            MH_DECOMPRESS_SAFEPOINT = FfmFastHandleBinder.bindOrNull(lk, "ZSTD_decompress", decompDesc,
                    FfmSafetyTier.TIER_15_EXTERNAL_IO_INIT);
        }
    }

    // =========================================================================
    // 4. NVIDIA NVTX 3 — Tier 3 Zero-Overhead Profiling Markers
    // =========================================================================
    private static final class NvtxHolder {
        static final MethodHandle MH_RANGE_PUSH_A;
        static final MethodHandle MH_RANGE_POP;

        static {
            SymbolLookup lk = null;
            try {
                if (NvtxLoader.isLoaded()) {
                    lk = NvtxLoader.getLookup();
                }
            } catch (Throwable ignored) {
            }
            MH_RANGE_PUSH_A = FfmFastHandleBinder.bindOrNull(lk, "nvtxRangePushA",
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG),
                    FfmSafetyTier.TIER_03_CMD_RECORD_ICD);
            MH_RANGE_POP = FfmFastHandleBinder.bindOrNull(lk, "nvtxRangePop",
                    FunctionDescriptor.of(ValueLayout.JAVA_INT),
                    FfmSafetyTier.TIER_03_CMD_RECORD_ICD);
        }
    }
}
