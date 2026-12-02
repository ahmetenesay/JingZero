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

import net.chiretallyn.bepu.physics.collidables.CollidableReference;
import net.chiretallyn.bepu.utilities.Vector3;

/**
 * Defines a type capable of filtering sweep candidates and handling sweep results.
 */
public interface ISweepHitHandler {

    /**
     * Checks whether to run a detailed sweep test against a target collidable.
     */
    boolean AllowTest(CollidableReference collidable);

    /**
     * Checks whether to run a detailed sweep test against a target collidable's child.
     */
    boolean AllowTest(CollidableReference collidable, int childIndex);

    /**
     * Called when a sweep test detects a hit with nonzero T value.
     */
    void OnHit(float[] maximumT, float t, Vector3 hitLocation, Vector3 hitNormal, CollidableReference collidable);

    /**
     * Called when a sweep test detects a hit at T = 0, meaning that no location or normal can be computed.
     */
    void OnHitAtZeroT(float[] maximumT, CollidableReference collidable);
}
