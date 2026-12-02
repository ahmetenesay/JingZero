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

import net.chiretallyn.bepu.utilities.BoundingBox;
import net.chiretallyn.bepu.utilities.IThreadDispatcher;
import net.chiretallyn.bepu.utilities.Vector3;
import net.chiretallyn.bepu.utilities.collections.PrimitiveComparer;
import net.chiretallyn.bepu.utilities.collections.QuickList;
import net.chiretallyn.bepu.utilities.collections.QuickSort;
import net.chiretallyn.bepu.utilities.memory.BufferPool;
import net.chiretallyn.bepu.utilities.memory.UnmanagedCodec;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntConsumer;

/**
 * Companion implementation of {@code Tree_BinnedRefine.cs}, {@code Tree_RefineCommon.cs},
 * {@code Tree_RefinementScheduling.cs}, and {@code Tree_MultithreadedRefitRefine.cs}.
 */
final class TreeBinnedRefine {

    private TreeBinnedRefine() {
    }

    // =========================================================================
    // Subtree Collection (Tree_RefineCommon.cs)
    // =========================================================================

    static float collectSubtrees(
            Tree tree, int nodeIndex, int maximumSubtrees, SubtreeHeapEntry[] entries,
            QuickList<Integer> subtrees, QuickList<Integer> internalNodes) {
        Node node = tree.Nodes.get(nodeIndex);
        assert maximumSubtrees >= 2;
        SubtreeBinaryHeap priorityQueue = new SubtreeBinaryHeap(entries);
        priorityQueue.Insert(node, subtrees);

        float treeletCost = 0f;
        int[] remainingSpace = {maximumSubtrees - priorityQueue.Count - subtrees.Count};
        int[] highestIdx = new int[1];
        float[] highestCost = new float[1];
        while (priorityQueue.TryPop(tree.Metanodes, remainingSpace, subtrees, highestIdx, highestCost)) {
            treeletCost += highestCost[0];
            internalNodes.AddUnsafely(highestIdx[0]);
            Node expanded = tree.Nodes.get(highestIdx[0]);
            priorityQueue.Insert(expanded, subtrees);
        }
        for (int i = 0; i < priorityQueue.Count; ++i) {
            subtrees.AddUnsafely(priorityQueue.Entries[i].Index);
        }
        if (internalNodes.Count > 1) {
            QuickSort.Sort(internalNodes.Span, 0, internalNodes.Count - 1, PrimitiveComparer.INT);
        }
        return treeletCost;
    }

    // =========================================================================
    // Binned Refine (Tree_BinnedRefine.cs)
    // =========================================================================

    private static void findPartitionBinned(BinnedResources r, int start, int count, PartitionOut out) {
        BoundingBox centroidBB = new BoundingBox(new Vector3(r.Centroids[r.IndexMap[start]]), new Vector3(r.Centroids[r.IndexMap[start]]));
        for (int i = 1; i < count; ++i) {
            Vector3 c = r.Centroids[r.IndexMap[start + i]];
            centroidBB.Min.X = Math.min(c.X, centroidBB.Min.X);
            centroidBB.Min.Y = Math.min(c.Y, centroidBB.Min.Y);
            centroidBB.Min.Z = Math.min(c.Z, centroidBB.Min.Z);
            centroidBB.Max.X = Math.max(c.X, centroidBB.Max.X);
            centroidBB.Max.Y = Math.max(c.Y, centroidBB.Max.Y);
            centroidBB.Max.Z = Math.max(c.Z, centroidBB.Max.Z);
        }

        float spanX = centroidBB.Max.X - centroidBB.Min.X;
        float spanY = centroidBB.Max.Y - centroidBB.Min.Y;
        float spanZ = centroidBB.Max.Z - centroidBB.Min.Z;
        final float epsilon = 1e-12f;
        if (spanX < epsilon && spanY < epsilon && spanZ < epsilon) {
            int splitIndex = count / 2;
            out.a.Min.set(Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE);
            out.a.Max.set(-Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE);
            out.b.Min.set(Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE);
            out.b.Max.set(-Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE);
            out.leafCountA = 0;
            out.leafCountB = 0;
            for (int i = 0; i < splitIndex; ++i) {
                int idx = r.IndexMap[start + i];
                BoundingBox.CreateMerged(out.a, r.BoundingBoxes[idx], out.a);
                out.leafCountA += r.LeafCounts[idx];
            }
            for (int i = splitIndex; i < count; ++i) {
                int idx = r.IndexMap[start + i];
                BoundingBox.CreateMerged(out.b, r.BoundingBoxes[idx], out.b);
                out.leafCountB += r.LeafCounts[idx];
            }
            out.splitIndex = splitIndex + start;
            return;
        }

        int binCount = (int) Math.min(BinnedResources.MaximumBinCount, Math.max(count * 0.25f, 2f));
        float invX = spanX > epsilon ? binCount / spanX : 0f;
        float invY = spanY > epsilon ? binCount / spanY : 0f;
        float invZ = spanZ > epsilon ? binCount / spanZ : 0f;
        float maxBin = binCount - 1;

        for (int i = 0; i < binCount; ++i) {
            r.BinBoundingBoxesX[i].Min.set(Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE);
            r.BinBoundingBoxesX[i].Max.set(-Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE);
            r.BinBoundingBoxesY[i].Min.set(Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE);
            r.BinBoundingBoxesY[i].Max.set(-Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE);
            r.BinBoundingBoxesZ[i].Min.set(Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE);
            r.BinBoundingBoxesZ[i].Max.set(-Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE);
            r.BinSubtreeCountsX[i] = 0;
            r.BinSubtreeCountsY[i] = 0;
            r.BinSubtreeCountsZ[i] = 0;
            r.BinLeafCountsX[i] = 0;
            r.BinLeafCountsY[i] = 0;
            r.BinLeafCountsZ[i] = 0;
        }

        for (int i = 0; i < count; ++i) {
            int stIdx = r.IndexMap[start + i];
            Vector3 c = r.Centroids[stIdx];
            int x = (int) Math.min(Math.max(0f, (c.X - centroidBB.Min.X) * invX), maxBin);
            int y = (int) Math.min(Math.max(0f, (c.Y - centroidBB.Min.Y) * invY), maxBin);
            int z = (int) Math.min(Math.max(0f, (c.Z - centroidBB.Min.Z) * invZ), maxBin);
            r.SubtreeBinIndicesX[i] = x;
            r.SubtreeBinIndicesY[i] = y;
            r.SubtreeBinIndicesZ[i] = z;

            int lc = r.LeafCounts[stIdx];
            BoundingBox bb = r.BoundingBoxes[stIdx];
            r.BinLeafCountsX[x] += lc;
            r.BinLeafCountsY[y] += lc;
            r.BinLeafCountsZ[z] += lc;
            ++r.BinSubtreeCountsX[x];
            ++r.BinSubtreeCountsY[y];
            ++r.BinSubtreeCountsZ[z];
            BoundingBox.CreateMerged(r.BinBoundingBoxesX[x], bb, r.BinBoundingBoxesX[x]);
            BoundingBox.CreateMerged(r.BinBoundingBoxesY[y], bb, r.BinBoundingBoxesY[y]);
            BoundingBox.CreateMerged(r.BinBoundingBoxesZ[z], bb, r.BinBoundingBoxesZ[z]);
        }

        int lastIdx = binCount - 1;
        r.ALeafCountsX[0] = r.BinLeafCountsX[0];
        r.ALeafCountsY[0] = r.BinLeafCountsY[0];
        r.ALeafCountsZ[0] = r.BinLeafCountsZ[0];
        r.AMergedX[0].Min.set(r.BinBoundingBoxesX[0].Min);
        r.AMergedX[0].Max.set(r.BinBoundingBoxesX[0].Max);
        r.AMergedY[0].Min.set(r.BinBoundingBoxesY[0].Min);
        r.AMergedY[0].Max.set(r.BinBoundingBoxesY[0].Max);
        r.AMergedZ[0].Min.set(r.BinBoundingBoxesZ[0].Min);
        r.AMergedZ[0].Max.set(r.BinBoundingBoxesZ[0].Max);

        for (int i = 1; i < lastIdx; ++i) {
            int p = i - 1;
            r.ALeafCountsX[i] = r.BinLeafCountsX[i] + r.ALeafCountsX[p];
            r.ALeafCountsY[i] = r.BinLeafCountsY[i] + r.ALeafCountsY[p];
            r.ALeafCountsZ[i] = r.BinLeafCountsZ[i] + r.ALeafCountsZ[p];
            BoundingBox.CreateMerged(r.AMergedX[p], r.BinBoundingBoxesX[i], r.AMergedX[i]);
            BoundingBox.CreateMerged(r.AMergedY[p], r.BinBoundingBoxesY[i], r.AMergedY[i]);
            BoundingBox.CreateMerged(r.AMergedZ[p], r.BinBoundingBoxesZ[i], r.AMergedZ[i]);
        }

        BoundingBox bMergedX = new BoundingBox(new Vector3(Float.MAX_VALUE), new Vector3(-Float.MAX_VALUE));
        BoundingBox bMergedY = new BoundingBox(new Vector3(Float.MAX_VALUE), new Vector3(-Float.MAX_VALUE));
        BoundingBox bMergedZ = new BoundingBox(new Vector3(Float.MAX_VALUE), new Vector3(-Float.MAX_VALUE));
        int bLcX = 0, bLcY = 0, bLcZ = 0;

        int bestAxis = 0;
        float bestCost = Float.MAX_VALUE;
        int binSplitIndex = 1;
        out.leafCountA = 0;
        out.leafCountB = 0;

        for (int i = lastIdx; i >= 1; --i) {
            int aIdx = i - 1;
            BoundingBox.CreateMerged(bMergedX, r.BinBoundingBoxesX[i], bMergedX);
            BoundingBox.CreateMerged(bMergedY, r.BinBoundingBoxesY[i], bMergedY);
            BoundingBox.CreateMerged(bMergedZ, r.BinBoundingBoxesZ[i], bMergedZ);
            bLcX += r.BinLeafCountsX[i];
            bLcY += r.BinLeafCountsY[i];
            bLcZ += r.BinLeafCountsZ[i];

            float costX = (bLcX > 0 && r.ALeafCountsX[aIdx] > 0)
                    ? r.ALeafCountsX[aIdx] * Tree.ComputeBoundsMetric(r.AMergedX[aIdx]) + bLcX * Tree.ComputeBoundsMetric(bMergedX)
                    : Float.MAX_VALUE;
            float costY = (bLcY > 0 && r.ALeafCountsY[aIdx] > 0)
                    ? r.ALeafCountsY[aIdx] * Tree.ComputeBoundsMetric(r.AMergedY[aIdx]) + bLcY * Tree.ComputeBoundsMetric(bMergedY)
                    : Float.MAX_VALUE;
            float costZ = (bLcZ > 0 && r.ALeafCountsZ[aIdx] > 0)
                    ? r.ALeafCountsZ[aIdx] * Tree.ComputeBoundsMetric(r.AMergedZ[aIdx]) + bLcZ * Tree.ComputeBoundsMetric(bMergedZ)
                    : Float.MAX_VALUE;

            if (costX < costY && costX < costZ) {
                if (costX < bestCost) {
                    bestAxis = 0;
                    bestCost = costX;
                    binSplitIndex = i;
                    out.a.Min.set(r.AMergedX[aIdx].Min);
                    out.a.Max.set(r.AMergedX[aIdx].Max);
                    out.b.Min.set(bMergedX.Min);
                    out.b.Max.set(bMergedX.Max);
                    out.leafCountA = r.ALeafCountsX[aIdx];
                    out.leafCountB = bLcX;
                }
            } else if (costY < costZ) {
                if (costY < bestCost) {
                    bestAxis = 1;
                    bestCost = costY;
                    binSplitIndex = i;
                    out.a.Min.set(r.AMergedY[aIdx].Min);
                    out.a.Max.set(r.AMergedY[aIdx].Max);
                    out.b.Min.set(bMergedY.Min);
                    out.b.Max.set(bMergedY.Max);
                    out.leafCountA = r.ALeafCountsY[aIdx];
                    out.leafCountB = bLcY;
                }
            } else {
                if (costZ < bestCost) {
                    bestAxis = 2;
                    bestCost = costZ;
                    binSplitIndex = i;
                    out.a.Min.set(r.AMergedZ[aIdx].Min);
                    out.a.Max.set(r.AMergedZ[aIdx].Max);
                    out.b.Min.set(bMergedZ.Min);
                    out.b.Max.set(bMergedZ.Max);
                    out.leafCountA = r.ALeafCountsZ[aIdx];
                    out.leafCountB = bLcZ;
                }
            }
        }

        int[] bestBinCounts = bestAxis == 0 ? r.BinSubtreeCountsX : (bestAxis == 1 ? r.BinSubtreeCountsY : r.BinSubtreeCountsZ);
        int[] bestSubtreeBins = bestAxis == 0 ? r.SubtreeBinIndicesX : (bestAxis == 1 ? r.SubtreeBinIndicesY : r.SubtreeBinIndicesZ);

        r.BinStartIndices[0] = 0;
        r.BinSubtreeCountsSecondPass[0] = 0;
        for (int i = 1; i < binCount; ++i) {
            r.BinStartIndices[i] = r.BinStartIndices[i - 1] + bestBinCounts[i - 1];
            r.BinSubtreeCountsSecondPass[i] = 0;
        }
        for (int i = 0; i < count; ++i) {
            int bi = bestSubtreeBins[i];
            r.TempIndexMap[r.BinStartIndices[bi] + r.BinSubtreeCountsSecondPass[bi]++] = r.IndexMap[start + i];
        }
        System.arraycopy(r.TempIndexMap, 0, r.IndexMap, start, count);
        out.splitIndex = r.BinStartIndices[binSplitIndex] + start;
    }

    private static int createStagingNodeBinned(BinnedResources r, int start, int count, int[] stagingNodeCount, float[] outCost) {
        int stagingIdx = stagingNodeCount[0]++;
        Node stagingNode = r.StagingNodes[stagingIdx];
        if (count <= 2) {
            for (int i = 0; i < count; ++i) {
                int stIdx = r.IndexMap[start + i];
                NodeChild ch = stagingNode.child(i);
                ch.setBounds(r.BoundingBoxes[stIdx]);
                ch.LeafCount = r.LeafCounts[stIdx];
                ch.Index = Tree.Encode(stIdx);
            }
            outCost[0] = 0f;
            return stagingIdx;
        }

        PartitionOut part = new PartitionOut();
        findPartitionBinned(r, start, count, part);
        stagingNode.A.setBounds(part.a);
        stagingNode.B.setBounds(part.b);
        stagingNode.A.LeafCount = part.leafCountA;
        stagingNode.B.LeafCount = part.leafCountB;

        int stCountA = part.splitIndex - start;
        int stCountB = start + count - part.splitIndex;
        float[] costA = new float[1];
        float[] costB = new float[1];
        if (stCountA > 1) {
            stagingNode.A.Index = createStagingNodeBinned(r, start, stCountA, stagingNodeCount, costA);
            costA[0] += Tree.ComputeBoundsMetric(part.a);
        } else {
            stagingNode.A.Index = Tree.Encode(r.IndexMap[start]);
        }
        if (stCountB > 1) {
            stagingNode.B.Index = createStagingNodeBinned(r, part.splitIndex, stCountB, stagingNodeCount, costB);
            costB[0] += Tree.ComputeBoundsMetric(part.b);
        } else {
            stagingNode.B.Index = Tree.Encode(r.IndexMap[part.splitIndex]);
        }
        outCost[0] = costA[0] + costB[0];
        return stagingIdx;
    }

    private static void reifyChildren(Tree tree, int internalNodeIndex, Node[] stagingNodes, QuickList<Integer> subtrees, QuickList<Integer> treeletInternalNodes, int[] nextIdx) {
        Node internalNode = tree.Nodes.get(internalNodeIndex);
        for (int i = 0; i < 2; ++i) {
            NodeChild child = internalNode.child(i);
            if (child.Index >= 0) {
                child.Index = reifyStagingNode(tree, internalNodeIndex, i, stagingNodes, child.Index, subtrees, treeletInternalNodes, nextIdx);
            } else {
                int subtreeIndex = subtrees.get(Tree.Encode(child.Index));
                child.Index = subtreeIndex;
                if (subtreeIndex >= 0) {
                    Metanode.setParentAndIndex(tree.Metanodes, subtreeIndex, internalNodeIndex, i);
                } else {
                    tree.Leaves.setInt(Tree.Encode(subtreeIndex), Leaf.pack(internalNodeIndex, i));
                }
            }
        }
        tree.Nodes.set(internalNodeIndex, internalNode);
    }

    private static int reifyStagingNode(Tree tree, int parent, int indexInParent, Node[] stagingNodes, int stagingNodeIndex,
                                        QuickList<Integer> subtrees, QuickList<Integer> treeletInternalNodes, int[] nextIdx) {
        int internalNodeIndex = treeletInternalNodes.get(nextIdx[0]++);
        tree.Nodes.set(internalNodeIndex, stagingNodes[stagingNodeIndex]);
        Metanode.setAll(tree.Metanodes, internalNodeIndex, parent, indexInParent, 0);
        reifyChildren(tree, internalNodeIndex, stagingNodes, subtrees, treeletInternalNodes, nextIdx);
        return internalNodeIndex;
    }

    static void binnedRefine(Tree tree, int nodeIndex, QuickList<Integer> subtreeReferences, int maximumSubtrees,
                             QuickList<Integer> treeletInternalNodes, BinnedResources resources, BufferPool pool) {
        collectSubtrees(tree, nodeIndex, maximumSubtrees, resources.SubtreeHeapEntries, subtreeReferences, treeletInternalNodes);

        MemorySegment nodesMem = tree.Nodes.Memory;
        for (int i = 0; i < subtreeReferences.Count; ++i) {
            resources.IndexMap[i] = i;
            int refIdx = subtreeReferences.get(i);
            long childOff;
            int lc;
            if (refIdx >= 0) {
                int p = Metanode.getParent(tree.Metanodes, refIdx);
                int iip = Metanode.getIndexInParent(tree.Metanodes, refIdx);
                childOff = Node.childByteOffset(p, iip);
                lc = nodesMem.get(ValueLayout.JAVA_INT_UNALIGNED, childOff + NodeChild.OFFSET_LEAF_COUNT);
            } else {
                int packed = tree.Leaves.getInt(Tree.Encode(refIdx));
                childOff = Node.childByteOffset(Leaf.unpackNodeIndex(packed), Leaf.unpackChildIndex(packed));
                lc = 1;
            }
            float minX = nodesMem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, childOff + NodeChild.OFFSET_MIN_X);
            float minY = nodesMem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, childOff + NodeChild.OFFSET_MIN_Y);
            float minZ = nodesMem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, childOff + NodeChild.OFFSET_MIN_Z);
            float maxX = nodesMem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, childOff + NodeChild.OFFSET_MAX_X);
            float maxY = nodesMem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, childOff + NodeChild.OFFSET_MAX_Y);
            float maxZ = nodesMem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, childOff + NodeChild.OFFSET_MAX_Z);
            resources.BoundingBoxes[i].Min.set(minX, minY, minZ);
            resources.BoundingBoxes[i].Max.set(maxX, maxY, maxZ);
            resources.Centroids[i].set(minX + maxX, minY + maxY, minZ + maxZ);
            resources.LeafCounts[i] = lc;
        }

        int[] stagingNodeCount = {0};
        float[] newCost = new float[1];
        createStagingNodeBinned(resources, 0, subtreeReferences.Count, stagingNodeCount, newCost);
        resources.RefineFlags[0] = Metanode.getRefineFlag(tree.Metanodes, nodeIndex);

        // Reify staging root (do not touch treelet root's parent/indexInParent)
        tree.Nodes.set(nodeIndex, resources.StagingNodes[0]);
        int[] nextIdx = {0};
        reifyChildren(tree, nodeIndex, resources.StagingNodes, subtreeReferences, treeletInternalNodes, nextIdx);
        tree.markEmbreeDirty();
    }

    static float refitAndMeasure(Tree tree, long childOff) {
        MemorySegment mem = tree.Nodes.Memory;
        float preMetric = Tree.computeBoundsMetric(mem, childOff);
        int nodeIdx = mem.get(ValueLayout.JAVA_INT_UNALIGNED, childOff + NodeChild.OFFSET_INDEX);
        long offA = (long) nodeIdx * Node.BYTE_SIZE + Node.OFFSET_A;
        long offB = (long) nodeIdx * Node.BYTE_SIZE + Node.OFFSET_B;
        float childChange = 0f;
        if (mem.get(ValueLayout.JAVA_INT_UNALIGNED, offA + NodeChild.OFFSET_INDEX) >= 0) {
            childChange += refitAndMeasure(tree, offA);
        }
        if (mem.get(ValueLayout.JAVA_INT_UNALIGNED, offB + NodeChild.OFFSET_INDEX) >= 0) {
            childChange += refitAndMeasure(tree, offB);
        }
        mergeBounds(mem, offA, offB, childOff);
        float postMetric = Tree.computeBoundsMetric(mem, childOff);
        return postMetric - preMetric + childChange;
    }

    // =========================================================================
    // Refinement Scheduling (Tree_RefinementScheduling.cs)
    // =========================================================================

    static float refitAndMark(Tree tree, long childOff, int leafCountThreshold, QuickList<Integer> refinementCandidates, BufferPool pool) {
        MemorySegment mem = tree.Nodes.Memory;
        float preMetric = Tree.computeBoundsMetric(mem, childOff);
        int nodeIdx = mem.get(ValueLayout.JAVA_INT_UNALIGNED, childOff + NodeChild.OFFSET_INDEX);
        long offA = (long) nodeIdx * Node.BYTE_SIZE + Node.OFFSET_A;
        long offB = (long) nodeIdx * Node.BYTE_SIZE + Node.OFFSET_B;
        float childChange = 0f;

        int aIdx = mem.get(ValueLayout.JAVA_INT_UNALIGNED, offA + NodeChild.OFFSET_INDEX);
        if (aIdx >= 0) {
            if (mem.get(ValueLayout.JAVA_INT_UNALIGNED, offA + NodeChild.OFFSET_LEAF_COUNT) <= leafCountThreshold) {
                refinementCandidates.Add(aIdx, pool);
                childChange += refitAndMeasure(tree, offA);
            } else {
                childChange += refitAndMark(tree, offA, leafCountThreshold, refinementCandidates, pool);
            }
        }
        int bIdx = mem.get(ValueLayout.JAVA_INT_UNALIGNED, offB + NodeChild.OFFSET_INDEX);
        if (bIdx >= 0) {
            if (mem.get(ValueLayout.JAVA_INT_UNALIGNED, offB + NodeChild.OFFSET_LEAF_COUNT) <= leafCountThreshold) {
                refinementCandidates.Add(bIdx, pool);
                childChange += refitAndMeasure(tree, offB);
            } else {
                childChange += refitAndMark(tree, offB, leafCountThreshold, refinementCandidates, pool);
            }
        }
        mergeBounds(mem, offA, offB, childOff);
        float postMetric = Tree.computeBoundsMetric(mem, childOff);
        return postMetric - preMetric + childChange;
    }

    private static float refitAndMarkRoot(Tree tree, int leafCountThreshold, QuickList<Integer> refinementCandidates, BufferPool pool) {
        MemorySegment mem = tree.Nodes.Memory;
        float childChange = 0f;
        float mMinX = Float.MAX_VALUE, mMinY = Float.MAX_VALUE, mMinZ = Float.MAX_VALUE;
        float mMaxX = -Float.MAX_VALUE, mMaxY = -Float.MAX_VALUE, mMaxZ = -Float.MAX_VALUE;
        for (int i = 0; i < 2; ++i) {
            long off = Node.childByteOffset(0, i);
            int cIdx = mem.get(ValueLayout.JAVA_INT_UNALIGNED, off + NodeChild.OFFSET_INDEX);
            if (cIdx >= 0) {
                if (mem.get(ValueLayout.JAVA_INT_UNALIGNED, off + NodeChild.OFFSET_LEAF_COUNT) <= leafCountThreshold) {
                    refinementCandidates.Add(cIdx, pool);
                    childChange += refitAndMeasure(tree, off);
                } else {
                    childChange += refitAndMark(tree, off, leafCountThreshold, refinementCandidates, pool);
                }
            }
            mMinX = Math.min(mMinX, mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + NodeChild.OFFSET_MIN_X));
            mMinY = Math.min(mMinY, mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + NodeChild.OFFSET_MIN_Y));
            mMinZ = Math.min(mMinZ, mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + NodeChild.OFFSET_MIN_Z));
            mMaxX = Math.max(mMaxX, mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + NodeChild.OFFSET_MAX_X));
            mMaxY = Math.max(mMaxY, mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + NodeChild.OFFSET_MAX_Y));
            mMaxZ = Math.max(mMaxZ, mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + NodeChild.OFFSET_MAX_Z));
        }
        float postMetric = TreeBinnedBuilder.computeBoundsMetric(mMinX, mMinY, mMinZ, mMaxX, mMaxY, mMaxZ);
        return postMetric >= 1e-10f ? childChange / postMetric : 0f;
    }

    private static void mergeBounds(MemorySegment mem, long offA, long offB, long dstOff) {
        mem.set(ValueLayout.JAVA_FLOAT_UNALIGNED, dstOff + NodeChild.OFFSET_MIN_X,
                Math.min(mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offA + NodeChild.OFFSET_MIN_X), mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offB + NodeChild.OFFSET_MIN_X)));
        mem.set(ValueLayout.JAVA_FLOAT_UNALIGNED, dstOff + NodeChild.OFFSET_MIN_Y,
                Math.min(mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offA + NodeChild.OFFSET_MIN_Y), mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offB + NodeChild.OFFSET_MIN_Y)));
        mem.set(ValueLayout.JAVA_FLOAT_UNALIGNED, dstOff + NodeChild.OFFSET_MIN_Z,
                Math.min(mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offA + NodeChild.OFFSET_MIN_Z), mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offB + NodeChild.OFFSET_MIN_Z)));
        mem.set(ValueLayout.JAVA_FLOAT_UNALIGNED, dstOff + NodeChild.OFFSET_MAX_X,
                Math.max(mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offA + NodeChild.OFFSET_MAX_X), mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offB + NodeChild.OFFSET_MAX_X)));
        mem.set(ValueLayout.JAVA_FLOAT_UNALIGNED, dstOff + NodeChild.OFFSET_MAX_Y,
                Math.max(mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offA + NodeChild.OFFSET_MAX_Y), mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offB + NodeChild.OFFSET_MAX_Y)));
        mem.set(ValueLayout.JAVA_FLOAT_UNALIGNED, dstOff + NodeChild.OFFSET_MAX_Z,
                Math.max(mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offA + NodeChild.OFFSET_MAX_Z), mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offB + NodeChild.OFFSET_MAX_Z)));
    }

    static void getRefitAndMarkTuning(Tree tree, int[] out) {
        int maximumSubtrees = Math.max(2, (int) (Math.sqrt(tree.LeafCount) * 3.0));
        int estimatedCandidates = Math.max(1, (tree.LeafCount * 2) / maximumSubtrees);
        int threshold = Math.min(tree.LeafCount, maximumSubtrees);
        out[0] = maximumSubtrees;
        out[1] = estimatedCandidates;
        out[2] = threshold;
    }

    static void getRefineTuning(Tree tree, int frameIndex, int refinementCandidatesCount, float refineAggressivenessScale, float costChange, int[] out) {
        if (Float.isNaN(costChange) || Float.isInfinite(costChange)) {
            throw new IllegalStateException("The change in tree cost is an invalid value, strongly implying the tree bounds have been corrupted by infinities or NaNs.");
        }
        float refineAggressiveness = Math.max(0f, costChange * refineAggressivenessScale);
        float refinePortion = Math.min(1f, refineAggressiveness * 0.25f);
        float targetRefinementScale = Math.min(tree.NodeCount,
                Math.max(2f, (float) Math.ceil(refinementCandidatesCount * refineAggressivenessScale * 0.03f)) + refinementCandidatesCount * refinePortion);
        int period = Math.max(1, (int) (refinementCandidatesCount / targetRefinementScale));
        int offset = Math.floorMod(frameIndex * 236887691L + 104395303L, Math.max(1, refinementCandidatesCount));
        int targetCount = Math.min(refinementCandidatesCount, (int) targetRefinementScale);
        out[0] = targetCount;
        out[1] = period;
        out[2] = offset;
    }

    static void refitAndRefine(Tree tree, BufferPool pool, int frameIndex, float refineAggressivenessScale) {
        if (tree.LeafCount <= 2) return;
        int[] markTuning = new int[3];
        getRefitAndMarkTuning(tree, markTuning);
        int maximumSubtrees = markTuning[0];
        int estimatedCandidates = markTuning[1];
        int leafCountThreshold = markTuning[2];

        QuickList<Integer> refinementCandidates = new QuickList<>(estimatedCandidates, pool, UnmanagedCodec.INT);
        float costChange = refitAndMarkRoot(tree, leafCountThreshold, refinementCandidates, pool);

        int[] refineTuning = new int[3];
        getRefineTuning(tree, frameIndex, refinementCandidates.Count, refineAggressivenessScale, costChange, refineTuning);
        int targetRefinementCount = refineTuning[0];
        int period = refineTuning[1];
        int offset = refineTuning[2];

        QuickList<Integer> refinementTargets = new QuickList<>(Math.max(1, targetRefinementCount + 1), pool, UnmanagedCodec.INT);
        int index = offset;
        for (int i = 0; i < targetRefinementCount - 1; ++i) {
            index += period;
            if (index >= refinementCandidates.Count) index -= refinementCandidates.Count;
            int cand = refinementCandidates.get(index);
            if (Metanode.getRefineFlag(tree.Metanodes, cand) == 0) {
                refinementTargets.AddUnsafely(cand);
                Metanode.setRefineFlag(tree.Metanodes, cand, 1);
            }
        }
        refinementCandidates.Dispose(pool);
        if (Metanode.getRefineFlag(tree.Metanodes, 0) == 0) {
            refinementTargets.AddUnsafely(0);
            Metanode.setRefineFlag(tree.Metanodes, 0, 1);
        }

        QuickList<Integer> subtreeReferences = new QuickList<>(maximumSubtrees, pool, UnmanagedCodec.INT);
        QuickList<Integer> treeletInternalNodes = new QuickList<>(maximumSubtrees, pool, UnmanagedCodec.INT);
        BinnedResources resources = new BinnedResources(maximumSubtrees);

        for (int i = 0; i < refinementTargets.Count; ++i) {
            subtreeReferences.Count = 0;
            treeletInternalNodes.Count = 0;
            int target = refinementTargets.get(i);
            binnedRefine(tree, target, subtreeReferences, maximumSubtrees, treeletInternalNodes, resources, pool);
            Metanode.setRefineFlag(tree.Metanodes, target, 0);
        }

        subtreeReferences.Dispose(pool);
        treeletInternalNodes.Dispose(pool);
        refinementTargets.Dispose(pool);
        tree.markEmbreeDirty();
    }

    private static final class PartitionOut {
        final BoundingBox a = new BoundingBox();
        final BoundingBox b = new BoundingBox();
        int splitIndex;
        int leafCountA;
        int leafCountB;
    }

    // =========================================================================
    // Multithreaded Refit & Refine (Tree_MultithreadedRefitRefine.cs)
    // =========================================================================

    /**
     * Caches input and output for the multithreaded execution of a tree's refit and refinement operations.
     */
    public static final class RefitAndRefineMultithreadedContext {
        private final AtomicInteger refitNodeIndex = new AtomicInteger(-1);
        private final IntConsumer refitAndMarkAction;
        private final AtomicInteger refineIndex = new AtomicInteger(-1);
        private final IntConsumer refineAction;
        public QuickList<Integer> RefitNodes;
        public QuickList<Integer> RefinementTargets;
        public int MaximumSubtrees;
        private Tree tree;
        private volatile float refitCostChange;
        private int refinementLeafCountThreshold;
        private QuickList<Integer>[] refinementCandidates;
        private IThreadDispatcher threadDispatcher;

        public RefitAndRefineMultithreadedContext() {
            this.refitAndMarkAction = this::RefitAndMarkForWorker;
            this.refineAction = this::RefineForWorker;
            this.RefitNodes = QuickList.empty(UnmanagedCodec.INT);
            this.RefinementTargets = QuickList.empty(UnmanagedCodec.INT);
        }

        @SuppressWarnings("unchecked")
        public void CreateRefitAndMarkJobs(Tree tree, BufferPool pool, IThreadDispatcher threadDispatcher) {
            if (tree.LeafCount <= 2) {
                this.tree = tree;
                this.RefitNodes = QuickList.empty(UnmanagedCodec.INT);
                return;
            }
            this.threadDispatcher = threadDispatcher;
            this.tree = tree;
            int tc = threadDispatcher.ThreadCount();
            this.refinementCandidates = new QuickList[tc];
            int[] tuning = new int[3];
            getRefitAndMarkTuning(tree, tuning);
            this.MaximumSubtrees = tuning[0];
            int estimated = tuning[1];
            this.refinementLeafCountThreshold = tuning[2];

            this.RefitNodes = new QuickList<>(this.MaximumSubtrees, pool, UnmanagedCodec.INT);
            for (int i = 0; i < tc; ++i) {
                this.refinementCandidates[i] = new QuickList<>(estimated, threadDispatcher.WorkerPools().get(i), UnmanagedCodec.INT);
            }

            int mtThreshold = Math.max(this.refinementLeafCountThreshold, tree.LeafCount / Math.max(1, tc * 2));
            collectNodesForMultithreadedRefit(0, mtThreshold, this.RefitNodes, this.refinementLeafCountThreshold,
                    this.refinementCandidates[0], pool, threadDispatcher.WorkerPools().get(0));
            this.refitNodeIndex.set(-1);
        }

        public void CreateRefinementJobs(BufferPool pool, int frameIndex, float refineAggressivenessScale) {
            if (tree == null || tree.LeafCount <= 2) {
                this.RefinementTargets = QuickList.empty(UnmanagedCodec.INT);
                return;
            }
            int tc = threadDispatcher.ThreadCount();
            int candCount = 0;
            for (int i = 0; i < tc; ++i) candCount += refinementCandidates[i].Count;

            int[] tuning = new int[3];
            getRefineTuning(tree, frameIndex, candCount, refineAggressivenessScale, refitCostChange, tuning);
            int targetCount = tuning[0];
            int period = tuning[1];
            int offset = tuning[2];

            this.RefinementTargets = new QuickList<>(Math.max(1, targetCount + 1), pool, UnmanagedCodec.INT);
            int currentCandIdx = 0;
            int index = offset;
            if (candCount > 0) {
                for (int i = 0; i < targetCount - 1; ++i) {
                    index += period;
                    while (index >= refinementCandidates[currentCandIdx].Count) {
                        index -= refinementCandidates[currentCandIdx].Count;
                        if (++currentCandIdx >= tc) currentCandIdx = 0;
                    }
                    int nodeIndex = refinementCandidates[currentCandIdx].get(index);
                    if (Metanode.getRefineFlag(tree.Metanodes, nodeIndex) == 0) {
                        RefinementTargets.AddUnsafely(nodeIndex);
                        Metanode.setRefineFlag(tree.Metanodes, nodeIndex, 1);
                    }
                }
            }
            if (Metanode.getRefineFlag(tree.Metanodes, 0) != 1) {
                RefinementTargets.AddUnsafely(0);
                Metanode.setRefineFlag(tree.Metanodes, 0, 1);
            }
            this.refineIndex.set(-1);
        }

        public void CleanUpForRefitAndRefine(BufferPool pool) {
            if (tree == null || tree.LeafCount <= 2) {
                tree = null;
                return;
            }
            for (int i = 0; i < RefinementTargets.Count; ++i) {
                Metanode.setRefineFlag(tree.Metanodes, RefinementTargets.get(i), 0);
            }
            for (int i = 0; i < threadDispatcher.ThreadCount(); ++i) {
                refinementCandidates[i].Dispose(threadDispatcher.WorkerPools().get(i));
            }
            refinementCandidates = null;
            if (RefitNodes.Span.Allocated()) RefitNodes.Dispose(pool);
            if (RefinementTargets.Span.Allocated()) RefinementTargets.Dispose(pool);
            tree.markEmbreeDirty();
            tree = null;
            threadDispatcher = null;
        }

        public void RefitAndRefine(Tree tree, BufferPool pool, IThreadDispatcher threadDispatcher, int frameIndex, float refineAggressivenessScale) {
            CreateRefitAndMarkJobs(tree, pool, threadDispatcher);
            threadDispatcher.DispatchWorkers(refitAndMarkAction, RefitNodes.Count);
            CreateRefinementJobs(pool, frameIndex, refineAggressivenessScale);
            threadDispatcher.DispatchWorkers(refineAction, RefinementTargets.Count);
            CleanUpForRefitAndRefine(pool);
        }

        public void RefitAndRefine(Tree tree, BufferPool pool, IThreadDispatcher threadDispatcher, int frameIndex) {
            RefitAndRefine(tree, pool, threadDispatcher, frameIndex, 1f);
        }

        private void collectNodesForMultithreadedRefit(
                int nodeIndex, int mtThreshold, QuickList<Integer> refitAndMarkTargets,
                int refineThreshold, QuickList<Integer> candidates, BufferPool pool, BufferPool threadPool) {
            MemorySegment mem = tree.Nodes.Memory;
            for (int i = 0; i < 2; ++i) {
                long off = Node.childByteOffset(nodeIndex, i);
                int cIdx = mem.get(ValueLayout.JAVA_INT_UNALIGNED, off + NodeChild.OFFSET_INDEX);
                if (cIdx >= 0) {
                    Metanode.setRefineFlag(tree.Metanodes, nodeIndex, Metanode.getRefineFlag(tree.Metanodes, nodeIndex) + 1);
                    int lc = mem.get(ValueLayout.JAVA_INT_UNALIGNED, off + NodeChild.OFFSET_LEAF_COUNT);
                    if (lc <= mtThreshold) {
                        if (lc <= refineThreshold) {
                            candidates.Add(cIdx, threadPool);
                            refitAndMarkTargets.Add(Tree.Encode(cIdx), pool);
                        } else {
                            refitAndMarkTargets.Add(cIdx, pool);
                        }
                    } else {
                        collectNodesForMultithreadedRefit(cIdx, mtThreshold, refitAndMarkTargets, refineThreshold, candidates, pool, threadPool);
                    }
                }
            }
        }

        public void ExecuteRefitAndMarkJob(BufferPool threadPool, int workerIndex, int refitIdx) {
            int nodeIndex = RefitNodes.get(refitIdx);
            boolean shouldUseMark = nodeIndex >= 0;
            if (!shouldUseMark) nodeIndex = Tree.Encode(nodeIndex);

            int parentIdx = Metanode.getParent(tree.Metanodes, nodeIndex);
            int idxInParent = Metanode.getIndexInParent(tree.Metanodes, nodeIndex);
            long childInParentOff = Node.childByteOffset(parentIdx, idxInParent);

            float costChange = shouldUseMark
                    ? refitAndMark(tree, childInParentOff, refinementLeafCountThreshold, refinementCandidates[workerIndex], threadPool)
                    : refitAndMeasure(tree, childInParentOff);
            Metanode.setLocalCostChange(tree.Metanodes, nodeIndex, costChange);

            int curNode = parentIdx;
            MemorySegment mem = tree.Nodes.Memory;
            while (true) {
                if (Metanode.atomicDecrementRefineFlag(tree.Metanodes, curNode) == 0) {
                    float localCost = 0f;
                    long offA = Node.childByteOffset(curNode, 0);
                    long offB = Node.childByteOffset(curNode, 1);
                    int aIdx = mem.get(ValueLayout.JAVA_INT_UNALIGNED, offA + NodeChild.OFFSET_INDEX);
                    int bIdx = mem.get(ValueLayout.JAVA_INT_UNALIGNED, offB + NodeChild.OFFSET_INDEX);
                    if (aIdx >= 0) {
                        localCost += Metanode.getLocalCostChange(tree.Metanodes, aIdx);
                        Metanode.setRefineFlag(tree.Metanodes, aIdx, 0);
                    }
                    if (bIdx >= 0) {
                        localCost += Metanode.getLocalCostChange(tree.Metanodes, bIdx);
                        Metanode.setRefineFlag(tree.Metanodes, bIdx, 0);
                    }
                    int curParent = Metanode.getParent(tree.Metanodes, curNode);
                    if (curParent < 0) {
                        float minX = Math.min(mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offA + NodeChild.OFFSET_MIN_X), mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offB + NodeChild.OFFSET_MIN_X));
                        float minY = Math.min(mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offA + NodeChild.OFFSET_MIN_Y), mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offB + NodeChild.OFFSET_MIN_Y));
                        float minZ = Math.min(mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offA + NodeChild.OFFSET_MIN_Z), mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offB + NodeChild.OFFSET_MIN_Z));
                        float maxX = Math.max(mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offA + NodeChild.OFFSET_MAX_X), mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offB + NodeChild.OFFSET_MAX_X));
                        float maxY = Math.max(mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offA + NodeChild.OFFSET_MAX_Y), mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offB + NodeChild.OFFSET_MAX_Y));
                        float maxZ = Math.max(mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offA + NodeChild.OFFSET_MAX_Z), mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offB + NodeChild.OFFSET_MAX_Z));
                        float postMetric = TreeBinnedBuilder.computeBoundsMetric(minX, minY, minZ, maxX, maxY, maxZ);
                        refitCostChange = postMetric > 1e-9f ? localCost / postMetric : 0f;
                        Metanode.setRefineFlag(tree.Metanodes, curNode, 0);
                        break;
                    } else {
                        int curIip = Metanode.getIndexInParent(tree.Metanodes, curNode);
                        long pChildOff = Node.childByteOffset(curParent, curIip);
                        float preMetric = Tree.computeBoundsMetric(mem, pChildOff);
                        mergeBounds(mem, offA, offB, pChildOff);
                        float postMetric = Tree.computeBoundsMetric(mem, pChildOff);
                        Metanode.setLocalCostChange(tree.Metanodes, curNode, localCost + (postMetric - preMetric));
                        curNode = curParent;
                    }
                } else {
                    break;
                }
            }
        }

        public void RefitAndMarkForWorker(int workerIndex) {
            if (RefitNodes.Count == 0) return;
            BufferPool threadPool = threadDispatcher.WorkerPools().get(workerIndex);
            int idx;
            while ((idx = refitNodeIndex.incrementAndGet()) < RefitNodes.Count) {
                ExecuteRefitAndMarkJob(threadPool, workerIndex, idx);
            }
        }

        public void ExecuteRefineJob(QuickList<Integer> subtreeReferences, QuickList<Integer> treeletInternalNodes, BinnedResources resources, BufferPool threadPool, int rIdx) {
            binnedRefine(tree, RefinementTargets.get(rIdx), subtreeReferences, MaximumSubtrees, treeletInternalNodes, resources, threadPool);
            subtreeReferences.Count = 0;
            treeletInternalNodes.Count = 0;
        }

        public void RefineForWorker(int workerIndex) {
            if (RefinementTargets.Count == 0) return;
            BufferPool threadPool = threadDispatcher.WorkerPools().get(workerIndex);
            int est = Math.max(4, Integer.highestOneBit(Math.max(1, MaximumSubtrees - 1)) << 1);
            QuickList<Integer> subtreeRefs = new QuickList<>(est, threadPool, UnmanagedCodec.INT);
            QuickList<Integer> internalNodes = new QuickList<>(est, threadPool, UnmanagedCodec.INT);
            BinnedResources resources = new BinnedResources(MaximumSubtrees);
            int idx;
            while ((idx = refineIndex.incrementAndGet()) < RefinementTargets.Count) {
                ExecuteRefineJob(subtreeRefs, internalNodes, resources, threadPool, idx);
            }
            subtreeRefs.Dispose(threadPool);
            internalNodes.Dispose(threadPool);
        }
    }
}
