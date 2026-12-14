package net.chiretallyn.jing_zero.ui.physics;

import net.chiretallyn.jing_zero.ui.JZLocale;
import net.chiretallyn.jing_zero.ui.Skia2DRenderer;
import net.chiretallyn.jing_zero.ui.video.CyberSliderWidget;
import net.chiretallyn.jing_zero.ui.video.JZMenuChrome;
import net.chiretallyn.jing_zero.ui.video.JZRichTooltipRenderer;
import net.minecraft.client.Options;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * JingZero Physics Settings Screen configuring BepuPhysics v2 parameters
 * (starting with leash snap distance; dynamic longitudinal rope resolution scales up to 512x64).
 */
public class JZPhysicsSettingsScreen extends Screen {

    private final Screen parent;
    private final Options options;
    private final JZPhysicsConfig cfg = JZPhysicsConfig.getInstance();
    private final JZPhysicsConfig initialSnapshot;
    private final List<AbstractWidget> rightWidgets = new ArrayList<>();
    private final JZRichTooltipRenderer.HoverTracker hoverTracker = new JZRichTooltipRenderer.HoverTracker();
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

    private String[] localizedCategories() {
        return new String[]{tr("jz.physics.cat.0")};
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
            initialSnapshot.copyFrom(cfg);
            if (options != null) options.save();
            this.actionToast = tr("jz.physics.saved_feedback");
        }));
        addRenderableWidget(new HitboxButton(btnPad * 2 + btnW, btnY1, btnW, btnH, actions[1], btn -> {
            cfg.save();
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
        int[] catRect = JZMenuChrome.computeCategoryBounds(0, categories.length, leftWidth);
        addRenderableWidget(new HitboxButton(catRect[0], catRect[1], catRect[2], catRect[3], categories[0], btn -> {
        }));

        int contentLeft = leftWidth + 24;
        int contentWidth = Math.max(160, (this.width - leftWidth) - 48);
        int rowY = 52;

        float minSnap = JZPhysicsConfig.MIN_LEASH_SNAP_DISTANCE;
        float maxSnap = JZPhysicsConfig.MAX_LEASH_SNAP_DISTANCE;
        double normSnap = Math.max(0.0, Math.min(1.0, (cfg.leashSnapDistance - minSnap) / (maxSnap - minSnap)));

        CyberSliderWidget snapSlider = new CyberSliderWidget(
                contentLeft, rowY, contentWidth, 20,
                tr("jz.physics.opt.leash_snap"),
                normSnap,
                val -> String.format(Locale.ROOT, "%.1f m", minSnap + val * (maxSnap - minSnap)),
                val -> {
                    cfg.leashSnapDistance = (float) (minSnap + val * (maxSnap - minSnap));
                    this.actionToast = null;
                },
                tr("jz.physics.desc.leash_snap"),
                null
        );
        addRenderableWidget(snapSlider);
        rightWidgets.add(snapSlider);
    }

    @Override
    public void render(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
        int leftWidth = computeLeftPanelWidth();
        String[] categories = localizedCategories();
        String[] actions = localizedActions();
        String overview = tr("jz.physics.cat_overview.0");
        String rightDetail = (actionToast != null)
                ? actionToast
                : String.format(Locale.ROOT, "%s  ·  64x%d", categories[0], cfg.leashMaxLongitudinalSegments);

        JZRichTooltipRenderer.updateHoverFromWidgets(
                hoverTracker, rightWidgets, List.of(),
                JZRichTooltipRenderer::defaultWidgetDescription, mouseX, mouseY);

        Skia2DRenderer skia = Skia2DRenderer.getInstance();
        if (skia.isVectorUiReady()) {
            JZMenuChrome.renderSkiaChrome(
                    skia, this.width, this.height, leftWidth,
                    tr("jz.physics.title"), tr("jz.menu.workspace"), rightDetail,
                    categories, 0, overview, actions, mouseX, mouseY);
            super.render(guiGraphics, mouseX, mouseY, partialTick);
            JZRichTooltipRenderer.renderOverlayIfReady(
                    skia, guiGraphics, this.font, hoverTracker, mouseX, mouseY, this.width, this.height);
            return;
        }

        JZMenuChrome.renderFallbackChrome(
                guiGraphics, this.font, this.width, this.height, leftWidth,
                tr("jz.physics.title"), tr("jz.menu.workspace"), rightDetail,
                categories, 0, overview, actions);
        super.render(guiGraphics, mouseX, mouseY, partialTick);
        JZRichTooltipRenderer.renderOverlayIfReady(
                null, guiGraphics, this.font, hoverTracker, mouseX, mouseY, this.width, this.height);
    }

    @Override
    public void onClose() {
        cfg.copyFrom(initialSnapshot);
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
