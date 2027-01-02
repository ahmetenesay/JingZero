package net.chiretallyn.jing_zero.ui.video;

import net.chiretallyn.jing_zero.ui.JZLocale;
import net.chiretallyn.jing_zero.ui.Skia2DRenderer;
import net.chiretallyn.jing_zero.vulkan.texture.VulkanPbrMaterialManager;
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
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * JingZero Video Settings Screen.
 * <p>
 * Layout:
 * <ul>
 *   <li><b>Left Acacia Sidebar:</b> 8 coherent categories arranged in a 2-column x 4-row grid,
 *       a left-aligned long category overview card, and 4 action buttons.</li>
 *   <li><b>Right Dark Diamond Blue Workspace:</b> Collapsible tree groups and interactive Skia vector controls.</li>
 *   <li><b>0.5s Rich Tooltip Balloon:</b> Dynamically sized grayscale hover balloon positioned on a free cursor side,
 *       supporting bullet lists, ASCII/CMD diagrams, and automatic Markdown grayscale tables.</li>
 * </ul>
 */
public class JZVideoSettingsScreen extends Screen {

    private static final int CATEGORY_COUNT = 8;
    private static final int TREE_INDENT = 24;

    private static final int[] ZSTD_CANONICAL_LEVELS = {1, 3, 9, 13, 16, 19, 20, 22};
    private static final double[] ZSTD_MARKER_POSITIONS = new double[ZSTD_CANONICAL_LEVELS.length];
    private static final int[] ZSTD_MARKER_COLORS = {
            JZVideoPalette.PALETTE_8D8477,
            JZVideoPalette.PALETTE_7A7164,
            JZVideoPalette.PALETTE_696259,
            JZVideoPalette.PALETTE_003464,
            JZVideoPalette.PALETTE_003D7C,
            JZVideoPalette.PALETTE_133A72,
            JZVideoPalette.PALETTE_17458F,
            JZVideoPalette.PALETTE_8D8477
    };

    static {
        for (int i = 0; i < ZSTD_CANONICAL_LEVELS.length; i++) {
            ZSTD_MARKER_POSITIONS[i] = (ZSTD_CANONICAL_LEVELS[i] - 1.0) / 21.0;
        }
    }

    private final Screen parent;
    private final Options options;
    private final JZVideoConfig cfg = JZVideoConfig.getInstance();

    private int activeCategory = 0;
    private int scrollOffset = 0;
    private float visualScrollOffset = 0.0f;
    private long lastLayoutAnimNanos = 0L;
    private int maxScroll = 0;
    private final JZRichTooltipRenderer.HoverTracker hoverTracker = new JZRichTooltipRenderer.HoverTracker();

    private final Map<String, Boolean> groupExpandedState = new HashMap<>();
    private final List<AbstractWidget> rightWidgets = new ArrayList<>();
    private final List<Integer> rightWidgetBaseY = new ArrayList<>();
    private final List<CyberDropdownWidget> openDropdowns = new ArrayList<>();
    private final List<TreeGroupRecord> activeTreeGroups = new ArrayList<>();
    private AbstractWidget aaDropdownWidget = null;
    private AbstractWidget rgssDropdownWidget = null;
    private String actionToast = null;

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

    public JZVideoSettingsScreen(Screen parent, Options options) {
        super(Component.literal(JZLocale.tr("jz.video.title")));
        this.parent = parent;
        this.options = options;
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
            cats[i] = tr("jz.video.cat." + i);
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

    private static String formatBaseMipRes(int mip) {
        int baseRes = VulkanPbrMaterialManager.getConfiguredPbrResolution();
        int res = Math.max(16, baseRes >> Math.max(0, Math.min(6, mip)));
        String kTag = (res >= 4096) ? "4K - " : ((res >= 2048) ? "2K - " : ((res >= 1024) ? "1K - " : ""));
        return res + " " + tr("jz.menu.pixels") + " (" + kTag + "Mip " + mip + ")";
    }

    private static Function<Double, String> pctFmt() {
        return v -> "%" + ((int) Math.round(v * 100.0));
    }

    private boolean isGroupExpanded(String groupId, boolean defaultOpen) {
        return groupExpandedState.computeIfAbsent(groupId, k -> defaultOpen);
    }

    private void rebuildUI() {
        clearWidgets();
        rightWidgets.clear();
        rightWidgetBaseY.clear();
        openDropdowns.clear();
        activeTreeGroups.clear();
        aaDropdownWidget = null;
        rgssDropdownWidget = null;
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
            cfg.save();
            options.save();
            this.actionToast = tr("jz.video.saved_feedback");
        }));
        addRenderableWidget(new HitboxButton(btnPad * 2 + btnW, btnY1, btnW, btnH, actions[1], btn -> {
            cfg.save();
            options.save();
            if (minecraft != null) minecraft.setScreen(parent);
        }));
        addRenderableWidget(new HitboxButton(btnPad, btnY2, btnW, btnH, actions[2], btn -> {
            cfg.load();
            options.load();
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

        switch (activeCategory) {
            case 0 -> buildDisplayAndCamera(contentLeft, contentWidth, childLeft, childWidth, rowH, cursorY);
            case 1 -> buildLightingAndRays(contentLeft, contentWidth, childLeft, childWidth, rowH, cursorY);
            case 2 -> buildTexturesAndSurface(contentLeft, contentWidth, childLeft, childWidth, rowH, cursorY);
            case 3 -> buildScalingAndAA(contentLeft, contentWidth, childLeft, childWidth, rowH, cursorY);
            case 4 -> buildAtmosphereAndFluids(contentLeft, contentWidth, childLeft, childWidth, rowH, cursorY);
            case 5 -> buildWorldAndHorizon(contentLeft, contentWidth, childLeft, childWidth, rowH, cursorY);
            case 6 -> buildEffectsAndOutline(contentLeft, contentWidth, childLeft, childWidth, rowH, cursorY);
            default -> buildEngineAndStorage(contentLeft, contentWidth, childLeft, childWidth, rowH, cursorY);
        }

        int totalRowsH = Math.max(0, cursorY[0] - 48);
        int visibleRowsH = Math.max(24, (this.height - 16) - 48);
        this.maxScroll = Math.max(0, totalRowsH - visibleRowsH);
        updateScrolledWidgetPositions();
    }

    @Override
    protected void init() {
        super.init();
        rebuildUI();
    }

    private void addTreeGroup(
            String groupId,
            String title,
            boolean defaultOpen,
            String description,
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
                description, null
        );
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

    // -------------------------------------------------------------------------
    // Category 0: Display & Camera
    // -------------------------------------------------------------------------
    private void buildDisplayAndCamera(int cLeft, int cW, int x, int w, int rowH, int[] curY) {
        addTreeGroup("cat0_display", tr("jz.video.grp.display"), true, tr("jz.video.grp.display.desc"),
                cLeft, cW, rowH, curY, List.of(
                        dropdownOpt(x, w, "resolution", trOptions("jz.video.val.res", 4), cfg.resolutionIndex,
                                idx -> {
                                    cfg.resolutionIndex = idx;
                                    cfg.applyToEngine();
                                }),
                        dropdownOpt(x, w, "ui_scale", List.of(tr("jz.menu.state.auto"), "1x", "2x", "3x", "4x"),
                                Math.max(0, Math.min(4, options.guiScale().get())),
                                idx -> {
                                    options.guiScale().set(idx);
                                    if (minecraft != null) minecraft.resizeDisplay();
                                }),
                        switchOpt(x, w, "vsync", options.enableVsync().get(), val -> {
                            options.enableVsync().set(val);
                            if (minecraft != null && minecraft.getWindow() != null) {
                                minecraft.getWindow().updateVsync(val);
                            }
                        }),
                        y -> {
                            int curFps = options.framerateLimit().get();
                            double fpsNorm = curFps >= 260 ? 1.0 : (curFps - 10.0) / 250.0;
                            return new CyberSliderWidget(x, y, w, 20, tr("jz.video.opt.max_fps"), fpsNorm,
                                    v -> {
                                        int f = (int) Math.round(10 + v * 250);
                                        return f >= 260 ? tr("jz.menu.state.unlimited") : (f + " FPS");
                                    },
                                    v -> {
                                        int f = (int) Math.round(10 + v * 250);
                                        options.framerateLimit().set(f >= 260 ? 260 : f);
                                    },
                                    tr("jz.video.opt.max_fps.desc"), null);
                        },
                        sliderOpt(x, w, "fov", (options.fov().get() - 30.0) / 80.0,
                                v -> ((int) Math.round(30 + v * 80)) + "°",
                                v -> options.fov().set((int) Math.round(30 + v * 80)))
                ));

        addTreeGroup("cat0_camera", tr("jz.video.grp.camera"), true, tr("jz.video.grp.camera.desc"),
                cLeft, cW, rowH, curY, List.of(
                        switchOpt(x, w, "auto_exposure", cfg.autoExposureEnabled,
                                val -> {
                                    cfg.autoExposureEnabled = val;
                                    cfg.applyToEngine();
                                }),
                        sliderOpt(x, w, "ae_target", (cfg.autoExposureKey - 0.10) / 0.35,
                                v -> String.format(Locale.ROOT, "%.2f EV", 0.10 + v * 0.35),
                                v -> {
                                    cfg.autoExposureKey = (float) (0.10 + v * 0.35);
                                    cfg.applyToEngine();
                                }),
                        sliderOpt(x, w, "manual_exposure", (cfg.exposure - 0.4) / 1.6,
                                v -> String.format(Locale.ROOT, "%.2fx", 0.4 + v * 1.6),
                                v -> {
                                    cfg.exposure = (float) (0.4 + v * 1.6);
                                    cfg.applyToEngine();
                                }),
                        sliderOpt(x, w, "gamma", options.gamma().get(),
                                v -> "%" + ((int) Math.round(v * 100.0)),
                                v -> options.gamma().set(v)),
                        sliderOpt(x, w, "contrast", (cfg.contrast - 0.80) / 0.45,
                                v -> "%" + ((int) Math.round((0.80 + v * 0.45) * 100.0)),
                                v -> {
                                    cfg.contrast = (float) (0.80 + v * 0.45);
                                    cfg.applyToEngine();
                                })
                ));
    }

    // -------------------------------------------------------------------------
    // Category 1: Lighting & Rays
    // -------------------------------------------------------------------------
    private void buildLightingAndRays(int cLeft, int cW, int x, int w, int rowH, int[] curY) {
        addTreeGroup("cat1_lighting", tr("jz.video.grp.lighting"), true, tr("jz.video.grp.lighting.desc"),
                cLeft, cW, rowH, curY, List.of(
                        dropdownOpt(x, w, "render_pipeline", trOptions("jz.video.val.shadercat", 3), cfg.shaderCategory,
                                idx -> {
                                    cfg.shaderCategory = idx;
                                    cfg.applyToEngine();
                                }),
                        dropdownOpt(x, w, "lighting_preset", trOptions("jz.video.val.shadertype", 4), cfg.shaderType,
                                idx -> {
                                    cfg.shaderType = idx;
                                    cfg.applyToEngine();
                                }),
                        switchOpt(x, w, "gi", cfg.giEnabled,
                                val -> {
                                    cfg.giEnabled = val;
                                    cfg.applyToEngine();
                                }),
                        switchOpt(x, w, "gi_stability", cfg.antitheticGi,
                                val -> {
                                    cfg.antitheticGi = val;
                                    cfg.applyToEngine();
                                }),
                        sliderOpt(x, w, "light_bounces", (cfg.maxBounces - 1.0) / 3.0,
                                v -> String.valueOf((int) Math.round(1 + v * 3)),
                                v -> {
                                    cfg.maxBounces = (int) Math.round(1 + v * 3);
                                    cfg.applyToEngine();
                                }),
                        sliderOpt(x, w, "rays_per_pixel", (cfg.samplesPerPixel - 1.0) / 3.0,
                                v -> ((int) Math.round(1 + v * 3)) + " SPP",
                                v -> {
                                    cfg.samplesPerPixel = (int) Math.round(1 + v * 3);
                                    cfg.applyToEngine();
                                }),
                        switchOpt(x, w, "shadows", cfg.shadowsEnabled,
                                val -> {
                                    cfg.shadowsEnabled = val;
                                    cfg.applyToEngine();
                                }),
                        dropdownOpt(x, w, "shadow_softness", trOptions("jz.video.val.shadowsoft", 3), cfg.shadowSoftness,
                                idx -> {
                                    cfg.shadowSoftness = idx;
                                    cfg.applyToEngine();
                                }),
                        dropdownOpt(x, w, "shadow_map_res", trOptions("jz.video.val.shadowres", 4), cfg.shadowMapResolution,
                                idx -> {
                                    cfg.shadowMapResolution = idx;
                                    cfg.applyToEngine();
                                }),
                        sliderOpt(x, w, "refraction_depth", (cfg.maxTransBounces - 1.0) / 6.0,
                                v -> String.valueOf(1 + (int) Math.round(v * 6.0)),
                                v -> {
                                    cfg.maxTransBounces = 1 + (int) Math.round(v * 6.0);
                                    cfg.applyToEngine();
                                })
                ));

        addTreeGroup("cat1_reflections", tr("jz.video.grp.reflections"), true, tr("jz.video.grp.reflections.desc"),
                cLeft, cW, rowH, curY, List.of(
                        switchOpt(x, w, "rt_reflections", cfg.rtSpecReflections,
                                val -> {
                                    cfg.rtSpecReflections = val;
                                    cfg.applyToEngine();
                                }),
                        switchOpt(x, w, "sky_ibl", cfg.rtSkyIbl,
                                val -> {
                                    cfg.rtSkyIbl = val;
                                    cfg.applyToEngine();
                                }),
                        dropdownOpt(x, w, "sunburst_glare", trOptions("jz.video.val.glare", 4), cfg.anisoGlareMode,
                                idx -> {
                                    cfg.anisoGlareMode = idx;
                                    cfg.applyToEngine();
                                })
                ));
    }

    // -------------------------------------------------------------------------
    // Category 2: Textures & Surface
    // -------------------------------------------------------------------------
    private void buildTexturesAndSurface(int cLeft, int cW, int x, int w, int rowH, int[] curY) {
        addTreeGroup("cat2_textures", tr("jz.video.grp.textures"), true, tr("jz.video.grp.textures.desc"),
                cLeft, cW, rowH, curY, List.of(
                        sliderOpt(x, w, "base_tex_res", cfg.baseTextureMipLevel / 6.0,
                                v -> formatBaseMipRes((int) Math.round(v * 6.0)),
                                v -> {
                                    cfg.baseTextureMipLevel = (int) Math.round(v * 6.0);
                                    cfg.applyToEngine();
                                }),
                        sliderOpt(x, w, "mipmap_levels", options.mipmapLevels().get() / 4.0,
                                v -> tr("jz.menu.level", (int) Math.round(v * 4)),
                                v -> options.mipmapLevels().set((int) Math.round(v * 4))),
                        sliderOpt(x, w, "mip_bias", (cfg.mipLodBias + 1.0) / 2.0,
                                v -> {
                                    float b = Math.round((-1.0f + v.floatValue() * 2.0f) * 4.0f) / 4.0f;
                                    return String.format(Locale.ROOT, "%+.2f", b);
                                },
                                v -> {
                                    cfg.mipLodBias = Math.round((-1.0f + v.floatValue() * 2.0f) * 4.0f) / 4.0f;
                                    cfg.applyToEngine();
                                }),
                        dropdownOpt(x, w, "tex_filter", trOptions("jz.video.val.texfilt", 3), cfg.textureFilterMode,
                                idx -> {
                                    cfg.textureFilterMode = idx;
                                    cfg.applyToEngine();
                                }),
                        dropdownOpt(x, w, "anisotropy",
                                List.of("1x", "2x", "4x", "8x", "16x"), cfg.anisotropyIndex,
                                idx -> {
                                    cfg.anisotropyIndex = idx;
                                    cfg.applyToEngine();
                                }),
                        switchOpt(x, w, "highres_detail", cfg.highResTextureEnhance,
                                val -> {
                                    cfg.highResTextureEnhance = val;
                                    cfg.applyToEngine();
                                })
                ));

        addTreeGroup("cat2_surface", tr("jz.video.grp.surface"), true, tr("jz.video.grp.surface.desc"),
                cLeft, cW, rowH, curY, List.of(
                        switchOpt(x, w, "pom", cfg.pomEnabled,
                                val -> {
                                    cfg.pomEnabled = val;
                                    cfg.applyToEngine();
                                }),
                        dropdownOpt(x, w, "pom_quality", trOptions("jz.video.val.pomq", 4), cfg.pomQuality,
                                idx -> {
                                    cfg.pomQuality = idx;
                                    cfg.applyToEngine();
                                }),
                        sliderOpt(x, w, "pom_depth", (cfg.pomHeightDepth - 0.01) / 0.17,
                                v -> String.format(Locale.ROOT, "%.3f", 0.01 + v * 0.17),
                                v -> {
                                    cfg.pomHeightDepth = (float) (0.01 + v * 0.17);
                                    cfg.applyToEngine();
                                }),
                        sliderOpt(x, w, "edge_crispness", cfg.materializeEdgePower / 1.5,
                                v -> "%" + ((int) Math.round((v * 1.5) * 100.0)),
                                v -> {
                                    cfg.materializeEdgePower = (float) (v * 1.5);
                                    cfg.applyToEngine();
                                }),
                        sliderOpt(x, w, "normal_strength", cfg.normalStrength / 2.0,
                                v -> "%" + ((int) Math.round((v * 2.0) * 100.0)),
                                v -> {
                                    cfg.normalStrength = (float) (v * 2.0);
                                    cfg.applyToEngine();
                                }),
                        sliderOpt(x, w, "ao_strength", cfg.aoStrength / 1.5,
                                v -> "%" + ((int) Math.round((v * 1.5) * 100.0)),
                                v -> {
                                    cfg.aoStrength = (float) (v * 1.5);
                                    cfg.applyToEngine();
                                }),
                        sliderOpt(x, w, "glass_ior", (cfg.glassIor - 1.10) / 0.70,
                                v -> String.format(Locale.ROOT, "%.2f", 1.10 + v * 0.70),
                                v -> {
                                    cfg.glassIor = (float) (1.10 + v * 0.70);
                                    cfg.applyToEngine();
                                })
                ));
    }

    // -------------------------------------------------------------------------
    // Category 3: Scaling, AA & Latency
    // -------------------------------------------------------------------------
    private void buildScalingAndAA(int cLeft, int cW, int x, int w, int rowH, int[] curY) {
        addTreeGroup("cat3_upscaling", tr("jz.video.grp.upscaling"), true, tr("jz.video.grp.upscaling.desc"),
                cLeft, cW, rowH, curY, List.of(
                        dropdownOpt(x, w, "upscale_tech", trOptions("jz.video.val.upscale", 6), cfg.upscalingType,
                                idx -> {
                                    cfg.upscalingType = idx;
                                    cfg.applyToEngine();
                                    syncAiUpscalingLockState();
                                }),
                        dropdownOpt(x, w, "upscale_mode", trOptions("jz.video.val.upmode", 7), cfg.upscalingMode,
                                idx -> {
                                    cfg.upscalingMode = idx;
                                    cfg.applyToEngine();
                                }),
                        dropdownOpt(x, w, "quality_preset", trOptions("jz.video.val.qprof", 4), cfg.qualityImprovementMode,
                                idx -> {
                                    cfg.qualityImprovementMode = idx;
                                    cfg.applyToEngine();
                                }),
                        dropdownOpt(x, w, "frame_gen", trOptions("jz.video.val.dlssg", 2), cfg.dlssFrameGenMode,
                                idx -> {
                                    cfg.dlssFrameGenMode = idx;
                                    cfg.applyToEngine();
                                }),
                        switchOpt(x, w, "ray_recon", cfg.dlssRayReconstruction,
                                val -> {
                                    cfg.dlssRayReconstruction = val;
                                    cfg.applyToEngine();
                                }),
                        switchOpt(x, w, "deep_color", cfg.deepDvcEnabled,
                                val -> {
                                    cfg.deepDvcEnabled = val;
                                    cfg.applyToEngine();
                                }),
                        sliderOpt(x, w, "deep_color_strength", cfg.deepDvcIntensity,
                                v -> "%" + ((int) Math.round(v * 100.0)),
                                v -> {
                                    cfg.deepDvcIntensity = v.floatValue();
                                    cfg.applyToEngine();
                                }),
                        sliderOpt(x, w, "deep_color_sat", cfg.deepDvcSaturationBoost,
                                v -> "%" + ((int) Math.round(v * 100.0)),
                                v -> {
                                    cfg.deepDvcSaturationBoost = v.floatValue();
                                    cfg.applyToEngine();
                                }),
                        switchOpt(x, w, "streamline_watermark", cfg.streamlineWatermark,
                                val -> {
                                    cfg.streamlineWatermark = val;
                                    cfg.applyToEngine();
                                }),
                        dropdownOpt(x, w, "xess_model", trOptions("jz.video.val.xessnet", 3),
                                Math.max(0, Math.min(2, cfg.xessNetworkModel)),
                                idx -> {
                                    cfg.xessNetworkModel = idx;
                                    cfg.applyToEngine();
                                }),
                        sliderOpt(x, w, "xess_reactive", (cfg.xessResponsiveMaskMax - 0.10) / 0.90,
                                v -> "%" + ((int) Math.round((0.10 + v * 0.90) * 100.0)),
                                v -> {
                                    cfg.xessResponsiveMaskMax = (float) (0.10 + v * 0.90);
                                    cfg.applyToEngine();
                                })
                ));

        addTreeGroup("cat3_aa", tr("jz.video.grp.antialiasing"), true, tr("jz.video.grp.antialiasing.desc"),
                cLeft, cW, rowH, curY, List.of(
                        y -> {
                            AbstractWidget wAa = dropdownOpt(x, w, "aa_mode", trOptions("jz.video.val.aa", 5), cfg.aaMode,
                                    idx -> {
                                        cfg.aaMode = idx;
                                        cfg.applyToEngine();
                                    }).create(y);
                            aaDropdownWidget = wAa;
                            syncAiUpscalingLockState();
                            return wAa;
                        },
                        y -> {
                            AbstractWidget wRgss = dropdownOpt(x, w, "rgss", trOptions("jz.video.val.rgss", 3), cfg.rgssMode,
                                    idx -> {
                                        cfg.rgssMode = idx;
                                        cfg.applyToEngine();
                                    }).create(y);
                            rgssDropdownWidget = wRgss;
                            syncAiUpscalingLockState();
                            return wRgss;
                        },
                        sliderOpt(x, w, "denoiser_passes", cfg.denoiserPasses / 4.0,
                                v -> tr("jz.menu.level", (int) Math.round(v * 4.0)),
                                v -> {
                                    cfg.denoiserPasses = (int) Math.round(v * 4.0);
                                    cfg.applyToEngine();
                                }),
                        sliderOpt(x, w, "sharpening", cfg.rcasSharpness,
                                v -> "%" + ((int) Math.round(v * 100.0)),
                                v -> {
                                    cfg.rcasSharpness = v.floatValue();
                                    cfg.applyToEngine();
                                })
                ));

        addTreeGroup("cat3_latency", tr("jz.video.grp.latency"), true, tr("jz.video.grp.latency.desc"),
                cLeft, cW, rowH, curY, List.of(
                        dropdownOpt(x, w, "low_latency", trOptions("jz.video.val.llmode", 3), cfg.lowLatencyMode,
                                idx -> {
                                    cfg.lowLatencyMode = idx;
                                    cfg.applyToEngine();
                                }),
                        dropdownOpt(x, w, "latency_provider", trOptions("jz.video.val.llprov", 3), cfg.lowLatencyProvider,
                                idx -> {
                                    cfg.lowLatencyProvider = idx;
                                    cfg.applyToEngine();
                                })
                ));
    }

    // -------------------------------------------------------------------------
    // Category 4: Atmosphere & Fluids
    // -------------------------------------------------------------------------
    private void buildAtmosphereAndFluids(int cLeft, int cW, int x, int w, int rowH, int[] curY) {
        addTreeGroup("cat4_atmosphere", tr("jz.video.grp.atmosphere"), true, tr("jz.video.grp.atmosphere.desc"),
                cLeft, cW, rowH, curY, List.of(
                        sliderOpt(x, w, "fog_density", cfg.fogMultiplier / 2.0,
                                v -> "%" + ((int) Math.round((v * 2.0) * 100.0)),
                                v -> {
                                    cfg.fogMultiplier = (float) (v * 2.0);
                                    cfg.applyToEngine();
                                }),
                        dropdownOpt(x, w, "light_shafts", trOptions("jz.video.val.shafts", 4), cfg.volumetricShaftsQuality,
                                idx -> {
                                    cfg.volumetricShaftsQuality = idx;
                                    cfg.applyToEngine();
                                }),
                        dropdownOpt(x, w, "cloud_style", trOptions("jz.video.val.cloudtype", 3), cfg.cloudType,
                                idx -> {
                                    cfg.cloudType = idx;
                                    cfg.applyToEngine();
                                }),
                        dropdownOpt(x, w, "cloud_type", trOptions("jz.video.val.cloudgenus", 6), cfg.cloudGenus,
                                idx -> {
                                    cfg.cloudGenus = idx;
                                    cfg.applyToEngine();
                                }),
                        sliderOpt(x, w, "cloud_altitude", (cfg.cloudAltitude - 140.0) / 500.0,
                                v -> ((int) Math.round(140.0 + v * 500.0)) + " " + tr("jz.menu.blocks"),
                                v -> {
                                    cfg.cloudAltitude = (float) Math.round(140.0 + v * 500.0);
                                    cfg.applyToEngine();
                                }),
                        sliderOpt(x, w, "cloud_thickness", (cfg.cloudThickness - 28.0) / 212.0,
                                v -> ((int) Math.round(28.0 + v * 212.0)) + " " + tr("jz.menu.blocks"),
                                v -> {
                                    cfg.cloudThickness = (float) Math.round(28.0 + v * 212.0);
                                    cfg.applyToEngine();
                                }),
                        sliderOpt(x, w, "cloud_density", (cfg.cloudDensity - 0.20) / 2.30,
                                v -> "%" + ((int) Math.round((0.20 + v * 2.30) * 100.0)),
                                v -> {
                                    cfg.cloudDensity = (float) (0.20 + v * 2.30);
                                    cfg.applyToEngine();
                                }),
                        sliderOpt(x, w, "cloud_coverage", (cfg.cloudCoverage - 0.10) / 0.80,
                                v -> "%" + ((int) Math.round((0.10 + v * 0.80) * 100.0)),
                                v -> {
                                    cfg.cloudCoverage = (float) (0.10 + v * 0.80);
                                    cfg.applyToEngine();
                                }),
                        sliderOpt(x, w, "cloud_clustering", cfg.cloudClustering,
                                v -> "%" + ((int) Math.round(v * 100.0)),
                                v -> {
                                    cfg.cloudClustering = v.floatValue();
                                    cfg.applyToEngine();
                                }),
                        sliderOpt(x, w, "cloud_scale", (cfg.cloudScale - 0.40) / 2.10,
                                v -> String.format(Locale.ROOT, "%.2fx", 0.40 + v * 2.10),
                                v -> {
                                    cfg.cloudScale = (float) (0.40 + v * 2.10);
                                    cfg.applyToEngine();
                                })
                ));

        addTreeGroup("cat4_fluids", tr("jz.video.grp.fluids"), true, tr("jz.video.grp.fluids.desc"),
                cLeft, cW, rowH, curY, List.of(
                        dropdownOpt(x, w, "water_style", trOptions("jz.video.val.liquid", 2), cfg.liquidType,
                                idx -> {
                                    cfg.liquidType = idx;
                                    cfg.applyToEngine();
                                }),
                        sliderOpt(x, w, "wave_strength", cfg.liquidWaveStrength / 2.50,
                                v -> "%" + ((int) Math.round((v * 2.50) * 100.0)),
                                v -> {
                                    cfg.liquidWaveStrength = (float) (v * 2.50);
                                    cfg.applyToEngine();
                                }),
                        sliderOpt(x, w, "caustics", cfg.liquidCausticsStrength / 2.50,
                                v -> "%" + ((int) Math.round((v * 2.50) * 100.0)),
                                v -> {
                                    cfg.liquidCausticsStrength = (float) (v * 2.50);
                                    cfg.applyToEngine();
                                }),
                        sliderOpt(x, w, "foam", cfg.liquidFoamStrength / 2.00,
                                v -> "%" + ((int) Math.round((v * 2.00) * 100.0)),
                                v -> {
                                    cfg.liquidFoamStrength = (float) (v * 2.00);
                                    cfg.applyToEngine();
                                }),
                        sliderOpt(x, w, "water_clarity", (cfg.liquidWaterClarity - 0.40) / 2.10,
                                v -> String.format(Locale.ROOT, "%.2fx", 0.40 + v * 2.10),
                                v -> {
                                    cfg.liquidWaterClarity = (float) (0.40 + v * 2.10);
                                    cfg.applyToEngine();
                                })
                ));
    }

    // -------------------------------------------------------------------------
    // Category 5: World & Distant Horizon
    // -------------------------------------------------------------------------
    private void buildWorldAndHorizon(int cLeft, int cW, int x, int w, int rowH, int[] curY) {
        addTreeGroup("cat5_distances", tr("jz.video.grp.distances"), true, tr("jz.video.grp.distances.desc"),
                cLeft, cW, rowH, curY, List.of(
                        sliderOpt(x, w, "render_dist", (options.renderDistance().get() - 2.0) / 30.0,
                                v -> ((int) Math.round(2 + v * 30)) + " " + tr("jz.menu.chunks"),
                                v -> options.renderDistance().set((int) Math.round(2 + v * 30))),
                        sliderOpt(x, w, "sim_dist", (options.simulationDistance().get() - 5.0) / 27.0,
                                v -> ((int) Math.round(5 + v * 27)) + " " + tr("jz.menu.chunks"),
                                v -> options.simulationDistance().set((int) Math.round(5 + v * 27))),
                        sliderOpt(x, w, "entity_dist", (options.entityDistanceScaling().get() - 0.5) / 4.5,
                                v -> "%" + ((int) Math.round((0.5 + v * 4.5) * 100.0)),
                                v -> options.entityDistanceScaling().set(0.5 + v * 4.5)),
                        sliderOpt(x, w, "dyn_block_dist", (cfg.dynamicBlockDistance - 2.0) / 30.0,
                                v -> ((int) Math.round(2 + v * 30)) + " " + tr("jz.menu.chunks"),
                                v -> {
                                    cfg.dynamicBlockDistance = (int) Math.round(2 + v * 30);
                                    cfg.applyToEngine();
                                }),
                        switchOpt(x, w, "adaptive_dist_raster", cfg.adaptiveDistanceRasterShading,
                                val -> {
                                    cfg.adaptiveDistanceRasterShading = val;
                                    cfg.applyToEngine();
                                }),
                        sliderOpt(x, w, "biome_blend", options.biomeBlendRadius().get() / 7.0,
                                v -> {
                                    int r = (int) Math.round(v * 7.0);
                                    int side = r * 2 + 1;
                                    return r == 0 ? tr("jz.menu.state.off") : (side + "x" + side);
                                },
                                v -> options.biomeBlendRadius().set((int) Math.round(v * 7.0))),
                        y -> {
                            ParticleStatus curPart = options.particles().get();
                            int partIdx = curPart == ParticleStatus.ALL ? 0 : (curPart == ParticleStatus.DECREASED ? 1 : 2);
                            return new CyberDropdownWidget(x, y, w, 20, tr("jz.video.opt.particles"),
                                    trOptions("jz.video.val.particles", 3), partIdx,
                                    idx -> options.particles().set(idx == 0 ? ParticleStatus.ALL
                                            : (idx == 1 ? ParticleStatus.DECREASED : ParticleStatus.MINIMAL)),
                                    tr("jz.video.opt.particles.desc"), null);
                        }
                ));

        addTreeGroup("cat5_horizon", tr("jz.video.grp.horizon"), true, tr("jz.video.grp.horizon.desc"),
                cLeft, cW, rowH, curY, List.of(
                        switchOpt(x, w, "dh_enabled", cfg.dhLodEnabled,
                                val -> {
                                    cfg.dhLodEnabled = val;
                                    cfg.applyToEngine();
                                }),
                        dropdownOpt(x, w, "dh_backend", trOptions("jz.video.val.dh_dev", 3), cfg.dhLodDevice,
                                idx -> {
                                    cfg.dhLodDevice = idx;
                                    cfg.applyToEngine();
                                }),
                        sliderOpt(x, w, "dh_levels", (cfg.dhLodLevels - 1.0) / 15.0,
                                v -> (1 + (int) Math.round(v * 15.0)) + " / 16",
                                v -> {
                                    cfg.dhLodLevels = 1 + (int) Math.round(v * 15.0);
                                    cfg.applyToEngine();
                                }),
                        sliderOpt(x, w, "dh_resolution", (cfg.dhLodResolutionScale - 1.0) / 7.0,
                                v -> {
                                    int sc = 1 + (int) Math.round(v * 7.0);
                                    return sc + "x / 8x" + (sc == 1 ? " (Std)" : (sc == 8 ? " (Ultra)" : ""));
                                },
                                v -> {
                                    cfg.dhLodResolutionScale = 1 + (int) Math.round(v * 7.0);
                                    cfg.applyToEngine();
                                }),
                        dropdownOpt(x, w, "dh_gen_algo", trOptions("jz.video.val.dh_gen_algo", 2), cfg.dhLodGenAlgorithm,
                                idx -> {
                                    cfg.dhLodGenAlgorithm = idx;
                                    cfg.applyToEngine();
                                }),
                        sliderOpt(x, w, "dh_threshold", (cfg.dhLodTransitionThreshold - 1.0) / 15.0,
                                v -> {
                                    int th = 1 + (int) Math.round(v * 15.0);
                                    return th + "x 64x64 (" + (th * 64) + " " + tr("jz.menu.blocks") + ")";
                                },
                                v -> {
                                    cfg.dhLodTransitionThreshold = 1 + (int) Math.round(v * 15.0);
                                    cfg.applyToEngine();
                                }),
                        sliderOpt(x, w, "dh_distance",
                                Math.max(0.0, Math.min(1.0, (cfg.dhLodDistanceBlocks - 256.0) / (65535.0 - 256.0))),
                                v -> {
                                    int steps = (int) Math.round(v * ((65535 - 256) / 64.0));
                                    int blocks = Math.min(65535, 256 + steps * 64);
                                    return blocks + " " + tr("jz.menu.blocks") + " (" + (blocks / 64) + "x)";
                                },
                                v -> {
                                    int steps = (int) Math.round(v * ((65535 - 256) / 64.0));
                                    cfg.dhLodDistanceBlocks = Math.min(65535, 256 + steps * 64);
                                    cfg.dhLodRadiusChunks = cfg.dhLodDistanceBlocks / 16;
                                    cfg.applyToEngine();
                                }),
                        dropdownOpt(x, w, "dh_textures", trOptions("jz.video.val.dh_tex", 2), cfg.dhLodTextureMode,
                                idx -> {
                                    cfg.dhLodTextureMode = idx;
                                    cfg.applyToEngine();
                                }),
                        dropdownOpt(x, w, "dh_geometry", trOptions("jz.video.val.dh_geo", 2), cfg.dhLodGeometryMode,
                                idx -> {
                                    cfg.dhLodGeometryMode = idx;
                                    cfg.applyToEngine();
                                }),
                        dropdownOpt(x, w, "dh_vol_flow", trOptions("jz.video.val.dh_vol", 2), cfg.dhVolumetricFlowMode,
                                idx -> {
                                    cfg.dhVolumetricFlowMode = idx;
                                    cfg.applyToEngine();
                                }),
                        switchOpt(x, w, "dh_raster_shading", cfg.dhRasterShadingOnly,
                                val -> {
                                    cfg.dhRasterShadingOnly = val;
                                    cfg.applyToEngine();
                                })
                ));
    }

    // -------------------------------------------------------------------------
    // Category 6: Post-Processing Effects & Outline
    // -------------------------------------------------------------------------
    private void buildEffectsAndOutline(int cLeft, int cW, int x, int w, int rowH, int[] curY) {
        addTreeGroup("cat6_bloom_space", tr("jz.video.grp.bloom_space"), true, tr("jz.video.grp.bloom_space.desc"),
                cLeft, cW, rowH, curY, List.of(
                        sliderOpt(x, w, "bloom", cfg.bloomIntensity / 1.5,
                                v -> "%" + ((int) Math.round((v * 1.5) * 100.0)),
                                v -> {
                                    cfg.bloomIntensity = (float) (v * 1.5);
                                    cfg.applyToEngine();
                                }),
                        switchOpt(x, w, "vignette", cfg.vignetteEnabled,
                                val -> {
                                    cfg.vignetteEnabled = val;
                                    cfg.applyToEngine();
                                }),
                        sliderOpt(x, w, "vignette_strength", (cfg.vignetteStrength - 0.01) / 0.34,
                                v -> "%" + ((int) Math.round((0.01 + v * 0.34) * 100.0)),
                                v -> {
                                    cfg.vignetteStrength = (float) (0.01 + v * 0.34);
                                    cfg.applyToEngine();
                                }),
                        switchOpt(x, w, "end_black_hole", cfg.endBlackHoleEnabled,
                                val -> {
                                    cfg.endBlackHoleEnabled = val;
                                    cfg.applyToEngine();
                                }),
                        sliderOpt(x, w, "end_bh_size", (cfg.endBlackHoleSize - 0.35) / 2.15,
                                v -> "%" + ((int) Math.round((0.35 + v * 2.15) * 100.0)),
                                v -> {
                                    cfg.endBlackHoleSize = (float) (0.35 + v * 2.15);
                                    cfg.applyToEngine();
                                }),
                        sliderOpt(x, w, "end_bh_speed", cfg.endBlackHoleCycleSpeed / 24.0,
                                v -> String.format(Locale.ROOT, "%.1fx", (v * 24.0 < 0.05) ? 0.0 : (v * 24.0)),
                                v -> {
                                    double spd = v * 24.0;
                                    cfg.endBlackHoleCycleSpeed = (spd < 0.05) ? 0.0f : (float) spd;
                                    cfg.applyToEngine();
                                }),
                        switchOpt(x, w, "end_pulsar", cfg.endPulsarEnabled,
                                val -> {
                                    cfg.endPulsarEnabled = val;
                                    cfg.applyToEngine();
                                }),
                        sliderOpt(x, w, "end_pulsar_size", (cfg.endPulsarSize - 0.35) / 2.15,
                                v -> "%" + ((int) Math.round((0.35 + v * 2.15) * 100.0)),
                                v -> {
                                    cfg.endPulsarSize = (float) (0.35 + v * 2.15);
                                    cfg.applyToEngine();
                                }),
                        sliderOpt(x, w, "end_pulsar_speed", cfg.endPulsarPulseSpeed / 24.0,
                                v -> String.format(Locale.ROOT, "%.1fx", (v * 24.0 < 0.05) ? 0.0 : (v * 24.0)),
                                v -> {
                                    double spd = v * 24.0;
                                    cfg.endPulsarPulseSpeed = (spd < 0.05) ? 0.0f : (float) spd;
                                    cfg.applyToEngine();
                                })
                ));

        addTreeGroup("cat6_filters", tr("jz.video.grp.creative_filters"), false, tr("jz.video.grp.creative_filters.desc"),
                cLeft, cW, rowH, curY, List.of(
                        dropdownOpt(x, w, "post_preset", trOptions("jz.video.val.postpreset", 12), cfg.postPresetMode,
                                idx -> {
                                    cfg.postPresetMode = idx;
                                    cfg.applyToEngine();
                                }),
                        sliderOpt(x, w, "post_retro", cfg.postRetroStrength, pctFmt(), v -> {
                            cfg.postRetroStrength = v.floatValue();
                            cfg.applyToEngine();
                        }),
                        sliderOpt(x, w, "post_pixel_size", (cfg.postRetroPixelSize - 1.0) / 15.0,
                                v -> ((int) Math.round(1.0 + v * 15.0)) + " " + tr("jz.menu.pixels"),
                                v -> {
                                    cfg.postRetroPixelSize = (float) Math.round(1.0 + v * 15.0);
                                    cfg.applyToEngine();
                                }),
                        sliderOpt(x, w, "post_color_levels", (cfg.postRetroColorLevels - 2.0) / 30.0,
                                v -> String.valueOf((int) Math.round(2.0 + v * 30.0)),
                                v -> {
                                    cfg.postRetroColorLevels = (float) Math.round(2.0 + v * 30.0);
                                    cfg.applyToEngine();
                                }),
                        sliderOpt(x, w, "post_crt", cfg.postCrtStrength, pctFmt(), v -> {
                            cfg.postCrtStrength = v.floatValue();
                            cfg.applyToEngine();
                        }),
                        sliderOpt(x, w, "post_crt_curve", cfg.postCrtCurvature, pctFmt(), v -> {
                            cfg.postCrtCurvature = v.floatValue();
                            cfg.applyToEngine();
                        }),
                        sliderOpt(x, w, "post_crt_scan", cfg.postCrtScanline, pctFmt(), v -> {
                            cfg.postCrtScanline = v.floatValue();
                            cfg.applyToEngine();
                        }),
                        sliderOpt(x, w, "post_horror", cfg.postHorrorIntensity, pctFmt(), v -> {
                            cfg.postHorrorIntensity = v.floatValue();
                            cfg.applyToEngine();
                        }),
                        sliderOpt(x, w, "post_horror_vig", cfg.postHorrorVignette, pctFmt(), v -> {
                            cfg.postHorrorVignette = v.floatValue();
                            cfg.applyToEngine();
                        }),
                        sliderOpt(x, w, "post_bw", cfg.postGrayscaleAmount, pctFmt(), v -> {
                            cfg.postGrayscaleAmount = v.floatValue();
                            cfg.applyToEngine();
                        }),
                        sliderOpt(x, w, "post_sepia", cfg.postSepiaAmount, pctFmt(), v -> {
                            cfg.postSepiaAmount = v.floatValue();
                            cfg.applyToEngine();
                        }),
                        sliderOpt(x, w, "post_thermal", cfg.postThermalVision, pctFmt(), v -> {
                            cfg.postThermalVision = v.floatValue();
                            cfg.applyToEngine();
                        }),
                        sliderOpt(x, w, "post_handheld", cfg.postGameBoyMode, pctFmt(), v -> {
                            cfg.postGameBoyMode = v.floatValue();
                            cfg.applyToEngine();
                        }),
                        sliderOpt(x, w, "post_nvg", cfg.postNightVision, pctFmt(), v -> {
                            cfg.postNightVision = v.floatValue();
                            cfg.applyToEngine();
                        }),
                        sliderOpt(x, w, "post_nvg_gain", (cfg.postNightVisionGain - 1.0) / 5.0,
                                v -> String.format(Locale.ROOT, "%.1fx", 1.0 + v * 5.0),
                                v -> {
                                    cfg.postNightVisionGain = (float) (1.0 + v * 5.0);
                                    cfg.applyToEngine();
                                }),
                        sliderOpt(x, w, "post_vhs", cfg.postVhsGlitch, pctFmt(), v -> {
                            cfg.postVhsGlitch = v.floatValue();
                            cfg.applyToEngine();
                        }),
                        sliderOpt(x, w, "post_chroma", cfg.postChromaticAberration, pctFmt(), v -> {
                            cfg.postChromaticAberration = v.floatValue();
                            cfg.applyToEngine();
                        }),
                        sliderOpt(x, w, "post_grain", cfg.postFilmGrain, pctFmt(), v -> {
                            cfg.postFilmGrain = v.floatValue();
                            cfg.applyToEngine();
                        }),
                        sliderOpt(x, w, "post_grain_size", (cfg.postFilmGrainSize - 1.0) / 3.0,
                                v -> String.format(Locale.ROOT, "%.1f px", 1.0 + v * 3.0),
                                v -> {
                                    cfg.postFilmGrainSize = (float) (1.0 + v * 3.0);
                                    cfg.applyToEngine();
                                }),
                        sliderOpt(x, w, "post_dream", cfg.postDreamGlow, pctFmt(), v -> {
                            cfg.postDreamGlow = v.floatValue();
                            cfg.applyToEngine();
                        }),
                        sliderOpt(x, w, "post_cel", cfg.postCelOutline, pctFmt(), v -> {
                            cfg.postCelOutline = v.floatValue();
                            cfg.applyToEngine();
                        }),
                        sliderOpt(x, w, "post_cel_thresh", (cfg.postCelThreshold - 0.1) / 1.4,
                                v -> String.format(Locale.ROOT, "%.2f", 0.1 + v * 1.4),
                                v -> {
                                    cfg.postCelThreshold = (float) (0.1 + v * 1.4);
                                    cfg.applyToEngine();
                                }),
                        sliderOpt(x, w, "post_posterize", cfg.postPosterizeLevels, pctFmt(), v -> {
                            cfg.postPosterizeLevels = v.floatValue();
                            cfg.applyToEngine();
                        }),
                        sliderOpt(x, w, "post_halftone", cfg.postHalftones, pctFmt(), v -> {
                            cfg.postHalftones = v.floatValue();
                            cfg.applyToEngine();
                        }),
                        sliderOpt(x, w, "post_radial_blur", cfg.postRadialBlur, pctFmt(), v -> {
                            cfg.postRadialBlur = v.floatValue();
                            cfg.applyToEngine();
                        }),
                        sliderOpt(x, w, "post_letterbox", cfg.postLetterboxAmount, pctFmt(), v -> {
                            cfg.postLetterboxAmount = v.floatValue();
                            cfg.applyToEngine();
                        }),
                        sliderOpt(x, w, "post_invert", cfg.postInvertColors, pctFmt(), v -> {
                            cfg.postInvertColors = v.floatValue();
                            cfg.applyToEngine();
                        }),
                        sliderOpt(x, w, "post_temp", (cfg.postColorTemp + 1.0) * 0.5,
                                v -> String.format(Locale.ROOT, "%+d%%", (int) Math.round((-1.0 + v * 2.0) * 100.0)),
                                v -> {
                                    cfg.postColorTemp = (float) (-1.0 + v * 2.0);
                                    cfg.applyToEngine();
                                }),
                        sliderOpt(x, w, "post_saturation", cfg.postSaturation * 0.5,
                                v -> "%" + ((int) Math.round((v * 2.0) * 100.0)),
                                v -> {
                                    cfg.postSaturation = (float) (v * 2.0);
                                    cfg.applyToEngine();
                                })
                ));

        addTreeGroup("cat6_outline", tr("jz.video.grp.outline"), true, tr("jz.video.grp.outline.desc"),
                cLeft, cW, rowH, curY, List.of(
                        dropdownOpt(x, w, "outline_mode", trOptions("jz.video.val.outline", 3), cfg.blockOutlineMode,
                                idx -> {
                                    cfg.blockOutlineMode = idx;
                                    cfg.applyToEngine();
                                }),
                        sliderOpt(x, w, "outline_rgb_speed", (cfg.blockOutlineRgbSpeed - 0.1) / 4.9,
                                v -> String.format(Locale.ROOT, "%.1fx", 0.1 + v * 4.9),
                                v -> {
                                    cfg.blockOutlineRgbSpeed = (float) (0.1 + v * 4.9);
                                    cfg.applyToEngine();
                                }),
                        y -> new CyberHexInputWidget(x, y, w, 20, tr("jz.video.opt.outline_hex"),
                                cfg.blockOutlineHex,
                                hex -> {
                                    cfg.blockOutlineHex = hex;
                                    cfg.applyToEngine();
                                },
                                tr("jz.video.opt.outline_hex.desc"), null),
                        sliderOpt(x, w, "outline_alpha", (cfg.blockOutlineAlpha - 0.10) / 0.90,
                                v -> "%" + ((int) Math.round((0.10 + v * 0.90) * 100.0)),
                                v -> {
                                    cfg.blockOutlineAlpha = (float) (0.10 + v * 0.90);
                                    cfg.applyToEngine();
                                }),
                        y -> new CyberHexInputWidget(x, y, w, 20, tr("jz.video.opt.enchant_glint_hex"),
                                cfg.enchantGlintHex,
                                hex -> {
                                    cfg.enchantGlintHex = hex;
                                    cfg.applyToEngine();
                                },
                                tr("jz.video.opt.enchant_glint_hex.desc"), null),
                        sliderOpt(x, w, "enchant_glint_intensity", cfg.enchantGlintIntensity / 2.0,
                                v -> "%" + ((int) Math.round((v * 2.0) * 100.0)),
                                v -> {
                                    cfg.enchantGlintIntensity = (float) (v * 2.0);
                                    cfg.applyToEngine();
                                }),
                        dropdownOpt(x, w, "enchant_glint_resolution",
                                List.of("512x", "1024x", "1536x", "2048x"),
                                switch (cfg.resolveEnchantGlintResolution()) {
                                    case 512 -> 0;
                                    case 1536 -> 2;
                                    case 2048 -> 3;
                                    default -> 1;
                                },
                                idx -> {
                                    cfg.enchantGlintResolution = switch (idx) {
                                        case 0 -> 512;
                                        case 2 -> 1536;
                                        case 3 -> 2048;
                                        default -> 1024;
                                    };
                                    cfg.applyToEngine();
                                }),
                        dropdownOpt(x, w, "button_style",
                                List.of("Beveled Stone", tr("jz.video.val.btntheme.0"),
                                        tr("jz.video.val.btntheme.1"), tr("jz.video.val.btntheme.2")),
                                Math.max(0, Math.min(3, cfg.genericButtonTheme)),
                                idx -> {
                                    cfg.genericButtonTheme = idx;
                                    cfg.applyToEngine();
                                })
                ));
    }

    // -------------------------------------------------------------------------
    // Category 7: Engine & Storage
    // -------------------------------------------------------------------------
    private void buildEngineAndStorage(int cLeft, int cW, int x, int w, int rowH, int[] curY) {
        addTreeGroup("cat7_processors", tr("jz.video.grp.processors"), true, tr("jz.video.grp.processors.desc"),
                cLeft, cW, rowH, curY, List.of(
                        dropdownOpt(x, w, "dev_rt", trOptions("jz.video.val.dev_rt", 3), cfg.rayTracingDevice,
                                idx -> {
                                    cfg.rayTracingDevice = idx;
                                    cfg.applyToEngine();
                                }),
                        dropdownOpt(x, w, "dev_vol", trOptions("jz.video.val.dev_vol", 3), cfg.volumetricDevice,
                                idx -> {
                                    cfg.volumetricDevice = idx;
                                    cfg.applyToEngine();
                                }),
                        dropdownOpt(x, w, "dev_compute", trOptions("jz.video.val.dev_comp", 3), cfg.computeMathDevice,
                                idx -> {
                                    cfg.computeMathDevice = idx;
                                    cfg.applyToEngine();
                                }),
                        dropdownOpt(x, w, "dev_denoiser", trOptions("jz.video.val.dev_den", 2), cfg.denoiserDevice,
                                idx -> {
                                    cfg.denoiserDevice = idx;
                                    cfg.applyToEngine();
                                }),
                        dropdownOpt(x, w, "shader_compile", trOptions("jz.video.val.compile", 2), cfg.shaderCompileType,
                                idx -> {
                                    cfg.shaderCompileType = idx;
                                    cfg.applyToEngine();
                                }),
                        switchOpt(x, w, "culling_enabled", cfg.cullingEnabled,
                                val -> {
                                    cfg.cullingEnabled = val;
                                    cfg.applyToEngine();
                                })
                ));

        var ladder = net.chiretallyn.jing_zero.vulkan.GpuFeatureLadder.getInstance();
        String archBadge = ladder.isProbed() ? ladder.getArchitecture().displayName : "Vulkan 1.4";
        String ladderDesc = tr("jz.video.grp.feature_ladder.desc") + "\nGPU: " + archBadge
                + " | OMM: " + ladder.getOmmTier().labelTr
                + " | SER: " + ladder.getSerTier().labelTr
                + " | Mesh: " + ladder.getMeshShaderTier().labelTr;
        addTreeGroup("cat7_feature_ladder", tr("jz.video.grp.feature_ladder"), true, ladderDesc,
                cLeft, cW, rowH, curY, List.of(
                        dropdownOpt(x, w, "gpu_omm_mode", trOptions("jz.video.val.feature_ladder", 3), cfg.gpuOmmMode,
                                idx -> {
                                    cfg.gpuOmmMode = idx;
                                    cfg.applyToEngine();
                                }),
                        dropdownOpt(x, w, "gpu_ser_mode", trOptions("jz.video.val.feature_ladder", 3), cfg.gpuSerMode,
                                idx -> {
                                    cfg.gpuSerMode = idx;
                                    cfg.applyToEngine();
                                }),
                        dropdownOpt(x, w, "gpu_mesh_mode", trOptions("jz.video.val.feature_ladder", 3), cfg.gpuMeshShaderMode,
                                idx -> {
                                    cfg.gpuMeshShaderMode = idx;
                                    cfg.applyToEngine();
                                })
                ));

        var oidn = net.chiretallyn.jing_zero.shader.OidnPhotoDenoiser.getInstance();
        String oidnDesc = tr("jz.video.grp.oidn.desc")
                + "\n" + tr("jz.video.opt.oidn_status") + ": " + oidn.getStatusSummary()
                + "\n" + tr("jz.video.opt.oidn_detected") + ": " + oidn.getDetectedDevicesSummary();
        addTreeGroup("cat7_oidn", tr("jz.video.grp.oidn"), true, oidnDesc,
                cLeft, cW, rowH, curY, List.of(
                        dropdownOpt(x, w, "oidn_device", trOptions("jz.video.val.oidn_dev", 6), cfg.oidnDeviceType,
                                idx -> {
                                    cfg.oidnDeviceType = idx;
                                    cfg.applyToEngine();
                                }),
                        dropdownOpt(x, w, "oidn_quality", trOptions("jz.video.val.oidn_qual", 4), cfg.oidnQualityMode,
                                idx -> {
                                    cfg.oidnQualityMode = idx;
                                    cfg.applyToEngine();
                                }),
                        switchOpt(x, w, "oidn_clean_aux", cfg.oidnCleanAux,
                                val -> {
                                    cfg.oidnCleanAux = val;
                                    cfg.applyToEngine();
                                }),
                        y -> new CyberSliderWidget(
                                x, y, w, 20, tr("jz.video.opt.oidn_max_mem"),
                                cfg.oidnMaxMemoryMb <= 0 ? 0.0 : (cfg.oidnMaxMemoryMb / 4096.0),
                                v -> {
                                    int mb = (int) Math.round(v * 16.0) * 256;
                                    return mb <= 0 ? tr("jz.video.val.oidn_mem_auto") : (mb + " MB");
                                },
                                v -> {
                                    cfg.oidnMaxMemoryMb = (int) Math.round(v * 16.0) * 256;
                                    cfg.applyToEngine();
                                },
                                tr("jz.video.opt.oidn_max_mem.desc"), null)
                ));

        addTreeGroup("cat7_storage", tr("jz.video.grp.storage"), true, tr("jz.video.grp.storage.desc"),
                cLeft, cW, rowH, curY, List.of(
                        y -> new CyberSliderWidget(
                                x, y, w, 20, tr("jz.video.opt.chunk_zstd"),
                                (cfg.chunkZstdLevel - 1.0) / 21.0,
                                v -> tr("jz.menu.level", 1 + (int) Math.round(v * 21.0)),
                                v -> {
                                    cfg.chunkZstdLevel = 1 + (int) Math.round(v * 21.0);
                                    cfg.applyToEngine();
                                },
                                tr("jz.video.opt.chunk_zstd.desc"), null
                        ).withMarkers(ZSTD_MARKER_POSITIONS, ZSTD_MARKER_COLORS),
                        switchOpt(x, w, "exit_archive", cfg.chunkSupercompressionEnabled,
                                val -> {
                                    cfg.chunkSupercompressionEnabled = val;
                                    cfg.applyToEngine();
                                })
                ));
    }

    // -------------------------------------------------------------------------
    // Shared Widget Builders (Eliminates repetitive boilerplate)
    // -------------------------------------------------------------------------
    private WidgetAtYFactory dropdownOpt(int x, int w, String optKey, List<String> opts, int initIdx, Consumer<Integer> onSelect) {
        String key = "jz.video.opt." + optKey;
        return y -> new CyberDropdownWidget(x, y, w, 20, tr(key), opts, initIdx, onSelect, tr(key + ".desc"), null);
    }

    private WidgetAtYFactory switchOpt(int x, int w, String optKey, boolean initVal, Consumer<Boolean> onToggle) {
        String key = "jz.video.opt." + optKey;
        return y -> new CyberSwitchWidget(x, y, w, 20, Component.literal(tr(key)), initVal, onToggle, tr(key + ".desc"), null);
    }

    private WidgetAtYFactory sliderOpt(int x, int w, String optKey, double normVal,
                                       Function<Double, String> formatter, Consumer<Double> onChange) {
        String key = "jz.video.opt." + optKey;
        return y -> new CyberSliderWidget(x, y, w, 20, tr(key), normVal, formatter, onChange, tr(key + ".desc"), null);
    }

    private void updateAnimatedLayout(float dtSec) {
        int yCursor = 48;
        int viewTop = 44;
        int viewBot = this.height - 10;

        // First compute total animated content height and clamp target/visual scroll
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
                // Smooth slide out from behind header during expand/collapse
                int slideOffset = Math.round((1.0f - eT) * Math.min(18.0f, (c + 1) * 5.0f));
                int animBaseY = naturalChildY - slideOffset;
                int childY = animBaseY - scrollPx;
                child.setY(childY);

                boolean revealed = eT >= 0.08f && (animBaseY + child.getHeight() - 4 <= groupRevealBottom);
                boolean inside = revealed && (childY >= viewTop - 2) && (childY + child.getHeight() <= viewBot + 2);
                child.visible = inside;
                boolean lockAiAa = cfg.isAiUpscalingActive() && (child == aaDropdownWidget || child == rgssDropdownWidget);
                child.active = inside && eT >= 0.45f && !lockAiAa;
                if (lockAiAa && child instanceof CyberDropdownWidget cdw && cdw.isOpen()) {
                    cdw.setOpen(false);
                }
            }
            yCursor += revealSpan + (eT > 0.5f ? 4 : 2);
        }
    }

    private void syncAiUpscalingLockState() {
        boolean locked = cfg.isAiUpscalingActive();
        String reason = null;
        if (locked) {
            boolean isTr = "tr_tr".equals(JZLocale.getActiveLanguage());
            reason = isTr
                    ? "[KİLİTLİ] AI Upscaling (DLSS / XeSS) aktif olduğu için AA ve RGSS devre dışı. Açmak için Upscaling Teknolojisini FSR / NIS / Yerel / Kapalı yapın."
                    : "[LOCKED] AA and RGSS are disabled while AI Upscaling (DLSS / XeSS) is active. Switch Upscaling Technology to FSR / NIS / Native / Off to unlock.";
        }
        if (aaDropdownWidget instanceof CyberDropdownWidget cdw) {
            cdw.setDisabledReason(reason);
            if (locked) {
                cdw.setOpen(false);
                cdw.active = false;
            } else {
                cdw.active = cdw.visible;
            }
        }
        if (rgssDropdownWidget instanceof CyberDropdownWidget cdw) {
            cdw.setDisabledReason(reason);
            if (locked) {
                cdw.setOpen(false);
                cdw.active = false;
            } else {
                cdw.active = cdw.visible;
            }
        }
    }

    private int computeLeftPanelWidth() {
        return Math.max(176, (int) (this.width / 4.2f));
    }

    private void updateScrolledWidgetPositions() {
        updateAnimatedLayout(0.0f);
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

    @Override
    public void render(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
        long nowNanos = System.nanoTime();
        float dtSec = JZUiAnimator.computeDtSec(lastLayoutAnimNanos, nowNanos);
        lastLayoutAnimNanos = nowNanos;
        updateAnimatedLayout(dtSec);

        int leftWidth = computeLeftPanelWidth();
        String[] categories = localizedCategories();
        String[] actions = localizedActions();
        String leftOverview = tr("jz.video.cat_overview." + activeCategory);
        String rightDetail = (actionToast != null) ? actionToast : categories[activeCategory];

        JZRichTooltipRenderer.updateHoverFromWidgets(
                hoverTracker, rightWidgets, openDropdowns,
                JZRichTooltipRenderer::defaultWidgetDescription,
                mouseX, mouseY
        );

        Skia2DRenderer skia = Skia2DRenderer.getInstance();
        if (skia.isVectorUiReady()) {
            JZMenuChrome.renderSkiaChrome(
                    skia, this.width, this.height, leftWidth,
                    tr("jz.video.title"), tr("jz.menu.workspace"), rightDetail,
                    categories, activeCategory, leftOverview, actions, mouseX, mouseY
            );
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
                tr("jz.video.title"), tr("jz.menu.workspace"), rightDetail,
                categories, activeCategory, leftOverview, actions
        );
        super.render(guiGraphics, mouseX, mouseY, partialTick);
        for (CyberDropdownWidget drop : openDropdowns) {
            drop.renderDropdownOverlay(guiGraphics, mouseX, mouseY);
        }
        JZRichTooltipRenderer.renderOverlayIfReady(
                null, guiGraphics, this.font, hoverTracker, mouseX, mouseY, this.width, this.height);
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

    @FunctionalInterface
    private interface WidgetAtYFactory {
        AbstractWidget create(int y);
    }

    private record TreeGroupRecord(CyberCollapsibleGroupWidget header, List<AbstractWidget> children, int rowH) {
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
