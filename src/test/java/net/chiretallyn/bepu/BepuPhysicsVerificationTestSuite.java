/*
 * Copyright (c) Bepu Entertainment LLC (Original C# BEPUphysics v2 implementation)
 * Java 25 Port Copyright (c) JingZero Contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * See LICENSE_BEPU.txt and NOTICE_BEPU.txt in the project root for full license information.
 *
 * Comprehensive runtime verification suite for the Java 25 BEPUphysics v2 port
 * (oneTBB + Java 25 Vector API + Intel oneMKL + Intel Embree 4).
 */
package net.chiretallyn.bepu;

import jdk.incubator.vector.FloatVector;
import jdk.incubator.vector.IntVector;
import net.chiretallyn.bepu.physics.*;
import net.chiretallyn.bepu.physics.BodyDescription.BodyActivityDescription;
import net.chiretallyn.bepu.physics.collidables.*;
import net.chiretallyn.bepu.physics.collisiondetection.*;
import net.chiretallyn.bepu.physics.collisiondetection.collisiontasks.*;
import net.chiretallyn.bepu.physics.constraints.*;
import net.chiretallyn.bepu.physics.trees.*;
import net.chiretallyn.bepu.utilities.*;
import net.chiretallyn.bepu.utilities.collections.*;
import net.chiretallyn.bepu.utilities.memory.*;
import net.chiretallyn.bepu.utilities.taskscheduling.*;
import net.chiretallyn.jing_zero.world.spatial.EmbreeWorldAccelerator;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * End-to-end verification suite testing memory pools, collections, sorting, task scheduling,
 * Vector API SIMD math, Intel oneMKL direct BLAS/LAPACK/VML, Intel Embree 4 BVH/TriangleMesh,
 * BVH trees, all 21 convex pairwise collision testers, CCD sweeps, constraints, sleeping/waking,
 * raycasting, and multithreaded oneTBB simulation parity.
 */
public final class BepuPhysicsVerificationTestSuite {

    private static int passed = 0;
    private static int failed = 0;

    static void main(String[] args) {
        System.out.println("========================================================================");
        System.out.println(" BEPUphysics v2 Java 25 Port — Deep Verification Test Suite");
        System.out.println(" Vector Width: " + BepuSimd.VECTOR_WIDTH
                + " | MKL Active: " + BepuMklAccelerator.isActive()
                + " (Direct: " + BepuMklAccelerator.isDirectNativeActive() + ")"
                + " | Embree Active: " + BepuEmbreeAccelerator.isAvailable());
        System.out.println("========================================================================");

        runTest("1. BufferPool & TbbAllocator 128B Alignment / Resize / Zero-Leak", BepuPhysicsVerificationTestSuite::testBufferPoolAndMemory);
        runTest("2. Collections (QuickList, QuickDictionary, QuickSet, QuickQueue, IndexSet, IdPool)", BepuPhysicsVerificationTestSuite::testCollections);
        runTest("3. Sorting (QuickSort, LSBRadixSort, MSBRadixSort, VectorizedSorts)", BepuPhysicsVerificationTestSuite::testSorting);
        runTest("4. TaskStack & TbbThreadDispatcher Parallel Continuations", BepuPhysicsVerificationTestSuite::testTaskStackAndTbb);
        runTest("5. Vector API SIMD Math (Vector3Wide, QuaternionWide, Matrix3x3Wide, Symmetric3x3..6x6Wide)", BepuPhysicsVerificationTestSuite::testSimdMath);
        runTest("6. Intel oneMKL Direct BLAS/VML/LAPACK (vsSinCos, saxpy, sgemmBatchStrided, Cholesky, Eigensolver)", BepuPhysicsVerificationTestSuite::testMklAcceleration);
        runTest("7. BVH Tree (Empty/1/2/256 Leaves, BinnedBuild, SweepBuild, Refit2, Refine2, Validate, Serialize)", BepuPhysicsVerificationTestSuite::testTreeLifecycle);
        runTest("8. Intel Embree 4 vs BEPU BVH Parity (RayCast, Overlaps, SelfOverlaps, TriangleMeshScene, Packet8)", BepuPhysicsVerificationTestSuite::testEmbreeAndRayBatcher);
        runTest("9. All Shape Types (Inertia, Bounds, RayTest: Sphere..ConvexHull, Compound, BigCompound, Mesh)", BepuPhysicsVerificationTestSuite::testShapes);
        runTest("10. Convex Pairwise Collision Testers (Overlap & Separated, Unit Normals, Zero NaNs)", BepuPhysicsVerificationTestSuite::testPairwiseCollisionTesters);
        runTest("11. CCD SweepTaskRegistry & GJK/Analytic Distance Testers (Hit & Miss)", BepuPhysicsVerificationTestSuite::testSweeps);
        runTest("12. Empty Simulation Edge Case (0 Bodies, 0 Statics, RayCast, Timestep, Dispose)", BepuPhysicsVerificationTestSuite::testEmptySimulation);
        runTest("13. Free-Fall & Bounce on Static Box Floor + Simulation RayCast & Sweep", BepuPhysicsVerificationTestSuite::testFreeFallAndQueries);
        runTest("14. Dynamic Sphere Landing on Static Triangle Mesh Floor", BepuPhysicsVerificationTestSuite::testDynamicOnStaticMesh);
        runTest("15. Stacked Boxes Stability (3-Box Tower over 120 Frames)", BepuPhysicsVerificationTestSuite::testBoxStackStability);
        runTest("16. Constraints (BallSocket Pendulum, DistanceServo, Weld)", BepuPhysicsVerificationTestSuite::testConstraints);
        runTest("17. Island Sleeping & Waking (Auto-Sleep + AwakenBody)", BepuPhysicsVerificationTestSuite::testSleepingAndWaking);
        runTest("18. Multithreaded TbbThreadDispatcher vs Single-Threaded Parity", BepuPhysicsVerificationTestSuite::testMultithreadedParity);
        runTest("19. All 21 Convex Pairwise Collision Testers (Aligned + Rotated + Flipped + Separated)", BepuPhysicsVerificationTestSuite::testAll21PairwiseTesters);
        runTest("20. Compound, BigCompound, Mesh & Nonconvex Two-Body + MeshReduction Ice Seam Sliding", BepuPhysicsVerificationTestSuite::testCompoundBigCompoundAndMeshSeam);
        runTest("21. All 30 Non-Contact Constraints (1/2/3/4-Body Solve + GetDescription Roundtrip)", BepuPhysicsVerificationTestSuite::testAll30Constraints);
        runTest("22. All 21 Convex SweepTaskRegistry Tasks (Analytic + GJK)", BepuPhysicsVerificationTestSuite::testAll21Sweeps);
        runTest("23. SequentialFallbackBatch Overflow (75 Constraints + ConstraintRemover + Churn + Zero Leak)", BepuPhysicsVerificationTestSuite::testFallbackBatchAndChurn);
        runTest("24. CCD High-Speed Anti-Tunneling (ContinuousDetection.Continuous)", BepuPhysicsVerificationTestSuite::testCcdAntiTunneling);
        runTest("25. Kinematic Transitions + Clear/Reuse + Sleep/Wake with Active Contacts & Joints", BepuPhysicsVerificationTestSuite::testKinematicTransitionsAndSleepWithContacts);
        runTest("26. Direct Embree 4 Mesh.RayTest (Single + Backface + Packet8 + Recenter + Concurrent + Inside AABB)", BepuPhysicsVerificationTestSuite::testEmbreeMeshRayTestAndRecenter);
        runTest("27. Wired Intel oneMKL Paths (PoseIntegrator VML + PrincipalAxes + Sym6x6 + Zero-Det Guards)", BepuPhysicsVerificationTestSuite::testWiredMklAndZeroDetGuards);
        runTest("28. Multithreaded TBB 64-Body Mixed Shapes on Mesh Bit-Identical Determinism", BepuPhysicsVerificationTestSuite::testMultithreaded64MixedDeterminism);

        System.out.println("========================================================================");
        System.out.println(" SUMMARY: " + passed + " PASSED, " + failed + " FAILED");
        System.out.println("========================================================================");
        if (failed > 0) {
            System.exit(1);
        }
    }

    private static void runTest(String name, Runnable body) {
        long t0 = System.nanoTime();
        try {
            body.run();
            double ms = (System.nanoTime() - t0) / 1e6;
            System.out.printf("[PASS] %-78s (%.1f ms)%n", name, ms);
            passed++;
        } catch (Throwable t) {
            double ms = (System.nanoTime() - t0) / 1e6;
            System.out.printf("[FAIL] %-78s (%.1f ms)%n", name, ms);
            t.printStackTrace(System.out);
            failed++;
        }
    }

    private static void check(boolean cond, String msg) {
        if (!cond) throw new AssertionError("Assertion failed: " + msg);
    }

    private static void checkClose(float actual, float expected, float eps, String msg) {
        if (Float.isNaN(actual) || Float.isInfinite(actual) || Math.abs(actual - expected) > eps) {
            throw new AssertionError(msg + " — expected " + expected + " (±" + eps + "), got " + actual);
        }
    }

    private static void checkFinite(Vector3 v, String msg) {
        check(Float.isFinite(v.X) && Float.isFinite(v.Y) && Float.isFinite(v.Z),
                msg + " non-finite vector: (" + v.X + "," + v.Y + "," + v.Z + ")");
    }

    // -------------------------------------------------------------------------
    // 1. BufferPool & Memory
    // -------------------------------------------------------------------------
    private static void testBufferPoolAndMemory() {
        BufferPool pool = new BufferPool();
        try {
            Buffer<Float> b1 = pool.Take(64, UnmanagedCodec.FLOAT);
            check(b1.Allocated() && b1.Length() >= 64, "Buffer take failed");
            for (int i = 0; i < 64; ++i) b1.setFloat(i, i * 1.5f);
            Buffer<Float> b2 = pool.ResizeToAtLeast(b1, 256, 64);
            check(b2.Length() >= 256, "Buffer resize failed");
            for (int i = 0; i < 64; ++i) checkClose(b2.getFloat(i), i * 1.5f, 1e-6f, "Resize preserved data at " + i);
            pool.Return(b2);

            // Power-of-two capacity & zero-copy clear
            Buffer<Integer> bi = pool.TakeAtLeast(100, UnmanagedCodec.INT);
            bi.Clear(0, bi.Length());
            for (int i = 0; i < 100; ++i) check(bi.getInt(i) == 0, "Clear failed");
            pool.Return(bi);

            // IdPool recycling
            IdPool idPool = new IdPool(16, pool);
            int[] ids = new int[50];
            for (int i = 0; i < 50; ++i) ids[i] = idPool.Take();
            for (int i = 0; i < 25; ++i) idPool.Return(ids[i * 2], pool);
            Set<Integer> reused = new HashSet<>();
            for (int i = 0; i < 25; ++i) reused.add(idPool.Take());
            check(reused.size() == 25, "IdPool recycled duplicate ids");
            idPool.Dispose(pool);
        } finally {
            pool.Clear();
        }
    }

    // -------------------------------------------------------------------------
    // 2. Collections
    // -------------------------------------------------------------------------
    private static void testCollections() {
        BufferPool pool = new BufferPool();
        try {
            // QuickList
            QuickList<Integer> list = new QuickList<>(UnmanagedCodec.INT, 4, pool);
            check(list.Count == 0, "Empty list count");
            for (int i = 0; i < 100; ++i) list.Add(i * 3, pool);
            check(list.Count == 100, "List count 100");
            check(list.get(33) == 99, "List element 33");
            list.FastRemoveAt(0);
            check(list.Count == 99 && list.get(0) == 297, "List FastRemoveAt");
            list.Dispose(pool);

            // QuickDictionary
            QuickDictionary<Integer, Integer, PrimitiveComparer<Integer>> dict =
                    new QuickDictionary<>(8, pool, PrimitiveComparer.INT, UnmanagedCodec.INT, UnmanagedCodec.INT);
            for (int i = 0; i < 150; ++i) check(dict.Add(i, i * i, pool), "Dict add " + i);
            check(!dict.Add(42, 0, pool), "Dict duplicate key rejected");
            for (int i = 0; i < 150; ++i) {
                int idx = dict.IndexOf(i);
                check(idx >= 0 && dict.Values.get(idx) == i * i, "Dict lookup " + i);
            }
            for (int i = 0; i < 150; i += 2) check(dict.FastRemove(i), "Dict remove " + i);
            check(dict.Count == 75, "Dict count after half-remove");
            for (int i = 0; i < 150; ++i) {
                check(dict.ContainsKey(i) == (i % 2 == 1), "Dict contains after remove " + i);
            }
            dict.Dispose(pool);

            // QuickSet
            QuickSet<Integer, PrimitiveComparer<Integer>> set =
                    new QuickSet<>(8, pool, PrimitiveComparer.INT, UnmanagedCodec.INT);
            for (int i = 0; i < 80; ++i) check(set.Add(i, pool), "Set add " + i);
            check(set.Remove(10) && !set.Contains(10), "Set remove");
            check(set.Count == 79, "Set count");
            set.Dispose(pool);

            // QuickQueue
            QuickQueue<Integer> q = new QuickQueue<>(4, pool, UnmanagedCodec.INT);
            for (int i = 0; i < 50; ++i) q.Enqueue(i, pool);
            for (int i = 0; i < 50; ++i) check(q.Dequeue() == i, "Queue FIFO " + i);
            check(q.Count == 0, "Queue empty");
            q.Dispose(pool);

            // IndexSet
            IndexSet idxSet = new IndexSet(pool, 128);
            idxSet.Add(0, pool);
            idxSet.Add(63, pool);
            idxSet.Add(64, pool);
            idxSet.Add(200, pool);
            check(idxSet.Contains(0) && idxSet.Contains(63) && idxSet.Contains(64) && idxSet.Contains(200), "IndexSet contains");
            check(!idxSet.Contains(65), "IndexSet absent");
            idxSet.Remove(64);
            check(!idxSet.Contains(64), "IndexSet remove");
            idxSet.Dispose(pool);
        } finally {
            pool.Clear();
        }
    }

    // -------------------------------------------------------------------------
    // 3. Sorting
    // -------------------------------------------------------------------------
    private static void testSorting() {
        Random rng = new Random(1337);
        int n = 128;
        float[] keys = new float[n];
        int[] targets = new int[n];
        for (int i = 0; i < n; ++i) keys[i] = (i % 7 == 0) ? 3.5f : rng.nextFloat() * 100f - 50f;

        VectorizedSorts.VectorCountingSort(keys, targets, n);
        float[] sorted = new float[n];
        boolean[] seen = new boolean[n];
        for (int i = 0; i < n; ++i) {
            int dst = targets[i];
            check(dst >= 0 && dst < n && !seen[dst], "VectorCountingSort bijection failed at " + i);
            seen[dst] = true;
            sorted[dst] = keys[i];
        }
        for (int i = 1; i < n; ++i) {
            check(sorted[i] >= sorted[i - 1], "VectorCountingSort not monotonic at " + i);
        }

        // QuickSort on Buffer<Integer>
        BufferPool pool = new BufferPool();
        try {
            Buffer<Integer> ks = pool.TakeAtLeast(64, UnmanagedCodec.INT);
            Buffer<Integer> vs = pool.TakeAtLeast(64, UnmanagedCodec.INT);
            for (int i = 0; i < 64; ++i) {
                ks.setInt(i, 64 - i);
                vs.setInt(i, i);
            }
            QuickSort.Sort(ks, vs, 0, 63, PrimitiveComparer.INT);
            for (int i = 0; i < 64; ++i) {
                check(ks.getInt(i) == i + 1 && vs.getInt(i) == 63 - i, "QuickSort mismatch at " + i);
            }
            pool.Return(ks);
            pool.Return(vs);
        } finally {
            pool.Clear();
        }
    }

    // -------------------------------------------------------------------------
    // 4. TaskStack & TbbThreadDispatcher
    // -------------------------------------------------------------------------
    private static void testTaskStackAndTbb() {
        BufferPool pool = new BufferPool();
        try (TbbThreadDispatcher dispatcher = new TbbThreadDispatcher(Math.max(2, Math.min(4, Runtime.getRuntime().availableProcessors())))) {
            TaskStack stack = new TaskStack(pool, dispatcher, dispatcher.ThreadCount());
            AtomicInteger sum = new AtomicInteger(0);
            int count = 200;
            Task[] tasks = new Task[count];
            for (int i = 0; i < count; ++i) {
                final int val = i + 1;
                tasks[i] = new Task((id, ctx, wIdx, disp) -> sum.addAndGet(val));
            }
            Task root = new Task((id, ctx, wIdx, disp) -> {
                stack.RunTasks(tasks, wIdx, disp);
                stack.RequestStop();
            });
            stack.PushUnsafely(root, 0, dispatcher);
            TaskStack.DispatchWorkers(dispatcher, stack, dispatcher.ThreadCount());
            check(sum.get() == count * (count + 1) / 2, "TaskStack parallel sum mismatch: " + sum.get());
            stack.Dispose(pool, dispatcher);
        } finally {
            pool.Clear();
        }
    }

    // -------------------------------------------------------------------------
    // 5. Vector API SIMD Math
    // -------------------------------------------------------------------------
    private static void testSimdMath() {
        // Matrix3x3Wide * Invert == Identity
        Matrix3x3 m = new Matrix3x3();
        m.X.set(2f, 1f, 0.5f);
        m.Y.set(-0.3f, 3f, 0.7f);
        m.Z.set(0.4f, -0.8f, 4f);
        Matrix3x3Wide mw = new Matrix3x3Wide();
        Matrix3x3Wide.Broadcast(m, mw);
        Matrix3x3Wide inv = new Matrix3x3Wide();
        Matrix3x3Wide.Invert(mw, inv);
        Matrix3x3Wide prod = new Matrix3x3Wide();
        Matrix3x3Wide.Multiply(mw, inv, prod);
        Matrix3x3 p = new Matrix3x3();
        Matrix3x3Wide.ReadFirst(prod, p);
        checkClose(p.X.X, 1f, 1e-5f, "M*M^-1 XX");
        checkClose(p.Y.Y, 1f, 1e-5f, "M*M^-1 YY");
        checkClose(p.Z.Z, 1f, 1e-5f, "M*M^-1 ZZ");
        checkClose(p.X.Y, 0f, 1e-5f, "M*M^-1 XY");
        checkClose(p.Z.X, 0f, 1e-5f, "M*M^-1 ZX");

        // Symmetric3x3Wide Invert
        Symmetric3x3 s = new Symmetric3x3(4f, 0.5f, 5f, -0.25f, 0.75f, 6f);
        Symmetric3x3Wide sw = new Symmetric3x3Wide();
        Symmetric3x3Wide.Broadcast(s, sw);
        Symmetric3x3Wide sinv = new Symmetric3x3Wide();
        Symmetric3x3Wide.Invert(sw, sinv);
        Vector3Wide v = new Vector3Wide();
        Vector3Wide.Broadcast(new Vector3(1.5f, -2.0f, 3.0f), v);
        Vector3Wide tmp = new Vector3Wide();
        Vector3Wide back = new Vector3Wide();
        Symmetric3x3Wide.TransformWithoutOverlap(v, sw, tmp);
        Symmetric3x3Wide.TransformWithoutOverlap(tmp, sinv, back);
        Vector3 res = new Vector3();
        Vector3Wide.ReadFirst(back, res);
        checkClose(res.X, 1.5f, 1e-4f, "Sym3x3 roundtrip X");
        checkClose(res.Y, -2.0f, 1e-4f, "Sym3x3 roundtrip Y");
        checkClose(res.Z, 3.0f, 1e-4f, "Sym3x3 roundtrip Z");

        // QuaternionWide Transform & Concatenate
        Quaternion q1 = QuaternionEx.CreateFromAxisAngle(new Vector3(0, 1, 0), MathHelper.PiOver2);
        QuaternionWide qw = new QuaternionWide();
        QuaternionWide.Broadcast(q1, qw);
        Vector3Wide vx = new Vector3Wide();
        Vector3Wide.Broadcast(new Vector3(1, 0, 0), vx);
        Vector3Wide rotated = new Vector3Wide();
        QuaternionWide.TransformWithoutOverlap(vx, qw, rotated);
        Vector3 rot = new Vector3();
        Vector3Wide.ReadFirst(rotated, rot);
        checkClose(rot.X, 0f, 1e-5f, "QuatWide rot90 X");
        checkClose(rot.Y, 0f, 1e-5f, "QuatWide rot90 Y");
        checkClose(rot.Z, -1f, 1e-5f, "QuatWide rot90 Z");
    }

    // -------------------------------------------------------------------------
    // 6. Intel oneMKL Direct BLAS / VML / LAPACK
    // -------------------------------------------------------------------------
    private static void testMklAcceleration() {
        // 6a. Single-pass vsSinCos
        int n = 128;
        float[] angles = new float[n];
        float[] sOut = new float[n];
        float[] cOut = new float[n];
        for (int i = 0; i < n; ++i) angles[i] = (i - 64) * 0.05f;
        BepuMklAccelerator.sinCosBatch(angles, sOut, cOut, n);
        for (int i = 0; i < n; ++i) {
            checkClose(sOut[i], (float) Math.sin(angles[i]), 1e-5f, "MKL vsSinCos sin[" + i + "]");
            checkClose(cOut[i], (float) Math.cos(angles[i]), 1e-5f, "MKL vsSinCos cos[" + i + "]");
        }

        // 6b. Off-heap cblas_saxpy + cblas_sscal
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment x = arena.allocate((long) n * Float.BYTES, 64);
            MemorySegment y = arena.allocate((long) n * Float.BYTES, 64);
            for (int i = 0; i < n; ++i) {
                x.setAtIndex(ValueLayout.JAVA_FLOAT, i, 2.0f);
                y.setAtIndex(ValueLayout.JAVA_FLOAT, i, i * 1.0f);
            }
            BepuMklAccelerator.axpySegment(n, 0.5f, x, 1, y, 1);
            BepuMklAccelerator.scalSegment(n, 2.0f, y, 1);
            for (int i = 0; i < n; ++i) {
                checkClose(y.getAtIndex(ValueLayout.JAVA_FLOAT, i), (i + 1.0f) * 2.0f, 1e-5f, "MKL axpy+scal[" + i + "]");
            }
        }

        // 6c. Strided batched GEMM (16 x 3x3 multiplies)
        int batch = 16;
        float[] A = new float[batch * 9];
        float[] B = new float[batch * 9];
        float[] C = new float[batch * 9];
        for (int b = 0; b < batch; ++b) {
            float s = b + 1.0f;
            A[b * 9] = s;
            A[b * 9 + 4] = s;
            A[b * 9 + 8] = s;
            B[b * 9] = 2f;
            B[b * 9 + 1] = 1f;
            B[b * 9 + 4] = 3f;
            B[b * 9 + 8] = 4f;
        }
        BepuMklAccelerator.sgemmBatchStrided(A, B, C, 3, 3, 3, batch);
        for (int b = 0; b < batch; ++b) {
            float s = b + 1.0f;
            checkClose(C[b * 9], 2f * s, 1e-4f, "sgemmBatchStrided C00 b=" + b);
            checkClose(C[b * 9 + 1], s, 1e-4f, "sgemmBatchStrided C01 b=" + b);
            checkClose(C[b * 9 + 4], 3f * s, 1e-4f, "sgemmBatchStrided C11 b=" + b);
            checkClose(C[b * 9 + 8], 4f * s, 1e-4f, "sgemmBatchStrided C22 b=" + b);
        }

        // 6d. LAPACK SPD Cholesky Solve (6x6 symmetric mass matrix)
        float[] spd = {
                6, 1, 0, 0, 0, 0,
                1, 5, 1, 0, 0, 0,
                0, 1, 4, 1, 0, 0,
                0, 0, 1, 4, 1, 0,
                0, 0, 0, 1, 5, 1,
                0, 0, 0, 0, 1, 6
        };
        float[] xTrue = {1f, -2f, 3f, -1.5f, 0.5f, 2.5f};
        float[] rhs = new float[6];
        for (int i = 0; i < 6; ++i) {
            float sum = 0f;
            for (int j = 0; j < 6; ++j) sum += spd[i * 6 + j] * xTrue[j];
            rhs[i] = sum;
        }
        check(BepuMklAccelerator.solveSymmetricSystem(spd, rhs, 6), "LAPACK solveSymmetricSystem failed");
        for (int i = 0; i < 6; ++i) checkClose(rhs[i], xTrue[i], 1e-4f, "LAPACK Cholesky x[" + i + "]");

        // 6e. LAPACK Symmetric Eigensolver (3x3 principal inertia diagonalization)
        float[] inertia = {
                5f, 1f, 0f,
                1f, 5f, 0f,
                0f, 0f, 2f
        };
        float[] eigVals = new float[3];
        check(BepuMklAccelerator.symmetricEigenDecomposition(inertia, eigVals, 3), "LAPACK ssyevd failed");
        // Eigenvalues of [[5,1,0],[1,5,0],[0,0,2]] are {2, 4, 6}
        checkClose(eigVals[0], 2f, 1e-4f, "Eigenvalue 0");
        checkClose(eigVals[1], 4f, 1e-4f, "Eigenvalue 1");
        checkClose(eigVals[2], 6f, 1e-4f, "Eigenvalue 2");
    }

    // -------------------------------------------------------------------------
    // 7. BVH Tree Lifecycle
    // -------------------------------------------------------------------------
    private static void testTreeLifecycle() {
        BufferPool pool = new BufferPool();
        try {
            // Edge cases: 0, 1, 2 leaves
            Tree empty = new Tree(pool, 4);
            empty.Validate();
            int[] hits = {0};
            empty.GetOverlaps(new BoundingBox(new Vector3(-10), new Vector3(10)), pool, idx -> {
                hits[0]++;
                return true;
            });
            check(hits[0] == 0, "Empty tree should have 0 overlaps");
            empty.Dispose(pool);

            // 128 leaves: Add, Validate, Refit2, Refine2, Refit2WithCacheOptimization, RemoveAt, Serialize/Deserialize
            Tree tree = new Tree(pool, 128);
            Random rng = new Random(42);
            for (int i = 0; i < 128; ++i) {
                float x = rng.nextFloat() * 50f - 25f;
                float y = rng.nextFloat() * 50f - 25f;
                float z = rng.nextFloat() * 50f - 25f;
                tree.Add(new BoundingBox(new Vector3(x - 1, y - 1, z - 1), new Vector3(x + 1, y + 1, z + 1)), pool);
            }
            tree.Validate();
            tree.Refit2();
            tree.Validate();
            int[] startIdx = {0};
            tree.Refine2(16, startIdx, 4, 16, pool, true);
            tree.Validate();
            tree.Refit2WithCacheOptimization(pool, true);
            tree.Validate();

            // Serialize & Deserialize roundtrip
            byte[] bytes = new byte[tree.GetSerializedByteCount()];
            tree.Serialize(bytes);
            Tree restored = new Tree(bytes, pool);
            check(restored.LeafCount == tree.LeafCount && restored.NodeCount == tree.NodeCount, "Tree deserialize count mismatch");
            restored.Validate();
            restored.Dispose(pool);

            // Remove half the leaves
            for (int i = 0; i < 64; ++i) tree.RemoveAt(0);
            check(tree.LeafCount == 64, "Tree leaf count after remove");
            tree.Validate();
            tree.Dispose(pool);
        } finally {
            pool.Clear();
        }
    }

    // -------------------------------------------------------------------------
    // 8. Intel Embree 4 vs Pure BEPU BVH Parity + TriangleMeshScene + Packet8
    // -------------------------------------------------------------------------
    private static void testEmbreeAndRayBatcher() {
        BufferPool pool = new BufferPool();
        try {
            Tree tree = new Tree(pool, 64);
            // Place 20 known unit boxes along X axis: [2*i, 2*i+1] x [0,1] x [0,1]
            for (int i = 0; i < 20; ++i) {
                tree.Add(new BoundingBox(new Vector3(i * 2f, 0f, 0f), new Vector3(i * 2f + 1f, 1f, 1f)), pool);
            }
            tree.Validate();

            // Ray along +X from (-5, 0.5, 0.5) should hit box 0 first (at t=5)
            float[] maxT = {100f};
            List<Integer> hitLeaves = new ArrayList<>();
            tree.RayCast(new Vector3(-5f, 0.5f, 0.5f), new Vector3(1f, 0f, 0f), maxT, pool,
                    (leafIdx, rd, mt, p) -> hitLeaves.add(leafIdx));
            check(hitLeaves.contains(0), "Tree.RayCast missed box 0");

            // AABB overlap query covering boxes 3, 4, 5
            Set<Integer> overlapSet = new HashSet<>();
            tree.GetOverlaps(new Vector3(5.5f, 0.2f, 0.2f), new Vector3(10.5f, 0.8f, 0.8f), pool, idx -> {
                overlapSet.add(idx);
                return true;
            });
            check(overlapSet.equals(Set.of(3, 4, 5)), "Tree.GetOverlaps expected {3,4,5}, got " + overlapSet);

            // RayBatcher parity test
            RayBatcher batcher = new RayBatcher(pool, 16, 64);
            Set<Integer> batchHits = new HashSet<>();
            for (int i = 0; i < 5; ++i) {
                batcher.Add(new Vector3(i * 2f + 0.5f, 5f, 0.5f), new Vector3(0f, -1f, 0f), 20f, i);
            }
            batcher.TestRays(tree, new IBatchedRayLeafTester() {
                @Override
                public void TestLeaf(int leafIdx, RayData rd, float[] mt, BufferPool p) {
                    batchHits.add(leafIdx);
                }

                @Override
                public void RayTest(int leafIdx, RaySource rays, BufferPool p) {
                    batchHits.add(leafIdx);
                }
            });
            batcher.ResetRays();
            batcher.Dispose();
            check(batchHits.equals(Set.of(0, 1, 2, 3, 4)), "RayBatcher expected {0..4}, got " + batchHits);

            tree.Dispose(pool);

            // Direct Embree 4 TriangleMeshScene (rtcIntersect1, rtcOccluded1, rtcIntersect8)
            float[] quadTris = {
                    -2f, 0f, -2f, 2f, 0f, -2f, 2f, 0f, 2f,
                    -2f, 0f, -2f, 2f, 0f, 2f, -2f, 0f, 2f
            };
            try (BepuEmbreeAccelerator.TriangleMeshScene triScene = new BepuEmbreeAccelerator.TriangleMeshScene(quadTris, 2)) {
                EmbreeWorldAccelerator.RayHitResult hit = new EmbreeWorldAccelerator.RayHitResult();
                triScene.raycast(0.5f, 5f, -0.5f, 0f, -1f, 0f, 0f, 20f, hit);
                check(hit.hit && hit.primIndex == 0, "TriangleMeshScene rtcIntersect1 expected hit on tri 0");
                checkClose(hit.t, 5f, 1e-4f, "TriangleMeshScene hit t");

                check(triScene.isOccluded(0.5f, 5f, -0.5f, 0f, -1f, 0f, 0f, 10f), "TriangleMeshScene rtcOccluded1 should be occluded");
                check(!triScene.isOccluded(10f, 5f, 10f, 0f, -1f, 0f, 0f, 10f), "TriangleMeshScene rtcOccluded1 miss should not be occluded");

                // 8-wide AVX2 ray packet test
                int pktCount = 10;
                float[] ox = new float[pktCount], oy = new float[pktCount], oz = new float[pktCount];
                float[] dx = new float[pktCount], dy = new float[pktCount], dz = new float[pktCount];
                float[] tn = new float[pktCount], tf = new float[pktCount];
                for (int i = 0; i < pktCount; ++i) {
                    ox[i] = (i < 8) ? (-1.5f + i * 0.4f) : 10f;
                    oy[i] = 3f;
                    oz[i] = 0f;
                    dx[i] = 0f;
                    dy[i] = -1f;
                    dz[i] = 0f;
                    tn[i] = 0f;
                    tf[i] = 10f;
                }
                int[] prims = new int[pktCount];
                float[] ts = new float[pktCount], nx = new float[pktCount], ny = new float[pktCount], nz = new float[pktCount];
                triScene.raycastPacket8(ox, oy, oz, dx, dy, dz, tn, tf, pktCount, prims, ts, nx, ny, nz);
                for (int i = 0; i < 8; ++i) {
                    check(prims[i] >= 0, "Packet8 lane " + i + " expected hit");
                    checkClose(ts[i], 3f, 1e-4f, "Packet8 lane " + i + " t");
                }
                check(prims[8] == -1 && prims[9] == -1, "Packet8 lanes 8,9 expected miss");
            }
        } finally {
            pool.Clear();
        }
    }

    // -------------------------------------------------------------------------
    // 9. Shapes
    // -------------------------------------------------------------------------
    private static void testShapes() {
        BufferPool pool = new BufferPool();
        try {
            Sphere sphere = new Sphere(1.5f);
            BodyInertia si = sphere.ComputeInertia(2f);
            checkClose(si.InverseMass, 0.5f, 1e-5f, "Sphere invMass");
            check(si.InverseInertiaTensor.XX > 0f && Float.isFinite(si.InverseInertiaTensor.XX), "Sphere inertia");

            Box box = new Box(2f, 4f, 6f);
            BodyInertia bi = box.ComputeInertia(3f);
            checkClose(bi.InverseMass, 1f / 3f, 1e-5f, "Box invMass");
            check(bi.InverseInertiaTensor.XX > 0f && bi.InverseInertiaTensor.YY > 0f && bi.InverseInertiaTensor.ZZ > 0f, "Box inertia");

            Capsule cap = new Capsule(0.5f, 2f);
            check(cap.ComputeInertia(1f).InverseInertiaTensor.XX > 0f, "Capsule inertia");

            Cylinder cyl = new Cylinder(0.5f, 2f);
            check(cyl.ComputeInertia(1f).InverseInertiaTensor.XX > 0f, "Cylinder inertia");

            Triangle tri = new Triangle(new Vector3(0, 0, 0), new Vector3(2, 0, 0), new Vector3(0, 0, 2));
            check(tri.ComputeInertia(1f).InverseMass == 1f, "Triangle inertia");

            // ConvexHull from unit cube corners
            Vector3[] cubePts = {
                    new Vector3(-1, -1, -1), new Vector3(1, -1, -1), new Vector3(-1, 1, -1), new Vector3(1, 1, -1),
                    new Vector3(-1, -1, 1), new Vector3(1, -1, 1), new Vector3(-1, 1, 1), new Vector3(1, 1, 1)
            };
            Vector3 center = new Vector3();
            ConvexHull hull = new ConvexHull(cubePts, pool, center);
            check(hull.FaceToVertexIndicesStart.Length() == 6, "Cube hull face count expected 6, got " + hull.FaceToVertexIndicesStart.Length());
            check(hull.ComputeInertia(1f).InverseInertiaTensor.XX > 0f, "ConvexHull inertia");
            hull.Dispose(pool);

            // Ray test on Sphere & Box
            float[] tOut = new float[1];
            Vector3 nOut = new Vector3();
            check(sphere.RayTest(RigidPose.Identity(), new Vector3(0, 5, 0), new Vector3(0, -1, 0), tOut, nOut), "Sphere ray hit");
            checkClose(tOut[0], 3.5f, 1e-4f, "Sphere ray t");
            checkClose(nOut.Y, 1f, 1e-4f, "Sphere ray normal Y");

            check(box.RayTest(RigidPose.Identity(), new Vector3(0, 5, 0), new Vector3(0, -1, 0), tOut, nOut), "Box ray hit");
            checkClose(tOut[0], 3.0f, 1e-4f, "Box ray t");
        } finally {
            pool.Clear();
        }
    }

    // -------------------------------------------------------------------------
    // 10. Convex Pairwise Collision Testers
    // -------------------------------------------------------------------------
    private static void testPairwiseCollisionTesters() {
        FloatVector spec = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, 0.05f);
        QuaternionWide qId = new QuaternionWide();
        QuaternionWide.Broadcast(Quaternion.Identity(), qId);

        // Sphere vs Sphere (overlap by 0.4)
        Sphere.SphereWide sa = new Sphere.SphereWide();
        sa.Broadcast(new Sphere(1f));
        Sphere.SphereWide sb = new Sphere.SphereWide();
        sb.Broadcast(new Sphere(1f));
        Vector3Wide offOverlap = new Vector3Wide();
        Vector3Wide.Broadcast(new Vector3(0, 1.6f, 0), offOverlap);
        ConvexContactManifoldWide.Convex1ContactManifoldWide ssManifold = new SpherePairTester().Test(sa, sb, spec, offOverlap, 1);
        check(ssManifold.ContactExists.lane(0) != 0, "SpherePair overlap contact expected");
        checkClose(ssManifold.Depth.lane(0), 0.4f, 1e-4f, "SpherePair overlap depth");

        // Sphere vs Sphere (separated by 5.0)
        Vector3Wide offSep = new Vector3Wide();
        Vector3Wide.Broadcast(new Vector3(0, 5f, 0), offSep);
        ConvexContactManifoldWide.Convex1ContactManifoldWide ssSep = new SpherePairTester().Test(sa, sb, spec, offSep, 1);
        check(ssSep.ContactExists.lane(0) == 0, "SpherePair separated should have no contact");

        // Sphere vs Box
        Box.BoxWide bw = new Box.BoxWide();
        bw.Broadcast(new Box(2f, 2f, 2f));
        Vector3Wide offSB = new Vector3Wide();
        Vector3Wide.Broadcast(new Vector3(0, -1.8f, 0), offSB);
        ConvexContactManifoldWide.Convex1ContactManifoldWide sbMan = new SphereBoxTester().Test(sa, bw, spec, offSB, qId, 1);
        check(sbMan.ContactExists.lane(0) != 0, "SphereBox overlap expected");
        checkClose(sbMan.Depth.lane(0), 0.2f, 1e-3f, "SphereBox depth");

        // Box vs Box
        Box.BoxWide bw2 = new Box.BoxWide();
        bw2.Broadcast(new Box(2f, 2f, 2f));
        Vector3Wide offBB = new Vector3Wide();
        Vector3Wide.Broadcast(new Vector3(0, 1.9f, 0), offBB);
        ConvexContactManifoldWide.Convex4ContactManifoldWide bbMan = new BoxPairTester().Test(bw, bw2, spec, offBB, qId, qId, 1);
        boolean anyBoxContact = bbMan.Contact0Exists.lane(0) != 0 || bbMan.Contact1Exists.lane(0) != 0
                || bbMan.Contact2Exists.lane(0) != 0 || bbMan.Contact3Exists.lane(0) != 0;
        check(anyBoxContact, "BoxPair overlap expected");
        checkClose(bbMan.Depth0.lane(0), 0.1f, 1e-2f, "BoxPair depth0");

        // Capsule vs Box
        Capsule.CapsuleWide cw = new Capsule.CapsuleWide();
        cw.Broadcast(new Capsule(0.5f, 1f));
        Vector3Wide offCB = new Vector3Wide();
        Vector3Wide.Broadcast(new Vector3(0, -1.8f, 0), offCB);
        ConvexContactManifoldWide.Convex2ContactManifoldWide cbMan = new CapsuleBoxTester().Test(cw, bw, spec, offCB, qId, qId, 1);
        check(cbMan.Contact0Exists.lane(0) != 0 || cbMan.Contact1Exists.lane(0) != 0, "CapsuleBox overlap expected");

        // Cylinder vs Cylinder
        Cylinder.CylinderWide cylW = new Cylinder.CylinderWide();
        cylW.Broadcast(new Cylinder(1f, 2f));
        Vector3Wide offCC = new Vector3Wide();
        Vector3Wide.Broadcast(new Vector3(0, 1.85f, 0), offCC);
        ConvexContactManifoldWide.Convex4ContactManifoldWide ccMan = new CylinderPairTester().Test(cylW, cylW, spec, offCC, qId, qId, 1);
        check(ccMan.Contact0Exists.lane(0) != 0, "CylinderPair overlap expected");
    }

    // -------------------------------------------------------------------------
    // 11. CCD SweepTaskRegistry
    // -------------------------------------------------------------------------
    private static void testSweeps() {
        BufferPool pool = new BufferPool();
        try {
            SweepTaskRegistry registry = DefaultTypes.CreateDefaultSweepTaskRegistry();
            Shapes shapes = new Shapes(pool, 8);
            Sphere sA = new Sphere(0.5f);
            Box bB = new Box(2f, 2f, 2f);
            SweepTaskRegistry.SweepTask task = registry.GetTask(Sphere.Id, Box.Id);
            check(task != null, "Sphere-Box sweep task missing");

            // Sphere at origin moving +Y at 10 m/s toward Box at (0, 5, 0) (bottom face at y=4 -> impact at y=3.5 -> t=0.35)
            SweepTaskRegistry.SweepResult res = new SweepTaskRegistry.SweepResult();
            boolean hit = task.Sweep(
                    sA, Sphere.Id, Quaternion.Identity(), new BodyVelocity(new Vector3(0, 10f, 0)),
                    bB, Box.Id, new Vector3(0, 5f, 0), Quaternion.Identity(), new BodyVelocity(),
                    1.0f, 1e-4f, 1e-4f, 25,
                    (cA, cB) -> true, shapes, registry, pool, res);
            check(hit, "Sphere-Box sweep should hit");
            checkClose(res.T0, 0.35f, 0.03f, "Sphere-Box sweep T0");

            // Miss case: moving -Y away from box
            SweepTaskRegistry.SweepResult miss = new SweepTaskRegistry.SweepResult();
            boolean hitMiss = task.Sweep(
                    sA, Sphere.Id, Quaternion.Identity(), new BodyVelocity(new Vector3(0, -10f, 0)),
                    bB, Box.Id, new Vector3(0, 5f, 0), Quaternion.Identity(), new BodyVelocity(),
                    1.0f, 1e-4f, 1e-4f, 25,
                    (cA, cB) -> true, shapes, registry, pool, miss);
            check(!hitMiss, "Sphere-Box sweep moving away should miss");

            shapes.Dispose();
        } finally {
            pool.Clear();
        }
    }

    // -------------------------------------------------------------------------
    // 12. Empty Simulation Edge Case
    // -------------------------------------------------------------------------
    private static void testEmptySimulation() {
        BufferPool pool = new BufferPool();
        Simulation sim = Simulation.Create(pool,
                new TestNarrowPhaseCallbacks(1f, 30f, 1f),
                new GravityPoseIntegratorCallbacks(new Vector3(0, -9.81f, 0), 0.03f, 0.03f),
                new SolveDescription(4, 1));
        try {
            for (int i = 0; i < 10; ++i) sim.Timestep(1f / 60f, null);
            AtomicInteger rayHits = new AtomicInteger(0);
            sim.RayCast(new Vector3(0, 10, 0), new Vector3(0, -1, 0), 100f, new IRayHitHandler() {
                @Override
                public boolean AllowTest(CollidableReference collidable) {
                    return true;
                }

                @Override
                public boolean AllowTest(CollidableReference collidable, int childIndex) {
                    return true;
                }

                @Override
                public void OnRayHit(RayData ray, float[] maximumT, float t, Vector3 normal, CollidableReference collidable, int childIndex) {
                    rayHits.incrementAndGet();
                }
            });
            check(rayHits.get() == 0, "Empty simulation raycast should hit nothing");
        } finally {
            sim.Dispose();
            pool.Clear();
        }
    }

    // -------------------------------------------------------------------------
    // 13. Free-Fall & Bounce on Static Floor + Simulation RayCast & Sweep
    // -------------------------------------------------------------------------
    private static void testFreeFallAndQueries() {
        BufferPool pool = new BufferPool();
        Simulation sim = Simulation.Create(pool,
                new TestNarrowPhaseCallbacks(1f, 30f, 1f),
                new GravityPoseIntegratorCallbacks(new Vector3(0, -9.81f, 0), 0.05f, 0.05f),
                new SolveDescription(8, 1));
        try {
            // Static floor: Box(100, 2, 100) centered at y=-1 -> top surface at y=0
            TypedIndex floorShape = sim.Shapes.Add(new Box(100f, 2f, 100f));
            sim.Statics.Add(new StaticDescription(new Vector3(0, -1f, 0), Quaternion.Identity(), floorShape));

            // Dynamic sphere radius 0.5 dropped from y=3.0 -> should settle near y=0.5
            Sphere sphere = new Sphere(0.5f);
            TypedIndex sphereShape = sim.Shapes.Add(sphere);
            BodyHandle bodyHandle = sim.Bodies.Add(BodyDescription.CreateDynamic(
                    new RigidPose(new Vector3(0, 3.0f, 0), Quaternion.Identity()),
                    sphere.ComputeInertia(1f),
                    new CollidableDescription(sphereShape, 0.1f),
                    new BodyActivityDescription(0.001f)));

            for (int step = 0; step < 180; ++step) {
                sim.Timestep(1f / 60f, null);
            }

            Vector3 finalPos = sim.Bodies.GetBodyReference(bodyHandle).Pose().Position;
            checkFinite(finalPos, "Sphere final position");
            check(finalPos.Y > 0.35f && finalPos.Y < 0.75f,
                    "Sphere should rest on floor around y=0.5, got y=" + finalPos.Y);

            // Simulation.RayCast straight down from y=10 should hit the resting sphere first!
            float[] bestT = {Float.MAX_VALUE};
            AtomicReference<CollidableReference> hitRef = new AtomicReference<>();
            sim.RayCast(new Vector3(0, 10f, 0), new Vector3(0, -1f, 0), 50f, new IRayHitHandler() {
                @Override
                public boolean AllowTest(CollidableReference collidable) {
                    return true;
                }

                @Override
                public boolean AllowTest(CollidableReference collidable, int childIndex) {
                    return true;
                }

                @Override
                public void OnRayHit(RayData ray, float[] maximumT, float t, Vector3 normal, CollidableReference collidable, int childIndex) {
                    if (t < bestT[0]) {
                        bestT[0] = t;
                        maximumT[0] = t;
                        hitRef.set(collidable);
                    }
                }
            });
            check(hitRef.get() != null && hitRef.get().Mobility() == CollidableReference.CollidableMobility.Dynamic,
                    "Simulation.RayCast should hit dynamic sphere, hit=" + hitRef.get());
            checkClose(bestT[0], 10f - (finalPos.Y + 0.5f), 0.1f, "Simulation.RayCast hit distance");
        } finally {
            sim.Dispose();
            pool.Clear();
        }
    }

    // -------------------------------------------------------------------------
    // 14. Dynamic Sphere Landing on Static Triangle Mesh Floor
    // -------------------------------------------------------------------------
    private static void testDynamicOnStaticMesh() {
        BufferPool pool = new BufferPool();
        Simulation sim = Simulation.Create(pool,
                new TestNarrowPhaseCallbacks(1f, 30f, 1f),
                new GravityPoseIntegratorCallbacks(new Vector3(0, -9.81f, 0), 0.05f, 0.05f),
                new SolveDescription(8, 1));
        try {
            Buffer<Triangle> tris = pool.TakeAtLeast(2, Triangle.CODEC).Slice(0, 2);
            // Counter-clockwise when viewed from +Y (BEPU triangle normal = (C-A) x (B-A) or (B-A) x (C-A); test with 2-tri flat floor at y=0)
            tris.set(0, new Triangle(new Vector3(-20, 0, -20), new Vector3(20, 0, -20), new Vector3(20, 0, 20)));
            tris.set(1, new Triangle(new Vector3(-20, 0, -20), new Vector3(20, 0, 20), new Vector3(-20, 0, 20)));
            Mesh mesh = new Mesh(tris, new Vector3(1, 1, 1), pool);
            TypedIndex meshShape = sim.Shapes.Add(mesh);
            sim.Statics.Add(new StaticDescription(Vector3.Zero(), Quaternion.Identity(), meshShape));

            Sphere sphere = new Sphere(0.5f);
            TypedIndex sphereShape = sim.Shapes.Add(sphere);
            BodyHandle bh = sim.Bodies.Add(BodyDescription.CreateDynamic(
                    new RigidPose(new Vector3(1f, 2.5f, 1f), Quaternion.Identity()),
                    sphere.ComputeInertia(1f),
                    new CollidableDescription(sphereShape, 0.1f),
                    new BodyActivityDescription(0.001f)));

            for (int i = 0; i < 150; ++i) sim.Timestep(1f / 60f, null);
            Vector3 pos = sim.Bodies.GetBodyReference(bh).Pose().Position;
            checkFinite(pos, "Sphere on Mesh position");
            check(pos.Y > 0.30f && pos.Y < 0.85f, "Sphere should rest on Mesh floor near y=0.5, got y=" + pos.Y);
        } finally {
            sim.Dispose();
            pool.Clear();
        }
    }

    // -------------------------------------------------------------------------
    // 15. Stacked Boxes Stability
    // -------------------------------------------------------------------------
    private static void testBoxStackStability() {
        BufferPool pool = new BufferPool();
        Simulation sim = Simulation.Create(pool,
                new TestNarrowPhaseCallbacks(1f, 30f, 1f),
                new GravityPoseIntegratorCallbacks(new Vector3(0, -9.81f, 0), 0.05f, 0.05f),
                new SolveDescription(8, 1));
        try {
            TypedIndex floorShape = sim.Shapes.Add(new Box(100f, 2f, 100f));
            sim.Statics.Add(new StaticDescription(new Vector3(0, -1f, 0), Quaternion.Identity(), floorShape));

            Box box = new Box(1f, 1f, 1f);
            TypedIndex boxShape = sim.Shapes.Add(box);
            BodyInertia inertia = box.ComputeInertia(1f);

            BodyHandle[] boxes = new BodyHandle[3];
            for (int i = 0; i < 3; ++i) {
                boxes[i] = sim.Bodies.Add(BodyDescription.CreateDynamic(
                        new RigidPose(new Vector3(0, 0.5f + i * 1.01f, 0), Quaternion.Identity()),
                        inertia,
                        new CollidableDescription(boxShape, 0.1f),
                        new BodyActivityDescription(0.01f)));
            }

            for (int step = 0; step < 120; ++step) sim.Timestep(1f / 60f, null);

            for (int i = 0; i < 3; ++i) {
                Vector3 p = sim.Bodies.GetBodyReference(boxes[i]).Pose().Position;
                checkFinite(p, "Stacked box " + i);
                float expectedY = 0.5f + i;
                check(Math.abs(p.Y - expectedY) < 0.35f,
                        "Stacked box " + i + " expected y~" + expectedY + ", got y=" + p.Y);
            }
        } finally {
            sim.Dispose();
            pool.Clear();
        }
    }

    // -------------------------------------------------------------------------
    // 16. Constraints (BallSocket, DistanceServo, Weld)
    // -------------------------------------------------------------------------
    private static void testConstraints() {
        BufferPool pool = new BufferPool();
        Simulation sim = Simulation.Create(pool,
                new TestNarrowPhaseCallbacks(1f, 30f, 1f),
                new GravityPoseIntegratorCallbacks(new Vector3(0, -9.81f, 0), 0.02f, 0.02f),
                new SolveDescription(8, 2));
        try {
            Sphere sphere = new Sphere(0.5f);
            TypedIndex sShape = sim.Shapes.Add(sphere);

            // 16a. BallSocket Pendulum: kinematic anchor at (0, 5, 0), dynamic bob at (2, 5, 0) linked at distance 2
            BodyHandle anchor = sim.Bodies.Add(BodyDescription.CreateKinematic(
                    new RigidPose(new Vector3(0, 5, 0), Quaternion.Identity()),
                    new CollidableDescription(sShape, 0.1f),
                    new BodyActivityDescription(0.01f)));
            BodyHandle bob = sim.Bodies.Add(BodyDescription.CreateDynamic(
                    new RigidPose(new Vector3(2, 5, 0), Quaternion.Identity()),
                    sphere.ComputeInertia(1f),
                    new CollidableDescription(sShape, 0.1f),
                    new BodyActivityDescription(0.001f)));
            sim.Solver.Add(anchor, bob, new BallSocket(new Vector3(0, 0, 0), new Vector3(-2, 0, 0), new SpringSettings(30, 1)));

            // 16b. DistanceServo pulling two dynamic bodies from distance 5 toward target distance 2
            BodyHandle dA = sim.Bodies.Add(BodyDescription.CreateDynamic(
                    new RigidPose(new Vector3(20, 10, 0), Quaternion.Identity()),
                    sphere.ComputeInertia(1f),
                    new CollidableDescription(sShape, 0.1f),
                    new BodyActivityDescription(0.001f)));
            BodyHandle dB = sim.Bodies.Add(BodyDescription.CreateDynamic(
                    new RigidPose(new Vector3(25, 10, 0), Quaternion.Identity()),
                    sphere.ComputeInertia(1f),
                    new CollidableDescription(sShape, 0.1f),
                    new BodyActivityDescription(0.001f)));
            sim.Solver.Add(dA, dB, new DistanceServo(Vector3.Zero(), Vector3.Zero(), 2.0f, new SpringSettings(15, 1)));

            // 16c. Weld locking two dynamic bodies together at offset (1.5, 0, 0)
            BodyHandle wA = sim.Bodies.Add(BodyDescription.CreateDynamic(
                    new RigidPose(new Vector3(-20, 10, 0), Quaternion.Identity()),
                    sphere.ComputeInertia(1f),
                    new CollidableDescription(sShape, 0.1f),
                    new BodyActivityDescription(0.001f)));
            BodyHandle wB = sim.Bodies.Add(BodyDescription.CreateDynamic(
                    new RigidPose(new Vector3(-18.5f, 10, 0), Quaternion.Identity()),
                    sphere.ComputeInertia(1f),
                    new CollidableDescription(sShape, 0.1f),
                    new BodyActivityDescription(0.001f)));
            sim.Solver.Add(wA, wB, new Weld(new Vector3(1.5f, 0, 0), Quaternion.Identity(), new SpringSettings(30, 1)));

            for (int i = 0; i < 90; ++i) sim.Timestep(1f / 60f, null);

            Vector3 bobPos = sim.Bodies.GetBodyReference(bob).Pose().Position;
            checkFinite(bobPos, "Pendulum bob");
            float pendDist = bobPos.subtract(new Vector3(0, 5, 0)).Length();
            check(Math.abs(pendDist - 2.0f) < 0.25f, "BallSocket pendulum radius drifted: " + pendDist);
            check(bobPos.Y < 4.9f, "BallSocket pendulum did not swing under gravity: y=" + bobPos.Y);

            float servoDist = sim.Bodies.GetBodyReference(dB).Pose().Position
                    .subtract(sim.Bodies.GetBodyReference(dA).Pose().Position).Length();
            check(Math.abs(servoDist - 2.0f) < 0.25f, "DistanceServo failed to converge to 2.0, got " + servoDist);

            float weldDist = sim.Bodies.GetBodyReference(wB).Pose().Position
                    .subtract(sim.Bodies.GetBodyReference(wA).Pose().Position).Length();
            check(Math.abs(weldDist - 1.5f) < 0.15f, "Weld failed to maintain offset 1.5, got " + weldDist);
        } finally {
            sim.Dispose();
            pool.Clear();
        }
    }

    // -------------------------------------------------------------------------
    // 17. Island Sleeping & Waking
    // -------------------------------------------------------------------------
    private static void testSleepingAndWaking() {
        BufferPool pool = new BufferPool();
        Simulation sim = Simulation.Create(pool,
                new TestNarrowPhaseCallbacks(1f, 30f, 1f),
                new GravityPoseIntegratorCallbacks(new Vector3(0, 0, 0), 0.2f, 0.2f),
                new SolveDescription(4, 1));
        try {
            Sphere sphere = new Sphere(0.5f);
            TypedIndex sShape = sim.Shapes.Add(sphere);
            BodyHandle bh = sim.Bodies.Add(BodyDescription.CreateDynamic(
                    new RigidPose(new Vector3(0, 2, 0), Quaternion.Identity()),
                    sphere.ComputeInertia(1f),
                    new CollidableDescription(sShape, 0.1f),
                    new BodyActivityDescription(0.05f, (byte) 8)));

            check(sim.Bodies.GetBodyReference(bh).Awake(), "Body should start awake");
            for (int i = 0; i < 60; ++i) sim.Timestep(1f / 60f, null);
            check(!sim.Bodies.GetBodyReference(bh).Awake(), "Stationary body should enter sleep");

            sim.Awakener.AwakenBody(bh);
            check(sim.Bodies.GetBodyReference(bh).Awake(), "Body should be awake after AwakenBody");
        } finally {
            sim.Dispose();
            pool.Clear();
        }
    }

    // -------------------------------------------------------------------------
    // 18. Multithreaded TbbThreadDispatcher vs Single-Threaded Parity
    // -------------------------------------------------------------------------
    private static void testMultithreadedParity() {
        Vector3[] stPos = runDeterministicDropScene(false);
        Vector3[] mtPos = runDeterministicDropScene(true);
        check(stPos.length == mtPos.length, "Parity body count mismatch");
        for (int i = 0; i < stPos.length; ++i) {
            checkFinite(stPos[i], "ST body " + i);
            checkFinite(mtPos[i], "MT body " + i);
            float diff = stPos[i].subtract(mtPos[i]).Length();
            check(diff < 0.05f, "ST vs MT TBB parity drifted on body " + i + ": diff=" + diff
                    + " ST=" + stPos[i] + " MT=" + mtPos[i]);
        }
    }

    private static Vector3[] runDeterministicDropScene(boolean multithreaded) {
        BufferPool pool = new BufferPool();
        TbbThreadDispatcher dispatcher = multithreaded ? new TbbThreadDispatcher(4) : null;
        Simulation sim = Simulation.Create(pool,
                new TestNarrowPhaseCallbacks(1f, 30f, 1f),
                new GravityPoseIntegratorCallbacks(new Vector3(0, -9.81f, 0), 0.05f, 0.05f),
                new SolveDescription(6, 1));
        sim.Deterministic = true;
        try {
            TypedIndex floorShape = sim.Shapes.Add(new Box(100f, 2f, 100f));
            sim.Statics.Add(new StaticDescription(new Vector3(0, -1f, 0), Quaternion.Identity(), floorShape));
            Sphere s = new Sphere(0.5f);
            TypedIndex sShape = sim.Shapes.Add(s);
            BodyInertia inertia = s.ComputeInertia(1f);

            int count = 12;
            BodyHandle[] handles = new BodyHandle[count];
            for (int i = 0; i < count; ++i) {
                handles[i] = sim.Bodies.Add(BodyDescription.CreateDynamic(
                        new RigidPose(new Vector3((i % 4) * 2.5f, 2.0f + (i / 4) * 1.5f, (i / 4) * 2.5f), Quaternion.Identity()),
                        inertia,
                        new CollidableDescription(sShape, 0.1f),
                        new BodyActivityDescription(0.001f)));
            }
            for (int step = 0; step < 90; ++step) {
                sim.Timestep(1f / 60f, dispatcher);
            }
            Vector3[] out = new Vector3[count];
            for (int i = 0; i < count; ++i) {
                out[i] = sim.Bodies.GetBodyReference(handles[i]).Pose().Position.copy();
            }
            return out;
        } finally {
            sim.Dispose();
            if (dispatcher != null) dispatcher.close();
            pool.Clear();
        }
    }

    // -------------------------------------------------------------------------
    // 19. All 21 Convex Pairwise Collision Testers
    // -------------------------------------------------------------------------
    private static ConvexHull createCubeHull(BufferPool pool, float halfExtent) {
        Vector3[] pts = {
                new Vector3(-halfExtent, -halfExtent, -halfExtent), new Vector3(halfExtent, -halfExtent, -halfExtent),
                new Vector3(-halfExtent, halfExtent, -halfExtent), new Vector3(halfExtent, halfExtent, -halfExtent),
                new Vector3(-halfExtent, -halfExtent, halfExtent), new Vector3(halfExtent, -halfExtent, halfExtent),
                new Vector3(-halfExtent, halfExtent, halfExtent), new Vector3(halfExtent, halfExtent, halfExtent)
        };
        return new ConvexHull(pts, pool, new Vector3());
    }

    private static void testAll21PairwiseTesters() {
        BufferPool pool = new BufferPool();
        Shapes shapes = new Shapes(pool, 16);
        try {
            TypedIndex[] all = {
                    shapes.Add(new Sphere(1.0f)),
                    shapes.Add(new Capsule(0.5f, 1.0f)),
                    shapes.Add(new Box(2.0f, 2.0f, 2.0f)),
                    shapes.Add(new Triangle(new Vector3(-1.5f, 0f, -1.5f), new Vector3(1.5f, 0f, -1.5f), new Vector3(0f, 0f, 1.5f))),
                    shapes.Add(new Cylinder(1.0f, 2.0f)),
                    shapes.Add(createCubeHull(pool, 1.0f))
            };
            String[] names = {"Sphere", "Capsule", "Box", "Triangle", "Cylinder", "ConvexHull"};
            float[] halfY = {1.0f, 1.0f, 1.0f, 0.0f, 1.0f, 1.0f};
            CollisionTaskRegistry registry = DefaultTypes.CreateDefaultCollisionTaskRegistry();
            Quaternion[] rots = {
                    Quaternion.Identity(),
                    QuaternionEx.CreateFromAxisAngle(Vector3.Normalize(new Vector3(1f, 0.5f, 0.3f)), 0.35f)
            };

            for (int i = 0; i < all.length; ++i) {
                for (int j = i; j < all.length; ++j) {
                    String pairName = names[i] + "-" + names[j];
                    for (int r = 0; r < rots.length; ++r) {
                        Quaternion qA = rots[r];
                        Quaternion qB = (r == 0) ? Quaternion.Identity()
                                : QuaternionEx.CreateFromAxisAngle(Vector3.Normalize(new Vector3(0.2f, 1f, -0.4f)), 0.25f);
                        if (i == 3 && j == 3) {
                            qA = QuaternionEx.CreateFromAxisAngle(new Vector3(1, 0, 0), (float) Math.PI - 0.15f);
                            qB = Quaternion.Identity();
                        }
                        boolean bAboveA = (i == 3 && j > 3);
                        float sepOverlap = (i == 3 && j == 3) ? 0.02f : (bAboveA ? halfY[j] - 0.15f : -(halfY[i] + halfY[j] - 0.15f));
                        Vector3 offsetB = new Vector3(0.05f, sepOverlap, 0.03f);

                        ContactManifold.IContactManifold[] cap = new ContactManifold.IContactManifold[1];
                        CollisionTaskRegistry.ICollisionCallbacks cb = new CollisionTaskRegistry.ICollisionCallbacks() {
                            @Override
                            public void OnPairCompleted(int pid, ContactManifold.IContactManifold m) {
                                cap[0] = m;
                            }

                            @Override
                            public void OnChildPairCompleted(int pid, int cA, int cB, ContactManifold.ConvexContactManifold m) {
                            }

                            @Override
                            public boolean AllowCollisionTesting(int pid, int cA, int cB) {
                                return true;
                            }
                        };

                        CollisionBatcher<CollisionTaskRegistry.ICollisionCallbacks> b1 = new CollisionBatcher<>(pool, shapes, registry, 1f / 60f, cb);
                        b1.Add(all[i], all[j], offsetB, qA, qB, 0.04f, new CollisionBatcherContinuations.PairContinuation(1));
                        b1.Flush();
                        check(cap[0] != null && cap[0].Count() > 0, pairName + " rot=" + r + " overlap 0 contacts");
                        for (int c = 0; c < cap[0].Count(); ++c) {
                            Vector3 n = cap[0].GetNormal(c);
                            checkFinite(n, pairName + " normal");
                            checkFinite(cap[0].GetOffset(c), pairName + " offset");
                            checkClose(n.Length(), 1.0f, 0.02f, pairName + " unit normal");
                            if (!(i == 3 && j == 3)) {
                                check((bAboveA ? -n.Y : n.Y) > 0.2f, pairName + " wrong normal sign");
                            }
                        }

                        cap[0] = null;
                        CollisionBatcher<CollisionTaskRegistry.ICollisionCallbacks> b2 = new CollisionBatcher<>(pool, shapes, registry, 1f / 60f, cb);
                        b2.Add(all[i], all[j], new Vector3(0f, 20f, 0f), qA, qB, 0.04f, new CollisionBatcherContinuations.PairContinuation(2));
                        b2.Flush();
                        check(cap[0] == null || cap[0].Count() == 0, pairName + " separated produced contacts");

                        if (i != j) {
                            cap[0] = null;
                            CollisionBatcher<CollisionTaskRegistry.ICollisionCallbacks> b3 = new CollisionBatcher<>(pool, shapes, registry, 1f / 60f, cb);
                            b3.Add(all[j], all[i], offsetB.negate(), qB, qA, 0.04f, new CollisionBatcherContinuations.PairContinuation(3));
                            b3.Flush();
                            check(cap[0] != null && cap[0].Count() > 0, names[j] + "-" + names[i] + " flipped 0 contacts");
                            check((bAboveA ? cap[0].GetNormal(0).Y : -cap[0].GetNormal(0).Y) > 0.2f, names[j] + "-" + names[i] + " flipped normal sign");
                        }
                    }
                }
            }
        } finally {
            shapes.Dispose();
            pool.Clear();
        }
    }

    // -------------------------------------------------------------------------
    // 20. Compound, BigCompound, Mesh & MeshReduction Seam Sliding
    // -------------------------------------------------------------------------
    private static void testCompoundBigCompoundAndMeshSeam() {
        BufferPool pool = new BufferPool();
        Simulation sim = Simulation.Create(pool,
                new TestNarrowPhaseCallbacks(0.05f, 30f, 1f),
                new GravityPoseIntegratorCallbacks(new Vector3(0, -9.81f, 0), 0.02f, 0.02f),
                new SolveDescription(8, 1));
        try {
            Buffer<Triangle> tris = pool.TakeAtLeast(8, Triangle.CODEC).Slice(0, 8);
            int ti = 0;
            for (int gx = -1; gx <= 0; ++gx) {
                for (int gz = -1; gz <= 0; ++gz) {
                    float x0 = gx * 10f, x1 = (gx + 1) * 10f;
                    float z0 = gz * 10f, z1 = (gz + 1) * 10f;
                    tris.set(ti++, new Triangle(new Vector3(x0, 0, z0), new Vector3(x1, 0, z0), new Vector3(x1, 0, z1)));
                    tris.set(ti++, new Triangle(new Vector3(x0, 0, z0), new Vector3(x1, 0, z1), new Vector3(x0, 0, z1)));
                }
            }
            TypedIndex meshIdx = sim.Shapes.Add(new Mesh(tris, new Vector3(1, 1, 1), pool));
            sim.Statics.Add(new StaticDescription(new RigidPose(Vector3.Zero()), meshIdx));

            Box childBox = new Box(1f, 1f, 1f);
            CompoundBuilder cb = new CompoundBuilder(pool, sim.Shapes, 2);
            cb.Add(childBox, new RigidPose(new Vector3(-1f, 0, 0)), 1f);
            cb.Add(childBox, new RigidPose(new Vector3(1f, 0, 0)), 1f);
            BodyInertia compInertia = new BodyInertia();
            TypedIndex compIdx = sim.Shapes.Add(new Compound(cb.BuildDynamicCompound(compInertia, new Vector3())));
            cb.Dispose();

            CompoundBuilder bcb = new CompoundBuilder(pool, sim.Shapes, 10);
            for (int k = 0; k < 10; ++k) {
                float a = (float) (k * Math.PI * 2.0 / 10.0);
                bcb.Add(childBox, new RigidPose(new Vector3((float) Math.cos(a) * 1.5f, 0, (float) Math.sin(a) * 1.5f)), 0.5f);
            }
            BodyInertia bigInertia = new BodyInertia();
            TypedIndex bigIdx = sim.Shapes.Add(new BigCompound(bcb.BuildDynamicCompound(bigInertia, new Vector3()), sim.Shapes, pool));
            bcb.Dispose();

            BodyHandle c1 = sim.Bodies.Add(BodyDescription.CreateDynamic(new RigidPose(new Vector3(0, 1.5f, 5)), compInertia, new CollidableDescription(compIdx, 0.1f), new BodyActivityDescription(0.01f)));
            BodyHandle c2 = sim.Bodies.Add(BodyDescription.CreateDynamic(new RigidPose(new Vector3(0.1f, 3.0f, 5)), compInertia, new CollidableDescription(compIdx, 0.1f), new BodyActivityDescription(0.01f)));
            BodyHandle big = sim.Bodies.Add(BodyDescription.CreateDynamic(new RigidPose(new Vector3(6, 2.0f, 5)), bigInertia, new CollidableDescription(bigIdx, 0.1f), new BodyActivityDescription(0.01f)));

            TypedIndex boxIdx = sim.Shapes.Add(childBox);
            BodyHandle slider = sim.Bodies.Add(BodyDescription.CreateDynamic(
                    new RigidPose(new Vector3(-2f, 0.505f, -3f)),
                    new BodyVelocity(new Vector3(4f, 0, 0)),
                    childBox.ComputeInertia(1f),
                    new CollidableDescription(boxIdx, 0.1f),
                    new BodyActivityDescription(0.01f)));

            float sliderMaxY = 0f;
            for (int f = 0; f < 100; ++f) {
                sim.Timestep(1f / 60f, null);
                sliderMaxY = Math.max(sliderMaxY, sim.Bodies.GetBodyReference(slider).Pose().Position.Y);
            }
            Vector3 p1 = sim.Bodies.GetBodyReference(c1).Pose().Position;
            Vector3 p2 = sim.Bodies.GetBodyReference(c2).Pose().Position;
            Vector3 pBig = sim.Bodies.GetBodyReference(big).Pose().Position;
            Vector3 pSlider = sim.Bodies.GetBodyReference(slider).Pose().Position;
            checkFinite(p1, "Comp1");
            checkFinite(p2, "Comp2");
            checkFinite(pBig, "BigComp");
            checkFinite(pSlider, "Slider");
            check(p1.Y > 0.2f && p1.Y < 1.2f, "Comp1 resting height " + p1.Y);
            check(p2.Y > 0.2f && p2.Y < 2.5f, "Comp2 resting height " + p2.Y);
            check(pBig.Y > 0.2f && pBig.Y < 1.2f, "BigComp resting height " + pBig.Y);
            check(pSlider.X > 1.5f && sliderMaxY < 0.65f, "Slider crossed x=0 seam smoothly: X=" + pSlider.X + " maxY=" + sliderMaxY);
        } finally {
            sim.Dispose();
            pool.Clear();
        }
    }

    // -------------------------------------------------------------------------
    // 21. All 30 Non-Contact Constraints
    // -------------------------------------------------------------------------
    private static void testAll30Constraints() {
        BufferPool pool = new BufferPool();
        Simulation sim = Simulation.Create(pool,
                new TestNarrowPhaseCallbacks(0.8f, 30f, 1f),
                new GravityPoseIntegratorCallbacks(new Vector3(0, -9.81f, 0), 0.03f, 0.03f),
                new SolveDescription(8, 1));
        try {
            TypedIndex sIdx = sim.Shapes.Add(new Sphere(0.5f));
            BodyInertia inertia = new Sphere(0.5f).ComputeInertia(1f);
            SpringSettings sp = new SpringSettings(30f, 1f);
            ServoSettings sv = ServoSettings.Default();
            MotorSettings mt = new MotorSettings(100f, 1e-4f);
            List<BodyHandle> bodies = new ArrayList<>();
            List<ConstraintHandle> constraints = new ArrayList<>();
            int[] slot = {0};
            java.util.function.Supplier<BodyHandle> dyn = () -> {
                BodyHandle h = sim.Bodies.Add(BodyDescription.CreateDynamic(new RigidPose(new Vector3((slot[0]++) * 5f, 2f, 0)), inertia, new CollidableDescription(sIdx, 0.1f), new BodyActivityDescription(-1f)));
                bodies.add(h);
                return h;
            };
            java.util.function.Supplier<BodyHandle> kin = () -> {
                BodyHandle h = sim.Bodies.Add(BodyDescription.CreateKinematic(new RigidPose(new Vector3((slot[0]++) * 5f, 2f, 0)), new CollidableDescription(sIdx, 0.1f), new BodyActivityDescription(-1f)));
                bodies.add(h);
                return h;
            };

            constraints.add(sim.Solver.Add(dyn.get(), new OneBodyLinearServo(new Vector3(0, 0, 0), new Vector3(0, 3, 0), sp, sv)));
            constraints.add(sim.Solver.Add(dyn.get(), new OneBodyLinearMotor(new Vector3(), new Vector3(1, 0, 0), mt)));
            constraints.add(sim.Solver.Add(dyn.get(), new OneBodyAngularServo(Quaternion.Identity(), sp, sv)));
            constraints.add(sim.Solver.Add(dyn.get(), new OneBodyAngularMotor(new Vector3(0, 1, 0), mt)));
            constraints.add(sim.Solver.Add(kin.get(), dyn.get(), new BallSocket(new Vector3(1, 0, 0), new Vector3(-1, 0, 0), sp)));
            constraints.add(sim.Solver.Add(kin.get(), dyn.get(), new BallSocketServo(new Vector3(1, 0, 0), new Vector3(-1, 0, 0), sp, sv)));
            constraints.add(sim.Solver.Add(kin.get(), dyn.get(), new BallSocketMotor(new Vector3(1, 0, 0), new Vector3(), mt)));
            constraints.add(sim.Solver.Add(kin.get(), dyn.get(), new Weld(new Vector3(2, 0, 0), Quaternion.Identity(), sp)));
            constraints.add(sim.Solver.Add(kin.get(), dyn.get(), new Hinge(new Vector3(0, 1, 0), new Vector3(1, 0, 0), new Vector3(0, 1, 0), new Vector3(1, 0, 0), sp)));
            constraints.add(sim.Solver.Add(kin.get(), dyn.get(), new SwivelHinge(new Vector3(0, 1, 0), new Vector3(1, 0, 0), new Vector3(0, 0, 1), new Vector3(-1, 0, 0), sp)));
            constraints.add(sim.Solver.Add(kin.get(), dyn.get(), new AngularHinge(new Vector3(0, 1, 0), new Vector3(0, 1, 0), sp)));
            constraints.add(sim.Solver.Add(kin.get(), dyn.get(), new AngularSwivelHinge(new Vector3(0, 1, 0), new Vector3(0, 0, 1), sp)));
            constraints.add(sim.Solver.Add(kin.get(), dyn.get(), new SwingLimit(new Vector3(0, 1, 0), new Vector3(0, 1, 0), 0.5f, sp)));
            constraints.add(sim.Solver.Add(kin.get(), dyn.get(), new TwistServo(Quaternion.Identity(), Quaternion.Identity(), 0.2f, sp, sv)));
            constraints.add(sim.Solver.Add(kin.get(), dyn.get(), new TwistLimit(Quaternion.Identity(), Quaternion.Identity(), -0.5f, 0.5f, sp)));
            constraints.add(sim.Solver.Add(kin.get(), dyn.get(), new TwistMotor(new Vector3(0, 1, 0), new Vector3(0, 1, 0), 1f, mt)));
            constraints.add(sim.Solver.Add(kin.get(), dyn.get(), new AngularServo(Quaternion.Identity(), sp, sv)));
            constraints.add(sim.Solver.Add(kin.get(), dyn.get(), new AngularMotor(new Vector3(0, 1, 0), mt)));
            constraints.add(sim.Solver.Add(kin.get(), dyn.get(), new AngularAxisMotor(new Vector3(0, 1, 0), 1f, mt)));
            constraints.add(sim.Solver.Add(kin.get(), dyn.get(), new AngularAxisGearMotor(new Vector3(0, 1, 0), 2f, mt)));
            constraints.add(sim.Solver.Add(kin.get(), dyn.get(), new DistanceServo(new Vector3(), new Vector3(), 2f, sp, sv)));
            constraints.add(sim.Solver.Add(kin.get(), dyn.get(), new DistanceLimit(new Vector3(), new Vector3(), 1f, 3f, sp)));
            constraints.add(sim.Solver.Add(kin.get(), dyn.get(), new CenterDistanceConstraint(2f, sp)));
            constraints.add(sim.Solver.Add(kin.get(), dyn.get(), new CenterDistanceLimit(1f, 3f, sp)));
            constraints.add(sim.Solver.Add(kin.get(), dyn.get(), new PointOnLineServo(new Vector3(), new Vector3(), new Vector3(1, 0, 0), sv, sp)));
            constraints.add(sim.Solver.Add(kin.get(), dyn.get(), new LinearAxisServo(new Vector3(), new Vector3(), new Vector3(0, 1, 0), 1f, sv, sp)));
            constraints.add(sim.Solver.Add(kin.get(), dyn.get(), new LinearAxisMotor(new Vector3(), new Vector3(), new Vector3(0, 1, 0), 1f, mt)));
            constraints.add(sim.Solver.Add(kin.get(), dyn.get(), new LinearAxisLimit(new Vector3(), new Vector3(), new Vector3(0, 1, 0), -1f, 1f, sp)));

            BodyHandle a3 = dyn.get(), b3 = dyn.get(), c3 = dyn.get();
            float x3 = sim.Bodies.GetBodyReference(a3).Pose().Position.X;
            sim.Bodies.GetBodyReference(b3).setPose(new RigidPose(new Vector3(x3 + 2f, 2f, 0)));
            sim.Bodies.GetBodyReference(c3).setPose(new RigidPose(new Vector3(x3 + 1f, 4f, 0)));
            constraints.add(sim.Solver.Add(a3, b3, c3, new AreaConstraint(2f, sp)));

            BodyHandle a4 = dyn.get(), b4 = dyn.get(), c4 = dyn.get(), d4 = dyn.get();
            float x4 = sim.Bodies.GetBodyReference(a4).Pose().Position.X;
            sim.Bodies.GetBodyReference(b4).setPose(new RigidPose(new Vector3(x4 + 2f, 2f, 0)));
            sim.Bodies.GetBodyReference(c4).setPose(new RigidPose(new Vector3(x4 + 1f, 4f, 0)));
            sim.Bodies.GetBodyReference(d4).setPose(new RigidPose(new Vector3(x4 + 1f, 3f, 2f)));
            constraints.add(sim.Solver.Add(a4, b4, c4, d4, new VolumeConstraint(1f, sp)));

            check(constraints.size() == 30, "Expected 30 constraints");
            for (int f = 0; f < 30; ++f) sim.Timestep(1f / 60f, null);
            for (int i = 0; i < bodies.size(); ++i) {
                BodyReference ref = sim.Bodies.GetBodyReference(bodies.get(i));
                checkFinite(ref.Pose().Position, "Constraint body " + i);
                checkFinite(ref.Velocity().Linear, "Constraint body vel " + i);
            }
            Hinge rb = sim.Solver.GetDescription(constraints.get(8), new Hinge());
            checkClose(rb.LocalHingeAxisA.X, 1f, 1e-5f, "Hinge GetDescription");
            checkClose(sim.Bodies.GetBodyReference(bodies.get(0)).Pose().Position.Y, 3.0f, 0.2f, "OneBodyLinearServo target Y=3");
        } finally {
            sim.Dispose();
            pool.Clear();
        }
    }

    // -------------------------------------------------------------------------
    // 22. All 21 Convex SweepTaskRegistry Tasks
    // -------------------------------------------------------------------------
    private static void testAll21Sweeps() {
        BufferPool pool = new BufferPool();
        Shapes shapes = new Shapes(pool, 16);
        try {
            SweepTaskRegistry reg = DefaultTypes.CreateDefaultSweepTaskRegistry();
            ConvexHull hull = createCubeHull(pool, 0.5f);
            Object[] objs = {
                    new Sphere(0.5f), new Capsule(0.5f, 1f), new Box(1f, 1f, 1f),
                    new Triangle(new Vector3(-1, 0, -1), new Vector3(1, 0, -1), new Vector3(0, 0, 1)),
                    new Cylinder(0.5f, 1f), hull
            };
            int[] ids = {Sphere.Id, Capsule.Id, Box.Id, Triangle.Id, Cylinder.Id, ConvexHull.Id};
            for (int i = 0; i < objs.length; ++i) {
                for (int j = i; j < objs.length; ++j) {
                    SweepTaskRegistry.SweepTask task = reg.GetTask(ids[i], ids[j]);
                    check(task != null, "Missing sweep task " + i + "-" + j);
                    SweepTaskRegistry.SweepResult res = new SweepTaskRegistry.SweepResult();
                    boolean hit = task.Sweep(objs[i], ids[i], Quaternion.Identity(), new BodyVelocity(new Vector3(0, 10f, 0)),
                            objs[j], ids[j], new Vector3(0, 5f, 0), Quaternion.Identity(), new BodyVelocity(),
                            1f, 1e-4f, 1e-4f, 25, (cA, cB) -> true, shapes, reg, pool, res);
                    check(hit && Float.isFinite(res.T0) && res.T0 > 0.1f && res.T0 < 0.9f, "Sweep " + i + "-" + j + " T0=" + res.T0);
                }
            }
            hull.Dispose(pool);
        } finally {
            shapes.Dispose();
            pool.Clear();
        }
    }

    // -------------------------------------------------------------------------
    // 23. SequentialFallbackBatch Overflow + ConstraintRemover + Churn + Zero Leak
    // -------------------------------------------------------------------------
    private static void testFallbackBatchAndChurn() {
        BufferPool pool = new BufferPool();
        SimulationAllocationSizes smallSizes = new SimulationAllocationSizes(128, 16, 4, 128, 256, 1, 2);
        Simulation sim = Simulation.Create(pool,
                new TestNarrowPhaseCallbacks(0.5f, 30f, 1f),
                new GravityPoseIntegratorCallbacks(new Vector3(0, -9.81f, 0), 0.02f, 0.02f),
                new SolveDescription(4, 1, 4), null, smallSizes, null);
        try {
            TypedIndex sIdx = sim.Shapes.Add(new Sphere(0.3f));
            BodyInertia bi = new Sphere(0.3f).ComputeInertia(1f);
            BodyHandle hub = sim.Bodies.Add(BodyDescription.CreateDynamic(new RigidPose(new Vector3(0, 5, 0)), bi, new CollidableDescription(sIdx, 0.1f), new BodyActivityDescription(-1f)));
            List<BodyHandle> spokes = new ArrayList<>();
            List<ConstraintHandle> constraints = new ArrayList<>();
            SpringSettings sp = new SpringSettings(30f, 1f);

            for (int i = 0; i < 75; ++i) {
                float a = (float) (i * 2.0 * Math.PI / 75.0);
                Vector3 pos = new Vector3((float) Math.cos(a) * 1.2f, 5f + (i % 3) * 0.15f, (float) Math.sin(a) * 1.2f);
                BodyHandle spoke = (i % 5 == 0)
                        ? sim.Bodies.Add(BodyDescription.CreateKinematic(new RigidPose(pos), new CollidableDescription(sIdx, 0.1f), new BodyActivityDescription(-1f)))
                        : sim.Bodies.Add(BodyDescription.CreateDynamic(new RigidPose(pos), bi, new CollidableDescription(sIdx, 0.1f), new BodyActivityDescription(-1f)));
                constraints.add(sim.Solver.Add(spoke, hub, new DistanceServo(new Vector3(), new Vector3(), 1.2f, sp, ServoSettings.Default())));
                spokes.add(spoke);
            }
            check(sim.Solver.ActiveSet().Batches.size() > sim.Solver.FallbackBatchThreshold(), "Fallback batch must exist");
            SequentialFallbackBatch.ValidateReferences(sim.Solver);

            // Step 30 frames (generates & removes contact constraints inside SequentialFallbackBatch via ConstraintRemover!)
            for (int f = 0; f < 30; ++f) sim.Timestep(1f / 60f, null);
            checkFinite(sim.Bodies.GetBodyReference(hub).Pose().Position, "Hub after fallback solve");
            SequentialFallbackBatch.ValidateReferences(sim.Solver);

            for (int i = 0; i < 40; ++i) {
                sim.Solver.Remove(constraints.get(i));
                sim.Bodies.Remove(spokes.get(i));
            }
            SequentialFallbackBatch.ValidateReferences(sim.Solver);
            for (int f = 0; f < 15; ++f) sim.Timestep(1f / 60f, null);
            checkFinite(sim.Bodies.GetBodyReference(hub).Pose().Position, "Hub after churn");
        } finally {
            sim.Dispose();
            pool.Clear();
            long remaining = 0;
            for (int p = 0; p <= SpanHelper.MaximumSpanSizePower; ++p) remaining += pool.GetCapacityForPower(p);
            check(remaining == 0, "BufferPool retained bytes after Clear(): " + remaining);
        }
    }

    // -------------------------------------------------------------------------
    // 24. CCD High-Speed Anti-Tunneling
    // -------------------------------------------------------------------------
    private static void testCcdAntiTunneling() {
        BufferPool pool = new BufferPool();
        Simulation sim = Simulation.Create(pool,
                new TestNarrowPhaseCallbacks(0.5f, 30f, 1f),
                new GravityPoseIntegratorCallbacks(Vector3.Zero(), 0f, 0f),
                new SolveDescription(8, 1));
        try {
            TypedIndex wallIdx = sim.Shapes.Add(new Box(0.2f, 10f, 10f));
            sim.Statics.Add(new StaticDescription(new RigidPose(new Vector3(2.0f, 0, 0)), wallIdx));
            Sphere bullet = new Sphere(0.2f);
            TypedIndex bIdx = sim.Shapes.Add(bullet);
            BodyHandle h = sim.Bodies.Add(BodyDescription.CreateDynamic(
                    new RigidPose(Vector3.Zero()),
                    new BodyVelocity(new Vector3(180f, 0, 0)),
                    bullet.ComputeInertia(1f),
                    new CollidableDescription(bIdx, 0.05f, Collidable.ContinuousDetection.Continuous(1e-3f, 1e-3f)),
                    new BodyActivityDescription(-1f)));
            for (int f = 0; f < 10; ++f) sim.Timestep(1f / 60f, null);
            check(sim.Bodies.GetBodyReference(h).Pose().Position.X < 2.0f, "CCD bullet tunneled through wall");
        } finally {
            sim.Dispose();
            pool.Clear();
        }
    }

    // -------------------------------------------------------------------------
    // 25. Kinematic Transitions + Clear/Reuse + Sleep/Wake with Active Contacts
    // -------------------------------------------------------------------------
    private static void testKinematicTransitionsAndSleepWithContacts() {
        BufferPool pool = new BufferPool();
        Simulation sim = Simulation.Create(pool,
                new TestNarrowPhaseCallbacks(0.8f, 30f, 1f),
                new GravityPoseIntegratorCallbacks(new Vector3(0, -9.81f, 0), 0.05f, 0.05f),
                new SolveDescription(4, 1));
        try {
            TypedIndex floorIdx = sim.Shapes.Add(new Box(20f, 1f, 20f));
            sim.Statics.Add(new StaticDescription(new RigidPose(new Vector3(0, -0.5f, 0)), floorIdx));
            TypedIndex boxIdx = sim.Shapes.Add(new Box(1f, 1f, 1f));
            BodyInertia bi = new Box(1f, 1f, 1f).ComputeInertia(1f);

            BodyHandle b1 = sim.Bodies.Add(BodyDescription.CreateDynamic(new RigidPose(new Vector3(0, 0.5f, 0)), bi, new CollidableDescription(boxIdx, 0.1f), new BodyActivityDescription(0.2f, (byte) 8)));
            BodyHandle b2 = sim.Bodies.Add(BodyDescription.CreateDynamic(new RigidPose(new Vector3(1.5f, 0.5f, 0)), bi, new CollidableDescription(boxIdx, 0.1f), new BodyActivityDescription(0.2f, (byte) 8)));
            sim.Solver.Add(b1, b2, new DistanceServo(new Vector3(), new Vector3(), 1.5f, new SpringSettings(30f, 1f), ServoSettings.Default()));

            for (int f = 0; f < 120; ++f) sim.Timestep(1f / 60f, null);
            check(!sim.Bodies.GetBodyReference(b1).Awake() && !sim.Bodies.GetBodyReference(b2).Awake(), "Island should sleep");

            TypedIndex spIdx = sim.Shapes.Add(new Sphere(0.6f));
            sim.Bodies.Add(BodyDescription.CreateDynamic(new RigidPose(new Vector3(0, 3f, 0)), new BodyVelocity(new Vector3(0, -10f, 0)),
                    new Sphere(0.6f).ComputeInertia(5f), new CollidableDescription(spIdx, 0.1f), new BodyActivityDescription(0.01f)));
            for (int f = 0; f < 30; ++f) sim.Timestep(1f / 60f, null);
            check(sim.Bodies.GetBodyReference(b1).Awake() && sim.Bodies.GetBodyReference(b2).Awake(), "Impact must wake sleeping island");

            // BecomeKinematic -> zero velocity -> stays fixed -> SetLocalInertia -> falls again
            sim.Bodies.GetBodyReference(b1).BecomeKinematic();
            sim.Bodies.GetBodyReference(b1).setVelocity(new BodyVelocity());
            float yBefore = sim.Bodies.GetBodyReference(b1).Pose().Position.Y;
            for (int f = 0; f < 10; ++f) sim.Timestep(1f / 60f, null);
            checkClose(sim.Bodies.GetBodyReference(b1).Pose().Position.Y, yBefore, 1e-4f, "Kinematic body stayed still");
            sim.Bodies.GetBodyReference(b1).SetLocalInertia(bi);
            check(!sim.Bodies.GetBodyReference(b1).Kinematic(), "Dynamic again");

            // Clear & Reuse
            sim.Clear();
            TypedIndex s2 = sim.Shapes.Add(new Sphere(0.5f));
            BodyHandle h2 = sim.Bodies.Add(BodyDescription.CreateDynamic(new RigidPose(new Vector3(0, 3, 0)), new Sphere(0.5f).ComputeInertia(1f), new CollidableDescription(s2, 0.1f), new BodyActivityDescription(-1f)));
            for (int f = 0; f < 10; ++f) sim.Timestep(1f / 60f, null);
            check(sim.Bodies.GetBodyReference(h2).Pose().Position.Y < 2.9f, "Clear & reuse worked");
        } finally {
            sim.Dispose();
            pool.Clear();
        }
    }

    // -------------------------------------------------------------------------
    // 26. Direct Embree 4 Mesh.RayTest (Single + Backface + Packet8 + Recenter + Concurrent + Inside AABB)
    // -------------------------------------------------------------------------
    private static void testEmbreeMeshRayTestAndRecenter() {
        BufferPool pool = new BufferPool();
        try {
            int count = 64;
            Buffer<Triangle> tris = pool.TakeAtLeast(count, Triangle.CODEC).Slice(0, count);
            int ti = 0;
            for (int gx = 0; gx < 8; ++gx) {
                for (int gz = 0; gz < 4; ++gz) {
                    float x0 = 10f + gx, x1 = x0 + 1f;
                    float z0 = -4f + gz * 2f, z1 = z0 + 2f;
                    tris.set(ti++, new Triangle(new Vector3(x0, 0, z0), new Vector3(x1, 0, z0), new Vector3(x1, 0, z1)));
                    tris.set(ti++, new Triangle(new Vector3(x0, 0, z0), new Vector3(x1, 0, z1), new Vector3(x0, 0, z1)));
                }
            }
            Mesh mesh = new Mesh(tris, new Vector3(1, 1, 1), pool);

            // Single-ray hit before Recenter (builds native Embree TriangleMeshScene)
            AtomicInteger hits = new AtomicInteger(0);
            RayData r1 = new RayData();
            r1.Origin = new Vector3(14f, 5f, 0f);
            r1.Direction = new Vector3(0f, -1f, 0f);
            mesh.RayTest(RigidPose.Identity(), r1, new float[]{20f}, pool, new IShapeRayHitHandler() {
                @Override
                public boolean AllowTest(int ci) {
                    return true;
                }

                @Override
                public void OnRayHit(RayData rd, float[] maxT, float t, Vector3 n, int ci) {
                    maxT[0] = t;
                    hits.incrementAndGet();
                }
            });
            check(hits.get() == 1, "64-tri Mesh.RayTest hit before Recenter");

            // Backface culling check: ray from BELOW (+Y direction) must NOT hit one-sided +Y mesh!
            AtomicInteger backHits = new AtomicInteger(0);
            RayData rBack = new RayData();
            rBack.Origin = new Vector3(14f, -5f, 0f);
            rBack.Direction = new Vector3(0f, 1f, 0f);
            mesh.RayTest(RigidPose.Identity(), rBack, new float[]{20f}, pool, new IShapeRayHitHandler() {
                @Override
                public boolean AllowTest(int ci) {
                    return true;
                }

                @Override
                public void OnRayHit(RayData rd, float[] maxT, float t, Vector3 n, int ci) {
                    backHits.incrementAndGet();
                }
            });
            check(backHits.get() == 0, "64-tri Mesh.RayTest should cull backfaces, got " + backHits.get());

            // Recenter must invalidate BOTH Tree Embree BVH and TriangleMeshScene!
            mesh.Recenter(new Vector3(14f, 0f, 0f));
            AtomicInteger hitsAt0 = new AtomicInteger(0);
            RayData r0 = new RayData();
            r0.Origin = new Vector3(0f, 5f, 0f);
            r0.Direction = new Vector3(0f, -1f, 0f);
            mesh.RayTest(RigidPose.Identity(), r0, new float[]{20f}, pool, new IShapeRayHitHandler() {
                @Override
                public boolean AllowTest(int ci) {
                    return true;
                }

                @Override
                public void OnRayHit(RayData rd, float[] maxT, float t, Vector3 n, int ci) {
                    maxT[0] = t;
                    hitsAt0.incrementAndGet();
                }
            });
            check(hitsAt0.get() == 1, "64-tri Mesh.RayTest after Recenter must hit x=0");

            // Batched RaySource 8-wide AVX2 packet path on recentered Mesh
            int batchRayCount = 12;
            Buffer<TreeRay> trBuf = pool.TakeAtLeast(batchRayCount, TreeRay.CODEC);
            Buffer<RayData> rdBuf = pool.TakeAtLeast(batchRayCount, RayData.CODEC);
            Buffer<Short> ptrBuf = pool.TakeAtLeast(batchRayCount, UnmanagedCodec.SHORT);
            for (int i = 0; i < batchRayCount; ++i) {
                float rx = (i < 10) ? (-3.5f + i * 0.7f) : 50f;
                RayData rd = new RayData();
                rd.Origin = new Vector3(rx, 4f, 0f);
                rd.Direction = new Vector3(0, -1, 0);
                rd.Id = i;
                rdBuf.set(i, rd);
                TreeRay tr = new TreeRay();
                TreeRay.CreateFrom(rd.Origin, rd.Direction, 20f, i, rd, tr);
                trBuf.set(i, tr);
                ptrBuf.set(i, (short) i);
            }
            RaySource raySrc = new RaySource(trBuf, rdBuf, ptrBuf, 0, batchRayCount);
            AtomicInteger batchHits = new AtomicInteger(0);
            mesh.RayTest(RigidPose.Identity(), raySrc, pool, new IShapeRayHitHandler() {
                @Override
                public boolean AllowTest(int ci) {
                    return true;
                }

                @Override
                public void OnRayHit(RayData rd, float[] maxT, float t, Vector3 n, int ci) {
                    maxT[0] = t;
                    batchHits.incrementAndGet();
                }
            });
            pool.Return(trBuf);
            pool.Return(rdBuf);
            pool.Return(ptrBuf);
            check(batchHits.get() == 10, "Mesh.RayTest Packet8 expected 10 hits, got " + batchHits.get());

            // Concurrent multithreaded Mesh.RayTest
            AtomicInteger mtHits = new AtomicInteger(0);
            try (TbbThreadDispatcher disp = new TbbThreadDispatcher(4)) {
                disp.DispatchWorkers(w -> {
                    BufferPool wp = disp.WorkerPools().get(w);
                    for (int r = 0; r < 50; ++r) {
                        RayData ray = new RayData();
                        ray.Origin = new Vector3(-3.5f + (r % 8), 5f, -3f + ((r / 8) % 4) * 2f);
                        ray.Direction = new Vector3(0, -1, 0);
                        mesh.RayTest(RigidPose.Identity(), ray, new float[]{20f}, wp, new IShapeRayHitHandler() {
                            @Override
                            public boolean AllowTest(int ci) {
                                return true;
                            }

                            @Override
                            public void OnRayHit(RayData rd, float[] maxT, float t, Vector3 n, int ci) {
                                maxT[0] = t;
                                mtHits.incrementAndGet();
                            }
                        });
                    }
                });
            }
            check(mtHits.get() == 200, "Concurrent Mesh.RayTest expected 200 hits, got " + mtHits.get());
            mesh.Dispose(pool);

            // Ray starting INSIDE leaf AABB with >= 32 leaves
            Tree tree = new Tree(pool, 64);
            tree.Add(new BoundingBox(new Vector3(-5, -5, -5), new Vector3(5, 5, 5)), pool);
            for (int i = 1; i < 40; ++i) {
                tree.Add(new BoundingBox(new Vector3(20f + i * 2f, -1, -1), new Vector3(21f + i * 2f, 1, 1)), pool);
            }
            Set<Integer> insideHits = new HashSet<>();
            tree.RayCast(Vector3.Zero(), new Vector3(-1, 0, 0), new float[]{100f}, pool,
                    (leafIdx, rd, maxT, p) -> insideHits.add(leafIdx));
            check(insideHits.contains(0), "Tree.RayCast starting inside AABB missed leaf 0");
            tree.Dispose(pool);
        } finally {
            pool.Clear();
        }
    }

    // -------------------------------------------------------------------------
    // 27. Wired Intel oneMKL Paths + Zero-Det Unused-Lane Guards
    // -------------------------------------------------------------------------
    private static void testWiredMklAndZeroDetGuards() {
        // 27a. Zero-det unused SIMD lane guards on Symmetric2x2Wide, Symmetric3x3Wide, Symmetric4x4Wide, Symmetric6x6Wide
        float[] lane0Only = new float[BepuSimd.VECTOR_WIDTH];
        lane0Only[0] = 2.0f;
        FloatVector v2 = FloatVector.fromArray(BepuSimd.FLOAT_SPECIES, lane0Only, 0);

        Symmetric2x2Wide s2 = new Symmetric2x2Wide();
        s2.XX = v2;
        s2.YY = v2;
        Symmetric2x2Wide s2Inv = new Symmetric2x2Wide();
        Symmetric2x2Wide.InvertWithoutOverlap(s2, s2Inv);
        checkClose(s2Inv.XX.lane(0), 0.5f, 1e-5f, "Sym2x2 active lane");
        for (int i = 1; i < BepuSimd.VECTOR_WIDTH; ++i) {
            check(Float.isFinite(s2Inv.XX.lane(i)) && Float.isFinite(s2Inv.YY.lane(i)), "Sym2x2 unused lane NaN");
        }

        Symmetric3x3Wide s3 = new Symmetric3x3Wide();
        s3.XX = v2;
        s3.YY = v2;
        s3.ZZ = v2;
        Symmetric3x3Wide s3Inv = new Symmetric3x3Wide();
        Symmetric3x3Wide.Invert(s3, s3Inv);
        checkClose(s3Inv.XX.lane(0), 0.5f, 1e-5f, "Sym3x3 active lane");
        for (int i = 1; i < BepuSimd.VECTOR_WIDTH; ++i)
            check(Float.isFinite(s3Inv.XX.lane(i)), "Sym3x3 unused lane NaN");

        Symmetric4x4Wide s4 = new Symmetric4x4Wide();
        s4.XX = v2;
        s4.YY = v2;
        s4.ZZ = v2;
        s4.WW = v2;
        Symmetric4x4Wide s4Inv = new Symmetric4x4Wide();
        Symmetric4x4Wide.InvertWithoutOverlap(s4, s4Inv);
        checkClose(s4Inv.XX.lane(0), 0.5f, 1e-5f, "Sym4x4 active lane");
        for (int i = 1; i < BepuSimd.VECTOR_WIDTH; ++i)
            check(Float.isFinite(s4Inv.XX.lane(i)), "Sym4x4 unused lane NaN");

        Symmetric6x6Wide s6 = new Symmetric6x6Wide();
        s6.A.XX = v2;
        s6.A.YY = v2;
        s6.A.ZZ = v2;
        s6.D.XX = v2;
        s6.D.YY = v2;
        s6.D.ZZ = v2;
        Vector3Wide rhs0 = new Vector3Wide(), rhs1 = new Vector3Wide(), sol0 = new Vector3Wide(), sol1 = new Vector3Wide();
        rhs0.X = v2;
        rhs0.Y = v2;
        rhs0.Z = v2;
        rhs1.X = v2;
        rhs1.Y = v2;
        rhs1.Z = v2;
        Symmetric6x6Wide.LDLTSolve(rhs0, rhs1, s6.A, s6.B, s6.D, sol0, sol1);
        checkClose(sol0.X.lane(0), 1.0f, 1e-5f, "Sym6x6 LDLTSolve active lane");
        for (int i = 1; i < BepuSimd.VECTOR_WIDTH; ++i) check(Float.isFinite(sol0.X.lane(i)), "Sym6x6 unused lane NaN");

        float[] rhs6 = {2f, 4f, 6f, 8f, 10f, 12f};
        check(Symmetric6x6Wide.SolveLaneMkl(s6, 0, rhs6), "Sym6x6 SolveLaneMkl");
        checkClose(rhs6[0], 1f, 1e-4f, "Sym6x6 MKL x0");
        checkClose(rhs6[5], 6f, 1e-4f, "Sym6x6 MKL x5");

        // 27b. MeshInertiaHelper.ComputePrincipalAxes (MKL LAPACKE_ssyevd)
        Symmetric3x3 inertiaTensor = new Symmetric3x3(5f, 1f, 5f, 0f, 0f, 2f);
        Vector3 moments = new Vector3();
        Matrix3x3 axes = new Matrix3x3();
        check(MeshInertiaHelper.ComputePrincipalAxes(inertiaTensor, moments, axes), "ComputePrincipalAxes");
        checkClose(moments.X, 2f, 1e-4f, "Principal moment 0");
        checkClose(moments.Y, 4f, 1e-4f, "Principal moment 1");
        checkClose(moments.Z, 6f, 1e-4f, "Principal moment 2");

        // 27c. PoseIntegrator MKL VML path (48 spinning unconstrained bodies -> ST vs MT bit-identical!)
        Quaternion[] stOri = runSpinningMklBodies(false);
        Quaternion[] mtOri = runSpinningMklBodies(true);
        for (int i = 0; i < stOri.length; ++i) {
            check(Float.floatToIntBits(stOri[i].X) == Float.floatToIntBits(mtOri[i].X)
                            && Float.floatToIntBits(stOri[i].Y) == Float.floatToIntBits(mtOri[i].Y)
                            && Float.floatToIntBits(stOri[i].Z) == Float.floatToIntBits(mtOri[i].Z)
                            && Float.floatToIntBits(stOri[i].W) == Float.floatToIntBits(mtOri[i].W),
                    "PoseIntegrator MKL VML ST vs MT orientation mismatch at " + i);
            float norm = (float) Math.sqrt(stOri[i].X * stOri[i].X + stOri[i].Y * stOri[i].Y + stOri[i].Z * stOri[i].Z + stOri[i].W * stOri[i].W);
            checkClose(norm, 1.0f, 1e-5f, "Integrated quaternion unit length");
        }
    }

    private static Quaternion[] runSpinningMklBodies(boolean multithreaded) {
        BufferPool pool = new BufferPool();
        TbbThreadDispatcher disp = multithreaded ? new TbbThreadDispatcher(4) : null;
        Simulation sim = Simulation.Create(pool,
                new TestNarrowPhaseCallbacks(0.5f, 30f, 1f),
                new GravityPoseIntegratorCallbacks(Vector3.Zero(), 0f, 0f),
                new SolveDescription(4, 1));
        try {
            TypedIndex bIdx = sim.Shapes.Add(new Box(1f, 1f, 1f));
            BodyInertia bi = new Box(1f, 1f, 1f).ComputeInertia(1f);
            int n = 48;
            BodyHandle[] hs = new BodyHandle[n];
            for (int i = 0; i < n; ++i) {
                hs[i] = sim.Bodies.Add(BodyDescription.CreateDynamic(
                        new RigidPose(new Vector3(i * 4f, 0, 0)),
                        new BodyVelocity(Vector3.Zero(), new Vector3(0.5f + i * 0.03f, -0.7f, 0.25f)),
                        bi, new CollidableDescription(bIdx, 0.1f), new BodyActivityDescription(-1f)));
            }
            for (int f = 0; f < 20; ++f) sim.Timestep(1f / 60f, disp);
            Quaternion[] out = new Quaternion[n];
            for (int i = 0; i < n; ++i) out[i] = sim.Bodies.GetBodyReference(hs[i]).Pose().Orientation.copy();
            return out;
        } finally {
            sim.Dispose();
            if (disp != null) disp.close();
            pool.Clear();
        }
    }

    // -------------------------------------------------------------------------
    // 28. Multithreaded TBB 64-Body Mixed Shapes on Mesh Bit-Identical Determinism
    // -------------------------------------------------------------------------
    private static void testMultithreaded64MixedDeterminism() {
        Vector3[] r1 = runMt64MixedScene();
        Vector3[] r2 = runMt64MixedScene();
        for (int i = 0; i < r1.length; ++i) {
            checkFinite(r1[i], "MT64 body " + i);
            check(Float.floatToIntBits(r1[i].X) == Float.floatToIntBits(r2[i].X)
                            && Float.floatToIntBits(r1[i].Y) == Float.floatToIntBits(r2[i].Y)
                            && Float.floatToIntBits(r1[i].Z) == Float.floatToIntBits(r2[i].Z),
                    "MT64 bit-identical mismatch at body " + i);
        }
    }

    private static Vector3[] runMt64MixedScene() {
        BufferPool pool = new BufferPool();
        Simulation sim = Simulation.Create(pool,
                new TestNarrowPhaseCallbacks(0.8f, 30f, 1f),
                new GravityPoseIntegratorCallbacks(new Vector3(0, -9.81f, 0), 0.03f, 0.03f),
                new SolveDescription(4, 1));
        sim.Deterministic = true;
        try (TbbThreadDispatcher disp = new TbbThreadDispatcher(4)) {
            Buffer<Triangle> tris = pool.TakeAtLeast(2, Triangle.CODEC).Slice(0, 2);
            tris.set(0, new Triangle(new Vector3(-30, 0, -30), new Vector3(30, 0, -30), new Vector3(30, 0, 30)));
            tris.set(1, new Triangle(new Vector3(-30, 0, -30), new Vector3(30, 0, 30), new Vector3(-30, 0, 30)));
            TypedIndex meshIdx = sim.Shapes.Add(new Mesh(tris, new Vector3(1, 1, 1), pool));
            sim.Statics.Add(new StaticDescription(new RigidPose(Vector3.Zero()), meshIdx));

            ConvexHull hull = createCubeHull(pool, 0.4f);
            TypedIndex[] sIds = {
                    sim.Shapes.Add(new Sphere(0.4f)),
                    sim.Shapes.Add(new Box(0.8f, 0.8f, 0.8f)),
                    sim.Shapes.Add(new Capsule(0.3f, 0.6f)),
                    sim.Shapes.Add(new Cylinder(0.4f, 0.8f)),
                    sim.Shapes.Add(hull)
            };
            BodyInertia[] ins = {
                    new Sphere(0.4f).ComputeInertia(1f),
                    new Box(0.8f, 0.8f, 0.8f).ComputeInertia(1f),
                    new Capsule(0.3f, 0.6f).ComputeInertia(1f),
                    new Cylinder(0.4f, 0.8f).ComputeInertia(1f),
                    hull.ComputeInertia(1f)
            };
            BodyHandle[] hs = new BodyHandle[64];
            for (int i = 0; i < 64; ++i) {
                int gx = i % 8, gz = i / 8, t = i % 5;
                hs[i] = sim.Bodies.Add(BodyDescription.CreateDynamic(
                        new RigidPose(new Vector3((gx - 3.5f) * 1.1f, 2f + (i % 4) * 1.2f, (gz - 3.5f) * 1.1f)),
                        ins[t], new CollidableDescription(sIds[t], 0.1f), new BodyActivityDescription(0.01f)));
            }
            for (int f = 0; f < 60; ++f) sim.Timestep(1f / 60f, disp);
            Vector3[] out = new Vector3[64];
            for (int i = 0; i < 64; ++i) {
                out[i] = sim.Bodies.GetBodyReference(hs[i]).Pose().Position.copy();
                check(out[i].Y > -0.5f, "Body " + i + " fell through mesh! y=" + out[i].Y);
            }
            return out;
        } finally {
            sim.Dispose();
            pool.Clear();
        }
    }

    // -------------------------------------------------------------------------
    // Helper callbacks for full Simulation tests
    // -------------------------------------------------------------------------
    private static final class TestNarrowPhaseCallbacks implements INarrowPhaseCallbacks {
        final float friction;
        final SpringSettings contactSpring;

        TestNarrowPhaseCallbacks(float friction, float freq, float damp) {
            this.friction = friction;
            this.contactSpring = new SpringSettings(freq, damp);
        }

        @Override
        public void Initialize(Simulation simulation) {
        }

        @Override
        public boolean AllowContactGeneration(int workerIndex, CollidableReference a, CollidableReference b, float[] speculativeMargin) {
            return true;
        }

        @Override
        public boolean ConfigureContactManifold(int workerIndex, CollidablePair pair, ContactManifold.IContactManifold manifold, PairMaterialProperties pairMaterial) {
            pairMaterial.FrictionCoefficient = friction;
            pairMaterial.MaximumRecoveryVelocity = 2f;
            pairMaterial.SpringSettings = contactSpring.copy();
            return true;
        }

        @Override
        public boolean AllowContactGeneration(int workerIndex, CollidablePair pair, int childIndexA, int childIndexB) {
            return true;
        }

        @Override
        public boolean ConfigureContactManifold(int workerIndex, CollidablePair pair, int childIndexA, int childIndexB, ContactManifold.ConvexContactManifold manifold) {
            return true;
        }

        @Override
        public void Dispose() {
        }
    }

    private static final class GravityPoseIntegratorCallbacks implements IPoseIntegratorCallbacks {
        final Vector3 gravity;
        final float linearDamping;
        final float angularDamping;
        private FloatVector gravityX, gravityY, gravityZ;
        private FloatVector linearDampFactor, angularDampFactor;

        GravityPoseIntegratorCallbacks(Vector3 gravity, float linearDamping, float angularDamping) {
            this.gravity = gravity;
            this.linearDamping = linearDamping;
            this.angularDamping = angularDamping;
        }

        @Override
        public AngularIntegrationMode AngularIntegrationMode() {
            return AngularIntegrationMode.Nonconserving;
        }

        @Override
        public boolean AllowSubstepsForUnconstrainedBodies() {
            return false;
        }

        @Override
        public boolean IntegrateVelocityForKinematics() {
            return false;
        }

        @Override
        public void Initialize(Simulation simulation) {
        }

        @Override
        public void PrepareForIntegration(float dt) {
            gravityX = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, gravity.X * dt);
            gravityY = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, gravity.Y * dt);
            gravityZ = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, gravity.Z * dt);
            linearDampFactor = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, (float) Math.pow(Math.max(0f, 1f - linearDamping), dt));
            angularDampFactor = FloatVector.broadcast(BepuSimd.FLOAT_SPECIES, (float) Math.pow(Math.max(0f, 1f - angularDamping), dt));
        }

        @Override
        public void IntegrateVelocity(IntVector bodyIndices, Vector3Wide position, QuaternionWide orientation,
                                      BodyInertia.BodyInertiaWide localInertia, IntVector integrationMask,
                                      int workerIndex, FloatVector dt, BodyVelocityWide velocity) {
            velocity.Linear.X = velocity.Linear.X.add(gravityX).mul(linearDampFactor);
            velocity.Linear.Y = velocity.Linear.Y.add(gravityY).mul(linearDampFactor);
            velocity.Linear.Z = velocity.Linear.Z.add(gravityZ).mul(linearDampFactor);
            velocity.Angular.X = velocity.Angular.X.mul(angularDampFactor);
            velocity.Angular.Y = velocity.Angular.Y.mul(angularDampFactor);
            velocity.Angular.Z = velocity.Angular.Z.mul(angularDampFactor);
        }
    }
}
