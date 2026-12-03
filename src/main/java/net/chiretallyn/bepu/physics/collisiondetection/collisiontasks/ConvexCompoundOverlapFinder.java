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

import net.chiretallyn.bepu.physics.BoundingBoxHelpers;
import net.chiretallyn.bepu.physics.collidables.IConvexShape;
import net.chiretallyn.bepu.physics.collidables.Shapes;
import net.chiretallyn.bepu.utilities.Quaternion;
import net.chiretallyn.bepu.utilities.Vector3;
import net.chiretallyn.bepu.utilities.memory.BufferPool;

import java.util.List;

/**
 * Computes local-space swept AABBs of convex shapes in compound space and queries the compound acceleration structure.
 * <p>Source: {@code BepuPhysics/CollisionDetection/CollisionTasks/ConvexCompoundOverlapFinder.cs}</p>
 */
public final class ConvexCompoundOverlapFinder {
    private ConvexCompoundOverlapFinder() {
    }

    public static ConvexCompoundTaskOverlaps FindLocalOverlaps(
            List<Object> pairs, BufferPool pool, Shapes shapes, float dt) {
        int pairCount = pairs.size();
        ConvexCompoundTaskOverlaps overlaps = new ConvexCompoundTaskOverlaps(pairCount);
        for (int i = 0; i < pairCount; ++i) {
            PairTypes.BoundsTestedPair pair = (PairTypes.BoundsTestedPair) pairs.get(i);
            IConvexShape convex = (IConvexShape) pair.A;
            IBoundsQueryableCompound compound = (IBoundsQueryableCompound) pair.B;

            Quaternion invOriB = Quaternion.Conjugate(pair.OrientationB);
            Quaternion localOriA = Quaternion.Concatenate(pair.OrientationA, invOriB);
            Vector3 localOffsetA = Quaternion.Transform(pair.OffsetB.negate(), invOriB);

            Vector3 min = new Vector3(), max = new Vector3();
            convex.ComputeBounds(localOriA, min, max);
            min = min.add(localOffsetA);
            max = max.add(localOffsetA);

            float[] maxRad = new float[1];
            float[] maxAngExp = new float[1];
            convex.ComputeAngularExpansionData(maxRad, maxAngExp);

            Vector3 relLinVelLocal = Quaternion.Transform(pair.RelativeLinearVelocityA, invOriB);
            Vector3 minExp = new Vector3(), maxExp = new Vector3();
            BoundingBoxHelpers.GetAngularBoundsExpansion(pair.AngularVelocityA, pair.AngularVelocityB,
                    localOffsetA, maxRad[0], maxAngExp[0], dt, pair.MaximumExpansion, minExp, maxExp);
            Vector3 disp = relLinVelLocal.scale(dt);
            Vector3 queryMin = min.add(Vector3.Min(Vector3.Zero(), disp)).subtract(minExp).subtract(new Vector3(pair.SpeculativeMargin, pair.SpeculativeMargin, pair.SpeculativeMargin));
            Vector3 queryMax = max.add(Vector3.Max(Vector3.Zero(), disp)).add(maxExp).add(new Vector3(pair.SpeculativeMargin, pair.SpeculativeMargin, pair.SpeculativeMargin));

            OverlapQueryForPair query = overlaps.GetQueryForPair(i);
            query.Container = compound;
            query.Min = queryMin;
            query.Max = queryMax;

            ConvexCompoundTaskOverlaps.ChildOverlapsCollection col = overlaps.GetOverlapsForPair(i);
            compound.FindLocalOverlaps(queryMin, queryMax, pool, shapes, childIdx -> {
                col.add(childIdx, pool);
                return true;
            });
        }
        return overlaps;
    }
}
