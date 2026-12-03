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

import net.chiretallyn.bepu.utilities.memory.UnmanagedCodec;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/**
 * Container for remaining {@code BodyProperties.cs} structs:
 * {@link MotionState}, {@link BodyInertias}, {@link BodyDynamics}, {@link BodyActivity},
 * {@link RigidPoseWide}, {@link BodyVelocityWide}, and {@link BodyInertia.BodyInertiaWide}.
 */
public final class BodyProperties {

    private BodyProperties() {
    }

    /**
     * Describes the pose and velocity of a body (64-byte native layout).
     */
    public static final class MotionState {
        public static final int BYTE_SIZE = 64;
        public static final UnmanagedCodec<MotionState> CODEC = new UnmanagedCodec<>() {
            @Override
            public int byteSize() {
                return BYTE_SIZE;
            }

            @Override
            public MotionState read(MemorySegment seg, long off) {
                MotionState m = new MotionState();
                RigidPose.readInto(seg, off, m.Pose);
                BodyVelocity.readInto(seg, off + 32, m.Velocity);
                return m;
            }

            @Override
            public void write(MemorySegment seg, long off, MotionState v) {
                if (v == null) seg.asSlice(off, BYTE_SIZE).fill((byte) 0);
                else {
                    RigidPose.writeTo(seg, off, v.Pose);
                    BodyVelocity.writeTo(seg, off + 32, v.Velocity);
                }
            }
        };
        public RigidPose Pose = new RigidPose();
        public BodyVelocity Velocity = new BodyVelocity();

        public MotionState() {
        }

        public MotionState(RigidPose pose, BodyVelocity velocity) {
            this.Pose = pose.copy();
            this.Velocity = velocity.copy();
        }

        @Override
        public String toString() {
            return "Pose: " + Pose + ", Velocity: " + Velocity;
        }
    }

    /**
     * Stores the local and world views of a body's inertia (64-byte native layout).
     */
    public static final class BodyInertias {
        public static final int BYTE_SIZE = 64;
        public static final UnmanagedCodec<BodyInertias> CODEC = new UnmanagedCodec<>() {
            @Override
            public int byteSize() {
                return BYTE_SIZE;
            }

            @Override
            public BodyInertias read(MemorySegment seg, long off) {
                BodyInertias bi = new BodyInertias();
                BodyInertia.readInto(seg, off, bi.Local);
                BodyInertia.readInto(seg, off + 32, bi.World);
                return bi;
            }

            @Override
            public void write(MemorySegment seg, long off, BodyInertias v) {
                if (v == null) seg.asSlice(off, BYTE_SIZE).fill((byte) 0);
                else {
                    BodyInertia.writeTo(seg, off, v.Local);
                    BodyInertia.writeTo(seg, off + 32, v.World);
                }
            }
        };
        public BodyInertia Local = new BodyInertia();
        public BodyInertia World = new BodyInertia();

        @Override
        public String toString() {
            return "Local: " + Local + ", World: " + World;
        }
    }

    /**
     * Stores all body information needed by the solver together (128-byte cache-line-paired layout).
     */
    public static final class BodyDynamics {
        public static final int BYTE_SIZE = 128;
        public static final UnmanagedCodec<BodyDynamics> CODEC = new UnmanagedCodec<>() {
            @Override
            public int byteSize() {
                return BYTE_SIZE;
            }

            @Override
            public BodyDynamics read(MemorySegment seg, long off) {
                BodyDynamics bd = new BodyDynamics();
                RigidPose.readInto(seg, off, bd.Motion.Pose);
                BodyVelocity.readInto(seg, off + 32, bd.Motion.Velocity);
                BodyInertia.readInto(seg, off + 64, bd.Inertia.Local);
                BodyInertia.readInto(seg, off + 96, bd.Inertia.World);
                return bd;
            }

            @Override
            public void write(MemorySegment seg, long off, BodyDynamics v) {
                if (v == null) seg.asSlice(off, BYTE_SIZE).fill((byte) 0);
                else {
                    RigidPose.writeTo(seg, off, v.Motion.Pose);
                    BodyVelocity.writeTo(seg, off + 32, v.Motion.Velocity);
                    BodyInertia.writeTo(seg, off + 64, v.Inertia.Local);
                    BodyInertia.writeTo(seg, off + 96, v.Inertia.World);
                }
            }
        };
        public MotionState Motion = new MotionState();
        public BodyInertias Inertia = new BodyInertias();

        @Override
        public String toString() {
            return "Motion: " + Motion + ", Inertia: " + Inertia;
        }
    }

    /**
     * Describes how a body sleeps, and its current state with respect to sleeping (8-byte native layout).
     */
    public static final class BodyActivity {
        public static final int BYTE_SIZE = 8;
        public static final UnmanagedCodec<BodyActivity> CODEC = new UnmanagedCodec<>() {
            @Override
            public int byteSize() {
                return BYTE_SIZE;
            }

            @Override
            public BodyActivity read(MemorySegment seg, long off) {
                BodyActivity a = new BodyActivity();
                a.SleepThreshold = seg.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off);
                a.MinimumTimestepsUnderThreshold = seg.get(ValueLayout.JAVA_BYTE, off + 4) & 0xFF;
                a.TimestepsUnderThresholdCount = seg.get(ValueLayout.JAVA_BYTE, off + 5) & 0xFF;
                a.SleepCandidate = seg.get(ValueLayout.JAVA_BYTE, off + 6) != 0;
                return a;
            }

            @Override
            public void write(MemorySegment seg, long off, BodyActivity v) {
                if (v == null) seg.asSlice(off, BYTE_SIZE).fill((byte) 0);
                else {
                    seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off, v.SleepThreshold);
                    seg.set(ValueLayout.JAVA_BYTE, off + 4, (byte) v.MinimumTimestepsUnderThreshold);
                    seg.set(ValueLayout.JAVA_BYTE, off + 5, (byte) v.TimestepsUnderThresholdCount);
                    seg.set(ValueLayout.JAVA_BYTE, off + 6, (byte) (v.SleepCandidate ? 1 : 0));
                    seg.set(ValueLayout.JAVA_BYTE, off + 7, (byte) 0);
                }
            }
        };
        public float SleepThreshold;
        public int MinimumTimestepsUnderThreshold;
        public int TimestepsUnderThresholdCount;
        public boolean SleepCandidate;

        public BodyActivity() {
        }

        public BodyActivity(float sleepThreshold, int minimumTimestepsUnderThreshold) {
            this.SleepThreshold = sleepThreshold;
            this.MinimumTimestepsUnderThreshold = minimumTimestepsUnderThreshold;
        }
    }
}
