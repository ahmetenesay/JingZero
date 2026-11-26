package net.chiretallyn.jing_zero.ui.video;

import net.chiretallyn.jing_zero.ui.upqual2d.SkiaOmniUpqualifier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.network.chat.Component;

import java.util.function.Consumer;

/**
 * Expand/Collapse Tree Section Header Widget for {@link JZVideoSettingsScreen}.
 * <p>
 * Visual contract:
 * <ul>
 *   <li><b>Collapsed:</b> Displays a crisp downward chevron arrow on the left side of the header bar.</li>
 *   <li><b>Expanded:</b> Morphs the left arrow into a circular node ({@code o}) from which a YouTube-comment-style
 *       vertical tree trunk descends with horizontal branch connectors pointing into every child setting row.</li>
 * </ul>
 */
public class CyberCollapsibleGroupWidget extends AbstractWidget {

    public static final float NODE_OFFSET_X = 12.0f;
    public static final float NODE_RADIUS   = 4.2f;

    private final String groupId;
    private final String title;
    private final int childCount;
    private final boolean expanded;
    private final Runnable onToggle;
    private final String description;
    private final Consumer<String> onHover;

    public CyberCollapsibleGroupWidget(
            int x,
            int y,
            int width,
            int height,
            String groupId,
            String title,
            int childCount,
            boolean expanded,
            Runnable onToggle,
            String description,
            Consumer<String> onHover) {
        super(x, y, width, height, Component.literal(title));
        this.groupId = groupId;
        this.title = title;
        this.childCount = childCount;
        this.expanded = expanded;
        this.onToggle = onToggle;
        this.description = description;
        this.onHover = onHover;
    }

    public String getGroupId() {
        return groupId;
    }

    public boolean isExpanded() {
        return expanded;
    }

    public String getDescription() {
        return description;
    }

    public float getTreeAnchorX() {
        return getX() + NODE_OFFSET_X;
    }

    public float getTreeAnchorBottomY() {
        return getY() + getHeight() * 0.5f + NODE_RADIUS;
    }

    @Override
    public void onClick(double mouseX, double mouseY) {
        if (onToggle != null) {
            onToggle.run();
        }
    }

    @Override
    protected void renderWidget(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
        if (isHoveredOrFocused() && onHover != null && description != null) {
            onHover.accept(description);
        }

        int x = getX();
        int y = getY();
        int w = getWidth();
        int h = getHeight();
        boolean hover = isHoveredOrFocused();

        int bg = expanded
                ? (hover ? JZVideoPalette.PALETTE_00285F : JZVideoPalette.PALETTE_00214A)
                : (hover ? JZVideoPalette.PALETTE_3C3232 : JZVideoPalette.PALETTE_2F2829);
        int border = expanded
                ? (hover ? JZVideoPalette.PALETTE_8D8477 : JZVideoPalette.PALETTE_17458F)
                : (hover ? JZVideoPalette.PALETTE_7A7164 : JZVideoPalette.PALETTE_585349);
        int textCol = hover ? JZVideoPalette.PALETTE_8D8477
                : (expanded ? JZVideoPalette.PALETTE_8D8477 : JZVideoPalette.PALETTE_7B7368);
        int iconCol = expanded
                ? JZVideoPalette.PALETTE_8D8477
                : (hover ? JZVideoPalette.PALETTE_8D8477 : JZVideoPalette.PALETTE_7A7164);

        float cx = x + NODE_OFFSET_X;
        float cy = y + h * 0.5f;

        SkiaOmniUpqualifier skia = SkiaOmniUpqualifier.getInstance();
        if (skia.isVectorUiReady()) {
            skia.drawVectorCard(x, y, w, h, 4.5f, bg, border, hover ? 1.25f : 1.0f, false);

            // Left glyph: Down Arrow when collapsed -> Transforms into Circle node when expanded,
            // with the vertical tree stem emerging directly from the bottom of the circle!
            if (expanded) {
                skia.drawVectorLine(cx, cy + NODE_RADIUS, cx, y + h + 0.5f,
                        JZVideoPalette.PALETTE_003D7D, 1.55f);
                skia.drawVectorCircle(cx, cy, NODE_RADIUS,
                        JZVideoPalette.PALETTE_17458F, iconCol, 1.35f);
                skia.drawVectorCircle(cx, cy, 1.6f,
                        JZVideoPalette.PALETTE_8D8477, 0, 0f);
            } else {
                skia.drawVectorChevron(cx, cy, 3.8f, false, iconCol, 1.55f);
            }

            // Group Title
            skia.drawText(title, x + 24.0f, y + (h - 8.0f) * 0.5f, textCol, true, true);

            // Subtle child count badge on right
            String badge = childCount + " seçenek";
            float badgeW = skia.measureTextWidth(badge) + 10.0f;
            float badgeX = x + w - badgeW - 6.0f;
            skia.drawVectorCard(badgeX, y + 3.0f, badgeW, h - 6.0f, 3.0f,
                    expanded ? JZVideoPalette.PALETTE_001352 : JZVideoPalette.PALETTE_241E1F,
                    expanded ? JZVideoPalette.PALETTE_003D7D : JZVideoPalette.PALETTE_484336,
                    0.8f, false);
            skia.drawCenteredText(badge, badgeX + badgeW * 0.5f, y + (h - 8.0f) * 0.5f,
                    JZVideoPalette.PALETTE_7A7164, false, true);
            return;
        }

        // Fallback rendering if Skia is not active
        guiGraphics.fill(x, y, x + w, y + h, bg);
        guiGraphics.renderOutline(x, y, w, h, border);
        String prefix = expanded ? "● " : "▼ ";
        guiGraphics.drawString(Minecraft.getInstance().font, prefix + title + " (" + childCount + ")",
                x + 8, y + (h - 8) / 2, textCol, true);
    }

    @Override
    protected void updateWidgetNarration(NarrationElementOutput narrationElementOutput) {
        defaultButtonNarrationText(narrationElementOutput);
    }
}
