package net.chiretallyn.jing_zero.vulkan;

import net.chiretallyn.vulkan.Vulkan;

import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;

/**
 * Bare-Metal Panama FFM Critical Fast-Path for Vulkan Command Buffer Recording,
 * Non-Blocking Queries, Mapping, and Hardware Ray Tracing Dispatch.
 * <p>
 * Binds leaf / non-blocking native Vulkan entry points with {@link Linker.Option#critical(false)}
 * and primitive {@code long} pointers (Score >= 4/10 on JingZero FFM Safety Matrix).
 * Strictly excludes allocation/destruction callbacks ({@code vkCreate*}, {@code vkDestroy*},
 * {@code vkAllocateMemory}) and blocking synchronization ({@code vkWaitForFences}, {@code vkQueueSubmit}).
 */
public final class VulkanFastCmd {

    private static final Linker LINKER = Linker.nativeLinker();
    private static final Linker.Option CRITICAL = Linker.Option.critical(false);

    private static MethodHandle bindCritical(MemorySegment addr, FunctionDescriptor desc) {
        if (addr == null || addr.equals(MemorySegment.NULL)) {
            throw new IllegalStateException("Null Vulkan symbol address for critical fast-path");
        }
        return LINKER.downcallHandle(addr, desc, CRITICAL);
    }

    private static MethodHandle bindDynamicCritical(FunctionDescriptor desc) {
        return LINKER.downcallHandle(desc, CRITICAL);
    }

    private static final FunctionDescriptor DESC_BEGIN_CMD = FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG);
    private static final FunctionDescriptor DESC_END_CMD = FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG);
    private static final FunctionDescriptor DESC_RESET_CMD = FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT);
    private static final FunctionDescriptor DESC_RESET_FENCES = FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG);
    private static final FunctionDescriptor DESC_GET_QUERY_POOL_RESULTS = FunctionDescriptor.of(ValueLayout.JAVA_INT,
            ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
            ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT);
    private static final FunctionDescriptor DESC_GET_BUFFER_DEVICE_ADDRESS = FunctionDescriptor.of(ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG);
    private static final FunctionDescriptor DESC_MAP_MEMORY = FunctionDescriptor.of(ValueLayout.JAVA_INT,
            ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG,
            ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG);
    private static final FunctionDescriptor DESC_UNMAP_MEMORY = FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG);
    private static final FunctionDescriptor DESC_CMD_BEGIN_RENDER_PASS = FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT);
    private static final FunctionDescriptor DESC_CMD_END_RENDER_PASS = FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG);
    private static final FunctionDescriptor DESC_CMD_BIND_PIPELINE = FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG);
    private static final FunctionDescriptor DESC_CMD_BIND_DESCRIPTOR_SETS = FunctionDescriptor.ofVoid(
            ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG,
            ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG,
            ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG);
    private static final FunctionDescriptor DESC_CMD_PUSH_CONSTANTS = FunctionDescriptor.ofVoid(
            ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT,
            ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG);
    private static final FunctionDescriptor DESC_CMD_BIND_VERTEX_BUFFERS = FunctionDescriptor.ofVoid(
            ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
            ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG);
    private static final FunctionDescriptor DESC_CMD_BIND_INDEX_BUFFER = FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT);
    private static final FunctionDescriptor DESC_CMD_DRAW_INDEXED = FunctionDescriptor.ofVoid(
            ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
            ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT);
    private static final FunctionDescriptor DESC_CMD_SET_VIEWPORT = FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG);
    private static final FunctionDescriptor DESC_CMD_SET_SCISSOR = FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG);
    private static final FunctionDescriptor DESC_CMD_CLEAR_ATTACHMENTS = FunctionDescriptor.ofVoid(
            ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG,
            ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG);
    private static final FunctionDescriptor DESC_CMD_COPY_BUFFER = FunctionDescriptor.ofVoid(
            ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG,
            ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG);
    private static final FunctionDescriptor DESC_CMD_COPY_IMAGE = FunctionDescriptor.ofVoid(
            ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT,
            ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG);
    private static final FunctionDescriptor DESC_CMD_PIPELINE_BARRIER = FunctionDescriptor.ofVoid(
            ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
            ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG,
            ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG,
            ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG);
    private static final FunctionDescriptor DESC_CMD_DISPATCH = FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT);
    private static final FunctionDescriptor DESC_CMD_RESET_QUERY_POOL = FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT);
    private static final FunctionDescriptor DESC_CMD_WRITE_TIMESTAMP = FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT);

    // Loader defaults (overridden directly by vkGetDeviceProcAddr ICD dispatch on device creation)
    private static final MethodHandle LOADER_BEGIN_CMD = bindCritical(Vulkan.vkBeginCommandBuffer$address(), DESC_BEGIN_CMD);
    private static final MethodHandle LOADER_END_CMD = bindCritical(Vulkan.vkEndCommandBuffer$address(), DESC_END_CMD);
    private static final MethodHandle LOADER_RESET_CMD = bindCritical(Vulkan.vkResetCommandBuffer$address(), DESC_RESET_CMD);
    private static final MethodHandle LOADER_RESET_FENCES = bindCritical(Vulkan.vkResetFences$address(), DESC_RESET_FENCES);
    private static final MethodHandle LOADER_GET_QUERY_POOL_RESULTS = bindCritical(Vulkan.vkGetQueryPoolResults$address(), DESC_GET_QUERY_POOL_RESULTS);
    private static final MethodHandle LOADER_GET_BUFFER_DEVICE_ADDRESS = bindCritical(Vulkan.vkGetBufferDeviceAddress$address(), DESC_GET_BUFFER_DEVICE_ADDRESS);
    private static final MethodHandle LOADER_MAP_MEMORY = bindCritical(Vulkan.vkMapMemory$address(), DESC_MAP_MEMORY);
    private static final MethodHandle LOADER_UNMAP_MEMORY = bindCritical(Vulkan.vkUnmapMemory$address(), DESC_UNMAP_MEMORY);
    private static final MethodHandle LOADER_CMD_BEGIN_RENDER_PASS = bindCritical(Vulkan.vkCmdBeginRenderPass$address(), DESC_CMD_BEGIN_RENDER_PASS);
    private static final MethodHandle LOADER_CMD_END_RENDER_PASS = bindCritical(Vulkan.vkCmdEndRenderPass$address(), DESC_CMD_END_RENDER_PASS);
    private static final MethodHandle LOADER_CMD_BIND_PIPELINE = bindCritical(Vulkan.vkCmdBindPipeline$address(), DESC_CMD_BIND_PIPELINE);
    private static final MethodHandle LOADER_CMD_BIND_DESCRIPTOR_SETS = bindCritical(Vulkan.vkCmdBindDescriptorSets$address(), DESC_CMD_BIND_DESCRIPTOR_SETS);
    private static final MethodHandle LOADER_CMD_PUSH_CONSTANTS = bindCritical(Vulkan.vkCmdPushConstants$address(), DESC_CMD_PUSH_CONSTANTS);
    private static final MethodHandle LOADER_CMD_BIND_VERTEX_BUFFERS = bindCritical(Vulkan.vkCmdBindVertexBuffers$address(), DESC_CMD_BIND_VERTEX_BUFFERS);
    private static final MethodHandle LOADER_CMD_BIND_INDEX_BUFFER = bindCritical(Vulkan.vkCmdBindIndexBuffer$address(), DESC_CMD_BIND_INDEX_BUFFER);
    private static final MethodHandle LOADER_CMD_DRAW_INDEXED = bindCritical(Vulkan.vkCmdDrawIndexed$address(), DESC_CMD_DRAW_INDEXED);
    private static final MethodHandle LOADER_CMD_SET_VIEWPORT = bindCritical(Vulkan.vkCmdSetViewport$address(), DESC_CMD_SET_VIEWPORT);
    private static final MethodHandle LOADER_CMD_SET_SCISSOR = bindCritical(Vulkan.vkCmdSetScissor$address(), DESC_CMD_SET_SCISSOR);
    private static final MethodHandle LOADER_CMD_CLEAR_ATTACHMENTS = bindCritical(Vulkan.vkCmdClearAttachments$address(), DESC_CMD_CLEAR_ATTACHMENTS);
    private static final MethodHandle LOADER_CMD_COPY_BUFFER = bindCritical(Vulkan.vkCmdCopyBuffer$address(), DESC_CMD_COPY_BUFFER);
    private static final MethodHandle LOADER_CMD_COPY_IMAGE = bindCritical(Vulkan.vkCmdCopyImage$address(), DESC_CMD_COPY_IMAGE);
    private static final MethodHandle LOADER_CMD_PIPELINE_BARRIER = bindCritical(Vulkan.vkCmdPipelineBarrier$address(), DESC_CMD_PIPELINE_BARRIER);
    private static final MethodHandle LOADER_CMD_DISPATCH = bindCritical(Vulkan.vkCmdDispatch$address(), DESC_CMD_DISPATCH);
    private static final MethodHandle LOADER_CMD_RESET_QUERY_POOL = bindCritical(Vulkan.vkCmdResetQueryPool$address(), DESC_CMD_RESET_QUERY_POOL);
    private static final MethodHandle LOADER_CMD_WRITE_TIMESTAMP = bindCritical(Vulkan.vkCmdWriteTimestamp$address(), DESC_CMD_WRITE_TIMESTAMP);

    // Active handles (start at loader defaults, promoted to direct ICD driver addresses via bindDeviceProcs)
    private static volatile MethodHandle MH_BEGIN_CMD = LOADER_BEGIN_CMD;
    private static volatile MethodHandle MH_END_CMD = LOADER_END_CMD;
    private static volatile MethodHandle MH_RESET_CMD = LOADER_RESET_CMD;
    private static volatile MethodHandle MH_RESET_FENCES = LOADER_RESET_FENCES;
    private static volatile MethodHandle MH_GET_QUERY_POOL_RESULTS = LOADER_GET_QUERY_POOL_RESULTS;
    private static volatile MethodHandle MH_GET_BUFFER_DEVICE_ADDRESS = LOADER_GET_BUFFER_DEVICE_ADDRESS;
    private static volatile MethodHandle MH_MAP_MEMORY = LOADER_MAP_MEMORY;
    private static volatile MethodHandle MH_UNMAP_MEMORY = LOADER_UNMAP_MEMORY;
    private static volatile MethodHandle MH_CMD_BEGIN_RENDER_PASS = LOADER_CMD_BEGIN_RENDER_PASS;
    private static volatile MethodHandle MH_CMD_END_RENDER_PASS = LOADER_CMD_END_RENDER_PASS;
    private static volatile MethodHandle MH_CMD_BIND_PIPELINE = LOADER_CMD_BIND_PIPELINE;
    private static volatile MethodHandle MH_CMD_BIND_DESCRIPTOR_SETS = LOADER_CMD_BIND_DESCRIPTOR_SETS;
    private static volatile MethodHandle MH_CMD_PUSH_CONSTANTS = LOADER_CMD_PUSH_CONSTANTS;
    private static volatile MethodHandle MH_CMD_BIND_VERTEX_BUFFERS = LOADER_CMD_BIND_VERTEX_BUFFERS;
    private static volatile MethodHandle MH_CMD_BIND_INDEX_BUFFER = LOADER_CMD_BIND_INDEX_BUFFER;
    private static volatile MethodHandle MH_CMD_DRAW_INDEXED = LOADER_CMD_DRAW_INDEXED;
    private static volatile MethodHandle MH_CMD_SET_VIEWPORT = LOADER_CMD_SET_VIEWPORT;
    private static volatile MethodHandle MH_CMD_SET_SCISSOR = LOADER_CMD_SET_SCISSOR;
    private static volatile MethodHandle MH_CMD_CLEAR_ATTACHMENTS = LOADER_CMD_CLEAR_ATTACHMENTS;
    private static volatile MethodHandle MH_CMD_COPY_BUFFER = LOADER_CMD_COPY_BUFFER;
    private static volatile MethodHandle MH_CMD_COPY_IMAGE = LOADER_CMD_COPY_IMAGE;
    private static volatile MethodHandle MH_CMD_PIPELINE_BARRIER = LOADER_CMD_PIPELINE_BARRIER;
    private static volatile MethodHandle MH_CMD_DISPATCH = LOADER_CMD_DISPATCH;
    private static volatile MethodHandle MH_CMD_RESET_QUERY_POOL = LOADER_CMD_RESET_QUERY_POOL;
    private static volatile MethodHandle MH_CMD_WRITE_TIMESTAMP = LOADER_CMD_WRITE_TIMESTAMP;
    private static volatile int directIcdBoundCount = 0;

    // Unbound critical handles for device-proc KHR extensions (Score 8/10)
    private static final MethodHandle MH_CMD_TRACE_RAYS_KHR = bindDynamicCritical(
            FunctionDescriptor.ofVoid(
                    ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG,
                    ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG,
                    ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT));

    private static final MethodHandle MH_CMD_BUILD_AS_KHR = bindDynamicCritical(
            FunctionDescriptor.ofVoid(
                    ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG));

    /**
     * Binds hot device-level Vulkan commands straight to the GPU ICD via {@code vkGetDeviceProcAddr},
     * bypassing loader trampoline jumps without external native binaries like Volk.
     */
    public static int bindDeviceProcs(MemorySegment device, java.lang.foreign.Arena arena) {
        if (device == null || device.equals(MemorySegment.NULL)) return 0;
        int bound = 0;
        MethodHandle h;
        if ((h = resolveIcd(device, "vkBeginCommandBuffer", DESC_BEGIN_CMD, arena)) != null) { MH_BEGIN_CMD = h; bound++; }
        if ((h = resolveIcd(device, "vkEndCommandBuffer", DESC_END_CMD, arena)) != null) { MH_END_CMD = h; bound++; }
        if ((h = resolveIcd(device, "vkResetCommandBuffer", DESC_RESET_CMD, arena)) != null) { MH_RESET_CMD = h; bound++; }
        if ((h = resolveIcd(device, "vkResetFences", DESC_RESET_FENCES, arena)) != null) { MH_RESET_FENCES = h; bound++; }
        if ((h = resolveIcd(device, "vkGetQueryPoolResults", DESC_GET_QUERY_POOL_RESULTS, arena)) != null) { MH_GET_QUERY_POOL_RESULTS = h; bound++; }
        if ((h = resolveIcd(device, "vkGetBufferDeviceAddress", DESC_GET_BUFFER_DEVICE_ADDRESS, arena)) != null) { MH_GET_BUFFER_DEVICE_ADDRESS = h; bound++; }
        if ((h = resolveIcd(device, "vkMapMemory", DESC_MAP_MEMORY, arena)) != null) { MH_MAP_MEMORY = h; bound++; }
        if ((h = resolveIcd(device, "vkUnmapMemory", DESC_UNMAP_MEMORY, arena)) != null) { MH_UNMAP_MEMORY = h; bound++; }
        if ((h = resolveIcd(device, "vkCmdBeginRenderPass", DESC_CMD_BEGIN_RENDER_PASS, arena)) != null) { MH_CMD_BEGIN_RENDER_PASS = h; bound++; }
        if ((h = resolveIcd(device, "vkCmdEndRenderPass", DESC_CMD_END_RENDER_PASS, arena)) != null) { MH_CMD_END_RENDER_PASS = h; bound++; }
        if ((h = resolveIcd(device, "vkCmdBindPipeline", DESC_CMD_BIND_PIPELINE, arena)) != null) { MH_CMD_BIND_PIPELINE = h; bound++; }
        if ((h = resolveIcd(device, "vkCmdBindDescriptorSets", DESC_CMD_BIND_DESCRIPTOR_SETS, arena)) != null) { MH_CMD_BIND_DESCRIPTOR_SETS = h; bound++; }
        if ((h = resolveIcd(device, "vkCmdPushConstants", DESC_CMD_PUSH_CONSTANTS, arena)) != null) { MH_CMD_PUSH_CONSTANTS = h; bound++; }
        if ((h = resolveIcd(device, "vkCmdBindVertexBuffers", DESC_CMD_BIND_VERTEX_BUFFERS, arena)) != null) { MH_CMD_BIND_VERTEX_BUFFERS = h; bound++; }
        if ((h = resolveIcd(device, "vkCmdBindIndexBuffer", DESC_CMD_BIND_INDEX_BUFFER, arena)) != null) { MH_CMD_BIND_INDEX_BUFFER = h; bound++; }
        if ((h = resolveIcd(device, "vkCmdDrawIndexed", DESC_CMD_DRAW_INDEXED, arena)) != null) { MH_CMD_DRAW_INDEXED = h; bound++; }
        if ((h = resolveIcd(device, "vkCmdSetViewport", DESC_CMD_SET_VIEWPORT, arena)) != null) { MH_CMD_SET_VIEWPORT = h; bound++; }
        if ((h = resolveIcd(device, "vkCmdSetScissor", DESC_CMD_SET_SCISSOR, arena)) != null) { MH_CMD_SET_SCISSOR = h; bound++; }
        if ((h = resolveIcd(device, "vkCmdClearAttachments", DESC_CMD_CLEAR_ATTACHMENTS, arena)) != null) { MH_CMD_CLEAR_ATTACHMENTS = h; bound++; }
        if ((h = resolveIcd(device, "vkCmdCopyBuffer", DESC_CMD_COPY_BUFFER, arena)) != null) { MH_CMD_COPY_BUFFER = h; bound++; }
        if ((h = resolveIcd(device, "vkCmdCopyImage", DESC_CMD_COPY_IMAGE, arena)) != null) { MH_CMD_COPY_IMAGE = h; bound++; }
        if ((h = resolveIcd(device, "vkCmdPipelineBarrier", DESC_CMD_PIPELINE_BARRIER, arena)) != null) { MH_CMD_PIPELINE_BARRIER = h; bound++; }
        if ((h = resolveIcd(device, "vkCmdDispatch", DESC_CMD_DISPATCH, arena)) != null) { MH_CMD_DISPATCH = h; bound++; }
        if ((h = resolveIcd(device, "vkCmdResetQueryPool", DESC_CMD_RESET_QUERY_POOL, arena)) != null) { MH_CMD_RESET_QUERY_POOL = h; bound++; }
        if ((h = resolveIcd(device, "vkCmdWriteTimestamp", DESC_CMD_WRITE_TIMESTAMP, arena)) != null) { MH_CMD_WRITE_TIMESTAMP = h; bound++; }
        directIcdBoundCount = bound;
        return bound;
    }

    public static void resetDeviceProcs() {
        MH_BEGIN_CMD = LOADER_BEGIN_CMD;
        MH_END_CMD = LOADER_END_CMD;
        MH_RESET_CMD = LOADER_RESET_CMD;
        MH_RESET_FENCES = LOADER_RESET_FENCES;
        MH_GET_QUERY_POOL_RESULTS = LOADER_GET_QUERY_POOL_RESULTS;
        MH_GET_BUFFER_DEVICE_ADDRESS = LOADER_GET_BUFFER_DEVICE_ADDRESS;
        MH_MAP_MEMORY = LOADER_MAP_MEMORY;
        MH_UNMAP_MEMORY = LOADER_UNMAP_MEMORY;
        MH_CMD_BEGIN_RENDER_PASS = LOADER_CMD_BEGIN_RENDER_PASS;
        MH_CMD_END_RENDER_PASS = LOADER_CMD_END_RENDER_PASS;
        MH_CMD_BIND_PIPELINE = LOADER_CMD_BIND_PIPELINE;
        MH_CMD_BIND_DESCRIPTOR_SETS = LOADER_CMD_BIND_DESCRIPTOR_SETS;
        MH_CMD_PUSH_CONSTANTS = LOADER_CMD_PUSH_CONSTANTS;
        MH_CMD_BIND_VERTEX_BUFFERS = LOADER_CMD_BIND_VERTEX_BUFFERS;
        MH_CMD_BIND_INDEX_BUFFER = LOADER_CMD_BIND_INDEX_BUFFER;
        MH_CMD_DRAW_INDEXED = LOADER_CMD_DRAW_INDEXED;
        MH_CMD_SET_VIEWPORT = LOADER_CMD_SET_VIEWPORT;
        MH_CMD_SET_SCISSOR = LOADER_CMD_SET_SCISSOR;
        MH_CMD_CLEAR_ATTACHMENTS = LOADER_CMD_CLEAR_ATTACHMENTS;
        MH_CMD_COPY_BUFFER = LOADER_CMD_COPY_BUFFER;
        MH_CMD_COPY_IMAGE = LOADER_CMD_COPY_IMAGE;
        MH_CMD_PIPELINE_BARRIER = LOADER_CMD_PIPELINE_BARRIER;
        MH_CMD_DISPATCH = LOADER_CMD_DISPATCH;
        MH_CMD_RESET_QUERY_POOL = LOADER_CMD_RESET_QUERY_POOL;
        MH_CMD_WRITE_TIMESTAMP = LOADER_CMD_WRITE_TIMESTAMP;
        directIcdBoundCount = 0;
    }

    public static int getDirectIcdBoundCount() {
        return directIcdBoundCount;
    }

    private static MethodHandle resolveIcd(MemorySegment device, String name, FunctionDescriptor desc, java.lang.foreign.Arena arena) {
        try {
            MemorySegment pfn = Vulkan.vkGetDeviceProcAddr(device, arena.allocateFrom(name));
            if (pfn != null && !pfn.equals(MemorySegment.NULL) && pfn.address() != 0L) {
                return LINKER.downcallHandle(pfn, desc, CRITICAL);
            }
        } catch (Throwable ignored) {}
        return null;
    }

    private VulkanFastCmd() {}

    public static int beginCommandBuffer(long cmd, long pBeginInfo) {
        try {
            return (int) MH_BEGIN_CMD.invokeExact(cmd, pBeginInfo);
        } catch (Throwable t) {
            throw new RuntimeException(t);
        }
    }

    public static int endCommandBuffer(long cmd) {
        try {
            return (int) MH_END_CMD.invokeExact(cmd);
        } catch (Throwable t) {
            throw new RuntimeException(t);
        }
    }

    public static int resetCommandBuffer(long cmd, int flags) {
        try {
            return (int) MH_RESET_CMD.invokeExact(cmd, flags);
        } catch (Throwable t) {
            throw new RuntimeException(t);
        }
    }

    public static int resetFences(long device, int fenceCount, long pFences) {
        try {
            return (int) MH_RESET_FENCES.invokeExact(device, fenceCount, pFences);
        } catch (Throwable t) {
            throw new RuntimeException(t);
        }
    }

    public static int getQueryPoolResults(long device, long queryPool, int firstQuery, int queryCount,
                                          long dataSize, long pData, long stride, int flags) {
        try {
            return (int) MH_GET_QUERY_POOL_RESULTS.invokeExact(
                    device, queryPool, firstQuery, queryCount, dataSize, pData, stride, flags);
        } catch (Throwable t) {
            throw new RuntimeException(t);
        }
    }

    public static long getBufferDeviceAddress(long device, long pInfo) {
        try {
            return (long) MH_GET_BUFFER_DEVICE_ADDRESS.invokeExact(device, pInfo);
        } catch (Throwable t) {
            throw new RuntimeException(t);
        }
    }

    public static int mapMemory(long device, long memory, long offset, long size, int flags, long ppData) {
        try {
            return (int) MH_MAP_MEMORY.invokeExact(device, memory, offset, size, flags, ppData);
        } catch (Throwable t) {
            throw new RuntimeException(t);
        }
    }

    public static void unmapMemory(long device, long memory) {
        try {
            MH_UNMAP_MEMORY.invokeExact(device, memory);
        } catch (Throwable t) {
            throw new RuntimeException(t);
        }
    }

    public static void cmdBeginRenderPass(long cmd, long pRenderPassBegin, int contents) {
        try {
            MH_CMD_BEGIN_RENDER_PASS.invokeExact(cmd, pRenderPassBegin, contents);
        } catch (Throwable t) {
            throw new RuntimeException(t);
        }
    }

    public static void cmdEndRenderPass(long cmd) {
        try {
            MH_CMD_END_RENDER_PASS.invokeExact(cmd);
        } catch (Throwable t) {
            throw new RuntimeException(t);
        }
    }

    public static void cmdBindPipeline(long cmd, int bindPoint, long pipeline) {
        try {
            MH_CMD_BIND_PIPELINE.invokeExact(cmd, bindPoint, pipeline);
        } catch (Throwable t) {
            throw new RuntimeException(t);
        }
    }

    public static void cmdBindDescriptorSets(long cmd, int bindPoint, long layout, int firstSet,
                                             int setCount, long pSets, int dynOffsetCount, long pDynOffsets) {
        try {
            MH_CMD_BIND_DESCRIPTOR_SETS.invokeExact(
                    cmd, bindPoint, layout, firstSet, setCount, pSets, dynOffsetCount, pDynOffsets);
        } catch (Throwable t) {
            throw new RuntimeException(t);
        }
    }

    public static void cmdPushConstants(long cmd, long layout, int stageFlags, int offset, int size, long pValues) {
        try {
            MH_CMD_PUSH_CONSTANTS.invokeExact(cmd, layout, stageFlags, offset, size, pValues);
        } catch (Throwable t) {
            throw new RuntimeException(t);
        }
    }

    public static void cmdBindVertexBuffers(long cmd, int firstBinding, int bindingCount, long pBuffers, long pOffsets) {
        try {
            MH_CMD_BIND_VERTEX_BUFFERS.invokeExact(cmd, firstBinding, bindingCount, pBuffers, pOffsets);
        } catch (Throwable t) {
            throw new RuntimeException(t);
        }
    }

    public static void cmdBindIndexBuffer(long cmd, long buffer, long offset, int indexType) {
        try {
            MH_CMD_BIND_INDEX_BUFFER.invokeExact(cmd, buffer, offset, indexType);
        } catch (Throwable t) {
            throw new RuntimeException(t);
        }
    }

    public static void cmdDrawIndexed(long cmd, int indexCount, int instanceCount,
                                      int firstIndex, int vertexOffset, int firstInstance) {
        try {
            MH_CMD_DRAW_INDEXED.invokeExact(cmd, indexCount, instanceCount, firstIndex, vertexOffset, firstInstance);
        } catch (Throwable t) {
            throw new RuntimeException(t);
        }
    }

    public static void cmdSetViewport(long cmd, int firstViewport, int viewportCount, long pViewports) {
        try {
            MH_CMD_SET_VIEWPORT.invokeExact(cmd, firstViewport, viewportCount, pViewports);
        } catch (Throwable t) {
            throw new RuntimeException(t);
        }
    }

    public static void cmdSetScissor(long cmd, int firstScissor, int scissorCount, long pScissors) {
        try {
            MH_CMD_SET_SCISSOR.invokeExact(cmd, firstScissor, scissorCount, pScissors);
        } catch (Throwable t) {
            throw new RuntimeException(t);
        }
    }

    public static void cmdClearAttachments(long cmd, int attachmentCount, long pAttachments, int rectCount, long pRects) {
        try {
            MH_CMD_CLEAR_ATTACHMENTS.invokeExact(cmd, attachmentCount, pAttachments, rectCount, pRects);
        } catch (Throwable t) {
            throw new RuntimeException(t);
        }
    }

    public static void cmdCopyBuffer(long cmd, long srcBuffer, long dstBuffer, int regionCount, long pRegions) {
        try {
            MH_CMD_COPY_BUFFER.invokeExact(cmd, srcBuffer, dstBuffer, regionCount, pRegions);
        } catch (Throwable t) {
            throw new RuntimeException(t);
        }
    }

    public static void cmdCopyImage(long cmd, long srcImage, int srcLayout, long dstImage, int dstLayout,
                                    int regionCount, long pRegions) {
        try {
            MH_CMD_COPY_IMAGE.invokeExact(cmd, srcImage, srcLayout, dstImage, dstLayout, regionCount, pRegions);
        } catch (Throwable t) {
            throw new RuntimeException(t);
        }
    }

    public static void cmdPipelineBarrier(long cmd, int srcStage, int dstStage, int depFlags,
                                          int memBarrierCount, long pMemBarriers,
                                          int bufBarrierCount, long pBufBarriers,
                                          int imgBarrierCount, long pImgBarriers) {
        try {
            MH_CMD_PIPELINE_BARRIER.invokeExact(
                    cmd, srcStage, dstStage, depFlags,
                    memBarrierCount, pMemBarriers,
                    bufBarrierCount, pBufBarriers,
                    imgBarrierCount, pImgBarriers);
        } catch (Throwable t) {
            throw new RuntimeException(t);
        }
    }

    public static void cmdDispatch(long cmd, int groupX, int groupY, int groupZ) {
        try {
            MH_CMD_DISPATCH.invokeExact(cmd, groupX, groupY, groupZ);
        } catch (Throwable t) {
            throw new RuntimeException(t);
        }
    }

    public static void cmdResetQueryPool(long cmd, long queryPool, int firstQuery, int queryCount) {
        try {
            MH_CMD_RESET_QUERY_POOL.invokeExact(cmd, queryPool, firstQuery, queryCount);
        } catch (Throwable t) {
            throw new RuntimeException(t);
        }
    }

    public static void cmdWriteTimestamp(long cmd, int pipelineStage, long queryPool, int query) {
        try {
            MH_CMD_WRITE_TIMESTAMP.invokeExact(cmd, pipelineStage, queryPool, query);
        } catch (Throwable t) {
            throw new RuntimeException(t);
        }
    }

    public static void cmdTraceRaysKHR(MemorySegment pfnTraceRays, long cmd,
                                       long pRaygen, long pMiss, long pHit, long pCallable,
                                       int width, int height, int depth) {
        try {
            MH_CMD_TRACE_RAYS_KHR.invokeExact(
                    pfnTraceRays, cmd, pRaygen, pMiss, pHit, pCallable, width, height, depth);
        } catch (Throwable t) {
            throw new RuntimeException(t);
        }
    }

    public static void cmdBuildAccelerationStructuresKHR(MemorySegment pfnBuildAs, long cmd,
                                                         int infoCount, long pInfos, long ppBuildRangeInfos) {
        try {
            MH_CMD_BUILD_AS_KHR.invokeExact(pfnBuildAs, cmd, infoCount, pInfos, ppBuildRangeInfos);
        } catch (Throwable t) {
            throw new RuntimeException(t);
        }
    }
}
