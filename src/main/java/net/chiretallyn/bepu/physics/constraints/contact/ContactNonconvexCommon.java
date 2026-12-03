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
import net.chiretallyn.bepu.physics.BodyInertia;
import net.chiretallyn.bepu.physics.BodyVelocityWide;
import net.chiretallyn.bepu.physics.Helpers;
import net.chiretallyn.bepu.physics.constraints.OneBodyTypeProcessor;
import net.chiretallyn.bepu.physics.constraints.SpringSettings;
import net.chiretallyn.bepu.physics.constraints.TwoBodyTypeProcessor;
import net.chiretallyn.bepu.physics.constraints.TypeBatch;
import net.chiretallyn.bepu.utilities.*;

import java.lang.foreign.MemorySegment;

/**
 * Shared wide structs, interfaces, and solver kernels for nonconvex contact constraints.
 * <p>Source: {@code BepuPhysics/Constraints/Contact/ContactNonconvexCommon.cs}</p>
 */
public final class ContactNonconvexCommon {
    private ContactNonconvexCommon() {
    }

    /**
     * Off-heap AOSOA vector layout helpers for nonconvex contact constraints.
     * OneBody prestep: Material(4), Contact0..N-1 (each 7 vecs: Offset(3), Depth(1), Normal(3)).
     * TwoBody prestep: Material(4), OffsetB(3), Contact0..N-1 (each 7 vecs).
     * Impulses: Contact0..N-1 (each 3 vecs: Tangent(2), Penetration(1)).
     */
    public static int prestepVectors(int contactCount, boolean twoBody) {
        return (twoBody ? 7 : 4) + contactCount * 7;
    }

    public static int impulseVectors(int contactCount) {
        return contactCount * 3;
    }

    public static int contactsStartVectorOffset(boolean twoBody) {
        return twoBody ? 7 : 4;
    }

    public interface INonconvexContactPrestep extends ContactConvexCommon.IContactPrestep {
        NonconvexContactPrestepData GetContact(int index);
    }

    public interface ITwoBodyNonconvexContactPrestep extends INonconvexContactPrestep {
        Vector3Wide GetOffsetB();
    }

    public interface INonconvexContactAccumulatedImpulses extends ContactConvexCommon.IContactAccumulatedImpulses {
        NonconvexAccumulatedImpulses GetImpulsesForContact(int index);
    }

    public static final class NonconvexContactPrestepData {
        public Vector3Wide Offset = new Vector3Wide();
        public FloatVector Depth = BepuSimd.ZERO_F;
        public Vector3Wide Normal = new Vector3Wide();
    }

    public static final class NonconvexAccumulatedImpulses {
        public Vector2Wide Tangent = new Vector2Wide();
        public FloatVector Penetration = BepuSimd.ZERO_F;
    }

    public static final class ContactNonconvexOneBodyFunctions implements OneBodyTypeProcessor.IOneBodyConstraintFunctions {
        private final int contactCount;
        private final int contactsStart;

        public ContactNonconvexOneBodyFunctions(int contactCount) {
            this.contactCount = contactCount;
            this.contactsStart = contactsStartVectorOffset(false);
        }

        @Override
        public boolean RequiresIncrementalSubstepUpdates() {
            return true;
        }

        @Override
        public void IncrementallyUpdateForSubstep(FloatVector dt, BodyVelocityWide wsvA, MemorySegment prestepMem, long prestepBase) {
            for (int i = 0; i < contactCount; ++i) {
                int cBase = contactsStart + i * 7;
                Vector3Wide offset = TypeBatch.readVector3Wide(prestepMem, prestepBase, cBase);
                FloatVector depth = TypeBatch.readFloatVector(prestepMem, prestepBase, cBase + 3);
                Vector3Wide normal = TypeBatch.readVector3Wide(prestepMem, prestepBase, cBase + 4);
                FloatVector updated = PenetrationLimitOneBody.UpdatePenetrationDepth(dt, offset, normal, wsvA, depth);
                TypeBatch.writeFloatVector(prestepMem, prestepBase, cBase + 3, updated);
            }
        }

        @Override
        public void WarmStart(Vector3Wide positionA, QuaternionWide orientationA, BodyInertia.BodyInertiaWide inertiaA,
                              MemorySegment prestepMem, long prestepBase, MemorySegment impulseMem, long impulseBase,
                              BodyVelocityWide wsvA) {
            Vector3Wide x = new Vector3Wide(), z = new Vector3Wide();
            for (int i = 0; i < contactCount; ++i) {
                int cBase = contactsStart + i * 7;
                Vector3Wide offset = TypeBatch.readVector3Wide(prestepMem, prestepBase, cBase);
                Vector3Wide normal = TypeBatch.readVector3Wide(prestepMem, prestepBase, cBase + 4);
                Helpers.BuildOrthonormalBasis(normal, x, z);
                Vector2Wide tanImp = TypeBatch.readVector2Wide(impulseMem, impulseBase, i * 3);
                FloatVector penImp = TypeBatch.readFloatVector(impulseMem, impulseBase, i * 3 + 2);
                TangentFrictionOneBody.WarmStart(x, z, offset, inertiaA, tanImp, wsvA);
                PenetrationLimitOneBody.WarmStart(inertiaA, normal, offset, penImp, wsvA);
            }
        }

        @Override
        public void Solve(Vector3Wide positionA, QuaternionWide orientationA, BodyInertia.BodyInertiaWide inertiaA,
                          float dt, float inverseDt,
                          MemorySegment prestepMem, long prestepBase, MemorySegment impulseMem, long impulseBase,
                          BodyVelocityWide wsvA) {
            FloatVector friction = TypeBatch.readFloatVector(prestepMem, prestepBase, 0);
            SpringSettings.SpringSettingsWide spring = TypeBatch.readSpringWide(prestepMem, prestepBase, 1);
            FloatVector maxRecov = TypeBatch.readFloatVector(prestepMem, prestepBase, 3);
            SpringSettings.SpringSettingsWide.SpringinessResult sr = new SpringSettings.SpringSettingsWide.SpringinessResult();
            SpringSettings.SpringSettingsWide.ComputeSpringiness(spring, dt, sr);
            FloatVector invDtWide = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, inverseDt);
            Vector3Wide x = new Vector3Wide(), z = new Vector3Wide();

            for (int i = 0; i < contactCount; ++i) {
                int cBase = contactsStart + i * 7;
                Vector3Wide offset = TypeBatch.readVector3Wide(prestepMem, prestepBase, cBase);
                FloatVector depth = TypeBatch.readFloatVector(prestepMem, prestepBase, cBase + 3);
                Vector3Wide normal = TypeBatch.readVector3Wide(prestepMem, prestepBase, cBase + 4);

                FloatVector penAcc = TypeBatch.readFloatVector(impulseMem, impulseBase, i * 3 + 2);
                penAcc = PenetrationLimitOneBody.Solve(inertiaA, normal, offset, depth,
                        sr.PositionErrorToVelocity, sr.EffectiveMassCFMScale, maxRecov, invDtWide, sr.SoftnessImpulseScale,
                        penAcc, wsvA);
                TypeBatch.writeFloatVector(impulseMem, impulseBase, i * 3 + 2, penAcc);

                Helpers.BuildOrthonormalBasis(normal, x, z);
                FloatVector maxTanImp = friction.mul(penAcc);
                Vector2Wide tanAcc = TypeBatch.readVector2Wide(impulseMem, impulseBase, i * 3);
                TangentFrictionOneBody.Solve(x, z, offset, inertiaA, maxTanImp, tanAcc, wsvA);
                TypeBatch.writeVector2Wide(impulseMem, impulseBase, i * 3, tanAcc);
            }
        }
    }

    public static final class ContactNonconvexTwoBodyFunctions implements TwoBodyTypeProcessor.ITwoBodyConstraintFunctions {
        private final int contactCount;
        private final int contactsStart;

        public ContactNonconvexTwoBodyFunctions(int contactCount) {
            this.contactCount = contactCount;
            this.contactsStart = contactsStartVectorOffset(true);
        }

        @Override
        public boolean RequiresIncrementalSubstepUpdates() {
            return true;
        }

        @Override
        public void IncrementallyUpdateForSubstep(FloatVector dt, BodyVelocityWide wsvA, BodyVelocityWide wsvB,
                                                  MemorySegment prestepMem, long prestepBase) {
            Vector3Wide offsetB = TypeBatch.readVector3Wide(prestepMem, prestepBase, 4);
            for (int i = 0; i < contactCount; ++i) {
                int cBase = contactsStart + i * 7;
                Vector3Wide offset = TypeBatch.readVector3Wide(prestepMem, prestepBase, cBase);
                FloatVector depth = TypeBatch.readFloatVector(prestepMem, prestepBase, cBase + 3);
                Vector3Wide normal = TypeBatch.readVector3Wide(prestepMem, prestepBase, cBase + 4);
                FloatVector updated = PenetrationLimit.UpdatePenetrationDepth(dt, offset, offsetB, normal, wsvA, wsvB, depth);
                TypeBatch.writeFloatVector(prestepMem, prestepBase, cBase + 3, updated);
            }
        }

        @Override
        public void WarmStart(Vector3Wide positionA, QuaternionWide orientationA, BodyInertia.BodyInertiaWide inertiaA,
                              Vector3Wide positionB, QuaternionWide orientationB, BodyInertia.BodyInertiaWide inertiaB,
                              MemorySegment prestepMem, long prestepBase, MemorySegment impulseMem, long impulseBase,
                              BodyVelocityWide wsvA, BodyVelocityWide wsvB) {
            Vector3Wide offsetB = TypeBatch.readVector3Wide(prestepMem, prestepBase, 4);
            Vector3Wide x = new Vector3Wide(), z = new Vector3Wide(), contactOffsetB = new Vector3Wide();
            for (int i = 0; i < contactCount; ++i) {
                int cBase = contactsStart + i * 7;
                Vector3Wide offset = TypeBatch.readVector3Wide(prestepMem, prestepBase, cBase);
                Vector3Wide normal = TypeBatch.readVector3Wide(prestepMem, prestepBase, cBase + 4);
                Helpers.BuildOrthonormalBasis(normal, x, z);
                Vector3Wide.Subtract(offset, offsetB, contactOffsetB);
                Vector2Wide tanImp = TypeBatch.readVector2Wide(impulseMem, impulseBase, i * 3);
                FloatVector penImp = TypeBatch.readFloatVector(impulseMem, impulseBase, i * 3 + 2);
                TangentFriction.WarmStart(x, z, offset, contactOffsetB, inertiaA, inertiaB, tanImp, wsvA, wsvB);
                PenetrationLimit.WarmStart(inertiaA, inertiaB, normal, offset, contactOffsetB, penImp, wsvA, wsvB);
            }
        }

        @Override
        public void Solve(Vector3Wide positionA, QuaternionWide orientationA, BodyInertia.BodyInertiaWide inertiaA,
                          Vector3Wide positionB, QuaternionWide orientationB, BodyInertia.BodyInertiaWide inertiaB,
                          float dt, float inverseDt,
                          MemorySegment prestepMem, long prestepBase, MemorySegment impulseMem, long impulseBase,
                          BodyVelocityWide wsvA, BodyVelocityWide wsvB) {
            FloatVector friction = TypeBatch.readFloatVector(prestepMem, prestepBase, 0);
            SpringSettings.SpringSettingsWide spring = TypeBatch.readSpringWide(prestepMem, prestepBase, 1);
            FloatVector maxRecov = TypeBatch.readFloatVector(prestepMem, prestepBase, 3);
            Vector3Wide offsetB = TypeBatch.readVector3Wide(prestepMem, prestepBase, 4);

            SpringSettings.SpringSettingsWide.SpringinessResult sr = new SpringSettings.SpringSettingsWide.SpringinessResult();
            SpringSettings.SpringSettingsWide.ComputeSpringiness(spring, dt, sr);
            FloatVector invDtWide = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, inverseDt);
            Vector3Wide x = new Vector3Wide(), z = new Vector3Wide(), contactOffsetB = new Vector3Wide();

            for (int i = 0; i < contactCount; ++i) {
                int cBase = contactsStart + i * 7;
                Vector3Wide offset = TypeBatch.readVector3Wide(prestepMem, prestepBase, cBase);
                FloatVector depth = TypeBatch.readFloatVector(prestepMem, prestepBase, cBase + 3);
                Vector3Wide normal = TypeBatch.readVector3Wide(prestepMem, prestepBase, cBase + 4);
                Vector3Wide.Subtract(offset, offsetB, contactOffsetB);

                FloatVector penAcc = TypeBatch.readFloatVector(impulseMem, impulseBase, i * 3 + 2);
                penAcc = PenetrationLimit.Solve(inertiaA, inertiaB, normal, offset, contactOffsetB, depth,
                        sr.PositionErrorToVelocity, sr.EffectiveMassCFMScale, maxRecov, invDtWide, sr.SoftnessImpulseScale,
                        penAcc, wsvA, wsvB);
                TypeBatch.writeFloatVector(impulseMem, impulseBase, i * 3 + 2, penAcc);

                Helpers.BuildOrthonormalBasis(normal, x, z);
                FloatVector maxTanImp = friction.mul(penAcc);
                Vector2Wide tanAcc = TypeBatch.readVector2Wide(impulseMem, impulseBase, i * 3);
                TangentFriction.Solve(x, z, offset, contactOffsetB, inertiaA, inertiaB, maxTanImp, tanAcc, wsvA, wsvB);
                TypeBatch.writeVector2Wide(impulseMem, impulseBase, i * 3, tanAcc);
            }
        }
    }
}
