package net.chiretallyn.jing_zero.forge.mixin;

import net.chiretallyn.jing_zero.font.GlyphBatchBuffer;
import net.minecraft.network.chat.Style;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Brackets {@code Font$StringRenderOutput} glyph emission so consecutive characters in a
 * 3D world-space string (signs, nameplates, floating text displays) are transformed in ONE
 * batched Intel oneMKL {@code cblas_sgemm} pass via {@link GlyphBatchBuffer}.
 */
@Mixin(targets = "net.minecraft.client.gui.Font$StringRenderOutput", remap = false)
public abstract class FontStringRenderOutputMixin {

    @Inject(method = {"accept", "m_6411_"}, at = @At("HEAD"))
    private void jingZero$onAcceptHead(int position, Style style, int codePoint, CallbackInfoReturnable<Boolean> cir) {
        GlyphBatchBuffer.beginStringRun();
    }

    @Inject(method = {"finish", "m_92961_"}, at = @At("HEAD"))
    private void jingZero$onFinishHead(int backgroundColor, float x, CallbackInfoReturnable<Float> cir) {
        GlyphBatchBuffer.endStringRun();
    }
}
