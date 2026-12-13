package net.chiretallyn.jing_zero.terrain;

import net.chiretallyn.jing_zero.memory.TbbArena;
import net.chiretallyn.jing_zero.vulkan.VulkanContext;
import net.chiretallyn.jing_zero.vulkan.rt.VulkanBLAS;
import net.chiretallyn.jing_zero.vulkan.texture.VulkanPbrMaterialManager;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.Arrays;

/**
 * <h1>Full-Column Y-Axis Macro Greedy Mesher (16 x fullWorldHeight x 16)</h1>
 * Replaces per-16x16x16 section meshing with whole-column 3-axis greedy meshing across
 * the entire dimension height (e.g. Overworld -64..320 = 384 blocks) and pairs greedy
 * quads directly with KTX2 2D-Array hardware REPEAT tiling {@code UV = (0..W, 0..H)}.
 */
public final class FullColumnGreedyMesher {

    /**
     * Thread-local scratch memory pool eliminating per-column GC pressure and heap churn across
     * background oneTBB/worker meshing threads.
     */
    private static final ThreadLocal<ColumnMesherScratch> SCRATCH_POOL =
            ThreadLocal.withInitial(ColumnMesherScratch::new);

    private FullColumnGreedyMesher() {
    }

    /**
     * Packs a local chunk vertex into a compact 8-byte ({@code uvec2}) quantized representation for
     * ultra-low-bandwidth vertex pulling (36B -> 8B, 4.5x memory bandwidth reduction):
     * <ul>
     *   <li>Low 32b ({@code uvec2.x}): X (9b, 1/16 blk), Y (14b, 1/16 blk up to 1024m), Z (9b, 1/16 blk)</li>
     *   <li>High 32b ({@code uvec2.y}): faceDir (3b), faceSlice (16b), blockLight (4b), skyLight (4b), flagsLow (5b)</li>
     * </ul>
     */
    public static long packQuantizedVertex8B(float lx, float ly, float lz, int faceDir3Bit,
                                             int faceSlice, int packedLight, int pbrFlags) {
        int qx = Math.max(0, Math.min(511, Math.round(lx * 16.0f)));
        int qy = Math.max(0, Math.min(16383, Math.round(ly * 16.0f)));
        int qz = Math.max(0, Math.min(511, Math.round(lz * 16.0f)));
        int w0 = (qx & 0x1FF) | ((qy & 0x3FFF) << 9) | ((qz & 0x1FF) << 23);

        int bL = Math.max(0, Math.min(15, (packedLight & 0xFFFF) >>> 4));
        int sL = Math.max(0, Math.min(15, ((packedLight >>> 16) & 0xFFFF) >>> 4));
        int w1 = (faceDir3Bit & 0x7)
                | ((faceSlice & 0xFFFF) << 3)
                | ((bL & 0xF) << 19)
                | ((sL & 0xF) << 23)
                | ((pbrFlags & 0x1F) << 27);
        return (w0 & 0xFFFFFFFFL) | (((long) w1) << 32);
    }

    /**
     * Deterministic 2D R2 / interleaved-gradient blue-noise value in {@code [0, 1)} for
     * 1-chunk stochastic Greedy Mesh &lt;-&gt; Distant Horizons SVO horizon seam blending.
     */
    public static float evalHorizonTransitionBlueNoise(int x, int z) {
        double v = 52.9829189 * ((0.06711056 * x + 0.00583715 * z) % 1.0);
        double frac = v - Math.floor(v);
        return (float) (frac < 0.0 ? frac + 1.0 : frac);
    }

    /**
     * Synchronous convenience wrapper: builds CPU greedy column data and uploads to GPU BLAS.
     */
    public static MacroColumnMesh buildColumnMesh(Level level, LevelChunk chunk) {
        return buildColumnMesh(level, chunk, VulkanBLAS.BuildProfile.STATIC_TERRAIN);
    }

    public static MacroColumnMesh buildColumnMesh(Level level, LevelChunk chunk, VulkanBLAS.BuildProfile profile) {
        VulkanContext ctx = VulkanContext.getInstance();
        if (level == null || chunk == null || !ctx.isInitialized() || !ctx.isRayTracingEnabled()) {
            return null;
        }
        int cx = chunk.getPos().x;
        int cz = chunk.getPos().z;
        LevelChunk north = level.getChunkSource().getChunkNow(cx, cz - 1);
        LevelChunk south = level.getChunkSource().getChunkNow(cx, cz + 1);
        LevelChunk west = level.getChunkSource().getChunkNow(cx - 1, cz);
        LevelChunk east = level.getChunkSource().getChunkNow(cx + 1, cz);
        ColumnCpuData cpu = buildColumnCpuData(level, chunk, north, south, west, east);
        return (cpu != null) ? uploadColumnMesh(cpu, profile) : null;
    }

    /**
     * Pure CPU-side 64-bit Binary Greedy Mesher + 4x4x4 occupancy early-skip + 8B quantized packing.
     * Safe to invoke on background oneTBB/worker threads with zero Vulkan calls and thread-local pooled scratch.
     */
    public static ColumnCpuData buildColumnCpuData(
            Level level, LevelChunk chunk,
            LevelChunk northChunk, LevelChunk southChunk, LevelChunk westChunk, LevelChunk eastChunk) {
        if (level == null || chunk == null) {
            return null;
        }

        int minY = chunk.getMinBuildHeight();
        int maxY = chunk.getMaxBuildHeight();
        int height = maxY - minY;
        if (height <= 0 || height > 1024) {
            return null;
        }

        int chunkX = chunk.getPos().x;
        int chunkZ = chunk.getPos().z;
        int minBlockX = chunk.getPos().getMinBlockX();
        int minBlockZ = chunk.getPos().getMinBlockZ();

        LevelChunkSection[] sections = chunk.getSections();
        int secCount = sections.length;

        // Track min/max non-air Y range to skip empty sky/void layers quickly
        int activeMinSec = secCount;
        int activeMaxSec = -1;
        for (int s = 0; s < secCount; s++) {
            LevelChunkSection sec = sections[s];
            if (sec != null && !sec.hasOnlyAir()) {
                if (s < activeMinSec) activeMinSec = s;
                if (s > activeMaxSec) activeMaxSec = s;
            }
        }
        if (activeMaxSec < activeMinSec) {
            return new ColumnCpuData(chunkX, chunkZ, minY, null, null, null, 0, 0);
        }

        int yStart = activeMinSec * 16;
        int yEnd = Math.min(height, (activeMaxSec + 1) * 16);
        int activeH = yEnd - yStart;
        int slabCount = (activeH + 63) >> 6;
        int subVolYCount = (activeH + 3) >> 2;
        int subVolCount = subVolYCount * 16; // 4x4 sub-volumes per 4-block Y slice

        ColumnMesherScratch scratch = SCRATCH_POOL.get();
        scratch.prepare(activeH, slabCount, subVolCount);

        LayerBuilder opaque = scratch.opaque;
        LayerBuilder cutout = scratch.cutout;
        LayerBuilder translucent = scratch.translucent;

        VulkanPbrMaterialManager pbrMgr = VulkanPbrMaterialManager.getInstance();
        Minecraft mc = Minecraft.getInstance();
        BlockPos.MutableBlockPos mPos = scratch.mPos;
        BlockPos.MutableBlockPos nPos = scratch.nPos;

        // Classify column blocks into pooled byte occupancy + 4x4x4 sub-volume masks + 64-bit vertical opaque column masks
        byte[] voxelKind = scratch.voxelKind;
        BlockState[] states = scratch.states;
        long[] subVolAnyMask = scratch.subVolAnyMask;
        long[] subVolOpaqueMask = scratch.subVolOpaqueMask;
        long[] colOpaqueSlabs = scratch.colOpaqueSlabs;
        long[] colAnySlabs = scratch.colAnySlabs;

        for (int ly = yStart; ly < yEnd; ly++) {
            int secIdx = ly >> 4;
            LevelChunkSection sec = sections[secIdx];
            if (sec == null || sec.hasOnlyAir()) continue;
            int ry = ly - yStart;
            int sy = ly & 15;
            int yOff = ry * 256;
            int slabIdx = ry >> 6;
            long yBit = 1L << (ry & 63);
            int slabOff = slabIdx * 256;
            int svYBase = (ry >> 2) * 16;
            int svBitY = (ry & 3) << 4;

            for (int lz = 0; lz < 16; lz++) {
                int zOff = yOff + lz * 16;
                int svZBase = svYBase + ((lz >> 2) << 2);
                int svBitYZ = svBitY | ((lz & 3) << 2);
                int colZOff = slabOff + lz * 16;

                for (int lx = 0; lx < 16; lx++) {
                    BlockState st = sec.getBlockState(lx, sy, lz);
                    if (st.isAir()) continue;
                    int idx = zOff + lx;
                    states[idx] = st;
                    mPos.set(minBlockX + lx, minY + ly, minBlockZ + lz);
                    byte k = classifyFullVoxel(level, st, mPos);
                    voxelKind[idx] = k;

                    int svIdx = svZBase + (lx >> 2);
                    long svBit = 1L << (svBitYZ | (lx & 3));
                    subVolAnyMask[svIdx] |= svBit;
                    colAnySlabs[colZOff + lx] |= yBit;
                    if (k == 1) {
                        subVolOpaqueMask[svIdx] |= svBit;
                        colOpaqueSlabs[colZOff + lx] |= yBit;
                    } else if (k == 0) {
                        emitNonFullBlockGeometry(level, chunk, st, mPos, minBlockX, minY, minBlockZ,
                                mc, pbrMgr, opaque, cutout, translucent);
                    }
                }
            }
        }

        // Compute O(1) buried-solid 4x4x4 sub-volume skip mask (completely solid 4x4x4 surrounded by 6 solid 4x4x4s)
        int skippedSubVolumes = 0;
        boolean[] subVolFullyBuried = scratch.subVolFullyBuried;
        for (int svy = 0; svy < subVolYCount; svy++) {
            int yBase = svy * 16;
            for (int svz = 0; svz < 4; svz++) {
                for (int svx = 0; svx < 4; svx++) {
                    int svIdx = yBase + (svz << 2) + svx;
                    if (subVolAnyMask[svIdx] == 0L) {
                        subVolFullyBuried[svIdx] = true;
                        skippedSubVolumes++;
                        continue;
                    }
                    // Interior sub-volume completely opaque and all 6 neighbor sub-volumes completely opaque -> zero exposed faces!
                    if (subVolOpaqueMask[svIdx] == -1L
                            && svx > 0 && svx < 3 && svz > 0 && svz < 3 && svy > 0 && svy < subVolYCount - 1
                            && subVolOpaqueMask[svIdx - 1] == -1L
                            && subVolOpaqueMask[svIdx + 1] == -1L
                            && subVolOpaqueMask[svIdx - 4] == -1L
                            && subVolOpaqueMask[svIdx + 4] == -1L
                            && subVolOpaqueMask[svIdx - 16] == -1L
                            && subVolOpaqueMask[svIdx + 16] == -1L) {
                        subVolFullyBuried[svIdx] = true;
                        skippedSubVolumes++;
                    } else {
                        subVolFullyBuried[svIdx] = false;
                    }
                }
            }
        }

        // Full-Column 3-Axis 64-Bit Binary Greedy Meshing across active column height [yStart .. yEnd)
        long[] maskKey = scratch.maskKey;
        int[] maskRgba = scratch.maskRgba;
        int[] maskLight = scratch.maskLight;
        int[] maskFlags = scratch.maskFlags;
        byte[] maskLayer = scratch.maskLayer;

        // Axis 0: Y faces (UP=+Y, DOWN=-Y) -> 64-bit vertical binary culling (colMask & ~(colMask >>> 1))
        for (Direction dir : new Direction[]{Direction.UP, Direction.DOWN}) {
            int dy = dir.getStepY();
            float ny = (float) dy;
            boolean isUp = (dir == Direction.UP);
            for (int ly = yStart; ly < yEnd; ly++) {
                int ry = ly - yStart;
                int svYBase = (ry >> 2) * 16;
                int slabIdx = ry >> 6;
                int bitPos = ry & 63;
                long bitMask = 1L << bitPos;
                int slabOff = slabIdx * 256;

                // O(1) empty Y-slice check via 4x4x4 sub-volume masks
                boolean sliceHasWork = false;
                for (int sv = 0; sv < 16; sv++) {
                    if (!subVolFullyBuried[svYBase + sv]) {
                        sliceHasWork = true;
                        break;
                    }
                }
                if (!sliceHasWork) continue;

                Arrays.fill(maskKey, 0, 256, 0L);
                boolean anyFaceInSlice = false;
                for (int lz = 0; lz < 16; lz++) {
                    int svZBase = svYBase + ((lz >> 2) << 2);
                    int colZOff = slabOff + lz * 16;
                    for (int lx = 0; lx < 16; lx++) {
                        if (subVolFullyBuried[svZBase + (lx >> 2)]) continue;
                        int colIdx = colZOff + lx;
                        if ((colAnySlabs[colIdx] & bitMask) == 0L) continue;

                        int idx = ry * 256 + lz * 16 + lx;
                        byte k = voxelKind[idx];
                        if (k == 0) continue;

                        // 64-bit binary fast-path for interior opaque Y-faces: solidMask & ~(solidMask >>> 1) / << 1
                        if (k == 1) {
                            long selfMask = colOpaqueSlabs[colIdx];
                            boolean occludedByOpaque;
                            if (isUp) {
                                if (bitPos < 63) {
                                    occludedByOpaque = ((selfMask & ~(selfMask >>> 1)) & bitMask) == 0L;
                                } else if (slabIdx + 1 < slabCount) {
                                    occludedByOpaque = (colOpaqueSlabs[(slabIdx + 1) * 256 + lz * 16 + lx] & 1L) != 0L;
                                } else {
                                    occludedByOpaque = false;
                                }
                            } else {
                                if (bitPos > 0) {
                                    occludedByOpaque = ((selfMask & ~(selfMask << 1)) & bitMask) == 0L;
                                } else if (slabIdx > 0) {
                                    occludedByOpaque = (colOpaqueSlabs[(slabIdx - 1) * 256 + lz * 16 + lx] & (1L << 63)) != 0L;
                                } else {
                                    occludedByOpaque = false;
                                }
                            }
                            if (occludedByOpaque) continue;
                        } else {
                            byte nk = sampleNeighborKind(voxelKind, states, level, northChunk, southChunk, westChunk, eastChunk,
                                    lx, ly + dy, lz, yStart, yEnd, minBlockX, minY, minBlockZ, nPos);
                            if (!shouldEmitFace(k, nk)) continue;
                        }

                        BlockState st = states[idx];
                        mPos.set(minBlockX + lx, minY + ly, minBlockZ + lz);
                        nPos.set(minBlockX + lx, minY + ly + dy, minBlockZ + lz);
                        var resolved = pbrMgr.resolveBlockStateFaceMaterial(st, dir);
                        int tint = resolveTintColor(mc, level, st, mPos, resolved);
                        int light = samplePackedLight(level, nPos);
                        int layer = k == 2 ? 2 : (k == 3 ? 3 : 1);
                        int mIdx = lz * 16 + lx;
                        maskKey[mIdx] = packGreedyKey(resolved.faceSlice(), resolved.sharedPhysicsSlice(), resolved.pbrFlags(), tint, light, layer);
                        maskRgba[mIdx] = tint;
                        maskLight[mIdx] = light;
                        maskFlags[mIdx] = resolved.pbrFlags();
                        maskLayer[mIdx] = (byte) layer;
                        anyFaceInSlice = true;
                    }
                }
                if (!anyFaceInSlice) continue;
                final float yPlane = (float) (ly + (isUp ? 1 : 0));
                greedyMerge2D(maskKey, maskRgba, maskLight, maskFlags, maskLayer, 16, 16,
                        (u0, v0, w, h, key, rgba, light, flags, layer) -> {
                            int slice = (int) (key & 0xFFFFL);
                            int phys = (int) ((key >>> 16) & 0xFFFFL);
                            LayerBuilder lb = pickLayer(layer, opaque, cutout, translucent);
                            if (isUp) {
                                lb.emitQuad(
                                        u0, yPlane, v0, 0f, 0f,
                                        u0 + w, yPlane, v0, w, 0f,
                                        u0 + w, yPlane, v0 + h, w, h,
                                        u0, yPlane, v0 + h, 0f, h,
                                        0f, ny, 0f, rgba, light, slice, phys, flags);
                            } else {
                                lb.emitQuad(
                                        u0, yPlane, v0 + h, 0f, 0f,
                                        u0 + w, yPlane, v0 + h, w, 0f,
                                        u0 + w, yPlane, v0, w, h,
                                        u0, yPlane, v0, 0f, h,
                                        0f, ny, 0f, rgba, light, slice, phys, flags);
                            }
                        });
            }
        }

        // Axis 1: Z faces (NORTH=-Z, SOUTH=+Z) -> 64-bit binary column culling across vertical slabs!
        for (Direction dir : new Direction[]{Direction.NORTH, Direction.SOUTH}) {
            int dz = dir.getStepZ();
            float nz = (float) dz;
            boolean isSouth = (dir == Direction.SOUTH);
            for (int lz = 0; lz < 16; lz++) {
                Arrays.fill(maskKey, 0, 16 * activeH, 0L);
                boolean anyFaceInSlice = false;
                boolean neighborInside = (lz + dz >= 0 && lz + dz < 16);

                for (int slab = 0; slab < slabCount; slab++) {
                    int slabY0 = slab << 6;
                    int slabYEnd = Math.min(activeH, slabY0 + 64);
                    int slabOff = slab * 256;
                    for (int lx = 0; lx < 16; lx++) {
                        int colIdx = slabOff + lz * 16 + lx;
                        long anyCol = colAnySlabs[colIdx];
                        if (anyCol == 0L) continue;

                        long selfOpaque = colOpaqueSlabs[colIdx];
                        long nonOpaqueMask = anyCol & ~selfOpaque;
                        long candidateBits = neighborInside
                                ? ((selfOpaque & ~colOpaqueSlabs[slabOff + (lz + dz) * 16 + lx]) | nonOpaqueMask)
                                : anyCol;
                        while (candidateBits != 0L) {
                            int bit = Long.numberOfTrailingZeros(candidateBits);
                            candidateBits &= (candidateBits - 1L);
                            int ry = slabY0 + bit;
                            if (ry >= slabYEnd) break;
                            int ly = yStart + ry;
                            int idx = ry * 256 + lz * 16 + lx;
                            byte k = voxelKind[idx];
                            if (k == 0) continue;
                            if (!neighborInside || k != 1) {
                                byte nk = sampleNeighborKind(voxelKind, states, level, northChunk, southChunk, westChunk, eastChunk,
                                        lx, ly, lz + dz, yStart, yEnd, minBlockX, minY, minBlockZ, nPos);
                                if (!shouldEmitFace(k, nk)) continue;
                            }
                            BlockState st = states[idx];
                            mPos.set(minBlockX + lx, minY + ly, minBlockZ + lz);
                            nPos.set(minBlockX + lx, minY + ly, minBlockZ + lz + dz);
                            var resolved = pbrMgr.resolveBlockStateFaceMaterial(st, dir);
                            int tint = resolveTintColor(mc, level, st, mPos, resolved);
                            int light = samplePackedLight(level, nPos);
                            int layer = k == 2 ? 2 : (k == 3 ? 3 : 1);
                            int mIdx = ry * 16 + lx;
                            maskKey[mIdx] = packGreedyKey(resolved.faceSlice(), resolved.sharedPhysicsSlice(), resolved.pbrFlags(), tint, light, layer);
                            maskRgba[mIdx] = tint;
                            maskLight[mIdx] = light;
                            maskFlags[mIdx] = resolved.pbrFlags();
                            maskLayer[mIdx] = (byte) layer;
                            anyFaceInSlice = true;
                        }
                    }
                }
                if (!anyFaceInSlice) continue;
                final float zPlane = (float) (lz + (isSouth ? 1 : 0));
                greedyMerge2D(maskKey, maskRgba, maskLight, maskFlags, maskLayer, 16, activeH,
                        (u0, v0, w, h, key, rgba, light, flags, layer) -> {
                            int slice = (int) (key & 0xFFFFL);
                            int phys = (int) ((key >>> 16) & 0xFFFFL);
                            float wy0 = (float) (yStart + v0);
                            float wy1 = wy0 + h;
                            LayerBuilder lb = pickLayer(layer, opaque, cutout, translucent);
                            if (isSouth) {
                                lb.emitQuad(
                                        u0, wy1, zPlane, 0f, 0f,
                                        u0 + w, wy1, zPlane, w, 0f,
                                        u0 + w, wy0, zPlane, w, h,
                                        u0, wy0, zPlane, 0f, h,
                                        0f, 0f, nz, rgba, light, slice, phys, flags);
                            } else {
                                lb.emitQuad(
                                        u0 + w, wy1, zPlane, 0f, 0f,
                                        u0, wy1, zPlane, w, 0f,
                                        u0, wy0, zPlane, w, h,
                                        u0 + w, wy0, zPlane, 0f, h,
                                        0f, 0f, nz, rgba, light, slice, phys, flags);
                            }
                        });
            }
        }

        // Axis 2: X faces (EAST=+X, WEST=-X) -> 64-bit binary column culling across vertical slabs!
        for (Direction dir : new Direction[]{Direction.EAST, Direction.WEST}) {
            int dx = dir.getStepX();
            float nx = (float) dx;
            boolean isEast = (dir == Direction.EAST);
            for (int lx = 0; lx < 16; lx++) {
                Arrays.fill(maskKey, 0, 16 * activeH, 0L);
                boolean anyFaceInSlice = false;
                boolean neighborInside = (lx + dx >= 0 && lx + dx < 16);

                for (int slab = 0; slab < slabCount; slab++) {
                    int slabY0 = slab << 6;
                    int slabYEnd = Math.min(activeH, slabY0 + 64);
                    int slabOff = slab * 256;
                    for (int lz = 0; lz < 16; lz++) {
                        int colIdx = slabOff + lz * 16 + lx;
                        long anyCol = colAnySlabs[colIdx];
                        if (anyCol == 0L) continue;

                        long selfOpaque = colOpaqueSlabs[colIdx];
                        long nonOpaqueMask = anyCol & ~selfOpaque;
                        long candidateBits = neighborInside
                                ? ((selfOpaque & ~colOpaqueSlabs[slabOff + lz * 16 + (lx + dx)]) | nonOpaqueMask)
                                : anyCol;
                        while (candidateBits != 0L) {
                            int bit = Long.numberOfTrailingZeros(candidateBits);
                            candidateBits &= (candidateBits - 1L);
                            int ry = slabY0 + bit;
                            if (ry >= slabYEnd) break;
                            int ly = yStart + ry;
                            int idx = ry * 256 + lz * 16 + lx;
                            byte k = voxelKind[idx];
                            if (k == 0) continue;
                            if (!neighborInside || k != 1) {
                                byte nk = sampleNeighborKind(voxelKind, states, level, northChunk, southChunk, westChunk, eastChunk,
                                        lx + dx, ly, lz, yStart, yEnd, minBlockX, minY, minBlockZ, nPos);
                                if (!shouldEmitFace(k, nk)) continue;
                            }
                            BlockState st = states[idx];
                            mPos.set(minBlockX + lx, minY + ly, minBlockZ + lz);
                            nPos.set(minBlockX + lx + dx, minY + ly, minBlockZ + lz);
                            var resolved = pbrMgr.resolveBlockStateFaceMaterial(st, dir);
                            int tint = resolveTintColor(mc, level, st, mPos, resolved);
                            int light = samplePackedLight(level, nPos);
                            int layer = k == 2 ? 2 : (k == 3 ? 3 : 1);
                            int mIdx = ry * 16 + lz;
                            maskKey[mIdx] = packGreedyKey(resolved.faceSlice(), resolved.sharedPhysicsSlice(), resolved.pbrFlags(), tint, light, layer);
                            maskRgba[mIdx] = tint;
                            maskLight[mIdx] = light;
                            maskFlags[mIdx] = resolved.pbrFlags();
                            maskLayer[mIdx] = (byte) layer;
                            anyFaceInSlice = true;
                        }
                    }
                }
                if (!anyFaceInSlice) continue;
                final float xPlane = (float) (lx + (isEast ? 1 : 0));
                greedyMerge2D(maskKey, maskRgba, maskLight, maskFlags, maskLayer, 16, activeH,
                        (u0, v0, w, h, key, rgba, light, flags, layer) -> {
                            int slice = (int) (key & 0xFFFFL);
                            int phys = (int) ((key >>> 16) & 0xFFFFL);
                            float wy0 = (float) (yStart + v0);
                            float wy1 = wy0 + h;
                            LayerBuilder lb = pickLayer(layer, opaque, cutout, translucent);
                            if (isEast) {
                                lb.emitQuad(
                                        xPlane, wy1, u0 + w, 0f, 0f,
                                        xPlane, wy1, u0, w, 0f,
                                        xPlane, wy0, u0, w, h,
                                        xPlane, wy0, u0 + w, 0f, h,
                                        nx, 0f, 0f, rgba, light, slice, phys, flags);
                            } else {
                                lb.emitQuad(
                                        xPlane, wy1, u0, 0f, 0f,
                                        xPlane, wy1, u0 + w, w, 0f,
                                        xPlane, wy0, u0 + w, w, h,
                                        xPlane, wy0, u0, 0f, h,
                                        nx, 0f, 0f, rgba, light, slice, phys, flags);
                            }
                        });
            }
        }

        LayerCpuData opData = opaque.snapshot();
        LayerCpuData cuData = cutout.snapshot();
        LayerCpuData trData = translucent.snapshot();
        int totalQuads = (opaque.vCount + cutout.vCount + translucent.vCount) / 4;
        // Clear blockstate references in scratch to avoid pinning unloaded chunk palettes
        Arrays.fill(states, 0, Math.min(states.length, 16 * activeH * 16), null);
        return new ColumnCpuData(chunkX, chunkZ, minY, opData, cuData, trData, totalQuads, skippedSubVolumes);
    }

    /**
     * Non-blocking Render-Thread GPU upload of pre-meshed {@link ColumnCpuData} into Two-Speed
     * hardware {@link VulkanBLAS} objects via {@code VulkanDmaEngine} + {@code VulkanBlasBatchManager}.
     */
    public static MacroColumnMesh uploadColumnMesh(ColumnCpuData cpu, VulkanBLAS.BuildProfile profile) {
        if (cpu == null) return null;
        VulkanContext ctx = VulkanContext.getInstance();
        if (!ctx.isInitialized() || !ctx.isRayTracingEnabled()) {
            return null;
        }
        MemorySegment device = ctx.getDevice();
        VulkanBLAS.BuildProfile eff = (profile != null) ? profile : VulkanBLAS.BuildProfile.STATIC_TERRAIN;
        VulkanBLAS opBlas = (cpu.opaque() != null) ? cpu.opaque().buildBlas(device, eff) : null;
        VulkanBLAS cuBlas = (cpu.cutout() != null) ? cpu.cutout().buildBlas(device, eff) : null;
        VulkanBLAS trBlas = (cpu.translucent() != null) ? cpu.translucent().buildBlas(device, eff) : null;
        return new MacroColumnMesh(cpu.chunkX(), cpu.chunkZ(), cpu.minY(), opBlas, cuBlas, trBlas, cpu.totalQuads());
    }

    private static void greedyMerge2D(
            long[] keys, int[] rgbas, int[] lights, int[] flags, byte[] layers,
            int width, int height, QuadConsumer out) {
        for (int v = 0; v < height; v++) {
            int row = v * width;
            for (int u = 0; u < width; ) {
                long k = keys[row + u];
                if (k == 0L) {
                    u++;
                    continue;
                }
                int rgba = rgbas[row + u];
                int light = lights[row + u];
                int fl = flags[row + u];
                byte lay = layers[row + u];
                int w = 1;
                while (u + w < width && keys[row + u + w] == k
                        && rgbas[row + u + w] == rgba && lights[row + u + w] == light
                        && flags[row + u + w] == fl && layers[row + u + w] == lay) {
                    w++;
                }
                int h = 1;
                outer:
                while (v + h < height) {
                    int nextRow = (v + h) * width;
                    for (int x = 0; x < w; x++) {
                        int c = nextRow + u + x;
                        if (keys[c] != k || rgbas[c] != rgba || lights[c] != light
                                || flags[c] != fl || layers[c] != lay) {
                            break outer;
                        }
                    }
                    h++;
                }
                out.accept(u, v, w, h, k, rgba, light, fl, lay);
                for (int y = 0; y < h; y++) {
                    int clearRow = (v + y) * width;
                    Arrays.fill(keys, clearRow + u, clearRow + u + w, 0L);
                }
                u += w;
            }
        }
    }

    private static long packGreedyKey(int slice, int phys, int flags, int tint, int light, int layer) {
        // Guaranteed non-zero when layer > 0
        long low = ((long) slice & 0xFFFFL) | (((long) phys & 0xFFFFL) << 16);
        long high = ((long) (flags & 0xFFF) << 32)
                | ((long) (light & 0xFFFF) << 44)
                | ((long) (tint & 0xF) << 60);
        long k = low | high | ((long) (layer & 3) << 62);
        return (k == 0L) ? (1L << 62) : k;
    }

    private static LayerBuilder pickLayer(byte layer, LayerBuilder op, LayerBuilder cu, LayerBuilder tr) {
        return switch (layer) {
            case 2 -> tr;
            case 3 -> cu;
            default -> op;
        };
    }

    private static byte classifyFullVoxel(BlockAndTintGetter level, BlockState st, BlockPos pos) {
        if (!st.getFluidState().isEmpty() && st.getFluidState().isSource()) {
            return st.is(Blocks.LAVA) ? (byte) 1 : (byte) 2;
        }
        if (st.getBlock() instanceof net.minecraft.world.level.block.LeavesBlock) {
            return 3;
        }
        if (st.getBlock() instanceof net.minecraft.world.level.block.HalfTransparentBlock
                || st.is(Blocks.ICE) || st.is(Blocks.TINTED_GLASS)) {
            return 2;
        }
        if (st.isCollisionShapeFullBlock(level, pos) && st.canOcclude()) {
            return 1;
        }
        return 0;
    }

    private static boolean shouldEmitFace(byte selfKind, byte neighborKind) {
        if (neighborKind == 0) return true;
        if (selfKind == 1) return neighborKind != 1; // opaque hidden only by opaque
        if (selfKind == 2)
            return neighborKind != 1 && neighborKind != 2; // translucent culled by opaque or same translucent
        return neighborKind != 1; // cutout leaves always visible next to translucent/cutout, hidden only by opaque
    }

    private static byte sampleNeighborKind(
            byte[] voxelKind, BlockState[] states, Level level,
            LevelChunk north, LevelChunk south, LevelChunk west, LevelChunk east,
            int lx, int ly, int lz, int yStart, int yEnd,
            int minBlockX, int minY, int minBlockZ, BlockPos.MutableBlockPos nPos) {
        if (ly < 0 || minY + ly >= level.getMaxBuildHeight()) {
            return 0;
        }
        if (lx >= 0 && lx < 16 && lz >= 0 && lz < 16 && ly >= yStart && ly < yEnd) {
            return voxelKind[(ly - yStart) * 256 + lz * 16 + lx];
        }
        LevelChunk target = null;
        int nx = lx;
        int nz = lz;
        if (lx < 0) {
            target = west;
            nx = 15;
        } else if (lx >= 16) {
            target = east;
            nx = 0;
        } else if (lz < 0) {
            target = north;
            nz = 15;
        } else if (lz >= 16) {
            target = south;
            nz = 0;
        } else {
            nPos.set(minBlockX + lx, minY + ly, minBlockZ + lz);
            return classifyFullVoxel(level, level.getBlockState(nPos), nPos);
        }
        if (target == null) return 0;
        nPos.set(minBlockX + lx, minY + ly, minBlockZ + lz);
        int secIdx = ly >> 4;
        LevelChunkSection[] secs = target.getSections();
        if (secIdx < 0 || secIdx >= secs.length || secs[secIdx] == null || secs[secIdx].hasOnlyAir()) {
            return 0;
        }
        BlockState nState = secs[secIdx].getBlockState(nx, ly & 15, nz);
        return nState.isAir() ? (byte) 0 : classifyFullVoxel(level, nState, nPos);
    }

    private static void emitNonFullBlockGeometry(
            Level level, LevelChunk chunk, BlockState st, BlockPos pos,
            int minBlockX, int minY, int minBlockZ,
            Minecraft mc, VulkanPbrMaterialManager pbrMgr,
            LayerBuilder opaque, LayerBuilder cutout, LayerBuilder translucent) {
        if (!st.getFluidState().isEmpty() && !st.getFluidState().isSource()) {
            float h = Math.max(0.125f, st.getFluidState().getAmount() / 9.0f);
            float bx = pos.getX() - minBlockX;
            float by = pos.getY() - minY;
            float bz = pos.getZ() - minBlockZ;
            var rUp = pbrMgr.resolveBlockStateFaceMaterial(st, Direction.UP);
            int tint = resolveTintColor(mc, level, st, pos, rUp);
            int light = samplePackedLight(level, pos);
            LayerBuilder lb = rUp.isTranslucent() ? translucent : opaque;
            lb.emitQuad(bx, by + h, bz, 0f, 0f,
                    bx + 1f, by + h, bz, 1f, 0f,
                    bx + 1f, by + h, bz + 1f, 1f, 1f,
                    bx, by + h, bz + 1f, 0f, 1f,
                    0f, 1f, 0f, tint, light, rUp.faceSlice(), rUp.sharedPhysicsSlice(), rUp.pbrFlags());
            // Emit exposed axial side faces for flowing waterfalls/streams
            BlockPos.MutableBlockPos np = new BlockPos.MutableBlockPos();
            for (Direction side : new Direction[]{Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST}) {
                np.setWithOffset(pos, side);
                BlockState ns = level.getBlockState(np);
                if (!ns.getFluidState().isEmpty() || (ns.isCollisionShapeFullBlock(level, np) && ns.canOcclude())) {
                    continue;
                }
                var rSide = pbrMgr.resolveBlockStateFaceMaterial(st, side);
                switch (side) {
                    case SOUTH -> lb.emitQuad(bx, by + h, bz + 1f, 0f, 0f, bx + 1f, by + h, bz + 1f, 1f, 0f,
                            bx + 1f, by, bz + 1f, 1f, h, bx, by, bz + 1f, 0f, h,
                            0f, 0f, 1f, tint, light, rSide.faceSlice(), rSide.sharedPhysicsSlice(), rSide.pbrFlags());
                    case NORTH -> lb.emitQuad(bx + 1f, by + h, bz, 0f, 0f, bx, by + h, bz, 1f, 0f,
                            bx, by, bz, 1f, h, bx + 1f, by, bz, 0f, h,
                            0f, 0f, -1f, tint, light, rSide.faceSlice(), rSide.sharedPhysicsSlice(), rSide.pbrFlags());
                    case EAST -> lb.emitQuad(bx + 1f, by + h, bz + 1f, 0f, 0f, bx + 1f, by + h, bz, 1f, 0f,
                            bx + 1f, by, bz, 1f, h, bx + 1f, by, bz + 1f, 0f, h,
                            1f, 0f, 0f, tint, light, rSide.faceSlice(), rSide.sharedPhysicsSlice(), rSide.pbrFlags());
                    case WEST -> lb.emitQuad(bx, by + h, bz, 0f, 0f, bx, by + h, bz + 1f, 1f, 0f,
                            bx, by, bz + 1f, 1f, h, bx, by, bz, 0f, h,
                            -1f, 0f, 0f, tint, light, rSide.faceSlice(), rSide.sharedPhysicsSlice(), rSide.pbrFlags());
                    default -> {
                    }
                }
            }
            return;
        }

        if (st.getRenderShape() != net.minecraft.world.level.block.RenderShape.MODEL) {
            return;
        }

        float bx = pos.getX() - minBlockX;
        float by = pos.getY() - minY;
        float bz = pos.getZ() - minBlockZ;
        int light = samplePackedLight(level, pos);

        // Cross-plant foliage (tall grass, ferns, flowers, saplings, cobwebs, sugar cane, crops) -> clean crossed X-quads
        net.minecraft.world.level.block.Block blk = st.getBlock();
        if (blk instanceof net.minecraft.world.level.block.BushBlock
                || blk instanceof net.minecraft.world.level.block.WebBlock
                || blk instanceof net.minecraft.world.level.block.SugarCaneBlock) {
            var res = pbrMgr.resolveBlockStateFaceMaterial(st, Direction.NORTH);
            int tint = resolveTintColor(mc, level, st, pos, res);
            int crossFlags = res.pbrFlags() | VulkanPbrMaterialManager.PBR_FLAG_ALPHA_CUTOUT;
            float h = 0.88f;
            float invSqrt2 = 0.70710677f;
            cutout.emitQuad(bx + 0.15f, by + h, bz + 0.15f, 0f, 0f,
                    bx + 0.85f, by + h, bz + 0.85f, 1f, 0f,
                    bx + 0.85f, by, bz + 0.85f, 1f, 1f,
                    bx + 0.15f, by, bz + 0.15f, 0f, 1f,
                    invSqrt2, 0f, -invSqrt2, tint, light, res.faceSlice(), res.sharedPhysicsSlice(), crossFlags);
            cutout.emitQuad(bx + 0.85f, by + h, bz + 0.15f, 0f, 0f,
                    bx + 0.15f, by + h, bz + 0.85f, 1f, 0f,
                    bx + 0.15f, by, bz + 0.85f, 1f, 1f,
                    bx + 0.85f, by, bz + 0.15f, 0f, 1f,
                    invSqrt2, 0f, invSqrt2, tint, light, res.faceSlice(), res.sharedPhysicsSlice(), crossFlags);
            return;
        }

        VoxelShape shape = st.getShape(chunk, pos);
        if (shape.isEmpty()) {
            return;
        }

        for (AABB box : shape.toAabbs()) {
            float x0 = bx + (float) box.minX, x1 = bx + (float) box.maxX;
            float y0 = by + (float) box.minY, y1 = by + (float) box.maxY;
            float z0 = bz + (float) box.minZ, z1 = bz + (float) box.maxZ;
            float uX0 = (float) box.minX, uX1 = (float) box.maxX;
            float uY0 = 1.0f - (float) box.maxY, uY1 = 1.0f - (float) box.minY;
            float uZ0 = (float) box.minZ, uZ1 = (float) box.maxZ;
            for (Direction dir : Direction.values()) {
                var res = pbrMgr.resolveBlockStateFaceMaterial(st, dir);
                int tint = resolveTintColor(mc, level, st, pos, res);
                LayerBuilder lb = res.isTranslucent() ? translucent : (res.isCutout() ? cutout : opaque);
                switch (dir) {
                    case UP ->
                            lb.emitQuad(x0, y1, z0, uX0, uZ0, x1, y1, z0, uX1, uZ0, x1, y1, z1, uX1, uZ1, x0, y1, z1, uX0, uZ1,
                                    0f, 1f, 0f, tint, light, res.faceSlice(), res.sharedPhysicsSlice(), res.pbrFlags());
                    case DOWN ->
                            lb.emitQuad(x0, y0, z1, uX0, uZ0, x1, y0, z1, uX1, uZ0, x1, y0, z0, uX1, uZ1, x0, y0, z0, uX0, uZ1,
                                    0f, -1f, 0f, tint, light, res.faceSlice(), res.sharedPhysicsSlice(), res.pbrFlags());
                    case SOUTH ->
                            lb.emitQuad(x0, y1, z1, uX0, uY0, x1, y1, z1, uX1, uY0, x1, y0, z1, uX1, uY1, x0, y0, z1, uX0, uY1,
                                    0f, 0f, 1f, tint, light, res.faceSlice(), res.sharedPhysicsSlice(), res.pbrFlags());
                    case NORTH ->
                            lb.emitQuad(x1, y1, z0, 1.0f - uX1, uY0, x0, y1, z0, 1.0f - uX0, uY0, x0, y0, z0, 1.0f - uX0, uY1, x1, y0, z0, 1.0f - uX1, uY1,
                                    0f, 0f, -1f, tint, light, res.faceSlice(), res.sharedPhysicsSlice(), res.pbrFlags());
                    case EAST ->
                            lb.emitQuad(x1, y1, z1, 1.0f - uZ1, uY0, x1, y1, z0, 1.0f - uZ0, uY0, x1, y0, z0, 1.0f - uZ0, uY1, x1, y0, z1, 1.0f - uZ1, uY1,
                                    1f, 0f, 0f, tint, light, res.faceSlice(), res.sharedPhysicsSlice(), res.pbrFlags());
                    case WEST ->
                            lb.emitQuad(x0, y1, z0, uZ0, uY0, x0, y1, z1, uZ1, uY0, x0, y0, z1, uZ1, uY1, x0, y0, z0, uZ0, uY1,
                                    -1f, 0f, 0f, tint, light, res.faceSlice(), res.sharedPhysicsSlice(), res.pbrFlags());
                }
            }
        }
    }

    private static int resolveTintColor(Minecraft mc, Level level, BlockState st, BlockPos pos,
                                        VulkanPbrMaterialManager.ResolvedBlockFace res) {
        if ((res.pbrFlags() & VulkanPbrMaterialManager.PBR_FLAG_FOLIAGE_TINT) == 0 && !res.isWater()) {
            return 0xFFFFFFFF;
        }
        try {
            int col = mc.getBlockColors().getColor(st, level, pos, 0);
            if (col == -1) return 0xFFFFFFFF;
            int r = (col >> 16) & 0xFF;
            int g = (col >> 8) & 0xFF;
            int b = col & 0xFF;
            return (r) | (g << 8) | (b << 16) | 0xFF000000;
        } catch (Throwable ignored) {
            return 0xFFFFFFFF;
        }
    }

    private static int samplePackedLight(Level level, BlockPos pos) {
        int block = level.getBrightness(LightLayer.BLOCK, pos);
        int sky = level.getBrightness(LightLayer.SKY, pos);
        int b16 = Math.max(0, Math.min(240, block * 16));
        int s16 = Math.max(0, Math.min(240, sky * 16));
        return (b16 & 0xFFFF) | ((s16 & 0xFFFF) << 16);
    }

    @FunctionalInterface
    private interface QuadConsumer {
        void accept(int u0, int v0, int w, int h, long key, int rgba, int light, int flags, byte layer);
    }

    public record LayerCpuData(
            float[] pos, float[] norm, float[] uv,
            int[] rgba, int[] light, int[] slice, int[] sharedPhys, int[] flags,
            long[] quantizedVertices8B, int[] idx, int vCount, int iCount) {

        VulkanBLAS buildBlas(MemorySegment device, VulkanBLAS.BuildProfile profile) {
            if (vCount <= 0 || iCount <= 0) {
                return null;
            }
            int triCount = iCount / 3;
            try (Arena arena = TbbArena.ofConfined()) {
                MemorySegment mPos = arena.allocate((long) vCount * 12L, 4L);
                MemorySegment mNorm = arena.allocate((long) vCount * 12L, 4L);
                MemorySegment mUv = arena.allocate((long) vCount * 8L, 4L);
                MemorySegment mRgba = arena.allocate((long) vCount * 4L, 4L);
                MemorySegment mLight = arena.allocate((long) vCount * 4L, 4L);
                MemorySegment mSlice = arena.allocate((long) vCount * 4L, 4L);
                MemorySegment mPhys = arena.allocate((long) vCount * 4L, 4L);
                MemorySegment mFlags = arena.allocate((long) vCount * 4L, 4L);
                MemorySegment mIdx = arena.allocate((long) iCount * 4L, 4L);

                MemorySegment.copy(pos, 0, mPos, ValueLayout.JAVA_FLOAT, 0, vCount * 3);
                MemorySegment.copy(norm, 0, mNorm, ValueLayout.JAVA_FLOAT, 0, vCount * 3);
                MemorySegment.copy(uv, 0, mUv, ValueLayout.JAVA_FLOAT, 0, vCount * 2);
                MemorySegment.copy(rgba, 0, mRgba, ValueLayout.JAVA_INT, 0, vCount);
                MemorySegment.copy(light, 0, mLight, ValueLayout.JAVA_INT, 0, vCount);
                MemorySegment.copy(slice, 0, mSlice, ValueLayout.JAVA_INT, 0, vCount);
                MemorySegment.copy(sharedPhys, 0, mPhys, ValueLayout.JAVA_INT, 0, vCount);
                MemorySegment.copy(flags, 0, mFlags, ValueLayout.JAVA_INT, 0, vCount);
                MemorySegment.copy(idx, 0, mIdx, ValueLayout.JAVA_INT, 0, iCount);

                VulkanBLAS blas = new VulkanBLAS(device, profile);
                blas.buildFromMacroColumnMesh(
                        mPos, mNorm, mUv, mRgba, mLight, mSlice, mPhys, mFlags,
                        vCount, mIdx, triCount, profile);
                return blas;
            }
        }
    }

    public record ColumnCpuData(
            int chunkX, int chunkZ, int minY,
            LayerCpuData opaque, LayerCpuData cutout, LayerCpuData translucent,
            int totalQuads, int skippedSubVolumes) {
    }

    public record MacroColumnMesh(int chunkX, int chunkZ, int minY, VulkanBLAS opaqueBlas, VulkanBLAS cutoutBlas,
                                  VulkanBLAS translucentBlas, int totalQuads) {

        public boolean hasAnyBlas() {
            return (opaqueBlas != null && opaqueBlas.isBuilt())
                    || (cutoutBlas != null && cutoutBlas.isBuilt())
                    || (translucentBlas != null && translucentBlas.isBuilt());
        }

        public boolean isActiveProfile() {
            return (opaqueBlas != null && opaqueBlas.getBuildProfile() == VulkanBLAS.BuildProfile.ACTIVE_TERRAIN)
                    || (cutoutBlas != null && cutoutBlas.getBuildProfile() == VulkanBLAS.BuildProfile.ACTIVE_TERRAIN)
                    || (translucentBlas != null && translucentBlas.getBuildProfile() == VulkanBLAS.BuildProfile.ACTIVE_TERRAIN);
        }

        public void destroy() {
            if (opaqueBlas != null) opaqueBlas.destroy();
            if (cutoutBlas != null) cutoutBlas.destroy();
            if (translucentBlas != null) translucentBlas.destroy();
        }
    }

    private static final class ColumnMesherScratch {
        byte[] voxelKind = new byte[16 * 384 * 16];
        BlockState[] states = new BlockState[16 * 384 * 16];
        long[] maskKey = new long[16 * 384];
        int[] maskRgba = new int[16 * 384];
        int[] maskLight = new int[16 * 384];
        int[] maskFlags = new int[16 * 384];
        byte[] maskLayer = new byte[16 * 384];
        long[] subVolAnyMask = new long[96 * 16];
        long[] subVolOpaqueMask = new long[96 * 16];
        boolean[] subVolFullyBuried = new boolean[96 * 16];
        long[] colOpaqueSlabs = new long[8 * 256];
        long[] colAnySlabs = new long[8 * 256];
        final LayerBuilder opaque = new LayerBuilder();
        final LayerBuilder cutout = new LayerBuilder();
        final LayerBuilder translucent = new LayerBuilder();
        final BlockPos.MutableBlockPos mPos = new BlockPos.MutableBlockPos();
        final BlockPos.MutableBlockPos nPos = new BlockPos.MutableBlockPos();

        void prepare(int activeH, int slabCount, int subVolCount) {
            int vol = 16 * activeH * 16;
            if (voxelKind.length < vol) {
                voxelKind = new byte[vol];
                states = new BlockState[vol];
            } else {
                Arrays.fill(voxelKind, 0, vol, (byte) 0);
            }
            int mLen = Math.max(16 * activeH, 256);
            if (maskKey.length < mLen) {
                maskKey = new long[mLen];
                maskRgba = new int[mLen];
                maskLight = new int[mLen];
                maskFlags = new int[mLen];
                maskLayer = new byte[mLen];
            }
            if (subVolAnyMask.length < subVolCount) {
                subVolAnyMask = new long[subVolCount];
                subVolOpaqueMask = new long[subVolCount];
                subVolFullyBuried = new boolean[subVolCount];
            } else {
                Arrays.fill(subVolAnyMask, 0, subVolCount, 0L);
                Arrays.fill(subVolOpaqueMask, 0, subVolCount, 0L);
            }
            int slabWords = slabCount * 256;
            if (colOpaqueSlabs.length < slabWords) {
                colOpaqueSlabs = new long[slabWords];
                colAnySlabs = new long[slabWords];
            } else {
                Arrays.fill(colOpaqueSlabs, 0, slabWords, 0L);
                Arrays.fill(colAnySlabs, 0, slabWords, 0L);
            }
            opaque.reset();
            cutout.reset();
            translucent.reset();
        }
    }

    private static final class LayerBuilder {
        float[] pos = new float[1024 * 3];
        float[] norm = new float[1024 * 3];
        float[] uv = new float[1024 * 2];
        int[] rgba = new int[1024];
        int[] light = new int[1024];
        int[] slice = new int[1024];
        int[] sharedPhys = new int[1024];
        int[] flags = new int[1024];
        long[] quantized8B = new long[1024];
        int[] idx = new int[1536];
        int vCount = 0;
        int iCount = 0;

        void reset() {
            vCount = 0;
            iCount = 0;
        }

        void ensureVerts(int addV, int addI) {
            if (vCount + addV > rgba.length) {
                int nextCap = Math.max(rgba.length * 2, vCount + addV + 256);
                pos = Arrays.copyOf(pos, nextCap * 3);
                norm = Arrays.copyOf(norm, nextCap * 3);
                uv = Arrays.copyOf(uv, nextCap * 2);
                rgba = Arrays.copyOf(rgba, nextCap);
                light = Arrays.copyOf(light, nextCap);
                slice = Arrays.copyOf(slice, nextCap);
                sharedPhys = Arrays.copyOf(sharedPhys, nextCap);
                flags = Arrays.copyOf(flags, nextCap);
                quantized8B = Arrays.copyOf(quantized8B, nextCap);
            }
            if (iCount + addI > idx.length) {
                int nextICap = Math.max(idx.length * 2, iCount + addI + 384);
                idx = Arrays.copyOf(idx, nextICap);
            }
        }

        void emitQuad(
                float x0, float y0, float z0, float u0, float v0,
                float x1, float y1, float z1, float u1, float v1,
                float x2, float y2, float z2, float u2, float v2,
                float x3, float y3, float z3, float u3, float v3,
                float nx, float ny, float nz,
                int packedRgba, int packedLight, int faceSlice, int physSlice, int pbrFlags) {
            ensureVerts(4, 6);
            int faceDir3Bit = (ny > 0.5f) ? 0 : (ny < -0.5f) ? 1 : (nz > 0.5f) ? 2 : (nz < -0.5f) ? 3 : (nx > 0.5f) ? 4 : 5;
            int base = vCount;
            putVert(base, x0, y0, z0, u0, v0, nx, ny, nz, faceDir3Bit, packedRgba, packedLight, faceSlice, physSlice, pbrFlags);
            putVert(base + 1, x1, y1, z1, u1, v1, nx, ny, nz, faceDir3Bit, packedRgba, packedLight, faceSlice, physSlice, pbrFlags);
            putVert(base + 2, x2, y2, z2, u2, v2, nx, ny, nz, faceDir3Bit, packedRgba, packedLight, faceSlice, physSlice, pbrFlags);
            putVert(base + 3, x3, y3, z3, u3, v3, nx, ny, nz, faceDir3Bit, packedRgba, packedLight, faceSlice, physSlice, pbrFlags);
            vCount += 4;

            idx[iCount++] = base;
            idx[iCount++] = base + 3;
            idx[iCount++] = base + 2;
            idx[iCount++] = base;
            idx[iCount++] = base + 2;
            idx[iCount++] = base + 1;
        }

        private void putVert(int vi, float x, float y, float z, float u, float v,
                             float nx, float ny, float nz, int faceDir3Bit,
                             int packedRgba, int packedLight, int faceSlice, int physSlice, int pbrFlags) {
            int p3 = vi * 3;
            pos[p3] = x;
            pos[p3 + 1] = y;
            pos[p3 + 2] = z;
            norm[p3] = nx;
            norm[p3 + 1] = ny;
            norm[p3 + 2] = nz;
            int u2 = vi * 2;
            uv[u2] = u;
            uv[u2 + 1] = v;
            rgba[vi] = packedRgba;
            light[vi] = packedLight;
            slice[vi] = faceSlice;
            sharedPhys[vi] = physSlice;
            flags[vi] = pbrFlags;
            quantized8B[vi] = packQuantizedVertex8B(x, y, z, faceDir3Bit, faceSlice, packedLight, pbrFlags);
        }

        LayerCpuData snapshot() {
            if (vCount <= 0 || iCount <= 0) {
                return null;
            }
            return new LayerCpuData(
                    Arrays.copyOf(pos, vCount * 3),
                    Arrays.copyOf(norm, vCount * 3),
                    Arrays.copyOf(uv, vCount * 2),
                    Arrays.copyOf(rgba, vCount),
                    Arrays.copyOf(light, vCount),
                    Arrays.copyOf(slice, vCount),
                    Arrays.copyOf(sharedPhys, vCount),
                    Arrays.copyOf(flags, vCount),
                    Arrays.copyOf(quantized8B, vCount),
                    Arrays.copyOf(idx, iCount),
                    vCount,
                    iCount
            );
        }
    }
}
