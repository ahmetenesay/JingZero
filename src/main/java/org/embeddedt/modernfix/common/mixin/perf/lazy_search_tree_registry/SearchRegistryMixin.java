package org.embeddedt.modernfix.common.mixin.perf.lazy_search_tree_registry;

import net.minecraft.client.searchtree.SearchRegistry;
import org.embeddedt.modernfix.searchtree.LazySearchTree;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Mixin(value = SearchRegistry.class, remap = false)
public class SearchRegistryMixin {
    @ModifyVariable(method = {"register", "m_235232_"}, at = @At("HEAD"), ordinal = 0, argsOnly = true)
    private <T> SearchRegistry.TreeBuilderSupplier<T> useLazyBuilder(SearchRegistry.TreeBuilderSupplier<T> supplier) {
        return LazySearchTree.decorate(supplier);
    }
}
