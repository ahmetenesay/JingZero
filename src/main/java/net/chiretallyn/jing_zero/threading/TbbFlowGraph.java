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
 * Intel oneTBB Flow Graph Concurrency & Streaming Engine.
 * <p>
 * Implements message-passing, dependency-graph computation, and streaming pipelines
 * for asynchronous chunk decompression, mesh processing, and physics tasks.
 */
public final class TbbFlowGraph implements AutoCloseable {

    private static final Logger LOGGER = Logger.getLogger(TbbFlowGraph.class.getName());

    private final MemorySegment graphHandle;
    private final AtomicBoolean closed = new AtomicBoolean(false);
    private final Cleaner.Cleanable cleanable;

    public TbbFlowGraph() {
        TbbLoader.ensureLoaded();
        this.graphHandle = TbbLoader.isLoaded() ? TBBNative.tbb_flow_graph_create() : MemorySegment.NULL;
        long addr = (this.graphHandle != null && !this.graphHandle.equals(MemorySegment.NULL)) ? this.graphHandle.address() : 0L;
        this.cleanable = (addr != 0L) ? VulkanVramCleaner.getCleaner().register(this, new FlowGraphCleanupAction(addr)) : null;
    }

    public MemorySegment handle() {
        return graphHandle;
    }

    public void waitForAll() {
        if (graphHandle != null && !graphHandle.equals(MemorySegment.NULL) && !closed.get()) {
            TBBNative.tbb_flow_graph_wait_for_all(graphHandle);
        }
    }

    public void reset() {
        if (graphHandle != null && !graphHandle.equals(MemorySegment.NULL) && !closed.get()) {
            TBBNative.tbb_flow_graph_reset(graphHandle);
        }
    }

    public void cancel() {
        if (graphHandle != null && !graphHandle.equals(MemorySegment.NULL) && !closed.get()) {
            TBBNative.tbb_flow_graph_cancel(graphHandle);
        }
    }

    public boolean isCancelled() {
        if (graphHandle != null && !graphHandle.equals(MemorySegment.NULL) && !closed.get()) {
            return TBBNative.tbb_flow_graph_is_cancelled(graphHandle) != 0;
        }
        return false;
    }

    /**
     * Connects an output port of a sender node to an input port of a receiver node.
     */
    public static boolean makeEdge(MemorySegment senderNode, MemorySegment receiverNode) {
        if (senderNode == null || receiverNode == null || senderNode.equals(MemorySegment.NULL) || receiverNode.equals(MemorySegment.NULL)) {
            return false;
        }
        try {
            return TBBNative.tbb_flow_make_edge(senderNode, receiverNode) != 0;
        } catch (Throwable t) {
            LOGGER.log(Level.WARNING, "[TbbFlowGraph] Failed connecting graph edge", t);
            return false;
        }
    }

    /**
     * Disconnects an edge between two nodes.
     */
    public static boolean removeEdge(MemorySegment senderNode, MemorySegment receiverNode) {
        if (senderNode == null || receiverNode == null || senderNode.equals(MemorySegment.NULL) || receiverNode.equals(MemorySegment.NULL)) {
            return false;
        }
        try {
            return TBBNative.tbb_flow_remove_edge(senderNode, receiverNode) != 0;
        } catch (Throwable t) {
            return false;
        }
    }

    @Override
    public void close() {
        if (closed.compareAndSet(false, true)) {
            if (cleanable != null) {
                cleanable.clean();
            } else if (graphHandle != null && !graphHandle.equals(MemorySegment.NULL)) {
                try {
                    TBBNative.tbb_flow_graph_wait_for_all(graphHandle);
                    TBBNative.tbb_flow_graph_destroy(graphHandle);
                } catch (Throwable t) {
                    LOGGER.log(Level.FINE, "[TbbFlowGraph] Error destroying flow graph", t);
                }
            }
        }
    }

    private record FlowGraphCleanupAction(long handleAddr) implements Runnable {
        @Override
        public void run() {
            if (handleAddr != 0L) {
                try {
                    MemorySegment h = MemorySegment.ofAddress(handleAddr);
                    TBBNative.tbb_flow_graph_wait_for_all(h);
                    TBBNative.tbb_flow_graph_destroy(h);
                } catch (Throwable ignored) {}
            }
        }
    }
}
