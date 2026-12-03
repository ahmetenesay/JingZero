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

import net.chiretallyn.bepu.physics.BodyInertia;
import net.chiretallyn.bepu.physics.IShapeRayHitHandler;
import net.chiretallyn.bepu.physics.RigidPose;
import net.chiretallyn.bepu.physics.collisiondetection.collisiontasks.ICollisionTaskOverlaps;
import net.chiretallyn.bepu.physics.collisiondetection.collisiontasks.ICollisionTaskSubpairOverlaps;
import net.chiretallyn.bepu.physics.collisiondetection.collisiontasks.OverlapQueryForPair;
import net.chiretallyn.bepu.physics.trees.*;
import net.chiretallyn.bepu.utilities.*;
import net.chiretallyn.bepu.utilities.IForEachRef.IBreakableForEach;
import net.chiretallyn.bepu.utilities.memory.Buffer;
import net.chiretallyn.bepu.utilities.memory.BufferPool;
import net.chiretallyn.jing_zero.world.spatial.EmbreeWorldAccelerator;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/**
 * Triangle mesh shape backed by a {@link Tree} BVH and direct Intel Embree 4
 * {@link BepuEmbreeAccelerator.TriangleMeshScene} ray-triangle SBVH acceleration ({@code Mesh.cs}).
 */
public final class Mesh implements IHomogeneousCompoundShape<Triangle, Triangle.TriangleWide> {

    /**
     * Type id of mesh shapes.
     */
    public static final int Id = 8;

    private static final int EMBREE_TRIANGLE_SCENE_THRESHOLD = 16;

    /**
     * Acceleration structure of the mesh (Embree 4 accelerated by default via {@link Tree}).
     */
    public Tree Tree;
    /**
     * Buffer of triangles composing the mesh.
     */
    public Buffer<Triangle> Triangles;
    Vector3 scale;
    Vector3 inverseScale;
    private volatile BepuEmbreeAccelerator.TriangleMeshScene embreeTriangleScene;

    public Mesh() {
        this.Tree = new Tree();
        this.Triangles = Buffer.empty(Triangle.CODEC);
        this.scale = new Vector3(1f, 1f, 1f);
        this.inverseScale = new Vector3(1f, 1f, 1f);
    }

    public Mesh(Buffer<Triangle> triangles, Vector3 scale, BufferPool pool, IThreadDispatcher dispatcher) {
        this.Triangles = triangles;
        this.Tree = new Tree(pool, Math.max(1, triangles.Length()));
        setScale(scale);
        if (triangles.Length() > 0) {
            Buffer<NodeChild> subtrees = pool.take(triangles.Length(), NodeChild.CODEC);
            FillSubtreesForTriangles(triangles, subtrees);
            if (dispatcher != null) {
                this.Tree.BinnedBuild(subtrees, pool, dispatcher, null, 0, -1, -1, 4096, 16, 64, 1f / 16f, 64, false);
            } else {
                this.Tree.BinnedBuild(subtrees, pool);
            }
            pool.returnBuffer(subtrees);
        }
    }

    public Mesh(Buffer<Triangle> triangles, Vector3 scale, BufferPool pool) {
        this(triangles, scale, pool, null);
    }

    /**
     * Deserializes a mesh from a byte array produced by {@link #Serialize(byte[])}.
     */
    public Mesh(byte[] data, BufferPool pool) {
        if (data.length < 16) throw new IllegalArgumentException("Data is not large enough to contain a header.");
        MemorySegment src = MemorySegment.ofArray(data);
        setScale(new Vector3(src.get(ValueLayout.JAVA_FLOAT_UNALIGNED, 0), src.get(ValueLayout.JAVA_FLOAT_UNALIGNED, 4), src.get(ValueLayout.JAVA_FLOAT_UNALIGNED, 8)));
        int triCount = src.get(ValueLayout.JAVA_INT_UNALIGNED, 12);
        int triBytes = triCount * Triangle.BYTE_SIZE;
        byte[] treeSlice = new byte[data.length - 16 - triBytes];
        System.arraycopy(data, 16 + triBytes, treeSlice, 0, treeSlice.length);
        this.Tree = new Tree(treeSlice, pool);
        this.Triangles = pool.take(Math.max(1, triCount), Triangle.CODEC).Slice(0, triCount);
        if (triBytes > 0) MemorySegment.copy(src, 16, Triangles.Memory, 0, triBytes);
    }

    public static void FillSubtreesForTriangles(Buffer<Triangle> triangles, Buffer<NodeChild> subtrees) {
        if (subtrees.Length() != triangles.Length()) {
            throw new IllegalArgumentException("Triangles and subtrees lengths should match.");
        }
        NodeChild st = new NodeChild();
        for (int i = 0; i < triangles.Length(); ++i) {
            Triangle t = triangles.get(i);
            st.Min.set(Math.min(t.A.X, Math.min(t.B.X, t.C.X)), Math.min(t.A.Y, Math.min(t.B.Y, t.C.Y)), Math.min(t.A.Z, Math.min(t.B.Z, t.C.Z)));
            st.Max.set(Math.max(t.A.X, Math.max(t.B.X, t.C.X)), Math.max(t.A.Y, Math.max(t.B.Y, t.C.Y)), Math.max(t.A.Z, Math.max(t.B.Z, t.C.Z)));
            st.LeafCount = 1;
            st.Index = net.chiretallyn.bepu.physics.trees.Tree.Encode(i);
            subtrees.set(i, st);
        }
    }

    public static Mesh CreateWithoutTreeBuild(Buffer<Triangle> triangles, Vector3 scale, BufferPool pool) {
        Mesh mesh = new Mesh();
        mesh.Triangles = triangles;
        mesh.Tree = new Tree(pool, Math.max(1, triangles.Length()));
        mesh.Tree.NodeCount = Math.max(1, triangles.Length() - 1);
        mesh.Tree.LeafCount = triangles.Length();
        mesh.setScale(scale);
        return mesh;
    }

    public static Mesh CreateWithSweepBuild(Buffer<Triangle> triangles, Vector3 scale, BufferPool pool) {
        Mesh mesh = CreateWithoutTreeBuild(triangles, scale, pool);
        Buffer<BoundingBox> bounds = pool.take(triangles.Length(), BoundingBox.CODEC);
        BoundingBox bb = new BoundingBox();
        for (int i = 0; i < triangles.Length(); ++i) {
            Triangle t = triangles.get(i);
            bb.Min.set(Math.min(t.A.X, Math.min(t.B.X, t.C.X)), Math.min(t.A.Y, Math.min(t.B.Y, t.C.Y)), Math.min(t.A.Z, Math.min(t.B.Z, t.C.Z)));
            bb.Max.set(Math.max(t.A.X, Math.max(t.B.X, t.C.X)), Math.max(t.A.Y, Math.max(t.B.Y, t.C.Y)), Math.max(t.A.Z, Math.max(t.B.Z, t.C.Z)));
            bounds.set(i, bb);
        }
        mesh.Tree.SweepBuild(pool, bounds);
        pool.returnBuffer(bounds);
        return mesh;
    }

    public Vector3 Scale() {
        return scale;
    }

    public void setScale(Vector3 value) {
        this.scale = new Vector3(value.X, value.Y, value.Z);
        this.inverseScale = new Vector3(
                value.X != 0f ? 1f / value.X : Float.MAX_VALUE,
                value.Y != 0f ? 1f / value.Y : Float.MAX_VALUE,
                value.Z != 0f ? 1f / value.Z : Float.MAX_VALUE);
    }

    public int GetSerializedByteCount() {
        return 16 + Triangles.Length() * Triangle.BYTE_SIZE + Tree.GetSerializedByteCount();
    }

    public void Serialize(byte[] data) {
        int req = GetSerializedByteCount();
        if (data.length < req)
            throw new IllegalArgumentException("Target buffer too small: " + data.length + " < " + req);
        MemorySegment dst = MemorySegment.ofArray(data);
        dst.set(ValueLayout.JAVA_FLOAT_UNALIGNED, 0, scale.X);
        dst.set(ValueLayout.JAVA_FLOAT_UNALIGNED, 4, scale.Y);
        dst.set(ValueLayout.JAVA_FLOAT_UNALIGNED, 8, scale.Z);
        dst.set(ValueLayout.JAVA_INT_UNALIGNED, 12, Triangles.Length());
        int triBytes = Triangles.Length() * Triangle.BYTE_SIZE;
        if (triBytes > 0) MemorySegment.copy(Triangles.Memory, 0, dst, 16, triBytes);
        byte[] treeBytes = new byte[Tree.GetSerializedByteCount()];
        Tree.Serialize(treeBytes);
        System.arraycopy(treeBytes, 0, data, 16 + triBytes, treeBytes.length);
    }

    @Override
    public int TypeId() {
        return Id;
    }

    @Override
    public int ChildCount() {
        return Triangles.Length();
    }

    @Override
    public void GetLocalChild(int triangleIndex, Triangle target) {
        Triangle s = Triangles.get(triangleIndex);
        target.A.set(scale.X * s.A.X, scale.Y * s.A.Y, scale.Z * s.A.Z);
        target.B.set(scale.X * s.B.X, scale.Y * s.B.Y, scale.Z * s.B.Z);
        target.C.set(scale.X * s.C.X, scale.Y * s.C.Y, scale.Z * s.C.Z);
    }

    @Override
    public Triangle GetLocalChild(int triangleIndex) {
        Triangle target = new Triangle();
        GetLocalChild(triangleIndex, target);
        return target;
    }

    @Override
    public void GetPosedLocalChild(int triangleIndex, Triangle target, RigidPose childPose) {
        GetLocalChild(triangleIndex, target);
        float cx = (target.A.X + target.B.X + target.C.X) * (1f / 3f);
        float cy = (target.A.Y + target.B.Y + target.C.Y) * (1f / 3f);
        float cz = (target.A.Z + target.B.Z + target.C.Z) * (1f / 3f);
        childPose.Position.set(cx, cy, cz);
        childPose.Orientation.set(0f, 0f, 0f, 1f);
        target.A.subtractInPlace(childPose.Position);
        target.B.subtractInPlace(childPose.Position);
        target.C.subtractInPlace(childPose.Position);
    }

    @Override
    public void GetLocalChild(int triangleIndex, Triangle.TriangleWide target) {
        GetLocalChild(triangleIndex, 0, target);
    }

    @Override
    public void GetLocalChild(int triangleIndex, int slotIndex, Triangle.TriangleWide target) {
        Triangle t = new Triangle();
        GetLocalChild(triangleIndex, t);
        target.WriteSlot(slotIndex, t);
    }

    @Override
    public void ComputeBounds(Quaternion orientation, Vector3 min, Vector3 max) {
        Matrix3x3 r = new Matrix3x3();
        Matrix3x3.CreateFromQuaternion(orientation, r);
        min.set(Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE);
        max.set(-Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE);
        Vector3 a = new Vector3(), b = new Vector3(), c = new Vector3();
        for (int i = 0; i < Triangles.Length(); ++i) {
            Triangle t = Triangles.get(i);
            Matrix3x3.Transform(Vector3.multiply(scale, t.A), r, a);
            Matrix3x3.Transform(Vector3.multiply(scale, t.B), r, b);
            Matrix3x3.Transform(Vector3.multiply(scale, t.C), r, c);
            min.set(Math.min(min.X, Math.min(a.X, Math.min(b.X, c.X))),
                    Math.min(min.Y, Math.min(a.Y, Math.min(b.Y, c.Y))),
                    Math.min(min.Z, Math.min(a.Z, Math.min(b.Z, c.Z))));
            max.set(Math.max(max.X, Math.max(a.X, Math.max(b.X, c.X))),
                    Math.max(max.Y, Math.max(a.Y, Math.max(b.Y, c.Y))),
                    Math.max(max.Z, Math.max(a.Z, Math.max(b.Z, c.Z))));
        }
    }

    @Override
    public ShapeBatch CreateShapeBatch(BufferPool pool, int initialCapacity, Shapes shapeBatches) {
        return new ShapeBatch.HomogeneousCompoundShapeBatch<Mesh, Triangle, Triangle.TriangleWide>(pool, initialCapacity, Id, 96);
    }

    private BepuEmbreeAccelerator.TriangleMeshScene getOrBuildEmbreeTriangleScene() {
        if (!BepuEmbreeAccelerator.isAvailable() || Triangles.Length() < EMBREE_TRIANGLE_SCENE_THRESHOLD) {
            return null;
        }
        BepuEmbreeAccelerator.TriangleMeshScene sc = this.embreeTriangleScene;
        if (sc != null && sc.isNative()) {
            return sc;
        }
        synchronized (this) {
            if (this.embreeTriangleScene != null && this.embreeTriangleScene.isNative()) {
                return this.embreeTriangleScene;
            }
            int triCount = Triangles.Length();
            if (triCount < EMBREE_TRIANGLE_SCENE_THRESHOLD) {
                return null;
            }
            float[] verts = new float[triCount * 9];
            for (int i = 0; i < triCount; ++i) {
                Triangle t = Triangles.get(i);
                int o = i * 9;
                verts[o] = t.A.X;
                verts[o + 1] = t.A.Y;
                verts[o + 2] = t.A.Z;
                verts[o + 3] = t.B.X;
                verts[o + 4] = t.B.Y;
                verts[o + 5] = t.B.Z;
                verts[o + 6] = t.C.X;
                verts[o + 7] = t.C.Y;
                verts[o + 8] = t.C.Z;
            }
            BepuEmbreeAccelerator.TriangleMeshScene built = new BepuEmbreeAccelerator.TriangleMeshScene(verts, triCount);
            if (built.isNative()) {
                this.embreeTriangleScene = built;
                return built;
            }
            built.close();
            return null;
        }
    }

    private synchronized void invalidateEmbreeTriangleScene() {
        BepuEmbreeAccelerator.TriangleMeshScene sc = this.embreeTriangleScene;
        this.embreeTriangleScene = null;
        if (sc != null) {
            sc.close();
        }
    }

    @Override
    public <TRayHitHandler extends IShapeRayHitHandler> void RayTest(RigidPose pose, RayData ray, float[] maximumT, BufferPool pool, TRayHitHandler hitHandler) {
        Matrix3x3 orientation = new Matrix3x3();
        Matrix3x3.CreateFromQuaternion(pose.Orientation, orientation);
        Vector3 localOrigin = new Vector3(), localDir = new Vector3();
        Matrix3x3.TransformTranspose(Vector3.subtract(ray.Origin, pose.Position), orientation, localOrigin);
        Matrix3x3.TransformTranspose(ray.Direction, orientation, localDir);
        localOrigin.X *= inverseScale.X;
        localOrigin.Y *= inverseScale.Y;
        localOrigin.Z *= inverseScale.Z;
        localDir.X *= inverseScale.X;
        localDir.Y *= inverseScale.Y;
        localDir.Z *= inverseScale.Z;

        // Default Intel Embree 4 direct triangle SBVH fast path (zero upcalls on miss or closest frontface hit)
        BepuEmbreeAccelerator.TriangleMeshScene triScene = getOrBuildEmbreeTriangleScene();
        if (triScene != null) {
            EmbreeWorldAccelerator.RayHitResult embHit = new EmbreeWorldAccelerator.RayHitResult();
            triScene.raycast(localOrigin.X, localOrigin.Y, localOrigin.Z, localDir.X, localDir.Y, localDir.Z,
                    0f, maximumT[0], embHit);
            if (!embHit.hit) {
                return;
            }
            int primIdx = embHit.primIndex;
            if (primIdx >= 0 && primIdx < Triangles.Length() && hitHandler.AllowTest(primIdx)) {
                float[] triT = new float[1];
                Vector3 triN = new Vector3();
                Triangle tri = Triangles.get(primIdx);
                if (Triangle.RayTest(tri.A, tri.B, tri.C, localOrigin, localDir, triT, triN) && triT[0] <= maximumT[0]) {
                    Vector3 scaledN = Vector3.multiply(triN, inverseScale);
                    Matrix3x3.Transform(scaledN, orientation, triN);
                    float len = triN.Length();
                    if (len > 0f) triN.scaleInPlace(1f / len);
                    hitHandler.OnRayHit(ray, maximumT, triT[0], triN, primIdx);
                    // Because Embree found the globally closest triangle, if handler clamped maximumT <= triT[0], no closer hit can exist.
                    if (maximumT[0] <= triT[0] + 1e-6f) {
                        return;
                    }
                }
            }
        }

        float[] triT = new float[1];
        Vector3 triN = new Vector3();
        IRayLeafTester leafTester = (leafIndex, rayData, maxTRef, p) -> {
            if (!hitHandler.AllowTest(leafIndex)) return;
            Triangle tri = Triangles.get(leafIndex);
            if (Triangle.RayTest(tri.A, tri.B, tri.C, rayData.Origin, rayData.Direction, triT, triN) && triT[0] <= maxTRef[0]) {
                Vector3 scaledN = Vector3.multiply(triN, inverseScale);
                Matrix3x3.Transform(scaledN, orientation, triN);
                float len = triN.Length();
                if (len > 0f) triN.scaleInPlace(1f / len);
                hitHandler.OnRayHit(ray, maxTRef, triT[0], triN, leafIndex);
            }
        };
        Tree.RayCast(localOrigin, localDir, maximumT, pool, leafTester);
    }

    @Override
    public <TRayHitHandler extends IShapeRayHitHandler> void RayTest(RigidPose pose, RaySource rays, BufferPool pool, TRayHitHandler hitHandler) {
        int rayCount = rays.RayCount();
        if (rayCount <= 0) return;

        // Default Intel Embree 4 8-wide AVX2 ray packet fast path for batched mesh raycasts
        BepuEmbreeAccelerator.TriangleMeshScene triScene = (rayCount >= 8) ? getOrBuildEmbreeTriangleScene() : null;
        if (triScene != null) {
            Matrix3x3 orientation = new Matrix3x3();
            Matrix3x3.CreateFromQuaternion(pose.Orientation, orientation);
            float[] ox = new float[rayCount], oy = new float[rayCount], oz = new float[rayCount];
            float[] dx = new float[rayCount], dy = new float[rayCount], dz = new float[rayCount];
            float[] tNear = new float[rayCount], tFar = new float[rayCount];
            Vector3 lo = new Vector3(), ld = new Vector3();
            for (int i = 0; i < rayCount; ++i) {
                RayData rd = rays.GetRay(i);
                Matrix3x3.TransformTranspose(Vector3.subtract(rd.Origin, pose.Position), orientation, lo);
                Matrix3x3.TransformTranspose(rd.Direction, orientation, ld);
                ox[i] = lo.X * inverseScale.X;
                oy[i] = lo.Y * inverseScale.Y;
                oz[i] = lo.Z * inverseScale.Z;
                dx[i] = ld.X * inverseScale.X;
                dy[i] = ld.Y * inverseScale.Y;
                dz[i] = ld.Z * inverseScale.Z;
                tNear[i] = 0f;
                tFar[i] = rays.GetMaximumT(i);
            }
            int[] prims = new int[rayCount];
            float[] hitT = new float[rayCount];
            float[] hnx = new float[rayCount], hny = new float[rayCount], hnz = new float[rayCount];
            triScene.raycastPacket8(ox, oy, oz, dx, dy, dz, tNear, tFar, rayCount, prims, hitT, hnx, hny, hnz);

            float[] maxT = new float[1];
            float[] triT = new float[1];
            Vector3 triN = new Vector3();
            for (int i = 0; i < rayCount; ++i) {
                int primIdx = prims[i];
                if (primIdx < 0) continue; // Exact AVX2 early-out miss
                RayData rd = rays.GetRay(i);
                maxT[0] = tFar[i];
                boolean resolved = false;
                if (primIdx < Triangles.Length() && hitHandler.AllowTest(primIdx)) {
                    Triangle tri = Triangles.get(primIdx);
                    lo.set(ox[i], oy[i], oz[i]);
                    ld.set(dx[i], dy[i], dz[i]);
                    if (Triangle.RayTest(tri.A, tri.B, tri.C, lo, ld, triT, triN) && triT[0] <= maxT[0]) {
                        Vector3 scaledN = Vector3.multiply(triN, inverseScale);
                        Matrix3x3.Transform(scaledN, orientation, triN);
                        float len = triN.Length();
                        if (len > 0f) triN.scaleInPlace(1f / len);
                        hitHandler.OnRayHit(rd, maxT, triT[0], triN, primIdx);
                        if (maxT[0] <= triT[0] + 1e-6f) {
                            resolved = true;
                        }
                    }
                }
                if (!resolved) {
                    lo.set(ox[i], oy[i], oz[i]);
                    ld.set(dx[i], dy[i], dz[i]);
                    IRayLeafTester leafTester = (leafIndex, rayData, maxTRef, p) -> {
                        if (!hitHandler.AllowTest(leafIndex)) return;
                        Triangle tri = Triangles.get(leafIndex);
                        if (Triangle.RayTest(tri.A, tri.B, tri.C, rayData.Origin, rayData.Direction, triT, triN) && triT[0] <= maxTRef[0]) {
                            Vector3 scaledN = Vector3.multiply(triN, inverseScale);
                            Matrix3x3.Transform(scaledN, orientation, triN);
                            float len = triN.Length();
                            if (len > 0f) triN.scaleInPlace(1f / len);
                            hitHandler.OnRayHit(rd, maxTRef, triT[0], triN, leafIndex);
                        }
                    };
                    Tree.RayCast(lo, ld, maxT, pool, leafTester);
                }
                rays.SetMaximumT(i, maxT[0]);
            }
            return;
        }

        float[] maxT = new float[1];
        for (int i = 0; i < rayCount; ++i) {
            RayData ray = rays.GetRay(i);
            maxT[0] = rays.GetMaximumT(i);
            RayTest(pose, ray, maxT, pool, hitHandler);
            rays.SetMaximumT(i, maxT[0]);
        }
    }

    @Override
    public <TOverlaps extends ICollisionTaskOverlaps<TSubpairOverlaps>, TSubpairOverlaps extends ICollisionTaskSubpairOverlaps>
    void FindLocalOverlaps(OverlapQueryForPair[] pairs, int pairCount, BufferPool pool, Shapes shapes, TOverlaps overlaps) {
        for (int i = 0; i < pairCount; ++i) {
            OverlapQueryForPair pair = pairs[i];
            Mesh mesh = (Mesh) pair.Container;
            Vector3 sMin = Vector3.multiply(mesh.inverseScale, pair.Min);
            Vector3 sMax = Vector3.multiply(mesh.inverseScale, pair.Max);
            TSubpairOverlaps target = overlaps.GetOverlapsForPair(i);
            mesh.Tree.GetOverlaps(Vector3.min(sMin, sMax), Vector3.max(sMin, sMax), pool, idx -> {
                target.Add(idx, pool);
                return true;
            });
        }
    }

    @Override
    public <TOverlaps extends ICollisionTaskSubpairOverlaps> void FindLocalOverlaps(Vector3 min, Vector3 max, Vector3 sweep, float maximumT, BufferPool pool, Shapes shapes, TOverlaps overlaps) {
        Vector3 sMin = Vector3.multiply(min, inverseScale);
        Vector3 sMax = Vector3.multiply(max, inverseScale);
        Vector3 sSweep = Vector3.multiply(sweep, inverseScale);
        Tree.Sweep(Vector3.min(sMin, sMax), Vector3.max(sMin, sMax), sSweep, maximumT, pool, (leafIndex, maxTRef) -> overlaps.Add(leafIndex, pool));
    }

    @Override
    public <TEnumerator extends IBreakableForEach<Integer>> void FindLocalOverlaps(Vector3 min, Vector3 max, BufferPool pool, Shapes shapes, TEnumerator enumerator) {
        Vector3 sMin = Vector3.multiply(min, inverseScale);
        Vector3 sMax = Vector3.multiply(max, inverseScale);
        Tree.GetOverlaps(Vector3.min(sMin, sMax), Vector3.max(sMin, sMax), pool, enumerator);
    }

    public void Recenter(Vector3 newCenter) {
        Vector3 scaledOffset = Vector3.multiply(newCenter, inverseScale);
        for (int i = 0; i < Triangles.Length(); ++i) {
            Triangle t = Triangles.get(i);
            t.A.subtractInPlace(scaledOffset);
            t.B.subtractInPlace(scaledOffset);
            t.C.subtractInPlace(scaledOffset);
            Triangles.set(i, t);
        }
        for (int i = 0; i < Tree.NodeCount; ++i) {
            Node n = Tree.Nodes.get(i);
            n.A.Min.subtractInPlace(scaledOffset);
            n.A.Max.subtractInPlace(scaledOffset);
            n.B.Min.subtractInPlace(scaledOffset);
            n.B.Max.subtractInPlace(scaledOffset);
            Tree.Nodes.set(i, n);
        }
        Tree.markEmbreeDirty();
        invalidateEmbreeTriangleScene();
    }

    public BodyInertia ComputeClosedInertia(float mass, Vector3 center) {
        MeshTriangleSource src = new MeshTriangleSource(this);
        Symmetric3x3 tensor = new Symmetric3x3(), offset = new Symmetric3x3(), recentered = new Symmetric3x3();
        MeshInertiaHelper.ComputeClosedInertia(src, mass, tensor, center);
        MeshInertiaHelper.GetInertiaOffset(mass, center, offset);
        Symmetric3x3.Add(tensor, offset, recentered);
        Recenter(center);
        BodyInertia inertia = new BodyInertia();
        Symmetric3x3.Invert(recentered, inertia.InverseInertiaTensor);
        inertia.InverseMass = 1f / mass;
        return inertia;
    }

    public BodyInertia ComputeClosedInertia(float mass) {
        MeshTriangleSource src = new MeshTriangleSource(this);
        Symmetric3x3 tensor = new Symmetric3x3();
        MeshInertiaHelper.ComputeClosedInertia(src, mass, tensor);
        BodyInertia inertia = new BodyInertia();
        Symmetric3x3.Invert(tensor, inertia.InverseInertiaTensor);
        inertia.InverseMass = 1f / mass;
        return inertia;
    }

    public BodyInertia ComputeOpenInertia(float mass, Vector3 center) {
        MeshTriangleSource src = new MeshTriangleSource(this);
        Symmetric3x3 tensor = new Symmetric3x3(), offset = new Symmetric3x3(), recentered = new Symmetric3x3();
        MeshInertiaHelper.ComputeOpenInertia(src, mass, tensor, center);
        MeshInertiaHelper.GetInertiaOffset(mass, center, offset);
        Symmetric3x3.Add(tensor, offset, recentered);
        Recenter(center);
        BodyInertia inertia = new BodyInertia();
        Symmetric3x3.Invert(recentered, inertia.InverseInertiaTensor);
        inertia.InverseMass = 1f / mass;
        return inertia;
    }

    public BodyInertia ComputeOpenInertia(float mass) {
        MeshTriangleSource src = new MeshTriangleSource(this);
        Symmetric3x3 tensor = new Symmetric3x3();
        MeshInertiaHelper.ComputeOpenInertia(src, mass, tensor);
        BodyInertia inertia = new BodyInertia();
        Symmetric3x3.Invert(tensor, inertia.InverseInertiaTensor);
        inertia.InverseMass = 1f / mass;
        return inertia;
    }

    public Vector3 ComputeClosedCenterOfMass() {
        Vector3 center = new Vector3();
        MeshInertiaHelper.ComputeClosedCenterOfMass(new MeshTriangleSource(this), center);
        return center;
    }

    public Vector3 ComputeOpenCenterOfMass() {
        return MeshInertiaHelper.ComputeOpenCenterOfMass(new MeshTriangleSource(this));
    }

    @Override
    public void Dispose(BufferPool bufferPool) {
        invalidateEmbreeTriangleScene();
        if (Triangles.Allocated()) {
            bufferPool.returnBuffer(Triangles);
            Triangles = Buffer.empty(Triangle.CODEC);
        }
        Tree.Dispose(bufferPool);
    }

    public static final class MeshTriangleSource implements MeshInertiaHelper.ITriangleSource {
        private final Mesh mesh;
        private int idx = 0;

        public MeshTriangleSource(Mesh mesh) {
            this.mesh = mesh;
        }

        @Override
        public boolean GetNextTriangle(Vector3 a, Vector3 b, Vector3 c) {
            if (idx < mesh.Triangles.Length()) {
                Triangle t = mesh.Triangles.get(idx++);
                a.set(t.A.X * mesh.scale.X, t.A.Y * mesh.scale.Y, t.A.Z * mesh.scale.Z);
                b.set(t.B.X * mesh.scale.X, t.B.Y * mesh.scale.Y, t.B.Z * mesh.scale.Z);
                c.set(t.C.X * mesh.scale.X, t.C.Y * mesh.scale.Y, t.C.Z * mesh.scale.Z);
                return true;
            }
            return false;
        }
    }
}
