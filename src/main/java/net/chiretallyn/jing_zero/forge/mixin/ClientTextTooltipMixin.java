package net.chiretallyn.jing_zero.forge.mixin;

import net.chiretallyn.jing_zero.ui.Skia2DRenderer;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.screens.inventory.tooltip.ClientTextTooltip;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.util.FormattedCharSequence;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Routes in-game vanilla tooltip text ({@link ClientTextTooltip}) through native
 * {@link Skia2DRenderer} so inventory/container item tooltips match HUD stack counts
 * with razor-sharp League Spartan glyphs and exact bounding-box sizing inside the
 * vanilla tooltip frame (strictly separate from the menu rich tooltip card).
 */
@Mixin(value = ClientTextTooltip.class, remap = false)
public abstract class ClientTextTooltipMixin {

    @Shadow(aliases = {"f_169936_", "text"})
    @Final
    private FormattedCharSequence text;

    @Inject(method = {"getWidth", "m_142069_"}, at = @At("HEAD"), cancellable = true)
    private void jingZero$getWidth(Font font, CallbackInfoReturnable<Integer> cir) {
        Skia2DRenderer skia = Skia2DRenderer.getInstance();
        if (skia != null && skia.isVectorUiReady() && this.text != null) {
            cir.setReturnValue(skia.measureFormattedSequenceWidth(this.text));
        }
    }

    @Inject(method = {"renderText", "m_142440_"}, at = @At("HEAD"), cancellable = true)
    private void jingZero$renderText(
            Font font,
            int x,
            int y,
            Matrix4f matrix,
            MultiBufferSource.BufferSource bufferSource,
            CallbackInfo ci) {
        Skia2DRenderer skia = Skia2DRenderer.getInstance();
        if (skia != null && skia.isVectorUiReady() && this.text != null && matrix != null) {
            float tx = matrix.m00() * x + matrix.m10() * y + matrix.m30();
            float ty = matrix.m01() * x + matrix.m11() * y + matrix.m31();
            skia.drawFormattedSequence(this.text, tx, ty, 0xFFFFFFFF, true);
            ci.cancel();
        }
    }
}
