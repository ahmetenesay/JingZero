package net.chiretallyn.jing_zero.forge.mixin;

import net.chiretallyn.jing_zero.font.GokturkTransliteration;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.screens.inventory.EnchantmentNames;
import net.minecraft.network.chat.FormattedText;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = EnchantmentNames.class, remap = false)
public class EnchantmentNamesMixin {

    @Inject(method = {"getRandomName", "m_98737_"}, at = @At("RETURN"), cancellable = true)
    private void onGetRandomName(Font font, int width, CallbackInfoReturnable<FormattedText> cir) {
        FormattedText original = cir.getReturnValue();
        if (original != null) {
            cir.setReturnValue(GokturkTransliteration.transliterateFormatted(original));
        }
    }
}
