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
import net.chiretallyn.bepu.physics.constraints.*;
import net.chiretallyn.bepu.utilities.Vector3;

import java.lang.foreign.MemorySegment;

/**
 * Nonconvex 2-4 contact one-body and two-body constraint descriptions and type processors.
 * <p>Source: {@code BepuPhysics/Constraints/Contact/ContactNonconvexTypes.cs}</p>
 */
public final class ContactNonconvexTypes {
    private ContactNonconvexTypes() {
    }

    public static abstract class BaseNonconvexOneBody<T extends BaseNonconvexOneBody<T>>
            implements IContactConstraintDescription.INonconvexOneBodyContactConstraintDescription<T> {
        public final IContactConstraintDescription.NonconvexOneBodyManifoldConstraintProperties Common =
                new IContactConstraintDescription.NonconvexOneBodyManifoldConstraintProperties();
        public final IContactConstraintDescription.NonconvexConstraintContactData[] Contacts;

        protected BaseNonconvexOneBody(int count) {
            Contacts = new IContactConstraintDescription.NonconvexConstraintContactData[count];
            for (int i = 0; i < count; ++i) {
                Contacts[i] = new IContactConstraintDescription.NonconvexConstraintContactData();
            }
        }

        @Override
        public int ContactCount() {
            return Contacts.length;
        }

        @Override
        public IContactConstraintDescription.NonconvexOneBodyManifoldConstraintProperties GetCommonProperties() {
            return Common;
        }

        @Override
        public IContactConstraintDescription.NonconvexConstraintContactData GetContact(int index) {
            return Contacts[index];
        }

        @Override
        public void CopyManifoldWideProperties(PairMaterialProperties material) {
            Common.FrictionCoefficient = material.FrictionCoefficient;
            Common.SpringSettings = material.SpringSettings.copy();
            Common.MaximumRecoveryVelocity = material.MaximumRecoveryVelocity;
        }

        @Override
        public void ApplyDescription(TypeBatch batch, int bundleIndex, int innerIndex) {
            int n = Contacts.length;
            long base = TypeBatch.bundleOffset(bundleIndex, ContactNonconvexCommon.prestepVectors(n, false));
            MemorySegment mem = batch.PrestepData.Memory;
            TypeBatch.writeLaneFloat(mem, base, 0, innerIndex, Common.FrictionCoefficient);
            TypeBatch.writeLaneSpring(mem, base, 1, innerIndex, Common.SpringSettings);
            TypeBatch.writeLaneFloat(mem, base, 3, innerIndex, Common.MaximumRecoveryVelocity);
            int cStart = ContactNonconvexCommon.contactsStartVectorOffset(false);
            for (int i = 0; i < n; ++i) {
                int cBase = cStart + i * 7;
                TypeBatch.writeLaneVector3(mem, base, cBase, innerIndex, Contacts[i].OffsetA);
                TypeBatch.writeLaneFloat(mem, base, cBase + 3, innerIndex, Contacts[i].PenetrationDepth);
                TypeBatch.writeLaneVector3(mem, base, cBase + 4, innerIndex, Contacts[i].Normal);
            }
        }

        protected void populateFromBatch(TypeBatch batch, int bundleIndex, int innerIndex) {
            int n = Contacts.length;
            long base = TypeBatch.bundleOffset(bundleIndex, ContactNonconvexCommon.prestepVectors(n, false));
            MemorySegment mem = batch.PrestepData.Memory;
            Common.FrictionCoefficient = TypeBatch.readLaneFloat(mem, base, 0, innerIndex);
            Common.SpringSettings = TypeBatch.readLaneSpring(mem, base, 1, innerIndex);
            Common.MaximumRecoveryVelocity = TypeBatch.readLaneFloat(mem, base, 3, innerIndex);
            int cStart = ContactNonconvexCommon.contactsStartVectorOffset(false);
            for (int i = 0; i < n; ++i) {
                int cBase = cStart + i * 7;
                Contacts[i].OffsetA = TypeBatch.readLaneVector3(mem, base, cBase, innerIndex);
                Contacts[i].PenetrationDepth = TypeBatch.readLaneFloat(mem, base, cBase + 3, innerIndex);
                Contacts[i].Normal = TypeBatch.readLaneVector3(mem, base, cBase + 4, innerIndex);
            }
        }
    }

    public static abstract class BaseNonconvexTwoBody<T extends BaseNonconvexTwoBody<T>>
            implements IContactConstraintDescription.INonconvexTwoBodyContactConstraintDescription<T> {
        public final IContactConstraintDescription.NonconvexTwoBodyManifoldConstraintProperties Common =
                new IContactConstraintDescription.NonconvexTwoBodyManifoldConstraintProperties();
        public final IContactConstraintDescription.NonconvexConstraintContactData[] Contacts;

        protected BaseNonconvexTwoBody(int count) {
            Contacts = new IContactConstraintDescription.NonconvexConstraintContactData[count];
            for (int i = 0; i < count; ++i) {
                Contacts[i] = new IContactConstraintDescription.NonconvexConstraintContactData();
            }
        }

        @Override
        public int ContactCount() {
            return Contacts.length;
        }

        @Override
        public IContactConstraintDescription.NonconvexTwoBodyManifoldConstraintProperties GetCommonProperties() {
            return Common;
        }

        @Override
        public IContactConstraintDescription.NonconvexConstraintContactData GetContact(int index) {
            return Contacts[index];
        }

        @Override
        public void CopyManifoldWideProperties(Vector3 offsetB, PairMaterialProperties material) {
            Common.OffsetB = offsetB.copy();
            Common.FrictionCoefficient = material.FrictionCoefficient;
            Common.SpringSettings = material.SpringSettings.copy();
            Common.MaximumRecoveryVelocity = material.MaximumRecoveryVelocity;
        }

        @Override
        public void ApplyDescription(TypeBatch batch, int bundleIndex, int innerIndex) {
            int n = Contacts.length;
            long base = TypeBatch.bundleOffset(bundleIndex, ContactNonconvexCommon.prestepVectors(n, true));
            MemorySegment mem = batch.PrestepData.Memory;
            TypeBatch.writeLaneFloat(mem, base, 0, innerIndex, Common.FrictionCoefficient);
            TypeBatch.writeLaneSpring(mem, base, 1, innerIndex, Common.SpringSettings);
            TypeBatch.writeLaneFloat(mem, base, 3, innerIndex, Common.MaximumRecoveryVelocity);
            TypeBatch.writeLaneVector3(mem, base, 4, innerIndex, Common.OffsetB);
            int cStart = ContactNonconvexCommon.contactsStartVectorOffset(true);
            for (int i = 0; i < n; ++i) {
                int cBase = cStart + i * 7;
                TypeBatch.writeLaneVector3(mem, base, cBase, innerIndex, Contacts[i].OffsetA);
                TypeBatch.writeLaneFloat(mem, base, cBase + 3, innerIndex, Contacts[i].PenetrationDepth);
                TypeBatch.writeLaneVector3(mem, base, cBase + 4, innerIndex, Contacts[i].Normal);
            }
        }

        protected void populateFromBatch(TypeBatch batch, int bundleIndex, int innerIndex) {
            int n = Contacts.length;
            long base = TypeBatch.bundleOffset(bundleIndex, ContactNonconvexCommon.prestepVectors(n, true));
            MemorySegment mem = batch.PrestepData.Memory;
            Common.FrictionCoefficient = TypeBatch.readLaneFloat(mem, base, 0, innerIndex);
            Common.SpringSettings = TypeBatch.readLaneSpring(mem, base, 1, innerIndex);
            Common.MaximumRecoveryVelocity = TypeBatch.readLaneFloat(mem, base, 3, innerIndex);
            Common.OffsetB = TypeBatch.readLaneVector3(mem, base, 4, innerIndex);
            int cStart = ContactNonconvexCommon.contactsStartVectorOffset(true);
            for (int i = 0; i < n; ++i) {
                int cBase = cStart + i * 7;
                Contacts[i].OffsetA = TypeBatch.readLaneVector3(mem, base, cBase, innerIndex);
                Contacts[i].PenetrationDepth = TypeBatch.readLaneFloat(mem, base, cBase + 3, innerIndex);
                Contacts[i].Normal = TypeBatch.readLaneVector3(mem, base, cBase + 4, innerIndex);
            }
        }
    }

    // ---- One-Body Nonconvex TypeProcessors (BatchTypeId 8, 9, 10) ----

    public static final class Contact2NonconvexOneBodyTypeProcessor extends OneBodyTypeProcessor {
        public static final int BatchTypeId = 8;

        public Contact2NonconvexOneBodyTypeProcessor() {
            super(new ContactNonconvexCommon.ContactNonconvexOneBodyFunctions(2),
                    ContactNonconvexCommon.prestepVectors(2, false), ContactNonconvexCommon.impulseVectors(2),
                    IBodyAccessFilter.AccessOnlyVelocity.INSTANCE, IBodyAccessFilter.AccessOnlyVelocity.INSTANCE);
        }
    }

    public static final class Contact3NonconvexOneBodyTypeProcessor extends OneBodyTypeProcessor {
        public static final int BatchTypeId = 9;

        public Contact3NonconvexOneBodyTypeProcessor() {
            super(new ContactNonconvexCommon.ContactNonconvexOneBodyFunctions(3),
                    ContactNonconvexCommon.prestepVectors(3, false), ContactNonconvexCommon.impulseVectors(3),
                    IBodyAccessFilter.AccessOnlyVelocity.INSTANCE, IBodyAccessFilter.AccessOnlyVelocity.INSTANCE);
        }
    }

    public static final class Contact4NonconvexOneBodyTypeProcessor extends OneBodyTypeProcessor {
        public static final int BatchTypeId = 10;

        public Contact4NonconvexOneBodyTypeProcessor() {
            super(new ContactNonconvexCommon.ContactNonconvexOneBodyFunctions(4),
                    ContactNonconvexCommon.prestepVectors(4, false), ContactNonconvexCommon.impulseVectors(4),
                    IBodyAccessFilter.AccessOnlyVelocity.INSTANCE, IBodyAccessFilter.AccessOnlyVelocity.INSTANCE);
        }
    }

    // ---- Two-Body Nonconvex TypeProcessors (BatchTypeId 15, 16, 17) ----

    public static final class Contact2NonconvexTypeProcessor extends TwoBodyTypeProcessor {
        public static final int BatchTypeId = 15;

        public Contact2NonconvexTypeProcessor() {
            super(new ContactNonconvexCommon.ContactNonconvexTwoBodyFunctions(2),
                    ContactNonconvexCommon.prestepVectors(2, true), ContactNonconvexCommon.impulseVectors(2),
                    IBodyAccessFilter.AccessOnlyVelocity.INSTANCE, IBodyAccessFilter.AccessOnlyVelocity.INSTANCE,
                    IBodyAccessFilter.AccessOnlyVelocity.INSTANCE, IBodyAccessFilter.AccessOnlyVelocity.INSTANCE);
        }
    }

    public static final class Contact3NonconvexTypeProcessor extends TwoBodyTypeProcessor {
        public static final int BatchTypeId = 16;

        public Contact3NonconvexTypeProcessor() {
            super(new ContactNonconvexCommon.ContactNonconvexTwoBodyFunctions(3),
                    ContactNonconvexCommon.prestepVectors(3, true), ContactNonconvexCommon.impulseVectors(3),
                    IBodyAccessFilter.AccessOnlyVelocity.INSTANCE, IBodyAccessFilter.AccessOnlyVelocity.INSTANCE,
                    IBodyAccessFilter.AccessOnlyVelocity.INSTANCE, IBodyAccessFilter.AccessOnlyVelocity.INSTANCE);
        }
    }

    public static final class Contact4NonconvexTypeProcessor extends TwoBodyTypeProcessor {
        public static final int BatchTypeId = 17;

        public Contact4NonconvexTypeProcessor() {
            super(new ContactNonconvexCommon.ContactNonconvexTwoBodyFunctions(4),
                    ContactNonconvexCommon.prestepVectors(4, true), ContactNonconvexCommon.impulseVectors(4),
                    IBodyAccessFilter.AccessOnlyVelocity.INSTANCE, IBodyAccessFilter.AccessOnlyVelocity.INSTANCE,
                    IBodyAccessFilter.AccessOnlyVelocity.INSTANCE, IBodyAccessFilter.AccessOnlyVelocity.INSTANCE);
        }
    }

    // ---- Concrete 1:1 Named Descriptions ----

    public static final class Contact2NonconvexOneBody extends BaseNonconvexOneBody<Contact2NonconvexOneBody> {
        public static final int BatchTypeId = Contact2NonconvexOneBodyTypeProcessor.BatchTypeId;

        public Contact2NonconvexOneBody() {
            super(2);
        }

        @Override
        public int ConstraintTypeId() {
            return BatchTypeId;
        }

        @Override
        public Class<? extends TypeProcessor> TypeProcessorType() {
            return Contact2NonconvexOneBodyTypeProcessor.class;
        }

        @Override
        public TypeProcessor CreateTypeProcessor() {
            return new Contact2NonconvexOneBodyTypeProcessor();
        }

        @Override
        public Contact2NonconvexOneBody BuildDescription(TypeBatch batch, int b, int i) {
            Contact2NonconvexOneBody d = new Contact2NonconvexOneBody();
            d.populateFromBatch(batch, b, i);
            return d;
        }
    }

    public static final class Contact3NonconvexOneBody extends BaseNonconvexOneBody<Contact3NonconvexOneBody> {
        public static final int BatchTypeId = Contact3NonconvexOneBodyTypeProcessor.BatchTypeId;

        public Contact3NonconvexOneBody() {
            super(3);
        }

        @Override
        public int ConstraintTypeId() {
            return BatchTypeId;
        }

        @Override
        public Class<? extends TypeProcessor> TypeProcessorType() {
            return Contact3NonconvexOneBodyTypeProcessor.class;
        }

        @Override
        public TypeProcessor CreateTypeProcessor() {
            return new Contact3NonconvexOneBodyTypeProcessor();
        }

        @Override
        public Contact3NonconvexOneBody BuildDescription(TypeBatch batch, int b, int i) {
            Contact3NonconvexOneBody d = new Contact3NonconvexOneBody();
            d.populateFromBatch(batch, b, i);
            return d;
        }
    }

    public static final class Contact4NonconvexOneBody extends BaseNonconvexOneBody<Contact4NonconvexOneBody> {
        public static final int BatchTypeId = Contact4NonconvexOneBodyTypeProcessor.BatchTypeId;

        public Contact4NonconvexOneBody() {
            super(4);
        }

        @Override
        public int ConstraintTypeId() {
            return BatchTypeId;
        }

        @Override
        public Class<? extends TypeProcessor> TypeProcessorType() {
            return Contact4NonconvexOneBodyTypeProcessor.class;
        }

        @Override
        public TypeProcessor CreateTypeProcessor() {
            return new Contact4NonconvexOneBodyTypeProcessor();
        }

        @Override
        public Contact4NonconvexOneBody BuildDescription(TypeBatch batch, int b, int i) {
            Contact4NonconvexOneBody d = new Contact4NonconvexOneBody();
            d.populateFromBatch(batch, b, i);
            return d;
        }
    }

    public static final class Contact2Nonconvex extends BaseNonconvexTwoBody<Contact2Nonconvex> {
        public static final int BatchTypeId = Contact2NonconvexTypeProcessor.BatchTypeId;

        public Contact2Nonconvex() {
            super(2);
        }

        @Override
        public int ConstraintTypeId() {
            return BatchTypeId;
        }

        @Override
        public Class<? extends TypeProcessor> TypeProcessorType() {
            return Contact2NonconvexTypeProcessor.class;
        }

        @Override
        public TypeProcessor CreateTypeProcessor() {
            return new Contact2NonconvexTypeProcessor();
        }

        @Override
        public Contact2Nonconvex BuildDescription(TypeBatch batch, int b, int i) {
            Contact2Nonconvex d = new Contact2Nonconvex();
            d.populateFromBatch(batch, b, i);
            return d;
        }
    }

    public static final class Contact3Nonconvex extends BaseNonconvexTwoBody<Contact3Nonconvex> {
        public static final int BatchTypeId = Contact3NonconvexTypeProcessor.BatchTypeId;

        public Contact3Nonconvex() {
            super(3);
        }

        @Override
        public int ConstraintTypeId() {
            return BatchTypeId;
        }

        @Override
        public Class<? extends TypeProcessor> TypeProcessorType() {
            return Contact3NonconvexTypeProcessor.class;
        }

        @Override
        public TypeProcessor CreateTypeProcessor() {
            return new Contact3NonconvexTypeProcessor();
        }

        @Override
        public Contact3Nonconvex BuildDescription(TypeBatch batch, int b, int i) {
            Contact3Nonconvex d = new Contact3Nonconvex();
            d.populateFromBatch(batch, b, i);
            return d;
        }
    }

    public static final class Contact4Nonconvex extends BaseNonconvexTwoBody<Contact4Nonconvex> {
        public static final int BatchTypeId = Contact4NonconvexTypeProcessor.BatchTypeId;

        public Contact4Nonconvex() {
            super(4);
        }

        @Override
        public int ConstraintTypeId() {
            return BatchTypeId;
        }

        @Override
        public Class<? extends TypeProcessor> TypeProcessorType() {
            return Contact4NonconvexTypeProcessor.class;
        }

        @Override
        public TypeProcessor CreateTypeProcessor() {
            return new Contact4NonconvexTypeProcessor();
        }

        @Override
        public Contact4Nonconvex BuildDescription(TypeBatch batch, int b, int i) {
            Contact4Nonconvex d = new Contact4Nonconvex();
            d.populateFromBatch(batch, b, i);
            return d;
        }
    }
}
