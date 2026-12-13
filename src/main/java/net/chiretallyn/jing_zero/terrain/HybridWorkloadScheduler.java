package net.chiretallyn.jing_zero.terrain;

import net.chiretallyn.jing_zero.hardware.HardwareMonitor;
import net.chiretallyn.jing_zero.vulkan.VulkanContext;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * <h1>HybridWorkloadScheduler</h1>
 * Dynamic CPU (oneMKL + oneTBB + Embree 4 + OpenVKL + BEPU) &lt;-&gt; GPU (Vulkan Compute/RT)
 * load balancer driven by real Vulkan hardware GPU timestamp telemetry and
 * {@code JZVideoConfig.computeMathDevice}.
 * <p>
 * Follows the JingZero Hybrid Golden Rule: per-pixel shading always stays on GPU, while
 * macro-scale asynchronous workloads (DH 64x64 LOD generation, OpenVKL 3D atmospheric volume
 * updates, Embree ART acoustic updates, and background physics) shift dynamically onto CPU
 * worker cores whenever GPU utilization exceeds 85% (with 75% hysteresis to avoid oscillation).
 */
public final class HybridWorkloadScheduler {

    public static final int MODE_AUTO_HYBRID = 0;
    public static final int MODE_CPU_HEAVY = 1;
    public static final int MODE_GPU_HEAVY = 2;
    private static final HybridWorkloadScheduler INSTANCE = new HybridWorkloadScheduler();
    private static final float GPU_OVERLOAD_HIGH_THRESHOLD = 85.0f;
    private static final float GPU_OVERLOAD_LOW_THRESHOLD = 75.0f;
    private static final float GPU_FRAME_MS_HIGH_THRESHOLD = 14.5f;
    private static final float GPU_FRAME_MS_LOW_THRESHOLD = 11.5f;

    private final AtomicInteger computeMathMode = new AtomicInteger(MODE_AUTO_HYBRID);
    private final AtomicLong dhCpuOffloadDecisions = new AtomicLong(0L);
    private volatile boolean gpuPressureLatched = false;
    private volatile float smoothedGpuOverhead = 0.0f;
    private volatile float smoothedGpuFrameMs = 0.0f;

    private HybridWorkloadScheduler() {
    }

    public static HybridWorkloadScheduler getInstance() {
        return INSTANCE;
    }

    public int getComputeMathMode() {
        return computeMathMode.get();
    }

    public void setComputeMathMode(int mode) {
        this.computeMathMode.set(Math.max(MODE_AUTO_HYBRID, Math.min(MODE_GPU_HEAVY, mode)));
    }

    /**
     * Updates smoothed GPU utilization &amp; frame time telemetry from hardware Vulkan timestamps.
     */
    public void sampleGpuTelemetry() {
        float overhead = HardwareMonitor.gameGpuOverhead;
        float frameMs = HardwareMonitor.vulkanGpuFrameTimeMs;
        VulkanContext ctx = VulkanContext.getInstance();
        if (ctx.isInitialized() && frameMs <= 0.01f) {
            frameMs = ctx.getLastGpuFrameTimeMs();
        }
        updateTelemetryValues(overhead, frameMs);
    }

    /**
     * Deterministic telemetry update hook (also callable directly from unit tests).
     */
    public void updateTelemetryValues(float gpuOverheadPercent, float gpuFrameMs) {
        float clampedOverhead = Math.max(0f, Math.min(100f, Float.isFinite(gpuOverheadPercent) ? gpuOverheadPercent : 0f));
        float clampedMs = Math.max(0f, Math.min(250f, Float.isFinite(gpuFrameMs) ? gpuFrameMs : 0f));
        smoothedGpuOverhead = (smoothedGpuOverhead <= 0.01f)
                ? clampedOverhead
                : (smoothedGpuOverhead * 0.85f + clampedOverhead * 0.15f);
        smoothedGpuFrameMs = (smoothedGpuFrameMs <= 0.01f)
                ? clampedMs
                : (smoothedGpuFrameMs * 0.85f + clampedMs * 0.15f);

        if (!gpuPressureLatched) {
            if (smoothedGpuOverhead >= GPU_OVERLOAD_HIGH_THRESHOLD || smoothedGpuFrameMs >= GPU_FRAME_MS_HIGH_THRESHOLD) {
                gpuPressureLatched = true;
            }
        } else {
            if (smoothedGpuOverhead <= GPU_OVERLOAD_LOW_THRESHOLD && smoothedGpuFrameMs <= GPU_FRAME_MS_LOW_THRESHOLD) {
                gpuPressureLatched = false;
            }
        }
    }

    /**
     * Returns {@code true} when Distant Horizons 64x64 LOD terrain generation should execute
     * asynchronously on CPU worker threads instead of occupying GPU Async Compute bandwidth.
     */
    public boolean shouldOffloadDhToCpu() {
        sampleGpuTelemetry();
        int mode = computeMathMode.get();
        boolean offload = switch (mode) {
            case MODE_CPU_HEAVY -> true;
            case MODE_GPU_HEAVY -> false;
            default -> gpuPressureLatched;
        };
        if (offload) {
            dhCpuOffloadDecisions.incrementAndGet();
        }
        return offload;
    }

    /**
     * Returns recommended OpenVKL 3D atmospheric volume update interval in frames.
     */
    public int getRecommendedOpenVklUpdateIntervalFrames() {
        int mode = computeMathMode.get();
        if (mode == MODE_CPU_HEAVY) return 4;
        if (mode == MODE_GPU_HEAVY) return 16;
        return gpuPressureLatched ? 6 : 10;
    }

    /**
     * Returns recommended macro-column BLAS upload budget per frame scaled smoothly to GPU pressure.
     */
    public int getRecommendedMacroBlasBudgetPerFrame() {
        int mode = computeMathMode.get();
        if (mode == MODE_CPU_HEAVY) return 4;
        return gpuPressureLatched ? 2 : 4;
    }

    public boolean isGpuPressureLatched() {
        return gpuPressureLatched;
    }

    public float getSmoothedGpuOverhead() {
        return smoothedGpuOverhead;
    }

    public float getSmoothedGpuFrameMs() {
        return smoothedGpuFrameMs;
    }

    public long getDhCpuOffloadDecisions() {
        return dhCpuOffloadDecisions.get();
    }

    public void resetTelemetry() {
        gpuPressureLatched = false;
        smoothedGpuOverhead = 0f;
        smoothedGpuFrameMs = 0f;
        dhCpuOffloadDecisions.set(0L);
    }
}
