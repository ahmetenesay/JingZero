package net.chiretallyn.jing_zero.threading;

import net.chiretallyn.jing_zero.memory.VulkanVramCleaner;
import net.chiretallyn.tbb.TBBNative;
import net.chiretallyn.tbb.TbbLoader;
import net.chiretallyn.tbb.callbacks.tbb_action_fn_t;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.lang.ref.Cleaner;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReferenceArray;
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

    // Zero-boxing lock-free task dispatch ring + overflow map (eliminates Long autoboxing on hot arena submissions)
    private static final int FAST_TASK_SLOTS = 4096;
    private static final int FAST_TASK_MASK = FAST_TASK_SLOTS - 1;
    private static final AtomicReferenceArray<Runnable> FAST_TASKS = new AtomicReferenceArray<>(FAST_TASK_SLOTS);
    private static final AtomicInteger FAST_TASK_CURSOR = new AtomicInteger(0);
    private static final AtomicLong OVERFLOW_TASK_ID_GEN = new AtomicLong(FAST_TASK_SLOTS + 1L);
    private static final ConcurrentHashMap<Long, Runnable> OVERFLOW_TASKS = new ConcurrentHashMap<>(128);

    // Leaf non-upcall C2 critical fast-path handles (Score 6/10)
    private static final Linker LINKER = Linker.nativeLinker();
    private static final Linker.Option CRITICAL = Linker.Option.critical(false);
    private static final MethodHandle MH_ARENA_IS_ACTIVE;
    private static final MethodHandle MH_ARENA_CURRENT_THREAD_INDEX;
    private static final MethodHandle MH_ARENA_MAX_CONCURRENCY;

    // Single permanent, zero-allocation C upcall stub shared across all arenas
    private static final MemorySegment ACTION_UPCALL_STUB;

    static {
        TbbLoader.ensureLoaded();
        if (TbbLoader.isLoaded()) {
            MH_ARENA_IS_ACTIVE = bindCriticalOrNull(
                    TBBNative.tbb_task_arena_is_active$address(),
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG));
            MH_ARENA_CURRENT_THREAD_INDEX = bindCriticalOrNull(
                    TBBNative.tbb_task_arena_current_thread_index$address(),
                    FunctionDescriptor.of(ValueLayout.JAVA_INT));
            MH_ARENA_MAX_CONCURRENCY = bindCriticalOrNull(
                    TBBNative.tbb_task_arena_max_concurrency$address(),
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG));

            ACTION_UPCALL_STUB = tbb_action_fn_t.allocate(userData -> {
                Runnable task = claimTask(userData.address());
                if (task != null) {
                    try {
                        task.run();
                    } catch (Throwable t) {
                        LOGGER.log(Level.SEVERE, "[TbbTaskArena] Unhandled exception in arena task", t);
                    }
                }
            }, Arena.global());
        } else {
            MH_ARENA_IS_ACTIVE = null;
            MH_ARENA_CURRENT_THREAD_INDEX = null;
            MH_ARENA_MAX_CONCURRENCY = null;
            ACTION_UPCALL_STUB = MemorySegment.NULL;
        }
    }

    private static MethodHandle bindCriticalOrNull(MemorySegment addr, FunctionDescriptor desc) {
        if (addr == null || addr.equals(MemorySegment.NULL) || addr.address() == 0L) return null;
        try {
            return LINKER.downcallHandle(addr, desc, CRITICAL);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static long registerTask(Runnable action) {
        int base = FAST_TASK_CURSOR.getAndIncrement();
        for (int probe = 0; probe < 16; probe++) {
            int idx = (base + probe) & FAST_TASK_MASK;
            if (FAST_TASKS.compareAndSet(idx, null, action)) {
                return (long) idx + 1L;
            }
        }
        long id = OVERFLOW_TASK_ID_GEN.getAndIncrement();
        OVERFLOW_TASKS.put(id, action);
        return id;
    }

    private static Runnable claimTask(long id) {
        if (id >= 1L && id <= FAST_TASK_SLOTS) {
            return FAST_TASKS.getAndSet((int) (id - 1L), null);
        }
        return OVERFLOW_TASKS.remove(id);
    }

    private static void cancelTaskIfUnclaimed(long id, Runnable expected) {
        if (id >= 1L && id <= FAST_TASK_SLOTS) {
            FAST_TASKS.compareAndSet((int) (id - 1L), expected, null);
        } else {
            OVERFLOW_TASKS.remove(id, expected);
        }
    }

    // Pre-configured hardware-aware system arenas (with OS-level Windows/Linux/macOS CPU Set + QoS observers!)
    // TBB task_arena priority (0=normal, 1=low, 2=high) controls intra-TBB task stealing order;
    // TbbObserver mirrors each arena onto OS-level preemption/QoS tiers ("hermit crab shell swapping").
    public static final TbbTaskArena RENDER_ARENA = createRenderArena();
    public static final TbbTaskArena AUDIO_ARENA = createAudioArena();
    public static final TbbTaskArena PHYSICS_ARENA = createPhysicsArena();
    public static final TbbTaskArena COMPUTE_ARENA = createComputeArena();
    public static final TbbTaskArena DISTANT_HORIZONS_ARENA = createDistantHorizonsArena();
    public static final TbbTaskArena IO_ARENA = createIoArena();
    public static final TbbTaskArena BACKGROUND_ARENA = createBackgroundArena();
    public static final TbbTaskArena LOW_POWER_ISLAND_ARENA = createLowPowerIslandArena();

    private final MemorySegment handle;
    private final int maxConcurrency;
    private final int configuredCoreType;
    private final CpuThreadScheduler.ThreadRole assignedRole;
    @SuppressWarnings("unused") // Strongly retained so GC never unregisters arena worker QoS/CPU-set observer
    private final TbbObserver roleObserver;
    private final AtomicBoolean closed = new AtomicBoolean(false);
    private final Cleaner.Cleanable cleanable;

    private TbbTaskArena(MemorySegment handle, int maxConcurrency) {
        this(handle, maxConcurrency, -1, null);
    }

    private TbbTaskArena(MemorySegment handle, int maxConcurrency, int configuredCoreType, CpuThreadScheduler.ThreadRole role) {
        this.handle = handle;
        this.maxConcurrency = maxConcurrency;
        this.configuredCoreType = configuredCoreType;
        this.assignedRole = role;
        long addr = (handle != null && !handle.equals(MemorySegment.NULL)) ? handle.address() : 0L;
        this.cleanable = (addr != 0L) ? VulkanVramCleaner.getCleaner().register(this, new ArenaCleanupAction(addr)) : null;

        TbbObserver obs = null;
        if (role != null && addr != 0L && TbbLoader.isLoaded()) {
            try {
                obs = new TbbObserver(
                        handle,
                        isWorker -> {
                            // Keep pooled TBB workers strictly out of MMCSS / TIME_CRITICAL and guard against
                            // global fallback observers clobbering arena-scoped roles:
                            // - external Render Thread callers entering RENDER_ARENA get full RENDER_GRAPHICS (+2 + MMCSS)
                            // - pooled TBB workers in RENDER_ARENA keep soft P-core CPU Sets + HighQoS at LOWEST (-2)
                            // - pooled TBB workers in COMPUTE_ARENA run full P+E compute cores + HighQoS at LOWEST (-2)
                            // - pooled TBB workers in all other arenas apply their exact role with isPooledWorker=true
                            //   (preventing MMCSS leaks in AUDIO_ARENA and irreversible Linux nice ratcheting in DH/BG/IO).
                            CpuThreadScheduler.enterArenaRole(role, isWorker);
                            if (isWorker) {
                                if (role == CpuThreadScheduler.ThreadRole.RENDER_GRAPHICS) {
                                    CpuThreadScheduler.applyTbbWorkerRoleYielding(role, CpuThreadScheduler.WIN_PRIO_LOWEST);
                                } else if (role == CpuThreadScheduler.ThreadRole.COMPUTE_PARALLEL) {
                                    CpuThreadScheduler.applyTbbWorkerMaxThroughputYieldingRole();
                                } else {
                                    CpuThreadScheduler.applyRoleToCurrentThread(role, /*isPooledWorker=*/true);
                                }
                            } else if (role == CpuThreadScheduler.ThreadRole.RENDER_GRAPHICS) {
                                CpuThreadScheduler.applyRoleToCurrentThread(role, /*isPooledWorker=*/false);
                            }
                        },
                        isWorker -> {
                            CpuThreadScheduler.exitArenaRole(isWorker);
                            // COMPUTE_PARALLEL is already HighQoS + LOWEST (-2) + full compute tile;
                            // skipping reset on exit avoids ping-ponging kernel syscalls when TBB workers
                            // rapidly re-enter COMPUTE_ARENA across chunk/mesh bursts!
                            if (isWorker && role != CpuThreadScheduler.ThreadRole.COMPUTE_PARALLEL) {
                                CpuThreadScheduler.resetCurrentThreadToNeutral();
                            }
                        }
                );
                obs.observe(true);
            } catch (Throwable t) {
                LOGGER.log(Level.FINE, "[TbbTaskArena] Arena role observer fallback for " + role, t);
            }
        }
        this.roleObserver = obs;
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
        return createExWithRole(numaId, maxConcurrency, coreType, maxThreadsPerCore, reservedSlots, priority, null);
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

    public static TbbTaskArena createExWithRole(int numaId, int maxConcurrency, int coreType, int maxThreadsPerCore,
                                                int reservedSlots, int priority, CpuThreadScheduler.ThreadRole role) {
        CpuThreadScheduler.disableProcessPowerThrottling();
        if (!TbbLoader.isLoaded()) {
            return new TbbTaskArena(MemorySegment.NULL,
                    maxConcurrency > 0 ? maxConcurrency : Runtime.getRuntime().availableProcessors(), coreType, role);
        }
        try {
            MemorySegment h = TBBNative.tbb_task_arena_create_ex(numaId, maxConcurrency, coreType, maxThreadsPerCore, reservedSlots, priority);
            if (h == null || h.equals(MemorySegment.NULL)) {
                return create(maxConcurrency);
            }
            TBBNative.tbb_task_arena_initialize(h);
            int concurrency = TBBNative.tbb_task_arena_max_concurrency(h);
            return new TbbTaskArena(h, concurrency, coreType, role);
        } catch (Throwable t) {
            LOGGER.log(Level.WARNING, "[TbbTaskArena] Failed creating arena with constraints", t);
            return create(maxConcurrency);
        }
    }

    private static volatile int preferredWorkStrategy = 0; // 0 = Soft OS Focus, 1 = tbbbind_2_5

    public static int getPreferredWorkStrategy() {
        return preferredWorkStrategy;
    }

    public static void setPreferredWorkStrategy(int strategyMode) {
        preferredWorkStrategy = (strategyMode == 1) ? 1 : 0;
        CpuThreadScheduler.setPreferTbbBindMode(preferredWorkStrategy == 1);
    }

    /**
     * Selects the {@code core_type} argument for {@code tbb_task_arena_create_ex}:
     * <ul>
     *   <li><b>Soft OS Focus (strategyMode=0):</b> Returns {@code -1} when OS soft hinting is
     *       available so oneTBB keeps full P+E work-stealing, falling back to {@code tbbbind_2_5}
     *       when OS soft hinting is unavailable.</li>
     *   <li><b>{@code tbbbind_2_5} (strategyMode=1):</b> Uses {@code candidateCoreTypeId} directly
     *       whenever {@code tbbbind_2_5} is active.</li>
     * </ul>
     */
    public static int selectCoreTypeForStrategy(
            int strategyMode, boolean softOsHintAvailable, boolean tbbBindActive, int candidateCoreTypeId) {
        if (strategyMode == 1) {
            return (tbbBindActive && candidateCoreTypeId >= 0) ? candidateCoreTypeId : -1;
        }
        if (softOsHintAvailable) {
            return -1;
        }
        return (tbbBindActive && candidateCoreTypeId >= 0) ? candidateCoreTypeId : -1;
    }

    /**
     * Selects the {@code core_type} argument for {@code tbb_task_arena_create_ex} (Soft OS Focus primary).
     */
    public static int selectCoreTypeForHint(boolean softOsHintAvailable, boolean tbbBindActive, int candidateCoreTypeId) {
        return selectCoreTypeForStrategy(0, softOsHintAvailable, tbbBindActive, candidateCoreTypeId);
    }

    private static int resolveCoreTypeWithTbbBindFallback(int candidateCoreTypeId) {
        int mode = preferredWorkStrategy;
        return selectCoreTypeForStrategy(
                mode,
                CpuThreadScheduler.isSoftCoreFocusHintingAvailable(),
                CpuArchitecture.isTbbBindActive(),
                candidateCoreTypeId);
    }

    private static TbbTaskArena createRenderArena() {
        int threadsPerCore = 1;
        int concurrency = Math.max(2, Math.min(6, CpuArchitecture.getOptimalRenderTileConcurrency()));
        int numaPin = (CpuArchitecture.isDualTileBllc() || CpuArchitecture.isAsymmetricBllc() || CpuArchitecture.isDualCcdX3d())
                ? 0 : -1;
        // Primary: coreType = -1 + soft Windows CPU Sets (Render P-Core focus, E-core spill on IRQ stalls).
        // Fallback: tbbbind_2_5 P-Core type when soft OS hinting is unavailable.
        int coreType = resolveCoreTypeWithTbbBindFallback(CpuArchitecture.getPCoreTypeId());

        return createExWithRole(numaPin, concurrency, coreType, threadsPerCore, 1, 2,
                CpuThreadScheduler.ThreadRole.RENDER_GRAPHICS);
    }

    /**
     * Dedicated real-time Audio &amp; Embree 4 CPU Acoustic Ray Tracing Arena.
     * <p>
     * Uses TBB priority {@code 0} (Normal, strictly below {@link #RENDER_ARENA}'s High={@code 2}) and
     * intentionally leaves TBB's {@code tbbbind_2_5} {@code core_type = -1} (unconstrained) while the
     * OS observer applies soft Windows {@code SetThreadSelectedCpuSets(P-Core Primary)} at OS priority
     * {@code NORMAL (0)}. This allows audio/Embree to execute on idle P-cores without ever hard-locking
     * P-cores or preempting GPU feeding, spilling cleanly onto E-cores under heavy render load.
     */
    private static TbbTaskArena createAudioArena() {
        int concurrency = 2;
        int numaPin = (CpuArchitecture.isDualTileBllc() || CpuArchitecture.isAsymmetricBllc() || CpuArchitecture.isDualCcdX3d())
                ? 0 : -1;

        // coreType = -1 at tbbbind_2_5 level (no hard P-core lock!), Priority 0 = Normal (< RENDER_ARENA High=2),
        // soft P-core preference + free E-core spill handled by CpuThreadScheduler.ThreadRole.AUDIO_REALTIME
        return createExWithRole(numaPin, concurrency, -1, 1, 0, 0,
                CpuThreadScheduler.ThreadRole.AUDIO_REALTIME);
    }

    /**
     * Dedicated Physics Arena (BEPUphysics v2 &amp; OpenVKL volumetrics):
     * TBB priority {@code 0} (Normal), OS {@code PHYSICS_SIMULATION} (HighQoS, BELOW_NORMAL/-1 on Windows,
     * nice 0 on Linux, USER_INITIATED rel -4 on macOS) — cleanly above heavy batch compute &amp; DH,
     * cleanly below Render, Audio, and Server Tick.
     */
    private static TbbTaskArena createPhysicsArena() {
        CpuArchitecture.Type type = CpuArchitecture.getArchitectureType();
        int threadsPerCore = type.hasSmt() ? 2 : 1;
        int concurrency = Math.max(1, CpuArchitecture.getLogicalCores());
        return createExWithRole(-1, concurrency, -1, threadsPerCore, 0, 0,
                CpuThreadScheduler.ThreadRole.PHYSICS_SIMULATION);
    }

    private static TbbTaskArena createComputeArena() {
        CpuArchitecture.Type type = CpuArchitecture.getArchitectureType();
        int threadsPerCore = type.hasSmt() ? 2 : 1;
        // Scale dynamically to ALL logical cores (respecting HT/SMT vs non-HT topology automatically;
        // individual subsystem ceilings are controlled live via JZWorkStrategyConfig sliders).
        int concurrency = Math.max(1, CpuArchitecture.getLogicalCores());

        // Priority 0 = Normal, spans P + E compute-tile cores with HighQoS (never throttled to E-cores only!)
        return createExWithRole(-1, concurrency, -1, threadsPerCore, 0, 0,
                CpuThreadScheduler.ThreadRole.COMPUTE_PARALLEL);
    }

    /**
     * Dedicated Distant Horizons LOD generation &amp; meshing Arena:
     * TBB priority {@code 1} (Low — yields intra-TBB scheduling to Render/Audio/Physics/Compute),
     * OS {@code DISTANT_HORIZONS} (HighQoS + LOWEST/-2 + soft E-core bias on hybrid CPUs, nice +8 on Linux,
     * QOS_CLASS_UTILITY rel -2 on macOS) so DH harvests every idle CPU gap without stalling foreground work.
     */
    private static TbbTaskArena createDistantHorizonsArena() {
        int concurrency = CpuArchitecture.getECoreCount() > 0
                ? Math.max(2, CpuArchitecture.getECoreCount())
                : Math.max(2, Math.max(1, CpuArchitecture.getLogicalCores() - 2));
        int coreType = resolveCoreTypeWithTbbBindFallback(CpuArchitecture.getECoreTypeId());
        return createExWithRole(-1, concurrency, coreType, 1, 0, 1,
                CpuThreadScheduler.ThreadRole.DISTANT_HORIZONS);
    }

    private static TbbTaskArena createIoArena() {
        int preferredCore = CpuArchitecture.hasLpeIsland()
                ? CpuArchitecture.getLpeCoreTypeId()
                : CpuArchitecture.getECoreTypeId();
        int concurrency = 2;
        // Primary: coreType = -1 + soft OS CPU Sets; Fallback: tbbbind_2_5 LP-E/E-Core constraint
        int coreType = resolveCoreTypeWithTbbBindFallback(preferredCore);
        return createExWithRole(-1, concurrency, coreType, 1, 0, 0,
                CpuThreadScheduler.ThreadRole.IO_LOW_POWER);
    }

    private static TbbTaskArena createBackgroundArena() {
        int concurrency = CpuArchitecture.getECoreCount() > 0
                ? Math.max(2, Math.min(4, CpuArchitecture.getECoreCount()))
                : Math.max(2, Math.min(4, CpuArchitecture.getLogicalCores() / 3));
        // Primary: coreType = -1 + soft OS CPU Sets; Fallback: tbbbind_2_5 E-Core constraint
        int coreType = resolveCoreTypeWithTbbBindFallback(CpuArchitecture.getECoreTypeId());
        return createExWithRole(-1, concurrency, coreType, 1, 0, 1,
                CpuThreadScheduler.ThreadRole.BACKGROUND_WORKER);
    }

    /**
     * Dedicated 3rd-Core-Type Arena softly targeting Intel Nova Lake / Arrow Lake-H / Meteor Lake
     * <b>LP-E (Low-Power Efficient) SoC Island cores</b> (or E-Cores on 2-tier Hybrid),
     * leaving {@code coreType = -1} when OS soft hinting is active and falling back to
     * {@code tbbbind_2_5} {@code core_type} when OS soft hinting is unavailable.
     */
    private static TbbTaskArena createLowPowerIslandArena() {
        int preferredCore = CpuArchitecture.hasLpeIsland()
                ? CpuArchitecture.getLpeCoreTypeId()
                : CpuArchitecture.getECoreTypeId();
        int concurrency = CpuArchitecture.getLpeCoreCount() > 0
                ? Math.max(1, Math.min(2, CpuArchitecture.getLpeCoreCount()))
                : Math.max(1, Math.min(2, CpuArchitecture.getLogicalCores() / 4));
        int coreType = resolveCoreTypeWithTbbBindFallback(preferredCore);
        return createExWithRole(-1, concurrency, coreType, 1, 0, 1,
                CpuThreadScheduler.ThreadRole.IO_LOW_POWER);
    }

    /**
     * Returns {@code true} when soft OS core-focus hinting ({@code SetThreadSelectedCpuSets} / QoS)
     * is active, allowing TBB to keep full P+E work-stealing ({@code coreType = -1}).
     */
    public static boolean isSoftCoreFocusHintingEnabled() {
        return CpuThreadScheduler.isSoftCoreFocusHintingAvailable();
    }

    /**
     * Returns {@code true} when {@code tbbbind_2_5} {@code core_type} binding is active as a fallback
     * because the OS lacks soft core-focus hinting support or was explicitly selected.
     */
    public static boolean isTbbBindFallbackActive() {
        return (!CpuThreadScheduler.isSoftCoreFocusHintingAvailable() || preferredWorkStrategy == 1)
                && CpuArchitecture.isTbbBindActive();
    }

    public int getConfiguredCoreType() {
        return configuredCoreType;
    }

    public CpuThreadScheduler.ThreadRole getAssignedRole() {
        return assignedRole;
    }

    public MemorySegment handle() {
        return handle;
    }

    public int getMaxConcurrency() {
        return maxConcurrency;
    }

    public static int currentThreadIndex() {
        if (!TbbLoader.isLoaded()) {
            return 0;
        }
        if (MH_ARENA_CURRENT_THREAD_INDEX != null) {
            try {
                return (int) MH_ARENA_CURRENT_THREAD_INDEX.invokeExact();
            } catch (Throwable ignored) {
            }
        }
        try {
            return TBBNative.tbb_task_arena_current_thread_index();
        } catch (Throwable t) {
            return 0;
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

        long id = registerTask(action);
        try {
            TBBNative.tbb_this_task_arena_isolate(ACTION_UPCALL_STUB, MemorySegment.ofAddress(id));
        } finally {
            cancelTaskIfUnclaimed(id, action);
        }
    }

    public boolean isActive() {
        if (handle == null || handle.equals(MemorySegment.NULL) || closed.get()) {
            return false;
        }
        if (MH_ARENA_IS_ACTIVE != null) {
            try {
                return ((int) MH_ARENA_IS_ACTIVE.invokeExact(handle.address())) != 0;
            } catch (Throwable ignored) {
            }
        }
        return TBBNative.tbb_task_arena_is_active(handle) != 0;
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
     * Executes the given task synchronously inside this task arena.
     */
    public void execute(Runnable action) {
        if (action == null) return;
        if (handle == null || handle.equals(MemorySegment.NULL) || closed.get()) {
            action.run();
            return;
        }

        long id = registerTask(action);
        try {
            TBBNative.tbb_task_arena_execute(handle, ACTION_UPCALL_STUB, MemorySegment.ofAddress(id));
        } finally {
            cancelTaskIfUnclaimed(id, action);
        }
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

        long id = registerTask(action);
        try {
            TBBNative.tbb_task_arena_enqueue(handle, ACTION_UPCALL_STUB, MemorySegment.ofAddress(id));
        } catch (Throwable t) {
            cancelTaskIfUnclaimed(id, action);
            throw t;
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
