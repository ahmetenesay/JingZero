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

import net.chiretallyn.bepu.utilities.Vector3;

/**
 * Contact structs and convex/nonconvex contact manifold representations.
 * <p>Source: {@code BepuPhysics/CollisionDetection/ContactManifold.cs}</p>
 */
public final class ContactManifold {
    private ContactManifold() {
    }

    /**
     * Common interface implemented by convex and nonconvex contact manifolds.
     */
    public interface IContactManifold {
        int Count();

        boolean Convex();

        Vector3 OffsetB();

        void setOffsetB(Vector3 offsetB);

        Contact GetContact(int contactIndex);

        void SetContact(int contactIndex, Contact contact);

        int GetFeatureId(int contactIndex);

        float GetDepth(int contactIndex);

        void SetDepth(int contactIndex, float depth);

        Vector3 GetNormal(int contactIndex);

        void SetNormal(int contactIndex, Vector3 normal);

        Vector3 GetOffset(int contactIndex);

        void SetOffset(int contactIndex, Vector3 offset);

        void SetFeatureId(int contactIndex, int featureId);
    }

    /**
     * Information about a single contact including per-contact normal.
     */
    public static final class Contact {
        /**
         * Offset from the position of collidable A to the contact position.
         */
        public Vector3 Offset = Vector3.Zero();
        /**
         * Penetration depth between the two collidables at this contact. Negative values represent separation.
         */
        public float Depth;
        /**
         * Contact normal pointing from collidable B to collidable A.
         */
        public Vector3 Normal = Vector3.Zero();
        /**
         * Feature id identifying the geometric features that generated this contact.
         */
        public int FeatureId;

        public Contact() {
        }

        public Contact(Vector3 offset, float depth, Vector3 normal, int featureId) {
            this.Offset = offset.copy();
            this.Depth = depth;
            this.Normal = normal.copy();
            this.FeatureId = featureId;
        }

        public Contact copy() {
            return new Contact(Offset, Depth, Normal, FeatureId);
        }

        public void copyFrom(Contact other) {
            this.Offset = other.Offset.copy();
            this.Depth = other.Depth;
            this.Normal = other.Normal.copy();
            this.FeatureId = other.FeatureId;
        }
    }

    /**
     * Information about a single contact in a convex collidable pair (shares manifold-wide normal).
     */
    public static final class ConvexContact {
        public Vector3 Offset = Vector3.Zero();
        public float Depth;
        public int FeatureId;

        public ConvexContact() {
        }

        public ConvexContact(Vector3 offset, float depth, int featureId) {
            this.Offset = offset.copy();
            this.Depth = depth;
            this.FeatureId = featureId;
        }

        public ConvexContact copy() {
            return new ConvexContact(Offset, Depth, FeatureId);
        }

        public void copyFrom(ConvexContact other) {
            this.Offset = other.Offset.copy();
            this.Depth = other.Depth;
            this.FeatureId = other.FeatureId;
        }
    }

    /**
     * Contains the data associated with a nonconvex contact manifold (up to 4 contacts with individual normals).
     */
    public static final class NonconvexContactManifold implements IContactManifold {
        public static final int MaximumContactCount = 4;
        public final Contact[] Contacts = new Contact[]{new Contact(), new Contact(), new Contact(), new Contact()};
        public Vector3 OffsetB = Vector3.Zero();
        public int Count;

        @Override
        public int Count() {
            return Count;
        }

        @Override
        public boolean Convex() {
            return false;
        }

        @Override
        public Vector3 OffsetB() {
            return OffsetB;
        }

        @Override
        public void setOffsetB(Vector3 offsetB) {
            this.OffsetB = offsetB.copy();
        }

        @Override
        public Contact GetContact(int contactIndex) {
            return Contacts[contactIndex];
        }

        @Override
        public void SetContact(int contactIndex, Contact contact) {
            Contacts[contactIndex].copyFrom(contact);
        }

        @Override
        public int GetFeatureId(int contactIndex) {
            return Contacts[contactIndex].FeatureId;
        }

        @Override
        public void SetFeatureId(int contactIndex, int featureId) {
            Contacts[contactIndex].FeatureId = featureId;
        }

        @Override
        public float GetDepth(int contactIndex) {
            return Contacts[contactIndex].Depth;
        }

        @Override
        public void SetDepth(int contactIndex, float depth) {
            Contacts[contactIndex].Depth = depth;
        }

        @Override
        public Vector3 GetNormal(int contactIndex) {
            return Contacts[contactIndex].Normal;
        }

        @Override
        public void SetNormal(int contactIndex, Vector3 normal) {
            Contacts[contactIndex].Normal = normal.copy();
        }

        @Override
        public Vector3 GetOffset(int contactIndex) {
            return Contacts[contactIndex].Offset;
        }

        @Override
        public void SetOffset(int contactIndex, Vector3 offset) {
            Contacts[contactIndex].Offset = offset.copy();
        }

        public void FastRemoveAt(int index) {
            --Count;
            if (index < Count) {
                Contacts[index].copyFrom(Contacts[Count]);
            }
        }

        public void Add(Vector3 offset, Vector3 normal, float depth, int featureId) {
            assert Count < MaximumContactCount;
            Contact c = Contacts[Count++];
            c.Offset = offset.copy();
            c.Normal = normal.copy();
            c.Depth = depth;
            c.FeatureId = featureId;
        }
    }

    /**
     * Contains the data associated with a convex contact manifold (up to 4 contacts sharing a single normal).
     */
    public static final class ConvexContactManifold implements IContactManifold {
        public static final int MaximumContactCount = 4;
        public final ConvexContact[] Contacts = new ConvexContact[]{
                new ConvexContact(), new ConvexContact(), new ConvexContact(), new ConvexContact()
        };
        public Vector3 OffsetB = Vector3.Zero();
        public int Count;
        public Vector3 Normal = Vector3.Zero();

        @Override
        public int Count() {
            return Count;
        }

        @Override
        public boolean Convex() {
            return true;
        }

        @Override
        public Vector3 OffsetB() {
            return OffsetB;
        }

        @Override
        public void setOffsetB(Vector3 offsetB) {
            this.OffsetB = offsetB.copy();
        }

        @Override
        public Contact GetContact(int contactIndex) {
            ConvexContact c = Contacts[contactIndex];
            return new Contact(c.Offset, c.Depth, Normal, c.FeatureId);
        }

        @Override
        public void SetContact(int contactIndex, Contact contact) {
            ConvexContact c = Contacts[contactIndex];
            c.Offset = contact.Offset.copy();
            c.Depth = contact.Depth;
            c.FeatureId = contact.FeatureId;
            this.Normal = contact.Normal.copy();
        }

        @Override
        public int GetFeatureId(int contactIndex) {
            return Contacts[contactIndex].FeatureId;
        }

        @Override
        public void SetFeatureId(int contactIndex, int featureId) {
            Contacts[contactIndex].FeatureId = featureId;
        }

        @Override
        public float GetDepth(int contactIndex) {
            return Contacts[contactIndex].Depth;
        }

        @Override
        public void SetDepth(int contactIndex, float depth) {
            Contacts[contactIndex].Depth = depth;
        }

        @Override
        public Vector3 GetNormal(int contactIndex) {
            return Normal;
        }

        @Override
        public void SetNormal(int contactIndex, Vector3 normal) {
            this.Normal = normal.copy();
        }

        @Override
        public Vector3 GetOffset(int contactIndex) {
            return Contacts[contactIndex].Offset;
        }

        @Override
        public void SetOffset(int contactIndex, Vector3 offset) {
            Contacts[contactIndex].Offset = offset.copy();
        }

        public void FastRemoveAt(int index) {
            --Count;
            if (index < Count) {
                Contacts[index].copyFrom(Contacts[Count]);
            }
        }

        public void CopyToNonconvex(NonconvexContactManifold target) {
            target.OffsetB = OffsetB.copy();
            target.Count = Count;
            for (int i = 0; i < Count; ++i) {
                ConvexContact src = Contacts[i];
                Contact dst = target.Contacts[i];
                dst.Offset = src.Offset.copy();
                dst.Depth = src.Depth;
                dst.Normal = Normal.copy();
                dst.FeatureId = src.FeatureId;
            }
        }

        public ConvexContactManifold copy() {
            ConvexContactManifold m = new ConvexContactManifold();
            m.OffsetB = OffsetB.copy();
            m.Count = Count;
            m.Normal = Normal.copy();
            for (int i = 0; i < Count; ++i) {
                m.Contacts[i].copyFrom(Contacts[i]);
            }
            return m;
        }
    }
}
