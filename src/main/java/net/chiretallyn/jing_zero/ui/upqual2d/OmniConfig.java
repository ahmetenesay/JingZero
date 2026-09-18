package net.chiretallyn.jing_zero.ui.upqual2d;

import java.util.EnumMap;
import java.util.Map;

/**
 * Configuration and tuning parameters for JingZero's 2D Skia Omni Uber Upqualifier.
 */
public class OmniConfig {

    public enum Preset {
        ULTRA_CINEMATIC,
        COMPETITIVE_CRISP,
        BALANCED_DEFAULT
   }

    private final Map<OmniFeature, Boolean> featureStates = new EnumMap<>(OmniFeature.class);

    // Sampling & Super-Resolution
    private int rgssSamples = 4;
    private int msaaSamples = 4;
    private float anisotropyLevel = 16.0f;
    private float upscaleFactor = 2.0f;

    // Sharpening (RCAS / CAS)
    private float rcasSharpness = 0.85f;

    // HDR & Optical Diffusion
    private boolean hdrFloatBuffer = true;
    private float hdrExposure = 1.05f;
    private float hdrWhitePoint = 4.0f;
    private float bloomThreshold = 1.02f;
    private float bloomIntensity = 0.65f;
    private int bloomPasses = 5;

    // Stylistic & Temporal
    private float dofBlurRadius = 12.0f;
    private float dofFocalDistance = 0.0f;
    private boolean dofEnabledForBackdrop = true;
    private float motionBlurShutter = 0.5f;
    private int motionBlurSamples = 8;
    private float taaFeedback = 0.90f;

    // Denoising
    private float denoiseSigmaSpatial = 2.5f;
    private float denoiseSigmaRange = 0.15f;

    // Color Grading
    private float contrast = 1.12f;
    private float saturation = 1.10f;
    private float vibrance = 1.12f;
    private float colorTemperature = 0.02f;
    private float colorTint = 0.0f;

    public OmniConfig() {
        // HUD-optimized defaults: preserve crisp text clarity
        // FXAA + RCAS sharpening ON → razor-sharp text edges
        // HDR / Tone Mapping OFF → prevents luminance distortion on UI colors
        // TAA OFF → no inter-frame ghosting on fast-updating telemetry text
        // Bloom OFF → prevents bright text halo bleed onto neighboring elements
        // DoF / Motion Blur OFF → no blur on static/semi-static HUD
        // Denoising OFF → bilateral filter blurs fine text strokes
        // Color Grading OFF → preserves exact §-code colors (pure 255 primaries)
        for (OmniFeature feature : OmniFeature.values()) {
            featureStates.put(feature, false);
        }
        // Texture quality passes — safe for 2D HUD
        featureStates.put(OmniFeature.AA,                 true);
        featureStates.put(OmniFeature.FXAA,               true);
        featureStates.put(OmniFeature.SHARPENING,         true);
        featureStates.put(OmniFeature.AF,                 true);
        featureStates.put(OmniFeature.MIPMAPPING,         true);
        featureStates.put(OmniFeature.BILINEAR_TRILINEAR, true);
        // Sharpening tuned for text: strong enough to crisp strokes, not over-ring
        rcasSharpness = 0.95f;
        // Exposure neutral (only matters if HDR is on, but keep sane)
        hdrExposure = 1.0f;
    }

    public boolean isFeatureEnabled(OmniFeature feature) {
        return featureStates.getOrDefault(feature, false);
    }

    public void setFeatureEnabled(OmniFeature feature, boolean enabled) {
        featureStates.put(feature, enabled);
    }

    public void applyPreset(Preset preset) {
        switch (preset) {
            case ULTRA_CINEMATIC -> {
                for (OmniFeature f : OmniFeature.values()) featureStates.put(f, true);
                rcasSharpness = 0.85f;
                bloomIntensity = 0.70f;
                hdrExposure = 1.05f;
                contrast = 1.15f;
                anisotropyLevel = 16.0f;
                dofEnabledForBackdrop = true;
            }
            case COMPETITIVE_CRISP -> {
                featureStates.put(OmniFeature.AA, true);
                featureStates.put(OmniFeature.FXAA, true);
                featureStates.put(OmniFeature.SMAA, true);
                featureStates.put(OmniFeature.SHARPENING, true);
                featureStates.put(OmniFeature.AF, true);
                featureStates.put(OmniFeature.MIPMAPPING, true);
                featureStates.put(OmniFeature.BILINEAR_TRILINEAR, true);
                featureStates.put(OmniFeature.LOD, true);
                featureStates.put(OmniFeature.UPSCALING, true);
                featureStates.put(OmniFeature.DENOISING, false);
                featureStates.put(OmniFeature.HDR, false);
                featureStates.put(OmniFeature.BLOOM, false);
                featureStates.put(OmniFeature.DOF, false);
                featureStates.put(OmniFeature.MOTION_BLUR, false);
                featureStates.put(OmniFeature.TAA, false);
                rcasSharpness = 1.0f;
            }
            case BALANCED_DEFAULT -> {
                for (OmniFeature f : OmniFeature.values()) featureStates.put(f, true);
                rcasSharpness = 0.75f;
                bloomIntensity = 0.50f;
                hdrExposure = 1.0f;
            }
        }
    }

    // Getters and Setters
    public int getRgssSamples() { return rgssSamples; }
    public void setRgssSamples(int rgssSamples) { this.rgssSamples = rgssSamples; }

    public int getMsaaSamples() { return msaaSamples; }
    public void setMsaaSamples(int msaaSamples) { this.msaaSamples = msaaSamples; }

    public float getAnisotropyLevel() { return anisotropyLevel; }
    public void setAnisotropyLevel(float anisotropyLevel) { this.anisotropyLevel = anisotropyLevel; }

    public float getUpscaleFactor() { return upscaleFactor; }
    public void setUpscaleFactor(float upscaleFactor) { this.upscaleFactor = upscaleFactor; }

    public float getRcasSharpness() { return rcasSharpness; }
    public void setRcasSharpness(float rcasSharpness) { this.rcasSharpness = rcasSharpness; }

    public boolean isHdrFloatBuffer() { return hdrFloatBuffer; }
    public void setHdrFloatBuffer(boolean hdrFloatBuffer) { this.hdrFloatBuffer = hdrFloatBuffer; }

    public float getHdrExposure() { return hdrExposure; }
    public void setHdrExposure(float hdrExposure) { this.hdrExposure = hdrExposure; }

    public float getHdrWhitePoint() { return hdrWhitePoint; }
    public void setHdrWhitePoint(float hdrWhitePoint) { this.hdrWhitePoint = hdrWhitePoint; }

    public float getBloomThreshold() { return bloomThreshold; }
    public void setBloomThreshold(float bloomThreshold) { this.bloomThreshold = bloomThreshold; }

    public float getBloomIntensity() { return bloomIntensity; }
    public void setBloomIntensity(float bloomIntensity) { this.bloomIntensity = bloomIntensity; }

    public int getBloomPasses() { return bloomPasses; }
    public void setBloomPasses(int bloomPasses) { this.bloomPasses = bloomPasses; }

    public float getDofBlurRadius() { return dofBlurRadius; }
    public void setDofBlurRadius(float dofBlurRadius) { this.dofBlurRadius = dofBlurRadius; }

    public boolean isDofEnabledForBackdrop() { return dofEnabledForBackdrop; }
    public void setDofEnabledForBackdrop(boolean dofEnabledForBackdrop) { this.dofEnabledForBackdrop = dofEnabledForBackdrop; }

    public float getMotionBlurShutter() { return motionBlurShutter; }
    public void setMotionBlurShutter(float motionBlurShutter) { this.motionBlurShutter = motionBlurShutter; }

    public int getMotionBlurSamples() { return motionBlurSamples; }
    public void setMotionBlurSamples(int motionBlurSamples) { this.motionBlurSamples = motionBlurSamples; }

    public float getTaaFeedback() { return taaFeedback; }
    public void setTaaFeedback(float taaFeedback) { this.taaFeedback = taaFeedback; }

    public float getDenoiseSigmaSpatial() { return denoiseSigmaSpatial; }
    public void setDenoiseSigmaSpatial(float denoiseSigmaSpatial) { this.denoiseSigmaSpatial = denoiseSigmaSpatial; }

    public float getDenoiseSigmaRange() { return denoiseSigmaRange; }
    public void setDenoiseSigmaRange(float denoiseSigmaRange) { this.denoiseSigmaRange = denoiseSigmaRange; }

    public float getContrast() { return contrast; }
    public void setContrast(float contrast) { this.contrast = contrast; }

    public float getSaturation() { return saturation; }
    public void setSaturation(float saturation) { this.saturation = saturation; }

    public float getVibrance() { return vibrance; }
    public void setVibrance(float vibrance) { this.vibrance = vibrance; }

    public float getColorTemperature() { return colorTemperature; }
    public void setColorTemperature(float colorTemperature) { this.colorTemperature = colorTemperature; }

    public float getColorTint() { return colorTint; }
    public void setColorTint(float colorTint) { this.colorTint = colorTint; }
}
