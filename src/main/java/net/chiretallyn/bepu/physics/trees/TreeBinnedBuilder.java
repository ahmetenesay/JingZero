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
import net.chiretallyn.bepu.utilities.Vector4;
import net.chiretallyn.bepu.utilities.collections.VectorizedSorts;
import net.chiretallyn.bepu.utilities.memory.Buffer;
import net.chiretallyn.bepu.utilities.memory.BufferPool;
import net.chiretallyn.bepu.utilities.memory.UnmanagedCodec;
import net.chiretallyn.bepu.utilities.taskscheduling.ContinuationHandle;
import net.chiretallyn.bepu.utilities.taskscheduling.IJobFilter;
import net.chiretallyn.bepu.utilities.taskscheduling.Task;
import net.chiretallyn.bepu.utilities.taskscheduling.TaskStack;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Companion implementation of {@code Tree_BinnedBuilder.cs}: single-threaded and
 * multithreaded SAH binned BVH builder with vectorized counting-sort microsweeps.
 */
final class TreeBinnedBuilder {

    private static final int MinimumSubtreesPerThreadForCentroidPrepass = 1024;
    private static final int MinimumSubtreesPerThreadForBinning = 1024;
    private static final int MinimumSubtreesPerThreadForPartitioning = 1024;
    private static final int MinimumSubtreesPerThreadForNodeJob = 256;
    private static final int TargetTaskCountMultiplierForNodePushOverInnerLoop = 8;
    private static final long JobFilterTagHeader = 0xB0A1BF32L << 32;
    public static NodeTimes[] Times;

    private TreeBinnedBuilder() {
    }

    static float computeBoundsMetric(float minX, float minY, float minZ, float maxX, float maxY, float maxZ) {
        float dx = maxX - minX;
        float dy = maxY - minY;
        float dz = maxZ - minZ;
        return dx * dy + dy * dz + dz * dx;
    }

    static float computeBoundsMetric(BoundingBox.BoundingBox4 b) {
        return computeBoundsMetric(b.Min.X, b.Min.Y, b.Min.Z, b.Max.X, b.Max.Y, b.Max.Z);
    }

    static float estimateCost(NodeChild child) {
        return computeBoundsMetric(child.Min.X, child.Min.Y, child.Min.Z, child.Max.X, child.Max.Y, child.Max.Z) * child.LeafCount;
    }

    private static void buildNode(
            BoundingBox.BoundingBox4 a, BoundingBox.BoundingBox4 b,
            int leafCountA, int leafCountB,
            Buffer<NodeChild> subtrees, int subtreesOffset, int subtreeCount,
            BuildContext ctx, int nodeIndex, int parentNodeIndex, int childIndexInParent,
            int subtreeCountA, int subtreeCountB, int[] outIndices) {
        if (ctx.metanodes != null && ctx.metanodes.Allocated()) {
            Metanode.setAll(ctx.metanodes, nodeIndex, parentNodeIndex, childIndexInParent, 0);
        }
        int aIndex;
        if (subtreeCountA == 1) {
            aIndex = subtrees.Memory.get(ValueLayout.JAVA_INT_UNALIGNED, (long) subtreesOffset * NodeChild.BYTE_SIZE + NodeChild.OFFSET_INDEX);
            if (ctx.writeLeaves) {
                ctx.leaves.setInt(Tree.Encode(aIndex), Leaf.pack(nodeIndex, 0));
            }
        } else {
            aIndex = nodeIndex + 1;
        }
        int bIndex;
        if (subtreeCountB == 1) {
            bIndex = subtrees.Memory.get(ValueLayout.JAVA_INT_UNALIGNED, (long) (subtreesOffset + subtreeCount - 1) * NodeChild.BYTE_SIZE + NodeChild.OFFSET_INDEX);
            if (ctx.writeLeaves) {
                ctx.leaves.setInt(Tree.Encode(bIndex), Leaf.pack(nodeIndex, 1));
            }
        } else {
            bIndex = nodeIndex + subtreeCountA;
        }

        MemorySegment nodesMem = ctx.nodes.Memory;
        long offA = (long) nodeIndex * Node.BYTE_SIZE + Node.OFFSET_A;
        long offB = (long) nodeIndex * Node.BYTE_SIZE + Node.OFFSET_B;
        nodesMem.set(ValueLayout.JAVA_FLOAT_UNALIGNED, offA + NodeChild.OFFSET_MIN_X, a.Min.X);
        nodesMem.set(ValueLayout.JAVA_FLOAT_UNALIGNED, offA + NodeChild.OFFSET_MIN_Y, a.Min.Y);
        nodesMem.set(ValueLayout.JAVA_FLOAT_UNALIGNED, offA + NodeChild.OFFSET_MIN_Z, a.Min.Z);
        nodesMem.set(ValueLayout.JAVA_INT_UNALIGNED, offA + NodeChild.OFFSET_INDEX, aIndex);
        nodesMem.set(ValueLayout.JAVA_FLOAT_UNALIGNED, offA + NodeChild.OFFSET_MAX_X, a.Max.X);
        nodesMem.set(ValueLayout.JAVA_FLOAT_UNALIGNED, offA + NodeChild.OFFSET_MAX_Y, a.Max.Y);
        nodesMem.set(ValueLayout.JAVA_FLOAT_UNALIGNED, offA + NodeChild.OFFSET_MAX_Z, a.Max.Z);
        nodesMem.set(ValueLayout.JAVA_INT_UNALIGNED, offA + NodeChild.OFFSET_LEAF_COUNT, leafCountA);

        nodesMem.set(ValueLayout.JAVA_FLOAT_UNALIGNED, offB + NodeChild.OFFSET_MIN_X, b.Min.X);
        nodesMem.set(ValueLayout.JAVA_FLOAT_UNALIGNED, offB + NodeChild.OFFSET_MIN_Y, b.Min.Y);
        nodesMem.set(ValueLayout.JAVA_FLOAT_UNALIGNED, offB + NodeChild.OFFSET_MIN_Z, b.Min.Z);
        nodesMem.set(ValueLayout.JAVA_INT_UNALIGNED, offB + NodeChild.OFFSET_INDEX, bIndex);
        nodesMem.set(ValueLayout.JAVA_FLOAT_UNALIGNED, offB + NodeChild.OFFSET_MAX_X, b.Max.X);
        nodesMem.set(ValueLayout.JAVA_FLOAT_UNALIGNED, offB + NodeChild.OFFSET_MAX_Y, b.Max.Y);
        nodesMem.set(ValueLayout.JAVA_FLOAT_UNALIGNED, offB + NodeChild.OFFSET_MAX_Z, b.Max.Z);
        nodesMem.set(ValueLayout.JAVA_INT_UNALIGNED, offB + NodeChild.OFFSET_LEAF_COUNT, leafCountB);

        outIndices[0] = aIndex;
        outIndices[1] = bIndex;
    }

    private static BoundingBox.BoundingBox4 computeCentroidBounds(Buffer<NodeChild> subtrees, int start, int count) {
        MemorySegment mem = subtrees.Memory;
        float minX = Float.MAX_VALUE, minY = Float.MAX_VALUE, minZ = Float.MAX_VALUE;
        float maxX = -Float.MAX_VALUE, maxY = -Float.MAX_VALUE, maxZ = -Float.MAX_VALUE;
        for (int i = 0; i < count; ++i) {
            long off = (long) (start + i) * NodeChild.BYTE_SIZE;
            float cx = mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + NodeChild.OFFSET_MIN_X)
                    + mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + NodeChild.OFFSET_MAX_X);
            float cy = mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + NodeChild.OFFSET_MIN_Y)
                    + mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + NodeChild.OFFSET_MAX_Y);
            float cz = mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + NodeChild.OFFSET_MIN_Z)
                    + mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + NodeChild.OFFSET_MAX_Z);
            if (cx < minX) minX = cx;
            if (cy < minY) minY = cy;
            if (cz < minZ) minZ = cz;
            if (cx > maxX) maxX = cx;
            if (cy > maxY) maxY = cy;
            if (cz > maxZ) maxZ = cz;
        }
        return new BoundingBox.BoundingBox4(minX, minY, minZ, maxX, maxY, maxZ);
    }

    private static void buildNodeForDegeneracy(
            Buffer<NodeChild> subtrees, int subtreesOffset, int subtreeCount,
            int nodeIndex, int parentNodeIndex, int childIndexInParent,
            BuildContext ctx, int[] outCounts, int[] outIndices) {
        int subtreeCountA = subtreeCount / 2;
        int subtreeCountB = subtreeCount - subtreeCountA;
        MemorySegment mem = subtrees.Memory;
        BoundingBox.BoundingBox4 boundsA = new BoundingBox.BoundingBox4(Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE);
        BoundingBox.BoundingBox4 boundsB = new BoundingBox.BoundingBox4(Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE);
        int leafCountA = 0, leafCountB = 0;
        for (int i = 0; i < subtreeCountA; ++i) {
            long off = (long) (subtreesOffset + i) * NodeChild.BYTE_SIZE;
            boundsA.Min.X = Math.min(boundsA.Min.X, mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + NodeChild.OFFSET_MIN_X));
            boundsA.Min.Y = Math.min(boundsA.Min.Y, mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + NodeChild.OFFSET_MIN_Y));
            boundsA.Min.Z = Math.min(boundsA.Min.Z, mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + NodeChild.OFFSET_MIN_Z));
            boundsA.Max.X = Math.max(boundsA.Max.X, mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + NodeChild.OFFSET_MAX_X));
            boundsA.Max.Y = Math.max(boundsA.Max.Y, mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + NodeChild.OFFSET_MAX_Y));
            boundsA.Max.Z = Math.max(boundsA.Max.Z, mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + NodeChild.OFFSET_MAX_Z));
            leafCountA += mem.get(ValueLayout.JAVA_INT_UNALIGNED, off + NodeChild.OFFSET_LEAF_COUNT);
        }
        for (int i = subtreeCountA; i < subtreeCount; ++i) {
            long off = (long) (subtreesOffset + i) * NodeChild.BYTE_SIZE;
            boundsB.Min.X = Math.min(boundsB.Min.X, mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + NodeChild.OFFSET_MIN_X));
            boundsB.Min.Y = Math.min(boundsB.Min.Y, mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + NodeChild.OFFSET_MIN_Y));
            boundsB.Min.Z = Math.min(boundsB.Min.Z, mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + NodeChild.OFFSET_MIN_Z));
            boundsB.Max.X = Math.max(boundsB.Max.X, mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + NodeChild.OFFSET_MAX_X));
            boundsB.Max.Y = Math.max(boundsB.Max.Y, mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + NodeChild.OFFSET_MAX_Y));
            boundsB.Max.Z = Math.max(boundsB.Max.Z, mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + NodeChild.OFFSET_MAX_Z));
            leafCountB += mem.get(ValueLayout.JAVA_INT_UNALIGNED, off + NodeChild.OFFSET_LEAF_COUNT);
        }
        buildNode(boundsA, boundsB, leafCountA, leafCountB, subtrees, subtreesOffset, subtreeCount, ctx, nodeIndex, parentNodeIndex, childIndexInParent, subtreeCountA, subtreeCountB, outIndices);
        outCounts[0] = subtreeCountA;
        outCounts[1] = subtreeCountB;
    }

    private static void handleDegeneracy(
            Buffer<NodeChild> subtrees, boolean usePongBuffer, int subtreeRegionStartIndex,
            int nodeIndex, int subtreeCount, int parentNodeIndex, int childIndexInParent,
            BoundingBox.BoundingBox4 centroidBounds, BuildContext ctx, int workerIndex, IThreadDispatcher dispatcher) {
        int[] counts = new int[2];
        int[] indices = new int[2];
        buildNodeForDegeneracy(subtrees, subtreeRegionStartIndex, subtreeCount, nodeIndex, parentNodeIndex, childIndexInParent, ctx, counts, indices);
        if (counts[0] > 1) {
            binnedBuildNode(usePongBuffer, subtreeRegionStartIndex, indices[0], counts[0], nodeIndex, 0, centroidBounds, ctx, workerIndex, dispatcher);
        }
        if (counts[1] > 1) {
            binnedBuildNode(usePongBuffer, subtreeRegionStartIndex + counts[0], indices[1], counts[1], nodeIndex, 1, centroidBounds, ctx, workerIndex, dispatcher);
        }
    }

    private static void handleMicrosweepDegeneracy(
            Buffer<NodeChild> subtrees, int subtreesOffset, int subtreeCount,
            int nodeIndex, int parentNodeIndex, int childIndexInParent,
            Vector4 centroidMin, Vector4 centroidMax, BuildContext ctx, int workerIndex) {
        int[] counts = new int[2];
        int[] indices = new int[2];
        buildNodeForDegeneracy(subtrees, subtreesOffset, subtreeCount, nodeIndex, parentNodeIndex, childIndexInParent, ctx, counts, indices);
        if (counts[0] > 1) {
            microSweepForBinnedBuilder(centroidMin, centroidMax, subtrees, subtreesOffset, counts[0], indices[0], nodeIndex, 0, ctx, workerIndex);
        }
        if (counts[1] > 1) {
            microSweepForBinnedBuilder(centroidMin, centroidMax, subtrees, subtreesOffset + counts[0], counts[1], indices[1], nodeIndex, 1, ctx, workerIndex);
        }
    }

    private static void microSweepForBinnedBuilder(
            Vector4 centroidMin, Vector4 centroidMax,
            Buffer<NodeChild> subtrees, int subtreesOffset, int subtreeCount,
            int nodeIndex, int parentNodeIndex, int childIndexInParent,
            BuildContext ctx, int workerIndex) {
        MemorySegment mem = subtrees.Memory;
        if (subtreeCount == 2) {
            NodeChild c0 = subtrees.get(subtreesOffset);
            NodeChild c1 = subtrees.get(subtreesOffset + 1);
            buildNode(c0.toBoundingBox4(), c1.toBoundingBox4(), c0.LeafCount, c1.LeafCount,
                    subtrees, subtreesOffset, 2, ctx, nodeIndex, parentNodeIndex, childIndexInParent, 1, 1, new int[2]);
            return;
        }

        float spanX = centroidMax.X - centroidMin.X;
        float spanY = centroidMax.Y - centroidMin.Y;
        float spanZ = centroidMax.Z - centroidMin.Z;
        if (spanX <= 1e-12f && spanY <= 1e-12f && spanZ <= 1e-12f) {
            handleMicrosweepDegeneracy(subtrees, subtreesOffset, subtreeCount, nodeIndex, parentNodeIndex, childIndexInParent, centroidMin, centroidMax, ctx, workerIndex);
            return;
        }

        WorkerBins bins = ctx.getBins(workerIndex);
        int paddedKeyCount = ((subtreeCount + 7) / 8) * 8;
        float[] keys = new float[paddedKeyCount];
        int[] targetIndices = new int[paddedKeyCount];

        int axis = (spanX > spanY && spanX > spanZ) ? 0 : (spanY > spanZ ? 1 : 2);
        long minOff = axis == 0 ? NodeChild.OFFSET_MIN_X : (axis == 1 ? NodeChild.OFFSET_MIN_Y : NodeChild.OFFSET_MIN_Z);
        long maxOff = axis == 0 ? NodeChild.OFFSET_MAX_X : (axis == 1 ? NodeChild.OFFSET_MAX_Y : NodeChild.OFFSET_MAX_Z);

        for (int i = 0; i < subtreeCount; ++i) {
            long off = (long) (subtreesOffset + i) * NodeChild.BYTE_SIZE;
            keys[i] = mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + minOff)
                    + mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + maxOff);
        }
        for (int i = subtreeCount; i < paddedKeyCount; ++i) {
            keys[i] = Float.MAX_VALUE;
        }
        VectorizedSorts.VectorCountingSort(keys, targetIndices, subtreeCount);

        NodeChild[] cache = bins.microsweepCache;
        for (int i = 0; i < subtreeCount; ++i) {
            NodeChild.readInto(mem, (long) (subtreesOffset + i) * NodeChild.BYTE_SIZE, cache[i]);
        }
        for (int i = 0; i < subtreeCount; ++i) {
            int targetIdx = targetIndices[i];
            NodeChild.writeTo(mem, (long) (subtreesOffset + targetIdx) * NodeChild.BYTE_SIZE, cache[i]);
        }

        BoundingBox.BoundingBox4[] scan = bins.binBoundsScan;
        long off0 = (long) subtreesOffset * NodeChild.BYTE_SIZE;
        scan[0].Min.set(
                mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off0 + NodeChild.OFFSET_MIN_X),
                mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off0 + NodeChild.OFFSET_MIN_Y),
                mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off0 + NodeChild.OFFSET_MIN_Z), 0f);
        scan[0].Max.set(
                mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off0 + NodeChild.OFFSET_MAX_X),
                mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off0 + NodeChild.OFFSET_MAX_Y),
                mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off0 + NodeChild.OFFSET_MAX_Z), 0f);
        int totalLeafCount = mem.get(ValueLayout.JAVA_INT_UNALIGNED, off0 + NodeChild.OFFSET_LEAF_COUNT);

        for (int i = 1; i < subtreeCount; ++i) {
            long off = (long) (subtreesOffset + i) * NodeChild.BYTE_SIZE;
            BoundingBox.BoundingBox4 prev = scan[i - 1];
            BoundingBox.BoundingBox4 cur = scan[i];
            cur.Min.X = Math.min(mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + NodeChild.OFFSET_MIN_X), prev.Min.X);
            cur.Min.Y = Math.min(mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + NodeChild.OFFSET_MIN_Y), prev.Min.Y);
            cur.Min.Z = Math.min(mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + NodeChild.OFFSET_MIN_Z), prev.Min.Z);
            cur.Max.X = Math.max(mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + NodeChild.OFFSET_MAX_X), prev.Max.X);
            cur.Max.Y = Math.max(mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + NodeChild.OFFSET_MAX_Y), prev.Max.Y);
            cur.Max.Z = Math.max(mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + NodeChild.OFFSET_MAX_Z), prev.Max.Z);
            totalLeafCount += mem.get(ValueLayout.JAVA_INT_UNALIGNED, off + NodeChild.OFFSET_LEAF_COUNT);
        }

        float bestSAH = Float.MAX_VALUE;
        int bestSplit = 1;
        int lastIdx = subtreeCount - 1;
        long offLast = (long) (subtreesOffset + lastIdx) * NodeChild.BYTE_SIZE;
        BoundingBox.BoundingBox4 accB = new BoundingBox.BoundingBox4(
                mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offLast + NodeChild.OFFSET_MIN_X),
                mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offLast + NodeChild.OFFSET_MIN_Y),
                mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offLast + NodeChild.OFFSET_MIN_Z),
                mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offLast + NodeChild.OFFSET_MAX_X),
                mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offLast + NodeChild.OFFSET_MAX_Y),
                mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offLast + NodeChild.OFFSET_MAX_Z));
        BoundingBox.BoundingBox4 bestBoundsB = new BoundingBox.BoundingBox4();
        int accLeafCountB = mem.get(ValueLayout.JAVA_INT_UNALIGNED, offLast + NodeChild.OFFSET_LEAF_COUNT);
        int bestLeafCountB = 0;

        for (int splitCandidate = lastIdx; splitCandidate >= 1; --splitCandidate) {
            int prevIdx = splitCandidate - 1;
            float sahCandidate = computeBoundsMetric(scan[prevIdx]) * (totalLeafCount - accLeafCountB)
                    + computeBoundsMetric(accB) * accLeafCountB;
            if (sahCandidate < bestSAH) {
                bestSAH = sahCandidate;
                bestSplit = splitCandidate;
                bestBoundsB.Min.set(accB.Min);
                bestBoundsB.Max.set(accB.Max);
                bestLeafCountB = accLeafCountB;
            }
            long offPrev = (long) (subtreesOffset + prevIdx) * NodeChild.BYTE_SIZE;
            accB.Min.X = Math.min(mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offPrev + NodeChild.OFFSET_MIN_X), accB.Min.X);
            accB.Min.Y = Math.min(mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offPrev + NodeChild.OFFSET_MIN_Y), accB.Min.Y);
            accB.Min.Z = Math.min(mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offPrev + NodeChild.OFFSET_MIN_Z), accB.Min.Z);
            accB.Max.X = Math.max(mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offPrev + NodeChild.OFFSET_MAX_X), accB.Max.X);
            accB.Max.Y = Math.max(mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offPrev + NodeChild.OFFSET_MAX_Y), accB.Max.Y);
            accB.Max.Z = Math.max(mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offPrev + NodeChild.OFFSET_MAX_Z), accB.Max.Z);
            accLeafCountB += mem.get(ValueLayout.JAVA_INT_UNALIGNED, offPrev + NodeChild.OFFSET_LEAF_COUNT);
        }

        if (bestLeafCountB == 0 || bestLeafCountB == totalLeafCount || bestSAH == Float.MAX_VALUE
                || Float.isNaN(bestSAH) || Float.isInfinite(bestSAH)) {
            handleMicrosweepDegeneracy(subtrees, subtreesOffset, subtreeCount, nodeIndex, parentNodeIndex, childIndexInParent, centroidMin, centroidMax, ctx, workerIndex);
            return;
        }

        BoundingBox.BoundingBox4 bestBoundsA = new BoundingBox.BoundingBox4(
                scan[bestSplit - 1].Min.X, scan[bestSplit - 1].Min.Y, scan[bestSplit - 1].Min.Z,
                scan[bestSplit - 1].Max.X, scan[bestSplit - 1].Max.Y, scan[bestSplit - 1].Max.Z);
        int subtreeCountA = bestSplit;
        int subtreeCountB = subtreeCount - bestSplit;
        int bestLeafCountA = totalLeafCount - bestLeafCountB;
        int[] indices = new int[2];
        buildNode(bestBoundsA, bestBoundsB, bestLeafCountA, bestLeafCountB, subtrees, subtreesOffset, subtreeCount,
                ctx, nodeIndex, parentNodeIndex, childIndexInParent, subtreeCountA, subtreeCountB, indices);

        if (subtreeCountA > 1) {
            BoundingBox.BoundingBox4 cbA = computeCentroidBounds(subtrees, subtreesOffset, subtreeCountA);
            microSweepForBinnedBuilder(cbA.Min, cbA.Max, subtrees, subtreesOffset, subtreeCountA, indices[0], nodeIndex, 0, ctx, workerIndex);
        }
        if (subtreeCountB > 1) {
            BoundingBox.BoundingBox4 cbB = computeCentroidBounds(subtrees, subtreesOffset + subtreeCountA, subtreeCountB);
            microSweepForBinnedBuilder(cbB.Min, cbB.Max, subtrees, subtreesOffset + subtreeCountA, subtreeCountB, indices[1], nodeIndex, 1, ctx, workerIndex);
        }
    }

    private static int computeBinIndex(float centroidAxisMin, float offsetToBinIndexAxis, float maxBinIndex, MemorySegment mem, long off, int axis) {
        long minOff = axis == 0 ? NodeChild.OFFSET_MIN_X : (axis == 1 ? NodeChild.OFFSET_MIN_Y : NodeChild.OFFSET_MIN_Z);
        long maxOff = axis == 0 ? NodeChild.OFFSET_MAX_X : (axis == 1 ? NodeChild.OFFSET_MAX_Y : NodeChild.OFFSET_MAX_Z);
        float c = mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + minOff) + mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + maxOff);
        float continuous = (c - centroidAxisMin) * offsetToBinIndexAxis;
        if (continuous < 0f) continuous = 0f;
        else if (continuous > maxBinIndex) continuous = maxBinIndex;
        return (int) continuous;
    }

    private static void binSubtreesRange(
            float centroidAxisMin, int axis, float offsetToBinIndexAxis, float maxBinIndex,
            Buffer<NodeChild> subtrees, int start, int count,
            BoundingBox.BoundingBox4[] binBounds, BoundingBox.BoundingBox4[] binCentroidBounds, int[] binLeafCounts,
            Buffer<Byte> binIndices, boolean writeBinIndices) {
        MemorySegment mem = subtrees.Memory;
        MemorySegment binIdxMem = writeBinIndices ? binIndices.Memory : null;
        for (int i = 0; i < count; ++i) {
            int globalIdx = start + i;
            long off = (long) globalIdx * NodeChild.BYTE_SIZE;
            int binIndex = computeBinIndex(centroidAxisMin, offsetToBinIndexAxis, maxBinIndex, mem, off, axis);
            if (writeBinIndices) {
                binIdxMem.set(ValueLayout.JAVA_BYTE, globalIdx, (byte) binIndex);
            }
            float minX = mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + NodeChild.OFFSET_MIN_X);
            float minY = mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + NodeChild.OFFSET_MIN_Y);
            float minZ = mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + NodeChild.OFFSET_MIN_Z);
            float maxX = mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + NodeChild.OFFSET_MAX_X);
            float maxY = mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + NodeChild.OFFSET_MAX_Y);
            float maxZ = mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + NodeChild.OFFSET_MAX_Z);
            int lc = mem.get(ValueLayout.JAVA_INT_UNALIGNED, off + NodeChild.OFFSET_LEAF_COUNT);

            BoundingBox.BoundingBox4 bb = binBounds[binIndex];
            if (minX < bb.Min.X) bb.Min.X = minX;
            if (minY < bb.Min.Y) bb.Min.Y = minY;
            if (minZ < bb.Min.Z) bb.Min.Z = minZ;
            if (maxX > bb.Max.X) bb.Max.X = maxX;
            if (maxY > bb.Max.Y) bb.Max.Y = maxY;
            if (maxZ > bb.Max.Z) bb.Max.Z = maxZ;

            float cx = minX + maxX, cy = minY + maxY, cz = minZ + maxZ;
            BoundingBox.BoundingBox4 cb = binCentroidBounds[binIndex];
            if (cx < cb.Min.X) cb.Min.X = cx;
            if (cy < cb.Min.Y) cb.Min.Y = cy;
            if (cz < cb.Min.Z) cb.Min.Z = cz;
            if (cx > cb.Max.X) cb.Max.X = cx;
            if (cy > cb.Max.Y) cb.Max.Y = cy;
            if (cz > cb.Max.Z) cb.Max.Z = cz;

            binLeafCounts[binIndex] += lc;
        }
    }

    private static BoundingBox.BoundingBox4 multithreadedCentroidPrepass(
            BuildContext ctx, Buffer<NodeChild> subtrees, int start, SharedTaskData taskData, int workerIndex, IThreadDispatcher dispatcher) {
        int activeWorkers = Math.min(taskData.workerCount, taskData.taskCount);
        BoundingBox.BoundingBox4[] workerResults = new BoundingBox.BoundingBox4[activeWorkers];
        for (int i = 0; i < activeWorkers; ++i) {
            workerResults[i] = new BoundingBox.BoundingBox4(Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE);
        }
        long tag = (workerIndex & 0xFFFF_FFFFL) | JobFilterTagHeader;
        IJobFilter filter = new IJobFilter.EqualTagFilter(tag);
        ctx.taskStack.For((taskId, uCtx, wIdx, disp) -> {
            int s = taskData.getStart((int) taskId);
            int c = taskData.getCount((int) taskId);
            BoundingBox.BoundingBox4 local = computeCentroidBounds(subtrees, s, c);
            int slot = taskData.taskCountFitsInWorkerCount ? (int) taskId : wIdx;
            BoundingBox.BoundingBox4 target = workerResults[slot];
            synchronized (target) {
                target.Min.X = Math.min(target.Min.X, local.Min.X);
                target.Min.Y = Math.min(target.Min.Y, local.Min.Y);
                target.Min.Z = Math.min(target.Min.Z, local.Min.Z);
                target.Max.X = Math.max(target.Max.X, local.Max.X);
                target.Max.Y = Math.max(target.Max.Y, local.Max.Y);
                target.Max.Z = Math.max(target.Max.Z, local.Max.Z);
            }
        }, null, 0, taskData.taskCount, workerIndex, dispatcher, filter, tag);

        BoundingBox.BoundingBox4 merged = workerResults[0];
        for (int i = 1; i < activeWorkers; ++i) {
            BoundingBox.BoundingBox4 w = workerResults[i];
            merged.Min.X = Math.min(merged.Min.X, w.Min.X);
            merged.Min.Y = Math.min(merged.Min.Y, w.Min.Y);
            merged.Min.Z = Math.min(merged.Min.Z, w.Min.Z);
            merged.Max.X = Math.max(merged.Max.X, w.Max.X);
            merged.Max.Y = Math.max(merged.Max.Y, w.Max.Y);
            merged.Max.Z = Math.max(merged.Max.Z, w.Max.Z);
        }
        return merged;
    }

    private static void multithreadedBinSubtrees(
            BuildContext ctx, float centroidAxisMin, int axis, float offsetToBinIndexAxis, float maxBinIndex,
            Buffer<NodeChild> subtrees, int binCount, SharedTaskData taskData, int workerIndex, IThreadDispatcher dispatcher) {
        int activeWorkers = Math.min(ctx.workerBins.length, taskData.taskCount);
        BoundingBox.BoundingBox4[][] wBounds = new BoundingBox.BoundingBox4[activeWorkers][binCount];
        BoundingBox.BoundingBox4[][] wCentroids = new BoundingBox.BoundingBox4[activeWorkers][binCount];
        int[][] wCounts = new int[activeWorkers][binCount];
        boolean[] helped = new boolean[activeWorkers];
        for (int w = 0; w < activeWorkers; ++w) {
            for (int b = 0; b < binCount; ++b) {
                wBounds[w][b] = new BoundingBox.BoundingBox4(Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE);
                wCentroids[w][b] = new BoundingBox.BoundingBox4(Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE);
            }
        }
        long tag = (workerIndex & 0xFFFF_FFFFL) | JobFilterTagHeader;
        IJobFilter filter = new IJobFilter.EqualTagFilter(tag);
        ctx.taskStack.For((taskId, uCtx, wIdx, disp) -> {
            int slot = taskData.taskCountFitsInWorkerCount ? (int) taskId : wIdx;
            helped[slot] = true;
            int s = taskData.getStart((int) taskId);
            int c = taskData.getCount((int) taskId);
            binSubtreesRange(centroidAxisMin, axis, offsetToBinIndexAxis, maxBinIndex,
                    subtrees, s, c, wBounds[slot], wCentroids[slot], wCounts[slot], ctx.binIndices, true);
        }, null, 0, taskData.taskCount, workerIndex, dispatcher, filter, tag);

        WorkerBins dst = ctx.getBins(workerIndex);
        for (int b = 0; b < binCount; ++b) {
            dst.binBounds[b].Min.set(Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE, 0f);
            dst.binBounds[b].Max.set(-Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE, 0f);
            dst.binCentroidBounds[b].Min.set(Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE, 0f);
            dst.binCentroidBounds[b].Max.set(-Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE, 0f);
            dst.binLeafCounts[b] = 0;
        }
        for (int w = 0; w < activeWorkers; ++w) {
            if (!helped[w]) continue;
            for (int b = 0; b < binCount; ++b) {
                BoundingBox.BoundingBox4 dB = dst.binBounds[b];
                BoundingBox.BoundingBox4 sB = wBounds[w][b];
                dB.Min.X = Math.min(dB.Min.X, sB.Min.X);
                dB.Min.Y = Math.min(dB.Min.Y, sB.Min.Y);
                dB.Min.Z = Math.min(dB.Min.Z, sB.Min.Z);
                dB.Max.X = Math.max(dB.Max.X, sB.Max.X);
                dB.Max.Y = Math.max(dB.Max.Y, sB.Max.Y);
                dB.Max.Z = Math.max(dB.Max.Z, sB.Max.Z);

                BoundingBox.BoundingBox4 dC = dst.binCentroidBounds[b];
                BoundingBox.BoundingBox4 sC = wCentroids[w][b];
                dC.Min.X = Math.min(dC.Min.X, sC.Min.X);
                dC.Min.Y = Math.min(dC.Min.Y, sC.Min.Y);
                dC.Min.Z = Math.min(dC.Min.Z, sC.Min.Z);
                dC.Max.X = Math.max(dC.Max.X, sC.Max.X);
                dC.Max.Y = Math.max(dC.Max.Y, sC.Max.Y);
                dC.Max.Z = Math.max(dC.Max.Z, sC.Max.Z);

                dst.binLeafCounts[b] += wCounts[w][b];
            }
        }
    }

    private static void multithreadedPartition(
            BuildContext ctx, Buffer<NodeChild> subtrees, Buffer<NodeChild> subtreesNext,
            int regionStart, int regionCount, int binSplitIndex, SharedTaskData taskData,
            int workerIndex, IThreadDispatcher dispatcher, int[] outCounts) {
        AtomicInteger counterA = new AtomicInteger(0);
        AtomicInteger counterB = new AtomicInteger(0);
        MemorySegment srcMem = subtrees.Memory;
        MemorySegment dstMem = subtreesNext.Memory;
        MemorySegment binMem = ctx.binIndices.Memory;

        long tag = (workerIndex & 0xFFFF_FFFFL) | JobFilterTagHeader;
        IJobFilter filter = new IJobFilter.EqualTagFilter(tag);
        ctx.taskStack.For((taskId, uCtx, wIdx, disp) -> {
            int start = taskData.getStart((int) taskId);
            int count = taskData.getCount((int) taskId);
            int localCountA = 0;
            for (int i = 0; i < count; ++i) {
                int bIdx = binMem.get(ValueLayout.JAVA_BYTE, start + i) & 0xFF;
                if (bIdx < binSplitIndex) ++localCountA;
            }
            int localCountB = count - localCountA;
            int startA = regionStart + counterA.getAndAdd(localCountA);
            int startB = regionStart + regionCount - counterB.addAndGet(localCountB);
            int ra = 0, rb = 0;
            for (int i = 0; i < count; ++i) {
                int srcIdx = start + i;
                int bIdx = binMem.get(ValueLayout.JAVA_BYTE, srcIdx) & 0xFF;
                int dstIdx = (bIdx < binSplitIndex) ? (startA + ra++) : (startB + rb++);
                MemorySegment.copy(srcMem, (long) srcIdx * NodeChild.BYTE_SIZE, dstMem, (long) dstIdx * NodeChild.BYTE_SIZE, NodeChild.BYTE_SIZE);
            }
        }, null, 0, taskData.taskCount, workerIndex, dispatcher, filter, tag);

        outCounts[0] = counterA.get();
        outCounts[1] = counterB.get();
    }

    private static void binnedBuildNode(
            boolean usePongBuffer, int subtreeRegionStartIndex, int nodeIndex, int subtreeCount,
            int parentNodeIndex, int childIndexInParent, BoundingBox.BoundingBox4 centroidBounds,
            BuildContext ctx, int workerIndex, IThreadDispatcher dispatcher) {
        Buffer<NodeChild> subtrees = usePongBuffer ? ctx.subtreesPong : ctx.subtreesPing;
        if (subtreeCount == 2) {
            NodeChild c0 = subtrees.get(subtreeRegionStartIndex);
            NodeChild c1 = subtrees.get(subtreeRegionStartIndex + 1);
            buildNode(c0.toBoundingBox4(), c1.toBoundingBox4(), c0.LeafCount, c1.LeafCount,
                    subtrees, subtreeRegionStartIndex, 2, ctx, nodeIndex, parentNodeIndex, childIndexInParent, 1, 1, new int[2]);
            return;
        }

        if (nodeIndex == 0) {
            boolean useST = true;
            if (ctx.multithreaded) {
                SharedTaskData td = new SharedTaskData(ctx.workerBins.length, subtreeRegionStartIndex, subtreeCount,
                        MinimumSubtreesPerThreadForCentroidPrepass, ctx.getTargetTaskCountForInnerLoop(subtreeCount));
                if (td.taskCount > 1) {
                    centroidBounds = multithreadedCentroidPrepass(ctx, subtrees, subtreeRegionStartIndex, td, workerIndex, dispatcher);
                    useST = false;
                }
            }
            if (useST) {
                centroidBounds = computeCentroidBounds(subtrees, subtreeRegionStartIndex, subtreeCount);
            }
        }

        float spanX = centroidBounds.Max.X - centroidBounds.Min.X;
        float spanY = centroidBounds.Max.Y - centroidBounds.Min.Y;
        float spanZ = centroidBounds.Max.Z - centroidBounds.Min.Z;
        if (spanX <= 1e-12f && spanY <= 1e-12f && spanZ <= 1e-12f) {
            handleDegeneracy(subtrees, usePongBuffer, subtreeRegionStartIndex, nodeIndex, subtreeCount, parentNodeIndex, childIndexInParent, centroidBounds, ctx, workerIndex, dispatcher);
            return;
        }

        if (subtreeCount <= ctx.microsweepThreshold) {
            microSweepForBinnedBuilder(centroidBounds.Min, centroidBounds.Max, subtrees, subtreeRegionStartIndex, subtreeCount, nodeIndex, parentNodeIndex, childIndexInParent, ctx, workerIndex);
            return;
        }

        int axis = (spanX > spanY && spanX > spanZ) ? 0 : (spanY > spanZ ? 1 : 2);
        float centroidAxisMin = axis == 0 ? centroidBounds.Min.X : (axis == 1 ? centroidBounds.Min.Y : centroidBounds.Min.Z);
        float axisSpan = axis == 0 ? spanX : (axis == 1 ? spanY : spanZ);

        int binCount = Math.min(ctx.maximumBinCount, Math.max((int) (subtreeCount * ctx.leafToBinMultiplier), ctx.minimumBinCount));
        float offsetToBinIndexAxis = axisSpan > 1e-12f ? (binCount / axisSpan) : 0f;
        float maxBinIndex = binCount - 1;

        WorkerBins bins = ctx.getBins(workerIndex);
        boolean useSTForBinning = true;
        if (ctx.multithreaded) {
            SharedTaskData td = new SharedTaskData(ctx.workerBins.length, subtreeRegionStartIndex, subtreeCount,
                    MinimumSubtreesPerThreadForBinning, ctx.getTargetTaskCountForInnerLoop(subtreeCount));
            if (td.taskCount > 1) {
                multithreadedBinSubtrees(ctx, centroidAxisMin, axis, offsetToBinIndexAxis, maxBinIndex, subtrees, binCount, td, workerIndex, dispatcher);
                useSTForBinning = false;
            }
        }
        if (useSTForBinning) {
            for (int i = 0; i < binCount; ++i) {
                bins.binBounds[i].Min.set(Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE, 0f);
                bins.binBounds[i].Max.set(-Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE, 0f);
                bins.binCentroidBounds[i].Min.set(Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE, 0f);
                bins.binCentroidBounds[i].Max.set(-Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE, 0f);
                bins.binLeafCounts[i] = 0;
            }
            boolean writeBinIdx = ctx.binIndices != null && ctx.binIndices.Allocated();
            binSubtreesRange(centroidAxisMin, axis, offsetToBinIndexAxis, maxBinIndex,
                    subtrees, subtreeRegionStartIndex, subtreeCount,
                    bins.binBounds, bins.binCentroidBounds, bins.binLeafCounts, ctx.binIndices, writeBinIdx);
        }

        // Prefix scan left -> right
        bins.binBoundsScan[0].Min.set(bins.binBounds[0].Min);
        bins.binBoundsScan[0].Max.set(bins.binBounds[0].Max);
        bins.binCentroidBoundsScan[0].Min.set(bins.binCentroidBounds[0].Min);
        bins.binCentroidBoundsScan[0].Max.set(bins.binCentroidBounds[0].Max);
        int totalLeafCount = bins.binLeafCounts[0];
        for (int i = 1; i < binCount; ++i) {
            BoundingBox.BoundingBox4 pB = bins.binBoundsScan[i - 1];
            BoundingBox.BoundingBox4 cB = bins.binBounds[i];
            BoundingBox.BoundingBox4 sB = bins.binBoundsScan[i];
            sB.Min.set(Math.min(cB.Min.X, pB.Min.X), Math.min(cB.Min.Y, pB.Min.Y), Math.min(cB.Min.Z, pB.Min.Z), 0f);
            sB.Max.set(Math.max(cB.Max.X, pB.Max.X), Math.max(cB.Max.Y, pB.Max.Y), Math.max(cB.Max.Z, pB.Max.Z), 0f);

            BoundingBox.BoundingBox4 pC = bins.binCentroidBoundsScan[i - 1];
            BoundingBox.BoundingBox4 cC = bins.binCentroidBounds[i];
            BoundingBox.BoundingBox4 sC = bins.binCentroidBoundsScan[i];
            sC.Min.set(Math.min(cC.Min.X, pC.Min.X), Math.min(cC.Min.Y, pC.Min.Y), Math.min(cC.Min.Z, pC.Min.Z), 0f);
            sC.Max.set(Math.max(cC.Max.X, pC.Max.X), Math.max(cC.Max.Y, pC.Max.Y), Math.max(cC.Max.Z, pC.Max.Z), 0f);

            totalLeafCount += bins.binLeafCounts[i];
        }

        // Suffix scan right -> left to choose best SAH split
        float bestSAH = Float.MAX_VALUE;
        int splitIndex = 1;
        int lastBin = binCount - 1;
        BoundingBox.BoundingBox4 accB = new BoundingBox.BoundingBox4(
                bins.binBounds[lastBin].Min.X, bins.binBounds[lastBin].Min.Y, bins.binBounds[lastBin].Min.Z,
                bins.binBounds[lastBin].Max.X, bins.binBounds[lastBin].Max.Y, bins.binBounds[lastBin].Max.Z);
        BoundingBox.BoundingBox4 accCB = new BoundingBox.BoundingBox4(
                bins.binCentroidBounds[lastBin].Min.X, bins.binCentroidBounds[lastBin].Min.Y, bins.binCentroidBounds[lastBin].Min.Z,
                bins.binCentroidBounds[lastBin].Max.X, bins.binCentroidBounds[lastBin].Max.Y, bins.binCentroidBounds[lastBin].Max.Z);
        BoundingBox.BoundingBox4 bestBoundsB = new BoundingBox.BoundingBox4(accB.Min.X, accB.Min.Y, accB.Min.Z, accB.Max.X, accB.Max.Y, accB.Max.Z);
        BoundingBox.BoundingBox4 bestCentroidB = new BoundingBox.BoundingBox4(accCB.Min.X, accCB.Min.Y, accCB.Min.Z, accCB.Max.X, accCB.Max.Y, accCB.Max.Z);
        int accLeafCountB = bins.binLeafCounts[lastBin];
        int bestLeafCountB = 0;

        for (int splitCandidate = lastBin; splitCandidate >= 1; --splitCandidate) {
            int prev = splitCandidate - 1;
            float sahCandidate = computeBoundsMetric(bins.binBoundsScan[prev]) * (totalLeafCount - accLeafCountB)
                    + computeBoundsMetric(accB) * accLeafCountB;
            if (sahCandidate < bestSAH) {
                bestSAH = sahCandidate;
                splitIndex = splitCandidate;
                bestBoundsB.Min.set(accB.Min);
                bestBoundsB.Max.set(accB.Max);
                bestCentroidB.Min.set(accCB.Min);
                bestCentroidB.Max.set(accCB.Max);
                bestLeafCountB = accLeafCountB;
            }
            BoundingBox.BoundingBox4 pb = bins.binBounds[prev];
            accB.Min.X = Math.min(pb.Min.X, accB.Min.X);
            accB.Min.Y = Math.min(pb.Min.Y, accB.Min.Y);
            accB.Min.Z = Math.min(pb.Min.Z, accB.Min.Z);
            accB.Max.X = Math.max(pb.Max.X, accB.Max.X);
            accB.Max.Y = Math.max(pb.Max.Y, accB.Max.Y);
            accB.Max.Z = Math.max(pb.Max.Z, accB.Max.Z);

            BoundingBox.BoundingBox4 pc = bins.binCentroidBounds[prev];
            accCB.Min.X = Math.min(pc.Min.X, accCB.Min.X);
            accCB.Min.Y = Math.min(pc.Min.Y, accCB.Min.Y);
            accCB.Min.Z = Math.min(pc.Min.Z, accCB.Min.Z);
            accCB.Max.X = Math.max(pc.Max.X, accCB.Max.X);
            accCB.Max.Y = Math.max(pc.Max.Y, accCB.Max.Y);
            accCB.Max.Z = Math.max(pc.Max.Z, accCB.Max.Z);

            accLeafCountB += bins.binLeafCounts[prev];
        }

        if (bestLeafCountB == 0 || bestLeafCountB == totalLeafCount || bestSAH == Float.MAX_VALUE
                || Float.isNaN(bestSAH) || Float.isInfinite(bestSAH)) {
            handleDegeneracy(subtrees, usePongBuffer, subtreeRegionStartIndex, nodeIndex, subtreeCount, parentNodeIndex, childIndexInParent, centroidBounds, ctx, workerIndex, dispatcher);
            return;
        }

        BoundingBox.BoundingBox4 bestBoundsA = new BoundingBox.BoundingBox4(
                bins.binBoundsScan[splitIndex - 1].Min.X, bins.binBoundsScan[splitIndex - 1].Min.Y, bins.binBoundsScan[splitIndex - 1].Min.Z,
                bins.binBoundsScan[splitIndex - 1].Max.X, bins.binBoundsScan[splitIndex - 1].Max.Y, bins.binBoundsScan[splitIndex - 1].Max.Z);
        BoundingBox.BoundingBox4 bestCentroidA = new BoundingBox.BoundingBox4(
                bins.binCentroidBoundsScan[splitIndex - 1].Min.X, bins.binCentroidBoundsScan[splitIndex - 1].Min.Y, bins.binCentroidBoundsScan[splitIndex - 1].Min.Z,
                bins.binCentroidBoundsScan[splitIndex - 1].Max.X, bins.binCentroidBoundsScan[splitIndex - 1].Max.Y, bins.binCentroidBoundsScan[splitIndex - 1].Max.Z);

        int subtreeCountA = 0;
        int subtreeCountB = 0;

        if (ctx.subtreesPong != null && ctx.subtreesPong.Allocated()) {
            Buffer<NodeChild> subtreesNext = usePongBuffer ? ctx.subtreesPing : ctx.subtreesPong;
            boolean useSTPart = true;
            if (ctx.multithreaded && !ctx.deterministic) {
                SharedTaskData td = new SharedTaskData(ctx.workerBins.length, subtreeRegionStartIndex, subtreeCount,
                        MinimumSubtreesPerThreadForPartitioning, ctx.getTargetTaskCountForInnerLoop(subtreeCount));
                if (td.taskCount > 1) {
                    int[] counts = new int[2];
                    multithreadedPartition(ctx, subtrees, subtreesNext, subtreeRegionStartIndex, subtreeCount, splitIndex, td, workerIndex, dispatcher, counts);
                    subtreeCountA = counts[0];
                    subtreeCountB = counts[1];
                    useSTPart = false;
                }
            }
            if (useSTPart) {
                MemorySegment srcMem = subtrees.Memory;
                MemorySegment dstMem = subtreesNext.Memory;
                MemorySegment binMem = ctx.binIndices.Memory;
                for (int i = 0; i < subtreeCount; ++i) {
                    int srcIdx = subtreeRegionStartIndex + i;
                    int bIdx = binMem.get(ValueLayout.JAVA_BYTE, srcIdx) & 0xFF;
                    int dstLocal = (bIdx >= splitIndex) ? (subtreeCount - ++subtreeCountB) : (subtreeCountA++);
                    MemorySegment.copy(srcMem, (long) srcIdx * NodeChild.BYTE_SIZE, dstMem, (long) (subtreeRegionStartIndex + dstLocal) * NodeChild.BYTE_SIZE, NodeChild.BYTE_SIZE);
                }
            }
            subtrees = subtreesNext;
            usePongBuffer = !usePongBuffer;
        } else {
            // In-place sequential partition fallback
            MemorySegment mem = subtrees.Memory;
            NodeChild tmpA = new NodeChild();
            NodeChild tmpB = new NodeChild();
            while (subtreeCountA + subtreeCountB < subtreeCount) {
                int idxA = subtreeRegionStartIndex + subtreeCountA;
                int bIdx = computeBinIndex(centroidAxisMin, offsetToBinIndexAxis, maxBinIndex, mem, (long) idxA * NodeChild.BYTE_SIZE, axis);
                if (bIdx >= splitIndex) {
                    int idxB = subtreeRegionStartIndex + subtreeCount - subtreeCountB - 1;
                    NodeChild.readInto(mem, (long) idxA * NodeChild.BYTE_SIZE, tmpA);
                    NodeChild.readInto(mem, (long) idxB * NodeChild.BYTE_SIZE, tmpB);
                    NodeChild.writeTo(mem, (long) idxA * NodeChild.BYTE_SIZE, tmpB);
                    NodeChild.writeTo(mem, (long) idxB * NodeChild.BYTE_SIZE, tmpA);
                    ++subtreeCountB;
                } else {
                    ++subtreeCountA;
                }
            }
        }

        int leafCountB = bestLeafCountB;
        int leafCountA = totalLeafCount - leafCountB;
        int[] indices = new int[2];
        buildNode(bestBoundsA, bestBoundsB, leafCountA, leafCountB, subtrees, subtreeRegionStartIndex, subtreeCount,
                ctx, nodeIndex, parentNodeIndex, childIndexInParent, subtreeCountA, subtreeCountB, indices);
        int nodeChildIndexA = indices[0];
        int nodeChildIndexB = indices[1];

        int targetNodeTaskCount = ctx.getTargetTaskCountForNodes(subtreeCount);
        boolean pushB = ctx.multithreaded && targetNodeTaskCount > 1
                && subtreeCountA >= MinimumSubtreesPerThreadForNodeJob
                && subtreeCountB >= MinimumSubtreesPerThreadForNodeJob;
        ContinuationHandle nodeBCont = null;
        if (pushB) {
            final boolean fUsePong = usePongBuffer;
            final int fStartB = subtreeRegionStartIndex + subtreeCountA;
            final int fCountB = subtreeCountB;
            final int fNodeB = nodeChildIndexB;
            final int fParent = nodeIndex;
            Task task = new Task((id, uCtx, wIdx, disp) ->
                    binnedBuildNode(fUsePong, fStartB, fNodeB, fCountB, fParent, 1, bestCentroidB, ctx, wIdx, disp),
                    null, 0L);
            nodeBCont = ctx.taskStack.AllocateContinuationAndPush(new Task[]{task}, workerIndex, dispatcher, 0L);
        }
        if (subtreeCountA > 1) {
            binnedBuildNode(usePongBuffer, subtreeRegionStartIndex, nodeChildIndexA, subtreeCountA, nodeIndex, 0, bestCentroidA, ctx, workerIndex, dispatcher);
        }
        if (!pushB && subtreeCountB > 1) {
            binnedBuildNode(usePongBuffer, subtreeRegionStartIndex + subtreeCountA, nodeChildIndexB, subtreeCountB, nodeIndex, 1, bestCentroidB, ctx, workerIndex, dispatcher);
        }
        if (pushB) {
            ctx.taskStack.WaitForCompletion(nodeBCont, workerIndex, dispatcher);
        }
    }

    static void binnedBuild(
            Buffer<NodeChild> subtrees, Buffer<Node> nodes, Buffer<Metanode> metanodes, Buffer<Leaf> leaves,
            BufferPool pool, IThreadDispatcher dispatcher, TaskStack taskStackPointer,
            int workerIndex, int workerCount, int targetTaskCount,
            int maximumSubtreeStackAllocationCount, int minimumBinCount, int maximumBinCount,
            float leafToBinMultiplier, int microsweepThreshold, boolean deterministic) {
        int subtreeCount = subtrees.Length();
        if (subtreeCount == 0) return;
        if (subtreeCount <= 2) {
            Node root = new Node();
            root.A = subtrees.get(0);
            if (subtreeCount == 2) root.B = subtrees.get(1);
            nodes.set(0, root);
            if (metanodes != null && metanodes.Allocated()) {
                Metanode.setAll(metanodes, 0, -1, -1, 0);
            }
            if (leaves != null && leaves.Allocated()) {
                if (root.A.Index < 0) leaves.setInt(Tree.Encode(root.A.Index), Leaf.pack(0, 0));
                if (subtreeCount == 2 && root.B.Index < 0) leaves.setInt(Tree.Encode(root.B.Index), Leaf.pack(0, 1));
            }
            return;
        }
        if (nodes.Length() < subtreeCount - 1) {
            throw new IllegalArgumentException("The nodes buffer is too small to hold all the nodes that will be necessary for the input subtrees.");
        }
        if (maximumBinCount > 255) {
            throw new IllegalArgumentException("Maximum bin count must fit in a byte (maximum of 255).");
        }
        if (dispatcher != null && pool == null) {
            throw new IllegalArgumentException("If a ThreadDispatcher has been given to BinnedBuild, a BufferPool must also be provided.");
        }

        minimumBinCount = Math.max(2, minimumBinCount);
        maximumBinCount = Math.max(2, maximumBinCount);
        int allocatedBinCount = Math.max(maximumBinCount, microsweepThreshold);

        Buffer<NodeChild> subtreesPong = Buffer.empty(NodeChild.CODEC);
        Buffer<Byte> binIndices = Buffer.empty(UnmanagedCodec.BYTE);
        boolean requiresReturn = false;
        if (pool != null) {
            subtreesPong = pool.take(subtreeCount, NodeChild.CODEC);
            binIndices = pool.take(subtreeCount, UnmanagedCodec.BYTE);
            requiresReturn = true;
        }

        try {
            if (dispatcher == null && taskStackPointer == null) {
                WorkerBins[] bins = new WorkerBins[]{new WorkerBins(allocatedBinCount)};
                BuildContext ctx = new BuildContext(
                        minimumBinCount, maximumBinCount, leafToBinMultiplier, microsweepThreshold, deterministic,
                        subtrees, subtreesPong, leaves, nodes, metanodes, binIndices,
                        false, null, subtreeCount, 1, bins);
                binnedBuildNode(false, 0, 0, subtreeCount, -1, -1, null, ctx, 0, null);
            } else {
                int effWorkerCount = workerCount < 0 ? dispatcher.ThreadCount() : workerCount;
                int effTargetTaskCount = targetTaskCount < 0 ? dispatcher.ThreadCount() : targetTaskCount;
                WorkerBins[] bins = new WorkerBins[effWorkerCount];
                for (int i = 0; i < effWorkerCount; ++i) {
                    bins[i] = new WorkerBins(allocatedBinCount);
                }
                boolean dispatchInternally = taskStackPointer == null;
                TaskStack ts = dispatchInternally ? new TaskStack(pool, dispatcher, effWorkerCount) : taskStackPointer;
                try {
                    BuildContext ctx = new BuildContext(
                            minimumBinCount, maximumBinCount, leafToBinMultiplier, microsweepThreshold, deterministic,
                            subtrees, subtreesPong, leaves, nodes, metanodes, binIndices,
                            true, ts, subtreeCount, effTargetTaskCount, bins);
                    if (dispatchInternally) {
                        ts.PushUnsafely(new Task((id, uCtx, wIdx, disp) -> {
                            binnedBuildNode(false, 0, 0, subtreeCount, -1, -1, null, ctx, wIdx, disp);
                            ts.RequestStop();
                        }, null, 0L), 0, dispatcher);
                        TaskStack.DispatchWorkers(dispatcher, ts, effWorkerCount);
                    } else {
                        binnedBuildNode(false, 0, 0, subtreeCount, -1, -1, null, ctx, workerIndex, dispatcher);
                    }
                } finally {
                    if (dispatchInternally) {
                        ts.Dispose(pool, dispatcher);
                    }
                }
            }
        } finally {
            if (requiresReturn) {
                pool.returnBuffer(binIndices);
                pool.returnBuffer(subtreesPong);
            }
        }
    }

    /**
     * Timing diagnostics matching {@code Tree.NodeTimes}.
     */
    public static final class NodeTimes {
        public double Total;
        public double CentroidPrepass;
        public double Binning;
        public double Partition;
        public boolean MTPrepass;
        public boolean MTBinning;
        public boolean MTPartition;
        public int TargetTaskCount;
        public int SubtreeCount;
    }

    private static final class WorkerBins {
        final BoundingBox.BoundingBox4[] binBounds;
        final BoundingBox.BoundingBox4[] binCentroidBounds;
        final BoundingBox.BoundingBox4[] binBoundsScan;
        final BoundingBox.BoundingBox4[] binCentroidBoundsScan;
        final int[] binLeafCounts;
        final NodeChild[] microsweepCache;

        WorkerBins(int capacity) {
            this.binBounds = new BoundingBox.BoundingBox4[capacity];
            this.binCentroidBounds = new BoundingBox.BoundingBox4[capacity];
            this.binBoundsScan = new BoundingBox.BoundingBox4[capacity];
            this.binCentroidBoundsScan = new BoundingBox.BoundingBox4[capacity];
            this.binLeafCounts = new int[capacity];
            this.microsweepCache = new NodeChild[capacity];
            for (int i = 0; i < capacity; ++i) {
                this.binBounds[i] = new BoundingBox.BoundingBox4();
                this.binCentroidBounds[i] = new BoundingBox.BoundingBox4();
                this.binBoundsScan[i] = new BoundingBox.BoundingBox4();
                this.binCentroidBoundsScan[i] = new BoundingBox.BoundingBox4();
                this.microsweepCache[i] = new NodeChild();
            }
        }
    }

    private static final class BuildContext {
        final int minimumBinCount;
        final int maximumBinCount;
        final float leafToBinMultiplier;
        final int microsweepThreshold;
        final boolean deterministic;
        final boolean writeLeaves;
        final Buffer<Leaf> leaves;
        final Buffer<NodeChild> subtreesPing;
        final Buffer<NodeChild> subtreesPong;
        final Buffer<Node> nodes;
        final Buffer<Metanode> metanodes;
        final Buffer<Byte> binIndices;

        final boolean multithreaded;
        final TaskStack taskStack;
        final int originalSubtreeCount;
        final int topLevelTargetTaskCount;
        final WorkerBins[] workerBins;

        BuildContext(
                int minimumBinCount, int maximumBinCount, float leafToBinMultiplier, int microsweepThreshold,
                boolean deterministic, Buffer<NodeChild> subtreesPing, Buffer<NodeChild> subtreesPong,
                Buffer<Leaf> leaves, Buffer<Node> nodes, Buffer<Metanode> metanodes, Buffer<Byte> binIndices,
                boolean multithreaded, TaskStack taskStack, int originalSubtreeCount, int topLevelTargetTaskCount,
                WorkerBins[] workerBins) {
            this.minimumBinCount = minimumBinCount;
            this.maximumBinCount = maximumBinCount;
            this.leafToBinMultiplier = leafToBinMultiplier;
            this.microsweepThreshold = microsweepThreshold;
            this.deterministic = deterministic;
            this.writeLeaves = leaves != null && leaves.Allocated();
            this.leaves = leaves;
            this.subtreesPing = subtreesPing;
            this.subtreesPong = subtreesPong;
            this.nodes = nodes;
            this.metanodes = metanodes;
            this.binIndices = binIndices;
            this.multithreaded = multithreaded;
            this.taskStack = taskStack;
            this.originalSubtreeCount = originalSubtreeCount;
            this.topLevelTargetTaskCount = topLevelTargetTaskCount;
            this.workerBins = workerBins;
        }

        WorkerBins getBins(int workerIndex) {
            return multithreaded ? workerBins[workerIndex] : workerBins[0];
        }

        int getTargetTaskCountForInnerLoop(int subtreeCount) {
            return multithreaded ? (int) Math.ceil(topLevelTargetTaskCount * (float) subtreeCount / originalSubtreeCount) : 1;
        }

        int getTargetTaskCountForNodes(int subtreeCount) {
            return multithreaded ? (int) Math.ceil(TargetTaskCountMultiplierForNodePushOverInnerLoop * topLevelTargetTaskCount * (float) subtreeCount / originalSubtreeCount) : 1;
        }
    }

    private static final class SharedTaskData {
        final int workerCount;
        final int taskCount;
        final int subtreeStartIndex;
        final int slotsPerTaskBase;
        final int slotRemainder;
        final boolean taskCountFitsInWorkerCount;

        SharedTaskData(int workerCount, int subtreeStartIndex, int slotCount, int minimumSlotsPerTask, int targetTaskCount) {
            this.workerCount = workerCount;
            int taskSize = Math.max(minimumSlotsPerTask, slotCount / Math.max(1, targetTaskCount));
            this.taskCount = (slotCount + taskSize - 1) / taskSize;
            this.subtreeStartIndex = subtreeStartIndex;
            this.slotsPerTaskBase = slotCount / this.taskCount;
            this.slotRemainder = slotCount - this.taskCount * this.slotsPerTaskBase;
            this.taskCountFitsInWorkerCount = this.taskCount <= workerCount;
        }

        int getStart(int taskId) {
            int remTasks = Math.min(slotRemainder, taskId);
            return subtreeStartIndex + (slotsPerTaskBase + 1) * remTasks + slotsPerTaskBase * (taskId - remTasks);
        }

        int getCount(int taskId) {
            return taskId >= slotRemainder ? slotsPerTaskBase : slotsPerTaskBase + 1;
        }
    }
}
