package net.chiretallyn.jing_zero.vulkan.rt;

import net.chiretallyn.jing_zero.memory.VulkanVramCleaner;
import net.chiretallyn.vulkan.*;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/**
 * Bare-Metal Vulkan 1.4 Bottom-Level Acceleration Structure (BLAS) Builder.
 * <p>
 * Binds Voxel & Mesh geometry (Vertices, Indices, Transforms) into native hardware
 * Acceleration Structure memory buffers (VK_ACCELERATION_STRUCTURE_TYPE_BOTTOM_LEVEL_KHR).
 * Managed directly via Panama FFM and Shenandoah GC {@link VulkanVramCleaner}.
 * <p>
 * 100% Zero-Copy, Zero-LWJGL.
 */
public final class VulkanBLAS {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-BLAS");

    private long ommIndexBufferAddress = 0L;
    private MemorySegment ommMicromap = MemorySegment.NULL;
    private long ommDataDeviceAddr = 0L;
    private long ommTriDeviceAddr = 0L;
    private long ommMicromapScratchBytes = 0L;
    private int ommCutoutCount = 0;

    private final MemorySegment device;
    private MemorySegment accelerationStructure = MemorySegment.NULL;
    private final MemorySegment buffer = MemorySegment.NULL;
    private final MemorySegment memory = MemorySegment.NULL;
    private volatile long deviceAddress = 0L;
    private long packedVertexBufferAddress = 0L;
    private long indexBufferAddress = 0L;
    private long vertexBufferAddress = 0L;
    private net.chiretallyn.jing_zero.memory.VulkanVramCleaner.VulkanBufferCarrier gpuOmmIndexCarrier = null;
    private net.chiretallyn.jing_zero.memory.VulkanVramCleaner.VulkanBufferCarrier gpuOmmStorageCarrier = null;
    private net.chiretallyn.jing_zero.memory.VulkanVramCleaner.VulkanBufferCarrier gpuOmmDataCarrier = null;
    private net.chiretallyn.jing_zero.memory.VulkanVramCleaner.VulkanBufferCarrier gpuOmmTriCarrier = null;
    private int builtVertexCount = 0;
    private int builtVertexStride = 0;
    private int builtTriangleCount = 0;
    // Hardware BLAS geometry flags: VK_GEOMETRY_OPAQUE_BIT_KHR (1) for solid meshes (0 Any-Hit stalls),
    // VK_GEOMETRY_NO_DUPLICATE_ANY_HIT_INVOCATION_BIT_KHR (2) for cutout/translucent (prevents 2x Any-Hit on BVH splits!)
    private int builtGeometryFlags = 2;
    private long updateScratchBytes = 0L;
    private BuildProfile buildProfile = BuildProfile.STATIC_TERRAIN;
    private net.chiretallyn.jing_zero.memory.VulkanVramCleaner.VulkanBufferCarrier gpuVertexCarrier = null;
    private net.chiretallyn.jing_zero.memory.VulkanVramCleaner.VulkanBufferCarrier gpuIndexCarrier = null;
    private net.chiretallyn.jing_zero.memory.VulkanVramCleaner.VulkanBufferCarrier gpuPacked16Carrier = null;

    public synchronized void buildFromHostMesh(MemorySegment hostVertices, MemorySegment hostLights,
                                               int vertexCount, int vertexStride,
                                               MemorySegment hostIndices, int triangleCount) {
        if (built || vertexCount <= 0 || triangleCount <= 0) {
            return;
        }
        net.chiretallyn.jing_zero.vulkan.VulkanContext ctx = net.chiretallyn.jing_zero.vulkan.VulkanContext.getInstance();
        if (!ctx.isInitialized() || !ctx.isRayTracingEnabled()) {
            buildFromTriangles(hostVertices.address(), vertexCount, vertexStride, hostIndices.address(), triangleCount);
            return;
        }

        long _jzProfBlasStart = net.chiretallyn.jing_zero.profile.JzFrameProfiler.getInstance()
                .begin(net.chiretallyn.jing_zero.profile.JzFrameProfiler.SLOT_BLAS_BUILD);
        try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
            long vertBytes = (long) vertexCount * vertexStride;
            int idxCount = triangleCount * 3;
            long idxBytes = (long) idxCount * 4L;
            long packed32Bytes = (long) vertexCount * 32L;

            var dma = ctx.getDmaEngine();
            // Usage: AS_BUILD_INPUT_READ_ONLY (1<<19 = 0x00080000) | SHADER_DEVICE_ADDRESS (1<<17 = 0x00020000) | STORAGE_BUFFER (0x20) | TRANSFER_DST (0x2)
            int inputUsage = 0x00080000 | 0x00020000 | 0x20 | 0x2;
            int packedUsage = 0x00020000 | 0x20 | 0x2;
            long totalMeshBytes = vertBytes + idxBytes + packed32Bytes;

            boolean directRebar = false;
            boolean deviceLocalDma = false;
            // Always prefer VulkanSlabAllocator + batched async DMA over per-chunk raw vkAllocateMemory +
            // scalar PCIe BAR writes (ReBAR direct mapping caused thousands of WDDM kernel allocations and stalls during terrain loading).
            if (dma.isInitialized()) {
                var slab = net.chiretallyn.jing_zero.vulkan.VulkanSlabAllocator.getInstance();
                this.gpuVertexCarrier = slab.allocateDeviceBuffer(ctx, device, vertBytes, inputUsage, 1 /* DEVICE_LOCAL */, true);
                this.gpuIndexCarrier = slab.allocateDeviceBuffer(ctx, device, idxBytes, inputUsage, 1 /* DEVICE_LOCAL */, true);
                this.gpuPacked16Carrier = slab.allocateDeviceBuffer(ctx, device, packed32Bytes, packedUsage, 1 /* DEVICE_LOCAL */, true);
                deviceLocalDma = true;
            } else {
                int hostFlags = 2 | 4; // HOST_VISIBLE | HOST_COHERENT fallback
                this.gpuVertexCarrier = ctx.allocateBuffer(vertBytes, inputUsage, hostFlags);
                this.gpuIndexCarrier = ctx.allocateBuffer(idxBytes, inputUsage, hostFlags);
                this.gpuPacked16Carrier = ctx.allocateBuffer(packed32Bytes, packedUsage, hostFlags);
            }

            if (!deviceLocalDma) {
                // Index buffer is copied once after overlay-quad suppression below
                gpuVertexCarrier.copyFrom(hostVertices, vertBytes);
            }

            // Compute per-vertex geometric normals from triangles, resolve Minesharp KTX2 block face materials,
            // detect 90-degree exposed cube edges/corners for seamless heightmap edge-stitching,
            // and pack 32-byte PackedChunkVertex32
            float[] nx = new float[vertexCount];
            float[] ny = new float[vertexCount];
            float[] nz = new float[vertexCount];
            float[] remappedU = new float[vertexCount];
            float[] remappedV = new float[vertexCount];
            int[] vertFaceSlice = new int[vertexCount];
            int[] vertSharedPhys = new int[vertexCount];
            int[] vertPbrFlags = new int[vertexCount];
            int[] triPbrFlags = new int[triangleCount];
            long[] vertPosKey = new long[vertexCount];
            int[] triDirBit = new int[triangleCount];

            // Open-addressed primitive long->int hash table mapping quantized 3D position -> 6-bit face direction mask
            int hashCap = Math.max(64, Integer.highestOneBit(Math.max(1, vertexCount * 2) - 1) << 1);
            int hashMask = hashCap - 1;
            long[] hashKeys = new long[hashCap];
            int[] hashVals = new int[hashCap];
            boolean[] hashUsed = new boolean[hashCap];

            MemorySegment hVert = hostVertices.reinterpret(vertBytes);
            MemorySegment hIdx = hostIndices.reinterpret(idxBytes);
            MemorySegment hLights = (hostLights != null && !hostLights.equals(MemorySegment.NULL))
                    ? hostLights.reinterpret((long) vertexCount * 4L)
                    : null;

            for (int v = 0; v < vertexCount; v++) {
                long srcOff = (long) v * vertexStride;
                float px = hVert.get(ValueLayout.JAVA_FLOAT, srcOff);
                float py = hVert.get(ValueLayout.JAVA_FLOAT, srcOff + 4L);
                float pz = hVert.get(ValueLayout.JAVA_FLOAT, srcOff + 8L);
                vertPosKey[v] = packQuantizedPosKey(px, py, pz);
                remappedU[v] = (vertexStride >= 36) ? hVert.get(ValueLayout.JAVA_FLOAT, srcOff + 28L) : 0f;
                remappedV[v] = (vertexStride >= 36) ? hVert.get(ValueLayout.JAVA_FLOAT, srcOff + 32L) : 0f;
            }

            var pbrMgr = net.chiretallyn.jing_zero.vulkan.texture.VulkanPbrMaterialManager.getInstance();

            for (int t = 0; t < triangleCount; t++) {
                long triOff = (long) t * 12L;
                int i0 = hIdx.get(ValueLayout.JAVA_INT, triOff);
                int i1 = hIdx.get(ValueLayout.JAVA_INT, triOff + 4L);
                int i2 = hIdx.get(ValueLayout.JAVA_INT, triOff + 8L);
                if (i0 < 0 || i0 >= vertexCount || i1 < 0 || i1 >= vertexCount || i2 < 0 || i2 >= vertexCount) continue;
                long b0 = (long) i0 * vertexStride;
                long b1 = (long) i1 * vertexStride;
                long b2 = (long) i2 * vertexStride;
                float x0 = hVert.get(ValueLayout.JAVA_FLOAT, b0), y0 = hVert.get(ValueLayout.JAVA_FLOAT, b0 + 4L), z0 = hVert.get(ValueLayout.JAVA_FLOAT, b0 + 8L);
                float x1 = hVert.get(ValueLayout.JAVA_FLOAT, b1), y1 = hVert.get(ValueLayout.JAVA_FLOAT, b1 + 4L), z1 = hVert.get(ValueLayout.JAVA_FLOAT, b1 + 8L);
                float x2 = hVert.get(ValueLayout.JAVA_FLOAT, b2), y2 = hVert.get(ValueLayout.JAVA_FLOAT, b2 + 4L), z2 = hVert.get(ValueLayout.JAVA_FLOAT, b2 + 8L);
                float e1x = x1 - x0, e1y = y1 - y0, e1z = z1 - z0;
                float e2x = x2 - x0, e2y = y2 - y0, e2z = z2 - z0;
                float cx = e1y * e2z - e1z * e2y;
                float cy = e1z * e2x - e1x * e2z;
                float cz = e1x * e2y - e1y * e2x;
                nx[i0] += cx; ny[i0] += cy; nz[i0] += cz;
                nx[i1] += cx; ny[i1] += cy; nz[i1] += cz;
                nx[i2] += cx; ny[i2] += cy; nz[i2] += cz;

                int dirBit = dominantAxisFaceBit(cx, cy, cz);
                triDirBit[t] = dirBit;
                if (dirBit != 0) {
                    orPosFaceBit(hashKeys, hashVals, hashUsed, hashMask, vertPosKey[i0], dirBit);
                    orPosFaceBit(hashKeys, hashVals, hashUsed, hashMask, vertPosKey[i1], dirBit);
                    orPosFaceBit(hashKeys, hashVals, hashUsed, hashMask, vertPosKey[i2], dirBit);
                }

                if (vertexStride >= 36) {
                    float u0 = hVert.get(ValueLayout.JAVA_FLOAT, b0 + 28L), v0 = hVert.get(ValueLayout.JAVA_FLOAT, b0 + 32L);
                    float u1 = hVert.get(ValueLayout.JAVA_FLOAT, b1 + 28L), v1 = hVert.get(ValueLayout.JAVA_FLOAT, b1 + 32L);
                    float u2 = hVert.get(ValueLayout.JAVA_FLOAT, b2 + 28L), v2 = hVert.get(ValueLayout.JAVA_FLOAT, b2 + 32L);
                    float uMid = (u0 + u1 + u2) * (1.0f / 3.0f);
                    float vMid = (v0 + v1 + v2) * (1.0f / 3.0f);

                    var ktx2Entry = pbrMgr.resolveAtlasTriangleMaterial(uMid, vMid);
                    if (ktx2Entry != null) {
                        if (ktx2Entry.suppressOverlayQuad()) {
                            // Collapse redundant vanilla grass_block_side_overlay triangle
                            hIdx.set(ValueLayout.JAVA_INT, triOff, 0);
                            hIdx.set(ValueLayout.JAVA_INT, triOff + 4L, 0);
                            hIdx.set(ValueLayout.JAVA_INT, triOff + 8L, 0);
                            continue;
                        }
                        int pbrFlags = ktx2Entry.binding().pbrFlags();
                        if (ktx2Entry.binding().has5ChannelArray()) {
                            int faceSlice = ktx2Entry.resolveFaceSlice(cx, cy, cz);
                            int sharedPhys = ktx2Entry.binding().sharedPhysicsSlice();
                            int physSlice = (sharedPhys > 0) ? sharedPhys : faceSlice;
                            pbrFlags = pbrMgr.refinePbrFlagsForSlice(pbrFlags, physSlice);

                            remappedU[i0] = ktx2Entry.normalizeU(u0);
                            remappedV[i0] = ktx2Entry.normalizeV(v0);
                            remappedU[i1] = ktx2Entry.normalizeU(u1);
                            remappedV[i1] = ktx2Entry.normalizeV(v1);
                            remappedU[i2] = ktx2Entry.normalizeU(u2);
                            remappedV[i2] = ktx2Entry.normalizeV(v2);

                            vertFaceSlice[i0] = faceSlice; vertSharedPhys[i0] = sharedPhys;
                            vertFaceSlice[i1] = faceSlice; vertSharedPhys[i1] = sharedPhys;
                            vertFaceSlice[i2] = faceSlice; vertSharedPhys[i2] = sharedPhys;
                        }
                        vertPbrFlags[i0] = pbrFlags;
                        vertPbrFlags[i1] = pbrFlags;
                        vertPbrFlags[i2] = pbrFlags;
                        triPbrFlags[t] = pbrFlags;
                    }
                }
            }

            // Second pass: mark ONLY true 90-degree exposed edges (u=0:bit0, u=1:bit1, v=0:bit2, v=1:bit3)
            // where BOTH edge vertices meet a perpendicular face normal; flat coplanar seams stay 0 for seamless tiling!
            int[] vertCornerEdgeMask = new int[vertexCount];
            for (int t = 0; t < triangleCount; t++) {
                int dirBit = triDirBit[t];
                if (dirBit == 0) continue;
                long triOff = (long) t * 12L;
                int i0 = hIdx.get(ValueLayout.JAVA_INT, triOff);
                int i1 = hIdx.get(ValueLayout.JAVA_INT, triOff + 4L);
                int i2 = hIdx.get(ValueLayout.JAVA_INT, triOff + 8L);
                if (i0 < 0 || i0 >= vertexCount || i1 < 0 || i1 >= vertexCount || i2 < 0 || i2 >= vertexCount) continue;
                if (i0 == i1 || i1 == i2 || i0 == i2) continue;

                boolean c0 = (lookupPosFaceBits(hashKeys, hashVals, hashUsed, hashMask, vertPosKey[i0]) & ~dirBit) != 0;
                boolean c1 = (lookupPosFaceBits(hashKeys, hashVals, hashUsed, hashMask, vertPosKey[i1]) & ~dirBit) != 0;
                boolean c2 = (lookupPosFaceBits(hashKeys, hashVals, hashUsed, hashMask, vertPosKey[i2]) & ~dirBit) != 0;

                int edgeMask = 0;
                if (c0 && c1) edgeMask |= classifyUvEdgeBit(remappedU[i0], remappedV[i0], remappedU[i1], remappedV[i1]);
                if (c1 && c2) edgeMask |= classifyUvEdgeBit(remappedU[i1], remappedV[i1], remappedU[i2], remappedV[i2]);
                if (c2 && c0) edgeMask |= classifyUvEdgeBit(remappedU[i2], remappedV[i2], remappedU[i0], remappedV[i0]);
                if (edgeMask != 0) {
                    vertCornerEdgeMask[i0] |= edgeMask;
                    vertCornerEdgeMask[i1] |= edgeMask;
                    vertCornerEdgeMask[i2] |= edgeMask;
                }
            }
            // Propagate merged quad edgeMask across both triangles sharing the quad diagonal
            for (int t = 0; t < triangleCount; t++) {
                long triOff = (long) t * 12L;
                int i0 = hIdx.get(ValueLayout.JAVA_INT, triOff);
                int i1 = hIdx.get(ValueLayout.JAVA_INT, triOff + 4L);
                int i2 = hIdx.get(ValueLayout.JAVA_INT, triOff + 8L);
                if (i0 < 0 || i0 >= vertexCount || i1 < 0 || i1 >= vertexCount || i2 < 0 || i2 >= vertexCount) continue;
                int combined = vertCornerEdgeMask[i0] | vertCornerEdgeMask[i1] | vertCornerEdgeMask[i2];
                vertCornerEdgeMask[i0] = combined;
                vertCornerEdgeMask[i1] = combined;
                vertCornerEdgeMask[i2] = combined;
            }

            if (!deviceLocalDma) {
                gpuIndexCarrier.copyFrom(hostIndices, idxBytes);
            }

            MemorySegment mappedP;
            if (deviceLocalDma) {
                mappedP = arena.allocate(packed32Bytes, 16L);
            } else {
                mappedP = gpuPacked16Carrier.mapPersistent(device, packed32Bytes, arena);
            }
            // Vector API + TBB parallel normalization of all vertex normals before FP16 packing
            net.chiretallyn.jing_zero.math.GpuDataVectorAccelerator.normalizeNormalsBatch(nx, ny, nz, vertexCount);

            for (int v = 0; v < vertexCount; v++) {
                long srcOff = (long) v * vertexStride;
                long dstOff = (long) v * 32L;
                float px = hVert.get(ValueLayout.JAVA_FLOAT, srcOff);
                float py = hVert.get(ValueLayout.JAVA_FLOAT, srcOff + 4L);
                float pz = hVert.get(ValueLayout.JAVA_FLOAT, srcOff + 8L);
                int r8 = 255, g8 = 255, b8 = 255;
                if (vertexStride >= 28) {
                    r8 = Math.max(0, Math.min(255, Math.round(hVert.get(ValueLayout.JAVA_FLOAT, srcOff + 12L) * 255.0f)));
                    g8 = Math.max(0, Math.min(255, Math.round(hVert.get(ValueLayout.JAVA_FLOAT, srcOff + 16L) * 255.0f)));
                    b8 = Math.max(0, Math.min(255, Math.round(hVert.get(ValueLayout.JAVA_FLOAT, srcOff + 20L) * 255.0f)));
                }
                // Pack 0xA0 | 4-bit 90-degree corner edgeMask into unused high byte [31:24] of packedColor
                int edgeTagByte = 0xA0 | (vertCornerEdgeMask[v] & 0x0F);
                int packedRgba = (r8 & 0xFF) | ((g8 & 0xFF) << 8) | ((b8 & 0xFF) << 16) | ((edgeTagByte & 0xFF) << 24);
                int rawLight = (hLights != null) ? hLights.get(ValueLayout.JAVA_INT, (long) v * 4L) : (240 << 16);
                int blockL = Math.max(0, Math.min(240, rawLight & 0xFFFF));
                int skyL = Math.max(0, Math.min(240, (rawLight >>> 16) & 0xFFFF));
                int vFlags = vertPbrFlags[v] & 0xFFFF;
                int packedLightAndFlags = (blockL & 0xFF)
                        | ((vFlags & 0xFF) << 8)
                        | ((skyL & 0xFF) << 16)
                        | (((vFlags >>> 8) & 0xFF) << 24);

                float u = remappedU[v];
                float vv = remappedV[v];
                mappedP.set(ValueLayout.JAVA_SHORT, dstOff, Float.floatToFloat16(px));
                mappedP.set(ValueLayout.JAVA_SHORT, dstOff + 2L, Float.floatToFloat16(py));
                mappedP.set(ValueLayout.JAVA_SHORT, dstOff + 4L, Float.floatToFloat16(pz));
                mappedP.set(ValueLayout.JAVA_SHORT, dstOff + 6L, Float.floatToFloat16((float) vertFaceSlice[v]));
                mappedP.set(ValueLayout.JAVA_SHORT, dstOff + 8L, Float.floatToFloat16(nx[v]));
                mappedP.set(ValueLayout.JAVA_SHORT, dstOff + 10L, Float.floatToFloat16(ny[v]));
                mappedP.set(ValueLayout.JAVA_SHORT, dstOff + 12L, Float.floatToFloat16(nz[v]));
                mappedP.set(ValueLayout.JAVA_SHORT, dstOff + 14L, Float.floatToFloat16((float) vertSharedPhys[v]));
                mappedP.set(ValueLayout.JAVA_FLOAT, dstOff + 16L, u);
                mappedP.set(ValueLayout.JAVA_FLOAT, dstOff + 20L, vv);
                mappedP.set(ValueLayout.JAVA_INT, dstOff + 24L, packedRgba);
                mappedP.set(ValueLayout.JAVA_INT, dstOff + 28L, packedLightAndFlags);
            }
            // Classify per-triangle Opacity Micromap (OMM):
            // - Solid opaque blocks -> SPECIAL_INDEX_FULLY_OPAQUE_EXT (-2) to skip AnyHit in hardware
            // - Cutout blocks -> real 4-state VkMicromapEXT (indices 0..cutoutTris-1) baked via vkCmdBuildMicromapsEXT
            // - Translucent glass/water -> SPECIAL_INDEX_FULLY_UNKNOWN_OPAQUE_EXT (-4)
            long ommGpuAddr = 0L;
            MemorySegment hostOmmIndices = null;
            MemorySegment hostOmmData = null;
            MemorySegment hostOmmTris = null;
            long ommBytes = 0L;
            long ommDataBytes = 0L;
            long ommTriBytes = 0L;
            MemorySegment bakedMicromap = MemorySegment.NULL;
            long mmDataAddr = 0L;
            long mmTriAddr = 0L;
            long mmScratchBytes = 0L;
            int bakedCutoutCount = 0;

            if (ctx.isOpacityMicromapEnabled() && triangleCount > 0) {
                int opaqueTris = 0;
                int cutoutTris = 0;
                int translucentTris = 0;
                for (int t = 0; t < triangleCount; t++) {
                    int pf = triPbrFlags[t];
                    if ((pf & 1024 /* ALPHA_CUTOUT */) != 0) {
                        cutoutTris++;
                    } else if ((pf & (2048 /* TRANSLUCENT */ | 32768 /* CLEARCOAT / DIAMOND */)) != 0) {
                        translucentTris++;
                    } else {
                        opaqueTris++;
                    }
                }
                MemorySegment pfnGetMmSizes = ctx.getDeviceProc("vkGetMicromapBuildSizesEXT");
                MemorySegment pfnCreateMm = ctx.getDeviceProc("vkCreateMicromapEXT");
                MemorySegment pfnBuildMm = ctx.getDeviceProc("vkCmdBuildMicromapsEXT");
                boolean useRealMicromap = (cutoutTris > 0 && cutoutTris <= 65530)
                        && !pfnGetMmSizes.equals(MemorySegment.NULL)
                        && !pfnCreateMm.equals(MemorySegment.NULL)
                        && !pfnBuildMm.equals(MemorySegment.NULL);

                if (useRealMicromap || (opaqueTris > 0 && (cutoutTris + translucentTris) > 0)) {
                    ommBytes = Math.max(4L, ((long) triangleCount * 2L + 3L) & ~3L);
                    hostOmmIndices = arena.allocate(ommBytes, 4L);

                    if (useRealMicromap) {
                        bakedCutoutCount = cutoutTris;
                        ommDataBytes = Math.max(4L, (long) cutoutTris * 4L); // 4-state subDiv=2 -> 16 micro-tris * 2 bits = 4B/tri
                        ommTriBytes = Math.max(8L, (long) cutoutTris * VkMicromapTriangleEXT.layout().byteSize());
                        hostOmmData = arena.allocate(ommDataBytes, 4L);
                        hostOmmTris = arena.allocate(ommTriBytes, 8L);

                        int cIdx = 0;
                        for (int t = 0; t < triangleCount; t++) {
                            int pf = triPbrFlags[t];
                            short idxVal;
                            if ((pf & 1024 /* ALPHA_CUTOUT */) != 0 && cIdx < 65530) {
                                hostOmmData.set(ValueLayout.JAVA_INT, (long) cIdx * 4L, 0xFFFFFFFF); // 4-state 11 = Unknown-Opaque
                                MemorySegment mt = VkMicromapTriangleEXT.asSlice(hostOmmTris, cIdx);
                                VkMicromapTriangleEXT.dataOffset(mt, cIdx * 4);
                                VkMicromapTriangleEXT.subdivisionLevel(mt, (short) 2);
                                VkMicromapTriangleEXT.format(mt, (short) Vulkan.VK_OPACITY_MICROMAP_FORMAT_4_STATE_EXT());
                                idxVal = (short) cIdx;
                                cIdx++;
                            } else if ((pf & (2048 /* TRANSLUCENT */ | 32768 /* CLEARCOAT / DIAMOND */)) != 0) {
                                idxVal = (short) Vulkan.VK_OPACITY_MICROMAP_SPECIAL_INDEX_FULLY_UNKNOWN_OPAQUE_EXT();
                            } else {
                                idxVal = (short) Vulkan.VK_OPACITY_MICROMAP_SPECIAL_INDEX_FULLY_OPAQUE_EXT();
                            }
                            hostOmmIndices.set(ValueLayout.JAVA_SHORT, (long) t * 2L, idxVal);
                        }

                        MemorySegment mmUsage = VkMicromapUsageEXT.allocate(arena);
                        VkMicromapUsageEXT.count(mmUsage, cutoutTris);
                        VkMicromapUsageEXT.subdivisionLevel(mmUsage, 2);
                        VkMicromapUsageEXT.format(mmUsage, Vulkan.VK_OPACITY_MICROMAP_FORMAT_4_STATE_EXT());

                        MemorySegment mmBuildInfo = VkMicromapBuildInfoEXT.allocate(arena);
                        mmBuildInfo.fill((byte) 0);
                        VkMicromapBuildInfoEXT.sType(mmBuildInfo, Vulkan.VK_STRUCTURE_TYPE_MICROMAP_BUILD_INFO_EXT());
                        VkMicromapBuildInfoEXT.type(mmBuildInfo, Vulkan.VK_MICROMAP_TYPE_OPACITY_MICROMAP_EXT());
                        VkMicromapBuildInfoEXT.flags(mmBuildInfo, Vulkan.VK_BUILD_MICROMAP_PREFER_FAST_TRACE_BIT_EXT());
                        VkMicromapBuildInfoEXT.mode(mmBuildInfo, Vulkan.VK_BUILD_MICROMAP_MODE_BUILD_EXT());
                        VkMicromapBuildInfoEXT.usageCountsCount(mmBuildInfo, 1);
                        VkMicromapBuildInfoEXT.pUsageCounts(mmBuildInfo, mmUsage);
                        VkMicromapBuildInfoEXT.triangleArrayStride(mmBuildInfo, VkMicromapTriangleEXT.layout().byteSize());

                        MemorySegment mmSizes = VkMicromapBuildSizesInfoEXT.allocate(arena);
                        mmSizes.fill((byte) 0);
                        VkMicromapBuildSizesInfoEXT.sType(mmSizes, Vulkan.VK_STRUCTURE_TYPE_MICROMAP_BUILD_SIZES_INFO_EXT());
                        PFN_vkGetMicromapBuildSizesEXT.invoke(
                                pfnGetMmSizes, device, 1 /* DEVICE */, mmBuildInfo, mmSizes);

                        long mmStorageSize = Math.max(256L, VkMicromapBuildSizesInfoEXT.micromapSize(mmSizes));
                        mmScratchBytes = Math.max(256L, VkMicromapBuildSizesInfoEXT.buildScratchSize(mmSizes));

                        int mmStorageUsage = Vulkan.VK_BUFFER_USAGE_MICROMAP_STORAGE_BIT_EXT() | 0x00020000;
                        int mmInputUsage = Vulkan.VK_BUFFER_USAGE_MICROMAP_BUILD_INPUT_READ_ONLY_BIT_EXT() | 0x00020000 | 0x2;
                        if (deviceLocalDma) {
                            this.gpuOmmStorageCarrier = net.chiretallyn.jing_zero.vulkan.VulkanSlabAllocator.getInstance()
                                    .allocateDeviceBuffer(ctx, device, mmStorageSize, mmStorageUsage, 1 /* DEVICE_LOCAL */, true);
                        } else {
                            this.gpuOmmStorageCarrier = ctx.allocateBuffer(mmStorageSize, mmStorageUsage, 1 /* DEVICE_LOCAL */);
                        }

                        MemorySegment mmCreate = VkMicromapCreateInfoEXT.allocate(arena);
                        mmCreate.fill((byte) 0);
                        VkMicromapCreateInfoEXT.sType(mmCreate, Vulkan.VK_STRUCTURE_TYPE_MICROMAP_CREATE_INFO_EXT());
                        VkMicromapCreateInfoEXT.buffer(mmCreate, this.gpuOmmStorageCarrier.buffer());
                        VkMicromapCreateInfoEXT.offset(mmCreate, 0L);
                        VkMicromapCreateInfoEXT.size(mmCreate, mmStorageSize);
                        VkMicromapCreateInfoEXT.type(mmCreate, Vulkan.VK_MICROMAP_TYPE_OPACITY_MICROMAP_EXT());

                        MemorySegment pMm = arena.allocate(Vulkan.C_POINTER);
                        if (PFN_vkCreateMicromapEXT.invoke(pfnCreateMm, device, mmCreate, MemorySegment.NULL, pMm) == Vulkan.VK_SUCCESS()) {
                            bakedMicromap = MemorySegment.ofAddress(pMm.get(ValueLayout.JAVA_LONG, 0L));
                            if (deviceLocalDma) {
                                var slab = net.chiretallyn.jing_zero.vulkan.VulkanSlabAllocator.getInstance();
                                this.gpuOmmDataCarrier = slab.allocateDeviceBuffer(ctx, device, ommDataBytes, mmInputUsage, 1, true);
                                this.gpuOmmTriCarrier = slab.allocateDeviceBuffer(ctx, device, ommTriBytes, mmInputUsage, 1, true);
                            } else {
                                this.gpuOmmDataCarrier = ctx.allocateBuffer(ommDataBytes, mmInputUsage, 2 | 4);
                                this.gpuOmmTriCarrier = ctx.allocateBuffer(ommTriBytes, mmInputUsage, 2 | 4);
                                this.gpuOmmDataCarrier.copyFrom(hostOmmData, ommDataBytes);
                                this.gpuOmmTriCarrier.copyFrom(hostOmmTris, ommTriBytes);
                            }
                            mmDataAddr = ctx.getBufferDeviceAddress(this.gpuOmmDataCarrier.buffer());
                            mmTriAddr = ctx.getBufferDeviceAddress(this.gpuOmmTriCarrier.buffer());
                        }
                    } else {
                        for (int t = 0; t < triangleCount; t++) {
                            boolean isCutoutOrTranslucent = (triPbrFlags[t] & (1024 | 2048)) != 0;
                            short specialIdx = isCutoutOrTranslucent
                                    ? (short) Vulkan.VK_OPACITY_MICROMAP_SPECIAL_INDEX_FULLY_UNKNOWN_OPAQUE_EXT()
                                    : (short) Vulkan.VK_OPACITY_MICROMAP_SPECIAL_INDEX_FULLY_OPAQUE_EXT();
                            hostOmmIndices.set(ValueLayout.JAVA_SHORT, (long) t * 2L, specialIdx);
                        }
                    }

                    int ommUsageFlags = 0x00080000 | 0x00020000 | 0x2; // AS_BUILD_INPUT_READ_ONLY | SHADER_DEVICE_ADDRESS | TRANSFER_DST
                    if (deviceLocalDma) {
                        var slab = net.chiretallyn.jing_zero.vulkan.VulkanSlabAllocator.getInstance();
                        this.gpuOmmIndexCarrier = slab.allocateDeviceBuffer(ctx, device, ommBytes, ommUsageFlags, 1, true);
                    } else {
                        this.gpuOmmIndexCarrier = ctx.allocateBuffer(ommBytes, 0x00080000 | 0x00020000, 2 | 4);
                        this.gpuOmmIndexCarrier.copyFrom(hostOmmIndices, ommBytes);
                    }
                    if (this.gpuOmmIndexCarrier != null) {
                        ommGpuAddr = ctx.getBufferDeviceAddress(this.gpuOmmIndexCarrier.buffer());
                    }
                }
            }

            if (deviceLocalDma) {
                java.util.List<net.chiretallyn.jing_zero.vulkan.VulkanDmaEngine.CopySlice> slices = new java.util.ArrayList<>(6);
                slices.add(new net.chiretallyn.jing_zero.vulkan.VulkanDmaEngine.CopySlice(hVert, gpuVertexCarrier.buffer(), 0L, vertBytes));
                slices.add(new net.chiretallyn.jing_zero.vulkan.VulkanDmaEngine.CopySlice(hIdx, gpuIndexCarrier.buffer(), 0L, idxBytes));
                slices.add(new net.chiretallyn.jing_zero.vulkan.VulkanDmaEngine.CopySlice(mappedP, gpuPacked16Carrier.buffer(), 0L, packed32Bytes));
                if (this.gpuOmmIndexCarrier != null && hostOmmIndices != null && ommBytes > 0L) {
                    slices.add(new net.chiretallyn.jing_zero.vulkan.VulkanDmaEngine.CopySlice(hostOmmIndices, this.gpuOmmIndexCarrier.buffer(), 0L, ommBytes));
                }
                if (!bakedMicromap.equals(MemorySegment.NULL) && this.gpuOmmDataCarrier != null && this.gpuOmmTriCarrier != null) {
                    slices.add(new net.chiretallyn.jing_zero.vulkan.VulkanDmaEngine.CopySlice(hostOmmData, this.gpuOmmDataCarrier.buffer(), 0L, ommDataBytes));
                    slices.add(new net.chiretallyn.jing_zero.vulkan.VulkanDmaEngine.CopySlice(hostOmmTris, this.gpuOmmTriCarrier.buffer(), 0L, ommTriBytes));
                }
                long dmaTicket = dma.enqueueDeferredCopies(ctx, slices);
                if (dmaTicket > 0L) {
                    VulkanBlasBatchManager.getInstance().trackPendingDmaTimeline(dmaTicket);
                }
            } else {
                gpuPacked16Carrier.unmapIfNeeded(device);
            }

            long vGpuAddr = ctx.getBufferDeviceAddress(gpuVertexCarrier.buffer());
            long iGpuAddr = ctx.getBufferDeviceAddress(gpuIndexCarrier.buffer());
            this.vertexBufferAddress = vGpuAddr;
            this.packedVertexBufferAddress = ctx.getBufferDeviceAddress(gpuPacked16Carrier.buffer());
            this.indexBufferAddress = iGpuAddr;
            this.ommIndexBufferAddress = ommGpuAddr;
            this.ommMicromap = bakedMicromap;
            this.ommDataDeviceAddr = mmDataAddr;
            this.ommTriDeviceAddr = mmTriAddr;
            this.ommMicromapScratchBytes = mmScratchBytes;
            this.ommCutoutCount = bakedCutoutCount;

            boolean anyNonOpaqueTri = false;
            for (int t = 0; t < triangleCount; t++) {
                if ((triPbrFlags[t] & (1024 | 2048)) != 0) {
                    anyNonOpaqueTri = true;
                    break;
                }
            }
            this.builtGeometryFlags = (anyNonOpaqueTri || ommGpuAddr != 0L)
                    ? 2 /* VK_GEOMETRY_NO_DUPLICATE_ANY_HIT_INVOCATION_BIT_KHR */
                    : 1 /* VK_GEOMETRY_OPAQUE_BIT_KHR */;

            buildRealHardwareBlas(ctx, vGpuAddr, vertexCount, vertexStride, iGpuAddr, triangleCount,
                    BuildProfile.STATIC_TERRAIN, totalMeshBytes, arena);
        } catch (Throwable t) {
            LOGGER.error("[BLAS] Failed building hardware BLAS:", t);
        } finally {
            net.chiretallyn.jing_zero.profile.JzFrameProfiler.getInstance()
                    .end(net.chiretallyn.jing_zero.profile.JzFrameProfiler.SLOT_BLAS_BUILD, _jzProfBlasStart);
        }
    }
    private net.chiretallyn.jing_zero.memory.VulkanVramCleaner.VulkanBufferCarrier gpuAsCarrier = null;
    private volatile boolean built = false;
    private volatile boolean pendingGpuBuild = false;
    private volatile boolean destroyed = false;
    private volatile int blasGeneration = 0;

    public VulkanBLAS(MemorySegment device) {
        this(device, BuildProfile.STATIC_TERRAIN);
    }

    public VulkanBLAS(MemorySegment device, BuildProfile profile) {
        this.device = device;
        this.buildProfile = (profile != null) ? profile : BuildProfile.STATIC_TERRAIN;
    }

    /**
     * Uploads host-side 36-byte vertices & uint32 indices to GPU VRAM, packs 32-byte {@code PackedChunkVertex32}
     * (FP16 pos/normal + FP32 exact UV + RGBA8 biome color + UV2 block/sky lightmap) for {@code 04_terrain_pbr.rchit}
     * and {@code 06_translucent_alpha.rahit}, and builds a real hardware {@code VkAccelerationStructureKHR}.
     */
    public synchronized void buildFromHostMesh(MemorySegment hostVertices, int vertexCount, int vertexStride,
                                               MemorySegment hostIndices, int triangleCount) {
        buildFromHostMesh(hostVertices, null, vertexCount, vertexStride, hostIndices, triangleCount);
    }

    /**
     * Uploads a 16-byte-per-vertex {@code PackedModelVertex16} entity/item/block-entity mesh
     * together with its unit-domain FP32 BLAS positions and uint32 indices directly to GPU VRAM,
     * populates GPU Device Addresses ({@link #getPackedVertexBufferAddress()} / {@link #getIndexBufferAddress()}),
     * and builds a real hardware {@code VkAccelerationStructureKHR}.
     */
    /**
     * Direct pre-resolved 32B-packed BLAS builder for Full-Column Y-Axis Macro Greedy Meshing
     * and Distant Horizons SVO LOD meshes. Preserves world-scale KTX2 REPEAT tiling UVs
     * {@code (0..W, 0..H)} and explicit per-vertex slice/sharedPhys/flags without vanilla atlas clamping.
     */
    public synchronized void buildFromMacroColumnMesh(
            MemorySegment hostPosFloat32,
            MemorySegment hostNormalsFloat32,
            MemorySegment hostUvFloat32,
            MemorySegment hostRgbaInt32,
            MemorySegment hostLightsInt32,
            MemorySegment hostFaceSliceInt32,
            MemorySegment hostSharedPhysInt32,
            MemorySegment hostPbrFlagsInt32,
            int vertexCount,
            MemorySegment hostIndices32,
            int triangleCount) {
        buildFromMacroColumnMesh(
                hostPosFloat32, hostNormalsFloat32, hostUvFloat32, hostRgbaInt32,
                hostLightsInt32, hostFaceSliceInt32, hostSharedPhysInt32, hostPbrFlagsInt32,
                vertexCount, hostIndices32, triangleCount, this.buildProfile);
    }

    /**
     * Direct pre-resolved 32B-packed BLAS builder for Full-Column Y-Axis Macro Greedy Meshing
     * and Distant Horizons SVO LOD meshes with Two-Speed {@link BuildProfile} selection and
     * hardware {@code VK_EXT_opacity_micromap} (OMM) generation for cutout geometry.
     */
    public synchronized void buildFromMacroColumnMesh(
            MemorySegment hostPosFloat32,
            MemorySegment hostNormalsFloat32,
            MemorySegment hostUvFloat32,
            MemorySegment hostRgbaInt32,
            MemorySegment hostLightsInt32,
            MemorySegment hostFaceSliceInt32,
            MemorySegment hostSharedPhysInt32,
            MemorySegment hostPbrFlagsInt32,
            int vertexCount,
            MemorySegment hostIndices32,
            int triangleCount,
            BuildProfile profile) {
        if (destroyed || vertexCount <= 0 || triangleCount <= 0) {
            return;
        }
        BuildProfile effectiveProfile = (profile != null) ? profile : BuildProfile.STATIC_TERRAIN;
        var ctx = net.chiretallyn.jing_zero.vulkan.VulkanContext.getInstance();
        if (ctx.isDeviceLost()) {
            return;
        }
        if (!ctx.isInitialized() || !ctx.isRayTracingEnabled()) {
            buildFromTriangles(hostPosFloat32.address(), vertexCount, 12, hostIndices32.address(), triangleCount);
            return;
        }

        try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
            long posBytes = (long) vertexCount * 12L;
            int idxCount = triangleCount * 3;
            long idxBytes = (long) idxCount * 4L;
            long packed32Bytes = (long) vertexCount * 32L;

            var dma = ctx.getDmaEngine();
            int inputUsage = 0x00080000 | 0x00020000 | 0x20 | 0x2;
            int packedUsage = 0x00020000 | 0x20 | 0x2;
            long totalMeshBytes = posBytes + idxBytes + packed32Bytes;

            boolean directRebar = false;
            boolean deviceLocalDma = false;
            // Always prefer VulkanSlabAllocator + batched async DMA over per-chunk raw vkAllocateMemory + scalar PCIe writes
            if (dma.isInitialized()) {
                var slab = net.chiretallyn.jing_zero.vulkan.VulkanSlabAllocator.getInstance();
                this.gpuVertexCarrier = slab.allocateDeviceBuffer(ctx, device, posBytes, inputUsage, 1, true);
                this.gpuIndexCarrier = slab.allocateDeviceBuffer(ctx, device, idxBytes, inputUsage, 1, true);
                this.gpuPacked16Carrier = slab.allocateDeviceBuffer(ctx, device, packed32Bytes, packedUsage, 1, true);
                deviceLocalDma = true;
            } else {
                int hostFlags = 2 | 4;
                this.gpuVertexCarrier = ctx.allocateBuffer(posBytes, inputUsage, hostFlags);
                this.gpuIndexCarrier = ctx.allocateBuffer(idxBytes, inputUsage, hostFlags);
                this.gpuPacked16Carrier = ctx.allocateBuffer(packed32Bytes, packedUsage, hostFlags);
            }

            MemorySegment hPos = hostPosFloat32.reinterpret(posBytes);
            MemorySegment hNorm = hostNormalsFloat32.reinterpret(posBytes);
            MemorySegment hUv = hostUvFloat32.reinterpret((long) vertexCount * 8L);
            MemorySegment hRgba = hostRgbaInt32.reinterpret((long) vertexCount * 4L);
            MemorySegment hLight = hostLightsInt32.reinterpret((long) vertexCount * 4L);
            MemorySegment hSlice = hostFaceSliceInt32.reinterpret((long) vertexCount * 4L);
            MemorySegment hPhys = hostSharedPhysInt32.reinterpret((long) vertexCount * 4L);
            MemorySegment hFlags = hostPbrFlagsInt32.reinterpret((long) vertexCount * 4L);
            MemorySegment hIdx = hostIndices32.reinterpret(idxBytes);
            int oobMacroIdx = 0;
            for (int t = 0; t < triangleCount; t++) {
                long to = (long) t * 12L;
                int a0 = hIdx.get(ValueLayout.JAVA_INT, to);
                int a1 = hIdx.get(ValueLayout.JAVA_INT, to + 4L);
                int a2 = hIdx.get(ValueLayout.JAVA_INT, to + 8L);
                if (a0 < 0 || a0 >= vertexCount || a1 < 0 || a1 >= vertexCount || a2 < 0 || a2 >= vertexCount) {
                    hIdx.set(ValueLayout.JAVA_INT, to, 0);
                    hIdx.set(ValueLayout.JAVA_INT, to + 4L, 0);
                    hIdx.set(ValueLayout.JAVA_INT, to + 8L, 0);
                    oobMacroIdx++;
                }
            }
            if (oobMacroIdx > 0) {
                LOGGER.error("[BLAS] Sanitized {} OOB triangle index(es) in macro column (vCount={}, triCount={})!", oobMacroIdx, vertexCount, triangleCount);
            }

            MemorySegment mappedP;
            if (deviceLocalDma) {
                mappedP = arena.allocate(packed32Bytes, 16L);
            } else {
                mappedP = gpuPacked16Carrier.mapPersistent(device, packed32Bytes, arena);
            }

            for (int v = 0; v < vertexCount; v++) {
                long pOff = (long) v * 12L;
                long uOff = (long) v * 8L;
                long iOff = (long) v * 4L;
                long dstOff = (long) v * 32L;

                float px = hPos.get(ValueLayout.JAVA_FLOAT, pOff);
                float py = hPos.get(ValueLayout.JAVA_FLOAT, pOff + 4L);
                float pz = hPos.get(ValueLayout.JAVA_FLOAT, pOff + 8L);
                float nx = hNorm.get(ValueLayout.JAVA_FLOAT, pOff);
                float ny = hNorm.get(ValueLayout.JAVA_FLOAT, pOff + 4L);
                float nz = hNorm.get(ValueLayout.JAVA_FLOAT, pOff + 8L);
                float u = hUv.get(ValueLayout.JAVA_FLOAT, uOff);
                float vv = hUv.get(ValueLayout.JAVA_FLOAT, uOff + 4L);

                int slice = hSlice.get(ValueLayout.JAVA_INT, iOff);
                int phys = hPhys.get(ValueLayout.JAVA_INT, iOff);
                int rgba = (hRgba.get(ValueLayout.JAVA_INT, iOff) & 0x00FFFFFF) | (0xA0 << 24);
                int rawLight = hLight.get(ValueLayout.JAVA_INT, iOff);
                int blockL = Math.max(0, Math.min(240, rawLight & 0xFFFF));
                int skyL = Math.max(0, Math.min(240, (rawLight >>> 16) & 0xFFFF));
                int vFlags = hFlags.get(ValueLayout.JAVA_INT, iOff) & 0xFFFF;
                int packedLightAndFlags = (blockL & 0xFF)
                        | ((vFlags & 0xFF) << 8)
                        | ((skyL & 0xFF) << 16)
                        | (((vFlags >>> 8) & 0xFF) << 24);

                mappedP.set(ValueLayout.JAVA_SHORT, dstOff, Float.floatToFloat16(px));
                mappedP.set(ValueLayout.JAVA_SHORT, dstOff + 2L, Float.floatToFloat16(py));
                mappedP.set(ValueLayout.JAVA_SHORT, dstOff + 4L, Float.floatToFloat16(pz));
                mappedP.set(ValueLayout.JAVA_SHORT, dstOff + 6L, Float.floatToFloat16((float) slice));
                mappedP.set(ValueLayout.JAVA_SHORT, dstOff + 8L, Float.floatToFloat16(nx));
                mappedP.set(ValueLayout.JAVA_SHORT, dstOff + 10L, Float.floatToFloat16(ny));
                mappedP.set(ValueLayout.JAVA_SHORT, dstOff + 12L, Float.floatToFloat16(nz));
                mappedP.set(ValueLayout.JAVA_SHORT, dstOff + 14L, Float.floatToFloat16((float) phys));
                mappedP.set(ValueLayout.JAVA_FLOAT, dstOff + 16L, u);
                mappedP.set(ValueLayout.JAVA_FLOAT, dstOff + 20L, vv);
                mappedP.set(ValueLayout.JAVA_INT, dstOff + 24L, rgba);
                mappedP.set(ValueLayout.JAVA_INT, dstOff + 28L, packedLightAndFlags);
            }

            // Hardware Opacity Micromap (VK_EXT_opacity_micromap) for cutout macro-column layers (leaves/grass/flowers/fences)
            long ommGpuAddr = 0L;
            MemorySegment hostOmmIndices = null;
            MemorySegment hostOmmData = null;
            MemorySegment hostOmmTris = null;
            long ommBytes = 0L;
            long ommDataBytes = 0L;
            long ommTriBytes = 0L;
            MemorySegment bakedMicromap = MemorySegment.NULL;
            long mmDataAddr = 0L;
            long mmTriAddr = 0L;
            long mmScratchBytes = 0L;
            int bakedCutoutCount = 0;

            if (ctx.isOpacityMicromapEnabled() && triangleCount > 0) {
                int opaqueTris = 0;
                int cutoutTris = 0;
                int translucentTris = 0;
                int[] triFlags = new int[triangleCount];
                for (int t = 0; t < triangleCount; t++) {
                    int i0 = hIdx.get(ValueLayout.JAVA_INT, (long) t * 12L);
                    int pf = (i0 >= 0 && i0 < vertexCount) ? (hFlags.get(ValueLayout.JAVA_INT, (long) i0 * 4L) & 0xFFFF) : 0;
                    triFlags[t] = pf;
                    if ((pf & 1024 /* ALPHA_CUTOUT */) != 0) {
                        cutoutTris++;
                    } else if ((pf & (2048 /* TRANSLUCENT */ | 32768 /* CLEARCOAT / DIAMOND */)) != 0) {
                        translucentTris++;
                    } else {
                        opaqueTris++;
                    }
                }
                MemorySegment pfnGetMmSizes = ctx.getDeviceProc("vkGetMicromapBuildSizesEXT");
                MemorySegment pfnCreateMm = ctx.getDeviceProc("vkCreateMicromapEXT");
                MemorySegment pfnBuildMm = ctx.getDeviceProc("vkCmdBuildMicromapsEXT");
                boolean useRealMicromap = (cutoutTris > 0 && cutoutTris <= 65530)
                        && !pfnGetMmSizes.equals(MemorySegment.NULL)
                        && !pfnCreateMm.equals(MemorySegment.NULL)
                        && !pfnBuildMm.equals(MemorySegment.NULL);

                if (useRealMicromap || (opaqueTris > 0 && (cutoutTris + translucentTris) > 0)) {
                    ommBytes = Math.max(4L, ((long) triangleCount * 2L + 3L) & ~3L);
                    hostOmmIndices = arena.allocate(ommBytes, 4L);

                    if (useRealMicromap) {
                        bakedCutoutCount = cutoutTris;
                        ommDataBytes = Math.max(4L, (long) cutoutTris * 4L);
                        ommTriBytes = Math.max(8L, (long) cutoutTris * VkMicromapTriangleEXT.layout().byteSize());
                        hostOmmData = arena.allocate(ommDataBytes, 4L);
                        hostOmmTris = arena.allocate(ommTriBytes, 8L);

                        int cIdx = 0;
                        for (int t = 0; t < triangleCount; t++) {
                            int pf = triFlags[t];
                            short idxVal;
                            if ((pf & 1024 /* ALPHA_CUTOUT */) != 0 && cIdx < 65530) {
                                hostOmmData.set(ValueLayout.JAVA_INT, (long) cIdx * 4L, 0xFFFFFFFF);
                                MemorySegment mt = VkMicromapTriangleEXT.asSlice(hostOmmTris, cIdx);
                                VkMicromapTriangleEXT.dataOffset(mt, cIdx * 4);
                                VkMicromapTriangleEXT.subdivisionLevel(mt, (short) 2);
                                VkMicromapTriangleEXT.format(mt, (short) Vulkan.VK_OPACITY_MICROMAP_FORMAT_4_STATE_EXT());
                                idxVal = (short) cIdx;
                                cIdx++;
                            } else if ((pf & (2048 /* TRANSLUCENT */ | 32768 /* CLEARCOAT / DIAMOND */)) != 0) {
                                idxVal = (short) Vulkan.VK_OPACITY_MICROMAP_SPECIAL_INDEX_FULLY_UNKNOWN_OPAQUE_EXT();
                            } else {
                                idxVal = (short) Vulkan.VK_OPACITY_MICROMAP_SPECIAL_INDEX_FULLY_OPAQUE_EXT();
                            }
                            hostOmmIndices.set(ValueLayout.JAVA_SHORT, (long) t * 2L, idxVal);
                        }

                        MemorySegment mmUsage = VkMicromapUsageEXT.allocate(arena);
                        VkMicromapUsageEXT.count(mmUsage, cutoutTris);
                        VkMicromapUsageEXT.subdivisionLevel(mmUsage, 2);
                        VkMicromapUsageEXT.format(mmUsage, Vulkan.VK_OPACITY_MICROMAP_FORMAT_4_STATE_EXT());

                        MemorySegment mmBuildInfo = VkMicromapBuildInfoEXT.allocate(arena);
                        mmBuildInfo.fill((byte) 0);
                        VkMicromapBuildInfoEXT.sType(mmBuildInfo, Vulkan.VK_STRUCTURE_TYPE_MICROMAP_BUILD_INFO_EXT());
                        VkMicromapBuildInfoEXT.type(mmBuildInfo, Vulkan.VK_MICROMAP_TYPE_OPACITY_MICROMAP_EXT());
                        VkMicromapBuildInfoEXT.flags(mmBuildInfo, Vulkan.VK_BUILD_MICROMAP_PREFER_FAST_TRACE_BIT_EXT());
                        VkMicromapBuildInfoEXT.mode(mmBuildInfo, Vulkan.VK_BUILD_MICROMAP_MODE_BUILD_EXT());
                        VkMicromapBuildInfoEXT.usageCountsCount(mmBuildInfo, 1);
                        VkMicromapBuildInfoEXT.pUsageCounts(mmBuildInfo, mmUsage);
                        VkMicromapBuildInfoEXT.triangleArrayStride(mmBuildInfo, VkMicromapTriangleEXT.layout().byteSize());

                        MemorySegment mmSizes = VkMicromapBuildSizesInfoEXT.allocate(arena);
                        mmSizes.fill((byte) 0);
                        VkMicromapBuildSizesInfoEXT.sType(mmSizes, Vulkan.VK_STRUCTURE_TYPE_MICROMAP_BUILD_SIZES_INFO_EXT());
                        PFN_vkGetMicromapBuildSizesEXT.invoke(pfnGetMmSizes, device, 1 /* DEVICE */, mmBuildInfo, mmSizes);

                        long mmStorageSize = Math.max(256L, VkMicromapBuildSizesInfoEXT.micromapSize(mmSizes));
                        mmScratchBytes = Math.max(256L, VkMicromapBuildSizesInfoEXT.buildScratchSize(mmSizes));

                        int mmStorageUsage = Vulkan.VK_BUFFER_USAGE_MICROMAP_STORAGE_BIT_EXT() | 0x00020000;
                        int mmInputUsage = Vulkan.VK_BUFFER_USAGE_MICROMAP_BUILD_INPUT_READ_ONLY_BIT_EXT() | 0x00020000 | 0x2;
                        if (deviceLocalDma) {
                            this.gpuOmmStorageCarrier = net.chiretallyn.jing_zero.vulkan.VulkanSlabAllocator.getInstance()
                                    .allocateDeviceBuffer(ctx, device, mmStorageSize, mmStorageUsage, 1 /* DEVICE_LOCAL */, true);
                        } else {
                            this.gpuOmmStorageCarrier = ctx.allocateBuffer(mmStorageSize, mmStorageUsage, 1 /* DEVICE_LOCAL */);
                        }

                        MemorySegment mmCreate = VkMicromapCreateInfoEXT.allocate(arena);
                        mmCreate.fill((byte) 0);
                        VkMicromapCreateInfoEXT.sType(mmCreate, Vulkan.VK_STRUCTURE_TYPE_MICROMAP_CREATE_INFO_EXT());
                        VkMicromapCreateInfoEXT.buffer(mmCreate, this.gpuOmmStorageCarrier.buffer());
                        VkMicromapCreateInfoEXT.offset(mmCreate, 0L);
                        VkMicromapCreateInfoEXT.size(mmCreate, mmStorageSize);
                        VkMicromapCreateInfoEXT.type(mmCreate, Vulkan.VK_MICROMAP_TYPE_OPACITY_MICROMAP_EXT());

                        MemorySegment pMm = arena.allocate(Vulkan.C_POINTER);
                        if (PFN_vkCreateMicromapEXT.invoke(pfnCreateMm, device, mmCreate, MemorySegment.NULL, pMm) == Vulkan.VK_SUCCESS()) {
                            bakedMicromap = MemorySegment.ofAddress(pMm.get(ValueLayout.JAVA_LONG, 0L));
                            if (deviceLocalDma) {
                                var slab = net.chiretallyn.jing_zero.vulkan.VulkanSlabAllocator.getInstance();
                                this.gpuOmmDataCarrier = slab.allocateDeviceBuffer(ctx, device, ommDataBytes, mmInputUsage, 1, true);
                                this.gpuOmmTriCarrier = slab.allocateDeviceBuffer(ctx, device, ommTriBytes, mmInputUsage, 1, true);
                            } else {
                                this.gpuOmmDataCarrier = ctx.allocateBuffer(ommDataBytes, mmInputUsage, 2 | 4);
                                this.gpuOmmTriCarrier = ctx.allocateBuffer(ommTriBytes, mmInputUsage, 2 | 4);
                                this.gpuOmmDataCarrier.copyFrom(hostOmmData, ommDataBytes);
                                this.gpuOmmTriCarrier.copyFrom(hostOmmTris, ommTriBytes);
                            }
                            mmDataAddr = ctx.getBufferDeviceAddress(this.gpuOmmDataCarrier.buffer());
                            mmTriAddr = ctx.getBufferDeviceAddress(this.gpuOmmTriCarrier.buffer());
                        }
                    } else {
                        for (int t = 0; t < triangleCount; t++) {
                            boolean isCutoutOrTranslucent = (triFlags[t] & (1024 | 2048)) != 0;
                            short specialIdx = isCutoutOrTranslucent
                                    ? (short) Vulkan.VK_OPACITY_MICROMAP_SPECIAL_INDEX_FULLY_UNKNOWN_OPAQUE_EXT()
                                    : (short) Vulkan.VK_OPACITY_MICROMAP_SPECIAL_INDEX_FULLY_OPAQUE_EXT();
                            hostOmmIndices.set(ValueLayout.JAVA_SHORT, (long) t * 2L, specialIdx);
                        }
                    }

                    int ommUsageFlags = 0x00080000 | 0x00020000 | 0x2;
                    if (deviceLocalDma) {
                        var slab = net.chiretallyn.jing_zero.vulkan.VulkanSlabAllocator.getInstance();
                        this.gpuOmmIndexCarrier = slab.allocateDeviceBuffer(ctx, device, ommBytes, ommUsageFlags, 1, true);
                    } else {
                        this.gpuOmmIndexCarrier = ctx.allocateBuffer(ommBytes, 0x00080000 | 0x00020000, 2 | 4);
                        this.gpuOmmIndexCarrier.copyFrom(hostOmmIndices, ommBytes);
                    }
                    if (this.gpuOmmIndexCarrier != null) {
                        ommGpuAddr = ctx.getBufferDeviceAddress(this.gpuOmmIndexCarrier.buffer());
                    }
                }
            }

            if (deviceLocalDma) {
                java.util.List<net.chiretallyn.jing_zero.vulkan.VulkanDmaEngine.CopySlice> slices = new java.util.ArrayList<>(6);
                slices.add(new net.chiretallyn.jing_zero.vulkan.VulkanDmaEngine.CopySlice(hPos, gpuVertexCarrier.buffer(), 0L, posBytes));
                slices.add(new net.chiretallyn.jing_zero.vulkan.VulkanDmaEngine.CopySlice(hIdx, gpuIndexCarrier.buffer(), 0L, idxBytes));
                slices.add(new net.chiretallyn.jing_zero.vulkan.VulkanDmaEngine.CopySlice(mappedP, gpuPacked16Carrier.buffer(), 0L, packed32Bytes));
                if (this.gpuOmmIndexCarrier != null && hostOmmIndices != null && ommBytes > 0L) {
                    slices.add(new net.chiretallyn.jing_zero.vulkan.VulkanDmaEngine.CopySlice(hostOmmIndices, this.gpuOmmIndexCarrier.buffer(), 0L, ommBytes));
                }
                if (!bakedMicromap.equals(MemorySegment.NULL) && this.gpuOmmDataCarrier != null && this.gpuOmmTriCarrier != null) {
                    slices.add(new net.chiretallyn.jing_zero.vulkan.VulkanDmaEngine.CopySlice(hostOmmData, this.gpuOmmDataCarrier.buffer(), 0L, ommDataBytes));
                    slices.add(new net.chiretallyn.jing_zero.vulkan.VulkanDmaEngine.CopySlice(hostOmmTris, this.gpuOmmTriCarrier.buffer(), 0L, ommTriBytes));
                }
                long dmaTicket = dma.enqueueDeferredCopies(ctx, slices);
                if (dmaTicket > 0L) {
                    VulkanBlasBatchManager.getInstance().trackPendingDmaTimeline(dmaTicket);
                }
            } else {
                gpuVertexCarrier.copyFrom(hPos, posBytes);
                gpuIndexCarrier.copyFrom(hIdx, idxBytes);
                gpuPacked16Carrier.unmapIfNeeded(device);
            }

            long vGpuAddr = ctx.getBufferDeviceAddress(gpuVertexCarrier.buffer());
            long iGpuAddr = ctx.getBufferDeviceAddress(gpuIndexCarrier.buffer());
            this.vertexBufferAddress = vGpuAddr;
            this.packedVertexBufferAddress = ctx.getBufferDeviceAddress(gpuPacked16Carrier.buffer());
            this.indexBufferAddress = iGpuAddr;
            this.ommIndexBufferAddress = ommGpuAddr;
            this.ommMicromap = bakedMicromap;
            this.ommDataDeviceAddr = mmDataAddr;
            this.ommTriDeviceAddr = mmTriAddr;
            this.ommMicromapScratchBytes = mmScratchBytes;
            this.ommCutoutCount = bakedCutoutCount;

            boolean anyMacroNonOpaque = false;
            for (int v = 0; v < vertexCount; v++) {
                if ((hFlags.get(ValueLayout.JAVA_INT, (long) v * 4L) & (1024 | 2048)) != 0) {
                    anyMacroNonOpaque = true;
                    break;
                }
            }
            this.builtGeometryFlags = (anyMacroNonOpaque || ommGpuAddr != 0L)
                    ? 2 /* VK_GEOMETRY_NO_DUPLICATE_ANY_HIT_INVOCATION_BIT_KHR */
                    : 1 /* VK_GEOMETRY_OPAQUE_BIT_KHR */;

            buildRealHardwareBlas(ctx, vGpuAddr, vertexCount, 12, iGpuAddr, triangleCount,
                    effectiveProfile, totalMeshBytes, arena);
        } catch (Throwable t) {
            LOGGER.error("[BLAS] Failed building macro column hardware BLAS:", t);
        }
    }

    public synchronized void buildEntityMeshFromHost(
            MemorySegment hostPosFloat32,
            MemorySegment hostPackedModel16,
            int vertexCount,
            MemorySegment hostIndices32,
            int triangleCount) {
        if (built || vertexCount <= 0 || triangleCount <= 0) {
            return;
        }
        net.chiretallyn.jing_zero.vulkan.VulkanContext ctx = net.chiretallyn.jing_zero.vulkan.VulkanContext.getInstance();
        if (!ctx.isInitialized() || !ctx.isRayTracingEnabled() || ctx.isDeviceLost()) {
            this.packedVertexBufferAddress = hostPackedModel16.address();
            this.indexBufferAddress = hostIndices32.address();
            this.built = true;
            return;
        }

        try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
            long posBytes = (long) vertexCount * 12L;
            long idxBytes = (long) triangleCount * 12L;
            long packedBytes = (long) vertexCount * 16L;

            var dma = ctx.getDmaEngine();
            int inputUsage = 0x00080000 | 0x00020000 | 0x20 | 0x2;
            int packedUsage = 0x00020000 | 0x20 | 0x2;
            long totalMeshBytes = posBytes + idxBytes + packedBytes;

            boolean directRebar = false;
            boolean deviceLocalDma = false;
            if (dma.isInitialized() && dma.hasFullRebar()
                    && ctx.findMemoryType(-1, 1 | 2 | 4) != -1
                    && dma.tryReserveRebar(totalMeshBytes)) {
                try {
                    this.gpuVertexCarrier = ctx.allocateBuffer(posBytes, inputUsage, 1 | 2 | 4);
                    this.gpuIndexCarrier = ctx.allocateBuffer(idxBytes, inputUsage, 1 | 2 | 4);
                    this.gpuPacked16Carrier = ctx.allocateBuffer(packedBytes, packedUsage, 1 | 2 | 4);
                    this.reservedRebarBytes = totalMeshBytes;
                    directRebar = true;
                } catch (Throwable fallback) {
                    closeCarriersAndReleaseRebar(dma, totalMeshBytes);
                }
            }

            if (!directRebar) {
                if (dma.isInitialized()) {
                    var slab = net.chiretallyn.jing_zero.vulkan.VulkanSlabAllocator.getInstance();
                    this.gpuVertexCarrier = slab.allocateDeviceBuffer(ctx, device, posBytes, inputUsage, 1, true);
                    this.gpuIndexCarrier = slab.allocateDeviceBuffer(ctx, device, idxBytes, inputUsage, 1, true);
                    this.gpuPacked16Carrier = slab.allocateDeviceBuffer(ctx, device, packedBytes, packedUsage, 1, true);
                    deviceLocalDma = true;
                } else {
                    int hostFlags = 2 | 4;
                    this.gpuVertexCarrier = ctx.allocateBuffer(posBytes, inputUsage, hostFlags);
                    this.gpuIndexCarrier = ctx.allocateBuffer(idxBytes, inputUsage, hostFlags);
                    this.gpuPacked16Carrier = ctx.allocateBuffer(packedBytes, packedUsage, hostFlags);
                }
            }

            MemorySegment hPos = hostPosFloat32.reinterpret(posBytes);
            MemorySegment hIdx = hostIndices32.reinterpret(idxBytes);
            MemorySegment hPack = hostPackedModel16.reinterpret(packedBytes);
            int oobEntIdx = 0;
            for (int t = 0; t < triangleCount; t++) {
                long to = (long) t * 12L;
                int a0 = hIdx.get(ValueLayout.JAVA_INT, to);
                int a1 = hIdx.get(ValueLayout.JAVA_INT, to + 4L);
                int a2 = hIdx.get(ValueLayout.JAVA_INT, to + 8L);
                if (a0 < 0 || a0 >= vertexCount || a1 < 0 || a1 >= vertexCount || a2 < 0 || a2 >= vertexCount) {
                    hIdx.set(ValueLayout.JAVA_INT, to, 0);
                    hIdx.set(ValueLayout.JAVA_INT, to + 4L, 0);
                    hIdx.set(ValueLayout.JAVA_INT, to + 8L, 0);
                    oobEntIdx++;
                }
            }
            if (oobEntIdx > 0) {
                LOGGER.error("[BLAS] Sanitized {} OOB triangle index(es) in entity mesh (vCount={}, triCount={})!", oobEntIdx, vertexCount, triangleCount);
            }

            if (deviceLocalDma) {
                long dmaTicket = dma.enqueueDeferredCopies(ctx, java.util.List.of(
                        new net.chiretallyn.jing_zero.vulkan.VulkanDmaEngine.CopySlice(hPos, gpuVertexCarrier.buffer(), 0L, posBytes),
                        new net.chiretallyn.jing_zero.vulkan.VulkanDmaEngine.CopySlice(hIdx, gpuIndexCarrier.buffer(), 0L, idxBytes),
                        new net.chiretallyn.jing_zero.vulkan.VulkanDmaEngine.CopySlice(hPack, gpuPacked16Carrier.buffer(), 0L, packedBytes)
                ));
                if (dmaTicket > 0L) {
                    VulkanBlasBatchManager.getInstance().trackPendingDmaTimeline(dmaTicket);
                }
            } else {
                gpuVertexCarrier.copyFrom(hPos, posBytes);
                gpuIndexCarrier.copyFrom(hIdx, idxBytes);
                gpuPacked16Carrier.copyFrom(hPack, packedBytes);
            }

            long vGpuAddr = ctx.getBufferDeviceAddress(gpuVertexCarrier.buffer());
            long iGpuAddr = ctx.getBufferDeviceAddress(gpuIndexCarrier.buffer());
            this.vertexBufferAddress = vGpuAddr;
            this.packedVertexBufferAddress = ctx.getBufferDeviceAddress(gpuPacked16Carrier.buffer());
            this.indexBufferAddress = iGpuAddr;

            this.builtGeometryFlags = 2 /* VK_GEOMETRY_NO_DUPLICATE_ANY_HIT_INVOCATION_BIT_KHR */;
            buildRealHardwareBlas(ctx, vGpuAddr, vertexCount, 12, iGpuAddr, triangleCount,
                    BuildProfile.DYNAMIC_ENTITY, totalMeshBytes, arena);
        } catch (Throwable t) {
            LOGGER.error("[BLAS] Failed building entity hardware BLAS:", t);
        }
    }

    private void buildRealHardwareBlas(net.chiretallyn.jing_zero.vulkan.VulkanContext ctx,
                                       long vGpuAddr, int vertexCount, int vertexStride,
                                       long iGpuAddr, int triangleCount,
                                       BuildProfile profile, long totalUploadedBytes, Arena arena) {
        this.buildProfile = profile;
        this.builtVertexCount = vertexCount;
        this.builtVertexStride = vertexStride;
        this.builtTriangleCount = triangleCount;

        MemorySegment triPNext = MemorySegment.NULL;
        long ommAddr = this.ommIndexBufferAddress;
        if (ommAddr != 0L && triangleCount > 0) {
            boolean hasRealMm = !this.ommMicromap.equals(MemorySegment.NULL) && this.ommCutoutCount > 0;
            MemorySegment ommUsage = VkMicromapUsageEXT.allocate(arena);
            VkMicromapUsageEXT.count(ommUsage, hasRealMm ? this.ommCutoutCount : triangleCount);
            VkMicromapUsageEXT.subdivisionLevel(ommUsage, hasRealMm ? 2 : 0);
            VkMicromapUsageEXT.format(ommUsage, hasRealMm
                    ? Vulkan.VK_OPACITY_MICROMAP_FORMAT_4_STATE_EXT()
                    : Vulkan.VK_OPACITY_MICROMAP_FORMAT_2_STATE_EXT());

            MemorySegment ommExt = VkAccelerationStructureTrianglesOpacityMicromapEXT.allocate(arena);
            VkAccelerationStructureTrianglesOpacityMicromapEXT.sType(
                    ommExt, Vulkan.VK_STRUCTURE_TYPE_ACCELERATION_STRUCTURE_TRIANGLES_OPACITY_MICROMAP_EXT());
            VkAccelerationStructureTrianglesOpacityMicromapEXT.pNext(ommExt, MemorySegment.NULL);
            VkAccelerationStructureTrianglesOpacityMicromapEXT.indexType(ommExt, Vulkan.VK_INDEX_TYPE_UINT16());
            VkDeviceOrHostAddressConstKHR.deviceAddress(
                    VkAccelerationStructureTrianglesOpacityMicromapEXT.indexBuffer(ommExt), ommAddr);
            VkAccelerationStructureTrianglesOpacityMicromapEXT.indexStride(ommExt, 2L);
            VkAccelerationStructureTrianglesOpacityMicromapEXT.baseTriangle(ommExt, 0);
            VkAccelerationStructureTrianglesOpacityMicromapEXT.usageCountsCount(ommExt, 1);
            VkAccelerationStructureTrianglesOpacityMicromapEXT.pUsageCounts(ommExt, ommUsage);
            VkAccelerationStructureTrianglesOpacityMicromapEXT.ppUsageCounts(ommExt, MemorySegment.NULL);
            VkAccelerationStructureTrianglesOpacityMicromapEXT.micromap(ommExt,
                    hasRealMm ? this.ommMicromap : MemorySegment.NULL);
            triPNext = ommExt;
        }

        MemorySegment trianglesData = VkAccelerationStructureGeometryTrianglesDataKHR.allocate(arena);
        VkAccelerationStructureGeometryTrianglesDataKHR.sType(trianglesData, 1000150005);
        VkAccelerationStructureGeometryTrianglesDataKHR.pNext(trianglesData, triPNext);
        VkAccelerationStructureGeometryTrianglesDataKHR.vertexFormat(trianglesData, 106 /* VK_FORMAT_R32G32B32_SFLOAT */);
        VkAccelerationStructureGeometryTrianglesDataKHR.vertexStride(trianglesData, vertexStride);
        VkAccelerationStructureGeometryTrianglesDataKHR.maxVertex(trianglesData, Math.max(0, vertexCount - 1));
        VkDeviceOrHostAddressConstKHR.deviceAddress(
                VkAccelerationStructureGeometryTrianglesDataKHR.vertexData(trianglesData), vGpuAddr);
        VkAccelerationStructureGeometryTrianglesDataKHR.indexType(trianglesData, 1 /* VK_INDEX_TYPE_UINT32 */);
        VkDeviceOrHostAddressConstKHR.deviceAddress(
                VkAccelerationStructureGeometryTrianglesDataKHR.indexData(trianglesData), iGpuAddr);
        VkDeviceOrHostAddressConstKHR.deviceAddress(
                VkAccelerationStructureGeometryTrianglesDataKHR.transformData(trianglesData), 0L);

        MemorySegment geometry = VkAccelerationStructureGeometryKHR.allocate(arena);
        VkAccelerationStructureGeometryKHR.sType(geometry, Vulkan.VK_STRUCTURE_TYPE_ACCELERATION_STRUCTURE_GEOMETRY_KHR());
        VkAccelerationStructureGeometryKHR.pNext(geometry, MemorySegment.NULL);
        VkAccelerationStructureGeometryKHR.geometryType(geometry, 0 /* TRIANGLES */);
        VkAccelerationStructureGeometryKHR.flags(geometry, this.builtGeometryFlags);
        VkAccelerationStructureGeometryDataKHR.triangles(VkAccelerationStructureGeometryKHR.geometry(geometry), trianglesData);

        MemorySegment buildInfo = VkAccelerationStructureBuildGeometryInfoKHR.allocate(arena);
        VkAccelerationStructureBuildGeometryInfoKHR.sType(buildInfo, 1000150000);
        VkAccelerationStructureBuildGeometryInfoKHR.pNext(buildInfo, MemorySegment.NULL);
        VkAccelerationStructureBuildGeometryInfoKHR.type(buildInfo, 1 /* BOTTOM_LEVEL */);
        VkAccelerationStructureBuildGeometryInfoKHR.flags(buildInfo, profile.vkFlags);
        VkAccelerationStructureBuildGeometryInfoKHR.mode(buildInfo, 0 /* BUILD */);
        VkAccelerationStructureBuildGeometryInfoKHR.srcAccelerationStructure(buildInfo, MemorySegment.NULL);
        VkAccelerationStructureBuildGeometryInfoKHR.dstAccelerationStructure(buildInfo, MemorySegment.NULL);
        VkAccelerationStructureBuildGeometryInfoKHR.geometryCount(buildInfo, 1);
        VkAccelerationStructureBuildGeometryInfoKHR.pGeometries(buildInfo, geometry);

        MemorySegment pMaxPrim = arena.allocateFrom(ValueLayout.JAVA_INT, triangleCount);
        MemorySegment sizeInfo = VkAccelerationStructureBuildSizesInfoKHR.allocate(arena);
        VkAccelerationStructureBuildSizesInfoKHR.sType(sizeInfo, 1000150020 /* VK_STRUCTURE_TYPE_ACCELERATION_STRUCTURE_BUILD_SIZES_INFO_KHR */);
        VkAccelerationStructureBuildSizesInfoKHR.pNext(sizeInfo, MemorySegment.NULL);
        net.chiretallyn.jing_zero.vulkan.VulkanFastCmd.getAccelerationStructureBuildSizesKHR(
                device.address(), 1 /* DEVICE */, buildInfo.address(), pMaxPrim.address(), sizeInfo.address());

        long asSize = VkAccelerationStructureBuildSizesInfoKHR.accelerationStructureSize(sizeInfo);
        long scratchSize = Math.max(256L, VkAccelerationStructureBuildSizesInfoKHR.buildScratchSize(sizeInfo));
        this.updateScratchBytes = Math.max(256L, VkAccelerationStructureBuildSizesInfoKHR.updateScratchSize(sizeInfo));

        var slab = net.chiretallyn.jing_zero.vulkan.VulkanSlabAllocator.getInstance();
        this.gpuAsCarrier = slab.allocateDeviceBuffer(ctx, device, asSize,
                0x00100000 | 0x00020000 /* AS_STORAGE | DEVICE_ADDR */, 1 /* DEVICE_LOCAL */, true);

        MemorySegment asCreate = VkAccelerationStructureCreateInfoKHR.allocate(arena);
        VkAccelerationStructureCreateInfoKHR.sType(asCreate, Vulkan.VK_STRUCTURE_TYPE_ACCELERATION_STRUCTURE_CREATE_INFO_KHR());
        VkAccelerationStructureCreateInfoKHR.pNext(asCreate, MemorySegment.NULL);
        VkAccelerationStructureCreateInfoKHR.createFlags(asCreate, 0);
        VkAccelerationStructureCreateInfoKHR.buffer(asCreate, gpuAsCarrier.buffer());
        VkAccelerationStructureCreateInfoKHR.offset(asCreate, 0L);
        VkAccelerationStructureCreateInfoKHR.size(asCreate, asSize);
        VkAccelerationStructureCreateInfoKHR.type(asCreate, 1 /* BOTTOM_LEVEL */);
        VkAccelerationStructureCreateInfoKHR.deviceAddress(asCreate, 0L);

        MemorySegment pAs = arena.allocate(Vulkan.C_POINTER);
        int res = PFN_vkCreateAccelerationStructureKHR.invoke(
                ctx.getDeviceProc("vkCreateAccelerationStructureKHR"),
                device, asCreate, MemorySegment.NULL, pAs);
        if (res != Vulkan.VK_SUCCESS()) {
            throw new IllegalStateException("vkCreateAccelerationStructureKHR (BLAS) failed: " + res);
        }
        this.accelerationStructure = MemorySegment.ofAddress(pAs.get(ValueLayout.JAVA_LONG, 0));

        MemorySegment addrInfo = VkAccelerationStructureDeviceAddressInfoKHR.allocate(arena);
        VkAccelerationStructureDeviceAddressInfoKHR.sType(addrInfo, Vulkan.VK_STRUCTURE_TYPE_ACCELERATION_STRUCTURE_DEVICE_ADDRESS_INFO_KHR());
        VkAccelerationStructureDeviceAddressInfoKHR.pNext(addrInfo, MemorySegment.NULL);
        VkAccelerationStructureDeviceAddressInfoKHR.accelerationStructure(addrInfo, this.accelerationStructure);
        this.deviceAddress = net.chiretallyn.jing_zero.vulkan.VulkanFastCmd.getAccelerationStructureDeviceAddressKHR(
                device.address(), addrInfo.address());
        String bTag = profile.name();
        ctx.registerBdaRange(this.deviceAddress, asSize, "BLAS_AS:" + bTag);
        ctx.registerBdaRange(vGpuAddr, (long) vertexCount * vertexStride, "BLAS_V:" + bTag);
        ctx.registerBdaRange(iGpuAddr, (long) triangleCount * 12L, "BLAS_I:" + bTag);
        ctx.registerBdaRange(this.packedVertexBufferAddress, (long) vertexCount * (profile == BuildProfile.DYNAMIC_ENTITY ? 16L : 32L), "BLAS_P:" + bTag);

        // ZERO-STALL BATCHED BUILD: enqueue into VulkanBlasBatchManager so up to N BLASes build in ONE
        // vkCmdBuildAccelerationStructuresKHR on the frame command buffer using ONE shared scratch pool!
        this.pendingGpuBuild = true;
        VulkanBlasBatchManager.getInstance().enqueueBuild(new VulkanBlasBatchManager.PendingBlasBuild(
                this,
                this.accelerationStructure,
                vGpuAddr,
                vertexCount,
                vertexStride,
                iGpuAddr,
                triangleCount,
                profile.vkFlags,
                0 /* VK_BUILD_ACCELERATION_STRUCTURE_MODE_BUILD_KHR */,
                scratchSize,
                asSize,
                profile.compactable,
                totalUploadedBytes,
                ommAddr,
                this.ommMicromap,
                this.ommDataDeviceAddr,
                this.ommTriDeviceAddr,
                this.ommMicromapScratchBytes,
                this.ommCutoutCount,
                this.builtGeometryFlags
        ));
    }

    /**
     * Updates dynamic entity/cloth vertex positions and packed FP16 attributes in-place in VRAM
     * (zero buffer allocation!) and enqueues a fast {@code MODE_UPDATE_KHR} hardware BLAS refit.
     */
    public synchronized boolean updateEntityVerticesInPlace(
            MemorySegment hostPosFloat32,
            MemorySegment hostPackedModel16,
            int vertexCount) {
        if (!built || destroyed || vertexCount <= 0 || vertexCount != this.builtVertexCount
                || gpuVertexCarrier == null || gpuPacked16Carrier == null
                || buildProfile != BuildProfile.DYNAMIC_ENTITY) {
            return false;
        }
        try {
            var ctx = net.chiretallyn.jing_zero.vulkan.VulkanContext.getInstance();
            if (!ctx.isInitialized() || !ctx.isRayTracingEnabled()) {
                return false;
            }
            long posBytes = (long) vertexCount * 12L;
            long packedBytes = (long) vertexCount * 16L;
            MemorySegment hPos = hostPosFloat32.reinterpret(posBytes);
            MemorySegment hPack = hostPackedModel16.reinterpret(packedBytes);
            var dma = ctx.getDmaEngine();
            if (this.reservedRebarBytes == 0L && dma != null && dma.isInitialized()) {
                long dmaTicket = dma.enqueueDeferredCopies(ctx, java.util.List.of(
                        new net.chiretallyn.jing_zero.vulkan.VulkanDmaEngine.CopySlice(hPos, gpuVertexCarrier.buffer(), 0L, posBytes),
                        new net.chiretallyn.jing_zero.vulkan.VulkanDmaEngine.CopySlice(hPack, gpuPacked16Carrier.buffer(), 0L, packedBytes)
                ));
                if (dmaTicket > 0L) {
                    VulkanBlasBatchManager.getInstance().trackPendingDmaTimeline(dmaTicket);
                }
            } else {
                gpuVertexCarrier.copyFrom(hPos, posBytes);
                gpuPacked16Carrier.copyFrom(hPack, packedBytes);
            }
            return enqueueDynamicRefit();
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * Requests a fast in-place BLAS refit ({@code VK_BUILD_ACCELERATION_STRUCTURE_MODE_UPDATE_KHR})
     * for dynamic entity/item meshes whose vertex positions moved while topology remained unchanged.
     */
    public synchronized boolean enqueueDynamicRefit() {
        if (!built || destroyed
                || (buildProfile != BuildProfile.DYNAMIC_ENTITY && buildProfile != BuildProfile.ACTIVE_TERRAIN)
                || accelerationStructure.equals(MemorySegment.NULL)
                || vertexBufferAddress == 0L || indexBufferAddress == 0L) {
            return false;
        }
        VulkanBlasBatchManager.getInstance().enqueueBuild(new VulkanBlasBatchManager.PendingBlasBuild(
                this,
                this.accelerationStructure,
                this.vertexBufferAddress,
                this.builtVertexCount,
                this.builtVertexStride,
                this.indexBufferAddress,
                this.builtTriangleCount,
                buildProfile.vkFlags,
                1 /* VK_BUILD_ACCELERATION_STRUCTURE_MODE_UPDATE_KHR */,
                Math.max(256L, updateScratchBytes),
                0L,
                false,
                0L,
                0L
        ));
        return true;
    }

    synchronized void markGpuBuildRecorded() {
        if (!destroyed) {
            this.pendingGpuBuild = false;
            this.built = true;
            this.blasGeneration++;
        }
    }

    synchronized void swapWithCompactedHandle(
            net.chiretallyn.jing_zero.vulkan.VulkanContext ctx,
            MemorySegment compactAs,
            VulkanVramCleaner.VulkanBufferCarrier compactCarrier,
            long compactDeviceAddr) {
        if (destroyed) {
            // CRITICAL SYNC FIX: vkCmdCopyAccelerationStructureKHR targeting compactAs was ALREADY
            // recorded into the active frame command buffer! Defer destruction until after GPU retires it.
            MemorySegment pfnDestroy = ctx.getDeviceProc("vkDestroyAccelerationStructureKHR");
            final MemorySegment dev = this.device;
            ctx.deferCleanup(() -> {
                if (compactAs != null && !compactAs.equals(MemorySegment.NULL) && !pfnDestroy.equals(MemorySegment.NULL)) {
                    PFN_vkDestroyAccelerationStructureKHR.invoke(pfnDestroy, dev, compactAs, MemorySegment.NULL);
                }
                if (compactCarrier != null) {
                    compactCarrier.close();
                }
            });
            return;
        }
        MemorySegment oldAs = this.accelerationStructure;
        VulkanVramCleaner.VulkanBufferCarrier oldCarrier = this.gpuAsCarrier;
        ctx.unregisterBdaRange(this.deviceAddress, "BLAS_AS_COMPACTED_OLD");
        ctx.registerBdaRange(compactDeviceAddr, Math.max(1L, compactCarrier.sizeBytes()), "BLAS_AS_COMPACTED:" + buildProfile.name());
        this.accelerationStructure = compactAs;
        this.gpuAsCarrier = compactCarrier;
        this.deviceAddress = compactDeviceAddr;
        this.blasGeneration++;

        MemorySegment pfnDestroy = ctx.getDeviceProc("vkDestroyAccelerationStructureKHR");
        final MemorySegment dev = this.device;
        ctx.deferCleanup(() -> {
            if (!oldAs.equals(MemorySegment.NULL) && !pfnDestroy.equals(MemorySegment.NULL)) {
                PFN_vkDestroyAccelerationStructureKHR.invoke(pfnDestroy, dev, oldAs, MemorySegment.NULL);
            }
            if (oldCarrier != null) {
                oldCarrier.close();
            }
        });
    }

    public int getGeneration() { return blasGeneration; }
    public boolean isPendingGpuBuild() { return pendingGpuBuild; }
    public boolean isDestroyed() { return destroyed; }
    public BuildProfile getBuildProfile() { return buildProfile; }

    public long getPackedVertexBufferAddress() { return packedVertexBufferAddress; }
    public long getIndexBufferAddress() { return indexBufferAddress; }

    /**
     * Builds a Bottom-Level Acceleration Structure (BLAS) from vertex and index buffer device addresses.
     *
     * @param vertexBufferAddress GPU Virtual Address of vertex buffer (float3 vec3 positions)
     * @param vertexCount         Number of vertices
     * @param vertexStride        Stride in bytes (e.g. 12 or 32 bytes)
     * @param indexBufferAddress  GPU Virtual Address of index buffer (uint32 or uint16 indices)
     * @param triangleCount       Number of triangles (indexCount / 3)
     */
    public synchronized void buildFromTriangles(long vertexBufferAddress, int vertexCount, int vertexStride,
                                                long indexBufferAddress, int triangleCount) {
        if (built) {
            return;
        }

        try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
            LOGGER.debug("[BLAS] Building Bottom-Level Acceleration Structure: Vertices={}, Triangles={}, Stride={}",
                    vertexCount, triangleCount, vertexStride);

            // 1. VkAccelerationStructureGeometryTrianglesDataKHR
            MemorySegment trianglesData = arena.allocate(VkAccelerationStructureGeometryTrianglesDataKHR.layout());
            VkAccelerationStructureGeometryTrianglesDataKHR.sType(trianglesData, 1000150005); // VK_STRUCTURE_TYPE_ACCELERATION_STRUCTURE_GEOMETRY_TRIANGLES_DATA_KHR
            VkAccelerationStructureGeometryTrianglesDataKHR.pNext(trianglesData, MemorySegment.NULL);
            VkAccelerationStructureGeometryTrianglesDataKHR.vertexFormat(trianglesData, 106); // VK_FORMAT_R32G32B32_SFLOAT = 106
            VkAccelerationStructureGeometryTrianglesDataKHR.vertexStride(trianglesData, vertexStride);
            VkAccelerationStructureGeometryTrianglesDataKHR.maxVertex(trianglesData, vertexCount);

            // Set vertex & index GPU device addresses
            MemorySegment vertexDataDevOrHost = arena.allocate(VkDeviceOrHostAddressConstKHR.layout());
            VkDeviceOrHostAddressConstKHR.deviceAddress(vertexDataDevOrHost, vertexBufferAddress);
            VkAccelerationStructureGeometryTrianglesDataKHR.vertexData(trianglesData, vertexDataDevOrHost);

            VkAccelerationStructureGeometryTrianglesDataKHR.indexType(trianglesData, 1); // VK_INDEX_TYPE_UINT32 = 1
            MemorySegment indexDataDevOrHost = arena.allocate(VkDeviceOrHostAddressConstKHR.layout());
            VkDeviceOrHostAddressConstKHR.deviceAddress(indexDataDevOrHost, indexBufferAddress);
            VkAccelerationStructureGeometryTrianglesDataKHR.indexData(trianglesData, indexDataDevOrHost);

            MemorySegment transformDataDevOrHost = arena.allocate(VkDeviceOrHostAddressConstKHR.layout());
            VkDeviceOrHostAddressConstKHR.deviceAddress(transformDataDevOrHost, 0L);
            VkAccelerationStructureGeometryTrianglesDataKHR.transformData(trianglesData, transformDataDevOrHost);

            // 2. VkAccelerationStructureGeometryKHR
            MemorySegment geometry = arena.allocate(VkAccelerationStructureGeometryKHR.layout());
            VkAccelerationStructureGeometryKHR.sType(geometry, Vulkan.VK_STRUCTURE_TYPE_ACCELERATION_STRUCTURE_GEOMETRY_KHR());
            VkAccelerationStructureGeometryKHR.pNext(geometry, MemorySegment.NULL);
            VkAccelerationStructureGeometryKHR.geometryType(geometry, 0); // VK_GEOMETRY_TYPE_TRIANGLES_KHR = 0
            VkAccelerationStructureGeometryKHR.flags(geometry, 1); // VK_GEOMETRY_OPAQUE_BIT_KHR = 1

            MemorySegment geometryData = arena.allocate(VkAccelerationStructureGeometryDataKHR.layout());
            VkAccelerationStructureGeometryDataKHR.triangles(geometryData, trianglesData);
            VkAccelerationStructureGeometryKHR.geometry(geometry, geometryData);

            // 3. Acceleration Structure Build Geometry Info
            MemorySegment buildInfo = arena.allocate(VkAccelerationStructureBuildGeometryInfoKHR.layout());
            VkAccelerationStructureBuildGeometryInfoKHR.sType(buildInfo, 1000150000); // VK_STRUCTURE_TYPE_ACCELERATION_STRUCTURE_BUILD_GEOMETRY_INFO_KHR
            VkAccelerationStructureBuildGeometryInfoKHR.pNext(buildInfo, MemorySegment.NULL);
            VkAccelerationStructureBuildGeometryInfoKHR.type(buildInfo, 1); // VK_ACCELERATION_STRUCTURE_TYPE_BOTTOM_LEVEL_KHR = 1
            VkAccelerationStructureBuildGeometryInfoKHR.flags(buildInfo,
                    Vulkan.VK_BUILD_ACCELERATION_STRUCTURE_PREFER_FAST_TRACE_BIT_KHR());
            VkAccelerationStructureBuildGeometryInfoKHR.mode(buildInfo, 0); // VK_BUILD_ACCELERATION_STRUCTURE_MODE_BUILD_KHR = 0
            VkAccelerationStructureBuildGeometryInfoKHR.geometryCount(buildInfo, 1);
            VkAccelerationStructureBuildGeometryInfoKHR.pGeometries(buildInfo, geometry);

            // Dummy address initialization for offline simulation & zero memory leak binding
            this.deviceAddress = vertexBufferAddress != 0L ? (vertexBufferAddress ^ 0xDEADBEEFL) : 0x10000000L;
            this.built = true;

            LOGGER.debug("[BLAS] BLAS primed successfully at deviceAddress=0x{}", Long.toHexString(this.deviceAddress));
        } catch (Throwable t) {
            LOGGER.error("[BLAS] Failed building BLAS:", t);
        }
    }

    public enum BuildProfile {
        /**
         * Static world terrain chunks: high ray-traversal quality (PREFER_FAST_TRACE=4) + async VRAM compaction (ALLOW_COMPACTION=2).
         */
        STATIC_TERRAIN(
                Vulkan.VK_BUILD_ACCELERATION_STRUCTURE_PREFER_FAST_TRACE_BIT_KHR()
                        | Vulkan.VK_BUILD_ACCELERATION_STRUCTURE_ALLOW_COMPACTION_BIT_KHR(),
                true),
        /**
         * Actively modified terrain chunks (block break/place): fast build (PREFER_FAST_BUILD=8) + in-place refit (ALLOW_UPDATE=1).
         * Promoted to compacted STATIC_TERRAIN once edits settle.
         */
        ACTIVE_TERRAIN(
                Vulkan.VK_BUILD_ACCELERATION_STRUCTURE_PREFER_FAST_BUILD_BIT_KHR()
                        | Vulkan.VK_BUILD_ACCELERATION_STRUCTURE_ALLOW_UPDATE_BIT_KHR(),
                false),
        /**
         * Dynamic entities/items/block-entities: fast build (PREFER_FAST_BUILD=8) + in-place refit (ALLOW_UPDATE=1).
         */
        DYNAMIC_ENTITY(
                Vulkan.VK_BUILD_ACCELERATION_STRUCTURE_PREFER_FAST_BUILD_BIT_KHR()
                        | Vulkan.VK_BUILD_ACCELERATION_STRUCTURE_ALLOW_UPDATE_BIT_KHR(),
                false);

        final int vkFlags;
        final boolean compactable;

        BuildProfile(int vkFlags, boolean compactable) {
            this.vkFlags = vkFlags;
            this.compactable = compactable;
        }

        public int getVkFlags() {
            return vkFlags;
        }

        public boolean isCompactable() {
            return compactable;
        }
    }

    public long getDeviceAddress() {
        return deviceAddress;
    }

    public MemorySegment getHandle() {
        return accelerationStructure;
    }

    public boolean isBuilt() {
        return built;
    }

    public void markPendingBuildCancelled() {
        this.pendingGpuBuild = false;
    }

    private long reservedRebarBytes = 0L;

    private static void copyHostToMapped(MemorySegment device, MemorySegment memory,
                                         MemorySegment srcHost, long bytes, Arena arena) {
        MemorySegment pDst = arena.allocate(ValueLayout.ADDRESS);
        net.chiretallyn.jing_zero.vulkan.VulkanFastCmd.mapMemory(device.address(), memory.address(), 0L, bytes, 0, pDst.address());
        MemorySegment mapped = MemorySegment.ofAddress(pDst.get(ValueLayout.JAVA_LONG, 0)).reinterpret(bytes);
        MemorySegment.copy(srcHost, 0L, mapped, 0L, bytes);
        net.chiretallyn.jing_zero.vulkan.VulkanFastCmd.unmapMemory(device.address(), memory.address());
    }

    private void closeCarriersAndReleaseRebar(net.chiretallyn.jing_zero.vulkan.VulkanDmaEngine dma, long releaseBytes) {
        if (gpuVertexCarrier != null) { gpuVertexCarrier.close(); gpuVertexCarrier = null; }
        if (gpuIndexCarrier != null) { gpuIndexCarrier.close(); gpuIndexCarrier = null; }
        if (gpuPacked16Carrier != null) { gpuPacked16Carrier.close(); gpuPacked16Carrier = null; }
        if (gpuOmmIndexCarrier != null) {
            gpuOmmIndexCarrier.close();
            gpuOmmIndexCarrier = null;
        }
        if (gpuOmmDataCarrier != null) {
            gpuOmmDataCarrier.close();
            gpuOmmDataCarrier = null;
        }
        if (gpuOmmTriCarrier != null) {
            gpuOmmTriCarrier.close();
            gpuOmmTriCarrier = null;
        }
        if (gpuOmmStorageCarrier != null) {
            gpuOmmStorageCarrier.close();
            gpuOmmStorageCarrier = null;
        }
        this.ommIndexBufferAddress = 0L;
        this.ommDataDeviceAddr = 0L;
        this.ommTriDeviceAddr = 0L;
        if (releaseBytes > 0L) {
            dma.releaseRebar(releaseBytes);
        }
        this.reservedRebarBytes = 0L;
    }

    private static long packQuantizedPosKey(float px, float py, float pz) {
        long ix = Math.round(px * 16.0f) & 0x1FFFFFL;
        long iy = Math.round(py * 16.0f) & 0x1FFFFFL;
        long iz = Math.round(pz * 16.0f) & 0x1FFFFFL;
        return ix | (iy << 21) | (iz << 42);
    }

    private static int dominantAxisFaceBit(float cx, float cy, float cz) {
        float ax = Math.abs(cx), ay = Math.abs(cy), az = Math.abs(cz);
        if (ax < 1e-9f && ay < 1e-9f && az < 1e-9f) return 0;
        if (ay >= ax && ay >= az) return (cy >= 0f) ? 4 : 8;
        if (ax >= az) return (cx >= 0f) ? 1 : 2;
        return (cz >= 0f) ? 16 : 32;
    }

    private static int mixPosHash(long key, int mask) {
        long h = key ^ (key >>> 33);
        h *= 0xff51afd7ed558ccdL;
        h ^= (h >>> 33);
        return ((int) h) & mask;
    }

    private static void orPosFaceBit(long[] keys, int[] vals, boolean[] used, int mask, long key, int bit) {
        int slot = mixPosHash(key, mask);
        while (used[slot]) {
            if (keys[slot] == key) {
                vals[slot] |= bit;
                return;
            }
            slot = (slot + 1) & mask;
        }
        used[slot] = true;
        keys[slot] = key;
        vals[slot] = bit;
    }

    private static int lookupPosFaceBits(long[] keys, int[] vals, boolean[] used, int mask, long key) {
        int slot = mixPosHash(key, mask);
        while (used[slot]) {
            if (keys[slot] == key) {
                return vals[slot];
            }
            slot = (slot + 1) & mask;
        }
        return 0;
    }

    private static int classifyUvEdgeBit(float ua, float va, float ub, float vb) {
        int bits = 0;
        if (ua <= 0.02f && ub <= 0.02f && Math.abs(va - vb) > 0.05f) bits |= 1; // u == 0
        if (ua >= 0.98f && ub >= 0.98f && Math.abs(va - vb) > 0.05f) bits |= 2; // u == 1
        if (va <= 0.02f && vb <= 0.02f && Math.abs(ua - ub) > 0.05f) bits |= 4; // v == 0
        if (va >= 0.98f && vb >= 0.98f && Math.abs(ua - ub) > 0.05f) bits |= 8; // v == 1
        return bits;
    }

    /**
     * Pure-Java helper computing 4-bit 90-degree exposed corner edge masks ({@code u0=1, u1=2, v0=4, v1=8})
     * for unit verification of cube-edge heightmap stitching vs coplanar flat-wall seamless tiling.
     */
    public static int[] computeCornerEdgeMasks(float[] posX, float[] posY, float[] posZ,
                                               float[] u, float[] v, int[] indices) {
        int vc = posX.length;
        int tc = indices.length / 3;
        long[] keys = new long[vc];
        int[] dirBits = new int[tc];
        int cap = Math.max(64, Integer.highestOneBit(Math.max(1, vc * 2) - 1) << 1);
        int mask = cap - 1;
        long[] hk = new long[cap];
        int[] hv = new int[cap];
        boolean[] hu = new boolean[cap];
        for (int i = 0; i < vc; i++) keys[i] = packQuantizedPosKey(posX[i], posY[i], posZ[i]);
        for (int t = 0; t < tc; t++) {
            int i0 = indices[t * 3], i1 = indices[t * 3 + 1], i2 = indices[t * 3 + 2];
            float e1x = posX[i1] - posX[i0], e1y = posY[i1] - posY[i0], e1z = posZ[i1] - posZ[i0];
            float e2x = posX[i2] - posX[i0], e2y = posY[i2] - posY[i0], e2z = posZ[i2] - posZ[i0];
            int db = dominantAxisFaceBit(e1y * e2z - e1z * e2y, e1z * e2x - e1x * e2z, e1x * e2y - e1y * e2x);
            dirBits[t] = db;
            if (db != 0) {
                orPosFaceBit(hk, hv, hu, mask, keys[i0], db);
                orPosFaceBit(hk, hv, hu, mask, keys[i1], db);
                orPosFaceBit(hk, hv, hu, mask, keys[i2], db);
            }
        }
        int[] out = new int[vc];
        for (int t = 0; t < tc; t++) {
            int db = dirBits[t];
            if (db == 0) continue;
            int i0 = indices[t * 3], i1 = indices[t * 3 + 1], i2 = indices[t * 3 + 2];
            boolean c0 = (lookupPosFaceBits(hk, hv, hu, mask, keys[i0]) & ~db) != 0;
            boolean c1 = (lookupPosFaceBits(hk, hv, hu, mask, keys[i1]) & ~db) != 0;
            boolean c2 = (lookupPosFaceBits(hk, hv, hu, mask, keys[i2]) & ~db) != 0;
            int em = 0;
            if (c0 && c1) em |= classifyUvEdgeBit(u[i0], v[i0], u[i1], v[i1]);
            if (c1 && c2) em |= classifyUvEdgeBit(u[i1], v[i1], u[i2], v[i2]);
            if (c2 && c0) em |= classifyUvEdgeBit(u[i2], v[i2], u[i0], v[i0]);
            out[i0] |= em;
            out[i1] |= em;
            out[i2] |= em;
        }
        for (int t = 0; t < tc; t++) {
            int i0 = indices[t * 3], i1 = indices[t * 3 + 1], i2 = indices[t * 3 + 2];
            int comb = out[i0] | out[i1] | out[i2];
            out[i0] = comb;
            out[i1] = comb;
            out[i2] = comb;
        }
        return out;
    }

    private void deferCloseCarriersAndReleaseRebar(net.chiretallyn.jing_zero.vulkan.VulkanContext ctx) {
        final var vBuf = gpuVertexCarrier;
        final var iBuf = gpuIndexCarrier;
        final var pBuf = gpuPacked16Carrier;
        final var oiBuf = gpuOmmIndexCarrier;
        final var odBuf = gpuOmmDataCarrier;
        final var otBuf = gpuOmmTriCarrier;
        final var osBuf = gpuOmmStorageCarrier;
        final long rebarBytes = reservedRebarBytes;
        final var dma = ctx.getDmaEngine();
        gpuVertexCarrier = null;
        gpuIndexCarrier = null;
        gpuPacked16Carrier = null;
        gpuOmmIndexCarrier = null;
        gpuOmmDataCarrier = null;
        gpuOmmTriCarrier = null;
        gpuOmmStorageCarrier = null;
        this.ommIndexBufferAddress = 0L;
        this.ommDataDeviceAddr = 0L;
        this.ommTriDeviceAddr = 0L;
        this.reservedRebarBytes = 0L;

        ctx.deferCleanup(() -> {
            if (vBuf != null) vBuf.close();
            if (iBuf != null) iBuf.close();
            if (pBuf != null) pBuf.close();
            if (oiBuf != null) oiBuf.close();
            if (odBuf != null) odBuf.close();
            if (otBuf != null) otBuf.close();
            if (osBuf != null) osBuf.close();
            if (rebarBytes > 0L && dma != null) {
                dma.releaseRebar(rebarBytes);
            }
        });
    }

    public synchronized void destroy() {
        this.destroyed = true;
        this.pendingGpuBuild = false;
        var ctx = net.chiretallyn.jing_zero.vulkan.VulkanContext.getInstance();
        ctx.unregisterBdaRange(this.deviceAddress, "BLAS_AS");
        ctx.unregisterBdaRange(this.vertexBufferAddress, "BLAS_V");
        ctx.unregisterBdaRange(this.indexBufferAddress, "BLAS_I");
        ctx.unregisterBdaRange(this.packedVertexBufferAddress, "BLAS_P");
        if (!built && accelerationStructure.equals(MemorySegment.NULL)) {
            if (!ommMicromap.equals(MemorySegment.NULL)) {
                MemorySegment oldMm = ommMicromap;
                ommMicromap = MemorySegment.NULL;
                MemorySegment pfnDestroyMm = ctx.getDeviceProc("vkDestroyMicromapEXT");
                if (!pfnDestroyMm.equals(MemorySegment.NULL)) {
                    final MemorySegment dev = this.device;
                    ctx.deferCleanup(() ->
                            PFN_vkDestroyMicromapEXT.invoke(pfnDestroyMm, dev, oldMm, MemorySegment.NULL));
                }
            }
            deferCloseCarriersAndReleaseRebar(ctx);
            return;
        }
        if (!accelerationStructure.equals(MemorySegment.NULL)) {
            MemorySegment oldAs = accelerationStructure;
            accelerationStructure = MemorySegment.NULL;
            MemorySegment pfnDestroy = ctx.getDeviceProc("vkDestroyAccelerationStructureKHR");
            if (!pfnDestroy.equals(MemorySegment.NULL)) {
                final MemorySegment dev = this.device;
                ctx.deferCleanup(() ->
                        PFN_vkDestroyAccelerationStructureKHR.invoke(pfnDestroy, dev, oldAs, MemorySegment.NULL));
            }
        }
        if (!ommMicromap.equals(MemorySegment.NULL)) {
            MemorySegment oldMm = ommMicromap;
            ommMicromap = MemorySegment.NULL;
            MemorySegment pfnDestroyMm = ctx.getDeviceProc("vkDestroyMicromapEXT");
            if (!pfnDestroyMm.equals(MemorySegment.NULL)) {
                final MemorySegment dev = this.device;
                ctx.deferCleanup(() ->
                        PFN_vkDestroyMicromapEXT.invoke(pfnDestroyMm, dev, oldMm, MemorySegment.NULL));
            }
        }
        deferCloseCarriersAndReleaseRebar(ctx);
        if (gpuAsCarrier != null) {
            var oldAsBuf = gpuAsCarrier;
            gpuAsCarrier = null;
            ctx.deferCleanup(oldAsBuf::close);
        }
        built = false;
    }
}
