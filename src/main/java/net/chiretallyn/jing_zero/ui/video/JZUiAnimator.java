package net.chiretallyn.jing_zero.ui.video;

/**
 * Framerate-independent smooth UI animation utilities for JingZero menus,
 * tooltips, dropdowns, collapsible groups, tabs, and highlight transitions.
 */
public final class JZUiAnimator {

    private JZUiAnimator() {
    }

    public static float clamp01(float v) {
        if (!Float.isFinite(v) || v <= 0.0f) return 0.0f;
        return Math.min(1.0f, v);
    }

    /**
     * Smooth Hermite interpolation {@code 3t^2 - 2t^3} for organic fade-in / fade-out curves.
     */
    public static float smoothstep(float t) {
        float c = clamp01(t);
        return c * c * (3.0f - 2.0f * c);
    }

    /**
     * Fast-start, silky-landing cubic ease-out curve for dropdowns and sliding indicators.
     */
    public static float easeOutCubic(float t) {
        float inv = 1.0f - clamp01(t);
        return 1.0f - inv * inv * inv;
    }

    /**
     * Exponential framerate-independent damping toward {@code target}.
     */
    public static float approach(float current, float target, float dtSec, float speed) {
        if (!Float.isFinite(current)) return target;
        if (Math.abs(target - current) <= 0.0015f) return target;
        float safeDt = Math.max(0.0f, Math.min(0.1f, dtSec));
        float factor = 1.0f - (float) Math.exp(-Math.max(0.1f, speed) * safeDt);
        float next = current + (target - current) * factor;
        return Math.abs(target - next) <= 0.0015f ? target : next;
    }

    /**
     * Linear progress step over a fixed duration in seconds (used for deterministic 0.3s fades).
     */
    public static float stepTowards(float current, float target, float dtSec, float durationSec) {
        if (!Float.isFinite(current)) return target;
        float safeDt = Math.max(0.0f, Math.min(0.1f, dtSec));
        float step = (durationSec > 1e-4f) ? (safeDt / durationSec) : 1.0f;
        if (current < target) {
            return Math.min(target, current + step);
        }
        if (current > target) {
            return Math.max(target, current - step);
        }
        return target;
    }

    /**
     * Computes clamped frame delta in seconds from a previous {@link System#nanoTime()} stamp.
     */
    public static float computeDtSec(long prevNanos, long nowNanos) {
        if (prevNanos <= 0L || nowNanos <= prevNanos) {
            return 1.0f / 60.0f;
        }
        return Math.max(0.0005f, Math.min(0.08f, (nowNanos - prevNanos) * 1.0e-9f));
    }

    /**
     * Scales the alpha channel of an ARGB color by {@code alphaFactor} in {@code [0..1]}.
     */
    public static int scaleAlpha(int argb, float alphaFactor) {
        float c = clamp01(alphaFactor);
        if (c >= 0.999f) return argb;
        int baseA = (argb >>> 24) & 0xFF;
        int outA = Math.round(baseA * c);
        if (outA <= 0) {
            return argb & 0x00FFFFFF;
        }
        return (outA << 24) | (argb & 0x00FFFFFF);
    }

    /**
     * Smoothly blends every channel of two ARGB colors by {@code t} in {@code [0..1]}.
     */
    public static int lerpArgb(int colorA, int colorB, float t) {
        float c = clamp01(t);
        if (c <= 0.001f) return colorA;
        if (c >= 0.999f) return colorB;
        int aA = (colorA >>> 24) & 0xFF, rA = (colorA >>> 16) & 0xFF, gA = (colorA >>> 8) & 0xFF, bA = colorA & 0xFF;
        int aB = (colorB >>> 24) & 0xFF, rB = (colorB >>> 16) & 0xFF, gB = (colorB >>> 8) & 0xFF, bB = colorB & 0xFF;
        int a = Math.round(aA + (aB - aA) * c);
        int r = Math.round(rA + (rB - rA) * c);
        int g = Math.round(gA + (gB - gA) * c);
        int b = Math.round(bA + (bB - bA) * c);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }
}
