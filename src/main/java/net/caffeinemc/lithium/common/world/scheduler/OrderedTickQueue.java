package net.caffeinemc.lithium.common.world.scheduler;

import it.unimi.dsi.fastutil.HashCommon;
import net.minecraft.world.ticks.ScheduledTick;

import java.util.*;
import java.util.function.Predicate;

/**
 * Array-backed bucket queue with lazy sorting on unordered insertions for {@code LevelChunkTicks}.
 * Ported from CaffeineMC Lithium ({@code world/tick_scheduler}, LGPLv3) for MC 1.20.1.
 * See {@code LICENSE_LITHIUM.txt} &amp; {@code NOTICE_LITHIUM.txt}.
 */
public class OrderedTickQueue<T> extends AbstractQueue<ScheduledTick<T>> {
    private static final int INITIAL_CAPACITY = 16;
    private static final Comparator<ScheduledTick<?>> COMPARATOR = Comparator.comparingLong(ScheduledTick::subTickOrder);

    private ScheduledTick<T>[] arr;
    private int lastIndexExclusive;
    private int firstIndex;

    private long maxSeenSubtickOrder;
    private boolean isSorted;
    private ScheduledTick<T> unsortedPeekResult;

    @SuppressWarnings("unchecked")
    public OrderedTickQueue(int capacity) {
        this.arr = (ScheduledTick<T>[]) new ScheduledTick[Math.max(1, capacity)];
        this.initEmpty();
    }

    public OrderedTickQueue() {
        this(INITIAL_CAPACITY);
    }

    @SuppressWarnings("unchecked")
    private static <T> ScheduledTick<T>[] copyArray(ScheduledTick<T>[] src, int size) {
        final ScheduledTick<T>[] copy = new ScheduledTick[Math.max(INITIAL_CAPACITY, size)];
        if (size != 0) {
            System.arraycopy(src, 0, copy, 0, Math.min(src.length, size));
        }
        return copy;
    }

    @Override
    public void clear() {
        Arrays.fill(this.arr, null);
        this.initEmpty();
    }

    private void initEmpty() {
        this.lastIndexExclusive = 0;
        this.firstIndex = 0;
        this.maxSeenSubtickOrder = Long.MIN_VALUE;
        this.isSorted = true;
        this.unsortedPeekResult = null;
    }

    @Override
    public Iterator<ScheduledTick<T>> iterator() {
        if (this.isEmpty()) {
            return Collections.emptyIterator();
        }
        this.sort();
        return new Iterator<>() {
            int nextIndex = OrderedTickQueue.this.firstIndex;

            @Override
            public boolean hasNext() {
                return this.nextIndex < OrderedTickQueue.this.lastIndexExclusive;
            }

            @Override
            public ScheduledTick<T> next() {
                if (!hasNext()) {
                    throw new NoSuchElementException();
                }
                return OrderedTickQueue.this.arr[this.nextIndex++];
            }
        };
    }

    @Override
    public ScheduledTick<T> poll() {
        if (this.isEmpty()) {
            return null;
        }
        if (!this.isSorted) {
            this.sort();
        }
        int polledIndex = this.firstIndex++;
        ScheduledTick<T>[] ticks = this.arr;
        ScheduledTick<T> nextTick = ticks[polledIndex];
        ticks[polledIndex] = null;
        return nextTick;
    }

    @Override
    public ScheduledTick<T> peek() {
        if (!this.isSorted) {
            return this.unsortedPeekResult;
        } else if (this.lastIndexExclusive > this.firstIndex) {
            return this.arr[this.firstIndex];
        }
        return null;
    }

    @Override
    public boolean offer(ScheduledTick<T> tick) {
        if (this.lastIndexExclusive >= this.arr.length) {
            if (this.firstIndex > 0) {
                this.compact();
            } else {
                this.arr = copyArray(this.arr, HashCommon.nextPowerOfTwo(this.arr.length + 1));
            }
        }
        if (tick.subTickOrder() > this.maxSeenSubtickOrder) {
            this.maxSeenSubtickOrder = tick.subTickOrder();
        } else {
            if (this.isSorted) {
                this.unsortedPeekResult = this.isEmpty() ? null : this.arr[this.firstIndex];
                this.isSorted = false;
            }
            if (this.unsortedPeekResult == null || tick.subTickOrder() < this.unsortedPeekResult.subTickOrder()) {
                this.unsortedPeekResult = tick;
            }
        }
        this.arr[this.lastIndexExclusive++] = tick;
        return true;
    }

    @Override
    public int size() {
        return this.lastIndexExclusive - this.firstIndex;
    }

    @Override
    public boolean isEmpty() {
        return this.lastIndexExclusive <= this.firstIndex;
    }

    private void compact() {
        int size = this.size();
        if (this.firstIndex != 0 || this.lastIndexExclusive != size) {
            System.arraycopy(this.arr, this.firstIndex, this.arr, 0, size);
            Arrays.fill(this.arr, size, this.arr.length, null);
            this.firstIndex = 0;
            this.lastIndexExclusive = size;
        } else if (this.arr.length > INITIAL_CAPACITY && size < this.arr.length / 2) {
            this.arr = copyArray(this.arr, size);
        } else {
            Arrays.fill(this.arr, size, this.arr.length, null);
        }

        if (this.isEmpty()) {
            this.initEmpty();
        }
    }

    public void sort() {
        if (this.isSorted) {
            return;
        }
        Arrays.sort(this.arr, this.firstIndex, this.lastIndexExclusive, COMPARATOR);
        this.maxSeenSubtickOrder = this.isEmpty() ? Long.MIN_VALUE : this.arr[this.lastIndexExclusive - 1].subTickOrder();
        this.isSorted = true;
        this.unsortedPeekResult = null;
    }

    @Override
    public boolean removeIf(Predicate<? super ScheduledTick<T>> filter) {
        Objects.requireNonNull(filter);
        int prevSize = this.size();
        int src = this.firstIndex;
        int dst = 0;

        ScheduledTick<T> minTick = null;
        try {
            while (src < this.lastIndexExclusive) {
                ScheduledTick<T> orderedTick = this.arr[src];
                if (!filter.test(orderedTick)) {
                    if (!this.isSorted && (minTick == null || orderedTick.subTickOrder() < minTick.subTickOrder())) {
                        minTick = orderedTick;
                    }
                    this.arr[dst] = orderedTick;
                    dst++;
                }
                src++;
            }
        } catch (Exception e) {
            this.fixCollectionOnThrowDuringRemoveIf(src, dst, minTick);
            throw e;
        }

        if (!this.isSorted) {
            this.unsortedPeekResult = minTick;
        }
        this.firstIndex = 0;
        this.lastIndexExclusive = dst;
        this.compact();
        return prevSize != this.size();
    }

    private void fixCollectionOnThrowDuringRemoveIf(int remainingStart, int dst, ScheduledTick<T> processedMinTick) {
        int remainingCount = this.lastIndexExclusive - remainingStart;
        System.arraycopy(this.arr, remainingStart, this.arr, dst, remainingCount);
        this.firstIndex = 0;
        this.lastIndexExclusive = dst + remainingCount;
        Arrays.fill(this.arr, this.lastIndexExclusive, this.arr.length, null);

        if (!this.isSorted) {
            ScheduledTick<T> minTick = processedMinTick;
            for (int i = dst; i < this.lastIndexExclusive; i++) {
                ScheduledTick<T> orderedTick = this.arr[i];
                if (minTick == null || orderedTick.subTickOrder() < minTick.subTickOrder()) {
                    minTick = orderedTick;
                }
            }
            this.unsortedPeekResult = minTick;
        }

        if (this.isEmpty()) {
            this.initEmpty();
        }
    }
}
