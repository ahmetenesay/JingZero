package net.chiretallyn.jing_zero.threading;

import net.chiretallyn.jing_zero.memory.VulkanVramCleaner;
import net.chiretallyn.tbb.TBBNative;
import net.chiretallyn.tbb.TbbLoader;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.ref.Cleaner;
import java.util.AbstractMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Intel oneTBB Concurrent Hash Map & Map Implementation.
 * <p>
 * Implements a striped, fine-grained locked concurrent hash map providing
 * concurrent find, insert, and erase operations without global locking.
 */
public final class TbbConcurrentMap<K, V> extends AbstractMap<K, V> implements ConcurrentMap<K, V>, AutoCloseable {

    private static final Logger LOGGER = Logger.getLogger(TbbConcurrentMap.class.getName());

    private final MemorySegment handle;
    private final AtomicBoolean closed = new AtomicBoolean(false);
    private final AtomicLong idGen = new AtomicLong(1);
    private final Cleaner.Cleanable cleanable;

    private final ConcurrentHashMap<Long, K> keyById = new ConcurrentHashMap<>(256);
    private final ConcurrentHashMap<K, Long> idByKey = new ConcurrentHashMap<>(256);
    private final ConcurrentHashMap<Long, V> valueById = new ConcurrentHashMap<>(256);

    public TbbConcurrentMap() {
        TbbLoader.ensureLoaded();
        this.handle = TbbLoader.isLoaded() ? TBBNative.tbb_concurrent_hash_map_create() : MemorySegment.NULL;
        long addr = (this.handle != null && !this.handle.equals(MemorySegment.NULL)) ? this.handle.address() : 0L;
        this.cleanable = (addr != 0L) ? VulkanVramCleaner.getCleaner().register(this, new MapCleanupAction(addr)) : null;
    }

    @Override
    public V put(K key, V value) {
        if (key == null || value == null) throw new NullPointerException();

        long kId = idByKey.computeIfAbsent(key, k -> {
            long id = idGen.getAndIncrement();
            keyById.put(id, k);
            return id;
        });

        long vId = idGen.getAndIncrement();
        valueById.put(vId, value);

        V oldVal = null;
        if (handle != null && !handle.equals(MemorySegment.NULL) && !closed.get()) {
            try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
                MemorySegment kSeg = arena.allocateFrom(String.valueOf(kId));
                MemorySegment outV = arena.allocate(ValueLayout.ADDRESS);
                if (TBBNative.tbb_concurrent_hash_map_find(handle, kSeg, outV) != 0) {
                    MemorySegment existingV = outV.get(ValueLayout.ADDRESS, 0);
                    if (existingV != null && !existingV.equals(MemorySegment.NULL)) {
                        oldVal = valueById.get(existingV.address());
                    }
                }
                TBBNative.tbb_concurrent_hash_map_insert(handle, kSeg, MemorySegment.ofAddress(vId));
            } catch (Throwable t) {
                LOGGER.log(Level.FINE, "[TbbConcurrentMap] Error in native put", t);
            }
        }

        return oldVal;
    }

    @Override
    public V get(Object key) {
        if (key == null) return null;
        Long kId = idByKey.get(key);
        if (kId == null) return null;

        if (handle != null && !handle.equals(MemorySegment.NULL) && !closed.get()) {
            try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
                MemorySegment kSeg = arena.allocateFrom(String.valueOf(kId));
                MemorySegment outV = arena.allocate(ValueLayout.ADDRESS);
                if (TBBNative.tbb_concurrent_hash_map_find(handle, kSeg, outV) != 0) {
                    MemorySegment vSeg = outV.get(ValueLayout.ADDRESS, 0);
                    if (vSeg != null && !vSeg.equals(MemorySegment.NULL)) {
                        return valueById.get(vSeg.address());
                    }
                }
            } catch (Throwable t) {
                LOGGER.log(Level.FINE, "[TbbConcurrentMap] Error in native get", t);
            }
        }
        return null;
    }

    @Override
    public V remove(Object key) {
        if (key == null) return null;
        Long kId = idByKey.remove(key);
        if (kId == null) return null;

        V old = null;
        if (handle != null && !handle.equals(MemorySegment.NULL) && !closed.get()) {
            try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
                MemorySegment kSeg = arena.allocateFrom(String.valueOf(kId));
                MemorySegment outV = arena.allocate(ValueLayout.ADDRESS);
                if (TBBNative.tbb_concurrent_hash_map_find(handle, kSeg, outV) != 0) {
                    MemorySegment vSeg = outV.get(ValueLayout.ADDRESS, 0);
                    if (vSeg != null && !vSeg.equals(MemorySegment.NULL)) {
                        old = valueById.remove(vSeg.address());
                    }
                }
                TBBNative.tbb_concurrent_hash_map_erase(handle, kSeg);
            } catch (Throwable t) {
                LOGGER.log(Level.FINE, "[TbbConcurrentMap] Error in native remove", t);
            }
        }
        keyById.remove(kId);
        return old;
    }

    @Override
    public int size() {
        if (handle != null && !handle.equals(MemorySegment.NULL) && !closed.get()) {
            return (int) Math.min(Integer.MAX_VALUE, TBBNative.tbb_concurrent_hash_map_size(handle));
        }
        return idByKey.size();
    }

    @Override
    public void clear() {
        if (handle != null && !handle.equals(MemorySegment.NULL) && !closed.get()) {
            TBBNative.tbb_concurrent_hash_map_clear(handle);
        }
        keyById.clear();
        idByKey.clear();
        valueById.clear();
    }

    @Override
    public Set<Entry<K, V>> entrySet() {
        Map<K, V> snapshot = new java.util.HashMap<>();
        for (Entry<K, Long> entry : idByKey.entrySet()) {
            V v = get(entry.getKey());
            if (v != null) {
                snapshot.put(entry.getKey(), v);
            }
        }
        return snapshot.entrySet();
    }

    @Override
    public V putIfAbsent(K key, V value) {
        V existing = get(key);
        if (existing == null) {
            return put(key, value);
        }
        return existing;
    }

    @Override
    public boolean remove(Object key, Object value) {
        V existing = get(key);
        if (existing != null && existing.equals(value)) {
            remove(key);
            return true;
        }
        return false;
    }

    @Override
    public boolean replace(K key, V oldValue, V newValue) {
        V existing = get(key);
        if (existing != null && existing.equals(oldValue)) {
            put(key, newValue);
            return true;
        }
        return false;
    }

    @Override
    public V replace(K key, V value) {
        V existing = get(key);
        if (existing != null) {
            return put(key, value);
        }
        return null;
    }

    @Override
    public void close() {
        if (closed.compareAndSet(false, true)) {
            if (cleanable != null) {
                cleanable.clean();
            } else if (handle != null && !handle.equals(MemorySegment.NULL)) {
                try {
                    TBBNative.tbb_concurrent_hash_map_destroy(handle);
                } catch (Throwable t) {
                    LOGGER.log(Level.FINE, "[TbbConcurrentMap] Error destroying native map", t);
                }
            }
            clear();
        }
    }

    private record MapCleanupAction(long handleAddr) implements Runnable {
        @Override
        public void run() {
            if (handleAddr != 0L) {
                try {
                    TBBNative.tbb_concurrent_hash_map_destroy(MemorySegment.ofAddress(handleAddr));
                } catch (Throwable t) {
                    LOGGER.log(Level.FINE, "[TbbConcurrentMap] Error destroying native map in Cleaner", t);
                }
            }
        }
    }
}
