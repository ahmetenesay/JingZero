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

import net.chiretallyn.bepu.physics.collidables.IHomogeneousCompoundShape;
import net.chiretallyn.bepu.physics.collidables.Triangle;
import net.chiretallyn.bepu.utilities.BoundingBox;
import net.chiretallyn.bepu.utilities.Matrix3x3;
import net.chiretallyn.bepu.utilities.Quaternion;
import net.chiretallyn.bepu.utilities.memory.BufferPool;

/**
 * Performs mesh boundary smoothing per compound child region before delegating to {@link NonconvexReduction}.
 * <p>Source: {@code BepuPhysics/CollisionDetection/CompoundMeshReduction.cs}</p>
 */
public final class CompoundMeshReduction implements CollisionBatcherContinuations.ICollisionTestContinuation {
    public final NonconvexReduction Inner = new NonconvexReduction();
    public int RegionCount;
    public int[] RegionStarts;
    public int[] RegionCounts;
    public BoundingBox[] QueryBounds;
    public Triangle[] Triangles;
    public boolean RequiresFlip;
    public Quaternion MeshOrientation = Quaternion.Identity();
    public IHomogeneousCompoundShape<Triangle, Triangle.TriangleWide> Mesh;

    @Override
    public void Create(int childManifoldCount, BufferPool pool) {
        Inner.Create(childManifoldCount, pool);
    }

    @Override
    public <TCallbacks extends CollisionTaskRegistry.ICollisionCallbacks> void OnChildCompleted(
            CollisionBatcherContinuations.PairContinuation report,
            ContactManifold.ConvexContactManifold manifold,
            CollisionBatcher<TCallbacks> batcher) {
        Inner.OnChildCompleted(report, manifold, batcher);
    }

    @Override
    public <TCallbacks extends CollisionTaskRegistry.ICollisionCallbacks> void OnUntestedChildCompleted(
            CollisionBatcherContinuations.PairContinuation report,
            CollisionBatcher<TCallbacks> batcher) {
        Inner.OnUntestedChildCompleted(report, batcher);
    }

    @Override
    public <TCallbacks extends CollisionTaskRegistry.ICollisionCallbacks> boolean TryFlush(
            int pairId, CollisionBatcher<TCallbacks> batcher) {
        if (Inner.CompletedChildCount == Inner.ChildCount) {
            Matrix3x3 meshOri = Matrix3x3.CreateFromQuaternion(MeshOrientation);
            Matrix3x3 meshInvOri = Matrix3x3.Transpose(meshOri);
            for (int i = 0; i < RegionCount; ++i) {
                int rCount = RegionCounts[i];
                if (rCount > 0) {
                    MeshReduction.ReduceManifolds(Triangles, Inner.Children, RegionStarts[i], rCount,
                            RequiresFlip, QueryBounds[i], meshOri, meshInvOri, Mesh, batcher.Shapes, batcher.Pool);
                }
            }
            Triangles = null;
            RegionStarts = null;
            RegionCounts = null;
            QueryBounds = null;
            Inner.Flush(pairId, batcher);
            return true;
        }
        return false;
    }
}
