package net.chiretallyn.jing_zero.ui.video;

import net.chiretallyn.embree.EmbreeLoader;
import net.chiretallyn.jing_zero.ui.upqual2d.SkiaOmniUpqualifier;
import net.chiretallyn.jing_zero.vulkan.VulkanContext;
import net.chiretallyn.oidn.OidnLoader;
import net.chiretallyn.vkl.VklLoader;
import net.minecraft.client.Options;
import net.minecraft.client.ParticleStatus;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * JingZero Pure GPU Skia Video Settings Screen.
 * <p>
 * Renders 100% of its panels, rounded vector controls, soft elevation shadows,
 * separators, description box gradients, and LCD subpixel typography directly via
 * {@link SkiaOmniUpqualifier} ({@code SkiaCanvas}), wired live to {@link JZVideoConfig}.
 */
public class JZVideoSettingsScreen extends Screen {

    private static final String[] CATEGORIES = {
            "Genel & Çözünürlük",
            "İşleme & Performans",
            "Grafik & Dünya",
            "Hibrit Aygıt & API",
            "Kalite, Süzme & AA"
    };

    private static final String[] ACTION_LABELS = {
            "Kaydet", "Kaydet & Çık", "Geri Al", "Çık"
    };

    private static final String DEFAULT_DESCRIPTION =
            "Açıklama görmek için herhangi bir ayarın üzerine gelin.";

    private final Screen parent;
    private final Options options;
    private final JZVideoConfig cfg = JZVideoConfig.getInstance();

    private int activeCategory = 0;
    private int scrollOffset = 0;
    private int maxScroll = 0;
    private String currentDescription = DEFAULT_DESCRIPTION;

    private final List<AbstractWidget> rightWidgets = new ArrayList<>();
    private final List<Integer> rightWidgetBaseY = new ArrayList<>();
    private final List<CyberDropdownWidget> openDropdowns = new ArrayList<>();

    public JZVideoSettingsScreen(Screen parent, Options options) {
        super(Component.literal("Görüntü Ayarları"));
        this.parent = parent;
        this.options = options;
    }

    @Override
    protected void init() {
        super.init();
        rebuildUI();
    }

    private void rebuildUI() {
        clearWidgets();
        rightWidgets.clear();
        rightWidgetBaseY.clear();
        openDropdowns.clear();
        scrollOffset = 0;

        int leftWidth = computeLeftPanelWidth();
        int btnPad = 8;
        int btnH = 18;
        int btnW = (leftWidth - (btnPad * 3)) / 2;
        int btnY1 = this.height - (btnH * 2) - 14;
        int btnY2 = this.height - btnH - 8;

        addRenderableWidget(new HitboxButton(btnPad, btnY1, btnW, btnH, "Kaydet", btn -> {
            cfg.save();
            options.save();
            this.currentDescription = "Tüm video ve hibrit aygıt ayarları diske kaydedildi ve canlı olarak uygulandı.";
        }));
        addRenderableWidget(new HitboxButton(btnPad * 2 + btnW, btnY1, btnW, btnH, "Kaydet & Çık", btn -> {
            cfg.save();
            options.save();
            if (minecraft != null) minecraft.setScreen(parent);
        }));
        addRenderableWidget(new HitboxButton(btnPad, btnY2, btnW, btnH, "Geri Al", btn -> {
            cfg.load();
            options.load();
            rebuildUI();
        }));
        addRenderableWidget(new HitboxButton(btnPad * 2 + btnW, btnY2, btnW, btnH, "Çık", btn -> {
            if (minecraft != null) minecraft.setScreen(parent);
        }));

        int catStartY = 44;
        int catH = 20;
        int catGap = 3;
        for (int i = 0; i < CATEGORIES.length; i++) {
            final int catIdx = i;
            addRenderableWidget(new HitboxButton(
                    btnPad,
                    catStartY + (i * (catH + catGap)),
                    leftWidth - (btnPad * 2),
                    catH,
                    CATEGORIES[i],
                    btn -> {
                        this.activeCategory = catIdx;
                        rebuildUI();
                    }
            ));
        }

        int contentLeft = leftWidth + 24;
        int contentWidth = Math.max(120, (this.width - leftWidth) - 48);
        int rowStartY = 48;
        int rowH = 24;
        int row = 0;
        Consumer<String> hoverSetter = desc -> this.currentDescription = desc;

        if (activeCategory == 0) {
            registerRightWidget(new CyberDropdownWidget(
                    contentLeft, rowStartY + (row++ * rowH), contentWidth, 20,
                    "Ekran Çözünürlüğü",
                    List.of("1920x1080 (16:9)", "2560x1440 (2K)", "3840x2160 (4K)", "Geçerli Pencere"),
                    cfg.resolutionIndex,
                    idx -> { cfg.resolutionIndex = idx; cfg.applyToEngine(); },
                    "Tam ekran veya pencereli modda oyunun işleneceği hedef çözünürlüğü belirler.",
                    hoverSetter
            ));

            int curGui = Math.max(0, Math.min(4, options.guiScale().get()));
            registerRightWidget(new CyberDropdownWidget(
                    contentLeft, rowStartY + (row++ * rowH), contentWidth, 20,
                    "GUI Ölçeği",
                    List.of("Otomatik", "1x", "2x", "3x", "4x"),
                    curGui,
                    idx -> {
                        options.guiScale().set(idx);
                        if (minecraft != null) minecraft.resizeDisplay();
                    },
                    "Skia 2D vektör arayüzü ve yazıların mantıksal ölçek katsayısını ayarlar.",
                    hoverSetter
            ));

            registerRightWidget(new CyberSwitchWidget(
                    contentLeft, rowStartY + (row++ * rowH), contentWidth, 20,
                    Component.literal("Dikey Eşitleme (V-Sync)"),
                    options.enableVsync().get(),
                    val -> {
                        options.enableVsync().set(val);
                        if (minecraft != null && minecraft.getWindow() != null) {
                            minecraft.getWindow().updateVsync(val);
                        }
                    },
                    "Vulkan swapchain kare sunumunu monitör yenileme hızıyla senkronize eder.",
                    hoverSetter
            ));

            int curFps = options.framerateLimit().get();
            double fpsNorm = curFps >= 260 ? 1.0 : (curFps - 10.0) / 250.0;
            registerRightWidget(new CyberSliderWidget(
                    contentLeft, rowStartY + (row++ * rowH), contentWidth, 20,
                    "Azami Kare Hızı (FPS)",
                    fpsNorm,
                    v -> {
                        int f = (int) Math.round(10 + v * 250);
                        return f >= 260 ? "Sınırsız" : f + " FPS";
                    },
                    v -> {
                        int f = (int) Math.round(10 + v * 250);
                        options.framerateLimit().set(f >= 260 ? 260 : f);
                    },
                    "Azami FPS sınırını belirleyerek GPU/CPU güç ve sıcaklık dengesini yönetir.",
                    hoverSetter
            ));

            double curFov = (options.fov().get() - 30.0) / 80.0;
            registerRightWidget(new CyberSliderWidget(
                    contentLeft, rowStartY + (row++ * rowH), contentWidth, 20,
                    "Görüş Alanı (FOV)",
                    curFov,
                    v -> {
                        int fovVal = (int) Math.round(30 + v * 80);
                        return fovVal == 110 ? "Quake Pro" : fovVal + "°";
                    },
                    v -> options.fov().set((int) Math.round(30 + v * 80)),
                    "Kameranın yatay görüş açısı genişliğini belirler.",
                    hoverSetter
            ));

            registerRightWidget(new CyberSliderWidget(
                    contentLeft, rowStartY + (row++ * rowH), contentWidth, 20,
                    "Parlaklık / Gamma",
                    options.gamma().get(),
                    v -> {
                        int p = (int) Math.round(v * 100);
                        return p <= 0 ? "Karamsar (%0)" : (p >= 100 ? "Parlak (%100)" : "%" + p);
                    },
                    options.gamma()::set,
                    "Karanlık mağaralar ve gece aydınlatmasının temel görünürlük eğrisini ayarlar.",
                    hoverSetter
            ));

            double expNorm = (cfg.exposure - 0.4) / 1.6;
            registerRightWidget(new CyberSliderWidget(
                    contentLeft, rowStartY + (row++ * rowH), contentWidth, 20,
                    "HDR Pozlama (Exposure)",
                    expNorm,
                    v -> String.format("%.2fx", 0.4 + v * 1.6),
                    v -> {
                        cfg.exposure = (float) (0.4 + v * 1.6);
                        cfg.applyToEngine();
                    },
                    "Vulkan HWRT HDR görüntü hattının canlı pozlama çarpanını ayarlar.",
                    hoverSetter
            ));

            double contrastNorm = (cfg.contrast - 0.80) / 0.45;
            registerRightWidget(new CyberSliderWidget(
                    contentLeft, rowStartY + (row++ * rowH), contentWidth, 20,
                    "Kontrast (Ton Eğrisi)",
                    contrastNorm,
                    v -> "%" + ((int) Math.round((0.80 + v * 0.45) * 100.0)),
                    v -> {
                        cfg.contrast = (float) (0.80 + v * 0.45);
                        cfg.applyToEngine();
                    },
                    "ACES AP1 çıktı eğrisinin canlı kontrast çarpanını belirler.",
                    hoverSetter
            ));

        } else if (activeCategory == 1) {
            int curDist = options.renderDistance().get();
            registerRightWidget(new CyberSliderWidget(
                    contentLeft, rowStartY + (row++ * rowH), contentWidth, 20,
                    "Arazi Oluşturma Mesafesi",
                    (curDist - 2.0) / 30.0,
                    v -> ((int) Math.round(2 + v * 30)) + " Chunk",
                    v -> options.renderDistance().set((int) Math.round(2 + v * 30)),
                    "Kameranın etrafında çizilen ve TLAS'a aktarılan azami arazi chunk yarıçapı.",
                    hoverSetter
            ));

            int curSim = options.simulationDistance().get();
            registerRightWidget(new CyberSliderWidget(
                    contentLeft, rowStartY + (row++ * rowH), contentWidth, 20,
                    "Fizik ve Mantık Mesafesi",
                    (curSim - 5.0) / 27.0,
                    v -> ((int) Math.round(5 + v * 27)) + " Chunk",
                    v -> options.simulationDistance().set((int) Math.round(5 + v * 27)),
                    "Varlık yapay zekası, bitki büyümesi ve blok güncellemelerinin aktif işlendiği mesafe.",
                    hoverSetter
            ));

            registerRightWidget(new CyberSliderWidget(
                    contentLeft, rowStartY + (row++ * rowH), contentWidth, 20,
                    "Varlık İşleme Mesafesi",
                    (options.entityDistanceScaling().get() - 0.5) / 4.5,
                    v -> "%" + ((int) Math.round((0.5 + v * 4.5) * 100)),
                    v -> options.entityDistanceScaling().set(0.5 + v * 4.5),
                    "Canlıların ve eşyaların görünürlük mesafe çarpanı.",
                    hoverSetter
            ));

            registerRightWidget(new CyberSliderWidget(
                    contentLeft, rowStartY + (row++ * rowH), contentWidth, 20,
                    "Dinamik Blok Mesafesi",
                    (cfg.dynamicBlockDistance - 2.0) / 30.0,
                    v -> ((int) Math.round(2 + v * 30)) + " Chunk",
                    v -> {
                        cfg.dynamicBlockDistance = (int) Math.round(2 + v * 30);
                        cfg.applyToEngine();
                    },
                    "Sandık, fırın ve tabelaların azami işlenme mesafesi.",
                    hoverSetter
            ));

            int curMip = options.mipmapLevels().get();
            registerRightWidget(new CyberSliderWidget(
                    contentLeft, rowStartY + (row++ * rowH), contentWidth, 20,
                    "Azami Mipmap Seviyesi",
                    curMip / 4.0,
                    v -> "Seviye " + ((int) Math.round(v * 4)),
                    v -> options.mipmapLevels().set((int) Math.round(v * 4)),
                    "4K PBR KTX2 dokularda Ray Cone LOD filtreleme ve moiré azaltma düzeyi.",
                    hoverSetter
            ));

            double biasNorm = (cfg.mipLodBias + 1.0) / 2.0;
            registerRightWidget(new CyberSliderWidget(
                    contentLeft, rowStartY + (row++ * rowH), contentWidth, 20,
                    "Doku LOD Sapması (Mip Bias)",
                    biasNorm,
                    v -> {
                        float b = Math.round((-1.0f + v.floatValue() * 2.0f) * 4.0f) / 4.0f;
                        return String.format("%+.2f", b);
                    },
                    v -> {
                        cfg.mipLodBias = Math.round((-1.0f + v.floatValue() * 2.0f) * 4.0f) / 4.0f;
                        cfg.applyToEngine();
                    },
                    "Vulkan VkSampler ve HWRT Ray-Cone doku netlik/yumuşaklık sapması (-1.00 = ekstra keskin).",
                    hoverSetter
            ));

            registerRightWidget(new CyberSliderWidget(
                    contentLeft, rowStartY + (row++ * rowH), contentWidth, 20,
                    "Hacimsel Sis Yoğunluğu",
                    cfg.fogMultiplier / 2.0,
                    v -> "%" + ((int) Math.round((v * 2.0) * 100.0)),
                    v -> {
                        cfg.fogMultiplier = (float) (v * 2.0);
                        cfg.applyToEngine();
                    },
                    "Atmosferik görüş perspektifi, vadi sisi ve Mie güneş saçılması yoğunluğunu kontrol eder.",
                    hoverSetter
            ));

            int curBiome = options.biomeBlendRadius().get();
            registerRightWidget(new CyberSliderWidget(
                    contentLeft, rowStartY + (row++ * rowH), contentWidth, 20,
                    "Biyom Karışımı (Renk Geçişi)",
                    curBiome / 7.0,
                    v -> {
                        int r = (int) Math.round(v * 7.0);
                        int side = r * 2 + 1;
                        return r == 0 ? "Kapalı" : (side + "x" + side);
                    },
                    v -> options.biomeBlendRadius().set((int) Math.round(v * 7.0)),
                    "Çimen, yaprak ve su renklerinin biyom sınırlarındaki yumuşak geçiş yarıçapı.",
                    hoverSetter
            ));

            ParticleStatus curPart = options.particles().get();
            int partIdx = curPart == ParticleStatus.ALL ? 0 : (curPart == ParticleStatus.DECREASED ? 1 : 2);
            registerRightWidget(new CyberDropdownWidget(
                    contentLeft, rowStartY + (row++ * rowH), contentWidth, 20,
                    "Partikülleri İşle",
                    List.of("Tümü", "Azaltılmış", "Asgari"),
                    partIdx,
                    idx -> options.particles().set(idx == 0 ? ParticleStatus.ALL : (idx == 1 ? ParticleStatus.DECREASED : ParticleStatus.MINIMAL)),
                    "Duman, patlama ve ortam partiküllerinin yoğunluğunu belirler.",
                    hoverSetter
            ));

        } else if (activeCategory == 2) {
            registerRightWidget(new CyberDropdownWidget(
                    contentLeft, rowStartY + (row++ * rowH), contentWidth, 20,
                    "Shader Tipi",
                    List.of("Basic", "Klasik", "Vibrant", "Gerçekçi"),
                    cfg.shaderType,
                    idx -> { cfg.shaderType = idx; cfg.applyToEngine(); },
                    "Canlı atmosferik pozlama, kontrast ve ortam ışığı profilini seçer.",
                    hoverSetter
            ));

            registerRightWidget(new CyberDropdownWidget(
                    contentLeft, rowStartY + (row++ * rowH), contentWidth, 20,
                    "Shader Türü",
                    List.of("Donanımsal Işın İzleme", "Yazılımsal Yol İzleme", "Rasterizasyon"),
                    cfg.shaderCategory,
                    idx -> { cfg.shaderCategory = idx; cfg.applyToEngine(); },
                    "Vulkan 1.4 Donanımsal RT pipeline veya Standart Rasterizasyon arasında geçiş yapar.",
                    hoverSetter
            ));

            registerRightWidget(new CyberSwitchWidget(
                    contentLeft, rowStartY + (row++ * rowH), contentWidth, 20,
                    Component.literal("Küresel Aydınlatma (GI)"),
                    cfg.giEnabled,
                    val -> { cfg.giEnabled = val; cfg.applyToEngine(); },
                    "Çok sıçramalı yol izlemeli dolaylı ışık ve mağara sıçramalarını açar/kapatır.",
                    hoverSetter
            ));

            registerRightWidget(new CyberSwitchWidget(
                    contentLeft, rowStartY + (row++ * rowH), contentWidth, 20,
                    Component.literal("Ray-Traced Gölgeler"),
                    cfg.shadowsEnabled,
                    val -> { cfg.shadowsEnabled = val; cfg.applyToEngine(); },
                    "Güneş, ay ve renkli vitray kostik RT gölge ışınlarını açar/kapatır.",
                    hoverSetter
            ));

            registerRightWidget(new CyberDropdownWidget(
                    contentLeft, rowStartY + (row++ * rowH), contentWidth, 20,
                    "Gölge Yarım Gölgesi (Penumbra)",
                    List.of("Keskin (0.0°)", "Yumuşak (0.5°)", "Geniş Sinematik (1.5°)"),
                    cfg.shadowSoftness,
                    idx -> { cfg.shadowSoftness = idx; cfg.applyToEngine(); },
                    "Güneş gölge kenarlarının fiziksel koni yarıçapı yumuşaklığını ayarlar.",
                    hoverSetter
            ));

            registerRightWidget(new CyberSwitchWidget(
                    contentLeft, rowStartY + (row++ * rowH), contentWidth, 20,
                    Component.literal("Parallax Occlusion Mapping (POM)"),
                    cfg.pomEnabled,
                    val -> { cfg.pomEnabled = val; cfg.applyToEngine(); },
                    "RHGSBM yükseklik haritası ile blok yüzeylerinde 3B derinlik kabartması uygular.",
                    hoverSetter
            ));

            registerRightWidget(new CyberSliderWidget(
                    contentLeft, rowStartY + (row++ * rowH), contentWidth, 20,
                    "Ortam Kapatma Gücü (AO)",
                    cfg.aoStrength / 1.5,
                    v -> "%" + ((int) Math.round((v * 1.5) * 100.0)),
                    v -> {
                        cfg.aoStrength = (float) (v * 1.5);
                        cfg.applyToEngine();
                    },
                    "Blok derzleri ve kuytularındaki mikro ortam gölgeleme derinliğini ayarlar.",
                    hoverSetter
            ));

            registerRightWidget(new CyberSliderWidget(
                    contentLeft, rowStartY + (row++ * rowH), contentWidth, 20,
                    "Işın Sıçrama Sayısı",
                    (cfg.maxBounces - 1.0) / 3.0,
                    v -> ((int) Math.round(1 + v * 3)) + " Bounce",
                    v -> {
                        cfg.maxBounces = (int) Math.round(1 + v * 3);
                        cfg.applyToEngine();
                    },
                    "GI ve cam/su yansımalarında azami ışın sıçrama derinliğini belirler (1-4).",
                    hoverSetter
            ));

            registerRightWidget(new CyberSliderWidget(
                    contentLeft, rowStartY + (row++ * rowH), contentWidth, 20,
                    "Piksel Başına Işın (SPP)",
                    (cfg.samplesPerPixel - 1.0) / 3.0,
                    v -> ((int) Math.round(1 + v * 3)) + " SPP",
                    v -> {
                        cfg.samplesPerPixel = (int) Math.round(1 + v * 3);
                        cfg.applyToEngine();
                    },
                    "Kare başına piksel ışın örneklemesini ayarlar (Yüksek = daha temiz GI, daha düşük FPS).",
                    hoverSetter
            ));

            registerRightWidget(new CyberDropdownWidget(
                    contentLeft, rowStartY + (row++ * rowH), contentWidth, 20,
                    "Bulut Tipi",
                    List.of("Gerçekçi", "Voxel", "Kapalı"),
                    cfg.cloudType,
                    idx -> { cfg.cloudType = idx; cfg.applyToEngine(); },
                    "Gökyüzü ve atmosferik sis yoğunluk profilini ayarlar.",
                    hoverSetter
            ));

            registerRightWidget(new CyberDropdownWidget(
                    contentLeft, rowStartY + (row++ * rowH), contentWidth, 20,
                    "Sıvı Tipi",
                    List.of("Gerçekçi Dalga (Beer-Lambert)", "Voxel Klasik"),
                    cfg.liquidType,
                    idx -> { cfg.liquidType = idx; cfg.applyToEngine(); },
                    "Su kırılması, çoklu oktav dalga mikro-dalgaları, kostikler ve Fresnel yansıma modelini seçer.",
                    hoverSetter
            ));

            registerRightWidget(new CyberSliderWidget(
                    contentLeft, rowStartY + (row++ * rowH), contentWidth, 20,
                    "HDR Bloom Parıltı Şiddeti",
                    cfg.bloomIntensity / 1.5,
                    v -> "%" + ((int) Math.round((v * 1.5) * 100.0)),
                    v -> {
                        cfg.bloomIntensity = (float) (v * 1.5);
                        cfg.applyToEngine();
                    },
                    "Güneş, lav ve parlak specular vurguların etrafındaki HDR ışık halesini kontrol eder.",
                    hoverSetter
            ));

            registerRightWidget(new CyberSwitchWidget(
                    contentLeft, rowStartY + (row++ * rowH), contentWidth, 20,
                    Component.literal("Vinyet"),
                    cfg.vignetteEnabled,
                    val -> { cfg.vignetteEnabled = val; cfg.applyToEngine(); },
                    "Ekran kenarlarındaki atmosferik optik karartma efektini açıp kapatır.",
                    hoverSetter
            ));

            registerRightWidget(new CyberSliderWidget(
                    contentLeft, rowStartY + (row++ * rowH), contentWidth, 20,
                    "Vinyet Karartma Şiddeti",
                    (cfg.vignetteStrength - 0.01) / 0.34,
                    v -> "%" + ((int) Math.round((0.01 + v * 0.34) * 100.0)),
                    v -> {
                        cfg.vignetteStrength = (float) (0.01 + v * 0.34);
                        cfg.applyToEngine();
                    },
                    "Vinyet açıkken ekran köşelerine uygulanan optik düşüm şiddetini belirler.",
                    hoverSetter
            ));

        } else if (activeCategory == 3) {
            boolean hwrtReady = VulkanContext.getInstance().isHardwareRayTracingSupported();
            boolean embreeReady = EmbreeLoader.isLoaded();
            boolean vklReady = VklLoader.isLoaded();
            boolean oidnReady = OidnLoader.isLoaded();

            registerRightWidget(new CyberDropdownWidget(
                    contentLeft, rowStartY + (row++ * rowH), contentWidth, 20,
                    "Işın İzleme Aygıtı",
                    List.of("GPU (Vulkan HWRT)", "Hibrit (GPU + Embree 4)", "CPU Fallback (Embree 4)"),
                    cfg.rayTracingDevice,
                    idx -> { cfg.rayTracingDevice = idx; cfg.applyToEngine(); },
                    "Vulkan HWRT (" + (hwrtReady ? "Aktif" : "Yok") + ") / Embree 4 (" + (embreeReady ? "Hazır" : "Yok") + ") yönlendirme seçicisi.",
                    hoverSetter
            ));

            registerRightWidget(new CyberDropdownWidget(
                    contentLeft, rowStartY + (row++ * rowH), contentWidth, 20,
                    "Hacimsel Öğeler (Volumetrik)",
                    List.of("GPU (Vulkan Shader)", "Hibrit (GPU + Open VKL)", "CPU (Open VKL + TBB)"),
                    cfg.volumetricDevice,
                    idx -> { cfg.volumetricDevice = idx; cfg.applyToEngine(); },
                    "Sis ve bulut yoğunluğu için Vulkan GPU / Open VKL (" + (vklReady ? "Hazır" : "Yok") + ") seçicisi.",
                    hoverSetter
            ));

            registerRightWidget(new CyberDropdownWidget(
                    contentLeft, rowStartY + (row++ * rowH), contentWidth, 20,
                    "Matematik & Hesaplama",
                    List.of("Otomatik Hibrit (MKL+Vulkan)", "CPU (oneMKL + TBB)", "GPU (Vulkan Compute)"),
                    cfg.computeMathDevice,
                    idx -> { cfg.computeMathDevice = idx; cfg.applyToEngine(); },
                    "Matris ve fizik hesaplamaları için oneMKL / Vulkan Compute iş dağılımı.",
                    hoverSetter
            ));

            registerRightWidget(new CyberDropdownWidget(
                    contentLeft, rowStartY + (row++ * rowH), contentWidth, 20,
                    "Gürültü Giderme (Denoiser)",
                    List.of("GPU (SVGF 2.0 Compute)", "Kalite Modu (Intel OIDN)"),
                    cfg.denoiserDevice,
                    idx -> { cfg.denoiserDevice = idx; cfg.applyToEngine(); },
                    "Gerçek zamanlı SVGF 2.0 ile Intel OIDN (" + (oidnReady ? "Hazır" : "Yok") + ") geçiş seçicisi.",
                    hoverSetter
            ));

            registerRightWidget(new CyberDropdownWidget(
                    contentLeft, rowStartY + (row++ * rowH), contentWidth, 20,
                    "Shader Derleme Modu",
                    List.of("Sabit SPIR-V Binary Yükle", "Yerinde JIT Derleme"),
                    cfg.shaderCompileType,
                    idx -> { cfg.shaderCompileType = idx; cfg.applyToEngine(); },
                    "Önceden derlenmiş Vulkan 1.4 SPIR-V modülleri ile dinamik shader derleme tercihini belirler.",
                    hoverSetter
            ));

        } else if (activeCategory == 4) {
            registerRightWidget(new CyberDropdownWidget(
                    contentLeft, rowStartY + (row++ * rowH), contentWidth, 20,
                    "Anti-Aliasing (Kenar Yumuşatma)",
                    List.of("Kapalı", "TAA (Halton R2)", "FXAA (Kenar Yumuşatma)", "TAA + FXAA", "JZ-HyperAA (6-Katmanlı)"),
                    cfg.aaMode,
                    idx -> { cfg.aaMode = idx; cfg.applyToEngine(); },
                    "Kenar kırılmalarını giderir; JZ-HyperAA 6 katmanlı adaptif hibrit yumuşatma uygular.",
                    hoverSetter
            ));

            registerRightWidget(new CyberDropdownWidget(
                    contentLeft, rowStartY + (row++ * rowH), contentWidth, 20,
                    "RGSS (Döndürülmüş Izgara SSAA)",
                    List.of("Kapalı (1x)", "RGSS 2x Süper Örnekleme", "RGSS 4x Süper Örnekleme"),
                    cfg.rgssMode,
                    idx -> { cfg.rgssMode = idx; cfg.applyToEngine(); },
                    "Döndürülmüş alt-piksel ışın örneklemesiyle çit ve yaprak merdivenlenmesini azaltır.",
                    hoverSetter
            ));

            registerRightWidget(new CyberDropdownWidget(
                    contentLeft, rowStartY + (row++ * rowH), contentWidth, 20,
                    "Eşyönsüz Süzme (Anizotropik)",
                    List.of("Kapalı (1x)", "2x Anizotropik", "4x Anizotropik", "8x Anizotropik", "16x Anizotropik"),
                    cfg.anisotropyIndex,
                    idx -> { cfg.anisotropyIndex = idx; cfg.applyToEngine(); },
                    "Eğik açılı zemin ve blok dokularının uzaktaki keskinliğini korur.",
                    hoverSetter
            ));

            registerRightWidget(new CyberDropdownWidget(
                    contentLeft, rowStartY + (row++ * rowH), contentWidth, 20,
                    "Doku Süzme Modu",
                    List.of("En Yakın (Piksel)", "Bilinear", "Trilinear (Mip Blend)"),
                    cfg.textureFilterMode,
                    idx -> { cfg.textureFilterMode = idx; cfg.applyToEngine(); },
                    "Dokular arası piksel ve mipmap geçiş yumuşatma yöntemini seçer.",
                    hoverSetter
            ));

            registerRightWidget(new CyberSliderWidget(
                    contentLeft, rowStartY + (row++ * rowH), contentWidth, 20,
                    "RCAS Adaptif Keskinleştirme",
                    cfg.rcasSharpness,
                    v -> "%" + ((int) Math.round(v * 100.0)),
                    v -> {
                        cfg.rcasSharpness = v.floatValue();
                        cfg.applyToEngine();
                    },
                    "Hale oluşturmadan mikro detayları belirginleştiren RCAS keskinleştirme seviyesi.",
                    hoverSetter
            ));

            registerRightWidget(new CyberDropdownWidget(
                    contentLeft, rowStartY + (row++ * rowH), contentWidth, 20,
                    "Yeniden İşleme Tipi",
                    List.of("DLSS (Beklemede)", "XeSS (Beklemede)", "NIS", "FSR", "Yerel Algoritma", "Kapalı"),
                    cfg.upscalingType,
                    idx -> { cfg.upscalingType = idx; cfg.applyToEngine(); },
                    "Süper çözünürlük ölçekleme algoritmasını seçer.",
                    hoverSetter
            ));

            registerRightWidget(new CyberDropdownWidget(
                    contentLeft, rowStartY + (row++ * rowH), contentWidth, 20,
                    "Yeniden İşleme Modu",
                    List.of("Kalite", "Dengeli", "Otomatik", "Performans", "Ultra Performans"),
                    cfg.upscalingMode,
                    idx -> { cfg.upscalingMode = idx; cfg.applyToEngine(); },
                    "Ölçekleme kalitesi ile FPS arasındaki hedef dengeyi ayarlar.",
                    hoverSetter
            ));

            registerRightWidget(new CyberDropdownWidget(
                    contentLeft, rowStartY + (row++ * rowH), contentWidth, 20,
                    "Kalite Profili",
                    List.of("Sinematik Ultra", "Dengeli Hibrit", "Keskin Performans", "Standart"),
                    cfg.qualityImprovementMode,
                    idx -> { cfg.qualityImprovementMode = idx; cfg.applyToEngine(); },
                    "Skia 2D ve HDR ton eğrisi için genel netlik/kalite profilini seçer.",
                    hoverSetter
            ));

            registerRightWidget(new CyberSwitchWidget(
                    contentLeft, rowStartY + (row++ * rowH), contentWidth, 20,
                    Component.literal("Yüksek Çöz. Doku İyileştirme"),
                    cfg.highResTextureEnhance,
                    val -> { cfg.highResTextureEnhance = val; cfg.applyToEngine(); },
                    "Yüksek çözünürlüklü dokularda kenar korumalı keskinleştirmeyi açar.",
                    hoverSetter
            ));
        }

        int totalRowsH = row * rowH;
        int visibleRowsH = Math.max(24, (this.height - 16) - rowStartY);
        this.maxScroll = Math.max(0, totalRowsH - visibleRowsH);
        updateScrolledWidgetPositions();
    }

    private void updateScrolledWidgetPositions() {
        int viewTop = 44;
        int viewBot = this.height - 10;
        for (int i = 0; i < rightWidgets.size(); i++) {
            AbstractWidget w = rightWidgets.get(i);
            int targetY = rightWidgetBaseY.get(i) - scrollOffset;
            w.setY(targetY);
            boolean inside = (targetY >= viewTop - 2) && (targetY + w.getHeight() <= viewBot + 2);
            w.visible = inside;
            w.active = inside;
        }
    }

    private int computeLeftPanelWidth() {
        return Math.max(152, (int) (this.width / 4.5f));
    }

    private void registerRightWidget(AbstractWidget widget) {
        addRenderableWidget(widget);
        rightWidgets.add(widget);
        rightWidgetBaseY.add(widget.getY());
        if (widget instanceof CyberDropdownWidget cdw) {
            openDropdowns.add(cdw);
        }
    }

    @Override
    public void render(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
        int leftWidth = computeLeftPanelWidth();
        int rightLeft = leftWidth;
        int rightWidth = this.width - leftWidth;

        SkiaOmniUpqualifier skia = SkiaOmniUpqualifier.getInstance();
        if (skia.isVectorUiReady()) {
            // 1. RIGHT PANEL BACKGROUND (Rich Layered Dark Diamond Blue Palette)
            skia.drawVectorRect(rightLeft, 0, rightWidth, this.height, JZVideoPalette.PALETTE_00000F);
            skia.drawVectorRect(rightLeft, 0, rightWidth, 38, JZVideoPalette.PALETTE_00002A);
            skia.drawVectorCard(rightLeft + 14.0f, 42.0f, rightWidth - 28.0f, this.height - 50.0f, 6.0f,
                    JZVideoPalette.PALETTE_000020, JZVideoPalette.PALETTE_655D53, 1.25f, false);
            skia.drawVectorRoundRectOutline(rightLeft + 15.25f, 43.25f, rightWidth - 30.5f, this.height - 52.5f, 5.0f,
                    JZVideoPalette.PALETTE_484336, 0.85f);

            // High-Contrast Header & Dual-Tone Divider
            String cfgHeader = "Yapılandırma Alanı";
            float cfgCatX = rightLeft + 24.0f + skia.measureTextWidth(cfgHeader) + 8.0f;
            skia.drawText(cfgHeader, rightLeft + 24.0f, 15.0f, JZVideoPalette.PALETTE_8D8477, true, true);
            skia.drawText("•  " + CATEGORIES[activeCategory], cfgCatX, 15.0f, JZVideoPalette.PALETTE_7A7164, false, true);
            skia.drawVectorLine(rightLeft + 24.0f, 34.0f, this.width - 24.0f, 34.0f,
                    JZVideoPalette.PALETTE_8D8477, 1.0f);
            skia.drawVectorLine(rightLeft + 24.0f, 35.5f, this.width - 24.0f, 35.5f,
                    JZVideoPalette.PALETTE_00337C, 1.0f);
            skia.drawVectorLine(rightLeft + 24.0f, 37.0f, this.width - 24.0f, 37.0f,
                    JZVideoPalette.PALETTE_000722, 1.0f);

            // 2. LEFT PANEL BACKGROUND (Full Acacia Wood Bark + Multi-Tone Borders)
            skia.drawVectorRect(0, 0, leftWidth, this.height, JZVideoPalette.PALETTE_241E1F);
            skia.drawVectorRect(0, 0, leftWidth, 38, JZVideoPalette.PALETTE_2F2829);
            skia.drawVectorLine(leftWidth - 1.5f, 0, leftWidth - 1.5f, this.height, JZVideoPalette.PALETTE_003464, 1.5f);
            skia.drawVectorLine(leftWidth - 0.5f, 0, leftWidth - 0.5f, this.height, JZVideoPalette.PALETTE_696259, 1.0f);

            float sepPad = leftWidth * 0.08f;
            skia.drawVectorCard(sepPad, 9.0f, leftWidth - sepPad * 2.0f, 21.0f, 4.0f,
                    JZVideoPalette.PALETTE_000B45, JZVideoPalette.PALETTE_17458F, 1.0f, false);
            skia.drawCenteredBlackText("Görüntü Ayarları", leftWidth * 0.5f, 15.0f,
                    JZVideoPalette.PALETTE_8D8477, true);

            skia.drawVectorLine(sepPad, 34.5f, leftWidth - sepPad, 34.5f, JZVideoPalette.PALETTE_655D53, 1.0f);

            float catBottom = 44.0f + (CATEGORIES.length - 1) * 23.0f + 20.0f;
            float midSepY = catBottom + 8.0f;
            float botSepY = (this.height - 50.0f) - 8.0f;
            skia.drawVectorLine(sepPad, midSepY, leftWidth - sepPad, midSepY, JZVideoPalette.PALETTE_655D53, 1.0f);

            // 3. VERTICALLY CENTERED SETTING INFO CARD WITH TRUE GAUSSIAN BLUR BACKDROP
            float zoneTop = midSepY + 8.0f;
            float zoneBot = botSepY - 8.0f;
            float zoneH = zoneBot - zoneTop;
            if (zoneH > 34.0f) {
                float boxW = leftWidth - sepPad * 2.0f;
                float wrapW = Math.max(40.0f, boxW - 16.0f);
                List<String> wrapped = skia.wrapLines(currentDescription, wrapW);
                int maxLines = Math.max(1, (int) ((zoneH - 28.0f) / 10.5f));
                int lineCount = Math.min(wrapped.size(), maxLines);
                float contentH = 16.0f + lineCount * 10.5f;

                float padY = Math.max(8.0f, Math.min(18.0f, (zoneH - contentH) * 0.35f));
                float cardH = Math.min(zoneH, contentH + padY * 2.0f);
                float cardTop = zoneTop + (zoneH - cardH) * 0.5f;

                float blurInsetX = Math.min(5.0f, boxW * 0.08f);
                float blurInsetY = Math.min(4.0f, cardH * 0.12f);
                skia.drawVectorGaussianBlurBox(
                        sepPad + blurInsetX,
                        cardTop + blurInsetY,
                        Math.max(12.0f, boxW - blurInsetX * 2.0f),
                        Math.max(12.0f, cardH - blurInsetY * 2.0f),
                        6.0f,
                        JZVideoPalette.withAlpha(JZVideoPalette.PALETTE_3B393B, 215),
                        7.5f);

                float contentTop = cardTop + Math.max(4.0f, (cardH - contentH) * 0.5f);
                skia.drawVectorCard(sepPad + 7.0f, contentTop, 64.0f, 13.0f, 3.0f,
                        JZVideoPalette.PALETTE_000F5C, JZVideoPalette.PALETTE_003D7C, 0.8f, false);
                skia.drawText("Seçili Ayar", sepPad + 12.0f, contentTop + 2.5f,
                        JZVideoPalette.PALETTE_8D8477, true, true);

                float textY = contentTop + 17.5f;
                for (int l = 0; l < lineCount; l++) {
                    skia.drawText(wrapped.get(l), sepPad + 8.0f, textY + l * 10.5f,
                            JZVideoPalette.PALETTE_7B7368, false, true);
                }
            }

            skia.drawVectorLine(sepPad, botSepY, leftWidth - sepPad, botSepY, JZVideoPalette.PALETTE_655D53, 1.0f);

            // 4. LEFT PANEL SKIA VECTOR BUTTONS (Category Pills + 4 Action Buttons)
            renderLeftPanelButtonsSkia(skia, leftWidth, mouseX, mouseY);

            // 5. RIGHT PANEL WIDGETS + SCROLLBAR + DROPDOWN OVERLAYS
            super.render(guiGraphics, mouseX, mouseY, partialTick);

            if (maxScroll > 0) {
                renderScrollbarSkia(skia);
            }

            for (CyberDropdownWidget drop : openDropdowns) {
                drop.renderDropdownOverlay(guiGraphics, mouseX, mouseY);
            }
            return;
        }

        // Fallback path before Skia root surface init
        guiGraphics.fill(rightLeft, 0, this.width, this.height, JZVideoPalette.PALETTE_00000F);
        guiGraphics.fill(0, 0, leftWidth, this.height, JZVideoPalette.PALETTE_241E1F);
        super.render(guiGraphics, mouseX, mouseY, partialTick);
        for (CyberDropdownWidget drop : openDropdowns) {
            drop.renderDropdownOverlay(guiGraphics, mouseX, mouseY);
        }
    }

    private void renderLeftPanelButtonsSkia(SkiaOmniUpqualifier skia, int leftWidth, int mouseX, int mouseY) {
        int btnPad = 8;
        int catStartY = 44;
        int catH = 20;
        int catGap = 3;
        int bw = leftWidth - (btnPad * 2);

        for (int i = 0; i < CATEGORIES.length; i++) {
            int by = catStartY + (i * (catH + catGap));
            boolean active = (i == activeCategory);
            boolean hovered = mouseX >= btnPad && mouseX <= btnPad + bw && mouseY >= by && mouseY <= by + catH;

            int fillCol = active ? JZVideoPalette.PALETTE_001D45
                    : (hovered ? JZVideoPalette.PALETTE_434043 : JZVideoPalette.PALETTE_3C3232);
            int borderCol = active ? JZVideoPalette.PALETTE_8D8477
                    : (hovered ? JZVideoPalette.PALETTE_7A7164 : JZVideoPalette.PALETTE_5A575A);
            int textCol = active ? JZVideoPalette.PALETTE_8D8477
                    : (hovered ? JZVideoPalette.PALETTE_8D8477 : JZVideoPalette.PALETTE_7B7368);

            skia.drawVectorCard(btnPad, by, bw, catH, 4.0f, fillCol, borderCol, active ? 1.35f : 1.0f, false);
            if (active) {
                skia.drawVectorRoundRect(btnPad + 2.5f, by + 3.5f, 3.0f, catH - 7.0f, 1.5f, JZVideoPalette.PALETTE_17458F);
            } else if (hovered) {
                skia.drawVectorRoundRect(btnPad + 2.5f, by + 5.0f, 2.0f, catH - 10.0f, 1.0f, JZVideoPalette.PALETTE_003D7C);
            }
            String catLabel = skia.truncateToWidth(CATEGORIES[i], bw - 14.0f);
            skia.drawCenteredText(catLabel, btnPad + bw * 0.5f, by + (catH - 8.0f) * 0.5f, textCol, active, true);
        }

        int btnH = 18;
        int btnW = (leftWidth - (btnPad * 3)) / 2;
        int btnY1 = this.height - (btnH * 2) - 14;
        int btnY2 = this.height - btnH - 8;
        int[][] bounds = {
                { btnPad, btnY1 },
                { btnPad * 2 + btnW, btnY1 },
                { btnPad, btnY2 },
                { btnPad * 2 + btnW, btnY2 }
        };

        int[] baseFills = { JZVideoPalette.PALETTE_001352, JZVideoPalette.PALETTE_00285F, JZVideoPalette.PALETTE_484336, JZVideoPalette.PALETTE_3B3B3B };
        int[] hoverFills = { JZVideoPalette.PALETTE_071953, JZVideoPalette.PALETTE_00337C, JZVideoPalette.PALETTE_585349, JZVideoPalette.PALETTE_504B40 };
        int[] baseBorders = { JZVideoPalette.PALETTE_133A72, JZVideoPalette.PALETTE_003D7D, JZVideoPalette.PALETTE_696259, JZVideoPalette.PALETTE_5A575A };

        for (int b = 0; b < ACTION_LABELS.length; b++) {
            int bx = bounds[b][0];
            int by = bounds[b][1];
            boolean hovered = mouseX >= bx && mouseX <= bx + btnW && mouseY >= by && mouseY <= by + btnH;

            int fillCol = hovered ? hoverFills[b] : baseFills[b];
            int borderCol = hovered ? JZVideoPalette.PALETTE_8D8477 : baseBorders[b];
            int textCol = hovered ? JZVideoPalette.PALETTE_8D8477 : (b < 2 ? JZVideoPalette.PALETTE_8D8477 : JZVideoPalette.PALETTE_7A7164);

            skia.drawVectorCard(bx, by, btnW, btnH, 4.0f, fillCol, borderCol, hovered ? 1.25f : 1.0f, false);
            String label = skia.truncateToWidth(ACTION_LABELS[b], btnW - 8.0f, true);
            skia.drawCenteredText(label, bx + btnW * 0.5f, by + (btnH - 8.0f) * 0.5f, textCol, true, true);
        }
    }

    private void renderScrollbarSkia(SkiaOmniUpqualifier skia) {
        float trackX = this.width - 12.0f;
        float trackTop = 48.0f;
        float trackH = Math.max(24.0f, this.height - 62.0f);
        skia.drawVectorCard(trackX, trackTop, 5.0f, trackH, 2.5f,
                JZVideoPalette.PALETTE_000020, JZVideoPalette.PALETTE_3B393B, 0.8f, false);

        float ratio = trackH / (trackH + maxScroll);
        float thumbH = Math.max(18.0f, trackH * ratio);
        float progress = (maxScroll > 0) ? ((float) scrollOffset / (float) maxScroll) : 0f;
        float thumbY = trackTop + (trackH - thumbH) * progress;
        skia.drawVectorCard(trackX + 0.5f, thumbY, 4.0f, thumbH, 2.0f,
                JZVideoPalette.PALETTE_003D7C, JZVideoPalette.PALETTE_8D8477, 0.8f, false);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        if (mouseX > computeLeftPanelWidth() && maxScroll > 0) {
            for (CyberDropdownWidget drop : openDropdowns) {
                drop.setOpen(false);
            }
            int next = (int) Math.round(scrollOffset - delta * 18.0);
            scrollOffset = Math.max(0, Math.min(maxScroll, next));
            updateScrolledWidgetPositions();
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, delta);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        for (CyberDropdownWidget drop : openDropdowns) {
            if (drop.isOpen()) {
                drop.mouseClicked(mouseX, mouseY, button);
                return true;
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    private static final class HitboxButton extends Button {
        HitboxButton(int x, int y, int w, int h, String label, OnPress onPress) {
            super(x, y, w, h, Component.literal(label), onPress, DEFAULT_NARRATION);
        }

        @Override
        protected void renderWidget(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
            // Visuals rendered exclusively via SkiaOmniUpqualifier vector cards
        }
    }
}
