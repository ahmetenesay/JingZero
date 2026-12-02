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
import net.chiretallyn.bepu.utilities.memory.Buffer;
import net.chiretallyn.bepu.utilities.memory.BufferPool;
import net.chiretallyn.bepu.utilities.taskscheduling.ContinuationHandle;
import net.chiretallyn.bepu.utilities.taskscheduling.Task;
import net.chiretallyn.bepu.utilities.taskscheduling.TaskStack;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/**
 * Companion implementation of {@code Tree_Refit2.cs} (single-threaded and multithreaded
 * bottom-up refit, with and without depth-first cache optimization).
 */
final class TreeRefit2 {

    private TreeRefit2() {
    }

    private static void mergeChildrenInto(MemorySegment dstMem, long dstChildOff, MemorySegment srcMem, long offA, long offB) {
        float minX = Math.min(srcMem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offA + NodeChild.OFFSET_MIN_X),
                srcMem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offB + NodeChild.OFFSET_MIN_X));
        float minY = Math.min(srcMem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offA + NodeChild.OFFSET_MIN_Y),
                srcMem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offB + NodeChild.OFFSET_MIN_Y));
        float minZ = Math.min(srcMem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offA + NodeChild.OFFSET_MIN_Z),
                srcMem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offB + NodeChild.OFFSET_MIN_Z));
        float maxX = Math.max(srcMem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offA + NodeChild.OFFSET_MAX_X),
                srcMem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offB + NodeChild.OFFSET_MAX_X));
        float maxY = Math.max(srcMem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offA + NodeChild.OFFSET_MAX_Y),
                srcMem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offB + NodeChild.OFFSET_MAX_Y));
        float maxZ = Math.max(srcMem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offA + NodeChild.OFFSET_MAX_Z),
                srcMem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offB + NodeChild.OFFSET_MAX_Z));
        dstMem.set(ValueLayout.JAVA_FLOAT_UNALIGNED, dstChildOff + NodeChild.OFFSET_MIN_X, minX);
        dstMem.set(ValueLayout.JAVA_FLOAT_UNALIGNED, dstChildOff + NodeChild.OFFSET_MIN_Y, minY);
        dstMem.set(ValueLayout.JAVA_FLOAT_UNALIGNED, dstChildOff + NodeChild.OFFSET_MIN_Z, minZ);
        dstMem.set(ValueLayout.JAVA_FLOAT_UNALIGNED, dstChildOff + NodeChild.OFFSET_MAX_X, maxX);
        dstMem.set(ValueLayout.JAVA_FLOAT_UNALIGNED, dstChildOff + NodeChild.OFFSET_MAX_Y, maxY);
        dstMem.set(ValueLayout.JAVA_FLOAT_UNALIGNED, dstChildOff + NodeChild.OFFSET_MAX_Z, maxZ);
    }

    static void refit2Node(MemorySegment nodesMem, int nodeIndex, long parentChildOff) {
        long offA = (long) nodeIndex * Node.BYTE_SIZE + Node.OFFSET_A;
        long offB = (long) nodeIndex * Node.BYTE_SIZE + Node.OFFSET_B;
        int aIdx = nodesMem.get(ValueLayout.JAVA_INT_UNALIGNED, offA + NodeChild.OFFSET_INDEX);
        if (aIdx >= 0) refit2Node(nodesMem, aIdx, offA);
        int bIdx = nodesMem.get(ValueLayout.JAVA_INT_UNALIGNED, offB + NodeChild.OFFSET_INDEX);
        if (bIdx >= 0) refit2Node(nodesMem, bIdx, offB);
        if (parentChildOff >= 0) {
            mergeChildrenInto(nodesMem, parentChildOff, nodesMem, offA, offB);
        }
    }

    static void refit2(Tree tree) {
        if (tree.LeafCount <= 2) return;
        refit2Node(tree.Nodes.Memory, 0, -1L);
        tree.markEmbreeDirty();
    }

    private static void refit2WithTaskSpawning(int nodeIndex, long parentChildOff, RefitContext ctx, int workerIndex, IThreadDispatcher dispatcher) {
        MemorySegment nodesMem = ctx.tree.Nodes.Memory;
        long offA = (long) nodeIndex * Node.BYTE_SIZE + Node.OFFSET_A;
        long offB = (long) nodeIndex * Node.BYTE_SIZE + Node.OFFSET_B;
        int aIdx = nodesMem.get(ValueLayout.JAVA_INT_UNALIGNED, offA + NodeChild.OFFSET_INDEX);
        int bIdx = nodesMem.get(ValueLayout.JAVA_INT_UNALIGNED, offB + NodeChild.OFFSET_INDEX);
        int aLc = nodesMem.get(ValueLayout.JAVA_INT_UNALIGNED, offA + NodeChild.OFFSET_LEAF_COUNT);
        int bLc = nodesMem.get(ValueLayout.JAVA_INT_UNALIGNED, offB + NodeChild.OFFSET_LEAF_COUNT);

        if (aLc >= ctx.leafCountPerTask && bLc >= ctx.leafCountPerTask) {
            Task task = new Task((id, uCtx, wIdx, disp) -> {
                RefitContext c = (RefitContext) uCtx;
                long pOffB = (long) ((int) id) * Node.BYTE_SIZE + Node.OFFSET_B;
                int childBIdx = c.tree.Nodes.Memory.get(ValueLayout.JAVA_INT_UNALIGNED, pOffB + NodeChild.OFFSET_INDEX);
                refit2WithTaskSpawning(childBIdx, pOffB, c, wIdx, disp);
            }, ctx, nodeIndex);
            ContinuationHandle continuation = ctx.taskStack.AllocateContinuationAndPush(new Task[]{task}, workerIndex, dispatcher);
            refit2WithTaskSpawning(aIdx, offA, ctx, workerIndex, dispatcher);
            ctx.taskStack.WaitForCompletion(continuation, workerIndex, dispatcher);
        } else {
            if (aIdx >= 0) {
                if (aLc >= ctx.leafCountPerTask) refit2WithTaskSpawning(aIdx, offA, ctx, workerIndex, dispatcher);
                else refit2Node(nodesMem, aIdx, offA);
            }
            if (bIdx >= 0) {
                if (bLc >= ctx.leafCountPerTask) refit2WithTaskSpawning(bIdx, offB, ctx, workerIndex, dispatcher);
                else refit2Node(nodesMem, bIdx, offB);
            }
        }
        if (parentChildOff >= 0) {
            mergeChildrenInto(nodesMem, parentChildOff, nodesMem, offA, offB);
        }
    }

    static void refit2Threaded(Tree tree, BufferPool pool, IThreadDispatcher dispatcher, TaskStack taskStack, int workerIndex, int targetTaskCount, boolean internallyDispatch) {
        if (tree.LeafCount <= 2) return;
        if (targetTaskCount < 0) targetTaskCount = dispatcher.ThreadCount();
        int leafCountPerTask = Math.max(32, (int) Math.ceil(tree.LeafCount / (float) Math.max(1, targetTaskCount)));
        RefitContext ctx = new RefitContext(tree, taskStack, leafCountPerTask);
        if (internallyDispatch) {
            taskStack.PushUnsafely(new Task((id, uCtx, wIdx, disp) -> {
                RefitContext c = (RefitContext) uCtx;
                refit2WithTaskSpawning(0, -1L, c, wIdx, disp);
                c.taskStack.RequestStop();
            }, ctx, 0L), workerIndex, dispatcher);
            TaskStack.DispatchWorkers(dispatcher, taskStack, Math.min(dispatcher.ThreadCount(), Math.max(1, targetTaskCount)));
        } else {
            refit2WithTaskSpawning(0, -1L, ctx, workerIndex, dispatcher);
        }
        tree.markEmbreeDirty();
    }

    private static void copyNodeChild(MemorySegment srcMem, long srcOff, MemorySegment dstMem, long dstOff) {
        MemorySegment.copy(srcMem, srcOff, dstMem, dstOff, NodeChild.BYTE_SIZE);
    }

    // =========================================================================
    // Refit2WithCacheOptimization
    // =========================================================================

    private static void refit2CacheOptST(int sourceNodeIndex, int parentIndex, int childIndexInParent, int targetNodeIndex, long parentChildOff, CacheOptContext ctx) {
        MemorySegment srcMem = ctx.sourceNodes.Memory;
        MemorySegment dstMem = ctx.tree.Nodes.Memory;

        Metanode.setParentAndIndex(ctx.tree.Metanodes, targetNodeIndex, parentIndex, childIndexInParent);

        long srcOffA = (long) sourceNodeIndex * Node.BYTE_SIZE + Node.OFFSET_A;
        long srcOffB = (long) sourceNodeIndex * Node.BYTE_SIZE + Node.OFFSET_B;
        int srcAIdx = srcMem.get(ValueLayout.JAVA_INT_UNALIGNED, srcOffA + NodeChild.OFFSET_INDEX);
        int srcALc = srcMem.get(ValueLayout.JAVA_INT_UNALIGNED, srcOffA + NodeChild.OFFSET_LEAF_COUNT);
        int srcBIdx = srcMem.get(ValueLayout.JAVA_INT_UNALIGNED, srcOffB + NodeChild.OFFSET_INDEX);
        int srcBLc = srcMem.get(ValueLayout.JAVA_INT_UNALIGNED, srcOffB + NodeChild.OFFSET_LEAF_COUNT);

        int targetIndexA = targetNodeIndex + 1;
        int targetIndexB = targetNodeIndex + srcALc;
        long dstOffA = (long) targetNodeIndex * Node.BYTE_SIZE + Node.OFFSET_A;
        long dstOffB = (long) targetNodeIndex * Node.BYTE_SIZE + Node.OFFSET_B;

        if (srcAIdx >= 0) {
            dstMem.set(ValueLayout.JAVA_INT_UNALIGNED, dstOffA + NodeChild.OFFSET_INDEX, targetIndexA);
            dstMem.set(ValueLayout.JAVA_INT_UNALIGNED, dstOffA + NodeChild.OFFSET_LEAF_COUNT, srcALc);
            refit2CacheOptST(srcAIdx, targetNodeIndex, 0, targetIndexA, dstOffA, ctx);
        } else {
            copyNodeChild(srcMem, srcOffA, dstMem, dstOffA);
            ctx.tree.Leaves.setInt(Tree.Encode(srcAIdx), Leaf.pack(targetNodeIndex, 0));
        }
        if (srcBIdx >= 0) {
            dstMem.set(ValueLayout.JAVA_INT_UNALIGNED, dstOffB + NodeChild.OFFSET_INDEX, targetIndexB);
            dstMem.set(ValueLayout.JAVA_INT_UNALIGNED, dstOffB + NodeChild.OFFSET_LEAF_COUNT, srcBLc);
            refit2CacheOptST(srcBIdx, targetNodeIndex, 1, targetIndexB, dstOffB, ctx);
        } else {
            copyNodeChild(srcMem, srcOffB, dstMem, dstOffB);
            ctx.tree.Leaves.setInt(Tree.Encode(srcBIdx), Leaf.pack(targetNodeIndex, 1));
        }
        if (parentChildOff >= 0) {
            mergeChildrenInto(dstMem, parentChildOff, dstMem, dstOffA, dstOffB);
        }
    }

    static void refit2WithCacheOptimization(Tree tree, Buffer<Node> sourceNodes) {
        if (tree.LeafCount <= 2) return;
        CacheOptContext ctx = new CacheOptContext(sourceNodes, tree, 0, null);
        refit2CacheOptST(0, -1, -1, 0, -1L, ctx);
        tree.markEmbreeDirty();
    }

    private static void refit2CacheOptMT(int sourceNodeIndex, int parentIndex, int childIndexInParent, int targetNodeIndex, long parentChildOff, CacheOptContext ctx, int workerIndex, IThreadDispatcher dispatcher) {
        MemorySegment srcMem = ctx.sourceNodes.Memory;
        MemorySegment dstMem = ctx.tree.Nodes.Memory;
        Metanode.setParentAndIndex(ctx.tree.Metanodes, targetNodeIndex, parentIndex, childIndexInParent);

        long srcOffA = (long) sourceNodeIndex * Node.BYTE_SIZE + Node.OFFSET_A;
        long srcOffB = (long) sourceNodeIndex * Node.BYTE_SIZE + Node.OFFSET_B;
        int srcAIdx = srcMem.get(ValueLayout.JAVA_INT_UNALIGNED, srcOffA + NodeChild.OFFSET_INDEX);
        int srcALc = srcMem.get(ValueLayout.JAVA_INT_UNALIGNED, srcOffA + NodeChild.OFFSET_LEAF_COUNT);
        int srcBIdx = srcMem.get(ValueLayout.JAVA_INT_UNALIGNED, srcOffB + NodeChild.OFFSET_INDEX);
        int srcBLc = srcMem.get(ValueLayout.JAVA_INT_UNALIGNED, srcOffB + NodeChild.OFFSET_LEAF_COUNT);

        int targetIndexA = targetNodeIndex + 1;
        int targetIndexB = targetNodeIndex + srcALc;
        long dstOffA = (long) targetNodeIndex * Node.BYTE_SIZE + Node.OFFSET_A;
        long dstOffB = (long) targetNodeIndex * Node.BYTE_SIZE + Node.OFFSET_B;

        if (srcALc >= ctx.leafCountPerTask && srcBLc >= ctx.leafCountPerTask) {
            dstMem.set(ValueLayout.JAVA_INT_UNALIGNED, dstOffA + NodeChild.OFFSET_INDEX, targetIndexA);
            dstMem.set(ValueLayout.JAVA_INT_UNALIGNED, dstOffA + NodeChild.OFFSET_LEAF_COUNT, srcALc);
            dstMem.set(ValueLayout.JAVA_INT_UNALIGNED, dstOffB + NodeChild.OFFSET_INDEX, targetIndexB);
            dstMem.set(ValueLayout.JAVA_INT_UNALIGNED, dstOffB + NodeChild.OFFSET_LEAF_COUNT, srcBLc);

            long id = (targetNodeIndex & 0xFFFF_FFFFL) | (((long) sourceNodeIndex) << 32);
            Task task = new Task((taskId, uCtx, wIdx, disp) -> {
                CacheOptContext c = (CacheOptContext) uCtx;
                int srcParentIdx = (int) (taskId >>> 32);
                int dstParentIdx = (int) taskId;
                int sBIdx = c.sourceNodes.Memory.get(ValueLayout.JAVA_INT_UNALIGNED, (long) srcParentIdx * Node.BYTE_SIZE + Node.OFFSET_B + NodeChild.OFFSET_INDEX);
                long dOffB = (long) dstParentIdx * Node.BYTE_SIZE + Node.OFFSET_B;
                int dBIdx = c.tree.Nodes.Memory.get(ValueLayout.JAVA_INT_UNALIGNED, dOffB + NodeChild.OFFSET_INDEX);
                refit2CacheOptMT(sBIdx, dstParentIdx, 1, dBIdx, dOffB, c, wIdx, disp);
            }, ctx, id);
            ContinuationHandle continuation = ctx.taskStack.AllocateContinuationAndPush(new Task[]{task}, workerIndex, dispatcher);
            refit2CacheOptMT(srcAIdx, targetNodeIndex, 0, targetIndexA, dstOffA, ctx, workerIndex, dispatcher);
            ctx.taskStack.WaitForCompletion(continuation, workerIndex, dispatcher);
        } else {
            if (srcAIdx >= 0) {
                dstMem.set(ValueLayout.JAVA_INT_UNALIGNED, dstOffA + NodeChild.OFFSET_INDEX, targetIndexA);
                dstMem.set(ValueLayout.JAVA_INT_UNALIGNED, dstOffA + NodeChild.OFFSET_LEAF_COUNT, srcALc);
                if (srcALc >= ctx.leafCountPerTask)
                    refit2CacheOptMT(srcAIdx, targetNodeIndex, 0, targetIndexA, dstOffA, ctx, workerIndex, dispatcher);
                else refit2CacheOptST(srcAIdx, targetNodeIndex, 0, targetIndexA, dstOffA, ctx);
            } else {
                copyNodeChild(srcMem, srcOffA, dstMem, dstOffA);
                ctx.tree.Leaves.setInt(Tree.Encode(srcAIdx), Leaf.pack(targetNodeIndex, 0));
            }
            if (srcBIdx >= 0) {
                dstMem.set(ValueLayout.JAVA_INT_UNALIGNED, dstOffB + NodeChild.OFFSET_INDEX, targetIndexB);
                dstMem.set(ValueLayout.JAVA_INT_UNALIGNED, dstOffB + NodeChild.OFFSET_LEAF_COUNT, srcBLc);
                if (srcBLc >= ctx.leafCountPerTask)
                    refit2CacheOptMT(srcBIdx, targetNodeIndex, 1, targetIndexB, dstOffB, ctx, workerIndex, dispatcher);
                else refit2CacheOptST(srcBIdx, targetNodeIndex, 1, targetIndexB, dstOffB, ctx);
            } else {
                copyNodeChild(srcMem, srcOffB, dstMem, dstOffB);
                ctx.tree.Leaves.setInt(Tree.Encode(srcBIdx), Leaf.pack(targetNodeIndex, 1));
            }
        }
        if (parentChildOff >= 0) {
            mergeChildrenInto(dstMem, parentChildOff, dstMem, dstOffA, dstOffB);
        }
    }

    static void refit2WithCacheOptimizationThreaded(
            Tree tree, BufferPool pool, IThreadDispatcher dispatcher, TaskStack taskStack,
            int workerIndex, int targetTaskCount, boolean internallyDispatch, Buffer<Node> sourceNodes) {
        if (tree.LeafCount <= 2) return;
        if (targetTaskCount < 0) targetTaskCount = dispatcher.ThreadCount();
        int leafCountPerTask = Math.max(32, (int) Math.ceil(tree.LeafCount / (float) Math.max(1, targetTaskCount)));
        CacheOptContext ctx = new CacheOptContext(sourceNodes, tree, leafCountPerTask, taskStack);
        if (internallyDispatch) {
            taskStack.PushUnsafely(new Task((id, uCtx, wIdx, disp) -> {
                CacheOptContext c = (CacheOptContext) uCtx;
                refit2CacheOptMT(0, -1, -1, 0, -1L, c, wIdx, disp);
                c.taskStack.RequestStop();
            }, ctx, 0L), workerIndex, dispatcher);
            TaskStack.DispatchWorkers(dispatcher, taskStack, Math.min(dispatcher.ThreadCount(), Math.max(1, targetTaskCount)));
        } else {
            refit2CacheOptMT(0, -1, -1, 0, -1L, ctx, workerIndex, dispatcher);
        }
        tree.markEmbreeDirty();
    }

    private record RefitContext(Tree tree, TaskStack taskStack, int leafCountPerTask) {
    }

    private record CacheOptContext(Buffer<Node> sourceNodes, Tree tree, int leafCountPerTask, TaskStack taskStack) {
    }
}
