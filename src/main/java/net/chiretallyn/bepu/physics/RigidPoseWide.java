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

import net.chiretallyn.bepu.utilities.QuaternionWide;
import net.chiretallyn.bepu.utilities.Vector3Wide;

/**
 * Wide SIMD bundle of {@link RigidPose}.
 */
public final class RigidPoseWide {
    public Vector3Wide Position;
    public QuaternionWide Orientation;

    public RigidPoseWide() {
        this.Position = new Vector3Wide();
        this.Orientation = new QuaternionWide();
    }

    public static void Broadcast(RigidPose pose, RigidPoseWide poses) {
        Vector3Wide.Broadcast(pose.Position, poses.Position);
        QuaternionWide.Broadcast(pose.Orientation, poses.Orientation);
    }

    public static void WriteFirst(RigidPose pose, RigidPoseWide poses) {
        Vector3Wide.WriteFirst(pose.Position, poses.Position);
        QuaternionWide.WriteFirst(pose.Orientation, poses.Orientation);
    }

    public static void WriteSlot(RigidPose pose, int slotIndex, RigidPoseWide poses) {
        Vector3Wide.WriteSlot(pose.Position, slotIndex, poses.Position);
        QuaternionWide.WriteSlot(pose.Orientation, slotIndex, poses.Orientation);
    }

    public static void ReadFirst(RigidPoseWide poses, RigidPose pose) {
        Vector3Wide.ReadFirst(poses.Position, pose.Position);
        QuaternionWide.ReadFirst(poses.Orientation, pose.Orientation);
    }

    public static void ReadSlot(RigidPoseWide poses, int slotIndex, RigidPose pose) {
        Vector3Wide.ReadSlot(poses.Position, slotIndex, pose.Position);
        QuaternionWide.ReadSlot(poses.Orientation, slotIndex, pose.Orientation);
    }
}
