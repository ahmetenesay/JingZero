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

import net.chiretallyn.bepu.utilities.collections.HashHelper;

/**
 * Helper diagnostics class for monitoring internal state determinism across runs.
 * Typically used by inserting tests into engine internals.
 * <p>Source: {@code BepuPhysics/InvasiveHashDiagnostics.cs}</p>
 */
public class InvasiveHashDiagnostics {

    /**
     * This is meant as an internal diagnostic utility, so hardcoding some things is totally fine.
     */
    static final int HashTypeCount = 46;
    /**
     * Global diagnostic instance.
     */
    public static InvasiveHashDiagnostics Instance;
    public int CurrentRunIndex;
    public int CurrentHashIndex;
    public int[][][] Hashes;

    /**
     * Initializes the global diagnostics instance for a given number of runs and frames per hash type.
     *
     * @param runCount            Number of runs to record.
     * @param hashCapacityPerType Number of frames per hash type.
     */
    public static void Initialize(int runCount, int hashCapacityPerType) {
        InvasiveHashDiagnostics instance = new InvasiveHashDiagnostics();
        instance.Hashes = new int[runCount][][];
        for (int runIndex = 0; runIndex < runCount; ++runIndex) {
            instance.Hashes[runIndex] = new int[HashTypeCount][];
            for (int hashTypeIndex = 0; hashTypeIndex < HashTypeCount; ++hashTypeIndex) {
                instance.Hashes[runIndex][hashTypeIndex] = new int[hashCapacityPerType];
            }
        }
        Instance = instance;
    }

    public boolean TypeIsActive(HashDiagnosticType hashType) {
        int ordinal = hashType.ordinal();
        return CurrentRunIndex >= 0 && CurrentRunIndex < Hashes.length
                && ordinal >= 0 && ordinal < Hashes[CurrentRunIndex].length
                && CurrentHashIndex >= 0 && CurrentHashIndex < Hashes[CurrentRunIndex][ordinal].length;
    }

    public void MoveToNextRun() {
        ++CurrentRunIndex;
        CurrentHashIndex = 0;
    }

    public boolean MoveToNextHashFrame() {
        if (CurrentRunIndex >= Hashes.length) {
            return false;
        }
        if (CurrentHashIndex < 0) {
            throw new IllegalArgumentException("Invalid hash index: " + CurrentHashIndex);
        }
        boolean anyFailed = false;
        HashDiagnosticType[] types = HashDiagnosticType.values();
        for (int hashTypeIndex = 0; hashTypeIndex < Hashes[CurrentRunIndex].length; ++hashTypeIndex) {
            if (CurrentHashIndex >= Hashes[CurrentRunIndex][hashTypeIndex].length) {
                continue;
            }
            for (int previousRunIndex = 0; previousRunIndex < CurrentRunIndex; ++previousRunIndex) {
                if (Hashes[CurrentRunIndex][hashTypeIndex][CurrentHashIndex] != Hashes[previousRunIndex][hashTypeIndex][CurrentHashIndex]) {
                    System.err.println("Hash failure on " + types[hashTypeIndex] + " frame " + CurrentHashIndex
                            + ", current run " + CurrentRunIndex + " vs previous " + previousRunIndex + ": "
                            + Hashes[CurrentRunIndex][hashTypeIndex][CurrentHashIndex] + " vs "
                            + Hashes[previousRunIndex][hashTypeIndex][CurrentHashIndex] + ".");
                    anyFailed = true;
                }
            }
        }
        ++CurrentHashIndex;
        return !anyFailed;
    }

    public int GetHashForType(HashDiagnosticType hashType) {
        return Hashes[CurrentRunIndex][hashType.ordinal()][CurrentHashIndex];
    }

    public void SetHashForType(HashDiagnosticType hashType, int value) {
        Hashes[CurrentRunIndex][hashType.ordinal()][CurrentHashIndex] = value;
    }

    public int ContributeToHash(int hash, int value) {
        return HashHelper.Rehash(hash ^ value);
    }

    public int ContributeToHash(int hash, float value) {
        return HashHelper.Rehash(hash ^ Float.floatToRawIntBits(value));
    }

    public void ContributeToHash(HashDiagnosticType hashType, int value) {
        int ordinal = hashType.ordinal();
        int current = Hashes[CurrentRunIndex][ordinal][CurrentHashIndex];
        Hashes[CurrentRunIndex][ordinal][CurrentHashIndex] = HashHelper.Rehash(current ^ value);
    }

    public void ContributeToHash(HashDiagnosticType hashType, float value) {
        ContributeToHash(hashType, Float.floatToRawIntBits(value));
    }

    /**
     * Hardcoded hash types used by invasive hash diagnostics.
     */
    public enum HashDiagnosticType {
        AwakeBodyStates0,
        AwakeBodyStates1,
        AwakeBodyStates2,
        AwakeBodyStates3,
        AwakeBodyStates4,
        AwakeBodyStates5,
        AwakeBodyStates6,
        AwakeBodyStates7,
        AwakeBodyStates8,
        AwakeBodyStates9,
        AwakeBodyStates10,
        AwakeBodyCollidableStates0,
        AwakeBodyCollidableStates1,
        AwakeBodyCollidableStates2,
        AwakeBodyCollidableStates3,
        AwakeBodyCollidableStates4,
        AwakeBodyCollidableStates5,
        AwakeBodyCollidableStates6,
        AwakeBodyCollidableStates7,
        AwakeBodyCollidableStates8,
        AwakeBodyCollidableStates9,
        AwakeBodyCollidableStates10,
        AddSleepingToActiveForFallback,
        SolverBodyReferenceBeforeCollisionDetection,
        SolverBodyReferenceBeforePreflush,
        SolverBodyReferenceAfterPreflushPhase1,
        SolverBodyReferenceAfterPreflushPhase2,
        SolverBodyReferenceAfterPreflushPhase3,
        SolverBodyReferenceAfterPreflush,
        SolverBodyReferenceBeforeSolver,
        SolverBodyReferenceAfterSolver,
        SolverBodyReferenceAtEnd,
        DeterministicConstraintAdd,
        AddToSimulationSpeculative,
        AddToSimulationSpeculativeFallbackSolverReferences,
        EnqueueStaleRemoval,
        RemoveConstraintsFromFallbackBatchReferencedHandles,
        RemoveConstraintsFromBatchReferencedHandles,
        RemoveConstraintsFromBodyLists,
        RemoveConstraintsFromTypeBatch,
        ReturnConstraintHandles,
        PreflushJobs,
        AllocateInTypeBatchForFallback,
        AllocateInTypeBatchForFallbackProbes,
        AllocateInBatch,
        TypeProcessorRemove
    }
}
