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
import net.chiretallyn.bepu.physics.collidables.CollidableReference;
import net.chiretallyn.bepu.physics.collidables.Shapes;
import net.chiretallyn.bepu.physics.collidables.TypedIndex;
import net.chiretallyn.bepu.physics.collisiondetection.BroadPhase;
import net.chiretallyn.bepu.utilities.BoundingBox;
import net.chiretallyn.bepu.utilities.IForEachRef;
import net.chiretallyn.bepu.utilities.Vector3;
import net.chiretallyn.bepu.utilities.collections.QuickList;
import net.chiretallyn.bepu.utilities.memory.Buffer;
import net.chiretallyn.bepu.utilities.memory.BufferPool;
import net.chiretallyn.bepu.utilities.memory.IdPool;
import net.chiretallyn.bepu.utilities.memory.UnmanagedCodec;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/**
 * Collection of allocated statics.
 * <p>Source: {@code BepuPhysics/Statics.cs}</p>
 */
public class Statics implements AutoCloseable {

    private final Shapes shapes;
    private final Bodies bodies;
    /**
     * Remaps a static handle integer value to the actual array index of the static.
     */
    public Buffer<Integer> HandleToIndex = new Buffer<>(UnmanagedCodec.INT);
    /**
     * Remaps a static index to its handle.
     */
    public Buffer<StaticHandle> IndexToHandle = new Buffer<>(StaticHandle.CODEC);
    /**
     * The set of collidables owned by each static.
     */
    public Buffer<Static> StaticsBuffer = new Buffer<>(Static.CODEC);
    public IdPool HandlePool;
    public int Count;
    protected BufferPool pool;
    BroadPhase broadPhase;
    IslandAwakener awakener;

    public Statics(BufferPool pool, Shapes shapes, Bodies bodies, BroadPhase broadPhase, int initialCapacity) {
        this.pool = pool;
        InternalResize(Math.max(1, initialCapacity));
        this.shapes = shapes;
        this.bodies = bodies;
        this.broadPhase = broadPhase;
        this.HandlePool = new IdPool(Math.max(1, initialCapacity), pool);
    }
    public Statics(BufferPool pool, Shapes shapes, Bodies bodies, BroadPhase broadPhase) {
        this(pool, shapes, bodies, broadPhase, 4096);
    }

    /**
     * Gets a {@link StaticReference} for the given static handle.
     */
    public StaticReference get(StaticHandle handle) {
        ValidateExistingHandle(handle);
        return new StaticReference(handle, this);
    }

    /**
     * Gets a copy of the static data at the given handle.
     */
    public Static GetDirectReference(StaticHandle handle) {
        ValidateExistingHandle(handle);
        return StaticsBuffer.get(HandleToIndex.get(handle.Value));
    }

    /**
     * Writes back updated static data for the given handle.
     */
    public void SetDirectReference(StaticHandle handle, Static value) {
        ValidateExistingHandle(handle);
        StaticsBuffer.set(HandleToIndex.get(handle.Value), value);
    }

    /**
     * Gets a copy of the static data at the given contiguous index.
     */
    public Static get(int index) {
        assert index >= 0 && index < Count;
        ValidateExistingHandle(IndexToHandle.get(index));
        return StaticsBuffer.get(index);
    }

    /**
     * Writes back updated static data at the given contiguous index.
     */
    public void set(int index, Static value) {
        assert index >= 0 && index < Count;
        StaticsBuffer.set(index, value);
    }

    private void InternalResize(int targetCapacity) {
        assert targetCapacity > 0;
        int targetCap = BufferPool.GetCapacityForCount(UnmanagedCodec.INT, targetCapacity);
        int oldHandleLen = HandleToIndex.Length();
        StaticsBuffer = pool.ResizeToAtLeast(StaticsBuffer, targetCap, Count);
        IndexToHandle = pool.ResizeToAtLeast(IndexToHandle, targetCap, Count);
        HandleToIndex = pool.ResizeToAtLeast(HandleToIndex, targetCap, Math.min(oldHandleLen, targetCap));
        for (int i = oldHandleLen; i < HandleToIndex.Length(); ++i) {
            HandleToIndex.set(i, -1);
        }
    }

    /**
     * Checks whether a static handle is currently registered with the statics set.
     */
    public boolean StaticExists(StaticHandle handle) {
        if (handle.Value < 0 || handle.Value >= HandleToIndex.Length()) {
            return false;
        }
        return HandleToIndex.get(handle.Value) >= 0;
    }

    void ValidateExistingHandle(StaticHandle handle) {
        assert StaticExists(handle) : "Handle must exist according to StaticExists.";
        assert handle.Value >= 0;
        assert IndexToHandle.get(HandleToIndex.get(handle.Value)).Value == handle.Value : "Static handle mappings out of sync.";
    }

    private void AwakenBodiesInBounds(BoundingBox bounds, IStaticChangeAwakeningFilter filter) {
        if (filter != null && filter.AllowAwakening() && awakener != null && broadPhase != null) {
            QuickList<Integer> sleepingSets = new QuickList<>(UnmanagedCodec.INT, 32, pool);
            IForEachRef.IBreakableForEach<Integer> collector = leafIndex -> {
                CollidableReference leaf = broadPhase.StaticLeaves.get(leafIndex);
                if (leaf.Mobility() != CollidableReference.CollidableMobility.Static) {
                    if (filter.ShouldAwaken(bodies.get(leaf.BodyHandle()))) {
                        sleepingSets.Add(bodies.HandleToLocation.get(leaf.BodyHandle().Value).SetIndex, pool);
                    }
                }
                return true;
            };
            broadPhase.StaticTree.GetOverlaps(bounds, pool, collector);
            awakener.AwakenSets(sleepingSets);
            sleepingSets.Dispose(pool);
        }
    }

    private void AwakenBodiesInExistingBounds(int broadPhaseIndex, IStaticChangeAwakeningFilter filter) {
        assert broadPhaseIndex >= 0 && broadPhaseIndex < broadPhase.StaticTree.LeafCount;
        Vector3 min = new Vector3();
        Vector3 max = new Vector3();
        broadPhase.GetStaticBounds(broadPhaseIndex, min, max);
        AwakenBodiesInBounds(new BoundingBox(min, max), filter);
    }

    /**
     * Removes a static from the set by index.
     */
    public void RemoveAt(int index, IStaticChangeAwakeningFilter filter) {
        assert index >= 0 && index < Count;
        ValidateExistingHandle(IndexToHandle.get(index));
        StaticHandle handle = IndexToHandle.get(index);

        Static collidable = get(index);
        assert collidable.Shape.Exists() : "Static collidables cannot lack a shape.";
        AwakenBodiesInExistingBounds(collidable.BroadPhaseIndex, filter);

        // Re-read after awakening sleeping bodies: removing sleeping bodies from StaticTree
        // can swap-move this static's leaf index in StaticsBuffer (C# uses ref var, Java uses value copy).
        int removedBroadPhaseIndex = get(index).BroadPhaseIndex;
        CollidableReference[] movedLeafOut = new CollidableReference[1];
        if (broadPhase.RemoveStaticAt(removedBroadPhaseIndex, movedLeafOut)) {
            CollidableReference movedLeaf = movedLeafOut[0];
            if (movedLeaf.Mobility() == CollidableReference.CollidableMobility.Static) {
                Static movedStatic = GetDirectReference(movedLeaf.StaticHandle());
                movedStatic.BroadPhaseIndex = removedBroadPhaseIndex;
                SetDirectReference(movedLeaf.StaticHandle(), movedStatic);
            } else {
                bodies.UpdateCollidableBroadPhaseIndex(movedLeaf.BodyHandle(), removedBroadPhaseIndex);
            }
        }

        --Count;
        if (index < Count) {
            int movedStaticOriginalIndex = Count;
            StaticsBuffer.set(index, StaticsBuffer.get(movedStaticOriginalIndex));
            StaticHandle lastHandle = IndexToHandle.get(movedStaticOriginalIndex);
            HandleToIndex.set(lastHandle.Value, index);
            IndexToHandle.set(index, lastHandle);
        }
        HandlePool.Return(handle.Value, pool);
        HandleToIndex.set(handle.Value, -1);
    }

    public void RemoveAt(int index) {
        RemoveAt(index, StaticsShouldntAwakenKinematics.INSTANCE);
    }

    public void Remove(StaticHandle handle, IStaticChangeAwakeningFilter filter) {
        ValidateExistingHandle(handle);
        RemoveAt(HandleToIndex.get(handle.Value), filter);
    }

    public void Remove(StaticHandle handle) {
        Remove(handle, StaticsShouldntAwakenKinematics.INSTANCE);
    }

    /**
     * Updates the bounds held within the broad phase for the static's current state.
     */
    public void UpdateBounds(StaticHandle handle) {
        int index = HandleToIndex.get(handle.Value);
        Static collidable = get(index);
        BoundingBox bodyBounds = shapes.UpdateBounds(collidable.Pose, collidable.Shape);
        broadPhase.UpdateStaticBounds(collidable.BroadPhaseIndex, bodyBounds.Min, bodyBounds.Max);
    }

    private BoundingBox ComputeNewBoundsAndAwaken(RigidPose pose, TypedIndex shape, IStaticChangeAwakeningFilter filter) {
        assert shape.Exists() : "Statics must have a shape.";
        Vector3 min = new Vector3();
        Vector3 max = new Vector3();
        shapes.get(shape.Type()).ComputeBounds(shape.Index(), pose, min, max);
        BoundingBox bounds = new BoundingBox(min, max);
        AwakenBodiesInBounds(bounds, filter);
        return bounds;
    }

    BoundingBox ApplyDescriptionByIndexWithoutBroadPhaseModification(int index, StaticDescription description, IStaticChangeAwakeningFilter filter) {
        Static collidable = StaticsBuffer.get(index);
        if (collidable == null) collidable = new Static();
        collidable.Pose = description.Pose.copy();
        assert description.Shape.Exists() : "Static collidables must have a shape.";
        collidable.Continuity = description.Continuity.copy();
        collidable.Shape = description.Shape;
        StaticsBuffer.set(index, collidable);
        return ComputeNewBoundsAndAwaken(description.Pose, description.Shape, filter);
    }

    /**
     * Adds a new static body to the simulation. All sleeping bodies whose bounding boxes overlap the new static and pass the given filter are forced active.
     */
    public StaticHandle Add(StaticDescription description, IStaticChangeAwakeningFilter filter) {
        if (Count == HandleToIndex.Length()) {
            assert HandleToIndex.Allocated();
            InternalResize(HandleToIndex.Length() << 1);
        }
        assert Math.abs(description.Pose.Orientation.Length() - 1.0f) < 1e-4f : "Orientation should be unit length.";
        StaticHandle handle = new StaticHandle(HandlePool.Take());
        if (handle.Value >= HandleToIndex.Length()) {
            InternalResize(Math.max(HandleToIndex.Length() << 1, handle.Value + 1));
        }
        int index = Count++;
        HandleToIndex.set(handle.Value, index);
        IndexToHandle.set(index, handle);
        BoundingBox bounds = ApplyDescriptionByIndexWithoutBroadPhaseModification(index, description, filter);
        Static s = StaticsBuffer.get(index);
        s.BroadPhaseIndex = broadPhase.AddStatic(new CollidableReference(handle), bounds);
        StaticsBuffer.set(index, s);
        return handle;
    }

    public StaticHandle Add(StaticDescription description) {
        return Add(description, StaticsShouldntAwakenKinematics.INSTANCE);
    }

    public StaticHandle AddWithoutAwakeningBodies(StaticDescription description) {
        return Add(description, StaticsShouldntAwakenBodies.INSTANCE);
    }

    public void SetShape(StaticHandle handle, TypedIndex newShape, IStaticChangeAwakeningFilter filter) {
        ValidateExistingHandle(handle);
        assert newShape.Exists();
        int index = HandleToIndex.get(handle.Value);
        Static collidable = get(index);
        AwakenBodiesInExistingBounds(collidable.BroadPhaseIndex, filter);
        // Re-read after awakening so we never clobber an updated BroadPhaseIndex in StaticsBuffer.
        collidable = get(index);
        collidable.Shape = newShape;
        StaticsBuffer.set(index, collidable);
        BoundingBox bounds = ComputeNewBoundsAndAwaken(collidable.Pose, newShape, filter);
        broadPhase.UpdateStaticBounds(get(index).BroadPhaseIndex, bounds.Min, bounds.Max);
    }

    public void SetShape(StaticHandle handle, TypedIndex newShape) {
        SetShape(handle, newShape, StaticsShouldntAwakenKinematics.INSTANCE);
    }

    public void ApplyDescription(StaticHandle handle, StaticDescription description, IStaticChangeAwakeningFilter filter) {
        ValidateExistingHandle(handle);
        int index = HandleToIndex.get(handle.Value);
        assert description.Shape.Exists();
        int broadPhaseIndex = get(index).BroadPhaseIndex;
        AwakenBodiesInExistingBounds(broadPhaseIndex, filter);
        BoundingBox bounds = ApplyDescriptionByIndexWithoutBroadPhaseModification(index, description, filter);
        broadPhase.UpdateStaticBounds(get(index).BroadPhaseIndex, bounds.Min, bounds.Max);
    }

    public void ApplyDescription(StaticHandle handle, StaticDescription description) {
        ApplyDescription(handle, description, StaticsShouldntAwakenKinematics.INSTANCE);
    }

    public StaticDescription GetDescription(StaticHandle handle) {
        ValidateExistingHandle(handle);
        int index = HandleToIndex.get(handle.Value);
        Static collidable = get(index);
        return new StaticDescription(collidable.Pose, collidable.Shape, collidable.Continuity);
    }

    public StaticReference GetStaticReference(StaticHandle handle) {
        ValidateExistingHandle(handle);
        return new StaticReference(handle, this);
    }

    public void Clear() {
        Count = 0;
        for (int i = 0; i < HandleToIndex.Length(); ++i) {
            HandleToIndex.set(i, -1);
        }
        HandlePool.Clear();
    }

    public void Resize(int capacity) {
        int targetCapacity = BufferPool.GetCapacityForCount(UnmanagedCodec.INT, Math.max(capacity, Count));
        if (IndexToHandle.Length() != targetCapacity) {
            InternalResize(targetCapacity);
        }
    }

    public void EnsureCapacity(int capacity) {
        if (IndexToHandle.Length() < capacity) {
            InternalResize(capacity);
        }
    }

    public void Dispose() {
        if (StaticsBuffer.Allocated()) pool.Return(StaticsBuffer);
        if (HandleToIndex.Allocated()) pool.Return(HandleToIndex);
        if (IndexToHandle.Allocated()) pool.Return(IndexToHandle);
        StaticsBuffer = new Buffer<>(Static.CODEC);
        HandleToIndex = new Buffer<>(UnmanagedCodec.INT);
        IndexToHandle = new Buffer<>(StaticHandle.CODEC);
        HandlePool.Dispose(pool);
    }

    @Override
    public void close() {
        Dispose();
    }

    /**
     * Defines a type that determines which bodies should be awoken in the bounding box of a static when the static's state changes.
     */
    public interface IStaticChangeAwakeningFilter {
        /**
         * Gets whether to allow awakening for any body.
         */
        boolean AllowAwakening();

        /**
         * Determines whether a body should be forced awake by the state change of a static.
         *
         * @param body Sleeping body under consideration for awakening.
         * @return True if the body should be forced awake, false otherwise.
         */
        boolean ShouldAwaken(BodyReference body);
    }

    /**
     * Default awakening filter that only wakes up dynamic bodies.
     */
    public static final class StaticsShouldntAwakenKinematics implements IStaticChangeAwakeningFilter {
        public static final StaticsShouldntAwakenKinematics INSTANCE = new StaticsShouldntAwakenKinematics();

        @Override
        public boolean AllowAwakening() {
            return true;
        }

        @Override
        public boolean ShouldAwaken(BodyReference body) {
            return !body.Kinematic();
        }
    }

    /**
     * Awakening filter that prevents any bodies from being awoken by the static's state change.
     */
    public static final class StaticsShouldntAwakenBodies implements IStaticChangeAwakeningFilter {
        public static final StaticsShouldntAwakenBodies INSTANCE = new StaticsShouldntAwakenBodies();

        @Override
        public boolean AllowAwakening() {
            return false;
        }

        @Override
        public boolean ShouldAwaken(BodyReference body) {
            return false;
        }
    }

    /**
     * Stores data for a static collidable in the simulation (52-byte native layout).
     */
    public static final class Static {
        public static final int BYTE_SIZE = 52;
        public static final UnmanagedCodec<Static> CODEC = new UnmanagedCodec<>() {
            @Override
            public int byteSize() {
                return BYTE_SIZE;
            }

            @Override
            public int alignment() {
                return 4;
            }

            @Override
            public Static read(MemorySegment seg, long off) {
                Static s = new Static();
                RigidPose.readInto(seg, off, s.Pose);
                s.Continuity.Mode = Collidable.ContinuousDetectionMode.fromValue(seg.get(ValueLayout.JAVA_INT_UNALIGNED, off + 32));
                s.Continuity.MinimumSweepTimestep = seg.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 36);
                s.Continuity.SweepConvergenceThreshold = seg.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 40);
                s.Shape = TypedIndex.fromPacked(seg.get(ValueLayout.JAVA_INT_UNALIGNED, off + 44));
                s.BroadPhaseIndex = seg.get(ValueLayout.JAVA_INT_UNALIGNED, off + 48);
                return s;
            }

            @Override
            public void write(MemorySegment seg, long off, Static v) {
                if (v == null) {
                    seg.asSlice(off, BYTE_SIZE).fill((byte) 0);
                    return;
                }
                RigidPose.writeTo(seg, off, v.Pose);
                seg.set(ValueLayout.JAVA_INT_UNALIGNED, off + 32, v.Continuity.Mode.value);
                seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 36, v.Continuity.MinimumSweepTimestep);
                seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 40, v.Continuity.SweepConvergenceThreshold);
                seg.set(ValueLayout.JAVA_INT_UNALIGNED, off + 44, v.Shape.Packed);
                seg.set(ValueLayout.JAVA_INT_UNALIGNED, off + 48, v.BroadPhaseIndex);
            }
        };
        public RigidPose Pose = RigidPose.Identity();
        public Collidable.ContinuousDetection Continuity = Collidable.ContinuousDetection.Discrete();
        public TypedIndex Shape = new TypedIndex();
        public int BroadPhaseIndex;
    }
}
