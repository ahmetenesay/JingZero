package net.caffeinemc.lithium.mixin.collections.chunk_tickets;

import net.minecraft.util.SortedArraySet;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

import java.util.Arrays;
import java.util.Collection;
import java.util.function.Predicate;

/**
 * Optimizes {@link SortedArraySet#removeIf(Predicate)} via single-pass in-place compaction
 * directly on {@code contents} instead of shifting elements on every individual removal.
 * Ported from CaffeineMC Lithium ({@code collections/chunk_tickets}, LGPLv3) for MC 1.20.1.
 */
@Mixin(value = SortedArraySet.class, remap = false)
public abstract class SortedArraySetMixin<T> implements Collection<T> {

    @Shadow(aliases = {"f_14242_"})
    int size;

    @Shadow(aliases = {"f_14241_"})
    T[] contents;

    @Override
    public boolean removeIf(Predicate<? super T> filter) {
        T[] arr = this.contents;
        int writeLim = this.size;
        int writeIdx = 0;

        for (int readIdx = 0; readIdx < writeLim; readIdx++) {
            T obj = arr[readIdx];
            if (filter.test(obj)) {
                continue;
            }
            if (writeIdx != readIdx) {
                arr[writeIdx] = obj;
            }
            writeIdx++;
        }

        if (writeIdx < writeLim) {
            Arrays.fill(arr, writeIdx, writeLim, null);
            this.size = writeIdx;
            return true;
        }
        return false;
    }
}
