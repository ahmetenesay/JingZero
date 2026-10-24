package net.chiretallyn.jing_zero.threading;

import net.chiretallyn.jing_zero.memory.VulkanVramCleaner;
import net.chiretallyn.tbb.TBBNative;
import net.chiretallyn.tbb.TbbLoader;

import java.lang.foreign.MemorySegment;
import java.lang.invoke.VarHandle;
import java.lang.ref.Cleaner;
import java.util.ArrayDeque;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReadWriteLock;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Intel oneTBB Synchronization Primitives & Cacheline-Aware Mutexes.
 * <p>
 * Provides hardware-near synchronization architectures:
 * <ul>
 *   <li>{@link Mutex}: Standard OS-adaptive mutex (sleeps on long contention)</li>
 *   <li>{@link SpinMutex}: Low-latency busy-wait spin mutex for short critical sections</li>
 *   <li>{@link RWMutex}: Reader-writer lock with read/write upgrade and downgrade support</li>
 *   <li>{@link QueuingMutex}: FIFO ticket queueing lock eliminating NUMA cacheline bouncing</li>
 *   <li>{@link SpeculativeSpinMutex}: Hardware Transactional Memory (Intel TSX / RTM) lock with fallback</li>
 * </ul>
 */
public final class TbbSync {

    private static final Logger LOGGER = Logger.getLogger(TbbSync.class.getName());

    private TbbSync() {}

    private static boolean isLockAcquired(MemorySegment token) {
        return token != null && !token.equals(MemorySegment.NULL) && token.address() != 0L;
    }

    public interface ScopedLock extends AutoCloseable {
        @Override
        void close();
    }

    // =========================================================================
    // 1. TBB Standard Mutex
    // =========================================================================

    public static final class Mutex implements Lock, AutoCloseable {
        private final MemorySegment handle;
        private final AtomicBoolean closed = new AtomicBoolean(false);
        private final Cleaner.Cleanable cleanable;
        private final ThreadLocal<ArrayDeque<MemorySegment>> tokenStack = ThreadLocal.withInitial(ArrayDeque::new);

        public Mutex() {
            TbbLoader.ensureLoaded();
            this.handle = TbbLoader.isLoaded() ? TBBNative.tbb_mutex_create() : MemorySegment.NULL;
            long addr = (this.handle != null && !this.handle.equals(MemorySegment.NULL)) ? this.handle.address() : 0L;
            this.cleanable = (addr != 0L) ? VulkanVramCleaner.getCleaner().register(this, new MutexCleanupAction(addr)) : null;
        }

        @Override
        public void lock() {
            if (handle != null && !handle.equals(MemorySegment.NULL)) {
                MemorySegment token = TBBNative.tbb_mutex_lock(handle);
                if (isLockAcquired(token)) {
                    tokenStack.get().push(token);
                }
            }
            VarHandle.acquireFence();
        }

        @Override
        public boolean tryLock() {
            if (handle != null && !handle.equals(MemorySegment.NULL)) {
                MemorySegment token = TBBNative.tbb_mutex_try_lock(handle);
                if (isLockAcquired(token)) {
                    tokenStack.get().push(token);
                    VarHandle.acquireFence();
                    return true;
                }
                return false;
            }
            VarHandle.acquireFence();
            return true;
        }

        @Override
        public void unlock() {
            VarHandle.releaseFence();
            if (handle != null && !handle.equals(MemorySegment.NULL)) {
                ArrayDeque<MemorySegment> stack = tokenStack.get();
                if (!stack.isEmpty()) {
                    MemorySegment token = stack.pop();
                    if (isLockAcquired(token)) {
                        TBBNative.tbb_mutex_unlock(token);
                    }
                }
            }
        }

        public ScopedLock acquire() {
            MemorySegment token = (handle != null && !handle.equals(MemorySegment.NULL))
                    ? TBBNative.tbb_mutex_lock(handle)
                    : MemorySegment.NULL;
            VarHandle.acquireFence();
            return () -> {
                VarHandle.releaseFence();
                if (isLockAcquired(token)) {
                    TBBNative.tbb_mutex_unlock(token);
                }
            };
        }

        @Override
        public void close() {
            VarHandle.releaseFence();
            if (closed.compareAndSet(false, true)) {
                if (cleanable != null) {
                    cleanable.clean();
                } else if (handle != null && !handle.equals(MemorySegment.NULL)) {
                    TBBNative.tbb_mutex_destroy(handle);
                }
            }
        }

        @Override public void lockInterruptibly() { lock(); }
        @Override public boolean tryLock(long time, TimeUnit unit) { return tryLock(); }
        @Override public Condition newCondition() { throw new UnsupportedOperationException("TbbMutex does not support Condition"); }
    }

    // =========================================================================
    // 2. TBB Spin Mutex
    // =========================================================================

    public static final class SpinMutex implements Lock, AutoCloseable {
        private final MemorySegment handle;
        private final AtomicBoolean closed = new AtomicBoolean(false);
        private final Cleaner.Cleanable cleanable;

        public SpinMutex() {
            TbbLoader.ensureLoaded();
            this.handle = TbbLoader.isLoaded() ? TBBNative.tbb_spin_mutex_create() : MemorySegment.NULL;
            long addr = (this.handle != null && !this.handle.equals(MemorySegment.NULL)) ? this.handle.address() : 0L;
            this.cleanable = (addr != 0L) ? VulkanVramCleaner.getCleaner().register(this, new SpinMutexCleanupAction(addr)) : null;
        }

        @Override
        public void lock() {
            if (handle != null && !handle.equals(MemorySegment.NULL)) {
                TBBNative.tbb_spin_mutex_lock(handle);
            }
            VarHandle.acquireFence();
        }

        @Override
        public boolean tryLock() {
            if (handle != null && !handle.equals(MemorySegment.NULL)) {
                boolean ok = TBBNative.tbb_spin_mutex_try_lock(handle) != 0;
                if (ok) {
                    VarHandle.acquireFence();
                }
                return ok;
            }
            VarHandle.acquireFence();
            return true;
        }

        @Override
        public void unlock() {
            VarHandle.releaseFence();
            if (handle != null && !handle.equals(MemorySegment.NULL)) {
                TBBNative.tbb_spin_mutex_unlock(handle);
            }
        }

        public ScopedLock acquire() {
            lock();
            return this::unlock;
        }

        @Override
        public void close() {
            VarHandle.releaseFence();
            if (closed.compareAndSet(false, true)) {
                if (cleanable != null) {
                    cleanable.clean();
                } else if (handle != null && !handle.equals(MemorySegment.NULL)) {
                    TBBNative.tbb_spin_mutex_destroy(handle);
                }
            }
        }

        @Override public void lockInterruptibly() { lock(); }
        @Override public boolean tryLock(long time, TimeUnit unit) { return tryLock(); }
        @Override public Condition newCondition() { throw new UnsupportedOperationException("TbbSpinMutex does not support Condition"); }
    }

    // =========================================================================
    // 3. TBB Reader-Writer Mutex
    // =========================================================================

    public static final class RWMutex implements ReadWriteLock, AutoCloseable {
        private final MemorySegment handle;
        private final AtomicBoolean closed = new AtomicBoolean(false);
        private final ThreadLocal<ArrayDeque<MemorySegment>> readTokenStack = ThreadLocal.withInitial(ArrayDeque::new);
        private final ThreadLocal<ArrayDeque<MemorySegment>> writeTokenStack = ThreadLocal.withInitial(ArrayDeque::new);

        private final Lock readLock = new Lock() {
            @Override
            public void lock() {
                if (handle != null && !handle.equals(MemorySegment.NULL)) {
                    MemorySegment token = TBBNative.tbb_rw_mutex_lock_shared(handle);
                    if (isLockAcquired(token)) {
                        readTokenStack.get().push(token);
                    }
                }
                VarHandle.acquireFence();
            }

            @Override
            public boolean tryLock() {
                if (handle != null && !handle.equals(MemorySegment.NULL)) {
                    MemorySegment token = TBBNative.tbb_rw_mutex_try_lock_shared(handle);
                    if (isLockAcquired(token)) {
                        readTokenStack.get().push(token);
                        VarHandle.acquireFence();
                        return true;
                    }
                    return false;
                }
                VarHandle.acquireFence();
                return true;
            }

            @Override
            public void unlock() {
                VarHandle.releaseFence();
                if (handle != null && !handle.equals(MemorySegment.NULL)) {
                    ArrayDeque<MemorySegment> stack = readTokenStack.get();
                    if (!stack.isEmpty()) {
                        MemorySegment token = stack.pop();
                        if (isLockAcquired(token)) {
                            TBBNative.tbb_rw_mutex_unlock(token);
                        }
                    }
                }
            }

            @Override public void lockInterruptibly() { lock(); }
            @Override public boolean tryLock(long time, TimeUnit unit) { return tryLock(); }
            @Override public Condition newCondition() { throw new UnsupportedOperationException(); }
        };

        private final Lock writeLock = new Lock() {
            @Override
            public void lock() {
                if (handle != null && !handle.equals(MemorySegment.NULL)) {
                    MemorySegment token = TBBNative.tbb_rw_mutex_lock(handle);
                    if (isLockAcquired(token)) {
                        writeTokenStack.get().push(token);
                    }
                }
                VarHandle.acquireFence();
            }

            @Override
            public boolean tryLock() {
                if (handle != null && !handle.equals(MemorySegment.NULL)) {
                    MemorySegment token = TBBNative.tbb_rw_mutex_try_lock(handle);
                    if (isLockAcquired(token)) {
                        writeTokenStack.get().push(token);
                        VarHandle.acquireFence();
                        return true;
                    }
                    return false;
                }
                VarHandle.acquireFence();
                return true;
            }

            @Override
            public void unlock() {
                VarHandle.releaseFence();
                if (handle != null && !handle.equals(MemorySegment.NULL)) {
                    ArrayDeque<MemorySegment> stack = writeTokenStack.get();
                    if (!stack.isEmpty()) {
                        MemorySegment token = stack.pop();
                        if (isLockAcquired(token)) {
                            TBBNative.tbb_rw_mutex_unlock(token);
                        }
                    }
                }
            }

            @Override public void lockInterruptibly() { lock(); }
            @Override public boolean tryLock(long time, TimeUnit unit) { return tryLock(); }
            @Override public Condition newCondition() { throw new UnsupportedOperationException(); }
        };

        public RWMutex() {
            TbbLoader.ensureLoaded();
            this.handle = TbbLoader.isLoaded() ? TBBNative.tbb_rw_mutex_create() : MemorySegment.NULL;
            long addr = (this.handle != null && !this.handle.equals(MemorySegment.NULL)) ? this.handle.address() : 0L;
            this.cleanable = (addr != 0L) ? VulkanVramCleaner.getCleaner().register(this, new RwMutexCleanupAction(addr)) : null;
        }

        private final Cleaner.Cleanable cleanable;

        @Override public Lock readLock() { return readLock; }
        @Override public Lock writeLock() { return writeLock; }

        public ScopedLock acquireRead() {
            MemorySegment token = (handle != null && !handle.equals(MemorySegment.NULL))
                    ? TBBNative.tbb_rw_mutex_lock_shared(handle)
                    : MemorySegment.NULL;
            VarHandle.acquireFence();
            return () -> {
                VarHandle.releaseFence();
                if (isLockAcquired(token)) {
                    TBBNative.tbb_rw_mutex_unlock(token);
                }
            };
        }

        public ScopedLock acquireWrite() {
            MemorySegment token = (handle != null && !handle.equals(MemorySegment.NULL))
                    ? TBBNative.tbb_rw_mutex_lock(handle)
                    : MemorySegment.NULL;
            VarHandle.acquireFence();
            return () -> {
                VarHandle.releaseFence();
                if (isLockAcquired(token)) {
                    TBBNative.tbb_rw_mutex_unlock(token);
                }
            };
        }

        public boolean upgradeToWriter() {
            ArrayDeque<MemorySegment> stack = readTokenStack.get();
            if (!stack.isEmpty()) {
                MemorySegment token = stack.peek();
                if (isLockAcquired(token)) {
                    boolean ok = TBBNative.tbb_rw_mutex_upgrade_to_writer(token) != 0;
                    if (ok) {
                        VarHandle.acquireFence();
                    }
                    return ok;
                }
            }
            VarHandle.acquireFence();
            return true;
        }

        public void downgradeToReader() {
            VarHandle.releaseFence();
            ArrayDeque<MemorySegment> stack = readTokenStack.get();
            if (!stack.isEmpty()) {
                MemorySegment token = stack.peek();
                if (isLockAcquired(token)) {
                    TBBNative.tbb_rw_mutex_downgrade_to_reader(token);
                }
            }
        }

        @Override
        public void close() {
            VarHandle.releaseFence();
            if (closed.compareAndSet(false, true)) {
                if (cleanable != null) {
                    cleanable.clean();
                } else if (handle != null && !handle.equals(MemorySegment.NULL)) {
                    TBBNative.tbb_rw_mutex_destroy(handle);
                }
            }
        }
    }

    // =========================================================================
    // 4. TBB Queuing Mutex (FIFO lock for NUMA & High-Core CPUs)
    // =========================================================================

    public static final class QueuingMutex implements Lock, AutoCloseable {
        private final MemorySegment handle;
        private final AtomicBoolean closed = new AtomicBoolean(false);
        private final Cleaner.Cleanable cleanable;
        private final ThreadLocal<ArrayDeque<MemorySegment>> tokenStack = ThreadLocal.withInitial(ArrayDeque::new);

        public QueuingMutex() {
            TbbLoader.ensureLoaded();
            this.handle = TbbLoader.isLoaded() ? TBBNative.tbb_queuing_mutex_create() : MemorySegment.NULL;
            long addr = (this.handle != null && !this.handle.equals(MemorySegment.NULL)) ? this.handle.address() : 0L;
            this.cleanable = (addr != 0L) ? VulkanVramCleaner.getCleaner().register(this, new QueuingMutexCleanupAction(addr)) : null;
        }

        @Override
        public void lock() {
            if (handle != null && !handle.equals(MemorySegment.NULL)) {
                MemorySegment token = TBBNative.tbb_queuing_mutex_lock(handle);
                if (isLockAcquired(token)) {
                    tokenStack.get().push(token);
                }
            }
            VarHandle.acquireFence();
        }

        @Override
        public boolean tryLock() {
            if (handle != null && !handle.equals(MemorySegment.NULL)) {
                MemorySegment token = TBBNative.tbb_queuing_mutex_try_lock(handle);
                if (isLockAcquired(token)) {
                    tokenStack.get().push(token);
                    VarHandle.acquireFence();
                    return true;
                }
                return false;
            }
            VarHandle.acquireFence();
            return true;
        }

        @Override
        public void unlock() {
            VarHandle.releaseFence();
            if (handle != null && !handle.equals(MemorySegment.NULL)) {
                ArrayDeque<MemorySegment> stack = tokenStack.get();
                if (!stack.isEmpty()) {
                    MemorySegment token = stack.pop();
                    if (isLockAcquired(token)) {
                        TBBNative.tbb_queuing_mutex_unlock(token);
                    }
                }
            }
        }

        public ScopedLock acquire() {
            MemorySegment token = (handle != null && !handle.equals(MemorySegment.NULL))
                    ? TBBNative.tbb_queuing_mutex_lock(handle)
                    : MemorySegment.NULL;
            VarHandle.acquireFence();
            return () -> {
                VarHandle.releaseFence();
                if (isLockAcquired(token)) {
                    TBBNative.tbb_queuing_mutex_unlock(token);
                }
            };
        }

        @Override
        public void close() {
            VarHandle.releaseFence();
            if (closed.compareAndSet(false, true)) {
                if (cleanable != null) {
                    cleanable.clean();
                } else if (handle != null && !handle.equals(MemorySegment.NULL)) {
                    TBBNative.tbb_queuing_mutex_destroy(handle);
                }
            }
        }

        @Override public void lockInterruptibly() { lock(); }
        @Override public boolean tryLock(long time, TimeUnit unit) { return tryLock(); }
        @Override public Condition newCondition() { throw new UnsupportedOperationException(); }
    }

    // =========================================================================
    // 5. TBB Speculative Spin Mutex (Intel TSX Hardware Transactional Memory)
    // =========================================================================

    public static final class SpeculativeSpinMutex implements Lock, AutoCloseable {
        private final MemorySegment handle;
        private final AtomicBoolean closed = new AtomicBoolean(false);
        private final Cleaner.Cleanable cleanable;
        private final ThreadLocal<ArrayDeque<MemorySegment>> tokenStack = ThreadLocal.withInitial(ArrayDeque::new);

        public SpeculativeSpinMutex() {
            TbbLoader.ensureLoaded();
            this.handle = TbbLoader.isLoaded() ? TBBNative.tbb_speculative_spin_mutex_create() : MemorySegment.NULL;
            long addr = (this.handle != null && !this.handle.equals(MemorySegment.NULL)) ? this.handle.address() : 0L;
            this.cleanable = (addr != 0L) ? VulkanVramCleaner.getCleaner().register(this, new SpeculativeSpinMutexCleanupAction(addr)) : null;
        }

        @Override
        public void lock() {
            if (handle != null && !handle.equals(MemorySegment.NULL)) {
                MemorySegment token = TBBNative.tbb_speculative_spin_mutex_lock(handle);
                if (isLockAcquired(token)) {
                    tokenStack.get().push(token);
                }
            }
            VarHandle.acquireFence();
        }

        @Override
        public boolean tryLock() {
            if (handle != null && !handle.equals(MemorySegment.NULL)) {
                MemorySegment token = TBBNative.tbb_speculative_spin_mutex_try_lock(handle);
                if (isLockAcquired(token)) {
                    tokenStack.get().push(token);
                    VarHandle.acquireFence();
                    return true;
                }
                return false;
            }
            VarHandle.acquireFence();
            return true;
        }

        @Override
        public void unlock() {
            VarHandle.releaseFence();
            if (handle != null && !handle.equals(MemorySegment.NULL)) {
                ArrayDeque<MemorySegment> stack = tokenStack.get();
                if (!stack.isEmpty()) {
                    MemorySegment token = stack.pop();
                    if (isLockAcquired(token)) {
                        TBBNative.tbb_speculative_spin_mutex_unlock(token);
                    }
                }
            }
        }

        public ScopedLock acquire() {
            MemorySegment token = (handle != null && !handle.equals(MemorySegment.NULL))
                    ? TBBNative.tbb_speculative_spin_mutex_lock(handle)
                    : MemorySegment.NULL;
            VarHandle.acquireFence();
            return () -> {
                VarHandle.releaseFence();
                if (isLockAcquired(token)) {
                    TBBNative.tbb_speculative_spin_mutex_unlock(token);
                }
            };
        }

        @Override
        public void close() {
            VarHandle.releaseFence();
            if (closed.compareAndSet(false, true)) {
                if (cleanable != null) {
                    cleanable.clean();
                } else if (handle != null && !handle.equals(MemorySegment.NULL)) {
                    TBBNative.tbb_speculative_spin_mutex_destroy(handle);
                }
            }
        }

        @Override public void lockInterruptibly() { lock(); }
        @Override public boolean tryLock(long time, TimeUnit unit) { return tryLock(); }
        @Override public Condition newCondition() { throw new UnsupportedOperationException(); }
    }

    // =========================================================================
    // Static Cleanup Thunks for Cleaner
    // =========================================================================

    private record MutexCleanupAction(long handleAddr) implements Runnable {
        @Override public void run() {
            if (handleAddr != 0L) {
                try { TBBNative.tbb_mutex_destroy(MemorySegment.ofAddress(handleAddr)); } catch (Throwable ignored) {}
            }
        }
    }

    private record SpinMutexCleanupAction(long handleAddr) implements Runnable {
        @Override public void run() {
            if (handleAddr != 0L) {
                try { TBBNative.tbb_spin_mutex_destroy(MemorySegment.ofAddress(handleAddr)); } catch (Throwable ignored) {}
            }
        }
    }

    private record RwMutexCleanupAction(long handleAddr) implements Runnable {
        @Override public void run() {
            if (handleAddr != 0L) {
                try { TBBNative.tbb_rw_mutex_destroy(MemorySegment.ofAddress(handleAddr)); } catch (Throwable ignored) {}
            }
        }
    }

    private record QueuingMutexCleanupAction(long handleAddr) implements Runnable {
        @Override public void run() {
            if (handleAddr != 0L) {
                try { TBBNative.tbb_queuing_mutex_destroy(MemorySegment.ofAddress(handleAddr)); } catch (Throwable ignored) {}
            }
        }
    }

    private record SpeculativeSpinMutexCleanupAction(long handleAddr) implements Runnable {
        @Override public void run() {
            if (handleAddr != 0L) {
                try { TBBNative.tbb_speculative_spin_mutex_destroy(MemorySegment.ofAddress(handleAddr)); } catch (Throwable ignored) {}
            }
        }
    }
}
