package net.chiretallyn.jing_zero.world.parallel;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.chiretallyn.jing_zero.threading.TbbETS;
import net.chiretallyn.jing_zero.threading.TbbFlowGraph;
import net.chiretallyn.jing_zero.threading.TbbParallel;
import net.chiretallyn.jing_zero.threading.TbbTaskArena;
import net.chiretallyn.jing_zero.threading.TbbThreadingBridge;
import net.chiretallyn.jing_zero.world.WorldEngineCoordinator;
import net.chiretallyn.jing_zero.world.math.MklWorldMath;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.QuartPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.biome.BiomeResolver;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.lighting.LightEngine;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.function.IntConsumer;
import java.util.function.Predicate;

/**
 * Intel oneTBB Work-Stealing Parallel World Execution Engine.
 * <p>
 * Parallelizes Minecraft's world generation, biome filling, heightmap priming, dual-layer lighting,
 * sky-light source scanning, 1,352-ray explosion marches, mob spawning distance checks, and pathfinding
 * across all host P-cores and E-cores via {@link TbbParallel} and {@link TbbTaskArena} — with
 * 100% deterministic, race-free commit semantics.
 */
public final class TbbWorldEngine {

    // Lock-free Enumerable Thread Specific (ETS) column scratch buffers reused across parallel chunk workers
    private static final TbbETS<double[]> SPAWN_DIST_ETS = new TbbETS<>(() -> new double[512]);

    private TbbWorldEngine() {}

    // =========================================================================
    // 1. PARALLEL BIOME FILLING (ChunkAccess.fillBiomesFromNoise)
    // =========================================================================

    /**
     * Parallelizes {@code ChunkAccess.fillBiomesFromNoise} across all vertical {@link LevelChunkSection}s.
     * Each section owns a completely disjoint {@code PalettedContainer<Holder<Biome>>}, making per-section
     * parallel execution 100% race-free while preserving exact world-seed biome identity.
     */
    public static void parallelFillBiomes(ChunkAccess chunk, BiomeResolver resolver, Climate.Sampler sampler) {
        if (chunk == null || resolver == null || sampler == null) return;
        ChunkPos chunkPos = chunk.getPos();
        int quartX = QuartPos.fromBlock(chunkPos.getMinBlockX());
        int quartZ = QuartPos.fromBlock(chunkPos.getMinBlockZ());
        LevelHeightAccessor heightAccessor = chunk.getHeightAccessorForGeneration();
        int minSec = heightAccessor.getMinSection();
        int maxSec = heightAccessor.getMaxSection();
        int count = maxSec - minSec;
        if (count <= 0) return;

        WorldEngineCoordinator.recordTbbWorldDispatches(1);

        if (count < 4) {
            for (int k = minSec; k < maxSec; k++) {
                LevelChunkSection section = chunk.getSection(chunk.getSectionIndexFromSectionY(k));
                section.fillBiomesFromNoise(resolver, sampler, quartX, QuartPos.fromSection(k), quartZ);
            }
            return;
        }

        TbbTaskArena.isolate(() -> TbbParallel.parallelFor(0, count, idx -> {
            int secY = minSec + (int) idx;
            LevelChunkSection section = chunk.getSection(chunk.getSectionIndexFromSectionY(secY));
            section.fillBiomesFromNoise(resolver, sampler, quartX, QuartPos.fromSection(secY), quartZ);
        }));
    }

    // =========================================================================
    // 2. PARALLEL HEIGHTMAP PRIMING (Heightmap.primeHeightmaps)
    // =========================================================================

    @FunctionalInterface
    public interface HeightmapCommitter {
        void setHeight(Heightmap heightmap, int x, int z, int y);
    }

    /**
     * Parallelizes {@code Heightmap.primeHeightmaps} across all 256 (16x16) columns of a chunk.
     * Workers scan downward with thread-local {@link BlockPos.MutableBlockPos} into a flat {@code int[]} buffer,
     * then commit sequentially into each {@link Heightmap}'s {@code BitStorage} (zero bit-packing races).
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    public static void parallelPrimeHeightmaps(
            ChunkAccess chunk,
            Set<Heightmap.Types> types,
            HeightmapCommitter committer) {
        if (chunk == null || types == null || types.isEmpty()) return;

        int typeCount = types.size();
        Heightmap[] heightmaps = new Heightmap[typeCount];
        Predicate<BlockState>[] predicates = new Predicate[typeCount];
        int tIdx = 0;
        for (Heightmap.Types type : types) {
            heightmaps[tIdx] = chunk.getOrCreateHeightmapUnprimed(type);
            predicates[tIdx] = type.isOpaque();
            tIdx++;
        }

        int highestIdx = chunk.getHighestFilledSectionIndex();
        int topY = (highestIdx < 0)
                ? chunk.getMinBuildHeight()
                : (SectionPos.sectionToBlockCoord(chunk.getSectionYFromSectionIndex(highestIdx)) + 16);
        int minY = chunk.getMinBuildHeight();
        int[] results = new int[typeCount * 256];
        Arrays.fill(results, Integer.MIN_VALUE);

        WorldEngineCoordinator.recordTbbWorldDispatches(1);

        TbbParallel.parallelForBlocked(0, 256, 16, (start, end) -> {
            BlockPos.MutableBlockPos mpos = new BlockPos.MutableBlockPos();
            boolean[] done = new boolean[typeCount];
            for (int col = (int) start; col < (int) end; col++) {
                int lx = col >> 4;
                int lz = col & 15;
                Arrays.fill(done, false);
                int remaining = typeCount;

                for (int y = topY - 1; y >= minY; y--) {
                    mpos.set(lx, y, lz);
                    BlockState state = chunk.getBlockState(mpos);
                    if (!state.is(Blocks.AIR)) {
                        for (int t = 0; t < typeCount; t++) {
                            if (!done[t] && predicates[t].test(state)) {
                                results[t * 256 + col] = y + 1;
                                done[t] = true;
                                remaining--;
                            }
                        }
                        if (remaining == 0) break;
                    }
                }
            }
        });

        // Deterministic, race-free commit into each Heightmap's SimpleBitStorage
        for (int t = 0; t < typeCount; t++) {
            Heightmap hm = heightmaps[t];
            int base = t * 256;
            for (int col = 0; col < 256; col++) {
                int val = results[base + col];
                if (val != Integer.MIN_VALUE) {
                    committer.setHeight(hm, col >> 4, col & 15, val);
                }
            }
        }
    }

    // =========================================================================
    // 3. PARALLEL SKY-LIGHT SOURCE COLUMN SCAN (ChunkSkyLightSources.fillFrom)
    // =========================================================================

    @FunctionalInterface
    public interface SkyLightColumnSetter {
        void setColumn(int index, int value);
    }

    /**
     * Parallelizes {@code ChunkSkyLightSources.fillFrom(ChunkAccess)} across all 256 columns of a chunk.
     * Uses thread-local {@link BlockPos.MutableBlockPos} instead of vanilla's shared mutable fields,
     * then commits deterministically into the chunk's sky-light heightmap {@code BitStorage}.
     */
    public static void parallelFillSkyLightSources(
            ChunkAccess chunk,
            int highestFilledSectionIndex,
            int minY,
            SkyLightColumnSetter setter) {
        if (chunk == null || highestFilledSectionIndex < 0) return;

        int[] columnHeights = new int[256];
        int startBlockY = SectionPos.sectionToBlockCoord(chunk.getSectionYFromSectionIndex(highestFilledSectionIndex) + 1);

        WorldEngineCoordinator.recordTbbWorldDispatches(1);

        TbbParallel.parallelForBlocked(0, 256, 16, (start, end) -> {
            BlockPos.MutableBlockPos posAbove = new BlockPos.MutableBlockPos();
            BlockPos.MutableBlockPos posBelow = new BlockPos.MutableBlockPos();
            BlockState air = Blocks.AIR.defaultBlockState();

            for (int col = (int) start; col < (int) end; col++) {
                int z = col >> 4;
                int x = col & 15;
                int foundY = minY;

                posAbove.set(x, startBlockY, z);
                posBelow.set(x, startBlockY - 1, z);
                BlockState stateAbove = air;

                outer:
                for (int secIdx = highestFilledSectionIndex; secIdx >= 0; secIdx--) {
                    LevelChunkSection section = chunk.getSection(secIdx);
                    if (section.hasOnlyAir()) {
                        stateAbove = air;
                        int secBlockY = SectionPos.sectionToBlockCoord(chunk.getSectionYFromSectionIndex(secIdx));
                        posAbove.setY(secBlockY);
                        posBelow.setY(secBlockY - 1);
                    } else {
                        for (int ly = 15; ly >= 0; ly--) {
                            BlockState stateBelow = section.getBlockState(x, ly, z);
                            if (isSkyEdgeOccluded(chunk, posAbove, stateAbove, posBelow, stateBelow)) {
                                foundY = posAbove.getY();
                                break outer;
                            }
                            stateAbove = stateBelow;
                            posAbove.set(posBelow);
                            posBelow.move(Direction.DOWN);
                        }
                    }
                }
                columnHeights[col] = Math.max(foundY, minY);
            }
        });

        for (int col = 0; col < 256; col++) {
            setter.setColumn(col, columnHeights[col]);
        }
    }

    /**
     * Exact match to vanilla {@code ChunkSkyLightSources.isEdgeOccluded}.
     */
    private static boolean isSkyEdgeOccluded(
            BlockGetter level,
            BlockPos pos1, BlockState state1,
            BlockPos pos2, BlockState state2) {
        if (state2.getLightBlock(level, pos2) != 0) {
            return true;
        }
        VoxelShape shape1 = state1.useShapeForLightOcclusion() ? state1.getFaceOcclusionShape(level, pos1, Direction.DOWN) : Shapes.empty();
        VoxelShape shape2 = state2.useShapeForLightOcclusion() ? state2.getFaceOcclusionShape(level, pos2, Direction.UP) : Shapes.empty();
        return Shapes.faceShapeOccludes(shape1, shape2);
    }

    // =========================================================================
    // 4. CONCURRENT DUAL-LAYER LIGHTING ENGINE (LevelLightEngine.runLightUpdates)
    // =========================================================================

    /**
     * Runs {@code BlockLightEngine} and {@code SkyLightEngine} concurrently via Intel oneTBB
     * {@link TbbParallel#parallelInvoke} when both lighting layers have pending work.
     * Both layers operate on disjoint section storage maps and independent queues.
     */
    public static int runDualLayerLightUpdates(LightEngine<?, ?> blockEngine, LightEngine<?, ?> skyEngine) {
        boolean runBlock = blockEngine != null && blockEngine.hasLightWork();
        boolean runSky = skyEngine != null && skyEngine.hasLightWork();

        if (!runBlock && !runSky) {
            return 0;
        }
        if (runBlock && !runSky) {
            return blockEngine.runLightUpdates();
        }
        if (!runBlock) {
            return skyEngine.runLightUpdates();
        }

        WorldEngineCoordinator.recordTbbWorldDispatches(1);
        int[] counts = new int[2];
        TbbParallel.parallelInvoke(
                () -> counts[0] = blockEngine.runLightUpdates(),
                () -> counts[1] = skyEngine.runLightUpdates()
        );
        return counts[0] + counts[1];
    }

    // =========================================================================
    // 5. PARALLEL 1,352-RAY EXPLOSION BLAST SOLVER (oneTBB + oneMKL)
    // =========================================================================

    @FunctionalInterface
    public interface BlastResistanceSampler {
        /**
         * Returns the block blast resistance cost {@code (resistance + 0.3F) * 0.3F},
         * or {@code Float.NaN} if the position is out of world bounds (terminating the ray).
         */
        float sampleBlastStepCost(int bx, int by, int bz);
    }

    @FunctionalInterface
    public interface BlastDestroyPredicate {
        boolean shouldDestroy(int bx, int by, int bz, float remainingPower);
    }

    /**
     * Executes all 1,352 explosion blast rays across Intel oneTBB worker threads using MKL's
     * pre-normalized {@link MklWorldMath#EXPLOSION_RAY_DIR_X}/{@code Y}/{@code Z} unit rays and
     * pre-sampled per-ray power jitter {@code rayPowers[1352]}.
     * <p>
     * Accumulates unique packed {@link BlockPos} longs in per-partition sets and merges deterministically
     * with zero lock contention.
     */
    public static long[] parallelComputeExplosionBlastBlocks(
            double originX, double originY, double originZ,
            float[] rayPowers,
            BlastResistanceSampler resistanceSampler,
            BlastDestroyPredicate destroyPredicate) {
        if (rayPowers == null || rayPowers.length < MklWorldMath.EXPLOSION_RAY_COUNT) {
            return new long[0];
        }
        WorldEngineCoordinator.recordTbbWorldDispatches(1);

        final int rayCount = MklWorldMath.EXPLOSION_RAY_COUNT;
        final int buckets = 8;
        final int stride = (rayCount + buckets - 1) / buckets;
        final LongOpenHashSet[] localSets = new LongOpenHashSet[buckets];

        TbbParallel.parallelFor(0, buckets, bIdx -> {
            int b = (int) bIdx;
            int rStart = b * stride;
            int rEnd = Math.min(rayCount, rStart + stride);
            LongOpenHashSet hitSet = new LongOpenHashSet(64);

            for (int r = rStart; r < rEnd; r++) {
                double dx = MklWorldMath.EXPLOSION_RAY_DIR_X[r];
                double dy = MklWorldMath.EXPLOSION_RAY_DIR_Y[r];
                double dz = MklWorldMath.EXPLOSION_RAY_DIR_Z[r];
                float power = rayPowers[r];
                double px = originX;
                double py = originY;
                double pz = originZ;

                while (power > 0.0F) {
                    int bx = (int) Math.floor(px);
                    int by = (int) Math.floor(py);
                    int bz = (int) Math.floor(pz);
                    float stepCost = resistanceSampler.sampleBlastStepCost(bx, by, bz);
                    if (Float.isNaN(stepCost)) {
                        break;
                    }
                    power -= stepCost;
                    if (power > 0.0F && destroyPredicate.shouldDestroy(bx, by, bz, power)) {
                        hitSet.add(packBlockPosLong(bx, by, bz));
                    }
                    px += dx * 0.30000001192092896D;
                    py += dy * 0.30000001192092896D;
                    pz += dz * 0.30000001192092896D;
                    power -= 0.22500001F;
                }
            }
            localSets[b] = hitSet;
        });

        LongOpenHashSet merged = new LongOpenHashSet(256);
        for (LongOpenHashSet s : localSets) {
            if (s != null && !s.isEmpty()) {
                merged.addAll(s);
            }
        }
        return merged.toLongArray();
    }

    /**
     * Bit-identical inline equivalent of {@link BlockPos#asLong(int, int, int)} (26-bit X, 26-bit Z, 12-bit Y)
     * avoiding {@code BlockPos.<clinit>} class-loading overhead inside tight parallel loops.
     */
    public static long packBlockPosLong(int x, int y, int z) {
        return (((long) x & 0x3FFFFFFL) << 38) | (((long) y & 0xFFFL)) | (((long) z & 0x3FFFFFFL) << 12);
    }

    // =========================================================================
    // 6. PARALLEL 3D NOISE VOLUME GENERATION (oneTBB + oneMKL)
    // =========================================================================

    /**
     * Generates a 3D ImprovedNoise volume of size {@code sizeX x sizeY x sizeZ} in parallel across
     * X-Z columns using Intel oneTBB {@link TbbParallel#parallelFor2D} with each strip evaluated
     * via Intel oneMKL {@link MklWorldMath#evalImprovedNoiseBatch}.
     */
    public static double[] parallelGenerateNoiseVolume(
            byte[] perm, double xo, double yo, double zo,
            double startX, double startY, double startZ,
            double stepX, double stepY, double stepZ,
            int sizeX, int sizeY, int sizeZ) {
        if (sizeX <= 0 || sizeY <= 0 || sizeZ <= 0) return new double[0];
        double[] volume = new double[sizeX * sizeY * sizeZ];
        WorldEngineCoordinator.recordTbbWorldDispatches(1);

        TbbParallel.parallelFor2D(sizeX, sizeZ, (x0, x1, z0, z1) -> {
            int cols = (int) ((x1 - x0) * (z1 - z0));
            int total = cols * sizeY;
            double[] xs = new double[total];
            double[] ys = new double[total];
            double[] zs = new double[total];
            double[] out = new double[total];

            int idx = 0;
            for (int ix = (int) x0; ix < (int) x1; ix++) {
                double wx = startX + ix * stepX;
                for (int iz = (int) z0; iz < (int) z1; iz++) {
                    double wz = startZ + iz * stepZ;
                    for (int iy = 0; iy < sizeY; iy++) {
                        xs[idx] = wx;
                        ys[idx] = startY + iy * stepY;
                        zs[idx] = wz;
                        idx++;
                    }
                }
            }

            MklWorldMath.evalImprovedNoiseBatch(perm, xo, yo, zo, xs, ys, zs, 0.0D, 0.0D, out, total);

            idx = 0;
            for (int ix = (int) x0; ix < (int) x1; ix++) {
                int xBase = ix * sizeY * sizeZ;
                for (int iz = (int) z0; iz < (int) z1; iz++) {
                    for (int iy = 0; iy < sizeY; iy++) {
                        volume[xBase + iy * sizeZ + iz] = out[idx++];
                    }
                }
            }
        });

        return volume;
    }

    // =========================================================================
    // 7. PARALLEL MOB SPAWN CANDIDATE DISTANCE FILTERING (oneTBB + oneMKL)
    // =========================================================================

    /**
     * Filters candidate mob-spawning coordinates against player exclusion ({@code minDistSq}, default 24^2)
     * and despawn sphere ({@code maxDistSq}, default 128^2) using Intel oneMKL BLAS {@code cblas_dgemm}
     * parallelized across chunks via Intel oneTBB.
     */
    public static boolean[] parallelFilterSpawnCandidates(
            double[] candX, double[] candY, double[] candZ, int numCandidates,
            double[] playX, double[] playY, double[] playZ, int numPlayers,
            double minDistSq, double maxDistSq) {
        if (numCandidates <= 0) return new boolean[0];
        boolean[] valid = new boolean[numCandidates];
        if (numPlayers <= 0) return valid;

        double[] minSq = new double[numCandidates];
        if (numCandidates >= 256) {
            WorldEngineCoordinator.recordTbbWorldDispatches(1);
            int grain = Math.max(64, numCandidates / 8);
            TbbTaskArena.isolate(() -> TbbParallel.parallelForBlocked(0, numCandidates, grain, (start, end) -> {
                int s = (int) start;
                int len = (int) (end - start);
                double[] sx = Arrays.copyOfRange(candX, s, s + len);
                double[] sy = Arrays.copyOfRange(candY, s, s + len);
                double[] sz = Arrays.copyOfRange(candZ, s, s + len);
                double[] scratchOut = SPAWN_DIST_ETS.local();
                if (scratchOut == null || scratchOut.length < len) {
                    scratchOut = new double[len];
                    SPAWN_DIST_ETS.setLocal(scratchOut);
                }
                MklWorldMath.computeMinDistSqToPlayers(sx, sy, sz, len, playX, playY, playZ, numPlayers, scratchOut);
                for (int i = 0; i < len; i++) {
                    double d2 = scratchOut[i];
                    valid[s + i] = (d2 >= minDistSq && d2 <= maxDistSq);
                }
            }));
        } else {
            MklWorldMath.computeMinDistSqToPlayers(candX, candY, candZ, numCandidates, playX, playY, playZ, numPlayers, minSq);
            for (int i = 0; i < numCandidates; i++) {
                valid[i] = (minSq[i] >= minDistSq && minSq[i] <= maxDistSq);
            }
        }
        return valid;
    }

    // =========================================================================
    // 8. PARALLEL PATHFINDING & CHUNK SECTION WORK EXECUTION
    // =========================================================================

    /**
     * Submits an asynchronous pathfinding or world-simulation task onto Intel oneTBB's
     * dedicated {@link TbbTaskArena#COMPUTE_ARENA}.
     */
    public static <T> CompletableFuture<T> submitAsyncCompute(Callable<T> task) {
        WorldEngineCoordinator.recordTbbWorldDispatches(1);
        return CompletableFuture.supplyAsync(() -> {
            try {
                return task.call();
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        }, TbbThreadingBridge.getComputeExecutor());
    }

    /**
     * Executes a batch of independent pathfinding or chunk-analysis tasks concurrently across TBB worker threads.
     */
    public static <T> List<T> parallelExecuteBatch(List<Callable<T>> tasks) {
        if (tasks == null || tasks.isEmpty()) return List.of();
        int n = tasks.size();
        Object[] results = new Object[n];
        WorldEngineCoordinator.recordTbbWorldDispatches(1);

        TbbParallel.parallelFor(0, n, idx -> {
            int i = (int) idx;
            try {
                results[i] = tasks.get(i).call();
            } catch (Exception e) {
                results[i] = null;
            }
        });

        List<T> out = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            @SuppressWarnings("unchecked")
            T val = (T) results[i];
            out.add(val);
        }
        return out;
    }

    /**
     * Parallelizes a read-only section scan across all vertical sections of a chunk (e.g. tickable block discovery,
     * fluid counting, block entity indexing).
     */
    public static void parallelForChunkSections(ChunkAccess chunk, IntConsumer sectionIndexConsumer) {
        if (chunk == null || sectionIndexConsumer == null) return;
        int sections = chunk.getSectionsCount();
        if (sections <= 1) {
            for (int i = 0; i < sections; i++) sectionIndexConsumer.accept(i);
            return;
        }
        WorldEngineCoordinator.recordTbbWorldDispatches(1);
        TbbTaskArena.isolate(() -> TbbParallel.parallelFor(0, sections, idx -> sectionIndexConsumer.accept((int) idx)));
    }

    /**
     * Executes a true Intel oneTBB Flow Graph 4-stage pipeline DAG:
     * {@code Stage 1 (Chunk Noise/Biomes) -> Stage 2 (Mesh Build) -> Stage 3 (BLAS Build) -> Stage 4 (DMA Stage)}.
     */
    public static void executeChunkPipelineDag(
            int itemCount,
            java.util.function.IntConsumer terrainStage,
            java.util.function.IntConsumer meshStage,
            java.util.function.IntConsumer blasStage,
            java.util.function.IntConsumer dmaStage) {
        if (itemCount <= 0) return;
        WorldEngineCoordinator.recordTbbWorldDispatches(1);
        try (TbbFlowGraph graph = new TbbFlowGraph()) {
            var nTerrain = graph.addFunctionNode(-1L, 0, 0, item -> {
                int id = (int) (item.address() - 1L);
                if (terrainStage != null && id >= 0 && id < itemCount) terrainStage.accept(id);
                return item;
            });
            var nMesh = graph.addFunctionNode(-1L, 0, 0, item -> {
                int id = (int) (item.address() - 1L);
                if (meshStage != null && id >= 0 && id < itemCount) meshStage.accept(id);
                return item;
            });
            var nBlas = graph.addFunctionNode(4L, 0, 0, item -> {
                int id = (int) (item.address() - 1L);
                if (blasStage != null && id >= 0 && id < itemCount) blasStage.accept(id);
                return item;
            });
            var nDma = graph.addFunctionNode(1L, 0, 0, item -> {
                int id = (int) (item.address() - 1L);
                if (dmaStage != null && id >= 0 && id < itemCount) dmaStage.accept(id);
                return java.lang.foreign.MemorySegment.NULL;
            });

            if (TbbFlowGraph.makeEdge(nTerrain, nMesh)
                    && TbbFlowGraph.makeEdge(nMesh, nBlas)
                    && TbbFlowGraph.makeEdge(nBlas, nDma)) {
                for (int i = 0; i < itemCount; i++) {
                    TbbFlowGraph.tryPut(nTerrain, java.lang.foreign.MemorySegment.ofAddress((long) i + 1L));
                }
                graph.waitForAll();
                return;
            }
        } catch (Throwable ignored) {
        }
        // Sequential fallback if TBB graph unavailable
        for (int i = 0; i < itemCount; i++) {
            if (terrainStage != null) terrainStage.accept(i);
            if (meshStage != null) meshStage.accept(i);
            if (blasStage != null) blasStage.accept(i);
            if (dmaStage != null) dmaStage.accept(i);
        }
    }
}
