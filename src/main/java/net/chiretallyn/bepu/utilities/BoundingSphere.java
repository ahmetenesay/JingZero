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
package net.chiretallyn.bepu.utilities;

import net.chiretallyn.bepu.utilities.memory.UnmanagedCodec;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/**
 * Provides XNA-like bounding sphere functionality.
 * <p>Source: {@code BepuUtilities/BoundingSphere.cs}</p>
 */
public final class BoundingSphere {

    public static final UnmanagedCodec<BoundingSphere> CODEC = new UnmanagedCodec<>() {
        @Override
        public int byteSize() {
            return 16;
        }

        @Override
        public int alignment() {
            return 4;
        }

        @Override
        public BoundingSphere create() {
            return new BoundingSphere();
        }

        @Override
        public void read(MemorySegment seg, long off, BoundingSphere dst) {
            Vector3.CODEC.read(seg, off, dst.Center);
            dst.Radius = seg.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 12L);
        }

        @Override
        public void write(MemorySegment seg, long off, BoundingSphere src) {
            Vector3.CODEC.write(seg, off, src.Center);
            seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off + 12L, src.Radius);
        }
    };

    /**
     * Location of the center of the sphere.
     */
    public final Vector3 Center;
    /**
     * Radius of the sphere.
     */
    public float Radius;

    public BoundingSphere() {
        this.Center = new Vector3();
    }

    /**
     * Constructs a new bounding sphere.
     *
     * @param center Location of the center of the sphere.
     * @param radius Radius of the sphere.
     */
    public BoundingSphere(Vector3 center, float radius) {
        this.Center = new Vector3(center);
        this.Radius = radius;
    }
}
