package net.chiretallyn.jing_zero.ui.work;

import net.chiretallyn.jing_zero.terrain.TerrainRenderEngine;
import net.chiretallyn.jing_zero.threading.CpuArchitecture;
import net.chiretallyn.jing_zero.ui.JZLocale;
import net.chiretallyn.jing_zero.ui.Skia2DRenderer;
import net.chiretallyn.jing_zero.ui.video.CyberDropdownWidget;
import net.chiretallyn.jing_zero.ui.video.CyberSliderWidget;
import net.chiretallyn.jing_zero.ui.video.CyberSwitchWidget;
import net.chiretallyn.jing_zero.ui.video.JZMenuChrome;
import net.chiretallyn.jing_zero.ui.video.JZRichTooltipRenderer;
import net.chiretallyn.jing_zero.vulkan.VulkanBatchCallScheduler;
import net.chiretallyn.jing_zero.vulkan.VulkanContext;
import net.chiretallyn.jing_zero.vulkan.rt.VulkanTLAS;
import net.minecraft.client.Options;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * JingZero CPU Work Strategy &amp; Thread Scheduling Screen.
 * <p>
 * Lets the user switch seamlessly between Soft OS Focus Assignment
 * ({@code SetThreadSelectedCpuSets} + full P/E work-stealing) and Intel oneTBB
 * {@code tbbbind_2_5} hardware constraints using the unified Acacia Bark &amp; Dark Diamond Blue theme.
 */
public class JZWorkStrategySettingsScreen extends Screen {

    private final Screen parent;
    private final Options options;
    private final JZWorkStrategyConfig cfg = JZWorkStrategyConfig.getInstance();
    private final JZWorkStrategyConfig initialSnapshot;
    private final List<AbstractWidget> rightWidgets = new ArrayList<>();
    private final List<Integer> rightWidgetBaseY = new ArrayList<>();
    private final List<CyberDropdownWidget> openDropdowns = new ArrayList<>();
    private final JZRichTooltipRenderer.HoverTracker hoverTracker = new JZRichTooltipRenderer.HoverTracker();
    private int activeCategory = 0; // 0 = Core Scheduling, 1 = Chunk & RT Streaming
    private int scrollOffset = 0;
    private float visualScrollOffset = 0.0f;
    private int maxScroll = 0;
    private long lastLayoutAnimNanos = 0L;
    private String actionToast = null;

    public JZWorkStrategySettingsScreen(Screen parent, Options options) {
        super(Component.literal(JZLocale.tr("jz.work.title")));
        this.parent = parent;
        this.options = options;
        this.initialSnapshot = cfg.snapshot();
    }

    private static String tr(String key) {
        return JZLocale.tr(key);
    }

    private int computeLeftPanelWidth() {
        return Math.max(150, Math.min(200, (int) (this.width * 0.25f)));
    }

    private String[] localizedCategories() {
        return new String[]{
                tr("jz.work.cat.0"),
                tr("jz.work.cat.1")
        };
    }

    public void switchCategory(int delta) {
        int next = (activeCategory + delta) % 2;
        if (next < 0) next += 2;
        if (next != activeCategory) {
            activeCategory = next;
            rebuildUI();
        }
    }

    public void gamepadResetDefaults() {
        cfg.resetDefaults();
        cfg.applyToEngine();
        this.actionToast = null;
        rebuildUI();
    }

    public void gamepadSaveAndExit() {
        cfg.save();
        initialSnapshot.copyFrom(cfg);
        if (options != null) options.save();
        if (minecraft != null) minecraft.setScreen(parent);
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

    private void rebuildUI() {
        clearWidgets();
        rightWidgets.clear();
        rightWidgetBaseY.clear();
        openDropdowns.clear();
        hoverTracker.clear();
        scrollOffset = 0;
        visualScrollOffset = 0.0f;

        int leftWidth = computeLeftPanelWidth();
        int btnPad = 8;
        int btnH = 18;
        int btnW = (leftWidth - (btnPad * 3)) / 2;
        int btnY1 = this.height - (btnH * 2) - 14;
        int btnY2 = this.height - btnH - 8;

        String[] actions = localizedActions();
        addRenderableWidget(new HitboxButton(btnPad, btnY1, btnW, btnH, actions[0], btn -> {
            cfg.save();
            initialSnapshot.copyFrom(cfg);
            if (options != null) options.save();
            this.actionToast = tr("jz.work.saved_feedback");
        }));
        addRenderableWidget(new HitboxButton(btnPad * 2 + btnW, btnY1, btnW, btnH, actions[1], btn -> {
            cfg.save();
            initialSnapshot.copyFrom(cfg);
            if (options != null) options.save();
            if (minecraft != null) minecraft.setScreen(parent);
        }));
        addRenderableWidget(new HitboxButton(btnPad, btnY2, btnW, btnH, actions[2], btn -> {
            cfg.copyFrom(initialSnapshot);
            cfg.applyToEngine();
            this.actionToast = null;
            rebuildUI();
        }));
        addRenderableWidget(new HitboxButton(btnPad * 2 + btnW, btnY2, btnW, btnH, actions[3], btn -> {
            cfg.copyFrom(initialSnapshot);
            cfg.applyToEngine();
            if (minecraft != null) minecraft.setScreen(parent);
        }));

        String[] categories = localizedCategories();
        for (int ci = 0; ci < categories.length; ci++) {
            final int catIdx = ci;
            int[] catRect = JZMenuChrome.computeCategoryBounds(ci, categories.length, leftWidth);
            addRenderableWidget(new HitboxButton(catRect[0], catRect[1], catRect[2], catRect[3], categories[ci], btn -> {
                if (activeCategory != catIdx) {
                    activeCategory = catIdx;
                    rebuildUI();
                }
            }));
        }

        int contentLeft = leftWidth + 24;
        int contentWidth = Math.max(160, (this.width - leftWidth) - 48);
        int rowY = 52;
        int rowStep = 26;

        if (activeCategory == 0) {
            List<String> strategyOptions = List.of(
                    tr("jz.work.strategy.soft_os"),
                    tr("jz.work.strategy.tbbbind")
            );
            CyberDropdownWidget strategyDrop = new CyberDropdownWidget(
                    contentLeft, rowY, contentWidth, 20,
                    tr("jz.work.opt.strategy"),
                    strategyOptions,
                    cfg.strategyMode,
                    idx -> {
                        cfg.strategyMode = idx;
                        cfg.applyToEngine();
                        this.actionToast = null;
                    },
                    tr("jz.work.desc.strategy"),
                    null
            );
            registerRightWidget(strategyDrop);
            rowY += rowStep;

            CyberSwitchWidget workStealSwitch = new CyberSwitchWidget(
                    contentLeft, rowY, contentWidth, 20,
                    Component.literal(tr("jz.work.opt.work_stealing")),
                    cfg.hybridWorkStealing,
                    val -> cfg.hybridWorkStealing = val,
                    tr("jz.work.desc.work_stealing"),
                    null
            );
            registerRightWidget(workStealSwitch);
            rowY += rowStep;

            CyberSwitchWidget boostSwitch = new CyberSwitchWidget(
                    contentLeft, rowY, contentWidth, 20,
                    Component.literal(tr("jz.work.opt.adaptive_tick")),
                    cfg.adaptiveTickPriorityBoost,
                    val -> cfg.adaptiveTickPriorityBoost = val,
                    tr("jz.work.desc.adaptive_tick"),
                    null
            );
            registerRightWidget(boostSwitch);
            rowY += rowStep;

            final int maxLog = JZWorkStrategyConfig.getMaxLogicalThreadBudget();
            CyberSliderWidget globalMaxSlider = new CyberSliderWidget(
                    contentLeft, rowY, contentWidth, 20,
                    tr("jz.work.opt.global_max_threads"),
                    cfg.tbbGlobalMaxParallelism / (double) maxLog,
                    v -> {
                        int n = (int) Math.round(v * maxLog);
                        if (n <= 0) {
                            return tr("jz.work.val.auto") + " (" + maxLog + "/" + maxLog + ")";
                        }
                        return n + "/" + maxLog;
                    },
                    v -> {
                        int n = (int) Math.round(v * maxLog);
                        cfg.tbbGlobalMaxParallelism = (n <= 0) ? 0 : Math.max(1, Math.min(maxLog, n));
                        cfg.applyToEngine();
                        this.actionToast = null;
                    },
                    tr("jz.work.desc.global_max_threads"),
                    null
            );
            registerRightWidget(globalMaxSlider);
        } else {
            // Tab 1: Chunk & RT Streaming (Intel oneTBB + 3-Queue Async Vulkan BLAS/TLAS)
            final int maxLog = JZWorkStrategyConfig.getMaxLogicalThreadBudget();
            CyberSwitchWidget tbbChunkSwitch = new CyberSwitchWidget(
                    contentLeft, rowY, contentWidth, 20,
                    Component.literal(tr("jz.work.opt.tbb_chunks")),
                    cfg.tbbParallelChunkLoading,
                    val -> {
                        cfg.tbbParallelChunkLoading = val;
                        this.actionToast = null;
                    },
                    tr("jz.work.desc.tbb_chunks"),
                    null
            );
            registerRightWidget(tbbChunkSwitch);
            rowY += rowStep;

            registerRightWidget(makeLogicalWorkerSlider(
                    contentLeft, rowY, contentWidth, maxLog,
                    "jz.work.opt.tbb_chunk_workers", "jz.work.desc.tbb_chunk_workers",
                    cfg.tbbChunkWorkerBudget, v -> cfg.tbbChunkWorkerBudget = v));
            rowY += rowStep;

            registerRightWidget(makeLogicalWorkerSlider(
                    contentLeft, rowY, contentWidth, maxLog,
                    "jz.work.opt.tbb_worldgen_workers", "jz.work.desc.tbb_worldgen_workers",
                    cfg.tbbWorldGenWorkerBudget, v -> cfg.tbbWorldGenWorkerBudget = v));
            rowY += rowStep;

            registerRightWidget(makeLogicalWorkerSlider(
                    contentLeft, rowY, contentWidth, maxLog,
                    "jz.work.opt.tbb_dh_workers", "jz.work.desc.tbb_dh_workers",
                    cfg.tbbDhWorkerBudget, v -> cfg.tbbDhWorkerBudget = v));
            rowY += rowStep;

            registerRightWidget(makeLogicalWorkerSlider(
                    contentLeft, rowY, contentWidth, maxLog,
                    "jz.work.opt.tbb_physics_workers", "jz.work.desc.tbb_physics_workers",
                    cfg.tbbPhysicsWorkerBudget, v -> cfg.tbbPhysicsWorkerBudget = v));
            rowY += rowStep;

            registerRightWidget(makeLogicalWorkerSlider(
                    contentLeft, rowY, contentWidth, maxLog,
                    "jz.work.opt.tbb_io_workers", "jz.work.desc.tbb_io_workers",
                    cfg.tbbIoStorageWorkerBudget, v -> cfg.tbbIoStorageWorkerBudget = v));
            rowY += rowStep;

            CyberSwitchWidget asyncBlasSwitch = new CyberSwitchWidget(
                    contentLeft, rowY, contentWidth, 20,
                    Component.literal(tr("jz.work.opt.async_blas")),
                    cfg.asyncComputeBlasEnabled,
                    val -> {
                        cfg.asyncComputeBlasEnabled = val;
                        this.actionToast = null;
                    },
                    tr("jz.work.desc.async_blas"),
                    null
            );
            registerRightWidget(asyncBlasSwitch);
            rowY += rowStep;

            List<String> blasPolicyOptions = List.of(
                    tr("jz.work.blas_policy.auto"),
                    tr("jz.work.blas_policy.manual")
            );
            CyberDropdownWidget blasPolicyDrop = new CyberDropdownWidget(
                    contentLeft, rowY, contentWidth, 20,
                    tr("jz.work.opt.blas_policy"),
                    blasPolicyOptions,
                    cfg.blasBatchPolicy,
                    idx -> {
                        cfg.blasBatchPolicy = idx;
                        cfg.applyToEngine();
                        this.actionToast = null;
                        rebuildUI();
                    },
                    tr("jz.work.desc.blas_policy"),
                    null
            );
            registerRightWidget(blasPolicyDrop);
            rowY += rowStep;

            if (cfg.blasBatchPolicy == JZWorkStrategyConfig.BLAS_BATCH_MANUAL) {
                double manualNorm = (cfg.blasManualBatchSize - 4.0) / 60.0;
                CyberSliderWidget manualBatchSlider = new CyberSliderWidget(
                        contentLeft, rowY, contentWidth, 20,
                        tr("jz.work.opt.blas_manual_size"),
                        manualNorm,
                        v -> Integer.toString(4 + (int) Math.round(v * 30.0) * 2),
                        v -> {
                            cfg.blasManualBatchSize = Math.max(4, Math.min(64, 4 + (int) Math.round(v * 30.0) * 2));
                            this.actionToast = null;
                        },
                        tr("jz.work.desc.blas_manual_size"),
                        null
                );
                registerRightWidget(manualBatchSlider);
                rowY += rowStep;
            }

            List<String> waveOptions = List.of(
                    tr("jz.work.tlas_wave.instant"),
                    tr("jz.work.tlas_wave.balanced"),
                    tr("jz.work.tlas_wave.aggressive"),
                    tr("jz.work.tlas_wave.burst_end"),
                    tr("jz.work.tlas_wave.custom")
            );
            CyberDropdownWidget waveDrop = new CyberDropdownWidget(
                    contentLeft, rowY, contentWidth, 20,
                    tr("jz.work.opt.tlas_wave"),
                    waveOptions,
                    cfg.tlasCommitWaveMode,
                    idx -> {
                        cfg.tlasCommitWaveMode = idx;
                        cfg.applyToEngine();
                        this.actionToast = null;
                        rebuildUI();
                    },
                    tr("jz.work.desc.tlas_wave"),
                    null
            );
            registerRightWidget(waveDrop);
            rowY += rowStep;

            if (cfg.tlasCommitWaveMode == JZWorkStrategyConfig.TLAS_WAVE_CUSTOM) {
                double threshNorm = (cfg.tlasWaveChunkThreshold - 4.0) / 124.0;
                CyberSliderWidget threshSlider = new CyberSliderWidget(
                        contentLeft, rowY, contentWidth, 20,
                        tr("jz.work.opt.tlas_wave_chunks"),
                        threshNorm,
                        v -> Integer.toString(4 + (int) Math.round(v * 31.0) * 4),
                        v -> {
                            cfg.tlasWaveChunkThreshold = Math.max(4, Math.min(128, 4 + (int) Math.round(v * 31.0) * 4));
                            this.actionToast = null;
                        },
                        tr("jz.work.desc.tlas_wave_chunks"),
                        null
                );
                registerRightWidget(threshSlider);
                rowY += rowStep;

                double delayNorm = (cfg.tlasWaveMaxDelayMs - 50.0) / 950.0;
                CyberSliderWidget delaySlider = new CyberSliderWidget(
                        contentLeft, rowY, contentWidth, 20,
                        tr("jz.work.opt.tlas_wave_delay"),
                        delayNorm,
                        v -> (50 + (int) Math.round(v * 19.0) * 50) + " ms",
                        v -> {
                            cfg.tlasWaveMaxDelayMs = Math.max(50, Math.min(1000, 50 + (int) Math.round(v * 19.0) * 50));
                            this.actionToast = null;
                        },
                        tr("jz.work.desc.tlas_wave_delay"),
                        null
                );
                registerRightWidget(delaySlider);
            }
        }
        recalculateScrollBounds();
    }

    private CyberSliderWidget makeLogicalWorkerSlider(
            int x, int y, int width, int maxLog,
            String labelKey, String descKey,
            int currentValue, java.util.function.IntConsumer setter) {
        return new CyberSliderWidget(
                x, y, width, 20,
                tr(labelKey),
                Math.max(0.0, Math.min(1.0, currentValue / (double) maxLog)),
                v -> {
                    int n = (int) Math.round(v * maxLog);
                    if (n <= 0) {
                        return tr("jz.work.val.auto") + " (" + maxLog + "/" + maxLog + ")";
                    }
                    return n + "/" + maxLog;
                },
                v -> {
                    int n = (int) Math.round(v * maxLog);
                    setter.accept((n <= 0) ? 0 : Math.max(1, Math.min(maxLog, n)));
                    this.actionToast = null;
                },
                tr(descKey),
                null
        );
    }

    private void registerRightWidget(AbstractWidget widget) {
        addRenderableWidget(widget);
        rightWidgets.add(widget);
        rightWidgetBaseY.add(widget.getY());
        if (widget instanceof CyberDropdownWidget cdw) {
            openDropdowns.add(cdw);
        }
    }

    private void recalculateScrollBounds() {
        int maxBottom = 52;
        for (int i = 0; i < rightWidgets.size(); i++) {
            int baseY = rightWidgetBaseY.get(i);
            maxBottom = Math.max(maxBottom, baseY + rightWidgets.get(i).getHeight() + 8);
        }
        int totalRowsH = Math.max(0, maxBottom - 52);
        int visibleRowsH = Math.max(24, (this.height - 16) - 52);
        this.maxScroll = Math.max(0, totalRowsH - visibleRowsH);
        this.scrollOffset = Math.max(0, Math.min(this.maxScroll, this.scrollOffset));
        updateScrolledWidgetPositions();
    }

    private void updateScrolledWidgetPositions() {
        int viewTop = 44;
        int viewBot = this.height - 12;
        int scrollPx = Math.round(this.visualScrollOffset);
        for (int i = 0; i < rightWidgets.size(); i++) {
            AbstractWidget w = rightWidgets.get(i);
            int y = rightWidgetBaseY.get(i) - scrollPx;
            w.setY(y);
            boolean vis = (y >= viewTop) && (y + w.getHeight() <= viewBot);
            w.visible = vis;
            w.active = vis;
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
            int next = (int) Math.round(scrollOffset - delta * 24.0);
            scrollOffset = Math.max(0, Math.min(maxScroll, next));
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, delta);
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
        String overview = tr("jz.work.cat_overview." + activeCategory);

        String statusSummary;
        if (activeCategory == 0) {
            statusSummary = CpuArchitecture.getArchitectureType().name()
                    + " P=" + CpuArchitecture.getPCoreCount()
                    + " E=" + CpuArchitecture.getECoreCount()
                    + " L=" + CpuArchitecture.getLogicalCores()
                    + (CpuArchitecture.getArchitectureType().hasSmt() ? " (SMT)" : " (non-SMT)")
                    + " · " + cfg.getEffectiveActiveModeLabel();
        } else {
            boolean q2Active = VulkanContext.getInstance().isAsyncComputeBlasActive();
            int effBatch = VulkanBatchCallScheduler.getInstance().getLastEffectiveBlasBatchSize();
            float colsPerSec = TerrainRenderEngine.getInstance().getTbbColumnsPerSec();
            VulkanTLAS tlas = VulkanContext.getInstance().getOrCreateFrameTlas();
            int pendingWave = (tlas != null) ? tlas.getPendingStaticWaveCount() : 0;
            statusSummary = (q2Active ? "Q2 Async BLAS" : "Q0 Inline BLAS")
                    + " · Batch=" + effBatch
                    + " · TBB=" + cfg.getEffectiveTbbChunkWorkers() + "w (" + String.format(java.util.Locale.ROOT, "%.0f", colsPerSec) + "/s)"
                    + " · Wave=" + pendingWave;
        }
        String rightDetail = (actionToast != null) ? actionToast : statusSummary;

        JZRichTooltipRenderer.updateHoverFromWidgets(
                hoverTracker, rightWidgets, openDropdowns,
                JZRichTooltipRenderer::defaultWidgetDescription, mouseX, mouseY);

        Skia2DRenderer skia = Skia2DRenderer.getInstance();
        if (skia.isVectorUiReady()) {
            JZMenuChrome.renderSkiaChrome(
                    skia, this.width, this.height, leftWidth,
                    tr("jz.work.title"), tr("jz.menu.workspace"), rightDetail,
                    categories, activeCategory, overview, actions, mouseX, mouseY);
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
                tr("jz.work.title"), tr("jz.menu.workspace"), rightDetail,
                categories, activeCategory, overview, actions);
        super.render(guiGraphics, mouseX, mouseY, partialTick);
        for (CyberDropdownWidget drop : openDropdowns) {
            drop.renderDropdownOverlay(guiGraphics, mouseX, mouseY);
        }
        JZRichTooltipRenderer.renderOverlayIfReady(
                null, guiGraphics, this.font, hoverTracker, mouseX, mouseY, this.width, this.height);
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

    @Override
    public void onClose() {
        cfg.copyFrom(initialSnapshot);
        cfg.applyToEngine();
        if (minecraft != null) {
            minecraft.setScreen(parent);
        }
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
