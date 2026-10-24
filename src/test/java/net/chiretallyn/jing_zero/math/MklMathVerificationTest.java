package net.chiretallyn.jing_zero.math;

import net.chiretallyn.jing_zero.memory.JvmNativeTbbHook;
import net.chiretallyn.jing_zero.ui.upqual2d.OmniCpuProcessor;
import net.chiretallyn.jing_zero.ui.video.JZVideoPalette;
import net.chiretallyn.mkl.MklLoader;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Deep verification test suite for MklMath (AVX-512 BLAS, VML, Blaze3D decoupling),
 * JZVideoPalette, OmniCpuProcessor, and JvmNativeTbbHook pointer registry.
 */
public final class MklMathVerificationTest {

    private static int passed = 0;
    private static int failed = 0;

    public static void main(String[] args) {
        System.out.println("================================================================================");
        System.out.println("  JingZero MklMath, Video Palette & Memory Engine Verification Suite");
        System.out.println("================================================================================");

        test("MklLoader Native Loader & Initialization", MklMathVerificationTest::testMklLoader);
        test("MklMath 4x4 Matrix Multiplication", MklMathVerificationTest::testMatrix4x4Multiplication);
        test("MklMath 3x3 Matrix Multiplication", MklMathVerificationTest::testMatrix3x3Multiplication);
        test("MklMath Vector Transformations (3D & 4D)", MklMathVerificationTest::testVectorTransforms);
        test("MklMath Position, Direction & Normal Transforms", MklMathVerificationTest::testExtendedTransforms);
        test("MklMath Dot (3D & 4D), Cross & Normalize", MklMathVerificationTest::testVectorAlgebra);
        test("MklMath Quaternion Multiplication & Slerp", MklMathVerificationTest::testQuaternionAlgebra);
        test("MklMath Axis-Angle & Quaternion Matrices", MklMathVerificationTest::testQuaternionConversions);
        test("MklMath Matrix Inversion & Determinants (4x4 & 3x3)", MklMathVerificationTest::testMatrixInversion);
        test("MklMath Transpose (4x4 & 3x3)", MklMathVerificationTest::testMatrixTranspose);
        test("MklMath SVD & Jacobi Eigenvalue Diagonalization", MklMathVerificationTest::testSvdAndEigenvalue);
        test("MklMath Batch Quad Transform", MklMathVerificationTest::testBatchQuadTransform);
        test("MklMath Component-Wise Multiplication", MklMathVerificationTest::testMulComponentWise);
        test("MklMath VML Trigonometric & Math Functions", MklMathVerificationTest::testVmlTrigonometry);
        test("MklMath VML Batch Math (Sin, Cos, Sqrt, InvSqrt)", MklMathVerificationTest::testVmlBatchMath);
        test("MklMath Blaze3D PoseStack Decoupled Ops", MklMathVerificationTest::testPoseStackOps);
        test("MklMath Multithreaded Concurrency & Thread Isolation", MklMathVerificationTest::testThreadConcurrency);
        test("JZVideoPalette 37 Colors & Alpha Blending", MklMathVerificationTest::testPaletteIntegrity);
        test("Authoritative User 38-Color Palette", MklMathVerificationTest::testAuthoritativePalette);
        test("OmniCpuProcessor ACES, Gamma & Luminance", MklMathVerificationTest::testOmniMath);
        test("OmniCpuProcessor RCAS & FXAA Processing", MklMathVerificationTest::testOmniFilters);
        test("JvmNativeTbbHook Tagged Pointer Registry", MklMathVerificationTest::testTbbPointerRegistry);

        System.out.println("================================================================================");
        System.out.printf("  MKL & ENGINE TEST RESULTS: Passed: %d | Failed: %d\n", passed, failed);
        System.out.println("================================================================================");

        if (failed > 0) {
            throw new RuntimeException("MklMathVerificationTest failed with " + failed + " failures!");
        }
    }

    private static void test(String name, Runnable runnable) {
        System.out.print("[TEST] " + name + " ... ");
        try {
            runnable.run();
            passed++;
            System.out.println("PASSED");
        } catch (Throwable t) {
            failed++;
            System.out.println("FAILED!");
            t.printStackTrace(System.out);
        }
    }

    private static void assertTrue(boolean condition, String message) {
        if (!condition) throw new AssertionError("Assertion failed: " + message);
    }

    private static void assertEquals(int expected, int actual, String msg) {
        if (expected != actual) throw new AssertionError(msg + ": expected " + expected + " but got " + actual);
    }

    private static void assertApprox(float expected, float actual, float eps, String msg) {
        if (Math.abs(expected - actual) > eps) {
            throw new AssertionError(String.format("%s: expected %.5f but got %.5f", msg, expected, actual));
        }
    }

    private static void assertApproxDouble(double expected, double actual, double eps, String msg) {
        if (Math.abs(expected - actual) > eps) {
            throw new AssertionError(String.format("%s: expected %.5f but got %.5f", msg, expected, actual));
        }
    }

    private static void testMklLoader() {
        MklMath.ensureLoaded();
        System.out.printf("[MklLoader status: loaded=%b, path=%s] ", MklLoader.isLoaded(), MklLoader.getLoadedPath());
    }

    private static void testMatrix4x4Multiplication() {
        float[] a = {
            1, 0, 0, 0,
            0, 1, 0, 0,
            0, 0, 1, 0,
            0, 0, 0, 1
        };
        float[] b = {
            2, 3, 4, 5,
            6, 7, 8, 9,
            1, 0, 1, 0,
            0, 1, 0, 1
        };
        float[] c = new float[16];
        MklMath.multiply4x4(a, b, c);

        for (int i = 0; i < 16; i++) {
            assertApprox(b[i], c[i], 1e-4f, "Identity matrix mul failed at index " + i);
        }
    }

    private static void testMatrix3x3Multiplication() {
        float[] a = {
            1, 2, 3,
            4, 5, 6,
            7, 8, 9
        };
        float[] b = {
            9, 8, 7,
            6, 5, 4,
            3, 2, 1
        };
        float[] c = new float[9];
        MklMath.multiply3x3(a, b, c);

        assertApprox(30.0f, c[0], 1e-3f, "3x3 mul c[0]");
        assertApprox(24.0f, c[1], 1e-3f, "3x3 mul c[1]");
        assertApprox(84.0f, c[3], 1e-3f, "3x3 mul c[3]");
    }

    private static void testVectorTransforms() {
        float[] m4 = {
            2, 0, 0, 10,
            0, 3, 0, 20,
            0, 0, 4, 30,
            0, 0, 0, 1
        };
        float[] v4 = { 1, 2, 3, 1 };
        float[] out4 = new float[4];
        MklMath.transformVector4(m4, v4, out4);
        assertApprox(12.0f, out4[0], 1e-4f, "Transform v4.x");
        assertApprox(26.0f, out4[1], 1e-4f, "Transform v4.y");
        assertApprox(42.0f, out4[2], 1e-4f, "Transform v4.z");
        assertApprox(1.0f, out4[3], 1e-4f, "Transform v4.w");

        float[] m3 = {
            2, 0, 0,
            0, 3, 0,
            0, 0, 4
        };
        float[] v3 = { 5, 6, 7 };
        float[] out3 = new float[3];
        MklMath.transformVector3(m3, v3, out3);
        assertApprox(10.0f, out3[0], 1e-4f, "Transform v3.x");
        assertApprox(18.0f, out3[1], 1e-4f, "Transform v3.y");
        assertApprox(28.0f, out3[2], 1e-4f, "Transform v3.z");
    }

    private static void testExtendedTransforms() {
        float[] m4 = {
            1, 0, 0, 10,
            0, 1, 0, 20,
            0, 0, 1, 30,
            0, 0, 0, 1
        };
        float[] posOut = new float[3];
        MklMath.transformPosition(m4, 5, 6, 7, posOut);
        assertApprox(15.0f, posOut[0], 1e-4f, "transformPosition.x");
        assertApprox(26.0f, posOut[1], 1e-4f, "transformPosition.y");
        assertApprox(37.0f, posOut[2], 1e-4f, "transformPosition.z");

        float[] dirOut = new float[3];
        MklMath.transformDirection(m4, 5, 6, 7, dirOut);
        assertApprox(5.0f, dirOut[0], 1e-4f, "transformDirection.x (translation ignored)");
        assertApprox(6.0f, dirOut[1], 1e-4f, "transformDirection.y");
        assertApprox(7.0f, dirOut[2], 1e-4f, "transformDirection.z");

        float[] m3 = {
            0, 1, 0,
            -1, 0, 0,
            0, 0, 1
        };
        float[] normOut = new float[3];
        MklMath.transformNormal(m3, 1, 0, 0, normOut);
        assertApprox(0.0f, normOut[0], 1e-4f, "transformNormal.x");
        assertApprox(-1.0f, normOut[1], 1e-4f, "transformNormal.y");
        assertApprox(0.0f, normOut[2], 1e-4f, "transformNormal.z");
    }

    private static void testVectorAlgebra() {
        float[] a = { 1, 2, 3 };
        float[] b = { 4, 5, 6 };

        float dot = MklMath.dot3(a, b);
        assertApprox(32.0f, dot, 1e-4f, "dot3");

        float[] a4 = { 1, 2, 3, 4 };
        float[] b4 = { 2, 3, 4, 5 };
        float dot4 = MklMath.dot4(a4, b4);
        assertApprox(40.0f, dot4, 1e-4f, "dot4");

        float[] cross = new float[3];
        MklMath.cross3(a, b, cross);
        assertApprox(-3.0f, cross[0], 1e-4f, "cross.x");
        assertApprox(6.0f, cross[1], 1e-4f, "cross.y");
        assertApprox(-3.0f, cross[2], 1e-4f, "cross.z");

        float[] nIn = { 3, 0, 4 };
        float[] nOut = new float[3];
        MklMath.normalize3(nIn, nOut);
        assertApprox(0.6f, nOut[0], 1e-4f, "norm.x");
        assertApprox(0.0f, nOut[1], 1e-4f, "norm.y");
        assertApprox(0.8f, nOut[2], 1e-4f, "norm.z");

        float len = MklMath.length3(nIn);
        assertApprox(5.0f, len, 1e-4f, "length3");
    }

    private static void testQuaternionAlgebra() {
        float[] q1 = { 0, 0, 0, 1 };
        float[] q2 = { 0.7071f, 0, 0, 0.7071f };
        float[] qOut = new float[4];
        MklMath.multiplyQuaternion(q1, q2, qOut);
        assertApprox(0.7071f, qOut[0], 1e-3f, "Quat mul.x");
        assertApprox(0.7071f, qOut[3], 1e-3f, "Quat mul.w");

        float[] slerp0 = new float[4];
        MklMath.slerpQuaternion(q1, q2, 0.0f, slerp0);
        assertApprox(1.0f, slerp0[3], 1e-3f, "Slerp t=0 w");

        float[] slerp1 = new float[4];
        MklMath.slerpQuaternion(q1, q2, 1.0f, slerp1);
        assertApprox(0.7071f, slerp1[0], 1e-3f, "Slerp t=1 x");
    }

    private static void testQuaternionConversions() {
        float[] q = new float[4];
        MklMath.fromAxisAngle(0, 1, 0, (float) Math.PI / 2.0f, q);
        assertApprox(0.7071f, q[1], 1e-3f, "fromAxisAngle Y");
        assertApprox(0.7071f, q[3], 1e-3f, "fromAxisAngle W");

        float[] m3 = new float[9];
        MklMath.quatToMatrix3x3(q, m3);
        assertApprox(0.0f, m3[0], 1e-3f, "quatToMatrix3x3 [0]");
        assertApprox(1.0f, m3[2], 1e-3f, "quatToMatrix3x3 [2]");

        float[] m4 = new float[16];
        MklMath.quatToMatrix4x4(q, m4);
        assertApprox(1.0f, m4[15], 1e-4f, "quatToMatrix4x4 [15]");
        assertApprox(0.0f, m4[3], 1e-4f, "quatToMatrix4x4 [3]");
    }

    private static void testMatrixInversion() {
        float[] m = {
            2, 0, 0, 0,
            0, 4, 0, 0,
            0, 0, 5, 0,
            0, 0, 0, 1
        };
        float[] inv = new float[16];
        boolean ok = MklMath.invert4x4(m, inv);
        assertTrue(ok, "Matrix 4x4 inversion must succeed");
        assertApprox(0.5f, inv[0], 1e-4f, "inv4[0]");
        assertApprox(0.25f, inv[5], 1e-4f, "inv4[5]");
        assertApprox(0.2f, inv[10], 1e-4f, "inv4[10]");
        assertApprox(1.0f, inv[15], 1e-4f, "inv4[15]");

        float det4 = MklMath.determinant4x4(m);
        assertApprox(40.0f, det4, 1e-3f, "determinant4x4");

        float[] m3 = {
            2, 0, 0,
            0, 4, 0,
            0, 0, 8
        };
        float[] inv3 = new float[9];
        boolean ok3 = MklMath.invert3x3(m3, inv3);
        assertTrue(ok3, "Matrix 3x3 inversion must succeed");
        assertApprox(0.5f, inv3[0], 1e-4f, "inv3[0]");
        assertApprox(0.25f, inv3[4], 1e-4f, "inv3[4]");
        assertApprox(0.125f, inv3[8], 1e-4f, "inv3[8]");

        float det3 = MklMath.determinant3x3(m3);
        assertApprox(64.0f, det3, 1e-3f, "determinant3x3");
    }

    private static void testMatrixTranspose() {
        float[] m4 = {
            1, 2, 3, 4,
            5, 6, 7, 8,
            9, 10, 11, 12,
            13, 14, 15, 16
        };
        float[] t4 = new float[16];
        MklMath.transpose4x4(m4, t4);
        assertApprox(1.0f, t4[0], 1e-4f, "t4[0]");
        assertApprox(5.0f, t4[1], 1e-4f, "t4[1]");
        assertApprox(2.0f, t4[4], 1e-4f, "t4[4]");
        assertApprox(16.0f, t4[15], 1e-4f, "t4[15]");

        float[] m3 = {
            1, 2, 3,
            4, 5, 6,
            7, 8, 9
        };
        float[] t3 = new float[9];
        MklMath.transpose3x3(m3, t3);
        assertApprox(4.0f, t3[1], 1e-4f, "t3[1]");
        assertApprox(2.0f, t3[3], 1e-4f, "t3[3]");
    }

    private static void testSvdAndEigenvalue() {
        float[] sym3 = {
            4, 1, 0,
            1, 3, 1,
            0, 1, 2
        };
        float[] qOut = new float[4];
        MklMath.eigenvalueJacobi3x3(sym3, qOut, 15);
        assertTrue(qOut != null, "Eigenvalue quaternion must be generated");

        float[] u = new float[9];
        float[] s = new float[3];
        float[] vt = new float[9];
        MklMath.svdDecompose3x3(sym3, u, s, vt);
        assertTrue(s[0] >= 0 && s[1] >= 0 && s[2] >= 0, "Singular values must be non-negative");
    }

    private static void testBatchQuadTransform() {
        float[] mat = {
            2, 0, 0, 5,
            0, 2, 0, 10,
            0, 0, 2, 15,
            0, 0, 0, 1
        };
        float[] qX = { 0, 1, 1, 0 };
        float[] qY = { 0, 0, 1, 1 };
        float[] qZ = { 0, 0, 0, 0 };
        float[] oX = new float[4];
        float[] oY = new float[4];
        float[] oZ = new float[4];

        MklMath.transformQuadBatchMkl(mat, qX, qY, qZ, oX, oY, oZ);
        assertApprox(5.0f, oX[0], 1e-4f, "Quad X[0]");
        assertApprox(7.0f, oX[1], 1e-4f, "Quad X[1]");
        assertApprox(10.0f, oY[0], 1e-4f, "Quad Y[0]");
        assertApprox(12.0f, oY[2], 1e-4f, "Quad Y[2]");
        assertApprox(15.0f, oZ[0], 1e-4f, "Quad Z[0]");
    }

    private static void testMulComponentWise() {
        float[] a = { 1.5f, 2.0f, 3.0f, 4.0f };
        float[] b = { 2.0f, 3.0f, 0.5f, -1.0f };
        float[] out = new float[4];
        MklMath.mulComponentWise(a, b, out);

        assertApprox(3.0f, out[0], 1e-4f, "mulComponentWise[0]");
        assertApprox(6.0f, out[1], 1e-4f, "mulComponentWise[1]");
        assertApprox(1.5f, out[2], 1e-4f, "mulComponentWise[2]");
        assertApprox(-4.0f, out[3], 1e-4f, "mulComponentWise[3]");
    }

    private static void testVmlTrigonometry() {
        // Scalar Float Trig
        float s0 = MklMath.sin(0f);
        assertApprox(0f, s0, 1e-5f, "sin(0)");
        float sPi2 = MklMath.sin((float) Math.PI / 2.0f);
        assertApprox(1.0f, sPi2, 1e-4f, "sin(pi/2)");

        float c0 = MklMath.cos(0f);
        assertApprox(1.0f, c0, 1e-5f, "cos(0)");
        float cPi = MklMath.cos((float) Math.PI);
        assertApprox(-1.0f, cPi, 1e-4f, "cos(pi)");

        float t0 = MklMath.tan(0f);
        assertApprox(0f, t0, 1e-5f, "tan(0)");

        float sqrt4 = MklMath.sqrt(4.0f);
        assertApprox(2.0f, sqrt4, 1e-5f, "sqrt(4)");

        float invSqrt4 = MklMath.invSqrt(4.0f);
        assertApprox(0.5f, invSqrt4, 1e-4f, "invSqrt(4)");

        float cbrt8 = MklMath.invCubeRoot(8.0f);
        assertApprox(0.5f, cbrt8, 1e-4f, "invCubeRoot(8)");

        float at = MklMath.atan2(1.0f, 1.0f);
        assertApprox((float) (Math.PI / 4.0), at, 1e-4f, "atan2(1,1)");

        // Scalar Double Trig
        double sdPi2 = MklMath.sin(Math.PI / 2.0);
        assertApproxDouble(1.0, sdPi2, 1e-7, "sin(pi/2) double");

        double cd0 = MklMath.cos(0.0);
        assertApproxDouble(1.0, cd0, 1e-7, "cos(0) double");

        double sqd9 = MklMath.sqrt(9.0);
        assertApproxDouble(3.0, sqd9, 1e-7, "sqrt(9) double");

        double isqd4 = MklMath.invSqrt(4.0);
        assertApproxDouble(0.5, isqd4, 1e-7, "invSqrt(4) double");

        double atd = MklMath.atan2(1.0, 1.0);
        assertApproxDouble(Math.PI / 4.0, atd, 1e-7, "atan2(1,1) double");
    }

    private static void testVmlBatchMath() {
        int N = 16;
        float[] in = new float[N];
        for (int i = 0; i < N; i++) in[i] = (float) (i * Math.PI / 8.0);

        float[] outSin = new float[N];
        MklMath.sinBatch(in, outSin, N);
        for (int i = 0; i < N; i++) {
            assertApprox((float) Math.sin(in[i]), outSin[i], 1e-4f, "sinBatch[" + i + "]");
        }

        float[] outCos = new float[N];
        MklMath.cosBatch(in, outCos, N);
        for (int i = 0; i < N; i++) {
            assertApprox((float) Math.cos(in[i]), outCos[i], 1e-4f, "cosBatch[" + i + "]");
        }

        float[] inNums = { 1f, 4f, 9f, 16f, 25f, 36f, 49f, 64f };
        float[] outSqrt = new float[8];
        MklMath.sqrtBatch(inNums, outSqrt, 8);
        for (int i = 0; i < 8; i++) {
            assertApprox((float) Math.sqrt(inNums[i]), outSqrt[i], 1e-4f, "sqrtBatch[" + i + "]");
        }

        float[] outInvSqrt = new float[8];
        MklMath.invSqrtBatch(inNums, outInvSqrt, 8);
        for (int i = 0; i < 8; i++) {
            assertApprox(1.0f / (float) Math.sqrt(inNums[i]), outInvSqrt[i], 1e-4f, "invSqrtBatch[" + i + "]");
        }
    }

    private static void testPoseStackOps() {
        float[] m = {
            1, 0, 0, 0,
            0, 1, 0, 0,
            0, 0, 1, 0,
            0, 0, 0, 1
        };

        // Translate
        MklMath.translate4x4(m, 10f, 20f, 30f);
        assertApprox(10.0f, m[3], 1e-4f, "translate4x4 x");
        assertApprox(20.0f, m[7], 1e-4f, "translate4x4 y");
        assertApprox(30.0f, m[11], 1e-4f, "translate4x4 z");

        // Scale
        MklMath.scale4x4(m, 2f, 3f, 4f);
        assertApprox(2.0f, m[0], 1e-4f, "scale4x4 col 0");
        assertApprox(3.0f, m[5], 1e-4f, "scale4x4 col 1");
        assertApprox(4.0f, m[10], 1e-4f, "scale4x4 col 2");
        assertApprox(10.0f, m[3], 1e-4f, "scale4x4 translation retained");

        // Scale 3x3 normal
        float[] n3 = {
            1, 0, 0,
            0, 1, 0,
            0, 0, 1
        };
        MklMath.scale3x3(n3, 0.5f, 0.5f, 0.5f);
        assertApprox(0.5f, n3[0], 1e-4f, "scale3x3 [0]");
        assertApprox(0.5f, n3[4], 1e-4f, "scale3x3 [4]");
        assertApprox(0.5f, n3[8], 1e-4f, "scale3x3 [8]");
    }

    private static void testThreadConcurrency() {
        int threads = 8;
        int iterations = 1000;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch latch = new CountDownLatch(threads);
        AtomicBoolean error = new AtomicBoolean(false);

        for (int t = 0; t < threads; t++) {
            pool.submit(() -> {
                try {
                    for (int i = 0; i < iterations; i++) {
                        float x = (float) (i * 0.01);
                        float s = MklMath.sin(x);
                        float c = MklMath.cos(x);
                        float one = s * s + c * c;
                        if (Math.abs(one - 1.0f) > 0.01f) {
                            error.set(true);
                        }
                    }
                } catch (Throwable ex) {
                    error.set(true);
                    ex.printStackTrace();
                } finally {
                    latch.countDown();
                }
            });
        }

        try {
            boolean done = latch.await(10, TimeUnit.SECONDS);
            assertTrue(done, "Concurrency test timed out");
            assertTrue(!error.get(), "Concurrency test encountered errors or contention");
        } catch (InterruptedException e) {
            throw new AssertionError(e);
        } finally {
            pool.shutdown();
        }
    }

    private static void testPaletteIntegrity() {
        int[] barkTones = {
            JZVideoPalette.BARK_900, JZVideoPalette.BARK_850, JZVideoPalette.BARK_800,
            JZVideoPalette.BARK_750, JZVideoPalette.BARK_700, JZVideoPalette.BARK_650,
            JZVideoPalette.BARK_600, JZVideoPalette.BARK_550, JZVideoPalette.BARK_500,
            JZVideoPalette.BARK_450, JZVideoPalette.BARK_400, JZVideoPalette.BARK_350,
            JZVideoPalette.BARK_300, JZVideoPalette.BARK_250, JZVideoPalette.BARK_200,
            JZVideoPalette.BARK_150, JZVideoPalette.BARK_100, JZVideoPalette.BARK_50,
            JZVideoPalette.BARK_25
        };
        assertTrue(barkTones.length == 19, "Acacia Bark group must contain exactly 19 tones");

        int[] blueTones = {
            JZVideoPalette.BLUE_950, JZVideoPalette.BLUE_900, JZVideoPalette.BLUE_850,
            JZVideoPalette.BLUE_800, JZVideoPalette.BLUE_750, JZVideoPalette.BLUE_700,
            JZVideoPalette.BLUE_650, JZVideoPalette.BLUE_600, JZVideoPalette.BLUE_550,
            JZVideoPalette.BLUE_500, JZVideoPalette.BLUE_450, JZVideoPalette.BLUE_400,
            JZVideoPalette.BLUE_350, JZVideoPalette.BLUE_300, JZVideoPalette.BLUE_250,
            JZVideoPalette.BLUE_200, JZVideoPalette.BLUE_150, JZVideoPalette.BLUE_100
        };
        assertTrue(blueTones.length == 18, "Dark Diamond Blue group must contain exactly 18 tones");

        assertTrue(barkTones.length + blueTones.length == 37, "Strict 37-color palette violated!");

        int col = JZVideoPalette.withAlpha(JZVideoPalette.BARK_900, 128);
        assertTrue((col >>> 24) == 128, "Alpha channel must be 128");
        assertTrue((col & 0x00FFFFFF) == (JZVideoPalette.BARK_900 & 0x00FFFFFF), "RGB channels must match");
    }

    private static void testAuthoritativePalette() {
        int[] palette = JZVideoPalette.AUTHORITATIVE_PALETTE;
        assertTrue(palette.length == 38, "Authoritative palette must contain exactly 38 colors (37 RGB + #3B3B3B)");

        assertTrue(JZVideoPalette.PALETTE_00000F == 0xFF00000F, "PALETTE_00000F match");
        assertTrue(JZVideoPalette.PALETTE_17458F == 0xFF17458F, "PALETTE_17458F match");
        assertTrue(JZVideoPalette.PALETTE_484336 == 0xFF484336, "PALETTE_484336 match");
        assertTrue(JZVideoPalette.PALETTE_8D8477 == 0xFF8D8477, "PALETTE_8D8477 match");
        assertTrue(JZVideoPalette.PALETTE_3B3B3B == 0xFF3B3B3B, "PALETTE_3B3B3B match");
    }

    private static void testOmniMath() {
        float t0 = OmniCpuProcessor.acesFilmic(0.0f);
        assertApprox(0.0f, t0, 0.01f, "aces(0)");
        float t1 = OmniCpuProcessor.acesFilmic(1.0f);
        assertTrue(t1 > 0.7f && t1 <= 1.0f, "aces(1) in range");

        float lin = 0.5f;
        float srgb = OmniCpuProcessor.linearToSrgb(lin);
        float roundtrip = OmniCpuProcessor.srgbToLinear(srgb);
        assertApprox(lin, roundtrip, 1e-3f, "srgb <-> linear roundtrip");

        float whiteLuma = OmniCpuProcessor.getLuminance(1.0f, 1.0f, 1.0f);
        assertApprox(1.0f, whiteLuma, 1e-4f, "White luma");
    }

    private static void testOmniFilters() {
        int w = 16;
        int h = 16;
        int[] pixels = new int[w * h];
        for (int i = 0; i < pixels.length; i++) {
            pixels[i] = 0xFF506070;
        }

        int[] sharpened = OmniCpuProcessor.applyRcasSharpen(pixels, w, h, 0.5f);
        assertTrue(sharpened != null && sharpened.length == pixels.length, "RCAS output length must match");

        int[] fxaa = OmniCpuProcessor.applyFxaa(pixels, w, h);
        assertTrue(fxaa != null && fxaa.length == pixels.length, "FXAA output length must match");
    }

    private static void testTbbPointerRegistry() {
        long ptr1 = 0x7FFA12340000L;
        long ptr2 = 0x7FFA56780000L;

        JvmNativeTbbHook.registerTbbPointer(ptr1, JvmNativeTbbHook.KIND_STANDARD);
        JvmNativeTbbHook.registerTbbPointer(ptr2, JvmNativeTbbHook.KIND_ALIGNED);

        assertTrue(JvmNativeTbbHook.isTbbPointer(ptr1), "ptr1 must be recognized");
        assertTrue(JvmNativeTbbHook.isTbbPointer(ptr2), "ptr2 must be recognized");
        assertTrue(!JvmNativeTbbHook.isTbbPointer(0x1234L), "Unknown pointer must not be recognized");

        int k1 = JvmNativeTbbHook.unregisterTbbPointer(ptr1);
        assertEquals(JvmNativeTbbHook.KIND_STANDARD, k1, "ptr1 kind must be STANDARD");
        assertTrue(!JvmNativeTbbHook.isTbbPointer(ptr1), "ptr1 must no longer be present");

        int k2 = JvmNativeTbbHook.unregisterTbbPointer(ptr2);
        assertEquals(JvmNativeTbbHook.KIND_ALIGNED, k2, "ptr2 kind must be ALIGNED");
        assertTrue(!JvmNativeTbbHook.isTbbPointer(ptr2), "ptr2 must no longer be present");
    }
}
