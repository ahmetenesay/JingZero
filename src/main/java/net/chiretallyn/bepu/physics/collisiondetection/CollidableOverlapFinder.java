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
package net.chiretallyn.bepu.physics.collisiondetection;

import net.chiretallyn.bepu.utilities.IThreadDispatcher;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Finds overlapping collidable pairs from {@link BroadPhase} active and static trees and dispatches them to {@link NarrowPhase}.
 * Supports multi-threaded parallel overlap dispatch via {@link IThreadDispatcher} (defaulting to Intel oneTBB).
 * <p>Source: {@code BepuPhysics/CollisionDetection/CollidableOverlapFinder.cs}</p>
 */
public final class CollidableOverlapFinder {
    private final NarrowPhase<?> narrowPhase;
    private final BroadPhase broadPhase;

    public CollidableOverlapFinder(NarrowPhase<?> narrowPhase, BroadPhase broadPhase) {
        this.narrowPhase = narrowPhase;
        this.broadPhase = broadPhase;
    }

    public void DispatchOverlaps(float dt, IThreadDispatcher threadDispatcher) {
        int threadCount = (threadDispatcher != null && threadDispatcher.ThreadCount() > 1)
                ? threadDispatcher.ThreadCount() : 1;
        narrowPhase.Prepare(dt, threadDispatcher);

        if (threadCount <= 1 || broadPhase.ActiveTree.LeafCount < 32) {
            broadPhase.ActiveTree.GetSelfOverlaps((indexA, indexB) ->
                    narrowPhase.HandleOverlap(0, broadPhase.ActiveLeaves.get(indexA), broadPhase.ActiveLeaves.get(indexB)));
            broadPhase.ActiveTree.GetOverlaps(broadPhase.StaticTree, (indexA, indexB) ->
                    narrowPhase.HandleOverlap(0, broadPhase.ActiveLeaves.get(indexA), broadPhase.StaticLeaves.get(indexB)));
            narrowPhase.FlushWorkerBatcher(0);
            for (int i = 1; i < threadCount; ++i) {
                narrowPhase.FlushWorkerBatcher(i);
            }
        } else {
            // Collect overlap pairs quickly, then dispatch narrow phase SIMD batching in parallel across oneTBB workers.
            List<long[]> chunks = new ArrayList<>();
            long[] current = new long[256];
            int[] count = new int[]{0};
            List<long[]> holder = new ArrayList<>();
            holder.add(current);

            broadPhase.ActiveTree.GetSelfOverlaps((indexA, indexB) -> {
                long[] buf = holder.get(0);
                int idx = count[0]++;
                buf[idx] = ((long) broadPhase.ActiveLeaves.get(indexA).Packed & 0xFFFFFFFFL)
                        | (((long) broadPhase.ActiveLeaves.get(indexB).Packed & 0xFFFFFFFFL) << 32);
                if (count[0] == buf.length) {
                    chunks.add(buf);
                    holder.set(0, new long[256]);
                    count[0] = 0;
                }
            });
            broadPhase.ActiveTree.GetOverlaps(broadPhase.StaticTree, (indexA, indexB) -> {
                long[] buf = holder.get(0);
                int idx = count[0]++;
                buf[idx] = ((long) broadPhase.ActiveLeaves.get(indexA).Packed & 0xFFFFFFFFL)
                        | (((long) broadPhase.StaticLeaves.get(indexB).Packed & 0xFFFFFFFFL) << 32);
                if (count[0] == buf.length) {
                    chunks.add(buf);
                    holder.set(0, new long[256]);
                    count[0] = 0;
                }
            });
            if (count[0] > 0) {
                long[] tail = new long[count[0]];
                System.arraycopy(holder.get(0), 0, tail, 0, count[0]);
                chunks.add(tail);
            }

            if (chunks.isEmpty()) {
                for (int i = 0; i < threadCount; ++i) narrowPhase.FlushWorkerBatcher(i);
                return;
            }
            AtomicInteger nextChunk = new AtomicInteger(-1);
            threadDispatcher.DispatchWorkers(workerIndex -> {
                int ci;
                while ((ci = nextChunk.incrementAndGet()) < chunks.size()) {
                    long[] chunk = chunks.get(ci);
                    for (long packedPair : chunk) {
                        narrowPhase.HandleOverlap(workerIndex,
                                new net.chiretallyn.bepu.physics.collidables.CollidableReference((int) packedPair),
                                new net.chiretallyn.bepu.physics.collidables.CollidableReference((int) (packedPair >>> 32)));
                    }
                }
                narrowPhase.FlushWorkerBatcher(workerIndex);
            }, chunks.size());

            // Ensure any idle workers also flush/release their batchers
            for (int i = 0; i < threadCount; ++i) {
                narrowPhase.FlushWorkerBatcher(i);
            }
        }
    }
}
