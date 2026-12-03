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
package net.chiretallyn.bepu.utilities.memory;

import jdk.incubator.vector.FloatVector;
import jdk.incubator.vector.IntVector;
import net.chiretallyn.bepu.utilities.BepuSimd;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.Objects;

/**
 * Unmanaged struct serialization codec bridging C# {@code where T : unmanaged} value-type memory
 * layouts to Java 25 Panama {@link MemorySegment} off-heap storage without GC boxing.
 *
 * @param <T> Element carrier type represented in unmanaged memory.
 */
public interface UnmanagedCodec<T> {

    /**
     * Codec for raw {@code byte} (1 byte).
     */
    UnmanagedCodec<Byte> BYTE = new UnmanagedCodec<>() {
        @Override
        public int byteSize() {
            return 1;
        }

        @Override
        public int alignment() {
            return 1;
        }

        @Override
        public Byte create() {
            return (byte) 0;
        }

        @Override
        public boolean isPrimitive() {
            return true;
        }

        @Override
        public void read(MemorySegment seg, long off, Byte dst) { /* immutable box; use readNew or Buffer.getByte */ }

        @Override
        public Byte readNew(MemorySegment seg, long off) {
            return seg.get(ValueLayout.JAVA_BYTE, off);
        }

        @Override
        public void write(MemorySegment seg, long off, Byte src) {
            seg.set(ValueLayout.JAVA_BYTE, off, src == null ? 0 : src);
        }
    };
    /**
     * Codec for {@code short} (2 bytes).
     */
    UnmanagedCodec<Short> SHORT = new UnmanagedCodec<>() {
        @Override
        public int byteSize() {
            return 2;
        }

        @Override
        public int alignment() {
            return 2;
        }

        @Override
        public Short create() {
            return (short) 0;
        }

        @Override
        public boolean isPrimitive() {
            return true;
        }

        @Override
        public void read(MemorySegment seg, long off, Short dst) {
        }

        @Override
        public Short readNew(MemorySegment seg, long off) {
            return seg.get(ValueLayout.JAVA_SHORT_UNALIGNED, off);
        }

        @Override
        public void write(MemorySegment seg, long off, Short src) {
            seg.set(ValueLayout.JAVA_SHORT_UNALIGNED, off, src == null ? 0 : src);
        }
    };
    /**
     * Codec for {@code int} (4 bytes).
     */
    UnmanagedCodec<Integer> INT = new UnmanagedCodec<>() {
        @Override
        public int byteSize() {
            return 4;
        }

        @Override
        public int alignment() {
            return 4;
        }

        @Override
        public Integer create() {
            return 0;
        }

        @Override
        public boolean isPrimitive() {
            return true;
        }

        @Override
        public void read(MemorySegment seg, long off, Integer dst) {
        }

        @Override
        public Integer readNew(MemorySegment seg, long off) {
            return seg.get(ValueLayout.JAVA_INT_UNALIGNED, off);
        }

        @Override
        public void write(MemorySegment seg, long off, Integer src) {
            seg.set(ValueLayout.JAVA_INT_UNALIGNED, off, src == null ? 0 : src);
        }
    };
    /**
     * Codec for {@code long} / C# {@code ulong} (8 bytes).
     */
    UnmanagedCodec<Long> LONG = new UnmanagedCodec<>() {
        @Override
        public int byteSize() {
            return 8;
        }

        @Override
        public int alignment() {
            return 8;
        }

        @Override
        public Long create() {
            return 0L;
        }

        @Override
        public boolean isPrimitive() {
            return true;
        }

        @Override
        public void read(MemorySegment seg, long off, Long dst) {
        }

        @Override
        public Long readNew(MemorySegment seg, long off) {
            return seg.get(ValueLayout.JAVA_LONG_UNALIGNED, off);
        }

        @Override
        public void write(MemorySegment seg, long off, Long src) {
            seg.set(ValueLayout.JAVA_LONG_UNALIGNED, off, src == null ? 0L : src);
        }
    };
    /**
     * Codec for {@code float} (4 bytes).
     */
    UnmanagedCodec<Float> FLOAT = new UnmanagedCodec<>() {
        @Override
        public int byteSize() {
            return 4;
        }

        @Override
        public int alignment() {
            return 4;
        }

        @Override
        public Float create() {
            return 0.0f;
        }

        @Override
        public boolean isPrimitive() {
            return true;
        }

        @Override
        public void read(MemorySegment seg, long off, Float dst) {
        }

        @Override
        public Float readNew(MemorySegment seg, long off) {
            return seg.get(ValueLayout.JAVA_FLOAT_UNALIGNED, off);
        }

        @Override
        public void write(MemorySegment seg, long off, Float src) {
            seg.set(ValueLayout.JAVA_FLOAT_UNALIGNED, off, src == null ? 0.0f : src);
        }
    };
    /**
     * Codec for {@code double} (8 bytes).
     */
    UnmanagedCodec<Double> DOUBLE = new UnmanagedCodec<>() {
        @Override
        public int byteSize() {
            return 8;
        }

        @Override
        public int alignment() {
            return 8;
        }

        @Override
        public Double create() {
            return 0.0;
        }

        @Override
        public boolean isPrimitive() {
            return true;
        }

        @Override
        public void read(MemorySegment seg, long off, Double dst) {
        }

        @Override
        public Double readNew(MemorySegment seg, long off) {
            return seg.get(ValueLayout.JAVA_DOUBLE_UNALIGNED, off);
        }

        @Override
        public void write(MemorySegment seg, long off, Double src) {
            seg.set(ValueLayout.JAVA_DOUBLE_UNALIGNED, off, src == null ? 0.0 : src);
        }
    };
    /**
     * Codec for SIMD {@link FloatVector} ({@code BepuSimd.VECTOR_BYTE_SIZE} bytes).
     */
    UnmanagedCodec<FloatVector> FLOAT_VECTOR = new UnmanagedCodec<>() {
        @Override
        public int byteSize() {
            return BepuSimd.VECTOR_BYTE_SIZE;
        }

        @Override
        public int alignment() {
            return BepuSimd.VECTOR_BYTE_SIZE;
        }

        @Override
        public FloatVector create() {
            return BepuSimd.FLOAT_ZERO;
        }

        @Override
        public void read(MemorySegment seg, long off, FloatVector dst) {
        }

        @Override
        public FloatVector readNew(MemorySegment seg, long off) {
            return BepuSimd.loadFloat(seg, off);
        }

        @Override
        public void write(MemorySegment seg, long off, FloatVector src) {
            BepuSimd.storeFloat(seg, off, src == null ? BepuSimd.FLOAT_ZERO : src);
        }
    };
    /**
     * Codec for SIMD {@link IntVector} ({@code BepuSimd.VECTOR_BYTE_SIZE} bytes).
     */
    UnmanagedCodec<IntVector> INT_VECTOR = new UnmanagedCodec<>() {
        @Override
        public int byteSize() {
            return BepuSimd.VECTOR_BYTE_SIZE;
        }

        @Override
        public int alignment() {
            return BepuSimd.VECTOR_BYTE_SIZE;
        }

        @Override
        public IntVector create() {
            return BepuSimd.INT_ZERO;
        }

        @Override
        public void read(MemorySegment seg, long off, IntVector dst) {
        }

        @Override
        public IntVector readNew(MemorySegment seg, long off) {
            return BepuSimd.loadInt(seg, off);
        }

        @Override
        public void write(MemorySegment seg, long off, IntVector src) {
            BepuSimd.storeInt(seg, off, src == null ? BepuSimd.INT_ZERO : src);
        }
    };

    /**
     * Creates a raw fixed-size opaque byte-block codec for arbitrary unmanaged structs.
     */
    static UnmanagedCodec<MemorySegment> opaque(int byteSize, int alignment) {
        return new UnmanagedCodec<>() {
            @Override
            public int byteSize() {
                return byteSize;
            }

            @Override
            public int alignment() {
                return alignment;
            }

            @Override
            public MemorySegment create() {
                return MemorySegment.NULL;
            }

            @Override
            public void read(MemorySegment seg, long off, MemorySegment dst) {
                if (dst != null && !dst.equals(MemorySegment.NULL)) {
                    MemorySegment.copy(seg, off, dst, 0L, byteSize);
                }
            }

            @Override
            public MemorySegment readNew(MemorySegment seg, long off) {
                return seg.asSlice(off, byteSize);
            }

            @Override
            public void write(MemorySegment seg, long off, MemorySegment src) {
                if (src != null && !src.equals(MemorySegment.NULL)) {
                    MemorySegment.copy(src, 0L, seg, off, byteSize);
                }
            }
        };
    }

    /**
     * Size in bytes of a single element ({@code Unsafe.SizeOf<T>()}).
     */
    int byteSize();

    /**
     * Required memory alignment in bytes.
     */
    default int alignment() {
        return Math.min(byteSize(), 16);
    }

    /**
     * Creates a default-initialized carrier instance for reading elements into.
     */
    default T create() {
        return null;
    }

    /**
     * Reads an element from {@code segment} at {@code byteOffset} into {@code dst}.
     */
    default void read(MemorySegment segment, long byteOffset, T dst) {
        throw new UnsupportedOperationException("Codec does not implement in-place read; use read(segment, byteOffset).");
    }

    /**
     * Reads an element from {@code segment} at {@code byteOffset} and returns a new carrier value.
     */
    default T read(MemorySegment segment, long byteOffset) {
        T dst = create();
        if (dst != null) {
            read(segment, byteOffset, dst);
            return dst;
        }
        throw new UnsupportedOperationException("Codec must implement either read(segment, byteOffset) or create() + read(segment, byteOffset, dst).");
    }

    /**
     * Writes {@code src} into {@code segment} at {@code byteOffset}.
     */
    void write(MemorySegment segment, long byteOffset, T src);

    /**
     * Reads an element into a freshly allocated carrier (use {@link #read(MemorySegment, long, Object)} on hot loops).
     */
    default T readNew(MemorySegment segment, long byteOffset) {
        return read(segment, byteOffset);
    }

    /**
     * Returns true if this codec represents a Java primitive wrapper type.
     */
    default boolean isPrimitive() {
        return false;
    }

    /**
     * Default equality comparison between two carrier values.
     */
    default boolean equalsValue(T a, T b) {
        return Objects.equals(a, b);
    }

    /**
     * Mutable box for 1-byte unmanaged values when used through generic {@link Buffer}.
     */
    final class ByteBox {
        public byte value;

        public ByteBox() {
        }

        public ByteBox(byte value) {
            this.value = value;
        }
    }

    /**
     * Mutable box for 4-byte int unmanaged values when used through generic {@link Buffer}.
     */
    final class IntBox {
        public int value;

        public IntBox() {
        }

        public IntBox(int value) {
            this.value = value;
        }
    }

    /**
     * Mutable box for 8-byte long unmanaged values when used through generic {@link Buffer}.
     */
    final class LongBox {
        public long value;

        public LongBox() {
        }

        public LongBox(long value) {
            this.value = value;
        }
    }

    /**
     * Mutable box for 4-byte float unmanaged values when used through generic {@link Buffer}.
     */
    final class FloatBox {
        public float value;

        public FloatBox() {
        }

        public FloatBox(float value) {
            this.value = value;
        }
    }
}
