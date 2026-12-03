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

import jdk.incubator.vector.FloatVector;
import jdk.incubator.vector.IntVector;
import jdk.incubator.vector.VectorMask;
import net.chiretallyn.bepu.physics.collidables.Collidable;
import net.chiretallyn.bepu.physics.collidables.CollidableReference;
import net.chiretallyn.bepu.physics.collidables.Shapes;
import net.chiretallyn.bepu.physics.collidables.TypedIndex;
import net.chiretallyn.bepu.physics.collisiondetection.BroadPhase;
import net.chiretallyn.bepu.physics.constraints.IBodyAccessFilter;
import net.chiretallyn.bepu.utilities.*;
import net.chiretallyn.bepu.utilities.collections.QuickList;
import net.chiretallyn.bepu.utilities.memory.Buffer;
import net.chiretallyn.bepu.utilities.memory.BufferPool;
import net.chiretallyn.bepu.utilities.memory.IdPool;
import net.chiretallyn.bepu.utilities.memory.UnmanagedCodec;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.Arrays;

/**
 * Collection of all allocated bodies, including vectorized AOS-to-AOSOA gather/scatter operations.
 * <p>Sources: {@code BepuPhysics/Bodies.cs}, {@code BepuPhysics/Bodies_GatherScatter.cs}</p>
 */
public class Bodies implements AutoCloseable {

    public static final int DoesntExistFlagIndex = 31;
    public static final int KinematicFlagIndex = 30;
    public static final int KinematicMask = 1 << KinematicFlagIndex;
    /**
     * Constraint body references greater than or equal to this unsigned value are kinematic (bit 30 set) or empty lane (bit 31 set).
     */
    public static final int DynamicLimit = KinematicMask;
    public static final int BodyReferenceMetadataMask = (1 << DoesntExistFlagIndex) | KinematicMask;
    /**
     * Mask of bits containing the decoded body reference in a constraint body reference.
     */
    public static final int BodyReferenceMask = ~BodyReferenceMetadataMask;
    private static final int STRIDE = BodyProperties.BodyDynamics.BYTE_SIZE; // 128 bytes
    /**
     * Pool used by the bodies collection to allocate and free off-heap memory.
     */
    public final BufferPool Pool;
    /**
     * Remaps a body handle integer value to the actual array index of the body.
     */
    public Buffer<BodyMemoryLocation> HandleToLocation = new Buffer<>(BodyMemoryLocation.CODEC);
    /**
     * Pool from which handles are pulled for new bodies.
     */
    public IdPool HandlePool;
    /**
     * The set of existing bodies. Index 0 is the active set; later slots contain inactive islands.
     */
    public BodySet[] Sets;
    /**
     * Minimum constraint capacity for each body.
     */
    public int MinimumConstraintCapacityPerBody;
    IslandAwakener awakener;
    IslandSleeper sleeper;
    Shapes shapes;
    BroadPhase broadPhase;
    Solver solver;
    public Bodies(BufferPool pool, Shapes shapes, BroadPhase broadPhase,
                  int initialBodyCapacity, int initialIslandCapacity, int initialConstraintCapacityPerBody) {
        this.Pool = pool;
        this.HandlePool = new IdPool(Math.max(1, initialBodyCapacity), pool);
        ResizeHandles(Math.max(1, initialBodyCapacity));
        this.Sets = new BodySet[0];
        ResizeSetsCapacity(Math.max(1, initialIslandCapacity + 1), 0);
        this.Sets[0] = new BodySet(Math.max(1, initialBodyCapacity), pool);
        this.shapes = shapes;
        this.broadPhase = broadPhase;
        this.MinimumConstraintCapacityPerBody = Math.max(1, initialConstraintCapacityPerBody);
    }

    /**
     * Checks whether a constraint encoded body reference value refers to a dynamic body.
     */
    public static boolean IsEncodedDynamicReference(int encodedBodyReferenceValue) {
        return Integer.compareUnsigned(encodedBodyReferenceValue, DynamicLimit) < 0;
    }

    /**
     * Checks whether a constraint encoded body reference value refers to a kinematic body (or empty lane).
     */
    public static boolean IsEncodedKinematicReference(int encodedBodyReferenceValue) {
        return Integer.compareUnsigned(encodedBodyReferenceValue, DynamicLimit) >= 0;
    }

    /**
     * Gets whether the inertia matches that of a kinematic body (all inverse mass and inertia components are zero).
     */
    public static boolean IsKinematic(BodyInertia inertia) {
        return inertia.InverseMass == 0.0f && HasLockedInertia(inertia.InverseInertiaTensor);
    }

    /**
     * Checks inertia lanes for kinematicity (all inverse mass and inertia values are zero).
     * Returns an IntVector mask (-1 for kinematic lanes, 0 for dynamic lanes).
     */
    public static IntVector IsKinematic(BodyInertia.BodyInertiaWide inertia) {
        FloatVector zero = BepuSimd.ZERO_F;
        FloatVector sumAbs = inertia.InverseMass.abs()
                .add(inertia.InverseInertiaTensor.XX.abs())
                .add(inertia.InverseInertiaTensor.YX.abs())
                .add(inertia.InverseInertiaTensor.YY.abs())
                .add(inertia.InverseInertiaTensor.ZX.abs())
                .add(inertia.InverseInertiaTensor.ZY.abs())
                .add(inertia.InverseInertiaTensor.ZZ.abs());
        VectorMask<Float> isZero = sumAbs.eq(zero);
        return BepuSimd.ZERO_I.blend(BepuSimd.ALL_BITS_I, isZero.cast(BepuSimd.INT_SPECIES));
    }

    /**
     * Gets whether the angular inertia tensor is all zeros.
     */
    public static boolean HasLockedInertia(Symmetric3x3 inertia) {
        return inertia.XX == 0.0f && inertia.YX == 0.0f && inertia.YY == 0.0f
                && inertia.ZX == 0.0f && inertia.ZY == 0.0f && inertia.ZZ == 0.0f;
    }

    /**
     * Transposes a bundle of AOS {@link BodyProperties.MotionState} into AOSOA wide SIMD lanes.
     */
    public static void TransposeMotionStates(Buffer<BodyProperties.MotionState> states, int count,
                                             Vector3Wide position, QuaternionWide orientation, BodyVelocityWide velocity) {
        int lanes = BepuSimd.VECTOR_WIDTH;
        float[] px = new float[lanes], py = new float[lanes], pz = new float[lanes];
        float[] ox = new float[lanes], oy = new float[lanes], oz = new float[lanes], ow = new float[lanes];
        float[] lx = new float[lanes], ly = new float[lanes], lz = new float[lanes];
        float[] ax = new float[lanes], ay = new float[lanes], az = new float[lanes];
        MemorySegment mem = states.Memory;
        for (int i = 0; i < count; ++i) {
            long off = (long) i * BodyProperties.MotionState.BYTE_SIZE;
            ox[i] = mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off);
            oy[i] = mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 4);
            oz[i] = mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 8);
            ow[i] = mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 12);
            px[i] = mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 16);
            py[i] = mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 20);
            pz[i] = mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 24);
            lx[i] = mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 32);
            ly[i] = mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 36);
            lz[i] = mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 40);
            ax[i] = mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 48);
            ay[i] = mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 52);
            az[i] = mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 56);
        }
        position.X = FloatVector.fromArray(BepuSimd.FLOAT_SPECIES, px, 0);
        position.Y = FloatVector.fromArray(BepuSimd.FLOAT_SPECIES, py, 0);
        position.Z = FloatVector.fromArray(BepuSimd.FLOAT_SPECIES, pz, 0);
        orientation.X = FloatVector.fromArray(BepuSimd.FLOAT_SPECIES, ox, 0);
        orientation.Y = FloatVector.fromArray(BepuSimd.FLOAT_SPECIES, oy, 0);
        orientation.Z = FloatVector.fromArray(BepuSimd.FLOAT_SPECIES, oz, 0);
        orientation.W = FloatVector.fromArray(BepuSimd.FLOAT_SPECIES, ow, 0);
        velocity.Linear.X = FloatVector.fromArray(BepuSimd.FLOAT_SPECIES, lx, 0);
        velocity.Linear.Y = FloatVector.fromArray(BepuSimd.FLOAT_SPECIES, ly, 0);
        velocity.Linear.Z = FloatVector.fromArray(BepuSimd.FLOAT_SPECIES, lz, 0);
        velocity.Angular.X = FloatVector.fromArray(BepuSimd.FLOAT_SPECIES, ax, 0);
        velocity.Angular.Y = FloatVector.fromArray(BepuSimd.FLOAT_SPECIES, ay, 0);
        velocity.Angular.Z = FloatVector.fromArray(BepuSimd.FLOAT_SPECIES, az, 0);
    }

    /**
     * Gets the active set, stored in slot 0 of {@link #Sets}.
     */
    public BodySet ActiveSet() {
        return Sets[0];
    }

    /**
     * Gets a reference to a body in the collection.
     */
    public BodyReference get(BodyHandle handle) {
        return new BodyReference(handle, this);
    }

    /**
     * Initializes bidirectional dependencies.
     */
    public void Initialize(Solver solver, IslandAwakener awakener, IslandSleeper sleeper) {
        this.solver = solver;
        this.awakener = awakener;
        this.sleeper = sleeper;
    }

    /**
     * Updates the bounds held within the broad phase for the body's current state.
     */
    public void UpdateBounds(BodyHandle bodyHandle) {
        BodyMemoryLocation loc = HandleToLocation.get(bodyHandle.Value);
        BodySet set = Sets[loc.SetIndex];
        Collidable collidable = set.Collidables.get(loc.Index);
        if (collidable.Shape.Exists()) {
            RigidPose pose = set.DynamicsState.get(loc.Index).Motion.Pose;
            BoundingBox bodyBounds = shapes.UpdateBounds(pose, collidable.Shape);
            if (loc.SetIndex == 0) {
                broadPhase.UpdateActiveBounds(collidable.BroadPhaseIndex, bodyBounds.Min, bodyBounds.Max);
            } else {
                broadPhase.UpdateStaticBounds(collidable.BroadPhaseIndex, bodyBounds.Min, bodyBounds.Max);
            }
        }
    }

    private void AddCollidableToBroadPhase(BodyHandle bodyHandle, RigidPose pose, BodyInertia localInertia, int activeBodyIndex) {
        Collidable collidable = ActiveSet().Collidables.get(activeBodyIndex);
        assert collidable.Shape.Exists();
        BoundingBox bodyBounds = shapes.UpdateBounds(pose, collidable.Shape);
        CollidableReference.CollidableMobility mobility = IsKinematic(localInertia)
                ? CollidableReference.CollidableMobility.Kinematic
                : CollidableReference.CollidableMobility.Dynamic;
        collidable.BroadPhaseIndex = broadPhase.AddActive(new CollidableReference(mobility, bodyHandle), bodyBounds);
        ActiveSet().Collidables.set(activeBodyIndex, collidable);
    }

    void UpdateCollidableBroadPhaseIndex(BodyHandle handle, int newBroadPhaseIndex) {
        BodyMemoryLocation loc = HandleToLocation.get(handle.Value);
        BodySet set = Sets[loc.SetIndex];
        Collidable c = set.Collidables.get(loc.Index);
        c.BroadPhaseIndex = newBroadPhaseIndex;
        set.Collidables.set(loc.Index, c);
    }

    private void RemoveCollidableFromBroadPhase(Collidable collidable) {
        int removedBroadPhaseIndex = collidable.BroadPhaseIndex;
        CollidableReference[] movedLeafOut = new CollidableReference[1];
        if (broadPhase.RemoveActiveAt(removedBroadPhaseIndex, movedLeafOut)) {
            assert movedLeafOut[0].Mobility() != CollidableReference.CollidableMobility.Static;
            UpdateCollidableBroadPhaseIndex(movedLeafOut[0].BodyHandle(), removedBroadPhaseIndex);
        }
    }

    /**
     * Adds a new active body to the simulation.
     *
     * @param description Description of the body to add.
     * @return Handle of the created body.
     */
    public BodyHandle Add(BodyDescription description) {
        assert HandleToLocation.Allocated();
        int handleIndex = HandlePool.Take();
        if (handleIndex >= HandleToLocation.Length()) {
            ResizeHandles(Math.max(HandleToLocation.Length() << 1, handleIndex + 1));
        }
        assert Math.abs(description.Pose.Orientation.Length() - 1.0f) < 1e-4f : "Orientation should be unit length.";

        BodyHandle handle = new BodyHandle(handleIndex);
        int index = ActiveSet().Add(description, handle, MinimumConstraintCapacityPerBody, Pool);
        HandleToLocation.set(handleIndex, new BodyMemoryLocation(0, index));

        if (description.Collidable.Shape.Exists()) {
            AddCollidableToBroadPhase(handle, description.Pose, description.LocalInertia, index);
        } else {
            Collidable c = ActiveSet().Collidables.get(index);
            c.BroadPhaseIndex = -1;
            ActiveSet().Collidables.set(index, c);
        }
        return handle;
    }

    BodyHandle RemoveFromActiveSet(int activeBodyIndex) {
        BodySet set = ActiveSet();
        assert activeBodyIndex >= 0 && activeBodyIndex < set.Count;
        ValidateExistingHandle(set.IndexToHandle.get(activeBodyIndex));
        Collidable collidable = set.Collidables.get(activeBodyIndex);
        if (collidable.Shape.Exists()) {
            RemoveCollidableFromBroadPhase(collidable);
        }

        BodySet.RemoveResult res = new BodySet.RemoveResult();
        boolean bodyMoved = set.RemoveAt(activeBodyIndex, res);
        if (bodyMoved) {
            solver.UpdateForBodyMemoryMove(res.MovedBodyIndex, activeBodyIndex);
            BodyMemoryLocation movedLoc = HandleToLocation.get(res.MovedBodyHandle.Value);
            assert movedLoc.SetIndex == 0 && movedLoc.Index == res.MovedBodyIndex;
            movedLoc.Index = activeBodyIndex;
            HandleToLocation.set(res.MovedBodyHandle.Value, movedLoc);
        }
        return res.Handle;
    }

    /**
     * Removes an active body by its index. Any constraints connected to this body will be removed.
     */
    public void RemoveAt(int activeBodyIndex) {
        QuickList<BodySet.BodyConstraintReference> constraints = ActiveSet().Constraints[activeBodyIndex];
        for (int i = constraints.Count - 1; i >= 0; --i) {
            solver.Remove(constraints.get(i).ConnectingConstraintHandle);
        }
        constraints.Dispose(Pool);

        BodyHandle handle = RemoveFromActiveSet(activeBodyIndex);
        HandlePool.Return(handle.Value, Pool);
        HandleToLocation.set(handle.Value, new BodyMemoryLocation(-1, -1));
    }

    /**
     * Removes a body from the set by its handle. If the body is inactive, all bodies in its island will be forced active.
     */
    public void Remove(BodyHandle handle) {
        ValidateExistingHandle(handle);
        awakener.AwakenBody(handle);
        RemoveAt(HandleToLocation.get(handle.Value).Index);
    }

    void AddConstraint(int bodyIndex, ConstraintHandle constraintHandle, int indexInConstraint) {
        ActiveSet().AddConstraint(bodyIndex, constraintHandle, indexInConstraint, Pool);
    }

    public boolean RemoveConstraintReference(int bodyIndex, ConstraintHandle constraintHandle) {
        return ActiveSet().RemoveConstraintReference(bodyIndex, constraintHandle, MinimumConstraintCapacityPerBody, Pool);
    }

    private void UpdateForKinematicStateChange(BodyHandle handle, BodyMemoryLocation location, BodySet set, boolean previouslyKinematic, boolean currentlyKinematic) {
        assert location.SetIndex == 0;
        if (previouslyKinematic != currentlyKinematic) {
            Collidable collidable = set.Collidables.get(location.Index);
            if (collidable.Shape.Exists()) {
                CollidableReference.CollidableMobility mobility = currentlyKinematic
                        ? CollidableReference.CollidableMobility.Kinematic
                        : CollidableReference.CollidableMobility.Dynamic;
                if (location.SetIndex == 0) {
                    broadPhase.ActiveLeaves.set(collidable.BroadPhaseIndex, new CollidableReference(mobility, handle));
                } else {
                    broadPhase.StaticLeaves.set(collidable.BroadPhaseIndex, new CollidableReference(mobility, handle));
                }
            }
            if (currentlyKinematic) {
                solver.UpdateReferencesForBodyBecomingKinematic(handle, location.Index);
            } else {
                solver.UpdateReferencesForBodyBecomingDynamic(handle, location.Index);
            }
        }
    }

    /**
     * Changes the local mass and inertia tensor associated with a body. Properly handles transitions between kinematic and dynamic.
     */
    public void SetLocalInertia(BodyHandle handle, BodyInertia localInertia) {
        BodyMemoryLocation location = HandleToLocation.get(handle.Value);
        if (location.SetIndex > 0) {
            awakener.AwakenBody(handle);
            location = HandleToLocation.get(handle.Value);
        }
        BodySet set = Sets[location.SetIndex];
        BodyProperties.BodyDynamics dyn = set.DynamicsState.get(location.Index);
        boolean nowKinematic = IsKinematic(localInertia);
        boolean previouslyKinematic = IsKinematic(dyn.Inertia.Local);
        dyn.Inertia.Local = localInertia.copy();
        dyn.Inertia.World = new BodyInertia();
        set.DynamicsState.set(location.Index, dyn);
        UpdateForKinematicStateChange(handle, location, set, previouslyKinematic, nowKinematic);
    }

    private void UpdateForShapeChange(BodyHandle handle, int activeBodyIndex, TypedIndex oldShape, TypedIndex newShape) {
        if (oldShape.Exists() != newShape.Exists()) {
            BodySet set = ActiveSet();
            if (newShape.Exists()) {
                BodyProperties.BodyDynamics state = set.DynamicsState.get(activeBodyIndex);
                AddCollidableToBroadPhase(handle, state.Motion.Pose, state.Inertia.Local, activeBodyIndex);
            } else {
                RemoveCollidableFromBroadPhase(set.Collidables.get(activeBodyIndex));
                Collidable c = set.Collidables.get(activeBodyIndex);
                c.BroadPhaseIndex = -1;
                set.Collidables.set(activeBodyIndex, c);
            }
        }
    }

    /**
     * Changes the shape of a body. Properly handles the transition between shapeless and shapeful.
     */
    public void SetShape(BodyHandle handle, TypedIndex newShape) {
        BodyMemoryLocation location = HandleToLocation.get(handle.Value);
        if (location.SetIndex > 0) {
            awakener.AwakenBody(handle);
            location = HandleToLocation.get(handle.Value);
        }
        assert location.SetIndex == 0;
        BodySet set = ActiveSet();
        Collidable collidable = set.Collidables.get(location.Index);
        TypedIndex oldShape = collidable.Shape;
        collidable.Shape = newShape;
        set.Collidables.set(location.Index, collidable);
        UpdateForShapeChange(handle, location.Index, oldShape, newShape);
        UpdateBounds(handle);
    }

    /**
     * Applies a description to a body.
     */
    public void ApplyDescription(BodyHandle handle, BodyDescription description) {
        ValidateExistingHandle(handle);
        BodyMemoryLocation location = HandleToLocation.get(handle.Value);
        if (location.SetIndex > 0) {
            awakener.AwakenBody(handle);
            location = HandleToLocation.get(handle.Value);
        }
        BodySet set = Sets[location.SetIndex];
        TypedIndex oldShape = set.Collidables.get(location.Index).Shape;
        boolean nowKinematic = IsKinematic(description.LocalInertia);
        boolean previouslyKinematic = IsKinematic(set.DynamicsState.get(location.Index).Inertia.Local);
        set.ApplyDescriptionByIndex(location.Index, description);
        UpdateForShapeChange(handle, location.Index, oldShape, description.Collidable.Shape);
        UpdateForKinematicStateChange(handle, location, set, previouslyKinematic, nowKinematic);
        UpdateBounds(handle);
    }

    /**
     * Gets the description of a body by handle.
     */
    public BodyDescription GetDescription(BodyHandle handle) {
        ValidateExistingHandle(handle);
        BodyMemoryLocation loc = HandleToLocation.get(handle.Value);
        return Sets[loc.SetIndex].GetDescription(loc.Index);
    }

    /**
     * Gets a reference to a body by its handle.
     */
    public BodyReference GetBodyReference(BodyHandle handle) {
        ValidateExistingHandle(handle);
        return new BodyReference(handle, this);
    }

    /**
     * Checks whether a body handle is currently registered with the bodies set.
     */
    public boolean BodyExists(BodyHandle bodyHandle) {
        return bodyHandle.Value >= 0 && bodyHandle.Value < HandleToLocation.Length()
                && HandleToLocation.get(bodyHandle.Value).SetIndex >= 0;
    }

    /**
     * Computes the total number of bodies across all active and sleeping sets.
     */
    public int CountBodies() {
        int count = 0;
        for (int i = 0; i < Sets.length; ++i) {
            if (Sets[i] != null && Sets[i].Allocated()) {
                count += Sets[i].Count;
            }
        }
        return count;
    }

    void ValidateExistingHandle(BodyHandle handle) {
        assert handle.Value >= 0 : "Handles must be nonnegative.";
        assert handle.Value <= HandlePool.HighestPossiblyClaimedId() && HandlePool.HighestPossiblyClaimedId() < HandleToLocation.Length();
        BodyMemoryLocation loc = HandleToLocation.get(handle.Value);
        assert loc.SetIndex >= 0 && loc.SetIndex < Sets.length;
        BodySet set = Sets[loc.SetIndex];
        assert set != null && set.Allocated();
        assert loc.Index >= 0 && loc.Index < set.Count;
        assert set.IndexToHandle.get(loc.Index).Value == handle.Value;
        assert BodyExists(handle);
    }

    void ResizeSetsCapacity(int setsCapacity, int potentiallyAllocatedCount) {
        assert setsCapacity >= potentiallyAllocatedCount && potentiallyAllocatedCount <= Sets.length;
        int targetCap = Math.max(1, setsCapacity);
        if (Sets.length != targetCap) {
            BodySet[] oldSets = Sets;
            Sets = new BodySet[targetCap];
            int copyCount = Math.min(potentiallyAllocatedCount, oldSets.length);
            System.arraycopy(oldSets, 0, Sets, 0, copyCount);
            for (int i = copyCount; i < targetCap; ++i) {
                Sets[i] = new BodySet();
            }
        }
    }

    /**
     * Enumerates all the body indices connected to a given active body.
     */
    void EnumerateConnectedBodyIndices(int activeBodyIndex, HandyEnumerators.IIntForEach enumerator) {
        QuickList<BodySet.BodyConstraintReference> list = ActiveSet().Constraints[activeBodyIndex];
        for (int i = list.Count - 1; i >= 0; --i) {
            solver.EnumerateConnectedBodyReferences(list.get(i).ConnectingConstraintHandle, connectedBodyIndex -> {
                if (connectedBodyIndex != activeBodyIndex) {
                    enumerator.LoopBody(connectedBodyIndex);
                }
            });
        }
    }

    /**
     * Enumerates all the bodies connected to a given body.
     */
    public void EnumerateConnectedBodies(BodyHandle bodyHandle, IForEachRef.IForEach<BodyHandle> enumerator) {
        BodyMemoryLocation bodyLocation = HandleToLocation.get(bodyHandle.Value);
        BodySet set = Sets[bodyLocation.SetIndex];
        QuickList<BodySet.BodyConstraintReference> list = set.Constraints[bodyLocation.Index];
        if (bodyLocation.SetIndex == 0) {
            int sourceBodyIndex = bodyLocation.Index;
            for (int i = list.Count - 1; i >= 0; --i) {
                solver.EnumerateConnectedRawBodyReferences(list.get(i).ConnectingConstraintHandle, encodedBodyIndex -> {
                    int bodyIndex = encodedBodyIndex & BodyReferenceMask;
                    if (sourceBodyIndex != bodyIndex) {
                        enumerator.LoopBody(ActiveSet().IndexToHandle.get(bodyIndex));
                    }
                });
            }
        } else {
            for (int i = list.Count - 1; i >= 0; --i) {
                solver.EnumerateConnectedRawBodyReferences(list.get(i).ConnectingConstraintHandle, connectedBodyHandle -> {
                    int decoded = connectedBodyHandle & BodyReferenceMask;
                    if (bodyHandle.Value != decoded) {
                        enumerator.LoopBody(new BodyHandle(decoded));
                    }
                });
            }
        }
    }

    /**
     * Clears all bodies from all sets.
     */
    public void Clear() {
        ActiveSet().Clear(Pool);
        for (int i = 1; i < Sets.length; ++i) {
            if (Sets[i] != null && Sets[i].Allocated()) {
                Sets[i].Dispose(Pool);
            }
        }
        BodyMemoryLocation empty = new BodyMemoryLocation(-1, -1);
        for (int i = 0; i < HandleToLocation.Length(); ++i) {
            HandleToLocation.set(i, empty);
        }
        HandlePool.Clear();
    }

    private void ResizeHandles(int newCapacity) {
        int cap = BufferPool.GetCapacityForCount(BodyMemoryLocation.CODEC, newCapacity);
        if (cap != HandleToLocation.Length()) {
            int oldCap = HandleToLocation.Length();
            HandleToLocation = Pool.ResizeToAtLeast(HandleToLocation, cap, Math.min(oldCap, cap));
            BodyMemoryLocation empty = new BodyMemoryLocation(-1, -1);
            for (int i = oldCap; i < HandleToLocation.Length(); ++i) {
                HandleToLocation.set(i, empty);
            }
        }
    }

    public void Resize(int capacity) {
        int targetBodyCapacity = BufferPool.GetCapacityForCount(UnmanagedCodec.INT, Math.max(capacity, ActiveSet().Count));
        if (ActiveSet().IndexToHandle.Length() != targetBodyCapacity) {
            ActiveSet().InternalResize(targetBodyCapacity, Pool);
        }
        int targetHandleCapacity = BufferPool.GetCapacityForCount(UnmanagedCodec.INT, Math.max(capacity, HandlePool.HighestPossiblyClaimedId() + 1));
        if (HandleToLocation.Length() != targetHandleCapacity) {
            ResizeHandles(targetHandleCapacity);
        }
    }

    public void ResizeConstraintListCapacities() {
        for (int i = 0; i < ActiveSet().Count; ++i) {
            QuickList<BodySet.BodyConstraintReference> list = ActiveSet().Constraints[i];
            int targetCapacity = BufferPool.GetCapacityForCount(BodySet.BodyConstraintReference.CODEC, Math.max(list.Count, MinimumConstraintCapacityPerBody));
            if (list.Span.Length() != targetCapacity) {
                list.Resize(targetCapacity, Pool);
            }
        }
    }

    public void EnsureCapacity(int capacity) {
        if (ActiveSet().IndexToHandle.Length() < capacity) {
            ActiveSet().InternalResize(capacity, Pool);
        }
        if (HandleToLocation.Length() < capacity) {
            ResizeHandles(capacity);
        }
    }

    public void EnsureConstraintListCapacities() {
        for (int i = 0; i < ActiveSet().Count; ++i) {
            QuickList<BodySet.BodyConstraintReference> list = ActiveSet().Constraints[i];
            if (list.Span.Length() < MinimumConstraintCapacityPerBody) {
                list.Resize(MinimumConstraintCapacityPerBody, Pool);
            }
        }
    }

    public void Dispose() {
        for (int i = 0; i < Sets.length; ++i) {
            if (Sets[i] != null && Sets[i].Allocated()) {
                Sets[i].Dispose(Pool);
            }
        }
        if (HandleToLocation.Allocated()) {
            Pool.Return(HandleToLocation);
            HandleToLocation = new Buffer<>(BodyMemoryLocation.CODEC);
        }
        HandlePool.Dispose(Pool);
    }

    // =========================================================================
    // Gather / Scatter (ported from Bodies_GatherScatter.cs)
    // Native BodyDynamics layout (128 bytes = 32 floats):
    //   [0..15]:  Orientation (X,Y,Z,W) at 0,4,8,12
    //   [16..27]: Position (X,Y,Z) at 16,20,24 (+4 pad)
    //   [32..43]: Velocity.Linear (X,Y,Z) at 32,36,40 (+4 pad)
    //   [48..59]: Velocity.Angular (X,Y,Z) at 48,52,56 (+4 pad)
    //   [64..95]: Inertia.Local (XX,YX,YY,ZX,ZY,ZZ,InverseMass) at 64..88 (+4 pad)
    //   [96..127]: Inertia.World (XX,YX,YY,ZX,ZY,ZZ,InverseMass) at 96..120 (+4 pad)
    // =========================================================================

    @Override
    public void close() {
        Dispose();
    }

    /**
     * Gathers body pose, velocity, and inertia from off-heap {@link BodySet#DynamicsState} into wide SIMD lanes.
     *
     * @param filter             Access filter controlling which fields to gather.
     * @param encodedBodyIndices Encoded body indices (negative lanes are skipped).
     * @param worldInertia       True to gather world inertia (offset 96), false to gather local inertia (offset 64).
     * @param position           Output wide positions.
     * @param orientation        Output wide orientations.
     * @param velocity           Output wide velocities.
     * @param inertia            Output wide inertias (may be null if unused).
     */
    public void GatherState(IBodyAccessFilter filter, IntVector encodedBodyIndices, boolean worldInertia,
                            Vector3Wide position, QuaternionWide orientation, BodyVelocityWide velocity, BodyInertia.BodyInertiaWide inertia) {
        int lanes = BepuSimd.VECTOR_WIDTH;
        MemorySegment mem = ActiveSet().DynamicsState.Memory;
        boolean gOri = filter.GatherOrientation() && orientation != null;
        boolean gPos = filter.GatherPosition() && position != null;
        boolean gLin = filter.AccessLinearVelocity() && velocity != null;
        boolean gAng = filter.AccessAngularVelocity() && velocity != null;
        boolean gInT = filter.GatherInertiaTensor() && inertia != null;
        boolean gMass = filter.GatherMass() && inertia != null;
        long inertiaOff = worldInertia ? 96L : 64L;

        float[] px = gPos ? new float[lanes] : null, py = gPos ? new float[lanes] : null, pz = gPos ? new float[lanes] : null;
        float[] ox = gOri ? new float[lanes] : null, oy = gOri ? new float[lanes] : null, oz = gOri ? new float[lanes] : null, ow = gOri ? new float[lanes] : null;
        float[] lx = gLin ? new float[lanes] : null, ly = gLin ? new float[lanes] : null, lz = gLin ? new float[lanes] : null;
        float[] ax = gAng ? new float[lanes] : null, ay = gAng ? new float[lanes] : null, az = gAng ? new float[lanes] : null;
        float[] ixx = gInT ? new float[lanes] : null, iyx = gInT ? new float[lanes] : null, iyy = gInT ? new float[lanes] : null;
        float[] izx = gInT ? new float[lanes] : null, izy = gInT ? new float[lanes] : null, izz = gInT ? new float[lanes] : null;
        float[] im = gMass ? new float[lanes] : null;

        for (int i = 0; i < lanes; ++i) {
            int encoded = encodedBodyIndices.lane(i);
            if (encoded < 0) {
                if (gOri) ow[i] = 1.0f;
                continue;
            }
            long base = (long) (encoded & BodyReferenceMask) * STRIDE;
            if (gOri) {
                ox[i] = mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, base);
                oy[i] = mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, base + 4);
                oz[i] = mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, base + 8);
                ow[i] = mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, base + 12);
            }
            if (gPos) {
                px[i] = mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, base + 16);
                py[i] = mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, base + 20);
                pz[i] = mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, base + 24);
            }
            if (gLin) {
                lx[i] = mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, base + 32);
                ly[i] = mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, base + 36);
                lz[i] = mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, base + 40);
            }
            if (gAng) {
                ax[i] = mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, base + 48);
                ay[i] = mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, base + 52);
                az[i] = mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, base + 56);
            }
            if (gInT) {
                ixx[i] = mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, base + inertiaOff);
                iyx[i] = mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, base + inertiaOff + 4);
                iyy[i] = mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, base + inertiaOff + 8);
                izx[i] = mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, base + inertiaOff + 12);
                izy[i] = mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, base + inertiaOff + 16);
                izz[i] = mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, base + inertiaOff + 20);
            }
            if (gMass) {
                im[i] = mem.get(ValueLayout.JAVA_FLOAT_UNALIGNED, base + inertiaOff + 24);
            }
        }
        if (gPos) {
            position.X = FloatVector.fromArray(BepuSimd.FLOAT_SPECIES, px, 0);
            position.Y = FloatVector.fromArray(BepuSimd.FLOAT_SPECIES, py, 0);
            position.Z = FloatVector.fromArray(BepuSimd.FLOAT_SPECIES, pz, 0);
        }
        if (gOri) {
            orientation.X = FloatVector.fromArray(BepuSimd.FLOAT_SPECIES, ox, 0);
            orientation.Y = FloatVector.fromArray(BepuSimd.FLOAT_SPECIES, oy, 0);
            orientation.Z = FloatVector.fromArray(BepuSimd.FLOAT_SPECIES, oz, 0);
            orientation.W = FloatVector.fromArray(BepuSimd.FLOAT_SPECIES, ow, 0);
        }
        if (gLin) {
            velocity.Linear.X = FloatVector.fromArray(BepuSimd.FLOAT_SPECIES, lx, 0);
            velocity.Linear.Y = FloatVector.fromArray(BepuSimd.FLOAT_SPECIES, ly, 0);
            velocity.Linear.Z = FloatVector.fromArray(BepuSimd.FLOAT_SPECIES, lz, 0);
        }
        if (gAng) {
            velocity.Angular.X = FloatVector.fromArray(BepuSimd.FLOAT_SPECIES, ax, 0);
            velocity.Angular.Y = FloatVector.fromArray(BepuSimd.FLOAT_SPECIES, ay, 0);
            velocity.Angular.Z = FloatVector.fromArray(BepuSimd.FLOAT_SPECIES, az, 0);
        }
        if (gInT) {
            inertia.InverseInertiaTensor.XX = FloatVector.fromArray(BepuSimd.FLOAT_SPECIES, ixx, 0);
            inertia.InverseInertiaTensor.YX = FloatVector.fromArray(BepuSimd.FLOAT_SPECIES, iyx, 0);
            inertia.InverseInertiaTensor.YY = FloatVector.fromArray(BepuSimd.FLOAT_SPECIES, iyy, 0);
            inertia.InverseInertiaTensor.ZX = FloatVector.fromArray(BepuSimd.FLOAT_SPECIES, izx, 0);
            inertia.InverseInertiaTensor.ZY = FloatVector.fromArray(BepuSimd.FLOAT_SPECIES, izy, 0);
            inertia.InverseInertiaTensor.ZZ = FloatVector.fromArray(BepuSimd.FLOAT_SPECIES, izz, 0);
        }
        if (gMass) {
            inertia.InverseMass = FloatVector.fromArray(BepuSimd.FLOAT_SPECIES, im, 0);
        }
    }

    /**
     * Scatters wide positions and orientations into active body off-heap storage for lanes where mask != 0.
     */
    public void ScatterPose(Vector3Wide position, QuaternionWide orientation, IntVector encodedBodyIndices, IntVector mask) {
        int lanes = BepuSimd.VECTOR_WIDTH;
        MemorySegment mem = ActiveSet().DynamicsState.Memory;
        for (int i = 0; i < lanes; ++i) {
            if (mask.lane(i) == 0) continue;
            int idx = encodedBodyIndices.lane(i);
            if (idx < 0) continue;
            long base = (long) (idx & BodyReferenceMask) * STRIDE;
            mem.set(ValueLayout.JAVA_FLOAT_UNALIGNED, base, orientation.X.lane(i));
            mem.set(ValueLayout.JAVA_FLOAT_UNALIGNED, base + 4, orientation.Y.lane(i));
            mem.set(ValueLayout.JAVA_FLOAT_UNALIGNED, base + 8, orientation.Z.lane(i));
            mem.set(ValueLayout.JAVA_FLOAT_UNALIGNED, base + 12, orientation.W.lane(i));
            mem.set(ValueLayout.JAVA_FLOAT_UNALIGNED, base + 16, position.X.lane(i));
            mem.set(ValueLayout.JAVA_FLOAT_UNALIGNED, base + 20, position.Y.lane(i));
            mem.set(ValueLayout.JAVA_FLOAT_UNALIGNED, base + 24, position.Z.lane(i));
        }
    }

    /**
     * Scatters wide world inertia tensors and inverse masses into active body off-heap storage for lanes where mask != 0.
     */
    public void ScatterInertia(BodyInertia.BodyInertiaWide inertia, IntVector encodedBodyIndices, IntVector mask) {
        int lanes = BepuSimd.VECTOR_WIDTH;
        MemorySegment mem = ActiveSet().DynamicsState.Memory;
        for (int i = 0; i < lanes; ++i) {
            if (mask.lane(i) == 0) continue;
            int idx = encodedBodyIndices.lane(i);
            if (idx < 0) continue;
            long base = (long) (idx & BodyReferenceMask) * STRIDE + 96L;
            mem.set(ValueLayout.JAVA_FLOAT_UNALIGNED, base, inertia.InverseInertiaTensor.XX.lane(i));
            mem.set(ValueLayout.JAVA_FLOAT_UNALIGNED, base + 4, inertia.InverseInertiaTensor.YX.lane(i));
            mem.set(ValueLayout.JAVA_FLOAT_UNALIGNED, base + 8, inertia.InverseInertiaTensor.YY.lane(i));
            mem.set(ValueLayout.JAVA_FLOAT_UNALIGNED, base + 12, inertia.InverseInertiaTensor.ZX.lane(i));
            mem.set(ValueLayout.JAVA_FLOAT_UNALIGNED, base + 16, inertia.InverseInertiaTensor.ZY.lane(i));
            mem.set(ValueLayout.JAVA_FLOAT_UNALIGNED, base + 20, inertia.InverseInertiaTensor.ZZ.lane(i));
            mem.set(ValueLayout.JAVA_FLOAT_UNALIGNED, base + 24, inertia.InverseMass.lane(i));
        }
    }

    /**
     * Scatters wide velocities into active body off-heap storage for dynamic (non-negative, non-kinematic) lanes.
     */
    public void ScatterVelocities(IBodyAccessFilter filter, BodyVelocityWide sourceVelocities, IntVector encodedBodyIndices) {
        int lanes = BepuSimd.VECTOR_WIDTH;
        MemorySegment mem = ActiveSet().DynamicsState.Memory;
        boolean wLin = filter.AccessLinearVelocity();
        boolean wAng = filter.AccessAngularVelocity();
        for (int i = 0; i < lanes; ++i) {
            int encoded = encodedBodyIndices.lane(i);
            if (!IsEncodedDynamicReference(encoded)) continue;
            long base = (long) encoded * STRIDE;
            if (wLin) {
                mem.set(ValueLayout.JAVA_FLOAT_UNALIGNED, base + 32, sourceVelocities.Linear.X.lane(i));
                mem.set(ValueLayout.JAVA_FLOAT_UNALIGNED, base + 36, sourceVelocities.Linear.Y.lane(i));
                mem.set(ValueLayout.JAVA_FLOAT_UNALIGNED, base + 40, sourceVelocities.Linear.Z.lane(i));
            }
            if (wAng) {
                mem.set(ValueLayout.JAVA_FLOAT_UNALIGNED, base + 48, sourceVelocities.Angular.X.lane(i));
                mem.set(ValueLayout.JAVA_FLOAT_UNALIGNED, base + 52, sourceVelocities.Angular.Y.lane(i));
                mem.set(ValueLayout.JAVA_FLOAT_UNALIGNED, base + 56, sourceVelocities.Angular.Z.lane(i));
            }
        }
    }

    /**
     * Scatters wide velocities into active body off-heap storage for ALL non-negative lanes (including kinematics).
     */
    public void ScatterVelocitiesIncludingKinematics(IBodyAccessFilter filter, BodyVelocityWide sourceVelocities, IntVector bodyIndices) {
        int lanes = BepuSimd.VECTOR_WIDTH;
        MemorySegment mem = ActiveSet().DynamicsState.Memory;
        boolean wLin = filter.AccessLinearVelocity();
        boolean wAng = filter.AccessAngularVelocity();
        for (int i = 0; i < lanes; ++i) {
            int encoded = bodyIndices.lane(i);
            if (encoded < 0) continue;
            long base = (long) (encoded & BodyReferenceMask) * STRIDE;
            if (wLin) {
                mem.set(ValueLayout.JAVA_FLOAT_UNALIGNED, base + 32, sourceVelocities.Linear.X.lane(i));
                mem.set(ValueLayout.JAVA_FLOAT_UNALIGNED, base + 36, sourceVelocities.Linear.Y.lane(i));
                mem.set(ValueLayout.JAVA_FLOAT_UNALIGNED, base + 40, sourceVelocities.Linear.Z.lane(i));
            }
            if (wAng) {
                mem.set(ValueLayout.JAVA_FLOAT_UNALIGNED, base + 48, sourceVelocities.Angular.X.lane(i));
                mem.set(ValueLayout.JAVA_FLOAT_UNALIGNED, base + 52, sourceVelocities.Angular.Y.lane(i));
                mem.set(ValueLayout.JAVA_FLOAT_UNALIGNED, base + 56, sourceVelocities.Angular.Z.lane(i));
            }
        }
    }

    /**
     * Gathers only velocities for dynamic and kinematic lanes.
     */
    public void GatherVelocities(IBodyAccessFilter filter, IntVector encodedBodyIndices, BodyVelocityWide velocities) {
        GatherState(filter, encodedBodyIndices, false, null, null, velocities, null);
    }

    /**
     * Gathers only poses and velocities for solver prestep/warmstart.
     */
    public void GatherInertia(IntVector encodedBodyIndices, boolean worldInertia, BodyInertia.BodyInertiaWide inertia) {
        GatherState(IBodyAccessFilter.AccessOnlyInertia.INSTANCE, encodedBodyIndices, worldInertia, null, null, null, inertia);
    }

    /**
     * Location of a body in memory (8-byte native layout).
     */
    public static final class BodyMemoryLocation {
        public static final UnmanagedCodec<BodyMemoryLocation> CODEC = new UnmanagedCodec<>() {
            @Override
            public int byteSize() {
                return 8;
            }

            @Override
            public int alignment() {
                return 4;
            }

            @Override
            public BodyMemoryLocation read(MemorySegment seg, long off) {
                return new BodyMemoryLocation(
                        seg.get(ValueLayout.JAVA_INT_UNALIGNED, off),
                        seg.get(ValueLayout.JAVA_INT_UNALIGNED, off + 4)
                );
            }

            @Override
            public void write(MemorySegment seg, long off, BodyMemoryLocation v) {
                seg.set(ValueLayout.JAVA_INT_UNALIGNED, off, v.SetIndex);
                seg.set(ValueLayout.JAVA_INT_UNALIGNED, off + 4, v.Index);
            }
        };
        /**
         * Index of the set owning the body reference. 0 = awake, &gt;0 = asleep, &lt;0 = unused.
         */
        public int SetIndex;
        /**
         * Index of the body within its owning set.
         */
        public int Index;

        public BodyMemoryLocation() {
            this.SetIndex = -1;
            this.Index = -1;
        }

        public BodyMemoryLocation(int setIndex, int index) {
            this.SetIndex = setIndex;
            this.Index = index;
        }
    }
}
