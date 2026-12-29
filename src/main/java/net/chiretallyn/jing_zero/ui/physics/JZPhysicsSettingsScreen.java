package net.chiretallyn.jing_zero.ui.physics;

import net.chiretallyn.jing_zero.ui.JZLocale;
import net.chiretallyn.jing_zero.ui.Skia2DRenderer;
import net.chiretallyn.jing_zero.ui.video.CyberCollapsibleGroupWidget;
import net.chiretallyn.jing_zero.ui.video.CyberSliderWidget;
import net.chiretallyn.jing_zero.ui.video.CyberSwitchWidget;
import net.chiretallyn.jing_zero.ui.video.JZMenuChrome;
import net.chiretallyn.jing_zero.ui.video.JZRichTooltipRenderer;
import net.chiretallyn.jing_zero.ui.video.JZVideoPalette;
import net.minecraft.client.Options;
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
import java.util.function.DoubleConsumer;
import java.util.function.DoubleFunction;

/**
 * JingZero Physics Settings Screen configuring BepuPhysics v2 parameters across two coherent panels:
 * <ul>
 *   <li>Category 0: Ropes, Leashes &amp; Cloth Constraints</li>
 *   <li>Category 1: Block Fracture &amp; Explosion Volumetrics (OpenVKL + VulkanTLAS Tier 2)</li>
 * </ul>
 */
public class JZPhysicsSettingsScreen extends Screen {

    private static final int CATEGORY_COUNT = 2;
    private static final int TREE_INDENT = 22;

    private final Screen parent;
    private final Options options;
    private final JZPhysicsConfig cfg = JZPhysicsConfig.getInstance();
    private final JZPhysicsConfig initialSnapshot;

    private final Map<String, Boolean> groupExpandedState = new HashMap<>();
    private final List<AbstractWidget> rightWidgets = new ArrayList<>();
    private final List<Integer> rightWidgetBaseY = new ArrayList<>();
    private final List<net.chiretallyn.jing_zero.ui.video.CyberDropdownWidget> openDropdowns = new ArrayList<>();
    private final List<TreeGroupRecord> activeTreeGroups = new ArrayList<>();
    private final JZRichTooltipRenderer.HoverTracker hoverTracker = new JZRichTooltipRenderer.HoverTracker();

    private int activeCategory = 0;
    private int scrollOffset = 0;
    private float visualScrollOffset = 0.0f;
    private long lastLayoutAnimNanos = 0L;
    private int maxScroll = 0;
    private String actionToast = null;

    public JZPhysicsSettingsScreen(Screen parent, Options options) {
        super(Component.literal(JZLocale.tr("jz.physics.title")));
        this.parent = parent;
        this.options = options;
        this.initialSnapshot = cfg.snapshot();
    }

    private int computeLeftPanelWidth() {
        return Math.max(150, Math.min(200, (int) (this.width * 0.25f)));
    }

    private static String tr(String key) {
        return JZLocale.tr(key);
    }

    private static double norm(double val, double min, double max) {
        return Math.max(0.0, Math.min(1.0, (val - min) / Math.max(1e-6, max - min)));
    }

    private String[] localizedActions() {
        return new String[]{
                tr("jz.menu.apply"),
                tr("jz.menu.apply_exit"),
                tr("jz.menu.undo"),
                tr("jz.menu.exit")
        };
    }

    @Override
    protected void init() {
        super.init();
        rebuildUI();
    }

    private static double denorm(double t, double min, double max) {
        return min + Math.max(0.0, Math.min(1.0, t)) * (max - min);
    }

    private static int denormInt(double t, int min, int max) {
        return (int) Math.round(denorm(t, min, max));
    }

    private static int denormIntStep(double t, int min, int max, int step) {
        int raw = (int) Math.round(denorm(t, min, max));
        int snapped = min + Math.round((raw - min) / (float) step) * step;
        return Math.max(min, Math.min(max, snapped));
    }

    private String[] localizedCategories() {
        return new String[]{
                tr("jz.physics.cat.0"),
                tr("jz.physics.cat.1")
        };
    }

    private boolean isGroupExpanded(String groupId, boolean defaultOpen) {
        return groupExpandedState.getOrDefault(groupId, defaultOpen);
    }

    private void toggleGroup(String groupId, boolean defaultOpen) {
        boolean next = !isGroupExpanded(groupId, defaultOpen);
        groupExpandedState.put(groupId, next);
        for (TreeGroupRecord grp : activeTreeGroups) {
            if (groupId.equals(grp.header().getGroupId())) {
                grp.header().setExpanded(next);
            }
        }
        updateScrolledWidgetPositions();
    }

    private void rebuildUI() {
        clearWidgets();
        rightWidgets.clear();
        rightWidgetBaseY.clear();
        openDropdowns.clear();
        activeTreeGroups.clear();
        hoverTracker.clear();

        int leftWidth = computeLeftPanelWidth();
        int btnPad = 8;
        int btnH = 18;
        int btnW = (leftWidth - (btnPad * 3)) / 2;
        int btnY1 = this.height - (btnH * 2) - 14;
        int btnY2 = this.height - btnH - 8;

        String[] actions = localizedActions();
        addRenderableWidget(new HitboxButton(btnPad, btnY1, btnW, btnH, actions[0], btn -> {
            cfg.save();
            net.chiretallyn.jing_zero.physics.fracture.VoronoiShardPrototypePool.getInstance().onConfigChanged();
            initialSnapshot.copyFrom(cfg);
            if (options != null) options.save();
            this.actionToast = tr("jz.physics.saved_feedback");
        }));
        addRenderableWidget(new HitboxButton(btnPad * 2 + btnW, btnY1, btnW, btnH, actions[1], btn -> {
            cfg.save();
            net.chiretallyn.jing_zero.physics.fracture.VoronoiShardPrototypePool.getInstance().onConfigChanged();
            initialSnapshot.copyFrom(cfg);
            if (options != null) options.save();
            if (minecraft != null) minecraft.setScreen(parent);
        }));
        addRenderableWidget(new HitboxButton(btnPad, btnY2, btnW, btnH, actions[2], btn -> {
            cfg.copyFrom(initialSnapshot);
            this.actionToast = null;
            rebuildUI();
        }));
        addRenderableWidget(new HitboxButton(btnPad * 2 + btnW, btnY2, btnW, btnH, actions[3], btn -> {
            cfg.copyFrom(initialSnapshot);
            if (minecraft != null) minecraft.setScreen(parent);
        }));

        String[] categories = localizedCategories();
        for (int i = 0; i < CATEGORY_COUNT; i++) {
            final int catIdx = i;
            int[] rect = JZMenuChrome.computeCategoryBounds(i, categories.length, leftWidth);
            addRenderableWidget(new HitboxButton(rect[0], rect[1], rect[2], rect[3], categories[i], btn -> {
                if (this.activeCategory != catIdx) {
                    this.activeCategory = catIdx;
                    this.scrollOffset = 0;
                    this.visualScrollOffset = 0.0f;
                    this.actionToast = null;
                    rebuildUI();
                }
            }));
        }

        int contentLeft = leftWidth + 24;
        int contentWidth = Math.max(160, (this.width - leftWidth) - 48);
        int childLeft = contentLeft + TREE_INDENT;
        int childWidth = Math.max(130, contentWidth - TREE_INDENT);
        int rowH = 24;
        int[] cursorY = {48};

        if (activeCategory == 0) {
            buildRopesGroup(contentLeft, contentWidth, childLeft, childWidth, rowH, cursorY);
        } else {
            buildFractureAndExplosionGroups(contentLeft, contentWidth, childLeft, childWidth, rowH, cursorY);
        }

        recalculateScrollBounds();
    }

    private void buildRopesGroup(int cLeft, int cW, int x, int w, int rowH, int[] curY) {
        addTreeGroup(
                "phys_ropes",
                tr("jz.physics.grp.ropes"),
                true,
                tr("jz.physics.grp.ropes.desc"),
                cLeft, cW, rowH, curY,
                List.of(
                        sliderOpt(x, w, "leash_snap",
                                norm(cfg.leashSnapDistance, JZPhysicsConfig.MIN_LEASH_SNAP_DISTANCE, JZPhysicsConfig.MAX_LEASH_SNAP_DISTANCE),
                                val -> String.format(Locale.ROOT, "%.1f m",
                                        denorm(val, JZPhysicsConfig.MIN_LEASH_SNAP_DISTANCE, JZPhysicsConfig.MAX_LEASH_SNAP_DISTANCE)),
                                val -> cfg.leashSnapDistance = (float) denorm(
                                        val, JZPhysicsConfig.MIN_LEASH_SNAP_DISTANCE, JZPhysicsConfig.MAX_LEASH_SNAP_DISTANCE)),
                        sliderOpt(x, w, "leash_resolution",
                                norm(cfg.leashMaxLongitudinalSegments, JZPhysicsConfig.MIN_LONGITUDINAL_SEGMENTS, JZPhysicsConfig.MAX_LONGITUDINAL_SEGMENTS),
                                val -> String.format(Locale.ROOT, "64x%d",
                                        denormIntStep(val, JZPhysicsConfig.MIN_LONGITUDINAL_SEGMENTS, JZPhysicsConfig.MAX_LONGITUDINAL_SEGMENTS, 16)),
                                val -> cfg.leashMaxLongitudinalSegments = denormIntStep(
                                        val, JZPhysicsConfig.MIN_LONGITUDINAL_SEGMENTS, JZPhysicsConfig.MAX_LONGITUDINAL_SEGMENTS, 16))
                )
        );
    }

    private void buildFractureAndExplosionGroups(int cLeft, int cW, int x, int w, int rowH, int[] curY) {
        addTreeGroup(
                "phys_fracture",
                tr("jz.physics.grp.fracture"),
                true,
                tr("jz.physics.grp.fracture.desc"),
                cLeft, cW, rowH, curY,
                List.of(
                        switchOpt(x, w, "block_fracture", cfg.blockFractureEnabled,
                                val -> cfg.blockFractureEnabled = val),
                        y -> {
                            net.chiretallyn.jing_zero.ui.video.CyberDropdownWidget drop =
                                    new net.chiretallyn.jing_zero.ui.video.CyberDropdownWidget(
                                            x, y, w, 20,
                                            tr("jz.physics.opt.shard_rng_mode"),
                                            List.of(
                                                    tr("jz.physics.rng.voronoi_pool"),
                                                    tr("jz.physics.rng.true_random")
                                            ),
                                            cfg.fractureRngMode,
                                            idx -> {
                                                cfg.fractureRngMode = (idx == JZPhysicsConfig.RNG_MODE_TRUE_RANDOM)
                                                        ? JZPhysicsConfig.RNG_MODE_TRUE_RANDOM
                                                        : JZPhysicsConfig.RNG_MODE_VORONOI_POOL;
                                                this.actionToast = null;
                                            },
                                            tr("jz.physics.desc.shard_rng_mode")
                                                    + "\n• Backend: "
                                                    + net.chiretallyn.jing_zero.hardware.HardwareTrng.getBackendName(),
                                            null
                                    );
                            return drop;
                        },
                        sliderOpt(x, w, "shards_per_block",
                                norm(cfg.fractureShardsPerBlock, JZPhysicsConfig.MIN_SHARDS_PER_BLOCK, JZPhysicsConfig.MAX_SHARDS_PER_BLOCK),
                                val -> String.valueOf(denormInt(val, JZPhysicsConfig.MIN_SHARDS_PER_BLOCK, JZPhysicsConfig.MAX_SHARDS_PER_BLOCK)),
                                val -> cfg.fractureShardsPerBlock = denormInt(
                                        val, JZPhysicsConfig.MIN_SHARDS_PER_BLOCK, JZPhysicsConfig.MAX_SHARDS_PER_BLOCK)),
                        sliderOpt(x, w, "max_active_shards",
                                norm(cfg.fractureMaxActiveShards, JZPhysicsConfig.MIN_ACTIVE_SHARDS, JZPhysicsConfig.MAX_ACTIVE_SHARDS),
                                val -> String.valueOf(denormIntStep(val, JZPhysicsConfig.MIN_ACTIVE_SHARDS, JZPhysicsConfig.MAX_ACTIVE_SHARDS, 32)),
                                val -> cfg.fractureMaxActiveShards = denormIntStep(
                                        val, JZPhysicsConfig.MIN_ACTIVE_SHARDS, JZPhysicsConfig.MAX_ACTIVE_SHARDS, 32)),
                        sliderOpt(x, w, "shard_triangles",
                                norm(cfg.fractureShardMaxTriangles, JZPhysicsConfig.MIN_SHARD_TRIANGLES, JZPhysicsConfig.MAX_SHARD_TRIANGLES),
                                val -> denormIntStep(val, JZPhysicsConfig.MIN_SHARD_TRIANGLES, JZPhysicsConfig.MAX_SHARD_TRIANGLES, 8) + " tris",
                                val -> cfg.fractureShardMaxTriangles = denormIntStep(
                                        val, JZPhysicsConfig.MIN_SHARD_TRIANGLES, JZPhysicsConfig.MAX_SHARD_TRIANGLES, 8)),
                        sliderOpt(x, w, "shard_prototypes",
                                norm(cfg.fracturePrototypeCount, JZPhysicsConfig.MIN_PROTOTYPE_COUNT, JZPhysicsConfig.MAX_PROTOTYPE_COUNT),
                                val -> String.valueOf(denormIntStep(val, JZPhysicsConfig.MIN_PROTOTYPE_COUNT, JZPhysicsConfig.MAX_PROTOTYPE_COUNT, 4)),
                                val -> cfg.fracturePrototypeCount = denormIntStep(
                                        val, JZPhysicsConfig.MIN_PROTOTYPE_COUNT, JZPhysicsConfig.MAX_PROTOTYPE_COUNT, 4)),
                        sliderOpt(x, w, "hand_lifetime",
                                norm(cfg.fractureHandLifetimeSec, JZPhysicsConfig.MIN_HAND_LIFETIME_SEC, JZPhysicsConfig.MAX_HAND_LIFETIME_SEC),
                                val -> String.format(Locale.ROOT, "%.1f s",
                                        denorm(val, JZPhysicsConfig.MIN_HAND_LIFETIME_SEC, JZPhysicsConfig.MAX_HAND_LIFETIME_SEC)),
                                val -> cfg.fractureHandLifetimeSec = (float) denorm(
                                        val, JZPhysicsConfig.MIN_HAND_LIFETIME_SEC, JZPhysicsConfig.MAX_HAND_LIFETIME_SEC)),
                        sliderOpt(x, w, "render_distance",
                                norm(cfg.fractureMaxRenderDistance, JZPhysicsConfig.MIN_FRACTURE_RENDER_DIST, JZPhysicsConfig.MAX_FRACTURE_RENDER_DIST),
                                val -> denormIntStep(val, (int) JZPhysicsConfig.MIN_FRACTURE_RENDER_DIST, (int) JZPhysicsConfig.MAX_FRACTURE_RENDER_DIST, 4) + " m",
                                val -> cfg.fractureMaxRenderDistance = denormIntStep(
                                        val, (int) JZPhysicsConfig.MIN_FRACTURE_RENDER_DIST, (int) JZPhysicsConfig.MAX_FRACTURE_RENDER_DIST, 4)),
                        switchOpt(x, w, "secondary_break", cfg.fractureSecondaryBreakEnabled,
                                val -> cfg.fractureSecondaryBreakEnabled = val),
                        switchOpt(x, w, "impact_audio", cfg.fractureImpactAudioEnabled,
                                val -> cfg.fractureImpactAudioEnabled = val),
                        switchOpt(x, w, "suppress_vanilla_particles", cfg.suppressVanillaBreakParticles,
                                val -> cfg.suppressVanillaBreakParticles = val)
                )
        );

        addTreeGroup(
                "phys_explosions",
                tr("jz.physics.grp.explosions"),
                true,
                tr("jz.physics.grp.explosions.desc"),
                cLeft, cW, rowH, curY,
                List.of(
                        sliderOpt(x, w, "explosion_lifetime",
                                norm(cfg.fractureExplosionLifetimeSec, JZPhysicsConfig.MIN_EXPLOSION_LIFETIME_SEC, JZPhysicsConfig.MAX_EXPLOSION_LIFETIME_SEC),
                                val -> String.format(Locale.ROOT, "%.1f s",
                                        denorm(val, JZPhysicsConfig.MIN_EXPLOSION_LIFETIME_SEC, JZPhysicsConfig.MAX_EXPLOSION_LIFETIME_SEC)),
                                val -> cfg.fractureExplosionLifetimeSec = (float) denorm(
                                        val, JZPhysicsConfig.MIN_EXPLOSION_LIFETIME_SEC, JZPhysicsConfig.MAX_EXPLOSION_LIFETIME_SEC)),
                        sliderOpt(x, w, "explosion_force",
                                norm(cfg.explosionForceScale, JZPhysicsConfig.MIN_EXPLOSION_FORCE_SCALE, JZPhysicsConfig.MAX_EXPLOSION_FORCE_SCALE),
                                val -> String.format(Locale.ROOT, "%.2fx",
                                        denorm(val, JZPhysicsConfig.MIN_EXPLOSION_FORCE_SCALE, JZPhysicsConfig.MAX_EXPLOSION_FORCE_SCALE)),
                                val -> cfg.explosionForceScale = (float) denorm(
                                        val, JZPhysicsConfig.MIN_EXPLOSION_FORCE_SCALE, JZPhysicsConfig.MAX_EXPLOSION_FORCE_SCALE)),
                        switchOpt(x, w, "explosion_smoke_vkl", cfg.explosionSmokeVklEnabled,
                                val -> cfg.explosionSmokeVklEnabled = val),
                        sliderOpt(x, w, "explosion_smoke_density",
                                norm(cfg.explosionSmokeDensityScale, JZPhysicsConfig.MIN_SMOKE_DENSITY_SCALE, JZPhysicsConfig.MAX_SMOKE_DENSITY_SCALE),
                                val -> String.format(Locale.ROOT, "%.2fx",
                                        denorm(val, JZPhysicsConfig.MIN_SMOKE_DENSITY_SCALE, JZPhysicsConfig.MAX_SMOKE_DENSITY_SCALE)),
                                val -> cfg.explosionSmokeDensityScale = (float) denorm(
                                        val, JZPhysicsConfig.MIN_SMOKE_DENSITY_SCALE, JZPhysicsConfig.MAX_SMOKE_DENSITY_SCALE))
                )
        );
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
        cursorY[0] += expanded ? 6 : 2;
        activeTreeGroups.add(new TreeGroupRecord(header, children, rowH));
    }

    private WidgetAtYFactory switchOpt(int x, int w, String optKey, boolean initial, Consumer<Boolean> setter) {
        return y -> new CyberSwitchWidget(
                x, y, w, 20,
                Component.literal(tr("jz.physics.opt." + optKey)),
                initial,
                val -> {
                    setter.accept(val);
                    this.actionToast = null;
                },
                tr("jz.physics.desc." + optKey),
                null
        );
    }

    private WidgetAtYFactory sliderOpt(
            int x, int w, String optKey, double normalizedInitial,
            java.util.function.Function<Double, String> labelFn, java.util.function.Consumer<Double> setter) {
        return y -> new CyberSliderWidget(
                x, y, w, 20,
                tr("jz.physics.opt." + optKey),
                Math.max(0.0, Math.min(1.0, normalizedInitial)),
                labelFn,
                val -> {
                    setter.accept(val);
                    this.actionToast = null;
                },
                tr("jz.physics.desc." + optKey),
                null
        );
    }

    private void registerRightWidget(AbstractWidget widget) {
        addRenderableWidget(widget);
        rightWidgets.add(widget);
        rightWidgetBaseY.add(widget.getY());
        if (widget instanceof net.chiretallyn.jing_zero.ui.video.CyberDropdownWidget cdw) {
            openDropdowns.add(cdw);
        }
    }

    private void recalculateScrollBounds() {
        int curY = 48;
        for (TreeGroupRecord grp : activeTreeGroups) {
            curY += 25;
            if (grp.header().isExpanded()) {
                curY += grp.children().size() * grp.rowH() + 6;
            } else {
                curY += 2;
            }
        }
        int totalRowsH = Math.max(0, curY - 48);
        int visibleRowsH = Math.max(24, (this.height - 16) - 48);
        this.maxScroll = Math.max(0, totalRowsH - visibleRowsH);
        this.scrollOffset = Math.max(0, Math.min(this.maxScroll, this.scrollOffset));
        updateScrolledWidgetPositions();
    }

    @Override
    public void onClose() {
        cfg.copyFrom(initialSnapshot);
        if (minecraft != null) {
            minecraft.setScreen(parent);
        }
    }

    private void updateScrolledWidgetPositions() {
        int curY = 48;
        int minVisibleY = 44;
        int maxVisibleY = this.height - 12;
        int scrollY = Math.round(visualScrollOffset);

        for (TreeGroupRecord grp : activeTreeGroups) {
            CyberCollapsibleGroupWidget header = grp.header();
            int hy = curY - scrollY;
            header.setY(hy);
            boolean hVisible = hy >= minVisibleY && hy + header.getHeight() <= maxVisibleY;
            header.visible = hVisible;
            header.active = hVisible;
            curY += 25;

            boolean expanded = grp.header().isExpanded();
            for (AbstractWidget child : grp.children()) {
                if (expanded) {
                    int cy = curY - scrollY;
                    child.setY(cy);
                    boolean vis = cy >= minVisibleY && cy + child.getHeight() <= maxVisibleY;
                    child.visible = vis;
                    child.active = vis;
                    curY += grp.rowH();
                } else {
                    child.visible = false;
                    child.active = false;
                }
            }
            curY += expanded ? 6 : 2;
        }
        int totalRowsH = Math.max(0, curY - 48);
        int visibleRowsH = Math.max(24, (this.height - 16) - 48);
        this.maxScroll = Math.max(0, totalRowsH - visibleRowsH);
    }

    private void renderTreeConnectorsSkia(Skia2DRenderer skia) {
        // Tree connectors are drawn by the collapsible group widgets themselves.
    }

    @Override
    public void render(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
        long now = System.nanoTime();
        if (lastLayoutAnimNanos == 0L) lastLayoutAnimNanos = now;
        float dt = Math.min(0.1f, Math.max(0.0f, (now - lastLayoutAnimNanos) * 1e-9f));
        lastLayoutAnimNanos = now;
        float diff = scrollOffset - visualScrollOffset;
        if (Math.abs(diff) > 0.2f) {
            visualScrollOffset += diff * Math.min(1.0f, dt * 18.0f);
            updateScrolledWidgetPositions();
        } else if (visualScrollOffset != scrollOffset) {
            visualScrollOffset = scrollOffset;
            updateScrolledWidgetPositions();
        }

        int leftWidth = computeLeftPanelWidth();
        String[] categories = localizedCategories();
        String[] actions = localizedActions();
        String overview = tr("jz.physics.cat_overview." + activeCategory);
        String rightDetail = (actionToast != null)
                ? actionToast
                : (activeCategory == 0
                ? String.format(Locale.ROOT, "%s  ·  64x%d", categories[0], cfg.leashMaxLongitudinalSegments)
                : String.format(Locale.ROOT, "%s  ·  %d shards / %d cap", categories[1], cfg.fractureShardsPerBlock, cfg.fractureMaxActiveShards));

        JZRichTooltipRenderer.updateHoverFromWidgets(
                hoverTracker, rightWidgets, openDropdowns,
                JZRichTooltipRenderer::defaultWidgetDescription, mouseX, mouseY);

        Skia2DRenderer skia = Skia2DRenderer.getInstance();
        if (skia.isVectorUiReady()) {
            JZMenuChrome.renderSkiaChrome(
                    skia, this.width, this.height, leftWidth,
                    tr("jz.physics.title"), tr("jz.menu.workspace"), rightDetail,
                    categories, activeCategory, overview, actions, mouseX, mouseY);
            renderTreeConnectorsSkia(skia);
            super.render(guiGraphics, mouseX, mouseY, partialTick);
            JZMenuChrome.renderScrollbarSkia(skia, this.width, this.height, Math.round(visualScrollOffset), maxScroll);
            for (var drop : openDropdowns) {
                drop.renderDropdownOverlay(guiGraphics, mouseX, mouseY);
            }
            JZRichTooltipRenderer.renderOverlayIfReady(
                    skia, guiGraphics, this.font, hoverTracker, mouseX, mouseY, this.width, this.height);
            return;
        }

        JZMenuChrome.renderFallbackChrome(
                guiGraphics, this.font, this.width, this.height, leftWidth,
                tr("jz.physics.title"), tr("jz.menu.workspace"), rightDetail,
                categories, activeCategory, overview, actions);
        super.render(guiGraphics, mouseX, mouseY, partialTick);
        for (var drop : openDropdowns) {
            drop.renderDropdownOverlay(guiGraphics, mouseX, mouseY);
        }
        JZRichTooltipRenderer.renderOverlayIfReady(
                null, guiGraphics, this.font, hoverTracker, mouseX, mouseY, this.width, this.height);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        for (var drop : openDropdowns) {
            if (drop.isOpen()) {
                drop.mouseClicked(mouseX, mouseY, button);
                return true;
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        for (var drop : openDropdowns) {
            if (drop.isOpen() && drop.mouseScrolled(mouseX, mouseY, delta)) {
                return true;
            }
        }
        if (mouseX > computeLeftPanelWidth() && maxScroll > 0) {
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
