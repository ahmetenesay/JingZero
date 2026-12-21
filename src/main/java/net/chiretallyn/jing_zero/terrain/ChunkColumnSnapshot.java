package net.chiretallyn.jing_zero.terrain;

import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainer;

/**
 * <h1>ChunkColumnSnapshot</h1>
 * Ultra-fast, lock-free immutable snapshot of a full-height {@code 16 x activeHeight x 16} Minecraft chunk column
 * plus its 4 immediate 1-block neighbor border strips ({@code north/south/west/east}).
 * <p>
 * Captured once on the Client/Render Thread using {@link PalettedContainer#copy()} (shallow structural copy of
 * bit-packed palettes, ~10–20 µs per column) so Intel oneTBB {@code COMPUTE_ARENA} workers can execute
 * 64-bit bitboard face culling and 3-axis greedy meshing with <b>zero live {@code LevelChunk} reads,
 * zero lock contention, and zero concurrent chunk-unload races</b>.
 */
public final class ChunkColumnSnapshot {

    public final int chunkX;
    public final int chunkZ;
    public final int minY;
    public final int maxY;
    public final int yStart;
    public final int yEnd;
    public final int activeHeight;
    public final boolean empty;

    private final int activeMinSec;
    private final PalettedContainer<BlockState>[] centerSections;
    // 1-block neighbor border strips along activeHeight: [ry * 16 + u]
    private final BlockState[] northBorder; // z = -1 (from north chunk lz=15)
    private final BlockState[] southBorder; // z = 16 (from south chunk lz=0)
    private final BlockState[] westBorder;  // x = -1 (from west chunk lx=15)
    private final BlockState[] eastBorder;  // x = 16 (from east chunk lx=0)

    @SuppressWarnings("unchecked")
    private ChunkColumnSnapshot(
            int chunkX, int chunkZ, int minY, int maxY,
            int yStart, int yEnd, int activeMinSec,
            PalettedContainer<BlockState>[] centerSections,
            BlockState[] northBorder, BlockState[] southBorder,
            BlockState[] westBorder, BlockState[] eastBorder) {
        this.chunkX = chunkX;
        this.chunkZ = chunkZ;
        this.minY = minY;
        this.maxY = maxY;
        this.yStart = yStart;
        this.yEnd = yEnd;
        this.activeHeight = Math.max(0, yEnd - yStart);
        this.empty = (this.activeHeight <= 0 || centerSections == null || centerSections.length == 0);
        this.activeMinSec = activeMinSec;
        this.centerSections = centerSections;
        this.northBorder = northBorder;
        this.southBorder = southBorder;
        this.westBorder = westBorder;
        this.eastBorder = eastBorder;
    }

    /**
     * Captures a lock-free immutable snapshot of {@code chunk} and its 4 cardinal 1-block border strips.
     * Safe to pass directly into Intel oneTBB {@code COMPUTE_ARENA} worker tasks.
     */
    @SuppressWarnings("unchecked")
    public static ChunkColumnSnapshot capture(
            Level level, LevelChunk chunk,
            LevelChunk north, LevelChunk south, LevelChunk west, LevelChunk east) {
        if (level == null || chunk == null) {
            return null;
        }
        int minY = chunk.getMinBuildHeight();
        int maxY = chunk.getMaxBuildHeight();
        int height = maxY - minY;
        if (height <= 0 || height > 1024) {
            return null;
        }
        int cx = chunk.getPos().x;
        int cz = chunk.getPos().z;

        LevelChunkSection[] sections = chunk.getSections();
        int secCount = sections.length;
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
            return new ChunkColumnSnapshot(cx, cz, minY, maxY, 0, 0, 0, null, null, null, null, null);
        }

        int activeSecCount = activeMaxSec - activeMinSec + 1;
        PalettedContainer<BlockState>[] copiedSections = new PalettedContainer[activeSecCount];
        for (int i = 0; i < activeSecCount; i++) {
            LevelChunkSection sec = sections[activeMinSec + i];
            if (sec != null && !sec.hasOnlyAir()) {
                copiedSections[i] = sec.getStates().copy();
            }
        }

        int yStart = activeMinSec * 16;
        int yEnd = Math.min(height, (activeMaxSec + 1) * 16);
        int activeH = yEnd - yStart;
        int borderLen = activeH * 16;

        BlockState[] nBorder = copyBorderZ(north, activeMinSec, activeSecCount, yStart, yEnd, 15, borderLen);
        BlockState[] sBorder = copyBorderZ(south, activeMinSec, activeSecCount, yStart, yEnd, 0, borderLen);
        BlockState[] wBorder = copyBorderX(west, activeMinSec, activeSecCount, yStart, yEnd, 15, borderLen);
        BlockState[] eBorder = copyBorderX(east, activeMinSec, activeSecCount, yStart, yEnd, 0, borderLen);

        return new ChunkColumnSnapshot(
                cx, cz, minY, maxY, yStart, yEnd, activeMinSec,
                copiedSections, nBorder, sBorder, wBorder, eBorder);
    }

    private static BlockState[] copyBorderZ(
            LevelChunk neighbor, int activeMinSec, int activeSecCount,
            int yStart, int yEnd, int fixedLz, int borderLen) {
        if (neighbor == null) return null;
        LevelChunkSection[] nSecs = neighbor.getSections();
        BlockState[] strip = null;
        for (int i = 0; i < activeSecCount; i++) {
            int sIdx = activeMinSec + i;
            if (sIdx < 0 || sIdx >= nSecs.length) continue;
            LevelChunkSection sec = nSecs[sIdx];
            if (sec == null || sec.hasOnlyAir()) continue;
            if (strip == null) strip = new BlockState[borderLen];
            int secY0 = sIdx * 16;
            int secY1 = Math.min(yEnd, secY0 + 16);
            for (int ly = Math.max(yStart, secY0); ly < secY1; ly++) {
                int sy = ly & 15;
                int rowOff = (ly - yStart) * 16;
                for (int lx = 0; lx < 16; lx++) {
                    BlockState st = sec.getBlockState(lx, sy, fixedLz);
                    if (!st.isAir()) {
                        strip[rowOff + lx] = st;
                    }
                }
            }
        }
        return strip;
    }

    private static BlockState[] copyBorderX(
            LevelChunk neighbor, int activeMinSec, int activeSecCount,
            int yStart, int yEnd, int fixedLx, int borderLen) {
        if (neighbor == null) return null;
        LevelChunkSection[] nSecs = neighbor.getSections();
        BlockState[] strip = null;
        for (int i = 0; i < activeSecCount; i++) {
            int sIdx = activeMinSec + i;
            if (sIdx < 0 || sIdx >= nSecs.length) continue;
            LevelChunkSection sec = nSecs[sIdx];
            if (sec == null || sec.hasOnlyAir()) continue;
            if (strip == null) strip = new BlockState[borderLen];
            int secY0 = sIdx * 16;
            int secY1 = Math.min(yEnd, secY0 + 16);
            for (int ly = Math.max(yStart, secY0); ly < secY1; ly++) {
                int sy = ly & 15;
                int rowOff = (ly - yStart) * 16;
                for (int lz = 0; lz < 16; lz++) {
                    BlockState st = sec.getBlockState(fixedLx, sy, lz);
                    if (!st.isAir()) {
                        strip[rowOff + lz] = st;
                    }
                }
            }
        }
        return strip;
    }

    public boolean isSectionAir(int localSectionIndex) {
        if (empty) return true;
        int idx = localSectionIndex - activeMinSec;
        return idx < 0 || idx >= centerSections.length || centerSections[idx] == null;
    }

    /**
     * Lock-free O(1) read of a block inside the active column bounds {@code [0..15] x [yStart..yEnd) x [0..15]}.
     */
    public BlockState getBlockState(int lx, int ly, int lz) {
        if (empty || ly < yStart || ly >= yEnd) {
            return Blocks.AIR.defaultBlockState();
        }
        int relSec = (ly >> 4) - activeMinSec;
        if (relSec < 0 || relSec >= centerSections.length) {
            return Blocks.AIR.defaultBlockState();
        }
        PalettedContainer<BlockState> pal = centerSections[relSec];
        if (pal == null) {
            return Blocks.AIR.defaultBlockState();
        }
        return pal.get(lx, ly & 15, lz);
    }

    /**
     * Lock-free O(1) read of a 1-block neighbor strip outside {@code [0..15]} in X or Z.
     */
    public BlockState getBorderBlockState(int lx, int ly, int lz) {
        if (empty || ly < yStart || ly >= yEnd) {
            return Blocks.AIR.defaultBlockState();
        }
        int ry = ly - yStart;
        BlockState st = null;
        if (lx < 0 && lz >= 0 && lz < 16) {
            st = (westBorder != null) ? westBorder[ry * 16 + lz] : null;
        } else if (lx >= 16 && lz >= 0 && lz < 16) {
            st = (eastBorder != null) ? eastBorder[ry * 16 + lz] : null;
        } else if (lz < 0 && lx >= 0 && lx < 16) {
            st = (northBorder != null) ? northBorder[ry * 16 + lx] : null;
        } else if (lz >= 16 && lx >= 0 && lx < 16) {
            st = (southBorder != null) ? southBorder[ry * 16 + lx] : null;
        }
        return (st != null) ? st : Blocks.AIR.defaultBlockState();
    }
}
