package net.chiretallyn.jing_zero.threading;

import net.chiretallyn.jing_zero.memory.VulkanVramCleaner;
import net.chiretallyn.tbb.TBBNative;
import net.chiretallyn.tbb.TbbLoader;

import java.lang.foreign.MemorySegment;
import java.lang.ref.Cleaner;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Intel oneTBB Concurrent Vector & Primitive Variants.
 * <p>
 * High-concurrency dynamically resizable array that allows concurrent appends
 * without invalidating pointers or blocking concurrent random access lookups.
 */
public final class TbbConcurrentVector<T> implements AutoCloseable {

    private static final Logger LOGGER = Logger.getLogger(TbbConcurrentVector.class.getName());

    private final MemorySegment handle;
    private final AtomicBoolean closed = new AtomicBoolean(false);
    private final AtomicLong idGen = new AtomicLong(1);
    private final ConcurrentHashMap<Long, T> elementRegistry = new ConcurrentHashMap<>(256);
    private final Cleaner.Cleanable cleanable;

    public TbbConcurrentVector() {
        TbbLoader.ensureLoaded();
        this.handle = TbbLoader.isLoaded() ? TBBNative.tbb_concurrent_vector_create() : MemorySegment.NULL;
        long addr = (this.handle != null && !this.handle.equals(MemorySegment.NULL)) ? this.handle.address() : 0L;
        this.cleanable = (addr != 0L) ? VulkanVramCleaner.getCleaner().register(this, new VectorCleanupAction(addr)) : null;
    }

    public long pushBack(T element) {
        if (element == null) return -1;
        long id = idGen.getAndIncrement();
        elementRegistry.put(id, element);
        if (handle != null && !handle.equals(MemorySegment.NULL)) {
            return TBBNative.tbb_concurrent_vector_push_back(handle, MemorySegment.ofAddress(id));
        }
        return id;
    }

    public T get(long index) {
        if (handle != null && !handle.equals(MemorySegment.NULL)) {
            MemorySegment seg = TBBNative.tbb_concurrent_vector_get(handle, index);
            if (seg != null && !seg.equals(MemorySegment.NULL)) {
                return elementRegistry.get(seg.address());
            }
        }
        return null;
    }

    public long size() {
        if (handle != null && !handle.equals(MemorySegment.NULL)) {
            return TBBNative.tbb_concurrent_vector_size(handle);
        }
        return elementRegistry.size();
    }

    public long capacity() {
        if (handle != null && !handle.equals(MemorySegment.NULL)) {
            return TBBNative.tbb_concurrent_vector_capacity(handle);
        }
        return elementRegistry.size();
    }

    public void clear() {
        if (handle != null && !handle.equals(MemorySegment.NULL)) {
            TBBNative.tbb_concurrent_vector_clear(handle);
        }
        elementRegistry.clear();
    }

    public void shrinkToFit() {
        if (handle != null && !handle.equals(MemorySegment.NULL)) {
            TBBNative.tbb_concurrent_vector_shrink_to_fit(handle);
        }
    }

    @Override
    public void close() {
        if (closed.compareAndSet(false, true)) {
            if (cleanable != null) {
                cleanable.clean();
            } else if (handle != null && !handle.equals(MemorySegment.NULL)) {
                try {
                    TBBNative.tbb_concurrent_vector_destroy(handle);
                } catch (Throwable t) {
                    LOGGER.log(Level.FINE, "[TbbConcurrentVector] Error closing native vector", t);
                }
            }
            elementRegistry.clear();
        }
    }

    private record VectorCleanupAction(long handleAddr) implements Runnable {
        @Override
        public void run() {
            if (handleAddr != 0L) {
                try {
                    TBBNative.tbb_concurrent_vector_destroy(MemorySegment.ofAddress(handleAddr));
                } catch (Throwable t) {
                    LOGGER.log(Level.FINE, "[TbbConcurrentVector] Error destroying native vector in Cleaner", t);
                }
            }
        }
    }

    // =========================================================================
    // Primitive High-Speed Variants (Direct C++ Memory)
    // =========================================================================

    public static final class IntVector implements AutoCloseable {
        private final MemorySegment handle;
        private final AtomicBoolean closed = new AtomicBoolean(false);
        private final Cleaner.Cleanable cleanable;

        public IntVector() {
            TbbLoader.ensureLoaded();
            this.handle = TbbLoader.isLoaded() ? TBBNative.tbb_concurrent_vector_i32_create() : MemorySegment.NULL;
            long addr = (this.handle != null && !this.handle.equals(MemorySegment.NULL)) ? this.handle.address() : 0L;
            this.cleanable = (addr != 0L) ? VulkanVramCleaner.getCleaner().register(this, new IntVectorCleanupAction(addr)) : null;
        }

        public long pushBack(int value) {
            if (handle != null && !handle.equals(MemorySegment.NULL)) {
                return TBBNative.tbb_concurrent_vector_i32_push_back(handle, value);
            }
            return 0;
        }

        public int get(long index) {
            if (handle != null && !handle.equals(MemorySegment.NULL)) {
                return TBBNative.tbb_concurrent_vector_i32_get(handle, index);
            }
            return 0;
        }

        public void set(long index, int value) {
            if (handle != null && !handle.equals(MemorySegment.NULL)) {
                TBBNative.tbb_concurrent_vector_i32_set(handle, index, value);
            }
        }

        public long size() {
            return (handle != null && !handle.equals(MemorySegment.NULL)) ? TBBNative.tbb_concurrent_vector_i32_size(handle) : 0;
        }

        public void clear() {
            if (handle != null && !handle.equals(MemorySegment.NULL)) {
                TBBNative.tbb_concurrent_vector_i32_clear(handle);
            }
        }

        public void copyTo(MemorySegment destSegment) {
            if (handle != null && !handle.equals(MemorySegment.NULL) && destSegment != null && !destSegment.equals(MemorySegment.NULL)) {
                TBBNative.tbb_concurrent_vector_i32_copy_to(handle, destSegment, size());
            }
        }

        @Override
        public void close() {
            if (closed.compareAndSet(false, true)) {
                if (cleanable != null) {
                    cleanable.clean();
                } else if (handle != null && !handle.equals(MemorySegment.NULL)) {
                    TBBNative.tbb_concurrent_vector_i32_destroy(handle);
                }
            }
        }

        private record IntVectorCleanupAction(long handleAddr) implements Runnable {
            @Override
            public void run() {
                if (handleAddr != 0L) {
                    try {
                        TBBNative.tbb_concurrent_vector_i32_destroy(MemorySegment.ofAddress(handleAddr));
                    } catch (Throwable t) {
                        LOGGER.log(Level.FINE, "[IntVector] Error destroying native vector in Cleaner", t);
                    }
                }
            }
        }
    }

    public static final class LongVector implements AutoCloseable {
        private final MemorySegment handle;
        private final AtomicBoolean closed = new AtomicBoolean(false);
        private final Cleaner.Cleanable cleanable;

        public LongVector() {
            TbbLoader.ensureLoaded();
            this.handle = TbbLoader.isLoaded() ? TBBNative.tbb_concurrent_vector_i64_create() : MemorySegment.NULL;
            long addr = (this.handle != null && !this.handle.equals(MemorySegment.NULL)) ? this.handle.address() : 0L;
            this.cleanable = (addr != 0L) ? VulkanVramCleaner.getCleaner().register(this, new LongVectorCleanupAction(addr)) : null;
        }

        public long pushBack(long value) {
            if (handle != null && !handle.equals(MemorySegment.NULL)) {
                return TBBNative.tbb_concurrent_vector_i64_push_back(handle, value);
            }
            return 0;
        }

        public long get(long index) {
            if (handle != null && !handle.equals(MemorySegment.NULL)) {
                return TBBNative.tbb_concurrent_vector_i64_get(handle, index);
            }
            return 0L;
        }

        public void set(long index, long value) {
            if (handle != null && !handle.equals(MemorySegment.NULL)) {
                TBBNative.tbb_concurrent_vector_i64_set(handle, index, value);
            }
        }

        public long size() {
            return (handle != null && !handle.equals(MemorySegment.NULL)) ? TBBNative.tbb_concurrent_vector_i64_size(handle) : 0;
        }

        public void clear() {
            if (handle != null && !handle.equals(MemorySegment.NULL)) {
                TBBNative.tbb_concurrent_vector_i64_clear(handle);
            }
        }

        public void copyTo(MemorySegment destSegment) {
            if (handle != null && !handle.equals(MemorySegment.NULL) && destSegment != null && !destSegment.equals(MemorySegment.NULL)) {
                TBBNative.tbb_concurrent_vector_i64_copy_to(handle, destSegment, size());
            }
        }

        @Override
        public void close() {
            if (closed.compareAndSet(false, true)) {
                if (cleanable != null) {
                    cleanable.clean();
                } else if (handle != null && !handle.equals(MemorySegment.NULL)) {
                    TBBNative.tbb_concurrent_vector_i64_destroy(handle);
                }
            }
        }

        private record LongVectorCleanupAction(long handleAddr) implements Runnable {
            @Override
            public void run() {
                if (handleAddr != 0L) {
                    try {
                        TBBNative.tbb_concurrent_vector_i64_destroy(MemorySegment.ofAddress(handleAddr));
                    } catch (Throwable t) {
                        LOGGER.log(Level.FINE, "[LongVector] Error destroying native vector in Cleaner", t);
                    }
                }
            }
        }
    }

    public static final class FloatVector implements AutoCloseable {
        private final MemorySegment handle;
        private final AtomicBoolean closed = new AtomicBoolean(false);
        private final Cleaner.Cleanable cleanable;

        public FloatVector() {
            TbbLoader.ensureLoaded();
            this.handle = TbbLoader.isLoaded() ? TBBNative.tbb_concurrent_vector_f32_create() : MemorySegment.NULL;
            long addr = (this.handle != null && !this.handle.equals(MemorySegment.NULL)) ? this.handle.address() : 0L;
            this.cleanable = (addr != 0L) ? VulkanVramCleaner.getCleaner().register(this, new FloatVectorCleanupAction(addr)) : null;
        }

        public long pushBack(float value) {
            if (handle != null && !handle.equals(MemorySegment.NULL)) {
                return TBBNative.tbb_concurrent_vector_f32_push_back(handle, value);
            }
            return 0;
        }

        public float get(long index) {
            if (handle != null && !handle.equals(MemorySegment.NULL)) {
                return TBBNative.tbb_concurrent_vector_f32_get(handle, index);
            }
            return 0.0f;
        }

        public void set(long index, float value) {
            if (handle != null && !handle.equals(MemorySegment.NULL)) {
                TBBNative.tbb_concurrent_vector_f32_set(handle, index, value);
            }
        }

        public long size() {
            return (handle != null && !handle.equals(MemorySegment.NULL)) ? TBBNative.tbb_concurrent_vector_f32_size(handle) : 0;
        }

        public void clear() {
            if (handle != null && !handle.equals(MemorySegment.NULL)) {
                TBBNative.tbb_concurrent_vector_f32_clear(handle);
            }
        }

        public void copyTo(MemorySegment destSegment) {
            if (handle != null && !handle.equals(MemorySegment.NULL) && destSegment != null && !destSegment.equals(MemorySegment.NULL)) {
                TBBNative.tbb_concurrent_vector_f32_copy_to(handle, destSegment, size());
            }
        }

        @Override
        public void close() {
            if (closed.compareAndSet(false, true)) {
                if (cleanable != null) {
                    cleanable.clean();
                } else if (handle != null && !handle.equals(MemorySegment.NULL)) {
                    TBBNative.tbb_concurrent_vector_f32_destroy(handle);
                }
            }
        }

        private record FloatVectorCleanupAction(long handleAddr) implements Runnable {
            @Override
            public void run() {
                if (handleAddr != 0L) {
                    try {
                        TBBNative.tbb_concurrent_vector_f32_destroy(MemorySegment.ofAddress(handleAddr));
                    } catch (Throwable t) {
                        LOGGER.log(Level.FINE, "[FloatVector] Error destroying native vector in Cleaner", t);
                    }
                }
            }
        }
    }
}
