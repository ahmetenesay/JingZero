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
import net.chiretallyn.bepu.utilities.memory.Buffer;
import net.chiretallyn.bepu.utilities.memory.BufferPool;
import net.chiretallyn.bepu.utilities.memory.UnmanagedCodec;

/**
 * Convenience collection that stores extra properties about bodies and statics, indexed by the body or static handle.
 * <p>Source: {@code BepuPhysics/CollidableProperty.cs}</p>
 *
 * @param <T> Type of the data to store.
 */
public class CollidableProperty<T> implements AutoCloseable {
    private final UnmanagedCodec<T> codec;
    private Simulation simulation;
    private BufferPool pool;
    private Buffer<T> bodyData;
    private Buffer<T> staticData;

    /**
     * Constructs a new collection to store handle-aligned body properties. Assumes {@link #Initialize(Simulation)} will be called later.
     *
     * @param codec Unmanaged codec for {@code T}.
     * @param pool  Pool from which to pull internal resources. If null, uses the later Initialize-provided Bodies pool.
     */
    public CollidableProperty(UnmanagedCodec<T> codec, BufferPool pool) {
        this.codec = codec;
        this.pool = pool;
        this.bodyData = new Buffer<>(codec);
        this.staticData = new Buffer<>(codec);
    }

    /**
     * Constructs a new collection to store handle-aligned body properties using the simulation's pool upon initialization.
     *
     * @param codec Unmanaged codec for {@code T}.
     */
    public CollidableProperty(UnmanagedCodec<T> codec) {
        this(codec, null);
    }

    /**
     * Constructs a new collection to store handle-aligned body and static properties.
     *
     * @param simulation Simulation to track.
     * @param codec      Unmanaged codec for {@code T}.
     * @param pool       Pool from which to pull internal resources. If null, uses the Simulation pool.
     */
    public CollidableProperty(Simulation simulation, UnmanagedCodec<T> codec, BufferPool pool) {
        this.simulation = simulation;
        this.codec = codec;
        this.pool = pool == null ? simulation.BufferPool : pool;
        this.bodyData = this.pool.TakeAtLeast(codec, simulation.Bodies.HandleToLocation.Length());
        this.staticData = this.pool.TakeAtLeast(codec, simulation.Statics.HandleToIndex.Length());
    }

    /**
     * Initializes the property collection if the Simulation-less constructor was used.
     *
     * @param simulation Simulation whose bodies and statics will be tracked.
     */
    public void Initialize(Simulation simulation) {
        if (this.simulation != null) {
            throw new IllegalStateException("Initialize should only be used on a collection which was constructed without defining the Simulation.");
        }
        this.simulation = simulation;
        if (pool == null) {
            pool = simulation.Bodies.Pool;
        }
        bodyData = pool.TakeAtLeast(codec, simulation.Bodies.HandleToLocation.Length());
        staticData = pool.TakeAtLeast(codec, simulation.Statics.HandleToIndex.Length());
    }

    /**
     * Gets the properties associated with a body's handle.
     */
    public T get(BodyHandle bodyHandle) {
        assert simulation.Bodies.BodyExists(bodyHandle);
        return bodyData.get(bodyHandle.Value);
    }

    /**
     * Sets the properties associated with a body's handle.
     */
    public void set(BodyHandle bodyHandle, T value) {
        assert simulation.Bodies.BodyExists(bodyHandle);
        bodyData.set(bodyHandle.Value, value);
    }

    /**
     * Gets the properties associated with a static's handle.
     */
    public T get(StaticHandle staticHandle) {
        assert simulation.Statics.StaticExists(staticHandle);
        return staticData.get(staticHandle.Value);
    }

    /**
     * Sets the properties associated with a static's handle.
     */
    public void set(StaticHandle staticHandle, T value) {
        assert simulation.Statics.StaticExists(staticHandle);
        staticData.set(staticHandle.Value, value);
    }

    /**
     * Gets the properties associated with a collidable.
     */
    public T get(CollidableReference collidable) {
        if (collidable.Mobility() == CollidableReference.CollidableMobility.Static) {
            return get(collidable.StaticHandle());
        }
        return get(collidable.BodyHandle());
    }

    /**
     * Sets the properties associated with a collidable.
     */
    public void set(CollidableReference collidable, T value) {
        if (collidable.Mobility() == CollidableReference.CollidableMobility.Static) {
            set(collidable.StaticHandle(), value);
        } else {
            set(collidable.BodyHandle(), value);
        }
    }

    /**
     * Ensures there is space for a given body handle and stores the value.
     */
    public void Allocate(BodyHandle bodyHandle, T value) {
        assert simulation.Bodies.BodyExists(bodyHandle) : "The body handle should have been allocated in the bodies set before any attempt to create a property for it.";
        if (bodyHandle.Value >= bodyData.Length()) {
            int highest = simulation.Bodies.HandlePool.HighestPossiblyClaimedId() + 1;
            int targetCount = BufferPool.GetCapacityForCount(codec, highest);
            bodyData = pool.ResizeToAtLeast(bodyData, targetCount, Math.min(highest, bodyData.Length()));
        }
        bodyData.set(bodyHandle.Value, value);
    }

    /**
     * Ensures there is space for a given body handle.
     */
    public void Allocate(BodyHandle bodyHandle) {
        assert simulation.Bodies.BodyExists(bodyHandle);
        if (bodyHandle.Value >= bodyData.Length()) {
            int highest = simulation.Bodies.HandlePool.HighestPossiblyClaimedId() + 1;
            int targetCount = BufferPool.GetCapacityForCount(codec, highest);
            bodyData = pool.ResizeToAtLeast(bodyData, targetCount, Math.min(highest, bodyData.Length()));
        }
    }

    /**
     * Ensures there is space for a given static handle and stores the value.
     */
    public void Allocate(StaticHandle handle, T value) {
        assert simulation.Statics.StaticExists(handle) : "The static handle should have been allocated in the statics set before any attempt to create a property for it.";
        if (handle.Value >= staticData.Length()) {
            int highest = simulation.Statics.HandlePool.HighestPossiblyClaimedId() + 1;
            int targetCount = BufferPool.GetCapacityForCount(codec, highest);
            staticData = pool.ResizeToAtLeast(staticData, targetCount, Math.min(highest, staticData.Length()));
        }
        staticData.set(handle.Value, value);
    }

    /**
     * Ensures there is space for a given static handle.
     */
    public void Allocate(StaticHandle handle) {
        assert simulation.Statics.StaticExists(handle);
        if (handle.Value >= staticData.Length()) {
            int highest = simulation.Statics.HandlePool.HighestPossiblyClaimedId() + 1;
            int targetCount = BufferPool.GetCapacityForCount(codec, highest);
            staticData = pool.ResizeToAtLeast(staticData, targetCount, Math.min(highest, staticData.Length()));
        }
    }

    /**
     * Ensures there is space for a given collidable reference and stores the value.
     */
    public void Allocate(CollidableReference collidableReference, T value) {
        if (collidableReference.Mobility() == CollidableReference.CollidableMobility.Static) {
            Allocate(collidableReference.StaticHandle(), value);
        } else {
            Allocate(collidableReference.BodyHandle(), value);
        }
    }

    /**
     * Ensures that the internal structures have at least the given capacity for bodies.
     */
    public void EnsureBodyCapacity(int capacity) {
        int highest = simulation.Bodies.HandlePool.HighestPossiblyClaimedId() + 1;
        int targetCount = BufferPool.GetCapacityForCount(codec, Math.max(highest, capacity));
        if (targetCount > bodyData.Length()) {
            bodyData = pool.ResizeToAtLeast(bodyData, targetCount, Math.min(bodyData.Length(), highest));
        }
    }

    /**
     * Ensures that the internal structures have at least the given capacity for statics.
     */
    public void EnsureStaticCapacity(int capacity) {
        int highest = simulation.Statics.HandlePool.HighestPossiblyClaimedId() + 1;
        int targetCount = BufferPool.GetCapacityForCount(codec, Math.max(highest, capacity));
        if (targetCount > staticData.Length()) {
            staticData = pool.ResizeToAtLeast(staticData, targetCount, Math.min(staticData.Length(), highest));
        }
    }

    /**
     * Compacts the memory used by the collection for bodies to a safe minimum based on the Bodies collection.
     */
    public void CompactBodies() {
        int highest = simulation.Bodies.HandlePool.HighestPossiblyClaimedId() + 1;
        int targetCount = BufferPool.GetCapacityForCount(codec, highest);
        if (targetCount < bodyData.Length()) {
            bodyData = pool.ResizeToAtLeast(bodyData, targetCount, highest);
        }
    }

    /**
     * Compacts the memory used by the collection for statics to a safe minimum based on the Statics collection.
     */
    public void CompactStatics() {
        int highest = simulation.Statics.HandlePool.HighestPossiblyClaimedId() + 1;
        int targetCount = BufferPool.GetCapacityForCount(codec, highest);
        if (targetCount < staticData.Length()) {
            staticData = pool.ResizeToAtLeast(staticData, targetCount, highest);
        }
    }

    /**
     * Returns all held resources.
     */
    public void Dispose() {
        if (pool != null) {
            if (bodyData != null && bodyData.Allocated()) {
                pool.Return(bodyData);
                bodyData = new Buffer<>(codec);
            }
            if (staticData != null && staticData.Allocated()) {
                pool.Return(staticData);
                staticData = new Buffer<>(codec);
            }
        }
    }

    @Override
    public void close() {
        Dispose();
    }
}
