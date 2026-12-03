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
import net.chiretallyn.bepu.utilities.taskscheduling.TaskStack;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/**
 * 2-wide Bounding Volume Hierarchy (BVH) tree used for broadphase collision detection,
 * compound shapes, and triangle meshes.
 * <p>
 * Combines all BEPUphysics v2 {@code Tree} partials ({@code Tree.cs}, {@code Tree_Add.cs},
 * {@code Tree_Remove.cs}, {@code Tree_Refit.cs}, {@code Tree_Refit2.cs}, {@code Tree_Diagnostics.cs},
 * {@code Tree_CacheOptimizer.cs}, {@code Tree_BinnedBuilder.cs}, {@code Tree_SweepBuilder.cs},
 * {@code Tree_BinnedRefine.cs}, {@code Tree_Refine2.cs}, {@code Tree_RefineCommon.cs},
 * {@code Tree_RefinementScheduling.cs}, {@code Tree_MultithreadedRefitRefine.cs},
 * {@code Tree_RayCast.cs}, {@code Tree_Sweep.cs}, {@code Tree_VolumeQuery.cs},
 * {@code Tree_SelfQueries.cs}, {@code Tree_SelfQueriesMT.cs},
 * {@code Tree_IntertreeQueries.cs}, {@code Tree_IntertreeQueriesMT.cs}) with
 * default native Intel Embree 4 spatial query acceleration ({@link BepuEmbreeAccelerator}).
 * </p>
 */
public final class Tree {

    static final int TraversalStackCapacity = 256;

    /**
     * Buffer of nodes in the tree.
     */
    public Buffer<Node> Nodes;
    /**
     * Buffer of metanodes in the tree. Metanodes contain metadata that aren't read during most query operations but are useful for bookkeeping.
     */
    public Buffer<Metanode> Metanodes;
    /**
     * Buffer of leaves in the tree.
     */
    public Buffer<Leaf> Leaves;
    /**
     * Number of nodes in the tree.
     */
    public int NodeCount;
    /**
     * Number of leaves in the tree.
     */
    public int LeafCount;

    /**
     * Default Intel Embree 4 BVH accelerator synchronized lazily from leaf bounds.
     */
    private volatile BepuEmbreeAccelerator embreeAccelerator;
    private float[] embreeBoundsScratch;

    /**
     * Constructs an uninitialized empty tree handle.
     */
    public Tree() {
        this.Nodes = Buffer.empty(Node.CODEC);
        this.Metanodes = Buffer.empty(Metanode.CODEC);
        this.Leaves = Buffer.empty(Leaf.CODEC);
        this.NodeCount = 0;
        this.LeafCount = 0;
    }

    /**
     * Constructs an empty tree with default initial leaf capacity of 4096.
     *
     * @param pool Buffer pool to use to allocate resources in the tree.
     */
    public Tree(BufferPool pool) {
        this(pool, 4096);
    }

    /**
     * Constructs an empty tree.
     *
     * @param pool                Buffer pool to use to allocate resources in the tree.
     * @param initialLeafCapacity Initial number of leaves to allocate room for.
     */
    public Tree(BufferPool pool, int initialLeafCapacity) {
        this();
        if (initialLeafCapacity <= 0) {
            throw new IllegalArgumentException("Initial leaf capacity must be positive.");
        }
        Resize(pool, initialLeafCapacity);
    }

    /**
     * Loads a tree from a byte array created by {@link #Serialize(byte[])}.
     *
     * @param data Data to load into the tree.
     * @param pool Pool to use to create the tree.
     */
    public Tree(byte[] data, BufferPool pool) {
        this();
        if (data.length <= 4) {
            throw new IllegalArgumentException("Data is only " + data.length + " bytes long; that's too small for even a header.");
        }
        MemorySegment src = MemorySegment.ofArray(data);
        LeafCount = src.get(ValueLayout.JAVA_INT_UNALIGNED, 0);
        NodeCount = Math.max(1, LeafCount - 1);
        int leafByteCount = LeafCount * Leaf.BYTE_SIZE;
        int nodeByteCount = NodeCount * Node.BYTE_SIZE;
        int metanodeByteCount = NodeCount * Metanode.BYTE_SIZE;
        int leavesStartIndex = 4;
        int nodesStartIndex = leavesStartIndex + leafByteCount;
        int metanodesStartIndex = nodesStartIndex + nodeByteCount;
        if (data.length < metanodesStartIndex + metanodeByteCount) {
            throw new IllegalArgumentException("Header suggested there were " + LeafCount + " leaves, but there's not enough room in the data for that.");
        }
        Leaves = pool.take(Math.max(1, LeafCount), Leaf.CODEC);
        Nodes = pool.take(Math.max(1, NodeCount), Node.CODEC);
        Metanodes = pool.take(Math.max(1, NodeCount), Metanode.CODEC);
        if (leafByteCount > 0) MemorySegment.copy(src, leavesStartIndex, Leaves.Memory, 0, leafByteCount);
        if (nodeByteCount > 0) MemorySegment.copy(src, nodesStartIndex, Nodes.Memory, 0, nodeByteCount);
        if (metanodeByteCount > 0) MemorySegment.copy(src, metanodesStartIndex, Metanodes.Memory, 0, metanodeByteCount);
        markEmbreeDirty();
    }

    // =========================================================================
    // Embree 4 Accelerator Synchronization
    // =========================================================================

    /**
     * Encodes/decodes a leaf index as a negative node child index ({@code -1 - index}).
     */
    public static int Encode(int index) {
        return -1 - index;
    }

    /**
     * Tests if two tree references point to the same data.
     */
    public static boolean Equals(Tree a, Tree b) {
        return a == b || (a != null && b != null && a.Nodes.Memory.equals(b.Nodes.Memory) && a.NodeCount == b.NodeCount);
    }

    // =========================================================================
    // Core Tree Operations (Tree.cs)
    // =========================================================================

    private static void writeChildBounds(MemorySegment mem, long off, float minX, float minY, float minZ,
                                         float maxX, float maxY, float maxZ, int index, int leafCount) {
        mem.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + NodeChild.OFFSET_MIN_X, minX);
        mem.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + NodeChild.OFFSET_MIN_Y, minY);
        mem.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + NodeChild.OFFSET_MIN_Z, minZ);
        mem.set(ValueLayout.JAVA_INT_UNALIGNED, off + NodeChild.OFFSET_INDEX, index);
        mem.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + NodeChild.OFFSET_MAX_X, maxX);
        mem.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + NodeChild.OFFSET_MAX_Y, maxY);
        mem.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + NodeChild.OFFSET_MAX_Z, maxZ);
        mem.set(ValueLayout.JAVA_INT_UNALIGNED, off + NodeChild.OFFSET_LEAF_COUNT, leafCount);
    }

    /**
     * Static binned builder entry point.
     */
    public static void BinnedBuild(Buffer<NodeChild> subtrees, Buffer<Node> nodes, Buffer<Metanode> metanodes, Buffer<Leaf> leaves,
                                   BufferPool pool, IThreadDispatcher dispatcher, TaskStack taskStack,
                                   int workerIndex, int workerCount, int targetTaskCount,
                                   int maximumSubtreeStackAllocationCount, int minimumBinCount, int maximumBinCount,
                                   float leafToBinMultiplier, int microsweepThreshold, boolean deterministic) {
        TreeBinnedBuilder.binnedBuild(subtrees, nodes, metanodes, leaves, pool, dispatcher, taskStack,
                workerIndex, workerCount, targetTaskCount, maximumSubtreeStackAllocationCount,
                minimumBinCount, maximumBinCount, leafToBinMultiplier, microsweepThreshold, deterministic);
    }

    /**
     * Tests whether a ray intersects an AABB, returning entry parameter {@code outT[0]}.
     */
    public static boolean Intersects(Vector3 min, Vector3 max, TreeRay ray, float[] outT) {
        return TreeQueries.intersects(min, max, ray, outT);
    }

    /**
     * Converts a bounding box into a centroid origin and half-extent expansion.
     */
    public static void ConvertBoxToCentroidWithExtent(Vector3 min, Vector3 max, Vector3 outOrigin, Vector3 outExpansion) {
        TreeQueries.convertBoxToCentroidWithExtent(min, max, outOrigin, outExpansion);
    }

    public static float ComputeBoundsMetric(BoundingBox bounds) {
        return ComputeBoundsMetric(bounds.Min, bounds.Max);
    }

    public static float ComputeBoundsMetric(Vector3 min, Vector3 max) {
        float dx = max.X - min.X;
        float dy = max.Y - min.Y;
        float dz = max.Z - min.Z;
        return dx * dy + dy * dz + dx * dz;
    }

    static float computeBoundsMetric(MemorySegment mem, long childOff) {
        float dx = mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, childOff + NodeChild.OFFSET_MAX_X)
                - mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, childOff + NodeChild.OFFSET_MIN_X);
        float dy = mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, childOff + NodeChild.OFFSET_MAX_Y)
                - mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, childOff + NodeChild.OFFSET_MIN_Y);
        float dz = mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, childOff + NodeChild.OFFSET_MAX_Z)
                - mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, childOff + NodeChild.OFFSET_MIN_Z);
        return dx * dy + dy * dz + dx * dz;
    }

    /**
     * Marks the internal Intel Embree 4 BVH dirty so it will be rebuilt before the next spatial query.
     * Call this after mutating {@link #Nodes} directly (e.g. {@code Mesh.Recenter}).
     */
    public void markEmbreeDirty() {
        BepuEmbreeAccelerator acc = embreeAccelerator;
        if (acc != null) {
            acc.markDirty();
        }
    }

    /**
     * Ensures the internal Intel Embree 4 {@link BepuEmbreeAccelerator} is synchronized with current leaf AABBs.
     * Thread-safe for concurrent queries via double-checked locking.
     */
    public BepuEmbreeAccelerator ensureEmbreeSynced() {
        if (!BepuEmbreeAccelerator.isAvailable() || LeafCount <= 0) {
            return null;
        }
        BepuEmbreeAccelerator acc = embreeAccelerator;
        if (acc != null && !acc.isDirty()) {
            return acc;
        }
        synchronized (this) {
            if (LeafCount <= 0) {
                return null;
            }
            if (embreeAccelerator == null) {
                embreeAccelerator = new BepuEmbreeAccelerator(LeafCount);
            }
            if (embreeAccelerator.isDirty()) {
                int needed = LeafCount * 6;
                if (embreeBoundsScratch == null || embreeBoundsScratch.length < needed) {
                    embreeBoundsScratch = new float[needed];
                }
                MemorySegment nodesMem = Nodes.Memory;
                for (int i = 0; i < LeafCount; ++i) {
                    int packed = Leaves.getInt(i);
                    long off = Node.childByteOffset(Leaf.unpackNodeIndex(packed), Leaf.unpackChildIndex(packed));
                    int dst = i * 6;
                    embreeBoundsScratch[dst] = nodesMem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + NodeChild.OFFSET_MIN_X);
                    embreeBoundsScratch[dst + 1] = nodesMem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + NodeChild.OFFSET_MIN_Y);
                    embreeBoundsScratch[dst + 2] = nodesMem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + NodeChild.OFFSET_MIN_Z);
                    embreeBoundsScratch[dst + 3] = nodesMem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + NodeChild.OFFSET_MAX_X);
                    embreeBoundsScratch[dst + 4] = nodesMem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + NodeChild.OFFSET_MAX_Y);
                    embreeBoundsScratch[dst + 5] = nodesMem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + NodeChild.OFFSET_MAX_Z);
                }
                embreeAccelerator.rebuildBounds(embreeBoundsScratch, LeafCount);
            }
            return embreeAccelerator;
        }
    }

    int allocateNode() {
        assert Nodes.Length() > NodeCount && Metanodes.Length() > NodeCount;
        return NodeCount++;
    }

    int addLeaf(int nodeIndex, int childIndex) {
        assert LeafCount < Leaves.Length();
        Leaves.setInt(LeafCount, Leaf.pack(nodeIndex, childIndex));
        return LeafCount++;
    }

    /**
     * Gets the bounding box of a leaf in the tree.
     *
     * @param leafIndex Index of the leaf in the tree.
     * @param outMin    Output minimum bounds vector.
     * @param outMax    Output maximum bounds vector.
     */
    public void GetBounds(int leafIndex, Vector3 outMin, Vector3 outMax) {
        int packed = Leaves.getInt(leafIndex);
        long off = Node.childByteOffset(Leaf.unpackNodeIndex(packed), Leaf.unpackChildIndex(packed));
        outMin.X = Nodes.Memory.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + NodeChild.OFFSET_MIN_X);
        outMin.Y = Nodes.Memory.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + NodeChild.OFFSET_MIN_Y);
        outMin.Z = Nodes.Memory.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + NodeChild.OFFSET_MIN_Z);
        outMax.X = Nodes.Memory.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + NodeChild.OFFSET_MAX_X);
        outMax.Y = Nodes.Memory.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + NodeChild.OFFSET_MAX_Y);
        outMax.Z = Nodes.Memory.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + NodeChild.OFFSET_MAX_Z);
    }

    /**
     * Writes updated bounds directly into a leaf slot without refitting parents (used by broadphase batch updates before {@link #Refit()}).
     */
    public void SetLeafBounds(int leafIndex, Vector3 min, Vector3 max) {
        int packed = Leaves.getInt(leafIndex);
        long off = Node.childByteOffset(Leaf.unpackNodeIndex(packed), Leaf.unpackChildIndex(packed));
        Nodes.Memory.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + NodeChild.OFFSET_MIN_X, min.X);
        Nodes.Memory.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + NodeChild.OFFSET_MIN_Y, min.Y);
        Nodes.Memory.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + NodeChild.OFFSET_MIN_Z, min.Z);
        Nodes.Memory.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + NodeChild.OFFSET_MAX_X, max.X);
        Nodes.Memory.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + NodeChild.OFFSET_MAX_Y, max.Y);
        Nodes.Memory.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + NodeChild.OFFSET_MAX_Z, max.Z);
        markEmbreeDirty();
    }

    /**
     * Applies updated bounds to the given leaf index in the tree, refitting the tree to match.
     *
     * @param leafIndex Index of the leaf in the tree to update.
     * @param min       New minimum bounds for the leaf.
     * @param max       New maximum bounds for the leaf.
     */
    public void UpdateBounds(int leafIndex, Vector3 min, Vector3 max) {
        SetLeafBounds(leafIndex, min, max);
        RefitForNodeBoundsChange(Leaf.unpackNodeIndex(Leaves.getInt(leafIndex)));
    }

    /**
     * Gets the node child representing the given leaf.
     */
    public NodeChild GetNodeChildForLeaf(Leaf leaf) {
        NodeChild c = new NodeChild();
        NodeChild.readInto(Nodes.Memory, Node.childByteOffset(leaf.NodeIndex(), leaf.ChildIndex()), c);
        return c;
    }

    // =========================================================================
    // Add (Tree_Add.cs)
    // =========================================================================

    /**
     * Gets the node child representing the leaf at {@code leafIndex}.
     */
    public NodeChild GetNodeChildForLeaf(int leafIndex) {
        return GetNodeChildForLeaf(Leaves.get(leafIndex));
    }

    /**
     * Gets the number of bytes required to store the tree.
     *
     * @return Number of bytes required to store the tree.
     */
    public int GetSerializedByteCount() {
        return 4 + Leaf.BYTE_SIZE * LeafCount + (Node.BYTE_SIZE + Metanode.BYTE_SIZE) * NodeCount;
    }

    /**
     * Writes a tree into a byte buffer.
     *
     * @param bytes Buffer to hold the tree's data.
     */
    public void Serialize(byte[] bytes) {
        int required = GetSerializedByteCount();
        if (bytes.length < required) {
            throw new IllegalArgumentException("Target span size " + bytes.length + " is less than the required size of " + required + ".");
        }
        MemorySegment dst = MemorySegment.ofArray(bytes);
        dst.set(ValueLayout.JAVA_INT_UNALIGNED, 0, LeafCount);
        int leafByteCount = LeafCount * Leaf.BYTE_SIZE;
        int nodeByteCount = NodeCount * Node.BYTE_SIZE;
        int metanodeByteCount = NodeCount * Metanode.BYTE_SIZE;
        int leavesStart = 4;
        int nodesStart = leavesStart + leafByteCount;
        int metanodesStart = nodesStart + nodeByteCount;
        if (leafByteCount > 0) MemorySegment.copy(Leaves.Memory, 0, dst, leavesStart, leafByteCount);
        if (nodeByteCount > 0) MemorySegment.copy(Nodes.Memory, 0, dst, nodesStart, nodeByteCount);
        if (metanodeByteCount > 0) MemorySegment.copy(Metanodes.Memory, 0, dst, metanodesStart, metanodeByteCount);
    }

    private void initializeRoot() {
        NodeCount = 1;
        Metanode.setAll(Metanodes, 0, -1, -1, 0);
    }

    /**
     * Resizes the buffers backing the tree's nodes and leaves. Will not shrink the buffers below the size needed by the currently resident nodes and leaves.
     *
     * @param pool                Pool from which to take and return resources.
     * @param targetLeafSlotCount The desired number of available leaf slots.
     */
    public void Resize(BufferPool pool, int targetLeafSlotCount) {
        int leafCap = BufferPool.GetCapacityForCount(Math.max(LeafCount, targetLeafSlotCount), Leaf.BYTE_SIZE);
        int nodeCap = BufferPool.GetCapacityForCount(Math.max(NodeCount, Math.max(1, leafCap - 1)), Node.BYTE_SIZE);
        int metaCap = BufferPool.GetCapacityForCount(Math.max(NodeCount, Math.max(1, leafCap - 1)), Metanode.BYTE_SIZE);
        boolean wasAllocated = Leaves.Allocated();
        if (leafCap != Leaves.Length()) {
            Leaves = pool.resizeToAtLeast(Leaves, leafCap, LeafCount);
        }
        if (nodeCap != Nodes.Length()) {
            Nodes = pool.resizeToAtLeast(Nodes, nodeCap, NodeCount);
        }
        if (metaCap != Metanodes.Length()) {
            Metanodes = pool.resizeToAtLeast(Metanodes, metaCap, NodeCount);
            if (Metanodes.Length() > NodeCount) {
                Metanodes.Clear(NodeCount, Metanodes.Length() - NodeCount);
            }
        }
        if (!wasAllocated) {
            initializeRoot();
        }
    }

    /**
     * Resets the tree to a fresh post-construction state, clearing out leaves and nodes but leaving the backing resources intact.
     */
    public void Clear() {
        LeafCount = 0;
        initializeRoot();
        markEmbreeDirty();
    }

    // =========================================================================
    // Remove (Tree_Remove.cs)
    // =========================================================================

    /**
     * Disposes the tree's backing resources, returning them to the Pool currently associated with the tree.
     *
     * @param pool Pool to return resources to.
     */
    public void Dispose(BufferPool pool) {
        if (embreeAccelerator != null) {
            embreeAccelerator.close();
            embreeAccelerator = null;
        }
        if (Nodes.Allocated()) {
            pool.returnBuffer(Nodes);
            pool.returnBuffer(Metanodes);
            pool.returnBuffer(Leaves);
            Nodes = Buffer.empty(Node.CODEC);
            Metanodes = Buffer.empty(Metanode.CODEC);
            Leaves = Buffer.empty(Leaf.CODEC);
        }
    }

    /**
     * Adds a leaf to the tree with the given bounding box and returns the index of the added leaf without incremental refinement rotations.
     */
    public int AddWithoutRefinement(BoundingBox bounds, BufferPool pool) {
        return addInternal(bounds, pool, false);
    }

    /**
     * Adds a leaf to the tree with the given bounding box and returns the index of the added leaf,
     * performing incrementally refining tree rotations when returning along the insertion path.
     */
    public int Add(BoundingBox bounds, BufferPool pool) {
        return addInternal(bounds, pool, true);
    }

    // =========================================================================
    // Refit (Tree_Refit.cs & Tree_Refit2.cs)
    // =========================================================================

    private int addInternal(BoundingBox bounds, BufferPool pool, boolean shouldRotate) {
        if (Leaves.Length() == LeafCount) {
            Resize(pool, LeafCount + 1);
        }
        if (LeafCount < 2) {
            long off = Node.childByteOffset(0, LeafCount);
            int leafIndex = addLeaf(0, LeafCount);
            writeChildBounds(Nodes.Memory, off, bounds.Min.X, bounds.Min.Y, bounds.Min.Z, bounds.Max.X, bounds.Max.Y, bounds.Max.Z, Encode(leafIndex), 1);
            markEmbreeDirty();
            return leafIndex;
        }

        int nodeIndex = 0;
        int newNodeIndex = allocateNode();
        int newLeafIndex = addLeaf(newNodeIndex, 0);
        MemorySegment mem = Nodes.Memory;
        NodeChild a = new NodeChild();
        NodeChild b = new NodeChild();
        BoundingBox.BoundingBox4 bounds4 = new BoundingBox.BoundingBox4(bounds.Min.X, bounds.Min.Y, bounds.Min.Z, bounds.Max.X, bounds.Max.Y, bounds.Max.Z);
        BoundingBox.BoundingBox4 mergedA = new BoundingBox.BoundingBox4();
        BoundingBox.BoundingBox4 mergedB = new BoundingBox.BoundingBox4();

        while (true) {
            long offA = Node.childByteOffset(nodeIndex, 0);
            long offB = Node.childByteOffset(nodeIndex, 1);
            NodeChild.readInto(mem, offA, a);
            NodeChild.readInto(mem, offB, b);
            NodeChild.createMerged(bounds4, a, mergedA);
            NodeChild.createMerged(bounds4, b, mergedB);
            float costIncA = TreeBinnedBuilder.computeBoundsMetric(mergedA) * (a.LeafCount + 1) - TreeBinnedBuilder.estimateCost(a);
            float costIncB = TreeBinnedBuilder.computeBoundsMetric(mergedB) * (b.LeafCount + 1) - TreeBinnedBuilder.estimateCost(b);
            boolean useA = (costIncA == costIncB) ? (a.LeafCount < b.LeafCount) : (costIncA < costIncB);
            NodeChild chosen = useA ? a : b;
            BoundingBox.BoundingBox4 merged = useA ? mergedA : mergedB;
            long chosenOff = useA ? offA : offB;

            if (chosen.LeafCount == 1) {
                Metanode.setAll(Metanodes, newNodeIndex, nodeIndex, useA ? 0 : 1, 0);
                long newOffA = Node.childByteOffset(newNodeIndex, 0);
                long newOffB = Node.childByteOffset(newNodeIndex, 1);
                writeChildBounds(mem, newOffA, bounds.Min.X, bounds.Min.Y, bounds.Min.Z, bounds.Max.X, bounds.Max.Y, bounds.Max.Z, Encode(newLeafIndex), 1);
                NodeChild.writeTo(mem, newOffB, chosen);
                Leaves.setInt(Encode(chosen.Index), Leaf.pack(newNodeIndex, 1));
                writeChildBounds(mem, chosenOff, merged.Min.X, merged.Min.Y, merged.Min.Z, merged.Max.X, merged.Max.Y, merged.Max.Z, newNodeIndex, 2);
                break;
            } else {
                int nextIdx = chosen.Index;
                int nextLc = chosen.LeafCount + 1;
                writeChildBounds(mem, chosenOff, merged.Min.X, merged.Min.Y, merged.Min.Z, merged.Max.X, merged.Max.Y, merged.Max.Z, nextIdx, nextLc);
                nodeIndex = nextIdx;
            }
        }

        if (shouldRotate) {
            int parentIndex = Leaf.unpackNodeIndex(Leaves.getInt(newLeafIndex));
            while (parentIndex >= 0) {
                tryRotateNode(parentIndex);
                parentIndex = Metanode.getParent(Metanodes, parentIndex);
            }
        }
        markEmbreeDirty();
        return newLeafIndex;
    }

    private void tryRotateNode(int rotationRootIndex) {
        Node root = Nodes.get(rotationRootIndex);
        float costA = TreeBinnedBuilder.estimateCost(root.A);
        float costB = TreeBinnedBuilder.estimateCost(root.B);
        float originalCost = costA + costB;

        float leftCostChange = 0f;
        boolean leftUsesA = false;
        float rightCostChange = 0f;
        boolean rightUsesA = false;

        if (root.A.Index >= 0) {
            Node a = Nodes.get(root.A.Index);
            NodeChild aaB = new NodeChild();
            NodeChild abB = new NodeChild();
            NodeChild.createMerged(a.A, root.B, aaB);
            NodeChild.createMerged(a.B, root.B, abB);
            float costAA = TreeBinnedBuilder.estimateCost(a.A);
            float costAB = TreeBinnedBuilder.estimateCost(a.B);
            float costAAB = ComputeBoundsMetric(aaB.Min, aaB.Max) * (a.A.LeafCount + root.B.LeafCount) + costAB;
            float costABB = ComputeBoundsMetric(abB.Min, abB.Max) * (a.B.LeafCount + root.B.LeafCount) + costAA;
            rightUsesA = costAAB < costABB;
            rightCostChange = Math.min(costAAB, costABB) - originalCost;
        }
        if (root.B.Index >= 0) {
            Node b = Nodes.get(root.B.Index);
            NodeChild baA = new NodeChild();
            NodeChild bbA = new NodeChild();
            NodeChild.createMerged(b.A, root.A, baA);
            NodeChild.createMerged(b.B, root.A, bbA);
            float costBA = TreeBinnedBuilder.estimateCost(b.A);
            float costBB = TreeBinnedBuilder.estimateCost(b.B);
            float costBAA = ComputeBoundsMetric(baA.Min, baA.Max) * (b.A.LeafCount + root.A.LeafCount) + costBB;
            float costBBA = ComputeBoundsMetric(bbA.Min, bbA.Max) * (b.B.LeafCount + root.A.LeafCount) + costBA;
            leftUsesA = costBAA < costBBA;
            leftCostChange = Math.min(costBAA, costBBA) - originalCost;
        }

        if (Math.min(leftCostChange, rightCostChange) < 0f) {
            if (leftCostChange < rightCostChange) {
                int replaceIdx = root.B.Index;
                Node replace = Nodes.get(replaceIdx);
                NodeChild shiftUp = leftUsesA ? replace.B.copy() : replace.A.copy();
                NodeChild shiftLeft = leftUsesA ? replace.A.copy() : replace.B.copy();
                replace.A.setFrom(root.A);
                replace.B.setFrom(shiftLeft);
                NodeChild.createMerged(replace.A, replace.B, root.A);
                root.A.Index = replaceIdx;
                root.A.LeafCount = replace.A.LeafCount + replace.B.LeafCount;
                root.B.setFrom(shiftUp);
                Nodes.set(rotationRootIndex, root);
                Nodes.set(replaceIdx, replace);
                Metanode.setAll(Metanodes, replaceIdx, rotationRootIndex, 0, 0);
                updateChildParent(shiftUp.Index, rotationRootIndex, 1);
                updateChildParent(replace.A.Index, replaceIdx, 0);
                updateChildParent(replace.B.Index, replaceIdx, 1);
            } else {
                int replaceIdx = root.A.Index;
                Node replace = Nodes.get(replaceIdx);
                NodeChild shiftUp = rightUsesA ? replace.B.copy() : replace.A.copy();
                NodeChild shiftRight = rightUsesA ? replace.A.copy() : replace.B.copy();
                replace.A.setFrom(shiftRight);
                replace.B.setFrom(root.B);
                NodeChild.createMerged(replace.A, replace.B, root.B);
                root.B.Index = replaceIdx;
                root.B.LeafCount = replace.A.LeafCount + replace.B.LeafCount;
                root.A.setFrom(shiftUp);
                Nodes.set(rotationRootIndex, root);
                Nodes.set(replaceIdx, replace);
                Metanode.setAll(Metanodes, replaceIdx, rotationRootIndex, 1, 0);
                updateChildParent(shiftUp.Index, rotationRootIndex, 0);
                updateChildParent(replace.A.Index, replaceIdx, 0);
                updateChildParent(replace.B.Index, replaceIdx, 1);
            }
        }
    }

    private void updateChildParent(int childIndex, int parentNodeIndex, int slotInParent) {
        if (childIndex < 0) {
            Leaves.setInt(Encode(childIndex), Leaf.pack(parentNodeIndex, slotInParent));
        } else {
            Metanode.setAll(Metanodes, childIndex, parentNodeIndex, slotInParent, 0);
        }
    }

    private void removeNodeAt(int nodeIndex) {
        assert nodeIndex >= 0 && nodeIndex < NodeCount;
        --NodeCount;
        if (nodeIndex < NodeCount) {
            MemorySegment.copy(Nodes.Memory, (long) NodeCount * Node.BYTE_SIZE, Nodes.Memory, (long) nodeIndex * Node.BYTE_SIZE, Node.BYTE_SIZE);
            MemorySegment.copy(Metanodes.Memory, (long) NodeCount * Metanode.BYTE_SIZE, Metanodes.Memory, (long) nodeIndex * Metanode.BYTE_SIZE, Metanode.BYTE_SIZE);
            int p = Metanode.getParent(Metanodes, nodeIndex);
            int iip = Metanode.getIndexInParent(Metanodes, nodeIndex);
            Nodes.Memory.set(ValueLayout.JAVA_INT_UNALIGNED, Node.childByteOffset(p, iip) + NodeChild.OFFSET_INDEX, nodeIndex);
            for (int i = 0; i < 2; ++i) {
                int cIdx = Nodes.Memory.get(ValueLayout.JAVA_INT_UNALIGNED, Node.childByteOffset(nodeIndex, i) + NodeChild.OFFSET_INDEX);
                if (cIdx >= 0) {
                    Metanode.setParent(Metanodes, cIdx, nodeIndex);
                } else {
                    Leaves.setInt(Encode(cIdx), Leaf.pack(nodeIndex, i));
                }
            }
        }
    }

    private void refitForRemoval(int nodeIndex) {
        MemorySegment mem = Nodes.Memory;
        int cur = nodeIndex;
        int parent = Metanode.getParent(Metanodes, cur);
        while (parent >= 0) {
            int iip = Metanode.getIndexInParent(Metanodes, cur);
            long offA = Node.childByteOffset(cur, 0);
            long offB = Node.childByteOffset(cur, 1);
            long pOff = Node.childByteOffset(parent, iip);
            mem.set(ValueLayout.JAVA_FLOAT_UNALIGNED, pOff + NodeChild.OFFSET_MIN_X,
                    Math.min(mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offA + NodeChild.OFFSET_MIN_X), mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offB + NodeChild.OFFSET_MIN_X)));
            mem.set(ValueLayout.JAVA_FLOAT_UNALIGNED, pOff + NodeChild.OFFSET_MIN_Y,
                    Math.min(mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offA + NodeChild.OFFSET_MIN_Y), mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offB + NodeChild.OFFSET_MIN_Y)));
            mem.set(ValueLayout.JAVA_FLOAT_UNALIGNED, pOff + NodeChild.OFFSET_MIN_Z,
                    Math.min(mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offA + NodeChild.OFFSET_MIN_Z), mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offB + NodeChild.OFFSET_MIN_Z)));
            mem.set(ValueLayout.JAVA_FLOAT_UNALIGNED, pOff + NodeChild.OFFSET_MAX_X,
                    Math.max(mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offA + NodeChild.OFFSET_MAX_X), mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offB + NodeChild.OFFSET_MAX_X)));
            mem.set(ValueLayout.JAVA_FLOAT_UNALIGNED, pOff + NodeChild.OFFSET_MAX_Y,
                    Math.max(mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offA + NodeChild.OFFSET_MAX_Y), mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offB + NodeChild.OFFSET_MAX_Y)));
            mem.set(ValueLayout.JAVA_FLOAT_UNALIGNED, pOff + NodeChild.OFFSET_MAX_Z,
                    Math.max(mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offA + NodeChild.OFFSET_MAX_Z), mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offB + NodeChild.OFFSET_MAX_Z)));
            int lc = mem.get(ValueLayout.JAVA_INT_UNALIGNED, pOff + NodeChild.OFFSET_LEAF_COUNT);
            mem.set(ValueLayout.JAVA_INT_UNALIGNED, pOff + NodeChild.OFFSET_LEAF_COUNT, lc - 1);
            cur = parent;
            parent = Metanode.getParent(Metanodes, cur);
        }
    }

    /**
     * Removes a leaf at an index. If the index is not at the end of the leaf list, the last leaf is swapped into the removed location.
     *
     * @param leafIndex Index of the leaf to remove.
     * @return Former index of the leaf that was moved into the removed leaf's slot, if any.
     * If {@code leafIndex} pointed at the last slot in the list, returns {@code -1}.
     */
    public int RemoveAt(int leafIndex) {
        if (leafIndex < 0 || leafIndex >= LeafCount) {
            throw new IndexOutOfBoundsException("Leaf index must be a valid index in the tree's leaf array.");
        }
        int removedPacked = Leaves.getInt(leafIndex);
        int removedNodeIndex = Leaf.unpackNodeIndex(removedPacked);
        int removedChildIndex = Leaf.unpackChildIndex(removedPacked);

        --LeafCount;
        if (leafIndex < LeafCount) {
            int lastPacked = Leaves.getInt(LeafCount);
            Leaves.setInt(leafIndex, lastPacked);
            Nodes.Memory.set(ValueLayout.JAVA_INT_UNALIGNED,
                    Node.childByteOffset(Leaf.unpackNodeIndex(lastPacked), Leaf.unpackChildIndex(lastPacked)) + NodeChild.OFFSET_INDEX,
                    Encode(leafIndex));
        }

        int survivingChildIndexInNode = removedChildIndex ^ 1;
        long survivingOff = Node.childByteOffset(removedNodeIndex, survivingChildIndexInNode);
        int survivingIndex = Nodes.Memory.get(ValueLayout.JAVA_INT_UNALIGNED, survivingOff + NodeChild.OFFSET_INDEX);

        int parent = Metanode.getParent(Metanodes, removedNodeIndex);
        int indexInParent = Metanode.getIndexInParent(Metanodes, removedNodeIndex);

        if (parent >= 0) {
            long childInParentOff = Node.childByteOffset(parent, indexInParent);
            MemorySegment.copy(Nodes.Memory, survivingOff, Nodes.Memory, childInParentOff, NodeChild.BYTE_SIZE);
            if (survivingIndex < 0) {
                Leaves.setInt(Encode(survivingIndex), Leaf.pack(parent, indexInParent));
            } else {
                Metanode.setParentAndIndex(Metanodes, survivingIndex, parent, indexInParent);
            }
            refitForRemoval(parent);
            removeNodeAt(removedNodeIndex);
        } else {
            if (LeafCount > 0) {
                if (survivingIndex >= 0) {
                    MemorySegment.copy(Nodes.Memory, (long) survivingIndex * Node.BYTE_SIZE, Nodes.Memory, 0, Node.BYTE_SIZE);
                    Metanode.setParentAndIndex(Metanodes, 0, -1, -1);
                    for (int i = 0; i < 2; ++i) {
                        int cIdx = Nodes.Memory.get(ValueLayout.JAVA_INT_UNALIGNED, Node.childByteOffset(0, i) + NodeChild.OFFSET_INDEX);
                        if (cIdx >= 0) {
                            Metanode.setParent(Metanodes, cIdx, 0);
                        } else {
                            Leaves.setInt(Encode(cIdx), Leaf.pack(0, i));
                        }
                    }
                    removeNodeAt(survivingIndex);
                } else if (survivingChildIndexInNode > 0) {
                    MemorySegment.copy(Nodes.Memory, Node.OFFSET_B, Nodes.Memory, Node.OFFSET_A, NodeChild.BYTE_SIZE);
                    Leaves.setInt(Encode(survivingIndex), Leaf.pack(0, 0));
                }
            }
        }
        markEmbreeDirty();
        return leafIndex < LeafCount ? LeafCount : -1;
    }

    /**
     * Refits the bounding box of every parent of the node recursively to the root.
     *
     * @param nodeIndex Node to propagate a node change for.
     */
    public void RefitForNodeBoundsChange(int nodeIndex) {
        MemorySegment mem = Nodes.Memory;
        int cur = nodeIndex;
        int parent = Metanode.getParent(Metanodes, cur);
        while (parent >= 0) {
            int iip = Metanode.getIndexInParent(Metanodes, cur);
            long offA = Node.childByteOffset(cur, 0);
            long offB = Node.childByteOffset(cur, 1);
            long pOff = Node.childByteOffset(parent, iip);
            mem.set(ValueLayout.JAVA_FLOAT_UNALIGNED, pOff + NodeChild.OFFSET_MIN_X,
                    Math.min(mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offA + NodeChild.OFFSET_MIN_X), mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offB + NodeChild.OFFSET_MIN_X)));
            mem.set(ValueLayout.JAVA_FLOAT_UNALIGNED, pOff + NodeChild.OFFSET_MIN_Y,
                    Math.min(mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offA + NodeChild.OFFSET_MIN_Y), mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offB + NodeChild.OFFSET_MIN_Y)));
            mem.set(ValueLayout.JAVA_FLOAT_UNALIGNED, pOff + NodeChild.OFFSET_MIN_Z,
                    Math.min(mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offA + NodeChild.OFFSET_MIN_Z), mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offB + NodeChild.OFFSET_MIN_Z)));
            mem.set(ValueLayout.JAVA_FLOAT_UNALIGNED, pOff + NodeChild.OFFSET_MAX_X,
                    Math.max(mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offA + NodeChild.OFFSET_MAX_X), mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offB + NodeChild.OFFSET_MAX_X)));
            mem.set(ValueLayout.JAVA_FLOAT_UNALIGNED, pOff + NodeChild.OFFSET_MAX_Y,
                    Math.max(mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offA + NodeChild.OFFSET_MAX_Y), mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offB + NodeChild.OFFSET_MAX_Y)));
            mem.set(ValueLayout.JAVA_FLOAT_UNALIGNED, pOff + NodeChild.OFFSET_MAX_Z,
                    Math.max(mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offA + NodeChild.OFFSET_MAX_Z), mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, offB + NodeChild.OFFSET_MAX_Z)));
            cur = parent;
            parent = Metanode.getParent(Metanodes, cur);
        }
        markEmbreeDirty();
    }

    /**
     * Updates the bounding boxes of all internal nodes in the tree.
     */
    public void Refit() {
        TreeRefit2.refit2(this);
    }

    /**
     * Updates the bounding boxes of all internal nodes in the tree.
     */
    public void Refit2() {
        TreeRefit2.refit2(this);
    }

    // =========================================================================
    // Cache Optimizer (Tree_CacheOptimizer.cs)
    // =========================================================================

    /**
     * Refits all bounding boxes in the tree using multiple threads.
     */
    public void Refit2(BufferPool pool, IThreadDispatcher dispatcher) {
        TaskStack ts = new TaskStack(pool, dispatcher, dispatcher.ThreadCount());
        try {
            TreeRefit2.refit2Threaded(this, pool, dispatcher, ts, 0, -1, true);
        } finally {
            ts.Dispose(pool, dispatcher);
        }
    }

    /**
     * Refits all bounding boxes in the tree pushing tasks onto an existing {@link TaskStack}.
     */
    public void Refit2(BufferPool pool, IThreadDispatcher dispatcher, TaskStack taskStack, int workerIndex, int targetTaskCount) {
        TreeRefit2.refit2Threaded(this, pool, dispatcher, taskStack, workerIndex, targetTaskCount, false);
    }

    /**
     * Refits and reorders nodes into depth-first traversal order from {@code sourceNodes}.
     */
    public void Refit2WithCacheOptimization(Buffer<Node> sourceNodes) {
        TreeRefit2.refit2WithCacheOptimization(this, sourceNodes);
    }

    /**
     * Refits and reallocates nodes in depth-first traversal order.
     */
    public void Refit2WithCacheOptimization(BufferPool pool, boolean disposeOriginalNodes) {
        if (LeafCount <= 2) return;
        Buffer<Node> oldNodes = Nodes;
        Nodes = pool.take(oldNodes.Length(), Node.CODEC);
        TreeRefit2.refit2WithCacheOptimization(this, oldNodes);
        if (disposeOriginalNodes) pool.returnBuffer(oldNodes);
    }

    /**
     * Multithreaded refit with depth-first cache optimization.
     */
    public void Refit2WithCacheOptimization(BufferPool pool, IThreadDispatcher dispatcher, boolean disposeOriginalNodes) {
        if (LeafCount <= 2) return;
        TaskStack ts = new TaskStack(pool, dispatcher, dispatcher.ThreadCount());
        Buffer<Node> oldNodes = Nodes;
        Nodes = pool.take(oldNodes.Length(), Node.CODEC);
        try {
            TreeRefit2.refit2WithCacheOptimizationThreaded(this, pool, dispatcher, ts, 0, -1, true, oldNodes);
        } finally {
            ts.Dispose(pool, dispatcher);
            if (disposeOriginalNodes) pool.returnBuffer(oldNodes);
        }
    }

    /**
     * Multithreaded refit with cache optimization pushing tasks onto an existing {@link TaskStack}.
     */
    public void Refit2WithCacheOptimization(BufferPool pool, IThreadDispatcher dispatcher, TaskStack taskStack, int workerIndex, int targetTaskCount, boolean disposeOriginalNodes) {
        if (LeafCount <= 2) return;
        Buffer<Node> oldNodes = Nodes;
        Nodes = pool.take(oldNodes.Length(), Node.CODEC);
        try {
            TreeRefit2.refit2WithCacheOptimizationThreaded(this, pool, dispatcher, taskStack, workerIndex, targetTaskCount, false, oldNodes);
        } finally {
            if (disposeOriginalNodes) pool.returnBuffer(oldNodes);
        }
    }

    private void swapNodes(int indexA, int indexB) {
        Node a = Nodes.get(indexA);
        Node b = Nodes.get(indexB);
        Metanode metaA = Metanodes.get(indexA);
        Metanode metaB = Metanodes.get(indexB);
        Nodes.set(indexA, b);
        Nodes.set(indexB, a);
        Metanodes.set(indexA, metaB);
        Metanodes.set(indexB, metaA);
        // metaB is now at indexA, metaA is now at indexB
        int parentAtA = metaB.Parent == indexA ? indexB : metaB.Parent;
        int parentAtB = metaA.Parent == indexB ? indexA : metaA.Parent;
        Metanode.setParent(Metanodes, indexA, parentAtA);
        Metanode.setParent(Metanodes, indexB, parentAtB);

        if (parentAtA >= 0)
            Nodes.Memory.set(ValueLayout.JAVA_INT_UNALIGNED, Node.childByteOffset(parentAtA, metaB.IndexInParent) + NodeChild.OFFSET_INDEX, indexA);
        if (parentAtB >= 0)
            Nodes.Memory.set(ValueLayout.JAVA_INT_UNALIGNED, Node.childByteOffset(parentAtB, metaA.IndexInParent) + NodeChild.OFFSET_INDEX, indexB);

        for (int i = 0; i < 2; ++i) {
            int cIdx = b.child(i).Index;
            if (cIdx >= 0) Metanode.setParent(Metanodes, cIdx, indexA);
            else Leaves.setInt(Encode(cIdx), Leaf.pack(indexA, i));
        }
        for (int i = 0; i < 2; ++i) {
            int cIdx = a.child(i).Index;
            if (cIdx >= 0) Metanode.setParent(Metanodes, cIdx, indexB);
            else Leaves.setInt(Encode(cIdx), Leaf.pack(indexB, i));
        }
    }

    // =========================================================================
    // Builders & Refiners
    // =========================================================================

    /**
     * Computes the index where the given node would be located if the tree were in depth first traversal order.
     */
    public int ComputeCacheOptimalLocation(int nodeIndex) {
        int leftNodeCount = 0;
        int chained = nodeIndex;
        while (true) {
            int parent = Metanode.getParent(Metanodes, chained);
            if (parent < 0) break;
            int iip = Metanode.getIndexInParent(Metanodes, chained);
            chained = parent;
            ++leftNodeCount;
            if (iip == 1) {
                leftNodeCount += Nodes.Memory.get(ValueLayout.JAVA_INT_UNALIGNED, Node.childByteOffset(parent, 0) + NodeChild.OFFSET_LEAF_COUNT) - 1;
            }
        }
        return leftNodeCount;
    }

    private void cacheOptimizeRec(int nodeIndex, int[] nextIndex) {
        for (int i = 0; i < 2; ++i) {
            int cIdx = Nodes.Memory.get(ValueLayout.JAVA_INT_UNALIGNED, Node.childByteOffset(nodeIndex, i) + NodeChild.OFFSET_INDEX);
            if (cIdx >= 0) {
                if (cIdx != nextIndex[0]) {
                    swapNodes(cIdx, nextIndex[0]);
                    cIdx = nextIndex[0];
                }
                ++nextIndex[0];
                cacheOptimizeRec(cIdx, nextIndex);
            }
        }
    }

    /**
     * Begins a cache optimization at the given node and proceeds all the way to the bottom of the tree.
     */
    public void CacheOptimize(int nodeIndex) {
        if (LeafCount <= 2) return;
        cacheOptimizeRec(nodeIndex, new int[]{nodeIndex + 1});
    }

    private void cacheOptimizeLimitedRec(int sourceNodeIndex, int targetNodeIndex, int nodeOptimizationCount) {
        if (sourceNodeIndex != targetNodeIndex) swapNodes(targetNodeIndex, sourceNodeIndex);
        if (--nodeOptimizationCount == 0) return;
        Node node = Nodes.get(targetNodeIndex);
        int lowerNodeCount = Math.min(node.A.LeafCount, node.B.LeafCount) - 1;
        int lowerTarget = Math.min(lowerNodeCount, (nodeOptimizationCount + 1) / 2);
        int higher = nodeOptimizationCount - lowerTarget;
        boolean aSmaller = node.A.LeafCount < node.B.LeafCount;
        int optA = aSmaller ? lowerTarget : higher;
        int optB = aSmaller ? higher : lowerTarget;
        if (optA > 0) cacheOptimizeLimitedRec(node.A.Index, targetNodeIndex + 1, optA);
        if (optB > 0) cacheOptimizeLimitedRec(node.B.Index, targetNodeIndex + node.A.LeafCount, optB);
    }

    /**
     * Starts a cache optimization process at the target node index and the {@code nodeOptimizationCount} closest nodes.
     */
    public void CacheOptimizeLimitedSubtree(int nodeIndex, int nodeOptimizationCount) {
        if (LeafCount <= 2) return;
        int targetNodeIndex = ComputeCacheOptimalLocation(nodeIndex);
        Node orig = Nodes.get(nodeIndex);
        int eff = Math.min(orig.A.LeafCount + orig.B.LeafCount - 1, nodeOptimizationCount);
        cacheOptimizeLimitedRec(nodeIndex, targetNodeIndex, eff);
    }

    /**
     * Puts up to {@code targetCount} nodes starting from {@code startingNodeIndex} into depth first traversal order.
     */
    public int CacheOptimizeRegion(int startingNodeIndex, int targetCount) {
        if (LeafCount <= 2) return 0;
        int targetNodeIndex = ComputeCacheOptimalLocation(startingNodeIndex);
        if (startingNodeIndex != targetNodeIndex) swapNodes(targetNodeIndex, startingNodeIndex);
        Node startNode = Nodes.get(targetNodeIndex);
        int count = Math.min(startNode.A.LeafCount + startNode.B.LeafCount - 2, targetCount);
        for (int i = 0; i < count; ++i) {
            int parentIndex = targetNodeIndex + i;
            int aIdx = Nodes.Memory.get(ValueLayout.JAVA_INT_UNALIGNED, Node.childByteOffset(parentIndex, 0) + NodeChild.OFFSET_INDEX);
            int aLc = Nodes.Memory.get(ValueLayout.JAVA_INT_UNALIGNED, Node.childByteOffset(parentIndex, 0) + NodeChild.OFFSET_LEAF_COUNT);
            int locA = parentIndex + 1;
            int locB = parentIndex + aLc;
            if (aIdx >= 0 && aIdx != locA) swapNodes(aIdx, locA);
            int bIdx = Nodes.Memory.get(ValueLayout.JAVA_INT_UNALIGNED, Node.childByteOffset(parentIndex, 1) + NodeChild.OFFSET_INDEX);
            if (bIdx >= 0 && bIdx != locB) swapNodes(bIdx, locB);
        }
        return count;
    }

    /**
     * Runs a top-down exact SAH sweep build over {@code leafBounds}.
     */
    public void SweepBuild(BufferPool pool, Buffer<BoundingBox> leafBounds) {
        TreeSweepBuilder.sweepBuild(this, pool, leafBounds);
    }

    /**
     * Convenience single-threaded binned build on this tree.
     */
    public void BinnedBuild(Buffer<NodeChild> subtrees, BufferPool pool) {
        BinnedBuild(subtrees, pool, null, null, 0, -1, -1, 4096, 16, 64, 1f / 16f, 64, false);
    }

    /**
     * Runs a binned build across the subtrees buffer into this tree.
     */
    public void BinnedBuild(Buffer<NodeChild> subtrees, BufferPool pool, IThreadDispatcher dispatcher, TaskStack taskStack,
                            int workerIndex, int workerCount, int targetTaskCount,
                            int maximumSubtreeStackAllocationCount, int minimumBinCount, int maximumBinCount,
                            float leafToBinMultiplier, int microsweepThreshold, boolean deterministic) {
        int count = subtrees.Length();
        if (count <= 0) return;
        if (Leaves.Length() < count) Resize(pool, count);
        LeafCount = count;
        NodeCount = Math.max(1, count - 1);
        TreeBinnedBuilder.binnedBuild(subtrees, Nodes, Metanodes, Leaves, pool, dispatcher, taskStack,
                workerIndex, workerCount, targetTaskCount, maximumSubtreeStackAllocationCount,
                minimumBinCount, maximumBinCount, leafToBinMultiplier, microsweepThreshold, deterministic);
        markEmbreeDirty();
    }

    /**
     * Collects up to {@code maximumSubtrees} highest-cost subtrees under {@code nodeIndex}.
     */
    public float CollectSubtrees(int nodeIndex, int maximumSubtrees, SubtreeHeapEntry[] entries,
                                 QuickList<Integer> subtrees, QuickList<Integer> internalNodes) {
        return TreeBinnedRefine.collectSubtrees(this, nodeIndex, maximumSubtrees, entries, subtrees, internalNodes);
    }

    /**
     * Refines a treelet rooted at {@code nodeIndex} using binned SAH reconstruction.
     */
    public void BinnedRefine(int nodeIndex, QuickList<Integer> subtreeReferences, int maximumSubtrees,
                             QuickList<Integer> treeletInternalNodes, BinnedResources resources, BufferPool pool) {
        TreeBinnedRefine.binnedRefine(this, nodeIndex, subtreeReferences, maximumSubtrees, treeletInternalNodes, resources, pool);
    }

    // =========================================================================
    // Queries (RayCast, Sweep, Volume, Self, Intertree)
    // =========================================================================

    /**
     * Refits and incrementally refines the tree (single-threaded).
     */
    public void RefitAndRefine(BufferPool pool, int frameIndex, float refineAggressivenessScale) {
        TreeBinnedRefine.refitAndRefine(this, pool, frameIndex, refineAggressivenessScale);
    }

    /**
     * Refits and incrementally refines the tree with default aggressiveness 1.
     */
    public void RefitAndRefine(BufferPool pool, int frameIndex) {
        RefitAndRefine(pool, frameIndex, 1f);
    }

    /**
     * Incrementally refines a subset of the tree (single-threaded Refine2).
     */
    public void Refine2(int rootRefinementSize, int[] subtreeRefinementStartIndex, int subtreeRefinementCount,
                        int subtreeRefinementSize, BufferPool pool, boolean usePriorityQueue) {
        TreeRefine2.refine2ST(this, rootRefinementSize, subtreeRefinementStartIndex, subtreeRefinementCount, subtreeRefinementSize, pool, usePriorityQueue);
    }

    /**
     * Incrementally refines a subset of the tree (multithreaded Refine2 with internal dispatch).
     */
    public void Refine2(int rootRefinementSize, int[] subtreeRefinementStartIndex, int subtreeRefinementCount,
                        int subtreeRefinementSize, BufferPool pool, IThreadDispatcher dispatcher, boolean deterministic, boolean usePriorityQueue) {
        TaskStack ts = new TaskStack(pool, dispatcher, dispatcher.ThreadCount());
        try {
            TreeRefine2.refine2MT(this, rootRefinementSize, subtreeRefinementStartIndex, subtreeRefinementCount,
                    subtreeRefinementSize, pool, 0, ts, dispatcher, true, dispatcher.ThreadCount(), dispatcher.ThreadCount(), deterministic, usePriorityQueue);
        } finally {
            ts.Dispose(pool, dispatcher);
        }
    }

    /**
     * Incrementally refines a subset of the tree (multithreaded Refine2 pushing onto an existing {@link TaskStack}).
     */
    public void Refine2(int rootRefinementSize, int[] subtreeRefinementStartIndex, int subtreeRefinementCount,
                        int subtreeRefinementSize, BufferPool pool, IThreadDispatcher dispatcher, TaskStack taskStack,
                        int workerIndex, int targetTaskCount, boolean deterministic, boolean usePriorityQueue) {
        TreeRefine2.refine2MT(this, rootRefinementSize, subtreeRefinementStartIndex, subtreeRefinementCount,
                subtreeRefinementSize, pool, workerIndex, taskStack, dispatcher, false, dispatcher.ThreadCount(), targetTaskCount, deterministic, usePriorityQueue);
    }

    /**
     * Tests a ray against the tree and invokes {@code leafTester} for each leaf node intersected.
     * Uses Intel Embree 4 acceleration by default when available.
     */
    public <TLeafTester extends IRayLeafTester> void RayCast(Vector3 origin, Vector3 direction, float[] maximumT, BufferPool pool, TLeafTester leafTester, int id) {
        RayData rayData = new RayData();
        TreeRay treeRay = new TreeRay();
        TreeRay.CreateFrom(origin, direction, maximumT[0], id, rayData, treeRay);
        TreeQueries.rayCast(this, treeRay, rayData, pool, leafTester);
        maximumT[0] = treeRay.MaximumT;
    }

    /**
     * Tests a ray against the tree with default ray id 0.
     */
    public <TLeafTester extends IRayLeafTester> void RayCast(Vector3 origin, Vector3 direction, float[] maximumT, BufferPool pool, TLeafTester leafTester) {
        RayCast(origin, direction, maximumT, pool, leafTester, 0);
    }

    /**
     * Performs a sweep test of an AABB against the tree.
     */
    public <TLeafTester extends ISweepLeafTester> void Sweep(Vector3 min, Vector3 max, Vector3 direction, float maximumT, BufferPool pool, TLeafTester sweepTester) {
        Vector3 origin = new Vector3();
        Vector3 expansion = new Vector3();
        TreeQueries.convertBoxToCentroidWithExtent(min, max, origin, expansion);
        TreeRay treeRay = new TreeRay();
        TreeRay.CreateFrom(origin, direction, maximumT, treeRay);
        TreeQueries.sweep(this, expansion, origin, direction, treeRay, pool, sweepTester);
    }

    /**
     * Performs a sweep test of a {@link BoundingBox} against the tree.
     */
    public <TLeafTester extends ISweepLeafTester> void Sweep(BoundingBox boundingBox, Vector3 direction, float maximumT, BufferPool pool, TLeafTester sweepTester) {
        Sweep(boundingBox.Min, boundingBox.Max, direction, maximumT, pool, sweepTester);
    }

    /**
     * Finds all leaves whose bounding boxes overlap {@code boundingBox}. Uses Embree 4 by default when available.
     */
    public <TEnumerator extends IBreakableForEach<Integer>> void GetOverlaps(BoundingBox boundingBox, BufferPool pool, TEnumerator leafEnumerator) {
        TreeQueries.getOverlaps(this, boundingBox, pool, leafEnumerator);
    }

    /**
     * Finds all leaves whose bounding boxes overlap {@code [min, max]}.
     */
    public <TEnumerator extends IBreakableForEach<Integer>> void GetOverlaps(Vector3 min, Vector3 max, BufferPool pool, TEnumerator leafEnumerator) {
        GetOverlaps(new BoundingBox(min, max), pool, leafEnumerator);
    }

    /**
     * Reports all overlapping leaf pairs within this tree. Uses Embree 4 {@code rtcCollide} by default when available.
     */
    public <TOverlapHandler extends IOverlapHandler> void GetSelfOverlaps(TOverlapHandler results) {
        TreeQueries.getSelfOverlaps(this, results);
    }

    /**
     * Reports all overlapping leaf pairs within this tree using bottom-up self-test (or Embree 4 by default).
     */
    public <TOverlapHandler extends IOverlapHandler> void GetSelfOverlaps2(TOverlapHandler results) {
        TreeQueries.getSelfOverlaps2(this, results);
    }

    // =========================================================================
    // Diagnostics & Metrics (Tree_Diagnostics.cs)
    // =========================================================================

    /**
     * Multithreaded self-overlap test with internal dispatch.
     */
    public <TOverlapHandler extends IThreadedOverlapHandler> void GetSelfOverlaps2(TOverlapHandler results, BufferPool pool, IThreadDispatcher dispatcher, Object managedContext) {
        TaskStack ts = new TaskStack(pool, dispatcher, dispatcher.ThreadCount());
        try {
            TreeQueries.getSelfOverlaps2Threaded(this, results, pool, 0, ts, dispatcher, true, dispatcher.ThreadCount(), dispatcher.ThreadCount(), managedContext);
        } finally {
            ts.Dispose(pool, dispatcher);
        }
    }

    /**
     * Multithreaded self-overlap test pushing tasks onto an existing {@link TaskStack}.
     */
    public <TOverlapHandler extends IThreadedOverlapHandler> void GetSelfOverlaps2(TOverlapHandler results, BufferPool pool, IThreadDispatcher dispatcher, TaskStack taskStack, int workerIndex, int targetTaskCount) {
        TreeQueries.getSelfOverlaps2Threaded(this, results, pool, workerIndex, taskStack, dispatcher, false, dispatcher.ThreadCount(), targetTaskCount, dispatcher.ManagedContext());
    }

    /**
     * Reports all overlapping leaf pairs between this tree and {@code treeB}. Uses Embree 4 {@code rtcCollide} by default when available.
     */
    public <TOverlapHandler extends IOverlapHandler> void GetOverlaps(Tree treeB, TOverlapHandler overlapHandler) {
        TreeQueries.getIntertreeOverlaps(this, treeB, overlapHandler);
    }

    /**
     * Computes the normalized SAH cost metric of the tree.
     */
    public float MeasureCostMetric() {
        if (LeafCount <= 2) return 0f;
        Node root = Nodes.get(0);
        BoundingBox merged = new BoundingBox(new Vector3(Float.MAX_VALUE), new Vector3(-Float.MAX_VALUE));
        for (int i = 0; i < Math.min(LeafCount, 2); ++i) {
            NodeChild c = root.child(i);
            BoundingBox.CreateMerged(c.Min, c.Max, merged.Min, merged.Max, merged.Min, merged.Max);
        }
        float rootMetric = ComputeBoundsMetric(merged);
        if (rootMetric <= 0f) return 0f;
        float totalCost = 0f;
        for (int i = 0; i < NodeCount; ++i) {
            totalCost += computeBoundsMetric(Nodes.Memory, Node.childByteOffset(i, 0));
            totalCost += computeBoundsMetric(Nodes.Memory, Node.childByteOffset(i, 1));
        }
        return totalCost / rootMetric;
    }

    private int validateNode(int nodeIndex, int expectedParent, int expectedIip, Vector3 expectedMin, Vector3 expectedMax) {
        Node node = Nodes.get(nodeIndex);
        Metanode meta = Metanodes.get(nodeIndex);
        if (meta.Parent != expectedParent) throw new IllegalStateException("Bad parent index on node " + nodeIndex);
        if (meta.IndexInParent != expectedIip)
            throw new IllegalStateException("Bad index in parent on node " + nodeIndex);
        if (meta.RefineFlag != 0) throw new IllegalStateException("Nonzero refine flag on node " + nodeIndex);

        int foundLeaves = 0;
        Vector3 mergedMin = new Vector3(Float.MAX_VALUE);
        Vector3 mergedMax = new Vector3(-Float.MAX_VALUE);
        int childCount = Math.min(LeafCount, 2);
        for (int i = 0; i < childCount; ++i) {
            NodeChild c = node.child(i);
            BoundingBox.CreateMerged(mergedMin, mergedMax, c.Min, c.Max, mergedMin, mergedMax);
            if (c.Index >= 0) {
                if (c.Index >= NodeCount)
                    throw new IllegalStateException("Child node " + c.Index + " outside NodeCount " + NodeCount);
                int childLeaves = validateNode(c.Index, nodeIndex, i, c.Min, c.Max);
                if (childLeaves != c.LeafCount)
                    throw new IllegalStateException("Bad leaf count for child " + i + " of node " + nodeIndex);
                foundLeaves += childLeaves;
            } else {
                ++foundLeaves;
                if (c.LeafCount != 1) throw new IllegalStateException("Bad leaf count on leaf child");
                int leafIdx = Encode(c.Index);
                if (leafIdx < 0 || leafIdx >= LeafCount) throw new IllegalStateException("Bad leaf index " + leafIdx);
                Leaf leaf = Leaves.get(leafIdx);
                if (leaf.NodeIndex() != nodeIndex || leaf.ChildIndex() != i)
                    throw new IllegalStateException("Leaf back-pointer mismatch");
            }
        }
        if (expectedParent >= 0 && (!mergedMin.equals(expectedMin) || !mergedMax.equals(expectedMax))) {
            throw new IllegalStateException("Node " + nodeIndex + " bounds mismatch");
        }
        return foundLeaves;
    }

    /**
     * Validates tree structural invariants, bounds, parent links, and leaf pointers.
     */
    public void Validate() {
        if (NodeCount < 0 || NodeCount > Nodes.Length())
            throw new IllegalStateException("Invalid NodeCount: " + NodeCount);
        if (LeafCount > 0 && (Metanode.getParent(Metanodes, 0) != -1 || Metanode.getIndexInParent(Metanodes, 0) != -1)) {
            throw new IllegalStateException("Invalid parent pointers on root.");
        }
        if ((NodeCount != 1 && LeafCount < 2) || (NodeCount != LeafCount - 1 && LeafCount >= 2)) {
            throw new IllegalStateException("Invalid node count versus leaf count.");
        }
        int found = validateNode(0, -1, -1, new Vector3(), new Vector3());
        if (found != LeafCount) throw new IllegalStateException(found + " leaves found, expected " + LeafCount);
        for (int i = 0; i < LeafCount; ++i) {
            Leaf leaf = Leaves.get(i);
            int idx = Nodes.Memory.get(ValueLayout.JAVA_INT_UNALIGNED, Node.childByteOffset(leaf.NodeIndex(), leaf.ChildIndex()) + NodeChild.OFFSET_INDEX);
            if (Encode(idx) != i) throw new IllegalStateException("Leaf " + i + " disagrees with owning node.");
        }
    }

    private int computeMaximumDepthRec(int nodeIndex, int currentDepth) {
        int maxDepth = currentDepth;
        int childCount = Math.min(LeafCount, 2);
        for (int i = 0; i < childCount; ++i) {
            int cIdx = Nodes.Memory.get(ValueLayout.JAVA_INT_UNALIGNED, Node.childByteOffset(nodeIndex, i) + NodeChild.OFFSET_INDEX);
            if (cIdx >= 0) {
                maxDepth = Math.max(maxDepth, computeMaximumDepthRec(cIdx, currentDepth + 1));
            }
        }
        return maxDepth;
    }

    /**
     * Computes the maximum depth of the tree.
     */
    public int ComputeMaximumDepth() {
        if (LeafCount == 0) return 0;
        return computeMaximumDepthRec(0, 0);
    }

    private void measureCacheQualityRec(int nodeIndex, int[] outFoundNodes, float[] outScore, int[] outScorable) {
        int found = 0;
        float score = 0f;
        int scorable = 0;
        int correct = 0;
        int internalChildren = 0;
        int expectedChildIdx = nodeIndex + 1;
        int childCount = Math.min(LeafCount, 2);
        for (int i = 0; i < childCount; ++i) {
            int cIdx = Nodes.Memory.get(ValueLayout.JAVA_INT_UNALIGNED, Node.childByteOffset(nodeIndex, i) + NodeChild.OFFSET_INDEX);
            if (cIdx >= 0) {
                ++internalChildren;
                if (cIdx == expectedChildIdx) ++correct;
                int[] cf = new int[1];
                float[] cs = new float[1];
                int[] csc = new int[1];
                measureCacheQualityRec(cIdx, cf, cs, csc);
                found += cf[0];
                expectedChildIdx += cf[0];
                score += cs[0];
                scorable += csc[0];
            }
        }
        ++found;
        if (internalChildren > 0) {
            score += correct / (float) internalChildren;
            ++scorable;
        }
        outFoundNodes[0] = found;
        outScore[0] = score;
        outScorable[0] = scorable;
    }

    /**
     * Measures cache layout quality from the root (1.0 = perfect DFS order).
     */
    public float MeasureCacheQuality() {
        if (LeafCount <= 2) return 1f;
        int[] f = new int[1];
        float[] s = new float[1];
        int[] sc = new int[1];
        measureCacheQualityRec(0, f, s, sc);
        return sc[0] > 0 ? s[0] / sc[0] : 1f;
    }

    /**
     * Measures cache layout quality starting from {@code nodeIndex}.
     */
    public float MeasureCacheQuality(int nodeIndex) {
        if (nodeIndex < 0 || nodeIndex >= NodeCount) {
            throw new IllegalArgumentException("Measurement target index must be nonnegative and less than node count.");
        }
        int[] f = new int[1];
        float[] s = new float[1];
        int[] sc = new int[1];
        measureCacheQualityRec(nodeIndex, f, s, sc);
        return sc[0] > 0 ? s[0] / sc[0] : 1f;
    }
}
