package net.chiretallyn.jing_zero.forge.mixin;

import net.chiretallyn.jing_zero.font.FontRouter;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.font.FontSet;
import net.minecraft.resources.ResourceLocation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import net.chiretallyn.jing_zero.font.FontSetAccessor;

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

    @org.spongepowered.asm.mixin.injection.ModifyVariable(method = {"renderChar", "m_92837_"}, at = @At("HEAD"), ordinal = 0, argsOnly = true)
    private boolean cancelArtificialBold(boolean bold) {
        return false;
    }

    @Inject(method = {"renderChar", "m_92837_"}, at = @At("HEAD"), cancellable = true)
    private void onRenderChar(net.minecraft.client.gui.font.glyphs.BakedGlyph glyph, boolean bold, boolean italic,
                             float boldOffset, float x, float y,
                             @org.spongepowered.asm.mixin.injection.Coerce Object pose,
                             com.mojang.blaze3d.vertex.VertexConsumer consumer,
                             float r, float g, float b, float a, int light,
                             org.spongepowered.asm.mixin.injection.callback.CallbackInfo ci) {
        if (glyph == null || glyph == FontRouter.EMPTY_BAKED_GLYPH) {
            ci.cancel();
        }
    }
}
