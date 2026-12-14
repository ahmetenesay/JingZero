package net.chiretallyn.jing_zero.math;

import jdk.incubator.vector.FloatVector;
import jdk.incubator.vector.IntVector;
import jdk.incubator.vector.VectorOperators;
import jdk.incubator.vector.VectorSpecies;
import net.chiretallyn.jing_zero.threading.TbbParallel;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.ByteOrder;

/**
 * <h1>GpuDataVectorAccelerator</h1>
 * Unified <b>Intel oneTBB + Intel oneMKL + Java Vector API ({@code jdk.incubator.vector})</b>
 * CPU-to-GPU data preparation accelerator for JingZero.
 * <p>
 * Eliminates scalar Java bottlenecks across every hot data path feeding Vulkan 1.4:
 * <ul>
 *   <li>SIMD {@link IntVector} index rebasing and quad index generation ({@code VulkanDrawBridge}, {@code VertexBufferMixin})</li>
 *   <li>SIMD {@link IntVector} BGRA/RED/LA/RGB &rarr; RGBA8 texture staging conversion ({@code VulkanTextureManager})</li>
 *   <li>Vectorized + TBB-parallel Blaze3D vertex unpacking with zero-division RGBA8 &rarr; FP32 LUT</li>
 *   <li>Vectorized + TBB-parallel 64-byte {@code VkAccelerationStructureInstanceKHR} TLAS packing ({@code VulkanTLAS})</li>
 *   <li>Vectorized + TBB-parallel vertex normal normalization &amp; AABB bounds ({@code VulkanBLAS}, {@code GpuEntityModelCompiler})</li>
 *   <li>Hybrid Intel oneMKL SGEMM + {@link FloatVector} FMA 4x4 matrix and 3D point batch transforms</li>
 *   <li>Vectorized Arvo near-field AABB culling ({@code DIBSS_Culler})</li>
 * </ul>
 * Automatically switches between single-core SIMD (zero wakeup latency on small batches) and
 * TBB cacheline-aligned multi-core SIMD on large payloads using adaptive thresholds.
 */
public final class GpuDataVectorAccelerator {

    public static final VectorSpecies<Float> FLOAT_SPECIES = AdaptiveVectorLaneSelector.selectFloatSpecies(1024);
    public static final VectorSpecies<Integer> INT_SPECIES = AdaptiveVectorLaneSelector.selectIntSpecies(1024);
    public static final int FLOAT_LANES = FLOAT_SPECIES.length();
    public static final int INT_LANES = INT_SPECIES.length();

    private static final ByteOrder NATIVE_ORDER = ByteOrder.nativeOrder();
    private static final IntVector V_RAMP_128 = IntVector.fromArray(IntVector.SPECIES_128, new int[]{0, 1, 2, 3}, 0);
    private static final IntVector V_STEP_128 = IntVector.broadcast(IntVector.SPECIES_128, 4);
    private static final IntVector V_RAMP;
    private static final IntVector V_LANE_STEP = IntVector.broadcast(INT_SPECIES, INT_LANES);
    // Precomputed exact 0..255 -> [0.0f, 1.0f] LUT (eliminates per-channel int->float + divide)
    private static final float[] U8_TO_F32 = new float[256];
    // Adaptive TBB parallelization thresholds (updated dynamically by VulkanBatchCallScheduler)
    private static volatile int tbbVertexThreshold = 2048;
    private static volatile int tbbIndexThreshold = 8192;
    private static volatile int tbbPixelThreshold = 16384;
    private static volatile int tbbInstanceThreshold = 512;

    static {
        int[] ramp = new int[INT_LANES];
        for (int k = 0; k < INT_LANES; k++) ramp[k] = k;
        V_RAMP = IntVector.fromArray(INT_SPECIES, ramp, 0);
        for (int i = 0; i < 256; i++) {
            U8_TO_F32[i] = i * (1.0f / 255.0f);
        }
    }

    private GpuDataVectorAccelerator() {
    }

    public static void updateAdaptiveThresholds(int vertexThreshold, int indexThreshold,
                                                int pixelThreshold, int instanceThreshold) {
        tbbVertexThreshold = Math.max(256, vertexThreshold);
        tbbIndexThreshold = Math.max(1024, indexThreshold);
        tbbPixelThreshold = Math.max(4096, pixelThreshold);
        tbbInstanceThreshold = Math.max(128, instanceThreshold);
    }

    public static int getTbbVertexThreshold() {
        return tbbVertexThreshold;
    }

    public static int getTbbIndexThreshold() {
        return tbbIndexThreshold;
    }

    public static int getTbbPixelThreshold() {
        return tbbPixelThreshold;
    }

    public static int getTbbInstanceThreshold() {
        return tbbInstanceThreshold;
    }

    private static MemorySegment shareForSyncParallel(MemorySegment seg) {
        if (seg == null || seg.equals(MemorySegment.NULL) || !seg.isNative()) return seg;
        return MemorySegment.ofAddress(seg.address()).reinterpret(seg.byteSize());
    }

    // =========================================================================
    // 1. SIMD + TBB Index Rebasing & Quad Index Generation
    // =========================================================================

    /**
     * Rebases {@code indexCount} uint32 indices by adding {@code baseVertex} using {@link IntVector} SIMD,
     * parallelizing with TBB when {@code indexCount >= tbbIndexThreshold}.
     */
    public static void rebaseIndicesInt32(MemorySegment src, long srcByteOffset,
                                          MemorySegment dst, long dstByteOffset,
                                          int indexCount, int baseVertex) {
        if (indexCount <= 0 || src == null || dst == null) return;
        if (baseVertex == 0) {
            MemorySegment.copy(src, srcByteOffset, dst, dstByteOffset, (long) indexCount * 4L);
            return;
        }
        if (indexCount >= tbbIndexThreshold && src.isNative() && dst.isNative()) {
            MemorySegment rSrc = shareForSyncParallel(src);
            MemorySegment rDst = shareForSyncParallel(dst);
            TbbParallel.parallelForSimdAligned(0, indexCount, (s, e) ->
                    rebaseIndicesInt32Range(rSrc, srcByteOffset, rDst, dstByteOffset, (int) s, (int) e, baseVertex));
        } else {
            rebaseIndicesInt32Range(src, srcByteOffset, dst, dstByteOffset, 0, indexCount, baseVertex);
        }
    }

    private static void rebaseIndicesInt32Range(MemorySegment src, long srcByteOffset,
                                                MemorySegment dst, long dstByteOffset,
                                                int start, int end, int baseVertex) {
        int count = end - start;
        VectorSpecies<Integer> sp = AdaptiveVectorLaneSelector.selectIntSpecies(count);
        IntVector vBase = IntVector.broadcast(sp, baseVertex);
        int lanes = sp.length();
        int i = start;
        int bound = end - lanes;
        for (; i <= bound; i += lanes) {
            long byteOff = (long) i * 4L;
            IntVector v = IntVector.fromMemorySegment(sp, src, srcByteOffset + byteOff, NATIVE_ORDER);
            v.add(vBase).intoMemorySegment(dst, dstByteOffset + byteOff, NATIVE_ORDER);
        }
        for (; i < end; i++) {
            long byteOff = (long) i * 4L;
            int val = src.get(ValueLayout.JAVA_INT_UNALIGNED, srcByteOffset + byteOff);
            dst.set(ValueLayout.JAVA_INT_UNALIGNED, dstByteOffset + byteOff, val + baseVertex);
        }
    }

    /**
     * Widens {@code indexCount} unsigned 16-bit indices to 32-bit and adds {@code baseVertex}.
     */
    public static void rebaseIndicesUint16ToInt32(MemorySegment src, long srcByteOffset,
                                                  MemorySegment dst, long dstByteOffset,
                                                  int indexCount, int baseVertex) {
        if (indexCount <= 0 || src == null || dst == null) return;
        if (indexCount >= tbbIndexThreshold && src.isNative() && dst.isNative()) {
            MemorySegment rSrc = shareForSyncParallel(src);
            MemorySegment rDst = shareForSyncParallel(dst);
            TbbParallel.parallelForSimdAligned(0, indexCount, (s, e) ->
                    rebaseUint16Range(rSrc, srcByteOffset, rDst, dstByteOffset, (int) s, (int) e, baseVertex));
        } else {
            rebaseUint16Range(src, srcByteOffset, dst, dstByteOffset, 0, indexCount, baseVertex);
        }
    }

    private static void rebaseUint16Range(MemorySegment src, long srcByteOffset,
                                          MemorySegment dst, long dstByteOffset,
                                          int start, int end, int baseVertex) {
        int i = start;
        int bound = end - 4;
        for (; i <= bound; i += 4) {
            long sOff = srcByteOffset + (long) i * 2L;
            long dOff = dstByteOffset + (long) i * 4L;
            // Read 64 bits (4 unsigned shorts) in one unaligned load
            long packed = src.get(ValueLayout.JAVA_LONG_UNALIGNED, sOff);
            int i0 = (int) (packed & 0xFFFFL) + baseVertex;
            int i1 = (int) ((packed >>> 16) & 0xFFFFL) + baseVertex;
            int i2 = (int) ((packed >>> 32) & 0xFFFFL) + baseVertex;
            int i3 = (int) ((packed >>> 48) & 0xFFFFL) + baseVertex;
            dst.set(ValueLayout.JAVA_INT_UNALIGNED, dOff, i0);
            dst.set(ValueLayout.JAVA_INT_UNALIGNED, dOff + 4L, i1);
            dst.set(ValueLayout.JAVA_INT_UNALIGNED, dOff + 8L, i2);
            dst.set(ValueLayout.JAVA_INT_UNALIGNED, dOff + 12L, i3);
        }
        for (; i < end; i++) {
            int raw = src.get(ValueLayout.JAVA_SHORT_UNALIGNED, srcByteOffset + (long) i * 2L) & 0xFFFF;
            dst.set(ValueLayout.JAVA_INT_UNALIGNED, dstByteOffset + (long) i * 4L, raw + baseVertex);
        }
    }

    /**
     * Generates {@code quadCount * 6} triangulated quad indices {@code [v, v+1, v+2, v+2, v+3, v]}
     * starting at {@code baseVertex}, using unrolled 64-bit stores &amp; TBB parallelization on large meshes.
     */
    public static void generateQuadIndices(MemorySegment dstIndices, long dstByteOffset,
                                           int quadCount, int baseVertex) {
        if (quadCount <= 0 || dstIndices == null) return;
        int totalIndices = quadCount * 6;
        if (totalIndices >= tbbIndexThreshold && dstIndices.isNative()) {
            MemorySegment rDst = shareForSyncParallel(dstIndices);
            TbbParallel.parallelForSimdAligned(0, quadCount, (s, e) ->
                    generateQuadIndicesRange(rDst, dstByteOffset, (int) s, (int) e, baseVertex));
        } else {
            generateQuadIndicesRange(dstIndices, dstByteOffset, 0, quadCount, baseVertex);
        }
    }

    private static void generateQuadIndicesRange(MemorySegment dst, long dstByteOffset,
                                                 int startQuad, int endQuad, int baseVertex) {
        for (int q = startQuad; q < endQuad; q++) {
            int v = baseVertex + (q << 2);
            long off = dstByteOffset + (long) q * 24L;
            // Pack pairs of uint32 into 3 little-endian 64-bit writes (half the store ops)
            long w0 = (v & 0xFFFFFFFFL) | (((long) (v + 1) & 0xFFFFFFFFL) << 32);
            long w1 = ((v + 2) & 0xFFFFFFFFL) | (((long) (v + 2) & 0xFFFFFFFFL) << 32);
            long w2 = ((v + 3) & 0xFFFFFFFFL) | (((long) v & 0xFFFFFFFFL) << 32);
            dst.set(ValueLayout.JAVA_LONG_UNALIGNED, off, w0);
            dst.set(ValueLayout.JAVA_LONG_UNALIGNED, off + 8L, w1);
            dst.set(ValueLayout.JAVA_LONG_UNALIGNED, off + 16L, w2);
        }
    }

    /**
     * Generates {@code indexCount} sequential indices {@code [baseVertex, baseVertex+1, ...]} via {@link IntVector} SIMD.
     */
    public static void generateSequentialIndices(MemorySegment dst, long dstByteOffset,
                                                 int indexCount, int baseVertex) {
        if (indexCount <= 0 || dst == null) return;
        int i = 0;
        if (indexCount < INT_LANES * 2 && indexCount >= 4) {
            IntVector vCur = V_RAMP_128.add(baseVertex);
            int bound = indexCount - 4;
            for (; i <= bound; i += 4) {
                vCur.intoMemorySegment(dst, dstByteOffset + (long) i * 4L, NATIVE_ORDER);
                vCur = vCur.add(V_STEP_128);
            }
        } else if (indexCount >= INT_LANES) {
            int lanes = INT_LANES;
            IntVector vCur = V_RAMP.add(baseVertex);
            int bound = indexCount - lanes;
            for (; i <= bound; i += lanes) {
                vCur.intoMemorySegment(dst, dstByteOffset + (long) i * 4L, NATIVE_ORDER);
                vCur = vCur.add(V_LANE_STEP);
            }
        }
        for (; i < indexCount; i++) {
            dst.set(ValueLayout.JAVA_INT_UNALIGNED, dstByteOffset + (long) i * 4L, baseVertex + i);
        }
    }

    // =========================================================================
    // 2. Vectorized + TBB Blaze3D Vertex Unpacking (36-Byte DrawBridge Format)
    // =========================================================================

    /**
     * Unpacks Blaze3D vertices from {@code src} into JingZero's unified 36-byte vertex layout:
     * {@code [posX, posY, posZ, colR, colG, colB, colA, u, v]} (9 floats = 36 bytes).
     * Optionally writes packed 32-bit UV2 lightmap values into {@code dstLights} when non-null.
     */
    public static void unpackBlaze3dVertices36(
            MemorySegment src, long srcBaseOffset, int srcStride, int vertexCount,
            int posOffset, int colorOffset, int uvOffset, int uv2Offset,
            MemorySegment dstVerts, long dstVertsByteOffset,
            MemorySegment dstLights, long dstLightsByteOffset) {
        if (vertexCount <= 0 || src == null || dstVerts == null) return;
        boolean lightsShareable = (dstLights == null || dstLights.equals(MemorySegment.NULL) || dstLights.isNative());
        if (vertexCount >= tbbVertexThreshold && src.isNative() && dstVerts.isNative() && lightsShareable) {
            MemorySegment rSrc = shareForSyncParallel(src);
            MemorySegment rDstV = shareForSyncParallel(dstVerts);
            MemorySegment rDstL = shareForSyncParallel(dstLights);
            TbbParallel.parallelForSimdAligned(0, vertexCount, (s, e) ->
                    unpackBlaze3dVertices36Range(
                            rSrc, srcBaseOffset, srcStride, (int) s, (int) e,
                            posOffset, colorOffset, uvOffset, uv2Offset,
                            rDstV, dstVertsByteOffset, rDstL, dstLightsByteOffset));
        } else {
            unpackBlaze3dVertices36Range(
                    src, srcBaseOffset, srcStride, 0, vertexCount,
                    posOffset, colorOffset, uvOffset, uv2Offset,
                    dstVerts, dstVertsByteOffset, dstLights, dstLightsByteOffset);
        }
    }

    private static void unpackBlaze3dVertices36Range(
            MemorySegment src, long srcBaseOffset, int srcStride, int start, int end,
            int posOffset, int colorOffset, int uvOffset, int uv2Offset,
            MemorySegment dstVerts, long dstVertsByteOffset,
            MemorySegment dstLights, long dstLightsByteOffset) {
        final float[] lut = U8_TO_F32;
        final boolean hasPos = posOffset >= 0;
        final boolean hasColor = colorOffset >= 0;
        final boolean hasUv = uvOffset >= 0;
        final boolean writeLights = dstLights != null && !dstLights.equals(MemorySegment.NULL);
        final boolean hasUv2 = writeLights && uv2Offset >= 0;

        for (int i = start; i < end; i++) {
            long sBase = srcBaseOffset + (long) i * srcStride;
            long dBase = dstVertsByteOffset + (long) i * 36L;

            if (hasPos) {
                dstVerts.set(ValueLayout.JAVA_FLOAT_UNALIGNED, dBase,
                        src.get(ValueLayout.JAVA_FLOAT_UNALIGNED, sBase + posOffset));
                dstVerts.set(ValueLayout.JAVA_FLOAT_UNALIGNED, dBase + 4L,
                        src.get(ValueLayout.JAVA_FLOAT_UNALIGNED, sBase + posOffset + 4L));
                dstVerts.set(ValueLayout.JAVA_FLOAT_UNALIGNED, dBase + 8L,
                        src.get(ValueLayout.JAVA_FLOAT_UNALIGNED, sBase + posOffset + 8L));
            } else {
                dstVerts.set(ValueLayout.JAVA_FLOAT_UNALIGNED, dBase, 0.0f);
                dstVerts.set(ValueLayout.JAVA_FLOAT_UNALIGNED, dBase + 4L, 0.0f);
                dstVerts.set(ValueLayout.JAVA_FLOAT_UNALIGNED, dBase + 8L, 0.0f);
            }

            if (hasColor) {
                int abgr = src.get(ValueLayout.JAVA_INT_UNALIGNED, sBase + colorOffset);
                dstVerts.set(ValueLayout.JAVA_FLOAT_UNALIGNED, dBase + 12L, lut[abgr & 0xFF]);
                dstVerts.set(ValueLayout.JAVA_FLOAT_UNALIGNED, dBase + 16L, lut[(abgr >>> 8) & 0xFF]);
                dstVerts.set(ValueLayout.JAVA_FLOAT_UNALIGNED, dBase + 20L, lut[(abgr >>> 16) & 0xFF]);
                dstVerts.set(ValueLayout.JAVA_FLOAT_UNALIGNED, dBase + 24L, lut[(abgr >>> 24) & 0xFF]);
            } else {
                dstVerts.set(ValueLayout.JAVA_FLOAT_UNALIGNED, dBase + 12L, 1.0f);
                dstVerts.set(ValueLayout.JAVA_FLOAT_UNALIGNED, dBase + 16L, 1.0f);
                dstVerts.set(ValueLayout.JAVA_FLOAT_UNALIGNED, dBase + 20L, 1.0f);
                dstVerts.set(ValueLayout.JAVA_FLOAT_UNALIGNED, dBase + 24L, 1.0f);
            }

            if (hasUv) {
                dstVerts.set(ValueLayout.JAVA_FLOAT_UNALIGNED, dBase + 28L,
                        src.get(ValueLayout.JAVA_FLOAT_UNALIGNED, sBase + uvOffset));
                dstVerts.set(ValueLayout.JAVA_FLOAT_UNALIGNED, dBase + 32L,
                        src.get(ValueLayout.JAVA_FLOAT_UNALIGNED, sBase + uvOffset + 4L));
            } else {
                dstVerts.set(ValueLayout.JAVA_FLOAT_UNALIGNED, dBase + 28L, 0.0f);
                dstVerts.set(ValueLayout.JAVA_FLOAT_UNALIGNED, dBase + 32L, 0.0f);
            }

            if (writeLights) {
                int packedLight = hasUv2
                        ? src.get(ValueLayout.JAVA_INT_UNALIGNED, sBase + uv2Offset)
                        : 0x00F00000;
                dstLights.set(ValueLayout.JAVA_INT_UNALIGNED, dstLightsByteOffset + (long) i * 4L, packedLight);
            }
        }
    }

    // =========================================================================
    // 3. SIMD + TBB Texture Upload Pixel Format Conversion (to RGBA8)
    // =========================================================================

    /**
     * Converts and stages pixels (1-ch RED/LUM, 2-ch RG/LA, 3-ch RGB/BGR, 4-ch RGBA/BGRA)
     * directly into a Vulkan RGBA8 staging buffer using {@link IntVector} SIMD + TBB row parallelism.
     */
    public static void convertPixelsToRgba8(
            MemorySegment srcSeg, long srcRowStride, int skipX, int skipY,
            MemorySegment dstRgba, long dstByteOffset,
            int width, int height, int srcComponents, int glFormat) {
        if (width <= 0 || height <= 0 || srcSeg == null || dstRgba == null) return;
        final long dstRowBytes = (long) width * 4L;

        // Ultra-fast bulk copy for contiguous RGBA8 (95% of Minecraft & Skia textures)
        if (srcComponents == 4 && glFormat != 32993 /* GL_BGRA */) {
            if (skipX == 0 && srcRowStride == dstRowBytes) {
                MemorySegment.copy(srcSeg, (long) skipY * srcRowStride, dstRgba, dstByteOffset, dstRowBytes * height);
            } else {
                for (int r = 0; r < height; r++) {
                    long sOff = (long) (skipY + r) * srcRowStride + (long) skipX * 4L;
                    MemorySegment.copy(srcSeg, sOff, dstRgba, dstByteOffset + (long) r * dstRowBytes, dstRowBytes);
                }
            }
            return;
        }

        long pixelCount = (long) width * height;
        if (pixelCount >= tbbPixelThreshold && height >= 8 && srcSeg.isNative() && dstRgba.isNative()) {
            MemorySegment rSrc = shareForSyncParallel(srcSeg);
            MemorySegment rDst = shareForSyncParallel(dstRgba);
            TbbParallel.parallelForBlocked(0, height, Math.max(4, height / 16), (rStart, rEnd) ->
                    convertRowsToRgba8(rSrc, srcRowStride, skipX, skipY, rDst, dstByteOffset,
                            width, (int) rStart, (int) rEnd, srcComponents, glFormat));
        } else {
            convertRowsToRgba8(srcSeg, srcRowStride, skipX, skipY, dstRgba, dstByteOffset,
                    width, 0, height, srcComponents, glFormat);
        }
    }

    private static void convertRowsToRgba8(
            MemorySegment srcSeg, long srcRowStride, int skipX, int skipY,
            MemorySegment dstRgba, long dstByteOffset,
            int width, int rowStart, int rowEnd, int srcComponents, int glFormat) {
        final long dstRowBytes = (long) width * 4L;
        final int lanes = INT_LANES;

        if (srcComponents == 4) {
            // GL_BGRA -> RGBA via Adaptive IntVector SIMD lane swizzle: swap byte 0 (B) and byte 2 (R)
            final VectorSpecies<Integer> sp = AdaptiveVectorLaneSelector.selectIntSpecies(width);
            final int spLanes = sp.length();
            final IntVector maskKeepGA = IntVector.broadcast(sp, 0xFF00FF00);
            final IntVector maskB = IntVector.broadcast(sp, 0x000000FF);
            final IntVector maskR = IntVector.broadcast(sp, 0x00FF0000);
            final int vecBound = width - spLanes;
            for (int r = rowStart; r < rowEnd; r++) {
                long sRow = (long) (skipY + r) * srcRowStride + (long) skipX * 4L;
                long dRow = dstByteOffset + (long) r * dstRowBytes;
                int c = 0;
                for (; c <= vecBound; c += spLanes) {
                    long off = (long) c * 4L;
                    IntVector v = IntVector.fromMemorySegment(sp, srcSeg, sRow + off, NATIVE_ORDER);
                    IntVector ga = v.and(maskKeepGA);
                    IntVector rToLow = v.and(maskR).lanewise(VectorOperators.LSHR, 16);
                    IntVector bToHigh = v.and(maskB).lanewise(VectorOperators.LSHL, 16);
                    ga.or(rToLow).or(bToHigh).intoMemorySegment(dstRgba, dRow + off, NATIVE_ORDER);
                }
                for (; c < width; c++) {
                    long off = (long) c * 4L;
                    int bgra = srcSeg.get(ValueLayout.JAVA_INT_UNALIGNED, sRow + off);
                    int rgba = (bgra & 0xFF00FF00) | ((bgra & 0x00FF0000) >>> 16) | ((bgra & 0x000000FF) << 16);
                    dstRgba.set(ValueLayout.JAVA_INT_UNALIGNED, dRow + off, rgba);
                }
            }
        } else if (srcComponents == 1) {
            // 1-channel RED / LUMINANCE -> straight-alpha white (255, 255, 255, v)
            for (int r = rowStart; r < rowEnd; r++) {
                long sRow = (long) (skipY + r) * srcRowStride + skipX;
                long dRow = dstByteOffset + (long) r * dstRowBytes;
                int c = 0;
                int bound4 = width - 4;
                for (; c <= bound4; c += 4) {
                    int packed4 = srcSeg.get(ValueLayout.JAVA_INT_UNALIGNED, sRow + c);
                    long dOff = dRow + (long) c * 4L;
                    dstRgba.set(ValueLayout.JAVA_INT_UNALIGNED, dOff, 0x00FFFFFF | ((packed4 & 0xFF) << 24));
                    dstRgba.set(ValueLayout.JAVA_INT_UNALIGNED, dOff + 4L, 0x00FFFFFF | (((packed4 >>> 8) & 0xFF) << 24));
                    dstRgba.set(ValueLayout.JAVA_INT_UNALIGNED, dOff + 8L, 0x00FFFFFF | (((packed4 >>> 16) & 0xFF) << 24));
                    dstRgba.set(ValueLayout.JAVA_INT_UNALIGNED, dOff + 12L, 0x00FFFFFF | (packed4 & 0xFF000000));
                }
                for (; c < width; c++) {
                    int v = srcSeg.get(ValueLayout.JAVA_BYTE, sRow + c) & 0xFF;
                    dstRgba.set(ValueLayout.JAVA_INT_UNALIGNED, dRow + (long) c * 4L, 0x00FFFFFF | (v << 24));
                }
            }
        } else if (srcComponents == 2) {
            for (int r = rowStart; r < rowEnd; r++) {
                long sRow = (long) (skipY + r) * srcRowStride + (long) skipX * 2L;
                long dRow = dstByteOffset + (long) r * dstRowBytes;
                for (int c = 0; c < width; c++) {
                    int la = srcSeg.get(ValueLayout.JAVA_SHORT_UNALIGNED, sRow + (long) c * 2L) & 0xFFFF;
                    int lum = la & 0xFF;
                    int a = (la >>> 8) & 0xFF;
                    int rgba = lum | (lum << 8) | (lum << 16) | (a << 24);
                    dstRgba.set(ValueLayout.JAVA_INT_UNALIGNED, dRow + (long) c * 4L, rgba);
                }
            }
        } else {
            // 3-channel RGB / BGR -> RGBA with alpha=255
            boolean isBgr = (glFormat == 32992);
            for (int r = rowStart; r < rowEnd; r++) {
                long sRow = (long) (skipY + r) * srcRowStride + (long) skipX * 3L;
                long dRow = dstByteOffset + (long) r * dstRowBytes;
                for (int c = 0; c < width; c++) {
                    long sOff = sRow + (long) c * 3L;
                    int b0 = srcSeg.get(ValueLayout.JAVA_BYTE, sOff) & 0xFF;
                    int b1 = srcSeg.get(ValueLayout.JAVA_BYTE, sOff + 1L) & 0xFF;
                    int b2 = srcSeg.get(ValueLayout.JAVA_BYTE, sOff + 2L) & 0xFF;
                    int rgba = isBgr
                            ? (b2 | (b1 << 8) | (b0 << 16) | 0xFF000000)
                            : (b0 | (b1 << 8) | (b2 << 16) | 0xFF000000);
                    dstRgba.set(ValueLayout.JAVA_INT_UNALIGNED, dRow + (long) c * 4L, rgba);
                }
            }
        }
    }

    // =========================================================================
    // 4. Vectorized + TBB 64-Byte VkAccelerationStructureInstanceKHR Packing
    // =========================================================================

    /**
     * Packs {@code count} TLAS instances from structure-of-arrays into tightly packed 64-byte
     * {@code VkAccelerationStructureInstanceKHR} structs directly into persistently mapped GPU memory.
     *
     * @param transforms12 Flat array of 12-float 3x4 affine transforms ({@code length >= count * 12})
     * @param masks        Per-instance 8-bit visibility mask
     * @param sbtOffsets   Per-instance 24-bit SBT record offset
     * @param flags        Per-instance 8-bit {@code VkGeometryInstanceFlagsKHR}
     * @param blasAddrs    Per-instance 64-bit BLAS device address
     * @param dstMapped    Destination mapped GPU buffer ({@code byteSize >= count * 64L})
     * @param count        Number of instances to pack
     */
    public static void packTlasInstancesSoA(
            float[] transforms12, int[] masks, int[] sbtOffsets, int[] flags, long[] blasAddrs,
            MemorySegment dstMapped, int count) {
        if (count <= 0 || dstMapped == null) return;
        if (count >= tbbInstanceThreshold && dstMapped.isNative()) {
            MemorySegment rDst = shareForSyncParallel(dstMapped);
            TbbParallel.parallelForBlocked(0, count, Math.max(64, count / 16), (s, e) ->
                    packTlasInstancesRange(transforms12, masks, sbtOffsets, flags, blasAddrs, rDst, (int) s, (int) e));
        } else {
            packTlasInstancesRange(transforms12, masks, sbtOffsets, flags, blasAddrs, dstMapped, 0, count);
        }
    }

    private static void packTlasInstancesRange(
            float[] transforms12, int[] masks, int[] sbtOffsets, int[] flags, long[] blasAddrs,
            MemorySegment dst, int start, int end) {
        for (int i = start; i < end; i++) {
            long off = (long) i * 64L;
            int tBase = i * 12;
            // Bulk-copy 12 floats (48 bytes) via JVM/Vector intrinsic MemorySegment.copy
            MemorySegment.copy(transforms12, tBase, dst, ValueLayout.JAVA_FLOAT_UNALIGNED, off, 12);
            // customIndex = i (1:1 with ShaderSystem InstanceGeometrySSBO) | mask << 24
            int customAndMask = (i & 0x00FFFFFF) | ((masks[i] & 0xFF) << 24);
            int sbtAndFlags = (sbtOffsets[i] & 0x00FFFFFF) | ((flags[i] & 0xFF) << 24);
            long packedMeta = (customAndMask & 0xFFFFFFFFL) | (((long) sbtAndFlags & 0xFFFFFFFFL) << 32);
            dst.set(ValueLayout.JAVA_LONG_UNALIGNED, off + 48L, packedMeta);
            dst.set(ValueLayout.JAVA_LONG_UNALIGNED, off + 56L, blasAddrs[i]);
        }
    }

    // =========================================================================
    // 5. Vectorized + TBB Normal Normalization & AABB Reduction
    // =========================================================================

    /**
     * Normalizes {@code count} 3D normal vectors in-place using {@link FloatVector} SIMD
     * (and TBB parallelization when {@code count >= tbbVertexThreshold}).
     * Zero-length vectors fall back safely to {@code (0, 1, 0)}.
     */
    public static void normalizeNormalsBatch(float[] nx, float[] ny, float[] nz, int count) {
        if (count <= 0 || nx == null || ny == null || nz == null) return;
        int n = Math.min(count, Math.min(nx.length, Math.min(ny.length, nz.length)));
        if (n >= tbbVertexThreshold) {
            TbbParallel.parallelForSimdAligned(0, n, (s, e) ->
                    normalizeNormalsRange(nx, ny, nz, (int) s, (int) e));
        } else {
            normalizeNormalsRange(nx, ny, nz, 0, n);
        }
    }

    private static void normalizeNormalsRange(float[] nx, float[] ny, float[] nz, int start, int end) {
        final VectorSpecies<Float> sp = AdaptiveVectorLaneSelector.selectFloatSpecies(end - start);
        final int lanes = sp.length();
        final FloatVector vEps = FloatVector.broadcast(sp, 1e-12f);
        final FloatVector vOne = FloatVector.broadcast(sp, 1.0f);
        final FloatVector vZero = FloatVector.zero(sp);
        int i = start;
        int bound = end - lanes;
        for (; i <= bound; i += lanes) {
            FloatVector vx = FloatVector.fromArray(sp, nx, i);
            FloatVector vy = FloatVector.fromArray(sp, ny, i);
            FloatVector vz = FloatVector.fromArray(sp, nz, i);
            FloatVector lenSq = vx.fma(vx, vy.fma(vy, vz.mul(vz)));
            var validMask = lenSq.compare(VectorOperators.GT, vEps);
            FloatVector safeLen = lenSq.blend(vOne, validMask.not()).sqrt();
            FloatVector invLen = vOne.div(safeLen);
            vx.mul(invLen).blend(vZero, validMask.not()).intoArray(nx, i);
            vy.mul(invLen).blend(vOne, validMask.not()).intoArray(ny, i);
            vz.mul(invLen).blend(vZero, validMask.not()).intoArray(nz, i);
        }
        for (; i < end; i++) {
            float x = nx[i], y = ny[i], z = nz[i];
            float lenSq = x * x + y * y + z * z;
            if (lenSq > 1e-12f) {
                float inv = 1.0f / (float) Math.sqrt(lenSq);
                nx[i] = x * inv;
                ny[i] = y * inv;
                nz[i] = z * inv;
            } else {
                nx[i] = 0.0f;
                ny[i] = 1.0f;
                nz[i] = 0.0f;
            }
        }
    }

    /**
     * Computes tight 3D AABB bounds {@code [minX, minY, minZ, maxX, maxY, maxZ]} across {@code count} vertices
     * using {@link FloatVector} SIMD min/max lane reductions.
     */
    public static void computeAabbBounds(float[] posX, float[] posY, float[] posZ, int count, float[] outBounds6) {
        if (outBounds6 == null || outBounds6.length < 6) return;
        if (count <= 0 || posX == null || posY == null || posZ == null) {
            outBounds6[0] = outBounds6[1] = outBounds6[2] = 0.0f;
            outBounds6[3] = outBounds6[4] = outBounds6[5] = 0.0f;
            return;
        }
        int n = Math.min(count, Math.min(posX.length, Math.min(posY.length, posZ.length)));
        final VectorSpecies<Float> sp = AdaptiveVectorLaneSelector.selectFloatSpecies(n);
        int lanes = sp.length();
        FloatVector vMinX = FloatVector.broadcast(sp, Float.POSITIVE_INFINITY);
        FloatVector vMinY = vMinX, vMinZ = vMinX;
        FloatVector vMaxX = FloatVector.broadcast(sp, Float.NEGATIVE_INFINITY);
        FloatVector vMaxY = vMaxX, vMaxZ = vMaxX;

        int i = 0;
        int bound = n - lanes;
        for (; i <= bound; i += lanes) {
            FloatVector vx = FloatVector.fromArray(sp, posX, i);
            FloatVector vy = FloatVector.fromArray(sp, posY, i);
            FloatVector vz = FloatVector.fromArray(sp, posZ, i);
            vMinX = vMinX.min(vx);
            vMaxX = vMaxX.max(vx);
            vMinY = vMinY.min(vy);
            vMaxY = vMaxY.max(vy);
            vMinZ = vMinZ.min(vz);
            vMaxZ = vMaxZ.max(vz);
        }

        float minX = vMinX.reduceLanes(VectorOperators.MIN);
        float minY = vMinY.reduceLanes(VectorOperators.MIN);
        float minZ = vMinZ.reduceLanes(VectorOperators.MIN);
        float maxX = vMaxX.reduceLanes(VectorOperators.MAX);
        float maxY = vMaxY.reduceLanes(VectorOperators.MAX);
        float maxZ = vMaxZ.reduceLanes(VectorOperators.MAX);

        for (; i < n; i++) {
            float x = posX[i], y = posY[i], z = posZ[i];
            if (x < minX) minX = x;
            if (x > maxX) maxX = x;
            if (y < minY) minY = y;
            if (y > maxY) maxY = y;
            if (z < minZ) minZ = z;
            if (z > maxZ) maxZ = z;
        }
        outBounds6[0] = minX;
        outBounds6[1] = minY;
        outBounds6[2] = minZ;
        outBounds6[3] = maxX;
        outBounds6[4] = maxY;
        outBounds6[5] = maxZ;
    }

    // =========================================================================
    // 6. Hybrid MKL + Vector API 4x4 Matrix & Point Transforms
    // =========================================================================

    /**
     * Multiplies two column-major 4x4 matrices {@code out = a * b} using {@link FloatVector} FMA
     * (4-lane column linear combination, zero heap allocation).
     */
    public static void multiplyMat4ColumnMajor(float[] a, int aOff, float[] b, int bOff, float[] out, int outOff) {
        final VectorSpecies<Float> sp4 = FloatVector.SPECIES_128;
        FloatVector c0 = FloatVector.fromArray(sp4, a, aOff);
        FloatVector c1 = FloatVector.fromArray(sp4, a, aOff + 4);
        FloatVector c2 = FloatVector.fromArray(sp4, a, aOff + 8);
        FloatVector c3 = FloatVector.fromArray(sp4, a, aOff + 12);

        for (int col = 0; col < 4; col++) {
            int bo = bOff + (col << 2);
            FloatVector r = c0.fma(FloatVector.broadcast(sp4, b[bo]),
                    c1.fma(FloatVector.broadcast(sp4, b[bo + 1]),
                            c2.fma(FloatVector.broadcast(sp4, b[bo + 2]),
                                    c3.mul(b[bo + 3]))));
            r.intoArray(out, outOff + (col << 2));
        }
    }

    /**
     * Transforms {@code count} 3D points by a single column-major 4x4 matrix using {@link FloatVector} FMA
     * (and TBB multi-core fan-out on large point clouds).
     */
    public static void batchTransformPoints3(
            float[] mat4ColMajor,
            float[] inX, float[] inY, float[] inZ,
            float[] outX, float[] outY, float[] outZ,
            int count) {
        if (count <= 0 || mat4ColMajor == null || mat4ColMajor.length < 16) return;
        if (count >= tbbVertexThreshold) {
            TbbParallel.parallelForSimdAligned(0, count, (s, e) ->
                    transformPoints3Range(mat4ColMajor, inX, inY, inZ, outX, outY, outZ, (int) s, (int) e));
        } else {
            transformPoints3Range(mat4ColMajor, inX, inY, inZ, outX, outY, outZ, 0, count);
        }
    }

    private static void transformPoints3Range(
            float[] m,
            float[] inX, float[] inY, float[] inZ,
            float[] outX, float[] outY, float[] outZ,
            int start, int end) {
        final float m00 = m[0], m10 = m[1], m20 = m[2];
        final float m01 = m[4], m11 = m[5], m21 = m[6];
        final float m02 = m[8], m12 = m[9], m22 = m[10];
        final float m03 = m[12], m13 = m[13], m23 = m[14];

        final VectorSpecies<Float> sp = AdaptiveVectorLaneSelector.selectFloatSpecies(end - start);
        final FloatVector vm00 = FloatVector.broadcast(sp, m00);
        final FloatVector vm10 = FloatVector.broadcast(sp, m10);
        final FloatVector vm20 = FloatVector.broadcast(sp, m20);
        final FloatVector vm01 = FloatVector.broadcast(sp, m01);
        final FloatVector vm11 = FloatVector.broadcast(sp, m11);
        final FloatVector vm21 = FloatVector.broadcast(sp, m21);
        final FloatVector vm02 = FloatVector.broadcast(sp, m02);
        final FloatVector vm12 = FloatVector.broadcast(sp, m12);
        final FloatVector vm22 = FloatVector.broadcast(sp, m22);
        final FloatVector vm03 = FloatVector.broadcast(sp, m03);
        final FloatVector vm13 = FloatVector.broadcast(sp, m13);
        final FloatVector vm23 = FloatVector.broadcast(sp, m23);

        int lanes = sp.length();
        int i = start;
        int bound = end - lanes;
        for (; i <= bound; i += lanes) {
            FloatVector vx = FloatVector.fromArray(sp, inX, i);
            FloatVector vy = FloatVector.fromArray(sp, inY, i);
            FloatVector vz = FloatVector.fromArray(sp, inZ, i);
            vx.fma(vm00, vy.fma(vm01, vz.fma(vm02, vm03))).intoArray(outX, i);
            vx.fma(vm10, vy.fma(vm11, vz.fma(vm12, vm13))).intoArray(outY, i);
            vx.fma(vm20, vy.fma(vm21, vz.fma(vm22, vm23))).intoArray(outZ, i);
        }
        for (; i < end; i++) {
            float x = inX[i], y = inY[i], z = inZ[i];
            outX[i] = Math.fma(m00, x, Math.fma(m01, y, Math.fma(m02, z, m03)));
            outY[i] = Math.fma(m10, x, Math.fma(m11, y, Math.fma(m12, z, m13)));
            outZ[i] = Math.fma(m20, x, Math.fma(m21, y, Math.fma(m22, z, m23)));
        }
    }

    /**
     * Batch 4x4 matrix-matrix multiplication {@code C[k] = A * B[k]} using Intel oneMKL SGEMM
     * for large batches (single MKL call for {@code 4 x (4*count)} matrix!) and Vector API FMA for small batches.
     */
    public static void batchMultiplySharedLeftMat4(float[] leftA16, float[] rightBatch16, float[] outBatch16, int count) {
        if (count <= 0 || leftA16 == null || rightBatch16 == null || outBatch16 == null) return;
        // Column-major A(4x4) * B[k](4x4) == row-major R((4*count) x 4) * A^T(4x4),
        // and row-major A^T[p*4 + i] == A_{i,p} == column-major leftA16[p*4 + i] directly (zero copy/transpose!).
        if (count >= 16 && MklMath.isNativeAvailable()) {
            MklMath.sgemm(rightBatch16, leftA16, outBatch16, count * 4, 4, 4);
            return;
        }
        for (int k = 0; k < count; k++) {
            int off = k << 4;
            multiplyMat4ColumnMajor(leftA16, 0, rightBatch16, off, outBatch16, off);
        }
    }

    // =========================================================================
    // 7. Vectorized Arvo Near-Field Distance Squared & Horizon Culling
    // =========================================================================

    /**
     * Computes Arvo's minimum squared Euclidean distance from origin {@code (0,0,0)} to {@code count}
     * SoA camera-relative AABBs using {@link FloatVector} SIMD + TBB parallelism.
     */
    public static void batchComputeArvoDistSqSoA(
            float[] minX, float[] minY, float[] minZ,
            float[] maxX, float[] maxY, float[] maxZ,
            float[] outDistSq, int count) {
        if (count <= 0 || outDistSq == null) return;
        if (count >= tbbVertexThreshold) {
            TbbParallel.parallelForSimdAligned(0, count, (s, e) ->
                    arvoDistSqSoARange(minX, minY, minZ, maxX, maxY, maxZ, outDistSq, (int) s, (int) e));
        } else {
            arvoDistSqSoARange(minX, minY, minZ, maxX, maxY, maxZ, outDistSq, 0, count);
        }
    }

    private static void arvoDistSqSoARange(
            float[] minX, float[] minY, float[] minZ,
            float[] maxX, float[] maxY, float[] maxZ,
            float[] outDistSq, int start, int end) {
        final VectorSpecies<Float> sp = AdaptiveVectorLaneSelector.selectFloatSpecies(end - start);
        final FloatVector vZero = FloatVector.zero(sp);
        final int lanes = sp.length();
        int i = start;
        int bound = end - lanes;
        for (; i <= bound; i += lanes) {
            FloatVector dx = vZero.max(FloatVector.fromArray(sp, minX, i))
                    .max(FloatVector.fromArray(sp, maxX, i).neg());
            FloatVector dy = vZero.max(FloatVector.fromArray(sp, minY, i))
                    .max(FloatVector.fromArray(sp, maxY, i).neg());
            FloatVector dz = vZero.max(FloatVector.fromArray(sp, minZ, i))
                    .max(FloatVector.fromArray(sp, maxZ, i).neg());
            dx.fma(dx, dy.fma(dy, dz.mul(dz))).intoArray(outDistSq, i);
        }
        for (; i < end; i++) {
            float dx = Math.max(0.0f, Math.max(minX[i], -maxX[i]));
            float dy = Math.max(0.0f, Math.max(minY[i], -maxY[i]));
            float dz = Math.max(0.0f, Math.max(minZ[i], -maxZ[i]));
            outDistSq[i] = dx * dx + dy * dy + dz * dz;
        }
    }
}
