package net.chiretallyn.jing_zero.forge.mixin;

import net.chiretallyn.jing_zero.ui.Skia2DRenderer;
import net.chiretallyn.jing_zero.ui.video.CyberCollapsibleGroupWidget;
import net.chiretallyn.jing_zero.ui.video.CyberDropdownWidget;
import net.chiretallyn.jing_zero.ui.video.CyberSliderWidget;
import net.chiretallyn.jing_zero.ui.video.CyberSwitchWidget;
import net.chiretallyn.jing_zero.ui.video.JZUiAnimator;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Guarantees unmistakable high-contrast focus &amp; hover highlighting across ALL vanilla, Forge,
 * modded, and JingZero stone/acacia/spruce buttons — especially when the OS cursor is hidden in Gamepad mode.
 */
@Mixin(value = AbstractWidget.class, remap = false)
public abstract class AbstractWidgetMixin {

    @Shadow(aliases = {"f_93623_", "active"})
    public boolean active;
    @Shadow(aliases = {"f_93624_", "visible"})
    public boolean visible;
    @Shadow(aliases = {"f_93618_", "width"})
    protected int width;
    @Shadow(aliases = {"f_93619_", "height"})
    protected int height;
    @Unique
    private float jingZero$highlightAnim = 0.0f;
    @Unique
    private long jingZero$lastHighlightNanos = 0L;

    @Shadow(aliases = {"m_142518_", "getX"})
    public abstract int getX();

    @Shadow(aliases = {"m_142519_", "getY"})
    public abstract int getY();

    @Shadow(aliases = {"m_198029_", "isHoveredOrFocused"})
    public abstract boolean isHoveredOrFocused();

    @Shadow(aliases = {"m_93696_", "isFocused"})
    public abstract boolean isFocused();

    @Inject(method = {"render", "m_88315_"}, at = @At("TAIL"), require = 0)
    private void jingZero$renderCrispFocusHighlight(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick, CallbackInfo ci) {
        Object self = this;
        // Custom Skia widgets & JZMenuChrome HitboxButtons render their own dedicated focus/hover chrome
        if (self instanceof CyberSwitchWidget
                || self instanceof CyberDropdownWidget
                || self instanceof CyberSliderWidget
                || self instanceof CyberCollapsibleGroupWidget) {
            return;
        }
        String clsName = self.getClass().getSimpleName();
        if ("HitboxButton".equals(clsName)) {
            return;
        }
        if (!this.visible || this.width <= 0 || this.height <= 0) {
            this.jingZero$highlightAnim = 0.0f;
            return;
        }

        boolean highlighted = this.active && (this.isFocused() || this.isHoveredOrFocused());
        long now = System.nanoTime();
        float dtSec = (this.jingZero$lastHighlightNanos == 0L)
                ? (1.0f / 60.0f)
                : Math.max(0.001f, Math.min(0.05f, (now - this.jingZero$lastHighlightNanos) * 1.0e-9f));
        this.jingZero$lastHighlightNanos = now;
        this.jingZero$highlightAnim = JZUiAnimator.approach(
                this.jingZero$highlightAnim, highlighted ? 1.0f : 0.0f, dtSec, 18.0f);

        float t = JZUiAnimator.smoothstep(this.jingZero$highlightAnim);
        if (t <= 0.02f) {
            return;
        }

        float x = (float) this.getX();
        float y = (float) this.getY();
        float w = (float) this.width;
        float h = (float) this.height;

        Skia2DRenderer skia = Skia2DRenderer.getInstance();
        if (skia.isVectorUiReady()) {
            // Subtle luminous cyan-blue tint + crisp 2px outer focus rim + 1px inner highlight
            int wash = JZUiAnimator.scaleAlpha(this.isFocused() ? 0x444FD1FF : 0x2E38B6FF, t);
            int outerRim = JZUiAnimator.scaleAlpha(this.isFocused() ? 0xFF66E3FF : 0xFF4FD1FF, t);
            int innerRim = JZUiAnimator.scaleAlpha(0xDDE0F7FF, t);
            skia.drawVectorRoundRect(x, y, w, h, 3.0f, wash);
            skia.drawVectorRoundRectOutline(x + 0.5f, y + 0.5f, w - 1.0f, h - 1.0f, 3.0f, outerRim, 2.0f);
            skia.drawVectorRoundRectOutline(x + 2.0f, y + 2.0f, Math.max(1.0f, w - 4.0f), Math.max(1.0f, h - 4.0f), 2.0f, innerRim, 0.9f);
        } else if (guiGraphics != null) {
            int col = JZUiAnimator.scaleAlpha(0xFF66E3FF, t);
            guiGraphics.renderOutline(this.getX(), this.getY(), this.width, this.height, col);
        }
    }
}
