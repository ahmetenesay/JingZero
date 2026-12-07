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

    private FullColumnGreedyMesher() {
    }

    public static MacroColumnMesh buildColumnMesh(Level level, LevelChunk chunk) {
        VulkanContext ctx = VulkanContext.getInstance();
        if (level == null || chunk == null || !ctx.isInitialized() || !ctx.isRayTracingEnabled()) {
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

        LevelChunk northChunk = level.getChunkSource().getChunkNow(chunkX, chunkZ - 1);
        LevelChunk southChunk = level.getChunkSource().getChunkNow(chunkX, chunkZ + 1);
        LevelChunk westChunk = level.getChunkSource().getChunkNow(chunkX - 1, chunkZ);
        LevelChunk eastChunk = level.getChunkSource().getChunkNow(chunkX + 1, chunkZ);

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
            return new MacroColumnMesh(chunkX, chunkZ, minY, null, null, null, 0);
        }

        int yStart = activeMinSec * 16;
        int yEnd = Math.min(height, (activeMaxSec + 1) * 16);
        int activeH = yEnd - yStart;

        LayerBuilder opaque = new LayerBuilder();
        LayerBuilder cutout = new LayerBuilder();
        LayerBuilder translucent = new LayerBuilder();

        VulkanPbrMaterialManager pbrMgr = VulkanPbrMaterialManager.getInstance();
        Minecraft mc = Minecraft.getInstance();
        BlockPos.MutableBlockPos mPos = new BlockPos.MutableBlockPos();
        BlockPos.MutableBlockPos nPos = new BlockPos.MutableBlockPos();

        // Classify column blocks into fast byte occupancy: 0=empty/non-full, 1=opaqueFull, 2=translucentFull, 3=cutoutFull
        int volume = 16 * activeH * 16;
        byte[] voxelKind = new byte[volume];
        BlockState[] states = new BlockState[volume];

        for (int ly = yStart; ly < yEnd; ly++) {
            int secIdx = ly >> 4;
            LevelChunkSection sec = sections[secIdx];
            if (sec == null || sec.hasOnlyAir()) continue;
            int sy = ly & 15;
            int yOff = (ly - yStart) * 256;
            for (int lz = 0; lz < 16; lz++) {
                int zOff = yOff + lz * 16;
                for (int lx = 0; lx < 16; lx++) {
                    BlockState st = sec.getBlockState(lx, sy, lz);
                    if (st.isAir()) continue;
                    int idx = zOff + lx;
                    states[idx] = st;
                    mPos.set(minBlockX + lx, minY + ly, minBlockZ + lz);
                    byte k = classifyFullVoxel(level, st, mPos);
                    voxelKind[idx] = k;
                    if (k == 0) {
                        emitNonFullBlockGeometry(level, chunk, st, mPos, minBlockX, minY, minBlockZ,
                                mc, pbrMgr, opaque, cutout, translucent);
                    }
                }
            }
        }

        // Full-Column 3-Axis Greedy Meshing across entire active column height [yStart .. yEnd)
        long[] maskKey = new long[Math.max(16 * activeH, 256)];
        int[] maskRgba = new int[maskKey.length];
        int[] maskLight = new int[maskKey.length];
        int[] maskFlags = new int[maskKey.length];
        byte[] maskLayer = new byte[maskKey.length]; // 1=opaque, 2=translucent, 3=cutout

        // Axis 0: Y faces (UP=+Y, DOWN=-Y) -> 16x16 slice at each Y
        for (Direction dir : new Direction[]{Direction.UP, Direction.DOWN}) {
            int dy = dir.getStepY();
            float ny = (float) dy;
            for (int ly = yStart; ly < yEnd; ly++) {
                Arrays.fill(maskKey, 0, 256, 0L);
                for (int lz = 0; lz < 16; lz++) {
                    for (int lx = 0; lx < 16; lx++) {
                        int idx = (ly - yStart) * 256 + lz * 16 + lx;
                        byte k = voxelKind[idx];
                        if (k == 0) continue;
                        byte nk = sampleNeighborKind(voxelKind, states, level, northChunk, southChunk, westChunk, eastChunk,
                                lx, ly + dy, lz, yStart, yEnd, minBlockX, minY, minBlockZ, nPos);
                        if (!shouldEmitFace(k, nk)) continue;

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
                    }
                }
                final float yPlane = (float) (ly + (dir == Direction.UP ? 1 : 0));
                greedyMerge2D(maskKey, maskRgba, maskLight, maskFlags, maskLayer, 16, 16,
                        (u0, v0, w, h, key, rgba, light, flags, layer) -> {
                            int slice = (int) (key & 0xFFFFL);
                            int phys = (int) ((key >>> 16) & 0xFFFFL);
                            LayerBuilder lb = pickLayer(layer, opaque, cutout, translucent);
                            if (dir == Direction.UP) {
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

        // Axis 1: Z faces (NORTH=-Z, SOUTH=+Z) -> 16 (X) x activeH (Y) slices!
        for (Direction dir : new Direction[]{Direction.NORTH, Direction.SOUTH}) {
            int dz = dir.getStepZ();
            float nz = (float) dz;
            for (int lz = 0; lz < 16; lz++) {
                Arrays.fill(maskKey, 0, 16 * activeH, 0L);
                for (int ly = yStart; ly < yEnd; ly++) {
                    int ry = ly - yStart;
                    for (int lx = 0; lx < 16; lx++) {
                        int idx = ry * 256 + lz * 16 + lx;
                        byte k = voxelKind[idx];
                        if (k == 0) continue;
                        byte nk = sampleNeighborKind(voxelKind, states, level, northChunk, southChunk, westChunk, eastChunk,
                                lx, ly, lz + dz, yStart, yEnd, minBlockX, minY, minBlockZ, nPos);
                        if (!shouldEmitFace(k, nk)) continue;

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
                    }
                }
                final float zPlane = (float) (lz + (dir == Direction.SOUTH ? 1 : 0));
                greedyMerge2D(maskKey, maskRgba, maskLight, maskFlags, maskLayer, 16, activeH,
                        (u0, v0, w, h, key, rgba, light, flags, layer) -> {
                            int slice = (int) (key & 0xFFFFL);
                            int phys = (int) ((key >>> 16) & 0xFFFFL);
                            float wy0 = (float) (yStart + v0);
                            float wy1 = wy0 + h;
                            LayerBuilder lb = pickLayer(layer, opaque, cutout, translucent);
                            if (dir == Direction.SOUTH) {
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

        // Axis 2: X faces (EAST=+X, WEST=-X) -> 16 (Z) x activeH (Y) slices!
        for (Direction dir : new Direction[]{Direction.EAST, Direction.WEST}) {
            int dx = dir.getStepX();
            float nx = (float) dx;
            for (int lx = 0; lx < 16; lx++) {
                Arrays.fill(maskKey, 0, 16 * activeH, 0L);
                for (int ly = yStart; ly < yEnd; ly++) {
                    int ry = ly - yStart;
                    for (int lz = 0; lz < 16; lz++) {
                        int idx = ry * 256 + lz * 16 + lx;
                        byte k = voxelKind[idx];
                        if (k == 0) continue;
                        byte nk = sampleNeighborKind(voxelKind, states, level, northChunk, southChunk, westChunk, eastChunk,
                                lx + dx, ly, lz, yStart, yEnd, minBlockX, minY, minBlockZ, nPos);
                        if (!shouldEmitFace(k, nk)) continue;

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
                    }
                }
                final float xPlane = (float) (lx + (dir == Direction.EAST ? 1 : 0));
                greedyMerge2D(maskKey, maskRgba, maskLight, maskFlags, maskLayer, 16, activeH,
                        (u0, v0, w, h, key, rgba, light, flags, layer) -> {
                            int slice = (int) (key & 0xFFFFL);
                            int phys = (int) ((key >>> 16) & 0xFFFFL);
                            float wy0 = (float) (yStart + v0);
                            float wy1 = wy0 + h;
                            LayerBuilder lb = pickLayer(layer, opaque, cutout, translucent);
                            if (dir == Direction.EAST) {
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

        MemorySegment device = ctx.getDevice();
        VulkanBLAS opBlas = opaque.buildBlas(device);
        VulkanBLAS cuBlas = cutout.buildBlas(device);
        VulkanBLAS trBlas = translucent.buildBlas(device);
        int totalQuads = (opaque.vCount + cutout.vCount + translucent.vCount) / 4;
        return new MacroColumnMesh(chunkX, chunkZ, minY, opBlas, cuBlas, trBlas, totalQuads);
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

    public record MacroColumnMesh(int chunkX, int chunkZ, int minY, VulkanBLAS opaqueBlas, VulkanBLAS cutoutBlas,
                                  VulkanBLAS translucentBlas, int totalQuads) {

        public boolean hasAnyBlas() {
                return (opaqueBlas != null && opaqueBlas.isBuilt())
                        || (cutoutBlas != null && cutoutBlas.isBuilt())
                        || (translucentBlas != null && translucentBlas.isBuilt());
            }

            public void destroy() {
                if (opaqueBlas != null) opaqueBlas.destroy();
                if (cutoutBlas != null) cutoutBlas.destroy();
                if (translucentBlas != null) translucentBlas.destroy();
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
        int[] idx = new int[1536];
        int vCount = 0;
        int iCount = 0;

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
            int base = vCount;
            putVert(base, x0, y0, z0, u0, v0, nx, ny, nz, packedRgba, packedLight, faceSlice, physSlice, pbrFlags);
            putVert(base + 1, x1, y1, z1, u1, v1, nx, ny, nz, packedRgba, packedLight, faceSlice, physSlice, pbrFlags);
            putVert(base + 2, x2, y2, z2, u2, v2, nx, ny, nz, packedRgba, packedLight, faceSlice, physSlice, pbrFlags);
            putVert(base + 3, x3, y3, z3, u3, v3, nx, ny, nz, packedRgba, packedLight, faceSlice, physSlice, pbrFlags);
            vCount += 4;

            idx[iCount++] = base;
            idx[iCount++] = base + 3;
            idx[iCount++] = base + 2;
            idx[iCount++] = base;
            idx[iCount++] = base + 2;
            idx[iCount++] = base + 1;
        }

        private void putVert(int vi, float x, float y, float z, float u, float v,
                             float nx, float ny, float nz,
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
        }

        VulkanBLAS buildBlas(MemorySegment device) {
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

                VulkanBLAS blas = new VulkanBLAS(device);
                blas.buildFromMacroColumnMesh(
                        mPos, mNorm, mUv, mRgba, mLight, mSlice, mPhys, mFlags,
                        vCount, mIdx, triCount);
                return blas;
            }
        }
    }
}
