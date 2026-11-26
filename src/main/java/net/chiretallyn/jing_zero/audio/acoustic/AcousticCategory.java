package net.chiretallyn.jing_zero.audio.acoustic;

/**
 * Physics-grounded acoustic material taxonomy derived directly from Minecraft's built-in
 * {@code SoundType} and {@code FluidState} classifications (no per-block hardcoding).
 * <p>
 * Band absorption values follow standard Sabine architectural acoustics coefficients {@code [0..1]},
 * paired with direct-path transmission factor and surface diffuse scattering.
 */
public enum AcousticCategory {

    AIR(0.00f, 0.00f, 0.00f, 0.00f, 1.00f, 0.00f, "Hava"),
    STONE(0.03f, 0.05f, 0.09f, 0.91f, 0.12f, 0.22f, "Taş / Kaya"),
    METAL(0.02f, 0.03f, 0.05f, 0.96f, 0.08f, 0.12f, "Metal / Bakır"),
    WOOD(0.14f, 0.12f, 0.19f, 0.80f, 0.30f, 0.36f, "Ahşap"),
    WOOL_SOFT(0.34f, 0.64f, 0.86f, 0.20f, 0.22f, 0.68f, "Yün / Yumuşak"),
    GLASS(0.16f, 0.08f, 0.05f, 0.88f, 0.58f, 0.08f, "Cam"),
    CRYSTAL(0.02f, 0.04f, 0.04f, 0.96f, 0.18f, 0.24f, "Kristal / Ametist"),
    GROUND_LOOSE(0.20f, 0.36f, 0.48f, 0.54f, 0.20f, 0.72f, "Toprak / Kum"),
    FOLIAGE_ORGANIC(0.18f, 0.44f, 0.68f, 0.28f, 0.72f, 0.82f, "Bitki / Yaprak"),
    SCULK_ORGANIC(0.22f, 0.48f, 0.72f, 0.32f, 0.35f, 0.58f, "Sculk / Organik"),
    LIQUID_WATER(0.10f, 0.35f, 0.78f, 0.45f, 0.82f, 0.20f, "Su"),
    LIQUID_LAVA(0.26f, 0.56f, 0.88f, 0.34f, 0.52f, 0.35f, "Lav"),
    DEFAULT_SOLID(0.10f, 0.16f, 0.24f, 0.76f, 0.22f, 0.35f, "Genel Katı");

    private static final AcousticCategory[] VALUES = values();
    public final float absLow;
    public final float absMid;
    public final float absHigh;
    public final float reflectivity;
    public final float transmission;
    public final float scattering;
    public final String displayName;

    AcousticCategory(
            float absLow,
            float absMid,
            float absHigh,
            float reflectivity,
            float transmission,
            float scattering,
            String displayName) {
        this.absLow = absLow;
        this.absMid = absMid;
        this.absHigh = absHigh;
        this.reflectivity = reflectivity;
        this.transmission = transmission;
        this.scattering = scattering;
        this.displayName = displayName;
    }

    public static AcousticCategory fromOrdinal(int ordinal) {
        if (ordinal < 0 || ordinal >= VALUES.length) return DEFAULT_SOLID;
        return VALUES[ordinal];
    }

    public float averageAbsorption() {
        return (absLow * 0.20f + absMid * 0.45f + absHigh * 0.35f);
    }

    /**
     * Normalized high-frequency vs mid/low damping bias in {@code [0..1]}.
     * High values indicate materials (wool, foliage, water) that swallow treble fast.
     */
    public float hfDampingBias() {
        if (this == AIR) return 0.0f;
        float ratio = (absHigh + 0.05f) / Math.max(0.05f, absLow + absMid * 0.5f + 0.05f);
        return Math.max(0.05f, Math.min(0.98f, 0.22f + absHigh * 0.55f + (ratio - 1.0f) * 0.14f));
    }
}
