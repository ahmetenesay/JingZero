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

import jdk.incubator.vector.FloatVector;
import jdk.incubator.vector.IntVector;
import jdk.incubator.vector.VectorMask;
import net.chiretallyn.bepu.utilities.BepuSimd;
import net.chiretallyn.bepu.utilities.Vector3;
import net.chiretallyn.bepu.utilities.memory.Buffer;
import net.chiretallyn.bepu.utilities.memory.BufferPool;
import net.chiretallyn.bepu.utilities.memory.UnmanagedCodec;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/**
 * Reusable structure for testing large numbers of rays against trees.
 * <p>
 * Implements Dynamic Ray Stream Traversal (Barringer &amp; Akenine-Möller) accelerated with
 * Java 25 Vector API ({@link FloatVector} / {@link IntVector}).
 * </p>
 */
public final class RayBatcher implements AutoCloseable {

    // Reusable per-batcher SIMD scratch arrays to eliminate allocation during TestNode
    private final float[] oodX = new float[BepuSimd.VECTOR_WIDTH];
    private final float[] oodY = new float[BepuSimd.VECTOR_WIDTH];
    private final float[] oodZ = new float[BepuSimd.VECTOR_WIDTH];
    private final float[] maxT = new float[BepuSimd.VECTOR_WIDTH];
    private final float[] invX = new float[BepuSimd.VECTOR_WIDTH];
    private final float[] invY = new float[BepuSimd.VECTOR_WIDTH];
    private final float[] invZ = new float[BepuSimd.VECTOR_WIDTH];
    private int stackPointerA0, stackPointerB, stackPointerA1;
    private Buffer<Short> rayIndicesA0, rayIndicesB, rayIndicesA1;
    private int stackPointer;
    private Buffer<StackEntry> stack;
    private BufferPool pool;
    private int batchRayCount;
    private Buffer<TreeRay> batchRays;
    private Buffer<RayData> batchOriginalRays;
    private int rayCapacity;
    private int preallocatedTreeDepth;
    private Buffer<Integer> fallbackStack;
    /**
     * Constructs a ray batcher with default capacity (2048 rays, depth 24).
     */
    public RayBatcher(BufferPool pool) {
        this(pool, 2048, 24);
    }

    /**
     * Constructs a ray batcher and initializes its backing resources.
     *
     * @param pool                      Pool to pull resources from.
     * @param rayCapacity               Maximum number of rays to execute in each traversal.
     *                                  This should typically be chosen as the highest value which avoids spilling data out of L2 cache.
     * @param treeDepthForPreallocation Tree depth to preallocate ray stack space for. If a traversal finds nodes deeper than this, a dynamic resize will be triggered.
     */
    public RayBatcher(BufferPool pool, int rayCapacity, int treeDepthForPreallocation) {
        this.pool = pool;
        this.batchRayCount = 0;
        assert rayCapacity <= 65535 : "The number of rays per traversal must be less than 65535.";
        this.batchRays = pool.takeAtLeast(rayCapacity, TreeRay.CODEC);
        this.batchOriginalRays = pool.takeAtLeast(rayCapacity, RayData.CODEC);
        this.fallbackStack = pool.takeAtLeast(Tree.TraversalStackCapacity, UnmanagedCodec.INT);
        this.rayIndicesA0 = Buffer.empty(UnmanagedCodec.SHORT);
        this.rayIndicesB = Buffer.empty(UnmanagedCodec.SHORT);
        this.rayIndicesA1 = Buffer.empty(UnmanagedCodec.SHORT);
        this.stack = Buffer.empty(StackEntry.CODEC);
        resizeRayStacks(rayCapacity, treeDepthForPreallocation);
        this.stackPointer = this.stackPointerA0 = this.stackPointerB = this.stackPointerA1 = 0;
    }

    public int RayCapacity() {
        return rayCapacity;
    }

    public int RayCount() {
        return batchRayCount;
    }

    /**
     * Disposes all the resources backing the ray batcher.
     */
    public void Dispose() {
        if (pool == null) return;
        if (rayIndicesA0.Allocated()) pool.returnBuffer(rayIndicesA0);
        if (rayIndicesB.Allocated()) pool.returnBuffer(rayIndicesB);
        if (rayIndicesA1.Allocated()) pool.returnBuffer(rayIndicesA1);
        if (stack.Allocated()) pool.returnBuffer(stack);
        if (fallbackStack.Allocated()) pool.returnBuffer(fallbackStack);
        if (batchOriginalRays.Allocated()) pool.returnBuffer(batchOriginalRays);
        if (batchRays.Allocated()) pool.returnBuffer(batchRays);
        rayIndicesA0 = Buffer.empty(UnmanagedCodec.SHORT);
        rayIndicesB = Buffer.empty(UnmanagedCodec.SHORT);
        rayIndicesA1 = Buffer.empty(UnmanagedCodec.SHORT);
        stack = Buffer.empty(StackEntry.CODEC);
        fallbackStack = Buffer.empty(UnmanagedCodec.INT);
        batchOriginalRays = Buffer.empty(RayData.CODEC);
        batchRays = Buffer.empty(TreeRay.CODEC);
        pool = null;
        batchRayCount = 0;
        rayCapacity = 0;
    }

    @Override
    public void close() {
        Dispose();
    }

    private void resizeRayStacks(int rayCapacity, int treeDepthForPreallocation) {
        this.rayCapacity = rayCapacity;
        this.preallocatedTreeDepth = treeDepthForPreallocation;
        int preallocatedRayPointerCount = rayCapacity * treeDepthForPreallocation;
        this.rayIndicesA0 = pool.resizeToAtLeast(this.rayIndicesA0, preallocatedRayPointerCount, stackPointerA0);
        this.rayIndicesB = pool.resizeToAtLeast(this.rayIndicesB, preallocatedRayPointerCount, stackPointerB);
        this.rayIndicesA1 = pool.resizeToAtLeast(this.rayIndicesA1, preallocatedRayPointerCount, stackPointerA1);
        int stackTarget = Math.min(preallocatedRayPointerCount, 3 << Math.min(16, treeDepthForPreallocation));
        this.stack = pool.resizeToAtLeast(this.stack, stackTarget, stackPointer);
    }

    private void gatherBundle(int bundleStartIndex, int count, Buffer<Short> rayPointerStack, int rayPointerOffset, boolean isRoot) {
        MemorySegment rayMem = batchRays.Memory;
        for (int innerIndex = 0; innerIndex < count; ++innerIndex) {
            int rayIndex = isRoot
                    ? (bundleStartIndex + innerIndex)
                    : Short.toUnsignedInt(rayPointerStack.Memory.get(ValueLayout.JAVA_SHORT_UNALIGNED, (long) (rayPointerOffset + bundleStartIndex + innerIndex) * 2L));
            long off = (long) rayIndex * TreeRay.BYTE_SIZE;
            oodX[innerIndex] = rayMem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off);
            oodY[innerIndex] = rayMem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 4);
            oodZ[innerIndex] = rayMem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 8);
            maxT[innerIndex] = rayMem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 12);
            invX[innerIndex] = rayMem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 16);
            invY[innerIndex] = rayMem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 20);
            invZ[innerIndex] = rayMem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 24);
        }
    }

    private void testNode(MemorySegment nodesMem, int nodeIndex, int depth, Buffer<Short> rayPointerStack, int rayPointerOffset, int rayCount, boolean isRoot) {
        int a0Start = stackPointerA0;
        int bStart = stackPointerB;
        int a1Start = stackPointerA1;

        long nodeOff = (long) nodeIndex * Node.BYTE_SIZE;
        long offA = nodeOff + Node.OFFSET_A;
        long offB = nodeOff + Node.OFFSET_B;

        FloatVector minAX = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, nodesMem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offA + NodeChild.OFFSET_MIN_X));
        FloatVector minAY = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, nodesMem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offA + NodeChild.OFFSET_MIN_Y));
        FloatVector minAZ = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, nodesMem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offA + NodeChild.OFFSET_MIN_Z));
        FloatVector maxAX = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, nodesMem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offA + NodeChild.OFFSET_MAX_X));
        FloatVector maxAY = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, nodesMem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offA + NodeChild.OFFSET_MAX_Y));
        FloatVector maxAZ = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, nodesMem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offA + NodeChild.OFFSET_MAX_Z));
        int childAIndex = nodesMem.get(ValueLayout.JAVA_INT_UNALIGNED, offA + NodeChild.OFFSET_INDEX);

        FloatVector minBX = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, nodesMem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offB + NodeChild.OFFSET_MIN_X));
        FloatVector minBY = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, nodesMem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offB + NodeChild.OFFSET_MIN_Y));
        FloatVector minBZ = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, nodesMem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offB + NodeChild.OFFSET_MIN_Z));
        FloatVector maxBX = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, nodesMem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offB + NodeChild.OFFSET_MAX_X));
        FloatVector maxBY = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, nodesMem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offB + NodeChild.OFFSET_MAX_Y));
        FloatVector maxBZ = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, nodesMem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offB + NodeChild.OFFSET_MAX_Z));
        int childBIndex = nodesMem.get(ValueLayout.JAVA_INT_UNALIGNED, offB + NodeChild.OFFSET_INDEX);

        FloatVector zero = BepuSimd.FLOAT_ZERO;
        int w = BepuSimd.VECTOR_WIDTH;

        for (int bundleStartIndex = 0; bundleStartIndex < rayCount; bundleStartIndex += w) {
            int count = Math.min(w, rayCount - bundleStartIndex);
            gatherBundle(bundleStartIndex, count, rayPointerStack, rayPointerOffset, isRoot);

            FloatVector vOodX = FloatVector.fromArray(BepuSimd.FLOAT_SPECIES, oodX, 0);
            FloatVector vOodY = FloatVector.fromArray(BepuSimd.FLOAT_SPECIES, oodY, 0);
            FloatVector vOodZ = FloatVector.fromArray(BepuSimd.FLOAT_SPECIES, oodZ, 0);
            FloatVector vMaxT = FloatVector.fromArray(BepuSimd.FLOAT_SPECIES, maxT, 0);
            FloatVector vInvX = FloatVector.fromArray(BepuSimd.FLOAT_SPECIES, invX, 0);
            FloatVector vInvY = FloatVector.fromArray(BepuSimd.FLOAT_SPECIES, invY, 0);
            FloatVector vInvZ = FloatVector.fromArray(BepuSimd.FLOAT_SPECIES, invZ, 0);

            // Intersect A
            FloatVector tX0 = minAX.mul(vInvX).sub(vOodX);
            FloatVector tX1 = maxAX.mul(vInvX).sub(vOodX);
            FloatVector tY0 = minAY.mul(vInvY).sub(vOodY);
            FloatVector tY1 = maxAY.mul(vInvY).sub(vOodY);
            FloatVector tZ0 = minAZ.mul(vInvZ).sub(vOodZ);
            FloatVector tZ1 = maxAZ.mul(vInvZ).sub(vOodZ);
            FloatVector tMinA = zero.max(tX0.min(tX1)).max(tY0.min(tY1).max(tZ0.min(tZ1)));
            FloatVector tMaxA = vMaxT.min(tX0.max(tX1)).min(tY0.max(tY1).min(tZ0.max(tZ1)));
            VectorMask<Float> aMask = tMinA.compare(jdk.incubator.vector.VectorOperators.LE, tMaxA);

            // Intersect B
            tX0 = minBX.mul(vInvX).sub(vOodX);
            tX1 = maxBX.mul(vInvX).sub(vOodX);
            tY0 = minBY.mul(vInvY).sub(vOodY);
            tY1 = maxBY.mul(vInvY).sub(vOodY);
            tZ0 = minBZ.mul(vInvZ).sub(vOodZ);
            tZ1 = maxBZ.mul(vInvZ).sub(vOodZ);
            FloatVector tMinB = zero.max(tX0.min(tX1)).max(tY0.min(tY1).max(tZ0.min(tZ1)));
            FloatVector tMaxB = vMaxT.min(tX0.max(tX1)).min(tY0.max(tY1).min(tZ0.max(tZ1)));
            VectorMask<Float> bMask = tMinB.compare(jdk.incubator.vector.VectorOperators.LE, tMaxB);

            VectorMask<Float> aFirstMask = tMinA.compare(jdk.incubator.vector.VectorOperators.LE, tMinB);

            for (int innerIndex = 0; innerIndex < count; ++innerIndex) {
                short rayPointerIndex = isRoot
                        ? (short) (bundleStartIndex + innerIndex)
                        : rayPointerStack.Memory.get(ValueLayout.JAVA_SHORT_UNALIGNED, (long) (rayPointerOffset + bundleStartIndex + innerIndex) * 2L);
                boolean bHit = bMask.laneIsSet(innerIndex);
                if (aMask.laneIsSet(innerIndex)) {
                    if (bHit) {
                        if (aFirstMask.laneIsSet(innerIndex)) {
                            rayIndicesA0.Memory.set(ValueLayout.JAVA_SHORT_UNALIGNED, (long) (stackPointerA0++) * 2L, rayPointerIndex);
                            rayIndicesB.Memory.set(ValueLayout.JAVA_SHORT_UNALIGNED, (long) (stackPointerB++) * 2L, rayPointerIndex);
                        } else {
                            rayIndicesB.Memory.set(ValueLayout.JAVA_SHORT_UNALIGNED, (long) (stackPointerB++) * 2L, rayPointerIndex);
                            rayIndicesA1.Memory.set(ValueLayout.JAVA_SHORT_UNALIGNED, (long) (stackPointerA1++) * 2L, rayPointerIndex);
                        }
                    } else {
                        rayIndicesA0.Memory.set(ValueLayout.JAVA_SHORT_UNALIGNED, (long) (stackPointerA0++) * 2L, rayPointerIndex);
                    }
                } else if (bHit) {
                    rayIndicesB.Memory.set(ValueLayout.JAVA_SHORT_UNALIGNED, (long) (stackPointerB++) * 2L, rayPointerIndex);
                }
            }
        }

        int newDepth = depth + 1;
        if (newDepth > preallocatedTreeDepth) {
            resizeRayStacks(rayCapacity, Math.max(preallocatedTreeDepth * 2, 1));
        }

        int a1Count = stackPointerA1 - a1Start;
        if (a1Count > 0) {
            pushStackEntry(childAIndex, a1Count, (byte) 2, newDepth);
        }
        int bCount = stackPointerB - bStart;
        if (bCount > 0) {
            pushStackEntry(childBIndex, bCount, (byte) 1, newDepth);
        }
        int a0Count = stackPointerA0 - a0Start;
        if (a0Count > 0) {
            pushStackEntry(childAIndex, a0Count, (byte) 0, newDepth);
        }
    }

    private void pushStackEntry(int nodeIndex, int rayCount, byte rayStack, int depth) {
        if (stackPointer >= stack.Length()) {
            stack = pool.resizeToAtLeast(stack, Math.max(16, stack.Length() * 2), stackPointer);
        }
        long off = (long) (stackPointer++) * StackEntry.BYTE_SIZE;
        stack.Memory.set(ValueLayout.JAVA_INT_UNALIGNED, off, nodeIndex);
        stack.Memory.set(ValueLayout.JAVA_SHORT_UNALIGNED, off + 4, (short) rayCount);
        stack.Memory.set(ValueLayout.JAVA_BYTE, off + 6, rayStack);
        stack.Memory.set(ValueLayout.JAVA_BYTE, off + 7, (byte) depth);
    }

    /**
     * Tests any batched rays against the given tree.
     *
     * @param tree          Tree to test the accumulated rays against.
     * @param leafTester    Tester invoked for leaves intersected by rays.
     * @param <TLeafTester> Type of leaf tester.
     */
    public <TLeafTester extends IBatchedRayLeafTester> void TestRays(Tree tree, TLeafTester leafTester) {
        assert stackPointerA0 == 0 && stackPointerB == 0 && stackPointerA1 == 0 && stackPointer == 0
                : "At the beginning of the traversal, there should exist no entries on the traversal stack.";

        if (tree.LeafCount == 0 || batchRayCount == 0) {
            return;
        }

        MemorySegment nodesMem = tree.Nodes.Memory;
        if (tree.LeafCount >= 2) {
            testNode(nodesMem, 0, 0, null, 0, batchRayCount, true);
        } else {
            assert tree.LeafCount == 1;
            int a0Start = stackPointerA0;
            long offA = Node.OFFSET_A;
            FloatVector minAX = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, nodesMem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offA + NodeChild.OFFSET_MIN_X));
            FloatVector minAY = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, nodesMem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offA + NodeChild.OFFSET_MIN_Y));
            FloatVector minAZ = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, nodesMem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offA + NodeChild.OFFSET_MIN_Z));
            FloatVector maxAX = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, nodesMem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offA + NodeChild.OFFSET_MAX_X));
            FloatVector maxAY = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, nodesMem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offA + NodeChild.OFFSET_MAX_Y));
            FloatVector maxAZ = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, nodesMem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offA + NodeChild.OFFSET_MAX_Z));
            int childAIndex = nodesMem.get(ValueLayout.JAVA_INT_UNALIGNED, offA + NodeChild.OFFSET_INDEX);

            int w = BepuSimd.VECTOR_WIDTH;
            FloatVector zero = BepuSimd.FLOAT_ZERO;
            for (int bundleStartIndex = 0; bundleStartIndex < batchRayCount; bundleStartIndex += w) {
                int count = Math.min(w, batchRayCount - bundleStartIndex);
                gatherBundle(bundleStartIndex, count, null, 0, true);
                FloatVector vOodX = FloatVector.fromArray(BepuSimd.FLOAT_SPECIES, oodX, 0);
                FloatVector vOodY = FloatVector.fromArray(BepuSimd.FLOAT_SPECIES, oodY, 0);
                FloatVector vOodZ = FloatVector.fromArray(BepuSimd.FLOAT_SPECIES, oodZ, 0);
                FloatVector vMaxT = FloatVector.fromArray(BepuSimd.FLOAT_SPECIES, maxT, 0);
                FloatVector vInvX = FloatVector.fromArray(BepuSimd.FLOAT_SPECIES, invX, 0);
                FloatVector vInvY = FloatVector.fromArray(BepuSimd.FLOAT_SPECIES, invY, 0);
                FloatVector vInvZ = FloatVector.fromArray(BepuSimd.FLOAT_SPECIES, invZ, 0);

                FloatVector tX0 = minAX.mul(vInvX).sub(vOodX);
                FloatVector tX1 = maxAX.mul(vInvX).sub(vOodX);
                FloatVector tY0 = minAY.mul(vInvY).sub(vOodY);
                FloatVector tY1 = maxAY.mul(vInvY).sub(vOodY);
                FloatVector tZ0 = minAZ.mul(vInvZ).sub(vOodZ);
                FloatVector tZ1 = maxAZ.mul(vInvZ).sub(vOodZ);
                FloatVector tMinA = zero.max(tX0.min(tX1)).max(tY0.min(tY1).max(tZ0.min(tZ1)));
                FloatVector tMaxA = vMaxT.min(tX0.max(tX1)).min(tY0.max(tY1).min(tZ0.max(tZ1)));
                VectorMask<Float> aMask = tMinA.compare(jdk.incubator.vector.VectorOperators.LE, tMaxA);
                for (int innerIndex = 0; innerIndex < count; ++innerIndex) {
                    if (aMask.laneIsSet(innerIndex)) {
                        rayIndicesA0.Memory.set(ValueLayout.JAVA_SHORT_UNALIGNED, (long) (stackPointerA0++) * 2L, (short) (bundleStartIndex + innerIndex));
                    }
                }
            }
            int a0Count = stackPointerA0 - a0Start;
            if (a0Count > 0) {
                pushStackEntry(childAIndex, a0Count, (byte) 0, 1);
            }
        }

        while (stackPointer > 0) {
            --stackPointer;
            long off = (long) stackPointer * StackEntry.BYTE_SIZE;
            int entryNodeIndex = stack.Memory.get(ValueLayout.JAVA_INT_UNALIGNED, off);
            int entryRayCount = Short.toUnsignedInt(stack.Memory.get(ValueLayout.JAVA_SHORT_UNALIGNED, off + 4));
            byte entryRayStack = stack.Memory.get(ValueLayout.JAVA_BYTE, off + 6);
            int entryDepth = stack.Memory.get(ValueLayout.JAVA_BYTE, off + 7) & 0xFF;

            Buffer<Short> activeStack;
            int activeStart;
            if (entryRayStack == 0) {
                stackPointerA0 -= entryRayCount;
                activeStack = rayIndicesA0;
                activeStart = stackPointerA0;
            } else if (entryRayStack == 1) {
                stackPointerB -= entryRayCount;
                activeStack = rayIndicesB;
                activeStart = stackPointerB;
            } else {
                stackPointerA1 -= entryRayCount;
                activeStack = rayIndicesA1;
                activeStart = stackPointerA1;
            }

            if (entryRayCount >= 3) {
                if (entryNodeIndex >= 0) {
                    testNode(nodesMem, entryNodeIndex, entryDepth, activeStack, activeStart, entryRayCount, false);
                } else {
                    RaySource rayStackSource = new RaySource(batchRays, batchOriginalRays, activeStack, activeStart, entryRayCount);
                    leafTester.RayTest(Tree.Encode(entryNodeIndex), rayStackSource, pool);
                }
            } else {
                for (int i = 0; i < entryRayCount; ++i) {
                    int rayIndex = Short.toUnsignedInt(activeStack.Memory.get(ValueLayout.JAVA_SHORT_UNALIGNED, (long) (activeStart + i) * 2L));
                    TreeRay tr = batchRays.get(rayIndex);
                    RayData rd = batchOriginalRays.get(rayIndex);
                    TreeQueries.rayCastNode(tree, entryNodeIndex, tr, rd, fallbackStack, pool, leafTester, -1);
                    batchRays.Memory.set(ValueLayout.JAVA_FLOAT_UNALIGNED, (long) rayIndex * TreeRay.BYTE_SIZE + TreeRay.OFFSET_MAXIMUM_T, tr.MaximumT);
                }
            }
        }

        assert stackPointerA0 == 0 && stackPointerB == 0 && stackPointerA1 == 0 && stackPointer == 0
                : "By the end of the traversal, there should exist no entries on the traversal stack.";
    }

    /**
     * Adds a ray to the batcher. Returns true if the batcher has reached maximum ray capacity and needs to be reset in order to continue adding rays.
     *
     * @param origin    Origin of the ray to test against the tree.
     * @param direction Direction of the ray to test against the tree.
     * @param maximumT  Maximum distance that the ray will travel in units of the ray's length.
     * @param id        Identifier value for the ray. Leaf tests will have access to the id.
     * @return True if the batcher is full and requires a call to {@link #ResetRays()} before adding any more rays, false otherwise.
     */
    public boolean Add(Vector3 origin, Vector3 direction, float maximumT, int id) {
        assert batchRayCount >= 0 && batchRayCount < rayCapacity
                : "The accumulated rays must not exceed the maximum count per traversal; make sure ResetRays was called following a call to Add that returned true.";
        int rayIndex = batchRayCount++;
        RayData rd = new RayData();
        TreeRay tr = new TreeRay();
        TreeRay.CreateFrom(origin, direction, maximumT, id, rd, tr);
        batchOriginalRays.set(rayIndex, rd);
        batchRays.set(rayIndex, tr);
        return batchRayCount == rayCapacity;
    }

    /**
     * Adds a ray with default id 0.
     */
    public boolean Add(Vector3 origin, Vector3 direction, float maximumT) {
        return Add(origin, direction, maximumT, 0);
    }

    /**
     * Resets the accumulated ray count to zero.
     */
    public void ResetRays() {
        batchRayCount = 0;
    }

    private static final class StackEntry {
        static final int BYTE_SIZE = 8;
        static final UnmanagedCodec<StackEntry> CODEC = new UnmanagedCodec<>() {
            @Override
            public int byteSize() {
                return BYTE_SIZE;
            }

            @Override
            public StackEntry read(MemorySegment segment, long byteOffset) {
                StackEntry e = new StackEntry();
                e.NodeIndex = segment.get(ValueLayout.JAVA_INT_UNALIGNED, byteOffset);
                e.RayCount = Short.toUnsignedInt(segment.get(ValueLayout.JAVA_SHORT_UNALIGNED, byteOffset + 4));
                e.RayStack = segment.get(ValueLayout.JAVA_BYTE, byteOffset + 6);
                e.Depth = segment.get(ValueLayout.JAVA_BYTE, byteOffset + 7) & 0xFF;
                return e;
            }

            @Override
            public void write(MemorySegment segment, long byteOffset, StackEntry value) {
                segment.set(ValueLayout.JAVA_INT_UNALIGNED, byteOffset, value.NodeIndex);
                segment.set(ValueLayout.JAVA_SHORT_UNALIGNED, byteOffset + 4, (short) value.RayCount);
                segment.set(ValueLayout.JAVA_BYTE, byteOffset + 6, value.RayStack);
                segment.set(ValueLayout.JAVA_BYTE, byteOffset + 7, (byte) value.Depth);
            }
        };

        int NodeIndex;
        int RayCount;
        byte RayStack;
        int Depth;
    }
}
