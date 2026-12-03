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
import net.chiretallyn.bepu.utilities.memory.BufferPool;

import java.util.ArrayList;
import java.util.List;

/**
 * Reduces multiple child convex contact manifolds from compound/mesh pairs into a single convex or up-to-4-contact nonconvex manifold.
 * <p>Source: {@code BepuPhysics/CollisionDetection/NonconvexReduction.cs}</p>
 */
public final class NonconvexReduction implements CollisionBatcherContinuations.ICollisionTestContinuation {

    public int ChildCount;
    public int CompletedChildCount;
    public NonconvexReductionChild[] Children;

    private static void addContact(NonconvexReductionChild child, int contactIndexInChild,
                                   ContactManifold.NonconvexContactManifold targetManifold) {
        ContactManifold.ConvexContact c = child.Manifold.Contacts[contactIndexInChild];
        int featureId = c.FeatureId ^ ((child.ChildIndexA << 8) ^ (child.ChildIndexB << 16));
        targetManifold.Add(c.Offset, child.Manifold.Normal, c.Depth, featureId);
    }

    private static float computeDistinctiveness(ContactManifold.ConvexContact candidate, Vector3 contactNormal,
                                                ContactManifold.Contact reducedContact,
                                                float distanceSquaredInterpolationMin,
                                                float inverseDistanceSquaredInterpolationSpan,
                                                float depthScale) {
        float normalDot = Vector3.Dot(contactNormal, reducedContact.Normal);
        float normalDistinctiveness = (normalDot - 0.99999f) * (1f / -0.99999f);
        float offsetDistinctiveness = (reducedContact.Offset.subtract(candidate.Offset).LengthSquared() - distanceSquaredInterpolationMin)
                * inverseDistanceSquaredInterpolationSpan;
        float combined = normalDistinctiveness * offsetDistinctiveness;
        float d = Math.max(Math.max(offsetDistinctiveness, normalDistinctiveness), combined);
        if (d <= 0f) return 0f;
        float depthMult = Math.max(0.01f, 1f + candidate.Depth * depthScale);
        return d * depthMult;
    }

    @Override
    public void Create(int childManifoldCount, BufferPool pool) {
        this.ChildCount = childManifoldCount;
        this.CompletedChildCount = 0;
        this.Children = new NonconvexReductionChild[childManifoldCount];
        for (int i = 0; i < childManifoldCount; ++i) {
            this.Children[i] = new NonconvexReductionChild();
        }
    }

    private void chooseMostDistinct(ContactManifold.NonconvexContactManifold manifold) {
        Vector3 extentAxis = new Vector3(0.280454652f, 0.55873544499f, 0.7804869574f);
        float minimumExtent = Float.MAX_VALUE;
        Vector3 minimumExtentPos = Vector3.Zero();
        for (int i = 0; i < ChildCount; ++i) {
            NonconvexReductionChild child = Children[i];
            for (int j = 0; j < child.Manifold.Count; ++j) {
                Vector3 pos = child.Manifold.Contacts[j].Offset;
                float extent = Vector3.Dot(pos, extentAxis);
                if (extent < minimumExtent) {
                    minimumExtent = extent;
                    minimumExtentPos = pos;
                }
            }
        }
        float maxDistSq = 0f;
        for (int i = 0; i < ChildCount; ++i) {
            NonconvexReductionChild child = Children[i];
            for (int j = 0; j < child.Manifold.Count; ++j) {
                float dSq = child.Manifold.Contacts[j].Offset.subtract(minimumExtentPos).LengthSquared();
                if (dSq > maxDistSq) maxDistSq = dSq;
            }
        }
        float maxDist = (float) Math.sqrt(maxDistSq);
        float initialBestScore = -Float.MAX_VALUE;
        int initialBestIndex = 0;
        List<RemainingCandidate> remaining = new ArrayList<>(ChildCount * 4);
        float extremityScale = maxDist * 5e-3f;
        for (int ci = 0; ci < ChildCount; ++ci) {
            NonconvexReductionChild child = Children[ci];
            for (int j = 0; j < child.Manifold.Count; ++j) {
                ContactManifold.ConvexContact c = child.Manifold.Contacts[j];
                float score = c.Depth >= 0f
                        ? c.Depth + (Vector3.Dot(c.Offset, extentAxis) - minimumExtent) * extremityScale
                        : c.Depth;
                if (score > initialBestScore) {
                    initialBestScore = score;
                    initialBestIndex = remaining.size();
                }
                RemainingCandidate rc = new RemainingCandidate();
                rc.childIndex = ci;
                rc.contactIndex = j;
                rc.distinctiveness = Float.MAX_VALUE;
                remaining.add(rc);
            }
        }
        RemainingCandidate first = remaining.remove(initialBestIndex);
        addContact(Children[first.childIndex], first.contactIndex, manifold);

        float distSqMin = maxDistSq * (1e-3f * 1e-3f);
        float invDistSqSpan = maxDistSq > 1e-12f ? (1f / maxDistSq) : 1e12f;
        float depthScale = maxDist > 1e-6f ? (400f / maxDist) : 400f;

        while (!remaining.isEmpty() && manifold.Count < ContactManifold.NonconvexContactManifold.MaximumContactCount) {
            ContactManifold.Contact lastContact = manifold.Contacts[manifold.Count - 1];
            float bestScore = -1f;
            int bestIdx = -1;
            for (int i = 0; i < remaining.size(); ++i) {
                RemainingCandidate rc = remaining.get(i);
                ContactManifold.ConvexContactManifold cm = Children[rc.childIndex].Manifold;
                ContactManifold.ConvexContact cc = cm.Contacts[rc.contactIndex];
                float dist = computeDistinctiveness(cc, cm.Normal, lastContact, distSqMin, invDistSqSpan, depthScale);
                if (dist <= 0f) {
                    int last = remaining.size() - 1;
                    remaining.set(i, remaining.get(last));
                    remaining.remove(last);
                    --i;
                } else {
                    if (dist < rc.distinctiveness) rc.distinctiveness = dist;
                    if (rc.distinctiveness > bestScore) {
                        bestScore = rc.distinctiveness;
                        bestIdx = i;
                    }
                }
            }
            if (bestIdx >= 0) {
                RemainingCandidate chosen = remaining.get(bestIdx);
                int last = remaining.size() - 1;
                remaining.set(bestIdx, remaining.get(last));
                remaining.remove(last);
                addContact(Children[chosen.childIndex], chosen.contactIndex, manifold);
            }
        }
    }

    public <TCallbacks extends CollisionTaskRegistry.ICollisionCallbacks> void Flush(
            int pairId, CollisionBatcher<TCallbacks> batcher) {
        if (ChildCount != CompletedChildCount) return;
        int populatedChildManifolds = 0;
        int samplePopulatedChildIndex = 0;
        int totalContactCount = 0;
        for (int i = 0; i < ChildCount; ++i) {
            NonconvexReductionChild child = Children[i];
            int cnt = child.Manifold.Count;
            if (cnt > 0) {
                totalContactCount += cnt;
                ++populatedChildManifolds;
                samplePopulatedChildIndex = i;
                for (int j = 0; j < cnt; ++j) {
                    child.Manifold.Contacts[j].Offset = child.Manifold.Contacts[j].Offset.add(child.OffsetA);
                }
            }
        }
        NonconvexReductionChild sampleChild = Children[samplePopulatedChildIndex];
        if (populatedChildManifolds > 1) {
            ContactManifold.NonconvexContactManifold reduced = new ContactManifold.NonconvexContactManifold();
            if (totalContactCount <= ContactManifold.NonconvexContactManifold.MaximumContactCount) {
                for (int i = 0; i < ChildCount; ++i) {
                    NonconvexReductionChild child = Children[i];
                    for (int j = 0; j < child.Manifold.Count; ++j) {
                        addContact(child, j, reduced);
                    }
                }
            } else {
                chooseMostDistinct(reduced);
            }
            reduced.OffsetB = sampleChild.Manifold.OffsetB.subtract(sampleChild.OffsetB).add(sampleChild.OffsetA);
            batcher.Callbacks.OnPairCompleted(pairId, reduced);
        } else {
            sampleChild.Manifold.OffsetB = sampleChild.Manifold.OffsetB.subtract(sampleChild.OffsetB).add(sampleChild.OffsetA);
            batcher.Callbacks.OnPairCompleted(pairId, sampleChild.Manifold);
        }
        Children = null;
        ChildCount = 0;
        CompletedChildCount = 0;
    }

    @Override
    public <TCallbacks extends CollisionTaskRegistry.ICollisionCallbacks> void OnChildCompleted(
            CollisionBatcherContinuations.PairContinuation report,
            ContactManifold.ConvexContactManifold manifold,
            CollisionBatcher<TCallbacks> batcher) {
        Children[report.ChildIndex()].Manifold = manifold.copy();
        ++CompletedChildCount;
    }

    @Override
    public <TCallbacks extends CollisionTaskRegistry.ICollisionCallbacks> void OnUntestedChildCompleted(
            CollisionBatcherContinuations.PairContinuation report,
            CollisionBatcher<TCallbacks> batcher) {
        Children[report.ChildIndex()].Manifold.Count = 0;
        ++CompletedChildCount;
    }

    @Override
    public <TCallbacks extends CollisionTaskRegistry.ICollisionCallbacks> boolean TryFlush(
            int pairId, CollisionBatcher<TCallbacks> batcher) {
        if (CompletedChildCount == ChildCount) {
            Flush(pairId, batcher);
            return true;
        }
        return false;
    }

    public static final class NonconvexReductionChild {
        public ContactManifold.ConvexContactManifold Manifold = new ContactManifold.ConvexContactManifold();
        public Vector3 OffsetA = Vector3.Zero();
        public int ChildIndexA;
        public Vector3 OffsetB = Vector3.Zero();
        public int ChildIndexB;
    }

    private static final class RemainingCandidate {
        int childIndex;
        int contactIndex;
        float distinctiveness;
    }
}
