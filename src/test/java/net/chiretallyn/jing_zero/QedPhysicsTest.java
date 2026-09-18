package net.chiretallyn.jing_zero;

import net.chiretallyn.jing_zero.math.QuadFp32;
import net.chiretallyn.jing_zero.physics.BlockEMProperties;
import net.chiretallyn.jing_zero.physics.ContinuousQuantumPhoton;
import net.chiretallyn.jing_zero.physics.PhotonManager;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;

public class QedPhysicsTest {

    public static void main(String[] args) {
        System.out.println("=== Starting QED & Continuous Spectrum Verification ===");

        // 1. Verify QuadFp32
        QuadFp32 a = new QuadFp32(1.23456789f);
        QuadFp32 b = new QuadFp32(9.87654321f);
        QuadFp32 sum = a.add(b);
        QuadFp32 prod = a.multiply(b);
        QuadFp32 div = prod.divide(b);

        System.out.println("QuadFp32 a = " + a);
        System.out.println("QuadFp32 b = " + b);
        System.out.println("QuadFp32 sum = " + sum);
        System.out.println("QuadFp32 prod = " + prod);
        System.out.println("QuadFp32 div (prod / b) = " + div);

        double diff = Math.abs(div.toDouble() - a.toDouble());
        if (diff > 1.0e-6) {
            throw new AssertionError("QuadFp32 division accuracy failed: diff = " + diff);
        }
        System.out.println("[PASS] QuadFp32 arithmetic validated (diff = " + diff + ")");

        // 2. Verify Panama MemoryLayout 40-byte exact sizes
        if (BlockEMProperties.LAYOUT.byteSize() != 40) {
            throw new AssertionError("BlockEMProperties layout size mismatch: " + BlockEMProperties.LAYOUT.byteSize() + " != 40");
        }
        if (ContinuousQuantumPhoton.LAYOUT.byteSize() != 40) {
            throw new AssertionError("ContinuousQuantumPhoton layout size mismatch: " + ContinuousQuantumPhoton.LAYOUT.byteSize() + " != 40");
        }
        System.out.println("[PASS] GPU 40-byte StructuredBuffer MemoryLayouts validated.");

        // 3. Verify MemorySegment Read/Write
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment segment = arena.allocate(BlockEMProperties.LAYOUT);
            BlockEMProperties props = BlockEMProperties.LEAD_SHIELD;
            props.writeToSegment(segment, 0);
            BlockEMProperties readBack = BlockEMProperties.readFromSegment(segment, 0);

            if (readBack.gammaAbs() != props.gammaAbs() || readBack.xrayAbs() != props.xrayAbs()) {
                throw new AssertionError("BlockEMProperties memory segment round-trip failed.");
            }
            System.out.println("[PASS] BlockEMProperties Panama FFM read/write validated.");
        }

        // 4. Verify Continuous Spectrum & CIE 1931 RGB
        float lambdaRed = 650.0f;
        float lambdaGreen = 532.0f;
        float lambdaBlue = 450.0f;

        float[] rgbRed = PhotonManager.cie1931WavelengthToRGB(lambdaRed);
        float[] rgbGreen = PhotonManager.cie1931WavelengthToRGB(lambdaGreen);
        float[] rgbBlue = PhotonManager.cie1931WavelengthToRGB(lambdaBlue);

        System.out.printf("650nm Red:   R=%.3f, G=%.3f, B=%.3f%n", rgbRed[0], rgbRed[1], rgbRed[2]);
        System.out.printf("532nm Green: R=%.3f, G=%.3f, B=%.3f%n", rgbGreen[0], rgbGreen[1], rgbGreen[2]);
        System.out.printf("450nm Blue:  R=%.3f, G=%.3f, B=%.3f%n", rgbBlue[0], rgbBlue[1], rgbBlue[2]);

        if (rgbRed[0] <= rgbRed[1] || rgbRed[0] <= rgbRed[2]) {
            throw new AssertionError("CIE 1931 red dominant check failed.");
        }
        if (rgbGreen[1] <= rgbGreen[0] || rgbGreen[1] <= rgbGreen[2]) {
            throw new AssertionError("CIE 1931 green dominant check failed.");
        }
        if (rgbBlue[2] <= rgbBlue[0] || rgbBlue[2] <= rgbBlue[1]) {
            throw new AssertionError("CIE 1931 blue dominant check failed.");
        }
        System.out.println("[PASS] CIE 1931 continuous spectral color conversion validated.");

        // 5. Verify Photon Energy (E = h*c / lambda)
        float energy500nm = PhotonManager.computePhotonEnergyEV(Math.log10(500.0f) > 0 ? (float)Math.log10(500.0f) : 2.69897f);
        // E = 1239.84 / 500 = ~2.48 eV
        System.out.printf("Photon energy at 500nm = %.4f eV (Expected ~2.48 eV)%n", energy500nm);
        if (Math.abs(energy500nm - 2.47968f) > 0.05f) {
            throw new AssertionError("Photon energy eV calculation mismatch.");
        }
        System.out.println("[PASS] Continuous photon energy eV calculation validated.");

        // 6. Verify Voxel Energy & Thermal Processing (8-way SIMD unrolled loop)
        int[] rawGpuEnergies = new int[16];
        float[] temperatures = new float[16];
        for (int i = 0; i < 16; i++) {
            rawGpuEnergies[i] = 1000; // 1000 mJ = 1.0 Joule
            temperatures[i] = 20.0f;   // 20 deg C
        }
        float heatCapacity = 1.0f; // 1 J / K
        PhotonManager.processAbsorbedEnergyBuffer(rawGpuEnergies, temperatures, heatCapacity);

        for (int i = 0; i < 16; i++) {
            // deltaT = 1.0 J / 1.0 J/K = 1.0 K -> temp = 21.0 C
            if (Math.abs(temperatures[i] - 21.0f) > 1.0e-4) {
                throw new AssertionError("Thermal update mismatch at index " + i + ": " + temperatures[i]);
            }
        }
        System.out.println("[PASS] 100 TPS Voxel thermal energy deposition SIMD processing validated.");

        System.out.println("=== ALL QED & CONTINUOUS SPECTRUM TESTS PASSED SUCCESSFULLY! ===");
    }
}
