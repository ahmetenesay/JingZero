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

import net.chiretallyn.bepu.physics.BodyInertia;
import net.chiretallyn.bepu.physics.IShapeRayHitHandler;
import net.chiretallyn.bepu.physics.RigidPose;
import net.chiretallyn.bepu.physics.collisiondetection.WideRayTester;
import net.chiretallyn.bepu.physics.trees.RayData;
import net.chiretallyn.bepu.physics.trees.RaySource;
import net.chiretallyn.bepu.utilities.Quaternion;
import net.chiretallyn.bepu.utilities.Vector3;
import net.chiretallyn.bepu.utilities.memory.BufferPool;
import net.chiretallyn.bepu.utilities.memory.IdPool;

import java.util.Arrays;
import java.util.function.Supplier;

/**
 * Abstract base class and typed concrete batches for storing shapes by type ({@code Shapes.cs}).
 */
public abstract class ShapeBatch {

    protected BufferPool pool;
    protected IdPool idPool;
    protected int typeId;
    protected boolean compound;
    protected int shapeDataSize;

    /**
     * Gets the type id of the shape type in this batch.
     */
    public int TypeId() {
        return typeId;
    }

    /**
     * Gets whether this shape batch's contained type potentially contains children requiring other shape batches.
     */
    public boolean Compound() {
        return compound;
    }

    /**
     * Gets the size of the shape type stored in this batch in bytes (logical).
     */
    public int ShapeDataSize() {
        return shapeDataSize;
    }

    /**
     * Gets the number of shapes that the batch can currently hold without resizing.
     */
    public abstract int Capacity();

    /**
     * Returns the untyped shape object stored at {@code shapeIndex}.
     */
    public abstract Object GetShapeObject(int shapeIndex);

    protected abstract void Dispose(int index, BufferPool pool);

    protected abstract void RemoveAndDisposeChildren(int index, Shapes shapes, BufferPool pool);

    public void Remove(int index) {
        idPool.Return(index, pool);
    }

    public void RemoveAndDispose(int index, BufferPool pool) {
        Dispose(index, pool);
        Remove(index);
    }

    public void RecursivelyRemoveAndDispose(int index, Shapes shapes, BufferPool pool) {
        RemoveAndDisposeChildren(index, shapes, pool);
        RemoveAndDispose(index, pool);
    }

    public abstract void ComputeBounds(BoundingBoxBatcher batcher);

    public abstract void ComputeBounds(int shapeIndex, Quaternion orientation, Vector3 min, Vector3 max);

    public void ComputeBounds(int shapeIndex, Vector3 position, Quaternion orientation, Vector3 min, Vector3 max) {
        ComputeBounds(shapeIndex, orientation, min, max);
        min.addInPlace(position);
        max.addInPlace(position);
    }

    public void ComputeBounds(int shapeIndex, RigidPose pose, Vector3 min, Vector3 max) {
        ComputeBounds(shapeIndex, pose.Orientation, min, max);
        min.addInPlace(pose.Position);
        max.addInPlace(pose.Position);
    }

    public void ComputeBounds(int shapeIndex, Quaternion orientation, float[] maximumRadius, float[] maximumAngularExpansion, Vector3 min, Vector3 max) {
        throw new UnsupportedOperationException("Nonconvex shapes do not require maximum radius/angular expansion.");
    }

    public abstract <TRayHitHandler extends IShapeRayHitHandler> void RayTest(int shapeIndex, RigidPose pose, RayData ray, float[] maximumT, BufferPool pool, TRayHitHandler hitHandler);

    public abstract <TRayHitHandler extends IShapeRayHitHandler> void RayTest(int shapeIndex, RigidPose pose, RaySource rays, BufferPool pool, TRayHitHandler hitHandler);

    public abstract void Clear();

    public abstract void EnsureCapacity(int shapeCapacity);

    public abstract void Resize(int shapeCapacity);

    public abstract void Dispose();

    public void ResizeIdPool(int targetIdCapacity) {
        idPool.Resize(targetIdCapacity, pool);
    }

    /**
     * Defines a shape batch containing convex objects that support simple inertia calculations.
     */
    public interface IConvexShapeBatch {
        BodyInertia ComputeInertia(int shapeIndex, float mass);
    }

    /**
     * Typed shape batch backing store.
     */
    public static abstract class TypedShapeBatch<TShape extends IShape> extends ShapeBatch {
        protected Object[] shapes;

        protected TypedShapeBatch(BufferPool pool, int initialShapeCount, int typeId, int shapeDataSize) {
            this.pool = pool;
            this.typeId = typeId;
            this.shapeDataSize = shapeDataSize;
            this.shapes = new Object[Math.max(4, initialShapeCount)];
            this.idPool = new IdPool(Math.max(4, initialShapeCount), pool);
        }

        @Override
        public int Capacity() {
            return shapes.length;
        }

        @SuppressWarnings("unchecked")
        public TShape get(int shapeIndex) {
            return (TShape) shapes[shapeIndex];
        }

        public void set(int shapeIndex, TShape shape) {
            shapes[shapeIndex] = shape;
        }

        @Override
        public Object GetShapeObject(int shapeIndex) {
            return shapes[shapeIndex];
        }

        public int Add(TShape shape) {
            int shapeIndex = idPool.Take();
            if (shapes.length <= shapeIndex) {
                EnsureCapacity(Math.max(shapeIndex + 1, shapes.length * 2));
            }
            shapes[shapeIndex] = shape;
            return shapeIndex;
        }

        @Override
        public void Clear() {
            Arrays.fill(shapes, 0, Math.min(shapes.length, idPool.HighestPossiblyClaimedId() + 1), null);
            idPool.Clear();
        }

        @Override
        public void EnsureCapacity(int shapeCapacity) {
            if (shapes.length < shapeCapacity) {
                shapes = Arrays.copyOf(shapes, Math.max(shapeCapacity, shapes.length * 2));
            }
        }

        @Override
        public void Resize(int shapeCapacity) {
            int target = Math.max(idPool.HighestPossiblyClaimedId() + 1, shapeCapacity);
            if (target != shapes.length) {
                shapes = Arrays.copyOf(shapes, Math.max(1, target));
            }
        }

        @Override
        public void Dispose() {
            Arrays.fill(shapes, null);
            idPool.Dispose(pool);
        }
    }

    /**
     * Shape batch for convex shapes with wide SIMD support.
     */
    public static class ConvexShapeBatch<TShape extends IConvexShape, TShapeWide extends IShapeWide<TShape>>
            extends TypedShapeBatch<TShape> implements IConvexShapeBatch {

        private final Supplier<TShapeWide> wideFactory;

        public ConvexShapeBatch(BufferPool pool, int initialShapeCount, int typeId, int shapeDataSize, Supplier<TShapeWide> wideFactory) {
            super(pool, initialShapeCount, typeId, shapeDataSize);
            this.wideFactory = wideFactory;
            this.compound = false;
        }

        public TShapeWide createWide() {
            return wideFactory.get();
        }

        @Override
        protected void Dispose(int index, BufferPool pool) {
        }

        @Override
        protected void RemoveAndDisposeChildren(int index, Shapes shapes, BufferPool pool) {
        }

        @Override
        public BodyInertia ComputeInertia(int shapeIndex, float mass) {
            return get(shapeIndex).ComputeInertia(mass);
        }

        @Override
        public void ComputeBounds(BoundingBoxBatcher batcher) {
            batcher.ExecuteConvexBatch(this);
        }

        @Override
        public void ComputeBounds(int shapeIndex, Quaternion orientation, Vector3 min, Vector3 max) {
            get(shapeIndex).ComputeBounds(orientation, min, max);
        }

        @Override
        public void ComputeBounds(int shapeIndex, Quaternion orientation, float[] maximumRadius, float[] angularExpansion, Vector3 min, Vector3 max) {
            TShape shape = get(shapeIndex);
            shape.ComputeBounds(orientation, min, max);
            shape.ComputeAngularExpansionData(maximumRadius, angularExpansion);
        }

        @Override
        public <TRayHitHandler extends IShapeRayHitHandler> void RayTest(int shapeIndex, RigidPose pose, RayData ray, float[] maximumT, BufferPool pool, TRayHitHandler hitHandler) {
            float[] t = new float[1];
            Vector3 normal = new Vector3();
            if (get(shapeIndex).RayTest(pose, ray.Origin, ray.Direction, t, normal) && t[0] <= maximumT[0]) {
                hitHandler.OnRayHit(ray, maximumT, t[0], normal, 0);
            }
        }

        @Override
        public <TRayHitHandler extends IShapeRayHitHandler> void RayTest(int shapeIndex, RigidPose pose, RaySource rays, BufferPool pool, TRayHitHandler hitHandler) {
            WideRayTester.Test(get(shapeIndex), wideFactory, pose, rays, hitHandler);
        }
    }

    /**
     * Specialized batch for {@link ConvexHull} shapes that disposes native hull buffers.
     */
    public static final class ConvexHullShapeBatch extends ConvexShapeBatch<ConvexHull, ConvexHull.ConvexHullWide> {
        public ConvexHullShapeBatch(BufferPool pool, int initialShapeCount) {
            super(pool, initialShapeCount, ConvexHull.Id, 64, ConvexHull.ConvexHullWide::new);
        }

        @Override
        protected void Dispose(int index, BufferPool pool) {
            ConvexHull hull = get(index);
            if (hull != null) hull.Dispose(pool);
        }
    }

    /**
     * Shape batch for homogeneous compound shapes (e.g. {@link Mesh}).
     */
    public static final class HomogeneousCompoundShapeBatch<TShape extends IHomogeneousCompoundShape<TChildShape, TChildShapeWide>, TChildShape extends IConvexShape, TChildShapeWide extends IShapeWide<TChildShape>>
            extends TypedShapeBatch<TShape> {

        public HomogeneousCompoundShapeBatch(BufferPool pool, int initialShapeCount, int typeId, int shapeDataSize) {
            super(pool, initialShapeCount, typeId, shapeDataSize);
            this.compound = true;
        }

        @Override
        protected void Dispose(int index, BufferPool pool) {
            TShape s = get(index);
            if (s != null) s.Dispose(pool);
        }

        @Override
        protected void RemoveAndDisposeChildren(int index, Shapes shapes, BufferPool pool) {
        }

        @Override
        public void ComputeBounds(BoundingBoxBatcher batcher) {
            batcher.ExecuteHomogeneousCompoundBatch(this);
        }

        @Override
        public void ComputeBounds(int shapeIndex, Quaternion orientation, Vector3 min, Vector3 max) {
            get(shapeIndex).ComputeBounds(orientation, min, max);
        }

        @Override
        public <TRayHitHandler extends IShapeRayHitHandler> void RayTest(int shapeIndex, RigidPose pose, RayData ray, float[] maximumT, BufferPool pool, TRayHitHandler hitHandler) {
            get(shapeIndex).RayTest(pose, ray, maximumT, pool, hitHandler);
        }

        @Override
        public <TRayHitHandler extends IShapeRayHitHandler> void RayTest(int shapeIndex, RigidPose pose, RaySource rays, BufferPool pool, TRayHitHandler hitHandler) {
            get(shapeIndex).RayTest(pose, rays, pool, hitHandler);
        }
    }

    /**
     * Shape batch for heterogeneous compound shapes ({@link Compound}, {@link BigCompound}).
     */
    public static final class CompoundShapeBatch<TShape extends ICompoundShape> extends TypedShapeBatch<TShape> {
        private final Shapes shapeBatches;

        public CompoundShapeBatch(BufferPool pool, int initialShapeCount, Shapes shapeBatches, int typeId, int shapeDataSize) {
            super(pool, initialShapeCount, typeId, shapeDataSize);
            this.shapeBatches = shapeBatches;
            this.compound = true;
        }

        @Override
        protected void Dispose(int index, BufferPool pool) {
            TShape s = get(index);
            if (s != null) s.Dispose(pool);
        }

        @Override
        protected void RemoveAndDisposeChildren(int index, Shapes shapes, BufferPool pool) {
            TShape shape = get(index);
            if (shape != null) {
                for (int i = 0; i < shape.ChildCount(); ++i) {
                    CompoundChild child = shape.GetChild(i);
                    shapes.RecursivelyRemoveAndDispose(child.ShapeIndex, pool);
                }
            }
        }

        @Override
        public void ComputeBounds(BoundingBoxBatcher batcher) {
            batcher.ExecuteCompoundBatch(this);
        }

        @Override
        public void ComputeBounds(int shapeIndex, Quaternion orientation, Vector3 min, Vector3 max) {
            get(shapeIndex).ComputeBounds(orientation, shapeBatches, min, max);
        }

        @Override
        public <TRayHitHandler extends IShapeRayHitHandler> void RayTest(int shapeIndex, RigidPose pose, RayData ray, float[] maximumT, BufferPool pool, TRayHitHandler hitHandler) {
            get(shapeIndex).RayTest(pose, ray, maximumT, shapeBatches, pool, hitHandler);
        }

        @Override
        public <TRayHitHandler extends IShapeRayHitHandler> void RayTest(int shapeIndex, RigidPose pose, RaySource rays, BufferPool pool, TRayHitHandler hitHandler) {
            get(shapeIndex).RayTest(pose, rays, shapeBatches, pool, hitHandler);
        }
    }
}
