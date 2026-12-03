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
import net.chiretallyn.bepu.utilities.memory.UnmanagedCodec;

import java.lang.foreign.MemorySegment;

/**
 * Stores the lower left triangle (including diagonal) of a wide SIMD 3x3 symmetric matrix.
 * <p>Source: {@code BepuUtilities/Symmetric3x3Wide.cs}</p>
 */
public final class Symmetric3x3Wide {

    public static final UnmanagedCodec<Symmetric3x3Wide> CODEC = new UnmanagedCodec<>() {
        @Override
        public int byteSize() {
            return BepuSimd.VECTOR_BYTE_SIZE * 6;
        }

        @Override
        public int alignment() {
            return BepuSimd.VECTOR_BYTE_SIZE;
        }

        @Override
        public Symmetric3x3Wide create() {
            return new Symmetric3x3Wide();
        }

        @Override
        public void read(MemorySegment seg, long off, Symmetric3x3Wide dst) {
            long s = BepuSimd.VECTOR_BYTE_SIZE;
            dst.XX = BepuSimd.loadFloat(seg, off);
            dst.YX = BepuSimd.loadFloat(seg, off + s);
            dst.YY = BepuSimd.loadFloat(seg, off + s * 2L);
            dst.ZX = BepuSimd.loadFloat(seg, off + s * 3L);
            dst.ZY = BepuSimd.loadFloat(seg, off + s * 4L);
            dst.ZZ = BepuSimd.loadFloat(seg, off + s * 5L);
        }

        @Override
        public void write(MemorySegment seg, long off, Symmetric3x3Wide src) {
            long s = BepuSimd.VECTOR_BYTE_SIZE;
            BepuSimd.storeFloat(seg, off, src.XX);
            BepuSimd.storeFloat(seg, off + s, src.YX);
            BepuSimd.storeFloat(seg, off + s * 2L, src.YY);
            BepuSimd.storeFloat(seg, off + s * 3L, src.ZX);
            BepuSimd.storeFloat(seg, off + s * 4L, src.ZY);
            BepuSimd.storeFloat(seg, off + s * 5L, src.ZZ);
        }
    };

    public FloatVector XX = BepuSimd.FLOAT_ZERO;
    public FloatVector YX = BepuSimd.FLOAT_ZERO;
    public FloatVector YY = BepuSimd.FLOAT_ZERO;
    public FloatVector ZX = BepuSimd.FLOAT_ZERO;
    public FloatVector ZY = BepuSimd.FLOAT_ZERO;
    public FloatVector ZZ = BepuSimd.FLOAT_ZERO;

    public Symmetric3x3Wide() {
    }

    public static void Invert(Symmetric3x3Wide m, Symmetric3x3Wide inverse) {
        FloatVector xx = m.YY.mul(m.ZZ).sub(m.ZY.mul(m.ZY));
        FloatVector yx = m.ZY.mul(m.ZX).sub(m.ZZ.mul(m.YX));
        FloatVector zx = m.YX.mul(m.ZY).sub(m.ZX.mul(m.YY));
        FloatVector det = xx.mul(m.XX).add(yx.mul(m.YX)).add(zx.mul(m.ZX));
        jdk.incubator.vector.VectorMask<Float> valid = det.abs().compare(jdk.incubator.vector.VectorOperators.GT, 1e-30f);
        FloatVector safeDet = BepuSimd.FLOAT_ONE.blend(det, valid);
        FloatVector detInv = BepuSimd.FLOAT_ZERO.blend(BepuSimd.FLOAT_ONE.div(safeDet), valid);
        FloatVector yy = m.ZZ.mul(m.XX).sub(m.ZX.mul(m.ZX));
        FloatVector zy = m.ZX.mul(m.YX).sub(m.XX.mul(m.ZY));
        FloatVector zz = m.XX.mul(m.YY).sub(m.YX.mul(m.YX));
        inverse.XX = xx.mul(detInv);
        inverse.YX = yx.mul(detInv);
        inverse.ZX = zx.mul(detInv);
        inverse.YY = yy.mul(detInv);
        inverse.ZY = zy.mul(detInv);
        inverse.ZZ = zz.mul(detInv);
    }

    public static void Add(Symmetric3x3Wide a, Symmetric3x3Wide b, Symmetric3x3Wide result) {
        result.XX = a.XX.add(b.XX);
        result.YX = a.YX.add(b.YX);
        result.YY = a.YY.add(b.YY);
        result.ZX = a.ZX.add(b.ZX);
        result.ZY = a.ZY.add(b.ZY);
        result.ZZ = a.ZZ.add(b.ZZ);
    }

    public static void Subtract(Symmetric3x3Wide a, Symmetric3x3Wide b, Symmetric3x3Wide result) {
        result.XX = a.XX.sub(b.XX);
        result.YX = a.YX.sub(b.YX);
        result.YY = a.YY.sub(b.YY);
        result.ZX = a.ZX.sub(b.ZX);
        result.ZY = a.ZY.sub(b.ZY);
        result.ZZ = a.ZZ.sub(b.ZZ);
    }

    public static void Scale(Symmetric3x3Wide m, FloatVector scale, Symmetric3x3Wide result) {
        result.XX = m.XX.mul(scale);
        result.YX = m.YX.mul(scale);
        result.YY = m.YY.mul(scale);
        result.ZX = m.ZX.mul(scale);
        result.ZY = m.ZY.mul(scale);
        result.ZZ = m.ZZ.mul(scale);
    }

    public static void SkewSandwichWithoutOverlap(Vector3Wide v, Symmetric3x3Wide m, Symmetric3x3Wide sandwich) {
        FloatVector xzy = v.X.mul(m.ZY), yzx = v.Y.mul(m.ZX), zyx = v.Z.mul(m.YX);
        FloatVector ixx = yzx.sub(zyx);
        FloatVector ixy = v.Y.mul(m.ZY).sub(v.Z.mul(m.YY));
        FloatVector ixz = v.Y.mul(m.ZZ).sub(v.Z.mul(m.ZY));
        FloatVector iyx = v.Z.mul(m.XX).sub(v.X.mul(m.ZX));
        FloatVector iyy = zyx.sub(xzy);
        FloatVector iyz = v.Z.mul(m.ZX).sub(v.X.mul(m.ZZ));
        FloatVector izx = v.X.mul(m.YX).sub(v.Y.mul(m.XX));
        FloatVector izy = v.X.mul(m.YY).sub(v.Y.mul(m.YX));
        FloatVector izz = xzy.sub(yzx);
        sandwich.XX = v.Y.mul(ixz).sub(v.Z.mul(ixy));
        sandwich.YX = v.Y.mul(iyz).sub(v.Z.mul(iyy));
        sandwich.YY = v.Z.mul(iyx).sub(v.X.mul(iyz));
        sandwich.ZX = v.Y.mul(izz).sub(v.Z.mul(izy));
        sandwich.ZY = v.Z.mul(izx).sub(v.X.mul(izz));
        sandwich.ZZ = v.X.mul(izy).sub(v.Y.mul(izx));
    }

    public static FloatVector VectorSandwich(Vector3Wide v, Symmetric3x3Wide m) {
        FloatVector x = v.X.mul(m.XX).add(v.Y.mul(m.YX)).add(v.Z.mul(m.ZX));
        FloatVector y = v.X.mul(m.YX).add(v.Y.mul(m.YY)).add(v.Z.mul(m.ZY));
        FloatVector z = v.X.mul(m.ZX).add(v.Y.mul(m.ZY)).add(v.Z.mul(m.ZZ));
        return x.mul(v.X).add(y.mul(v.Y)).add(z.mul(v.Z));
    }

    public static void RotationSandwich(Matrix3x3Wide r, Symmetric3x3Wide m, Symmetric3x3Wide sandwich) {
        FloatVector ixx = r.X.X.mul(m.XX).add(r.Y.X.mul(m.YX)).add(r.Z.X.mul(m.ZX));
        FloatVector ixy = r.X.X.mul(m.YX).add(r.Y.X.mul(m.YY)).add(r.Z.X.mul(m.ZY));
        FloatVector ixz = r.X.X.mul(m.ZX).add(r.Y.X.mul(m.ZY)).add(r.Z.X.mul(m.ZZ));
        FloatVector iyx = r.X.Y.mul(m.XX).add(r.Y.Y.mul(m.YX)).add(r.Z.Y.mul(m.ZX));
        FloatVector iyy = r.X.Y.mul(m.YX).add(r.Y.Y.mul(m.YY)).add(r.Z.Y.mul(m.ZY));
        FloatVector iyz = r.X.Y.mul(m.ZX).add(r.Y.Y.mul(m.ZY)).add(r.Z.Y.mul(m.ZZ));
        FloatVector izx = r.X.Z.mul(m.XX).add(r.Y.Z.mul(m.YX)).add(r.Z.Z.mul(m.ZX));
        FloatVector izy = r.X.Z.mul(m.YX).add(r.Y.Z.mul(m.YY)).add(r.Z.Z.mul(m.ZY));
        FloatVector izz = r.X.Z.mul(m.ZX).add(r.Y.Z.mul(m.ZY)).add(r.Z.Z.mul(m.ZZ));
        sandwich.XX = ixx.mul(r.X.X).add(ixy.mul(r.Y.X)).add(ixz.mul(r.Z.X));
        sandwich.YX = iyx.mul(r.X.X).add(iyy.mul(r.Y.X)).add(iyz.mul(r.Z.X));
        sandwich.YY = iyx.mul(r.X.Y).add(iyy.mul(r.Y.Y)).add(iyz.mul(r.Z.Y));
        sandwich.ZX = izx.mul(r.X.X).add(izy.mul(r.Y.X)).add(izz.mul(r.Z.X));
        sandwich.ZY = izx.mul(r.X.Y).add(izy.mul(r.Y.Y)).add(izz.mul(r.Z.Y));
        sandwich.ZZ = izx.mul(r.X.Z).add(izy.mul(r.Y.Z)).add(izz.mul(r.Z.Z));
    }

    public static void MultiplyWithoutOverlap(Matrix2x3Wide a, Symmetric3x3Wide b, Matrix2x3Wide result) {
        result.X.X = a.X.X.mul(b.XX).add(a.X.Y.mul(b.YX)).add(a.X.Z.mul(b.ZX));
        result.X.Y = a.X.X.mul(b.YX).add(a.X.Y.mul(b.YY)).add(a.X.Z.mul(b.ZY));
        result.X.Z = a.X.X.mul(b.ZX).add(a.X.Y.mul(b.ZY)).add(a.X.Z.mul(b.ZZ));
        result.Y.X = a.Y.X.mul(b.XX).add(a.Y.Y.mul(b.YX)).add(a.Y.Z.mul(b.ZX));
        result.Y.Y = a.Y.X.mul(b.YX).add(a.Y.Y.mul(b.YY)).add(a.Y.Z.mul(b.ZY));
        result.Y.Z = a.Y.X.mul(b.ZX).add(a.Y.Y.mul(b.ZY)).add(a.Y.Z.mul(b.ZZ));
    }

    public static void Broadcast(Symmetric3x3 source, Symmetric3x3Wide broadcasted) {
        broadcasted.XX = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, source.XX);
        broadcasted.YX = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, source.YX);
        broadcasted.YY = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, source.YY);
        broadcasted.ZX = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, source.ZX);
        broadcasted.ZY = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, source.ZY);
        broadcasted.ZZ = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, source.ZZ);
    }

    public static void MultiplyWithoutOverlap(Matrix3x3Wide a, Symmetric3x3Wide b, Matrix3x3Wide result) {
        result.X.X = a.X.X.mul(b.XX).add(a.X.Y.mul(b.YX)).add(a.X.Z.mul(b.ZX));
        result.X.Y = a.X.X.mul(b.YX).add(a.X.Y.mul(b.YY)).add(a.X.Z.mul(b.ZY));
        result.X.Z = a.X.X.mul(b.ZX).add(a.X.Y.mul(b.ZY)).add(a.X.Z.mul(b.ZZ));
        result.Y.X = a.Y.X.mul(b.XX).add(a.Y.Y.mul(b.YX)).add(a.Y.Z.mul(b.ZX));
        result.Y.Y = a.Y.X.mul(b.YX).add(a.Y.Y.mul(b.YY)).add(a.Y.Z.mul(b.ZY));
        result.Y.Z = a.Y.X.mul(b.ZX).add(a.Y.Y.mul(b.ZY)).add(a.Y.Z.mul(b.ZZ));
        result.Z.X = a.Z.X.mul(b.XX).add(a.Z.Y.mul(b.YX)).add(a.Z.Z.mul(b.ZX));
        result.Z.Y = a.Z.X.mul(b.YX).add(a.Z.Y.mul(b.YY)).add(a.Z.Z.mul(b.ZY));
        result.Z.Z = a.Z.X.mul(b.ZX).add(a.Z.Y.mul(b.ZY)).add(a.Z.Z.mul(b.ZZ));
    }

    public static void Multiply(Symmetric3x3Wide a, Matrix3x3Wide b, Matrix3x3Wide result) {
        result.X.X = a.XX.mul(b.X.X).add(a.YX.mul(b.Y.X)).add(a.ZX.mul(b.Z.X));
        result.X.Y = a.XX.mul(b.X.Y).add(a.YX.mul(b.Y.Y)).add(a.ZX.mul(b.Z.Y));
        result.X.Z = a.XX.mul(b.X.Z).add(a.YX.mul(b.Y.Z)).add(a.ZX.mul(b.Z.Z));
        result.Y.X = a.YX.mul(b.X.X).add(a.YY.mul(b.Y.X)).add(a.ZY.mul(b.Z.X));
        result.Y.Y = a.YX.mul(b.X.Y).add(a.YY.mul(b.Y.Y)).add(a.ZY.mul(b.Z.Y));
        result.Y.Z = a.YX.mul(b.X.Z).add(a.YY.mul(b.Y.Z)).add(a.ZY.mul(b.Z.Z));
        result.Z.X = a.ZX.mul(b.X.X).add(a.ZY.mul(b.Y.X)).add(a.ZZ.mul(b.Z.X));
        result.Z.Y = a.ZX.mul(b.X.Y).add(a.ZY.mul(b.Y.Y)).add(a.ZZ.mul(b.Z.Y));
        result.Z.Z = a.ZX.mul(b.X.Z).add(a.ZY.mul(b.Y.Z)).add(a.ZZ.mul(b.Z.Z));
    }

    public static void MultiplyByTransposed(Symmetric3x3Wide a, Matrix3x3Wide b, Matrix3x3Wide result) {
        result.X.X = a.XX.mul(b.X.X).add(a.YX.mul(b.X.Y)).add(a.ZX.mul(b.X.Z));
        result.X.Y = a.XX.mul(b.Y.X).add(a.YX.mul(b.Y.Y)).add(a.ZX.mul(b.Y.Z));
        result.X.Z = a.XX.mul(b.Z.X).add(a.YX.mul(b.Z.Y)).add(a.ZX.mul(b.Z.Z));
        result.Y.X = a.YX.mul(b.X.X).add(a.YY.mul(b.X.Y)).add(a.ZY.mul(b.X.Z));
        result.Y.Y = a.YX.mul(b.Y.X).add(a.YY.mul(b.Y.Y)).add(a.ZY.mul(b.Y.Z));
        result.Y.Z = a.YX.mul(b.Z.X).add(a.YY.mul(b.Z.Y)).add(a.ZY.mul(b.Z.Z));
        result.Z.X = a.ZX.mul(b.X.X).add(a.ZY.mul(b.X.Y)).add(a.ZZ.mul(b.X.Z));
        result.Z.Y = a.ZX.mul(b.Y.X).add(a.ZY.mul(b.Y.Y)).add(a.ZZ.mul(b.Y.Z));
        result.Z.Z = a.ZX.mul(b.Z.X).add(a.ZY.mul(b.Z.Y)).add(a.ZZ.mul(b.Z.Z));
    }

    public static void MultiplyByTransposed(Symmetric3x3Wide a, Matrix2x3Wide b, Matrix2x3Wide result) {
        result.X.X = a.XX.mul(b.X.X).add(a.YX.mul(b.X.Y)).add(a.ZX.mul(b.X.Z));
        result.Y.X = a.XX.mul(b.Y.X).add(a.YX.mul(b.Y.Y)).add(a.ZX.mul(b.Y.Z));
        result.X.Y = a.YX.mul(b.X.X).add(a.YY.mul(b.X.Y)).add(a.ZY.mul(b.X.Z));
        result.Y.Y = a.YX.mul(b.Y.X).add(a.YY.mul(b.Y.Y)).add(a.ZY.mul(b.Y.Z));
        result.X.Z = a.ZX.mul(b.X.X).add(a.ZY.mul(b.X.Y)).add(a.ZZ.mul(b.X.Z));
        result.Y.Z = a.ZX.mul(b.Y.X).add(a.ZY.mul(b.Y.Y)).add(a.ZZ.mul(b.Y.Z));
    }

    public static void MatrixSandwich(Matrix2x3Wide m, Symmetric3x3Wide t, Symmetric2x2Wide result) {
        FloatVector ixx = m.X.X.mul(t.XX).add(m.X.Y.mul(t.YX)).add(m.X.Z.mul(t.ZX));
        FloatVector ixy = m.X.X.mul(t.YX).add(m.X.Y.mul(t.YY)).add(m.X.Z.mul(t.ZY));
        FloatVector ixz = m.X.X.mul(t.ZX).add(m.X.Y.mul(t.ZY)).add(m.X.Z.mul(t.ZZ));
        FloatVector iyx = m.Y.X.mul(t.XX).add(m.Y.Y.mul(t.YX)).add(m.Y.Z.mul(t.ZX));
        FloatVector iyy = m.Y.X.mul(t.YX).add(m.Y.Y.mul(t.YY)).add(m.Y.Z.mul(t.ZY));
        FloatVector iyz = m.Y.X.mul(t.ZX).add(m.Y.Y.mul(t.ZY)).add(m.Y.Z.mul(t.ZZ));
        result.XX = ixx.mul(m.X.X).add(ixy.mul(m.X.Y)).add(ixz.mul(m.X.Z));
        result.YX = iyx.mul(m.X.X).add(iyy.mul(m.X.Y)).add(iyz.mul(m.X.Z));
        result.YY = iyx.mul(m.Y.X).add(iyy.mul(m.Y.Y)).add(iyz.mul(m.Y.Z));
    }

    public static void CompleteMatrixSandwich(Matrix3x3Wide a, Matrix3x3Wide b, Symmetric3x3Wide result) {
        result.XX = a.X.X.mul(b.X.X).add(a.X.Y.mul(b.Y.X)).add(a.X.Z.mul(b.Z.X));
        result.YX = a.Y.X.mul(b.X.X).add(a.Y.Y.mul(b.Y.X)).add(a.Y.Z.mul(b.Z.X));
        result.YY = a.Y.X.mul(b.X.Y).add(a.Y.Y.mul(b.Y.Y)).add(a.Y.Z.mul(b.Z.Y));
        result.ZX = a.Z.X.mul(b.X.X).add(a.Z.Y.mul(b.Y.X)).add(a.Z.Z.mul(b.Z.X));
        result.ZY = a.Z.X.mul(b.X.Y).add(a.Z.Y.mul(b.Y.Y)).add(a.Z.Z.mul(b.Z.Y));
        result.ZZ = a.Z.X.mul(b.X.Z).add(a.Z.Y.mul(b.Y.Z)).add(a.Z.Z.mul(b.Z.Z));
    }

    public static void CompleteMatrixSandwich(Matrix2x3Wide a, Matrix2x3Wide b, Symmetric3x3Wide result) {
        result.XX = a.X.X.mul(b.X.X).add(a.Y.X.mul(b.Y.X));
        result.YX = a.X.Y.mul(b.X.X).add(a.Y.Y.mul(b.Y.X));
        result.YY = a.X.Y.mul(b.X.Y).add(a.Y.Y.mul(b.Y.Y));
        result.ZX = a.X.Z.mul(b.X.X).add(a.Y.Z.mul(b.Y.X));
        result.ZY = a.X.Z.mul(b.X.Y).add(a.Y.Z.mul(b.Y.Y));
        result.ZZ = a.X.Z.mul(b.X.Z).add(a.Y.Z.mul(b.Y.Z));
    }

    public static void CompleteMatrixSandwichByTranspose(Matrix3x3Wide a, Matrix3x3Wide b, Symmetric3x3Wide result) {
        result.XX = a.X.X.mul(b.X.X).add(a.X.Y.mul(b.X.Y)).add(a.X.Z.mul(b.X.Z));
        result.YX = a.Y.X.mul(b.X.X).add(a.Y.Y.mul(b.X.Y)).add(a.Y.Z.mul(b.X.Z));
        result.YY = a.Y.X.mul(b.Y.X).add(a.Y.Y.mul(b.Y.Y)).add(a.Y.Z.mul(b.Y.Z));
        result.ZX = a.Z.X.mul(b.X.X).add(a.Z.Y.mul(b.X.Y)).add(a.Z.Z.mul(b.X.Z));
        result.ZY = a.Z.X.mul(b.Y.X).add(a.Z.Y.mul(b.Y.Y)).add(a.Z.Z.mul(b.Y.Z));
        result.ZZ = a.Z.X.mul(b.Z.X).add(a.Z.Y.mul(b.Z.Y)).add(a.Z.Z.mul(b.Z.Z));
    }

    public static void CompleteMatrixSandwichTranspose(Matrix3x3Wide a, Matrix3x3Wide b, Symmetric3x3Wide result) {
        result.XX = a.X.X.mul(b.X.X).add(a.Y.X.mul(b.Y.X)).add(a.Z.X.mul(b.Z.X));
        result.YX = a.X.Y.mul(b.X.X).add(a.Y.Y.mul(b.Y.X)).add(a.Z.Y.mul(b.Z.X));
        result.YY = a.X.Y.mul(b.X.Y).add(a.Y.Y.mul(b.Y.Y)).add(a.Z.Y.mul(b.Z.Y));
        result.ZX = a.X.Z.mul(b.X.X).add(a.Y.Z.mul(b.Y.X)).add(a.Z.Z.mul(b.Z.X));
        result.ZY = a.X.Z.mul(b.X.Y).add(a.Y.Z.mul(b.Y.Y)).add(a.Z.Z.mul(b.Z.Y));
        result.ZZ = a.X.Z.mul(b.X.Z).add(a.Y.Z.mul(b.Y.Z)).add(a.Z.Z.mul(b.Z.Z));
    }

    public static void TransformWithoutOverlap(Vector3Wide v, Symmetric3x3Wide m, Vector3Wide result) {
        result.X = v.X.mul(m.XX).add(v.Y.mul(m.YX)).add(v.Z.mul(m.ZX));
        result.Y = v.X.mul(m.YX).add(v.Y.mul(m.YY)).add(v.Z.mul(m.ZY));
        result.Z = v.X.mul(m.ZX).add(v.Y.mul(m.ZY)).add(v.Z.mul(m.ZZ));
    }

    public static void WriteFirst(Symmetric3x3 scalar, Symmetric3x3Wide wide) {
        WriteSlot(scalar, 0, wide);
    }

    public static void WriteSlot(Symmetric3x3 scalar, int slotIndex, Symmetric3x3Wide wide) {
        wide.XX = wide.XX.withLane(slotIndex, scalar.XX);
        wide.YX = wide.YX.withLane(slotIndex, scalar.YX);
        wide.YY = wide.YY.withLane(slotIndex, scalar.YY);
        wide.ZX = wide.ZX.withLane(slotIndex, scalar.ZX);
        wide.ZY = wide.ZY.withLane(slotIndex, scalar.ZY);
        wide.ZZ = wide.ZZ.withLane(slotIndex, scalar.ZZ);
    }

    public static void ReadSlot(Symmetric3x3Wide wide, int slotIndex, Symmetric3x3 dst) {
        dst.XX = wide.XX.lane(slotIndex);
        dst.YX = wide.YX.lane(slotIndex);
        dst.YY = wide.YY.lane(slotIndex);
        dst.ZX = wide.ZX.lane(slotIndex);
        dst.ZY = wide.ZY.lane(slotIndex);
        dst.ZZ = wide.ZZ.lane(slotIndex);
    }

    public void copyFrom(Symmetric3x3Wide other) {
        this.XX = other.XX;
        this.YX = other.YX;
        this.YY = other.YY;
        this.ZX = other.ZX;
        this.ZY = other.ZY;
        this.ZZ = other.ZZ;
    }
}
