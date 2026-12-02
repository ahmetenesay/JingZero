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
import net.chiretallyn.bepu.physics.IShapeRayHitHandler;
import net.chiretallyn.bepu.physics.RigidPose;
import net.chiretallyn.bepu.physics.RigidPoseWide;
import net.chiretallyn.bepu.physics.collidables.IConvexShape;
import net.chiretallyn.bepu.physics.collidables.IShapeWide;
import net.chiretallyn.bepu.physics.collidables.RayWide;
import net.chiretallyn.bepu.physics.trees.IRaySource;
import net.chiretallyn.bepu.physics.trees.RayData;
import net.chiretallyn.bepu.utilities.BepuSimd;
import net.chiretallyn.bepu.utilities.Vector3;
import net.chiretallyn.bepu.utilities.Vector3Wide;

import java.util.function.Supplier;

/**
 * Helper class for executing vectorized wide ray intersection tests against convex shapes.
 */
public final class WideRayTester {

    private WideRayTester() {
    }

    public static <TRaySource extends IRaySource, TShape extends IConvexShape, TShapeWide extends IShapeWide<TShape>, TRayHitHandler extends IShapeRayHitHandler>
    void Test(TShape shape, Supplier<TShapeWide> wideFactory, RigidPose pose, TRaySource raySource, TRayHitHandler rayHitHandler) {
        TShapeWide wide = wideFactory.get();
        wide.Broadcast(shape);
        RigidPoseWide poses = new RigidPoseWide();
        RigidPoseWide.Broadcast(pose, poses);
        RayWide rayWide = new RayWide();
        int rayCount = raySource.RayCount();
        int minWide = wide.MinimumWideRayCount();
        int width = BepuSimd.VECTOR_WIDTH;
        float[] scalarT = new float[1];
        Vector3 scalarNormal = new Vector3();
        float[] maxTRef = new float[1];
        IntVector[] outIntersected = new IntVector[1];
        FloatVector[] outT = new FloatVector[1];
        Vector3Wide outNormal = new Vector3Wide();

        for (int i = 0; i < rayCount; i += width) {
            int count = rayCount - i;
            if (count < minWide) {
                for (int j = 0; j < count; ++j) {
                    RayData ray = raySource.GetRay(i + j);
                    maxTRef[0] = raySource.GetMaximumT(i + j);
                    if (shape.RayTest(pose, ray.Origin, ray.Direction, scalarT, scalarNormal) && scalarT[0] <= maxTRef[0]) {
                        rayHitHandler.OnRayHit(ray, maxTRef, scalarT[0], scalarNormal, 0);
                        raySource.SetMaximumT(i + j, maxTRef[0]);
                    }
                }
            } else {
                if (count > width) count = width;
                for (int j = 0; j < count; ++j) {
                    rayWide.GatherSlot(j, raySource.GetRay(i + j));
                }
                wide.RayTest(poses, rayWide, outIntersected, outT, outNormal);
                IntVector hitMask = outIntersected[0];
                FloatVector tVec = outT[0];
                for (int j = 0; j < count; ++j) {
                    if (hitMask.lane(j) < 0) {
                        RayData ray = raySource.GetRay(i + j);
                        maxTRef[0] = raySource.GetMaximumT(i + j);
                        float tj = tVec.lane(j);
                        if (tj <= maxTRef[0]) {
                            Vector3 n = new Vector3(outNormal.X.lane(j), outNormal.Y.lane(j), outNormal.Z.lane(j));
                            rayHitHandler.OnRayHit(ray, maxTRef, tj, n, 0);
                            raySource.SetMaximumT(i + j, maxTRef[0]);
                        }
                    }
                }
            }
        }
    }
}
