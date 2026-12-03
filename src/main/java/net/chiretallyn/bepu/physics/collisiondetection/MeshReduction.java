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

import net.chiretallyn.bepu.physics.collidables.IHomogeneousCompoundShape;
import net.chiretallyn.bepu.physics.collidables.Shapes;
import net.chiretallyn.bepu.physics.collidables.Triangle;
import net.chiretallyn.bepu.utilities.*;
import net.chiretallyn.bepu.utilities.memory.BufferPool;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Performs mesh boundary smoothing to eliminate internal triangle-edge ghost collisions, then delegates to {@link NonconvexReduction}.
 * <p>Source: {@code BepuPhysics/CollisionDetection/MeshReduction.cs}</p>
 */
public final class MeshReduction implements CollisionBatcherContinuations.ICollisionTestContinuation {
    public static final int FaceCollisionFlag = 32768;
    public static final float MinimumDotForFaceCollision = 0.999999f;
    public final NonconvexReduction Inner = new NonconvexReduction();
    public Triangle[] Triangles;
    public boolean RequiresFlip;
    public Quaternion MeshOrientation = Quaternion.Identity();
    public BoundingBox QueryBounds = new BoundingBox();
    public IHomogeneousCompoundShape<Triangle, Triangle.TriangleWide> Mesh;

    private static void computeMeshSpaceContact(ContactManifold.ConvexContactManifold manifold,
                                                Matrix3x3 inverseMeshOrientation, boolean requiresFlip,
                                                Vector3[] outContact, Vector3[] outNormal) {
        int deepestIndex = 0;
        float deepestDepth = manifold.Contacts[0].Depth;
        for (int j = 1; j < manifold.Count; ++j) {
            float d = manifold.Contacts[j].Depth;
            if (deepestDepth < d) {
                deepestDepth = d;
                deepestIndex = j;
            }
        }
        Vector3 contact = manifold.Contacts[deepestIndex].Offset;
        if (requiresFlip) {
            outContact[0] = Matrix3x3.Transform(contact.subtract(manifold.OffsetB), inverseMeshOrientation);
            outNormal[0] = Matrix3x3.Transform(manifold.Normal.negate(), inverseMeshOrientation);
        } else {
            outContact[0] = Matrix3x3.Transform(contact, inverseMeshOrientation);
            outNormal[0] = Matrix3x3.Transform(manifold.Normal, inverseMeshOrientation);
        }
    }

    private static boolean shouldBlockNormal(TestTriangle t, Vector3 p, Vector3 n) {
        float d0 = (p.X - t.ax0) * t.nx0 + (p.Y - t.ay0) * t.ny0 + (p.Z - t.az0) * t.nz0;
        float d1 = (p.X - t.ax1) * t.nx1 + (p.Y - t.ay1) * t.ny1 + (p.Z - t.az1) * t.nz1;
        float d2 = (p.X - t.ax2) * t.nx2 + (p.Y - t.ay2) * t.ny2 + (p.Z - t.az2) * t.nz2;
        float d3 = (p.X - t.ax3) * t.nx3 + (p.Y - t.ay3) * t.ny3 + (p.Z - t.az3) * t.nz3;
        if (Math.abs(d0) <= t.distanceThreshold && d1 <= t.distanceThreshold && d2 <= t.distanceThreshold && d3 <= t.distanceThreshold) {
            float negThresh = t.distanceThreshold * -1e-2f;
            boolean onAB = d1 >= negThresh;
            boolean onBC = d2 >= negThresh;
            boolean onCA = d3 >= negThresh;
            float nd0 = t.nx0 * n.X + t.ny0 * n.Y + t.nz0 * n.Z;
            if (nd0 > -Triangle.TriangleWide.BackfaceNormalDotRejectionThreshold) return false;
            if (!onAB && !onBC && !onCA) return true;
            float nd1 = t.nx1 * n.X + t.ny1 * n.Y + t.nz1 * n.Z;
            float nd2 = t.nx2 * n.X + t.ny2 * n.Y + t.nz2 * n.Z;
            float nd3 = t.nx3 * n.X + t.ny3 * n.Y + t.nz3 * n.Z;
            float infEps = 1e-6f;
            if ((onAB && nd1 > infEps) || (onBC && nd2 > infEps) || (onCA && nd3 > infEps)) {
                float secEps = -1e-2f;
                return (!onAB || nd1 > secEps) && (!onBC || nd2 > secEps) && (!onCA || nd3 > secEps);
            }
        }
        return false;
    }

    private static void tryApplyBlockToTriangle(TestTriangle tri, NonconvexReduction.NonconvexReductionChild[] children,
                                                int start, Matrix3x3 meshOrientation, boolean requiresFlip) {
        if (!tri.blocked) return;
        ContactManifold.ConvexContactManifold manifold = children[start + tri.childIndex].Manifold;
        if (tri.forceDeletionOnBlock) {
            manifold.Count = 0;
        } else {
            boolean hasPos = false;
            for (int j = 0; j < manifold.Count; ++j) {
                if (manifold.Contacts[j].Depth > 0f) {
                    hasPos = true;
                    break;
                }
            }
            if (hasPos) {
                manifold.Normal = Matrix3x3.Transform(requiresFlip ? tri.correctedNormal : tri.correctedNormal.negate(), meshOrientation);
            } else {
                manifold.Count = 0;
            }
        }
    }

    public static void ReduceManifolds(Triangle[] continuationTriangles,
                                       NonconvexReduction.NonconvexReductionChild[] continuationChildren,
                                       int start, int count, boolean requiresFlip, BoundingBox queryBounds,
                                       Matrix3x3 meshOrientation, Matrix3x3 meshInverseOrientation,
                                       IHomogeneousCompoundShape<Triangle, Triangle.TriangleWide> mesh,
                                       Shapes shapes, BufferPool pool) {
        if (count > 1024 || count <= 0) return;
        Vector3[] cOut = new Vector3[1];
        Vector3[] nOut = new Vector3[1];
        final int bruteForceThreshold = 128;

        if (count < bruteForceThreshold || mesh == null) {
            TestTriangle[] activeTriangles = new TestTriangle[count];
            for (int i = 0; i < count; ++i) {
                activeTriangles[i] = new TestTriangle(continuationTriangles[start + i], i);
            }
            for (int i = 0; i < count; ++i) {
                NonconvexReduction.NonconvexReductionChild sourceChild = continuationChildren[start + i];
                if (sourceChild.Manifold.Count == 0) continue;
                boolean faceFlagUnset = (sourceChild.Manifold.Contacts[0].FeatureId & FaceCollisionFlag) == 0;
                if (faceFlagUnset) {
                    TestTriangle src = activeTriangles[i];
                    computeMeshSpaceContact(sourceChild.Manifold, meshInverseOrientation, requiresFlip, cOut, nOut);
                    for (int j = 0; j < count; ++j) {
                        TestTriangle dst = activeTriangles[j];
                        if (shouldBlockNormal(dst, cOut[0], nOut[0])) {
                            src.blocked = true;
                            src.correctedNormal = new Vector3(dst.nx0, dst.ny0, dst.nz0);
                            boolean correctInstead = !src.forceDeletionOnBlock || continuationChildren[start + dst.childIndex].Manifold.Count == 0;
                            src.forceDeletionOnBlock = !correctInstead;
                            dst.forceDeletionOnBlock = false;
                            break;
                        }
                    }
                } else {
                    for (int k = 0; k < sourceChild.Manifold.Count; ++k) {
                        sourceChild.Manifold.Contacts[k].FeatureId &= ~FaceCollisionFlag;
                    }
                }
            }
            for (int i = 0; i < count; ++i) {
                tryApplyBlockToTriangle(activeTriangles[i], continuationChildren, start, meshOrientation, requiresFlip);
            }
        } else {
            Vector3 span = queryBounds.Max.subtract(queryBounds.Min);
            float maxSpan = Math.max(span.X, Math.max(span.Y, span.Z));
            Vector3 expansion = new Vector3(maxSpan * 1e-4f, maxSpan * 1e-4f, maxSpan * 1e-4f);

            Map<Integer, TestTriangle> testTriangles = new HashMap<>(count * 2);
            List<TestTriangle> activeList = new ArrayList<>(count);
            for (int i = 0; i < count; ++i) {
                NonconvexReduction.NonconvexReductionChild child = continuationChildren[start + i];
                if (child.Manifold.Count > 0) {
                    int key = requiresFlip ? child.ChildIndexB : child.ChildIndexA;
                    TestTriangle tt = new TestTriangle(continuationTriangles[start + i], i);
                    testTriangles.put(key, tt);
                    activeList.add(tt);
                }
            }
            List<Integer> overlaps = new ArrayList<>();
            for (TestTriangle src : activeList) {
                NonconvexReduction.NonconvexReductionChild srcChild = continuationChildren[start + src.childIndex];
                if ((srcChild.Manifold.Contacts[0].FeatureId & FaceCollisionFlag) == 0) {
                    computeMeshSpaceContact(srcChild.Manifold, meshInverseOrientation, requiresFlip, cOut, nOut);
                    overlaps.clear();
                    mesh.FindLocalOverlaps(cOut[0].subtract(expansion), cOut[0].add(expansion), pool, shapes, idx -> {
                        overlaps.add(idx);
                        return true;
                    });
                    for (int triIdx : overlaps) {
                        TestTriangle dst = testTriangles.get(triIdx);
                        if (dst == null) {
                            Triangle t = mesh.GetLocalChild(triIdx);
                            dst = new TestTriangle(t, -1);
                            testTriangles.put(triIdx, dst);
                        }
                        if (shouldBlockNormal(dst, cOut[0], nOut[0])) {
                            src.blocked = true;
                            src.correctedNormal = new Vector3(dst.nx0, dst.ny0, dst.nz0);
                            boolean dstEmpty = dst.childIndex >= 0 && continuationChildren[start + dst.childIndex].Manifold.Count == 0;
                            boolean correctInstead = !src.forceDeletionOnBlock || dstEmpty;
                            src.forceDeletionOnBlock = !correctInstead;
                            dst.forceDeletionOnBlock = false;
                            break;
                        }
                    }
                } else {
                    for (int k = 0; k < srcChild.Manifold.Count; ++k) {
                        srcChild.Manifold.Contacts[k].FeatureId &= ~FaceCollisionFlag;
                    }
                }
            }
            for (TestTriangle src : activeList) {
                tryApplyBlockToTriangle(src, continuationChildren, start, meshOrientation, requiresFlip);
            }
        }
    }

    @Override
    public void Create(int childManifoldCount, BufferPool pool) {
        Inner.Create(childManifoldCount, pool);
    }

    @Override
    public <TCallbacks extends CollisionTaskRegistry.ICollisionCallbacks> void OnChildCompleted(
            CollisionBatcherContinuations.PairContinuation report,
            ContactManifold.ConvexContactManifold manifold,
            CollisionBatcher<TCallbacks> batcher) {
        Inner.OnChildCompleted(report, manifold, batcher);
    }

    @Override
    public <TCallbacks extends CollisionTaskRegistry.ICollisionCallbacks> void OnUntestedChildCompleted(
            CollisionBatcherContinuations.PairContinuation report,
            CollisionBatcher<TCallbacks> batcher) {
        Inner.OnUntestedChildCompleted(report, batcher);
    }

    @Override
    public <TCallbacks extends CollisionTaskRegistry.ICollisionCallbacks> boolean TryFlush(
            int pairId, CollisionBatcher<TCallbacks> batcher) {
        if (Inner.CompletedChildCount == Inner.ChildCount) {
            Matrix3x3 meshOri = Matrix3x3.CreateFromQuaternion(MeshOrientation);
            Matrix3x3 meshInvOri = Matrix3x3.Transpose(meshOri);
            ReduceManifolds(Triangles, Inner.Children, 0, Inner.ChildCount, RequiresFlip, QueryBounds,
                    meshOri, meshInvOri, Mesh, batcher.Shapes, batcher.Pool);
            Triangles = null;
            Inner.Flush(pairId, batcher);
            return true;
        }
        return false;
    }

    static final class TestTriangle {
        float ax0, ax1, ax2, ax3;
        float ay0, ay1, ay2, ay3;
        float az0, az1, az2, az3;
        float nx0, nx1, nx2, nx3;
        float ny0, ny1, ny2, ny3;
        float nz0, nz1, nz2, nz3;
        float distanceThreshold;
        int childIndex;
        boolean blocked;
        boolean forceDeletionOnBlock;
        Vector3 correctedNormal = Vector3.Zero();

        TestTriangle(Triangle tri, int sourceChildIndex) {
            Vector3 ab = tri.B.subtract(tri.A);
            Vector3 bc = tri.C.subtract(tri.B);
            Vector3 ca = tri.A.subtract(tri.C);
            distanceThreshold = 1e-3f * (float) Math.sqrt(Math.max(tri.A.LengthSquared() * 1e-4f, Math.max(ab.LengthSquared(), ca.LengthSquared())));
            Vector3 n = Vector3.Cross(ab, ca);
            Vector3 eAB = Vector3.Cross(n, ab);
            Vector3 eBC = Vector3.Cross(n, bc);
            Vector3 eCA = Vector3.Cross(n, ca);

            float inv0 = invLen(n), inv1 = invLen(eAB), inv2 = invLen(eBC), inv3 = invLen(eCA);
            nx0 = n.X * inv0;
            ny0 = n.Y * inv0;
            nz0 = n.Z * inv0;
            nx1 = eAB.X * inv1;
            ny1 = eAB.Y * inv1;
            nz1 = eAB.Z * inv1;
            nx2 = eBC.X * inv2;
            ny2 = eBC.Y * inv2;
            nz2 = eBC.Z * inv2;
            nx3 = eCA.X * inv3;
            ny3 = eCA.Y * inv3;
            nz3 = eCA.Z * inv3;

            ax0 = tri.A.X;
            ay0 = tri.A.Y;
            az0 = tri.A.Z;
            ax1 = tri.A.X;
            ay1 = tri.A.Y;
            az1 = tri.A.Z;
            ax2 = tri.B.X;
            ay2 = tri.B.Y;
            az2 = tri.B.Z;
            ax3 = tri.C.X;
            ay3 = tri.C.Y;
            az3 = tri.C.Z;

            childIndex = sourceChildIndex;
            blocked = false;
            forceDeletionOnBlock = true;
        }

        private static float invLen(Vector3 v) {
            float l2 = v.LengthSquared();
            return l2 > 1e-24f ? (float) (1.0 / Math.sqrt(l2)) : 0f;
        }
    }
}
