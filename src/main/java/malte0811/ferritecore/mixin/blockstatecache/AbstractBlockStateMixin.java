package malte0811.ferritecore.mixin.blockstatecache;

import malte0811.ferritecore.impl.BlockStateCacheImpl;
import malte0811.ferritecore.mixin.config.FerriteConfig;
import net.minecraft.world.level.block.state.BlockBehaviour;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Hooks {@link BlockBehaviour.BlockStateBase#initCache()} to deduplicate collision and occlusion
 * shape caches across all blockstates.
 * Ported from malte0811's FerriteCore (MIT License) for MC 1.20.1 / Forge.
 */
@Mixin(value = BlockBehaviour.BlockStateBase.class, remap = false)
public abstract class AbstractBlockStateMixin {

    @Inject(method = {"initCache", "m_60611_"}, at = @At("HEAD"), require = 0)
    private void ferritecore$cacheStateHead(CallbackInfo ci) {
        if (FerriteConfig.DEDUP_BLOCKSTATE_CACHE.isEnabled()) {
            BlockStateCacheImpl.deduplicateCachePre((BlockBehaviour.BlockStateBase) (Object) this);
        }
    }

    @Inject(method = {"initCache", "m_60611_"}, at = @At("TAIL"), require = 0)
    private void ferritecore$cacheStateTail(CallbackInfo ci) {
        if (FerriteConfig.DEDUP_BLOCKSTATE_CACHE.isEnabled()) {
            BlockStateCacheImpl.deduplicateCachePost((BlockBehaviour.BlockStateBase) (Object) this);
        }
    }
}
