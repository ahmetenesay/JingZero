package net.chiretallyn.jing_zero.forge.mixin;

import com.mojang.blaze3d.vertex.VertexConsumer;
import net.chiretallyn.jing_zero.font.FontRouter;
import net.chiretallyn.jing_zero.font.FontSetAccessor;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.font.FontSet;
import net.minecraft.client.gui.font.glyphs.BakedGlyph;
import net.minecraft.resources.ResourceLocation;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = Font.class, remap = false)
public abstract class FontMixin implements FontSetAccessor {

    @Shadow(aliases = {"m_92863_", "getFontSet"})
    abstract FontSet getFontSet(ResourceLocation id);

    @Override
    public FontSet jz$getFontSet(ResourceLocation id) {
        return this.getFontSet(id);
    }

    @Inject(method = {"getFontSet", "m_92863_"}, at = @At("HEAD"), cancellable = true)
    private void onGetFontSet(ResourceLocation id, CallbackInfoReturnable<FontSet> cir) {
        ResourceLocation target = FontRouter.resolve(id);
        if (!target.equals(id)) {
            cir.setReturnValue(this.getFontSet(target));
        }
    }

    @Inject(method = {"bidirectionalShaping", "m_92801_"}, at = @At("HEAD"), cancellable = true)
    private void onBidirectionalShaping(String text, CallbackInfoReturnable<String> cir) {
        cir.setReturnValue(net.chiretallyn.jing_zero.font.AdvancedTextShaper.shapeBidirectional(text));
    }

    /**
     * @author JingZero
     * @reason Directly skip null/empty glyphs and suppress synthetic double-stamp bolding via Overwrite
     * (eliminates forbidden @ModifyVariable and fixes 1.20.1 SRG alias m_253238_).
     */
    @Overwrite(aliases = {"m_253238_", "renderChar"})
    void renderChar(BakedGlyph glyph, boolean bold, boolean italic,
                    float boldOffset, float x, float y,
                    Matrix4f pose, VertexConsumer consumer,
                    float r, float g, float b, float a, int light) {
        if (glyph == null || glyph == FontRouter.EMPTY_BAKED_GLYPH) {
            return;
        }
        glyph.render(italic, x, y, pose, consumer, r, g, b, a, light);
    }
}
