package malte0811.ferritecore.mixin.predicates;

import com.google.common.base.Splitter;
import malte0811.ferritecore.impl.PropertyValueConditionImpl;
import malte0811.ferritecore.mixin.config.FerriteConfig;
import net.minecraft.client.renderer.block.model.multipart.KeyValueCondition;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.function.Predicate;

/**
 * Deduplicates multipart {@link KeyValueCondition} property-value matchers across models.
 * Ported from malte0811's FerriteCore (MIT License) for MC 1.20.1 / Forge.
 */
@Mixin(value = KeyValueCondition.class, priority = 2000, remap = false)
public class PropertyValueConditionMixin {
    @Shadow(aliases = {"f_111934_"})
    @Final
    private static Splitter PIPE_SPLITTER;
    @Shadow(aliases = {"f_111935_"})
    @Final
    private String key;
    @Shadow(aliases = {"f_111936_"})
    @Final
    private String value;

    @Inject(
            method = {"getPredicate(Lnet/minecraft/world/level/block/state/StateDefinition;)Ljava/util/function/Predicate;", "m_7289_"},
            at = @At("HEAD"),
            cancellable = true,
            require = 0
    )
    private void ferritecore$getPredicateFast(
            StateDefinition<Block, BlockState> stateContainer, CallbackInfoReturnable<Predicate<BlockState>> cir
    ) {
        if (FerriteConfig.PREDICATES.isEnabled()) {
            cir.setReturnValue(PropertyValueConditionImpl.getPredicate(stateContainer, key, value, PIPE_SPLITTER));
        }
    }
}
