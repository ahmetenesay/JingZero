package net.chiretallyn.jing_zero.physics;

import jdk.incubator.vector.FloatVector;
import jdk.incubator.vector.IntVector;
import jdk.incubator.vector.VectorOperators;
import net.chiretallyn.jing_zero.safety.NaNForbidEngine;
import net.chiretallyn.bepu.physics.*;
import net.chiretallyn.bepu.physics.BodyDescription.BodyActivityDescription;
import net.chiretallyn.bepu.physics.collidables.*;
import net.chiretallyn.bepu.physics.collisiondetection.*;
import net.chiretallyn.bepu.physics.constraints.DistanceLimit;
import net.chiretallyn.bepu.physics.constraints.SpringSettings;
import net.chiretallyn.bepu.utilities.*;
import net.chiretallyn.bepu.utilities.memory.BufferPool;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.decoration.LeashFenceKnotEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.ArrayList;
import java.util.List;

/**
 * <h1>BepuLeashChain</h1>
 * Real-time BEPUphysics v2 multi-segment simulated leash chain connecting an attached entity
 * (Mob) and its holder (Player / Fence Knot / Boat / Entity).
 * <p>
 * <ul>
 *   <li>Simulates {@value #INTERIOR_NODES} dynamic {@link Sphere} chain nodes flanked by 2 kinematic endpoint
 *       anchors using {@value #SEGMENT_COUNT} BEPU {@link DistanceLimit} stretch links AND
 *       {@value #BEND_CONSTRAINT_COUNT} 2-hop flexural bending stiffness {@link DistanceLimit} springs so a thick
 *       braided rope bends gradually according to its stiffness instead of folding sharply like thread.</li>
 *   <li>Drives travelling multi-frequency spatial wind waves directly on {@link FloatVector} lanes inside
 *       {@link IPoseIntegratorCallbacks} so suspended ropes sway organically in open air.</li>
 *   <li>Collides rope segments against BOTH solid world block {@link VoxelShape} AABBs and nearby world
 *       {@link Entity} bounding boxes via BEPU {@link Statics} {@link Box} colliders while eliminating
 *       self-collision chatter between adjacent chain nodes.</li>
 * </ul>
 */
public final class BepuLeashChain implements AutoCloseable {

    public static final int INTERIOR_NODES = 16;
    public static final int TOTAL_NODES = INTERIOR_NODES + 2; // 0 = mob anchor, 1..16 = dynamic beads, 17 = holder anchor
    public static final int SEGMENT_COUNT = TOTAL_NODES - 1;
    public static final int BEND_CONSTRAINT_COUNT = TOTAL_NODES - 2; // 2-hop bending stiffness constraints

    private static final float NODE_RADIUS = 0.042f; // Matches 3D braided thick rope radius (~8.4cm diameter)
    private static final float NODE_MASS = 0.48f; // Heavier braided rope mass for calm, weighty swing
    private static final float MIN_REST_LENGTH = 3.2f;
    private static final float MAX_NATURAL_REST_LENGTH = 6.0f;
    private static final float BREAK_DISTANCE = 10.0f;
    private static final float MAX_ANCHOR_IMPULSE_SPEED = 6.5f;
    private static final float MAX_NODE_SPEED = 3.8f;
    private static final float FIXED_STEP_DT = 1.0f / 60.0f;
    private static final float TELEPORT_SNAP_DIST_SQ = 18.0f * 18.0f;
    private static final float REANCHOR_ORIGIN_DIST_SQ = 96.0f * 96.0f;
    private final ConstraintHandle[] bendHandles = new ConstraintHandle[BEND_CONSTRAINT_COUNT];

    private final BufferPool pool;
    private final Simulation simulation;
    private final LeashPoseIntegratorCallbacks poseCallbacks;
    private final BodyHandle mobAnchorHandle;
    private final BodyHandle holderAnchorHandle;
    private final BodyHandle[] nodeHandles = new BodyHandle[INTERIOR_NODES];
    private final ConstraintHandle[] linkHandles = new ConstraintHandle[SEGMENT_COUNT];
    private final List<StaticHandle> activeEnvStatics = new ArrayList<>();
    private final List<TypedIndex> activeCustomShapes = new ArrayList<>();
    private final TypedIndex sharedUnitCubeShape;
    // Double-buffered world-space node snapshots (prev/curr) for tear-free partialTick render interpolation
    private final double[] prevNodesWorld = new double[TOTAL_NODES * 3];
    private final TypedIndex nodeShapeIndex;

    // Origin anchor in world FP64 coordinates for full precision anywhere in the Minecraft world
    private double originX;
    private double originY;
    private double originZ;
    private final double[] currNodesWorld = new double[TOTAL_NODES * 3];
    private final Object snapshotLock = new Object();
    private long envCacheHash = Long.MIN_VALUE;
    private long lastColliderSyncTick = Long.MIN_VALUE;
    private double lastColliderAx, lastColliderAy, lastColliderAz;
    private double lastColliderBx, lastColliderBy, lastColliderBz;

    private float accumulatorSec = 0.0f;
    private float currentRestLength = MIN_REST_LENGTH;
    public BepuLeashChain(double ax, double ay, double az, double bx, double by, double bz, long nowTick) {
        this.originX = Math.floor(bx) + 0.5;
        this.originY = Math.floor(by) + 0.5;
        this.originZ = Math.floor(bz) + 0.5;
        this.lastTickTimestamp = nowTick;

        this.pool = new BufferPool();
        this.poseCallbacks = new LeashPoseIntegratorCallbacks(new Vector3(0.0f, -9.81f, 0.0f), 0.88f, 0.92f);
        this.simulation = Simulation.Create(
                pool,
                new LeashNarrowPhaseCallbacks(),
                poseCallbacks,
                new SolveDescription(6, 2)
        );

        Sphere nodeSphere = new Sphere(NODE_RADIUS);
        this.nodeShapeIndex = simulation.Shapes.Add(nodeSphere);
        this.sharedUnitCubeShape = simulation.Shapes.Add(new Box(1.0f, 1.0f, 1.0f));
        BodyInertia nodeInertia = nodeSphere.ComputeInertia(NODE_MASS);
        CollidableDescription nodeCollidable = new CollidableDescription(nodeShapeIndex, 0.05f);
        CollidableDescription anchorCollidable = new CollidableDescription(new TypedIndex(), 0.0f);
        BodyActivityDescription activeAlways = new BodyActivityDescription(-1.0f);

        Vector3 localA = toLocal(ax, ay, az);
        Vector3 localB = toLocal(bx, by, bz);

        this.mobAnchorHandle = simulation.Bodies.Add(
                BodyDescription.CreateKinematic(new RigidPose(localA, Quaternion.Identity()), anchorCollidable, activeAlways));
        this.holderAnchorHandle = simulation.Bodies.Add(
                BodyDescription.CreateKinematic(new RigidPose(localB, Quaternion.Identity()), anchorCollidable, activeAlways));

        float directDist = Vector3.Distance(localA, localB);
        this.currentRestLength = computeTargetRestLength(directDist);
        float maxSegLen = Math.max(0.06f, currentRestLength / SEGMENT_COUNT);
        SpringSettings stretchSpring = new SpringSettings(26.0f, 0.88f);
        SpringSettings bendSpring = new SpringSettings(11.0f, 0.85f);

        BodyHandle prevHandle = mobAnchorHandle;
        for (int i = 0; i < INTERIOR_NODES; i++) {
            float t = (float) (i + 1) / SEGMENT_COUNT;
            float sag = -0.35f * (4.0f * t * (1.0f - t));
            Vector3 p = new Vector3(
                    localA.X + (localB.X - localA.X) * t,
                    localA.Y + (localB.Y - localA.Y) * t + sag,
                    localA.Z + (localB.Z - localA.Z) * t
            );
            BodyHandle bh = simulation.Bodies.Add(
                    BodyDescription.CreateDynamic(new RigidPose(p, Quaternion.Identity()), nodeInertia, nodeCollidable, activeAlways));
            nodeHandles[i] = bh;
            linkHandles[i] = simulation.Solver.Add(prevHandle, bh,
                    new DistanceLimit(Vector3.Zero(), Vector3.Zero(), 0.0f, maxSegLen, stretchSpring.copy()));
            prevHandle = bh;
        }
        linkHandles[SEGMENT_COUNT - 1] = simulation.Solver.Add(prevHandle, holderAnchorHandle,
                new DistanceLimit(Vector3.Zero(), Vector3.Zero(), 0.0f, maxSegLen, stretchSpring.copy()));

        // 2-hop flexural bending stiffness constraints prevent kinking and enforce finite bend radius
        float minBend2Hop = maxSegLen * 1.66f;
        float maxBend2Hop = maxSegLen * 2.02f;
        for (int i = 0; i < BEND_CONSTRAINT_COUNT; i++) {
            BodyHandle bodyA = (i == 0) ? mobAnchorHandle : nodeHandles[i - 1];
            BodyHandle bodyB = (i + 2 == TOTAL_NODES - 1) ? holderAnchorHandle : nodeHandles[i + 1];
            bendHandles[i] = simulation.Solver.Add(bodyA, bodyB,
                    new DistanceLimit(Vector3.Zero(), Vector3.Zero(), minBend2Hop, maxBend2Hop, bendSpring.copy()));
        }

        captureSnapshot(true);
    }
    private long lastTickTimestamp = 0L;
    private volatile boolean disposed = false;

    private static void clampSpeed(Vector3 v, float maxSpeed) {
        float lenSq = v.X * v.X + v.Y * v.Y + v.Z * v.Z;
        if (lenSq > maxSpeed * maxSpeed && lenSq > 1e-8f) {
            float inv = maxSpeed / (float) Math.sqrt(lenSq);
            v.X *= inv;
            v.Y *= inv;
            v.Z *= inv;
        }
    }

    private Vector3 toLocal(double wx, double wy, double wz) {
        return new Vector3((float) (wx - originX), (float) (wy - originY), (float) (wz - originZ));
    }

    private static float getConfiguredSnapDistance() {
        return net.chiretallyn.jing_zero.ui.physics.JZPhysicsConfig.getInstance().leashSnapDistance;
    }

    private static float computeTargetRestLength(float directDist) {
        float snapDist = Math.max(4.0f, getConfiguredSnapDistance());
        float maxRest = Math.max(MAX_NATURAL_REST_LENGTH * 0.65f, snapDist * 0.78f);
        float relaxed = Math.max(MIN_REST_LENGTH, directDist * 1.05f + 0.25f);
        return Math.min(maxRest, relaxed);
    }

    /**
     * Advances this BEPU leash simulation against nearby world block &amp; entity geometry.
     */
    public synchronized void step(
            Level level,
            float dtSec,
            double ax, double ay, double az,
            double bx, double by, double bz,
            long nowTick) {
        step(level, null, null, dtSec, ax, ay, az, bx, by, bz, nowTick);
    }

    /**
     * Advances this BEPU leash simulation against world blocks AND nearby entities (excluding {@code mobEntity} &amp; {@code holderEntity}).
     */
    public synchronized void step(
            Level level,
            Entity mobEntity,
            Entity holderEntity,
            float dtSec,
            double ax, double ay, double az,
            double bx, double by, double bz,
            long nowTick) {
        stepInternal(level, mobEntity, holderEntity, null, dtSec, ax, ay, az, bx, by, bz, nowTick);
    }

    /**
     * Advances this BEPU leash simulation with explicit block/entity collider boxes (headless / unit-test friendly).
     */
    public synchronized void stepWithBoxes(
            List<BlockColliderBox> explicitBoxes,
            float dtSec,
            double ax, double ay, double az,
            double bx, double by, double bz,
            long nowTick) {
        stepInternal(null, null, null, explicitBoxes, dtSec, ax, ay, az, bx, by, bz, nowTick);
    }

    private void stepInternal(
            Level level,
            Entity mobEntity,
            Entity holderEntity,
            List<BlockColliderBox> explicitBoxes,
            float dtSec,
            double ax, double ay, double az,
            double bx, double by, double bz,
            long nowTick) {
        if (disposed) return;
        this.lastTickTimestamp = nowTick;

        float clampedDt = NaNForbidEngine.clampTickDeltaSec(dtSec, NaNForbidEngine.Domain.PHYSICS_BEPU);
        clampedDt = Math.min(clampedDt, 0.1f);
        ax = NaNForbidEngine.sanitizeCoord(ax, NaNForbidEngine.Domain.PHYSICS_BEPU);
        ay = NaNForbidEngine.sanitizeVerticalCoord(ay, NaNForbidEngine.Domain.PHYSICS_BEPU);
        az = NaNForbidEngine.sanitizeCoord(az, NaNForbidEngine.Domain.PHYSICS_BEPU);
        bx = NaNForbidEngine.sanitizeCoord(bx, NaNForbidEngine.Domain.PHYSICS_BEPU);
        by = NaNForbidEngine.sanitizeVerticalCoord(by, NaNForbidEngine.Domain.PHYSICS_BEPU);
        bz = NaNForbidEngine.sanitizeCoord(bz, NaNForbidEngine.Domain.PHYSICS_BEPU);

        // 1. Shift local simulation origin if holder traveled far away (preserves full FP32 precision)
        double odx = bx - originX;
        double ody = by - originY;
        double odz = bz - originZ;
        if (odx * odx + ody * ody + odz * odz > REANCHOR_ORIGIN_DIST_SQ) {
            reanchorOrigin(bx, by, bz);
        }

        Vector3 targetA = toLocal(ax, ay, az);
        Vector3 targetB = toLocal(bx, by, bz);

        BodyReference mobRef = simulation.Bodies.GetBodyReference(mobAnchorHandle);
        BodyReference holderRef = simulation.Bodies.GetBodyReference(holderAnchorHandle);
        Vector3 curA = mobRef.Pose().Position;
        Vector3 curB = holderRef.Pose().Position;

        // 2. If either endpoint teleported abruptly (> 18m in one step), reset the rope cleanly instead of exploding
        float jumpASq = Vector3.DistanceSquared(curA, targetA);
        float jumpBSq = Vector3.DistanceSquared(curB, targetB);
        if (jumpASq > TELEPORT_SNAP_DIST_SQ || jumpBSq > TELEPORT_SNAP_DIST_SQ) {
            resetNodesBetween(targetA, targetB);
            curA = targetA;
            curB = targetB;
        }

        // 3. Update rope segment stretch limits & 2-hop flexural bending stiffness bounds
        float endDist = Vector3.Distance(targetA, targetB);
        float desiredRest = computeTargetRestLength(endDist);
        if (Math.abs(desiredRest - currentRestLength) > 0.04f) {
            currentRestLength = currentRestLength * 0.7f + desiredRest * 0.3f;
            float segMax = Math.max(0.06f, currentRestLength / SEGMENT_COUNT);
            SpringSettings stretchSpring = new SpringSettings(26.0f, 0.88f);
            for (ConstraintHandle ch : linkHandles) {
                simulation.Solver.ApplyDescriptionWithoutWaking(ch,
                        new DistanceLimit(Vector3.Zero(), Vector3.Zero(), 0.0f, segMax, stretchSpring));
            }
            float minBend = segMax * 1.66f;
            float maxBend = segMax * 2.02f;
            SpringSettings bendSpring = new SpringSettings(11.0f, 0.85f);
            for (ConstraintHandle bh : bendHandles) {
                simulation.Solver.ApplyDescriptionWithoutWaking(bh,
                        new DistanceLimit(Vector3.Zero(), Vector3.Zero(), minBend, maxBend, bendSpring));
            }
        }

        // 4. Sync static world block colliders AND nearby Entity bounding boxes around the rope.
        // Throttled to 5 Hz (every 4 world ticks) or significant endpoint move (> 0.75 blocks)
        // so rendering frames never stall rebuilding hundreds of BEPU static broadphase boxes per leash.
        if (level != null) {
            double moveASq = (ax - lastColliderAx) * (ax - lastColliderAx)
                    + (ay - lastColliderAy) * (ay - lastColliderAy)
                    + (az - lastColliderAz) * (az - lastColliderAz);
            double moveBSq = (bx - lastColliderBx) * (bx - lastColliderBx)
                    + (by - lastColliderBy) * (by - lastColliderBy)
                    + (bz - lastColliderBz) * (bz - lastColliderBz);
            if (lastColliderSyncTick == Long.MIN_VALUE
                    || Math.abs(nowTick - lastColliderSyncTick) >= 4L
                    || moveASq > 0.56 || moveBSq > 0.56) {
                lastColliderSyncTick = nowTick;
                lastColliderAx = ax;
                lastColliderAy = ay;
                lastColliderAz = az;
                lastColliderBx = bx;
                lastColliderBy = by;
                lastColliderBz = bz;
                syncLevelAndEntityColliders(level, mobEntity, holderEntity,
                        Math.min(ax, bx), Math.min(ay, by) - 1.0, Math.min(az, bz),
                        Math.max(ax, bx), Math.max(ay, by) + 1.0, Math.max(az, bz));
            }
        } else if (explicitBoxes != null) {
            syncExplicitColliders(explicitBoxes);
        }

        // 5. Single bounded BEPU Simulation step per call (prevents frame-time spiral of death under load!)
        float subDt = Math.min(0.025f, Math.max(1.0f / 120.0f, clampedDt));
        accumulatorSec = 0.0f;

        Vector3 velA = new Vector3((targetA.X - curA.X) / clampedDt, (targetA.Y - curA.Y) / clampedDt, (targetA.Z - curA.Z) / clampedDt);
        Vector3 velB = new Vector3((targetB.X - curB.X) / clampedDt, (targetB.Y - curB.Y) / clampedDt, (targetB.Z - curB.Z) / clampedDt);
        clampSpeed(velA, MAX_ANCHOR_IMPULSE_SPEED);
        clampSpeed(velB, MAX_ANCHOR_IMPULSE_SPEED);

        mobRef.setVelocity(new BodyVelocity(velA, Vector3.Zero()));
        holderRef.setVelocity(new BodyVelocity(velB, Vector3.Zero()));

        // Calm, subtle atmospheric breeze attenuated strongly when pulled taut
        float snapDist = Math.max(4.0f, getConfiguredSnapDistance());
        float tension = Math.max(0.0f, Math.min(1.0f, (endDist - snapDist * 0.35f) / Math.max(1.0f, snapDist * 0.45f)));
        poseCallbacks.updateWindField((1.0f - 0.90f * tension) * 0.10f, subDt);

        simulation.Timestep(subDt, null);

        // Clamp residual bead speeds so rapid player turns or teleports never cause comical flinging
        for (BodyHandle bh : nodeHandles) {
            BodyReference nr = simulation.Bodies.GetBodyReference(bh);
            BodyVelocity bv = nr.Velocity();
            float vx = bv.Linear.X, vy = bv.Linear.Y, vz = bv.Linear.Z;
            float speedSq = vx * vx + vy * vy + vz * vz;
            if (speedSq > MAX_NODE_SPEED * MAX_NODE_SPEED && speedSq > 1e-8f) {
                float inv = MAX_NODE_SPEED / (float) Math.sqrt(speedSq);
                bv.Linear.X = vx * inv;
                bv.Linear.Y = vy * inv;
                bv.Linear.Z = vz * inv;
                nr.setVelocity(bv);
            }
        }

        // Pin kinematic endpoints strictly to exact world anchors at step completion so visual endpoints never lag
        mobRef.setPose(new RigidPose(targetA, Quaternion.Identity()));
        holderRef.setPose(new RigidPose(targetB, Quaternion.Identity()));

        captureSnapshot(false);
    }

    private void reanchorOrigin(double newBx, double newBy, double newBz) {
        double newOx = Math.floor(newBx) + 0.5;
        double newOy = Math.floor(newBy) + 0.5;
        double newOz = Math.floor(newBz) + 0.5;
        float shiftX = (float) (originX - newOx);
        float shiftY = (float) (originY - newOy);
        float shiftZ = (float) (originZ - newOz);

        shiftBody(mobAnchorHandle, shiftX, shiftY, shiftZ);
        shiftBody(holderAnchorHandle, shiftX, shiftY, shiftZ);
        for (BodyHandle bh : nodeHandles) {
            shiftBody(bh, shiftX, shiftY, shiftZ);
        }
        originX = newOx;
        originY = newOy;
        originZ = newOz;
        envCacheHash = Long.MIN_VALUE;
    }

    private void resetNodesBetween(Vector3 localA, Vector3 localB) {
        BodyReference mobRef = simulation.Bodies.GetBodyReference(mobAnchorHandle);
        BodyReference holderRef = simulation.Bodies.GetBodyReference(holderAnchorHandle);
        mobRef.setMotionState(new BodyProperties.MotionState(new RigidPose(localA, Quaternion.Identity()), new BodyVelocity()));
        holderRef.setMotionState(new BodyProperties.MotionState(new RigidPose(localB, Quaternion.Identity()), new BodyVelocity()));

        float directDist = Vector3.Distance(localA, localB);
        currentRestLength = computeTargetRestLength(directDist);
        for (int i = 0; i < INTERIOR_NODES; i++) {
            float t = (float) (i + 1) / SEGMENT_COUNT;
            float sag = -0.30f * (4.0f * t * (1.0f - t));
            Vector3 p = new Vector3(
                    localA.X + (localB.X - localA.X) * t,
                    localA.Y + (localB.Y - localA.Y) * t + sag,
                    localA.Z + (localB.Z - localA.Z) * t
            );
            BodyReference nr = simulation.Bodies.GetBodyReference(nodeHandles[i]);
            nr.setMotionState(new BodyProperties.MotionState(new RigidPose(p, Quaternion.Identity()), new BodyVelocity()));
        }
    }

    private void shiftBody(BodyHandle handle, float dx, float dy, float dz) {
        BodyReference ref = simulation.Bodies.GetBodyReference(handle);
        RigidPose p = ref.Pose();
        ref.setPose(new RigidPose(new Vector3(p.Position.X + dx, p.Position.Y + dy, p.Position.Z + dz), p.Orientation));
    }

    private void syncLevelAndEntityColliders(
            Level level,
            Entity mobEntity,
            Entity holderEntity,
            double minX, double minY, double minZ,
            double maxX, double maxY, double maxZ) {
        int x0 = (int) Math.floor(minX) - 1;
        int y0 = (int) Math.floor(minY) - 1;
        int z0 = (int) Math.floor(minZ) - 1;
        int x1 = (int) Math.floor(maxX) + 1;
        int y1 = (int) Math.floor(maxY) + 1;
        int z1 = (int) Math.floor(maxZ) + 1;

        if (x1 - x0 > 8) {
            int mx = (x0 + x1) >> 1;
            x0 = mx - 4;
            x1 = mx + 4;
        }
        if (y1 - y0 > 6) {
            int my = (y0 + y1) >> 1;
            y0 = my - 3;
            y1 = my + 3;
        }
        if (z1 - z0 > 8) {
            int mz = (z0 + z1) >> 1;
            z0 = mz - 4;
            z1 = mz + 4;
        }

        long hash = ((long) x0 * 73856093L) ^ ((long) y0 * 19349663L) ^ ((long) z0 * 83492791L)
                ^ ((long) x1 * 49979687L) ^ ((long) y1 * 15485863L) ^ ((long) z1 * 32452843L);

        BlockPos.MutableBlockPos mpos = new BlockPos.MutableBlockPos();
        int nonEmptyBlocks = 0;
        for (int bx = x0; bx <= x1; bx++) {
            for (int by = y0; by <= y1; by++) {
                for (int bz = z0; bz <= z1; bz++) {
                    mpos.set(bx, by, bz);
                    BlockState state = level.getBlockState(mpos);
                    if (!state.isAir()) {
                        nonEmptyBlocks++;
                        hash = hash * 31L + state.hashCode() + (((long) bx & 0xFFL) << 16) + by + bz;
                    }
                }
            }
        }

        // Gather nearby world entities (horses, villagers, boats, players, armor stands, etc.)
        AABB entityQueryBox = new AABB(x0, y0, z0, x1 + 1.0, y1 + 1.0, z1 + 1.0);
        List<Entity> nearbyEntities = level.getEntities((Entity) null, entityQueryBox, e ->
                e != null && e != mobEntity && e != holderEntity
                        && e.isAlive() && !e.isSpectator()
                        && !(e instanceof LeashFenceKnotEntity));
        int entityLimit = Math.min(8, nearbyEntities.size());
        for (int ei = 0; ei < entityLimit; ei++) {
            AABB ebb = nearbyEntities.get(ei).getBoundingBox();
            // Coarse 0.25-block quantization prevents rebuilding the entire static BVH on tiny micro-movements
            hash = hash * 31L
                    + Math.round(ebb.minX * 4.0)
                    ^ (Math.round(ebb.minY * 4.0) << 12)
                    ^ (Math.round(ebb.maxZ * 4.0) << 24);
        }

        if (hash == envCacheHash) {
            return;
        }
        envCacheHash = hash;

        clearEnvStatics();
        if (nonEmptyBlocks == 0 && entityLimit == 0) {
            return;
        }

        int added = 0;
        for (int bx = x0; bx <= x1 && added < 64; bx++) {
            for (int by = y0; by <= y1 && added < 64; by++) {
                for (int bz = z0; bz <= z1 && added < 64; bz++) {
                    mpos.set(bx, by, bz);
                    BlockState state = level.getBlockState(mpos);
                    if (state.isAir()) continue;
                    VoxelShape shape = state.getCollisionShape(level, mpos);
                    if (shape.isEmpty()) continue;

                    List<AABB> aabbs = shape.toAabbs();
                    for (AABB aabb : aabbs) {
                        float sx = (float) Math.max(0.05, aabb.maxX - aabb.minX);
                        float sy = (float) Math.max(0.05, aabb.maxY - aabb.minY);
                        float sz = (float) Math.max(0.05, aabb.maxZ - aabb.minZ);
                        double cx = bx + (aabb.minX + aabb.maxX) * 0.5;
                        double cy = by + (aabb.minY + aabb.maxY) * 0.5;
                        double cz = bz + (aabb.minZ + aabb.maxZ) * 0.5;

                        TypedIndex boxIdx;
                        if (Math.abs(sx - 1.0f) < 1e-3f && Math.abs(sy - 1.0f) < 1e-3f && Math.abs(sz - 1.0f) < 1e-3f) {
                            boxIdx = sharedUnitCubeShape;
                        } else {
                            boxIdx = simulation.Shapes.Add(new Box(sx, sy, sz));
                            activeCustomShapes.add(boxIdx);
                        }
                        activeEnvStatics.add(simulation.Statics.Add(
                                new StaticDescription(toLocal(cx, cy, cz), Quaternion.Identity(), boxIdx)));
                        added++;
                        if (added >= 64) break;
                    }
                }
            }
        }

        // Register nearby Entity AABB colliders so the braided leash wraps physically over creatures & boats too
        for (int ei = 0; ei < entityLimit; ei++) {
            AABB ebb = nearbyEntities.get(ei).getBoundingBox();
            float sx = (float) Math.max(0.15, ebb.getXsize());
            float sy = (float) Math.max(0.15, ebb.getYsize());
            float sz = (float) Math.max(0.15, ebb.getZsize());
            double cx = (ebb.minX + ebb.maxX) * 0.5;
            double cy = (ebb.minY + ebb.maxY) * 0.5;
            double cz = (ebb.minZ + ebb.maxZ) * 0.5;
            TypedIndex entBox = simulation.Shapes.Add(new Box(sx, sy, sz));
            activeCustomShapes.add(entBox);
            activeEnvStatics.add(simulation.Statics.Add(
                    new StaticDescription(toLocal(cx, cy, cz), Quaternion.Identity(), entBox)));
        }
    }

    private void syncExplicitColliders(List<BlockColliderBox> boxes) {
        long h = boxes.size();
        for (BlockColliderBox b : boxes) {
            h = h * 31L + Double.hashCode(b.centerX()) ^ Double.hashCode(b.centerY()) ^ Double.hashCode(b.centerZ());
        }
        if (h == envCacheHash) return;
        envCacheHash = h;
        clearEnvStatics();
        for (BlockColliderBox b : boxes) {
            TypedIndex idx = simulation.Shapes.Add(new Box(
                    Math.max(0.05f, b.sizeX()),
                    Math.max(0.05f, b.sizeY()),
                    Math.max(0.05f, b.sizeZ())
            ));
            activeCustomShapes.add(idx);
            activeEnvStatics.add(simulation.Statics.Add(
                    new StaticDescription(toLocal(b.centerX(), b.centerY(), b.centerZ()), Quaternion.Identity(), idx)));
        }
    }

    private void clearEnvStatics() {
        for (StaticHandle sh : activeEnvStatics) {
            if (simulation.Statics.StaticExists(sh)) {
                simulation.Statics.Remove(sh);
            }
        }
        activeEnvStatics.clear();
        for (TypedIndex customIdx : activeCustomShapes) {
            if (customIdx != null && customIdx.Exists()) {
                try {
                    simulation.Shapes.Remove(customIdx);
                } catch (Throwable ignored) {
                }
            }
        }
        activeCustomShapes.clear();
    }

    /**
     * Snapshots current latest world node coordinates cleanly.
     */
    public void getLatestNodes(double[] outWorldNodes54) {
        synchronized (snapshotLock) {
            System.arraycopy(currNodesWorld, 0, outWorldNodes54, 0, TOTAL_NODES * 3);
        }
    }

    private void captureSnapshot(boolean copyToPrevToo) {
        synchronized (snapshotLock) {
            if (!copyToPrevToo) {
                System.arraycopy(currNodesWorld, 0, prevNodesWorld, 0, TOTAL_NODES * 3);
            }
            writeWorldNode(0, mobAnchorHandle);
            for (int i = 0; i < INTERIOR_NODES; i++) {
                writeWorldNode(i + 1, nodeHandles[i]);
            }
            writeWorldNode(TOTAL_NODES - 1, holderAnchorHandle);
            if (copyToPrevToo) {
                System.arraycopy(currNodesWorld, 0, prevNodesWorld, 0, TOTAL_NODES * 3);
            }
        }
    }

    private void writeWorldNode(int slot, BodyHandle handle) {
        Vector3 p = simulation.Bodies.GetBodyReference(handle).Pose().Position;
        int idx = slot * 3;
        currNodesWorld[idx] = originX + p.X;
        currNodesWorld[idx + 1] = originY + p.Y;
        currNodesWorld[idx + 2] = originZ + p.Z;
    }

    /**
     * Copies linearly interpolated node positions {@code [x0, y0, z0, ..., xN, yN, zN]} into {@code outWorldNodes54}.
     */
    public void getInterpolatedNodes(float partialTick, double[] outWorldNodes54) {
        double alpha = Math.max(0.0, Math.min(1.0, partialTick));
        synchronized (snapshotLock) {
            for (int i = 0; i < TOTAL_NODES * 3; i++) {
                double p0 = prevNodesWorld[i];
                double p1 = currNodesWorld[i];
                outWorldNodes54[i] = p0 + (p1 - p0) * alpha;
            }
        }
    }

    /**
     * Computes a physically plausible BEPU rope-aligned acceleration delta for the attached Mob based on
     * actual simulated rope direction near the collar and elastic rope extension.
     */
    public void computeMobPullImpulse(
            double mobX, double mobY, double mobZ,
            double holderX, double holderY, double holderZ,
            double followLeashMult,
            double[] outAccel3) {
        outAccel3[0] = 0.0;
        outAccel3[1] = 0.0;
        outAccel3[2] = 0.0;

        double dxDirect = holderX - mobX;
        double dyDirect = holderY - mobY;
        double dzDirect = holderZ - mobZ;
        double directDist = Math.sqrt(dxDirect * dxDirect + dyDirect * dyDirect + dzDirect * dzDirect);
        if (directDist <= 5.5 || directDist >= getConfiguredSnapDistance()) {
            return;
        }

        double dirX, dirY, dirZ;
        synchronized (snapshotLock) {
            double rx = currNodesWorld[6] - currNodesWorld[0];
            double ry = currNodesWorld[7] - currNodesWorld[1];
            double rz = currNodesWorld[8] - currNodesWorld[2];
            double rLen = Math.sqrt(rx * rx + ry * ry + rz * rz);
            if (rLen > 1e-4) {
                double ndx = dxDirect / directDist;
                double ndy = dyDirect / directDist;
                double ndz = dzDirect / directDist;
                double nrx = rx / rLen;
                double nry = ry / rLen;
                double nrz = rz / rLen;
                double mixX = nrx * 0.55 + ndx * 0.45;
                double mixY = nry * 0.55 + ndy * 0.45;
                double mixZ = nrz * 0.55 + ndz * 0.45;
                double mixLen = Math.sqrt(mixX * mixX + mixY * mixY + mixZ * mixZ);
                if (mixLen > 1e-4) {
                    dirX = mixX / mixLen;
                    dirY = mixY / mixLen;
                    dirZ = mixZ / mixLen;
                } else {
                    dirX = ndx;
                    dirY = ndy;
                    dirZ = ndz;
                }
            } else {
                dirX = dxDirect / directDist;
                dirY = dyDirect / directDist;
                dirZ = dzDirect / directDist;
            }
        }

        double stretch = Math.max(0.0, directDist - 5.5) / 4.5;
        double speedScale = Math.max(0.35, Math.min(2.5, followLeashMult));
        double magnitude = (0.12 + 0.52 * stretch * stretch) * speedScale;
        outAccel3[0] = dirX * magnitude;
        outAccel3[1] = dirY * magnitude;
        outAccel3[2] = dirZ * magnitude;
    }

    /**
     * Explicit AABB obstacle (blocks, fences, slabs, or external entities) supplied to BEPU Statics.
     */
    public record BlockColliderBox(double centerX, double centerY, double centerZ,
                                   float sizeX, float sizeY, float sizeZ) {
    }

    public long getLastTickTimestamp() {
        return lastTickTimestamp;
    }

    @Override
    public synchronized void close() {
        if (disposed) return;
        disposed = true;
        try {
            simulation.Dispose();
        } finally {
            pool.Clear();
        }
    }

    private static final class LeashNarrowPhaseCallbacks implements INarrowPhaseCallbacks {
        private final SpringSettings contactSpring = new SpringSettings(32.0f, 1.0f);

        @Override
        public void Initialize(Simulation simulation) {
        }

        @Override
        public boolean AllowContactGeneration(int workerIndex, CollidableReference a, CollidableReference b, float[] speculativeMargin) {
            return (a.Mobility() == CollidableReference.CollidableMobility.Static && b.Mobility() == CollidableReference.CollidableMobility.Dynamic)
                    || (b.Mobility() == CollidableReference.CollidableMobility.Static && a.Mobility() == CollidableReference.CollidableMobility.Dynamic);
        }

        @Override
        public boolean ConfigureContactManifold(int workerIndex, CollidablePair pair, ContactManifold.IContactManifold manifold, PairMaterialProperties pairMaterial) {
            pairMaterial.FrictionCoefficient = 0.65f;
            pairMaterial.MaximumRecoveryVelocity = 2.0f;
            pairMaterial.SpringSettings = contactSpring.copy();
            return true;
        }

        @Override
        public boolean AllowContactGeneration(int workerIndex, CollidablePair pair, int childIndexA, int childIndexB) {
            return true;
        }

        @Override
        public boolean ConfigureContactManifold(int workerIndex, CollidablePair pair, int childIndexA, int childIndexB, ContactManifold.ConvexContactManifold manifold) {
            return true;
        }

        @Override
        public void Dispose() {
        }
    }

    /**
     * SIMD {@link FloatVector} pose integrator computing gravity, exponential damping,
     * and travelling multi-harmonic spatial wind waves so ropes sway organically in open air.
     */
    private static final class LeashPoseIntegratorCallbacks implements IPoseIntegratorCallbacks {
        private final Vector3 gravity;
        private final float linearDamping;
        private final float angularDamping;
        private float windTimeSec = 0.0f;
        private volatile float windAmplitude = 0.0f;
        private FloatVector gravXDt, gravYDt, gravZDt;
        private FloatVector baseWindX, baseWindZ, spatialFreq, timePhaseVec, flutterAmpDt;
        private FloatVector linearDampFactor, angularDampFactor;

        LeashPoseIntegratorCallbacks(Vector3 gravity, float linearDamping, float angularDamping) {
            this.gravity = gravity;
            this.linearDamping = linearDamping;
            this.angularDamping = angularDamping;
        }

        void updateWindField(float amplitude, float advanceSec) {
            this.windAmplitude = amplitude;
            this.windTimeSec += advanceSec;
        }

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
        }

        @Override
        public void PrepareForIntegration(float dt) {
            gravXDt = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, gravity.X * dt);
            gravYDt = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, gravity.Y * dt);
            gravZDt = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, gravity.Z * dt);

            // Surface-area-scaled aerodynamic wind from unified CPU-GPU WindFieldSystem:
            // A thin cylindrical rope node has tiny projected area (~0.025 m^2) vs a 1.8 m^2 banner/cape,
            // so normal breeze barely disturbs the rope while storm gusts sway it realistically.
            WindFieldSystem wf = WindFieldSystem.getInstance();
            float t = wf.getShaderTimeSec();
            float ropeAreaM2 = 2.0f * LeashRenderer3D.ROPE_RADIUS * 0.30f; // ~0.0252 m^2 per link
            float[] windVel = new float[3];
            wf.sampleWindVelocity(0.0, 68.0, 0.0, t, windVel);
            float qOverMass = (0.5f * WindFieldSystem.AIR_DENSITY * ropeAreaM2 * 1.15f / NODE_MASS) * windAmplitude;
            float speed = (float) Math.sqrt(windVel[0] * windVel[0] + windVel[2] * windVel[2]);
            float macroX = windVel[0] * speed * qOverMass;
            float macroZ = windVel[2] * speed * qOverMass;
            baseWindX = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, macroX * dt);
            baseWindZ = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, macroZ * dt);
            spatialFreq = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 0.28f);
            timePhaseVec = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, (float) Math.sin(t * 1.15));
            flutterAmpDt = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, Math.min(0.12f, speed * qOverMass * 0.35f) * dt);

            linearDampFactor = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, (float) Math.pow(Math.max(0.0f, 1.0f - linearDamping), dt));
            angularDampFactor = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, (float) Math.pow(Math.max(0.0f, 1.0f - angularDamping), dt));
        }

        @Override
        public void IntegrateVelocity(IntVector bodyIndices, Vector3Wide position, QuaternionWide orientation,
                                      BodyInertia.BodyInertiaWide localInertia, IntVector integrationMask,
                                      int workerIndex, FloatVector dt, BodyVelocityWide velocity) {
            // Travelling spatial sine/cosine flutter along rope coordinates on SIMD FloatVector lanes
            FloatVector wavePhaseX = position.Z.add(position.Y).mul(spatialFreq).add(timePhaseVec);
            FloatVector wavePhaseZ = position.X.sub(position.Y).mul(spatialFreq).sub(timePhaseVec);
            FloatVector localGustX = wavePhaseX.lanewise(VectorOperators.SIN).mul(flutterAmpDt);
            FloatVector localGustZ = wavePhaseZ.lanewise(VectorOperators.COS).mul(flutterAmpDt);

            velocity.Linear.X = velocity.Linear.X.add(gravXDt).add(baseWindX).add(localGustX).mul(linearDampFactor);
            velocity.Linear.Y = velocity.Linear.Y.add(gravYDt).mul(linearDampFactor);
            velocity.Linear.Z = velocity.Linear.Z.add(gravZDt).add(baseWindZ).add(localGustZ).mul(linearDampFactor);
            velocity.Angular.X = velocity.Angular.X.mul(angularDampFactor);
            velocity.Angular.Y = velocity.Angular.Y.mul(angularDampFactor);
            velocity.Angular.Z = velocity.Angular.Z.mul(angularDampFactor);
        }
    }
}
