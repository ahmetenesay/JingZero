package net.chiretallyn.jing_zero.vulkan;

import net.chiretallyn.dlss.DLSS;
import net.chiretallyn.dlss.DlssLoader;
import net.chiretallyn.dlss.options.sl_DLSSDOptions;
import net.chiretallyn.dlss.options.sl_DLSSGOptions;
import net.chiretallyn.dlss.options.sl_DLSSOptions;
import net.chiretallyn.dlss.options.sl_DeepDVCOptions;
import net.chiretallyn.dlss.options.sl_NISOptions;
import net.chiretallyn.dlss.options.sl_Preferences;
import net.chiretallyn.dlss.options.sl_ReflexOptions;
import net.chiretallyn.dlss.types.sl_AdapterInfo;
import net.chiretallyn.dlss.types.sl_ViewportHandle;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.util.Locale;

/**
 * NVIDIA Streamline 2.x Full Vulkan Feature Suite Bridge.
 * <p>
 * Connects ALL Vulkan-compatible features shipped in {@code natives/dlss/windows-x64/}:
 * <ul>
 *   <li>{@code SL_FEATURE_DLSS} (DLSS Super Resolution &amp; DLAA — {@code sl.dlss.dll} + {@code nvngx_dlss.dll})</li>
 *   <li>{@code SL_FEATURE_DLSS_RR} (DLSS Ray Reconstruction — {@code sl.dlss_d.dll} + {@code nvngx_dlssd.dll})</li>
 *   <li>{@code SL_FEATURE_DLSS_G} (DLSS Frame Generation — {@code sl.dlss_g.dll} + {@code nvngx_dlssg.dll}, RTX 40/50+)</li>
 *   <li>{@code SL_FEATURE_NIS} (NVIDIA Image Scaling — {@code sl.nis.dll}, cross-vendor Vulkan GPU support!)</li>
 *   <li>{@code SL_FEATURE_REFLEX} + {@code SL_FEATURE_PCL} (NVIDIA Reflex + PC Latency — {@code sl.reflex.dll}, {@code sl.pcl.dll})</li>
 *   <li>{@code SL_FEATURE_DEEPDVC} (NVIDIA DeepDVC AI Dynamic Vibrance — {@code sl.deepdvc.dll} + {@code nvngx_deepdvc.dll})</li>
 * </ul>
 * Also probes optional next-gen Streamline constants ({@code SL_FEATURE_DLSS_NR}, {@code SL_FEATURE_LATEWARP})
 * and reports honest runtime capability flags without ever crashing on unsupported adapters or non-interposed devices.
 */
public final class VulkanDlssUpscaler {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-Streamline");
    private static final VulkanDlssUpscaler INSTANCE = new VulkanDlssUpscaler();

    private static final long SL_SDK_VERSION = 20000L; // Streamline 2.x
    private static final int SL_RESULT_OK = 0;

    private boolean initAttempted = false;
    private boolean slInitialized = false;
    private boolean vulkanBound = false;

    // Live hardware/plugin capability flags queried via slIsFeatureSupported
    private boolean dlssSupported = false;
    private boolean dlssRrSupported = false;
    private boolean dlssGSupported = false;
    private boolean nisSupported = false;
    private boolean reflexSupported = false;
    private boolean pclSupported = false;
    private boolean deepDvcSupported = false;
    private boolean dlssNrSupported = false;
    private boolean latewarpSupported = false;

    // Live configuration state driven by JZVideoConfig
    private volatile boolean cfgRayReconstruction = false;
    private volatile int cfgFrameGenMode = 0; // 0=Off, 1=On (2x)
    private volatile boolean cfgDeepDvcEnabled = false;
    private volatile float cfgDeepDvcIntensity = 0.50f;
    private volatile float cfgDeepDvcSatBoost = 0.25f;
    private volatile boolean cfgReflexEnabled = true;
    private volatile boolean cfgReflexBoost = false;
    private volatile float cfgNisSharpness = 0.35f;

    private int activeOutW = 0;
    private int activeOutH = 0;
    private int activeMode = -1;
    private int frameIndex = 0;

    private VulkanDlssUpscaler() {
    }

    public static VulkanDlssUpscaler getInstance() {
        return INSTANCE;
    }

    private static int mapDlssMode(int upscalingMode) {
        return switch (upscalingMode) {
            case 0 -> 3;     // eMaxQuality
            case 1, 2 -> 2;  // eBalanced
            case 3 -> 1;     // eMaxPerformance
            case 4 -> 4;     // eUltraPerformance
            case 5 -> 5;     // eUltraQuality
            default -> 6;    // eDLAA
        };
    }

    private static boolean isNvidiaAdapter(VulkanContext ctx) {
        if (ctx == null || ctx.getPhysicalDeviceInfo() == null) {
            return false;
        }
        var info = ctx.getPhysicalDeviceInfo();
        if (info.vendorId() == net.chiretallyn.jing_zero.hardware.PlatformOptimizationProfile.PCI_VENDOR_NVIDIA) {
            return true;
        }
        if (info.name() == null) {
            return false;
        }
        String n = info.name().toLowerCase(Locale.ROOT);
        return n.contains("nvidia") || n.contains("geforce") || n.contains("rtx") || n.contains("quadro");
    }

    public void configureStreamlineExtras(
            boolean rayReconstruction,
            int frameGenMode,
            boolean deepDvcEnabled,
            float deepDvcIntensity,
            float deepDvcSatBoost,
            float nisSharpness) {
        this.cfgRayReconstruction = rayReconstruction;
        this.cfgFrameGenMode = Math.max(0, Math.min(1, frameGenMode));
        this.cfgDeepDvcEnabled = deepDvcEnabled;
        this.cfgDeepDvcIntensity = Math.max(0.0f, Math.min(1.0f, deepDvcIntensity));
        this.cfgDeepDvcSatBoost = Math.max(0.0f, Math.min(1.0f, deepDvcSatBoost));
        this.cfgNisSharpness = Math.max(0.0f, Math.min(1.0f, nisSharpness));
        if (slInitialized && vulkanBound) {
            applyDynamicFeatureOptions();
        }
    }

    public void configureReflex(boolean enabled, boolean boost) {
        this.cfgReflexEnabled = enabled;
        this.cfgReflexBoost = boost;
        if (slInitialized && vulkanBound && reflexSupported) {
            try (Arena arena = Arena.ofConfined()) {
                MemorySegment rOpts = sl_ReflexOptions.allocate(arena);
                rOpts.fill((byte) 0);
                sl_ReflexOptions.mode(rOpts, !enabled ? 0 : (boost ? 2 : 1)); // 0=Off, 1=LowLatency, 2=LowLatencyWithBoost
                sl_ReflexOptions.frameLimitUs(rOpts, 0);
                sl_ReflexOptions.useMarkersToOptimize(rOpts, true);
                DLSS.slReflexSetOptions(rOpts);
            } catch (Throwable ignored) {
            }
        }
    }

    public synchronized boolean ensureInitialized(
            MemorySegment vkInstance,
            MemorySegment vkPhysicalDevice,
            MemorySegment vkDevice,
            int queueFamily,
            int outputWidth,
            int outputHeight,
            int upscalingMode) {
        return ensureInitialized(vkInstance, vkPhysicalDevice, vkDevice, queueFamily, outputWidth, outputHeight, upscalingMode, false);
    }

    public synchronized boolean ensureInitialized(
            MemorySegment vkInstance,
            MemorySegment vkPhysicalDevice,
            MemorySegment vkDevice,
            int queueFamily,
            int outputWidth,
            int outputHeight,
            int upscalingMode,
            boolean allowNonNvidiaForNis) {
        if (outputWidth <= 0 || outputHeight <= 0) return false;
        int dlssMode = mapDlssMode(upscalingMode);
        if (slInitialized && vulkanBound
                && activeOutW == outputWidth && activeOutH == outputHeight && activeMode == dlssMode) {
            return dlssSupported || dlssRrSupported || nisSupported || deepDvcSupported;
        }
        if (initAttempted && (!slInitialized || !vulkanBound)) {
            return false;
        }

        try {
            VulkanContext ctx = VulkanContext.getInstance();
            boolean nvidia = isNvidiaAdapter(ctx);
            if (!nvidia && !allowNonNvidiaForNis) {
                initAttempted = true;
                LOGGER.info("[VulkanDlssUpscaler] Non-NVIDIA GPU detected; DLSS/Reflex bypassed cleanly (NIS remains cross-vendor).");
                return false;
            }
            if (!DlssLoader.isAvailable()) {
                initAttempted = true;
                LOGGER.warn("[VulkanDlssUpscaler] Streamline native libraries unavailable; falling back.");
                return false;
            }
            initAttempted = true;

            try (Arena arena = Arena.ofConfined()) {
                if (!slInitialized) {
                    var loadedPath = DlssLoader.getLoadedPath();
                    String pluginDirStr = (loadedPath != null && loadedPath.getParent() != null)
                            ? loadedPath.getParent().toAbsolutePath().toString()
                            : null;

                    MemorySegment pref = sl_Preferences.allocate(arena);
                    pref.fill((byte) 0);
                    // Populate exact NVIDIA Streamline sl_BaseStructure (structType = kStructTypePreferences, structVersion = 1)
                    // Leaving structType zeroed causes slInit to reject with sl_Result_eErrorInvalidParameter (25)!
                    MemorySegment base = sl_Preferences.base(pref);
                    MemorySegment st = net.chiretallyn.dlss.types.sl_BaseStructure.structType(base);
                    net.chiretallyn.dlss.types.sl_StructType.data1(st, 0x1ca10965);
                    net.chiretallyn.dlss.types.sl_StructType.data2(st, (short) 0xbf8e);
                    net.chiretallyn.dlss.types.sl_StructType.data3(st, (short) 0x432b);
                    byte[] prefUuidTail = {(byte) 0x8d, (byte) 0xa1, (byte) 0x67, (byte) 0x16, (byte) 0xd8, (byte) 0x79, (byte) 0xfb, (byte) 0x14};
                    for (int ui = 0; ui < 8; ui++) {
                        st.set(ValueLayout.JAVA_BYTE, 8L + ui, prefUuidTail[ui]);
                    }
                    net.chiretallyn.dlss.types.sl_BaseStructure.structVersion(base, 1L);
                    sl_Preferences.showConsole(pref, false);
                    sl_Preferences.logLevel(pref, DLSS.sl_LogLevel_eOff());
                    if (pluginDirStr != null) {
                        byte[] utf16Bytes = (pluginDirStr + "\0").getBytes(java.nio.charset.StandardCharsets.UTF_16LE);
                        MemorySegment wDir = arena.allocate(utf16Bytes.length, 2L);
                        MemorySegment.copy(MemorySegment.ofArray(utf16Bytes), 0L, wDir, 0L, utf16Bytes.length);
                        MemorySegment wDirPtrs = arena.allocateFrom(ValueLayout.JAVA_LONG, wDir.address());
                        sl_Preferences.pathsToPlugins(pref, wDirPtrs);
                        sl_Preferences.numPathsToPlugins(pref, 1);
                    }
                    sl_Preferences.flags(pref,
                            (long) DLSS.sl_PreferenceFlags_eUseManualHooking()
                                    | (long) DLSS.sl_PreferenceFlags_eDisableDebugText());
                    MemorySegment features = arena.allocateFrom(ValueLayout.JAVA_INT,
                            DLSS.SL_FEATURE_DLSS(),
                            DLSS.SL_FEATURE_DLSS_RR(),
                            DLSS.SL_FEATURE_DLSS_G(),
                            DLSS.SL_FEATURE_NIS(),
                            DLSS.SL_FEATURE_REFLEX(),
                            DLSS.SL_FEATURE_PCL(),
                            DLSS.SL_FEATURE_DEEPDVC());
                    sl_Preferences.featuresToLoad(pref, features);
                    sl_Preferences.numFeaturesToLoad(pref, 7);
                    sl_Preferences.applicationId(pref, 0x4A5A5230); // "JZR0"
                    sl_Preferences.engine(pref, DLSS.sl_EngineType_eCustom());
                    sl_Preferences.engineVersion(pref, arena.allocateFrom("1.20.1"));
                    sl_Preferences.projectId(pref, arena.allocateFrom("JingZero"));
                    sl_Preferences.renderAPI(pref, DLSS.sl_RenderAPI_eVulkan());

                    long sdkVer214 = (2L << 32) | (14L << 16) | 16L;
                    int initRes = DLSS.slInit(pref, sdkVer214);
                    if (initRes != SL_RESULT_OK) {
                        initRes = DLSS.slInit(pref, SL_SDK_VERSION);
                    }
                    if (initRes != SL_RESULT_OK) {
                        LOGGER.warn("[VulkanDlssUpscaler] slInit returned {}; falling back cleanly.", initRes);
                        return false;
                    }
                    slInitialized = true;

                    MemorySegment adapterInfo = sl_AdapterInfo.allocate(arena);
                    adapterInfo.fill((byte) 0);
                    dlssSupported = (DLSS.slIsFeatureSupported(DLSS.SL_FEATURE_DLSS(), adapterInfo) == SL_RESULT_OK);
                    dlssRrSupported = (DLSS.slIsFeatureSupported(DLSS.SL_FEATURE_DLSS_RR(), adapterInfo) == SL_RESULT_OK);
                    dlssGSupported = (DLSS.slIsFeatureSupported(DLSS.SL_FEATURE_DLSS_G(), adapterInfo) == SL_RESULT_OK);
                    nisSupported = (DLSS.slIsFeatureSupported(DLSS.SL_FEATURE_NIS(), adapterInfo) == SL_RESULT_OK);
                    reflexSupported = (DLSS.slIsFeatureSupported(DLSS.SL_FEATURE_REFLEX(), adapterInfo) == SL_RESULT_OK);
                    pclSupported = (DLSS.slIsFeatureSupported(DLSS.SL_FEATURE_PCL(), adapterInfo) == SL_RESULT_OK);
                    deepDvcSupported = (DLSS.slIsFeatureSupported(DLSS.SL_FEATURE_DEEPDVC(), adapterInfo) == SL_RESULT_OK);
                    dlssNrSupported = (DLSS.slIsFeatureSupported(DLSS.SL_FEATURE_DLSS_NR(), adapterInfo) == SL_RESULT_OK);
                    latewarpSupported = (DLSS.slIsFeatureSupported(DLSS.SL_FEATURE_LATEWARP(), adapterInfo) == SL_RESULT_OK);

                    LOGGER.info("[VulkanDlssUpscaler] Streamline features probed | DLSS={} | DLSS-RR={} | DLSS-G={} | NIS={} | Reflex={} | PCL={} | DeepDVC={} | DLSS-NR={} | LateWarp={}",
                            dlssSupported, dlssRrSupported, dlssGSupported, nisSupported,
                            reflexSupported, pclSupported, deepDvcSupported, dlssNrSupported, latewarpSupported);
                }

                if (!vulkanBound) {
                    var lookup = DlssLoader.getLookup();
                    var optSetVk = (lookup != null) ? lookup.find("slSetVulkanInfo") : java.util.Optional.<MemorySegment>empty();
                    if (optSetVk.isEmpty()) {
                        LOGGER.info("[VulkanDlssUpscaler] Streamline slSetVulkanInfo symbol unavailable; Vulkan Streamline requires interposer hook.");
                        return false;
                    }
                    MemorySegment vkInfo = arena.allocate(64L, 8L);
                    vkInfo.fill((byte) 0);
                    vkInfo.set(ValueLayout.JAVA_LONG, 0L, vkDevice.address());
                    vkInfo.set(ValueLayout.JAVA_LONG, 8L, vkInstance.address());
                    vkInfo.set(ValueLayout.JAVA_LONG, 16L, vkPhysicalDevice.address());
                    vkInfo.set(ValueLayout.JAVA_INT, 24L, 0);
                    vkInfo.set(ValueLayout.JAVA_INT, 28L, queueFamily);
                    vkInfo.set(ValueLayout.JAVA_INT, 32L, 0);
                    vkInfo.set(ValueLayout.JAVA_INT, 36L, queueFamily);

                    MethodHandle mhSetVk = Linker.nativeLinker().downcallHandle(
                            optSetVk.get(), FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS));
                    int bindRes = (int) mhSetVk.invokeExact(vkInfo);
                    if (bindRes != SL_RESULT_OK) {
                        LOGGER.warn("[VulkanDlssUpscaler] slSetVulkanInfo returned {}; falling back cleanly.", bindRes);
                        return false;
                    }
                    vulkanBound = true;
                }

                this.activeOutW = outputWidth;
                this.activeOutH = outputHeight;
                this.activeMode = dlssMode;
                applyDynamicFeatureOptions();
                return dlssSupported || dlssRrSupported || nisSupported || deepDvcSupported;
            }
        } catch (Throwable t) {
            initAttempted = true;
            LOGGER.warn("[VulkanDlssUpscaler] Streamline init skipped ({}); falling back cleanly.", t.getMessage());
            return false;
        }
    }

    private void applyDynamicFeatureOptions() {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment vp = sl_ViewportHandle.allocate(arena);
            vp.fill((byte) 0);

            if (dlssSupported) {
                MemorySegment opts = sl_DLSSOptions.allocate(arena);
                opts.fill((byte) 0);
                sl_DLSSOptions.mode(opts, activeMode);
                sl_DLSSOptions.outputWidth(opts, activeOutW);
                sl_DLSSOptions.outputHeight(opts, activeOutH);
                sl_DLSSOptions.sharpness(opts, 0.0f);
                sl_DLSSOptions.preExposure(opts, 1.0f);
                sl_DLSSOptions.exposureScale(opts, 1.0f);
                sl_DLSSOptions.colorBuffersHDR(opts, 1);
                DLSS.slDLSSSetOptions(vp, opts);
            }
            if (dlssRrSupported) {
                MemorySegment rrOpts = sl_DLSSDOptions.allocate(arena);
                rrOpts.fill((byte) 0);
                sl_DLSSDOptions.mode(rrOpts, cfgRayReconstruction ? activeMode : 0);
                sl_DLSSDOptions.outputWidth(rrOpts, activeOutW);
                sl_DLSSDOptions.outputHeight(rrOpts, activeOutH);
                sl_DLSSDOptions.sharpness(rrOpts, 0.0f);
                sl_DLSSDOptions.preExposure(rrOpts, 1.0f);
                sl_DLSSDOptions.exposureScale(rrOpts, 1.0f);
                sl_DLSSDOptions.colorBuffersHDR(rrOpts, 1);
                DLSS.slDLSSDSetOptions(vp, rrOpts);
            }
            if (dlssGSupported) {
                MemorySegment gOpts = sl_DLSSGOptions.allocate(arena);
                gOpts.fill((byte) 0);
                sl_DLSSGOptions.mode(gOpts, cfgFrameGenMode > 0 ? 1 : 0);
                sl_DLSSGOptions.numFramesToGenerate(gOpts, cfgFrameGenMode > 0 ? 1 : 0);
                DLSS.slDLSSGSetOptions(vp, gOpts);
            }
            if (nisSupported) {
                MemorySegment nOpts = sl_NISOptions.allocate(arena);
                nOpts.fill((byte) 0);
                sl_NISOptions.mode(nOpts, 1 /* eScaler */);
                sl_NISOptions.hdrMode(nOpts, 1 /* eLinear */);
                sl_NISOptions.sharpness(nOpts, cfgNisSharpness);
                DLSS.slNISSetOptions(vp, nOpts);
            }
            if (deepDvcSupported) {
                MemorySegment dOpts = sl_DeepDVCOptions.allocate(arena);
                dOpts.fill((byte) 0);
                sl_DeepDVCOptions.mode(dOpts, cfgDeepDvcEnabled ? 1 : 0);
                sl_DeepDVCOptions.intensity(dOpts, cfgDeepDvcIntensity);
                sl_DeepDVCOptions.saturationBoost(dOpts, cfgDeepDvcSatBoost);
                DLSS.slDeepDVCSetOptions(vp, dOpts);
            }
            if (reflexSupported) {
                configureReflex(cfgReflexEnabled, cfgReflexBoost);
            }
        } catch (Throwable ignored) {
        }
    }

    public synchronized boolean execute(MemorySegment cmd) {
        return executeFeature(cmd, (cfgRayReconstruction && dlssRrSupported)
                ? DLSS.SL_FEATURE_DLSS_RR()
                : DLSS.SL_FEATURE_DLSS());
    }

    public synchronized boolean executeNis(MemorySegment cmd) {
        if (!nisSupported) return false;
        return executeFeature(cmd, DLSS.SL_FEATURE_NIS());
    }

    public synchronized boolean executeDeepDvc(MemorySegment cmd) {
        if (!cfgDeepDvcEnabled || !deepDvcSupported) return false;
        return executeFeature(cmd, DLSS.SL_FEATURE_DEEPDVC());
    }

    private boolean executeFeature(MemorySegment cmd, int featureId) {
        if (!slInitialized || !vulkanBound || cmd == null || cmd.equals(MemorySegment.NULL)) {
            return false;
        }
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment pFrameIdx = arena.allocateFrom(ValueLayout.JAVA_INT, ++frameIndex);
            MemorySegment pToken = arena.allocate(ValueLayout.JAVA_LONG);
            if (DLSS.slGetNewFrameToken(pToken, pFrameIdx) != SL_RESULT_OK) {
                return false;
            }
            MemorySegment token = MemorySegment.ofAddress(pToken.get(ValueLayout.JAVA_LONG, 0L));
            MemorySegment vp = sl_ViewportHandle.allocate(arena);
            vp.fill((byte) 0);
            MemorySegment inputs = arena.allocateFrom(ValueLayout.JAVA_LONG, vp.address());
            return DLSS.slEvaluateFeature(featureId, token, inputs, 1, cmd) == SL_RESULT_OK;
        } catch (Throwable t) {
            return false;
        }
    }

    public boolean isReady() {
        return slInitialized && vulkanBound;
    }

    public boolean isDlssSupported() {
        return dlssSupported;
    }

    public boolean isDlssRrSupported() {
        return dlssRrSupported;
    }

    public boolean isDlssGSupported() {
        return dlssGSupported;
    }

    public boolean isNisSupported() {
        return nisSupported;
    }

    public boolean isReflexSupported() {
        return reflexSupported;
    }

    public boolean isPclSupported() {
        return pclSupported;
    }

    public boolean isDeepDvcSupported() {
        return deepDvcSupported;
    }

    public boolean isDlssNrSupported() {
        return dlssNrSupported;
    }

    public boolean isLatewarpSupported() {
        return latewarpSupported;
    }

    public synchronized void destroy() {
        if (slInitialized) {
            try {
                DLSS.slShutdown();
            } catch (Throwable ignored) {
            }
            slInitialized = false;
        }
        dlssSupported = false;
        dlssRrSupported = false;
        dlssGSupported = false;
        nisSupported = false;
        reflexSupported = false;
        pclSupported = false;
        deepDvcSupported = false;
        dlssNrSupported = false;
        latewarpSupported = false;
        vulkanBound = false;
        initAttempted = false;
    }
}
