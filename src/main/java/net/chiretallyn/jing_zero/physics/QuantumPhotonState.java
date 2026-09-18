package net.chiretallyn.jing_zero.physics;

/**
 * Full Quantum State of an Electromagnetic Photon Wavepacket.
 */
public record QuantumPhotonState(
    float stokes0,         // S0: Total Intensity
    float stokes1,         // S1: Lin Horiz/Vert
    float stokes2,         // S2: Lin ±45°
    float stokes3,         // S3: Spin Helicity (±1 hbar)
    float phase,          // Quantum wave phase phi [0, 2pi]
    float wavelengthNm,   // Dominant wavelength in nanometers (nm)
    float coherence,      // First-order spatial coherence degree |g^(1)|
    float bunching_g2,    // Second-order temporal coherence g^(2)(0)
    float topologicalOAM, // Orbital Angular Momentum topological charge
    float velocityX,      // Relativistic source velocity beta_x = v_x/c
    float velocityY,      // Relativistic source velocity beta_y = v_y/c
    float velocityZ       // Relativistic source velocity beta_z = v_z/c
) {
    public static QuantumPhotonState create(
        float wavelengthNm,
        float intensity,
        float g2Type,
        float oamCharge
    ) {
        float coh = (g2Type >= 1.9f) ? 0.2f : 0.95f;
        return new QuantumPhotonState(
            intensity, 0.0f, 0.0f, 0.0f,
            0.0f,
            Math.max(0.001f, wavelengthNm),
            coh,
            g2Type,
            oamCharge,
            0.0f, 0.0f, 0.0f
        );
    }
}
