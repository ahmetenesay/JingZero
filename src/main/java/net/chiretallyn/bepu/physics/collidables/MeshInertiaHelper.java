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

import net.chiretallyn.bepu.utilities.BepuMklAccelerator;
import net.chiretallyn.bepu.utilities.Matrix3x3;
import net.chiretallyn.bepu.utilities.Symmetric3x3;
import net.chiretallyn.bepu.utilities.Vector3;

/**
 * Provides helpers for computing the inertia of objects with triangular surfaces ({@code MeshInertiaHelper.cs}).
 */
public final class MeshInertiaHelper {

    private MeshInertiaHelper() {
    }

    /**
     * Computes the inertia contribution of a tetrahedron (0, a, b, c) with the given mass.
     */
    public static void ComputeTetrahedronContribution(Vector3 a, Vector3 b, Vector3 c, float mass, Symmetric3x3 inertiaTensor) {
        float diagScale = mass * (6f / 60f);
        inertiaTensor.XX = diagScale * (
                a.Y * a.Y + a.Z * a.Z + b.Y * b.Y + b.Z * b.Z + c.Y * c.Y + c.Z * c.Z +
                        b.Y * c.Y + b.Z * c.Z + a.Y * (b.Y + c.Y) + a.Z * (b.Z + c.Z));
        inertiaTensor.YY = diagScale * (
                a.X * a.X + a.Z * a.Z + b.X * b.X + b.Z * b.Z + c.X * c.X + c.Z * c.Z +
                        b.X * c.X + b.Z * c.Z + a.X * (b.X + c.X) + a.Z * (b.Z + c.Z));
        inertiaTensor.ZZ = diagScale * (
                a.X * a.X + a.Y * a.Y + b.X * b.X + b.Y * b.Y + c.X * c.X + c.Y * c.Y +
                        b.X * c.X + b.Y * c.Y + a.X * (b.X + c.X) + a.Y * (b.Y + c.Y));
        float offScale = mass * (6f / 120f);
        inertiaTensor.YX = offScale * (-2f * b.X * b.Y - 2f * c.X * c.Y - b.Y * c.X - b.X * c.Y - a.Y * (b.X + c.X) - a.X * (2f * a.Y + b.Y + c.Y));
        inertiaTensor.ZX = offScale * (-2f * b.X * b.Z - 2f * c.X * c.Z - b.Z * c.X - b.X * c.Z - a.Z * (b.X + c.X) - a.X * (2f * a.Z + b.Z + c.Z));
        inertiaTensor.ZY = offScale * (-2f * b.Y * b.Z - 2f * c.Y * c.Z - b.Z * c.Y - b.Y * c.Z - a.Z * (b.Y + c.Y) - a.Y * (2f * a.Z + b.Z + c.Z));
    }

    /**
     * Computes the signed volume of a tetrahedron where the fourth vertex is at the origin.
     */
    public static float ComputeTetrahedronVolume(Vector3 a, Vector3 b, Vector3 c) {
        return (1f / 6f) * Vector3.Dot(Vector3.Cross(b, a), c);
    }

    /**
     * Integrates the inertia contribution of a tetrahedron with vertices a, b, c, (0,0,0) assuming density 1.
     */
    public static float ComputeTetrahedronContribution(Vector3 a, Vector3 b, Vector3 c, Symmetric3x3 inertiaTensor) {
        float volume = ComputeTetrahedronVolume(a, b, c);
        ComputeTetrahedronContribution(a, b, c, volume, inertiaTensor);
        return volume;
    }

    /**
     * Computes the inertia of a closed mesh. Returns the computed volume.
     */
    public static float ComputeClosedInertia(ITriangleSource triangleSource, float mass, Symmetric3x3 inertia) {
        float volume = 0f;
        Symmetric3x3 summed = new Symmetric3x3();
        Symmetric3x3 contrib = new Symmetric3x3();
        Vector3 a = new Vector3(), b = new Vector3(), c = new Vector3();
        while (triangleSource.GetNextTriangle(a, b, c)) {
            float tVol = ComputeTetrahedronContribution(a, b, c, contrib);
            Symmetric3x3.Add(summed, contrib, summed);
            volume += tVol;
        }
        Symmetric3x3.Scale(summed, mass / volume, inertia);
        return volume;
    }

    /**
     * Computes the inertia and center of mass of a closed mesh. Returns the computed volume.
     */
    public static float ComputeClosedInertia(ITriangleSource triangleSource, float mass, Symmetric3x3 inertia, Vector3 center) {
        float volume = 0f;
        Symmetric3x3 summed = new Symmetric3x3();
        Symmetric3x3 contrib = new Symmetric3x3();
        center.set(0f, 0f, 0f);
        Vector3 a = new Vector3(), b = new Vector3(), c = new Vector3();
        while (triangleSource.GetNextTriangle(a, b, c)) {
            float tVol = ComputeTetrahedronContribution(a, b, c, contrib);
            Symmetric3x3.Add(summed, contrib, summed);
            volume += tVol;
            center.X += (a.X + b.X + c.X) * tVol;
            center.Y += (a.Y + b.Y + c.Y) * tVol;
            center.Z += (a.Z + b.Z + c.Z) * tVol;
        }
        float invVol = 1f / volume;
        center.scaleInPlace(invVol * 0.25f);
        Symmetric3x3.Scale(summed, mass * invVol, inertia);
        return volume;
    }

    /**
     * Computes the volume and center of mass of a closed mesh.
     */
    public static float ComputeClosedCenterOfMass(ITriangleSource triangleSource, Vector3 center) {
        center.set(0f, 0f, 0f);
        float volume = 0f;
        Vector3 a = new Vector3(), b = new Vector3(), c = new Vector3();
        while (triangleSource.GetNextTriangle(a, b, c)) {
            float tVol = ComputeTetrahedronVolume(a, b, c);
            volume += tVol;
            center.X += tVol * (a.X + b.X + c.X);
            center.Y += tVol * (a.Y + b.Y + c.Y);
            center.Z += tVol * (a.Z + b.Z + c.Z);
        }
        float inv = 1f / (volume * 4f);
        center.scaleInPlace(inv);
        return volume;
    }

    /**
     * Integrates the inertia contribution from a single triangle with the given mass.
     */
    public static void ComputeTriangleContribution(Vector3 a, Vector3 b, Vector3 c, float mass, Symmetric3x3 inertiaTensor) {
        float diagScale = mass * (2f / 12f);
        inertiaTensor.XX = diagScale * (a.Y * a.Y + a.Z * a.Z + b.Y * b.Y + b.Z * b.Z + c.Y * c.Y + c.Z * c.Z +
                a.Y * b.Y + a.Z * b.Z + a.Y * c.Y + b.Y * c.Y + a.Z * c.Z + b.Z * c.Z);
        inertiaTensor.YY = diagScale * (a.X * a.X + a.Z * a.Z + b.X * b.X + b.Z * b.Z + c.X * c.X + c.Z * c.Z +
                a.X * b.X + a.Z * b.Z + a.X * c.X + b.X * c.X + a.Z * c.Z + b.Z * c.Z);
        inertiaTensor.ZZ = diagScale * (a.X * a.X + a.Y * a.Y + b.X * b.X + b.Y * b.Y + c.X * c.X + c.Y * c.Y +
                a.X * b.X + a.Y * b.Y + a.X * c.X + b.X * c.X + a.Y * c.Y + b.Y * c.Y);
        float offScale = mass * (2f / 24f);
        inertiaTensor.YX = offScale * (-a.Y * (b.X + c.X) - b.Y * (2f * b.X + c.X) - (b.X + 2f * c.X) * c.Y - a.X * (2f * a.Y + b.Y + c.Y));
        inertiaTensor.ZX = offScale * (-a.Z * (b.X + c.X) - b.Z * (2f * b.X + c.X) - (b.X + 2f * c.X) * c.Z - a.X * (2f * a.Z + b.Z + c.Z));
        inertiaTensor.ZY = offScale * (-a.Z * (b.Y + c.Y) - b.Z * (2f * b.Y + c.Y) - (b.Y + 2f * c.Y) * c.Z - a.Y * (2f * a.Z + b.Z + c.Z));
    }

    /**
     * Computes the area of a triangle.
     */
    public static float ComputeTriangleArea(Vector3 a, Vector3 b, Vector3 c) {
        return 0.5f * Vector3.Cross(Vector3.subtract(b, a), Vector3.subtract(c, a)).Length();
    }

    /**
     * Integrates the inertia contribution from a single triangle assuming density 1. Returns area.
     */
    public static float ComputeTriangleContribution(Vector3 a, Vector3 b, Vector3 c, Symmetric3x3 inertiaTensor) {
        float area = ComputeTriangleArea(a, b, c);
        ComputeTriangleContribution(a, b, c, area, inertiaTensor);
        return area;
    }

    /**
     * Computes the inertia of an open mesh (triangle soup).
     */
    public static void ComputeOpenInertia(ITriangleSource triangleSource, float mass, Symmetric3x3 inertia) {
        float area = 0f;
        inertia.setZero();
        Symmetric3x3 contrib = new Symmetric3x3();
        Vector3 a = new Vector3(), b = new Vector3(), c = new Vector3();
        while (triangleSource.GetNextTriangle(a, b, c)) {
            area += ComputeTriangleContribution(a, b, c, contrib);
            Symmetric3x3.Add(contrib, inertia, inertia);
        }
        Symmetric3x3.Scale(inertia, mass / area, inertia);
    }

    /**
     * Computes the inertia and center of mass of an open mesh (triangle soup).
     */
    public static void ComputeOpenInertia(ITriangleSource triangleSource, float mass, Symmetric3x3 inertia, Vector3 center) {
        center.set(0f, 0f, 0f);
        float area = 0f;
        inertia.setZero();
        Symmetric3x3 contrib = new Symmetric3x3();
        Vector3 a = new Vector3(), b = new Vector3(), c = new Vector3();
        while (triangleSource.GetNextTriangle(a, b, c)) {
            float tArea = ComputeTriangleContribution(a, b, c, contrib);
            area += tArea;
            center.X += tArea * (a.X + b.X + c.X);
            center.Y += tArea * (a.Y + b.Y + c.Y);
            center.Z += tArea * (a.Z + b.Z + c.Z);
            Symmetric3x3.Add(contrib, inertia, inertia);
        }
        float invArea = 1f / area;
        center.scaleInPlace(invArea * (1f / 3f));
        Symmetric3x3.Scale(inertia, mass * invArea, inertia);
    }

    /**
     * Computes the center of mass of an open mesh (triangle soup).
     */
    public static Vector3 ComputeOpenCenterOfMass(ITriangleSource triangleSource) {
        Vector3 center = new Vector3();
        float area = 0f;
        Vector3 a = new Vector3(), b = new Vector3(), c = new Vector3();
        while (triangleSource.GetNextTriangle(a, b, c)) {
            float tArea = ComputeTriangleArea(a, b, c);
            area += tArea;
            center.X += tArea * (a.X + b.X + c.X);
            center.Y += tArea * (a.Y + b.Y + c.Y);
            center.Z += tArea * (a.Z + b.Z + c.Z);
        }
        center.scaleInPlace(1f / (area * 3f));
        return center;
    }

    /**
     * Computes the parallel-axis theorem inertia offset tensor.
     */
    public static void GetInertiaOffset(float mass, Vector3 offset, Symmetric3x3 inertiaOffset) {
        float x2 = offset.X * offset.X;
        float y2 = offset.Y * offset.Y;
        float z2 = offset.Z * offset.Z;
        float diag = x2 + y2 + z2;
        inertiaOffset.XX = mass * (x2 - diag);
        inertiaOffset.YX = mass * (offset.X * offset.Y);
        inertiaOffset.YY = mass * (y2 - diag);
        inertiaOffset.ZX = mass * (offset.X * offset.Z);
        inertiaOffset.ZY = mass * (offset.Y * offset.Z);
        inertiaOffset.ZZ = mass * (z2 - diag);
    }

    /**
     * Diagonalizes a 3x3 symmetric inertia tensor into its principal moments of inertia and
     * orthonormal principal axes using Intel oneMKL LAPACK ({@code LAPACKE_ssyevd}) via {@link BepuMklAccelerator}.
     *
     * @param inertiaTensor       Input symmetric inertia tensor.
     * @param principalMomentsOut Receives the three ascending principal moments {@code (I1, I2, I3)}.
     * @param principalAxesOut    Receives the orthonormal principal axes as columns (rows {@code X, Y, Z} of {@link Matrix3x3}).
     * @return {@code true} if eigendecomposition succeeded.
     */
    public static boolean ComputePrincipalAxes(Symmetric3x3 inertiaTensor, Vector3 principalMomentsOut, Matrix3x3 principalAxesOut) {
        float[] mat = {
                inertiaTensor.XX, inertiaTensor.YX, inertiaTensor.ZX,
                inertiaTensor.YX, inertiaTensor.YY, inertiaTensor.ZY,
                inertiaTensor.ZX, inertiaTensor.ZY, inertiaTensor.ZZ
        };
        float[] evals = new float[3];
        if (!BepuMklAccelerator.symmetricEigenDecomposition(mat, evals, 3)) {
            return false;
        }
        principalMomentsOut.set(evals[0], evals[1], evals[2]);
        principalAxesOut.X.set(mat[0], mat[3], mat[6]);
        principalAxesOut.Y.set(mat[1], mat[4], mat[7]);
        principalAxesOut.Z.set(mat[2], mat[5], mat[8]);
        return true;
    }

    /**
     * Defines a type capable of providing a sequence of triangles.
     */
    public interface ITriangleSource {
        boolean GetNextTriangle(Vector3 a, Vector3 b, Vector3 c);
    }
}
