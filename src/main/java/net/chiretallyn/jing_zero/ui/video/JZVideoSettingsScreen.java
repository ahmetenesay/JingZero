package net.chiretallyn.jing_zero.ui.video;

import net.minecraft.client.Minecraft;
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
 * JingZero Video Settings Screen.
 * <p>
 * Completely rebuilt with Skia architecture and strict 37-color palette consisting exclusively
 * of Acacia Wood Bark and Dark Diamond Blue color groups:
 * <ul>
 *   <li>Full-height left panel (1/4.5 of screen width, acacia bark background, blue pale text)</li>
 *   <li>'Görüntü Ayarları' title with floating top separator</li>
 *   <li>Category list, active setting description box with fading gradient, floating bottom separator</li>
 *   <li>4 action buttons: 'Kaydet', 'Kaydet & Çık', 'Geri Al', 'Çık'</li>
 *   <li>Right panel: 'Yapılandırma Alanı' with the darkest acacia bark title and light acacia separator</li>
 *   <li>Switches with '0 |' text, slidebars with active blue/inactive acacia split, and contoured dropdowns</li>
 * </ul>
 */
public class JZVideoSettingsScreen extends Screen {

    private final Screen parent;
    private final Options options;

    // Active Category (0 = Genel & Çözünürlük, 1 = İşleme & Performans, 2 = Grafik & Dünya, 3 = Kalite & Yeniden İşleme)
    private int activeCategory = 0;
    private String currentDescription = "Bir ayarın üzerine gelerek detaylı açıklamasını buradan görüntüleyebilirsiniz.";

    private final List<AbstractWidget> categoryWidgets = new ArrayList<>();
    private final List<CyberDropdownWidget> openDropdowns = new ArrayList<>();

    // Setting Stubs State
    private static int shaderCompileType = 0;      // 0 = Sabit Binary Yükle, 1 = Yerinde JIT
    private static int resolutionIndex = 0;        // 0 = 1920x1080 (16:9), 1 = 2560x1440 (2K), 2 = 3840x2160 (4K), 3 = Geçerli Pencere
    private static int cloudType = 0;              // 0 = Gerçekçi, 1 = Voxel, 2 = Kapalı
    private static int liquidType = 0;             // 0 = Gerçekçi, 1 = Voxel
    private static boolean vignetteEnabled = true; // Vinyet
    private static int shaderType = 2;             // 0 = Basic, 1 = Klasik, 2 = Vibrant, 3 = Gerçekçi
    private static int shaderCategory = 0;         // 0 = Donanımsal Işın İzleme, 1 = Yazılımsal Yol İzleme, 2 = Rasterizasyon
    private static int qualityImprovementMode = 0; // 0 = Matematik Katalog #01, 1 = #02, 2 = #03, 3 = Standart
    private static int upscalingType = 0;          // 0 = DLSS, 1 = XeSS, 2 = NIS, 3 = FSR, 4 = Yerel Algoritma, 5 = Kapalı
    private static int upscalingMode = 0;          // 0 = Kalite, 1 = Dengeli, 2 = Otomatik, 3 = Performans, 4 = Ultra Performans
    private static int dynamicBlockDistance = 16;  // Dinamik Bloklar İşleme Azami Mesafesi
    private static boolean highResTextureEnhance = true; // Yüksek Çözünürlüklü Dokularda Kalite İyileştirme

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
        categoryWidgets.clear();
        openDropdowns.clear();

        int leftWidth = (int) (this.width / 4.5f);
        int rightLeft = leftWidth;
        int rightWidth = this.width - leftWidth;

        // ─────────────────────────────────────────────────────────────────
        // LEFT PANEL BUTTONS: 4 ACTION BUTTONS AT BOTTOM
        // ─────────────────────────────────────────────────────────────────
        int btnPad = 8;
        int btnH = 18;
        int btnW = (leftWidth - (btnPad * 3)) / 2;
        int btnY1 = this.height - (btnH * 2) - 14;
        int btnY2 = this.height - btnH - 8;

        // 'Kaydet'
        addRenderableWidget(createPaletteButton(
                btnPad, btnY1, btnW, btnH, "Kaydet",
                btn -> options.save()
        ));

        // 'Kaydet & Çık'
        addRenderableWidget(createPaletteButton(
                btnPad * 2 + btnW, btnY1, btnW, btnH, "Kaydet & Çık",
                btn -> {
                    options.save();
                    if (minecraft != null) minecraft.setScreen(parent);
                }
        ));

        // 'Geri Al'
        addRenderableWidget(createPaletteButton(
                btnPad, btnY2, btnW, btnH, "Geri Al",
                btn -> {
                    options.load();
                    rebuildUI();
                }
        ));

        // 'Çık'
        addRenderableWidget(createPaletteButton(
                btnPad * 2 + btnW, btnY2, btnW, btnH, "Çık",
                btn -> {
                    if (minecraft != null) minecraft.setScreen(parent);
                }
        ));

        // ─────────────────────────────────────────────────────────────────
        // LEFT PANEL: CATEGORY BUTTONS
        // ─────────────────────────────────────────────────────────────────
        String[] categories = {
                "Genel & Çözünürlük",
                "İşleme & Performans",
                "Grafik & Dünya",
                "Kalite & Yeniden İşleme"
        };

        int catStartY = 46;
        int catH = 22;
        int catGap = 4;
        for (int i = 0; i < categories.length; i++) {
            final int catIdx = i;
            Button catBtn = Button.builder(
                    Component.literal(categories[i]),
                    btn -> {
                        this.activeCategory = catIdx;
                        rebuildUI();
                    }
            ).bounds(btnPad, catStartY + (i * (catH + catGap)), leftWidth - (btnPad * 2), catH).build();
            addRenderableWidget(catBtn);
        }

        // ─────────────────────────────────────────────────────────────────
        // RIGHT PANEL: POPULATE ACTIVE CATEGORY CONTROLS
        // ─────────────────────────────────────────────────────────────────
        int contentLeft = rightLeft + 24;
        int contentWidth = rightWidth - 48;
        int rowStartY = 54;
        int rowH = 26;
        int row = 0;

        java.util.function.Consumer<String> hoverSetter = desc -> this.currentDescription = desc;

        if (activeCategory == 0) {
            // ─── KATEGORİ 1: GENEL & ÇÖZÜNÜRLÜK ───

            // 1. Ekran Çözünürlüğü (Dropdown)
            CyberDropdownWidget resDrop = new CyberDropdownWidget(
                    contentLeft, rowStartY + (row++ * rowH), contentWidth, 20,
                    "Ekran Çözünürlüğü",
                    List.of("1920x1080 (16:9)", "2560x1440 (2K)", "3840x2160 (4K)", "Geçerli Pencere"),
                    resolutionIndex,
                    idx -> resolutionIndex = idx,
                    "Tam ekran veya pencereli modda oyunun işleneceği fiziksel çözünürlüğü belirler.",
                    hoverSetter
            );
            registerRightWidget(resDrop);

            // 2. GUI Ölçeği (Dropdown)
            int curGui = options.guiScale().get();
            CyberDropdownWidget guiDrop = new CyberDropdownWidget(
                    contentLeft, rowStartY + (row++ * rowH), contentWidth, 20,
                    "GUI Ölçeği",
                    List.of("Otomatik", "1x", "2x", "3x", "4x"),
                    curGui,
                    idx -> {
                        options.guiScale().set(idx);
                        if (minecraft != null) minecraft.resizeDisplay();
                    },
                    "Kullanıcı arayüzü pencereleri, metinler ve butonların görüntü boyut oranını ayarlar.",
                    hoverSetter
            );
            registerRightWidget(guiDrop);

            // 3. Dikey Eşitleme (V-Sync) (Switch)
            CyberSwitchWidget vsyncSwitch = new CyberSwitchWidget(
                    contentLeft, rowStartY + (row++ * rowH), contentWidth, 20,
                    Component.literal("Dikey Eşitleme (V-Sync)"),
                    options.enableVsync().get(),
                    val -> {
                        options.enableVsync().set(val);
                        if (minecraft != null && minecraft.getWindow() != null) {
                            minecraft.getWindow().updateVsync(val);
                        }
                    },
                    "Ekran kartı kare üretim hızını monitörün tazeleme frekansıyla senkronize ederek ekran yırtılmasını önler.",
                    hoverSetter
            );
            registerRightWidget(vsyncSwitch);

            // 4. Azami Kare Hızı (FPS Limit) (Slider)
            int curFps = options.framerateLimit().get();
            double fpsNorm = curFps >= 260 ? 1.0 : (curFps - 10.0) / 250.0;
            CyberSliderWidget fpsSlider = new CyberSliderWidget(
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
                    "Oyunun saniyede oluşturacağı azami kare sınırını belirleyerek CPU/GPU enerji tüketimini dengeler.",
                    hoverSetter
            );
            registerRightWidget(fpsSlider);

            // 5. Görüş Alanı (FOV) (Slider)
            double curFov = (options.fov().get() - 30.0) / 80.0;
            CyberSliderWidget fovSlider = new CyberSliderWidget(
                    contentLeft, rowStartY + (row++ * rowH), contentWidth, 20,
                    "Görüş Alanı (FOV)",
                    curFov,
                    v -> {
                        int fovVal = (int) Math.round(30 + v * 80);
                        return fovVal == 110 ? "Quake Pro" : fovVal + "°";
                    },
                    v -> {
                        int fovVal = (int) Math.round(30 + v * 80);
                        options.fov().set(fovVal);
                    },
                    "Kameranın yatay görüş açısı genişliğini belirler. Yüksek değerler çevreyi daha geniş gösterir.",
                    hoverSetter
            );
            registerRightWidget(fovSlider);

            // 6. Parlaklık / Gamma (Slider)
            double curGamma = options.gamma().get();
            CyberSliderWidget gammaSlider = new CyberSliderWidget(
                    contentLeft, rowStartY + (row++ * rowH), contentWidth, 20,
                    "Parlaklık / Gamma",
                    curGamma,
                    v -> {
                        int p = (int) Math.round(v * 100);
                        return p <= 0 ? "Karamsar (%0)" : (p >= 100 ? "Parlak (%100)" : "%" + p);
                    },
                    options.gamma()::set,
                    "Karanlık mağaralar ve gece aydınlatmasının görünürlük eğrisini kontrol eder.",
                    hoverSetter
            );
            registerRightWidget(gammaSlider);

        } else if (activeCategory == 1) {
            // ─── KATEGORİ 2: İŞLEME & PERFORMANS ───

            // 1. Arazi Oluşturma Azami Mesafesi (Slider: 2-32 chunks)
            int curDist = options.renderDistance().get();
            double distNorm = (curDist - 2.0) / 30.0;
            CyberSliderWidget distSlider = new CyberSliderWidget(
                    contentLeft, rowStartY + (row++ * rowH), contentWidth, 20,
                    "Arazi Oluşturma Azami Mesafesi",
                    distNorm,
                    v -> ((int) Math.round(2 + v * 30)) + " Chunk",
                    v -> options.renderDistance().set((int) Math.round(2 + v * 30)),
                    "Kameranın etrafında görsel olarak işlenen ve ekrana çizilen azami arazi mesafesi.",
                    hoverSetter
            );
            registerRightWidget(distSlider);

            // 2. Fizik ve Mantık İşleme Azami Mesafesi (Slider: 5-32 chunks)
            int curSim = options.simulationDistance().get();
            double simNorm = (curSim - 5.0) / 27.0;
            CyberSliderWidget simSlider = new CyberSliderWidget(
                    contentLeft, rowStartY + (row++ * rowH), contentWidth, 20,
                    "Fizik ve Mantık İşleme Azami Mesafesi",
                    simNorm,
                    v -> ((int) Math.round(5 + v * 27)) + " Chunk",
                    v -> options.simulationDistance().set((int) Math.round(5 + v * 27)),
                    "Varlıkların yapay zekası, bitki büyümesi ve blok güncellemelerinin aktif işlendiği alan.",
                    hoverSetter
            );
            registerRightWidget(simSlider);

            // 3. Varlık Üretme ve İşleme Azami Mesafesi (Slider: 50% - 500%)
            double curEnt = (options.entityDistanceScaling().get() - 0.5) / 4.5;
            CyberSliderWidget entSlider = new CyberSliderWidget(
                    contentLeft, rowStartY + (row++ * rowH), contentWidth, 20,
                    "Varlık Üretme ve İşleme Azami Mesafesi",
                    curEnt,
                    v -> "%" + ((int) Math.round((0.5 + v * 4.5) * 100)),
                    v -> options.entityDistanceScaling().set(0.5 + v * 4.5),
                    "Canlıların, yaratıkların ve eşyaların ne kadar uzaktan görünür olacağını ölçeklendirir.",
                    hoverSetter
            );
            registerRightWidget(entSlider);

            // 4. Dinamik Bloklar İşleme Azami Mesafesi (Slider: 2 - 32 chunks)
            double dynNorm = (dynamicBlockDistance - 2.0) / 30.0;
            CyberSliderWidget dynSlider = new CyberSliderWidget(
                    contentLeft, rowStartY + (row++ * rowH), contentWidth, 20,
                    "Dinamik Bloklar İşleme Azami Mesafesi",
                    dynNorm,
                    v -> ((int) Math.round(2 + v * 30)) + " Chunk",
                    v -> dynamicBlockDistance = (int) Math.round(2 + v * 30),
                    "Sandık, fırın, flama gibi hareketli blok varlıklarının azami çizim mesafesi.",
                    hoverSetter
            );
            registerRightWidget(dynSlider);

            // 5. Azami Mipmap Seviyeleri (Slider: 0 - 4)
            int curMip = options.mipmapLevels().get();
            CyberSliderWidget mipSlider = new CyberSliderWidget(
                    contentLeft, rowStartY + (row++ * rowH), contentWidth, 20,
                    "Azami Mipmap Seviyeleri",
                    curMip / 4.0,
                    v -> "Seviye " + ((int) Math.round(v * 4)),
                    v -> options.mipmapLevels().set((int) Math.round(v * 4)),
                    "Uzak dokulardaki kumlanmayı azaltan önceden küçültülmüş doku filtreleme seviyesi.",
                    hoverSetter
            );
            registerRightWidget(mipSlider);

            // 6. Partikülleri İşle (Dropdown: Tümü / Azaltılmış / Asgari)
            ParticleStatus curPart = options.particles().get();
            int partIdx = curPart == ParticleStatus.ALL ? 0 : (curPart == ParticleStatus.DECREASED ? 1 : 2);
            CyberDropdownWidget partDrop = new CyberDropdownWidget(
                    contentLeft, rowStartY + (row++ * rowH), contentWidth, 20,
                    "Partikülleri İşle",
                    List.of("Tümü", "Azaltılmış", "Asgari"),
                    partIdx,
                    idx -> {
                        ParticleStatus next = idx == 0 ? ParticleStatus.ALL : (idx == 1 ? ParticleStatus.DECREASED : ParticleStatus.MINIMAL);
                        options.particles().set(next);
                    },
                    "Dünyada oluşturulan duman, patlama, büyü ve ortam partiküllerinin yoğunluk seviyesi.",
                    hoverSetter
            );
            registerRightWidget(partDrop);

        } else if (activeCategory == 2) {
            // ─── KATEGORİ 3: GRAFİK & DÜNYA ───

            // 1. Shader Tipi (Dropdown: Basic / Klasik / Vibrant / Gerçekçi)
            CyberDropdownWidget stDrop = new CyberDropdownWidget(
                    contentLeft, rowStartY + (row++ * rowH), contentWidth, 20,
                    "Shader Tipi",
                    List.of("Basic", "Klasik", "Vibrant", "Gerçekçi"),
                    shaderType,
                    idx -> shaderType = idx,
                    "Genel atmosfer ve aydınlatma sanatsal tonlama stilini seçer.",
                    hoverSetter
            );
            registerRightWidget(stDrop);

            // 2. Shader Türü (Dropdown: Donanımsal Işın İzleme / Yazılımsal Yol İzleme / Rasterizasyon)
            CyberDropdownWidget scDrop = new CyberDropdownWidget(
                    contentLeft, rowStartY + (row++ * rowH), contentWidth, 20,
                    "Shader Türü",
                    List.of("Donanımsal Işın İzleme", "Yazılımsal Yol İzleme", "Rasterizasyon"),
                    shaderCategory,
                    idx -> shaderCategory = idx,
                    "Işıklandırma hesaplama mimarisi: Donanım RTX/Vulkan RT, Yazılımsal Compute veya Standart Rasterizasyon.",
                    hoverSetter
            );
            registerRightWidget(scDrop);

            // 3. Shader Derleme Türü (Dropdown: Sabit Binary Yükle / Yerinde JIT)
            CyberDropdownWidget sctDrop = new CyberDropdownWidget(
                    contentLeft, rowStartY + (row++ * rowH), contentWidth, 20,
                    "Shader Derleme Türü",
                    List.of("Sabit Binary Yükle", "Yerinde JIT"),
                    shaderCompileType,
                    idx -> shaderCompileType = idx,
                    "SPIR-V shader'larının önceden derlenmiş binary olarak mı yoksa çalışma anında JIT mi yükleneceğini belirler.",
                    hoverSetter
            );
            registerRightWidget(sctDrop);

            // 4. Bulut Tipi (Dropdown: Gerçekçi / Voxel / Kapalı)
            CyberDropdownWidget cloudDrop = new CyberDropdownWidget(
                    contentLeft, rowStartY + (row++ * rowH), contentWidth, 20,
                    "Bulut Tipi",
                    List.of("Gerçekçi", "Voxel", "Kapalı"),
                    cloudType,
                    idx -> cloudType = idx,
                    "Gökyüzündeki bulutların geometrik ve hacimsel çizim modelini seçer.",
                    hoverSetter
            );
            registerRightWidget(cloudDrop);

            // 5. Sıvı Tipi (Dropdown: Gerçekçi / Voxel)
            CyberDropdownWidget liquidDrop = new CyberDropdownWidget(
                    contentLeft, rowStartY + (row++ * rowH), contentWidth, 20,
                    "Sıvı Tipi",
                    List.of("Gerçekçi", "Voxel"),
                    liquidType,
                    idx -> liquidType = idx,
                    "Su ve lav yüzeylerinin dalga simülasyonlu gerçekçi mi yoksa klasik voxel blok şeklinde mi gösterileceğini belirler.",
                    hoverSetter
            );
            registerRightWidget(liquidDrop);

            // 6. Vinyet (Switch: "0 |")
            CyberSwitchWidget vigSwitch = new CyberSwitchWidget(
                    contentLeft, rowStartY + (row++ * rowH), contentWidth, 20,
                    Component.literal("Vinyet"),
                    vignetteEnabled,
                    val -> vignetteEnabled = val,
                    "Ekran kenarlarındaki atmosferik karartma ve sinematik optik derinlik efektini açıp kapatır.",
                    hoverSetter
            );
            registerRightWidget(vigSwitch);

        } else if (activeCategory == 3) {
            // ─── KATEGORİ 4: KALİTE & YENİDEN İŞLEME ───

            // 1. Çözünürlük Ölçeklendirmeli Yeniden İşleme Tipi (Dropdown: DLSS / XeSS / NIS / FSR / Yerel Algoritma / Kapalı)
            CyberDropdownWidget upTypeDrop = new CyberDropdownWidget(
                    contentLeft, rowStartY + (row++ * rowH), contentWidth, 20,
                    "Yeniden İşleme Tipi",
                    List.of("DLSS", "XeSS", "NIS", "FSR", "Yerel Algoritma", "Kapalı"),
                    upscalingType,
                    idx -> upscalingType = idx,
                    "Donanım destekli yapay zeka veya uzamsal süper çözünürlük ölçeklendirme algoritması.",
                    hoverSetter
            );
            registerRightWidget(upTypeDrop);

            // 2. Çözünürlük Ölçeklendirmeli Yeniden İşleme Modu (Dropdown: Kalite / Dengeli / Otomatik / Performans / Ultra Performans)
            CyberDropdownWidget upModeDrop = new CyberDropdownWidget(
                    contentLeft, rowStartY + (row++ * rowH), contentWidth, 20,
                    "Yeniden İşleme Modu",
                    List.of("Kalite", "Dengeli", "Otomatik", "Performans", "Ultra Performans"),
                    upscalingMode,
                    idx -> upscalingMode = idx,
                    "Yeniden işleme algoritmasının giriş çözünürlük katsayısı ve keskinleştirme dengesi.",
                    hoverSetter
            );
            registerRightWidget(upModeDrop);

            // 3. Kalite İyileştirme Modu (Dropdown: Matematik Katalog #01 / #02 / #03 / Standart)
            CyberDropdownWidget qimDrop = new CyberDropdownWidget(
                    contentLeft, rowStartY + (row++ * rowH), contentWidth, 20,
                    "Kalite İyileştirme Modu",
                    List.of("Matematik Katalog #01", "Matematik Katalog #02", "Matematik Katalog #03", "Standart"),
                    qualityImprovementMode,
                    idx -> qualityImprovementMode = idx,
                    "Intel oneMKL ve Panama FFM destekli gelişmiş matrisel doku ve filtreleme katalog profili.",
                    hoverSetter
            );
            registerRightWidget(qimDrop);

            // 4. Yüksek Çözünürlüklü Dokularda Kalite İyileştirme Kullan (Switch: "0 |")
            CyberSwitchWidget hrtSwitch = new CyberSwitchWidget(
                    contentLeft, rowStartY + (row++ * rowH), contentWidth, 20,
                    Component.literal("Yüksek Çöz. Doku İyileştirme"),
                    highResTextureEnhance,
                    val -> highResTextureEnhance = val,
                    "128x ve üzeri yüksek çözünürlüklü kaynak paketlerinde kenar korumalı filtreleme ve keskinlik uygular.",
                    hoverSetter
            );
            registerRightWidget(hrtSwitch);
        }
    }

    private void registerRightWidget(AbstractWidget widget) {
        addRenderableWidget(widget);
        categoryWidgets.add(widget);
        if (widget instanceof CyberDropdownWidget cdw) {
            openDropdowns.add(cdw);
        }
    }

    private Button createPaletteButton(int x, int y, int w, int h, String text, Button.OnPress onPress) {
        return Button.builder(Component.literal(text), onPress)
                .bounds(x, y, w, h)
                .build();
    }

    @Override
    public void render(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
        int leftWidth = (int) (this.width / 4.5f);
        int rightLeft = leftWidth;
        int rightWidth = this.width - leftWidth;

        // ─────────────────────────────────────────────────────────────────
        // 1. RIGHT PANEL BACKGROUND: Dark Diamond Blue (BLUE_950)
        // ─────────────────────────────────────────────────────────────────
        guiGraphics.fill(rightLeft, 0, this.width, this.height, JZVideoPalette.BLUE_950);

        // Right Panel Title: "Yapılandırma Alanı" in darkest acacia bark (BARK_900)
        guiGraphics.drawString(
                this.font,
                "Yapılandırma Alanı",
                rightLeft + 24,
                20,
                JZVideoPalette.BARK_900,
                false
        );

        // Right Panel Light Acacia Separator below title (lightest acacia bark: PALETTE_8D8477)
        guiGraphics.fill(rightLeft + 24, 34, this.width - 24, 35, JZVideoPalette.PALETTE_8D8477);

        // ─────────────────────────────────────────────────────────────────
        // 2. LEFT PANEL BACKGROUND: Acacia Wood Bark (PALETTE_241E1F)
        // ─────────────────────────────────────────────────────────────────
        guiGraphics.fill(0, 0, leftWidth, this.height, JZVideoPalette.PALETTE_241E1F);

        // Left Panel Right Border: PALETTE_3C3232
        guiGraphics.fill(leftWidth - 1, 0, leftWidth, this.height, JZVideoPalette.PALETTE_3C3232);

        // Left Panel Title: 'Görüntü Ayarları' in blue pale text (PALETTE_17458F)
        guiGraphics.drawCenteredString(
                this.font,
                "Görüntü Ayarları",
                leftWidth / 2,
                16,
                JZVideoPalette.PALETTE_17458F
        );

        // Top Separator (kenarları boşta: margins 10% on left and right) in Acacia Bark PALETTE_524C40
        int sepPad = (int) (leftWidth * 0.10f);
        guiGraphics.fill(sepPad, 34, leftWidth - sepPad, 35, JZVideoPalette.PALETTE_524C40);

        // Middle Separator below category list
        int midSepY = 160;
        guiGraphics.fill(sepPad, midSepY, leftWidth - sepPad, midSepY + 1, JZVideoPalette.PALETTE_524C40);

        // ─────────────────────────────────────────────────────────────────
        // 3. ACTIVE SETTING DESCRIPTION BOX (GRADIENT FADING INVISIBLE BOX)
        // ─────────────────────────────────────────────────────────────────
        int descBoxTop = midSepY + 8;
        int descBoxBottom = this.height - 62;
        int descBoxH = descBoxBottom - descBoxTop;

        if (descBoxH > 30) {
            // Gradient fading top edge (translucent to invisible)
            for (int g = 0; g < 8; g++) {
                int alpha = (int) (g * 14);
                int gradCol = JZVideoPalette.withAlpha(JZVideoPalette.PALETTE_241E1F, alpha);
                guiGraphics.fill(sepPad, descBoxTop + g, leftWidth - sepPad, descBoxTop + g + 1, gradCol);
            }
            // Interior soft box: PALETTE_2F2829 with gentle alpha
            guiGraphics.fill(sepPad, descBoxTop + 8, leftWidth - sepPad, descBoxBottom - 8,
                    JZVideoPalette.withAlpha(JZVideoPalette.PALETTE_2F2829, 110));
            // Gradient fading bottom edge
            for (int g = 0; g < 8; g++) {
                int alpha = (int) ((7 - g) * 14);
                int gradCol = JZVideoPalette.withAlpha(JZVideoPalette.PALETTE_241E1F, alpha);
                guiGraphics.fill(sepPad, descBoxBottom - 8 + g, leftWidth - sepPad, descBoxBottom - 7 + g, gradCol);
            }

            // Description Header in pale diamond blue (PALETTE_17458F)
            guiGraphics.drawString(
                    this.font,
                    "// AÇIKLAMA",
                    sepPad + 6,
                    descBoxTop + 12,
                    JZVideoPalette.PALETTE_17458F,
                    false
            );

            // Multiline Description text in pale blue (PALETTE_17458F)
            int wrapWidth = leftWidth - (sepPad * 2) - 12;
            List<net.minecraft.util.FormattedCharSequence> lines =
                    this.font.split(Component.literal(currentDescription), wrapWidth);
            int textY = descBoxTop + 26;
            for (int l = 0; l < Math.min(lines.size(), (descBoxH - 36) / 10); l++) {
                guiGraphics.drawString(
                        this.font,
                        lines.get(l),
                        sepPad + 6,
                        textY + (l * 10),
                        JZVideoPalette.PALETTE_17458F,
                        false
                );
            }
        }

        // Bottom Separator above the 4 action buttons (kenarları boşta)
        int botSepY = this.height - 52;
        guiGraphics.fill(sepPad, botSepY, leftWidth - sepPad, botSepY + 1, JZVideoPalette.PALETTE_524C40);

        // ─────────────────────────────────────────────────────────────────
        // 4. RENDER WIDGETS
        // ─────────────────────────────────────────────────────────────────
        super.render(guiGraphics, mouseX, mouseY, partialTick);

        // Style Category Buttons & Action Buttons in left panel
        renderLeftPanelButtonStyles(guiGraphics, mouseX, mouseY);

        // ─────────────────────────────────────────────────────────────────
        // 5. RENDER OPEN DROPDOWN OVERLAYS (Must draw on top of everything)
        // ─────────────────────────────────────────────────────────────────
        for (CyberDropdownWidget drop : openDropdowns) {
            drop.renderDropdownOverlay(guiGraphics, mouseX, mouseY);
        }
    }

    private void renderLeftPanelButtonStyles(GuiGraphics guiGraphics, int mouseX, int mouseY) {
        int leftWidth = (int) (this.width / 4.5f);
        int btnPad = 8;
        int catStartY = 46;
        int catH = 22;
        int catGap = 4;

        // Custom Acacia Bark palette styling for category buttons (all acacia bark tones):
        for (int i = 0; i < 4; i++) {
            int by = catStartY + (i * (catH + catGap));
            int bx = btnPad;
            int bw = leftWidth - (btnPad * 2);
            boolean active = (i == activeCategory);
            boolean hovered = mouseX >= bx && mouseX <= bx + bw && mouseY >= by && mouseY <= by + catH;

            int fillCol = active ? JZVideoPalette.PALETTE_484336 : (hovered ? JZVideoPalette.PALETTE_3C3232 : JZVideoPalette.PALETTE_2F2829);
            int borderCol = active ? JZVideoPalette.PALETTE_7A7164 : (hovered ? JZVideoPalette.PALETTE_524C40 : JZVideoPalette.PALETTE_3C3232);
            int textCol = active ? JZVideoPalette.PALETTE_8D8477 : (hovered ? JZVideoPalette.PALETTE_7B7368 : JZVideoPalette.PALETTE_585349);

            guiGraphics.fill(bx, by, bx + bw, by + catH, fillCol);
            guiGraphics.renderOutline(bx, by, bw, catH, borderCol);

            String[] catNames = {
                    "Genel & Çözünürlük",
                    "İşleme & Performans",
                    "Grafik & Dünya",
                    "Kalite & Yeniden İşleme"
            };
            guiGraphics.drawCenteredString(this.font, catNames[i], bx + bw / 2, by + (catH - 8) / 2, textCol);
        }

        // Custom Acacia Bark palette styling for the 4 action buttons at the bottom:
        int btnH = 18;
        int btnW = (leftWidth - (btnPad * 3)) / 2;
        int btnY1 = this.height - (btnH * 2) - 14;
        int btnY2 = this.height - btnH - 8;

        int[][] btnBounds = {
                { btnPad, btnY1 },
                { btnPad * 2 + btnW, btnY1 },
                { btnPad, btnY2 },
                { btnPad * 2 + btnW, btnY2 }
        };
        String[] btnNames = { "Kaydet", "Kaydet & Çık", "Geri Al", "Çık" };

        for (int b = 0; b < 4; b++) {
            int bx = btnBounds[b][0];
            int by = btnBounds[b][1];
            boolean hovered = mouseX >= bx && mouseX <= bx + btnW && mouseY >= by && mouseY <= by + btnH;

            int fillCol = hovered ? JZVideoPalette.PALETTE_484336 : JZVideoPalette.PALETTE_2F2829;
            int borderCol = hovered ? JZVideoPalette.PALETTE_7A7164 : JZVideoPalette.PALETTE_3C3232;
            int textCol = hovered ? JZVideoPalette.PALETTE_8D8477 : JZVideoPalette.PALETTE_7B7368;

            guiGraphics.fill(bx, by, bx + btnW, by + btnH, fillCol);
            guiGraphics.renderOutline(bx, by, btnW, btnH, borderCol);
            guiGraphics.drawCenteredString(this.font, btnNames[b], bx + btnW / 2, by + (btnH - 8) / 2, textCol);
        }
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        // If an open dropdown was clicked outside its popup, close it
        for (CyberDropdownWidget drop : openDropdowns) {
            if (drop.isOpen()) {
                drop.mouseClicked(mouseX, mouseY, button);
                return true;
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }
}
