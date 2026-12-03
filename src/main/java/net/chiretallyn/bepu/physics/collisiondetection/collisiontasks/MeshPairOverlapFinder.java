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

import net.chiretallyn.bepu.physics.collidables.Mesh;
import net.chiretallyn.bepu.physics.collidables.Shapes;
import net.chiretallyn.bepu.physics.collidables.Triangle;
import net.chiretallyn.bepu.utilities.Quaternion;
import net.chiretallyn.bepu.utilities.Vector3;
import net.chiretallyn.bepu.utilities.memory.BufferPool;

import java.util.ArrayList;
import java.util.List;

/**
 * Finds local triangle-triangle overlaps between two {@link Mesh} shapes.
 * <p>Source: {@code BepuPhysics/CollisionDetection/CollisionTasks/MeshPairOverlapFinder.cs}</p>
 */
public final class MeshPairOverlapFinder {
    private MeshPairOverlapFinder() {
    }

    public static CompoundPairOverlaps FindLocalOverlaps(
            List<Object> pairs, BufferPool pool, Shapes shapes, float dt) {
        int pairCount = pairs.size();
        CompoundPairOverlaps overlaps = new CompoundPairOverlaps(pairCount);
        for (int i = 0; i < pairCount; ++i) {
            PairTypes.BoundsTestedPair pair = (PairTypes.BoundsTestedPair) pairs.get(i);
            Mesh meshA = (Mesh) pair.A;
            Mesh meshB = (Mesh) pair.B;

            Quaternion invOriB = Quaternion.Conjugate(pair.OrientationB);
            Quaternion localOriA = Quaternion.Concatenate(pair.OrientationA, invOriB);
            Vector3 localOffsetA = Quaternion.Transform(pair.OffsetB.negate(), invOriB);
            Vector3 margin = new Vector3(pair.SpeculativeMargin, pair.SpeculativeMargin, pair.SpeculativeMargin);

            // Query meshA bounding box in meshB space, and enumerate overlapping triangles
            Vector3 minA = new Vector3(), maxA = new Vector3();
            meshA.ComputeBounds(localOriA, minA, maxA);
            minA = minA.add(localOffsetA).subtract(margin);
            maxA = maxA.add(localOffsetA).add(margin);

            List<ConvexCompoundTaskOverlaps.ChildOverlapsCollection> childCols = new ArrayList<>();
            List<OverlapQueryForPair> childQueries = new ArrayList<>();

            // Transform meshB bounds into meshA space to prune meshA's triangles first
            Quaternion invOriA = Quaternion.Conjugate(pair.OrientationA);
            Quaternion localOriB = Quaternion.Concatenate(pair.OrientationB, invOriA);
            Vector3 localOffsetB = Quaternion.Transform(pair.OffsetB, invOriA);
            Vector3 minB = new Vector3(), maxB = new Vector3();
            meshB.ComputeBounds(localOriB, minB, maxB);
            minB = minB.add(localOffsetB).subtract(margin);
            maxB = maxB.add(localOffsetB).add(margin);

            meshA.FindLocalOverlaps(minB, maxB, pool, shapes, triIndexA -> {
                Triangle triA = meshA.GetLocalChild(triIndexA);
                Vector3 a = Quaternion.Transform(triA.A, localOriA).add(localOffsetA);
                Vector3 b = Quaternion.Transform(triA.B, localOriA).add(localOffsetA);
                Vector3 c = Quaternion.Transform(triA.C, localOriA).add(localOffsetA);
                Vector3 tMin = Vector3.Min(a, Vector3.Min(b, c)).subtract(margin);
                Vector3 tMax = Vector3.Max(a, Vector3.Max(b, c)).add(margin);

                ConvexCompoundTaskOverlaps.ChildOverlapsCollection col = new ConvexCompoundTaskOverlaps.ChildOverlapsCollection();
                col.ChildIndex = triIndexA;
                meshB.FindLocalOverlaps(tMin, tMax, pool, shapes, triIndexB -> {
                    col.add(triIndexB, pool);
                    return true;
                });
                if (col.Count > 0) {
                    OverlapQueryForPair q = new OverlapQueryForPair();
                    q.Container = meshB;
                    q.Min = tMin;
                    q.Max = tMax;
                    childCols.add(col);
                    childQueries.add(q);
                }
                return true;
            });

            overlaps.Pairs()[i].ChildOverlaps = childCols.toArray(new ConvexCompoundTaskOverlaps.ChildOverlapsCollection[0]);
            overlaps.Pairs()[i].ChildQueries = childQueries.toArray(new OverlapQueryForPair[0]);
        }
        return overlaps;
    }
}
