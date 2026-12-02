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
package net.chiretallyn.bepu.physics.constraints;

/**
 * Marks a type as a description of a constraint associated with a particular batch.
 * <p>Source: {@code BepuPhysics/Constraints/IConstraintDescription.cs}</p>
 *
 * @param <TDescription> Type of the description object.
 */
public interface IConstraintDescription<TDescription extends IConstraintDescription<TDescription>> {
    /**
     * Changes the batch-held memory at a given location to match the given description.
     *
     * @param batch       Batch to modify.
     * @param bundleIndex Index of the target constraint's bundle.
     * @param innerIndex  Index of the target constraint within its bundle.
     */
    void ApplyDescription(TypeBatch batch, int bundleIndex, int innerIndex);

    /**
     * Creates a description from the batch-held memory at a given location.
     *
     * @param batch       Batch to read.
     * @param bundleIndex Index of the source constraint's bundle.
     * @param innerIndex  Index of the source constraint within its bundle.
     * @return Description of the constraint.
     */
    TDescription BuildDescription(TypeBatch batch, int bundleIndex, int innerIndex);

    /**
     * Gets the type id of the constraint that this is a description of.
     */
    int ConstraintTypeId();

    /**
     * Gets the type of the type processor which handles described constraints.
     */
    Class<? extends TypeProcessor> TypeProcessorType();

    /**
     * Creates a type processor for this constraint type.
     */
    TypeProcessor CreateTypeProcessor();

    /**
     * Marks a type as a one body constraint description.
     */
    interface IOneBodyConstraintDescription<T extends IOneBodyConstraintDescription<T>> extends IConstraintDescription<T> {
    }

    /**
     * Marks a type as a two body constraint description.
     */
    interface ITwoBodyConstraintDescription<T extends ITwoBodyConstraintDescription<T>> extends IConstraintDescription<T> {
    }

    /**
     * Marks a type as a three body constraint description.
     */
    interface IThreeBodyConstraintDescription<T extends IThreeBodyConstraintDescription<T>> extends IConstraintDescription<T> {
    }

    /**
     * Marks a type as a four body constraint description.
     */
    interface IFourBodyConstraintDescription<T extends IFourBodyConstraintDescription<T>> extends IConstraintDescription<T> {
    }
}
