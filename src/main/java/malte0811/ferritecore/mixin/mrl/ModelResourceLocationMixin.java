package malte0811.ferritecore.mixin.mrl;

import malte0811.ferritecore.ducks.ResourceLocationAccess;
import malte0811.ferritecore.impl.Deduplicator;
import malte0811.ferritecore.mixin.config.FerriteConfig;
import net.minecraft.client.resources.model.ModelResourceLocation;
import net.minecraft.resources.ResourceLocation;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Shares {@code namespace} and {@code path} strings from the source {@link ResourceLocation}
 * and interns variant strings across {@link ModelResourceLocation} instances.
 * Ported from malte0811's FerriteCore (MIT License) for MC 1.20.1 / Forge.
 */
@Mixin(value = ModelResourceLocation.class, remap = false)
public class ModelResourceLocationMixin {
    @Shadow(aliases = {"f_119435_"})
    @Final
    @Mutable
    private String variant;

    @Inject(
            method = "<init>(Lnet/minecraft/resources/ResourceLocation;Ljava/lang/String;)V",
            at = @At("TAIL"),
            require = 0
    )
    private void ferritecore$constructTail(ResourceLocation location, String variantIn, CallbackInfo ci) {
        if (FerriteConfig.MRL_CACHE.isEnabled()) {
            ((ResourceLocationAccess) this).ferritecore$setPath(location.getPath());
            ((ResourceLocationAccess) this).ferritecore$setNamespace(location.getNamespace());
            this.variant = Deduplicator.deduplicateVariant(this.variant);
        }
    }
}
