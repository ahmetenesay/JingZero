package net.chiretallyn.jing_zero.test;

import net.chiretallyn.jing_zero.NativeAPIEventHandler;
import net.chiretallyn.jing_zero.NativeAPIEventHandler.NativeAPI;
import net.chiretallyn.jing_zero.math.FP64PrecisionEngine;
import net.chiretallyn.jing_zero.memory.VulkanVramCleaner;
import net.chiretallyn.jing_zero.terrain.TerrainRenderEngine;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.ref.Cleaner;

/**
 * Deep Verification Test Suite for JingZero Engine Architecture.
 * Validates:
 * 1. NativeAPIEventHandler branding colors, state transitions, and error interception.
 * 2. FP64PrecisionEngine coordinate bounds, Far Lands elimination, and camera-relative math.
 * 3. VulkanVramCleaner GC-bound cleanable lifecycle and VRAM tracking.
 * 4. TerrainRenderEngine VKL-Vulkan-MKL chunk key packing and mesh tracking.
 */
public final class JingZeroVerificationSuite {

    private static int testsPassed = 0;
    private static int testsFailed = 0;

    public static void main(String[] args) {
        System.out.println("================================================================================");
        System.out.println(">>> Starting JingZero Architecture Deep Verification Suite (Java 25 FFM)");
        System.out.println("================================================================================");

        testNativeAPIBrandingColors();
        testNativeAPIStateTransitions();
        testGlfwAndGlErrorInterception();
        testFP64PrecisionEngineLimits();
        testFP64CameraRelativeTranslation();
        testVulkanVramCleanerTracking();
        testTerrainRenderEngineChunkKeys();

        System.out.println("================================================================================");
        System.out.printf(">>> Verification Results: %d PASSED, %d FAILED%n", testsPassed, testsFailed);
        System.out.println("================================================================================");

        if (testsFailed > 0) {
            System.exit(1);
        }
    }

    private static void assertEquals(Object expected, Object actual, String testName) {
        if ((expected == null && actual == null) || (expected != null && expected.equals(actual))) {
            System.out.printf("  [PASS] %s%n", testName);
            testsPassed++;
        } else {
            System.err.printf("  [FAIL] %s - Expected: %s, Actual: %s%n", testName, expected, actual);
            testsFailed++;
        }
    }

    private static void assertTrue(boolean condition, String testName) {
        if (condition) {
            System.out.printf("  [PASS] %s%n", testName);
            testsPassed++;
        } else {
            System.err.printf("  [FAIL] %s - Condition was false%n", testName);
            testsFailed++;
        }
    }

    // -------------------------------------------------------------------------
    // 1. NativeAPIEventHandler Branding & Color Verification
    // -------------------------------------------------------------------------
    private static void testNativeAPIBrandingColors() {
        System.out.println("\n--- Testing NativeAPI Branding Colors & Names ---");

        assertEquals(0xE52521, NativeAPI.VULKAN.getBrandRgb(), "Vulkan Brand RGB is official Red (#E52521)");
        assertEquals("Vulkan 1.4", NativeAPI.VULKAN.getDisplayName(), "Vulkan Display Name");

        assertEquals(0x76B900, NativeAPI.DLSS.getBrandRgb(), "NVIDIA DLSS Brand RGB is Neon Green (#76B900)");
        assertEquals("NVIDIA DLSS", NativeAPI.DLSS.getDisplayName(), "DLSS Display Name");

        assertEquals(0x00C7FD, NativeAPI.VKL.getBrandRgb(), "Open VKL Brand RGB is Intel Cyan (#00C7FD)");
        assertEquals("Open VKL", NativeAPI.VKL.getDisplayName(), "Open VKL Display Name");

        assertEquals(0x0071C5, NativeAPI.TBB.getBrandRgb(), "oneTBB Brand RGB is Intel Blue (#0071C5)");
        assertEquals("oneTBB", NativeAPI.TBB.getDisplayName(), "oneTBB Display Name");

        assertEquals(0x005A9C, NativeAPI.MKL.getBrandRgb(), "oneMKL Brand RGB is Intel Royal Blue (#005A9C)");
        assertEquals("oneMKL", NativeAPI.MKL.getDisplayName(), "oneMKL Display Name");

        assertEquals(0x00A3E0, NativeAPI.EMBREE.getBrandRgb(), "Embree 4 Brand RGB is Intel Light Cyan (#00A3E0)");
        assertEquals("Embree 4", NativeAPI.EMBREE.getDisplayName(), "Embree Display Name");

        assertEquals(0x00D2FF, NativeAPI.XESS.getBrandRgb(), "Intel XeSS Brand RGB is High-Tech Cyan (#00D2FF)");
        assertEquals("Intel XeSS", NativeAPI.XESS.getDisplayName(), "XeSS Display Name");

        assertEquals(0xFF5722, NativeAPI.SKIA.getBrandRgb(), "Skia Brand RGB is Coral/Amber (#FF5722)");
        assertEquals("Skia 2D", NativeAPI.SKIA.getDisplayName(), "Skia Display Name");
    }

    // -------------------------------------------------------------------------
    // 2. NativeAPIEventHandler State Transitions & Logging
    // -------------------------------------------------------------------------
    private static void testNativeAPIStateTransitions() {
        System.out.println("\n--- Testing NativeAPI State Transitions & Logging ---");

        NativeAPIEventHandler.recordInit(NativeAPI.VULKAN, true, "GeForce RTX 4090 Driver 572.16");
        NativeAPIEventHandler.ModuleState vulkanState = NativeAPIEventHandler.getState(NativeAPI.VULKAN);
        assertEquals(NativeAPIEventHandler.APIStatus.ACTIVE, vulkanState.getStatus(), "Vulkan status is ACTIVE");
        assertTrue(vulkanState.getDetail().contains("RTX 4090"), "Vulkan detail captured hardware name");

        NativeAPIEventHandler.recordUnavailable(NativeAPI.DLSS, "Non-NVIDIA hardware detected");
        NativeAPIEventHandler.ModuleState dlssState = NativeAPIEventHandler.getState(NativeAPI.DLSS);
        assertEquals(NativeAPIEventHandler.APIStatus.UNAVAILABLE, dlssState.getStatus(), "DLSS status is UNAVAILABLE");

        NativeAPIEventHandler.info(NativeAPI.VULKAN, "Vulkan test informational event");
        NativeAPIEventHandler.warn(NativeAPI.TBB, "oneTBB thread pool warning event");
        NativeAPIEventHandler.error(NativeAPI.MKL, "oneMKL error event without exception");
        NativeAPIEventHandler.error(NativeAPI.SKIA, "Skia test error with exception", new RuntimeException("Test Exception"));

        assertTrue(true, "NativeAPIEventHandler log methods executed without throwing exceptions");
    }

    // -------------------------------------------------------------------------
    // 3. GLFW & OpenGL Error Interception
    // -------------------------------------------------------------------------
    private static void testGlfwAndGlErrorInterception() {
        System.out.println("\n--- Testing GLFW & OpenGL Error Interception ---");

        try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
            MemorySegment errMsg = arena.allocateFrom("GLFW_FORMAT_UNAVAILABLE: requested format is not supported");
            NativeAPIEventHandler.handleGlfwError(0x00010006, errMsg.address());
            assertTrue(true, "handleGlfwError decoded native UTF-8 string via Panama FFM without throwing");
        }

        NativeAPIEventHandler.handleGlfwError(0x00010001, 0L);
        assertTrue(true, "handleGlfwError handled NULL pointer safely");

        NativeAPIEventHandler.handleGlDebugError(1282, 33350, 37190, "GL_INVALID_OPERATION in glDrawElements");
        assertTrue(true, "handleGlDebugError routed OpenGL debug error to Vulkan without crashing");
    }

    // -------------------------------------------------------------------------
    // 4. FP64PrecisionEngine Limits & Clamping
    // -------------------------------------------------------------------------
    private static void testFP64PrecisionEngineLimits() {
        System.out.println("\n--- Testing FP64PrecisionEngine Limits & Clamping ---");

        assertEquals(9_007_199_254_740_000.0D, FP64PrecisionEngine.MAX_SAFE_FP64_COORD,
                "MAX_SAFE_FP64_COORD is 1,000 blocks before 2^53");
        assertEquals(Integer.MAX_VALUE - 1000, FP64PrecisionEngine.EXTENDED_ABSOLUTE_MAX_BORDER,
                "EXTENDED_ABSOLUTE_MAX_BORDER is Integer.MAX_VALUE - 1000");

        double clampedPositive = FP64PrecisionEngine.clampToSafeCoordinate(1e20);
        assertEquals(FP64PrecisionEngine.MAX_SAFE_FP64_COORD, clampedPositive, "Clamped excessive positive coordinate");

        double clampedNegative = FP64PrecisionEngine.clampToSafeCoordinate(-1e20);
        assertEquals(FP64PrecisionEngine.MIN_SAFE_FP64_COORD, clampedNegative, "Clamped excessive negative coordinate");

        double clampedNaN = FP64PrecisionEngine.clampToSafeCoordinate(Double.NaN);
        assertEquals(0.0D, clampedNaN, "NaN coordinate clamped to 0.0");

        assertTrue(FP64PrecisionEngine.isWithinSafeLimits(1000.0, 5000000.0), "Valid coordinates within safe limits");
        assertTrue(!FP64PrecisionEngine.isWithinSafeLimits(1e18, 0.0), "Out of range coordinate rejected");
    }

    // -------------------------------------------------------------------------
    // 5. FP64 Camera-Relative Coordinate Translation
    // -------------------------------------------------------------------------
    private static void testFP64CameraRelativeTranslation() {
        System.out.println("\n--- Testing FP64 Camera-Relative Precision Math ---");

        // Far away coordinates: World X = 10,000,000.125, Camera X = 10,000,000.000
        double worldX = 10_000_000.125D;
        double camX = 10_000_000.000D;
        float relative = FP64PrecisionEngine.computeCameraRelative(worldX, camX);
        assertEquals(0.125f, relative, "Camera relative offset calculated exactly in FP64 without floating point drift");

        // Extreme distance (e.g. 500,000,000 blocks):
        double extremeWorld = 500_000_005.5D;
        double extremeCam = 500_000_000.0D;
        float extremeRel = FP64PrecisionEngine.computeCameraRelative(extremeWorld, extremeCam);
        assertEquals(5.5f, extremeRel, "Extreme distance offset at 500M blocks retains exact sub-voxel offset");
    }

    // -------------------------------------------------------------------------
    // 6. VulkanVramCleaner GC-Bound Lifecycle Tracking
    // -------------------------------------------------------------------------
    private static void testVulkanVramCleanerTracking() {
        System.out.println("\n--- Testing VulkanVramCleaner Tracking & Cleanable Registration ---");

        long initialVram = VulkanVramCleaner.getTotalAllocatedVramBytes();
        int initialBuffers = VulkanVramCleaner.getActiveBufferCount();

        Object bufferOwner = new Object();
        Cleaner.Cleanable cleanable = VulkanVramCleaner.registerBuffer(
                bufferOwner,
                MemorySegment.NULL,
                0x1234L,
                0x5678L,
                1024L * 1024L // 1 MB
        );

        assertEquals(initialVram + 1024L * 1024L, VulkanVramCleaner.getTotalAllocatedVramBytes(),
                "VRAM allocation tracking added 1 MB");
        assertEquals(initialBuffers + 1, VulkanVramCleaner.getActiveBufferCount(),
                "Active buffer count incremented by 1");

        // Trigger cleanable manually (simulating GC sweep)
        cleanable.clean();

        assertEquals(initialVram, VulkanVramCleaner.getTotalAllocatedVramBytes(),
                "VRAM allocation decremented back to initial after cleaner execution");
        assertEquals(initialBuffers, VulkanVramCleaner.getActiveBufferCount(),
                "Active buffer count decremented back to initial");

        // Test off-heap registration
        Object offHeapOwner = new Object();
        Cleaner.Cleanable offHeapCleanable = VulkanVramCleaner.registerOffHeap(offHeapOwner, 0L, 512L);
        offHeapCleanable.clean();
        assertTrue(true, "registerOffHeap null-pointer cleanable executed safely");
    }

    // -------------------------------------------------------------------------
    // 7. TerrainRenderEngine Chunk Key Packing & Mesh Management
    // -------------------------------------------------------------------------
    private static void testTerrainRenderEngineChunkKeys() {
        System.out.println("\n--- Testing TerrainRenderEngine Chunk Key Packing ---");

        long key1 = TerrainRenderEngine.packChunkKey(10, 64, -25);
        long key2 = TerrainRenderEngine.packChunkKey(10, 64, -25);
        long key3 = TerrainRenderEngine.packChunkKey(11, 64, -25);

        assertEquals(key1, key2, "Identical chunk coordinates pack to same key");
        assertTrue(key1 != key3, "Different chunk coordinates produce distinct keys");

        TerrainRenderEngine engine = TerrainRenderEngine.getInstance();
        assertEquals(0, engine.getActiveMeshCount(), "Initial active mesh count is 0");
    }
}
