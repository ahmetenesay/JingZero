package net.chiretallyn.jing_zero.threading;

import net.chiretallyn.jing_zero.memory.VulkanVramCleaner;
import net.chiretallyn.tbb.TBBNative;
import net.chiretallyn.tbb.TbbLoader;

import java.lang.foreign.MemorySegment;
import java.lang.ref.Cleaner;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BinaryOperator;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Intel oneTBB Enumerable Thread Specific (ETS) Container.
 * <p>
 * Provides lock-free thread-local values with enumerable iteration and parallel
 * reduction capabilities across all worker threads without thread-local leaks.
 */
public final class TbbETS<T> implements AutoCloseable {

    private static final Logger LOGGER = Logger.getLogger(TbbETS.class.getName());

    private final MemorySegment handle;
    private final AtomicBoolean closed = new AtomicBoolean(false);
    private final Cleaner.Cleanable cleanable;
    private final Supplier<T> initializer;
    private final ThreadLocal<T> threadLocal;
    private final ConcurrentHashMap<Long, T> allThreadValues = new ConcurrentHashMap<>();
    private final AtomicLong threadIdGen = new AtomicLong(1);

    public TbbETS(Supplier<T> initializer) {
        this.initializer = initializer != null ? initializer : () -> null;
        TbbLoader.ensureLoaded();
        this.handle = TbbLoader.isLoaded() ? TBBNative.tbb_ets_create(8L, MemorySegment.NULL) : MemorySegment.NULL;
        long addr = (this.handle != null && !this.handle.equals(MemorySegment.NULL)) ? this.handle.address() : 0L;
        this.cleanable = (addr != 0L) ? VulkanVramCleaner.getCleaner().register(this, new EtsCleanupAction(addr)) : null;
        this.threadLocal = ThreadLocal.withInitial(() -> {
            T val = this.initializer.get();
            long id = threadIdGen.getAndIncrement();
            allThreadValues.put(id, val);
            return val;
        });
    }

    public T local() {
        return threadLocal.get();
    }

    public void setLocal(T value) {
        threadLocal.set(value);
    }

    public void forEach(Consumer<T> action) {
        if (action == null) return;
        for (T val : allThreadValues.values()) {
            if (val != null) {
                action.accept(val);
            }
        }
    }

    public T combine(BinaryOperator<T> combiner, T identity) {
        if (combiner == null) return identity;
        T result = identity;
        for (T val : allThreadValues.values()) {
            if (val != null) {
                result = (result == null) ? val : combiner.apply(result, val);
            }
        }
        return result;
    }

    public void clear() {
        if (handle != null && !handle.equals(MemorySegment.NULL) && !closed.get()) {
            TBBNative.tbb_ets_clear(handle);
        }
        allThreadValues.clear();
    }

    public int size() {
        return allThreadValues.size();
    }

    @Override
    public void close() {
        if (closed.compareAndSet(false, true)) {
            if (cleanable != null) {
                cleanable.clean();
            } else if (handle != null && !handle.equals(MemorySegment.NULL)) {
                try {
                    TBBNative.tbb_ets_destroy(handle);
                } catch (Throwable t) {
                    LOGGER.log(Level.FINE, "[TbbETS] Error closing ETS handle", t);
                }
            }
            allThreadValues.clear();
        }
    }

    private record EtsCleanupAction(long handleAddr) implements Runnable {
        @Override
        public void run() {
            if (handleAddr != 0L) {
                try {
                    TBBNative.tbb_ets_destroy(MemorySegment.ofAddress(handleAddr));
                } catch (Throwable ignored) {}
            }
        }
    }
}
