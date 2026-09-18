package net.chiretallyn.jing_zero.ui.upqual2d;

/**
 * Enumeration of the 19 core technologies integrated into JingZero's
 * monolithic "Omni Uber Upqualifier" 2D Skia root rendering engine.
 */
public enum OmniFeature {
    /**
     * AA: Smooths sprite, UI, and geometric vector edges with analytic subpixel coverage.
     */
    AA("Anti-Aliasing", "Sprite/UI/geometric edge smoothing with analytic subpixel coverage"),

    /**
     * RGSS / SSAA: Rotated Grid Super-Sampling. Samples at subpixel rotated grid points and downsamples.
     */
    RGSS_SSAA("RGSS / SSAA", "Rotated Grid Super-Sampling for diagonal and curved 2D edge fidelity"),

    /**
     * MSAA: Multi-Sample Anti-Aliasing on 2D geometric primitives.
     */
    MSAA("MSAA", "Multi-sample rasterization for 2D vector geometry"),

    /**
     * FXAA: Fast Approximate Anti-Aliasing for post-process edge smoothing without blur.
     */
    FXAA("FXAA", "Fast Approximate Anti-Aliasing on final 2D framebuffer"),

    /**
     * SMAA: Subpixel Morphological Anti-Aliasing with edge pattern recognition.
     */
    SMAA("SMAA", "Subpixel Morphological Anti-Aliasing with L-shape and diagonal pattern analysis"),

    /**
     * TAA: Temporal Anti-Aliasing with subpixel Halton jitter and anti-ghosting history clamping.
     */
    TAA("TAA", "Temporal Anti-Aliasing with history accumulation and YCoCg neighborhood clamping"),

    /**
     * AF: Anisotropic Filtering (up to 16x) to keep rotated, sheared, and perspective-tilted 2D textures crisp.
     */
    AF("Anisotropic Filtering", "16x Anisotropic Filtering for transformed and tilted 2D surfaces"),

    /**
     * Mipmapping: Complete mipmap pyramid generation to eliminate moiré and shimmering on downscaled assets.
     */
    MIPMAPPING("Mipmapping", "Multi-level mipmap generation eliminating minification aliasing"),

    /**
     * Bilinear / Trilinear: High-order hardware and software texture interpolation across texels and mip levels.
     */
    BILINEAR_TRILINEAR("Bilinear / Trilinear", "High-precision texture filtering across mip levels and texels"),

    /**
     * LOD: Dynamic Level-of-Detail selection choosing asset resolution based on scale factor and distance.
     */
    LOD("Level of Detail", "Dynamic texture and asset LOD selection based on screen-space scale"),

    /**
     * Sharpening: AMD FidelityFX RCAS / CAS contrast-adaptive sharpening to recover micro-details post-reconstruction.
     */
    SHARPENING("Sharpening (RCAS)", "Contrast-Adaptive Sharpening recovering micro-details without halos"),

    /**
     * HDR: High Dynamic Range 16-bit half-float / 32-bit float color pipeline with unbounded luminance.
     */
    HDR("HDR", "High Dynamic Range 16-bit float buffer allowing luminance > 1.0"),

    /**
     * Tone Mapping: ACES Filmic, Reinhard, and Filmic tonemapping transforming HDR luminance to SDR display space.
     */
    TONE_MAPPING("Tone Mapping", "ACES Filmic & Reinhard tone mapping with natural highlight roll-off"),

    /**
     * Color Grading: Film LUT, exposure, contrast S-curve, vibrance, saturation, and white balance color transformation.
     */
    COLOR_GRADING("Color Grading", "Film color grading with exposure, S-curve contrast, and vibrance"),

    /**
     * Bloom: Physically-based Dual-Kawase / progressive Gaussian bloom pyramid for glowing neon and hot embers.
     */
    BLOOM("Bloom", "Dual-Kawase pyramid bloom for emissive neon highlights and molten embers"),

    /**
     * DoF: Stylistic 2D Depth-of-Field focal blur separating active UI layers from background world elements.
     */
    DOF("Depth of Field", "Stylistic 2D focal depth blur for backdrop separation"),

    /**
     * Motion Blur: Velocity-guided directional blur along sprite and layer motion vectors during scrolling/animations.
     */
    MOTION_BLUR("Motion Blur", "Velocity-based directional blur for kinetic scrolling and animations"),

    /**
     * Upscaling: Edge-Adaptive Spatial Upsampling (EASU / Lanczos-3) super-resolution to 4K display.
     */
    UPSCALING("Upscaling (EASU)", "Edge-Adaptive Spatial Upsampling super-resolution to 4K"),

    /**
     * Denoising: Edge-preserving bilateral and spatio-temporal filter eliminating grain while preserving sharp edges.
     */
    DENOISING("Denoising", "Bilateral edge-preserving denoiser eliminating reconstruction artifacts");

    private final String displayName;
    private final String description;

    OmniFeature(String displayName, String description) {
        this.displayName = displayName;
        this.description = description;
    }

    public String getDisplayName() {
        return displayName;
    }

    public String getDescription() {
        return description;
    }
}
