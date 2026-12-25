package net.chiretallyn.jing_zero.ui.audio;

import net.chiretallyn.jing_zero.audio.JZAudioConfig;
import net.chiretallyn.jing_zero.audio.acoustic.EmbreeAcousticEngine;
import net.chiretallyn.jing_zero.audio.acoustic.EmbreeAcousticRayTracer.EnvironmentMetrics;
import net.chiretallyn.jing_zero.audio.miniaudio.MiniaudioAudioEngine;
import net.chiretallyn.jing_zero.audio.miniaudio.MiniaudioDeviceManager;
import net.chiretallyn.jing_zero.ui.JZLocale;
import net.chiretallyn.jing_zero.ui.Skia2DRenderer;
import net.chiretallyn.jing_zero.ui.video.CyberCollapsibleGroupWidget;
import net.chiretallyn.jing_zero.ui.video.CyberDropdownWidget;
import net.chiretallyn.jing_zero.ui.video.CyberSliderWidget;
import net.chiretallyn.jing_zero.ui.video.CyberSwitchWidget;
import net.chiretallyn.jing_zero.ui.video.JZMenuChrome;
import net.chiretallyn.jing_zero.ui.video.JZRichTooltipRenderer;
import net.chiretallyn.jing_zero.ui.video.JZUiAnimator;
import net.chiretallyn.jing_zero.ui.video.JZVideoPalette;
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
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * JingZero Audio &amp; Acoustics Settings Screen.
 * <p>
 * Organizes output routing, multichannel speaker layout, spatial panning/EQ/DSP,
 * and CPU geometric acoustic ray tracing cleanly across 3 tabs with 10-language localization,
 * left-aligned category overviews, and 0.5-second rich grayscale tooltips.
 */
public class JZAudioSettingsScreen extends Screen {

    private static final int CATEGORY_COUNT = 3;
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
    private final JZRichTooltipRenderer.HoverTracker hoverTracker = new JZRichTooltipRenderer.HoverTracker();

    private boolean initialShowSubtitles;
    private boolean initialDirectionalAudio;
    private String initialSoundDevice = "";
    private int activeCategory = 0;
    private int scrollOffset = 0;
    private float visualScrollOffset = 0.0f;
    private long lastLayoutAnimNanos = 0L;
    private int maxScroll = 0;
    private String actionToast = null;

    public JZAudioSettingsScreen(Screen parent, Options options) {
        super(Component.literal(JZLocale.tr("jz.audio.title")));
        this.parent = parent;
        this.options = options;
        captureVanillaSoundSnapshot();
    }

    private static String tr(String key, Object... args) {
        return JZLocale.tr(key, args);
    }

    private static List<String> trOptions(String prefix, int count) {
        List<String> list = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            list.add(tr(prefix + "." + i));
        }
        return list;
    }

    private static String[] localizedCategories() {
        String[] cats = new String[CATEGORY_COUNT];
        for (int i = 0; i < CATEGORY_COUNT; i++) {
            cats[i] = tr("jz.audio.cat." + i);
        }
        return cats;
    }

    private static String[] localizedActions() {
        return new String[]{
                tr("jz.menu.save"),
                tr("jz.menu.save_exit"),
                tr("jz.menu.undo"),
                tr("jz.menu.exit")
        };
    }

    private static String formatSoundSourceName(SoundSource src) {
        return switch (src) {
            case MASTER -> tr("jz.audio.src.master");
            case MUSIC -> tr("jz.audio.src.music");
            case RECORDS -> tr("jz.audio.src.records");
            case WEATHER -> tr("jz.audio.src.weather");
            case BLOCKS -> tr("jz.audio.src.blocks");
            case HOSTILE -> tr("jz.audio.src.hostile");
            case NEUTRAL -> tr("jz.audio.src.neutral");
            case PLAYERS -> tr("jz.audio.src.players");
            case AMBIENT -> tr("jz.audio.src.ambient");
            case VOICE -> tr("jz.audio.src.voice");
        };
    }

    private void rebuildUI() {
        clearWidgets();
        rightWidgets.clear();
        rightWidgetBaseY.clear();
        dynamicDescriptions.clear();
        openDropdowns.clear();
        activeTreeGroups.clear();
        hoverTracker.clear();
        scrollOffset = 0;
        visualScrollOffset = 0.0f;
        lastLayoutAnimNanos = 0L;

        int leftWidth = computeLeftPanelWidth();
        int btnPad = 8;
        int btnH = 18;
        int btnW = (leftWidth - (btnPad * 3)) / 2;
        int btnY1 = this.height - (btnH * 2) - 14;
        int btnY2 = this.height - btnH - 8;

        String[] actions = localizedActions();
        addRenderableWidget(new HitboxButton(btnPad, btnY1, btnW, btnH, actions[0], btn -> {
            boolean topologyChanged = cfg.consumeTopologyDirty();
            cfg.save();
            options.save();
            captureVanillaSoundSnapshot();
            if (topologyChanged) {
                triggerAudioReloadIfNeeded();
            }
            this.actionToast = tr("jz.audio.saved_feedback");
        }));
        addRenderableWidget(new HitboxButton(btnPad * 2 + btnW, btnY1, btnW, btnH, actions[1], btn -> {
            boolean topologyChanged = cfg.consumeTopologyDirty();
            cfg.save();
            options.save();
            captureVanillaSoundSnapshot();
            if (topologyChanged) {
                triggerAudioReloadIfNeeded();
            }
            if (minecraft != null) minecraft.setScreen(parent);
        }));
        addRenderableWidget(new HitboxButton(btnPad, btnY2, btnW, btnH, actions[2], btn -> {
            revertAudioChanges();
            this.actionToast = null;
            rebuildUI();
        }));
        addRenderableWidget(new HitboxButton(btnPad * 2 + btnW, btnY2, btnW, btnH, actions[3], btn -> {
            if (minecraft != null) minecraft.setScreen(parent);
        }));

        String[] categories = localizedCategories();
        for (int i = 0; i < categories.length; i++) {
            final int catIdx = i;
            int[] rect = JZMenuChrome.computeCategoryBounds(i, categories.length, leftWidth);
            addRenderableWidget(new HitboxButton(
                    rect[0], rect[1], rect[2], rect[3],
                    categories[i],
                    btn -> {
                        this.activeCategory = catIdx;
                        this.actionToast = null;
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

        if (activeCategory == 0) {
            buildOutputAndMixer(contentLeft, contentWidth, childLeft, childWidth, rowH, cursorY);
        } else if (activeCategory == 1) {
            buildSpatialAndDsp(contentLeft, contentWidth, childLeft, childWidth, rowH, cursorY);
        } else {
            buildAcousticRayTracing(contentLeft, contentWidth, childLeft, childWidth, rowH, cursorY);
        }

        int totalRowsH = Math.max(0, cursorY[0] - 48);
        int visibleRowsH = Math.max(24, (this.height - 16) - 48);
        this.maxScroll = Math.max(0, totalRowsH - visibleRowsH);
        updateScrolledWidgetPositions();
    }

    private void revertAudioChanges() {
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
        if (!net.chiretallyn.jing_zero.config.JZUnifiedXmlConfig.hasSection("audio")
                && !Files.isRegularFile(Path.of("config", "jing_zero_audio.properties"))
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
        boolean topologyChanged = prevLayout != cfg.speakerLayout
                || prevSr != cfg.sampleRateIndex
                || prevMono != cfg.monoExpansionMode
                || prevLatency != cfg.maLatencyProfile
                || prevExclusive != cfg.maWasapiExclusive
                || prevResMgr != cfg.maResourceManagerAsync
                || !Objects.equals(prevDev, cfg.deviceName);
        boolean mcReloadNeeded = hasOptionsFile
                && (!Objects.equals(prevOptDev, afterOptDev) || prevDirectional != afterDirectional);
        if (topologyChanged || mcReloadNeeded) {
            triggerAudioReloadIfNeeded();
        }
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

    private boolean isGroupExpanded(String groupId, boolean defaultOpen) {
        return groupExpandedState.computeIfAbsent(groupId, k -> defaultOpen);
    }

    private void toggleGroup(String groupId, boolean defaultOpen) {
        boolean next = !isGroupExpanded(groupId, defaultOpen);
        groupExpandedState.put(groupId, next);
        for (CyberDropdownWidget drop : openDropdowns) {
            drop.setOpen(false);
        }
        for (TreeGroupRecord grp : activeTreeGroups) {
            if (groupId.equals(grp.header().getGroupId())) {
                grp.header().setExpanded(next);
            }
        }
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

    // -------------------------------------------------------------------------
    // Category 0: Output & Mixer
    // -------------------------------------------------------------------------
    private void buildOutputAndMixer(int cLeft, int cW, int x, int w, int rowH, int[] curY) {
        List<String> rawDevices = MiniaudioDeviceManager.getAvailableDeviceNames();
        List<String> deviceOptions = new ArrayList<>();
        deviceOptions.add(tr("jz.audio.val.dev_auto"));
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

        addTreeGroup("aud_cat0_output", tr("jz.audio.grp.output"), true, () -> tr("jz.audio.grp.output.desc"),
                cLeft, cW, rowH, curY, List.of(
                        dropdownOpt(x, w, "device", deviceOptions, selectedDevIdx, idx -> {
                            String chosen = (idx <= 0 || idx > rawDevices.size()) ? "" : rawDevices.get(idx - 1);
                            String prevCfgDev = cfg.deviceName;
                            String prevOptDev = options.soundDevice().get();
                            cfg.deviceName = chosen;
                            options.soundDevice().set(chosen);
                            cfg.applyToEngine();
                            if (!Objects.equals(prevCfgDev, chosen)
                                    && Objects.equals(prevOptDev, options.soundDevice().get())) {
                                triggerAudioReloadIfNeeded();
                            }
                        }),
                        dropdownOpt(x, w, "speaker_layout", trOptions("jz.audio.val.layout", 5), cfg.speakerLayout,
                                idx -> {
                                    if (cfg.speakerLayout != idx) {
                                        cfg.speakerLayout = idx;
                                        cfg.markTopologyDirty();
                                        cfg.applyToEngine();
                                        triggerAudioReloadIfNeeded();
                                    }
                                }),
                        dropdownOpt(x, w, "sample_rate", trOptions("jz.audio.val.sr", 4), cfg.sampleRateIndex,
                                idx -> {
                                    if (cfg.sampleRateIndex != idx) {
                                        cfg.sampleRateIndex = idx;
                                        cfg.markTopologyDirty();
                                        cfg.applyToEngine();
                                        triggerAudioReloadIfNeeded();
                                    }
                                }),
                        dropdownOpt(x, w, "mono_expand", trOptions("jz.audio.val.mono", 3), cfg.monoExpansionMode,
                                idx -> {
                                    if (cfg.monoExpansionMode != idx) {
                                        cfg.monoExpansionMode = idx;
                                        cfg.markTopologyDirty();
                                        cfg.applyToEngine();
                                        triggerAudioReloadIfNeeded();
                                    }
                                }),
                        dropdownOpt(x, w, "buffer_profile", trOptions("jz.audio.val.buf", 4), cfg.maLatencyProfile,
                                idx -> {
                                    if (cfg.maLatencyProfile != idx) {
                                        cfg.maLatencyProfile = idx;
                                        cfg.markTopologyDirty();
                                        cfg.applyToEngine();
                                        triggerAudioReloadIfNeeded();
                                    }
                                }),
                        switchOpt(x, w, "exclusive", cfg.maWasapiExclusive, val -> {
                            if (cfg.maWasapiExclusive != val) {
                                cfg.maWasapiExclusive = val;
                                cfg.markTopologyDirty();
                                cfg.applyToEngine();
                                triggerAudioReloadIfNeeded();
                            }
                        }),
                        switchOpt(x, w, "async_stream", cfg.maResourceManagerAsync, val -> {
                            if (cfg.maResourceManagerAsync != val) {
                                cfg.maResourceManagerAsync = val;
                                cfg.markTopologyDirty();
                                cfg.applyToEngine();
                                triggerAudioReloadIfNeeded();
                            }
                        })
                ));

        List<WidgetAtYFactory> mixerControls = new ArrayList<>();
        for (SoundSource src : SoundSource.values()) {
            final SoundSource source = src;
            double initialVol = options.getSoundSourceOptionInstance(source).get();
            String label = formatSoundSourceName(source);
            mixerControls.add(y -> new CyberSliderWidget(
                    x, y, w, 20, label, initialVol,
                    v -> v <= 0.004 ? tr("jz.menu.state.off") : ("%" + Math.round(v * 100.0)),
                    v -> options.getSoundSourceOptionInstance(source).set(v <= 0.004 ? 0.0 : v),
                    label + " (0% - 100%)", null
            ));
        }
        mixerControls.add(switchOpt(x, w, "subtitles", options.showSubtitles().get(),
                val -> options.showSubtitles().set(val)));
        mixerControls.add(switchOpt(x, w, "directional", options.directionalAudio().get(),
                val -> options.directionalAudio().set(val)));

        addTreeGroup("aud_cat0_mixer", tr("jz.audio.grp.mixer"), true, () -> tr("jz.audio.grp.mixer.desc"),
                cLeft, cW, rowH, curY, mixerControls);
    }

    // -------------------------------------------------------------------------
    // Category 1: Spatial & DSP
    // -------------------------------------------------------------------------
    private void buildSpatialAndDsp(int cLeft, int cW, int x, int w, int rowH, int[] curY) {
        addTreeGroup("aud_cat1_spatial", tr("jz.audio.grp.spatial"), true,
                () -> {
                    MiniaudioAudioEngine eng = MiniaudioAudioEngine.getInstance();
                    return tr("jz.audio.grp.spatial.desc") + "\n\n"
                            + String.format(Locale.ROOT, "Peak: %.1f dBFS  |  Speed: %.0f m/s  |  Groups: %d",
                            eng.getLastMasterPeakDbfs(), eng.getAppliedSpeedOfSound(), eng.getActiveCategoryGroupCount());
                },
                cLeft, cW, rowH, curY, List.of(
                        switchOpt(x, w, "spatialization", cfg.maSpatializationEnabled,
                                val -> {
                                    cfg.maSpatializationEnabled = val;
                                    cfg.applyToEngine();
                                }),
                        switchOpt(x, w, "hrtf", cfg.maHrtfEnabled,
                                val -> {
                                    cfg.maHrtfEnabled = val;
                                    cfg.applyToEngine();
                                }),
                        switchOpt(x, w, "cones", cfg.maSoundConesEnabled,
                                val -> {
                                    cfg.maSoundConesEnabled = val;
                                    cfg.applyToEngine();
                                }),
                        sliderOpt(x, w, "rear_atten", (cfg.maListenerConeOuterGain - 0.25) / 0.75,
                                v -> Math.round((0.25 + v * 0.75) * 100.0) + "%",
                                v -> {
                                    cfg.maListenerConeOuterGain = (float) (0.25 + v * 0.75);
                                    cfg.applyToEngine();
                                }),
                        dropdownOpt(x, w, "atten_model",
                                List.of(tr("jz.menu.state.off"), tr("jz.audio.val.atten.0"),
                                        tr("jz.audio.val.atten.1"), tr("jz.audio.val.atten.2")),
                                cfg.maAttenuationModel,
                                idx -> {
                                    cfg.maAttenuationModel = idx;
                                    cfg.applyToEngine();
                                }),
                        sliderOpt(x, w, "rolloff", (cfg.maRolloff - 0.25) / 2.25,
                                v -> String.format(Locale.ROOT, "%.2fx", 0.25 + v * 2.25),
                                v -> {
                                    cfg.maRolloff = (float) (0.25 + v * 2.25);
                                    cfg.applyToEngine();
                                }),
                        sliderOpt(x, w, "doppler", cfg.maDopplerFactor / 2.0,
                                v -> v < 0.01 ? tr("jz.menu.state.off") : String.format(Locale.ROOT, "%.2fx", v * 2.0),
                                v -> {
                                    cfg.maDopplerFactor = (float) (v * 2.0);
                                    cfg.applyToEngine();
                                }),
                        switchOpt(x, w, "master_eq", cfg.maMaterialEqEnabled,
                                val -> {
                                    cfg.maMaterialEqEnabled = val;
                                    cfg.applyToEngine();
                                }),
                        sliderOpt(x, w, "eq_bass", (cfg.maEqLowGainDb + 12.0) / 24.0,
                                v -> String.format(Locale.ROOT, "%+.1f dB", -12.0 + v * 24.0),
                                v -> {
                                    cfg.maEqLowGainDb = (float) (-12.0 + v * 24.0);
                                    cfg.applyToEngine();
                                }),
                        sliderOpt(x, w, "eq_mid", (cfg.maEqMidGainDb + 12.0) / 24.0,
                                v -> String.format(Locale.ROOT, "%+.1f dB", -12.0 + v * 24.0),
                                v -> {
                                    cfg.maEqMidGainDb = (float) (-12.0 + v * 24.0);
                                    cfg.applyToEngine();
                                }),
                        sliderOpt(x, w, "eq_treble", (cfg.maEqHighGainDb + 12.0) / 24.0,
                                v -> String.format(Locale.ROOT, "%+.1f dB", -12.0 + v * 24.0),
                                v -> {
                                    cfg.maEqHighGainDb = (float) (-12.0 + v * 24.0);
                                    cfg.applyToEngine();
                                }),
                        switchOpt(x, w, "sub_bass", cfg.maLfsEnabled,
                                val -> {
                                    cfg.maLfsEnabled = val;
                                    cfg.applyToEngine();
                                }),
                        switchOpt(x, w, "air_sparkle", cfg.maHfsEnabled,
                                val -> {
                                    cfg.maHfsEnabled = val;
                                    cfg.applyToEngine();
                                }),
                        switchOpt(x, w, "limiter", cfg.maMasterLimiterEnabled,
                                val -> {
                                    cfg.maMasterLimiterEnabled = val;
                                    cfg.applyToEngine();
                                })
                ));

        addTreeGroup("aud_cat1_dsp", tr("jz.audio.grp.dsp"), true, () -> tr("jz.audio.grp.dsp.desc"),
                cLeft, cW, rowH, curY, List.of(
                        switchOpt(x, w, "manual_dsp", cfg.maBuiltInDspEnabled,
                                val -> {
                                    cfg.maBuiltInDspEnabled = val;
                                    cfg.applyToEngine();
                                }),
                        sliderOpt(x, w, "dsp_lpf", (cfg.maManualLpfCutoffHz - 400.0) / 19600.0,
                                v -> Math.round(400.0 + v * 19600.0) + " Hz",
                                v -> {
                                    cfg.maManualLpfCutoffHz = (float) (400.0 + v * 19600.0);
                                    cfg.applyToEngine();
                                }),
                        sliderOpt(x, w, "dsp_hpf", (cfg.maManualHpfCutoffHz - 20.0) / 780.0,
                                v -> Math.round(20.0 + v * 780.0) + " Hz",
                                v -> {
                                    cfg.maManualHpfCutoffHz = (float) (20.0 + v * 780.0);
                                    cfg.applyToEngine();
                                }),
                        sliderOpt(x, w, "dsp_delay", (cfg.maManualDelayTimeMs - 16.0) / 404.0,
                                v -> Math.round(16.0 + v * 404.0) + " ms",
                                v -> {
                                    cfg.maManualDelayTimeMs = (float) (16.0 + v * 404.0);
                                    cfg.applyToEngine();
                                }),
                        sliderOpt(x, w, "dsp_delay_mix", cfg.maManualDelayWet / 0.60,
                                v -> Math.round(v * 60.0) + "%",
                                v -> {
                                    cfg.maManualDelayWet = (float) (v * 0.60);
                                    cfg.applyToEngine();
                                }),
                        sliderOpt(x, w, "dsp_reverb", cfg.maManualReverbWet / 0.80,
                                v -> Math.round(v * 80.0) + "%",
                                v -> {
                                    cfg.maManualReverbWet = (float) (v * 0.80);
                                    cfg.applyToEngine();
                                }),
                        sliderOpt(x, w, "dsp_room_size", (cfg.maManualReverbRoomSize - 0.05) / 0.95,
                                v -> String.format(Locale.ROOT, "%.2f", 0.05 + v * 0.95),
                                v -> {
                                    cfg.maManualReverbRoomSize = (float) (0.05 + v * 0.95);
                                    cfg.applyToEngine();
                                }),
                        sliderOpt(x, w, "dsp_damping", cfg.maManualReverbDamping,
                                v -> Math.round(v * 100.0) + "%",
                                v -> {
                                    cfg.maManualReverbDamping = v.floatValue();
                                    cfg.applyToEngine();
                                })
                ));
    }

    // -------------------------------------------------------------------------
    // Category 2: Acoustic Ray Tracing
    // -------------------------------------------------------------------------
    private void buildAcousticRayTracing(int cLeft, int cW, int x, int w, int rowH, int[] curY) {
        final double minRangeLog = Math.log(JZAudioConfig.MIN_ART_RANGE);
        final double maxRangeLog = Math.log(JZAudioConfig.MAX_ART_RANGE);
        final double rangeSpanLog = maxRangeLog - minRangeLog;

        addTreeGroup("aud_cat2_core", tr("jz.audio.grp.rt_core"), true, () -> tr("jz.audio.grp.rt_core.desc"),
                cLeft, cW, rowH, curY, List.of(
                        switchOpt(x, w, "acoustic_rt", cfg.embreeArtEnabled,
                                val -> {
                                    cfg.embreeArtEnabled = val;
                                    cfg.applyToEngine();
                                }),
                        sliderOpt(x, w, "rt_rays",
                                (cfg.resolveRayCount() - (double) JZAudioConfig.MIN_ART_RAYS)
                                        / (JZAudioConfig.MAX_ART_RAYS - JZAudioConfig.MIN_ART_RAYS),
                                v -> String.valueOf(JZAudioConfig.MIN_ART_RAYS
                                        + (int) Math.round(v * (JZAudioConfig.MAX_ART_RAYS - JZAudioConfig.MIN_ART_RAYS))),
                                v -> {
                                    cfg.artRayCount = JZAudioConfig.MIN_ART_RAYS
                                            + (int) Math.round(v * (JZAudioConfig.MAX_ART_RAYS - JZAudioConfig.MIN_ART_RAYS));
                                    cfg.applyToEngine();
                                }),
                        sliderOpt(x, w, "rt_bounces",
                                (cfg.resolveMaxBounces() - (double) JZAudioConfig.MIN_ART_BOUNCES)
                                        / (JZAudioConfig.MAX_ART_BOUNCES - JZAudioConfig.MIN_ART_BOUNCES),
                                v -> String.valueOf(JZAudioConfig.MIN_ART_BOUNCES
                                        + (int) Math.round(v * (JZAudioConfig.MAX_ART_BOUNCES - JZAudioConfig.MIN_ART_BOUNCES))),
                                v -> {
                                    cfg.artMaxBounces = JZAudioConfig.MIN_ART_BOUNCES
                                            + (int) Math.round(v * (JZAudioConfig.MAX_ART_BOUNCES - JZAudioConfig.MIN_ART_BOUNCES));
                                    cfg.applyToEngine();
                                }),
                        sliderOpt(x, w, "rt_range",
                                Math.max(0.0, Math.min(1.0,
                                        (Math.log(Math.max(JZAudioConfig.MIN_ART_RANGE, cfg.resolveMaxRange())) - minRangeLog) / rangeSpanLog)),
                                v -> {
                                    int blocks = v >= 0.999 ? (int) JZAudioConfig.MAX_ART_RANGE
                                            : (v <= 0.001 ? (int) JZAudioConfig.MIN_ART_RANGE
                                            : (int) Math.round(Math.exp(minRangeLog + v * rangeSpanLog)));
                                    return blocks + " " + tr("jz.menu.blocks");
                                },
                                v -> {
                                    float blocks = v >= 0.999 ? JZAudioConfig.MAX_ART_RANGE
                                            : (v <= 0.001 ? JZAudioConfig.MIN_ART_RANGE
                                            : (float) Math.round(Math.exp(minRangeLog + v * rangeSpanLog)));
                                    cfg.artMaxRange = blocks;
                                    cfg.applyToEngine();
                                }),
                        switchOpt(x, w, "fft_accel", cfg.maMklConvolutionEnabled,
                                val -> {
                                    cfg.maMklConvolutionEnabled = val;
                                    cfg.applyToEngine();
                                }),
                        dropdownOpt(x, w, "material_class", trOptions("jz.audio.val.mat", 2), cfg.artMaterialMode,
                                idx -> {
                                    cfg.artMaterialMode = idx;
                                    cfg.applyToEngine();
                                })
                ));

        addTreeGroup("aud_cat2_effects", tr("jz.audio.grp.rt_effects"), true,
                () -> {
                    EnvironmentMetrics live = EmbreeAcousticEngine.getInstance().getCurrentMetrics();
                    return tr("jz.audio.grp.rt_effects.desc") + "\n\n"
                            + String.format(Locale.ROOT, "RT60: %.2fs  |  Enclosure: %.0f%%  |  Bounces: %d",
                            live.estimatedRt60Seconds(), live.enclosureFactor() * 100f, live.maxBounceReached());
                },
                cLeft, cW, rowH, curY, List.of(
                        switchOpt(x, w, "occlusion", cfg.artOcclusionEnabled,
                                val -> {
                                    cfg.artOcclusionEnabled = val;
                                    cfg.applyToEngine();
                                }),
                        sliderOpt(x, w, "occ_strength", (cfg.artOcclusionStrength - 0.20) / 1.80,
                                v -> String.format(Locale.ROOT, "%.2fx", 0.20 + v * 1.80),
                                v -> {
                                    cfg.artOcclusionStrength = (float) (0.20 + v * 1.80);
                                    cfg.applyToEngine();
                                }),
                        switchOpt(x, w, "early_refl", cfg.artEarlyReflectionsEnabled,
                                val -> {
                                    cfg.artEarlyReflectionsEnabled = val;
                                    cfg.applyToEngine();
                                }),
                        sliderOpt(x, w, "early_refl_scale", cfg.artEarlyReflectionScale / 1.50,
                                v -> Math.round(v * 150.0) + "%",
                                v -> {
                                    cfg.artEarlyReflectionScale = (float) (v * 1.50);
                                    cfg.applyToEngine();
                                }),
                        switchOpt(x, w, "reverb", cfg.artReverbEnabled,
                                val -> {
                                    cfg.artReverbEnabled = val;
                                    cfg.applyToEngine();
                                }),
                        sliderOpt(x, w, "reverb_scale", cfg.artReverbWetScale / 1.50,
                                v -> Math.round(v * 150.0) + "%",
                                v -> {
                                    cfg.artReverbWetScale = (float) (v * 1.50);
                                    cfg.applyToEngine();
                                }),
                        switchOpt(x, w, "air_fluid", cfg.artAirAndFluidDamping,
                                val -> {
                                    cfg.artAirAndFluidDamping = val;
                                    cfg.applyToEngine();
                                })
                ));
    }

    // -------------------------------------------------------------------------
    // Shared Builders & Tree Layout
    // -------------------------------------------------------------------------
    private WidgetAtYFactory dropdownOpt(int x, int w, String optKey, List<String> opts, int initIdx, Consumer<Integer> onSelect) {
        String key = "jz.audio.opt." + optKey;
        return y -> new CyberDropdownWidget(x, y, w, 20, tr(key), opts, initIdx, onSelect, tr(key + ".desc"), null);
    }

    private WidgetAtYFactory switchOpt(int x, int w, String optKey, boolean initVal, Consumer<Boolean> onToggle) {
        String key = "jz.audio.opt." + optKey;
        return y -> new CyberSwitchWidget(x, y, w, 20, Component.literal(tr(key)), initVal, onToggle, tr(key + ".desc"), null);
    }

    private WidgetAtYFactory sliderOpt(int x, int w, String optKey, double normVal,
                                       Function<Double, String> formatter, Consumer<Double> onChange) {
        String key = "jz.audio.opt." + optKey;
        return y -> new CyberSliderWidget(x, y, w, 20, tr(key), normVal, formatter, onChange, tr(key + ".desc"), null);
    }

    private void addTreeGroup(
            String groupId,
            String title,
            boolean defaultOpen,
            Supplier<String> dynamicDescription,
            int contentLeft,
            int contentWidth,
            int rowH,
            int[] cursorY,
            List<WidgetAtYFactory> childFactories) {
        boolean expanded = isGroupExpanded(groupId, defaultOpen);
        CyberCollapsibleGroupWidget header = new CyberCollapsibleGroupWidget(
                contentLeft, cursorY[0], contentWidth, 21,
                groupId, title, childFactories.size(), expanded,
                () -> toggleGroup(groupId, defaultOpen),
                "", null
        );
        dynamicDescriptions.put(header, dynamicDescription);
        registerRightWidget(header);
        cursorY[0] += 25;

        List<AbstractWidget> children = new ArrayList<>(childFactories.size());
        for (WidgetAtYFactory factory : childFactories) {
            AbstractWidget child = factory.create(cursorY[0]);
            registerRightWidget(child);
            children.add(child);
            if (expanded) {
                cursorY[0] += rowH;
            }
        }
        cursorY[0] += expanded ? 4 : 2;
        activeTreeGroups.add(new TreeGroupRecord(header, children, rowH));
    }

    private int computeLeftPanelWidth() {
        return Math.max(176, (int) (this.width / 4.2f));
    }

    private void renderTreeConnectorsSkia(Skia2DRenderer skia) {
        int viewTop = 44;
        int viewBot = this.height - 10;

        for (TreeGroupRecord group : activeTreeGroups) {
            float eT = group.header().getExpandAnimationProgress();
            if (eT <= 0.05f || group.children().isEmpty()) continue;

            int trunkColor = JZUiAnimator.scaleAlpha(JZVideoPalette.PALETTE_003D7D, eT);
            int branchAccent = JZUiAnimator.scaleAlpha(JZVideoPalette.PALETTE_17458F, eT);
            int nodeDotColor = JZUiAnimator.scaleAlpha(JZVideoPalette.PALETTE_8D8477, eT);

            float trunkX = group.header().getTreeAnchorX();
            float trunkStartY = Math.max(viewTop + 1.0f, group.header().getTreeAnchorBottomY());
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

    private void updateAnimatedLayout(float dtSec) {
        int yCursor = 48;
        int viewTop = 44;
        int viewBot = this.height - 10;

        int totalAnimatedH = 0;
        for (TreeGroupRecord grp : activeTreeGroups) {
            grp.header().advanceExpandAnimation(dtSec);
            float eT = grp.header().getExpandAnimationProgress();
            int childrenSpan = Math.round(grp.children().size() * grp.rowH() * eT);
            totalAnimatedH += 25 + childrenSpan + (eT > 0.5f ? 4 : 2);
        }
        int visibleRowsH = Math.max(24, (this.height - 16) - 48);
        this.maxScroll = Math.max(0, totalAnimatedH - visibleRowsH);
        this.scrollOffset = Math.max(0, Math.min(this.maxScroll, this.scrollOffset));
        this.visualScrollOffset = JZUiAnimator.approach(this.visualScrollOffset, (float) this.scrollOffset, dtSec, 18.0f);
        int scrollPx = Math.round(this.visualScrollOffset);

        for (TreeGroupRecord grp : activeTreeGroups) {
            CyberCollapsibleGroupWidget hdr = grp.header();
            float eT = hdr.getExpandAnimationProgress();
            int hdrY = yCursor - scrollPx;
            hdr.setY(hdrY);
            boolean hdrInside = (hdrY >= viewTop - 2) && (hdrY + hdr.getHeight() <= viewBot + 2);
            hdr.visible = hdrInside;
            hdr.active = hdrInside;
            yCursor += 25;

            int childCount = grp.children().size();
            int fullSpan = childCount * grp.rowH();
            int revealSpan = Math.round(fullSpan * eT);
            int groupRevealBottom = yCursor + revealSpan;

            for (int c = 0; c < childCount; c++) {
                AbstractWidget child = grp.children().get(c);
                int naturalChildY = yCursor + c * grp.rowH();
                int slideOffset = Math.round((1.0f - eT) * Math.min(18.0f, (c + 1) * 5.0f));
                int animBaseY = naturalChildY - slideOffset;
                int childY = animBaseY - scrollPx;
                child.setY(childY);

                boolean revealed = eT >= 0.08f && (animBaseY + child.getHeight() - 4 <= groupRevealBottom);
                boolean inside = revealed && (childY >= viewTop - 2) && (childY + child.getHeight() <= viewBot + 2);
                child.visible = inside;
                child.active = inside && eT >= 0.45f;
            }
            yCursor += revealSpan + (eT > 0.5f ? 4 : 2);
        }
    }

    private void updateScrolledWidgetPositions() {
        updateAnimatedLayout(0.0f);
    }

    private String resolveWidgetDescription(AbstractWidget widget) {
        Supplier<String> dynamic = dynamicDescriptions.get(widget);
        if (dynamic != null) {
            return dynamic.get();
        }
        return JZRichTooltipRenderer.defaultWidgetDescription(widget);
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
        long nowNanos = System.nanoTime();
        float dtSec = JZUiAnimator.computeDtSec(lastLayoutAnimNanos, nowNanos);
        lastLayoutAnimNanos = nowNanos;
        updateAnimatedLayout(dtSec);

        int leftWidth = computeLeftPanelWidth();
        String[] categories = localizedCategories();
        String[] actions = localizedActions();
        String leftOverview = tr("jz.audio.cat_overview." + activeCategory);

        MiniaudioAudioEngine audioEngine = MiniaudioAudioEngine.getInstance();
        String layoutBadge = audioEngine.isEngineReady()
                ? MiniaudioAudioEngine.describeLayout(audioEngine.getChannels())
                : "Init";
        String rightDetail = (actionToast != null)
                ? actionToast
                : (categories[activeCategory] + "  [" + layoutBadge + "]");

        JZRichTooltipRenderer.updateHoverFromWidgets(
                hoverTracker, rightWidgets, openDropdowns, this::resolveWidgetDescription, mouseX, mouseY);

        Skia2DRenderer skia = Skia2DRenderer.getInstance();
        if (skia.isVectorUiReady()) {
            JZMenuChrome.renderSkiaChrome(
                    skia, this.width, this.height, leftWidth,
                    tr("jz.audio.title"), tr("jz.menu.workspace"), rightDetail,
                    categories, activeCategory, leftOverview, actions, mouseX, mouseY);
            renderTreeConnectorsSkia(skia);
            super.render(guiGraphics, mouseX, mouseY, partialTick);
            JZMenuChrome.renderScrollbarSkia(skia, this.width, this.height, Math.round(visualScrollOffset), maxScroll);
            for (CyberDropdownWidget drop : openDropdowns) {
                drop.renderDropdownOverlay(guiGraphics, mouseX, mouseY);
            }
            JZRichTooltipRenderer.renderOverlayIfReady(
                    skia, guiGraphics, this.font, hoverTracker, mouseX, mouseY, this.width, this.height);
            return;
        }

        JZMenuChrome.renderFallbackChrome(
                guiGraphics, this.font, this.width, this.height, leftWidth,
                tr("jz.audio.title"), tr("jz.menu.workspace"), rightDetail,
                categories, activeCategory, leftOverview, actions);
        super.render(guiGraphics, mouseX, mouseY, partialTick);
        for (CyberDropdownWidget drop : openDropdowns) {
            drop.renderDropdownOverlay(guiGraphics, mouseX, mouseY);
        }
        JZRichTooltipRenderer.renderOverlayIfReady(
                null, guiGraphics, this.font, hoverTracker, mouseX, mouseY, this.width, this.height);
    }

    @FunctionalInterface
    private interface WidgetAtYFactory {
        AbstractWidget create(int y);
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
            int next = (int) Math.round(scrollOffset - delta * 24.0);
            scrollOffset = Math.max(0, Math.min(maxScroll, next));
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, delta);
    }

    private record TreeGroupRecord(CyberCollapsibleGroupWidget header, List<AbstractWidget> children, int rowH) {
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

    private static final class HitboxButton extends Button {
        HitboxButton(int x, int y, int w, int h, String label, OnPress onPress) {
            super(x, y, w, h, Component.literal(label), onPress, DEFAULT_NARRATION);
        }

        @Override
        protected void renderWidget(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
            // Rendered via JZMenuChrome / Skia2DRenderer
        }
    }
}
