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
 * A transformation composed of a linear transformation and a translation.
 * <p>Source: {@code BepuUtilities/AffineTransform.cs}</p>
 */
public final class AffineTransform {

    /**
     * Translation in the affine transform.
     */
    public final Vector3 Translation;
    /**
     * Linear transform in the affine transform.
     */
    public final Matrix3x3 LinearTransform;

    public AffineTransform() {
        this.Translation = new Vector3();
        this.LinearTransform = new Matrix3x3();
    }

    /**
     * Constructs a new affine transform with identity linear part and given translation.
     */
    public AffineTransform(Vector3 translation) {
        this.LinearTransform = Matrix3x3.Identity();
        this.Translation = new Vector3(translation);
    }

    /**
     * Constructs a new affine transform from orientation and translation.
     */
    public AffineTransform(Quaternion orientation, Vector3 translation) {
        this.LinearTransform = new Matrix3x3();
        Matrix3x3.CreateFromQuaternion(orientation, this.LinearTransform);
        this.Translation = new Vector3(translation);
    }

    /**
     * Constructs a new SRT affine transform from scaling, orientation, and translation.
     */
    public AffineTransform(Vector3 scaling, Quaternion orientation, Vector3 translation) {
        this.LinearTransform = new Matrix3x3();
        Matrix3x3.CreateScale(scaling, this.LinearTransform);
        Matrix3x3 rotation = new Matrix3x3();
        Matrix3x3.CreateFromQuaternion(orientation, rotation);
        Matrix3x3.Multiply(this.LinearTransform, rotation, this.LinearTransform);
        this.Translation = new Vector3(translation);
    }

    /**
     * Constructs a new affine transform from linear transform and translation.
     */
    public AffineTransform(Matrix3x3 linearTransform, Vector3 translation) {
        this.LinearTransform = new Matrix3x3(linearTransform);
        this.Translation = new Vector3(translation);
    }

    /**
     * Gets the identity affine transform.
     */
    public static AffineTransform Identity() {
        return new AffineTransform(Matrix3x3.Identity(), Vector3.Zero());
    }

    /**
     * Transforms a vector by an affine transform.
     */
    public static void Transform(Vector3 position, AffineTransform transform, Vector3 transformed) {
        Matrix3x3.Transform(position, transform.LinearTransform, transformed);
        Vector3.Add(transformed, transform.Translation, transformed);
    }

    /**
     * Inverts an affine transform.
     */
    public static void Invert(AffineTransform transform, AffineTransform inverse) {
        Matrix3x3.Invert(transform.LinearTransform, inverse.LinearTransform);
        Matrix3x3.Transform(transform.Translation, inverse.LinearTransform, inverse.Translation);
        Vector3.Negate(inverse.Translation, inverse.Translation);
    }

    /**
     * Inverts a rigid transform (orthogonal linear part).
     */
    public static void InvertRigid(AffineTransform transform, AffineTransform inverse) {
        Matrix3x3.Transpose(transform.LinearTransform, inverse.LinearTransform);
        Matrix3x3.Transform(transform.Translation, inverse.LinearTransform, inverse.Translation);
        Vector3.Negate(inverse.Translation, inverse.Translation);
    }

    /**
     * Multiplies a transform by another transform.
     */
    public static void Multiply(AffineTransform a, AffineTransform b, AffineTransform transform) {
        Vector3 translation = new Vector3();
        Matrix3x3.Transform(a.Translation, b.LinearTransform, translation);
        Vector3.Add(b.Translation, translation, transform.Translation);
        Matrix3x3.Multiply(a.LinearTransform, b.LinearTransform, transform.LinearTransform);
    }
}
