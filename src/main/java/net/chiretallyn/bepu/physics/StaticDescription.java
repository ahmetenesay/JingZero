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
import net.chiretallyn.bepu.physics.collidables.TypedIndex;
import net.chiretallyn.bepu.utilities.Quaternion;
import net.chiretallyn.bepu.utilities.Vector3;

/**
 * Describes the properties of a static object. When added to a simulation, static objects can collide but have no velocity and will not move in response to forces.
 * <p>Source: {@code BepuPhysics/StaticDescription.cs}</p>
 */
public final class StaticDescription {
    /**
     * Position and orientation of the static.
     */
    public RigidPose Pose = RigidPose.Identity();
    /**
     * Shape of the static.
     */
    public TypedIndex Shape = new TypedIndex();
    /**
     * Continuous collision detection settings for the static.
     */
    public Collidable.ContinuousDetection Continuity = Collidable.ContinuousDetection.Discrete();

    public StaticDescription() {
    }

    /**
     * Builds a new static description.
     *
     * @param pose       Pose of the static collidable.
     * @param shape      Shape of the static.
     * @param continuity Continuous collision detection settings for the static.
     */
    public StaticDescription(RigidPose pose, TypedIndex shape, Collidable.ContinuousDetection continuity) {
        this.Pose = pose.copy();
        this.Shape = shape;
        this.Continuity = continuity != null ? continuity.copy() : Collidable.ContinuousDetection.Discrete();
    }

    /**
     * Builds a new static description with {@link Collidable.ContinuousDetectionMode#Discrete} continuity.
     *
     * @param pose  Pose of the static collidable.
     * @param shape Shape of the static.
     */
    public StaticDescription(RigidPose pose, TypedIndex shape) {
        this(pose, shape, Collidable.ContinuousDetection.Discrete());
    }

    /**
     * Builds a new static description.
     *
     * @param position    Position of the static.
     * @param orientation Orientation of the static.
     * @param shape       Shape of the static.
     * @param continuity  Continuous collision detection settings for the static.
     */
    public StaticDescription(Vector3 position, Quaternion orientation, TypedIndex shape, Collidable.ContinuousDetection continuity) {
        this.Pose = new RigidPose(position, orientation);
        this.Shape = shape;
        this.Continuity = continuity != null ? continuity.copy() : Collidable.ContinuousDetection.Discrete();
    }

    /**
     * Builds a new static description with {@link Collidable.ContinuousDetectionMode#Discrete} continuity.
     *
     * @param position    Position of the static.
     * @param orientation Orientation of the static.
     * @param shape       Shape of the static.
     */
    public StaticDescription(Vector3 position, Quaternion orientation, TypedIndex shape) {
        this(position, orientation, shape, Collidable.ContinuousDetection.Discrete());
    }
}
