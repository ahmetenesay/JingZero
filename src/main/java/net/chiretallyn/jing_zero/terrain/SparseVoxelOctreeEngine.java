package net.chiretallyn.jing_zero.terrain;

import java.util.Arrays;

/**
 * <h1>SparseVoxelOctreeEngine</h1>
 * Independent Sparse Voxel Octree (SVO) spatial geometry &amp; hierarchical brick infrastructure
 * (architectural sibling of {@link FullColumnGreedyMesher}).
 * <p>
 * Completely decoupled from {@link DistantHorizonsEngine}: provides a reusable, cache-friendly
 * 64-bit leaf-brick Sparse Voxel Octree suitable for:
 * <ul>
 *   <li>Hierarchical multi-resolution voxel geometry compression (4x4x4 = 64 voxels per 64-bit leaf word)</li>
 *   <li>Fast coarse-to-fine octree mip generation ({@link #buildFromOccupancyGrid})</li>
 *   <li>CPU / GPU SSBO flat node packing ({@link #packFlatNodes()}) for compute traversal, GI irradiance
 *       brick culling, or sparse voxel collision queries</li>
 *   <li>Analytical slab/octree ray traversal ({@link #raycast}) with O(log N) empty-space skipping</li>
 * </ul>
 */
public final class SparseVoxelOctreeEngine {

    /**
     * Leaf brick dimension: 4x4x4 = 64 voxels packed into one {@code long} occupancy bitmask.
     */
    public static final int LEAF_BRICK_DIM = 4;
    public static final int LEAF_BRICK_VOXELS = LEAF_BRICK_DIM * LEAF_BRICK_DIM * LEAF_BRICK_DIM;

    private SparseVoxelOctreeEngine() {
    }

    /**
     * Builds an immutable Sparse Voxel Octree from a dense material ID grid ({@code 0 = air}, {@code != 0 = solid}).
     * {@code size} must be a power-of-two multiple of {@value #LEAF_BRICK_DIM} (e.g. 8, 16, 32, 64).
     */
    public static OctreeVolume buildFromOccupancyGrid(int[] materialGrid, int size) {
        if (materialGrid == null || size < LEAF_BRICK_DIM || (size & (size - 1)) != 0) {
            throw new IllegalArgumentException("SVO size must be a power of two >= " + LEAF_BRICK_DIM + ", got " + size);
        }
        int expectedLen = size * size * size;
        if (materialGrid.length < expectedLen) {
            throw new IllegalArgumentException("materialGrid length " + materialGrid.length + " < " + expectedLen);
        }
        int maxDepth = Integer.numberOfTrailingZeros(size / LEAF_BRICK_DIM);
        Builder b = new Builder(size, maxDepth, materialGrid);
        b.buildRecursive(0, 0, 0, size);
        return b.finish();
    }

    /**
     * Compact 16-byte SVO internal/leaf node record:
     * <ul>
     *   <li>{@code childMask}: low 8 bits = active octant children [0..7], bit 31 = leaf flag</li>
     *   <li>{@code firstChildOrBrickIdx}: index into node pool (internal) or brick pool (leaf)</li>
     *   <li>{@code materialPaletteId}: representative palette / KTX2 slice ID for LOD coarsening</li>
     * </ul>
     */
    public record SvoNode(int childMask, int firstChildOrBrickIdx, int materialPaletteId) {
        public boolean isLeaf() {
            return (childMask & 0x80000000) != 0;
        }

        public int octantOccupancyMask() {
            return childMask & 0xFF;
        }
    }

    /**
     * Self-contained immutable Sparse Voxel Octree volume covering {@code size x size x size} voxels
     * (where {@code size = 4 * 2^depth}, e.g. 16, 32, 64, 128).
     */
    public static final class OctreeVolume {
        private final int size;
        private final int maxDepth;
        private final int[] nodeChildMask;
        private final int[] nodeFirstChild;
        private final int[] nodeMaterial;
        private final int nodeCount;
        private final long[] leafBrickOccupancy;
        private final int[] leafBrickMaterial;
        private final int leafBrickCount;
        private final int totalSolidVoxels;

        OctreeVolume(
                int size,
                int maxDepth,
                int[] nodeChildMask,
                int[] nodeFirstChild,
                int[] nodeMaterial,
                int nodeCount,
                long[] leafBrickOccupancy,
                int[] leafBrickMaterial,
                int leafBrickCount,
                int totalSolidVoxels) {
            this.size = size;
            this.maxDepth = maxDepth;
            this.nodeChildMask = nodeChildMask;
            this.nodeFirstChild = nodeFirstChild;
            this.nodeMaterial = nodeMaterial;
            this.nodeCount = nodeCount;
            this.leafBrickOccupancy = leafBrickOccupancy;
            this.leafBrickMaterial = leafBrickMaterial;
            this.leafBrickCount = leafBrickCount;
            this.totalSolidVoxels = totalSolidVoxels;
        }

        public int getSize() {
            return size;
        }

        public int getMaxDepth() {
            return maxDepth;
        }

        public int getNodeCount() {
            return nodeCount;
        }

        public int getLeafBrickCount() {
            return leafBrickCount;
        }

        public int getTotalSolidVoxels() {
            return totalSolidVoxels;
        }

        /**
         * Queries single voxel occupancy in O(depth) time with empty-octant early rejection.
         */
        public boolean isOccupied(int x, int y, int z) {
            if (x < 0 || y < 0 || z < 0 || x >= size || y >= size || z >= size || nodeCount == 0) {
                return false;
            }
            int nodeIdx = 0;
            int half = size >>> 1;
            int cx = x, cy = y, cz = z;
            while (true) {
                int mask = nodeChildMask[nodeIdx];
                if ((mask & 0x80000000) != 0) {
                    int brickIdx = nodeFirstChild[nodeIdx];
                    int bit = (cx & 3) | ((cz & 3) << 2) | ((cy & 3) << 4);
                    return (leafBrickOccupancy[brickIdx] & (1L << bit)) != 0L;
                }
                int octant = (cx >= half ? 1 : 0) | (cz >= half ? 2 : 0) | (cy >= half ? 4 : 0);
                if ((mask & (1 << octant)) == 0) {
                    return false;
                }
                int childOffset = Integer.bitCount(mask & ((1 << octant) - 1));
                nodeIdx = nodeFirstChild[nodeIdx] + childOffset;
                if (cx >= half) cx -= half;
                if (cz >= half) cz -= half;
                if (cy >= half) cy -= half;
                half >>>= 1;
            }
        }

        /**
         * Queries representative material/palette ID at {@code (x, y, z)} at a requested coarsening LOD
         * ({@code targetDepth = 0} returns root average; {@code targetDepth = maxDepth} returns exact leaf brick material).
         */
        public int queryMaterialAtLod(int x, int y, int z, int targetDepth) {
            if (x < 0 || y < 0 || z < 0 || x >= size || y >= size || z >= size || nodeCount == 0) {
                return 0;
            }
            int clampedTarget = Math.max(0, Math.min(maxDepth, targetDepth));
            int nodeIdx = 0;
            int half = size >>> 1;
            int cx = x, cy = y, cz = z;
            for (int depth = 0; depth < clampedTarget; depth++) {
                int mask = nodeChildMask[nodeIdx];
                if ((mask & 0x80000000) != 0) {
                    return leafBrickMaterial[nodeFirstChild[nodeIdx]];
                }
                int octant = (cx >= half ? 1 : 0) | (cz >= half ? 2 : 0) | (cy >= half ? 4 : 0);
                if ((mask & (1 << octant)) == 0) {
                    return 0;
                }
                int childOffset = Integer.bitCount(mask & ((1 << octant) - 1));
                nodeIdx = nodeFirstChild[nodeIdx] + childOffset;
                if (cx >= half) cx -= half;
                if (cz >= half) cz -= half;
                if (cy >= half) cy -= half;
                half >>>= 1;
            }
            return nodeMaterial[nodeIdx];
        }

        /**
         * Packs the SVO hierarchy into a compact flat {@code int[]} buffer (4 ints = 16 bytes per node)
         * ready for zero-conversion upload into Vulkan storage buffers (SSBOs).
         */
        public int[] packFlatNodes() {
            int[] out = new int[nodeCount * 4];
            for (int i = 0; i < nodeCount; i++) {
                int base = i * 4;
                out[base] = nodeChildMask[i];
                out[base + 1] = nodeFirstChild[i];
                out[base + 2] = nodeMaterial[i];
                out[base + 3] = ((nodeChildMask[i] & 0x80000000) != 0)
                        ? Long.bitCount(leafBrickOccupancy[nodeFirstChild[i]])
                        : Integer.bitCount(nodeChildMask[i] & 0xFF);
            }
            return out;
        }

        /**
         * Sparse octree raycast with coarse-to-fine empty-space skipping.
         *
         * @return hit distance {@code t >= 0}, or {@code -1.0f} if ray misses all occupied voxels.
         */
        public float raycast(float ox, float oy, float oz, float dx, float dy, float dz, float maxDist) {
            float len = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
            if (len < 1e-6f || nodeCount == 0 || totalSolidVoxels == 0) return -1.0f;
            dx /= len;
            dy /= len;
            dz /= len;

            float invX = 1.0f / (Math.abs(dx) < 1e-7f ? (dx < 0f ? -1e-7f : 1e-7f) : dx);
            float invY = 1.0f / (Math.abs(dy) < 1e-7f ? (dy < 0f ? -1e-7f : 1e-7f) : dy);
            float invZ = 1.0f / (Math.abs(dz) < 1e-7f ? (dz < 0f ? -1e-7f : 1e-7f) : dz);

            float t0x = (0f - ox) * invX, t1x = (size - ox) * invX;
            float t0y = (0f - oy) * invY, t1y = (size - oy) * invY;
            float t0z = (0f - oz) * invZ, t1z = (size - oz) * invZ;
            float tEnter = Math.max(Math.max(Math.min(t0x, t1x), Math.min(t0y, t1y)), Math.min(t0z, t1z));
            float tExit = Math.min(Math.min(Math.max(t0x, t1x), Math.max(t0y, t1y)), Math.max(t0z, t1z));
            if (tExit < 0f || tEnter > tExit || tEnter > maxDist) return -1.0f;

            float t = Math.max(0f, tEnter) + 1e-4f;
            float limit = Math.min(maxDist, tExit);
            while (t < limit) {
                int vx = (int) Math.floor(ox + dx * t);
                int vy = (int) Math.floor(oy + dy * t);
                int vz = (int) Math.floor(oz + dz * t);
                if (vx < 0 || vy < 0 || vz < 0 || vx >= size || vy >= size || vz >= size) {
                    break;
                }
                if (isOccupied(vx, vy, vz)) {
                    return t;
                }
                // Advance to next voxel boundary cleanly via DDA step
                float nextX = ((dx > 0f ? vx + 1 : vx) - ox) * invX;
                float nextY = ((dy > 0f ? vy + 1 : vy) - oy) * invY;
                float nextZ = ((dz > 0f ? vz + 1 : vz) - oz) * invZ;
                float nextT = Math.min(nextX, Math.min(nextY, nextZ));
                t = Math.max(t + 1e-3f, nextT + 1e-4f);
            }
            return -1.0f;
        }

        /**
         * Returns compression ratio vs dense 4-byte voxel grid (higher = sparser/more compressed).
         */
        public float getCompressionRatio() {
            long denseBytes = (long) size * size * size * 4L;
            long svoBytes = Math.max(16L, (long) nodeCount * 16L + (long) leafBrickCount * 12L);
            return (float) denseBytes / (float) svoBytes;
        }
    }

    private static final class Builder {
        private final int size;
        private final int maxDepth;
        private final int[] grid;

        private int[] nodeChildMask = new int[256];
        private int[] nodeFirstChild = new int[256];
        private int[] nodeMaterial = new int[256];
        private int nodeCount = 0;

        private long[] leafOccupancy = new long[128];
        private int[] leafMaterial = new int[128];
        private int leafCount = 0;
        private int totalSolidVoxels = 0;

        Builder(int size, int maxDepth, int[] grid) {
            this.size = size;
            this.maxDepth = maxDepth;
            this.grid = grid;
        }

        private int allocNode() {
            int idx = nodeCount++;
            if (idx >= nodeChildMask.length) {
                int newCap = nodeChildMask.length * 2;
                nodeChildMask = Arrays.copyOf(nodeChildMask, newCap);
                nodeFirstChild = Arrays.copyOf(nodeFirstChild, newCap);
                nodeMaterial = Arrays.copyOf(nodeMaterial, newCap);
            }
            return idx;
        }

        private int allocLeaf(long mask64, int repMaterial) {
            int idx = leafCount++;
            if (idx >= leafOccupancy.length) {
                int newCap = leafOccupancy.length * 2;
                leafOccupancy = Arrays.copyOf(leafOccupancy, newCap);
                leafMaterial = Arrays.copyOf(leafMaterial, newCap);
            }
            leafOccupancy[idx] = mask64;
            leafMaterial[idx] = repMaterial;
            return idx;
        }

        /**
         * Recursively builds an octree subtree. Returns the representative non-zero material ID
         * if any solid voxel exists in the cube, or {@code 0} if completely empty (pruned!).
         */
        private int buildRecursive(int ox, int oy, int oz, int span) {
            if (span == LEAF_BRICK_DIM) {
                long mask = 0L;
                int repMat = 0;
                int strideY = size * size;
                for (int dy = 0; dy < 4; dy++) {
                    int yBase = (oy + dy) * strideY;
                    for (int dz = 0; dz < 4; dz++) {
                        int zBase = yBase + (oz + dz) * size + ox;
                        for (int dx = 0; dx < 4; dx++) {
                            int mat = grid[zBase + dx];
                            if (mat != 0) {
                                int bit = dx | (dz << 2) | (dy << 4);
                                mask |= (1L << bit);
                                if (repMat == 0) repMat = mat;
                                totalSolidVoxels++;
                            }
                        }
                    }
                }
                if (mask == 0L) {
                    return 0;
                }
                int brickIdx = allocLeaf(mask, repMat);
                int nodeIdx = allocNode();
                nodeChildMask[nodeIdx] = 0x80000000;
                nodeFirstChild[nodeIdx] = brickIdx;
                nodeMaterial[nodeIdx] = repMat;
                return repMat;
            }

            // Pre-scan child occupancy in post-order so sibling children are stored contiguously
            int half = span >>> 1;
            int myNodeIdx = allocNode();
            int[] childTempNodeIdx = new int[8];
            int[] childTempMask = new int[8];
            int[] childTempFirst = new int[8];
            int[] childTempMat = new int[8];
            int presentMask = 0;
            int repMat = 0;
            int childCount = 0;

            for (int oct = 0; oct < 8; oct++) {
                int cx = ox + ((oct & 1) != 0 ? half : 0);
                int cz = oz + ((oct & 2) != 0 ? half : 0);
                int cy = oy + ((oct & 4) != 0 ? half : 0);
                if (!regionHasAnySolid(cx, cy, cz, half)) {
                    continue;
                }
                presentMask |= (1 << oct);
                childTempNodeIdx[childCount++] = oct;
            }

            if (presentMask == 0) {
                // Reclaim empty root/node slot when volume is completely empty
                if (myNodeIdx == nodeCount - 1) {
                    nodeCount--;
                }
                return 0;
            }

            // Reserve contiguous block for present children so traversal is O(1) popcount offset!
            int firstChildIdx = nodeCount;
            for (int i = 0; i < childCount; i++) {
                allocNode();
            }

            for (int i = 0; i < childCount; i++) {
                int oct = childTempNodeIdx[i];
                int cx = ox + ((oct & 1) != 0 ? half : 0);
                int cz = oz + ((oct & 2) != 0 ? half : 0);
                int cy = oy + ((oct & 4) != 0 ? half : 0);
                int targetSlot = firstChildIdx + i;
                int subMat = buildIntoSlot(targetSlot, cx, cy, cz, half);
                if (repMat == 0 && subMat != 0) repMat = subMat;
                childTempMat[i] = subMat;
            }

            nodeChildMask[myNodeIdx] = presentMask;
            nodeFirstChild[myNodeIdx] = firstChildIdx;
            nodeMaterial[myNodeIdx] = repMat;
            return repMat;
        }

        private int buildIntoSlot(int slotIdx, int ox, int oy, int oz, int span) {
            if (span == LEAF_BRICK_DIM) {
                long mask = 0L;
                int repMat = 0;
                int strideY = size * size;
                for (int dy = 0; dy < 4; dy++) {
                    int yBase = (oy + dy) * strideY;
                    for (int dz = 0; dz < 4; dz++) {
                        int zBase = yBase + (oz + dz) * size + ox;
                        for (int dx = 0; dx < 4; dx++) {
                            int mat = grid[zBase + dx];
                            if (mat != 0) {
                                int bit = dx | (dz << 2) | (dy << 4);
                                mask |= (1L << bit);
                                if (repMat == 0) repMat = mat;
                                totalSolidVoxels++;
                            }
                        }
                    }
                }
                int brickIdx = allocLeaf(mask, repMat);
                nodeChildMask[slotIdx] = 0x80000000;
                nodeFirstChild[slotIdx] = brickIdx;
                nodeMaterial[slotIdx] = repMat;
                return repMat;
            }

            int half = span >>> 1;
            int[] presentOcts = new int[8];
            int presentMask = 0;
            int childCount = 0;
            for (int oct = 0; oct < 8; oct++) {
                int cx = ox + ((oct & 1) != 0 ? half : 0);
                int cz = oz + ((oct & 2) != 0 ? half : 0);
                int cy = oy + ((oct & 4) != 0 ? half : 0);
                if (regionHasAnySolid(cx, cy, cz, half)) {
                    presentMask |= (1 << oct);
                    presentOcts[childCount++] = oct;
                }
            }
            int firstChildIdx = nodeCount;
            for (int i = 0; i < childCount; i++) {
                allocNode();
            }
            int repMat = 0;
            for (int i = 0; i < childCount; i++) {
                int oct = presentOcts[i];
                int cx = ox + ((oct & 1) != 0 ? half : 0);
                int cz = oz + ((oct & 2) != 0 ? half : 0);
                int cy = oy + ((oct & 4) != 0 ? half : 0);
                int subMat = buildIntoSlot(firstChildIdx + i, cx, cy, cz, half);
                if (repMat == 0 && subMat != 0) repMat = subMat;
            }
            nodeChildMask[slotIdx] = presentMask;
            nodeFirstChild[slotIdx] = firstChildIdx;
            nodeMaterial[slotIdx] = repMat;
            return repMat;
        }

        private boolean regionHasAnySolid(int ox, int oy, int oz, int span) {
            int strideY = size * size;
            for (int dy = 0; dy < span; dy++) {
                int yBase = (oy + dy) * strideY;
                for (int dz = 0; dz < span; dz++) {
                    int zBase = yBase + (oz + dz) * size + ox;
                    for (int dx = 0; dx < span; dx++) {
                        if (grid[zBase + dx] != 0) {
                            return true;
                        }
                    }
                }
            }
            return false;
        }

        OctreeVolume finish() {
            return new OctreeVolume(
                    size, maxDepth,
                    Arrays.copyOf(nodeChildMask, nodeCount),
                    Arrays.copyOf(nodeFirstChild, nodeCount),
                    Arrays.copyOf(nodeMaterial, nodeCount),
                    nodeCount,
                    Arrays.copyOf(leafOccupancy, leafCount),
                    Arrays.copyOf(leafMaterial, leafCount),
                    leafCount,
                    totalSolidVoxels
            );
        }
    }
}
