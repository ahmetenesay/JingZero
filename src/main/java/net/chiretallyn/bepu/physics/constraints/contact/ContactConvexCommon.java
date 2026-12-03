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

import jdk.incubator.vector.FloatVector;
import net.chiretallyn.bepu.physics.constraints.SpringSettings;
import net.chiretallyn.bepu.utilities.BepuSimd;
import net.chiretallyn.bepu.utilities.Vector2Wide;
import net.chiretallyn.bepu.utilities.Vector3Wide;

/**
 * Shared wide structs and interfaces for convex contact constraints.
 * <p>Source: {@code BepuPhysics/Constraints/Contact/ContactConvexCommon.cs}</p>
 */
public final class ContactConvexCommon {
    private ContactConvexCommon() {
    }

    /**
     * Off-heap AOSOA vector layout helpers for convex contact constraints.
     * Prestep layout: [Contact0..ContactN-1 (each 4 vecs: OffsetA(3), Depth(1)), Normal(3), Material(4: Friction, Freq, TwiceDamp, MaxRecov), optional OffsetB(3)].
     * Impulse layout: [Tangent(2), Penetration0..N-1(N), Twist(1)].
     */
    public static int prestepVectors(int contactCount, boolean twoBody) {
        return contactCount * 4 + (twoBody ? 10 : 7);
    }

    public static int impulseVectors(int contactCount) {
        return contactCount + 3;
    }

    public static int normalVectorOffset(int contactCount) {
        return contactCount * 4;
    }

    public static int materialVectorOffset(int contactCount) {
        return contactCount * 4 + 3;
    }

    public static int offsetBVectorOffset(int contactCount) {
        return contactCount * 4 + 7;
    }

    public interface IContactPrestep {
        MaterialPropertiesWide GetMaterialProperties();

        int ContactCount();

        int BodyCount();
    }

    public interface IConvexContactPrestep extends IContactPrestep {
        Vector3Wide GetNormal();

        ConvexContactWide GetContact(int index);
    }

    public interface ITwoBodyConvexContactPrestep extends IConvexContactPrestep {
        Vector3Wide GetOffsetB();
    }

    public interface IContactAccumulatedImpulses {
        int ContactCount();
    }

    public interface IConvexContactAccumulatedImpulses extends IContactAccumulatedImpulses {
        Vector2Wide GetTangentFriction();

        FloatVector GetTwistFriction();

        FloatVector GetPenetrationImpulseForContact(int index);
    }

    public static final class ConvexContactWide {
        public Vector3Wide OffsetA = new Vector3Wide();
        public FloatVector Depth = BepuSimd.ZERO_F;
    }

    public static final class MaterialPropertiesWide {
        public FloatVector FrictionCoefficient = BepuSimd.ZERO_F;
        public SpringSettings.SpringSettingsWide SpringSettings = new SpringSettings.SpringSettingsWide();
        public FloatVector MaximumRecoveryVelocity = BepuSimd.ZERO_F;
    }
}
