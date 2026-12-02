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

import net.chiretallyn.bepu.utilities.collections.QuickList;
import net.chiretallyn.bepu.utilities.memory.Buffer;

/**
 * Max-heap of internal nodes prioritized by surface area cost used by {@link Tree#CollectSubtrees}.
 */
final class SubtreeBinaryHeap {

    public final SubtreeHeapEntry[] Entries;
    public int Count;

    public SubtreeBinaryHeap(SubtreeHeapEntry[] entries) {
        this.Entries = entries;
        this.Count = 0;
    }

    public void Insert(Node node, QuickList<Integer> subtrees) {
        for (int childIndex = 0; childIndex < 2; ++childIndex) {
            NodeChild child = node.child(childIndex);
            if (child.Index >= 0) {
                int index = Count;
                float cost = Tree.ComputeBoundsMetric(child.Min, child.Max);
                ++Count;
                while (index > 0) {
                    int parentIndex = (index - 1) >> 1;
                    SubtreeHeapEntry parent = Entries[parentIndex];
                    if (parent.Cost < cost) {
                        Entries[index].Index = parent.Index;
                        Entries[index].Cost = parent.Cost;
                        index = parentIndex;
                    } else {
                        break;
                    }
                }
                Entries[index].Index = child.Index;
                Entries[index].Cost = cost;
            } else {
                subtrees.AddUnsafely(child.Index);
            }
        }
    }

    private void pop(SubtreeHeapEntry outEntry) {
        outEntry.Index = Entries[0].Index;
        outEntry.Cost = Entries[0].Cost;
        --Count;
        int lastIdx = Entries[Count].Index;
        float cost = Entries[Count].Cost;

        int index = 0;
        while (true) {
            int childIndexA = (index << 1) + 1;
            int childIndexB = (index << 1) + 2;
            if (childIndexB < Count) {
                SubtreeHeapEntry childA = Entries[childIndexA];
                SubtreeHeapEntry childB = Entries[childIndexB];
                if (childA.Cost > childB.Cost) {
                    if (cost > childA.Cost) break;
                    Entries[index].Index = childA.Index;
                    Entries[index].Cost = childA.Cost;
                    index = childIndexA;
                } else {
                    if (cost > childB.Cost) break;
                    Entries[index].Index = childB.Index;
                    Entries[index].Cost = childB.Cost;
                    index = childIndexB;
                }
            } else if (childIndexA < Count) {
                SubtreeHeapEntry childA = Entries[childIndexA];
                if (cost > childA.Cost) break;
                Entries[index].Index = childA.Index;
                Entries[index].Cost = childA.Cost;
                index = childIndexA;
            } else {
                break;
            }
        }
        Entries[index].Index = lastIdx;
        Entries[index].Cost = cost;
    }

    public boolean TryPop(Buffer<Metanode> metanodes, int[] remainingSubtreeSpace, QuickList<Integer> subtrees, int[] outIndex, float[] outCost) {
        SubtreeHeapEntry entry = new SubtreeHeapEntry();
        while (Count > 0) {
            pop(entry);
            if (remainingSubtreeSpace[0] >= 1 && Metanode.getRefineFlag(metanodes, entry.Index) == 0) {
                outIndex[0] = entry.Index;
                outCost[0] = entry.Cost;
                remainingSubtreeSpace[0] -= 1;
                return true;
            } else {
                subtrees.AddUnsafely(entry.Index);
            }
        }
        outIndex[0] = -1;
        outCost[0] = -1f;
        return false;
    }
}
