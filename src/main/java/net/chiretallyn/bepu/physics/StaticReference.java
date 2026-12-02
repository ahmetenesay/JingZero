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
import net.chiretallyn.bepu.utilities.Vector3;

/**
 * Convenience structure for directly referring to a static's properties.
 * <p>Source: {@code BepuPhysics/StaticReference.cs}</p>
 */
public final class StaticReference {
    /**
     * Handle of the static that this reference refers to.
     */
    public StaticHandle Handle;
    /**
     * The collection containing the static.
     */
    public Statics Statics;

    /**
     * Constructs a new static reference.
     *
     * @param handle  Handle of the static to refer to.
     * @param statics Collection containing the static.
     */
    public StaticReference(StaticHandle handle, Statics statics) {
        this.Handle = handle;
        this.Statics = statics;
    }

    /**
     * Gets whether the static reference exists within the static set.
     */
    public boolean Exists() {
        if (Statics == null || Handle.Value < 0 || Handle.Value >= Statics.HandleToIndex.Length()) {
            return false;
        }
        int idx = Statics.HandleToIndex.get(Handle.Value);
        return idx >= 0 && idx < Statics.Count && Statics.IndexToHandle.get(idx).Value == Handle.Value;
    }

    /**
     * Gets the static's index in the statics collection.
     */
    public int Index() {
        return Statics.HandleToIndex.get(Handle.Value);
    }

    /**
     * Gets a copy of the static's data.
     */
    public Statics.Static Static() {
        return Statics.GetDirectReference(Handle);
    }

    /**
     * Gets the static's pose.
     */
    public RigidPose Pose() {
        return Statics.GetDirectReference(Handle).Pose;
    }

    /**
     * Sets the static's pose in off-heap storage.
     */
    public void setPose(RigidPose pose) {
        Statics.Static s = Statics.GetDirectReference(Handle);
        s.Pose = pose.copy();
        Statics.SetDirectReference(Handle, s);
    }

    /**
     * Gets the static's collision continuity settings.
     */
    public Collidable.ContinuousDetection Continuity() {
        return Statics.GetDirectReference(Handle).Continuity;
    }

    /**
     * Sets the static's collision continuity settings.
     */
    public void setContinuity(Collidable.ContinuousDetection continuity) {
        Statics.Static s = Statics.GetDirectReference(Handle);
        s.Continuity = continuity.copy();
        Statics.SetDirectReference(Handle, s);
    }

    /**
     * Gets the shape used by the static.
     */
    public TypedIndex Shape() {
        return Statics.GetDirectReference(Handle).Shape;
    }

    /**
     * Gets a {@link CollidableReference} for this static.
     */
    public CollidableReference CollidableReference() {
        return new CollidableReference(Handle);
    }

    /**
     * Gets a description of the static.
     */
    public StaticDescription GetDescription() {
        return Statics.GetDescription(Handle);
    }

    /**
     * Sets a static's properties according to a description.
     */
    public void ApplyDescription(StaticDescription description) {
        Statics.ApplyDescription(Handle, description);
    }

    /**
     * Changes the shape of a static.
     */
    public void SetShape(TypedIndex newShape) {
        Statics.SetShape(Handle, newShape);
    }

    /**
     * Gets a copy of the static's bounding box.
     */
    public BoundingBox BoundingBox() {
        Vector3 min = new Vector3();
        Vector3 max = new Vector3();
        GetBoundsFromBroadPhase(min, max);
        return new BoundingBox(min, max);
    }

    /**
     * Reads the static's bounding box minimum and maximum from the broad phase.
     */
    public void GetBoundsFromBroadPhase(Vector3 min, Vector3 max) {
        int index = Index();
        Statics.Static collidable = Statics.get(index);
        assert collidable.Shape.Exists() : "Statics must have a shape.";
        Statics.broadPhase.GetStaticBounds(collidable.BroadPhaseIndex, min, max);
    }

    /**
     * Updates the static's bounds in the broad phase for its current state.
     */
    public void UpdateBounds() {
        Statics.UpdateBounds(Handle);
    }
}
