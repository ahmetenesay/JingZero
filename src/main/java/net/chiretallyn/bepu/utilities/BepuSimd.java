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

import jdk.incubator.vector.FloatVector;
import jdk.incubator.vector.IntVector;
import jdk.incubator.vector.VectorMask;
import jdk.incubator.vector.VectorOperators;
import jdk.incubator.vector.VectorShape;
import jdk.incubator.vector.VectorSpecies;

import java.lang.foreign.MemorySegment;
import java.nio.ByteOrder;

/**
 * Hardware SIMD abstraction layer for BEPUphysics v2 backed by Java 25 Vector API
 * ({@code jdk.incubator.vector}). Maps C# {@code System.Numerics.Vector<float>} and
 * {@code System.Numerics.Vector<int>} operations directly onto {@link FloatVector} and
 * {@link IntVector} intrinsics using {@link FloatVector#SPECIES_PREFERRED}.
 */
public final class BepuSimd {

    /**
     * Preferred hardware float SIMD species (SSE 128-bit = 4 lanes, AVX2 256-bit = 8 lanes, AVX-512 = 16 lanes).
     */
    public static final VectorSpecies<Float> FLOAT_SPECIES = FloatVector.SPECIES_PREFERRED;

    /**
     * Hardware int SIMD species matched to the exact lane width of {@link #FLOAT_SPECIES}.
     */
    public static final VectorSpecies<Integer> INT_SPECIES =
            IntVector.SPECIES_PREFERRED.length() == FLOAT_SPECIES.length()
                    ? IntVector.SPECIES_PREFERRED
                    : VectorSpecies.of(int.class, FLOAT_SPECIES.vectorShape());

    /**
     * Number of 32-bit SIMD lanes per wide vector ({@code Vector<float>.Count}).
     */
    public static final int VECTOR_WIDTH = FLOAT_SPECIES.length();

    /**
     * Base-2 logarithm of {@link #VECTOR_WIDTH}.
     */
    public static final int VECTOR_SHIFT = Integer.numberOfTrailingZeros(VECTOR_WIDTH);

    /**
     * Lane index bitmask ({@code VECTOR_WIDTH - 1}).
     */
    public static final int VECTOR_MASK = VECTOR_WIDTH - 1;

    /**
     * Byte size of a single SIMD vector ({@code VECTOR_WIDTH * 4}).
     */
    public static final int VECTOR_BYTE_SIZE = FLOAT_SPECIES.vectorByteSize();

    /**
     * Native byte order for Panama off-heap vector loads/stores.
     */
    public static final ByteOrder NATIVE_ORDER = ByteOrder.nativeOrder();

    /**
     * Constant zero {@link FloatVector}.
     */
    public static final FloatVector FLOAT_ZERO = FloatVector.zero(FLOAT_SPECIES);

    /**
     * Constant one {@link FloatVector}.
     */
    public static final FloatVector FLOAT_ONE = FloatVector.broadcast(FLOAT_SPECIES, 1.0f);

    /**
     * Constant negative one {@link FloatVector}.
     */
    public static final FloatVector FLOAT_NEG_ONE = FloatVector.broadcast(FLOAT_SPECIES, -1.0f);

    /**
     * Constant zero {@link IntVector}.
     */
    public static final IntVector INT_ZERO = IntVector.zero(INT_SPECIES);

    /**
     * Constant all-bits-set (-1) {@link IntVector}.
     */
    public static final IntVector INT_ALL_ONES = IntVector.broadcast(INT_SPECIES, -1);

    /**
     * Constant one {@link IntVector}.
     */
    public static final IntVector INT_ONE = IntVector.broadcast(INT_SPECIES, 1);

    /**
     * Short alias for {@link #FLOAT_ZERO}.
     */
    public static final FloatVector ZERO_F = FLOAT_ZERO;
    /**
     * Short alias for {@link #FLOAT_ONE}.
     */
    public static final FloatVector ONE_F = FLOAT_ONE;
    /**
     * Short alias for {@link #FLOAT_NEG_ONE}.
     */
    public static final FloatVector NEG_ONE_F = FLOAT_NEG_ONE;
    /**
     * Short alias for {@link #INT_ZERO}.
     */
    public static final IntVector ZERO_I = INT_ZERO;
    /**
     * Short alias for {@link #INT_ALL_ONES}.
     */
    public static final IntVector ALL_ONES_I = INT_ALL_ONES;
    /**
     * Short alias for {@link #INT_ALL_ONES}.
     */
    public static final IntVector ALL_BITS_I = INT_ALL_ONES;

    /**
     * Precomputed lane indices {@code [0, 1, 2, ..., VECTOR_WIDTH - 1]}.
     */
    public static final IntVector LANE_INDICES;

    static {
        int[] indices = new int[VECTOR_WIDTH];
        for (int i = 0; i < VECTOR_WIDTH; ++i) {
            indices[i] = i;
        }
        LANE_INDICES = IntVector.fromArray(INT_SPECIES, indices, 0);
    }

    private BepuSimd() {
    }

    /**
     * Broadcasts a scalar float across all SIMD lanes.
     */
    public static FloatVector broadcast(float value) {
        return FloatVector.broadcast(FLOAT_SPECIES, value);
    }

    /**
     * Broadcasts a scalar int across all SIMD lanes.
     */
    public static IntVector broadcast(int value) {
        return IntVector.broadcast(INT_SPECIES, value);
    }

    /**
     * Loads a {@link FloatVector} from an off-heap Panama {@link MemorySegment}.
     */
    public static FloatVector loadFloat(MemorySegment segment, long byteOffset) {
        return FloatVector.fromMemorySegment(FLOAT_SPECIES, segment, byteOffset, NATIVE_ORDER);
    }

    /**
     * Stores a {@link FloatVector} into an off-heap Panama {@link MemorySegment}.
     */
    public static void storeFloat(MemorySegment segment, long byteOffset, FloatVector value) {
        value.intoMemorySegment(segment, byteOffset, NATIVE_ORDER);
    }

    /**
     * Loads an {@link IntVector} from an off-heap Panama {@link MemorySegment}.
     */
    public static IntVector loadInt(MemorySegment segment, long byteOffset) {
        return IntVector.fromMemorySegment(INT_SPECIES, segment, byteOffset, NATIVE_ORDER);
    }

    /**
     * Stores an {@link IntVector} into an off-heap Panama {@link MemorySegment}.
     */
    public static void storeInt(MemorySegment segment, long byteOffset, IntVector value) {
        value.intoMemorySegment(segment, byteOffset, NATIVE_ORDER);
    }

    /**
     * Reinterprets a {@link FloatVector}'s raw IEEE-754 bits as an {@link IntVector}.
     */
    public static IntVector asVectorInt32(FloatVector value) {
        return value.reinterpretAsInts();
    }

    /**
     * Reinterprets an {@link IntVector}'s raw bits as a {@link FloatVector}.
     */
    public static FloatVector asVectorSingle(IntVector value) {
        return value.reinterpretAsFloats();
    }

    /**
     * Converts a {@link VectorMask} of floats into a C#-style {@link IntVector} bitmask (-1 true, 0 false).
     */
    public static IntVector toIntMask(VectorMask<Float> mask) {
        return INT_ZERO.blend(INT_ALL_ONES, mask.cast(INT_SPECIES));
    }

    /**
     * Converts a {@link VectorMask} of ints into a C#-style {@link IntVector} bitmask (-1 true, 0 false).
     */
    public static IntVector toIntMaskFromInt(VectorMask<Integer> mask) {
        return INT_ZERO.blend(INT_ALL_ONES, mask);
    }

    /**
     * Converts a C#-style {@link IntVector} bitmask (sign bit / non-zero) into a float {@link VectorMask}.
     */
    public static VectorMask<Float> toFloatMask(IntVector condition) {
        return condition.compare(VectorOperators.LT, 0).cast(FLOAT_SPECIES);
    }

    /**
     * Converts a C#-style {@link IntVector} bitmask (sign bit / negative) into an int {@link VectorMask}.
     */
    public static VectorMask<Integer> toIntMask(IntVector condition) {
        return condition.compare(VectorOperators.LT, 0);
    }

    /**
     * Converts a float {@link VectorMask} into a C#-style {@link IntVector} bitmask (-1 true, 0 false).
     */
    public static IntVector fromFloatMask(VectorMask<Float> mask) {
        return toIntMask(mask);
    }

    /**
     * Converts an int {@link VectorMask} into a C#-style {@link IntVector} bitmask (-1 true, 0 false).
     */
    public static IntVector fromIntMask(VectorMask<Integer> mask) {
        return toIntMaskFromInt(mask);
    }

    /**
     * Equivalent to C# {@code Vector.ConditionalSelect(condition, left, right)} for floats.
     */
    public static FloatVector conditionalSelect(IntVector condition, FloatVector left, FloatVector right) {
        return right.blend(left, condition.compare(VectorOperators.LT, 0).cast(FLOAT_SPECIES));
    }

    /**
     * Equivalent to C# {@code Vector.ConditionalSelect(condition, left, right)} for ints.
     */
    public static IntVector conditionalSelect(IntVector condition, IntVector left, IntVector right) {
        return right.blend(left, condition.compare(VectorOperators.LT, 0));
    }

    /**
     * Equivalent to C# {@code Vector.LessThan(left, right)} for floats.
     */
    public static IntVector lessThan(FloatVector left, FloatVector right) {
        return toIntMask(left.lt(right));
    }

    /**
     * Equivalent to C# {@code Vector.LessThanOrEqual(left, right)} for floats.
     */
    public static IntVector lessThanOrEqual(FloatVector left, FloatVector right) {
        return toIntMask(left.compare(VectorOperators.LE, right));
    }

    /**
     * Equivalent to C# {@code Vector.GreaterThan(left, right)} for floats.
     */
    public static IntVector greaterThan(FloatVector left, FloatVector right) {
        return toIntMask(left.compare(VectorOperators.GT, right));
    }

    /**
     * Equivalent to C# {@code Vector.GreaterThanOrEqual(left, right)} for floats.
     */
    public static IntVector greaterThanOrEqual(FloatVector left, FloatVector right) {
        return toIntMask(left.compare(VectorOperators.GE, right));
    }

    /**
     * Equivalent to C# {@code Vector.Equals(left, right)} for floats.
     */
    public static IntVector equals(FloatVector left, FloatVector right) {
        return toIntMask(left.eq(right));
    }

    /**
     * Equivalent to C# {@code Vector.LessThan(left, right)} for ints.
     */
    public static IntVector lessThan(IntVector left, IntVector right) {
        return toIntMaskFromInt(left.lt(right));
    }

    /**
     * Equivalent to C# {@code Vector.LessThanOrEqual(left, right)} for ints.
     */
    public static IntVector lessThanOrEqual(IntVector left, IntVector right) {
        return toIntMaskFromInt(left.compare(VectorOperators.LE, right));
    }

    /**
     * Equivalent to C# {@code Vector.GreaterThan(left, right)} for ints.
     */
    public static IntVector greaterThan(IntVector left, IntVector right) {
        return toIntMaskFromInt(left.compare(VectorOperators.GT, right));
    }

    /**
     * Equivalent to C# {@code Vector.GreaterThanOrEqual(left, right)} for ints.
     */
    public static IntVector greaterThanOrEqual(IntVector left, IntVector right) {
        return toIntMaskFromInt(left.compare(VectorOperators.GE, right));
    }

    /**
     * Equivalent to C# {@code Vector.Equals(left, right)} for ints.
     */
    public static IntVector equals(IntVector left, IntVector right) {
        return toIntMaskFromInt(left.eq(right));
    }

    /**
     * Equivalent to C# {@code Vector.BitwiseAnd(left, right)} for ints.
     */
    public static IntVector bitwiseAnd(IntVector left, IntVector right) {
        return left.and(right);
    }

    /**
     * Equivalent to C# {@code Vector.BitwiseOr(left, right)} for ints.
     */
    public static IntVector bitwiseOr(IntVector left, IntVector right) {
        return left.or(right);
    }

    /**
     * Equivalent to C# {@code Vector.AndNot(left, right)} ({@code left & ~right}).
     */
    public static IntVector andNot(IntVector left, IntVector right) {
        return left.and(right.not());
    }

    /**
     * Equivalent to C# {@code Vector.OnesComplement(value)} ({@code ~value}).
     */
    public static IntVector onesComplement(IntVector value) {
        return value.not();
    }

    /**
     * Equivalent to C# {@code Vector.Xor(left, right)}.
     */
    public static IntVector xor(IntVector left, IntVector right) {
        return left.lanewise(VectorOperators.XOR, right);
    }

    /**
     * Equivalent to C# {@code Vector.BitwiseAnd(left, right)} for floats via raw bit interpretation.
     */
    public static FloatVector bitwiseAnd(FloatVector left, FloatVector right) {
        return left.reinterpretAsInts().and(right.reinterpretAsInts()).reinterpretAsFloats();
    }

    /**
     * Equivalent to C# {@code Vector.BitwiseOr(left, right)} for floats via raw bit interpretation.
     */
    public static FloatVector bitwiseOr(FloatVector left, FloatVector right) {
        return left.reinterpretAsInts().or(right.reinterpretAsInts()).reinterpretAsFloats();
    }

    /**
     * Equivalent to C# {@code Vector.Min(left, right)}.
     */
    public static FloatVector min(FloatVector left, FloatVector right) {
        return left.min(right);
    }

    /**
     * Equivalent to C# {@code Vector.Max(left, right)}.
     */
    public static FloatVector max(FloatVector left, FloatVector right) {
        return left.max(right);
    }

    /**
     * Equivalent to C# {@code Vector.Min(left, right)} for ints.
     */
    public static IntVector min(IntVector left, IntVector right) {
        return left.min(right);
    }

    /**
     * Equivalent to C# {@code Vector.Max(left, right)} for ints.
     */
    public static IntVector max(IntVector left, IntVector right) {
        return left.max(right);
    }

    /**
     * Equivalent to C# {@code Vector.Abs(value)}.
     */
    public static FloatVector abs(FloatVector value) {
        return value.abs();
    }

    /**
     * Equivalent to C# {@code Vector.SquareRoot(value)}.
     */
    public static FloatVector sqrt(FloatVector value) {
        return value.sqrt();
    }

    /**
     * Equivalent to C# {@code Vector.Negate(value)}.
     */
    public static FloatVector negate(FloatVector value) {
        return value.neg();
    }

    /**
     * Equivalent to C# {@code Vector.ConvertToSingle(value)}.
     */
    public static FloatVector convertToSingle(IntVector value) {
        return (FloatVector) value.convertShape(VectorOperators.I2F, FLOAT_SPECIES, 0);
    }

    /**
     * Equivalent to C# {@code Vector.ConvertToInt32(value)}.
     */
    public static IntVector convertToInt32(FloatVector value) {
        return (IntVector) value.convertShape(VectorOperators.F2I, INT_SPECIES, 0);
    }

    /**
     * Equivalent to C# {@code Vector.EqualsAny(left, right)} for ints.
     */
    public static boolean equalsAny(IntVector left, IntVector right) {
        return left.eq(right).anyTrue();
    }

    /**
     * Equivalent to C# {@code Vector.EqualsAll(left, right)} for ints.
     */
    public static boolean equalsAll(IntVector left, IntVector right) {
        return left.eq(right).allTrue();
    }

    /**
     * Equivalent to C# {@code Vector.LessThanAny(left, right)} for ints.
     */
    public static boolean lessThanAny(IntVector left, IntVector right) {
        return left.lt(right).anyTrue();
    }

    /**
     * Equivalent to C# {@code Vector.LessThanAll(left, right)} for ints.
     */
    public static boolean lessThanAll(IntVector left, IntVector right) {
        return left.lt(right).allTrue();
    }

    /**
     * Equivalent to C# {@code Vector.GreaterThanAny(left, right)} for ints.
     */
    public static boolean greaterThanAny(IntVector left, IntVector right) {
        return left.compare(VectorOperators.GT, right).anyTrue();
    }

    /**
     * Equivalent to C# {@code Vector.GreaterThanAll(left, right)} for ints.
     */
    public static boolean greaterThanAll(IntVector left, IntVector right) {
        return left.compare(VectorOperators.GT, right).allTrue();
    }

    /**
     * Equivalent to C# {@code Vector.LessThanAny(left, right)} for floats.
     */
    public static boolean lessThanAny(FloatVector left, FloatVector right) {
        return left.lt(right).anyTrue();
    }

    /**
     * Equivalent to C# {@code Vector.GreaterThanAny(left, right)} for floats.
     */
    public static boolean greaterThanAny(FloatVector left, FloatVector right) {
        return left.compare(VectorOperators.GT, right).anyTrue();
    }

    /**
     * Horizontal sum of all lanes in a {@link FloatVector}.
     */
    public static float sum(FloatVector value) {
        return value.reduceLanes(VectorOperators.ADD);
    }

    /**
     * Horizontal sum of all lanes in an {@link IntVector}.
     */
    public static int sum(IntVector value) {
        return value.reduceLanes(VectorOperators.ADD);
    }

    /**
     * Returns true if any lane in the mask vector is negative (i.e. true in C# SIMD bitmask convention).
     */
    public static boolean anyTrue(IntVector mask) {
        return mask.lt(0).anyTrue();
    }

    /**
     * Returns true if all lanes in the mask vector are negative (true).
     */
    public static boolean allTrue(IntVector mask) {
        return mask.lt(0).allTrue();
    }

    /**
     * Creates a lane-count mask where lanes {@code < activeLaneCount} are -1 and remaining lanes are 0.
     */
    public static IntVector createLaneMask(int activeLaneCount) {
        return lessThan(LANE_INDICES, broadcast(activeLaneCount));
    }

    /**
     * Returns {@link VectorShape} of the active preferred species.
     */
    public static VectorShape preferredShape() {
        return FLOAT_SPECIES.vectorShape();
    }
}
