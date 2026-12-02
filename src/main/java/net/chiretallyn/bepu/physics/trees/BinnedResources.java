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

/**
 * Reusable scratch buffers for binned treelet refinement ({@link Tree#BinnedRefine}).
 */
public final class BinnedResources {

    public static final int MaximumBinCount = 64;

    public final BoundingBox[] BoundingBoxes;
    public final int[] LeafCounts;
    public final int[] IndexMap;
    public final Vector3[] Centroids;

    public final SubtreeHeapEntry[] SubtreeHeapEntries;
    public final Node[] StagingNodes;
    public final int[] RefineFlags;

    // Subtree related reusable resources.
    public final int[] SubtreeBinIndicesX;
    public final int[] SubtreeBinIndicesY;
    public final int[] SubtreeBinIndicesZ;
    public final int[] TempIndexMap;

    public final int[] ALeafCountsX;
    public final int[] ALeafCountsY;
    public final int[] ALeafCountsZ;
    public final BoundingBox[] AMergedX;
    public final BoundingBox[] AMergedY;
    public final BoundingBox[] AMergedZ;

    // Bin-space reusable resources.
    public final BoundingBox[] BinBoundingBoxesX;
    public final BoundingBox[] BinBoundingBoxesY;
    public final BoundingBox[] BinBoundingBoxesZ;
    public final int[] BinLeafCountsX;
    public final int[] BinLeafCountsY;
    public final int[] BinLeafCountsZ;
    public final int[] BinSubtreeCountsX;
    public final int[] BinSubtreeCountsY;
    public final int[] BinSubtreeCountsZ;

    public final int[] BinStartIndices;
    public final int[] BinSubtreeCountsSecondPass;

    public BinnedResources(int maximumSubtreeCount) {
        int nodeCount = Math.max(1, maximumSubtreeCount - 1);
        this.BoundingBoxes = new BoundingBox[maximumSubtreeCount];
        this.Centroids = new Vector3[maximumSubtreeCount];
        this.SubtreeHeapEntries = new SubtreeHeapEntry[maximumSubtreeCount];
        for (int i = 0; i < maximumSubtreeCount; ++i) {
            this.BoundingBoxes[i] = new BoundingBox();
            this.Centroids[i] = new Vector3();
            this.SubtreeHeapEntries[i] = new SubtreeHeapEntry();
        }
        this.LeafCounts = new int[maximumSubtreeCount];
        this.IndexMap = new int[maximumSubtreeCount];
        this.StagingNodes = new Node[nodeCount];
        this.AMergedX = new BoundingBox[nodeCount];
        this.AMergedY = new BoundingBox[nodeCount];
        this.AMergedZ = new BoundingBox[nodeCount];
        for (int i = 0; i < nodeCount; ++i) {
            this.StagingNodes[i] = new Node();
            this.AMergedX[i] = new BoundingBox();
            this.AMergedY[i] = new BoundingBox();
            this.AMergedZ[i] = new BoundingBox();
        }
        this.RefineFlags = new int[nodeCount];

        this.SubtreeBinIndicesX = new int[maximumSubtreeCount];
        this.SubtreeBinIndicesY = new int[maximumSubtreeCount];
        this.SubtreeBinIndicesZ = new int[maximumSubtreeCount];
        this.TempIndexMap = new int[maximumSubtreeCount];

        this.ALeafCountsX = new int[nodeCount];
        this.ALeafCountsY = new int[nodeCount];
        this.ALeafCountsZ = new int[nodeCount];

        this.BinBoundingBoxesX = new BoundingBox[MaximumBinCount];
        this.BinBoundingBoxesY = new BoundingBox[MaximumBinCount];
        this.BinBoundingBoxesZ = new BoundingBox[MaximumBinCount];
        for (int i = 0; i < MaximumBinCount; ++i) {
            this.BinBoundingBoxesX[i] = new BoundingBox();
            this.BinBoundingBoxesY[i] = new BoundingBox();
            this.BinBoundingBoxesZ[i] = new BoundingBox();
        }
        this.BinLeafCountsX = new int[MaximumBinCount];
        this.BinLeafCountsY = new int[MaximumBinCount];
        this.BinLeafCountsZ = new int[MaximumBinCount];
        this.BinSubtreeCountsX = new int[MaximumBinCount];
        this.BinSubtreeCountsY = new int[MaximumBinCount];
        this.BinSubtreeCountsZ = new int[MaximumBinCount];
        this.BinStartIndices = new int[MaximumBinCount];
        this.BinSubtreeCountsSecondPass = new int[MaximumBinCount];
    }
}
