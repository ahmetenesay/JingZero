/*
 * Copyright (c) Bepu Entertainment LLC (Original C# BEPUphysics v2 implementation)
 * Java 25 Port Copyright (c) JingZero Contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * See LICENSE_BEPU.txt and NOTICE_BEPU.txt in the project root for full license information.
 *
 * NOTE: This file is a direct, 1:1 Java 25 port of BEPUphysics v2 (C#).
 * Original namespace/type/member names and XML documentation comments are preserved.
 * Modified from the upstream C# source for Java 25 Panama FFM off-heap memory,
 * Vector API SIMD, Intel oneTBB, Intel oneMKL, and Intel Embree 4 integration.
 */
package net.chiretallyn.bepu.physics.collisiondetection;

import net.chiretallyn.bepu.physics.*;
import net.chiretallyn.bepu.physics.collidables.CollidableReference;
import net.chiretallyn.bepu.physics.collidables.TypedIndex;
import net.chiretallyn.bepu.physics.trees.*;
import net.chiretallyn.bepu.utilities.memory.SpanHelper;
import net.chiretallyn.bepu.utilities.Vector3;
import net.chiretallyn.bepu.utilities.memory.Buffer;
import net.chiretallyn.bepu.utilities.memory.BufferPool;

/**
 * Broad phase and simulation ray batchers (automatically Embree 4 accelerated via {@link Tree} and {@link RayBatcher}).
 * <p>Source: {@code BepuPhysics/CollisionDetection/RayBatchers.cs}</p>
 */
public final class RayBatchers {
    private RayBatchers() {
    }

    public interface IBroadPhaseRayTester {
        void RayTest(CollidableReference collidable, RayData rayData, float[] maximumT, BufferPool pool);
    }

    public interface IBroadPhaseBatchedRayTester extends IBroadPhaseRayTester {
        void RayTest(CollidableReference collidable, RaySource rays, BufferPool pool);
    }

    /**
     * Helps test the broad phase's active and static trees with a custom leaf tester.
     */
    public static final class BroadPhaseRayBatcher<TRayTester extends IBroadPhaseBatchedRayTester> implements AutoCloseable {
        private final BroadPhase broadPhase;
        private final RayBatcher batcher;
        private final LeafTester activeTester;
        private final LeafTester staticTester;

        public BroadPhaseRayBatcher(BufferPool pool, BroadPhase broadPhase, TRayTester rayTester) {
            this(pool, broadPhase, rayTester, 2048);
        }

        public BroadPhaseRayBatcher(BufferPool pool, BroadPhase broadPhase, TRayTester rayTester, int batcherRayCapacity) {
            this.broadPhase = broadPhase;
            this.activeTester = new LeafTester(rayTester, broadPhase.ActiveLeaves);
            this.staticTester = new LeafTester(rayTester, broadPhase.StaticLeaves);
            int maxLeaves = Math.max(broadPhase.StaticTree.LeafCount, broadPhase.ActiveTree.LeafCount);
            this.batcher = new RayBatcher(pool, batcherRayCapacity, Math.max(8, 2 * SpanHelper.GetContainingPowerOf2(Math.max(1, maxLeaves))));
        }

        public void Add(Vector3 origin, Vector3 direction, float maximumT, int id) {
            if (batcher.Add(origin, direction, maximumT, id)) {
                Flush();
            }
        }

        public void Flush() {
            if (batcher.RayCount() > 0) {
                activeTester.leaves = broadPhase.ActiveLeaves;
                staticTester.leaves = broadPhase.StaticLeaves;
                batcher.TestRays(broadPhase.ActiveTree, activeTester);
                batcher.TestRays(broadPhase.StaticTree, staticTester);
                batcher.ResetRays();
            }
        }

        public void Dispose() {
            batcher.Dispose();
        }

        @Override
        public void close() {
            Dispose();
        }

        private final class LeafTester implements IBatchedRayLeafTester {
            final TRayTester rayTester;
            Buffer<CollidableReference> leaves;

            LeafTester(TRayTester rayTester, Buffer<CollidableReference> leaves) {
                this.rayTester = rayTester;
                this.leaves = leaves;
            }

            @Override
            public void RayTest(int leafIndex, RaySource rays, BufferPool pool) {
                rayTester.RayTest(leaves.get(leafIndex), rays, pool);
            }

            @Override
            public void TestLeaf(int leafIndex, RayData rayData, float[] maximumT, BufferPool pool) {
                rayTester.RayTest(leaves.get(leafIndex), rayData, maximumT, pool);
            }
        }
    }

    /**
     * Tests batches of rays against the simulation.
     */
    public static final class SimulationRayBatcher<TRayHitHandler extends IRayHitHandler> implements AutoCloseable {
        private final BroadPhaseRayBatcher<Dispatcher> batcher;

        public SimulationRayBatcher(BufferPool pool, Simulation simulation, TRayHitHandler hitHandler) {
            this(pool, simulation, hitHandler, 2048);
        }

        public SimulationRayBatcher(BufferPool pool, Simulation simulation, TRayHitHandler hitHandler, int batcherRayCapacity) {
            this.batcher = new BroadPhaseRayBatcher<>(pool, simulation.BroadPhase, new Dispatcher(simulation, hitHandler), batcherRayCapacity);
        }

        public void Add(Vector3 origin, Vector3 direction, float maximumT, int id) {
            batcher.Add(origin, direction, maximumT, id);
        }

        public void Flush() {
            batcher.Flush();
        }

        public void Dispose() {
            batcher.Dispose();
        }

        @Override
        public void close() {
            Dispose();
        }

        private final class Dispatcher implements IBroadPhaseBatchedRayTester {
            final Simulation simulation;
            final ShapeHitHandler hitHandler;

            Dispatcher(Simulation simulation, TRayHitHandler hitHandler) {
                this.simulation = simulation;
                this.hitHandler = new ShapeHitHandler(hitHandler);
            }

            @Override
            public void RayTest(CollidableReference reference, RaySource rays, BufferPool pool) {
                if (hitHandler.inner.AllowTest(reference)) {
                    RigidPose[] poseOut = new RigidPose[1];
                    TypedIndex[] shapeOut = new TypedIndex[1];
                    simulation.GetPoseAndShape(reference, poseOut, shapeOut);
                    hitHandler.reference = reference;
                    simulation.Shapes.get(shapeOut[0].Type()).RayTest(shapeOut[0].Index(), poseOut[0], rays, pool, hitHandler);
                }
            }

            @Override
            public void RayTest(CollidableReference reference, RayData rayData, float[] maximumT, BufferPool pool) {
                if (hitHandler.inner.AllowTest(reference)) {
                    RigidPose[] poseOut = new RigidPose[1];
                    TypedIndex[] shapeOut = new TypedIndex[1];
                    simulation.GetPoseAndShape(reference, poseOut, shapeOut);
                    hitHandler.reference = reference;
                    simulation.Shapes.get(shapeOut[0].Type()).RayTest(shapeOut[0].Index(), poseOut[0], rayData, maximumT, pool, hitHandler);
                }
            }

            final class ShapeHitHandler implements IShapeRayHitHandler {
                final TRayHitHandler inner;
                CollidableReference reference = new CollidableReference();

                ShapeHitHandler(TRayHitHandler inner) {
                    this.inner = inner;
                }

                @Override
                public boolean AllowTest(int childIndex) {
                    return inner.AllowTest(reference, childIndex);
                }

                @Override
                public void OnRayHit(RayData ray, float[] maximumT, float t, Vector3 normal, int childIndex) {
                    inner.OnRayHit(ray, maximumT, t, normal, reference, childIndex);
                }
            }
        }
    }
}
