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
package net.chiretallyn.bepu.physics.constraints.contact;

import net.chiretallyn.bepu.physics.collisiondetection.PairMaterialProperties;
import net.chiretallyn.bepu.physics.constraints.IConstraintDescription;
import net.chiretallyn.bepu.physics.constraints.SpringSettings;
import net.chiretallyn.bepu.utilities.Vector3;

/**
 * Interfaces and value structs describing convex and nonconvex contact constraints.
 * <p>Source: {@code BepuPhysics/Constraints/Contact/IContactConstraintDescription.cs}</p>
 */
public final class IContactConstraintDescription {
    private IContactConstraintDescription() {
    }

    public interface IConvexOneBodyContactConstraintDescription<TDescription extends IConvexOneBodyContactConstraintDescription<TDescription>>
            extends IConstraintDescription.IOneBodyConstraintDescription<TDescription> {
        void CopyManifoldWideProperties(Vector3 normal, PairMaterialProperties material);

        int ContactCount();

        ConstraintContactData GetContact(int index);
    }

    public interface IConvexTwoBodyContactConstraintDescription<TDescription extends IConvexTwoBodyContactConstraintDescription<TDescription>>
            extends IConstraintDescription.ITwoBodyConstraintDescription<TDescription> {
        void CopyManifoldWideProperties(Vector3 offsetB, Vector3 normal, PairMaterialProperties material);

        int ContactCount();

        ConstraintContactData GetContact(int index);
    }

    public interface INonconvexOneBodyContactConstraintDescription<TDescription extends INonconvexOneBodyContactConstraintDescription<TDescription>>
            extends IConstraintDescription.IOneBodyConstraintDescription<TDescription> {
        void CopyManifoldWideProperties(PairMaterialProperties material);

        int ContactCount();

        NonconvexOneBodyManifoldConstraintProperties GetCommonProperties();

        NonconvexConstraintContactData GetContact(int index);
    }

    public interface INonconvexTwoBodyContactConstraintDescription<TDescription extends INonconvexTwoBodyContactConstraintDescription<TDescription>>
            extends IConstraintDescription.ITwoBodyConstraintDescription<TDescription> {
        void CopyManifoldWideProperties(Vector3 offsetB, PairMaterialProperties material);

        int ContactCount();

        NonconvexTwoBodyManifoldConstraintProperties GetCommonProperties();

        NonconvexConstraintContactData GetContact(int index);
    }

    public static final class ConstraintContactData {
        public Vector3 OffsetA = Vector3.Zero();
        public float PenetrationDepth;

        public ConstraintContactData() {
        }

        public ConstraintContactData(Vector3 offsetA, float penetrationDepth) {
            this.OffsetA = offsetA.copy();
            this.PenetrationDepth = penetrationDepth;
        }
    }

    public static final class NonconvexConstraintContactData {
        public Vector3 OffsetA = Vector3.Zero();
        public Vector3 Normal = Vector3.Zero();
        public float PenetrationDepth;

        public NonconvexConstraintContactData() {
        }

        public NonconvexConstraintContactData(Vector3 offsetA, Vector3 normal, float penetrationDepth) {
            this.OffsetA = offsetA.copy();
            this.Normal = normal.copy();
            this.PenetrationDepth = penetrationDepth;
        }
    }

    public static final class NonconvexTwoBodyManifoldConstraintProperties {
        public Vector3 OffsetB = Vector3.Zero();
        public float FrictionCoefficient;
        public SpringSettings SpringSettings = new SpringSettings();
        public float MaximumRecoveryVelocity;
    }

    public static final class NonconvexOneBodyManifoldConstraintProperties {
        public float FrictionCoefficient;
        public SpringSettings SpringSettings = new SpringSettings();
        public float MaximumRecoveryVelocity;
    }
}
