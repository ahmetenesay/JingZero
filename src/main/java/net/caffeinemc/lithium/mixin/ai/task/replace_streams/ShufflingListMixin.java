package net.caffeinemc.lithium.mixin.ai.task.replace_streams;

import net.caffeinemc.lithium.common.ai.WeightedListIterable;
import net.minecraft.world.entity.ai.behavior.ShufflingList;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

import java.util.Iterator;
import java.util.List;

/**
 * Exposes direct iteration over {@link ShufflingList} entries without {@code Stream} wrapping.
 * Ported from CaffeineMC Lithium ({@code ai/task/replace_streams}, LGPLv3).
 */
@Mixin(value = ShufflingList.class, remap = false)
public class ShufflingListMixin<U> implements WeightedListIterable<U> {
    @Shadow(aliases = {"f_147917_"})
    @Final
    protected List<ShufflingList.WeightedEntry<? extends U>> entries;

    @Override
    public Iterator<U> iterator() {
        return new ListIterator<>(this.entries.iterator());
    }
}
