package net.chiretallyn.jing_zero.physics.fracture;

import jdk.incubator.vector.FloatVector;
import jdk.incubator.vector.IntVector;
import net.chiretallyn.bepu.physics.AngularIntegrationMode;
import net.chiretallyn.bepu.physics.BodyDescription;
import net.chiretallyn.bepu.physics.BodyDescription.BodyActivityDescription;
import net.chiretallyn.bepu.physics.BodyHandle;
import net.chiretallyn.bepu.physics.BodyInertia;
import net.chiretallyn.bepu.physics.BodyReference;
import net.chiretallyn.bepu.physics.BodyVelocity;
import net.chiretallyn.bepu.physics.BodyVelocityWide;
import net.chiretallyn.bepu.physics.IPoseIntegratorCallbacks;
import net.chiretallyn.bepu.physics.RigidPose;
import net.chiretallyn.bepu.physics.Simulation;
import net.chiretallyn.bepu.physics.SolveDescription;
import net.chiretallyn.bepu.physics.StaticDescription;
import net.chiretallyn.bepu.physics.StaticHandle;
import net.chiretallyn.bepu.physics.collidables.Box;
import net.chiretallyn.bepu.physics.collidables.CollidableDescription;
import net.chiretallyn.bepu.physics.collidables.CollidableReference;
import net.chiretallyn.bepu.physics.collidables.ConvexHull;
import net.chiretallyn.bepu.physics.collidables.TypedIndex;
import net.chiretallyn.bepu.physics.collisiondetection.CollidablePair;
import net.chiretallyn.bepu.physics.collisiondetection.ContactManifold;
import net.chiretallyn.bepu.physics.collisiondetection.INarrowPhaseCallbacks;
import net.chiretallyn.bepu.physics.collisiondetection.PairMaterialProperties;
import net.chiretallyn.bepu.physics.constraints.SpringSettings;
import net.chiretallyn.bepu.utilities.BepuSimd;
import net.chiretallyn.bepu.utilities.Quaternion;
import net.chiretallyn.bepu.utilities.QuaternionWide;
import net.chiretallyn.bepu.utilities.Vector3;
import net.chiretallyn.bepu.utilities.Vector3Wide;
import net.chiretallyn.bepu.utilities.memory.BufferPool;
import net.chiretallyn.jing_zero.physics.WindFieldSystem;
import net.chiretallyn.jing_zero.terrain.OpenVklAtmosphereEngine;
import net.chiretallyn.jing_zero.ui.physics.JZPhysicsConfig;
import net.chiretallyn.jing_zero.vulkan.VulkanContext;
import net.chiretallyn.jing_zero.vulkan.rt.VulkanBLAS;
import net.chiretallyn.jing_zero.vulkan.rt.VulkanTLAS;
import net.chiretallyn.jing_zero.vulkan.texture.VulkanPbrMaterialManager;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ThreadLocalRandom;

/**
 * <h1>BlockFractureManager</h1>
 * 100% Native BEPUphysics v2 {@link Simulation}-driven 3D Block Fracture &amp; Explosion Debris Engine.
 * <p>
 * Eliminates every hand-rolled sphere/floor approximation:
 * <ul>
 *   <li><b>True BEPU {@link ConvexHull} Manifolds:</b> Every shard registers an exact 1:1 scaled BEPU
 *       {@link ConvexHull} collider ({@link VoronoiShardPrototypePool#SIZE_TIER_SCALES}) whose center of mass
 *       matches its VulkanBLAS triangles sub-millimeter-accurately, so slabs, splinters, and rock chunks rest
 *       completely flush on terrain and stack on top of other shards with zero floating gap.</li>
 *   <li><b>Full BEPU World Collision:</b> Solid blocks sync into BEPU {@link Statics} {@link Box} colliders;
 *       mining a block removes its static and wakes resting shards via {@code simulation.Awakener.AwakenBody}.</li>
 *   <li><b>Player &amp; Mob Kinematic Colliders:</b> Nearby living entities sync as BEPU Kinematic boxes so
 *       walking kicks rubble aside and flying debris bounces off / imparts physical push to entities.</li>
 *   <li><b>Real Material Physics, Impact Audio &amp; Momentum Secondary Shattering:</b> BEPU
 *       {@link INarrowPhaseCallbacks#ConfigureContactManifold} applies per-material friction/damping, plays
 *       throttled block clatter audio, and shatters fragile blocks (glass, ice, lanterns, leaves) when hit above
 *       their physical momentum threshold {@code p = m * v}.</li>
 *   <li><b>Zero Minecraft Entities:</b> Shards submit directly into {@link VulkanTLAS} Tier 2 (opaque or
 *       translucent refractive/emissive) with double-buffered pose/quaternion interpolation.</li>
 * </ul>
 */
public final class BlockFractureManager {

    private static final BlockFractureManager INSTANCE = new BlockFractureManager();

    private static final float GRAVITY_MPS2 = -15.5f;
    private static final float FIXED_DT = 1.0f / 60.0f;
    private static final float FADE_OUT_WINDOW_SEC = 0.65f;
    private static final double ORIGIN_SHIFT_DIST = 96.0;
    private static final int MAX_EXPLOSION_SHARD_BLOCKS_PER_BLAST = 72;
    private static final int MAX_SOUNDS_PER_TICK = 4;
    private static final int MAX_SECONDARY_BREAKS_PER_TICK = 6;
    private static final int MAX_STATIC_SYNCS_PER_STEP = 96;
    private static final long MAX_BEPU_STEP_BUDGET_NANOS = 4_000_000L; // 4.0 ms/frame hard cap — NEVER freeze to 1 FPS!
    private static final float MAX_SHARD_SPEED = 18.0f;

    private final Object simLock = new Object();
    // Exact 1:1 cached BEPU ConvexHull shapes per (prototypeSlot, sizeTier)
    private final TypedIndex[][] bepuHullShapes =
            new TypedIndex[JZPhysicsConfig.MAX_PROTOTYPE_COUNT][VoronoiShardPrototypePool.SIZE_TIER_COUNT];
    private final BodyInertia[][] bepuUnitInertias =
            new BodyInertia[JZPhysicsConfig.MAX_PROTOTYPE_COUNT][VoronoiShardPrototypePool.SIZE_TIER_COUNT];
    private final Vector3[][] bepuHullCenterOffsets =
            new Vector3[JZPhysicsConfig.MAX_PROTOTYPE_COUNT][VoronoiShardPrototypePool.SIZE_TIER_COUNT];
    private final long[] cachedSlotVersions = new long[JZPhysicsConfig.MAX_PROTOTYPE_COUNT];
    // Lightweight recent-air stamp cache (eliminates redundant level.getBlockState calls for empty air neighbors)
    private static final int AIR_CACHE_MASK = 4095;
    // Active shards ring buffer + lock-free flat array BEPU handle lookup (zero autoboxing, zero CHM contention!)
    private final ArrayDeque<ShardRigidBody> activeShards = new ArrayDeque<>(1024);
    private final BlockPos.MutableBlockPos scratchStaticPos = new BlockPos.MutableBlockPos();
    private final long[] recentAirKeys = new long[AIR_CACHE_MASK + 1];
    private final long[] recentAirSteps = new long[AIR_CACHE_MASK + 1];
    private volatile ShardRigidBody[] bodyByHandleArray = new ShardRigidBody[2048];

    private void putBodyHandle(int handleValue, ShardRigidBody body) {
        if (handleValue < 0) return;
        ShardRigidBody[] arr = bodyByHandleArray;
        if (handleValue >= arr.length) {
            int newLen = Math.max(arr.length * 2, handleValue + 256);
            arr = java.util.Arrays.copyOf(arr, newLen);
            bodyByHandleArray = arr;
        }
        arr[handleValue] = body;
    }

    private ShardRigidBody getBodyByHandle(int handleValue) {
        ShardRigidBody[] arr = bodyByHandleArray;
        return (handleValue >= 0 && handleValue < arr.length) ? arr[handleValue] : null;
    }
    // Ultra-lightweight ballistic fine-dust / sand / mineral grit specks (1 mm .. 4 cm, zero BEPU O(N^2) solver cost!)
    private static final int MAX_MICRO_DUST_SPECKS = 768;
    private final ArrayDeque<MicroDustSpeck> activeMicroDust = new ArrayDeque<>(MAX_MICRO_DUST_SPECKS);

    private void spawnBlockShardsInternal(
            Level level,
            double blockCenterX, double blockCenterY, double blockCenterZ,
            int shardCount,
            double impulseOriginX, double impulseOriginY, double impulseOriginZ,
            double biasVx, double biasVy, double biasVz,
            float blastStrength,
            float lifetimeSec,
            MaterialVisual mat,
            ShardMaterialProfile profile,
            BlockState sourceState,
            boolean isExplosion) {
        if (shardCount <= 0) return;

        VoronoiShardPrototypePool pool = VoronoiShardPrototypePool.getInstance();
        pool.ensureInitialized();
        JZPhysicsConfig cfg = JZPhysicsConfig.getInstance();
        int cap = Math.max(JZPhysicsConfig.MIN_ACTIVE_SHARDS,
                Math.min(JZPhysicsConfig.MAX_ACTIVE_SHARDS, cfg.fractureMaxActiveShards));

        ThreadLocalRandom rng = ThreadLocalRandom.current();
        MaterialVisual vis = (mat != null) ? mat : MaterialVisual.DEFAULT;
        ShardMaterialProfile matProfile = (profile != null) ? profile : ShardMaterialProfile.DEFAULT_STONE;

        synchronized (simLock) {
            ensureSimulationInitialized();
            if (!originInitialized) {
                originX = Math.floor(blockCenterX) + 0.5;
                originY = Math.floor(blockCenterY) + 0.5;
                originZ = Math.floor(blockCenterZ) + 0.5;
                originInitialized = true;
            }
            if (level == null) {
                ensureHeadlessFloorStatic();
            } else {
                ensureNeighborhoodStaticsAround(level, blockCenterX, blockCenterY, blockCenterZ, 2);
            }

            // Sub-cell jittered stratified distribution inside the 1x1x1 broken block so shards don't overlap identically
            int gridN = Math.max(2, (int) Math.ceil(Math.cbrt(shardCount)));
            double cellStep = 0.78 / gridN;

            for (int i = 0; i < shardCount; i++) {
                VoronoiShardPrototypePool.ShardSlot slot = pool.pickSlotForMorphologies(matProfile.preferredMorphologies);
                VoronoiShardPrototypePool.ShardMeshData mesh = slot.meshData;
                if (mesh == null) continue;

                // Full 5-tier physical size distribution (~3 cm fine crumbs/pebbles -> ~0.85 m large cleaved chunks!)
                int sizeTier;
                float roll = rng.nextFloat();
                if (matProfile.category == ShardMaterialProfile.Category.GRANULAR_SOIL) {
                    sizeTier = (roll < 0.36f) ? 0 : (roll < 0.68f ? 1 : (roll < 0.88f ? 2 : 3));
                } else if (matProfile.category == ShardMaterialProfile.Category.FOLIAGE_LIGHT) {
                    sizeTier = (roll < 0.42f) ? 0 : (roll < 0.80f ? 1 : 2);
                } else {
                    sizeTier = (roll < 0.24f) ? 0 : (roll < 0.52f ? 1 : (roll < 0.76f ? 2 : (roll < 0.92f ? 3 : 4)));
                }

                TypedIndex shapeIdx = getOrBuildBepuHullShape(slot, sizeTier);
                if (shapeIdx == null || !shapeIdx.Exists()) continue;

                float tierScale = VoronoiShardPrototypePool.SIZE_TIER_SCALES[sizeTier];
                Vector3 hullCenter = bepuHullCenterOffsets[slot.slotIndex][sizeTier];
                BodyInertia unitInertia = bepuUnitInertias[slot.slotIndex][sizeTier];

                // Real physical mass from volume * scale^3 * material density (clamped for solver stability)
                float scaledVol = mesh.signedVolume() * tierScale * tierScale * tierScale;
                float massKg = Math.max(0.08f, Math.min(45.0f, scaledVol * matProfile.densityKgPerM3 * 0.045f));
                BodyInertia scaledInertia = scaleInertiaFromUnitMass(unitInertia, massKg);

                // Stratified 3D sub-block spawn point with organic jitter
                int gx = i % gridN;
                int gy = (i / gridN) % gridN;
                int gz = (i / (gridN * gridN)) % gridN;
                double ox = -0.39 + (gx + 0.5) * cellStep + rng.nextDouble(-cellStep * 0.35, cellStep * 0.35);
                double oy = -0.39 + (gy + 0.5) * cellStep + rng.nextDouble(-cellStep * 0.35, cellStep * 0.35);
                double oz = -0.39 + (gz + 0.5) * cellStep + rng.nextDouble(-cellStep * 0.35, cellStep * 0.35);
                double wx = blockCenterX + ox;
                double wy = blockCenterY + oy;
                double wz = blockCenterZ + oz;

                float vx, vy, vz;
                float avx, avy, avz;
                if (isExplosion) {
                    double dx = wx - impulseOriginX;
                    double dy = wy - impulseOriginY;
                    double dz = wz - impulseOriginZ;
                    double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
                    double invD = (dist > 0.08) ? (1.0 / dist) : 1.0;
                    double falloff = Math.max(0.28, 1.45 / (1.0 + dist * 0.32));
                    float invMassBoost = (float) Math.pow(1.0 / Math.max(0.25, massKg), 0.22);
                    float speed = (float) ((7.0 + blastStrength * 2.8) * falloff * invMassBoost * rng.nextDouble(0.65, 1.50));
                    speed = Math.min(MAX_SHARD_SPEED, speed);
                    vx = (float) (dx * invD * speed + rng.nextGaussian() * 2.1);
                    vy = (float) ((dy * invD * 0.72 + 0.52) * speed + rng.nextDouble(1.0, 4.2));
                    vz = (float) (dz * invD * speed + rng.nextGaussian() * 2.1);
                    float spinGain = 9.0f + blastStrength * 2.6f;
                    avx = (float) (rng.nextGaussian() * spinGain);
                    avy = (float) (rng.nextGaussian() * spinGain);
                    avz = (float) (rng.nextGaussian() * spinGain);
                } else {
                    float sizeSpeed = (sizeTier == 0) ? 1.35f : (sizeTier == 1 ? 1.0f : 0.75f);
                    vx = (float) (biasVx + ox * 5.2 * sizeSpeed + rng.nextGaussian() * 1.15 * sizeSpeed);
                    vy = (float) (biasVy + rng.nextDouble(0.4, 2.4) * sizeSpeed);
                    vz = (float) (biasVz + oz * 5.2 * sizeSpeed + rng.nextGaussian() * 1.15 * sizeSpeed);
                    avx = (float) rng.nextDouble(-10.0, 10.0);
                    avy = (float) rng.nextDouble(-10.0, 10.0);
                    avz = (float) rng.nextDouble(-10.0, 10.0);
                }

                // Random unit quaternion orientation
                double u1 = rng.nextDouble();
                double u2 = rng.nextDouble(0.0, Math.PI * 2.0);
                double u3 = rng.nextDouble(0.0, Math.PI * 2.0);
                double sq1 = Math.sqrt(Math.max(0.0, 1.0 - u1));
                double sq2 = Math.sqrt(u1);
                Quaternion initQ = new Quaternion(
                        (float) (sq1 * Math.sin(u2)),
                        (float) (sq1 * Math.cos(u2)),
                        (float) (sq2 * Math.sin(u3)),
                        (float) (sq2 * Math.cos(u3))
                );

                // Evict oldest shard cleanly from BEPU Simulation before exceeding ring-buffer cap
                while (activeShards.size() >= cap) {
                    ShardRigidBody oldest = activeShards.pollFirst();
                    removeShardFromBepu(oldest);
                }

                Vector3 localPos = new Vector3((float) (wx - originX), (float) (wy - originY), (float) (wz - originZ));
                RigidPose pose = new RigidPose(localPos, initQ);
                BodyVelocity vel = new BodyVelocity(new Vector3(vx, vy, vz), new Vector3(avx, avy, avz));
                CollidableDescription collidable = new CollidableDescription(shapeIdx, 0.02f);
                BodyActivityDescription activity = new BodyActivityDescription(0.18f, (byte) 12);

                BodyHandle handle = simulation.Bodies.Add(
                        BodyDescription.CreateDynamic(pose, vel, scaledInertia, collidable, activity));

                float maxLifeJitter = Math.max(0.8f, lifetimeSec * rng.nextFloat(0.78f, 1.25f));
                ShardRigidBody body = new ShardRigidBody(
                        handle,
                        slot.slotIndex,
                        sizeTier,
                        tierScale,
                        hullCenter,
                        vis.textureId(),
                        vis.pbrFlags(),
                        vis.encodedLightSlot(),
                        matProfile.translucent,
                        massKg,
                        matProfile,
                        sourceState,
                        wx, wy, wz,
                        initQ.X, initQ.Y, initQ.Z, initQ.W,
                        maxLifeJitter
                );

                activeShards.addLast(body);
                putBodyHandle(handle.Value, body);
                if (isExplosion) {
                    body.isHotShrapnel = true;
                    body.heatLifeSec = Math.max(0.65f, Math.min(2.4f, 0.55f + blastStrength * 0.18f + rng.nextFloat() * 0.7f));
                    body.smokeTrailCooldown = 0.04f + rng.nextFloat() * 0.06f;
                }
            }
        }
        // Emit realistic fine sand, mineral grit & airborne micro-dust specks (1 mm .. 4 cm!) alongside BEPU macro chunks!
        spawnMicroDustBurst(
                blockCenterX, blockCenterY, blockCenterZ,
                isExplosion ? 18 : 30,
                impulseOriginX, impulseOriginY, impulseOriginZ,
                biasVx, biasVy, biasVz,
                blastStrength, Math.min(3.4f, Math.max(1.4f, lifetimeSec * 0.45f)),
                vis, matProfile, isExplosion);
    }
    // Cached world terrain BEPU statics keyed by BlockPos.asLong()
    private final Map<Long, WorldBlockStatic> worldStaticsByBlock = new HashMap<>(2048);
    private final ConcurrentHashMap<Integer, Long> staticBlockPosByHandle = new ConcurrentHashMap<>(2048);
    // Kinematic entity proxy colliders (player + nearby mobs)
    private final Map<Integer, KinematicEntityProxy> entityProxiesById = new HashMap<>(64);
    private final ConcurrentHashMap<Integer, Integer> entityIdByKinematicHandle = new ConcurrentHashMap<>(64);
    // Lock-free contact events drained on client thread (audio, secondary block breaking, entity push)
    private final ConcurrentLinkedQueue<ImpactEvent> pendingImpactEvents = new ConcurrentLinkedQueue<>();
    // Short-lived deduplication map preventing explosion finalizeExplosion + setBlock(AIR) double-fractures
    private final ConcurrentHashMap<Long, Long> recentExplosionBlockNs = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, Long> recentSecondaryBreakNs = new ConcurrentHashMap<>();
    private BufferPool bepuPool;
    private Simulation simulation;
    private FractureNarrowPhaseCallbacks narrowCallbacks;
    private FracturePoseIntegrator poseCallbacks;
    private TypedIndex sharedUnitCubeShape = new TypedIndex();
    private StaticHandle headlessFloorHandle = null;
    private TypedIndex headlessFloorShape = new TypedIndex();
    // FP64 world anchor keeping BEPU FP32 precision exact anywhere in the Minecraft world
    private double originX = 0.0;
    private double originY = 0.0;
    private double originZ = 0.0;
    private boolean originInitialized = false;

    private float stepAccumulatorSec = 0.0f;
    private long lastTickNanos = 0L;
    private long simStepCounter = 0L;
    private volatile float cachedWindX = 0.0f;
    private volatile float cachedWindZ = 0.0f;

    private BlockFractureManager() {
        ensureSimulationInitialized();
    }

    public static BlockFractureManager getInstance() {
        return INSTANCE;
    }

    private static BodyInertia scaleInertiaFromUnitMass(BodyInertia unitInertia, float massKg) {
        float invScale = 1.0f / Math.max(0.05f, massKg);
        BodyInertia out = new BodyInertia();
        out.InverseMass = unitInertia.InverseMass * invScale;
        out.InverseInertiaTensor.XX = unitInertia.InverseInertiaTensor.XX * invScale;
        out.InverseInertiaTensor.YX = unitInertia.InverseInertiaTensor.YX * invScale;
        out.InverseInertiaTensor.YY = unitInertia.InverseInertiaTensor.YY * invScale;
        out.InverseInertiaTensor.ZX = unitInertia.InverseInertiaTensor.ZX * invScale;
        out.InverseInertiaTensor.ZY = unitInertia.InverseInertiaTensor.ZY * invScale;
        out.InverseInertiaTensor.ZZ = unitInertia.InverseInertiaTensor.ZZ * invScale;
        return out;
    }

    private static MaterialVisual resolveVisual(Level level, BlockPos pos, BlockState state, ShardMaterialProfile profile) {
        try {
            VulkanPbrMaterialManager pbr = VulkanPbrMaterialManager.getInstance();
            VulkanPbrMaterialManager.ResolvedBlockFace face = pbr.resolveBlockStateFaceMaterial(state, Direction.NORTH);
            if (face.faceSlice() <= 0) {
                face = pbr.resolveBlockStateFaceMaterial(state, Direction.UP);
            }
            int texId = face.faceSlice();
            int facePbrFlags = face.pbrFlags() & 0xFFFF;
            if (texId <= 0) {
                try {
                    texId = Minecraft.getInstance().getModelManager()
                            .getAtlas(net.minecraft.client.renderer.texture.TextureAtlas.LOCATION_BLOCKS).getId();
                } catch (Throwable ignored2) {
                    texId = 0;
                }
                facePbrFlags &= ~VulkanPbrMaterialManager.PBR_FLAG_HAS_5CH_ARRAY;
            }
            int blockL = profile.emissive ? 240 : Math.min(240, level.getBrightness(LightLayer.BLOCK, pos) * 16);
            int skyL = Math.min(240, level.getBrightness(LightLayer.SKY, pos) * 16);
            int packedLight16 = (blockL & 0xFF) | ((skyL & 0xFF) << 8);
            int flags = facePbrFlags
                    | VulkanPbrMaterialManager.PBR_FLAG_IS_ENTITY_PART
                    | (profile.translucent ? VulkanPbrMaterialManager.PBR_FLAG_TRANSLUCENT : 0)
                    | (profile.emissive ? VulkanPbrMaterialManager.PBR_FLAG_EMISSIVE : 0)
                    | ((face.sharedPhysicsSlice() & 0xFFFF) << 16);
            return new MaterialVisual(texId, flags, -(packedLight16 + 2));
        } catch (Throwable ignored) {
            return MaterialVisual.DEFAULT;
        }
    }

    private static boolean isFracturableBlock(BlockState state) {
        if (state == null || state.isAir()) return false;
        if (state.is(Blocks.BEDROCK) || state.is(Blocks.BARRIER) || state.is(Blocks.FIRE) || state.is(Blocks.SOUL_FIRE)) {
            return false;
        }
        if (!state.getFluidState().isEmpty() && !state.blocksMotion()) {
            return false;
        }
        // Allow solid blocks AND foliage/leaves/glass/flowers so leaves release fluttering leaf chips
        return state.blocksMotion() || ShardMaterialProfile.isFragileToMomentumImpact(state);
    }

    public BufferPool getBepuPool() {
        synchronized (simLock) {
            ensureSimulationInitialized();
            return bepuPool;
        }
    }

    public Simulation getSimulation() {
        synchronized (simLock) {
            ensureSimulationInitialized();
            return simulation;
        }
    }

    private void ensureSimulationInitialized() {
        if (simulation != null) {
            return;
        }
        this.bepuPool = new BufferPool(131072, 16);
        this.narrowCallbacks = new FractureNarrowPhaseCallbacks();
        this.poseCallbacks = new FracturePoseIntegrator();
        this.simulation = Simulation.Create(
                bepuPool,
                narrowCallbacks,
                poseCallbacks,
                new SolveDescription(3, 1)
        );
        this.sharedUnitCubeShape = simulation.Shapes.Add(new Box(1.0f, 1.0f, 1.0f));
    }

    /**
     * Called when a block is removed or changed in the world: drops its BEPU static immediately and
     * wakes any resting shards above/around it so piles collapse naturally into the mined hole.
     */
    public void invalidateWorldStatic(BlockPos pos) {
        if (pos == null) return;
        long key = pos.asLong();
        synchronized (simLock) {
            WorldBlockStatic removed = worldStaticsByBlock.remove(key);
            if (removed != null && simulation != null) {
                for (StaticHandle sh : removed.handles()) {
                    staticBlockPosByHandle.remove(sh.Value);
                    if (simulation.Statics.StaticExists(sh)) {
                        simulation.Statics.Remove(sh);
                    }
                }
                for (TypedIndex cs : removed.customShapes()) {
                    if (cs != null && cs.Exists()) {
                        try {
                            simulation.Shapes.RemoveAndDispose(cs, bepuPool);
                        } catch (Throwable ignored) {
                        }
                    }
                }
                // Awaken nearby resting shards so rubble piled on this block falls cleanly!
                double bx = pos.getX() + 0.5;
                double by = pos.getY() + 0.5;
                double bz = pos.getZ() + 0.5;
                for (ShardRigidBody b : activeShards) {
                    double dx = b.posX - bx, dy = b.posY - by, dz = b.posZ - bz;
                    if (dx * dx + dy * dy + dz * dz < 6.25 && simulation.Bodies.BodyExists(b.bodyHandle)) {
                        simulation.Awakener.AwakenBody(b.bodyHandle);
                    }
                }
            }
        }
    }

    /**
     * Called when a block is broken by hand (or non-explosion removal) on the client.
     */
    public void onBlockBrokenByHand(Level level, BlockPos pos, BlockState brokenState) {
        if (level == null || !level.isClientSide() || pos == null || !isFracturableBlock(brokenState)) {
            return;
        }
        invalidateWorldStatic(pos);

        JZPhysicsConfig cfg = JZPhysicsConfig.getInstance();
        if (!cfg.blockFractureEnabled) {
            return;
        }
        long key = pos.asLong();
        Long expNs = recentExplosionBlockNs.get(key);
        if (expNs != null && (System.nanoTime() - expNs) < 1_500_000_000L) {
            return;
        }

        // Distance culling for high FPS
        Minecraft mc = Minecraft.getInstance();
        double maxDist = cfg.fractureMaxRenderDistance;
        Vec3 playerLook = null;
        if (mc != null && mc.player != null) {
            double dSq = mc.player.distanceToSqr(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5);
            if (dSq > maxDist * maxDist) {
                return;
            }
            if (dSq < 81.0) {
                playerLook = mc.player.getLookAngle();
            }
        }

        ShardMaterialProfile matProfile = ShardMaterialProfile.classify(level, pos, brokenState);

        // Emit a real 3D OpenVKL volumetric mineral dust puff matched to the broken block's color!
        OpenVklAtmosphereEngine.getInstance().spawnBlockBreakDust(
                pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5,
                matProfile.dustR, matProfile.dustG, matProfile.dustB,
                matProfile.dustOpacity,
                matProfile.emissive
        );

        ThreadLocalRandom rng = ThreadLocalRandom.current();
        int baseCount = Math.max(JZPhysicsConfig.MIN_SHARDS_PER_BLOCK,
                Math.min(JZPhysicsConfig.MAX_SHARDS_PER_BLOCK, cfg.fractureShardsPerBlock));
        int scaledCount = Math.max(4, Math.round(baseCount * matProfile.countMultiplier) + rng.nextInt(-2, 3));
        MaterialVisual vis = resolveVisual(level, pos, brokenState, matProfile);

        // Bias ejection opposite player look direction (towards & outward from the struck face)
        double biasX = (playerLook != null) ? (-playerLook.x * 2.4) : 0.0;
        double biasY = (playerLook != null) ? (Math.max(-0.4, -playerLook.y * 1.4) + 1.35) : 1.5;
        double biasZ = (playerLook != null) ? (-playerLook.z * 2.4) : 0.0;

        spawnBlockShardsInternal(
                level,
                pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5,
                scaledCount,
                pos.getX() + 0.5, pos.getY() + 0.35, pos.getZ() + 0.5,
                biasX, biasY, biasZ,
                0.0f,
                cfg.fractureHandLifetimeSec,
                vis,
                matProfile,
                brokenState,
                false
        );
    }

    /**
     * Called on explosion detonation for ALL explosion sources (TNT, Creeper, Wither, Crystal, Bed, etc.).
     */
    public void onExplosionDetonated(
            Level level,
            double blastX, double blastY, double blastZ,
            float explosionRadius,
            List<BlockPos> toBlow) {
        if (level == null || !level.isClientSide() || toBlow == null || toBlow.isEmpty()) {
            return;
        }
        JZPhysicsConfig cfg = JZPhysicsConfig.getInstance();
        if (!cfg.blockFractureEnabled) {
            return;
        }

        Minecraft mc = Minecraft.getInstance();
        double maxDist = Math.max(64.0, cfg.fractureMaxRenderDistance * 1.35);
        if (mc != null && mc.player != null
                && mc.player.distanceToSqr(blastX, blastY, blastZ) > maxDist * maxDist) {
            return;
        }

        long nowNs = System.nanoTime();
        if (recentExplosionBlockNs.size() > 2048) {
            recentExplosionBlockNs.entrySet().removeIf(e -> (nowNs - e.getValue()) > 2_000_000_000L);
        }

        ThreadLocalRandom rng = ThreadLocalRandom.current();
        int totalBlocks = toBlow.size();
        int baseShardsPerBlock = Math.max(6, Math.min(JZPhysicsConfig.MAX_SHARDS_PER_BLOCK,
                Math.round(cfg.fractureShardsPerBlock * 0.75f)));
        int shardBudget = Math.min(cfg.fractureMaxActiveShards, MAX_EXPLOSION_SHARD_BLOCKS_PER_BLAST * baseShardsPerBlock);
        int spawnedForExplosion = 0;

        float forceScale = cfg.explosionForceScale;
        float lifeSec = cfg.fractureExplosionLifetimeSec;
        float stepStride = (totalBlocks > MAX_EXPLOSION_SHARD_BLOCKS_PER_BLAST)
                ? (totalBlocks / (float) MAX_EXPLOSION_SHARD_BLOCKS_PER_BLAST)
                : 1.0f;

        float cursor = 0.0f;
        for (int i = 0; i < totalBlocks; i++) {
            BlockPos pos = toBlow.get(i);
            if (pos == null) continue;
            recentExplosionBlockNs.put(pos.asLong(), nowNs);
            invalidateWorldStatic(pos);

            if (i < (int) cursor || spawnedForExplosion >= shardBudget) {
                continue;
            }
            cursor += stepStride;

            BlockState state = level.getBlockState(pos);
            if (!isFracturableBlock(state)) {
                continue;
            }

            ShardMaterialProfile matProfile = ShardMaterialProfile.classify(level, pos, state);
            int want = Math.max(3, Math.round(baseShardsPerBlock * matProfile.countMultiplier) + rng.nextInt(-1, 3));
            int blockShards = Math.min(want, shardBudget - spawnedForExplosion);
            MaterialVisual vis = resolveVisual(level, pos, state, matProfile);

            spawnBlockShardsInternal(
                    level,
                    pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5,
                    blockShards,
                    blastX, blastY, blastZ,
                    0.0, 0.0, 0.0,
                    Math.max(2.5f, explosionRadius) * forceScale,
                    lifeSec,
                    vis,
                    matProfile,
                    state,
                    true
            );
            spawnedForExplosion += blockShards;
        }
    }

    /**
     * Public headless-safe shard spawn API (used by runtime + automated BEPU physics verification).
     */
    public void spawnBlockShards(
            double blockCenterX, double blockCenterY, double blockCenterZ,
            int shardCount,
            double impulseOriginX, double impulseOriginY, double impulseOriginZ,
            float blastStrength,
            float lifetimeSec,
            MaterialVisual mat,
            boolean isExplosion) {
        spawnBlockShardsInternal(
                null,
                blockCenterX, blockCenterY, blockCenterZ,
                shardCount,
                impulseOriginX, impulseOriginY, impulseOriginZ,
                0.0, 0.0, 0.0,
                blastStrength,
                lifetimeSec,
                mat,
                ShardMaterialProfile.DEFAULT_STONE,
                null,
                isExplosion
        );
    }

    private void spawnMicroDustBurst(
            double cx, double cy, double cz,
            int count,
            double impX, double impY, double impZ,
            double biasVx, double biasVy, double biasVz,
            float blastStrength, float lifeSec,
            MaterialVisual vis, ShardMaterialProfile profile, boolean isExplosion) {
        if (count <= 0) return;
        VoronoiShardPrototypePool pool = VoronoiShardPrototypePool.getInstance();
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        synchronized (simLock) {
            for (int i = 0; i < count; i++) {
                while (activeMicroDust.size() >= MAX_MICRO_DUST_SPECKS) {
                    activeMicroDust.pollFirst();
                }
                MicroDustSpeck d = new MicroDustSpeck();
                double ox = rng.nextDouble(-0.46, 0.46);
                double oy = rng.nextDouble(-0.46, 0.46);
                double oz = rng.nextDouble(-0.46, 0.46);
                d.x = d.prevX = cx + ox;
                d.y = d.prevY = cy + oy;
                d.z = d.prevZ = cz + oz;

                // Log-uniform scale across ~1 mm (0.0045) -> ~4 cm (0.088): dust powder, sand grains & micro mineral chips!
                float uScale = rng.nextFloat();
                d.scale = (float) (0.0045 * Math.pow(19.5, uScale));
                // Lighter dust specks experience strong Stokes air drag and float/swirl longer; heavier sand falls faster
                d.drag = (d.scale < 0.018f) ? (3.2f + rng.nextFloat() * 2.4f) : (0.9f + rng.nextFloat() * 1.1f);

                double dx = d.x - impX, dy = d.y - impY, dz = d.z - impZ;
                double dLen = Math.max(0.12, Math.sqrt(dx * dx + dy * dy + dz * dz));
                float radialSpd = isExplosion
                        ? (2.5f + blastStrength * 0.45f + rng.nextFloat() * 3.8f)
                        : (0.85f + rng.nextFloat() * 2.4f);
                d.vx = (float) ((dx / dLen) * radialSpd + biasVx * 0.65 + rng.nextGaussian() * 0.85);
                d.vy = (float) ((dy / dLen) * radialSpd * 0.65 + biasVy * 0.55 + 0.65 + rng.nextFloat() * 1.8);
                d.vz = (float) ((dz / dLen) * radialSpd + biasVz * 0.65 + rng.nextGaussian() * 0.85);
                d.rotX = rng.nextFloat() * 6.283185f;
                d.rotY = rng.nextFloat() * 6.283185f;
                d.rotZ = rng.nextFloat() * 6.283185f;
                d.avx = (float) rng.nextGaussian() * 7.5f;
                d.avy = (float) rng.nextGaussian() * 7.5f;
                d.avz = (float) rng.nextGaussian() * 7.5f;
                d.ageSec = 0.0f;
                d.maxLifeSec = lifeSec * (0.65f + rng.nextFloat() * 0.70f);
                VoronoiShardPrototypePool.ShardSlot slot = pool.pickSlotForMorphologies(profile.preferredMorphologies);
                d.prototypeSlot = slot.slotIndex;
                d.textureId = vis.textureId();
                d.pbrFlags = vis.pbrFlags();
                d.encodedLightSlot = vis.encodedLightSlot();
                d.translucent = profile.translucent;
                activeMicroDust.addLast(d);
            }
        }
    }

    private void stepMicroDustSpecks(Level level, float dt) {
        if (activeMicroDust.isEmpty()) return;
        float wX = cachedWindX;
        float wZ = cachedWindZ;
        var it = activeMicroDust.iterator();
        while (it.hasNext()) {
            MicroDustSpeck d = it.next();
            d.ageSec += dt;
            if (d.ageSec >= d.maxLifeSec) {
                it.remove();
                continue;
            }
            d.prevX = d.x;
            d.prevY = d.y;
            d.prevZ = d.z;
            float effGrav = (d.scale < 0.015f) ? (GRAVITY_MPS2 * 0.18f) : ((d.scale < 0.032f) ? (GRAVITY_MPS2 * 0.55f) : GRAVITY_MPS2);
            float damp = Math.max(0.0f, 1.0f - d.drag * dt);
            d.vx = d.vx * damp + (wX * 0.65f) * (1.0f - damp);
            d.vz = d.vz * damp + (wZ * 0.65f) * (1.0f - damp);
            d.vy = (d.vy + effGrav * dt) * Math.max(0.0f, 1.0f - d.drag * 0.45f * dt);

            double nx = d.x + d.vx * dt;
            double ny = d.y + d.vy * dt;
            double nz = d.z + d.vz * dt;
            if (level != null) {
                BlockPos bp = BlockPos.containing(nx, ny - d.scale * 0.5, nz);
                if (level.getBlockState(bp).blocksMotion()) {
                    ny = Math.floor(ny) + d.scale * 0.45;
                    d.vy = Math.abs(d.vy) > 1.2f ? (-d.vy * 0.22f) : 0.0f;
                    d.vx *= 0.45f;
                    d.vz *= 0.45f;
                    d.avx *= 0.35f;
                    d.avy *= 0.35f;
                    d.avz *= 0.35f;
                }
            }
            d.x = nx;
            d.y = ny;
            d.z = nz;
            d.rotX += d.avx * dt;
            d.rotY += d.avy * dt;
            d.rotZ += d.avz * dt;
        }
    }

    private void stepFixedBepu(Level level, float dt) {
        synchronized (simLock) {
            stepMicroDustSpecks(level, dt);
            if (activeShards.isEmpty() || simulation == null) {
                return;
            }
            simStepCounter++;
            maybeShiftOrigin(level);

            // 1. Age shards, snapshot previous poses, count awake bodies, and sync nearby terrain statics
            int staticSyncBudget = MAX_STATIC_SYNCS_PER_STEP;
            int awakeCount = 0;
            var it = activeShards.iterator();
            while (it.hasNext()) {
                ShardRigidBody b = it.next();
                b.ageSec += dt;
                if (b.ageSec >= b.maxLifetimeSec || !simulation.Bodies.BodyExists(b.bodyHandle)) {
                    it.remove();
                    removeShardFromBepu(b);
                    continue;
                }
                b.prevX = b.posX;
                b.prevY = b.posY;
                b.prevZ = b.posZ;
                b.prevQx = b.qx;
                b.prevQy = b.qy;
                b.prevQz = b.qz;
                b.prevQw = b.qw;

                BodyReference ref = simulation.Bodies.GetBodyReference(b.bodyHandle);
                if (ref.Awake()) {
                    awakeCount++;
                    // Emit comet-like trailing soot/ember puffs behind fast-moving hot explosion shrapnel!
                    if (b.isHotShrapnel && b.ageSec < b.heatLifeSec) {
                        b.smokeTrailCooldown -= dt;
                        if (b.smokeTrailCooldown <= 0.0f) {
                            double spd2 = (b.posX - b.prevX) * (b.posX - b.prevX)
                                    + (b.posY - b.prevY) * (b.posY - b.prevY)
                                    + (b.posZ - b.prevZ) * (b.posZ - b.prevZ);
                            if (spd2 > 0.0025) {
                                float heat01 = Math.max(0.0f, 1.0f - b.ageSec / b.heatLifeSec);
                                OpenVklAtmosphereEngine.getInstance().spawnShrapnelTrailSmoke(b.posX, b.posY, b.posZ, heat01);
                            }
                            b.smokeTrailCooldown = 0.085f + (float) net.chiretallyn.jing_zero.hardware.HardwareTrng.nextDouble01() * 0.05f;
                        }
                    }
                    if (level != null && staticSyncBudget > 0) {
                        int nbx = (int) Math.floor(b.posX);
                        int nby = (int) Math.floor(b.posY);
                        int nbz = (int) Math.floor(b.posZ);
                        if (nbx != b.lastSyncBx || nby != b.lastSyncBy || nbz != b.lastSyncBz) {
                            b.lastSyncBx = nbx;
                            b.lastSyncBy = nby;
                            b.lastSyncBz = nbz;
                            ensureNeighborhoodStaticsAround(level, b.posX, b.posY, b.posZ, 1);
                            staticSyncBudget--;
                        }
                    }
                }
            }

            if (activeShards.isEmpty() || awakeCount == 0) {
                return;
            }

            if (level != null) {
                syncKinematicEntities(level);
                if ((simStepCounter & 31L) == 0L) {
                    pruneStaleWorldStatics();
                }
            } else {
                ensureHeadlessFloorStatic();
            }

            // 2. Step REAL BEPUphysics v2 Simulation:
            //    For <= 128 awake shards (normal mining & small blasts), run single-threaded (~0.15ms) with NULL dispatcher
            //    so the Main Render Thread NEVER stalls waiting for TBB worker threads busy with Distant Horizons!
            //    For huge explosions (> 128 awake shards), fan out across Intel oneTBB!
            long frStepStart = System.nanoTime();
            net.chiretallyn.bepu.utilities.IThreadDispatcher bepuDisp = (awakeCount > 128)
                    ? net.chiretallyn.bepu.utilities.TbbThreadDispatcher.getDefault()
                    : null;
            simulation.Timestep(dt, bepuDisp);
            long frStepNs = System.nanoTime() - frStepStart;
            net.chiretallyn.jing_zero.profile.JzFrameProfiler.getInstance().recordSpan(
                    net.chiretallyn.jing_zero.profile.JzFrameProfiler.SLOT_FRACTURE, frStepStart);
            if (frStepNs > 25_000_000L) {
                org.apache.logging.log4j.LogManager.getLogger("JingZero-Fracture").warn(
                        "[BlockFractureManager] Slow BEPU step: {} ms (active={}, awake={}, statics={})",
                        String.format(java.util.Locale.ROOT, "%.1f", frStepNs * 1e-6),
                        activeShards.size(), awakeCount, worldStaticsByBlock.size());
            }

            // 3. Read updated BEPU rigid-body poses back into world FP64 state
            for (ShardRigidBody b : activeShards) {
                if (!simulation.Bodies.BodyExists(b.bodyHandle)) continue;
                BodyReference ref = simulation.Bodies.GetBodyReference(b.bodyHandle);
                RigidPose pose = ref.Pose();
                if (!Float.isFinite(pose.Position.X) || !Float.isFinite(pose.Position.Y) || !Float.isFinite(pose.Position.Z)) {
                    continue;
                }
                b.posX = originX + pose.Position.X;
                b.posY = originY + pose.Position.Y;
                b.posZ = originZ + pose.Position.Z;
                b.qx = pose.Orientation.X;
                b.qy = pose.Orientation.Y;
                b.qz = pose.Orientation.Z;
                b.qw = pose.Orientation.W;
            }
        }
    }

    private TypedIndex getOrBuildBepuHullShape(VoronoiShardPrototypePool.ShardSlot slot, int sizeTier) {
        int sIdx = slot.slotIndex;
        if (cachedSlotVersions[sIdx] != slot.meshVersion) {
            // Note: leave existing shapes alive until pool shutdown if bodies still reference them,
            // or lazily build for the current slot generation when empty
            if (bepuHullShapes[sIdx][sizeTier] != null && bepuHullShapes[sIdx][sizeTier].Exists()) {
                return bepuHullShapes[sIdx][sizeTier];
            }
        }
        TypedIndex existing = bepuHullShapes[sIdx][sizeTier];
        if (existing != null && existing.Exists()) {
            return existing;
        }
        VoronoiShardPrototypePool.ShardMeshData mesh = slot.meshData;
        if (mesh == null) return new TypedIndex();

        float scale = VoronoiShardPrototypePool.SIZE_TIER_SCALES[sizeTier];
        Vector3 outCenter = new Vector3();
        ConvexHull hull = mesh.createScaledBepuConvexHull(bepuPool, scale, outCenter);
        BodyInertia unitInertia = hull.ComputeInertia(1.0f);
        TypedIndex shapeIdx = simulation.Shapes.Add(hull);

        bepuHullShapes[sIdx][sizeTier] = shapeIdx;
        bepuUnitInertias[sIdx][sizeTier] = unitInertia;
        bepuHullCenterOffsets[sIdx][sizeTier] = outCenter;
        cachedSlotVersions[sIdx] = slot.meshVersion;
        return shapeIdx;
    }

    private void removeShardFromBepu(ShardRigidBody body) {
        if (body == null) return;
        putBodyHandle(body.bodyHandle.Value, null);
        if (simulation != null && simulation.Bodies.BodyExists(body.bodyHandle)) {
            simulation.Bodies.Remove(body.bodyHandle);
        }
    }

    private void ensureHeadlessFloorStatic() {
        if (headlessFloorHandle != null && simulation.Statics.StaticExists(headlessFloorHandle)) {
            return;
        }
        Box floorBox = new Box(240.0f, 2.0f, 240.0f);
        headlessFloorShape = simulation.Shapes.Add(floorBox);
        // Top surface sits at exact world Y = 0.0 -> local Y = -originY -> center Y = -1.0f - originY
        RigidPose pose = new RigidPose(new Vector3(0.0f, (float) (-1.0 - originY), 0.0f), Quaternion.Identity());
        headlessFloorHandle = simulation.Statics.Add(new StaticDescription(pose, headlessFloorShape));
    }

    private void ensureNeighborhoodStaticsAround(Level level, double wx, double wy, double wz, int radiusBlocks) {
        if (level == null || simulation == null) return;
        int cx = (int) Math.floor(wx);
        int cy = (int) Math.floor(wy);
        int cz = (int) Math.floor(wz);
        BlockPos.MutableBlockPos mPos = scratchStaticPos;
        BlockGetter getter = level;
        long step = simStepCounter;

        for (int by = cy - radiusBlocks; by <= cy + 1; by++) {
            for (int bz = cz - radiusBlocks; bz <= cz + radiusBlocks; bz++) {
                for (int bx = cx - radiusBlocks; bx <= cx + radiusBlocks; bx++) {
                    mPos.set(bx, by, bz);
                    long key = mPos.asLong();
                    WorldBlockStatic existing = worldStaticsByBlock.get(key);
                    if (existing != null) {
                        existing.lastSeenStep = step;
                        continue;
                    }
                    int airSlot = (int) ((key ^ (key >>> 32)) * 0x9E3779B9L) & AIR_CACHE_MASK;
                    if (recentAirKeys[airSlot] == key && (step - recentAirSteps[airSlot]) < 24L) {
                        continue;
                    }
                    BlockState st = level.getBlockState(mPos);
                    if (st.isAir() || !st.blocksMotion()) {
                        recentAirKeys[airSlot] = key;
                        recentAirSteps[airSlot] = step;
                        continue;
                    }
                    VoxelShape shape = st.getCollisionShape(getter, mPos);
                    if (shape.isEmpty()) {
                        recentAirKeys[airSlot] = key;
                        recentAirSteps[airSlot] = step;
                        continue;
                    }

                    List<AABB> boxes = shape.toAabbs();
                    List<StaticHandle> createdHandles = new ArrayList<>(boxes.size());
                    List<TypedIndex> createdCustomShapes = new ArrayList<>(1);

                    for (int k = 0; k < boxes.size(); k++) {
                        AABB box = boxes.get(k);
                        double sizeX = box.maxX - box.minX;
                        double sizeY = box.maxY - box.minY;
                        double sizeZ = box.maxZ - box.minZ;
                        if (sizeX < 0.01 || sizeY < 0.01 || sizeZ < 0.01) continue;

                        double midX = bx + (box.minX + box.maxX) * 0.5;
                        double midY = by + (box.minY + box.maxY) * 0.5;
                        double midZ = bz + (box.minZ + box.maxZ) * 0.5;
                        RigidPose pose = new RigidPose(
                                new Vector3((float) (midX - originX), (float) (midY - originY), (float) (midZ - originZ)),
                                Quaternion.Identity()
                        );

                        boolean isUnitCube = Math.abs(sizeX - 1.0) < 1e-3 && Math.abs(sizeY - 1.0) < 1e-3 && Math.abs(sizeZ - 1.0) < 1e-3;
                        TypedIndex shapeIdx;
                        if (isUnitCube) {
                            shapeIdx = sharedUnitCubeShape;
                        } else {
                            shapeIdx = simulation.Shapes.Add(new Box((float) sizeX, (float) sizeY, (float) sizeZ));
                            createdCustomShapes.add(shapeIdx);
                        }
                        StaticHandle sh = simulation.Statics.AddWithoutAwakeningBodies(new StaticDescription(pose, shapeIdx));
                        createdHandles.add(sh);
                        staticBlockPosByHandle.put(sh.Value, key);
                    }
                    if (!createdHandles.isEmpty()) {
                        worldStaticsByBlock.put(key, new WorldBlockStatic(key, createdHandles, createdCustomShapes, step));
                    }
                }
            }
        }
    }

    private void syncKinematicEntities(Level level) {
        if (level == null || simulation == null || activeShards.isEmpty()) {
            return;
        }
        // Compute tight bounding box around active shards to avoid scanning distant entities
        double minX = Double.POSITIVE_INFINITY, minY = Double.POSITIVE_INFINITY, minZ = Double.POSITIVE_INFINITY;
        double maxX = Double.NEGATIVE_INFINITY, maxY = Double.NEGATIVE_INFINITY, maxZ = Double.NEGATIVE_INFINITY;
        for (ShardRigidBody b : activeShards) {
            if (b.posX < minX) minX = b.posX;
            if (b.posY < minY) minY = b.posY;
            if (b.posZ < minZ) minZ = b.posZ;
            if (b.posX > maxX) maxX = b.posX;
            if (b.posY > maxY) maxY = b.posY;
            if (b.posZ > maxZ) maxZ = b.posZ;
        }
        if (!Double.isFinite(minX)) return;
        AABB queryBox = new AABB(minX - 2.0, minY - 2.0, minZ - 2.0, maxX + 2.0, maxY + 2.0, maxZ + 2.0);
        List<Entity> entities = level.getEntities((Entity) null, queryBox, e -> e instanceof LivingEntity && e.isAlive());

        for (Entity e : entities) {
            AABB ebb = e.getBoundingBox();
            float bw = Math.max(0.25f, (float) (ebb.maxX - ebb.minX));
            float bh = Math.max(0.25f, (float) (ebb.maxY - ebb.minY));
            float bd = Math.max(0.25f, (float) (ebb.maxZ - ebb.minZ));
            double cx = (ebb.minX + ebb.maxX) * 0.5;
            double cy = (ebb.minY + ebb.maxY) * 0.5;
            double cz = (ebb.minZ + ebb.maxZ) * 0.5;
            Vec3 dm = e.getDeltaMovement();
            Vector3 localPos = new Vector3((float) (cx - originX), (float) (cy - originY), (float) (cz - originZ));
            BodyVelocity kVel = new BodyVelocity(
                    new Vector3((float) (dm.x * 20.0), (float) (dm.y * 20.0), (float) (dm.z * 20.0)),
                    Vector3.Zero()
            );

            int eid = e.getId();
            KinematicEntityProxy proxy = entityProxiesById.get(eid);
            if (proxy == null || !simulation.Bodies.BodyExists(proxy.handle)) {
                TypedIndex shape = simulation.Shapes.Add(new Box(bw, bh, bd));
                BodyHandle kh = simulation.Bodies.Add(BodyDescription.CreateKinematic(
                        new RigidPose(localPos, Quaternion.Identity()),
                        kVel,
                        new CollidableDescription(shape, 0.05f),
                        new BodyActivityDescription(-1.0f)
                ));
                proxy = new KinematicEntityProxy(eid, kh, shape, bw * 0.5f, bh * 0.5f, simStepCounter);
                entityProxiesById.put(eid, proxy);
                entityIdByKinematicHandle.put(kh.Value, eid);
            } else {
                BodyReference ref = simulation.Bodies.GetBodyReference(proxy.handle);
                ref.setPose(new RigidPose(localPos, Quaternion.Identity()));
                ref.setVelocity(kVel);
                if (!ref.Awake()) {
                    simulation.Awakener.AwakenBody(proxy.handle);
                }
                proxy.lastSeenStep = simStepCounter;
            }
        }

        // Prune stale entity proxies
        var it = entityProxiesById.entrySet().iterator();
        while (it.hasNext()) {
            KinematicEntityProxy p = it.next().getValue();
            if (simStepCounter - p.lastSeenStep > 10) {
                entityIdByKinematicHandle.remove(p.handle.Value);
                if (simulation.Bodies.BodyExists(p.handle)) {
                    simulation.Bodies.Remove(p.handle);
                }
                if (p.shapeIndex != null && p.shapeIndex.Exists()) {
                    try {
                        simulation.Shapes.RemoveAndDispose(p.shapeIndex, bepuPool);
                    } catch (Throwable ignored) {
                    }
                }
                it.remove();
            }
        }
    }

    private void pruneStaleWorldStatics() {
        if (worldStaticsByBlock.size() < 256) return;
        var it = worldStaticsByBlock.entrySet().iterator();
        while (it.hasNext()) {
            WorldBlockStatic ws = it.next().getValue();
            if (simStepCounter - ws.lastSeenStep > 90) {
                for (StaticHandle sh : ws.handles()) {
                    staticBlockPosByHandle.remove(sh.Value);
                    if (simulation.Statics.StaticExists(sh)) {
                        simulation.Statics.Remove(sh);
                    }
                }
                for (TypedIndex cs : ws.customShapes()) {
                    if (cs != null && cs.Exists()) {
                        try {
                            simulation.Shapes.RemoveAndDispose(cs, bepuPool);
                        } catch (Throwable ignored) {
                        }
                    }
                }
                it.remove();
            }
        }
    }

    private void maybeShiftOrigin(Level level) {
        if (activeShards.isEmpty()) {
            originInitialized = false;
            return;
        }
        ShardRigidBody first = activeShards.peekFirst();
        if (first == null) return;
        double dx = first.posX - originX;
        double dy = first.posY - originY;
        double dz = first.posZ - originZ;
        if (Math.abs(dx) < ORIGIN_SHIFT_DIST && Math.abs(dy) < ORIGIN_SHIFT_DIST && Math.abs(dz) < ORIGIN_SHIFT_DIST) {
            return;
        }
        double newOx = Math.floor(first.posX) + 0.5;
        double newOy = Math.floor(first.posY) + 0.5;
        double newOz = Math.floor(first.posZ) + 0.5;
        float shiftX = (float) (originX - newOx);
        float shiftY = (float) (originY - newOy);
        float shiftZ = (float) (originZ - newOz);
        originX = newOx;
        originY = newOy;
        originZ = newOz;

        for (ShardRigidBody b : activeShards) {
            if (simulation.Bodies.BodyExists(b.bodyHandle)) {
                BodyReference ref = simulation.Bodies.GetBodyReference(b.bodyHandle);
                RigidPose p = ref.Pose();
                ref.setPose(new RigidPose(new Vector3(p.Position.X + shiftX, p.Position.Y + shiftY, p.Position.Z + shiftZ), p.Orientation));
            }
        }
        // Clear cached world statics so they re-sync cleanly around the new FP64 anchor
        clearWorldStaticsInternal();
        if (level == null && headlessFloorHandle != null) {
            if (simulation.Statics.StaticExists(headlessFloorHandle)) {
                simulation.Statics.Remove(headlessFloorHandle);
            }
            headlessFloorHandle = null;
            ensureHeadlessFloorStatic();
        }
    }

    private void clearWorldStaticsInternal() {
        if (simulation != null) {
            for (WorldBlockStatic ws : worldStaticsByBlock.values()) {
                for (StaticHandle sh : ws.handles()) {
                    if (simulation.Statics.StaticExists(sh)) {
                        simulation.Statics.Remove(sh);
                    }
                }
                for (TypedIndex cs : ws.customShapes()) {
                    if (cs != null && cs.Exists()) {
                        try {
                            simulation.Shapes.RemoveAndDispose(cs, bepuPool);
                        } catch (Throwable ignored) {
                        }
                    }
                }
            }
        }
        worldStaticsByBlock.clear();
        staticBlockPosByHandle.clear();
    }

    /**
     * Advances the BEPUphysics v2 {@link Simulation} in fixed 60 Hz sub-steps, drains contact audio,
     * entity knockback impulses, and momentum-triggered secondary block shattering.
     */
    public void stepSimulation(Level level, float dtSec) {
        if (dtSec <= 0.0f) return;
        stepAccumulatorSec += dtSec;
        int substeps = 0;

        float[] windVel = new float[3];
        WindFieldSystem.getInstance().sampleWindVelocity(
                originX, originY, originZ, WindFieldSystem.getInstance().getShaderTimeSec(), windVel);
        cachedWindX = windVel[0];
        cachedWindZ = windVel[2];

        long stepDeadlineNs = System.nanoTime() + MAX_BEPU_STEP_BUDGET_NANOS;
        while (stepAccumulatorSec >= FIXED_DT && substeps < 2) {
            if (substeps > 0 && System.nanoTime() > stepDeadlineNs) {
                stepAccumulatorSec = 0.0f;
                break;
            }
            stepAccumulatorSec -= FIXED_DT;
            stepFixedBepu(level, FIXED_DT);
            substeps++;
        }
        if (stepAccumulatorSec > FIXED_DT * 2.0f) {
            stepAccumulatorSec = 0.0f;
        }

        if (level != null && level.isClientSide()) {
            drainContactSideEffects(level);
        } else {
            pendingImpactEvents.clear();
        }
    }

    /**
     * Submits all live BEPU fracture shards directly to {@link VulkanTLAS} Tier 2 (zero Minecraft Entities!).
     */
    public void submitShardsToTlas(VulkanTLAS tlas, float partialTick) {
        if (tlas == null) return;
        JZPhysicsConfig cfg = JZPhysicsConfig.getInstance();
        if (!cfg.blockFractureEnabled) return;

        VulkanContext ctx = VulkanContext.getInstance();
        VoronoiShardPrototypePool pool = VoronoiShardPrototypePool.getInstance();
        if (ctx.isInitialized() && ctx.isRayTracingEnabled()) {
            pool.tickRenderThread(ctx);
        }

        float pt = Math.max(0.0f, Math.min(1.0f, partialTick));
        long frSubStart = System.nanoTime();
        synchronized (simLock) {
            if (activeShards.isEmpty() && activeMicroDust.isEmpty()) return;

            for (MicroDustSpeck d : activeMicroDust) {
                float rem = d.maxLifeSec - d.ageSec;
                float fade = (rem < 0.35f) ? Math.max(0.0f, rem / 0.35f) : 1.0f;
                float s = d.scale * fade;
                if (s <= 0.001f) continue;

                VoronoiShardPrototypePool.ShardSlot slot = pool.getSlot(d.prototypeSlot);
                VulkanBLAS blas = (ctx.isInitialized() && ctx.isRayTracingEnabled())
                        ? slot.getOrBuildBlasOnRenderThread(ctx)
                        : slot.blas;
                if (blas == null || !blas.isBuilt() || blas.isDestroyed()) {
                    continue;
                }
                double ix = d.prevX + (d.x - d.prevX) * pt;
                double iy = d.prevY + (d.y - d.prevY) * pt;
                double iz = d.prevZ + (d.z - d.prevZ) * pt;
                float cx = (float) Math.cos(d.rotX), sx = (float) Math.sin(d.rotX);
                float cy = (float) Math.cos(d.rotY), sy = (float) Math.sin(d.rotY);
                float[] mat3x4 = new float[]{
                        cy * s, 0.0f, sy * s, (float) ix,
                        sx * sy * s, cx * s, -sx * cy * s, (float) iy,
                        -cx * sy * s, sx * s, cx * cy * s, (float) iz
                };
                tlas.addInstance(
                        blas, mat3x4, tlas.getInstanceCount(), 0xFF,
                        d.translucent ? 2 : 0, d.textureId,
                        d.translucent ? VulkanTLAS.INSTANCE_FLAG_ALPHA_OR_TRANS : VulkanTLAS.INSTANCE_FLAG_SOLID_OPAQUE,
                        d.pbrFlags, d.encodedLightSlot
                );
            }

            for (ShardRigidBody b : activeShards) {
                float fade = b.computeRenderScaleMultiplier();
                if (fade <= 0.01f) continue;

                VoronoiShardPrototypePool.ShardSlot slot = pool.getSlot(b.prototypeSlot);
                VulkanBLAS blas = (ctx.isInitialized() && ctx.isRayTracingEnabled())
                        ? slot.getOrBuildBlasOnRenderThread(ctx)
                        : slot.blas;
                if (blas == null || !blas.isBuilt() || blas.isDestroyed()) {
                    continue;
                }

                double ix = b.prevX + (b.posX - b.prevX) * pt;
                double iy = b.prevY + (b.posY - b.prevY) * pt;
                double iz = b.prevZ + (b.posZ - b.prevZ) * pt;

                float dot = b.prevQx * b.qx + b.prevQy * b.qy + b.prevQz * b.qz + b.prevQw * b.qw;
                float sign = (dot < 0.0f) ? -1.0f : 1.0f;
                float qx = b.prevQx + (b.qx * sign - b.prevQx) * pt;
                float qy = b.prevQy + (b.qy * sign - b.prevQy) * pt;
                float qz = b.prevQz + (b.qz * sign - b.prevQz) * pt;
                float qw = b.prevQw + (b.qw * sign - b.prevQw) * pt;
                float qLen = (float) Math.sqrt(qx * qx + qy * qy + qz * qz + qw * qw);
                if (qLen > 1e-6f) {
                    float inv = 1.0f / qLen;
                    qx *= inv;
                    qy *= inv;
                    qz *= inv;
                    qw *= inv;
                } else {
                    qx = 0;
                    qy = 0;
                    qz = 0;
                    qw = 1;
                }

                float s = b.renderScale * fade;

                float xx = qx * qx, yy = qy * qy, zz = qz * qz;
                float xy = qx * qy, xz = qx * qz, yz = qy * qz;
                float wx = qw * qx, wy = qw * qy, wz = qw * qz;

                float m00 = 1.0f - 2.0f * (yy + zz);
                float m01 = 2.0f * (xy - wz);
                float m02 = 2.0f * (xz + wy);

                float m10 = 2.0f * (xy + wz);
                float m11 = 1.0f - 2.0f * (xx + zz);
                float m12 = 2.0f * (yz - wx);

                float m20 = 2.0f * (xz - wy);
                float m21 = 2.0f * (yz + wx);
                float m22 = 1.0f - 2.0f * (xx + yy);

                // Apply exact BEPU ConvexHull center-of-mass offset so polygon faces align 1:1 with BEPU contacts!
                float ox = -b.hullOffsetX * fade;
                float oy = -b.hullOffsetY * fade;
                float oz = -b.hullOffsetZ * fade;
                float tx = (float) ix + m00 * ox + m01 * oy + m02 * oz;
                float ty = (float) iy + m10 * ox + m11 * oy + m12 * oz;
                float tz = (float) iz + m20 * ox + m21 * oy + m22 * oz;

                float[] mat3x4 = new float[]{
                        m00 * s, m01 * s, m02 * s, tx,
                        m10 * s, m11 * s, m12 * s, ty,
                        m20 * s, m21 * s, m22 * s, tz
                };

                int sbtOffset = b.translucent ? 2 : 0;
                int instMask = 0xFF;
                int instFlags = b.translucent
                        ? VulkanTLAS.INSTANCE_FLAG_ALPHA_OR_TRANS
                        : VulkanTLAS.INSTANCE_FLAG_SOLID_OPAQUE;

                tlas.addInstance(
                        blas,
                        mat3x4,
                        tlas.getInstanceCount(),
                        instMask,
                        sbtOffset,
                        b.textureId,
                        instFlags,
                        b.pbrFlags,
                        b.encodedEntitySlotLight
                );
            }
        }
        net.chiretallyn.jing_zero.profile.JzFrameProfiler.getInstance().recordSpan(
                net.chiretallyn.jing_zero.profile.JzFrameProfiler.SLOT_FRACTURE, frSubStart);
    }

    public void tick(Level level) {
        long nowNs = System.nanoTime();
        float frameDt;
        if (lastTickNanos == 0L) {
            frameDt = FIXED_DT;
        } else {
            frameDt = (float) ((nowNs - lastTickNanos) * 1e-9);
            frameDt = Math.max(0.0f, Math.min(0.08f, frameDt));
        }
        lastTickNanos = nowNs;
        stepSimulation(level, frameDt);
    }

    private void drainContactSideEffects(Level level) {
        int soundsPlayed = 0;
        int secondaryBreaks = 0;
        JZPhysicsConfig cfg = JZPhysicsConfig.getInstance();
        long nowNs = System.nanoTime();
        Set<Long> brokenThisTick = null;

        ImpactEvent ev;
        while ((ev = pendingImpactEvents.poll()) != null) {
            // 1. Throttled authentic block impact sound
            if (cfg.fractureImpactAudioEnabled && soundsPlayed < MAX_SOUNDS_PER_TICK && ev.impactSpeed() > 2.4f) {
                try {
                    BlockState st = ev.shardBlockState();
                    SoundType stype = (st != null) ? st.getSoundType() : SoundType.STONE;
                    SoundEvent snd = (ev.impactSpeed() > 8.5f) ? stype.getBreakSound() : stype.getStepSound();
                    float vol = Math.max(0.06f, Math.min(0.45f, ev.impactSpeed() * 0.032f));
                    float pitch = 0.85f + ThreadLocalRandom.current().nextFloat() * 0.40f;
                    level.playLocalSound(ev.worldX(), ev.worldY(), ev.worldZ(), snd, SoundSource.BLOCKS, vol, pitch, false);
                    soundsPlayed++;
                } catch (Throwable ignored) {
                }
            }

            // 2. Physical push when high-momentum flying debris slams into a living entity / player
            if (ev.hitEntityId() >= 0 && ev.momentum() > 2.5f) {
                try {
                    Entity target = level.getEntity(ev.hitEntityId());
                    if (target instanceof LivingEntity && target.isAlive()) {
                        double push = Math.min(0.28, ev.momentum() * 0.012);
                        target.push(ev.impulseDirX() * push, Math.min(0.14, Math.abs(ev.impulseDirY()) * push + 0.03), ev.impulseDirZ() * push);
                    }
                } catch (Throwable ignored) {
                }
            }

            // 3. Momentum-based secondary block breaking on fragile targets (glass, ice, lanterns, leaves, glowstone)
            if (cfg.fractureSecondaryBreakEnabled
                    && secondaryBreaks < MAX_SECONDARY_BREAKS_PER_TICK
                    && ev.hitBlockPosLong() != Long.MIN_VALUE
                    && ev.momentum() > 2.0f) {
                long bKey = ev.hitBlockPosLong();
                Long prevNs = recentSecondaryBreakNs.get(bKey);
                if (prevNs != null && (nowNs - prevNs) < 1_000_000_000L) {
                    continue;
                }
                if (brokenThisTick == null) brokenThisTick = new HashSet<>();
                if (!brokenThisTick.add(bKey)) continue;

                BlockPos hitPos = BlockPos.of(bKey);
                BlockState hitState = level.getBlockState(hitPos);
                if (ShardMaterialProfile.isFragileToMomentumImpact(hitState)) {
                    ShardMaterialProfile hitProfile = ShardMaterialProfile.classify(level, hitPos, hitState);
                    if (ev.momentum() >= hitProfile.secondaryBreakMomentumThreshold) {
                        recentSecondaryBreakNs.put(bKey, nowNs);
                        secondaryBreaks++;
                        // Visually shatter the fragile block on client & trigger secondary cascade!
                        try {
                            SoundType st = hitState.getSoundType();
                            level.playLocalSound(hitPos.getX() + 0.5, hitPos.getY() + 0.5, hitPos.getZ() + 0.5,
                                    st.getBreakSound(), SoundSource.BLOCKS, 0.75f, 1.0f, false);
                            level.setBlock(hitPos, Blocks.AIR.defaultBlockState(), 3);
                        } catch (Throwable ignored) {
                        }
                    }
                }
            }
        }
    }

    public void clearAll() {
        synchronized (simLock) {
            for (ShardRigidBody b : activeShards) {
                removeShardFromBepu(b);
            }
            activeShards.clear();
            java.util.Arrays.fill(bodyByHandleArray, null);
            clearWorldStaticsInternal();
            for (KinematicEntityProxy p : entityProxiesById.values()) {
                if (simulation != null && simulation.Bodies.BodyExists(p.handle)) {
                    simulation.Bodies.Remove(p.handle);
                }
                if (simulation != null && p.shapeIndex != null && p.shapeIndex.Exists()) {
                    try {
                        simulation.Shapes.RemoveAndDispose(p.shapeIndex, bepuPool);
                    } catch (Throwable ignored) {
                    }
                }
            }
            entityProxiesById.clear();
            entityIdByKinematicHandle.clear();
            if (simulation != null && headlessFloorHandle != null && simulation.Statics.StaticExists(headlessFloorHandle)) {
                simulation.Statics.Remove(headlessFloorHandle);
                headlessFloorHandle = null;
            }
            activeMicroDust.clear();
            pendingImpactEvents.clear();
            recentExplosionBlockNs.clear();
            recentSecondaryBreakNs.clear();
            originInitialized = false;
            stepAccumulatorSec = 0.0f;
            lastTickNanos = 0L;
        }
    }

    public int getActiveShardCount() {
        synchronized (simLock) {
            return activeShards.size();
        }
    }

    /**
     * Applies a radial air-blast shockwave impulse (e.g. from close-range lightning strikes) to nearby
     * active BEPU fracture shards so debris visibly jumps on impact.
     */
    public void applyRadialAirBlast(double wx, double wy, double wz, float radius, float impulseStrength) {
        if (radius <= 0.5f || impulseStrength <= 0.01f) return;
        synchronized (simLock) {
            if (activeShards.isEmpty() || simulation == null) return;
            double rSq = (double) radius * (double) radius;
            for (ShardRigidBody b : activeShards) {
                double dx = b.posX - wx;
                double dy = b.posY - wy;
                double dz = b.posZ - wz;
                double dSq = dx * dx + dy * dy + dz * dz;
                if (dSq > rSq || !simulation.Bodies.BodyExists(b.bodyHandle)) continue;
                float d = (float) Math.max(0.4, Math.sqrt(dSq));
                float falloff = 1.0f - (d / radius);
                float imp = impulseStrength * falloff * falloff;
                BodyReference ref = simulation.Bodies.GetBodyReference(b.bodyHandle);
                simulation.Awakener.AwakenBody(b.bodyHandle);
                ref.ApplyLinearImpulse(new Vector3(
                        (float) (dx / d) * imp,
                        (float) ((dy / d) * 0.45 + 0.55) * imp,
                        (float) (dz / d) * imp
                ));
            }
        }
    }

    /**
     * Diagnostic helper returning minimum resting Y of active shards (verifies zero maglev gap in tests!).
     */
    public double getMinActiveShardCenterY() {
        synchronized (simLock) {
            double min = Double.POSITIVE_INFINITY;
            for (ShardRigidBody b : activeShards) {
                if (b.posY < min) min = b.posY;
            }
            return min;
        }
    }

    public int getSleepingShardCount() {
        synchronized (simLock) {
            int sleeping = 0;
            if (simulation == null) return 0;
            for (ShardRigidBody b : activeShards) {
                if (simulation.Bodies.BodyExists(b.bodyHandle)
                        && !simulation.Bodies.GetBodyReference(b.bodyHandle).Awake()) {
                    sleeping++;
                }
            }
            return sleeping;
        }
    }

    private static final class MicroDustSpeck {
        double x, y, z;
        double prevX, prevY, prevZ;
        float vx, vy, vz;
        float rotX, rotY, rotZ;
        float avx, avy, avz;
        float scale; // 0.0045 .. 0.088 (~1 mm .. 4 cm physical sand/dust grain!)
        float drag;
        float ageSec;
        float maxLifeSec;
        int prototypeSlot;
        int textureId;
        int pbrFlags;
        int encodedLightSlot;
        boolean translucent;
    }

    public void shutdown() {
        synchronized (simLock) {
            clearAll();
            if (simulation != null) {
                try {
                    simulation.close();
                } catch (Throwable ignored) {
                }
                simulation = null;
            }
            if (bepuPool != null) {
                try {
                    bepuPool.Clear();
                } catch (Throwable ignored) {
                }
                bepuPool = null;
            }
            for (int i = 0; i < bepuHullShapes.length; i++) {
                java.util.Arrays.fill(bepuHullShapes[i], null);
                java.util.Arrays.fill(bepuUnitInertias[i], null);
                java.util.Arrays.fill(bepuHullCenterOffsets[i], null);
            }
        }
        VoronoiShardPrototypePool.getInstance().shutdown();
    }

    private static final class WorldBlockStatic {
        final long blockKey;
        final List<StaticHandle> handles;
        final List<TypedIndex> customShapes;
        long lastSeenStep;

        WorldBlockStatic(long blockKey, List<StaticHandle> handles, List<TypedIndex> customShapes, long lastSeenStep) {
            this.blockKey = blockKey;
            this.handles = handles;
            this.customShapes = customShapes;
            this.lastSeenStep = lastSeenStep;
        }

        List<StaticHandle> handles() {
            return handles;
        }

        List<TypedIndex> customShapes() {
            return customShapes;
        }
    }

    private static final class KinematicEntityProxy {
        final int entityId;
        final BodyHandle handle;
        final TypedIndex shapeIndex;
        float halfW, halfH;
        long lastSeenStep;

        KinematicEntityProxy(int entityId, BodyHandle handle, TypedIndex shapeIndex, float halfW, float halfH, long step) {
            this.entityId = entityId;
            this.handle = handle;
            this.shapeIndex = shapeIndex;
            this.halfW = halfW;
            this.halfH = halfH;
            this.lastSeenStep = step;
        }
    }

    // =========================================================================
    // Native BEPUphysics v2 Narrow-Phase & Pose-Integrator Callbacks
    // =========================================================================

    private record ImpactEvent(
            double worldX, double worldY, double worldZ,
            float impactSpeed,
            float momentum,
            float impulseDirX, float impulseDirY, float impulseDirZ,
            BlockState shardBlockState,
            long hitBlockPosLong,
            int hitEntityId
    ) {
    }

    /**
     * Live BEPUphysics v2 dynamic rigid-body fracture shard with double-buffered interpolation.
     */
    public static final class ShardRigidBody {
        public final BodyHandle bodyHandle;
        public final int prototypeSlot;
        public final int sizeTier;
        public final float renderScale;
        public final float hullOffsetX, hullOffsetY, hullOffsetZ;
        public final int textureId;
        public final int pbrFlags;
        public final int encodedEntitySlotLight;
        public final boolean translucent;
        public final float massKg;
        public final ShardMaterialProfile material;
        public final BlockState sourceBlockState;

        // World FP64 double-buffered pose for silky partialTick interpolation
        public double prevX, prevY, prevZ;
        public double posX, posY, posZ;
        public float prevQx, prevQy, prevQz, prevQw;
        public float qx, qy, qz, qw;

        public float ageSec = 0.0f;
        public float maxLifetimeSec;
        public boolean isHotShrapnel = false;
        public float heatLifeSec = 0.0f;
        public float smokeTrailCooldown = 0.0f;
        public volatile long lastSoundStep = -100L;
        public int lastSyncBx = Integer.MIN_VALUE;
        public int lastSyncBy = Integer.MIN_VALUE;
        public int lastSyncBz = Integer.MIN_VALUE;

        ShardRigidBody(
                BodyHandle bodyHandle,
                int prototypeSlot,
                int sizeTier,
                float renderScale,
                Vector3 hullOffset,
                int textureId,
                int pbrFlags,
                int encodedEntitySlotLight,
                boolean translucent,
                float massKg,
                ShardMaterialProfile material,
                BlockState sourceBlockState,
                double wx, double wy, double wz,
                float qx, float qy, float qz, float qw,
                float maxLifetimeSec) {
            this.bodyHandle = bodyHandle;
            this.prototypeSlot = prototypeSlot;
            this.sizeTier = sizeTier;
            this.renderScale = renderScale;
            this.hullOffsetX = hullOffset != null ? hullOffset.X : 0.0f;
            this.hullOffsetY = hullOffset != null ? hullOffset.Y : 0.0f;
            this.hullOffsetZ = hullOffset != null ? hullOffset.Z : 0.0f;
            this.textureId = textureId;
            this.pbrFlags = pbrFlags;
            this.encodedEntitySlotLight = encodedEntitySlotLight;
            this.translucent = translucent;
            this.massKg = massKg;
            this.material = material;
            this.sourceBlockState = sourceBlockState;
            this.prevX = this.posX = wx;
            this.prevY = this.posY = wy;
            this.prevZ = this.posZ = wz;
            this.prevQx = this.qx = qx;
            this.prevQy = this.qy = qy;
            this.prevQz = this.qz = qz;
            this.prevQw = this.qw = qw;
            this.maxLifetimeSec = maxLifetimeSec;
        }

        public float computeRenderScaleMultiplier() {
            float rem = maxLifetimeSec - ageSec;
            if (rem <= 0.0f) return 0.0f;
            if (rem < FADE_OUT_WINDOW_SEC) {
                float t = rem / FADE_OUT_WINDOW_SEC;
                return t * t * (3.0f - 2.0f * t);
            }
            return 1.0f;
        }
    }

    public record MaterialVisual(int textureId, int pbrFlags, int encodedLightSlot) {
        public static final MaterialVisual DEFAULT = new MaterialVisual(
                0,
                VulkanPbrMaterialManager.PBR_FLAG_IS_ENTITY_PART,
                -(0xF000 + 2)
        );
    }

    private final class FractureNarrowPhaseCallbacks implements INarrowPhaseCallbacks {
        private Simulation sim;

        @Override
        public void Initialize(Simulation simulation) {
            this.sim = simulation;
        }

        @Override
        public boolean AllowContactGeneration(int workerIndex, CollidableReference a, CollidableReference b, float[] speculativeMargin) {
            // Enable Dynamic<->Static (terrain), Dynamic<->Dynamic (shard piles), AND Dynamic<->Kinematic (entities)!
            return a.Mobility() == CollidableReference.CollidableMobility.Dynamic
                    || b.Mobility() == CollidableReference.CollidableMobility.Dynamic;
        }

        @Override
        public boolean ConfigureContactManifold(
                int workerIndex,
                CollidablePair pair,
                ContactManifold.IContactManifold manifold,
                PairMaterialProperties material) {
            ShardRigidBody shardA = (pair.A.Mobility() == CollidableReference.CollidableMobility.Dynamic)
                    ? getBodyByHandle(pair.A.BodyHandle().Value) : null;
            ShardRigidBody shardB = (pair.B.Mobility() == CollidableReference.CollidableMobility.Dynamic)
                    ? getBodyByHandle(pair.B.BodyHandle().Value) : null;

            ShardMaterialProfile profA = (shardA != null) ? shardA.material : ShardMaterialProfile.DEFAULT_STONE;
            ShardMaterialProfile profB = (shardB != null) ? shardB.material : profA;

            material.FrictionCoefficient = (shardA != null && shardB != null)
                    ? 0.5f * (profA.friction + profB.friction)
                    : profA.friction;
            material.MaximumRecoveryVelocity = 1.65f;
            // Zero-allocation cached SpringSettings (eliminates tens of thousands of GC allocs/step under debris piles!)
            material.SpringSettings = (shardB != null && profB.contactSpringFreq > profA.contactSpringFreq)
                    ? profB.cachedSpringSettings
                    : profA.cachedSpringSettings;

            // Detect significant impacts for sound + momentum secondary block shatter + entity knockback
            if (manifold.Count() > 0 && sim != null && (shardA != null || shardB != null)
                    && pendingImpactEvents.size() < 64) {
                ShardRigidBody primary = (shardA != null) ? shardA : shardB;
                long curStep = simStepCounter;
                if (curStep - primary.lastSoundStep >= 7L && sim.Bodies.BodyExists(primary.bodyHandle)) {
                    BodyVelocity v = sim.Bodies.GetBodyReference(primary.bodyHandle).Velocity();
                    float speedSq = v.Linear.X * v.Linear.X + v.Linear.Y * v.Linear.Y + v.Linear.Z * v.Linear.Z;
                    if (speedSq > 5.76f) { // > 2.4 m/s
                        primary.lastSoundStep = curStep;
                        CollidableReference other = (shardA != null) ? pair.B : pair.A;
                        float speed = (float) Math.sqrt(speedSq);
                        float invSpd = 1.0f / speed;
                        long hitBlockKey = Long.MIN_VALUE;
                        int hitEntId = -1;
                        if (other.Mobility() == CollidableReference.CollidableMobility.Static) {
                            Long k = staticBlockPosByHandle.get(other.StaticHandle().Value);
                            if (k != null) hitBlockKey = k;
                        } else if (other.Mobility() == CollidableReference.CollidableMobility.Kinematic) {
                            Integer eid = entityIdByKinematicHandle.get(other.BodyHandle().Value);
                            if (eid != null) hitEntId = eid;
                        }
                        pendingImpactEvents.add(new ImpactEvent(
                                primary.posX, primary.posY, primary.posZ,
                                speed,
                                primary.massKg * speed,
                                v.Linear.X * invSpd, v.Linear.Y * invSpd, v.Linear.Z * invSpd,
                                primary.sourceBlockState,
                                hitBlockKey,
                                hitEntId
                        ));
                    }
                }
            }
            return true;
        }

        @Override
        public boolean AllowContactGeneration(int workerIndex, CollidablePair pair, int childIndexA, int childIndexB) {
            return true;
        }

        @Override
        public boolean ConfigureContactManifold(
                int workerIndex, CollidablePair pair, int childIndexA, int childIndexB,
                ContactManifold.ConvexContactManifold manifold) {
            return true;
        }

        @Override
        public void Dispose() {
        }
    }

    private final class FracturePoseIntegrator implements IPoseIntegratorCallbacks {
        private Simulation sim;
        private FloatVector gravYDt;
        private FloatVector baseLinDamp;
        private FloatVector baseAngDamp;
        private float cachedDt = FIXED_DT;

        @Override
        public AngularIntegrationMode AngularIntegrationMode() {
            return AngularIntegrationMode.Nonconserving;
        }

        @Override
        public boolean AllowSubstepsForUnconstrainedBodies() {
            return false;
        }

        @Override
        public boolean IntegrateVelocityForKinematics() {
            return false;
        }

        @Override
        public void Initialize(Simulation simulation) {
            this.sim = simulation;
        }

        @Override
        public void PrepareForIntegration(float dt) {
            cachedDt = dt;
            gravYDt = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, GRAVITY_MPS2 * dt);
            baseLinDamp = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, (float) Math.pow(0.84, dt));
            baseAngDamp = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, (float) Math.pow(0.66, dt));
        }

        private static final int SIMD_LANES = BepuSimd.FLOAT_SPECIES.length();
        private final ThreadLocal<float[][]> tlScratch = ThreadLocal.withInitial(() -> new float[5][SIMD_LANES]);

        @Override
        public void IntegrateVelocity(
                IntVector bodyIndices,
                Vector3Wide position,
                QuaternionWide orientation,
                BodyInertia.BodyInertiaWide localInertia,
                IntVector integrationMask,
                int workerIndex,
                FloatVector dt,
                BodyVelocityWide velocity) {
            int lanes = SIMD_LANES;
            float[][] scratch = tlScratch.get();
            float[] windAx = scratch[0];
            float[] windAz = scratch[1];
            float[] extraLiftY = scratch[2];
            float[] linDampArr = scratch[3];
            float[] angDampArr = scratch[4];
            java.util.Arrays.fill(windAx, 0.0f);
            java.util.Arrays.fill(windAz, 0.0f);
            java.util.Arrays.fill(extraLiftY, 0.0f);

            var activeSet = (sim != null) ? sim.Bodies.ActiveSet() : null;
            float wX = cachedWindX;
            float wZ = cachedWindZ;

            boolean isFixedDt = Math.abs(cachedDt - FIXED_DT) < 1e-5f;
            float baseLd = baseLinDamp.lane(0);
            float baseAd = baseAngDamp.lane(0);

            for (int lane = 0; lane < lanes; lane++) {
                linDampArr[lane] = baseLd;
                angDampArr[lane] = baseAd;
                if (activeSet != null) {
                    int bIdx = bodyIndices.lane(lane);
                    if (bIdx >= 0 && bIdx < activeSet.Count) {
                        BodyHandle h = activeSet.IndexToHandle.get(bIdx);
                        ShardRigidBody body = getBodyByHandle(h.Value);
                        if (body != null) {
                            ShardMaterialProfile mp = body.material;
                            float drag = mp.windDragGain;
                            windAx[lane] = wX * drag * cachedDt;
                            windAz[lane] = wZ * drag * cachedDt;
                            if (mp.category == ShardMaterialProfile.Category.FOLIAGE_LIGHT) {
                                // Gentle fluttering lift against gravity for leaf wafers
                                extraLiftY[lane] = 9.5f * cachedDt;
                            }
                            if (isFixedDt) {
                                linDampArr[lane] = mp.linDampFixed60;
                                angDampArr[lane] = mp.angDampFixed60;
                            } else {
                                linDampArr[lane] = (float) Math.pow(Math.max(0.05, 1.0 - mp.linearDamping), cachedDt);
                                angDampArr[lane] = (float) Math.pow(Math.max(0.05, 1.0 - mp.angularDamping), cachedDt);
                            }
                        }
                    }
                }
            }

            FloatVector vWx = FloatVector.fromArray(BepuSimd.FLOAT_SPECIES, windAx, 0);
            FloatVector vWz = FloatVector.fromArray(BepuSimd.FLOAT_SPECIES, windAz, 0);
            FloatVector vLift = FloatVector.fromArray(BepuSimd.FLOAT_SPECIES, extraLiftY, 0);
            FloatVector vLd = FloatVector.fromArray(BepuSimd.FLOAT_SPECIES, linDampArr, 0);
            FloatVector vAd = FloatVector.fromArray(BepuSimd.FLOAT_SPECIES, angDampArr, 0);

            velocity.Linear.X = velocity.Linear.X.add(vWx).mul(vLd);
            velocity.Linear.Y = velocity.Linear.Y.add(gravYDt).add(vLift).mul(vLd);
            velocity.Linear.Z = velocity.Linear.Z.add(vWz).mul(vLd);
            velocity.Angular.X = velocity.Angular.X.mul(vAd);
            velocity.Angular.Y = velocity.Angular.Y.mul(vAd);
            velocity.Angular.Z = velocity.Angular.Z.mul(vAd);
        }
    }
}
