package net.chiretallyn.jing_zero.hardware;

import net.chiretallyn.jing_zero.input.GlfwGamepadManager;
import net.chiretallyn.jing_zero.threading.CpuArchitecture;
import net.chiretallyn.jing_zero.threading.CpuIsaCapabilities;
import net.chiretallyn.oidn.OIDNNative;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * <h1>PlatformOptimizationProfile</h1>
 * Unified Cross-Platform <b>OS &times; CPU Architecture &times; CPU Vendor &times; GPU Vendor</b>
 * Native Optimization Matrix driving every engine subsystem (Vulkan, Skia, GLFW, oneTBB, oneMKL,
 * Embree 4, OpenVKL, OIDN, Miniaudio, XeSS/XeLL, and NVIDIA Streamline).
 * <ul>
 *   <li><b>OS-Specific Presentation &amp; Scheduling:</b>
 *     <ul>
 *       <li><b>Windows:</b> DXGI Flip-Model / MPO via {@code VK_EXT_full_screen_exclusive},
 *           {@code VK_NV_low_latency2}, Windows MMCSS ({@code avrt.dll!AvSetMmThreadCharacteristicsW("Games")}),
 *           {@code winmm.dll!timeBeginPeriod(1)}, and WASAPI low-latency audio.</li>
 *       <li><b>Linux (Wayland / X11):</b> {@code VK_KHR_present_id} + {@code VK_KHR_present_wait},
 *           DMA-BUF ({@code VK_KHR_external_memory_fd}), {@code libc!prctl(PR_SET_TIMERSLACK, 50us)},
 *           and PipeWire/PulseAudio/ALSA low-latency audio.</li>
 *       <li><b>macOS (Apple Silicon / x86_64):</b> MoltenVK Metal {@code CAMetalLayer} via
 *           {@code VK_KHR_portability_enumeration} + {@code VK_KHR_portability_subset},
 *           {@code pthread_set_qos_class_self_np} P/E-core QoS, 128-byte cache-line alignment,
 *           Unified Memory zero-staging, and CoreAudio low-latency audio.</li>
 *     </ul>
 *   </li>
 *   <li><b>CPU Arch &amp; Vendor Optimizations:</b> x86_64 (Intel Hybrid/Tri-Hybrid/bLLC AVX10/AVX2/AVX-512
 *       vs AMD Zen / Dual-CCD X3D) and AArch64 (Apple Silicon / Snapdragon / Linux ARM64 NEON/SVE/SME).</li>
 *   <li><b>GPU Vendor Optimizations:</b> NVIDIA ({@code 0x10DE} SER/OMM/VKLL2/DLSS/CUDA),
 *       AMD ({@code 0x1002} RDNA Wave32/SAM/NIS/FSR/HIP), Intel ({@code 0x8086} XeSS/XeLL/UMA cap/SYCL),
 *       Apple ({@code 0x106B} UMA/Metal/MoltenVK).</li>
 * </ul>
 */
public final class PlatformOptimizationProfile {

    public static final int PCI_VENDOR_NVIDIA = 0x10DE;
    public static final int PCI_VENDOR_AMD = 0x1002;
    public static final int PCI_VENDOR_INTEL = 0x8086;
    public static final int PCI_VENDOR_APPLE = 0x106B;
    public static final int PCI_VENDOR_QUALCOMM = 0x5143;
    public static final int PCI_VENDOR_ARM = 0x13B5;
    private static final Logger LOGGER = LogManager.getLogger("JingZero-PlatformOpt");
    private static final PlatformOptimizationProfile INSTANCE = new PlatformOptimizationProfile();
    // Native OS optimization handles (bound lazily & safely via Panama FFM)
    private static final MethodHandle MH_WIN_TIME_BEGIN_PERIOD;
    private static final MethodHandle MH_WIN_TIME_END_PERIOD;
    private static final MethodHandle MH_WIN_AV_SET_MM_THREAD;
    private static final MethodHandle MH_LINUX_PRCTL;
    private static final MethodHandle MH_MACOS_SET_QOS;

    static {
        Linker linker = Linker.nativeLinker();
        MethodHandle tBegin = null, tEnd = null, avSet = null, prctl = null, macQos = null;
        if (HardwareMonitor.IS_WINDOWS) {
            try {
                SymbolLookup winmm = SymbolLookup.libraryLookup("winmm", Arena.global());
                tBegin = winmm.find("timeBeginPeriod").map(s -> linker.downcallHandle(
                        s, FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_INT))).orElse(null);
                tEnd = winmm.find("timeEndPeriod").map(s -> linker.downcallHandle(
                        s, FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_INT))).orElse(null);
            } catch (Throwable ignored) {
            }
            try {
                SymbolLookup avrt = SymbolLookup.libraryLookup("avrt", Arena.global());
                avSet = avrt.find("AvSetMmThreadCharacteristicsW").map(s -> linker.downcallHandle(
                        s, FunctionDescriptor.of(ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS))).orElse(null);
            } catch (Throwable ignored) {
            }
        } else if (HardwareMonitor.IS_LINUX) {
            try {
                SymbolLookup libc = linker.defaultLookup();
                prctl = libc.find("prctl").map(s -> linker.downcallHandle(
                        s, FunctionDescriptor.of(ValueLayout.JAVA_INT,
                                ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG,
                                ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG))).orElse(null);
            } catch (Throwable ignored) {
            }
        } else if (HardwareMonitor.IS_MAC) {
            try {
                SymbolLookup libsys = linker.defaultLookup();
                macQos = libsys.find("pthread_set_qos_class_self_np").map(s -> linker.downcallHandle(
                        s, FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT))).orElse(null);
            } catch (Throwable ignored) {
            }
        }
        MH_WIN_TIME_BEGIN_PERIOD = tBegin;
        MH_WIN_TIME_END_PERIOD = tEnd;
        MH_WIN_AV_SET_MM_THREAD = avSet;
        MH_LINUX_PRCTL = prctl;
        MH_MACOS_SET_QOS = macQos;
    }

    private final OsType osType;
    private final CpuArch cpuArch;
    private final CpuVendor cpuVendor;
    private final int cacheLineBytes;
    private final CpuIsaCapabilities.SimdTier simdTier;
    private final AtomicBoolean osRuntimeApplied = new AtomicBoolean(false);
    private final AtomicBoolean winTimerBoosted = new AtomicBoolean(false);
    // Live GPU profile bound once VulkanDeviceSelector chooses the primary GPU
    private volatile GpuVendor gpuVendor = GpuVendor.UNKNOWN;
    private volatile String gpuName = "Unbound";
    private volatile boolean gpuDiscrete = true;
    private volatile boolean gpuUnifiedMemory = false;
    private volatile int gpuSubgroupSize = 32;
    private volatile long gpuRebarBytes = 0L;
    private PlatformOptimizationProfile() {
        if (HardwareMonitor.IS_WINDOWS) this.osType = OsType.WINDOWS;
        else if (HardwareMonitor.IS_LINUX) this.osType = OsType.LINUX;
        else if (HardwareMonitor.IS_MAC) this.osType = OsType.MACOS;
        else this.osType = OsType.OTHER;

        String archProp = System.getProperty("os.arch", "").toLowerCase(Locale.ROOT);
        if (archProp.contains("aarch64") || archProp.contains("arm64")) {
            this.cpuArch = CpuArch.AARCH64;
        } else if (archProp.contains("amd64") || archProp.contains("x86_64") || archProp.contains("x64")) {
            this.cpuArch = CpuArch.X86_64;
        } else {
            this.cpuArch = CpuArch.OTHER;
        }

        if (this.osType == OsType.MACOS && this.cpuArch == CpuArch.AARCH64) {
            this.cpuVendor = CpuVendor.APPLE;
        } else if (CpuArchitecture.isIntel()) {
            this.cpuVendor = CpuVendor.INTEL;
        } else if (CpuArchitecture.isAmd()) {
            this.cpuVendor = CpuVendor.AMD;
        } else if (CpuArchitecture.isArm() || this.cpuArch == CpuArch.AARCH64) {
            this.cpuVendor = CpuVendor.ARM;
        } else {
            this.cpuVendor = CpuVendor.OTHER;
        }

        // Apple Silicon M1..M4 uses 128-byte L1/L2 cache lines; x86_64 and standard ARM Cortex use 64 bytes
        this.cacheLineBytes = (this.cpuVendor == CpuVendor.APPLE) ? 128 : 64;
        this.simdTier = CpuArchitecture.getIsaCapabilities().bestTier();
    }

    public static PlatformOptimizationProfile getInstance() {
        return INSTANCE;
    }

    public synchronized void bindGpuProfile(
            int vendorId,
            String name,
            boolean discrete,
            boolean unifiedMemory,
            int subgroupSize,
            long rebarBytes) {
        this.gpuVendor = GpuVendor.fromVendorIdOrName(vendorId, name);
        this.gpuName = (name != null) ? name : "Unknown GPU";
        this.gpuDiscrete = discrete;
        this.gpuUnifiedMemory = unifiedMemory || (this.gpuVendor == GpuVendor.APPLE);
        this.gpuSubgroupSize = Math.max(4, subgroupSize);
        this.gpuRebarBytes = Math.max(0L, rebarBytes);

        LOGGER.info("[PlatformOpt] Matrix Active: OS={} ({}) | Arch={} ({}B line, SIMD={}) | CPU={} | GPU={} '{}' (discrete={}, UMA={}, subgroup={}, ReBAR={}MB) | Presentation={} | Audio={}",
                osType, detectDisplayBackend(), cpuArch, cacheLineBytes, simdTier.displayName(),
                cpuVendor, gpuVendor.displayName, gpuName, gpuDiscrete, gpuUnifiedMemory,
                gpuSubgroupSize, gpuRebarBytes / (1024L * 1024L),
                describePresentationPath(), recommendedAudioBackendName());
    }

    /**
     * Applies process-wide OS-specific low-latency runtime tuning once (idempotent &amp; clean shutdown hook).
     * <ul>
     *   <li>Windows: 1 ms multimedia timer ({@code timeBeginPeriod(1)}) for crisp VSync/pacing sleep precision</li>
     *   <li>Linux: 50 &micro;s kernel timer slack ({@code prctl(PR_SET_TIMERSLACK, 50000)})</li>
     *   <li>macOS: {@code QOS_CLASS_USER_INTERACTIVE} thread QoS on caller</li>
     * </ul>
     */
    public void applyOsRuntimeOptimizations() {
        if (!osRuntimeApplied.compareAndSet(false, true)) {
            return;
        }
        if (osType == OsType.WINDOWS && MH_WIN_TIME_BEGIN_PERIOD != null) {
            try {
                int res = (int) MH_WIN_TIME_BEGIN_PERIOD.invokeExact(1);
                if (res == 0 /* TIMERR_NOERROR */) {
                    winTimerBoosted.set(true);
                    Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                        if (winTimerBoosted.compareAndSet(true, false) && MH_WIN_TIME_END_PERIOD != null) {
                            try {
                                int ignored = (int) MH_WIN_TIME_END_PERIOD.invokeExact(1);
                            } catch (Throwable ignored) {
                            }
                        }
                    }, "JingZero-WinTimerRestore"));
                    LOGGER.info("[PlatformOpt] Windows 1ms multimedia timer enabled (winmm!timeBeginPeriod(1)).");
                }
            } catch (Throwable ignored) {
            }
        } else if (osType == OsType.LINUX && MH_LINUX_PRCTL != null) {
            try {
                int rc = (int) MH_LINUX_PRCTL.invokeExact(29 /* PR_SET_TIMERSLACK */, 50_000L, 0L, 0L, 0L);
                if (rc == 0) {
                    LOGGER.info("[PlatformOpt] Linux PR_SET_TIMERSLACK=50us applied for jitter-free frame pacing.");
                }
            } catch (Throwable ignored) {
            }
        } else if (osType == OsType.MACOS) {
            applyMacOsThreadQoS(0x21 /* QOS_CLASS_USER_INTERACTIVE */, 0);
        }
    }

    /**
     * Registers the calling thread with Windows MMCSS ({@code "Games"} or {@code "Pro Audio"}) so
     * DWM / Windows scheduler grants deterministic low-latency scheduling to Render and Miniaudio threads.
     */
    public boolean registerWindowsMmcssThread(String taskName) {
        if (osType != OsType.WINDOWS || MH_WIN_AV_SET_MM_THREAD == null || taskName == null) {
            return false;
        }
        try (Arena arena = Arena.ofConfined()) {
            byte[] utf16 = (taskName + "\0").getBytes(StandardCharsets.UTF_16LE);
            MemorySegment wName = arena.allocate(utf16.length, 2L);
            MemorySegment.copy(utf16, 0, wName, ValueLayout.JAVA_BYTE, 0L, utf16.length);
            MemorySegment taskIdx = arena.allocate(ValueLayout.JAVA_INT);
            taskIdx.set(ValueLayout.JAVA_INT, 0L, 0);
            MemorySegment handle = (MemorySegment) MH_WIN_AV_SET_MM_THREAD.invokeExact(wName, taskIdx);
            return handle != null && !handle.equals(MemorySegment.NULL);
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * Applies native macOS Apple Silicon / Intel Grand Central Dispatch QoS class to the current thread.
     * <ul>
     *   <li>{@code 0x21} = {@code QOS_CLASS_USER_INTERACTIVE} (P-cores: Render / Audio)</li>
     *   <li>{@code 0x19} = {@code QOS_CLASS_USER_INITIATED} (Compute)</li>
     *   <li>{@code 0x11} = {@code QOS_CLASS_UTILITY} (E-cores: Background meshing/Zstd)</li>
     *   <li>{@code 0x09} = {@code QOS_CLASS_BACKGROUND} (I/O / Telemetry)</li>
     * </ul>
     */
    public boolean applyMacOsThreadQoS(int qosClass, int relativePriority) {
        if (osType != OsType.MACOS || MH_MACOS_SET_QOS == null) {
            return false;
        }
        try {
            return ((int) MH_MACOS_SET_QOS.invokeExact(qosClass, relativePriority)) == 0;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * Applies Linux low-latency 50&micro;s timer slack to the current real-time thread.
     */
    public boolean applyLinuxLowTimerSlack() {
        if (osType != OsType.LINUX || MH_LINUX_PRCTL == null) {
            return false;
        }
        try {
            return ((int) MH_LINUX_PRCTL.invokeExact(29 /* PR_SET_TIMERSLACK */, 50_000L, 0L, 0L, 0L)) == 0;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public DisplayBackend detectDisplayBackend() {
        if (osType == OsType.WINDOWS) return DisplayBackend.WIN32_DXGI;
        if (osType == OsType.MACOS) return DisplayBackend.MACOS_METAL_COCOA;
        if (osType == OsType.LINUX) {
            String plat = GlfwGamepadManager.getGlfwPlatformName();
            if (plat.contains("Wayland") || System.getenv("WAYLAND_DISPLAY") != null) {
                return DisplayBackend.LINUX_WAYLAND;
            }
            return DisplayBackend.LINUX_X11;
        }
        return DisplayBackend.HEADLESS;
    }

    public String describePresentationPath() {
        return switch (detectDisplayBackend()) {
            case WIN32_DXGI -> "Win32 DXGI Independent Flip (VK_EXT_full_screen_exclusive / MPO)";
            case LINUX_WAYLAND -> "Linux Wayland Zero-Tear (VK_KHR_wayland_surface + VK_KHR_present_wait)";
            case LINUX_X11 -> "Linux X11 Direct (VK_KHR_xcb_surface + VK_KHR_present_wait)";
            case MACOS_METAL_COCOA -> "macOS Metal CAMetalLayer (MoltenVK VK_EXT_metal_surface + Portability)";
            case HEADLESS -> "Headless";
        };
    }

    /**
     * Returns preferred Intel Open Image Denoise (OIDN 2.x) backend priority order matched to the host GPU vendor.
     */
    public int[] preferredOidnDeviceOrder() {
        return switch (gpuVendor) {
            case NVIDIA ->
                    new int[]{OIDNNative.OIDN_DEVICE_TYPE_CUDA(), OIDNNative.OIDN_DEVICE_TYPE_DEFAULT(), OIDNNative.OIDN_DEVICE_TYPE_CPU()};
            case INTEL ->
                    new int[]{OIDNNative.OIDN_DEVICE_TYPE_SYCL(), OIDNNative.OIDN_DEVICE_TYPE_DEFAULT(), OIDNNative.OIDN_DEVICE_TYPE_CPU()};
            case AMD ->
                    new int[]{OIDNNative.OIDN_DEVICE_TYPE_HIP(), OIDNNative.OIDN_DEVICE_TYPE_DEFAULT(), OIDNNative.OIDN_DEVICE_TYPE_CPU()};
            case APPLE ->
                    new int[]{OIDNNative.OIDN_DEVICE_TYPE_METAL(), OIDNNative.OIDN_DEVICE_TYPE_DEFAULT(), OIDNNative.OIDN_DEVICE_TYPE_CPU()};
            default -> new int[]{OIDNNative.OIDN_DEVICE_TYPE_DEFAULT(), OIDNNative.OIDN_DEVICE_TYPE_CPU()};
        };
    }

    /**
     * Computes a safe effective VRAM budget preventing Windows Integrated GPU (UMA / Intel Arrow Lake iGPU)
     * shared-memory allocations from pushing system RAM past 89% into OS paging/OOM.
     */
    public long computeEffectiveVramBudgetBytes(long dedicatedLocalBytes, long sharedRamBytes, boolean isUma, GpuVendor vendor) {
        if (!isUma && dedicatedLocalBytes > 0L) {
            // Discrete GPU: reserve ~15% headroom for swapchain, driver & OS compositor
            return Math.max(512L * 1024L * 1024L, (long) (dedicatedLocalBytes * 0.85));
        }
        long pool = Math.max(dedicatedLocalBytes, sharedRamBytes);
        if (pool <= 0L) return 2L * 1024L * 1024L * 1024L;
        if (vendor == GpuVendor.APPLE) {
            // Apple Silicon Unified Memory: 65% ceiling safe for Metal/MoltenVK
            return Math.max(1024L * 1024L * 1024L, (long) (pool * 0.65));
        }
        // Windows/Linux Integrated UMA (Intel Xe-LPG / AMD APU): strict cap <= min(50% shared pool, 6 GB)
        long cap = Math.min((long) (pool * 0.50), 6L * 1024L * 1024L * 1024L);
        return Math.max(512L * 1024L * 1024L, cap);
    }

    public String recommendedAudioBackendName() {
        return switch (osType) {
            case WINDOWS -> "WASAPI (Windows Low-Latency)";
            case LINUX -> "PipeWire / PulseAudio / ALSA";
            case MACOS -> "CoreAudio (Apple HAL)";
            case OTHER -> "Miniaudio Auto";
        };
    }

    public int recommendedAudioPeriodFrames() {
        return switch (osType) {
            case MACOS -> 128;
            case WINDOWS, LINUX -> 256;
            case OTHER -> 512;
        };
    }

    /**
     * Returns the optimal default upscaler index matching {@code JZVideoConfig.upscalingType}
     * ({@code 0=DLSS, 1=XeSS, 2=NIS, 3=FSR, 4=Native}).
     */
    public int recommendedDefaultUpscalerType() {
        return switch (gpuVendor) {
            case NVIDIA -> 0; // Streamline DLSS-SR/DLAA
            case INTEL -> 1;  // Intel XeSS-SR/XeAA
            case AMD -> 2;    // Cross-vendor NIS / FSR
            default -> 4;     // Native
        };
    }

    /**
     * Returns optimal low-latency provider matching {@code JZVideoConfig.lowLatencyProvider}
     * ({@code 0=Auto, 1=Reflex/VKLL2, 2=XeLL}).
     */
    public int recommendedLowLatencyProvider() {
        return switch (gpuVendor) {
            case NVIDIA -> 1;
            case INTEL -> 2;
            default -> 0;
        };
    }

    /**
     * Returns true when unified host-visible device-local memory allows zero-copy staging bypass.
     */
    public boolean canBypassStagingViaUma() {
        return gpuUnifiedMemory || (!gpuDiscrete && gpuRebarBytes >= 256L * 1024L * 1024L);
    }

    public OsType getOsType() {
        return osType;
    }

    public CpuArch getCpuArch() {
        return cpuArch;
    }

    public CpuVendor getCpuVendor() {
        return cpuVendor;
    }

    public GpuVendor getGpuVendor() {
        return gpuVendor;
    }

    public String getGpuName() {
        return gpuName;
    }

    public boolean isGpuDiscrete() {
        return gpuDiscrete;
    }

    public boolean isGpuUnifiedMemory() {
        return gpuUnifiedMemory;
    }

    public int getGpuSubgroupSize() {
        return gpuSubgroupSize;
    }

    public long getGpuRebarBytes() {
        return gpuRebarBytes;
    }

    public int getCacheLineBytes() {
        return cacheLineBytes;
    }

    public CpuIsaCapabilities.SimdTier getSimdTier() {
        return simdTier;
    }

    public int getRecommendedSimdBits() {
        return simdTier.floatLanes() * 32;
    }

    public enum OsType {WINDOWS, LINUX, MACOS, OTHER}

    public enum DisplayBackend {WIN32_DXGI, LINUX_WAYLAND, LINUX_X11, MACOS_METAL_COCOA, HEADLESS}

    public enum CpuArch {X86_64, AARCH64, OTHER}

    public enum CpuVendor {INTEL, AMD, APPLE, ARM, OTHER}

    public enum GpuVendor {
        NVIDIA(PCI_VENDOR_NVIDIA, "NVIDIA"),
        AMD(PCI_VENDOR_AMD, "AMD"),
        INTEL(PCI_VENDOR_INTEL, "Intel"),
        APPLE(PCI_VENDOR_APPLE, "Apple"),
        QUALCOMM(PCI_VENDOR_QUALCOMM, "Qualcomm"),
        ARM_MALI(PCI_VENDOR_ARM, "ARM Mali"),
        UNKNOWN(0, "Unknown");

        public final int pciVendorId;
        public final String displayName;

        GpuVendor(int pciVendorId, String displayName) {
            this.pciVendorId = pciVendorId;
            this.displayName = displayName;
        }

        public static GpuVendor fromVendorIdOrName(int vendorId, String adapterName) {
            for (GpuVendor v : values()) {
                if (v.pciVendorId != 0 && v.pciVendorId == vendorId) {
                    return v;
                }
            }
            if (adapterName != null) {
                String n = adapterName.toLowerCase(Locale.ROOT);
                if (n.contains("nvidia") || n.contains("geforce") || n.contains("rtx") || n.contains("quadro"))
                    return NVIDIA;
                if (n.contains("amd") || n.contains("radeon") || n.contains("rx ")) return AMD;
                if (n.contains("intel") || n.contains("arc") || n.contains("uhd") || n.contains("iris")) return INTEL;
                if (n.contains("apple")) return APPLE;
                if (n.contains("adreno") || n.contains("qualcomm")) return QUALCOMM;
                if (n.contains("mali")) return ARM_MALI;
            }
            return UNKNOWN;
        }
    }
}
