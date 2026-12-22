package malte0811.ferritecore.mixin.dedupmultipart;

import net.minecraft.client.resources.model.MultiPartBakedModel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import java.util.Map;

/**
 * Synchronizes {@link MultiPartBakedModel#selectorCache} accesses because deduplicated models share one map
 * across chunk/model baker threads.
 * Ported from malte0811's FerriteCore (MIT License) for MC 1.20.1 / Forge.
 */
@Mixin(value = MultiPartBakedModel.class, priority = 1100, remap = false)
public class MixinMultipartModel {
    @Redirect(
            method = {"getSelectors", "getQuads", "m_213637_"},
            at = @At(value = "INVOKE", target = "Ljava/util/Map;get(Ljava/lang/Object;)Ljava/lang/Object;"),
            require = 0
    )
    private <K, V> V ferritecore$redirectCacheGet(Map<K, V> map, K key) {
        synchronized (map) {
            return map.get(key);
        }
    }

    @Redirect(
            method = {"getSelectors", "getQuads", "m_213637_"},
            at = @At(value = "INVOKE", target = "Ljava/util/Map;put(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;"),
            require = 0
    )
    private <K, V> V ferritecore$redirectCachePut(Map<K, V> map, K key, V value) {
        synchronized (map) {
            return map.put(key, value);
        }
    }
}
