package net.chiretallyn.jing_zero.threading;

import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.Callable;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.RunnableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * High-Performance Java {@link java.util.concurrent.ExecutorService} backed directly by an
 * Intel oneTBB {@link TbbTaskArena}.
 * <p>
 * Bypasses JVM {@code ForkJoinPool} and OS thread pool queuing stalls, dispatching tasks directly
 * to native oneTBB work-stealing worker threads with hardware core-type affinity.
 */
public class TbbExecutor extends AbstractExecutorService {

    public static final TbbExecutor RENDER = new TbbExecutor(TbbTaskArena.RENDER_ARENA, "Tbb-Render");
    public static final TbbExecutor AUDIO = new TbbExecutor(TbbTaskArena.AUDIO_ARENA, "Tbb-Audio");
    public static final TbbExecutor PHYSICS = new TbbExecutor(TbbTaskArena.PHYSICS_ARENA, "Tbb-Physics");
    public static final TbbExecutor COMPUTE = new TbbExecutor(TbbTaskArena.COMPUTE_ARENA, "Tbb-Compute");
    public static final TbbExecutor DISTANT_HORIZONS = new TbbExecutor(TbbTaskArena.DISTANT_HORIZONS_ARENA, "Tbb-DistantHorizons");
    public static final TbbExecutor IO = new TbbExecutor(TbbTaskArena.IO_ARENA, "Tbb-IO");
    public static final TbbExecutor BACKGROUND = new TbbExecutor(TbbTaskArena.BACKGROUND_ARENA, "Tbb-Background");
    public static final TbbExecutor LOW_POWER = new TbbExecutor(TbbTaskArena.LOW_POWER_ISLAND_ARENA, "Tbb-LowPowerIsland");

    private final TbbTaskArena arena;
    private final String name;
    private final AtomicBoolean shutdown = new AtomicBoolean(false);

    public TbbExecutor(TbbTaskArena arena, String name) {
        this.arena = Objects.requireNonNull(arena, "arena cannot be null");
        this.name = name != null ? name : "TbbExecutor";
    }

    public TbbTaskArena getArena() {
        return arena;
    }

    public String getName() {
        return name;
    }

    @Override
    public void execute(Runnable command) {
        if (command == null) throw new NullPointerException("command cannot be null");
        if (shutdown.get()) {
            throw new IllegalStateException("Executor " + name + " is shut down");
        }
        arena.enqueue(command);
    }

    @Override
    protected <T> RunnableFuture<T> newTaskFor(Runnable runnable, T value) {
        return new FutureTask<>(runnable, value);
    }

    @Override
    protected <T> RunnableFuture<T> newTaskFor(Callable<T> callable) {
        return new FutureTask<>(callable);
    }

    @Override
    public void shutdown() {
        shutdown.set(true);
    }

    @Override
    public List<Runnable> shutdownNow() {
        shutdown.set(true);
        return Collections.emptyList();
    }

    @Override
    public boolean isShutdown() {
        return shutdown.get();
    }

    @Override
    public boolean isTerminated() {
        return shutdown.get();
    }

    @Override
    public boolean awaitTermination(long timeout, TimeUnit unit) {
        return true;
    }
}
