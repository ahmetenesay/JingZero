package net.chiretallyn.jing_zero.ui.video;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.network.chat.Component;

import java.util.function.Consumer;

/**
 * Switch Widget using exclusively the 37-color palette (Acacia Bark & Dark Diamond Blue).
 * <p>
 * Displays the required "0 |" text indicator:
 * - Inactive state: Acacia bark tones (Track: BARK_800, Border: BARK_600, Thumb: BARK_500, Text "0 |": BARK_300)
 * - Active state: Dark diamond blue tones (Track: BLUE_800, Border: BLUE_550, Thumb: BLUE_400, Text "0 |": BLUE_150)
 */
public class CyberSwitchWidget extends AbstractWidget {

    private boolean state;
    private float animationProgress;
    private final Consumer<Boolean> onToggle;
    private final Consumer<String> onHover;
    private final String description;

    public CyberSwitchWidget(int x, int y, int width, int height, Component label,
                              boolean initialState, Consumer<Boolean> onToggle,
                              String description, Consumer<String> onHover) {
        super(x, y, width, height, label);
        this.state = initialState;
        this.animationProgress = initialState ? 1.0f : 0.0f;
        this.onToggle = onToggle;
        this.description = description;
        this.onHover = onHover;
    }

    public CyberSwitchWidget(int x, int y, int width, int height, Component label,
                              boolean initialState, Consumer<Boolean> onToggle) {
        this(x, y, width, height, label, initialState, onToggle, null, null);
    }

    public boolean getState() {
        return state;
    }

    public void setState(boolean state) {
        this.state = state;
        this.animationProgress = state ? 1.0f : 0.0f;
    }

    @Override
    public void onClick(double mouseX, double mouseY) {
        this.state = !this.state;
        if (onToggle != null) {
            onToggle.accept(this.state);
        }
    }

    @Override
    protected void renderWidget(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
        if (isHoveredOrFocused() && onHover != null && description != null) {
            onHover.accept(description);
        }

        float target = state ? 1.0f : 0.0f;
        float speed = 0.25f;
        if (Math.abs(animationProgress - target) > 0.001f) {
            animationProgress += (target - animationProgress) * speed;
        } else {
            animationProgress = target;
        }

        int x = getX();
        int y = getY();
        int w = getWidth();
        int h = getHeight();

        // 1. Label on the left: Acacia bark or Blue when active/hovered
        int textColor = isHoveredOrFocused() ? JZVideoPalette.PALETTE_17458F : (state ? JZVideoPalette.PALETTE_133A72 : JZVideoPalette.PALETTE_7B7368);
        guiGraphics.drawString(
                Minecraft.getInstance().font,
                getMessage(),
                x + 4,
                y + (h - 8) / 2,
                textColor,
                false
        );

        // 2. Switch track on the right (Width: 46, Height: 16)
        int trackW = 46;
        int trackH = Math.min(16, h - 4);
        int trackX = x + w - trackW - 6;
        int trackY = y + (h - trackH) / 2;

        int trackBg = state ? JZVideoPalette.PALETTE_001D45 : JZVideoPalette.PALETTE_241E1F;
        int trackBorder = state ? JZVideoPalette.PALETTE_003D7C : JZVideoPalette.PALETTE_504B40;

        // Draw track body
        guiGraphics.fill(trackX, trackY, trackX + trackW, trackY + trackH, trackBg);
        guiGraphics.renderOutline(trackX, trackY, trackW, trackH, trackBorder);

        // 3. Sliding Thumb / Indicator
        int thumbW = 16;
        int thumbH = trackH - 2;
        int thumbMinX = trackX + 1;
        int thumbMaxX = trackX + trackW - thumbW - 1;
        int thumbX = (int) (thumbMinX + (thumbMaxX - thumbMinX) * animationProgress);
        int thumbY = trackY + 1;

        int thumbColor = state ? JZVideoPalette.PALETTE_17458F : JZVideoPalette.PALETTE_655D53;
        guiGraphics.fill(thumbX, thumbY, thumbX + thumbW, thumbY + thumbH, thumbColor);

        // Inner thumb core
        int coreColor = state ? JZVideoPalette.PALETTE_133A72 : JZVideoPalette.PALETTE_585349;
        guiGraphics.fill(thumbX + 2, thumbY + 2, thumbX + thumbW - 2, thumbY + thumbH - 2, coreColor);

        // 4. "0 |" text: Inactive = Acacia bark (#7A7164), Active = Blue (#17458F)
        String switchText = "0 |";
        int textDrawColor = state ? JZVideoPalette.PALETTE_17458F : JZVideoPalette.PALETTE_7A7164;
        int textX = state ? (trackX + 5) : (trackX + trackW - 18);
        int textY = trackY + (trackH - 8) / 2;

        guiGraphics.drawString(
                Minecraft.getInstance().font,
                switchText,
                textX,
                textY,
                textDrawColor,
                false
        );
    }

    @Override
    protected void updateWidgetNarration(NarrationElementOutput narrationElementOutput) {
        defaultButtonNarrationText(narrationElementOutput);
    }
}
