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

import jdk.incubator.vector.FloatVector;
import jdk.incubator.vector.IntVector;
import jdk.incubator.vector.VectorMask;
import net.chiretallyn.bepu.utilities.BepuSimd;
import net.chiretallyn.bepu.utilities.Vector3;
import net.chiretallyn.bepu.utilities.Vector3Wide;

/**
 * Wide SIMD representations of 1-, 2-, and 4-contact convex contact manifolds.
 * <p>Source: {@code BepuPhysics/CollisionDetection/ConvexContactManifoldWide.cs}</p>
 */
public final class ConvexContactManifoldWide {
    private ConvexContactManifoldWide() {
    }

    public interface IContactManifoldWide {
        void ApplyFlipMask(Vector3Wide offsetB, IntVector flipMask);

        void ReadLane(int lane, Vector3Wide offsetB, ContactManifold.ConvexContactManifold target);
    }

    public static final class Convex1ContactManifoldWide implements IContactManifoldWide {
        public Vector3Wide OffsetA = new Vector3Wide();
        public Vector3Wide Normal = new Vector3Wide();
        public FloatVector Depth = BepuSimd.ZERO_F;
        public IntVector FeatureId = BepuSimd.ZERO_I;
        public IntVector ContactExists = BepuSimd.ZERO_I;

        @Override
        public void ApplyFlipMask(Vector3Wide offsetB, IntVector flipMask) {
            VectorMask<Float> mask = BepuSimd.toFloatMask(flipMask);
            Vector3Wide flippedNormal = new Vector3Wide(), flippedPos = new Vector3Wide(), flippedOffsetB = new Vector3Wide();
            Vector3Wide.Negate(Normal, flippedNormal);
            Vector3Wide.Subtract(OffsetA, offsetB, flippedPos);
            Vector3Wide.Negate(offsetB, flippedOffsetB);
            Normal.X = Normal.X.blend(flippedNormal.X, mask);
            Normal.Y = Normal.Y.blend(flippedNormal.Y, mask);
            Normal.Z = Normal.Z.blend(flippedNormal.Z, mask);
            OffsetA.X = OffsetA.X.blend(flippedPos.X, mask);
            OffsetA.Y = OffsetA.Y.blend(flippedPos.Y, mask);
            OffsetA.Z = OffsetA.Z.blend(flippedPos.Z, mask);
            offsetB.X = offsetB.X.blend(flippedOffsetB.X, mask);
            offsetB.Y = offsetB.Y.blend(flippedOffsetB.Y, mask);
            offsetB.Z = offsetB.Z.blend(flippedOffsetB.Z, mask);
        }

        @Override
        public void ReadLane(int lane, Vector3Wide offsetB, ContactManifold.ConvexContactManifold target) {
            if (ContactExists.lane(lane) < 0) {
                target.Count = 1;
                target.OffsetB = new Vector3(offsetB.X.lane(lane), offsetB.Y.lane(lane), offsetB.Z.lane(lane));
                target.Normal = new Vector3(Normal.X.lane(lane), Normal.Y.lane(lane), Normal.Z.lane(lane));
                ContactManifold.ConvexContact c = target.Contacts[0];
                c.Offset = new Vector3(OffsetA.X.lane(lane), OffsetA.Y.lane(lane), OffsetA.Z.lane(lane));
                c.Depth = Depth.lane(lane);
                c.FeatureId = FeatureId.lane(lane);
            } else {
                target.Count = 0;
            }
        }
    }

    public static final class Convex2ContactManifoldWide implements IContactManifoldWide {
        public Vector3Wide OffsetA0 = new Vector3Wide();
        public Vector3Wide OffsetA1 = new Vector3Wide();
        public Vector3Wide Normal = new Vector3Wide();
        public FloatVector Depth0 = BepuSimd.ZERO_F;
        public FloatVector Depth1 = BepuSimd.ZERO_F;
        public IntVector FeatureId0 = BepuSimd.ZERO_I;
        public IntVector FeatureId1 = BepuSimd.ZERO_I;
        public IntVector Contact0Exists = BepuSimd.ZERO_I;
        public IntVector Contact1Exists = BepuSimd.ZERO_I;

        @Override
        public void ApplyFlipMask(Vector3Wide offsetB, IntVector flipMask) {
            VectorMask<Float> mask = BepuSimd.toFloatMask(flipMask);
            Vector3Wide fn = new Vector3Wide(), f0 = new Vector3Wide(), f1 = new Vector3Wide(), fb = new Vector3Wide();
            Vector3Wide.Negate(Normal, fn);
            Vector3Wide.Subtract(OffsetA0, offsetB, f0);
            Vector3Wide.Subtract(OffsetA1, offsetB, f1);
            Vector3Wide.Negate(offsetB, fb);
            Normal.X = Normal.X.blend(fn.X, mask);
            Normal.Y = Normal.Y.blend(fn.Y, mask);
            Normal.Z = Normal.Z.blend(fn.Z, mask);
            OffsetA0.X = OffsetA0.X.blend(f0.X, mask);
            OffsetA0.Y = OffsetA0.Y.blend(f0.Y, mask);
            OffsetA0.Z = OffsetA0.Z.blend(f0.Z, mask);
            OffsetA1.X = OffsetA1.X.blend(f1.X, mask);
            OffsetA1.Y = OffsetA1.Y.blend(f1.Y, mask);
            OffsetA1.Z = OffsetA1.Z.blend(f1.Z, mask);
            offsetB.X = offsetB.X.blend(fb.X, mask);
            offsetB.Y = offsetB.Y.blend(fb.Y, mask);
            offsetB.Z = offsetB.Z.blend(fb.Z, mask);
        }

        @Override
        public void ReadLane(int lane, Vector3Wide offsetB, ContactManifold.ConvexContactManifold target) {
            target.Count = 0;
            if (Contact0Exists.lane(lane) < 0) {
                ContactManifold.ConvexContact c = target.Contacts[target.Count++];
                c.Offset = new Vector3(OffsetA0.X.lane(lane), OffsetA0.Y.lane(lane), OffsetA0.Z.lane(lane));
                c.Depth = Depth0.lane(lane);
                c.FeatureId = FeatureId0.lane(lane);
            }
            if (Contact1Exists.lane(lane) < 0) {
                ContactManifold.ConvexContact c = target.Contacts[target.Count++];
                c.Offset = new Vector3(OffsetA1.X.lane(lane), OffsetA1.Y.lane(lane), OffsetA1.Z.lane(lane));
                c.Depth = Depth1.lane(lane);
                c.FeatureId = FeatureId1.lane(lane);
            }
            if (target.Count > 0) {
                target.OffsetB = new Vector3(offsetB.X.lane(lane), offsetB.Y.lane(lane), offsetB.Z.lane(lane));
                target.Normal = new Vector3(Normal.X.lane(lane), Normal.Y.lane(lane), Normal.Z.lane(lane));
            }
        }
    }

    public static final class Convex4ContactManifoldWide implements IContactManifoldWide {
        public Vector3Wide OffsetA0 = new Vector3Wide();
        public Vector3Wide OffsetA1 = new Vector3Wide();
        public Vector3Wide OffsetA2 = new Vector3Wide();
        public Vector3Wide OffsetA3 = new Vector3Wide();
        public Vector3Wide Normal = new Vector3Wide();
        public FloatVector Depth0 = BepuSimd.ZERO_F;
        public FloatVector Depth1 = BepuSimd.ZERO_F;
        public FloatVector Depth2 = BepuSimd.ZERO_F;
        public FloatVector Depth3 = BepuSimd.ZERO_F;
        public IntVector FeatureId0 = BepuSimd.ZERO_I;
        public IntVector FeatureId1 = BepuSimd.ZERO_I;
        public IntVector FeatureId2 = BepuSimd.ZERO_I;
        public IntVector FeatureId3 = BepuSimd.ZERO_I;
        public IntVector Contact0Exists = BepuSimd.ZERO_I;
        public IntVector Contact1Exists = BepuSimd.ZERO_I;
        public IntVector Contact2Exists = BepuSimd.ZERO_I;
        public IntVector Contact3Exists = BepuSimd.ZERO_I;

        @Override
        public void ApplyFlipMask(Vector3Wide offsetB, IntVector flipMask) {
            VectorMask<Float> mask = BepuSimd.toFloatMask(flipMask);
            Vector3Wide fn = new Vector3Wide(), f0 = new Vector3Wide(), f1 = new Vector3Wide(), f2 = new Vector3Wide(), f3 = new Vector3Wide(), fb = new Vector3Wide();
            Vector3Wide.Negate(Normal, fn);
            Vector3Wide.Subtract(OffsetA0, offsetB, f0);
            Vector3Wide.Subtract(OffsetA1, offsetB, f1);
            Vector3Wide.Subtract(OffsetA2, offsetB, f2);
            Vector3Wide.Subtract(OffsetA3, offsetB, f3);
            Vector3Wide.Negate(offsetB, fb);
            Normal.X = Normal.X.blend(fn.X, mask);
            Normal.Y = Normal.Y.blend(fn.Y, mask);
            Normal.Z = Normal.Z.blend(fn.Z, mask);
            OffsetA0.X = OffsetA0.X.blend(f0.X, mask);
            OffsetA0.Y = OffsetA0.Y.blend(f0.Y, mask);
            OffsetA0.Z = OffsetA0.Z.blend(f0.Z, mask);
            OffsetA1.X = OffsetA1.X.blend(f1.X, mask);
            OffsetA1.Y = OffsetA1.Y.blend(f1.Y, mask);
            OffsetA1.Z = OffsetA1.Z.blend(f1.Z, mask);
            OffsetA2.X = OffsetA2.X.blend(f2.X, mask);
            OffsetA2.Y = OffsetA2.Y.blend(f2.Y, mask);
            OffsetA2.Z = OffsetA2.Z.blend(f2.Z, mask);
            OffsetA3.X = OffsetA3.X.blend(f3.X, mask);
            OffsetA3.Y = OffsetA3.Y.blend(f3.Y, mask);
            OffsetA3.Z = OffsetA3.Z.blend(f3.Z, mask);
            offsetB.X = offsetB.X.blend(fb.X, mask);
            offsetB.Y = offsetB.Y.blend(fb.Y, mask);
            offsetB.Z = offsetB.Z.blend(fb.Z, mask);
        }

        @Override
        public void ReadLane(int lane, Vector3Wide offsetB, ContactManifold.ConvexContactManifold target) {
            target.Count = 0;
            if (Contact0Exists.lane(lane) < 0) {
                ContactManifold.ConvexContact c = target.Contacts[target.Count++];
                c.Offset = new Vector3(OffsetA0.X.lane(lane), OffsetA0.Y.lane(lane), OffsetA0.Z.lane(lane));
                c.Depth = Depth0.lane(lane);
                c.FeatureId = FeatureId0.lane(lane);
            }
            if (Contact1Exists.lane(lane) < 0) {
                ContactManifold.ConvexContact c = target.Contacts[target.Count++];
                c.Offset = new Vector3(OffsetA1.X.lane(lane), OffsetA1.Y.lane(lane), OffsetA1.Z.lane(lane));
                c.Depth = Depth1.lane(lane);
                c.FeatureId = FeatureId1.lane(lane);
            }
            if (Contact2Exists.lane(lane) < 0) {
                ContactManifold.ConvexContact c = target.Contacts[target.Count++];
                c.Offset = new Vector3(OffsetA2.X.lane(lane), OffsetA2.Y.lane(lane), OffsetA2.Z.lane(lane));
                c.Depth = Depth2.lane(lane);
                c.FeatureId = FeatureId2.lane(lane);
            }
            if (Contact3Exists.lane(lane) < 0) {
                ContactManifold.ConvexContact c = target.Contacts[target.Count++];
                c.Offset = new Vector3(OffsetA3.X.lane(lane), OffsetA3.Y.lane(lane), OffsetA3.Z.lane(lane));
                c.Depth = Depth3.lane(lane);
                c.FeatureId = FeatureId3.lane(lane);
            }
            if (target.Count > 0) {
                target.OffsetB = new Vector3(offsetB.X.lane(lane), offsetB.Y.lane(lane), offsetB.Z.lane(lane));
                target.Normal = new Vector3(Normal.X.lane(lane), Normal.Y.lane(lane), Normal.Z.lane(lane));
            }
        }
    }
}
