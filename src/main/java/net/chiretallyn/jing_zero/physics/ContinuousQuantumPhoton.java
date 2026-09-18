package net.chiretallyn.jing_zero.physics;

import java.lang.foreign.GroupLayout;
import java.lang.foreign.MemoryLayout;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/**
 * Continuous Quantum Photon representation spanning 0.001 nm (Gamma) to 10 km (VLF Radio).
 * Exactly 40 bytes to match StructuredBuffer layout in HLSL/GLSL.
 */
public record ContinuousQuantumPhoton(
    float stokes0, // S0: Total Intensity
    float stokes1, // S1: Linear Horizontal / Vertical
    float stokes2, // S2: Linear ±45°
    float stokes3, // S3: Circular Polarization / Helicity (±1 hbar)
    float log10WavelengthNm, // [-3.0 (Gamma) to +13.0 (VLF Radio)]
    float spectralRadiance,  // Energy density (Watts / m^2 / nm)
    float phase,             // Quantum phase [0, 2pi]
    float coherence,         // First-order spatial coherence |g^(1)| [0..1]
    float bunching_g2,       // Second-order temporal coherence g^(2)(0)
    float topologicalOAM     // OAM charge (l * hbar)
) {

    public static final long BYTE_SIZE = 40;

    public static final GroupLayout LAYOUT = MemoryLayout.structLayout(
        ValueLayout.JAVA_FLOAT.withName("stokes0"),
        ValueLayout.JAVA_FLOAT.withName("stokes1"),
        ValueLayout.JAVA_FLOAT.withName("stokes2"),
        ValueLayout.JAVA_FLOAT.withName("stokes3"),
        ValueLayout.JAVA_FLOAT.withName("log10WavelengthNm"),
        ValueLayout.JAVA_FLOAT.withName("spectralRadiance"),
        ValueLayout.JAVA_FLOAT.withName("phase"),
        ValueLayout.JAVA_FLOAT.withName("coherence"),
        ValueLayout.JAVA_FLOAT.withName("bunching_g2"),
        ValueLayout.JAVA_FLOAT.withName("topologicalOAM")
    ).withName("ContinuousQuantumPhoton");

    public void writeToSegment(MemorySegment segment, long byteOffset) {
        segment.set(ValueLayout.JAVA_FLOAT, byteOffset, stokes0);
        segment.set(ValueLayout.JAVA_FLOAT, byteOffset + 4, stokes1);
        segment.set(ValueLayout.JAVA_FLOAT, byteOffset + 8, stokes2);
        segment.set(ValueLayout.JAVA_FLOAT, byteOffset + 12, stokes3);
        segment.set(ValueLayout.JAVA_FLOAT, byteOffset + 16, log10WavelengthNm);
        segment.set(ValueLayout.JAVA_FLOAT, byteOffset + 20, spectralRadiance);
        segment.set(ValueLayout.JAVA_FLOAT, byteOffset + 24, phase);
        segment.set(ValueLayout.JAVA_FLOAT, byteOffset + 28, coherence);
        segment.set(ValueLayout.JAVA_FLOAT, byteOffset + 32, bunching_g2);
        segment.set(ValueLayout.JAVA_FLOAT, byteOffset + 36, topologicalOAM);
    }

    public static ContinuousQuantumPhoton readFromSegment(MemorySegment segment, long byteOffset) {
        return new ContinuousQuantumPhoton(
            segment.get(ValueLayout.JAVA_FLOAT, byteOffset),
            segment.get(ValueLayout.JAVA_FLOAT, byteOffset + 4),
            segment.get(ValueLayout.JAVA_FLOAT, byteOffset + 8),
            segment.get(ValueLayout.JAVA_FLOAT, byteOffset + 12),
            segment.get(ValueLayout.JAVA_FLOAT, byteOffset + 16),
            segment.get(ValueLayout.JAVA_FLOAT, byteOffset + 20),
            segment.get(ValueLayout.JAVA_FLOAT, byteOffset + 24),
            segment.get(ValueLayout.JAVA_FLOAT, byteOffset + 28),
            segment.get(ValueLayout.JAVA_FLOAT, byteOffset + 32),
            segment.get(ValueLayout.JAVA_FLOAT, byteOffset + 36)
        );
    }
}
