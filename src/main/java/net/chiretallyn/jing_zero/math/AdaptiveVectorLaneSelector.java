package net.chiretallyn.jing_zero.math;

import jdk.incubator.vector.ByteVector;
import jdk.incubator.vector.DoubleVector;
import jdk.incubator.vector.FloatVector;
import jdk.incubator.vector.IntVector;
import jdk.incubator.vector.VectorSpecies;
import net.chiretallyn.jing_zero.threading.CpuArchitecture;
import net.chiretallyn.jing_zero.threading.CpuIsaCapabilities;

/**
 * <h1>AdaptiveVectorLaneSelector</h1>
 * Workload-Aware SIMD Bit-Width Optimizer for Java 25 Vector API ({@code jdk.incubator.vector}).
 * <p>
 * Solves the classic SIMD anti-pattern of blindly forcing 512-bit ({@code SPECIES_512}) registers
 * onto tiny 3- or 4-element workloads (which wastes 75%–87.5% of vector lanes and triggers CPU
 * AVX-512 voltage/frequency downclocking).
 * <p>
 * Selection rules (always bounded by both detected CPU ISA and JVM runtime {@code SPECIES_PREFERRED}):
 * <ul>
 *   <li><b>Tiny fixed vectors (e.g. 4x FP32 / 4x INT32 ARGB / 4x4 matrix column = 16 bytes):</b>
 *       Strictly selects {@code 128-bit} ({@code SSE4.2 / NEON}) for <b>100% lane occupancy</b>.</li>
 *   <li><b>3D FP64 geometry (e.g. {@code Vec3}, {@code AABB} 3-element bounds = 24 bytes):</b>
 *       Selects {@code 256-bit} ({@code AVX2}, 4 lanes = 75% occupancy in one YMM register) when available,
 *       otherwise {@code 128-bit}; <b>NEVER</b> promotes to {@code 512-bit}.</li>
 *   <li><b>Medium slices (32–127 bytes, e.g. 6 Frustum planes or 8–31 floats/ints):</b>
 *       Selects {@code 256-bit} ({@code AVX2}) if supported, otherwise {@code 128-bit}; <b>NEVER</b> {@code 512-bit}.</li>
 *   <li><b>Bulk streams ({@code >= 128 bytes} AND at least 2 full 512-bit vector iterations, e.g.
 *       2048-byte {@code DataLayer} light arrays, chunk mesh/index/pixel streams):</b>
 *       Promotes to {@code 512-bit} ONLY when hardware &amp; JVM natively support AVX-512 / AVX10-512,
 *       otherwise stays at {@code 256-bit} (AVX2) or {@code 128-bit} (SSE4.2 / NEON).</li>
 * </ul>
 */
public final class AdaptiveVectorLaneSelector {

    public static final int HARDWARE_MAX_BITS;
    public static final int RUNTIME_PREFERRED_BITS;
    public static final int EFFECTIVE_MAX_BITS;

    /**
     * Pre-resolved optimal species for 4-lane 32-bit operations (RGBA/ARGB pixels, 4x4 columns): strictly 128-bit.
     */
    public static final VectorSpecies<Float> FLOAT_SPECIES_4 = FloatVector.SPECIES_128;
    public static final VectorSpecies<Integer> INT_SPECIES_4 = IntVector.SPECIES_128;

    /**
     * Pre-resolved optimal species for 3D FP64 structs ({@code Vec3}, {@code AABB}): 256-bit on AVX2+, else 128-bit.
     */
    public static final VectorSpecies<Double> DOUBLE_SPECIES_VEC3;

    /**
     * Pre-resolved optimal species for 6-plane {@code Frustum} culling: 256-bit on AVX2+ (6/8 lanes), else 128-bit.
     */
    public static final VectorSpecies<Float> FLOAT_SPECIES_FRUSTUM6;

    /**
     * Pre-resolved optimal species for 2048-byte {@code DataLayer} nibble bulk fill/copy (100% lane occupancy).
     */
    public static final VectorSpecies<Byte> BYTE_SPECIES_BULK2048;

    static {
        CpuIsaCapabilities.SimdTier tier = CpuArchitecture.getSimdTier();
        int hwBits = tier.floatLanes() * 32;
        if (hwBits < 128) hwBits = 128;
        HARDWARE_MAX_BITS = hwBits;

        int prefBits = Math.max(128, FloatVector.SPECIES_PREFERRED.vectorBitSize());
        RUNTIME_PREFERRED_BITS = prefBits;
        EFFECTIVE_MAX_BITS = Math.min(HARDWARE_MAX_BITS, RUNTIME_PREFERRED_BITS);

        DOUBLE_SPECIES_VEC3 = selectDoubleSpecies(3);
        FLOAT_SPECIES_FRUSTUM6 = selectFloatSpecies(6);
        BYTE_SPECIES_BULK2048 = selectByteSpecies(2048);
    }

    private AdaptiveVectorLaneSelector() {
    }

    /**
     * Computes the optimal SIMD register bit width ({@code 64} scalar, {@code 128}, {@code 256}, or {@code 512})
     * for an operation processing {@code elementCount} elements of {@code elementBytes} bytes each.
     */
    public static int selectOptimalBitWidth(int elementCount, int elementBytes) {
        return selectOptimalBitWidth(elementCount, elementBytes, EFFECTIVE_MAX_BITS);
    }

    /**
     * Pure deterministic width solver parameterized by {@code maxHardwareBits} (used both live and in unit tests
     * simulating SSE4.2 / AVX2 / AVX-512 / AVX10-512 CPUs).
     */
    public static int selectOptimalBitWidth(int elementCount, int elementBytes, int maxHardwareBits) {
        int safeElemBytes = Math.max(1, elementBytes);
        int cap = Math.max(128, maxHardwareBits);
        if (elementCount <= 1) {
            return 64;
        }
        long totalBytes = (long) elementCount * safeElemBytes;
        if (totalBytes < 16L) {
            return 64;
        }
        // Exact 128-bit fit (e.g. 4 floats, 4 ints, 2 doubles, 16 bytes): never over-allocate wider registers!
        if (totalBytes <= 16L) {
            return 128;
        }
        // Small 32-bit payloads (5..7 floats/ints) stay 128-bit unless 64-bit 3D vectors (24B) or 6+ planes fit YMM cleanly
        if (totalBytes < 24L) {
            return 128;
        }
        // Medium workloads (24B..127B): 256-bit (AVX2) max, NEVER 512-bit!
        if (totalBytes < 128L) {
            return (cap >= 256) ? 256 : 128;
        }
        // Bulk streams (>= 128 bytes): promote to 512-bit ONLY when hardware supports 512-bit AND
        // payload yields >= 2 full 64-byte ZMM iterations (128+ bytes) so clock scaling pays off.
        if (cap >= 512) {
            return 512;
        }
        return (cap >= 256) ? 256 : 128;
    }

    public static VectorSpecies<Float> selectFloatSpecies(int elementCount) {
        int bits = selectOptimalBitWidth(elementCount, Float.BYTES);
        if (bits >= 512) return FloatVector.SPECIES_512;
        if (bits >= 256) return FloatVector.SPECIES_256;
        return FloatVector.SPECIES_128;
    }

    public static VectorSpecies<Double> selectDoubleSpecies(int elementCount) {
        int bits = selectOptimalBitWidth(elementCount, Double.BYTES);
        if (bits >= 512) return DoubleVector.SPECIES_512;
        if (bits >= 256) return DoubleVector.SPECIES_256;
        return DoubleVector.SPECIES_128;
    }

    public static VectorSpecies<Integer> selectIntSpecies(int elementCount) {
        int bits = selectOptimalBitWidth(elementCount, Integer.BYTES);
        if (bits >= 512) return IntVector.SPECIES_512;
        if (bits >= 256) return IntVector.SPECIES_256;
        return IntVector.SPECIES_128;
    }

    public static VectorSpecies<Byte> selectByteSpecies(int elementCount) {
        int bits = selectOptimalBitWidth(elementCount, Byte.BYTES);
        if (bits >= 512) return ByteVector.SPECIES_512;
        if (bits >= 256) return ByteVector.SPECIES_256;
        return ByteVector.SPECIES_128;
    }

    /**
     * Computes actual lane utilization efficiency {@code [0.0 .. 1.0]} for {@code elementCount} items
     * processed using {@code species}.
     */
    public static double computeLaneUtilization(int elementCount, VectorSpecies<?> species) {
        if (elementCount <= 0 || species == null) return 0.0;
        int lanes = Math.max(1, species.length());
        int fullVectors = (elementCount + lanes - 1) / lanes;
        return (double) elementCount / ((double) fullVectors * lanes);
    }

    public static String describeSelection(int elementCount, int elementBytes) {
        int bits = selectOptimalBitWidth(elementCount, elementBytes);
        int lanes = Math.max(1, bits / (Math.max(1, elementBytes) * 8));
        double util = Math.min(1.0, (double) elementCount / (((elementCount + lanes - 1) / lanes) * (double) lanes));
        return String.format("%dx%dB -> %d-bit (%d lanes, %.0f%% occupancy, hwCap=%d-bit)",
                elementCount, elementBytes, bits, lanes, util * 100.0, EFFECTIVE_MAX_BITS);
    }
}
