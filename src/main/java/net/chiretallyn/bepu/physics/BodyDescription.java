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

import net.chiretallyn.bepu.physics.collidables.CollidableDescription;
import net.chiretallyn.bepu.physics.collidables.IConvexShape;
import net.chiretallyn.bepu.physics.collidables.Shapes;

/**
 * Describes a body's state, including {@link BodyActivityDescription}.
 * <p>Source: {@code BepuPhysics/BodyDescription.cs}</p>
 */
public final class BodyDescription {

    /**
     * Position and orientation of the body.
     */
    public RigidPose Pose = RigidPose.Identity();
    /**
     * Linear and angular velocity of the body.
     */
    public BodyVelocity Velocity = new BodyVelocity();
    /**
     * Mass and inertia tensor of the body.
     */
    public BodyInertia LocalInertia = new BodyInertia();
    /**
     * Shape and collision detection settings for the body.
     */
    public CollidableDescription Collidable = new CollidableDescription();
    /**
     * Sleeping settings for the body.
     */
    public BodyActivityDescription Activity = new BodyActivityDescription();
    public BodyDescription() {
    }

    /**
     * Computes a decent default speculative margin for a shape based on its minimum and maximum radii.
     *
     * @param <TShape> Type of the shape to compute a speculative margin for.
     * @param shape    Shape to compute a speculative margin for.
     * @return Speculative margin for the given shape.
     */
    public static <TShape extends IConvexShape> float GetDefaultSpeculativeMargin(TShape shape) {
        float[] expansion = new float[2];
        shape.ComputeAngularExpansionData(expansion);
        float maximumRadius = expansion[0];
        float maximumAngularExpansion = expansion[1];
        float minimumRadius = maximumRadius - maximumAngularExpansion;
        return 0.1f * (float) Math.sqrt(Math.max(0.0f, maximumRadius * minimumRadius));
    }

    /**
     * Computes a decent default activity description for a shape.
     *
     * @param <TShape> Type of the shape to create an activity description for.
     * @param shape    Shape to create an activity description for.
     * @return Default activity description for the given shape.
     */
    public static <TShape extends IConvexShape> BodyActivityDescription GetDefaultActivity(TShape shape) {
        float[] expansion = new float[2];
        shape.ComputeAngularExpansionData(expansion);
        float maximumRadius = expansion[0];
        float maximumAngularExpansion = expansion[1];
        float minimumRadius = maximumRadius - maximumAngularExpansion;
        return new BodyActivityDescription(minimumRadius * minimumRadius * 0.1f, (byte) 32);
    }

    /**
     * Creates a dynamic body description.
     *
     * @param pose       Pose of the body.
     * @param velocity   Initial velocity of the body.
     * @param inertia    Local inertia of the body.
     * @param collidable Collidable to associate with the body.
     * @param activity   Activity settings for the body.
     * @return Constructed description for the body.
     */
    public static BodyDescription CreateDynamic(RigidPose pose, BodyVelocity velocity, BodyInertia inertia, CollidableDescription collidable, BodyActivityDescription activity) {
        BodyDescription description = new BodyDescription();
        description.Pose = pose.copy();
        description.Velocity = velocity != null ? velocity.copy() : new BodyVelocity();
        description.LocalInertia = inertia != null ? inertia.copy() : new BodyInertia();
        description.Collidable = collidable != null ? collidable.copy() : new CollidableDescription();
        description.Activity = activity != null ? activity.copy() : new BodyActivityDescription();
        return description;
    }

    /**
     * Creates a dynamic body description with zero initial velocity.
     *
     * @param pose       Pose of the body.
     * @param inertia    Local inertia of the body.
     * @param collidable Collidable to associate with the body.
     * @param activity   Activity settings for the body.
     * @return Constructed description for the body.
     */
    public static BodyDescription CreateDynamic(RigidPose pose, BodyInertia inertia, CollidableDescription collidable, BodyActivityDescription activity) {
        return CreateDynamic(pose, new BodyVelocity(), inertia, collidable, activity);
    }

    /**
     * Creates a dynamic body description with collidable, inertia, and activity descriptions generated from a convex shape.
     * Adds the shape to the given shape set.
     *
     * @param <TConvexShape> Type of the shape to create a body for.
     * @param pose           Pose of the body.
     * @param velocity       Initial velocity of the body.
     * @param mass           Mass of the body. The inertia tensor will be calculated based on this mass and the shape.
     * @param shapes         Shape collection to add the shape to.
     * @param shape          Shape to add to the shape set and to create the body from.
     * @return Constructed description for the body.
     */
    public static <TConvexShape extends IConvexShape> BodyDescription CreateConvexDynamic(RigidPose pose, BodyVelocity velocity, float mass, Shapes shapes, TConvexShape shape) {
        BodyDescription description = new BodyDescription();
        description.Pose = pose.copy();
        description.Velocity = velocity != null ? velocity.copy() : new BodyVelocity();
        description.Activity = GetDefaultActivity(shape);
        description.Collidable = new CollidableDescription(shapes.Add(shape));
        description.LocalInertia = shape.ComputeInertia(mass);
        return description;
    }

    /**
     * Creates a dynamic body description with zero initial velocity and collidable, inertia, and activity descriptions generated from a convex shape.
     * Adds the shape to the given shape set.
     *
     * @param <TConvexShape> Type of the shape to create a body for.
     * @param pose           Pose of the body.
     * @param mass           Mass of the body.
     * @param shapes         Shape collection to add the shape to.
     * @param shape          Shape to add to the shape set and to create the body from.
     * @return Constructed description for the body.
     */
    public static <TConvexShape extends IConvexShape> BodyDescription CreateConvexDynamic(RigidPose pose, float mass, Shapes shapes, TConvexShape shape) {
        return CreateConvexDynamic(pose, new BodyVelocity(), mass, shapes, shape);
    }

    /**
     * Creates a kinematic body description.
     *
     * @param pose       Pose of the body.
     * @param velocity   Initial velocity of the body.
     * @param collidable Collidable to associate with the body.
     * @param activity   Activity settings for the body.
     * @return Constructed description for the body.
     */
    public static BodyDescription CreateKinematic(RigidPose pose, BodyVelocity velocity, CollidableDescription collidable, BodyActivityDescription activity) {
        BodyDescription description = new BodyDescription();
        description.Pose = pose.copy();
        description.Velocity = velocity != null ? velocity.copy() : new BodyVelocity();
        description.LocalInertia = new BodyInertia();
        description.Collidable = collidable != null ? collidable.copy() : new CollidableDescription();
        description.Activity = activity != null ? activity.copy() : new BodyActivityDescription();
        return description;
    }

    /**
     * Creates a kinematic body description with zero initial velocity.
     *
     * @param pose       Pose of the body.
     * @param collidable Collidable to associate with the body.
     * @param activity   Activity settings for the body.
     * @return Constructed description for the body.
     */
    public static BodyDescription CreateKinematic(RigidPose pose, CollidableDescription collidable, BodyActivityDescription activity) {
        return CreateKinematic(pose, new BodyVelocity(), collidable, activity);
    }

    /**
     * Creates a kinematic body description with collidable and activity descriptions generated from a convex shape.
     * Adds the shape to the given shape set.
     *
     * @param <TConvexShape> Type of the shape to create a body for.
     * @param pose           Pose of the body.
     * @param velocity       Initial velocity of the body.
     * @param shapes         Shape collection to add the shape to.
     * @param shape          Shape to add to the shape set and to create the body from.
     * @return Constructed description for the body.
     */
    public static <TConvexShape extends IConvexShape> BodyDescription CreateConvexKinematic(RigidPose pose, BodyVelocity velocity, Shapes shapes, TConvexShape shape) {
        BodyDescription description = new BodyDescription();
        description.Pose = pose.copy();
        description.Velocity = velocity != null ? velocity.copy() : new BodyVelocity();
        description.LocalInertia = new BodyInertia();
        description.Activity = GetDefaultActivity(shape);
        description.Collidable = new CollidableDescription(shapes.Add(shape));
        return description;
    }

    /**
     * Creates a kinematic body description with zero initial velocity and collidable and activity descriptions generated from a convex shape.
     * Adds the shape to the given shape set.
     *
     * @param <TConvexShape> Type of the shape to create a body for.
     * @param pose           Pose of the body.
     * @param shapes         Shape collection to add the shape to.
     * @param shape          Shape to add to the shape set and to create the body from.
     * @return Constructed description for the body.
     */
    public static <TConvexShape extends IConvexShape> BodyDescription CreateConvexKinematic(RigidPose pose, Shapes shapes, TConvexShape shape) {
        return CreateConvexKinematic(pose, new BodyVelocity(), shapes, shape);
    }

    /**
     * Describes the thresholds for a body going to sleep.
     */
    public static final class BodyActivityDescription {
        /**
         * Threshold of squared velocity under which the body is allowed to go to sleep.
         * This is compared against {@code dot(linearVelocity, linearVelocity) + dot(angularVelocity, angularVelocity)}.
         */
        public float SleepThreshold;
        /**
         * The number of time steps that the body must be under the sleep threshold before the body becomes a sleep candidate.
         * Note that the body is not guaranteed to go to sleep immediately after meeting this minimum.
         */
        public byte MinimumTimestepCountUnderThreshold;

        public BodyActivityDescription() {
            this.SleepThreshold = 0.01f;
            this.MinimumTimestepCountUnderThreshold = 32;
        }

        /**
         * Creates a body activity description. Uses a {@link #MinimumTimestepCountUnderThreshold} of 32.
         *
         * @param sleepThreshold Threshold of squared velocity under which the body is allowed to go to sleep.
         */
        public BodyActivityDescription(float sleepThreshold) {
            this(sleepThreshold, (byte) 32);
        }

        /**
         * Creates a body activity description.
         *
         * @param sleepThreshold                     Threshold of squared velocity under which the body is allowed to go to sleep.
         * @param minimumTimestepCountUnderThreshold The number of time steps that the body must be under the sleep threshold before the body becomes a sleep candidate.
         */
        public BodyActivityDescription(float sleepThreshold, byte minimumTimestepCountUnderThreshold) {
            this.SleepThreshold = sleepThreshold;
            this.MinimumTimestepCountUnderThreshold = minimumTimestepCountUnderThreshold;
        }

        public BodyActivityDescription copy() {
            return new BodyActivityDescription(SleepThreshold, MinimumTimestepCountUnderThreshold);
        }
    }
}
