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
import net.chiretallyn.jing_zero.safety.NaNForbidEngine;
import net.minecraft.world.phys.AABB;

import java.util.ArrayList;
import java.util.List;

/**
 * <h1>BepuClothGrid</h1>
 * Real-time BEPUphysics v2 cloth simulation engine powering both Minecraft <b>Banners (Flama)</b>
 * and <b>Player Capes (Pelerin)</b>.
 * <p>
 * <ul>
 *   <li>Simulates an {@code ROWS x COLS} BEPU {@link Sphere} particle lattice with kinematic top-bar
 *       anchor pins and structural, diagonal shear, and 2-hop flexural bending {@link DistanceLimit}
 *       springs (elastic snagging &amp; realistic fabric recovery).</li>
 *   <li>Couples every cloth triangle's true surface area &amp; normal to {@link WindFieldSystem} so
 *       large-area fabrics billow and ripple in exact synchronization with GPU foliage wind waves.</li>
 *   <li>Collides against world block {@link AABB}s, nearby entity {@link AABB}s, and (for capes)
 *       player torso/leg anti-clipping capsules via BEPU {@link Statics} {@link Box} colliders so
 *       fabric drapes over obstacles, stretches on snags, and slides smoothly off.</li>
 *   <li>Resamples the interpolated BEPU cloth lattice via bicubic Catmull-Rom surfaces up to
 *       {@value #MAX_LENGTH_SEGMENTS} &times; {@value #MAX_WIDTH_SEGMENTS} &times;
 *       {@value #MAX_THICKNESS_SEGMENTS} (length &times; width &times; thickness) volumetric resolution.</li>
 * </ul>
 */
public final class BepuClothGrid implements AutoCloseable {

    /**
     * Maximum volumetric render resolution requested for Banners &amp; Capes: 256 x 128 x 16.
     */
    public static final int MAX_LENGTH_SEGMENTS = 256;
    public static final int MAX_WIDTH_SEGMENTS = 128;
    public static final int MAX_THICKNESS_SEGMENTS = 16;

    /**
     * Physics lattice dimensions (rows along length, cols along width).
     */
    public static final int SIM_ROWS = 10;
    public static final int SIM_COLS = 6;
    public static final int TOTAL_SIM_NODES = SIM_ROWS * SIM_COLS;

    private static final float NODE_RADIUS = 0.045f;
    private static final float NODE_MASS = 0.065f;
    private static final float MAX_NODE_SPEED = 8.5f;
    private static final float MAX_ANCHOR_SPEED = 18.0f;
    private static final double ORIGIN_SHIFT_THRESHOLD = 128.0;

    private final float clothWidth;
    private final float clothLength;
    private final float clothThickness;
    private final float dragCoeff;

    private final BufferPool pool;
    private final Simulation simulation;
    private final ClothPoseIntegrator poseCallbacks;
    private final TypedIndex sphereShapeIndex;
    private final BodyHandle[] handles = new BodyHandle[TOTAL_SIM_NODES];

    private final List<StaticHandle> activeStatics = new ArrayList<>();
    private final List<TypedIndex> activeStaticShapes = new ArrayList<>();
    private final double[] prevWorldNodes = new double[TOTAL_SIM_NODES * 3];
    private final double[] currWorldNodes = new double[TOTAL_SIM_NODES * 3];
    private final float[] cachedWindForceX = new float[TOTAL_SIM_NODES];
    private final float[] cachedWindForceY = new float[TOTAL_SIM_NODES];
    private final float[] cachedWindForceZ = new float[TOTAL_SIM_NODES];
    private final int[] bodyIndexToNode = new int[TOTAL_SIM_NODES + 8];
    private double originX, originY, originZ;
    private volatile long lastActiveTick;
    private boolean closed = false;

    public BepuClothGrid(
            float clothWidth,
            float clothLength,
            float clothThickness,
            float dragCoeff,
            double topLeftX, double topLeftY, double topLeftZ,
            double topRightX, double topRightY, double topRightZ,
            long nowTick) {
        this.clothWidth = Math.max(0.15f, clothWidth);
        this.clothLength = Math.max(0.25f, clothLength);
        this.clothThickness = Math.max(0.008f, clothThickness);
        this.dragCoeff = Math.max(0.2f, dragCoeff);
        this.lastActiveTick = nowTick;

        this.originX = (topLeftX + topRightX) * 0.5;
        this.originY = (topLeftY + topRightY) * 0.5;
        this.originZ = (topLeftZ + topRightZ) * 0.5;

        this.pool = new BufferPool();
        this.poseCallbacks = new ClothPoseIntegrator(
                new Vector3(0.0f, -9.81f, 0.0f), 0.72f, 0.85f,
                cachedWindForceX, cachedWindForceY, cachedWindForceZ, bodyIndexToNode);

        this.simulation = Simulation.Create(
                pool,
                new ClothNarrowPhaseCallbacks(),
                poseCallbacks,
                new SolveDescription(6, 2)
        );

        Sphere sphere = new Sphere(NODE_RADIUS);
        this.sphereShapeIndex = simulation.Shapes.Add(sphere);
        BodyInertia dynInertia = sphere.ComputeInertia(NODE_MASS);

        float cellW = this.clothWidth / (SIM_COLS - 1);
        float cellH = this.clothLength / (SIM_ROWS - 1);
        float diagLen = (float) Math.sqrt(cellW * cellW + cellH * cellH);

        for (int r = 0; r < SIM_ROWS; r++) {
            float v = (float) r / (float) (SIM_ROWS - 1);
            for (int c = 0; c < SIM_COLS; c++) {
                float u = (float) c / (float) (SIM_COLS - 1);
                double wx = topLeftX + (topRightX - topLeftX) * u;
                double wy = topLeftY + (topRightY - topLeftY) * u - v * this.clothLength;
                double wz = topLeftZ + (topRightZ - topLeftZ) * u;

                RigidPose pose = new RigidPose(
                        new Vector3((float) (wx - originX), (float) (wy - originY), (float) (wz - originZ)),
                        Quaternion.Identity());

                int idx = r * SIM_COLS + c;
                BodyDescription desc = (r == 0)
                        ? BodyDescription.CreateKinematic(pose, new CollidableDescription(sphereShapeIndex, 0.05f), new BodyActivityDescription(-1.0f))
                        : BodyDescription.CreateDynamic(pose, dynInertia, new CollidableDescription(sphereShapeIndex, 0.05f), new BodyActivityDescription(-1.0f));
                handles[idx] = simulation.Bodies.Add(desc);
                int bodyIdx = simulation.Bodies.HandleToLocation.get(handles[idx].Value).Index;
                if (bodyIdx >= 0 && bodyIdx < bodyIndexToNode.length) {
                    bodyIndexToNode[bodyIdx] = idx;
                }
                currWorldNodes[idx * 3] = wx;
                currWorldNodes[idx * 3 + 1] = wy;
                currWorldNodes[idx * 3 + 2] = wz;
                prevWorldNodes[idx * 3] = wx;
                prevWorldNodes[idx * 3 + 1] = wy;
                prevWorldNodes[idx * 3 + 2] = wz;
            }
        }

        // 1. Structural constraints (horizontal + vertical) with slight elastic stretch allowance (1.06x)
        SpringSettings structSpring = new SpringSettings(26.0f, 1.0f);
        for (int r = 0; r < SIM_ROWS; r++) {
            for (int c = 0; c < SIM_COLS; c++) {
                int idx = r * SIM_COLS + c;
                if (c + 1 < SIM_COLS) {
                    simulation.Solver.Add(handles[idx], handles[idx + 1],
                            new DistanceLimit(Vector3.Zero(), Vector3.Zero(), cellW * 0.85f, cellW * 1.06f, structSpring.copy()));
                }
                if (r + 1 < SIM_ROWS) {
                    simulation.Solver.Add(handles[idx], handles[idx + SIM_COLS],
                            new DistanceLimit(Vector3.Zero(), Vector3.Zero(), cellH * 0.85f, cellH * 1.08f, structSpring.copy()));
                }
            }
        }

        // 2. Diagonal shear constraints (prevents accordion skew)
        SpringSettings shearSpring = new SpringSettings(18.0f, 0.9f);
        for (int r = 0; r < SIM_ROWS - 1; r++) {
            for (int c = 0; c < SIM_COLS - 1; c++) {
                int a = r * SIM_COLS + c;
                int b = a + 1;
                int d = a + SIM_COLS;
                int e = d + 1;
                simulation.Solver.Add(handles[a], handles[e],
                        new DistanceLimit(Vector3.Zero(), Vector3.Zero(), diagLen * 0.80f, diagLen * 1.12f, shearSpring.copy()));
                simulation.Solver.Add(handles[b], handles[d],
                        new DistanceLimit(Vector3.Zero(), Vector3.Zero(), diagLen * 0.80f, diagLen * 1.12f, shearSpring.copy()));
            }
        }

        // 3. 2-hop flexural bending stiffness (fabric drape resistance)
        SpringSettings bendSpring = new SpringSettings(10.0f, 0.85f);
        for (int r = 0; r < SIM_ROWS; r++) {
            for (int c = 0; c < SIM_COLS; c++) {
                int idx = r * SIM_COLS + c;
                if (r + 2 < SIM_ROWS) {
                    simulation.Solver.Add(handles[idx], handles[idx + 2 * SIM_COLS],
                            new DistanceLimit(Vector3.Zero(), Vector3.Zero(), cellH * 1.35f, cellH * 2.15f, bendSpring.copy()));
                }
                if (c + 2 < SIM_COLS) {
                    simulation.Solver.Add(handles[idx], handles[idx + 2],
                            new DistanceLimit(Vector3.Zero(), Vector3.Zero(), cellW * 1.35f, cellW * 2.15f, bendSpring.copy()));
                }
            }
        }
    }

    /**
     * Evaluates a smooth bicubic Catmull-Rom point on the cloth surface at normalized {@code (u, v) in [0, 1]^2}.
     */
    public static void sampleBicubicSurface(double[] nodes, float u, float v, double[] outPos3) {
        sampleBicubicSurface(nodes, u, v, outPos3, new double[4], new double[4], new double[4]);
    }

    /**
     * Zero-allocation overload of {@link #sampleBicubicSurface(double[], float, float, double[])}.
     */
    public static void sampleBicubicSurface(
            double[] nodes, float u, float v, double[] outPos3,
            double[] colX, double[] colY, double[] colZ) {
        double su = Math.max(0.0, Math.min(1.0, u)) * (SIM_COLS - 1);
        double sv = Math.max(0.0, Math.min(1.0, v)) * (SIM_ROWS - 1);
        int c1 = Math.min(SIM_COLS - 1, Math.max(0, (int) Math.floor(su)));
        int r1 = Math.min(SIM_ROWS - 1, Math.max(0, (int) Math.floor(sv)));
        double tu = su - c1;
        double tv = sv - r1;

        for (int dr = -1; dr <= 2; dr++) {
            int r = Math.max(0, Math.min(SIM_ROWS - 1, r1 + dr));
            int c0 = Math.max(0, c1 - 1);
            int c2 = Math.min(SIM_COLS - 1, c1 + 1);
            int c3 = Math.min(SIM_COLS - 1, c1 + 2);
            int i0 = (r * SIM_COLS + c0) * 3;
            int i1 = (r * SIM_COLS + c1) * 3;
            int i2 = (r * SIM_COLS + c2) * 3;
            int i3 = (r * SIM_COLS + c3) * 3;
            colX[dr + 1] = catmullRom(nodes[i0], nodes[i1], nodes[i2], nodes[i3], tu);
            colY[dr + 1] = catmullRom(nodes[i0 + 1], nodes[i1 + 1], nodes[i2 + 1], nodes[i3 + 1], tu);
            colZ[dr + 1] = catmullRom(nodes[i0 + 2], nodes[i1 + 2], nodes[i2 + 2], nodes[i3 + 2], tu);
        }
        outPos3[0] = catmullRom(colX[0], colX[1], colX[2], colX[3], tv);
        outPos3[1] = catmullRom(colY[0], colY[1], colY[2], colY[3], tv);
        outPos3[2] = catmullRom(colZ[0], colZ[1], colZ[2], colZ[3], tv);
    }

    /**
     * Distance-adaptive volumetric cloth LOD tuned to the 10x6 BEPU physics lattice
     * (prevents CPU VertexConsumer saturation while preserving silky-smooth bicubic curves &amp; 3D thickness).
     */
    public static int[] computeLodResolution(double cameraDistSq) {
        if (cameraDistSq <= 36.0) { // <= 6 blocks: smooth close-up 32x16x2
            return new int[]{32, 16, 2};
        } else if (cameraDistSq <= 256.0) { // <= 16 blocks: high 16x10x1
            return new int[]{16, 10, 1};
        } else if (cameraDistSq <= 1024.0) { // <= 32 blocks: medium 12x8x1
            return new int[]{12, 8, 1};
        }
        return new int[]{8, 5, 1};
    }

    private static double catmullRom(double p0, double p1, double p2, double p3, double t) {
        double t2 = t * t;
        double t3 = t2 * t;
        return 0.5 * ((2.0 * p1)
                + (-p0 + p2) * t
                + (2.0 * p0 - 5.0 * p1 + 4.0 * p2 - p3) * t2
                + (-p0 + 3.0 * p1 - 3.0 * p2 + p3) * t3);
    }

    /**
     * Advances the BEPU cloth simulation by {@code dtSec} with updated top-bar anchor positions,
     * optional extra airflow velocity (e.g., player running/gliding velocity for capes), and
     * world block/entity obstacle AABBs.
     */
    public synchronized void step(
            List<AABB> obstacleBoxes,
            float dtSec,
            double topLeftX, double topLeftY, double topLeftZ,
            double topRightX, double topRightY, double topRightZ,
            float extraAirflowX, float extraAirflowY, float extraAirflowZ,
            long nowTick) {
        if (closed) return;
        this.lastActiveTick = nowTick;

        System.arraycopy(currWorldNodes, 0, prevWorldNodes, 0, TOTAL_SIM_NODES * 3);

        // Origin rebasing for high-coordinate precision invariance
        double midX = (topLeftX + topRightX) * 0.5;
        double midY = (topLeftY + topRightY) * 0.5;
        double midZ = (topLeftZ + topRightZ) * 0.5;
        if (Math.abs(midX - originX) > ORIGIN_SHIFT_THRESHOLD
                || Math.abs(midY - originY) > ORIGIN_SHIFT_THRESHOLD
                || Math.abs(midZ - originZ) > ORIGIN_SHIFT_THRESHOLD) {
            float shiftX = (float) (midX - originX);
            float shiftY = (float) (midY - originY);
            float shiftZ = (float) (midZ - originZ);
            for (int i = 0; i < TOTAL_SIM_NODES; i++) {
                BodyReference ref = simulation.Bodies.GetBodyReference(handles[i]);
                RigidPose p = ref.Pose();
                ref.setPose(new RigidPose(new Vector3(p.Position.X - shiftX, p.Position.Y - shiftY, p.Position.Z - shiftZ), p.Orientation));
            }
            originX = midX;
            originY = midY;
            originZ = midZ;
        }

        // Refresh static obstacle colliders (blocks + nearby entities + player body/legs)
        clearStaticObstacles();
        if (obstacleBoxes != null && !obstacleBoxes.isEmpty()) {
            int maxBoxes = Math.min(obstacleBoxes.size(), 48);
            for (int i = 0; i < maxBoxes; i++) {
                AABB bb = obstacleBoxes.get(i);
                float sx = (float) Math.max(0.04, bb.maxX - bb.minX);
                float sy = (float) Math.max(0.04, bb.maxY - bb.minY);
                float sz = (float) Math.max(0.04, bb.maxZ - bb.minZ);
                float cx = (float) ((bb.minX + bb.maxX) * 0.5 - originX);
                float cy = (float) ((bb.minY + bb.maxY) * 0.5 - originY);
                float cz = (float) ((bb.minZ + bb.maxZ) * 0.5 - originZ);
                TypedIndex shape = simulation.Shapes.Add(new Box(sx, sy, sz));
                StaticHandle sh = simulation.Statics.Add(new StaticDescription(
                        new RigidPose(new Vector3(cx, cy, cz), Quaternion.Identity()), shape));
                activeStaticShapes.add(shape);
                activeStatics.add(sh);
            }
        }

        float clampedDt = Math.max(0.005f, Math.min(0.05f, dtSec));

        // Update kinematic top-row anchors
        for (int c = 0; c < SIM_COLS; c++) {
            float u = (float) c / (float) (SIM_COLS - 1);
            float tx = (float) (topLeftX + (topRightX - topLeftX) * u - originX);
            float ty = (float) (topLeftY + (topRightY - topLeftY) * u - originY);
            float tz = (float) (topLeftZ + (topRightZ - topLeftZ) * u - originZ);

            BodyReference ref = simulation.Bodies.GetBodyReference(handles[c]);
            RigidPose cur = ref.Pose();
            float vx = Math.max(-MAX_ANCHOR_SPEED, Math.min(MAX_ANCHOR_SPEED, (tx - cur.Position.X) / clampedDt));
            float vy = Math.max(-MAX_ANCHOR_SPEED, Math.min(MAX_ANCHOR_SPEED, (ty - cur.Position.Y) / clampedDt));
            float vz = Math.max(-MAX_ANCHOR_SPEED, Math.min(MAX_ANCHOR_SPEED, (tz - cur.Position.Z) / clampedDt));
            ref.setPose(new RigidPose(new Vector3(tx, ty, tz), Quaternion.Identity()));
            ref.setVelocity(new BodyVelocity(new Vector3(vx, vy, vz), Vector3.Zero()));
        }

        // Compute true per-cell surface-area aerodynamic wind forces from unified WindFieldSystem
        computeClothAerodynamicForces(extraAirflowX, extraAirflowY, extraAirflowZ);

        // Refresh bodyIndex -> node map in case BEPU memory compacted
        for (int i = 0; i < TOTAL_SIM_NODES; i++) {
            int bodyIdx = simulation.Bodies.HandleToLocation.get(handles[i].Value).Index;
            if (bodyIdx >= 0 && bodyIdx < bodyIndexToNode.length) {
                bodyIndexToNode[bodyIdx] = i;
            }
        }

        int subSteps = 2;
        float subDt = clampedDt / subSteps;
        for (int s = 0; s < subSteps; s++) {
            simulation.Timestep(subDt, null);
        }

        // Read back world-space cloth nodes and clamp runaway velocities
        for (int i = 0; i < TOTAL_SIM_NODES; i++) {
            BodyReference ref = simulation.Bodies.GetBodyReference(handles[i]);
            RigidPose pose = ref.Pose();
            if (i >= SIM_COLS) {
                BodyVelocity vel = ref.Velocity();
                float spSq = vel.Linear.X * vel.Linear.X + vel.Linear.Y * vel.Linear.Y + vel.Linear.Z * vel.Linear.Z;
                if (spSq > MAX_NODE_SPEED * MAX_NODE_SPEED) {
                    float scale = MAX_NODE_SPEED / (float) Math.sqrt(spSq);
                    ref.setVelocity(new BodyVelocity(
                            new Vector3(vel.Linear.X * scale, vel.Linear.Y * scale, vel.Linear.Z * scale),
                            vel.Angular));
                }
            }
            double wx = NaNForbidEngine.sanitizeDouble(originX + pose.Position.X, midX, NaNForbidEngine.Domain.PHYSICS_BEPU);
            double wy = NaNForbidEngine.sanitizeDouble(originY + pose.Position.Y, midY, NaNForbidEngine.Domain.PHYSICS_BEPU);
            double wz = NaNForbidEngine.sanitizeDouble(originZ + pose.Position.Z, midZ, NaNForbidEngine.Domain.PHYSICS_BEPU);
            currWorldNodes[i * 3] = wx;
            currWorldNodes[i * 3 + 1] = wy;
            currWorldNodes[i * 3 + 2] = wz;
        }
    }

    private void computeClothAerodynamicForces(float extraAirX, float extraAirY, float extraAirZ) {
        java.util.Arrays.fill(cachedWindForceX, 0.0f);
        java.util.Arrays.fill(cachedWindForceY, 0.0f);
        java.util.Arrays.fill(cachedWindForceZ, 0.0f);

        WindFieldSystem wf = WindFieldSystem.getInstance();
        float timeSec = wf.getShaderTimeSec();
        float[] f3 = new float[3];

        for (int r = 0; r < SIM_ROWS - 1; r++) {
            for (int c = 0; c < SIM_COLS - 1; c++) {
                int i00 = r * SIM_COLS + c;
                int i10 = i00 + 1;
                int i01 = i00 + SIM_COLS;
                int i11 = i01 + 1;

                double x00 = currWorldNodes[i00 * 3], y00 = currWorldNodes[i00 * 3 + 1], z00 = currWorldNodes[i00 * 3 + 2];
                double x10 = currWorldNodes[i10 * 3], y10 = currWorldNodes[i10 * 3 + 1], z10 = currWorldNodes[i10 * 3 + 2];
                double x01 = currWorldNodes[i01 * 3], y01 = currWorldNodes[i01 * 3 + 1], z01 = currWorldNodes[i01 * 3 + 2];
                double x11 = currWorldNodes[i11 * 3], y11 = currWorldNodes[i11 * 3 + 1], z11 = currWorldNodes[i11 * 3 + 2];

                float e1x = (float) (x10 - x00), e1y = (float) (y10 - y00), e1z = (float) (z10 - z00);
                float e2x = (float) (x01 - x00), e2y = (float) (y01 - y00), e2z = (float) (z01 - z00);
                float nx = e1y * e2z - e1z * e2y;
                float ny = e1z * e2x - e1x * e2z;
                float nz = e1x * e2y - e1y * e2x;
                float area = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
                if (area < 1e-5f) continue;
                nx /= area;
                ny /= area;
                nz /= area;

                double cx = (x00 + x10 + x01 + x11) * 0.25;
                double cy = (y00 + y10 + y01 + y11) * 0.25;
                double cz = (z00 + z10 + z01 + z11) * 0.25;

                BodyVelocity vAvg = simulation.Bodies.GetBodyReference(handles[i01]).Velocity();
                wf.computeAerodynamicWindForce(
                        cx, cy, cz, area, nx, ny, nz,
                        vAvg.Linear.X - extraAirX, vAvg.Linear.Y - extraAirY, vAvg.Linear.Z - extraAirZ,
                        dragCoeff, timeSec, f3);

                float invMassShare = 0.25f / NODE_MASS;
                float ax = f3[0] * invMassShare;
                float ay = f3[1] * invMassShare;
                float az = f3[2] * invMassShare;

                int[] quad = {i00, i10, i01, i11};
                for (int q : quad) {
                    cachedWindForceX[q] += ax;
                    cachedWindForceY[q] += ay;
                    cachedWindForceZ[q] += az;
                }
            }
        }
    }

    /**
     * Copies linearly interpolated ({@code partialTick}) world-space simulation lattice nodes into {@code outNodes}.
     */
    public synchronized void sampleInterpolatedNodes(float partialTick, double[] outNodes) {
        double t = Math.max(0.0, Math.min(1.0, partialTick));
        int len = Math.min(outNodes.length, TOTAL_SIM_NODES * 3);
        for (int i = 0; i < len; i++) {
            outNodes[i] = prevWorldNodes[i] + (currWorldNodes[i] - prevWorldNodes[i]) * t;
        }
    }

    public float getClothThickness() {
        return clothThickness;
    }

    public long getLastActiveTick() {
        return lastActiveTick;
    }

    private void clearStaticObstacles() {
        for (StaticHandle sh : activeStatics) {
            try {
                simulation.Statics.Remove(sh);
            } catch (Throwable ignored) {
            }
        }
        for (TypedIndex shape : activeStaticShapes) {
            try {
                simulation.Shapes.Remove(shape);
            } catch (Throwable ignored) {
            }
        }
        activeStatics.clear();
        activeStaticShapes.clear();
    }

    @Override
    public synchronized void close() {
        if (!closed) {
            closed = true;
            try {
                clearStaticObstacles();
                simulation.Dispose();
            } catch (Throwable ignored) {
            }
            try {
                pool.Clear();
            } catch (Throwable ignored) {
            }
        }
    }

    private static final class ClothNarrowPhaseCallbacks implements INarrowPhaseCallbacks {
        private final SpringSettings contactSpring = new SpringSettings(22.0f, 1.0f);

        @Override
        public void Initialize(Simulation simulation) {
        }

        @Override
        public boolean AllowContactGeneration(int workerIndex, CollidableReference a, CollidableReference b, float[] speculativeMargin) {
            return (a.Mobility() == CollidableReference.CollidableMobility.Static && b.Mobility() == CollidableReference.CollidableMobility.Dynamic)
                    || (b.Mobility() == CollidableReference.CollidableMobility.Static && a.Mobility() == CollidableReference.CollidableMobility.Dynamic);
        }

        @Override
        public boolean ConfigureContactManifold(int workerIndex, CollidablePair pair, ContactManifold.IContactManifold manifold, PairMaterialProperties material) {
            material.FrictionCoefficient = 0.65f;
            material.MaximumRecoveryVelocity = 2.0f;
            material.SpringSettings = contactSpring.copy();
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

    private static final class ClothPoseIntegrator implements IPoseIntegratorCallbacks {
        private final Vector3 gravity;
        private final float linearDamping;
        private final float angularDamping;
        private final float[] windAx;
        private final float[] windAy;
        private final float[] windAz;
        private final int[] bodyToNode;

        private FloatVector gravXDt, gravYDt, gravZDt;
        private FloatVector linearDampFactor, angularDampFactor;
        private float cachedDt = 0.025f;

        ClothPoseIntegrator(Vector3 gravity, float linearDamping, float angularDamping,
                            float[] windAx, float[] windAy, float[] windAz, int[] bodyToNode) {
            this.gravity = gravity;
            this.linearDamping = linearDamping;
            this.angularDamping = angularDamping;
            this.windAx = windAx;
            this.windAy = windAy;
            this.windAz = windAz;
            this.bodyToNode = bodyToNode;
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
            cachedDt = dt;
            gravXDt = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, gravity.X * dt);
            gravYDt = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, gravity.Y * dt);
            gravZDt = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, gravity.Z * dt);
            linearDampFactor = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, (float) Math.pow(Math.max(0.0f, 1.0f - linearDamping), dt));
            angularDampFactor = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, (float) Math.pow(Math.max(0.0f, 1.0f - angularDamping), dt));
        }

        @Override
        public void IntegrateVelocity(IntVector bodyIndices, Vector3Wide position, QuaternionWide orientation,
                                      BodyInertia.BodyInertiaWide localInertia, IntVector integrationMask,
                                      int workerIndex, FloatVector dt, BodyVelocityWide velocity) {
            int lanes = BepuSimd.FLOAT_SPECIES.length();
            float[] wx = new float[lanes];
            float[] wy = new float[lanes];
            float[] wz = new float[lanes];
            for (int lane = 0; lane < lanes; lane++) {
                int bIdx = bodyIndices.lane(lane);
                if (bIdx >= 0 && bIdx < bodyToNode.length) {
                    int n = bodyToNode[bIdx];
                    if (n >= SIM_COLS && n < TOTAL_SIM_NODES) {
                        wx[lane] = windAx[n] * cachedDt;
                        wy[lane] = windAy[n] * cachedDt;
                        wz[lane] = windAz[n] * cachedDt;
                    }
                }
            }
            FloatVector vWx = FloatVector.fromArray(BepuSimd.FLOAT_SPECIES, wx, 0);
            FloatVector vWy = FloatVector.fromArray(BepuSimd.FLOAT_SPECIES, wy, 0);
            FloatVector vWz = FloatVector.fromArray(BepuSimd.FLOAT_SPECIES, wz, 0);

            velocity.Linear.X = velocity.Linear.X.add(gravXDt).add(vWx).mul(linearDampFactor);
            velocity.Linear.Y = velocity.Linear.Y.add(gravYDt).add(vWy).mul(linearDampFactor);
            velocity.Linear.Z = velocity.Linear.Z.add(gravZDt).add(vWz).mul(linearDampFactor);
            velocity.Angular.X = velocity.Angular.X.mul(angularDampFactor);
            velocity.Angular.Y = velocity.Angular.Y.mul(angularDampFactor);
            velocity.Angular.Z = velocity.Angular.Z.mul(angularDampFactor);
        }
    }
}
