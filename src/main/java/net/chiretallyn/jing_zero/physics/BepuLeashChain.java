package net.chiretallyn.jing_zero.physics;

import jdk.incubator.vector.FloatVector;
import jdk.incubator.vector.IntVector;
import net.chiretallyn.bepu.physics.*;
import net.chiretallyn.bepu.physics.BodyDescription.BodyActivityDescription;
import net.chiretallyn.bepu.physics.collidables.*;
import net.chiretallyn.bepu.physics.collisiondetection.*;
import net.chiretallyn.bepu.physics.constraints.DistanceLimit;
import net.chiretallyn.bepu.physics.constraints.SpringSettings;
import net.chiretallyn.bepu.utilities.*;
import net.chiretallyn.bepu.utilities.memory.BufferPool;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * <h1>BepuLeashChain</h1>
 * Real-time BEPUphysics v2 multi-segment simulated leash chain connecting an attached entity
 * (Mob) and its holder (Player / Fence Knot / Boat / Entity).
 * <p>
 * <ul>
 *   <li>Simulates {@value #INTERIOR_NODES} dynamic {@link Sphere} chain nodes flanked by 2 kinematic endpoint
 *       anchors using {@value #SEGMENT_COUNT} BEPU {@link DistanceLimit} constraints with soft {@link SpringSettings}.</li>
 *   <li>Uses origin-centered local float coordinates anchored near the holder so simulation math maintains
 *       sub-millimeter precision even millions of blocks from world origin.</li>
 *   <li>Extracts nearby Minecraft block {@link VoxelShape} AABBs as BEPU {@link Statics} {@link Box} colliders so
 *       the leash physically drapes across fences, terrain ledges, and obstacles without self-collision chatter.</li>
 * </ul>
 */
public final class BepuLeashChain implements AutoCloseable {

    public static final int INTERIOR_NODES = 16;
    public static final int TOTAL_NODES = INTERIOR_NODES + 2; // 0 = mob anchor, 1..16 = dynamic beads, 17 = holder anchor
    public static final int SEGMENT_COUNT = TOTAL_NODES - 1;

    private static final float NODE_RADIUS = 0.032f;
    private static final float NODE_MASS = 0.14f;
    private static final float MIN_REST_LENGTH = 3.2f;
    private static final float MAX_NATURAL_REST_LENGTH = 6.0f;
    private static final float BREAK_DISTANCE = 10.0f;
    private static final float FIXED_STEP_DT = 1.0f / 60.0f;
    private static final float TELEPORT_SNAP_DIST_SQ = 18.0f * 18.0f;
    private static final float REANCHOR_ORIGIN_DIST_SQ = 96.0f * 96.0f;
    private final BufferPool pool;
    private final Simulation simulation;
    private final LeashPoseIntegratorCallbacks poseCallbacks;
    private final BodyHandle mobAnchorHandle;
    private final BodyHandle holderAnchorHandle;
    private final BodyHandle[] nodeHandles = new BodyHandle[INTERIOR_NODES];
    private final ConstraintHandle[] linkHandles = new ConstraintHandle[SEGMENT_COUNT];
    private final List<StaticHandle> activeBlockStatics = new ArrayList<>();
    private final TypedIndex nodeShapeIndex;
    // Double-buffered world-space node snapshots (prev/curr) for tear-free partialTick render interpolation
    private final double[] prevNodesWorld = new double[TOTAL_NODES * 3];
    private final double[] currNodesWorld = new double[TOTAL_NODES * 3];
    private final Object snapshotLock = new Object();
    // Origin anchor in world FP64 coordinates for full precision anywhere in the Minecraft world
    private double originX;
    private double originY;
    private double originZ;
    private float accumulatorSec = 0.0f;
    private float currentRestLength = MIN_REST_LENGTH;
    private long blockCacheHash = Long.MIN_VALUE;
    private long lastTickTimestamp = 0L;
    private volatile boolean disposed = false;
    public BepuLeashChain(double ax, double ay, double az, double bx, double by, double bz, long nowTick) {
        this.originX = Math.floor(bx) + 0.5;
        this.originY = Math.floor(by) + 0.5;
        this.originZ = Math.floor(bz) + 0.5;
        this.lastTickTimestamp = nowTick;

        this.pool = new BufferPool();
        this.poseCallbacks = new LeashPoseIntegratorCallbacks(new Vector3(0.0f, -9.81f, 0.0f), 0.30f, 0.45f);
        this.simulation = Simulation.Create(
                pool,
                new LeashNarrowPhaseCallbacks(),
                poseCallbacks,
                new SolveDescription(6, 2)
        );

        Sphere nodeSphere = new Sphere(NODE_RADIUS);
        this.nodeShapeIndex = simulation.Shapes.Add(nodeSphere);
        BodyInertia nodeInertia = nodeSphere.ComputeInertia(NODE_MASS);
        CollidableDescription nodeCollidable = new CollidableDescription(nodeShapeIndex, 0.05f);
        CollidableDescription anchorCollidable = new CollidableDescription(new TypedIndex(), 0.0f);
        // Disable auto-sleeping on dynamic rope beads so gravity/wind/sway stays responsive
        BodyActivityDescription activeAlways = new BodyActivityDescription(-1.0f);

        Vector3 localA = toLocal(ax, ay, az);
        Vector3 localB = toLocal(bx, by, bz);

        this.mobAnchorHandle = simulation.Bodies.Add(
                BodyDescription.CreateKinematic(new RigidPose(localA, Quaternion.Identity()), anchorCollidable, activeAlways));
        this.holderAnchorHandle = simulation.Bodies.Add(
                BodyDescription.CreateKinematic(new RigidPose(localB, Quaternion.Identity()), anchorCollidable, activeAlways));

        float directDist = localA.distance(localB);
        this.currentRestLength = computeTargetRestLength(directDist);
        float maxSegLen = Math.max(0.06f, currentRestLength / SEGMENT_COUNT);
        SpringSettings ropeSpring = new SpringSettings(26.0f, 0.88f);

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
                    new DistanceLimit(Vector3.Zero(), Vector3.Zero(), 0.0f, maxSegLen, ropeSpring.copy()));
            prevHandle = bh;
        }
        linkHandles[SEGMENT_COUNT - 1] = simulation.Solver.Add(prevHandle, holderAnchorHandle,
                new DistanceLimit(Vector3.Zero(), Vector3.Zero(), 0.0f, maxSegLen, ropeSpring.copy()));

        captureSnapshot(true);
    }

    private static float computeTargetRestLength(float directDist) {
        // Gentle slack catenary at close range (~3.2m), gradually accommodating up to ~6.0m before high elastic tension kicks in
        float relaxed = Math.max(MIN_REST_LENGTH, directDist * 1.07f + 0.35f);
        return Math.min(MAX_NATURAL_REST_LENGTH, relaxed);
    }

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

    /**
     * Advances this BEPU leash simulation against Minecraft world block geometry (if provided).
     */
    public synchronized void step(
            Level level,
            float dtSec,
            double ax, double ay, double az,
            double bx, double by, double bz,
            long nowTick) {
        stepInternal(level, null, dtSec, ax, ay, az, bx, by, bz, nowTick);
    }

    /**
     * Advances this BEPU leash simulation with explicit collider boxes (headless / unit-test friendly).
     */
    public synchronized void stepWithBoxes(
            List<BlockColliderBox> explicitBoxes,
            float dtSec,
            double ax, double ay, double az,
            double bx, double by, double bz,
            long nowTick) {
        stepInternal(null, explicitBoxes, dtSec, ax, ay, az, bx, by, bz, nowTick);
    }

    private void stepInternal(
            Level level,
            List<BlockColliderBox> explicitBoxes,
            float dtSec,
            double ax, double ay, double az,
            double bx, double by, double bz,
            long nowTick) {
        if (disposed) return;
        this.lastTickTimestamp = nowTick;

        float clampedDt = Math.max(1e-4f, Math.min(dtSec, 0.1f));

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
        float jumpASq = curA.distanceSquared(targetA);
        float jumpBSq = curB.distanceSquared(targetB);
        if (jumpASq > TELEPORT_SNAP_DIST_SQ || jumpBSq > TELEPORT_SNAP_DIST_SQ) {
            resetNodesBetween(targetA, targetB);
            curA = targetA;
            curB = targetB;
        }

        // 3. Update rope constraint length when distance fluctuates softly
        float endDist = targetA.distance(targetB);
        float desiredRest = computeTargetRestLength(endDist);
        if (Math.abs(desiredRest - currentRestLength) > 0.04f) {
            currentRestLength = currentRestLength * 0.7f + desiredRest * 0.3f;
            float segMax = Math.max(0.06f, currentRestLength / SEGMENT_COUNT);
            SpringSettings spring = new SpringSettings(26.0f, 0.88f);
            for (ConstraintHandle ch : linkHandles) {
                simulation.Solver.ApplyDescriptionWithoutWaking(ch,
                        new DistanceLimit(Vector3.Zero(), Vector3.Zero(), 0.0f, segMax, spring));
            }
        }

        // 4. Sync static world block colliders around the rope bounding box
        if (level != null) {
            syncLevelBlockColliders(level, Math.min(ax, bx), Math.min(ay, by) - 1.5, Math.min(az, bz),
                    Math.max(ax, bx), Math.max(ay, by) + 1.0, Math.max(az, bz));
        } else if (explicitBoxes != null) {
            syncExplicitColliders(explicitBoxes);
        }

        // 5. Sub-step BEPU Simulation at fixed 60 Hz steps for rock-solid chain constraint stability
        accumulatorSec += clampedDt;
        int subSteps = Math.max(1, Math.min(4, Math.round(accumulatorSec / FIXED_STEP_DT)));
        float subDt = Math.min(0.025f, Math.max(1.0f / 120.0f, clampedDt / subSteps));
        accumulatorSec = 0.0f;

        Vector3 velA = new Vector3((targetA.X - curA.X) / clampedDt, (targetA.Y - curA.Y) / clampedDt, (targetA.Z - curA.Z) / clampedDt);
        Vector3 velB = new Vector3((targetB.X - curB.X) / clampedDt, (targetB.Y - curB.Y) / clampedDt, (targetB.Z - curB.Z) / clampedDt);
        // Clamp extreme velocity spikes so anchors arrive smoothly without impulse shockwaves
        clampSpeed(velA, 48.0f);
        clampSpeed(velB, 48.0f);

        mobRef.setVelocity(new BodyVelocity(velA, Vector3.Zero()));
        holderRef.setVelocity(new BodyVelocity(velB, Vector3.Zero()));

        // Gentle atmospheric breeze perpendicular to the rope, damped cleanly when taut
        float tension = Math.max(0.0f, Math.min(1.0f, (endDist - 4.0f) / 5.0f));
        poseCallbacks.setWindStrength((1.0f - 0.85f * tension) * 0.45f, nowTick);

        for (int s = 0; s < subSteps; s++) {
            simulation.Timestep(subDt, null);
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
        blockCacheHash = Long.MIN_VALUE;
    }

    private void shiftBody(BodyHandle handle, float dx, float dy, float dz) {
        BodyReference ref = simulation.Bodies.GetBodyReference(handle);
        RigidPose p = ref.Pose();
        ref.setPose(new RigidPose(new Vector3(p.Position.X + dx, p.Position.Y + dy, p.Position.Z + dz), p.Orientation));
    }

    private void resetNodesBetween(Vector3 localA, Vector3 localB) {
        BodyReference mobRef = simulation.Bodies.GetBodyReference(mobAnchorHandle);
        BodyReference holderRef = simulation.Bodies.GetBodyReference(holderAnchorHandle);
        mobRef.setMotionState(new BodyProperties.MotionState(new RigidPose(localA, Quaternion.Identity()), new BodyVelocity()));
        holderRef.setMotionState(new BodyProperties.MotionState(new RigidPose(localB, Quaternion.Identity()), new BodyVelocity()));

        float directDist = localA.distance(localB);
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

    private void syncLevelBlockColliders(Level level, double minX, double minY, double minZ,
                                         double maxX, double maxY, double maxZ) {
        int x0 = (int) Math.floor(minX) - 1;
        int y0 = (int) Math.floor(minY) - 1;
        int z0 = (int) Math.floor(minZ) - 1;
        int x1 = (int) Math.floor(maxX) + 1;
        int y1 = (int) Math.floor(maxY) + 1;
        int z1 = (int) Math.floor(maxZ) + 1;

        // Clamp scan box to safe max radius around midpoint to guarantee bounded cost even on teleports
        if (x1 - x0 > 12) {
            int mx = (x0 + x1) >> 1;
            x0 = mx - 6;
            x1 = mx + 6;
        }
        if (y1 - y0 > 12) {
            int my = (y0 + y1) >> 1;
            y0 = my - 6;
            y1 = my + 6;
        }
        if (z1 - z0 > 12) {
            int mz = (z0 + z1) >> 1;
            z0 = mz - 6;
            z1 = mz + 6;
        }

        long hash = ((long) x0 * 73856093L) ^ ((long) y0 * 19349663L) ^ ((long) z0 * 83492791L)
                ^ ((long) x1 * 49979687L) ^ ((long) y1 * 15485863L) ^ ((long) z1 * 32452843L);
        BlockPos.MutableBlockPos mpos = new BlockPos.MutableBlockPos();
        int nonEmptyCount = 0;
        for (int bx = x0; bx <= x1; bx++) {
            for (int by = y0; by <= y1; by++) {
                for (int bz = z0; bz <= z1; bz++) {
                    mpos.set(bx, by, bz);
                    BlockState state = level.getBlockState(mpos);
                    if (!state.isAir()) {
                        nonEmptyCount++;
                        hash = hash * 31L + state.hashCode() + (((long) bx & 0xFFL) << 16) + by + bz;
                    }
                }
            }
        }
        if (hash == blockCacheHash) {
            return;
        }
        blockCacheHash = hash;

        clearBlockStatics();
        if (nonEmptyCount == 0) {
            return;
        }

        // Reuse full-cube Box(1,1,1) for standard solid blocks; create custom sub-boxes only for fences/slabs/partial shapes
        TypedIndex unitCubeShape = new TypedIndex();
        int added = 0;
        for (int bx = x0; bx <= x1 && added < 256; bx++) {
            for (int by = y0; by <= y1 && added < 256; by++) {
                for (int bz = z0; bz <= z1 && added < 256; bz++) {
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
                            if (!unitCubeShape.Exists()) {
                                unitCubeShape = simulation.Shapes.Add(new Box(1.0f, 1.0f, 1.0f));
                            }
                            boxIdx = unitCubeShape;
                        } else {
                            boxIdx = simulation.Shapes.Add(new Box(sx, sy, sz));
                        }
                        StaticHandle sh = simulation.Statics.Add(
                                new StaticDescription(toLocal(cx, cy, cz), Quaternion.Identity(), boxIdx));
                        activeBlockStatics.add(sh);
                        added++;
                        if (added >= 256) break;
                    }
                }
            }
        }
    }

    private void syncExplicitColliders(List<BlockColliderBox> boxes) {
        long h = boxes.size();
        for (BlockColliderBox b : boxes) {
            h = h * 31L + Double.hashCode(b.centerX()) ^ Double.hashCode(b.centerY()) ^ Double.hashCode(b.centerZ());
        }
        if (h == blockCacheHash) return;
        blockCacheHash = h;
        clearBlockStatics();
        for (BlockColliderBox b : boxes) {
            TypedIndex idx = simulation.Shapes.Add(new Box(
                    Math.max(0.05f, b.sizeX()),
                    Math.max(0.05f, b.sizeY()),
                    Math.max(0.05f, b.sizeZ())
            ));
            StaticHandle sh = simulation.Statics.Add(
                    new StaticDescription(toLocal(b.centerX(), b.centerY(), b.centerZ()), Quaternion.Identity(), idx));
            activeBlockStatics.add(sh);
        }
    }

    private void clearBlockStatics() {
        for (StaticHandle sh : activeBlockStatics) {
            if (simulation.Statics.StaticExists(sh)) {
                simulation.Statics.Remove(sh);
            }
        }
        activeBlockStatics.clear();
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
     * Zero heap allocations on the render thread.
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
     * Snapshots current latest world node coordinates cleanly (exact endpoint anchors if desired by caller).
     */
    public void getLatestNodes(double[] outWorldNodes54) {
        synchronized (snapshotLock) {
            System.arraycopy(currNodesWorld, 0, outWorldNodes54, 0, TOTAL_NODES * 3);
        }
    }

    /**
     * Computes a physically plausible BEPU rope-aligned acceleration delta for the attached Mob based on
     * actual simulated rope direction near the collar and elastic rope extension.
     *
     * @param mobX            Current mob X
     * @param mobY            Current mob Y
     * @param mobZ            Current mob Z
     * @param holderX         Current holder X
     * @param holderY         Current holder Y
     * @param holderZ         Current holder Z
     * @param followLeashMult Vanilla entity follow-leash speed multiplier
     * @param outAccel3       Output `[ax, ay, az]` velocity delta to add to mob deltaMovement (zeros if slack)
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
        if (directDist <= 5.5 || directDist >= BREAK_DISTANCE) {
            return;
        }

        // Blend BEPU local rope tangent (captures fence/cliff wrapping) with direct anchor vector for reliable recovery
        double dirX, dirY, dirZ;
        synchronized (snapshotLock) {
            double rx = currNodesWorld[6] - currNodesWorld[0]; // node 2 -> node 0 gives clean initial rope tangent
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

        // Smooth quadratic-spring tension ramping smoothly across [5.5 .. 10.0] blocks
        double stretch = Math.max(0.0, directDist - 5.5) / 4.5;
        double speedScale = Math.max(0.35, Math.min(2.5, followLeashMult));
        double magnitude = (0.12 + 0.52 * stretch * stretch) * speedScale;
        outAccel3[0] = dirX * magnitude;
        outAccel3[1] = dirY * magnitude;
        outAccel3[2] = dirZ * magnitude;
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

    public record BlockColliderBox(double centerX, double centerY, double centerZ,
                                   float sizeX, float sizeY, float sizeZ) {
    }

    private static final class LeashNarrowPhaseCallbacks implements INarrowPhaseCallbacks {
        private final SpringSettings contactSpring = new SpringSettings(32.0f, 1.0f);

        @Override
        public void Initialize(Simulation simulation) {
        }

        @Override
        public boolean AllowContactGeneration(int workerIndex, CollidableReference a, CollidableReference b, float[] speculativeMargin) {
            // Only dynamic rope nodes collide with static world block boxes (zero bead-to-bead chattering!)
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

    private static final class LeashPoseIntegratorCallbacks implements IPoseIntegratorCallbacks {
        private final Vector3 gravity;
        private final float linearDamping;
        private final float angularDamping;
        private volatile float windForceX = 0.0f;
        private volatile float windForceZ = 0.0f;
        private FloatVector accelX, accelY, accelZ;
        private FloatVector linearDampFactor, angularDampFactor;

        LeashPoseIntegratorCallbacks(Vector3 gravity, float linearDamping, float angularDamping) {
            this.gravity = gravity;
            this.linearDamping = linearDamping;
            this.angularDamping = angularDamping;
        }

        void setWindStrength(float strength, long tick) {
            double phase = tick * 0.095;
            this.windForceX = (float) (Math.sin(phase) * strength);
            this.windForceZ = (float) (Math.cos(phase * 0.73) * strength * 0.75);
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
            accelX = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, (gravity.X + windForceX) * dt);
            accelY = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, gravity.Y * dt);
            accelZ = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, (gravity.Z + windForceZ) * dt);
            linearDampFactor = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, (float) Math.pow(Math.max(0.0f, 1.0f - linearDamping), dt));
            angularDampFactor = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, (float) Math.pow(Math.max(0.0f, 1.0f - angularDamping), dt));
        }

        @Override
        public void IntegrateVelocity(IntVector bodyIndices, Vector3Wide position, QuaternionWide orientation,
                                      BodyInertia.BodyInertiaWide localInertia, IntVector integrationMask,
                                      int workerIndex, FloatVector dt, BodyVelocityWide velocity) {
            velocity.Linear.X = velocity.Linear.X.add(accelX).mul(linearDampFactor);
            velocity.Linear.Y = velocity.Linear.Y.add(accelY).mul(linearDampFactor);
            velocity.Linear.Z = velocity.Linear.Z.add(accelZ).mul(linearDampFactor);
            velocity.Angular.X = velocity.Angular.X.mul(angularDampFactor);
            velocity.Angular.Y = velocity.Angular.Y.mul(angularDampFactor);
            velocity.Angular.Z = velocity.Angular.Z.mul(angularDampFactor);
        }
    }
}
