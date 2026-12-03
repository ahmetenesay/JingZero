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
import net.chiretallyn.bepu.physics.trees.RayData;
import net.chiretallyn.bepu.physics.trees.RaySource;
import net.chiretallyn.bepu.physics.trees.Tree;
import net.chiretallyn.bepu.physics.trees.TreeRay;
import net.chiretallyn.bepu.utilities.*;
import net.chiretallyn.bepu.utilities.IForEachRef.IBreakableForEach;
import net.chiretallyn.bepu.utilities.memory.Buffer;
import net.chiretallyn.bepu.utilities.memory.BufferPool;

/**
 * Minimalist compound shape containing a list of child shapes with no internal acceleration structure ({@code Compound.cs}).
 */
public final class Compound implements ICompoundShape {

    /**
     * Type id of list-based compound shapes.
     */
    public static final int Id = 6;

    /**
     * Buffer of children within this compound.
     */
    public Buffer<CompoundChild> Children;

    public Compound() {
        this.Children = Buffer.empty(CompoundChild.CODEC);
    }

    public Compound(Buffer<CompoundChild> children) {
        assert children.Length() > 0 : "Compounds must have a nonzero number of children.";
        this.Children = children;
    }

    public static boolean ValidateChildIndex(TypedIndex shapeIndex, Shapes shapeBatches) {
        if (shapeIndex.Type() < 0 || shapeIndex.Type() >= shapeBatches.RegisteredTypeSpan()) return false;
        ShapeBatch batch = shapeBatches.get(shapeIndex.Type());
        if (batch == null || shapeIndex.Index() < 0 || shapeIndex.Index() >= batch.Capacity()) return false;
        return !batch.Compound();
    }

    public static boolean ValidateChildIndices(Buffer<CompoundChild> children, Shapes shapeBatches) {
        for (int i = 0; i < children.Length(); ++i) {
            if (!ValidateChildIndex(children.get(i).ShapeIndex, shapeBatches)) return false;
        }
        return true;
    }

    public static void GetRotatedChildPose(RigidPose localPose, Quaternion orientation, RigidPose rotatedChildPose) {
        GetRotatedChildPose(localPose.Position, localPose.Orientation, orientation, rotatedChildPose.Position, rotatedChildPose.Orientation);
    }

    public static RigidPose GetRotatedChildPose(RigidPose localPose, Quaternion orientation) {
        RigidPose rotated = new RigidPose();
        GetRotatedChildPose(localPose, orientation, rotated);
        return rotated;
    }

    public static void GetRotatedChildPose(Vector3 localPosition, Quaternion localOrientation, Quaternion orientation, RigidPose rotatedChildPose) {
        GetRotatedChildPose(localPosition, localOrientation, orientation, rotatedChildPose.Position, rotatedChildPose.Orientation);
    }

    public static void GetRotatedChildPose(Vector3 localPosition, Quaternion localOrientation, Quaternion parentOrientation, Vector3 rotatedPosition, Quaternion rotatedOrientation) {
        QuaternionEx.ConcatenateWithoutOverlap(localOrientation, parentOrientation, rotatedOrientation);
        QuaternionEx.Transform(localPosition, parentOrientation, rotatedPosition);
    }

    public static void GetRotatedChildPose(RigidPoseWide localPose, QuaternionWide orientation, Vector3Wide childPosition, QuaternionWide childOrientation) {
        QuaternionWide.ConcatenateWithoutOverlap(localPose.Orientation, orientation, childOrientation);
        QuaternionWide.TransformWithoutOverlap(localPose.Position, orientation, childPosition);
    }

    public static void GetRotatedChildPose(RigidPoseWide localPose, QuaternionWide orientation, RigidPoseWide rotatedChildPose) {
        GetRotatedChildPose(localPose, orientation, rotatedChildPose.Position, rotatedChildPose.Orientation);
    }

    public static void GetWorldPose(RigidPose localPose, RigidPose transform, RigidPose worldPose) {
        GetRotatedChildPose(localPose, transform.Orientation, worldPose);
        worldPose.Position.addInPlace(transform.Position);
    }

    public static void ComputeChildBounds(CompoundChild child, Quaternion orientation, Shapes shapeBatches, Vector3 childMin, Vector3 childMax) {
        RigidPose childPose = new RigidPose();
        GetRotatedChildPose(child.LocalPosition, child.LocalOrientation, orientation, childPose);
        shapeBatches.get(child.ShapeIndex.Type()).ComputeBounds(child.ShapeIndex.Index(), childPose, childMin, childMax);
    }

    public static void AddChildBoundsToBatcher(Buffer<CompoundChild> children, BoundingBoxBatcher batcher, RigidPose pose, BodyVelocity velocity, int bodyIndex) {
        BodyVelocity childVelocity = new BodyVelocity();
        childVelocity.Angular.set(velocity.Angular);
        RigidPose childPose = new RigidPose();
        for (int i = 0; i < children.Length(); ++i) {
            CompoundChild child = children.get(i);
            GetRotatedChildPose(child.LocalPosition, child.LocalOrientation, pose.Orientation, childPose);
            Vector3 angularContrib = Vector3.Cross(velocity.Angular, childPose.Position);
            float contribLenSq = angularContrib.LengthSquared();
            float localRadSq = childPose.Position.LengthSquared();
            if (contribLenSq > localRadSq && contribLenSq > 0f) {
                angularContrib.scaleInPlace((float) (Math.sqrt(localRadSq) / Math.sqrt(contribLenSq)));
            }
            childVelocity.Linear.set(velocity.Linear.X + angularContrib.X, velocity.Linear.Y + angularContrib.Y, velocity.Linear.Z + angularContrib.Z);
            childPose.Position.addInPlace(pose.Position);
            batcher.AddCompoundChild(bodyIndex, child.ShapeIndex, childPose, childVelocity);
        }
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
        ComputeChildBounds(Children.get(0), orientation, shapeBatches, min, max);
        Vector3 cMin = new Vector3(), cMax = new Vector3();
        for (int i = 1; i < Children.Length(); ++i) {
            ComputeChildBounds(Children.get(i), orientation, shapeBatches, cMin, cMax);
            BoundingBox.CreateMerged(min, max, cMin, cMax, min, max);
        }
    }

    @Override
    public void AddChildBoundsToBatcher(BoundingBoxBatcher batcher, RigidPose pose, BodyVelocity velocity, int bodyIndex) {
        AddChildBoundsToBatcher(Children, batcher, pose, velocity, bodyIndex);
    }

    @Override
    public <TRayHitHandler extends IShapeRayHitHandler> void RayTest(RigidPose pose, RayData ray, float[] maximumT, Shapes shapeBatches, BufferPool pool, TRayHitHandler hitHandler) {
        Matrix3x3 orientation = new Matrix3x3();
        Matrix3x3.CreateFromQuaternion(pose.Orientation, orientation);
        RayData localRay = new RayData();
        Matrix3x3.TransformTranspose(Vector3.subtract(ray.Origin, pose.Position), orientation, localRay.Origin);
        Matrix3x3.TransformTranspose(ray.Direction, orientation, localRay.Direction);
        localRay.Id = 0;

        CompoundChildShapeTester tester = new CompoundChildShapeTester();
        Vector3 rotatedNormal = new Vector3();
        for (int i = 0; i < Children.Length(); ++i) {
            if (hitHandler.AllowTest(i)) {
                CompoundChild child = Children.get(i);
                tester.t = -1f;
                shapeBatches.get(child.ShapeIndex.Type()).RayTest(child.ShapeIndex.Index(), child.AsPose(), localRay, maximumT, pool, tester);
                if (tester.t >= 0f) {
                    Matrix3x3.Transform(tester.normal, orientation, rotatedNormal);
                    hitHandler.OnRayHit(ray, maximumT, tester.t, rotatedNormal, i);
                }
            }
        }
    }

    @Override
    public <TRayHitHandler extends IShapeRayHitHandler> void RayTest(RigidPose pose, RaySource rays, Shapes shapeBatches, BufferPool pool, TRayHitHandler hitHandler) {
        float[] maxT = new float[1];
        for (int i = 0; i < rays.RayCount(); ++i) {
            RayData ray = rays.GetRay(i);
            maxT[0] = rays.GetMaximumT(i);
            RayTest(pose, ray, maxT, shapeBatches, pool, hitHandler);
            rays.SetMaximumT(i, maxT[0]);
        }
    }

    @Override
    public ShapeBatch CreateShapeBatch(BufferPool pool, int initialCapacity, Shapes shapes) {
        return new ShapeBatch.CompoundShapeBatch<Compound>(pool, initialCapacity, shapes, Id, 16);
    }

    public void Add(CompoundChild child, BufferPool pool) {
        Children = pool.resize(Children, Children.Length() + 1, Children.Length());
        Children.set(Children.Length() - 1, child);
    }

    public void RemoveAt(int childIndex, BufferPool pool) {
        int last = Children.Length() - 1;
        if (childIndex < last) {
            Children.set(childIndex, Children.get(last));
        }
        Children = pool.resize(Children, last, last);
    }

    @Override
    public <TOverlaps extends ICollisionTaskOverlaps<TSubpairOverlaps>, TSubpairOverlaps extends ICollisionTaskSubpairOverlaps>
    void FindLocalOverlaps(OverlapQueryForPair[] pairs, int pairCount, BufferPool pool, Shapes shapes, TOverlaps overlaps) {
        Vector3 min = new Vector3(), max = new Vector3();
        float[] mr = new float[1], ma = new float[1];
        for (int pairIndex = 0; pairIndex < pairCount; ++pairIndex) {
            OverlapQueryForPair pair = pairs[pairIndex];
            Compound compound = (Compound) pair.Container;
            TSubpairOverlaps overlapsForPair = overlaps.GetOverlapsForPair(pairIndex);
            for (int i = 0; i < compound.Children.Length(); ++i) {
                CompoundChild child = compound.Children.get(i);
                shapes.get(child.ShapeIndex.Type()).ComputeBounds(child.ShapeIndex.Index(), child.LocalOrientation, mr, ma, min, max);
                min.addInPlace(child.LocalPosition);
                max.addInPlace(child.LocalPosition);
                if (BoundingBox.Intersects(min, max, pair.Min, pair.Max)) {
                    overlapsForPair.Add(i, pool);
                }
            }
        }
    }

    @Override
    public <TEnumerator extends IBreakableForEach<Integer>> void FindLocalOverlaps(Vector3 min, Vector3 max, BufferPool pool, Shapes shapes, TEnumerator enumerator) {
        Vector3 childMin = new Vector3(), childMax = new Vector3();
        float[] mr = new float[1], ma = new float[1];
        for (int i = 0; i < Children.Length(); ++i) {
            CompoundChild child = Children.get(i);
            shapes.get(child.ShapeIndex.Type()).ComputeBounds(child.ShapeIndex.Index(), child.LocalOrientation, mr, ma, childMin, childMax);
            childMin.addInPlace(child.LocalPosition);
            childMax.addInPlace(child.LocalPosition);
            if (BoundingBox.Intersects(childMin, childMax, min, max)) {
                if (!enumerator.LoopBody(i)) return;
            }
        }
    }

    @Override
    public <TOverlaps extends ICollisionTaskSubpairOverlaps> void FindLocalOverlaps(Vector3 min, Vector3 max, Vector3 sweep, float maximumT, BufferPool pool, Shapes shapes, TOverlaps overlaps) {
        Vector3 sweepOrigin = new Vector3(), expansion = new Vector3();
        Tree.ConvertBoxToCentroidWithExtent(min, max, sweepOrigin, expansion);
        TreeRay ray = new TreeRay();
        TreeRay.CreateFrom(sweepOrigin, sweep, maximumT, ray);
        Vector3 childMin = new Vector3(), childMax = new Vector3();
        float[] mr = new float[1], ma = new float[1], tOut = new float[1];
        for (int i = 0; i < Children.Length(); ++i) {
            CompoundChild child = Children.get(i);
            shapes.get(child.ShapeIndex.Type()).ComputeBounds(child.ShapeIndex.Index(), child.LocalOrientation, mr, ma, childMin, childMax);
            childMin.set(childMin.X + child.LocalPosition.X - expansion.X, childMin.Y + child.LocalPosition.Y - expansion.Y, childMin.Z + child.LocalPosition.Z - expansion.Z);
            childMax.set(childMax.X + child.LocalPosition.X + expansion.X, childMax.Y + child.LocalPosition.Y + expansion.Y, childMax.Z + child.LocalPosition.Z + expansion.Z);
            if (Tree.Intersects(childMin, childMax, ray, tOut)) {
                overlaps.Add(i, pool);
            }
        }
    }

    public BodyInertia ComputeInertia(float[] childMasses, Shapes shapes) {
        return CompoundBuilder.ComputeInertia(Children, childMasses, shapes);
    }

    public BodyInertia ComputeInertia(float[] childMasses, Shapes shapes, Vector3 centerOfMass) {
        return CompoundBuilder.ComputeInertia(Children, childMasses, shapes, centerOfMass);
    }

    @Override
    public void Dispose(BufferPool bufferPool) {
        if (Children.Allocated()) {
            bufferPool.returnBuffer(Children);
            Children = Buffer.empty(CompoundChild.CODEC);
        }
    }

    static final class CompoundChildShapeTester implements IShapeRayHitHandler {
        final Vector3 normal = new Vector3();
        float t = -1f;

        @Override
        public boolean AllowTest(int childIndex) {
            return true;
        }

        @Override
        public void OnRayHit(RayData ray, float[] maximumT, float t, Vector3 normal, int childIndex) {
            this.t = t;
            this.normal.set(normal);
        }
    }
}
