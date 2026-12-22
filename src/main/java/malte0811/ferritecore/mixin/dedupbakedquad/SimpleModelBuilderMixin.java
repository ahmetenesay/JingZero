package malte0811.ferritecore.mixin.dedupbakedquad;

import malte0811.ferritecore.impl.Deduplicator;
import malte0811.ferritecore.mixin.config.FerriteConfig;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.resources.model.SimpleBakedModel;
import net.minecraft.core.Direction;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Deduplicates vertex data arrays inside {@link SimpleBakedModel.Builder} without affecting Vulkan quad uploads.
 * Ported from malte0811's FerriteCore (MIT License) for MC 1.20.1 / Forge.
 */
@Mixin(value = SimpleBakedModel.Builder.class, remap = false)
public class SimpleModelBuilderMixin {
    @Inject(method = {"addUnculledFace", "m_119526_"}, at = @At("HEAD"), require = 0)
    private void ferritecore$deduplicateUnculled(BakedQuad quad, CallbackInfoReturnable<SimpleBakedModel.Builder> cir) {
        if (FerriteConfig.DEDUP_QUADS.isEnabled()) {
            Deduplicator.deduplicate(quad);
        }
    }

    @Inject(method = {"addCulledFace", "m_119530_"}, at = @At("HEAD"), require = 0)
    private void ferritecore$deduplicateCulled(
            Direction direction, BakedQuad quad, CallbackInfoReturnable<SimpleBakedModel.Builder> cir
    ) {
        if (FerriteConfig.DEDUP_QUADS.isEnabled()) {
            Deduplicator.deduplicate(quad);
        }
    }
}
