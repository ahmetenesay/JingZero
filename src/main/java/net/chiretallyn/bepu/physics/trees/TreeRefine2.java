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

import net.chiretallyn.bepu.utilities.IThreadDispatcher;
import net.chiretallyn.bepu.utilities.collections.QuickList;
import net.chiretallyn.bepu.utilities.memory.Buffer;
import net.chiretallyn.bepu.utilities.memory.BufferPool;
import net.chiretallyn.bepu.utilities.memory.UnmanagedCodec;
import net.chiretallyn.bepu.utilities.taskscheduling.Task;
import net.chiretallyn.bepu.utilities.taskscheduling.TaskStack;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/**
 * Companion implementation of {@code Tree_Refine2.cs}: incremental root and subtree
 * binned refinement (single-threaded and multithreaded).
 */
final class TreeRefine2 {

    private static final int FLAG_FOR_ROOT_REFINEMENT_SUBTREE = 1 << 30;

    private TreeRefine2() {
    }

    private static int reifyRootRefinementNodeChild(Tree tree, int index, QuickList<Integer> refinementNodeIndices, int realNodeIndex, int childIndexInParent) {
        if (index < 0) {
            tree.Leaves.setInt(Tree.Encode(index), Leaf.pack(realNodeIndex, childIndexInParent));
            return index;
        }
        int mapped;
        if (Integer.compareUnsigned(index, FLAG_FOR_ROOT_REFINEMENT_SUBTREE) < 0) {
            mapped = refinementNodeIndices.get(index);
        } else {
            mapped = index & ~FLAG_FOR_ROOT_REFINEMENT_SUBTREE;
        }
        Metanode.setParentAndIndex(tree.Metanodes, mapped, realNodeIndex, childIndexInParent);
        return mapped;
    }

    private static void reifyRootRefinement(int startIndex, int endIndex, QuickList<Integer> nodeIndices, Buffer<Node> refinementNodes, Tree tree) {
        for (int i = startIndex; i < endIndex; ++i) {
            int realNodeIndex = nodeIndices.get(i);
            Node refinedNode = refinementNodes.get(i);
            refinedNode.A.Index = reifyRootRefinementNodeChild(tree, refinedNode.A.Index, nodeIndices, realNodeIndex, 0);
            refinedNode.B.Index = reifyRootRefinementNodeChild(tree, refinedNode.B.Index, nodeIndices, realNodeIndex, 1);
            tree.Nodes.set(realNodeIndex, refinedNode);
        }
    }

    private static int reifySubtreeRefinementNodeChild(Tree tree, int index, QuickList<Integer> refinementNodeIndices, int realNodeIndex, int childIndexInParent) {
        if (index < 0) {
            tree.Leaves.setInt(Tree.Encode(index), Leaf.pack(realNodeIndex, childIndexInParent));
            return index;
        }
        int mapped = refinementNodeIndices.get(index);
        Metanode.setParentAndIndex(tree.Metanodes, mapped, realNodeIndex, childIndexInParent);
        return mapped;
    }

    private static void reifySubtreeRefinement(int startIndex, int endIndex, QuickList<Integer> nodeIndices, Buffer<Node> refinementNodes, Tree tree) {
        for (int i = startIndex; i < endIndex; ++i) {
            int realNodeIndex = nodeIndices.get(i);
            Node refinedNode = refinementNodes.get(i);
            refinedNode.A.Index = reifySubtreeRefinementNodeChild(tree, refinedNode.A.Index, nodeIndices, realNodeIndex, 0);
            refinedNode.B.Index = reifySubtreeRefinementNodeChild(tree, refinedNode.B.Index, nodeIndices, realNodeIndex, 1);
            tree.Nodes.set(realNodeIndex, refinedNode);
        }
    }

    private static void findSubtreeRefinementTargetsRec(
            Tree tree, int nodeIndex, int leftLeafCount, int subtreeRefinementSize, int targetCount,
            int[] startIndex, int endIndex, QuickList<Integer> targets) {
        if (startIndex[0] >= endIndex || targets.Count == targetCount) return;

        MemorySegment mem = tree.Nodes.Memory;
        long offA = (long) nodeIndex * Node.BYTE_SIZE + Node.OFFSET_A;
        long offB = (long) nodeIndex * Node.BYTE_SIZE + Node.OFFSET_B;
        int aLc = mem.get(ValueLayout.JAVA_INT_UNALIGNED, offA + NodeChild.OFFSET_LEAF_COUNT);
        int aIdx = mem.get(ValueLayout.JAVA_INT_UNALIGNED, offA + NodeChild.OFFSET_INDEX);
        int bLc = mem.get(ValueLayout.JAVA_INT_UNALIGNED, offB + NodeChild.OFFSET_LEAF_COUNT);
        int bIdx = mem.get(ValueLayout.JAVA_INT_UNALIGNED, offB + NodeChild.OFFSET_INDEX);

        int midpoint = leftLeafCount + aLc;
        if (startIndex[0] < midpoint) {
            if (aLc <= subtreeRefinementSize) {
                if (aLc > 2) targets.AddUnsafely(aIdx);
                startIndex[0] += aLc;
            } else {
                findSubtreeRefinementTargetsRec(tree, aIdx, leftLeafCount, subtreeRefinementSize, targetCount, startIndex, endIndex, targets);
            }
        }
        if (startIndex[0] >= endIndex || targets.Count == targetCount) return;

        if (startIndex[0] >= midpoint) {
            if (bLc <= subtreeRefinementSize) {
                if (bLc > 2) targets.AddUnsafely(bIdx);
                startIndex[0] += bLc;
            } else {
                findSubtreeRefinementTargetsRec(tree, bIdx, leftLeafCount + aLc, subtreeRefinementSize, targetCount, startIndex, endIndex, targets);
            }
        }
    }

    private static void findSubtreeRefinementTargets(Tree tree, int subtreeRefinementSize, int targetCount, int[] startIndex, QuickList<Integer> targets) {
        if (startIndex[0] >= tree.LeafCount || startIndex[0] < 0) startIndex[0] = 0;
        int initialStart = startIndex[0];
        findSubtreeRefinementTargetsRec(tree, 0, 0, subtreeRefinementSize, targetCount, startIndex, tree.LeafCount, targets);
        if (startIndex[0] >= tree.LeafCount && targets.Count < targetCount) {
            startIndex[0] = 0;
            findSubtreeRefinementTargetsRec(tree, 0, 0, subtreeRefinementSize, targetCount, startIndex, initialStart, targets);
        }
    }

    private static boolean isSubtreeRefinementTarget(QuickList<Integer> targets, NodeChild child, int parentTotalLeafCount, int subtreeRefinementSize) {
        if (child.LeafCount <= subtreeRefinementSize && parentTotalLeafCount > subtreeRefinementSize) {
            for (int i = 0; i < targets.Count; ++i) {
                if (targets.get(i) == child.Index) return true;
            }
        }
        return false;
    }

    private static void collectSubtreesForRootRefinementPQ(
            Tree tree, int rootRefinementSize, int subtreeRefinementSize,
            QuickList<Integer> subtreeTargets, QuickList<Integer> rootNodeIndices, QuickList<NodeChild> rootSubtrees) {
        BinaryHeap heap = new BinaryHeap(rootRefinementSize + 2);
        heap.insert(0, 0f);
        while (heap.count > 0 && heap.count + rootSubtrees.Count < rootRefinementSize) {
            int entryIdx = heap.popIndex();
            rootNodeIndices.AddUnsafely(entryIdx);
            Node node = tree.Nodes.get(entryIdx);
            int totalLc = node.A.LeafCount + node.B.LeafCount;
            tryPushChildPQ(subtreeRefinementSize, totalLc, subtreeTargets, node.B, heap, rootSubtrees);
            tryPushChildPQ(subtreeRefinementSize, totalLc, subtreeTargets, node.A, heap, rootSubtrees);
        }
        for (int i = 0; i < heap.count; ++i) {
            int idx = heap.indices[i];
            int p = Metanode.getParent(tree.Metanodes, idx);
            int iip = Metanode.getIndexInParent(tree.Metanodes, idx);
            NodeChild childInParent = new NodeChild();
            NodeChild.readInto(tree.Nodes.Memory, Node.childByteOffset(p, iip), childInParent);
            childInParent.Index |= FLAG_FOR_ROOT_REFINEMENT_SUBTREE;
            rootSubtrees.AddUnsafely(childInParent);
        }
    }

    private static void tryPushChildPQ(int subtreeRefinementSize, int nodeTotalLeafCount, QuickList<Integer> targets,
                                       NodeChild child, BinaryHeap heap, QuickList<NodeChild> rootSubtrees) {
        if (child.Index < 0) {
            rootSubtrees.AddUnsafely(child);
        } else if (isSubtreeRefinementTarget(targets, child, nodeTotalLeafCount, subtreeRefinementSize)) {
            NodeChild copy = child.copy();
            copy.Index |= FLAG_FOR_ROOT_REFINEMENT_SUBTREE;
            rootSubtrees.AddUnsafely(copy);
        } else {
            heap.insert(child.Index, TreeBinnedBuilder.estimateCost(child));
        }
    }

    private static void collectSubtreesForRootRefinementBalanced(
            Tree tree, int rootRefinementSize, int subtreeRefinementSize,
            QuickList<Integer> subtreeTargets, QuickList<Integer> rootNodeIndices, QuickList<NodeChild> rootSubtrees) {
        int[] stackNode = new int[rootRefinementSize + 2];
        int[] stackBudget = new int[rootRefinementSize + 2];
        int sp = 0;
        stackNode[sp] = 0;
        stackBudget[sp] = rootRefinementSize;
        ++sp;

        while (sp > 0) {
            --sp;
            int nodeIdx = stackNode[sp];
            int budget = stackBudget[sp];
            rootNodeIndices.AddUnsafely(nodeIdx);
            Node node = tree.Nodes.get(nodeIdx);
            int totalLc = node.A.LeafCount + node.B.LeafCount;
            int lowerBudget = Math.min((budget + 1) / 2, Math.min(node.A.LeafCount, node.B.LeafCount));
            int higherBudget = budget - lowerBudget;
            boolean smallerA = lowerBudget == node.A.LeafCount;
            int aBudget = smallerA ? lowerBudget : higherBudget;
            int bBudget = smallerA ? higherBudget : lowerBudget;

            if (bBudget == 1 || node.B.Index < 0 || isSubtreeRefinementTarget(subtreeTargets, node.B, totalLc, subtreeRefinementSize)) {
                NodeChild copy = node.B.copy();
                if (copy.Index >= 0) copy.Index |= FLAG_FOR_ROOT_REFINEMENT_SUBTREE;
                rootSubtrees.AddUnsafely(copy);
            } else {
                stackNode[sp] = node.B.Index;
                stackBudget[sp] = bBudget;
                ++sp;
            }
            if (aBudget == 1 || node.A.Index < 0 || isSubtreeRefinementTarget(subtreeTargets, node.A, totalLc, subtreeRefinementSize)) {
                NodeChild copy = node.A.copy();
                if (copy.Index >= 0) copy.Index |= FLAG_FOR_ROOT_REFINEMENT_SUBTREE;
                rootSubtrees.AddUnsafely(copy);
            } else {
                stackNode[sp] = node.A.Index;
                stackBudget[sp] = aBudget;
                ++sp;
            }
        }
    }

    private static void collectSubtreesForSubtreeRefinement(
            Tree tree, int targetRootNodeIndex, int[] stackBuf,
            QuickList<Integer> nodeIndices, QuickList<NodeChild> leaves) {
        int sp = 0;
        stackBuf[sp++] = targetRootNodeIndex;
        while (sp > 0) {
            int nodeIdx = stackBuf[--sp];
            Node node = tree.Nodes.get(nodeIdx);
            nodeIndices.AddUnsafely(nodeIdx);
            if (node.B.Index >= 0) stackBuf[sp++] = node.B.Index;
            else leaves.AddUnsafely(node.B);
            if (node.A.Index >= 0) stackBuf[sp++] = node.A.Index;
            else leaves.AddUnsafely(node.A);
        }
    }

    static void refine2ST(Tree tree, int rootRefinementSize, int[] subtreeRefinementStartIndex,
                          int subtreeRefinementCount, int subtreeRefinementSize, BufferPool pool, boolean usePriorityQueue) {
        if (tree.LeafCount <= 2) return;
        rootRefinementSize = Math.min(rootRefinementSize, tree.LeafCount);
        subtreeRefinementSize = Math.min(subtreeRefinementSize, tree.LeafCount);

        QuickList<Integer> targets = new QuickList<>(Math.max(1, subtreeRefinementCount), pool, UnmanagedCodec.INT);
        findSubtreeRefinementTargets(tree, subtreeRefinementSize, subtreeRefinementCount, subtreeRefinementStartIndex, targets);

        Buffer<Node> refinementNodesAlloc = pool.take(Math.max(1, Math.max(rootRefinementSize, subtreeRefinementSize)), Node.CODEC);
        try {
            if (rootRefinementSize > 0) {
                QuickList<NodeChild> rootSubtrees = new QuickList<>(rootRefinementSize, pool, NodeChild.CODEC);
                QuickList<Integer> rootNodeIndices = new QuickList<>(rootRefinementSize, pool, UnmanagedCodec.INT);
                if (usePriorityQueue) {
                    collectSubtreesForRootRefinementPQ(tree, rootRefinementSize, subtreeRefinementSize, targets, rootNodeIndices, rootSubtrees);
                } else {
                    collectSubtreesForRootRefinementBalanced(tree, rootRefinementSize, subtreeRefinementSize, targets, rootNodeIndices, rootSubtrees);
                }
                if (rootNodeIndices.Count > 0) {
                    Buffer<Node> rootNodes = refinementNodesAlloc.Slice(0, rootNodeIndices.Count);
                    TreeBinnedBuilder.binnedBuild(rootSubtrees.Span.Slice(0, rootSubtrees.Count), rootNodes,
                            Buffer.empty(Metanode.CODEC), Buffer.empty(Leaf.CODEC), pool, null, null, 0, -1, -1, 4096, 16, 64, 1f / 16f, 64, false);
                    reifyRootRefinement(0, rootNodeIndices.Count, rootNodeIndices, rootNodes, tree);
                }
                rootSubtrees.Dispose(pool);
                rootNodeIndices.Dispose(pool);
            }

            QuickList<Integer> stNodeIndices = new QuickList<>(Math.max(1, subtreeRefinementSize), pool, UnmanagedCodec.INT);
            QuickList<NodeChild> stLeaves = new QuickList<>(Math.max(1, subtreeRefinementSize), pool, NodeChild.CODEC);
            int[] stackBuf = new int[Math.max(4, subtreeRefinementSize + 2)];
            for (int i = 0; i < targets.Count; ++i) {
                collectSubtreesForSubtreeRefinement(tree, targets.get(i), stackBuf, stNodeIndices, stLeaves);
                if (stNodeIndices.Count > 0) {
                    Buffer<Node> rNodes = refinementNodesAlloc.Slice(0, stNodeIndices.Count);
                    TreeBinnedBuilder.binnedBuild(stLeaves.Span.Slice(0, stLeaves.Count), rNodes,
                            Buffer.empty(Metanode.CODEC), Buffer.empty(Leaf.CODEC), pool, null, null, 0, -1, -1, 4096, 16, 64, 1f / 16f, 64, false);
                    reifySubtreeRefinement(0, stNodeIndices.Count, stNodeIndices, rNodes, tree);
                }
                stNodeIndices.Count = 0;
                stLeaves.Count = 0;
            }
            stNodeIndices.Dispose(pool);
            stLeaves.Dispose(pool);
        } finally {
            targets.Dispose(pool);
            pool.returnBuffer(refinementNodesAlloc);
        }
        tree.markEmbreeDirty();
    }

    static void refine2MT(
            Tree tree, int rootRefinementSize, int[] subtreeRefinementStartIndex,
            int subtreeRefinementCount, int subtreeRefinementSize, BufferPool pool,
            int workerIndex, TaskStack taskStack, IThreadDispatcher dispatcher,
            boolean internallyDispatch, int workerCount, int targetTaskBudget,
            boolean deterministic, boolean usePriorityQueue) {
        if (tree.LeafCount <= 2) return;
        if (rootRefinementSize <= 0 && (subtreeRefinementCount <= 0 || subtreeRefinementSize <= 0)) return;
        if (subtreeRefinementSize <= 0) subtreeRefinementCount = 0;
        if (targetTaskBudget < 0) targetTaskBudget = dispatcher.ThreadCount();

        int effRootSize = Math.min(rootRefinementSize, tree.LeafCount);
        int effSubtreeSize = Math.min(subtreeRefinementSize, tree.LeafCount);
        QuickList<Integer> targets = new QuickList<>(Math.max(1, subtreeRefinementCount), pool, UnmanagedCodec.INT);
        findSubtreeRefinementTargets(tree, effSubtreeSize, subtreeRefinementCount, subtreeRefinementStartIndex, targets);

        int totalLeafCountInSubtrees = 0;
        for (int i = 0; i < targets.Count; ++i) {
            Node n = tree.Nodes.get(targets.get(i));
            totalLeafCountInSubtrees += n.A.LeafCount + n.B.LeafCount;
        }
        final int fTotalSubtreeLeaves = totalLeafCountInSubtrees;
        final int fTargetTaskBudget = targetTaskBudget;

        int rootCount = effRootSize > 0 ? 1 : 0;
        Task[] tasks = new Task[rootCount + targets.Count];
        for (int i = 0; i < targets.Count; ++i) {
            int targetNode = targets.get(i);
            tasks[i] = new Task((id, uCtx, wIdx, disp) -> {
                BufferPool wPool = disp.WorkerPools().get(wIdx);
                Node n = tree.Nodes.get(targetNode);
                int lc = n.A.LeafCount + n.B.LeafCount;
                int tc = (int) Math.ceil(fTargetTaskBudget * (float) lc / Math.max(1, effRootSize + fTotalSubtreeLeaves));
                QuickList<Integer> stNodes = new QuickList<>(Math.max(1, effSubtreeSize), wPool, UnmanagedCodec.INT);
                QuickList<NodeChild> stLeaves = new QuickList<>(Math.max(1, effSubtreeSize), wPool, NodeChild.CODEC);
                collectSubtreesForSubtreeRefinement(tree, targetNode, new int[Math.max(4, effSubtreeSize + 2)], stNodes, stLeaves);
                if (stNodes.Count > 0) {
                    Buffer<Node> rNodes = wPool.take(stNodes.Count, Node.CODEC);
                    if (tc > 1) {
                        TreeBinnedBuilder.binnedBuild(stLeaves.Span.Slice(0, stLeaves.Count), rNodes,
                                Buffer.empty(Metanode.CODEC), Buffer.empty(Leaf.CODEC), wPool, disp, taskStack,
                                wIdx, workerCount, tc, 4096, 16, 64, 1f / 16f, 64, deterministic);
                    } else {
                        TreeBinnedBuilder.binnedBuild(stLeaves.Span.Slice(0, stLeaves.Count), rNodes,
                                Buffer.empty(Metanode.CODEC), Buffer.empty(Leaf.CODEC), wPool, null, null,
                                wIdx, -1, -1, 4096, 16, 64, 1f / 16f, 64, deterministic);
                    }
                    reifySubtreeRefinement(0, stNodes.Count, stNodes, rNodes, tree);
                    wPool.returnBuffer(rNodes);
                }
                stNodes.Dispose(wPool);
                stLeaves.Dispose(wPool);
            }, null, targetNode);
        }
        if (effRootSize > 0) {
            tasks[tasks.length - 1] = new Task((id, uCtx, wIdx, disp) -> {
                BufferPool wPool = disp.WorkerPools().get(wIdx);
                int tc = (int) Math.ceil(fTargetTaskBudget * (float) effRootSize / Math.max(1, effRootSize + fTotalSubtreeLeaves));
                QuickList<NodeChild> rootSubtrees = new QuickList<>(effRootSize, wPool, NodeChild.CODEC);
                QuickList<Integer> rootNodeIndices = new QuickList<>(effRootSize, wPool, UnmanagedCodec.INT);
                if (usePriorityQueue) {
                    collectSubtreesForRootRefinementPQ(tree, effRootSize, effSubtreeSize, targets, rootNodeIndices, rootSubtrees);
                } else {
                    collectSubtreesForRootRefinementBalanced(tree, effRootSize, effSubtreeSize, targets, rootNodeIndices, rootSubtrees);
                }
                if (rootNodeIndices.Count > 0) {
                    Buffer<Node> rNodes = wPool.take(rootNodeIndices.Count, Node.CODEC);
                    if (tc > 1) {
                        TreeBinnedBuilder.binnedBuild(rootSubtrees.Span.Slice(0, rootSubtrees.Count), rNodes,
                                Buffer.empty(Metanode.CODEC), Buffer.empty(Leaf.CODEC), wPool, disp, taskStack,
                                wIdx, workerCount, tc, 4096, 16, 64, 1f / 16f, 64, deterministic);
                    } else {
                        TreeBinnedBuilder.binnedBuild(rootSubtrees.Span.Slice(0, rootSubtrees.Count), rNodes,
                                Buffer.empty(Metanode.CODEC), Buffer.empty(Leaf.CODEC), wPool, null, null,
                                wIdx, -1, -1, 4096, 16, 64, 1f / 16f, 64, deterministic);
                    }
                    reifyRootRefinement(0, rootNodeIndices.Count, rootNodeIndices, rNodes, tree);
                    wPool.returnBuffer(rNodes);
                }
                rootSubtrees.Dispose(wPool);
                rootNodeIndices.Dispose(wPool);
            }, null, 0L);
        }

        if (tasks.length > 0) {
            if (internallyDispatch) {
                taskStack.AllocateContinuationAndPush(tasks, workerIndex, dispatcher, 0L, TaskStack.GetRequestStopTask(taskStack));
                TaskStack.DispatchWorkers(dispatcher, taskStack, workerCount);
            } else {
                taskStack.RunTasks(tasks, workerIndex, dispatcher);
            }
        }
        targets.Dispose(pool);
        tree.markEmbreeDirty();
    }

    private static final class BinaryHeap {
        final int[] indices;
        final float[] costs;
        int count;

        BinaryHeap(int capacity) {
            this.indices = new int[capacity];
            this.costs = new float[capacity];
        }

        void insert(int indexToInsert, float cost) {
            int idx = count++;
            while (idx > 0) {
                int p = (idx - 1) >> 1;
                if (costs[p] < cost) {
                    indices[idx] = indices[p];
                    costs[idx] = costs[p];
                    idx = p;
                } else break;
            }
            indices[idx] = indexToInsert;
            costs[idx] = cost;
        }

        int popIndex() {
            int res = indices[0];
            --count;
            int lastIdx = indices[count];
            float lastCost = costs[count];
            int idx = 0;
            while (true) {
                int cA = (idx << 1) + 1;
                int cB = (idx << 1) + 2;
                if (cB < count) {
                    if (costs[cA] > costs[cB]) {
                        if (lastCost > costs[cA]) break;
                        indices[idx] = indices[cA];
                        costs[idx] = costs[cA];
                        idx = cA;
                    } else {
                        if (lastCost > costs[cB]) break;
                        indices[idx] = indices[cB];
                        costs[idx] = costs[cB];
                        idx = cB;
                    }
                } else if (cA < count) {
                    if (lastCost > costs[cA]) break;
                    indices[idx] = indices[cA];
                    costs[idx] = costs[cA];
                    idx = cA;
                } else break;
            }
            indices[idx] = lastIdx;
            costs[idx] = lastCost;
            return res;
        }
    }
}
