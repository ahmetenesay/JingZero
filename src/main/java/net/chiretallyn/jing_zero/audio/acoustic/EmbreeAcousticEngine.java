package net.chiretallyn.jing_zero.audio.acoustic;

import net.chiretallyn.jing_zero.audio.JZAudioConfig;
import net.chiretallyn.jing_zero.audio.acoustic.EmbreeAcousticRayTracer.AcousticScene;
import net.chiretallyn.jing_zero.audio.acoustic.EmbreeAcousticRayTracer.EnvironmentMetrics;
import net.chiretallyn.jing_zero.audio.acoustic.EmbreeAcousticRayTracer.OcclusionMetrics;
import net.chiretallyn.jing_zero.world.spatial.EmbreeWorldAccelerator;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkStatus;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import javax.annotation.Nullable;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Stateful CPU Acoustic Ray Tracing Engine powered by Intel Embree 4.
 * <p>
 * Runs 100% on CPU (never GPU):
 * <ul>
 *   <li>Caches surface-culled acoustic geometry + {@link AcousticCategory} per {@link LevelChunkSection}.</li>
 *   <li>Invalidates sections immediately on {@code setBlock} mutations via {@code LevelBlockChangeMixin}.</li>
 *   <li>Assembles a sliding listener-anchored {@link AcousticScene} and solves multi-bounce room impulse
 *       field asynchronously on a lightweight daemon worker thread ({@code JingZero-EmbreeART-Worker})
 *       using zero Minecraft {@code Level} access off-thread; Embree 4 natively manages its own internal
 *       TBB BVH build concurrency inside {@code embree4.dll}.</li>
 *   <li>Provides thread-safe ref-counted direct-path occlusion &amp; chord-thickness LPF lookup for all active voices.</li>
 * </ul>
 */
public final class EmbreeAcousticEngine {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-EmbreeART");
    private static final EmbreeAcousticEngine INSTANCE = new EmbreeAcousticEngine();
    private static final ExecutorService ART_WORKER =
            net.chiretallyn.jing_zero.threading.TbbThreadingBridge.getAudioExecutor();
    private static final int MAX_CACHED_SECTIONS = 2048;
    private static final long MIN_TRACE_INTERVAL_NS = 55_000_000L; // ~18 Hz environment RT refresh
    private final ConcurrentHashMap<Long, SectionAcousticData> sectionCache = new ConcurrentHashMap<>(128);
    private final AtomicBoolean workerRunning = new AtomicBoolean(false);
    private final AtomicBoolean pendingRetrace = new AtomicBoolean(false);
    private final AtomicLong totalOcclusionQueries = new AtomicLong(0L);
    private final AtomicLong totalEnvSolves = new AtomicLong(0L);
    private WeakReference<Level> activeLevelRef = new WeakReference<>(null);
    private volatile SceneHolder activeSceneHolder = null;
    private volatile boolean sceneDirty = true;
    private int lastAnchorSecX = Integer.MIN_VALUE;
    private int lastAnchorSecY = Integer.MIN_VALUE;
    private int lastAnchorSecZ = Integer.MIN_VALUE;
    private volatile double listenerX = 0.0;
    private volatile double listenerY = 64.0;
    private volatile double listenerZ = 0.0;
    private volatile AcousticCategory listenerFluid = AcousticCategory.AIR;
    private volatile long lastTraceSubmitNs = 0L;
    private volatile EnvironmentMetrics currentMetrics = EnvironmentMetrics.OPEN_AIR;

    private EmbreeAcousticEngine() {
    }

    public static EmbreeAcousticEngine getInstance() {
        return INSTANCE;
    }

    @Nullable
    private static AcousticScene buildUnifiedWindowScene(
            int anchorSX, int anchorSY, int anchorSZ,
            List<SectionAcousticData> sections) {
        int totalBoxes = 0;
        for (SectionAcousticData sec : sections) {
            totalBoxes += sec.boxCount;
        }
        if (totalBoxes == 0) {
            return null;
        }

        double anchorX = SectionPos.sectionToBlockCoord(anchorSX);
        double anchorY = SectionPos.sectionToBlockCoord(anchorSY);
        double anchorZ = SectionPos.sectionToBlockCoord(anchorSZ);

        float[] allBounds = new float[totalBoxes * 6];
        byte[] allMats = new byte[totalBoxes];
        int cursor = 0;

        for (SectionAcousticData sec : sections) {
            if (sec.boxCount <= 0) continue;
            float offX = (float) SectionPos.sectionToBlockCoord(sec.secX - anchorSX);
            float offY = (float) SectionPos.sectionToBlockCoord(sec.secY - anchorSY);
            float offZ = (float) SectionPos.sectionToBlockCoord(sec.secZ - anchorSZ);
            for (int i = 0; i < sec.boxCount; i++) {
                int so = i * 6;
                int doff = (cursor + i) * 6;
                allBounds[doff] = sec.localBounds[so] + offX;
                allBounds[doff + 1] = sec.localBounds[so + 1] + offY;
                allBounds[doff + 2] = sec.localBounds[so + 2] + offZ;
                allBounds[doff + 3] = sec.localBounds[so + 3] + offX;
                allBounds[doff + 4] = sec.localBounds[so + 4] + offY;
                allBounds[doff + 5] = sec.localBounds[so + 5] + offZ;
                allMats[cursor + i] = sec.materials[i];
            }
            cursor += sec.boxCount;
        }

        return new AcousticScene(anchorX, anchorY, anchorZ, allBounds, allMats, cursor);
    }

    public void onConfigChanged(JZAudioConfig cfg) {
        sceneDirty = true;
        if (cfg != null && !cfg.embreeArtEnabled) {
            currentMetrics = EnvironmentMetrics.OPEN_AIR;
        }
    }

    public boolean isAvailable() {
        return EmbreeWorldAccelerator.isAvailable();
    }

    public EnvironmentMetrics getCurrentMetrics() {
        return currentMetrics;
    }

    public AcousticCategory getListenerFluid() {
        return listenerFluid;
    }

    /**
     * Updates the active listener immersion medium (Air / Water / Lava) and refreshes open-air
     * fluid environment metrics immediately when no world geometry scene is currently bound.
     */
    public void setListenerFluidState(AcousticCategory fluid) {
        AcousticCategory next = (fluid != null) ? fluid : AcousticCategory.AIR;
        this.listenerFluid = next;
        if (activeSceneHolder == null) {
            JZAudioConfig cfg = JZAudioConfig.getInstance();
            this.currentMetrics = EmbreeAcousticRayTracer.traceEnvironment(
                    null, listenerX, listenerY, listenerZ,
                    cfg.resolveRayCount(), cfg.resolveMaxBounces(), cfg.resolveMaxRange(),
                    cfg.artMaterialMode == 1, next
            );
        } else {
            this.sceneDirty = true;
        }
    }

    public long getTotalOcclusionQueries() {
        return totalOcclusionQueries.get();
    }

    public long getTotalEnvSolves() {
        return totalEnvSolves.get();
    }

    public int getCachedSectionCount() {
        return sectionCache.size();
    }

    /**
     * Called from {@code LevelBlockChangeMixin.onSetBlockReturn} when a block state mutates.
     */
    public void invalidateBlock(@Nullable Level level, @Nullable BlockPos pos) {
        if (level == null || pos == null) return;
        Level cur = activeLevelRef.get();
        if (cur != level) return;
        int sx = SectionPos.blockToSectionCoord(pos.getX());
        int sy = SectionPos.blockToSectionCoord(pos.getY());
        int sz = SectionPos.blockToSectionCoord(pos.getZ());
        sectionCache.remove(SectionPos.asLong(sx, sy, sz));
        // If block lies on a section border, invalidate neighbor face-culling cache too
        int lx = pos.getX() & 15;
        int ly = pos.getY() & 15;
        int lz = pos.getZ() & 15;
        if (lx == 0) sectionCache.remove(SectionPos.asLong(sx - 1, sy, sz));
        else if (lx == 15) sectionCache.remove(SectionPos.asLong(sx + 1, sy, sz));
        if (ly == 0) sectionCache.remove(SectionPos.asLong(sx, sy - 1, sz));
        else if (ly == 15) sectionCache.remove(SectionPos.asLong(sx, sy + 1, sz));
        if (lz == 0) sectionCache.remove(SectionPos.asLong(sx, sy, sz - 1));
        else if (lz == 15) sectionCache.remove(SectionPos.asLong(sx, sy, sz + 1));

        sceneDirty = true;
    }

    /**
     * Invalidates all cached acoustic sections for chunk {@code (chunkX, chunkZ)} and adjacent
     * face-culled neighbors when a chunk packet is replaced or unloaded on the client.
     */
    public void invalidateChunk(@Nullable Level level, int chunkX, int chunkZ) {
        if (level == null || sectionCache.isEmpty()) return;
        Level cur = activeLevelRef.get();
        if (cur != null && cur != level) return;
        int minSec = level.getMinSection();
        int maxSec = level.getMaxSection();
        boolean removedAny = false;
        for (int sy = minSec; sy < maxSec; sy++) {
            if (sectionCache.remove(SectionPos.asLong(chunkX, sy, chunkZ)) != null) removedAny = true;
            if (sectionCache.remove(SectionPos.asLong(chunkX - 1, sy, chunkZ)) != null) removedAny = true;
            if (sectionCache.remove(SectionPos.asLong(chunkX + 1, sy, chunkZ)) != null) removedAny = true;
            if (sectionCache.remove(SectionPos.asLong(chunkX, sy, chunkZ - 1)) != null) removedAny = true;
            if (sectionCache.remove(SectionPos.asLong(chunkX, sy, chunkZ + 1)) != null) removedAny = true;
        }
        if (removedAny) {
            sceneDirty = true;
        }
    }

    public void onLevelClose(@Nullable Level level) {
        Level cur = activeLevelRef.get();
        if (cur == null || cur == level) {
            clearWorldState();
        }
    }

    public synchronized void clearWorldState() {
        activeLevelRef = new WeakReference<>(null);
        sectionCache.clear();
        swapActiveScene(null);
        lastAnchorSecX = Integer.MIN_VALUE;
        lastAnchorSecY = Integer.MIN_VALUE;
        lastAnchorSecZ = Integer.MIN_VALUE;
        sceneDirty = true;
        currentMetrics = EnvironmentMetrics.OPEN_AIR;
        listenerFluid = AcousticCategory.AIR;
    }

    /**
     * Called on Minecraft client frame/tick (main/render thread) with current listener world pose.
     * Extracts missing local sections safely on the client thread, then schedules Embree BVH rebuild
     * &amp; multi-bounce acoustic ray trace onto the dedicated background ART CPU worker thread.
     */
    public void updateListener(
            @Nullable Level level,
            double x, double y, double z) {
        this.listenerX = x;
        this.listenerY = y;
        this.listenerZ = z;

        JZAudioConfig cfg = JZAudioConfig.getInstance();
        if (!cfg.embreeArtEnabled || !EmbreeWorldAccelerator.isAvailable() || level == null) {
            if (level == null) {
                this.listenerFluid = AcousticCategory.AIR;
            }
            if (!cfg.embreeArtEnabled) {
                currentMetrics = EnvironmentMetrics.OPEN_AIR;
            }
            return;
        }

        // Track active dimension change
        Level prevLevel = activeLevelRef.get();
        if (prevLevel != level) {
            synchronized (this) {
                if (activeLevelRef.get() != level) {
                    sectionCache.clear();
                    swapActiveScene(null);
                    activeLevelRef = new WeakReference<>(level);
                    lastAnchorSecX = Integer.MIN_VALUE;
                    sceneDirty = true;
                }
            }
        }

        // Check fluid at listener head position
        BlockPos earPos = BlockPos.containing(x, y, z);
        this.listenerFluid = AcousticMaterialClassifier.classifyFluid(level.getFluidState(earPos));

        int curSX = SectionPos.blockToSectionCoord(Mth.floor(x));
        int curSY = SectionPos.blockToSectionCoord(Mth.floor(y));
        int curSZ = SectionPos.blockToSectionCoord(Mth.floor(z));

        boolean movedFar = Math.abs(curSX - lastAnchorSecX) > 1
                || Math.abs(curSY - lastAnchorSecY) > 1
                || Math.abs(curSZ - lastAnchorSecZ) > 1;

        long nowNs = System.nanoTime();
        boolean timeDue = (nowNs - lastTraceSubmitNs) >= MIN_TRACE_INTERVAL_NS;
        if (!sceneDirty && !movedFar && !timeDue) {
            return;
        }

        if (!workerRunning.compareAndSet(false, true)) {
            pendingRetrace.set(true);
            return;
        }

        lastTraceSubmitNs = nowNs;
        final boolean needRebuild = sceneDirty || movedFar || activeSceneHolder == null;
        final int anchorSX = curSX;
        final int anchorSY = curSY;
        final int anchorSZ = curSZ;

        // Gather listener-anchored loaded section window scaled smoothly by artMaxRange (up to ±8 chunks / ±3 sections)
        final float maxRange = cfg.resolveMaxRange();
        final List<SectionAcousticData> windowSections;
        if (needRebuild) {
            int horizChunkRadius = Math.max(2, Math.min(8, (int) Math.ceil(maxRange / 16.0f)));
            int vertSecRadius = (maxRange >= 192.0f) ? 3 : ((maxRange >= 80.0f) ? 2 : 1);
            windowSections = collectWindowSections(level, anchorSX, anchorSY, anchorSZ, horizChunkRadius, vertSecRadius);
            lastAnchorSecX = anchorSX;
            lastAnchorSecY = anchorSY;
            lastAnchorSecZ = anchorSZ;
            sceneDirty = false;
        } else {
            windowSections = null;
        }

        final AcousticCategory snapFluid = this.listenerFluid;
        final double snapX = x, snapY = y, snapZ = z;
        final int rayBudget = cfg.resolveRayCount();
        final int maxBounces = cfg.resolveMaxBounces();
        final boolean uniformMat = (cfg.artMaterialMode == 1);

        Runnable task = () -> {
            try {
                if (needRebuild && windowSections != null) {
                    AcousticScene newScene = buildUnifiedWindowScene(anchorSX, anchorSY, anchorSZ, windowSections);
                    swapActiveScene(newScene != null ? new SceneHolder(newScene) : null);
                }

                SceneHolder holder = retainCurrentScene();
                if (holder != null) {
                    try {
                        EnvironmentMetrics metrics = EmbreeAcousticRayTracer.traceEnvironment(
                                holder.scene, snapX, snapY, snapZ,
                                rayBudget, maxBounces, maxRange, uniformMat, snapFluid
                        );
                        currentMetrics = metrics;
                        totalEnvSolves.incrementAndGet();
                    } finally {
                        holder.release();
                    }
                } else {
                    currentMetrics = EmbreeAcousticRayTracer.traceEnvironment(
                            null, snapX, snapY, snapZ,
                            rayBudget, maxBounces, maxRange, uniformMat, snapFluid
                    );
                }
            } catch (Throwable t) {
                LOGGER.debug("[EmbreeAcousticEngine] Async ART solve skipped: {}", t.getMessage());
            } finally {
                if (pendingRetrace.compareAndSet(true, false)) {
                    // Next frame/update will pick up immediately
                    lastTraceSubmitNs = 0L;
                }
                workerRunning.set(false);
            }
        };

        try {
            ART_WORKER.execute(task);
        } catch (Throwable t) {
            workerRunning.set(false);
            LOGGER.debug("[EmbreeAcousticEngine] Failed scheduling ART worker task: {}", t.getMessage());
        }
    }

    /**
     * Evaluates direct occlusion gain &amp; low-pass filter cutoff Hz for a spatialized 3D sound source
     * using the latest committed CPU Embree 4 {@link AcousticScene}.
     */
    public OcclusionMetrics solveSourceOcclusion(double srcX, double srcY, double srcZ) {
        JZAudioConfig cfg = JZAudioConfig.getInstance();
        if (!cfg.embreeArtEnabled || !EmbreeWorldAccelerator.isAvailable()) {
            return OcclusionMetrics.CLEAR;
        }
        if (!cfg.artOcclusionEnabled) {
            return EmbreeAcousticRayTracer.traceDirectOcclusion(
                    null, listenerX, listenerY, listenerZ, srcX, srcY, srcZ,
                    0.0f, cfg.artMaterialMode == 1,
                    cfg.artAirAndFluidDamping, listenerFluid
            );
        }
        totalOcclusionQueries.incrementAndGet();

        SceneHolder holder = retainCurrentScene();
        if (holder == null) {
            return EmbreeAcousticRayTracer.traceDirectOcclusion(
                    null, listenerX, listenerY, listenerZ, srcX, srcY, srcZ,
                    cfg.artOcclusionStrength, cfg.artMaterialMode == 1,
                    cfg.artAirAndFluidDamping, listenerFluid
            );
        }
        try {
            return EmbreeAcousticRayTracer.traceDirectOcclusion(
                    holder.scene,
                    listenerX, listenerY, listenerZ,
                    srcX, srcY, srcZ,
                    cfg.artOcclusionStrength,
                    cfg.artMaterialMode == 1,
                    cfg.artAirAndFluidDamping,
                    listenerFluid
            );
        } finally {
            holder.release();
        }
    }

    @Nullable
    private SceneHolder retainCurrentScene() {
        SceneHolder h = activeSceneHolder;
        if (h != null && h.tryRetain()) {
            return h;
        }
        return null;
    }

    private synchronized void swapActiveScene(@Nullable SceneHolder next) {
        SceneHolder prev = this.activeSceneHolder;
        this.activeSceneHolder = next;
        if (prev != null) {
            prev.release();
        }
    }

    private List<SectionAcousticData> collectWindowSections(
            Level level, int centerSX, int centerSY, int centerSZ, int horizRadius, int vertRadius) {
        int cap = (horizRadius * 2 + 1) * (horizRadius * 2 + 1) * (vertRadius * 2 + 1);
        List<SectionAcousticData> list = new ArrayList<>(Math.min(cap, 256));
        int minSec = level.getMinSection();
        int maxSec = level.getMaxSection();
        for (int dx = -horizRadius; dx <= horizRadius; dx++) {
            for (int dz = -horizRadius; dz <= horizRadius; dz++) {
                int sx = centerSX + dx;
                int sz = centerSZ + dz;
                ChunkAccess chunk = level.getChunk(sx, sz, ChunkStatus.FULL, false);
                if (chunk == null) continue;
                for (int dy = -vertRadius; dy <= vertRadius; dy++) {
                    int sy = centerSY + dy;
                    if (sy < minSec || sy >= maxSec) continue;
                    SectionAcousticData data = getOrExtractSection(level, chunk, sx, sy, sz);
                    if (data != null && data.boxCount > 0) {
                        list.add(data);
                    }
                }
            }
        }
        return list;
    }

    @Nullable
    private SectionAcousticData getOrExtractSection(Level level, ChunkAccess chunk, int sx, int sy, int sz) {
        long key = SectionPos.asLong(sx, sy, sz);
        SectionAcousticData cached = sectionCache.get(key);
        if (cached != null) {
            cached.lastAccessNanos = System.nanoTime();
            return cached;
        }

        int secIdx = chunk.getSectionIndexFromSectionY(sy);
        if (secIdx < 0 || secIdx >= chunk.getSectionsCount()) return null;
        LevelChunkSection section = chunk.getSection(secIdx);
        if (section == null || section.hasOnlyAir()) {
            SectionAcousticData empty = new SectionAcousticData(sx, sy, sz, new float[0], new byte[0], 0);
            cacheSection(key, empty);
            return empty;
        }

        int baseX = SectionPos.sectionToBlockCoord(sx);
        int baseY = SectionPos.sectionToBlockCoord(sy);
        int baseZ = SectionPos.sectionToBlockCoord(sz);
        BlockPos.MutableBlockPos mpos = new BlockPos.MutableBlockPos();

        // Partition section blocks into:
        // 1) Full-cube blocks -> 3D greedy-merged per SoundType AcousticCategory (zero hollow interiors)
        // 2) Sub-voxel / non-full blocks (slabs, stairs, carpets, panes, foliage) -> exact VoxelShape AABBs
        byte[] solidGrid = new byte[16 * 16 * 16];
        float[] boxes = new float[128 * 6];
        byte[] mats = new byte[128];
        int count = 0;

        for (int ly = 0; ly < 16; ly++) {
            for (int lz = 0; lz < 16; lz++) {
                for (int lx = 0; lx < 16; lx++) {
                    BlockState st = section.getBlockState(lx, ly, lz);
                    if (st.isAir()) continue;

                    mpos.set(baseX + lx, baseY + ly, baseZ + lz);
                    net.minecraft.world.level.block.SoundType stSound = st.getSoundType(level, mpos, null);
                    AcousticCategory cat = AcousticMaterialClassifier.classifySoundType(stSound);
                    if (cat == AcousticCategory.AIR) continue;
                    byte matOrd = (byte) cat.ordinal();

                    if (st.isCollisionShapeFullBlock(level, mpos)) {
                        solidGrid[(ly << 8) | (lz << 4) | lx] = (byte) ((matOrd & 0xFF) + 1);
                        continue;
                    }

                    VoxelShape shape = (st.is(Blocks.POWDER_SNOW) || st.is(Blocks.SCAFFOLDING))
                            ? st.getShape(level, mpos, CollisionContext.empty())
                            : st.getCollisionShape(level, mpos, CollisionContext.empty());
                    if (shape.isEmpty() && (cat == AcousticCategory.FOLIAGE_ORGANIC || cat == AcousticCategory.WOOL_SOFT)) {
                        shape = st.getShape(level, mpos, CollisionContext.empty());
                    }
                    if (shape.isEmpty()) continue;

                    List<AABB> aabbs = shape.toAabbs();
                    for (int a = 0; a < aabbs.size(); a++) {
                        AABB bb = aabbs.get(a);
                        if (count >= mats.length) {
                            int nextCap = mats.length * 2;
                            boxes = Arrays.copyOf(boxes, nextCap * 6);
                            mats = Arrays.copyOf(mats, nextCap);
                        }
                        int o = count * 6;
                        boxes[o] = (float) (lx + bb.minX);
                        boxes[o + 1] = (float) (ly + bb.minY);
                        boxes[o + 2] = (float) (lz + bb.minZ);
                        boxes[o + 3] = (float) (lx + bb.maxX);
                        boxes[o + 4] = (float) (ly + bb.maxY);
                        boxes[o + 5] = (float) (lz + bb.maxZ);
                        mats[count] = matOrd;
                        count++;
                    }
                }
            }
        }

        SectionMesh merged = greedyMeshSolidGrid(solidGrid, boxes, mats, count);
        SectionAcousticData data = new SectionAcousticData(
                sx, sy, sz,
                merged.boxCount == 0 ? new float[0] : Arrays.copyOf(merged.bounds, merged.boxCount * 6),
                merged.boxCount == 0 ? new byte[0] : Arrays.copyOf(merged.mats, merged.boxCount),
                merged.boxCount
        );
        cacheSection(key, data);
        return data;
    }

    public record SectionMesh(float[] bounds, byte[] mats, int boxCount) {
    }

    /**
     * Greedy-merges contiguous full-cube voxels sharing the same {@link AcousticCategory} ordinal (+1)
     * in a 16x16x16 section grid, preserving exact solid wall thickness with zero hollow interiors.
     */
    public static SectionMesh greedyMeshSolidGrid(byte[] solidGrid, float[] initialBoxes, byte[] initialMats, int initialCount) {
        float[] boxes = (initialBoxes != null && initialBoxes.length > 0) ? initialBoxes : new float[64 * 6];
        byte[] mats = (initialMats != null && initialMats.length > 0) ? initialMats : new byte[64];
        int count = Math.max(0, initialCount);

        for (int ly = 0; ly < 16; ly++) {
            for (int lz = 0; lz < 16; lz++) {
                for (int lx = 0; lx < 16; lx++) {
                    int idx = (ly << 8) | (lz << 4) | lx;
                    byte v = solidGrid[idx];
                    if (v == 0) continue;

                    int w = 1;
                    while (lx + w < 16 && solidGrid[idx + w] == v) {
                        w++;
                    }

                    int d = 1;
                    outerZ:
                    while (lz + d < 16) {
                        int rowBase = (ly << 8) | ((lz + d) << 4) | lx;
                        for (int dx = 0; dx < w; dx++) {
                            if (solidGrid[rowBase + dx] != v) break outerZ;
                        }
                        d++;
                    }

                    int h = 1;
                    outerY:
                    while (ly + h < 16) {
                        int planeBase = ((ly + h) << 8);
                        for (int dz = 0; dz < d; dz++) {
                            int rowBase = planeBase | ((lz + dz) << 4) | lx;
                            for (int dx = 0; dx < w; dx++) {
                                if (solidGrid[rowBase + dx] != v) break outerY;
                            }
                        }
                        h++;
                    }

                    for (int dy = 0; dy < h; dy++) {
                        int planeBase = ((ly + dy) << 8);
                        for (int dz = 0; dz < d; dz++) {
                            int rowBase = planeBase | ((lz + dz) << 4) | lx;
                            for (int dx = 0; dx < w; dx++) {
                                solidGrid[rowBase + dx] = 0;
                            }
                        }
                    }

                    if (count >= mats.length) {
                        int nextCap = mats.length * 2;
                        boxes = Arrays.copyOf(boxes, nextCap * 6);
                        mats = Arrays.copyOf(mats, nextCap);
                    }
                    int o = count * 6;
                    boxes[o] = lx;
                    boxes[o + 1] = ly;
                    boxes[o + 2] = lz;
                    boxes[o + 3] = lx + w;
                    boxes[o + 4] = ly + h;
                    boxes[o + 5] = lz + d;
                    mats[count] = (byte) ((v & 0xFF) - 1);
                    count++;
                }
            }
        }
        return new SectionMesh(boxes, mats, count);
    }

    private void cacheSection(long key, SectionAcousticData entry) {
        if (sectionCache.size() >= MAX_CACHED_SECTIONS) {
            long oldestKey = Long.MIN_VALUE;
            long oldestTime = Long.MAX_VALUE;
            int checked = 0;
            for (Map.Entry<Long, SectionAcousticData> e : sectionCache.entrySet()) {
                if (e.getValue().lastAccessNanos < oldestTime) {
                    oldestTime = e.getValue().lastAccessNanos;
                    oldestKey = e.getKey();
                }
                if (++checked >= 64) break;
            }
            if (oldestKey != Long.MIN_VALUE) {
                sectionCache.remove(oldestKey);
            }
        }
        sectionCache.put(key, entry);
    }

    /**
     * Ref-counted immutable Embree scene wrapper so background swaps never free an in-use BVH.
     */
    private static final class SceneHolder {
        final AcousticScene scene;
        private final AtomicInteger refs = new AtomicInteger(1);

        SceneHolder(AcousticScene scene) {
            this.scene = scene;
        }

        boolean tryRetain() {
            while (true) {
                int r = refs.get();
                if (r <= 0) return false;
                if (refs.compareAndSet(r, r + 1)) return true;
            }
        }

        void release() {
            if (refs.decrementAndGet() == 0) {
                scene.close();
            }
        }
    }

    /**
     * Immutable per-section extracted local voxel AABBs + SoundType acoustic material ordinals.
     */
    private static final class SectionAcousticData {
        final int secX, secY, secZ;
        final float[] localBounds; // 6 floats per box, relative to section origin [0..16]
        final byte[] materials;    // 1 byte per box
        final int boxCount;
        volatile long lastAccessNanos;

        SectionAcousticData(int secX, int secY, int secZ, float[] localBounds, byte[] materials, int boxCount) {
            this.secX = secX;
            this.secY = secY;
            this.secZ = secZ;
            this.localBounds = localBounds;
            this.materials = materials;
            this.boxCount = boxCount;
            this.lastAccessNanos = System.nanoTime();
        }
    }
}
