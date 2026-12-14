package net.chiretallyn.jing_zero.repair;

import net.chiretallyn.jing_zero.math.MklMath;
import net.chiretallyn.jing_zero.safety.NaNForbidEngine;
import net.chiretallyn.jing_zero.threading.TbbParallel;
import net.minecraft.nbt.ByteArrayTag;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.LongArrayTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * <h1>ChunkSpatialAiReconstructor</h1>
 * Stage 4 Intel oneMKL + Intel oneTBB Multi-Scale Spatial AI Chunk &amp; Section Reconstructor.
 * <p>
 * Combines boundary observation extraction across neighboring chunks with a native Intel oneMKL
 * {@code LAPACKE_sgesv} ridge-regularized Gaussian RBF + Affine Trend surface solver to infer
 * continuous heightfields, subsurface strata, biome continuity, water tables, light nibble volumes,
 * and valid bit-packed {@code PalettedContainer} sections whenever a chunk's NBT payload is partially
 * salvaged or totally destroyed.
 * <p>
 * Also repairs corrupt existing chunk sections whose {@code block_states.palette} or bit-packed
 * {@code block_states.data} long array length mismatches Minecraft 1.20.1 {@code SimpleBitStorage} invariants.
 */
public final class ChunkSpatialAiReconstructor {

    public static final int MIN_SECTION_Y = -4; // y = -64
    public static final int MAX_SECTION_Y = 19; // y = 319 (top of Y=19 section is 319)
    public static final int WORLD_MIN_Y = MIN_SECTION_Y * 16; // -64
    public static final int WORLD_HEIGHT = (MAX_SECTION_Y - MIN_SECTION_Y + 1) * 16; // 384
    public static final int MC_1201_DATA_VERSION = 3465;

    private static final int MAX_RBF_ANCHORS = 80;
    private static final float RBF_SIGMA = 0.72f;
    private static final float RBF_RIDGE_LAMBDA = 0.015f;

    static {
        try {
            MklMath.ensureLoaded();
        } catch (Throwable ignored) {
        }
    }

    private ChunkSpatialAiReconstructor() {
    }

    /**
     * Repairs a partially recovered chunk {@link CompoundTag} or synthesizes a seamless replacement
     * chunk from neighboring intact chunks when the chunk payload is empty or severely broken.
     */
    public static SpatialAiReport repairOrSynthesizeChunk(
            int targetChunkX,
            int targetChunkZ,
            CompoundTag partialTag,
            NeighborChunkSampler neighborSampler) {

        CompoundTag work = (partialTag != null) ? partialTag.copy() : new CompoundTag();
        NaNForbidEngine.sanitizeCompoundTag(work);

        // Enforce mandatory root coordinates and status metadata
        if (!work.contains("DataVersion", Tag.TAG_INT)) {
            work.putInt("DataVersion", MC_1201_DATA_VERSION);
        }
        work.putInt("xPos", targetChunkX);
        work.putInt("zPos", targetChunkZ);
        if (!work.contains("yPos", Tag.TAG_INT)) {
            work.putInt("yPos", MIN_SECTION_Y);
        }
        String status = work.getString("Status");
        if (status == null || status.isEmpty()) {
            work.putString("Status", "minecraft:full");
        }
        if (!work.contains("isLightOn", Tag.TAG_BYTE)) {
            work.putByte("isLightOn", (byte) 1);
        }

        // Collect intact sections from partial NBT and heal broken palette/bit-packing
        Map<Integer, CompoundTag> intactSections = new HashMap<>();
        int[] sectionStats = new int[2]; // [0]=preserved, [1]=repacked
        if (work.contains("sections", Tag.TAG_LIST)) {
            ListTag secList = work.getList("sections", Tag.TAG_COMPOUND);
            for (int i = 0; i < secList.size(); i++) {
                CompoundTag sec = secList.getCompound(i);
                if (!sec.contains("Y", Tag.TAG_ANY_NUMERIC)) continue;
                int sy = sec.getByte("Y");
                if (sy < -8 || sy > 31) continue;
                if (healSectionNbtInPlace(sec)) {
                    sectionStats[1]++;
                } else {
                    sectionStats[0]++;
                }
                intactSections.put(sy, sec);
            }
        }

        // Extract spatial observations from intact neighboring chunks (radius 1..2)
        List<ColumnObservation> observations = new ArrayList<>(MAX_RBF_ANCHORS);
        int neighborChunksUsed = 0;
        if (neighborSampler != null) {
            neighborChunksUsed = sampleNeighbors(targetChunkX, targetChunkZ, neighborSampler, observations);
        }

        // Also seed internal observations from any intact partial columns so partial-salvage stitches seamlessly
        extractChunkBoundaryColumns(0, 0, work, intactSections, observations, MAX_RBF_ANCHORS);

        boolean needFullOrPartialSurfaceSynthesis = intactSections.size() < 4 || !work.contains("sections", Tag.TAG_LIST);
        boolean mklSolved = false;
        int sectionsSynthesized = 0;

        if (needFullOrPartialSurfaceSynthesis) {
            int[] predictedSurfaceY = new int[256];
            int[] predictedWaterY = new int[256];
            mklSolved = predictHeightfieldMklRbf(observations, predictedSurfaceY, predictedWaterY);

            String dominantSurface = majorityBlock(observations, true, "minecraft:grass_block");
            String dominantSubsurface = majorityBlock(observations, false, "minecraft:dirt");
            String dominantDeep = majorityDeepBlock(observations);
            String dominantBiome = majorityBiome(observations, "minecraft:plains");

            int minObsY = WORLD_HEIGHT;
            int maxObsY = WORLD_MIN_Y;
            for (int i = 0; i < 256; i++) {
                int topY = Math.max(predictedSurfaceY[i], predictedWaterY[i]);
                if (topY < minObsY) minObsY = topY;
                if (topY > maxObsY) maxObsY = topY;
            }
            int minSec = Math.max(MIN_SECTION_Y, -4);
            int maxSec = Math.min(MAX_SECTION_Y, Math.max(4, Math.floorDiv(maxObsY + 16, 16)));

            for (int sy = minSec; sy <= maxSec; sy++) {
                if (intactSections.containsKey(sy)) {
                    continue;
                }
                CompoundTag synthSec = buildSynthesizedSection(
                        sy, predictedSurfaceY, predictedWaterY,
                        dominantSurface, dominantSubsurface, dominantDeep, dominantBiome);
                intactSections.put(sy, synthSec);
                sectionsSynthesized++;
            }
        }

        // Assemble sorted sections list + rebuild valid Heightmaps from actual section contents
        ListTag rebuiltSections = new ListTag();
        List<Integer> sortedY = new ArrayList<>(intactSections.keySet());
        sortedY.sort(Integer::compareTo);
        int[] worldSurfaceH = new int[256];
        int[] motionBlockingH = new int[256];
        Arrays.fill(worldSurfaceH, WORLD_MIN_Y);
        Arrays.fill(motionBlockingH, WORLD_MIN_Y);

        for (int sy : sortedY) {
            CompoundTag sec = intactSections.get(sy);
            rebuiltSections.add(sec);
            accumulateSectionHeightmaps(sec, sy, worldSurfaceH, motionBlockingH);
        }
        work.put("sections", rebuiltSections);

        CompoundTag heightmaps = work.contains("Heightmaps", Tag.TAG_COMPOUND)
                ? work.getCompound("Heightmaps")
                : new CompoundTag();
        heightmaps.put("WORLD_SURFACE", new LongArrayTag(packHeightmap(worldSurfaceH)));
        heightmaps.put("MOTION_BLOCKING", new LongArrayTag(packHeightmap(motionBlockingH)));
        work.put("Heightmaps", heightmaps);

        if (!work.contains("block_entities", Tag.TAG_LIST)) {
            work.put("block_entities", new ListTag());
        }
        if (!work.contains("entities", Tag.TAG_LIST)) {
            work.put("entities", new ListTag());
        }

        NaNForbidEngine.sanitizeCompoundTag(work);
        String summary = String.format(
                "AI repair chunk(%d,%d): neighbors=%d, anchors=%d, mklRbf=%s, preserved=%d, repacked=%d, synthesized=%d",
                targetChunkX, targetChunkZ, neighborChunksUsed, observations.size(), mklSolved,
                sectionStats[0], sectionStats[1], sectionsSynthesized);
        return new SpatialAiReport(
                work, neighborChunksUsed, observations.size(),
                sectionStats[0], sectionStats[1], sectionsSynthesized, mklSolved, summary);
    }

    /**
     * Solves ridge-regularized Gaussian RBF + Affine Trend linear system via Intel oneMKL
     * ({@link MklMath#solveLinearSystem}) to predict all 256 local chunk column elevations.
     */
    public static boolean predictHeightfieldMklRbf(
            List<ColumnObservation> anchors,
            int[] outSurfaceY256,
            int[] outWaterY256) {

        if (anchors == null || anchors.isEmpty()) {
            Arrays.fill(outSurfaceY256, 64);
            Arrays.fill(outWaterY256, Integer.MIN_VALUE);
            return false;
        }

        int m = Math.min(anchors.size(), MAX_RBF_ANCHORS);
        int dim = m + 3; // m RBF weights + affine trend [c0, c1, c2]
        float[] a = new float[dim * dim];
        float[] b = new float[dim]; // solved in-place -> weights[0..dim-1]

        int minH = Integer.MAX_VALUE;
        int maxH = Integer.MIN_VALUE;
        double sumWaterY = 0.0;
        int waterCount = 0;

        float[] uArr = new float[m];
        float[] vArr = new float[m];
        float invTwoSigmaSq = 1.0f / (2.0f * RBF_SIGMA * RBF_SIGMA);

        for (int i = 0; i < m; i++) {
            ColumnObservation obs = anchors.get(i);
            uArr[i] = (obs.localX() - 7.5f) / 16.0f;
            vArr[i] = (obs.localZ() - 7.5f) / 16.0f;
            int sy = obs.surfaceY();
            if (sy < minH) minH = sy;
            if (sy > maxH) maxH = sy;
            if (obs.waterY() > sy) {
                sumWaterY += obs.waterY();
                waterCount++;
            }
            b[i] = (float) sy;
        }

        // Fill kernel block K + lambda*I and affine blocks P, P^T
        for (int i = 0; i < m; i++) {
            float ui = uArr[i];
            float vi = vArr[i];
            for (int j = 0; j < m; j++) {
                float du = ui - uArr[j];
                float dv = vi - vArr[j];
                float kVal = (float) Math.exp(-(du * du + dv * dv) * invTwoSigmaSq);
                if (i == j) kVal += RBF_RIDGE_LAMBDA;
                a[i * dim + j] = kVal;
            }
            a[i * dim + m] = 1.0f;
            a[i * dim + (m + 1)] = ui;
            a[i * dim + (m + 2)] = vi;

            a[m * dim + i] = 1.0f;
            a[(m + 1) * dim + i] = ui;
            a[(m + 2) * dim + i] = vi;
        }
        // Small Tikhonov stabilization on affine corner for guaranteed non-singularity with collinear borders
        a[m * dim + m] = 1.0e-5f;
        a[(m + 1) * dim + (m + 1)] = 1.0e-5f;
        a[(m + 2) * dim + (m + 2)] = 1.0e-5f;

        boolean solved = MklMath.solveLinearSystem(a, b, dim, 1);

        final int safeMin = Math.max(WORLD_MIN_Y + 2, minH - 4);
        final int safeMax = Math.min(315, maxH + 4);
        final int inferredWaterLevel = (waterCount > 0)
                ? (int) Math.round(sumWaterY / waterCount)
                : Integer.MIN_VALUE;

        if (!solved || !allFinite(b)) {
            // Inverse-distance weighting fallback if MKL/solver hit near-degenerate input
            for (int col = 0; col < 256; col++) {
                int lx = col & 15;
                int lz = col >> 4;
                double wSum = 0.0;
                double hSum = 0.0;
                for (int i = 0; i < m; i++) {
                    ColumnObservation obs = anchors.get(i);
                    double dx = lx - obs.localX();
                    double dz = lz - obs.localZ();
                    double w = 1.0 / (dx * dx + dz * dz + 0.5);
                    wSum += w;
                    hSum += w * obs.surfaceY();
                }
                int h = (int) Math.round(hSum / Math.max(1e-9, wSum));
                h = Math.max(safeMin, Math.min(safeMax, h));
                outSurfaceY256[col] = h;
                outWaterY256[col] = (inferredWaterLevel > h) ? inferredWaterLevel : Integer.MIN_VALUE;
            }
            return false;
        }

        final float c0 = b[m];
        final float c1 = b[m + 1];
        final float c2 = b[m + 2];

        // Evaluate continuous RBF field over the 256 chunk columns using Intel oneTBB work-stealing loop
        TbbParallel.parallelForBlocked(0L, 256L, 64L, (start, end) -> {
            for (int col = (int) start; col < (int) end; col++) {
                float u = ((col & 15) - 7.5f) / 16.0f;
                float v = ((col >> 4) - 7.5f) / 16.0f;
                float pred = c0 + c1 * u + c2 * v;
                for (int i = 0; i < m; i++) {
                    float du = u - uArr[i];
                    float dv = v - vArr[i];
                    pred += b[i] * (float) Math.exp(-(du * du + dv * dv) * invTwoSigmaSq);
                }
                int h = Math.round(NaNForbidEngine.sanitizeFloat(pred, 64.0f, NaNForbidEngine.Domain.CHUNK_REPAIR));
                h = Math.max(safeMin, Math.min(safeMax, h));
                outSurfaceY256[col] = h;
                outWaterY256[col] = (inferredWaterLevel > h) ? inferredWaterLevel : Integer.MIN_VALUE;
            }
        });
        return true;
    }

    private static boolean allFinite(float[] arr) {
        for (float v : arr) {
            if (!Float.isFinite(v)) return false;
        }
        return true;
    }

    private static int sampleNeighbors(
            int cx,
            int cz,
            NeighborChunkSampler sampler,
            List<ColumnObservation> outObs) {

        int chunksLoaded = 0;
        // Prioritize orthogonal immediate neighbors (border seams), then diagonals & 2-ring
        int[][] offsets = {
                {-1, 0}, {1, 0}, {0, -1}, {0, 1},
                {-1, -1}, {1, -1}, {-1, 1}, {1, 1},
                {-2, 0}, {2, 0}, {0, -2}, {0, 2}
        };
        for (int[] off : offsets) {
            if (outObs.size() >= MAX_RBF_ANCHORS) break;
            int dx = off[0];
            int dz = off[1];
            CompoundTag nTag;
            try {
                nTag = sampler.loadNeighborChunk(cx + dx, cz + dz);
            } catch (Throwable ignored) {
                continue;
            }
            if (nTag == null || !nTag.contains("sections", Tag.TAG_LIST)) continue;

            Map<Integer, CompoundTag> nSecs = new HashMap<>();
            ListTag secList = nTag.getList("sections", Tag.TAG_COMPOUND);
            for (int i = 0; i < secList.size(); i++) {
                CompoundTag sec = secList.getCompound(i);
                if (sec.contains("Y", Tag.TAG_ANY_NUMERIC)) {
                    nSecs.put((int) sec.getByte("Y"), sec);
                }
            }
            if (nSecs.isEmpty()) continue;
            chunksLoaded++;
            extractChunkBoundaryColumns(dx, dz, nTag, nSecs, outObs, MAX_RBF_ANCHORS);
        }
        return chunksLoaded;
    }

    private static void extractChunkBoundaryColumns(
            int relChunkDx,
            int relChunkDz,
            CompoundTag chunkTag,
            Map<Integer, CompoundTag> sections,
            List<ColumnObservation> outObs,
            int maxTotal) {

        // Sample boundary rows facing (0, 0) at high density for rock-solid seam continuity
        int[] xs = relChunkDx == -1 ? new int[]{14, 15}
                : (relChunkDx == 1 ? new int[]{0, 1} : new int[]{1, 5, 10, 14});
        int[] zs = relChunkDz == -1 ? new int[]{14, 15}
                : (relChunkDz == 1 ? new int[]{0, 1} : new int[]{1, 5, 10, 14});

        int[] sortedSecYs = sections.keySet().stream().sorted((a, b) -> Integer.compare(b, a)).mapToInt(Integer::intValue).toArray();

        for (int lx : xs) {
            for (int lz : zs) {
                if (outObs.size() >= maxTotal) return;
                ColumnObservation col = inspectSingleColumn(
                        relChunkDx * 16.0f + lx,
                        relChunkDz * 16.0f + lz,
                        lx, lz, sortedSecYs, sections);
                if (col != null) {
                    outObs.add(col);
                }
            }
        }
    }

    private static ColumnObservation inspectSingleColumn(
            float targetLocalX,
            float targetLocalZ,
            int lx,
            int lz,
            int[] descSectionYs,
            Map<Integer, CompoundTag> sections) {

        int surfaceY = Integer.MIN_VALUE;
        int waterY = Integer.MIN_VALUE;
        String surfaceBlock = null;
        String subsurfaceBlock = null;
        String deepBlock = "minecraft:stone";
        String biomeId = null;

        for (int sy : descSectionYs) {
            CompoundTag sec = sections.get(sy);
            if (sec == null) continue;

            if (biomeId == null && sec.contains("biomes", Tag.TAG_COMPOUND)) {
                biomeId = sampleFirstBiome(sec.getCompound("biomes"), lx >> 2, lz >> 2);
            }

            if (!sec.contains("block_states", Tag.TAG_COMPOUND)) continue;
            CompoundTag bs = sec.getCompound("block_states");
            ListTag palette = bs.getList("palette", Tag.TAG_COMPOUND);
            if (palette.isEmpty()) continue;

            // Fast skip if section is uniform air
            if (palette.size() == 1 && isAirName(palette.getCompound(0).getString("Name"))) {
                continue;
            }

            int[] idx4096 = decodePalettedSectionIndices(bs, palette.size());
            for (int ly = 15; ly >= 0; ly--) {
                int worldY = sy * 16 + ly;
                int blockIdx = (ly << 8) | (lz << 4) | lx;
                int pIdx = idx4096 != null ? idx4096[blockIdx] : 0;
                if (pIdx < 0 || pIdx >= palette.size()) pIdx = 0;
                String name = palette.getCompound(pIdx).getString("Name");
                if (isAirName(name)) continue;

                if ("minecraft:water".equals(name)) {
                    if (waterY == Integer.MIN_VALUE) waterY = worldY;
                    continue;
                }
                if (surfaceY == Integer.MIN_VALUE) {
                    surfaceY = worldY;
                    surfaceBlock = name;
                } else if (subsurfaceBlock == null && worldY <= surfaceY - 1) {
                    subsurfaceBlock = name;
                } else if (worldY <= surfaceY - 5 && ("minecraft:stone".equals(name) || "minecraft:deepslate".equals(name))) {
                    deepBlock = name;
                    return new ColumnObservation(
                            targetLocalX, targetLocalZ, surfaceY, waterY,
                            surfaceBlock, subsurfaceBlock != null ? subsurfaceBlock : surfaceBlock, deepBlock,
                            biomeId != null ? biomeId : "minecraft:plains");
                }
            }
        }

        if (surfaceY == Integer.MIN_VALUE) {
            return null;
        }
        return new ColumnObservation(
                targetLocalX, targetLocalZ, surfaceY, waterY,
                surfaceBlock != null ? surfaceBlock : "minecraft:grass_block",
                subsurfaceBlock != null ? subsurfaceBlock : "minecraft:dirt",
                deepBlock,
                biomeId != null ? biomeId : "minecraft:plains");
    }

    /**
     * Validates and heals an existing section's {@code block_states} and {@code biomes} {@code PalettedContainer}
     * bit-packing invariants.
     *
     * @return {@code true} if repair mutations were applied
     */
    public static boolean healSectionNbtInPlace(CompoundTag sec) {
        if (sec == null) return false;
        boolean modified = false;

        if (!sec.contains("block_states", Tag.TAG_COMPOUND)) {
            CompoundTag bs = new CompoundTag();
            bs.put("palette", singletonBlockPalette("minecraft:air"));
            sec.put("block_states", bs);
            modified = true;
        } else {
            CompoundTag bs = sec.getCompound("block_states");
            ListTag palette = bs.getList("palette", Tag.TAG_COMPOUND);
            if (palette.isEmpty()) {
                palette = singletonBlockPalette("minecraft:air");
                bs.put("palette", palette);
                bs.remove("data");
                modified = true;
            } else {
                for (int i = 0; i < palette.size(); i++) {
                    CompoundTag entry = palette.getCompound(i);
                    String name = entry.getString("Name");
                    if (name == null || name.isEmpty() || !name.contains(":")) {
                        entry.putString("Name", "minecraft:stone");
                        modified = true;
                    }
                }
                int palSize = palette.size();
                if (palSize == 1) {
                    if (bs.contains("data")) {
                        bs.remove("data");
                        modified = true;
                    }
                } else {
                    int bits = Math.max(4, 32 - Integer.numberOfLeadingZeros(palSize - 1));
                    int entriesPerLong = 64 / bits;
                    int expectedLongs = (4096 + entriesPerLong - 1) / entriesPerLong;
                    long[] existing = bs.contains("data", Tag.TAG_LONG_ARRAY) ? bs.getLongArray("data") : new long[0];
                    if (existing.length != expectedLongs) {
                        // Rescued partial data: safely pad or clip and clamp all palette indices into [0..palSize-1]
                        int[] indices = new int[4096];
                        if (existing.length > 0) {
                            unpackSimpleBitStorage(existing, bits, 4096, indices);
                        }
                        for (int k = 0; k < 4096; k++) {
                            if (indices[k] < 0 || indices[k] >= palSize) {
                                indices[k] = 0;
                            }
                        }
                        bs.putLongArray("data", packSimpleBitStorage(indices, bits));
                        modified = true;
                    }
                }
            }
        }

        if (!sec.contains("biomes", Tag.TAG_COMPOUND)) {
            CompoundTag biomes = new CompoundTag();
            ListTag bPal = new ListTag();
            bPal.add(StringTag.valueOf("minecraft:plains"));
            biomes.put("palette", bPal);
            sec.put("biomes", biomes);
            modified = true;
        }
        return modified;
    }

    private static CompoundTag buildSynthesizedSection(
            int sectionY,
            int[] surfaceY256,
            int[] waterY256,
            String surfaceBlock,
            String subsurfaceBlock,
            String deepBlock,
            String biomeId) {

        Map<String, Integer> paletteMap = new LinkedHashMap<>();
        paletteMap.put("minecraft:air", 0);

        int[] indices = new int[4096];
        int secBaseY = sectionY * 16;

        for (int ly = 0; ly < 16; ly++) {
            int worldY = secBaseY + ly;
            int yOff = ly << 8;
            for (int lz = 0; lz < 16; lz++) {
                int zOff = lz << 4;
                for (int lx = 0; lx < 16; lx++) {
                    int col = zOff | lx;
                    int surfY = surfaceY256[col];
                    int waterY = waterY256[col];

                    String blockName;
                    if (worldY <= WORLD_MIN_Y + 1) {
                        blockName = "minecraft:bedrock";
                    } else if (worldY < 0 && worldY <= surfY - 3) {
                        blockName = "minecraft:deepslate";
                    } else if (worldY < surfY - 3) {
                        blockName = deepBlock;
                    } else if (worldY < surfY) {
                        blockName = (waterY > surfY && worldY >= surfY - 2) ? "minecraft:sand" : subsurfaceBlock;
                    } else if (worldY == surfY) {
                        blockName = (waterY > surfY) ? "minecraft:sand" : surfaceBlock;
                    } else if (worldY <= waterY) {
                        blockName = "minecraft:water";
                    } else {
                        blockName = "minecraft:air";
                    }

                    Integer pIdx = paletteMap.get(blockName);
                    if (pIdx == null) {
                        pIdx = paletteMap.size();
                        paletteMap.put(blockName, pIdx);
                    }
                    indices[yOff | col] = pIdx;
                }
            }
        }

        CompoundTag sec = new CompoundTag();
        sec.putByte("Y", (byte) sectionY);

        CompoundTag bs = new CompoundTag();
        ListTag palList = new ListTag();
        for (String bName : paletteMap.keySet()) {
            CompoundTag entry = new CompoundTag();
            entry.putString("Name", bName);
            palList.add(entry);
        }
        bs.put("palette", palList);
        if (paletteMap.size() > 1) {
            int bits = Math.max(4, 32 - Integer.numberOfLeadingZeros(paletteMap.size() - 1));
            bs.putLongArray("data", packSimpleBitStorage(indices, bits));
        }
        sec.put("block_states", bs);

        CompoundTag biomes = new CompoundTag();
        ListTag bPal = new ListTag();
        bPal.add(StringTag.valueOf(biomeId));
        biomes.put("palette", bPal);
        sec.put("biomes", biomes);

        // Build clean 2048-byte SkyLight & BlockLight nibble volumes
        byte[] skyLight = new byte[2048];
        byte[] blockLight = new byte[2048];
        for (int ly = 0; ly < 16; ly++) {
            int worldY = secBaseY + ly;
            for (int lz = 0; lz < 16; lz++) {
                for (int lx = 0; lx < 16; lx++) {
                    int topSolidOrWater = Math.max(surfaceY256[(lz << 4) | lx], waterY256[(lz << 4) | lx]);
                    int skyVal = (worldY > topSolidOrWater) ? 15 : 0;
                    if (skyVal != 0) {
                        int nibbleIdx = (ly << 8) | (lz << 4) | lx;
                        int byteIdx = nibbleIdx >> 1;
                        if ((nibbleIdx & 1) == 0) {
                            skyLight[byteIdx] |= (byte) (skyVal & 0x0F);
                        } else {
                            skyLight[byteIdx] |= (byte) ((skyVal & 0x0F) << 4);
                        }
                    }
                }
            }
        }
        sec.put("SkyLight", new ByteArrayTag(skyLight));
        sec.put("BlockLight", new ByteArrayTag(blockLight));
        return sec;
    }

    private static void accumulateSectionHeightmaps(
            CompoundTag sec,
            int sectionY,
            int[] worldSurfaceH,
            int[] motionBlockingH) {

        if (!sec.contains("block_states", Tag.TAG_COMPOUND)) return;
        CompoundTag bs = sec.getCompound("block_states");
        ListTag palette = bs.getList("palette", Tag.TAG_COMPOUND);
        if (palette.isEmpty()) return;

        int[] idx4096 = (palette.size() == 1) ? null : decodePalettedSectionIndices(bs, palette.size());
        int baseY = sectionY * 16;

        if (idx4096 == null) {
            String singleName = palette.getCompound(0).getString("Name");
            if (isAirName(singleName)) return;
            int topY = baseY + 16;
            boolean fluid = "minecraft:water".equals(singleName) || "minecraft:lava".equals(singleName);
            for (int c = 0; c < 256; c++) {
                if (topY > worldSurfaceH[c]) worldSurfaceH[c] = topY;
                if (!fluid && topY > motionBlockingH[c]) motionBlockingH[c] = topY;
            }
            return;
        }

        for (int ly = 15; ly >= 0; ly--) {
            int yAbove = baseY + ly + 1;
            int yOff = ly << 8;
            for (int c = 0; c < 256; c++) {
                if (yAbove <= motionBlockingH[c] && yAbove <= worldSurfaceH[c]) continue;
                int p = idx4096[yOff | c];
                if (p < 0 || p >= palette.size()) continue;
                String name = palette.getCompound(p).getString("Name");
                if (isAirName(name)) continue;
                if (yAbove > worldSurfaceH[c]) worldSurfaceH[c] = yAbove;
                if (!"minecraft:water".equals(name) && !"minecraft:lava".equals(name)) {
                    if (yAbove > motionBlockingH[c]) motionBlockingH[c] = yAbove;
                }
            }
        }
    }

    private static long[] packHeightmap(int[] topY256) {
        int[] encoded = new int[256];
        for (int i = 0; i < 256; i++) {
            encoded[i] = Math.max(0, Math.min(511, topY256[i] - WORLD_MIN_Y));
        }
        return packSimpleBitStorage(encoded, 9);
    }

    public static long[] packSimpleBitStorage(int[] values, int bitsPerEntry) {
        int entriesPerLong = 64 / bitsPerEntry;
        int longCount = (values.length + entriesPerLong - 1) / entriesPerLong;
        long[] out = new long[longCount];
        long mask = (1L << bitsPerEntry) - 1L;
        int idx = 0;
        for (int li = 0; li < longCount; li++) {
            long acc = 0L;
            int remain = Math.min(entriesPerLong, values.length - idx);
            for (int k = remain - 1; k >= 0; k--) {
                acc = (acc << bitsPerEntry) | (values[idx + k] & mask);
            }
            out[li] = acc;
            idx += remain;
        }
        return out;
    }

    public static void unpackSimpleBitStorage(long[] data, int bitsPerEntry, int valueCount, int[] out) {
        int entriesPerLong = Math.max(1, 64 / bitsPerEntry);
        long mask = (1L << bitsPerEntry) - 1L;
        int idx = 0;
        for (int li = 0; li < data.length && idx < valueCount; li++) {
            long word = data[li];
            int take = Math.min(entriesPerLong, valueCount - idx);
            for (int k = 0; k < take; k++) {
                out[idx++] = (int) (word & mask);
                word >>>= bitsPerEntry;
            }
        }
    }

    private static int[] decodePalettedSectionIndices(CompoundTag bs, int palSize) {
        if (palSize <= 1 || !bs.contains("data", Tag.TAG_LONG_ARRAY)) {
            return null;
        }
        int bits = Math.max(4, 32 - Integer.numberOfLeadingZeros(palSize - 1));
        long[] raw = bs.getLongArray("data");
        int[] out = new int[4096];
        unpackSimpleBitStorage(raw, bits, 4096, out);
        return out;
    }

    private static ListTag singletonBlockPalette(String blockName) {
        ListTag list = new ListTag();
        CompoundTag c = new CompoundTag();
        c.putString("Name", blockName);
        list.add(c);
        return list;
    }

    private static String sampleFirstBiome(CompoundTag biomes, int qx, int qz) {
        ListTag pal = biomes.getList("palette", Tag.TAG_STRING);
        if (pal.isEmpty()) return "minecraft:plains";
        return pal.getString(0);
    }

    private static boolean isAirName(String name) {
        return name == null || name.isEmpty()
                || "minecraft:air".equals(name)
                || "minecraft:cave_air".equals(name)
                || "minecraft:void_air".equals(name);
    }

    private static String majorityBlock(List<ColumnObservation> obs, boolean surface, String fallback) {
        if (obs.isEmpty()) return fallback;
        Map<String, Integer> freq = new HashMap<>();
        for (ColumnObservation o : obs) {
            String key = surface ? o.surfaceBlock() : o.subsurfaceBlock();
            freq.merge(key, 1, Integer::sum);
        }
        String best = fallback;
        int bestCount = 0;
        for (Map.Entry<String, Integer> e : freq.entrySet()) {
            if (e.getValue() > bestCount) {
                best = e.getKey();
                bestCount = e.getValue();
            }
        }
        return best;
    }

    private static String majorityDeepBlock(List<ColumnObservation> obs) {
        if (obs.isEmpty()) return "minecraft:stone";
        Map<String, Integer> freq = new HashMap<>();
        for (ColumnObservation o : obs) {
            freq.merge(o.deepBlock(), 1, Integer::sum);
        }
        String best = "minecraft:stone";
        int bestCount = 0;
        for (Map.Entry<String, Integer> e : freq.entrySet()) {
            if (e.getValue() > bestCount) {
                best = e.getKey();
                bestCount = e.getValue();
            }
        }
        return best;
    }

    private static String majorityBiome(List<ColumnObservation> obs, String fallback) {
        if (obs.isEmpty()) return fallback;
        Map<String, Integer> freq = new HashMap<>();
        for (ColumnObservation o : obs) {
            freq.merge(o.biomeId(), 1, Integer::sum);
        }
        String best = fallback;
        int bestCount = 0;
        for (Map.Entry<String, Integer> e : freq.entrySet()) {
            if (e.getValue() > bestCount) {
                best = e.getKey();
                bestCount = e.getValue();
            }
        }
        return best;
    }

    @FunctionalInterface
    public interface NeighborChunkSampler {
        CompoundTag loadNeighborChunk(int neighborChunkX, int neighborChunkZ);
    }

    public record ColumnObservation(
            float localX,
            float localZ,
            int surfaceY,
            int waterY,
            String surfaceBlock,
            String subsurfaceBlock,
            String deepBlock,
            String biomeId
    ) {
    }

    public record SpatialAiReport(
            CompoundTag repairedChunkTag,
            int neighborChunksSampled,
            int rbfAnchorCount,
            int sectionsPreserved,
            int sectionsRepacked,
            int sectionsSynthesized,
            boolean mklLinearSolved,
            String summary
    ) {
    }
}
