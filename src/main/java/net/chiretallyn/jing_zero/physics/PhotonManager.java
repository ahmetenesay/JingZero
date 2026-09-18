package net.chiretallyn.jing_zero.physics;

import net.chiretallyn.jing_zero.math.QuadFp32;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/**
 * High-Performance Quantum Electromagnetic Photon & Thermal Compute Bridge.
 * Translates GPU Compute Shader energy depositions into 100 TPS voxel thermodynamics.
 */
public final class PhotonManager {

    private PhotonManager() {}

    public static final float PLANCK_CONSTANT_EV_S = 4.135667696e-15f;
    public static final float SPEED_OF_LIGHT_M_S  = 299792458.0f;
    public static final float PLANCK_C_EV_NM      = 1239.841984f; // h * c in eV * nm

    public static final float FINE_STRUCTURE_ALPHA = 0.0072973525693f;
    public static final float ELECTRON_MASS_EV     = 510998.95f;
    public static final float COMPTON_LAMBDA_NM    = 0.0024263177f;
    public static final float SCHWINGER_CRIT_E_VM  = 1.32e18f;
    public static final float SCHWINGER_CRIT_B_T   = 4.41e9f;

    public static final float LOG10_LAMBDA_MIN = -3.0f; // 0.001 nm (Gamma)
    public static final float LOG10_LAMBDA_MAX = 13.0f; // 10 km (VLF Radio)

    // =========================================================================
    // Continuous Wavelength & Energy Conversions
    // =========================================================================

    public static float wavelengthToLog10(float lambdaNm) {
        float clamped = Math.clamp(lambdaNm, 0.001f, 1.0e13f);
        return (float) Math.log10(clamped);
    }

    public static float log10ToWavelength(float log10Lambda) {
        float clamped = Math.clamp(log10Lambda, LOG10_LAMBDA_MIN, LOG10_LAMBDA_MAX);
        return (float) Math.pow(10.0, clamped);
    }

    public static QuadFp32 computePhotonEnergyEV(QuadFp32 log10Lambda) {
        double clamped = Math.clamp(log10Lambda.toDouble(), -3.0, 13.0);
        double lambdaNm = Math.pow(10.0, clamped);
        return new QuadFp32(PLANCK_C_EV_NM).divide(new QuadFp32(Math.max(1.0e-5, lambdaNm)));
    }

    public static float computePhotonEnergyEV(float log10Lambda) {
        float lambdaNm = log10ToWavelength(log10Lambda);
        return PLANCK_C_EV_NM / Math.max(1.0e-5f, lambdaNm);
    }

    // =========================================================================
    // CIE 1931 Continuous Spectral Wavelength to RGB Converter
    // =========================================================================

    /**
     * Converts a single continuous wavelength in nanometers (380nm - 780nm)
     * into precise Linear sRGB color coordinates via analytical CIE 1931 color matching fits (Wyman et al. 2013).
     *
     * @param lambdaNm Continuous wavelength in nanometers
     * @return float[3] containing {r, g, b} in linear sRGB space
     */
    public static float[] cie1931WavelengthToRGB(float lambdaNm) {
        if (lambdaNm < 380.0f || lambdaNm > 780.0f) {
            return new float[]{0.0f, 0.0f, 0.0f};
        }

        // Analytical Gaussian approximations of CIE 1931 Color Matching Functions
        float x = 0.362f * (float) Math.exp(-0.5f * Math.pow((lambdaNm - 442.0f) * (lambdaNm < 442.0f ? 0.0624f : 0.0374f), 2.0f))
                + 1.056f * (float) Math.exp(-0.5f * Math.pow((lambdaNm - 599.8f) * (lambdaNm < 599.8f ? 0.0264f : 0.0323f), 2.0f))
                - 0.065f * (float) Math.exp(-0.5f * Math.pow((lambdaNm - 501.1f) * (lambdaNm < 501.1f ? 0.0490f : 0.0382f), 2.0f));

        float y = 0.821f * (float) Math.exp(-0.5f * Math.pow((lambdaNm - 568.8f) * (lambdaNm < 568.8f ? 0.0213f : 0.0247f), 2.0f))
                + 0.286f * (float) Math.exp(-0.5f * Math.pow((lambdaNm - 530.9f) * (lambdaNm < 530.9f ? 0.0613f : 0.0322f), 2.0f));

        float z = 1.217f * (float) Math.exp(-0.5f * Math.pow((lambdaNm - 437.0f) * (lambdaNm < 437.0f ? 0.0845f : 0.0278f), 2.0f))
                + 0.681f * (float) Math.exp(-0.5f * Math.pow((lambdaNm - 459.0f) * (lambdaNm < 459.0f ? 0.0385f : 0.0725f), 2.0f));

        // CIE XYZ to Linear sRGB Matrix
        float r =  3.2404542f * x - 1.5371385f * y - 0.4985314f * z;
        float g = -0.9692660f * x + 1.8760108f * y + 0.0415560f * z;
        float b =  0.0556434f * x - 0.2040259f * y + 1.0572252f * z;

        return new float[]{Math.max(0.0f, r), Math.max(0.0f, g), Math.max(0.0f, b)};
    }

    // =========================================================================
    // Voxel Energy & Thermodynamics Processing (100 TPS)
    // =========================================================================

    /**
     * Processes raw GPU energy depositions (in milliJoules) and updates voxel temperatures.
     * Uses 8-way AVX2-aligned unrolled loop for zero-overhead native SIMD auto-vectorization.
     */
    public static void processAbsorbedEnergyBuffer(int[] rawGpuBuffer, float[] voxelTemperatures, float specificHeatCapacity) {
        if (rawGpuBuffer == null || voxelTemperatures == null) return;
        int len = Math.min(rawGpuBuffer.length, voxelTemperatures.length);
        float invCapacity = 0.001f / Math.max(0.1f, specificHeatCapacity);

        int i = 0;
        int unrollLimit = len - (len & 7); // 8-element blocks
        for (; i < unrollLimit; i += 8) {
            int e0 = rawGpuBuffer[i];
            int e1 = rawGpuBuffer[i + 1];
            int e2 = rawGpuBuffer[i + 2];
            int e3 = rawGpuBuffer[i + 3];
            int e4 = rawGpuBuffer[i + 4];
            int e5 = rawGpuBuffer[i + 5];
            int e6 = rawGpuBuffer[i + 6];
            int e7 = rawGpuBuffer[i + 7];

            if (e0 > 0) voxelTemperatures[i]     += e0 * invCapacity;
            if (e1 > 0) voxelTemperatures[i + 1] += e1 * invCapacity;
            if (e2 > 0) voxelTemperatures[i + 2] += e2 * invCapacity;
            if (e3 > 0) voxelTemperatures[i + 3] += e3 * invCapacity;
            if (e4 > 0) voxelTemperatures[i + 4] += e4 * invCapacity;
            if (e5 > 0) voxelTemperatures[i + 5] += e5 * invCapacity;
            if (e6 > 0) voxelTemperatures[i + 6] += e6 * invCapacity;
            if (e7 > 0) voxelTemperatures[i + 7] += e7 * invCapacity;
        }

        // Tail loop
        for (; i < len; i++) {
            int rawEnergy = rawGpuBuffer[i];
            if (rawEnergy > 0) {
                voxelTemperatures[i] += rawEnergy * invCapacity;
            }
        }
    }

    /**
     * Zero-copy native Panama MemorySegment thermodynamic processor.
     * Directly processes Vulkan mapped staging buffers without Java heap arrays.
     */
    public static void processAbsorbedEnergyBuffer(MemorySegment rawGpuSegment, MemorySegment voxelTempSegment, int voxelCount, float specificHeatCapacity) {
        if (rawGpuSegment == null || voxelTempSegment == null || voxelCount <= 0) return;
        float invCapacity = 0.001f / Math.max(0.1f, specificHeatCapacity);

        for (int i = 0; i < voxelCount; i++) {
            long offset = (long) i * 4;
            int rawEnergy = rawGpuSegment.get(ValueLayout.JAVA_INT, offset);
            if (rawEnergy > 0) {
                float currentTemp = voxelTempSegment.get(ValueLayout.JAVA_FLOAT, offset);
                voxelTempSegment.set(ValueLayout.JAVA_FLOAT, offset, currentTemp + (rawEnergy * invCapacity));
            }
        }
    }
}
