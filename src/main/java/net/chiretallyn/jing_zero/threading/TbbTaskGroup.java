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
            }, Arena.global());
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
     * Creates a deferred {@code tbb::task_handle} bound to this task group without scheduling it yet.
     * <p>
     * Submit the returned handle later via {@link #run(DeferredTaskHandle)}, or discard it safely via
     * {@link DeferredTaskHandle#close()} (which destroys the native handle and releases the Java action).
     */
    public DeferredTaskHandle defer(Runnable action) {
        if (action == null) {
            throw new NullPointerException("Deferred task action must not be null");
        }
        if (groupHandle == null || groupHandle.equals(MemorySegment.NULL) || closed.get()) {
            return new DeferredTaskHandle(MemorySegment.NULL, 0L, action);
        }

        long id = TASK_ID_GEN.getAndIncrement();
        TASK_REGISTRY.put(id, action);
        try {
            MemorySegment taskHandle = TBBNative.tbb_task_group_defer(
                    groupHandle, ACTION_UPCALL_STUB, MemorySegment.ofAddress(id));
            if (taskHandle == null || taskHandle.equals(MemorySegment.NULL)) {
                TASK_REGISTRY.remove(id);
                return new DeferredTaskHandle(MemorySegment.NULL, 0L, action);
            }
            return new DeferredTaskHandle(taskHandle, id, null);
        } catch (Throwable t) {
            TASK_REGISTRY.remove(id);
            throw t;
        }
    }

    /**
     * Consumes and schedules a previously deferred {@link DeferredTaskHandle} into this task group.
     * <p>
     * Native {@code tbb_task_group_run_handle} transfers ownership and frees the underlying C++ handle,
     * so calling {@link DeferredTaskHandle#close()} afterwards is a safe no-op with zero double-free risk.
     */
    public void run(DeferredTaskHandle handle) {
        if (handle == null) return;
        if (!handle.consumeForRun()) {
            throw new IllegalStateException("DeferredTaskHandle has already been run or closed");
        }
        if (handle.fallbackAction != null) {
            handle.fallbackAction.run();
            return;
        }
        if (groupHandle == null || groupHandle.equals(MemorySegment.NULL) || closed.get()) {
            // Group was closed after defer(): destroy native handle safely and run fallback if still registered
            Runnable pending = TASK_REGISTRY.remove(handle.taskId);
            if (handle.nativeHandle != null && !handle.nativeHandle.equals(MemorySegment.NULL)) {
                TBBNative.tbb_task_handle_destroy(handle.nativeHandle);
            }
            if (pending != null) {
                pending.run();
            }
            return;
        }
        TBBNative.tbb_task_group_run_handle(groupHandle, handle.nativeHandle);
    }

    /**
     * Owned handle to a deferred {@code tbb::task_handle} created by {@link #defer(Runnable)}.
     * <p>
     * Either pass it to {@link TbbTaskGroup#run(DeferredTaskHandle)} (which transfers ownership and
     * schedules execution) or {@link #close()} it to abandon and release native resources cleanly.
     */
    public static final class DeferredTaskHandle implements AutoCloseable {
        private final MemorySegment nativeHandle;
        private final long taskId;
        private final Runnable fallbackAction;
        private final AtomicBoolean consumedOrClosed = new AtomicBoolean(false);
        private final Cleaner.Cleanable cleanable;

        private DeferredTaskHandle(MemorySegment nativeHandle, long taskId, Runnable fallbackAction) {
            this.nativeHandle = nativeHandle;
            this.taskId = taskId;
            this.fallbackAction = fallbackAction;
            long addr = (nativeHandle != null && !nativeHandle.equals(MemorySegment.NULL)) ? nativeHandle.address() : 0L;
            this.cleanable = (addr != 0L)
                    ? VulkanVramCleaner.getCleaner().register(this, new TaskHandleCleanupAction(addr, taskId, consumedOrClosed))
                    : null;
        }

        private boolean consumeForRun() {
            if (consumedOrClosed.compareAndSet(false, true)) {
                if (cleanable != null) {
                    cleanable.clean();
                }
                return true;
            }
            return false;
        }

        public boolean isActive() {
            return !consumedOrClosed.get();
        }

        public boolean isNativeBacked() {
            return nativeHandle != null && !nativeHandle.equals(MemorySegment.NULL);
        }

        @Override
        public void close() {
            if (consumedOrClosed.compareAndSet(false, true)) {
                if (cleanable != null) {
                    cleanable.clean();
                }
                if (taskId != 0L) {
                    TASK_REGISTRY.remove(taskId);
                }
                if (nativeHandle != null && !nativeHandle.equals(MemorySegment.NULL)) {
                    try {
                        TBBNative.tbb_task_handle_destroy(nativeHandle);
                    } catch (Throwable t) {
                        LOGGER.log(Level.FINE, "[TbbTaskGroup] Error destroying deferred task handle", t);
                    }
                }
            }
        }
    }

    private record TaskHandleCleanupAction(long handleAddr, long taskId,
                                           AtomicBoolean consumedOrClosed) implements Runnable {
        @Override
        public void run() {
            if (consumedOrClosed.compareAndSet(false, true)) {
                if (taskId != 0L) {
                    TASK_REGISTRY.remove(taskId);
                }
                if (handleAddr != 0L) {
                    try {
                        TBBNative.tbb_task_handle_destroy(MemorySegment.ofAddress(handleAddr));
                    } catch (Throwable ignored) {
                    }
                }
            }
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
