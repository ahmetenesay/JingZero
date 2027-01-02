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
import net.chiretallyn.dlss.types.sl_BaseStructure;
import net.chiretallyn.dlss.types.sl_Constants;
import net.chiretallyn.dlss.types.sl_Extent;
import net.chiretallyn.dlss.types.sl_Resource;
import net.chiretallyn.dlss.types.sl_ResourceTag;
import net.chiretallyn.dlss.types.sl_StructType;
import net.chiretallyn.dlss.types.sl_ViewportHandle;
import net.chiretallyn.dlss.types.sl_float2;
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

    // Exact NVIDIA Streamline 2.14.16 Host SDK Version bit-packing (verified against sl.interposer.dll):
    //   [63:48] = major (2), [47:32] = minor (14), [31:16] = build (16), [15:0] = magic (0xFEDC)
    public static final long SL_SDK_VERSION = (2L << 48) | (14L << 32) | (16L << 16) | 0xFEDCL;
    private static final int SL_RESULT_OK = 0;

    // Streamline sl_BufferType constants (sl_core_types.h)
    private static final int SL_BUFFER_DEPTH = 0;
    private static final int SL_BUFFER_MOTION_VECTORS = 1;
    private static final int SL_BUFFER_SCALING_INPUT_COLOR = 3;
    private static final int SL_BUFFER_SCALING_OUTPUT_COLOR = 4;
    private static final int SL_BUFFER_NORMALS = 5;                  // Required fallback tag in Streamline 2.14.16 sl.dlss_d
    private static final int SL_BUFFER_ALBEDO = 7;                   // Linear diffuse albedo
    private static final int SL_BUFFER_SPECULAR_ALBEDO = 8;          // Linear EnvBRDFApprox2 specular albedo
    private static final int SL_BUFFER_NORMAL_ROUGHNESS = 14;        // Packed world normal.xyz + linear roughness.w
    private static final int SL_BUFFER_BIAS_CURRENT_COLOR_HINT = 29;
    private static final int SL_BUFFER_SPECULAR_HIT_DISTANCE = 42;   // Specular ray hit distance (R32_SFLOAT)

    // Exact official NVIDIA Streamline StructType GUID tails
    private static final byte[] UUID_PREFERENCES = {(byte) 0x8d, (byte) 0xa1, (byte) 0x67, (byte) 0x16, (byte) 0xd8, (byte) 0x79, (byte) 0xfb, (byte) 0x14};
    private static final byte[] UUID_ADAPTER_INFO = {(byte) 0x9f, (byte) 0x42, (byte) 0xcb, (byte) 0x61, (byte) 0x42, (byte) 0xc9, (byte) 0xc3, (byte) 0xd4};
    private static final byte[] UUID_VULKAN_INFO = {(byte) 0xbd, (byte) 0xb5, (byte) 0x47, (byte) 0xa5, (byte) 0xba, (byte) 0x2f, (byte) 0x45, (byte) 0xd6};
    private static final byte[] UUID_VIEWPORT = {(byte) 0x99, (byte) 0x94, (byte) 0xfb, (byte) 0xe5, (byte) 0x25, (byte) 0x69, (byte) 0xaa, (byte) 0xa4};
    private static final byte[] UUID_CONSTANTS = {(byte) 0xa9, (byte) 0x0c, (byte) 0xe0, (byte) 0xc4, (byte) 0x9e, (byte) 0xb2, (byte) 0x3a, (byte) 0xfe};
    private static final byte[] UUID_RESOURCE = {(byte) 0x83, (byte) 0x91, (byte) 0x13, (byte) 0xf8, (byte) 0x72, (byte) 0x1c, (byte) 0x72, (byte) 0x61};
    private static final byte[] UUID_RESOURCE_TAG = {(byte) 0x87, (byte) 0xff, (byte) 0x1a, (byte) 0xf3, (byte) 0x84, (byte) 0x5b, (byte) 0xe6, (byte) 0x53};
    private static final byte[] UUID_DLSS_OPTS = {(byte) 0xa9, (byte) 0x2d, (byte) 0x63, (byte) 0x8d, (byte) 0x42, (byte) 0x10, (byte) 0x57, (byte) 0xb8};
    private static final byte[] UUID_DLSSD_OPTS = {(byte) 0x96, (byte) 0x33, (byte) 0xa4, (byte) 0x4d, (byte) 0x1f, (byte) 0x7f, (byte) 0x9c, (byte) 0xb8};
    private static final byte[] UUID_DLSSG_OPTS = {(byte) 0xa1, (byte) 0xe6, (byte) 0x3a, (byte) 0x9e, (byte) 0x86, (byte) 0x52, (byte) 0x56, (byte) 0xc5};
    private static final byte[] UUID_NIS_OPTS = {(byte) 0x9c, (byte) 0x8a, (byte) 0xf4, (byte) 0x95, (byte) 0xd0, (byte) 0x1b, (byte) 0x36, (byte) 0xf3};
    private static final byte[] UUID_REFLEX_OPTS = {(byte) 0xa6, (byte) 0x51, (byte) 0xc4, (byte) 0x96, (byte) 0x5e, (byte) 0x21, (byte) 0x54, (byte) 0x34};
    private static final byte[] UUID_DEEPDVC_OPTS = {(byte) 0x91, (byte) 0x67, (byte) 0x27, (byte) 0xda, (byte) 0x30, (byte) 0xa3, (byte) 0x04, (byte) 0x6b};

    private static void initBaseStructure(MemorySegment base, int d1, int d2, int d3, byte[] d4, long structVersion) {
        sl_BaseStructure.next(base, MemorySegment.NULL);
        MemorySegment st = sl_BaseStructure.structType(base);
        sl_StructType.data1(st, d1);
        sl_StructType.data2(st, (short) d2);
        sl_StructType.data3(st, (short) d3);
        for (int i = 0; i < 8; i++) {
            st.set(ValueLayout.JAVA_BYTE, 8L + i, d4[i]);
        }
        sl_BaseStructure.structVersion(base, structVersion);
    }

    public static long getStreamlineSdkVersion() {
        return SL_SDK_VERSION;
    }

    private boolean initAttempted = false;
    private boolean earlyInitAttempted = false;
    private boolean slInitialized = false;
    private boolean vulkanBound = false;
    private boolean interposerHookActive = false;
    private MethodHandle mhInterposerCreateInstance = null;
    private MethodHandle mhInterposerCreateDevice = null;
    private MethodHandle mhInterposerQueuePresent = null;
    private MethodHandle mhInterposerGetDeviceProcAddr = null;
    private MethodHandle mhInterposerCreateSwapchain = null;
    private MethodHandle mhInterposerDestroySwapchain = null;
    private boolean dlssRrFallbackToSr = false;
    private boolean dlssRrFallbackLogged = false;
    private boolean dlssRrSuccessLogged = false;
    private boolean dlssRrActiveLastFrame = false;
    private MethodHandle mhDlssdSetOptions = null;
    private Arena slCallbackArena = null;
    private boolean slVerboseLogs = false;

    // Live hardware/plugin capability flags queried via slIsFeatureSupported & slIsFeatureLoaded
    private boolean dlssSupported = false;
    private boolean dlssLoaded = false;
    private boolean dlssRrSupported = false;
    private boolean dlssRrLoaded = false;
    private boolean dlssGSupported = false;
    private boolean dlssGLoaded = false;
    private boolean nisSupported = false;
    private boolean nisLoaded = false;
    private boolean reflexSupported = false;
    private boolean reflexLoaded = false;
    private boolean pclSupported = false;
    private boolean pclLoaded = false;
    private boolean deepDvcSupported = false;
    private boolean deepDvcLoaded = false;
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
    private long activeFrameTokenAddr = 0L;
    private int activeFrameTokenId = -1;
    private int consecutiveEvalFailures = 0;
    private boolean evalErrorLogged = false;
    private boolean evalSuccessLogged = false;
    private volatile boolean evaluateFailed = false;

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
            case 5 -> 3;     // eMaxQuality (eUltraQuality returns 0xbad00010 on RTX 3060 / Streamline 2.14.16)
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
        if (!rayReconstruction) {
            this.dlssRrActiveLastFrame = false;
        } else {
            this.dlssRrFallbackToSr = false;
            this.dlssRrFallbackLogged = false;
        }
        this.cfgFrameGenMode = Math.max(0, Math.min(1, frameGenMode));
        this.cfgDeepDvcEnabled = deepDvcEnabled;
        this.cfgDeepDvcIntensity = Math.max(0.0f, Math.min(1.0f, deepDvcIntensity));
        this.cfgDeepDvcSatBoost = Math.max(0.0f, Math.min(1.0f, deepDvcSatBoost));
        this.cfgNisSharpness = Math.max(0.0f, Math.min(1.0f, nisSharpness));
        if (slInitialized && vulkanBound) {
            applyDynamicFeatureOptions();
        }
    }

    private static void populateVkTex2dResource(
            MemorySegment res,
            MemorySegment img, MemorySegment view, long memHandle,
            int w, int h, int vkFormat, int vkLayout, int vkUsage, int mipLevels) {
        res.fill((byte) 0);
        initBaseStructure(sl_Resource.base(res), 0x3a9d70cf, 0x2418, 0x4b72, UUID_RESOURCE, 1L);
        sl_Resource.type(res, DLSS.sl_ResourceType_eTex2d());
        sl_Resource.native_(res, img);
        sl_Resource.memory(res, memHandle != 0L ? MemorySegment.ofAddress(memHandle) : MemorySegment.NULL);
        sl_Resource.view(res, view);
        sl_Resource.state(res, vkLayout);
        sl_Resource.width(res, w);
        sl_Resource.height(res, h);
        sl_Resource.nativeFormat(res, vkFormat);
        sl_Resource.mipLevels(res, Math.max(1, mipLevels));
        sl_Resource.arrayLayers(res, 1);
        sl_Resource.usage(res, vkUsage);
    }

    private static void writeIdentity4x4(MemorySegment mat) {
        for (int r = 0; r < 4; r++) {
            MemorySegment row = net.chiretallyn.dlss.types.sl_float4x4.row(mat, r);
            net.chiretallyn.dlss.types.sl_float4.x(row, r == 0 ? 1.0f : 0.0f);
            net.chiretallyn.dlss.types.sl_float4.y(row, r == 1 ? 1.0f : 0.0f);
            net.chiretallyn.dlss.types.sl_float4.z(row, r == 2 ? 1.0f : 0.0f);
            net.chiretallyn.dlss.types.sl_float4.w(row, r == 3 ? 1.0f : 0.0f);
        }
    }

    /**
     * Writes a GLSL/JOML column-major 4x4 matrix into Streamline's row-vector {@code sl_float4x4}
     * (row-vector convention {@code v * M} is the direct memory layout of column-major {@code M * v}).
     */
    private static void writeColMajorToSlMat4(MemorySegment mat, float[] colMajor) {
        if (colMajor == null || colMajor.length < 16) {
            writeIdentity4x4(mat);
            return;
        }
        for (int i = 0; i < 16; i++) {
            if (!Float.isFinite(colMajor[i])) {
                writeIdentity4x4(mat);
                return;
            }
        }
        for (int r = 0; r < 4; r++) {
            MemorySegment row = net.chiretallyn.dlss.types.sl_float4x4.row(mat, r);
            int base = r * 4;
            net.chiretallyn.dlss.types.sl_float4.x(row, colMajor[base]);
            net.chiretallyn.dlss.types.sl_float4.y(row, colMajor[base + 1]);
            net.chiretallyn.dlss.types.sl_float4.z(row, colMajor[base + 2]);
            net.chiretallyn.dlss.types.sl_float4.w(row, colMajor[base + 3]);
        }
    }

    private static void writeVec3(MemorySegment v, float x, float y, float z) {
        net.chiretallyn.dlss.types.sl_float3.x(v, x);
        net.chiretallyn.dlss.types.sl_float3.y(v, y);
        net.chiretallyn.dlss.types.sl_float3.z(v, z);
    }
    private String lastSlErrMsg = "";
    private int lastSlErrSuppressed = 0;

    public boolean isInterposerHookActive() {
        return interposerHookActive;
    }

    public int invokeInterposedCreateInstance(MemorySegment createInfo, MemorySegment allocator, MemorySegment pInstance) {
        // Under eUseManualHooking (verified via SlProbe6), pass raw driver VkInstance straight through
        // so Vulkan.java / VulkanWindowBridge / VulkanFastCmd never mix proxy & driver handles (0xC0000005),
        // and slSetVulkanInfo(0) registers our real VkInstance/VkDevice cleanly without error 1475.
        return net.chiretallyn.vulkan.Vulkan.vkCreateInstance(createInfo, allocator, pInstance);
    }

    public int invokeInterposedCreateDevice(MemorySegment physicalDevice, MemorySegment createInfo,
                                            MemorySegment allocator, MemorySegment pDevice) {
        return net.chiretallyn.vulkan.Vulkan.vkCreateDevice(physicalDevice, createInfo, allocator, pDevice);
    }

    private static void populateCameraConstants(
            MemorySegment consts,
            float[] projCol, float[] projInvCol,
            float[] clipToPrevClipCol, float[] prevClipToClipCol,
            float[] viewInvCol,
            float jitterX, float jitterY, boolean reset, float fovYRad, int outW, int outH) {
        consts.fill((byte) 0);
        initBaseStructure(sl_Constants.base(consts), 0xdcd35ad7, 0x4e4a, 0x4bad, UUID_CONSTANTS, 2L);
        writeColMajorToSlMat4(sl_Constants.cameraViewToClip(consts), projCol);
        writeColMajorToSlMat4(sl_Constants.clipToCameraView(consts), projInvCol);
        writeIdentity4x4(sl_Constants.clipToLensClip(consts));
        writeColMajorToSlMat4(sl_Constants.clipToPrevClip(consts), clipToPrevClipCol);
        writeColMajorToSlMat4(sl_Constants.prevClipToClip(consts), prevClipToClipCol);
        MemorySegment jit = sl_Constants.jitterOffset(consts);
        sl_float2.x(jit, jitterX);
        sl_float2.y(jit, jitterY);
        MemorySegment mvScale = sl_Constants.mvecScale(consts);
        // imgMotionVector stores (currUV - prevUV) to match 05_spatio_temporal_denoiser.comp;
        // NVIDIA Streamline DLSS requires (prevUV - currUV), i.e. prevUV = currUV + mvec * mvecScale -> (-1, -1).
        sl_float2.x(mvScale, -1.0f);
        sl_float2.y(mvScale, -1.0f);
        if (viewInvCol != null && viewInvCol.length >= 16) {
            writeVec3(sl_Constants.cameraRight(consts), viewInvCol[0], viewInvCol[1], viewInvCol[2]);
            writeVec3(sl_Constants.cameraUp(consts), viewInvCol[4], viewInvCol[5], viewInvCol[6]);
            writeVec3(sl_Constants.cameraFwd(consts), -viewInvCol[8], -viewInvCol[9], -viewInvCol[10]);
            writeVec3(sl_Constants.cameraPos(consts), viewInvCol[12], viewInvCol[13], viewInvCol[14]);
        } else {
            writeVec3(sl_Constants.cameraRight(consts), 1.0f, 0.0f, 0.0f);
            writeVec3(sl_Constants.cameraUp(consts), 0.0f, 1.0f, 0.0f);
            writeVec3(sl_Constants.cameraFwd(consts), 0.0f, 0.0f, -1.0f);
            writeVec3(sl_Constants.cameraPos(consts), 0.0f, 0.0f, 0.0f);
        }
        sl_Constants.cameraNear(consts, 0.05f);
        float effFar = Math.max(16384.0f, net.chiretallyn.jing_zero.shader.ShaderSystem.getInstance().getEffectiveRayFarPlane());
        sl_Constants.cameraFar(consts, effFar);
        sl_Constants.cameraFOV(consts, fovYRad > 0.05f ? fovYRad : (float) Math.toRadians(70.0));
        sl_Constants.cameraAspectRatio(consts, (float) Math.max(1, outW) / (float) Math.max(1, outH));
        sl_Constants.motionVectorsInvalidValue(consts, 3.4e30f);
        sl_Constants.minRelativeLinearDepthObjectSeparation(consts, 40.0f);
        sl_Constants.depthInverted(consts, DLSS.sl_Boolean_eFalse());
        sl_Constants.cameraMotionIncluded(consts, DLSS.sl_Boolean_eTrue());
        sl_Constants.motionVectors3D(consts, DLSS.sl_Boolean_eFalse());
        sl_Constants.reset(consts, reset ? DLSS.sl_Boolean_eTrue() : DLSS.sl_Boolean_eFalse());
        sl_Constants.orthographicProjection(consts, DLSS.sl_Boolean_eFalse());
        sl_Constants.motionVectorsDilated(consts, DLSS.sl_Boolean_eFalse());
        sl_Constants.motionVectorsJittered(consts, DLSS.sl_Boolean_eFalse());
    }

    private static String describeSlResult(int slResult) {
        return switch (slResult) {
            case 0 -> "eOk";
            case 1 -> "eErrorIO";
            case 2 -> "eErrorDriverOutOfDate";
            case 3 -> "eErrorOSOutOfDate";
            case 4 -> "eErrorOSDisabledHWS";
            case 5 -> "eErrorDeviceNotCreated";
            case 6 -> "eErrorNoSupportedAdapterFound";
            case 7 -> "eErrorAdapterNotSupported";
            case 8 -> "eErrorNoPlugins";
            case 9 -> "eErrorVulkanAPI";
            case 15 -> "eErrorNGXFailed";
            case 19 -> "eErrorInvalidIntegration";
            case 20 -> "eErrorMissingInputParameter";
            case 21 -> "eErrorNotInitialized";
            case 23 -> "eErrorInitNotCalled";
            case 24 -> "eErrorExceptionHandler";
            case 25 -> "eErrorInvalidParameter";
            case 26 -> "eErrorMissingConstants";
            case 27 -> "eErrorDuplicatedConstants";
            case 28 -> "eErrorMissingOrInvalidAPI";
            case 29 -> "eErrorCommonConstantsMissing";
            case 30 -> "eErrorUnsupportedInterface";
            case 31 -> "eErrorFeatureMissing";
            case 32 -> "eErrorFeatureNotSupported";
            case 33 -> "eErrorFeatureMissingHooks";
            case 34 -> "eErrorFeatureFailedToLoad";
            case 35 -> "eErrorFeatureWrongPriority";
            case 36 -> "eErrorFeatureMissingDependency";
            case 37 -> "eErrorFeatureManagerInvalidState";
            case 38 -> "eErrorInvalidState";
            case 39 -> "eWarnOutOfVRAM";
            default -> "code_" + slResult;
        };
    }

    /**
     * Initializes NVIDIA Streamline ({@code sl.interposer.dll}) BEFORE {@code vkCreateInstance} and
     * {@code vkCreateDevice} per the official Streamline 2.x Vulkan Manual Hooking specification,
     * resolving {@code sl.interposer.dll}'s exported Vulkan entry points so {@code slSetVulkanInfo}
     * receives an interposer-tracked {@code VkInstance}/{@code VkDevice} (preventing
     * {@code SetDebugUtilsObjectNameEXT} / error 24 crashes).
     */
    public synchronized boolean initEarlyBeforeVulkan() {
        if (earlyInitAttempted) {
            return interposerHookActive;
        }
        earlyInitAttempted = true;
        if (Boolean.getBoolean("jz.disableStreamline")) {
            LOGGER.info("[VulkanDlssUpscaler] Streamline disabled via -Djz.disableStreamline=true.");
            return false;
        }
        try {
            if (!DlssLoader.isAvailable()) {
                return false;
            }
            if (!slInitialized) {
                try (Arena arena = Arena.ofConfined()) {
                    if (!performSlInit(arena)) {
                        return false;
                    }
                }
            }
            var lookup = DlssLoader.getLookup();
            if (lookup == null) {
                return false;
            }
            var optCreateInst = lookup.find("vkCreateInstance");
            var optCreateDev = lookup.find("vkCreateDevice");
            var optQueuePresent = lookup.find("vkQueuePresentKHR");
            var optGetDevProc = lookup.find("vkGetDeviceProcAddr");
            var optCreateSwap = lookup.find("vkCreateSwapchainKHR");
            var optDestroySwap = lookup.find("vkDestroySwapchainKHR");
            Linker linker = Linker.nativeLinker();
            if (optCreateInst.isPresent()) {
                mhInterposerCreateInstance = linker.downcallHandle(
                        optCreateInst.get(),
                        FunctionDescriptor.of(ValueLayout.JAVA_INT,
                                ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS));
            }
            if (optCreateDev.isPresent()) {
                mhInterposerCreateDevice = linker.downcallHandle(
                        optCreateDev.get(),
                        FunctionDescriptor.of(ValueLayout.JAVA_INT,
                                ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS));
            }
            if (optQueuePresent.isPresent()) {
                mhInterposerQueuePresent = linker.downcallHandle(
                        optQueuePresent.get(),
                        FunctionDescriptor.of(ValueLayout.JAVA_INT,
                                ValueLayout.ADDRESS, ValueLayout.ADDRESS));
            }
            if (optGetDevProc.isPresent()) {
                mhInterposerGetDeviceProcAddr = linker.downcallHandle(
                        optGetDevProc.get(),
                        FunctionDescriptor.of(ValueLayout.ADDRESS,
                                ValueLayout.ADDRESS, ValueLayout.ADDRESS));
            }
            if (optCreateSwap.isPresent()) {
                mhInterposerCreateSwapchain = linker.downcallHandle(
                        optCreateSwap.get(),
                        FunctionDescriptor.of(ValueLayout.JAVA_INT,
                                ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS));
            }
            if (optDestroySwap.isPresent()) {
                mhInterposerDestroySwapchain = linker.downcallHandle(
                        optDestroySwap.get(),
                        FunctionDescriptor.ofVoid(
                                ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS));
            }
            interposerHookActive = (mhInterposerCreateInstance != null && mhInterposerCreateDevice != null);
            LOGGER.info("[VulkanDlssUpscaler] Early sl.interposer Vulkan proxy armed (interposerActive={}, vkCreateInstance={}, vkCreateDevice={}, vkGetDeviceProcAddr={}, vkCreateSwapchainKHR={}, vkQueuePresentKHR={}).",
                    interposerHookActive, mhInterposerCreateInstance != null, mhInterposerCreateDevice != null,
                    mhInterposerGetDeviceProcAddr != null, mhInterposerCreateSwapchain != null, mhInterposerQueuePresent != null);
            return interposerHookActive;
        } catch (Throwable t) {
            LOGGER.warn("[VulkanDlssUpscaler] Early sl.interposer init skipped ({}); using direct OS Vulkan loader.", t.getMessage());
            interposerHookActive = false;
            return false;
        }
    }

    public MemorySegment invokeInterposedGetDeviceProcAddr(MemorySegment device, MemorySegment pName) {
        // Under eUseManualHooking (verified via SlProbe7), sl.interposer.dll returns identical raw driver
        // pointers; calling it BEFORE slSetVulkanInfo (especially with RTSSHooks64.dll loaded!) triggers an
        // instant 0xC0000005 reading 0xffffffffffffffff inside sl.interposer (hs_err_pid43716.log).
        return net.chiretallyn.vulkan.Vulkan.vkGetDeviceProcAddr(device, pName);
    }

    public int invokeInterposedCreateSwapchainKHR(MemorySegment device, MemorySegment createInfo,
                                                  MemorySegment allocator, MemorySegment pSwapchain) {
        if (mhInterposerCreateSwapchain != null && interposerHookActive && slInitialized && vulkanBound) {
            try {
                return (int) mhInterposerCreateSwapchain.invokeExact(device, createInfo, allocator, pSwapchain);
            } catch (Throwable t) {
                LOGGER.warn("[VulkanDlssUpscaler] Interposed vkCreateSwapchainKHR failed ({}); falling back to OS Vulkan loader.", t.getMessage());
                mhInterposerCreateSwapchain = null;
            }
        }
        return net.chiretallyn.vulkan.Vulkan.vkCreateSwapchainKHR(device, createInfo, allocator, pSwapchain);
    }

    public void invokeInterposedDestroySwapchainKHR(MemorySegment device, MemorySegment swapchain, MemorySegment allocator) {
        if (mhInterposerDestroySwapchain != null && interposerHookActive && slInitialized && vulkanBound) {
            try {
                mhInterposerDestroySwapchain.invokeExact(device, swapchain, allocator);
                return;
            } catch (Throwable t) {
                LOGGER.warn("[VulkanDlssUpscaler] Interposed vkDestroySwapchainKHR failed ({}); falling back to OS Vulkan loader.", t.getMessage());
                mhInterposerDestroySwapchain = null;
            }
        }
        net.chiretallyn.vulkan.Vulkan.vkDestroySwapchainKHR(device, swapchain, allocator);
    }

    /**
     * Routes {@code vkQueuePresentKHR} through {@code sl.interposer.dll} so Streamline's {@code presentCommon()} fires every frame.
     */
    public int invokeInterposedQueuePresent(MemorySegment queue, MemorySegment presentInfo) {
        if (mhInterposerQueuePresent != null && interposerHookActive && slInitialized && vulkanBound) {
            try {
                return (int) mhInterposerQueuePresent.invokeExact(queue, presentInfo);
            } catch (Throwable t) {
                LOGGER.warn("[VulkanDlssUpscaler] Interposed vkQueuePresentKHR failed ({}); falling back to OS Vulkan loader.", t.getMessage());
                mhInterposerQueuePresent = null;
            }
        }
        MemorySegment pfnPresent = VulkanContext.getInstance().getDeviceProc("vkQueuePresentKHR");
        if (pfnPresent != null && !pfnPresent.equals(MemorySegment.NULL) && pfnPresent.address() != 0L) {
            return net.chiretallyn.vulkan.PFN_vkQueuePresentKHR.invoke(pfnPresent, queue, presentInfo);
        }
        return net.chiretallyn.vulkan.Vulkan.vkQueuePresentKHR(queue, presentInfo);
    }

    private boolean isFeatureLoaded(int featureId, Arena arena) {
        try {
            MemorySegment pLoaded = arena.allocate(ValueLayout.JAVA_INT);
            pLoaded.set(ValueLayout.JAVA_INT, 0L, 0);
            int res = DLSS.slIsFeatureLoaded(featureId, pLoaded);
            return res == SL_RESULT_OK && pLoaded.get(ValueLayout.JAVA_BYTE, 0L) != 0;
        } catch (Throwable t) {
            return false;
        }
    }

    private void onSlLogMessage(int type, MemorySegment msgPtr) {
        try {
            if (msgPtr == null || msgPtr.equals(MemorySegment.NULL)) return;
            String msg = msgPtr.reinterpret(4096L).getString(0L).trim();
            if (msg.isEmpty()) return;
            if (type >= 1) {
                String key = msg.length() > 160 ? msg.substring(msg.length() - 120) : msg;
                if (key.equals(lastSlErrMsg)) {
                    lastSlErrSuppressed++;
                    if (lastSlErrSuppressed == 5 || (lastSlErrSuppressed % 500 == 0)) {
                        LOGGER.warn("[SL] (repeated x{} more times) {}", lastSlErrSuppressed, msg);
                    }
                    return;
                }
                lastSlErrMsg = key;
                lastSlErrSuppressed = 0;
            }
            if (type >= 2) {
                LOGGER.error("[SL] {}", msg);
            } else if (type == 1) {
                LOGGER.warn("[SL] {}", msg);
            } else if (slVerboseLogs) {
                LOGGER.info("[SL] {}", msg);
            }
        } catch (Throwable ignored) {
        }
    }

    private boolean performSlInit(Arena arena) {
        var loadedPath = DlssLoader.getLoadedPath();
        String pluginDirStr = (loadedPath != null && loadedPath.getParent() != null)
                ? loadedPath.getParent().toAbsolutePath().toString()
                : null;

        // Note: Use eVerbose so sl.log captures exact internal validation diagnostics if any feature rejects constants.
        this.slVerboseLogs = Boolean.getBoolean("jz.slVerbose") || "1".equals(System.getenv("JZ_SL_VERBOSE"));
        if (this.slCallbackArena == null) {
            this.slCallbackArena = Arena.ofShared();
        }
        MemorySegment logCbStub = net.chiretallyn.dlss.callbacks.sl_PFun_LogMessageCallback.allocate(
                this::onSlLogMessage, this.slCallbackArena);

        String logDirStr = null;
        try {
            java.nio.file.Path slLogDir = java.nio.file.Path.of("logs", "streamline").toAbsolutePath();
            java.nio.file.Files.createDirectories(slLogDir);
            logDirStr = slLogDir.toString();
        } catch (Throwable ignored) {
        }

        MemorySegment pref = sl_Preferences.allocate(arena);
        pref.fill((byte) 0);
        initBaseStructure(sl_Preferences.base(pref), 0x1ca10965, 0xbf8e, 0x432b, UUID_PREFERENCES, 1L);
        sl_Preferences.showConsole(pref, false);
        // Default to eDefault (warn/error only) so NGXCubinVulkan::BeginPerfSection [info] does NOT flush 50+ lines/sec to sl.log!
        sl_Preferences.logLevel(pref, this.slVerboseLogs ? DLSS.sl_LogLevel_eVerbose() : DLSS.sl_LogLevel_eDefault());
        sl_Preferences.logMessageCallback(pref, logCbStub);
        if (logDirStr != null) {
            byte[] wLogBytes = (logDirStr + "\0").getBytes(java.nio.charset.StandardCharsets.UTF_16LE);
            MemorySegment wLogDir = arena.allocate(wLogBytes.length, 2L);
            MemorySegment.copy(MemorySegment.ofArray(wLogBytes), 0L, wLogDir, 0L, wLogBytes.length);
            sl_Preferences.pathToLogsAndData(pref, wLogDir);
        }
        if (pluginDirStr != null) {
            byte[] utf16Bytes = (pluginDirStr + "\0").getBytes(java.nio.charset.StandardCharsets.UTF_16LE);
            MemorySegment wDir = arena.allocate(utf16Bytes.length, 2L);
            MemorySegment.copy(MemorySegment.ofArray(utf16Bytes), 0L, wDir, 0L, utf16Bytes.length);
            MemorySegment wDirPtrs = arena.allocateFrom(ValueLayout.JAVA_LONG, wDir.address());
            sl_Preferences.pathsToPlugins(pref, wDirPtrs);
            sl_Preferences.numPathsToPlugins(pref, 1);
        }
        // Verified via SlProbe6: eUseManualHooking keeps VkInstance/VkDevice as real unwrapped driver handles
        // (zero 0xC0000005 crash in Vulkan.vkCreateWin32SurfaceKHR), slSetVulkanInfo=0, DLSS-SR=0, DeepDVC=0.
        boolean showWatermark = true;
        try {
            showWatermark = net.chiretallyn.jing_zero.ui.video.JZVideoConfig.getInstance().streamlineWatermark;
        } catch (Throwable ignored) {
        }
        long slFlags = (long) DLSS.sl_PreferenceFlags_eUseManualHooking()
                | (long) DLSS.sl_PreferenceFlags_eUseFrameBasedResourceTagging();
        if (!showWatermark) {
            slFlags |= DLSS.sl_PreferenceFlags_eDisableDebugText();
        }
        sl_Preferences.flags(pref, slFlags);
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
        // NGXValidateIdentifier requires a strictly lowercase hexadecimal UUID (no uppercase letters!)
        sl_Preferences.projectId(pref, arena.allocateFrom("8a7f1c2e-4b3d-4e5a-9f10-3c2b1a0d4e5f"));
        sl_Preferences.renderAPI(pref, DLSS.sl_RenderAPI_eVulkan());

        int initRes = DLSS.slInit(pref, SL_SDK_VERSION);
        if (initRes != SL_RESULT_OK) {
            LOGGER.warn("[VulkanDlssUpscaler] slInit returned {} ({}); falling back cleanly.", initRes, describeSlResult(initRes));
            return false;
        }
        slInitialized = true;

        MemorySegment adapterInfo = sl_AdapterInfo.allocate(arena);
        adapterInfo.fill((byte) 0);
        initBaseStructure(sl_AdapterInfo.base(adapterInfo), 0x0677315f, 0xa746, 0x4492, UUID_ADAPTER_INFO, 1L);
        dlssSupported = (DLSS.slIsFeatureSupported(DLSS.SL_FEATURE_DLSS(), adapterInfo) == SL_RESULT_OK);
        dlssLoaded = dlssSupported && isFeatureLoaded(DLSS.SL_FEATURE_DLSS(), arena);
        dlssRrSupported = (DLSS.slIsFeatureSupported(DLSS.SL_FEATURE_DLSS_RR(), adapterInfo) == SL_RESULT_OK);
        dlssRrLoaded = dlssRrSupported && isFeatureLoaded(DLSS.SL_FEATURE_DLSS_RR(), arena);
        dlssGSupported = (DLSS.slIsFeatureSupported(DLSS.SL_FEATURE_DLSS_G(), adapterInfo) == SL_RESULT_OK);
        dlssGLoaded = dlssGSupported && isFeatureLoaded(DLSS.SL_FEATURE_DLSS_G(), arena);
        nisSupported = (DLSS.slIsFeatureSupported(DLSS.SL_FEATURE_NIS(), adapterInfo) == SL_RESULT_OK);
        nisLoaded = nisSupported && isFeatureLoaded(DLSS.SL_FEATURE_NIS(), arena);
        reflexSupported = (DLSS.slIsFeatureSupported(DLSS.SL_FEATURE_REFLEX(), adapterInfo) == SL_RESULT_OK);
        reflexLoaded = reflexSupported && isFeatureLoaded(DLSS.SL_FEATURE_REFLEX(), arena);
        pclSupported = (DLSS.slIsFeatureSupported(DLSS.SL_FEATURE_PCL(), adapterInfo) == SL_RESULT_OK);
        pclLoaded = pclSupported && isFeatureLoaded(DLSS.SL_FEATURE_PCL(), arena);
        deepDvcSupported = (DLSS.slIsFeatureSupported(DLSS.SL_FEATURE_DEEPDVC(), adapterInfo) == SL_RESULT_OK);
        deepDvcLoaded = deepDvcSupported && isFeatureLoaded(DLSS.SL_FEATURE_DEEPDVC(), arena);
        dlssNrSupported = (DLSS.slIsFeatureSupported(DLSS.SL_FEATURE_DLSS_NR(), adapterInfo) == SL_RESULT_OK);
        latewarpSupported = (DLSS.slIsFeatureSupported(DLSS.SL_FEATURE_LATEWARP(), adapterInfo) == SL_RESULT_OK);

        LOGGER.info("[VulkanDlssUpscaler] Streamline features probed | DLSS={}(L={}) | DLSS-RR={}(L={}) | DLSS-G={}(L={}) | NIS={}(L={}) | Reflex={}(L={}) | PCL={}(L={}) | DeepDVC={}(L={}) | logDir={}",
                dlssSupported, dlssLoaded, dlssRrSupported, dlssRrLoaded, dlssGSupported, dlssGLoaded,
                nisSupported, nisLoaded, reflexSupported, reflexLoaded, pclSupported, pclLoaded,
                deepDvcSupported, deepDvcLoaded, logDirStr);
        return true;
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

    private static void populateResourceTag(
            MemorySegment tag, MemorySegment resPtr, int bufferType, int w, int h) {
        tag.fill((byte) 0);
        initBaseStructure(sl_ResourceTag.base(tag), 0x4c6a5aad, 0xb445, 0x496c, UUID_RESOURCE_TAG, 1L);
        sl_ResourceTag.resource(tag, resPtr);
        sl_ResourceTag.type(tag, bufferType);
        sl_ResourceTag.lifecycle(tag, DLSS.sl_ResourceLifecycle_eValidUntilEvaluate());
        MemorySegment ext = sl_ResourceTag.extent(tag);
        sl_Extent.top(ext, 0);
        sl_Extent.left(ext, 0);
        sl_Extent.width(ext, w);
        sl_Extent.height(ext, h);
    }

    private MethodHandle resolveFeatureFunc(int featureId, String fnName, FunctionDescriptor desc, Arena arena) {
        try {
            MemorySegment pFn = arena.allocate(ValueLayout.JAVA_LONG);
            pFn.set(ValueLayout.JAVA_LONG, 0L, 0L);
            int res = DLSS.slGetFeatureFunction(featureId, arena.allocateFrom(fnName), pFn);
            long addr = pFn.get(ValueLayout.JAVA_LONG, 0L);
            if (res == SL_RESULT_OK && addr != 0L) {
                return Linker.nativeLinker().downcallHandle(MemorySegment.ofAddress(addr), desc);
            }
            LOGGER.warn("[VulkanDlssUpscaler] slGetFeatureFunction(feature={}, fn={}) returned {} ({}, addr=0x{}).",
                    featureId, fnName, res, describeSlResult(res), Long.toHexString(addr));
        } catch (Throwable t) {
            LOGGER.warn("[VulkanDlssUpscaler] slGetFeatureFunction(feature={}, fn={}) exception: {}",
                    featureId, fnName, t.toString());
        }
        return null;
    }

    private int invokeFeatureSetOptions2(int featureId, String fnName, MemorySegment vp, MemorySegment opts, Arena arena) {
        MethodHandle mh = resolveFeatureFunc(featureId, fnName,
                FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS), arena);
        if (mh == null) {
            return -1;
        }
        try {
            return (int) mh.invokeExact(vp, opts);
        } catch (Throwable t) {
            LOGGER.warn("[VulkanDlssUpscaler] {} invoke failed: {}", fnName, t.toString());
            return -1;
        }
    }

    private int invokeFeatureSetOptions1(int featureId, String fnName, MemorySegment opts, Arena arena) {
        MethodHandle mh = resolveFeatureFunc(featureId, fnName,
                FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS), arena);
        if (mh == null) {
            return -1;
        }
        try {
            return (int) mh.invokeExact(opts);
        } catch (Throwable t) {
            LOGGER.warn("[VulkanDlssUpscaler] {} invoke failed: {}", fnName, t.toString());
            return -1;
        }
    }

    public void configureReflex(boolean enabled, boolean boost) {
        this.cfgReflexEnabled = enabled;
        this.cfgReflexBoost = boost;
        if (slInitialized && vulkanBound && reflexSupported) {
            try (Arena arena = Arena.ofConfined()) {
                MemorySegment rOpts = sl_ReflexOptions.allocate(arena);
                rOpts.fill((byte) 0);
                initBaseStructure(sl_ReflexOptions.base(rOpts), 0xf03af81a, 0x6d0b, 0x4902, UUID_REFLEX_OPTS, 1L);
                sl_ReflexOptions.mode(rOpts, !enabled ? 0 : (boost ? 2 : 1)); // 0=Off, 1=LowLatency, 2=LowLatencyWithBoost
                sl_ReflexOptions.frameLimitUs(rOpts, 0);
                sl_ReflexOptions.useMarkersToOptimize(rOpts, true);
                int rRes = invokeFeatureSetOptions1(DLSS.SL_FEATURE_REFLEX(), "slReflexSetOptions", rOpts, arena);
                if (rRes != SL_RESULT_OK) {
                    LOGGER.warn("[VulkanDlssUpscaler] slReflexSetOptions returned {} ({}).", rRes, describeSlResult(rRes));
                }
            } catch (Throwable t) {
                LOGGER.warn("[VulkanDlssUpscaler] configureReflex exception: {}", t.toString());
            }
        }
    }

    public synchronized boolean execute(MemorySegment cmd) {
        return executeFeature(cmd, (cfgRayReconstruction && dlssRrSupported)
                ? DLSS.SL_FEATURE_DLSS_RR()
                : DLSS.SL_FEATURE_DLSS());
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

        if (Boolean.getBoolean("jz.disableStreamline")) {
            initAttempted = true;
            LOGGER.info("[VulkanDlssUpscaler] Streamline disabled via -Djz.disableStreamline=true.");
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
                    if (!performSlInit(arena)) {
                        return false;
                    }
                }

                if (!vulkanBound) {
                    boolean forceBind = Boolean.getBoolean("jz.enableSlVulkanBind") || "1".equals(System.getenv("JZ_ENABLE_SL_VULKAN_BIND"));
                    if (!interposerHookActive && !forceBind) {
                        LOGGER.warn("[VulkanDlssUpscaler] Bypassing slSetVulkanInfo: VkDevice was not created via sl.interposer.dll proxy. Set -Djz.enableSlVulkanBind=true to force.");
                        return false;
                    }
                    var lookup = DlssLoader.getLookup();
                    var optSetVk = (lookup != null) ? lookup.find("slSetVulkanInfo") : java.util.Optional.<MemorySegment>empty();
                    if (optSetVk.isEmpty()) {
                        LOGGER.info("[VulkanDlssUpscaler] Streamline slSetVulkanInfo symbol unavailable; Vulkan Streamline requires interposer hook.");
                        return false;
                    }
                    // Exact sl::VulkanInfo v3 layout (sl_helpers_vk.h):
                    //   [0..31]  sl_BaseStructure (structType=0EED6FD5-82CD-43A9-BDB5-47A5BA2F45D6, version=3)
                    //   [32..39] VkDevice device
                    //   [40..47] VkInstance instance
                    //   [48..55] VkPhysicalDevice physicalDevice
                    //   [56..79] compute/graphics/opticalFlow queue index & family (6 x uint32_t)
                    //   [80]     bool useNativeOpticalFlowMode (+ 3 bytes pad)
                    //   [84..95] compute/graphics/opticalFlow queue create flags (3 x uint32_t)
                    MemorySegment vkInfo = arena.allocate(96L, 8L);
                    vkInfo.fill((byte) 0);
                    initBaseStructure(vkInfo.asSlice(0L, 32L), 0x0eed6fd5, 0x82cd, 0x43a9, UUID_VULKAN_INFO, 3L);
                    vkInfo.set(ValueLayout.JAVA_LONG, 32L, vkDevice.address());
                    vkInfo.set(ValueLayout.JAVA_LONG, 40L, vkInstance.address());
                    vkInfo.set(ValueLayout.JAVA_LONG, 48L, vkPhysicalDevice.address());
                    vkInfo.set(ValueLayout.JAVA_INT, 56L, 0);
                    vkInfo.set(ValueLayout.JAVA_INT, 60L, queueFamily);
                    vkInfo.set(ValueLayout.JAVA_INT, 64L, 0);
                    vkInfo.set(ValueLayout.JAVA_INT, 68L, queueFamily);
                    vkInfo.set(ValueLayout.JAVA_INT, 72L, 0);
                    // No dedicated native optical flow queue passed -> UINT32_MAX per Streamline spec
                    vkInfo.set(ValueLayout.JAVA_INT, 76L, -1);
                    vkInfo.set(ValueLayout.JAVA_BYTE, 80L, (byte) 0);

                    LOGGER.info("[VulkanDlssUpscaler] Calling slSetVulkanInfo (device=0x{}, instance=0x{}, phys=0x{}, qFam={})...",
                            Long.toHexString(vkDevice.address()),
                            Long.toHexString(vkInstance.address()),
                            Long.toHexString(vkPhysicalDevice.address()),
                            queueFamily);
                    MethodHandle mhSetVk = Linker.nativeLinker().downcallHandle(
                            optSetVk.get(), FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS));
                    int bindRes = (int) mhSetVk.invokeExact(vkInfo);
                    LOGGER.info("[VulkanDlssUpscaler] slSetVulkanInfo returned {}.", bindRes);
                    if (bindRes != SL_RESULT_OK) {
                        LOGGER.warn("[VulkanDlssUpscaler] slSetVulkanInfo returned {}; falling back cleanly.", bindRes);
                        return false;
                    }
                    vulkanBound = true;
                }

                this.activeOutW = outputWidth;
                this.activeOutH = outputHeight;
                this.activeMode = dlssMode;
                LOGGER.info("[VulkanDlssUpscaler] Calling applyDynamicFeatureOptions (out={}x{}, mode={})...",
                        outputWidth, outputHeight, dlssMode);
                applyDynamicFeatureOptions();
                LOGGER.info("[VulkanDlssUpscaler] applyDynamicFeatureOptions completed.");
                return dlssSupported || dlssRrSupported || nisSupported || deepDvcSupported;
            }
        } catch (Throwable t) {
            initAttempted = true;
            LOGGER.warn("[VulkanDlssUpscaler] Streamline init skipped ({}); falling back cleanly.", t.getMessage());
            return false;
        }
    }

    public synchronized boolean executeNis(MemorySegment cmd) {
        if (!nisSupported) return false;
        return executeFeature(cmd, DLSS.SL_FEATURE_NIS());
    }

    private void applyDynamicFeatureOptions() {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment vp = sl_ViewportHandle.allocate(arena);
            vp.fill((byte) 0);
            initBaseStructure(sl_ViewportHandle.base(vp), 0x171b6435, 0x9b3c, 0x4fc8, UUID_VIEWPORT, 1L);

            if (dlssLoaded) {
                MemorySegment opts = sl_DLSSOptions.allocate(arena);
                opts.fill((byte) 0);
                initBaseStructure(sl_DLSSOptions.base(opts), 0x6ac826e4, 0x4c61, 0x4101, UUID_DLSS_OPTS, 3L);
                sl_DLSSOptions.mode(opts, activeMode);
                sl_DLSSOptions.outputWidth(opts, activeOutW);
                sl_DLSSOptions.outputHeight(opts, activeOutH);
                sl_DLSSOptions.sharpness(opts, 0.0f);
                sl_DLSSOptions.preExposure(opts, 1.0f);
                sl_DLSSOptions.exposureScale(opts, 1.0f);
                sl_DLSSOptions.colorBuffersHDR(opts, DLSS.sl_Boolean_eTrue());
                sl_DLSSOptions.useAutoExposure(opts, DLSS.sl_Boolean_eTrue());
                int dlssOptRes = invokeFeatureSetOptions2(DLSS.SL_FEATURE_DLSS(), "slDLSSSetOptions", vp, opts, arena);
                if (dlssOptRes != SL_RESULT_OK) {
                    LOGGER.warn("[VulkanDlssUpscaler] slDLSSSetOptions returned {} ({}) (out={}x{}, mode={}); latching native 1.0x fallback.",
                            dlssOptRes, describeSlResult(dlssOptRes), activeOutW, activeOutH, activeMode);
                    this.evaluateFailed = true;
                } else {
                    LOGGER.info("[VulkanDlssUpscaler] slDLSSSetOptions succeeded (0 / eOk, out={}x{}, mode={}).",
                            activeOutW, activeOutH, activeMode);
                }
            }
            if (dlssRrLoaded) {
                MemorySegment rrOpts = sl_DLSSDOptions.allocate(arena);
                rrOpts.fill((byte) 0);
                initBaseStructure(sl_DLSSDOptions.base(rrOpts), 0x0ad87504, 0x774e, 0x4bf3, UUID_DLSSD_OPTS, 3L);
                sl_DLSSDOptions.mode(rrOpts, cfgRayReconstruction ? activeMode : 0);
                sl_DLSSDOptions.outputWidth(rrOpts, activeOutW);
                sl_DLSSDOptions.outputHeight(rrOpts, activeOutH);
                sl_DLSSDOptions.sharpness(rrOpts, 0.0f);
                sl_DLSSDOptions.preExposure(rrOpts, 1.0f);
                sl_DLSSDOptions.exposureScale(rrOpts, 1.0f);
                sl_DLSSDOptions.colorBuffersHDR(rrOpts, DLSS.sl_Boolean_eTrue());
                sl_DLSSDOptions.normalRoughnessMode(rrOpts, 1 /* sl::DLSSDNormalRoughnessMode::ePacked */);
                sl_DLSSDOptions.alphaUpscalingEnabled(rrOpts, DLSS.sl_Boolean_eFalse());
                writeIdentity4x4(sl_DLSSDOptions.worldToCameraView(rrOpts));
                writeIdentity4x4(sl_DLSSDOptions.cameraViewToWorld(rrOpts));
                int rrRes = invokeFeatureSetOptions2(DLSS.SL_FEATURE_DLSS_RR(), "slDLSSDSetOptions", vp, rrOpts, arena);
                if (rrRes != SL_RESULT_OK) {
                    LOGGER.warn("[VulkanDlssUpscaler] slDLSSDSetOptions returned {} ({}).", rrRes, describeSlResult(rrRes));
                } else {
                    LOGGER.info("[VulkanDlssUpscaler] slDLSSDSetOptions succeeded (0 / eOk, out={}x{}, mode={}, normalRoughnessMode=ePacked).",
                            activeOutW, activeOutH, cfgRayReconstruction ? activeMode : 0);
                }
            }
            if (dlssGLoaded) {
                MemorySegment gOpts = sl_DLSSGOptions.allocate(arena);
                gOpts.fill((byte) 0);
                initBaseStructure(sl_DLSSGOptions.base(gOpts), 0xfac5f1cb, 0x2dfd, 0x4f36, UUID_DLSSG_OPTS, 5L);
                sl_DLSSGOptions.mode(gOpts, cfgFrameGenMode > 0 ? 1 : 0);
                sl_DLSSGOptions.numFramesToGenerate(gOpts, cfgFrameGenMode > 0 ? 1 : 0);
                int gRes = invokeFeatureSetOptions2(DLSS.SL_FEATURE_DLSS_G(), "slDLSSGSetOptions", vp, gOpts, arena);
                if (gRes != SL_RESULT_OK) {
                    LOGGER.warn("[VulkanDlssUpscaler] slDLSSGSetOptions returned {} ({}).", gRes, describeSlResult(gRes));
                }
            }
            if (nisLoaded) {
                MemorySegment nOpts = sl_NISOptions.allocate(arena);
                nOpts.fill((byte) 0);
                initBaseStructure(sl_NISOptions.base(nOpts), 0x676610e5, 0x9674, 0x4d3a, UUID_NIS_OPTS, 1L);
                sl_NISOptions.mode(nOpts, 1 /* eScaler */);
                sl_NISOptions.hdrMode(nOpts, 1 /* eLinear */);
                sl_NISOptions.sharpness(nOpts, cfgNisSharpness);
                int nRes = invokeFeatureSetOptions2(DLSS.SL_FEATURE_NIS(), "slNISSetOptions", vp, nOpts, arena);
                if (nRes != SL_RESULT_OK) {
                    LOGGER.warn("[VulkanDlssUpscaler] slNISSetOptions returned {} ({}).", nRes, describeSlResult(nRes));
                }
            }
            if (deepDvcLoaded) {
                MemorySegment dOpts = sl_DeepDVCOptions.allocate(arena);
                dOpts.fill((byte) 0);
                initBaseStructure(sl_DeepDVCOptions.base(dOpts), 0x23288aad, 0x7e7e, 0xbe2a, UUID_DEEPDVC_OPTS, 1L);
                sl_DeepDVCOptions.mode(dOpts, cfgDeepDvcEnabled ? 1 : 0);
                // Clamp intensity & saturationBoost to safe range to avoid sl.deepdvc.dll 2.14.16 runaway blowouts
                float safeIntensity = Math.max(0.0f, Math.min(0.55f, cfgDeepDvcIntensity));
                float safeSatBoost = Math.max(0.0f, Math.min(0.35f, cfgDeepDvcSatBoost));
                sl_DeepDVCOptions.intensity(dOpts, safeIntensity);
                sl_DeepDVCOptions.saturationBoost(dOpts, safeSatBoost);
                int dRes = invokeFeatureSetOptions2(DLSS.SL_FEATURE_DEEPDVC(), "slDeepDVCSetOptions", vp, dOpts, arena);
                if (dRes != SL_RESULT_OK) {
                    LOGGER.warn("[VulkanDlssUpscaler] slDeepDVCSetOptions returned {} ({}).", dRes, describeSlResult(dRes));
                } else {
                    LOGGER.info("[VulkanDlssUpscaler] slDeepDVCSetOptions succeeded (0 / eOk, enabled={}, intensity={}, sat={}).",
                            cfgDeepDvcEnabled, safeIntensity, safeSatBoost);
                }
            }
            if (reflexLoaded) {
                configureReflex(cfgReflexEnabled, cfgReflexBoost);
            }
        } catch (Throwable t) {
            LOGGER.warn("[VulkanDlssUpscaler] applyDynamicFeatureOptions exception: {}", t.toString());
        }
    }

    /**
     * @deprecated Never evaluate Streamline DeepDVC without tagged Vulkan image resources and frame constants;
     * use {@link #executeDeepDvc(MemorySegment, MemorySegment, MemorySegment, long, int, int, int, float, float, boolean, float)}.
     */
    @Deprecated
    public synchronized boolean executeDeepDvc(MemorySegment cmd) {
        return false;
    }

    private MemorySegment acquireFrameToken(Arena arena, int logicalFrameId) {
        if (logicalFrameId >= 0 && logicalFrameId == activeFrameTokenId && activeFrameTokenAddr != 0L) {
            return MemorySegment.ofAddress(activeFrameTokenAddr);
        }
        int nextIdx = (logicalFrameId >= 0) ? Math.max(frameIndex + 1, logicalFrameId) : (frameIndex + 1);
        frameIndex = nextIdx;
        MemorySegment pFrameIdx = arena.allocateFrom(ValueLayout.JAVA_INT, nextIdx);
        MemorySegment pToken = arena.allocate(ValueLayout.JAVA_LONG);
        if (DLSS.slGetNewFrameToken(pToken, pFrameIdx) != SL_RESULT_OK) {
            return MemorySegment.NULL;
        }
        long addr = pToken.get(ValueLayout.JAVA_LONG, 0L);
        if (addr == 0L) {
            return MemorySegment.NULL;
        }
        activeFrameTokenAddr = addr;
        activeFrameTokenId = logicalFrameId;
        return MemorySegment.ofAddress(addr);
    }

    /**
     * Evaluates NVIDIA Streamline DeepDVC in-place on a {@code VK_IMAGE_LAYOUT_GENERAL} color image,
     * properly supplying {@code slSetConstants} and tagging {@code SL_BUFFER_SCALING_OUTPUT_COLOR}.
     */
    public synchronized boolean executeDeepDvc(
            MemorySegment cmd,
            MemorySegment targetImg, MemorySegment targetView, long targetMem,
            int w, int h, int colorFmt,
            float jitterX, float jitterY, boolean reset, float fovYRad) {
        return executeDeepDvc(cmd, targetImg, targetView, targetMem, w, h, colorFmt, jitterX, jitterY, reset, fovYRad, -1);
    }

    public synchronized boolean executeDeepDvc(
            MemorySegment cmd,
            MemorySegment targetImg, MemorySegment targetView, long targetMem,
            int w, int h, int colorFmt,
            float jitterX, float jitterY, boolean reset, float fovYRad, int logicalFrameId) {
        return executeDeepDvc(cmd, targetImg, targetView, targetMem, w, h, colorFmt,
                0x01 | 0x02 | 0x04 | 0x08, jitterX, jitterY, reset, fovYRad, logicalFrameId);
    }

    public synchronized boolean executeDeepDvc(
            MemorySegment cmd,
            MemorySegment targetImg, MemorySegment targetView, long targetMem,
            int w, int h, int colorFmt, int imageUsage,
            float jitterX, float jitterY, boolean reset, float fovYRad, int logicalFrameId) {
        if (!cfgDeepDvcEnabled || !deepDvcSupported || !slInitialized || !vulkanBound || hasFailedBind()
                || cmd == null || cmd.equals(MemorySegment.NULL)
                || targetImg == null || targetImg.equals(MemorySegment.NULL)
                || targetView == null || targetView.equals(MemorySegment.NULL)
                || w <= 0 || h <= 0) {
            return false;
        }
        try (Arena arena = Arena.ofConfined()) {
            boolean reusedToken = (logicalFrameId >= 0 && logicalFrameId == activeFrameTokenId && activeFrameTokenAddr != 0L);
            MemorySegment token = acquireFrameToken(arena, logicalFrameId);
            if (token.equals(MemorySegment.NULL)) {
                return false;
            }
            MemorySegment vp = sl_ViewportHandle.allocate(arena);
            vp.fill((byte) 0);
            initBaseStructure(sl_ViewportHandle.base(vp), 0x171b6435, 0x9b3c, 0x4fc8, UUID_VIEWPORT, 1L);

            if (!reusedToken) {
                MemorySegment consts = sl_Constants.allocate(arena);
                populateCameraConstants(consts, null, null, null, null, null, jitterX, jitterY, reset, fovYRad, w, h);
                DLSS.slSetConstants(consts, token, vp);
            }

            MemorySegment rOut = sl_Resource.allocate(arena);
            populateVkTex2dResource(rOut, targetImg, targetView, targetMem, w, h, colorFmt, 1 /* GENERAL */, imageUsage, 1);
            MemorySegment tag = sl_ResourceTag.allocate(arena);
            populateResourceTag(tag, rOut, SL_BUFFER_SCALING_OUTPUT_COLOR, w, h);
            if (DLSS.slSetTagForFrame(token, vp, tag, 1, cmd) != SL_RESULT_OK) {
                return false;
            }
            MemorySegment inputs = arena.allocateFrom(ValueLayout.JAVA_LONG, vp.address());
            return DLSS.slEvaluateFeature(DLSS.SL_FEATURE_DEEPDVC(), token, inputs, 1, cmd) == SL_RESULT_OK;
        } catch (Throwable t) {
            return false;
        }
    }

    public synchronized boolean execute(
            MemorySegment cmd,
            MemorySegment colorImg, MemorySegment colorView, long colorMem, int renderW, int renderH, int colorFmt, int colorMipLevels,
            MemorySegment mvecImg, MemorySegment mvecView, long mvecMem, int mvecFmt,
            MemorySegment depthImg, MemorySegment depthView, long depthMem, int depthFmt,
            MemorySegment reactiveImg, MemorySegment reactiveView, long reactiveMem, int reactiveFmt,
            MemorySegment outImg, MemorySegment outView, long outMem, int outW, int outH, int outFmt,
            float[] projCol, float[] projInvCol,
            float[] clipToPrevClipCol, float[] prevClipToClipCol, float[] viewInvCol,
            float jitterX, float jitterY, boolean reset, float fovYRad) {
        return execute(cmd,
                colorImg, colorView, colorMem, renderW, renderH, colorFmt, colorMipLevels,
                mvecImg, mvecView, mvecMem, mvecFmt,
                depthImg, depthView, depthMem, depthFmt,
                reactiveImg, reactiveView, reactiveMem, reactiveFmt,
                outImg, outView, outMem, outW, outH, outFmt,
                projCol, projInvCol, clipToPrevClipCol, prevClipToClipCol, viewInvCol,
                jitterX, jitterY, reset, fovYRad, -1);
    }

    public boolean shouldUseRayReconstruction() {
        return cfgRayReconstruction && dlssRrSupported && dlssRrLoaded && !dlssRrFallbackToSr && slInitialized && vulkanBound && !evaluateFailed;
    }

    public boolean isDlssRrActive() {
        return dlssRrActiveLastFrame;
    }

    public synchronized boolean execute(
            MemorySegment cmd,
            MemorySegment colorImg, MemorySegment colorView, long colorMem, int renderW, int renderH, int colorFmt, int colorMipLevels,
            MemorySegment mvecImg, MemorySegment mvecView, long mvecMem, int mvecFmt,
            MemorySegment depthImg, MemorySegment depthView, long depthMem, int depthFmt,
            MemorySegment reactiveImg, MemorySegment reactiveView, long reactiveMem, int reactiveFmt,
            MemorySegment outImg, MemorySegment outView, long outMem, int outW, int outH, int outFmt,
            float[] projCol, float[] projInvCol,
            float[] clipToPrevClipCol, float[] prevClipToClipCol, float[] viewInvCol,
            float jitterX, float jitterY, boolean reset, float fovYRad, int logicalFrameId) {
        return executeWithGbuffer(cmd,
                colorImg, colorView, colorMem, renderW, renderH, colorFmt, colorMipLevels,
                mvecImg, mvecView, mvecMem, mvecFmt,
                depthImg, depthView, depthMem, depthFmt,
                reactiveImg, reactiveView, reactiveMem, reactiveFmt,
                MemorySegment.NULL, MemorySegment.NULL, 0L, 0,
                MemorySegment.NULL, MemorySegment.NULL, 0L, 0,
                MemorySegment.NULL, MemorySegment.NULL, 0L, 0,
                MemorySegment.NULL, MemorySegment.NULL, 0L, 0,
                outImg, outView, outMem, outW, outH, outFmt,
                projCol, projInvCol, clipToPrevClipCol, prevClipToClipCol, null, viewInvCol,
                jitterX, jitterY, reset, fovYRad, logicalFrameId);
    }

    public synchronized boolean executeWithGbuffer(
            MemorySegment cmd,
            MemorySegment colorImg, MemorySegment colorView, long colorMem, int renderW, int renderH, int colorFmt, int colorMipLevels,
            MemorySegment mvecImg, MemorySegment mvecView, long mvecMem, int mvecFmt,
            MemorySegment depthImg, MemorySegment depthView, long depthMem, int depthFmt,
            MemorySegment reactiveImg, MemorySegment reactiveView, long reactiveMem, int reactiveFmt,
            MemorySegment diffAlbImg, MemorySegment diffAlbView, long diffAlbMem, int diffAlbFmt,
            MemorySegment specAlbImg, MemorySegment specAlbView, long specAlbMem, int specAlbFmt,
            MemorySegment normRoughImg, MemorySegment normRoughView, long normRoughMem, int normRoughFmt,
            MemorySegment specHitImg, MemorySegment specHitView, long specHitMem, int specHitFmt,
            MemorySegment outImg, MemorySegment outView, long outMem, int outW, int outH, int outFmt,
            float[] projCol, float[] projInvCol,
            float[] clipToPrevClipCol, float[] prevClipToClipCol, float[] curViewCol, float[] viewInvCol,
            float jitterX, float jitterY, boolean reset, float fovYRad, int logicalFrameId) {
        boolean hasRrGbuf = diffAlbImg != null && !diffAlbImg.equals(MemorySegment.NULL)
                && specAlbImg != null && !specAlbImg.equals(MemorySegment.NULL)
                && normRoughImg != null && !normRoughImg.equals(MemorySegment.NULL);
        boolean tryRr = shouldUseRayReconstruction() && hasRrGbuf;
        if (tryRr) {
            boolean rrOk = executeFeatureWithResources(cmd, DLSS.SL_FEATURE_DLSS_RR(),
                    colorImg, colorView, colorMem, renderW, renderH, colorFmt, colorMipLevels,
                    mvecImg, mvecView, mvecMem, mvecFmt,
                    depthImg, depthView, depthMem, depthFmt,
                    reactiveImg, reactiveView, reactiveMem, reactiveFmt,
                    diffAlbImg, diffAlbView, diffAlbMem, diffAlbFmt,
                    specAlbImg, specAlbView, specAlbMem, specAlbFmt,
                    normRoughImg, normRoughView, normRoughMem, normRoughFmt,
                    specHitImg, specHitView, specHitMem, specHitFmt,
                    outImg, outView, outMem, outW, outH, outFmt,
                    projCol, projInvCol, clipToPrevClipCol, prevClipToClipCol, curViewCol, viewInvCol,
                    jitterX, jitterY, reset, fovYRad, logicalFrameId);
            if (rrOk) {
                dlssRrActiveLastFrame = true;
                return true;
            }
            dlssRrActiveLastFrame = false;
        } else {
            dlssRrActiveLastFrame = false;
        }
        return executeFeatureWithResources(cmd, DLSS.SL_FEATURE_DLSS(),
                colorImg, colorView, colorMem, renderW, renderH, colorFmt, colorMipLevels,
                mvecImg, mvecView, mvecMem, mvecFmt,
                depthImg, depthView, depthMem, depthFmt,
                reactiveImg, reactiveView, reactiveMem, reactiveFmt,
                MemorySegment.NULL, MemorySegment.NULL, 0L, 0,
                MemorySegment.NULL, MemorySegment.NULL, 0L, 0,
                MemorySegment.NULL, MemorySegment.NULL, 0L, 0,
                MemorySegment.NULL, MemorySegment.NULL, 0L, 0,
                outImg, outView, outMem, outW, outH, outFmt,
                projCol, projInvCol, clipToPrevClipCol, prevClipToClipCol, curViewCol, viewInvCol,
                jitterX, jitterY, reset, fovYRad, logicalFrameId);
    }

    public synchronized boolean execute(
            MemorySegment cmd,
            MemorySegment colorImg, MemorySegment colorView, long colorMem, int renderW, int renderH, int colorFmt,
            MemorySegment mvecImg, MemorySegment mvecView, long mvecMem, int mvecFmt,
            MemorySegment depthImg, MemorySegment depthView, long depthMem, int depthFmt,
            MemorySegment reactiveImg, MemorySegment reactiveView, long reactiveMem, int reactiveFmt,
            MemorySegment outImg, MemorySegment outView, long outMem, int outW, int outH, int outFmt,
            float jitterX, float jitterY, boolean reset, float fovYRad) {
        return execute(cmd,
                colorImg, colorView, colorMem, renderW, renderH, colorFmt, 1,
                mvecImg, mvecView, mvecMem, mvecFmt,
                depthImg, depthView, depthMem, depthFmt,
                reactiveImg, reactiveView, reactiveMem, reactiveFmt,
                outImg, outView, outMem, outW, outH, outFmt,
                null, null, null, null, null,
                jitterX, jitterY, reset, fovYRad);
    }

    public synchronized boolean executeNis(
            MemorySegment cmd,
            MemorySegment colorImg, MemorySegment colorView, long colorMem, int renderW, int renderH, int colorFmt, int colorMipLevels,
            MemorySegment outImg, MemorySegment outView, long outMem, int outW, int outH, int outFmt) {
        if (!nisSupported) return false;
        return executeFeatureWithResources(cmd, DLSS.SL_FEATURE_NIS(),
                colorImg, colorView, colorMem, renderW, renderH, colorFmt, colorMipLevels,
                MemorySegment.NULL, MemorySegment.NULL, 0L, 0,
                MemorySegment.NULL, MemorySegment.NULL, 0L, 0,
                MemorySegment.NULL, MemorySegment.NULL, 0L, 0,
                MemorySegment.NULL, MemorySegment.NULL, 0L, 0,
                MemorySegment.NULL, MemorySegment.NULL, 0L, 0,
                MemorySegment.NULL, MemorySegment.NULL, 0L, 0,
                MemorySegment.NULL, MemorySegment.NULL, 0L, 0,
                outImg, outView, outMem, outW, outH, outFmt,
                null, null, null, null, null, null,
                0.0f, 0.0f, false, (float) Math.toRadians(70.0), -1);
    }

    public synchronized boolean executeNis(
            MemorySegment cmd,
            MemorySegment colorImg, MemorySegment colorView, long colorMem, int renderW, int renderH, int colorFmt,
            MemorySegment outImg, MemorySegment outView, long outMem, int outW, int outH, int outFmt) {
        return executeNis(cmd, colorImg, colorView, colorMem, renderW, renderH, colorFmt, 1,
                outImg, outView, outMem, outW, outH, outFmt);
    }

    private boolean executeFeatureWithResources(
            MemorySegment cmd, int featureId,
            MemorySegment colorImg, MemorySegment colorView, long colorMem, int renderW, int renderH, int colorFmt, int colorMipLevels,
            MemorySegment mvecImg, MemorySegment mvecView, long mvecMem, int mvecFmt,
            MemorySegment depthImg, MemorySegment depthView, long depthMem, int depthFmt,
            MemorySegment reactiveImg, MemorySegment reactiveView, long reactiveMem, int reactiveFmt,
            MemorySegment diffAlbImg, MemorySegment diffAlbView, long diffAlbMem, int diffAlbFmt,
            MemorySegment specAlbImg, MemorySegment specAlbView, long specAlbMem, int specAlbFmt,
            MemorySegment normRoughImg, MemorySegment normRoughView, long normRoughMem, int normRoughFmt,
            MemorySegment specHitImg, MemorySegment specHitView, long specHitMem, int specHitFmt,
            MemorySegment outImg, MemorySegment outView, long outMem, int outW, int outH, int outFmt,
            float[] projCol, float[] projInvCol,
            float[] clipToPrevClipCol, float[] prevClipToClipCol, float[] curViewCol, float[] viewInvCol,
            float jitterX, float jitterY, boolean reset, float fovYRad, int logicalFrameId) {
        if (evaluateFailed || !slInitialized || !vulkanBound || cmd == null || cmd.equals(MemorySegment.NULL)
                || colorImg == null || colorImg.equals(MemorySegment.NULL)
                || outImg == null || outImg.equals(MemorySegment.NULL)) {
            return false;
        }
        boolean isRr = (featureId == DLSS.SL_FEATURE_DLSS_RR());
        long slStart = System.nanoTime();
        try (Arena arena = Arena.ofConfined()) {
            boolean reusedToken = (logicalFrameId >= 0 && logicalFrameId == activeFrameTokenId && activeFrameTokenAddr != 0L);
            MemorySegment token = acquireFrameToken(arena, logicalFrameId);
            if (token.equals(MemorySegment.NULL)) {
                recordEvalFailure("slGetNewFrameToken", featureId, -1);
                return false;
            }
            MemorySegment vp = sl_ViewportHandle.allocate(arena);
            vp.fill((byte) 0);
            initBaseStructure(sl_ViewportHandle.base(vp), 0x171b6435, 0x9b3c, 0x4fc8, UUID_VIEWPORT, 1L);

            // 1. Supply full per-frame Streamline Constants once per frame token
            int constRes = SL_RESULT_OK;
            if (!reusedToken) {
                MemorySegment consts = sl_Constants.allocate(arena);
                populateCameraConstants(consts, projCol, projInvCol, clipToPrevClipCol, prevClipToClipCol, viewInvCol,
                        jitterX, jitterY, reset, fovYRad, outW, outH);
                constRes = DLSS.slSetConstants(consts, token, vp);
                if (constRes != SL_RESULT_OK) {
                    recordEvalFailure("slSetConstants", featureId, constRes);
                    return false;
                }
            }

            // 1b. Update live camera worldToCameraView / cameraViewToWorld matrices for DLSS-RR each frame
            if (isRr) {
                if (mhDlssdSetOptions == null) {
                    mhDlssdSetOptions = resolveFeatureFunc(DLSS.SL_FEATURE_DLSS_RR(), "slDLSSDSetOptions",
                            FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS), arena);
                }
                if (mhDlssdSetOptions != null) {
                    MemorySegment rrOpts = sl_DLSSDOptions.allocate(arena);
                    rrOpts.fill((byte) 0);
                    initBaseStructure(sl_DLSSDOptions.base(rrOpts), 0x0ad87504, 0x774e, 0x4bf3, UUID_DLSSD_OPTS, 3L);
                    sl_DLSSDOptions.mode(rrOpts, activeMode);
                    sl_DLSSDOptions.outputWidth(rrOpts, outW);
                    sl_DLSSDOptions.outputHeight(rrOpts, outH);
                    sl_DLSSDOptions.sharpness(rrOpts, 0.0f);
                    sl_DLSSDOptions.preExposure(rrOpts, 1.0f);
                    sl_DLSSDOptions.exposureScale(rrOpts, 1.0f);
                    sl_DLSSDOptions.colorBuffersHDR(rrOpts, DLSS.sl_Boolean_eTrue());
                    sl_DLSSDOptions.normalRoughnessMode(rrOpts, 1 /* ePacked */);
                    sl_DLSSDOptions.alphaUpscalingEnabled(rrOpts, DLSS.sl_Boolean_eFalse());
                    writeColMajorToSlMat4(sl_DLSSDOptions.worldToCameraView(rrOpts), curViewCol);
                    writeColMajorToSlMat4(sl_DLSSDOptions.cameraViewToWorld(rrOpts), viewInvCol);
                    int optRes = (int) mhDlssdSetOptions.invokeExact(vp, rrOpts);
                    if (optRes != SL_RESULT_OK) {
                        recordEvalFailure("slDLSSDSetOptions", featureId, optRes);
                        return false;
                    }
                }
            }

            // 2. Tag input/output Vulkan VkImages with exact vkCreateImage usage & mipLevels.
            int maxTags = isRr ? 9 : 4;
            MemorySegment resArr = sl_Resource.allocateArray(maxTags, arena);
            MemorySegment tagArr = sl_ResourceTag.allocateArray(maxTags, arena);
            int tagCount = 0;

            final int USAGE_ALL = 0x01 | 0x02 | 0x04 | 0x08; // TRANSFER_SRC | TRANSFER_DST | SAMPLED | STORAGE
            MemorySegment rColor = sl_Resource.asSlice(resArr, tagCount);
            populateVkTex2dResource(rColor, colorImg, colorView, colorMem, renderW, renderH, colorFmt, 5 /* SHADER_READ_ONLY */, USAGE_ALL, colorMipLevels);
            populateResourceTag(sl_ResourceTag.asSlice(tagArr, tagCount++), rColor, SL_BUFFER_SCALING_INPUT_COLOR, renderW, renderH);

            MemorySegment rOut = sl_Resource.asSlice(resArr, tagCount);
            populateVkTex2dResource(rOut, outImg, outView, outMem, outW, outH, outFmt, 1 /* GENERAL */, USAGE_ALL, 1);
            populateResourceTag(sl_ResourceTag.asSlice(tagArr, tagCount++), rOut, SL_BUFFER_SCALING_OUTPUT_COLOR, outW, outH);

            if (depthImg != null && !depthImg.equals(MemorySegment.NULL)) {
                MemorySegment rDepth = sl_Resource.asSlice(resArr, tagCount);
                populateVkTex2dResource(rDepth, depthImg, depthView, depthMem, renderW, renderH, depthFmt, 5, USAGE_ALL, 1);
                populateResourceTag(sl_ResourceTag.asSlice(tagArr, tagCount++), rDepth, SL_BUFFER_DEPTH, renderW, renderH);
            }
            if (mvecImg != null && !mvecImg.equals(MemorySegment.NULL)) {
                MemorySegment rMvec = sl_Resource.asSlice(resArr, tagCount);
                populateVkTex2dResource(rMvec, mvecImg, mvecView, mvecMem, renderW, renderH, mvecFmt, 5, USAGE_ALL, 1);
                populateResourceTag(sl_ResourceTag.asSlice(tagArr, tagCount++), rMvec, SL_BUFFER_MOTION_VECTORS, renderW, renderH);
            }
            if (isRr) {
                if (diffAlbImg != null && !diffAlbImg.equals(MemorySegment.NULL)) {
                    MemorySegment rDiff = sl_Resource.asSlice(resArr, tagCount);
                    populateVkTex2dResource(rDiff, diffAlbImg, diffAlbView, diffAlbMem, renderW, renderH, diffAlbFmt, 5, USAGE_ALL, 1);
                    populateResourceTag(sl_ResourceTag.asSlice(tagArr, tagCount++), rDiff, SL_BUFFER_ALBEDO, renderW, renderH);
                }
                if (specAlbImg != null && !specAlbImg.equals(MemorySegment.NULL)) {
                    MemorySegment rSpec = sl_Resource.asSlice(resArr, tagCount);
                    populateVkTex2dResource(rSpec, specAlbImg, specAlbView, specAlbMem, renderW, renderH, specAlbFmt, 5, USAGE_ALL, 1);
                    populateResourceTag(sl_ResourceTag.asSlice(tagArr, tagCount++), rSpec, SL_BUFFER_SPECULAR_ALBEDO, renderW, renderH);
                }
                if (normRoughImg != null && !normRoughImg.equals(MemorySegment.NULL)) {
                    MemorySegment rNorm = sl_Resource.asSlice(resArr, tagCount);
                    populateVkTex2dResource(rNorm, normRoughImg, normRoughView, normRoughMem, renderW, renderH, normRoughFmt, 5, USAGE_ALL, 1);
                    populateResourceTag(sl_ResourceTag.asSlice(tagArr, tagCount++), rNorm, SL_BUFFER_NORMAL_ROUGHNESS, renderW, renderH);
                    // Streamline 2.14.16 sl.dlss_d checks kBufferTypeNormals (5) in resourceTaggingForFrame before ePacked fallback;
                    // alias the exact same RGBA16F normal+roughness view (xyz=world normal) with zero extra VRAM.
                    MemorySegment rNormAlias = sl_Resource.asSlice(resArr, tagCount);
                    populateVkTex2dResource(rNormAlias, normRoughImg, normRoughView, normRoughMem, renderW, renderH, normRoughFmt, 5, USAGE_ALL, 1);
                    populateResourceTag(sl_ResourceTag.asSlice(tagArr, tagCount++), rNormAlias, SL_BUFFER_NORMALS, renderW, renderH);
                }
                if (specHitImg != null && !specHitImg.equals(MemorySegment.NULL)) {
                    MemorySegment rHit = sl_Resource.asSlice(resArr, tagCount);
                    populateVkTex2dResource(rHit, specHitImg, specHitView, specHitMem, renderW, renderH, specHitFmt, 5, USAGE_ALL, 1);
                    populateResourceTag(sl_ResourceTag.asSlice(tagArr, tagCount++), rHit, SL_BUFFER_SPECULAR_HIT_DISTANCE, renderW, renderH);
                }
            }

            int tagRes = DLSS.slSetTagForFrame(token, vp, tagArr, tagCount, cmd);
            if (tagRes != SL_RESULT_OK) {
                recordEvalFailure("slSetTagForFrame", featureId, tagRes);
                return false;
            }
            MemorySegment inputs = arena.allocateFrom(ValueLayout.JAVA_LONG, vp.address());
            int evalRes = DLSS.slEvaluateFeature(featureId, token, inputs, 1, cmd);
            if (evalRes != SL_RESULT_OK) {
                if (evalRes == 39) {
                    if (!evalErrorLogged) {
                        evalErrorLogged = true;
                        LOGGER.warn("[VulkanDlssUpscaler] Streamline VRAM pressure warning (eWarnOutOfVRAM=39): feature={} render={}x{} out={}x{} mode={}",
                                featureId, renderW, renderH, outW, outH, activeMode);
                    }
                    consecutiveEvalFailures = 0;
                    evaluateFailed = false;
                    return true;
                }
                if ((evalRes == 26 || evalRes == 20) && !evalErrorLogged) {
                    LOGGER.warn("[VulkanDlssUpscaler] Streamline eval diagnostic: feature={} frameIdx={} reused={} token=0x{} vpVal={} constRes={} tagRes={} render={}x{} out={}x{} mode={}",
                            featureId, frameIndex, reusedToken, Long.toHexString(token.address()),
                            sl_ViewportHandle.value(vp), constRes, tagRes, renderW, renderH, outW, outH, activeMode);
                }
                recordEvalFailure("slEvaluateFeature", featureId, evalRes);
                return false;
            }
            consecutiveEvalFailures = 0;
            evaluateFailed = false;
            if (isRr && !dlssRrSuccessLogged) {
                dlssRrSuccessLogged = true;
                LOGGER.info("[VulkanDlssUpscaler] DLSS-RR (feature=1001) ACTIVE with full PBR G-Buffer tags (DiffuseAlbedo, SpecularAlbedo, NormalRoughness[ePacked], SpecHitDist) | {}x{} -> {}x{}!",
                        renderW, renderH, outW, outH);
            } else if (!isRr && !evalSuccessLogged) {
                evalSuccessLogged = true;
                LOGGER.info("[VulkanDlssUpscaler] Streamline feature={} evaluated cleanly ({}x{} -> {}x{}, mips={})!",
                        featureId, renderW, renderH, outW, outH, colorMipLevels);
            }
            return true;
        } catch (Throwable t) {
            if (!evalErrorLogged) {
                evalErrorLogged = true;
                LOGGER.warn("[VulkanDlssUpscaler] Streamline execute exception: {}", t.toString());
            }
            recordEvalFailure("exception", featureId, -1);
            return false;
        } finally {
            net.chiretallyn.jing_zero.profile.JzFrameProfiler.getInstance().recordSpan(
                    net.chiretallyn.jing_zero.profile.JzFrameProfiler.SLOT_STREAMLINE, slStart);
        }
    }

    private void recordEvalFailure(String stage, int featureId, int slResult) {
        if (featureId == DLSS.SL_FEATURE_DLSS_RR() && (slResult == 20 || slResult == 26 || slResult == 29 || slResult == 31)) {
            dlssRrFallbackToSr = true;
            dlssRrActiveLastFrame = false;
            if (!dlssRrFallbackLogged) {
                dlssRrFallbackLogged = true;
                LOGGER.warn("[VulkanDlssUpscaler] DLSS-RR returned {} ({}); falling back cleanly to DLSS Super Resolution (feature=0).",
                        slResult, describeSlResult(slResult));
            }
            return;
        }
        consecutiveEvalFailures++;
        if (!evalErrorLogged) {
            evalErrorLogged = true;
            LOGGER.warn("[VulkanDlssUpscaler] Streamline {} failed for feature={} with slResult={} ({}) — snapping to native 1.0x resolution if persistent.",
                    stage, featureId, slResult, describeSlResult(slResult));
        }
        if (consecutiveEvalFailures >= 3) {
            evaluateFailed = true;
        }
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
            initBaseStructure(sl_ViewportHandle.base(vp), 0x171b6435, 0x9b3c, 0x4fc8, UUID_VIEWPORT, 1L);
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

    /**
     * Handles swapchain/viewport resize WITHOUT calling {@code slShutdown()} (Streamline's
     * {@code sl.interposer.dll} tracks {@code VkInstance}/{@code VkDevice} for the entire process
     * lifetime; calling {@code slShutdown()} on resize destroys the interposer context and causes
     * subsequent {@code slSetVulkanInfo}/{@code slInit} calls to fail with error 24!).
     */
    public synchronized void onResize() {
        this.activeOutW = 0;
        this.activeOutH = 0;
        // CRITICAL: NEVER reset evaluateFailed here! When slEvaluateFeature fails persistently,
        // ShaderSystem.onResize() snaps render scale to native 1.0x and calls onResize(); resetting
        // evaluateFailed here caused an infinite 16x/sec 1.0x <-> 0.58x vkDeviceWaitIdle thrash loop
        // that wiped temporal history every 3 frames (checkerboard noise) and froze Windows DWM on Alt-Tab!
    }

    public boolean hasFailedBind() {
        return evaluateFailed || (initAttempted && (!slInitialized || !vulkanBound));
    }

    public synchronized void destroy() {
        if (slInitialized) {
            if (vulkanBound) {
                try (Arena arena = Arena.ofConfined()) {
                    MemorySegment vp = sl_ViewportHandle.allocate(arena);
                    vp.fill((byte) 0);
                    initBaseStructure(sl_ViewportHandle.base(vp), 0x171b6435, 0x9b3c, 0x4fc8, UUID_VIEWPORT, 1L);
                    if (deepDvcLoaded) {
                        try {
                            MemorySegment dOpts = sl_DeepDVCOptions.allocate(arena);
                            dOpts.fill((byte) 0);
                            initBaseStructure(sl_DeepDVCOptions.base(dOpts), 0x23288aad, 0x7e7e, 0xbe2a, UUID_DEEPDVC_OPTS, 1L);
                            sl_DeepDVCOptions.mode(dOpts, 0 /* eOff */);
                            invokeFeatureSetOptions2(DLSS.SL_FEATURE_DEEPDVC(), "slDeepDVCSetOptions", vp, dOpts, arena);
                        } catch (Throwable ignored) {
                        }
                        try {
                            DLSS.slSetFeatureLoaded(DLSS.SL_FEATURE_DEEPDVC(), false);
                        } catch (Throwable ignored) {
                        }
                    }
                    if (dlssLoaded) {
                        try {
                            DLSS.slFreeResources(DLSS.SL_FEATURE_DLSS(), vp);
                        } catch (Throwable ignored) {
                        }
                    }
                    if (dlssRrLoaded) {
                        try {
                            DLSS.slFreeResources(DLSS.SL_FEATURE_DLSS_RR(), vp);
                        } catch (Throwable ignored) {
                        }
                    }
                    if (dlssGLoaded) {
                        try {
                            DLSS.slFreeResources(DLSS.SL_FEATURE_DLSS_G(), vp);
                        } catch (Throwable ignored) {
                        }
                    }
                    if (nisLoaded) {
                        try {
                            DLSS.slFreeResources(DLSS.SL_FEATURE_NIS(), vp);
                        } catch (Throwable ignored) {
                        }
                    }
                } catch (Throwable ignored) {
                }
            }
            try {
                DLSS.slShutdown();
            } catch (Throwable ignored) {
            }
            slInitialized = false;
        }
        activeOutW = 0;
        activeOutH = 0;
        activeFrameTokenAddr = 0L;
        activeFrameTokenId = -1;
        dlssSupported = false;
        dlssLoaded = false;
        dlssRrSupported = false;
        dlssRrLoaded = false;
        dlssGSupported = false;
        dlssGLoaded = false;
        nisSupported = false;
        nisLoaded = false;
        reflexSupported = false;
        reflexLoaded = false;
        pclSupported = false;
        pclLoaded = false;
        deepDvcSupported = false;
        deepDvcLoaded = false;
        dlssNrSupported = false;
        latewarpSupported = false;
        vulkanBound = false;
        initAttempted = false;
        if (slCallbackArena != null) {
            try {
                slCallbackArena.close();
            } catch (Throwable ignored) {
            }
            slCallbackArena = null;
        }
    }
}
