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
import net.chiretallyn.bepu.utilities.Vector3;
import net.chiretallyn.bepu.utilities.memory.Buffer;
import net.chiretallyn.bepu.utilities.memory.BufferPool;

/**
 * Companion implementation of {@code Tree_SweepBuilder.cs} (top-down exact SAH sweep builder).
 */
final class TreeSweepBuilder {

    private TreeSweepBuilder() {
    }

    private static void sortIndicesByCentroid(int[] arr, int l, int r, float[] centroids) {
        while (l < r) {
            if (r - l <= 16) {
                for (int i = l + 1; i <= r; ++i) {
                    int key = arr[i];
                    float keyVal = centroids[key];
                    int j = i - 1;
                    while (j >= l && centroids[arr[j]] > keyVal) {
                        arr[j + 1] = arr[j];
                        --j;
                    }
                    arr[j + 1] = key;
                }
                return;
            }
            int mid = (l + r) >>> 1;
            float pivot = centroids[arr[mid]];
            int i = l, j = r;
            while (i <= j) {
                while (centroids[arr[i]] < pivot) ++i;
                while (centroids[arr[j]] > pivot) --j;
                if (i <= j) {
                    int tmp = arr[i];
                    arr[i] = arr[j];
                    arr[j] = tmp;
                    ++i;
                    --j;
                }
            }
            if (j - l < r - i) {
                if (l < j) sortIndicesByCentroid(arr, l, j, centroids);
                l = i;
            } else {
                if (i < r) sortIndicesByCentroid(arr, i, r, centroids);
                r = j;
            }
        }
    }

    private static void findPartitionForAxis(
            BoundingBox[] boundingBoxes, BoundingBox[] aMerged, float[] centroids, int[] indexMap, int count,
            AxisPartitionResult out) {
        sortIndicesByCentroid(indexMap, 0, count - 1, centroids);

        int lastIndex = count - 1;
        BoundingBox first = boundingBoxes[indexMap[0]];
        aMerged[0].Min().set(first.Min());
        aMerged[0].Max().set(first.Max());
        for (int i = 1; i < lastIndex; ++i) {
            BoundingBox.CreateMerged(aMerged[i - 1], boundingBoxes[indexMap[i]], aMerged[i]);
        }

        BoundingBox bMerged = new BoundingBox(new Vector3(Float.MAX_VALUE), new Vector3(-Float.MAX_VALUE));
        float bestCost = Float.MAX_VALUE;
        int splitIndex = 0;
        out.a.Min().set(bMerged.Min());
        out.a.Max().set(bMerged.Max());
        out.b.Min().set(bMerged.Min());
        out.b.Max().set(bMerged.Max());
        int leafCountA = 0, leafCountB = 0;
        final float normalEpsilon = 1.1754943508e-38f;

        for (int i = lastIndex; i >= 1; --i) {
            int aIndex = i - 1;
            int subtreeIndex = indexMap[i];
            BoundingBox.CreateMerged(bMerged, boundingBoxes[subtreeIndex], bMerged);

            float aCost = i * (1f + i * 0.001f) * (normalEpsilon + Tree.ComputeBoundsMetric(aMerged[aIndex]));
            int bCount = count - i;
            float bCost = bCount * (1f + bCount * 0.001f) * (normalEpsilon + Tree.ComputeBoundsMetric(bMerged));
            float totalCost = aCost + bCost;
            if (totalCost < bestCost) {
                bestCost = totalCost;
                splitIndex = i;
                out.a.Min().set(aMerged[aIndex].Min());
                out.a.Max().set(aMerged[aIndex].Max());
                out.b.Min().set(bMerged.Min());
                out.b.Max().set(bMerged.Max());
                leafCountA = i;
                leafCountB = bCount;
            }
        }
        out.splitIndex = splitIndex;
        out.cost = bestCost;
        out.leafCountA = leafCountA;
        out.leafCountB = leafCountB;
    }

    private static void findPartition(SweepResources leaves, int start, int count, AxisPartitionResult out) {
        for (int i = 0; i < count; ++i) {
            int orig = leaves.indexMap[i + start];
            leaves.indexMapX[i] = orig;
            leaves.indexMapY[i] = orig;
            leaves.indexMapZ[i] = orig;
        }
        AxisPartitionResult rx = new AxisPartitionResult();
        AxisPartitionResult ry = new AxisPartitionResult();
        AxisPartitionResult rz = new AxisPartitionResult();

        findPartitionForAxis(leaves.bounds, leaves.merged, leaves.centroidsX, leaves.indexMapX, count, rx);
        findPartitionForAxis(leaves.bounds, leaves.merged, leaves.centroidsY, leaves.indexMapY, count, ry);
        findPartitionForAxis(leaves.bounds, leaves.merged, leaves.centroidsZ, leaves.indexMapZ, count, rz);

        AxisPartitionResult best;
        int[] bestMap;
        if (rx.cost <= ry.cost && rx.cost <= rz.cost) {
            best = rx;
            bestMap = leaves.indexMapX;
        } else if (ry.cost <= rz.cost) {
            best = ry;
            bestMap = leaves.indexMapY;
        } else {
            best = rz;
            bestMap = leaves.indexMapZ;
        }
        System.arraycopy(bestMap, 0, leaves.indexMap, start, count);
        out.splitIndex = best.splitIndex + start;
        out.cost = best.cost;
        out.a.Min().set(best.a.Min());
        out.a.Max().set(best.a.Max());
        out.b.Min().set(best.b.Min());
        out.b.Max().set(best.b.Max());
        out.leafCountA = best.leafCountA;
        out.leafCountB = best.leafCountB;
    }

    private static void splitLeavesIntoChildren(Tree tree, SweepResources leaves, int start, int count, int nodeIndex) {
        AxisPartitionResult part = new AxisPartitionResult();
        findPartition(leaves, start, count, part);

        Node node = new Node();
        node.A.setBounds(part.a);
        node.B.setBounds(part.b);
        node.A.LeafCount = part.leafCountA;
        node.B.LeafCount = part.leafCountB;

        if (part.leafCountA > 1) {
            node.A.Index = createSweepBuilderNode(tree, nodeIndex, 0, leaves, start, part.leafCountA);
        } else {
            int leafIndex = leaves.indexMap[start];
            tree.Leaves.setInt(leafIndex, Leaf.pack(nodeIndex, 0));
            node.A.Index = Tree.Encode(leafIndex);
        }
        if (part.leafCountB > 1) {
            node.B.Index = createSweepBuilderNode(tree, nodeIndex, 1, leaves, part.splitIndex, part.leafCountB);
        } else {
            int leafIndex = leaves.indexMap[part.splitIndex];
            tree.Leaves.setInt(leafIndex, Leaf.pack(nodeIndex, 1));
            node.B.Index = Tree.Encode(leafIndex);
        }
        tree.Nodes.set(nodeIndex, node);
    }

    private static int createSweepBuilderNode(Tree tree, int parentIndex, int indexInParent, SweepResources leaves, int start, int count) {
        int nodeIndex = tree.allocateNode();
        Metanode.setAll(tree.Metanodes, nodeIndex, parentIndex, indexInParent, 0);

        if (count <= 2) {
            Node node = new Node();
            for (int i = 0; i < count; ++i) {
                int leafIndex = leaves.indexMap[i + start];
                tree.Leaves.setInt(leafIndex, Leaf.pack(nodeIndex, i));
                NodeChild child = node.child(i);
                child.setBounds(leaves.bounds[leafIndex]);
                child.Index = Tree.Encode(leafIndex);
                child.LeafCount = 1;
            }
            tree.Nodes.set(nodeIndex, node);
            return nodeIndex;
        }
        splitLeavesIntoChildren(tree, leaves, start, count, nodeIndex);
        return nodeIndex;
    }

    static void sweepBuild(Tree tree, BufferPool pool, Buffer<BoundingBox> leafBounds) {
        if (leafBounds.Length() <= 0) {
            throw new IllegalArgumentException("Length must be positive.");
        }
        tree.NodeCount = 0;
        if (tree.Leaves.Length() < leafBounds.Length()) {
            tree.Resize(pool, leafBounds.Length());
        }
        tree.LeafCount = leafBounds.Length();

        SweepResources leaves = new SweepResources(leafBounds.Length());
        for (int i = 0; i < leafBounds.Length(); ++i) {
            BoundingBox b = leafBounds.get(i);
            leaves.bounds[i] = b;
            leaves.indexMap[i] = i;
            leaves.centroidsX[i] = b.Min().X + b.Max().X;
            leaves.centroidsY[i] = b.Min().Y + b.Max().Y;
            leaves.centroidsZ[i] = b.Min().Z + b.Max().Z;
        }
        createSweepBuilderNode(tree, -1, -1, leaves, 0, leafBounds.Length());
        tree.markEmbreeDirty();
    }

    private static final class SweepResources {
        final BoundingBox[] bounds;
        final int[] indexMap;
        final int[] indexMapX;
        final int[] indexMapY;
        final int[] indexMapZ;
        final float[] centroidsX;
        final float[] centroidsY;
        final float[] centroidsZ;
        final BoundingBox[] merged;

        SweepResources(int count) {
            this.bounds = new BoundingBox[count];
            this.indexMap = new int[count];
            this.indexMapX = new int[count];
            this.indexMapY = new int[count];
            this.indexMapZ = new int[count];
            this.centroidsX = new float[count];
            this.centroidsY = new float[count];
            this.centroidsZ = new float[count];
            this.merged = new BoundingBox[count];
            for (int i = 0; i < count; ++i) {
                this.merged[i] = new BoundingBox();
            }
        }
    }

    private static final class AxisPartitionResult {
        final BoundingBox a = new BoundingBox();
        final BoundingBox b = new BoundingBox();
        int splitIndex;
        float cost;
        int leafCountA;
        int leafCountB;
    }
}
