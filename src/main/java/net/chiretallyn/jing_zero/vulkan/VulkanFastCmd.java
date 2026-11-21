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

    // Command lifecycle & non-blocking queries/maps (Score 4-8/10)
    private static final MethodHandle MH_BEGIN_CMD = bindCritical(
            Vulkan.vkBeginCommandBuffer$address(),
            FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG));

    private static final MethodHandle MH_END_CMD = bindCritical(
            Vulkan.vkEndCommandBuffer$address(),
            FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG));

    private static final MethodHandle MH_RESET_CMD = bindCritical(
            Vulkan.vkResetCommandBuffer$address(),
            FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT));

    private static final MethodHandle MH_RESET_FENCES = bindCritical(
            Vulkan.vkResetFences$address(),
            FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG));

    private static final MethodHandle MH_GET_QUERY_POOL_RESULTS = bindCritical(
            Vulkan.vkGetQueryPoolResults$address(),
            FunctionDescriptor.of(ValueLayout.JAVA_INT,
                    ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                    ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT));

    private static final MethodHandle MH_GET_BUFFER_DEVICE_ADDRESS = bindCritical(
            Vulkan.vkGetBufferDeviceAddress$address(),
            FunctionDescriptor.of(ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG));

    private static final MethodHandle MH_MAP_MEMORY = bindCritical(
            Vulkan.vkMapMemory$address(),
            FunctionDescriptor.of(ValueLayout.JAVA_INT,
                    ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG,
                    ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG));

    private static final MethodHandle MH_UNMAP_MEMORY = bindCritical(
            Vulkan.vkUnmapMemory$address(),
            FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG));

    // RenderPass & Pipeline / Draw commands (Score 8/10)
    private static final MethodHandle MH_CMD_BEGIN_RENDER_PASS = bindCritical(
            Vulkan.vkCmdBeginRenderPass$address(),
            FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT));

    private static final MethodHandle MH_CMD_END_RENDER_PASS = bindCritical(
            Vulkan.vkCmdEndRenderPass$address(),
            FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG));

    private static final MethodHandle MH_CMD_BIND_PIPELINE = bindCritical(
            Vulkan.vkCmdBindPipeline$address(),
            FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG));

    private static final MethodHandle MH_CMD_BIND_DESCRIPTOR_SETS = bindCritical(
            Vulkan.vkCmdBindDescriptorSets$address(),
            FunctionDescriptor.ofVoid(
                    ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG,
                    ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG,
                    ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG));

    private static final MethodHandle MH_CMD_PUSH_CONSTANTS = bindCritical(
            Vulkan.vkCmdPushConstants$address(),
            FunctionDescriptor.ofVoid(
                    ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT,
                    ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG));

    private static final MethodHandle MH_CMD_BIND_VERTEX_BUFFERS = bindCritical(
            Vulkan.vkCmdBindVertexBuffers$address(),
            FunctionDescriptor.ofVoid(
                    ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                    ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG));

    private static final MethodHandle MH_CMD_BIND_INDEX_BUFFER = bindCritical(
            Vulkan.vkCmdBindIndexBuffer$address(),
            FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT));

    private static final MethodHandle MH_CMD_DRAW_INDEXED = bindCritical(
            Vulkan.vkCmdDrawIndexed$address(),
            FunctionDescriptor.ofVoid(
                    ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                    ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT));

    private static final MethodHandle MH_CMD_SET_VIEWPORT = bindCritical(
            Vulkan.vkCmdSetViewport$address(),
            FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG));

    private static final MethodHandle MH_CMD_SET_SCISSOR = bindCritical(
            Vulkan.vkCmdSetScissor$address(),
            FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG));

    private static final MethodHandle MH_CMD_CLEAR_ATTACHMENTS = bindCritical(
            Vulkan.vkCmdClearAttachments$address(),
            FunctionDescriptor.ofVoid(
                    ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG,
                    ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG));

    private static final MethodHandle MH_CMD_COPY_BUFFER = bindCritical(
            Vulkan.vkCmdCopyBuffer$address(),
            FunctionDescriptor.ofVoid(
                    ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG,
                    ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG));

    private static final MethodHandle MH_CMD_COPY_IMAGE = bindCritical(
            Vulkan.vkCmdCopyImage$address(),
            FunctionDescriptor.ofVoid(
                    ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT,
                    ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG));

    private static final MethodHandle MH_CMD_PIPELINE_BARRIER = bindCritical(
            Vulkan.vkCmdPipelineBarrier$address(),
            FunctionDescriptor.ofVoid(
                    ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                    ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG,
                    ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG,
                    ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG));

    private static final MethodHandle MH_CMD_DISPATCH = bindCritical(
            Vulkan.vkCmdDispatch$address(),
            FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT));

    private static final MethodHandle MH_CMD_RESET_QUERY_POOL = bindCritical(
            Vulkan.vkCmdResetQueryPool$address(),
            FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT));

    private static final MethodHandle MH_CMD_WRITE_TIMESTAMP = bindCritical(
            Vulkan.vkCmdWriteTimestamp$address(),
            FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT));

    // Unbound critical handles for device-proc KHR extensions (Score 8/10)
    private static final MethodHandle MH_CMD_TRACE_RAYS_KHR = bindDynamicCritical(
            FunctionDescriptor.ofVoid(
                    ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG,
                    ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG,
                    ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT));

    private static final MethodHandle MH_CMD_BUILD_AS_KHR = bindDynamicCritical(
            FunctionDescriptor.ofVoid(
                    ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG));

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
