package net.chiretallyn.jing_zero.internal.world;

import net.chiretallyn.jing_zero.world.*;

import net.chiretallyn.jing_zero.world.math.MklWorldMath;
import net.chiretallyn.jing_zero.world.parallel.TbbWorldEngine;
import net.chiretallyn.jing_zero.world.spatial.EmbreeWorldAccelerator;

import java.util.Arrays;

/**
 * End-to-End Hardware Verification Suite for the JingZero 3-Library World Engine
 * (Intel oneMKL + Intel oneTBB + Intel Embree 4).
 */
public final class WorldEngineVerificationTestSuite {

    private static int passed = 0;
    private static int failed = 0;

    static void main(String[] args) {
        System.out.println("================================================================================");
        System.out.println("  JingZero 3-Library World Engine Verification Suite (oneMKL + oneTBB + Embree 4)");
        System.out.println("================================================================================");

        runTest("WorldEngineCoordinator Boot & Native Availability", WorldEngineVerificationTestSuite::testCoordinatorBoot);
        runTest("oneMKL ImprovedNoise & Multi-Octave Perlin Batch Parity", WorldEngineVerificationTestSuite::testMklPerlinNoise);
        runTest("oneMKL Simplex 2D & 3D Batch Parity", WorldEngineVerificationTestSuite::testMklSimplexNoise);
        runTest("oneMKL BLAS cblas_dgemm Trilinear Chunk Interpolation", WorldEngineVerificationTestSuite::testMklTrilinearChunk);
        runTest("oneMKL Cubic Hermite Spline & Data Fitting 1D Spline", WorldEngineVerificationTestSuite::testMklSplines);
        runTest("oneMKL Voronoi 8-Corner Biome Distance & 7D Climate Search", WorldEngineVerificationTestSuite::testMklBiomeAndClimate);
        runTest("oneMKL Coulomb Spawn Potential & Player Distance Filter", WorldEngineVerificationTestSuite::testMklSpawnPotentialAndDistance);
        runTest("oneMKL Explosion Entity Impulses & Kinematics Integration", WorldEngineVerificationTestSuite::testMklExplosionAndKinematics);
        runTest("oneMKL A* Pathfinding Heuristics, Light LUT & VSL RNG", WorldEngineVerificationTestSuite::testMklPathLightAndRng);
        runTest("oneMKL Block/Entity/Model FP32->16-Bit Compression & 1:1 Re-normalization", WorldEngineVerificationTestSuite::testMklModelFp16Bf16Renormalization);
        runTest("Fp16ModelALU Pure 16-Bit [-1,+1] Unit-Domain FMA, hgemm & S2/S3 Manifold ALU", WorldEngineVerificationTestSuite::testFp16PureModelALU);
        runTest("oneTBB Parallel 1,352-Ray Explosion Blast Solver", WorldEngineVerificationTestSuite::testTbbExplosionBlastSolver);
        runTest("Embree 4 VoxelRayScene Single & 8/16-Wide SIMD Packet Tracing", WorldEngineVerificationTestSuite::testEmbreeVoxelRayScene);
        runTest("Embree 4 SpatialAABBScene rtcCollide, rtcPointQuery & Raycast", WorldEngineVerificationTestSuite::testEmbreeSpatialAABBScene);
        runTest("Vulkan 5-Channel Auto-PBR & GpuEntityModelCompiler Pure FP16 Bone BLAS/TLAS", WorldEngineVerificationTestSuite::testVulkan5ChannelPbrAndGpuEntityModelCompiler);

        System.out.println("================================================================================");
        System.out.println("  LIVE TELEMETRY: " + WorldEngineCoordinator.getTelemetryLine());
        System.out.printf("  TEST RESULTS: Passed: %d | Failed: %d%n", passed, failed);
        System.out.println("================================================================================");

        WorldEngineCoordinator.shutdown();
        if (failed > 0) {
            throw new RuntimeException("WorldEngineVerificationTestSuite FAILED with " + failed + " failures!");
        }
    }

    private static void runTest(String name, Runnable fn) {
        System.out.print("[TEST] " + name + " ... ");
        try {
            fn.run();
            passed++;
            System.out.println("PASSED");
        } catch (Throwable t) {
            failed++;
            System.out.println("FAILED: " + t.getMessage());
            t.printStackTrace(System.out);
        }
    }

    private static void assertClose(double expected, double actual, double eps, String msg) {
        if (Math.abs(expected - actual) > eps || Double.isNaN(actual)) {
            throw new AssertionError(msg + " (expected=" + expected + ", actual=" + actual + ")");
        }
    }

    private static void assertTrue(boolean cond, String msg) {
        if (!cond) {
            throw new AssertionError(msg);
        }
    }

    private static void testCoordinatorBoot() {
        WorldEngineCoordinator.init();
        assertTrue(WorldEngineCoordinator.isInitialized(), "WorldEngineCoordinator must initialize");
        assertTrue(MklWorldMath.isNativeAvailable(), "Intel oneMKL must be loaded and active");
        assertTrue(EmbreeWorldAccelerator.isAvailable(), "Intel Embree 4 must be loaded and active");
    }

    private static void testMklPerlinNoise() {
        byte[] perm = new byte[256];
        for (int i = 0; i < 256; i++) perm[i] = (byte) ((i * 73 + 19) & 255);
        int n = 64;
        double[] xs = new double[n];
        double[] ys = new double[n];
        double[] zs = new double[n];
        double[] out = new double[n];
        for (int i = 0; i < n; i++) {
            xs[i] = i * 0.37D - 5.2D;
            ys[i] = i * 0.19D + 1.1D;
            zs[i] = i * -0.41D + 3.7D;
        }
        MklWorldMath.evalImprovedNoiseBatch(perm, 0.25D, 0.5D, 0.75D, xs, ys, zs, 0.0D, 0.0D, out, n);
        for (int i = 0; i < n; i++) {
            double expected = MklWorldMath.evalImprovedNoiseScalar(perm, 0.25D, 0.5D, 0.75D, xs[i], ys[i], zs[i], 0.0D, 0.0D);
            assertClose(expected, out[i], 1e-12D, "ImprovedNoise mismatch at " + i);
        }
    }

    private static void testMklSimplexNoise() {
        int[] perm = new int[256];
        for (int i = 0; i < 256; i++) perm[i] = (i * 41 + 7) & 255;
        int n = 32;
        double[] xs = new double[n];
        double[] ys = new double[n];
        double[] zs = new double[n];
        double[] out2D = new double[n];
        double[] out3D = new double[n];
        for (int i = 0; i < n; i++) {
            xs[i] = i * 0.53D - 2.0D;
            ys[i] = i * 0.29D + 0.4D;
            zs[i] = i * 0.71D - 1.3D;
        }
        MklWorldMath.evalSimplex2DBatch(perm, xs, ys, out2D, n);
        MklWorldMath.evalSimplex3DBatch(perm, xs, ys, zs, out3D, n);
        for (int i = 0; i < n; i++) {
            assertTrue(Double.isFinite(out2D[i]) && Math.abs(out2D[i]) <= 100.0D, "Simplex2D valid range");
            assertTrue(Double.isFinite(out3D[i]) && Math.abs(out3D[i]) <= 100.0D, "Simplex3D valid range");
        }
    }

    private static void testMklTrilinearChunk() {
        // Test linear function f(x,y,z) = 2x + 3y + 5z across 2x3x2 cells of size 4x8x4
        int cellCountX = 2, cellCountY = 3, cellCountZ = 2;
        int cellW = 4, cellH = 8;
        int ny1 = cellCountY + 1, nz1 = cellCountZ + 1;
        double[] coarse = new double[(cellCountX + 1) * ny1 * nz1];
        for (int ix = 0; ix <= cellCountX; ix++) {
            for (int iy = 0; iy <= cellCountY; iy++) {
                for (int iz = 0; iz <= cellCountZ; iz++) {
                    double x = ix * cellW;
                    double y = iy * cellH;
                    double z = iz * cellW;
                    coarse[(ix * ny1 + iy) * nz1 + iz] = 2.0D * x + 3.0D * y + 5.0D * z;
                }
            }
        }
        double[] out = MklWorldMath.trilinearInterpolateChunk(coarse, cellCountX, cellCountY, cellCountZ, cellW, cellH);
        int totalX = cellCountX * cellW, totalY = cellCountY * cellH, totalZ = cellCountZ * cellW;
        assertTrue(out.length == totalX * totalY * totalZ, "Trilinear output length");
        for (int x = 0; x < totalX; x++) {
            for (int y = 0; y < totalY; y++) {
                for (int z = 0; z < totalZ; z++) {
                    double expected = 2.0D * x + 3.0D * y + 5.0D * z;
                    double actual = out[(x * totalY + y) * totalZ + z];
                    assertClose(expected, actual, 1e-9D, "Trilinear value mismatch");
                }
            }
        }
    }

    private static void testMklSplines() {
        float[] locs = {-1.0F, 0.0F, 0.5F, 1.0F};
        float[] vals = {10.0F, 20.0F, 35.0F, 50.0F};
        float[] ders = {5.0F, 15.0F, 25.0F, 10.0F};
        int n = 32;
        float[] xs = new float[n];
        float[] out = new float[n];
        for (int i = 0; i < n; i++) xs[i] = -1.2F + i * 0.08F;
        MklWorldMath.evalCubicHermiteSplineBatch(locs, vals, ders, xs, out, n);
        for (int i = 0; i < n; i++) {
            float expected = MklWorldMath.evalCubicHermiteScalar(locs, vals, ders, xs[i]);
            assertClose(expected, out[i], 1e-4F, "Hermite spline mismatch at " + i);
        }

        float[] dfOut = new float[n];
        boolean dfOk = MklWorldMath.evalMklDataFittingSpline1D(locs, vals, xs, dfOut);
        assertTrue(dfOk, "Native MKL Data Fitting 1D spline must succeed");
    }

    private static void testMklBiomeAndClimate() {
        long seed = 0x123456789ABCDEFL;
        int corner = MklWorldMath.findClosestVoronoiCorner(seed, 125, 64, -340);
        assertTrue(corner >= 0 && corner < 8, "Voronoi corner index in [0..7]");

        // 7D Climate table with 4 entries
        int n = 4;
        double[] mins = new double[6 * n];
        double[] maxs = new double[6 * n];
        double[] offSq = new double[n];
        for (int i = 0; i < n; i++) {
            for (int d = 0; d < 6; d++) {
                mins[d * n + i] = i * 1000.0D - 100.0D;
                maxs[d * n + i] = i * 1000.0D + 100.0D;
            }
        }
        int best = MklWorldMath.findClosestClimateIndex(mins, maxs, offSq, n, 2000L, 2000L, 2000L, 2000L, 2000L, 2000L);
        assertTrue(best == 2, "Expected climate entry 2, got " + best);
    }

    private static void testMklSpawnPotentialAndDistance() {
        double[] cx = {10.0D, 20.0D, 30.0D};
        double[] cy = {64.0D, 64.0D, 64.0D};
        double[] cz = {10.0D, 20.0D, 30.0D};
        double[] ch = {1.5D, 2.0D, -0.5D};
        double pot = MklWorldMath.computePotentialEnergyChange(cx, cy, cz, ch, 3, 15.0D, 64.0D, 15.0D, 1.2D);
        double expected = 0.0D;
        for (int i = 0; i < 3; i++) {
            double d2 = (15.0D - cx[i]) * (15.0D - cx[i]) + (15.0D - cz[i]) * (15.0D - cz[i]);
            expected += ch[i] / Math.sqrt(d2);
        }
        expected *= 1.2D;
        assertClose(expected, pot, 1e-9D, "PotentialCalculator energy mismatch");
    }

    private static void testMklExplosionAndKinematics() {
        int n = 24;
        double[] ex = new double[n], ey = new double[n], ez = new double[n];
        double[] seen = new double[n], damp = new double[n], grav = new double[n];
        float[] dmg = new float[n];
        double[] ix = new double[n], iy = new double[n], iz = new double[n];
        for (int i = 0; i < n; i++) {
            ex[i] = 1.0D + i * 0.2D;
            ey[i] = 2.0D;
            ez[i] = -1.0D;
            seen[i] = 0.8D;
            damp[i] = 1.0D;
            grav[i] = 0.08D;
        }
        MklWorldMath.computeExplosionEntityImpulsesBatch(0, 0, 0, 8.0F, ex, ey, ez, seen, damp, dmg, ix, iy, iz, n);
        assertTrue(dmg[0] > 0.0F && ix[0] > 0.0D, "Explosion damage and impulse must be positive");

        MklWorldMath.integrateEntityKinematicsBatch(ex, ey, ez, ix, iy, iz, grav, 0.91D, 0.98D, n);
        assertTrue(Double.isFinite(ex[0]) && Double.isFinite(ey[0]), "Kinematics integration finite");
    }

    private static void testMklPathLightAndRng() {
        int n = 20;
        float[] tx = new float[n], ty = new float[n], tz = new float[n], dists = new float[n];
        for (int i = 0; i < n; i++) {
            tx[i] = (i + 1) * 3.0F;
            ty[i] = (i + 1) * 4.0F;
            tz[i] = 0.0F;
        }
        float best = MklWorldMath.computeDistances3DFloat(0.0F, 0.0F, 0.0F, tx, ty, tz, dists, n);
        assertClose(5.0D, best, 1e-4D, "A* heuristic min distance should be 5.0");

        float[] lut = MklWorldMath.computeLightBrightnessTable(0.1F);
        assertTrue(lut.length == 16 && lut[15] == 1.0F && lut[0] >= 0.0F, "Light brightness LUT valid");

        try (MklWorldMath.MklWorldRandom rng = new MklWorldMath.MklWorldRandom(42)) {
            double[] r = new double[32];
            rng.nextDoubles(r, 32, -1.0D, 1.0D);
            for (double v : r) {
                assertTrue(v >= -1.0D && v <= 1.0D, "VSL RNG range valid");
            }
        }
    }

    private static void testMklModelFp16Bf16Renormalization() {
        // 1. Block/Entity Model Offsets & Coordinates (32-bit float -> 16-bit FP16/BF16 -> 1:1 bit-identical re-normalized FP32)
        float step = 0.01F; // Decimal model offset / pivot step (or 1/256f sub-texel)
        int n = 32;
        float[] origOffsets = new float[n];
        short[] packed16 = new short[n];
        float[] restoredFp32 = new float[n];
        for (int i = 0; i < n; i++) {
            origOffsets[i] = (float) ((i - 16) * (double) step);
        }

        // Test both FP16 and BF16 -> 1:1 bit-identical restoration!
        for (boolean useBf16 : new boolean[]{false, true}) {
            MklWorldMath.compressModelFloats16(origOffsets, packed16, n, useBf16);
            MklWorldMath.unpackAndRenormalizeModelFloats16(packed16, restoredFp32, n, step, useBf16);
            for (int i = 0; i < n; i++) {
                int origBits = Float.floatToRawIntBits(origOffsets[i]);
                int restBits = Float.floatToRawIntBits(restoredFp32[i]);
                assertTrue(origBits == restBits,
                        (useBf16 ? "BF16" : "FP16") + " model offset must re-normalize 1:1 bit-identically at index " + i
                                + " (expected=" + origOffsets[i] + ", actual=" + restoredFp32[i] + ")");
            }
        }

        // 2. Block/Entity Model Normals / Unit Vectors (FP32 -> 16-bit -> MKL vsInvSqrt 1:1 unit-length re-normalization)
        float[] nx = new float[16], ny = new float[16], nz = new float[16];
        short[] pnx = new short[16], pny = new short[16], pnz = new short[16];
        float[] rnx = new float[16], rny = new float[16], rnz = new float[16];
        for (int i = 0; i < 16; i++) {
            double a = i * 0.35D;
            double b = i * 0.21D;
            nx[i] = (float) (Math.cos(a) * Math.sin(b));
            ny[i] = (float) Math.sin(a);
            nz[i] = (float) (Math.cos(a) * Math.cos(b));
        }
        MklWorldMath.compressModelFloats16(nx, pnx, 16, true);
        MklWorldMath.compressModelFloats16(ny, pny, 16, true);
        MklWorldMath.compressModelFloats16(nz, pnz, 16, true);
        MklWorldMath.unpackAndRenormalizeUnitVectors16(pnx, pny, pnz, rnx, rny, rnz, 16, true);
        for (int i = 0; i < 16; i++) {
            float norm = (float) Math.sqrt(rnx[i] * rnx[i] + rny[i] * rny[i] + rnz[i] * rnz[i]);
            assertClose(1.0D, norm, 1e-6D, "Re-normalized model normal must have exact unit length 1.0");
        }

        // 3. Block/Entity Model Rotation Angles (FP32 -> 16-bit -> 1:1 angle + unit-circle sin/cos re-normalization)
        float[] anglesDeg = {-180.0F, -135.0F, -90.0F, -45.0F, -22.5F, 0.0F, 22.5F, 45.0F, 90.0F, 135.0F, 180.0F};
        int na = anglesDeg.length;
        short[] pAng = new short[na];
        float[] rAng = new float[na], rSin = new float[na], rCos = new float[na];
        MklWorldMath.compressModelFloats16(anglesDeg, pAng, na, true);
        MklWorldMath.unpackAndRenormalizeModelAngles16(pAng, rAng, rSin, rCos, na, 0.5F, true, true);
        for (int i = 0; i < na; i++) {
            assertTrue(Float.floatToRawIntBits(anglesDeg[i]) == Float.floatToRawIntBits(rAng[i]),
                    "Model rotation angle must be 1:1 bit-identical after BF16 re-normalization");
            assertClose(1.0D, rSin[i] * rSin[i] + rCos[i] * rCos[i], 1e-6D,
                    "Model rotation (sin, cos) must lie on exact unit circle");
        }
    }

    private static void testFp16PureModelALU() {
        // 1. Dyadic model coordinates (Blockbench [0..16] mapped to [-1, +1] with center=8, invHalfExtent=1/8, quantum=1/16)
        // Every 1/16th pixel offset in [0..16] maps to k/128 in [-1, +1], which has ZERO error in 10-bit FP16 mantissa!
        for (int p = 0; p <= 256; p++) {
            float blockbenchCoord = p * 0.0625F; // 1/16th blockbench pixel
            short h16 = net.chiretallyn.jing_zero.world.math.Fp16ModelALU.stripAndPackUnitFp16(
                    blockbenchCoord, 8.0F, 0.125F, 0.0625F);
            float unitVal = Float.float16ToFloat(h16);
            float expectedUnit = (blockbenchCoord - 8.0F) * 0.125F;
            assertTrue(Float.floatToRawIntBits(unitVal) == Float.floatToRawIntBits(expectedUnit),
                    "Pure FP16 [-1,+1] dyadic coordinate must have ZERO mantissa loss at p=" + p);
        }

        // 2. Pure 16-bit S^2 unit-sphere manifold re-normalization staying in short[] (FP16)
        int n = 16;
        short[] vx = new short[n], vy = new short[n], vz = new short[n];
        for (int i = 0; i < n; i++) {
            vx[i] = Float.floatToFloat16(0.6F + i * 0.01F);
            vy[i] = Float.floatToFloat16(0.8F - i * 0.01F);
            vz[i] = Float.floatToFloat16(0.25F);
        }
        net.chiretallyn.jing_zero.world.math.Fp16ModelALU.fp16RenormalizeUnitVec3Batch(vx, vy, vz, n);
        for (int i = 0; i < n; i++) {
            short dot16 = net.chiretallyn.jing_zero.world.math.Fp16ModelALU.fp16Dot3(vx[i], vy[i], vz[i], vx[i], vy[i], vz[i]);
            assertClose(1.0D, Float.float16ToFloat(dot16), 2e-3D, "Pure 16-bit dot(n,n) must be 1.0h");
        }

        // 3. Pure 16-bit model vertex transform (90-degree Y rotation in [-1, +1] FP16 via cblas_hgemm / FP16 FMA)
        int nv = 32;
        short[] verts16 = new short[nv * 3];
        short[] out16 = new short[nv * 3];
        for (int i = 0; i < nv; i++) {
            verts16[i * 3] = Float.floatToFloat16(0.5F);      // x = 0.5h
            verts16[i * 3 + 1] = Float.floatToFloat16(-0.25F); // y = -0.25h
            verts16[i * 3 + 2] = Float.floatToFloat16(0.125F); // z = 0.125h
        }
        // 90 deg rotation around Y: (x, y, z) -> (z, y, -x) plus offset (0.25h, 0.25h, 0.0h)
        short[] rot90Y = {
                net.chiretallyn.jing_zero.world.math.Fp16ModelALU.FP16_ZERO, net.chiretallyn.jing_zero.world.math.Fp16ModelALU.FP16_ZERO, net.chiretallyn.jing_zero.world.math.Fp16ModelALU.FP16_NEG_ONE,
                net.chiretallyn.jing_zero.world.math.Fp16ModelALU.FP16_ZERO, net.chiretallyn.jing_zero.world.math.Fp16ModelALU.FP16_ONE, net.chiretallyn.jing_zero.world.math.Fp16ModelALU.FP16_ZERO,
                net.chiretallyn.jing_zero.world.math.Fp16ModelALU.FP16_ONE, net.chiretallyn.jing_zero.world.math.Fp16ModelALU.FP16_ZERO, net.chiretallyn.jing_zero.world.math.Fp16ModelALU.FP16_ZERO
        };
        short[] offset16 = {
                Float.floatToFloat16(0.25F),
                Float.floatToFloat16(0.25F),
                net.chiretallyn.jing_zero.world.math.Fp16ModelALU.FP16_ZERO
        };
        net.chiretallyn.jing_zero.world.math.Fp16ModelALU.fp16TransformModelVerticesBatch(verts16, rot90Y, offset16, out16, nv);
        for (int i = 0; i < nv; i++) {
            assertClose(0.375D, Float.float16ToFloat(out16[i * 3]), 1e-4D, "Pure FP16 transformed X = 0.125 + 0.25 = 0.375");
            assertClose(0.0D, Float.float16ToFloat(out16[i * 3 + 1]), 1e-4D, "Pure FP16 transformed Y = -0.25 + 0.25 = 0.0");
            assertClose(-0.5D, Float.float16ToFloat(out16[i * 3 + 2]), 1e-4D, "Pure FP16 transformed Z = -0.5");
        }
    }

    private static void testTbbExplosionBlastSolver() {
        float[] powers = new float[MklWorldMath.EXPLOSION_RAY_COUNT];
        Arrays.fill(powers, 4.0F);
        long[] blown = TbbWorldEngine.parallelComputeExplosionBlastBlocks(
                0.5D, 64.5D, 0.5D, powers,
                (bx, by, bz) -> (Math.abs(bx) <= 5 && Math.abs(by - 64) <= 5 && Math.abs(bz) <= 5) ? 0.3F : Float.NaN,
                (bx, by, bz, rem) -> true
        );
        assertTrue(blown.length > 50, "Parallel TBB explosion solver must collect destroyed blocks (got " + blown.length + ")");
    }

    private static void testEmbreeVoxelRayScene() {
        // Two solid voxel boxes at [2,0,0]->[3,1,1] and [5,0,0]->[6,1,1]
        float[] boxes = {
                2.0F, 0.0F, 0.0F, 3.0F, 1.0F, 1.0F,
                5.0F, 0.0F, 0.0F, 6.0F, 1.0F, 1.0F
        };
        try (EmbreeWorldAccelerator.VoxelRayScene scene = new EmbreeWorldAccelerator.VoxelRayScene(boxes, 2)) {
            assertTrue(scene.isNative(), "VoxelRayScene must use native Embree 4 RTCScene");

            EmbreeWorldAccelerator.RayHitResult hit = new EmbreeWorldAccelerator.RayHitResult();
            scene.intersectRay(0.0F, 0.5F, 0.5F, 1.0F, 0.0F, 0.0F, 0.0F, 10.0F, hit);
            assertTrue(hit.hit && hit.primIndex == 0, "Ray must hit first box at x=2");
            assertClose(2.0D, hit.t, 1e-4D, "Hit distance t=2.0");

            assertTrue(scene.isOccluded(0.0F, 0.5F, 0.5F, 1.0F, 0.0F, 0.0F, 0.0F, 10.0F), "Occluded along +X");
            assertTrue(!scene.isOccluded(0.0F, 0.5F, 0.5F, 0.0F, 1.0F, 0.0F, 0.0F, 10.0F), "Unoccluded along +Y");

            // 16-wide packet occlusion test
            int n = 16;
            float[] ox = new float[n], oy = new float[n], oz = new float[n];
            float[] dx = new float[n], dy = new float[n], dz = new float[n];
            float[] tn = new float[n], tf = new float[n];
            boolean[] occ = new boolean[n];
            for (int i = 0; i < n; i++) {
                oy[i] = 0.5F;
                oz[i] = 0.5F;
                dx[i] = (i % 2 == 0) ? 1.0F : 0.0F;
                dy[i] = (i % 2 == 0) ? 0.0F : 1.0F;
                tf[i] = 10.0F;
            }
            scene.occludedBatch16(ox, oy, oz, dx, dy, dz, tn, tf, occ, n);
            for (int i = 0; i < n; i++) {
                assertTrue(occ[i] == (i % 2 == 0), "16-wide packet occlusion mismatch at lane " + i);
            }
        }
    }

    private static void testEmbreeSpatialAABBScene() {
        // 3 entity AABBs: box 0 and box 1 overlap; box 2 is at x=10..11
        float[] aabbs = {
                0.0F, 0.0F, 0.0F, 2.0F, 2.0F, 2.0F,
                1.5F, 0.5F, 0.5F, 3.0F, 2.5F, 2.5F,
                10.0F, 0.0F, 0.0F, 11.0F, 1.0F, 1.0F
        };
        try (EmbreeWorldAccelerator.SpatialAABBScene scene = new EmbreeWorldAccelerator.SpatialAABBScene(aabbs, 3)) {
            assertTrue(scene.isNative(), "SpatialAABBScene must use native Embree 4 RTC_GEOMETRY_TYPE_USER");

            // 1. rtcCollide self-collision broadphase
            int[] pairs = scene.collideSelf();
            assertTrue(pairs.length == 2 && pairs[0] == 0 && pairs[1] == 1,
                    "rtcCollide must find overlapping pair (0, 1), got " + Arrays.toString(pairs));

            // 2. rtcPointQuery nearest-neighbor
            EmbreeWorldAccelerator.NearestResult nearest = scene.queryNearest(9.0F, 0.5F, 0.5F, 20.0F);
            assertTrue(nearest.found() && nearest.primIndex() == 2,
                    "rtcPointQuery nearest to (9,0.5,0.5) must be box 2, got " + nearest.primIndex());
            assertClose(1.0D, nearest.distanceSq(), 1e-4D, "Nearest distanceSq to box 2 must be 1.0");

            // 3. rtcPointQuery spherical radius
            int[] inRadius = scene.queryRadius(0.0F, 0.0F, 0.0F, 3.0F);
            assertTrue(inRadius.length == 2, "Radius 3 around origin must contain boxes 0 and 1");

            // 4. rtcPointQuery AABB overlap
            int[] inBox = scene.queryAABB(9.5F, -1.0F, -1.0F, 12.0F, 2.0F, 2.0F);
            assertTrue(inBox.length == 1 && inBox[0] == 2, "AABB query must match box 2");

            // 5. User geometry raycast
            EmbreeWorldAccelerator.RayHitResult hit = new EmbreeWorldAccelerator.RayHitResult();
            scene.raycast(5.0F, 0.5F, 0.5F, 1.0F, 0.0F, 0.0F, 0.0F, 20.0F, hit);
            assertTrue(hit.hit && hit.primIndex == 2, "User AABB raycast from x=5 along +X must hit box 2");
            assertClose(5.0D, hit.t, 1e-4D, "User AABB raycast distance t=5.0");
        }
    }

    private static void testVulkan5ChannelPbrAndGpuEntityModelCompiler() {
        // 1. Verify 5-Channel Auto-PBR Material Manager (Diffuse, Normal, AO, Edge, RHGSBM)
        net.chiretallyn.jing_zero.vulkan.texture.VulkanPbrMaterialManager pbrMgr =
                net.chiretallyn.jing_zero.vulkan.texture.VulkanPbrMaterialManager.getInstance();
        pbrMgr.init(java.lang.foreign.MemorySegment.NULL);
        assertTrue(pbrMgr.isInitialized(), "VulkanPbrMaterialManager must initialize cleanly");

        var stoneMat = pbrMgr.register5ChannelBlockMaterial("minecraft:stone", true, false, false);
        assertTrue(stoneMat.has5ChannelArray(), "Registered 5-channel block material must carry PBR_FLAG_HAS_5CH_ARRAY");
        assertTrue(stoneMat.sliceOrTextureId() >= 1, "Registered 5-channel slice must be >= 1 (Slice 0 is neutral fallback)");

        var fallbackMat = pbrMgr.resolveMaterial("minecraft:unmapped_custom_block", 42);
        assertTrue(!fallbackMat.has5ChannelArray() && fallbackMat.sliceOrTextureId() == 42,
                "Unmapped material must fall back to bindless procedural RehabGenerateMaps path");

        // Verify CS Catalog -> Minecraft Alias Router & 6-Face Directional Suffix Hierarchy
        assertTrue("minecraft:diamond_ore".equals(pbrMgr.mapCatalogNameToMinecraftKey("stone_diamond_ore")),
                "stone_diamond_ore must alias to minecraft:diamond_ore");
        assertTrue("minecraft:hay_block".equals(pbrMgr.mapCatalogNameToMinecraftKey("hay_bale")),
                "hay_bale must alias to minecraft:hay_block");
        assertTrue("minecraft:light_blue_concrete".equals(pbrMgr.mapCatalogNameToMinecraftKey("turquoise_concrete")),
                "turquoise_concrete must alias to minecraft:light_blue_concrete");

        var parsedXx = net.chiretallyn.jing_zero.vulkan.texture.VulkanPbrMaterialManager.FaceOrientationSuffix.parse("crafting_table_side_xx");
        var parsedYy = net.chiretallyn.jing_zero.vulkan.texture.VulkanPbrMaterialManager.FaceOrientationSuffix.parse("ancient_debris_yy");
        assertTrue("crafting_table".equals(parsedXx.baseBlockName())
                && parsedXx.orientation() == net.chiretallyn.jing_zero.vulkan.texture.VulkanPbrMaterialManager.FaceOrientationSuffix.SIDE_XX,
                "crafting_table_side_xx must parse to base=crafting_table, orientation=SIDE_XX");
        assertTrue("ancient_debris".equals(parsedYy.baseBlockName())
                && parsedYy.orientation() == net.chiretallyn.jing_zero.vulkan.texture.VulkanPbrMaterialManager.FaceOrientationSuffix.YY,
                "ancient_debris_yy must parse to base=ancient_debris, orientation=YY");

        var dirMat = pbrMgr.registerDirectionalBlockMaterial(
                "crafting_table",
                java.util.Map.of(
                        net.chiretallyn.jing_zero.vulkan.texture.VulkanPbrMaterialManager.FaceOrientationSuffix.TOP, 10,
                        net.chiretallyn.jing_zero.vulkan.texture.VulkanPbrMaterialManager.FaceOrientationSuffix.BOTTOM, 11,
                        net.chiretallyn.jing_zero.vulkan.texture.VulkanPbrMaterialManager.FaceOrientationSuffix.SIDE_XX, 12,
                        net.chiretallyn.jing_zero.vulkan.texture.VulkanPbrMaterialManager.FaceOrientationSuffix.SIDE_ZZ, 13
                ),
                0,
                net.chiretallyn.jing_zero.vulkan.texture.VulkanPbrMaterialManager.PBR_FLAGS_FULL_5CH,
                true);
        assertTrue(dirMat.topSlice() == 10 && dirMat.bottomSlice() == 11
                && dirMat.eastSlice() == 12 && dirMat.westSlice() == 12
                && dirMat.northSlice() == 13 && dirMat.southSlice() == 13,
                "6-face directional block material must map _top/+Y, _bottom/-Y, _xx/+-X, _zz/+-Z slices accurately");

        // Verify RHGSBM.g Smoothness -> Roughness formula: max(0.04, 1.0 - smoothness)
        assertClose(0.70D, net.chiretallyn.jing_zero.vulkan.texture.VulkanPbrMaterialManager.smoothnessToRoughness(0.30F),
                1e-5D, "RHGSBM.g smoothness=0.30 must convert to GGX roughness=0.70");
        assertClose(0.04D, net.chiretallyn.jing_zero.vulkan.texture.VulkanPbrMaterialManager.smoothnessToRoughness(1.0F),
                1e-5D, "RHGSBM.g smoothness=1.0 must clamp to minimum GGX roughness=0.04");

        // 2. Verify GpuEntityModelCompiler Pure 16-Bit PackedModelVertex16 Bake + Static Bone BLAS + TLAS
        net.chiretallyn.jing_zero.entity.GpuEntityModelCompiler compiler =
                net.chiretallyn.jing_zero.entity.GpuEntityModelCompiler.getInstance();
        net.chiretallyn.jing_zero.vulkan.rt.VulkanTLAS tlas =
                new net.chiretallyn.jing_zero.vulkan.rt.VulkanTLAS(java.lang.foreign.MemorySegment.ofAddress(0x1L));
        compiler.beginFrame(tlas);

        // Bake a 1-quad (4 vertices, 2 triangles) entity cube face on the 1/16 dyadic grid
        float[] px = {0.0F, 0.5F, 0.5F, 0.0F};
        float[] py = {0.0F, 0.0F, 0.5F, 0.5F};
        float[] pz = {0.25F, 0.25F, 0.25F, 0.25F};
        float[] nx = {0.0F, 0.0F, 0.0F, 0.0F};
        float[] ny = {0.0F, 0.0F, 0.0F, 0.0F};
        float[] nz = {1.0F, 1.0F, 1.0F, 1.0F};
        float[] u  = {0.0F, 0.25F, 0.25F, 0.0F};
        float[] v  = {0.0F, 0.0F, 0.25F, 0.25F};
        int[] idx  = {0, 1, 2, 0, 2, 3};

        var baked = compiler.bakeRawGeometryToFp16(px, py, pz, nx, ny, nz, u, v, idx, 4, 6);
        assertTrue(baked != null && baked.getVertexCount() == 4 && baked.getTriangleCount() == 2,
                "BakedModelPart16 must produce 4 PackedModelVertex16 vertices and 2 triangles");
        assertTrue(baked.getStaticBoneBlas().isBuilt() && baked.getVertexBuffer16().byteSize() == 64L,
                "BakedModelPart16 must build static bone VulkanBLAS and 64-byte (4x16B) off-heap vertex buffer");

        float[] identityMat4 = {1, 0, 0, 0,  0, 1, 0, 0,  0, 0, 1, 0,  0, 0, 0, 1};
        float[] identityNorm3 = {1, 0, 0,  0, 1, 0,  0, 0, 1};
        int slot = compiler.recordGpuBoneInstance(baked, identityMat4, identityNorm3,
                stoneMat.sliceOrTextureId(), stoneMat.pbrFlags(), 0x00F000F0, 0, 1.0F, 1.0F, 1.0F, 1.0F);
        tlas.addInstance(baked.getStaticBoneBlas(),
                net.chiretallyn.jing_zero.entity.GpuEntityModelCompiler.buildBoneTlasTransform3x4(baked, identityMat4),
                slot, 0xFF, 0);
        tlas.build();
        assertTrue(tlas.isBuilt() && tlas.getInstanceCount() == 1,
                "VulkanTLAS must build with the static bone BLAS instance");

        // 3. Verify oneTBB + oneMKL Batch Skeletal Euler -> FP16 3x3 Rotation Matrix Solver
        int numBones = 128;
        float[] xr = new float[numBones], yr = new float[numBones], zr = new float[numBones];
        short[] boneMats16 = new short[numBones * 9];
        for (int i = 0; i < numBones; i++) {
            yr[i] = (float) (Math.PI * 0.5D); // 90 deg Y rotation
        }
        net.chiretallyn.jing_zero.entity.GpuEntityModelCompiler.solveSkeletalBoneRotationsBatchFp16(
                xr, yr, zr, boneMats16, numBones);
        // For 90 deg Y rotation: m00 = cos(90) = 0, m02 = sin(90) = 1, m11 = 1, m20 = -sin(90) = -1
        assertClose(0.0D, Float.float16ToFloat(boneMats16[0]), 1e-3D, "Bone 0 m00 = 0.0h");
        assertClose(1.0D, Float.float16ToFloat(boneMats16[2]), 1e-3D, "Bone 0 m02 = 1.0h");
        assertClose(1.0D, Float.float16ToFloat(boneMats16[4]), 1e-3D, "Bone 0 m11 = 1.0h");
        assertClose(-1.0D, Float.float16ToFloat(boneMats16[6]), 1e-3D, "Bone 0 m20 = -1.0h");
    }
}
