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

import jdk.incubator.vector.FloatVector;
import jdk.incubator.vector.IntVector;
import net.chiretallyn.bepu.physics.BodyInertia;
import net.chiretallyn.bepu.physics.Helpers;
import net.chiretallyn.bepu.physics.RigidPose;
import net.chiretallyn.bepu.physics.RigidPoseWide;
import net.chiretallyn.bepu.physics.collisiondetection.ISupportFinder;
import net.chiretallyn.bepu.utilities.*;
import net.chiretallyn.bepu.utilities.memory.Buffer;
import net.chiretallyn.bepu.utilities.memory.BufferPool;
import net.chiretallyn.bepu.utilities.memory.UnmanagedCodec;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/**
 * Convex polyhedral hull shape with SIMD-bundled vertices and bounding planes ({@code ConvexHull.cs}).
 */
public final class ConvexHull implements IConvexShape, IDisposableShape {

    /**
     * Type id of convex hull shapes.
     */
    public static final int Id = 5;
    /**
     * Bundled points of the convex hull.
     */
    public Vector3Wide[] Points;
    /**
     * Bundled bounding planes associated with the convex hull's faces.
     */
    public HullBoundingPlanes[] BoundingPlanes;
    /**
     * Combined set of vertices used by each face (CCW in right-handed space).
     */
    public Buffer<HullVertexIndex> FaceVertexIndices;
    /**
     * Start indices of faces in {@link #FaceVertexIndices}.
     */
    public Buffer<Integer> FaceToVertexIndicesStart;
    public ConvexHull() {
        this.Points = new Vector3Wide[0];
        this.BoundingPlanes = new HullBoundingPlanes[0];
        this.FaceVertexIndices = Buffer.empty(HullVertexIndex.CODEC);
        this.FaceToVertexIndicesStart = Buffer.empty(UnmanagedCodec.INT);
    }
    /**
     * Creates a convex hull from a point set, returning the pre-recentering center of mass in {@code outCenter}.
     */
    public ConvexHull(Vector3[] points, BufferPool pool, Vector3 outCenter) {
        this();
        if (!ConvexHullHelper.CreateShape(points, pool, outCenter, this)) {
            throw new IllegalArgumentException("Could not create a convex hull from the point set; is it degenerate? Convex hull shapes must have volume.");
        }
    }

    @Override
    public int TypeId() {
        return Id;
    }

    public Buffer<HullVertexIndex> GetVertexIndicesForFace(int faceIndex) {
        int start = FaceToVertexIndicesStart.getInt(faceIndex);
        int nextFace = faceIndex + 1;
        int end = nextFace == FaceToVertexIndicesStart.Length() ? FaceVertexIndices.Length() : FaceToVertexIndicesStart.getInt(nextFace);
        return FaceVertexIndices.Slice(start, end - start);
    }

    public int[] GetVertexIndicesForFaceArray(int faceIndex) {
        Buffer<HullVertexIndex> buf = GetVertexIndicesForFace(faceIndex);
        int n = buf.Length();
        int[] arr = new int[n];
        for (int i = 0; i < n; ++i) {
            HullVertexIndex h = buf.Get(i);
            arr[i] = (h.BundleIndex << BundleIndexing.VectorShift) + h.InnerIndex;
        }
        return arr;
    }

    public void GetPoint(HullVertexIndex pointIndex, Vector3 point) {
        Vector3Wide.ReadSlot(Points[pointIndex.BundleIndex], pointIndex.InnerIndex, point);
    }

    public void GetPoint(int pointIndex, Vector3 point) {
        int bundleIndex = pointIndex >>> BundleIndexing.VectorShift;
        int innerIndex = pointIndex & BundleIndexing.VectorMask;
        Vector3Wide.ReadSlot(Points[bundleIndex], innerIndex, point);
    }

    public Vector3 GetPoint(int pointIndex) {
        Vector3 p = new Vector3();
        GetPoint(pointIndex, p);
        return p;
    }

    public Vector3 GetPoint(HullVertexIndex pointIndex) {
        Vector3 p = new Vector3();
        GetPoint(pointIndex, p);
        return p;
    }

    public int FaceCount() {
        return FaceToVertexIndicesStart.Length();
    }

    public Vector3 GetFaceNormal(int faceIndex) {
        int bundleIndex = faceIndex >>> BundleIndexing.VectorShift;
        int innerIndex = faceIndex & BundleIndexing.VectorMask;
        Vector3 n = new Vector3();
        Vector3Wide.ReadSlot(BoundingPlanes[bundleIndex].Normal, innerIndex, n);
        return n;
    }

    public float GetFaceOffset(int faceIndex) {
        int bundleIndex = faceIndex >>> BundleIndexing.VectorShift;
        int innerIndex = faceIndex & BundleIndexing.VectorMask;
        return BoundingPlanes[bundleIndex].Offset.lane(innerIndex);
    }

    @Override
    public void ComputeAngularExpansionData(float[] maximumRadius, float[] maximumAngularExpansion) {
        FloatVector maxSq = BepuSimd.FLOAT_ZERO;
        FloatVector minSq = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, Float.MAX_VALUE);
        for (Vector3Wide p : Points) {
            FloatVector cand = Vector3Wide.LengthSquared(p);
            maxSq = maxSq.max(cand);
            minSq = minSq.min(cand);
        }
        float maxR = (float) Math.sqrt(maxSq.reduceLanes(jdk.incubator.vector.VectorOperators.MAX));
        float minR = (float) Math.sqrt(minSq.reduceLanes(jdk.incubator.vector.VectorOperators.MIN));
        maximumRadius[0] = maxR;
        maximumAngularExpansion[0] = maxR - minR;
    }

    void computeBoundsWide(QuaternionWide orientationWide, Vector3 min, Vector3 max) {
        Matrix3x3Wide rot = new Matrix3x3Wide();
        Matrix3x3Wide.CreateFromQuaternion(orientationWide, rot);
        Vector3Wide minW = new Vector3Wide();
        Vector3Wide maxW = new Vector3Wide();
        Vector3Wide.Broadcast(new Vector3(Float.MAX_VALUE), minW);
        Vector3Wide.Broadcast(new Vector3(-Float.MAX_VALUE), maxW);
        Vector3Wide p = new Vector3Wide();
        for (Vector3Wide pt : Points) {
            Matrix3x3Wide.TransformWithoutOverlap(pt, rot, p);
            Vector3Wide.Min(minW, p, minW);
            Vector3Wide.Max(maxW, p, maxW);
        }
        min.set(
                minW.X.reduceLanes(jdk.incubator.vector.VectorOperators.MIN),
                minW.Y.reduceLanes(jdk.incubator.vector.VectorOperators.MIN),
                minW.Z.reduceLanes(jdk.incubator.vector.VectorOperators.MIN));
        max.set(
                maxW.X.reduceLanes(jdk.incubator.vector.VectorOperators.MAX),
                maxW.Y.reduceLanes(jdk.incubator.vector.VectorOperators.MAX),
                maxW.Z.reduceLanes(jdk.incubator.vector.VectorOperators.MAX));
    }

    @Override
    public void ComputeBounds(Quaternion orientation, Vector3 min, Vector3 max) {
        QuaternionWide ow = new QuaternionWide();
        QuaternionWide.Broadcast(orientation, ow);
        computeBoundsWide(ow, min, max);
    }

    @Override
    public BodyInertia ComputeInertia(float mass) {
        ConvexHullTriangleSource src = new ConvexHullTriangleSource(this);
        Symmetric3x3 tensor = new Symmetric3x3();
        float volume = MeshInertiaHelper.ComputeClosedInertia(src, mass, tensor);
        assert FaceToVertexIndicesStart.Length() > 2 && volume > 0f : "Convex hull must have volume.";
        BodyInertia inertia = new BodyInertia();
        inertia.InverseMass = 1f / mass;
        Symmetric3x3.Invert(tensor, inertia.InverseInertiaTensor);
        return inertia;
    }

    @Override
    public ShapeBatch CreateShapeBatch(BufferPool pool, int initialCapacity, Shapes shapeBatches) {
        return new ShapeBatch.ConvexHullShapeBatch(pool, initialCapacity);
    }

    @Override
    public boolean RayTest(RigidPose pose, Vector3 origin, Vector3 direction, float[] t, Vector3 normal) {
        Matrix3x3 orientation = new Matrix3x3();
        Matrix3x3.CreateFromQuaternion(pose.Orientation, orientation);
        Vector3 localOrigin = new Vector3(), localDir = new Vector3();
        Matrix3x3.TransformTranspose(Vector3.subtract(origin, pose.Position), orientation, localOrigin);
        Matrix3x3.TransformTranspose(direction, orientation, localDir);

        Vector3Wide originBundle = new Vector3Wide(), dirBundle = new Vector3Wide();
        Vector3Wide.Broadcast(localOrigin, originBundle);
        Vector3Wide.Broadcast(localDir, dirBundle);

        IntVector indexOffsets = Helpers.FillVectorWithLaneIndices();
        FloatVector latestEntryWide = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, -Float.MAX_VALUE);
        FloatVector earliestExitWide = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, Float.MAX_VALUE);
        IntVector latestEntryIndexBundle = BepuSimd.INT_ZERO;
        FloatVector epsilon = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 1e-14f);
        FloatVector negEpsilon = epsilon.neg();
        FloatVector minValue = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, -Float.MAX_VALUE);

        for (int i = 0; i < BoundingPlanes.length; ++i) {
            HullBoundingPlanes bp = BoundingPlanes[i];
            IntVector candIdx = IntVector.broadcast(BepuSimd.INT_SPECIES, i << BundleIndexing.VectorShift).add(indexOffsets);
            FloatVector numerator = bp.Offset.sub(Vector3Wide.Dot(originBundle, bp.Normal));
            FloatVector denom = Vector3Wide.Dot(dirBundle, bp.Normal);
            IntVector tiny = BepuSimd.lessThan(denom.abs(), epsilon);
            FloatVector clamped = BepuSimd.conditionalSelect(BepuSimd.lessThan(denom, BepuSimd.FLOAT_ZERO), negEpsilon, epsilon);
            denom = BepuSimd.conditionalSelect(tiny, clamped, denom);
            FloatVector planeT = numerator.div(denom);

            IntVector exitCand = BepuSimd.greaterThan(denom, BepuSimd.FLOAT_ZERO);
            IntVector laneExists = BepuSimd.greaterThan(bp.Offset, minValue);
            earliestExitWide = BepuSimd.conditionalSelect(laneExists.and(exitCand), planeT.min(earliestExitWide), earliestExitWide);
            IntVector entryCand = BepuSimd.greaterThan(planeT, latestEntryWide).and(BepuSimd.andNot(laneExists, exitCand));
            latestEntryWide = BepuSimd.conditionalSelect(entryCand, planeT, latestEntryWide);
            latestEntryIndexBundle = BepuSimd.conditionalSelect(entryCand, candIdx, latestEntryIndexBundle);
        }

        float latestEntryT = latestEntryWide.lane(0);
        float earliestExitT = earliestExitWide.lane(0);
        int latestEntryIndex = latestEntryIndexBundle.lane(0);
        for (int i = 1; i < BepuSimd.VECTOR_WIDTH; ++i) {
            float e = latestEntryWide.lane(i);
            if (e > latestEntryT) {
                latestEntryT = e;
                latestEntryIndex = latestEntryIndexBundle.lane(i);
            }
            float x = earliestExitWide.lane(i);
            if (x < earliestExitT) earliestExitT = x;
        }

        if (earliestExitT < 0f || latestEntryT > earliestExitT) {
            t[0] = 0f;
            normal.set(0f, 0f, 0f);
            return false;
        }
        t[0] = Math.max(0f, latestEntryT);
        int bIdx = latestEntryIndex >>> BundleIndexing.VectorShift;
        int iIdx = latestEntryIndex & BundleIndexing.VectorMask;
        Vector3Wide.ReadSlot(BoundingPlanes[bIdx].Normal, iIdx, normal);
        Matrix3x3.Transform(normal, orientation, normal);
        return true;
    }

    @Override
    public void Dispose(BufferPool bufferPool) {
        if (FaceVertexIndices.Allocated()) {
            bufferPool.returnBuffer(FaceVertexIndices);
            FaceVertexIndices = Buffer.empty(HullVertexIndex.CODEC);
        }
        if (FaceToVertexIndicesStart.Allocated()) {
            bufferPool.returnBuffer(FaceToVertexIndicesStart);
            FaceToVertexIndicesStart = Buffer.empty(UnmanagedCodec.INT);
        }
        Points = new Vector3Wide[0];
        BoundingPlanes = new HullBoundingPlanes[0];
    }

    /**
     * Bundled bounding plane normals and signed offsets from the origin.
     */
    public static final class HullBoundingPlanes {
        public Vector3Wide Normal = new Vector3Wide();
        public FloatVector Offset = BepuSimd.FLOAT_ZERO;
    }

    /**
     * Vertex reference into {@link ConvexHull#Points}.
     */
    public static final class HullVertexIndex {
        public static final int BYTE_SIZE = 4;
        public static final UnmanagedCodec<HullVertexIndex> CODEC = new UnmanagedCodec<>() {
            @Override
            public int byteSize() {
                return BYTE_SIZE;
            }

            @Override
            public HullVertexIndex read(MemorySegment seg, long off) {
                return new HullVertexIndex(
                        Short.toUnsignedInt(seg.get(ValueLayout.JAVA_SHORT_UNALIGNED, off)),
                        Short.toUnsignedInt(seg.get(ValueLayout.JAVA_SHORT_UNALIGNED, off + 2)));
            }

            @Override
            public void write(MemorySegment seg, long off, HullVertexIndex v) {
                seg.set(ValueLayout.JAVA_SHORT_UNALIGNED, off, (short) v.BundleIndex);
                seg.set(ValueLayout.JAVA_SHORT_UNALIGNED, off + 2, (short) v.InnerIndex);
            }
        };

        public int BundleIndex;
        public int InnerIndex;

        public HullVertexIndex() {
        }

        public HullVertexIndex(int bundleIndex, int innerIndex) {
            this.BundleIndex = bundleIndex;
            this.InnerIndex = innerIndex;
        }

        @Override
        public String toString() {
            return "(" + BundleIndex + ", " + InnerIndex + ")";
        }
    }

    /**
     * Triangle enumerator over all convex hull faces for inertia computation.
     */
    public static final class ConvexHullTriangleSource implements MeshInertiaHelper.ITriangleSource {
        private final ConvexHull hull;
        private int faceIndex = 0;
        private int subtriangleIndex = 2;

        public ConvexHullTriangleSource(ConvexHull hull) {
            this.hull = hull;
        }

        @Override
        public boolean GetNextTriangle(Vector3 a, Vector3 b, Vector3 c) {
            if (faceIndex < hull.FaceToVertexIndicesStart.Length()) {
                Buffer<HullVertexIndex> faceIndices = hull.GetVertexIndicesForFace(faceIndex);
                hull.GetPoint(faceIndices.get(0), a);
                // Flip b and c to match MeshInertiaHelper winding convention
                hull.GetPoint(faceIndices.get(subtriangleIndex - 1), c);
                hull.GetPoint(faceIndices.get(subtriangleIndex), b);
                ++subtriangleIndex;
                if (subtriangleIndex == faceIndices.Length()) {
                    subtriangleIndex = 2;
                    ++faceIndex;
                }
                return true;
            }
            return false;
        }
    }

    /**
     * Wide bundle of {@link ConvexHull} references.
     */
    public static final class ConvexHullWide implements IShapeWide<ConvexHull> {
        public final ConvexHull[] Hulls = new ConvexHull[BepuSimd.VECTOR_WIDTH];

        @Override
        public boolean AllowOffsetMemoryAccess() {
            return false;
        }

        @Override
        public int MinimumWideRayCount() {
            return Integer.MAX_VALUE;
        }

        @Override
        public void Broadcast(ConvexHull shape) {
            for (int i = 0; i < Hulls.length; ++i) Hulls[i] = shape;
        }

        @Override
        public void WriteFirst(ConvexHull source) {
            Hulls[0] = source;
        }

        @Override
        public void WriteSlot(int index, ConvexHull source) {
            Hulls[index] = source;
        }

        @Override
        public void GetBounds(QuaternionWide orientations, int countInBundle, FloatVector[] maximumRadius, FloatVector[] maximumAngularExpansion, Vector3Wide min, Vector3Wide max) {
            float[] maxRadSq = new float[BepuSimd.VECTOR_WIDTH];
            QuaternionWide ow = new QuaternionWide();
            Matrix3x3Wide rot = new Matrix3x3Wide();
            Vector3Wide minW = new Vector3Wide(), maxW = new Vector3Wide(), p = new Vector3Wide();
            Vector3 minNarrow = new Vector3(), maxNarrow = new Vector3();

            for (int i = 0; i < countInBundle; ++i) {
                Vector3Wide.Broadcast(new Vector3(Float.MAX_VALUE), minW);
                Vector3Wide.Broadcast(new Vector3(-Float.MAX_VALUE), maxW);
                QuaternionWide.Rebroadcast(orientations, i, ow);
                Matrix3x3Wide.CreateFromQuaternion(ow, rot);
                FloatVector maxSqW = BepuSimd.FLOAT_ZERO;
                ConvexHull hull = Hulls[i];
                for (Vector3Wide localPt : hull.Points) {
                    Matrix3x3Wide.TransformWithoutOverlap(localPt, rot, p);
                    maxSqW = maxSqW.max(Vector3Wide.LengthSquared(localPt));
                    Vector3Wide.Min(minW, p, minW);
                    Vector3Wide.Max(maxW, p, maxW);
                }
                minNarrow.set(minW.X.reduceLanes(jdk.incubator.vector.VectorOperators.MIN), minW.Y.reduceLanes(jdk.incubator.vector.VectorOperators.MIN), minW.Z.reduceLanes(jdk.incubator.vector.VectorOperators.MIN));
                maxNarrow.set(maxW.X.reduceLanes(jdk.incubator.vector.VectorOperators.MAX), maxW.Y.reduceLanes(jdk.incubator.vector.VectorOperators.MAX), maxW.Z.reduceLanes(jdk.incubator.vector.VectorOperators.MAX));
                maxRadSq[i] = maxSqW.reduceLanes(jdk.incubator.vector.VectorOperators.MAX);
                Vector3Wide.WriteSlot(minNarrow, i, min);
                Vector3Wide.WriteSlot(maxNarrow, i, max);
            }
            FloatVector mr = FloatVector.fromArray(BepuSimd.FLOAT_SPECIES, maxRadSq, 0).sqrt();
            maximumRadius[0] = mr;
            maximumAngularExpansion[0] = mr;
        }

        @Override
        public void RayTest(RigidPoseWide poses, RayWide rayWide, IntVector[] intersected, FloatVector[] t, Vector3Wide normal) {
            int[] hitArr = new int[BepuSimd.VECTOR_WIDTH];
            float[] tArr = new float[BepuSimd.VECTOR_WIDTH];
            RigidPose pose = new RigidPose();
            Vector3 orig = new Vector3(), dir = new Vector3(), n = new Vector3();
            float[] tScalar = new float[1];
            for (int i = 0; i < Hulls.length; ++i) {
                if (Hulls[i] == null) continue;
                RigidPoseWide.ReadSlot(poses, i, pose);
                Vector3Wide.ReadSlot(rayWide.Origin, i, orig);
                Vector3Wide.ReadSlot(rayWide.Direction, i, dir);
                boolean hit = Hulls[i].RayTest(pose, orig, dir, tScalar, n);
                hitArr[i] = hit ? -1 : 0;
                tArr[i] = tScalar[0];
                Vector3Wide.WriteSlot(n, i, normal);
            }
            intersected[0] = IntVector.fromArray(BepuSimd.INT_SPECIES, hitArr, 0);
            t[0] = FloatVector.fromArray(BepuSimd.FLOAT_SPECIES, tArr, 0);
        }

        public FloatVector EstimateEpsilonScale(IntVector terminatedLanes) {
            Vector3Wide bundle = new Vector3Wide();
            Vector3 tmp = new Vector3();
            for (int i = 0; i < BepuSimd.VECTOR_WIDTH; ++i) {
                if (terminatedLanes.lane(i) < 0 || Hulls[i] == null) continue;
                Vector3Wide.ReadSlot(Hulls[i].Points[0], 0, tmp);
                Vector3Wide.WriteSlot(tmp, i, bundle);
            }
            return bundle.X.abs().add(bundle.Y.abs()).add(bundle.Z.abs()).mul(1f / 3f);
        }
    }

    /**
     * Support finder for {@link ConvexHull}.
     */
    public static final class ConvexHullSupportFinder implements ISupportFinder<ConvexHull, ConvexHullWide> {
        public static final ConvexHullSupportFinder INSTANCE = new ConvexHullSupportFinder();

        @Override
        public boolean HasMargin() {
            return false;
        }

        @Override
        public FloatVector GetMargin(ConvexHullWide shape) {
            return BepuSimd.FLOAT_ZERO;
        }

        @Override
        public void ComputeLocalSupport(ConvexHullWide shape, Vector3Wide direction, IntVector terminatedLanes, Vector3Wide support) {
            IntVector indexOffsets = Helpers.FillVectorWithLaneIndices();
            Vector3Wide slotDir = new Vector3Wide();
            Vector3 tmp = new Vector3();
            for (int slotIndex = 0; slotIndex < BepuSimd.VECTOR_WIDTH; ++slotIndex) {
                if (terminatedLanes.lane(slotIndex) < 0) continue;
                ConvexHull hull = shape.Hulls[slotIndex];
                if (hull == null) continue;
                Vector3Wide.Rebroadcast(direction, slotIndex, slotDir);
                IntVector bestIndices = indexOffsets;
                FloatVector dot = Vector3Wide.Dot(slotDir, hull.Points[0]);
                for (int j = 1; j < hull.Points.length; ++j) {
                    FloatVector dotCand = Vector3Wide.Dot(slotDir, hull.Points[j]);
                    IntVector useCand = BepuSimd.greaterThan(dotCand, dot);
                    bestIndices = BepuSimd.conditionalSelect(useCand, indexOffsets.add(j << BundleIndexing.VectorShift), bestIndices);
                    dot = BepuSimd.conditionalSelect(useCand, dotCand, dot);
                }
                int bestLane = 0;
                float bestDot = dot.lane(0);
                for (int j = 1; j < BepuSimd.VECTOR_WIDTH; ++j) {
                    float c = dot.lane(j);
                    if (c > bestDot) {
                        bestDot = c;
                        bestLane = j;
                    }
                }
                int supportIdx = bestIndices.lane(bestLane);
                hull.GetPoint(supportIdx, tmp);
                Vector3Wide.WriteSlot(tmp, slotIndex, support);
            }
        }

        @Override
        public void ComputeSupport(ConvexHullWide shape, Matrix3x3Wide orientation, Vector3Wide direction, IntVector terminatedLanes, Vector3Wide support) {
            Vector3Wide localDir = new Vector3Wide(), localSup = new Vector3Wide();
            Matrix3x3Wide.TransformByTransposedWithoutOverlap(direction, orientation, localDir);
            ComputeLocalSupport(shape, localDir, terminatedLanes, localSup);
            Matrix3x3Wide.TransformWithoutOverlap(localSup, orientation, support);
        }
    }
}
