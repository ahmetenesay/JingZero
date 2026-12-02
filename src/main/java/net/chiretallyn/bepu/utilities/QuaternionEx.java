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

/**
 * Provides additional functionality and low-overhead function variants for {@link Quaternion}s.
 * <p>Source: {@code BepuUtilities/QuaternionEx.cs}</p>
 */
public final class QuaternionEx {

    private QuaternionEx() {
    }

    public static void Add(Quaternion a, Quaternion b, Quaternion result) {
        result.set(a.X + b.X, a.Y + b.Y, a.Z + b.Z, a.W + b.W);
    }

    public static void Scale(Quaternion q, float scale, Quaternion result) {
        result.set(q.X * scale, q.Y * scale, q.Z * scale, q.W * scale);
    }

    /**
     * Concatenates two quaternions such that {@code transformed = (v * a) * b}. Assumes no output overlap.
     */
    public static void ConcatenateWithoutOverlap(Quaternion a, Quaternion b, Quaternion result) {
        result.X = a.W * b.X + a.X * b.W + a.Z * b.Y - a.Y * b.Z;
        result.Y = a.W * b.Y + a.Y * b.W + a.X * b.Z - a.Z * b.X;
        result.Z = a.W * b.Z + a.Z * b.W + a.Y * b.X - a.X * b.Y;
        result.W = a.W * b.W - a.X * b.X - a.Y * b.Y - a.Z * b.Z;
    }

    /**
     * Concatenates two quaternions safely even if {@code result} aliases {@code a} or {@code b}.
     */
    public static void Concatenate(Quaternion a, Quaternion b, Quaternion result) {
        float x = a.W * b.X + a.X * b.W + a.Z * b.Y - a.Y * b.Z;
        float y = a.W * b.Y + a.Y * b.W + a.X * b.Z - a.Z * b.X;
        float z = a.W * b.Z + a.Z * b.W + a.Y * b.X - a.X * b.Y;
        float w = a.W * b.W - a.X * b.X - a.Y * b.Y - a.Z * b.Z;
        result.set(x, y, z, w);
    }

    public static Quaternion Concatenate(Quaternion a, Quaternion b) {
        Quaternion result = new Quaternion();
        ConcatenateWithoutOverlap(a, b, result);
        return result;
    }

    public static Quaternion Identity() {
        return new Quaternion(0f, 0f, 0f, 1f);
    }

    /**
     * Constructs a quaternion from a 3x3 rotation matrix.
     */
    public static void CreateFromRotationMatrix(Matrix3x3 r, Quaternion q) {
        float t;
        if (r.Z.Z < 0f) {
            if (r.X.X > r.Y.Y) {
                t = 1f + r.X.X - r.Y.Y - r.Z.Z;
                q.set(t, r.X.Y + r.Y.X, r.Z.X + r.X.Z, r.Y.Z - r.Z.Y);
            } else {
                t = 1f - r.X.X + r.Y.Y - r.Z.Z;
                q.set(r.X.Y + r.Y.X, t, r.Y.Z + r.Z.Y, r.Z.X - r.X.Z);
            }
        } else {
            if (r.X.X < -r.Y.Y) {
                t = 1f - r.X.X - r.Y.Y + r.Z.Z;
                q.set(r.Z.X + r.X.Z, r.Y.Z + r.Z.Y, t, r.X.Y - r.Y.X);
            } else {
                t = 1f + r.X.X + r.Y.Y + r.Z.Z;
                q.set(r.Y.Z - r.Z.Y, r.Z.X - r.X.Z, r.X.Y - r.Y.X, t);
            }
        }
        Scale(q, 0.5f / (float) Math.sqrt(t), q);
    }

    public static Quaternion CreateFromRotationMatrix(Matrix3x3 r) {
        Quaternion q = new Quaternion();
        CreateFromRotationMatrix(r, q);
        return q;
    }

    public static void CreateFromRotationMatrix(Matrix r, Quaternion q) {
        Matrix3x3 m3 = new Matrix3x3();
        Matrix3x3.CreateFromMatrix(r, m3);
        CreateFromRotationMatrix(m3, q);
    }

    public static Quaternion CreateFromRotationMatrix(Matrix r) {
        Quaternion q = new Quaternion();
        CreateFromRotationMatrix(r, q);
        return q;
    }

    /**
     * Normalizes the quaternion in-place.
     */
    public static void NormalizeInPlace(Quaternion q) {
        float invLen = 1f / (float) Math.sqrt(q.X * q.X + q.Y * q.Y + q.Z * q.Z + q.W * q.W);
        q.X *= invLen;
        q.Y *= invLen;
        q.Z *= invLen;
        q.W *= invLen;
    }

    public static Quaternion Normalize(Quaternion quaternion) {
        Quaternion q = new Quaternion(quaternion);
        NormalizeInPlace(q);
        return q;
    }

    public static float LengthSquared(Quaternion quaternion) {
        return quaternion.LengthSquared();
    }

    public static float Length(Quaternion quaternion) {
        return quaternion.Length();
    }

    /**
     * Spherical linear interpolation between two quaternions.
     */
    public static void Slerp(Quaternion start, Quaternion end, float interpolationAmount, Quaternion result) {
        float ex = end.X, ey = end.Y, ez = end.Z, ew = end.W;
        double cosHalfTheta = start.W * ew + start.X * ex + start.Y * ey + start.Z * ez;
        if (cosHalfTheta < 0.0) {
            ex = -ex;
            ey = -ey;
            ez = -ez;
            ew = -ew;
            cosHalfTheta = -cosHalfTheta;
        }
        if (cosHalfTheta > (1.0 - 1e-12)) {
            result.set(start.X, start.Y, start.Z, start.W);
            return;
        }
        double halfTheta = Math.acos(cosHalfTheta);
        double sinHalfTheta = Math.sqrt(1.0 - cosHalfTheta * cosHalfTheta);
        double aFraction = Math.sin((1.0 - interpolationAmount) * halfTheta) / sinHalfTheta;
        double bFraction = Math.sin(interpolationAmount * halfTheta) / sinHalfTheta;
        result.set(
                (float) (start.X * aFraction + ex * bFraction),
                (float) (start.Y * aFraction + ey * bFraction),
                (float) (start.Z * aFraction + ez * bFraction),
                (float) (start.W * aFraction + ew * bFraction));
    }

    public static Quaternion Slerp(Quaternion start, Quaternion end, float interpolationAmount) {
        Quaternion r = new Quaternion();
        Slerp(start, end, interpolationAmount, r);
        return r;
    }

    public static void Conjugate(Quaternion quaternion, Quaternion result) {
        result.set(-quaternion.X, -quaternion.Y, -quaternion.Z, quaternion.W);
    }

    public static Quaternion Conjugate(Quaternion quaternion) {
        return new Quaternion(-quaternion.X, -quaternion.Y, -quaternion.Z, quaternion.W);
    }

    public static void Inverse(Quaternion quaternion, Quaternion result) {
        float invSqNorm = 1f / quaternion.LengthSquared();
        result.set(-quaternion.X * invSqNorm, -quaternion.Y * invSqNorm, -quaternion.Z * invSqNorm, quaternion.W * invSqNorm);
    }

    public static Quaternion Inverse(Quaternion quaternion) {
        Quaternion r = new Quaternion();
        Inverse(quaternion, r);
        return r;
    }

    public static void Negate(Quaternion a, Quaternion b) {
        b.set(-a.X, -a.Y, -a.Z, -a.W);
    }

    public static Quaternion Negate(Quaternion q) {
        return new Quaternion(-q.X, -q.Y, -q.Z, -q.W);
    }

    /**
     * Transforms the vector using a quaternion assuming {@code v != result}.
     */
    public static void TransformWithoutOverlap(Vector3 v, Quaternion rotation, Vector3 result) {
        float x2 = rotation.X + rotation.X;
        float y2 = rotation.Y + rotation.Y;
        float z2 = rotation.Z + rotation.Z;
        float xx2 = rotation.X * x2, xy2 = rotation.X * y2, xz2 = rotation.X * z2;
        float yy2 = rotation.Y * y2, yz2 = rotation.Y * z2, zz2 = rotation.Z * z2;
        float wx2 = rotation.W * x2, wy2 = rotation.W * y2, wz2 = rotation.W * z2;
        result.X = v.X * (1f - yy2 - zz2) + v.Y * (xy2 - wz2) + v.Z * (xz2 + wy2);
        result.Y = v.X * (xy2 + wz2) + v.Y * (1f - xx2 - zz2) + v.Z * (yz2 - wx2);
        result.Z = v.X * (xz2 - wy2) + v.Y * (yz2 + wx2) + v.Z * (1f - xx2 - yy2);
    }

    /**
     * Transforms the vector using a quaternion safely even if {@code v == result}.
     */
    public static void Transform(Vector3 v, Quaternion rotation, Vector3 result) {
        float vx = v.X, vy = v.Y, vz = v.Z;
        float x2 = rotation.X + rotation.X;
        float y2 = rotation.Y + rotation.Y;
        float z2 = rotation.Z + rotation.Z;
        float xx2 = rotation.X * x2, xy2 = rotation.X * y2, xz2 = rotation.X * z2;
        float yy2 = rotation.Y * y2, yz2 = rotation.Y * z2, zz2 = rotation.Z * z2;
        float wx2 = rotation.W * x2, wy2 = rotation.W * y2, wz2 = rotation.W * z2;
        result.set(
                vx * (1f - yy2 - zz2) + vy * (xy2 - wz2) + vz * (xz2 + wy2),
                vx * (xy2 + wz2) + vy * (1f - xx2 - zz2) + vz * (yz2 - wx2),
                vx * (xz2 - wy2) + vy * (yz2 + wx2) + vz * (1f - xx2 - yy2));
    }

    public static Vector3 Transform(Vector3 v, Quaternion rotation) {
        Vector3 r = new Vector3();
        TransformWithoutOverlap(v, rotation, r);
        return r;
    }

    public static void TransformUnitX(Quaternion rotation, Vector3 result) {
        float y2 = rotation.Y + rotation.Y, z2 = rotation.Z + rotation.Z;
        float xy2 = rotation.X * y2, xz2 = rotation.X * z2, yy2 = rotation.Y * y2, zz2 = rotation.Z * z2;
        float wy2 = rotation.W * y2, wz2 = rotation.W * z2;
        result.set(1f - yy2 - zz2, xy2 + wz2, xz2 - wy2);
    }

    public static void TransformUnitY(Quaternion rotation, Vector3 result) {
        float x2 = rotation.X + rotation.X, y2 = rotation.Y + rotation.Y, z2 = rotation.Z + rotation.Z;
        float xx2 = rotation.X * x2, xy2 = rotation.X * y2, yz2 = rotation.Y * z2, zz2 = rotation.Z * z2;
        float wx2 = rotation.W * x2, wz2 = rotation.W * z2;
        result.set(xy2 - wz2, 1f - xx2 - zz2, yz2 + wx2);
    }

    public static void TransformUnitZ(Quaternion rotation, Vector3 result) {
        float x2 = rotation.X + rotation.X, y2 = rotation.Y + rotation.Y, z2 = rotation.Z + rotation.Z;
        float xx2 = rotation.X * x2, xz2 = rotation.X * z2, yy2 = rotation.Y * y2, yz2 = rotation.Y * z2;
        float wx2 = rotation.W * x2, wy2 = rotation.W * y2;
        result.set(xz2 + wy2, yz2 - wx2, 1f - xx2 - yy2);
    }

    public static void CreateFromAxisAngle(Vector3 axis, float angle, Quaternion q) {
        double halfAngle = angle * 0.5;
        double s = Math.sin(halfAngle);
        q.set((float) (axis.X * s), (float) (axis.Y * s), (float) (axis.Z * s), (float) Math.cos(halfAngle));
    }

    public static Quaternion CreateFromAxisAngle(Vector3 axis, float angle) {
        Quaternion q = new Quaternion();
        CreateFromAxisAngle(axis, angle, q);
        return q;
    }

    public static void CreateFromYawPitchRoll(float yaw, float pitch, float roll, Quaternion q) {
        double hr = roll * 0.5, hp = pitch * 0.5, hy = yaw * 0.5;
        double sr = Math.sin(hr), sp = Math.sin(hp), sy = Math.sin(hy);
        double cr = Math.cos(hr), cp = Math.cos(hp), cy = Math.cos(hy);
        double cycp = cy * cp, cysp = cy * sp, sycp = sy * cp, sysp = sy * sp;
        q.set(
                (float) (cysp * cr + sycp * sr),
                (float) (sycp * cr - cysp * sr),
                (float) (cycp * sr - sysp * cr),
                (float) (cycp * cr + sysp * sr));
    }

    public static Quaternion CreateFromYawPitchRoll(float yaw, float pitch, float roll) {
        Quaternion q = new Quaternion();
        CreateFromYawPitchRoll(yaw, pitch, roll, q);
        return q;
    }

    public static float GetAngleFromQuaternion(Quaternion q) {
        float qw = Math.abs(q.W);
        if (qw > 1f) return 0f;
        return 2f * (float) Math.acos(qw);
    }

    public static float GetAxisAngleFromQuaternion(Quaternion q, Vector3 axisOut) {
        float qw = q.W;
        if (qw > 0f) {
            axisOut.set(q.X, q.Y, q.Z);
        } else {
            axisOut.set(-q.X, -q.Y, -q.Z);
            qw = -qw;
        }
        float lenSq = axisOut.LengthSquared();
        if (lenSq > 1e-14f) {
            float inv = 1f / (float) Math.sqrt(lenSq);
            axisOut.X *= inv;
            axisOut.Y *= inv;
            axisOut.Z *= inv;
            return 2f * (float) Math.acos(MathHelper.Clamp(qw, -1f, 1f));
        } else {
            axisOut.set(0f, 1f, 0f);
            return 0f;
        }
    }

    public static void GetQuaternionBetweenNormalizedVectors(Vector3 v1, Vector3 v2, Quaternion q) {
        float dot = Vector3.Dot(v1, v2);
        if (dot < -0.9999f) {
            float absX = Math.abs(v1.X), absY = Math.abs(v1.Y), absZ = Math.abs(v1.Z);
            if (absX < absY && absX < absZ) q.set(0f, -v1.Z, v1.Y, 0f);
            else if (absY < absZ) q.set(-v1.Z, 0f, v1.X, 0f);
            else q.set(-v1.Y, v1.X, 0f, 0f);
        } else {
            Vector3 axis = Vector3.Cross(v1, v2);
            q.set(axis.X, axis.Y, axis.Z, dot + 1f);
        }
        NormalizeInPlace(q);
    }

    public static void GetRelativeRotationWithoutOverlap(Quaternion start, Quaternion end, Quaternion relative) {
        Quaternion startInverse = new Quaternion();
        Conjugate(start, startInverse);
        ConcatenateWithoutOverlap(startInverse, end, relative);
    }

    public static void GetLocalRotationWithoutOverlap(Quaternion rotation, Quaternion targetBasis, Quaternion localRotation) {
        Quaternion basisInverse = new Quaternion();
        Conjugate(targetBasis, basisInverse);
        ConcatenateWithoutOverlap(rotation, basisInverse, localRotation);
    }
}
