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

/**
 * Reference to a constraint's memory location in the solver.
 * <p>Source: {@code BepuPhysics/ConstraintReference.cs}</p>
 */
public final class ConstraintReference {
    /**
     * Type batch holding the constraint.
     */
    public TypeBatch TypeBatch;
    /**
     * Index in the type batch where the constraint is allocated.
     */
    public int IndexInTypeBatch;

    public ConstraintReference() {
    }

    /**
     * Creates a new constraint reference from a constraint memory location.
     *
     * @param typeBatch        Type batch where the constraint lives.
     * @param indexInTypeBatch Index in the type batch where the constraint is allocated.
     */
    public ConstraintReference(TypeBatch typeBatch, int indexInTypeBatch) {
        this.TypeBatch = typeBatch;
        this.IndexInTypeBatch = indexInTypeBatch;
    }

    /**
     * Gets a reference to the type batch holding the constraint.
     */
    public TypeBatch TypeBatch() {
        return TypeBatch;
    }

    public int IndexInTypeBatch() {
        return IndexInTypeBatch;
    }
}
