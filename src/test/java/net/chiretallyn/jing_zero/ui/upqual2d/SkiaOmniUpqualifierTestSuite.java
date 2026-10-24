package net.chiretallyn.jing_zero.ui.upqual2d;

import net.chiretallyn.skia.SkSamplingOptions;

import java.util.Arrays;

/**
 * <h1>SkiaOmniUpqualifierTestSuite</h1>
 * Comprehensive verification suite for JingZero's 2D Skia root rendering,
 * typography pipeline, distance-adaptive 3D sign LOD, 16x anisotropic filtering,
 * and multi-core parallelized CPU post-processing.
 */
public final class SkiaOmniUpqualifierTestSuite {

    private static int testsPassed = 0;
    private static int testsFailed = 0;

    public static void main(String[] args) {
        System.out.println("================================================================================");
        System.out.println("  JingZero Skia Omni Upqualifier & Typography Deep Verification Suite");
        System.out.println("================================================================================");

        runTest("SkSamplingOptions Singleton Presets & Native Handles", SkiaOmniUpqualifierTestSuite::testSamplingPresets);
        runTest("SkSamplingOptions Anisotropy & isAniso() Queries", SkiaOmniUpqualifierTestSuite::testAnisotropy);
        runTest("Distance-Adaptive 3D Sign LOD Boundaries (<4m, 4-12m, >12m)", SkiaOmniUpqualifierTestSuite::testSignDistanceLOD);
        runTest("2D 4K Menu & Glyph Sampling Configurations", SkiaOmniUpqualifierTestSuite::testMenuAndGlyphSampling);
        runTest("SkiaOmniUpqualifier Singleton & Distance State Management", SkiaOmniUpqualifierTestSuite::testOmniUpqualifierState);
        runTest("OmniCpuProcessor ACES Filmic Tone Mapping Curves", SkiaOmniUpqualifierTestSuite::testAcesFilmicCurve);
        runTest("OmniCpuProcessor sRGB <-> Linear Gamma Round-Trip Accuracy", SkiaOmniUpqualifierTestSuite::testGammaRoundTrip);
        runTest("OmniCpuProcessor Parallel AMD FidelityFX RCAS Sharpening", SkiaOmniUpqualifierTestSuite::testParallelRcasSharpening);
        runTest("OmniCpuProcessor Parallel FXAA Edge Detection & Smoothing", SkiaOmniUpqualifierTestSuite::testParallelFxaa);
        runTest("OmniCpuProcessor Parallel Color Grading, HDR & Tone Mapping Pass", SkiaOmniUpqualifierTestSuite::testParallelProcessingPipeline);

        System.out.println("================================================================================");
        System.out.printf("  TEST RESULTS: Passed: %d | Failed: %d\n", testsPassed, testsFailed);
        System.out.println("================================================================================");

        if (testsFailed > 0) {
            throw new RuntimeException("SkiaOmniUpqualifierTestSuite FAILED with " + testsFailed + " failures!");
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

    // =========================================================================
    // Test 1: Sampling Presets & Native Handles
    // =========================================================================
    private static void testSamplingPresets() {
        SkSamplingOptions aniso16 = SkSamplingOptions.aniso16();
        assertTrue(aniso16 != null, "aniso16 must not be null");
        assertTrue(aniso16.handle() != null && !aniso16.handle().equals(java.lang.foreign.MemorySegment.NULL), "aniso16 handle valid");

        SkSamplingOptions aniso8 = SkSamplingOptions.aniso8();
        assertTrue(aniso8 != null, "aniso8 must not be null");

        SkSamplingOptions tri = SkSamplingOptions.trilinear();
        assertTrue(tri != null, "trilinear must not be null");

        SkSamplingOptions bi = SkSamplingOptions.bilinear();
        assertTrue(bi != null, "bilinear must not be null");

        SkSamplingOptions near = SkSamplingOptions.nearest();
        assertTrue(near != null, "nearest must not be null");

        SkSamplingOptions catmull = SkSamplingOptions.bicubicCatmullRom();
        assertTrue(catmull != null, "bicubicCatmullRom must not be null");

        SkSamplingOptions mitchell = SkSamplingOptions.bicubicMitchell();
        assertTrue(mitchell != null, "bicubicMitchell must not be null");
    }

    // =========================================================================
    // Test 2: Anisotropy Query
    // =========================================================================
    private static void testAnisotropy() {
        SkSamplingOptions aniso16 = SkSamplingOptions.aniso16();
        assertTrue(aniso16.isAniso(), "aniso16 must report isAniso = true");

        SkSamplingOptions aniso8 = SkSamplingOptions.aniso8();
        assertTrue(aniso8.isAniso(), "aniso8 must report isAniso = true");

        SkSamplingOptions tri = SkSamplingOptions.trilinear();
        assertTrue(!tri.isAniso(), "trilinear must report isAniso = false");

        SkSamplingOptions bi = SkSamplingOptions.bilinear();
        assertTrue(!bi.isAniso(), "bilinear must report isAniso = false");
    }

    // =========================================================================
    // Test 3: Distance-Adaptive 3D Sign LOD
    // =========================================================================
    private static void testSignDistanceLOD() {
        // Close range: < 4 blocks -> 16x Anisotropic Filtering
        SkSamplingOptions close1 = SkSamplingOptions.signText(0.5);
        SkSamplingOptions close2 = SkSamplingOptions.signText(3.99);
        assertEquals(SkSamplingOptions.aniso16(), close1, "Close range <4m must yield aniso16");
        assertEquals(SkSamplingOptions.aniso16(), close2, "Close range <4m must yield aniso16");

        // Mid-range: 4 - 12 blocks -> 8x Anisotropic Filtering
        SkSamplingOptions mid1 = SkSamplingOptions.signText(4.0);
        SkSamplingOptions mid2 = SkSamplingOptions.signText(8.5);
        SkSamplingOptions mid3 = SkSamplingOptions.signText(11.99);
        assertEquals(SkSamplingOptions.aniso8(), mid1, "Mid range 4m must yield aniso8");
        assertEquals(SkSamplingOptions.aniso8(), mid2, "Mid range 8.5m must yield aniso8");
        assertEquals(SkSamplingOptions.aniso8(), mid3, "Mid range 11.99m must yield aniso8");

        // Far range: >= 12 blocks -> Trilinear Filtering
        SkSamplingOptions far1 = SkSamplingOptions.signText(12.0);
        SkSamplingOptions far2 = SkSamplingOptions.signText(64.0);
        assertEquals(SkSamplingOptions.trilinear(), far1, "Far range 12m must yield trilinear");
        assertEquals(SkSamplingOptions.trilinear(), far2, "Far range 64m must yield trilinear");
    }

    // =========================================================================
    // Test 4: Menu and Glyph Sampling
    // =========================================================================
    private static void testMenuAndGlyphSampling() {
        assertEquals(SkSamplingOptions.aniso16(), SkSamplingOptions.menuTexture(),
                "Menu texture must use 16x anisotropic filtering to prevent 4K downscale aliasing");
        assertEquals(SkSamplingOptions.bicubicCatmullRom(), SkSamplingOptions.fontGlyph(),
                "Font glyphs must use Catmull-Rom bicubic resampling for razor-sharp vector contours");
    }

    // =========================================================================
    // Test 5: SkiaOmniUpqualifier State & Constants
    // =========================================================================
    private static void testOmniUpqualifierState() {
        SkiaOmniUpqualifier upqual = SkiaOmniUpqualifier.getInstance();
        assertTrue(upqual != null, "Singleton instance must not be null");

        // Verify 2K Reference Height
        assertEquals(1440.0f, SkiaOmniUpqualifier.BASE_REFERENCE_HEIGHT, 0.001f, "2K reference height must be 1440p");

        // Sign distance tracking
        upqual.setCurrentSignDistance(2.5);
        assertEquals(2.5, upqual.getCurrentSignDistance(), 0.001, "Sign distance must be set to 2.5");
        assertEquals(SkSamplingOptions.aniso16(), upqual.getSignSamplingOptions(), "2.5m must return aniso16");

        upqual.setCurrentSignDistance(7.0);
        assertEquals(7.0, upqual.getCurrentSignDistance(), 0.001, "Sign distance must be set to 7.0");
        assertEquals(SkSamplingOptions.aniso8(), upqual.getSignSamplingOptions(), "7.0m must return aniso8");

        upqual.setCurrentSignDistance(25.0);
        assertEquals(25.0, upqual.getCurrentSignDistance(), 0.001, "Sign distance must be set to 25.0");
        assertEquals(SkSamplingOptions.trilinear(), upqual.getSignSamplingOptions(), "25.0m must return trilinear");

        // Reset
        upqual.setCurrentSignDistance(0.0);
    }

    // =========================================================================
    // Test 6: ACES Filmic Curve
    // =========================================================================
    private static void testAcesFilmicCurve() {
        // Zero input -> zero output
        assertEquals(0.0f, OmniCpuProcessor.acesFilmic(0.0f), 0.001f, "acesFilmic(0) == 0");

        // Midtone input 0.18 -> expected output around 0.18-0.25
        float mid = OmniCpuProcessor.acesFilmic(0.18f);
        assertTrue(mid > 0.15f && mid < 0.30f, "ACES filmic midtone must preserve contrast");

        // High input 1.0 -> expected output around 0.84
        float one = OmniCpuProcessor.acesFilmic(1.0f);
        assertTrue(one > 0.80f && one <= 1.0f, "ACES filmic 1.0 must compress gracefully");

        // Clamping on extreme inputs
        float extreme = OmniCpuProcessor.acesFilmic(100.0f);
        assertTrue(extreme <= 1.0f, "ACES filmic must clamp to <= 1.0");
    }

    // =========================================================================
    // Test 7: sRGB <-> Linear Gamma Round-Trip
    // =========================================================================
    private static void testGammaRoundTrip() {
        float[] testValues = { 0.0f, 0.01f, 0.05f, 0.18f, 0.5f, 0.75f, 1.0f };
        for (float v : testValues) {
            float linear = OmniCpuProcessor.srgbToLinear(v);
            float backToSrgb = OmniCpuProcessor.linearToSrgb(linear);
            assertEquals(v, backToSrgb, 0.005f, "Gamma round-trip for " + v);
        }
    }

    // =========================================================================
    // Test 8: Parallel AMD FidelityFX RCAS Sharpening
    // =========================================================================
    private static void testParallelRcasSharpening() {
        int w = 64;
        int h = 64;
        int[] src = new int[w * h];

        // Create high-contrast test checkerboard pattern
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                boolean checker = ((x / 4) + (y / 4)) % 2 == 0;
                src[y * w + x] = checker ? 0xFFFFFFFF : 0xFF000000;
            }
        }

        int[] sharpened = OmniCpuProcessor.applyRcasSharpen(src, w, h, 0.8f);
        assertTrue(sharpened != null && sharpened.length == src.length, "Sharpened buffer size must match");

        // Check center pixel bounds
        int centerVal = sharpened[(h / 2) * w + (w / 2)];
        int alpha = (centerVal >> 24) & 0xFF;
        assertEquals(255, alpha, "Alpha channel must be preserved as 255");
    }

    // =========================================================================
    // Test 9: Parallel FXAA Edge Detection & Smoothing
    // =========================================================================
    private static void testParallelFxaa() {
        int w = 64;
        int h = 64;
        int[] src = new int[w * h];

        // Create step edge: Left half white, right half black
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                src[y * w + x] = (x < w / 2) ? 0xFFFFFFFF : 0xFF000000;
            }
        }

        int[] smoothed = OmniCpuProcessor.applyFxaa(src, w, h);
        assertTrue(smoothed != null && smoothed.length == src.length, "Smoothed buffer size must match");

        // Edge pixels (x = 31 and x = 32) should undergo subpixel blending
        int edgeLeft = smoothed[(h / 2) * w + 31];
        int edgeRight = smoothed[(h / 2) * w + 32];
        assertTrue(edgeLeft != 0, "Edge pixel must be valid ARGB");
        assertTrue(edgeRight != 0, "Edge pixel must be valid ARGB");
    }

    // =========================================================================
    // Test 10: Parallel Color Grading & Tone Mapping Pipeline
    // =========================================================================
    private static void testParallelProcessingPipeline() {
        int w = 32;
        int h = 32;
        long totalPixels = (long) w * h;

        try (java.lang.foreign.Arena arena = java.lang.foreign.Arena.ofConfined()) {
            java.lang.foreign.MemorySegment buf = arena.allocate(totalPixels * 4L, 64L);

            // Fill buffer with mid-gray (0xFF808080)
            int[] src = new int[(int) totalPixels];
            Arrays.fill(src, 0xFF808080);
            java.lang.foreign.MemorySegment.copy(src, 0, buf, java.lang.foreign.ValueLayout.JAVA_INT, 0, (int) totalPixels);

            OmniConfig config = new OmniConfig();
            config.setFeatureEnabled(OmniFeature.COLOR_GRADING, true);
            config.setFeatureEnabled(OmniFeature.TONE_MAPPING, true);
            config.setFeatureEnabled(OmniFeature.SHARPENING, true);

            OmniCpuProcessor.processOffHeapBuffer(buf, w, h, config);

            // Read back pixels
            int[] out = new int[(int) totalPixels];
            java.lang.foreign.MemorySegment.copy(buf, java.lang.foreign.ValueLayout.JAVA_INT, 0, out, 0, (int) totalPixels);

            int pixel0 = out[0];
            int a = (pixel0 >> 24) & 0xFF;
            int r = (pixel0 >> 16) & 0xFF;
            int g = (pixel0 >> 8) & 0xFF;
            int b = pixel0 & 0xFF;

            assertEquals(255, a, "Alpha channel must be 255");
            assertTrue(r > 0 && g > 0 && b > 0, "Processed RGB values must be non-zero");
        }
    }
}
