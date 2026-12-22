package malte0811.ferritecore.mixin.dedupmultipart;

import malte0811.ferritecore.impl.Deduplicator;
import malte0811.ferritecore.mixin.config.FerriteConfig;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.MultiPartBakedModel;
import net.minecraft.world.level.block.state.BlockState;
import org.apache.commons.lang3.tuple.Pair;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import java.util.List;
import java.util.function.Predicate;

/**
 * Reuses identical {@link MultiPartBakedModel} instances built with equivalent selectors.
 * Ported from malte0811's FerriteCore (MIT License) for MC 1.20.1 / Forge.
 */
@Mixin(value = MultiPartBakedModel.Builder.class, remap = false)
public class MixinMultipartBuilder {
    @Redirect(
            method = {"build", "m_119476_"},
            at = @At(value = "NEW", target = "(Ljava/util/List;)Lnet/minecraft/client/resources/model/MultiPartBakedModel;"),
            require = 0
    )
    private MultiPartBakedModel ferritecore$buildDedup(List<Pair<Predicate<BlockState>, BakedModel>> selectors) {
        if (FerriteConfig.DEDUP_MULTIPART.isEnabled()) {
            return Deduplicator.makeMultipartModel(selectors);
        }
        return new MultiPartBakedModel(selectors);
    }
}
