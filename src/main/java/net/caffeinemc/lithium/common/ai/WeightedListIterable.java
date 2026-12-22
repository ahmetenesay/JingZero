package net.caffeinemc.lithium.common.ai;

import net.minecraft.world.entity.ai.behavior.ShufflingList;

import java.util.Iterator;

/**
 * Iterable wrapper over {@link ShufflingList} avoiding {@code Stream} allocations during GateBehavior ticking.
 * Ported from CaffeineMC Lithium ({@code ai/task/replace_streams}, LGPLv3).
 */
public interface WeightedListIterable<U> extends Iterable<U> {
    @SuppressWarnings("unchecked")
    static <T> Iterable<? extends T> cast(ShufflingList<T> list) {
        return list;
    }

    @Override
    Iterator<U> iterator();

    class ListIterator<U> implements Iterator<U> {
        private final Iterator<ShufflingList.WeightedEntry<? extends U>> inner;

        public ListIterator(Iterator<ShufflingList.WeightedEntry<? extends U>> inner) {
            this.inner = inner;
        }

        @Override
        public boolean hasNext() {
            return this.inner.hasNext();
        }

        @Override
        public U next() {
            return this.inner.next().getData();
        }
    }
}
