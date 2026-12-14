package net.chiretallyn.jing_zero.ui.physics;

import net.chiretallyn.jing_zero.ui.JZLocale;
import net.chiretallyn.jing_zero.ui.Skia2DRenderer;
import net.chiretallyn.jing_zero.ui.video.JZMenuChrome;
import net.chiretallyn.jing_zero.ui.video.JZVideoPalette;
import net.minecraft.client.Options;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * JingZero Physics Settings Screen (themed placeholder ready for upcoming BepuPhysics configuration).
 */
public class JZPhysicsSettingsScreen extends Screen {

    private final Screen parent;
    private final Options options;

    public JZPhysicsSettingsScreen(Screen parent, Options options) {
        super(Component.literal(JZLocale.tr("jz.physics.title")));
        this.parent = parent;
        this.options = options;
    }

    private static String tr(String key) {
        return JZLocale.tr(key);
    }

    private int computeLeftPanelWidth() {
        return Math.max(150, Math.min(200, (int) (this.width * 0.25f)));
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
        clearWidgets();

        int leftWidth = computeLeftPanelWidth();
        int btnPad = 8;
        int btnH = 18;
        int btnW = (leftWidth - (btnPad * 3)) / 2;
        int btnY1 = this.height - (btnH * 2) - 14;
        int btnY2 = this.height - btnH - 8;

        String[] actions = localizedActions();
        addRenderableWidget(new HitboxButton(btnPad, btnY1, btnW, btnH, actions[0], btn -> {
            if (options != null) options.save();
        }));
        addRenderableWidget(new HitboxButton(btnPad * 2 + btnW, btnY1, btnW, btnH, actions[1], btn -> {
            if (options != null) options.save();
            if (minecraft != null) minecraft.setScreen(parent);
        }));
        addRenderableWidget(new HitboxButton(btnPad, btnY2, btnW, btnH, actions[2], btn -> {
        }));
        addRenderableWidget(new HitboxButton(btnPad * 2 + btnW, btnY2, btnW, btnH, actions[3], btn -> {
            if (minecraft != null) minecraft.setScreen(parent);
        }));

        String[] categories = localizedCategories();
        int[] catRect = JZMenuChrome.computeCategoryBounds(0, categories.length, leftWidth);
        addRenderableWidget(new HitboxButton(catRect[0], catRect[1], catRect[2], catRect[3], categories[0], btn -> {
        }));
    }

    @Override
    public void render(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
        int leftWidth = computeLeftPanelWidth();
        String[] categories = localizedCategories();
        String[] actions = localizedActions();
        String overview = tr("jz.physics.cat_overview.0");

        Skia2DRenderer skia = Skia2DRenderer.getInstance();
        if (skia.isVectorUiReady()) {
            JZMenuChrome.renderSkiaChrome(
                    skia, this.width, this.height, leftWidth,
                    tr("jz.physics.title"), tr("jz.menu.workspace"), categories[0],
                    categories, 0, overview, actions, mouseX, mouseY);
            super.render(guiGraphics, mouseX, mouseY, partialTick);
            return;
        }

        JZMenuChrome.renderFallbackChrome(
                guiGraphics, this.font, this.width, this.height, leftWidth,
                tr("jz.physics.title"), tr("jz.menu.workspace"), categories[0],
                categories, 0, overview, actions);
        super.render(guiGraphics, mouseX, mouseY, partialTick);
    }

    @Override
    public void onClose() {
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
