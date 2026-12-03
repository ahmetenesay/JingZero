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
package net.chiretallyn.bepu.physics.collidables;

import net.chiretallyn.bepu.utilities.memory.UnmanagedCodec;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/**
 * Description of a collidable used by a body living in the broad phase and able to generate collision pairs.
 */
public final class Collidable {

    public static final int BYTE_SIZE = 32;
    public static final UnmanagedCodec<Collidable> CODEC = new UnmanagedCodec<>() {
        @Override
        public int byteSize() {
            return BYTE_SIZE;
        }

        @Override
        public Collidable read(MemorySegment seg, long off) {
            Collidable c = new Collidable();
            c.Shape = TypedIndex.fromPacked(seg.get(ValueLayout.JAVA_INT_UNALIGNED, off));
            c.Continuity = new ContinuousDetection(
                    ContinuousDetectionMode.fromInt(seg.get(ValueLayout.JAVA_INT_UNALIGNED, off + 4)),
                    seg.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 8),
                    seg.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 12));
            c.MinimumSpeculativeMargin = seg.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 16);
            c.MaximumSpeculativeMargin = seg.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 20);
            c.SpeculativeMargin = seg.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 24);
            c.BroadPhaseIndex = seg.get(ValueLayout.JAVA_INT_UNALIGNED, off + 28);
            return c;
        }

        @Override
        public void write(MemorySegment seg, long off, Collidable v) {
            if (v == null) {
                seg.asSlice(off, BYTE_SIZE).fill((byte) 0);
                return;
            }
            seg.set(ValueLayout.JAVA_INT_UNALIGNED, off, v.Shape != null ? v.Shape.Packed : 0);
            ContinuousDetection cd = v.Continuity != null ? v.Continuity : ContinuousDetection.Discrete();
            seg.set(ValueLayout.JAVA_INT_UNALIGNED, off + 4, cd.Mode.value);
            seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 8, cd.MinimumSweepTimestep);
            seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 12, cd.SweepConvergenceThreshold);
            seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 16, v.MinimumSpeculativeMargin);
            seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 20, v.MaximumSpeculativeMargin);
            seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 24, v.SpeculativeMargin);
            seg.set(ValueLayout.JAVA_INT_UNALIGNED, off + 28, v.BroadPhaseIndex);
        }
    };
    public TypedIndex Shape;
    public ContinuousDetection Continuity;
    public float MinimumSpeculativeMargin;
    public float MaximumSpeculativeMargin;
    public float SpeculativeMargin;
    public int BroadPhaseIndex;
    public Collidable() {
        this.Shape = TypedIndex.DEFAULT;
        this.Continuity = ContinuousDetection.Discrete();
        this.BroadPhaseIndex = -1;
    }
    /**
     * Defines how a collidable will handle collision detection in the presence of velocity.
     */
    public enum ContinuousDetectionMode {
        Discrete(0),
        Passive(1),
        Continuous(2);

        public final int value;

        ContinuousDetectionMode(int value) {
            this.value = value;
        }

        public static ContinuousDetectionMode fromInt(int v) {
            return switch (v) {
                case 0 -> Discrete;
                case 1 -> Passive;
                case 2 -> Continuous;
                default -> Discrete;
            };
        }

        public static ContinuousDetectionMode fromValue(int v) {
            return fromInt(v);
        }
    }

    /**
     * Defines how a collidable handles collisions with significant velocity.
     */
    public static final class ContinuousDetection {
        public ContinuousDetectionMode Mode;
        public float MinimumSweepTimestep;
        public float SweepConvergenceThreshold;

        public ContinuousDetection() {
            this.Mode = ContinuousDetectionMode.Discrete;
        }

        public ContinuousDetection(ContinuousDetectionMode mode, float minimumSweepTimestep, float sweepConvergenceThreshold) {
            this.Mode = mode;
            this.MinimumSweepTimestep = minimumSweepTimestep;
            this.SweepConvergenceThreshold = sweepConvergenceThreshold;
        }

        public static ContinuousDetection Discrete() {
            return new ContinuousDetection(ContinuousDetectionMode.Discrete, 0f, 0f);
        }

        public static ContinuousDetection Passive() {
            return new ContinuousDetection(ContinuousDetectionMode.Passive, 0f, 0f);
        }

        public static ContinuousDetection Continuous() {
            return Continuous(1e-3f, 1e-3f);
        }

        public static ContinuousDetection Continuous(float minimumSweepTimestep, float sweepConvergenceThreshold) {
            return new ContinuousDetection(ContinuousDetectionMode.Continuous, minimumSweepTimestep, sweepConvergenceThreshold);
        }

        public boolean AllowExpansionBeyondSpeculativeMargin() {
            return Mode.value > 0;
        }

        public ContinuousDetection copy() {
            return new ContinuousDetection(Mode, MinimumSweepTimestep, SweepConvergenceThreshold);
        }
    }
}
