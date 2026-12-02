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
package net.chiretallyn.bepu.physics;

import net.chiretallyn.bepu.physics.constraints.TypeBatch;
import net.chiretallyn.bepu.physics.constraints.TypeProcessor;
import net.chiretallyn.bepu.utilities.IThreadDispatcher;
import net.chiretallyn.bepu.utilities.memory.BufferPool;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Handles the movement of constraints from higher indexed batches into lower indexed batches
 * to avoid accumulating unnecessary {@link ConstraintBatch} instances.
 * <p>Source: {@code BepuPhysics/BatchCompressor.cs}</p>
 */
public class BatchCompressor {
    public final Solver Solver;
    public final Bodies Bodies;
    private final AtomicInteger analysisJobIndex = new AtomicInteger(-1);
    private float targetCandidateFraction;
    private float maximumCompressionFraction;
    private int nextBatchIndex;
    private int nextTypeBatchIndex;
    private ArrayList<Compression>[] workerCompressions;
    private ArrayList<AnalysisRegion> analysisJobs;
    public BatchCompressor(Solver solver, Bodies bodies, float targetCandidateFraction, float maximumCompressionFraction) {
        this.Solver = solver;
        this.Bodies = bodies;
        setTargetCandidateFraction(targetCandidateFraction);
        setMaximumCompressionFraction(maximumCompressionFraction);
    }
    public BatchCompressor(Solver solver, Bodies bodies) {
        this(solver, bodies, 0.005f, 0.0005f);
    }

    /**
     * Gets the desired number of candidates to analyze as a fraction of the total number of constraints.
     */
    public float TargetCandidateFraction() {
        return targetCandidateFraction;
    }

    public void setTargetCandidateFraction(float value) {
        if (value < 0 || value > 1) {
            throw new IllegalArgumentException("Fraction must be from 0 to 1.");
        }
        targetCandidateFraction = value;
    }

    /**
     * Gets the maximum number of constraint moves that can occur in a single execution of Compress as a fraction of the total number of constraints.
     */
    public float MaximumCompressionFraction() {
        return maximumCompressionFraction;
    }

    public void setMaximumCompressionFraction(float value) {
        if (value < 0 || value > 1) {
            throw new IllegalArgumentException("Fraction must be from 0 to 1.");
        }
        maximumCompressionFraction = value;
    }

    private void AnalysisWorker(int workerIndex) {
        int jobIndex;
        while ((jobIndex = analysisJobIndex.incrementAndGet()) < analysisJobs.size()) {
            DoJob(analysisJobs.get(jobIndex), workerIndex);
        }
    }

    private void TryToFindBetterBatchForConstraint(ArrayList<Compression> compressions, TypeBatch typeBatch, int[] bodyHandles,
                                                   HandyEnumerators.ActiveConstraintDynamicBodyHandleCollector handleAccumulator,
                                                   int constraintIndex) {
        handleAccumulator.Count = 0;
        Solver.EnumerateConnectedRawBodyReferences(typeBatch, constraintIndex, handleAccumulator);
        for (int batchIndex = nextBatchIndex - 1; batchIndex >= 0; --batchIndex) {
            if (Solver.batchReferencedHandles.get(batchIndex).CanFit(bodyHandles, handleAccumulator.Count)) {
                compressions.add(new Compression(typeBatch.IndexToHandle.get(constraintIndex), batchIndex));
                return;
            }
        }
    }

    private void DoJob(AnalysisRegion region, int workerIndex) {
        ArrayList<Compression> compressions = workerCompressions[workerIndex];
        ConstraintBatch batch = Solver.ActiveSet().Batches.get(nextBatchIndex);
        TypeBatch typeBatch = batch.TypeBatches.get(region.TypeBatchIndex);
        TypeProcessor typeProcessor = Solver.TypeProcessors[typeBatch.TypeId];

        int bodiesPerConstraint = typeProcessor.BodiesPerConstraint();
        int[] bodyHandles = new int[bodiesPerConstraint];
        HandyEnumerators.ActiveConstraintDynamicBodyHandleCollector handleAccumulator =
                new HandyEnumerators.ActiveConstraintDynamicBodyHandleCollector(Bodies, bodyHandles);

        if (nextBatchIndex == Solver.FallbackBatchThreshold()) {
            for (int i = region.StartIndexInTypeBatch; i < region.EndIndexInTypeBatch; ++i) {
                if (typeBatch.IndexToHandle.get(i).Value >= 0) {
                    TryToFindBetterBatchForConstraint(compressions, typeBatch, bodyHandles, handleAccumulator, i);
                }
            }
        } else {
            for (int i = region.StartIndexInTypeBatch; i < region.EndIndexInTypeBatch; ++i) {
                TryToFindBetterBatchForConstraint(compressions, typeBatch, bodyHandles, handleAccumulator, i);
            }
        }
    }

    private void ApplyCompression(int sourceBatchIndex, ConstraintBatch sourceBatch, Compression compression) {
        ConstraintLocation constraintLocation = Solver.HandleToConstraint.get(compression.ConstraintHandle.Value);
        TypeProcessor typeProcessor = Solver.TypeProcessors[constraintLocation.TypeId];
        if (sourceBatchIndex == Solver.FallbackBatchThreshold()) {
            int[] dynamicBodyHandles = new int[typeProcessor.BodiesPerConstraint()];
            HandyEnumerators.ActiveConstraintDynamicBodyHandleCollector handleAccumulator =
                    new HandyEnumerators.ActiveConstraintDynamicBodyHandleCollector(Bodies, dynamicBodyHandles);
            Solver.EnumerateConnectedRawBodyReferences(compression.ConstraintHandle, handleAccumulator);
            if (!Solver.batchReferencedHandles.get(compression.TargetBatch).CanFit(dynamicBodyHandles, handleAccumulator.Count)) {
                return;
            }
        }
        typeProcessor.TransferConstraint(
                sourceBatch.GetTypeBatch(constraintLocation.TypeId), nextBatchIndex, constraintLocation.IndexInTypeBatch, Solver, Bodies, compression.TargetBatch);
    }

    /**
     * Incrementally finds and applies a set of compressions to apply to the constraints in the solver's batches.
     * Constraints in higher index batches try to move to lower index batches whenever possible.
     */
    @SuppressWarnings("unchecked")
    public void Compress(BufferPool pool, IThreadDispatcher threadDispatcher, boolean deterministic) {
        int workerCount = threadDispatcher != null ? threadDispatcher.ThreadCount() : 1;
        int constraintCount = Solver.ActiveSet().ConstraintCount();
        if (constraintCount == 0) {
            return;
        }
        int maximumCompressionCount = Math.max(1, Math.round(MaximumCompressionFraction() * constraintCount));
        int targetCandidateCount = Math.max(1, Math.round(TargetCandidateFraction() * constraintCount));

        workerCompressions = new ArrayList[workerCount];
        for (int i = 0; i < workerCount; ++i) {
            workerCompressions[i] = new ArrayList<>(Math.max(8, maximumCompressionCount));
        }

        ConstraintSet activeSet = Solver.ActiveSet();
        assert !activeSet.Batches.isEmpty();
        if (nextBatchIndex >= activeSet.Batches.size()) {
            nextBatchIndex = 0;
            nextTypeBatchIndex = 0;
        }
        int safety = 0;
        while (nextTypeBatchIndex >= activeSet.Batches.get(nextBatchIndex).TypeBatches.size()) {
            ++nextBatchIndex;
            if (nextBatchIndex >= activeSet.Batches.size()) {
                nextBatchIndex = 0;
            }
            nextTypeBatchIndex = 0;
            if (++safety > activeSet.Batches.size() + 1) {
                workerCompressions = null;
                return;
            }
        }

        ConstraintBatch batch = activeSet.Batches.get(nextBatchIndex);
        analysisJobs = new ArrayList<>(64);
        final int targetConstraintsPerJob = 64;
        int totalConstraintsScheduled = 0;
        for (; nextTypeBatchIndex < batch.TypeBatches.size() && totalConstraintsScheduled < targetCandidateCount; ++nextTypeBatchIndex) {
            TypeBatch typeBatch = batch.TypeBatches.get(nextTypeBatchIndex);
            int jobCount = 1 + typeBatch.ConstraintCount / targetConstraintsPerJob;
            int baseConstraintsPerJob = typeBatch.ConstraintCount / jobCount;
            int remainder = typeBatch.ConstraintCount - baseConstraintsPerJob * jobCount;

            int previousEnd = 0;
            for (int j = 0; j < jobCount; ++j) {
                int constraintsInJob = j < remainder ? baseConstraintsPerJob + 1 : baseConstraintsPerJob;
                int start = previousEnd;
                previousEnd += constraintsInJob;
                analysisJobs.add(new AnalysisRegion(nextTypeBatchIndex, start, previousEnd));
            }
            totalConstraintsScheduled += typeBatch.ConstraintCount;
        }

        if (threadDispatcher != null && analysisJobs.size() > 1) {
            analysisJobIndex.set(-1);
            threadDispatcher.DispatchWorkers(this::AnalysisWorker, analysisJobs.size());
        } else {
            for (int i = 0; i < analysisJobs.size(); ++i) {
                DoJob(analysisJobs.get(i), 0);
            }
        }

        ConstraintBatch sourceBatch = activeSet.Batches.get(nextBatchIndex);
        int compressionsApplied = 0;

        if (deterministic) {
            ArrayList<Compression> all = new ArrayList<>();
            for (int i = 0; i < workerCount; ++i) {
                all.addAll(workerCompressions[i]);
            }
            if (!all.isEmpty()) {
                all.sort(Comparator.comparingInt(c -> c.ConstraintHandle.Value));
                for (int i = 0; i < all.size() && i < maximumCompressionCount; ++i) {
                    ApplyCompression(nextBatchIndex, sourceBatch, all.get(i));
                }
            }
        } else {
            for (int i = workerCount - 1; i >= 0 && compressionsApplied < maximumCompressionCount; --i) {
                ArrayList<Compression> list = workerCompressions[i];
                for (int j = list.size() - 1; j >= 0 && compressionsApplied < maximumCompressionCount; --j) {
                    ApplyCompression(nextBatchIndex, sourceBatch, list.get(j));
                    ++compressionsApplied;
                }
            }
        }

        analysisJobs = null;
        workerCompressions = null;
    }

    private static final class Compression {
        ConstraintHandle ConstraintHandle;
        int TargetBatch;

        Compression(ConstraintHandle handle, int targetBatch) {
            this.ConstraintHandle = handle;
            this.TargetBatch = targetBatch;
        }
    }

    private static final class AnalysisRegion {
        int TypeBatchIndex;
        int StartIndexInTypeBatch;
        int EndIndexInTypeBatch;

        AnalysisRegion(int typeBatchIndex, int start, int end) {
            this.TypeBatchIndex = typeBatchIndex;
            this.StartIndexInTypeBatch = start;
            this.EndIndexInTypeBatch = end;
        }
    }
}
