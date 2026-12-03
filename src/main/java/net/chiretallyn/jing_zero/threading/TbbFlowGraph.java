package net.chiretallyn.jing_zero.threading;

import net.chiretallyn.jing_zero.memory.VulkanVramCleaner;
import net.chiretallyn.tbb.TBBNative;
import net.chiretallyn.tbb.TbbLoader;
import net.chiretallyn.tbb.callbacks.tbb_flow_body_fn_t;
import net.chiretallyn.tbb.callbacks.tbb_flow_continue_body_fn_t;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.ref.Cleaner;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.UnaryOperator;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Intel oneTBB Flow Graph Concurrency &amp; Streaming Engine.
 * <p>
 * Implements message-passing, dependency-graph computation, function/continue/broadcast nodes,
 * and streaming DAG pipelines for chunk generation -&gt; mesh -&gt; BLAS -&gt; DMA preparation.
 */
public final class TbbFlowGraph implements AutoCloseable {

    private static final Logger LOGGER = Logger.getLogger(TbbFlowGraph.class.getName());

    private final MemorySegment graphHandle;
    private final AtomicBoolean closed = new AtomicBoolean(false);
    private final Cleaner.Cleanable cleanable;
    private final Arena nodeCallbackArena = Arena.ofShared();
    private final List<MemorySegment> ownedNodes = new CopyOnWriteArrayList<>();

    public TbbFlowGraph() {
        TbbLoader.ensureLoaded();
        this.graphHandle = TbbLoader.isLoaded() ? TBBNative.tbb_flow_graph_create() : MemorySegment.NULL;
        long addr = (this.graphHandle != null && !this.graphHandle.equals(MemorySegment.NULL)) ? this.graphHandle.address() : 0L;
        this.cleanable = (addr != 0L) ? VulkanVramCleaner.getCleaner().register(this, new FlowGraphCleanupAction(addr)) : null;
    }

    public MemorySegment handle() {
        return graphHandle;
    }

    public static boolean tryPut(MemorySegment node, MemorySegment item) {
        if (node == null || node.equals(MemorySegment.NULL)) return false;
        return TBBNative.tbb_flow_node_try_put(node, item != null ? item : MemorySegment.NULL) != 0;
    }

    public static boolean tryPutContinue(MemorySegment node) {
        if (node == null || node.equals(MemorySegment.NULL)) return false;
        return TBBNative.tbb_flow_node_try_put_continue(node) != 0;
    }

    public MemorySegment addFunctionNode(long concurrency, int rejecting, int priority, UnaryOperator<MemorySegment> body) {
        if (graphHandle == null || graphHandle.equals(MemorySegment.NULL) || closed.get() || body == null) {
            return MemorySegment.NULL;
        }
        MemorySegment stub = tbb_flow_body_fn_t.allocate((item, userData) -> {
            MemorySegment out = body.apply(item);
            return out != null ? out : MemorySegment.NULL;
        }, nodeCallbackArena);
        MemorySegment node = TBBNative.tbb_flow_function_node_create(
                graphHandle, concurrency, rejecting, priority, stub, MemorySegment.NULL);
        if (node != null && !node.equals(MemorySegment.NULL)) {
            ownedNodes.add(node);
            return node;
        }
        return MemorySegment.NULL;
    }

    public MemorySegment addContinueNode(int numPredecessors, Runnable body) {
        if (graphHandle == null || graphHandle.equals(MemorySegment.NULL) || closed.get() || body == null) {
            return MemorySegment.NULL;
        }
        MemorySegment stub = tbb_flow_continue_body_fn_t.allocate(userData -> {
            body.run();
            return MemorySegment.NULL;
        }, nodeCallbackArena);
        MemorySegment node = TBBNative.tbb_flow_continue_node_create(
                graphHandle, numPredecessors, stub, MemorySegment.NULL);
        if (node != null && !node.equals(MemorySegment.NULL)) {
            ownedNodes.add(node);
            return node;
        }
        return MemorySegment.NULL;
    }

    public MemorySegment addBroadcastNode() {
        if (graphHandle == null || graphHandle.equals(MemorySegment.NULL) || closed.get()) {
            return MemorySegment.NULL;
        }
        MemorySegment node = TBBNative.tbb_flow_broadcast_node_create(graphHandle);
        if (node != null && !node.equals(MemorySegment.NULL)) {
            ownedNodes.add(node);
            return node;
        }
        return MemorySegment.NULL;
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
            if (graphHandle != null && !graphHandle.equals(MemorySegment.NULL)) {
                try {
                    TBBNative.tbb_flow_graph_wait_for_all(graphHandle);
                } catch (Throwable ignored) {
                }
                for (MemorySegment node : ownedNodes) {
                    try {
                        if (node != null && !node.equals(MemorySegment.NULL)) {
                            TBBNative.tbb_flow_node_destroy(node);
                        }
                    } catch (Throwable ignored) {
                    }
                }
                ownedNodes.clear();
            }
            if (cleanable != null) {
                cleanable.clean();
            } else if (graphHandle != null && !graphHandle.equals(MemorySegment.NULL)) {
                try {
                    TBBNative.tbb_flow_graph_destroy(graphHandle);
                } catch (Throwable t) {
                    LOGGER.log(Level.FINE, "[TbbFlowGraph] Error closing flow graph", t);
                }
            }
            try {
                nodeCallbackArena.close();
            } catch (Throwable ignored) {
            }
        }
    }

    private record FlowGraphCleanupAction(long graphAddr) implements Runnable {
        @Override
        public void run() {
            if (graphAddr == 0L) return;
            try {
                MemorySegment seg = MemorySegment.ofAddress(graphAddr);
                TBBNative.tbb_flow_graph_wait_for_all(seg);
                TBBNative.tbb_flow_graph_destroy(seg);
            } catch (Throwable ignored) {
            }
        }
    }
}
