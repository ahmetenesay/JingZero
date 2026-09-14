package net.chiretallyn.jing_zero.forge.mixin;

import net.chiretallyn.jing_zero.font.SkiaTextRenderer;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.util.FormattedCharSequence;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * GuiGraphicsMixin — intercepts ALL {@link GuiGraphics#drawString} and
 * {@link GuiGraphics#drawWordWrap} calls and redirects them to
 * {@link SkiaTextRenderer}, which renders using JingZero's Skia pipeline.
 *
 * <p>This is the root fix for the "§ tofu" problem: Minecraft's native
 * {@code Font.drawInBatch()} / Blaze3D path is completely bypassed —
 * every glyph is rendered by Skia with full § color and format support.
 *
 * <p><b>Coordinate system:</b> GuiGraphics {@code (x, y)} parameters are
 * already in screen-space GUI coordinates.  {@link SkiaTextRenderer} passes
 * them directly to TelemetryOverlay's physical-pixel canvas scaled by
 * the overlay's {@code uiScale}.  The TelemetryOverlay is rendered at the
 * physical (non-GUI-scaled) resolution, so coordinates from GUI-scaled space
 * are multiplied by guiScale inside {@link SkiaTextRenderer} before drawing.
 */
@Mixin(value = GuiGraphics.class, remap = false)
public class GuiGraphicsMixin {

    // ─────────────────────────────────────────────────────────────────────────
    // drawString(Font, String, int, int, int) — no shadow flag
    // ─────────────────────────────────────────────────────────────────────────
    @Inject(
        method = {"drawString(Lnet/minecraft/client/gui/Font;Ljava/lang/String;III)I",
                  "m_280605_"},
        at = @At("HEAD"),
        cancellable = true
    )
    private void onDrawStringNoShadow(Font font, String text, int x, int y, int color,
                                      CallbackInfoReturnable<Integer> cir) {
        if (!SkiaTextRenderer.isAvailable()) return;
        int width = SkiaTextRenderer.drawFormattedString(text, x, y, color, false);
        cir.setReturnValue(x + width);
    }

    // ─────────────────────────────────────────────────────────────────────────
    // drawString(Font, String, int, int, int, boolean) — with shadow flag
    // ─────────────────────────────────────────────────────────────────────────
    @Inject(
        method = {"drawString(Lnet/minecraft/client/gui/Font;Ljava/lang/String;IIIZ)I",
                  "m_280617_"},
        at = @At("HEAD"),
        cancellable = true
    )
    private void onDrawStringWithShadow(Font font, String text, int x, int y, int color,
                                        boolean dropShadow,
                                        CallbackInfoReturnable<Integer> cir) {
        if (!SkiaTextRenderer.isAvailable()) return;
        int width = SkiaTextRenderer.drawFormattedString(text, x, y, color, dropShadow);
        cir.setReturnValue(x + width);
    }

    // ─────────────────────────────────────────────────────────────────────────
    // drawString(Font, FormattedCharSequence, int, int, int) — no shadow flag
    // ─────────────────────────────────────────────────────────────────────────
    @Inject(
        method = {"drawString(Lnet/minecraft/client/gui/Font;Lnet/minecraft/util/FormattedCharSequence;III)I",
                  "m_280641_"},
        at = @At("HEAD"),
        cancellable = true
    )
    private void onDrawSequenceNoShadow(Font font, FormattedCharSequence text, int x, int y,
                                        int color, CallbackInfoReturnable<Integer> cir) {
        if (!SkiaTextRenderer.isAvailable()) return;
        int width = SkiaTextRenderer.drawFormattedSequence(text, x, y, color, false);
        cir.setReturnValue(x + width);
    }

    // ─────────────────────────────────────────────────────────────────────────
    // drawString(Font, FormattedCharSequence, int, int, int, boolean)
    // ─────────────────────────────────────────────────────────────────────────
    @Inject(
        method = {"drawString(Lnet/minecraft/client/gui/Font;Lnet/minecraft/util/FormattedCharSequence;IIIZ)I",
                  "m_280465_"},
        at = @At("HEAD"),
        cancellable = true
    )
    private void onDrawSequenceWithShadow(Font font, FormattedCharSequence text, int x, int y,
                                          int color, boolean dropShadow,
                                          CallbackInfoReturnable<Integer> cir) {
        if (!SkiaTextRenderer.isAvailable()) return;
        int width = SkiaTextRenderer.drawFormattedSequence(text, x, y, color, dropShadow);
        cir.setReturnValue(x + width);
    }

    // ─────────────────────────────────────────────────────────────────────────
    // drawWordWrap(Font, FormattedText, int, int, int, int)
    // ─────────────────────────────────────────────────────────────────────────
    @Inject(
        method = {"drawWordWrap(Lnet/minecraft/client/gui/Font;Lnet/minecraft/network/chat/FormattedText;IIII)V",
                  "m_280533_"},
        at = @At("HEAD"),
        cancellable = true
    )
    private void onDrawWordWrap(Font font, FormattedText text, int x, int y,
                                int lineWidth, int color, CallbackInfo ci) {
        if (!SkiaTextRenderer.isAvailable()) return;
        SkiaTextRenderer.drawWordWrap(text, font, x, y, lineWidth, color);
        ci.cancel();
    }
}
