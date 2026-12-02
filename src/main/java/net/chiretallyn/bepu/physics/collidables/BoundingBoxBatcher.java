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

import jdk.incubator.vector.FloatVector;
import jdk.incubator.vector.IntVector;
import net.chiretallyn.bepu.physics.*;
import net.chiretallyn.bepu.physics.collisiondetection.BroadPhase;
import net.chiretallyn.bepu.utilities.*;
import net.chiretallyn.bepu.utilities.memory.BufferPool;

/**
 * Batches per-type bounding box updates using wide SIMD during pose integration ({@code BoundingBoxBatcher.cs}).
 */
public final class BoundingBoxBatcher {

    public static final int CollidablesPerFlush = 16;
    final BufferPool pool;
    final Shapes shapes;
    final Bodies bodies;
    final BroadPhase broadPhase;
    final float dt;
    private final BoundingBoxBatch[] batches;
    private int minimumBatchIndex;
    private int maximumBatchIndex;
    public BoundingBoxBatcher(Bodies bodies, Shapes shapes, BroadPhase broadPhase, BufferPool pool, float dt) {
        this.bodies = bodies;
        this.shapes = shapes;
        this.broadPhase = broadPhase;
        this.pool = pool;
        this.dt = dt;
        int span = shapes.RegisteredTypeSpan();
        this.batches = new BoundingBoxBatch[span];
        this.minimumBatchIndex = span;
        this.maximumBatchIndex = -1;
    }

    public <TShape extends IConvexShape, TShapeWide extends IShapeWide<TShape>>
    void ExecuteConvexBatch(ShapeBatch.ConvexShapeBatch<TShape, TShapeWide> shapeBatch) {
        TShapeWide shapeWide = shapeBatch.createWide();
        BoundingBoxBatch batch = batches[shapeBatch.TypeId()];
        BodySet activeSet = bodies.ActiveSet();
        int w = BepuSimd.VECTOR_WIDTH;
        FloatVector dtWide = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, dt);
        float[] minMarginArr = new float[w];
        float[] maxMarginArr = new float[w];
        int[] allowExpArr = new int[w];

        Vector3Wide positions = new Vector3Wide();
        QuaternionWide orientations = new QuaternionWide();
        BodyVelocityWide velocities = new BodyVelocityWide();
        FloatVector[] maxRadius = new FloatVector[1];
        FloatVector[] maxAngExp = new FloatVector[1];
        Vector3Wide bundleMin = new Vector3Wide(), bundleMax = new Vector3Wide();
        Vector3Wide minExp = new Vector3Wide(), maxExp = new Vector3Wide();
        Vector3 curMin = new Vector3(), curMax = new Vector3(), laneMin = new Vector3(), laneMax = new Vector3();

        for (int bundleStart = 0; bundleStart < batch.count; bundleStart += w) {
            int countInBundle = Math.min(w, batch.count - bundleStart);
            for (int inner = 0; inner < countInBundle; ++inner) {
                int idx = bundleStart + inner;
                shapeWide.WriteSlot(inner, shapeBatch.get(batch.shapeIndices[idx]));
                Collidable c = activeSet.Collidables.get(batch.continuations[idx].BodyIndex());
                minMarginArr[inner] = c.MinimumSpeculativeMargin;
                maxMarginArr[inner] = c.MaximumSpeculativeMargin;
                allowExpArr[inner] = c.Continuity.AllowExpansionBeyondSpeculativeMargin() ? -1 : 0;
                Vector3Wide.WriteSlot(batch.poses[idx].Position, inner, positions);
                QuaternionWide.WriteSlot(batch.poses[idx].Orientation, inner, orientations);
                BodyVelocityWide.WriteSlot(batch.velocities[idx], inner, velocities);
            }

            shapeWide.GetBounds(orientations, countInBundle, maxRadius, maxAngExp, bundleMin, bundleMax);
            FloatVector angBoundsExp = BoundingBoxHelpers.GetAngularBoundsExpansion(Vector3Wide.Length(velocities.Angular), dtWide, maxRadius[0], maxAngExp[0]);
            FloatVector specMargin = Vector3Wide.Length(velocities.Linear).mul(dtWide).add(angBoundsExp);
            FloatVector minMargin = FloatVector.fromArray(BepuSimd.FLOAT_SPECIES, minMarginArr, 0);
            FloatVector maxMargin = FloatVector.fromArray(BepuSimd.FLOAT_SPECIES, maxMarginArr, 0);
            IntVector allowBeyond = IntVector.fromArray(BepuSimd.INT_SPECIES, allowExpArr, 0);
            specMargin = minMargin.max(maxMargin.min(specMargin));
            FloatVector maxAllowed = BepuSimd.conditionalSelect(allowBeyond, FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, Float.MAX_VALUE), specMargin);

            BoundingBoxHelpers.GetBoundsExpansion(velocities.Linear, dtWide, angBoundsExp, minExp, maxExp);
            Vector3Wide.Max(maxAllowed.neg(), minExp, minExp);
            Vector3Wide.Min(maxAllowed, maxExp, maxExp);
            Vector3Wide.Add(bundleMin, minExp, bundleMin);
            Vector3Wide.Add(positions, bundleMin, bundleMin);
            Vector3Wide.Add(bundleMax, maxExp, bundleMax);
            Vector3Wide.Add(positions, bundleMax, bundleMax);

            for (int inner = 0; inner < countInBundle; ++inner) {
                BoundsContinuation cont = batch.continuations[bundleStart + inner];
                int bodyIndex = cont.BodyIndex();
                Collidable collidable = activeSet.Collidables.get(bodyIndex);
                laneMin.set(bundleMin.X.lane(inner), bundleMin.Y.lane(inner), bundleMin.Z.lane(inner));
                laneMax.set(bundleMax.X.lane(inner), bundleMax.Y.lane(inner), bundleMax.Z.lane(inner));
                if (cont.CompoundChild()) {
                    collidable.SpeculativeMargin = Math.max(collidable.SpeculativeMargin, specMargin.lane(inner));
                    broadPhase.GetActiveBounds(collidable.BroadPhaseIndex, curMin, curMax);
                    BoundingBox.CreateMerged(curMin, curMax, laneMin, laneMax, curMin, curMax);
                    broadPhase.SetActiveBounds(collidable.BroadPhaseIndex, curMin, curMax);
                } else {
                    collidable.SpeculativeMargin = specMargin.lane(inner);
                    broadPhase.SetActiveBounds(collidable.BroadPhaseIndex, laneMin, laneMax);
                }
                activeSet.Collidables.set(bodyIndex, collidable);
            }
        }
    }

    public <TShape extends IHomogeneousCompoundShape<TChildShape, TChildShapeWide>, TChildShape extends IConvexShape, TChildShapeWide extends IShapeWide<TChildShape>>
    void ExecuteHomogeneousCompoundBatch(ShapeBatch.HomogeneousCompoundShapeBatch<TShape, TChildShape, TChildShapeWide> shapeBatch) {
        BoundingBoxBatch batch = batches[shapeBatch.TypeId()];
        BodySet activeSet = bodies.ActiveSet();
        Vector3 min = new Vector3(), max = new Vector3(), minExp = new Vector3(), maxExp = new Vector3();
        for (int i = 0; i < batch.count; ++i) {
            int bodyIndex = batch.continuations[i].BodyIndex();
            Collidable collidable = activeSet.Collidables.get(bodyIndex);
            RigidPose pose = batch.poses[i];
            BodyVelocity vel = batch.velocities[i];
            shapeBatch.get(batch.shapeIndices[i]).ComputeBounds(pose.Orientation, min, max);
            float absMinX = Math.abs(min.X), absMinY = Math.abs(min.Y), absMinZ = Math.abs(min.Z);
            float absMaxX = Math.abs(max.X), absMaxY = Math.abs(max.Y), absMaxZ = Math.abs(max.Z);
            float mx = Math.max(absMinX, absMaxX), my = Math.max(absMinY, absMaxY), mz = Math.max(absMinZ, absMaxZ);
            float maxRad = (float) Math.sqrt(mx * mx + my * my + mz * mz);
            float minRad = Math.min(Math.min(absMinX, absMaxX), Math.min(Math.min(absMinY, absMaxY), Math.min(absMinZ, absMaxZ)));
            float maxAngExp = maxRad - minRad;

            float angExp = BoundingBoxHelpers.GetAngularBoundsExpansion(vel.Angular.Length(), dt, maxRad, maxAngExp);
            float specMargin = Math.max(collidable.MinimumSpeculativeMargin, Math.min(collidable.MaximumSpeculativeMargin, vel.Linear.Length() * dt + angExp));
            collidable.SpeculativeMargin = specMargin;
            activeSet.Collidables.set(bodyIndex, collidable);
            float maxAllowed = collidable.Continuity.AllowExpansionBeyondSpeculativeMargin() ? Float.MAX_VALUE : specMargin;
            BoundingBoxHelpers.GetBoundsExpansion(vel.Linear, dt, angExp, minExp, maxExp);
            min.set(pose.Position.X + min.X + Math.max(-maxAllowed, minExp.X),
                    pose.Position.Y + min.Y + Math.max(-maxAllowed, minExp.Y),
                    pose.Position.Z + min.Z + Math.max(-maxAllowed, minExp.Z));
            max.set(pose.Position.X + max.X + Math.min(maxAllowed, maxExp.X),
                    pose.Position.Y + max.Y + Math.min(maxAllowed, maxExp.Y),
                    pose.Position.Z + max.Z + Math.min(maxAllowed, maxExp.Z));
            broadPhase.SetActiveBounds(collidable.BroadPhaseIndex, min, max);
        }
    }

    public <TShape extends ICompoundShape> void ExecuteCompoundBatch(ShapeBatch.CompoundShapeBatch<TShape> shapeBatch) {
        BoundingBoxBatch batch = batches[shapeBatch.TypeId()];
        BodySet activeSet = bodies.ActiveSet();
        Vector3 minInit = new Vector3(Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE);
        Vector3 maxInit = new Vector3(-Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE);
        for (int i = 0; i < batch.count; ++i) {
            int bodyIndex = batch.continuations[i].BodyIndex();
            Collidable collidable = activeSet.Collidables.get(bodyIndex);
            collidable.SpeculativeMargin = 0f;
            activeSet.Collidables.set(bodyIndex, collidable);
            broadPhase.SetActiveBounds(collidable.BroadPhaseIndex, minInit, maxInit);
            shapeBatch.get(batch.shapeIndices[i]).AddChildBoundsToBatcher(this, batch.poses[i], batch.velocities[i], bodyIndex);
        }
    }

    private void addInternal(TypedIndex shapeIndex, RigidPose pose, BodyVelocity velocity, BoundsContinuation continuation) {
        int typeIndex = shapeIndex.Type();
        BoundingBoxBatch batchSlot = batches[typeIndex];
        if (batchSlot == null) {
            batchSlot = new BoundingBoxBatch();
            batches[typeIndex] = batchSlot;
            if (typeIndex < minimumBatchIndex) minimumBatchIndex = typeIndex;
            if (typeIndex > maximumBatchIndex) maximumBatchIndex = typeIndex;
        }
        batchSlot.add(shapeIndex.Index(), pose, velocity, continuation);
        if (batchSlot.count == CollidablesPerFlush) {
            shapes.get(typeIndex).ComputeBounds(this);
            batchSlot.count = 0;
        }
    }

    public void Add(int bodyIndex, RigidPose pose, BodyVelocity velocity, Collidable collidable) {
        if (collidable.Shape != null && collidable.Shape.Exists()) {
            addInternal(collidable.Shape, pose, velocity, BoundsContinuation.CreateContinuation(bodyIndex));
        }
    }

    public void AddCompoundChild(int bodyIndex, TypedIndex shapeIndex, RigidPose pose, BodyVelocity velocity) {
        addInternal(shapeIndex, pose, velocity, BoundsContinuation.CreateCompoundChildContinuation(bodyIndex));
    }

    public void Flush() {
        for (int i = maximumBatchIndex; i >= minimumBatchIndex; --i) {
            BoundingBoxBatch batch = batches[i];
            if (batch != null && batch.count > 0) {
                shapes.get(i).ComputeBounds(this);
                batch.count = 0;
            }
        }
    }

    /**
     * Bit-packed body index + compound-child flag.
     */
    public static final class BoundsContinuation {
        private final int packed;

        private BoundsContinuation(int packed) {
            this.packed = packed;
        }

        public static BoundsContinuation CreateContinuation(int bodyIndex) {
            return new BoundsContinuation(bodyIndex);
        }

        public static BoundsContinuation CreateCompoundChildContinuation(int compoundBodyIndex) {
            return new BoundsContinuation((1 << 31) | compoundBodyIndex);
        }

        public int BodyIndex() {
            return packed & 0x7FFF_FFFF;
        }

        public boolean CompoundChild() {
            return (packed & (1 << 31)) != 0;
        }
    }

    private static final class BoundingBoxBatch {
        final int[] shapeIndices = new int[CollidablesPerFlush];
        final BoundsContinuation[] continuations = new BoundsContinuation[CollidablesPerFlush];
        final RigidPose[] poses = new RigidPose[CollidablesPerFlush];
        final BodyVelocity[] velocities = new BodyVelocity[CollidablesPerFlush];
        int count = 0;

        void add(int shapeIndex, RigidPose pose, BodyVelocity velocity, BoundsContinuation cont) {
            shapeIndices[count] = shapeIndex;
            continuations[count] = cont;
            poses[count] = pose.copy();
            velocities[count] = velocity.copy();
            ++count;
        }
    }
}
