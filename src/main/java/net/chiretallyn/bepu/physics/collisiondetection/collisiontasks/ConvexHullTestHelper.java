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
package net.chiretallyn.bepu.physics.collisiondetection.collisiontasks;

import jdk.incubator.vector.FloatVector;
import net.chiretallyn.bepu.physics.collidables.ConvexHull;
import net.chiretallyn.bepu.utilities.Vector3;
import net.chiretallyn.bepu.utilities.Vector3Wide;

/**
 * Helper for picking the most representative face of a {@link ConvexHull} given a local contact normal and closest point.
 * <p>Source: {@code BepuPhysics/CollisionDetection/CollisionTasks/ConvexHullTestHelper.cs}</p>
 */
public final class ConvexHullTestHelper {
    private ConvexHullTestHelper() {
    }

    public static void PickRepresentativeFace(ConvexHull hull, int slotIndex, Vector3Wide localNormal,
                                              Vector3Wide closestOnHull, FloatVector boundingPlaneEpsilon,
                                              RepresentativeFaceResult out) {
        Vector3 slotLocalNormal = new Vector3(
                localNormal.X.lane(slotIndex),
                localNormal.Y.lane(slotIndex),
                localNormal.Z.lane(slotIndex));
        Vector3 closest = new Vector3(
                closestOnHull.X.lane(slotIndex),
                closestOnHull.Y.lane(slotIndex),
                closestOnHull.Z.lane(slotIndex));
        float eps = boundingPlaneEpsilon.lane(slotIndex);
        float negEps = -eps;

        int faceCount = hull.FaceCount();
        float bestFaceDot = -Float.MAX_VALUE;
        float bestPlaneError = Float.MAX_VALUE;
        int bestFaceIndex = 0;
        Vector3 bestNormal = Vector3.Zero();

        for (int f = 0; f < faceCount; ++f) {
            Vector3 faceNormal = hull.GetFaceNormal(f);
            float planeOffset = hull.GetFaceOffset(f);
            float dot = Vector3.Dot(faceNormal, slotLocalNormal);
            float error = Math.abs(Vector3.Dot(faceNormal, closest) - planeOffset);
            float improvement = bestPlaneError - error;
            if (f == 0 || improvement >= eps || (improvement >= negEps && dot > bestFaceDot)) {
                bestFaceDot = dot;
                bestPlaneError = error;
                bestFaceIndex = f;
                bestNormal = faceNormal;
            }
        }
        out.SlotLocalNormal = slotLocalNormal;
        out.SlotFaceNormal = bestNormal;
        out.BestFaceIndex = bestFaceIndex;
    }

    public static final class RepresentativeFaceResult {
        public Vector3 SlotFaceNormal = Vector3.Zero();
        public Vector3 SlotLocalNormal = Vector3.Zero();
        public int BestFaceIndex;
    }
}
