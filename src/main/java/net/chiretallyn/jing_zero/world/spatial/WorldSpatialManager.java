package net.chiretallyn.jing_zero.world.spatial;

import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkStatus;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;

/**
 * Per-Dimension World Spatial Manager uniting Intel Embree 4 BVHs with Minecraft {@link Level}s.
 * <p>
 * Maintains:
 * <ul>
 *   <li><b>Entity Spatial BVH ({@link EmbreeWorldAccelerator.SpatialAABBScene}):</b>
 *       FP64-anchored per-tick entity AABB scene for $O(\log N)$ nearest-entity/radius/AABB lookups,
 *       ray-entity picking, and $O(N \log N)$ {@code rtcCollide} entity-entity broadphase collision pairs.</li>
 *   <li><b>Chunk Section Voxel Ray BVH Cache ({@link EmbreeWorldAccelerator.VoxelRayScene}):</b>
 *       Section-local (FP64-anchored) exact collider AABB meshes built lazily from {@link LevelChunkSection}s
 *       (including full cubes, slabs, stairs, fences via {@code VoxelShape.toAabbs()}) and invalidated immediately
 *       on {@code setBlock} / {@code onBlockStateChange}.</li>
 *   <li><b>POI Spatial BVH:</b> Accelerates villager / portal / beehive Point-of-Interest radius &amp; nearest queries.</li>
 * </ul>
 */
public final class WorldSpatialManager implements AutoCloseable {

    private static final int MAX_CACHED_SECTIONS = 512;

    private static final Map<Level, WorldSpatialManager> LEVEL_MANAGERS =
            Collections.synchronizedMap(new WeakHashMap<>());

    public static WorldSpatialManager getOrCreate(Level level) {
        if (level == null) return null;
        synchronized (LEVEL_MANAGERS) {
            return LEVEL_MANAGERS.computeIfAbsent(level, WorldSpatialManager::new);
        }
    }

    @Nullable
    public static WorldSpatialManager getIfPresent(Level level) {
        if (level == null) return null;
        synchronized (LEVEL_MANAGERS) {
            return LEVEL_MANAGERS.get(level);
        }
    }

    public static void closeForLevel(Level level) {
        if (level == null) return;
        WorldSpatialManager mgr;
        synchronized (LEVEL_MANAGERS) {
            mgr = LEVEL_MANAGERS.remove(level);
        }
        if (mgr != null) {
            mgr.close();
        }
    }

    public static void closeAll() {
        List<WorldSpatialManager> all;
        synchronized (LEVEL_MANAGERS) {
            all = new ArrayList<>(LEVEL_MANAGERS.values());
            LEVEL_MANAGERS.clear();
        }
        for (WorldSpatialManager mgr : all) {
            mgr.close();
        }
    }

    // -------------------------------------------------------------------------
    // Per-Level State
    // -------------------------------------------------------------------------

    private final Level level;
    private final ConcurrentHashMap<Long, SectionSceneEntry> sectionCache = new ConcurrentHashMap<>(256);

    // Per-tick Entity BVH snapshot (replaced atomically each server tick)
    private volatile EntitySnapshot entitySnapshot = EntitySnapshot.EMPTY;

    // POI Spatial BVH snapshot
    private volatile PoiSnapshot poiSnapshot = PoiSnapshot.EMPTY;

    private volatile boolean closed = false;

    private WorldSpatialManager(Level level) {
        this.level = level;
    }

    private static final class SectionSceneEntry {
        final EmbreeWorldAccelerator.VoxelRayScene scene; // null means empty air section!
        final boolean empty;
        final boolean exactColliders;
        volatile long lastAccessNanos;

        SectionSceneEntry(@Nullable EmbreeWorldAccelerator.VoxelRayScene scene, boolean empty, boolean exactColliders) {
            this.scene = scene;
            this.empty = empty;
            this.exactColliders = exactColliders;
            this.lastAccessNanos = System.nanoTime();
        }

        void close() {
            if (scene != null) {
                scene.close();
            }
        }
    }

    public static final class EntitySnapshot {
        static final EntitySnapshot EMPTY = new EntitySnapshot(null, new Entity[0], 0.0D, 0.0D, 0.0D);

        final @Nullable EmbreeWorldAccelerator.SpatialAABBScene scene;
        final Entity[] entities;
        final double anchorX, anchorY, anchorZ;

        EntitySnapshot(@Nullable EmbreeWorldAccelerator.SpatialAABBScene scene, Entity[] entities,
                       double anchorX, double anchorY, double anchorZ) {
            this.scene = scene;
            this.entities = entities;
            this.anchorX = anchorX;
            this.anchorY = anchorY;
            this.anchorZ = anchorZ;
        }

        public int size() {
            return entities.length;
        }

        void close() {
            if (scene != null) {
                scene.close();
            }
        }
    }

    private record PoiSnapshot(@Nullable EmbreeWorldAccelerator.SpatialAABBScene scene, BlockPos[] positions,
                               double anchorX, double anchorY, double anchorZ) {
            static final PoiSnapshot EMPTY = new PoiSnapshot(null, new BlockPos[0], 0.0D, 0.0D, 0.0D);

        void close() {
                if (scene != null) {
                    scene.close();
                }
            }
        }

    // =========================================================================
    // ENTITY BVH SYNCHRONIZATION & QUERIES (Embree 4 rtcPointQuery & rtcCollide)
    // =========================================================================

    /**
     * Rebuilds the level's Embree 4 Entity BVH snapshot for the current tick using FP64 anchor centering.
     */
    public void syncEntities(Iterable<? extends Entity> entities) {
        if (closed || entities == null) return;
        List<Entity> live = new ArrayList<>(128);
        double sumX = 0.0D, sumY = 0.0D, sumZ = 0.0D;
        for (Entity e : entities) {
            if (e != null && !e.isRemoved()) {
                live.add(e);
                sumX += e.getX();
                sumY += e.getY();
                sumZ += e.getZ();
            }
        }

        EntitySnapshot old = this.entitySnapshot;
        if (live.isEmpty()) {
            this.entitySnapshot = EntitySnapshot.EMPTY;
            if (old != EntitySnapshot.EMPTY) old.close();
            return;
        }

        int n = live.size();
        double ax = Math.floor(sumX / n);
        double ay = Math.floor(sumY / n);
        double az = Math.floor(sumZ / n);

        Entity[] arr = live.toArray(new Entity[0]);
        float[] bounds = new float[n * 6];
        for (int i = 0; i < n; i++) {
            AABB box = arr[i].getBoundingBox();
            int o = i * 6;
            bounds[o] = (float) (box.minX - ax);
            bounds[o + 1] = (float) (box.minY - ay);
            bounds[o + 2] = (float) (box.minZ - az);
            bounds[o + 3] = (float) (box.maxX - ax);
            bounds[o + 4] = (float) (box.maxY - ay);
            bounds[o + 5] = (float) (box.maxZ - az);
        }

        EmbreeWorldAccelerator.SpatialAABBScene newScene = new EmbreeWorldAccelerator.SpatialAABBScene(bounds, n);
        this.entitySnapshot = new EntitySnapshot(newScene, arr, ax, ay, az);
        if (old != EntitySnapshot.EMPTY) {
            old.close();
        }
    }

    public EntitySnapshot getEntitySnapshot() {
        return entitySnapshot;
    }

    /**
     * Runs Intel Embree 4 pre-GPU entity occlusion pre-culling strictly when {@code rayTracingDevice != 0}.
     * Returns {@code null} immediately (0 ms CPU overhead) when Dedicated GPU ({@code 0}) is selected.
     */
    @Nullable
    public EmbreePrepassCoordinator.PrescanResult runEntityPrepassIfEnabled(
            float camX, float camY, float camZ,
            float fwdX, float fwdY, float fwdZ,
            float sunDirX, float sunDirY, float sunDirZ,
            float[] occluderBounds6, int occluderCount) {
        EmbreePrepassCoordinator coord = EmbreePrepassCoordinator.getInstance();
        if (!coord.isPrescanEnabled()) {
            return null;
        }
        EntitySnapshot snap = this.entitySnapshot;
        if (snap == null || snap.entities.length == 0) {
            return null;
        }
        int n = snap.entities.length;
        float[] entityBoxes = new float[n * 6];
        for (int i = 0; i < n; i++) {
            AABB box = snap.entities[i].getBoundingBox();
            int o = i * 6;
            entityBoxes[o] = (float) box.minX;
            entityBoxes[o + 1] = (float) box.minY;
            entityBoxes[o + 2] = (float) box.minZ;
            entityBoxes[o + 3] = (float) box.maxX;
            entityBoxes[o + 4] = (float) box.maxY;
            entityBoxes[o + 5] = (float) box.maxZ;
        }
        return coord.runCoarsePrepass(
                camX, camY, camZ, fwdX, fwdY, fwdZ,
                sunDirX, sunDirY, sunDirZ,
                occluderBounds6, occluderCount,
                entityBoxes, null, n, true);
    }

    /**
     * Finds all overlapping live entity pairs using native Embree 4 {@code rtcCollide(scene, scene)}.
     */
    public List<Entity[]> computeOverlappingEntityPairs() {
        EntitySnapshot snap = this.entitySnapshot;
        if (snap.scene == null || snap.entities.length < 2) {
            return Collections.emptyList();
        }
        int[] pairs = snap.scene.collideSelf();
        List<Entity[]> result = new ArrayList<>(pairs.length / 2);
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            Entity a = snap.entities[pairs[i]];
            Entity b = snap.entities[pairs[i + 1]];
            if (!a.isRemoved() && !b.isRemoved()) {
                result.add(new Entity[]{a, b});
            }
        }
        return result;
    }

    /**
     * Queries all entities intersecting {@code queryBox} via Embree 4 {@code rtcPointQuery}.
     */
    public List<Entity> queryEntitiesInAABB(AABB queryBox, @Nullable Entity exclude, @Nullable Predicate<? super Entity> filter) {
        EntitySnapshot snap = this.entitySnapshot;
        if (snap.scene == null || snap.entities.length == 0) return Collections.emptyList();
        int[] hits = snap.scene.queryAABB(
                (float) (queryBox.minX - snap.anchorX),
                (float) (queryBox.minY - snap.anchorY),
                (float) (queryBox.minZ - snap.anchorZ),
                (float) (queryBox.maxX - snap.anchorX),
                (float) (queryBox.maxY - snap.anchorY),
                (float) (queryBox.maxZ - snap.anchorZ)
        );
        List<Entity> out = new ArrayList<>(hits.length);
        for (int idx : hits) {
            Entity e = snap.entities[idx];
            if (e != exclude && !e.isRemoved() && (filter == null || filter.test(e))) {
                out.add(e);
            }
        }
        return out;
    }

    /**
     * Queries all entities within {@code radius} of {@code (x, y, z)} via Embree 4 {@code rtcPointQuery}.
     */
    public List<Entity> queryEntitiesInRadius(double x, double y, double z, double radius, @Nullable Predicate<? super Entity> filter) {
        EntitySnapshot snap = this.entitySnapshot;
        if (snap.scene == null || snap.entities.length == 0 || radius < 0.0D) return Collections.emptyList();
        int[] hits = snap.scene.queryRadius(
                (float) (x - snap.anchorX),
                (float) (y - snap.anchorY),
                (float) (z - snap.anchorZ),
                (float) radius
        );
        List<Entity> out = new ArrayList<>(hits.length);
        for (int idx : hits) {
            Entity e = snap.entities[idx];
            if (!e.isRemoved() && (filter == null || filter.test(e))) {
                out.add(e);
            }
        }
        return out;
    }

    /**
     * Finds the nearest entity to {@code (x, y, z)} within {@code maxRadius} using Embree 4 {@code rtcPointQuery}.
     */
    @Nullable
    public Entity findNearestEntity(double x, double y, double z, double maxRadius) {
        EntitySnapshot snap = this.entitySnapshot;
        if (snap.scene == null || snap.entities.length == 0 || maxRadius < 0.0D) return null;
        EmbreeWorldAccelerator.NearestResult res = snap.scene.queryNearest(
                (float) (x - snap.anchorX),
                (float) (y - snap.anchorY),
                (float) (z - snap.anchorZ),
                (float) maxRadius
        );
        if (!res.found()) return null;
        Entity e = snap.entities[res.primIndex()];
        return e.isRemoved() ? null : e;
    }

    /**
     * Raycasts against all live entities in the level via Embree 4 {@code rtcIntersect1}.
     */
    @Nullable
    public Entity raycastEntity(Vec3 from, Vec3 to, @Nullable Entity exclude) {
        EntitySnapshot snap = this.entitySnapshot;
        if (snap.scene == null || snap.entities.length == 0) return null;
        double dx = to.x - from.x;
        double dy = to.y - from.y;
        double dz = to.z - from.z;
        double len = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (len < 1e-6D) return null;

        EmbreeWorldAccelerator.RayHitResult hit = new EmbreeWorldAccelerator.RayHitResult();
        snap.scene.raycast(
                (float) (from.x - snap.anchorX),
                (float) (from.y - snap.anchorY),
                (float) (from.z - snap.anchorZ),
                (float) (dx / len),
                (float) (dy / len),
                (float) (dz / len),
                0.0F,
                (float) len,
                hit
        );
        if (!hit.hit) return null;
        Entity e = snap.entities[hit.primIndex];
        return (e != exclude && !e.isRemoved()) ? e : null;
    }

    // =========================================================================
    // POI SPATIAL BVH (PoiManager Acceleration)
    // =========================================================================

    public void syncPois(List<BlockPos> poiPositions) {
        if (closed) return;
        PoiSnapshot old = this.poiSnapshot;
        if (poiPositions == null || poiPositions.isEmpty()) {
            this.poiSnapshot = PoiSnapshot.EMPTY;
            if (old != PoiSnapshot.EMPTY) old.close();
            return;
        }
        int n = poiPositions.size();
        double sumX = 0.0D, sumY = 0.0D, sumZ = 0.0D;
        BlockPos[] arr = new BlockPos[n];
        for (int i = 0; i < n; i++) {
            BlockPos p = poiPositions.get(i).immutable();
            arr[i] = p;
            sumX += p.getX();
            sumY += p.getY();
            sumZ += p.getZ();
        }
        double ax = Math.floor(sumX / n);
        double ay = Math.floor(sumY / n);
        double az = Math.floor(sumZ / n);
        float[] bounds = new float[n * 6];
        for (int i = 0; i < n; i++) {
            int o = i * 6;
            float px = (float) (arr[i].getX() - ax);
            float py = (float) (arr[i].getY() - ay);
            float pz = (float) (arr[i].getZ() - az);
            bounds[o] = px;
            bounds[o + 1] = py;
            bounds[o + 2] = pz;
            bounds[o + 3] = px + 1.0F;
            bounds[o + 4] = py + 1.0F;
            bounds[o + 5] = pz + 1.0F;
        }
        EmbreeWorldAccelerator.SpatialAABBScene newScene = new EmbreeWorldAccelerator.SpatialAABBScene(bounds, n);
        this.poiSnapshot = new PoiSnapshot(newScene, arr, ax, ay, az);
        if (old != PoiSnapshot.EMPTY) old.close();
    }

    @Nullable
    public BlockPos findNearestPoi(BlockPos origin, int maxRadius) {
        PoiSnapshot snap = this.poiSnapshot;
        if (snap.scene == null || snap.positions.length == 0 || maxRadius < 0) return null;
        EmbreeWorldAccelerator.NearestResult res = snap.scene.queryNearest(
                (float) (origin.getX() + 0.5D - snap.anchorX),
                (float) (origin.getY() + 0.5D - snap.anchorY),
                (float) (origin.getZ() + 0.5D - snap.anchorZ),
                (float) maxRadius
        );
        return res.found() ? snap.positions[res.primIndex()] : null;
    }

    // =========================================================================
    // CHUNK SECTION VOXEL RAY BVH CACHE (hasLineOfSight & Explosion.getSeenPercent)
    // =========================================================================

    public void invalidateBlock(BlockPos pos) {
        if (pos == null || sectionCache.isEmpty()) return;
        invalidateSection(
                SectionPos.blockToSectionCoord(pos.getX()),
                SectionPos.blockToSectionCoord(pos.getY()),
                SectionPos.blockToSectionCoord(pos.getZ())
        );
    }

    public void invalidateSection(int secX, int secY, int secZ) {
        long key = SectionPos.asLong(secX, secY, secZ);
        SectionSceneEntry removed = sectionCache.remove(key);
        if (removed != null) {
            removed.close();
        }
    }

    /**
     * Invalidates all cached Embree 4 voxel sections belonging to chunk column {@code (chunkX, chunkZ)}
     * (invoked on chunk packet reload, unload, or bulk section replacement).
     */
    public void invalidateChunk(int chunkX, int chunkZ) {
        if (sectionCache.isEmpty()) return;
        int minSec = level != null ? level.getMinSection() : -4;
        int maxSec = level != null ? level.getMaxSection() : 20;
        for (int sy = minSec; sy < maxSec; sy++) {
            invalidateSection(chunkX, sy, chunkZ);
        }
    }

    public int getCachedSectionCount() {
        return sectionCache.size();
    }

    /**
     * Evaluates boolean ray occlusion between {@code from} and {@code to} using cached per-section
     * Embree 4 {@link EmbreeWorldAccelerator.VoxelRayScene}s (built from exact block collision AABBs).
     *
     * @return {@code Boolean.TRUE} if occluded, {@code Boolean.FALSE} if clear, or {@code null} if a touched
     *         chunk section is unloaded or uncached (caller should fall back to vanilla {@code level.clip}).
     */
    @Nullable
    public Boolean testColliderOcclusion(Vec3 from, Vec3 to) {
        if (closed || !EmbreeWorldAccelerator.isAvailable()) return null;

        double dx = to.x - from.x;
        double dy = to.y - from.y;
        double dz = to.z - from.z;
        double totalLen = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (totalLen < 1e-6D) return Boolean.FALSE;
        if (totalLen > 128.0D) return null; // Defer extreme rays to vanilla DDA

        // Exact check if ray origin starts strictly inside a solid collider (surface quad shell alone wouldn't catch fully interior segment)
        BlockPos startPos = BlockPos.containing(from);
        BlockState startState = level.getBlockState(startPos);
        if (!startState.isAir()) {
            VoxelShape startShape = startState.getCollisionShape(level, startPos, CollisionContext.empty());
            if (!startShape.isEmpty()) {
                double rx = from.x - startPos.getX();
                double ry = from.y - startPos.getY();
                double rz = from.z - startPos.getZ();
                for (AABB bb : startShape.toAabbs()) {
                    if (rx >= bb.minX && rx <= bb.maxX && ry >= bb.minY && ry <= bb.maxY && rz >= bb.minZ && rz <= bb.maxZ) {
                        return Boolean.TRUE;
                    }
                }
            }
        }

        int minSX = SectionPos.blockToSectionCoord(Mth.floor(Math.min(from.x, to.x)));
        int maxSX = SectionPos.blockToSectionCoord(Mth.floor(Math.max(from.x, to.x)));
        int minSY = SectionPos.blockToSectionCoord(Mth.floor(Math.min(from.y, to.y)));
        int maxSY = SectionPos.blockToSectionCoord(Mth.floor(Math.max(from.y, to.y)));
        int minSZ = SectionPos.blockToSectionCoord(Mth.floor(Math.min(from.z, to.z)));
        int maxSZ = SectionPos.blockToSectionCoord(Mth.floor(Math.max(from.z, to.z)));

        // Fast guard against excessive section bounding spans
        int spanCount = (maxSX - minSX + 1) * (maxSY - minSY + 1) * (maxSZ - minSZ + 1);
        if (spanCount > 27) return null;

        float dirX = (float) (dx / totalLen);
        float dirY = (float) (dy / totalLen);
        float dirZ = (float) (dz / totalLen);
        float tFar = (float) totalLen;

        for (int sx = minSX; sx <= maxSX; sx++) {
            int baseX = SectionPos.sectionToBlockCoord(sx);
            for (int sy = minSY; sy <= maxSY; sy++) {
                int baseY = SectionPos.sectionToBlockCoord(sy);
                for (int sz = minSZ; sz <= maxSZ; sz++) {
                    SectionSceneEntry entry = getOrBuildSectionScene(sx, sy, sz);
                    if (entry == null || !entry.exactColliders) {
                        return null;
                    }
                    if (entry.empty || entry.scene == null) {
                        continue;
                    }
                    int baseZ = SectionPos.sectionToBlockCoord(sz);
                    float localOx = (float) (from.x - baseX);
                    float localOy = (float) (from.y - baseY);
                    float localOz = (float) (from.z - baseZ);
                    if (entry.scene.isOccluded(localOx, localOy, localOz, dirX, dirY, dirZ, 1e-4F, tFar)) {
                        return Boolean.TRUE;
                    }
                }
            }
        }
        return Boolean.FALSE;
    }

    /**
     * Accelerates {@code Explosion.getSeenPercent(Vec3, Entity)} using 8/16-wide Embree 4 SIMD ray packets
     * when the explosion and entity bounding box reside inside a single loaded chunk section.
     *
     * @return exact exposure fraction {@code [0..1]}, or {@code -1.0F} if multi-section / unloaded (caller uses vanilla).
     */
    public float computeExplosionSeenPercentSingleSection(Vec3 explosionPos, AABB entityBox) {
        if (closed || !EmbreeWorldAccelerator.isAvailable()) return -1.0F;

        double stepX = 1.0D / ((entityBox.maxX - entityBox.minX) * 2.0D + 1.0D);
        double stepY = 1.0D / ((entityBox.maxY - entityBox.minY) * 2.0D + 1.0D);
        double stepZ = 1.0D / ((entityBox.maxZ - entityBox.minZ) * 2.0D + 1.0D);
        if (stepX < 0.0D || stepY < 0.0D || stepZ < 0.0D) return 0.0F;

        int sx0 = SectionPos.blockToSectionCoord(Mth.floor(Math.min(explosionPos.x, entityBox.minX)));
        int sx1 = SectionPos.blockToSectionCoord(Mth.floor(Math.max(explosionPos.x, entityBox.maxX)));
        int sy0 = SectionPos.blockToSectionCoord(Mth.floor(Math.min(explosionPos.y, entityBox.minY)));
        int sy1 = SectionPos.blockToSectionCoord(Mth.floor(Math.max(explosionPos.y, entityBox.maxY)));
        int sz0 = SectionPos.blockToSectionCoord(Mth.floor(Math.min(explosionPos.z, entityBox.minZ)));
        int sz1 = SectionPos.blockToSectionCoord(Mth.floor(Math.max(explosionPos.z, entityBox.maxZ)));
        if (sx0 != sx1 || sy0 != sy1 || sz0 != sz1) {
            return -1.0F;
        }

        SectionSceneEntry entry = getOrBuildSectionScene(sx0, sy0, sz0);
        if (entry == null || !entry.exactColliders) return -1.0F;
        if (entry.empty || entry.scene == null) return 1.0F; // Completely open air section -> 100% exposed!

        double offX = (1.0D - Math.floor(1.0D / stepX) * stepX) * 0.5D;
        double offZ = (1.0D - Math.floor(1.0D / stepZ) * stepZ) * 0.5D;

        int baseX = SectionPos.sectionToBlockCoord(sx0);
        int baseY = SectionPos.sectionToBlockCoord(sy0);
        int baseZ = SectionPos.sectionToBlockCoord(sz0);

        // Count rays
        int estCount = 64;
        float[] ox = new float[estCount];
        float[] oy = new float[estCount];
        float[] oz = new float[estCount];
        float[] dx = new float[estCount];
        float[] dy = new float[estCount];
        float[] dz = new float[estCount];
        float[] tNear = new float[estCount];
        float[] tFar = new float[estCount];

        int count = 0;
        for (double fx = 0.0D; fx <= 1.0D; fx += stepX) {
            for (double fy = 0.0D; fy <= 1.0D; fy += stepY) {
                for (double fz = 0.0D; fz <= 1.0D; fz += stepZ) {
                    if (count == ox.length) {
                        int next = ox.length * 2;
                        ox = java.util.Arrays.copyOf(ox, next);
                        oy = java.util.Arrays.copyOf(oy, next);
                        oz = java.util.Arrays.copyOf(oz, next);
                        dx = java.util.Arrays.copyOf(dx, next);
                        dy = java.util.Arrays.copyOf(dy, next);
                        dz = java.util.Arrays.copyOf(dz, next);
                        tNear = java.util.Arrays.copyOf(tNear, next);
                        tFar = java.util.Arrays.copyOf(tFar, next);
                    }
                    double sx = Mth.lerp(fx, entityBox.minX, entityBox.maxX) + offX;
                    double sy = Mth.lerp(fy, entityBox.minY, entityBox.maxY);
                    double sz = Mth.lerp(fz, entityBox.minZ, entityBox.maxZ) + offZ;

                    double vx = explosionPos.x - sx;
                    double vy = explosionPos.y - sy;
                    double vz = explosionPos.z - sz;
                    double len = Math.sqrt(vx * vx + vy * vy + vz * vz);
                    ox[count] = (float) (sx - baseX);
                    oy[count] = (float) (sy - baseY);
                    oz[count] = (float) (sz - baseZ);
                    if (len > 1e-6D) {
                        dx[count] = (float) (vx / len);
                        dy[count] = (float) (vy / len);
                        dz[count] = (float) (vz / len);
                        tNear[count] = 1e-4F;
                        tFar[count] = (float) len;
                    } else {
                        dx[count] = 1.0F;
                        dy[count] = 0.0F;
                        dz[count] = 0.0F;
                        tNear[count] = 0.0F;
                        tFar[count] = 0.0F;
                    }
                    count++;
                }
            }
        }
        if (count == 0) return 0.0F;

        boolean[] occluded = new boolean[count];
        entry.scene.occludedBatch(ox, oy, oz, dx, dy, dz, tNear, tFar, occluded, count);

        int clear = 0;
        for (int i = 0; i < count; i++) {
            if (!occluded[i]) clear++;
        }
        return (float) clear / (float) count;
    }

    @Nullable
    private SectionSceneEntry getOrBuildSectionScene(int secX, int secY, int secZ) {
        if (secY < level.getMinSection() || secY >= level.getMaxSection()) {
            return new SectionSceneEntry(null, true, true);
        }
        long key = SectionPos.asLong(secX, secY, secZ);
        SectionSceneEntry existing = sectionCache.get(key);
        if (existing != null) {
            existing.lastAccessNanos = System.nanoTime();
            return existing;
        }

        ChunkAccess chunk = level.getChunk(secX, secZ, ChunkStatus.FULL, false);
        if (chunk == null) return null;

        int sectionIndex = chunk.getSectionIndexFromSectionY(secY);
        if (sectionIndex < 0 || sectionIndex >= chunk.getSectionsCount()) return null;

        LevelChunkSection section = chunk.getSection(sectionIndex);
        if (section.hasOnlyAir()) {
            SectionSceneEntry emptyEntry = new SectionSceneEntry(null, true, true);
            putWithEviction(key, emptyEntry);
            return emptyEntry;
        }

        int baseX = SectionPos.sectionToBlockCoord(secX);
        int baseY = SectionPos.sectionToBlockCoord(secY);
        int baseZ = SectionPos.sectionToBlockCoord(secZ);
        BlockPos.MutableBlockPos mpos = new BlockPos.MutableBlockPos();

        float[] boxes = new float[256 * 6];
        int boxCount = 0;

        for (int ly = 0; ly < 16; ly++) {
            for (int lz = 0; lz < 16; lz++) {
                for (int lx = 0; lx < 16; lx++) {
                    BlockState state = section.getBlockState(lx, ly, lz);
                    if (state.isAir()) continue;
                    // Entity-context-dependent colliders (scaffolding / powder snow) fall back to exact vanilla clip
                    if (state.is(Blocks.SCAFFOLDING) || state.is(Blocks.POWDER_SNOW)) {
                        SectionSceneEntry fallbackEntry = new SectionSceneEntry(null, false, false);
                        putWithEviction(key, fallbackEntry);
                        return fallbackEntry;
                    }
                    mpos.set(baseX + lx, baseY + ly, baseZ + lz);
                    VoxelShape shape = state.getCollisionShape(level, mpos, CollisionContext.empty());
                    if (shape.isEmpty()) continue;

                    List<AABB> aabbs = shape.toAabbs();
                    for (int a = 0; a < aabbs.size(); a++) {
                        AABB bb = aabbs.get(a);
                        if ((boxCount + 1) * 6 > boxes.length) {
                            boxes = java.util.Arrays.copyOf(boxes, boxes.length * 2);
                        }
                        int o = boxCount * 6;
                        boxes[o] = (float) (lx + bb.minX);
                        boxes[o + 1] = (float) (ly + bb.minY);
                        boxes[o + 2] = (float) (lz + bb.minZ);
                        boxes[o + 3] = (float) (lx + bb.maxX);
                        boxes[o + 4] = (float) (ly + bb.maxY);
                        boxes[o + 5] = (float) (lz + bb.maxZ);
                        boxCount++;
                    }
                }
            }
        }

        SectionSceneEntry built;
        if (boxCount == 0) {
            built = new SectionSceneEntry(null, true, true);
        } else {
            EmbreeWorldAccelerator.VoxelRayScene vScene = new EmbreeWorldAccelerator.VoxelRayScene(boxes, boxCount);
            built = new SectionSceneEntry(vScene, false, true);
        }
        putWithEviction(key, built);
        return built;
    }

    private void putWithEviction(long key, SectionSceneEntry entry) {
        if (sectionCache.size() >= MAX_CACHED_SECTIONS) {
            // Evict oldest ~25% entries cleanly
            long oldestKey = Long.MIN_VALUE;
            long oldestTime = Long.MAX_VALUE;
            int checked = 0;
            for (Map.Entry<Long, SectionSceneEntry> e : sectionCache.entrySet()) {
                long t = e.getValue().lastAccessNanos;
                if (t < oldestTime) {
                    oldestTime = t;
                    oldestKey = e.getKey();
                }
                if (++checked >= 64) break;
            }
            if (oldestKey != Long.MIN_VALUE) {
                SectionSceneEntry evicted = sectionCache.remove(oldestKey);
                if (evicted != null) evicted.close();
            }
        }
        SectionSceneEntry prev = sectionCache.put(key, entry);
        if (prev != null && prev != entry) {
            prev.close();
        }
    }

    @Override
    public void close() {
        if (closed) return;
        closed = true;

        EntitySnapshot eSnap = this.entitySnapshot;
        this.entitySnapshot = EntitySnapshot.EMPTY;
        if (eSnap != EntitySnapshot.EMPTY) eSnap.close();

        PoiSnapshot pSnap = this.poiSnapshot;
        this.poiSnapshot = PoiSnapshot.EMPTY;
        if (pSnap != PoiSnapshot.EMPTY) pSnap.close();

        Iterator<Map.Entry<Long, SectionSceneEntry>> it = sectionCache.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<Long, SectionSceneEntry> e = it.next();
            it.remove();
            e.getValue().close();
        }
    }
}
