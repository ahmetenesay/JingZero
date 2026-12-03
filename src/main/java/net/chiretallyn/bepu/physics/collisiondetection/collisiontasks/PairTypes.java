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

import net.chiretallyn.bepu.physics.collidables.Sphere;
import net.chiretallyn.bepu.physics.collisiondetection.CollisionBatcherContinuations;
import net.chiretallyn.bepu.physics.collisiondetection.CollisionTaskRegistry;
import net.chiretallyn.bepu.utilities.Quaternion;
import net.chiretallyn.bepu.utilities.Vector3;

/**
 * Scalar pair structs buffered by {@link net.chiretallyn.bepu.physics.collisiondetection.CollisionBatcher}.
 * <p>Source: {@code BepuPhysics/CollisionDetection/CollisionTasks/PairTypes.cs}</p>
 */
public final class PairTypes {
    private PairTypes() {
    }

    public interface ICollisionPair {
        CollisionTaskRegistry.CollisionTaskPairType PairType();

        CollisionBatcherContinuations.PairContinuation GetContinuation();
    }

    public static final class CollisionPair implements ICollisionPair {
        public Object A;
        public Object B;
        public int FlipMask;
        public Vector3 OffsetB = Vector3.Zero();
        public Quaternion OrientationA = Quaternion.Identity();
        public Quaternion OrientationB = Quaternion.Identity();
        public float SpeculativeMargin;
        public CollisionBatcherContinuations.PairContinuation Continuation;

        @Override
        public CollisionTaskRegistry.CollisionTaskPairType PairType() {
            return CollisionTaskRegistry.CollisionTaskPairType.StandardPair;
        }

        @Override
        public CollisionBatcherContinuations.PairContinuation GetContinuation() {
            return Continuation;
        }
    }

    public static final class FliplessPair implements ICollisionPair {
        public Object A;
        public Object B;
        public Vector3 OffsetB = Vector3.Zero();
        public Quaternion OrientationA = Quaternion.Identity();
        public Quaternion OrientationB = Quaternion.Identity();
        public float SpeculativeMargin;
        public CollisionBatcherContinuations.PairContinuation Continuation;

        @Override
        public CollisionTaskRegistry.CollisionTaskPairType PairType() {
            return CollisionTaskRegistry.CollisionTaskPairType.FliplessPair;
        }

        @Override
        public CollisionBatcherContinuations.PairContinuation GetContinuation() {
            return Continuation;
        }
    }

    public static final class SpherePair implements ICollisionPair {
        public Sphere A;
        public Sphere B;
        public Vector3 OffsetB = Vector3.Zero();
        public float SpeculativeMargin;
        public CollisionBatcherContinuations.PairContinuation Continuation;

        @Override
        public CollisionTaskRegistry.CollisionTaskPairType PairType() {
            return CollisionTaskRegistry.CollisionTaskPairType.SpherePair;
        }

        @Override
        public CollisionBatcherContinuations.PairContinuation GetContinuation() {
            return Continuation;
        }
    }

    public static final class SphereIncludingPair implements ICollisionPair {
        public Sphere A;
        public Object B;
        public int FlipMask;
        public Vector3 OffsetB = Vector3.Zero();
        public Quaternion OrientationB = Quaternion.Identity();
        public float SpeculativeMargin;
        public CollisionBatcherContinuations.PairContinuation Continuation;

        @Override
        public CollisionTaskRegistry.CollisionTaskPairType PairType() {
            return CollisionTaskRegistry.CollisionTaskPairType.SphereIncludingPair;
        }

        @Override
        public CollisionBatcherContinuations.PairContinuation GetContinuation() {
            return Continuation;
        }
    }

    public static final class BoundsTestedPair implements ICollisionPair {
        public Object A;
        public Object B;
        public int FlipMask;
        public Vector3 OffsetB = Vector3.Zero();
        public Quaternion OrientationA = Quaternion.Identity();
        public Quaternion OrientationB = Quaternion.Identity();
        public Vector3 RelativeLinearVelocityA = Vector3.Zero();
        public Vector3 AngularVelocityA = Vector3.Zero();
        public Vector3 AngularVelocityB = Vector3.Zero();
        public float MaximumExpansion;
        public float SpeculativeMargin;
        public CollisionBatcherContinuations.PairContinuation Continuation;

        @Override
        public CollisionTaskRegistry.CollisionTaskPairType PairType() {
            return CollisionTaskRegistry.CollisionTaskPairType.BoundsTestedPair;
        }

        @Override
        public CollisionBatcherContinuations.PairContinuation GetContinuation() {
            return Continuation;
        }
    }
}
