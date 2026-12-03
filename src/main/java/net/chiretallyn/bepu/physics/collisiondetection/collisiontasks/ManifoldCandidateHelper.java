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
import jdk.incubator.vector.IntVector;
import jdk.incubator.vector.VectorMask;
import net.chiretallyn.bepu.physics.collisiondetection.ConvexContactManifoldWide;
import net.chiretallyn.bepu.utilities.*;

/**
 * SIMD and scalar helpers for accumulating clipped 2D contact candidates and reducing them to at most 4 best contacts.
 * <p>Source: {@code BepuPhysics/CollisionDetection/CollisionTasks/ManifoldCandidateHelper.cs}</p>
 */
public final class ManifoldCandidateHelper {
    private ManifoldCandidateHelper() {
    }

    public static ManifoldCandidate[] createArray(int size) {
        ManifoldCandidate[] arr = new ManifoldCandidate[size];
        for (int i = 0; i < size; ++i) arr[i] = new ManifoldCandidate();
        return arr;
    }

    public static IntVector AddCandidate(ManifoldCandidate[] candidates, IntVector count,
                                         ManifoldCandidate candidate, IntVector newContactExists, int pairCount) {
        int[] cntArr = count.toArray();
        for (int i = 0; i < pairCount; ++i) {
            if (newContactExists.lane(i) < 0) {
                int targetIndex = cntArr[i];
                if (targetIndex < candidates.length) {
                    ManifoldCandidate target = candidates[targetIndex];
                    target.X = target.X.withLane(i, candidate.X.lane(i));
                    target.Y = target.Y.withLane(i, candidate.Y.lane(i));
                    target.FeatureId = target.FeatureId.withLane(i, candidate.FeatureId.lane(i));
                    cntArr[i] = targetIndex + 1;
                }
            }
        }
        return IntVector.fromArray(BepuSimd.INT_SPECIES, cntArr, 0);
    }

    public static IntVector AddCandidateWithDepth(ManifoldCandidate[] candidates, IntVector count,
                                                  ManifoldCandidate candidate, IntVector newContactExists, int pairCount) {
        int[] cntArr = count.toArray();
        for (int i = 0; i < pairCount; ++i) {
            if (newContactExists.lane(i) < 0) {
                int targetIndex = cntArr[i];
                if (targetIndex < candidates.length) {
                    ManifoldCandidate target = candidates[targetIndex];
                    target.X = target.X.withLane(i, candidate.X.lane(i));
                    target.Y = target.Y.withLane(i, candidate.Y.lane(i));
                    target.Depth = target.Depth.withLane(i, candidate.Depth.lane(i));
                    target.FeatureId = target.FeatureId.withLane(i, candidate.FeatureId.lane(i));
                    cntArr[i] = targetIndex + 1;
                }
            }
        }
        return IntVector.fromArray(BepuSimd.INT_SPECIES, cntArr, 0);
    }

    private static void conditionalSelect(VectorMask<Float> useA, ManifoldCandidate a, ManifoldCandidate b, ManifoldCandidate out) {
        VectorMask<Integer> useAI = BepuSimd.toIntMask(BepuSimd.fromFloatMask(useA));
        out.X = b.X.blend(a.X, useA);
        out.Y = b.Y.blend(a.Y, useA);
        out.Depth = b.Depth.blend(a.Depth, useA);
        out.FeatureId = b.FeatureId.blend(a.FeatureId, useAI);
    }

    private static VectorMask<Float> candidateExists(ManifoldCandidate c, FloatVector minDepth, IntVector maskedCount, int i) {
        VectorMask<Integer> inCount = IntVector.broadcast(BepuSimd.INT_SPECIES, i).lt(maskedCount);
        return c.Depth.compare(jdk.incubator.vector.VectorOperators.GT, minDepth).and(BepuSimd.toFloatMask(BepuSimd.fromIntMask(inCount)));
    }

    private static int squishMaxCount(IntVector rawCount, int pairCount, int maxCandidateCount, IntVector[] maskedOut) {
        int[] arr = rawCount.toArray();
        int actualMax = 0;
        for (int i = 0; i < arr.length; ++i) {
            if (i >= pairCount) arr[i] = 0;
            else if (arr[i] > actualMax) actualMax = arr[i];
        }
        maskedOut[0] = IntVector.fromArray(BepuSimd.INT_SPECIES, arr, 0);
        return Math.min(maxCandidateCount, actualMax);
    }

    private static void internalReduce(ManifoldCandidate[] candidates, int maxCandidateCount,
                                       FloatVector epsilonScale, FloatVector minimumDepth, IntVector maskedContactCount,
                                       ReducedContacts out) {
        if (maxCandidateCount <= 0) {
            out.Contact0Exists = BepuSimd.ZERO_I;
            out.Contact1Exists = BepuSimd.ZERO_I;
            out.Contact2Exists = BepuSimd.ZERO_I;
            out.Contact3Exists = BepuSimd.ZERO_I;
            return;
        }
        FloatVector negMax = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, -Float.MAX_VALUE);
        FloatVector bestScore = negMax;
        for (int i = 0; i < maxCandidateCount; ++i) {
            ManifoldCandidate c = candidates[i];
            VectorMask<Float> exists = candidateExists(c, minimumDepth, maskedContactCount, i);
            FloatVector extremity = c.X.mul(0.7946897654f).add(c.Y.mul(0.60701579614f)).abs();
            FloatVector score = c.Depth.add(BepuSimd.ZERO_F.blend(extremity.mul(1e-2f), c.Depth.compare(jdk.incubator.vector.VectorOperators.GE, BepuSimd.ZERO_F)));
            VectorMask<Float> best = exists.and(score.compare(jdk.incubator.vector.VectorOperators.GT, bestScore));
            conditionalSelect(best, c, out.Contact0, out.Contact0);
            bestScore = bestScore.blend(score, best);
        }
        out.Contact0Exists = BepuSimd.fromFloatMask(bestScore.compare(jdk.incubator.vector.VectorOperators.GT, negMax));

        FloatVector maxDistSq = BepuSimd.ZERO_F;
        for (int i = 0; i < maxCandidateCount; ++i) {
            ManifoldCandidate c = candidates[i];
            FloatVector ox = c.X.sub(out.Contact0.X);
            FloatVector oy = c.Y.sub(out.Contact0.Y);
            FloatVector d2 = ox.mul(ox).add(oy.mul(oy));
            VectorMask<Float> exists = candidateExists(c, minimumDepth, maskedContactCount, i);
            VectorMask<Float> best = exists.and(d2.compare(jdk.incubator.vector.VectorOperators.GT, maxDistSq));
            maxDistSq = maxDistSq.blend(d2, best);
            conditionalSelect(best, c, out.Contact1, out.Contact1);
        }
        out.Contact1Exists = BepuSimd.fromFloatMask(maxDistSq.compare(jdk.incubator.vector.VectorOperators.GT, epsilonScale.mul(epsilonScale).mul(1e-6f)));

        FloatVector edgeX = out.Contact1.X.sub(out.Contact0.X);
        FloatVector edgeY = out.Contact1.Y.sub(out.Contact0.Y);
        FloatVector minSignedArea = BepuSimd.ZERO_F;
        FloatVector maxSignedArea = BepuSimd.ZERO_F;
        for (int i = 0; i < maxCandidateCount; ++i) {
            ManifoldCandidate c = candidates[i];
            FloatVector ox = c.X.sub(out.Contact0.X);
            FloatVector oy = c.Y.sub(out.Contact0.Y);
            FloatVector area = ox.mul(edgeY).sub(oy.mul(edgeX));
            area = area.blend(area.mul(0.25f), c.Depth.lt(BepuSimd.ZERO_F));
            VectorMask<Float> exists = candidateExists(c, minimumDepth, maskedContactCount, i);
            VectorMask<Float> isMin = exists.and(area.lt(minSignedArea));
            minSignedArea = minSignedArea.blend(area, isMin);
            conditionalSelect(isMin, c, out.Contact2, out.Contact2);
            VectorMask<Float> isMax = exists.and(area.compare(jdk.incubator.vector.VectorOperators.GT, maxSignedArea));
            maxSignedArea = maxSignedArea.blend(area, isMax);
            conditionalSelect(isMax, c, out.Contact3, out.Contact3);
        }
        FloatVector areaEps = maxDistSq.mul(maxDistSq).mul(1e-6f);
        out.Contact2Exists = BepuSimd.fromFloatMask(minSignedArea.mul(minSignedArea).compare(jdk.incubator.vector.VectorOperators.GT, areaEps));
        out.Contact3Exists = BepuSimd.fromFloatMask(maxSignedArea.mul(maxSignedArea).compare(jdk.incubator.vector.VectorOperators.GT, areaEps));
    }

    public static void Reduce(ManifoldCandidate[] candidates, IntVector rawContactCount, int maxCandidateCount,
                              Vector3Wide faceNormalA, FloatVector inverseFaceNormalDotNormal,
                              Vector3Wide faceCenterBToFaceCenterA, Vector3Wide tangentBX, Vector3Wide tangentBY,
                              FloatVector epsilonScale, FloatVector minimumDepth, int pairCount, ReducedContacts out) {
        IntVector[] maskedOut = new IntVector[1];
        maxCandidateCount = squishMaxCount(rawContactCount, pairCount, maxCandidateCount, maskedOut);
        Vector3Wide dotAxis = new Vector3Wide();
        Vector3Wide.Scale(faceNormalA, inverseFaceNormalDotNormal, dotAxis);
        FloatVector negBaseDot = Vector3Wide.Dot(faceCenterBToFaceCenterA, dotAxis);
        FloatVector xDot = Vector3Wide.Dot(tangentBX, dotAxis);
        FloatVector yDot = Vector3Wide.Dot(tangentBY, dotAxis);
        for (int i = 0; i < maxCandidateCount; ++i) {
            ManifoldCandidate c = candidates[i];
            c.Depth = c.X.mul(xDot).add(c.Y.mul(yDot)).sub(negBaseDot);
        }
        internalReduce(candidates, maxCandidateCount, epsilonScale, minimumDepth, maskedOut[0], out);
    }

    public static void ReduceWithoutComputingDepths(ManifoldCandidate[] candidates, IntVector rawContactCount, int maxCandidateCount,
                                                    FloatVector epsilonScale, FloatVector minimumDepth, int pairCount, ReducedContacts out) {
        IntVector[] maskedOut = new IntVector[1];
        maxCandidateCount = squishMaxCount(rawContactCount, pairCount, maxCandidateCount, maskedOut);
        internalReduce(candidates, maxCandidateCount, epsilonScale, minimumDepth, maskedOut[0], out);
    }

    private static void placeCandidateInSlot(ManifoldCandidateScalar candidate, int contactIndex,
                                             Vector3 faceCenterB, Vector3 faceBX, Vector3 faceBY, float depth,
                                             Matrix3x3 rotationToWorld, Vector3 worldOffsetB, int slotIndex,
                                             ConvexContactManifoldWide.Convex4ContactManifoldWide manifoldWide) {
        Vector3 localPos = faceBX.scale(candidate.X).add(faceBY.scale(candidate.Y)).add(faceCenterB);
        Vector3 pos = Matrix3x3.Transform(localPos, rotationToWorld).add(worldOffsetB);
        switch (contactIndex) {
            case 0 -> {
                manifoldWide.OffsetA0.X = manifoldWide.OffsetA0.X.withLane(slotIndex, pos.X);
                manifoldWide.OffsetA0.Y = manifoldWide.OffsetA0.Y.withLane(slotIndex, pos.Y);
                manifoldWide.OffsetA0.Z = manifoldWide.OffsetA0.Z.withLane(slotIndex, pos.Z);
                manifoldWide.Depth0 = manifoldWide.Depth0.withLane(slotIndex, depth);
                manifoldWide.FeatureId0 = manifoldWide.FeatureId0.withLane(slotIndex, candidate.FeatureId);
                manifoldWide.Contact0Exists = manifoldWide.Contact0Exists.withLane(slotIndex, -1);
            }
            case 1 -> {
                manifoldWide.OffsetA1.X = manifoldWide.OffsetA1.X.withLane(slotIndex, pos.X);
                manifoldWide.OffsetA1.Y = manifoldWide.OffsetA1.Y.withLane(slotIndex, pos.Y);
                manifoldWide.OffsetA1.Z = manifoldWide.OffsetA1.Z.withLane(slotIndex, pos.Z);
                manifoldWide.Depth1 = manifoldWide.Depth1.withLane(slotIndex, depth);
                manifoldWide.FeatureId1 = manifoldWide.FeatureId1.withLane(slotIndex, candidate.FeatureId);
                manifoldWide.Contact1Exists = manifoldWide.Contact1Exists.withLane(slotIndex, -1);
            }
            case 2 -> {
                manifoldWide.OffsetA2.X = manifoldWide.OffsetA2.X.withLane(slotIndex, pos.X);
                manifoldWide.OffsetA2.Y = manifoldWide.OffsetA2.Y.withLane(slotIndex, pos.Y);
                manifoldWide.OffsetA2.Z = manifoldWide.OffsetA2.Z.withLane(slotIndex, pos.Z);
                manifoldWide.Depth2 = manifoldWide.Depth2.withLane(slotIndex, depth);
                manifoldWide.FeatureId2 = manifoldWide.FeatureId2.withLane(slotIndex, candidate.FeatureId);
                manifoldWide.Contact2Exists = manifoldWide.Contact2Exists.withLane(slotIndex, -1);
            }
            case 3 -> {
                manifoldWide.OffsetA3.X = manifoldWide.OffsetA3.X.withLane(slotIndex, pos.X);
                manifoldWide.OffsetA3.Y = manifoldWide.OffsetA3.Y.withLane(slotIndex, pos.Y);
                manifoldWide.OffsetA3.Z = manifoldWide.OffsetA3.Z.withLane(slotIndex, pos.Z);
                manifoldWide.Depth3 = manifoldWide.Depth3.withLane(slotIndex, depth);
                manifoldWide.FeatureId3 = manifoldWide.FeatureId3.withLane(slotIndex, candidate.FeatureId);
                manifoldWide.Contact3Exists = manifoldWide.Contact3Exists.withLane(slotIndex, -1);
            }
        }
    }

    public static void ReduceScalar(ManifoldCandidateScalar[] candidates, int candidateCount,
                                    Vector3 faceNormalA, float inverseFaceNormalADotLocalNormal,
                                    Vector3 faceCenterA, Vector3 faceCenterB, Vector3 tangentBX, Vector3 tangentBY,
                                    float epsilonScale, float minimumDepth, Matrix3x3 rotationToWorld, Vector3 worldOffsetB,
                                    int slotIndex, ConvexContactManifoldWide.Convex4ContactManifoldWide manifoldWide) {
        if (candidateCount <= 0) return;
        Vector3 dotAxis = faceNormalA.scale(inverseFaceNormalADotLocalNormal);
        float baseDot = Vector3.Dot(faceCenterB.subtract(faceCenterA), dotAxis);
        float xDot = Vector3.Dot(tangentBX, dotAxis);
        float yDot = Vector3.Dot(tangentBY, dotAxis);
        float[] depths = new float[candidateCount];
        for (int i = candidateCount - 1; i >= 0; --i) {
            ManifoldCandidateScalar c = candidates[i];
            float d = baseDot + c.X * xDot + c.Y * yDot;
            depths[i] = d;
            if (d < minimumDepth) {
                int last = candidateCount - 1;
                if (i < last) {
                    candidates[i] = candidates[last];
                    depths[i] = depths[last];
                }
                --candidateCount;
            }
        }
        if (candidateCount == 0) return;
        if (candidateCount <= 4) {
            for (int i = 0; i < candidateCount; ++i) {
                placeCandidateInSlot(candidates[i], i, faceCenterB, tangentBX, tangentBY, depths[i], rotationToWorld, worldOffsetB, slotIndex, manifoldWide);
            }
            return;
        }
        float bestScore0 = -Float.MAX_VALUE;
        int bestIdx0 = 0;
        float extX = 0.7946897654f * epsilonScale * 1e-2f;
        float extY = 0.60701579614f * epsilonScale * 1e-2f;
        for (int i = 0; i < candidateCount; ++i) {
            float score = depths[i];
            if (score >= 0f) score += Math.abs(candidates[i].X * extX + candidates[i].Y * extY);
            if (score > bestScore0) {
                bestScore0 = score;
                bestIdx0 = i;
            }
        }
        ManifoldCandidateScalar c0 = candidates[bestIdx0];
        placeCandidateInSlot(c0, 0, faceCenterB, tangentBX, tangentBY, depths[bestIdx0], rotationToWorld, worldOffsetB, slotIndex, manifoldWide);
        int last = candidateCount - 1;
        if (bestIdx0 < last) {
            candidates[bestIdx0] = candidates[last];
            depths[bestIdx0] = depths[last];
        }
        --candidateCount;

        float maxD2 = -1f;
        int bestIdx1 = 0;
        for (int i = 0; i < candidateCount; ++i) {
            float ox = candidates[i].X - c0.X, oy = candidates[i].Y - c0.Y;
            float d2 = ox * ox + oy * oy;
            if (d2 > maxD2) {
                maxD2 = d2;
                bestIdx1 = i;
            }
        }
        if (maxD2 < 1e-6f * epsilonScale * epsilonScale) return;
        ManifoldCandidateScalar c1 = candidates[bestIdx1];
        placeCandidateInSlot(c1, 1, faceCenterB, tangentBX, tangentBY, depths[bestIdx1], rotationToWorld, worldOffsetB, slotIndex, manifoldWide);
        last = candidateCount - 1;
        if (bestIdx1 < last) {
            candidates[bestIdx1] = candidates[last];
            depths[bestIdx1] = depths[last];
        }
        --candidateCount;

        float edgeX = c1.X - c0.X, edgeY = c1.Y - c0.Y;
        float minArea = 0f, maxArea = 0f;
        int bestIdx2 = 0, bestIdx3 = 0;
        for (int i = 0; i < candidateCount; ++i) {
            float ox = candidates[i].X - c0.X, oy = candidates[i].Y - c0.Y;
            float area = ox * edgeY - oy * edgeX;
            if (depths[i] < 0f) area *= 0.25f;
            if (area < minArea) {
                minArea = area;
                bestIdx2 = i;
            }
            if (area > maxArea) {
                maxArea = area;
                bestIdx3 = i;
            }
        }
        float areaEps = maxD2 * maxD2 * 1e-6f;
        if (minArea * minArea > areaEps) {
            placeCandidateInSlot(candidates[bestIdx2], 2, faceCenterB, tangentBX, tangentBY, depths[bestIdx2], rotationToWorld, worldOffsetB, slotIndex, manifoldWide);
        }
        if (maxArea * maxArea > areaEps) {
            placeCandidateInSlot(candidates[bestIdx3], 3, faceCenterB, tangentBX, tangentBY, depths[bestIdx3], rotationToWorld, worldOffsetB, slotIndex, manifoldWide);
        }
    }

    public static final class ManifoldCandidateScalar {
        public float X;
        public float Y;
        public int FeatureId;

        public ManifoldCandidateScalar() {
        }

        public ManifoldCandidateScalar(float x, float y, int featureId) {
            this.X = x;
            this.Y = y;
            this.FeatureId = featureId;
        }
    }

    public static final class ManifoldCandidate {
        public FloatVector X = BepuSimd.ZERO_F;
        public FloatVector Y = BepuSimd.ZERO_F;
        public FloatVector Depth = BepuSimd.ZERO_F;
        public IntVector FeatureId = BepuSimd.ZERO_I;

        public void copyFrom(ManifoldCandidate o) {
            this.X = o.X;
            this.Y = o.Y;
            this.Depth = o.Depth;
            this.FeatureId = o.FeatureId;
        }
    }

    public static final class ReducedContacts {
        public final ManifoldCandidate Contact0 = new ManifoldCandidate();
        public final ManifoldCandidate Contact1 = new ManifoldCandidate();
        public final ManifoldCandidate Contact2 = new ManifoldCandidate();
        public final ManifoldCandidate Contact3 = new ManifoldCandidate();
        public IntVector Contact0Exists = BepuSimd.ZERO_I;
        public IntVector Contact1Exists = BepuSimd.ZERO_I;
        public IntVector Contact2Exists = BepuSimd.ZERO_I;
        public IntVector Contact3Exists = BepuSimd.ZERO_I;
    }
}
