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
package net.chiretallyn.bepu.physics.collidables;

import jdk.incubator.vector.FloatVector;
import jdk.incubator.vector.IntVector;
import net.chiretallyn.bepu.physics.Helpers;
import net.chiretallyn.bepu.utilities.*;
import net.chiretallyn.bepu.utilities.collections.IndexSet;
import net.chiretallyn.bepu.utilities.collections.QuickList;
import net.chiretallyn.bepu.utilities.memory.Buffer;
import net.chiretallyn.bepu.utilities.memory.BufferPool;
import net.chiretallyn.bepu.utilities.memory.UnmanagedCodec;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;

/**
 * Helper methods to create and process 3D convex hulls from point clouds via vectorized gift-wrapping ({@code ConvexHullHelper.cs}).
 */
public final class ConvexHullHelper {

    private ConvexHullHelper() {
    }

    private static Vector3 findExtremeFace(
            Vector3Wide basisX, Vector3Wide basisY, Vector3Wide basisOrigin, EdgeEndpoints sourceEdge,
            Vector3Wide[] pointBundles, IntVector indexOffsets, int[] allowVertices, int pointCount,
            FloatVector[] projectedOnX, FloatVector[] projectedOnY, FloatVector planeEpsilon,
            QuickList<Integer> vertexIndices) {
        int w = BepuSimd.VECTOR_WIDTH;
        Vector3Wide toCand = new Vector3Wide();
        IntVector edgeA = IntVector.broadcast(BepuSimd.INT_SPECIES, sourceEdge.A);
        IntVector edgeB = IntVector.broadcast(BepuSimd.INT_SPECIES, sourceEdge.B);
        FloatVector bestX = BepuSimd.FLOAT_ONE;
        FloatVector bestY = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, -Float.MAX_VALUE);
        IntVector bestIndices = indexOffsets;

        for (int i = 0; i < pointBundles.length; ++i) {
            Vector3Wide.Subtract(pointBundles[i], basisOrigin, toCand);
            FloatVector x = BepuSimd.FLOAT_ZERO.max(Vector3Wide.Dot(basisX, toCand));
            FloatVector y = Vector3Wide.Dot(basisY, toCand);
            projectedOnX[i] = x;
            projectedOnY[i] = y;

            IntVector candIdx = indexOffsets.add(i << BundleIndexing.VectorShift);
            IntVector allowVec = IntVector.fromArray(BepuSimd.INT_SPECIES, allowVertices, i * w);
            IntVector ignore = allowVec.not()
                    .or(BepuSimd.lessThanOrEqual(x, planeEpsilon).and(BepuSimd.lessThanOrEqual(y, planeEpsilon)))
                    .or(BepuSimd.equals(candIdx, edgeA).or(BepuSimd.equals(candIdx, edgeB)));
            if (i == 0) {
                bestX = BepuSimd.conditionalSelect(ignore, BepuSimd.FLOAT_ONE, x);
                bestY = BepuSimd.conditionalSelect(ignore, FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, -Float.MAX_VALUE), y);
                bestIndices = candIdx;
            } else {
                IntVector use = BepuSimd.andNot(BepuSimd.greaterThan(y.mul(bestX), bestY.mul(x)), ignore);
                bestY = BepuSimd.conditionalSelect(use, y, bestY);
                bestX = BepuSimd.conditionalSelect(use, x, bestX);
                bestIndices = BepuSimd.conditionalSelect(use, candIdx, bestIndices);
            }
        }

        float bestYN = bestY.lane(0), bestXN = bestX.lane(0);
        for (int i = 1; i < w; ++i) {
            float cy = bestY.lane(i), cx = bestX.lane(i);
            if (cy * bestXN > bestYN * cx) {
                bestYN = cy;
                bestXN = cx;
            }
        }

        float len = (float) Math.hypot(-bestYN, bestXN);
        float pnX = Float.isFinite(len) && len > 0f ? (-bestYN / len) : 1f;
        float pnY = Float.isFinite(len) && len > 0f ? (bestXN / len) : 0f;
        Vector3 bxN = new Vector3(), byN = new Vector3();
        Vector3Wide.ReadFirst(basisX, bxN);
        Vector3Wide.ReadFirst(basisY, byN);
        Vector3 faceNormal = new Vector3(bxN.X * pnX + byN.X * pnY, bxN.Y * pnX + byN.Y * pnY, bxN.Z * pnX + byN.Z * pnY);

        FloatVector vPnX = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, pnX);
        FloatVector vPnY = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, pnY);
        FloatVector negEps = planeEpsilon.neg();
        for (int i = 0; i < pointBundles.length; ++i) {
            FloatVector dot = projectedOnX[i].mul(vPnX).add(projectedOnY[i].mul(vPnY));
            IntVector coplanar = BepuSimd.greaterThan(dot, negEps);
            if (BepuSimd.lessThanAny(coplanar, BepuSimd.INT_ZERO)) {
                int base = i << BundleIndexing.VectorShift;
                int limit = Math.min(w, pointCount - base);
                for (int j = 0; j < limit; ++j) {
                    int vIdx = base + j;
                    if (coplanar.lane(j) < 0 && allowVertices[vIdx] != 0) {
                        vertexIndices.AddUnsafely(vIdx);
                    }
                }
            }
        }
        return faceNormal;
    }

    private static int findNextIndexForFaceHull(Vector2 start, Vector2 previousEdgeDirection, float planeEpsilon, List<Vector2> facePoints) {
        Vector2 basisX = new Vector2(previousEdgeDirection.Y, -previousEdgeDirection.X);
        Vector2 basisY = new Vector2(-previousEdgeDirection.X, -previousEdgeDirection.Y);
        float bestX = 1f, bestY = Float.MAX_VALUE;
        int bestIndex = -1;
        for (int i = 0; i < facePoints.size(); ++i) {
            Vector2 c = facePoints.get(i);
            float dx = c.X - start.X, dy = c.Y - start.Y;
            float x = Math.max(0f, dx * basisX.X + dy * basisX.Y);
            float y = dx * basisY.X + dy * basisY.Y;
            boolean ignore = x <= planeEpsilon && y >= -planeEpsilon;
            if (!ignore && (y * bestX < bestY * x)) {
                bestY = y;
                bestX = x;
                bestIndex = i;
            }
        }
        if (bestIndex == -1) return -1;

        float len = (float) Math.hypot(bestX, bestY);
        float px = (Float.isFinite(len) && len > 0f) ? bestX / len : 1f;
        float py = (Float.isFinite(len) && len > 0f) ? bestY / len : 0f;
        float edgeX = basisX.X * px + basisY.X * py;
        float edgeY = basisX.Y * px + basisY.Y * py;
        float normX = -edgeY, normY = edgeX;

        float bestDist = 0f;
        int mostDistant = -1;
        for (int i = 0; i < facePoints.size(); ++i) {
            Vector2 c = facePoints.get(i);
            float dx = c.X - start.X, dy = c.Y - start.Y;
            if (dx * normX + dy * normY > -planeEpsilon) {
                float along = dx * edgeX + dy * edgeY;
                if (along > bestDist) {
                    bestDist = along;
                    mostDistant = i;
                }
            }
        }
        return mostDistant == -1 ? bestIndex : mostDistant;
    }

    private static void reduceFace(
            QuickList<Integer> faceVertexIndices, Vector3 faceNormal, Vector3[] points, float planeEpsilon,
            List<Vector2> facePoints, int[] allowVertex, QuickList<Integer> reducedIndices, IndexSet reducedIndicesSet) {
        for (int i = faceVertexIndices.Count - 1; i >= 0; --i) {
            if (allowVertex[faceVertexIndices.get(i)] == 0) {
                faceVertexIndices.RemoveAt(i);
            }
        }
        if (faceVertexIndices.Count <= 3) {
            for (int i = 0; i < faceVertexIndices.Count; ++i) {
                reducedIndices.AddUnsafely(faceVertexIndices.get(i));
            }
            if (faceVertexIndices.Count == 3) {
                Vector3 a = points[reducedIndices.get(0)];
                Vector3 b = points[reducedIndices.get(1)];
                Vector3 c = points[reducedIndices.get(2)];
                Vector3 ab = Vector3.subtract(b, a);
                Vector3 ac = Vector3.subtract(c, a);
                Vector3 uncal = Vector3.Cross(ab, ac);
                if (uncal.LengthSquared() < 1e-14f) {
                    if (ab.LengthSquared() > 1e-14f) {
                        allowVertex[reducedIndices.get(2)] = 0;
                        reducedIndices.FastRemoveAt(2);
                    } else if (ac.LengthSquared() > 1e-14f) {
                        allowVertex[reducedIndices.get(1)] = 0;
                        reducedIndices.FastRemoveAt(1);
                    } else {
                        allowVertex[reducedIndices.get(1)] = 0;
                        allowVertex[reducedIndices.get(2)] = 0;
                        reducedIndices.Count = 1;
                    }
                } else if (Vector3.Dot(faceNormal, uncal) < 0f) {
                    int t = reducedIndices.get(0);
                    reducedIndices.set(0, reducedIndices.get(1));
                    reducedIndices.set(1, t);
                }
            }
            return;
        }

        Vector3 basisX = new Vector3(), basisY = new Vector3();
        Helpers.BuildOrthonormalBasis(faceNormal, basisX, basisY);
        facePoints.clear();
        float cx = 0f, cy = 0f;
        for (int i = 0; i < faceVertexIndices.Count; ++i) {
            Vector3 src = points[faceVertexIndices.get(i)];
            float px = Vector3.Dot(basisX, src);
            float py = Vector3.Dot(basisY, src);
            facePoints.add(new Vector2(px, py));
            cx += px;
            cy += py;
        }
        cx /= faceVertexIndices.Count;
        cy /= faceVertexIndices.Count;

        float greatestDistSq = -1f;
        int initialIndex = 0;
        for (int i = 0; i < facePoints.size(); ++i) {
            Vector2 fp = facePoints.get(i);
            float dx = fp.X - cx, dy = fp.Y - cy;
            float d2 = dx * dx + dy * dy;
            if (d2 > greatestDistSq) {
                greatestDistSq = d2;
                initialIndex = i;
            }
        }
        if (greatestDistSq < 1e-14f) {
            for (int i = 0; i < faceVertexIndices.Count; ++i) allowVertex[faceVertexIndices.get(i)] = 0;
            return;
        }

        float invGreatest = 1f / (float) Math.sqrt(greatestDistSq);
        Vector2 initPt = facePoints.get(initialIndex);
        float offX = (initPt.X - cx) * invGreatest;
        float offY = (initPt.Y - cy) * invGreatest;
        Vector2 prevEdgeDir = new Vector2(offY, -offX);

        reducedIndicesSet.Clear();
        int initVertex = faceVertexIndices.get(initialIndex);
        reducedIndicesSet.AddUnsafely(initVertex);
        reducedIndices.AddUnsafely(initVertex);

        int prevEnd = initialIndex;
        for (int i = 0; i < facePoints.size(); ++i) {
            int nextIdx = findNextIndexForFaceHull(facePoints.get(prevEnd), prevEdgeDir, planeEpsilon, facePoints);
            if (nextIdx == -1 || reducedIndicesSet.Contains(faceVertexIndices.get(nextIdx))) {
                if (nextIdx >= 0) {
                    int cycleStart = reducedIndices.IndexOf(faceVertexIndices.get(nextIdx));
                    if (cycleStart > 0) {
                        for (int j = 0; j < cycleStart; ++j) reducedIndicesSet.Remove(reducedIndices.get(j));
                        int remaining = reducedIndices.Count - cycleStart;
                        for (int j = 0; j < remaining; ++j) reducedIndices.set(j, reducedIndices.get(cycleStart + j));
                        reducedIndices.Count = remaining;
                    }
                }
                break;
            }
            int nextVtx = faceVertexIndices.get(nextIdx);
            reducedIndices.AddUnsafely(nextVtx);
            reducedIndicesSet.AddUnsafely(nextVtx);
            Vector2 diff = new Vector2(facePoints.get(nextIdx).X - facePoints.get(prevEnd).X, facePoints.get(nextIdx).Y - facePoints.get(prevEnd).Y);
            float dLen = diff.Length();
            if (dLen > 0f) prevEdgeDir = new Vector2(diff.X / dLen, diff.Y / dLen);
            prevEnd = nextIdx;
        }

        for (int i = 0; i < faceVertexIndices.Count; ++i) {
            int idx = faceVertexIndices.get(i);
            if (!reducedIndicesSet.Contains(idx)) allowVertex[idx] = 0;
        }
    }

    /**
     * Computes the raw 3D convex hull of {@code points}.
     */
    public static HullData ComputeHull(Vector3[] points, BufferPool pool) {
        HullData hullData = new HullData();
        if (points == null || points.length <= 0) return hullData;
        if (points.length <= 3) {
            hullData.OriginalVertexMapping = pool.take(points.length, UnmanagedCodec.INT);
            for (int i = 0; i < points.length; ++i) hullData.OriginalVertexMapping.setInt(i, i);
            if (points.length == 3) {
                hullData.FaceStartIndices = pool.take(1, UnmanagedCodec.INT);
                hullData.FaceVertexIndices = pool.take(3, UnmanagedCodec.INT);
                hullData.FaceStartIndices.setInt(0, 0);
                hullData.FaceVertexIndices.setInt(0, 0);
                hullData.FaceVertexIndices.setInt(1, 1);
                hullData.FaceVertexIndices.setInt(2, 2);
            }
            return hullData;
        }

        int w = BepuSimd.VECTOR_WIDTH;
        int bundleCount = BundleIndexing.GetBundleCount(points.length);
        Vector3Wide[] pointBundles = new Vector3Wide[bundleCount];
        for (int i = 0; i < bundleCount; ++i) pointBundles[i] = new Vector3Wide();

        Vector3 centroid = new Vector3();
        for (int i = 0; i < points.length; ++i) {
            Vector3 p = points[i];
            Vector3Wide.WriteSlot(p, i & BundleIndexing.VectorMask, pointBundles[i >>> BundleIndexing.VectorShift]);
            centroid.addInPlace(p);
        }
        centroid.scaleInPlace(1f / points.length);
        int totalSlots = bundleCount * w;
        for (int i = points.length; i < totalSlots; ++i) {
            Vector3Wide.WriteSlot(centroid, i & BundleIndexing.VectorMask, pointBundles[i >>> BundleIndexing.VectorShift]);
        }

        Vector3Wide centroidBundle = new Vector3Wide();
        Vector3Wide.Broadcast(centroid, centroidBundle);
        IntVector indexOffsets = Helpers.FillVectorWithLaneIndices();
        IntVector mostDistIdx = indexOffsets;
        FloatVector bestDistSqBundle = Vector3Wide.DistanceSquared(pointBundles[0], centroidBundle);
        for (int i = 1; i < bundleCount; ++i) {
            IntVector bIdx = indexOffsets.add(i << BundleIndexing.VectorShift);
            FloatVector cand = Vector3Wide.DistanceSquared(pointBundles[i], centroidBundle);
            IntVector gt = BepuSimd.greaterThan(cand, bestDistSqBundle);
            mostDistIdx = BepuSimd.conditionalSelect(gt, bIdx, mostDistIdx);
            bestDistSqBundle = bestDistSqBundle.max(cand);
        }
        float bestDistSq = bestDistSqBundle.lane(0);
        int initialIndex = mostDistIdx.lane(0);
        for (int i = 1; i < w; ++i) {
            float d = bestDistSqBundle.lane(i);
            if (d > bestDistSq) {
                bestDistSq = d;
                initialIndex = mostDistIdx.lane(i);
            }
        }
        Vector3 initialVertex = points[initialIndex];
        Vector3 initToCentroid = Vector3.subtract(centroid, initialVertex);
        float initDist = initToCentroid.Length();
        if (initDist < 1e-7f) {
            hullData.OriginalVertexMapping = pool.take(1, UnmanagedCodec.INT);
            hullData.OriginalVertexMapping.setInt(0, 0);
            return hullData;
        }

        Vector3Wide initBasisX = new Vector3Wide(), initBasisY = new Vector3Wide(), initVtxBundle = new Vector3Wide();
        Vector3Wide.Broadcast(Vector3.scale(initToCentroid, 1f / initDist), initBasisX);
        Helpers.FindPerpendicular(initBasisX, initBasisY);
        Vector3Wide.Broadcast(initialVertex, initVtxBundle);

        FloatVector[] projectedOnX = new FloatVector[bundleCount];
        FloatVector[] projectedOnY = new FloatVector[bundleCount];
        float planeSlabEpsNarrow = (float) Math.sqrt(bestDistSq) * 1e-4f;
        float normalCoplanarityEps = 1f - 1e-6f;
        FloatVector planeSlabEps = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, planeSlabEpsNarrow);

        int[] allowVertices = new int[totalSlots];
        Arrays.fill(allowVertices, 0, points.length, -1);

        QuickList<Integer> rawFaceIndices = new QuickList<>(totalSlots, pool, UnmanagedCodec.INT);
        Vector3 initialFaceNormal = findExtremeFace(initBasisX, initBasisY, initVtxBundle, new EdgeEndpoints(initialIndex, initialIndex),
                pointBundles, indexOffsets, allowVertices, points.length, projectedOnX, projectedOnY, planeSlabEps, rawFaceIndices);

        List<Vector2> facePoints = new ArrayList<>(points.length);
        QuickList<Integer> reducedFaceIndices = new QuickList<>(points.length, pool, UnmanagedCodec.INT);
        IndexSet reducedIndicesSet = new IndexSet(pool, points.length);
        reduceFace(rawFaceIndices, initialFaceNormal, points, planeSlabEpsNarrow, facePoints, allowVertices, reducedFaceIndices, reducedIndicesSet);

        List<EarlyFace> faces = new ArrayList<>();
        List<EdgeToTest> edgesToTest = new ArrayList<>();
        HashMap<EdgeEndpoints, Integer> edgeFaceCounts = new HashMap<>();

        if (reducedFaceIndices.Count >= 3) {
            for (int i = 0; i < reducedFaceIndices.Count; ++i) {
                int a = reducedFaceIndices.get(i == 0 ? reducedFaceIndices.Count - 1 : i - 1);
                int b = reducedFaceIndices.get(i);
                EdgeEndpoints ep = new EdgeEndpoints(a, b);
                edgesToTest.add(new EdgeToTest(ep, initialFaceNormal));
                edgeFaceCounts.put(ep, 1);
            }
            QuickList<Integer> copy = new QuickList<>(reducedFaceIndices.Count, pool, UnmanagedCodec.INT);
            for (int i = 0; i < reducedFaceIndices.Count; ++i) copy.AddUnsafely(reducedFaceIndices.get(i));
            faces.add(new EarlyFace(initialFaceNormal, copy));
        } else if (reducedFaceIndices.Count == 2) {
            int epA = reducedFaceIndices.get(0);
            int epB = reducedFaceIndices.get(1);
            Vector3 edgeOffset = Vector3.subtract(points[epB], points[epA]);
            Vector3 by = Vector3.Cross(edgeOffset, initialFaceNormal);
            Vector3 bx = Vector3.Cross(edgeOffset, by);
            if (Vector3.Dot(bx, initialFaceNormal) > 0f) {
                int tmp = epA;
                epA = epB;
                epB = tmp;
            }
            edgesToTest.add(new EdgeToTest(new EdgeEndpoints(epA, epB), initialFaceNormal));
        }

        Vector3Wide bxBundle = new Vector3Wide(), byBundle = new Vector3Wide(), originBundle = new Vector3Wide();
        while (!edgesToTest.isEmpty()) {
            EdgeToTest edgeToTest = edgesToTest.remove(edgesToTest.size() - 1);
            Integer countForEdge = edgeFaceCounts.get(edgeToTest.endpoints);
            if (countForEdge != null && countForEdge >= 2) continue;

            Vector3 edgeA = points[edgeToTest.endpoints.A];
            Vector3 edgeB = points[edgeToTest.endpoints.B];
            Vector3 edgeOffset = Vector3.subtract(edgeB, edgeA);
            Vector3 by = Vector3.Cross(edgeOffset, edgeToTest.faceNormal);
            Vector3 bx = Vector3.Cross(edgeOffset, by);
            float bxLen = bx.Length(), byLen = by.Length();
            if (bxLen <= 1e-14f || byLen <= 1e-14f) continue;
            bx.scaleInPlace(1f / bxLen);
            by.scaleInPlace(1f / byLen);

            Vector3Wide.Broadcast(bx, bxBundle);
            Vector3Wide.Broadcast(by, byBundle);
            Vector3Wide.Broadcast(edgeA, originBundle);
            rawFaceIndices.Count = 0;
            Vector3 faceNormal = findExtremeFace(bxBundle, byBundle, originBundle, edgeToTest.endpoints,
                    pointBundles, indexOffsets, allowVertices, points.length, projectedOnX, projectedOnY, planeSlabEps, rawFaceIndices);
            reducedFaceIndices.Count = 0;
            facePoints.clear();
            reduceFace(rawFaceIndices, faceNormal, points, planeSlabEpsNarrow, facePoints, allowVertices, reducedFaceIndices, reducedIndicesSet);
            if (reducedFaceIndices.Count < 3) continue;

            boolean mergedFace = false;
            for (EarlyFace face : faces) {
                if (Vector3.Dot(face.normal, faceNormal) > normalCoplanarityEps) {
                    rawFaceIndices.EnsureCapacity(reducedFaceIndices.Count + face.vertexIndices.Count, pool);
                    rawFaceIndices.Count = 0;
                    for (int j = 0; j < reducedFaceIndices.Count; ++j)
                        rawFaceIndices.AddUnsafely(reducedFaceIndices.get(j));
                    for (int j = 0; j < face.vertexIndices.Count; ++j) {
                        int vIdx = face.vertexIndices.get(j);
                        if (allowVertices[vIdx] != 0 && !reducedFaceIndices.Contains(vIdx)) {
                            rawFaceIndices.AddUnsafely(vIdx);
                        }
                    }
                    face.vertexIndices.Count = 0;
                    facePoints.clear();
                    face.vertexIndices.EnsureCapacity(rawFaceIndices.Count, pool);
                    reduceFace(rawFaceIndices, faceNormal, points, planeSlabEpsNarrow, facePoints, allowVertices, face.vertexIndices, reducedIndicesSet);
                    mergedFace = true;
                    break;
                }
            }
            if (!mergedFace) {
                QuickList<Integer> copy = new QuickList<>(reducedFaceIndices.Count, pool, UnmanagedCodec.INT);
                for (int i = 0; i < reducedFaceIndices.Count; ++i) copy.AddUnsafely(reducedFaceIndices.get(i));
                faces.add(new EarlyFace(faceNormal, copy));
                int prevIdx = reducedFaceIndices.get(reducedFaceIndices.Count - 1);
                for (int i = 0; i < reducedFaceIndices.Count; ++i) {
                    int curIdx = reducedFaceIndices.get(i);
                    EdgeEndpoints ep = new EdgeEndpoints(prevIdx, curIdx);
                    prevIdx = curIdx;
                    Integer existing = edgeFaceCounts.get(ep);
                    if (existing == null) {
                        edgeFaceCounts.put(ep, 1);
                        edgesToTest.add(new EdgeToTest(ep, faceNormal));
                    } else {
                        edgeFaceCounts.put(ep, existing + 1);
                    }
                }
            }

            // Delete any faces using disallowed vertices
            int writeIdx = 0;
            for (int i = 0; i < faces.size(); ++i) {
                EarlyFace face = faces.get(i);
                boolean del = false;
                for (int j = 0; j < face.vertexIndices.Count; ++j) {
                    if (allowVertices[face.vertexIndices.get(j)] == 0) {
                        del = true;
                        break;
                    }
                }
                if (del) {
                    for (int j = 0; j < face.vertexIndices.Count; ++j) {
                        int prevV = face.vertexIndices.get(j == 0 ? face.vertexIndices.Count - 1 : j - 1);
                        int nextV = face.vertexIndices.get(j);
                        EdgeEndpoints ep = new EdgeEndpoints(nextV, prevV);
                        if (edgeFaceCounts.containsKey(ep) && allowVertices[ep.A] != 0 && allowVertices[ep.B] != 0) {
                            edgesToTest.add(new EdgeToTest(ep, face.normal));
                        }
                    }
                    face.vertexIndices.Dispose(pool);
                } else {
                    faces.set(writeIdx++, face);
                }
            }
            while (faces.size() > writeIdx) faces.remove(faces.size() - 1);
        }

        reducedFaceIndices.Dispose(pool);
        reducedIndicesSet.Dispose(pool);
        rawFaceIndices.Dispose(pool);

        int totalIndexCount = 0;
        for (EarlyFace f : faces) totalIndexCount += f.vertexIndices.Count;
        hullData.FaceStartIndices = pool.take(Math.max(1, faces.size()), UnmanagedCodec.INT).Slice(0, faces.size());
        hullData.FaceVertexIndices = pool.take(Math.max(1, totalIndexCount), UnmanagedCodec.INT).Slice(0, totalIndexCount);

        int[] origToHull = new int[points.length];
        Arrays.fill(origToHull, -1);
        QuickList<Integer> hullToOrig = new QuickList<>(points.length, pool, UnmanagedCodec.INT);

        int nextStart = 0;
        for (int i = 0; i < faces.size(); ++i) {
            QuickList<Integer> src = faces.get(i).vertexIndices;
            hullData.FaceStartIndices.setInt(i, nextStart);
            for (int j = 0; j < src.Count; ++j) {
                int origV = src.get(j);
                int mapped = origToHull[origV];
                if (mapped < 0) {
                    mapped = hullToOrig.Count;
                    origToHull[origV] = mapped;
                    hullToOrig.AddUnsafely(origV);
                }
                hullData.FaceVertexIndices.setInt(nextStart + j, mapped);
            }
            nextStart += src.Count;
            src.Dispose(pool);
        }

        hullData.OriginalVertexMapping = pool.take(Math.max(1, hullToOrig.Count), UnmanagedCodec.INT).Slice(0, hullToOrig.Count);
        for (int i = 0; i < hullToOrig.Count; ++i) {
            hullData.OriginalVertexMapping.setInt(i, hullToOrig.get(i));
        }
        hullToOrig.Dispose(pool);
        return hullData;
    }

    /**
     * Processes raw {@link HullData} into a recentered runtime {@link ConvexHull}.
     */
    public static boolean CreateShape(Vector3[] points, HullData hullData, BufferPool pool, Vector3 outCenter, ConvexHull outHull) {
        if (hullData.FaceStartIndices.Length() <= 2 || hullData.OriginalVertexMapping.Length() <= 3) {
            outCenter.set(0f, 0f, 0f);
            return false;
        }
        float volume = 0f;
        outCenter.set(0f, 0f, 0f);
        for (int fIdx = 0; fIdx < hullData.FaceStartIndices.Length(); ++fIdx) {
            HullFace face = hullData.GetFace(fIdx);
            for (int s = 2; s < face.VertexCount(); ++s) {
                Vector3 a = points[face.get(0)];
                Vector3 b = points[face.get(s - 1)];
                Vector3 c = points[face.get(s)];
                float vol = MeshInertiaHelper.ComputeTetrahedronVolume(a, b, c);
                volume += vol;
                outCenter.X += (a.X + b.X + c.X) * vol;
                outCenter.Y += (a.Y + b.Y + c.Y) * vol;
                outCenter.Z += (a.Z + b.Z + c.Z) * vol;
            }
        }
        if (Math.abs(volume) < 1e-12f) {
            outCenter.set(0f, 0f, 0f);
            return false;
        }
        outCenter.scaleInPlace(1f / (volume * 4f));
        if (!Float.isFinite(outCenter.X) || !Float.isFinite(outCenter.Y) || !Float.isFinite(outCenter.Z)) {
            outCenter.set(0f, 0f, 0f);
            return false;
        }

        int w = BepuSimd.VECTOR_WIDTH;
        int ptBundles = BundleIndexing.GetBundleCount(hullData.OriginalVertexMapping.Length());
        outHull.Points = new Vector3Wide[ptBundles];
        int lastIdx = hullData.OriginalVertexMapping.Length() - 1;
        Vector3 recentered = new Vector3();
        for (int b = 0; b < ptBundles; ++b) {
            outHull.Points[b] = new Vector3Wide();
            for (int inner = 0; inner < w; ++inner) {
                int idx = Math.min(lastIdx, (b << BundleIndexing.VectorShift) + inner);
                Vector3 pt = points[hullData.OriginalVertexMapping.getInt(idx)];
                recentered.set(pt.X - outCenter.X, pt.Y - outCenter.Y, pt.Z - outCenter.Z);
                Vector3Wide.WriteSlot(recentered, inner, outHull.Points[b]);
            }
        }

        int faceCount = hullData.FaceStartIndices.Length();
        outHull.FaceToVertexIndicesStart = pool.take(faceCount, UnmanagedCodec.INT).Slice(0, faceCount);
        hullData.FaceStartIndices.CopyTo(0, outHull.FaceToVertexIndicesStart, 0, faceCount);
        int fviLen = hullData.FaceVertexIndices.Length();
        outHull.FaceVertexIndices = pool.take(fviLen, ConvexHull.HullVertexIndex.CODEC).Slice(0, fviLen);
        for (int i = 0; i < fviLen; ++i) {
            int vi = hullData.FaceVertexIndices.getInt(i);
            outHull.FaceVertexIndices.set(i, new ConvexHull.HullVertexIndex(vi >>> BundleIndexing.VectorShift, vi & BundleIndexing.VectorMask));
        }

        int faceBundles = BundleIndexing.GetBundleCount(faceCount);
        outHull.BoundingPlanes = new ConvexHull.HullBoundingPlanes[faceBundles];
        for (int i = 0; i < faceBundles; ++i) {
            outHull.BoundingPlanes[i] = new ConvexHull.HullBoundingPlanes();
            outHull.BoundingPlanes[i].Offset = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, -Float.MAX_VALUE);
        }

        Vector3 pivot = new Vector3(), vtx = new Vector3();
        for (int i = 0; i < faceCount; ++i) {
            Buffer<ConvexHull.HullVertexIndex> fvi = outHull.GetVertexIndicesForFace(i);
            Vector3 faceNormal = new Vector3();
            outHull.GetPoint(fvi.get(0), pivot);
            outHull.GetPoint(fvi.get(1), vtx);
            Vector3 prevOff = Vector3.subtract(vtx, pivot);
            for (int j = 2; j < fvi.Length(); ++j) {
                outHull.GetPoint(fvi.get(j), vtx);
                Vector3 off = Vector3.subtract(vtx, pivot);
                faceNormal.addInPlace(Vector3.Cross(prevOff, off));
                prevOff = off;
            }
            float len = faceNormal.Length();
            if (len > 1e-10f) faceNormal.scaleInPlace(1f / len);
            int bIdx = i >>> BundleIndexing.VectorShift;
            int iIdx = i & BundleIndexing.VectorMask;
            Vector3Wide.WriteSlot(faceNormal, iIdx, outHull.BoundingPlanes[bIdx].Normal);
            outHull.BoundingPlanes[bIdx].Offset = outHull.BoundingPlanes[bIdx].Offset.withLane(iIdx, Vector3.Dot(pivot, faceNormal));
        }
        return true;
    }

    /**
     * Creates a convex hull shape directly from a point cloud.
     */
    public static boolean CreateShape(Vector3[] points, BufferPool pool, Vector3 outCenter, ConvexHull outHull) {
        HullData data = ComputeHull(points, pool);
        try {
            return CreateShape(points, data, pool, outCenter, outHull);
        } finally {
            data.Dispose(pool);
        }
    }

    /**
     * Creates a transformed deep copy of a convex hull.
     */
    public static ConvexHull CreateTransformedCopy(ConvexHull source, Matrix3x3 transform, BufferPool pool) {
        ConvexHull target = new ConvexHull();
        target.Points = new Vector3Wide[source.Points.length];
        Matrix3x3Wide transformWide = new Matrix3x3Wide();
        Matrix3x3Wide.Broadcast(transform, transformWide);
        for (int i = 0; i < source.Points.length; ++i) {
            target.Points[i] = new Vector3Wide();
            Matrix3x3Wide.TransformWithoutOverlap(source.Points[i], transformWide, target.Points[i]);
        }

        Matrix3x3 inv = new Matrix3x3();
        Matrix3x3.Invert(transform, inv);
        Matrix3x3Wide invWide = new Matrix3x3Wide();
        Matrix3x3Wide.Broadcast(inv, invWide);
        target.BoundingPlanes = new ConvexHull.HullBoundingPlanes[source.BoundingPlanes.length];
        Vector3Wide nTmp = new Vector3Wide();
        for (int i = 0; i < source.BoundingPlanes.length; ++i) {
            target.BoundingPlanes[i] = new ConvexHull.HullBoundingPlanes();
            Matrix3x3Wide.TransformByTransposedWithoutOverlap(source.BoundingPlanes[i].Normal, invWide, nTmp);
            Vector3Wide.Normalize(nTmp, target.BoundingPlanes[i].Normal);
            target.BoundingPlanes[i].Offset = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, -Float.MAX_VALUE);
        }

        int faceCount = source.FaceToVertexIndicesStart.Length();
        target.FaceToVertexIndicesStart = pool.take(faceCount, UnmanagedCodec.INT).Slice(0, faceCount);
        source.FaceToVertexIndicesStart.CopyTo(0, target.FaceToVertexIndicesStart, 0, faceCount);
        int fviLen = source.FaceVertexIndices.Length();
        target.FaceVertexIndices = pool.take(fviLen, ConvexHull.HullVertexIndex.CODEC).Slice(0, fviLen);
        source.FaceVertexIndices.CopyTo(0, target.FaceVertexIndices, 0, fviLen);

        Vector3 pt = new Vector3(), norm = new Vector3();
        for (int fIdx = 0; fIdx < faceCount; ++fIdx) {
            ConvexHull.HullVertexIndex vIdx = source.FaceVertexIndices.get(source.FaceToVertexIndicesStart.getInt(fIdx));
            int bIdx = fIdx >>> BundleIndexing.VectorShift;
            int iIdx = fIdx & BundleIndexing.VectorMask;
            Vector3Wide.ReadSlot(target.Points[vIdx.BundleIndex], vIdx.InnerIndex, pt);
            Vector3Wide.ReadSlot(target.BoundingPlanes[bIdx].Normal, iIdx, norm);
            target.BoundingPlanes[bIdx].Offset = target.BoundingPlanes[bIdx].Offset.withLane(iIdx, Vector3.Dot(pt, norm));
        }
        return target;
    }

    /**
     * Stores references to the points composing one of a convex hull's faces.
     */
    public static final class HullFace {
        public Buffer<Integer> OriginalVertexMapping;
        public Buffer<Integer> VertexIndices;

        public int VertexCount() {
            return VertexIndices.Length();
        }

        public int get(int index) {
            return OriginalVertexMapping.getInt(VertexIndices.getInt(index));
        }
    }

    /**
     * Raw data representing a convex hull prior to runtime bundling.
     */
    public static final class HullData {
        public Buffer<Integer> OriginalVertexMapping = Buffer.empty(UnmanagedCodec.INT);
        public Buffer<Integer> FaceVertexIndices = Buffer.empty(UnmanagedCodec.INT);
        public Buffer<Integer> FaceStartIndices = Buffer.empty(UnmanagedCodec.INT);

        public HullFace GetFace(int faceIndex) {
            int start = FaceStartIndices.getInt(faceIndex);
            int next = faceIndex + 1;
            int end = next == FaceStartIndices.Length() ? FaceVertexIndices.Length() : FaceStartIndices.getInt(next);
            HullFace f = new HullFace();
            f.VertexIndices = FaceVertexIndices.Slice(start, end - start);
            f.OriginalVertexMapping = OriginalVertexMapping;
            return f;
        }

        public void Dispose(BufferPool pool) {
            if (OriginalVertexMapping.Allocated()) pool.returnBuffer(OriginalVertexMapping);
            if (FaceVertexIndices.Allocated()) pool.returnBuffer(FaceVertexIndices);
            if (FaceStartIndices.Allocated()) pool.returnBuffer(FaceStartIndices);
        }
    }

    /**
     * Undirected edge endpoints key.
     */
    public static final class EdgeEndpoints {
        public int A;
        public int B;

        public EdgeEndpoints(int a, int b) {
            this.A = a;
            this.B = b;
        }

        @Override
        public boolean equals(Object o) {
            if (!(o instanceof EdgeEndpoints e)) return false;
            return (A == e.A && B == e.B) || (A == e.B && B == e.A);
        }

        @Override
        public int hashCode() {
            return A ^ B;
        }

        @Override
        public String toString() {
            return "(" + A + ", " + B + ")";
        }
    }

    private record EarlyFace(QuickList<Integer> vertexIndices, Vector3 normal) {
            EarlyFace(Vector3 normal, QuickList<Integer> indices) {
                this(indices, new Vector3(normal));
            }
        }

    private record EdgeToTest(EdgeEndpoints endpoints, Vector3 faceNormal) {
            private EdgeToTest(EdgeEndpoints endpoints, Vector3 faceNormal) {
                this.endpoints = endpoints;
                this.faceNormal = new Vector3(faceNormal);
            }
        }
}
