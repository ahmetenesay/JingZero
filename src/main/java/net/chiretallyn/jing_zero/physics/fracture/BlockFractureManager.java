package net.chiretallyn.jing_zero.physics.fracture;

import net.chiretallyn.bepu.utilities.Quaternion;
import net.chiretallyn.bepu.utilities.Vector3;
import net.chiretallyn.bepu.utilities.memory.BufferPool;
import net.chiretallyn.jing_zero.physics.WindFieldSystem;
import net.chiretallyn.jing_zero.ui.physics.JZPhysicsConfig;
import net.chiretallyn.jing_zero.vulkan.VulkanContext;
import net.chiretallyn.jing_zero.vulkan.rt.VulkanBLAS;
import net.chiretallyn.jing_zero.vulkan.rt.VulkanTLAS;
import net.chiretallyn.jing_zero.vulkan.texture.VulkanPbrMaterialManager;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.ArrayDeque;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;

/**
 * <h1>BlockFractureManager</h1>
 * Unified entity-less 3D convex block fracture physics engine driving BOTH hand block-breaking
 * and all explosion types (TNT, Creeper, Ghast, Wither, End Crystal, Bed, Respawn Anchor).
 * <p>
 * <ul>
 *   <li><b>Zero Minecraft Entities:</b> Shards live solely as {@link ShardRigidBody} instances backed
 *       by BEPU {@link net.chiretallyn.bepu.physics.collidables.ConvexHull} descriptors and submit directly
 *       to {@link VulkanTLAS} Tier 2 via {@link VulkanTLAS#addInstance}.</li>
 *   <li><b>Non-Deterministic Kinematics:</b> Fragment counts, asymmetric scales, exit trajectories,
 *       rotational tumble impulses, and prototype shapes are drawn live from {@link ThreadLocalRandom}.</li>
 *   <li><b>Solid World Collision:</b> Shards collide against nearby world block {@link VoxelShape} AABBs
 *       (with flat ground fallback in headless/unit-test environments), transfer angular momentum on bounce,
 *       settle with friction sleeping, and shrink cleanly before returning to the ring buffer.</li>
 * </ul>
 */
public final class BlockFractureManager {

    private static final BlockFractureManager INSTANCE = new BlockFractureManager();

    // Fixed low-level physics stability constants (kept internal per engine contract)
    private static final float GRAVITY_MPS2 = -22.5f;
    private static final float FIXED_DT = 1.0f / 60.0f;
    private static final float RESTITUTION = 0.28f;
    private static final float SURFACE_FRICTION = 0.56f;
    private static final float LINEAR_DAMPING = 0.992f;
    private static final float ANGULAR_DAMPING = 0.985f;
    private static final float SLEEP_LIN_SPEED_SQ = 0.008f;
    private static final float SLEEP_ANG_SPEED_SQ = 0.015f;
    private static final float WIND_DRAG_GAIN = 0.45f;
    private static final float FADE_OUT_WINDOW_SEC = 0.55f;
    private static final int MAX_EXPLOSION_SHARD_BLOCKS_PER_BLAST = 72;

    /**
     * BEPU BufferPool retained for headless &amp; runtime ConvexHull construction/validation.
     */
    private final BufferPool bepuPool = new BufferPool(65536, 16);

    /**
     * Ring buffer of active rigid-body shards (guarded by {@code shardLock}).
     */
    private final ArrayDeque<ShardRigidBody> activeShards = new ArrayDeque<>(512);
    private final Object shardLock = new Object();

    /**
     * Short-lived deduplication map preventing explosion finalizeExplosion + setBlock(AIR) double-fractures.
     */
    private final ConcurrentHashMap<Long, Long> recentExplosionBlockNs = new ConcurrentHashMap<>();

    private float stepAccumulatorSec = 0.0f;
    private long lastTickNanos = 0L;

    private BlockFractureManager() {
    }

    public static BlockFractureManager getInstance() {
        return INSTANCE;
    }

    private static void integrateQuaternion(ShardRigidBody b, float dt) {
        float halfDt = 0.5f * dt;
        float dqx = halfDt * (b.wx * b.qw + b.wy * b.qz - b.wz * b.qy);
        float dqy = halfDt * (b.wy * b.qw + b.wz * b.qx - b.wx * b.qz);
        float dqz = halfDt * (b.wz * b.qw + b.wx * b.qy - b.wy * b.qx);
        float dqw = halfDt * (-b.wx * b.qx - b.wy * b.qy - b.wz * b.qz);

        float nqx = b.qx + dqx;
        float nqy = b.qy + dqy;
        float nqz = b.qz + dqz;
        float nqw = b.qw + dqw;
        float len = (float) Math.sqrt(nqx * nqx + nqy * nqy + nqz * nqz + nqw * nqw);
        if (len > 1e-6f) {
            float inv = 1.0f / len;
            b.qx = nqx * inv;
            b.qy = nqy * inv;
            b.qz = nqz * inv;
            b.qw = nqw * inv;
        }
    }

    private static boolean collideWithEnvironment(Level level, ShardRigidBody b) {
        boolean grounded = false;
        float r = b.collisionRadius;

        if (level == null) {
            // Headless unit test / fallback floor plane at y = 0
            if (b.posY - r < 0.0) {
                b.posY = r;
                if (b.vy < 0.0f) {
                    applyContactImpulse(b, 0.0f, 1.0f, 0.0f, r);
                }
                grounded = true;
            }
            return grounded;
        }

        int minBx = (int) Math.floor(b.posX - r);
        int maxBx = (int) Math.floor(b.posX + r);
        int minBy = (int) Math.floor(b.posY - r);
        int maxBy = (int) Math.floor(b.posY + r);
        int minBz = (int) Math.floor(b.posZ - r);
        int maxBz = (int) Math.floor(b.posZ + r);

        BlockPos.MutableBlockPos mPos = new BlockPos.MutableBlockPos();
        BlockGetter getter = level;
        for (int by = minBy; by <= maxBy; by++) {
            for (int bz = minBz; bz <= maxBz; bz++) {
                for (int bx = minBx; bx <= maxBx; bx++) {
                    mPos.set(bx, by, bz);
                    BlockState st = level.getBlockState(mPos);
                    if (st.isAir() || !st.blocksMotion()) continue;
                    VoxelShape shape = st.getCollisionShape(getter, mPos);
                    if (shape.isEmpty()) continue;

                    List<AABB> boxes = shape.toAabbs();
                    for (int k = 0; k < boxes.size(); k++) {
                        AABB box = boxes.get(k);
                        double aMinX = bx + box.minX;
                        double aMinY = by + box.minY;
                        double aMinZ = bz + box.minZ;
                        double aMaxX = bx + box.maxX;
                        double aMaxY = by + box.maxY;
                        double aMaxZ = bz + box.maxZ;

                        double cx = Math.max(aMinX, Math.min(aMaxX, b.posX));
                        double cy = Math.max(aMinY, Math.min(aMaxY, b.posY));
                        double cz = Math.max(aMinZ, Math.min(aMaxZ, b.posZ));

                        double dx = b.posX - cx;
                        double dy = b.posY - cy;
                        double dz = b.posZ - cz;
                        double distSq = dx * dx + dy * dy + dz * dz;
                        if (distSq >= (double) r * r) continue;

                        double nx, ny, nz, pen;
                        if (distSq > 1e-8) {
                            double dist = Math.sqrt(distSq);
                            nx = dx / dist;
                            ny = dy / dist;
                            nz = dz / dist;
                            pen = r - dist;
                        } else {
                            // Deep penetration push out along nearest AABB face
                            double dpx = aMaxX - b.posX, dmx = b.posX - aMinX;
                            double dpy = aMaxY - b.posY, dmy = b.posY - aMinY;
                            double dpz = aMaxZ - b.posZ, dmz = b.posZ - aMinZ;
                            double minPen = dpy;
                            nx = 0;
                            ny = 1;
                            nz = 0;
                            if (dmy < minPen) {
                                minPen = dmy;
                                ny = -1;
                            }
                            if (dpx < minPen) {
                                minPen = dpx;
                                nx = 1;
                                ny = 0;
                            }
                            if (dmx < minPen) {
                                minPen = dmx;
                                nx = -1;
                                ny = 0;
                            }
                            if (dpz < minPen) {
                                minPen = dpz;
                                nx = 0;
                                ny = 0;
                                nz = 1;
                            }
                            if (dmz < minPen) {
                                nx = 0;
                                ny = 0;
                                nz = -1;
                            }
                            pen = r + 0.02;
                        }

                        b.posX += nx * pen;
                        b.posY += ny * pen;
                        b.posZ += nz * pen;

                        float fnx = (float) nx, fny = (float) ny, fnz = (float) nz;
                        float vn = b.vx * fnx + b.vy * fny + b.vz * fnz;
                        if (vn < 0.0f) {
                            applyContactImpulse(b, fnx, fny, fnz, r);
                        }
                        if (fny > 0.55f) {
                            grounded = true;
                        }
                    }
                }
            }
        }
        return grounded;
    }

    private static void applyContactImpulse(ShardRigidBody b, float nx, float ny, float nz, float r) {
        float vn = b.vx * nx + b.vy * ny + b.vz * nz;
        if (vn >= 0.0f) return;

        float effRestitution = (-vn < 1.1f) ? 0.0f : RESTITUTION;
        float jn = -(1.0f + effRestitution) * vn;
        b.vx += nx * jn;
        b.vy += ny * jn;
        b.vz += nz * jn;

        // Tangential slip damping + rotational tumble coupling
        float rx = -nx * r, ry = -ny * r, rz = -nz * r;
        float contactVx = b.vx + (b.wy * rz - b.wz * ry);
        float contactVy = b.vy + (b.wz * rx - b.wx * rz);
        float contactVz = b.vz + (b.wx * ry - b.wy * rx);
        float cvn = contactVx * nx + contactVy * ny + contactVz * nz;
        float tx = contactVx - cvn * nx;
        float ty = contactVy - cvn * ny;
        float tz = contactVz - cvn * nz;
        float tMag = (float) Math.sqrt(tx * tx + ty * ty + tz * tz);
        if (tMag > 1e-4f) {
            float jt = Math.min(tMag * 0.55f, SURFACE_FRICTION * Math.abs(jn) + 0.02f);
            float ix = -(tx / tMag) * jt;
            float iy = -(ty / tMag) * jt;
            float iz = -(tz / tMag) * jt;

            b.vx += ix;
            b.vy += iy;
            b.vz += iz;

            // r x impulse converts translational friction into spin
            float torqueScale = 0.25f;
            b.wx += (ry * iz - rz * iy) * b.invInertiaX * torqueScale;
            b.wy += (rz * ix - rx * iz) * b.invInertiaY * torqueScale;
            b.wz += (rx * iy - ry * ix) * b.invInertiaZ * torqueScale;
        }
    }

    private static MaterialVisual resolveVisual(Level level, BlockPos pos, BlockState state) {
        try {
            VulkanPbrMaterialManager pbr = VulkanPbrMaterialManager.getInstance();
            VulkanPbrMaterialManager.ResolvedBlockFace face = pbr.resolveBlockStateFaceMaterial(state, Direction.NORTH);
            if (face.faceSlice() <= 0) {
                face = pbr.resolveBlockStateFaceMaterial(state, Direction.UP);
            }
            int blockL = Math.min(240, level.getBrightness(LightLayer.BLOCK, pos) * 16);
            int skyL = Math.min(240, level.getBrightness(LightLayer.SKY, pos) * 16);
            int packedLight16 = (blockL & 0xFF) | ((skyL & 0xFF) << 8);
            int flags = (face.pbrFlags() & 0xFFFF)
                    | VulkanPbrMaterialManager.PBR_FLAG_IS_ENTITY_PART
                    | ((face.sharedPhysicsSlice() & 0xFFFF) << 16);
            return new MaterialVisual(face.faceSlice(), flags, -(packedLight16 + 2));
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
        return state.blocksMotion();
    }

    public BufferPool getBepuPool() {
        return bepuPool;
    }

    /**
     * Called when a single block transitions to air (or another replaceable block) outside a recent explosion.
     */
    public void onBlockBrokenByHand(Level level, BlockPos pos, BlockState brokenState) {
        if (level == null || !level.isClientSide() || pos == null || !isFracturableBlock(brokenState)) {
            return;
        }
        JZPhysicsConfig cfg = JZPhysicsConfig.getInstance();
        if (!cfg.blockFractureEnabled) {
            return;
        }
        long key = pos.asLong();
        Long expNs = recentExplosionBlockNs.get(key);
        if (expNs != null && (System.nanoTime() - expNs) < 1_500_000_000L) {
            return;
        }

        ThreadLocalRandom rng = ThreadLocalRandom.current();
        int baseCount = Math.max(JZPhysicsConfig.MIN_SHARDS_PER_BLOCK,
                Math.min(JZPhysicsConfig.MAX_SHARDS_PER_BLOCK, cfg.fractureShardsPerBlock));
        // Non-deterministic jitter on shard count (-1..+1 around config target)
        int count = Math.max(2, baseCount + rng.nextInt(-1, 2));
        MaterialVisual mat = resolveVisual(level, pos, brokenState);

        spawnBlockShards(
                pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5,
                count,
                pos.getX() + 0.5, pos.getY() + 0.35, pos.getZ() + 0.5,
                0.0f,
                cfg.fractureHandLifetimeSec,
                mat,
                false
        );
    }

    /**
     * Called on explosion detonation for all explosion sources (TNT, Creeper, Wither, Crystal, Bed, etc.).
     * Marks affected coordinates to suppress redundant hand-break events and blasts shards radially outward.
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

        long nowNs = System.nanoTime();
        // Periodically sweep expired dedup entries
        if (recentExplosionBlockNs.size() > 2048) {
            recentExplosionBlockNs.entrySet().removeIf(e -> (nowNs - e.getValue()) > 2_000_000_000L);
        }

        ThreadLocalRandom rng = ThreadLocalRandom.current();
        int totalBlocks = toBlow.size();
        // Adaptive sampling when huge explosions destroy hundreds of blocks, while hitting close surface blocks preferentially
        int baseShardsPerBlock = Math.max(2, cfg.fractureShardsPerBlock - 1);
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

            if (i < (int) cursor || spawnedForExplosion >= shardBudget) {
                continue;
            }
            cursor += stepStride;

            BlockState state = level.getBlockState(pos);
            if (!isFracturableBlock(state)) {
                continue;
            }

            int blockShards = Math.max(2, Math.min(baseShardsPerBlock + rng.nextInt(-1, 2), shardBudget - spawnedForExplosion));
            MaterialVisual mat = resolveVisual(level, pos, state);
            spawnBlockShards(
                    pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5,
                    blockShards,
                    blastX, blastY, blastZ,
                    Math.max(2.0f, explosionRadius) * forceScale,
                    lifeSec,
                    mat,
                    true
            );
            spawnedForExplosion += blockShards;
        }
    }

    /**
     * Pure non-Entity shard spawn entrypoint (usable directly by both live runtime &amp; headless unit tests).
     */
    public void spawnBlockShards(
            double blockCenterX, double blockCenterY, double blockCenterZ,
            int shardCount,
            double impulseOriginX, double impulseOriginY, double impulseOriginZ,
            float blastStrength,
            float lifetimeSec,
            MaterialVisual mat,
            boolean isExplosion) {
        VoronoiShardPrototypePool pool = VoronoiShardPrototypePool.getInstance();
        pool.ensureInitialized();
        JZPhysicsConfig cfg = JZPhysicsConfig.getInstance();
        int cap = Math.max(JZPhysicsConfig.MIN_ACTIVE_SHARDS,
                Math.min(JZPhysicsConfig.MAX_ACTIVE_SHARDS, cfg.fractureMaxActiveShards));

        ThreadLocalRandom rng = ThreadLocalRandom.current();
        MaterialVisual vis = (mat != null) ? mat : MaterialVisual.DEFAULT;

        for (int i = 0; i < shardCount; i++) {
            VoronoiShardPrototypePool.ShardSlot slot = pool.pickRandomSlot();
            VoronoiShardPrototypePool.ShardMeshData mesh = slot.meshData;
            if (mesh == null) continue;

            // Random point inside block sub-volume
            double ox = rng.nextDouble(-0.34, 0.34);
            double oy = rng.nextDouble(-0.34, 0.34);
            double oz = rng.nextDouble(-0.34, 0.34);
            double px = blockCenterX + ox;
            double py = blockCenterY + oy;
            double pz = blockCenterZ + oz;

            float vx, vy, vz;
            float wx, wy, wz;
            if (isExplosion) {
                double dx = px - impulseOriginX;
                double dy = py - impulseOriginY;
                double dz = pz - impulseOriginZ;
                double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
                double invD = (dist > 0.08) ? (1.0 / dist) : 1.0;
                double falloff = Math.max(0.28, 1.35 / (1.0 + dist * 0.38));
                float speed = (float) ((5.5 + blastStrength * 2.15) * falloff * rng.nextDouble(0.65, 1.45));
                vx = (float) (dx * invD * speed + rng.nextGaussian() * 1.45);
                vy = (float) ((dy * invD * 0.75 + 0.55) * speed + rng.nextDouble(0.8, 3.4));
                vz = (float) (dz * invD * speed + rng.nextGaussian() * 1.45);
                float spinGain = 7.5f + blastStrength * 2.2f;
                wx = (float) (rng.nextGaussian() * spinGain);
                wy = (float) (rng.nextGaussian() * spinGain);
                wz = (float) (rng.nextGaussian() * spinGain);
            } else {
                vx = (float) (ox * 4.2 + rng.nextGaussian() * 0.85);
                vy = (float) rng.nextDouble(1.1, 3.2);
                vz = (float) (oz * 4.2 + rng.nextGaussian() * 0.85);
                wx = (float) rng.nextDouble(-8.0, 8.0);
                wy = (float) rng.nextDouble(-8.0, 8.0);
                wz = (float) rng.nextDouble(-8.0, 8.0);
            }

            // Asymmetric non-deterministic scale around ~0.35..0.82 per axis so slabs/splinters look varied
            float baseScale = isExplosion ? rng.nextFloat(0.46f, 0.88f) : rng.nextFloat(0.38f, 0.74f);
            float sx = baseScale * rng.nextFloat(0.75f, 1.25f);
            float sy = baseScale * rng.nextFloat(0.75f, 1.25f);
            float sz = baseScale * rng.nextFloat(0.75f, 1.25f);

            // Random unit quaternion orientation
            double u1 = rng.nextDouble();
            double u2 = rng.nextDouble(0.0, Math.PI * 2.0);
            double u3 = rng.nextDouble(0.0, Math.PI * 2.0);
            double sq1 = Math.sqrt(Math.max(0.0, 1.0 - u1));
            double sq2 = Math.sqrt(u1);
            float qx = (float) (sq1 * Math.sin(u2));
            float qy = (float) (sq1 * Math.cos(u2));
            float qz = (float) (sq2 * Math.sin(u3));
            float qw = (float) (sq2 * Math.cos(u3));

            float maxLifeJitter = Math.max(0.6f, lifetimeSec * rng.nextFloat(0.80f, 1.20f));
            ShardRigidBody body = new ShardRigidBody(
                    slot.slotIndex,
                    vis.textureId(),
                    vis.pbrFlags(),
                    vis.encodedLightSlot(),
                    px, py, pz,
                    vx, vy, vz,
                    wx, wy, wz,
                    qx, qy, qz, qw,
                    sx, sy, sz,
                    mesh.boundingRadius(),
                    mesh.invInertiaX(), mesh.invInertiaY(), mesh.invInertiaZ(),
                    maxLifeJitter
            );

            synchronized (shardLock) {
                while (activeShards.size() >= cap) {
                    activeShards.pollFirst();
                }
                activeShards.addLast(body);
            }
        }
    }

    /**
     * Advances rigid-body shards by elapsed frame time (sub-stepped at 60Hz) and collides them against
     * world block {@link VoxelShape} AABBs (or floor plane {@code y >= 0} if {@code level == null}).
     */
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

    /**
     * Explicit delta-time simulation step (used by both runtime loop and deterministic physics tests).
     */
    public void stepSimulation(Level level, float dtSec) {
        if (dtSec <= 0.0f) return;
        stepAccumulatorSec += dtSec;
        int substeps = 0;
        while (stepAccumulatorSec >= FIXED_DT && substeps < 4) {
            stepAccumulatorSec -= FIXED_DT;
            stepFixed(level, FIXED_DT);
            substeps++;
        }
        if (stepAccumulatorSec > FIXED_DT * 2.0f) {
            stepAccumulatorSec = 0.0f;
        }
    }

    private void stepFixed(Level level, float dt) {
        float[] windVel = new float[3];
        WindFieldSystem.getInstance().sampleWindVelocity(0.0, 64.0, 0.0, WindFieldSystem.getInstance().getShaderTimeSec(), windVel);
        float windX = windVel[0];
        float windZ = windVel[2];

        synchronized (shardLock) {
            if (activeShards.isEmpty()) return;

            var it = activeShards.iterator();
            while (it.hasNext()) {
                ShardRigidBody b = it.next();
                b.ageSec += dt;
                if (b.ageSec >= b.maxLifetimeSec) {
                    it.remove();
                    continue;
                }

                // Snapshot previous pose for partialTick interpolation
                b.prevX = b.posX;
                b.prevY = b.posY;
                b.prevZ = b.posZ;
                b.prevQx = b.qx;
                b.prevQy = b.qy;
                b.prevQz = b.qz;
                b.prevQw = b.qw;

                if (b.sleeping) {
                    continue;
                }

                // 1. Gravity + aerodynamic wind drag
                b.vy += GRAVITY_MPS2 * dt;
                b.vx += (windX - b.vx) * WIND_DRAG_GAIN * dt;
                b.vz += (windZ - b.vz) * WIND_DRAG_GAIN * dt;

                b.vx *= LINEAR_DAMPING;
                b.vy *= LINEAR_DAMPING;
                b.vz *= LINEAR_DAMPING;
                b.wx *= ANGULAR_DAMPING;
                b.wy *= ANGULAR_DAMPING;
                b.wz *= ANGULAR_DAMPING;

                // 2. Integrate position & quaternion orientation
                b.posX += b.vx * dt;
                b.posY += b.vy * dt;
                b.posZ += b.vz * dt;

                integrateQuaternion(b, dt);

                // 3. World terrain VoxelShape AABB collision (or floor plane fallback when level == null)
                boolean grounded = collideWithEnvironment(level, b);

                // 4. Velocity sleep settle
                float linSq = b.vx * b.vx + b.vy * b.vy + b.vz * b.vz;
                float angSq = b.wx * b.wx + b.wy * b.wy + b.wz * b.wz;
                if (grounded && linSq < SLEEP_LIN_SPEED_SQ && angSq < SLEEP_ANG_SPEED_SQ) {
                    b.vx = b.vy = b.vz = 0.0f;
                    b.wx = b.wy = b.wz = 0.0f;
                    b.sleeping = true;
                }
            }
        }
    }

    /**
     * Submits all active live fracture shards directly to {@link VulkanTLAS} Tier 2
     * as transformed instances referencing {@link VoronoiShardPrototypePool} GPU BLASes (zero Entity!).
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
        synchronized (shardLock) {
            if (activeShards.isEmpty()) return;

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

                // Nlerp quaternion between prev and curr for silky 144Hz+ tumble interpolation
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

                float sx = b.scaleX * fade;
                float sy = b.scaleY * fade;
                float sz = b.scaleZ * fade;

                // Rotation matrix (unit quaternion) scaled by (sx, sy, sz) into row-major 3x4 affine
                float xx = qx * qx, yy = qy * qy, zz = qz * qz;
                float xy = qx * qy, xz = qx * qz, yz = qy * qz;
                float wx = qw * qx, wy = qw * qy, wz = qw * qz;

                float r00 = (1.0f - 2.0f * (yy + zz)) * sx;
                float r01 = (2.0f * (xy - wz)) * sy;
                float r02 = (2.0f * (xz + wy)) * sz;

                float r10 = (2.0f * (xy + wz)) * sx;
                float r11 = (1.0f - 2.0f * (xx + zz)) * sy;
                float r12 = (2.0f * (yz - wx)) * sz;

                float r20 = (2.0f * (xz - wy)) * sx;
                float r21 = (2.0f * (yz + wx)) * sy;
                float r22 = (1.0f - 2.0f * (xx + yy)) * sz;

                float[] mat3x4 = new float[]{
                        r00, r01, r02, (float) ix,
                        r10, r11, r12, (float) iy,
                        r20, r21, r22, (float) iz
                };

                tlas.addInstance(
                        blas,
                        mat3x4,
                        tlas.getInstanceCount(),
                        0x01,
                        0,
                        b.textureId,
                        VulkanTLAS.INSTANCE_FLAG_SOLID_OPAQUE,
                        b.pbrFlags,
                        b.encodedEntitySlotLight
                );
            }
        }
    }

    public int getActiveShardCount() {
        synchronized (shardLock) {
            return activeShards.size();
        }
    }

    public void clearAll() {
        synchronized (shardLock) {
            activeShards.clear();
        }
        recentExplosionBlockNs.clear();
        stepAccumulatorSec = 0.0f;
        lastTickNanos = 0L;
    }

    public void shutdown() {
        clearAll();
        VoronoiShardPrototypePool.getInstance().shutdown();
    }

    /**
     * Live non-Entity rigid-body fracture shard with double-buffered interpolation for tear-free HWRT.
     */
    public static final class ShardRigidBody {
        public final int prototypeSlot;
        public final int textureId;
        public final int pbrFlags;
        public final int encodedEntitySlotLight;

        // World center-of-mass pose (prev + curr for partialTick interpolation)
        public double prevX, prevY, prevZ;
        public double posX, posY, posZ;
        public float vx, vy, vz;

        // BEPU unit quaternion + angular velocity
        public float prevQx, prevQy, prevQz, prevQw;
        public float qx, qy, qz, qw;
        public float wx, wy, wz;

        // Non-uniform shard scale & inertia properties
        public float scaleX, scaleY, scaleZ;
        public float collisionRadius;
        public float invInertiaX, invInertiaY, invInertiaZ;

        public float ageSec = 0.0f;
        public float maxLifetimeSec;
        public boolean sleeping = false;

        ShardRigidBody(
                int prototypeSlot,
                int textureId,
                int pbrFlags,
                int encodedEntitySlotLight,
                double x, double y, double z,
                float vx, float vy, float vz,
                float wx, float wy, float wz,
                float qx, float qy, float qz, float qw,
                float sx, float sy, float sz,
                float baseRadius,
                float invIx, float invIy, float invIz,
                float maxLifetimeSec) {
            this.prototypeSlot = prototypeSlot;
            this.textureId = textureId;
            this.pbrFlags = pbrFlags;
            this.encodedEntitySlotLight = encodedEntitySlotLight;
            this.prevX = this.posX = x;
            this.prevY = this.posY = y;
            this.prevZ = this.posZ = z;
            this.vx = vx;
            this.vy = vy;
            this.vz = vz;
            this.prevQx = this.qx = qx;
            this.prevQy = this.qy = qy;
            this.prevQz = this.qz = qz;
            this.prevQw = this.qw = qw;
            this.wx = wx;
            this.wy = wy;
            this.wz = wz;
            this.scaleX = sx;
            this.scaleY = sy;
            this.scaleZ = sz;
            float maxScale = Math.max(sx, Math.max(sy, sz));
            this.collisionRadius = Math.max(0.055f, baseRadius * maxScale * 0.78f);
            this.invInertiaX = invIx;
            this.invInertiaY = invIy;
            this.invInertiaZ = invIz;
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
}
