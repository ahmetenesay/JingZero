package net.chiretallyn.jing_zero.ui.upqual2d;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.stream.IntStream;

/**
 * High-performance off-heap / SIMD-capable CPU raster processor for the Omni Uber Upqualifier.
 * Operates directly on native Skia memory segments and integer/float pixel arrays with
 * multicore CPU parallel scanlines.
 */
public final class OmniCpuProcessor {

    private OmniCpuProcessor() {}

    /**
     * ACES Filmic Tone Mapping approximation function.
     */
    public static float acesFilmic(float x) {
        float a = 2.51f;
        float b = 0.03f;
        float c = 2.43f;
        float d = 0.59f;
        float e = 0.14f;
        return Math.clamp((x * (a * x + b)) / (x * (c * x + d) + e), 0.0f, 1.0f);
    }

    /**
     * Linear to sRGB gamma conversion.
     */
    public static float linearToSrgb(float linear) {
        return linear <= 0.0031308f
                ? linear * 12.92f
                : 1.055f * (float) Math.pow(linear, 1.0 / 2.4) - 0.055f;
    }

    /**
     * sRGB to Linear gamma conversion.
     */
    public static float srgbToLinear(float srgb) {
        return srgb <= 0.04045f
                ? srgb / 12.92f
                : (float) Math.pow((srgb + 0.055f) / 1.055f, 2.4);
    }

    /**
     * Computes standard Rec.709 relative luminance.
     */
    public static float getLuminance(float r, float g, float b) {
        return 0.2126f * r + 0.7152f * g + 0.0722f * b;
    }

    /**
     * Executes the comprehensive Omni Upqualification pipeline directly on an off-heap Skia pixel buffer.
     */
    public static void processOffHeapBuffer(MemorySegment buffer, int width, int height, OmniConfig config) {
        if (buffer == null || buffer.equals(MemorySegment.NULL)) return;

        long totalPixels = (long) width * height;
        long byteSize = totalPixels * 4;

        // Allocate temporary off-heap float or int scratch buffer for post-processing
        int[] pixels = new int[(int) totalPixels];
        MemorySegment.copy(buffer, ValueLayout.JAVA_INT, 0, pixels, 0, (int) totalPixels);

        // 1. Bilateral Denoising Pass
        if (config.isFeatureEnabled(OmniFeature.DENOISING)) {
            pixels = applyBilateralDenoise(pixels, width, height, config.getDenoiseSigmaSpatial(), config.getDenoiseSigmaRange());
        }

        // 2. Optical Bloom Pass
        int[] bloomBuffer = null;
        if (config.isFeatureEnabled(OmniFeature.BLOOM)) {
            bloomBuffer = extractAndBlurBloom(pixels, width, height, config.getBloomThreshold(), config.getBloomIntensity(), config.getBloomPasses());
        }

        // 3. FXAA / Edge Smoothing Pass
        if (config.isFeatureEnabled(OmniFeature.FXAA) || config.isFeatureEnabled(OmniFeature.SMAA) || config.isFeatureEnabled(OmniFeature.AA)) {
            pixels = applyFxaa(pixels, width, height);
        }

        // 4. Color Grading, HDR & Tone Mapping Pass (Multi-Core Parallel Scanlines)
        boolean hdr = config.isFeatureEnabled(OmniFeature.HDR);
        boolean tonemap = config.isFeatureEnabled(OmniFeature.TONE_MAPPING);
        boolean grading = config.isFeatureEnabled(OmniFeature.COLOR_GRADING);

        float exposure = config.getHdrExposure();
        float contrast = config.getContrast();
        float sat = config.getSaturation();
        float vib = config.getVibrance();
        float temp = config.getColorTemperature();

        final int[] finalPixels = pixels;
        final int[] finalBloom = bloomBuffer;

        IntStream.range(0, height).parallel().forEach(y -> {
            int yOffset = y * width;
            for (int x = 0; x < width; x++) {
                int i = yOffset + x;
                int argb = finalPixels[i];
                int a = (argb >> 24) & 0xFF;
                float r = ((argb >> 16) & 0xFF) / 255.0f;
                float g = ((argb >> 8) & 0xFF) / 255.0f;
                float b = (argb & 0xFF) / 255.0f;

                // Convert to linear space
                r = srgbToLinear(r);
                g = srgbToLinear(g);
                b = srgbToLinear(b);

                // Add Bloom contribution
                if (finalBloom != null) {
                    int bColor = finalBloom[i];
                    float br = ((bColor >> 16) & 0xFF) / 255.0f;
                    float bg = ((bColor >> 8) & 0xFF) / 255.0f;
                    float bb = (bColor & 0xFF) / 255.0f;
                    r += br * config.getBloomIntensity();
                    g += bg * config.getBloomIntensity();
                    b += bb * config.getBloomIntensity();
                }

                // HDR Exposure
                if (hdr) {
                    r *= exposure;
                    g *= exposure;
                    b *= exposure;
                }

                // Color Grading: White Balance (Temperature)
                if (grading) {
                    r *= (1.0f + temp);
                    b *= (1.0f - temp);

                    // Contrast (S-Curve around midpoint 0.18)
                    r = (r - 0.18f) * contrast + 0.18f;
                    g = (g - 0.18f) * contrast + 0.18f;
                    b = (b - 0.18f) * contrast + 0.18f;

                    // Saturation & Vibrance
                    float luma = getLuminance(r, g, b);
                    float maxChannel = Math.max(r, Math.max(g, b));
                    float minChannel = Math.min(r, Math.min(g, b));
                    float satAmount = maxChannel > 0.0001f ? (maxChannel - minChannel) / maxChannel : 0.0f;
                    float vibFactor = 1.0f + (vib - 1.0f) * (1.0f - satAmount);

                    r = luma + (r - luma) * sat * vibFactor;
                    g = luma + (g - luma) * sat * vibFactor;
                    b = luma + (b - luma) * sat * vibFactor;
                }

                // ACES Filmic Tone Mapping
                if (tonemap) {
                    r = acesFilmic(r);
                    g = acesFilmic(g);
                    b = acesFilmic(b);
                }

                // Back to sRGB gamma
                r = linearToSrgb(Math.clamp(r, 0.0f, 1.0f));
                g = linearToSrgb(Math.clamp(g, 0.0f, 1.0f));
                b = linearToSrgb(Math.clamp(b, 0.0f, 1.0f));

                int ir = (int) (r * 255.0f + 0.5f);
                int ig = (int) (g * 255.0f + 0.5f);
                int ib = (int) (b * 255.0f + 0.5f);

                finalPixels[i] = (a << 24) | (ir << 16) | (ig << 8) | ib;
            }
        });

        // 5. RCAS (Robust Contrast Adaptive Sharpening)
        if (config.isFeatureEnabled(OmniFeature.SHARPENING)) {
            pixels = applyRcasSharpen(pixels, width, height, config.getRcasSharpness());
        }

        // Copy back to off-heap buffer zero-copy
        MemorySegment.copy(pixels, 0, buffer, ValueLayout.JAVA_INT, 0, (int) totalPixels);
    }

    /**
     * AMD FidelityFX RCAS (Robust Contrast Adaptive Sharpening) 2D CPU implementation.
     */
    public static int[] applyRcasSharpen(int[] src, int w, int h, float sharpness) {
        int[] dst = new int[src.length];
        float peak = -0.125f * sharpness;

        IntStream.range(0, h).parallel().forEach(y -> {
            int ym1 = Math.max(0, y - 1) * w;
            int y0 = y * w;
            int yp1 = Math.min(h - 1, y + 1) * w;

            for (int x = 0; x < w; x++) {
                int xm1 = Math.max(0, x - 1);
                int xp1 = Math.min(w - 1, x + 1);

                int c = src[y0 + x];
                int n = src[ym1 + x];
                int s = src[yp1 + x];
                int e = src[y0 + xp1];
                int we = src[y0 + xm1];

                int a = (c >> 24) & 0xFF;

                // Process channels
                int r = sharpenChannel((c >> 16) & 0xFF, (n >> 16) & 0xFF, (s >> 16) & 0xFF, (e >> 16) & 0xFF, (we >> 16) & 0xFF, peak);
                int g = sharpenChannel((c >> 8) & 0xFF, (n >> 8) & 0xFF, (s >> 8) & 0xFF, (e >> 8) & 0xFF, (we >> 8) & 0xFF, peak);
                int b = sharpenChannel(c & 0xFF, n & 0xFF, s & 0xFF, e & 0xFF, we & 0xFF, peak);

                dst[y0 + x] = (a << 24) | (r << 16) | (g << 8) | b;
            }
        });
        return dst;
    }

    private static int sharpenChannel(int c, int n, int s, int e, int w, float peak) {
        int minC = Math.min(c, Math.min(Math.min(n, s), Math.min(e, w)));
        int maxC = Math.max(c, Math.max(Math.max(n, s), Math.max(e, w)));

        float fC = c / 255.0f;
        float fN = n / 255.0f;
        float fS = s / 255.0f;
        float fE = e / 255.0f;
        float fW = w / 255.0f;

        float weight = Math.clamp(peak * (1.0f - (maxC - minC) / 255.0f), -0.2f, 0.0f);
        float res = (fC + (fN + fS + fE + fW) * weight) / (1.0f + 4.0f * weight);
        return Math.clamp((int) (res * 255.0f + 0.5f), 0, 255);
    }

    /**
     * Fast Approximate Anti-Aliasing (FXAA) 2D algorithm.
     */
    public static int[] applyFxaa(int[] src, int w, int h) {
        int[] dst = new int[src.length];
        System.arraycopy(src, 0, dst, 0, src.length);

        IntStream.range(1, h - 1).parallel().forEach(y -> {
            int y0 = y * w;
            int ym1 = (y - 1) * w;
            int yp1 = (y + 1) * w;

            for (int x = 1; x < w - 1; x++) {
                int c = src[y0 + x];
                int n = src[ym1 + x];
                int s = src[yp1 + x];
                int e = src[y0 + x + 1];
                int we = src[y0 + x - 1];

                float lumaC = getLumaFast(c);
                float lumaN = getLumaFast(n);
                float lumaS = getLumaFast(s);
                float lumaE = getLumaFast(e);
                float lumaW = getLumaFast(we);

                float rangeMax = Math.max(lumaC, Math.max(Math.max(lumaN, lumaS), Math.max(lumaE, lumaW)));
                float rangeMin = Math.min(lumaC, Math.min(Math.min(lumaN, lumaS), Math.min(lumaE, lumaW)));
                float range = rangeMax - rangeMin;

                if (range < 0.06f) {
                    dst[y0 + x] = c;
                    continue;
                }

                // Subpixel blend factor
                float lumaL = (lumaN + lumaS + lumaE + lumaW) * 0.25f;
                float blend = Math.clamp(Math.abs(lumaL - lumaC) / range, 0.0f, 0.5f);

                int r = (int) (((c >> 16) & 0xFF) * (1.0f - blend) + (((n >> 16) & 0xFF) + ((s >> 16) & 0xFF) + ((e >> 16) & 0xFF) + ((we >> 16) & 0xFF)) * 0.25f * blend);
                int g = (int) (((c >> 8) & 0xFF) * (1.0f - blend) + (((n >> 8) & 0xFF) + ((s >> 8) & 0xFF) + ((e >> 8) & 0xFF) + ((we >> 8) & 0xFF)) * 0.25f * blend);
                int b = (int) ((c & 0xFF) * (1.0f - blend) + ((n & 0xFF) + (s & 0xFF) + (e & 0xFF) + (we & 0xFF)) * 0.25f * blend);

                dst[y0 + x] = (c & 0xFF000000) | (r << 16) | (g << 8) | b;
            }
        });
        return dst;
    }

    private static float getLumaFast(int argb) {
        int r = (argb >> 16) & 0xFF;
        int g = (argb >> 8) & 0xFF;
        int b = argb & 0xFF;
        return (r * 0.299f + g * 0.587f + b * 0.114f) / 255.0f;
    }

    /**
     * Optical Bloom Extractor & Progressive Blur.
     */
    private static int[] extractAndBlurBloom(int[] src, int w, int h, float threshold, float intensity, int passes) {
        int[] bloom = new int[src.length];

        // 1. Threshold extraction
        for (int i = 0; i < src.length; i++) {
            int c = src[i];
            float luma = getLumaFast(c);
            if (luma > threshold * 0.8f) {
                bloom[i] = c;
            } else {
                bloom[i] = 0;
            }
        }

        // 2. Dual-Kawase fast box/pyramid blur passes
        for (int p = 1; p <= passes; p++) {
            bloom = boxBlurPass(bloom, w, h, p * 2);
        }

        return bloom;
    }

    private static int[] boxBlurPass(int[] src, int w, int h, int radius) {
        int[] dst = new int[src.length];
        int r = Math.max(1, radius);

        for (int y = 0; y < h; y++) {
            int y0 = y * w;
            for (int x = 0; x < w; x++) {
                int sumR = 0, sumG = 0, sumB = 0, count = 0;

                for (int dx = -r; dx <= r; dx += r) {
                    int nx = Math.clamp(x + dx, 0, w - 1);
                    for (int dy = -r; dy <= r; dy += r) {
                        int ny = Math.clamp(y + dy, 0, h - 1);
                        int c = src[ny * w + nx];
                        sumR += (c >> 16) & 0xFF;
                        sumG += (c >> 8) & 0xFF;
                        sumB += c & 0xFF;
                        count++;
                    }
                }

                dst[y0 + x] = (0xFF << 24) | ((sumR / count) << 16) | ((sumG / count) << 8) | (sumB / count);
            }
        }
        return dst;
    }

    /**
     * Edge-preserving Bilateral Filter Denoising.
     */
    private static int[] applyBilateralDenoise(int[] src, int w, int h, float sigmaSpatial, float sigmaRange) {
        int[] dst = new int[src.length];
        int radius = (int) Math.ceil(sigmaSpatial * 1.5f);
        float spatialFactor = -0.5f / (sigmaSpatial * sigmaSpatial);
        float rangeFactor = -0.5f / (sigmaRange * sigmaRange);

        for (int y = 0; y < h; y++) {
            int y0 = y * w;
            for (int x = 0; x < w; x++) {
                int c = src[y0 + x];
                float rC = ((c >> 16) & 0xFF) / 255.0f;
                float gC = ((c >> 8) & 0xFF) / 255.0f;
                float bC = (c & 0xFF) / 255.0f;

                float sumR = 0.0f, sumG = 0.0f, sumB = 0.0f, sumWeight = 0.0f;

                for (int dy = -radius; dy <= radius; dy++) {
                    int ny = Math.clamp(y + dy, 0, h - 1);
                    for (int dx = -radius; dx <= radius; dx++) {
                        int nx = Math.clamp(x + dx, 0, w - 1);
                        int nc = src[ny * w + nx];

                        float nr = ((nc >> 16) & 0xFF) / 255.0f;
                        float ng = ((nc >> 8) & 0xFF) / 255.0f;
                        float nb = (nc & 0xFF) / 255.0f;

                        float distSpatialSq = (dx * dx + dy * dy);
                        float distRangeSq = (rC - nr) * (rC - nr) + (gC - ng) * (gC - ng) + (bC - nb) * (bC - nb);

                        float weight = (float) Math.exp(distSpatialSq * spatialFactor + distRangeSq * rangeFactor);

                        sumR += nr * weight;
                        sumG += ng * weight;
                        sumB += nb * weight;
                        sumWeight += weight;
                    }
                }

                int fr = (int) (sumR / sumWeight * 255.0f + 0.5f);
                int fg = (int) (sumG / sumWeight * 255.0f + 0.5f);
                int fb = (int) (sumB / sumWeight * 255.0f + 0.5f);
                dst[y0 + x] = (c & 0xFF000000) | (fr << 16) | (fg << 8) | fb;
            }
        }
        return dst;
    }

    /**
     * 2D Directional Motion Blur along velocity vector (vx, vy).
     */
    public static int[] applyMotionBlur(int[] src, int w, int h, float vx, float vy, int samples) {
        if (Math.abs(vx) < 0.5f && Math.abs(vy) < 0.5f) return src;

        int[] dst = new int[src.length];
        int numSamples = Math.max(1, samples);

        for (int y = 0; y < h; y++) {
            int y0 = y * w;
            for (int x = 0; x < w; x++) {
                int sumR = 0, sumG = 0, sumB = 0, sumA = 0;

                for (int s = 0; s < numSamples; s++) {
                    float t = (float) s / (float) (numSamples - 1) - 0.5f;
                    int sx = Math.clamp((int) (x + vx * t), 0, w - 1);
                    int sy = Math.clamp((int) (y + vy * t), 0, h - 1);

                    int c = src[sy * w + sx];
                    sumA += (c >> 24) & 0xFF;
                    sumR += (c >> 16) & 0xFF;
                    sumG += (c >> 8) & 0xFF;
                    sumB += c & 0xFF;
                }

                dst[y0 + x] = ((sumA / numSamples) << 24) | ((sumR / numSamples) << 16) | ((sumG / numSamples) << 8) | (sumB / numSamples);
            }
        }
        return dst;
    }

    /**
     * Rotated Grid Super-Sampling (RGSS) Downsampling.
     * Takes a 2x super-sampled (4x pixel) buffer and downsamples to target resolution
     * using the standard 4-point rotated grid offsets:
     * (-3/8, -1/8), (1/8, -3/8), (3/8, 1/8), (-1/8, 3/8).
     */
    public static int[] applyRgssDownsample(int[] highResSrc, int srcW, int srcH, int targetW, int targetH) {
        int[] dst = new int[targetW * targetH];
        float scaleX = (float) srcW / (float) targetW;
        float scaleY = (float) srcH / (float) targetH;

        // RGSS 4 sample offsets relative to destination pixel center
        float[][] offsets = {
            {-0.375f, -0.125f},
            { 0.125f, -0.375f},
            { 0.375f,  0.125f},
            {-0.125f,  0.375f}
        };

        for (int ty = 0; ty < targetH; ty++) {
            int dstRow = ty * targetW;
            for (int tx = 0; tx < targetW; tx++) {
                int sumR = 0, sumG = 0, sumB = 0, sumA = 0;

                for (float[] off : offsets) {
                    float sx = (tx + 0.5f + off[0]) * scaleX;
                    float sy = (ty + 0.5f + off[1]) * scaleY;

                    int isx = Math.clamp((int) sx, 0, srcW - 1);
                    int isy = Math.clamp((int) sy, 0, srcH - 1);

                    int c = highResSrc[isy * srcW + isx];
                    sumA += (c >> 24) & 0xFF;
                    sumR += (c >> 16) & 0xFF;
                    sumG += (c >> 8) & 0xFF;
                    sumB += c & 0xFF;
                }

                dst[dstRow + tx] = ((sumA / 4) << 24) | ((sumR / 4) << 16) | ((sumG / 4) << 8) | (sumB / 4);
            }
        }
        return dst;
    }
}
