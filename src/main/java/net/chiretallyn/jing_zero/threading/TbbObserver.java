package net.chiretallyn.jing_zero.threading;

import net.chiretallyn.jing_zero.memory.VulkanVramCleaner;
import net.chiretallyn.tbb.TBBNative;
import net.chiretallyn.tbb.TbbLoader;
import net.chiretallyn.tbb.callbacks.tbb_observer_fn_t;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.ref.Cleaner;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Intel oneTBB Task Scheduler Observer.
 * <p>
 * Monitors worker thread lifecycle events (thread entry and exit) within the TBB scheduler,
 * enabling thread naming, NUMA core affinity binding, and thread-local initialization.
 */
public final class TbbObserver implements AutoCloseable {

    private static final Logger LOGGER = Logger.getLogger(TbbObserver.class.getName());

    private final MemorySegment observerHandle;
    private final Arena stubArena;
    private final MemorySegment entryStubRef;
    private final MemorySegment exitStubRef;
    private final AtomicBoolean closed = new AtomicBoolean(false);
    private final Cleaner.Cleanable cleanable;

    public TbbObserver(Consumer<Boolean> onEntry, Consumer<Boolean> onExit) {
        this(MemorySegment.NULL, onEntry, onExit);
    }

    /**
     * Creates a TBB Task Scheduler Observer bound either globally ({@code MemorySegment.NULL})
     * or specifically to {@code arenaHandle} so every native worker thread entering/exiting
     * that arena applies hardware CPU Set / QoS affinity.
     */
    public TbbObserver(MemorySegment arenaHandle, Consumer<Boolean> onEntry, Consumer<Boolean> onExit) {
        TbbLoader.ensureLoaded();
        if (!TbbLoader.isLoaded()) {
            this.observerHandle = MemorySegment.NULL;
            this.stubArena = null;
            this.entryStubRef = MemorySegment.NULL;
            this.exitStubRef = MemorySegment.NULL;
            this.cleanable = null;
            return;
        }

        // Must use a strongly-retained Arena (or global arena) so GC never reclaims active TBB scheduler upcall stubs!
        Arena arena = Arena.global();
        MemorySegment entryStub = MemorySegment.NULL;
        MemorySegment exitStub = MemorySegment.NULL;

        if (onEntry != null) {
            entryStub = tbb_observer_fn_t.allocate((isWorker, userData) -> {
                try {
                    onEntry.accept(isWorker != 0);
                } catch (Throwable t) {
                    LOGGER.log(Level.SEVERE, "[TbbObserver] Error in onEntry callback", t);
                }
            }, arena);
        }

        if (onExit != null) {
            exitStub = tbb_observer_fn_t.allocate((isWorker, userData) -> {
                try {
                    onExit.accept(isWorker != 0);
                } catch (Throwable t) {
                    LOGGER.log(Level.SEVERE, "[TbbObserver] Error in onExit callback", t);
                }
            }, arena);
        }

        this.stubArena = arena;
        this.entryStubRef = entryStub;
        this.exitStubRef = exitStub;

        MemorySegment targetArena = (arenaHandle != null) ? arenaHandle : MemorySegment.NULL;
        MemorySegment h = MemorySegment.NULL;
        try {
            h = TBBNative.tbb_observer_create(targetArena, entryStub, exitStub, MemorySegment.NULL);
        } catch (Throwable t) {
            LOGGER.log(Level.WARNING, "[TbbObserver] Failed creating scheduler observer", t);
        }
        this.observerHandle = h;
        long addr = (h != null && !h.equals(MemorySegment.NULL)) ? h.address() : 0L;
        this.cleanable = (addr != 0L) ? VulkanVramCleaner.getCleaner().register(this, new ObserverCleanupAction(addr)) : null;
    }

    public void observe(boolean enable) {
        if (observerHandle != null && !observerHandle.equals(MemorySegment.NULL) && !closed.get()) {
            TBBNative.tbb_observer_observe(observerHandle, enable ? 1 : 0);
        }
    }

    public boolean isObserving() {
        if (observerHandle != null && !observerHandle.equals(MemorySegment.NULL) && !closed.get()) {
            return TBBNative.tbb_observer_is_observing(observerHandle) != 0;
        }
        return false;
    }

    @Override
    public void close() {
        if (closed.compareAndSet(false, true)) {
            if (cleanable != null) {
                cleanable.clean();
            } else if (observerHandle != null && !observerHandle.equals(MemorySegment.NULL)) {
                try {
                    TBBNative.tbb_observer_observe(observerHandle, 0);
                    TBBNative.tbb_observer_destroy(observerHandle);
                } catch (Throwable t) {
                    LOGGER.log(Level.FINE, "[TbbObserver] Error closing observer", t);
                }
            }
        }
    }

    private record ObserverCleanupAction(long handleAddr) implements Runnable {
        @Override
        public void run() {
            if (handleAddr != 0L) {
                try {
                    MemorySegment h = MemorySegment.ofAddress(handleAddr);
                    TBBNative.tbb_observer_observe(h, 0);
                    TBBNative.tbb_observer_destroy(h);
                } catch (Throwable ignored) {}
            }
        }
    }
}
