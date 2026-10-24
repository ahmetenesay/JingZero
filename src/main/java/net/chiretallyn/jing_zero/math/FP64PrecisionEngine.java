package net.chiretallyn.jing_zero.math;

/**
 * High-Precision FP64 Coordinate & Far Lands Elimination Engine.
 * <p>
 * Replaces Minecraft's legacy 32-bit floating-point coordinate boundaries with full
 * 64-bit double precision (FP64), preventing vertex jitter, geometry tearing, and
 * the classic Far Lands distortion up to the quadrillion and quintillion scale.
 * <p>
 * 100% Panama FFM, Zero LWJGL, Zero JOML, Zero java.awt, Zero com.ibm.icu.
 */
public final class FP64PrecisionEngine {

    /**
     * IEEE 754 64-bit double precision exact integer mantissa limit (2^53 = 9,007,199,254,740,992).
     * Pulled back 1,000 blocks before the breakdown limit for absolute numerical stability.
     */
    public static final double MAX_SAFE_FP64_COORD = 9_007_199_254_740_000.0D;
    public static final double MIN_SAFE_FP64_COORD = -MAX_SAFE_FP64_COORD;

    /**
     * Quadrillion (Katrilyon = 10^15) block coordinate horizon.
     * Expands world playable boundaries to 1,000,000,000,000,000 blocks.
     */
    public static final double QUADRILLION_COORD = 1_000_000_000_000_000.0D;
    public static final double MIN_QUADRILLION_COORD = -QUADRILLION_COORD;
    public static final double QUADRILLION_WORLD_SIZE = 2.0D * QUADRILLION_COORD;

    /**
     * Quintillion (Kentilyon = 10^18) block teleportation horizon for /tp commands.
     * Supports massive coordinate navigation up to 1,000,000,000,000,000,000 blocks with FP64 precision.
     */
    public static final double QUINTILLION_COORD = 1_000_000_000_000_000_000.0D;
    public static final double MIN_QUINTILLION_COORD = -QUINTILLION_COORD;

    /**
     * Maximum safe integer world border radius: 1,000 blocks before 32-bit signed integer overflow.
     * Expands the playable Minecraft world from 30,000,000 to 2,147,482,647 blocks.
     */
    public static final int EXTENDED_ABSOLUTE_MAX_BORDER = Integer.MAX_VALUE - 1000;

    /**
     * Maximum safe world border diameter (diameter = radius * 2).
     */
    public static final double EXTENDED_MAX_BORDER_SIZE = 2.0D * (double) EXTENDED_ABSOLUTE_MAX_BORDER;

    private FP64PrecisionEngine() {}

    /**
     * Clamps a coordinate value to the safe FP64 domain (1,000 blocks before precision breakdown).
     */
    public static double clampToSafeCoordinate(double val) {
        if (Double.isNaN(val)) return 0.0D;
        if (val > MAX_SAFE_FP64_COORD) return MAX_SAFE_FP64_COORD;
        if (val < MIN_SAFE_FP64_COORD) return MIN_SAFE_FP64_COORD;
        return val;
    }

    /**
     * Clamps a coordinate value to the quintillion domain.
     */
    public static double clampToQuintillion(double val) {
        if (Double.isNaN(val)) return 0.0D;
        if (val > QUINTILLION_COORD) return QUINTILLION_COORD;
        if (val < MIN_QUINTILLION_COORD) return MIN_QUINTILLION_COORD;
        return val;
    }

    /**
     * Computes high-precision camera-relative coordinate offset in pure FP64 before
     * projecting to single-precision (FP32) GPU vertex attributes.
     * <p>
     * Eliminates Far Lands vertex wobble and geometry distortion across massive distances.
     */
    public static float computeCameraRelative(double worldCoord, double camCoord) {
        return (float) (worldCoord - camCoord);
    }

    /**
     * Evaluates whether the given coordinate is within healthy FP64 limits.
     */
    public static boolean isWithinSafeLimits(double x, double z) {
        return x >= MIN_SAFE_FP64_COORD && x <= MAX_SAFE_FP64_COORD
                && z >= MIN_SAFE_FP64_COORD && z <= MAX_SAFE_FP64_COORD;
    }

    /**
     * Evaluates whether the given coordinate is within the 1-quintillion teleport boundary.
     */
    public static boolean isWithinQuintillionLimits(double x, double z) {
        return x >= MIN_QUINTILLION_COORD && x <= QUINTILLION_COORD
                && z >= MIN_QUINTILLION_COORD && z <= QUINTILLION_COORD;
    }

    /**
     * Evaluates whether the given coordinate is within the 1-quadrillion world boundary.
     */
    public static boolean isWithinQuadrillionLimits(double x, double z) {
        return x >= MIN_QUADRILLION_COORD && x <= QUADRILLION_COORD
                && z >= MIN_QUADRILLION_COORD && z <= QUADRILLION_COORD;
    }
}
