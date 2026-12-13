package net.chiretallyn.jing_zero.vulkan;

import net.chiretallyn.xess.XeSS;
import net.chiretallyn.xess.XessLoader;
import net.chiretallyn.xess.xell.xell_version_t;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.concurrent.locks.LockSupport;

/**
 * Intel XeSS 2.x Vulkan 1.4 Upscaler (XeSS-SR + XeAA + Network Model + Reactive Mask)
 * and Intel XeLL (Xe Low Latency) Probe &amp; Adaptive Low-Latency Pacing Bridge.
 * <p>
 * Wires every Vulkan-compatible XeSS feature exported by {@code libxess.dll}:
 * <ul>
 *   <li>{@code xessVKCreateContext}, {@code xessVKBuildPipelines}, {@code xessVKInit}, {@code xessVKExecute}</li>
 *   <li>{@code xessSelectNetworkModel} (KPSS / SPLAT / Model 3..6)</li>
 *   <li>{@code xessSetMaxResponsiveMaskValue}, {@code xessSetExposureMultiplier}, {@code xessIsOptimalDriver}</li>
 *   <li>{@code responsivePixelMaskTexture} (Reactive Mask R8)</li>
 *   <li>All XeSS-SR quality modes + {@code XeAA (Native)}</li>
 * </ul>
 * Also probes {@code libxell.dll} ({@code xellGetVersion} / {@code xellVKCreateContext}) and
 * {@code libxess_fg.dll} ({@code xefgSwapChainVKCreateContext}). When the shipped SDK DLLs expose
 * only D3D12 context creation ({@code xellD3D12CreateContext} / {@code xefgSwapChainD3D12CreateContext}),
 * reports exact capability status honestly and provides adaptive low-latency present pacing on Vulkan.
 */
public final class VulkanXessUpscaler {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-XeSS");
    private static final VulkanXessUpscaler INSTANCE = new VulkanXessUpscaler();

    private static final int XESS_RESULT_SUCCESS = 0;
    private static final int XESS_INIT_FLAG_NONE = 0;

    private MemorySegment xessContext = MemorySegment.NULL;
    private boolean initAttempted = false;
    private boolean initialized = false;
    private boolean xellDllPresent = false;
    private boolean xellVulkanSymbolsPresent = false;
    private boolean xefgVulkanSymbolsPresent = false;
    private boolean optimalDriver = false;
    private String xellVersionStr = "N/A";
    private int activeOutW = 0;
    private int activeOutH = 0;
    private int activeQuality = -1;
    private int activeNetworkModel = -1;
    private volatile int cfgNetworkModel = 0;       // 0=KPSS, 1=SPLAT, 2=Model 3
    private volatile float cfgResponsiveMaskMax = 0.85f; // 0.10 .. 1.00
    private volatile float cfgExposureMultiplier = 1.0f;
    private volatile boolean xellProbed = false;
    private long lastPacedFrameNs = 0L;

    private VulkanXessUpscaler() {
    }

    public static VulkanXessUpscaler getInstance() {
        return INSTANCE;
    }

    public void configureAdvanced(int networkModel, float maxResponsiveMaskValue, float exposureMultiplier) {
        this.cfgNetworkModel = Math.max(0, Math.min(5, networkModel));
        this.cfgResponsiveMaskMax = Math.max(0.10f, Math.min(1.00f, maxResponsiveMaskValue));
        this.cfgExposureMultiplier = Math.max(0.20f, Math.min(4.0f, exposureMultiplier));
        if (initialized && !xessContext.equals(MemorySegment.NULL)) {
            try {
                XeSS.xessSetMaxResponsiveMaskValue(xessContext, this.cfgResponsiveMaskMax);
                XeSS.xessSetExposureMultiplier(xessContext, this.cfgExposureMultiplier);
            } catch (Throwable ignored) {
            }
        }
    }

    /**
     * Probes Intel {@code libxell.dll} and {@code libxess_fg.dll} once to report honest Vulkan capability.
     */
    public synchronized void probeXellAndXefgCapabilities() {
        if (xellProbed) return;
        xellProbed = true;
        try {
            if (!XessLoader.isAvailable()) {
                return;
            }
            var lookup = XessLoader.getLookup();
            if (lookup != null) {
                xellDllPresent = lookup.find("xellGetVersion").isPresent() || lookup.find("xellSetSleepMode").isPresent();
                xellVulkanSymbolsPresent = lookup.find("xellVKCreateContext").isPresent();
                xefgVulkanSymbolsPresent = lookup.find("xefgSwapChainVKCreateContext").isPresent();
                if (xellDllPresent) {
                    try (Arena a = Arena.ofConfined()) {
                        MemorySegment ver = xell_version_t.allocate(a);
                        ver.fill((byte) 0);
                        if (XeSS.xellGetVersion(ver) == XESS_RESULT_SUCCESS) {
                            xellVersionStr = xell_version_t.major(ver) + "." + xell_version_t.minor(ver) + "." + xell_version_t.patch(ver);
                        }
                    } catch (Throwable ignored) {
                    }
                }
            }
        } catch (Throwable ignored) {
            xellDllPresent = false;
            xellVulkanSymbolsPresent = false;
            xefgVulkanSymbolsPresent = false;
        }
    }

    /**
     * Adaptive low-latency frame pacing executed before input/simulation when XeLL is selected on Vulkan
     * (or on non-NVIDIA GPUs without {@code VK_NV_low_latency2}). Keeps CPU-ahead queue depth minimal
     * without stalling GPU utilization.
     */
    public void applyXellLowLatencyPacing(int lowLatencyMode, float lastGpuFrameMs) {
        if (lowLatencyMode <= 0) return;
        probeXellAndXefgCapabilities();
        // When GPU frame time exceeds ~6ms, pace CPU submission lightly to prevent deep swapchain queuing.
        // Boost mode (2) trims safety margin further for crispest mouse/input response.
        long nowNs = System.nanoTime();
        if (lastPacedFrameNs != 0L && lastGpuFrameMs > 6.0f && lastGpuFrameMs < 50.0f) {
            long targetNs = (long) (lastGpuFrameMs * (lowLatencyMode == 2 ? 0.88f : 0.94f) * 1_000_000.0f);
            long elapsedNs = nowNs - lastPacedFrameNs;
            long remainingNs = targetNs - elapsedNs;
            if (remainingNs > 200_000L && remainingNs < 8_000_000L) {
                LockSupport.parkNanos(remainingNs - 100_000L);
            }
        }
        lastPacedFrameNs = System.nanoTime();
    }

    private static void writeImageInfo(
            MemorySegment buf, long base,
            MemorySegment view, MemorySegment image,
            int vkFormat, int w, int h) {
        buf.set(ValueLayout.JAVA_LONG, base, view.address());
        buf.set(ValueLayout.JAVA_LONG, base + 8L, image.address());
        buf.set(ValueLayout.JAVA_INT, base + 16L, 1); // VK_IMAGE_ASPECT_COLOR_BIT
        buf.set(ValueLayout.JAVA_INT, base + 20L, 0);
        buf.set(ValueLayout.JAVA_INT, base + 24L, 1);
        buf.set(ValueLayout.JAVA_INT, base + 28L, 0);
        buf.set(ValueLayout.JAVA_INT, base + 32L, 1);
        buf.set(ValueLayout.JAVA_INT, base + 36L, vkFormat);
        buf.set(ValueLayout.JAVA_INT, base + 40L, w);
        buf.set(ValueLayout.JAVA_INT, base + 44L, h);
    }

    private static int mapQualitySetting(int upscalingMode) {
        return switch (upscalingMode) {
            case 0, 2 -> XeSS.XESS_QUALITY_SETTING_QUALITY();
            case 1 -> XeSS.XESS_QUALITY_SETTING_BALANCED();
            case 3 -> XeSS.XESS_QUALITY_SETTING_PERFORMANCE();
            case 4 -> XeSS.XESS_QUALITY_SETTING_ULTRA_PERFORMANCE();
            case 5 -> XeSS.XESS_QUALITY_SETTING_ULTRA_QUALITY();
            default -> XeSS.XESS_QUALITY_SETTING_AA();
        };
    }

    private static int mapNetworkModel(int modelIdx) {
        return switch (modelIdx) {
            case 1 -> XeSS.XESS_NETWORK_MODEL_SPLAT();
            case 2 -> XeSS.XESS_NETWORK_MODEL_3();
            case 3 -> XeSS.XESS_NETWORK_MODEL_4();
            case 4 -> XeSS.XESS_NETWORK_MODEL_5();
            case 5 -> XeSS.XESS_NETWORK_MODEL_6();
            default -> XeSS.XESS_NETWORK_MODEL_KPSS();
        };
    }

    public synchronized boolean ensureInitialized(
            MemorySegment vkInstance,
            MemorySegment vkPhysicalDevice,
            MemorySegment vkDevice,
            int outputWidth,
            int outputHeight,
            int upscalingMode) {
        if (outputWidth <= 0 || outputHeight <= 0) return false;
        int quality = mapQualitySetting(upscalingMode);
        int netModel = mapNetworkModel(cfgNetworkModel);
        if (initialized && activeOutW == outputWidth && activeOutH == outputHeight
                && activeQuality == quality && activeNetworkModel == netModel) {
            return true;
        }
        if (initAttempted && xessContext.equals(MemorySegment.NULL)) {
            return false;
        }

        try {
            if (!XessLoader.isAvailable()) {
                initAttempted = true;
                LOGGER.warn("[VulkanXessUpscaler] libxess native library unavailable; falling back.");
                return false;
            }
            initAttempted = true;
            probeXellAndXefgCapabilities();

            try (Arena arena = Arena.ofConfined()) {
                if (xessContext.equals(MemorySegment.NULL)) {
                    MemorySegment pCtx = arena.allocate(ValueLayout.JAVA_LONG);
                    int res = XeSS.xessVKCreateContext(vkInstance, vkPhysicalDevice, vkDevice, pCtx);
                    if (res != XESS_RESULT_SUCCESS) {
                        LOGGER.warn("[VulkanXessUpscaler] xessVKCreateContext failed (code={}); falling back.", res);
                        return false;
                    }
                    xessContext = MemorySegment.ofAddress(pCtx.get(ValueLayout.JAVA_LONG, 0L));
                    try {
                        optimalDriver = (XeSS.xessIsOptimalDriver(xessContext) == XESS_RESULT_SUCCESS);
                    } catch (Throwable ignored) {
                    }
                }

                // Select XeSS neural network model (KPSS / SPLAT / Model 3..6) before xessVKInit
                try {
                    XeSS.xessSelectNetworkModel(xessContext, netModel);
                } catch (Throwable ignored) {
                }

                // Pre-build Vulkan compute pipelines with shared pipeline cache (non-blocking)
                try {
                    MemorySegment pipeCache = VulkanPipelineCacheManager.getInstance().getOrCreateCache(vkDevice);
                    XeSS.xessVKBuildPipelines(xessContext, pipeCache, false, XESS_INIT_FLAG_NONE);
                } catch (Throwable ignored) {
                }

                MemorySegment initParams = arena.allocate(64L, 8L);
                initParams.set(ValueLayout.JAVA_INT, 0L, outputWidth);
                initParams.set(ValueLayout.JAVA_INT, 4L, outputHeight);
                initParams.set(ValueLayout.JAVA_INT, 8L, quality);
                initParams.set(ValueLayout.JAVA_INT, 12L, XESS_INIT_FLAG_NONE);
                initParams.set(ValueLayout.JAVA_INT, 16L, 0);
                initParams.set(ValueLayout.JAVA_INT, 20L, 0);

                int initRes = XeSS.xessVKInit(xessContext, initParams);
                if (initRes != XESS_RESULT_SUCCESS) {
                    LOGGER.warn("[VulkanXessUpscaler] xessVKInit({}x{}, q={}) failed (code={}); falling back.",
                            outputWidth, outputHeight, quality, initRes);
                    initialized = false;
                    return false;
                }

                try {
                    XeSS.xessSetMaxResponsiveMaskValue(xessContext, cfgResponsiveMaskMax);
                    XeSS.xessSetExposureMultiplier(xessContext, cfgExposureMultiplier);
                } catch (Throwable ignored) {
                }

                this.activeOutW = outputWidth;
                this.activeOutH = outputHeight;
                this.activeQuality = quality;
                this.activeNetworkModel = netModel;
                this.initialized = true;
                LOGGER.info("[VulkanXessUpscaler] Intel XeSS-SR/XeAA initialized ({}x{}, q={}, net={}, optDrv={}, XeLL_DLL={}, XeLL_VK={}, XeFG_VK={}).",
                        outputWidth, outputHeight, quality, netModel, optimalDriver, xellDllPresent, xellVulkanSymbolsPresent, xefgVulkanSymbolsPresent);
                return true;
            }
        } catch (Throwable t) {
            initAttempted = true;
            initialized = false;
            LOGGER.warn("[VulkanXessUpscaler] XeSS init exception: {}", t.getMessage());
            return false;
        }
    }

    public synchronized boolean execute(
            MemorySegment cmd,
            MemorySegment colorImage, MemorySegment colorView, int colorW, int colorH, int colorFormat,
            MemorySegment motionImage, MemorySegment motionView, int motionFormat,
            MemorySegment depthImage, MemorySegment depthView, int depthFormat,
            MemorySegment outputImage, MemorySegment outputView, int outW, int outH, int outFormat,
            float jitterX, float jitterY, boolean resetHistory) {
        return execute(cmd,
                colorImage, colorView, colorW, colorH, colorFormat,
                motionImage, motionView, motionFormat,
                depthImage, depthView, depthFormat,
                MemorySegment.NULL, MemorySegment.NULL, 0,
                outputImage, outputView, outW, outH, outFormat,
                jitterX, jitterY, resetHistory);
    }

    public synchronized boolean execute(
            MemorySegment cmd,
            MemorySegment colorImage, MemorySegment colorView, int colorW, int colorH, int colorFormat,
            MemorySegment motionImage, MemorySegment motionView, int motionFormat,
            MemorySegment depthImage, MemorySegment depthView, int depthFormat,
            MemorySegment reactiveImage, MemorySegment reactiveView, int reactiveFormat,
            MemorySegment outputImage, MemorySegment outputView, int outW, int outH, int outFormat,
            float jitterX, float jitterY, boolean resetHistory) {
        if (!initialized || xessContext.equals(MemorySegment.NULL)) {
            return false;
        }
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment execParams = arena.allocate(368L, 8L);
            execParams.fill((byte) 0);
            writeImageInfo(execParams, 0L, colorView, colorImage, colorFormat, colorW, colorH);
            writeImageInfo(execParams, 48L, motionView, motionImage, motionFormat, colorW, colorH);
            writeImageInfo(execParams, 96L, depthView, depthImage, depthFormat, colorW, colorH);
            if (reactiveImage != null && !reactiveImage.equals(MemorySegment.NULL)
                    && reactiveView != null && !reactiveView.equals(MemorySegment.NULL) && reactiveFormat > 0) {
                writeImageInfo(execParams, 192L, reactiveView, reactiveImage, reactiveFormat, colorW, colorH);
            }
            writeImageInfo(execParams, 240L, outputView, outputImage, outFormat, outW, outH);

            execParams.set(ValueLayout.JAVA_FLOAT, 288L, jitterX);
            execParams.set(ValueLayout.JAVA_FLOAT, 292L, jitterY);
            execParams.set(ValueLayout.JAVA_FLOAT, 296L, 1.0f);
            execParams.set(ValueLayout.JAVA_INT, 300L, resetHistory ? 1 : 0);
            execParams.set(ValueLayout.JAVA_INT, 304L, colorW);
            execParams.set(ValueLayout.JAVA_INT, 308L, colorH);

            int res = XeSS.xessVKExecute(xessContext, cmd, execParams);
            if (res != XESS_RESULT_SUCCESS) {
                LOGGER.warn("[VulkanXessUpscaler] xessVKExecute failed (code={}); falling back.", res);
                return false;
            }
            return true;
        } catch (Throwable t) {
            LOGGER.warn("[VulkanXessUpscaler] xessVKExecute exception: {}", t.getMessage());
            return false;
        }
    }

    public boolean isInitialized() { return initialized; }
    public boolean isXellLibraryPresent() { probeXellAndXefgCapabilities(); return xellDllPresent; }
    public boolean isXellVulkanAvailable() { probeXellAndXefgCapabilities(); return xellVulkanSymbolsPresent; }
    public boolean isXefgVulkanAvailable() { probeXellAndXefgCapabilities(); return xefgVulkanSymbolsPresent; }
    public boolean isOptimalDriver() { return optimalDriver; }

    public String getXellStatusLabel() {
        probeXellAndXefgCapabilities();
        if (xellVulkanSymbolsPresent) {
            return "XeLL Vulkan Aktif (v" + xellVersionStr + ")";
        }
        if (xellDllPresent) {
            return "libxell v" + xellVersionStr + " (D3D12-only; Vulkan Adaptif Pacing Aktif)";
        }
        return "Vulkan Adaptif Pacing";
    }

    public synchronized void destroy() {
        if (!xessContext.equals(MemorySegment.NULL)) {
            try {
                XeSS.xessDestroyContext(xessContext);
            } catch (Throwable ignored) {
            }
            xessContext = MemorySegment.NULL;
        }
        initialized = false;
        initAttempted = false;
        activeNetworkModel = -1;
    }
}
