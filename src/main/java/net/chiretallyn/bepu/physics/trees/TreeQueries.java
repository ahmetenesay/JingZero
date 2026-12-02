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
package net.chiretallyn.bepu.physics.trees;

import net.chiretallyn.bepu.utilities.BepuEmbreeAccelerator;
import net.chiretallyn.bepu.utilities.BoundingBox;
import net.chiretallyn.bepu.utilities.IForEachRef.IBreakableForEach;
import net.chiretallyn.bepu.utilities.IThreadDispatcher;
import net.chiretallyn.bepu.utilities.Vector3;
import net.chiretallyn.bepu.utilities.collections.QuickList;
import net.chiretallyn.bepu.utilities.memory.Buffer;
import net.chiretallyn.bepu.utilities.memory.BufferPool;
import net.chiretallyn.bepu.utilities.memory.UnmanagedCodec;
import net.chiretallyn.bepu.utilities.taskscheduling.Task;
import net.chiretallyn.bepu.utilities.taskscheduling.TaskStack;
import net.chiretallyn.jing_zero.world.spatial.EmbreeWorldAccelerator;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Companion query implementations for {@link Tree}:
 * {@code Tree_RayCast.cs}, {@code Tree_Sweep.cs}, {@code Tree_VolumeQuery.cs},
 * {@code Tree_SelfQueries.cs}, {@code Tree_SelfQueriesMT.cs},
 * {@code Tree_IntertreeQueries.cs}, and {@code Tree_IntertreeQueriesMT.cs}.
 * <p>
 * Integrates JingZero's native Intel Embree 4 {@link BepuEmbreeAccelerator} as the default
 * fast path for raycast early-out/closest-leaf tightening, volume overlap queries, self-overlap
 * broadphase ({@code rtcCollide}), and inter-tree overlap queries, while preserving 100% 1:1
 * BEPU BVH traversal as exact fallback and for small trees.
 * </p>
 */
final class TreeQueries {

    private static final int EMBREE_VOLUME_THRESHOLD = 32;
    private static final int EMBREE_SELF_OVERLAP_THRESHOLD = 64;
    private static final int EMBREE_INTERTREE_THRESHOLD = 32;
    private static final int EMBREE_RAYCAST_THRESHOLD = 32;

    private TreeQueries() {
    }

    // =========================================================================
    // RayCast (Tree_RayCast.cs)
    // =========================================================================

    static boolean intersects(float minX, float minY, float minZ, float maxX, float maxY, float maxZ, TreeRay ray, float[] outT) {
        float t0x = minX * ray.InverseDirection.X - ray.OriginOverDirection.X;
        float t0y = minY * ray.InverseDirection.Y - ray.OriginOverDirection.Y;
        float t0z = minZ * ray.InverseDirection.Z - ray.OriginOverDirection.Z;
        float t1x = maxX * ray.InverseDirection.X - ray.OriginOverDirection.X;
        float t1y = maxY * ray.InverseDirection.Y - ray.OriginOverDirection.Y;
        float t1z = maxZ * ray.InverseDirection.Z - ray.OriginOverDirection.Z;

        float tExitX = Math.max(t0x, t1x);
        float tExitY = Math.max(t0y, t1y);
        float tExitZ = Math.max(t0z, t1z);

        float tEntryX = Math.min(t0x, t1x);
        float tEntryY = Math.min(t0y, t1y);
        float tEntryZ = Math.min(t0z, t1z);

        float earliestExit = Math.min(Math.min(ray.MaximumT, tExitX), Math.min(tExitY, tExitZ));
        float t = Math.max(Math.max(tEntryX, 0f), Math.max(tEntryY, tEntryZ));
        outT[0] = t;
        return t <= earliestExit;
    }

    static boolean intersects(Vector3 min, Vector3 max, TreeRay ray, float[] outT) {
        return intersects(min.X, min.Y, min.Z, max.X, max.Y, max.Z, ray, outT);
    }

    static <TLeafTester extends IRayLeafTester> void rayCastNode(
            Tree tree, int nodeIndex, TreeRay treeRay, RayData rayData,
            Buffer<Integer> stack, BufferPool pool, TLeafTester leafTester, int skipLeafIndex) {
        int stackEnd = 0;
        boolean rentedStack = false;
        MemorySegment nodesMem = tree.Nodes.Memory;
        float[] tA = new float[1];
        float[] tB = new float[1];
        float[] maxTRef = new float[1];

        while (true) {
            if (nodeIndex < 0) {
                int leafIndex = Tree.Encode(nodeIndex);
                if (leafIndex != skipLeafIndex) {
                    maxTRef[0] = treeRay.MaximumT;
                    leafTester.TestLeaf(leafIndex, rayData, maxTRef, pool);
                    treeRay.MaximumT = maxTRef[0];
                }
                if (stackEnd == 0) break;
                nodeIndex = stack.getInt(--stackEnd);
            } else {
                long nodeOff = (long) nodeIndex * Node.BYTE_SIZE;
                long offA = nodeOff + Node.OFFSET_A;
                long offB = nodeOff + Node.OFFSET_B;
                boolean aIntersected = intersects(
                        nodesMem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offA + NodeChild.OFFSET_MIN_X),
                        nodesMem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offA + NodeChild.OFFSET_MIN_Y),
                        nodesMem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offA + NodeChild.OFFSET_MIN_Z),
                        nodesMem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offA + NodeChild.OFFSET_MAX_X),
                        nodesMem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offA + NodeChild.OFFSET_MAX_Y),
                        nodesMem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offA + NodeChild.OFFSET_MAX_Z),
                        treeRay, tA);
                boolean bIntersected = intersects(
                        nodesMem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offB + NodeChild.OFFSET_MIN_X),
                        nodesMem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offB + NodeChild.OFFSET_MIN_Y),
                        nodesMem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offB + NodeChild.OFFSET_MIN_Z),
                        nodesMem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offB + NodeChild.OFFSET_MAX_X),
                        nodesMem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offB + NodeChild.OFFSET_MAX_Y),
                        nodesMem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offB + NodeChild.OFFSET_MAX_Z),
                        treeRay, tB);

                int aIdx = nodesMem.get(ValueLayout.JAVA_INT_UNALIGNED, offA + NodeChild.OFFSET_INDEX);
                int bIdx = nodesMem.get(ValueLayout.JAVA_INT_UNALIGNED, offB + NodeChild.OFFSET_INDEX);

                if (aIntersected) {
                    if (bIntersected) {
                        if (stackEnd == stack.Length()) {
                            if (!rentedStack) {
                                Buffer<Integer> newStack = pool.takeAtLeast(Tree.TraversalStackCapacity * 2, UnmanagedCodec.INT);
                                stack.CopyTo(0, newStack, 0, stackEnd);
                                stack = newStack;
                                rentedStack = true;
                            } else {
                                stack = pool.resize(stack, stackEnd * 2, stackEnd);
                            }
                        }
                        if (tA[0] < tB[0]) {
                            nodeIndex = aIdx;
                            stack.setInt(stackEnd++, bIdx);
                        } else {
                            nodeIndex = bIdx;
                            stack.setInt(stackEnd++, aIdx);
                        }
                    } else {
                        nodeIndex = aIdx;
                    }
                } else if (bIntersected) {
                    nodeIndex = bIdx;
                } else {
                    if (stackEnd == 0) break;
                    nodeIndex = stack.getInt(--stackEnd);
                }
            }
        }
        if (rentedStack) {
            pool.returnBuffer(stack);
        }
    }

    static <TLeafTester extends IRayLeafTester> void rayCast(
            Tree tree, TreeRay treeRay, RayData rayData, BufferPool pool, TLeafTester leafTester) {
        if (tree.LeafCount == 0) return;

        if (tree.LeafCount == 1) {
            MemorySegment nodesMem = tree.Nodes.Memory;
            float[] tA = new float[1];
            if (intersects(
                    nodesMem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, NodeChild.OFFSET_MIN_X),
                    nodesMem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, NodeChild.OFFSET_MIN_Y),
                    nodesMem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, NodeChild.OFFSET_MIN_Z),
                    nodesMem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, NodeChild.OFFSET_MAX_X),
                    nodesMem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, NodeChild.OFFSET_MAX_Y),
                    nodesMem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, NodeChild.OFFSET_MAX_Z),
                    treeRay, tA)) {
                float[] maxTRef = {treeRay.MaximumT};
                leafTester.TestLeaf(0, rayData, maxTRef, pool);
                treeRay.MaximumT = maxTRef[0];
            }
            return;
        }

        // Default Intel Embree 4 acceleration: exact O(log N) zero-hit early-out & closest-leaf maximumT tightening
        int skipLeaf = -1;
        if (tree.LeafCount >= EMBREE_RAYCAST_THRESHOLD && BepuEmbreeAccelerator.isAvailable()) {
            BepuEmbreeAccelerator embree = tree.ensureEmbreeSynced();
            if (embree != null && embree.isNativeSceneActive()) {
                EmbreeWorldAccelerator.RayHitResult hit = new EmbreeWorldAccelerator.RayHitResult();
                if (embree.rayCast(
                        rayData.Origin.X, rayData.Origin.Y, rayData.Origin.Z,
                        rayData.Direction.X, rayData.Direction.Y, rayData.Direction.Z,
                        0f, treeRay.MaximumT, hit)) {
                    if (!hit.hit) {
                        // Zero AABB hits in the entire tree; exact early-out!
                        return;
                    }
                    if (hit.primIndex >= 0 && hit.primIndex < tree.LeafCount) {
                        // Test Embree's closest leaf AABB first to shrink maximumT before BVH traversal.
                        float[] maxTRef = {treeRay.MaximumT};
                        leafTester.TestLeaf(hit.primIndex, rayData, maxTRef, pool);
                        treeRay.MaximumT = maxTRef[0];
                        skipLeaf = hit.primIndex;
                        if (treeRay.MaximumT <= 0f) {
                            return;
                        }
                    }
                }
            }
        }

        Buffer<Integer> stack = pool.takeAtLeast(Tree.TraversalStackCapacity, UnmanagedCodec.INT);
        try {
            rayCastNode(tree, 0, treeRay, rayData, stack, pool, leafTester, skipLeaf);
        } finally {
            pool.returnBuffer(stack);
        }
    }

    // =========================================================================
    // Sweep (Tree_Sweep.cs)
    // =========================================================================

    static void convertBoxToCentroidWithExtent(Vector3 min, Vector3 max, Vector3 outOrigin, Vector3 outExpansion) {
        float hxMin = 0.5f * min.X, hyMin = 0.5f * min.Y, hzMin = 0.5f * min.Z;
        float hxMax = 0.5f * max.X, hyMax = 0.5f * max.Y, hzMax = 0.5f * max.Z;
        outExpansion.X = hxMax - hxMin;
        outExpansion.Y = hyMax - hyMin;
        outExpansion.Z = hzMax - hzMin;
        outOrigin.X = hxMax + hxMin;
        outOrigin.Y = hyMax + hyMin;
        outOrigin.Z = hzMax + hzMin;
    }

    static <TLeafTester extends ISweepLeafTester> void sweepNode(
            Tree tree, int nodeIndex, Vector3 expansion, TreeRay treeRay,
            Buffer<Integer> stack, BufferPool pool, TLeafTester leafTester) {
        int stackEnd = 0;
        boolean rentedStack = false;
        MemorySegment nodesMem = tree.Nodes.Memory;
        float ex = expansion.X, ey = expansion.Y, ez = expansion.Z;
        float[] tA = new float[1];
        float[] tB = new float[1];
        float[] maxTRef = new float[1];

        while (true) {
            if (nodeIndex < 0) {
                int leafIndex = Tree.Encode(nodeIndex);
                maxTRef[0] = treeRay.MaximumT;
                leafTester.TestLeaf(leafIndex, maxTRef);
                treeRay.MaximumT = maxTRef[0];
                if (stackEnd == 0) break;
                nodeIndex = stack.getInt(--stackEnd);
            } else {
                long nodeOff = (long) nodeIndex * Node.BYTE_SIZE;
                long offA = nodeOff + Node.OFFSET_A;
                long offB = nodeOff + Node.OFFSET_B;
                boolean aIntersected = intersects(
                        nodesMem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offA + NodeChild.OFFSET_MIN_X) - ex,
                        nodesMem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offA + NodeChild.OFFSET_MIN_Y) - ey,
                        nodesMem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offA + NodeChild.OFFSET_MIN_Z) - ez,
                        nodesMem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offA + NodeChild.OFFSET_MAX_X) + ex,
                        nodesMem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offA + NodeChild.OFFSET_MAX_Y) + ey,
                        nodesMem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offA + NodeChild.OFFSET_MAX_Z) + ez,
                        treeRay, tA);
                boolean bIntersected = intersects(
                        nodesMem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offB + NodeChild.OFFSET_MIN_X) - ex,
                        nodesMem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offB + NodeChild.OFFSET_MIN_Y) - ey,
                        nodesMem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offB + NodeChild.OFFSET_MIN_Z) - ez,
                        nodesMem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offB + NodeChild.OFFSET_MAX_X) + ex,
                        nodesMem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offB + NodeChild.OFFSET_MAX_Y) + ey,
                        nodesMem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offB + NodeChild.OFFSET_MAX_Z) + ez,
                        treeRay, tB);

                int aIdx = nodesMem.get(ValueLayout.JAVA_INT_UNALIGNED, offA + NodeChild.OFFSET_INDEX);
                int bIdx = nodesMem.get(ValueLayout.JAVA_INT_UNALIGNED, offB + NodeChild.OFFSET_INDEX);

                if (aIntersected) {
                    if (bIntersected) {
                        if (stackEnd == stack.Length()) {
                            if (!rentedStack) {
                                Buffer<Integer> newStack = pool.takeAtLeast(Tree.TraversalStackCapacity * 2, UnmanagedCodec.INT);
                                stack.CopyTo(0, newStack, 0, stackEnd);
                                stack = newStack;
                                rentedStack = true;
                            } else {
                                stack = pool.resize(stack, stackEnd * 2, stackEnd);
                            }
                        }
                        if (tA[0] < tB[0]) {
                            nodeIndex = aIdx;
                            stack.setInt(stackEnd++, bIdx);
                        } else {
                            nodeIndex = bIdx;
                            stack.setInt(stackEnd++, aIdx);
                        }
                    } else {
                        nodeIndex = aIdx;
                    }
                } else if (bIntersected) {
                    nodeIndex = bIdx;
                } else {
                    if (stackEnd == 0) break;
                    nodeIndex = stack.getInt(--stackEnd);
                }
            }
        }
        if (rentedStack) {
            pool.returnBuffer(stack);
        }
    }

    static <TLeafTester extends ISweepLeafTester> void sweep(
            Tree tree, Vector3 expansion, Vector3 origin, Vector3 direction, TreeRay treeRay,
            BufferPool pool, TLeafTester sweepTester) {
        if (tree.LeafCount == 0) return;

        if (tree.LeafCount == 1) {
            MemorySegment nodesMem = tree.Nodes.Memory;
            float[] tA = new float[1];
            if (intersects(
                    nodesMem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, NodeChild.OFFSET_MIN_X) - expansion.X,
                    nodesMem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, NodeChild.OFFSET_MIN_Y) - expansion.Y,
                    nodesMem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, NodeChild.OFFSET_MIN_Z) - expansion.Z,
                    nodesMem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, NodeChild.OFFSET_MAX_X) + expansion.X,
                    nodesMem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, NodeChild.OFFSET_MAX_Y) + expansion.Y,
                    nodesMem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, NodeChild.OFFSET_MAX_Z) + expansion.Z,
                    treeRay, tA)) {
                float[] maxTRef = {treeRay.MaximumT};
                sweepTester.TestLeaf(0, maxTRef);
                treeRay.MaximumT = maxTRef[0];
            }
            return;
        }

        Buffer<Integer> stack = pool.takeAtLeast(Tree.TraversalStackCapacity, UnmanagedCodec.INT);
        try {
            sweepNode(tree, 0, expansion, treeRay, stack, pool, sweepTester);
        } finally {
            pool.returnBuffer(stack);
        }
    }

    // =========================================================================
    // Volume Query (Tree_VolumeQuery.cs)
    // =========================================================================

    static <TEnumerator extends IBreakableForEach<Integer>> void getOverlaps(
            Tree tree, BoundingBox boundingBox, BufferPool pool, TEnumerator leafEnumerator) {
        if (tree.LeafCount == 0) return;

        if (tree.LeafCount == 1) {
            if (NodeChild.intersectsSegmentWithBox(tree.Nodes.Memory, Node.OFFSET_A, boundingBox)) {
                int aIdx = tree.Nodes.Memory.get(ValueLayout.JAVA_INT_UNALIGNED, Node.OFFSET_A + NodeChild.OFFSET_INDEX);
                leafEnumerator.LoopBody(Tree.Encode(aIdx));
            }
            return;
        }

        // Default Intel Embree 4 acceleration for volume queries
        if (tree.LeafCount >= EMBREE_VOLUME_THRESHOLD && BepuEmbreeAccelerator.isAvailable()) {
            BepuEmbreeAccelerator embree = tree.ensureEmbreeSynced();
            if (embree != null && embree.isNativeSceneActive()) {
                int[] hits = embree.queryAabbOverlap(
                        boundingBox.Min().X, boundingBox.Min().Y, boundingBox.Min().Z,
                        boundingBox.Max().X, boundingBox.Max().Y, boundingBox.Max().Z);
                for (int leafIndex : hits) {
                    if (!leafEnumerator.LoopBody(leafIndex)) {
                        break;
                    }
                }
                return;
            }
        }

        // Exact 1:1 BEPU BVH fallback
        Buffer<Integer> stack = pool.takeAtLeast(Tree.TraversalStackCapacity, UnmanagedCodec.INT);
        int stackEnd = 0;
        int nodeIndex = 0;
        MemorySegment nodesMem = tree.Nodes.Memory;
        try {
            while (true) {
                if (nodeIndex < 0) {
                    if (!leafEnumerator.LoopBody(Tree.Encode(nodeIndex))) {
                        break;
                    }
                    if (stackEnd == 0) break;
                    nodeIndex = stack.getInt(--stackEnd);
                } else {
                    long nodeOff = (long) nodeIndex * Node.BYTE_SIZE;
                    long offA = nodeOff + Node.OFFSET_A;
                    long offB = nodeOff + Node.OFFSET_B;
                    boolean aHit = NodeChild.intersectsSegmentWithBox(nodesMem, offA, boundingBox);
                    boolean bHit = NodeChild.intersectsSegmentWithBox(nodesMem, offB, boundingBox);
                    int aIdx = nodesMem.get(ValueLayout.JAVA_INT_UNALIGNED, offA + NodeChild.OFFSET_INDEX);
                    int bIdx = nodesMem.get(ValueLayout.JAVA_INT_UNALIGNED, offB + NodeChild.OFFSET_INDEX);
                    if (aHit) {
                        nodeIndex = aIdx;
                        if (bHit) {
                            if (stackEnd == stack.Length()) {
                                stack = pool.resize(stack, stackEnd * 2, stackEnd);
                            }
                            stack.setInt(stackEnd++, bIdx);
                        }
                    } else if (bHit) {
                        nodeIndex = bIdx;
                    } else {
                        if (stackEnd == 0) break;
                        nodeIndex = stack.getInt(--stackEnd);
                    }
                }
            }
        } finally {
            pool.returnBuffer(stack);
        }
    }

    // =========================================================================
    // Self Queries (Tree_SelfQueries.cs & Tree_SelfQueriesMT.cs)
    // =========================================================================

    static <TOverlapHandler extends IOverlapHandler> void dispatchTestForLeaf(
            MemorySegment nodesMem, int leafIndex, long leafChildOff, int nodeIndex, TOverlapHandler results) {
        if (nodeIndex < 0) {
            results.Handle(leafIndex, Tree.Encode(nodeIndex));
        } else {
            testLeafAgainstNode(nodesMem, leafIndex, leafChildOff, nodeIndex, results);
        }
    }

    static <TOverlapHandler extends IOverlapHandler> void testLeafAgainstNode(
            MemorySegment nodesMem, int leafIndex, long leafChildOff, int nodeIndex, TOverlapHandler results) {
        long nodeOff = (long) nodeIndex * Node.BYTE_SIZE;
        long offA = nodeOff + Node.OFFSET_A;
        long offB = nodeOff + Node.OFFSET_B;
        int aIdx = nodesMem.get(ValueLayout.JAVA_INT_UNALIGNED, offA + NodeChild.OFFSET_INDEX);
        int bIdx = nodesMem.get(ValueLayout.JAVA_INT_UNALIGNED, offB + NodeChild.OFFSET_INDEX);
        boolean aIntersects = NodeChild.intersectsSegment(nodesMem, leafChildOff, nodesMem, offA);
        boolean bIntersects = NodeChild.intersectsSegment(nodesMem, leafChildOff, nodesMem, offB);
        if (aIntersects) {
            dispatchTestForLeaf(nodesMem, leafIndex, leafChildOff, aIdx, results);
        }
        if (bIntersects) {
            dispatchTestForLeaf(nodesMem, leafIndex, leafChildOff, bIdx, results);
        }
    }

    static <TOverlapHandler extends IOverlapHandler> void dispatchTestForNodes(
            MemorySegment nodesMem, long offA, long offB, TOverlapHandler results) {
        int aIdx = nodesMem.get(ValueLayout.JAVA_INT_UNALIGNED, offA + NodeChild.OFFSET_INDEX);
        int bIdx = nodesMem.get(ValueLayout.JAVA_INT_UNALIGNED, offB + NodeChild.OFFSET_INDEX);
        if (aIdx >= 0) {
            if (bIdx >= 0) {
                getOverlapsBetweenDifferentNodes(nodesMem, aIdx, bIdx, results);
            } else {
                testLeafAgainstNode(nodesMem, Tree.Encode(bIdx), offB, aIdx, results);
            }
        } else if (bIdx >= 0) {
            testLeafAgainstNode(nodesMem, Tree.Encode(aIdx), offA, bIdx, results);
        } else {
            results.Handle(Tree.Encode(aIdx), Tree.Encode(bIdx));
        }
    }

    static <TOverlapHandler extends IOverlapHandler> void getOverlapsBetweenDifferentNodes(
            MemorySegment nodesMem, int nodeIndexA, int nodeIndexB, TOverlapHandler results) {
        long offAA = (long) nodeIndexA * Node.BYTE_SIZE + Node.OFFSET_A;
        long offAB = (long) nodeIndexA * Node.BYTE_SIZE + Node.OFFSET_B;
        long offBA = (long) nodeIndexB * Node.BYTE_SIZE + Node.OFFSET_A;
        long offBB = (long) nodeIndexB * Node.BYTE_SIZE + Node.OFFSET_B;

        boolean aaIntersects = NodeChild.intersectsSegment(nodesMem, offAA, nodesMem, offBA);
        boolean abIntersects = NodeChild.intersectsSegment(nodesMem, offAA, nodesMem, offBB);
        boolean baIntersects = NodeChild.intersectsSegment(nodesMem, offAB, nodesMem, offBA);
        boolean bbIntersects = NodeChild.intersectsSegment(nodesMem, offAB, nodesMem, offBB);

        if (aaIntersects) dispatchTestForNodes(nodesMem, offAA, offBA, results);
        if (abIntersects) dispatchTestForNodes(nodesMem, offAA, offBB, results);
        if (baIntersects) dispatchTestForNodes(nodesMem, offAB, offBA, results);
        if (bbIntersects) dispatchTestForNodes(nodesMem, offAB, offBB, results);
    }

    static <TOverlapHandler extends IOverlapHandler> void getOverlapsInNode(
            MemorySegment nodesMem, int nodeIndex, TOverlapHandler results) {
        long offA = (long) nodeIndex * Node.BYTE_SIZE + Node.OFFSET_A;
        long offB = (long) nodeIndex * Node.BYTE_SIZE + Node.OFFSET_B;
        boolean ab = NodeChild.intersectsSegment(nodesMem, offA, nodesMem, offB);
        int aIdx = nodesMem.get(ValueLayout.JAVA_INT_UNALIGNED, offA + NodeChild.OFFSET_INDEX);
        int bIdx = nodesMem.get(ValueLayout.JAVA_INT_UNALIGNED, offB + NodeChild.OFFSET_INDEX);
        if (aIdx >= 0) getOverlapsInNode(nodesMem, aIdx, results);
        if (bIdx >= 0) getOverlapsInNode(nodesMem, bIdx, results);
        if (ab) dispatchTestForNodes(nodesMem, offA, offB, results);
    }

    static <TOverlapHandler extends IOverlapHandler> void getSelfOverlaps(Tree tree, TOverlapHandler results) {
        if (tree.LeafCount < 2) return;
        if (tree.LeafCount >= EMBREE_SELF_OVERLAP_THRESHOLD && BepuEmbreeAccelerator.isAvailable()) {
            BepuEmbreeAccelerator embree = tree.ensureEmbreeSynced();
            if (embree != null && embree.isNativeSceneActive()) {
                int[] pairs = embree.collideSelf();
                for (int i = 0; i < pairs.length; i += 2) {
                    results.Handle(pairs[i], pairs[i + 1]);
                }
                return;
            }
        }
        getOverlapsInNode(tree.Nodes.Memory, 0, results);
    }

    static <TOverlapHandler extends IOverlapHandler> void getSelfOverlaps2Range(
            Tree tree, TOverlapHandler results, int start, int end) {
        MemorySegment nodesMem = tree.Nodes.Memory;
        for (int i = end - 1; i >= start; --i) {
            long offA = (long) i * Node.BYTE_SIZE + Node.OFFSET_A;
            long offB = (long) i * Node.BYTE_SIZE + Node.OFFSET_B;
            if (NodeChild.intersectsSegment(nodesMem, offA, nodesMem, offB)) {
                dispatchTestForNodes(nodesMem, offA, offB, results);
            }
        }
    }

    static <TOverlapHandler extends IOverlapHandler> void getSelfOverlaps2(Tree tree, TOverlapHandler results) {
        if (tree.LeafCount < 2) return;
        if (tree.LeafCount >= EMBREE_SELF_OVERLAP_THRESHOLD && BepuEmbreeAccelerator.isAvailable()) {
            BepuEmbreeAccelerator embree = tree.ensureEmbreeSynced();
            if (embree != null && embree.isNativeSceneActive()) {
                int[] pairs = embree.collideSelf();
                for (int i = 0; i < pairs.length; i += 2) {
                    results.Handle(pairs[i], pairs[i + 1]);
                }
                return;
            }
        }
        getSelfOverlaps2Range(tree, results, 0, tree.NodeCount);
    }

    static <TOverlapHandler extends IThreadedOverlapHandler> void getSelfOverlaps2Threaded(
            Tree tree, TOverlapHandler results, BufferPool pool,
            int workerIndex, TaskStack taskStack, IThreadDispatcher threadDispatcher,
            boolean internallyDispatch, int workerCount, int targetTaskBudget, Object managedContext) {
        if (tree.LeafCount < 2) return;
        if (targetTaskBudget < 0) targetTaskBudget = threadDispatcher.ThreadCount();
        targetTaskBudget = Math.min(tree.NodeCount, Math.max(1, targetTaskBudget * 16));

        int leafThresholdForTask = 256;
        int earlyIsolatedNodeIntervalEnd = 0;
        int isolatedNodeCapacity = Math.min(32, Math.max(1, targetTaskBudget / 4));
        int[] earlyIsolated = new int[isolatedNodeCapacity];
        int earlyCount = 0;
        MemorySegment nodesMem = tree.Nodes.Memory;

        for (int i = 0; i < tree.NodeCount && earlyCount < isolatedNodeCapacity; ++i) {
            long offA = (long) i * Node.BYTE_SIZE + Node.OFFSET_A;
            long offB = (long) i * Node.BYTE_SIZE + Node.OFFSET_B;
            int lcA = nodesMem.get(ValueLayout.JAVA_INT_UNALIGNED, offA + NodeChild.OFFSET_LEAF_COUNT);
            int lcB = nodesMem.get(ValueLayout.JAVA_INT_UNALIGNED, offB + NodeChild.OFFSET_LEAF_COUNT);
            if (Math.max(lcA, lcB) > leafThresholdForTask) {
                if (NodeChild.intersectsSegment(nodesMem, offA, nodesMem, offB)) {
                    earlyIsolated[earlyCount++] = i;
                }
            } else {
                earlyIsolatedNodeIntervalEnd = i;
                break;
            }
        }

        int remainingNodeCount = tree.NodeCount - earlyIsolatedNodeIntervalEnd;
        int regularLoopTaskCount = Math.max(1, targetTaskBudget - earlyCount);
        int nodesPerTaskBase = remainingNodeCount / regularLoopTaskCount;
        int remainder = remainingNodeCount - nodesPerTaskBase * regularLoopTaskCount;

        Task[] tasks = new Task[regularLoopTaskCount + earlyCount];
        Task.TaskFunction fn = (taskStartAndEnd, ctx, wIdx, disp) -> {
            int start = (int) taskStartAndEnd;
            int end = (int) (taskStartAndEnd >>> 32);
            Object mc = disp != null ? disp.ManagedContext() : managedContext;
            IOverlapHandler wrapped = (a, b) -> results.Handle(a, b, wIdx, mc);
            getSelfOverlaps2Range(tree, wrapped, start, end);
        };

        int previousEnd = earlyIsolatedNodeIntervalEnd;
        for (int i = 0; i < regularLoopTaskCount; ++i) {
            int taskStart = previousEnd;
            int countForTask = i < remainder ? nodesPerTaskBase + 1 : nodesPerTaskBase;
            int taskEnd = previousEnd + countForTask;
            previousEnd = taskEnd;
            long id = (taskStart & 0xFFFF_FFFFL) | (((long) taskEnd) << 32);
            tasks[i] = new Task(fn, null, id);
        }
        for (int i = 0; i < earlyCount; ++i) {
            int taskStart = earlyIsolated[i];
            long id = (taskStart & 0xFFFF_FFFFL) | (((long) (taskStart + 1)) << 32);
            tasks[tasks.length - i - 1] = new Task(fn, null, id);
        }

        if (internallyDispatch) {
            taskStack.AllocateContinuationAndPush(tasks, workerIndex, threadDispatcher, 0L, TaskStack.GetRequestStopTask(taskStack));
            TaskStack.DispatchWorkers(threadDispatcher, taskStack, workerCount, managedContext);
        } else {
            taskStack.RunTasks(tasks, workerIndex, threadDispatcher);
        }
    }

    // =========================================================================
    // Intertree Queries (Tree_IntertreeQueries.cs)
    // =========================================================================

    static <TOverlapHandler extends IOverlapHandler> void dispatchTestForNodeAgainstLeaf(
            MemorySegment nodesA, MemorySegment nodesB, int leafIndexB, long leafChildOffB, int nodeIndexA, TOverlapHandler results) {
        if (nodeIndexA < 0) {
            results.Handle(Tree.Encode(nodeIndexA), leafIndexB);
        } else {
            testNodeAgainstLeaf(nodesA, nodesB, nodeIndexA, leafIndexB, leafChildOffB, results);
        }
    }

    static <TOverlapHandler extends IOverlapHandler> void testNodeAgainstLeaf(
            MemorySegment nodesA, MemorySegment nodesB, int nodeIndexA, int leafIndexB, long leafChildOffB, TOverlapHandler results) {
        long offA = (long) nodeIndexA * Node.BYTE_SIZE + Node.OFFSET_A;
        long offB = (long) nodeIndexA * Node.BYTE_SIZE + Node.OFFSET_B;
        int aIdx = nodesA.get(ValueLayout.JAVA_INT_UNALIGNED, offA + NodeChild.OFFSET_INDEX);
        int bIdx = nodesA.get(ValueLayout.JAVA_INT_UNALIGNED, offB + NodeChild.OFFSET_INDEX);
        if (NodeChild.intersectsSegment(nodesB, leafChildOffB, nodesA, offA)) {
            dispatchTestForNodeAgainstLeaf(nodesA, nodesB, leafIndexB, leafChildOffB, aIdx, results);
        }
        if (NodeChild.intersectsSegment(nodesB, leafChildOffB, nodesA, offB)) {
            dispatchTestForNodeAgainstLeaf(nodesA, nodesB, leafIndexB, leafChildOffB, bIdx, results);
        }
    }

    static <TOverlapHandler extends IOverlapHandler> void dispatchTestForLeafAgainstNode(
            MemorySegment nodesA, MemorySegment nodesB, int leafIndexA, long leafChildOffA, int nodeIndexB, TOverlapHandler results) {
        if (nodeIndexB < 0) {
            results.Handle(leafIndexA, Tree.Encode(nodeIndexB));
        } else {
            testLeafAgainstNodeIntertree(nodesA, nodesB, leafIndexA, leafChildOffA, nodeIndexB, results);
        }
    }

    static <TOverlapHandler extends IOverlapHandler> void testLeafAgainstNodeIntertree(
            MemorySegment nodesA, MemorySegment nodesB, int leafIndexA, long leafChildOffA, int nodeIndexB, TOverlapHandler results) {
        long offA = (long) nodeIndexB * Node.BYTE_SIZE + Node.OFFSET_A;
        long offB = (long) nodeIndexB * Node.BYTE_SIZE + Node.OFFSET_B;
        int aIdx = nodesB.get(ValueLayout.JAVA_INT_UNALIGNED, offA + NodeChild.OFFSET_INDEX);
        int bIdx = nodesB.get(ValueLayout.JAVA_INT_UNALIGNED, offB + NodeChild.OFFSET_INDEX);
        if (NodeChild.intersectsSegment(nodesA, leafChildOffA, nodesB, offA)) {
            dispatchTestForLeafAgainstNode(nodesA, nodesB, leafIndexA, leafChildOffA, aIdx, results);
        }
        if (NodeChild.intersectsSegment(nodesA, leafChildOffA, nodesB, offB)) {
            dispatchTestForLeafAgainstNode(nodesA, nodesB, leafIndexA, leafChildOffA, bIdx, results);
        }
    }

    static <TOverlapHandler extends IOverlapHandler> void dispatchTestForIntertreeNodes(
            MemorySegment nodesA, MemorySegment nodesB, long offA, long offB, TOverlapHandler results) {
        int aIdx = nodesA.get(ValueLayout.JAVA_INT_UNALIGNED, offA + NodeChild.OFFSET_INDEX);
        int bIdx = nodesB.get(ValueLayout.JAVA_INT_UNALIGNED, offB + NodeChild.OFFSET_INDEX);
        if (aIdx >= 0) {
            if (bIdx >= 0) {
                getOverlapsBetweenDifferentIntertreeNodes(nodesA, nodesB, aIdx, bIdx, results);
            } else {
                testNodeAgainstLeaf(nodesA, nodesB, aIdx, Tree.Encode(bIdx), offB, results);
            }
        } else if (bIdx >= 0) {
            testLeafAgainstNodeIntertree(nodesA, nodesB, Tree.Encode(aIdx), offA, bIdx, results);
        } else {
            results.Handle(Tree.Encode(aIdx), Tree.Encode(bIdx));
        }
    }

    static <TOverlapHandler extends IOverlapHandler> void getOverlapsBetweenDifferentIntertreeNodes(
            MemorySegment nodesA, MemorySegment nodesB, int nodeIndexA, int nodeIndexB, TOverlapHandler results) {
        long offAA = (long) nodeIndexA * Node.BYTE_SIZE + Node.OFFSET_A;
        long offAB = (long) nodeIndexA * Node.BYTE_SIZE + Node.OFFSET_B;
        long offBA = (long) nodeIndexB * Node.BYTE_SIZE + Node.OFFSET_A;
        long offBB = (long) nodeIndexB * Node.BYTE_SIZE + Node.OFFSET_B;

        if (NodeChild.intersectsSegment(nodesA, offAA, nodesB, offBA))
            dispatchTestForIntertreeNodes(nodesA, nodesB, offAA, offBA, results);
        if (NodeChild.intersectsSegment(nodesA, offAA, nodesB, offBB))
            dispatchTestForIntertreeNodes(nodesA, nodesB, offAA, offBB, results);
        if (NodeChild.intersectsSegment(nodesA, offAB, nodesB, offBA))
            dispatchTestForIntertreeNodes(nodesA, nodesB, offAB, offBA, results);
        if (NodeChild.intersectsSegment(nodesA, offAB, nodesB, offBB))
            dispatchTestForIntertreeNodes(nodesA, nodesB, offAB, offBB, results);
    }

    static <TOverlapHandler extends IOverlapHandler> void getIntertreeOverlaps(
            Tree treeA, Tree treeB, TOverlapHandler overlapHandler) {
        if (treeA.LeafCount == 0 || treeB.LeafCount == 0) return;

        // Default Intel Embree 4 BVH-to-BVH acceleration
        if (treeA.LeafCount >= EMBREE_INTERTREE_THRESHOLD && treeB.LeafCount >= EMBREE_INTERTREE_THRESHOLD
                && BepuEmbreeAccelerator.isAvailable()) {
            BepuEmbreeAccelerator embreeA = treeA.ensureEmbreeSynced();
            BepuEmbreeAccelerator embreeB = treeB.ensureEmbreeSynced();
            if (embreeA != null && embreeB != null && embreeA.isNativeSceneActive() && embreeB.isNativeSceneActive()) {
                int[] pairs = embreeA.collideWith(embreeB);
                for (int i = 0; i < pairs.length; i += 2) {
                    overlapHandler.Handle(pairs[i], pairs[i + 1]);
                }
                return;
            }
        }

        MemorySegment nodesA = treeA.Nodes.Memory;
        MemorySegment nodesB = treeB.Nodes.Memory;
        if (treeA.LeafCount == 1 && treeB.LeafCount >= 2) {
            if (NodeChild.intersectsSegment(nodesA, Node.OFFSET_A, nodesB, Node.OFFSET_A))
                dispatchTestForIntertreeNodes(nodesA, nodesB, Node.OFFSET_A, Node.OFFSET_A, overlapHandler);
            if (NodeChild.intersectsSegment(nodesA, Node.OFFSET_A, nodesB, Node.OFFSET_B))
                dispatchTestForIntertreeNodes(nodesA, nodesB, Node.OFFSET_A, Node.OFFSET_B, overlapHandler);
            return;
        }
        if (treeA.LeafCount >= 2 && treeB.LeafCount == 1) {
            if (NodeChild.intersectsSegment(nodesA, Node.OFFSET_A, nodesB, Node.OFFSET_A))
                dispatchTestForIntertreeNodes(nodesA, nodesB, Node.OFFSET_A, Node.OFFSET_A, overlapHandler);
            if (NodeChild.intersectsSegment(nodesA, Node.OFFSET_B, nodesB, Node.OFFSET_A))
                dispatchTestForIntertreeNodes(nodesA, nodesB, Node.OFFSET_B, Node.OFFSET_A, overlapHandler);
            return;
        }
        if (treeA.LeafCount == 1 && treeB.LeafCount == 1) {
            if (NodeChild.intersectsSegment(nodesA, Node.OFFSET_A, nodesB, Node.OFFSET_A))
                dispatchTestForIntertreeNodes(nodesA, nodesB, Node.OFFSET_A, Node.OFFSET_A, overlapHandler);
            return;
        }
        getOverlapsBetweenDifferentIntertreeNodes(nodesA, nodesB, 0, 0, overlapHandler);
    }

    // =========================================================================
    // Multithreaded Self & Intertree Tests (Tree_SelfQueriesMT.cs & Tree_IntertreeQueriesMT.cs)
    // =========================================================================

    static final class JobPair {
        static final int BYTE_SIZE = 8;
        static final UnmanagedCodec<JobPair> CODEC = new UnmanagedCodec<>() {
            @Override
            public int byteSize() {
                return BYTE_SIZE;
            }

            @Override
            public JobPair read(MemorySegment seg, long off) {
                return new JobPair(seg.get(ValueLayout.JAVA_INT_UNALIGNED, off), seg.get(ValueLayout.JAVA_INT_UNALIGNED, off + 4));
            }

            @Override
            public void write(MemorySegment seg, long off, JobPair v) {
                seg.set(ValueLayout.JAVA_INT_UNALIGNED, off, v.A);
                seg.set(ValueLayout.JAVA_INT_UNALIGNED, off + 4, v.B);
            }
        };
        int A;
        int B;

        JobPair(int a, int b) {
            this.A = a;
            this.B = b;
        }
    }

    /**
     * Multithreaded self-overlap testing context ({@code Tree.MultithreadedSelfTest<TOverlapHandler>}).
     */
    public static final class MultithreadedSelfTest<TOverlapHandler extends IOverlapHandler> {
        public final BufferPool Pool;
        private final AtomicInteger nextNodePair = new AtomicInteger(-1);
        public Tree Tree;
        public TOverlapHandler[] OverlapHandlers;
        private int leafThreshold;
        private QuickList<JobPair> jobs;

        public MultithreadedSelfTest(BufferPool pool) {
            this.Pool = pool;
            this.jobs = QuickList.empty(JobPair.CODEC);
        }

        public int JobCount() {
            return jobs.Count;
        }

        /**
         * Prepares the jobs associated with a self test. Must be called before a dispatch over {@link #PairTest(int)}.
         */
        public void PrepareJobs(Tree tree, TOverlapHandler[] overlapHandlers, int threadCount) {
            if (tree.LeafCount < 2) {
                this.jobs = QuickList.empty(JobPair.CODEC);
                return;
            }
            assert overlapHandlers.length >= threadCount;
            float targetJobCount = Math.max(1f, 8f * threadCount);
            this.leafThreshold = (int) (tree.LeafCount / targetJobCount);
            this.jobs = new QuickList<>((int) (targetJobCount * 2), Pool, JobPair.CODEC);
            this.nextNodePair.set(-1);
            this.OverlapHandlers = overlapHandlers;
            this.Tree = tree;
            collectJobsInNode(0, tree.LeafCount, overlapHandlers[0]);
        }

        /**
         * Cleans up after a multithreaded self test.
         */
        public void CompleteSelfTest() {
            if (jobs.Span.Allocated()) {
                jobs.Dispose(Pool);
            }
        }

        public void ExecuteJob(int jobIndex, int workerIndex) {
            JobPair overlap = jobs.get(jobIndex);
            MemorySegment nodesMem = Tree.Nodes.Memory;
            TOverlapHandler handler = OverlapHandlers[workerIndex];
            if (overlap.A >= 0) {
                if (overlap.A == overlap.B) {
                    getOverlapsInNode(nodesMem, overlap.A, handler);
                } else if (overlap.B >= 0) {
                    getOverlapsBetweenDifferentNodes(nodesMem, overlap.A, overlap.B, handler);
                } else {
                    int leafIndex = net.chiretallyn.bepu.physics.trees.Tree.Encode(overlap.B);
                    Leaf leaf = Tree.Leaves.get(leafIndex);
                    long childOff = Node.childByteOffset(leaf.NodeIndex(), leaf.ChildIndex());
                    testLeafAgainstNode(nodesMem, leafIndex, childOff, overlap.A, handler);
                }
            } else {
                int leafIndex = net.chiretallyn.bepu.physics.trees.Tree.Encode(overlap.A);
                Leaf leaf = Tree.Leaves.get(leafIndex);
                long childOff = Node.childByteOffset(leaf.NodeIndex(), leaf.ChildIndex());
                testLeafAgainstNode(nodesMem, leafIndex, childOff, overlap.B, handler);
            }
        }

        /**
         * Executes a single worker of the multithreaded self test.
         */
        public void PairTest(int workerIndex) {
            assert workerIndex >= 0 && workerIndex < OverlapHandlers.length;
            int idx;
            while ((idx = nextNodePair.incrementAndGet()) < jobs.Count) {
                ExecuteJob(idx, workerIndex);
            }
        }

        private void dispatchTestForLeaf(int leafIndex, long leafChildOff, int nodeIndex, int nodeLeafCount, TOverlapHandler results) {
            if (nodeIndex < 0) {
                results.Handle(leafIndex, net.chiretallyn.bepu.physics.trees.Tree.Encode(nodeIndex));
            } else if (nodeLeafCount <= leafThreshold) {
                jobs.Add(new JobPair(net.chiretallyn.bepu.physics.trees.Tree.Encode(leafIndex), nodeIndex), Pool);
            } else {
                testLeafAgainstNodeCollect(leafIndex, leafChildOff, nodeIndex, results);
            }
        }

        private void testLeafAgainstNodeCollect(int leafIndex, long leafChildOff, int nodeIndex, TOverlapHandler results) {
            MemorySegment nodesMem = Tree.Nodes.Memory;
            long offA = (long) nodeIndex * Node.BYTE_SIZE + Node.OFFSET_A;
            long offB = (long) nodeIndex * Node.BYTE_SIZE + Node.OFFSET_B;
            int aIdx = nodesMem.get(ValueLayout.JAVA_INT_UNALIGNED, offA + NodeChild.OFFSET_INDEX);
            int aLc = nodesMem.get(ValueLayout.JAVA_INT_UNALIGNED, offA + NodeChild.OFFSET_LEAF_COUNT);
            int bIdx = nodesMem.get(ValueLayout.JAVA_INT_UNALIGNED, offB + NodeChild.OFFSET_INDEX);
            int bLc = nodesMem.get(ValueLayout.JAVA_INT_UNALIGNED, offB + NodeChild.OFFSET_LEAF_COUNT);
            if (NodeChild.intersectsSegment(nodesMem, leafChildOff, nodesMem, offA))
                dispatchTestForLeaf(leafIndex, leafChildOff, aIdx, aLc, results);
            if (NodeChild.intersectsSegment(nodesMem, leafChildOff, nodesMem, offB))
                dispatchTestForLeaf(leafIndex, leafChildOff, bIdx, bLc, results);
        }

        private void dispatchTestForNodesCollect(long offA, long offB, TOverlapHandler results) {
            MemorySegment nodesMem = Tree.Nodes.Memory;
            int aIdx = nodesMem.get(ValueLayout.JAVA_INT_UNALIGNED, offA + NodeChild.OFFSET_INDEX);
            int bIdx = nodesMem.get(ValueLayout.JAVA_INT_UNALIGNED, offB + NodeChild.OFFSET_INDEX);
            if (aIdx >= 0) {
                if (bIdx >= 0) {
                    int aLc = nodesMem.get(ValueLayout.JAVA_INT_UNALIGNED, offA + NodeChild.OFFSET_LEAF_COUNT);
                    int bLc = nodesMem.get(ValueLayout.JAVA_INT_UNALIGNED, offB + NodeChild.OFFSET_LEAF_COUNT);
                    if (aLc + bLc <= leafThreshold) jobs.Add(new JobPair(aIdx, bIdx), Pool);
                    else getJobsBetweenDifferentNodes(aIdx, bIdx, results);
                } else {
                    testLeafAgainstNodeCollect(net.chiretallyn.bepu.physics.trees.Tree.Encode(bIdx), offB, aIdx, results);
                }
            } else if (bIdx >= 0) {
                testLeafAgainstNodeCollect(net.chiretallyn.bepu.physics.trees.Tree.Encode(aIdx), offA, bIdx, results);
            } else {
                results.Handle(net.chiretallyn.bepu.physics.trees.Tree.Encode(aIdx), net.chiretallyn.bepu.physics.trees.Tree.Encode(bIdx));
            }
        }

        private void getJobsBetweenDifferentNodes(int nodeIndexA, int nodeIndexB, TOverlapHandler results) {
            MemorySegment nodesMem = Tree.Nodes.Memory;
            long offAA = (long) nodeIndexA * Node.BYTE_SIZE + Node.OFFSET_A;
            long offAB = (long) nodeIndexA * Node.BYTE_SIZE + Node.OFFSET_B;
            long offBA = (long) nodeIndexB * Node.BYTE_SIZE + Node.OFFSET_A;
            long offBB = (long) nodeIndexB * Node.BYTE_SIZE + Node.OFFSET_B;
            if (NodeChild.intersectsSegment(nodesMem, offAA, nodesMem, offBA))
                dispatchTestForNodesCollect(offAA, offBA, results);
            if (NodeChild.intersectsSegment(nodesMem, offAA, nodesMem, offBB))
                dispatchTestForNodesCollect(offAA, offBB, results);
            if (NodeChild.intersectsSegment(nodesMem, offAB, nodesMem, offBA))
                dispatchTestForNodesCollect(offAB, offBA, results);
            if (NodeChild.intersectsSegment(nodesMem, offAB, nodesMem, offBB))
                dispatchTestForNodesCollect(offAB, offBB, results);
        }

        private void collectJobsInNode(int nodeIndex, int leafCount, TOverlapHandler results) {
            if (leafCount <= leafThreshold) {
                jobs.Add(new JobPair(nodeIndex, nodeIndex), Pool);
                return;
            }
            MemorySegment nodesMem = Tree.Nodes.Memory;
            long offA = (long) nodeIndex * Node.BYTE_SIZE + Node.OFFSET_A;
            long offB = (long) nodeIndex * Node.BYTE_SIZE + Node.OFFSET_B;
            boolean ab = NodeChild.intersectsSegment(nodesMem, offA, nodesMem, offB);
            int aIdx = nodesMem.get(ValueLayout.JAVA_INT_UNALIGNED, offA + NodeChild.OFFSET_INDEX);
            int aLc = nodesMem.get(ValueLayout.JAVA_INT_UNALIGNED, offA + NodeChild.OFFSET_LEAF_COUNT);
            int bIdx = nodesMem.get(ValueLayout.JAVA_INT_UNALIGNED, offB + NodeChild.OFFSET_INDEX);
            int bLc = nodesMem.get(ValueLayout.JAVA_INT_UNALIGNED, offB + NodeChild.OFFSET_LEAF_COUNT);
            if (aIdx >= 0) collectJobsInNode(aIdx, aLc, results);
            if (bIdx >= 0) collectJobsInNode(bIdx, bLc, results);
            if (ab) dispatchTestForNodesCollect(offA, offB, results);
        }
    }

    /**
     * Multithreaded inter-tree overlap testing context ({@code Tree.MultithreadedIntertreeTest<TOverlapHandler>}).
     */
    public static final class MultithreadedIntertreeTest<TOverlapHandler extends IOverlapHandler> {
        public final BufferPool Pool;
        private final AtomicInteger nextNodePair = new AtomicInteger(-1);
        public Tree TreeA;
        public Tree TreeB;
        public TOverlapHandler[] OverlapHandlers;
        private int leafThreshold;
        private QuickList<JobPair> jobs;

        public MultithreadedIntertreeTest(BufferPool pool) {
            this.Pool = pool;
            this.jobs = QuickList.empty(JobPair.CODEC);
        }

        public int JobCount() {
            return jobs.Count;
        }

        /**
         * Prepares jobs for an intertree overlap test between {@code treeA} and {@code treeB}.
         */
        public void PrepareJobs(Tree treeA, Tree treeB, TOverlapHandler[] overlapHandlers, int threadCount) {
            if (treeA.LeafCount == 0 || treeB.LeafCount == 0) {
                this.jobs = QuickList.empty(JobPair.CODEC);
                return;
            }
            assert overlapHandlers.length >= threadCount;
            float targetJobCount = Math.max(1f, 8f * threadCount);
            this.leafThreshold = (int) ((treeA.LeafCount + treeB.LeafCount) / targetJobCount);
            this.jobs = new QuickList<>((int) (targetJobCount * 2), Pool, JobPair.CODEC);
            this.nextNodePair.set(-1);
            this.OverlapHandlers = overlapHandlers;
            this.TreeA = treeA;
            this.TreeB = treeB;

            MemorySegment nodesA = treeA.Nodes.Memory;
            MemorySegment nodesB = treeB.Nodes.Memory;
            if (treeA.LeafCount >= 2 && treeB.LeafCount >= 2) {
                getJobsBetweenDifferentNodes(0, 0, overlapHandlers[0]);
            } else if (treeA.LeafCount == 1 && treeB.LeafCount >= 2) {
                if (NodeChild.intersectsSegment(nodesA, Node.OFFSET_A, nodesB, Node.OFFSET_A))
                    dispatchTestForNodesCollect(Node.OFFSET_A, Node.OFFSET_A, overlapHandlers[0]);
                if (NodeChild.intersectsSegment(nodesA, Node.OFFSET_A, nodesB, Node.OFFSET_B))
                    dispatchTestForNodesCollect(Node.OFFSET_A, Node.OFFSET_B, overlapHandlers[0]);
            } else if (treeA.LeafCount >= 2 && treeB.LeafCount == 1) {
                if (NodeChild.intersectsSegment(nodesA, Node.OFFSET_A, nodesB, Node.OFFSET_A))
                    dispatchTestForNodesCollect(Node.OFFSET_A, Node.OFFSET_A, overlapHandlers[0]);
                if (NodeChild.intersectsSegment(nodesA, Node.OFFSET_B, nodesB, Node.OFFSET_A))
                    dispatchTestForNodesCollect(Node.OFFSET_B, Node.OFFSET_A, overlapHandlers[0]);
            } else {
                if (NodeChild.intersectsSegment(nodesA, Node.OFFSET_A, nodesB, Node.OFFSET_A))
                    dispatchTestForNodesCollect(Node.OFFSET_A, Node.OFFSET_A, overlapHandlers[0]);
            }
        }

        /**
         * Cleans up after a multithreaded intertree test.
         */
        public void CompleteTest() {
            if (jobs.Span.Allocated()) {
                jobs.Dispose(Pool);
            }
        }

        public void ExecuteJob(int jobIndex, int workerIndex) {
            JobPair overlap = jobs.get(jobIndex);
            MemorySegment nodesA = TreeA.Nodes.Memory;
            MemorySegment nodesB = TreeB.Nodes.Memory;
            TOverlapHandler handler = OverlapHandlers[workerIndex];
            if (overlap.A >= 0) {
                if (overlap.B >= 0) {
                    getOverlapsBetweenDifferentIntertreeNodes(nodesA, nodesB, overlap.A, overlap.B, handler);
                } else {
                    int leafIndex = Tree.Encode(overlap.B);
                    Leaf leaf = TreeB.Leaves.get(leafIndex);
                    long childOff = Node.childByteOffset(leaf.NodeIndex(), leaf.ChildIndex());
                    testNodeAgainstLeaf(nodesA, nodesB, overlap.A, leafIndex, childOff, handler);
                }
            } else {
                int leafIndex = Tree.Encode(overlap.A);
                Leaf leaf = TreeA.Leaves.get(leafIndex);
                long childOff = Node.childByteOffset(leaf.NodeIndex(), leaf.ChildIndex());
                testLeafAgainstNodeIntertree(nodesA, nodesB, leafIndex, childOff, overlap.B, handler);
            }
        }

        /**
         * Executes a single worker of the multithreaded intertree test.
         */
        public void PairTest(int workerIndex) {
            assert workerIndex >= 0 && workerIndex < OverlapHandlers.length;
            int idx;
            while ((idx = nextNodePair.incrementAndGet()) < jobs.Count) {
                ExecuteJob(idx, workerIndex);
            }
        }

        private void dispatchTestForLeaf(boolean nodeOwnerIsA, int leafIndex, long leafChildOff, int nodeIndex, int nodeLeafCount, TOverlapHandler results) {
            if (nodeIndex < 0) {
                if (nodeOwnerIsA) results.Handle(Tree.Encode(nodeIndex), leafIndex);
                else results.Handle(leafIndex, Tree.Encode(nodeIndex));
            } else if (nodeLeafCount <= leafThreshold) {
                if (nodeOwnerIsA) jobs.Add(new JobPair(nodeIndex, Tree.Encode(leafIndex)), Pool);
                else jobs.Add(new JobPair(Tree.Encode(leafIndex), nodeIndex), Pool);
            } else {
                testLeafAgainstNodeCollect(nodeOwnerIsA, leafIndex, leafChildOff, nodeIndex, results);
            }
        }

        private void testLeafAgainstNodeCollect(boolean nodeOwnerIsA, int leafIndex, long leafChildOff, int nodeIndex, TOverlapHandler results) {
            MemorySegment ownerMem = nodeOwnerIsA ? TreeA.Nodes.Memory : TreeB.Nodes.Memory;
            MemorySegment leafMem = nodeOwnerIsA ? TreeB.Nodes.Memory : TreeA.Nodes.Memory;
            long offA = (long) nodeIndex * Node.BYTE_SIZE + Node.OFFSET_A;
            long offB = (long) nodeIndex * Node.BYTE_SIZE + Node.OFFSET_B;
            int aIdx = ownerMem.get(ValueLayout.JAVA_INT_UNALIGNED, offA + NodeChild.OFFSET_INDEX);
            int aLc = ownerMem.get(ValueLayout.JAVA_INT_UNALIGNED, offA + NodeChild.OFFSET_LEAF_COUNT);
            int bIdx = ownerMem.get(ValueLayout.JAVA_INT_UNALIGNED, offB + NodeChild.OFFSET_INDEX);
            int bLc = ownerMem.get(ValueLayout.JAVA_INT_UNALIGNED, offB + NodeChild.OFFSET_LEAF_COUNT);
            if (NodeChild.intersectsSegment(leafMem, leafChildOff, ownerMem, offA))
                dispatchTestForLeaf(nodeOwnerIsA, leafIndex, leafChildOff, aIdx, aLc, results);
            if (NodeChild.intersectsSegment(leafMem, leafChildOff, ownerMem, offB))
                dispatchTestForLeaf(nodeOwnerIsA, leafIndex, leafChildOff, bIdx, bLc, results);
        }

        private void dispatchTestForNodesCollect(long offA, long offB, TOverlapHandler results) {
            MemorySegment nodesA = TreeA.Nodes.Memory;
            MemorySegment nodesB = TreeB.Nodes.Memory;
            int aIdx = nodesA.get(ValueLayout.JAVA_INT_UNALIGNED, offA + NodeChild.OFFSET_INDEX);
            int bIdx = nodesB.get(ValueLayout.JAVA_INT_UNALIGNED, offB + NodeChild.OFFSET_INDEX);
            if (aIdx >= 0) {
                if (bIdx >= 0) {
                    int aLc = nodesA.get(ValueLayout.JAVA_INT_UNALIGNED, offA + NodeChild.OFFSET_LEAF_COUNT);
                    int bLc = nodesB.get(ValueLayout.JAVA_INT_UNALIGNED, offB + NodeChild.OFFSET_LEAF_COUNT);
                    if (aLc + bLc <= leafThreshold) jobs.Add(new JobPair(aIdx, bIdx), Pool);
                    else getJobsBetweenDifferentNodes(aIdx, bIdx, results);
                } else {
                    testLeafAgainstNodeCollect(true, Tree.Encode(bIdx), offB, aIdx, results);
                }
            } else if (bIdx >= 0) {
                testLeafAgainstNodeCollect(false, Tree.Encode(aIdx), offA, bIdx, results);
            } else {
                results.Handle(Tree.Encode(aIdx), Tree.Encode(bIdx));
            }
        }

        private void getJobsBetweenDifferentNodes(int nodeIndexA, int nodeIndexB, TOverlapHandler results) {
            MemorySegment nodesA = TreeA.Nodes.Memory;
            MemorySegment nodesB = TreeB.Nodes.Memory;
            long offAA = (long) nodeIndexA * Node.BYTE_SIZE + Node.OFFSET_A;
            long offAB = (long) nodeIndexA * Node.BYTE_SIZE + Node.OFFSET_B;
            long offBA = (long) nodeIndexB * Node.BYTE_SIZE + Node.OFFSET_A;
            long offBB = (long) nodeIndexB * Node.BYTE_SIZE + Node.OFFSET_B;
            if (NodeChild.intersectsSegment(nodesA, offAA, nodesB, offBA))
                dispatchTestForNodesCollect(offAA, offBA, results);
            if (NodeChild.intersectsSegment(nodesA, offAA, nodesB, offBB))
                dispatchTestForNodesCollect(offAA, offBB, results);
            if (NodeChild.intersectsSegment(nodesA, offAB, nodesB, offBA))
                dispatchTestForNodesCollect(offAB, offBA, results);
            if (NodeChild.intersectsSegment(nodesA, offAB, nodesB, offBB))
                dispatchTestForNodesCollect(offAB, offBB, results);
        }
    }
}
