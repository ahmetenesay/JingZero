package net.chiretallyn.jing_zero.physics;

/**
 * Multi-spectral electromagnetic energy distribution.
 */
public record EMSpectrum(
    float radio,
    float microwave,
    float infrared,
    float visibleR,
    float visibleG,
    float visibleB,
    float ultraviolet,
    float xray,
    float gamma
) {
    public static EMSpectrum createSunSpectrum(float intensity) {
        return new EMSpectrum(
            0.05f * intensity,
            0.1f * intensity,
            0.8f * intensity,
            1.5f * intensity,
            1.3f * intensity,
            1.0f * intensity,
            0.3f * intensity,
            0.01f * intensity,
            0.001f * intensity
        );
    }
}
