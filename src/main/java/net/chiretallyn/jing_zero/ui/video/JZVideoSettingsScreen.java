package net.chiretallyn.jing_zero.ui.video;

import net.chiretallyn.embree.EmbreeLoader;
import net.chiretallyn.jing_zero.ui.Skia2DRenderer;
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
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * JingZero Pure GPU Skia Video Settings Screen.
 * <p>
 * Renders 100% of its panels, expandable/collapsible YouTube-style tree groups, rounded vector controls,
 * Zstd level marker sliders, soft Gaussian elevation shadows, separators, description box gradients, and LCD subpixel
 * typography directly via {@link Skia2DRenderer} ({@code SkiaCanvas}), wired live to {@link JZVideoConfig}.
 */
public class JZVideoSettingsScreen extends Screen {

    private static final String[] CATEGORIES = {
            "Genel & Çözünürlük",
            "İşleme, Doku & Kayıt",
            "Grafik & Shader",
            "Hibrit Aygıt & API",
            "Kalite, Süzme & AA"
    };

    private static final String[] ACTION_LABELS = {
            "Kaydet", "Kaydet & Çık", "Geri Al", "Çık"
    };

    private static final String DEFAULT_DESCRIPTION =
            "Açıklama görmek için herhangi bir ayarın üzerine gelin.";

    // Canonical Zstandard compression levels (1..22) and harmonious JZVideoPalette marker colors
    private static final int[] ZSTD_CANONICAL_LEVELS = {1, 3, 9, 13, 16, 19, 20, 22};
    private static final double[] ZSTD_MARKER_POSITIONS = new double[ZSTD_CANONICAL_LEVELS.length];
    private static final int[] ZSTD_MARKER_COLORS = {
            JZVideoPalette.PALETTE_8D8477, // L1  - En Hızlı (Açık Akasya)
            JZVideoPalette.PALETTE_7A7164, // L3  - Varsayılan Dengeli
            JZVideoPalette.PALETTE_696259, // L9  - Yüksek Sıkıştırma
            JZVideoPalette.PALETTE_003464, // L13 - Dengeli Ultra (Elmas Mavisi)
            JZVideoPalette.PALETTE_003D7C, // L16 - Yoğun
            JZVideoPalette.PALETTE_133A72, // L19 - Ultra
            JZVideoPalette.PALETTE_17458F, // L20 - Ultra+
            JZVideoPalette.PALETTE_8D8477  // L22 - Azami Süper Sıkıştırma
    };

    static {
        for (int i = 0; i < ZSTD_CANONICAL_LEVELS.length; i++) {
            ZSTD_MARKER_POSITIONS[i] = (ZSTD_CANONICAL_LEVELS[i] - 1.0) / 21.0;
        }
    }

    private static final int TREE_INDENT = 24;

    private final Screen parent;
    private final Options options;
    private final JZVideoConfig cfg = JZVideoConfig.getInstance();

    private int activeCategory = 0;
    private int scrollOffset = 0;
    private int maxScroll = 0;
    private String currentDescription = DEFAULT_DESCRIPTION;

    private final Map<String, Boolean> groupExpandedState = new HashMap<>();
    private final List<AbstractWidget> rightWidgets = new ArrayList<>();
    private final List<Integer> rightWidgetBaseY = new ArrayList<>();
    private final List<CyberDropdownWidget> openDropdowns = new ArrayList<>();
    private final List<TreeGroupRecord> activeTreeGroups = new ArrayList<>();

    private record TreeGroupRecord(CyberCollapsibleGroupWidget header, List<AbstractWidget> children) {}

    public JZVideoSettingsScreen(Screen parent, Options options) {
        super(Component.literal("Görüntü Ayarları"));
        this.parent = parent;
        this.options = options;
    }

    private boolean isGroupExpanded(String groupId, boolean defaultOpen) {
        return groupExpandedState.computeIfAbsent(groupId, k -> defaultOpen);
    }

    private void toggleGroup(String groupId, boolean defaultOpen) {
        boolean next = !isGroupExpanded(groupId, defaultOpen);
        groupExpandedState.put(groupId, next);
        int savedScroll = this.scrollOffset;
        rebuildUI();
        this.scrollOffset = Math.max(0, Math.min(this.maxScroll, savedScroll));
        updateScrolledWidgetPositions();
    }

    @Override
    protected void init() {
        super.init();
        rebuildUI();
    }

    private static String formatZstdLevelLabel(int lvl) {
        return switch (lvl) {
            case 1 -> "Seviye 1 (En Hızlı)";
            case 3 -> "Seviye 3 (Varsayılan)";
            case 9 -> "Seviye 9 (Yüksek)";
            case 13 -> "Seviye 13 (Dengeli Ultra)";
            case 16 -> "Seviye 16 (Yoğun)";
            case 19 -> "Seviye 19 (Ultra)";
            case 20 -> "Seviye 20 (Ultra+)";
            case 22 -> "Seviye 22 (Azami)";
            default -> "Seviye " + lvl;
        };
    }

    private static String formatBaseMipRes(int mip) {
        int baseRes = net.chiretallyn.jing_zero.vulkan.texture.VulkanPbrMaterialManager.getConfiguredPbrResolution();
        int res = Math.max(16, baseRes >> Math.max(0, Math.min(6, mip)));
        String kTag = (res >= 4096) ? "4K - " : ((res >= 2048) ? "2K - " : ((res >= 1024) ? "1K - " : ""));
        return res + "px (" + kTag + "Mip " + mip + ")";
    }

    private void rebuildUI() {
        clearWidgets();
        rightWidgets.clear();
        rightWidgetBaseY.clear();
        openDropdowns.clear();
        activeTreeGroups.clear();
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
            this.currentDescription = "Tüm video, shader, mipmap ve Zstd kayıt ayarları diske kaydedildi ve canlı uygulandı.";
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
        int contentWidth = Math.max(140, (this.width - leftWidth) - 48);
        int childLeft = contentLeft + TREE_INDENT;
        int childWidth = Math.max(110, contentWidth - TREE_INDENT);
        int rowH = 24;
        int[] cursorY = {48};
        Consumer<String> hoverSetter = desc -> this.currentDescription = desc;

        if (activeCategory == 0) {
            addTreeGroup("cat0_display", "Ekran & Kare Hızı", true,
                    "Çözünürlük, arayüz ölçeği, V-Sync, FPS sınırı ve görüş açısı ayarları.",
                    contentLeft, contentWidth, childLeft, childWidth, rowH, cursorY, hoverSetter, List.of(
                            y -> new CyberDropdownWidget(
                                    childLeft, y, childWidth, 20,
                                    "Ekran Çözünürlüğü",
                                    List.of("1920x1080 (16:9)", "2560x1440 (2K)", "3840x2160 (4K)", "Geçerli Pencere"),
                                    cfg.resolutionIndex,
                                    idx -> { cfg.resolutionIndex = idx; cfg.applyToEngine(); },
                                    "Tam ekran veya pencereli modda oyunun işleneceği hedef çözünürlüğü belirler.",
                                    hoverSetter
                            ),
                            y -> new CyberDropdownWidget(
                                    childLeft, y, childWidth, 20,
                                    "GUI Ölçeği",
                                    List.of("Otomatik", "1x", "2x", "3x", "4x"),
                                    Math.max(0, Math.min(4, options.guiScale().get())),
                                    idx -> {
                                        options.guiScale().set(idx);
                                        if (minecraft != null) minecraft.resizeDisplay();
                                    },
                                    "Skia 2D vektör arayüzü ve yazıların mantıksal ölçek katsayısını ayarlar.",
                                    hoverSetter
                            ),
                            y -> new CyberSwitchWidget(
                                    childLeft, y, childWidth, 20,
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
                            ),
                            y -> {
                                int curFps = options.framerateLimit().get();
                                double fpsNorm = curFps >= 260 ? 1.0 : (curFps - 10.0) / 250.0;
                                return new CyberSliderWidget(
                                        childLeft, y, childWidth, 20,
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
                                );
                            },
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "Görüş Alanı (FOV)",
                                    (options.fov().get() - 30.0) / 80.0,
                                    v -> {
                                        int fovVal = (int) Math.round(30 + v * 80);
                                        return fovVal == 110 ? "Quake Pro" : fovVal + "°";
                                    },
                                    v -> options.fov().set((int) Math.round(30 + v * 80)),
                                    "Kameranın yatay görüş açısı genişliğini belirler.",
                                    hoverSetter
                            )
                    ));

            addTreeGroup("cat0_camera_optics", "Optik Kamera Pozlaması & Işık Adaptasyonu", true,
                    "Gerçek optik sensör otomatik pozlaması (yakınlaşma/gündüz parlama daralması), gamma ve kontrast.",
                    contentLeft, contentWidth, childLeft, childWidth, rowH, cursorY, hoverSetter, List.of(
                            y -> new CyberSwitchWidget(
                                    childLeft, y, childWidth, 20,
                                    Component.literal("Kamera Otomatik Pozlama (AE)"),
                                    cfg.autoExposureEnabled,
                                    val -> { cfg.autoExposureEnabled = val; cfg.applyToEngine(); },
                                    "Optik sensör/göz adaptasyonu: ışık kaynağına yakınlaşınca, gündüz veya daha güçlü ışık varken parlamayı fiziksel olarak daraltır.",
                                    hoverSetter
                            ),
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "AE Hedef Sensör Parlaklığı (EV)",
                                    (cfg.autoExposureKey - 0.10) / 0.35,
                                    v -> String.format("%.2f EV", 0.10 + v * 0.35),
                                    v -> {
                                        cfg.autoExposureKey = (float) (0.10 + v * 0.35);
                                        cfg.applyToEngine();
                                    },
                                    "Otomatik pozlamanın hedeflediği orta-gri optik sensör aydınlık düzeyi.",
                                    hoverSetter
                            ),
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "HDR Pozlama (Exposure)",
                                    (cfg.exposure - 0.4) / 1.6,
                                    v -> String.format("%.2fx", 0.4 + v * 1.6),
                                    v -> {
                                        cfg.exposure = (float) (0.4 + v * 1.6);
                                        cfg.applyToEngine();
                                    },
                                    "Vulkan HWRT HDR görüntü hattının manuel pozlama çarpanını ayarlar.",
                                    hoverSetter
                            ),
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "Parlaklık / Gamma",
                                    options.gamma().get(),
                                    v -> {
                                        int p = (int) Math.round(v * 100);
                                        return p <= 0 ? "Karamsar (%0)" : (p >= 100 ? "Parlak (%100)" : "%" + p);
                                    },
                                    options.gamma()::set,
                                    "Karanlık mağaralar ve gece aydınlatmasının temel görünürlük eğrisini ayarlar.",
                                    hoverSetter
                            ),
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "Kontrast (ACES Ton Eğrisi)",
                                    (cfg.contrast - 0.80) / 0.45,
                                    v -> "%" + ((int) Math.round((0.80 + v * 0.45) * 100.0)),
                                    v -> {
                                        cfg.contrast = (float) (0.80 + v * 0.45);
                                        cfg.applyToEngine();
                                    },
                                    "ACES AP1 çıktı eğrisinin canlı kontrast çarpanını belirler.",
                                    hoverSetter
                            )
                    ));

        } else if (activeCategory == 1) {
            addTreeGroup("cat1_mip_texture", "Ana Doku Çözünürlüğü (Mip) & Atmosfer", true,
                    "1K'dan 16px'e kadar başlangıç ana doku mip seviyesi seçici, Mip Bias ve sis yoğunluğu.",
                    contentLeft, contentWidth, childLeft, childWidth, rowH, cursorY, hoverSetter, List.of(
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "Ana Doku Çözünürlüğü (Mip)",
                                    cfg.baseTextureMipLevel / 6.0,
                                    v -> formatBaseMipRes((int) Math.round(v * 6.0)),
                                    v -> {
                                        cfg.baseTextureMipLevel = (int) Math.round(v * 6.0);
                                        cfg.applyToEngine();
                                    },
                                    "Ana blok dokularının başlangıç çözünürlüğünü seçer (1024px 1K -> 16px). Uzaklığa göre seçili seviyeden başlayarak miplenir.",
                                    hoverSetter
                            ),
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "Azami Mipmap Seviyesi",
                                    options.mipmapLevels().get() / 4.0,
                                    v -> "Seviye " + ((int) Math.round(v * 4)),
                                    v -> options.mipmapLevels().set((int) Math.round(v * 4)),
                                    "4K/1K PBR KTX2 dokularda Ray Cone LOD filtreleme ve moiré azaltma düzeyi.",
                                    hoverSetter
                            ),
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "Doku LOD Sapması (Mip Bias)",
                                    (cfg.mipLodBias + 1.0) / 2.0,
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
                            ),
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "Hacimsel Sis Yoğunluğu",
                                    cfg.fogMultiplier / 2.0,
                                    v -> "%" + ((int) Math.round((v * 2.0) * 100.0)),
                                    v -> {
                                        cfg.fogMultiplier = (float) (v * 2.0);
                                        cfg.applyToEngine();
                                    },
                                    "Atmosferik görüş perspektifi, vadi sisi ve Mie güneş saçılması yoğunluğunu kontrol eder.",
                                    hoverSetter
                            )
                    ));

            addTreeGroup("cat1_world_storage", "Dünya Kayıt & Chunk Sıkıştırma (SQLite WAL + Zstd)", true,
                    "Anvil yerine bağımsız bloklu SQLite WAL + Zstd (1-22) chunk depolama ve çıkışta toplu final paketleme.",
                    contentLeft, contentWidth, childLeft, childWidth, rowH, cursorY, hoverSetter, List.of(
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "Chunk Zstd Sıkıştırma Seviyesi",
                                    (cfg.chunkZstdLevel - 1.0) / 21.0,
                                    v -> formatZstdLevelLabel(1 + (int) Math.round(v * 21.0)),
                                    v -> {
                                        cfg.chunkZstdLevel = 1 + (int) Math.round(v * 21.0);
                                        cfg.applyToEngine();
                                    },
                                    "SQLite WAL canlı chunk kaydı ve dünyadan çıkıştaki toplu final paketleme için Zstd (1-22) seviyesi. Çubuktaki işaretler: 1, 3, 9, 13, 16, 19, 20, 22.",
                                    hoverSetter
                            ).withMarkers(ZSTD_MARKER_POSITIONS, ZSTD_MARKER_COLORS),
                            y -> new CyberSwitchWidget(
                                    childLeft, y, childWidth, 20,
                                    Component.literal("Dünya Çıkışı Süper Sıkıştırma"),
                                    cfg.chunkSupercompressionEnabled,
                                    val -> { cfg.chunkSupercompressionEnabled = val; cfg.applyToEngine(); },
                                    "Açıkken dünyadan çıkıldığında tüm chunk blokları tekil chunks.jzpack solid Zstd paketine sıkıştırılır; kapalıyken hızlı açılış için doğrudan SQLite WAL korunur.",
                                    hoverSetter
                            )
                    ));

            addTreeGroup("cat1_distances", "Mesafe, Biyom & Partikül Kontrolleri", false,
                    "Arazi çizim mesafesi, simülasyon mesafesi, varlık görünürlüğü ve partikül yoğunluğu.",
                    contentLeft, contentWidth, childLeft, childWidth, rowH, cursorY, hoverSetter, List.of(
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "Arazi Oluşturma Mesafesi",
                                    (options.renderDistance().get() - 2.0) / 30.0,
                                    v -> ((int) Math.round(2 + v * 30)) + " Chunk",
                                    v -> options.renderDistance().set((int) Math.round(2 + v * 30)),
                                    "Kameranın etrafında çizilen ve TLAS'a aktarılan azami arazi chunk yarıçapı.",
                                    hoverSetter
                            ),
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "Fizik ve Mantık Mesafesi",
                                    (options.simulationDistance().get() - 5.0) / 27.0,
                                    v -> ((int) Math.round(5 + v * 27)) + " Chunk",
                                    v -> options.simulationDistance().set((int) Math.round(5 + v * 27)),
                                    "Varlık yapay zekası, bitki büyümesi ve blok güncellemelerinin aktif işlendiği mesafe.",
                                    hoverSetter
                            ),
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "Varlık İşleme Mesafesi",
                                    (options.entityDistanceScaling().get() - 0.5) / 4.5,
                                    v -> "%" + ((int) Math.round((0.5 + v * 4.5) * 100)),
                                    v -> options.entityDistanceScaling().set(0.5 + v * 4.5),
                                    "Canlıların ve eşyaların görünürlük mesafe çarpanı.",
                                    hoverSetter
                            ),
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "Dinamik Blok Mesafesi",
                                    (cfg.dynamicBlockDistance - 2.0) / 30.0,
                                    v -> ((int) Math.round(2 + v * 30)) + " Chunk",
                                    v -> {
                                        cfg.dynamicBlockDistance = (int) Math.round(2 + v * 30);
                                        cfg.applyToEngine();
                                    },
                                    "Sandık, fırın ve tabelaların azami işlenme mesafesi.",
                                    hoverSetter
                            ),
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "Biyom Karışımı (Renk Geçişi)",
                                    options.biomeBlendRadius().get() / 7.0,
                                    v -> {
                                        int r = (int) Math.round(v * 7.0);
                                        int side = r * 2 + 1;
                                        return r == 0 ? "Kapalı" : (side + "x" + side);
                                    },
                                    v -> options.biomeBlendRadius().set((int) Math.round(v * 7.0)),
                                    "Çimen, yaprak ve su renklerinin biyom sınırlarındaki yumuşak geçiş yarıçapı.",
                                    hoverSetter
                            ),
                            y -> {
                                ParticleStatus curPart = options.particles().get();
                                int partIdx = curPart == ParticleStatus.ALL ? 0 : (curPart == ParticleStatus.DECREASED ? 1 : 2);
                                return new CyberDropdownWidget(
                                        childLeft, y, childWidth, 20,
                                        "Partikülleri İşle",
                                        List.of("Tümü", "Azaltılmış", "Asgari"),
                                        partIdx,
                                        idx -> options.particles().set(idx == 0 ? ParticleStatus.ALL : (idx == 1 ? ParticleStatus.DECREASED : ParticleStatus.MINIMAL)),
                                        "Duman, patlama ve ortam partiküllerinin yoğunluğunu belirler.",
                                        hoverSetter
                                );
                            }
                    ));

        } else if (activeCategory == 2) {
            addTreeGroup("cat2_perf_shader", "Canlı Shader Performans Kontrolleri (Anlık UBO)", true,
                    "FPS'e doğrudan etki eden hacimsel ışık huzmeleri, RT yansımalar, gökyüzü IBL, cam kırılma ve denoiser geçişleri.",
                    contentLeft, contentWidth, childLeft, childWidth, rowH, cursorY, hoverSetter, List.of(
                            y -> new CyberDropdownWidget(
                                    childLeft, y, childWidth, 20,
                                    "Hacimsel Işık Huzmeleri (God Rays)",
                                    List.of("Kapalı (Azami FPS)", "Düşük (4 Adım - Önerilen)", "Orta (6 Adım)", "Yüksek (8 Adım)"),
                                    cfg.volumetricShaftsQuality,
                                    idx -> { cfg.volumetricShaftsQuality = idx; cfg.applyToEngine(); },
                                    "3B ışın yürüyüşlü güneş/ay ışık huzmelerinin adım sayısını canlı değiştirir (FPS'e en büyük etki).",
                                    hoverSetter
                            ),
                            y -> new CyberSwitchWidget(
                                    childLeft, y, childWidth, 20,
                                    Component.literal("RT Speküler Yansımalar"),
                                    cfg.rtSpecReflections,
                                    val -> { cfg.rtSpecReflections = val; cfg.applyToEngine(); },
                                    "Metal ve parlak yüzeylerde ek donanımsal GGX yansıma ışınını açar/kapatır.",
                                    hoverSetter
                            ),
                            y -> new CyberSwitchWidget(
                                    childLeft, y, childWidth, 20,
                                    Component.literal("RT Gökyüzü Önem IBL"),
                                    cfg.rtSkyIbl,
                                    val -> { cfg.rtSkyIbl = val; cfg.applyToEngine(); },
                                    "4K HDR gökyüzü mip ağacından gerçek zamanlı gölge ışınlı IBL örneklemesini açar/kapatır.",
                                    hoverSetter
                            ),
                            y -> new CyberDropdownWidget(
                                    childLeft, y, childWidth, 20,
                                    "Optik Starburst Parlama (FH5)",
                                    List.of("Kapalı (Sadece Bloom)", "4-Kol Starburst (FH5)", "6-Kol Starburst (FH5 Önerilen)", "8-Kol Sinematik Starburst"),
                                    Math.max(0, Math.min(3, cfg.anisoGlareMode)),
                                    idx -> { cfg.anisoGlareMode = idx; cfg.applyToEngine(); },
                                    "HDR güneş, metal yansıma ve fener parlamalarında ekran-uzayı yönlü optik kırınım kollarını (4/6/8 kol) canlı ayarlar.",
                                    hoverSetter
                            ),
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "Şeffaf Cam / Su Geçiş Derinliği",
                                    (cfg.maxTransBounces - 1.0) / 6.0,
                                    v -> (1 + (int) Math.round(v * 6.0)) + " Katman",
                                    v -> {
                                        cfg.maxTransBounces = 1 + (int) Math.round(v * 6.0);
                                        cfg.applyToEngine();
                                    },
                                    "Arka arkaya dizilmiş cam, renkli vitray ve su yüzeylerinden geçebilecek kırılma katman sayısı (GI bütçesinden yemez!).",
                                    hoverSetter
                            ),
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "Denoiser A-Trous Geçiş Sayısı",
                                    cfg.denoiserPasses / 4.0,
                                    v -> {
                                        int p = (int) Math.round(v * 4.0);
                                        return p == 0 ? "Yalnızca Zamansal (0)" : (p + " A-Trous Geçişi");
                                    },
                                    v -> {
                                        cfg.denoiserPasses = (int) Math.round(v * 4.0);
                                        cfg.applyToEngine();
                                    },
                                    "SVGF 2.0 uzamsal gürültü giderme geçiş sayısı (2 geçiş yüksek FPS + net detay sağlar).",
                                    hoverSetter
                            ),
                            y -> new CyberSwitchWidget(
                                    childLeft, y, childWidth, 20,
                                    Component.literal("Antithetic Emissive GI (Ultra)"),
                                    cfg.antitheticGi,
                                    val -> { cfg.antitheticGi = val; cfg.applyToEngine(); },
                                    "Işık blokları yakınında ek ikiz dolaylı GI ışını atar (kapalıyken çok daha yüksek FPS).",
                                    hoverSetter
                            ),
                            y -> new CyberSwitchWidget(
                                    childLeft, y, childWidth, 20,
                                    Component.literal("End Karadeliği (Kütleçekimsel Mercek)"),
                                    cfg.endBlackHoleEnabled,
                                    val -> {
                                        cfg.endBlackHoleEnabled = val;
                                        cfg.applyToEngine();
                                    },
                                    "The End gökyüzünde güneş/ay döngüsüyle dönen, panoramayı kütleçekimle büken mor akresyon diskli karadelik.",
                                    hoverSetter
                            ),
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "End Karadeliği Boyutu",
                                    (cfg.endBlackHoleSize - 0.35) / 2.15,
                                    v -> "%" + ((int) Math.round((0.35 + v * 2.15) * 100.0)),
                                    v -> {
                                        cfg.endBlackHoleSize = (float) (0.35 + v * 2.15);
                                        cfg.applyToEngine();
                                    },
                                    "The End gökyüzündeki karadeliğin ve akresyon diskinin görünür boyutunu ayarlar (%35 .. %250).",
                                    hoverSetter
                            ),
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "End Karadeliği Cycles Hızı",
                                    cfg.endBlackHoleCycleSpeed / 24.0,
                                    v -> {
                                        double spd = v * 24.0;
                                        return spd < 0.05 ? "Sabit (0.0x)" : String.format(java.util.Locale.ROOT, "%.1fx", spd);
                                    },
                                    v -> {
                                        double spd = v * 24.0;
                                        cfg.endBlackHoleCycleSpeed = (spd < 0.05) ? 0.0f : (float) spd;
                                        cfg.applyToEngine();
                                    },
                                    "End karadeliğinin gökyüzündeki yörünge döngü (cycles) hızını ayarlar (0.0x = Sabit, 1.0x = Güneş/Ay döngüsü, max 24.0x).",
                                    hoverSetter
                            ),
                            y -> new CyberSwitchWidget(
                                    childLeft, y, childWidth, 20,
                                    Component.literal("End Pulsarı / Magnetar"),
                                    cfg.endPulsarEnabled,
                                    val -> {
                                        cfg.endPulsarEnabled = val;
                                        cfg.applyToEngine();
                                    },
                                    "The End gökyüzünde sabit konumda duran, #0080FF elektrik mavisi ve #00FF80 atım vurgulu radyasyon hüzmeleri süpüren pulsar.",
                                    hoverSetter
                            ),
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "End Pulsarı Boyutu",
                                    (cfg.endPulsarSize - 0.35) / 2.15,
                                    v -> "%" + ((int) Math.round((0.35 + v * 2.15) * 100.0)),
                                    v -> {
                                        cfg.endPulsarSize = (float) (0.35 + v * 2.15);
                                        cfg.applyToEngine();
                                    },
                                    "The End gökyüzündeki pulsar çekirdeğinin ve süpüren radyasyon hüzmelerinin boyutunu ayarlar (%35 .. %250).",
                                    hoverSetter
                            ),
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "End Pulsarı Atım Hızı (Pulse)",
                                    cfg.endPulsarPulseSpeed / 24.0,
                                    v -> {
                                        double spd = v * 24.0;
                                        return spd < 0.05 ? "Sabit (0.0x)" : String.format(java.util.Locale.ROOT, "%.1fx", spd);
                                    },
                                    v -> {
                                        double spd = v * 24.0;
                                        cfg.endPulsarPulseSpeed = (spd < 0.05) ? 0.0f : (float) spd;
                                        cfg.applyToEngine();
                                    },
                                    "Gökyüzünde sabit duran pulsarın dönme ve yüksek enerjili jet atım (pulse) hızını ayarlar (0.0x = Sabit, 1.0x = Varsayılan, max 24.0x).",
                                    hoverSetter
                            )
                    ));

            addTreeGroup("cat2_materialize_pbr", "Materialize PBR, 50%-Heightmap & Cam Optiği", true,
                    "1:1 Materialize PBR (Edge/Normal/AO/Smoothness/Metallic), %50 merkezli 3B yükseklik haritası ve cam kırılma indisi.",
                    contentLeft, contentWidth, childLeft, childWidth, rowH, cursorY, hoverSetter, List.of(
                            y -> new CyberSwitchWidget(
                                    childLeft, y, childWidth, 20,
                                    Component.literal("50%-Merkezli POM Kabartma"),
                                    cfg.pomEnabled,
                                    val -> { cfg.pomEnabled = val; cfg.applyToEngine(); },
                                    "%50 parlaklık tam blok hizasında, <%50 çökük, >%50 blok dışına fırlayan 3B yükseklik kabartması.",
                                    hoverSetter
                            ),
                            y -> new CyberDropdownWidget(
                                    childLeft, y, childWidth, 20,
                                    "POM Yükseklik Kalitesi",
                                    List.of("Kapalı", "Hızlı (11+4 Adım)", "Dengeli (18+5 Adım)", "Ultra (28+6 Adım)"),
                                    cfg.pomQuality,
                                    idx -> { cfg.pomQuality = idx; cfg.applyToEngine(); },
                                    "Yükseklik haritası ışın yürüyüşü hassasiyeti ve adım sayısını canlı ayarlar.",
                                    hoverSetter
                            ),
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "POM Kabartma Derinliği (±%50)",
                                    (cfg.pomHeightDepth - 0.01) / 0.17,
                                    v -> String.format("%.3f m (±%.1f cm)", 0.01 + v * 0.17, (0.01 + v * 0.17) * 50.0),
                                    v -> {
                                        cfg.pomHeightDepth = (float) (0.01 + v * 0.17);
                                        cfg.applyToEngine();
                                    },
                                    "%50 merkezli çıkıntı (+derinlik/2 dışa kabarma) ve girinti (-derinlik/2 içe çökme) genliğini, 90° kenar kaynaklı olarak ayarlar.",
                                    hoverSetter
                            ),
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "Materialize Edge (Kenar) Gücü",
                                    cfg.materializeEdgePower / 1.5,
                                    v -> "%" + ((int) Math.round((v * 1.5) * 100.0)),
                                    v -> {
                                        cfg.materializeEdgePower = (float) (v * 1.5);
                                        cfg.applyToEngine();
                                    },
                                    "Materialize _edge haritasının 0.5 merkezli dışbükey vurgu ve içbükey girinti kontrast gücü.",
                                    hoverSetter
                            ),
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "Normal Harita Şiddeti",
                                    cfg.normalStrength / 2.0,
                                    v -> "%" + ((int) Math.round((v * 2.0) * 100.0)),
                                    v -> {
                                        cfg.normalStrength = (float) (v * 2.0);
                                        cfg.applyToEngine();
                                    },
                                    "1K Materialize _normal haritasının yüzey eğim kabartma şiddetini ayarlar.",
                                    hoverSetter
                            ),
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "Ortam Kapatma Gücü (AO)",
                                    cfg.aoStrength / 1.5,
                                    v -> "%" + ((int) Math.round((v * 1.5) * 100.0)),
                                    v -> {
                                        cfg.aoStrength = (float) (v * 1.5);
                                        cfg.applyToEngine();
                                    },
                                    "Materialize _ao haritasının derz ve kuytu ortam gölgeleme üssü (_AOPower).",
                                    hoverSetter
                            ),
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "Cam Kırılma İndisi (IOR)",
                                    (cfg.glassIor - 1.10) / 0.70,
                                    v -> String.format("IOR %.2f", 1.10 + v * 0.70),
                                    v -> {
                                        cfg.glassIor = (float) (1.10 + v * 0.70);
                                        cfg.applyToEngine();
                                    },
                                    "Düz cam ve renkli vitrayların Snell kırılma ve Fresnel yansıma indisi (Gerçek cam = 1.50).",
                                    hoverSetter
                            )
                    ));

            addTreeGroup("cat2_rt_core", "Işın İzleme Çekirdeği & Gölgeler", false,
                    "Shader profili, GI, sıçrama sayısı, SPP ve güneş/ay gölge yarım gölgesi ayarları.",
                    contentLeft, contentWidth, childLeft, childWidth, rowH, cursorY, hoverSetter, List.of(
                            y -> new CyberDropdownWidget(
                                    childLeft, y, childWidth, 20,
                                    "Shader Tipi",
                                    List.of("Basic", "Klasik", "Vibrant", "Gerçekçi"),
                                    cfg.shaderType,
                                    idx -> { cfg.shaderType = idx; cfg.applyToEngine(); },
                                    "Canlı atmosferik pozlama, kontrast ve ortam ışığı profilini seçer.",
                                    hoverSetter
                            ),
                            y -> new CyberDropdownWidget(
                                    childLeft, y, childWidth, 20,
                                    "Shader Türü",
                                    List.of("Donanımsal Işın İzleme", "Yazılımsal Yol İzleme", "Rasterizasyon"),
                                    cfg.shaderCategory,
                                    idx -> { cfg.shaderCategory = idx; cfg.applyToEngine(); },
                                    "Vulkan 1.4 Donanımsal RT pipeline veya Standart Rasterizasyon arasında geçiş yapar.",
                                    hoverSetter
                            ),
                            y -> new CyberSwitchWidget(
                                    childLeft, y, childWidth, 20,
                                    Component.literal("Küresel Aydınlatma (GI)"),
                                    cfg.giEnabled,
                                    val -> { cfg.giEnabled = val; cfg.applyToEngine(); },
                                    "Çok sıçramalı yol izlemeli dolaylı ışık ve mağara sıçramalarını açar/kapatır.",
                                    hoverSetter
                            ),
                            y -> new CyberSwitchWidget(
                                    childLeft, y, childWidth, 20,
                                    Component.literal("Ray-Traced Gölgeler"),
                                    cfg.shadowsEnabled,
                                    val -> { cfg.shadowsEnabled = val; cfg.applyToEngine(); },
                                    "Güneş, ay ve renkli vitray kostik RT gölge ışınlarını açar/kapatır.",
                                    hoverSetter
                            ),
                            y -> new CyberDropdownWidget(
                                    childLeft, y, childWidth, 20,
                                    "Gölge Yarım Gölgesi (Penumbra)",
                                    List.of("Keskin (0.0°)", "Yumuşak (0.5°)", "Geniş Sinematik (1.5°)"),
                                    cfg.shadowSoftness,
                                    idx -> { cfg.shadowSoftness = idx; cfg.applyToEngine(); },
                                    "Güneş gölge kenarlarının fiziksel koni yarıçapı yumuşaklığını ayarlar.",
                                    hoverSetter
                            ),
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "Işın Sıçrama Sayısı",
                                    (cfg.maxBounces - 1.0) / 3.0,
                                    v -> ((int) Math.round(1 + v * 3)) + " Bounce",
                                    v -> {
                                        cfg.maxBounces = (int) Math.round(1 + v * 3);
                                        cfg.applyToEngine();
                                    },
                                    "GI sıçrama derinliğini belirler (1-4; varsayılan 2 dengeli FPS sunar).",
                                    hoverSetter
                            ),
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "Piksel Başına Işın (SPP)",
                                    (cfg.samplesPerPixel - 1.0) / 3.0,
                                    v -> ((int) Math.round(1 + v * 3)) + " SPP",
                                    v -> {
                                        cfg.samplesPerPixel = (int) Math.round(1 + v * 3);
                                        cfg.applyToEngine();
                                    },
                                    "Kare başına piksel ışın örneklemesini ayarlar (Yüksek = daha temiz GI, daha düşük FPS).",
                                    hoverSetter
                            )
                    ));

            addTreeGroup("cat2_atmo_post", "Atmosfer, Sıvılar & Optik Son İşlem", false,
                    "Gerçek hayat WMO bulut türleri (Cumulus/Stratus/Cirrus/Anvil), Navier-Stokes görsel sıvı optiği ve HDR son işlem.",
                    contentLeft, contentWidth, childLeft, childWidth, rowH, cursorY, hoverSetter, List.of(
                            y -> new CyberDropdownWidget(
                                    childLeft, y, childWidth, 20,
                                    "Bulut Tipi",
                                    List.of("Gerçekçi (Hacimsel WMO)", "Voxel (3B Blok)", "Kapalı"),
                                    cfg.cloudType,
                                    idx -> { cfg.cloudType = idx; cfg.applyToEngine(); },
                                    "Gökyüzü bulut render kipini seçer: gerçekçi Perlin-Worley hacimsel, 3B Voxel veya kapalı.",
                                    hoverSetter
                            ),
                            y -> new CyberDropdownWidget(
                                    childLeft, y, childWidth, 20,
                                    "Bulut Türü (WMO Cinsi)",
                                    List.of(
                                            "Karışık Dinamik (Çok Katmanlı)",
                                            "Cumulus (Kümülüs)",
                                            "Stratocumulus / Stratus",
                                            "Altocumulus (Orta Hücreli)",
                                            "Cirrus / Cirrostratus (Yüksek Tüy)",
                                            "Cumulonimbus (Örs / Fırtına)"
                                    ),
                                    cfg.cloudGenus,
                                    idx -> {
                                        cfg.cloudGenus = idx;
                                        cfg.applyToEngine();
                                    },
                                    "WMO gerçek hayat bulut morfolojisini (alçak tabaka, kümülüs, yüksek buz kristali cirrus veya örs fırtına) seçer.",
                                    hoverSetter
                            ),
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "Bulut İrtifası",
                                    (cfg.cloudAltitude - 140.0) / 500.0,
                                    v -> ((int) Math.round(140.0 + v * 500.0)) + " Blok",
                                    v -> {
                                        cfg.cloudAltitude = (float) Math.round(140.0 + v * 500.0);
                                        cfg.applyToEngine();
                                    },
                                    "Bulut katmanının dünya üzerindeki taban yüksekliğini ayarlar (140 - 640 blok).",
                                    hoverSetter
                            ),
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "Bulut Kalınlığı",
                                    (cfg.cloudThickness - 28.0) / 212.0,
                                    v -> ((int) Math.round(28.0 + v * 212.0)) + " Blok",
                                    v -> {
                                        cfg.cloudThickness = (float) Math.round(28.0 + v * 212.0);
                                        cfg.applyToEngine();
                                    },
                                    "Bulutların dikey gelişim kalınlığını belirler (ince Stratus/Cirrus'tan dev Cumulonimbus'a).",
                                    hoverSetter
                            ),
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "Bulut Yoğunluğu",
                                    (cfg.cloudDensity - 0.20) / 2.30,
                                    v -> "%" + ((int) Math.round((0.20 + v * 2.30) * 100.0)),
                                    v -> {
                                        cfg.cloudDensity = (float) (0.20 + v * 2.30);
                                        cfg.applyToEngine();
                                    },
                                    "Bulutların Beer-Lambert ışık soğurma ve gümüş-kenar saçılma yoğunluğunu ayarlar.",
                                    hoverSetter
                            ),
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "Bulut Örtünmesi",
                                    (cfg.cloudCoverage - 0.10) / 0.80,
                                    v -> "%" + ((int) Math.round((0.10 + v * 0.80) * 100.0)),
                                    v -> {
                                        cfg.cloudCoverage = (float) (0.10 + v * 0.80);
                                        cfg.applyToEngine();
                                    },
                                    "Gökyüzünün ne kadarının bulutla kaplı olacağını belirler (az bulutludan kapalı fırtınaya).",
                                    hoverSetter
                            ),
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "Bulut Kümelenmesi",
                                    cfg.cloudClustering,
                                    v -> "%" + ((int) Math.round(v * 100.0)),
                                    v -> {
                                        cfg.cloudClustering = v.floatValue();
                                        cfg.applyToEngine();
                                    },
                                    "Bulutların tekdüze dağılım yerine büyük hava kütleleri halinde öbeklenmesini kontrol eder.",
                                    hoverSetter
                            ),
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "Bulut Boyutu (Ölçek)",
                                    (cfg.cloudScale - 0.40) / 2.10,
                                    v -> String.format("%.2fx", 0.40 + v * 2.10),
                                    v -> {
                                        cfg.cloudScale = (float) (0.40 + v * 2.10);
                                        cfg.applyToEngine();
                                    },
                                    "Bireysel bulut hücrelerinin ve kümelerinin yatay fiziksel ölçeğini büyütür/küçültür.",
                                    hoverSetter
                            ),
                            y -> new CyberDropdownWidget(
                                    childLeft, y, childWidth, 20,
                                    "Sıvı Tipi",
                                    List.of("Gerçekçi Dalga (Navier-Stokes)", "Voxel Klasik"),
                                    cfg.liquidType,
                                    idx -> { cfg.liquidType = idx; cfg.applyToEngine(); },
                                    "Vanilla sıvı fiziğini bozmadan GPU Navier-Stokes görsel akışı, su dalgaları, kostikler ve lav kabuk konveksiyonunu seçer.",
                                    hoverSetter
                            ),
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "Navier-Stokes Dalga Şiddeti",
                                    cfg.liquidWaveStrength / 2.50,
                                    v -> "%" + ((int) Math.round((v * 2.50) * 100.0)),
                                    v -> {
                                        cfg.liquidWaveStrength = (float) (v * 2.50);
                                        cfg.applyToEngine();
                                    },
                                    "Görsel Navier-Stokes girdap dalgaları, oyuncu izi (wake) ve akıntı eğimini ölçekler (vanilla blok yayılımını değiştirmez).",
                                    hoverSetter
                            ),
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "Su Altı Kostik Şiddeti",
                                    cfg.liquidCausticsStrength / 2.50,
                                    v -> "%" + ((int) Math.round((v * 2.50) * 100.0)),
                                    v -> {
                                        cfg.liquidCausticsStrength = (float) (v * 2.50);
                                        cfg.applyToEngine();
                                    },
                                    "Güneş ışığının su yüzeyinden kırılarak tabana yansıttığı optik Voronoi kostik parlaklığını ayarlar.",
                                    hoverSetter
                            ),
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "Akıntı & Wake Köpüğü",
                                    cfg.liquidFoamStrength / 2.00,
                                    v -> "%" + ((int) Math.round((v * 2.00) * 100.0)),
                                    v -> {
                                        cfg.liquidFoamStrength = (float) (v * 2.00);
                                        cfg.applyToEngine();
                                    },
                                    "Yüksek girdaplı bölgelerde, şelale düşüşlerinde ve oyuncu suda yürürken oluşan görsel köpük şiddetini ayarlar.",
                                    hoverSetter
                            ),
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "Su Berraklığı (Beer-Lambert)",
                                    (cfg.liquidWaterClarity - 0.40) / 2.10,
                                    v -> String.format("%.2fx", 0.40 + v * 2.10),
                                    v -> {
                                        cfg.liquidWaterClarity = (float) (0.40 + v * 2.10);
                                        cfg.applyToEngine();
                                    },
                                    "Suyun derinlikle ışığı soğurma mesafesini ayarlar (düşük = derin okyanus, yüksek = tropik berrak).",
                                    hoverSetter
                            ),
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "HDR Bloom Parıltı Şiddeti",
                                    cfg.bloomIntensity / 1.5,
                                    v -> "%" + ((int) Math.round((v * 1.5) * 100.0)),
                                    v -> {
                                        cfg.bloomIntensity = (float) (v * 1.5);
                                        cfg.applyToEngine();
                                    },
                                    "Otomatik pozlama ile uyumlu optik HDR ışık halesi şiddetini kontrol eder.",
                                    hoverSetter
                            ),
                            y -> new CyberSwitchWidget(
                                    childLeft, y, childWidth, 20,
                                    Component.literal("Vinyet"),
                                    cfg.vignetteEnabled,
                                    val -> { cfg.vignetteEnabled = val; cfg.applyToEngine(); },
                                    "Ekran kenarlarındaki atmosferik optik karartma efektini açıp kapatır.",
                                    hoverSetter
                            ),
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "Vinyet Karartma Şiddeti",
                                    (cfg.vignetteStrength - 0.01) / 0.34,
                                    v -> "%" + ((int) Math.round((0.01 + v * 0.34) * 100.0)),
                                    v -> {
                                        cfg.vignetteStrength = (float) (0.01 + v * 0.34);
                                        cfg.applyToEngine();
                                    },
                                    "Vinyet açıkken ekran köşelerine uygulanan optik düşüm şiddetini belirler.",
                                    hoverSetter
                            )
                    ));

            addTreeGroup("cat2_post_effects", "Yaratıcı Post-Effects (Retro / CRT / Korku / Termal / Sinema)", false,
                    "Tek dosyalı GPU post_effects.comp shader'ı ile 11 önayar ve 25'ten fazla ince ayarlanabilir görsel efekt.",
                    contentLeft, contentWidth, childLeft, childWidth, rowH, cursorY, hoverSetter, List.of(
                            y -> new CyberDropdownWidget(
                                    childLeft, y, childWidth, 20,
                                    "Post-Effect Önayar Modu",
                                    List.of(
                                            "Özel / Kapalı",
                                            "Retro 16-Bit",
                                            "Tüplü TV (CRT)",
                                            "Griölçek Noir",
                                            "Korku Oyunu",
                                            "VHS Kaset",
                                            "Gece Görüşü (NVG)",
                                            "Nostaljik Sepia",
                                            "Termal Kamera",
                                            "GameBoy DMG 4-Ton",
                                            "Rüya / Pastel Sis",
                                            "Siberpunk Neon"
                                    ),
                                    cfg.postPresetMode,
                                    idx -> {
                                        cfg.postPresetMode = idx;
                                        cfg.applyToEngine();
                                    },
                                    "Hazır görsel stil önayarını seçer veya Özel modda aşağıdaki her parametreyi serbestçe karıştırır.",
                                    hoverSetter
                            ),
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "Retro Filtre Gücü",
                                    cfg.postRetroStrength,
                                    v -> "%" + ((int) Math.round(v * 100.0)),
                                    v -> {
                                        cfg.postRetroStrength = v.floatValue();
                                        cfg.applyToEngine();
                                    },
                                    "4x4 Bayer ordered dithering, pikselizasyon ve palet sıkıştırma şiddeti.",
                                    hoverSetter
                            ),
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "Retro Piksel Boyutu",
                                    (cfg.postRetroPixelSize - 1.0) / 15.0,
                                    v -> ((int) Math.round(1.0 + v * 15.0)) + " px",
                                    v -> {
                                        cfg.postRetroPixelSize = (float) Math.round(1.0 + v * 15.0);
                                        cfg.applyToEngine();
                                    },
                                    "Retro veya GameBoy aktifken piksel blok boyutunu (1-16 px) belirler.",
                                    hoverSetter
                            ),
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "Retro Renk Seviyesi",
                                    (cfg.postRetroColorLevels - 2.0) / 30.0,
                                    v -> ((int) Math.round(2.0 + v * 30.0)) + " Ton",
                                    v -> {
                                        cfg.postRetroColorLevels = (float) Math.round(2.0 + v * 30.0);
                                        cfg.applyToEngine();
                                    },
                                    "Kanal başına kuantize renk basamağı (düşük = sert 8-bit, yüksek = yumuşak 16-bit).",
                                    hoverSetter
                            ),
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "Tüplü TV (CRT) Gücü",
                                    cfg.postCrtStrength,
                                    v -> "%" + ((int) Math.round(v * 100.0)),
                                    v -> {
                                        cfg.postCrtStrength = v.floatValue();
                                        cfg.applyToEngine();
                                    },
                                    "RGB fosfor ızgarası, tarama çizgileri ve CRT tüp efekti genel şiddeti.",
                                    hoverSetter
                            ),
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "CRT Ekran Bombesi",
                                    cfg.postCrtCurvature,
                                    v -> "%" + ((int) Math.round(v * 100.0)),
                                    v -> {
                                        cfg.postCrtCurvature = v.floatValue();
                                        cfg.applyToEngine();
                                    },
                                    "Tüplü ekran camının kenarlara doğru kavislenme (barrel distortion) miktarı.",
                                    hoverSetter
                            ),
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "CRT Tarama Çizgisi (Scanline)",
                                    cfg.postCrtScanline,
                                    v -> "%" + ((int) Math.round(v * 100.0)),
                                    v -> {
                                        cfg.postCrtScanline = v.floatValue();
                                        cfg.applyToEngine();
                                    },
                                    "Yatay katot tarama çizgilerinin koyuluk ve belirginlik şiddeti.",
                                    hoverSetter
                            ),
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "Korku Oyunu Gücü",
                                    cfg.postHorrorIntensity,
                                    v -> "%" + ((int) Math.round(v * 100.0)),
                                    v -> {
                                        cfg.postHorrorIntensity = v.floatValue();
                                        cfg.applyToEngine();
                                    },
                                    "Soğuk solgun renkler, karanlık ezmesi ve gerilim titremesi şiddeti.",
                                    hoverSetter
                            ),
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "Korku Vinyet Darlığı",
                                    cfg.postHorrorVignette,
                                    v -> "%" + ((int) Math.round(v * 100.0)),
                                    v -> {
                                        cfg.postHorrorVignette = v.floatValue();
                                        cfg.applyToEngine();
                                    },
                                    "Korku modunda nabız gibi atan dar tünel vinyetinin kapanma oranını ayarlar.",
                                    hoverSetter
                            ),
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "Griölçek (Black & White)",
                                    cfg.postGrayscaleAmount,
                                    v -> "%" + ((int) Math.round(v * 100.0)),
                                    v -> {
                                        cfg.postGrayscaleAmount = v.floatValue();
                                        cfg.applyToEngine();
                                    },
                                    "Görüntüyü algısal Rec.709 siyah-beyaz tona çevirir.",
                                    hoverSetter
                            ),
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "Nostaljik Sepia",
                                    cfg.postSepiaAmount,
                                    v -> "%" + ((int) Math.round(v * 100.0)),
                                    v -> {
                                        cfg.postSepiaAmount = v.floatValue();
                                        cfg.applyToEngine();
                                    },
                                    "Eski fotoğraf ve sıcak vintage film tonlaması uygular.",
                                    hoverSetter
                            ),
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "Termal Kamera (Kızılötesi)",
                                    cfg.postThermalVision,
                                    v -> "%" + ((int) Math.round(v * 100.0)),
                                    v -> {
                                        cfg.postThermalVision = v.floatValue();
                                        cfg.applyToEngine();
                                    },
                                    "Işık ve yakınlık derinliğine göre Ironbow ısı haritası termal kamera görüntüsü.",
                                    hoverSetter
                            ),
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "GameBoy DMG 4-Ton",
                                    cfg.postGameBoyMode,
                                    v -> "%" + ((int) Math.round(v * 100.0)),
                                    v -> {
                                        cfg.postGameBoyMode = v.floatValue();
                                        cfg.applyToEngine();
                                    },
                                    "Klasik 4 tonlu yeşil GameBoy LCD paleti ve piksel ızgarası.",
                                    hoverSetter
                            ),
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "Gece Görüşü (NVG) Gücü",
                                    cfg.postNightVision,
                                    v -> "%" + ((int) Math.round(v * 100.0)),
                                    v -> {
                                        cfg.postNightVision = v.floatValue();
                                        cfg.applyToEngine();
                                    },
                                    "Yeşil fosfor gece görüşü dürbünü filtresi şiddeti.",
                                    hoverSetter
                            ),
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "Gece Görüşü Kazancı (Gain)",
                                    (cfg.postNightVisionGain - 1.0) / 5.0,
                                    v -> String.format(java.util.Locale.ROOT, "%.1fx", 1.0 + v * 5.0),
                                    v -> {
                                        cfg.postNightVisionGain = (float) (1.0 + v * 5.0);
                                        cfg.applyToEngine();
                                    },
                                    "NVG ışık yükseltme kazancını ayarlar (1.0x .. 6.0x).",
                                    hoverSetter
                            ),
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "VHS Kaset & Glitch",
                                    cfg.postVhsGlitch,
                                    v -> "%" + ((int) Math.round(v * 100.0)),
                                    v -> {
                                        cfg.postVhsGlitch = v.floatValue();
                                        cfg.applyToEngine();
                                    },
                                    "Analog VHS yatay izleme dalgalanması ve karıncalanma yırtılması.",
                                    hoverSetter
                            ),
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "Kromatik Sapma (RGB Kayma)",
                                    cfg.postChromaticAberration,
                                    v -> "%" + ((int) Math.round(v * 100.0)),
                                    v -> {
                                        cfg.postChromaticAberration = v.floatValue();
                                        cfg.applyToEngine();
                                    },
                                    "Kenarlara doğru RGB renk kanallarını mercek sapması gibi ayrıştırır.",
                                    hoverSetter
                            ),
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "Film Grain (Kumlanma)",
                                    cfg.postFilmGrain,
                                    v -> "%" + ((int) Math.round(v * 100.0)),
                                    v -> {
                                        cfg.postFilmGrain = v.floatValue();
                                        cfg.applyToEngine();
                                    },
                                    "Zamansal sinematik film greni şiddeti.",
                                    hoverSetter
                            ),
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "Film Grain Tane Boyutu",
                                    (cfg.postFilmGrainSize - 1.0) / 3.0,
                                    v -> String.format(java.util.Locale.ROOT, "%.1f px", 1.0 + v * 3.0),
                                    v -> {
                                        cfg.postFilmGrainSize = (float) (1.0 + v * 3.0);
                                        cfg.applyToEngine();
                                    },
                                    "Film greni taneciklerinin piksel genişliğini (1-4 px) ayarlar.",
                                    hoverSetter
                            ),
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "Rüya / Orton Soft Parıltı",
                                    cfg.postDreamGlow,
                                    v -> "%" + ((int) Math.round(v * 100.0)),
                                    v -> {
                                        cfg.postDreamGlow = v.floatValue();
                                        cfg.applyToEngine();
                                    },
                                    "Pastel rüya atmosferi ve yumuşak sinematik Orton ışık yayılımı.",
                                    hoverSetter
                            ),
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "Cel / Çizgi Roman Kenar Çizgisi",
                                    cfg.postCelOutline,
                                    v -> "%" + ((int) Math.round(v * 100.0)),
                                    v -> {
                                        cfg.postCelOutline = v.floatValue();
                                        cfg.applyToEngine();
                                    },
                                    "Derinlik ve normal haritasından blok kenarlarına mürekkep konturu çizer.",
                                    hoverSetter
                            ),
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "Cel Kenar Hassasiyeti",
                                    (cfg.postCelThreshold - 0.1) / 1.4,
                                    v -> String.format(java.util.Locale.ROOT, "%.2f", 0.1 + v * 1.4),
                                    v -> {
                                        cfg.postCelThreshold = (float) (0.1 + v * 1.4);
                                        cfg.applyToEngine();
                                    },
                                    "Cel kenar algılama eşiğini ayarlar (düşük = çok detaylı çizgi, yüksek = sadece ana hatlar).",
                                    hoverSetter
                            ),
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "Pop-Art Posterizasyon",
                                    cfg.postPosterizeLevels,
                                    v -> "%" + ((int) Math.round(v * 100.0)),
                                    v -> {
                                        cfg.postPosterizeLevels = v.floatValue();
                                        cfg.applyToEngine();
                                    },
                                    "Renk geçişlerini çizgi roman / afiş tarzı keskin katmanlara ayırır.",
                                    hoverSetter
                            ),
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "Manga / Gazete Halftone",
                                    cfg.postHalftones,
                                    v -> "%" + ((int) Math.round(v * 100.0)),
                                    v -> {
                                        cfg.postHalftones = v.floatValue();
                                        cfg.applyToEngine();
                                    },
                                    "Gölgelere basılı dergi / manga nokta deseni uygular.",
                                    hoverSetter
                            ),
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "Radyal Hız Bulanıklığı",
                                    cfg.postRadialBlur,
                                    v -> "%" + ((int) Math.round(v * 100.0)),
                                    v -> {
                                        cfg.postRadialBlur = v.floatValue();
                                        cfg.applyToEngine();
                                    },
                                    "Merkezden kenarlara aksiyon/sprint hız hissi veren radyal zoom bulanıklığı.",
                                    hoverSetter
                            ),
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "Sinematik Letterbox (2.39:1)",
                                    cfg.postLetterboxAmount,
                                    v -> "%" + ((int) Math.round(v * 100.0)),
                                    v -> {
                                        cfg.postLetterboxAmount = v.floatValue();
                                        cfg.applyToEngine();
                                    },
                                    "Üst ve alt kenara sinemaskop siyah film şeritleri ekler.",
                                    hoverSetter
                            ),
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "Negatif / X-Ray Ters Renk",
                                    cfg.postInvertColors,
                                    v -> "%" + ((int) Math.round(v * 100.0)),
                                    v -> {
                                        cfg.postInvertColors = v.floatValue();
                                        cfg.applyToEngine();
                                    },
                                    "Sahne renklerini fotoğraf negatifi gibi tersine çevirir.",
                                    hoverSetter
                            ),
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "Renk Sıcaklığı (Soğuk <-> Sıcak)",
                                    (cfg.postColorTemp + 1.0) / 2.0,
                                    v -> {
                                        int pct = (int) Math.round((v * 2.0 - 1.0) * 100.0);
                                        return pct == 0 ? "Nötr (0%)" : (pct > 0 ? "+" + pct + "% Sıcak" : pct + "% Soğuk");
                                    },
                                    v -> {
                                        cfg.postColorTemp = (float) (v * 2.0 - 1.0);
                                        cfg.applyToEngine();
                                    },
                                    "Görüntü beyaz dengesini buz mavisi (-%100) ile gün batımı kehribarı (+%100) arasında kaydırır.",
                                    hoverSetter
                            ),
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "Renk Doygunluğu (Saturation)",
                                    cfg.postSaturation / 2.0,
                                    v -> "%" + ((int) Math.round((v * 2.0) * 100.0)),
                                    v -> {
                                        cfg.postSaturation = (float) (v * 2.0);
                                        cfg.applyToEngine();
                                    },
                                    "Genel renk canlılığını ayarlar (%0 = renksiz, %100 = doğal, %200 = aşırı canlı).",
                                    hoverSetter
                            )
                    ));

            addTreeGroup("cat2_block_outline", "Blok Seçim Çerçevesi (Outline RGB / Hex)", false,
                    "Baktığınız bloğun seçim çizgisini RGB gökkuşağı olarak kaydırın veya #RRGGBB Hex renk kodu atayın.",
                    contentLeft, contentWidth, childLeft, childWidth, rowH, cursorY, hoverSetter, List.of(
                            y -> new CyberDropdownWidget(
                                    childLeft, y, childWidth, 20,
                                    "Outline Renk Modu",
                                    List.of("Vanilla (Varsayılan)", "RGB Gökkuşağı Slide", "Özel Hex (#RRGGBB)"),
                                    cfg.blockOutlineMode,
                                    idx -> {
                                        cfg.blockOutlineMode = idx;
                                        cfg.applyToEngine();
                                    },
                                    "Blok seçim çerçevesi için standart siyah, akıcı RGB gökkuşağı veya özel Hex rengi seçer.",
                                    hoverSetter
                            ),
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "RGB Slide Hızı",
                                    (cfg.blockOutlineRgbSpeed - 0.1) / 4.9,
                                    v -> String.format(java.util.Locale.ROOT, "%.1fx", 0.1 + v * 4.9),
                                    v -> {
                                        cfg.blockOutlineRgbSpeed = (float) (0.1 + v * 4.9);
                                        cfg.applyToEngine();
                                    },
                                    "RGB Gökkuşağı Slide aktifken renk döngüsünün akış hızını belirler.",
                                    hoverSetter
                            ),
                            y -> new CyberHexInputWidget(
                                    childLeft, y, childWidth, 20,
                                    "Özel Hex Rengi",
                                    cfg.blockOutlineHex,
                                    hex -> {
                                        cfg.blockOutlineHex = hex;
                                        cfg.applyToEngine();
                                    },
                                    "Tıklayıp 6 haneli Hex renk kodu yazın veya yapıştırın (ör. #00E5FF, #FF5500, #80FF00).",
                                    hoverSetter
                            ),
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "Outline Opaklığı (Alpha)",
                                    (cfg.blockOutlineAlpha - 0.10) / 0.90,
                                    v -> "%" + ((int) Math.round((0.10 + v * 0.90) * 100.0)),
                                    v -> {
                                        cfg.blockOutlineAlpha = (float) (0.10 + v * 0.90);
                                        cfg.applyToEngine();
                                    },
                                    "Özel RGB veya Hex blok seçim çizgisinin görünürlük/opaklık oranını ayarlar.",
                                    hoverSetter
                            )
                    ));

        } else if (activeCategory == 3) {
            boolean hwrtReady = VulkanContext.getInstance().isHardwareRayTracingSupported();
            boolean embreeReady = EmbreeLoader.isLoaded();
            boolean vklReady = VklLoader.isLoaded();
            boolean oidnReady = OidnLoader.isLoaded();

            addTreeGroup("cat3_hybrid_routing", "Hibrit GPU / CPU Aygıt Yönlendirme", true,
                    "Vulkan HWRT, Intel Embree 4, OpenVKL 3D Hacim, oneMKL+TBB Zamanlayıcı, OIDN Fotoğraf Modu ve SPIR-V/JIT seçicileri.",
                    contentLeft, contentWidth, childLeft, childWidth, rowH, cursorY, hoverSetter, List.of(
                            y -> new CyberDropdownWidget(
                                    childLeft, y, childWidth, 20,
                                    "Işın İzleme Aygıtı",
                                    List.of("GPU (Vulkan HWRT)", "Hibrit (GPU + Embree 4)", "CPU Fallback (Embree 4 + Raster)"),
                                    cfg.rayTracingDevice,
                                    idx -> { cfg.rayTracingDevice = idx; cfg.applyToEngine(); },
                                    "Vulkan HWRT (" + (hwrtReady ? "Aktif" : "Yok") + ") / Intel Embree 4 (" + (embreeReady ? "Aktif" : "Yok") + ") gerçek yönlendirme seçicisi.",
                                    hoverSetter
                            ),
                            y -> new CyberDropdownWidget(
                                    childLeft, y, childWidth, 20,
                                    "Hacimsel Öğeler (Volumetrik)",
                                    List.of("GPU (Vulkan Shader)", "Hibrit (GPU + OpenVKL 3D)", "CPU (OpenVKL 3D + TBB)"),
                                    cfg.volumetricDevice,
                                    idx -> { cfg.volumetricDevice = idx; cfg.applyToEngine(); },
                                    "Atmosfer, vadi sisi ve bulut 3B hacmi için Vulkan GPU / Intel OpenVKL 2.0 (" + (vklReady ? "Aktif" : "Prosedürel 3D") + ") seçicisi.",
                                    hoverSetter
                            ),
                            y -> new CyberDropdownWidget(
                                    childLeft, y, childWidth, 20,
                                    "Matematik & Hesaplama Zamanlayıcı",
                                    List.of("Otomatik Hibrit (GPU %85 Eşik)", "CPU Ağırlıklı (oneMKL + TBB)", "GPU Ağırlıklı (Vulkan Compute)"),
                                    cfg.computeMathDevice,
                                    idx -> { cfg.computeMathDevice = idx; cfg.applyToEngine(); },
                                    "Vulkan donanım zaman damgalarıyla DH LOD, OpenVKL ve arka plan işlerini dinamik olarak CPU/GPU arasında dengeler.",
                                    hoverSetter
                            ),
                            y -> new CyberDropdownWidget(
                                    childLeft, y, childWidth, 20,
                                    "Gürültü Giderme (Denoiser)",
                                    List.of("GPU (SVGF 2.0 Dual-History)", "Fotoğraf / Duraklatma (Intel OIDN)"),
                                    cfg.denoiserDevice,
                                    idx -> { cfg.denoiserDevice = idx; cfg.applyToEngine(); },
                                    "Canlı 60+ FPS oyunda GPU SVGF 2.0 çalışır; Fotoğraf Modu yüksek kaliteli ekran görüntülerinde Intel OIDN (" + (oidnReady ? "Aktif" : "Yok") + ") kullanır.",
                                    hoverSetter
                            ),
                            y -> new CyberDropdownWidget(
                                    childLeft, y, childWidth, 20,
                                    "Shader Derleme Modu",
                                    List.of("Sabit SPIR-V Binary Yükle", "Yerinde JIT Derleme"),
                                    cfg.shaderCompileType,
                                    idx -> { cfg.shaderCompileType = idx; cfg.applyToEngine(); },
                                    "Önceden derlenmiş Vulkan 1.4 SPIR-V modülleri ile dinamik shaderc JIT derleme tercihini belirler.",
                                    hoverSetter
                            )
                    ));

            addTreeGroup("cat3_dh_horizon", "Distant Horizons 64x64 Çoklu-LOD Ufuk Sistemi", true,
                    "64x64 blok makro-chunk birimi, 8192 blok azami ufuk, 1..16 lineer LOD, gerçek chunk dışlama maskesi ve doku/geometri kipleri.",
                    contentLeft, contentWidth, childLeft, childWidth, rowH, cursorY, hoverSetter, List.of(
                            y -> new CyberSwitchWidget(
                                    childLeft, y, childWidth, 20,
                                    Component.literal("Distant Horizons 64x64 LOD"),
                                    cfg.dhLodEnabled,
                                    val -> {
                                        cfg.dhLodEnabled = val;
                                        cfg.applyToEngine();
                                    },
                                    "Yüklü gerçek chunk'ların kesinlikle dışında kalan uzak ufukta 64x64 makro-chunk LOD arazisini etkinleştirir.",
                                    hoverSetter
                            ),
                            y -> new CyberDropdownWidget(
                                    childLeft, y, childWidth, 20,
                                    "DH LOD Oluşturma Aygıtı",
                                    List.of("CPU (Embree / TBB Asenkron)", "GPU (Async Compute Shader)"),
                                    cfg.dhLodDevice,
                                    idx -> {
                                        cfg.dhLodDevice = idx;
                                        cfg.applyToEngine();
                                    },
                                    "64x64 DH ufuk hücresi üretimini CPU arka plan iş parçacığında veya Queue 2 GPU Async Compute üzerinde çalıştırır.",
                                    hoverSetter
                            ),
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "DH LOD Seviyesi (Lineer)",
                                    (cfg.dhLodLevels - 1.0) / 15.0,
                                    v -> {
                                        int lvl = 1 + (int) Math.round(v * 15.0);
                                        return "Seviye " + lvl + " / 16";
                                    },
                                    v -> {
                                        cfg.dhLodLevels = 1 + (int) Math.round(v * 15.0);
                                        cfg.applyToEngine();
                                    },
                                    "Uzak ufukta kullanılacak lineer LOD detay basamak sayısını belirler (1..16).",
                                    hoverSetter
                            ),
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "DH LOD Geçiş Eşiği (64x64 Birim)",
                                    (cfg.dhLodTransitionThreshold - 1.0) / 15.0,
                                    v -> {
                                        int th = 1 + (int) Math.round(v * 15.0);
                                        return th + " Makro-Chunk (" + (th * 64) + " Blok)";
                                    },
                                    v -> {
                                        cfg.dhLodTransitionThreshold = 1 + (int) Math.round(v * 15.0);
                                        cfg.applyToEngine();
                                    },
                                    "Her bir LOD halkasının kaç adet 64x64 blokluk makro-chunk sonunda bir üst sadeleştirme seviyesine geçeceğini ayarlar.",
                                    hoverSetter
                            ),
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "DH Ufuk Mesafesi (Blok)",
                                    Math.max(0.0, Math.min(1.0, (cfg.dhLodDistanceBlocks - 256.0) / (8192.0 - 256.0))),
                                    v -> {
                                        int steps = (int) Math.round(v * ((8192 - 256) / 64.0));
                                        int blocks = 256 + steps * 64;
                                        return blocks + " Blok (" + (blocks / 64) + "x 64x64)";
                                    },
                                    v -> {
                                        int steps = (int) Math.round(v * ((8192 - 256) / 64.0));
                                        cfg.dhLodDistanceBlocks = 256 + steps * 64;
                                        cfg.dhLodRadiusChunks = cfg.dhLodDistanceBlocks / 16;
                                        cfg.applyToEngine();
                                    },
                                    "Distant Horizons uzak ufuk çizim yarıçapı (256 .. 8192 blok, 64 blokluk makro-chunk adımlarıyla).",
                                    hoverSetter
                            ),
                            y -> new CyberDropdownWidget(
                                    childLeft, y, childWidth, 20,
                                    "DH Doku Kipi",
                                    List.of("Gerçek KTX2 Mipleri", "Palet Rengi + Mikro Noise"),
                                    cfg.dhLodTextureMode,
                                    idx -> {
                                        cfg.dhLodTextureMode = idx;
                                        cfg.applyToEngine();
                                    },
                                    "Uzak LOD yüzeylerinde gerçek 1K/4K KTX2 PBR mip haritaları veya blok paletine tohumlanmış yüksek FPS prosedürel noise arasında seçim yapar.",
                                    hoverSetter
                            ),
                            y -> new CyberDropdownWidget(
                                    childLeft, y, childWidth, 20,
                                    "DH Geometri Kipi",
                                    List.of("Voxel (Küp Blok)", "Gerçek Arazi Geometrisi (AAA Smooth)"),
                                    cfg.dhLodGeometryMode,
                                    idx -> {
                                        cfg.dhLodGeometryMode = idx;
                                        cfg.applyToEngine();
                                    },
                                    "Uzak ufuk yüzeylerinin basamaklı Voxel veya yumuşak eğimli AAA yükseklik ağı olarak oluşturulmasını seçer.",
                                    hoverSetter
                            )
                    ));

        } else if (activeCategory == 4) {
            addTreeGroup("cat4_aa_filtering", "Kenar Yumuşatma & Doku Süzme", true,
                    "Futuristic Multi-Complex AA (FMCAA), TAA, FXAA, RGSS süper örnekleme, 16x Anizotropik süzme ve RCAS keskinleştirme.",
                    contentLeft, contentWidth, childLeft, childWidth, rowH, cursorY, hoverSetter, List.of(
                            y -> new CyberDropdownWidget(
                                    childLeft, y, childWidth, 20,
                                    "Anti-Aliasing (Kenar Yumuşatma)",
                                    List.of("Kapalı", "TAA (Halton R2)", "FXAA (Kenar Yumuşatma)", "TAA + FXAA", "Futuristic Multi-Complex AA (FMCAA)"),
                                    cfg.aaMode,
                                    idx -> { cfg.aaMode = idx; cfg.applyToEngine(); },
                                    "Kenar kırılmalarını giderir; Futuristic Multi-Complex AA (FMCAA) 6 katmanlı adaptif hibrit yumuşatma uygular.",
                                    hoverSetter
                            ),
                            y -> new CyberDropdownWidget(
                                    childLeft, y, childWidth, 20,
                                    "RGSS (Döndürülmüş Izgara SSAA)",
                                    List.of("Kapalı (1x)", "RGSS 2x Süper Örnekleme", "RGSS 4x Süper Örnekleme"),
                                    cfg.rgssMode,
                                    idx -> { cfg.rgssMode = idx; cfg.applyToEngine(); },
                                    "Döndürülmüş alt-piksel ışın örneklemesiyle çit ve yaprak merdivenlenmesini azaltır.",
                                    hoverSetter
                            ),
                            y -> new CyberDropdownWidget(
                                    childLeft, y, childWidth, 20,
                                    "Eşyönsüz Süzme (Anizotropik)",
                                    List.of("Kapalı (1x)", "2x Anizotropik", "4x Anizotropik", "8x Anizotropik", "16x Anizotropik"),
                                    cfg.anisotropyIndex,
                                    idx -> { cfg.anisotropyIndex = idx; cfg.applyToEngine(); },
                                    "Eğik açılı zemin ve blok dokularının uzaktaki keskinliğini korur.",
                                    hoverSetter
                            ),
                            y -> new CyberDropdownWidget(
                                    childLeft, y, childWidth, 20,
                                    "Doku Süzme Modu",
                                    List.of("En Yakın (Piksel)", "Bilinear", "Trilinear (Mip Blend)"),
                                    cfg.textureFilterMode,
                                    idx -> { cfg.textureFilterMode = idx; cfg.applyToEngine(); },
                                    "Dokular arası piksel ve mipmap geçiş yumuşatma yöntemini seçer.",
                                    hoverSetter
                            ),
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "RCAS Adaptif Keskinleştirme",
                                    cfg.rcasSharpness,
                                    v -> "%" + ((int) Math.round(v * 100.0)),
                                    v -> {
                                        cfg.rcasSharpness = v.floatValue();
                                        cfg.applyToEngine();
                                    },
                                    "Hale oluşturmadan mikro detayları belirginleştiren RCAS keskinleştirme seviyesi.",
                                    hoverSetter
                            )
                    ));

            addTreeGroup("cat4_upscale", "Ölçekleme & Kalite Profili", true,
                    "DLSS/XeSS/NIS/FSR ölçekleme profilleri ve yüksek çözünürlüklü doku iyileştirme.",
                    contentLeft, contentWidth, childLeft, childWidth, rowH, cursorY, hoverSetter, List.of(
                            y -> new CyberDropdownWidget(
                                    childLeft, y, childWidth, 20,
                                    "Yeniden İşleme Tipi",
                                    List.of("NVIDIA DLSS (Streamline)", "Intel XeSS-SR / XeAA", "NIS", "FSR", "Yerel Algoritma", "Kapalı"),
                                    cfg.upscalingType,
                                    idx -> { cfg.upscalingType = idx; cfg.applyToEngine(); },
                                    "Donanım destekli NVIDIA Streamline DLSS, Intel XeSS-SR/XeAA (Reactive Mask ile) veya NIS/FSR/Yerel ölçekleme seçer.",
                                    hoverSetter
                            ),
                            y -> new CyberDropdownWidget(
                                    childLeft, y, childWidth, 20,
                                    "Yeniden İşleme Modu",
                                    List.of("Kalite", "Dengeli", "Otomatik", "Performans", "Ultra Performans", "Ultra Kalite", "XeAA / DLAA (Native)"),
                                    cfg.upscalingMode,
                                    idx -> { cfg.upscalingMode = idx; cfg.applyToEngine(); },
                                    "Ölçekleme kalitesi ile FPS arasındaki hedef dengeyi ayarlar (XeAA/DLAA doğal 1.0x çözünürlükte çalışır).",
                                    hoverSetter
                            ),
                            y -> new CyberDropdownWidget(
                                    childLeft, y, childWidth, 20,
                                    "Kalite Profili",
                                    List.of("Sinematik Ultra", "Dengeli Hibrit", "Keskin Performans", "Standart"),
                                    cfg.qualityImprovementMode,
                                    idx -> { cfg.qualityImprovementMode = idx; cfg.applyToEngine(); },
                                    "Skia 2D ve HDR ton eğrisi için genel netlik/kalite profilini seçer.",
                                    hoverSetter
                            ),
                            y -> new CyberSwitchWidget(
                                    childLeft, y, childWidth, 20,
                                    Component.literal("Yüksek Çöz. Doku İyileştirme"),
                                    cfg.highResTextureEnhance,
                                    val -> { cfg.highResTextureEnhance = val; cfg.applyToEngine(); },
                                    "Yüksek çözünürlüklü dokularda kenar korumalı keskinleştirmeyi açar.",
                                    hoverSetter
                            )
                    ));

            boolean vkll2Ready = VulkanContext.getInstance().isLowLatency2Supported();
            String xellStatus = net.chiretallyn.jing_zero.vulkan.VulkanXessUpscaler.getInstance().getXellStatusLabel();
            var slBridge = net.chiretallyn.jing_zero.vulkan.VulkanDlssUpscaler.getInstance();
            addTreeGroup("cat4_low_latency_streamline", "Düşük Gecikme (XeLL / Reflex / VKLL2) & Streamline / XeSS", true,
                    "Intel XeLL, NVIDIA Reflex / VK_NV_low_latency2, DLSS-RR, DLSS-G, DeepDVC ve XeSS Vulkan ince ayarları.",
                    contentLeft, contentWidth, childLeft, childWidth, rowH, cursorY, hoverSetter, List.of(
                            y -> new CyberDropdownWidget(
                                    childLeft, y, childWidth, 20,
                                    "Düşük Gecikme Modu (Low Latency)",
                                    List.of("Kapalı", "Açık (Reflex / VKLL2 / XeLL)", "Açık + Boost (En Düşük Gecikme)"),
                                    cfg.lowLatencyMode,
                                    idx -> { cfg.lowLatencyMode = idx; cfg.applyToEngine(); },
                                    "Giriş-ekran gecikmesini azaltır. VK_NV_low_latency2: " + (vkll2Ready ? "Aktif" : "Yok") + " | XeLL: " + xellStatus,
                                    hoverSetter
                            ),
                            y -> new CyberDropdownWidget(
                                    childLeft, y, childWidth, 20,
                                    "Düşük Gecikme Sağlayıcı (Reflex / XeLL)",
                                    List.of("Otomatik (VKLL2 / Reflex / XeLL)", "NVIDIA Reflex / VK_NV_low_latency2", "Intel XeLL (Vulkan)"),
                                    cfg.lowLatencyProvider,
                                    idx -> { cfg.lowLatencyProvider = idx; cfg.applyToEngine(); },
                                    "NVIDIA kartlarda donanımsal VK_NV_low_latency2 + Reflex/PCL, Intel GPU veya XeLL seçiminde " + xellStatus + " kullanılır.",
                                    hoverSetter
                            ),
                            y -> new CyberSwitchWidget(
                                    childLeft, y, childWidth, 20,
                                    Component.literal("DLSS Ray Reconstruction (DLSS-RR)"),
                                    cfg.dlssRayReconstruction,
                                    val -> { cfg.dlssRayReconstruction = val; cfg.applyToEngine(); },
                                    "NVIDIA Streamline sl.dlss_d (SL_FEATURE_DLSS_RR) yapay zeka ışın izleme gürültü gidericisini etkinleştirir (Destek: "
                                            + (slBridge.isDlssRrSupported() ? "Aktif" : "Otomatik Fallback") + ").",
                                    hoverSetter
                            ),
                            y -> new CyberDropdownWidget(
                                    childLeft, y, childWidth, 20,
                                    "DLSS Frame Generation (DLSS-G)",
                                    List.of("Kapalı", "Açık (2x — RTX 40/50)"),
                                    cfg.dlssFrameGenMode,
                                    idx -> { cfg.dlssFrameGenMode = idx; cfg.applyToEngine(); },
                                    "NVIDIA Streamline sl.dlss_g (SL_FEATURE_DLSS_G) yapay zeka kare üretimi (RTX 40/50 gerektirir; destek yoksa güvenle atlanır).",
                                    hoverSetter
                            ),
                            y -> new CyberSwitchWidget(
                                    childLeft, y, childWidth, 20,
                                    Component.literal("NVIDIA DeepDVC (AI Renk Canlılığı)"),
                                    cfg.deepDvcEnabled,
                                    val -> { cfg.deepDvcEnabled = val; cfg.applyToEngine(); },
                                    "NVIDIA Streamline sl.deepdvc (SL_FEATURE_DEEPDVC) sahne uyarlamalı yapay zeka renk canlılığı filtresini açar.",
                                    hoverSetter
                            ),
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "DeepDVC Yoğunluk (Intensity)",
                                    cfg.deepDvcIntensity,
                                    v -> "%" + ((int) Math.round(v * 100.0)),
                                    v -> { cfg.deepDvcIntensity = v.floatValue(); cfg.applyToEngine(); },
                                    "NVIDIA DeepDVC yapay zeka canlılık şiddeti (%0 .. %100).",
                                    hoverSetter
                            ),
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "DeepDVC Doygunluk Artışı",
                                    cfg.deepDvcSaturationBoost,
                                    v -> "%" + ((int) Math.round(v * 100.0)),
                                    v -> { cfg.deepDvcSaturationBoost = v.floatValue(); cfg.applyToEngine(); },
                                    "NVIDIA DeepDVC soluk gölgelerde renk doygunluğu güçlendirme düzeyi.",
                                    hoverSetter
                            ),
                            y -> new CyberDropdownWidget(
                                    childLeft, y, childWidth, 20,
                                    "XeSS Ağ Modeli (Vulkan Network Model)",
                                    List.of("KPSS (Standart / Önerilen)", "SPLAT (Alternatif)", "Model 3 (Deneysel)"),
                                    Math.max(0, Math.min(2, cfg.xessNetworkModel)),
                                    idx -> { cfg.xessNetworkModel = idx; cfg.applyToEngine(); },
                                    "Intel libxess.dll içindeki xessSelectNetworkModel sinir ağı profilini seçer.",
                                    hoverSetter
                            ),
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "XeSS Reaktif Maske Eşiği",
                                    (cfg.xessResponsiveMaskMax - 0.10) / 0.90,
                                    v -> "%" + ((int) Math.round((0.10 + v * 0.90) * 100.0)),
                                    v -> {
                                        cfg.xessResponsiveMaskMax = (float) (0.10 + v * 0.90);
                                        cfg.applyToEngine();
                                    },
                                    "xessSetMaxResponsiveMaskValue ile su, yaprak ve ışık geçişlerinde hayaletlenme (ghosting) engelleme agresifliğini ayarlar.",
                                    hoverSetter
                            )
                    ));
        }

        int totalRowsH = Math.max(0, cursorY[0] - 48);
        int visibleRowsH = Math.max(24, (this.height - 16) - 48);
        this.maxScroll = Math.max(0, totalRowsH - visibleRowsH);
        updateScrolledWidgetPositions();
    }

    @FunctionalInterface
    private interface WidgetAtYFactory {
        AbstractWidget create(int y);
    }

    private void addTreeGroup(
            String groupId,
            String title,
            boolean defaultOpen,
            String description,
            int contentLeft,
            int contentWidth,
            int childLeft,
            int childWidth,
            int rowH,
            int[] cursorY,
            Consumer<String> hoverSetter,
            List<WidgetAtYFactory> childFactories) {
        boolean expanded = isGroupExpanded(groupId, defaultOpen);
        CyberCollapsibleGroupWidget header = new CyberCollapsibleGroupWidget(
                contentLeft,
                cursorY[0],
                contentWidth,
                21,
                groupId,
                title,
                childFactories.size(),
                expanded,
                () -> toggleGroup(groupId, defaultOpen),
                description,
                hoverSetter
        );
        registerRightWidget(header);
        cursorY[0] += 25;

        List<AbstractWidget> children = new ArrayList<>();
        if (expanded) {
            for (WidgetAtYFactory factory : childFactories) {
                AbstractWidget child = factory.create(cursorY[0]);
                registerRightWidget(child);
                children.add(child);
                cursorY[0] += rowH;
            }
            cursorY[0] += 4; // Breath spacing after an expanded tree block
        } else {
            cursorY[0] += 2;
        }
        activeTreeGroups.add(new TreeGroupRecord(header, children));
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

    /**
     * Renders YouTube-comment-style vertical tree trunk + horizontal left-to-right branch arms
     * descending cleanly from the expanded circle node of each {@link CyberCollapsibleGroupWidget}
     * to every visible child setting row.
     */
    private void renderTreeConnectorsSkia(Skia2DRenderer skia) {
        int viewTop = 44;
        int viewBot = this.height - 10;
        int trunkColor = JZVideoPalette.PALETTE_003D7D;
        int branchAccent = JZVideoPalette.PALETTE_17458F;
        int nodeDotColor = JZVideoPalette.PALETTE_8D8477;

        for (TreeGroupRecord group : activeTreeGroups) {
            if (!group.header().isExpanded() || group.children().isEmpty()) {
                continue;
            }
            float trunkX = group.header().getTreeAnchorX();
            float headerCircleBottom = group.header().getTreeAnchorBottomY();
            float trunkStartY = Math.max(viewTop + 1.0f, headerCircleBottom);
            float lastVisibleChildMidY = -1.0f;

            for (AbstractWidget child : group.children()) {
                if (!child.visible) continue;
                float childMidY = child.getY() + child.getHeight() * 0.5f;
                if (childMidY >= viewTop && childMidY <= viewBot) {
                    lastVisibleChildMidY = Math.max(lastVisibleChildMidY, childMidY);
                }
            }

            if (lastVisibleChildMidY < trunkStartY) {
                continue;
            }

            // Main vertical tree trunk descending from the bottom of the expanded circle node
            skia.drawVectorLine(trunkX, trunkStartY, trunkX, lastVisibleChildMidY, trunkColor, 1.55f);

            // Individual horizontal branch arms extending from trunk into each visible child setting row
            for (AbstractWidget child : group.children()) {
                if (!child.visible) continue;
                float childMidY = child.getY() + child.getHeight() * 0.5f;
                if (childMidY < viewTop || childMidY > viewBot) continue;

                float branchEndX = child.getX() - 2.0f;
                skia.drawVectorLine(trunkX, childMidY, branchEndX, childMidY, branchAccent, 1.35f);
                // Small crisp elbow joint dot on the trunk
                skia.drawVectorCircle(trunkX, childMidY, 1.6f, nodeDotColor, 0, 0f);
            }
        }
    }

    @Override
    public void render(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
        int leftWidth = computeLeftPanelWidth();

        Skia2DRenderer skia = Skia2DRenderer.getInstance();
        if (skia.isVectorUiReady()) {
            JZMenuChrome.renderSkiaChrome(
                    skia,
                    this.width,
                    this.height,
                    leftWidth,
                    "Görüntü Ayarları",
                    "Yapılandırma Alanı",
                    CATEGORIES[activeCategory],
                    CATEGORIES,
                    activeCategory,
                    currentDescription,
                    ACTION_LABELS,
                    mouseX,
                    mouseY);

            // YOUTUBE-STYLE TREE CONNECTORS BEHIND EXPANDED GROUP CHILDREN
            renderTreeConnectorsSkia(skia);

            // RIGHT PANEL WIDGETS + SCROLLBAR + DROPDOWN OVERLAYS
            super.render(guiGraphics, mouseX, mouseY, partialTick);

            JZMenuChrome.renderScrollbarSkia(skia, this.width, this.height, scrollOffset, maxScroll);

            for (CyberDropdownWidget drop : openDropdowns) {
                drop.renderDropdownOverlay(guiGraphics, mouseX, mouseY);
            }
            return;
        }

        // Fallback path before Skia root surface init
        JZMenuChrome.renderFallbackChrome(
                guiGraphics,
                this.font,
                this.width,
                this.height,
                leftWidth,
                "Görüntü Ayarları",
                "Yapılandırma Alanı",
                CATEGORIES[activeCategory],
                CATEGORIES,
                activeCategory,
                currentDescription,
                ACTION_LABELS);
        super.render(guiGraphics, mouseX, mouseY, partialTick);
        for (CyberDropdownWidget drop : openDropdowns) {
            drop.renderDropdownOverlay(guiGraphics, mouseX, mouseY);
        }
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
            // Visuals rendered exclusively via Skia2DRenderer vector cards
        }
    }
}
