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
import net.chiretallyn.bepu.physics.collidables.*;
import net.chiretallyn.bepu.utilities.Quaternion;
import net.chiretallyn.bepu.utilities.Vector3;
import net.chiretallyn.bepu.utilities.memory.BufferPool;

import java.util.List;

/**
 * Finds local child-pair overlaps between a compound shape A and a compound/mesh shape B.
 * <p>Source: {@code BepuPhysics/CollisionDetection/CollisionTasks/CompoundPairOverlapFinder.cs}</p>
 */
public final class CompoundPairOverlapFinder {
    private CompoundPairOverlapFinder() {
    }

    public static CompoundPairOverlaps FindLocalOverlaps(
            List<Object> pairs, BufferPool pool, Shapes shapes, float dt) {
        int pairCount = pairs.size();
        CompoundPairOverlaps overlaps = new CompoundPairOverlaps(pairCount);
        for (int i = 0; i < pairCount; ++i) {
            PairTypes.BoundsTestedPair pair = (PairTypes.BoundsTestedPair) pairs.get(i);
            ICompoundShape compoundA = (ICompoundShape) pair.A;
            IBoundsQueryableCompound compoundB = (IBoundsQueryableCompound) pair.B;
            int childCountA = compoundA.ChildCount();
            overlaps.InitPair(i, childCountA);

            Quaternion invOriB = Quaternion.Conjugate(pair.OrientationB);
            Quaternion localOriA = Quaternion.Concatenate(pair.OrientationA, invOriB);
            Vector3 localOffsetA = Quaternion.Transform(pair.OffsetB.negate(), invOriB);
            Vector3 relLinVelLocal = Quaternion.Transform(pair.RelativeLinearVelocityA, invOriB);
            Vector3 disp = relLinVelLocal.scale(dt);
            Vector3 minDisp = Vector3.Min(Vector3.Zero(), disp);
            Vector3 maxDisp = Vector3.Max(Vector3.Zero(), disp);
            Vector3 marginVec = new Vector3(pair.SpeculativeMargin, pair.SpeculativeMargin, pair.SpeculativeMargin);

            for (int cA = 0; cA < childCountA; ++cA) {
                CompoundChild childA = compoundA.GetChild(cA);
                Quaternion childLocalOri = Quaternion.Concatenate(childA.LocalPose.Orientation, localOriA);
                Vector3 childLocalPos = Quaternion.Transform(childA.LocalPose.Position, localOriA).add(localOffsetA);

                Vector3 min = new Vector3(), max = new Vector3();
                float[] maxRad = new float[1];
                float[] maxAngExp = new float[1];
                shapes.get(childA.ShapeIndex.Type()).ComputeBounds(childA.ShapeIndex.Index(), childLocalOri, maxRad, maxAngExp, min, max);
                min = min.add(childLocalPos);
                max = max.add(childLocalPos);

                Vector3 minExp = new Vector3(), maxExp = new Vector3();
                BoundingBoxHelpers.GetAngularBoundsExpansion(pair.AngularVelocityA, pair.AngularVelocityB,
                        childLocalPos, maxRad[0], maxAngExp[0], dt, pair.MaximumExpansion, minExp, maxExp);
                Vector3 qMin = min.add(minDisp).subtract(minExp).subtract(marginVec);
                Vector3 qMax = max.add(maxDisp).add(maxExp).add(marginVec);

                OverlapQueryForPair q = overlaps.Pairs()[i].ChildQueries[cA];
                q.Container = compoundB;
                q.Min = qMin;
                q.Max = qMax;

                ConvexCompoundTaskOverlaps.ChildOverlapsCollection col = overlaps.Pairs()[i].ChildOverlaps[cA];
                col.ChildIndex = cA;
                compoundB.FindLocalOverlaps(qMin, qMax, pool, shapes, childBIdx -> {
                    col.add(childBIdx, pool);
                    return true;
                });
            }
        }
        return overlaps;
    }
}
