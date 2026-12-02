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
import net.chiretallyn.bepu.physics.RigidPose;
import net.chiretallyn.bepu.utilities.*;
import net.chiretallyn.bepu.utilities.memory.Buffer;
import net.chiretallyn.bepu.utilities.memory.BufferPool;

import java.util.ArrayList;
import java.util.List;

/**
 * Reusable convenience type for incrementally building compound shapes ({@code CompoundBuilder.cs}).
 */
public final class CompoundBuilder implements AutoCloseable {

    public final List<Child> Children;
    public BufferPool Pool;
    public Shapes Shapes;
    public CompoundBuilder(BufferPool pool, Shapes shapes, int initialBuilderCapacity) {
        this.Pool = pool;
        this.Shapes = shapes;
        this.Children = new ArrayList<>(Math.max(4, initialBuilderCapacity));
    }

    /**
     * Gets the contribution to an inertia tensor of a point mass at the given offset from the center of mass.
     */
    public static void GetOffsetInertiaContribution(Vector3 offset, float mass, Symmetric3x3 contribution) {
        float inner = Vector3.Dot(offset, offset);
        contribution.XX = mass * (inner - offset.X * offset.X);
        contribution.YX = -mass * (offset.Y * offset.X);
        contribution.YY = mass * (inner - offset.Y * offset.Y);
        contribution.ZX = -mass * (offset.Z * offset.X);
        contribution.ZY = -mass * (offset.Z * offset.Y);
        contribution.ZZ = mass * (inner - offset.Z * offset.Z);
    }

    /**
     * Rotates a local inverse inertia tensor by {@code orientation}: {@code R * I^-1 * R^T}.
     */
    public static void rotateInverseInertia(Symmetric3x3 localInverseInertia, Quaternion orientation, Symmetric3x3 rotatedInverseInertia) {
        Matrix3x3 basis = new Matrix3x3();
        Matrix3x3.CreateFromQuaternion(orientation, basis);
        Symmetric3x3.RotationSandwich(basis, localInverseInertia, rotatedInverseInertia);
    }

    /**
     * Computes the uninverted inertia contribution of a child.
     */
    public static Symmetric3x3 ComputeInertiaForChild(RigidPose pose, Symmetric3x3 inverseLocalInertia, float mass) {
        return ComputeInertiaForChild(pose.Position, pose.Orientation, inverseLocalInertia, mass);
    }

    /**
     * Computes the uninverted inertia contribution of a child.
     */
    public static Symmetric3x3 ComputeInertiaForChild(Vector3 position, Quaternion orientation, Symmetric3x3 inverseLocalInertia, float mass) {
        Symmetric3x3 offsetContrib = new Symmetric3x3();
        GetOffsetInertiaContribution(position, mass, offsetContrib);
        Symmetric3x3 rotatedInv = new Symmetric3x3();
        rotateInverseInertia(inverseLocalInertia, orientation, rotatedInv);
        Symmetric3x3 inertia = new Symmetric3x3();
        Symmetric3x3.Invert(rotatedInv, inertia);
        Symmetric3x3.Add(offsetContrib, inertia, inertia);
        return inertia;
    }

    public static BodyInertia ComputeInertia(Buffer<CompoundChild> children, float[] childMasses, Shapes shapes) {
        Symmetric3x3 summed = new Symmetric3x3();
        float massSum = 0f;
        for (int i = 0; i < children.Length(); ++i) {
            CompoundChild child = children.get(i);
            if (shapes.get(child.ShapeIndex.Type()) instanceof ShapeBatch.IConvexShapeBatch batch) {
                Symmetric3x3 invLocal = batch.ComputeInertia(child.ShapeIndex.Index(), childMasses[i]).InverseInertiaTensor;
                Symmetric3x3.Add(summed, ComputeInertiaForChild(child.LocalPosition, child.LocalOrientation, invLocal, childMasses[i]), summed);
            }
            massSum += childMasses[i];
        }
        BodyInertia inertia = new BodyInertia();
        Symmetric3x3.Invert(summed, inertia.InverseInertiaTensor);
        inertia.InverseMass = 1f / massSum;
        return inertia;
    }

    public static BodyInertia ComputeInertia(Buffer<CompoundChild> children, float[] childMasses, Shapes shapes, Vector3 centerOfMass) {
        centerOfMass.set(0f, 0f, 0f);
        float massSum = 0f;
        for (int i = 0; i < children.Length(); ++i) {
            CompoundChild child = children.get(i);
            centerOfMass.X += childMasses[i] * child.LocalPosition.X;
            centerOfMass.Y += childMasses[i] * child.LocalPosition.Y;
            centerOfMass.Z += childMasses[i] * child.LocalPosition.Z;
            massSum += childMasses[i];
        }
        float invMass = 1f / massSum;
        centerOfMass.scaleInPlace(invMass);

        Symmetric3x3 summed = new Symmetric3x3();
        for (int i = 0; i < children.Length(); ++i) {
            CompoundChild child = children.get(i);
            child.LocalPosition.subtractInPlace(centerOfMass);
            children.set(i, child);
            if (shapes.get(child.ShapeIndex.Type()) instanceof ShapeBatch.IConvexShapeBatch batch) {
                Symmetric3x3 invLocal = batch.ComputeInertia(child.ShapeIndex.Index(), childMasses[i]).InverseInertiaTensor;
                Symmetric3x3.Add(summed, ComputeInertiaForChild(child.LocalPosition, child.LocalOrientation, invLocal, childMasses[i]), summed);
            }
        }
        BodyInertia inertia = new BodyInertia();
        Symmetric3x3.Invert(summed, inertia.InverseInertiaTensor);
        inertia.InverseMass = invMass;
        return inertia;
    }

    public void Add(TypedIndex shape, RigidPose localPose, Symmetric3x3 localInverseInertia, float weight) {
        assert Compound.ValidateChildIndex(shape, Shapes);
        Children.add(new Child(localPose, shape, weight, localInverseInertia));
    }

    public void Add(TypedIndex shape, RigidPose localPose, BodyInertia childInertia) {
        assert childInertia.InverseMass > 0f : "Child masses should be finite.";
        Add(shape, localPose, childInertia.InverseInertiaTensor, 1f / childInertia.InverseMass);
    }

    public void AddForKinematic(TypedIndex shape, RigidPose localPose, float weight) {
        assert Compound.ValidateChildIndex(shape, Shapes);
        Children.add(new Child(localPose, shape, weight, new Symmetric3x3()));
    }

    public <TShape extends IConvexShape> void Add(TShape shape, RigidPose localPose, float weight) {
        Add(Shapes.Add(shape), localPose, shape.ComputeInertia(weight).InverseInertiaTensor, weight);
    }

    public <TShape extends IConvexShape> void AddForKinematic(TShape shape, RigidPose localPose, float weight) {
        AddForKinematic(Shapes.Add(shape), localPose, weight);
    }

    /**
     * Builds recentered dynamic compound children + combined inertia + center of mass.
     */
    public Buffer<CompoundChild> BuildDynamicCompound(BodyInertia outInertia, Vector3 outCenter) {
        outCenter.set(0f, 0f, 0f);
        float totalWeight = 0f;
        for (Child c : Children) {
            outCenter.X += c.LocalPose.Position.X * c.Weight;
            outCenter.Y += c.LocalPose.Position.Y * c.Weight;
            outCenter.Z += c.LocalPose.Position.Z * c.Weight;
            totalWeight += c.Weight;
        }
        outInertia.InverseMass = 1f / totalWeight;
        outCenter.scaleInPlace(outInertia.InverseMass);

        Buffer<CompoundChild> result = Pool.take(Children.size(), CompoundChild.CODEC);
        Symmetric3x3 summed = new Symmetric3x3();
        for (int i = 0; i < Children.size(); ++i) {
            Child src = Children.get(i);
            Vector3 localPos = Vector3.subtract(src.LocalPose.Position, outCenter);
            CompoundChild dst = new CompoundChild(new RigidPose(localPos, src.LocalPose.Orientation), src.ShapeIndex);
            result.set(i, dst);
            Symmetric3x3.Add(ComputeInertiaForChild(localPos, src.LocalPose.Orientation, src.LocalInverseInertia, src.Weight), summed, summed);
        }
        Symmetric3x3.Invert(summed, outInertia.InverseInertiaTensor);
        return result;
    }

    /**
     * Builds non-recentered dynamic compound children + combined inertia.
     */
    public Buffer<CompoundChild> BuildDynamicCompound(BodyInertia outInertia) {
        float totalWeight = 0f;
        for (Child c : Children) totalWeight += c.Weight;
        outInertia.InverseMass = 1f / totalWeight;

        Buffer<CompoundChild> result = Pool.take(Children.size(), CompoundChild.CODEC);
        Symmetric3x3 summed = new Symmetric3x3();
        for (int i = 0; i < Children.size(); ++i) {
            Child src = Children.get(i);
            result.set(i, new CompoundChild(src.LocalPose, src.ShapeIndex));
            Symmetric3x3.Add(ComputeInertiaForChild(src.LocalPose, src.LocalInverseInertia, src.Weight), summed, summed);
        }
        Symmetric3x3.Invert(summed, outInertia.InverseInertiaTensor);
        return result;
    }

    /**
     * Builds recentered kinematic compound children.
     */
    public Buffer<CompoundChild> BuildKinematicCompound(Vector3 outCenter) {
        outCenter.set(0f, 0f, 0f);
        float totalWeight = 0f;
        for (Child c : Children) {
            outCenter.X += c.LocalPose.Position.X * c.Weight;
            outCenter.Y += c.LocalPose.Position.Y * c.Weight;
            outCenter.Z += c.LocalPose.Position.Z * c.Weight;
            totalWeight += c.Weight;
        }
        outCenter.scaleInPlace(1f / totalWeight);
        Buffer<CompoundChild> result = Pool.take(Children.size(), CompoundChild.CODEC);
        for (int i = 0; i < Children.size(); ++i) {
            Child src = Children.get(i);
            Vector3 localPos = Vector3.subtract(src.LocalPose.Position, outCenter);
            result.set(i, new CompoundChild(new RigidPose(localPos, src.LocalPose.Orientation), src.ShapeIndex));
        }
        return result;
    }

    /**
     * Builds non-recentered kinematic compound children.
     */
    public Buffer<CompoundChild> BuildKinematicCompound() {
        Buffer<CompoundChild> result = Pool.take(Children.size(), CompoundChild.CODEC);
        for (int i = 0; i < Children.size(); ++i) {
            Child src = Children.get(i);
            result.set(i, new CompoundChild(src.LocalPose, src.ShapeIndex));
        }
        return result;
    }

    public void Reset() {
        Children.clear();
    }

    public void Dispose() {
        Children.clear();
    }

    @Override
    public void close() {
        Dispose();
    }

    public static final class Child {
        public RigidPose LocalPose;
        public TypedIndex ShapeIndex;
        public float Weight;
        public Symmetric3x3 LocalInverseInertia;

        public Child(RigidPose localPose, TypedIndex shapeIndex, float weight, Symmetric3x3 localInverseInertia) {
            this.LocalPose = localPose.copy();
            this.ShapeIndex = shapeIndex;
            this.Weight = weight;
            this.LocalInverseInertia = localInverseInertia != null ? localInverseInertia.copy() : new Symmetric3x3();
        }
    }
}
