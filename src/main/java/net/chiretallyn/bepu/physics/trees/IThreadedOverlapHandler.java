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

/**
 * Overlap callback for tree overlap queries. Used in multithreaded contexts.
 */
public interface IThreadedOverlapHandler {

    /**
     * Handles an overlap between leaves.
     *
     * @param indexA         Index of the first leaf in the overlap.
     * @param indexB         Index of the second leaf in the overlap.
     * @param workerIndex    Index of the worker reporting the overlap.
     * @param managedContext Managed context provided by the multithreaded dispatch.
     */
    void Handle(int indexA, int indexB, int workerIndex, Object managedContext);
}
