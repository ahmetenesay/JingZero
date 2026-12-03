package net.chiretallyn.jing_zero.ui.audio;

import net.chiretallyn.embree.EmbreeLoader;
import net.chiretallyn.jing_zero.audio.JZAudioConfig;
import net.chiretallyn.jing_zero.audio.acoustic.EmbreeAcousticEngine;
import net.chiretallyn.jing_zero.audio.acoustic.EmbreeAcousticRayTracer.EnvironmentMetrics;
import net.chiretallyn.jing_zero.audio.miniaudio.MiniaudioAudioEngine;
import net.chiretallyn.jing_zero.audio.miniaudio.MiniaudioDeviceManager;
import net.chiretallyn.jing_zero.ui.Skia2DRenderer;
import net.chiretallyn.jing_zero.ui.video.CyberCollapsibleGroupWidget;
import net.chiretallyn.jing_zero.ui.video.CyberDropdownWidget;
import net.chiretallyn.jing_zero.ui.video.CyberSliderWidget;
import net.chiretallyn.jing_zero.ui.video.CyberSwitchWidget;
import net.chiretallyn.jing_zero.ui.video.JZVideoPalette;
import net.chiretallyn.miniaudio.MiniaudioLoader;
import net.minecraft.client.Options;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundSource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * JingZero Pure GPU Skia Audio Settings Screen (100% Miniaudio + Embree 4 CPU ART).
 * <p>
 * Cleanly separates:
 * <ul>
 *   <li>Category 0: <b>Ses &amp; Hoparlör Çıkışı</b> (Miniaudio playback device, Auto/2.0/4.0/5.1 Z906/7.1 speaker
 *       topology, sample rate, and Minecraft category volume sliders — zero OpenAL).</li>
 *   <li>Category 1: <b>Miniaudio Uzamsal &amp; Hazır DSP</b> (Native multichannel VBAP panning without mandatory
 *       headphone HRTF, distance attenuation law, Doppler, and manual/static Miniaudio LPF/Delay/Verblib DSP).</li>
 *   <li>Category 2: <b>Embree 4 CPU Akustik (ART)</b> (Strictly CPU Intel Embree 4 acoustic ray tracing
 *       driven by Minecraft's {@code SoundType} &amp; {@code FluidState} classification on a dedicated background worker).</li>
 * </ul>
 */
public class JZAudioSettingsScreen extends Screen {

    private static final String[] CATEGORIES = {
            "Ses & Hoparlör Çıkışı",
            "Miniaudio Uzamsal & DSP",
            "Embree 4 CPU Akustik"
    };

    private static final String[] ACTION_LABELS = {
            "Kaydet", "Kaydet & Çık", "Geri Al", "Çık"
    };

    private static final String DEFAULT_DESCRIPTION =
            "OpenAL %100 devre dışı. Miniaudio çok kanallı ses ve Embree 4 CPU Akustik (ART) ayarlarını incelemek için üzerine gelin.";

    private static final int TREE_INDENT = 24;

    private final Screen parent;
    private final Options options;
    private final JZAudioConfig cfg = JZAudioConfig.getInstance();
    private final Map<String, Boolean> groupExpandedState = new HashMap<>();
    private final List<AbstractWidget> rightWidgets = new ArrayList<>();
    private final List<Integer> rightWidgetBaseY = new ArrayList<>();
    private final Map<AbstractWidget, Supplier<String>> dynamicDescriptions = new IdentityHashMap<>();
    private final List<CyberDropdownWidget> openDropdowns = new ArrayList<>();
    private final List<TreeGroupRecord> activeTreeGroups = new ArrayList<>();
    private final EnumMap<SoundSource, Double> initialSourceVolumes = new EnumMap<>(SoundSource.class);
    private boolean initialShowSubtitles;
    private boolean initialDirectionalAudio;
    private String initialSoundDevice = "";
    private int activeCategory = 0;
    private int scrollOffset = 0;
    private int maxScroll = 0;
    private String lastActionFeedback = null;
    private String currentDescription = DEFAULT_DESCRIPTION;

    public JZAudioSettingsScreen(Screen parent, Options options) {
        super(Component.literal("Ses & Akustik Ayarları"));
        this.parent = parent;
        this.options = options;
        captureVanillaSoundSnapshot();
    }

    private void captureVanillaSoundSnapshot() {
        initialSourceVolumes.clear();
        if (options != null) {
            for (SoundSource src : SoundSource.values()) {
                initialSourceVolumes.put(src, options.getSoundSourceOptionInstance(src).get());
            }
            initialShowSubtitles = options.showSubtitles().get();
            initialDirectionalAudio = options.directionalAudio().get();
            initialSoundDevice = options.soundDevice() != null ? options.soundDevice().get() : "";
        }
    }

    private static String formatSoundSourceName(SoundSource src) {
        return switch (src) {
            case MASTER -> "Ana Ses (Master)";
            case MUSIC -> "Müzik";
            case RECORDS -> "Müzik Kutusu / Plaklar";
            case WEATHER -> "Hava Durumu (Yağmur/Gök)";
            case BLOCKS -> "Bloklar";
            case HOSTILE -> "Düşman Yaratıklar";
            case NEUTRAL -> "Pasif Canlılar";
            case PLAYERS -> "Oyuncular";
            case AMBIENT -> "Ortam & Çevre";
            case VOICE -> "Ses / Konuşma";
        };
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

    private void triggerAudioReloadIfNeeded() {
        if (minecraft != null && minecraft.getSoundManager() != null) {
            minecraft.getSoundManager().reload();
        }
    }

    private void rebuildUI() {
        clearWidgets();
        rightWidgets.clear();
        rightWidgetBaseY.clear();
        dynamicDescriptions.clear();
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
            boolean topologyChanged = cfg.consumeTopologyDirty();
            cfg.save();
            options.save();
            captureVanillaSoundSnapshot();
            if (topologyChanged) {
                triggerAudioReloadIfNeeded();
            }
            this.lastActionFeedback = "Tüm Miniaudio ve Embree CPU ART ses ayarları diske kaydedildi ve canlı uygulandı.";
            this.currentDescription = this.lastActionFeedback;
        }));
        addRenderableWidget(new HitboxButton(btnPad * 2 + btnW, btnY1, btnW, btnH, "Kaydet & Çık", btn -> {
            boolean topologyChanged = cfg.consumeTopologyDirty();
            cfg.save();
            options.save();
            captureVanillaSoundSnapshot();
            if (topologyChanged) {
                triggerAudioReloadIfNeeded();
            }
            if (minecraft != null) minecraft.setScreen(parent);
        }));
        addRenderableWidget(new HitboxButton(btnPad, btnY2, btnW, btnH, "Geri Al", btn -> {
            int prevLayout = cfg.speakerLayout;
            int prevSr = cfg.sampleRateIndex;
            int prevMono = cfg.monoExpansionMode;
            int prevLatency = cfg.maLatencyProfile;
            boolean prevExclusive = cfg.maWasapiExclusive;
            boolean prevResMgr = cfg.maResourceManagerAsync;
            String prevDev = cfg.deviceName;
            String prevOptDev = options.soundDevice() != null ? options.soundDevice().get() : "";
            boolean prevDirectional = options.directionalAudio().get();

            cfg.load();
            Path mcOptionsPath = (minecraft != null && minecraft.gameDirectory != null)
                    ? minecraft.gameDirectory.toPath().resolve("options.txt")
                    : Path.of("options.txt");
            boolean hasOptionsFile = Files.isRegularFile(mcOptionsPath);
            if (hasOptionsFile) {
                options.load();
            } else {
                for (Map.Entry<SoundSource, Double> e : initialSourceVolumes.entrySet()) {
                    options.getSoundSourceOptionInstance(e.getKey()).set(e.getValue());
                }
                options.showSubtitles().set(initialShowSubtitles);
                options.directionalAudio().set(initialDirectionalAudio);
                if (options.soundDevice() != null) {
                    options.soundDevice().set(initialSoundDevice);
                }
            }
            if (!Files.isRegularFile(Path.of("config", "jing_zero_audio.properties"))
                    && options.soundDevice() != null) {
                String optDev = MiniaudioDeviceManager.normalizeDeviceName(options.soundDevice().get());
                if (!optDev.isEmpty()) {
                    cfg.deviceName = optDev;
                }
            }
            if (minecraft != null && minecraft.getSoundManager() != null) {
                for (SoundSource src : SoundSource.values()) {
                    minecraft.getSoundManager().updateSourceVolume(src, options.getSoundSourceVolume(src));
                }
            }
            cfg.applyToEngine();
            String afterOptDev = options.soundDevice() != null ? options.soundDevice().get() : "";
            boolean afterDirectional = options.directionalAudio().get();
            boolean miniaudioTopologyChanged = prevLayout != cfg.speakerLayout
                    || prevSr != cfg.sampleRateIndex
                    || prevMono != cfg.monoExpansionMode
                    || prevLatency != cfg.maLatencyProfile
                    || prevExclusive != cfg.maWasapiExclusive
                    || prevResMgr != cfg.maResourceManagerAsync
                    || !Objects.equals(prevDev, cfg.deviceName);
            boolean mcAudioReloadNeeded = hasOptionsFile
                    && (!Objects.equals(prevOptDev, afterOptDev) || prevDirectional != afterDirectional);
            if (miniaudioTopologyChanged || mcAudioReloadNeeded) {
                triggerAudioReloadIfNeeded();
            }
            this.lastActionFeedback = "Kaydedilmemiş ses ve akustik değişiklikler geri alındı.";
            this.currentDescription = this.lastActionFeedback;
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
                        this.lastActionFeedback = null;
                        this.currentDescription = DEFAULT_DESCRIPTION;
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
        Consumer<String> hoverSetter = desc -> {
        };

        if (activeCategory == 0) {
            List<String> rawDevices = MiniaudioDeviceManager.getAvailableDeviceNames();
            List<String> deviceOptions = new ArrayList<>();
            deviceOptions.add("Otomatik (Sistem Varsayılanı)");
            deviceOptions.addAll(rawDevices);

            String currentDev = MiniaudioDeviceManager.normalizeDeviceName(cfg.deviceName);
            int initialDevIdx = 0;
            if (!currentDev.isEmpty()) {
                for (int i = 0; i < rawDevices.size(); i++) {
                    if (rawDevices.get(i).equalsIgnoreCase(currentDev)) {
                        initialDevIdx = i + 1;
                        break;
                    }
                }
            }

            final int selectedDevIdx = initialDevIdx;

            boolean maLoaded = MiniaudioLoader.isLoaded();
            addTreeGroup("aud_cat0_output", "Çıkış Aygıtı & Hoparlör Düzeni (OpenAL: Kapalı)", true,
                    "Miniaudio 0.11.26 (" + (maLoaded ? "Aktif" : "Yok") + ") ile WASAPI aygıtı ve 2.0 / 5.1 Logitech Z906 / 7.1 hoparlör topolojisi.",
                    contentLeft, contentWidth, childLeft, childWidth, rowH, cursorY, hoverSetter, List.of(
                            y -> new CyberDropdownWidget(
                                    childLeft, y, childWidth, 20,
                                    "Ses Çıkış Aygıtı",
                                    deviceOptions,
                                    selectedDevIdx,
                                    idx -> {
                                        String chosen = (idx <= 0 || idx > rawDevices.size()) ? "" : rawDevices.get(idx - 1);
                                        String prevCfgDev = cfg.deviceName;
                                        String prevOptDev = options.soundDevice().get();
                                        cfg.deviceName = chosen;
                                        options.soundDevice().set(chosen);
                                        cfg.applyToEngine();
                                        // OptionInstance.set() already fires soundManager.reload() when value changes
                                        if (!Objects.equals(prevCfgDev, chosen)
                                                && Objects.equals(prevOptDev, options.soundDevice().get())) {
                                            triggerAudioReloadIfNeeded();
                                        }
                                    },
                                    "Doğrudan Miniaudio üzerinden algılanan sistem ses çıkış uçları. Seçim anında yeniden bağlanır.",
                                    hoverSetter
                            ),
                            y -> new CyberDropdownWidget(
                                    childLeft, y, childWidth, 20,
                                    "Hoparlör Düzeni",
                                    List.of(
                                            "Otomatik (Cihaz Doğal)",
                                            "Stereo (2.0)",
                                            "Quad (4.0)",
                                            "Surround 5.1 (Logitech Z906)",
                                            "Surround 7.1"
                                    ),
                                    cfg.speakerLayout,
                                    idx -> {
                                        if (cfg.speakerLayout != idx) {
                                            cfg.speakerLayout = idx;
                                            cfg.markTopologyDirty();
                                            cfg.applyToEngine();
                                            triggerAudioReloadIfNeeded();
                                        }
                                    },
                                    "Miniaudio mikser çıkış kanal sayısını belirler. Logitech Z906 gibi 5.1 sistemlerde ayrık 6 kanallı VBAP + surround yankı sunar.",
                                    hoverSetter
                            ),
                            y -> new CyberDropdownWidget(
                                    childLeft, y, childWidth, 20,
                                    "Örnekleme Hızı",
                                    List.of("Otomatik", "44100 Hz", "48000 Hz (Önerilen)", "96000 Hz"),
                                    cfg.sampleRateIndex,
                                    idx -> {
                                        if (cfg.sampleRateIndex != idx) {
                                            cfg.sampleRateIndex = idx;
                                            cfg.markTopologyDirty();
                                            cfg.applyToEngine();
                                            triggerAudioReloadIfNeeded();
                                        }
                                    },
                                    "Miniaudio donanım mikseri örnekleme frekansı.",
                                    hoverSetter
                            ),
                            y -> new CyberDropdownWidget(
                                    childLeft, y, childWidth, 20,
                                    "Mono Genişletme Modu",
                                    List.of("Kopyala (Duplicate)", "Ortalama (Varsayılan)", "Yalnız Stereo (L/R)"),
                                    cfg.monoExpansionMode,
                                    idx -> {
                                        if (cfg.monoExpansionMode != idx) {
                                            cfg.monoExpansionMode = idx;
                                            cfg.markTopologyDirty();
                                            cfg.applyToEngine();
                                            triggerAudioReloadIfNeeded();
                                        }
                                    },
                                    "Mono oyun seslerinin çok kanallı hoparlör kurulumuna nasıl dağıtılacağını belirler.",
                                    hoverSetter
                            ),
                            y -> new CyberDropdownWidget(
                                    childLeft, y, childWidth, 20,
                                    "Gecikme Profili (Buffer)",
                                    List.of("Otomatik (OS)", "Dengeli (512 frame)", "Düşük Gecikme (256 frame)", "Ultra Düşük (128 frame)"),
                                    cfg.maLatencyProfile,
                                    idx -> {
                                        if (cfg.maLatencyProfile != idx) {
                                            cfg.maLatencyProfile = idx;
                                            cfg.markTopologyDirty();
                                            cfg.applyToEngine();
                                            triggerAudioReloadIfNeeded();
                                        }
                                    },
                                    "Miniaudio WASAPI donanım arabellek boyutu (periodSizeInFrames). Düşük değerler daha hızlı ses tepkisi sağlar.",
                                    hoverSetter
                            ),
                            y -> new CyberSwitchWidget(
                                    childLeft, y, childWidth, 20,
                                    Component.literal("WASAPI Exclusive Modu"),
                                    cfg.maWasapiExclusive,
                                    val -> {
                                        if (cfg.maWasapiExclusive != val) {
                                            cfg.maWasapiExclusive = val;
                                            cfg.markTopologyDirty();
                                            cfg.applyToEngine();
                                            triggerAudioReloadIfNeeded();
                                        }
                                    },
                                    "Windows mikserini baypas ederek doğrudan donanım erişimi dener; cihaz meşgulse otomatik paylaşımlı moda düşer.",
                                    hoverSetter
                            ),
                            y -> new CyberSwitchWidget(
                                    childLeft, y, childWidth, 20,
                                    Component.literal("Asenkron Resource Manager"),
                                    cfg.maResourceManagerAsync,
                                    val -> {
                                        if (cfg.maResourceManagerAsync != val) {
                                            cfg.maResourceManagerAsync = val;
                                            cfg.markTopologyDirty();
                                            cfg.applyToEngine();
                                            triggerAudioReloadIfNeeded();
                                        }
                                    },
                                    "Miniaudio ma_resource_manager arka plan C iş parçacıklarını (asenkron decode ve bellek paylaşımı) etkinleştirir.",
                                    hoverSetter
                            )
                    ));

            List<WidgetAtYFactory> mixerControls = new ArrayList<>();
            for (SoundSource src : SoundSource.values()) {
                final SoundSource source = src;
                double initialVol = options.getSoundSourceOptionInstance(source).get();
                mixerControls.add(y -> new CyberSliderWidget(
                        childLeft, y, childWidth, 20,
                        formatSoundSourceName(source),
                        initialVol,
                        v -> v <= 0.004 ? "Kapalı" : "%" + Math.round(v * 100.0),
                        v -> {
                            double snapped = v <= 0.004 ? 0.0 : v;
                            options.getSoundSourceOptionInstance(source).set(snapped);
                        },
                        formatSoundSourceName(source) + " kanalı ses şiddeti (%0 - %100).",
                        hoverSetter
                ));
            }
            mixerControls.add(y -> new CyberSwitchWidget(
                    childLeft, y, childWidth, 20,
                    Component.literal("Altyazıları Göster"),
                    options.showSubtitles().get(),
                    val -> options.showSubtitles().set(val),
                    "Oyun içi ses olayları için erişilebilirlik altyazı panelini açar.",
                    hoverSetter
            ));
            mixerControls.add(y -> new CyberSwitchWidget(
                    childLeft, y, childWidth, 20,
                    Component.literal("Yönlü Ses (Directional Audio)"),
                    options.directionalAudio().get(),
                    val -> options.directionalAudio().set(val),
                    "Minecraft'ın yönlü ses (HRTF) uyumluluk anahtarı; JingZero'da çok kanallı panlama Miniaudio VBAP tarafından yönetilir.",
                    hoverSetter
            ));

            addTreeGroup("aud_cat0_mixer", "Ses Kanalları & Altyazılar (Minecraft Karıştırıcı)", true,
                    "Ana ses düzeyi, müzik, bloklar, yaratıklar, çevre ve altyazı kontrolleri.",
                    contentLeft, contentWidth, childLeft, childWidth, rowH, cursorY, hoverSetter, mixerControls);

        } else if (activeCategory == 1) {
            addTreeGroup("aud_cat1_spatial", "Hazır Miniaudio Uzamsal Ses (VBAP + Binaural HRTF + Koniler)", true,
                    () -> {
                        MiniaudioAudioEngine eng = MiniaudioAudioEngine.getInstance();
                        return String.format(Locale.ROOT,
                                "Canlı Çıkış: %.1f dBFS • Hız: %.0f m/s • Grup: %d • %s",
                                eng.getLastMasterPeakDbfs(), eng.getAppliedSpeedOfSound(),
                                eng.getActiveCategoryGroupCount(),
                                eng.isWasapiExclusiveActive() ? "WASAPI Exclusive" : "WASAPI Shared");
                    },
                    contentLeft, contentWidth, childLeft, childWidth, rowH, cursorY, hoverSetter, List.of(
                            y -> new CyberSwitchWidget(
                                    childLeft, y, childWidth, 20,
                                    Component.literal("Çok Kanallı VBAP Uzamsallaştırma"),
                                    cfg.maSpatializationEnabled,
                                    val -> {
                                        cfg.maSpatializationEnabled = val;
                                        cfg.applyToEngine();
                                    },
                                    "Miniaudio'nun yerleşik vektör tabanlı (VBAP) hoparlör yerleşimini etkinleştirir; 5.1 Z906 / 7.1 hoparlörlerde ayrık 3B yön verir.",
                                    hoverSetter
                            ),
                            y -> new CyberSwitchWidget(
                                    childLeft, y, childWidth, 20,
                                    Component.literal("Binaural HRTF (Kulaklık 3B)"),
                                    cfg.maHrtfEnabled,
                                    val -> {
                                        cfg.maHrtfEnabled = val;
                                        cfg.applyToEngine();
                                    },
                                    "Stereo (2.0) kulaklıklarda Brown-Duda kafa gölgesi (ma_biquad_node), Woodworth ITD ve kulak kepçesi yükseklik çentiği (ma_notch_node) uygular.",
                                    hoverSetter
                            ),
                            y -> new CyberSwitchWidget(
                                    childLeft, y, childWidth, 20,
                                    Component.literal("Yönlü Ses Konileri (Sound & Listener Cone)"),
                                    cfg.maSoundConesEnabled,
                                    val -> {
                                        cfg.maSoundConesEnabled = val;
                                        cfg.applyToEngine();
                                    },
                                    "ma_sound_set_cone ve ma_engine_listener_set_cone ile yaratık/oyuncu bakış yönüne ve dinleyici arkasındaki seslere gerçekçi yön zayıflaması uygular.",
                                    hoverSetter
                            ),
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "Dinleyici Arka Koni Zayıflaması",
                                    (cfg.maListenerConeOuterGain - 0.25) / 0.75,
                                    v -> Math.round((0.25 + v * 0.75) * 100.0) + "%",
                                    v -> {
                                        cfg.maListenerConeOuterGain = (float) (0.25 + v * 0.75);
                                        cfg.applyToEngine();
                                    },
                                    "Oyuncunun tam arkasından gelen seslerin kulak kepçesi kaynaklı göreceli şiddeti (%25 - %100).",
                                    hoverSetter
                            ),
                            y -> new CyberDropdownWidget(
                                    childLeft, y, childWidth, 20,
                                    "Mesafe Zayıflama Modeli",
                                    List.of("Yok (Düz)", "Ters (Inverse)", "Doğrusal (Varsayılan)", "Üstel (Exponential)"),
                                    cfg.maAttenuationModel,
                                    idx -> {
                                        cfg.maAttenuationModel = idx;
                                        cfg.applyToEngine();
                                    },
                                    "Ses kaynağından uzaklaştıkça ses şiddetinin düşme eğrisi (ma_attenuation_model).",
                                    hoverSetter
                            ),
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "Mesafe Düşüş Eğimi (Rolloff)",
                                    (cfg.maRolloff - 0.25) / 2.25,
                                    v -> String.format(Locale.ROOT, "%.2fx", 0.25 + v * 2.25),
                                    v -> {
                                        cfg.maRolloff = (float) (0.25 + v * 2.25);
                                        cfg.applyToEngine();
                                    },
                                    "Mesafe zayıflama eğrisinin dikliğini çarpan olarak ayarlar.",
                                    hoverSetter
                            ),
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "Doppler Etkisi Faktörü",
                                    cfg.maDopplerFactor / 2.0,
                                    v -> v < 0.01 ? "Kapalı" : String.format(Locale.ROOT, "%.2fx", v * 2.0),
                                    v -> {
                                        cfg.maDopplerFactor = (float) (v * 2.0);
                                        cfg.applyToEngine();
                                    },
                                    "Hareketli varlıklar, oklar ve hızlı koşuda Miniaudio native Doppler perde kayması uygular (su/lav hızına uyarlanır).",
                                    hoverSetter
                            ),
                            y -> new CyberSwitchWidget(
                                    childLeft, y, childWidth, 20,
                                    Component.literal("3-Bant Parametrik EQ & Materyal Rengi"),
                                    cfg.maMaterialEqEnabled,
                                    val -> {
                                        cfg.maMaterialEqEnabled = val;
                                        cfg.applyToEngine();
                                    },
                                    "ma_loshelf_node, ma_peak_node, ma_hishelf_node, ma_hpf_node, ma_bpf_node ve ma_notch_node ile oda/materyal tınısı ve master EQ uygular.",
                                    hoverSetter
                            ),
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "Master EQ: Bas (Low Shelf 180 Hz)",
                                    (cfg.maEqLowGainDb + 12.0) / 24.0,
                                    v -> String.format(Locale.ROOT, "%+.1f dB", -12.0 + v * 24.0),
                                    v -> {
                                        cfg.maEqLowGainDb = (float) (-12.0 + v * 24.0);
                                        cfg.applyToEngine();
                                    },
                                    "ma_loshelf_node alt frekans bas kazancı (-12 dB .. +12 dB).",
                                    hoverSetter
                            ),
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "Master EQ: Orta (Peak 1 kHz)",
                                    (cfg.maEqMidGainDb + 12.0) / 24.0,
                                    v -> String.format(Locale.ROOT, "%+.1f dB", -12.0 + v * 24.0),
                                    v -> {
                                        cfg.maEqMidGainDb = (float) (-12.0 + v * 24.0);
                                        cfg.applyToEngine();
                                    },
                                    "ma_peak_node orta frekans netlik kazancı (-12 dB .. +12 dB).",
                                    hoverSetter
                            ),
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "Master EQ: Tiz (High Shelf 5.5 kHz)",
                                    (cfg.maEqHighGainDb + 12.0) / 24.0,
                                    v -> String.format(Locale.ROOT, "%+.1f dB", -12.0 + v * 24.0),
                                    v -> {
                                        cfg.maEqHighGainDb = (float) (-12.0 + v * 24.0);
                                        cfg.applyToEngine();
                                    },
                                    "ma_hishelf_node yüksek frekans parlaklık kazancı (-12 dB .. +12 dB).",
                                    hoverSetter
                            ),
                            y -> new CyberSwitchWidget(
                                    childLeft, y, childWidth, 20,
                                    Component.literal("Master True-Peak Soft Limiter"),
                                    cfg.maMasterLimiterEnabled,
                                    val -> {
                                        cfg.maMasterLimiterEnabled = val;
                                        cfg.applyToEngine();
                                    },
                                    "Çoklu patlama ve 255 eşzamanlı seste dijital kırpılmayı (clipping) 0.85 üstünde yumuşak tanh eğrisiyle sıfırlar.",
                                    hoverSetter
                            )
                    ));

            addTreeGroup("aud_cat1_dsp", "Hazır Miniaudio Dahili DSP (Embree ART Kapalıyken)", true,
                    () -> cfg.embreeArtEnabled
                            ? "Not: Embree CPU ART şu an açık olduğu için DSP düğümlerini ART yönetiyor. Manuel ayarlar yalnızca ART kapatıldığında uygulanır."
                            : "Embree CPU ART kapalı — alttaki sabit ma_lpf_node / ma_hpf_node / ma_delay_node / verblib kontrolleri canlı uygulanıyor.",
                    contentLeft, contentWidth, childLeft, childWidth, rowH, cursorY, hoverSetter, List.of(
                            y -> new CyberSwitchWidget(
                                    childLeft, y, childWidth, 20,
                                    Component.literal("Hazır Miniaudio Manuel DSP"),
                                    cfg.maBuiltInDspEnabled,
                                    val -> {
                                        cfg.maBuiltInDspEnabled = val;
                                        cfg.applyToEngine();
                                    },
                                    "Embree ART kapalı olduğunda alttaki sabit Alçak/Yüksek Geçiren Filtre, Gecikme ve Verblib yankıyı etkinleştirir.",
                                    hoverSetter
                            ),
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "Manuel LPF Kesim Frekansı",
                                    (cfg.maManualLpfCutoffHz - 400.0) / 19600.0,
                                    v -> Math.round(400.0 + v * 19600.0) + " Hz",
                                    v -> {
                                        cfg.maManualLpfCutoffHz = (float) (400.0 + v * 19600.0);
                                        cfg.applyToEngine();
                                    },
                                    "Hazır Miniaudio DSP aktifken (ve ART kapalıyken) tiz kesim frekansını belirler.",
                                    hoverSetter
                            ),
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "Manuel HPF Alt Kesim (Sub-Bass)",
                                    (cfg.maManualHpfCutoffHz - 20.0) / 780.0,
                                    v -> Math.round(20.0 + v * 780.0) + " Hz",
                                    v -> {
                                        cfg.maManualHpfCutoffHz = (float) (20.0 + v * 780.0);
                                        cfg.applyToEngine();
                                    },
                                    "ma_hpf_node yüksek geçiren filtre kesim frekansı (20 Hz - 800 Hz).",
                                    hoverSetter
                            ),
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "Manuel Erken Gecikme (Delay)",
                                    (cfg.maManualDelayTimeMs - 16.0) / 404.0,
                                    v -> Math.round(16.0 + v * 404.0) + " ms",
                                    v -> {
                                        cfg.maManualDelayTimeMs = (float) (16.0 + v * 404.0);
                                        cfg.applyToEngine();
                                    },
                                    "5-tap ma_delay_node erken yansıma / kanyon yankı gecikme süresi (16 ms - 420 ms).",
                                    hoverSetter
                            ),
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "Manuel Gecikme Karışımı (Wet)",
                                    cfg.maManualDelayWet / 0.60,
                                    v -> Math.round(v * 60.0) + "%",
                                    v -> {
                                        cfg.maManualDelayWet = (float) (v * 0.60);
                                        cfg.applyToEngine();
                                    },
                                    "Sabit ma_delay_node ıslak geri besleme seviyesi.",
                                    hoverSetter
                            ),
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "Manuel Verblib Yankı (Wet)",
                                    cfg.maManualReverbWet / 0.80,
                                    v -> Math.round(v * 80.0) + "%",
                                    v -> {
                                        cfg.maManualReverbWet = (float) (v * 0.80);
                                        cfg.applyToEngine();
                                    },
                                    "Sabit çok kanallı verblib yankı gönderim şiddeti.",
                                    hoverSetter
                            ),
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "Verblib Oda Boyutu",
                                    (cfg.maManualReverbRoomSize - 0.05) / 0.95,
                                    v -> String.format(Locale.ROOT, "%.2f", 0.05 + v * 0.95),
                                    v -> {
                                        cfg.maManualReverbRoomSize = (float) (0.05 + v * 0.95);
                                        cfg.applyToEngine();
                                    },
                                    "Verblib sanal oda büyüklüğü (ART kapalıyken sabit kullanılır).",
                                    hoverSetter
                            ),
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "Verblib Tiz Sönümleme",
                                    cfg.maManualReverbDamping,
                                    v -> Math.round(v * 100.0) + "%",
                                    v -> {
                                        cfg.maManualReverbDamping = v.floatValue();
                                        cfg.applyToEngine();
                                    },
                                    "Verblib yankı kuyruğu yüksek frekans sönümlemesi.",
                                    hoverSetter
                            )
                    ));

        } else if (activeCategory == 2) {
            boolean embreeReady = EmbreeLoader.isLoaded();
            final double minRangeLog = Math.log(JZAudioConfig.MIN_ART_RANGE);
            final double maxRangeLog = Math.log(JZAudioConfig.MAX_ART_RANGE);
            final double rangeSpanLog = maxRangeLog - minRangeLog;

            addTreeGroup("aud_cat2_core", "Embree 4 CPU Akustik Çekirdeği (Tepe: 10000 Blok / 16 Sekme / 7 Işın)", true,
                    "Intel Embree 4 (" + (embreeReady ? "Hazır" : "Yok") + ") + rtcJoinCommitScene + Coherent/Incoherent SIMD paketleri.",
                    contentLeft, contentWidth, childLeft, childWidth, rowH, cursorY, hoverSetter, List.of(
                            y -> new CyberSwitchWidget(
                                    childLeft, y, childWidth, 20,
                                    Component.literal("Embree 4 CPU Akustik (ART)"),
                                    cfg.embreeArtEnabled,
                                    val -> {
                                        cfg.embreeArtEnabled = val;
                                        cfg.applyToEngine();
                                    },
                                    "Tamamen CPU üzerinde Intel Embree 4 SIMD ışın paketleri (AVX2/AVX-512) ile gerçek zamanlı 3-bant oda akustiği, kırınım ve materyal bazlı yankı hesaplar.",
                                    hoverSetter
                            ),
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "Işın Sayısı (CPU ART & Fresnel)",
                                    (cfg.resolveRayCount() - (double) JZAudioConfig.MIN_ART_RAYS)
                                            / (JZAudioConfig.MAX_ART_RAYS - JZAudioConfig.MIN_ART_RAYS),
                                    v -> (JZAudioConfig.MIN_ART_RAYS + (int) Math.round(v * (JZAudioConfig.MAX_ART_RAYS - JZAudioConfig.MIN_ART_RAYS))) + " Işın",
                                    v -> {
                                        cfg.artRayCount = JZAudioConfig.MIN_ART_RAYS
                                                + (int) Math.round(v * (JZAudioConfig.MAX_ART_RAYS - JZAudioConfig.MIN_ART_RAYS));
                                        cfg.applyToEngine();
                                    },
                                    "Fibonacci ortam ve altıgen Fresnel engelleme ışın bütçesi (1 - 7 ışın; tek 8-şerit AVX2 SIMD paketine tam oturur).",
                                    hoverSetter
                            ),
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "Yansıma Sekme Sayısı",
                                    (cfg.resolveMaxBounces() - (double) JZAudioConfig.MIN_ART_BOUNCES)
                                            / (JZAudioConfig.MAX_ART_BOUNCES - JZAudioConfig.MIN_ART_BOUNCES),
                                    v -> (JZAudioConfig.MIN_ART_BOUNCES + (int) Math.round(v * (JZAudioConfig.MAX_ART_BOUNCES - JZAudioConfig.MIN_ART_BOUNCES))) + " Sekme",
                                    v -> {
                                        cfg.artMaxBounces = JZAudioConfig.MIN_ART_BOUNCES
                                                + (int) Math.round(v * (JZAudioConfig.MAX_ART_BOUNCES - JZAudioConfig.MIN_ART_BOUNCES));
                                        cfg.applyToEngine();
                                    },
                                    "Çoklu duvar yansıma ve 3-bant spektral enerji sekme derinliği (1 - 16 sekme).",
                                    hoverSetter
                            ),
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "Akustik Işın Menzili (Blok)",
                                    Math.max(0.0, Math.min(1.0, (Math.log(Math.max(JZAudioConfig.MIN_ART_RANGE, cfg.resolveMaxRange())) - minRangeLog) / rangeSpanLog)),
                                    v -> {
                                        int blocks = v >= 0.999 ? (int) JZAudioConfig.MAX_ART_RANGE
                                                : (v <= 0.001 ? (int) JZAudioConfig.MIN_ART_RANGE
                                                : (int) Math.round(Math.exp(minRangeLog + v * rangeSpanLog)));
                                        return blocks + " blok";
                                    },
                                    v -> {
                                        float blocks = v >= 0.999 ? JZAudioConfig.MAX_ART_RANGE
                                                : (v <= 0.001 ? JZAudioConfig.MIN_ART_RANGE
                                                : (float) Math.round(Math.exp(minRangeLog + v * rangeSpanLog)));
                                        cfg.artMaxRange = blocks;
                                        cfg.applyToEngine();
                                    },
                                    "Embree 4 CPU akustik ışın tarama mesafesi (logaritmik: 16 - 10000 blok; geniş vadi ve kanyon yankıları dahil).",
                                    hoverSetter
                            ),
                            y -> new CyberSwitchWidget(
                                    childLeft, y, childWidth, 20,
                                    Component.literal("Intel oneMKL DFTI FFT & VML Hızlandırma"),
                                    cfg.maMklConvolutionEnabled,
                                    val -> {
                                        cfg.maMklConvolutionEnabled = val;
                                        cfg.applyToEngine();
                                    },
                                    "Intel oneMKL VML (vsExp) ile ISO 9613-1 atmosferik hava soğurması ve DFTI 1D FFT konvolüsyon/RIR sentezini hızlandırır.",
                                    hoverSetter
                            ),
                            y -> new CyberDropdownWidget(
                                    childLeft, y, childWidth, 20,
                                    "Blok Akustik Materyal Sınıfı",
                                    List.of("Minecraft SoundType Sınıflandırması", "Tekdüze Geometri (Yalnız Taş)"),
                                    cfg.artMaterialMode,
                                    idx -> {
                                        cfg.artMaterialMode = idx;
                                        cfg.applyToEngine();
                                    },
                                    "Blok başına el ayarı yerine Minecraft'ın yerleşik SoundType & FluidState materyal gruplarını (Taş, Yün, Ahşap, Metal, Cam, Bitki, Kristal, Su) kullanır.",
                                    hoverSetter
                            )
                    ));

            addTreeGroup("aud_cat2_effects", "Materyal Bazlı Engelleme, Kırınım, Erken Yansıma & Yankı (RT60)", true,
                    () -> {
                        EnvironmentMetrics live = EmbreeAcousticEngine.getInstance().getCurrentMetrics();
                        return String.format(Locale.ROOT,
                                "Canlı Ölçüm: RT60 %.2fs • Yüzey: %s • Kapalılık: %.0f%% • Sekme: %d (%d seg)",
                                live.estimatedRt60Seconds(), live.dominantSurface().displayName,
                                live.enclosureFactor() * 100f, live.maxBounceReached(), live.totalRaySegments());
                    },
                    contentLeft, contentWidth, childLeft, childWidth, rowH, cursorY, hoverSetter, List.of(
                            y -> new CyberSwitchWidget(
                                    childLeft, y, childWidth, 20,
                                    Component.literal("Duvar Engelleme, Kırınım & Geçirgenlik (LPF)"),
                                    cfg.artOcclusionEnabled,
                                    val -> {
                                        cfg.artOcclusionEnabled = val;
                                        cfg.applyToEngine();
                                    },
                                    "7-ışınlı altıgen Fresnel kalınlık ve kenar kırınımı taramasıyla duvar arkasındaki sesleri materyal geçirgenliğine göre ma_lpf_node üzerinden süzer.",
                                    hoverSetter
                            ),
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "Engelleme Sertliği",
                                    (cfg.artOcclusionStrength - 0.20) / 1.80,
                                    v -> String.format(Locale.ROOT, "%.2fx", 0.20 + v * 1.80),
                                    v -> {
                                        cfg.artOcclusionStrength = (float) (0.20 + v * 1.80);
                                        cfg.applyToEngine();
                                    },
                                    "Katı blok kalınlığı başına ses şiddeti ve alçak geçiren kesim etkisini ölçekler.",
                                    hoverSetter
                            ),
                            y -> new CyberSwitchWidget(
                                    childLeft, y, childWidth, 20,
                                    Component.literal("Erken Yansımalar & Kanyon Yankısı (5-Tap Delay)"),
                                    cfg.artEarlyReflectionsEnabled,
                                    val -> {
                                        cfg.artEarlyReflectionsEnabled = val;
                                        cfg.applyToEngine();
                                    },
                                    "İlk duvar ve uzak vadi yansımalarını 16/38/75/180/420 ms 5-tap çok kanallı ma_delay_node + materyal renk EQ bankasına gönderir.",
                                    hoverSetter
                            ),
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "Erken Yansıma Şiddeti",
                                    cfg.artEarlyReflectionScale / 1.50,
                                    v -> Math.round(v * 150.0) + "%",
                                    v -> {
                                        cfg.artEarlyReflectionScale = (float) (v * 1.50);
                                        cfg.applyToEngine();
                                    },
                                    "Duvar erken yansımalarının Miniaudio gecikme hattına gönderim oranı.",
                                    hoverSetter
                            ),
                            y -> new CyberSwitchWidget(
                                    childLeft, y, childWidth, 20,
                                    Component.literal("Eyring/Sabine Çok Kanallı Yankı"),
                                    cfg.artReverbEnabled,
                                    val -> {
                                        cfg.artReverbEnabled = val;
                                        cfg.applyToEngine();
                                    },
                                    "3-bant soğurma katsayılarından RT60 hesaplayıp HPF/Notch/Peak/HiShelf + ayrık 2.0/5.1/7.1 verblib yankı rafını sürer.",
                                    hoverSetter
                            ),
                            y -> new CyberSliderWidget(
                                    childLeft, y, childWidth, 20,
                                    "ART Yankı Karışım Çarpanı",
                                    cfg.artReverbWetScale / 1.50,
                                    v -> Math.round(v * 150.0) + "%",
                                    v -> {
                                        cfg.artReverbWetScale = (float) (v * 1.50);
                                        cfg.applyToEngine();
                                    },
                                    "Embree ART'nin Miniaudio verblib yankı rafına gönderdiği ıslak enerji çarpanı.",
                                    hoverSetter
                            ),
                            y -> new CyberSwitchWidget(
                                    childLeft, y, childWidth, 20,
                                    Component.literal("Sıvı (Su/Lav BPF) & ISO Hava Soğurması"),
                                    cfg.artAirAndFluidDamping,
                                    val -> {
                                        cfg.artAirAndFluidDamping = val;
                                        cfg.applyToEngine();
                                    },
                                    "Su (420 Hz) / lav (210 Hz) ma_bpf_node rezonansı, dinamik ses hızı ve 10.000 bloğa kadar atmosferik hava soğurmasını açar.",
                                    hoverSetter
                            )
                    ));
        }

        int totalRowsH = Math.max(0, cursorY[0] - 48);
        int visibleRowsH = Math.max(24, (this.height - 16) - 48);
        this.maxScroll = Math.max(0, totalRowsH - visibleRowsH);
        updateScrolledWidgetPositions();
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
        addTreeGroup(groupId, title, defaultOpen, () -> description,
                contentLeft, contentWidth, childLeft, childWidth, rowH, cursorY, hoverSetter, childFactories);
    }

    private void addTreeGroup(
            String groupId,
            String title,
            boolean defaultOpen,
            Supplier<String> dynamicDescription,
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
                dynamicDescription != null ? dynamicDescription.get() : null,
                hoverSetter
        );
        registerRightWidget(header);
        if (dynamicDescription != null) {
            dynamicDescriptions.put(header, dynamicDescription);
        }
        cursorY[0] += 25;

        List<AbstractWidget> children = new ArrayList<>();
        if (expanded) {
            for (WidgetAtYFactory factory : childFactories) {
                AbstractWidget child = factory.create(cursorY[0]);
                registerRightWidget(child);
                children.add(child);
                cursorY[0] += rowH;
            }
            cursorY[0] += 4;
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

    private void renderTreeConnectorsSkia(Skia2DRenderer skia) {
        int viewTop = 44;
        int viewBot = this.height - 10;
        int trunkColor = JZVideoPalette.PALETTE_003D7D;
        int branchAccent = JZVideoPalette.PALETTE_17458F;
        int nodeDotColor = JZVideoPalette.PALETTE_8D8477;

        for (TreeGroupRecord group : activeTreeGroups) {
            if (!group.header().isExpanded() || group.children().isEmpty()) continue;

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
            if (lastVisibleChildMidY < trunkStartY) continue;

            skia.drawVectorLine(trunkX, trunkStartY, trunkX, lastVisibleChildMidY, trunkColor, 1.55f);
            for (AbstractWidget child : group.children()) {
                if (!child.visible) continue;
                float childMidY = child.getY() + child.getHeight() * 0.5f;
                if (childMidY < viewTop || childMidY > viewBot) continue;

                float branchEndX = child.getX() - 2.0f;
                skia.drawVectorLine(trunkX, childMidY, branchEndX, childMidY, branchAccent, 1.35f);
                skia.drawVectorCircle(trunkX, childMidY, 1.6f, nodeDotColor, 0, 0f);
            }
        }
    }

    private String resolveWidgetDescription(AbstractWidget widget) {
        Supplier<String> dynamic = dynamicDescriptions.get(widget);
        if (dynamic != null) {
            return dynamic.get();
        }
        if (widget instanceof CyberSliderWidget s) return s.getDescription();
        if (widget instanceof CyberSwitchWidget sw) return sw.getDescription();
        if (widget instanceof CyberDropdownWidget d) return d.getDescription();
        if (widget instanceof CyberCollapsibleGroupWidget g) return g.getDescription();
        return null;
    }

    private void updateCurrentDescriptionForFrame(int mouseX, int mouseY) {
        for (CyberDropdownWidget drop : openDropdowns) {
            if (drop.isOpen() && drop.isPopupMouseOver(mouseX, mouseY)) {
                String d = resolveWidgetDescription(drop);
                if (d != null) {
                    lastActionFeedback = null;
                    currentDescription = d;
                    return;
                }
            }
        }
        for (AbstractWidget w : rightWidgets) {
            if (w.visible && w.isMouseOver(mouseX, mouseY)) {
                String d = resolveWidgetDescription(w);
                if (d != null) {
                    lastActionFeedback = null;
                    currentDescription = d;
                    return;
                }
            }
        }
        if (lastActionFeedback != null) {
            currentDescription = lastActionFeedback;
            return;
        }
        for (AbstractWidget w : rightWidgets) {
            if (w.visible && w.isFocused()) {
                String d = resolveWidgetDescription(w);
                if (d != null) {
                    currentDescription = d;
                    return;
                }
            }
        }
    }

    @Override
    public void render(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
        updateCurrentDescriptionForFrame(mouseX, mouseY);
        int leftWidth = computeLeftPanelWidth();
        int rightLeft = leftWidth;
        int rightWidth = this.width - leftWidth;

        MiniaudioAudioEngine audioEngine = MiniaudioAudioEngine.getInstance();
        String layoutBadge = audioEngine.isEngineReady()
                ? MiniaudioAudioEngine.describeLayout(audioEngine.getChannels())
                : "Hazırlanıyor";

        Skia2DRenderer skia = Skia2DRenderer.getInstance();
        if (skia.isVectorUiReady()) {
            skia.drawVectorRect(rightLeft, 0, rightWidth, this.height, JZVideoPalette.PALETTE_000E3C);
            skia.drawVectorRect(rightLeft, 0, rightWidth, 38, JZVideoPalette.PALETTE_001D45);
            skia.drawVectorCard(rightLeft + 14.0f, 42.0f, rightWidth - 28.0f, this.height - 50.0f, 6.0f,
                    JZVideoPalette.PALETTE_001352, JZVideoPalette.PALETTE_655D53, 1.25f, false);
            skia.drawVectorRoundRectOutline(rightLeft + 15.25f, 43.25f, rightWidth - 30.5f, this.height - 52.5f, 5.0f,
                    JZVideoPalette.PALETTE_003464, 0.90f);

            String cfgHeader = "Ses & Akustik Alanı";
            float cfgCatX = rightLeft + 24.0f + skia.measureTextWidth(cfgHeader) + 8.0f;
            skia.drawText(cfgHeader, rightLeft + 24.0f, 15.0f, JZVideoPalette.PALETTE_8D8477, true, true);
            float availHeaderW = Math.max(40.0f, (this.width - 24.0f) - cfgCatX);
            String headerDetail = skia.truncateToWidth(
                    "•  " + CATEGORIES[activeCategory] + "  [" + layoutBadge + "]",
                    availHeaderW);
            skia.drawText(headerDetail, cfgCatX, 15.0f, JZVideoPalette.PALETTE_7A7164, false, true);

            skia.drawVectorLine(rightLeft + 24.0f, 34.0f, this.width - 24.0f, 34.0f, JZVideoPalette.PALETTE_8D8477, 1.0f);
            skia.drawVectorLine(rightLeft + 24.0f, 35.5f, this.width - 24.0f, 35.5f, JZVideoPalette.PALETTE_00337C, 1.0f);
            skia.drawVectorLine(rightLeft + 24.0f, 37.0f, this.width - 24.0f, 37.0f, JZVideoPalette.PALETTE_000B45, 1.0f);

            skia.drawVectorRect(0, 0, leftWidth, this.height, JZVideoPalette.PALETTE_000020);
            skia.drawVectorRect(0, 0, leftWidth, 38, JZVideoPalette.PALETTE_000722);
            skia.drawVectorLine(leftWidth - 1.5f, 0, leftWidth - 1.5f, this.height, JZVideoPalette.PALETTE_003464, 1.5f);
            skia.drawVectorLine(leftWidth - 0.5f, 0, leftWidth - 0.5f, this.height, JZVideoPalette.PALETTE_696259, 1.0f);

            float sepPad = leftWidth * 0.08f;
            skia.drawVectorCard(sepPad, 9.0f, leftWidth - sepPad * 2.0f, 21.0f, 4.0f,
                    JZVideoPalette.PALETTE_000B45, JZVideoPalette.PALETTE_17458F, 1.0f, false);
            skia.drawCenteredBlackText("Ses & Akustik", leftWidth * 0.5f, 15.0f, JZVideoPalette.PALETTE_8D8477, true);
            skia.drawVectorLine(sepPad, 34.5f, leftWidth - sepPad, 34.5f, JZVideoPalette.PALETTE_655D53, 1.0f);

            float catBottom = 44.0f + (CATEGORIES.length - 1) * 23.0f + 20.0f;
            float midSepY = catBottom + 8.0f;
            float botSepY = (this.height - 50.0f) - 8.0f;
            skia.drawVectorLine(sepPad, midSepY, leftWidth - sepPad, midSepY, JZVideoPalette.PALETTE_655D53, 1.0f);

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
                        JZVideoPalette.withAlpha(JZVideoPalette.PALETTE_00082E, 215),
                        7.5f);

                float contentTop = cardTop + Math.max(4.0f, (cardH - contentH) * 0.5f);
                skia.drawVectorCard(sepPad + 7.0f, contentTop, 64.0f, 13.0f, 3.0f,
                        JZVideoPalette.PALETTE_000F5C, JZVideoPalette.PALETTE_003D7C, 0.8f, false);
                skia.drawText("Seçili Ayar", sepPad + 12.0f, contentTop + 2.5f, JZVideoPalette.PALETTE_8D8477, true, true);

                float textY = contentTop + 17.5f;
                for (int l = 0; l < lineCount; l++) {
                    skia.drawText(wrapped.get(l), sepPad + 8.0f, textY + l * 10.5f, JZVideoPalette.PALETTE_7B7368, false, true);
                }
            }

            skia.drawVectorLine(sepPad, botSepY, leftWidth - sepPad, botSepY, JZVideoPalette.PALETTE_655D53, 1.0f);

            renderLeftPanelButtonsSkia(skia, leftWidth, mouseX, mouseY);
            renderTreeConnectorsSkia(skia);
            super.render(guiGraphics, mouseX, mouseY, partialTick);

            if (maxScroll > 0) {
                renderScrollbarSkia(skia);
            }
            for (CyberDropdownWidget drop : openDropdowns) {
                drop.renderDropdownOverlay(guiGraphics, mouseX, mouseY);
            }
            return;
        }

        guiGraphics.fill(rightLeft, 0, this.width, this.height, JZVideoPalette.PALETTE_000E3C);
        guiGraphics.fill(rightLeft, 0, this.width, 38, JZVideoPalette.PALETTE_001D45);
        guiGraphics.fill(0, 0, leftWidth, this.height, JZVideoPalette.PALETTE_000020);
        guiGraphics.fill(0, 0, leftWidth, 38, JZVideoPalette.PALETTE_000722);
        guiGraphics.fill(leftWidth - 1, 0, leftWidth, this.height, JZVideoPalette.PALETTE_696259);
        if (this.font != null) {
            guiGraphics.drawCenteredString(this.font, "Ses & Akustik", leftWidth / 2, 15, JZVideoPalette.PALETTE_8D8477);
            String fbHeader = "Ses & Akustik Alanı • " + CATEGORIES[activeCategory] + " [" + layoutBadge + "]";
            int maxHeaderW = Math.max(40, rightWidth - 36);
            if (this.font.width(fbHeader) > maxHeaderW) {
                fbHeader = this.font.plainSubstrByWidth(fbHeader, Math.max(12, maxHeaderW - 8)) + "...";
            }
            guiGraphics.drawString(this.font, fbHeader, rightLeft + 24, 15, JZVideoPalette.PALETTE_8D8477, true);
            int btnPad = 8;
            int bw = leftWidth - (btnPad * 2);
            for (int i = 0; i < CATEGORIES.length; i++) {
                int by = 44 + (i * 23);
                boolean active = (i == activeCategory);
                guiGraphics.fill(btnPad, by, btnPad + bw, by + 20,
                        active ? JZVideoPalette.PALETTE_001D45 : JZVideoPalette.PALETTE_00002A);
                guiGraphics.renderOutline(btnPad, by, bw, 20,
                        active ? JZVideoPalette.PALETTE_8D8477 : JZVideoPalette.PALETTE_524C40);
                String catText = CATEGORIES[i];
                if (this.font.width(catText) > bw - 8) {
                    catText = this.font.plainSubstrByWidth(catText, Math.max(8, bw - 14)) + "...";
                }
                guiGraphics.drawCenteredString(this.font, catText, btnPad + bw / 2, by + 6,
                        active ? JZVideoPalette.PALETTE_8D8477 : JZVideoPalette.PALETTE_7B7368);
            }
            int catBotY = 44 + (CATEGORIES.length - 1) * 23 + 20 + 8;
            int botSepY = (this.height - 50) - 8;
            if (botSepY - catBotY > 28) {
                var descLines = this.font.split(Component.literal(currentDescription), Math.max(40, leftWidth - 20));
                int maxL = Math.max(1, (botSepY - catBotY - 8) / 10);
                for (int l = 0; l < Math.min(descLines.size(), maxL); l++) {
                    guiGraphics.drawString(this.font, descLines.get(l), 10, catBotY + 6 + l * 10, JZVideoPalette.PALETTE_7B7368, false);
                }
            }
            int btnH = 18;
            int btnW = (leftWidth - (btnPad * 3)) / 2;
            int btnY1 = this.height - (btnH * 2) - 14;
            int btnY2 = this.height - btnH - 8;
            int[][] bounds = {{btnPad, btnY1}, {btnPad * 2 + btnW, btnY1}, {btnPad, btnY2}, {btnPad * 2 + btnW, btnY2}};
            int[] baseFills = {JZVideoPalette.PALETTE_001352, JZVideoPalette.PALETTE_00285F, JZVideoPalette.PALETTE_484336, JZVideoPalette.PALETTE_504B40};
            for (int b = 0; b < ACTION_LABELS.length; b++) {
                int bx = bounds[b][0];
                int by = bounds[b][1];
                guiGraphics.fill(bx, by, bx + btnW, by + btnH, baseFills[b]);
                guiGraphics.renderOutline(bx, by, btnW, btnH, JZVideoPalette.PALETTE_696259);
                guiGraphics.drawCenteredString(this.font, ACTION_LABELS[b], bx + btnW / 2, by + 5, JZVideoPalette.PALETTE_8D8477);
            }
        }
        super.render(guiGraphics, mouseX, mouseY, partialTick);
        for (CyberDropdownWidget drop : openDropdowns) {
            drop.renderDropdownOverlay(guiGraphics, mouseX, mouseY);
        }
    }

    private void renderLeftPanelButtonsSkia(Skia2DRenderer skia, int leftWidth, int mouseX, int mouseY) {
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
                    : (hovered ? JZVideoPalette.PALETTE_000936 : JZVideoPalette.PALETTE_00002A);
            int borderCol = active ? JZVideoPalette.PALETTE_8D8477
                    : (hovered ? JZVideoPalette.PALETTE_7A7164 : JZVideoPalette.PALETTE_524C40);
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
                {btnPad, btnY1},
                {btnPad * 2 + btnW, btnY1},
                {btnPad, btnY2},
                {btnPad * 2 + btnW, btnY2}
        };

        int[] baseFills = {JZVideoPalette.PALETTE_001352, JZVideoPalette.PALETTE_00285F, JZVideoPalette.PALETTE_484336, JZVideoPalette.PALETTE_504B40};
        int[] hoverFills = {JZVideoPalette.PALETTE_071953, JZVideoPalette.PALETTE_00337C, JZVideoPalette.PALETTE_585349, JZVideoPalette.PALETTE_524C40};
        int[] baseBorders = {JZVideoPalette.PALETTE_133A72, JZVideoPalette.PALETTE_003D7D, JZVideoPalette.PALETTE_696259, JZVideoPalette.PALETTE_655D53};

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

    private void renderScrollbarSkia(Skia2DRenderer skia) {
        float trackX = this.width - 12.0f;
        float trackTop = 48.0f;
        float trackH = Math.max(24.0f, this.height - 62.0f);
        skia.drawVectorCard(trackX, trackTop, 5.0f, trackH, 2.5f,
                JZVideoPalette.PALETTE_000E3C, JZVideoPalette.PALETTE_000B2D, 0.8f, false);

        float ratio = trackH / (trackH + maxScroll);
        float thumbH = Math.max(18.0f, trackH * ratio);
        float progress = (maxScroll > 0) ? ((float) scrollOffset / (float) maxScroll) : 0f;
        float thumbY = trackTop + (trackH - thumbH) * progress;
        skia.drawVectorCard(trackX + 0.5f, thumbY, 4.0f, thumbH, 2.0f,
                JZVideoPalette.PALETTE_003D7C, JZVideoPalette.PALETTE_8D8477, 0.8f, false);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        for (CyberDropdownWidget drop : openDropdowns) {
            if (drop.isOpen() && drop.mouseScrolled(mouseX, mouseY, delta)) {
                return true;
            }
        }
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
    public void onClose() {
        if (minecraft != null) {
            minecraft.setScreen(parent);
        }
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

    @FunctionalInterface
    private interface WidgetAtYFactory {
        AbstractWidget create(int y);
    }

    private record TreeGroupRecord(CyberCollapsibleGroupWidget header, List<AbstractWidget> children) {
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
