package net.chiretallyn.jing_zero.ffm;

import net.chiretallyn.glfw.GlfwLoader;
import net.chiretallyn.nvtx.NvtxLoader;
import net.chiretallyn.sdl.SdlLoader;
import net.chiretallyn.zstd.Zstd;
import net.chiretallyn.zstd.ZstdLoader;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.lang.ref.Cleaner;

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

    // =========================================================================
    // 3. Zstandard 1.5 — Tier 1 Leaf + Tier 6 Bounded Chunk Critical / Tier 15 Bulk + ThreadLocal CCtx/DCtx
    // =========================================================================
    public static final int ZSTD_ULTRA_LONG_WINDOW_LOG = 29; // --long=29 (512 MB window for solid L22 exit packs)
    private static final Cleaner ZSTD_CLEANER = Cleaner.create();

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

    public static boolean isZstdCtxAvailable() {
        return ZstdHolder.MH_COMPRESS_CCTX_CRITICAL != null && ZstdHolder.MH_DECOMPRESS_DCTX_CRITICAL != null;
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

    public static long zstdFindFrameCompressedSize(long srcAddr, long srcSize) {
        if (srcAddr == 0L || ZstdHolder.MH_FIND_FRAME_COMPRESSED_SIZE == null) return -1L;
        try {
            return (long) ZstdHolder.MH_FIND_FRAME_COMPRESSED_SIZE.invokeExact(srcAddr, srcSize);
        } catch (Throwable t) {
            return -1L;
        }
    }

    /**
     * Compresses {@code raw} with reusable thread-local {@code ZSTD_CCtx}, enabling native XXH32
     * content frame checksum ({@code ZSTD_c_checksumFlag = 1}) and Tier 6 critical FFM execution for bounded chunks.
     *
     * @return compressed bytes, or {@code null} if fast context bridge is unavailable
     */
    public static byte[] zstdCompressVerified(byte[] raw, int level) {
        if (raw == null || !isZstdFastAvailable()) return null;
        int lvl = Math.max(1, Math.min(22, level));
        long bound = zstdCompressBound(raw.length);
        ZstdThreadContext ctx = ZstdHolder.THREAD_CTX.get();
        boolean useReusableScratch = raw.length <= ZSTD_CRITICAL_MAX_BYTES
                && bound <= ZstdThreadContext.SCRATCH_BYTES
                && ctx.cctxAddr != 0L
                && ZstdHolder.MH_CCTX_SET_PARAM != null
                && ZstdHolder.MH_COMPRESS2_CRITICAL != null;

        if (useReusableScratch) {
            try {
                if (raw.length > 0) {
                    MemorySegment.copy(raw, 0, ctx.inScratch, ValueLayout.JAVA_BYTE, 0L, raw.length);
                }
                int clampedWLog = (raw.length <= 1_048_576)
                        ? Math.max(12, Math.min(20, 32 - Integer.numberOfLeadingZeros(Math.max(4096, raw.length - 1))))
                        : 0;
                long r1 = (long) ZstdHolder.MH_CCTX_SET_PARAM.invokeExact(
                        ctx.cctxAddr, Zstd.ZSTD_c_compressionLevel(), lvl);
                long rW = (long) ZstdHolder.MH_CCTX_SET_PARAM.invokeExact(
                        ctx.cctxAddr, Zstd.ZSTD_c_windowLog(), clampedWLog);
                long r2 = (long) ZstdHolder.MH_CCTX_SET_PARAM.invokeExact(
                        ctx.cctxAddr, Zstd.ZSTD_c_checksumFlag(), 1);
                long written;
                if (!zstdIsError(r1) && !zstdIsError(rW) && !zstdIsError(r2)) {
                    boolean useCritical = lvl <= 6;
                    MethodHandle mh2 = useCritical ? ZstdHolder.MH_COMPRESS2_CRITICAL : ZstdHolder.MH_COMPRESS2_SAFEPOINT;
                    written = (long) mh2.invokeExact(
                            ctx.cctxAddr, ctx.outScratch.address(), ctx.outScratch.byteSize(),
                            ctx.inScratch.address(), (long) raw.length);
                    FfmCallBatchRegistry.getInstance().recordCall(
                            useCritical ? FfmCallBatchRegistry.CallKind.ZSTD_CHUNK_COMPRESS
                                    : FfmCallBatchRegistry.CallKind.ZSTD_BULK_SOLID_PACK,
                            1, raw.length, 1);
                } else {
                    written = zstdCompressOffHeap(ctx.outScratch.address(), ctx.outScratch.byteSize(),
                            ctx.inScratch.address(), raw.length, lvl);
                }
                if (zstdIsError(written) || written < 0L || written > Integer.MAX_VALUE) {
                    return null;
                }
                byte[] out = new byte[(int) written];
                MemorySegment.copy(ctx.outScratch, ValueLayout.JAVA_BYTE, 0L, out, 0, (int) written);
                return out;
            } catch (Throwable t) {
                return null;
            }
        }

        try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
            MemorySegment srcSeg = arena.allocate(Math.max(1L, raw.length));
            if (raw.length > 0) {
                MemorySegment.copy(raw, 0, srcSeg, ValueLayout.JAVA_BYTE, 0L, raw.length);
            }
            MemorySegment dstSeg = arena.allocate(Math.max(16L, bound));
            long written = -1L;
            if (ctx.cctxAddr != 0L && ZstdHolder.MH_CCTX_SET_PARAM != null && ZstdHolder.MH_COMPRESS2_SAFEPOINT != null) {
                int clampedWLog = (raw.length <= 1_048_576)
                        ? Math.max(12, Math.min(20, 32 - Integer.numberOfLeadingZeros(Math.max(4096, raw.length - 1))))
                        : (raw.length <= 16_777_216 ? 24 : 0);
                long r1 = (long) ZstdHolder.MH_CCTX_SET_PARAM.invokeExact(
                        ctx.cctxAddr, Zstd.ZSTD_c_compressionLevel(), lvl);
                long rW = (long) ZstdHolder.MH_CCTX_SET_PARAM.invokeExact(
                        ctx.cctxAddr, Zstd.ZSTD_c_windowLog(), clampedWLog);
                long rLdm = (long) ZstdHolder.MH_CCTX_SET_PARAM.invokeExact(
                        ctx.cctxAddr, Zstd.ZSTD_c_enableLongDistanceMatching(), 0);
                long r2 = (long) ZstdHolder.MH_CCTX_SET_PARAM.invokeExact(
                        ctx.cctxAddr, Zstd.ZSTD_c_checksumFlag(), 1);
                if (!zstdIsError(r1) && !zstdIsError(rW) && !zstdIsError(rLdm) && !zstdIsError(r2)) {
                    written = (long) ZstdHolder.MH_COMPRESS2_SAFEPOINT.invokeExact(
                            ctx.cctxAddr, dstSeg.address(), dstSeg.byteSize(), srcSeg.address(), (long) raw.length);
                    FfmCallBatchRegistry.getInstance().recordCall(
                            FfmCallBatchRegistry.CallKind.ZSTD_BULK_SOLID_PACK, 1, raw.length, 1);
                }
            }
            if (written < 0L || zstdIsError(written)) {
                written = zstdCompressOffHeap(dstSeg.address(), dstSeg.byteSize(), srcSeg.address(), raw.length, lvl);
            }
            if (zstdIsError(written) || written < 0L || written > Integer.MAX_VALUE) {
                return null;
            }
            byte[] out = new byte[(int) written];
            MemorySegment.copy(dstSeg, ValueLayout.JAVA_BYTE, 0L, out, 0, (int) written);
            return out;
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * Compresses a solid world archive using Zstandard {@code --ultra --long=29}
     * ({@code ZSTD_c_compressionLevel}, {@code ZSTD_c_windowLog = 29} [512 MB],
     * {@code ZSTD_c_enableLongDistanceMatching = 1}, {@code ZSTD_c_checksumFlag = 1})
     * via safepoint-enabled {@code ZSTD_compress2} so Generational Shenandoah TTSP remains bounded.
     * Resets {@code windowLog} and LDM back to default on the thread-local {@code ZSTD_CCtx} in {@code finally}.
     */
    public static byte[] zstdCompressUltraLong29(byte[] raw, int level) {
        if (raw == null || !isZstdFastAvailable()) return null;
        int lvl = Math.max(1, Math.min(22, level));
        long bound = zstdCompressBound(raw.length);
        ZstdThreadContext ctx = ZstdHolder.THREAD_CTX.get();
        if (ctx.cctxAddr == 0L || ZstdHolder.MH_CCTX_SET_PARAM == null || ZstdHolder.MH_COMPRESS2_SAFEPOINT == null) {
            return zstdCompressVerified(raw, lvl);
        }
        try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
            MemorySegment srcSeg = arena.allocate(Math.max(1L, raw.length));
            if (raw.length > 0) {
                MemorySegment.copy(raw, 0, srcSeg, ValueLayout.JAVA_BYTE, 0L, raw.length);
            }
            MemorySegment dstSeg = arena.allocate(Math.max(16L, bound));
            long rLvl = (long) ZstdHolder.MH_CCTX_SET_PARAM.invokeExact(
                    ctx.cctxAddr, Zstd.ZSTD_c_compressionLevel(), lvl);
            long rWLog = (long) ZstdHolder.MH_CCTX_SET_PARAM.invokeExact(
                    ctx.cctxAddr, Zstd.ZSTD_c_windowLog(), ZSTD_ULTRA_LONG_WINDOW_LOG);
            long rLdm = (long) ZstdHolder.MH_CCTX_SET_PARAM.invokeExact(
                    ctx.cctxAddr, Zstd.ZSTD_c_enableLongDistanceMatching(), 1);
            long rChk = (long) ZstdHolder.MH_CCTX_SET_PARAM.invokeExact(
                    ctx.cctxAddr, Zstd.ZSTD_c_checksumFlag(), 1);
            if (zstdIsError(rLvl) || zstdIsError(rWLog) || zstdIsError(rLdm) || zstdIsError(rChk)) {
                return zstdCompressVerified(raw, lvl);
            }
            long written = (long) ZstdHolder.MH_COMPRESS2_SAFEPOINT.invokeExact(
                    ctx.cctxAddr, dstSeg.address(), dstSeg.byteSize(), srcSeg.address(), (long) raw.length);
            FfmCallBatchRegistry.getInstance().recordCall(
                    FfmCallBatchRegistry.CallKind.ZSTD_BULK_SOLID_PACK, 1, raw.length, 1);
            if (zstdIsError(written) || written < 0L || written > Integer.MAX_VALUE) {
                return null;
            }
            byte[] out = new byte[(int) written];
            MemorySegment.copy(dstSeg, ValueLayout.JAVA_BYTE, 0L, out, 0, (int) written);
            return out;
        } catch (Throwable t) {
            return null;
        } finally {
            try {
                long ignored1 = (long) ZstdHolder.MH_CCTX_SET_PARAM.invokeExact(
                        ctx.cctxAddr, Zstd.ZSTD_c_enableLongDistanceMatching(), 0);
                long ignored2 = (long) ZstdHolder.MH_CCTX_SET_PARAM.invokeExact(
                        ctx.cctxAddr, Zstd.ZSTD_c_windowLog(), 0);
            } catch (Throwable ignored) {
            }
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

    /**
     * Decompresses and strictly verifies a Zstd frame (checks Zstd magic {@code 0xFD2FB528},
     * native frame size metadata, and libzstd content checksum when embedded) using reusable {@code ZSTD_DCtx}.
     *
     * @return decompressed bytes of exact {@code expectedRawLen}, or throws {@link IllegalStateException} on corrupt frame
     */
    public static byte[] zstdDecompressVerified(byte[] compressed, int expectedRawLen) {
        if (compressed == null || expectedRawLen < 0 || !isZstdFastAvailable()) {
            return null;
        }
        if (compressed.length < 4
                || (compressed[0] & 0xFF) != 0x28
                || (compressed[1] & 0xFF) != 0xB5
                || (compressed[2] & 0xFF) != 0x2F
                || (compressed[3] & 0xFF) != 0xFD) {
            throw new IllegalStateException("Invalid Zstd frame magic header");
        }
        if (expectedRawLen == 0) {
            return new byte[0];
        }

        ZstdThreadContext ctx = ZstdHolder.THREAD_CTX.get();
        boolean useReusableScratch = compressed.length <= ctx.inScratch.byteSize()
                && expectedRawLen <= ctx.outScratch.byteSize()
                && ctx.dctxAddr != 0L
                && ZstdHolder.MH_DECOMPRESS_DCTX_CRITICAL != null;

        if (useReusableScratch) {
            try {
                MemorySegment.copy(compressed, 0, ctx.inScratch, ValueLayout.JAVA_BYTE, 0L, compressed.length);
                long frameContentSize = zstdGetFrameContentSize(ctx.inScratch.address(), compressed.length);
                if (frameContentSize >= 0L && frameContentSize != expectedRawLen) {
                    throw new IllegalStateException("Zstd frame contentSize mismatch: frame="
                            + frameContentSize + " expected=" + expectedRawLen);
                }
                long decomp = (long) ZstdHolder.MH_DECOMPRESS_DCTX_CRITICAL.invokeExact(
                        ctx.dctxAddr, ctx.outScratch.address(), (long) expectedRawLen,
                        ctx.inScratch.address(), (long) compressed.length);
                FfmCallBatchRegistry.getInstance().recordCall(
                        FfmCallBatchRegistry.CallKind.ZSTD_CHUNK_COMPRESS, 1, expectedRawLen, 1);
                if (zstdIsError(decomp) || decomp != expectedRawLen) {
                    throw new IllegalStateException("ZSTD_decompressDCtx failed: code=" + decomp + " expected=" + expectedRawLen);
                }
                byte[] out = new byte[expectedRawLen];
                MemorySegment.copy(ctx.outScratch, ValueLayout.JAVA_BYTE, 0L, out, 0, expectedRawLen);
                return out;
            } catch (IllegalStateException ise) {
                throw ise;
            } catch (Throwable t) {
                throw new IllegalStateException("ZSTD_decompressDCtx threw: " + t.getMessage(), t);
            }
        }

        try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
            MemorySegment srcSeg = arena.allocate(Math.max(1L, compressed.length));
            MemorySegment.copy(compressed, 0, srcSeg, ValueLayout.JAVA_BYTE, 0L, compressed.length);
            long frameContentSize = zstdGetFrameContentSize(srcSeg.address(), compressed.length);
            if (frameContentSize >= 0L && frameContentSize != expectedRawLen) {
                throw new IllegalStateException("Zstd frame contentSize mismatch: frame="
                        + frameContentSize + " expected=" + expectedRawLen);
            }
            MemorySegment dstSeg = arena.allocate(expectedRawLen);
            long decomp;
            if (ctx.dctxAddr != 0L && ZstdHolder.MH_DECOMPRESS_DCTX_SAFEPOINT != null) {
                if (ZstdHolder.MH_DCTX_SET_PARAM != null) {
                    long ignoredW = (long) ZstdHolder.MH_DCTX_SET_PARAM.invokeExact(
                            ctx.dctxAddr, Zstd.ZSTD_d_windowLogMax(), ZSTD_ULTRA_LONG_WINDOW_LOG);
                }
                decomp = (long) ZstdHolder.MH_DECOMPRESS_DCTX_SAFEPOINT.invokeExact(
                        ctx.dctxAddr, dstSeg.address(), (long) expectedRawLen,
                        srcSeg.address(), (long) compressed.length);
                FfmCallBatchRegistry.getInstance().recordCall(
                        FfmCallBatchRegistry.CallKind.ZSTD_BULK_SOLID_PACK, 1, expectedRawLen, 1);
            } else {
                decomp = zstdDecompressOffHeap(dstSeg.address(), expectedRawLen, srcSeg.address(), compressed.length);
            }
            if (zstdIsError(decomp) || decomp != expectedRawLen) {
                throw new IllegalStateException("ZSTD_decompress failed: code=" + decomp + " expected=" + expectedRawLen);
            }
            byte[] out = new byte[expectedRawLen];
            MemorySegment.copy(dstSeg, ValueLayout.JAVA_BYTE, 0L, out, 0, expectedRawLen);
            return out;
        } catch (IllegalStateException ise) {
            throw ise;
        } catch (Throwable t) {
            throw new IllegalStateException("Zstd decompress threw: " + t.getMessage(), t);
        }
    }

    private static final class ZstdThreadContext {
        static final int SCRATCH_BYTES = 262_144;
        final Arena sharedArena = net.chiretallyn.jing_zero.memory.TbbArena.ofShared();
        final MemorySegment inScratch;
        final MemorySegment outScratch;
        final long cctxAddr;
        final long dctxAddr;

        ZstdThreadContext() {
            this.inScratch = sharedArena.allocate(SCRATCH_BYTES + 4096);
            this.outScratch = sharedArena.allocate(SCRATCH_BYTES + 4096);
            long cc = 0L;
            long dc = 0L;
            if (ZstdHolder.MH_CREATE_CCTX != null) {
                try {
                    cc = (long) ZstdHolder.MH_CREATE_CCTX.invokeExact();
                } catch (Throwable ignored) {
                }
            }
            if (ZstdHolder.MH_CREATE_DCTX != null) {
                try {
                    dc = (long) ZstdHolder.MH_CREATE_DCTX.invokeExact();
                    if (dc != 0L && ZstdHolder.MH_DCTX_SET_PARAM != null) {
                        long ignoredW = (long) ZstdHolder.MH_DCTX_SET_PARAM.invokeExact(
                                dc, Zstd.ZSTD_d_windowLogMax(), ZSTD_ULTRA_LONG_WINDOW_LOG);
                    }
                } catch (Throwable ignored) {
                }
            }
            this.cctxAddr = cc;
            this.dctxAddr = dc;
            final long ccFinal = cc;
            final long dcFinal = dc;
            final Arena arenaFinal = sharedArena;
            ZSTD_CLEANER.register(this, () -> {
                try {
                    arenaFinal.close();
                } catch (Throwable ignored) {
                }
                if (ccFinal != 0L && ZstdHolder.MH_FREE_CCTX != null) {
                    try {
                        long ignored = (long) ZstdHolder.MH_FREE_CCTX.invokeExact(ccFinal);
                    } catch (Throwable ignored) {
                    }
                }
                if (dcFinal != 0L && ZstdHolder.MH_FREE_DCTX != null) {
                    try {
                        long ignored = (long) ZstdHolder.MH_FREE_DCTX.invokeExact(dcFinal);
                    } catch (Throwable ignored) {
                    }
                }
            });
        }
    }

    private static final class ZstdHolder {
        static final MethodHandle MH_COMPRESS_BOUND;
        static final MethodHandle MH_IS_ERROR;
        static final MethodHandle MH_GET_FRAME_CONTENT_SIZE;
        static final MethodHandle MH_FIND_FRAME_COMPRESSED_SIZE;
        static final MethodHandle MH_COMPRESS_CRITICAL;
        static final MethodHandle MH_COMPRESS_SAFEPOINT;
        static final MethodHandle MH_DECOMPRESS_CRITICAL;
        static final MethodHandle MH_DECOMPRESS_SAFEPOINT;
        static final MethodHandle MH_CREATE_CCTX;
        static final MethodHandle MH_FREE_CCTX;
        static final MethodHandle MH_CREATE_DCTX;
        static final MethodHandle MH_FREE_DCTX;
        static final MethodHandle MH_CCTX_SET_PARAM;
        static final MethodHandle MH_DCTX_SET_PARAM;
        static final MethodHandle MH_COMPRESS2_CRITICAL;
        static final MethodHandle MH_COMPRESS2_SAFEPOINT;
        static final MethodHandle MH_COMPRESS_CCTX_CRITICAL;
        static final MethodHandle MH_COMPRESS_CCTX_SAFEPOINT;
        static final MethodHandle MH_DECOMPRESS_DCTX_CRITICAL;
        static final MethodHandle MH_DECOMPRESS_DCTX_SAFEPOINT;
        static final ThreadLocal<ZstdThreadContext> THREAD_CTX = ThreadLocal.withInitial(ZstdThreadContext::new);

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
            MH_FIND_FRAME_COMPRESSED_SIZE = FfmFastHandleBinder.bindOrNull(lk, "ZSTD_findFrameCompressedSize",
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

            MH_CREATE_CCTX = FfmFastHandleBinder.bindOrNull(lk, "ZSTD_createCCtx",
                    FunctionDescriptor.of(ValueLayout.JAVA_LONG), FfmSafetyTier.TIER_15_EXTERNAL_IO_INIT);
            MH_FREE_CCTX = FfmFastHandleBinder.bindOrNull(lk, "ZSTD_freeCCtx",
                    FunctionDescriptor.of(ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG), FfmSafetyTier.TIER_15_EXTERNAL_IO_INIT);
            MH_CREATE_DCTX = FfmFastHandleBinder.bindOrNull(lk, "ZSTD_createDCtx",
                    FunctionDescriptor.of(ValueLayout.JAVA_LONG), FfmSafetyTier.TIER_15_EXTERNAL_IO_INIT);
            MH_FREE_DCTX = FfmFastHandleBinder.bindOrNull(lk, "ZSTD_freeDCtx",
                    FunctionDescriptor.of(ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG), FfmSafetyTier.TIER_15_EXTERNAL_IO_INIT);
            MH_CCTX_SET_PARAM = FfmFastHandleBinder.bindOrNull(lk, "ZSTD_CCtx_setParameter",
                    FunctionDescriptor.of(ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT),
                    FfmSafetyTier.TIER_01_LEAF_REGISTER);
            MH_DCTX_SET_PARAM = FfmFastHandleBinder.bindOrNull(lk, "ZSTD_DCtx_setParameter",
                    FunctionDescriptor.of(ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT),
                    FfmSafetyTier.TIER_01_LEAF_REGISTER);

            FunctionDescriptor comp2Desc = FunctionDescriptor.of(
                    ValueLayout.JAVA_LONG,
                    ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG,
                    ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG);
            MH_COMPRESS2_CRITICAL = FfmFastHandleBinder.bindOrNull(lk, "ZSTD_compress2", comp2Desc,
                    FfmSafetyTier.TIER_06_BATCH_DMA_CODEC);
            MH_COMPRESS2_SAFEPOINT = FfmFastHandleBinder.bindOrNull(lk, "ZSTD_compress2", comp2Desc,
                    FfmSafetyTier.TIER_15_EXTERNAL_IO_INIT);

            FunctionDescriptor compCCtxDesc = FunctionDescriptor.of(
                    ValueLayout.JAVA_LONG,
                    ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG,
                    ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT);
            MH_COMPRESS_CCTX_CRITICAL = FfmFastHandleBinder.bindOrNull(lk, "ZSTD_compressCCtx", compCCtxDesc,
                    FfmSafetyTier.TIER_06_BATCH_DMA_CODEC);
            MH_COMPRESS_CCTX_SAFEPOINT = FfmFastHandleBinder.bindOrNull(lk, "ZSTD_compressCCtx", compCCtxDesc,
                    FfmSafetyTier.TIER_15_EXTERNAL_IO_INIT);

            FunctionDescriptor decompDCtxDesc = FunctionDescriptor.of(
                    ValueLayout.JAVA_LONG,
                    ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG,
                    ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG);
            MH_DECOMPRESS_DCTX_CRITICAL = FfmFastHandleBinder.bindOrNull(lk, "ZSTD_decompressDCtx", decompDCtxDesc,
                    FfmSafetyTier.TIER_06_BATCH_DMA_CODEC);
            MH_DECOMPRESS_DCTX_SAFEPOINT = FfmFastHandleBinder.bindOrNull(lk, "ZSTD_decompressDCtx", decompDCtxDesc,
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
