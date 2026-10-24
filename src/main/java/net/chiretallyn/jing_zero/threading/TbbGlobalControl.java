package net.chiretallyn.jing_zero.threading;

import net.chiretallyn.jing_zero.memory.VulkanVramCleaner;
import net.chiretallyn.tbb.TBBNative;
import net.chiretallyn.tbb.TbbLoader;

import java.lang.foreign.MemorySegment;
import java.lang.ref.Cleaner;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Intel oneTBB Global Control Manager.
 * <p>
 * Controls JVM-wide parallelism bounds and stack sizes for TBB worker threads.
 */
public final class TbbGlobalControl implements AutoCloseable {

    private static final Logger LOGGER = Logger.getLogger(TbbGlobalControl.class.getName());

    public static final int MAX_ALLOWED_PARALLELISM = 0;
    public static final int THREAD_STACK_SIZE = 1;

    private final MemorySegment handle;
    private final AtomicBoolean closed = new AtomicBoolean(false);
    private final Cleaner.Cleanable cleanable;

    public TbbGlobalControl(int parameter, long value) {
        TbbLoader.ensureLoaded();
        this.handle = TbbLoader.isLoaded() ? TBBNative.tbb_global_control_create(parameter, value) : MemorySegment.NULL;
        long addr = (this.handle != null && !this.handle.equals(MemorySegment.NULL)) ? this.handle.address() : 0L;
        this.cleanable = (addr != 0L) ? VulkanVramCleaner.getCleaner().register(this, new GlobalControlCleanupAction(addr)) : null;
    }

    public static TbbGlobalControl setMaxParallelism(int threads) {
        return new TbbGlobalControl(MAX_ALLOWED_PARALLELISM, Math.max(1, threads));
    }

    public static TbbGlobalControl setThreadStackSize(long bytes) {
        return new TbbGlobalControl(THREAD_STACK_SIZE, Math.max(1024 * 1024, bytes));
    }

    public static long getActiveValue(int parameter) {
        if (!TbbLoader.isLoaded()) return 0;
        try {
            return TBBNative.tbb_global_control_active_value(parameter);
        } catch (Throwable t) {
            return 0;
        }
    }

    @Override
    public void close() {
        if (closed.compareAndSet(false, true)) {
            if (cleanable != null) {
                cleanable.clean();
            } else if (handle != null && !handle.equals(MemorySegment.NULL)) {
                try {
                    TBBNative.tbb_global_control_destroy(handle);
                } catch (Throwable t) {
                    LOGGER.log(Level.FINE, "[TbbGlobalControl] Error destroying global control", t);
                }
            }
        }
    }

    private record GlobalControlCleanupAction(long handleAddr) implements Runnable {
        @Override
        public void run() {
            if (handleAddr != 0L) {
                try {
                    TBBNative.tbb_global_control_destroy(MemorySegment.ofAddress(handleAddr));
                } catch (Throwable ignored) {}
            }
        }
    }
}
