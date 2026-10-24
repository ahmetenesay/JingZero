package net.chiretallyn.jing_zero.threading;

import com.google.common.util.concurrent.ListeningExecutorService;
import com.google.common.util.concurrent.MoreExecutors;
import net.chiretallyn.tbb.TbbLoader;

import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.logging.Logger;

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

    private static final Logger LOGGER = Logger.getLogger(TbbThreadingBridge.class.getName());

    private static volatile boolean initialized = false;

    private static TbbGlobalControl globalControl;
    private static TbbObserver schedulerObserver;

    private static ListeningExecutorService guavaBackgroundExecutor;
    private static ListeningExecutorService guavaIoExecutor;
    private static ListeningExecutorService guavaComputeExecutor;
    private static ListeningExecutorService guavaRenderExecutor;

    private TbbThreadingBridge() {}

    /**
     * Initializes the TBB Threading Subsystem.
     */
    public static synchronized void init() {
        if (initialized) return;

        TbbLoader.ensureLoaded();

        // 1. Establish global thread bounds matching host CPU logical core count
        int logicalCores = CpuArchitecture.getLogicalCores();
        globalControl = TbbGlobalControl.setMaxParallelism(logicalCores);

        // 2. Install TaskSchedulerObserver to track thread entry/exit
        try {
            schedulerObserver = new TbbObserver(
                    isWorker -> {
                        if (isWorker) {
                            Thread.currentThread().setName("JingZero-TbbWorker-" + Thread.currentThread().threadId());
                        }
                    },
                    null
            );
            schedulerObserver.observe(true);
        } catch (Throwable t) {
            LOGGER.fine("[TbbThreadingBridge] Observer registration fallback: " + t.getMessage());
        }

        // 3. Construct Guava ListeningExecutorService decorators around our TBB executors
        guavaBackgroundExecutor = MoreExecutors.listeningDecorator(TbbExecutor.BACKGROUND);
        guavaIoExecutor = MoreExecutors.listeningDecorator(TbbExecutor.IO);
        guavaComputeExecutor = MoreExecutors.listeningDecorator(TbbExecutor.COMPUTE);
        guavaRenderExecutor = MoreExecutors.listeningDecorator(TbbExecutor.RENDER);

        initialized = true;

        LOGGER.info(String.format(
                "[TbbThreadingBridge] Intel oneTBB Threading Engine Online | Host Arch: %s | Max Parallelism: %d | Arenas: [Render=%d, Compute=%d, IO=%d, BG=%d]",
                CpuArchitecture.getArchitectureType().name(),
                logicalCores,
                TbbTaskArena.RENDER_ARENA.getMaxConcurrency(),
                TbbTaskArena.COMPUTE_ARENA.getMaxConcurrency(),
                TbbTaskArena.IO_ARENA.getMaxConcurrency(),
                TbbTaskArena.BACKGROUND_ARENA.getMaxConcurrency()
        ));
    }

    public static boolean isInitialized() {
        return initialized;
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

    public static ExecutorService getRenderExecutor() {
        if (!initialized) init();
        return TbbExecutor.RENDER;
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

    public static ListeningExecutorService getGuavaRenderExecutor() {
        if (!initialized) init();
        return guavaRenderExecutor;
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
}
