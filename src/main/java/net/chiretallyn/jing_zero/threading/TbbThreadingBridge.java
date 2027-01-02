package net.chiretallyn.jing_zero.threading;

import com.google.common.util.concurrent.ListeningExecutorService;
import com.google.common.util.concurrent.MoreExecutors;
import net.chiretallyn.tbb.TbbLoader;

import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * JingZero Central Threading Bridge.
 * <p>
 * Unifies Intel oneTBB work-stealing concurrency across:
 * <ul>
 *   <li><b>Mojang Blaze3D & Minecraft Core:</b> {@code Util.backgroundExecutor()} and {@code Util.ioPool()}</li>
 *   <li><b>Google Guava:</b> {@link ListeningExecutorService} decorators backed by {@link TbbTaskArena}</li>
 *   <li><b>Java Concurrency:</b> {@link ExecutorService} replacements for {@code ForkJoinPool.commonPool()}</li>
 *   <li><b>Topology Tuning:</b> Core-type prioritization (P-Core vs E-Core, AMD 3D V-Cache CCDs)</li>
 * </ul>
 */
public final class TbbThreadingBridge {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-TbbBridge");

    private static volatile boolean initialized = false;
    private static volatile boolean nativeInitialized = false;

    private static TbbGlobalControl globalControl;
    private static TbbObserver schedulerObserver;

	// === JVMTI Agent Native Methods ===
	// These methods call directly into JZNativeJVMManipulator C++ agent.
	// The agent is loaded via -agentlib:jz_jvm_manipulator at JVM startup.

	private static native void initNativeTBB();
	private static native void syncTBBAtSafepoint();
	private static native void setThreadPriority(long threadId, int priority);

    private static ListeningExecutorService guavaBackgroundExecutor;
    private static ListeningExecutorService guavaIoExecutor;
    private static ListeningExecutorService guavaComputeExecutor;
    private static ListeningExecutorService guavaPhysicsExecutor;
    private static ListeningExecutorService guavaDistantHorizonsExecutor;
    private static ListeningExecutorService guavaRenderExecutor;
    private static ListeningExecutorService guavaAudioExecutor;
    private static ListeningExecutorService guavaLowPowerExecutor;

    private TbbThreadingBridge() {}

    /**
     * Initializes the TBB Threading Subsystem.
     */
    public static synchronized void init() {
        if (initialized) return;

        TbbLoader.ensureLoaded();
        // Disable Windows 11 Process EcoQoS so JVM/Vulkan/Audio/TBB are NEVER trapped on E-cores!
        CpuThreadScheduler.disableProcessPowerThrottling();

        // 0. Initialize JVMTI native TBB agent (if available)
        // TBB automatically detects CPU topology — no manual core count needed.
        try {
            initNativeTBB();
            nativeInitialized = true;
            LOGGER.info("[TbbThreadingBridge] JVMTI Native Agent initialized | TBB auto-detects CPU topology");
        } catch (UnsatisfiedLinkError e) {
            LOGGER.debug("[TbbThreadingBridge] JVMTI native agent not loaded — running without -agentlib:jz_jvm_manipulator");
            nativeInitialized = false;
        }

        // 1. Establish global thread bounds dynamically from ALL logical cores (respecting HT/SMT vs non-HT
        //    topology automatically; users can lower per-task or global ceilings live in Work Strategy UI).
        int logicalCores = CpuArchitecture.getLogicalCores();
        int maxParallel = Math.max(1, logicalCores);
        globalControl = TbbGlobalControl.setMaxParallelism(maxParallel);

        // 2. Install TaskSchedulerObserver to name workers once (skip redundant FFM/JNI calls on arena re-entry!)
        try {
            schedulerObserver = new TbbObserver(
                    isWorker -> {
                        if (isWorker) {
                            Thread t = Thread.currentThread();
                            String curName = t.getName();
                            if (curName == null || !curName.startsWith("JingZero-TbbWorker-")) {
                                String workerName = "JingZero-TbbWorker-" + t.threadId();
                                t.setName(workerName);
                                net.chiretallyn.jing_zero.profiler.JzProfilerManager.getInstance().nameCurrentThread(workerName);
                            }
                        }
                    },
                    null
            );
            schedulerObserver.observe(true);
        } catch (Throwable t) {
            LOGGER.debug("[TbbThreadingBridge] Observer registration fallback: {}", t.getMessage());
        }

        // 3. Construct Guava ListeningExecutorService decorators around our TBB executors
        guavaBackgroundExecutor = MoreExecutors.listeningDecorator(TbbExecutor.BACKGROUND);
        guavaIoExecutor = MoreExecutors.listeningDecorator(TbbExecutor.IO);
        guavaComputeExecutor = MoreExecutors.listeningDecorator(TbbExecutor.COMPUTE);
        guavaPhysicsExecutor = MoreExecutors.listeningDecorator(TbbExecutor.PHYSICS);
        guavaDistantHorizonsExecutor = MoreExecutors.listeningDecorator(TbbExecutor.DISTANT_HORIZONS);
        guavaRenderExecutor = MoreExecutors.listeningDecorator(TbbExecutor.RENDER);
        guavaAudioExecutor = MoreExecutors.listeningDecorator(TbbExecutor.AUDIO);
        guavaLowPowerExecutor = MoreExecutors.listeningDecorator(TbbExecutor.LOW_POWER);

        initialized = true;
        net.chiretallyn.jing_zero.server.tick.TbbServerTickCoordinator.getInstance().init();

        LOGGER.info(
                "[TbbThreadingBridge] Intel oneTBB Threading Engine Online | Arch={} (P={}, E={}, LP-E={}) | " +
                "L3={}MB (bLLC={}, X3D={}, Tiles={}) | SIMD={} (align={}B, lanes={}, APX={}) | " +
                        "TbbBind={} (Ver={}, iface={}) | MaxParallelism={} | Arenas: [Render={}, Audio={}, Physics={}, Compute={}, DH={}, IO={}, BG={}, LowPower={}]",
                CpuArchitecture.getArchitectureType().name(),
                CpuArchitecture.getPCoreCount(),
                CpuArchitecture.getECoreCount(),
                CpuArchitecture.getLpeCoreCount(),
                CpuArchitecture.getTotalL3CacheBytes() / (1024L * 1024L),
                CpuArchitecture.hasBllc(),
                CpuArchitecture.isX3d(),
                CpuArchitecture.getComputeTileCount(),
                CpuArchitecture.getSimdTier().displayName(),
                CpuArchitecture.getPreferredSimdAlignment(),
                CpuArchitecture.getPreferredVectorLanesFloat(),
                CpuArchitecture.supportsApx(),
                CpuArchitecture.isTbbBindActive() ? "ACTIVE" : "FALLBACK",
                CpuArchitecture.getTbbRuntimeVersion(),
                CpuArchitecture.getTbbRuntimeInterfaceVersion(),
                maxParallel,
                TbbTaskArena.RENDER_ARENA.getMaxConcurrency(),
                TbbTaskArena.AUDIO_ARENA.getMaxConcurrency(),
                TbbTaskArena.PHYSICS_ARENA.getMaxConcurrency(),
                TbbTaskArena.COMPUTE_ARENA.getMaxConcurrency(),
                TbbTaskArena.DISTANT_HORIZONS_ARENA.getMaxConcurrency(),
                TbbTaskArena.IO_ARENA.getMaxConcurrency(),
                TbbTaskArena.BACKGROUND_ARENA.getMaxConcurrency(),
                TbbTaskArena.LOW_POWER_ISLAND_ARENA.getMaxConcurrency()
        );
    }

    public static boolean isInitialized() {
        return initialized;
    }

    /**
     * Dynamically updates the JVM-wide Intel oneTBB {@code max_allowed_parallelism} ceiling
     * (clamped to {@code 1..CpuArchitecture.getLogicalCores()}). Safe to call live from Work Strategy UI.
     */
    public static synchronized void applyGlobalMaxParallelism(int requestedThreads) {
        int logical = Math.max(1, CpuArchitecture.getLogicalCores());
        int clamped = (requestedThreads <= 0) ? logical : Math.max(1, Math.min(logical, requestedThreads));
        if (!initialized) {
            return;
        }
        try {
            TbbGlobalControl prev = globalControl;
            globalControl = TbbGlobalControl.setMaxParallelism(clamped);
            if (prev != null) {
                prev.close();
            }
            LOGGER.info("[TbbThreadingBridge] Updated global TBB max parallelism to {}/{} logical cores.", clamped, logical);
        } catch (Throwable t) {
            LOGGER.warn("[TbbThreadingBridge] Failed updating global TBB parallelism: {}", t.getMessage());
        }
    }

    /**
     * Returns true if the JVMTI native agent is loaded and active.
     */
    public static boolean isNativeAgentActive() {
        return nativeInitialized;
    }

    /**
     * Syncs TBB task arenas at JVM safepoint (called during GC events).
     */
    public static void syncAtSafepoint() {
        if (nativeInitialized) {
            syncTBBAtSafepoint();
        }
    }

    /**
     * Sets the OS thread priority for a specific thread.
     */
    public static void setPriority(long threadId, int priority) {
        if (nativeInitialized) {
            setThreadPriority(threadId, priority);
        }
    }

    public static ExecutorService getBackgroundExecutor() {
        if (!initialized) init();
        return TbbExecutor.BACKGROUND;
    }

    public static ExecutorService getIoExecutor() {
        if (!initialized) init();
        return TbbExecutor.IO;
    }

    public static ExecutorService getComputeExecutor() {
        if (!initialized) init();
        return TbbExecutor.COMPUTE;
    }

    public static ExecutorService getPhysicsExecutor() {
        if (!initialized) init();
        return TbbExecutor.PHYSICS;
    }

    public static ExecutorService getDistantHorizonsExecutor() {
        if (!initialized) init();
        return TbbExecutor.DISTANT_HORIZONS;
    }

    public static ExecutorService getRenderExecutor() {
        if (!initialized) init();
        return TbbExecutor.RENDER;
    }

    public static ExecutorService getAudioExecutor() {
        if (!initialized) init();
        return TbbExecutor.AUDIO;
    }

    public static ExecutorService getLowPowerExecutor() {
        if (!initialized) init();
        return TbbExecutor.LOW_POWER;
    }

    public static ListeningExecutorService getGuavaBackgroundExecutor() {
        if (!initialized) init();
        return guavaBackgroundExecutor;
    }

    public static ListeningExecutorService getGuavaIoExecutor() {
        if (!initialized) init();
        return guavaIoExecutor;
    }

    public static ListeningExecutorService getGuavaComputeExecutor() {
        if (!initialized) init();
        return guavaComputeExecutor;
    }

    public static ListeningExecutorService getGuavaPhysicsExecutor() {
        if (!initialized) init();
        return guavaPhysicsExecutor;
    }

    public static ListeningExecutorService getGuavaDistantHorizonsExecutor() {
        if (!initialized) init();
        return guavaDistantHorizonsExecutor;
    }

    public static ListeningExecutorService getGuavaRenderExecutor() {
        if (!initialized) init();
        return guavaRenderExecutor;
    }

    public static ListeningExecutorService getGuavaAudioExecutor() {
        if (!initialized) init();
        return guavaAudioExecutor;
    }

    public static ListeningExecutorService getGuavaLowPowerExecutor() {
        if (!initialized) init();
        return guavaLowPowerExecutor;
    }

    /**
     * Executes the given task synchronously inside the prioritized Render Task Arena.
     */
    public static void executeOnRender(Runnable task) {
        if (!initialized) init();
        TbbTaskArena.RENDER_ARENA.execute(task);
    }

    /**
     * Enqueues the given task asynchronously into the Compute Task Arena.
     */
    public static void enqueueCompute(Runnable task) {
        if (!initialized) init();
        TbbTaskArena.COMPUTE_ARENA.enqueue(task);
    }

    /**
     * Enqueues a low-priority housekeeping/telemetry/I/O task onto the LP-E SoC Island Arena
     * (Intel Nova Lake 3rd core type), preserving compute-tile bLLC warmth.
     */
    public static void enqueueLowPower(Runnable task) {
        if (!initialized) init();
        TbbTaskArena.LOW_POWER_ISLAND_ARENA.enqueue(task);
    }
}
