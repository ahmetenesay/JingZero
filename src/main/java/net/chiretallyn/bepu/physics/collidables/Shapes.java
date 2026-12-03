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

import net.chiretallyn.bepu.physics.RigidPose;
import net.chiretallyn.bepu.utilities.BoundingBox;
import net.chiretallyn.bepu.utilities.Quaternion;
import net.chiretallyn.bepu.utilities.Vector3;
import net.chiretallyn.bepu.utilities.memory.BufferPool;

import java.util.Arrays;

/**
 * Collection of typed {@link ShapeBatch} instances owned by a simulation ({@code Shapes.cs}).
 */
public final class Shapes {

    private final BufferPool pool;
    public int InitialCapacityPerTypeBatch;
    private ShapeBatch[] batches;
    private int registeredTypeSpan;

    public Shapes(BufferPool pool, int initialCapacityPerTypeBatch) {
        this.InitialCapacityPerTypeBatch = initialCapacityPerTypeBatch;
        this.batches = new ShapeBatch[16];
        this.pool = pool;
    }

    public int RegisteredTypeSpan() {
        return registeredTypeSpan;
    }

    public ShapeBatch get(int typeIndex) {
        return batches[typeIndex];
    }

    /**
     * Computes a bounding box for a single shape.
     */
    public void UpdateBounds(RigidPose pose, TypedIndex shapeIndex, BoundingBox bounds) {
        batches[shapeIndex.Type()].ComputeBounds(shapeIndex.Index(), pose, bounds.Min, bounds.Max);
    }

    /**
     * Computes and returns a new bounding box for a single shape.
     */
    public BoundingBox UpdateBounds(RigidPose pose, TypedIndex shapeIndex) {
        BoundingBox bounds = new BoundingBox();
        UpdateBounds(pose, shapeIndex, bounds);
        return bounds;
    }

    /**
     * Computes a bounding box for a single shape given position and orientation.
     */
    public void UpdateBounds(Vector3 position, Quaternion orientation, TypedIndex shapeIndex, BoundingBox bounds) {
        batches[shapeIndex.Type()].ComputeBounds(shapeIndex.Index(), position, orientation, bounds.Min, bounds.Max);
    }

    /**
     * Retrieves a typed shape instance by type id and shape index.
     */
    @SuppressWarnings("unchecked")
    public <TShape extends IShape> TShape GetShape(int typeId, int shapeIndex) {
        return ((ShapeBatch.TypedShapeBatch<TShape>) batches[typeId]).get(shapeIndex);
    }

    /**
     * Retrieves a typed shape instance by {@link TypedIndex}.
     */
    public <TShape extends IShape> TShape GetShape(TypedIndex shapeIndex) {
        return GetShape(shapeIndex.Type(), shapeIndex.Index());
    }

    /**
     * Adds a shape to the collection and returns its {@link TypedIndex}.
     */
    @SuppressWarnings("unchecked")
    public <TShape extends IShape> TypedIndex Add(TShape shape) {
        int typeId = shape.TypeId();
        if (registeredTypeSpan <= typeId) {
            registeredTypeSpan = typeId + 1;
            if (batches.length <= typeId) {
                batches = Arrays.copyOf(batches, typeId + 1);
            }
        }
        if (batches[typeId] == null) {
            batches[typeId] = shape.CreateShapeBatch(pool, InitialCapacityPerTypeBatch, this);
        }
        ShapeBatch.TypedShapeBatch<TShape> batch = (ShapeBatch.TypedShapeBatch<TShape>) batches[typeId];
        int index = batch.Add(shape);
        return new TypedIndex(typeId, index);
    }

    /**
     * Removes a shape and any existing children from the shapes collection and returns their resources to {@code pool}.
     */
    public void RecursivelyRemoveAndDispose(TypedIndex shapeIndex, BufferPool pool) {
        if (shapeIndex != null && shapeIndex.Exists()) {
            batches[shapeIndex.Type()].RecursivelyRemoveAndDispose(shapeIndex.Index(), this, pool);
        }
    }

    /**
     * Removes a shape and returns its resources to {@code pool} without removing children.
     */
    public void RemoveAndDispose(TypedIndex shapeIndex, BufferPool pool) {
        if (shapeIndex != null && shapeIndex.Exists()) {
            batches[shapeIndex.Type()].RemoveAndDispose(shapeIndex.Index(), pool);
        }
    }

    /**
     * Removes a shape without removing its children or disposing resources.
     */
    public void Remove(TypedIndex shapeIndex) {
        if (shapeIndex != null && shapeIndex.Exists()) {
            batches[shapeIndex.Type()].Remove(shapeIndex.Index());
        }
    }

    /**
     * Clears all shapes from existing batches without releasing memory.
     */
    public void Clear() {
        for (int i = 0; i < registeredTypeSpan; ++i) {
            if (batches[i] != null) batches[i].Clear();
        }
    }

    /**
     * Ensures a minimum capacity for all existing shape batches.
     */
    public void EnsureBatchCapacities(int shapeCapacity) {
        for (int i = 0; i < registeredTypeSpan; ++i) {
            if (batches[i] != null) batches[i].EnsureCapacity(shapeCapacity);
        }
    }

    /**
     * Resizes all existing batches for a target capacity.
     */
    public void ResizeBatches(int shapeCapacity) {
        for (int i = 0; i < registeredTypeSpan; ++i) {
            if (batches[i] != null) batches[i].Resize(shapeCapacity);
        }
    }

    /**
     * Releases all memory from existing batches.
     */
    public void Dispose() {
        for (int i = 0; i < registeredTypeSpan; ++i) {
            if (batches[i] != null) batches[i].Dispose();
        }
    }
}
