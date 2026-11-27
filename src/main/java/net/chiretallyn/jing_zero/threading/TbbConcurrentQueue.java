package net.chiretallyn.jing_zero.threading;

import net.chiretallyn.jing_zero.memory.VulkanVramCleaner;
import net.chiretallyn.tbb.TBBNative;
import net.chiretallyn.tbb.TbbLoader;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.VarHandle;
import java.lang.ref.Cleaner;
import java.util.AbstractQueue;
import java.util.Iterator;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Intel oneTBB Concurrent Lock-Free Queue & Bounded Queue Implementations.
 * <p>
 * Provides microsecond-level FIFO queueing without global lock contention.
 */
public final class TbbConcurrentQueue<E> extends AbstractQueue<E> implements AutoCloseable {

    private static final Logger LOGGER = Logger.getLogger(TbbConcurrentQueue.class.getName());

    private final MemorySegment handle;
    private final AtomicBoolean closed = new AtomicBoolean(false);
    private final AtomicLong idGen = new AtomicLong(1);
    private final ConcurrentHashMap<Long, E> elementRegistry = new ConcurrentHashMap<>(256);
    private final ConcurrentLinkedQueue<E> fallbackQueue = new ConcurrentLinkedQueue<>();
    private final Cleaner.Cleanable cleanable;

    public TbbConcurrentQueue() {
        TbbLoader.ensureLoaded();
        this.handle = TbbLoader.isLoaded() ? TBBNative.tbb_concurrent_queue_create() : MemorySegment.NULL;
        long addr = (this.handle != null && !this.handle.equals(MemorySegment.NULL)) ? this.handle.address() : 0L;
        if (addr != 0L) {
            this.cleanable = VulkanVramCleaner.getCleaner().register(this, new QueueCleanupAction(addr));
        } else {
            this.cleanable = null;
        }
    }

    @Override
    public boolean offer(E e) {
        if (e == null) throw new NullPointerException();
        if (handle == null || handle.equals(MemorySegment.NULL) || closed.get()) {
            return fallbackQueue.offer(e);
        }

        long id = idGen.getAndIncrement();
        elementRegistry.put(id, e);
        VarHandle.releaseFence();
        try {
            TBBNative.tbb_concurrent_queue_push(handle, MemorySegment.ofAddress(id));
            return true;
        } catch (Throwable t) {
            elementRegistry.remove(id);
            return fallbackQueue.offer(e);
        }
    }

    @Override
    public E poll() {
        if (handle == null || handle.equals(MemorySegment.NULL) || closed.get()) {
            return fallbackQueue.poll();
        }

        try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
            MemorySegment outItem = arena.allocate(ValueLayout.ADDRESS);
            if (TBBNative.tbb_concurrent_queue_try_pop(handle, outItem) != 0) {
                VarHandle.acquireFence();
                MemorySegment seg = outItem.get(ValueLayout.ADDRESS, 0);
                if (seg != null && !seg.equals(MemorySegment.NULL)) {
                    return elementRegistry.remove(seg.address());
                }
            }
        } catch (Throwable t) {
            LOGGER.log(Level.FINE, "[TbbConcurrentQueue] Error popping item", t);
        }
        return fallbackQueue.poll();
    }

    @Override
    public E peek() {
        return null;
    }

    @Override
    public boolean isEmpty() {
        if (handle != null && !handle.equals(MemorySegment.NULL)) {
            return TBBNative.tbb_concurrent_queue_is_empty(handle) != 0 && fallbackQueue.isEmpty();
        }
        return fallbackQueue.isEmpty();
    }

    @Override
    public int size() {
        if (handle != null && !handle.equals(MemorySegment.NULL)) {
            return (int) Math.min(Integer.MAX_VALUE, TBBNative.tbb_concurrent_queue_size(handle) + fallbackQueue.size());
        }
        return fallbackQueue.size();
    }

    @Override
    public void clear() {
        if (handle != null && !handle.equals(MemorySegment.NULL)) {
            TBBNative.tbb_concurrent_queue_clear(handle);
        }
        elementRegistry.clear();
        fallbackQueue.clear();
    }

    @Override
    public Iterator<E> iterator() {
        return elementRegistry.values().iterator();
    }

    @Override
    public void close() {
        if (closed.compareAndSet(false, true)) {
            if (cleanable != null) {
                cleanable.clean();
            } else if (handle != null && !handle.equals(MemorySegment.NULL)) {
                try {
                    TBBNative.tbb_concurrent_queue_destroy(handle);
                } catch (Throwable t) {
                    LOGGER.log(Level.FINE, "[TbbConcurrentQueue] Error destroying native queue", t);
                }
            }
            elementRegistry.clear();
        }
    }

    private record QueueCleanupAction(long handleAddr) implements Runnable {
        @Override
        public void run() {
            if (handleAddr != 0L) {
                try {
                    TBBNative.tbb_concurrent_queue_destroy(MemorySegment.ofAddress(handleAddr));
                } catch (Throwable t) {
                    LOGGER.log(Level.FINE, "[TbbConcurrentQueue] Error destroying native queue in Cleaner", t);
                }
            }
        }
    }

    // =========================================================================
    // Bounded Concurrent Queue (Blocking / Throttling)
    // =========================================================================

    public static final class Bounded<E> implements AutoCloseable {
        private final MemorySegment handle;
        private final long capacity;
        private final AtomicBoolean closed = new AtomicBoolean(false);
        private final AtomicLong idGen = new AtomicLong(1);
        private final ConcurrentHashMap<Long, E> registry = new ConcurrentHashMap<>(256);
        private final Cleaner.Cleanable cleanable;

        public Bounded(long capacity) {
            this.capacity = capacity;
            TbbLoader.ensureLoaded();
            this.handle = TbbLoader.isLoaded() ? TBBNative.tbb_concurrent_bounded_queue_create(capacity) : MemorySegment.NULL;
            long addr = (this.handle != null && !this.handle.equals(MemorySegment.NULL)) ? this.handle.address() : 0L;
            if (addr != 0L) {
                this.cleanable = VulkanVramCleaner.getCleaner().register(this, new BoundedQueueCleanupAction(addr));
            } else {
                this.cleanable = null;
            }
        }

        public boolean tryPush(E item) {
            if (item == null || handle == null || handle.equals(MemorySegment.NULL) || closed.get()) return false;
            long id = idGen.getAndIncrement();
            registry.put(id, item);
            VarHandle.releaseFence();
            if (TBBNative.tbb_concurrent_bounded_queue_try_push(handle, MemorySegment.ofAddress(id)) != 0) {
                return true;
            }
            registry.remove(id);
            return false;
        }

        public E tryPop() {
            if (handle == null || handle.equals(MemorySegment.NULL) || closed.get()) return null;
            try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
                MemorySegment outItem = arena.allocate(ValueLayout.ADDRESS);
                if (TBBNative.tbb_concurrent_bounded_queue_try_pop(handle, outItem) != 0) {
                    VarHandle.acquireFence();
                    MemorySegment seg = outItem.get(ValueLayout.ADDRESS, 0);
                    if (seg != null && !seg.equals(MemorySegment.NULL)) {
                        return registry.remove(seg.address());
                    }
                }
            } catch (Throwable t) {
                LOGGER.log(Level.FINE, "[TbbConcurrentQueue.Bounded] Error in tryPop", t);
            }
            return null;
        }

        public long size() {
            return (handle != null && !handle.equals(MemorySegment.NULL)) ? TBBNative.tbb_concurrent_bounded_queue_size(handle) : 0;
        }

        public long capacity() {
            return capacity;
        }

        @Override
        public void close() {
            if (closed.compareAndSet(false, true)) {
                if (cleanable != null) {
                    cleanable.clean();
                } else if (handle != null && !handle.equals(MemorySegment.NULL)) {
                    TBBNative.tbb_concurrent_bounded_queue_destroy(handle);
                }
                registry.clear();
            }
        }

        private record BoundedQueueCleanupAction(long handleAddr) implements Runnable {
            @Override
            public void run() {
                if (handleAddr != 0L) {
                    try {
                        TBBNative.tbb_concurrent_bounded_queue_destroy(MemorySegment.ofAddress(handleAddr));
                    } catch (Throwable t) {
                        LOGGER.log(Level.FINE, "[TbbConcurrentQueue.Bounded] Error destroying native queue in Cleaner", t);
                    }
                }
            }
        }
    }
}
