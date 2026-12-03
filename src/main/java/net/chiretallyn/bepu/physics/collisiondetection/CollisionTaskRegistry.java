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

import java.util.Arrays;
import java.util.List;

/**
 * Registry of collision tasks used to handle various shape pair types.
 * <p>Source: {@code BepuPhysics/CollisionDetection/CollisionTaskRegistry.cs}</p>
 */
public final class CollisionTaskRegistry {

    CollisionTask[] tasks;
    private CollisionTaskReference[][] topLevelMatrix;
    private int count;

    public CollisionTaskRegistry() {
        this(9);
    }

    public CollisionTaskRegistry(int initialShapeCount) {
        resizeMatrix(initialShapeCount);
    }

    public CollisionTask get(int taskIndex) {
        return tasks[taskIndex];
    }

    public int TaskCount() {
        return count;
    }

    private void resizeMatrix(int newSize) {
        int oldSize = topLevelMatrix != null ? topLevelMatrix.length : 0;
        topLevelMatrix = topLevelMatrix == null
                ? new CollisionTaskReference[newSize][]
                : Arrays.copyOf(topLevelMatrix, newSize);
        for (int i = 0; i < newSize; ++i) {
            if (topLevelMatrix[i] == null) {
                topLevelMatrix[i] = new CollisionTaskReference[newSize];
                for (int j = 0; j < newSize; ++j) {
                    topLevelMatrix[i][j] = new CollisionTaskReference();
                }
            } else {
                topLevelMatrix[i] = Arrays.copyOf(topLevelMatrix[i], newSize);
                for (int j = oldSize; j < newSize; ++j) {
                    topLevelMatrix[i][j] = new CollisionTaskReference();
                }
            }
        }
    }

    /**
     * Registers a collision task. Subtask generators are placed before non-generators so a single flush pass suffices.
     */
    public int Register(CollisionTask task) {
        int index = task.SubtaskGenerator ? 0 : count;
        int newCount = count + 1;
        if (tasks == null || newCount > tasks.length) {
            tasks = tasks == null ? new CollisionTask[newCount] : Arrays.copyOf(tasks, newCount);
        }
        if (index < count) {
            System.arraycopy(tasks, index, tasks, index + 1, count - index);
            for (CollisionTaskReference[] row : topLevelMatrix) {
                for (CollisionTaskReference ref : row) {
                    if (ref.TaskIndex >= index) {
                        ++ref.TaskIndex;
                    }
                }
            }
        }
        tasks[index] = task;
        count = newCount;

        int a = task.ShapeTypeIndexA;
        int b = task.ShapeTypeIndexB;
        int highest = Math.max(a, b);
        if (highest >= 0) {
            if (highest >= topLevelMatrix.length) {
                resizeMatrix(highest + 1);
            }
            CollisionTaskReference info = new CollisionTaskReference();
            info.TaskIndex = index;
            info.BatchSize = task.BatchSize;
            info.ExpectedFirstTypeId = task.ShapeTypeIndexA;
            info.PairType = task.PairType;
            topLevelMatrix[a][b] = info;
            if (a != b) {
                CollisionTaskReference symmetric = new CollisionTaskReference();
                symmetric.TaskIndex = index;
                symmetric.BatchSize = task.BatchSize;
                symmetric.ExpectedFirstTypeId = task.ShapeTypeIndexA;
                symmetric.PairType = task.PairType;
                topLevelMatrix[b][a] = symmetric;
            }
        }
        return index;
    }

    public CollisionTaskReference GetTaskReference(int topLevelTypeA, int topLevelTypeB) {
        if (topLevelTypeA < 0 || topLevelTypeB < 0 || topLevelTypeA >= topLevelMatrix.length || topLevelTypeB >= topLevelMatrix[topLevelTypeA].length) {
            return new CollisionTaskReference();
        }
        return topLevelMatrix[topLevelTypeA][topLevelTypeB];
    }

    /**
     * Describes the data requirements for a collision pair type in a {@link CollisionBatcher}.
     */
    public enum CollisionTaskPairType {
        StandardPair,
        FliplessPair,
        SpherePair,
        SphereIncludingPair,
        BoundsTestedPair
    }

    /**
     * Callbacks invoked by a {@link CollisionBatcher}.
     */
    public interface ICollisionCallbacks {
        void OnPairCompleted(int pairId, ContactManifold.IContactManifold manifold);

        void OnChildPairCompleted(int pairId, int childA, int childB, ContactManifold.ConvexContactManifold manifold);

        boolean AllowCollisionTesting(int pairId, int childA, int childB);
    }

    /**
     * Metadata about a collision task.
     */
    public static final class CollisionTaskReference {
        public int TaskIndex = -1;
        public int BatchSize;
        public int ExpectedFirstTypeId;
        public CollisionTaskPairType PairType = CollisionTaskPairType.StandardPair;
    }

    /**
     * Parent type of tasks which handle collision tests between batches of shapes of a particular type.
     */
    public static abstract class CollisionTask {
        public int BatchSize;
        public int ShapeTypeIndexA = -1;
        public int ShapeTypeIndexB = -1;
        public boolean SubtaskGenerator;
        public CollisionTaskPairType PairType = CollisionTaskPairType.StandardPair;

        public abstract <TCallbacks extends ICollisionCallbacks> void ExecuteBatch(
                List<Object> batch, CollisionBatcher<TCallbacks> batcher);
    }
}
