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
import net.chiretallyn.bepu.physics.collidables.TypedIndex;
import net.chiretallyn.bepu.utilities.BoundingBox;
import net.chiretallyn.bepu.utilities.Symmetric3x3;
import net.chiretallyn.bepu.utilities.Vector3;
import net.chiretallyn.bepu.utilities.collections.QuickList;

/**
 * Convenience structure for directly referring to a body's properties.
 * <p>Source: {@code BepuPhysics/BodyReference.cs}</p>
 *
 * <p>Remarks: Note that this type makes no attempt to protect against unsafe modification of body properties,
 * nor does modifying its properties try to wake up bodies if they are asleep.</p>
 */
public final class BodyReference {
    /**
     * Handle of the body that this reference refers to.
     */
    public BodyHandle Handle;
    /**
     * The bodies collection containing the body.
     */
    public Bodies Bodies;

    /**
     * Constructs a new body reference.
     *
     * @param handle Handle of the body to refer to.
     * @param bodies Collection containing the body.
     */
    public BodyReference(BodyHandle handle, Bodies bodies) {
        this.Handle = handle;
        this.Bodies = bodies;
    }

    /**
     * Applies an impulse to a body state. Does not wake the body up.
     */
    public static void ApplyImpulse(Vector3 impulse, Vector3 impulseOffset, BodyInertia localInertia, RigidPose pose, BodyVelocity velocity) {
        Symmetric3x3 inverseInertiaTensor = new Symmetric3x3();
        PoseIntegration.RotateInverseInertia(localInertia.InverseInertiaTensor, pose.Orientation, inverseInertiaTensor);
        ApplyLinearImpulse(impulse, localInertia.InverseMass, velocity.Linear);
        ApplyAngularImpulse(Vector3.Cross(impulseOffset, impulse), inverseInertiaTensor, velocity.Angular);
    }

    /**
     * Applies an impulse to a body by index in a body set. Does not wake the body up.
     */
    public static void ApplyImpulse(BodySet set, int index, Vector3 impulse, Vector3 impulseOffset) {
        BodyProperties.BodyDynamics state = set.DynamicsState.get(index);
        ApplyImpulse(impulse, impulseOffset, state.Inertia.Local, state.Motion.Pose, state.Motion.Velocity);
        set.DynamicsState.set(index, state);
    }

    /**
     * Applies an angular impulse to an angular velocity in place. Does not wake the body up.
     */
    public static void ApplyAngularImpulse(Vector3 angularImpulse, Symmetric3x3 inverseInertiaTensor, Vector3 angularVelocity) {
        Vector3 angularVelocityChange = new Vector3();
        Symmetric3x3.TransformWithoutOverlap(angularImpulse, inverseInertiaTensor, angularVelocityChange);
        angularVelocity.X += angularVelocityChange.X;
        angularVelocity.Y += angularVelocityChange.Y;
        angularVelocity.Z += angularVelocityChange.Z;
    }

    /**
     * Applies an impulse to a linear velocity in place. Does not wake the body up.
     */
    public static void ApplyLinearImpulse(Vector3 impulse, float inverseMass, Vector3 linearVelocity) {
        linearVelocity.X += impulse.X * inverseMass;
        linearVelocity.Y += impulse.Y * inverseMass;
        linearVelocity.Z += impulse.Z * inverseMass;
    }

    /**
     * Gets whether the body reference exists within the body set.
     */
    public boolean Exists() {
        if (Bodies == null) return false;
        return Bodies.BodyExists(Handle);
    }

    /**
     * Gets the body's memory location stored in the handle to location mapping.
     */
    public Bodies.BodyMemoryLocation MemoryLocation() {
        Bodies.ValidateExistingHandle(Handle);
        return Bodies.HandleToLocation.get(Handle.Value);
    }

    /**
     * Gets whether the body is in the active set.
     */
    public boolean Awake() {
        return MemoryLocation().SetIndex == 0;
    }

    /**
     * Sets whether the body is in the active set.
     * Setting this to true will attempt to wake the body; setting it to false will force the body and any constraint-connected bodies asleep.
     */
    public void setAwake(boolean value) {
        if (Awake()) {
            if (!value) {
                Bodies.sleeper.Sleep(MemoryLocation().Index);
            }
        } else {
            if (value) {
                Bodies.awakener.AwakenBody(Handle);
            }
        }
    }

    /**
     * Gets a copy of the body's velocity.
     */
    public BodyVelocity Velocity() {
        Bodies.BodyMemoryLocation loc = MemoryLocation();
        return Bodies.Sets[loc.SetIndex].DynamicsState.get(loc.Index).Motion.Velocity;
    }

    /**
     * Writes the body's velocity directly into off-heap memory.
     */
    public void setVelocity(BodyVelocity velocity) {
        Bodies.BodyMemoryLocation loc = MemoryLocation();
        BodySet set = Bodies.Sets[loc.SetIndex];
        BodyProperties.BodyDynamics dyn = set.DynamicsState.get(loc.Index);
        dyn.Motion.Velocity = velocity.copy();
        set.DynamicsState.set(loc.Index, dyn);
    }

    /**
     * Gets a copy of the body's pose.
     */
    public RigidPose Pose() {
        Bodies.BodyMemoryLocation loc = MemoryLocation();
        return Bodies.Sets[loc.SetIndex].DynamicsState.get(loc.Index).Motion.Pose;
    }

    /**
     * Writes the body's pose directly into off-heap memory.
     */
    public void setPose(RigidPose pose) {
        Bodies.BodyMemoryLocation loc = MemoryLocation();
        BodySet set = Bodies.Sets[loc.SetIndex];
        BodyProperties.BodyDynamics dyn = set.DynamicsState.get(loc.Index);
        dyn.Motion.Pose = pose.copy();
        set.DynamicsState.set(loc.Index, dyn);
    }

    /**
     * Gets a copy of the body's motion state, including both pose and velocity.
     */
    public BodyProperties.MotionState MotionState() {
        Bodies.BodyMemoryLocation loc = MemoryLocation();
        return Bodies.Sets[loc.SetIndex].DynamicsState.get(loc.Index).Motion;
    }

    /**
     * Sets the body's motion state directly in off-heap memory.
     */
    public void setMotionState(BodyProperties.MotionState motion) {
        Bodies.BodyMemoryLocation loc = MemoryLocation();
        BodySet set = Bodies.Sets[loc.SetIndex];
        BodyProperties.BodyDynamics dyn = set.DynamicsState.get(loc.Index);
        dyn.Motion.Pose = motion.Pose.copy();
        dyn.Motion.Velocity = motion.Velocity.copy();
        set.DynamicsState.set(loc.Index, dyn);
    }

    /**
     * Gets a copy of the body's solver-relevant state, including pose, velocity, and inertia.
     */
    public BodyProperties.BodyDynamics Dynamics() {
        Bodies.BodyMemoryLocation loc = MemoryLocation();
        return Bodies.Sets[loc.SetIndex].DynamicsState.get(loc.Index);
    }

    /**
     * Sets the body's solver-relevant state directly in off-heap memory.
     */
    public void setDynamics(BodyProperties.BodyDynamics dynamics) {
        Bodies.BodyMemoryLocation loc = MemoryLocation();
        Bodies.Sets[loc.SetIndex].DynamicsState.set(loc.Index, dynamics);
    }

    /**
     * Gets a copy of the body's collidable.
     */
    public Collidable Collidable() {
        Bodies.BodyMemoryLocation loc = MemoryLocation();
        return Bodies.Sets[loc.SetIndex].Collidables.get(loc.Index);
    }

    /**
     * Sets the body's collidable data in off-heap memory.
     */
    public void setCollidable(Collidable collidable) {
        Bodies.BodyMemoryLocation loc = MemoryLocation();
        Bodies.Sets[loc.SetIndex].Collidables.set(loc.Index, collidable);
    }

    /**
     * Gets a copy of the body's local inertia.
     */
    public BodyInertia LocalInertia() {
        Bodies.BodyMemoryLocation loc = MemoryLocation();
        return Bodies.Sets[loc.SetIndex].DynamicsState.get(loc.Index).Inertia.Local;
    }

    /**
     * Gets a copy of the body's activity state.
     */
    public BodyProperties.BodyActivity Activity() {
        Bodies.BodyMemoryLocation loc = MemoryLocation();
        return Bodies.Sets[loc.SetIndex].Activity.get(loc.Index);
    }

    /**
     * Sets the body's activity state in off-heap memory.
     */
    public void setActivity(BodyProperties.BodyActivity activity) {
        Bodies.BodyMemoryLocation loc = MemoryLocation();
        Bodies.Sets[loc.SetIndex].Activity.set(loc.Index, activity);
    }

    /**
     * Gets a reference to the list of the body's connected constraints.
     */
    public QuickList<BodySet.BodyConstraintReference> Constraints() {
        Bodies.BodyMemoryLocation loc = MemoryLocation();
        return Bodies.Sets[loc.SetIndex].Constraints[loc.Index];
    }

    /**
     * Gets a {@link CollidableReference} for this body.
     */
    public CollidableReference CollidableReference() {
        return new CollidableReference(Kinematic() ? CollidableReference.CollidableMobility.Kinematic : CollidableReference.CollidableMobility.Dynamic, Handle);
    }

    /**
     * Gets whether the body is kinematic, meaning its inverse inertia and mass are all zero.
     */
    public boolean Kinematic() {
        return net.chiretallyn.bepu.physics.Bodies.IsKinematic(LocalInertia());
    }

    /**
     * Gets whether the body has locked inertia, meaning its inverse inertia tensor is zero.
     */
    public boolean HasLockedInertia() {
        return net.chiretallyn.bepu.physics.Bodies.HasLockedInertia(LocalInertia().InverseInertiaTensor);
    }

    /**
     * If the body is dynamic, turns the body kinematic by setting all inverse inertia and mass values to zero and activates it.
     * Any constraints connected to the body that now only contain kinematic references are removed.
     */
    public void BecomeKinematic() {
        if (!Kinematic()) {
            Bodies.SetLocalInertia(Handle, new BodyInertia());
        }
    }

    /**
     * Sets the body's local inertia to the provided inertia. Wakes up the body and correctly handles any transition between dynamic and kinematic states.
     */
    public void SetLocalInertia(BodyInertia localInertia) {
        Bodies.SetLocalInertia(Handle, localInertia);
    }

    /**
     * Computes the world space inverse inertia tensor for the body based on the LocalInertia and Pose.
     */
    public void ComputeInverseInertia(Symmetric3x3 inverseInertia) {
        Bodies.BodyMemoryLocation loc = MemoryLocation();
        BodyProperties.BodyDynamics state = Bodies.Sets[loc.SetIndex].DynamicsState.get(loc.Index);
        PoseIntegration.RotateInverseInertia(state.Inertia.Local.InverseInertiaTensor, state.Motion.Pose.Orientation, inverseInertia);
    }

    /**
     * Gets a description of the body.
     */
    public BodyDescription GetDescription() {
        return Bodies.GetDescription(Handle);
    }

    /**
     * Sets a body's properties according to a description.
     */
    public void ApplyDescription(BodyDescription description) {
        Bodies.ApplyDescription(Handle, description);
    }

    /**
     * Changes the shape of a body. Properly handles the transition between shapeless and shapeful.
     */
    public void SetShape(TypedIndex newShape) {
        Bodies.SetShape(Handle, newShape);
    }

    /**
     * Gets a copy of the body's bounding box. If the body has no shape, the bounding box has a min at Float.MAX_VALUE and a max at -Float.MAX_VALUE.
     */
    public BoundingBox BoundingBox() {
        Vector3 min = new Vector3();
        Vector3 max = new Vector3();
        if (GetBoundsFromBroadPhase(min, max)) {
            return new BoundingBox(min, max);
        }
        return new BoundingBox(new Vector3(Float.MAX_VALUE), new Vector3(-Float.MAX_VALUE));
    }

    /**
     * Reads the body's bounding box minimum and maximum from the broad phase.
     *
     * @param min Output minimum corner.
     * @param max Output maximum corner.
     * @return True if the body has a shape and bounds, false otherwise.
     */
    public boolean GetBoundsFromBroadPhase(Vector3 min, Vector3 max) {
        Bodies.BodyMemoryLocation loc = MemoryLocation();
        Collidable collidable = Bodies.Sets[loc.SetIndex].Collidables.get(loc.Index);
        if (collidable.Shape.Exists()) {
            if (loc.SetIndex == 0) {
                Bodies.broadPhase.GetActiveBounds(collidable.BroadPhaseIndex, min, max);
            } else {
                Bodies.broadPhase.GetStaticBounds(collidable.BroadPhaseIndex, min, max);
            }
            return true;
        }
        return false;
    }

    /**
     * Updates the body's bounds in the broad phase for its current state. Does not include velocity expansion.
     */
    public void UpdateBounds() {
        Bodies.UpdateBounds(Handle);
    }

    /**
     * Applies an impulse to this body at the given world space offset. Does not modify activity states.
     */
    public void ApplyImpulse(Vector3 impulse, Vector3 impulseOffset) {
        Bodies.BodyMemoryLocation loc = MemoryLocation();
        ApplyImpulse(Bodies.Sets[loc.SetIndex], loc.Index, impulse, impulseOffset);
    }

    /**
     * Applies an impulse to this body's linear velocity. Does not wake the body up.
     */
    public void ApplyLinearImpulse(Vector3 impulse) {
        Bodies.BodyMemoryLocation loc = MemoryLocation();
        BodySet set = Bodies.Sets[loc.SetIndex];
        BodyProperties.BodyDynamics state = set.DynamicsState.get(loc.Index);
        ApplyLinearImpulse(impulse, state.Inertia.Local.InverseMass, state.Motion.Velocity.Linear);
        set.DynamicsState.set(loc.Index, state);
    }

    /**
     * Computes the velocity of a world space offset point attached to the body.
     */
    public void GetVelocityForOffset(Vector3 offset, Vector3 velocity) {
        BodyVelocity vel = Velocity();
        Vector3 cross = Vector3.Cross(vel.Angular, offset);
        velocity.X = vel.Linear.X + cross.X;
        velocity.Y = vel.Linear.Y + cross.Y;
        velocity.Z = vel.Linear.Z + cross.Z;
    }

    /**
     * Applies an angular impulse to this body's angular velocity. Does not wake the body up.
     */
    public void ApplyAngularImpulse(Vector3 angularImpulse) {
        Bodies.BodyMemoryLocation loc = MemoryLocation();
        BodySet set = Bodies.Sets[loc.SetIndex];
        BodyProperties.BodyDynamics state = set.DynamicsState.get(loc.Index);
        Symmetric3x3 inverseInertia = new Symmetric3x3();
        PoseIntegration.RotateInverseInertia(state.Inertia.Local.InverseInertiaTensor, state.Motion.Pose.Orientation, inverseInertia);
        ApplyAngularImpulse(angularImpulse, inverseInertia, state.Motion.Velocity.Angular);
        set.DynamicsState.set(loc.Index, state);
    }
}
