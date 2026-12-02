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
import net.chiretallyn.bepu.physics.BodyInertia;
import net.chiretallyn.bepu.physics.RigidPose;
import net.chiretallyn.bepu.physics.RigidPoseWide;
import net.chiretallyn.bepu.physics.collisiondetection.ISupportFinder;
import net.chiretallyn.bepu.utilities.*;
import net.chiretallyn.bepu.utilities.memory.BufferPool;

/**
 * Collision shape representing a solid cuboid ({@code Box.cs}).
 */
public final class Box implements IConvexShape {

    /**
     * Type id of box shapes.
     */
    public static final int Id = 2;

    /**
     * Half of the box's width along its local X axis.
     */
    public float HalfWidth;
    /**
     * Half of the box's height along its local Y axis.
     */
    public float HalfHeight;
    /**
     * Half of the box's length along its local Z axis.
     */
    public float HalfLength;

    public Box() {
    }

    /**
     * Creates a Box shape from full dimensions (width, height, length).
     */
    public Box(float width, float height, float length) {
        this.HalfWidth = width * 0.5f;
        this.HalfHeight = height * 0.5f;
        this.HalfLength = length * 0.5f;
    }

    public float Width() {
        return HalfWidth * 2f;
    }

    public void setWidth(float value) {
        HalfWidth = value * 0.5f;
    }

    public float Height() {
        return HalfHeight * 2f;
    }

    public void setHeight(float value) {
        HalfHeight = value * 0.5f;
    }

    public float Length() {
        return HalfLength * 2f;
    }

    public void setLength(float value) {
        HalfLength = value * 0.5f;
    }

    @Override
    public int TypeId() {
        return Id;
    }

    @Override
    public void ComputeBounds(Quaternion orientation, Vector3 min, Vector3 max) {
        Matrix3x3 basis = new Matrix3x3();
        Matrix3x3.CreateFromQuaternion(orientation, basis);
        float maxX = Math.abs(HalfWidth * basis.X.X) + Math.abs(HalfHeight * basis.Y.X) + Math.abs(HalfLength * basis.Z.X);
        float maxY = Math.abs(HalfWidth * basis.X.Y) + Math.abs(HalfHeight * basis.Y.Y) + Math.abs(HalfLength * basis.Z.Y);
        float maxZ = Math.abs(HalfWidth * basis.X.Z) + Math.abs(HalfHeight * basis.Y.Z) + Math.abs(HalfLength * basis.Z.Z);
        max.set(maxX, maxY, maxZ);
        min.set(-maxX, -maxY, -maxZ);
    }

    @Override
    public void ComputeAngularExpansionData(float[] maximumRadius, float[] maximumAngularExpansion) {
        float mr = (float) Math.sqrt(HalfWidth * HalfWidth + HalfHeight * HalfHeight + HalfLength * HalfLength);
        maximumRadius[0] = mr;
        maximumAngularExpansion[0] = mr - Math.min(HalfWidth, Math.min(HalfHeight, HalfLength));
    }

    @Override
    public boolean RayTest(RigidPose pose, Vector3 origin, Vector3 direction, float[] t, Vector3 normal) {
        Vector3 offset = Vector3.subtract(origin, pose.Position);
        Matrix3x3 orientation = new Matrix3x3();
        Matrix3x3.CreateFromQuaternion(pose.Orientation, orientation);
        Vector3 localOffset = new Vector3();
        Vector3 localDirection = new Vector3();
        Matrix3x3.TransformTranspose(offset, orientation, localOffset);
        Matrix3x3.TransformTranspose(direction, orientation, localDirection);

        float scaleX = (localDirection.X < 0f ? 1f : -1f) / Math.max(1e-15f, Math.abs(localDirection.X));
        float scaleY = (localDirection.Y < 0f ? 1f : -1f) / Math.max(1e-15f, Math.abs(localDirection.Y));
        float scaleZ = (localDirection.Z < 0f ? 1f : -1f) / Math.max(1e-15f, Math.abs(localDirection.Z));

        float negTX = (localOffset.X - HalfWidth) * scaleX;
        float negTY = (localOffset.Y - HalfHeight) * scaleY;
        float negTZ = (localOffset.Z - HalfLength) * scaleZ;
        float posTX = (localOffset.X + HalfWidth) * scaleX;
        float posTY = (localOffset.Y + HalfHeight) * scaleY;
        float posTZ = (localOffset.Z + HalfLength) * scaleZ;

        float entryX = Math.min(negTX, posTX), exitX = Math.max(negTX, posTX);
        float entryY = Math.min(negTY, posTY), exitY = Math.max(negTY, posTY);
        float entryZ = Math.min(negTZ, posTZ), exitZ = Math.max(negTZ, posTZ);

        float earliestExit = Math.min(Math.min(exitX, exitY), exitZ);
        if (earliestExit < 0f) {
            t[0] = 0f;
            normal.set(0f, 0f, 0f);
            return false;
        }
        float latestEntry;
        if (entryX > entryY) {
            if (entryX > entryZ) {
                latestEntry = entryX;
                normal.set(orientation.X);
            } else {
                latestEntry = entryZ;
                normal.set(orientation.Z);
            }
        } else {
            if (entryY > entryZ) {
                latestEntry = entryY;
                normal.set(orientation.Y);
            } else {
                latestEntry = entryZ;
                normal.set(orientation.Z);
            }
        }
        if (earliestExit < latestEntry) {
            t[0] = 0f;
            normal.set(0f, 0f, 0f);
            return false;
        }
        t[0] = Math.max(0f, latestEntry);
        if (Vector3.Dot(normal, offset) < 0f) {
            normal.negateInPlace();
        }
        return true;
    }

    @Override
    public BodyInertia ComputeInertia(float mass) {
        BodyInertia inertia = new BodyInertia();
        inertia.InverseMass = 1f / mass;
        float x2 = HalfWidth * HalfWidth;
        float y2 = HalfHeight * HalfHeight;
        float z2 = HalfLength * HalfLength;
        inertia.InverseInertiaTensor.XX = inertia.InverseMass * 3f / (y2 + z2);
        inertia.InverseInertiaTensor.YY = inertia.InverseMass * 3f / (x2 + z2);
        inertia.InverseInertiaTensor.ZZ = inertia.InverseMass * 3f / (x2 + y2);
        return inertia;
    }

    @Override
    public ShapeBatch CreateShapeBatch(BufferPool pool, int initialCapacity, Shapes shapeBatches) {
        return new ShapeBatch.ConvexShapeBatch<>(pool, initialCapacity, Id, 12, BoxWide::new);
    }

    /**
     * Wide SIMD representation of {@link Box}.
     */
    public static final class BoxWide implements IShapeWide<Box> {
        public FloatVector HalfWidth = BepuSimd.FLOAT_ZERO;
        public FloatVector HalfHeight = BepuSimd.FLOAT_ZERO;
        public FloatVector HalfLength = BepuSimd.FLOAT_ZERO;

        @Override
        public boolean AllowOffsetMemoryAccess() {
            return true;
        }

        @Override
        public int MinimumWideRayCount() {
            return 3;
        }

        @Override
        public void Broadcast(Box shape) {
            HalfWidth = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, shape.HalfWidth);
            HalfHeight = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, shape.HalfHeight);
            HalfLength = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, shape.HalfLength);
        }

        @Override
        public void WriteFirst(Box source) {
            WriteSlot(0, source);
        }

        @Override
        public void WriteSlot(int index, Box source) {
            HalfWidth = HalfWidth.withLane(index, source.HalfWidth);
            HalfHeight = HalfHeight.withLane(index, source.HalfHeight);
            HalfLength = HalfLength.withLane(index, source.HalfLength);
        }

        @Override
        public void GetBounds(QuaternionWide orientations, int countInBundle, FloatVector[] maximumRadius, FloatVector[] maximumAngularExpansion, Vector3Wide min, Vector3Wide max) {
            Matrix3x3Wide basis = new Matrix3x3Wide();
            Matrix3x3Wide.CreateFromQuaternion(orientations, basis);
            max.X = HalfWidth.mul(basis.X.X).abs().add(HalfHeight.mul(basis.Y.X).abs()).add(HalfLength.mul(basis.Z.X).abs());
            max.Y = HalfWidth.mul(basis.X.Y).abs().add(HalfHeight.mul(basis.Y.Y).abs()).add(HalfLength.mul(basis.Z.Y).abs());
            max.Z = HalfWidth.mul(basis.X.Z).abs().add(HalfHeight.mul(basis.Y.Z).abs()).add(HalfLength.mul(basis.Z.Z).abs());
            Vector3Wide.Negate(max, min);

            FloatVector mr = HalfWidth.mul(HalfWidth).add(HalfHeight.mul(HalfHeight)).add(HalfLength.mul(HalfLength)).sqrt();
            maximumRadius[0] = mr;
            maximumAngularExpansion[0] = mr.sub(HalfWidth.min(HalfHeight.min(HalfLength)));
        }

        @Override
        public void RayTest(RigidPoseWide pose, RayWide ray, IntVector[] intersected, FloatVector[] t, Vector3Wide normal) {
            Vector3Wide offset = new Vector3Wide();
            Vector3Wide.Subtract(ray.Origin, pose.Position, offset);
            Matrix3x3Wide orientation = new Matrix3x3Wide();
            Matrix3x3Wide.CreateFromQuaternion(pose.Orientation, orientation);
            Vector3Wide localOffset = new Vector3Wide();
            Vector3Wide localDirection = new Vector3Wide();
            Matrix3x3Wide.TransformByTransposedWithoutOverlap(offset, orientation, localOffset);
            Matrix3x3Wide.TransformByTransposedWithoutOverlap(ray.Direction, orientation, localDirection);

            FloatVector eps = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-15f);
            FloatVector sX = BepuSimd.conditionalSelect(BepuSimd.greaterThan(localDirection.X, BepuSimd.FLOAT_ZERO), BepuSimd.FLOAT_NEG_ONE, BepuSimd.FLOAT_ONE).div(eps.max(localDirection.X.abs()));
            FloatVector sY = BepuSimd.conditionalSelect(BepuSimd.greaterThan(localDirection.Y, BepuSimd.FLOAT_ZERO), BepuSimd.FLOAT_NEG_ONE, BepuSimd.FLOAT_ONE).div(eps.max(localDirection.Y.abs()));
            FloatVector sZ = BepuSimd.conditionalSelect(BepuSimd.greaterThan(localDirection.Z, BepuSimd.FLOAT_ZERO), BepuSimd.FLOAT_NEG_ONE, BepuSimd.FLOAT_ONE).div(eps.max(localDirection.Z.abs()));

            FloatVector negTX = localOffset.X.sub(HalfWidth).mul(sX);
            FloatVector negTY = localOffset.Y.sub(HalfHeight).mul(sY);
            FloatVector negTZ = localOffset.Z.sub(HalfLength).mul(sZ);
            FloatVector posTX = localOffset.X.add(HalfWidth).mul(sX);
            FloatVector posTY = localOffset.Y.add(HalfHeight).mul(sY);
            FloatVector posTZ = localOffset.Z.add(HalfLength).mul(sZ);

            FloatVector entryX = negTX.min(posTX), exitX = negTX.max(posTX);
            FloatVector entryY = negTY.min(posTY), exitY = negTY.max(posTY);
            FloatVector entryZ = negTZ.min(posTZ), exitZ = negTZ.max(posTZ);

            FloatVector earliestExit = exitX.min(exitY).min(exitZ);
            FloatVector earliestEntry = entryX.max(entryY).max(entryZ);
            FloatVector hitT = BepuSimd.FLOAT_ZERO.max(earliestEntry);
            t[0] = hitT;
            intersected[0] = BepuSimd.lessThanOrEqual(hitT, earliestExit);

            IntVector useX = BepuSimd.equals(earliestEntry, entryX);
            IntVector useY = BepuSimd.andNot(BepuSimd.equals(earliestEntry, entryY), useX);
            normal.X = BepuSimd.conditionalSelect(useX, orientation.X.X, BepuSimd.conditionalSelect(useY, orientation.Y.X, orientation.Z.X));
            normal.Y = BepuSimd.conditionalSelect(useX, orientation.X.Y, BepuSimd.conditionalSelect(useY, orientation.Y.Y, orientation.Z.Y));
            normal.Z = BepuSimd.conditionalSelect(useX, orientation.X.Z, BepuSimd.conditionalSelect(useY, orientation.Y.Z, orientation.Z.Z));
            IntVector shouldNegate = BepuSimd.lessThan(Vector3Wide.Dot(normal, offset), BepuSimd.FLOAT_ZERO);
            normal.X = BepuSimd.conditionalSelect(shouldNegate, normal.X.neg(), normal.X);
            normal.Y = BepuSimd.conditionalSelect(shouldNegate, normal.Y.neg(), normal.Y);
            normal.Z = BepuSimd.conditionalSelect(shouldNegate, normal.Z.neg(), normal.Z);
        }
    }

    /**
     * Support finder for {@link Box}.
     */
    public static final class BoxSupportFinder implements ISupportFinder<Box, BoxWide> {
        public static final BoxSupportFinder INSTANCE = new BoxSupportFinder();

        @Override
        public boolean HasMargin() {
            return false;
        }

        @Override
        public FloatVector GetMargin(BoxWide shape) {
            return BepuSimd.FLOAT_ZERO;
        }

        @Override
        public void ComputeSupport(BoxWide shape, Matrix3x3Wide orientation, Vector3Wide direction, IntVector terminatedLanes, Vector3Wide support) {
            Vector3Wide localDir = new Vector3Wide();
            Matrix3x3Wide.TransformByTransposedWithoutOverlap(direction, orientation, localDir);
            Vector3Wide localSup = new Vector3Wide();
            ComputeLocalSupport(shape, localDir, terminatedLanes, localSup);
            Matrix3x3Wide.TransformWithoutOverlap(localSup, orientation, support);
        }

        @Override
        public void ComputeLocalSupport(BoxWide shape, Vector3Wide direction, IntVector terminatedLanes, Vector3Wide support) {
            support.X = BepuSimd.conditionalSelect(BepuSimd.lessThan(direction.X, BepuSimd.FLOAT_ZERO), shape.HalfWidth.neg(), shape.HalfWidth);
            support.Y = BepuSimd.conditionalSelect(BepuSimd.lessThan(direction.Y, BepuSimd.FLOAT_ZERO), shape.HalfHeight.neg(), shape.HalfHeight);
            support.Z = BepuSimd.conditionalSelect(BepuSimd.lessThan(direction.Z, BepuSimd.FLOAT_ZERO), shape.HalfLength.neg(), shape.HalfLength);
        }
    }
}
