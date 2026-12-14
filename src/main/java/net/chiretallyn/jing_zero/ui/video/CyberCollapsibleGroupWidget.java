package net.chiretallyn.jing_zero.ui.video;

import net.chiretallyn.jing_zero.ui.Skia2DRenderer;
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
    private static final java.util.concurrent.ConcurrentHashMap<String, Float> GROUP_EXPAND_ANIM = new java.util.concurrent.ConcurrentHashMap<>();

    private final String groupId;
    private final String title;
    private final int childCount;
    private boolean expanded;
    private final Runnable onToggle;
    private final String description;
    private final Consumer<String> onHover;
    private float hoverAnim = 0.0f;
    private float expandAnim;
    private long lastAnimNanos = 0L;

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
        this.expandAnim = GROUP_EXPAND_ANIM.getOrDefault(groupId, expanded ? 1.0f : 0.0f);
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

    public void setExpanded(boolean expanded) {
        this.expanded = expanded;
    }

    public float getExpandAnimationProgress() {
        return JZUiAnimator.easeOutCubic(expandAnim);
    }

    public void advanceExpandAnimation(float dtSec) {
        expandAnim = JZUiAnimator.stepTowards(expandAnim, expanded ? 1.0f : 0.0f, dtSec, 0.22f);
        GROUP_EXPAND_ANIM.put(groupId, expandAnim);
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

        long now = System.nanoTime();
        float dtSec = JZUiAnimator.computeDtSec(lastAnimNanos, now);
        lastAnimNanos = now;

        int x = getX();
        int y = getY();
        int w = getWidth();
        int h = getHeight();
        boolean hover = isHoveredOrFocused();
        hoverAnim = JZUiAnimator.approach(hoverAnim, hover ? 1.0f : 0.0f, dtSec, 14.0f);
        expandAnim = JZUiAnimator.stepTowards(expandAnim, expanded ? 1.0f : 0.0f, dtSec, 0.22f);
        GROUP_EXPAND_ANIM.put(groupId, expandAnim);

        float hT = JZUiAnimator.smoothstep(hoverAnim);
        float eT = JZUiAnimator.easeOutCubic(expandAnim);

        int collapsedBg = JZUiAnimator.lerpArgb(JZVideoPalette.PALETTE_000B45, JZVideoPalette.PALETTE_001352, hT);
        int expandedBg = JZUiAnimator.lerpArgb(JZVideoPalette.PALETTE_00214A, JZVideoPalette.PALETTE_00285F, hT);
        int bg = JZUiAnimator.lerpArgb(collapsedBg, expandedBg, eT);

        int collapsedBorder = JZUiAnimator.lerpArgb(JZVideoPalette.PALETTE_696259, JZVideoPalette.PALETTE_8D8477, hT);
        int expandedBorder = JZUiAnimator.lerpArgb(JZVideoPalette.PALETTE_17458F, JZVideoPalette.PALETTE_8D8477, hT);
        int border = JZUiAnimator.lerpArgb(collapsedBorder, expandedBorder, eT);

        int textCol = JZVideoPalette.PALETTE_8D8477;
        int iconCol = JZUiAnimator.lerpArgb(JZVideoPalette.PALETTE_7A7164, JZVideoPalette.PALETTE_8D8477, Math.max(hT, eT));

        float cx = x + NODE_OFFSET_X;
        float cy = y + h * 0.5f;

        Skia2DRenderer skia = Skia2DRenderer.getInstance();
        if (skia.isVectorUiReady()) {
            skia.drawVectorCard(x, y, w, h, 4.5f, bg, border, 1.0f + 0.25f * hT, false);

            // Smooth morph between collapsed chevron and expanded circular trunk node
            if (eT > 0.35f) {
                float stemAlpha = JZUiAnimator.clamp01((eT - 0.35f) / 0.65f);
                skia.drawVectorLine(cx, cy + NODE_RADIUS, cx, y + h + 0.5f,
                        JZUiAnimator.scaleAlpha(JZVideoPalette.PALETTE_003D7D, stemAlpha), 1.55f);
                skia.drawVectorCircle(cx, cy, NODE_RADIUS * (0.75f + 0.25f * stemAlpha),
                        JZUiAnimator.scaleAlpha(JZVideoPalette.PALETTE_17458F, stemAlpha),
                        JZUiAnimator.scaleAlpha(iconCol, stemAlpha), 1.35f);
                skia.drawVectorCircle(cx, cy, 1.6f * stemAlpha,
                        JZUiAnimator.scaleAlpha(JZVideoPalette.PALETTE_8D8477, stemAlpha), 0, 0f);
            } else {
                float chevAlpha = JZUiAnimator.clamp01(1.0f - (eT / 0.35f));
                skia.drawVectorChevron(cx, cy, 3.8f, false,
                        JZUiAnimator.scaleAlpha(iconCol, chevAlpha), 1.55f);
            }

            // Group Title
            skia.drawText(title, x + 24.0f, y + (h - 8.0f) * 0.5f, textCol, true, true);

            // Subtle child count badge on right
            String badge = childCount + " seçenek";
            float badgeW = skia.measureTextWidth(badge) + 10.0f;
            float badgeX = x + w - badgeW - 6.0f;
            int badgeBg = JZUiAnimator.lerpArgb(JZVideoPalette.PALETTE_00082E, JZVideoPalette.PALETTE_001352, eT);
            int badgeBorder = JZUiAnimator.lerpArgb(JZVideoPalette.PALETTE_696259, JZVideoPalette.PALETTE_003D7D, eT);
            skia.drawVectorCard(badgeX, y + 3.0f, badgeW, h - 6.0f, 3.0f,
                    badgeBg, badgeBorder, 0.8f, false);
            skia.drawCenteredText(badge, badgeX + badgeW * 0.5f, y + (h - 8.0f) * 0.5f,
                    JZVideoPalette.PALETTE_8D8477, false, true);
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
