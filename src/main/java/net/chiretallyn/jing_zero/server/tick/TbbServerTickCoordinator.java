package net.chiretallyn.jing_zero.server.tick;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.chiretallyn.jing_zero.threading.TbbThreadingBridge;
import net.chiretallyn.jing_zero.world.WorldEngineCoordinator;
import net.chiretallyn.jing_zero.world.spatial.WorldSpatialManager;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ChunkHolder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.entity.EntityTickList;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/**
 * 3-Layer Hybrid Intel oneTBB Multithreaded Server Tick Coordinator.
 * <p>
 * Binds directly to {@link TbbThreadingBridge} (default oneTBB work-stealing arena topology,
 * zero extra thread pools and zero dedicated glue thread):
 * <ol>
 *   <li><b>Layer 1 — Dimension-Level Parallel Pre-Tick DAG:</b> Runs cross-dimension Embree 4
 *       spatial BVH syncs and entity/player read-only preparation concurrently across all active
 *       {@link ServerLevel}s using {@link TbbServerTickDag}.</li>
 *   <li><b>Layer 2 — 4-Color Spatial Checkerboard Partitioning:</b> Groups ticking chunks into
 *       disjoint {@code 2x2} chunk regions partitioned into 4 non-adjacent colors
 *       ({@code color = ((cx >> 1) & 1) | (((cz >> 1) & 1) << 1)}), guaranteeing at least a 2-chunk
 *       (32-block) halo between every pair of concurrently executing regions.</li>
 *   <li><b>Layer 3 — Deterministic Commit Barrier:</b> Drains all cross-region/cross-dimension
 *       writes queued in {@link DeferredServerMutationQueue} strictly on the Server Thread
 *       (zero {@code ConcurrentModificationException}, zero item dupes, zero redstone races).</li>
 * </ol>
 */
public final class TbbServerTickCoordinator {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-TbbServerTick");
    private static final TbbServerTickCoordinator INSTANCE = new TbbServerTickCoordinator();

    private final DeferredServerMutationQueue mutationQueue = new DeferredServerMutationQueue();
    private final AtomicBoolean initialized = new AtomicBoolean(false);
    // Tracks which ServerLevels already had their Embree spatial BVH synced in Phase 1 of the current tick
    private final Map<ServerLevel, Long> levelSyncedTick = Collections.synchronizedMap(new IdentityHashMap<>());
    // Thread-local batch collected by ServerChunkCache.tickChunks before 4-color flush
    private final ThreadLocal<PendingChunkBatch> pendingChunkBatch = ThreadLocal.withInitial(PendingChunkBatch::new);
    // Reusable scratch lists on Server Thread to eliminate per-tick ArrayList churn in beginServerTick
    private final ThreadLocal<ArrayList<ServerLevel>> reusableLevelsScratch =
            ThreadLocal.withInitial(() -> new ArrayList<>(4));
    private final ThreadLocal<ArrayList<Entity>> reusableSingleLevelEntities =
            ThreadLocal.withInitial(() -> new ArrayList<>(256));
    // Live atomic telemetry
    private final AtomicLong tickCounter = new AtomicLong(0L);
    private final AtomicLong totalDagNodesExecuted = new AtomicLong(0L);
    private final AtomicLong total4ColorRegionsProcessed = new AtomicLong(0L);
    private final AtomicLong totalPreScannedChunks = new AtomicLong(0L);
    private final AtomicLong totalParallelEntitiesTicked = new AtomicLong(0L);
    private final AtomicLong totalParallelChunksTicked = new AtomicLong(0L);
    private volatile boolean enabled = true;
    private volatile long lastPreTickNanos = 0L;
    private volatile long last4ColorNanos = 0L;
    private volatile long lastEntityTickNanos = 0L;
    private volatile int lastActiveRegions = 0;

    private TbbServerTickCoordinator() {
    }

    public static TbbServerTickCoordinator getInstance() {
        return INSTANCE;
    }

    /**
     * Computes the 4-color spatial checkerboard index {@code [0..3]} for a chunk coordinate.
     * Any two distinct {@code 2x2} chunk regions sharing the same color are separated by at
     * least 2 full chunks (32 blocks), preventing adjacent-chunk write conflicts.
     */
    public static int computeRegionColor(int chunkX, int chunkZ) {
        int rx = chunkX >> 1;
        int rz = chunkZ >> 1;
        return (rx & 1) | ((rz & 1) << 1);
    }

    public static long packRegionKey(int regionX, int regionZ) {
        return (((long) regionX) << 32) | (regionZ & 0xFFFF_FFFFL);
    }

    /**
     * Initializes the server tick coordinator and links it to {@link TbbThreadingBridge}.
     */
    public void init() {
        if (!initialized.compareAndSet(false, true)) {
            return;
        }
        try {
            if (!TbbThreadingBridge.isInitialized()) {
                TbbThreadingBridge.init();
            }
            LOGGER.info("[TbbServerTickCoordinator] Armed on default oneTBB arena (ComputeConcurrency={}, 4-Color Spatial Checkerboard + Lock-Free DAG + Deferred Commit).",
                    net.chiretallyn.jing_zero.threading.TbbTaskArena.COMPUTE_ARENA.getMaxConcurrency());
        } catch (Throwable t) {
            LOGGER.warn("[TbbServerTickCoordinator] Init fallback (TBB unavailable): {}", t.getMessage());
        }
    }

    public boolean isEnabled() {
        return enabled && TbbThreadingBridge.isInitialized();
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public DeferredServerMutationQueue getMutationQueue() {
        return mutationQueue;
    }

    /**
     * Phase 1 (called at {@code MinecraftServer.tickChildren} HEAD):
     * Builds and executes a lock-free {@link TbbServerTickDag} across all active dimensions
     * to parallelize Embree 4 entity BVH syncs and read-only pre-tick preparation.
     */
    public void beginServerTick(MinecraftServer server) {
        if (server == null || !enabled) {
            return;
        }
        if (!initialized.get()) {
            init();
        }
        if (!TbbThreadingBridge.isInitialized()) {
            return;
        }

        long tickId = tickCounter.incrementAndGet();
        AdaptiveTickPriorityGovernor.getInstance().onServerTickBegin();
        long t0 = System.nanoTime();

        ArrayList<ServerLevel> activeLevels = reusableLevelsScratch.get();
        activeLevels.clear();
        for (ServerLevel level : server.getAllLevels()) {
            if (level != null) {
                activeLevels.add(level);
            }
        }
        if (activeLevels.isEmpty()) {
            return;
        }

        // Fast-path single active dimension: sync Embree directly inline without DAG / CountDownLatch overhead!
        if (activeLevels.size() == 1) {
            ServerLevel onlyLevel = activeLevels.get(0);
            ArrayList<Entity> entitySnapshot = reusableSingleLevelEntities.get();
            entitySnapshot.clear();
            try {
                for (Entity e : onlyLevel.getAllEntities()) {
                    if (e != null && !e.isRemoved()) {
                        entitySnapshot.add(e);
                    }
                }
            } catch (Throwable ignored) {
            }
            WorldSpatialManager spatialMgr = WorldSpatialManager.getOrCreate(onlyLevel);
            if (spatialMgr != null && !entitySnapshot.isEmpty()) {
                spatialMgr.syncEntities(entitySnapshot);
            }
            entitySnapshot.clear();
            levelSyncedTick.put(onlyLevel, tickId);
            WorldEngineCoordinator.recordTbbWorldDispatches(1);
            totalDagNodesExecuted.incrementAndGet();
            lastPreTickNanos = System.nanoTime() - t0;
            return;
        }

        // Multi-dimension parallel Embree sync DAG (shallow entity snapshots on Server Thread before fan-out)
        TbbServerTickDag dag = new TbbServerTickDag();
        List<TbbServerTickDag.Node> dimNodes = new ArrayList<>(activeLevels.size());

        for (ServerLevel level : activeLevels) {
            final ArrayList<Entity> entitySnapshot = new ArrayList<>(128);
            try {
                for (Entity e : level.getAllEntities()) {
                    if (e != null && !e.isRemoved()) {
                        entitySnapshot.add(e);
                    }
                }
            } catch (Throwable ignored) {
            }

            final String dimName = level.dimension().location().toString();
            final WorldSpatialManager spatialMgr = WorldSpatialManager.getOrCreate(level);

            TbbServerTickDag.Node syncNode = dag.addNode("embree-sync:" + dimName, () -> {
                if (spatialMgr != null && !entitySnapshot.isEmpty()) {
                    spatialMgr.syncEntities(entitySnapshot);
                }
                levelSyncedTick.put(level, tickId);
            });
            dimNodes.add(syncNode);
        }

        TbbServerTickDag.Node barrierNode = dag.addNode("phase1-barrier", () ->
                WorldEngineCoordinator.recordTbbWorldDispatches(dimNodes.size()));
        for (TbbServerTickDag.Node dn : dimNodes) {
            dag.addDependency(dn, barrierNode);
        }

        int executed = dag.executeAndAwait();
        totalDagNodesExecuted.addAndGet(executed);
        lastPreTickNanos = System.nanoTime() - t0;
    }

    /**
     * Returns {@code true} if {@code level} was already spatially synced during Phase 1 of the
     * current server tick, allowing {@link net.chiretallyn.jing_zero.forge.mixin.ServerLevelWorldMixin}
     * to skip redundant serial {@code WorldSpatialManager.syncEntities} work.
     */
    public boolean wasLevelSyncedThisTick(ServerLevel level) {
        if (level == null || !enabled) {
            return false;
        }
        Long synced = levelSyncedTick.get(level);
        long current = tickCounter.get();
        return synced != null && current > 0L && synced == current;
    }

    /**
     * Phase 2 (legacy/pre-scan telemetry helper):
     * Partitions loaded ticking chunks into 4 non-adjacent spatial checkerboard colors of
     * {@code 2x2} chunk regions and runs parallel read-only pre-tick sweeps across oneTBB workers.
     */
    private static boolean pumpServerQueues(ServerLevel level) {
        if (level == null) return false;
        boolean pumped = false;
        // CRITICAL: Pump ONLY ChunkSource.mainThreadProcessor (for synchronous edge-chunk loads).
        // NEVER call MinecraftServer.pollTask() re-entrantly mid-tick while TBB workers are concurrently
        // ticking entities & chunks (prevents re-entrant world save/unload/packet mutations & deadlocks).
        try {
            if (level.getChunkSource() != null && level.getChunkSource().pollTask()) {
                pumped = true;
            }
        } catch (Throwable ignored) {
        }
        try {
            MinecraftServer srv = level.getServer();
            if (srv != null) {
                for (ServerLevel other : srv.getAllLevels()) {
                    if (other != null && other != level && other.getChunkSource() != null) {
                        if (other.getChunkSource().pollTask()) {
                            pumped = true;
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return pumped;
    }

    /**
     * Enqueues a chunk from {@code ServerChunkCache.tickChunks} for 4-color parallel {@code level.tickChunk} dispatch.
     */
    public void recordChunkFor4ColorTick(ServerLevel level, LevelChunk chunk, int randomTickSpeed) {
        if (chunk == null) return;
        if (level == null || !isEnabled()) {
            if (level != null) {
                level.tickChunk(chunk, randomTickSpeed);
            }
            return;
        }
        PendingChunkBatch batch = pendingChunkBatch.get();
        batch.level = level;
        batch.randomTickSpeed = randomTickSpeed;
        batch.chunks.add(chunk);
    }

    /**
     * Global Root Entity Tick Parallelizer (replaces serial {@link EntityTickList#forEach(Consumer)} in {@code ServerLevel.tick}).
     * <p>
     * Separates {@link Player} instances (ticked safely on the Server Thread for menu/network coherence)
     * from non-player entities, partitions all non-player entities into the 4-color spatial checkerboard
     * of disjoint {@code 2x2} chunk regions, and executes {@code entityTicker.accept(entity)} concurrently across
     * the default oneTBB work-stealing arena inside region-owned {@link DeferredServerMutationQueue} scopes.
     */
    public void parallelTickEntities(ServerLevel level, EntityTickList entityList, Consumer<Entity> entityTicker) {
        if (entityList == null || entityTicker == null) {
            return;
        }
        if (level == null || !isEnabled()) {
            entityList.forEach(entityTicker);
            return;
        }

        long t0 = System.nanoTime();
        var prof = net.chiretallyn.jing_zero.profiler.JzProfilerManager.getInstance();
        long profT = prof.begin(net.chiretallyn.jing_zero.profiler.ProfilerDomain.JZ_TBB_TICK, "TBB::ParallelEntities");
        prof.beginSite("TBB::ParallelEntities");
        try {
            parallelTickEntitiesInternal(level, entityList, entityTicker, t0);
        } finally {
            prof.endSite();
            prof.end(net.chiretallyn.jing_zero.profiler.ProfilerDomain.JZ_TBB_TICK, profT, "TBB::ParallelEntities");
        }
    }

    private void parallelTickEntitiesInternal(ServerLevel level, EntityTickList entityList, Consumer<Entity> entityTicker, long t0) {
        ArrayList<Entity> players = new ArrayList<>(8);
        @SuppressWarnings("unchecked")
        Long2ObjectOpenHashMap<EntityRegionBucket>[] colorMaps = new Long2ObjectOpenHashMap[4];
        for (int c = 0; c < 4; c++) {
            colorMaps[c] = new Long2ObjectOpenHashMap<>(32);
        }

        final int[] nonPlayerTotal = {0};
        entityList.forEach(entity -> {
            if (entity == null) return;
            if (entity instanceof Player) {
                players.add(entity);
                return;
            }
            BlockPos bp = entity.blockPosition();
            int cx = bp.getX() >> 4;
            int cz = bp.getZ() >> 4;
            int rx = cx >> 1;
            int rz = cz >> 1;
            int color = (rx & 1) | ((rz & 1) << 1);
            long rKey = packRegionKey(rx, rz);
            EntityRegionBucket bucket = colorMaps[color].get(rKey);
            if (bucket == null) {
                bucket = new EntityRegionBucket(rx, rz);
                colorMaps[color].put(rKey, bucket);
            }
            bucket.entities.add(entity);
            nonPlayerTotal[0]++;
        });

        // Low entity count fast-path: run inline on Server Thread with zero dispatch overhead
        if (nonPlayerTotal[0] < 16) {
            for (int c = 0; c < 4; c++) {
                if (colorMaps[c].isEmpty()) continue;
                for (EntityRegionBucket bucket : colorMaps[c].values()) {
                    for (int i = 0; i < bucket.entities.size(); i++) {
                        entityTicker.accept(bucket.entities.get(i));
                    }
                }
            }
        } else {
            final String dimId = level.dimension().location().toString();
            final java.util.function.BooleanSupplier pump = () -> pumpServerQueues(level);
            for (int c = 0; c < 4; c++) {
                if (colorMaps[c].isEmpty()) continue;
                final int activeColor = c;
                List<EntityRegionBucket> regions = new ArrayList<>(colorMaps[c].values());

                TbbServerTickDag.parallelForEachCooperative(regions, 1, region -> {
                    boolean prioBoosted = AdaptiveTickPriorityGovernor.getInstance().enterParallelTickWorker();
                    DeferredServerMutationQueue.WorkerScope scope =
                            mutationQueue.enterRegionScope(dimId, activeColor, region.rx, region.rz);
                    try {
                        ArrayList<Entity> ents = region.entities;
                        for (int i = 0; i < ents.size(); i++) {
                            Entity e = ents.get(i);
                            if (e != null && !e.isRemoved()) {
                                try {
                                    entityTicker.accept(e);
                                } catch (Throwable entityErr) {
                                    LOGGER.debug("[TbbServerTickCoordinator] Isolated entity tick error for {}: {}",
                                            e.getType().toShortString(), entityErr.getMessage());
                                }
                            }
                        }
                    } finally {
                        mutationQueue.exitRegionScope(scope);
                        AdaptiveTickPriorityGovernor.getInstance().exitParallelTickWorker(prioBoosted);
                    }
                }, pump);
            }
            totalParallelEntitiesTicked.addAndGet(nonPlayerTotal[0]);
            WorldEngineCoordinator.recordTbbWorldDispatches(4);
        }

        // Phase 3A: Commit all cross-region entity/section/spawn writes BEFORE ticking players
        // so players always observe fresh, zero-lag world state within the same tick!
        mutationQueue.drainOnServerThread();

        // Tick players deterministically on Server Thread
        for (int i = 0; i < players.size(); i++) {
            entityTicker.accept(players.get(i));
        }

        // Phase 3B: Commit any deferred mutations triggered by player actions during this tick
        mutationQueue.drainOnServerThread();
        lastEntityTickNanos = System.nanoTime() - t0;
    }

    /**
     * Executes all queued {@link ServerLevel#tickChunk(LevelChunk, int)} calls across the 4-color
     * spatial checkerboard in oneTBB, followed by deterministic deferred mutation drain.
     */
    public int flushChunkTicks4Color(ServerLevel expectedLevel) {
        PendingChunkBatch batch = pendingChunkBatch.get();
        if (batch.chunks.isEmpty()) {
            batch.level = null;
            return 0;
        }
        ServerLevel level = (batch.level != null) ? batch.level : expectedLevel;
        int randomTickSpeed = batch.randomTickSpeed;
        ArrayList<LevelChunk> allChunks = new ArrayList<>(batch.chunks);
        batch.chunks.clear();
        batch.level = null;

        if (level == null) {
            return 0;
        }

        int totalChunks = allChunks.size();
        if (!isEnabled() || totalChunks < 8) {
            for (int i = 0; i < totalChunks; i++) {
                level.tickChunk(allChunks.get(i), randomTickSpeed);
            }
            return totalChunks;
        }

        long t0 = System.nanoTime();
        @SuppressWarnings("unchecked")
        Long2ObjectOpenHashMap<RegionBucket>[] colorMaps = new Long2ObjectOpenHashMap[4];
        for (int c = 0; c < 4; c++) {
            colorMaps[c] = new Long2ObjectOpenHashMap<>(32);
        }

        for (int i = 0; i < totalChunks; i++) {
            LevelChunk chunk = allChunks.get(i);
            ChunkPos pos = chunk.getPos();
            int rx = pos.x >> 1;
            int rz = pos.z >> 1;
            int color = (rx & 1) | ((rz & 1) << 1);
            long rKey = packRegionKey(rx, rz);

            RegionBucket bucket = colorMaps[color].get(rKey);
            if (bucket == null) {
                bucket = new RegionBucket(rx, rz);
                colorMaps[color].put(rKey, bucket);
            }
            bucket.chunks.add(chunk);
        }

        final String dimId = level.dimension().location().toString();
        final java.util.function.BooleanSupplier pump = () -> pumpServerQueues(level);
        int totalRegions = 0;

        var prof = net.chiretallyn.jing_zero.profiler.JzProfilerManager.getInstance();
        long profT = prof.begin(net.chiretallyn.jing_zero.profiler.ProfilerDomain.JZ_TBB_TICK, "TBB::4ColorChunkTicks");
        prof.beginSite("TBB::4ColorChunkTicks");
        try {
        for (int c = 0; c < 4; c++) {
            if (colorMaps[c].isEmpty()) continue;
            final int activeColor = c;
            List<RegionBucket> regions = new ArrayList<>(colorMaps[c].values());
            totalRegions += regions.size();

            TbbServerTickDag.parallelForEachCooperative(regions, 1, region -> {
                boolean prioBoosted = AdaptiveTickPriorityGovernor.getInstance().enterParallelTickWorker();
                DeferredServerMutationQueue.WorkerScope scope =
                        mutationQueue.enterRegionScope(dimId, activeColor, region.rx, region.rz);
                try {
                    ArrayList<LevelChunk> rChunks = region.chunks;
                    for (int i = 0; i < rChunks.size(); i++) {
                        try {
                            level.tickChunk(rChunks.get(i), randomTickSpeed);
                        } catch (Throwable chunkErr) {
                            LOGGER.debug("[TbbServerTickCoordinator] Isolated chunk tick error at {}: {}",
                                    rChunks.get(i).getPos(), chunkErr.getMessage());
                        }
                    }
                } finally {
                    mutationQueue.exitRegionScope(scope);
                    AdaptiveTickPriorityGovernor.getInstance().exitParallelTickWorker(prioBoosted);
                }
            }, pump);
        }
        } finally {
            prof.endSite();
            prof.end(net.chiretallyn.jing_zero.profiler.ProfilerDomain.JZ_TBB_TICK, profT, "TBB::4ColorChunkTicks");
        }

        mutationQueue.drainOnServerThread();
        total4ColorRegionsProcessed.addAndGet(totalRegions);
        totalParallelChunksTicked.addAndGet(totalChunks);
        lastActiveRegions = totalRegions;
        last4ColorNanos = System.nanoTime() - t0;
        WorldEngineCoordinator.recordTbbWorldDispatches(4);
        return totalChunks;
    }

    public int preTickChunks4Color(ServerLevel level, Iterable<ChunkHolder> holders) {
        if (level == null || holders == null || !isEnabled()) {
            return 0;
        }
        long t0 = System.nanoTime();

        @SuppressWarnings("unchecked")
        Long2ObjectOpenHashMap<RegionBucket>[] colorMaps = new Long2ObjectOpenHashMap[4];
        for (int c = 0; c < 4; c++) {
            colorMaps[c] = new Long2ObjectOpenHashMap<>(32);
        }

        int chunkTotal = 0;
        for (ChunkHolder holder : holders) {
            if (holder == null) continue;
            LevelChunk chunk = holder.getTickingChunk();
            if (chunk == null) continue;

            ChunkPos pos = chunk.getPos();
            int rx = pos.x >> 1;
            int rz = pos.z >> 1;
            int color = (rx & 1) | ((rz & 1) << 1);
            long rKey = packRegionKey(rx, rz);

            RegionBucket bucket = colorMaps[color].get(rKey);
            if (bucket == null) {
                bucket = new RegionBucket(rx, rz);
                colorMaps[color].put(rKey, bucket);
            }
            bucket.chunks.add(chunk);
            chunkTotal++;
        }

        if (chunkTotal < 8) {
            return 0;
        }

        final String dimId = level.dimension().location().toString();
        final AtomicInteger activeSectionsCounter = new AtomicInteger(0);
        int totalRegions = 0;

        // Execute colors 0 -> 1 -> 2 -> 3 sequentially; within each color, all 2x2 regions are
        // guaranteed disjoint (>= 2-chunk halo) and execute concurrently on TBB workers.
        for (int c = 0; c < 4; c++) {
            if (colorMaps[c].isEmpty()) continue;
            final int activeColor = c;
            List<RegionBucket> regions = new ArrayList<>(colorMaps[c].values());
            totalRegions += regions.size();

            TbbServerTickDag.parallelForEach(regions, 2, region -> {
                DeferredServerMutationQueue.WorkerScope scope =
                        mutationQueue.enterRegionScope(dimId, activeColor, region.rx, region.rz);
                try {
                    int localActive = 0;
                    List<LevelChunk> rChunks = region.chunks;
                    for (int i = 0; i < rChunks.size(); i++) {
                        LevelChunk chunk = rChunks.get(i);
                        LevelChunkSection[] sections = chunk.getSections();
                        for (int s = 0; s < sections.length; s++) {
                            LevelChunkSection sec = sections[s];
                            if (sec != null && !sec.hasOnlyAir() && sec.isRandomlyTicking()) {
                                localActive++;
                            }
                        }
                    }
                    if (localActive > 0) {
                        activeSectionsCounter.addAndGet(localActive);
                    }
                } finally {
                    mutationQueue.exitRegionScope(scope);
                }
            });
        }

        total4ColorRegionsProcessed.addAndGet(totalRegions);
        totalPreScannedChunks.addAndGet(chunkTotal);
        lastActiveRegions = totalRegions;
        last4ColorNanos = System.nanoTime() - t0;
        WorldEngineCoordinator.recordTbbWorldDispatches(4);

        return activeSectionsCounter.get();
    }

    /**
     * Phase 3 (called at {@code ServerLevel.tick} TAIL and {@code MinecraftServer.tickChildren} TAIL):
     * Deterministically drains all deferred cross-region mutations on the main Server Thread.
     */
    public int commitDeferredMutationsOnServerThread() {
        var prof = net.chiretallyn.jing_zero.profiler.JzProfilerManager.getInstance();
        long t0 = prof.begin(net.chiretallyn.jing_zero.profiler.ProfilerDomain.JZ_TBB_TICK, "TBB::DrainDeferredMutations");
        try {
            return mutationQueue.drainOnServerThread();
        } finally {
            prof.end(net.chiretallyn.jing_zero.profiler.ProfilerDomain.JZ_TBB_TICK, t0, "TBB::DrainDeferredMutations");
        }
    }

    /**
     * Completes a full server tick cycle: drains any remaining deferred mutations and emits
     * periodic telemetry without blocking the server thread.
     */
    public void endServerTick(MinecraftServer server) {
        if (!enabled) {
            return;
        }
        int drained = mutationQueue.drainOnServerThread();
        AdaptiveTickPriorityGovernor.getInstance().onServerTickEnd();
        long tick = tickCounter.get();
        if (tick > 0L && (tick % 1200L) == 0L) {
            LOGGER.info("[TbbServerTickCoordinator] Tick #{} | PreTickDAG={} us | 4-ColorRegions={} ({} us) | EntityTick={} us (entities={}, chunks={}) | DeferredDrained={} (total={}) | TotalDagNodes={}",
                    tick,
                    lastPreTickNanos / 1000L,
                    lastActiveRegions,
                    last4ColorNanos / 1000L,
                    lastEntityTickNanos / 1000L,
                    totalParallelEntitiesTicked.get(),
                    totalParallelChunksTicked.get(),
                    drained,
                    mutationQueue.getTotalDrained(),
                    totalDagNodesExecuted.get());
        }
    }

    public void onLevelClosed(ServerLevel level) {
        if (level != null) {
            levelSyncedTick.remove(level);
        }
    }

    public long getTickCount() {
        return tickCounter.get();
    }

    public long getTotalDagNodesExecuted() {
        return totalDagNodesExecuted.get();
    }

    public long getTotal4ColorRegionsProcessed() {
        return total4ColorRegionsProcessed.get();
    }

    public long getLastPreTickNanos() {
        return lastPreTickNanos;
    }

    public long getLast4ColorNanos() {
        return last4ColorNanos;
    }

    private static final class RegionBucket {
        final int rx;
        final int rz;
        final ArrayList<LevelChunk> chunks = new ArrayList<>(4);

        RegionBucket(int rx, int rz) {
            this.rx = rx;
            this.rz = rz;
        }
    }

    private static final class EntityRegionBucket {
        final int rx;
        final int rz;
        final ArrayList<Entity> entities = new ArrayList<>(8);

        EntityRegionBucket(int rx, int rz) {
            this.rx = rx;
            this.rz = rz;
        }
    }

    private static final class PendingChunkBatch {
        final ArrayList<LevelChunk> chunks = new ArrayList<>(128);
        ServerLevel level;
        int randomTickSpeed;
    }
}
