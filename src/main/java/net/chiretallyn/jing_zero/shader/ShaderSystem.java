package net.chiretallyn.jing_zero.shader;

import net.chiretallyn.ktx.KtxLoader;
import net.chiretallyn.ktx.KTX;
import net.chiretallyn.ktx.types.ktxTexture2;
import net.chiretallyn.jing_zero.NativeAPIEventHandler;
import net.chiretallyn.jing_zero.annotations.EnginePhase;
import net.chiretallyn.jing_zero.annotations.FrameTimeCritical;
import net.chiretallyn.jing_zero.annotations.RenderThreadOnly;
import net.chiretallyn.jing_zero.core.annotations.CoreSubsystem;
import net.chiretallyn.jing_zero.exceptions.PipelineStageException;
import net.chiretallyn.jing_zero.memory.TbbArena;
import net.chiretallyn.vulkan.annotations.RayTracingPipeline;
import net.chiretallyn.vulkan.exceptions.VulkanException;
import net.chiretallyn.jing_zero.memory.TbbVulkanCallbacks;
import net.chiretallyn.jing_zero.memory.VulkanVramCleaner;
import net.chiretallyn.jing_zero.vulkan.VulkanContext;
import net.chiretallyn.jing_zero.vulkan.VulkanDeviceSelector;
import net.chiretallyn.jing_zero.vulkan.VulkanFastCmd;
import net.chiretallyn.jing_zero.vulkan.rt.VulkanTLAS;
import net.chiretallyn.vulkan.util.Ktx2Loader;
import net.chiretallyn.jing_zero.vulkan.texture.VulkanPbrMaterialManager;
import net.chiretallyn.jing_zero.vulkan.texture.VulkanTextureManager;
import net.chiretallyn.vulkan.*;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import net.chiretallyn.jing_zero.math.GpuDataVectorAccelerator;
import net.chiretallyn.jing_zero.math.MklMath;

import java.io.InputStream;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Bare-Metal Vulkan 1.4 Dynamic Shader, KTX2 Skybox & Hardware Ray Tracing Pipeline Master.
 * <p>
 * Manages SPIR-V Shader Modules, KTX2 4K BC6H+Zstd(sc) Day/Night Skyboxes, G-Buffer Storage Images,
 * Ray Tracing Pipelines ({@code vkCreateRayTracingPipelinesKHR}), SBT, and Spatio-Temporal
 * Compute Denoiser pipelines via Panama FFM. Zero LWJGL, Zero JNI.
 */
@CoreSubsystem("vulkan-hwrt-shader-system")
@RayTracingPipeline(maxRecursionDepth = 2)
@EnginePhase(value = "HWRT_AND_DENOISE", order = 30)
@FrameTimeCritical(budgetMs = 8.33)
@RenderThreadOnly
public final class ShaderSystem {

    /** Guard validating that HWRT pipeline initialization completed before dispatch. */
    public void requireRtPipelineReady() {
        if (!rtReady) {
            throw new PipelineStageException("HWRT Ray Tracing pipeline is not initialized/ready");
        }
    }

    /** Validates a Vulkan API status returned during shader/pipeline setup. */
    public static void checkShaderVkResult(int vkResult, String stage) {
        VulkanException.check(vkResult, stage);
    }

    private static final Logger LOGGER = LogManager.getLogger("JingZero-ShaderSystem");
    private static final ShaderSystem INSTANCE = new ShaderSystem();

    public static ShaderSystem getInstance() {
        return INSTANCE;
    }

    public static final int MAX_SSBO_INSTANCES = 16384;
    private static final long CAMERA_UBO_SIZE = 1952L; // 592B base + 384B Wither + 96B SunShadow + 32B HeldLight + 80B VklAnchor/Fire + 512B DynColoredLights[16] + 256B BeaconBeams[8]
    private static final int FLUID_GRID_SIZE = 256;
    private static final float FLUID_DOMAIN_METERS = 64.0f;
    private static final float FLUID_TEXEL_METERS = FLUID_DOMAIN_METERS / FLUID_GRID_SIZE; // 0.25m/texel

    private final ConcurrentHashMap<String, MemorySegment> loadedShaderModules = new ConcurrentHashMap<>();
    private volatile boolean initialized = false;
    private volatile boolean hwRtSupported = false;
    private volatile boolean rtReady = false;
    private volatile boolean computePtReady = false;
    private volatile boolean igpuHybridReady = false;
    private volatile boolean integratedGpuHost = false;
    private volatile int cfgShaderCategory = 0; // 0=HWRT, 1=Compute Path Tracing, 2=Fast Meshlet Rasterization
    private volatile boolean rtProducedFrameThisFrame = false;
    private volatile boolean historyNeedsSeed = true;
    private boolean loggedRtDispatchOnce = false;
    private boolean loggedComputePtDispatchOnce = false;
    private boolean loggedIgpuHybridDispatchOnce = false;
    private boolean loggedTlasFailOnce = false;
    private volatile boolean hasCapturedWorldCamera = false;
    private final float[] worldInvViewMat4 = identityMat4();
    private final float[] worldProjectionMatrix = identityMat4();
    private final float[] worldInvViewRot = identityMat3();
    private volatile boolean hasCapturedFullViewMat = false;

    // Live Video Settings & Hybrid Compute Profile (driven by JZVideoConfig)
    private volatile int cfgMaxBounces = 2;
    private volatile int cfgSamplesPerPixel = 1;
    private volatile boolean cfgEnableGI = true;
    private volatile boolean cfgEnableShadows = true;
    private volatile float cfgExposure = 1.0f;
    private volatile float cfgAmbientLevel = 0.28f;
    private volatile float cfgFogDensity = 0.001f;
    private volatile boolean cfgGpuDenoiser = true;
    private volatile int cfgRayTracingDevice = 0;   // 0=GPU, 1=Hybrid, 2=CPU
    private volatile int cfgVolumetricDevice = 0;   // 0=GPU, 1=Hybrid, 2=CPU
    private volatile int cfgComputeMathDevice = 0;  // 0=Auto Hybrid, 1=CPU, 2=GPU

    // Live AA / RGSS / Filtering / POM / Water / Post-Composite Settings
    private volatile boolean cfgTaaEnabled = true;
    private volatile boolean cfgFxaaEnabled = false;
    private volatile boolean cfgFmcaaEnabled = true;
    private volatile int cfgRgssMode = 0;            // 0=1x, 1=2x, 2=4x
    private volatile boolean cfgPomEnabled = true;
    private volatile boolean cfgWaterRealistic = true;
    private volatile int cfgShadowSoftness = 1;      // 0=Sharp, 1=Soft 0.5deg, 2=UltraSoft 1.5deg
    private volatile int cfgTexFilterMode = 2;       // 0=Nearest, 1=Bilinear, 2=Trilinear
    private volatile float cfgMipLodBias = 0.0f;     // -1.0 .. +1.0
    private volatile float cfgAoStrength = 1.0f;     // 0.0 .. 1.5
    private volatile float cfgRcasSharpness = 0.25f; // 0.0 .. 1.0
    private volatile float cfgVignetteStrength = 0.03f; // 0.0 .. 0.6
    private volatile float cfgBloomIntensity = 1.0f; // 0.0 .. 1.5
    private volatile float cfgContrast = 1.0f;       // 0.75 .. 1.35

    // Live Dynamic Shader Performance, Materialize PBR & Camera Auto-Exposure Controls (Zero-Stall UBO, RTX 5090 >=60 FPS defaults)
    private volatile int cfgVolumetricSteps = 6;        // 0=Off, 4=Low, 6=Med, 8=High
    private volatile int cfgPomQuality = 2;             // 0=Off, 1=Fast(12+4), 2=Balanced(18+5), 3=Ultra(28+6)
    private volatile float cfgPomHeightDepth = 0.080f;  // 0.005 .. 0.18 (±4cm default 50%-centered protrusion & recession)
    private volatile int cfgBaseTextureMip = 0;         // 0=1024px, 1=512px, 2=256px, 3=128px, 4=64px, 5=32px, 6=16px
    private volatile boolean cfgRtSpecReflections = true;
    private volatile boolean cfgRtSkyIbl = false;
    private volatile int cfgAnisoGlareMode = 2;         // 0=Off, 1=1-Ray Temporal, 2=Full 4-Arm
    private volatile int cfgMaxTransBounces = 6;        // 1..7 transparent glass/water surfaces
    private volatile boolean cfgAntitheticGi = true;
    private volatile int cfgDenoiserPasses = 3;         // 0..4 A-Trous spatial passes (default 3 = noise-free & crisp)
    private volatile boolean cfgAutoExposureEnabled = true;
    private volatile float cfgAutoExposureKey = 0.24f;  // 0.08 .. 0.60 middle-gray EV key
    private volatile float cfgMaterializeEdgePower = 0.45f; // 0.0 .. 1.5 Materialize _EdgePower
    private volatile float cfgNormalStrength = 1.0f;    // 0.0 .. 2.0
    private volatile float cfgGlassIor = 1.50f;         // 1.05 .. 2.0
    private volatile boolean cfgEndBlackHoleEnabled = true;
    private volatile float cfgEndBlackHoleSize = 1.0f;
    private volatile float cfgEndBlackHoleCycleSpeed = 1.0f;
    private double blackHoleOrbitPhaseRad = Double.NaN;
    private double lastBlackHoleWorldSec = Double.NaN;
    private volatile boolean cfgEndPulsarEnabled = true;
    private volatile float cfgEndPulsarSize = 1.0f;
    private volatile float cfgEndPulsarCycleSpeed = 1.0f;
    private double pulsarOrbitPhaseRad = Double.NaN;
    private double pulsarSpinPhaseRad = Double.NaN;
    private double lastPulsarWorldSec = Double.NaN;
    private final MemorySegment[] fluidDescriptorSets = new MemorySegment[2];
    // Live Multi-Genus WMO Cloud & Navier-Stokes Visual Fluid Settings (Zero-Stall UBO)
    private volatile int cfgCloudType = 0;            // 0=Realistic Volumetric, 1=3D Voxel, 2=Off
    private volatile int cfgCloudGenus = 0;           // 0=Mixed WMO, 1=Cumulus, 2=Stratocumulus, 3=Altocumulus, 4=Cirrus, 5=Cumulonimbus
    private volatile float cfgCloudAltitude = 220.0f;   // 140 .. 640 blocks
    private volatile float cfgCloudThickness = 76.0f;   // 28 .. 240 blocks
    private volatile float cfgCloudCoverage = 0.48f;    // 0.10 .. 0.90
    private volatile float cfgCloudDensity = 1.0f;      // 0.20 .. 2.50
    private volatile float cfgCloudClustering = 0.55f;  // 0.00 .. 1.00
    private volatile float cfgCloudScale = 1.0f;        // 0.40 .. 2.50
    private volatile float cfgLiquidWaveStrength = 1.0f;     // 0.0 .. 2.5
    private volatile float cfgLiquidCausticsStrength = 1.0f; // 0.0 .. 2.5
    private volatile float cfgLiquidFoamStrength = 0.85f;    // 0.0 .. 2.0
    private volatile float cfgLiquidWaterClarity = 1.0f;     // 0.4 .. 2.5
    private volatile boolean cfgDhEnabled = true;
    private volatile int cfgDhDistanceBlocks = 2048;
    private volatile int cfgDhVolumetricFlowMode = 1;        // 0=Static Sampling, 1=Seamless Continuous Flow
    private volatile boolean cfgDhRasterShadingOnly = true;
    private volatile boolean cfgAdaptiveDistanceRasterShading = true;

    /**
     * Computes the resolution- and FOV-adaptive imperceptible RT-to-rasterization cutoff distance (in blocks).
     * Beyond this distance a 1x1x1 block projects to fewer than ~9 screen pixels (sub-pixel PBR/GI detail),
     * so switching standard chunks from multi-ray HWRT to fast hardware rasterization shading is visually
     * seamless while dramatically raising FPS across all GPUs.
     */
    public static float computeAdaptiveRtCutoffBlocks(int outputHeightPx, float tanHalfFovY, float renderDistBlocks) {
        int h = Math.max(360, outputHeightPx);
        float fovTan = (Float.isFinite(tanHalfFovY) && tanHalfFovY > 0.0f)
                ? Math.max(0.15f, Math.min(2.5f, tanHalfFovY))
                : 0.7002f;
        float safeRender = (Float.isFinite(renderDistBlocks) && renderDistBlocks > 0.0f)
                ? renderDistBlocks
                : 192.0f;
        // 720p@70deg -> ~57m | 1080p@70deg -> ~86m | 1440p@70deg -> ~114m | 4K@70deg -> ~171m
        float opticalDist = (float) h / (2.0f * fovTan * 9.0f);
        float maxCap = Math.max(48.0f, safeRender * 0.92f);
        return Math.max(40.0f, Math.min(maxCap, opticalDist));
    }

    public void applyDhHorizonConfig(boolean enabled, int distanceBlocks, int volumetricFlowMode) {
        applyDhHorizonConfig(enabled, distanceBlocks, volumetricFlowMode,
                this.cfgDhRasterShadingOnly, this.cfgAdaptiveDistanceRasterShading);
    }

    private static boolean sanitizeMat4Warned = false;

    public void applyDynamicShaderPerfConfig(
            int volumetricSteps,
            int pomQuality,
            float pomHeightDepth,
            int baseTextureMip,
            boolean rtSpecReflections,
            boolean rtSkyIbl,
            int anisoGlareMode,
            int maxTransBounces,
            boolean antitheticGi,
            int denoiserPasses,
            boolean autoExposureEnabled,
            float autoExposureKey,
            float materializeEdgePower,
            float normalStrength,
            float glassIor) {
        applyDynamicShaderPerfConfig(
                volumetricSteps, pomQuality, pomHeightDepth, baseTextureMip,
                rtSpecReflections, rtSkyIbl, anisoGlareMode, maxTransBounces,
                antitheticGi, denoiserPasses, autoExposureEnabled, autoExposureKey,
                materializeEdgePower, normalStrength, glassIor,
                this.cfgEndBlackHoleEnabled, this.cfgEndBlackHoleSize, this.cfgEndBlackHoleCycleSpeed,
                this.cfgEndPulsarEnabled, this.cfgEndPulsarSize, this.cfgEndPulsarCycleSpeed);
    }

    public void applyDynamicShaderPerfConfig(
            int volumetricSteps,
            int pomQuality,
            float pomHeightDepth,
            int baseTextureMip,
            boolean rtSpecReflections,
            boolean rtSkyIbl,
            int anisoGlareMode,
            int maxTransBounces,
            boolean antitheticGi,
            int denoiserPasses,
            boolean autoExposureEnabled,
            float autoExposureKey,
            float materializeEdgePower,
            float normalStrength,
            float glassIor,
            boolean endBlackHoleEnabled) {
        applyDynamicShaderPerfConfig(
                volumetricSteps, pomQuality, pomHeightDepth, baseTextureMip,
                rtSpecReflections, rtSkyIbl, anisoGlareMode, maxTransBounces,
                antitheticGi, denoiserPasses, autoExposureEnabled, autoExposureKey,
                materializeEdgePower, normalStrength, glassIor,
                endBlackHoleEnabled, this.cfgEndBlackHoleSize, this.cfgEndBlackHoleCycleSpeed,
                this.cfgEndPulsarEnabled, this.cfgEndPulsarSize, this.cfgEndPulsarCycleSpeed);
    }

    public void applyDynamicShaderPerfConfig(
            int volumetricSteps,
            int pomQuality,
            float pomHeightDepth,
            int baseTextureMip,
            boolean rtSpecReflections,
            boolean rtSkyIbl,
            int anisoGlareMode,
            int maxTransBounces,
            boolean antitheticGi,
            int denoiserPasses,
            boolean autoExposureEnabled,
            float autoExposureKey,
            float materializeEdgePower,
            float normalStrength,
            float glassIor,
            boolean endBlackHoleEnabled,
            float endBlackHoleSize) {
        applyDynamicShaderPerfConfig(
                volumetricSteps, pomQuality, pomHeightDepth, baseTextureMip,
                rtSpecReflections, rtSkyIbl, anisoGlareMode, maxTransBounces,
                antitheticGi, denoiserPasses, autoExposureEnabled, autoExposureKey,
                materializeEdgePower, normalStrength, glassIor,
                endBlackHoleEnabled, endBlackHoleSize, this.cfgEndBlackHoleCycleSpeed,
                this.cfgEndPulsarEnabled, this.cfgEndPulsarSize, this.cfgEndPulsarCycleSpeed);
    }

    public void applyDynamicShaderPerfConfig(
            int volumetricSteps,
            int pomQuality,
            float pomHeightDepth,
            int baseTextureMip,
            boolean rtSpecReflections,
            boolean rtSkyIbl,
            int anisoGlareMode,
            int maxTransBounces,
            boolean antitheticGi,
            int denoiserPasses,
            boolean autoExposureEnabled,
            float autoExposureKey,
            float materializeEdgePower,
            float normalStrength,
            float glassIor,
            boolean endBlackHoleEnabled,
            float endBlackHoleSize,
            float endBlackHoleCycleSpeed) {
        applyDynamicShaderPerfConfig(
                volumetricSteps, pomQuality, pomHeightDepth, baseTextureMip,
                rtSpecReflections, rtSkyIbl, anisoGlareMode, maxTransBounces,
                antitheticGi, denoiserPasses, autoExposureEnabled, autoExposureKey,
                materializeEdgePower, normalStrength, glassIor,
                endBlackHoleEnabled, endBlackHoleSize, endBlackHoleCycleSpeed,
                this.cfgEndPulsarEnabled, this.cfgEndPulsarSize, this.cfgEndPulsarCycleSpeed);
    }

    public void applyDynamicShaderPerfConfig(
            int volumetricSteps,
            int pomQuality,
            float pomHeightDepth,
            int baseTextureMip,
            boolean rtSpecReflections,
            boolean rtSkyIbl,
            int anisoGlareMode,
            int maxTransBounces,
            boolean antitheticGi,
            int denoiserPasses,
            boolean autoExposureEnabled,
            float autoExposureKey,
            float materializeEdgePower,
            float normalStrength,
            float glassIor,
            boolean endBlackHoleEnabled,
            float endBlackHoleSize,
            float endBlackHoleCycleSpeed,
            boolean endPulsarEnabled,
            float endPulsarSize,
            float endPulsarCycleSpeed) {
        this.cfgVolumetricSteps = Math.max(0, Math.min(12, volumetricSteps));
        this.cfgPomQuality = Math.max(0, Math.min(3, pomQuality));
        this.cfgPomHeightDepth = Math.max(0.005f, Math.min(0.18f, pomHeightDepth));
        this.cfgBaseTextureMip = Math.max(0, Math.min(6, baseTextureMip));
        this.cfgRtSpecReflections = rtSpecReflections;
        this.cfgRtSkyIbl = rtSkyIbl;
        this.cfgAnisoGlareMode = Math.max(0, Math.min(3, anisoGlareMode));
        this.cfgMaxTransBounces = Math.max(1, Math.min(7, maxTransBounces));
        this.cfgAntitheticGi = antitheticGi;
        this.cfgDenoiserPasses = Math.max(0, Math.min(4, denoiserPasses));
        this.cfgAutoExposureEnabled = autoExposureEnabled;
        this.cfgAutoExposureKey = Math.max(0.08f, Math.min(0.60f, autoExposureKey));
        this.cfgMaterializeEdgePower = Math.max(0.0f, Math.min(2.0f, materializeEdgePower));
        this.cfgNormalStrength = Math.max(0.0f, Math.min(2.5f, normalStrength));
        this.cfgGlassIor = Math.max(1.05f, Math.min(2.0f, glassIor));
        this.cfgEndBlackHoleEnabled = endBlackHoleEnabled;
        this.cfgEndBlackHoleSize = Math.max(0.35f, Math.min(2.50f, endBlackHoleSize));
        this.cfgEndBlackHoleCycleSpeed = Math.max(0.0f, Math.min(24.0f, endBlackHoleCycleSpeed));
        this.cfgEndPulsarEnabled = endPulsarEnabled;
        this.cfgEndPulsarSize = Math.max(0.35f, Math.min(2.50f, endPulsarSize));
        this.cfgEndPulsarCycleSpeed = Math.max(0.0f, Math.min(24.0f, endPulsarCycleSpeed));
    }

    public void applyVideoConfig(
            int maxBounces,
            int samplesPerPixel,
            boolean enableGI,
            boolean enableShadows,
            float exposure,
            float ambientLevel,
            float fogDensity,
            boolean gpuDenoiser,
            int rayTracingDevice,
            int volumetricDevice,
            int computeMathDevice) {
        int newBounces = Math.max(1, Math.min(4, maxBounces));
        boolean denoiserChanged = (this.cfgGpuDenoiser != gpuDenoiser);
        this.cfgMaxBounces = newBounces;
        this.cfgSamplesPerPixel = Math.max(1, Math.min(4, samplesPerPixel));
        this.cfgEnableGI = enableGI;
        this.cfgEnableShadows = enableShadows;
        this.cfgExposure = Math.max(0.2f, Math.min(3.0f, exposure));
        this.cfgAmbientLevel = Math.max(0.05f, Math.min(1.0f, ambientLevel));
        this.cfgFogDensity = Math.max(0.0001f, Math.min(0.02f, fogDensity));
        this.cfgGpuDenoiser = gpuDenoiser;
        this.cfgRayTracingDevice = rayTracingDevice;
        this.cfgVolumetricDevice = volumetricDevice;
        this.cfgComputeMathDevice = computeMathDevice;
        if (denoiserChanged) {
            this.historyNeedsSeed = true;
        }
    }

    public void applyFilterAndPostConfig(
            boolean taaEnabled,
            boolean fxaaEnabled,
            boolean fmcaaEnabled,
            int rgssMode,
            boolean pomEnabled,
            boolean waterRealistic,
            int shadowSoftness,
            int texFilterMode,
            float mipLodBias,
            float aoStrength,
            float rcasSharpness,
            float vignetteStrength,
            float bloomIntensity,
            float contrast) {
        this.cfgTaaEnabled = taaEnabled;
        this.cfgFxaaEnabled = fxaaEnabled;
        this.cfgFmcaaEnabled = fmcaaEnabled;
        this.cfgRgssMode = Math.max(0, Math.min(2, rgssMode));
        this.cfgPomEnabled = pomEnabled;
        this.cfgWaterRealistic = waterRealistic;
        this.cfgShadowSoftness = Math.max(0, Math.min(2, shadowSoftness));
        this.cfgTexFilterMode = Math.max(0, Math.min(2, texFilterMode));
        this.cfgMipLodBias = Math.max(-1.0f, Math.min(1.0f, mipLodBias));
        this.cfgAoStrength = Math.max(0.0f, Math.min(1.5f, aoStrength));
        this.cfgRcasSharpness = Math.max(0.0f, Math.min(1.0f, rcasSharpness));
        this.cfgVignetteStrength = Math.max(0.0f, Math.min(0.6f, vignetteStrength));
        this.cfgBloomIntensity = Math.max(0.0f, Math.min(1.5f, bloomIntensity));
        this.cfgContrast = Math.max(0.75f, Math.min(1.35f, contrast));
    }

    public float getCompositeRcasSharpness() { return cfgRcasSharpness; }
    public float getCompositeVignetteStrength() { return cfgVignetteStrength; }
    public float getCompositeBloomIntensity() { return cfgBloomIntensity; }
    public boolean isCompositeFxaaEnabled() { return cfgFxaaEnabled; }

    public float getCompositeAaPostMode() {
        return cfgFmcaaEnabled ? 2.0f : (cfgFxaaEnabled ? 1.0f : 0.0f);
    }
    public float getCompositeContrast() { return cfgContrast; }

    public int getActiveRayTracingDevice() { return cfgRayTracingDevice; }
    public int getActiveVolumetricDevice() { return cfgVolumetricDevice; }
    public int getActiveComputeMathDevice() { return cfgComputeMathDevice; }

    private MemorySegment device = MemorySegment.NULL;
    private int displayWidth = 854;
    private int displayHeight = 480;
    private volatile float cfgRtRenderScale = 1.0f;
    private volatile float appliedRtRenderScale = 1.0f;
    private volatile boolean cfgXessEnabled = false;
    private volatile int cfgXessMode = 0;
    private volatile boolean cfgDlssEnabled = false;
    private volatile int cfgDlssMode = 0;
    private volatile boolean cfgStreamlineNisEnabled = false;
    private volatile boolean cfgDeepDvcEnabled = false;
    private volatile boolean cfgSoftwareComputePtMode = false;
    private volatile boolean lastXessRan = false;
    private float lastJitterX = 0.0f;
    private float lastJitterY = 0.0f;

    private static float haltonSequence(int index, int base) {
        float result = 0.0f;
        float f = 1.0f / (float) base;
        int i = index;
        while (i > 0) {
            result += f * (float) (i % base);
            i /= base;
            f /= (float) base;
        }
        return result;
    }
    private volatile boolean lastUpscalerRan = false;
    private final int[] lastBoundGbufGenPerSlot = {-1, -1, -1};
    private final int[] lastBoundSunShadowGenPerSlot = {-1, -1, -1};
    private int width = 1;
    private int height = 1;
    private int frameCounter = 0;
    private final float[] prevViewProj = identityMat4();
    private final float[] scratchViewInv = new float[16];
    private final float[] scratchProj = new float[16];
    private final float[] scratchProjInv = new float[16];
    private final float[] scratchCurView = new float[16];
    private final float[] scratchCurProj = new float[16];
    private final float[] scratchCurViewProj = new float[16];
    private final float[] scratchCurViewProjInv = identityMat4();
    private final float[] scratchPrevViewProjInv = identityMat4();
    private final float[] scratchClipToPrevClip = identityMat4();
    private final float[] scratchPrevClipToClip = identityMat4();

    private static float[] identityMat4() {
        return new float[]{
                1f, 0f, 0f, 0f,
                0f, 1f, 0f, 0f,
                0f, 0f, 1f, 0f,
                0f, 0f, 0f, 1f
        };
    }

    private static float[] identityMat3() {
        return new float[]{
                1f, 0f, 0f,
                0f, 1f, 0f,
                0f, 0f, 1f
        };
    }

    private static void setIdentityMat4(float[] m) {
        java.util.Arrays.fill(m, 0.0f);
        m[0] = 1f;
        m[5] = 1f;
        m[10] = 1f;
        m[15] = 1f;
    }

    private static void sanitizeMat4OrIdentity(float[] m, String label) {
        if (m == null || m.length < 16) return;
        for (int i = 0; i < 16; i++) {
            float v = m[i];
            if (!Float.isFinite(v)) {
                if (!sanitizeMat4Warned) {
                    sanitizeMat4Warned = true;
                    LOGGER.warn("[ShaderSystem] Blocked non-finite camera matrix '{}' element[{}]={} — resetting to identity to prevent OpTraceRayKHR(NaN) TDR!", label, i, v);
                }
                setIdentityMat4(m);
                return;
            }
        }
    }

    public void applyDhHorizonConfig(
            boolean enabled,
            int distanceBlocks,
            int volumetricFlowMode,
            boolean dhRasterShadingOnly,
            boolean adaptiveDistanceRasterShading) {
        this.cfgDhEnabled = enabled;
        this.cfgDhDistanceBlocks = Math.max(256, Math.min(10048, distanceBlocks));
        this.cfgDhVolumetricFlowMode = (volumetricFlowMode == 0) ? 0 : 1;
        this.cfgDhRasterShadingOnly = dhRasterShadingOnly;
        this.cfgAdaptiveDistanceRasterShading = adaptiveDistanceRasterShading;
    }

    private static void setMat4FromMat3AndPos(float[] m3Col, float tx, float ty, float tz, float[] out16) {
        out16[0] = m3Col[0];
        out16[1] = m3Col[1];
        out16[2] = m3Col[2];
        out16[3] = 0f;
        out16[4] = m3Col[3];
        out16[5] = m3Col[4];
        out16[6] = m3Col[5];
        out16[7] = 0f;
        out16[8] = m3Col[6];
        out16[9] = m3Col[7];
        out16[10] = m3Col[8];
        out16[11] = 0f;
        out16[12] = tx;
        out16[13] = ty;
        out16[14] = tz;
        out16[15] = 1f;
    }

    private static final long IRRADIANCE_BRICK_CACHE_BYTES = 16384L * 16L; // 32x16x32 vec4 = 256 KB

    // KTX2 HDR BC6H Skyboxes & Single Moon
    private MemorySegment skySampler = MemorySegment.NULL;
    private MemorySegment moonSampler = MemorySegment.NULL;
    private MemorySegment daySkyImage = MemorySegment.NULL;
    private MemorySegment daySkyMemory = MemorySegment.NULL;
    private MemorySegment daySkyView = MemorySegment.NULL;
    private MemorySegment nightSkyImage = MemorySegment.NULL;
    private MemorySegment nightSkyMemory = MemorySegment.NULL;
    private MemorySegment nightSkyView = MemorySegment.NULL;
    private MemorySegment endSkyImage = MemorySegment.NULL;
    private MemorySegment endSkyMemory = MemorySegment.NULL;
    private MemorySegment endSkyView = MemorySegment.NULL;
    private final float[] cachedHeldLight8 = new float[8];
    private final float[] cachedDynLightsPosRad32 = new float[32];
    private final float[] cachedDynLightsColPow32 = new float[32];
    private final float[] cachedDynLightsPosRad64 = new float[64];
    private final float[] cachedDynLightsColPow64 = new float[64];
    private final float[] cachedBeaconBeamsPosH32 = new float[32];
    private final float[] cachedBeaconBeamsColPow32 = new float[32];
    private long lastBeaconScanNanos = 0L;
    private MemorySegment portalSampler = MemorySegment.NULL;
    private MemorySegment netherPortalImage = MemorySegment.NULL;
    private MemorySegment netherPortalMemory = MemorySegment.NULL;
    private MemorySegment netherPortalView = MemorySegment.NULL;
    private MemorySegment moonImage = MemorySegment.NULL;
    private MemorySegment moonMemory = MemorySegment.NULL;
    private MemorySegment moonView = MemorySegment.NULL;

    // G-Buffer, Responsive Dual-History, Split Specular & Denoiser Storage Images
    private VulkanVramCleaner.VulkanImageCarrier imgRadiance;
    private VulkanVramCleaner.VulkanImageCarrier imgNormalDepth;
    private VulkanVramCleaner.VulkanImageCarrier imgPrevNormalDepth;
    private VulkanVramCleaner.VulkanImageCarrier imgMotionVector;
    private VulkanVramCleaner.VulkanImageCarrier imgAlbedoRoughness;
    private VulkanVramCleaner.VulkanImageCarrier imgDenoised;
    private VulkanVramCleaner.VulkanImageCarrier imgXessOutput;
    private MemorySegment imgDenoisedMip0View = MemorySegment.NULL;
    private MemorySegment imgDenoisedSampledView = MemorySegment.NULL;
    private int denoisedMipLevels = 1;
    private VulkanVramCleaner.VulkanImageCarrier imgHistory;
    private VulkanVramCleaner.VulkanImageCarrier imgFastHistory;
    private VulkanVramCleaner.VulkanImageCarrier imgReactiveMask;
    private VulkanVramCleaner.VulkanImageCarrier imgCurrentSpecular;
    private VulkanVramCleaner.VulkanImageCarrier imgHistorySpecular;
    // Dedicated Linear PBR G-Buffer Images for NVIDIA Streamline DLSS Ray Reconstruction (Bindings 25..28)
    private VulkanVramCleaner.VulkanImageCarrier imgDlssDiffuseAlbedo;
    private VulkanVramCleaner.VulkanImageCarrier imgDlssSpecularAlbedo;
    private VulkanVramCleaner.VulkanImageCarrier imgDlssNormalRoughness;
    private VulkanVramCleaner.VulkanImageCarrier imgDlssSpecHitDist;
    private VulkanVramCleaner.VulkanImageCarrier gbufDummyBlack;
    private VulkanVramCleaner.VulkanImageCarrier sunShadowDummyDepth;
    private MemorySegment sunShadowDummySampler = MemorySegment.NULL;
    private MemorySegment vklDummy3dImage = MemorySegment.NULL;
    private MemorySegment vklDummy3dMemory = MemorySegment.NULL;
    private MemorySegment vklDummy3dView = MemorySegment.NULL;
    private VulkanVramCleaner.VulkanBufferCarrier irradianceBrickCacheCarrier;
    private VulkanVramCleaner.VulkanImageCarrier imgHwrtDepth;
    private VulkanVramCleaner.VulkanImageCarrier imgRestirReservoirA;
    private VulkanVramCleaner.VulkanImageCarrier imgRestirReservoirB;
    // GPU Navier-Stokes Visual Fluid Simulation Ping-Pong Field (256x256 RGBA16F)
    private VulkanVramCleaner.VulkanImageCarrier imgFluidSimA;
    private VulkanVramCleaner.VulkanImageCarrier imgFluidSimB;
    private MemorySegment fluidSampler = MemorySegment.NULL;
    private MemorySegment fluidSetLayout = MemorySegment.NULL;
    private MemorySegment fluidPipelineLayout = MemorySegment.NULL;
    private MemorySegment fluidPipeline = MemorySegment.NULL;
    private final long postStartNanoTime = System.nanoTime();
    private MemorySegment postEffectsPipelineLayout = MemorySegment.NULL;
    private MemorySegment postEffectsPipeline = MemorySegment.NULL;
    private MemorySegment computePtPipelineLayout = MemorySegment.NULL;
    private MemorySegment computePtPipeline = MemorySegment.NULL;
    private MemorySegment igpuHybridPipeline = MemorySegment.NULL;
    private volatile int cfgPostPresetMode = 0;
    private volatile float cfgPostRetroStrength = 0.0f;
    private volatile float cfgPostRetroPixelSize = 3.0f;
    private volatile float cfgPostRetroColorLevels = 10.0f;
    private volatile float cfgPostCrtStrength = 0.0f;
    private volatile float cfgPostCrtCurvature = 0.60f;
    private volatile float cfgPostCrtScanline = 0.75f;
    private volatile float cfgPostGrayscaleAmount = 0.0f;
    private volatile float cfgPostSepiaAmount = 0.0f;
    private volatile float cfgPostHorrorIntensity = 0.0f;
    private volatile float cfgPostHorrorVignette = 0.75f;
    private volatile float cfgPostChromaticAberration = 0.0f;
    private volatile float cfgPostFilmGrain = 0.0f;
    private volatile float cfgPostFilmGrainSize = 1.0f;
    private volatile float cfgPostNightVision = 0.0f;
    private volatile float cfgPostNightVisionGain = 3.2f;
    private volatile float cfgPostCelOutline = 0.0f;
    private volatile float cfgPostCelThreshold = 0.60f;
    private volatile float cfgPostVhsGlitch = 0.0f;
    private volatile float cfgPostThermalVision = 0.0f;
    private volatile float cfgPostGameBoyMode = 0.0f;
    private volatile float cfgPostDreamGlow = 0.0f;
    private volatile float cfgPostPosterizeLevels = 0.0f;
    private volatile float cfgPostRadialBlur = 0.0f;
    private volatile float cfgPostLetterboxAmount = 0.0f;
    private volatile float cfgPostInvertColors = 0.0f;
    private volatile float cfgPostColorTemp = 0.0f;
    private volatile float cfgPostSaturation = 1.0f;
    private volatile float cfgPostHalftones = 0.0f;
    private boolean fluidOriginInitialized = false;
    private int fluidOriginTexelX = 0;
    private int fluidOriginTexelZ = 0;
    private int fluidShiftX = 0;
    private int fluidShiftZ = 0;
    private float fluidOriginWorldX = 0.0f;
    private float fluidOriginWorldZ = 0.0f;
    private float lastFluidCamX = 0.0f;
    private float lastFluidCamY = 80.0f;
    private float lastFluidCamZ = 0.0f;
    private float fluidCamVx = 0.0f;
    private float fluidCamVz = 0.0f;
    private float fluidRainStrength = 0.0f;
    private float fluidDt = 0.016f;
    private long lastFluidNs = 0L;

    public void applyCloudAndLiquidConfig(
            int cloudType,
            int cloudGenus,
            float cloudAltitude,
            float cloudThickness,
            float cloudCoverage,
            float cloudDensity,
            float cloudClustering,
            float cloudScale,
            float liquidWaveStrength,
            float liquidCausticsStrength,
            float liquidFoamStrength,
            float liquidWaterClarity) {
        this.cfgCloudType = Math.max(0, Math.min(2, cloudType));
        this.cfgCloudGenus = Math.max(0, Math.min(5, cloudGenus));
        this.cfgCloudAltitude = Math.max(140.0f, Math.min(640.0f, cloudAltitude));
        this.cfgCloudThickness = Math.max(28.0f, Math.min(240.0f, cloudThickness));
        this.cfgCloudCoverage = Math.max(0.10f, Math.min(0.90f, cloudCoverage));
        this.cfgCloudDensity = Math.max(0.20f, Math.min(2.50f, cloudDensity));
        this.cfgCloudClustering = Math.max(0.0f, Math.min(1.0f, cloudClustering));
        this.cfgCloudScale = Math.max(0.40f, Math.min(2.50f, cloudScale));
        this.cfgLiquidWaveStrength = Math.max(0.0f, Math.min(2.50f, liquidWaveStrength));
        this.cfgLiquidCausticsStrength = Math.max(0.0f, Math.min(2.50f, liquidCausticsStrength));
        this.cfgLiquidFoamStrength = Math.max(0.0f, Math.min(2.00f, liquidFoamStrength));
        this.cfgLiquidWaterClarity = Math.max(0.40f, Math.min(2.50f, liquidWaterClarity));
    }

    private static final int FRAME_SLOTS = VulkanContext.MAX_FRAMES_IN_FLIGHT;
    private final net.chiretallyn.jing_zero.lighting.WitherSpotlightEmitter witherSpotlightEmitter =
            new net.chiretallyn.jing_zero.lighting.WitherSpotlightEmitter();
    private final VulkanVramCleaner.VulkanBufferCarrier[] cameraUboCarriers = new VulkanVramCleaner.VulkanBufferCarrier[FRAME_SLOTS];
    private final VulkanVramCleaner.VulkanBufferCarrier[] instanceSsboCarriers = new VulkanVramCleaner.VulkanBufferCarrier[FRAME_SLOTS];
    private final MemorySegment[] mappedCameraUbo = new MemorySegment[FRAME_SLOTS];
    private final MemorySegment[] mappedInstanceSsbo = new MemorySegment[FRAME_SLOTS];
    private final long[] lastBoundTlasAddr = new long[FRAME_SLOTS];
    private volatile int lastFaultSlot = 0;
    private volatile int lastFaultInstanceCount = 0;
    private volatile long lastFaultTlasAddr = 0L;
    private volatile java.util.List<VulkanTLAS.TlasInstanceEntry> lastFaultInstances = java.util.Collections.emptyList();
    private long lastBoundRtCompositeViewAddr = 0L;
    private long lastBoundRtDepthViewAddr = 0L;
    private VulkanVramCleaner.VulkanBufferCarrier sbtBufferCarrier;

    // Descriptors
    private MemorySegment descriptorPool = MemorySegment.NULL;
    private MemorySegment set0Layout = MemorySegment.NULL;
    private final MemorySegment[] set0DescriptorSets = new MemorySegment[FRAME_SLOTS];
    private MemorySegment denoiserSetLayout = MemorySegment.NULL;
    private final MemorySegment[] denoiserDescriptorSets = new MemorySegment[2];

    // Pipelines
    private MemorySegment rtPipelineLayout = MemorySegment.NULL;
    private MemorySegment rtPipeline = MemorySegment.NULL;
    private MemorySegment denoiserPipelineLayout = MemorySegment.NULL;
    private MemorySegment denoiserPipeline = MemorySegment.NULL;
    private MemorySegment pfnTraceRays = MemorySegment.NULL;

    private VulkanSBT activeSBT = null;
    private volatile int activeCompileMode = -1;
    private volatile String activeMacroSignature = "";
    private int cachedRtHandleSize = 32;
    private int cachedRtHandleAlign = 32;
    private int cachedRtBaseAlign = 64;

    private ShaderSystem() {
        java.util.Arrays.fill(set0DescriptorSets, MemorySegment.NULL);
        java.util.Arrays.fill(denoiserDescriptorSets, MemorySegment.NULL);
    }

    public synchronized void init(MemorySegment device) {
        init(device, null, MemorySegment.NULL, MemorySegment.NULL, 854, 480, false);
    }

    private static int computeScaledDimension(int baseDim, float scale) {
        if (baseDim <= 2 || scale >= 0.995f) {
            return Math.max(1, baseDim);
        }
        int scaled = Math.max(2, Math.round(baseDim * scale));
        if ((scaled & 1) != 0 && scaled < baseDim) {
            scaled++;
        }
        return Math.min(baseDim, scaled);
    }

    private MemorySegment createLinearSampler(Arena arena, int addressModeU) {
        MemorySegment samplerInfo = VkSamplerCreateInfo.allocate(arena);
        VkSamplerCreateInfo.sType(samplerInfo, Vulkan.VK_STRUCTURE_TYPE_SAMPLER_CREATE_INFO());
        VkSamplerCreateInfo.pNext(samplerInfo, MemorySegment.NULL);
        VkSamplerCreateInfo.flags(samplerInfo, 0);
        VkSamplerCreateInfo.magFilter(samplerInfo, 1 /* VK_FILTER_LINEAR */);
        VkSamplerCreateInfo.minFilter(samplerInfo, 1 /* VK_FILTER_LINEAR */);
        VkSamplerCreateInfo.mipmapMode(samplerInfo, 1 /* VK_SAMPLER_MIPMAP_MODE_LINEAR */);
        VkSamplerCreateInfo.addressModeU(samplerInfo, addressModeU);
        VkSamplerCreateInfo.addressModeV(samplerInfo, Vulkan.VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE());
        VkSamplerCreateInfo.addressModeW(samplerInfo, Vulkan.VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE());
        VkSamplerCreateInfo.mipLodBias(samplerInfo, 0.0f);
        VkSamplerCreateInfo.anisotropyEnable(samplerInfo, 0);
        VkSamplerCreateInfo.maxAnisotropy(samplerInfo, 1.0f);
        VkSamplerCreateInfo.compareEnable(samplerInfo, 0);
        VkSamplerCreateInfo.compareOp(samplerInfo, 0);
        VkSamplerCreateInfo.minLod(samplerInfo, 0.0f);
        VkSamplerCreateInfo.maxLod(samplerInfo, 13.0f);
        VkSamplerCreateInfo.borderColor(samplerInfo, 0);
        VkSamplerCreateInfo.unnormalizedCoordinates(samplerInfo, 0);

        MemorySegment pSampler = arena.allocate(Vulkan.C_POINTER);
        if (Vulkan.vkCreateSampler(device, samplerInfo, TbbVulkanCallbacks.callbacksSegment(), pSampler) == Vulkan.VK_SUCCESS()) {
            return MemorySegment.ofAddress(pSampler.get(ValueLayout.JAVA_LONG, 0));
        }
        return MemorySegment.NULL;
    }

    private static float srgbChanToLinear(float c) {
        float x = Math.max(0.0f, Math.min(1.0f, c));
        return x * (x * (x * 0.305306011f + 0.682171111f) + 0.012522878f);
    }

    private static void transitionImage(MemorySegment cmd, MemorySegment image, int oldLayout, int newLayout,
                                        int srcAccess, int dstAccess, int srcStage, int dstStage, int mipLevels, Arena arena) {
        transitionImageLayers(cmd, image, oldLayout, newLayout, srcAccess, dstAccess, srcStage, dstStage, mipLevels, 1, arena);
    }
    private MemorySegment netherSkyImage = MemorySegment.NULL;

    private long[] uploadKtx2Skybox(String resourcePath) {
        try (InputStream in = getClass().getResourceAsStream(resourcePath)) {
            if (in == null) {
                LOGGER.warn("[ShaderSystem] Skybox resource missing: {}", resourcePath);
                return null;
            }
            byte[] ktxBytes = in.readAllBytes();
            VulkanContext ctx = VulkanContext.getInstance();

            try (Arena arena = TbbArena.ofConfined();
                 var decoded = net.chiretallyn.jing_zero.vulkan.texture.Ktx2TextureLoader.load(
                         ktxBytes,
                         net.chiretallyn.jing_zero.vulkan.texture.Ktx2TextureLoader.TextureCategory.ENVIRONMENT,
                         false,
                         arena)) {
                if (decoded == null) {
                    LOGGER.error("[ShaderSystem] Ktx2TextureLoader failed for '{}'", resourcePath);
                    return null;
                }

                int pixelWidth = decoded.width();
                int pixelHeight = decoded.height();
                int levels = decoded.mipLevels();
                int vkFormat = decoded.vkFormat();
                long totalDataSize = decoded.totalDataSize();
                MemorySegment dataPtr = decoded.dataPtr();
                long[] mipOffsets = decoded.mipOffsets();

                MemorySegment vkAlloc = TbbVulkanCallbacks.callbacksSegment();
                MemorySegment imgInfo = VkImageCreateInfo.allocate(arena);
                VkImageCreateInfo.sType(imgInfo, Vulkan.VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO());
                VkImageCreateInfo.pNext(imgInfo, MemorySegment.NULL);
                VkImageCreateInfo.flags(imgInfo, 0);
                VkImageCreateInfo.imageType(imgInfo, 1 /* 2D */);
                VkImageCreateInfo.format(imgInfo, vkFormat);
                MemorySegment ext = VkImageCreateInfo.extent(imgInfo);
                VkExtent3D.width(ext, pixelWidth);
                VkExtent3D.height(ext, pixelHeight);
                VkExtent3D.depth(ext, 1);
                VkImageCreateInfo.mipLevels(imgInfo, levels);
                VkImageCreateInfo.arrayLayers(imgInfo, 1);
                VkImageCreateInfo.samples(imgInfo, 1);
                VkImageCreateInfo.tiling(imgInfo, 0 /* OPTIMAL */);
                VkImageCreateInfo.usage(imgInfo, 2 | 4 /* TRANSFER_DST | SAMPLED */);
                VkImageCreateInfo.sharingMode(imgInfo, 0);
                VkImageCreateInfo.queueFamilyIndexCount(imgInfo, 0);
                VkImageCreateInfo.pQueueFamilyIndices(imgInfo, MemorySegment.NULL);
                VkImageCreateInfo.initialLayout(imgInfo, 0);

                MemorySegment pImg = arena.allocate(Vulkan.C_POINTER);
                if (Vulkan.vkCreateImage(device, imgInfo, vkAlloc, pImg) != Vulkan.VK_SUCCESS()) return null;
                MemorySegment image = MemorySegment.ofAddress(pImg.get(ValueLayout.JAVA_LONG, 0));

                MemorySegment memReqs = VkMemoryRequirements.allocate(arena);
                Vulkan.vkGetImageMemoryRequirements(device, image, memReqs);
                long reqSize = VkMemoryRequirements.size(memReqs);
                int memType = findMemoryType(VkMemoryRequirements.memoryTypeBits(memReqs), 1 /* DEVICE_LOCAL */);

                MemorySegment allocInfo = VkMemoryAllocateInfo.allocate(arena);
                VkMemoryAllocateInfo.sType(allocInfo, Vulkan.VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO());
                VkMemoryAllocateInfo.pNext(allocInfo, MemorySegment.NULL);
                VkMemoryAllocateInfo.allocationSize(allocInfo, reqSize);
                VkMemoryAllocateInfo.memoryTypeIndex(allocInfo, memType);
                MemorySegment pMem = arena.allocate(Vulkan.C_POINTER);
                if (Vulkan.vkAllocateMemory(device, allocInfo, vkAlloc, pMem) != Vulkan.VK_SUCCESS()) return null;
                MemorySegment memory = MemorySegment.ofAddress(pMem.get(ValueLayout.JAVA_LONG, 0));
                Vulkan.vkBindImageMemory(device, image, memory, 0L);

                int[] mipWidths = new int[levels];
                int[] mipHeights = new int[levels];
                for (int m = 0; m < levels; m++) {
                    mipWidths[m] = Math.max(1, pixelWidth >> m);
                    mipHeights[m] = Math.max(1, pixelHeight >> m);
                }

                // Allocate staging buffer, DMA copy all mip levels, and release host staging immediately
                try (var staging = ctx.allocateBuffer(totalDataSize, 1 /* TRANSFER_SRC */, 2 | 4 /* HOST_VISIBLE | HOST_COHERENT */)) {
                    staging.copyFrom(dataPtr, totalDataSize);

                    ctx.submitOneShotCommand((cmd, cmdArena) -> {
                        transitionImage(cmd, image, 0, 7 /* TRANSFER_DST */, 0, 0x1000, 1 /* TOP */, 0x1000 /* TRANSFER */, levels, cmdArena);

                        MemorySegment regions = VkBufferImageCopy.allocateArray(levels, cmdArena);
                        for (int m = 0; m < levels; m++) {
                            MemorySegment r = VkBufferImageCopy.asSlice(regions, m);
                            VkBufferImageCopy.bufferOffset(r, mipOffsets[m]);
                            VkBufferImageCopy.bufferRowLength(r, 0);
                            VkBufferImageCopy.bufferImageHeight(r, 0);
                            MemorySegment sub = VkBufferImageCopy.imageSubresource(r);
                            VkImageSubresourceLayers.aspectMask(sub, 1);
                            VkImageSubresourceLayers.mipLevel(sub, m);
                            VkImageSubresourceLayers.baseArrayLayer(sub, 0);
                            VkImageSubresourceLayers.layerCount(sub, 1);
                            MemorySegment off = VkBufferImageCopy.imageOffset(r);
                            VkOffset3D.x(off, 0); VkOffset3D.y(off, 0); VkOffset3D.z(off, 0);
                            MemorySegment iExt = VkBufferImageCopy.imageExtent(r);
                            VkExtent3D.width(iExt, mipWidths[m]);
                            VkExtent3D.height(iExt, mipHeights[m]);
                            VkExtent3D.depth(iExt, 1);
                        }
                        VulkanFastCmd.cmdCopyBufferToImage(cmd.address(), staging.buffer().address(), image.address(),
                                7 /* TRANSFER_DST_OPTIMAL */, levels, regions.address());
                        int skyDstStages = (hwRtSupported ? 0x00200000 /* RT */ : 0) | 0x00000800 /* COMPUTE */ | 0x80 /* FRAG */;
                        transitionImage(cmd, image, 7, 5 /* SHADER_READ_ONLY */, 0x1000, 0x20, 0x1000, skyDstStages, levels, cmdArena);
                    });
                }

                MemorySegment viewInfo = VkImageViewCreateInfo.allocate(arena);
                VkImageViewCreateInfo.sType(viewInfo, Vulkan.VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO());
                VkImageViewCreateInfo.pNext(viewInfo, MemorySegment.NULL);
                VkImageViewCreateInfo.flags(viewInfo, 0);
                VkImageViewCreateInfo.image(viewInfo, image);
                VkImageViewCreateInfo.viewType(viewInfo, Vulkan.VK_IMAGE_VIEW_TYPE_2D());
                VkImageViewCreateInfo.format(viewInfo, vkFormat);
                MemorySegment sr = VkImageViewCreateInfo.subresourceRange(viewInfo);
                VkImageSubresourceRange.aspectMask(sr, 1);
                VkImageSubresourceRange.baseMipLevel(sr, 0);
                VkImageSubresourceRange.levelCount(sr, levels);
                VkImageSubresourceRange.baseArrayLayer(sr, 0);
                VkImageSubresourceRange.layerCount(sr, 1);

                MemorySegment pView = arena.allocate(Vulkan.C_POINTER);
                if (Vulkan.vkCreateImageView(device, viewInfo, vkAlloc, pView) != Vulkan.VK_SUCCESS()) return null;
                MemorySegment view = MemorySegment.ofAddress(pView.get(ValueLayout.JAVA_LONG, 0));

                LOGGER.info("[ShaderSystem] Loaded 4K KTX2 Environment '{}' ({}x{}, {} mips, vkFormat={}, role={}, target={}, uastcTranscoded={}).",
                        resourcePath, pixelWidth, pixelHeight, levels, vkFormat,
                        decoded.resolvedRole(), decoded.resolvedTarget(), decoded.transcodedFromUastc());
                return new long[]{image.address(), memory.address(), view.address()};
            }
        } catch (Throwable t) {
            LOGGER.warn("[ShaderSystem] Failed loading KTX2 skybox '{}': {}", resourcePath, t.getMessage());
            return null;
        }
    }

    private void initRayTracingSubsystem(VulkanDeviceSelector.PhysicalDeviceInfo physInfo) {
        try (Arena arena = TbbArena.ofConfined()) {
            // 1. Query hardware RT pipeline properties
            MemorySegment rtProps = VkPhysicalDeviceRayTracingPipelinePropertiesKHR.allocate(arena);
            VkPhysicalDeviceRayTracingPipelinePropertiesKHR.sType(rtProps, 1000347001 /* VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_RAY_TRACING_PIPELINE_PROPERTIES_KHR */);
            VkPhysicalDeviceRayTracingPipelinePropertiesKHR.pNext(rtProps, MemorySegment.NULL);

            MemorySegment props2 = VkPhysicalDeviceProperties2.allocate(arena);
            VkPhysicalDeviceProperties2.sType(props2, 1000059001 /* VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_PROPERTIES_2 */);
            VkPhysicalDeviceProperties2.pNext(props2, rtProps);
            Vulkan.vkGetPhysicalDeviceProperties2(physInfo.device(), props2);

            int handleSize = Math.max(32, VkPhysicalDeviceRayTracingPipelinePropertiesKHR.shaderGroupHandleSize(rtProps));
            int handleAlign = Math.max(32, VkPhysicalDeviceRayTracingPipelinePropertiesKHR.shaderGroupHandleAlignment(rtProps));
            int baseAlign = Math.max(64, VkPhysicalDeviceRayTracingPipelinePropertiesKHR.shaderGroupBaseAlignment(rtProps));
            this.cachedRtHandleSize = handleSize;
            this.cachedRtHandleAlign = handleAlign;
            this.cachedRtBaseAlign = baseAlign;

            // 2. Allocate & persistently map double-buffered per-slot CameraUBO & InstanceGeometrySSBO
            VulkanContext ctx = VulkanContext.getInstance();
            for (int s = 0; s < FRAME_SLOTS; s++) {
                this.cameraUboCarriers[s] = ctx.allocateBuffer(CAMERA_UBO_SIZE, 0x10 /* UNIFORM_BUFFER */, 2 | 4);
                long ssboBytes = (long) MAX_SSBO_INSTANCES * 64L;
                this.instanceSsboCarriers[s] = ctx.allocateBuffer(ssboBytes, 0x20 /* STORAGE_BUFFER */, 2 | 4);

                this.mappedCameraUbo[s] = cameraUboCarriers[s].mapPersistent(device, CAMERA_UBO_SIZE, arena);
                this.mappedInstanceSsbo[s] = instanceSsboCarriers[s].mapPersistent(device, ssboBytes, arena);
                this.lastBoundTlasAddr[s] = 0L;
            }

            // 3. Allocate G-Buffer Images
            allocateGBuffers();

            // 4. Create Set 0 Layout (bindings 0..8 matching common.glsl) & Denoiser Layout (bindings 0..4)
            createDescriptorLayoutsAndPool(arena);

            // 5. Create RT Pipeline + SBT
            this.activeCompileMode = net.chiretallyn.jing_zero.ui.video.JZVideoConfig.getInstance().shaderCompileType;
            this.activeMacroSignature = JingZeroShaderSources.getActiveMacroSignature();
            if (this.activeCompileMode == 1) {
                net.chiretallyn.jing_zero.terrain.DIBSS_Culler.compileComputeShaderIfJit(true);
            }
            createRtPipelineAndSbt(handleSize, handleAlign, baseAlign, arena);

            // 6. Create Denoiser, Navier-Stokes Fluid, Post-Effects, Compute PT & iGPU Hybrid RayQuery Pipelines
            createDenoiserPipeline(arena);
            createFluidPipeline(arena);
            createPostEffectsPipeline(arena);
            createComputePtPipeline(arena);
            createIgpuHybridPipeline(arena);

            // 7. Update static descriptors
            updateStaticDescriptors(arena);

            this.pfnTraceRays = Vulkan.vkGetDeviceProcAddr(device, arena.allocateFrom("vkCmdTraceRaysKHR"));
            this.rtReady = !rtPipeline.equals(MemorySegment.NULL) && activeSBT != null && !pfnTraceRays.equals(MemorySegment.NULL);
            this.computePtReady = !computePtPipeline.equals(MemorySegment.NULL) && !computePtPipelineLayout.equals(MemorySegment.NULL);
            this.igpuHybridReady = !igpuHybridPipeline.equals(MemorySegment.NULL) && !computePtPipelineLayout.equals(MemorySegment.NULL);
            LOGGER.info("[ShaderSystem] Hardware Ray Tracing Pipeline ready={}, ComputePT ready={}, iGPU-HybridRQ ready={} (HandleSize={}, Align={}, Base={}, shaderMode={}).",
                    rtReady, computePtReady, igpuHybridReady, handleSize, handleAlign, baseAlign, activeCompileMode == 1 ? "JIT" : "SPV");
        } catch (Throwable t) {
            LOGGER.error("[ShaderSystem] Failed initializing Hardware RT subsystem:", t);
            this.rtReady = false;
        }
    }

    private boolean ensureVklDummy3dTexture() {
        if (!vklDummy3dView.equals(MemorySegment.NULL)) {
            return false;
        }
        try (Arena arena = TbbArena.ofConfined()) {
            MemorySegment vkAlloc = TbbVulkanCallbacks.callbacksSegment();
            MemorySegment imgInfo = VkImageCreateInfo.allocate(arena);
            imgInfo.fill((byte) 0);
            VkImageCreateInfo.sType(imgInfo, Vulkan.VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO());
            VkImageCreateInfo.imageType(imgInfo, 2 /* VK_IMAGE_TYPE_3D */);
            VkImageCreateInfo.format(imgInfo, 37 /* VK_FORMAT_R8G8B8A8_UNORM */);
            MemorySegment ext = VkImageCreateInfo.extent(imgInfo);
            VkExtent3D.width(ext, 1);
            VkExtent3D.height(ext, 1);
            VkExtent3D.depth(ext, 1);
            VkImageCreateInfo.mipLevels(imgInfo, 1);
            VkImageCreateInfo.arrayLayers(imgInfo, 1);
            VkImageCreateInfo.samples(imgInfo, 1);
            VkImageCreateInfo.tiling(imgInfo, 0 /* OPTIMAL */);
            VkImageCreateInfo.usage(imgInfo, 4 /* SAMPLED */ | 2 /* TRANSFER_DST */);
            VkImageCreateInfo.sharingMode(imgInfo, 0);
            VkImageCreateInfo.initialLayout(imgInfo, 0);
            MemorySegment pImg = arena.allocate(Vulkan.C_POINTER);
            if (Vulkan.vkCreateImage(device, imgInfo, vkAlloc, pImg) != Vulkan.VK_SUCCESS()) {
                return false;
            }
            MemorySegment img = MemorySegment.ofAddress(pImg.get(ValueLayout.JAVA_LONG, 0));

            MemorySegment memReqs = VkMemoryRequirements.allocate(arena);
            Vulkan.vkGetImageMemoryRequirements(device, img, memReqs);
            int memType = findMemoryType(VkMemoryRequirements.memoryTypeBits(memReqs), 1 /* DEVICE_LOCAL */);
            if (memType < 0) {
                Vulkan.vkDestroyImage(device, img, vkAlloc);
                return false;
            }
            MemorySegment allocInfo = VkMemoryAllocateInfo.allocate(arena);
            allocInfo.fill((byte) 0);
            VkMemoryAllocateInfo.sType(allocInfo, Vulkan.VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO());
            VkMemoryAllocateInfo.allocationSize(allocInfo, VkMemoryRequirements.size(memReqs));
            VkMemoryAllocateInfo.memoryTypeIndex(allocInfo, memType);
            MemorySegment pMem = arena.allocate(Vulkan.C_POINTER);
            if (Vulkan.vkAllocateMemory(device, allocInfo, vkAlloc, pMem) != Vulkan.VK_SUCCESS()) {
                Vulkan.vkDestroyImage(device, img, vkAlloc);
                return false;
            }
            MemorySegment mem = MemorySegment.ofAddress(pMem.get(ValueLayout.JAVA_LONG, 0));
            Vulkan.vkBindImageMemory(device, img, mem, 0L);

            MemorySegment viewInfo = VkImageViewCreateInfo.allocate(arena);
            viewInfo.fill((byte) 0);
            VkImageViewCreateInfo.sType(viewInfo, Vulkan.VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO());
            VkImageViewCreateInfo.image(viewInfo, img);
            VkImageViewCreateInfo.viewType(viewInfo, 2 /* VK_IMAGE_VIEW_TYPE_3D */);
            VkImageViewCreateInfo.format(viewInfo, 37 /* VK_FORMAT_R8G8B8A8_UNORM */);
            MemorySegment sr = VkImageViewCreateInfo.subresourceRange(viewInfo);
            VkImageSubresourceRange.aspectMask(sr, 1);
            VkImageSubresourceRange.levelCount(sr, 1);
            VkImageSubresourceRange.layerCount(sr, 1);
            MemorySegment pView = arena.allocate(Vulkan.C_POINTER);
            if (Vulkan.vkCreateImageView(device, viewInfo, vkAlloc, pView) != Vulkan.VK_SUCCESS()) {
                Vulkan.vkDestroyImage(device, img, vkAlloc);
                Vulkan.vkFreeMemory(device, mem, vkAlloc);
                return false;
            }
            this.vklDummy3dImage = img;
            this.vklDummy3dMemory = mem;
            this.vklDummy3dView = MemorySegment.ofAddress(pView.get(ValueLayout.JAVA_LONG, 0));
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean classifyBlockLightColor(net.minecraft.world.level.block.Block blk, int emit, float[] out5) {
        String key = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(blk).getPath();
        float radius = 6.0f + emit * 0.65f;
        float power = 0.65f + emit * 0.24f;
        if (key.contains("soul_")) {
            out5[0] = radius;
            out5[1] = 0.14f;
            out5[2] = 0.86f;
            out5[3] = 1.00f;
            out5[4] = power * 1.15f;
            return true;
        }
        if (key.contains("redstone_torch") || key.contains("redstone_lamp") || key.contains("redstone_ore")) {
            out5[0] = radius * 0.90f;
            out5[1] = 1.00f;
            out5[2] = 0.12f;
            out5[3] = 0.06f;
            out5[4] = power * 1.15f;
            return true;
        }
        if (key.contains("beacon")) {
            // Pure high-CRI neutral white so surrounding stained glass (purple/red/gold/etc.) projects true vivid color!
            out5[0] = radius * 1.55f;
            out5[1] = 0.96f;
            out5[2] = 0.98f;
            out5[3] = 1.00f;
            out5[4] = power * 1.65f;
            return true;
        }
        if (key.contains("sea_lantern") || key.contains("conduit")) {
            // Luminous pearl-cyan white with balanced red spectrum so purple/red/amber stained glass transmits vivid hues
            out5[0] = radius * 1.40f;
            out5[1] = 0.76f;
            out5[2] = 0.96f;
            out5[3] = 1.00f;
            out5[4] = power * 1.45f;
            return true;
        }
        if (key.contains("amethyst") || key.contains("crying_obsidian") || key.contains("respawn_anchor") || key.contains("nether_portal")) {
            out5[0] = radius;
            out5[1] = 0.72f;
            out5[2] = 0.20f;
            out5[3] = 1.00f;
            out5[4] = power * 1.20f;
            return true;
        }
        if (key.contains("end_rod")) {
            out5[0] = radius;
            out5[1] = 0.88f;
            out5[2] = 0.80f;
            out5[3] = 1.00f;
            out5[4] = power;
            return true;
        }
        if (key.contains("verdant_froglight")) {
            out5[0] = radius;
            out5[1] = 0.38f;
            out5[2] = 1.00f;
            out5[3] = 0.44f;
            out5[4] = power * 1.10f;
            return true;
        }
        if (key.contains("pearlescent_froglight")) {
            out5[0] = radius;
            out5[1] = 1.00f;
            out5[2] = 0.62f;
            out5[3] = 0.92f;
            out5[4] = power * 1.10f;
            return true;
        }
        if (key.contains("lava") || key.contains("magma")) {
            out5[0] = radius * 1.10f;
            out5[1] = 1.00f;
            out5[2] = 0.28f;
            out5[3] = 0.04f;
            out5[4] = power * 1.25f;
            return true;
        }
        if (key.contains("glow_lichen") || key.contains("sculk_catalyst")) {
            out5[0] = radius * 0.75f;
            out5[1] = 0.22f;
            out5[2] = 0.82f;
            out5[3] = 0.68f;
            out5[4] = power * 0.85f;
            return true;
        }
        if (key.contains("torch") || key.contains("lantern") || key.contains("glowstone") || key.contains("shroomlight")
                || key.contains("campfire") || key.contains("jack_o_lantern") || key.contains("ochre_froglight")
                || key.contains("fire") || key.contains("candle") || key.contains("furnace") || key.contains("smoker")
                || key.contains("copper_bulb")) {
            out5[0] = radius * 1.15f;
            out5[1] = 1.00f;
            out5[2] = 0.68f;
            out5[3] = 0.28f;
            out5[4] = power * 1.15f;
            return true;
        }
        // Generic modded emissive fallback (warm neutral ivory)
        out5[0] = radius * 0.85f;
        out5[1] = 0.96f;
        out5[2] = 0.86f;
        out5[3] = 0.68f;
        out5[4] = power * 0.90f;
        return true;
    }

    public synchronized void init(MemorySegment device,
                                  VulkanDeviceSelector.PhysicalDeviceInfo physInfo,
                                  MemorySegment graphicsQueue,
                                  MemorySegment commandPool,
                                  int width,
                                  int height,
                                  boolean rayTracingEnabled) {
        if (initialized || device == null || device.equals(MemorySegment.NULL)) {
            return;
        }
        this.device = device;
        this.displayWidth = Math.max(1, width);
        this.displayHeight = Math.max(1, height);
        this.width = computeScaledDimension(this.displayWidth, this.cfgRtRenderScale);
        this.height = computeScaledDimension(this.displayHeight, this.cfgRtRenderScale);
        this.appliedRtRenderScale = this.cfgRtRenderScale;

        try {
            this.hwRtSupported = rayTracingEnabled;
            this.integratedGpuHost = (physInfo != null && physInfo.type() == 1 /* VK_PHYSICAL_DEVICE_TYPE_INTEGRATED_GPU */);
            LOGGER.info("[ShaderSystem] Initializing Vulkan 1.4 KTX2 Skybox, HWRT & Non-RT Compute PT Pipeline (HWRT={}, iGPU={})...",
                    rayTracingEnabled, integratedGpuHost);

            VulkanPbrMaterialManager.getInstance().init(device);
            initSkyboxes();

            if (rayTracingEnabled && physInfo != null) {
                initRayTracingSubsystem(physInfo);
            } else if (physInfo != null) {
                // Non-RT GPU path (GTX 10/16, RX 500/5000, Intel Xe iGPU):
                // Initializes Clean-Room SEUS-Style HRR Compute Path Tracing + A-SVGF Denoiser + Post without RT cores!
                initComputePtOnlySubsystem(physInfo);
            }

            initialized = true;
            net.chiretallyn.jing_zero.ui.video.JZVideoConfig.getInstance().applyToEngine();
            NativeAPIEventHandler.info(NativeAPIEventHandler.NativeAPI.VULKAN,
                    "Vulkan 1.4 Shader System & KTX2 Skyboxes armed (HWRT=" + rtReady + ", ComputePT=" + computePtReady + ").");
        } catch (Throwable t) {
            LOGGER.error("[ShaderSystem] Failed initializing ShaderSystem:", t);
            NativeAPIEventHandler.error(NativeAPIEventHandler.NativeAPI.VULKAN,
                    "ShaderSystem initialization error", t);
        }
    }

    public void applyRenderScale(float renderScale) {
        this.cfgRtRenderScale = Math.max(0.35f, Math.min(1.0f, renderScale));
    }

    public void setXessConfig(boolean enabled, int mode) {
        this.cfgXessEnabled = enabled;
        this.cfgXessMode = mode;
    }

    public void setDlssConfig(boolean enabled, int mode) {
        this.cfgDlssEnabled = enabled;
        this.cfgDlssMode = mode;
    }

    public void setStreamlinePostConfig(boolean nisEnabled, boolean deepDvcEnabled) {
        this.cfgStreamlineNisEnabled = nisEnabled;
        this.cfgDeepDvcEnabled = deepDvcEnabled;
    }

    public boolean isDeepDvcEnabled() {
        return cfgDeepDvcEnabled;
    }

    public int getFrameCounter() {
        return frameCounter;
    }

    private volatile float lastActiveCamX = 0.0f;
    private volatile float lastActiveCamY = 64.0f;
    private volatile float lastActiveCamZ = 0.0f;
    private volatile boolean hasActiveWorldCam = false;

    public boolean hasActiveWorldCam() {
        return hasActiveWorldCam;
    }

    public float getActiveCamX() {
        return lastActiveCamX;
    }

    public float getActiveCamY() {
        return lastActiveCamY;
    }

    public float getActiveCamZ() {
        return lastActiveCamZ;
    }

    public void setSoftwareComputePtMode(boolean enabled) {
        this.cfgSoftwareComputePtMode = enabled;
    }

    public int getShaderCategory() {
        return cfgShaderCategory;
    }

    public void setShaderCategory(int category) {
        int clamped = Math.max(0, Math.min(2, category));
        if (this.cfgShaderCategory != clamped) {
            this.cfgShaderCategory = clamped;
            this.historyNeedsSeed = true;
        }
    }

    public boolean isComputePtReady() {
        return computePtReady;
    }

    public boolean isIgpuHybridRayQueryReady() {
        return igpuHybridReady;
    }

    /**
     * Returns {@code true} when the dedicated modular iGPU Hybrid (Raster G-Buffer + {@code GL_EXT_ray_query} + Subgroup)
     * shader ({@code shaders/vulkan/igpu/01_igpu_hybrid_rayquery.comp}) should run instead of full HWRT SBT trace:
     * active on integrated GPUs (Intel Xe / AMD RDNA iGPU) with XeSS active or when explicitly requested via
     * {@code -Djz.preferIgpuHybridShader=true}.
     */
    public boolean isIgpuHybridRayQueryPreferred() {
        if (!igpuHybridReady || cfgShaderCategory != 0 || cfgRayTracingDevice == 2) {
            return false;
        }
        return Boolean.getBoolean("jz.preferIgpuHybridShader") || (integratedGpuHost && (cfgXessEnabled || !rtReady));
    }

    public boolean isFastRasterizationMode() {
        return cfgShaderCategory == 2;
    }

    /**
     * Returns {@code true} when Software / Compute Path Tracing ({@code 01_compute_pathtrace.comp})
     * should execute instead of HWRT {@code vkCmdTraceRaysKHR}: either {@code shaderCategory == 1}
     * OR {@code rayTracingDevice == 2} (CPU-Weighted + Embree 4) while not in Fast Rasterization mode.
     */
    public boolean isComputePtActiveMode() {
        return cfgShaderCategory != 2 && (cfgShaderCategory == 1 || cfgRayTracingDevice == 2) && computePtReady;
    }

    /**
     * Returns {@code true} when a full-screen world HDR composite pipeline (Mode 0 HWRT OR Mode 1 Compute PT)
     * owns primary 3D rendering, and {@code false} for Mode 2 (Fast Meshlet Rasterization) so
     * {@code VertexBufferMixin} and {@code VulkanDrawBridge} render forward meshlet terrain, sky &amp; entities directly.
     */
    public boolean isWorldCompositePipelineActive() {
        if (cfgShaderCategory == 2) {
            return false;
        }
        if (isComputePtActiveMode()) {
            return true;
        }
        return rtReady && net.chiretallyn.jing_zero.vulkan.VulkanContext.getInstance().isRayTracingEnabled();
    }

    public int getRtRenderWidth() {
        return width;
    }

    public int getRtRenderHeight() {
        return height;
    }

    public int getCfgRgssMode() {
        return cfgRgssMode;
    }

    public int getCfgMaxBounces() {
        return cfgMaxBounces;
    }

    public boolean isShadowsEnabled() {
        return cfgEnableShadows;
    }

    public int getCfgDenoiserPasses() {
        return cfgDenoiserPasses;
    }

    public float getCfgRtRenderScale() {
        return cfgRtRenderScale;
    }

    private void allocateGBuffers() {
        VulkanContext ctx = VulkanContext.getInstance();
        int storageSampled = 8 | 4 | 1 | 2; // STORAGE | SAMPLED | TRANSFER_SRC | TRANSFER_DST
        // Full 1x1 HDR mip pyramid so optical auto-exposure meters true full-frame luminance (maxMip = 1x1)
        // AND foveal center luminance (maxMip - 3 ~ 8x8) cleanly at any resolution (1080p -> 11 mips, 4K -> 13 mips)
        int maxDim = Math.max(1, Math.max(width, height));
        this.denoisedMipLevels = Math.max(1, Math.min(13, 32 - Integer.numberOfLeadingZeros(maxDim)));

        imgRadiance        = ctx.createImageCarrier(width, height, 97 /* R16G16B16A16_SFLOAT */, storageSampled, 1);
        imgNormalDepth     = ctx.createImageCarrier(width, height, 97 /* R16G16B16A16_SFLOAT */, storageSampled, 1);
        imgPrevNormalDepth = ctx.createImageCarrier(width, height, 97 /* R16G16B16A16_SFLOAT */, storageSampled, 1);
        // Full-screen Streamline/DLSS interop targets use dedicated offset-0 VRAM for optimal NVIDIA DCC & sl::Resource safety
        imgMotionVector = ctx.createDedicatedImageCarrier(width, height, 83 /* R16G16_SFLOAT */, storageSampled, 1, 1);
        imgAlbedoRoughness = ctx.createImageCarrier(width, height, 37 /* R8G8B8A8_UNORM */, storageSampled, 1);
        imgDenoised = ctx.createDedicatedImageCarrier(width, height, 97 /* R16G16B16A16_SFLOAT */, storageSampled, 1, denoisedMipLevels);
        imgHistory         = ctx.createImageCarrier(width, height, 97 /* R16G16B16A16_SFLOAT */, storageSampled, 1);
        imgFastHistory     = ctx.createImageCarrier(width, height, 97 /* R16G16B16A16_SFLOAT */, storageSampled, 1);
        imgReactiveMask = ctx.createDedicatedImageCarrier(width, height, 9  /* R8_UNORM */, storageSampled, 1, 1);
        imgCurrentSpecular = ctx.createImageCarrier(width, height, 97 /* R16G16B16A16_SFLOAT */, storageSampled, 1);
        imgHistorySpecular = ctx.createImageCarrier(width, height, 97 /* R16G16B16A16_SFLOAT */, storageSampled, 1);
        imgDlssDiffuseAlbedo = ctx.createDedicatedImageCarrier(width, height, 97 /* R16G16B16A16_SFLOAT */, storageSampled, 1, 1);
        imgDlssSpecularAlbedo = ctx.createDedicatedImageCarrier(width, height, 97 /* R16G16B16A16_SFLOAT */, storageSampled, 1, 1);
        imgDlssNormalRoughness = ctx.createDedicatedImageCarrier(width, height, 97 /* R16G16B16A16_SFLOAT */, storageSampled, 1, 1);
        imgDlssSpecHitDist = ctx.createDedicatedImageCarrier(width, height, 100 /* R32_SFLOAT */, storageSampled, 1, 1);
        imgHwrtDepth = ctx.createDedicatedImageCarrier(width, height, 100 /* R32_SFLOAT */, storageSampled, 1, 1);
        imgXessOutput = (displayWidth > 0 && displayHeight > 0)
                ? ctx.createDedicatedImageCarrier(displayWidth, displayHeight, 97 /* R16G16B16A16_SFLOAT */, storageSampled, 1, 1)
                : null;
        imgRestirReservoirA = ctx.createImageCarrier(width, height, 107 /* R32G32B32A32_UINT */, storageSampled, 1);
        imgRestirReservoirB = ctx.createImageCarrier(width, height, 107 /* R32G32B32A32_UINT */, storageSampled, 1);
        boolean createdBrickCache = false;
        if (irradianceBrickCacheCarrier == null) {
            irradianceBrickCacheCarrier = ctx.allocateBuffer(
                    IRRADIANCE_BRICK_CACHE_BYTES,
                    0x20 /* STORAGE_BUFFER */ | 0x02 /* TRANSFER_DST */,
                    1 /* DEVICE_LOCAL */);
            createdBrickCache = (irradianceBrickCacheCarrier != null);
        }
        boolean createdGbufDummy = false;
        if (gbufDummyBlack == null) {
            gbufDummyBlack = ctx.createImageCarrier(1, 1, 97 /* R16G16B16A16_SFLOAT */, 4 /* SAMPLED */ | 2 /* TRANSFER_DST */, 1);
            createdGbufDummy = (gbufDummyBlack != null);
        }
        boolean createdSunShadowDummy = false;
        if (sunShadowDummyDepth == null) {
            sunShadowDummyDepth = ctx.createImageCarrier(1, 1, 126 /* D32_SFLOAT */, 32 /* DEPTH_STENCIL_ATTACHMENT */ | 4 /* SAMPLED */, 1);
            createdSunShadowDummy = (sunShadowDummyDepth != null);
        }
        if (sunShadowDummySampler.equals(MemorySegment.NULL)) {
            try (Arena sampArena = TbbArena.ofConfined()) {
                MemorySegment sInfo = VkSamplerCreateInfo.allocate(sampArena);
                sInfo.fill((byte) 0);
                VkSamplerCreateInfo.sType(sInfo, Vulkan.VK_STRUCTURE_TYPE_SAMPLER_CREATE_INFO());
                VkSamplerCreateInfo.magFilter(sInfo, 1 /* LINEAR */);
                VkSamplerCreateInfo.minFilter(sInfo, 1 /* LINEAR */);
                VkSamplerCreateInfo.mipmapMode(sInfo, 0 /* NEAREST */);
                VkSamplerCreateInfo.addressModeU(sInfo, 3 /* CLAMP_TO_BORDER */);
                VkSamplerCreateInfo.addressModeV(sInfo, 3);
                VkSamplerCreateInfo.addressModeW(sInfo, 3);
                VkSamplerCreateInfo.borderColor(sInfo, 2 /* FLOAT_OPAQUE_WHITE */);
                VkSamplerCreateInfo.compareEnable(sInfo, 1);
                VkSamplerCreateInfo.compareOp(sInfo, 3 /* LESS_OR_EQUAL */);
                VkSamplerCreateInfo.maxAnisotropy(sInfo, 1.0f);
                MemorySegment pSamp = sampArena.allocate(Vulkan.C_POINTER);
                if (Vulkan.vkCreateSampler(device, sInfo, TbbVulkanCallbacks.callbacksSegment(), pSamp) == Vulkan.VK_SUCCESS()) {
                    sunShadowDummySampler = MemorySegment.ofAddress(pSamp.get(ValueLayout.JAVA_LONG, 0));
                }
            }
        }
        net.chiretallyn.jing_zero.terrain.OpenVklAtmosphereEngine.getInstance().ensureInitialized(ctx);
        boolean createdVklDummy3d = ensureVklDummy3dTexture();
        if (imgFluidSimA == null) {
            imgFluidSimA = ctx.createImageCarrier(FLUID_GRID_SIZE, FLUID_GRID_SIZE, 97 /* R16G16B16A16_SFLOAT */, storageSampled, 1);
        }
        if (imgFluidSimB == null) {
            imgFluidSimB = ctx.createImageCarrier(FLUID_GRID_SIZE, FLUID_GRID_SIZE, 97 /* R16G16B16A16_SFLOAT */, storageSampled, 1);
        }
        if (fluidSampler.equals(MemorySegment.NULL)) {
            try (Arena sampArena = TbbArena.ofConfined()) {
                fluidSampler = createLinearSampler(sampArena, 2 /* VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE */);
            }
        }

        try (Arena viewArena = TbbArena.ofConfined()) {
            MemorySegment viewInfo = VkImageViewCreateInfo.allocate(viewArena);
            VkImageViewCreateInfo.sType(viewInfo, Vulkan.VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO());
            VkImageViewCreateInfo.pNext(viewInfo, MemorySegment.NULL);
            VkImageViewCreateInfo.flags(viewInfo, 0);
            VkImageViewCreateInfo.image(viewInfo, imgDenoised.image());
            VkImageViewCreateInfo.viewType(viewInfo, Vulkan.VK_IMAGE_VIEW_TYPE_2D());
            VkImageViewCreateInfo.format(viewInfo, 97 /* R16G16B16A16_SFLOAT */);
            MemorySegment range = VkImageViewCreateInfo.subresourceRange(viewInfo);
            VkImageSubresourceRange.aspectMask(range, Vulkan.VK_IMAGE_ASPECT_COLOR_BIT());
            VkImageSubresourceRange.baseMipLevel(range, 0);
            VkImageSubresourceRange.levelCount(range, denoisedMipLevels);
            VkImageSubresourceRange.baseArrayLayer(range, 0);
            VkImageSubresourceRange.layerCount(range, 1);
            MemorySegment pView = viewArena.allocate(Vulkan.C_POINTER);
            if (Vulkan.vkCreateImageView(device, viewInfo, TbbVulkanCallbacks.callbacksSegment(), pView) == Vulkan.VK_SUCCESS()) {
                this.imgDenoisedSampledView = MemorySegment.ofAddress(pView.get(ValueLayout.JAVA_LONG, 0));
            } else {
                this.imgDenoisedSampledView = imgDenoised.imageView();
            }
            // Dedicated mip-0-only view for STORAGE_IMAGE / DeepDVC / DLSS / XeSS writes so mips 1..N-1 stay SHADER_READ_ONLY
            VkImageSubresourceRange.levelCount(range, 1);
            if (Vulkan.vkCreateImageView(device, viewInfo, TbbVulkanCallbacks.callbacksSegment(), pView) == Vulkan.VK_SUCCESS()) {
                this.imgDenoisedMip0View = MemorySegment.ofAddress(pView.get(ValueLayout.JAVA_LONG, 0));
            } else {
                this.imgDenoisedMip0View = imgDenoised.imageView();
            }
        }

        final boolean zeroBrick = createdBrickCache;
        final boolean initDummy = createdGbufDummy;
        final boolean initSunShadowDummy = createdSunShadowDummy;
        final boolean initVklDummy3d = createdVklDummy3d;
        final boolean rtStagesAvail = this.hwRtSupported;
        ctx.submitOneShotCommand((cmd, cmdArena) -> {
            int shaderRwAccess = Vulkan.VK_ACCESS_SHADER_READ_BIT() | Vulkan.VK_ACCESS_SHADER_WRITE_BIT();
            int rtComputeStage = (rtStagesAvail ? Vulkan.VK_PIPELINE_STAGE_RAY_TRACING_SHADER_BIT_KHR() : 0)
                    | Vulkan.VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT();
            if (initVklDummy3d && !vklDummy3dImage.equals(MemorySegment.NULL)) {
                transitionImage(cmd, vklDummy3dImage, 0, 5 /* SHADER_READ_ONLY */, 0,
                        Vulkan.VK_ACCESS_SHADER_READ_BIT(), Vulkan.VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT(), rtComputeStage, 1, cmdArena);
            }
            if (initSunShadowDummy && sunShadowDummyDepth != null) {
                MemorySegment dBar = VkImageMemoryBarrier.allocate(cmdArena);
                net.chiretallyn.jing_zero.vulkan.VulkanBatchCallScheduler.writeImageBarrier(
                        dBar, 0, sunShadowDummyDepth.image().address(),
                        0 /* UNDEFINED */, 5 /* SHADER_READ_ONLY_OPTIMAL */,
                        0, Vulkan.VK_ACCESS_SHADER_READ_BIT(),
                        2 /* DEPTH_BIT */, 0, 1, 0, 1);
                VulkanFastCmd.cmdPipelineBarrier(cmd.address(),
                        Vulkan.VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT(),
                        rtComputeStage,
                        0, 0, 0L, 0, 0L, 1, dBar.address());
            }
            transitionImage(cmd, imgHistory.image(), 0, 1 /* GENERAL */, 0, shaderRwAccess, 1, rtComputeStage, 1, cmdArena);
            transitionImage(cmd, imgFastHistory.image(), 0, 1 /* GENERAL */, 0, shaderRwAccess, 1, rtComputeStage, 1, cmdArena);
            transitionImage(cmd, imgReactiveMask.image(), 0, 1 /* GENERAL */, 0, shaderRwAccess, 1, rtComputeStage, 1, cmdArena);
            transitionImage(cmd, imgCurrentSpecular.image(), 0, 1 /* GENERAL */, 0, shaderRwAccess, 1, rtComputeStage, 1, cmdArena);
            transitionImage(cmd, imgHistorySpecular.image(), 0, 1 /* GENERAL */, 0, shaderRwAccess, 1, rtComputeStage, 1, cmdArena);
            transitionImage(cmd, imgDlssDiffuseAlbedo.image(), 0, 1 /* GENERAL */, 0, shaderRwAccess, 1, rtComputeStage, 1, cmdArena);
            transitionImage(cmd, imgDlssSpecularAlbedo.image(), 0, 1 /* GENERAL */, 0, shaderRwAccess, 1, rtComputeStage, 1, cmdArena);
            transitionImage(cmd, imgDlssNormalRoughness.image(), 0, 1 /* GENERAL */, 0, shaderRwAccess, 1, rtComputeStage, 1, cmdArena);
            transitionImage(cmd, imgDlssSpecHitDist.image(), 0, 1 /* GENERAL */, 0, shaderRwAccess, 1, rtComputeStage, 1, cmdArena);
            transitionImage(cmd, imgPrevNormalDepth.image(), 0, 1 /* GENERAL */, 0, shaderRwAccess, 1, rtComputeStage, 1, cmdArena);
            transitionImage(cmd, imgHwrtDepth.image(), 0, 5 /* SHADER_READ_ONLY */, 0, 0x20, 1, 0x80, 1, cmdArena);
            transitionImage(cmd, imgRestirReservoirA.image(), 0, 1 /* GENERAL */, 0, shaderRwAccess, 1, rtComputeStage, 1, cmdArena);
            transitionImage(cmd, imgRestirReservoirB.image(), 0, 1 /* GENERAL */, 0, shaderRwAccess, 1, rtComputeStage, 1, cmdArena);
            transitionImage(cmd, imgDenoised.image(), 0, 5 /* SHADER_READ_ONLY */, 0, 0x20, 1, 0x80, denoisedMipLevels, cmdArena);
            transitionImage(cmd, imgFluidSimA.image(), 0, 1 /* GENERAL */, 0, shaderRwAccess, 1, rtComputeStage, 1, cmdArena);
            transitionImage(cmd, imgFluidSimB.image(), 0, 1 /* GENERAL */, 0, shaderRwAccess, 1, rtComputeStage, 1, cmdArena);
            if (initDummy && gbufDummyBlack != null) {
                transitionImage(cmd, gbufDummyBlack.image(), 0, 5 /* SHADER_READ_ONLY */, 0, 0x20, 1, rtComputeStage, 1, cmdArena);
            }
            if (zeroBrick && irradianceBrickCacheCarrier != null) {
                Vulkan.vkCmdFillBuffer(cmd, irradianceBrickCacheCarrier.buffer(), 0L, IRRADIANCE_BRICK_CACHE_BYTES, 0);
                MemorySegment bBar = VkMemoryBarrier.allocate(cmdArena);
                VkMemoryBarrier.sType(bBar, Vulkan.VK_STRUCTURE_TYPE_MEMORY_BARRIER());
                VkMemoryBarrier.pNext(bBar, MemorySegment.NULL);
                VkMemoryBarrier.srcAccessMask(bBar, Vulkan.VK_ACCESS_TRANSFER_WRITE_BIT());
                VkMemoryBarrier.dstAccessMask(bBar, shaderRwAccess);
                VulkanFastCmd.cmdPipelineBarrier(cmd.address(),
                        Vulkan.VK_PIPELINE_STAGE_TRANSFER_BIT(), rtComputeStage,
                        0, 1, bBar.address(), 0, 0L, 0, 0L);
            }
        });

        MemorySegment screenClampSampler = !moonSampler.equals(MemorySegment.NULL) ? moonSampler : skySampler;
        MemorySegment compositeView = !imgDenoisedSampledView.equals(MemorySegment.NULL) ? imgDenoisedSampledView : imgDenoised.imageView();
        MemorySegment finalCompositeView = (this.lastUpscalerRan && imgXessOutput != null)
                ? imgXessOutput.imageView()
                : compositeView;
        long compAddr = finalCompositeView.address();
        long depthAddr = imgHwrtDepth.imageView().address();
        if (lastBoundRtCompositeViewAddr != compAddr || lastBoundRtDepthViewAddr != depthAddr) {
            VulkanTextureManager.getInstance().bindRtCompositeView(finalCompositeView, screenClampSampler, imgHwrtDepth.imageView());
            lastBoundRtCompositeViewAddr = compAddr;
            lastBoundRtDepthViewAddr = depthAddr;
        }
        this.historyNeedsSeed = true;
    }

    private void initComputePtOnlySubsystem(VulkanDeviceSelector.PhysicalDeviceInfo physInfo) {
        try (Arena arena = TbbArena.ofConfined()) {
            VulkanContext ctx = VulkanContext.getInstance();
            for (int s = 0; s < FRAME_SLOTS; s++) {
                this.cameraUboCarriers[s] = ctx.allocateBuffer(CAMERA_UBO_SIZE, 0x10 /* UNIFORM_BUFFER */, 2 | 4);
                long ssboBytes = (long) Math.max(64, MAX_SSBO_INSTANCES) * 64L;
                this.instanceSsboCarriers[s] = ctx.allocateBuffer(ssboBytes, 0x20 /* STORAGE_BUFFER */, 2 | 4);
                this.mappedCameraUbo[s] = cameraUboCarriers[s].mapPersistent(device, CAMERA_UBO_SIZE, arena);
                this.mappedInstanceSsbo[s] = instanceSsboCarriers[s].mapPersistent(device, ssboBytes, arena);
                this.lastBoundTlasAddr[s] = 0L;
            }
            allocateGBuffers();
            createDescriptorLayoutsAndPool(arena, false);
            this.activeCompileMode = net.chiretallyn.jing_zero.ui.video.JZVideoConfig.getInstance().shaderCompileType;
            this.activeMacroSignature = JingZeroShaderSources.getActiveMacroSignature();
            createDenoiserPipeline(arena);
            createFluidPipeline(arena);
            createPostEffectsPipeline(arena);
            createComputePtPipeline(arena);
            updateStaticDescriptors(arena);
            this.rtReady = false;
            this.computePtReady = !computePtPipeline.equals(MemorySegment.NULL) && !computePtPipelineLayout.equals(MemorySegment.NULL);
            LOGGER.info("[ShaderSystem] Non-RT GPU Clean-Room SEUS-Style HRR Compute Path Tracing armed (computePtReady={}, device={}).",
                    computePtReady, physInfo.name());
        } catch (Throwable t) {
            LOGGER.warn("[ShaderSystem] Non-RT Compute Path Tracing subsystem skipped: {}", t.getMessage());
            this.computePtReady = false;
        }
    }

    private void createDescriptorLayoutsAndPool(Arena arena) {
        createDescriptorLayoutsAndPool(arena, true);
    }
    private MemorySegment netherSkyMemory = MemorySegment.NULL;

    private void createRtPipelineAndSbt(int handleSize, int handleAlign, int baseAlign, Arena arena) {
        MemorySegment vkAlloc = TbbVulkanCallbacks.callbacksSegment();
        MemorySegment set1Layout = VulkanPbrMaterialManager.getInstance().getSet1DescriptorSetLayout();
        MemorySegment pLayouts = arena.allocateFrom(ValueLayout.JAVA_LONG, set0Layout.address(), set1Layout.address());

        MemorySegment pushRange = VkPushConstantRange.allocate(arena);
        VkPushConstantRange.stageFlags(pushRange, 0x00000100 | 0x00000200 | 0x00000400 | 0x00000800);
        VkPushConstantRange.offset(pushRange, 0);
        VkPushConstantRange.size(pushRange, 32);

        MemorySegment pipeLayoutInfo = VkPipelineLayoutCreateInfo.allocate(arena);
        VkPipelineLayoutCreateInfo.sType(pipeLayoutInfo, Vulkan.VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO());
        VkPipelineLayoutCreateInfo.pNext(pipeLayoutInfo, MemorySegment.NULL);
        VkPipelineLayoutCreateInfo.flags(pipeLayoutInfo, 0);
        VkPipelineLayoutCreateInfo.setLayoutCount(pipeLayoutInfo, 2);
        VkPipelineLayoutCreateInfo.pSetLayouts(pipeLayoutInfo, pLayouts);
        VkPipelineLayoutCreateInfo.pushConstantRangeCount(pipeLayoutInfo, 1);
        VkPipelineLayoutCreateInfo.pPushConstantRanges(pipeLayoutInfo, pushRange);
        MemorySegment pPipeLayout = arena.allocate(Vulkan.C_POINTER);
        Vulkan.vkCreatePipelineLayout(device, pipeLayoutInfo, vkAlloc, pPipeLayout);
        this.rtPipelineLayout = MemorySegment.ofAddress(pPipeLayout.get(ValueLayout.JAVA_LONG, 0));

        String raygenPath = VulkanContext.getInstance().isInvocationReorderEnabled()
                ? "/shaders/vulkan/compiled/01_primary_raygen_ser.spv"
                : "/shaders/vulkan/compiled/01_primary_raygen.spv";
        String[] individualPaths = {
                raygenPath,
                "/shaders/vulkan/compiled/02_sky_atmosphere.spv",
                "/shaders/vulkan/compiled/03_shadow.spv",
                "/shaders/vulkan/compiled/04_terrain_pbr.spv",
                "/shaders/vulkan/compiled/06_translucent_alpha.spv",
                "/shaders/vulkan/compiled/07_shadow_alpha.spv"
        };
        String[] mergedPaths = {
                null,
                "/shaders/vulkan/compiled/stage_rmiss.spv",
                "/shaders/vulkan/compiled/stage_rmiss.spv",
                null,
                "/shaders/vulkan/compiled/stage_rahit.spv",
                "/shaders/vulkan/compiled/stage_rahit.spv"
        };
        String[] mergedEntryNames = {
                "main",
                "ep_02_sky_atmosphere",
                "ep_03_shadow",
                "main",
                "ep_06_translucent_alpha",
                "ep_07_shadow_alpha"
        };

        MemorySegment[] mods = new MemorySegment[6];
        String[] activeEntryNames = new String[6];
        for (int i = 0; i < 6; i++) {
            MemorySegment loaded = null;
            String entry = "main";
            // In precompiled SPV mode, prefer same-stage merged SPVs (stage_rmiss.spv, stage_rahit.spv)
            boolean useMergedSpv = net.chiretallyn.jing_zero.ui.video.JZVideoConfig.getInstance().shaderCompileType == 0;
            if (useMergedSpv && mergedPaths[i] != null) {
                loaded = loadShaderModule(device, mergedPaths[i]);
                if (loaded != null && !loaded.equals(MemorySegment.NULL)) {
                    entry = mergedEntryNames[i];
                }
            }
            if (loaded == null || loaded.equals(MemorySegment.NULL)) {
                loaded = loadShaderModule(device, individualPaths[i]);
                entry = "main";
            }
            if ((loaded == null || loaded.equals(MemorySegment.NULL)) && i == 0
                    && !"/shaders/vulkan/compiled/01_primary_raygen.spv".equals(individualPaths[0])) {
                loaded = loadShaderModule(device, "/shaders/vulkan/compiled/01_primary_raygen.spv");
                entry = "main";
            }
            if (loaded == null || loaded.equals(MemorySegment.NULL)) {
                throw new IllegalStateException("Aborting vkCreateRayTracingPipelinesKHR: failed to load shader module '" + individualPaths[i] + "'");
            }
            mods[i] = loaded;
            activeEntryNames[i] = entry;
        }

        MemorySegment stages = VkPipelineShaderStageCreateInfo.allocateArray(6, arena);
        int[] stageBits = {0x00000100, 0x00000800, 0x00000800, 0x00000400, 0x00000200, 0x00000200};
        for (int i = 0; i < 6; i++) {
            MemorySegment st = VkPipelineShaderStageCreateInfo.asSlice(stages, i);
            VkPipelineShaderStageCreateInfo.sType(st, Vulkan.VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO());
            VkPipelineShaderStageCreateInfo.pNext(st, MemorySegment.NULL);
            VkPipelineShaderStageCreateInfo.flags(st, 0);
            VkPipelineShaderStageCreateInfo.stage(st, stageBits[i]);
            VkPipelineShaderStageCreateInfo.module(st, mods[i]);
            VkPipelineShaderStageCreateInfo.pName(st, arena.allocateFrom(activeEntryNames[i]));
            VkPipelineShaderStageCreateInfo.pSpecializationInfo(st, MemorySegment.NULL);
        }

        // 9 Shader Groups (6 Hit Groups):
        //   0 = Raygen (GENERAL: 0)
        //   1 = Miss 0 Sky (GENERAL: 1)
        //   2 = Miss 1 Shadow (GENERAL: 2)
        //   3 = HitGroup 0 Opaque Primary/GI       (TRIANGLES: closestHit=3, anyHit=-1) -> 0 Any-Hit stalls
        //   4 = HitGroup 1 Opaque Shadow           (TRIANGLES: closestHit=-1, anyHit=-1) -> 0 SM shader stalls
        //   5 = HitGroup 2 Cutout Primary/GI       (TRIANGLES: closestHit=3, anyHit=4) -> leaves/grass primary only
        //   6 = HitGroup 3 Cutout Shadow           (TRIANGLES: closestHit=-1, anyHit=5)
        //   7 = HitGroup 4 Translucent Primary/GI  (TRIANGLES: closestHit=3, anyHit=-1) -> ZERO Any-Hit stalls on water/glass!
        //   8 = HitGroup 5 Translucent Shadow      (TRIANGLES: closestHit=-1, anyHit=5) -> Beer-Lambert colored shadows!
        int[] grpTypes = {0, 0, 0, 1, 1, 1, 1, 1, 1};
        int[] grpGen = {0, 1, 2, -1, -1, -1, -1, -1, -1};
        int[] grpChit = {-1, -1, -1, 3, -1, 3, -1, 3, -1};
        int[] grpAhit = {-1, -1, -1, -1, -1, 4, 5, -1, 5};
        MemorySegment groups = VkRayTracingShaderGroupCreateInfoKHR.allocateArray(9, arena);
        for (int i = 0; i < 9; i++) {
            MemorySegment g = VkRayTracingShaderGroupCreateInfoKHR.asSlice(groups, i);
            VkRayTracingShaderGroupCreateInfoKHR.sType(g, Vulkan.VK_STRUCTURE_TYPE_RAY_TRACING_SHADER_GROUP_CREATE_INFO_KHR());
            VkRayTracingShaderGroupCreateInfoKHR.pNext(g, MemorySegment.NULL);
            VkRayTracingShaderGroupCreateInfoKHR.type(g, grpTypes[i]);
            VkRayTracingShaderGroupCreateInfoKHR.generalShader(g, grpGen[i]);
            VkRayTracingShaderGroupCreateInfoKHR.closestHitShader(g, grpChit[i]);
            VkRayTracingShaderGroupCreateInfoKHR.anyHitShader(g, grpAhit[i]);
            VkRayTracingShaderGroupCreateInfoKHR.intersectionShader(g, -1);
            VkRayTracingShaderGroupCreateInfoKHR.pShaderGroupCaptureReplayHandle(g, MemorySegment.NULL);
        }

        VulkanContext ctx = VulkanContext.getInstance();
        boolean ommEnabled = ctx.isOpacityMicromapEnabled();
        MemorySegment rtInfo = VkRayTracingPipelineCreateInfoKHR.allocate(arena);
        VkRayTracingPipelineCreateInfoKHR.sType(rtInfo, Vulkan.VK_STRUCTURE_TYPE_RAY_TRACING_PIPELINE_CREATE_INFO_KHR());
        VkRayTracingPipelineCreateInfoKHR.pNext(rtInfo, MemorySegment.NULL);
        VkRayTracingPipelineCreateInfoKHR.flags(rtInfo,
                ommEnabled ? Vulkan.VK_PIPELINE_CREATE_RAY_TRACING_OPACITY_MICROMAP_BIT_EXT() : 0);
        VkRayTracingPipelineCreateInfoKHR.stageCount(rtInfo, 6);
        VkRayTracingPipelineCreateInfoKHR.pStages(rtInfo, stages);
        VkRayTracingPipelineCreateInfoKHR.groupCount(rtInfo, 9);
        VkRayTracingPipelineCreateInfoKHR.pGroups(rtInfo, groups);
        VkRayTracingPipelineCreateInfoKHR.maxPipelineRayRecursionDepth(rtInfo, 2);
        VkRayTracingPipelineCreateInfoKHR.pLibraryInfo(rtInfo, MemorySegment.NULL);
        VkRayTracingPipelineCreateInfoKHR.pLibraryInterface(rtInfo, MemorySegment.NULL);
        VkRayTracingPipelineCreateInfoKHR.pDynamicState(rtInfo, MemorySegment.NULL);
        VkRayTracingPipelineCreateInfoKHR.layout(rtInfo, rtPipelineLayout);
        VkRayTracingPipelineCreateInfoKHR.basePipelineHandle(rtInfo, MemorySegment.NULL);
        VkRayTracingPipelineCreateInfoKHR.basePipelineIndex(rtInfo, -1);

        MemorySegment pfnCreateRt = ctx.getDeviceProc("vkCreateRayTracingPipelinesKHR");
        MemorySegment pfnGetHandles = ctx.getDeviceProc("vkGetRayTracingShaderGroupHandlesKHR");
        if (ommEnabled) {
            LOGGER.info("[ShaderSystem] VK_EXT_opacity_micromap enabled on HWRT pipeline (cutout HitGroup 2/3 AnyHit bypass for opaque terrain).");
        }

        MemorySegment pPipeline = arena.allocate(Vulkan.C_POINTER);
        MemorySegment pipeCache = net.chiretallyn.jing_zero.vulkan.VulkanPipelineCacheManager.getInstance().getOrCreateCache(device);
        int res = PFN_vkCreateRayTracingPipelinesKHR.invoke(pfnCreateRt, device, MemorySegment.NULL, pipeCache, 1, rtInfo, vkAlloc, pPipeline);
        if (res != Vulkan.VK_SUCCESS()) {
            throw new IllegalStateException("vkCreateRayTracingPipelinesKHR failed: " + res);
        }
        this.rtPipeline = MemorySegment.ofAddress(pPipeline.get(ValueLayout.JAVA_LONG, 0));

        // Build SBT (1 Raygen, 2 Miss, 6 Hit Groups: Opaque[0..1], Cutout[2..3], Translucent[4..5])
        this.activeSBT = new VulkanSBT(handleSize, handleAlign, baseAlign)
                .setRaygenCount(1)
                .setMissCount(2)
                .setHitCount(6)
                .setCallableCount(0);

        int rawBytes = 9 * handleSize;
        MemorySegment rawHandles = arena.allocate(rawBytes);
        res = PFN_vkGetRayTracingShaderGroupHandlesKHR.invoke(pfnGetHandles, device, rtPipeline, 0, 9, rawBytes, rawHandles);
        if (res != Vulkan.VK_SUCCESS()) {
            throw new IllegalStateException("vkGetRayTracingShaderGroupHandlesKHR failed: " + res);
        }

        int sbtSize = activeSBT.getTotalBufferSize();
        long sbtAllocBytes = (long) sbtSize + Math.max(64, baseAlign);
        this.sbtBufferCarrier = ctx.allocateBuffer(sbtAllocBytes,
                0x00000400 | 0x00020000 /* SHADER_BINDING_TABLE_BIT_KHR | SHADER_DEVICE_ADDRESS */,
                2 | 4 /* HOST_VISIBLE | HOST_COHERENT */);

        MemorySegment mappedSbt = sbtBufferCarrier.mapPersistent(device, sbtAllocBytes, arena);
        long rawSbtAddr = ctx.getBufferDeviceAddress(sbtBufferCarrier.buffer());
        ctx.registerBdaRange(rawSbtAddr, sbtAllocBytes, "SBT");
        long alignedSbtAddr = VulkanSBT.alignUp(rawSbtAddr, Math.max(64L, baseAlign));
        long sbtBaseOffset = alignedSbtAddr - rawSbtAddr;
        activeSBT.populate(rawHandles, mappedSbt.asSlice(sbtBaseOffset, sbtSize), alignedSbtAddr);
        sbtBufferCarrier.unmapIfNeeded(device);
    }

    private void createDenoiserPipeline(Arena arena) {
        MemorySegment vkAlloc = TbbVulkanCallbacks.callbacksSegment();
        MemorySegment pLayout = arena.allocateFrom(ValueLayout.JAVA_LONG, denoiserSetLayout.address());

        MemorySegment pushRange = VkPushConstantRange.allocate(arena);
        VkPushConstantRange.stageFlags(pushRange, 0x00000020 /* COMPUTE */);
        VkPushConstantRange.offset(pushRange, 0);
        VkPushConstantRange.size(pushRange, 28);

        MemorySegment pipeLayoutInfo = VkPipelineLayoutCreateInfo.allocate(arena);
        VkPipelineLayoutCreateInfo.sType(pipeLayoutInfo, Vulkan.VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO());
        VkPipelineLayoutCreateInfo.pNext(pipeLayoutInfo, MemorySegment.NULL);
        VkPipelineLayoutCreateInfo.flags(pipeLayoutInfo, 0);
        VkPipelineLayoutCreateInfo.setLayoutCount(pipeLayoutInfo, 1);
        VkPipelineLayoutCreateInfo.pSetLayouts(pipeLayoutInfo, pLayout);
        VkPipelineLayoutCreateInfo.pushConstantRangeCount(pipeLayoutInfo, 1);
        VkPipelineLayoutCreateInfo.pPushConstantRanges(pipeLayoutInfo, pushRange);

        MemorySegment pPipeLayout = arena.allocate(Vulkan.C_POINTER);
        Vulkan.vkCreatePipelineLayout(device, pipeLayoutInfo, vkAlloc, pPipeLayout);
        this.denoiserPipelineLayout = MemorySegment.ofAddress(pPipeLayout.get(ValueLayout.JAVA_LONG, 0));

        MemorySegment compMod = loadShaderModule(device, "/shaders/vulkan/compiled/05_spatio_temporal_denoiser.spv");
        if (compMod == null || compMod.equals(MemorySegment.NULL)) {
            throw new IllegalStateException("Aborting vkCreateComputePipelines: failed to load denoiser shader module");
        }
        MemorySegment stage = VkPipelineShaderStageCreateInfo.allocate(arena);
        VkPipelineShaderStageCreateInfo.sType(stage, Vulkan.VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO());
        VkPipelineShaderStageCreateInfo.pNext(stage, MemorySegment.NULL);
        VkPipelineShaderStageCreateInfo.flags(stage, 0);
        VkPipelineShaderStageCreateInfo.stage(stage, 0x00000020);
        VkPipelineShaderStageCreateInfo.module(stage, compMod);
        VkPipelineShaderStageCreateInfo.pName(stage, arena.allocateFrom("main"));
        VkPipelineShaderStageCreateInfo.pSpecializationInfo(stage, MemorySegment.NULL);

        MemorySegment compInfo = VkComputePipelineCreateInfo.allocate(arena);
        VkComputePipelineCreateInfo.sType(compInfo, Vulkan.VK_STRUCTURE_TYPE_COMPUTE_PIPELINE_CREATE_INFO());
        VkComputePipelineCreateInfo.pNext(compInfo, MemorySegment.NULL);
        VkComputePipelineCreateInfo.flags(compInfo, 0);
        VkComputePipelineCreateInfo.stage(compInfo, stage);
        VkComputePipelineCreateInfo.layout(compInfo, denoiserPipelineLayout);
        VkComputePipelineCreateInfo.basePipelineHandle(compInfo, MemorySegment.NULL);
        VkComputePipelineCreateInfo.basePipelineIndex(compInfo, -1);

        MemorySegment pPipe = arena.allocate(Vulkan.C_POINTER);
        MemorySegment pipeCache = net.chiretallyn.jing_zero.vulkan.VulkanPipelineCacheManager.getInstance().getOrCreateCache(device);
        if (Vulkan.vkCreateComputePipelines(device, pipeCache, 1, compInfo, vkAlloc, pPipe) == Vulkan.VK_SUCCESS()) {
            this.denoiserPipeline = MemorySegment.ofAddress(pPipe.get(ValueLayout.JAVA_LONG, 0));
        }
    }

    private void createFluidPipeline(Arena arena) {
        MemorySegment vkAlloc = TbbVulkanCallbacks.callbacksSegment();
        MemorySegment pLayout = arena.allocateFrom(ValueLayout.JAVA_LONG, fluidSetLayout.address());

        MemorySegment pushRange = VkPushConstantRange.allocate(arena);
        VkPushConstantRange.stageFlags(pushRange, 0x00000020 /* COMPUTE */);
        VkPushConstantRange.offset(pushRange, 0);
        VkPushConstantRange.size(pushRange, 48);

        MemorySegment pipeLayoutInfo = VkPipelineLayoutCreateInfo.allocate(arena);
        VkPipelineLayoutCreateInfo.sType(pipeLayoutInfo, Vulkan.VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO());
        VkPipelineLayoutCreateInfo.pNext(pipeLayoutInfo, MemorySegment.NULL);
        VkPipelineLayoutCreateInfo.flags(pipeLayoutInfo, 0);
        VkPipelineLayoutCreateInfo.setLayoutCount(pipeLayoutInfo, 1);
        VkPipelineLayoutCreateInfo.pSetLayouts(pipeLayoutInfo, pLayout);
        VkPipelineLayoutCreateInfo.pushConstantRangeCount(pipeLayoutInfo, 1);
        VkPipelineLayoutCreateInfo.pPushConstantRanges(pipeLayoutInfo, pushRange);

        MemorySegment pPipeLayout = arena.allocate(Vulkan.C_POINTER);
        Vulkan.vkCreatePipelineLayout(device, pipeLayoutInfo, vkAlloc, pPipeLayout);
        this.fluidPipelineLayout = MemorySegment.ofAddress(pPipeLayout.get(ValueLayout.JAVA_LONG, 0));

        MemorySegment compMod = loadShaderModule(device, "/shaders/vulkan/compiled/08_fluid_navier_stokes.spv");
        if (compMod == null || compMod.equals(MemorySegment.NULL)) {
            LOGGER.warn("[ShaderSystem] Navier-Stokes fluid compute shader module unavailable; skipping GPU fluid pass.");
            return;
        }
        MemorySegment stage = VkPipelineShaderStageCreateInfo.allocate(arena);
        VkPipelineShaderStageCreateInfo.sType(stage, Vulkan.VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO());
        VkPipelineShaderStageCreateInfo.pNext(stage, MemorySegment.NULL);
        VkPipelineShaderStageCreateInfo.flags(stage, 0);
        VkPipelineShaderStageCreateInfo.stage(stage, 0x00000020);
        VkPipelineShaderStageCreateInfo.module(stage, compMod);
        VkPipelineShaderStageCreateInfo.pName(stage, arena.allocateFrom("main"));
        VkPipelineShaderStageCreateInfo.pSpecializationInfo(stage, MemorySegment.NULL);

        MemorySegment compInfo = VkComputePipelineCreateInfo.allocate(arena);
        VkComputePipelineCreateInfo.sType(compInfo, Vulkan.VK_STRUCTURE_TYPE_COMPUTE_PIPELINE_CREATE_INFO());
        VkComputePipelineCreateInfo.pNext(compInfo, MemorySegment.NULL);
        VkComputePipelineCreateInfo.flags(compInfo, 0);
        VkComputePipelineCreateInfo.stage(compInfo, stage);
        VkComputePipelineCreateInfo.layout(compInfo, fluidPipelineLayout);
        VkComputePipelineCreateInfo.basePipelineHandle(compInfo, MemorySegment.NULL);
        VkComputePipelineCreateInfo.basePipelineIndex(compInfo, -1);

        MemorySegment pPipe = arena.allocate(Vulkan.C_POINTER);
        MemorySegment pipeCache = net.chiretallyn.jing_zero.vulkan.VulkanPipelineCacheManager.getInstance().getOrCreateCache(device);
        if (Vulkan.vkCreateComputePipelines(device, pipeCache, 1, compInfo, vkAlloc, pPipe) == Vulkan.VK_SUCCESS()) {
            this.fluidPipeline = MemorySegment.ofAddress(pPipe.get(ValueLayout.JAVA_LONG, 0));
        }
    }

    public void applyPostEffectsConfig(
            int presetMode,
            float retroStrength,
            float retroPixelSize,
            float retroColorLevels,
            float crtStrength,
            float crtCurvature,
            float crtScanline,
            float grayscaleAmount,
            float sepiaAmount,
            float horrorIntensity,
            float horrorVignette,
            float chromaticAberration,
            float filmGrain,
            float filmGrainSize,
            float nightVision,
            float nightVisionGain,
            float celOutline,
            float celThreshold,
            float vhsGlitch,
            float thermalVision,
            float gameBoyMode,
            float dreamGlow,
            float posterizeLevels,
            float radialBlur,
            float letterboxAmount,
            float invertColors,
            float colorTemp,
            float saturation,
            float halftones) {
        this.cfgPostPresetMode = Math.max(0, Math.min(11, presetMode));
        this.cfgPostRetroStrength = Math.max(0.0f, Math.min(1.0f, retroStrength));
        this.cfgPostRetroPixelSize = Math.max(1.0f, Math.min(16.0f, retroPixelSize));
        this.cfgPostRetroColorLevels = Math.max(2.0f, Math.min(32.0f, retroColorLevels));
        this.cfgPostCrtStrength = Math.max(0.0f, Math.min(1.0f, crtStrength));
        this.cfgPostCrtCurvature = Math.max(0.0f, Math.min(1.0f, crtCurvature));
        this.cfgPostCrtScanline = Math.max(0.0f, Math.min(1.0f, crtScanline));
        this.cfgPostGrayscaleAmount = Math.max(0.0f, Math.min(1.0f, grayscaleAmount));
        this.cfgPostSepiaAmount = Math.max(0.0f, Math.min(1.0f, sepiaAmount));
        this.cfgPostHorrorIntensity = Math.max(0.0f, Math.min(1.0f, horrorIntensity));
        this.cfgPostHorrorVignette = Math.max(0.0f, Math.min(1.0f, horrorVignette));
        this.cfgPostChromaticAberration = Math.max(0.0f, Math.min(1.0f, chromaticAberration));
        this.cfgPostFilmGrain = Math.max(0.0f, Math.min(1.0f, filmGrain));
        this.cfgPostFilmGrainSize = Math.max(1.0f, Math.min(4.0f, filmGrainSize));
        this.cfgPostNightVision = Math.max(0.0f, Math.min(1.0f, nightVision));
        this.cfgPostNightVisionGain = Math.max(1.0f, Math.min(6.0f, nightVisionGain));
        this.cfgPostCelOutline = Math.max(0.0f, Math.min(1.0f, celOutline));
        this.cfgPostCelThreshold = Math.max(0.1f, Math.min(1.5f, celThreshold));
        this.cfgPostVhsGlitch = Math.max(0.0f, Math.min(1.0f, vhsGlitch));
        this.cfgPostThermalVision = Math.max(0.0f, Math.min(1.0f, thermalVision));
        this.cfgPostGameBoyMode = Math.max(0.0f, Math.min(1.0f, gameBoyMode));
        this.cfgPostDreamGlow = Math.max(0.0f, Math.min(1.0f, dreamGlow));
        this.cfgPostPosterizeLevels = Math.max(0.0f, Math.min(1.0f, posterizeLevels));
        this.cfgPostRadialBlur = Math.max(0.0f, Math.min(1.0f, radialBlur));
        this.cfgPostLetterboxAmount = Math.max(0.0f, Math.min(1.0f, letterboxAmount));
        this.cfgPostInvertColors = Math.max(0.0f, Math.min(1.0f, invertColors));
        this.cfgPostColorTemp = Math.max(-1.0f, Math.min(1.0f, colorTemp));
        this.cfgPostSaturation = Math.max(0.0f, Math.min(2.0f, saturation));
        this.cfgPostHalftones = Math.max(0.0f, Math.min(1.0f, halftones));
    }

    private boolean isAnyPostEffectActive() {
        return cfgPostPresetMode != 0
                || cfgPostRetroStrength > 0.001f
                || cfgPostCrtStrength > 0.001f
                || cfgPostGrayscaleAmount > 0.001f
                || cfgPostSepiaAmount > 0.001f
                || cfgPostHorrorIntensity > 0.001f
                || cfgPostChromaticAberration > 0.001f
                || cfgPostFilmGrain > 0.001f
                || cfgPostNightVision > 0.001f
                || cfgPostCelOutline > 0.001f
                || cfgPostVhsGlitch > 0.001f
                || cfgPostThermalVision > 0.001f
                || cfgPostGameBoyMode > 0.001f
                || cfgPostDreamGlow > 0.001f
                || cfgPostPosterizeLevels > 0.001f
                || cfgPostRadialBlur > 0.001f
                || cfgPostLetterboxAmount > 0.001f
                || cfgPostInvertColors > 0.001f
                || Math.abs(cfgPostColorTemp) > 0.005f
                || Math.abs(cfgPostSaturation - 1.0f) > 0.005f
                || cfgPostHalftones > 0.001f;
    }

    private void createPostEffectsPipeline(Arena arena) {
        MemorySegment vkAlloc = TbbVulkanCallbacks.callbacksSegment();
        MemorySegment pLayout = arena.allocateFrom(ValueLayout.JAVA_LONG, denoiserSetLayout.address());

        MemorySegment pushRange = VkPushConstantRange.allocate(arena);
        VkPushConstantRange.stageFlags(pushRange, 0x00000020 /* COMPUTE */);
        VkPushConstantRange.offset(pushRange, 0);
        VkPushConstantRange.size(pushRange, 128);

        MemorySegment pipeLayoutInfo = VkPipelineLayoutCreateInfo.allocate(arena);
        VkPipelineLayoutCreateInfo.sType(pipeLayoutInfo, Vulkan.VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO());
        VkPipelineLayoutCreateInfo.pNext(pipeLayoutInfo, MemorySegment.NULL);
        VkPipelineLayoutCreateInfo.flags(pipeLayoutInfo, 0);
        VkPipelineLayoutCreateInfo.setLayoutCount(pipeLayoutInfo, 1);
        VkPipelineLayoutCreateInfo.pSetLayouts(pipeLayoutInfo, pLayout);
        VkPipelineLayoutCreateInfo.pushConstantRangeCount(pipeLayoutInfo, 1);
        VkPipelineLayoutCreateInfo.pPushConstantRanges(pipeLayoutInfo, pushRange);

        MemorySegment pPipeLayout = arena.allocate(Vulkan.C_POINTER);
        Vulkan.vkCreatePipelineLayout(device, pipeLayoutInfo, vkAlloc, pPipeLayout);
        this.postEffectsPipelineLayout = MemorySegment.ofAddress(pPipeLayout.get(ValueLayout.JAVA_LONG, 0));

        MemorySegment compMod = loadShaderModule(device, "/shaders/vulkan/compiled/post_effects.spv");
        if (compMod == null || compMod.equals(MemorySegment.NULL)) {
            LOGGER.warn("[ShaderSystem] post_effects compute shader module unavailable; skipping optional post effects.");
            return;
        }
        MemorySegment stage = VkPipelineShaderStageCreateInfo.allocate(arena);
        VkPipelineShaderStageCreateInfo.sType(stage, Vulkan.VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO());
        VkPipelineShaderStageCreateInfo.pNext(stage, MemorySegment.NULL);
        VkPipelineShaderStageCreateInfo.flags(stage, 0);
        VkPipelineShaderStageCreateInfo.stage(stage, 0x00000020);
        VkPipelineShaderStageCreateInfo.module(stage, compMod);
        VkPipelineShaderStageCreateInfo.pName(stage, arena.allocateFrom("main"));
        VkPipelineShaderStageCreateInfo.pSpecializationInfo(stage, MemorySegment.NULL);

        MemorySegment compInfo = VkComputePipelineCreateInfo.allocate(arena);
        VkComputePipelineCreateInfo.sType(compInfo, Vulkan.VK_STRUCTURE_TYPE_COMPUTE_PIPELINE_CREATE_INFO());
        VkComputePipelineCreateInfo.pNext(compInfo, MemorySegment.NULL);
        VkComputePipelineCreateInfo.flags(compInfo, 0);
        VkComputePipelineCreateInfo.stage(compInfo, stage);
        VkComputePipelineCreateInfo.layout(compInfo, postEffectsPipelineLayout);
        VkComputePipelineCreateInfo.basePipelineHandle(compInfo, MemorySegment.NULL);
        VkComputePipelineCreateInfo.basePipelineIndex(compInfo, -1);

        MemorySegment pPipe = arena.allocate(Vulkan.C_POINTER);
        MemorySegment pipeCache = net.chiretallyn.jing_zero.vulkan.VulkanPipelineCacheManager.getInstance().getOrCreateCache(device);
        if (Vulkan.vkCreateComputePipelines(device, pipeCache, 1, compInfo, vkAlloc, pPipe) == Vulkan.VK_SUCCESS()) {
            this.postEffectsPipeline = MemorySegment.ofAddress(pPipe.get(ValueLayout.JAVA_LONG, 0));
        }
    }

    private void createComputePtPipeline(Arena arena) {
        if (set0Layout == null || set0Layout.equals(MemorySegment.NULL)) {
            return;
        }
        MemorySegment vkAlloc = TbbVulkanCallbacks.callbacksSegment();
        MemorySegment pLayout = arena.allocateFrom(ValueLayout.JAVA_LONG, set0Layout.address());

        MemorySegment pushRange = VkPushConstantRange.allocate(arena);
        VkPushConstantRange.stageFlags(pushRange, 0x00000020 /* COMPUTE */);
        VkPushConstantRange.offset(pushRange, 0);
        VkPushConstantRange.size(pushRange, 32);

        MemorySegment pipeLayoutInfo = VkPipelineLayoutCreateInfo.allocate(arena);
        VkPipelineLayoutCreateInfo.sType(pipeLayoutInfo, Vulkan.VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO());
        VkPipelineLayoutCreateInfo.pNext(pipeLayoutInfo, MemorySegment.NULL);
        VkPipelineLayoutCreateInfo.flags(pipeLayoutInfo, 0);
        VkPipelineLayoutCreateInfo.setLayoutCount(pipeLayoutInfo, 1);
        VkPipelineLayoutCreateInfo.pSetLayouts(pipeLayoutInfo, pLayout);
        VkPipelineLayoutCreateInfo.pushConstantRangeCount(pipeLayoutInfo, 1);
        VkPipelineLayoutCreateInfo.pPushConstantRanges(pipeLayoutInfo, pushRange);

        MemorySegment pPipeLayout = arena.allocate(Vulkan.C_POINTER);
        if (Vulkan.vkCreatePipelineLayout(device, pipeLayoutInfo, vkAlloc, pPipeLayout) != Vulkan.VK_SUCCESS()) {
            return;
        }
        this.computePtPipelineLayout = MemorySegment.ofAddress(pPipeLayout.get(ValueLayout.JAVA_LONG, 0));

        MemorySegment compMod = loadShaderModule(device, "/shaders/vulkan/compiled/01_compute_pathtrace.spv");
        if (compMod == null || compMod.equals(MemorySegment.NULL)) {
            LOGGER.warn("[ShaderSystem] Compute Path Tracing shader (01_compute_pathtrace.spv) unavailable.");
            return;
        }
        MemorySegment stage = VkPipelineShaderStageCreateInfo.allocate(arena);
        VkPipelineShaderStageCreateInfo.sType(stage, Vulkan.VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO());
        VkPipelineShaderStageCreateInfo.pNext(stage, MemorySegment.NULL);
        VkPipelineShaderStageCreateInfo.flags(stage, 0);
        VkPipelineShaderStageCreateInfo.stage(stage, 0x00000020);
        VkPipelineShaderStageCreateInfo.module(stage, compMod);
        VkPipelineShaderStageCreateInfo.pName(stage, arena.allocateFrom("main"));
        VkPipelineShaderStageCreateInfo.pSpecializationInfo(stage, MemorySegment.NULL);

        MemorySegment compInfo = VkComputePipelineCreateInfo.allocate(arena);
        VkComputePipelineCreateInfo.sType(compInfo, Vulkan.VK_STRUCTURE_TYPE_COMPUTE_PIPELINE_CREATE_INFO());
        VkComputePipelineCreateInfo.pNext(compInfo, MemorySegment.NULL);
        VkComputePipelineCreateInfo.flags(compInfo, 0);
        VkComputePipelineCreateInfo.stage(compInfo, stage);
        VkComputePipelineCreateInfo.layout(compInfo, computePtPipelineLayout);
        VkComputePipelineCreateInfo.basePipelineHandle(compInfo, MemorySegment.NULL);
        VkComputePipelineCreateInfo.basePipelineIndex(compInfo, -1);

        MemorySegment pPipe = arena.allocate(Vulkan.C_POINTER);
        MemorySegment pipeCache = net.chiretallyn.jing_zero.vulkan.VulkanPipelineCacheManager.getInstance().getOrCreateCache(device);
        if (Vulkan.vkCreateComputePipelines(device, pipeCache, 1, compInfo, vkAlloc, pPipe) == Vulkan.VK_SUCCESS()) {
            this.computePtPipeline = MemorySegment.ofAddress(pPipe.get(ValueLayout.JAVA_LONG, 0));
            this.computePtReady = true;
            LOGGER.info("[ShaderSystem] Mode 1 Vulkan Compute Path Tracing pipeline initialized (01_compute_pathtrace.spv).");
        }
    }

    private void createIgpuHybridPipeline(Arena arena) {
        if (!VulkanContext.getInstance().isRayQueryEnabled()
                || computePtPipelineLayout == null || computePtPipelineLayout.equals(MemorySegment.NULL)) {
            this.igpuHybridReady = false;
            return;
        }
        MemorySegment vkAlloc = TbbVulkanCallbacks.callbacksSegment();
        MemorySegment compMod = loadShaderModule(device, "/shaders/vulkan/compiled/01_igpu_hybrid_rayquery.spv");
        if (compMod == null || compMod.equals(MemorySegment.NULL)) {
            LOGGER.warn("[ShaderSystem] iGPU Hybrid RayQuery shader (01_igpu_hybrid_rayquery.spv) unavailable.");
            return;
        }
        MemorySegment stage = VkPipelineShaderStageCreateInfo.allocate(arena);
        VkPipelineShaderStageCreateInfo.sType(stage, Vulkan.VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO());
        VkPipelineShaderStageCreateInfo.pNext(stage, MemorySegment.NULL);
        VkPipelineShaderStageCreateInfo.flags(stage, 0);
        VkPipelineShaderStageCreateInfo.stage(stage, 0x00000020);
        VkPipelineShaderStageCreateInfo.module(stage, compMod);
        VkPipelineShaderStageCreateInfo.pName(stage, arena.allocateFrom("main"));
        VkPipelineShaderStageCreateInfo.pSpecializationInfo(stage, MemorySegment.NULL);

        MemorySegment compInfo = VkComputePipelineCreateInfo.allocate(arena);
        VkComputePipelineCreateInfo.sType(compInfo, Vulkan.VK_STRUCTURE_TYPE_COMPUTE_PIPELINE_CREATE_INFO());
        VkComputePipelineCreateInfo.pNext(compInfo, MemorySegment.NULL);
        VkComputePipelineCreateInfo.flags(compInfo, 0);
        VkComputePipelineCreateInfo.stage(compInfo, stage);
        VkComputePipelineCreateInfo.layout(compInfo, computePtPipelineLayout);
        VkComputePipelineCreateInfo.basePipelineHandle(compInfo, MemorySegment.NULL);
        VkComputePipelineCreateInfo.basePipelineIndex(compInfo, -1);

        MemorySegment pPipe = arena.allocate(Vulkan.C_POINTER);
        MemorySegment pipeCache = net.chiretallyn.jing_zero.vulkan.VulkanPipelineCacheManager.getInstance().getOrCreateCache(device);
        if (Vulkan.vkCreateComputePipelines(device, pipeCache, 1, compInfo, vkAlloc, pPipe) == Vulkan.VK_SUCCESS()) {
            this.igpuHybridPipeline = MemorySegment.ofAddress(pPipe.get(ValueLayout.JAVA_LONG, 0));
            this.igpuHybridReady = true;
            LOGGER.info("[ShaderSystem] Modular iGPU Hybrid RayQuery+Subgroup pipeline initialized (igpu/01_igpu_hybrid_rayquery.spv).");
        }
    }
    private MemorySegment netherSkyView = MemorySegment.NULL;

    private void syncHybridGbufferDescriptors(int slot, Arena arena) {
        var gPipe = net.chiretallyn.jing_zero.vulkan.VulkanGraphicsPipeline.getInstance();
        boolean needGbuf = gPipe.isHybridGbufferReady()
                && !gPipe.getGbufSampler().equals(MemorySegment.NULL)
                && gPipe.getGbufGeneration() != lastBoundGbufGenPerSlot[slot];
        boolean needSunSh = gPipe.isSunShadowPopulatedThisFrame()
                && gPipe.getSunShadowGeneration() != lastBoundSunShadowGenPerSlot[slot];
        if (!needGbuf && !needSunSh) {
            return;
        }
        // Only update set0DescriptorSets[slot] whose frame fence has already retired
        // (avoids VUID-vkUpdateDescriptorSets-None-03047 on in-flight descriptor sets!).
        int count = (needGbuf ? 4 : 0) + (needSunSh ? 1 : 0);
        MemorySegment writes = VkWriteDescriptorSet.allocateArray(count, arena);
        MemorySegment imgInfos = VkDescriptorImageInfo.allocateArray(count, arena);
        int idx = 0;
        if (needGbuf) {
            MemorySegment gbufSamp = gPipe.getGbufSampler();
            MemorySegment[] gbufViews = {
                    gPipe.getGbufAlbedoView(),
                    gPipe.getGbufNormalRoughView(),
                    gPipe.getGbufMotionMetalView(),
                    gPipe.getGbufWorldPosView()
            };
            for (int g = 0; g < 4; g++) {
                MemorySegment ii = VkDescriptorImageInfo.asSlice(imgInfos, idx);
                VkDescriptorImageInfo.sampler(ii, gbufSamp);
                VkDescriptorImageInfo.imageView(ii, gbufViews[g]);
                VkDescriptorImageInfo.imageLayout(ii, 5 /* SHADER_READ_ONLY */);
                writeImg(VkWriteDescriptorSet.asSlice(writes, idx), set0DescriptorSets[slot], 17 + g, 1, ii);
                idx++;
            }
            lastBoundGbufGenPerSlot[slot] = gPipe.getGbufGeneration();
        }
        if (needSunSh) {
            MemorySegment shSamp = gPipe.getSunShadowSampler();
            MemorySegment shView = gPipe.getSunShadowView();
            MemorySegment ii = VkDescriptorImageInfo.asSlice(imgInfos, idx);
            VkDescriptorImageInfo.sampler(ii, shSamp);
            VkDescriptorImageInfo.imageView(ii, shView);
            VkDescriptorImageInfo.imageLayout(ii, 5 /* SHADER_READ_ONLY */);
            writeImg(VkWriteDescriptorSet.asSlice(writes, idx), set0DescriptorSets[slot], 23, 1, ii);
            idx++;
            lastBoundSunShadowGenPerSlot[slot] = gPipe.getSunShadowGeneration();
        }
        VulkanFastCmd.updateDescriptorSets(device.address(), idx, writes.address(), 0, 0L);
    }

    public void dumpLastFaultInstanceDiagnostics(long faultAddr) {
        try {
            int slot = this.lastFaultSlot;
            int count = this.lastFaultInstanceCount;
            List<VulkanTLAS.TlasInstanceEntry> insts = this.lastFaultInstances;
            MemorySegment dst = (slot >= 0 && slot < FRAME_SLOTS) ? mappedInstanceSsbo[slot] : MemorySegment.NULL;
            LOGGER.error("[FaultForensics] ShaderSystem lastSlot={} lastInstances={} lastTlasAddr=0x{} gbufReady={} sunShadowGen={} sunPop={} dlssFailBind={}",
                    slot, count, Long.toHexString(this.lastFaultTlasAddr),
                    net.chiretallyn.jing_zero.vulkan.VulkanGraphicsPipeline.getInstance().isHybridGbufferReady(),
                    net.chiretallyn.jing_zero.vulkan.VulkanGraphicsPipeline.getInstance().getSunShadowGeneration(),
                    net.chiretallyn.jing_zero.vulkan.VulkanGraphicsPipeline.getInstance().isSunShadowPopulatedThisFrame(),
                    net.chiretallyn.jing_zero.vulkan.VulkanDlssUpscaler.getInstance().hasFailedBind());
            if (dst == null || dst.equals(MemorySegment.NULL) || count <= 0) return;
            int badCount = 0;
            int nearCount = 0;
            for (int i = 0; i < count; i++) {
                long off = (long) i * 64L;
                long vAddr = dst.get(ValueLayout.JAVA_LONG, off);
                long iAddr = dst.get(ValueLayout.JAVA_LONG, off + 8L);
                long bAddr = (i < insts.size() && insts.get(i).blas() != null) ? insts.get(i).blas().getDeviceAddress() : 0L;
                boolean isBad = (vAddr == 0L || iAddr == 0L || bAddr == 0L || (vAddr & 3L) != 0L || (iAddr & 3L) != 0L);
                if (i < insts.size() && insts.get(i).blas() != null && (insts.get(i).blas().isDestroyed() || insts.get(i).blas().isPendingGpuBuild())) {
                    isBad = true;
                }
                boolean isNear = (faultAddr != 0L) && (
                        Math.abs(vAddr - faultAddr) < (16L * 1024L * 1024L)
                                || Math.abs(iAddr - faultAddr) < (16L * 1024L * 1024L)
                                || Math.abs(bAddr - faultAddr) < (16L * 1024L * 1024L));
                if ((isBad && badCount < 8) || (isNear && nearCount < 8)) {
                    if (isBad) badCount++;
                    if (isNear) nearCount++;
                    String tag = (i < insts.size() && insts.get(i).entitySsboSlot() >= 0) ? "ENTITY" : "TERRAIN";
                    int pbrF = dst.get(ValueLayout.JAVA_INT, off + 52L);
                    boolean destr = (i < insts.size() && insts.get(i).blas() != null && insts.get(i).blas().isDestroyed());
                    boolean pend = (i < insts.size() && insts.get(i).blas() != null && insts.get(i).blas().isPendingGpuBuild());
                    LOGGER.error("[FaultForensics] Inst[{}] {} v=0x{} ({}) i=0x{} ({}) blas=0x{} ({}) pbr=0x{} destr={} pend={}",
                            i, tag,
                            Long.toHexString(vAddr), VulkanContext.describeBdaAddress(vAddr),
                            Long.toHexString(iAddr), VulkanContext.describeBdaAddress(iAddr),
                            Long.toHexString(bAddr), VulkanContext.describeBdaAddress(bAddr),
                            Integer.toHexString(pbrF), destr, pend);
                }
            }
            if (badCount == 0 && nearCount == 0) {
                long v0 = dst.get(ValueLayout.JAVA_LONG, 0L);
                long i0 = dst.get(ValueLayout.JAVA_LONG, 8L);
                long b0 = (!insts.isEmpty() && insts.get(0).blas() != null) ? insts.get(0).blas().getDeviceAddress() : 0L;
                LOGGER.error("[FaultForensics] All {} instances valid/far from 0x{}; Inst[0] v=0x{} i=0x{} blas=0x{}",
                        count, Long.toHexString(faultAddr),
                        Long.toHexString(v0), Long.toHexString(i0), Long.toHexString(b0));
            }
        } catch (Throwable t) {
            LOGGER.error("[FaultForensics] Failed dumping instances: {}", t.toString());
        }
    }
    private long lastColoredLightScanNanos = 0L;

    public synchronized void onResize(int newWidth, int newHeight) {
        if (!initialized || (!rtReady && !computePtReady) || newWidth <= 1 || newHeight <= 1) return;
        if (net.chiretallyn.jing_zero.vulkan.VulkanContext.getInstance().isDeviceLost()) return;
        this.displayWidth = Math.max(1, newWidth);
        this.displayHeight = Math.max(1, newHeight);
        float scale = this.cfgRtRenderScale;
        // Never leave internal resolution downscaled to blurry 50% mud when hardware DLSS/XeSS failed to bind!
        if (scale < 0.99f && this.cfgDlssEnabled && !this.cfgXessEnabled
                && net.chiretallyn.jing_zero.vulkan.VulkanDlssUpscaler.getInstance().hasFailedBind()) {
            scale = 1.0f;
        }
        int w = computeScaledDimension(this.displayWidth, scale);
        int h = computeScaledDimension(this.displayHeight, scale);
        this.appliedRtRenderScale = scale;
        if (w == this.width && h == this.height) return;
        int idleRes = Vulkan.vkDeviceWaitIdle(device);
        if (idleRes == Vulkan.VK_ERROR_DEVICE_LOST()) {
            net.chiretallyn.jing_zero.vulkan.VulkanContext.getInstance()
                    .markDeviceLost("vkDeviceWaitIdle in ShaderSystem.onResize returned VK_ERROR_DEVICE_LOST");
            return;
        }
        if (idleRes != Vulkan.VK_SUCCESS()) {
            LOGGER.warn("[ShaderSystem] vkDeviceWaitIdle returned {} during resize to {}x{}; deferring.", idleRes, w, h);
            return;
        }
        this.width = w;
        this.height = h;
        if (imgXessOutput != null) {
            imgXessOutput.close();
            imgXessOutput = null;
        }
        net.chiretallyn.jing_zero.vulkan.VulkanXessUpscaler.getInstance().destroy();
        net.chiretallyn.jing_zero.vulkan.VulkanDlssUpscaler.getInstance().onResize();
        if (!imgDenoisedMip0View.equals(MemorySegment.NULL)
                && (imgDenoised == null || !imgDenoisedMip0View.equals(imgDenoised.imageView()))) {
            Vulkan.vkDestroyImageView(device, imgDenoisedMip0View, TbbVulkanCallbacks.callbacksSegment());
        }
        imgDenoisedMip0View = MemorySegment.NULL;
        if (!imgDenoisedSampledView.equals(MemorySegment.NULL)
                && (imgDenoised == null || !imgDenoisedSampledView.equals(imgDenoised.imageView()))) {
            Vulkan.vkDestroyImageView(device, imgDenoisedSampledView, TbbVulkanCallbacks.callbacksSegment());
        }
        imgDenoisedSampledView = MemorySegment.NULL;
        if (imgRadiance != null) { imgRadiance.close(); imgRadiance = null; }
        if (imgNormalDepth != null) { imgNormalDepth.close(); imgNormalDepth = null; }
        if (imgPrevNormalDepth != null) { imgPrevNormalDepth.close(); imgPrevNormalDepth = null; }
        if (imgMotionVector != null) { imgMotionVector.close(); imgMotionVector = null; }
        if (imgAlbedoRoughness != null) { imgAlbedoRoughness.close(); imgAlbedoRoughness = null; }
        if (imgDenoised != null) { imgDenoised.close(); imgDenoised = null; }
        if (imgHistory != null) { imgHistory.close(); imgHistory = null; }
        if (imgFastHistory != null) { imgFastHistory.close(); imgFastHistory = null; }
        if (imgReactiveMask != null) { imgReactiveMask.close(); imgReactiveMask = null; }
        if (imgCurrentSpecular != null) { imgCurrentSpecular.close(); imgCurrentSpecular = null; }
        if (imgHistorySpecular != null) { imgHistorySpecular.close(); imgHistorySpecular = null; }
        if (imgDlssDiffuseAlbedo != null) {
            imgDlssDiffuseAlbedo.close();
            imgDlssDiffuseAlbedo = null;
        }
        if (imgDlssSpecularAlbedo != null) {
            imgDlssSpecularAlbedo.close();
            imgDlssSpecularAlbedo = null;
        }
        if (imgDlssNormalRoughness != null) {
            imgDlssNormalRoughness.close();
            imgDlssNormalRoughness = null;
        }
        if (imgDlssSpecHitDist != null) {
            imgDlssSpecHitDist.close();
            imgDlssSpecHitDist = null;
        }
        if (imgHwrtDepth != null) {
            imgHwrtDepth.close();
            imgHwrtDepth = null;
        }
        if (imgRestirReservoirA != null) {
            imgRestirReservoirA.close();
            imgRestirReservoirA = null;
        }
        if (imgRestirReservoirB != null) {
            imgRestirReservoirB.close();
            imgRestirReservoirB = null;
        }
        // Invalidate cached bound views & TLAS handles so recycled VkImageView addresses always rebind descriptors
        lastBoundRtCompositeViewAddr = 0L;
        lastBoundRtDepthViewAddr = 0L;
        java.util.Arrays.fill(lastBoundGbufGenPerSlot, -1);
        java.util.Arrays.fill(lastBoundSunShadowGenPerSlot, -1);
        java.util.Arrays.fill(lastBoundTlasAddr, 0L);
        allocateGBuffers();
        try (Arena arena = TbbArena.ofConfined()) {
            updateStaticDescriptors(arena);
        }
    }

    private static void transitionImageLayers(MemorySegment cmd, MemorySegment image, int oldLayout, int newLayout,
                                              int srcAccess, int dstAccess, int srcStage, int dstStage,
                                              int mipLevels, int layerCount, Arena arena) {
        MemorySegment b = VkImageMemoryBarrier.allocate(arena);
        VkImageMemoryBarrier.sType(b, Vulkan.VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER());
        VkImageMemoryBarrier.pNext(b, MemorySegment.NULL);
        VkImageMemoryBarrier.oldLayout(b, oldLayout);
        VkImageMemoryBarrier.newLayout(b, newLayout);
        VkImageMemoryBarrier.srcAccessMask(b, srcAccess);
        VkImageMemoryBarrier.dstAccessMask(b, dstAccess);
        VkImageMemoryBarrier.srcQueueFamilyIndex(b, -1);
        VkImageMemoryBarrier.dstQueueFamilyIndex(b, -1);
        VkImageMemoryBarrier.image(b, image);
        MemorySegment sr = VkImageMemoryBarrier.subresourceRange(b);
        VkImageSubresourceRange.aspectMask(sr, 1);
        VkImageSubresourceRange.baseMipLevel(sr, 0);
        VkImageSubresourceRange.levelCount(sr, mipLevels);
        VkImageSubresourceRange.baseArrayLayer(sr, 0);
        VkImageSubresourceRange.layerCount(sr, Math.max(1, layerCount));
        VulkanFastCmd.cmdPipelineBarrier(cmd.address(), srcStage, dstStage, 0, 0, 0L, 0, 0L, 1, b.address());
    }

    private MemorySegment createRepeat2DSampler(Arena arena) {
        MemorySegment samplerInfo = VkSamplerCreateInfo.allocate(arena);
        VkSamplerCreateInfo.sType(samplerInfo, Vulkan.VK_STRUCTURE_TYPE_SAMPLER_CREATE_INFO());
        VkSamplerCreateInfo.pNext(samplerInfo, MemorySegment.NULL);
        VkSamplerCreateInfo.flags(samplerInfo, 0);
        VkSamplerCreateInfo.magFilter(samplerInfo, 1 /* VK_FILTER_LINEAR */);
        VkSamplerCreateInfo.minFilter(samplerInfo, 1 /* VK_FILTER_LINEAR */);
        VkSamplerCreateInfo.mipmapMode(samplerInfo, 1 /* VK_SAMPLER_MIPMAP_MODE_LINEAR */);
        VkSamplerCreateInfo.addressModeU(samplerInfo, Vulkan.VK_SAMPLER_ADDRESS_MODE_REPEAT());
        VkSamplerCreateInfo.addressModeV(samplerInfo, Vulkan.VK_SAMPLER_ADDRESS_MODE_REPEAT());
        VkSamplerCreateInfo.addressModeW(samplerInfo, Vulkan.VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE());
        VkSamplerCreateInfo.mipLodBias(samplerInfo, 0.0f);
        VkSamplerCreateInfo.anisotropyEnable(samplerInfo, 0);
        VkSamplerCreateInfo.maxAnisotropy(samplerInfo, 1.0f);
        VkSamplerCreateInfo.compareEnable(samplerInfo, 0);
        VkSamplerCreateInfo.compareOp(samplerInfo, 0);
        VkSamplerCreateInfo.minLod(samplerInfo, 0.0f);
        VkSamplerCreateInfo.maxLod(samplerInfo, 13.0f);
        VkSamplerCreateInfo.borderColor(samplerInfo, 0);
        VkSamplerCreateInfo.unnormalizedCoordinates(samplerInfo, 0);

        MemorySegment pSampler = arena.allocate(Vulkan.C_POINTER);
        if (Vulkan.vkCreateSampler(device, samplerInfo, TbbVulkanCallbacks.callbacksSegment(), pSampler) == Vulkan.VK_SUCCESS()) {
            return MemorySegment.ofAddress(pSampler.get(ValueLayout.JAVA_LONG, 0));
        }
        return MemorySegment.NULL;
    }

    /**
     * Loads the native multi-layer 1K UASTC+Zstd KTX2 Nether Portal texture
     * ({@code /assets/jing_zero/textures/block/nether_portal.ktx2}, 8 layers x 11 mips) via {@code libktx},
     * transcodes to hardware {@code VK_FORMAT_BC7_SRGB_BLOCK}, and uploads all animation layers into a
     * {@code VK_IMAGE_VIEW_TYPE_2D_ARRAY} (Set 0 Binding 29) for cross-pixel optical-flow interpolation.
     * Falls back to PNG strip or a valid 1x1x8 deep-violet array so descriptor bindings never fail.
     */
    private long[] uploadNetherPortal2DArray() {
        // 1. Primary bare-metal KTX2 path (1024x1024 x 8 layers x 11 mips, UASTC+Zstd -> GPU BC7_SRGB)
        final String ktx2Path = "/assets/jing_zero/textures/block/nether_portal.ktx2";
        try {
            byte[] ktxBytes = null;
            try (InputStream in = getClass().getResourceAsStream(ktx2Path)) {
                if (in != null) ktxBytes = in.readAllBytes();
            }
            if (ktxBytes == null) {
                ktxBytes = ShadercCompiler.readDevWorkspaceFileBytes(ktx2Path);
            }
            if (ktxBytes != null && ktxBytes.length >= 80) {
                KtxLoader.ensureLoaded();
                try (Arena arena = TbbArena.ofConfined()) {
                    MemorySegment nativeBytes = arena.allocate(ktxBytes.length, 16L);
                    MemorySegment.copy(MemorySegment.ofArray(ktxBytes), 0L, nativeBytes, 0L, ktxBytes.length);
                    MemorySegment pTex = arena.allocate(ValueLayout.ADDRESS);
                    int cr = KTX.ktxTexture2_CreateFromMemory(
                            nativeBytes, ktxBytes.length, 1 /* KTX_TEXTURE_CREATE_LOAD_IMAGE_DATA_BIT */, pTex);
                    if (cr == 0) {
                        MemorySegment ktxTex = ktxTexture2.reinterpret(pTex.get(ValueLayout.ADDRESS, 0), arena, null);
                        try {
                            if (KTX.ktxTexture2_NeedsTranscoding(ktxTex)) {
                                int tr = KTX.ktxTexture2_TranscodeBasis(
                                        ktxTex, KTX.KTX_TTF_BC7_RGBA(), KTX.KTX_TF_HIGH_QUALITY());
                                if (tr != 0) {
                                    throw new IllegalStateException("UASTC->BC7 transcode failed: " + tr);
                                }
                            }
                            int texW = ktxTexture2.baseWidth(ktxTex);
                            int texH = ktxTexture2.baseHeight(ktxTex);
                            int levels = Math.max(1, ktxTexture2.numLevels(ktxTex));
                            int layers = Math.max(1, ktxTexture2.numLayers(ktxTex));
                            int vkFormat = 146; // VK_FORMAT_BC7_SRGB_BLOCK
                            long totalDataSize = ktxTexture2.dataSize(ktxTex);
                            MemorySegment dataPtr = ktxTexture2.pData(ktxTex).reinterpret(totalDataSize);

                            long[][] mipLayerOffsets = new long[levels][layers];
                            MemorySegment pOff = arena.allocate(ValueLayout.JAVA_LONG);
                            for (int m = 0; m < levels; m++) {
                                for (int l = 0; l < layers; l++) {
                                    KTX.ktxTexture2_GetImageOffset(ktxTex, m, l, 0, pOff);
                                    mipLayerOffsets[m][l] = pOff.get(ValueLayout.JAVA_LONG, 0);
                                }
                            }

                            VulkanContext ctx = VulkanContext.getInstance();
                            MemorySegment vkAlloc = TbbVulkanCallbacks.callbacksSegment();

                            MemorySegment imgInfo = VkImageCreateInfo.allocate(arena);
                            VkImageCreateInfo.sType(imgInfo, Vulkan.VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO());
                            VkImageCreateInfo.pNext(imgInfo, MemorySegment.NULL);
                            VkImageCreateInfo.flags(imgInfo, 0);
                            VkImageCreateInfo.imageType(imgInfo, 1 /* 2D */);
                            VkImageCreateInfo.format(imgInfo, vkFormat);
                            MemorySegment ext = VkImageCreateInfo.extent(imgInfo);
                            VkExtent3D.width(ext, texW);
                            VkExtent3D.height(ext, texH);
                            VkExtent3D.depth(ext, 1);
                            VkImageCreateInfo.mipLevels(imgInfo, levels);
                            VkImageCreateInfo.arrayLayers(imgInfo, layers);
                            VkImageCreateInfo.samples(imgInfo, 1);
                            VkImageCreateInfo.tiling(imgInfo, 0 /* OPTIMAL */);
                            VkImageCreateInfo.usage(imgInfo, 2 | 4 /* TRANSFER_DST | SAMPLED */);
                            VkImageCreateInfo.sharingMode(imgInfo, 0);
                            VkImageCreateInfo.queueFamilyIndexCount(imgInfo, 0);
                            VkImageCreateInfo.pQueueFamilyIndices(imgInfo, MemorySegment.NULL);
                            VkImageCreateInfo.initialLayout(imgInfo, 0);

                            MemorySegment pImg = arena.allocate(Vulkan.C_POINTER);
                            if (Vulkan.vkCreateImage(device, imgInfo, vkAlloc, pImg) == Vulkan.VK_SUCCESS()) {
                                MemorySegment image = MemorySegment.ofAddress(pImg.get(ValueLayout.JAVA_LONG, 0));
                                MemorySegment memReqs = VkMemoryRequirements.allocate(arena);
                                Vulkan.vkGetImageMemoryRequirements(device, image, memReqs);
                                long reqSize = VkMemoryRequirements.size(memReqs);
                                int memType = findMemoryType(VkMemoryRequirements.memoryTypeBits(memReqs), 1 /* DEVICE_LOCAL */);

                                MemorySegment allocInfo = VkMemoryAllocateInfo.allocate(arena);
                                VkMemoryAllocateInfo.sType(allocInfo, Vulkan.VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO());
                                VkMemoryAllocateInfo.pNext(allocInfo, MemorySegment.NULL);
                                VkMemoryAllocateInfo.allocationSize(allocInfo, reqSize);
                                VkMemoryAllocateInfo.memoryTypeIndex(allocInfo, memType);
                                MemorySegment pMem = arena.allocate(Vulkan.C_POINTER);
                                if (Vulkan.vkAllocateMemory(device, allocInfo, vkAlloc, pMem) == Vulkan.VK_SUCCESS()) {
                                    MemorySegment memory = MemorySegment.ofAddress(pMem.get(ValueLayout.JAVA_LONG, 0));
                                    Vulkan.vkBindImageMemory(device, image, memory, 0L);

                                    try (var staging = ctx.allocateBuffer(totalDataSize, 1 /* TRANSFER_SRC */, 2 | 4)) {
                                        staging.copyFrom(dataPtr, totalDataSize);
                                        ctx.submitOneShotCommand((cmd, cmdArena) -> {
                                            transitionImageLayers(cmd, image, 0, 7 /* TRANSFER_DST */, 0, 0x1000,
                                                    1 /* TOP */, 0x1000 /* TRANSFER */, levels, layers, cmdArena);

                                            int regionCount = levels * layers;
                                            MemorySegment regions = VkBufferImageCopy.allocateArray(regionCount, cmdArena);
                                            int rIdx = 0;
                                            for (int m = 0; m < levels; m++) {
                                                int mw = Math.max(1, texW >> m);
                                                int mh = Math.max(1, texH >> m);
                                                for (int l = 0; l < layers; l++) {
                                                    MemorySegment r = VkBufferImageCopy.asSlice(regions, rIdx++);
                                                    VkBufferImageCopy.bufferOffset(r, mipLayerOffsets[m][l]);
                                                    VkBufferImageCopy.bufferRowLength(r, 0);
                                                    VkBufferImageCopy.bufferImageHeight(r, 0);
                                                    MemorySegment sub = VkBufferImageCopy.imageSubresource(r);
                                                    VkImageSubresourceLayers.aspectMask(sub, 1);
                                                    VkImageSubresourceLayers.mipLevel(sub, m);
                                                    VkImageSubresourceLayers.baseArrayLayer(sub, l);
                                                    VkImageSubresourceLayers.layerCount(sub, 1);
                                                    MemorySegment off = VkBufferImageCopy.imageOffset(r);
                                                    VkOffset3D.x(off, 0);
                                                    VkOffset3D.y(off, 0);
                                                    VkOffset3D.z(off, 0);
                                                    MemorySegment iExt = VkBufferImageCopy.imageExtent(r);
                                                    VkExtent3D.width(iExt, mw);
                                                    VkExtent3D.height(iExt, mh);
                                                    VkExtent3D.depth(iExt, 1);
                                                }
                                            }
                                            VulkanFastCmd.cmdCopyBufferToImage(cmd.address(), staging.buffer().address(), image.address(),
                                                    7 /* TRANSFER_DST_OPTIMAL */, regionCount, regions.address());
                                            int dstStages = (hwRtSupported ? 0x00200000 /* RT */ : 0) | 0x00000800 /* COMPUTE */ | 0x80 /* FRAG */;
                                            transitionImageLayers(cmd, image, 7, 5 /* SHADER_READ_ONLY */, 0x1000, 0x20,
                                                    0x1000, dstStages, levels, layers, cmdArena);
                                        });
                                    }

                                    MemorySegment viewInfo = VkImageViewCreateInfo.allocate(arena);
                                    VkImageViewCreateInfo.sType(viewInfo, Vulkan.VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO());
                                    VkImageViewCreateInfo.pNext(viewInfo, MemorySegment.NULL);
                                    VkImageViewCreateInfo.flags(viewInfo, 0);
                                    VkImageViewCreateInfo.image(viewInfo, image);
                                    VkImageViewCreateInfo.viewType(viewInfo, 4 /* VK_IMAGE_VIEW_TYPE_2D_ARRAY */);
                                    VkImageViewCreateInfo.format(viewInfo, vkFormat);
                                    MemorySegment sr = VkImageViewCreateInfo.subresourceRange(viewInfo);
                                    VkImageSubresourceRange.aspectMask(sr, 1);
                                    VkImageSubresourceRange.baseMipLevel(sr, 0);
                                    VkImageSubresourceRange.levelCount(sr, levels);
                                    VkImageSubresourceRange.baseArrayLayer(sr, 0);
                                    VkImageSubresourceRange.layerCount(sr, layers);

                                    MemorySegment pView = arena.allocate(Vulkan.C_POINTER);
                                    if (Vulkan.vkCreateImageView(device, viewInfo, vkAlloc, pView) == Vulkan.VK_SUCCESS()) {
                                        MemorySegment view = MemorySegment.ofAddress(pView.get(ValueLayout.JAVA_LONG, 0));
                                        LOGGER.info("[ShaderSystem] Loaded native KTX2 Nether Portal 2DArray '{}' ({}x{} x {} layers x {} mips, BC7_SRGB, {} KB VRAM).",
                                                ktx2Path, texW, texH, layers, levels, totalDataSize / 1024L);
                                        return new long[]{image.address(), memory.address(), view.address()};
                                    }
                                }
                            }
                        } finally {
                            KTX.ktxTexture2_Destroy(ktxTex);
                        }
                    }
                }
            }
        } catch (Throwable t) {
            LOGGER.warn("[ShaderSystem] KTX2 Nether Portal load fallback ({}): {}", ktx2Path, t.getMessage());
        }

        // 2. Fallback PNG strip / 1x1x8 deep-violet dummy so Binding 29 is always valid
        final String[] candidatePaths = {
                "/assets/minecraft/textures/block/nether_portal.png"
        };
        int frameSize = 1;
        int frameCount = 8;
        byte[] rgbaLayers = null;
        String loadedFrom = "fallback-1x1x8";

        for (String path : candidatePaths) {
            try {
                byte[] pngBytes = null;
                try (InputStream in = getClass().getResourceAsStream(path)) {
                    if (in != null) pngBytes = in.readAllBytes();
                }
                if (pngBytes == null) {
                    pngBytes = ShadercCompiler.readDevWorkspaceFileBytes(path);
                }
                if (pngBytes == null || pngBytes.length < 64) continue;

                java.awt.image.BufferedImage src = javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(pngBytes));
                if (src == null || src.getWidth() < 16 || src.getHeight() < src.getWidth()) continue;

                int rawW = src.getWidth();
                int rawFrames = Math.max(1, Math.min(32, src.getHeight() / rawW));
                int targetDim = Math.min(512, rawW);
                rgbaLayers = new byte[rawFrames * targetDim * targetDim * 4];

                java.awt.image.BufferedImage scaled = new java.awt.image.BufferedImage(
                        targetDim, targetDim, java.awt.image.BufferedImage.TYPE_INT_ARGB);
                java.awt.Graphics2D g2 = scaled.createGraphics();
                g2.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION,
                        java.awt.RenderingHints.VALUE_INTERPOLATION_BICUBIC);
                g2.setRenderingHint(java.awt.RenderingHints.KEY_RENDERING,
                        java.awt.RenderingHints.VALUE_RENDER_QUALITY);
                int[] rowBuf = new int[targetDim * targetDim];
                for (int f = 0; f < rawFrames; f++) {
                    g2.setComposite(java.awt.AlphaComposite.Src);
                    g2.drawImage(src, 0, 0, targetDim, targetDim,
                            0, f * rawW, rawW, (f + 1) * rawW, null);
                    scaled.getRGB(0, 0, targetDim, targetDim, rowBuf, 0, targetDim);
                    int baseOff = f * targetDim * targetDim * 4;
                    for (int p = 0; p < rowBuf.length; p++) {
                        int argb = rowBuf[p];
                        int o = baseOff + (p << 2);
                        rgbaLayers[o] = (byte) ((argb >> 16) & 0xFF);
                        rgbaLayers[o + 1] = (byte) ((argb >> 8) & 0xFF);
                        rgbaLayers[o + 2] = (byte) (argb & 0xFF);
                        rgbaLayers[o + 3] = (byte) ((argb >> 24) & 0xFF);
                    }
                }
                g2.dispose();
                frameSize = targetDim;
                frameCount = rawFrames;
                loadedFrom = path;
                break;
            } catch (Throwable t) {
                LOGGER.warn("[ShaderSystem] Portal strip decode skipped for '{}': {}", path, t.getMessage());
            }
        }

        if (rgbaLayers == null) {
            frameSize = 1;
            frameCount = 8;
            rgbaLayers = new byte[frameCount * 4];
            for (int f = 0; f < frameCount; f++) {
                rgbaLayers[f * 4] = (byte) 142;
                rgbaLayers[f * 4 + 1] = (byte) 38;
                rgbaLayers[f * 4 + 2] = (byte) 224;
                rgbaLayers[f * 4 + 3] = (byte) 215;
            }
        }

        final int uploadDim = frameSize;
        final int uploadLayers = frameCount;
        final long totalBytes = rgbaLayers.length;
        try (Arena arena = TbbArena.ofConfined()) {
            VulkanContext ctx = VulkanContext.getInstance();
            MemorySegment vkAlloc = TbbVulkanCallbacks.callbacksSegment();
            int vkFormat = 43; // VK_FORMAT_R8G8B8A8_SRGB

            MemorySegment imgInfo = VkImageCreateInfo.allocate(arena);
            VkImageCreateInfo.sType(imgInfo, Vulkan.VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO());
            VkImageCreateInfo.pNext(imgInfo, MemorySegment.NULL);
            VkImageCreateInfo.flags(imgInfo, 0);
            VkImageCreateInfo.imageType(imgInfo, 1 /* 2D */);
            VkImageCreateInfo.format(imgInfo, vkFormat);
            MemorySegment ext = VkImageCreateInfo.extent(imgInfo);
            VkExtent3D.width(ext, uploadDim);
            VkExtent3D.height(ext, uploadDim);
            VkExtent3D.depth(ext, 1);
            VkImageCreateInfo.mipLevels(imgInfo, 1);
            VkImageCreateInfo.arrayLayers(imgInfo, uploadLayers);
            VkImageCreateInfo.samples(imgInfo, 1);
            VkImageCreateInfo.tiling(imgInfo, 0 /* OPTIMAL */);
            VkImageCreateInfo.usage(imgInfo, 2 | 4 /* TRANSFER_DST | SAMPLED */);
            VkImageCreateInfo.sharingMode(imgInfo, 0);
            VkImageCreateInfo.queueFamilyIndexCount(imgInfo, 0);
            VkImageCreateInfo.pQueueFamilyIndices(imgInfo, MemorySegment.NULL);
            VkImageCreateInfo.initialLayout(imgInfo, 0);

            MemorySegment pImg = arena.allocate(Vulkan.C_POINTER);
            if (Vulkan.vkCreateImage(device, imgInfo, vkAlloc, pImg) != Vulkan.VK_SUCCESS()) return null;
            MemorySegment image = MemorySegment.ofAddress(pImg.get(ValueLayout.JAVA_LONG, 0));

            MemorySegment memReqs = VkMemoryRequirements.allocate(arena);
            Vulkan.vkGetImageMemoryRequirements(device, image, memReqs);
            long reqSize = VkMemoryRequirements.size(memReqs);
            int memType = findMemoryType(VkMemoryRequirements.memoryTypeBits(memReqs), 1 /* DEVICE_LOCAL */);

            MemorySegment allocInfo = VkMemoryAllocateInfo.allocate(arena);
            VkMemoryAllocateInfo.sType(allocInfo, Vulkan.VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO());
            VkMemoryAllocateInfo.pNext(allocInfo, MemorySegment.NULL);
            VkMemoryAllocateInfo.allocationSize(allocInfo, reqSize);
            VkMemoryAllocateInfo.memoryTypeIndex(allocInfo, memType);
            MemorySegment pMem = arena.allocate(Vulkan.C_POINTER);
            if (Vulkan.vkAllocateMemory(device, allocInfo, vkAlloc, pMem) != Vulkan.VK_SUCCESS()) return null;
            MemorySegment memory = MemorySegment.ofAddress(pMem.get(ValueLayout.JAVA_LONG, 0));
            Vulkan.vkBindImageMemory(device, image, memory, 0L);

            try (var staging = ctx.allocateBuffer(totalBytes, 1 /* TRANSFER_SRC */, 2 | 4 /* HOST_VISIBLE | HOST_COHERENT */)) {
                staging.copyFrom(MemorySegment.ofArray(rgbaLayers), totalBytes);
                ctx.submitOneShotCommand((cmd, cmdArena) -> {
                    transitionImageLayers(cmd, image, 0, 7 /* TRANSFER_DST */, 0, 0x1000,
                            1 /* TOP */, 0x1000 /* TRANSFER */, 1, uploadLayers, cmdArena);

                    MemorySegment r = VkBufferImageCopy.allocate(cmdArena);
                    VkBufferImageCopy.bufferOffset(r, 0L);
                    VkBufferImageCopy.bufferRowLength(r, 0);
                    VkBufferImageCopy.bufferImageHeight(r, 0);
                    MemorySegment sub = VkBufferImageCopy.imageSubresource(r);
                    VkImageSubresourceLayers.aspectMask(sub, 1);
                    VkImageSubresourceLayers.mipLevel(sub, 0);
                    VkImageSubresourceLayers.baseArrayLayer(sub, 0);
                    VkImageSubresourceLayers.layerCount(sub, uploadLayers);
                    MemorySegment off = VkBufferImageCopy.imageOffset(r);
                    VkOffset3D.x(off, 0);
                    VkOffset3D.y(off, 0);
                    VkOffset3D.z(off, 0);
                    MemorySegment iExt = VkBufferImageCopy.imageExtent(r);
                    VkExtent3D.width(iExt, uploadDim);
                    VkExtent3D.height(iExt, uploadDim);
                    VkExtent3D.depth(iExt, 1);

                    VulkanFastCmd.cmdCopyBufferToImage(cmd.address(), staging.buffer().address(), image.address(),
                            7 /* TRANSFER_DST_OPTIMAL */, 1, r.address());
                    int dstStages = (hwRtSupported ? 0x00200000 /* RT */ : 0) | 0x00000800 /* COMPUTE */ | 0x80 /* FRAG */;
                    transitionImageLayers(cmd, image, 7, 5 /* SHADER_READ_ONLY */, 0x1000, 0x20,
                            0x1000, dstStages, 1, uploadLayers, cmdArena);
                });
            }

            MemorySegment viewInfo = VkImageViewCreateInfo.allocate(arena);
            VkImageViewCreateInfo.sType(viewInfo, Vulkan.VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO());
            VkImageViewCreateInfo.pNext(viewInfo, MemorySegment.NULL);
            VkImageViewCreateInfo.flags(viewInfo, 0);
            VkImageViewCreateInfo.image(viewInfo, image);
            VkImageViewCreateInfo.viewType(viewInfo, 4 /* VK_IMAGE_VIEW_TYPE_2D_ARRAY */);
            VkImageViewCreateInfo.format(viewInfo, vkFormat);
            MemorySegment sr = VkImageViewCreateInfo.subresourceRange(viewInfo);
            VkImageSubresourceRange.aspectMask(sr, 1);
            VkImageSubresourceRange.baseMipLevel(sr, 0);
            VkImageSubresourceRange.levelCount(sr, 1);
            VkImageSubresourceRange.baseArrayLayer(sr, 0);
            VkImageSubresourceRange.layerCount(sr, uploadLayers);

            MemorySegment pView = arena.allocate(Vulkan.C_POINTER);
            if (Vulkan.vkCreateImageView(device, viewInfo, vkAlloc, pView) != Vulkan.VK_SUCCESS()) return null;
            MemorySegment view = MemorySegment.ofAddress(pView.get(ValueLayout.JAVA_LONG, 0));

            LOGGER.info("[ShaderSystem] Loaded Nether Portal Optical-Flow 2DArray '{}' ({}x{} x {} frames, {} KB VRAM).",
                    loadedFrom, uploadDim, uploadDim, uploadLayers, totalBytes / 1024L);
            return new long[]{image.address(), memory.address(), view.address()};
        } catch (Throwable t) {
            LOGGER.warn("[ShaderSystem] Failed uploading Nether Portal 2DArray: {}", t.getMessage());
            return null;
        }
    }

    public float[] getCachedHeldLight8() {
        return cachedHeldLight8;
    }

    public float[] getCachedDynLightsPosRad32() {
        return cachedDynLightsPosRad32;
    }

    public float[] getCachedDynLightsColPow32() {
        return cachedDynLightsColPow32;
    }

    /**
     * Scans nearby placed emissive blocks around the camera (throttled ~5x/sec, zero stutter) and fills
     * the 16 closest colored RGB point light slots (sorted nearest-first) for HWRT/Compute PT, while
     * mirroring the closest 8 slots into {@code cachedDynLightsPosRad32/ColPow32} for Mode 2 Rasterize.
     */
    private void refreshNearbyColoredBlockLights(net.minecraft.client.Minecraft mc, float camX, float camY, float camZ) {
        long nowNs = System.nanoTime();
        if (nowNs - lastColoredLightScanNanos < 200_000_000L) {
            return;
        }
        lastColoredLightScanNanos = nowNs;
        java.util.Arrays.fill(cachedDynLightsPosRad64, 0.0f);
        java.util.Arrays.fill(cachedDynLightsColPow64, 0.0f);
        java.util.Arrays.fill(cachedDynLightsPosRad32, 0.0f);
        java.util.Arrays.fill(cachedDynLightsColPow32, 0.0f);
        if (mc == null || mc.level == null) {
            return;
        }
        final int cx = (int) Math.floor(camX);
        final int cy = (int) Math.floor(camY);
        final int cz = (int) Math.floor(camZ);
        final int rad = 22;
        final int yRad = 10;
        final int maxLights = 16;
        float[] bestDistSq = new float[maxLights];
        java.util.Arrays.fill(bestDistSq, Float.MAX_VALUE);
        net.minecraft.core.BlockPos.MutableBlockPos mpos = new net.minecraft.core.BlockPos.MutableBlockPos();
        net.minecraft.core.BlockPos.MutableBlockPos npos = new net.minecraft.core.BlockPos.MutableBlockPos();
        net.minecraft.world.level.Level lvl = mc.level;
        float[] spec = new float[5];
        for (int dy = -yRad; dy <= yRad; dy += 1) {
            int y = cy + dy;
            if (y < lvl.getMinBuildHeight() || y >= lvl.getMaxBuildHeight()) continue;
            for (int dz = -rad; dz <= rad; dz += 1) {
                int z = cz + dz;
                for (int dx = -rad; dx <= rad; dx += 1) {
                    int x = cx + dx;
                    mpos.set(x, y, z);
                    var st = lvl.getBlockState(mpos);
                    int emit = st.getLightEmission();
                    if (emit < 3) continue;
                    if (!classifyBlockLightColor(st.getBlock(), emit, spec)) continue;
                    float wx = x + 0.5f, wy = y + 0.5f, wz = z + 0.5f;
                    // Floor-recessed emitter under a stained-glass block: elevate near top face so shadow rays
                    // enter the stained glass above without self-clipping the opaque floor lip
                    if (y + 1 < lvl.getMaxBuildHeight()) {
                        npos.set(x, y + 1, z);
                        var above = lvl.getBlockState(npos);
                        if (above.getBlock() instanceof net.minecraft.world.level.block.HalfTransparentBlock
                                || above.is(net.minecraft.world.level.block.Blocks.TINTED_GLASS)) {
                            boolean buriedSides =
                                    lvl.getBlockState(npos.set(x + 1, y, z)).canOcclude()
                                            && lvl.getBlockState(npos.set(x - 1, y, z)).canOcclude()
                                            && lvl.getBlockState(npos.set(x, y, z + 1)).canOcclude()
                                            && lvl.getBlockState(npos.set(x, y, z - 1)).canOcclude();
                            if (buriedSides) {
                                wy = y + 0.96f;
                            }
                        }
                    }
                    float d2 = (wx - camX) * (wx - camX) + (wy - camY) * (wy - camY) + (wz - camZ) * (wz - camZ);
                    int worst = 0;
                    for (int k = 1; k < maxLights; k++) {
                        if (bestDistSq[k] > bestDistSq[worst]) worst = k;
                    }
                    if (d2 < bestDistSq[worst]) {
                        // Only skip near-duplicate emitter of the SAME color within 1.2m so adjacent distinct lights stay sharp
                        boolean dup = false;
                        for (int k = 0; k < maxLights; k++) {
                            if (bestDistSq[k] < Float.MAX_VALUE) {
                                float ex = cachedDynLightsPosRad64[k * 4] - wx;
                                float ey = cachedDynLightsPosRad64[k * 4 + 1] - wy;
                                float ez = cachedDynLightsPosRad64[k * 4 + 2] - wz;
                                if (ex * ex + ey * ey + ez * ez < 1.44f) {
                                    float cr = Math.abs(cachedDynLightsColPow64[k * 4] - spec[1]);
                                    float cg = Math.abs(cachedDynLightsColPow64[k * 4 + 1] - spec[2]);
                                    float cb = Math.abs(cachedDynLightsColPow64[k * 4 + 2] - spec[3]);
                                    if (cr + cg + cb < 0.25f) {
                                        dup = true;
                                        break;
                                    }
                                }
                            }
                        }
                        if (!dup) {
                            bestDistSq[worst] = d2;
                            cachedDynLightsPosRad64[worst * 4] = wx;
                            cachedDynLightsPosRad64[worst * 4 + 1] = wy;
                            cachedDynLightsPosRad64[worst * 4 + 2] = wz;
                            cachedDynLightsPosRad64[worst * 4 + 3] = spec[0];
                            cachedDynLightsColPow64[worst * 4] = spec[1];
                            cachedDynLightsColPow64[worst * 4 + 1] = spec[2];
                            cachedDynLightsColPow64[worst * 4 + 2] = spec[3];
                            cachedDynLightsColPow64[worst * 4 + 3] = spec[4];
                        }
                    }
                }
            }
        }
        // Sort active lights ascending by distance from camera so slots 0..7 are always the closest 8
        for (int i = 0; i < maxLights - 1; i++) {
            int minIdx = i;
            for (int j = i + 1; j < maxLights; j++) {
                if (bestDistSq[j] < bestDistSq[minIdx]) minIdx = j;
            }
            if (minIdx != i) {
                float tmpD = bestDistSq[i];
                bestDistSq[i] = bestDistSq[minIdx];
                bestDistSq[minIdx] = tmpD;
                for (int c = 0; c < 4; c++) {
                    float tp = cachedDynLightsPosRad64[i * 4 + c];
                    cachedDynLightsPosRad64[i * 4 + c] = cachedDynLightsPosRad64[minIdx * 4 + c];
                    cachedDynLightsPosRad64[minIdx * 4 + c] = tp;
                    float tc = cachedDynLightsColPow64[i * 4 + c];
                    cachedDynLightsColPow64[i * 4 + c] = cachedDynLightsColPow64[minIdx * 4 + c];
                    cachedDynLightsColPow64[minIdx * 4 + c] = tc;
                }
            }
        }
        System.arraycopy(cachedDynLightsPosRad64, 0, cachedDynLightsPosRad32, 0, 32);
        System.arraycopy(cachedDynLightsColPow64, 0, cachedDynLightsColPow32, 0, 32);
    }

    private void initSkyboxes() {
        try (Arena arena = TbbArena.ofConfined()) {
            skySampler = createLinearSampler(arena, Vulkan.VK_SAMPLER_ADDRESS_MODE_REPEAT());
            moonSampler = createLinearSampler(arena, Vulkan.VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE());
            portalSampler = createRepeat2DSampler(arena);

            long[] dayHandles = uploadKtx2Skybox("/assets/jing_zero/textures/sky/skybox_day_4k.ktx2");
            if (dayHandles != null) {
                daySkyImage = MemorySegment.ofAddress(dayHandles[0]);
                daySkyMemory = MemorySegment.ofAddress(dayHandles[1]);
                daySkyView = MemorySegment.ofAddress(dayHandles[2]);
            }

            long[] nightHandles = uploadKtx2Skybox("/assets/jing_zero/textures/sky/skybox_night_4k.ktx2");
            if (nightHandles != null) {
                nightSkyImage = MemorySegment.ofAddress(nightHandles[0]);
                nightSkyMemory = MemorySegment.ofAddress(nightHandles[1]);
                nightSkyView = MemorySegment.ofAddress(nightHandles[2]);
            }

            long[] endHandles = uploadKtx2Skybox("/assets/jing_zero/textures/sky/skybox_end_4k.ktx2");
            if (endHandles != null) {
                endSkyImage = MemorySegment.ofAddress(endHandles[0]);
                endSkyMemory = MemorySegment.ofAddress(endHandles[1]);
                endSkyView = MemorySegment.ofAddress(endHandles[2]);
            }

            long[] netherHandles = uploadKtx2Skybox("/assets/jing_zero/textures/sky/skybox_nether_4k.ktx2");
            if (netherHandles != null) {
                netherSkyImage = MemorySegment.ofAddress(netherHandles[0]);
                netherSkyMemory = MemorySegment.ofAddress(netherHandles[1]);
                netherSkyView = MemorySegment.ofAddress(netherHandles[2]);
                LOGGER.info("[ShaderSystem] Loaded seamless 4K Nether panorama (skybox_nether_4k.ktx2)!");
            }

            long[] moonHandles = uploadKtx2Skybox("/assets/jing_zero/textures/sky/moon.ktx2");
            if (moonHandles != null) {
                moonImage = MemorySegment.ofAddress(moonHandles[0]);
                moonMemory = MemorySegment.ofAddress(moonHandles[1]);
                moonView = MemorySegment.ofAddress(moonHandles[2]);
                VulkanTextureManager.getInstance().bindMoonCustomView(moonView, moonSampler);
            }

            long[] portalHandles = uploadNetherPortal2DArray();
            if (portalHandles != null) {
                netherPortalImage = MemorySegment.ofAddress(portalHandles[0]);
                netherPortalMemory = MemorySegment.ofAddress(portalHandles[1]);
                netherPortalView = MemorySegment.ofAddress(portalHandles[2]);
            }
        } catch (Throwable t) {
            LOGGER.warn("[ShaderSystem] KTX2 Skybox initialization warning: {}", t.getMessage());
        }
    }

    private void createDescriptorLayoutsAndPool(Arena arena, boolean includeRtAsBinding) {
        MemorySegment vkAlloc = TbbVulkanCallbacks.callbacksSegment();
        int rtStages = 0x00000100 | 0x00000200 | 0x00000400 | 0x00000800; // RAYGEN | ANY_HIT | CLOSEST_HIT | MISS

        // Set 0: bindings 0..23 on RT GPUs, or 1..23 (pure COMPUTE, zero AS descriptor) on non-RT GPUs!
        int[] types = {
                1000150000, // 0: VK_DESCRIPTOR_TYPE_ACCELERATION_STRUCTURE_KHR (RT GPUs only)
                6,          // 1: UNIFORM_BUFFER (CameraUBO)
                3, 3, 3, 3, // 2..5: STORAGE_IMAGE (G-Buffer)
                1, 1,       // 6..7: COMBINED_IMAGE_SAMPLER (Day/Night Skybox)
                7,          // 8: STORAGE_BUFFER (InstanceGeometrySSBO)
                1,          // 9: COMBINED_IMAGE_SAMPLER (Single 2K BC6H Moon)
                1,          // 10: COMBINED_IMAGE_SAMPLER (End Panorama Skybox)
                3,          // 11: STORAGE_IMAGE (imgHwrtDepth R32_SFLOAT Z-Buffer)
                1,          // 12: COMBINED_IMAGE_SAMPLER (Navier-Stokes Visual Fluid Simulation)
                3, 3,       // 13..14: STORAGE_IMAGE (ReSTIR DI/GI Reservoir Ping-Pong A/B)
                3, 3,       // 15..16: STORAGE_IMAGE (imgReactiveMask R8, imgCurrentSpecular RGBA16F)
                1, 1, 1, 1, // 17..20: COMBINED_IMAGE_SAMPLER (Hybrid Meshlet Primary G-Buffer MRT 0..3)
                7,          // 21: STORAGE_BUFFER (IrradianceBrickCacheSSBO 32x16x32)
                1,          // 22: COMBINED_IMAGE_SAMPLER (OpenVKL 3D Atmosphere Volume)
                1,          // 23: COMBINED_IMAGE_SAMPLER (Hardware Meshlet 2048x2048 D32F Sun Shadow Map PCF)
                1,          // 24: COMBINED_IMAGE_SAMPLER (Seamless 4K Nether Panorama Skybox)
                3, 3, 3, 3, // 25..28: STORAGE_IMAGE (DLSS-RR Linear DiffuseAlbedo, SpecularAlbedo, NormalRoughness, SpecHitDist)
                1           // 29: COMBINED_IMAGE_SAMPLER (Nether Portal 8-Frame 2DArray for Cross-Pixel Optical-Flow Shader)
        };
        int startIdx = includeRtAsBinding ? 0 : 1;
        int bindCount = types.length - startIdx;
        MemorySegment bindings = VkDescriptorSetLayoutBinding.allocateArray(bindCount, arena);
        for (int i = startIdx; i < types.length; i++) {
            MemorySegment b = VkDescriptorSetLayoutBinding.asSlice(bindings, i - startIdx);
            VkDescriptorSetLayoutBinding.binding(b, i);
            VkDescriptorSetLayoutBinding.descriptorType(b, types[i]);
            VkDescriptorSetLayoutBinding.descriptorCount(b, 1);
            int stageMask = includeRtAsBinding
                    ? (i == 0
                    ? (rtStages | (VulkanContext.getInstance().isRayQueryEnabled() ? 0x00000020 /* COMPUTE ray_query */ : 0))
                    : (rtStages | 0x00000020 /* COMPUTE */))
                    : 0x00000020 /* COMPUTE ONLY */;
            VkDescriptorSetLayoutBinding.stageFlags(b, stageMask);
            VkDescriptorSetLayoutBinding.pImmutableSamplers(b, MemorySegment.NULL);
        }
        MemorySegment layoutInfo = VkDescriptorSetLayoutCreateInfo.allocate(arena);
        VkDescriptorSetLayoutCreateInfo.sType(layoutInfo, Vulkan.VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO());
        VkDescriptorSetLayoutCreateInfo.pNext(layoutInfo, MemorySegment.NULL);
        VkDescriptorSetLayoutCreateInfo.flags(layoutInfo, 0);
        VkDescriptorSetLayoutCreateInfo.bindingCount(layoutInfo, bindCount);
        VkDescriptorSetLayoutCreateInfo.pBindings(layoutInfo, bindings);
        MemorySegment pLayout = arena.allocate(Vulkan.C_POINTER);
        Vulkan.vkCreateDescriptorSetLayout(device, layoutInfo, vkAlloc, pLayout);
        this.set0Layout = MemorySegment.ofAddress(pLayout.get(ValueLayout.JAVA_LONG, 0));

        // Denoiser Set 0: 12 bindings (0..6 storage images, 7 inHdrMipPyramid sampler, 8..11 fastHistory/reactive/currSpec/histSpec storage images)
        int[] dTypes = {3, 3, 3, 3, 3, 3, 3, 1, 3, 3, 3, 3};
        MemorySegment dBindings = VkDescriptorSetLayoutBinding.allocateArray(dTypes.length, arena);
        for (int i = 0; i < dTypes.length; i++) {
            MemorySegment b = VkDescriptorSetLayoutBinding.asSlice(dBindings, i);
            VkDescriptorSetLayoutBinding.binding(b, i);
            VkDescriptorSetLayoutBinding.descriptorType(b, dTypes[i]);
            VkDescriptorSetLayoutBinding.descriptorCount(b, 1);
            VkDescriptorSetLayoutBinding.stageFlags(b, 0x00000020 /* COMPUTE */);
            VkDescriptorSetLayoutBinding.pImmutableSamplers(b, MemorySegment.NULL);
        }

        VkDescriptorSetLayoutCreateInfo.bindingCount(layoutInfo, dTypes.length);
        VkDescriptorSetLayoutCreateInfo.pBindings(layoutInfo, dBindings);
        Vulkan.vkCreateDescriptorSetLayout(device, layoutInfo, vkAlloc, pLayout);
        this.denoiserSetLayout = MemorySegment.ofAddress(pLayout.get(ValueLayout.JAVA_LONG, 0));

        // Fluid Navier-Stokes Set 0: 2 storage images (binding 0 = readonly uFluidIn, binding 1 = writeonly uFluidOut)
        MemorySegment fBindings = VkDescriptorSetLayoutBinding.allocateArray(2, arena);
        for (int i = 0; i < 2; i++) {
            MemorySegment b = VkDescriptorSetLayoutBinding.asSlice(fBindings, i);
            VkDescriptorSetLayoutBinding.binding(b, i);
            VkDescriptorSetLayoutBinding.descriptorType(b, 3 /* STORAGE_IMAGE */);
            VkDescriptorSetLayoutBinding.descriptorCount(b, 1);
            VkDescriptorSetLayoutBinding.stageFlags(b, 0x00000020 /* COMPUTE */);
            VkDescriptorSetLayoutBinding.pImmutableSamplers(b, MemorySegment.NULL);
        }
        VkDescriptorSetLayoutCreateInfo.bindingCount(layoutInfo, 2);
        VkDescriptorSetLayoutCreateInfo.pBindings(layoutInfo, fBindings);
        Vulkan.vkCreateDescriptorSetLayout(device, layoutInfo, vkAlloc, pLayout);
        this.fluidSetLayout = MemorySegment.ofAddress(pLayout.get(ValueLayout.JAVA_LONG, 0));

        // Pool (double-buffered Set 0 + 2 Ping-Pong Denoiser sets + 2 Ping-Pong Fluid NS sets)
        int poolTypeCount = includeRtAsBinding ? 5 : 4;
        MemorySegment poolSizes = VkDescriptorPoolSize.allocateArray(poolTypeCount, arena);
        int[] pTypes = includeRtAsBinding ? new int[]{1000150000, 6, 3, 1, 7} : new int[]{6, 3, 1, 7};
        int[] pCounts = includeRtAsBinding
                ? new int[]{FRAME_SLOTS, FRAME_SLOTS, 13 * FRAME_SLOTS + 26, 13 * FRAME_SLOTS + 2, 2 * FRAME_SLOTS}
                : new int[]{FRAME_SLOTS, 13 * FRAME_SLOTS + 26, 13 * FRAME_SLOTS + 2, 2 * FRAME_SLOTS};
        for (int i = 0; i < poolTypeCount; i++) {
            MemorySegment s = VkDescriptorPoolSize.asSlice(poolSizes, i);
            VkDescriptorPoolSize.type(s, pTypes[i]);
            VkDescriptorPoolSize.descriptorCount(s, pCounts[i]);
        }
        MemorySegment poolInfo = VkDescriptorPoolCreateInfo.allocate(arena);
        VkDescriptorPoolCreateInfo.sType(poolInfo, Vulkan.VK_STRUCTURE_TYPE_DESCRIPTOR_POOL_CREATE_INFO());
        VkDescriptorPoolCreateInfo.pNext(poolInfo, MemorySegment.NULL);
        VkDescriptorPoolCreateInfo.flags(poolInfo, 0);
        VkDescriptorPoolCreateInfo.maxSets(poolInfo, FRAME_SLOTS + 4);
        VkDescriptorPoolCreateInfo.poolSizeCount(poolInfo, poolTypeCount);
        VkDescriptorPoolCreateInfo.pPoolSizes(poolInfo, poolSizes);
        MemorySegment pPool = arena.allocate(Vulkan.C_POINTER);
        Vulkan.vkCreateDescriptorPool(device, poolInfo, vkAlloc, pPool);
        this.descriptorPool = MemorySegment.ofAddress(pPool.get(ValueLayout.JAVA_LONG, 0));

        MemorySegment pSetLayouts = arena.allocate(ValueLayout.JAVA_LONG, FRAME_SLOTS + 4);
        for (int s = 0; s < FRAME_SLOTS; s++) {
            pSetLayouts.setAtIndex(ValueLayout.JAVA_LONG, s, set0Layout.address());
        }
        pSetLayouts.setAtIndex(ValueLayout.JAVA_LONG, FRAME_SLOTS, denoiserSetLayout.address());
        pSetLayouts.setAtIndex(ValueLayout.JAVA_LONG, FRAME_SLOTS + 1, denoiserSetLayout.address());
        pSetLayouts.setAtIndex(ValueLayout.JAVA_LONG, FRAME_SLOTS + 2, fluidSetLayout.address());
        pSetLayouts.setAtIndex(ValueLayout.JAVA_LONG, FRAME_SLOTS + 3, fluidSetLayout.address());

        MemorySegment allocInfo = VkDescriptorSetAllocateInfo.allocate(arena);
        VkDescriptorSetAllocateInfo.sType(allocInfo, Vulkan.VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO());
        VkDescriptorSetAllocateInfo.pNext(allocInfo, MemorySegment.NULL);
        VkDescriptorSetAllocateInfo.descriptorPool(allocInfo, descriptorPool);
        VkDescriptorSetAllocateInfo.descriptorSetCount(allocInfo, FRAME_SLOTS + 4);
        VkDescriptorSetAllocateInfo.pSetLayouts(allocInfo, pSetLayouts);
        MemorySegment pSets = arena.allocate(ValueLayout.JAVA_LONG, FRAME_SLOTS + 4);
        Vulkan.vkAllocateDescriptorSets(device, allocInfo, pSets);
        for (int s = 0; s < FRAME_SLOTS; s++) {
            this.set0DescriptorSets[s] = MemorySegment.ofAddress(pSets.getAtIndex(ValueLayout.JAVA_LONG, s));
        }
        this.denoiserDescriptorSets[0] = MemorySegment.ofAddress(pSets.getAtIndex(ValueLayout.JAVA_LONG, FRAME_SLOTS));
        this.denoiserDescriptorSets[1] = MemorySegment.ofAddress(pSets.getAtIndex(ValueLayout.JAVA_LONG, FRAME_SLOTS + 1));
        this.fluidDescriptorSets[0] = MemorySegment.ofAddress(pSets.getAtIndex(ValueLayout.JAVA_LONG, FRAME_SLOTS + 2));
        this.fluidDescriptorSets[1] = MemorySegment.ofAddress(pSets.getAtIndex(ValueLayout.JAVA_LONG, FRAME_SLOTS + 3));
    }

    /**
     * Resolves real-time dynamic handheld point lighting for luminous items held in either hand
     * (main hand or off-hand, choosing the brighter light source and positioning it at the exact hand).
     * Returns float[8]: {posX, posY, posZ, radius, linearR, linearG, linearB, power}.
     */
    private static float[] resolvePlayerHeldItemLight(
            net.minecraft.client.Minecraft mc, float[] viewInv, float camX, float camY, float camZ) {
        float[] out = new float[8];
        if (mc == null || mc.player == null) {
            return out;
        }
        float[] mainSpec = classifyHeldItemLightSpec(mc.player.getMainHandItem());
        float[] offSpec = classifyHeldItemLightSpec(mc.player.getOffhandItem());
        boolean useOff = false;
        float[] best = mainSpec;
        if (offSpec != null && (best == null || offSpec[0] * offSpec[4] > best[0] * best[4])) {
            best = offSpec;
            useOff = true;
        }
        if (best == null || best[0] <= 0.05f) {
            return out;
        }
        // Camera right = col 0 (viewInv[0..2]), up = col 1 (viewInv[4..6]), forward = -col 2 (-viewInv[8..10])
        float rightSign = useOff ? -1.0f : 1.0f;
        if (mc.options != null && mc.options.mainHand().get() == net.minecraft.world.entity.HumanoidArm.LEFT) {
            rightSign = -rightSign;
        }
        float rX = viewInv[0], rY = viewInv[1], rZ = viewInv[2];
        float uX = viewInv[4], uY = viewInv[5], uZ = viewInv[6];
        float fX = -viewInv[8], fY = -viewInv[9], fZ = -viewInv[10];
        out[0] = camX + fX * 0.42f + rX * (0.34f * rightSign) - uX * 0.16f;
        out[1] = camY + fY * 0.42f + rY * (0.34f * rightSign) - uY * 0.16f;
        out[2] = camZ + fZ * 0.42f + rZ * (0.34f * rightSign) - uZ * 0.16f;
        out[3] = best[0]; // radius
        out[4] = best[1]; // linear R
        out[5] = best[2]; // linear G
        out[6] = best[3]; // linear B
        out[7] = best[4]; // intensity power
        return out;
    }

    private void transitionImageSingleMip(MemorySegment cmd, MemorySegment image,
                                          int oldL, int newL, int srcAcc, int dstAcc,
                                          int srcStage, int dstStage, int baseMip, int mipCount, Arena arena) {
        MemorySegment bar = VkImageMemoryBarrier.allocate(arena);
        VkImageMemoryBarrier.sType(bar, Vulkan.VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER());
        VkImageMemoryBarrier.pNext(bar, MemorySegment.NULL);
        VkImageMemoryBarrier.oldLayout(bar, oldL);
        VkImageMemoryBarrier.newLayout(bar, newL);
        VkImageMemoryBarrier.srcAccessMask(bar, srcAcc);
        VkImageMemoryBarrier.dstAccessMask(bar, dstAcc);
        VkImageMemoryBarrier.srcQueueFamilyIndex(bar, -1);
        VkImageMemoryBarrier.dstQueueFamilyIndex(bar, -1);
        VkImageMemoryBarrier.image(bar, image);
        MemorySegment sub = VkImageMemoryBarrier.subresourceRange(bar);
        VkImageSubresourceRange.aspectMask(sub, 1);
        VkImageSubresourceRange.baseMipLevel(sub, baseMip);
        VkImageSubresourceRange.levelCount(sub, mipCount);
        VkImageSubresourceRange.baseArrayLayer(sub, 0);
        VkImageSubresourceRange.layerCount(sub, 1);
        VulkanFastCmd.cmdPipelineBarrier(cmd.address(), srcStage, dstStage, 0, 0, 0L, 0, 0L, 1, bar.address());
    }

    /**
     * Dispatches the G-Buffer-guided, surface-warping, depth-occluded 4-arm optical diffraction glare & multi-mip bloom
     * compute pass ({@code stepSize = -2}) reading {@code imgDenoised} mip 0..N via {@code inHdrMipPyramid} plus
     * {@code imgNormalDepth} and {@code imgAlbedoRoughness}, then copies the composited HDR frame back to {@code imgDenoised} mip 0.
     */
    private void dispatchSurfaceWarpedOpticalGlare(MemorySegment cmd, long cmdAddr, int width, int height,
                                                   boolean radianceInGeneral, Arena arena) {
        if (denoiserPipeline.equals(MemorySegment.NULL) || (cfgBloomIntensity <= 0.001f && !cfgAutoExposureEnabled)) {
            return;
        }
        // Ensure imgRadiance (scratch target) is in GENERAL layout ready for COMPUTE write
        if (!radianceInGeneral) {
            transitionImage(cmd, imgRadiance.image(), 6 /* TRANSFER_SRC */, 1 /* GENERAL */,
                    Vulkan.VK_ACCESS_TRANSFER_READ_BIT(), Vulkan.VK_ACCESS_SHADER_WRITE_BIT(),
                    0x1000 /* TRANSFER */, Vulkan.VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT(), 1, arena);
        }

        // Ensure imgDenoised (all mips, sampled via Binding 7 inHdrMipPyramid) is in GENERAL to match descriptor layout
        transitionImage(cmd, imgDenoised.image(), 5 /* SHADER_READ_ONLY */, 1 /* GENERAL */,
                Vulkan.VK_ACCESS_SHADER_READ_BIT(), Vulkan.VK_ACCESS_SHADER_READ_BIT(),
                Vulkan.VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT() | Vulkan.VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT(),
                Vulkan.VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT(), denoisedMipLevels, arena);

        VulkanFastCmd.cmdBindPipeline(cmdAddr, 1 /* COMPUTE */, denoiserPipeline.address());
        MemorySegment pSet = arena.allocateFrom(ValueLayout.JAVA_LONG, denoiserDescriptorSets[1].address());
        VulkanFastCmd.cmdBindDescriptorSets(cmdAddr, 1, denoiserPipelineLayout.address(), 0, 1, pSet.address(), 0, 0L);

        MemorySegment gpc = arena.allocate(28);
        gpc.set(ValueLayout.JAVA_INT,   0, -2); // stepSize = -2 -> Camera Auto-Exposure + FH5 Optical Starburst Glare Pass
        gpc.set(ValueLayout.JAVA_FLOAT, 4, cfgBloomIntensity);
        gpc.set(ValueLayout.JAVA_FLOAT, 8, (float) (frameCounter & 0xFFFF));
        gpc.set(ValueLayout.JAVA_FLOAT, 12, (float) denoisedMipLevels);
        gpc.set(ValueLayout.JAVA_FLOAT, 16, cfgAutoExposureKey);
        gpc.set(ValueLayout.JAVA_FLOAT, 20, cfgAutoExposureEnabled ? 1.0f : 0.0f);
        gpc.set(ValueLayout.JAVA_INT,   24, resolveStarburstArms());
        VulkanFastCmd.cmdPushConstants(cmdAddr, denoiserPipelineLayout.address(), 0x00000020 /* COMPUTE */, 0, 28, gpc.address());

        int groupX = (width + 15) / 16;
        int groupY = (height + 15) / 16;
        VulkanFastCmd.cmdDispatch(cmdAddr, groupX, groupY, 1);

        // Copy glare-composited HDR frame from imgRadiance -> imgDenoised mip 0 via ONE merged barrier,
        // and transition remaining mips 1..N-1 back to SHADER_READ_ONLY_OPTIMAL cleanly.
        var batchSched = net.chiretallyn.jing_zero.vulkan.VulkanBatchCallScheduler.getInstance();
        MemorySegment glareBars = batchSched.borrowImageBarrierArray(2);
        net.chiretallyn.jing_zero.vulkan.VulkanBatchCallScheduler.writeImageBarrier(glareBars, 0, imgRadiance.image().address(),
                1 /* GENERAL */, 6 /* TRANSFER_SRC */,
                Vulkan.VK_ACCESS_SHADER_WRITE_BIT(), Vulkan.VK_ACCESS_TRANSFER_READ_BIT(), 1, 0, 1, 0, 1);
        net.chiretallyn.jing_zero.vulkan.VulkanBatchCallScheduler.writeImageBarrier(glareBars, 1, imgDenoised.image().address(),
                1 /* GENERAL */, 7 /* TRANSFER_DST */,
                Vulkan.VK_ACCESS_SHADER_READ_BIT(), Vulkan.VK_ACCESS_TRANSFER_WRITE_BIT(), 1, 0, 1, 0, 1);
        VulkanFastCmd.cmdPipelineBarrier(cmdAddr,
                Vulkan.VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT(), 0x1000 /* TRANSFER */,
                0, 0, 0L, 0, 0L, 2, glareBars.address());
        batchSched.recordBarrierBatch(2);
        copyImage2D(cmdAddr, imgRadiance.image().address(), imgDenoised.image().address(), width, height, arena);
        net.chiretallyn.jing_zero.vulkan.VulkanBatchCallScheduler.writeImageBarrier(glareBars, 0, imgDenoised.image().address(),
                7 /* TRANSFER_DST */, 5 /* SHADER_READ_ONLY */,
                Vulkan.VK_ACCESS_TRANSFER_WRITE_BIT(), Vulkan.VK_ACCESS_SHADER_READ_BIT(), 1, 0, 1, 0, 1);
        int postGlareBars = 1;
        if (denoisedMipLevels > 1) {
            net.chiretallyn.jing_zero.vulkan.VulkanBatchCallScheduler.writeImageBarrier(glareBars, 1, imgDenoised.image().address(),
                    1 /* GENERAL */, 5 /* SHADER_READ_ONLY */,
                    Vulkan.VK_ACCESS_SHADER_READ_BIT(), Vulkan.VK_ACCESS_SHADER_READ_BIT(), 1, 1, denoisedMipLevels - 1, 0, 1);
            postGlareBars = 2;
        }
        VulkanFastCmd.cmdPipelineBarrier(cmdAddr,
                0x1000 /* TRANSFER */ | Vulkan.VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT(),
                Vulkan.VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT() | Vulkan.VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT(),
                0, 0, 0L, 0, 0L, postGlareBars, glareBars.address());
        batchSched.recordBarrierBatch(postGlareBars);
    }

    /**
     * Dispatches optional creative HDR post-processing filters ({@code post_effects.comp}: Retro, CRT,
     * Grayscale, Sepia, Horror, VHS, Night Vision, Cel-Outline, Film Grain, Chromatic Aberration).
     * Zero GPU cost when all effects are disabled.
     */
    private void dispatchPostEffects(MemorySegment cmd, long cmdAddr, int width, int height, Arena arena) {
        if (!isAnyPostEffectActive()
                || postEffectsPipeline.equals(MemorySegment.NULL)
                || postEffectsPipelineLayout.equals(MemorySegment.NULL)) {
            return;
        }
        int shaderRead = Vulkan.VK_ACCESS_SHADER_READ_BIT();
        int shaderWrite = Vulkan.VK_ACCESS_SHADER_WRITE_BIT();
        int transferRead = Vulkan.VK_ACCESS_TRANSFER_READ_BIT();
        int transferWrite = Vulkan.VK_ACCESS_TRANSFER_WRITE_BIT();

        var batchSched = net.chiretallyn.jing_zero.vulkan.VulkanBatchCallScheduler.getInstance();
        MemorySegment postPreBars = batchSched.borrowImageBarrierArray(2);
        net.chiretallyn.jing_zero.vulkan.VulkanBatchCallScheduler.writeImageBarrier(postPreBars, 0, imgDenoised.image().address(),
                5 /* SHADER_READ_ONLY */, 1 /* GENERAL */, shaderRead, shaderRead, 1, 0, 1, 0, 1);
        net.chiretallyn.jing_zero.vulkan.VulkanBatchCallScheduler.writeImageBarrier(postPreBars, 1, imgRadiance.image().address(),
                0 /* UNDEFINED */, 1 /* GENERAL */, shaderWrite | transferRead, shaderWrite, 1, 0, 1, 0, 1);
        VulkanFastCmd.cmdPipelineBarrier(cmdAddr,
                Vulkan.VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT() | Vulkan.VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT() | 0x1000 /* TRANSFER */,
                Vulkan.VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT(),
                0, 0, 0L, 0, 0L, 2, postPreBars.address());
        batchSched.recordBarrierBatch(2);

        VulkanFastCmd.cmdBindPipeline(cmdAddr, 1 /* COMPUTE */, postEffectsPipeline.address());
        MemorySegment pSet = arena.allocateFrom(ValueLayout.JAVA_LONG, denoiserDescriptorSets[1].address());
        VulkanFastCmd.cmdBindDescriptorSets(cmdAddr, 1, postEffectsPipelineLayout.address(), 0, 1, pSet.address(), 0, 0L);

        float timeSec = (float) ((System.nanoTime() - postStartNanoTime) * 1e-9);
        MemorySegment pc = arena.allocate(128);
        pc.set(ValueLayout.JAVA_INT,   0,   width);
        pc.set(ValueLayout.JAVA_INT,   4,   height);
        pc.set(ValueLayout.JAVA_FLOAT, 8,   timeSec);
        pc.set(ValueLayout.JAVA_INT,   12,  cfgPostPresetMode);
        pc.set(ValueLayout.JAVA_FLOAT, 16,  cfgPostRetroStrength);
        pc.set(ValueLayout.JAVA_FLOAT, 20,  cfgPostRetroPixelSize);
        pc.set(ValueLayout.JAVA_FLOAT, 24,  cfgPostRetroColorLevels);
        pc.set(ValueLayout.JAVA_FLOAT, 28,  cfgPostCrtStrength);
        pc.set(ValueLayout.JAVA_FLOAT, 32,  cfgPostCrtCurvature);
        pc.set(ValueLayout.JAVA_FLOAT, 36,  cfgPostCrtScanline);
        pc.set(ValueLayout.JAVA_FLOAT, 40,  cfgPostGrayscaleAmount);
        pc.set(ValueLayout.JAVA_FLOAT, 44,  cfgPostSepiaAmount);
        pc.set(ValueLayout.JAVA_FLOAT, 48,  cfgPostHorrorIntensity);
        pc.set(ValueLayout.JAVA_FLOAT, 52,  cfgPostHorrorVignette);
        pc.set(ValueLayout.JAVA_FLOAT, 56,  cfgPostChromaticAberration);
        pc.set(ValueLayout.JAVA_FLOAT, 60,  cfgPostFilmGrain);
        pc.set(ValueLayout.JAVA_FLOAT, 64,  cfgPostFilmGrainSize);
        pc.set(ValueLayout.JAVA_FLOAT, 68,  cfgPostNightVision);
        pc.set(ValueLayout.JAVA_FLOAT, 72,  cfgPostNightVisionGain);
        pc.set(ValueLayout.JAVA_FLOAT, 76,  cfgPostCelOutline);
        pc.set(ValueLayout.JAVA_FLOAT, 80,  cfgPostCelThreshold);
        pc.set(ValueLayout.JAVA_FLOAT, 84,  cfgPostVhsGlitch);
        pc.set(ValueLayout.JAVA_FLOAT, 88,  cfgPostThermalVision);
        pc.set(ValueLayout.JAVA_FLOAT, 92,  cfgPostGameBoyMode);
        pc.set(ValueLayout.JAVA_FLOAT, 96,  cfgPostDreamGlow);
        pc.set(ValueLayout.JAVA_FLOAT, 100, cfgPostPosterizeLevels);
        pc.set(ValueLayout.JAVA_FLOAT, 104, cfgPostRadialBlur);
        pc.set(ValueLayout.JAVA_FLOAT, 108, cfgPostLetterboxAmount);
        pc.set(ValueLayout.JAVA_FLOAT, 112, cfgPostInvertColors);
        pc.set(ValueLayout.JAVA_FLOAT, 116, cfgPostColorTemp);
        pc.set(ValueLayout.JAVA_FLOAT, 120, cfgPostSaturation);
        pc.set(ValueLayout.JAVA_FLOAT, 124, cfgPostHalftones);
        VulkanFastCmd.cmdPushConstants(cmdAddr, postEffectsPipelineLayout.address(), 0x00000020 /* COMPUTE */, 0, 128, pc.address());

        VulkanFastCmd.cmdDispatch(cmdAddr, (width + 15) / 16, (height + 15) / 16, 1);

        transitionImage(cmd, imgRadiance.image(), 1 /* GENERAL */, 6 /* TRANSFER_SRC */,
                shaderWrite, transferRead,
                Vulkan.VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT(), 0x1000 /* TRANSFER */, 1, arena);
        transitionImageSingleMip(cmd, imgDenoised.image(), 1 /* GENERAL */, 7 /* TRANSFER_DST */,
                shaderRead, transferWrite,
                Vulkan.VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT(), 0x1000 /* TRANSFER */, 0, 1, arena);
        copyImage2D(cmdAddr, imgRadiance.image().address(), imgDenoised.image().address(), width, height, arena);
        transitionImageSingleMip(cmd, imgDenoised.image(), 7 /* TRANSFER_DST */, 5 /* SHADER_READ_ONLY */,
                transferWrite, shaderRead,
                0x1000 /* TRANSFER */,
                Vulkan.VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT() | Vulkan.VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT(),
                0, 1, arena);
    }

    /**
     * Generates a hardware linear HDR mipmap chain (mip 1..mipLevels-1) on {@code imgDenoised} via {@code vkCmdBlitImage}
     * and transitions all levels cleanly to {@code VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL} for compute optical glare & composite.
     */
    private void generateHdrMipmapsAndTransitionToShaderRead(MemorySegment cmd, MemorySegment image,
                                                             int baseW, int baseH, int mipLevels,
                                                             int srcStageMip0, Arena arena) {
        int readStages = Vulkan.VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT() | Vulkan.VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT();
        int mip0SrcAccess = (srcStageMip0 == 0x1000 /* TRANSFER */)
                ? Vulkan.VK_ACCESS_TRANSFER_WRITE_BIT()
                : Vulkan.VK_ACCESS_SHADER_WRITE_BIT();
        if (mipLevels <= 1) {
            transitionImageSingleMip(cmd, image, 1 /* GENERAL */, 5 /* SHADER_READ_ONLY */,
                    mip0SrcAccess, Vulkan.VK_ACCESS_SHADER_READ_BIT(),
                    srcStageMip0, readStages, 0, 1, arena);
            return;
        }
        // Batch initial transitions: Mip 0 GENERAL->TRANSFER_SRC + ALL mips [1..mipLevels-1] UNDEFINED->TRANSFER_DST in ONE barrier!
        long cmdAddr = cmd.address();
        long imgAddr = image.address();
        net.chiretallyn.jing_zero.vulkan.VulkanBatchCallScheduler batchSched =
                net.chiretallyn.jing_zero.vulkan.VulkanBatchCallScheduler.getInstance();
        MemorySegment mipBars = batchSched.borrowImageBarrierArray(2);
        net.chiretallyn.jing_zero.vulkan.VulkanBatchCallScheduler.writeImageBarrier(mipBars, 0, imgAddr, 1, 6, mip0SrcAccess, Vulkan.VK_ACCESS_TRANSFER_READ_BIT(), 1, 0, 1, 0, 1);
        net.chiretallyn.jing_zero.vulkan.VulkanBatchCallScheduler.writeImageBarrier(mipBars, 1, imgAddr, 0, 7, 0, Vulkan.VK_ACCESS_TRANSFER_WRITE_BIT(), 1, 1, mipLevels - 1, 0, 1);
        VulkanFastCmd.cmdPipelineBarrier(cmdAddr, srcStageMip0, 0x1000 /* TRANSFER */, 0, 0, 0L, 0, 0L, 2, mipBars.address());
        batchSched.recordBarrierBatch(2);

        int mipW = baseW;
        int mipH = baseH;
        MemorySegment blit = VkImageBlit.allocate(arena);
        for (int i = 1; i < mipLevels; i++) {
            int nextW = Math.max(1, mipW >> 1);
            int nextH = Math.max(1, mipH >> 1);

            MemorySegment srcSub = VkImageBlit.srcSubresource(blit);
            VkImageSubresourceLayers.aspectMask(srcSub, 1);
            VkImageSubresourceLayers.mipLevel(srcSub, i - 1);
            VkImageSubresourceLayers.baseArrayLayer(srcSub, 0);
            VkImageSubresourceLayers.layerCount(srcSub, 1);
            MemorySegment srcOff0 = VkImageBlit.srcOffsets(blit, 0);
            VkOffset3D.x(srcOff0, 0); VkOffset3D.y(srcOff0, 0); VkOffset3D.z(srcOff0, 0);
            MemorySegment srcOff1 = VkImageBlit.srcOffsets(blit, 1);
            VkOffset3D.x(srcOff1, mipW); VkOffset3D.y(srcOff1, mipH); VkOffset3D.z(srcOff1, 1);

            MemorySegment dstSub = VkImageBlit.dstSubresource(blit);
            VkImageSubresourceLayers.aspectMask(dstSub, 1);
            VkImageSubresourceLayers.mipLevel(dstSub, i);
            VkImageSubresourceLayers.baseArrayLayer(dstSub, 0);
            VkImageSubresourceLayers.layerCount(dstSub, 1);
            MemorySegment dstOff0 = VkImageBlit.dstOffsets(blit, 0);
            VkOffset3D.x(dstOff0, 0); VkOffset3D.y(dstOff0, 0); VkOffset3D.z(dstOff0, 0);
            MemorySegment dstOff1 = VkImageBlit.dstOffsets(blit, 1);
            VkOffset3D.x(dstOff1, nextW); VkOffset3D.y(dstOff1, nextH); VkOffset3D.z(dstOff1, 1);

            VulkanFastCmd.cmdBlitImage(cmdAddr, imgAddr, 6 /* TRANSFER_SRC */, imgAddr, 7 /* TRANSFER_DST */,
                    1, blit.address(), 1 /* VK_FILTER_LINEAR */);

            // Combine mip (i-1) -> SHADER_READ_ONLY AND mip i -> TRANSFER_SRC (or SHADER_READ_ONLY) in ONE barrier!
            net.chiretallyn.jing_zero.vulkan.VulkanBatchCallScheduler.writeImageBarrier(
                    mipBars, 0, imgAddr, 6, 5, 0x0800, 0x20, 1, i - 1, 1, 0, 1);
            if (i + 1 < mipLevels) {
                net.chiretallyn.jing_zero.vulkan.VulkanBatchCallScheduler.writeImageBarrier(
                        mipBars, 1, imgAddr, 7, 6, 0x1000, 0x0800, 1, i, 1, 0, 1);
                VulkanFastCmd.cmdPipelineBarrier(cmdAddr, 0x1000 /* TRANSFER */, 0x1000 | readStages,
                        0, 0, 0L, 0, 0L, 2, mipBars.address());
            } else {
                net.chiretallyn.jing_zero.vulkan.VulkanBatchCallScheduler.writeImageBarrier(
                        mipBars, 1, imgAddr, 7, 5, 0x1000, 0x20, 1, i, 1, 0, 1);
                VulkanFastCmd.cmdPipelineBarrier(cmdAddr, 0x1000 /* TRANSFER */, readStages,
                        0, 0, 0L, 0, 0L, 2, mipBars.address());
            }
            batchSched.recordBarrierBatch(2);
            mipW = nextW;
            mipH = nextH;
        }
    }

    private static void writeBuf(MemorySegment w, MemorySegment set, int binding, int type, MemorySegment info) {
        VkWriteDescriptorSet.sType(w, Vulkan.VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET());
        VkWriteDescriptorSet.pNext(w, MemorySegment.NULL);
        VkWriteDescriptorSet.dstSet(w, set);
        VkWriteDescriptorSet.dstBinding(w, binding);
        VkWriteDescriptorSet.dstArrayElement(w, 0);
        VkWriteDescriptorSet.descriptorCount(w, 1);
        VkWriteDescriptorSet.descriptorType(w, type);
        VkWriteDescriptorSet.pImageInfo(w, MemorySegment.NULL);
        VkWriteDescriptorSet.pBufferInfo(w, info);
        VkWriteDescriptorSet.pTexelBufferView(w, MemorySegment.NULL);
    }

    private static void writeImg(MemorySegment w, MemorySegment set, int binding, int type, MemorySegment info) {
        VkWriteDescriptorSet.sType(w, Vulkan.VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET());
        VkWriteDescriptorSet.pNext(w, MemorySegment.NULL);
        VkWriteDescriptorSet.dstSet(w, set);
        VkWriteDescriptorSet.dstBinding(w, binding);
        VkWriteDescriptorSet.dstArrayElement(w, 0);
        VkWriteDescriptorSet.descriptorCount(w, 1);
        VkWriteDescriptorSet.descriptorType(w, type);
        VkWriteDescriptorSet.pImageInfo(w, info);
        VkWriteDescriptorSet.pBufferInfo(w, MemorySegment.NULL);
        VkWriteDescriptorSet.pTexelBufferView(w, MemorySegment.NULL);
    }

    private static float[] classifyHeldItemLightSpec(net.minecraft.world.item.ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return null;
        }
        net.minecraft.world.item.Item item = stack.getItem();
        if (item == net.minecraft.world.item.Items.TORCH || item == net.minecraft.world.item.Items.CAMPFIRE) {
            return new float[]{15.0f, 1.00f, 0.56f, 0.20f, 4.2f};
        }
        if (item == net.minecraft.world.item.Items.SOUL_TORCH
                || item == net.minecraft.world.item.Items.SOUL_LANTERN
                || item == net.minecraft.world.item.Items.SOUL_CAMPFIRE) {
            return new float[]{12.5f, 0.26f, 0.84f, 1.00f, 3.6f};
        }
        if (item == net.minecraft.world.item.Items.LANTERN
                || item == net.minecraft.world.item.Items.JACK_O_LANTERN
                || item == net.minecraft.world.item.Items.GLOWSTONE
                || item == net.minecraft.world.item.Items.SHROOMLIGHT) {
            return new float[]{16.0f, 1.00f, 0.66f, 0.28f, 4.6f};
        }
        if (item == net.minecraft.world.item.Items.LAVA_BUCKET) {
            return new float[]{16.0f, 1.00f, 0.36f, 0.08f, 4.8f};
        }
        if (item == net.minecraft.world.item.Items.SEA_LANTERN
                || item == net.minecraft.world.item.Items.BEACON
                || item == net.minecraft.world.item.Items.CONDUIT
                || item == net.minecraft.world.item.Items.PEARLESCENT_FROGLIGHT) {
            return new float[]{16.0f, 0.72f, 0.94f, 1.00f, 4.4f};
        }
        if (item == net.minecraft.world.item.Items.END_ROD) {
            return new float[]{14.0f, 0.96f, 0.90f, 1.00f, 3.8f};
        }
        if (item == net.minecraft.world.item.Items.REDSTONE_TORCH) {
            return new float[]{9.5f, 1.00f, 0.14f, 0.06f, 2.6f};
        }
        if (item == net.minecraft.world.item.Items.BLAZE_ROD
                || item == net.minecraft.world.item.Items.BLAZE_POWDER
                || item == net.minecraft.world.item.Items.MAGMA_CREAM
                || item == net.minecraft.world.item.Items.GLOWSTONE_DUST
                || item == net.minecraft.world.item.Items.GLOW_BERRIES
                || item == net.minecraft.world.item.Items.GLOW_INK_SAC) {
            return new float[]{11.0f, 1.00f, 0.64f, 0.22f, 2.8f};
        }
        if (item instanceof net.minecraft.world.item.BlockItem bi) {
            try {
                int emission = bi.getBlock().defaultBlockState().getLightEmission();
                if (emission >= 4) {
                    float norm = Math.min(1.0f, emission / 15.0f);
                    return new float[]{6.0f + norm * 10.0f, 1.00f, 0.70f, 0.36f, 1.8f + norm * 2.6f};
                }
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    public boolean dispatchRayTracingAndDenoiser(MemorySegment cmd, VulkanTLAS tlas, Arena arena) {
        rtProducedFrameThisFrame = false;
        boolean useIgpuHybridRq = isIgpuHybridRayQueryPreferred() && tlas != null;
        boolean useComputePt = !useIgpuHybridRq && (isComputePtActiveMode() || (!rtReady && computePtReady && cfgShaderCategory != 2));
        if (!useComputePt && !useIgpuHybridRq && (!rtReady || tlas == null)) return false;
        if (useComputePt && !computePtReady) return false;
        if (useIgpuHybridRq && !igpuHybridReady) return false;
        float desiredScale = cfgRtRenderScale;
        if (desiredScale < 0.99f && cfgDlssEnabled && !cfgXessEnabled
                && net.chiretallyn.jing_zero.vulkan.VulkanDlssUpscaler.getInstance().hasFailedBind()) {
            desiredScale = 1.0f;
        }
        if (Math.abs(desiredScale - appliedRtRenderScale) > 0.005f) {
            onResize(displayWidth, displayHeight);
        }

        List<VulkanTLAS.TlasInstanceEntry> instances = (tlas != null) ? tlas.getBoundInstances() : java.util.Collections.emptyList();
        boolean inWorld = false;
        try {
            var mcInst = net.minecraft.client.Minecraft.getInstance();
            inWorld = (mcInst != null && mcInst.level != null);
        } catch (Throwable ignored) {
        }
        if (!useComputePt && instances.isEmpty() && !inWorld) return false;
        if (useComputePt && !inWorld && !net.chiretallyn.jing_zero.vulkan.VulkanGraphicsPipeline.getInstance().isHybridGbufferPopulatedThisFrame()) {
            return false;
        }

        int slot = Math.floorMod(VulkanContext.getInstance().getCurrentFrame(), FRAME_SLOTS);
        MemorySegment set0 = set0DescriptorSets[slot];

        // 1. Upload CameraUBO & InstanceGeometrySSBO into current frame slot
        var prof = net.chiretallyn.jing_zero.profiler.JzProfilerManager.getInstance();
        long tUbo = prof.begin(net.chiretallyn.jing_zero.profiler.ProfilerDomain.JZ_RAYTRACING, "ShaderSystem::UboAndInstanceSsbo");
        updateCameraUbo(slot, arena);
        updateInstanceSsbo(slot, instances, arena);
        prof.setCounter(net.chiretallyn.jing_zero.profiler.ProfilerDomain.JZ_RAYTRACING, "TlasInstances", instances.size());
        prof.end(net.chiretallyn.jing_zero.profiler.ProfilerDomain.JZ_RAYTRACING, tUbo, "ShaderSystem::UboAndInstanceSsbo");

        // 1.25 Sync Faz 2 Hybrid Meshlet Primary G-Buffer views & record OpenVKL 3D atmospheric density upload (zero-stall)
        var gpuProf = net.chiretallyn.jing_zero.vulkan.VulkanGpuProfiler.getInstance();
        syncHybridGbufferDescriptors(slot, arena);
        var vklEngine = net.chiretallyn.jing_zero.terrain.OpenVklAtmosphereEngine.getInstance();
        boolean vklHasUpload = vklEngine.hasPendingUpload();
        long tVkl = prof.begin(net.chiretallyn.jing_zero.profiler.ProfilerDomain.JZ_RAYTRACING, "OpenVKL::AtmosphereUpload");
        if (vklHasUpload) {
            gpuProf.beginPass(cmd, slot, net.chiretallyn.jing_zero.vulkan.VulkanGpuProfiler.GpuPass.OPENVKL_ATMO);
        }
        try {
            vklEngine.updateAndRecordUpload(
                    cmd, arena, frameCounter,
                    lastFluidCamX, lastFluidCamY, lastFluidCamZ,
                    fluidRainStrength, cfgCloudCoverage,
                    (float) ((System.nanoTime() - postStartNanoTime) * 1e-9));
        } finally {
            if (vklHasUpload) {
                gpuProf.endPass(cmd, slot, net.chiretallyn.jing_zero.vulkan.VulkanGpuProfiler.GpuPass.OPENVKL_ATMO);
            }
            prof.end(net.chiretallyn.jing_zero.profiler.ProfilerDomain.JZ_RAYTRACING, tVkl, "OpenVKL::AtmosphereUpload");
        }

        // 1.5 Run GPU Compute Navier-Stokes Visual Fluid Simulation (world-anchored 256x256 RGBA16F ping-pong)
        long tFluid = prof.begin(net.chiretallyn.jing_zero.profiler.ProfilerDomain.JZ_RAYTRACING, "ShaderSystem::FluidNavierStokes");
        gpuProf.beginPass(cmd, slot, net.chiretallyn.jing_zero.vulkan.VulkanGpuProfiler.GpuPass.FLUID_NS);
        try {
            dispatchFluidNavierStokes(cmd, arena);
        } finally {
            gpuProf.endPass(cmd, slot, net.chiretallyn.jing_zero.vulkan.VulkanGpuProfiler.GpuPass.FLUID_NS);
            prof.end(net.chiretallyn.jing_zero.profiler.ProfilerDomain.JZ_RAYTRACING, tFluid, "ShaderSystem::FluidNavierStokes");
        }

        // 2. Build TLAS directly on frame cmd (slot-isolated) — skipped in Mode 1 Compute Path Tracing!
        if (!useComputePt) {
            long tTlas = prof.begin(net.chiretallyn.jing_zero.profiler.ProfilerDomain.JZ_RAYTRACING, "TLAS::BuildOnCommandBuffer");
            gpuProf.beginPass(cmd, slot, net.chiretallyn.jing_zero.vulkan.VulkanGpuProfiler.GpuPass.TLAS_BUILD);
            boolean tlasBuilt;
            try {
                tlasBuilt = tlas.buildOnCommandBuffer(cmd, arena);
            } finally {
                gpuProf.endPass(cmd, slot, net.chiretallyn.jing_zero.vulkan.VulkanGpuProfiler.GpuPass.TLAS_BUILD);
                prof.end(net.chiretallyn.jing_zero.profiler.ProfilerDomain.JZ_RAYTRACING, tTlas, "TLAS::BuildOnCommandBuffer");
            }
            if (!tlasBuilt || tlas.getHandle(slot).equals(MemorySegment.NULL)) {
                if (!loggedTlasFailOnce || (frameCounter & 63) == 0) {
                    loggedTlasFailOnce = true;
                    LOGGER.warn("[JingZero-GlitchDiag] HWRT skipped because TLAS build failed (instances={}, slot={}, inWorld={}).",
                            instances.size(), slot, inWorld);
                }
                return false;
            }
            if (!loggedRtDispatchOnce) {
                loggedRtDispatchOnce = true;
                LOGGER.info("[ShaderSystem] First HWRT frame dispatched cleanly ({}x{}, instances={}).", width, height, instances.size());
            }

            // 3. Bind TLAS to Set 0 Binding 0 ONLY when this frame slot's TLAS VkAccelerationStructureKHR handle changed
            long tlasHandleAddr = tlas.getHandle(slot).address();
            this.lastFaultSlot = slot;
            this.lastFaultInstanceCount = Math.min(instances.size(), MAX_SSBO_INSTANCES);
            this.lastFaultTlasAddr = tlas.getDeviceAddress();
            this.lastFaultInstances = instances;
            if (lastBoundTlasAddr[slot] != tlasHandleAddr) {
                MemorySegment pAs = arena.allocateFrom(ValueLayout.JAVA_LONG, tlasHandleAddr);
                MemorySegment asWrite = VkWriteDescriptorSetAccelerationStructureKHR.allocate(arena);
                VkWriteDescriptorSetAccelerationStructureKHR.sType(asWrite, 1000150007 /* VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET_ACCELERATION_STRUCTURE_KHR */);
                VkWriteDescriptorSetAccelerationStructureKHR.pNext(asWrite, MemorySegment.NULL);
                VkWriteDescriptorSetAccelerationStructureKHR.accelerationStructureCount(asWrite, 1);
                VkWriteDescriptorSetAccelerationStructureKHR.pAccelerationStructures(asWrite, pAs);

                MemorySegment write = VkWriteDescriptorSet.allocate(arena);
                VkWriteDescriptorSet.sType(write, Vulkan.VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET());
                VkWriteDescriptorSet.pNext(write, asWrite);
                VkWriteDescriptorSet.dstSet(write, set0);
                VkWriteDescriptorSet.dstBinding(write, 0);
                VkWriteDescriptorSet.dstArrayElement(write, 0);
                VkWriteDescriptorSet.descriptorCount(write, 1);
                VkWriteDescriptorSet.descriptorType(write, 1000150000 /* VK_DESCRIPTOR_TYPE_ACCELERATION_STRUCTURE_KHR */);
                VkWriteDescriptorSet.pImageInfo(write, MemorySegment.NULL);
                VkWriteDescriptorSet.pBufferInfo(write, MemorySegment.NULL);
                VkWriteDescriptorSet.pTexelBufferView(write, MemorySegment.NULL);
                VulkanFastCmd.updateDescriptorSets(device.address(), 1, write.address(), 0, 0L);
                lastBoundTlasAddr[slot] = tlasHandleAddr;
            }
        } else if (!loggedComputePtDispatchOnce) {
            loggedComputePtDispatchOnce = true;
            LOGGER.info("[ShaderSystem] First Compute Path Tracing frame dispatched cleanly ({}x{}, deviceMode={}).",
                    width, height, cfgRayTracingDevice);
        }

        // 4. BATCHED Barrier: transition all 10 G-Buffer + HWRT Z-Buffer + ReSTIR + Reactive/Specular + Denoised images in ONE FFM call!
        long cmdAddr = cmd.address();
        net.chiretallyn.jing_zero.vulkan.VulkanBatchCallScheduler batchSched =
                net.chiretallyn.jing_zero.vulkan.VulkanBatchCallScheduler.getInstance();
        int shaderRwAccess = Vulkan.VK_ACCESS_SHADER_READ_BIT() | Vulkan.VK_ACCESS_SHADER_WRITE_BIT();
        int shaderWAccess = Vulkan.VK_ACCESS_SHADER_WRITE_BIT();
        int shaderRAccess = Vulkan.VK_ACCESS_SHADER_READ_BIT();
        int transferRAccess = Vulkan.VK_ACCESS_TRANSFER_READ_BIT();
        int transferWAccess = Vulkan.VK_ACCESS_TRANSFER_WRITE_BIT();
        MemorySegment gbufBarriers = batchSched.borrowImageBarrierArray(14);
        net.chiretallyn.jing_zero.vulkan.VulkanBatchCallScheduler.writeImageBarrier(gbufBarriers, 0, imgRadiance.image().address(), 0, 1, 0, shaderRwAccess, 1, 0, 1, 0, 1);
        net.chiretallyn.jing_zero.vulkan.VulkanBatchCallScheduler.writeImageBarrier(gbufBarriers, 1, imgNormalDepth.image().address(), 0, 1, 0, shaderRwAccess, 1, 0, 1, 0, 1);
        net.chiretallyn.jing_zero.vulkan.VulkanBatchCallScheduler.writeImageBarrier(gbufBarriers, 2, imgMotionVector.image().address(), 0, 1, 0, shaderRwAccess, 1, 0, 1, 0, 1);
        net.chiretallyn.jing_zero.vulkan.VulkanBatchCallScheduler.writeImageBarrier(gbufBarriers, 3, imgAlbedoRoughness.image().address(), 0, 1, 0, shaderRwAccess, 1, 0, 1, 0, 1);
        net.chiretallyn.jing_zero.vulkan.VulkanBatchCallScheduler.writeImageBarrier(gbufBarriers, 4, imgHwrtDepth.image().address(), 0, 1, 0, shaderRwAccess, 1, 0, 1, 0, 1);
        net.chiretallyn.jing_zero.vulkan.VulkanBatchCallScheduler.writeImageBarrier(gbufBarriers, 5, imgDenoised.image().address(), 0, 1, 0, shaderWAccess, 1, 0, 1, 0, 1);
        net.chiretallyn.jing_zero.vulkan.VulkanBatchCallScheduler.writeImageBarrier(gbufBarriers, 6, imgRestirReservoirA.image().address(), 0, 1, 0, shaderRwAccess, 1, 0, 1, 0, 1);
        net.chiretallyn.jing_zero.vulkan.VulkanBatchCallScheduler.writeImageBarrier(gbufBarriers, 7, imgRestirReservoirB.image().address(), 0, 1, 0, shaderRwAccess, 1, 0, 1, 0, 1);
        net.chiretallyn.jing_zero.vulkan.VulkanBatchCallScheduler.writeImageBarrier(gbufBarriers, 8, imgReactiveMask.image().address(), 0, 1, 0, shaderRwAccess, 1, 0, 1, 0, 1);
        net.chiretallyn.jing_zero.vulkan.VulkanBatchCallScheduler.writeImageBarrier(gbufBarriers, 9, imgCurrentSpecular.image().address(), 0, 1, 0, shaderRwAccess, 1, 0, 1, 0, 1);
        net.chiretallyn.jing_zero.vulkan.VulkanBatchCallScheduler.writeImageBarrier(gbufBarriers, 10, imgDlssDiffuseAlbedo.image().address(), 0, 1, 0, shaderRwAccess, 1, 0, 1, 0, 1);
        net.chiretallyn.jing_zero.vulkan.VulkanBatchCallScheduler.writeImageBarrier(gbufBarriers, 11, imgDlssSpecularAlbedo.image().address(), 0, 1, 0, shaderRwAccess, 1, 0, 1, 0, 1);
        net.chiretallyn.jing_zero.vulkan.VulkanBatchCallScheduler.writeImageBarrier(gbufBarriers, 12, imgDlssNormalRoughness.image().address(), 0, 1, 0, shaderRwAccess, 1, 0, 1, 0, 1);
        net.chiretallyn.jing_zero.vulkan.VulkanBatchCallScheduler.writeImageBarrier(gbufBarriers, 13, imgDlssSpecHitDist.image().address(), 0, 1, 0, shaderRwAccess, 1, 0, 1, 0, 1);
        int rtComputeMask = (hwRtSupported ? Vulkan.VK_PIPELINE_STAGE_RAY_TRACING_SHADER_BIT_KHR() : 0)
                | Vulkan.VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT();
        VulkanFastCmd.cmdPipelineBarrier(cmdAddr,
                0x00001000 /* TRANSFER_BIT (syncs prior Glare_And_Post vkCmdCopyImage read) */
                        | rtComputeMask
                        | Vulkan.VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT(),
                rtComputeMask,
                0, 0, 0L, 0, 0L, 14, gbufBarriers.address());
        batchSched.recordBarrierBatch(14);

        // 5 & 6. Dispatch either Mode 1 Compute Path Tracing (01_compute_pathtrace.spv) OR Mode 0 HWRT (vkCmdTraceRaysKHR)
        MemorySegment pc = arena.allocate(32);
        pc.set(ValueLayout.JAVA_INT, 0, cfgMaxBounces);        // maxBounces
        pc.set(ValueLayout.JAVA_INT, 4, cfgSamplesPerPixel);   // samplesPerPixel
        pc.set(ValueLayout.JAVA_FLOAT, 8, 0.05f);              // rayMinDist
        float rayMaxDist = cfgDhEnabled
                ? Math.max(512.0f, Math.min(16384.0f, cfgDhDistanceBlocks * 1.48f))
                : 512.0f;
        pc.set(ValueLayout.JAVA_FLOAT, 12, rayMaxDist);        // rayMaxDist (covers full 10048m radius + diagonal up to 16384m!)
        pc.set(ValueLayout.JAVA_INT, 16, cfgEnableGI ? 1 : 0); // enableGI
        pc.set(ValueLayout.JAVA_INT, 20, cfgEnableShadows ? 1 : 0); // enableShadows
        pc.set(ValueLayout.JAVA_FLOAT, 24, 0.6f);              // roughnessThreshold
        pc.set(ValueLayout.JAVA_FLOAT, 28, cfgExposure);       // exposure

        if (useComputePt) {
            VulkanFastCmd.cmdBindPipeline(cmdAddr, 1 /* VK_PIPELINE_BIND_POINT_COMPUTE */, computePtPipeline.address());
            MemorySegment pSet0 = arena.allocateFrom(ValueLayout.JAVA_LONG, set0.address());
            VulkanFastCmd.cmdBindDescriptorSets(cmdAddr, 1, computePtPipelineLayout.address(), 0, 1, pSet0.address(), 0, 0L);
            VulkanFastCmd.cmdPushConstants(cmdAddr, computePtPipelineLayout.address(), 0x00000020 /* COMPUTE */, 0, 32, pc.address());

            long tTrace = prof.begin(net.chiretallyn.jing_zero.profiler.ProfilerDomain.JZ_RAYTRACING, "ShaderSystem::ComputePathTrace");
            gpuProf.beginPass(cmd, slot, net.chiretallyn.jing_zero.vulkan.VulkanGpuProfiler.GpuPass.HWRT_TRACE);
            try {
                VulkanFastCmd.cmdDispatch(cmdAddr, (width + 15) / 16, (height + 15) / 16, 1);
            } finally {
                gpuProf.endPass(cmd, slot, net.chiretallyn.jing_zero.vulkan.VulkanGpuProfiler.GpuPass.HWRT_TRACE);
                prof.end(net.chiretallyn.jing_zero.profiler.ProfilerDomain.JZ_RAYTRACING, tTrace, "ShaderSystem::ComputePathTrace");
            }
        } else if (useIgpuHybridRq) {
            if (!loggedIgpuHybridDispatchOnce) {
                loggedIgpuHybridDispatchOnce = true;
                LOGGER.info("[ShaderSystem] First iGPU Hybrid RayQuery+Subgroup frame dispatched cleanly ({}x{}, XeSS={}).",
                        width, height, cfgXessEnabled);
            }
            VulkanFastCmd.cmdBindPipeline(cmdAddr, 1 /* VK_PIPELINE_BIND_POINT_COMPUTE */, igpuHybridPipeline.address());
            MemorySegment pSet0 = arena.allocateFrom(ValueLayout.JAVA_LONG, set0.address());
            VulkanFastCmd.cmdBindDescriptorSets(cmdAddr, 1, computePtPipelineLayout.address(), 0, 1, pSet0.address(), 0, 0L);
            VulkanFastCmd.cmdPushConstants(cmdAddr, computePtPipelineLayout.address(), 0x00000020 /* COMPUTE */, 0, 32, pc.address());

            long tTrace = prof.begin(net.chiretallyn.jing_zero.profiler.ProfilerDomain.JZ_RAYTRACING, "ShaderSystem::IgpuHybridRayQuery");
            gpuProf.beginPass(cmd, slot, net.chiretallyn.jing_zero.vulkan.VulkanGpuProfiler.GpuPass.HWRT_TRACE);
            try {
                VulkanFastCmd.cmdDispatch(cmdAddr, (width + 7) / 8, (height + 7) / 8, 1);
            } finally {
                gpuProf.endPass(cmd, slot, net.chiretallyn.jing_zero.vulkan.VulkanGpuProfiler.GpuPass.HWRT_TRACE);
                prof.end(net.chiretallyn.jing_zero.profiler.ProfilerDomain.JZ_RAYTRACING, tTrace, "ShaderSystem::IgpuHybridRayQuery");
            }
        } else {
            VulkanFastCmd.cmdBindPipeline(cmdAddr, 1000165000 /* VK_PIPELINE_BIND_POINT_RAY_TRACING_KHR */, rtPipeline.address());
            MemorySegment set1 = VulkanPbrMaterialManager.getInstance().getSet1DescriptorSet();
            MemorySegment pSets = arena.allocateFrom(ValueLayout.JAVA_LONG, set0.address(), set1.address());
            VulkanFastCmd.cmdBindDescriptorSets(cmdAddr, 1000165000, rtPipelineLayout.address(), 0, 2, pSets.address(), 0, 0L);
            VulkanFastCmd.cmdPushConstants(cmdAddr, rtPipelineLayout.address(), 0x00000100 | 0x00000200 | 0x00000400 | 0x00000800, 0, 32, pc.address());

            long tTrace = prof.begin(net.chiretallyn.jing_zero.profiler.ProfilerDomain.JZ_RAYTRACING, "ShaderSystem::cmdTraceRaysKHR");
            gpuProf.beginPass(cmd, slot, net.chiretallyn.jing_zero.vulkan.VulkanGpuProfiler.GpuPass.HWRT_TRACE);
            try {
                VulkanFastCmd.cmdTraceRaysKHR(
                        cmdAddr,
                        activeSBT.getRaygenRegion().address(),
                        activeSBT.getMissRegion().address(),
                        activeSBT.getHitRegion().address(),
                        activeSBT.getCallableRegion().address(),
                        width,
                        height,
                        1
                );
            } finally {
                gpuProf.endPass(cmd, slot, net.chiretallyn.jing_zero.vulkan.VulkanGpuProfiler.GpuPass.HWRT_TRACE);
                prof.end(net.chiretallyn.jing_zero.profiler.ProfilerDomain.JZ_RAYTRACING, tTrace, "ShaderSystem::cmdTraceRaysKHR");
            }
        }

        // 7. Barrier RT / Compute PT / iGPU Hybrid RayQuery -> Compute Denoiser / Transfer
        int traceProducerStage = (useComputePt || useIgpuHybridRq)
                ? Vulkan.VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT()
                : Vulkan.VK_PIPELINE_STAGE_RAY_TRACING_SHADER_BIT_KHR();
        MemorySegment memBarrier = VkMemoryBarrier.allocate(arena);
        VkMemoryBarrier.sType(memBarrier, Vulkan.VK_STRUCTURE_TYPE_MEMORY_BARRIER());
        VkMemoryBarrier.pNext(memBarrier, MemorySegment.NULL);
        VkMemoryBarrier.srcAccessMask(memBarrier, shaderWAccess);
        VkMemoryBarrier.dstAccessMask(memBarrier, shaderRAccess);
        VulkanFastCmd.cmdPipelineBarrier(cmdAddr,
                traceProducerStage,
                Vulkan.VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT(),
                0, 1, memBarrier.address(), 0, 0L, 0, 0L);

        // 8. Dispatch 5-Pass Ping-Pong A-SVGF 2.0 Denoiser (Pass 0=Temporal/Firefly, Passes 1..4=A-Trous 1,2,4,8)
        if (!denoiserPipeline.equals(MemorySegment.NULL) && cfgGpuDenoiser) {
            if (historyNeedsSeed) {
                if (inWorld && loggedRtDispatchOnce) {
                    LOGGER.warn("[JingZero-GlitchDiag] Denoiser historyNeedsSeed triggered mid-gameplay ({}x{}, frame={}).",
                            width, height, frameCounter);
                }
                MemorySegment seedBars = batchSched.borrowImageBarrierArray(7);
                net.chiretallyn.jing_zero.vulkan.VulkanBatchCallScheduler.writeImageBarrier(seedBars, 0, imgRadiance.image().address(), 1, 6, shaderWAccess, transferRAccess, 1, 0, 1, 0, 1);
                net.chiretallyn.jing_zero.vulkan.VulkanBatchCallScheduler.writeImageBarrier(seedBars, 1, imgHistory.image().address(), 1, 7, shaderRwAccess, transferWAccess, 1, 0, 1, 0, 1);
                net.chiretallyn.jing_zero.vulkan.VulkanBatchCallScheduler.writeImageBarrier(seedBars, 2, imgFastHistory.image().address(), 1, 7, shaderRwAccess, transferWAccess, 1, 0, 1, 0, 1);
                net.chiretallyn.jing_zero.vulkan.VulkanBatchCallScheduler.writeImageBarrier(seedBars, 3, imgNormalDepth.image().address(), 1, 6, shaderWAccess, transferRAccess, 1, 0, 1, 0, 1);
                net.chiretallyn.jing_zero.vulkan.VulkanBatchCallScheduler.writeImageBarrier(seedBars, 4, imgPrevNormalDepth.image().address(), 1, 7, shaderRwAccess, transferWAccess, 1, 0, 1, 0, 1);
                net.chiretallyn.jing_zero.vulkan.VulkanBatchCallScheduler.writeImageBarrier(seedBars, 5, imgCurrentSpecular.image().address(), 1, 6, shaderWAccess, transferRAccess, 1, 0, 1, 0, 1);
                net.chiretallyn.jing_zero.vulkan.VulkanBatchCallScheduler.writeImageBarrier(seedBars, 6, imgHistorySpecular.image().address(), 1, 7, shaderRwAccess, transferWAccess, 1, 0, 1, 0, 1);
                VulkanFastCmd.cmdPipelineBarrier(cmdAddr, rtComputeMask, 0x1000 /* TRANSFER */, 0, 0, 0L, 0, 0L, 7, seedBars.address());
                batchSched.recordBarrierBatch(7);

                copyImage2D(cmdAddr, imgRadiance.image().address(), imgHistory.image().address(), width, height, arena);
                copyImage2D(cmdAddr, imgRadiance.image().address(), imgFastHistory.image().address(), width, height, arena);
                copyImage2D(cmdAddr, imgNormalDepth.image().address(), imgPrevNormalDepth.image().address(), width, height, arena);
                copyImage2D(cmdAddr, imgCurrentSpecular.image().address(), imgHistorySpecular.image().address(), width, height, arena);

                net.chiretallyn.jing_zero.vulkan.VulkanBatchCallScheduler.writeImageBarrier(seedBars, 0, imgRadiance.image().address(), 6, 1, transferRAccess, shaderRAccess, 1, 0, 1, 0, 1);
                net.chiretallyn.jing_zero.vulkan.VulkanBatchCallScheduler.writeImageBarrier(seedBars, 1, imgHistory.image().address(), 7, 1, transferWAccess, shaderRwAccess, 1, 0, 1, 0, 1);
                net.chiretallyn.jing_zero.vulkan.VulkanBatchCallScheduler.writeImageBarrier(seedBars, 2, imgFastHistory.image().address(), 7, 1, transferWAccess, shaderRwAccess, 1, 0, 1, 0, 1);
                net.chiretallyn.jing_zero.vulkan.VulkanBatchCallScheduler.writeImageBarrier(seedBars, 3, imgNormalDepth.image().address(), 6, 1, transferRAccess, shaderRAccess, 1, 0, 1, 0, 1);
                net.chiretallyn.jing_zero.vulkan.VulkanBatchCallScheduler.writeImageBarrier(seedBars, 4, imgPrevNormalDepth.image().address(), 7, 1, transferWAccess, shaderRAccess, 1, 0, 1, 0, 1);
                net.chiretallyn.jing_zero.vulkan.VulkanBatchCallScheduler.writeImageBarrier(seedBars, 5, imgCurrentSpecular.image().address(), 6, 1, transferRAccess, shaderRAccess, 1, 0, 1, 0, 1);
                net.chiretallyn.jing_zero.vulkan.VulkanBatchCallScheduler.writeImageBarrier(seedBars, 6, imgHistorySpecular.image().address(), 7, 1, transferWAccess, shaderRwAccess, 1, 0, 1, 0, 1);
                VulkanFastCmd.cmdPipelineBarrier(cmdAddr, 0x1000 /* TRANSFER */, Vulkan.VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT(), 0, 0, 0L, 0, 0L, 7, seedBars.address());
                batchSched.recordBarrierBatch(7);
                historyNeedsSeed = false;
            }

            // Mip 0 is already in GENERAL from gbufBarriers (line 2213); transition mips 1..N-1 from UNDEFINED -> GENERAL
            // so Binding 7 (inHdrMipPyramid) matches VK_IMAGE_LAYOUT_GENERAL across all mips (VUID-vkCmdDispatch-imageLayout-00344).
            if (denoisedMipLevels > 1) {
                transitionImageSingleMip(cmd, imgDenoised.image(), 0 /* UNDEFINED */, 1 /* GENERAL */,
                        0, Vulkan.VK_ACCESS_SHADER_READ_BIT(),
                        Vulkan.VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT()
                                | Vulkan.VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT()
                                | 0x00001000 /* TRANSFER */,
                        Vulkan.VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT(),
                        1, denoisedMipLevels - 1, arena);
            }

            VulkanFastCmd.cmdBindPipeline(cmdAddr, 1 /* COMPUTE */, denoiserPipeline.address());
            int groupX = (width + 15) / 16;
            int groupY = (height + 15) / 16;
            int activeATrous = Math.max(0, Math.min(4, cfgDenoiserPasses));
            // When DLSS-RR is enabled on HWRT, keep imgRadiance 100% raw noisy linear HDR (never overwrite
            // it with even A-Trous ping-pong passes) and skip redundant A-Trous blur passes for extra FPS!
            boolean rrRawInputMode = cfgDlssEnabled
                    && !useComputePt && !useIgpuHybridRq
                    && net.chiretallyn.jing_zero.vulkan.VulkanDlssUpscaler.getInstance().shouldUseRayReconstruction();
            int totalPasses = rrRawInputMode ? 1 : (1 + activeATrous); // Always odd (1) for DLSS-RR -> imgRadiance stays raw!
            int[] allSteps = {0, 1, 2, 4, 8};
            float[] phiColors = {1.4f, 1.4f, 1.25f, 1.1f, 0.95f};

            MemorySegment pDenSet = arena.allocate(ValueLayout.JAVA_LONG);
            MemorySegment dpc = arena.allocate(28);
            dpc.set(ValueLayout.JAVA_FLOAT, 8, 0.35f);  // phiNormal
            dpc.set(ValueLayout.JAVA_FLOAT, 12, 0.5f);  // phiDepth
            dpc.set(ValueLayout.JAVA_FLOAT, 16, cfgAutoExposureKey);
            dpc.set(ValueLayout.JAVA_FLOAT, 20, cfgAutoExposureEnabled ? 1.0f : 0.0f);
            dpc.set(ValueLayout.JAVA_INT, 24, resolveStarburstArms());

            long tDen = prof.begin(net.chiretallyn.jing_zero.profiler.ProfilerDomain.JZ_RAYTRACING, "ShaderSystem::DenoiserSVGF");
            gpuProf.beginPass(cmd, slot, net.chiretallyn.jing_zero.vulkan.VulkanGpuProfiler.GpuPass.DENOISER_SVGF);
            try {
                for (int pass = 0; pass < totalPasses; pass++) {
                    pDenSet.set(ValueLayout.JAVA_LONG, 0, denoiserDescriptorSets[pass & 1].address());
                    VulkanFastCmd.cmdBindDescriptorSets(cmdAddr, 1, denoiserPipelineLayout.address(), 0, 1, pDenSet.address(), 0, 0L);

                    dpc.set(ValueLayout.JAVA_INT, 0, allSteps[pass]);
                    dpc.set(ValueLayout.JAVA_FLOAT, 4, phiColors[pass]);
                    VulkanFastCmd.cmdPushConstants(cmdAddr, denoiserPipelineLayout.address(), 0x00000020 /* COMPUTE */, 0, 28, dpc.address());
                    VulkanFastCmd.cmdDispatch(cmdAddr, groupX, groupY, 1);

                    if (pass + 1 < totalPasses) {
                        VulkanFastCmd.cmdPipelineBarrier(cmdAddr,
                                Vulkan.VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT(),
                                Vulkan.VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT(),
                                0, 1, memBarrier.address(), 0, 0L, 0, 0L);
                    }
                }
            } finally {
                gpuProf.endPass(cmd, slot, net.chiretallyn.jing_zero.vulkan.VulkanGpuProfiler.GpuPass.DENOISER_SVGF);
                prof.end(net.chiretallyn.jing_zero.profiler.ProfilerDomain.JZ_RAYTRACING, tDen, "ShaderSystem::DenoiserSVGF");
            }

            // Merge imgRadiance/imgDenoised (if landedInRadiance) AND imgNormalDepth/imgPrevNormalDepth
            // into ONE pre-copy barrier, copy both, and ONE post-copy barrier (cuts 4 barriers -> 2!).
            boolean landedInRadiance = ((totalPasses & 1) == 0);
            if (landedInRadiance) {
                MemorySegment preBars = batchSched.borrowImageBarrierArray(4);
                net.chiretallyn.jing_zero.vulkan.VulkanBatchCallScheduler.writeImageBarrier(preBars, 0, imgRadiance.image().address(), 1, 6 /* TRANSFER_SRC */, shaderWAccess, transferRAccess, 1, 0, 1, 0, 1);
                net.chiretallyn.jing_zero.vulkan.VulkanBatchCallScheduler.writeImageBarrier(preBars, 1, imgDenoised.image().address(), 1, 7 /* TRANSFER_DST */, shaderRAccess, transferWAccess, 1, 0, 1, 0, 1);
                net.chiretallyn.jing_zero.vulkan.VulkanBatchCallScheduler.writeImageBarrier(preBars, 2, imgNormalDepth.image().address(), 1, 6, shaderRwAccess, transferRAccess, 1, 0, 1, 0, 1);
                net.chiretallyn.jing_zero.vulkan.VulkanBatchCallScheduler.writeImageBarrier(preBars, 3, imgPrevNormalDepth.image().address(), 1, 7, shaderRwAccess, transferWAccess, 1, 0, 1, 0, 1);
                VulkanFastCmd.cmdPipelineBarrier(cmdAddr, Vulkan.VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT(), 0x1000 /* TRANSFER */, 0, 0, 0L, 0, 0L, 4, preBars.address());
                batchSched.recordBarrierBatch(4);

                copyImage2D(cmdAddr, imgRadiance.image().address(), imgDenoised.image().address(), width, height, arena);
                copyImage2D(cmdAddr, imgNormalDepth.image().address(), imgPrevNormalDepth.image().address(), width, height, arena);

                MemorySegment postBars = batchSched.borrowImageBarrierArray(3);
                net.chiretallyn.jing_zero.vulkan.VulkanBatchCallScheduler.writeImageBarrier(postBars, 0, imgDenoised.image().address(), 7, 1 /* GENERAL */, transferWAccess, shaderRwAccess, 1, 0, 1, 0, 1);
                net.chiretallyn.jing_zero.vulkan.VulkanBatchCallScheduler.writeImageBarrier(postBars, 1, imgPrevNormalDepth.image().address(), 7, 1, transferWAccess, shaderRAccess, 1, 0, 1, 0, 1);
                net.chiretallyn.jing_zero.vulkan.VulkanBatchCallScheduler.writeImageBarrier(postBars, 2, imgNormalDepth.image().address(), 6, 1, transferRAccess, shaderRAccess, 1, 0, 1, 0, 1);
                VulkanFastCmd.cmdPipelineBarrier(cmdAddr, 0x1000 /* TRANSFER */,
                        rtComputeMask,
                        0, 0, 0L, 0, 0L, 3, postBars.address());
                batchSched.recordBarrierBatch(3);
            } else {
                // Update imgPrevNormalDepth from current imgNormalDepth via batched 2-image barriers
                MemorySegment ndBars = batchSched.borrowImageBarrierArray(2);
                net.chiretallyn.jing_zero.vulkan.VulkanBatchCallScheduler.writeImageBarrier(ndBars, 0, imgNormalDepth.image().address(), 1, 6, shaderRwAccess, transferRAccess, 1, 0, 1, 0, 1);
                net.chiretallyn.jing_zero.vulkan.VulkanBatchCallScheduler.writeImageBarrier(ndBars, 1, imgPrevNormalDepth.image().address(), 1, 7, shaderRwAccess, transferWAccess, 1, 0, 1, 0, 1);
                VulkanFastCmd.cmdPipelineBarrier(cmdAddr, Vulkan.VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT(), 0x1000, 0, 0, 0L, 0, 0L, 2, ndBars.address());
                batchSched.recordBarrierBatch(2);
                copyImage2D(cmdAddr, imgNormalDepth.image().address(), imgPrevNormalDepth.image().address(), width, height, arena);
                net.chiretallyn.jing_zero.vulkan.VulkanBatchCallScheduler.writeImageBarrier(ndBars, 0, imgPrevNormalDepth.image().address(), 7, 1, transferWAccess, shaderRAccess, 1, 0, 1, 0, 1);
                net.chiretallyn.jing_zero.vulkan.VulkanBatchCallScheduler.writeImageBarrier(ndBars, 1, imgNormalDepth.image().address(), 6, 1, transferRAccess, shaderRAccess, 1, 0, 1, 0, 1);
                VulkanFastCmd.cmdPipelineBarrier(cmdAddr, 0x1000,
                        rtComputeMask,
                        0, 0, 0L, 0, 0L, 2, ndBars.address());
                batchSched.recordBarrierBatch(2);
            }

            // Final pass landed in imgDenoised mip 0 (GENERAL) -> generate full 1x1 hardware HDR mipmap chain
            generateHdrMipmapsAndTransitionToShaderRead(cmd, imgDenoised.image(), width, height, denoisedMipLevels,
                    Vulkan.VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT(), arena);
            long tPost = prof.begin(net.chiretallyn.jing_zero.profiler.ProfilerDomain.JZ_RAYTRACING, "ShaderSystem::GlareAndPost");
            gpuProf.beginPass(cmd, slot, net.chiretallyn.jing_zero.vulkan.VulkanGpuProfiler.GpuPass.GLARE_POST);
            try {
                dispatchSurfaceWarpedOpticalGlare(cmd, cmdAddr, width, height, !landedInRadiance, arena);
                dispatchPostEffects(cmd, cmdAddr, width, height, arena);
            } finally {
                gpuProf.endPass(cmd, slot, net.chiretallyn.jing_zero.vulkan.VulkanGpuProfiler.GpuPass.GLARE_POST);
                prof.end(net.chiretallyn.jing_zero.profiler.ProfilerDomain.JZ_RAYTRACING, tPost, "ShaderSystem::GlareAndPost");
            }
        } else {
            this.lastXessRan = false;
            this.lastUpscalerRan = false;
            // Even with denoiser disabled, copy mip 0 into imgDenoised via 1 merged barrier
            MemorySegment copyPreBars = batchSched.borrowImageBarrierArray(2);
            net.chiretallyn.jing_zero.vulkan.VulkanBatchCallScheduler.writeImageBarrier(copyPreBars, 0, imgRadiance.image().address(), 1, 6 /* TRANSFER_SRC */, shaderWAccess, transferRAccess, 1, 0, 1, 0, 1);
            net.chiretallyn.jing_zero.vulkan.VulkanBatchCallScheduler.writeImageBarrier(copyPreBars, 1, imgDenoised.image().address(), 0, 7 /* TRANSFER_DST */, 0, transferWAccess, 1, 0, 1, 0, 1);
            VulkanFastCmd.cmdPipelineBarrier(cmdAddr,
                    rtComputeMask
                            | Vulkan.VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT(),
                    0x1000 /* TRANSFER */, 0, 0, 0L, 0, 0L, 2, copyPreBars.address());
            batchSched.recordBarrierBatch(2);
            copyImage2D(cmdAddr, imgRadiance.image().address(), imgDenoised.image().address(), width, height, arena);
            transitionImageSingleMip(cmd, imgDenoised.image(), 7, 1 /* GENERAL */, transferWAccess, transferRAccess,
                    0x1000 /* TRANSFER */, 0x1000 /* TRANSFER */, 0, 1, arena);
            generateHdrMipmapsAndTransitionToShaderRead(cmd, imgDenoised.image(), width, height, denoisedMipLevels,
                    0x1000 /* TRANSFER */, arena);
            dispatchSurfaceWarpedOpticalGlare(cmd, cmdAddr, width, height, false, arena);
            dispatchPostEffects(cmd, cmdAddr, width, height, arena);
        }

        // Transition HWRT / ComputePT R32_SFLOAT depth buffer to SHADER_READ_ONLY_OPTIMAL for Hi-Z pyramid, Upscalers & fragment composite Z-buffer write
        transitionImage(cmd, imgHwrtDepth.image(), 1 /* GENERAL */, 5 /* SHADER_READ_ONLY */,
                shaderWAccess, shaderRAccess,
                traceProducerStage,
                0x00000080 /* FRAGMENT */ | 0x00000800 /* COMPUTE */, 1, arena);
        long tHiz = prof.begin(net.chiretallyn.jing_zero.profiler.ProfilerDomain.JZ_MESHLET, "HiZ::Downsample");
        gpuProf.beginPass(cmd, slot, net.chiretallyn.jing_zero.vulkan.VulkanGpuProfiler.GpuPass.HIZ_DOWNSAMPLE);
        try {
            net.chiretallyn.jing_zero.vulkan.VulkanHiZPyramid.getInstance()
                    .dispatchDownsample(cmd, imgHwrtDepth.image(), imgHwrtDepth.imageView(), width, height, 1);
        } finally {
            gpuProf.endPass(cmd, slot, net.chiretallyn.jing_zero.vulkan.VulkanGpuProfiler.GpuPass.HIZ_DOWNSAMPLE);
            prof.end(net.chiretallyn.jing_zero.profiler.ProfilerDomain.JZ_MESHLET, tHiz, "HiZ::Downsample");
        }

        // Super-Resolution Upscaler Pass (DLSS-SR / DLSS-RR / XeSS-SR / XeAA / Streamline NIS / DeepDVC)
        // AFTER Auto-Exposure + FH5 Starburst Glare + Post Effects:
        // All read inputs (imgDenoised, imgHwrtDepth, imgMotionVector, imgReactiveMask) are in SHADER_READ_ONLY_OPTIMAL!
        boolean xessRan = false;
        boolean dlssRan = false;
        if (cfgGpuDenoiser && (cfgDlssEnabled || cfgXessEnabled || cfgStreamlineNisEnabled || cfgDeepDvcEnabled) && imgXessOutput != null) {
            VulkanContext vctx = VulkanContext.getInstance();
            var sl = (cfgDlssEnabled || cfgStreamlineNisEnabled || cfgDeepDvcEnabled)
                    ? net.chiretallyn.jing_zero.vulkan.VulkanDlssUpscaler.getInstance() : null;
            boolean slReady = (sl != null) && sl.ensureInitialized(
                    vctx.getVkInstance(), vctx.getPhysicalDeviceInfo().device(), device,
                    vctx.getGraphicsQueueFamily(), displayWidth, displayHeight, cfgDlssMode, cfgStreamlineNisEnabled);
            var xess = (!slReady && cfgXessEnabled)
                    ? net.chiretallyn.jing_zero.vulkan.VulkanXessUpscaler.getInstance() : null;
            boolean xessReady = (xess != null) && xess.ensureInitialized(
                    vctx.getVkInstance(), vctx.getPhysicalDeviceInfo().device(), device,
                    displayWidth, displayHeight, cfgXessMode);

            if (slReady || xessReady) {
                long tUp = prof.begin(net.chiretallyn.jing_zero.profiler.ProfilerDomain.JZ_RAYTRACING, "ShaderSystem::Upscaler");
                gpuProf.beginPass(cmd, slot, net.chiretallyn.jing_zero.vulkan.VulkanGpuProfiler.GpuPass.UPSCALER);
                try {
                    boolean runSpatialOrAiScaler = (slReady && (cfgDlssEnabled || cfgStreamlineNisEnabled)) || xessReady;
                    boolean feedRrGbuf = slReady && cfgDlssEnabled && sl.shouldUseRayReconstruction()
                            && !useComputePt && !useIgpuHybridRq
                            && imgDlssDiffuseAlbedo != null && imgDlssSpecularAlbedo != null
                            && imgDlssNormalRoughness != null && imgDlssSpecHitDist != null;
                    if (runSpatialOrAiScaler) {
                        int nBars = feedRrGbuf ? 8 : 3;
                        MemorySegment upPreBars = batchSched.borrowImageBarrierArray(nBars);
                        net.chiretallyn.jing_zero.vulkan.VulkanBatchCallScheduler.writeImageBarrier(upPreBars, 0, imgMotionVector.image().address(), 1, 5, shaderWAccess, shaderRAccess, 1, 0, 1, 0, 1);
                        net.chiretallyn.jing_zero.vulkan.VulkanBatchCallScheduler.writeImageBarrier(upPreBars, 1, imgReactiveMask.image().address(), 1, 5, shaderWAccess, shaderRAccess, 1, 0, 1, 0, 1);
                        net.chiretallyn.jing_zero.vulkan.VulkanBatchCallScheduler.writeImageBarrier(upPreBars, 2, imgXessOutput.image().address(), 0, 1, 0, shaderRwAccess, 1, 0, 1, 0, 1);
                        if (feedRrGbuf) {
                            net.chiretallyn.jing_zero.vulkan.VulkanBatchCallScheduler.writeImageBarrier(upPreBars, 3, imgRadiance.image().address(), 1, 5, shaderWAccess, shaderRAccess, 1, 0, 1, 0, 1);
                            net.chiretallyn.jing_zero.vulkan.VulkanBatchCallScheduler.writeImageBarrier(upPreBars, 4, imgDlssDiffuseAlbedo.image().address(), 1, 5, shaderWAccess, shaderRAccess, 1, 0, 1, 0, 1);
                            net.chiretallyn.jing_zero.vulkan.VulkanBatchCallScheduler.writeImageBarrier(upPreBars, 5, imgDlssSpecularAlbedo.image().address(), 1, 5, shaderWAccess, shaderRAccess, 1, 0, 1, 0, 1);
                            net.chiretallyn.jing_zero.vulkan.VulkanBatchCallScheduler.writeImageBarrier(upPreBars, 6, imgDlssNormalRoughness.image().address(), 1, 5, shaderWAccess, shaderRAccess, 1, 0, 1, 0, 1);
                            net.chiretallyn.jing_zero.vulkan.VulkanBatchCallScheduler.writeImageBarrier(upPreBars, 7, imgDlssSpecHitDist.image().address(), 1, 5, shaderWAccess, shaderRAccess, 1, 0, 1, 0, 1);
                        }
                        VulkanFastCmd.cmdPipelineBarrier(cmdAddr,
                                Vulkan.VK_PIPELINE_STAGE_RAY_TRACING_SHADER_BIT_KHR()
                                        | Vulkan.VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT()
                                        | Vulkan.VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT(),
                                Vulkan.VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT(),
                                0, 0, 0L, 0, 0L, nBars, upPreBars.address());
                        batchSched.recordBarrierBatch(nBars);
                    }

                    if (slReady) {
                        MemorySegment denoisedMip0 = !imgDenoisedMip0View.equals(MemorySegment.NULL) ? imgDenoisedMip0View : imgDenoised.imageView();
                        if (cfgDlssEnabled) {
                            if (!MklMath.invert4x4(scratchCurViewProj, scratchCurViewProjInv)) {
                                setIdentityMat4(scratchCurViewProjInv);
                            }
                            if (!MklMath.invert4x4(prevViewProj, scratchPrevViewProjInv)) {
                                setIdentityMat4(scratchPrevViewProjInv);
                            }
                            GpuDataVectorAccelerator.multiplyMat4ColumnMajor(prevViewProj, 0, scratchCurViewProjInv, 0, scratchClipToPrevClip, 0);
                            GpuDataVectorAccelerator.multiplyMat4ColumnMajor(scratchCurViewProj, 0, scratchPrevViewProjInv, 0, scratchPrevClipToClip, 0);
                            if (feedRrGbuf) {
                                // Feed RAW noisy linear HDR (imgRadiance) + full PBR G-Buffer tags straight to NVIDIA Transformer DLSS-RR!
                                dlssRan = sl.executeWithGbuffer(
                                        cmd,
                                        imgRadiance.image(), imgRadiance.imageView(), imgRadiance.memoryHandle(), width, height, 97, 1,
                                        imgMotionVector.image(), imgMotionVector.imageView(), imgMotionVector.memoryHandle(), 83,
                                        imgHwrtDepth.image(), imgHwrtDepth.imageView(), imgHwrtDepth.memoryHandle(), 100,
                                        imgReactiveMask.image(), imgReactiveMask.imageView(), imgReactiveMask.memoryHandle(), 9,
                                        imgDlssDiffuseAlbedo.image(), imgDlssDiffuseAlbedo.imageView(), imgDlssDiffuseAlbedo.memoryHandle(), 97,
                                        imgDlssSpecularAlbedo.image(), imgDlssSpecularAlbedo.imageView(), imgDlssSpecularAlbedo.memoryHandle(), 97,
                                        imgDlssNormalRoughness.image(), imgDlssNormalRoughness.imageView(), imgDlssNormalRoughness.memoryHandle(), 97,
                                        imgDlssSpecHitDist.image(), imgDlssSpecHitDist.imageView(), imgDlssSpecHitDist.memoryHandle(), 100,
                                        imgXessOutput.image(), imgXessOutput.imageView(), imgXessOutput.memoryHandle(), displayWidth, displayHeight, 97,
                                        scratchCurProj, scratchProjInv,
                                        scratchClipToPrevClip, scratchPrevClipToClip, scratchCurView, scratchViewInv,
                                        lastJitterX, lastJitterY, frameCounter <= 1, (float) Math.toRadians(70.0), frameCounter);
                                if (!dlssRan) {
                                    dlssRan = sl.execute(
                                            cmd,
                                            imgDenoised.image(), denoisedMip0, imgDenoised.memoryHandle(), width, height, 97, denoisedMipLevels,
                                            imgMotionVector.image(), imgMotionVector.imageView(), imgMotionVector.memoryHandle(), 83,
                                            imgHwrtDepth.image(), imgHwrtDepth.imageView(), imgHwrtDepth.memoryHandle(), 100,
                                            imgReactiveMask.image(), imgReactiveMask.imageView(), imgReactiveMask.memoryHandle(), 9,
                                            imgXessOutput.image(), imgXessOutput.imageView(), imgXessOutput.memoryHandle(), displayWidth, displayHeight, 97,
                                            scratchCurProj, scratchProjInv,
                                            scratchClipToPrevClip, scratchPrevClipToClip, scratchViewInv,
                                            lastJitterX, lastJitterY, frameCounter <= 1, (float) Math.toRadians(70.0), frameCounter);
                                }
                            } else {
                                dlssRan = sl.execute(
                                        cmd,
                                        imgDenoised.image(), denoisedMip0, imgDenoised.memoryHandle(), width, height, 97, denoisedMipLevels,
                                        imgMotionVector.image(), imgMotionVector.imageView(), imgMotionVector.memoryHandle(), 83,
                                        imgHwrtDepth.image(), imgHwrtDepth.imageView(), imgHwrtDepth.memoryHandle(), 100,
                                        imgReactiveMask.image(), imgReactiveMask.imageView(), imgReactiveMask.memoryHandle(), 9,
                                        imgXessOutput.image(), imgXessOutput.imageView(), imgXessOutput.memoryHandle(), displayWidth, displayHeight, 97,
                                        scratchCurProj, scratchProjInv,
                                        scratchClipToPrevClip, scratchPrevClipToClip, scratchViewInv,
                                        lastJitterX, lastJitterY, frameCounter <= 1, (float) Math.toRadians(70.0), frameCounter);
                            }
                        } else if (cfgStreamlineNisEnabled) {
                            dlssRan = sl.executeNis(
                                    cmd,
                                    imgDenoised.image(), denoisedMip0, imgDenoised.memoryHandle(), width, height, 97, denoisedMipLevels,
                                    imgXessOutput.image(), imgXessOutput.imageView(), imgXessOutput.memoryHandle(), displayWidth, displayHeight, 97);
                        }
                        // Note: DeepDVC is strictly a POST-TONEMAP display-referred LDR [0..1] filter (running it
                        // here on pre-tonemap linear HDR RGBA16F [0..64] solarizes/inverts the sky & gamma!).
                        // Post-tonemap LDR DeepDVC runs inside VulkanDrawBridge right after ACES tonemapping on the UNORM swapchain!
                    }
                    if (!dlssRan && xessReady) {
                        MemorySegment denoisedMip0 = !imgDenoisedMip0View.equals(MemorySegment.NULL) ? imgDenoisedMip0View : imgDenoised.imageView();
                        xessRan = xess.execute(
                                cmd,
                                imgDenoised.image(), denoisedMip0, width, height, 97,
                                imgMotionVector.image(), imgMotionVector.imageView(), 83,
                                imgHwrtDepth.image(), imgHwrtDepth.imageView(), 100,
                                imgReactiveMask.image(), imgReactiveMask.imageView(), 9 /* R8_UNORM */,
                                imgXessOutput.image(), imgXessOutput.imageView(), displayWidth, displayHeight, 97,
                                lastJitterX, lastJitterY, frameCounter <= 1);
                    }
                    if (dlssRan || xessRan) {
                        transitionImage(cmd, imgXessOutput.image(), 1, 5 /* SHADER_READ_ONLY */, shaderRwAccess, shaderRAccess,
                                Vulkan.VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT(), Vulkan.VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT(), 1, arena);
                    }
                } finally {
                    gpuProf.endPass(cmd, slot, net.chiretallyn.jing_zero.vulkan.VulkanGpuProfiler.GpuPass.UPSCALER);
                    prof.end(net.chiretallyn.jing_zero.profiler.ProfilerDomain.JZ_RAYTRACING, tUp, "ShaderSystem::Upscaler");
                }
            }
        }
        this.lastXessRan = xessRan;
        this.lastUpscalerRan = xessRan || dlssRan;
        MemorySegment screenClampSampler = !moonSampler.equals(MemorySegment.NULL) ? moonSampler : skySampler;
        MemorySegment compositeView = !imgDenoisedSampledView.equals(MemorySegment.NULL) ? imgDenoisedSampledView : imgDenoised.imageView();
        MemorySegment finalCompositeView = (this.lastUpscalerRan && imgXessOutput != null)
                ? imgXessOutput.imageView()
                : compositeView;
        long compAddr = finalCompositeView.address();
        long depthAddr = imgHwrtDepth.imageView().address();
        if (lastBoundRtCompositeViewAddr != compAddr || lastBoundRtDepthViewAddr != depthAddr) {
            VulkanTextureManager.getInstance().bindRtCompositeView(finalCompositeView, screenClampSampler, imgHwrtDepth.imageView());
            lastBoundRtCompositeViewAddr = compAddr;
            lastBoundRtDepthViewAddr = depthAddr;
        }

        rtProducedFrameThisFrame = true;
        return true;
    }

    private void updateStaticDescriptors(Arena arena) {
        var vkl = net.chiretallyn.jing_zero.terrain.OpenVklAtmosphereEngine.getInstance();
        MemorySegment vklView = vkl.getVolumeImageView();
        MemorySegment vklSamp = vkl.getVolumeSampler();
        boolean hasVkl3d = vklView != null && !vklView.equals(MemorySegment.NULL)
                && vklSamp != null && !vklSamp.equals(MemorySegment.NULL);

        int maxWrites = 29 * FRAME_SLOTS + 24 + 4;
        MemorySegment writes = VkWriteDescriptorSet.allocateArray(maxWrites, arena);
        MemorySegment bufInfos = VkDescriptorBufferInfo.allocateArray(3 * FRAME_SLOTS, arena);
        MemorySegment imgInfos = VkDescriptorImageInfo.allocateArray(26 * FRAME_SLOTS + 24 + 4, arena);

        MemorySegment[] views = {imgRadiance.imageView(), imgNormalDepth.imageView(), imgMotionVector.imageView(), imgAlbedoRoughness.imageView()};
        MemorySegment dayV = !daySkyView.equals(MemorySegment.NULL) ? daySkyView : imgAlbedoRoughness.imageView();
        MemorySegment nightV = !nightSkyView.equals(MemorySegment.NULL) ? nightSkyView : dayV;
        MemorySegment endV = !endSkyView.equals(MemorySegment.NULL) ? endSkyView : nightV;
        MemorySegment netherV = !netherSkyView.equals(MemorySegment.NULL) ? netherSkyView : endV;
        MemorySegment moonV = !moonView.equals(MemorySegment.NULL) ? moonView : dayV;
        MemorySegment moonSamp = !moonSampler.equals(MemorySegment.NULL) ? moonSampler : skySampler;
        MemorySegment[] skySamplers = {skySampler, skySampler, moonSamp, skySampler, skySampler};
        MemorySegment[] skyViews = {dayV, nightV, moonV, endV, netherV};
        int[] skyBindings = {6, 7, 9, 10, 24};
        MemorySegment fSamp = !fluidSampler.equals(MemorySegment.NULL) ? fluidSampler : moonSamp;
        MemorySegment fViewA = (imgFluidSimA != null) ? imgFluidSimA.imageView() : dayV;
        MemorySegment fViewB = (imgFluidSimB != null) ? imgFluidSimB.imageView() : dayV;

        var gPipe = net.chiretallyn.jing_zero.vulkan.VulkanGraphicsPipeline.getInstance();
        boolean hasGbuf = gPipe.isHybridGbufferReady() && !gPipe.getGbufSampler().equals(MemorySegment.NULL);
        MemorySegment gbufSamp = hasGbuf ? gPipe.getGbufSampler() : fSamp;
        MemorySegment gbufFallback = (gbufDummyBlack != null) ? gbufDummyBlack.imageView() : dayV;
        MemorySegment[] gbufViews = hasGbuf
                ? new MemorySegment[]{gPipe.getGbufAlbedoView(), gPipe.getGbufNormalRoughView(), gPipe.getGbufMotionMetalView(), gPipe.getGbufWorldPosView()}
                : new MemorySegment[]{gbufFallback, gbufFallback, gbufFallback, gbufFallback};
        java.util.Arrays.fill(this.lastBoundGbufGenPerSlot, hasGbuf ? gPipe.getGbufGeneration() : -1);
        boolean hasSunSh = gPipe.isSunShadowReady();
        MemorySegment sunShView = hasSunSh ? gPipe.getSunShadowView()
                : (sunShadowDummyDepth != null ? sunShadowDummyDepth.imageView() : MemorySegment.NULL);
        MemorySegment sunShSamp = hasSunSh ? gPipe.getSunShadowSampler() : sunShadowDummySampler;
        java.util.Arrays.fill(this.lastBoundSunShadowGenPerSlot, hasSunSh ? gPipe.getSunShadowGeneration() : -1);

        int wIdx = 0;
        int bIdx = 0;
        int iIdx = 0;

        for (int s = 0; s < FRAME_SLOTS; s++) {
            MemorySegment set0 = set0DescriptorSets[s];

            // Set 0 Binding 1: CameraUBO
            MemorySegment uboInfo = VkDescriptorBufferInfo.asSlice(bufInfos, bIdx++);
            VkDescriptorBufferInfo.buffer(uboInfo, cameraUboCarriers[s].buffer());
            VkDescriptorBufferInfo.offset(uboInfo, 0L);
            VkDescriptorBufferInfo.range(uboInfo, CAMERA_UBO_SIZE);
            writeBuf(VkWriteDescriptorSet.asSlice(writes, wIdx++), set0, 1, 6, uboInfo);

            // Set 0 Bindings 2..5: G-Buffer Storage Images
            for (int i = 0; i < 4; i++) {
                MemorySegment ii = VkDescriptorImageInfo.asSlice(imgInfos, iIdx++);
                VkDescriptorImageInfo.sampler(ii, MemorySegment.NULL);
                VkDescriptorImageInfo.imageView(ii, views[i]);
                VkDescriptorImageInfo.imageLayout(ii, 1 /* GENERAL */);
                writeImg(VkWriteDescriptorSet.asSlice(writes, wIdx++), set0, 2 + i, 3, ii);
            }

            // Set 0 Bindings 6, 7, 9, 10 & 24: HDR BC6H Skybox Day/Night, Single Moon, End & Nether Panorama Samplers
            for (int i = 0; i < skyBindings.length; i++) {
                MemorySegment iiSky = VkDescriptorImageInfo.asSlice(imgInfos, iIdx++);
                VkDescriptorImageInfo.sampler(iiSky, skySamplers[i]);
                VkDescriptorImageInfo.imageView(iiSky, skyViews[i]);
                VkDescriptorImageInfo.imageLayout(iiSky, 5 /* SHADER_READ_ONLY */);
                writeImg(VkWriteDescriptorSet.asSlice(writes, wIdx++), set0, skyBindings[i], 1, iiSky);
            }

            // Set 0 Binding 8: InstanceGeometrySSBO
            MemorySegment ssboInfo = VkDescriptorBufferInfo.asSlice(bufInfos, bIdx++);
            VkDescriptorBufferInfo.buffer(ssboInfo, instanceSsboCarriers[s].buffer());
            VkDescriptorBufferInfo.offset(ssboInfo, 0L);
            VkDescriptorBufferInfo.range(ssboInfo, (long) MAX_SSBO_INSTANCES * 64L);
            writeBuf(VkWriteDescriptorSet.asSlice(writes, wIdx++), set0, 8, 7, ssboInfo);

            // Set 0 Binding 11: imgHwrtDepth (R32_SFLOAT Z-Buffer)
            MemorySegment iiDepth = VkDescriptorImageInfo.asSlice(imgInfos, iIdx++);
            VkDescriptorImageInfo.sampler(iiDepth, MemorySegment.NULL);
            VkDescriptorImageInfo.imageView(iiDepth, imgHwrtDepth.imageView());
            VkDescriptorImageInfo.imageLayout(iiDepth, 1 /* GENERAL */);
            writeImg(VkWriteDescriptorSet.asSlice(writes, wIdx++), set0, 11, 3, iiDepth);

            // Set 0 Binding 12: Navier-Stokes Fluid Field Sampler
            MemorySegment iiFluid = VkDescriptorImageInfo.asSlice(imgInfos, iIdx++);
            VkDescriptorImageInfo.sampler(iiFluid, fSamp);
            VkDescriptorImageInfo.imageView(iiFluid, fViewA);
            VkDescriptorImageInfo.imageLayout(iiFluid, 1 /* GENERAL */);
            writeImg(VkWriteDescriptorSet.asSlice(writes, wIdx++), set0, 12, 1, iiFluid);

            // Set 0 Bindings 13..14: ReSTIR DI/GI Spatiotemporal Reservoir Ping-Pong Images
            MemorySegment iiResA = VkDescriptorImageInfo.asSlice(imgInfos, iIdx++);
            VkDescriptorImageInfo.sampler(iiResA, MemorySegment.NULL);
            VkDescriptorImageInfo.imageView(iiResA, imgRestirReservoirA.imageView());
            VkDescriptorImageInfo.imageLayout(iiResA, 1 /* GENERAL */);
            writeImg(VkWriteDescriptorSet.asSlice(writes, wIdx++), set0, 13, 3, iiResA);

            MemorySegment iiResB = VkDescriptorImageInfo.asSlice(imgInfos, iIdx++);
            VkDescriptorImageInfo.sampler(iiResB, MemorySegment.NULL);
            VkDescriptorImageInfo.imageView(iiResB, imgRestirReservoirB.imageView());
            VkDescriptorImageInfo.imageLayout(iiResB, 1 /* GENERAL */);
            writeImg(VkWriteDescriptorSet.asSlice(writes, wIdx++), set0, 14, 3, iiResB);

            // Set 0 Bindings 15..16: Reactive Mask (R8) & Current Specular Radiance (RGBA16F)
            MemorySegment iiReact = VkDescriptorImageInfo.asSlice(imgInfos, iIdx++);
            VkDescriptorImageInfo.sampler(iiReact, MemorySegment.NULL);
            VkDescriptorImageInfo.imageView(iiReact, imgReactiveMask.imageView());
            VkDescriptorImageInfo.imageLayout(iiReact, 1 /* GENERAL */);
            writeImg(VkWriteDescriptorSet.asSlice(writes, wIdx++), set0, 15, 3, iiReact);

            MemorySegment iiSpec = VkDescriptorImageInfo.asSlice(imgInfos, iIdx++);
            VkDescriptorImageInfo.sampler(iiSpec, MemorySegment.NULL);
            VkDescriptorImageInfo.imageView(iiSpec, imgCurrentSpecular.imageView());
            VkDescriptorImageInfo.imageLayout(iiSpec, 1 /* GENERAL */);
            writeImg(VkWriteDescriptorSet.asSlice(writes, wIdx++), set0, 16, 3, iiSpec);

            // Set 0 Bindings 17..20: Faz 2 Hybrid Meshlet Primary Visibility G-Buffer MRT Samplers
            for (int g = 0; g < 4; g++) {
                MemorySegment iiGb = VkDescriptorImageInfo.asSlice(imgInfos, iIdx++);
                VkDescriptorImageInfo.sampler(iiGb, gbufSamp);
                VkDescriptorImageInfo.imageView(iiGb, gbufViews[g]);
                VkDescriptorImageInfo.imageLayout(iiGb, 5 /* SHADER_READ_ONLY */);
                writeImg(VkWriteDescriptorSet.asSlice(writes, wIdx++), set0, 17 + g, 1, iiGb);
            }

            // Set 0 Binding 21: 3D Irradiance Brick Cache SSBO (256 KB)
            if (irradianceBrickCacheCarrier != null) {
                MemorySegment brickInfo = VkDescriptorBufferInfo.asSlice(bufInfos, bIdx++);
                VkDescriptorBufferInfo.buffer(brickInfo, irradianceBrickCacheCarrier.buffer());
                VkDescriptorBufferInfo.offset(brickInfo, 0L);
                VkDescriptorBufferInfo.range(brickInfo, IRRADIANCE_BRICK_CACHE_BYTES);
                writeBuf(VkWriteDescriptorSet.asSlice(writes, wIdx++), set0, 21, 7, brickInfo);
            }

            // Set 0 Binding 22: OpenVKL 3D Atmospheric Density Volume Sampler (always bound via 1x1x1 dummy fallback
            // so VUID-vkCmdDispatch-None-08114 is satisfied even if OpenVKL native CPU device is unavailable!)
            MemorySegment bindVklView = hasVkl3d ? vklView : vklDummy3dView;
            MemorySegment bindVklSamp = hasVkl3d ? vklSamp : (!moonSampler.equals(MemorySegment.NULL) ? moonSampler : skySampler);
            if (bindVklView != null && !bindVklView.equals(MemorySegment.NULL)
                    && bindVklSamp != null && !bindVklSamp.equals(MemorySegment.NULL)) {
                MemorySegment iiVkl = VkDescriptorImageInfo.asSlice(imgInfos, iIdx++);
                VkDescriptorImageInfo.sampler(iiVkl, bindVklSamp);
                VkDescriptorImageInfo.imageView(iiVkl, bindVklView);
                VkDescriptorImageInfo.imageLayout(iiVkl, 5 /* SHADER_READ_ONLY */);
                writeImg(VkWriteDescriptorSet.asSlice(writes, wIdx++), set0, 22, 1, iiVkl);
            }

            // Set 0 Binding 23: Hardware Meshlet 2048x2048 D32F Sun Shadow Map (Hardware PCF)
            if (!sunShView.equals(MemorySegment.NULL) && !sunShSamp.equals(MemorySegment.NULL)) {
                MemorySegment iiSun = VkDescriptorImageInfo.asSlice(imgInfos, iIdx++);
                VkDescriptorImageInfo.sampler(iiSun, sunShSamp);
                VkDescriptorImageInfo.imageView(iiSun, sunShView);
                VkDescriptorImageInfo.imageLayout(iiSun, 5 /* SHADER_READ_ONLY */);
                writeImg(VkWriteDescriptorSet.asSlice(writes, wIdx++), set0, 23, 1, iiSun);
            }

            // Set 0 Bindings 25..28: Dedicated Linear PBR G-Buffer Outputs for NVIDIA DLSS Ray Reconstruction
            MemorySegment[] dlssViews = {
                    imgDlssDiffuseAlbedo.imageView(),
                    imgDlssSpecularAlbedo.imageView(),
                    imgDlssNormalRoughness.imageView(),
                    imgDlssSpecHitDist.imageView()
            };
            for (int d = 0; d < 4; d++) {
                MemorySegment iiDlss = VkDescriptorImageInfo.asSlice(imgInfos, iIdx++);
                VkDescriptorImageInfo.sampler(iiDlss, MemorySegment.NULL);
                VkDescriptorImageInfo.imageView(iiDlss, dlssViews[d]);
                VkDescriptorImageInfo.imageLayout(iiDlss, 1 /* GENERAL */);
                writeImg(VkWriteDescriptorSet.asSlice(writes, wIdx++), set0, 25 + d, 3, iiDlss);
            }

            // Set 0 Binding 29: Nether Portal 8-Frame 2DArray for Cross-Pixel Optical-Flow Interpolation
            if (!netherPortalView.equals(MemorySegment.NULL)) {
                MemorySegment pSamp = !portalSampler.equals(MemorySegment.NULL) ? portalSampler : skySampler;
                MemorySegment iiPortal = VkDescriptorImageInfo.asSlice(imgInfos, iIdx++);
                VkDescriptorImageInfo.sampler(iiPortal, pSamp);
                VkDescriptorImageInfo.imageView(iiPortal, netherPortalView);
                VkDescriptorImageInfo.imageLayout(iiPortal, 5 /* SHADER_READ_ONLY */);
                writeImg(VkWriteDescriptorSet.asSlice(writes, wIdx++), set0, 29, 1, iiPortal);
            }
        }

        // Denoiser Ping-Pong Sets [0] (inRadiance -> imgDenoised mip0) & [1] (imgDenoised mip0 -> imgRadiance) + Bindings 7..11
        MemorySegment denoisedWriteView = !imgDenoisedMip0View.equals(MemorySegment.NULL) ? imgDenoisedMip0View : imgDenoised.imageView();
        MemorySegment[][] dViewsPingPong = {
                {imgRadiance.imageView(), imgNormalDepth.imageView(), imgMotionVector.imageView(), imgHistory.imageView(), denoisedWriteView, imgPrevNormalDepth.imageView(), imgAlbedoRoughness.imageView()},
                {denoisedWriteView, imgNormalDepth.imageView(), imgMotionVector.imageView(), imgHistory.imageView(), imgRadiance.imageView(), imgPrevNormalDepth.imageView(), imgAlbedoRoughness.imageView()}
        };
        MemorySegment[] extraDenoiseViews = {
                imgFastHistory.imageView(),
                imgReactiveMask.imageView(),
                imgCurrentSpecular.imageView(),
                imgHistorySpecular.imageView()
        };
        MemorySegment pyramidView = !imgDenoisedSampledView.equals(MemorySegment.NULL) ? imgDenoisedSampledView : imgDenoised.imageView();
        for (int setIdx = 0; setIdx < 2; setIdx++) {
            for (int i = 0; i < 7; i++) {
                MemorySegment ii = VkDescriptorImageInfo.asSlice(imgInfos, iIdx++);
                VkDescriptorImageInfo.sampler(ii, MemorySegment.NULL);
                VkDescriptorImageInfo.imageView(ii, dViewsPingPong[setIdx][i]);
                VkDescriptorImageInfo.imageLayout(ii, 1 /* GENERAL */);
                writeImg(VkWriteDescriptorSet.asSlice(writes, wIdx++), denoiserDescriptorSets[setIdx], i, 3, ii);
            }
            MemorySegment iiPyr = VkDescriptorImageInfo.asSlice(imgInfos, iIdx++);
            VkDescriptorImageInfo.sampler(iiPyr, !moonSampler.equals(MemorySegment.NULL) ? moonSampler : skySampler);
            VkDescriptorImageInfo.imageView(iiPyr, pyramidView);
            // Must match VK_IMAGE_LAYOUT_GENERAL because A-Trous passes 0..4 hold imgDenoised mip 0 as a GENERAL storage image
            // (VUID-vkCmdDispatch-imageLayout-00344).
            VkDescriptorImageInfo.imageLayout(iiPyr, 1 /* GENERAL */);
            writeImg(VkWriteDescriptorSet.asSlice(writes, wIdx++), denoiserDescriptorSets[setIdx], 7, 1 /* COMBINED_IMAGE_SAMPLER */, iiPyr);

            for (int k = 0; k < 4; k++) {
                MemorySegment iiEx = VkDescriptorImageInfo.asSlice(imgInfos, iIdx++);
                VkDescriptorImageInfo.sampler(iiEx, MemorySegment.NULL);
                VkDescriptorImageInfo.imageView(iiEx, extraDenoiseViews[k]);
                VkDescriptorImageInfo.imageLayout(iiEx, 1 /* GENERAL */);
                writeImg(VkWriteDescriptorSet.asSlice(writes, wIdx++), denoiserDescriptorSets[setIdx], 8 + k, 3, iiEx);
            }
        }

        // Fluid Navier-Stokes Ping-Pong Sets [0] (A -> B) and [1] (B -> A)
        MemorySegment[][] fPairs = {{fViewA, fViewB}, {fViewB, fViewA}};
        for (int setIdx = 0; setIdx < 2; setIdx++) {
            for (int b = 0; b < 2; b++) {
                MemorySegment ii = VkDescriptorImageInfo.asSlice(imgInfos, iIdx++);
                VkDescriptorImageInfo.sampler(ii, MemorySegment.NULL);
                VkDescriptorImageInfo.imageView(ii, fPairs[setIdx][b]);
                VkDescriptorImageInfo.imageLayout(ii, 1 /* GENERAL */);
                writeImg(VkWriteDescriptorSet.asSlice(writes, wIdx++), fluidDescriptorSets[setIdx], b, 3, ii);
            }
        }

        VulkanFastCmd.updateDescriptorSets(device.address(), wIdx, writes.address(), 0, 0L);
    }

    private void dispatchFluidNavierStokes(MemorySegment cmd, Arena arena) {
        if (!cfgWaterRealistic || cfgLiquidWaveStrength <= 0.005f
                || fluidPipeline.equals(MemorySegment.NULL)
                || fluidPipelineLayout.equals(MemorySegment.NULL)
                || imgFluidSimA == null || imgFluidSimB == null) {
            return;
        }
        long cmdAddr = cmd.address();
        float timeSec = (float) ((System.nanoTime() & 0xFFFFFFFFFFL) * 1e-9);
        VulkanFastCmd.cmdBindPipeline(cmdAddr, 1 /* COMPUTE */, fluidPipeline.address());

        MemorySegment pSet = arena.allocate(ValueLayout.JAVA_LONG);
        MemorySegment fpc = arena.allocate(48);
        fpc.set(ValueLayout.JAVA_INT, 4, fluidShiftX);
        fpc.set(ValueLayout.JAVA_INT, 8, fluidShiftZ);
        fpc.set(ValueLayout.JAVA_FLOAT, 12, fluidDt);
        fpc.set(ValueLayout.JAVA_FLOAT, 16, fluidCamVx);
        fpc.set(ValueLayout.JAVA_FLOAT, 20, fluidCamVz);
        fpc.set(ValueLayout.JAVA_FLOAT, 24, timeSec);
        fpc.set(ValueLayout.JAVA_FLOAT, 28, cfgLiquidWaveStrength);
        fpc.set(ValueLayout.JAVA_FLOAT, 32, fluidRainStrength);
        fpc.set(ValueLayout.JAVA_FLOAT, 36, 0.28f); // Ambient wind X
        fpc.set(ValueLayout.JAVA_FLOAT, 40, -0.14f); // Ambient wind Z
        fpc.set(ValueLayout.JAVA_FLOAT, 44, 0.85f); // Foam decay/sec

        int groups = (FLUID_GRID_SIZE + 15) / 16;

        MemorySegment barrier = VkMemoryBarrier.allocate(arena);
        VkMemoryBarrier.sType(barrier, Vulkan.VK_STRUCTURE_TYPE_MEMORY_BARRIER());
        VkMemoryBarrier.pNext(barrier, MemorySegment.NULL);
        VkMemoryBarrier.srcAccessMask(barrier, Vulkan.VK_ACCESS_SHADER_WRITE_BIT());
        VkMemoryBarrier.dstAccessMask(barrier, Vulkan.VK_ACCESS_SHADER_READ_BIT());

        // Pass 0: imgFluidSimA -> imgFluidSimB (world-locked shift, advection, vorticity confinement, wake)
        pSet.set(ValueLayout.JAVA_LONG, 0, fluidDescriptorSets[0].address());
        VulkanFastCmd.cmdBindDescriptorSets(cmdAddr, 1, fluidPipelineLayout.address(), 0, 1, pSet.address(), 0, 0L);
        fpc.set(ValueLayout.JAVA_INT, 0, 0);
        VulkanFastCmd.cmdPushConstants(cmdAddr, fluidPipelineLayout.address(), 0x00000020, 0, 48, fpc.address());
        VulkanFastCmd.cmdDispatch(cmdAddr, groups, groups, 1);

        VulkanFastCmd.cmdPipelineBarrier(cmdAddr,
                Vulkan.VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT(),
                Vulkan.VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT(),
                0, 1, barrier.address(), 0, 0L, 0, 0L);

        // Pass 1: imgFluidSimB -> imgFluidSimA (divergence/wave projection + foam; lands in imgFluidSimA for RT read)
        pSet.set(ValueLayout.JAVA_LONG, 0, fluidDescriptorSets[1].address());
        VulkanFastCmd.cmdBindDescriptorSets(cmdAddr, 1, fluidPipelineLayout.address(), 0, 1, pSet.address(), 0, 0L);
        fpc.set(ValueLayout.JAVA_INT, 0, 1);
        VulkanFastCmd.cmdPushConstants(cmdAddr, fluidPipelineLayout.address(), 0x00000020, 0, 48, fpc.address());
        VulkanFastCmd.cmdDispatch(cmdAddr, groups, groups, 1);

        int fluidDstStage = (hwRtSupported ? Vulkan.VK_PIPELINE_STAGE_RAY_TRACING_SHADER_BIT_KHR() : 0)
                | Vulkan.VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT();
        VulkanFastCmd.cmdPipelineBarrier(cmdAddr,
                Vulkan.VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT(),
                fluidDstStage,
                0, 1, barrier.address(), 0, 0L, 0, 0L);
    }

    private void updateInstanceSsbo(int slot, List<VulkanTLAS.TlasInstanceEntry> instances, Arena arena) {
        int count = Math.min(instances.size(), MAX_SSBO_INSTANCES);
        if (count <= 0) {
            return;
        }
        MemorySegment dst = mappedInstanceSsbo[slot];
        if (dst == null || dst.equals(MemorySegment.NULL)) return;
        short one16 = Float.floatToFloat16(1.0f);
        for (int i = 0; i < count; i++) {
            VulkanTLAS.TlasInstanceEntry e = instances.get(i);
            long off = (long) i * 64L;
            if (e.entitySsboSlot() >= 0) {
                net.chiretallyn.jing_zero.entity.GpuEntityModelCompiler.getInstance()
                        .copyRecordToGpuSsbo(e.entitySsboSlot(), dst, off);
                continue;
            }
            dst.set(ValueLayout.JAVA_LONG, off, e.blas().getPackedVertexBufferAddress());
            dst.set(ValueLayout.JAVA_LONG, off + 8L, e.blas().getIndexBufferAddress());
            // Zero 24-byte FP16 bone rotation + pivot block first so stale entity off-diagonals never leak
            dst.set(ValueLayout.JAVA_LONG, off + 16L, 0L);
            dst.set(ValueLayout.JAVA_LONG, off + 24L, 0L);
            dst.set(ValueLayout.JAVA_LONG, off + 32L, 0L);
            // Identity 3x3 FP16 bone rotation rows
            dst.set(ValueLayout.JAVA_SHORT, off + 16L, one16);
            dst.set(ValueLayout.JAVA_SHORT, off + 26L, one16);
            dst.set(ValueLayout.JAVA_SHORT, off + 36L, one16);
            short tex16 = (short) (e.textureId() & 0xFFFF);
            dst.set(ValueLayout.JAVA_SHORT, off + 40L, tex16);
            dst.set(ValueLayout.JAVA_SHORT, off + 42L, tex16);
            dst.set(ValueLayout.JAVA_SHORT, off + 44L, tex16);
            dst.set(ValueLayout.JAVA_SHORT, off + 46L, tex16);
            dst.set(ValueLayout.JAVA_INT, off + 48L, (e.textureId() & 0xFFFF) | ((e.textureId() & 0xFFFF) << 16));
            int encodedLight = (e.entitySsboSlot() <= -2) ? (-(e.entitySsboSlot() + 2) & 0xFFFF) : 0;
            int packedFlags = (e.entitySsboSlot() <= -2) ? e.pbrFlags() : (e.pbrFlags() & 0x4000FFFF);
            dst.set(ValueLayout.JAVA_INT, off + 52L, packedFlags);
            dst.set(ValueLayout.JAVA_INT, off + 56L, encodedLight);
            dst.set(ValueLayout.JAVA_INT, off + 60L, 0xFFFFFFFF);
        }
    }

    private static void copyImage2D(long cmdAddr, long srcImageAddr, long dstImageAddr, int w, int h, Arena arena) {
        MemorySegment region = VkImageCopy.allocate(arena);
        MemorySegment srcSub = VkImageCopy.srcSubresource(region);
        VkImageSubresourceLayers.aspectMask(srcSub, 1);
        VkImageSubresourceLayers.mipLevel(srcSub, 0);
        VkImageSubresourceLayers.baseArrayLayer(srcSub, 0);
        VkImageSubresourceLayers.layerCount(srcSub, 1);

        MemorySegment srcOff = VkImageCopy.srcOffset(region);
        VkOffset3D.x(srcOff, 0);
        VkOffset3D.y(srcOff, 0);
        VkOffset3D.z(srcOff, 0);

        MemorySegment dstSub = VkImageCopy.dstSubresource(region);
        VkImageSubresourceLayers.aspectMask(dstSub, 1);
        VkImageSubresourceLayers.mipLevel(dstSub, 0);
        VkImageSubresourceLayers.baseArrayLayer(dstSub, 0);
        VkImageSubresourceLayers.layerCount(dstSub, 1);

        MemorySegment dstOff = VkImageCopy.dstOffset(region);
        VkOffset3D.x(dstOff, 0);
        VkOffset3D.y(dstOff, 0);
        VkOffset3D.z(dstOff, 0);

        MemorySegment ext = VkImageCopy.extent(region);
        VkExtent3D.width(ext, Math.max(1, w));
        VkExtent3D.height(ext, Math.max(1, h));
        VkExtent3D.depth(ext, 1);

        VulkanFastCmd.cmdCopyImage(cmdAddr, srcImageAddr, 6 /* TRANSFER_SRC_OPTIMAL */,
                dstImageAddr, 7 /* TRANSFER_DST_OPTIMAL */, 1, region.address());
    }

    /**
     * Scans loaded chunks within +/-5 chunks (~80m-96m) for active {@code BeaconBlockEntity} beams
     * (throttled ~5x/sec, zero stutter) and fills up to 8 closest skyward volumetric laser-wave beam slots.
     * Uncolored beacons radiate in iconic {@code #96dbff} (linear {@code 0.3050, 0.7084, 1.0000}); stained-glass
     * topped beacons honor the player's top beam section color!
     */
    private void refreshNearbyBeaconBeams(net.minecraft.client.Minecraft mc, float camX, float camY, float camZ) {
        long nowNs = System.nanoTime();
        if (nowNs - lastBeaconScanNanos < 200_000_000L) {
            return;
        }
        lastBeaconScanNanos = nowNs;
        java.util.Arrays.fill(cachedBeaconBeamsPosH32, 0.0f);
        java.util.Arrays.fill(cachedBeaconBeamsColPow32, 0.0f);
        if (mc == null || mc.level == null) {
            return;
        }
        final int maxBeams = 8;
        float[] bestDistSq = new float[maxBeams];
        java.util.Arrays.fill(bestDistSq, Float.MAX_VALUE);

        int camChunkX = ((int) Math.floor(camX)) >> 4;
        int camChunkZ = ((int) Math.floor(camZ)) >> 4;
        var chunkSrc = mc.level.getChunkSource();
        for (int dcz = -5; dcz <= 5; dcz++) {
            for (int dcx = -5; dcx <= 5; dcx++) {
                var chunk = chunkSrc.getChunkNow(camChunkX + dcx, camChunkZ + dcz);
                if (chunk == null) continue;
                for (var be : chunk.getBlockEntities().values()) {
                    if (!(be instanceof net.minecraft.world.level.block.entity.BeaconBlockEntity beacon)) continue;
                    var sections = beacon.getBeamSections();
                    if (sections == null || sections.isEmpty()) continue;

                    net.minecraft.core.BlockPos bpos = beacon.getBlockPos();
                    float bx = bpos.getX() + 0.5f;
                    float by = bpos.getY() + 0.85f;
                    float bz = bpos.getZ() + 0.5f;
                    float d2 = (bx - camX) * (bx - camX) + (by - camY) * (by - camY) + (bz - camZ) * (bz - camZ);

                    int worst = 0;
                    for (int k = 1; k < maxBeams; k++) {
                        if (bestDistSq[k] > bestDistSq[worst]) worst = k;
                    }
                    if (d2 >= bestDistSq[worst]) continue;

                    float totalH = 0.0f;
                    for (var sec : sections) {
                        totalH += Math.max(1, sec.getHeight());
                    }
                    float beamH = Math.max(320.0f, totalH);
                    var topSec = sections.get(sections.size() - 1);
                    float[] rgb = topSec.getColor();
                    // Iconic #96dbff (sRGB 150,219,255 -> linear 0.3050, 0.7084, 1.0000) when uncolored
                    float lr = 0.3050f, lg = 0.7084f, lb = 1.0000f;
                    if (rgb != null && rgb.length >= 3) {
                        boolean isVanillaWhite = (rgb[0] > 0.96f && rgb[1] > 0.96f && rgb[2] > 0.96f);
                        if (!isVanillaWhite) {
                            lr = Math.max(0.04f, srgbChanToLinear(rgb[0]));
                            lg = Math.max(0.04f, srgbChanToLinear(rgb[1]));
                            lb = Math.max(0.04f, srgbChanToLinear(rgb[2]));
                        }
                    }
                    float power = 1.65f + 0.15f * Math.min(4, sections.size());

                    bestDistSq[worst] = d2;
                    cachedBeaconBeamsPosH32[worst * 4] = bx;
                    cachedBeaconBeamsPosH32[worst * 4 + 1] = by;
                    cachedBeaconBeamsPosH32[worst * 4 + 2] = bz;
                    cachedBeaconBeamsPosH32[worst * 4 + 3] = beamH;
                    cachedBeaconBeamsColPow32[worst * 4] = lr;
                    cachedBeaconBeamsColPow32[worst * 4 + 1] = lg;
                    cachedBeaconBeamsColPow32[worst * 4 + 2] = lb;
                    cachedBeaconBeamsColPow32[worst * 4 + 3] = power;
                }
            }
        }
        // Sort ascending by distance so closest beacons have highest priority
        for (int i = 0; i < maxBeams - 1; i++) {
            int minIdx = i;
            for (int j = i + 1; j < maxBeams; j++) {
                if (bestDistSq[j] < bestDistSq[minIdx]) minIdx = j;
            }
            if (minIdx != i) {
                float tmpD = bestDistSq[i];
                bestDistSq[i] = bestDistSq[minIdx];
                bestDistSq[minIdx] = tmpD;
                for (int c = 0; c < 4; c++) {
                    float tp = cachedBeaconBeamsPosH32[i * 4 + c];
                    cachedBeaconBeamsPosH32[i * 4 + c] = cachedBeaconBeamsPosH32[minIdx * 4 + c];
                    cachedBeaconBeamsPosH32[minIdx * 4 + c] = tp;
                    float tc = cachedBeaconBeamsColPow32[i * 4 + c];
                    cachedBeaconBeamsColPow32[i * 4 + c] = cachedBeaconBeamsColPow32[minIdx * 4 + c];
                    cachedBeaconBeamsColPow32[minIdx * 4 + c] = tc;
                }
            }
        }
    }

    private void updateCameraUbo(int slot, Arena arena) {
        net.minecraft.client.Minecraft mc = null;
        try {
            mc = net.minecraft.client.Minecraft.getInstance();
        } catch (Throwable ignored) {
        }
        boolean hasLevel = (mc != null && mc.level != null);
        boolean hasMainCam = (mc != null && mc.gameRenderer != null && mc.gameRenderer.getMainCamera() != null);
        float[] viewInv = scratchViewInv;
        float[] projInv = scratchProjInv;
        setIdentityMat4(viewInv);
        setIdentityMat4(projInv);
        float camX = 0f, camY = 64f, camZ = 0f;
        float sunX = 0.35f, sunY = 0.85f, sunZ = 0.25f, sunInt = 1.0f;
        float zenR = 0.35f, zenG = 0.58f, zenB = 0.95f;
        float horR = 0.72f, horG = 0.84f, horB = 0.98f;
        float framePartialTick = hasLevel ? Math.max(0.0f, Math.min(1.0f, mc.getFrameTime())) : 0.0f;
        float time = hasLevel ? ((mc.level.getGameTime() % 24000L) + framePartialTick) / 20.0f : 0f;
        double worldSec = hasLevel ? (mc.level.getGameTime() + (double) framePartialTick) / 20.0 : 0.0;
        if (Double.isNaN(blackHoleOrbitPhaseRad) || Double.isNaN(lastBlackHoleWorldSec)) {
            blackHoleOrbitPhaseRad = ((worldSec / 1200.0) * (2.0 * Math.PI) * cfgEndBlackHoleCycleSpeed + 0.56) % (2.0 * Math.PI);
        } else {
            double dtSec = worldSec - lastBlackHoleWorldSec;
            if (dtSec < -2.0 || dtSec > 10.0) {
                blackHoleOrbitPhaseRad = ((worldSec / 1200.0) * (2.0 * Math.PI) * cfgEndBlackHoleCycleSpeed + 0.56) % (2.0 * Math.PI);
            } else {
                blackHoleOrbitPhaseRad = (blackHoleOrbitPhaseRad + dtSec * (2.0 * Math.PI / 1200.0) * cfgEndBlackHoleCycleSpeed) % (2.0 * Math.PI);
            }
        }
        if (blackHoleOrbitPhaseRad < 0.0) {
            blackHoleOrbitPhaseRad += 2.0 * Math.PI;
        }
        lastBlackHoleWorldSec = worldSec;

        if (Double.isNaN(pulsarSpinPhaseRad) || Double.isNaN(lastPulsarWorldSec)) {
            pulsarOrbitPhaseRad = 0.0;
            pulsarSpinPhaseRad = (worldSec * 1.65 * cfgEndPulsarCycleSpeed) % (2.0 * Math.PI);
        } else {
            double dtSec = worldSec - lastPulsarWorldSec;
            if (dtSec < -2.0 || dtSec > 10.0) {
                pulsarSpinPhaseRad = (worldSec * 1.65 * cfgEndPulsarCycleSpeed) % (2.0 * Math.PI);
            } else {
                pulsarSpinPhaseRad = (pulsarSpinPhaseRad + dtSec * 1.65 * cfgEndPulsarCycleSpeed) % (2.0 * Math.PI);
            }
        }
        pulsarOrbitPhaseRad = 0.0;
        if (pulsarSpinPhaseRad < 0.0) pulsarSpinPhaseRad += 2.0 * Math.PI;
        lastPulsarWorldSec = worldSec;
        int moonPhase = hasLevel ? (mc.level.getMoonPhase() & 7) : 0;

        if (hasCapturedWorldCamera) {
            if (hasMainCam) {
                var pos = mc.gameRenderer.getMainCamera().getPosition();
                camX = (float) pos.x; camY = (float) pos.y; camZ = (float) pos.z;
            }
            if (hasCapturedFullViewMat) {
                // Full 4x4 inverse of poseStack.last().pose() INCLUDES GameRenderer.bobView translation + roll,
                // locking HWRT rays, Meshlet G-Buffer, Entities, and Distant Horizons in 100% rigid sync!
                System.arraycopy(worldInvViewMat4, 0, viewInv, 0, 16);
                viewInv[12] += camX;
                viewInv[13] += camY;
                viewInv[14] += camZ;
                camX = viewInv[12];
                camY = viewInv[13];
                camZ = viewInv[14];
            } else {
                setMat4FromMat3AndPos(worldInvViewRot, camX, camY, camZ, viewInv);
            }

            System.arraycopy(worldProjectionMatrix, 0, scratchProj, 0, 16);
            // Column-major post-scale(1, -1, 1) negates column 1 (indices 4..7)
            scratchProj[4] = -scratchProj[4];
            scratchProj[5] = -scratchProj[5];
            scratchProj[6] = -scratchProj[6];
            scratchProj[7] = -scratchProj[7];
            if (!MklMath.invert4x4(scratchProj, projInv)) {
                setIdentityMat4(projInv);
            }
        } else if (hasMainCam) {
            var cam = mc.gameRenderer.getMainCamera();
            var pos = cam.getPosition();
            camX = (float) pos.x; camY = (float) pos.y; camZ = (float) pos.z;

            float[] invRot = MklMath.extractMatrix3x3ColMajor(com.mojang.blaze3d.systems.RenderSystem.getInverseViewRotationMatrix());
            setMat4FromMat3AndPos(invRot, camX, camY, camZ, viewInv);

            MklMath.extractMatrix4x4ColMajorInto(com.mojang.blaze3d.systems.RenderSystem.getProjectionMatrix(), scratchProj);
            scratchProj[4] = -scratchProj[4];
            scratchProj[5] = -scratchProj[5];
            scratchProj[6] = -scratchProj[6];
            scratchProj[7] = -scratchProj[7];
            if (!MklMath.invert4x4(scratchProj, projInv)) {
                setIdentityMat4(projInv);
            }
        }
        if (hasLevel && hasMainCam) {
            var pos = mc.gameRenderer.getMainCamera().getPosition();
            float partialTick = mc.getFrameTime();
            float sunAngle = mc.level.getSunAngle(partialTick);
            sunX = (float) -Math.sin(sunAngle);
            sunY = (float) Math.cos(sunAngle);
            sunZ = 0.25f;
            float sInvLen = 1.0f / (float) Math.sqrt(sunX * sunX + sunY * sunY + sunZ * sunZ);
            sunX *= sInvLen;
            sunY *= sInvLen;
            sunZ *= sInvLen;
            // Smooth horizon ramp: 0 at deep night, golden glow at sunrise/sunset, crisp noon peak
            sunInt = Math.max(0.0f, Math.min(1.20f, (sunY + 0.14f) * 2.15f));

            var skyCol = mc.level.getSkyColor(pos, partialTick);
            zenR = (float) skyCol.x; zenG = (float) skyCol.y; zenB = (float) skyCol.z;
            horR = Math.min(1.0f, zenR * 1.25f + 0.15f);
            horG = Math.min(1.0f, zenG * 1.25f + 0.15f);
            horB = Math.min(1.0f, zenB * 1.15f + 0.2f);
            // Localized Climate Storm Overcast Dimming: overcast/storm regions realistically darken sunlight & sky!
            float stormDim = net.chiretallyn.jing_zero.physics.WeatherSystem.getInstance().getAmbientDimFactor();
            if (stormDim < 0.99f) {
                sunInt *= (0.28f + 0.72f * stormDim);
                float skyDim = 0.45f + 0.55f * stormDim;
                zenR *= skyDim;
                zenG *= skyDim;
                zenB *= (skyDim * 1.06f);
                horR *= skyDim;
                horG *= skyDim;
                horB *= (skyDim * 1.04f);
            }
        }

        this.lastActiveCamX = camX;
        this.lastActiveCamY = camY;
        this.lastActiveCamZ = camZ;
        this.hasActiveWorldCam = hasCapturedWorldCamera;

        sanitizeMat4OrIdentity(viewInv, "viewInv");
        sanitizeMat4OrIdentity(projInv, "projInv");
        if (!MklMath.invert4x4(viewInv, scratchCurView)) setIdentityMat4(scratchCurView);
        if (!MklMath.invert4x4(projInv, scratchCurProj)) setIdentityMat4(scratchCurProj);
        GpuDataVectorAccelerator.multiplyMat4ColumnMajor(scratchCurProj, 0, scratchCurView, 0, scratchCurViewProj, 0);
        sanitizeMat4OrIdentity(scratchCurViewProj, "curViewProj");
        sanitizeMat4OrIdentity(prevViewProj, "prevViewProj");

        MemorySegment dst = mappedCameraUbo[slot];
        if (dst == null || dst.equals(MemorySegment.NULL)) return;

        ByteBuffer bb = dst.asByteBuffer().order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < 16; i++) bb.putFloat(viewInv[i]);
        for (int i = 0; i < 16; i++) bb.putFloat(projInv[i]);
        for (int i = 0; i < 16; i++) bb.putFloat(prevViewProj[i]);
        for (int i = 0; i < 16; i++) bb.putFloat(scratchCurViewProj[i]);
        bb.putFloat(camX).putFloat(camY).putFloat(camZ).putFloat(time);
        bb.putFloat(sunX).putFloat(sunY).putFloat(sunZ).putFloat(sunInt);
        bb.putFloat(zenR).putFloat(zenG).putFloat(zenB).putFloat(cfgFogDensity);
        float effAmbientLevel = cfgAmbientLevel * (0.45f + 0.55f * net.chiretallyn.jing_zero.physics.WeatherSystem.getInstance().getAmbientDimFactor());
        bb.putFloat(horR).putFloat(horG).putFloat(horB).putFloat(effAmbientLevel);
        int flags = (moonPhase << 1) | 1;
        boolean hybridGbufActive = net.chiretallyn.jing_zero.vulkan.VulkanGraphicsPipeline.getInstance().isHybridGbufferPopulatedThisFrame();
        if (hybridGbufActive) {
            // Hybrid Meshlet G-Buffer renders opaque terrain/DH unjittered; keep DLSS/XeSS jitterOffset
            // strictly (0,0) so DLSS never violently un-jitters locked terrain edges or smears entities!
            this.lastJitterX = 0.0f;
            this.lastJitterY = 0.0f;
        } else if (cfgTaaEnabled || cfgDlssEnabled || cfgXessEnabled) {
            flags |= (1 << 4);
            int jitterIdx = (frameCounter & 15) + 1;
            this.lastJitterX = haltonSequence(jitterIdx, 2) - 0.5f;
            this.lastJitterY = haltonSequence(jitterIdx, 3) - 0.5f;
        } else {
            this.lastJitterX = 0.0f;
            this.lastJitterY = 0.0f;
        }
        flags |= ((cfgRgssMode & 3) << 5);
        if (cfgPomEnabled) flags |= (1 << 7);
        if (cfgWaterRealistic) flags |= (1 << 8);
        flags |= ((cfgShadowSoftness & 3) << 9);
        flags |= ((cfgTexFilterMode & 3) << 11);
        float autoUpscaleMipBias = (displayWidth > 0 && width > 0 && width < displayWidth)
                ? (float) (Math.log((double) width / (double) displayWidth) / Math.log(2.0))
                : 0.0f;
        float effectiveMipBias = Math.max(-1.0f, Math.min(1.0f, cfgMipLodBias + autoUpscaleMipBias));
        int mipIdx = Math.max(0, Math.min(8, Math.round((effectiveMipBias + 1.0f) * 4.0f)));
        flags |= (mipIdx << 14);
        int aoIdx = Math.max(0, Math.min(15, Math.round(cfgAoStrength * 10.0f)));
        flags |= (aoIdx << 18);
        if (cfgFmcaaEnabled) flags |= (1 << 22);
        var vCfgGlint = net.chiretallyn.jing_zero.ui.video.JZVideoConfig.getInstance();
        int glintRgb = vCfgGlint.resolveEnchantGlintRgb();
        int glintResTier = Math.max(0, Math.min(3, (vCfgGlint.resolveEnchantGlintResolution() - 512) / 512));
        flags |= (glintResTier << 23);
        bb.putInt(width).putInt(height).putInt(frameCounter++).putInt(flags);

        // Live Dynamic Shader Performance, Materialize PBR & Camera Auto-Exposure UBO tail (bytes 272..319)
        bb.putFloat(cfgAutoExposureKey)
          .putFloat(cfgMaterializeEdgePower)
          .putFloat(cfgPomHeightDepth)
          .putFloat((float) cfgBaseTextureMip);
        bb.putFloat(cfgEndBlackHoleSize)
                .putFloat((float) blackHoleOrbitPhaseRad)
          .putFloat(cfgNormalStrength)
          .putFloat(cfgGlassIor);
        int perfFlags = 0;
        if (cfgAutoExposureEnabled) perfFlags |= 1;
        if (cfgRtSpecReflections)   perfFlags |= (1 << 1);
        if (cfgRtSkyIbl)            perfFlags |= (1 << 2);
        perfFlags |= ((cfgAnisoGlareMode & 3) << 3);
        perfFlags |= ((cfgMaxTransBounces & 7) << 5);
        if (cfgAntitheticGi)        perfFlags |= (1 << 8);
        if (cfgMaterializeEdgePower > 0.001f) perfFlags |= (1 << 9);
        try {
            net.minecraft.client.Minecraft mcDim = net.minecraft.client.Minecraft.getInstance();
            if (mcDim.level != null) {
                if (mcDim.level.dimension() == net.minecraft.world.level.Level.END) {
                    perfFlags |= (1 << 10);
                } else if (mcDim.level.dimension() == net.minecraft.world.level.Level.NETHER) {
                    perfFlags |= (1 << 11);
                }
            }
        } catch (Throwable ignored) {
        }
        if (cfgEndBlackHoleEnabled) perfFlags |= (1 << 12);
        perfFlags |= (1 << 13); // Explicit blackHoleOrbitPhaseRad stored in shaderParams1.y
        if (cfgEndPulsarEnabled) perfFlags |= (1 << 14);
        if (net.chiretallyn.jing_zero.vulkan.VulkanGraphicsPipeline.getInstance().isHybridGbufferPopulatedThisFrame()) {
            perfFlags |= (1 << 15);
        }
        if (net.chiretallyn.jing_zero.terrain.OpenVklAtmosphereEngine.getInstance().isActive()) {
            perfFlags |= (1 << 16);
        }
        if (cfgSoftwareComputePtMode) {
            perfFlags |= (1 << 17);
        }
        if (cfgDhVolumetricFlowMode == 1) {
            perfFlags |= (1 << 18);
        }
        if (cfgDhRasterShadingOnly) {
            perfFlags |= (1 << 19);
        }
        if (cfgAdaptiveDistanceRasterShading) {
            perfFlags |= (1 << 20);
        }
        var embreePre = net.chiretallyn.jing_zero.world.spatial.EmbreePrepassCoordinator.getInstance();
        if (embreePre.isPrescanEnabled()) {
            perfFlags |= (1 << 21);
        }
        if (embreePre.isInteriorSunShadowHint()) {
            perfFlags |= (1 << 22);
        }
        if (!hwRtSupported || isComputePtActiveMode()) {
            // Bit 23: HRR (Half-Resolution Checkerboard) optimization for Non-RT GPUs in Compute Path Tracing
            perfFlags |= (1 << 23);
        }
        float nightVisionStrength = 0.0f;
        try {
            net.minecraft.client.Minecraft mcNv = net.minecraft.client.Minecraft.getInstance();
            if (mcNv.player != null) {
                net.minecraft.world.effect.MobEffectInstance nv = mcNv.player.getEffect(net.minecraft.world.effect.MobEffects.NIGHT_VISION);
                if (nv != null) {
                    int dur = nv.getDuration();
                    nightVisionStrength = (dur > 200 || nv.isInfiniteDuration())
                            ? 1.0f
                            : Math.max(0.0f, 0.7f + 0.3f * (float) Math.sin(dur * Math.PI * 0.2));
                }
            }
        } catch (Throwable ignored) {}
        bb.putInt(cfgVolumetricSteps)
          .putInt(cfgPomEnabled ? cfgPomQuality : 0)
          .putInt(perfFlags)
          .putInt(Float.floatToRawIntBits(nightVisionStrength));
        bb.putFloat(cfgEndPulsarSize)
                .putFloat((float) pulsarOrbitPhaseRad)
                .putFloat((float) pulsarSpinPhaseRad)
                .putFloat(cfgEndPulsarCycleSpeed);

        long nowNs = System.nanoTime();
        if (lastFluidNs == 0L) {
            fluidDt = 0.016f;
        } else {
            fluidDt = (float) Math.max(0.002, Math.min(0.033, (nowNs - lastFluidNs) * 1e-9));
        }
        lastFluidNs = nowNs;

        int curTexX = (int) Math.floor(camX / FLUID_TEXEL_METERS);
        int curTexZ = (int) Math.floor(camZ / FLUID_TEXEL_METERS);
        if (!fluidOriginInitialized) {
            fluidOriginInitialized = true;
            fluidShiftX = 0;
            fluidShiftZ = 0;
            fluidCamVx = 0.0f;
            fluidCamVz = 0.0f;
        } else {
            fluidShiftX = curTexX - fluidOriginTexelX;
            fluidShiftZ = curTexZ - fluidOriginTexelZ;
            fluidCamVx = (camX - lastFluidCamX) / Math.max(0.004f, fluidDt);
            fluidCamVz = (camZ - lastFluidCamZ) / Math.max(0.004f, fluidDt);
        }
        fluidOriginTexelX = curTexX;
        fluidOriginTexelZ = curTexZ;
        fluidOriginWorldX = curTexX * FLUID_TEXEL_METERS;
        fluidOriginWorldZ = curTexZ * FLUID_TEXEL_METERS;
        lastFluidCamX = camX;
        lastFluidCamY = hasMainCam ? (float) mc.gameRenderer.getMainCamera().getPosition().y : camY;
        lastFluidCamZ = camZ;
        if (hasLevel && hasMainCam) {
            net.chiretallyn.jing_zero.physics.WeatherSystem.getInstance().updateClient(
                    mc.level, lastFluidCamX, lastFluidCamY, lastFluidCamZ,
                    mc.gameRenderer.getMainCamera().getYRot(), framePartialTick);
        }
        fluidRainStrength = hasLevel ? Math.max(0.0f, Math.min(1.0f, mc.level.getRainLevel(framePartialTick))) : 0.0f;
        var ws = net.chiretallyn.jing_zero.physics.WeatherSystem.getInstance();
        // Blend continuous Temperature+Humidity localized regional weather into clouds, storms & ground ambient!
        fluidRainStrength = Math.max(fluidRainStrength, ws.getRegionalStormStrength() * 0.65f);
        float thunderStrength = hasLevel ? Math.max(0.0f, Math.min(1.0f, mc.level.getThunderLevel(framePartialTick))) : 0.0f;
        thunderStrength = Math.max(thunderStrength, ws.getThunderStrength());
        float weatherPacked = ws.packWeatherUboFloat();
        float regCloudMod = ws.getRegionalOvercast();
        float effCloudCoverage = (regCloudMod <= 0.08f)
                ? (cfgCloudCoverage * 0.35f) // Clear / cloudless arid climate regions!
                : Math.min(1.0f, cfgCloudCoverage * (0.65f + regCloudMod * 0.75f));
        long rawDayTime = hasLevel ? mc.level.getDayTime() : 0L;
        long wrappedDayTicks = Math.floorMod(rawDayTime, 192000L); // 8 full MC days monotonic span
        float cloudDayTimeSec = (float) ((wrappedDayTicks + (double) framePartialTick) / 20.0);
        long cycleTicks = Math.floorMod(rawDayTime, 24000L);
        float dayPhaseRad = (float) (((cycleTicks + (double) framePartialTick) / 24000.0) * (2.0 * Math.PI));

        // Live Multi-Genus WMO Cloud + Visual Navier-Stokes Liquid UBO Tail (bytes 400..479)
        bb.putFloat(cfgCloudAltitude)
                .putFloat(cfgCloudThickness)
                .putFloat(effCloudCoverage)
                .putFloat(cfgCloudDensity);
        bb.putFloat(cfgCloudClustering)
                .putFloat(cfgCloudScale)
                .putFloat((float) cfgCloudType)
                .putFloat((float) cfgCloudGenus);
        bb.putFloat(cfgLiquidWaveStrength)
                .putFloat(cfgLiquidCausticsStrength)
                .putFloat(cfgLiquidFoamStrength)
                .putFloat(cfgLiquidWaterClarity);
        bb.putFloat(fluidOriginWorldX)
                .putFloat(fluidOriginWorldZ)
                .putFloat(FLUID_DOMAIN_METERS)
                .putFloat(fluidRainStrength);
        bb.putFloat(cloudDayTimeSec)
                .putFloat(dayPhaseRad)
                .putFloat(thunderStrength)
                .putFloat(weatherPacked);

        // GPU Crosshair Targeted Block Isolation (ivec4 targetedBlockPos: bytes 480..495)
        int targetBx = 0, targetBy = 0, targetBz = 0, targetMode = 0;
        if (mc != null && mc.hitResult instanceof net.minecraft.world.phys.BlockHitResult bhr
                && bhr.getType() == net.minecraft.world.phys.HitResult.Type.BLOCK) {
            net.minecraft.core.BlockPos bp = bhr.getBlockPos();
            targetBx = bp.getX();
            targetBy = bp.getY();
            targetBz = bp.getZ();
            targetMode = 1;
        }
        bb.putInt(targetBx).putInt(targetBy).putInt(targetBz).putInt(targetMode);

        // Screen-Space Resolution-Adaptive Mipmapping Parameters (vec4 mipAdaptiveParams: bytes 496..511)
        float renderDistBlocks = (mc != null && mc.options != null)
                ? (mc.options.renderDistance().get() * 16.0f)
                : 192.0f;
        float tanHalfFovY = Math.max(0.25f, Math.min(2.5f, Math.abs(projInv[5])));
        bb.putFloat((float) Math.max(1, width))
                .putFloat((float) Math.max(1, height))
                .putFloat(renderDistBlocks)
                .putFloat(tanHalfFovY);

        // Enchantment Glint linear RGB + HDR intensity (vec4 enchantGlintConfig: bytes 512..527)
        float gR = (float) Math.pow(((glintRgb >> 16) & 0xFF) / 255.0, 2.2);
        float gG = (float) Math.pow(((glintRgb >> 8) & 0xFF) / 255.0, 2.2);
        float gB = (float) Math.pow((glintRgb & 0xFF) / 255.0, 2.2);
        float gInt = Math.max(0.0f, Math.min(2.5f, vCfgGlint.enchantGlintIntensity));
        bb.putFloat(gR).putFloat(gG).putFloat(gB).putFloat(gInt);

        // 3D Spherical Explosion Shockwave & High-Lumen HDR Flash + Custom Implosion/Color (bytes 528..575)
        float[] shockUbo = new float[12];
        net.chiretallyn.jing_zero.terrain.OpenVklAtmosphereEngine.getInstance().fillPrimaryShockwaveUniforms(shockUbo);
        for (int i = 0; i < 12; i++) {
            bb.putFloat(shockUbo[i]);
        }

        // Hybrid RT-to-Rasterization Cutoff & DH Raster Shading Parameters (vec4 hybridRasterParams: bytes 576..591)
        int effScreenH = Math.max(displayHeight, height);
        float adaptiveCutoff = cfgAdaptiveDistanceRasterShading
                ? computeAdaptiveRtCutoffBlocks(effScreenH, tanHalfFovY, renderDistBlocks)
                : 1_000_000.0f;
        bb.putFloat(adaptiveCutoff)
                .putFloat(12.0f)
                .putFloat(cfgDhRasterShadingOnly ? 1.0f : 0.0f)
                .putFloat((float) effScreenH);

        // Dual-eye 3-head Wither lighthouse spotlights (6 eyes/Wither, up to 12 slots / 2 Withers: bytes 592..975)
        int spotCount = 0;
        net.chiretallyn.jing_zero.lighting.WitherSpotlightEmitter emitter = this.witherSpotlightEmitter;
        try {
            net.minecraft.client.Minecraft mcSpot = net.minecraft.client.Minecraft.getInstance();
            if (mcSpot != null && mcSpot.level != null) {
                float pTick = mcSpot.getFrameTime();
                spotCount = emitter.collectFromEntities(
                        mcSpot.level.entitiesForRendering(),
                        camX, camY, camZ,
                        96.0 * 96.0, pTick);
            } else {
                emitter.reset();
            }
        } catch (Throwable ignored) {
            emitter.reset();
        }
        int uploadSpots = Math.min(12, Math.min(spotCount, emitter.posX.length));
        for (int i = 0; i < 12; i++) {
            if (i < uploadSpots) {
                bb.putFloat(emitter.posX[i]).putFloat(emitter.posY[i]).putFloat(emitter.posZ[i]).putFloat(emitter.range[i]);
            } else {
                bb.putFloat(0.0f).putFloat(0.0f).putFloat(0.0f).putFloat(0.0f);
            }
        }
        for (int i = 0; i < 12; i++) {
            if (i < uploadSpots) {
                bb.putFloat(emitter.dirX[i]).putFloat(emitter.dirY[i]).putFloat(emitter.dirZ[i]).putFloat(emitter.cosInner[i]);
            } else {
                bb.putFloat(0.0f).putFloat(-1.0f).putFloat(0.0f).putFloat(1.0f);
            }
        }

        // Hardware Meshlet 1K..8K Celestial (Sun + Moon) Shadow Map matrix & parameters (bytes 976..1071)
        var gPipeSh = net.chiretallyn.jing_zero.vulkan.VulkanGraphicsPipeline.getInstance();
        int casterMode = cfgEnableShadows ? gPipeSh.getSunShadowCasterMode() : 0;
        float[] shMat = gPipeSh.getSunShadowViewProj16();
        float[] shOrig = gPipeSh.getSunShadowOrigin3();
        for (int i = 0; i < 16; i++) {
            bb.putFloat(shMat[i]);
        }
        bb.putFloat(shOrig[0]).putFloat(shOrig[1]).putFloat(shOrig[2])
                .putFloat(net.chiretallyn.jing_zero.vulkan.VulkanGraphicsPipeline.SUN_SHADOW_RADIUS);
        bb.putFloat((float) casterMode)
                .putFloat(1.0f / (float) Math.max(1024, gPipeSh.getActiveSunShadowSize()))
                .putFloat((float) cfgShadowSoftness)
                .putFloat(net.chiretallyn.jing_zero.vulkan.VulkanGraphicsPipeline.SUN_SHADOW_HALF_DEPTH);

        // Dynamic Held-Item Light (Main-Hand & Off-Hand: Torch, Soul Torch, Lantern, Glowstone, Lava Bucket, etc.: bytes 1072..1103)
        float[] heldL = resolvePlayerHeldItemLight(mc, viewInv, camX, camY, camZ);
        System.arraycopy(heldL, 0, cachedHeldLight8, 0, 8);
        bb.putFloat(heldL[0]).putFloat(heldL[1]).putFloat(heldL[2]).putFloat(heldL[3]);
        bb.putFloat(heldL[4]).putFloat(heldL[5]).putFloat(heldL[6]).putFloat(heldL[7]);

        // OpenVKL exact snapshot world origin + tight active plume bounds + dynamic explosion fireball light (bytes 1104..1183)
        var vklAtmo = net.chiretallyn.jing_zero.terrain.OpenVklAtmosphereEngine.getInstance();
        float[] vklMeta12 = new float[12];
        vklAtmo.fillVolumeAnchorUniforms(vklMeta12);
        for (int i = 0; i < 12; i++) {
            bb.putFloat(vklMeta12[i]);
        }
        float[] vklFire8 = new float[8];
        vklAtmo.fillActiveFireLightUniforms(vklFire8);
        for (int i = 0; i < 8; i++) {
            bb.putFloat(vklFire8[i]);
        }

        // Dynamic RGB Colored Block Lights (16 nearest emissive blocks: bytes 1184..1695)
        refreshNearbyColoredBlockLights(mc, camX, camY, camZ);
        for (int i = 0; i < 64; i++) {
            bb.putFloat(cachedDynLightsPosRad64[i]);
        }
        for (int i = 0; i < 64; i++) {
            bb.putFloat(cachedDynLightsColPow64[i]);
        }

        // Active Beacon Volumetric #96dbff Laser-Wave Beams (8 nearest active beacons: bytes 1696..1951)
        refreshNearbyBeaconBeams(mc, camX, camY, camZ);
        for (int i = 0; i < 32; i++) {
            bb.putFloat(cachedBeaconBeamsPosH32[i]);
        }
        for (int i = 0; i < 32; i++) {
            bb.putFloat(cachedBeaconBeamsColPow32[i]);
        }

        System.arraycopy(scratchCurViewProj, 0, prevViewProj, 0, 16);
    }

    private int findMemoryType(int typeFilter, int properties) {
        try (Arena arena = TbbArena.ofConfined()) {
            MemorySegment memProps = VkPhysicalDeviceMemoryProperties.allocate(arena);
            Vulkan.vkGetPhysicalDeviceMemoryProperties(VulkanContext.getInstance().getPhysicalDeviceInfo().device(), memProps);
            int typeCount = VkPhysicalDeviceMemoryProperties.memoryTypeCount(memProps);
            MemorySegment memTypes = VkPhysicalDeviceMemoryProperties.memoryTypes(memProps);
            for (int i = 0; i < typeCount; i++) {
                if ((typeFilter & (1 << i)) != 0) {
                    int flags = VkMemoryType.propertyFlags(VkMemoryType.asSlice(memTypes, i));
                    if ((flags & properties) == properties) return i;
                }
            }
        }
        return -1;
    }

    /**
     * Live-reloads HWRT & denoiser compute pipelines when {@code shaderCompileType}
     * toggles between precompiled {@code .spv} and {@link ShadercCompiler} runtime JIT.
     */
    public synchronized void reloadShaders(int compileMode) {
        String currentMacroSig = JingZeroShaderSources.getActiveMacroSignature();
        boolean macroChangedInJit = (compileMode == 1) && !currentMacroSig.equals(activeMacroSignature);
        if (!initialized || device.equals(MemorySegment.NULL) || !rtReady
                || (compileMode == activeCompileMode && !macroChangedInJit)) {
            return;
        }
        try (Arena arena = TbbArena.ofConfined()) {
            Vulkan.vkDeviceWaitIdle(device);
            MemorySegment vkAlloc = TbbVulkanCallbacks.callbacksSegment();

            if (activeSBT != null) { activeSBT.destroy(); activeSBT = null; }
            if (sbtBufferCarrier != null) { sbtBufferCarrier.close(); sbtBufferCarrier = null; }
            if (!rtPipeline.equals(MemorySegment.NULL)) { Vulkan.vkDestroyPipeline(device, rtPipeline, vkAlloc); rtPipeline = MemorySegment.NULL; }
            if (!rtPipelineLayout.equals(MemorySegment.NULL)) { Vulkan.vkDestroyPipelineLayout(device, rtPipelineLayout, vkAlloc); rtPipelineLayout = MemorySegment.NULL; }
            if (!denoiserPipeline.equals(MemorySegment.NULL)) { Vulkan.vkDestroyPipeline(device, denoiserPipeline, vkAlloc); denoiserPipeline = MemorySegment.NULL; }
            if (!denoiserPipelineLayout.equals(MemorySegment.NULL)) { Vulkan.vkDestroyPipelineLayout(device, denoiserPipelineLayout, vkAlloc); denoiserPipelineLayout = MemorySegment.NULL; }
            if (!fluidPipeline.equals(MemorySegment.NULL)) {
                Vulkan.vkDestroyPipeline(device, fluidPipeline, vkAlloc);
                fluidPipeline = MemorySegment.NULL;
            }
            if (!fluidPipelineLayout.equals(MemorySegment.NULL)) {
                Vulkan.vkDestroyPipelineLayout(device, fluidPipelineLayout, vkAlloc);
                fluidPipelineLayout = MemorySegment.NULL;
            }
            if (!postEffectsPipeline.equals(MemorySegment.NULL)) {
                Vulkan.vkDestroyPipeline(device, postEffectsPipeline, vkAlloc);
                postEffectsPipeline = MemorySegment.NULL;
            }
            if (!postEffectsPipelineLayout.equals(MemorySegment.NULL)) {
                Vulkan.vkDestroyPipelineLayout(device, postEffectsPipelineLayout, vkAlloc);
                postEffectsPipelineLayout = MemorySegment.NULL;
            }
            if (!computePtPipeline.equals(MemorySegment.NULL)) {
                Vulkan.vkDestroyPipeline(device, computePtPipeline, vkAlloc);
                computePtPipeline = MemorySegment.NULL;
            }
            if (!igpuHybridPipeline.equals(MemorySegment.NULL)) {
                Vulkan.vkDestroyPipeline(device, igpuHybridPipeline, vkAlloc);
                igpuHybridPipeline = MemorySegment.NULL;
            }
            if (!computePtPipelineLayout.equals(MemorySegment.NULL)) {
                Vulkan.vkDestroyPipelineLayout(device, computePtPipelineLayout, vkAlloc);
                computePtPipelineLayout = MemorySegment.NULL;
            }
            this.computePtReady = false;
            this.igpuHybridReady = false;
            for (MemorySegment mod : loadedShaderModules.values()) {
                if (mod != null && !mod.equals(MemorySegment.NULL)) {
                    Vulkan.vkDestroyShaderModule(device, mod, MemorySegment.NULL);
                }
            }
            loadedShaderModules.clear();

            if (compileMode == 1) {
                net.chiretallyn.jing_zero.terrain.DIBSS_Culler.compileComputeShaderIfJit(true);
            }
            createRtPipelineAndSbt(cachedRtHandleSize, cachedRtHandleAlign, cachedRtBaseAlign, arena);
            createDenoiserPipeline(arena);
            createFluidPipeline(arena);
            createPostEffectsPipeline(arena);
            createComputePtPipeline(arena);
            createIgpuHybridPipeline(arena);
            this.activeCompileMode = compileMode;
            this.activeMacroSignature = currentMacroSig;
            this.rtReady = !rtPipeline.equals(MemorySegment.NULL) && activeSBT != null && !pfnTraceRays.equals(MemorySegment.NULL);
            this.computePtReady = !computePtPipeline.equals(MemorySegment.NULL) && !computePtPipelineLayout.equals(MemorySegment.NULL);
            this.igpuHybridReady = !igpuHybridPipeline.equals(MemorySegment.NULL) && !computePtPipelineLayout.equals(MemorySegment.NULL);
            LOGGER.info("[ShaderSystem] Live-reloaded RT, Denoiser & DIBSS pipelines (mode={}, rtReady={}).",
                    compileMode == 1 ? "JIT" : "SPV", rtReady);
        } catch (Throwable t) {
            LOGGER.warn("[ShaderSystem] Live RT shader reload warning: {}", t.getMessage());
        }
    }

    public MemorySegment loadShaderModule(MemorySegment device, String resourcePath) {
        MemorySegment mod = loadedShaderModules.computeIfAbsent(resourcePath, path -> {
            try {
                boolean preferJit = net.chiretallyn.jing_zero.ui.video.JZVideoConfig.getInstance().shaderCompileType == 1;
                byte[] bytes = ShadercCompiler.loadOrCompileSpv(path, preferJit);
                int alignedSize = (bytes.length + 3) & ~3;
                try (Arena tempArena = TbbArena.ofConfined()) {
                    MemorySegment codeSeg = tempArena.allocate(alignedSize);
                    MemorySegment.copy(MemorySegment.ofArray(bytes), 0L, codeSeg, 0L, bytes.length);
                    MemorySegment createInfo = tempArena.allocate(VkShaderModuleCreateInfo.layout());
                    VkShaderModuleCreateInfo.sType(createInfo, Vulkan.VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO());
                    VkShaderModuleCreateInfo.pNext(createInfo, MemorySegment.NULL);
                    VkShaderModuleCreateInfo.flags(createInfo, 0);
                    VkShaderModuleCreateInfo.codeSize(createInfo, bytes.length);
                    VkShaderModuleCreateInfo.pCode(createInfo, codeSeg);
                    MemorySegment pShaderModule = tempArena.allocate(ValueLayout.ADDRESS);
                    int res = Vulkan.vkCreateShaderModule(device, createInfo, MemorySegment.NULL, pShaderModule);
                    if (res != 0) throw new RuntimeException("vkCreateShaderModule failed for " + path + ": " + res);
                    MemorySegment handle = pShaderModule.get(ValueLayout.ADDRESS, 0L);
                    return (handle != null && !handle.equals(MemorySegment.NULL)) ? handle : null;
                }
            } catch (Exception e) {
                LOGGER.error("[ShaderSystem] Failed loading shader module '{}':", path, e);
                return null;
            }
        });
        return mod != null ? mod : MemorySegment.NULL;
    }

    public void captureWorldCamera(Object projectionMatrix, Object invViewRot) {
        captureWorldCamera(projectionMatrix, invViewRot, false);
    }

    public void captureWorldCamera(Object projectionMatrix, Object viewOrInvRot, boolean isFullForwardViewMat4) {
        if (projectionMatrix != null) {
            MklMath.extractMatrix4x4ColMajorInto(projectionMatrix, this.worldProjectionMatrix);
        }
        this.hasCapturedFullViewMat = false;
        if (viewOrInvRot != null) {
            if (isFullForwardViewMat4) {
                float[] fwdView = new float[16];
                MklMath.extractMatrix4x4ColMajorInto(viewOrInvRot, fwdView);
                if (MklMath.invert4x4(fwdView, this.worldInvViewMat4)) {
                    this.hasCapturedFullViewMat = true;
                    // Also mirror upper 3x3 into worldInvViewRot for any legacy reader
                    this.worldInvViewRot[0] = worldInvViewMat4[0];
                    this.worldInvViewRot[1] = worldInvViewMat4[1];
                    this.worldInvViewRot[2] = worldInvViewMat4[2];
                    this.worldInvViewRot[3] = worldInvViewMat4[4];
                    this.worldInvViewRot[4] = worldInvViewMat4[5];
                    this.worldInvViewRot[5] = worldInvViewMat4[6];
                    this.worldInvViewRot[6] = worldInvViewMat4[8];
                    this.worldInvViewRot[7] = worldInvViewMat4[9];
                    this.worldInvViewRot[8] = worldInvViewMat4[10];
                }
            } else {
                float[] rot = MklMath.extractMatrix3x3ColMajor(viewOrInvRot);
                System.arraycopy(rot, 0, this.worldInvViewRot, 0, 9);
            }
        }
        this.hasCapturedWorldCamera = (projectionMatrix != null && viewOrInvRot != null);
    }

    public boolean isRtReady() { return rtReady; }
    public boolean didRtProduceFrame() { return rtProducedFrameThisFrame; }

    public boolean hasValidRtCompositeForInWorld() {
        return isWorldCompositePipelineActive()
                && (loggedRtDispatchOnce || loggedComputePtDispatchOnce || loggedIgpuHybridDispatchOnce)
                && lastBoundRtCompositeViewAddr != 0L;
    }
    public void resetFrameFlag() { rtProducedFrameThisFrame = false; }
    public VulkanSBT getActiveSBT() { return activeSBT; }
    public MemorySegment getRtPipeline() { return rtPipeline; }
    public MemorySegment getRtPipelineLayout() { return rtPipelineLayout; }
    public MemorySegment getDenoiserPipeline() { return denoiserPipeline; }

    private int resolveStarburstArms() {
        return switch (cfgAnisoGlareMode) {
            case 1 -> 4;
            case 2 -> 6;
            case 3 -> 8;
            default -> 0;
        };
    }

    public synchronized void destroy(MemorySegment device) {
        if (!initialized) return;
        MemorySegment vkAlloc = TbbVulkanCallbacks.callbacksSegment();
        if (imgXessOutput != null) {
            imgXessOutput.close();
            imgXessOutput = null;
        }
        net.chiretallyn.jing_zero.vulkan.VulkanXessUpscaler.getInstance().destroy();
        net.chiretallyn.jing_zero.vulkan.VulkanDlssUpscaler.getInstance().destroy();
        OidnPhotoDenoiser.getInstance().destroy();
        if (!imgDenoisedMip0View.equals(MemorySegment.NULL)
                && (imgDenoised == null || !imgDenoisedMip0View.equals(imgDenoised.imageView()))) {
            Vulkan.vkDestroyImageView(device, imgDenoisedMip0View, vkAlloc);
        }
        imgDenoisedMip0View = MemorySegment.NULL;
        if (!imgDenoisedSampledView.equals(MemorySegment.NULL)
                && (imgDenoised == null || !imgDenoisedSampledView.equals(imgDenoised.imageView()))) {
            Vulkan.vkDestroyImageView(device, imgDenoisedSampledView, vkAlloc);
        }
        imgDenoisedSampledView = MemorySegment.NULL;
        if (imgRadiance != null) { imgRadiance.close(); imgRadiance = null; }
        if (imgNormalDepth != null) { imgNormalDepth.close(); imgNormalDepth = null; }
        if (imgPrevNormalDepth != null) { imgPrevNormalDepth.close(); imgPrevNormalDepth = null; }
        if (imgMotionVector != null) { imgMotionVector.close(); imgMotionVector = null; }
        if (imgAlbedoRoughness != null) { imgAlbedoRoughness.close(); imgAlbedoRoughness = null; }
        if (imgDenoised != null) { imgDenoised.close(); imgDenoised = null; }
        if (imgHistory != null) { imgHistory.close(); imgHistory = null; }
        if (imgFastHistory != null) { imgFastHistory.close(); imgFastHistory = null; }
        if (imgReactiveMask != null) { imgReactiveMask.close(); imgReactiveMask = null; }
        if (imgCurrentSpecular != null) { imgCurrentSpecular.close(); imgCurrentSpecular = null; }
        if (imgHistorySpecular != null) { imgHistorySpecular.close(); imgHistorySpecular = null; }
        if (imgDlssDiffuseAlbedo != null) {
            imgDlssDiffuseAlbedo.close();
            imgDlssDiffuseAlbedo = null;
        }
        if (imgDlssSpecularAlbedo != null) {
            imgDlssSpecularAlbedo.close();
            imgDlssSpecularAlbedo = null;
        }
        if (imgDlssNormalRoughness != null) {
            imgDlssNormalRoughness.close();
            imgDlssNormalRoughness = null;
        }
        if (imgDlssSpecHitDist != null) {
            imgDlssSpecHitDist.close();
            imgDlssSpecHitDist = null;
        }
        if (gbufDummyBlack != null) { gbufDummyBlack.close(); gbufDummyBlack = null; }
        if (sunShadowDummyDepth != null) {
            sunShadowDummyDepth.close();
            sunShadowDummyDepth = null;
        }
        if (!sunShadowDummySampler.equals(MemorySegment.NULL)) {
            Vulkan.vkDestroySampler(device, sunShadowDummySampler, vkAlloc);
            sunShadowDummySampler = MemorySegment.NULL;
        }
        if (!vklDummy3dView.equals(MemorySegment.NULL)) {
            Vulkan.vkDestroyImageView(device, vklDummy3dView, vkAlloc);
            vklDummy3dView = MemorySegment.NULL;
        }
        if (!vklDummy3dImage.equals(MemorySegment.NULL)) {
            Vulkan.vkDestroyImage(device, vklDummy3dImage, vkAlloc);
            vklDummy3dImage = MemorySegment.NULL;
        }
        if (!vklDummy3dMemory.equals(MemorySegment.NULL)) {
            Vulkan.vkFreeMemory(device, vklDummy3dMemory, vkAlloc);
            vklDummy3dMemory = MemorySegment.NULL;
        }
        if (irradianceBrickCacheCarrier != null) { irradianceBrickCacheCarrier.close(); irradianceBrickCacheCarrier = null; }
        if (imgHwrtDepth != null) {
            imgHwrtDepth.close();
            imgHwrtDepth = null;
        }
        if (imgRestirReservoirA != null) {
            imgRestirReservoirA.close();
            imgRestirReservoirA = null;
        }
        if (imgRestirReservoirB != null) {
            imgRestirReservoirB.close();
            imgRestirReservoirB = null;
        }
        if (activeSBT != null) { activeSBT.destroy(); activeSBT = null; }
        if (sbtBufferCarrier != null) { sbtBufferCarrier.close(); sbtBufferCarrier = null; }
        java.util.Arrays.fill(lastBoundGbufGenPerSlot, -1);
        java.util.Arrays.fill(lastBoundSunShadowGenPerSlot, -1);
        lastXessRan = false;
        lastUpscalerRan = false;
        for (var entry : loadedShaderModules.entrySet()) {
            MemorySegment m = entry.getValue();
            if (m != null && !m.equals(MemorySegment.NULL)) Vulkan.vkDestroyShaderModule(device, m, MemorySegment.NULL);
        }
        loadedShaderModules.clear();
        if (!rtPipeline.equals(MemorySegment.NULL)) { Vulkan.vkDestroyPipeline(device, rtPipeline, vkAlloc); rtPipeline = MemorySegment.NULL; }
        if (!rtPipelineLayout.equals(MemorySegment.NULL)) { Vulkan.vkDestroyPipelineLayout(device, rtPipelineLayout, vkAlloc); rtPipelineLayout = MemorySegment.NULL; }
        if (!denoiserPipeline.equals(MemorySegment.NULL)) { Vulkan.vkDestroyPipeline(device, denoiserPipeline, vkAlloc); denoiserPipeline = MemorySegment.NULL; }
        if (!denoiserPipelineLayout.equals(MemorySegment.NULL)) { Vulkan.vkDestroyPipelineLayout(device, denoiserPipelineLayout, vkAlloc); denoiserPipelineLayout = MemorySegment.NULL; }
        if (!fluidPipeline.equals(MemorySegment.NULL)) {
            Vulkan.vkDestroyPipeline(device, fluidPipeline, vkAlloc);
            fluidPipeline = MemorySegment.NULL;
        }
        if (!fluidPipelineLayout.equals(MemorySegment.NULL)) {
            Vulkan.vkDestroyPipelineLayout(device, fluidPipelineLayout, vkAlloc);
            fluidPipelineLayout = MemorySegment.NULL;
        }
        if (!postEffectsPipeline.equals(MemorySegment.NULL)) {
            Vulkan.vkDestroyPipeline(device, postEffectsPipeline, vkAlloc);
            postEffectsPipeline = MemorySegment.NULL;
        }
        if (!postEffectsPipelineLayout.equals(MemorySegment.NULL)) {
            Vulkan.vkDestroyPipelineLayout(device, postEffectsPipelineLayout, vkAlloc);
            postEffectsPipelineLayout = MemorySegment.NULL;
        }
        if (!computePtPipeline.equals(MemorySegment.NULL)) {
            Vulkan.vkDestroyPipeline(device, computePtPipeline, vkAlloc);
            computePtPipeline = MemorySegment.NULL;
        }
        if (!igpuHybridPipeline.equals(MemorySegment.NULL)) {
            Vulkan.vkDestroyPipeline(device, igpuHybridPipeline, vkAlloc);
            igpuHybridPipeline = MemorySegment.NULL;
        }
        if (!computePtPipelineLayout.equals(MemorySegment.NULL)) {
            Vulkan.vkDestroyPipelineLayout(device, computePtPipelineLayout, vkAlloc);
            computePtPipelineLayout = MemorySegment.NULL;
        }
        computePtReady = false;
        igpuHybridReady = false;
        if (!descriptorPool.equals(MemorySegment.NULL)) { Vulkan.vkDestroyDescriptorPool(device, descriptorPool, vkAlloc); descriptorPool = MemorySegment.NULL; }
        java.util.Arrays.fill(set0DescriptorSets, MemorySegment.NULL);
        java.util.Arrays.fill(denoiserDescriptorSets, MemorySegment.NULL);
        java.util.Arrays.fill(fluidDescriptorSets, MemorySegment.NULL);
        for (int s = 0; s < FRAME_SLOTS; s++) {
            if (mappedCameraUbo[s] != null && !mappedCameraUbo[s].equals(MemorySegment.NULL) && cameraUboCarriers[s] != null) {
                cameraUboCarriers[s].unmapIfNeeded(device);
                mappedCameraUbo[s] = MemorySegment.NULL;
            }
            if (mappedInstanceSsbo[s] != null && !mappedInstanceSsbo[s].equals(MemorySegment.NULL) && instanceSsboCarriers[s] != null) {
                instanceSsboCarriers[s].unmapIfNeeded(device);
                mappedInstanceSsbo[s] = MemorySegment.NULL;
            }
            if (cameraUboCarriers[s] != null) { cameraUboCarriers[s].close(); cameraUboCarriers[s] = null; }
            if (instanceSsboCarriers[s] != null) { instanceSsboCarriers[s].close(); instanceSsboCarriers[s] = null; }
            lastBoundTlasAddr[s] = 0L;
        }
        lastBoundRtCompositeViewAddr = 0L;
        lastBoundRtDepthViewAddr = 0L;
        if (imgFluidSimA != null) {
            imgFluidSimA.close();
            imgFluidSimA = null;
        }
        if (imgFluidSimB != null) {
            imgFluidSimB.close();
            imgFluidSimB = null;
        }
        if (!fluidSampler.equals(MemorySegment.NULL)) {
            Vulkan.vkDestroySampler(device, fluidSampler, vkAlloc);
            fluidSampler = MemorySegment.NULL;
        }
        if (!set0Layout.equals(MemorySegment.NULL)) { Vulkan.vkDestroyDescriptorSetLayout(device, set0Layout, vkAlloc); set0Layout = MemorySegment.NULL; }
        if (!denoiserSetLayout.equals(MemorySegment.NULL)) { Vulkan.vkDestroyDescriptorSetLayout(device, denoiserSetLayout, vkAlloc); denoiserSetLayout = MemorySegment.NULL; }
        if (!fluidSetLayout.equals(MemorySegment.NULL)) {
            Vulkan.vkDestroyDescriptorSetLayout(device, fluidSetLayout, vkAlloc);
            fluidSetLayout = MemorySegment.NULL;
        }
        MemorySegment[] viewsToDestroy = {daySkyView, nightSkyView, endSkyView, netherSkyView, moonView, netherPortalView};
        for (MemorySegment v : viewsToDestroy) {
            if (!v.equals(MemorySegment.NULL)) Vulkan.vkDestroyImageView(device, v, vkAlloc);
        }
        daySkyView = nightSkyView = endSkyView = netherSkyView = moonView = netherPortalView = MemorySegment.NULL;

        MemorySegment[] imgsToDestroy = {daySkyImage, nightSkyImage, endSkyImage, netherSkyImage, moonImage, netherPortalImage};
        MemorySegment[] memsToFree = {daySkyMemory, nightSkyMemory, endSkyMemory, netherSkyMemory, moonMemory, netherPortalMemory};
        for (int i = 0; i < imgsToDestroy.length; i++) {
            if (!imgsToDestroy[i].equals(MemorySegment.NULL)) {
                Vulkan.vkDestroyImage(device, imgsToDestroy[i], vkAlloc);
                Vulkan.vkFreeMemory(device, memsToFree[i], vkAlloc);
            }
        }
        daySkyImage = nightSkyImage = endSkyImage = netherSkyImage = moonImage = netherPortalImage = MemorySegment.NULL;
        daySkyMemory = nightSkyMemory = endSkyMemory = netherSkyMemory = moonMemory = netherPortalMemory = MemorySegment.NULL;

        if (!skySampler.equals(MemorySegment.NULL)) { Vulkan.vkDestroySampler(device, skySampler, vkAlloc); skySampler = MemorySegment.NULL; }
        if (!moonSampler.equals(MemorySegment.NULL)) { Vulkan.vkDestroySampler(device, moonSampler, vkAlloc); moonSampler = MemorySegment.NULL; }
        if (!portalSampler.equals(MemorySegment.NULL)) {
            Vulkan.vkDestroySampler(device, portalSampler, vkAlloc);
            portalSampler = MemorySegment.NULL;
        }
        rtReady = false;
        initialized = false;
        LOGGER.info("[ShaderSystem] Vulkan shader modules, KTX2 skyboxes, and RT pipelines released.");
    }
}
