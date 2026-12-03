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
package net.chiretallyn.bepu.physics.collisiondetection.collisiontasks;

import jdk.incubator.vector.FloatVector;
import jdk.incubator.vector.IntVector;
import net.chiretallyn.bepu.physics.collidables.IShape;
import net.chiretallyn.bepu.physics.collidables.IShapeWide;
import net.chiretallyn.bepu.physics.collidables.Sphere;
import net.chiretallyn.bepu.physics.collisiondetection.*;
import net.chiretallyn.bepu.utilities.BepuSimd;
import net.chiretallyn.bepu.utilities.QuaternionWide;
import net.chiretallyn.bepu.utilities.Vector3Wide;
import net.chiretallyn.bepu.utilities.memory.ValueCodec;

import java.util.List;
import java.util.function.Supplier;

/**
 * Generic SIMD-batched collision task executing any convex-convex {@link IPairTester}.
 * <p>Source: {@code BepuPhysics/CollisionDetection/CollisionTasks/ConvexCollisionTask.cs}</p>
 */
public final class ConvexCollisionTask<
        TShapeA extends IShape, TShapeWideA extends IShapeWide<TShapeA>,
        TShapeB extends IShape, TShapeWideB extends IShapeWide<TShapeB>,
        TManifoldWide extends ConvexContactManifoldWide.IContactManifoldWide>
        extends CollisionTaskRegistry.CollisionTask {

    private final Supplier<TShapeWideA> wideFactoryA;
    private final Supplier<TShapeWideB> wideFactoryB;
    private final IPairTester<TShapeWideA, TShapeWideB, TManifoldWide> tester;
    private final boolean hasFlipMask;
    private final int orientationCount;
    private ConvexCollisionTask(int typeIdA, int typeIdB,
                                Supplier<TShapeWideA> wideFactoryA, Supplier<TShapeWideB> wideFactoryB,
                                IPairTester<TShapeWideA, TShapeWideB, TManifoldWide> tester) {
        this.ShapeTypeIndexA = typeIdA;
        this.ShapeTypeIndexB = typeIdB;
        this.BatchSize = tester.BatchSize();
        this.SubtaskGenerator = false;
        this.wideFactoryA = wideFactoryA;
        this.wideFactoryB = wideFactoryB;
        this.tester = tester;

        if (typeIdA == Sphere.Id && typeIdB == Sphere.Id) {
            this.PairType = CollisionTaskRegistry.CollisionTaskPairType.SpherePair;
            this.hasFlipMask = false;
            this.orientationCount = 0;
        } else if (typeIdA == Sphere.Id) {
            this.PairType = CollisionTaskRegistry.CollisionTaskPairType.SphereIncludingPair;
            this.hasFlipMask = true;
            this.orientationCount = 1;
        } else if (typeIdA == typeIdB) {
            this.PairType = CollisionTaskRegistry.CollisionTaskPairType.FliplessPair;
            this.hasFlipMask = false;
            this.orientationCount = 2;
        } else {
            this.PairType = CollisionTaskRegistry.CollisionTaskPairType.StandardPair;
            this.hasFlipMask = true;
            this.orientationCount = 2;
        }
    }

    public static <TShapeA extends IShape, TShapeWideA extends IShapeWide<TShapeA>,
            TShapeB extends IShape, TShapeWideB extends IShapeWide<TShapeB>,
            TManifoldWide extends ConvexContactManifoldWide.IContactManifoldWide>
    ConvexCollisionTask<TShapeA, TShapeWideA, TShapeB, TShapeWideB, TManifoldWide> create(
            int typeIdA, int typeIdB,
            Supplier<TShapeWideA> wideFactoryA, Supplier<TShapeWideB> wideFactoryB,
            IPairTester<TShapeWideA, TShapeWideB, TManifoldWide> tester) {
        return new ConvexCollisionTask<>(typeIdA, typeIdB, wideFactoryA, wideFactoryB, tester);
    }

    public static <TShapeA extends IShape, TShapeWideA extends IShapeWide<TShapeA>,
            TShapeB extends IShape, TShapeWideB extends IShapeWide<TShapeB>,
            TManifoldWide extends ConvexContactManifoldWide.IContactManifoldWide>
    ConvexCollisionTask<TShapeA, TShapeWideA, TShapeB, TShapeWideB, TManifoldWide> create(
            int typeIdA, int typeIdB,
            ValueCodec<TShapeA> codecA, ValueCodec<TShapeB> codecB,
            Supplier<TShapeWideA> wideFactoryA, Supplier<TShapeWideB> wideFactoryB,
            IPairTester<TShapeWideA, TShapeWideB, TManifoldWide> tester) {
        return new ConvexCollisionTask<>(typeIdA, typeIdB, wideFactoryA, wideFactoryB, tester);
    }

    @Override
    @SuppressWarnings("unchecked")
    public <TCallbacks extends CollisionTaskRegistry.ICollisionCallbacks> void ExecuteBatch(
            List<Object> batch, CollisionBatcher<TCallbacks> batcher) {
        int totalCount = batch.size();
        int lanes = BepuSimd.VECTOR_WIDTH;
        TShapeWideA aWide = wideFactoryA.get();
        TShapeWideB bWide = wideFactoryB.get();
        Vector3Wide offsetB = new Vector3Wide();
        QuaternionWide oriA = new QuaternionWide();
        QuaternionWide oriB = new QuaternionWide();
        float[] specArr = new float[lanes];
        int[] flipArr = new int[lanes];
        ContactManifold.ConvexContactManifold scalarManifold = new ContactManifold.ConvexContactManifold();

        for (int i = 0; i < totalCount; i += lanes) {
            int countInBundle = Math.min(lanes, totalCount - i);
            for (int j = 0; j < countInBundle; ++j) {
                Object raw = batch.get(i + j);
                switch (PairType) {
                    case SpherePair -> {
                        PairTypes.SpherePair p = (PairTypes.SpherePair) raw;
                        aWide.WriteSlot(j, (TShapeA) p.A);
                        bWide.WriteSlot(j, (TShapeB) p.B);
                        offsetB.writeSlot(j, p.OffsetB);
                        specArr[j] = p.SpeculativeMargin;
                    }
                    case SphereIncludingPair -> {
                        PairTypes.SphereIncludingPair p = (PairTypes.SphereIncludingPair) raw;
                        aWide.WriteSlot(j, (TShapeA) p.A);
                        bWide.WriteSlot(j, (TShapeB) p.B);
                        offsetB.writeSlot(j, p.OffsetB);
                        oriB.writeSlot(j, p.OrientationB);
                        specArr[j] = p.SpeculativeMargin;
                        flipArr[j] = p.FlipMask;
                    }
                    case FliplessPair -> {
                        PairTypes.FliplessPair p = (PairTypes.FliplessPair) raw;
                        aWide.WriteSlot(j, (TShapeA) p.A);
                        bWide.WriteSlot(j, (TShapeB) p.B);
                        offsetB.writeSlot(j, p.OffsetB);
                        oriA.writeSlot(j, p.OrientationA);
                        oriB.writeSlot(j, p.OrientationB);
                        specArr[j] = p.SpeculativeMargin;
                    }
                    case StandardPair -> {
                        PairTypes.CollisionPair p = (PairTypes.CollisionPair) raw;
                        aWide.WriteSlot(j, (TShapeA) p.A);
                        bWide.WriteSlot(j, (TShapeB) p.B);
                        offsetB.writeSlot(j, p.OffsetB);
                        oriA.writeSlot(j, p.OrientationA);
                        oriB.writeSlot(j, p.OrientationB);
                        specArr[j] = p.SpeculativeMargin;
                        flipArr[j] = p.FlipMask;
                    }
                    default -> throw new IllegalStateException("Unexpected PairType: " + PairType);
                }
            }
            // Pad inactive lanes with lane 0 to prevent NaN divisions in SIMD math
            for (int j = countInBundle; j < lanes; ++j) {
                specArr[j] = specArr[0];
                flipArr[j] = 0;
            }
            FloatVector specMargin = FloatVector.fromArray(BepuSimd.FLOAT_SPECIES, specArr, 0);
            TManifoldWide manifoldWide;
            if (orientationCount == 2) {
                manifoldWide = tester.Test(aWide, bWide, specMargin, offsetB, oriA, oriB, countInBundle);
            } else if (orientationCount == 1) {
                manifoldWide = tester.Test(aWide, bWide, specMargin, offsetB, oriB, countInBundle);
            } else {
                manifoldWide = tester.Test(aWide, bWide, specMargin, offsetB, countInBundle);
            }
            if (hasFlipMask) {
                IntVector flipMask = IntVector.fromArray(BepuSimd.INT_SPECIES, flipArr, 0);
                manifoldWide.ApplyFlipMask(offsetB, flipMask);
            }
            for (int j = 0; j < countInBundle; ++j) {
                manifoldWide.ReadLane(j, offsetB, scalarManifold);
                PairTypes.ICollisionPair p = (PairTypes.ICollisionPair) batch.get(i + j);
                batcher.ProcessConvexResult(scalarManifold, p.GetContinuation());
            }
        }
    }

    public interface IPairTester<TShapeWideA, TShapeWideB, TManifoldWide extends ConvexContactManifoldWide.IContactManifoldWide> {
        int BatchSize();

        default TManifoldWide Test(TShapeWideA a, TShapeWideB b, FloatVector speculativeMargin,
                                   Vector3Wide offsetB, QuaternionWide orientationA, QuaternionWide orientationB, int pairCount) {
            throw new UnsupportedOperationException();
        }

        default TManifoldWide Test(TShapeWideA a, TShapeWideB b, FloatVector speculativeMargin,
                                   Vector3Wide offsetB, QuaternionWide orientationB, int pairCount) {
            throw new UnsupportedOperationException();
        }

        default TManifoldWide Test(TShapeWideA a, TShapeWideB b, FloatVector speculativeMargin,
                                   Vector3Wide offsetB, int pairCount) {
            throw new UnsupportedOperationException();
        }
    }
}
