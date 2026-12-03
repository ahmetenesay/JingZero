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

/**
 * Lower left triangle (including diagonal) of a wide SIMD 4x4 symmetric matrix.
 * <p>Source: {@code BepuUtilities/Symmetric4x4Wide.cs}</p>
 */
public final class Symmetric4x4Wide {

    public FloatVector XX = BepuSimd.FLOAT_ZERO;
    public FloatVector YX = BepuSimd.FLOAT_ZERO;
    public FloatVector YY = BepuSimd.FLOAT_ZERO;
    public FloatVector ZX = BepuSimd.FLOAT_ZERO;
    public FloatVector ZY = BepuSimd.FLOAT_ZERO;
    public FloatVector ZZ = BepuSimd.FLOAT_ZERO;
    public FloatVector WX = BepuSimd.FLOAT_ZERO;
    public FloatVector WY = BepuSimd.FLOAT_ZERO;
    public FloatVector WZ = BepuSimd.FLOAT_ZERO;
    public FloatVector WW = BepuSimd.FLOAT_ZERO;

    public Symmetric4x4Wide() {
    }

    public static void Scale(Symmetric4x4Wide m, FloatVector scale, Symmetric4x4Wide result) {
        result.XX = m.XX.mul(scale);
        result.YX = m.YX.mul(scale);
        result.YY = m.YY.mul(scale);
        result.ZX = m.ZX.mul(scale);
        result.ZY = m.ZY.mul(scale);
        result.ZZ = m.ZZ.mul(scale);
        result.WX = m.WX.mul(scale);
        result.WY = m.WY.mul(scale);
        result.WZ = m.WZ.mul(scale);
        result.WW = m.WW.mul(scale);
    }

    public static void InvertWithoutOverlap(Symmetric4x4Wide m, Symmetric4x4Wide result) {
        FloatVector s0 = m.XX.mul(m.YY).sub(m.YX.mul(m.YX));
        FloatVector s1 = m.XX.mul(m.ZY).sub(m.YX.mul(m.ZX));
        FloatVector s2 = m.XX.mul(m.WY).sub(m.YX.mul(m.WX));
        FloatVector s3 = m.YX.mul(m.ZY).sub(m.YY.mul(m.ZX));
        FloatVector s4 = m.YX.mul(m.WY).sub(m.YY.mul(m.WX));
        FloatVector s5 = m.ZX.mul(m.WY).sub(m.ZY.mul(m.WX));
        FloatVector c5 = m.ZZ.mul(m.WW).sub(m.WZ.mul(m.WZ));
        FloatVector c4 = m.ZY.mul(m.WW).sub(m.WY.mul(m.WZ));
        FloatVector c3 = m.ZY.mul(m.WZ).sub(m.WY.mul(m.ZZ));
        FloatVector c2 = m.ZX.mul(m.WW).sub(m.WX.mul(m.WZ));
        FloatVector c1 = m.ZX.mul(m.WZ).sub(m.WX.mul(m.ZZ));

        FloatVector det = s0.mul(c5).sub(s1.mul(c4)).add(s2.mul(c3)).add(s3.mul(c2)).sub(s4.mul(c1)).add(s5.mul(s5));
        jdk.incubator.vector.VectorMask<Float> valid = det.abs().compare(jdk.incubator.vector.VectorOperators.GT, 1e-30f);
        FloatVector safeDet = BepuSimd.FLOAT_ONE.blend(det, valid);
        FloatVector detInv = BepuSimd.FLOAT_ZERO.blend(BepuSimd.FLOAT_ONE.div(safeDet), valid);

        result.XX = m.YY.mul(c5).sub(m.ZY.mul(c4)).add(m.WY.mul(c3)).mul(detInv);
        result.YX = m.YX.neg().mul(c5).add(m.ZY.mul(c2)).sub(m.WY.mul(c1)).mul(detInv);
        result.YY = m.XX.mul(c5).sub(m.ZX.mul(c2)).add(m.WX.mul(c1)).mul(detInv);
        result.ZX = m.YX.mul(c4).sub(m.YY.mul(c2)).add(m.WY.mul(s5)).mul(detInv);
        result.ZY = m.XX.neg().mul(c4).add(m.YX.mul(c2)).sub(m.WX.mul(s5)).mul(detInv);
        result.ZZ = m.WX.mul(s4).sub(m.WY.mul(s2)).add(m.WW.mul(s0)).mul(detInv);
        result.WX = m.YX.neg().mul(c3).add(m.YY.mul(c1)).sub(m.ZY.mul(s5)).mul(detInv);
        result.WY = m.XX.mul(c3).sub(m.YX.mul(c1)).add(m.ZX.mul(s5)).mul(detInv);
        result.WZ = m.WX.neg().mul(s3).add(m.WY.mul(s1)).sub(m.WZ.mul(s0)).mul(detInv);
        result.WW = m.ZX.mul(s3).sub(m.ZY.mul(s1)).add(m.ZZ.mul(s0)).mul(detInv);
    }

    public static void TransformWithoutOverlap(Vector4Wide v, Symmetric4x4Wide m, Vector4Wide result) {
        result.X = v.X.mul(m.XX).add(v.Y.mul(m.YX)).add(v.Z.mul(m.ZX)).add(v.W.mul(m.WX));
        result.Y = v.X.mul(m.YX).add(v.Y.mul(m.YY)).add(v.Z.mul(m.ZY)).add(v.W.mul(m.WY));
        result.Z = v.X.mul(m.ZX).add(v.Y.mul(m.ZY)).add(v.Z.mul(m.ZZ)).add(v.W.mul(m.WZ));
        result.W = v.X.mul(m.WX).add(v.Y.mul(m.WY)).add(v.Z.mul(m.WZ)).add(v.W.mul(m.WW));
    }
}
