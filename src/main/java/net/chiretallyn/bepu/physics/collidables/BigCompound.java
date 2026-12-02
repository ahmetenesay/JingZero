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
package net.chiretallyn.bepu.physics.collidables;

import net.chiretallyn.bepu.physics.*;
import net.chiretallyn.bepu.physics.collisiondetection.collisiontasks.ICollisionTaskOverlaps;
import net.chiretallyn.bepu.physics.collisiondetection.collisiontasks.ICollisionTaskSubpairOverlaps;
import net.chiretallyn.bepu.physics.collisiondetection.collisiontasks.OverlapQueryForPair;
import net.chiretallyn.bepu.physics.trees.*;
import net.chiretallyn.bepu.utilities.*;
import net.chiretallyn.bepu.utilities.IForEachRef.IBreakableForEach;
import net.chiretallyn.bepu.utilities.memory.Buffer;
import net.chiretallyn.bepu.utilities.memory.BufferPool;

/**
 * Compound shape containing many child shapes accessible through a {@link Tree} BVH
 * (backed by Intel Embree 4 acceleration by default via {@link Tree}) ({@code BigCompound.cs}).
 */
public final class BigCompound implements ICompoundShape {

    /**
     * Type id of tree-accelerated compound shapes.
     */
    public static final int Id = 7;

    /**
     * Acceleration structure for the compound children (Embree 4 accelerated by default).
     */
    public Tree Tree;
    /**
     * Buffer of children within this compound.
     */
    public Buffer<CompoundChild> Children;

    public BigCompound() {
        this.Tree = new Tree();
        this.Children = Buffer.empty(CompoundChild.CODEC);
    }

    /**
     * Creates a BigCompound using the binned builder (single-threaded or multithreaded).
     */
    public BigCompound(Buffer<CompoundChild> children, Shapes shapes, BufferPool pool, IThreadDispatcher dispatcher) {
        assert children.Length() > 0;
        this.Children = children;
        this.Tree = new Tree(pool, children.Length());
        Buffer<NodeChild> subtrees = pool.take(children.Length(), NodeChild.CODEC);
        FillSubtreesForChildren(children, shapes, subtrees);
        if (dispatcher != null) {
            this.Tree.BinnedBuild(subtrees, pool, dispatcher, null, 0, -1, -1, 4096, 16, 64, 1f / 16f, 64, false);
        } else {
            this.Tree.BinnedBuild(subtrees, pool);
        }
        pool.returnBuffer(subtrees);
    }

    public BigCompound(Buffer<CompoundChild> children, Shapes shapes, BufferPool pool) {
        this(children, shapes, pool, null);
    }

    /**
     * Creates a BigCompound with an unbuilt Tree.
     */
    public static BigCompound CreateWithoutTreeBuild(Buffer<CompoundChild> children, BufferPool pool) {
        assert children.Length() > 0 : "Compounds must have a nonzero number of children.";
        BigCompound compound = new BigCompound();
        compound.Children = children;
        compound.Tree = new Tree(pool, children.Length());
        compound.Tree.NodeCount = Math.max(1, children.Length() - 1);
        compound.Tree.LeafCount = children.Length();
        return compound;
    }

    /**
     * Fills subtrees from compound children bounds in local space.
     */
    public static void FillSubtreesForChildren(Buffer<CompoundChild> children, Shapes shapes, Buffer<NodeChild> subtrees) {
        if (subtrees.Length() != children.Length()) {
            throw new IllegalArgumentException("Children and subtrees lengths should match.");
        }
        NodeChild st = new NodeChild();
        for (int i = 0; i < children.Length(); ++i) {
            Compound.ComputeChildBounds(children.get(i), Quaternion.Identity(), shapes, st.Min, st.Max);
            st.LeafCount = 1;
            st.Index = net.chiretallyn.bepu.physics.trees.Tree.Encode(i);
            subtrees.set(i, st);
        }
    }

    /**
     * Creates a BigCompound using the exact SAH sweep builder.
     */
    public static BigCompound CreateWithSweepBuild(Buffer<CompoundChild> children, Shapes shapes, BufferPool pool) {
        BigCompound compound = CreateWithoutTreeBuild(children, pool);
        Buffer<BoundingBox> bounds = pool.take(children.Length(), BoundingBox.CODEC);
        BoundingBox bb = new BoundingBox();
        for (int i = 0; i < children.Length(); ++i) {
            Compound.ComputeChildBounds(children.get(i), Quaternion.Identity(), shapes, bb.Min, bb.Max);
            bounds.set(i, bb);
        }
        compound.Tree.SweepBuild(pool, bounds);
        pool.returnBuffer(bounds);
        return compound;
    }

    @Override
    public int TypeId() {
        return Id;
    }

    @Override
    public int ChildCount() {
        return Children.Length();
    }

    @Override
    public CompoundChild GetChild(int compoundChildIndex) {
        return Children.get(compoundChildIndex);
    }

    @Override
    public void ComputeBounds(Quaternion orientation, Shapes shapeBatches, Vector3 min, Vector3 max) {
        Compound.ComputeChildBounds(Children.get(0), orientation, shapeBatches, min, max);
        Vector3 cMin = new Vector3(), cMax = new Vector3();
        for (int i = 1; i < Children.Length(); ++i) {
            Compound.ComputeChildBounds(Children.get(i), orientation, shapeBatches, cMin, cMax);
            BoundingBox.CreateMerged(min, max, cMin, cMax, min, max);
        }
    }

    @Override
    public void AddChildBoundsToBatcher(BoundingBoxBatcher batcher, RigidPose pose, BodyVelocity velocity, int bodyIndex) {
        Compound.AddChildBoundsToBatcher(Children, batcher, pose, velocity, bodyIndex);
    }

    @Override
    public <TRayHitHandler extends IShapeRayHitHandler> void RayTest(RigidPose pose, RayData ray, float[] maximumT, Shapes shapes, BufferPool pool, TRayHitHandler hitHandler) {
        Matrix3x3 orientation = new Matrix3x3();
        Matrix3x3.CreateFromQuaternion(pose.Orientation, orientation);
        Vector3 localOrigin = new Vector3(), localDir = new Vector3();
        Matrix3x3.TransformTranspose(Vector3.subtract(ray.Origin, pose.Position), orientation, localOrigin);
        Matrix3x3.TransformTranspose(ray.Direction, orientation, localDir);

        Compound.CompoundChildShapeTester tester = new Compound.CompoundChildShapeTester();
        Vector3 rotatedNormal = new Vector3();
        IRayLeafTester leafTester = (leafIndex, rayData, maxTRef, p) -> {
            if (hitHandler.AllowTest(leafIndex)) {
                CompoundChild child = Children.get(leafIndex);
                tester.t = -1f;
                shapes.get(child.ShapeIndex.Type()).RayTest(child.ShapeIndex.Index(), child.AsPose(), rayData, maxTRef, p, tester);
                if (tester.t >= 0f) {
                    Matrix3x3.Transform(tester.normal, orientation, rotatedNormal);
                    hitHandler.OnRayHit(ray, maxTRef, tester.t, rotatedNormal, leafIndex);
                }
            }
        };
        Tree.RayCast(localOrigin, localDir, maximumT, pool, leafTester);
    }

    @Override
    public <TRayHitHandler extends IShapeRayHitHandler> void RayTest(RigidPose pose, RaySource rays, Shapes shapes, BufferPool pool, TRayHitHandler hitHandler) {
        float[] maxT = new float[1];
        for (int i = 0; i < rays.RayCount(); ++i) {
            RayData ray = rays.GetRay(i);
            maxT[0] = rays.GetMaximumT(i);
            RayTest(pose, ray, maxT, shapes, pool, hitHandler);
            rays.SetMaximumT(i, maxT[0]);
        }
    }

    @Override
    public ShapeBatch CreateShapeBatch(BufferPool pool, int initialCapacity, Shapes shapes) {
        return new ShapeBatch.CompoundShapeBatch<BigCompound>(pool, initialCapacity, shapes, Id, 64);
    }

    public void Add(CompoundChild child, BufferPool pool, Shapes shapes) {
        Children = pool.resize(Children, Children.Length() + 1, Children.Length());
        Children.set(Children.Length() - 1, child);
        BoundingBox bounds = new BoundingBox();
        shapes.UpdateBounds(child.LocalPosition, child.LocalOrientation, child.ShapeIndex, bounds);
        int childIndex = Tree.Add(bounds, pool);
        assert childIndex == Children.Length() - 1;
    }

    public void RemoveAt(int childIndex, BufferPool pool) {
        int movedChildIndex = Tree.RemoveAt(childIndex);
        if (movedChildIndex >= 0) {
            Children.set(childIndex, Children.get(movedChildIndex));
        }
        Children = pool.resize(Children, Children.Length() - 1, Children.Length() - 1);
    }

    @Override
    public <TOverlaps extends ICollisionTaskOverlaps<TSubpairOverlaps>, TSubpairOverlaps extends ICollisionTaskSubpairOverlaps>
    void FindLocalOverlaps(OverlapQueryForPair[] pairs, int pairCount, BufferPool pool, Shapes shapes, TOverlaps overlaps) {
        for (int i = 0; i < pairCount; ++i) {
            OverlapQueryForPair pair = pairs[i];
            TSubpairOverlaps target = overlaps.GetOverlapsForPair(i);
            BigCompound bc = (BigCompound) pair.Container;
            bc.Tree.GetOverlaps(pair.Min, pair.Max, pool, idx -> {
                target.Add(idx, pool);
                return true;
            });
        }
    }

    @Override
    public <TOverlaps extends ICollisionTaskSubpairOverlaps> void FindLocalOverlaps(Vector3 min, Vector3 max, Vector3 sweep, float maximumT, BufferPool pool, Shapes shapes, TOverlaps overlaps) {
        Tree.Sweep(min, max, sweep, maximumT, pool, (leafIndex, maxTRef) -> overlaps.Add(leafIndex, pool));
    }

    @Override
    public <TEnumerator extends IBreakableForEach<Integer>> void FindLocalOverlaps(Vector3 min, Vector3 max, BufferPool pool, Shapes shapes, TEnumerator enumerator) {
        Tree.GetOverlaps(min, max, pool, enumerator);
    }

    public BodyInertia ComputeInertia(float[] childMasses, Shapes shapes) {
        return CompoundBuilder.ComputeInertia(Children, childMasses, shapes);
    }

    public BodyInertia ComputeInertia(float[] childMasses, Shapes shapes, Vector3 centerOfMass) {
        BodyInertia bodyInertia = CompoundBuilder.ComputeInertia(Children, childMasses, shapes, centerOfMass);
        for (int i = 0; i < Tree.NodeCount; ++i) {
            Node n = Tree.Nodes.get(i);
            n.A.Min.subtractInPlace(centerOfMass);
            n.A.Max.subtractInPlace(centerOfMass);
            n.B.Min.subtractInPlace(centerOfMass);
            n.B.Max.subtractInPlace(centerOfMass);
            Tree.Nodes.set(i, n);
        }
        return bodyInertia;
    }

    @Override
    public void Dispose(BufferPool bufferPool) {
        if (Children.Allocated()) {
            bufferPool.returnBuffer(Children);
            Children = Buffer.empty(CompoundChild.CODEC);
        }
        Tree.Dispose(bufferPool);
    }
}
