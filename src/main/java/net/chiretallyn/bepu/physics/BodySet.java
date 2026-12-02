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

import net.chiretallyn.bepu.physics.collidables.Collidable;
import net.chiretallyn.bepu.utilities.MathChecker;
import net.chiretallyn.bepu.utilities.collections.QuickList;
import net.chiretallyn.bepu.utilities.memory.Buffer;
import net.chiretallyn.bepu.utilities.memory.BufferPool;
import net.chiretallyn.bepu.utilities.memory.UnmanagedCodec;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.Arrays;

/**
 * Stores a group of bodies - either the set of active bodies, or the bodies involved in an inactive simulation island.
 * <p>Source: {@code BepuPhysics/BodySet.cs}</p>
 */
public final class BodySet {

    /**
     * Remaps a body index to its handle.
     */
    public Buffer<BodyHandle> IndexToHandle = new Buffer<>(BodyHandle.CODEC);
    /**
     * Stores all data involved in solving constraints for a body, including pose, velocity, and inertia.
     */
    public Buffer<BodyProperties.BodyDynamics> DynamicsState = new Buffer<>(BodyProperties.BodyDynamics.CODEC);
    /**
     * The collidables owned by each body in the set. Speculative margins, continuity settings, and shape indices can be changed directly.
     * Shape indices cannot transition between pointing at a shape and pointing at nothing or vice versa without notifying the broad phase.
     */
    public Buffer<Collidable> Collidables = new Buffer<>(Collidable.CODEC);
    /**
     * Activity states of bodies in the set.
     */
    public Buffer<BodyProperties.BodyActivity> Activity = new Buffer<>(BodyProperties.BodyActivity.CODEC);
    /**
     * List of constraints associated with each body in the set.
     */
    @SuppressWarnings("unchecked")
    public QuickList<BodyConstraintReference>[] Constraints = new QuickList[0];
    /**
     * Number of bodies currently stored in this set.
     */
    public int Count;

    /**
     * Creates an unallocated empty body set.
     */
    public BodySet() {
    }

    /**
     * Creates a body set with the given initial capacity.
     *
     * @param initialCapacity Initial capacity of the body set.
     * @param pool            Pool to allocate off-heap buffers from.
     */
    public BodySet(int initialCapacity, BufferPool pool) {
        InternalResize(Math.max(1, initialCapacity), pool);
    }

    /**
     * Gets whether this instance is backed by allocated memory.
     */
    public boolean Allocated() {
        return IndexToHandle != null && IndexToHandle.Allocated();
    }

    int Add(BodyDescription bodyDescription, BodyHandle handle, int minimumConstraintCapacity, BufferPool pool) {
        int index = Count;
        if (index == IndexToHandle.Length()) {
            InternalResize(Math.max(1, IndexToHandle.Length() * 2), pool);
        }
        ++Count;
        IndexToHandle.set(index, handle);
        // Collidable's broad phase index is left unset. The Bodies collection is responsible for attaching that data.
        Constraints[index] = new QuickList<>(BodyConstraintReference.CODEC, Math.max(1, minimumConstraintCapacity), pool);
        ApplyDescriptionByIndex(index, bodyDescription);
        return index;
    }

    boolean RemoveAt(int bodyIndex, RemoveResult out) {
        out.Handle = IndexToHandle.get(bodyIndex);
        // Move the last body into the removed slot.
        --Count;
        boolean bodyMoved = bodyIndex < Count;
        if (bodyMoved) {
            out.MovedBodyIndex = Count;
            // Copy the memory state of the last element down.
            DynamicsState.set(bodyIndex, DynamicsState.get(out.MovedBodyIndex));
            Activity.set(bodyIndex, Activity.get(out.MovedBodyIndex));
            Collidables.set(bodyIndex, Collidables.get(out.MovedBodyIndex));
            // Note that the constraint list is NOT disposed before being overwritten.
            Constraints[bodyIndex] = Constraints[out.MovedBodyIndex];
            Constraints[out.MovedBodyIndex] = null;
            // Point the body handles at the new location.
            out.MovedBodyHandle = IndexToHandle.get(out.MovedBodyIndex);
            IndexToHandle.set(bodyIndex, out.MovedBodyHandle);
        } else {
            Constraints[bodyIndex] = null;
            out.MovedBodyIndex = -1;
            out.MovedBodyHandle = new BodyHandle(-1);
        }
        return bodyMoved;
    }

    void ApplyDescriptionByIndex(int index, BodyDescription description) {
        assert !MathChecker.IsInvalid(description.Pose.Position.LengthSquared()) : "Invalid body position: " + description.Pose.Position;
        assert Math.abs(1.0f - description.Pose.Orientation.LengthSquared()) < 1e-3f : "Body orientation not unit length: " + description.Pose.Orientation;
        assert !MathChecker.IsInvalid(description.Velocity.Linear.LengthSquared()) : "Invalid body linear velocity: " + description.Velocity.Linear;
        assert !MathChecker.IsInvalid(description.Velocity.Angular.LengthSquared()) : "Invalid body angular velocity: " + description.Velocity.Angular;
        assert !MathChecker.IsInvalid(description.LocalInertia.InverseMass) && description.LocalInertia.InverseMass >= 0 : "Invalid body inverse mass";

        BodyProperties.BodyDynamics state = new BodyProperties.BodyDynamics();
        state.Motion.Pose = description.Pose.copy();
        state.Motion.Velocity = description.Velocity.copy();
        state.Inertia.Local = description.LocalInertia.copy();
        state.Inertia.World = new BodyInertia();
        DynamicsState.set(index, state);

        Collidable collidable = Collidables.get(index);
        if (collidable == null) collidable = new Collidable();
        collidable.Shape = description.Collidable.Shape;
        collidable.Continuity = description.Collidable.Continuity.copy();
        collidable.MinimumSpeculativeMargin = description.Collidable.MinimumSpeculativeMargin;
        collidable.MaximumSpeculativeMargin = description.Collidable.MaximumSpeculativeMargin;
        collidable.SpeculativeMargin = 0.0f;
        Collidables.set(index, collidable);

        BodyProperties.BodyActivity activity = new BodyProperties.BodyActivity();
        activity.SleepThreshold = description.Activity.SleepThreshold;
        activity.MinimumTimestepsUnderThreshold = description.Activity.MinimumTimestepCountUnderThreshold & 0xFF;
        activity.TimestepsUnderThresholdCount = 0;
        activity.SleepCandidate = false;
        Activity.set(index, activity);
    }

    /**
     * Extracts a {@link BodyDescription} for the body at the specified index.
     *
     * @param index Index of the body in this set.
     * @return Populated body description.
     */
    public BodyDescription GetDescription(int index) {
        BodyDescription description = new BodyDescription();
        BodyProperties.BodyDynamics state = DynamicsState.get(index);
        description.Pose = state.Motion.Pose.copy();
        description.Velocity = state.Motion.Velocity.copy();
        description.LocalInertia = state.Inertia.Local.copy();
        Collidable collidable = Collidables.get(index);
        description.Collidable.Shape = collidable.Shape;
        description.Collidable.Continuity = collidable.Continuity.copy();
        description.Collidable.MinimumSpeculativeMargin = collidable.MinimumSpeculativeMargin;
        description.Collidable.MaximumSpeculativeMargin = collidable.MaximumSpeculativeMargin;
        BodyProperties.BodyActivity activity = Activity.get(index);
        description.Activity.SleepThreshold = activity.SleepThreshold;
        description.Activity.MinimumTimestepCountUnderThreshold = (byte) activity.MinimumTimestepsUnderThreshold;
        return description;
    }

    void AddConstraint(int bodyIndex, ConstraintHandle constraintHandle, int bodyIndexInConstraint, BufferPool pool) {
        BodyConstraintReference constraint = new BodyConstraintReference(constraintHandle, bodyIndexInConstraint);
        QuickList<BodyConstraintReference> constraints = Constraints[bodyIndex];
        assert constraints != null && constraints.Span.Allocated() : "Any time a body is created, a list should be built to support it.";
        if (constraints.Span.Length() == constraints.Count) {
            constraints.Resize(Math.max(1, constraints.Span.Length() * 2), pool);
        }
        constraints.AddUnsafely(constraint);
    }

    /**
     * Removes a constraint from a body's constraint list.
     *
     * @param bodyIndex                        Index of the body to remove the constraint reference from.
     * @param constraintHandle                 Handle of the constraint to remove.
     * @param minimumConstraintCapacityPerBody Minimum constraint capacity to maintain the body's constraint list.
     * @param pool                             Pool to use to resize the constraint list.
     * @return True if the number of constraints remaining attached to the body is 0, false otherwise.
     */
    boolean RemoveConstraintReference(int bodyIndex, ConstraintHandle constraintHandle, int minimumConstraintCapacityPerBody, BufferPool pool) {
        QuickList<BodyConstraintReference> list = Constraints[bodyIndex];
        for (int i = 0; i < list.Count; ++i) {
            BodyConstraintReference element = list.get(i);
            if (element.ConnectingConstraintHandle.Value == constraintHandle.Value) {
                list.FastRemoveAt(i);
                break;
            }
        }
        int conservativeCount = 2 * list.Count;
        int targetCapacity = Math.max(conservativeCount, minimumConstraintCapacityPerBody);
        if (list.Span.Length() >= 2 * targetCapacity && targetCapacity > 0) {
            list.Resize(targetCapacity, pool);
        }
        return list.Count == 0;
    }

    /**
     * Checks whether the body at the given index is constrained by the specified constraint handle.
     */
    public boolean BodyIsConstrainedBy(int bodyIndex, ConstraintHandle constraintHandle) {
        QuickList<BodyConstraintReference> list = Constraints[bodyIndex];
        for (int i = 0; i < list.Count; ++i) {
            if (list.get(i).ConnectingConstraintHandle.Value == constraintHandle.Value) {
                return true;
            }
        }
        return false;
    }

    void InternalResize(int targetBodyCapacity, BufferPool pool) {
        assert targetBodyCapacity > 0 : "Resize is not meant to be used as Dispose.";
        int targetCap = BufferPool.GetCapacityForCount(UnmanagedCodec.INT, targetBodyCapacity);
        DynamicsState = pool.ResizeToAtLeast(DynamicsState, targetCap, Count);
        IndexToHandle = pool.ResizeToAtLeast(IndexToHandle, targetCap, Count);
        Collidables = pool.ResizeToAtLeast(Collidables, targetCap, Count);
        Activity = pool.ResizeToAtLeast(Activity, targetCap, Count);
        Constraints = Arrays.copyOf(Constraints, IndexToHandle.Length());
    }

    /**
     * Clears all bodies from this set without returning top-level buffers to the pool.
     */
    public void Clear(BufferPool pool) {
        for (int i = 0; i < Count; ++i) {
            if (Constraints[i] != null) {
                Constraints[i].Dispose(pool);
                Constraints[i] = null;
            }
        }
        Count = 0;
    }

    /**
     * Disposes the buffers, but nothing inside of the buffers. Per-body constraint lists stored in the set will not be returned.
     *
     * @param pool Pool to return the set's top level buffers to.
     */
    public void DisposeBuffers(BufferPool pool) {
        if (DynamicsState.Allocated()) pool.Return(DynamicsState);
        if (IndexToHandle.Allocated()) pool.Return(IndexToHandle);
        if (Collidables.Allocated()) pool.Return(Collidables);
        if (Activity.Allocated()) pool.Return(Activity);
        DynamicsState = new Buffer<>(BodyProperties.BodyDynamics.CODEC);
        IndexToHandle = new Buffer<>(BodyHandle.CODEC);
        Collidables = new Buffer<>(Collidable.CODEC);
        Activity = new Buffer<>(BodyProperties.BodyActivity.CODEC);
        Constraints = new QuickList[0];
        Count = 0;
    }

    /**
     * Disposes the body set's buffers and any resources within them.
     *
     * @param pool Pool to return resources to.
     */
    public void Dispose(BufferPool pool) {
        for (int i = 0; i < Count; ++i) {
            if (Constraints[i] != null) {
                Constraints[i].Dispose(pool);
                Constraints[i] = null;
            }
        }
        DisposeBuffers(pool);
    }

    /**
     * Reference to a constraint connected to a body and the body's index within that constraint.
     */
    public static final class BodyConstraintReference {
        public static final UnmanagedCodec<BodyConstraintReference> CODEC = new UnmanagedCodec<>() {
            @Override
            public int byteSize() {
                return 8;
            }

            @Override
            public int alignment() {
                return 4;
            }

            @Override
            public BodyConstraintReference read(MemorySegment seg, long offset) {
                return new BodyConstraintReference(
                        new ConstraintHandle(seg.get(ValueLayout.JAVA_INT_UNALIGNED, offset)),
                        seg.get(ValueLayout.JAVA_INT_UNALIGNED, offset + 4)
                );
            }

            @Override
            public void write(MemorySegment seg, long offset, BodyConstraintReference value) {
                seg.set(ValueLayout.JAVA_INT_UNALIGNED, offset, value.ConnectingConstraintHandle.Value);
                seg.set(ValueLayout.JAVA_INT_UNALIGNED, offset + 4, value.BodyIndexInConstraint);
            }
        };
        public ConstraintHandle ConnectingConstraintHandle;
        public int BodyIndexInConstraint;

        public BodyConstraintReference() {
            this.ConnectingConstraintHandle = new ConstraintHandle(-1);
            this.BodyIndexInConstraint = 0;
        }

        public BodyConstraintReference(ConstraintHandle connectingConstraintHandle, int bodyIndexInConstraint) {
            this.ConnectingConstraintHandle = connectingConstraintHandle;
            this.BodyIndexInConstraint = bodyIndexInConstraint;
        }
    }

    /**
     * Result container for {@link #RemoveAt(int, RemoveResult)}.
     */
    public static final class RemoveResult {
        public BodyHandle Handle = new BodyHandle(-1);
        public int MovedBodyIndex = -1;
        public BodyHandle MovedBodyHandle = new BodyHandle(-1);
    }
}
