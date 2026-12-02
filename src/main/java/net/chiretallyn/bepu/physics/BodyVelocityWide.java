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
package net.chiretallyn.bepu.physics;

import jdk.incubator.vector.FloatVector;
import net.chiretallyn.bepu.utilities.BepuSimd;
import net.chiretallyn.bepu.utilities.Symmetric3x3Wide;
import net.chiretallyn.bepu.utilities.Vector3Wide;

/**
 * Wide SIMD bundle of {@link BodyVelocity} and {@link BodyInertia}.
 */
public final class BodyVelocityWide {
    public Vector3Wide Linear;
    public Vector3Wide Angular;

    public BodyVelocityWide() {
        this.Linear = new Vector3Wide();
        this.Angular = new Vector3Wide();
    }

    public static void WriteSlot(BodyVelocity v, int slot, BodyVelocityWide dst) {
        Vector3Wide.WriteSlot(v.Linear, slot, dst.Linear);
        Vector3Wide.WriteSlot(v.Angular, slot, dst.Angular);
    }

    public static void ReadSlot(BodyVelocityWide src, int slot, BodyVelocity dst) {
        Vector3Wide.ReadSlot(src.Linear, slot, dst.Linear);
        Vector3Wide.ReadSlot(src.Angular, slot, dst.Angular);
    }

    /**
     * Wide SIMD bundle of {@link BodyInertia}.
     */
    public static final class BodyInertiaWide {
        public Symmetric3x3Wide InverseInertiaTensor;
        public FloatVector InverseMass;

        public BodyInertiaWide() {
            this.InverseInertiaTensor = new Symmetric3x3Wide();
            this.InverseMass = BepuSimd.FLOAT_ZERO;
        }

        public static void WriteSlot(BodyInertia src, int slot, BodyInertiaWide dst) {
            Symmetric3x3Wide.WriteSlot(src.InverseInertiaTensor, slot, dst.InverseInertiaTensor);
            dst.InverseMass = dst.InverseMass.withLane(slot, src.InverseMass);
        }

        public static void ReadSlot(BodyInertiaWide src, int slot, BodyInertia dst) {
            Symmetric3x3Wide.ReadSlot(src.InverseInertiaTensor, slot, dst.InverseInertiaTensor);
            dst.InverseMass = src.InverseMass.lane(slot);
        }
    }
}
