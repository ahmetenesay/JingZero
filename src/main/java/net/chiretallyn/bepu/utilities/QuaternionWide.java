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
import net.chiretallyn.bepu.utilities.memory.UnmanagedCodec;

import java.lang.foreign.MemorySegment;

/**
 * Wide SIMD quaternion with {@link BepuSimd#VECTOR_WIDTH} lanes backed by Java Vector API {@link FloatVector}.
 * <p>Source: {@code BepuUtilities/QuaternionWide.cs}</p>
 */
public final class QuaternionWide {

    public static final UnmanagedCodec<QuaternionWide> CODEC = new UnmanagedCodec<>() {
        @Override
        public int byteSize() {
            return BepuSimd.VECTOR_BYTE_SIZE * 4;
        }

        @Override
        public int alignment() {
            return BepuSimd.VECTOR_BYTE_SIZE;
        }

        @Override
        public QuaternionWide create() {
            return new QuaternionWide();
        }

        @Override
        public void read(MemorySegment seg, long off, QuaternionWide dst) {
            long s = BepuSimd.VECTOR_BYTE_SIZE;
            dst.X = BepuSimd.loadFloat(seg, off);
            dst.Y = BepuSimd.loadFloat(seg, off + s);
            dst.Z = BepuSimd.loadFloat(seg, off + s * 2L);
            dst.W = BepuSimd.loadFloat(seg, off + s * 3L);
        }

        @Override
        public void write(MemorySegment seg, long off, QuaternionWide src) {
            long s = BepuSimd.VECTOR_BYTE_SIZE;
            BepuSimd.storeFloat(seg, off, src.X);
            BepuSimd.storeFloat(seg, off + s, src.Y);
            BepuSimd.storeFloat(seg, off + s * 2L, src.Z);
            BepuSimd.storeFloat(seg, off + s * 3L, src.W);
        }
    };

    public FloatVector X = BepuSimd.FLOAT_ZERO;
    public FloatVector Y = BepuSimd.FLOAT_ZERO;
    public FloatVector Z = BepuSimd.FLOAT_ZERO;
    public FloatVector W = BepuSimd.FLOAT_ONE;

    public QuaternionWide() {
    }

    public QuaternionWide(FloatVector x, FloatVector y, FloatVector z, FloatVector w) {
        this.X = x;
        this.Y = y;
        this.Z = z;
        this.W = w;
    }

    public static void Broadcast(Quaternion source, QuaternionWide broadcasted) {
        broadcasted.X = BepuSimd.broadcast(source.X);
        broadcasted.Y = BepuSimd.broadcast(source.Y);
        broadcasted.Z = BepuSimd.broadcast(source.Z);
        broadcasted.W = BepuSimd.broadcast(source.W);
    }

    public static void Rebroadcast(QuaternionWide source, int slotIndex, QuaternionWide broadcasted) {
        broadcasted.X = BepuSimd.broadcast(source.X.lane(slotIndex));
        broadcasted.Y = BepuSimd.broadcast(source.Y.lane(slotIndex));
        broadcasted.Z = BepuSimd.broadcast(source.Z.lane(slotIndex));
        broadcasted.W = BepuSimd.broadcast(source.W.lane(slotIndex));
    }

    /**
     * Constructs a wide quaternion from a wide 3x3 rotation matrix.
     */
    public static void CreateFromRotationMatrix(Matrix3x3Wide r, QuaternionWide q) {
        FloatVector oneAddX = BepuSimd.FLOAT_ONE.add(r.X.X);
        FloatVector oneSubX = BepuSimd.FLOAT_ONE.sub(r.X.X);
        FloatVector yAddZ = r.Y.Y.add(r.Z.Z);
        FloatVector ySubZ = r.Y.Y.sub(r.Z.Z);
        FloatVector tX = oneAddX.sub(yAddZ);
        FloatVector tY = oneSubX.add(ySubZ);
        FloatVector tZ = oneSubX.sub(ySubZ);
        FloatVector tW = oneAddX.add(yAddZ);

        IntVector useUpper = BepuSimd.lessThan(r.Z.Z, BepuSimd.FLOAT_ZERO);
        IntVector useUpperUpper = BepuSimd.greaterThan(r.X.X, r.Y.Y);
        IntVector useLowerUpper = BepuSimd.lessThan(r.X.X, r.Y.Y.neg());

        FloatVector t = BepuSimd.conditionalSelect(useUpper,
                BepuSimd.conditionalSelect(useUpperUpper, tX, tY),
                BepuSimd.conditionalSelect(useLowerUpper, tZ, tW));
        FloatVector xyAddYx = r.X.Y.add(r.Y.X);
        FloatVector yzSubZy = r.Y.Z.sub(r.Z.Y);
        FloatVector zxAddXz = r.Z.X.add(r.X.Z);
        q.X = BepuSimd.conditionalSelect(useUpper,
                BepuSimd.conditionalSelect(useUpperUpper, tX, xyAddYx),
                BepuSimd.conditionalSelect(useLowerUpper, zxAddXz, yzSubZy));
        FloatVector yzAddZy = r.Y.Z.add(r.Z.Y);
        FloatVector zxSubXz = r.Z.X.sub(r.X.Z);
        q.Y = BepuSimd.conditionalSelect(useUpper,
                BepuSimd.conditionalSelect(useUpperUpper, xyAddYx, tY),
                BepuSimd.conditionalSelect(useLowerUpper, yzAddZy, zxSubXz));
        FloatVector xySubYx = r.X.Y.sub(r.Y.X);
        q.Z = BepuSimd.conditionalSelect(useUpper,
                BepuSimd.conditionalSelect(useUpperUpper, zxAddXz, yzAddZy),
                BepuSimd.conditionalSelect(useLowerUpper, tZ, xySubYx));
        q.W = BepuSimd.conditionalSelect(useUpper,
                BepuSimd.conditionalSelect(useUpperUpper, yzSubZy, zxSubXz),
                BepuSimd.conditionalSelect(useLowerUpper, xySubYx, tW));

        FloatVector scale = BepuSimd.broadcast(0.5f).div(t.sqrt());
        Scale(q, scale, q);
    }

    public static void Add(QuaternionWide a, QuaternionWide b, QuaternionWide result) {
        result.X = a.X.add(b.X);
        result.Y = a.Y.add(b.Y);
        result.Z = a.Z.add(b.Z);
        result.W = a.W.add(b.W);
    }

    public static void Scale(QuaternionWide q, FloatVector scale, QuaternionWide result) {
        result.X = q.X.mul(scale);
        result.Y = q.Y.mul(scale);
        result.Z = q.Z.mul(scale);
        result.W = q.W.mul(scale);
    }

    public static void Normalize(QuaternionWide q, QuaternionWide result) {
        FloatVector invNorm = BepuSimd.FLOAT_ONE.div(q.Length());
        Scale(q, invNorm, result);
    }

    public static QuaternionWide Normalize(QuaternionWide q) {
        QuaternionWide r = new QuaternionWide();
        Normalize(q, r);
        return r;
    }

    public static void Negate(QuaternionWide q, QuaternionWide negated) {
        negated.X = q.X.neg();
        negated.Y = q.Y.neg();
        negated.Z = q.Z.neg();
        negated.W = q.W.neg();
    }

    public static void GetQuaternionBetweenNormalizedVectors(Vector3Wide v1, Vector3Wide v2, QuaternionWide q) {
        FloatVector dot = Vector3Wide.Dot(v1, v2);
        Vector3Wide cross = Vector3Wide.Cross(v1, v2);
        IntVector useNormalCase = BepuSimd.greaterThan(dot, BepuSimd.broadcast(-0.999999f));
        FloatVector absX = v1.X.abs(), absY = v1.Y.abs(), absZ = v1.Z.abs();
        IntVector xIsSmallest = BepuSimd.lessThan(absX, absY).and(BepuSimd.lessThan(absX, absZ));
        IntVector yIsSmaller = BepuSimd.lessThan(absY, absZ);
        q.X = BepuSimd.conditionalSelect(useNormalCase, cross.X,
                BepuSimd.conditionalSelect(xIsSmallest, BepuSimd.FLOAT_ZERO, BepuSimd.conditionalSelect(yIsSmaller, v1.Z.neg(), v1.Y.neg())));
        q.Y = BepuSimd.conditionalSelect(useNormalCase, cross.Y,
                BepuSimd.conditionalSelect(xIsSmallest, v1.Z.neg(), BepuSimd.conditionalSelect(yIsSmaller, BepuSimd.FLOAT_ZERO, v1.X)));
        q.Z = BepuSimd.conditionalSelect(useNormalCase, cross.Z,
                BepuSimd.conditionalSelect(xIsSmallest, v1.Y, BepuSimd.conditionalSelect(yIsSmaller, v1.X, BepuSimd.FLOAT_ZERO)));
        q.W = BepuSimd.conditionalSelect(useNormalCase, dot.add(BepuSimd.FLOAT_ONE), BepuSimd.FLOAT_ZERO);
        Normalize(q, q);
    }

    public static FloatVector GetAxisAngleFromQuaternion(QuaternionWide q, Vector3Wide axisOut) {
        IntVector shouldNegate = BepuSimd.lessThan(q.W, BepuSimd.FLOAT_ZERO);
        axisOut.X = BepuSimd.conditionalSelect(shouldNegate, q.X.neg(), q.X);
        axisOut.Y = BepuSimd.conditionalSelect(shouldNegate, q.Y.neg(), q.Y);
        axisOut.Z = BepuSimd.conditionalSelect(shouldNegate, q.Z.neg(), q.Z);
        FloatVector qw = BepuSimd.conditionalSelect(shouldNegate, q.W.neg(), q.W);

        FloatVector axisLength = Vector3Wide.Length(axisOut);
        Vector3Wide.Scale(axisOut, BepuSimd.FLOAT_ONE.div(axisLength), axisOut);
        IntVector useFallback = BepuSimd.lessThan(axisLength, BepuSimd.broadcast(1e-14f));
        axisOut.X = BepuSimd.conditionalSelect(useFallback, BepuSimd.FLOAT_ONE, axisOut.X);
        axisOut.Y = BepuSimd.conditionalSelect(useFallback, BepuSimd.FLOAT_ZERO, axisOut.Y);
        axisOut.Z = BepuSimd.conditionalSelect(useFallback, BepuSimd.FLOAT_ZERO, axisOut.Z);
        return MathHelper.Acos(qw).mul(2.0f);
    }

    public static void TransformWithoutOverlap(Vector3Wide v, QuaternionWide rotation, Vector3Wide result) {
        FloatVector x2 = rotation.X.add(rotation.X);
        FloatVector y2 = rotation.Y.add(rotation.Y);
        FloatVector z2 = rotation.Z.add(rotation.Z);
        FloatVector xx2 = rotation.X.mul(x2), xy2 = rotation.X.mul(y2), xz2 = rotation.X.mul(z2);
        FloatVector yy2 = rotation.Y.mul(y2), yz2 = rotation.Y.mul(z2), zz2 = rotation.Z.mul(z2);
        FloatVector wx2 = rotation.W.mul(x2), wy2 = rotation.W.mul(y2), wz2 = rotation.W.mul(z2);
        result.X = v.X.mul(BepuSimd.FLOAT_ONE.sub(yy2).sub(zz2)).add(v.Y.mul(xy2.sub(wz2))).add(v.Z.mul(xz2.add(wy2)));
        result.Y = v.X.mul(xy2.add(wz2)).add(v.Y.mul(BepuSimd.FLOAT_ONE.sub(xx2).sub(zz2))).add(v.Z.mul(yz2.sub(wx2)));
        result.Z = v.X.mul(xz2.sub(wy2)).add(v.Y.mul(yz2.add(wx2))).add(v.Z.mul(BepuSimd.FLOAT_ONE.sub(xx2).sub(yy2)));
    }

    public static void Transform(Vector3Wide v, QuaternionWide rotation, Vector3Wide result) {
        FloatVector vx = v.X, vy = v.Y, vz = v.Z;
        FloatVector x2 = rotation.X.add(rotation.X);
        FloatVector y2 = rotation.Y.add(rotation.Y);
        FloatVector z2 = rotation.Z.add(rotation.Z);
        FloatVector xx2 = rotation.X.mul(x2), xy2 = rotation.X.mul(y2), xz2 = rotation.X.mul(z2);
        FloatVector yy2 = rotation.Y.mul(y2), yz2 = rotation.Y.mul(z2), zz2 = rotation.Z.mul(z2);
        FloatVector wx2 = rotation.W.mul(x2), wy2 = rotation.W.mul(y2), wz2 = rotation.W.mul(z2);
        result.X = vx.mul(BepuSimd.FLOAT_ONE.sub(yy2).sub(zz2)).add(vy.mul(xy2.sub(wz2))).add(vz.mul(xz2.add(wy2)));
        result.Y = vx.mul(xy2.add(wz2)).add(vy.mul(BepuSimd.FLOAT_ONE.sub(xx2).sub(zz2))).add(vz.mul(yz2.sub(wx2)));
        result.Z = vx.mul(xz2.sub(wy2)).add(vy.mul(yz2.add(wx2))).add(vz.mul(BepuSimd.FLOAT_ONE.sub(xx2).sub(yy2)));
    }

    public static Vector3Wide Transform(Vector3Wide v, QuaternionWide rotation) {
        Vector3Wide r = new Vector3Wide();
        TransformWithoutOverlap(v, rotation, r);
        return r;
    }

    public static void TransformByConjugate(Vector3Wide v, QuaternionWide rotation, Vector3Wide result) {
        FloatVector vx = v.X, vy = v.Y, vz = v.Z;
        FloatVector x2 = rotation.X.add(rotation.X);
        FloatVector y2 = rotation.Y.add(rotation.Y);
        FloatVector z2 = rotation.Z.add(rotation.Z);
        FloatVector xx2 = rotation.X.mul(x2), xy2 = rotation.X.mul(y2), xz2 = rotation.X.mul(z2);
        FloatVector yy2 = rotation.Y.mul(y2), yz2 = rotation.Y.mul(z2), zz2 = rotation.Z.mul(z2);
        FloatVector nW = rotation.W.neg();
        FloatVector wx2 = nW.mul(x2), wy2 = nW.mul(y2), wz2 = nW.mul(z2);
        result.X = vx.mul(BepuSimd.FLOAT_ONE.sub(yy2).sub(zz2)).add(vy.mul(xy2.sub(wz2))).add(vz.mul(xz2.add(wy2)));
        result.Y = vx.mul(xy2.add(wz2)).add(vy.mul(BepuSimd.FLOAT_ONE.sub(xx2).sub(zz2))).add(vz.mul(yz2.sub(wx2)));
        result.Z = vx.mul(xz2.sub(wy2)).add(vy.mul(yz2.add(wx2))).add(vz.mul(BepuSimd.FLOAT_ONE.sub(xx2).sub(yy2)));
    }

    public static Vector3Wide TransformUnitX(QuaternionWide rotation) {
        FloatVector y2 = rotation.Y.add(rotation.Y), z2 = rotation.Z.add(rotation.Z);
        FloatVector xy2 = rotation.X.mul(y2), xz2 = rotation.X.mul(z2), yy2 = rotation.Y.mul(y2), zz2 = rotation.Z.mul(z2);
        FloatVector wy2 = rotation.W.mul(y2), wz2 = rotation.W.mul(z2);
        return new Vector3Wide(BepuSimd.FLOAT_ONE.sub(yy2).sub(zz2), xy2.add(wz2), xz2.sub(wy2));
    }

    public static Vector3Wide TransformUnitY(QuaternionWide rotation) {
        FloatVector x2 = rotation.X.add(rotation.X), y2 = rotation.Y.add(rotation.Y), z2 = rotation.Z.add(rotation.Z);
        FloatVector xx2 = rotation.X.mul(x2), xy2 = rotation.X.mul(y2), yz2 = rotation.Y.mul(z2), zz2 = rotation.Z.mul(z2);
        FloatVector wx2 = rotation.W.mul(x2), wz2 = rotation.W.mul(z2);
        return new Vector3Wide(xy2.sub(wz2), BepuSimd.FLOAT_ONE.sub(xx2).sub(zz2), yz2.add(wx2));
    }

    public static Vector3Wide TransformUnitZ(QuaternionWide rotation) {
        FloatVector x2 = rotation.X.add(rotation.X), y2 = rotation.Y.add(rotation.Y), z2 = rotation.Z.add(rotation.Z);
        FloatVector xx2 = rotation.X.mul(x2), xz2 = rotation.X.mul(z2), yy2 = rotation.Y.mul(y2), yz2 = rotation.Y.mul(z2);
        FloatVector wx2 = rotation.W.mul(x2), wy2 = rotation.W.mul(y2);
        return new Vector3Wide(xz2.add(wy2), yz2.sub(wx2), BepuSimd.FLOAT_ONE.sub(xx2).sub(yy2));
    }

    public static void TransformUnitZ(QuaternionWide rotation, Vector3Wide result) {
        Vector3Wide r = TransformUnitZ(rotation);
        result.copyFrom(r);
    }

    public QuaternionWide copy() {
        return new QuaternionWide(X, Y, Z, W);
    }

    public static void TransformUnitXY(QuaternionWide rotation, Vector3Wide x, Vector3Wide y) {
        FloatVector x2 = rotation.X.add(rotation.X), y2 = rotation.Y.add(rotation.Y), z2 = rotation.Z.add(rotation.Z);
        FloatVector xx2 = rotation.X.mul(x2), xy2 = rotation.X.mul(y2), xz2 = rotation.X.mul(z2);
        FloatVector yy2 = rotation.Y.mul(y2), yz2 = rotation.Y.mul(z2), zz2 = rotation.Z.mul(z2);
        FloatVector wx2 = rotation.W.mul(x2), wy2 = rotation.W.mul(y2), wz2 = rotation.W.mul(z2);
        x.X = BepuSimd.FLOAT_ONE.sub(yy2).sub(zz2);
        x.Y = xy2.add(wz2);
        x.Z = xz2.sub(wy2);
        y.X = xy2.sub(wz2);
        y.Y = BepuSimd.FLOAT_ONE.sub(xx2).sub(zz2);
        y.Z = yz2.add(wx2);
    }

    public static void TransformUnitXZ(QuaternionWide rotation, Vector3Wide x, Vector3Wide z) {
        FloatVector qX2 = rotation.X.add(rotation.X), qY2 = rotation.Y.add(rotation.Y), qZ2 = rotation.Z.add(rotation.Z);
        FloatVector YY = qY2.mul(rotation.Y), ZZ = qZ2.mul(rotation.Z);
        FloatVector XY = qX2.mul(rotation.Y), ZW = qZ2.mul(rotation.W);
        FloatVector XZ = qX2.mul(rotation.Z), YW = qY2.mul(rotation.W);
        FloatVector XX = qX2.mul(rotation.X), XW = qX2.mul(rotation.W), YZ = qY2.mul(rotation.Z);
        x.X = BepuSimd.FLOAT_ONE.sub(YY).sub(ZZ);
        x.Y = XY.add(ZW);
        x.Z = XZ.sub(YW);
        z.X = XZ.add(YW);
        z.Y = YZ.sub(XW);
        z.Z = BepuSimd.FLOAT_ONE.sub(XX).sub(YY);
    }

    public static void ConcatenateWithoutOverlap(QuaternionWide a, QuaternionWide b, QuaternionWide result) {
        result.X = a.W.mul(b.X).add(a.X.mul(b.W)).add(a.Z.mul(b.Y)).sub(a.Y.mul(b.Z));
        result.Y = a.W.mul(b.Y).add(a.Y.mul(b.W)).add(a.X.mul(b.Z)).sub(a.Z.mul(b.X));
        result.Z = a.W.mul(b.Z).add(a.Z.mul(b.W)).add(a.Y.mul(b.X)).sub(a.X.mul(b.Y));
        result.W = a.W.mul(b.W).sub(a.X.mul(b.X)).sub(a.Y.mul(b.Y)).sub(a.Z.mul(b.Z));
    }

    public static void Concatenate(QuaternionWide a, QuaternionWide b, QuaternionWide result) {
        FloatVector x = a.W.mul(b.X).add(a.X.mul(b.W)).add(a.Z.mul(b.Y)).sub(a.Y.mul(b.Z));
        FloatVector y = a.W.mul(b.Y).add(a.Y.mul(b.W)).add(a.X.mul(b.Z)).sub(a.Z.mul(b.X));
        FloatVector z = a.W.mul(b.Z).add(a.Z.mul(b.W)).add(a.Y.mul(b.X)).sub(a.X.mul(b.Y));
        FloatVector w = a.W.mul(b.W).sub(a.X.mul(b.X)).sub(a.Y.mul(b.Y)).sub(a.Z.mul(b.Z));
        result.X = x;
        result.Y = y;
        result.Z = z;
        result.W = w;
    }

    /**
     * Computes the conjugate (note: matches BEPU's sign convention negating W, representing the identical inverse rotation).
     */
    public static void Conjugate(QuaternionWide quaternion, QuaternionWide result) {
        result.X = quaternion.X;
        result.Y = quaternion.Y;
        result.Z = quaternion.Z;
        result.W = quaternion.W.neg();
    }

    public static void ConditionalSelect(IntVector condition, QuaternionWide left, QuaternionWide right, QuaternionWide result) {
        result.X = BepuSimd.conditionalSelect(condition, left.X, right.X);
        result.Y = BepuSimd.conditionalSelect(condition, left.Y, right.Y);
        result.Z = BepuSimd.conditionalSelect(condition, left.Z, right.Z);
        result.W = BepuSimd.conditionalSelect(condition, left.W, right.W);
    }

    public static void ReadFirst(QuaternionWide source, Quaternion target) {
        ReadSlot(source, 0, target);
    }

    public static void ReadSlot(QuaternionWide wide, int slotIndex, Quaternion narrow) {
        narrow.set(wide.X.lane(slotIndex), wide.Y.lane(slotIndex), wide.Z.lane(slotIndex), wide.W.lane(slotIndex));
    }

    public static void WriteFirst(Quaternion source, QuaternionWide targetSlot) {
        WriteSlot(source, 0, targetSlot);
    }

    public static void WriteSlot(Quaternion source, int slotIndex, QuaternionWide target) {
        target.X = target.X.withLane(slotIndex, source.X);
        target.Y = target.Y.withLane(slotIndex, source.Y);
        target.Z = target.Z.withLane(slotIndex, source.Z);
        target.W = target.W.withLane(slotIndex, source.W);
    }

    public void copyFrom(QuaternionWide other) {
        this.X = other.X;
        this.Y = other.Y;
        this.Z = other.Z;
        this.W = other.W;
    }

    public void writeSlot(int slotIndex, Quaternion source) {
        this.X = this.X.withLane(slotIndex, source.X);
        this.Y = this.Y.withLane(slotIndex, source.Y);
        this.Z = this.Z.withLane(slotIndex, source.Z);
        this.W = this.W.withLane(slotIndex, source.W);
    }

    public FloatVector LengthSquared() {
        return X.mul(X).add(Y.mul(Y)).add(Z.mul(Z)).add(W.mul(W));
    }

    public FloatVector Length() {
        return LengthSquared().sqrt();
    }
}
