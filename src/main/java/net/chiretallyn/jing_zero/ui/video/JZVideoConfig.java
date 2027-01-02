package net.chiretallyn.jing_zero.ui.video;

import net.chiretallyn.jing_zero.shader.ShaderSystem;
import net.chiretallyn.jing_zero.vulkan.VulkanContext;
import net.chiretallyn.jing_zero.vulkan.texture.VulkanPbrMaterialManager;
import net.chiretallyn.jing_zero.vulkan.texture.VulkanTextureManager;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;

import net.chiretallyn.jing_zero.config.JZUnifiedXmlConfig;
import java.util.Properties;

/**
 * Persistent Live Configuration for JingZero Video Settings &amp; Hybrid Compute/RT Device Routing.
 * <p>
 * Backs all controls in {@link JZVideoSettingsScreen}, persists to
 * {@code config/jing_zero_video.properties}, and pushes live updates directly to
 * {@link ShaderSystem}, {@link VulkanContext}, {@link VulkanPbrMaterialManager},
 * and {@link VulkanTextureManager}.
 */
public final class JZVideoConfig {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-VideoConfig");
    private static final Path CONFIG_PATH = Path.of("config", "jing_zero_video.properties");
    private static final JZVideoConfig INSTANCE = new JZVideoConfig();

    public static JZVideoConfig getInstance() {
        return INSTANCE;
    }

    // Kategori 0: Genel & Çözünürlük
    public int resolutionIndex = 3;         // 0=1080p, 1=2K, 2=4K, 3=Geçerli Pencere
    public float exposure = 1.0f;           // 0.4 .. 2.0
    public float contrast = 1.0f;           // 0.80 .. 1.25
    public boolean autoExposureEnabled = true; // Kamera Optik Otomatik Pozlama & Işık Adaptasyonu
    public float autoExposureKey = 0.24f;   // 0.10 .. 0.45 (Orta gri hedef EV)

    // Kategori 1: İşleme, Doku & Dünya Depolama
    public int dynamicBlockDistance = 16;   // 2 .. 32 chunks
    public int baseTextureMipLevel = 0;     // 0=1024px (1K), 1=512px, 2=256px, 3=128px, 4=64px, 5=32px, 6=16px
    public float mipLodBias = 0.0f;         // -1.0 .. +1.0 (Mipmap detay sapması)
    public float fogMultiplier = 1.0f;      // 0.0 .. 2.0 (Hacimsel sis yoğunluk çarpanı)
    public int chunkZstdLevel = 3;          // 1 .. 22 (SQLite WAL & final paketleme Zstd sıkıştırma seviyesi)
    public boolean chunkSupercompressionEnabled = true; // Dünyadan çıkarken tekil .jzpack solid Zstd paketleme

    // Kategori 2: Grafik & Dünya (Vulkan Shading & Canlı Performans)
    public int shaderType = 2;              // 0=Basic, 1=Klasik, 2=Vibrant, 3=Gerçekçi
    public int shaderCategory = 0;          // 0=Donanımsal Işın İzleme, 1=Yazılımsal Yol İzleme, 2=Rasterizasyon
    public int shaderCompileType = 0;       // 0=Sabit Binary Yükle, 1=Yerinde JIT
    public boolean giEnabled = true;        // Küresel Aydınlatma (GI)
    public boolean shadowsEnabled = true;   // Gerçek Zamanlı Gölgeler
    public int shadowSoftness = 1;          // 0=Keskin, 1=Yumuşak (0.5°), 2=Geniş (1.5°)
    public int shadowMapResolution = 1;     // 0=1K (1024), 1=2K (2048), 2=4K (4096), 3=8K (8192)
    public boolean pomEnabled = true;       // Parallax Occlusion Mapping (50%-merkezli POM)
    public int pomQuality = 2;              // 0=Kapalı, 1=Hızlı (12+4), 2=Dengeli (18+5), 3=Ultra (28+6)
    public float pomHeightDepth = 0.080f;   // 0.01 .. 0.18 (50% merkezli ±kabarma & çökme derinliği)
    public float materializeEdgePower = 0.45f; // 0.0 .. 1.5 (Materialize Edge map keskinlik/derinlik)
    public float normalStrength = 1.0f;     // 0.0 .. 2.0 (Materialize Normal harita şiddeti)
    public float glassIor = 1.50f;          // 1.10 .. 1.80 (Cam kırılma indisi)
    public float aoStrength = 1.0f;         // 0.0 .. 1.5 (Ortam Kapatma / Kavite şiddeti)
    public int maxBounces = 1;              // 1 .. 4 (2. sekme 3D Irradiance Cache'ten okunur; evrensel dengeli taban)
    public int samplesPerPixel = 1;         // 1 .. 4 (QMC Sobol+STBN + 2-geçiş SVGF)
    public int volumetricShaftsQuality = 1; // 0=Kapalı, 1=Düşük (Hızlı), 2=Orta, 3=Yüksek
    public boolean rtSpecReflections = true; // Donanımsal RT Yansımalar
    public boolean rtSkyIbl = false;        // RT Gökyüzü Önem Örneklemeli IBL (Kapalı = sıfır gürültü + yüksek FPS)
    public int anisoGlareMode = 1;          // 0=Kapalı, 1=4-Kol FH5, 2=6-Kol FH5, 3=8-Kol FH5 Starburst
    public int maxTransBounces = 3;         // 1 .. 7 (Şeffaf cam/su kırılma derinliği)
    public boolean antitheticGi = false;    // Çiftlenik Antithetic Emissive GI (Kapalı = 2x hızlı GI)
    public boolean endBlackHoleEnabled = true; // The End Dönen Karadelik + Kütleçekimsel Merceklenme
    public float endBlackHoleSize = 1.0f;      // 0.35 .. 2.50 (The End Karadelik Boyutu)
    public float endBlackHoleCycleSpeed = 1.0f; // 0.0 .. 24.0 (Güneş/Ay Döngü Cycles Hızı)
    public boolean endPulsarEnabled = true;    // The End Sabit Konumlu Dönen Pulsar / Magnetar Radyasyon Hüzmesi
    public float endPulsarSize = 1.0f;         // 0.35 .. 2.50 (The End Pulsar Boyutu)
    public float endPulsarPulseSpeed = 1.0f;   // 0.0 .. 24.0 (Atım / Pulse Hızı)
    public int denoiserPasses = 2;          // 0 .. 4 (SVGF 2.0 A-Trous geçiş sayısı — 2 geçiş = keskin & hızlı)
    public int cloudType = 0;               // 0=Gerçekçi (Hacimsel WMO), 1=Voxel, 2=Kapalı
    public int cloudGenus = 0;              // 0=Karışık Dinamik, 1=Cumulus, 2=Stratocumulus, 3=Altocumulus, 4=Cirrus, 5=Cumulonimbus
    public float cloudAltitude = 220.0f;    // 140 .. 640 blok taban yüksekliği
    public float cloudThickness = 76.0f;    // 28 .. 240 blok dikey kalınlık
    public float cloudCoverage = 0.48f;     // 0.10 .. 0.90 gökyüzü örtünmesi
    public float cloudDensity = 1.0f;       // 0.20 .. 2.50 optik yoğunluk
    public float cloudClustering = 0.55f;   // 0.00 .. 1.00 makro kümelenme / kümeleşme
    public float cloudScale = 1.0f;         // 0.40 .. 2.50 yatay bulut boyutu
    public int liquidType = 0;              // 0=Gerçekçi Dalga (Navier-Stokes + Beer-Lambert), 1=Voxel
    public float liquidWaveStrength = 1.0f;     // 0.00 .. 2.50 Navier-Stokes görsel dalga şiddeti
    public float liquidCausticsStrength = 1.0f; // 0.00 .. 2.50 su altı kostik şiddeti
    public float liquidFoamStrength = 0.85f;    // 0.00 .. 2.00 akıntı & wake köpüğü
    public float liquidWaterClarity = 1.0f;     // 0.40 .. 2.50 Beer-Lambert su berraklığı
    public float bloomIntensity = 1.0f;     // 0.0 .. 1.5 (HDR parıltı şiddeti)
    public boolean vignetteEnabled = true;  // Vinyet Açık/Kapalı
    public float vignetteStrength = 0.04f;  // 0.01 .. 0.35

    // Kategori 3: Hibrit Aygıt & API Seçicileri (Canlı Vulkan HWRT / Embree 4 / OpenVKL / oneMKL / OIDN / DH 64x64)
    public int rayTracingDevice = 0;        // 0=GPU (Vulkan HWRT), 1=Hibrit (GPU + Embree 4), 2=CPU Fallback (Embree 4 + Raster)
    public int volumetricDevice = 0;        // 0=GPU (Vulkan Hacimsel), 1=Hibrit (GPU + Open VKL), 2=CPU (Open VKL + TBB)
    public int computeMathDevice = 0;       // 0=Otomatik Hibrit (oneMKL + Vulkan), 1=Ağırlıklı CPU (oneMKL + TBB), 2=Ağırlıklı GPU (Vulkan Compute)
    public int denoiserDevice = 0;          // 0=GPU (SVGF 2.0 Dual-History Compute), 1=Kalite / Fotoğraf Modu (Intel OIDN RT)
    public int oidnDeviceType = 0;          // 0=Otomatik (En Hızlı), 1=CPU, 2=SYCL (Intel GPU), 3=CUDA (NVIDIA GPU), 4=HIP (AMD GPU), 5=Metal (Apple GPU)
    public int oidnQualityMode = 3;         // 0=Otomatik, 1=Hızlı, 2=Dengeli, 3=Yüksek
    public boolean oidnCleanAux = true;     // Yardımcı albedo/normal kanallarını temiz varsay / ön-filtrele
    public int oidnMaxMemoryMb = 1024;      // 0=Sınırsız, 256..4096 MB (GPU backend bellek limiti)
    public boolean cullingEnabled = true;   // DIBSS + Frustum + Hi-Z Görünürlük Eleme (Culling)
    public int dhLodDevice = 1;             // 0=CPU, 1=dGPU Compute (Vulkan), 2=iGPU Compute (VK_PHYSICAL_DEVICE_TYPE_INTEGRATED_GPU)
    public boolean dhLodEnabled = true;
    public int dhLodRadiusChunks = 32;      // Legacy compatibility alias
    public int dhLodLevels = 8;             // 1 .. 16 lineer LOD basamağı
    public int dhLodResolutionScale = 1;    // 1 .. 8 genel çözünürlük yoğunluk çarpanı (1=Standart, 8=8x Ultra)
    public int dhLodGenAlgorithm = 0;       // 0=Paralel (TBB Tüm Çekirdekler), 1=Ardışık (SIMD-Sınırlı Akıcı)
    public int dhLodTransitionThreshold = 4; // 1 .. 16 DH makro-chunk (64x64 blok) geçiş eşiği
    public int dhLodDistanceBlocks = 2048;  // 256 .. 65535 blok (64'er blok adım)
    public int dhLodTextureMode = 0;        // 0=Gerçek KTX2 Mipleri, 1=Palet Rengi + Noise
    public int dhLodGeometryMode = 1;       // 0=Voxel, 1=Gerçek Arazi Geometrisi (AAA Smooth)
    public int dhVolumetricFlowMode = 1;    // 0=Statik Örnekleme, 1=Kesintisiz / Dikişsiz Akış (Sıvı & Gaz)
    public boolean dhRasterShadingOnly = true;            // Uzak Ufuk (DH) yığınlarını RT yerine donanımsal rasterizasyon ile gölgele
    public boolean adaptiveDistanceRasterShading = true;  // Ekran çözünürlüğüne göre gözle fark edilemeyen uzaklıktaki standart yığınlarda RT yerine rasterizasyon gölgeleme kullan

    // Kategori 3b: GPU Donanım Özellik Merdiveni (GpuFeatureLadder) — 0=Otomatik (Sadece Donanım), 1=Açık (Emülasyon Dahil), 2=Kapalı
    public int gpuOmmMode = 0;              // VK_EXT_opacity_micromap (Ada/Blackwell/RDNA4/Battlemage native; Ampere/RDNA3 emülasyon)
    public int gpuSerMode = 0;              // VK_NV_ray_tracing_invocation_reorder (Ada/Blackwell/Intel Arc native; Ampere emülasyon)
    public int gpuMeshShaderMode = 0;       // VK_EXT_mesh_shader (Turing+/RDNA2+/Arc native)

    // Kategori 4: Kalite, Eşyönsüz Süzme, RGSS & Anti-Aliasing (Tamamı Gerçek GPU/Shader Kodlu)
    public int aaMode = 4;                  // 0=Kapalı, 1=TAA, 2=FXAA, 3=TAA+FXAA, 4=Futuristic Multi-Complex AA (FMCAA: RSSAA+SOSAA+NSSAA+VSTAA+VASAA+FOVAA)
    public int rgssMode = 0;                // 0=Kapalı (1x), 1=RGSS 2x, 2=RGSS 4x
    public int anisotropyIndex = 4;         // 0=1x (Kapalı), 1=2x, 2=4x, 3=8x, 4=16x (Vulkan VkSampler + RT textureGrad)
    public int textureFilterMode = 2;       // 0=En Yakın, 1=Bilinear, 2=Trilinear
    public float rcasSharpness = 0.25f;     // 0.0 .. 1.0 (AMD RCAS Adaptif Keskinleştirme)
    public int upscalingType = 4;           // 0=NVIDIA DLSS (Streamline), 1=Intel XeSS-SR/XeAA, 2=NIS, 3=FSR, 4=Yerel Algoritma, 5=Kapalı
    public int upscalingMode = 0;           // 0=Kalite, 1=Dengeli, 2=Otomatik, 3=Performans, 4=Ultra Performans, 5=Ultra Kalite, 6=XeAA/DLAA Native
    public int qualityImprovementMode = 0;  // 0=Matematik Katalog #01, 1=#02, 2=#03, 3=Standart
    public boolean highResTextureEnhance = true;

    // Kategori 4b: Düşük Gecikme (XeLL / NVIDIA Reflex / VK_NV_low_latency2) & Ek Streamline / XeSS Özellikleri
    public int lowLatencyMode = 1;          // 0=Kapalı, 1=Açık, 2=Açık + Boost
    public int lowLatencyProvider = 0;      // 0=Otomatik (VKLL2/Reflex/XeLL), 1=NVIDIA Reflex / VK_NV_low_latency2, 2=Intel XeLL
    public boolean dlssRayReconstruction = false; // SL_FEATURE_DLSS_RR (Işın Yeniden Yapılandırma)
    public int dlssFrameGenMode = 0;        // SL_FEATURE_DLSS_G: 0=Kapalı, 1=Açık (2x — RTX 40/50+)
    public boolean deepDvcEnabled = false;  // SL_FEATURE_DEEPDVC (NVIDIA DeepDVC AI Renk Canlılığı)
    public float deepDvcIntensity = 0.50f;  // 0.0 .. 1.0
    public float deepDvcSaturationBoost = 0.25f; // 0.0 .. 1.0
    public boolean streamlineWatermark = true; // Streamline / DLSS SDK ekran filigranı & bilgi metni (Yeniden başlatma gerekir)
    public int xessNetworkModel = 0;        // 0=KPSS (Standart), 1=SPLAT, 2=Model 3
    public float xessResponsiveMaskMax = 0.85f; // 0.10 .. 1.00 (XeSS Reactive Mask agresifliği)

    // Kategori 2b: Opsiyonel Yaratıcı Post-Process Efektler (post_effects.comp)
    public int postPresetMode = 0;            // 0..11
    public float postRetroStrength = 0.0f;    // 0.0 .. 1.0
    public float postRetroPixelSize = 3.0f;   // 1.0 .. 16.0 px
    public float postRetroColorLevels = 10.0f;// 2.0 .. 32.0
    public float postCrtStrength = 0.0f;      // 0.0 .. 1.0
    public float postCrtCurvature = 0.60f;    // 0.0 .. 1.0
    public float postCrtScanline = 0.75f;     // 0.0 .. 1.0
    public float postGrayscaleAmount = 0.0f;  // 0.0 .. 1.0
    public float postSepiaAmount = 0.0f;      // 0.0 .. 1.0
    public float postHorrorIntensity = 0.0f;  // 0.0 .. 1.0
    public float postHorrorVignette = 0.75f;  // 0.0 .. 1.0
    public float postChromaticAberration = 0.0f; // 0.0 .. 1.0
    public float postFilmGrain = 0.0f;        // 0.0 .. 1.0
    public float postFilmGrainSize = 1.0f;    // 1.0 .. 4.0 px
    public float postNightVision = 0.0f;      // 0.0 .. 1.0
    public float postNightVisionGain = 3.2f;  // 1.0 .. 6.0
    public float postCelOutline = 0.0f;       // 0.0 .. 1.0
    public float postCelThreshold = 0.60f;    // 0.1 .. 1.5
    public float postVhsGlitch = 0.0f;        // 0.0 .. 1.0
    public float postThermalVision = 0.0f;    // 0.0 .. 1.0
    public float postGameBoyMode = 0.0f;      // 0.0 .. 1.0
    public float postDreamGlow = 0.0f;        // 0.0 .. 1.0
    public float postPosterizeLevels = 0.0f;  // 0.0 .. 1.0
    public float postRadialBlur = 0.0f;       // 0.0 .. 1.0
    public float postLetterboxAmount = 0.0f;  // 0.0 .. 1.0
    public float postInvertColors = 0.0f;     // 0.0 .. 1.0
    public float postColorTemp = 0.0f;        // -1.0 .. +1.0
    public float postSaturation = 1.0f;       // 0.0 .. 2.0
    public float postHalftones = 0.0f;        // 0.0 .. 1.0

    // Kategori 2c: Blok Seçim Çerçevesi (Outline) RGB Slide & Hex Rengi
    public int blockOutlineMode = 0;          // 0=Vanilla, 1=RGB Gökkuşağı Slide, 2=Özel Hex (#RRGGBB)
    public float blockOutlineRgbSpeed = 1.0f; // 0.1 .. 5.0 Hz
    public String blockOutlineHex = "#00E5FF"; // #RRGGBB
    public float blockOutlineAlpha = 0.78f;   // 0.10 .. 1.00
    public String enchantGlintHex = "#A84CFF"; // #RRGGBB — Büyü Fırtına Hortumu & Elektrik Rengi
    public float enchantGlintIntensity = 1.15f; // 0.0 .. 2.0
    public int enchantGlintResolution = 1024;  // 512, 1024, 1536, 2048 — item dokusundan bağımsız
    public int genericButtonTheme = 0;        // 0=Acacia Diamond, 1=Spruce Copper, 2=Vanilla

    private JZVideoConfig() {
        load();
        applyToEngine();
    }

    public static String normalizeHexColor(String raw, String fallback) {
        if (raw == null) return fallback;
        String clean = raw.trim().toUpperCase(java.util.Locale.ROOT);
        if (clean.startsWith("#")) {
            clean = clean.substring(1);
        }
        if (clean.length() != 6) return fallback;
        for (int i = 0; i < 6; i++) {
            char c = clean.charAt(i);
            boolean hex = (c >= '0' && c <= '9') || (c >= 'A' && c <= 'F');
            if (!hex) return fallback;
        }
        return "#" + clean;
    }

    public static int parseHexRgb(String raw, int fallbackRgb) {
        String norm = normalizeHexColor(raw, null);
        if (norm == null) return fallbackRgb & 0xFFFFFF;
        return Integer.parseInt(norm.substring(1), 16) & 0xFFFFFF;
    }

    public int getAnisotropyMultiplier() {
        return 1 << Math.max(0, Math.min(4, anisotropyIndex)); // 1, 2, 4, 8, 16
    }

    /**
     * Returns true when AI upscaling / native AI AA (NVIDIA DLSS/DLAA or Intel XeSS-SR/XeAA)
     * is active, in which case conflicting secondary SS (RGSS) and AA (FMCAA/TAA/FXAA) must be disabled.
     */
    public boolean isAiUpscalingActive() {
        return upscalingType == 0 || upscalingType == 1;
    }

    public static int normalizeGlintResolution(int res) {
        if (res <= 512) return 512;
        if (res <= 1024) return 1024;
        if (res <= 1536) return 1536;
        return 2048;
    }

    private static int clampInt(String raw, int min, int max, int fallback) {
        if (raw == null || raw.isBlank()) return fallback;
        try {
            return Math.max(min, Math.min(max, Integer.parseInt(raw.trim())));
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static float clampFloat(String raw, float min, float max, float fallback) {
        if (raw == null || raw.isBlank()) return fallback;
        try {
            float v = Float.parseFloat(raw.trim());
            if (Float.isNaN(v)) return fallback;
            return Math.max(min, Math.min(max, v));
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static boolean parseBool(String raw, boolean fallback) {
        if (raw == null || raw.isBlank()) return fallback;
        return Boolean.parseBoolean(raw.trim());
    }

    public synchronized void load() {
        java.util.Map<String, String> entries = JZUnifiedXmlConfig.readSectionWithLegacyFallback("video", CONFIG_PATH);
        if (entries.isEmpty()) {
            return;
        }
        Properties p = JZUnifiedXmlConfig.toProperties(entries);
        try {
            resolutionIndex = clampInt(p.getProperty("resolutionIndex"), 0, 3, resolutionIndex);
            exposure = clampFloat(p.getProperty("exposure"), 0.4f, 2.0f, exposure);
            contrast = clampFloat(p.getProperty("contrast"), 0.80f, 1.25f, contrast);
            autoExposureEnabled = parseBool(p.getProperty("autoExposureEnabled"), autoExposureEnabled);
            autoExposureKey = clampFloat(p.getProperty("autoExposureKey"), 0.10f, 0.45f, autoExposureKey);

            dynamicBlockDistance = clampInt(p.getProperty("dynamicBlockDistance"), 2, 32, dynamicBlockDistance);
            baseTextureMipLevel = clampInt(p.getProperty("baseTextureMipLevel"), 0, 6, baseTextureMipLevel);
            mipLodBias = clampFloat(p.getProperty("mipLodBias"), -1.0f, 1.0f, mipLodBias);
            fogMultiplier = clampFloat(p.getProperty("fogMultiplier"), 0.0f, 2.0f, fogMultiplier);
            chunkZstdLevel = clampInt(p.getProperty("chunkZstdLevel"), 1, 22, chunkZstdLevel);
            chunkSupercompressionEnabled = parseBool(p.getProperty("chunkSupercompressionEnabled"), chunkSupercompressionEnabled);

            shaderType = clampInt(p.getProperty("shaderType"), 0, 3, shaderType);
            shaderCategory = clampInt(p.getProperty("shaderCategory"), 0, 2, shaderCategory);
            shaderCompileType = clampInt(p.getProperty("shaderCompileType"), 0, 1, shaderCompileType);
            giEnabled = parseBool(p.getProperty("giEnabled"), giEnabled);
            shadowsEnabled = parseBool(p.getProperty("shadowsEnabled"), shadowsEnabled);
            shadowSoftness = clampInt(p.getProperty("shadowSoftness"), 0, 2, shadowSoftness);
            shadowMapResolution = clampInt(p.getProperty("shadowMapResolution"), 0, 3, shadowMapResolution);
            pomEnabled = parseBool(p.getProperty("pomEnabled"), pomEnabled);
            pomQuality = clampInt(p.getProperty("pomQuality"), 0, 3, pomQuality);
            pomHeightDepth = clampFloat(p.getProperty("pomHeightDepth"), 0.01f, 0.18f, pomHeightDepth);
            materializeEdgePower = clampFloat(p.getProperty("materializeEdgePower"), 0.0f, 1.5f, materializeEdgePower);
            normalStrength = clampFloat(p.getProperty("normalStrength"), 0.0f, 2.0f, normalStrength);
            glassIor = clampFloat(p.getProperty("glassIor"), 1.10f, 1.80f, glassIor);
            aoStrength = clampFloat(p.getProperty("aoStrength"), 0.0f, 1.5f, aoStrength);
            maxBounces = clampInt(p.getProperty("maxBounces"), 1, 4, maxBounces);
            samplesPerPixel = clampInt(p.getProperty("samplesPerPixel"), 1, 4, samplesPerPixel);
            volumetricShaftsQuality = clampInt(p.getProperty("volumetricShaftsQuality"), 0, 3, volumetricShaftsQuality);
            rtSpecReflections = parseBool(p.getProperty("rtSpecReflections"), rtSpecReflections);
            rtSkyIbl = parseBool(p.getProperty("rtSkyIbl"), rtSkyIbl);
            anisoGlareMode = clampInt(p.getProperty("anisoGlareMode"), 0, 3, anisoGlareMode);
            maxTransBounces = clampInt(p.getProperty("maxTransBounces"), 1, 7, maxTransBounces);
            antitheticGi = parseBool(p.getProperty("antitheticGi"), antitheticGi);
            endBlackHoleEnabled = parseBool(p.getProperty("endBlackHoleEnabled"), endBlackHoleEnabled);
            endBlackHoleSize = clampFloat(p.getProperty("endBlackHoleSize"), 0.35f, 2.50f, endBlackHoleSize);
            endBlackHoleCycleSpeed = clampFloat(p.getProperty("endBlackHoleCycleSpeed"), 0.0f, 24.0f, endBlackHoleCycleSpeed);
            endPulsarEnabled = parseBool(p.getProperty("endPulsarEnabled"), endPulsarEnabled);
            endPulsarSize = clampFloat(p.getProperty("endPulsarSize"), 0.35f, 2.50f, endPulsarSize);
            endPulsarPulseSpeed = clampFloat(
                    p.getProperty("endPulsarPulseSpeed", p.getProperty("endPulsarCycleSpeed")),
                    0.0f, 24.0f, endPulsarPulseSpeed);
            denoiserPasses = clampInt(p.getProperty("denoiserPasses"), 0, 4, denoiserPasses);
            cloudType = clampInt(p.getProperty("cloudType"), 0, 2, cloudType);
            cloudGenus = clampInt(p.getProperty("cloudGenus"), 0, 5, cloudGenus);
            cloudAltitude = clampFloat(p.getProperty("cloudAltitude"), 140.0f, 640.0f, cloudAltitude);
            cloudThickness = clampFloat(p.getProperty("cloudThickness"), 28.0f, 240.0f, cloudThickness);
            cloudCoverage = clampFloat(p.getProperty("cloudCoverage"), 0.10f, 0.90f, cloudCoverage);
            cloudDensity = clampFloat(p.getProperty("cloudDensity"), 0.20f, 2.50f, cloudDensity);
            cloudClustering = clampFloat(p.getProperty("cloudClustering"), 0.0f, 1.0f, cloudClustering);
            cloudScale = clampFloat(p.getProperty("cloudScale"), 0.40f, 2.50f, cloudScale);
            liquidType = clampInt(p.getProperty("liquidType"), 0, 1, liquidType);
            liquidWaveStrength = clampFloat(p.getProperty("liquidWaveStrength"), 0.0f, 2.50f, liquidWaveStrength);
            liquidCausticsStrength = clampFloat(p.getProperty("liquidCausticsStrength"), 0.0f, 2.50f, liquidCausticsStrength);
            liquidFoamStrength = clampFloat(p.getProperty("liquidFoamStrength"), 0.0f, 2.00f, liquidFoamStrength);
            liquidWaterClarity = clampFloat(p.getProperty("liquidWaterClarity"), 0.40f, 2.50f, liquidWaterClarity);
            bloomIntensity = clampFloat(p.getProperty("bloomIntensity"), 0.0f, 1.5f, bloomIntensity);
            vignetteEnabled = parseBool(p.getProperty("vignetteEnabled"), vignetteEnabled);
            vignetteStrength = clampFloat(p.getProperty("vignetteStrength"), 0.01f, 0.35f, vignetteStrength);

            rayTracingDevice = clampInt(p.getProperty("rayTracingDevice"), 0, 2, rayTracingDevice);
            volumetricDevice = clampInt(p.getProperty("volumetricDevice"), 0, 2, volumetricDevice);
            computeMathDevice = clampInt(p.getProperty("computeMathDevice"), 0, 2, computeMathDevice);
            denoiserDevice = clampInt(p.getProperty("denoiserDevice"), 0, 1, denoiserDevice);
            oidnDeviceType = clampInt(p.getProperty("oidnDeviceType"), 0, 5, oidnDeviceType);
            oidnQualityMode = clampInt(p.getProperty("oidnQualityMode"), 0, 3, oidnQualityMode);
            oidnCleanAux = parseBool(p.getProperty("oidnCleanAux"), oidnCleanAux);
            oidnMaxMemoryMb = clampInt(p.getProperty("oidnMaxMemoryMb"), 0, 4096, oidnMaxMemoryMb);
            if (oidnMaxMemoryMb > 0 && oidnMaxMemoryMb < 256) oidnMaxMemoryMb = 256;
            gpuOmmMode = clampInt(p.getProperty("gpuOmmMode"), 0, 2, gpuOmmMode);
            gpuSerMode = clampInt(p.getProperty("gpuSerMode"), 0, 2, gpuSerMode);
            gpuMeshShaderMode = clampInt(p.getProperty("gpuMeshShaderMode"), 0, 2, gpuMeshShaderMode);
            cullingEnabled = parseBool(p.getProperty("cullingEnabled"), cullingEnabled);
            dhLodDevice = clampInt(p.getProperty("dhLodDevice"), 0, 2, dhLodDevice);
            dhLodEnabled = parseBool(p.getProperty("dhLodEnabled"), dhLodEnabled);
            dhLodRadiusChunks = clampInt(p.getProperty("dhLodRadiusChunks"), 8, 4096, dhLodRadiusChunks);
            dhLodLevels = clampInt(p.getProperty("dhLodLevels"), 1, 16, dhLodLevels);
            dhLodResolutionScale = clampInt(p.getProperty("dhLodResolutionScale"), 1, 8, dhLodResolutionScale);
            dhLodGenAlgorithm = clampInt(p.getProperty("dhLodGenAlgorithm"), 0, 1, dhLodGenAlgorithm);
            dhLodTransitionThreshold = clampInt(p.getProperty("dhLodTransitionThreshold"), 1, 16, dhLodTransitionThreshold);
            String rawDhDist = p.getProperty("dhLodDistanceBlocks");
            if (rawDhDist != null && !rawDhDist.isBlank()) {
                int clampedDist = clampInt(rawDhDist, 256, 65535, dhLodDistanceBlocks);
                dhLodDistanceBlocks = Math.max(256, Math.min(65535, ((clampedDist + 32) / 64) * 64));
            } else if (p.getProperty("dhLodRadiusChunks") != null) {
                int derived = ((Math.max(16, dhLodRadiusChunks) * 16 + 32) / 64) * 64;
                dhLodDistanceBlocks = Math.max(256, Math.min(65535, derived));
            }
            dhLodTextureMode = clampInt(p.getProperty("dhLodTextureMode"), 0, 1, dhLodTextureMode);
            dhLodGeometryMode = clampInt(p.getProperty("dhLodGeometryMode"), 0, 1, dhLodGeometryMode);
            dhVolumetricFlowMode = clampInt(p.getProperty("dhVolumetricFlowMode"), 0, 1, dhVolumetricFlowMode);
            dhRasterShadingOnly = parseBool(p.getProperty("dhRasterShadingOnly"), dhRasterShadingOnly);
            adaptiveDistanceRasterShading = parseBool(p.getProperty("adaptiveDistanceRasterShading"), adaptiveDistanceRasterShading);

            aaMode = clampInt(p.getProperty("aaMode"), 0, 4, aaMode);
            rgssMode = clampInt(p.getProperty("rgssMode"), 0, 2, rgssMode);
            anisotropyIndex = clampInt(p.getProperty("anisotropyIndex"), 0, 4, anisotropyIndex);
            textureFilterMode = clampInt(p.getProperty("textureFilterMode"), 0, 2, textureFilterMode);
            rcasSharpness = clampFloat(p.getProperty("rcasSharpness"), 0.0f, 1.0f, rcasSharpness);
            upscalingType = clampInt(p.getProperty("upscalingType"), 0, 5, upscalingType);
            upscalingMode = clampInt(p.getProperty("upscalingMode"), 0, 6, upscalingMode);
            qualityImprovementMode = clampInt(p.getProperty("qualityImprovementMode"), 0, 3, qualityImprovementMode);
            highResTextureEnhance = parseBool(p.getProperty("highResTextureEnhance"), highResTextureEnhance);

            lowLatencyMode = clampInt(p.getProperty("lowLatencyMode"), 0, 2, lowLatencyMode);
            lowLatencyProvider = clampInt(p.getProperty("lowLatencyProvider"), 0, 2, lowLatencyProvider);
            dlssRayReconstruction = parseBool(p.getProperty("dlssRayReconstruction"), dlssRayReconstruction);
            dlssFrameGenMode = clampInt(p.getProperty("dlssFrameGenMode"), 0, 1, dlssFrameGenMode);
            deepDvcEnabled = parseBool(p.getProperty("deepDvcEnabled"), deepDvcEnabled);
            deepDvcIntensity = clampFloat(p.getProperty("deepDvcIntensity"), 0.0f, 1.0f, deepDvcIntensity);
            deepDvcSaturationBoost = clampFloat(p.getProperty("deepDvcSaturationBoost"), 0.0f, 1.0f, deepDvcSaturationBoost);
            streamlineWatermark = parseBool(p.getProperty("streamlineWatermark"), streamlineWatermark);
            xessNetworkModel = clampInt(p.getProperty("xessNetworkModel"), 0, 5, xessNetworkModel);
            xessResponsiveMaskMax = clampFloat(p.getProperty("xessResponsiveMaskMax"), 0.10f, 1.0f, xessResponsiveMaskMax);

            postPresetMode = clampInt(p.getProperty("postPresetMode"), 0, 11, postPresetMode);
            postRetroStrength = clampFloat(p.getProperty("postRetroStrength"), 0.0f, 1.0f, postRetroStrength);
            postRetroPixelSize = clampFloat(p.getProperty("postRetroPixelSize"), 1.0f, 16.0f, postRetroPixelSize);
            postRetroColorLevels = clampFloat(p.getProperty("postRetroColorLevels"), 2.0f, 32.0f, postRetroColorLevels);
            postCrtStrength = clampFloat(p.getProperty("postCrtStrength"), 0.0f, 1.0f, postCrtStrength);
            postCrtCurvature = clampFloat(p.getProperty("postCrtCurvature"), 0.0f, 1.0f, postCrtCurvature);
            postCrtScanline = clampFloat(p.getProperty("postCrtScanline"), 0.0f, 1.0f, postCrtScanline);
            postGrayscaleAmount = clampFloat(p.getProperty("postGrayscaleAmount"), 0.0f, 1.0f, postGrayscaleAmount);
            postSepiaAmount = clampFloat(p.getProperty("postSepiaAmount"), 0.0f, 1.0f, postSepiaAmount);
            postHorrorIntensity = clampFloat(p.getProperty("postHorrorIntensity"), 0.0f, 1.0f, postHorrorIntensity);
            postHorrorVignette = clampFloat(p.getProperty("postHorrorVignette"), 0.0f, 1.0f, postHorrorVignette);
            postChromaticAberration = clampFloat(p.getProperty("postChromaticAberration"), 0.0f, 1.0f, postChromaticAberration);
            postFilmGrain = clampFloat(p.getProperty("postFilmGrain"), 0.0f, 1.0f, postFilmGrain);
            postFilmGrainSize = clampFloat(p.getProperty("postFilmGrainSize"), 1.0f, 4.0f, postFilmGrainSize);
            postNightVision = clampFloat(p.getProperty("postNightVision"), 0.0f, 1.0f, postNightVision);
            postNightVisionGain = clampFloat(p.getProperty("postNightVisionGain"), 1.0f, 6.0f, postNightVisionGain);
            postCelOutline = clampFloat(p.getProperty("postCelOutline"), 0.0f, 1.0f, postCelOutline);
            postCelThreshold = clampFloat(p.getProperty("postCelThreshold"), 0.1f, 1.5f, postCelThreshold);
            postVhsGlitch = clampFloat(p.getProperty("postVhsGlitch"), 0.0f, 1.0f, postVhsGlitch);
            postThermalVision = clampFloat(p.getProperty("postThermalVision"), 0.0f, 1.0f, postThermalVision);
            postGameBoyMode = clampFloat(p.getProperty("postGameBoyMode"), 0.0f, 1.0f, postGameBoyMode);
            postDreamGlow = clampFloat(p.getProperty("postDreamGlow"), 0.0f, 1.0f, postDreamGlow);
            postPosterizeLevels = clampFloat(p.getProperty("postPosterizeLevels"), 0.0f, 1.0f, postPosterizeLevels);
            postRadialBlur = clampFloat(p.getProperty("postRadialBlur"), 0.0f, 1.0f, postRadialBlur);
            postLetterboxAmount = clampFloat(p.getProperty("postLetterboxAmount"), 0.0f, 1.0f, postLetterboxAmount);
            postInvertColors = clampFloat(p.getProperty("postInvertColors"), 0.0f, 1.0f, postInvertColors);
            postColorTemp = clampFloat(p.getProperty("postColorTemp"), -1.0f, 1.0f, postColorTemp);
            postSaturation = clampFloat(p.getProperty("postSaturation"), 0.0f, 2.0f, postSaturation);
            postHalftones = clampFloat(p.getProperty("postHalftones"), 0.0f, 1.0f, postHalftones);

            blockOutlineMode = clampInt(p.getProperty("blockOutlineMode"), 0, 2, blockOutlineMode);
            blockOutlineRgbSpeed = clampFloat(p.getProperty("blockOutlineRgbSpeed"), 0.1f, 5.0f, blockOutlineRgbSpeed);
            blockOutlineHex = normalizeHexColor(p.getProperty("blockOutlineHex"), blockOutlineHex);
            blockOutlineAlpha = clampFloat(p.getProperty("blockOutlineAlpha"), 0.10f, 1.0f, blockOutlineAlpha);
            enchantGlintHex = normalizeHexColor(p.getProperty("enchantGlintHex"), enchantGlintHex);
            enchantGlintIntensity = clampFloat(p.getProperty("enchantGlintIntensity"), 0.0f, 2.0f, enchantGlintIntensity);
            enchantGlintResolution = normalizeGlintResolution(clampInt(p.getProperty("enchantGlintResolution"), 512, 2048, enchantGlintResolution));
        } catch (Throwable t) {
            LOGGER.warn("[JZVideoConfig] Failed reading {}: {}", CONFIG_PATH, t.getMessage());
        }
        applyToEngine();
    }

    public synchronized void applyToEngine() {
        // Real device routing: CPU-Weighted (rayTracingDevice == 2) or Fast Rasterization (shaderCategory == 2) cleanly disables HWRT.
        boolean rtActiveByChoice = (shaderCategory == 0) && (rayTracingDevice != 2);
        VulkanContext.getInstance().setUserRayTracingEnabled(rtActiveByChoice);
        net.chiretallyn.jing_zero.world.spatial.EmbreePrepassCoordinator.getInstance().setDeviceMode(rayTracingDevice);

        float profileExposure = switch (shaderType) {
            case 0 -> exposure * 0.90f; // Basic
            case 1 -> exposure; // Klasik
            case 2 -> exposure * 1.10f; // Vibrant
            default -> exposure * 1.05f; // Gerçekçi
        };
        float profileAmbient = switch (shaderType) {
            case 0 -> 0.42f;
            case 1 -> 0.30f;
            case 2 -> 0.34f;
            default -> 0.26f;
        };
        float baseFog = (cloudType == 2) ? 0.0005f : ((shaderType == 3) ? 0.0014f : 0.0010f);
        float fogDensity = Math.max(0.0001f, baseFog * fogMultiplier);

        boolean effectiveGi = giEnabled && (shaderCategory != 2);
        boolean gpuDenoiser = true; // Live gameplay always uses zero-copy GPU SVGF 2.0; denoiserDevice==1 enables Intel OIDN Photo Mode
        var oidn = net.chiretallyn.jing_zero.shader.OidnPhotoDenoiser.getInstance();
        oidn.configure(oidnDeviceType, oidnQualityMode, oidnCleanAux, oidnMaxMemoryMb);
        oidn.setPhotoModeEnabled(denoiserDevice == 1);
        net.chiretallyn.jing_zero.terrain.HybridWorkloadScheduler.getInstance().setComputeMathMode(computeMathDevice);
        net.chiretallyn.jing_zero.terrain.OpenVklAtmosphereEngine.getInstance().setVolumetricDeviceMode(volumetricDevice);

        // Only apply aggressive perfProfile overrides when upscaling is actually enabled at Performans/Ultra Performans (modes 3..4)
        boolean perfProfile = (upscalingType != 5 && (upscalingMode == 3 || upscalingMode == 4));
        boolean ultraPerf = (upscalingType != 5 && upscalingMode == 4);

        float rtRenderScale = switch (upscalingType) {
            case 5 -> 1.0f; // Upscaling Off: always full native 1.0x resolution
            case 0 -> switch (upscalingMode) { // NVIDIA DLSS (Streamline)
                case 0, 2 -> 0.67f; // Kalite / Otomatik
                case 1 -> 0.58f;    // Dengeli
                case 3 -> 0.50f;    // Performans
                case 4 -> 0.35f;    // Ultra Performans
                case 5 -> 0.77f;    // Ultra Kalite
                default -> 1.0f;    // DLAA (Native 1.0x)
            };
            case 1 -> switch (upscalingMode) { // Intel XeSS-SR / XeAA
                case 0, 2 -> 0.67f; // Kalite / Otomatik (1.5x)
                case 1 -> 0.59f;    // Dengeli (1.7x)
                case 3 -> 0.50f;    // Performans (2.0x)
                case 4 -> 0.43f;    // Ultra Performans (2.3x)
                case 5 -> 0.77f;    // Ultra Kalite (1.3x)
                default -> 1.0f;    // XeAA (Native 1.0x)
            };
            default -> switch (upscalingMode) { // NIS / FSR / Yerel Algoritma
                case 0, 5, 6 -> 1.0f; // Kalite / Ultra Kalite / Native
                case 1, 2 -> 0.85f;   // Dengeli / Otomatik
                case 3 -> 0.55f;      // Performans
                default -> 0.45f;     // Ultra Performans
            };
        };

        boolean aiUpscalingActive = isAiUpscalingActive();
        int effectiveBounces = ultraPerf ? 1 : (perfProfile ? Math.min(maxBounces, 1) : maxBounces);
        int effectiveSpp = ultraPerf ? 1 : (perfProfile ? Math.min(samplesPerPixel, 1) : samplesPerPixel);
        // When DLSS / XeSS / DLAA / XeAA is active, automatically disable other SS (RGSS) and AA modes cleanly!
        int effectiveRgss = aiUpscalingActive ? 0 : (perfProfile ? 0 : rgssMode);
        int effectiveDenoiserPasses = ultraPerf ? Math.min(denoiserPasses, 1) : (perfProfile ? Math.min(denoiserPasses, 2) : denoiserPasses);
        int effectiveMaxTrans = ultraPerf ? Math.min(maxTransBounces, 2) : (perfProfile ? Math.min(maxTransBounces, 3) : maxTransBounces);
        boolean effectiveRtSkyIbl = !perfProfile && rtSkyIbl;
        boolean effectiveAntitheticGi = !perfProfile && antitheticGi;
        int effectivePomQuality = ultraPerf ? 0 : (perfProfile ? Math.min(pomQuality, 1) : pomQuality);

        ShaderSystem ss = ShaderSystem.getInstance();
        ss.setDlssConfig(upscalingType == 0, upscalingMode);
        ss.setXessConfig(upscalingType == 1, upscalingMode);
        ss.setStreamlinePostConfig(upscalingType == 2, deepDvcEnabled);
        ss.setShaderCategory(shaderCategory);
        ss.setSoftwareComputePtMode(shaderCategory == 1 || (shaderCategory != 2 && rayTracingDevice == 2));
        ss.applyRenderScale(rtRenderScale);

        // Push live Low Latency (XeLL / Reflex / VK_NV_low_latency2), Streamline extras & XeSS Vulkan tuning
        VulkanContext.getInstance().configureLowLatency(lowLatencyProvider, lowLatencyMode);
        net.chiretallyn.jing_zero.vulkan.VulkanDlssUpscaler.getInstance().configureStreamlineExtras(
                dlssRayReconstruction, dlssFrameGenMode, deepDvcEnabled, deepDvcIntensity, deepDvcSaturationBoost, rcasSharpness);
        net.chiretallyn.jing_zero.vulkan.VulkanXessUpscaler.getInstance().configureAdvanced(
                xessNetworkModel, xessResponsiveMaskMax, exposure);
        ss.applyVideoConfig(
                effectiveBounces,
                effectiveSpp,
                effectiveGi,
                shadowsEnabled,
                profileExposure,
                profileAmbient,
                fogDensity,
                gpuDenoiser,
                rayTracingDevice,
                volumetricDevice,
                computeMathDevice
        );

        // Mutual exclusion: DLSS/XeSS/DLAA/XeAA handle AA & Super-Sampling natively -> auto-disable FMCAA/TAA/FXAA!
        boolean fmcaaOn = !aiUpscalingActive && (aaMode == 4) && !perfProfile;
        boolean taaOn = !aiUpscalingActive && (aaMode == 1 || aaMode == 3 || fmcaaOn || (perfProfile && rtRenderScale < 0.99f));
        boolean fxaaOn = !aiUpscalingActive && (aaMode == 2 || aaMode == 3 || (aaMode == 4 && perfProfile));
        float effectiveVig = vignetteEnabled ? vignetteStrength : 0.0f;
        float effectiveRcas = highResTextureEnhance ? rcasSharpness : (rcasSharpness * 0.25f);
        float effectiveAo = aoStrength;
        float effectiveContrast = contrast;
        // Quality Profile adjustments: 0=Sinematik Ultra, 1=Dengeli Hibrit, 2=Keskin Performans, 3=Standart
        if (qualityImprovementMode == 0) {
            effectiveAo = Math.min(1.5f, aoStrength * 1.08f);
            effectiveContrast = Math.min(1.25f, contrast * 1.03f);
        } else if (qualityImprovementMode == 2) {
            effectiveRcas = Math.min(1.0f, Math.max(effectiveRcas + 0.18f, 0.35f));
        }
        if (rtRenderScale < 0.99f) {
            effectiveRcas = Math.min(1.0f, Math.max(effectiveRcas, 0.30f));
        }
        // NIS / FSR boost slight adaptive sharpness cleanly inside composite
        if (upscalingType == 2 || upscalingType == 3) {
            effectiveRcas = Math.min(1.0f, effectiveRcas + 0.15f);
        }

        ss.applyFilterAndPostConfig(
                taaOn,
                fxaaOn,
                fmcaaOn,
                effectiveRgss,
                pomEnabled,
                liquidType == 0,
                shadowSoftness,
                textureFilterMode,
                mipLodBias,
                effectiveAo,
                effectiveRcas,
                effectiveVig,
                bloomIntensity,
                effectiveContrast
        );

        int volSteps = switch (volumetricShaftsQuality) {
            case 0 -> 0;
            case 1 -> 4;
            case 2 -> 6;
            default -> 8;
        };
        int effectiveVolSteps = ultraPerf ? Math.min(volSteps, 2) : (perfProfile ? Math.min(volSteps, 3) : volSteps);
        ss.applyDynamicShaderPerfConfig(
                effectiveVolSteps,
                pomEnabled ? effectivePomQuality : 0,
                pomHeightDepth,
                baseTextureMipLevel,
                rtSpecReflections,
                effectiveRtSkyIbl,
                perfProfile ? Math.min(anisoGlareMode, 1) : anisoGlareMode,
                effectiveMaxTrans,
                effectiveAntitheticGi,
                effectiveDenoiserPasses,
                autoExposureEnabled,
                autoExposureKey,
                materializeEdgePower,
                normalStrength,
                glassIor,
                endBlackHoleEnabled,
                endBlackHoleSize,
                endBlackHoleCycleSpeed,
                endPulsarEnabled,
                endPulsarSize,
                endPulsarPulseSpeed
        );
        ss.applyCloudAndLiquidConfig(
                cloudType,
                cloudGenus,
                cloudAltitude,
                cloudThickness,
                cloudCoverage,
                cloudDensity,
                cloudClustering,
                cloudScale,
                liquidWaveStrength,
                liquidCausticsStrength,
                liquidFoamStrength,
                liquidWaterClarity
        );
        ss.applyPostEffectsConfig(
                postPresetMode,
                postRetroStrength,
                postRetroPixelSize,
                postRetroColorLevels,
                postCrtStrength,
                postCrtCurvature,
                postCrtScanline,
                postGrayscaleAmount,
                postSepiaAmount,
                postHorrorIntensity,
                postHorrorVignette,
                postChromaticAberration,
                postFilmGrain,
                postFilmGrainSize,
                postNightVision,
                postNightVisionGain,
                postCelOutline,
                postCelThreshold,
                postVhsGlitch,
                postThermalVision,
                postGameBoyMode,
                postDreamGlow,
                postPosterizeLevels,
                postRadialBlur,
                postLetterboxAmount,
                postInvertColors,
                postColorTemp,
                postSaturation,
                postHalftones
        );

        // Drive REAL Vulkan hardware VkSampler parameters (Anisotropy 1x..16x, Nearest/Bilinear/Trilinear, MipBias, Base Mip Resolution)
        int aniso = getAnisotropyMultiplier();
        try {
            if (VulkanContext.getInstance().isInitialized()) {
                net.chiretallyn.jing_zero.vulkan.VulkanGraphicsPipeline.getInstance().reloadShaders(shaderCompileType);
                ss.reloadShaders(shaderCompileType);
            }
        } catch (Throwable ignored) {}
        VulkanPbrMaterialManager.getInstance().updateSamplerSettings(textureFilterMode, aniso, mipLodBias, baseTextureMipLevel);
        VulkanTextureManager.getInstance().updateSamplerSettings(textureFilterMode, aniso, mipLodBias);
        net.chiretallyn.jing_zero.entity.GpuEntityModelCompiler.getInstance().onBaseTextureMipChanged(baseTextureMipLevel);
        ss.applyDhHorizonConfig(dhLodEnabled, dhLodDistanceBlocks, dhVolumetricFlowMode, dhRasterShadingOnly, adaptiveDistanceRasterShading);
        net.chiretallyn.jing_zero.terrain.DistantHorizonsEngine.getInstance()
                .configure(dhLodEnabled, dhLodDevice, dhLodDistanceBlocks, dhLodLevels,
                        dhLodTransitionThreshold, dhLodTextureMode, dhLodGeometryMode, dhVolumetricFlowMode, dhRasterShadingOnly, dhLodResolutionScale, dhLodGenAlgorithm);
    }

    private static int hsbToRgb(float hue, float saturation, float brightness) {
        float h = (hue - (float) Math.floor(hue)) * 6.0f;
        int sector = (int) Math.floor(h);
        float f = h - sector;
        float p = brightness * (1.0f - saturation);
        float q = brightness * (1.0f - saturation * f);
        float t = brightness * (1.0f - saturation * (1.0f - f));
        float r, g, b;
        switch (sector % 6) {
            case 0 -> {
                r = brightness;
                g = t;
                b = p;
            }
            case 1 -> {
                r = q;
                g = brightness;
                b = p;
            }
            case 2 -> {
                r = p;
                g = brightness;
                b = t;
            }
            case 3 -> {
                r = p;
                g = q;
                b = brightness;
            }
            case 4 -> {
                r = t;
                g = p;
                b = brightness;
            }
            default -> {
                r = brightness;
                g = p;
                b = q;
            }
        }
        int ri = Math.max(0, Math.min(255, Math.round(r * 255.0f)));
        int gi = Math.max(0, Math.min(255, Math.round(g * 255.0f)));
        int bi = Math.max(0, Math.min(255, Math.round(b * 255.0f)));
        return (ri << 16) | (gi << 8) | bi;
    }

    public int resolveBlockOutlineRgba() {
        int a = Math.max(0, Math.min(255, Math.round(blockOutlineAlpha * 255.0f)));
        if (blockOutlineMode == 1) {
            float hue = (float) (((System.nanoTime() * 1e-9) * blockOutlineRgbSpeed * 0.25) % 1.0);
            int rgb = hsbToRgb(hue < 0 ? hue + 1.0f : hue, 0.92f, 1.0f);
            return (a << 24) | rgb;
        }
        int rgb = parseHexRgb(blockOutlineHex, 0x00E5FF);
        return (a << 24) | rgb;
    }

    public int resolveEnchantGlintRgb() {
        return parseHexRgb(enchantGlintHex, 0xA84CFF);
    }

    public synchronized void save() {
        applyToEngine();
        Properties p = new Properties();
        p.setProperty("resolutionIndex", Integer.toString(resolutionIndex));
        p.setProperty("exposure", Float.toString(exposure));
        p.setProperty("contrast", Float.toString(contrast));
        p.setProperty("autoExposureEnabled", Boolean.toString(autoExposureEnabled));
        p.setProperty("autoExposureKey", Float.toString(autoExposureKey));

        p.setProperty("dynamicBlockDistance", Integer.toString(dynamicBlockDistance));
        p.setProperty("baseTextureMipLevel", Integer.toString(baseTextureMipLevel));
        p.setProperty("mipLodBias", Float.toString(mipLodBias));
        p.setProperty("fogMultiplier", Float.toString(fogMultiplier));
        p.setProperty("chunkZstdLevel", Integer.toString(chunkZstdLevel));
        p.setProperty("chunkSupercompressionEnabled", Boolean.toString(chunkSupercompressionEnabled));

        p.setProperty("shaderType", Integer.toString(shaderType));
        p.setProperty("shaderCategory", Integer.toString(shaderCategory));
        p.setProperty("shaderCompileType", Integer.toString(shaderCompileType));
        p.setProperty("giEnabled", Boolean.toString(giEnabled));
        p.setProperty("shadowsEnabled", Boolean.toString(shadowsEnabled));
        p.setProperty("shadowSoftness", Integer.toString(shadowSoftness));
        p.setProperty("shadowMapResolution", Integer.toString(shadowMapResolution));
        p.setProperty("pomEnabled", Boolean.toString(pomEnabled));
        p.setProperty("pomQuality", Integer.toString(pomQuality));
        p.setProperty("pomHeightDepth", Float.toString(pomHeightDepth));
        p.setProperty("materializeEdgePower", Float.toString(materializeEdgePower));
        p.setProperty("normalStrength", Float.toString(normalStrength));
        p.setProperty("glassIor", Float.toString(glassIor));
        p.setProperty("aoStrength", Float.toString(aoStrength));
        p.setProperty("maxBounces", Integer.toString(maxBounces));
        p.setProperty("samplesPerPixel", Integer.toString(samplesPerPixel));
        p.setProperty("volumetricShaftsQuality", Integer.toString(volumetricShaftsQuality));
        p.setProperty("rtSpecReflections", Boolean.toString(rtSpecReflections));
        p.setProperty("rtSkyIbl", Boolean.toString(rtSkyIbl));
        p.setProperty("anisoGlareMode", Integer.toString(anisoGlareMode));
        p.setProperty("maxTransBounces", Integer.toString(maxTransBounces));
        p.setProperty("antitheticGi", Boolean.toString(antitheticGi));
        p.setProperty("endBlackHoleEnabled", Boolean.toString(endBlackHoleEnabled));
        p.setProperty("endBlackHoleSize", Float.toString(endBlackHoleSize));
        p.setProperty("endBlackHoleCycleSpeed", Float.toString(endBlackHoleCycleSpeed));
        p.setProperty("endPulsarEnabled", Boolean.toString(endPulsarEnabled));
        p.setProperty("endPulsarSize", Float.toString(endPulsarSize));
        p.setProperty("endPulsarPulseSpeed", Float.toString(endPulsarPulseSpeed));
        p.setProperty("denoiserPasses", Integer.toString(denoiserPasses));
        p.setProperty("cloudType", Integer.toString(cloudType));
        p.setProperty("cloudGenus", Integer.toString(cloudGenus));
        p.setProperty("cloudAltitude", Float.toString(cloudAltitude));
        p.setProperty("cloudThickness", Float.toString(cloudThickness));
        p.setProperty("cloudCoverage", Float.toString(cloudCoverage));
        p.setProperty("cloudDensity", Float.toString(cloudDensity));
        p.setProperty("cloudClustering", Float.toString(cloudClustering));
        p.setProperty("cloudScale", Float.toString(cloudScale));
        p.setProperty("liquidType", Integer.toString(liquidType));
        p.setProperty("liquidWaveStrength", Float.toString(liquidWaveStrength));
        p.setProperty("liquidCausticsStrength", Float.toString(liquidCausticsStrength));
        p.setProperty("liquidFoamStrength", Float.toString(liquidFoamStrength));
        p.setProperty("liquidWaterClarity", Float.toString(liquidWaterClarity));
        p.setProperty("bloomIntensity", Float.toString(bloomIntensity));
        p.setProperty("vignetteEnabled", Boolean.toString(vignetteEnabled));
        p.setProperty("vignetteStrength", Float.toString(vignetteStrength));

        p.setProperty("rayTracingDevice", Integer.toString(rayTracingDevice));
        p.setProperty("volumetricDevice", Integer.toString(volumetricDevice));
        p.setProperty("computeMathDevice", Integer.toString(computeMathDevice));
        p.setProperty("denoiserDevice", Integer.toString(denoiserDevice));
        p.setProperty("oidnDeviceType", Integer.toString(oidnDeviceType));
        p.setProperty("oidnQualityMode", Integer.toString(oidnQualityMode));
        p.setProperty("oidnCleanAux", Boolean.toString(oidnCleanAux));
        p.setProperty("oidnMaxMemoryMb", Integer.toString(oidnMaxMemoryMb));
        p.setProperty("cullingEnabled", Boolean.toString(cullingEnabled));
        p.setProperty("dhLodDevice", Integer.toString(dhLodDevice));
        p.setProperty("dhLodEnabled", Boolean.toString(dhLodEnabled));
        p.setProperty("dhLodRadiusChunks", Integer.toString(dhLodDistanceBlocks / 16));
        p.setProperty("dhLodLevels", Integer.toString(dhLodLevels));
        p.setProperty("dhLodResolutionScale", Integer.toString(dhLodResolutionScale));
        p.setProperty("dhLodGenAlgorithm", Integer.toString(dhLodGenAlgorithm));
        p.setProperty("dhLodTransitionThreshold", Integer.toString(dhLodTransitionThreshold));
        p.setProperty("dhLodDistanceBlocks", Integer.toString(dhLodDistanceBlocks));
        p.setProperty("dhLodTextureMode", Integer.toString(dhLodTextureMode));
        p.setProperty("dhLodGeometryMode", Integer.toString(dhLodGeometryMode));
        p.setProperty("dhVolumetricFlowMode", Integer.toString(dhVolumetricFlowMode));
        p.setProperty("dhRasterShadingOnly", Boolean.toString(dhRasterShadingOnly));
        p.setProperty("adaptiveDistanceRasterShading", Boolean.toString(adaptiveDistanceRasterShading));
        p.setProperty("gpuOmmMode", Integer.toString(gpuOmmMode));
        p.setProperty("gpuSerMode", Integer.toString(gpuSerMode));
        p.setProperty("gpuMeshShaderMode", Integer.toString(gpuMeshShaderMode));

        p.setProperty("aaMode", Integer.toString(aaMode));
        p.setProperty("rgssMode", Integer.toString(rgssMode));
        p.setProperty("anisotropyIndex", Integer.toString(anisotropyIndex));
        p.setProperty("textureFilterMode", Integer.toString(textureFilterMode));
        p.setProperty("rcasSharpness", Float.toString(rcasSharpness));
        p.setProperty("upscalingType", Integer.toString(upscalingType));
        p.setProperty("upscalingMode", Integer.toString(upscalingMode));
        p.setProperty("qualityImprovementMode", Integer.toString(qualityImprovementMode));
        p.setProperty("highResTextureEnhance", Boolean.toString(highResTextureEnhance));

        p.setProperty("lowLatencyMode", Integer.toString(lowLatencyMode));
        p.setProperty("lowLatencyProvider", Integer.toString(lowLatencyProvider));
        p.setProperty("dlssRayReconstruction", Boolean.toString(dlssRayReconstruction));
        p.setProperty("dlssFrameGenMode", Integer.toString(dlssFrameGenMode));
        p.setProperty("deepDvcEnabled", Boolean.toString(deepDvcEnabled));
        p.setProperty("deepDvcIntensity", Float.toString(deepDvcIntensity));
        p.setProperty("deepDvcSaturationBoost", Float.toString(deepDvcSaturationBoost));
        p.setProperty("streamlineWatermark", Boolean.toString(streamlineWatermark));
        p.setProperty("xessNetworkModel", Integer.toString(xessNetworkModel));
        p.setProperty("xessResponsiveMaskMax", Float.toString(xessResponsiveMaskMax));

        p.setProperty("postPresetMode", Integer.toString(postPresetMode));
        p.setProperty("postRetroStrength", Float.toString(postRetroStrength));
        p.setProperty("postRetroPixelSize", Float.toString(postRetroPixelSize));
        p.setProperty("postRetroColorLevels", Float.toString(postRetroColorLevels));
        p.setProperty("postCrtStrength", Float.toString(postCrtStrength));
        p.setProperty("postCrtCurvature", Float.toString(postCrtCurvature));
        p.setProperty("postCrtScanline", Float.toString(postCrtScanline));
        p.setProperty("postGrayscaleAmount", Float.toString(postGrayscaleAmount));
        p.setProperty("postSepiaAmount", Float.toString(postSepiaAmount));
        p.setProperty("postHorrorIntensity", Float.toString(postHorrorIntensity));
        p.setProperty("postHorrorVignette", Float.toString(postHorrorVignette));
        p.setProperty("postChromaticAberration", Float.toString(postChromaticAberration));
        p.setProperty("postFilmGrain", Float.toString(postFilmGrain));
        p.setProperty("postFilmGrainSize", Float.toString(postFilmGrainSize));
        p.setProperty("postNightVision", Float.toString(postNightVision));
        p.setProperty("postNightVisionGain", Float.toString(postNightVisionGain));
        p.setProperty("postCelOutline", Float.toString(postCelOutline));
        p.setProperty("postCelThreshold", Float.toString(postCelThreshold));
        p.setProperty("postVhsGlitch", Float.toString(postVhsGlitch));
        p.setProperty("postThermalVision", Float.toString(postThermalVision));
        p.setProperty("postGameBoyMode", Float.toString(postGameBoyMode));
        p.setProperty("postDreamGlow", Float.toString(postDreamGlow));
        p.setProperty("postPosterizeLevels", Float.toString(postPosterizeLevels));
        p.setProperty("postRadialBlur", Float.toString(postRadialBlur));
        p.setProperty("postLetterboxAmount", Float.toString(postLetterboxAmount));
        p.setProperty("postInvertColors", Float.toString(postInvertColors));
        p.setProperty("postColorTemp", Float.toString(postColorTemp));
        p.setProperty("postSaturation", Float.toString(postSaturation));
        p.setProperty("postHalftones", Float.toString(postHalftones));

        p.setProperty("blockOutlineMode", Integer.toString(blockOutlineMode));
        p.setProperty("blockOutlineRgbSpeed", Float.toString(blockOutlineRgbSpeed));
        p.setProperty("blockOutlineHex", normalizeHexColor(blockOutlineHex, "#00E5FF"));
        p.setProperty("blockOutlineAlpha", Float.toString(blockOutlineAlpha));
        p.setProperty("enchantGlintHex", normalizeHexColor(enchantGlintHex, "#A84CFF"));
        p.setProperty("enchantGlintIntensity", Float.toString(enchantGlintIntensity));
        p.setProperty("enchantGlintResolution", Integer.toString(normalizeGlintResolution(enchantGlintResolution)));
        p.setProperty("genericButtonTheme", Integer.toString(genericButtonTheme));

        try {
            JZUnifiedXmlConfig.writeSection("video", JZUnifiedXmlConfig.fromProperties(p));
        } catch (Throwable t) {
            LOGGER.warn("[JZVideoConfig] Failed saving <video> in {}: {}", JZUnifiedXmlConfig.getConfigPath(), t.getMessage());
        }
    }

    public int resolveEnchantGlintResolution() {
        return normalizeGlintResolution(enchantGlintResolution);
    }

    /**
     * Resolves the Hardware Meshlet Sun/Moon Shadow Map resolution in texels ({@code 1024..8192}).
     */
    public int resolveShadowMapResolution() {
        int idx = Math.max(0, Math.min(3, shadowMapResolution));
        return 1024 << idx;
    }
}
