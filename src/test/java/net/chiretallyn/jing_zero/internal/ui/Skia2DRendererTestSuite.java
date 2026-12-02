package net.chiretallyn.jing_zero.internal.ui;

import net.chiretallyn.jing_zero.ui.*;

import net.chiretallyn.skia.SkSamplingOptions;

/**
 * <h1>Skia2DRendererTestSuite</h1>
 * Verification suite for JingZero's native Skia 2D renderer, hardware sampling presets,
 * distance-adaptive 3D sign LOD, and singleton state management.
 */
public final class Skia2DRendererTestSuite {

    private static int testsPassed = 0;
    private static int testsFailed = 0;

    static void main(String[] args) {
        System.out.println("================================================================================");
        System.out.println("  JingZero Skia2DRenderer & Native Typography Verification Suite");
        System.out.println("================================================================================");

        runTest("SkSamplingOptions Singleton Presets & Native Handles", Skia2DRendererTestSuite::testSamplingPresets);
        runTest("SkSamplingOptions Anisotropy & isAniso() Queries", Skia2DRendererTestSuite::testAnisotropy);
        runTest("Distance-Adaptive 3D Sign LOD Boundaries (<4m, 4-12m, >12m)", Skia2DRendererTestSuite::testSignDistanceLOD);
        runTest("2D 4K Menu & Glyph Sampling Configurations", Skia2DRendererTestSuite::testMenuAndGlyphSampling);
        runTest("Skia2DRenderer Singleton & Distance State Management", Skia2DRendererTestSuite::testRendererState);

        System.out.println("================================================================================");
        System.out.printf("  TEST RESULTS: Passed: %d | Failed: %d\n", testsPassed, testsFailed);
        System.out.println("================================================================================");

        if (testsFailed > 0) {
            throw new RuntimeException("Skia2DRendererTestSuite FAILED with " + testsFailed + " failures!");
        }
    }

    private static void runTest(String testName, Runnable test) {
        System.out.print("[TEST] " + testName + " ... ");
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
        if (!condition) {
            throw new AssertionError("Assertion failed: " + message);
        }
    }

    private static void assertEquals(Object expected, Object actual, String message) {
        if (expected == null && actual == null) return;
        if (expected != null && expected.equals(actual)) return;
        throw new AssertionError(String.format("%s: expected [%s] but got [%s]", message, expected, actual));
    }

    private static void assertEquals(float expected, float actual, float delta, String message) {
        if (Math.abs(expected - actual) > delta) {
            throw new AssertionError(String.format("%s: expected [%f] but got [%f] (delta=%f)", message, expected, actual, delta));
        }
    }

    private static void assertEquals(double expected, double actual, double delta, String message) {
        if (Math.abs(expected - actual) > delta) {
            throw new AssertionError(String.format("%s: expected [%f] but got [%f] (delta=%f)", message, expected, actual, delta));
        }
    }

    private static void testSamplingPresets() {
        SkSamplingOptions aniso16 = SkSamplingOptions.aniso16();
        assertTrue(aniso16 != null, "aniso16 must not be null");
        assertTrue(aniso16.handle() != null && !aniso16.handle().equals(java.lang.foreign.MemorySegment.NULL), "aniso16 handle valid");

        assertTrue(SkSamplingOptions.aniso8() != null, "aniso8 must not be null");
        assertTrue(SkSamplingOptions.trilinear() != null, "trilinear must not be null");
        assertTrue(SkSamplingOptions.bilinear() != null, "bilinear must not be null");
        assertTrue(SkSamplingOptions.nearest() != null, "nearest must not be null");
        assertTrue(SkSamplingOptions.bicubicCatmullRom() != null, "bicubicCatmullRom must not be null");
        assertTrue(SkSamplingOptions.bicubicMitchell() != null, "bicubicMitchell must not be null");
    }

    private static void testAnisotropy() {
        assertTrue(SkSamplingOptions.aniso16().isAniso(), "aniso16 must report isAniso = true");
        assertTrue(SkSamplingOptions.aniso8().isAniso(), "aniso8 must report isAniso = true");
        assertTrue(!SkSamplingOptions.trilinear().isAniso(), "trilinear must report isAniso = false");
        assertTrue(!SkSamplingOptions.bilinear().isAniso(), "bilinear must report isAniso = false");
    }

    private static void testSignDistanceLOD() {
        assertEquals(SkSamplingOptions.aniso16(), SkSamplingOptions.signText(0.5), "Close range <4m must yield aniso16");
        assertEquals(SkSamplingOptions.aniso16(), SkSamplingOptions.signText(3.99), "Close range <4m must yield aniso16");
        assertEquals(SkSamplingOptions.aniso8(), SkSamplingOptions.signText(4.0), "Mid range 4m must yield aniso8");
        assertEquals(SkSamplingOptions.aniso8(), SkSamplingOptions.signText(8.5), "Mid range 8.5m must yield aniso8");
        assertEquals(SkSamplingOptions.aniso8(), SkSamplingOptions.signText(11.99), "Mid range 11.99m must yield aniso8");
        assertEquals(SkSamplingOptions.trilinear(), SkSamplingOptions.signText(12.0), "Far range 12m must yield trilinear");
        assertEquals(SkSamplingOptions.trilinear(), SkSamplingOptions.signText(64.0), "Far range 64m must yield trilinear");
    }

    private static void testMenuAndGlyphSampling() {
        assertEquals(SkSamplingOptions.aniso16(), SkSamplingOptions.menuTexture(),
                "Menu texture must use 16x anisotropic filtering to prevent 4K downscale aliasing");
        assertEquals(SkSamplingOptions.bicubicCatmullRom(), SkSamplingOptions.fontGlyph(),
                "Font glyphs must use Catmull-Rom bicubic resampling for razor-sharp vector contours");
    }

    private static void testRendererState() {
        Skia2DRenderer renderer = Skia2DRenderer.getInstance();
        assertTrue(renderer != null, "Singleton instance must not be null");
        assertEquals(1440.0f, Skia2DRenderer.BASE_REFERENCE_HEIGHT, 0.001f, "2K reference height must be 1440p");

        renderer.setCurrentSignDistance(2.5);
        assertEquals(2.5, renderer.getCurrentSignDistance(), 0.001, "Sign distance must be set to 2.5");
        assertEquals(SkSamplingOptions.aniso16(), renderer.getSignSamplingOptions(), "2.5m must return aniso16");

        renderer.setCurrentSignDistance(7.0);
        assertEquals(7.0, renderer.getCurrentSignDistance(), 0.001, "Sign distance must be set to 7.0");
        assertEquals(SkSamplingOptions.aniso8(), renderer.getSignSamplingOptions(), "7.0m must return aniso8");

        renderer.setCurrentSignDistance(25.0);
        assertEquals(25.0, renderer.getCurrentSignDistance(), 0.001, "Sign distance must be set to 25.0");
        assertEquals(SkSamplingOptions.trilinear(), renderer.getSignSamplingOptions(), "25.0m must return trilinear");

        renderer.setCurrentSignDistance(0.0);
    }
}
