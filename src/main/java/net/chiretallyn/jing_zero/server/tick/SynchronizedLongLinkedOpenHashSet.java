package net.chiretallyn.jing_zero.server.tick;

import it.unimi.dsi.fastutil.longs.LongCollection;
import it.unimi.dsi.fastutil.longs.LongLinkedOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongListIterator;
import it.unimi.dsi.fastutil.longs.LongLists;

/**
 * Thread-safe subclass of FastUtil's {@link LongLinkedOpenHashSet} used to harden
 * {@code SectionStorage.dirty} against concurrent modification during parallel TBB
 * server ticks without breaking the concrete field type invariant.
 */
public final class SynchronizedLongLinkedOpenHashSet extends LongLinkedOpenHashSet {

    private static final long serialVersionUID = 1L;

    public SynchronizedLongLinkedOpenHashSet() {
        super();
    }

    public SynchronizedLongLinkedOpenHashSet(LongLinkedOpenHashSet existing) {
        super();
        if (existing != null && !existing.isEmpty()) {
            super.addAll(existing);
        }
    }

    @Override
    public synchronized boolean add(long k) {
        return super.add(k);
    }

    @Override
    public synchronized boolean remove(long k) {
        return super.remove(k);
    }

    @Override
    public synchronized boolean rem(long k) {
        return super.rem(k);
    }

    @Override
    public synchronized boolean contains(long k) {
        return super.contains(k);
    }

    @Override
    public synchronized long firstLong() {
        return super.firstLong();
    }

    @Override
    public synchronized long lastLong() {
        return super.lastLong();
    }

    @Override
    public synchronized long removeFirstLong() {
        return super.removeFirstLong();
    }

    @Override
    public synchronized long removeLastLong() {
        return super.removeLastLong();
    }

    @Override
    public synchronized boolean addAndMoveToFirst(long k) {
        return super.addAndMoveToFirst(k);
    }

    @Override
    public synchronized boolean addAndMoveToLast(long k) {
        return super.addAndMoveToLast(k);
    }

    @Override
    public synchronized boolean isEmpty() {
        return super.isEmpty();
    }

    @Override
    public synchronized int size() {
        return super.size();
    }

    @Override
    public synchronized void clear() {
        super.clear();
    }

    @Override
    public synchronized boolean addAll(LongCollection c) {
        return super.addAll(c);
    }

    @Override
    public synchronized boolean removeAll(LongCollection c) {
        return super.removeAll(c);
    }

    @Override
    public synchronized long[] toLongArray() {
        return super.toLongArray();
    }

    @Override
    public synchronized LongListIterator iterator() {
        long[] snapshot = super.toLongArray();
        return LongLists.unmodifiable(new it.unimi.dsi.fastutil.longs.LongArrayList(snapshot)).iterator();
    }
}
