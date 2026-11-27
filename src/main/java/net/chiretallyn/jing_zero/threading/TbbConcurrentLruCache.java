package net.chiretallyn.jing_zero.threading;

import net.chiretallyn.jing_zero.memory.VulkanVramCleaner;
import net.chiretallyn.tbb.TBBNative;
import net.chiretallyn.tbb.TbbLoader;
import net.chiretallyn.tbb.callbacks.tbb_lru_value_fn_t;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.lang.ref.Cleaner;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongFunction;
import java.util.function.LongUnaryOperator;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Hardware-Accelerated Intel oneTBB {@code tbb::concurrent_lru_cache} Engine.
 * <p>
 * Backed directly by native {@code libtbb_java_bridge} ({@code tbb_concurrent_lru_cache_*})
 * with C2-critical zero-boxing value extraction ({@link Linker.Option#critical(boolean)}) on
 * {@code tbb_concurrent_lru_cache_handle_value}.
 * <p>
 * Supports three specialized zero-contention cache flavors:
 * <ul>
 *   <li>{@link #ofLong(long, LongUnaryOperator)}: Primitive 64-bit {@code long -> long} cache stored
 *       directly inside native C++ {@code tbb::concurrent_lru_cache} with zero Java heap maps or boxing.</li>
 *   <li>{@link #ofNative(long, LongFunction)}: Bare-metal {@code long -> MemorySegment} pointer cache
 *       with zero Java heap maps.</li>
 *   <li>{@link #ofObjects(long, LongFunction)}: Thread-safe generic {@code long -> V} object LRU cache
 *       with bounded memory pruning and scoped {@link Handle} lifetime pinning.</li>
 * </ul>
 *
 * @param <V> cached value type for generic object cache mode
 */
public final class TbbConcurrentLruCache<V> implements AutoCloseable {

    private static final Logger LOGGER = Logger.getLogger(TbbConcurrentLruCache.class.getName());

    private static final Linker LINKER = Linker.nativeLinker();
    private static final Linker.Option CRITICAL = Linker.Option.critical(false);

    // C2-critical leaf downcall for tbb_concurrent_lru_cache_handle_value (pure 2-instruction pointer load)
    private static final MethodHandle MH_HANDLE_VALUE_CRITICAL;

    // Single permanent zero-leak upcall stub shared across all LRU cache instances
    private static final MemorySegment VALUE_UPCALL_STUB;
    private static final AtomicLong CACHE_ID_GEN = new AtomicLong(1L);
    private static final ConcurrentHashMap<Long, LongUnaryOperator> LOADER_REGISTRY = new ConcurrentHashMap<>(64);

    static {
        TbbLoader.ensureLoaded();
        MethodHandle mhVal = null;
        MemorySegment stub = MemorySegment.NULL;
        if (TbbLoader.isLoaded()) {
            try {
                MemorySegment addr = TBBNative.tbb_concurrent_lru_cache_handle_value$address();
                if (addr != null && !addr.equals(MemorySegment.NULL) && addr.address() != 0L) {
                    mhVal = LINKER.downcallHandle(
                            addr,
                            FunctionDescriptor.of(ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG),
                            CRITICAL
                    );
                }
            } catch (Throwable ignored) {
            }

            try {
                stub = tbb_lru_value_fn_t.allocate((key, userData) -> {
                    long cacheId = userData.address();
                    LongUnaryOperator loader = LOADER_REGISTRY.get(cacheId);
                    if (loader == null) {
                        return MemorySegment.NULL;
                    }
                    try {
                        return MemorySegment.ofAddress(loader.applyAsLong(key));
                    } catch (Throwable t) {
                        LOGGER.log(Level.SEVERE, "[TbbConcurrentLruCache] Unhandled exception in value loader for key=" + key, t);
                        return MemorySegment.NULL;
                    }
                }, Arena.global());
            } catch (Throwable t) {
                LOGGER.log(Level.WARNING, "[TbbConcurrentLruCache] Failed allocating upcall stub", t);
            }
        }
        MH_HANDLE_VALUE_CRITICAL = mhVal;
        VALUE_UPCALL_STUB = stub;
    }

    private final long cacheId;
    private final long historyCapacity;

    // =========================================================================
    // Factory Methods
    // =========================================================================
    private final LongFunction<V> valueLoader;
    private final MemorySegment nativeCache;
    private final AtomicBoolean closed = new AtomicBoolean(false);

    // =========================================================================
    // 1. Primitive Zero-Boxing LongCache (long -> long directly in C++)
    // =========================================================================
    private final Cleaner.Cleanable cleanable;
    private final AtomicLong tokenIdGen = new AtomicLong(1L);

    // =========================================================================
    // 2. Bare-Metal NativeCache (long -> MemorySegment directly in C++)
    // =========================================================================
    private final AtomicLong releaseSeq = new AtomicLong(0L);
    private final AtomicBoolean pruning = new AtomicBoolean(false);

    // =========================================================================
    // 3. Generic Thread-Safe Object Cache (long -> V, bounded heap table)
    // =========================================================================
    private final ConcurrentHashMap<Long, ObjectEntry<V>> tokenMap = new ConcurrentHashMap<>(128);

    private TbbConcurrentLruCache(long historyCapacity, LongFunction<V> valueLoader) {
        this.historyCapacity = historyCapacity;
        this.valueLoader = valueLoader;
        this.cacheId = CACHE_ID_GEN.getAndIncrement();

        MemorySegment handle = MemorySegment.NULL;
        if (isNativeLruAvailable()) {
            LOADER_REGISTRY.put(cacheId, key -> {
                V loaded = valueLoader.apply(key);
                long tokenId = tokenIdGen.getAndIncrement();
                tokenMap.put(tokenId, new ObjectEntry<>(loaded, releaseSeq.incrementAndGet()));
                maybePruneIdleEntries();
                return tokenId;
            });
            try {
                handle = TBBNative.tbb_concurrent_lru_cache_create(
                        VALUE_UPCALL_STUB, MemorySegment.ofAddress(cacheId), historyCapacity);
            } catch (Throwable t) {
                LOADER_REGISTRY.remove(cacheId);
                LOGGER.log(Level.WARNING, "[TbbConcurrentLruCache] Native creation failed", t);
            }
        }
        this.nativeCache = (handle != null) ? handle : MemorySegment.NULL;
        long addr = !this.nativeCache.equals(MemorySegment.NULL) ? this.nativeCache.address() : 0L;
        this.cleanable = (addr != 0L)
                ? VulkanVramCleaner.getCleaner().register(this, new CacheCleanupAction(addr, cacheId))
                : null;
    }

    private static long readHandleValueRaw(MemorySegment itemHandle) {
        if (itemHandle == null || itemHandle.equals(MemorySegment.NULL)) return 0L;
        if (MH_HANDLE_VALUE_CRITICAL != null) {
            try {
                return (long) MH_HANDLE_VALUE_CRITICAL.invokeExact(itemHandle.address());
            } catch (Throwable ignored) {
            }
        }
        MemorySegment seg = TBBNative.tbb_concurrent_lru_cache_handle_value(itemHandle);
        return (seg != null && !seg.equals(MemorySegment.NULL)) ? seg.address() : 0L;
    }

    private static boolean isNativeLruAvailable() {
        return TbbLoader.isLoaded() && VALUE_UPCALL_STUB != null && !VALUE_UPCALL_STUB.equals(MemorySegment.NULL);
    }

    /**
     * Creates a zero-boxing native {@code long -> long} concurrent LRU cache.
     *
     * @param historyCapacity number of unused items retained in the LRU history list (clamped to {@code >= 0})
     * @param valueLoader     function invoked on cache miss to compute the 64-bit value for a key
     */
    public static LongCache ofLong(long historyCapacity, LongUnaryOperator valueLoader) {
        Objects.requireNonNull(valueLoader, "valueLoader must not be null");
        return new LongCache(Math.max(0L, historyCapacity), valueLoader);
    }

    /**
     * Creates a zero-map bare-metal {@code long -> MemorySegment} concurrent LRU cache.
     *
     * @param historyCapacity number of unused items retained in the LRU history list (clamped to {@code >= 0})
     * @param valueLoader     function invoked on cache miss to supply the native pointer for a key
     */
    public static NativeCache ofNative(long historyCapacity, LongFunction<MemorySegment> valueLoader) {
        Objects.requireNonNull(valueLoader, "valueLoader must not be null");
        return new NativeCache(Math.max(0L, historyCapacity), valueLoader);
    }

    /**
     * Creates a thread-safe generic object {@code long -> V} concurrent LRU cache backed by native oneTBB.
     *
     * @param historyCapacity number of unused items retained in the LRU history list (clamped to {@code >= 0})
     * @param valueLoader     function invoked on cache miss to create the cached value for a key
     */
    public static <V> TbbConcurrentLruCache<V> ofObjects(long historyCapacity, LongFunction<V> valueLoader) {
        Objects.requireNonNull(valueLoader, "valueLoader must not be null");
        return new TbbConcurrentLruCache<>(Math.max(0L, historyCapacity), valueLoader);
    }

    public boolean isNativeBacked() {
        return !nativeCache.equals(MemorySegment.NULL);
    }

    public long getHistoryCapacity() {
        return historyCapacity;
    }

    /**
     * Acquires a pinned {@link Handle} to the cached object for {@code key}.
     * Always close the returned handle (e.g. via {@code try-with-resources}) so oneTBB can manage LRU eviction.
     */
    public Handle<V> acquire(long key) {
        if (closed.get()) {
            throw new IllegalStateException("TbbConcurrentLruCache is already closed");
        }
        if (nativeCache.equals(MemorySegment.NULL)) {
            return new Handle<>(MemorySegment.NULL, new ObjectEntry<>(valueLoader.apply(key), 0L), releaseSeq);
        }
        MemorySegment itemHandle = TBBNative.tbb_concurrent_lru_cache_get(nativeCache, key);
        if (itemHandle == null || itemHandle.equals(MemorySegment.NULL)) {
            return new Handle<>(MemorySegment.NULL, new ObjectEntry<>(valueLoader.apply(key), 0L), releaseSeq);
        }
        long tokenId = readHandleValueRaw(itemHandle);
        ObjectEntry<V> entry = tokenMap.computeIfAbsent(tokenId,
                ignored -> new ObjectEntry<>(valueLoader.apply(key), releaseSeq.incrementAndGet()));
        entry.activeHandles.incrementAndGet();
        return new Handle<>(itemHandle, entry, releaseSeq);
    }

    /**
     * Convenience lookup that acquires, extracts {@code V}, and immediately releases the native LRU handle.
     */
    public V get(long key) {
        try (Handle<V> h = acquire(key)) {
            return h.value();
        }
    }

    private void maybePruneIdleEntries() {
        long highWater = Math.max(64L, historyCapacity * 4L);
        if (tokenMap.size() <= highWater || !pruning.compareAndSet(false, true)) {
            return;
        }
        try {
            long targetKeep = Math.max(32L, historyCapacity * 2L);
            List<Map.Entry<Long, ObjectEntry<V>>> idle = new ArrayList<>();
            for (Map.Entry<Long, ObjectEntry<V>> e : tokenMap.entrySet()) {
                if (e.getValue().activeHandles.get() <= 0) {
                    idle.add(e);
                }
            }
            if (idle.size() > targetKeep) {
                idle.sort(Comparator.comparingLong(e -> e.getValue().lastReleaseSeq));
                int toRemove = (int) (idle.size() - targetKeep);
                for (int i = 0; i < toRemove; i++) {
                    Map.Entry<Long, ObjectEntry<V>> victim = idle.get(i);
                    if (victim.getValue().activeHandles.get() <= 0) {
                        tokenMap.remove(victim.getKey(), victim.getValue());
                    }
                }
            }
        } finally {
            pruning.set(false);
        }
    }

    @Override
    public void close() {
        if (closed.compareAndSet(false, true)) {
            if (cleanable != null) {
                cleanable.clean();
            } else {
                LOADER_REGISTRY.remove(cacheId);
            }
            tokenMap.clear();
        }
    }

    public static final class LongCache implements AutoCloseable {
        private final long cacheId;
        private final long historyCapacity;
        private final LongUnaryOperator valueLoader;
        private final MemorySegment nativeCache;
        private final AtomicBoolean closed = new AtomicBoolean(false);
        private final Cleaner.Cleanable cleanable;

        private LongCache(long historyCapacity, LongUnaryOperator valueLoader) {
            this.historyCapacity = historyCapacity;
            this.valueLoader = valueLoader;
            this.cacheId = CACHE_ID_GEN.getAndIncrement();

            MemorySegment handle = MemorySegment.NULL;
            if (isNativeLruAvailable()) {
                LOADER_REGISTRY.put(cacheId, valueLoader);
                try {
                    handle = TBBNative.tbb_concurrent_lru_cache_create(
                            VALUE_UPCALL_STUB, MemorySegment.ofAddress(cacheId), historyCapacity);
                } catch (Throwable t) {
                    LOADER_REGISTRY.remove(cacheId);
                    LOGGER.log(Level.WARNING, "[TbbConcurrentLruCache.LongCache] Native creation failed", t);
                }
            }
            this.nativeCache = (handle != null) ? handle : MemorySegment.NULL;
            long addr = !this.nativeCache.equals(MemorySegment.NULL) ? this.nativeCache.address() : 0L;
            this.cleanable = (addr != 0L)
                    ? VulkanVramCleaner.getCleaner().register(this, new CacheCleanupAction(addr, cacheId))
                    : null;
        }

        public boolean isNativeBacked() {
            return !nativeCache.equals(MemorySegment.NULL);
        }

        public long getHistoryCapacity() {
            return historyCapacity;
        }

        /**
         * Acquires a pinned handle for {@code key}. The item will NOT be evicted by oneTBB while
         * any {@link LongHandle} referencing it remains open.
         */
        public LongHandle acquire(long key) {
            if (closed.get()) {
                throw new IllegalStateException("TbbConcurrentLruCache.LongCache is already closed");
            }
            if (nativeCache.equals(MemorySegment.NULL)) {
                return new LongHandle(MemorySegment.NULL, valueLoader.applyAsLong(key));
            }
            MemorySegment itemHandle = TBBNative.tbb_concurrent_lru_cache_get(nativeCache, key);
            if (itemHandle == null || itemHandle.equals(MemorySegment.NULL)) {
                return new LongHandle(MemorySegment.NULL, valueLoader.applyAsLong(key));
            }
            long val = readHandleValueRaw(itemHandle);
            return new LongHandle(itemHandle, val);
        }

        /**
         * Convenience lookup that acquires, reads the cached {@code long} value via the C2-critical
         * handle, and immediately releases the native LRU handle back into the LRU history list.
         */
        public long get(long key) {
            if (closed.get()) {
                throw new IllegalStateException("TbbConcurrentLruCache.LongCache is already closed");
            }
            if (nativeCache.equals(MemorySegment.NULL)) {
                return valueLoader.applyAsLong(key);
            }
            MemorySegment itemHandle = TBBNative.tbb_concurrent_lru_cache_get(nativeCache, key);
            if (itemHandle == null || itemHandle.equals(MemorySegment.NULL)) {
                return valueLoader.applyAsLong(key);
            }
            try {
                return readHandleValueRaw(itemHandle);
            } finally {
                TBBNative.tbb_concurrent_lru_cache_handle_release(itemHandle);
            }
        }

        @Override
        public void close() {
            if (closed.compareAndSet(false, true)) {
                if (cleanable != null) {
                    cleanable.clean();
                } else {
                    LOADER_REGISTRY.remove(cacheId);
                }
            }
        }
    }

    public static final class LongHandle implements AutoCloseable {
        private final MemorySegment itemHandle;
        private final long value;
        private final AtomicBoolean released = new AtomicBoolean(false);

        private LongHandle(MemorySegment itemHandle, long value) {
            this.itemHandle = itemHandle;
            this.value = value;
        }

        public long value() {
            return value;
        }

        public boolean isReleased() {
            return released.get();
        }

        @Override
        public void close() {
            if (released.compareAndSet(false, true) && itemHandle != null && !itemHandle.equals(MemorySegment.NULL)) {
                TBBNative.tbb_concurrent_lru_cache_handle_release(itemHandle);
            }
        }
    }

    public static final class NativeCache implements AutoCloseable {
        private final LongCache delegate;

        private NativeCache(long historyCapacity, LongFunction<MemorySegment> valueLoader) {
            this.delegate = new LongCache(historyCapacity, key -> {
                MemorySegment seg = valueLoader.apply(key);
                return (seg != null && !seg.equals(MemorySegment.NULL)) ? seg.address() : 0L;
            });
        }

        public boolean isNativeBacked() {
            return delegate.isNativeBacked();
        }

        public long getHistoryCapacity() {
            return delegate.getHistoryCapacity();
        }

        public NativeHandle acquire(long key) {
            return new NativeHandle(delegate.acquire(key));
        }

        public MemorySegment get(long key) {
            long addr = delegate.get(key);
            return addr == 0L ? MemorySegment.NULL : MemorySegment.ofAddress(addr);
        }

        @Override
        public void close() {
            delegate.close();
        }
    }

    public static final class NativeHandle implements AutoCloseable {
        private final LongHandle delegate;

        private NativeHandle(LongHandle delegate) {
            this.delegate = delegate;
        }

        public long address() {
            return delegate.value();
        }

        public MemorySegment value() {
            long addr = delegate.value();
            return addr == 0L ? MemorySegment.NULL : MemorySegment.ofAddress(addr);
        }

        @Override
        public void close() {
            delegate.close();
        }
    }

    private static final class ObjectEntry<V> {
        final V value;
        final AtomicInteger activeHandles = new AtomicInteger(0);
        volatile long lastReleaseSeq;

        ObjectEntry(V value, long seq) {
            this.value = value;
            this.lastReleaseSeq = seq;
        }
    }

    public static final class Handle<V> implements AutoCloseable {
        private final MemorySegment itemHandle;
        private final ObjectEntry<V> entry;
        private final AtomicLong releaseSeq;
        private final AtomicBoolean released = new AtomicBoolean(false);

        private Handle(MemorySegment itemHandle, ObjectEntry<V> entry, AtomicLong releaseSeq) {
            this.itemHandle = itemHandle;
            this.entry = entry;
            this.releaseSeq = releaseSeq;
        }

        public V value() {
            return entry.value;
        }

        public boolean isReleased() {
            return released.get();
        }

        @Override
        public void close() {
            if (released.compareAndSet(false, true)) {
                entry.lastReleaseSeq = releaseSeq.incrementAndGet();
                entry.activeHandles.decrementAndGet();
                if (itemHandle != null && !itemHandle.equals(MemorySegment.NULL)) {
                    TBBNative.tbb_concurrent_lru_cache_handle_release(itemHandle);
                }
            }
        }
    }

    private record CacheCleanupAction(long cacheAddr, long cacheId) implements Runnable {
        @Override
        public void run() {
            LOADER_REGISTRY.remove(cacheId);
            if (cacheAddr != 0L) {
                try {
                    TBBNative.tbb_concurrent_lru_cache_destroy(MemorySegment.ofAddress(cacheAddr));
                } catch (Throwable ignored) {
                }
            }
        }
    }
}
