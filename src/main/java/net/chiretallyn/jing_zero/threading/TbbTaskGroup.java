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
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Intel oneTBB Task Group & Structured Concurrency Engine.
 * <p>
 * Supports asynchronous task spawning via {@link #run(Runnable)}, blocking synchronization via
 * {@link #waitCompletion()}, joint spawn-and-wait via {@link #runAndWait(Runnable)}, and tree-wide
 * cancellation via {@link #cancel()}.
 */
public final class TbbTaskGroup implements AutoCloseable {

    private static final Logger LOGGER = Logger.getLogger(TbbTaskGroup.class.getName());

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
                        LOGGER.log(Level.SEVERE, "[TbbTaskGroup] Unhandled exception in task group", t);
                    }
                }
            }, Arena.ofAuto());
        } else {
            ACTION_UPCALL_STUB = MemorySegment.NULL;
        }
    }

    private final MemorySegment groupHandle;
    private final MemorySegment contextHandle;
    private final AtomicBoolean closed = new AtomicBoolean(false);
    private final Cleaner.Cleanable cleanable;

    public TbbTaskGroup() {
        this(false);
    }

    public TbbTaskGroup(boolean isolatedContext) {
        if (!TbbLoader.isLoaded()) {
            this.groupHandle = MemorySegment.NULL;
            this.contextHandle = MemorySegment.NULL;
            this.cleanable = null;
            return;
        }

        MemorySegment ctx = MemorySegment.NULL;
        MemorySegment grp = MemorySegment.NULL;
        try {
            if (isolatedContext) {
                ctx = TBBNative.tbb_task_group_context_create(0);
                grp = TBBNative.tbb_task_group_create_with_context(ctx);
            } else {
                grp = TBBNative.tbb_task_group_create();
            }
        } catch (Throwable t) {
            LOGGER.log(Level.WARNING, "[TbbTaskGroup] Failed creating native task group", t);
        }
        this.contextHandle = ctx;
        this.groupHandle = grp;

        long gAddr = (grp != null && !grp.equals(MemorySegment.NULL)) ? grp.address() : 0L;
        long cAddr = (ctx != null && !ctx.equals(MemorySegment.NULL)) ? ctx.address() : 0L;
        this.cleanable = (gAddr != 0L || cAddr != 0L)
                ? VulkanVramCleaner.getCleaner().register(this, new TaskGroupCleanupAction(gAddr, cAddr))
                : null;
    }

    /**
     * Spawns an asynchronous task to run concurrently within this task group.
     */
    public void run(Runnable action) {
        if (action == null) return;
        if (groupHandle == null || groupHandle.equals(MemorySegment.NULL) || closed.get()) {
            action.run();
            return;
        }

        long id = TASK_ID_GEN.getAndIncrement();
        TASK_REGISTRY.put(id, action);
        try {
            TBBNative.tbb_task_group_run(groupHandle, ACTION_UPCALL_STUB, MemorySegment.ofAddress(id));
        } catch (Throwable t) {
            TASK_REGISTRY.remove(id);
            throw t;
        }
    }

    /**
     * Runs the given task while participating in work stealing, and waits for all tasks in this
     * group to complete.
     */
    public void runAndWait(Runnable action) {
        if (action == null) {
            waitCompletion();
            return;
        }
        if (groupHandle == null || groupHandle.equals(MemorySegment.NULL) || closed.get()) {
            action.run();
            return;
        }

        long id = TASK_ID_GEN.getAndIncrement();
        TASK_REGISTRY.put(id, action);
        try {
            TBBNative.tbb_task_group_run_and_wait(groupHandle, ACTION_UPCALL_STUB, MemorySegment.ofAddress(id));
        } finally {
            TASK_REGISTRY.remove(id);
        }
    }

    /**
     * Waits for all tasks in this group to complete.
     */
    public void waitCompletion() {
        if (groupHandle == null || groupHandle.equals(MemorySegment.NULL) || closed.get()) {
            return;
        }
        try {
            TBBNative.tbb_task_group_wait(groupHandle);
        } catch (Throwable t) {
            LOGGER.log(Level.WARNING, "[TbbTaskGroup] Error waiting for group completion", t);
        }
    }

    /**
     * Cancels all remaining tasks in this task group and its associated context.
     */
    public void cancel() {
        if (groupHandle != null && !groupHandle.equals(MemorySegment.NULL) && !closed.get()) {
            try {
                TBBNative.tbb_task_group_cancel(groupHandle);
                if (contextHandle != null && !contextHandle.equals(MemorySegment.NULL)) {
                    TBBNative.tbb_task_group_context_cancel(contextHandle);
                }
            } catch (Throwable t) {
                LOGGER.log(Level.FINE, "[TbbTaskGroup] Error cancelling group", t);
            }
        }
    }

    /**
     * Checks if the current task group is in the process of cancellation.
     */
    public static boolean isCurrentTaskGroupCanceling() {
        if (!TbbLoader.isLoaded()) return false;
        try {
            return TBBNative.tbb_is_current_task_group_canceling() != 0;
        } catch (Throwable t) {
            return false;
        }
    }

    @Override
    public void close() {
        if (closed.compareAndSet(false, true)) {
            if (cleanable != null) {
                cleanable.clean();
            } else {
                if (groupHandle != null && !groupHandle.equals(MemorySegment.NULL)) {
                    try {
                        TBBNative.tbb_task_group_wait(groupHandle);
                        TBBNative.tbb_task_group_destroy(groupHandle);
                    } catch (Throwable t) {
                        LOGGER.log(Level.FINE, "[TbbTaskGroup] Error closing task group", t);
                    }
                }
                if (contextHandle != null && !contextHandle.equals(MemorySegment.NULL)) {
                    try {
                        TBBNative.tbb_task_group_context_destroy(contextHandle);
                    } catch (Throwable t) {
                        LOGGER.log(Level.FINE, "[TbbTaskGroup] Error closing context", t);
                    }
                }
            }
        }
    }

    private record TaskGroupCleanupAction(long groupAddr, long contextAddr) implements Runnable {
        @Override
        public void run() {
            if (groupAddr != 0L) {
                try {
                    MemorySegment g = MemorySegment.ofAddress(groupAddr);
                    TBBNative.tbb_task_group_wait(g);
                    TBBNative.tbb_task_group_destroy(g);
                } catch (Throwable ignored) {}
            }
            if (contextAddr != 0L) {
                try {
                    MemorySegment c = MemorySegment.ofAddress(contextAddr);
                    TBBNative.tbb_task_group_context_destroy(c);
                } catch (Throwable ignored) {}
            }
        }
    }
}
