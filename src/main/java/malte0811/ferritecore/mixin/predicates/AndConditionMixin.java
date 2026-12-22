package malte0811.ferritecore.mixin.predicates;

import malte0811.ferritecore.impl.Deduplicator;
import malte0811.ferritecore.mixin.config.FerriteConfig;
import malte0811.ferritecore.util.PredicateHelper;
import net.minecraft.client.renderer.block.model.multipart.AndCondition;
import net.minecraft.client.renderer.block.model.multipart.Condition;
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
 * Deduplicates canonicalized multipart {@link AndCondition} predicates.
 * Ported from malte0811's FerriteCore (MIT License) for MC 1.20.1 / Forge.
 */
@Mixin(value = AndCondition.class, priority = 2000, remap = false)
public class AndConditionMixin {
    @Shadow(aliases = {"f_111908_"})
    @Final
    private Iterable<? extends Condition> conditions;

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
            cir.setReturnValue(Deduplicator.and(PredicateHelper.toCanonicalList(this.conditions, stateContainer)));
        }
    }
}
