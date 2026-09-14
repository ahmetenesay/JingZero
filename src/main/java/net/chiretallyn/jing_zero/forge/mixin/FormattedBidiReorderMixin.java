package net.chiretallyn.jing_zero.forge.mixin;

import net.chiretallyn.jing_zero.font.AdvancedTextShaper;
import net.minecraft.client.resources.language.FormattedBidiReorder;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = FormattedBidiReorder.class, remap = false)
public class FormattedBidiReorderMixin {

    @Inject(method = {"shape", "m_118929_"}, at = @At("HEAD"), cancellable = true)
    private static void onShape(String text, CallbackInfoReturnable<String> cir) {
        cir.setReturnValue(AdvancedTextShaper.shape(text));
    }
}
