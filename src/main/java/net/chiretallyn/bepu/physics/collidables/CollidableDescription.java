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
package net.chiretallyn.bepu.physics.collidables;

import net.chiretallyn.bepu.physics.collidables.Collidable.ContinuousDetection;

/**
 * Describes a collidable and how it should handle continuous collision detection.
 */
public final class CollidableDescription {

    /**
     * Shape of the collidable.
     */
    public TypedIndex Shape;
    /**
     * Continuous collision detection settings used by the collidable.
     */
    public ContinuousDetection Continuity;
    /**
     * Lower bound on the value of the speculative margin used by the collidable.
     */
    public float MinimumSpeculativeMargin;
    /**
     * Upper bound on the value of the speculative margin used by the collidable.
     */
    public float MaximumSpeculativeMargin;

    public CollidableDescription() {
        this.Shape = TypedIndex.DEFAULT;
        this.Continuity = ContinuousDetection.Discrete();
        this.MinimumSpeculativeMargin = 0f;
        this.MaximumSpeculativeMargin = Float.MAX_VALUE;
    }

    public CollidableDescription(TypedIndex shape, float minimumSpeculativeMargin, float maximumSpeculativeMargin, ContinuousDetection continuity) {
        this.Shape = shape;
        this.MinimumSpeculativeMargin = minimumSpeculativeMargin;
        this.MaximumSpeculativeMargin = maximumSpeculativeMargin;
        this.Continuity = continuity;
    }

    public CollidableDescription(TypedIndex shape, float minimumSpeculativeMargin, float maximumSpeculativeMargin) {
        this(shape, minimumSpeculativeMargin, maximumSpeculativeMargin, ContinuousDetection.Discrete());
    }

    public CollidableDescription(TypedIndex shape, float maximumSpeculativeMargin, ContinuousDetection continuity) {
        this(shape, 0f, maximumSpeculativeMargin, continuity);
    }

    public CollidableDescription(TypedIndex shape, ContinuousDetection continuity) {
        this(shape, 0f, Float.MAX_VALUE, continuity);
    }

    public CollidableDescription(TypedIndex shape) {
        this(shape, 0f, Float.MAX_VALUE, ContinuousDetection.Passive());
    }

    public CollidableDescription(TypedIndex shape, float maximumSpeculativeMargin) {
        this(shape, 0f, maximumSpeculativeMargin, ContinuousDetection.Discrete());
    }

    public CollidableDescription copy() {
        return new CollidableDescription(Shape, MinimumSpeculativeMargin, MaximumSpeculativeMargin, Continuity);
    }
}
