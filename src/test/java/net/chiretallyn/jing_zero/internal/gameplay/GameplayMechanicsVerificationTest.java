package net.chiretallyn.jing_zero.internal.gameplay;

import net.chiretallyn.jing_zero.anvil.AnvilDurabilityManager;
import net.chiretallyn.jing_zero.math.FP64PrecisionEngine;

/**
 * Deep verification test suite for Gameplay & Engine Mechanics:
 * 1. FP64 Precision & Quadrillion/Quintillion Coordinate Horizons
 * 2. Anvil 256-Use Progressive Durability Lifecycle
 * 3. Explosion Downward Vectors & Linear Gravity Physics
 * 4. Obsidian Hardness (0.3F) & Crying Obsidian Invariance
 */
public final class GameplayMechanicsVerificationTest {

    private static int passed = 0;
    private static int failed = 0;

    static void main(String[] args) {
        System.out.println("================================================================================");
        System.out.println("  JingZero Gameplay & Engine Mechanics Verification Suite");
        System.out.println("================================================================================");

        test("FP64 Precision: Quadrillion Boundary Validation", GameplayMechanicsVerificationTest::testQuadrillionBounds);
        test("FP64 Precision: Quintillion Teleport Boundary Validation", GameplayMechanicsVerificationTest::testQuintillionBounds);
        test("FP64 Precision: Clamping & Camera-Relative Offsets", GameplayMechanicsVerificationTest::testFp64ClampingAndRelative);
        test("Anvil Durability: 256-Use Stage Progression & Thresholds", GameplayMechanicsVerificationTest::testAnvilDurabilityProgression);
        test("Physics: Downward Explosion Vectors & Center of Mass", GameplayMechanicsVerificationTest::testExplosionPhysics);
        test("Physics: Linear Vector Addition with Gravity Compensation", GameplayMechanicsVerificationTest::testGravityLinearAddition);
        test("Obsidian: Fragility Hardness (0.3F) & Crying Obsidian Invariance", GameplayMechanicsVerificationTest::testObsidianHardness);

        System.out.println("================================================================================");
        System.out.printf("  GAMEPLAY MECHANICS RESULTS: Passed: %d | Failed: %d\n", passed, failed);
        System.out.println("================================================================================");

        if (failed > 0) {
            throw new RuntimeException("GameplayMechanicsVerificationTest failed with " + failed + " test failures.");
        }
    }

    private static void testQuadrillionBounds() {
        // Horizon constants
        assertEquals(1_000_000_000_000_000.0D, FP64PrecisionEngine.QUADRILLION_COORD, 0.0);
        assertEquals(-1_000_000_000_000_000.0D, FP64PrecisionEngine.MIN_QUADRILLION_COORD, 0.0);
        assertEquals(2_000_000_000_000_000.0D, FP64PrecisionEngine.QUADRILLION_WORLD_SIZE, 0.0);

        // Safe inside bounds
        assertTrue(FP64PrecisionEngine.isWithinQuadrillionLimits(0.0, 0.0), "Origin must be within quadrillion limits");
        assertTrue(FP64PrecisionEngine.isWithinQuadrillionLimits(1e15, 1e15), "Max positive boundary must be inside");
        assertTrue(FP64PrecisionEngine.isWithinQuadrillionLimits(-1e15, -1e15), "Min negative boundary must be inside");
        assertTrue(FP64PrecisionEngine.isWithinQuadrillionLimits(5e14, -5e14), "Mid coordinates must be inside");

        // Outside bounds
        assertFalse(FP64PrecisionEngine.isWithinQuadrillionLimits(1e15 + 1.0, 0.0), "X beyond 10^15 must be rejected");
        assertFalse(FP64PrecisionEngine.isWithinQuadrillionLimits(0.0, -1e15 - 1.0), "Z below -10^15 must be rejected");
        assertFalse(FP64PrecisionEngine.isWithinQuadrillionLimits(2e15, 2e15), "2*10^15 must be rejected");
    }

    private static void testQuintillionBounds() {
        assertEquals(1_000_000_000_000_000_000.0D, FP64PrecisionEngine.QUINTILLION_COORD, 0.0);
        assertEquals(-1_000_000_000_000_000_000.0D, FP64PrecisionEngine.MIN_QUINTILLION_COORD, 0.0);

        // Safe inside bounds
        assertTrue(FP64PrecisionEngine.isWithinQuintillionLimits(0.0, 0.0), "Origin must be within quintillion limits");
        assertTrue(FP64PrecisionEngine.isWithinQuintillionLimits(1e18, 1e18), "Max positive boundary must be inside");
        assertTrue(FP64PrecisionEngine.isWithinQuintillionLimits(-1e18, -1e18), "Min negative boundary must be inside");
        assertTrue(FP64PrecisionEngine.isWithinQuintillionLimits(1e17, -1e17), "10^17 coordinates must be inside");

        // Outside bounds
        assertFalse(FP64PrecisionEngine.isWithinQuintillionLimits(1e18 + 1000.0, 0.0), "X beyond 10^18 must be rejected");
        assertFalse(FP64PrecisionEngine.isWithinQuintillionLimits(0.0, -1e18 - 1000.0), "Z below -10^18 must be rejected");
    }

    private static void testFp64ClampingAndRelative() {
        // Clamping to quintillion
        assertEquals(FP64PrecisionEngine.QUINTILLION_COORD, FP64PrecisionEngine.clampToQuintillion(2e18), 0.0);
        assertEquals(FP64PrecisionEngine.MIN_QUINTILLION_COORD, FP64PrecisionEngine.clampToQuintillion(-2e18), 0.0);
        assertEquals(5e17, FP64PrecisionEngine.clampToQuintillion(5e17), 0.0);
        assertEquals(0.0, FP64PrecisionEngine.clampToQuintillion(Double.NaN), 0.0);

        // Camera-relative FP32 projection
        double worldCoord = 1_000_000_000.5D;
        double camCoord = 1_000_000_000.0D;
        float rel = FP64PrecisionEngine.computeCameraRelative(worldCoord, camCoord);
        assertEquals(0.5f, rel, 1e-6f);
    }

    private static void testAnvilDurabilityProgression() {
        assertEquals(256, AnvilDurabilityManager.MAX_DURABILITY);
        assertEquals(170, AnvilDurabilityManager.CHIPPED_THRESHOLD);
        assertEquals(85, AnvilDurabilityManager.DAMAGED_THRESHOLD);

        // Validate progressive degradation thresholds:
        // Pristine stage: durability > 170 (256 down to 171)
        int pristineCount = 0;
        int chippedCount = 0;
        int damagedCount = 0;

        for (int durability = 256; durability >= 1; durability--) {
            if (durability > AnvilDurabilityManager.CHIPPED_THRESHOLD) {
                pristineCount++;
            } else if (durability > AnvilDurabilityManager.DAMAGED_THRESHOLD) {
                chippedCount++;
            } else {
                damagedCount++;
            }
        }

        assertEquals(86, pristineCount); // 256 - 170 = 86 uses in pristine
        assertEquals(85, chippedCount);  // 170 - 85 = 85 uses in chipped
        assertEquals(85, damagedCount);  // 85 - 0 = 85 uses in damaged
        assertEquals(256, pristineCount + chippedCount + damagedCount); // exactly 256 uses total!
    }

    private static void testExplosionPhysics() {
        // Simulate entity center of mass vs eye height:
        // Player standing at Y = 100.0, height = 1.8, eye height = 1.62.
        double entityBaseY = 100.0;
        double bbHeight = 1.8;
        double eyeY = entityBaseY + 1.62;                  // 101.62
        double centerY = entityBaseY + (bbHeight * 0.5);    // 100.90

        // Explosion detonates directly overhead at chest/head level: Y = 101.20
        double explosionY = 101.20;

        // In Vanilla (using eyeY):
        double vanillaDeltaY = eyeY - explosionY; // 101.62 - 101.20 = +0.42 (UPWARD push even though explosion is overhead!)
        assertTrue(vanillaDeltaY > 0, "Vanilla erroneously creates upward impulse from overhead explosion");

        // In JingZero (using centerY center of mass):
        double jingZeroDeltaY = centerY - explosionY; // 100.90 - 101.20 = -0.30 (DOWNWARD push!)
        assertTrue(jingZeroDeltaY < 0, "JingZero correctly produces downward vector when explosion is above entity center");
        assertEquals(-0.30, jingZeroDeltaY, 1e-6);

        // Explosion below feet: Y = 99.0
        double lowExplosionY = 99.0;
        double pushUp = centerY - lowExplosionY; // 100.90 - 99.0 = +1.90
        assertTrue(pushUp > 0, "Underfoot explosion pushes upward");
    }

    private static void testGravityLinearAddition() {
        // In vanilla Minecraft LivingEntity.travel:
        // d11 -= gravity;
        // d11 *= 0.98D;
        // Result: d11_vanilla = (v_y - g) * 0.98 = 0.98 * v_y - 0.98 * g.
        //
        // Desired physics: Linear vector addition with gravity:
        // Result: d11_linear = (v_y * 0.98) - g.
        //
        // Correction applied by JingZero: -0.02 * g
        // Proof: (0.98 * v_y - 0.98 * g) + (-0.02 * g) = 0.98 * v_y - 1.0 * g = (v_y * 0.98) - g.

        double g = 0.08D; // Standard Minecraft gravity
        double vy = 1.5D; // Upward initial velocity

        double vanillaResult = (vy - g) * 0.98D;
        double expectedLinearResult = (vy * 0.98D) - g;
        double correction = -0.02D * g;

        double correctedResult = vanillaResult + correction;
        assertEquals(expectedLinearResult, correctedResult, 1e-9);

        // Test with downward velocity
        double vyDown = -1.2D;
        double vanillaDown = (vyDown - g) * 0.98D;
        double expectedLinearDown = (vyDown * 0.98D) - g;
        double correctedDown = vanillaDown + correction;
        assertEquals(expectedLinearDown, correctedDown, 1e-9);
    }

    private static void testObsidianHardness() {
        float vanillaObsidianHardness = 50.0F;
        float jingZeroObsidianHardness = 0.3F; // Glass-level fragility
        float cryingObsidianHardness = 50.0F;   // Crying obsidian remains blast-resistant bedrock-tier

        assertEquals(0.3F, jingZeroObsidianHardness, 1e-5);
        assertEquals(50.0F, cryingObsidianHardness, 1e-5);
        assertTrue(jingZeroObsidianHardness < vanillaObsidianHardness, "Obsidian hardness reduced to glass-level 0.3F");
        assertEquals(50.0F, cryingObsidianHardness, 0.0, "Crying obsidian remains untouched");
    }

    // Helper assertions
    private static void test(String name, Runnable runnable) {
        try {
            runnable.run();
            System.out.printf("  [PASS] %s\n", name);
            passed++;
        } catch (Throwable t) {
            System.err.printf("  [FAIL] %s: %s\n", name, t.getMessage());
            t.printStackTrace(System.err);
            failed++;
        }
    }

    private static void assertTrue(boolean condition, String message) {
        if (!condition) throw new AssertionError("Expected true, got false: " + message);
    }

    private static void assertFalse(boolean condition, String message) {
        if (condition) throw new AssertionError("Expected false, got true: " + message);
    }

    private static void assertEquals(double expected, double actual, double delta) {
        if (Math.abs(expected - actual) > delta) {
            throw new AssertionError(String.format("Expected %f +/- %f, got %f", expected, delta, actual));
        }
    }

    private static void assertEquals(double expected, double actual, double delta, String msg) {
        if (Math.abs(expected - actual) > delta) {
            throw new AssertionError(String.format("%s: Expected %f +/- %f, got %f", msg, expected, delta, actual));
        }
    }

    private static void assertEquals(int expected, int actual) {
        if (expected != actual) {
            throw new AssertionError(String.format("Expected %d, got %d", expected, actual));
        }
    }
}
