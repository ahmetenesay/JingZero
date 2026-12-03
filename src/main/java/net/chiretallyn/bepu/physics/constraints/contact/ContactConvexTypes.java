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
import jdk.incubator.vector.VectorMask;
import net.chiretallyn.bepu.physics.BodyInertia;
import net.chiretallyn.bepu.physics.BodyVelocityWide;
import net.chiretallyn.bepu.physics.Helpers;
import net.chiretallyn.bepu.physics.collisiondetection.PairMaterialProperties;
import net.chiretallyn.bepu.physics.constraints.*;
import net.chiretallyn.bepu.utilities.*;

import java.lang.foreign.MemorySegment;

/**
 * Convex 1-4 contact one-body and two-body constraint descriptions, functions, and type processors.
 * <p>Source: {@code BepuPhysics/Constraints/Contact/ContactConvexTypes.cs}</p>
 */
public final class ContactConvexTypes {
    private ContactConvexTypes() {
    }

    /**
     * Computes friction center weighted across active (depth >= 0) contacts, falling back to uniform average if all speculative.
     */
    public static final class FrictionHelpers {
        private FrictionHelpers() {
        }

        public static void ComputeFrictionCenter(Vector3Wide[] offsets, FloatVector[] depths, int count, Vector3Wide center) {
            if (count == 1) {
                center.X = offsets[0].X;
                center.Y = offsets[0].Y;
                center.Z = offsets[0].Z;
                return;
            }
            FloatVector[] weights = new FloatVector[count];
            FloatVector weightSum = BepuSimd.ZERO_F;
            for (int i = 0; i < count; ++i) {
                weights[i] = BepuSimd.ONE_F.blend(BepuSimd.ZERO_F, depths[i].lt(BepuSimd.ZERO_F));
                weightSum = weightSum.add(weights[i]);
            }
            VectorMask<Float> useFallback = weightSum.eq(BepuSimd.ZERO_F);
            FloatVector countWide = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, (float) count);
            weightSum = weightSum.blend(countWide, useFallback);
            FloatVector invWeightSum = BepuSimd.ONE_F.div(weightSum);
            FloatVector cx = BepuSimd.ZERO_F, cy = BepuSimd.ZERO_F, cz = BepuSimd.ZERO_F;
            for (int i = 0; i < count; ++i) {
                FloatVector w = weights[i].mul(invWeightSum).blend(invWeightSum, useFallback);
                cx = cx.add(offsets[i].X.mul(w));
                cy = cy.add(offsets[i].Y.mul(w));
                cz = cz.add(offsets[i].Z.mul(w));
            }
            center.X = cx;
            center.Y = cy;
            center.Z = cz;
        }
    }

    // ---- Shared parameterized OneBody and TwoBody convex contact kernels ----

    public static final class ConvexOneBodyContactFunctions implements OneBodyTypeProcessor.IOneBodyConstraintFunctions {
        private final int contactCount;
        private final int normalOffset;
        private final int materialOffset;

        public ConvexOneBodyContactFunctions(int contactCount) {
            this.contactCount = contactCount;
            this.normalOffset = ContactConvexCommon.normalVectorOffset(contactCount);
            this.materialOffset = ContactConvexCommon.materialVectorOffset(contactCount);
        }

        @Override
        public boolean RequiresIncrementalSubstepUpdates() {
            return true;
        }

        @Override
        public void IncrementallyUpdateForSubstep(FloatVector dt, BodyVelocityWide velocityA, MemorySegment prestepMem, long prestepBase) {
            Vector3Wide normal = TypeBatch.readVector3Wide(prestepMem, prestepBase, normalOffset);
            for (int i = 0; i < contactCount; ++i) {
                Vector3Wide offsetA = TypeBatch.readVector3Wide(prestepMem, prestepBase, i * 4);
                FloatVector depth = TypeBatch.readFloatVector(prestepMem, prestepBase, i * 4 + 3);
                FloatVector updated = PenetrationLimitOneBody.UpdatePenetrationDepth(dt, offsetA, normal, velocityA, depth);
                TypeBatch.writeFloatVector(prestepMem, prestepBase, i * 4 + 3, updated);
            }
        }

        @Override
        public void WarmStart(Vector3Wide positionA, QuaternionWide orientationA, BodyInertia.BodyInertiaWide inertiaA,
                              MemorySegment prestepMem, long prestepBase, MemorySegment impulseMem, long impulseBase,
                              BodyVelocityWide wsvA) {
            Vector3Wide normal = TypeBatch.readVector3Wide(prestepMem, prestepBase, normalOffset);
            Vector3Wide x = new Vector3Wide(), z = new Vector3Wide();
            Helpers.BuildOrthonormalBasis(normal, x, z);

            Vector3Wide[] offsets = new Vector3Wide[contactCount];
            FloatVector[] depths = new FloatVector[contactCount];
            for (int i = 0; i < contactCount; ++i) {
                offsets[i] = TypeBatch.readVector3Wide(prestepMem, prestepBase, i * 4);
                depths[i] = TypeBatch.readFloatVector(prestepMem, prestepBase, i * 4 + 3);
            }
            Vector3Wide frictionCenter = new Vector3Wide();
            FrictionHelpers.ComputeFrictionCenter(offsets, depths, contactCount, frictionCenter);

            Vector2Wide tangentImp = TypeBatch.readVector2Wide(impulseMem, impulseBase, 0);
            TangentFrictionOneBody.WarmStart(x, z, frictionCenter, inertiaA, tangentImp, wsvA);
            for (int i = 0; i < contactCount; ++i) {
                FloatVector penImp = TypeBatch.readFloatVector(impulseMem, impulseBase, 2 + i);
                PenetrationLimitOneBody.WarmStart(inertiaA, normal, offsets[i], penImp, wsvA);
            }
            FloatVector twistImp = TypeBatch.readFloatVector(impulseMem, impulseBase, 2 + contactCount);
            TwistFrictionOneBody.WarmStart(normal, inertiaA, twistImp, wsvA);
        }

        @Override
        public void Solve(Vector3Wide positionA, QuaternionWide orientationA, BodyInertia.BodyInertiaWide inertiaA,
                          float dt, float inverseDt,
                          MemorySegment prestepMem, long prestepBase, MemorySegment impulseMem, long impulseBase,
                          BodyVelocityWide wsvA) {
            Vector3Wide normal = TypeBatch.readVector3Wide(prestepMem, prestepBase, normalOffset);
            FloatVector friction = TypeBatch.readFloatVector(prestepMem, prestepBase, materialOffset);
            SpringSettings.SpringSettingsWide spring = TypeBatch.readSpringWide(prestepMem, prestepBase, materialOffset + 1);
            FloatVector maxRecov = TypeBatch.readFloatVector(prestepMem, prestepBase, materialOffset + 3);

            SpringSettings.SpringSettingsWide.SpringinessResult sr = new SpringSettings.SpringSettingsWide.SpringinessResult();
            SpringSettings.SpringSettingsWide.ComputeSpringiness(spring, dt, sr);
            FloatVector invDtWide = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, inverseDt);

            Vector3Wide[] offsets = new Vector3Wide[contactCount];
            FloatVector[] depths = new FloatVector[contactCount];
            FloatVector[] pens = new FloatVector[contactCount];
            FloatVector penSum = BepuSimd.ZERO_F;
            for (int i = 0; i < contactCount; ++i) {
                offsets[i] = TypeBatch.readVector3Wide(prestepMem, prestepBase, i * 4);
                depths[i] = TypeBatch.readFloatVector(prestepMem, prestepBase, i * 4 + 3);
                FloatVector penAcc = TypeBatch.readFloatVector(impulseMem, impulseBase, 2 + i);
                penAcc = PenetrationLimitOneBody.Solve(inertiaA, normal, offsets[i], depths[i],
                        sr.PositionErrorToVelocity, sr.EffectiveMassCFMScale, maxRecov, invDtWide, sr.SoftnessImpulseScale,
                        penAcc, wsvA);
                TypeBatch.writeFloatVector(impulseMem, impulseBase, 2 + i, penAcc);
                pens[i] = penAcc;
                penSum = penSum.add(penAcc);
            }

            Vector3Wide x = new Vector3Wide(), z = new Vector3Wide();
            Helpers.BuildOrthonormalBasis(normal, x, z);
            Vector3Wide frictionCenter = new Vector3Wide();
            FrictionHelpers.ComputeFrictionCenter(offsets, depths, contactCount, frictionCenter);

            FloatVector maxTanImp = friction.mul(penSum);
            Vector2Wide tanAcc = TypeBatch.readVector2Wide(impulseMem, impulseBase, 0);
            TangentFrictionOneBody.Solve(x, z, frictionCenter, inertiaA, maxTanImp, tanAcc, wsvA);
            TypeBatch.writeVector2Wide(impulseMem, impulseBase, 0, tanAcc);

            FloatVector maxTwistImp;
            if (contactCount == 1) {
                maxTwistImp = friction.mul(pens[0]).mul(BepuSimd.ZERO_F.max(depths[0]));
            } else {
                FloatVector twistSum = BepuSimd.ZERO_F;
                for (int i = 0; i < contactCount; ++i) {
                    twistSum = twistSum.add(pens[i].mul(Vector3Wide.Distance(frictionCenter, offsets[i])));
                }
                maxTwistImp = friction.mul(twistSum);
            }
            FloatVector twistAcc = TypeBatch.readFloatVector(impulseMem, impulseBase, 2 + contactCount);
            twistAcc = TwistFrictionOneBody.Solve(normal, inertiaA, maxTwistImp, twistAcc, wsvA);
            TypeBatch.writeFloatVector(impulseMem, impulseBase, 2 + contactCount, twistAcc);
        }
    }

    public static final class ConvexTwoBodyContactFunctions implements TwoBodyTypeProcessor.ITwoBodyConstraintFunctions {
        private final int contactCount;
        private final int normalOffset;
        private final int materialOffset;
        private final int offsetBOffset;

        public ConvexTwoBodyContactFunctions(int contactCount) {
            this.contactCount = contactCount;
            this.normalOffset = ContactConvexCommon.normalVectorOffset(contactCount);
            this.materialOffset = ContactConvexCommon.materialVectorOffset(contactCount);
            this.offsetBOffset = ContactConvexCommon.offsetBVectorOffset(contactCount);
        }

        @Override
        public boolean RequiresIncrementalSubstepUpdates() {
            return true;
        }

        @Override
        public void IncrementallyUpdateForSubstep(FloatVector dt, BodyVelocityWide velocityA, BodyVelocityWide velocityB,
                                                  MemorySegment prestepMem, long prestepBase) {
            Vector3Wide normal = TypeBatch.readVector3Wide(prestepMem, prestepBase, normalOffset);
            Vector3Wide offsetB = TypeBatch.readVector3Wide(prestepMem, prestepBase, offsetBOffset);
            for (int i = 0; i < contactCount; ++i) {
                Vector3Wide offsetA = TypeBatch.readVector3Wide(prestepMem, prestepBase, i * 4);
                FloatVector depth = TypeBatch.readFloatVector(prestepMem, prestepBase, i * 4 + 3);
                FloatVector updated = PenetrationLimit.UpdatePenetrationDepth(dt, offsetA, offsetB, normal, velocityA, velocityB, depth);
                TypeBatch.writeFloatVector(prestepMem, prestepBase, i * 4 + 3, updated);
            }
        }

        @Override
        public void WarmStart(Vector3Wide positionA, QuaternionWide orientationA, BodyInertia.BodyInertiaWide inertiaA,
                              Vector3Wide positionB, QuaternionWide orientationB, BodyInertia.BodyInertiaWide inertiaB,
                              MemorySegment prestepMem, long prestepBase, MemorySegment impulseMem, long impulseBase,
                              BodyVelocityWide wsvA, BodyVelocityWide wsvB) {
            Vector3Wide normal = TypeBatch.readVector3Wide(prestepMem, prestepBase, normalOffset);
            Vector3Wide offsetB = TypeBatch.readVector3Wide(prestepMem, prestepBase, offsetBOffset);
            Vector3Wide x = new Vector3Wide(), z = new Vector3Wide();
            Helpers.BuildOrthonormalBasis(normal, x, z);

            Vector3Wide[] offsets = new Vector3Wide[contactCount];
            FloatVector[] depths = new FloatVector[contactCount];
            for (int i = 0; i < contactCount; ++i) {
                offsets[i] = TypeBatch.readVector3Wide(prestepMem, prestepBase, i * 4);
                depths[i] = TypeBatch.readFloatVector(prestepMem, prestepBase, i * 4 + 3);
            }
            Vector3Wide centerA = new Vector3Wide(), centerB = new Vector3Wide();
            FrictionHelpers.ComputeFrictionCenter(offsets, depths, contactCount, centerA);
            Vector3Wide.Subtract(centerA, offsetB, centerB);

            Vector2Wide tangentImp = TypeBatch.readVector2Wide(impulseMem, impulseBase, 0);
            TangentFriction.WarmStart(x, z, centerA, centerB, inertiaA, inertiaB, tangentImp, wsvA, wsvB);
            Vector3Wide contactOffsetB = new Vector3Wide();
            for (int i = 0; i < contactCount; ++i) {
                Vector3Wide.Subtract(offsets[i], offsetB, contactOffsetB);
                FloatVector penImp = TypeBatch.readFloatVector(impulseMem, impulseBase, 2 + i);
                PenetrationLimit.WarmStart(inertiaA, inertiaB, normal, offsets[i], contactOffsetB, penImp, wsvA, wsvB);
            }
            FloatVector twistImp = TypeBatch.readFloatVector(impulseMem, impulseBase, 2 + contactCount);
            TwistFriction.WarmStart(normal, inertiaA, inertiaB, twistImp, wsvA, wsvB);
        }

        @Override
        public void Solve(Vector3Wide positionA, QuaternionWide orientationA, BodyInertia.BodyInertiaWide inertiaA,
                          Vector3Wide positionB, QuaternionWide orientationB, BodyInertia.BodyInertiaWide inertiaB,
                          float dt, float inverseDt,
                          MemorySegment prestepMem, long prestepBase, MemorySegment impulseMem, long impulseBase,
                          BodyVelocityWide wsvA, BodyVelocityWide wsvB) {
            Vector3Wide normal = TypeBatch.readVector3Wide(prestepMem, prestepBase, normalOffset);
            FloatVector friction = TypeBatch.readFloatVector(prestepMem, prestepBase, materialOffset);
            SpringSettings.SpringSettingsWide spring = TypeBatch.readSpringWide(prestepMem, prestepBase, materialOffset + 1);
            FloatVector maxRecov = TypeBatch.readFloatVector(prestepMem, prestepBase, materialOffset + 3);
            Vector3Wide offsetB = TypeBatch.readVector3Wide(prestepMem, prestepBase, offsetBOffset);

            SpringSettings.SpringSettingsWide.SpringinessResult sr = new SpringSettings.SpringSettingsWide.SpringinessResult();
            SpringSettings.SpringSettingsWide.ComputeSpringiness(spring, dt, sr);
            FloatVector invDtWide = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, inverseDt);

            Vector3Wide[] offsets = new Vector3Wide[contactCount];
            FloatVector[] depths = new FloatVector[contactCount];
            FloatVector[] pens = new FloatVector[contactCount];
            Vector3Wide contactOffsetB = new Vector3Wide();
            FloatVector penSum = BepuSimd.ZERO_F;
            for (int i = 0; i < contactCount; ++i) {
                offsets[i] = TypeBatch.readVector3Wide(prestepMem, prestepBase, i * 4);
                depths[i] = TypeBatch.readFloatVector(prestepMem, prestepBase, i * 4 + 3);
                Vector3Wide.Subtract(offsets[i], offsetB, contactOffsetB);
                FloatVector penAcc = TypeBatch.readFloatVector(impulseMem, impulseBase, 2 + i);
                penAcc = PenetrationLimit.Solve(inertiaA, inertiaB, normal, offsets[i], contactOffsetB, depths[i],
                        sr.PositionErrorToVelocity, sr.EffectiveMassCFMScale, maxRecov, invDtWide, sr.SoftnessImpulseScale,
                        penAcc, wsvA, wsvB);
                TypeBatch.writeFloatVector(impulseMem, impulseBase, 2 + i, penAcc);
                pens[i] = penAcc;
                penSum = penSum.add(penAcc);
            }

            Vector3Wide x = new Vector3Wide(), z = new Vector3Wide();
            Helpers.BuildOrthonormalBasis(normal, x, z);
            Vector3Wide centerA = new Vector3Wide(), centerB = new Vector3Wide();
            FrictionHelpers.ComputeFrictionCenter(offsets, depths, contactCount, centerA);
            Vector3Wide.Subtract(centerA, offsetB, centerB);

            FloatVector maxTanImp = friction.mul(penSum);
            Vector2Wide tanAcc = TypeBatch.readVector2Wide(impulseMem, impulseBase, 0);
            TangentFriction.Solve(x, z, centerA, centerB, inertiaA, inertiaB, maxTanImp, tanAcc, wsvA, wsvB);
            TypeBatch.writeVector2Wide(impulseMem, impulseBase, 0, tanAcc);

            FloatVector maxTwistImp;
            if (contactCount == 1) {
                maxTwistImp = friction.mul(pens[0]).mul(BepuSimd.ZERO_F.max(depths[0]));
            } else {
                FloatVector twistSum = BepuSimd.ZERO_F;
                for (int i = 0; i < contactCount; ++i) {
                    twistSum = twistSum.add(pens[i].mul(Vector3Wide.Distance(centerA, offsets[i])));
                }
                maxTwistImp = friction.mul(twistSum);
            }
            FloatVector twistAcc = TypeBatch.readFloatVector(impulseMem, impulseBase, 2 + contactCount);
            twistAcc = TwistFriction.Solve(normal, inertiaA, inertiaB, maxTwistImp, twistAcc, wsvA, wsvB);
            TypeBatch.writeFloatVector(impulseMem, impulseBase, 2 + contactCount, twistAcc);
        }
    }

    // ---- Shared base for convex contact descriptions ----

    public static abstract class BaseConvexOneBody<T extends BaseConvexOneBody<T>>
            implements IContactConstraintDescription.IConvexOneBodyContactConstraintDescription<T> {
        public final IContactConstraintDescription.ConstraintContactData[] Contacts;
        public Vector3 Normal = Vector3.Zero();
        public float FrictionCoefficient;
        public SpringSettings SpringSettings = new SpringSettings();
        public float MaximumRecoveryVelocity;

        protected BaseConvexOneBody(int count) {
            Contacts = new IContactConstraintDescription.ConstraintContactData[count];
            for (int i = 0; i < count; ++i) {
                Contacts[i] = new IContactConstraintDescription.ConstraintContactData();
            }
        }

        @Override
        public int ContactCount() {
            return Contacts.length;
        }

        @Override
        public IContactConstraintDescription.ConstraintContactData GetContact(int index) {
            return Contacts[index];
        }

        @Override
        public void CopyManifoldWideProperties(Vector3 normal, PairMaterialProperties material) {
            this.Normal = normal.copy();
            this.FrictionCoefficient = material.FrictionCoefficient;
            this.SpringSettings = material.SpringSettings.copy();
            this.MaximumRecoveryVelocity = material.MaximumRecoveryVelocity;
        }

        @Override
        public void ApplyDescription(TypeBatch batch, int bundleIndex, int innerIndex) {
            int n = Contacts.length;
            long base = TypeBatch.bundleOffset(bundleIndex, ContactConvexCommon.prestepVectors(n, false));
            MemorySegment mem = batch.PrestepData.Memory;
            for (int i = 0; i < n; ++i) {
                TypeBatch.writeLaneVector3(mem, base, i * 4, innerIndex, Contacts[i].OffsetA);
                TypeBatch.writeLaneFloat(mem, base, i * 4 + 3, innerIndex, Contacts[i].PenetrationDepth);
            }
            int normOff = ContactConvexCommon.normalVectorOffset(n);
            int matOff = ContactConvexCommon.materialVectorOffset(n);
            TypeBatch.writeLaneVector3(mem, base, normOff, innerIndex, Normal);
            TypeBatch.writeLaneFloat(mem, base, matOff, innerIndex, FrictionCoefficient);
            TypeBatch.writeLaneSpring(mem, base, matOff + 1, innerIndex, SpringSettings);
            TypeBatch.writeLaneFloat(mem, base, matOff + 3, innerIndex, MaximumRecoveryVelocity);
        }

        protected void populateFromBatch(TypeBatch batch, int bundleIndex, int innerIndex) {
            int n = Contacts.length;
            long base = TypeBatch.bundleOffset(bundleIndex, ContactConvexCommon.prestepVectors(n, false));
            MemorySegment mem = batch.PrestepData.Memory;
            for (int i = 0; i < n; ++i) {
                Contacts[i].OffsetA = TypeBatch.readLaneVector3(mem, base, i * 4, innerIndex);
                Contacts[i].PenetrationDepth = TypeBatch.readLaneFloat(mem, base, i * 4 + 3, innerIndex);
            }
            int normOff = ContactConvexCommon.normalVectorOffset(n);
            int matOff = ContactConvexCommon.materialVectorOffset(n);
            Normal = TypeBatch.readLaneVector3(mem, base, normOff, innerIndex);
            FrictionCoefficient = TypeBatch.readLaneFloat(mem, base, matOff, innerIndex);
            SpringSettings = TypeBatch.readLaneSpring(mem, base, matOff + 1, innerIndex);
            MaximumRecoveryVelocity = TypeBatch.readLaneFloat(mem, base, matOff + 3, innerIndex);
        }
    }

    public static abstract class BaseConvexTwoBody<T extends BaseConvexTwoBody<T>>
            implements IContactConstraintDescription.IConvexTwoBodyContactConstraintDescription<T> {
        public final IContactConstraintDescription.ConstraintContactData[] Contacts;
        public Vector3 OffsetB = Vector3.Zero();
        public Vector3 Normal = Vector3.Zero();
        public float FrictionCoefficient;
        public SpringSettings SpringSettings = new SpringSettings();
        public float MaximumRecoveryVelocity;

        protected BaseConvexTwoBody(int count) {
            Contacts = new IContactConstraintDescription.ConstraintContactData[count];
            for (int i = 0; i < count; ++i) {
                Contacts[i] = new IContactConstraintDescription.ConstraintContactData();
            }
        }

        @Override
        public int ContactCount() {
            return Contacts.length;
        }

        @Override
        public IContactConstraintDescription.ConstraintContactData GetContact(int index) {
            return Contacts[index];
        }

        @Override
        public void CopyManifoldWideProperties(Vector3 offsetB, Vector3 normal, PairMaterialProperties material) {
            this.OffsetB = offsetB.copy();
            this.Normal = normal.copy();
            this.FrictionCoefficient = material.FrictionCoefficient;
            this.SpringSettings = material.SpringSettings.copy();
            this.MaximumRecoveryVelocity = material.MaximumRecoveryVelocity;
        }

        @Override
        public void ApplyDescription(TypeBatch batch, int bundleIndex, int innerIndex) {
            int n = Contacts.length;
            long base = TypeBatch.bundleOffset(bundleIndex, ContactConvexCommon.prestepVectors(n, true));
            MemorySegment mem = batch.PrestepData.Memory;
            for (int i = 0; i < n; ++i) {
                TypeBatch.writeLaneVector3(mem, base, i * 4, innerIndex, Contacts[i].OffsetA);
                TypeBatch.writeLaneFloat(mem, base, i * 4 + 3, innerIndex, Contacts[i].PenetrationDepth);
            }
            int normOff = ContactConvexCommon.normalVectorOffset(n);
            int matOff = ContactConvexCommon.materialVectorOffset(n);
            int offBOff = ContactConvexCommon.offsetBVectorOffset(n);
            TypeBatch.writeLaneVector3(mem, base, normOff, innerIndex, Normal);
            TypeBatch.writeLaneFloat(mem, base, matOff, innerIndex, FrictionCoefficient);
            TypeBatch.writeLaneSpring(mem, base, matOff + 1, innerIndex, SpringSettings);
            TypeBatch.writeLaneFloat(mem, base, matOff + 3, innerIndex, MaximumRecoveryVelocity);
            TypeBatch.writeLaneVector3(mem, base, offBOff, innerIndex, OffsetB);
        }

        protected void populateFromBatch(TypeBatch batch, int bundleIndex, int innerIndex) {
            int n = Contacts.length;
            long base = TypeBatch.bundleOffset(bundleIndex, ContactConvexCommon.prestepVectors(n, true));
            MemorySegment mem = batch.PrestepData.Memory;
            for (int i = 0; i < n; ++i) {
                Contacts[i].OffsetA = TypeBatch.readLaneVector3(mem, base, i * 4, innerIndex);
                Contacts[i].PenetrationDepth = TypeBatch.readLaneFloat(mem, base, i * 4 + 3, innerIndex);
            }
            int normOff = ContactConvexCommon.normalVectorOffset(n);
            int matOff = ContactConvexCommon.materialVectorOffset(n);
            int offBOff = ContactConvexCommon.offsetBVectorOffset(n);
            Normal = TypeBatch.readLaneVector3(mem, base, normOff, innerIndex);
            FrictionCoefficient = TypeBatch.readLaneFloat(mem, base, matOff, innerIndex);
            SpringSettings = TypeBatch.readLaneSpring(mem, base, matOff + 1, innerIndex);
            MaximumRecoveryVelocity = TypeBatch.readLaneFloat(mem, base, matOff + 3, innerIndex);
            OffsetB = TypeBatch.readLaneVector3(mem, base, offBOff, innerIndex);
        }
    }

    // ---- One-Body Contact TypeProcessors (BatchTypeId 0..3) ----

    public static final class Contact1OneBodyTypeProcessor extends OneBodyTypeProcessor {
        public static final int BatchTypeId = 0;

        public Contact1OneBodyTypeProcessor() {
            super(new ConvexOneBodyContactFunctions(1), ContactConvexCommon.prestepVectors(1, false), ContactConvexCommon.impulseVectors(1),
                    IBodyAccessFilter.AccessOnlyVelocity.INSTANCE, IBodyAccessFilter.AccessOnlyVelocity.INSTANCE);
        }
    }

    public static final class Contact2OneBodyTypeProcessor extends OneBodyTypeProcessor {
        public static final int BatchTypeId = 1;

        public Contact2OneBodyTypeProcessor() {
            super(new ConvexOneBodyContactFunctions(2), ContactConvexCommon.prestepVectors(2, false), ContactConvexCommon.impulseVectors(2),
                    IBodyAccessFilter.AccessOnlyVelocity.INSTANCE, IBodyAccessFilter.AccessOnlyVelocity.INSTANCE);
        }
    }

    public static final class Contact3OneBodyTypeProcessor extends OneBodyTypeProcessor {
        public static final int BatchTypeId = 2;

        public Contact3OneBodyTypeProcessor() {
            super(new ConvexOneBodyContactFunctions(3), ContactConvexCommon.prestepVectors(3, false), ContactConvexCommon.impulseVectors(3),
                    IBodyAccessFilter.AccessOnlyVelocity.INSTANCE, IBodyAccessFilter.AccessOnlyVelocity.INSTANCE);
        }
    }

    public static final class Contact4OneBodyTypeProcessor extends OneBodyTypeProcessor {
        public static final int BatchTypeId = 3;

        public Contact4OneBodyTypeProcessor() {
            super(new ConvexOneBodyContactFunctions(4), ContactConvexCommon.prestepVectors(4, false), ContactConvexCommon.impulseVectors(4),
                    IBodyAccessFilter.AccessOnlyVelocity.INSTANCE, IBodyAccessFilter.AccessOnlyVelocity.INSTANCE);
        }
    }

    // ---- Two-Body Contact TypeProcessors (BatchTypeId 4..7) ----

    public static final class Contact1TypeProcessor extends TwoBodyTypeProcessor {
        public static final int BatchTypeId = 4;

        public Contact1TypeProcessor() {
            super(new ConvexTwoBodyContactFunctions(1), ContactConvexCommon.prestepVectors(1, true), ContactConvexCommon.impulseVectors(1),
                    IBodyAccessFilter.AccessOnlyVelocity.INSTANCE, IBodyAccessFilter.AccessOnlyVelocity.INSTANCE,
                    IBodyAccessFilter.AccessOnlyVelocity.INSTANCE, IBodyAccessFilter.AccessOnlyVelocity.INSTANCE);
        }
    }

    public static final class Contact2TypeProcessor extends TwoBodyTypeProcessor {
        public static final int BatchTypeId = 5;

        public Contact2TypeProcessor() {
            super(new ConvexTwoBodyContactFunctions(2), ContactConvexCommon.prestepVectors(2, true), ContactConvexCommon.impulseVectors(2),
                    IBodyAccessFilter.AccessOnlyVelocity.INSTANCE, IBodyAccessFilter.AccessOnlyVelocity.INSTANCE,
                    IBodyAccessFilter.AccessOnlyVelocity.INSTANCE, IBodyAccessFilter.AccessOnlyVelocity.INSTANCE);
        }
    }

    public static final class Contact3TypeProcessor extends TwoBodyTypeProcessor {
        public static final int BatchTypeId = 6;

        public Contact3TypeProcessor() {
            super(new ConvexTwoBodyContactFunctions(3), ContactConvexCommon.prestepVectors(3, true), ContactConvexCommon.impulseVectors(3),
                    IBodyAccessFilter.AccessOnlyVelocity.INSTANCE, IBodyAccessFilter.AccessOnlyVelocity.INSTANCE,
                    IBodyAccessFilter.AccessOnlyVelocity.INSTANCE, IBodyAccessFilter.AccessOnlyVelocity.INSTANCE);
        }
    }

    public static final class Contact4TypeProcessor extends TwoBodyTypeProcessor {
        public static final int BatchTypeId = 7;

        public Contact4TypeProcessor() {
            super(new ConvexTwoBodyContactFunctions(4), ContactConvexCommon.prestepVectors(4, true), ContactConvexCommon.impulseVectors(4),
                    IBodyAccessFilter.AccessOnlyVelocity.INSTANCE, IBodyAccessFilter.AccessOnlyVelocity.INSTANCE,
                    IBodyAccessFilter.AccessOnlyVelocity.INSTANCE, IBodyAccessFilter.AccessOnlyVelocity.INSTANCE);
        }
    }

    // ---- Concrete 1:1 Named Descriptions ----

    public static final class Contact1OneBody extends BaseConvexOneBody<Contact1OneBody> {
        public static final int BatchTypeId = Contact1OneBodyTypeProcessor.BatchTypeId;

        public Contact1OneBody() {
            super(1);
        }

        @Override
        public int ConstraintTypeId() {
            return BatchTypeId;
        }

        @Override
        public Class<? extends TypeProcessor> TypeProcessorType() {
            return Contact1OneBodyTypeProcessor.class;
        }

        @Override
        public TypeProcessor CreateTypeProcessor() {
            return new Contact1OneBodyTypeProcessor();
        }

        @Override
        public Contact1OneBody BuildDescription(TypeBatch batch, int b, int i) {
            Contact1OneBody d = new Contact1OneBody();
            d.populateFromBatch(batch, b, i);
            return d;
        }
    }

    public static final class Contact2OneBody extends BaseConvexOneBody<Contact2OneBody> {
        public static final int BatchTypeId = Contact2OneBodyTypeProcessor.BatchTypeId;

        public Contact2OneBody() {
            super(2);
        }

        @Override
        public int ConstraintTypeId() {
            return BatchTypeId;
        }

        @Override
        public Class<? extends TypeProcessor> TypeProcessorType() {
            return Contact2OneBodyTypeProcessor.class;
        }

        @Override
        public TypeProcessor CreateTypeProcessor() {
            return new Contact2OneBodyTypeProcessor();
        }

        @Override
        public Contact2OneBody BuildDescription(TypeBatch batch, int b, int i) {
            Contact2OneBody d = new Contact2OneBody();
            d.populateFromBatch(batch, b, i);
            return d;
        }
    }

    public static final class Contact3OneBody extends BaseConvexOneBody<Contact3OneBody> {
        public static final int BatchTypeId = Contact3OneBodyTypeProcessor.BatchTypeId;

        public Contact3OneBody() {
            super(3);
        }

        @Override
        public int ConstraintTypeId() {
            return BatchTypeId;
        }

        @Override
        public Class<? extends TypeProcessor> TypeProcessorType() {
            return Contact3OneBodyTypeProcessor.class;
        }

        @Override
        public TypeProcessor CreateTypeProcessor() {
            return new Contact3OneBodyTypeProcessor();
        }

        @Override
        public Contact3OneBody BuildDescription(TypeBatch batch, int b, int i) {
            Contact3OneBody d = new Contact3OneBody();
            d.populateFromBatch(batch, b, i);
            return d;
        }
    }

    public static final class Contact4OneBody extends BaseConvexOneBody<Contact4OneBody> {
        public static final int BatchTypeId = Contact4OneBodyTypeProcessor.BatchTypeId;

        public Contact4OneBody() {
            super(4);
        }

        @Override
        public int ConstraintTypeId() {
            return BatchTypeId;
        }

        @Override
        public Class<? extends TypeProcessor> TypeProcessorType() {
            return Contact4OneBodyTypeProcessor.class;
        }

        @Override
        public TypeProcessor CreateTypeProcessor() {
            return new Contact4OneBodyTypeProcessor();
        }

        @Override
        public Contact4OneBody BuildDescription(TypeBatch batch, int b, int i) {
            Contact4OneBody d = new Contact4OneBody();
            d.populateFromBatch(batch, b, i);
            return d;
        }
    }

    public static final class Contact1 extends BaseConvexTwoBody<Contact1> {
        public static final int BatchTypeId = Contact1TypeProcessor.BatchTypeId;

        public Contact1() {
            super(1);
        }

        @Override
        public int ConstraintTypeId() {
            return BatchTypeId;
        }

        @Override
        public Class<? extends TypeProcessor> TypeProcessorType() {
            return Contact1TypeProcessor.class;
        }

        @Override
        public TypeProcessor CreateTypeProcessor() {
            return new Contact1TypeProcessor();
        }

        @Override
        public Contact1 BuildDescription(TypeBatch batch, int b, int i) {
            Contact1 d = new Contact1();
            d.populateFromBatch(batch, b, i);
            return d;
        }
    }

    public static final class Contact2 extends BaseConvexTwoBody<Contact2> {
        public static final int BatchTypeId = Contact2TypeProcessor.BatchTypeId;

        public Contact2() {
            super(2);
        }

        @Override
        public int ConstraintTypeId() {
            return BatchTypeId;
        }

        @Override
        public Class<? extends TypeProcessor> TypeProcessorType() {
            return Contact2TypeProcessor.class;
        }

        @Override
        public TypeProcessor CreateTypeProcessor() {
            return new Contact2TypeProcessor();
        }

        @Override
        public Contact2 BuildDescription(TypeBatch batch, int b, int i) {
            Contact2 d = new Contact2();
            d.populateFromBatch(batch, b, i);
            return d;
        }
    }

    public static final class Contact3 extends BaseConvexTwoBody<Contact3> {
        public static final int BatchTypeId = Contact3TypeProcessor.BatchTypeId;

        public Contact3() {
            super(3);
        }

        @Override
        public int ConstraintTypeId() {
            return BatchTypeId;
        }

        @Override
        public Class<? extends TypeProcessor> TypeProcessorType() {
            return Contact3TypeProcessor.class;
        }

        @Override
        public TypeProcessor CreateTypeProcessor() {
            return new Contact3TypeProcessor();
        }

        @Override
        public Contact3 BuildDescription(TypeBatch batch, int b, int i) {
            Contact3 d = new Contact3();
            d.populateFromBatch(batch, b, i);
            return d;
        }
    }

    public static final class Contact4 extends BaseConvexTwoBody<Contact4> {
        public static final int BatchTypeId = Contact4TypeProcessor.BatchTypeId;

        public Contact4() {
            super(4);
        }

        @Override
        public int ConstraintTypeId() {
            return BatchTypeId;
        }

        @Override
        public Class<? extends TypeProcessor> TypeProcessorType() {
            return Contact4TypeProcessor.class;
        }

        @Override
        public TypeProcessor CreateTypeProcessor() {
            return new Contact4TypeProcessor();
        }

        @Override
        public Contact4 BuildDescription(TypeBatch batch, int b, int i) {
            Contact4 d = new Contact4();
            d.populateFromBatch(batch, b, i);
            return d;
        }
    }
}
