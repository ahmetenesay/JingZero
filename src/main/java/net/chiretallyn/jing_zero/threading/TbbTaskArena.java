package net.chiretallyn.jing_zero.threading;

import net.chiretallyn.jing_zero.memory.VulkanVramCleaner;
import net.chiretallyn.tbb.TBBNative;
import net.chiretallyn.tbb.TbbLoader;
import net.chiretallyn.tbb.callbacks.tbb_action_fn_t;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.ref.Cleaner;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Intel oneTBB Task Arena Abstraction for Java 25 Panama FFM.
 * <p>
 * Controls concurrency bounds, priority, NUMA node placement, and CPU core-type
 * targeting (e.g. Performance P-Cores vs Efficient E-Cores, and AMD 3D V-Cache CCDs).
 * <p>
 * Predefined hardware-tuned system arenas:
 * <ul>
 *   <li>{@link #RENDER_ARENA}: Latency-critical; prioritized onto P-Cores (or 3D V-Cache CCD) with High priority</li>
 *   <li>{@link #COMPUTE_ARENA}: High-throughput; scales across all physical cores for chunk meshing, physics, SIMD</li>
 *   <li>{@link #IO_ARENA}: Asynchronous disk and network packet I/O without preempting render threads</li>
 *   <li>{@link #BACKGROUND_ARENA}: Low-priority background workers, preferentially assigned to E-Cores</li>
 * </ul>
 */
public final class TbbTaskArena implements AutoCloseable {

    private static final Logger LOGGER = Logger.getLogger(TbbTaskArena.class.getName());

    // Single permanent, zero-allocation C upcall stub shared across all arenas
    private static final MemorySegment ACTION_UPCALL_STUB;
    private static final AtomicLong TASK_ID_GEN = new AtomicLong(1);
    private static final ConcurrentHashMap<Long, Runnable> TASK_REGISTRY = new ConcurrentHashMap<>(1024);

    static {
        TbbLoader.ensureLoaded();
        if (TbbLoader.isLoaded()) {
            ACTION_UPCALL_STUB = tbb_action_fn_t.allocate(userData -> {
                long taskId = userData.address();
                Runnable task = TASK_REGISTRY.remove(taskId);
                if (task != null) {
                    try {
                        task.run();
                    } catch (Throwable t) {
                        LOGGER.log(Level.SEVERE, "[TbbTaskArena] Unhandled exception in arena task", t);
                    }
                }
            }, Arena.ofAuto());
        } else {
            ACTION_UPCALL_STUB = MemorySegment.NULL;
        }
    }

    // Pre-configured system arenas
    public static final TbbTaskArena RENDER_ARENA = createRenderArena();
    public static final TbbTaskArena COMPUTE_ARENA = createComputeArena();
    public static final TbbTaskArena IO_ARENA = createIoArena();
    public static final TbbTaskArena BACKGROUND_ARENA = createBackgroundArena();

    private final MemorySegment handle;
    private final int maxConcurrency;
    private final AtomicBoolean closed = new AtomicBoolean(false);
    private final Cleaner.Cleanable cleanable;

    private TbbTaskArena(MemorySegment handle, int maxConcurrency) {
        this.handle = handle;
        this.maxConcurrency = maxConcurrency;
        long addr = (handle != null && !handle.equals(MemorySegment.NULL)) ? handle.address() : 0L;
        this.cleanable = (addr != 0L) ? VulkanVramCleaner.getCleaner().register(this, new ArenaCleanupAction(addr)) : null;
    }

    public static TbbTaskArena create() {
        return create(-1);
    }

    public static TbbTaskArena create(int maxConcurrency) {
        if (!TbbLoader.isLoaded()) {
            return new TbbTaskArena(MemorySegment.NULL, maxConcurrency > 0 ? maxConcurrency : Runtime.getRuntime().availableProcessors());
        }
        try {
            MemorySegment h = TBBNative.tbb_task_arena_create(maxConcurrency > 0 ? maxConcurrency : -1, 1);
            if (h == null || h.equals(MemorySegment.NULL)) {
                return new TbbTaskArena(MemorySegment.NULL, Runtime.getRuntime().availableProcessors());
            }
            TBBNative.tbb_task_arena_initialize(h);
            int concurrency = TBBNative.tbb_task_arena_max_concurrency(h);
            return new TbbTaskArena(h, concurrency);
        } catch (Throwable t) {
            LOGGER.log(Level.WARNING, "[TbbTaskArena] Failed creating default arena", t);
            return new TbbTaskArena(MemorySegment.NULL, Runtime.getRuntime().availableProcessors());
        }
    }

    /**
     * Creates an advanced hardware-configured Task Arena.
     *
     * @param numaId NUMA node index (-1 for automatic)
     * @param maxConcurrency max concurrency (-1 for default)
     * @param coreType core type ID from {@link CpuArchitecture#getPCoreTypeId()} or {@link CpuArchitecture#getECoreTypeId()} (-1 for any)
     * @param maxThreadsPerCore 1 for non-SMT (or Arrow Lake Lion Cove/Skymont), 2 for SMT (-1 for default)
     * @param reservedSlots master thread reservation slots
     * @param priority 0 = normal, 1 = low, 2 = high
     */
    public static TbbTaskArena createEx(int numaId, int maxConcurrency, int coreType, int maxThreadsPerCore, int reservedSlots, int priority) {
        if (!TbbLoader.isLoaded()) {
            return new TbbTaskArena(MemorySegment.NULL, maxConcurrency > 0 ? maxConcurrency : Runtime.getRuntime().availableProcessors());
        }
        try {
            MemorySegment h = TBBNative.tbb_task_arena_create_ex(numaId, maxConcurrency, coreType, maxThreadsPerCore, reservedSlots, priority);
            if (h == null || h.equals(MemorySegment.NULL)) {
                return create(maxConcurrency);
            }
            TBBNative.tbb_task_arena_initialize(h);
            int concurrency = TBBNative.tbb_task_arena_max_concurrency(h);
            return new TbbTaskArena(h, concurrency);
        } catch (Throwable t) {
            LOGGER.log(Level.WARNING, "[TbbTaskArena] Failed creating arena with constraints", t);
            return create(maxConcurrency);
        }
    }

    private static TbbTaskArena createRenderArena() {
        CpuArchitecture.Type type = CpuArchitecture.getArchitectureType();
        int pCore = CpuArchitecture.getPCoreTypeId();
        int threadsPerCore = (type == CpuArchitecture.Type.HYBRID_NON_SMT || type == CpuArchitecture.Type.HOMOGENEOUS_NON_SMT) ? 1 : 2;
        int concurrency = Math.max(2, Math.min(CpuArchitecture.getPhysicalCores(), 8));

        // Priority 2 = High for game loop & render pacing
        return createEx(-1, concurrency, pCore >= 0 ? pCore : -1, threadsPerCore, 1, 2);
    }

    private static TbbTaskArena createComputeArena() {
        CpuArchitecture.Type type = CpuArchitecture.getArchitectureType();
        int threadsPerCore = (type == CpuArchitecture.Type.HYBRID_NON_SMT || type == CpuArchitecture.Type.HOMOGENEOUS_NON_SMT) ? 1 : 2;
        int concurrency = CpuArchitecture.getLogicalCores();

        // Priority 0 = Normal, spans all cores for parallel mesh generation and math
        return createEx(-1, concurrency, -1, threadsPerCore, 0, 0);
    }

    private static TbbTaskArena createIoArena() {
        int concurrency = Math.max(2, Math.min(4, CpuArchitecture.getLogicalCores() / 2));
        return createEx(-1, concurrency, -1, 1, 0, 0);
    }

    private static TbbTaskArena createBackgroundArena() {
        int eCore = CpuArchitecture.getECoreTypeId();
        int concurrency = Math.max(2, CpuArchitecture.getLogicalCores() / 2);

        // Priority 1 = Low, preferentially scheduled onto E-Cores
        return createEx(-1, concurrency, eCore >= 0 ? eCore : -1, 1, 0, 1);
    }

    public MemorySegment handle() {
        return handle;
    }

    public int getMaxConcurrency() {
        return maxConcurrency;
    }

    public boolean isActive() {
        if (handle == null || handle.equals(MemorySegment.NULL) || closed.get()) {
            return false;
        }
        return TBBNative.tbb_task_arena_is_active(handle) != 0;
    }

    public static int currentThreadIndex() {
        if (!TbbLoader.isLoaded()) {
            return 0;
        }
        try {
            return TBBNative.tbb_task_arena_current_thread_index();
        } catch (Throwable t) {
            return 0;
        }
    }

    /**
     * Executes the given task synchronously inside this task arena.
     */
    public void execute(Runnable action) {
        if (action == null) return;
        if (handle == null || handle.equals(MemorySegment.NULL) || closed.get()) {
            action.run();
            return;
        }

        long id = TASK_ID_GEN.getAndIncrement();
        TASK_REGISTRY.put(id, action);
        try {
            TBBNative.tbb_task_arena_execute(handle, ACTION_UPCALL_STUB, MemorySegment.ofAddress(id));
        } finally {
            TASK_REGISTRY.remove(id);
        }
    }

    /**
     * Executes the supplier synchronously inside this task arena and returns the computed result.
     */
    public <T> T execute(Supplier<T> supplier) {
        if (supplier == null) return null;
        if (handle == null || handle.equals(MemorySegment.NULL) || closed.get()) {
            return supplier.get();
        }

        final Object[] holder = new Object[1];
        final Throwable[] err = new Throwable[1];

        execute(() -> {
            try {
                holder[0] = supplier.get();
            } catch (Throwable t) {
                err[0] = t;
            }
        });

        if (err[0] != null) {
            if (err[0] instanceof RuntimeException re) throw re;
            if (err[0] instanceof Error e) throw e;
            throw new RuntimeException(err[0]);
        }
        @SuppressWarnings("unchecked")
        T result = (T) holder[0];
        return result;
    }

    /**
     * Enqueues the given task asynchronously for execution by worker threads within this task arena.
     */
    public void enqueue(Runnable action) {
        if (action == null) return;
        if (handle == null || handle.equals(MemorySegment.NULL) || closed.get()) {
            action.run();
            return;
        }

        long id = TASK_ID_GEN.getAndIncrement();
        TASK_REGISTRY.put(id, action);
        try {
            TBBNative.tbb_task_arena_enqueue(handle, ACTION_UPCALL_STUB, MemorySegment.ofAddress(id));
        } catch (Throwable t) {
            TASK_REGISTRY.remove(id);
            throw t;
        }
    }

    /**
     * Isolates execution of the given task, preventing the calling thread from participating in work
     * stealing of outer tasks.
     */
    public static void isolate(Runnable action) {
        if (action == null) return;
        if (!TbbLoader.isLoaded()) {
            action.run();
            return;
        }

        long id = TASK_ID_GEN.getAndIncrement();
        TASK_REGISTRY.put(id, action);
        try {
            TBBNative.tbb_this_task_arena_isolate(ACTION_UPCALL_STUB, MemorySegment.ofAddress(id));
        } finally {
            TASK_REGISTRY.remove(id);
        }
    }

    /**
     * Isolates execution of the given supplier, returning its result.
     */
    public static <T> T isolate(Supplier<T> supplier) {
        if (supplier == null) return null;
        if (!TbbLoader.isLoaded()) {
            return supplier.get();
        }

        final Object[] holder = new Object[1];
        final Throwable[] err = new Throwable[1];

        isolate(() -> {
            try {
                holder[0] = supplier.get();
            } catch (Throwable t) {
                err[0] = t;
            }
        });

        if (err[0] != null) {
            if (err[0] instanceof RuntimeException re) throw re;
            if (err[0] instanceof Error e) throw e;
            throw new RuntimeException(err[0]);
        }
        @SuppressWarnings("unchecked")
        T result = (T) holder[0];
        return result;
    }

    @Override
    public void close() {
        if (closed.compareAndSet(false, true)) {
            if (cleanable != null) {
                cleanable.clean();
            } else if (handle != null && !handle.equals(MemorySegment.NULL)) {
                try {
                    TBBNative.tbb_task_arena_terminate(handle);
                    TBBNative.tbb_task_arena_destroy(handle);
                } catch (Throwable t) {
                    LOGGER.log(Level.FINE, "[TbbTaskArena] Error closing task arena", t);
                }
            }
        }
    }

    private record ArenaCleanupAction(long handleAddr) implements Runnable {
        @Override
        public void run() {
            if (handleAddr != 0L) {
                try {
                    MemorySegment h = MemorySegment.ofAddress(handleAddr);
                    TBBNative.tbb_task_arena_terminate(h);
                    TBBNative.tbb_task_arena_destroy(h);
                } catch (Throwable ignored) {}
            }
        }
    }
}
