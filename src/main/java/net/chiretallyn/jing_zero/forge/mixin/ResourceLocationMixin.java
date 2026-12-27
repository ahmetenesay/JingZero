package net.chiretallyn.jing_zero.forge.mixin;

import net.minecraft.resources.ResourceLocation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Allows Minesharp's native KTX2 PBR file naming scheme (e.g. {@code *_diffuseOriginal.ktx2})
 * inside {@code assets/jing_zero/textures/block/<block>/} without vanilla pack scanner
 * {@code Invalid path in pack} errors.
 */
@Mixin(value = ResourceLocation.class, remap = false)
public abstract class ResourceLocationMixin {

    @Inject(method = {"isValidPath", "m_135841_"}, at = @At("HEAD"), cancellable = true)
    private static void jingZero$allowMinesharpKtx2Paths(String path, CallbackInfoReturnable<Boolean> cir) {
        if (path != null && (path.endsWith(".ktx2") || path.endsWith(".ktx2.mcmeta"))) {
            cir.setReturnValue(true);
        }
    }
}
