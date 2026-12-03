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
package net.chiretallyn.bepu.physics.collisiondetection;

import net.chiretallyn.bepu.physics.ConstraintReference;
import net.chiretallyn.bepu.physics.constraints.IConstraintDescription;
import net.chiretallyn.bepu.physics.constraints.TypeBatch;
import net.chiretallyn.bepu.physics.constraints.contact.ContactConvexCommon;
import net.chiretallyn.bepu.physics.constraints.contact.ContactConvexTypes;
import net.chiretallyn.bepu.physics.constraints.contact.ContactNonconvexCommon;
import net.chiretallyn.bepu.physics.constraints.contact.ContactNonconvexTypes;
import net.chiretallyn.bepu.utilities.BundleIndexing;

import java.lang.foreign.MemorySegment;

/**
 * Provides indirection for reading from and updating contact constraints in the narrow phase.
 * <p>Source: {@code BepuPhysics/CollisionDetection/ContactConstraintAccessor.cs}</p>
 */
public final class ContactConstraintAccessor {
    public final int ConstraintTypeId;
    public final int ContactCount;
    public final boolean Convex;
    public final boolean TwoBody;
    private final int impulseVectors;

    private ContactConstraintAccessor(int constraintTypeId, int contactCount, boolean convex, boolean twoBody) {
        this.ConstraintTypeId = constraintTypeId;
        this.ContactCount = contactCount;
        this.Convex = convex;
        this.TwoBody = twoBody;
        this.impulseVectors = convex
                ? ContactConvexCommon.impulseVectors(contactCount)
                : ContactNonconvexCommon.impulseVectors(contactCount);
    }

    public static ContactConstraintAccessor createConvexOneBody(int contactCount) {
        int typeId = switch (contactCount) {
            case 1 -> ContactConvexTypes.Contact1OneBody.BatchTypeId;
            case 2 -> ContactConvexTypes.Contact2OneBody.BatchTypeId;
            case 3 -> ContactConvexTypes.Contact3OneBody.BatchTypeId;
            case 4 -> ContactConvexTypes.Contact4OneBody.BatchTypeId;
            default -> throw new IllegalArgumentException("Invalid convex contact count: " + contactCount);
        };
        return new ContactConstraintAccessor(typeId, contactCount, true, false);
    }

    public static ContactConstraintAccessor createConvexTwoBody(int contactCount) {
        int typeId = switch (contactCount) {
            case 1 -> ContactConvexTypes.Contact1.BatchTypeId;
            case 2 -> ContactConvexTypes.Contact2.BatchTypeId;
            case 3 -> ContactConvexTypes.Contact3.BatchTypeId;
            case 4 -> ContactConvexTypes.Contact4.BatchTypeId;
            default -> throw new IllegalArgumentException("Invalid convex contact count: " + contactCount);
        };
        return new ContactConstraintAccessor(typeId, contactCount, true, true);
    }

    public static ContactConstraintAccessor createNonconvexOneBody(int contactCount) {
        int typeId = switch (contactCount) {
            case 2 -> ContactNonconvexTypes.Contact2NonconvexOneBody.BatchTypeId;
            case 3 -> ContactNonconvexTypes.Contact3NonconvexOneBody.BatchTypeId;
            case 4 -> ContactNonconvexTypes.Contact4NonconvexOneBody.BatchTypeId;
            default -> throw new IllegalArgumentException("Invalid nonconvex contact count: " + contactCount);
        };
        return new ContactConstraintAccessor(typeId, contactCount, false, false);
    }

    public static ContactConstraintAccessor createNonconvexTwoBody(int contactCount) {
        int typeId = switch (contactCount) {
            case 2 -> ContactNonconvexTypes.Contact2Nonconvex.BatchTypeId;
            case 3 -> ContactNonconvexTypes.Contact3Nonconvex.BatchTypeId;
            case 4 -> ContactNonconvexTypes.Contact4Nonconvex.BatchTypeId;
            default -> throw new IllegalArgumentException("Invalid nonconvex contact count: " + contactCount);
        };
        return new ContactConstraintAccessor(typeId, contactCount, false, true);
    }

    /**
     * Reads per-contact penetration accumulated impulses from the solver type batch into {@code oldImpulses}.
     */
    public void GatherOldImpulses(ConstraintReference ref, float[] oldImpulses) {
        int bundleIndex = BundleIndexing.GetBundleIndex(ref.IndexInTypeBatch);
        int inner = BundleIndexing.GetInnerIndex(ref.IndexInTypeBatch);
        long base = TypeBatch.bundleOffset(bundleIndex, impulseVectors);
        MemorySegment mem = ref.TypeBatch.AccumulatedImpulses.Memory;
        if (Convex) {
            for (int i = 0; i < ContactCount; ++i) {
                oldImpulses[i] = TypeBatch.readLaneFloat(mem, base, 2 + i, inner);
            }
        } else {
            for (int i = 0; i < ContactCount; ++i) {
                oldImpulses[i] = TypeBatch.readLaneFloat(mem, base, i * 3 + 2, inner);
            }
        }
    }

    /**
     * Writes redistributed per-contact penetration accumulated impulses into the solver type batch.
     */
    public void ScatterNewImpulses(ConstraintReference ref, float[] newImpulses) {
        int bundleIndex = BundleIndexing.GetBundleIndex(ref.IndexInTypeBatch);
        int inner = BundleIndexing.GetInnerIndex(ref.IndexInTypeBatch);
        long base = TypeBatch.bundleOffset(bundleIndex, impulseVectors);
        MemorySegment mem = ref.TypeBatch.AccumulatedImpulses.Memory;
        if (Convex) {
            for (int i = 0; i < ContactCount; ++i) {
                TypeBatch.writeLaneFloat(mem, base, 2 + i, inner, newImpulses[i]);
            }
        } else {
            for (int i = 0; i < ContactCount; ++i) {
                TypeBatch.writeLaneFloat(mem, base, i * 3 + 2, inner, newImpulses[i]);
            }
        }
    }

    /**
     * Builds a concrete contact constraint description populated from the given manifold and material.
     */
    public IConstraintDescription<?> BuildDescriptionFromManifold(ContactManifold.IContactManifold manifold, PairMaterialProperties material) {
        if (Convex) {
            ContactManifold.ConvexContactManifold cm = (ContactManifold.ConvexContactManifold) manifold;
            if (TwoBody) {
                ContactConvexTypes.BaseConvexTwoBody<?> desc = switch (ContactCount) {
                    case 1 -> new ContactConvexTypes.Contact1();
                    case 2 -> new ContactConvexTypes.Contact2();
                    case 3 -> new ContactConvexTypes.Contact3();
                    case 4 -> new ContactConvexTypes.Contact4();
                    default -> throw new IllegalStateException();
                };
                desc.CopyManifoldWideProperties(cm.OffsetB, cm.Normal, material);
                for (int i = 0; i < ContactCount; ++i) {
                    desc.Contacts[i].OffsetA = cm.Contacts[i].Offset.copy();
                    desc.Contacts[i].PenetrationDepth = cm.Contacts[i].Depth;
                }
                return desc;
            } else {
                ContactConvexTypes.BaseConvexOneBody<?> desc = switch (ContactCount) {
                    case 1 -> new ContactConvexTypes.Contact1OneBody();
                    case 2 -> new ContactConvexTypes.Contact2OneBody();
                    case 3 -> new ContactConvexTypes.Contact3OneBody();
                    case 4 -> new ContactConvexTypes.Contact4OneBody();
                    default -> throw new IllegalStateException();
                };
                desc.CopyManifoldWideProperties(cm.Normal, material);
                for (int i = 0; i < ContactCount; ++i) {
                    desc.Contacts[i].OffsetA = cm.Contacts[i].Offset.copy();
                    desc.Contacts[i].PenetrationDepth = cm.Contacts[i].Depth;
                }
                return desc;
            }
        } else {
            ContactManifold.NonconvexContactManifold nm = (ContactManifold.NonconvexContactManifold) manifold;
            if (TwoBody) {
                ContactNonconvexTypes.BaseNonconvexTwoBody<?> desc = switch (ContactCount) {
                    case 2 -> new ContactNonconvexTypes.Contact2Nonconvex();
                    case 3 -> new ContactNonconvexTypes.Contact3Nonconvex();
                    case 4 -> new ContactNonconvexTypes.Contact4Nonconvex();
                    default -> throw new IllegalStateException();
                };
                desc.CopyManifoldWideProperties(nm.OffsetB, material);
                for (int i = 0; i < ContactCount; ++i) {
                    desc.Contacts[i].OffsetA = nm.Contacts[i].Offset.copy();
                    desc.Contacts[i].Normal = nm.Contacts[i].Normal.copy();
                    desc.Contacts[i].PenetrationDepth = nm.Contacts[i].Depth;
                }
                return desc;
            } else {
                ContactNonconvexTypes.BaseNonconvexOneBody<?> desc = switch (ContactCount) {
                    case 2 -> new ContactNonconvexTypes.Contact2NonconvexOneBody();
                    case 3 -> new ContactNonconvexTypes.Contact3NonconvexOneBody();
                    case 4 -> new ContactNonconvexTypes.Contact4NonconvexOneBody();
                    default -> throw new IllegalStateException();
                };
                desc.CopyManifoldWideProperties(material);
                for (int i = 0; i < ContactCount; ++i) {
                    desc.Contacts[i].OffsetA = nm.Contacts[i].Offset.copy();
                    desc.Contacts[i].Normal = nm.Contacts[i].Normal.copy();
                    desc.Contacts[i].PenetrationDepth = nm.Contacts[i].Depth;
                }
                return desc;
            }
        }
    }
}
