package net.chiretallyn.jing_zero.internal.terrain;

import net.chiretallyn.jing_zero.terrain.*;

/**
 * Bare-metal verification suite for Big Bang Discontinuous Integral Spherical Scanning (BBDISS)
 * and DIBSS Culler architecture.
 */
public class DibssCullerVerificationTest {

    private static int testsPassed = 0;
    private static int testsFailed = 0;

    static void main(String[] args) {
        System.out.println("================================================================================");
        System.out.println("  JingZero BBDISS & DIBSS Terrain Culling Deep Verification Suite");
        System.out.println("================================================================================");

        runTest("Default Spatial Boundaries & Radii Precomputation", DibssCullerVerificationTest::testDefaultBoundaries);
        runTest("Dynamic Radii Mutation & Invariance", DibssCullerVerificationTest::testDynamicRadii);
        runTest("Camera-Relative FP64 -> FP32 Precision Isolation (Catastrophic Cancellation Prevention)", DibssCullerVerificationTest::testCameraRelativePrecision);
        runTest("Arvo Minimum Squared Euclidean Distance (Points Inside, Face, Edge, Corner)", DibssCullerVerificationTest::testArvoDistance);
        runTest("Near-Field Analytical Containment Shield (M_near)", DibssCullerVerificationTest::testNearFieldShield);
        runTest("Far-Field Horizon Exceedance Check (M_far)", DibssCullerVerificationTest::testFarFieldHorizon);
        runTest("Inline Vulkan 1.4 GLSL Compute Shader Verification", DibssCullerVerificationTest::testComputeShaderIntegrity);
        runTest("Bitmask Word Packing Geometry Contract (16^3 / 32 = 128 words)", DibssCullerVerificationTest::testBitmaskWordPacking);
        runTest("Dual-Manifold Stieltjes Translucent & Opaque Batch Wavefront Culling (oneTBB)", DibssCullerVerificationTest::testDualManifoldTranslucentAndOpaqueCulling);

        System.out.println("================================================================================");
        System.out.printf("  DIBSS TEST RESULTS: Passed: %d | Failed: %d%n", testsPassed, testsFailed);
        System.out.println("================================================================================");

        if (testsFailed > 0) {
            throw new RuntimeException("DibssCullerVerificationTest FAILED with " + testsFailed + " failures!");
        }
    }

    private static void runTest(String name, Runnable test) {
        System.out.print("[TEST] " + name + " ... ");
        try {
            test.run();
            testsPassed++;
            System.out.println("PASSED");
        } catch (Throwable t) {
            testsFailed++;
            System.out.println("FAILED!");
            t.printStackTrace(System.out);
        }
    }

    private static void assertTrue(boolean condition, String message) {
        if (!condition) throw new AssertionError("Assertion failed: " + message);
    }

    private static void assertEquals(float expected, float actual, float epsilon, String message) {
        if (Math.abs(expected - actual) > epsilon) {
            throw new AssertionError(String.format("%s: expected [%f] but got [%f]", message, expected, actual));
        }
    }

    private static void assertEquals(int expected, int actual, String message) {
        if (expected != actual) {
            throw new AssertionError(String.format("%s: expected [%d] but got [%d]", message, expected, actual));
        }
    }

    // =========================================================================
    // 1. Default Boundaries
    // =========================================================================
    private static void testDefaultBoundaries() {
        DIBSS_Culler culler = new DIBSS_Culler();
        assertEquals(32.0f, culler.getRNear(), 1e-4f, "Default R_near must be 32.0");
        assertEquals(512.0f, culler.getRHorizon(), 1e-4f, "Default R_horizon must be 512.0");
        assertEquals(1024.0f, culler.getRNearSq(), 1e-4f, "Precomputed R_near^2 must be 1024.0");
    }

    // =========================================================================
    // 2. Dynamic Radii Mutation
    // =========================================================================
    private static void testDynamicRadii() {
        DIBSS_Culler culler = new DIBSS_Culler(64.0f, 1024.0f);
        assertEquals(64.0f, culler.getRNear(), 1e-4f, "Custom R_near must be 64.0");
        assertEquals(1024.0f, culler.getRHorizon(), 1e-4f, "Custom R_horizon must be 1024.0");
        assertEquals(4096.0f, culler.getRNearSq(), 1e-4f, "Precomputed R_near^2 must be 4096.0");

        culler.setRadii(16.0f, 256.0f);
        assertEquals(16.0f, culler.getRNear(), 1e-4f, "Mutated R_near must be 16.0");
        assertEquals(256.0f, culler.getRHorizon(), 1e-4f, "Mutated R_horizon must be 256.0");
        assertEquals(256.0f, culler.getRNearSq(), 1e-4f, "Precomputed R_near^2 must be 256.0");
    }

    // =========================================================================
    // 3. Camera-Relative Precision
    // =========================================================================
    private static void testCameraRelativePrecision() {
        // High coordinate space (e.g. 10,000,000.75) where raw FP32 loses precision
        double camX = 10_000_000.75;
        double camY = 64.5;
        double camZ = -5_000_000.25;

        double worldX = 10_000_015.25; // Relative delta: +14.5
        double worldY = 70.0;          // Relative delta: +5.5
        double worldZ = -4_999_995.0;  // Relative delta: +5.25

        float[] local = new float[3];
        DIBSS_Culler.computeCameraRelativePosition(camX, camY, camZ, worldX, worldY, worldZ, local);

        assertEquals(14.5f, local[0], 1e-3f, "Local X relative precision must be preserved");
        assertEquals(5.5f, local[1], 1e-3f, "Local Y relative precision must be preserved");
        assertEquals(5.25f, local[2], 1e-3f, "Local Z relative precision must be preserved");
    }

    // =========================================================================
    // 4. Arvo Minimum Squared Distance
    // =========================================================================
    private static void testArvoDistance() {
        // Case A: Camera origin inside AABB -> distance must be 0
        float dInside = DIBSS_Culler.computeArvoDistSq(-5.0f, -5.0f, -5.0f, 5.0f, 5.0f, 5.0f);
        assertEquals(0.0f, dInside, 1e-5f, "Distance to enclosing box must be 0");

        // Case B: Point directly in front of +X face at distance 10
        float dFace = DIBSS_Culler.computeArvoDistSq(10.0f, -2.0f, -2.0f, 20.0f, 2.0f, 2.0f);
        assertEquals(100.0f, dFace, 1e-4f, "Distance to face at X=10 must be 10^2 = 100");

        // Case C: Corner point at (+3, +4, 0)
        float dCorner = DIBSS_Culler.computeArvoDistSq(3.0f, 4.0f, -1.0f, 10.0f, 10.0f, 1.0f);
        assertEquals(25.0f, dCorner, 1e-4f, "Distance to corner at (3, 4) must be 3^2 + 4^2 = 25");
    }

    // =========================================================================
    // 5. Near-Field Analytical Containment
    // =========================================================================
    private static void testNearFieldShield() {
        DIBSS_Culler culler = new DIBSS_Culler(32.0f, 512.0f);

        // Box entirely within R_near (distance 10 < 32)
        assertTrue(culler.testNearManifoldVisibility(10.0f, 0.0f, 0.0f, 20.0f, 5.0f, 5.0f),
                "Box at dist 10 must be visible inside R_near=32");

        // Box straddling R_near boundary (minDist 30 < 32, maxDist 50)
        assertTrue(culler.testNearManifoldVisibility(30.0f, 0.0f, 0.0f, 50.0f, 5.0f, 5.0f),
                "Straddling box at minDist 30 must intersect R_near=32");

        // Box strictly outside R_near (minDist 35 > 32)
        assertTrue(!culler.testNearManifoldVisibility(35.0f, 0.0f, 0.0f, 60.0f, 5.0f, 5.0f),
                "Box at minDist 35 must not be contained in R_near=32");
    }

    // =========================================================================
    // 6. Far-Field Horizon Check
    // =========================================================================
    private static void testFarFieldHorizon() {
        DIBSS_Culler culler = new DIBSS_Culler(32.0f, 512.0f);
        float horizonSq = culler.getRHorizon() * culler.getRHorizon();

        float dNearHorizon = DIBSS_Culler.computeArvoDistSq(500.0f, 0.0f, 0.0f, 510.0f, 1.0f, 1.0f);
        assertTrue(dNearHorizon <= horizonSq, "Distance 500 must be within horizon 512");

        float dBeyondHorizon = DIBSS_Culler.computeArvoDistSq(520.0f, 0.0f, 0.0f, 530.0f, 1.0f, 1.0f);
        assertTrue(dBeyondHorizon > horizonSq, "Distance 520 must exceed horizon 512");
    }

    // =========================================================================
    // 7. Compute Shader Source Integrity
    // =========================================================================
    private static void testComputeShaderIntegrity() {
        String glsl = DIBSS_Culler.getComputeShaderSource();
        assertTrue(glsl != null && !glsl.isEmpty(), "Compute shader GLSL string must not be empty");
        assertTrue(glsl.contains("#version 460 core"), "Must target GLSL 460 core");
        assertTrue(glsl.contains("GL_KHR_shader_subgroup_ballot"), "Must require subgroup ballot extension");
        assertTrue(glsl.contains("EvaluateSphericalWavefront"), "Must contain spherical wavefront kernel");
        assertTrue(glsl.contains("ComputeArvoDistSq"), "Must contain Arvo distance metric");
        assertTrue(glsl.contains("VkDrawIndexedIndirectCommand"), "Must generate indirect draw commands");
        assertTrue(glsl.contains("b_VisibleCommandCount"), "Must contain atomic command counter");
        assertTrue(glsl.contains("u_VolumetricExtinction"), "Must contain Beer-Lambert continuous extinction");
        assertTrue(glsl.contains("subgroupBallot"), "Must execute warp-level subgroupBallot reduction");
        assertTrue(glsl.contains("shared MeshNodeMeta s_Tile[64]"), "Must use shared-memory occluder tile cache");

        byte[] spv = DIBSS_Culler.getOrCompileComputeSpv();
        assertTrue(spv != null && spv.length >= 20, "Inline DIBSS compute shader must compile via libshaderc to SPIR-V");
        int magic = (spv[0] & 0xFF) | ((spv[1] & 0xFF) << 8) | ((spv[2] & 0xFF) << 16) | ((spv[3] & 0xFF) << 24);
        assertEquals(0x07230203, magic, "Compiled SPIR-V magic header must be 0x07230203");
    }

    // =========================================================================
    // 8. Bitmask Word Packing
    // =========================================================================
    private static void testBitmaskWordPacking() {
        assertEquals(16, DIBSS_Culler.CHUNK_SIZE, "Chunk edge must be 16 voxels");
        assertEquals(128, DIBSS_Culler.BITMASK_WORDS, "16^3 = 4096 voxels / 32 = 128 uint words");
    }

    private static void testDualManifoldTranslucentAndOpaqueCulling() {
        DIBSS_Culler culler = new DIBSS_Culler(32.0f, 512.0f);

        // 5 candidate boxes along +X and +Z:
        //   Node 0: Near-field box at x=[10..20] -> Inside M_near (R_near=32) -> VISIBLE
        //   Node 1: Large Opaque wall at x=[50..55], y=[-50..50], z=[-50..50] -> VISIBLE
        //   Node 2: Small box at x=[80..85], y=[-2..2], z=[-2..2] completely occluded behind Node 1 -> CULLED (false)
        //   Node 3: Large Translucent glass wall at z=[50..52], x=[-50..50], y=[-50..50] -> VISIBLE
        //   Node 4: Small box at z=[80..85], x=[-2..2], y=[-2..2] behind Translucent Node 3 (T = 0.35 > 0.01) -> VISIBLE!
        float[] aabbs = {
                10.0f, -5.0f, -5.0f, 20.0f,  5.0f,  5.0f,
                50.0f, -50.0f, -50.0f, 55.0f, 50.0f, 50.0f,
                80.0f, -2.0f, -2.0f, 85.0f,  2.0f,  2.0f,
                -50.0f, -50.0f, 50.0f, 50.0f, 50.0f, 52.0f,
                -2.0f, -2.0f, 80.0f,  2.0f,  2.0f, 85.0f
        };
        int[] flags = {
                DIBSS_Culler.MATERIAL_FLAG_OPAQUE,
                DIBSS_Culler.MATERIAL_FLAG_OPAQUE,
                DIBSS_Culler.MATERIAL_FLAG_OPAQUE,
                DIBSS_Culler.MATERIAL_FLAG_TRANSLUCENT,
                DIBSS_Culler.MATERIAL_FLAG_OPAQUE
        };
        boolean[] vis = new boolean[5];
        int visibleCount = culler.evaluateDualManifoldBatch(aabbs, flags, vis, 5);

        assertTrue(vis[0], "Node 0 inside M_near shield must be visible");
        assertTrue(vis[1], "Node 1 opaque wall must be visible");
        assertTrue(!vis[2], "Node 2 behind opaque wall Node 1 must be culled by DIBSS wavefront collapse");
        assertTrue(vis[3], "Node 3 translucent glass wall must be visible");
        assertTrue(vis[4], "Node 4 behind translucent glass wall Node 3 must remain visible via Stieltjes transmittance (T=0.35 > 0.01)");
        assertEquals(4, visibleCount, "Exactly 4 of 5 nodes must be visible");
    }
}
