package net.chiretallyn.jing_zero.vulkan;

import net.chiretallyn.vulkan.Vulkan;

import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.invoke.MutableCallSite;

/**
 * Bare-Metal Panama FFM Critical Fast-Path for Vulkan Command Buffer Recording,
 * Non-Blocking Queries, Descriptor Updates, Transfers, and Hardware Ray Tracing Dispatch.
 * <p>
 * <h3>C2 Optimization Architecture:</h3>
 * <ul>
 *   <li>Every device-level Vulkan downcall uses {@link Linker.Option#critical(false)} + primitive {@code long} pointers
 *       (Score &ge; 4/10 on JingZero FFM Safety Matrix: zero JVM upcalls, zero safepoint polls, zero {@link MemorySegment} boxes).</li>
 *   <li>Uses {@code static final MutableCallSite} + {@code static final MethodHandle} ({@code dynamicInvoker()})
 *       synchronized via {@link MutableCallSite#syncAll} when {@link #bindDeviceProcs} promotes loader trampolines
 *       directly to the GPU ICD driver addresses. HotSpot C2 fully constant-folds and inlines every call site!</li>
 *   <li>Strictly excludes allocation/destruction callbacks ({@code vkCreate*}, {@code vkDestroy*},
 *       {@code vkAllocateMemory}) and blocking synchronization ({@code vkWaitForFences}, {@code vkQueueSubmit}).</li>
 * </ul>
 */
public final class VulkanFastCmd {

    static {
        net.chiretallyn.vulkan.VulkanLoader.ensureLoaded();
    }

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
    private static final FunctionDescriptor DESC_GET_FENCE_STATUS = FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG);
    private static final FunctionDescriptor DESC_GET_SEMAPHORE_COUNTER = FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG);
    private static final FunctionDescriptor DESC_GET_QUERY_POOL_RESULTS = FunctionDescriptor.of(ValueLayout.JAVA_INT,
            ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
            ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT);
    private static final FunctionDescriptor DESC_GET_BUFFER_DEVICE_ADDRESS = FunctionDescriptor.of(ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG);
    private static final FunctionDescriptor DESC_MAP_MEMORY = FunctionDescriptor.of(ValueLayout.JAVA_INT,
            ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG,
            ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG);
    private static final FunctionDescriptor DESC_UNMAP_MEMORY = FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG);
    private static final FunctionDescriptor DESC_UPDATE_DESCRIPTOR_SETS = FunctionDescriptor.ofVoid(
            ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG,
            ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG);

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
    private static final FunctionDescriptor DESC_CMD_DRAW = FunctionDescriptor.ofVoid(
            ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
            ValueLayout.JAVA_INT, ValueLayout.JAVA_INT);
    private static final FunctionDescriptor DESC_CMD_DRAW_INDEXED = FunctionDescriptor.ofVoid(
            ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
            ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT);
    private static final FunctionDescriptor DESC_CMD_DRAW_INDIRECT = FunctionDescriptor.ofVoid(
            ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG,
            ValueLayout.JAVA_INT, ValueLayout.JAVA_INT);
    private static final FunctionDescriptor DESC_CMD_DRAW_INDEXED_INDIRECT = FunctionDescriptor.ofVoid(
            ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG,
            ValueLayout.JAVA_INT, ValueLayout.JAVA_INT);
    private static final FunctionDescriptor DESC_CMD_DRAW_INDEXED_INDIRECT_COUNT = FunctionDescriptor.ofVoid(
            ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG,
            ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT);
    private static final FunctionDescriptor DESC_CMD_PUSH_DESCRIPTOR_SET_KHR = FunctionDescriptor.ofVoid(
            ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG,
            ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG);
    private static final FunctionDescriptor DESC_CMD_SET_VIEWPORT = FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG);
    private static final FunctionDescriptor DESC_CMD_SET_SCISSOR = FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG);
    private static final FunctionDescriptor DESC_CMD_CLEAR_ATTACHMENTS = FunctionDescriptor.ofVoid(
            ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG,
            ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG);
    private static final FunctionDescriptor DESC_CMD_CLEAR_COLOR_IMAGE = FunctionDescriptor.ofVoid(
            ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT,
            ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG);
    private static final FunctionDescriptor DESC_CMD_COPY_BUFFER = FunctionDescriptor.ofVoid(
            ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG,
            ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG);
    private static final FunctionDescriptor DESC_CMD_COPY_IMAGE = FunctionDescriptor.ofVoid(
            ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT,
            ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG);
    private static final FunctionDescriptor DESC_CMD_COPY_BUFFER_TO_IMAGE = FunctionDescriptor.ofVoid(
            ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG,
            ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG);
    private static final FunctionDescriptor DESC_CMD_BLIT_IMAGE = FunctionDescriptor.ofVoid(
            ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT,
            ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
            ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT);
    private static final FunctionDescriptor DESC_CMD_FILL_BUFFER = FunctionDescriptor.ofVoid(
            ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG,
            ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT);
    private static final FunctionDescriptor DESC_CMD_UPDATE_BUFFER = FunctionDescriptor.ofVoid(
            ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG,
            ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG);
    private static final FunctionDescriptor DESC_CMD_PIPELINE_BARRIER = FunctionDescriptor.ofVoid(
            ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
            ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG,
            ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG,
            ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG);
    private static final FunctionDescriptor DESC_CMD_DISPATCH = FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT);
    private static final FunctionDescriptor DESC_CMD_DISPATCH_INDIRECT = FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG);
    private static final FunctionDescriptor DESC_CMD_RESET_QUERY_POOL = FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT);
    private static final FunctionDescriptor DESC_CMD_WRITE_TIMESTAMP = FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT);

    // Loader defaults (promoted to direct GPU ICD driver pointers via MutableCallSite on device init)
    private static final MethodHandle LOADER_BEGIN_CMD = bindCritical(Vulkan.vkBeginCommandBuffer$address(), DESC_BEGIN_CMD);
    private static final MethodHandle LOADER_END_CMD = bindCritical(Vulkan.vkEndCommandBuffer$address(), DESC_END_CMD);
    private static final MethodHandle LOADER_RESET_CMD = bindCritical(Vulkan.vkResetCommandBuffer$address(), DESC_RESET_CMD);
    private static final MethodHandle LOADER_RESET_FENCES = bindCritical(Vulkan.vkResetFences$address(), DESC_RESET_FENCES);
    private static final MethodHandle LOADER_GET_FENCE_STATUS = bindCritical(Vulkan.vkGetFenceStatus$address(), DESC_GET_FENCE_STATUS);
    private static final MethodHandle LOADER_GET_SEMAPHORE_COUNTER = bindCritical(Vulkan.vkGetSemaphoreCounterValue$address(), DESC_GET_SEMAPHORE_COUNTER);
    private static final MethodHandle LOADER_GET_QUERY_POOL_RESULTS = bindCritical(Vulkan.vkGetQueryPoolResults$address(), DESC_GET_QUERY_POOL_RESULTS);
    private static final MethodHandle LOADER_GET_BUFFER_DEVICE_ADDRESS = bindCritical(Vulkan.vkGetBufferDeviceAddress$address(), DESC_GET_BUFFER_DEVICE_ADDRESS);
    private static final MethodHandle LOADER_MAP_MEMORY = bindCritical(Vulkan.vkMapMemory$address(), DESC_MAP_MEMORY);
    private static final MethodHandle LOADER_UNMAP_MEMORY = bindCritical(Vulkan.vkUnmapMemory$address(), DESC_UNMAP_MEMORY);
    private static final MethodHandle LOADER_UPDATE_DESCRIPTOR_SETS = bindCritical(Vulkan.vkUpdateDescriptorSets$address(), DESC_UPDATE_DESCRIPTOR_SETS);
    private static final MethodHandle LOADER_CMD_BEGIN_RENDER_PASS = bindCritical(Vulkan.vkCmdBeginRenderPass$address(), DESC_CMD_BEGIN_RENDER_PASS);
    private static final MethodHandle LOADER_CMD_END_RENDER_PASS = bindCritical(Vulkan.vkCmdEndRenderPass$address(), DESC_CMD_END_RENDER_PASS);
    private static final MethodHandle LOADER_CMD_BIND_PIPELINE = bindCritical(Vulkan.vkCmdBindPipeline$address(), DESC_CMD_BIND_PIPELINE);
    private static final MethodHandle LOADER_CMD_BIND_DESCRIPTOR_SETS = bindCritical(Vulkan.vkCmdBindDescriptorSets$address(), DESC_CMD_BIND_DESCRIPTOR_SETS);
    private static final MethodHandle LOADER_CMD_PUSH_CONSTANTS = bindCritical(Vulkan.vkCmdPushConstants$address(), DESC_CMD_PUSH_CONSTANTS);
    private static final MethodHandle LOADER_CMD_BIND_VERTEX_BUFFERS = bindCritical(Vulkan.vkCmdBindVertexBuffers$address(), DESC_CMD_BIND_VERTEX_BUFFERS);
    private static final MethodHandle LOADER_CMD_BIND_INDEX_BUFFER = bindCritical(Vulkan.vkCmdBindIndexBuffer$address(), DESC_CMD_BIND_INDEX_BUFFER);
    private static final MethodHandle LOADER_CMD_DRAW = bindCritical(Vulkan.vkCmdDraw$address(), DESC_CMD_DRAW);
    private static final MethodHandle LOADER_CMD_DRAW_INDEXED = bindCritical(Vulkan.vkCmdDrawIndexed$address(), DESC_CMD_DRAW_INDEXED);
    private static final MethodHandle LOADER_CMD_DRAW_INDIRECT = bindCritical(Vulkan.vkCmdDrawIndirect$address(), DESC_CMD_DRAW_INDIRECT);
    private static final MethodHandle LOADER_CMD_DRAW_INDEXED_INDIRECT = bindCritical(Vulkan.vkCmdDrawIndexedIndirect$address(), DESC_CMD_DRAW_INDEXED_INDIRECT);
    private static final MethodHandle LOADER_CMD_DRAW_INDEXED_INDIRECT_COUNT = bindCritical(Vulkan.vkCmdDrawIndexedIndirectCount$address(), DESC_CMD_DRAW_INDEXED_INDIRECT_COUNT);
    private static final MethodHandle LOADER_CMD_SET_VIEWPORT = bindCritical(Vulkan.vkCmdSetViewport$address(), DESC_CMD_SET_VIEWPORT);
    private static final MethodHandle LOADER_CMD_SET_SCISSOR = bindCritical(Vulkan.vkCmdSetScissor$address(), DESC_CMD_SET_SCISSOR);
    private static final MethodHandle LOADER_CMD_CLEAR_ATTACHMENTS = bindCritical(Vulkan.vkCmdClearAttachments$address(), DESC_CMD_CLEAR_ATTACHMENTS);
    private static final MethodHandle LOADER_CMD_CLEAR_COLOR_IMAGE = bindCritical(Vulkan.vkCmdClearColorImage$address(), DESC_CMD_CLEAR_COLOR_IMAGE);
    private static final MethodHandle LOADER_CMD_COPY_BUFFER = bindCritical(Vulkan.vkCmdCopyBuffer$address(), DESC_CMD_COPY_BUFFER);
    private static final MethodHandle LOADER_CMD_COPY_IMAGE = bindCritical(Vulkan.vkCmdCopyImage$address(), DESC_CMD_COPY_IMAGE);
    private static final MethodHandle LOADER_CMD_COPY_BUFFER_TO_IMAGE = bindCritical(Vulkan.vkCmdCopyBufferToImage$address(), DESC_CMD_COPY_BUFFER_TO_IMAGE);
    private static final MethodHandle LOADER_CMD_BLIT_IMAGE = bindCritical(Vulkan.vkCmdBlitImage$address(), DESC_CMD_BLIT_IMAGE);
    private static final MethodHandle LOADER_CMD_FILL_BUFFER = bindCritical(Vulkan.vkCmdFillBuffer$address(), DESC_CMD_FILL_BUFFER);
    private static final MethodHandle LOADER_CMD_UPDATE_BUFFER = bindCritical(Vulkan.vkCmdUpdateBuffer$address(), DESC_CMD_UPDATE_BUFFER);
    private static final MethodHandle LOADER_CMD_PIPELINE_BARRIER = bindCritical(Vulkan.vkCmdPipelineBarrier$address(), DESC_CMD_PIPELINE_BARRIER);
    private static final MethodHandle LOADER_CMD_DISPATCH = bindCritical(Vulkan.vkCmdDispatch$address(), DESC_CMD_DISPATCH);
    private static final MethodHandle LOADER_CMD_DISPATCH_INDIRECT = bindCritical(Vulkan.vkCmdDispatchIndirect$address(), DESC_CMD_DISPATCH_INDIRECT);
    private static final MethodHandle LOADER_CMD_RESET_QUERY_POOL = bindCritical(Vulkan.vkCmdResetQueryPool$address(), DESC_CMD_RESET_QUERY_POOL);
    private static final MethodHandle LOADER_CMD_WRITE_TIMESTAMP = bindCritical(Vulkan.vkCmdWriteTimestamp$address(), DESC_CMD_WRITE_TIMESTAMP);

    // Static final MutableCallSites -> HotSpot C2 constant-folds dynamicInvoker() directly into machine calls!
    private static final MutableCallSite CS_BEGIN_CMD = new MutableCallSite(LOADER_BEGIN_CMD);
    private static final MutableCallSite CS_END_CMD = new MutableCallSite(LOADER_END_CMD);
    private static final MutableCallSite CS_RESET_CMD = new MutableCallSite(LOADER_RESET_CMD);
    private static final MutableCallSite CS_RESET_FENCES = new MutableCallSite(LOADER_RESET_FENCES);
    private static final MutableCallSite CS_GET_FENCE_STATUS = new MutableCallSite(LOADER_GET_FENCE_STATUS);
    private static final MutableCallSite CS_GET_SEMAPHORE_COUNTER = new MutableCallSite(LOADER_GET_SEMAPHORE_COUNTER);
    private static final MutableCallSite CS_GET_QUERY_POOL_RESULTS = new MutableCallSite(LOADER_GET_QUERY_POOL_RESULTS);
    private static final MutableCallSite CS_GET_BUFFER_DEVICE_ADDRESS = new MutableCallSite(LOADER_GET_BUFFER_DEVICE_ADDRESS);
    private static final MutableCallSite CS_MAP_MEMORY = new MutableCallSite(LOADER_MAP_MEMORY);
    private static final MutableCallSite CS_UNMAP_MEMORY = new MutableCallSite(LOADER_UNMAP_MEMORY);
    private static final MutableCallSite CS_UPDATE_DESCRIPTOR_SETS = new MutableCallSite(LOADER_UPDATE_DESCRIPTOR_SETS);
    private static final MutableCallSite CS_CMD_BEGIN_RENDER_PASS = new MutableCallSite(LOADER_CMD_BEGIN_RENDER_PASS);
    private static final MutableCallSite CS_CMD_END_RENDER_PASS = new MutableCallSite(LOADER_CMD_END_RENDER_PASS);
    private static final MutableCallSite CS_CMD_BIND_PIPELINE = new MutableCallSite(LOADER_CMD_BIND_PIPELINE);
    private static final MutableCallSite CS_CMD_BIND_DESCRIPTOR_SETS = new MutableCallSite(LOADER_CMD_BIND_DESCRIPTOR_SETS);
    private static final MutableCallSite CS_CMD_PUSH_CONSTANTS = new MutableCallSite(LOADER_CMD_PUSH_CONSTANTS);
    private static final MutableCallSite CS_CMD_BIND_VERTEX_BUFFERS = new MutableCallSite(LOADER_CMD_BIND_VERTEX_BUFFERS);
    private static final MutableCallSite CS_CMD_BIND_INDEX_BUFFER = new MutableCallSite(LOADER_CMD_BIND_INDEX_BUFFER);
    private static final MutableCallSite CS_CMD_DRAW = new MutableCallSite(LOADER_CMD_DRAW);
    private static final MutableCallSite CS_CMD_DRAW_INDEXED = new MutableCallSite(LOADER_CMD_DRAW_INDEXED);
    private static final MutableCallSite CS_CMD_DRAW_INDIRECT = new MutableCallSite(LOADER_CMD_DRAW_INDIRECT);
    private static final MutableCallSite CS_CMD_DRAW_INDEXED_INDIRECT = new MutableCallSite(LOADER_CMD_DRAW_INDEXED_INDIRECT);
    private static final MutableCallSite CS_CMD_DRAW_INDEXED_INDIRECT_COUNT = new MutableCallSite(LOADER_CMD_DRAW_INDEXED_INDIRECT_COUNT);
    private static final MutableCallSite CS_CMD_SET_VIEWPORT = new MutableCallSite(LOADER_CMD_SET_VIEWPORT);
    private static final MutableCallSite CS_CMD_SET_SCISSOR = new MutableCallSite(LOADER_CMD_SET_SCISSOR);
    private static final MutableCallSite CS_CMD_CLEAR_ATTACHMENTS = new MutableCallSite(LOADER_CMD_CLEAR_ATTACHMENTS);
    private static final MutableCallSite CS_CMD_CLEAR_COLOR_IMAGE = new MutableCallSite(LOADER_CMD_CLEAR_COLOR_IMAGE);
    private static final MutableCallSite CS_CMD_COPY_BUFFER = new MutableCallSite(LOADER_CMD_COPY_BUFFER);
    private static final MutableCallSite CS_CMD_COPY_IMAGE = new MutableCallSite(LOADER_CMD_COPY_IMAGE);
    private static final MutableCallSite CS_CMD_COPY_BUFFER_TO_IMAGE = new MutableCallSite(LOADER_CMD_COPY_BUFFER_TO_IMAGE);
    private static final MutableCallSite CS_CMD_BLIT_IMAGE = new MutableCallSite(LOADER_CMD_BLIT_IMAGE);
    private static final MutableCallSite CS_CMD_FILL_BUFFER = new MutableCallSite(LOADER_CMD_FILL_BUFFER);
    private static final MutableCallSite CS_CMD_UPDATE_BUFFER = new MutableCallSite(LOADER_CMD_UPDATE_BUFFER);
    private static final MutableCallSite CS_CMD_PIPELINE_BARRIER = new MutableCallSite(LOADER_CMD_PIPELINE_BARRIER);
    private static final MutableCallSite CS_CMD_DISPATCH = new MutableCallSite(LOADER_CMD_DISPATCH);
    private static final MutableCallSite CS_CMD_DISPATCH_INDIRECT = new MutableCallSite(LOADER_CMD_DISPATCH_INDIRECT);
    private static final MutableCallSite CS_CMD_RESET_QUERY_POOL = new MutableCallSite(LOADER_CMD_RESET_QUERY_POOL);
    private static final MutableCallSite CS_CMD_WRITE_TIMESTAMP = new MutableCallSite(LOADER_CMD_WRITE_TIMESTAMP);

    // Constant-foldable static final dynamicInvokers
    private static final MethodHandle MH_BEGIN_CMD = CS_BEGIN_CMD.dynamicInvoker();
    private static final MethodHandle MH_END_CMD = CS_END_CMD.dynamicInvoker();
    private static final MethodHandle MH_RESET_CMD = CS_RESET_CMD.dynamicInvoker();
    private static final MethodHandle MH_RESET_FENCES = CS_RESET_FENCES.dynamicInvoker();
    private static final MethodHandle MH_GET_FENCE_STATUS = CS_GET_FENCE_STATUS.dynamicInvoker();
    private static final MethodHandle MH_GET_SEMAPHORE_COUNTER = CS_GET_SEMAPHORE_COUNTER.dynamicInvoker();
    private static final MethodHandle MH_GET_QUERY_POOL_RESULTS = CS_GET_QUERY_POOL_RESULTS.dynamicInvoker();
    private static final MethodHandle MH_GET_BUFFER_DEVICE_ADDRESS = CS_GET_BUFFER_DEVICE_ADDRESS.dynamicInvoker();
    private static final MethodHandle MH_MAP_MEMORY = CS_MAP_MEMORY.dynamicInvoker();
    private static final MethodHandle MH_UNMAP_MEMORY = CS_UNMAP_MEMORY.dynamicInvoker();
    private static final MethodHandle MH_UPDATE_DESCRIPTOR_SETS = CS_UPDATE_DESCRIPTOR_SETS.dynamicInvoker();
    private static final MethodHandle MH_CMD_BEGIN_RENDER_PASS = CS_CMD_BEGIN_RENDER_PASS.dynamicInvoker();
    private static final MethodHandle MH_CMD_END_RENDER_PASS = CS_CMD_END_RENDER_PASS.dynamicInvoker();
    private static final MethodHandle MH_CMD_BIND_PIPELINE = CS_CMD_BIND_PIPELINE.dynamicInvoker();
    private static final MethodHandle MH_CMD_BIND_DESCRIPTOR_SETS = CS_CMD_BIND_DESCRIPTOR_SETS.dynamicInvoker();
    private static final MethodHandle MH_CMD_PUSH_CONSTANTS = CS_CMD_PUSH_CONSTANTS.dynamicInvoker();
    private static final MethodHandle MH_CMD_BIND_VERTEX_BUFFERS = CS_CMD_BIND_VERTEX_BUFFERS.dynamicInvoker();
    private static final MethodHandle MH_CMD_BIND_INDEX_BUFFER = CS_CMD_BIND_INDEX_BUFFER.dynamicInvoker();
    private static final MethodHandle MH_CMD_DRAW = CS_CMD_DRAW.dynamicInvoker();
    private static final MethodHandle MH_CMD_DRAW_INDEXED = CS_CMD_DRAW_INDEXED.dynamicInvoker();
    private static final MethodHandle MH_CMD_DRAW_INDIRECT = CS_CMD_DRAW_INDIRECT.dynamicInvoker();
    private static final MethodHandle MH_CMD_DRAW_INDEXED_INDIRECT = CS_CMD_DRAW_INDEXED_INDIRECT.dynamicInvoker();
    private static final MethodHandle MH_CMD_DRAW_INDEXED_INDIRECT_COUNT = CS_CMD_DRAW_INDEXED_INDIRECT_COUNT.dynamicInvoker();
    private static final MethodHandle MH_CMD_SET_VIEWPORT = CS_CMD_SET_VIEWPORT.dynamicInvoker();
    private static final MethodHandle MH_CMD_SET_SCISSOR = CS_CMD_SET_SCISSOR.dynamicInvoker();
    private static final MethodHandle MH_CMD_CLEAR_ATTACHMENTS = CS_CMD_CLEAR_ATTACHMENTS.dynamicInvoker();
    private static final MethodHandle MH_CMD_CLEAR_COLOR_IMAGE = CS_CMD_CLEAR_COLOR_IMAGE.dynamicInvoker();
    private static final MethodHandle MH_CMD_COPY_BUFFER = CS_CMD_COPY_BUFFER.dynamicInvoker();
    private static final MethodHandle MH_CMD_COPY_IMAGE = CS_CMD_COPY_IMAGE.dynamicInvoker();
    private static final MethodHandle MH_CMD_COPY_BUFFER_TO_IMAGE = CS_CMD_COPY_BUFFER_TO_IMAGE.dynamicInvoker();
    private static final MethodHandle MH_CMD_BLIT_IMAGE = CS_CMD_BLIT_IMAGE.dynamicInvoker();
    private static final MethodHandle MH_CMD_FILL_BUFFER = CS_CMD_FILL_BUFFER.dynamicInvoker();
    private static final MethodHandle MH_CMD_UPDATE_BUFFER = CS_CMD_UPDATE_BUFFER.dynamicInvoker();
    private static final MethodHandle MH_CMD_PIPELINE_BARRIER = CS_CMD_PIPELINE_BARRIER.dynamicInvoker();
    private static final MethodHandle MH_CMD_DISPATCH = CS_CMD_DISPATCH.dynamicInvoker();
    private static final MethodHandle MH_CMD_DISPATCH_INDIRECT = CS_CMD_DISPATCH_INDIRECT.dynamicInvoker();
    private static final MethodHandle MH_CMD_RESET_QUERY_POOL = CS_CMD_RESET_QUERY_POOL.dynamicInvoker();
    private static final MethodHandle MH_CMD_WRITE_TIMESTAMP = CS_CMD_WRITE_TIMESTAMP.dynamicInvoker();

    // KHR Ray Tracing extension descriptors (Score 8/10: pure GPU command-buffer recording & device queries)
    private static final FunctionDescriptor DESC_CMD_TRACE_RAYS_KHR = FunctionDescriptor.ofVoid(
            ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG,
            ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG,
            ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT);
    private static final FunctionDescriptor DESC_CMD_BUILD_AS_KHR = FunctionDescriptor.ofVoid(
            ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG);
    private static final FunctionDescriptor DESC_CMD_COPY_AS_KHR = FunctionDescriptor.ofVoid(
            ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG);
    private static final FunctionDescriptor DESC_CMD_WRITE_AS_PROPS_KHR = FunctionDescriptor.ofVoid(
            ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG,
            ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT);
    private static final FunctionDescriptor DESC_GET_AS_BUILD_SIZES_KHR = FunctionDescriptor.ofVoid(
            ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG,
            ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG);
    private static final FunctionDescriptor DESC_GET_AS_DEVICE_ADDR_KHR = FunctionDescriptor.of(
            ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG);
    // EXT Mesh Shader + Vulkan 1.3 Dynamic Rendering descriptors (Tier 3 C2-critical ICD direct dispatch)
    private static final FunctionDescriptor DESC_CMD_DRAW_MESH_TASKS_EXT = FunctionDescriptor.ofVoid(
            ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT);
    private static final FunctionDescriptor DESC_CMD_DRAW_MESH_TASKS_INDIRECT_EXT = FunctionDescriptor.ofVoid(
            ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG,
            ValueLayout.JAVA_INT, ValueLayout.JAVA_INT);
    private static final FunctionDescriptor DESC_CMD_DRAW_MESH_TASKS_INDIRECT_COUNT_EXT = FunctionDescriptor.ofVoid(
            ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG,
            ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT);
    private static final FunctionDescriptor DESC_CMD_BEGIN_RENDERING = FunctionDescriptor.ofVoid(
            ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG);
    private static final FunctionDescriptor DESC_CMD_END_RENDERING = FunctionDescriptor.ofVoid(
            ValueLayout.JAVA_LONG);
    private static final MethodHandle UNBOUND_CMD_TRACE_RAYS_KHR = unboundKhrProc("vkCmdTraceRaysKHR", DESC_CMD_TRACE_RAYS_KHR);
    private static final MethodHandle UNBOUND_CMD_BUILD_AS_KHR = unboundKhrProc("vkCmdBuildAccelerationStructuresKHR", DESC_CMD_BUILD_AS_KHR);
    private static final MethodHandle UNBOUND_CMD_COPY_AS_KHR = unboundKhrProc("vkCmdCopyAccelerationStructureKHR", DESC_CMD_COPY_AS_KHR);
    private static final MethodHandle UNBOUND_CMD_WRITE_AS_PROPS_KHR = unboundKhrProc("vkCmdWriteAccelerationStructuresPropertiesKHR", DESC_CMD_WRITE_AS_PROPS_KHR);
    private static final MethodHandle UNBOUND_GET_AS_BUILD_SIZES_KHR = unboundKhrProc("vkGetAccelerationStructureBuildSizesKHR", DESC_GET_AS_BUILD_SIZES_KHR);
    private static final MethodHandle UNBOUND_GET_AS_DEVICE_ADDR_KHR = unboundKhrProc("vkGetAccelerationStructureDeviceAddressKHR", DESC_GET_AS_DEVICE_ADDR_KHR);
    private static final MethodHandle UNBOUND_CMD_PUSH_DESCRIPTOR_SET_KHR = unboundKhrProc("vkCmdPushDescriptorSetKHR", DESC_CMD_PUSH_DESCRIPTOR_SET_KHR);
    private static final MethodHandle UNBOUND_CMD_DRAW_MESH_TASKS_EXT = unboundKhrProc("vkCmdDrawMeshTasksEXT", DESC_CMD_DRAW_MESH_TASKS_EXT);
    private static final MethodHandle UNBOUND_CMD_DRAW_MESH_TASKS_INDIRECT_EXT = unboundKhrProc("vkCmdDrawMeshTasksIndirectEXT", DESC_CMD_DRAW_MESH_TASKS_INDIRECT_EXT);
    private static final MethodHandle UNBOUND_CMD_DRAW_MESH_TASKS_INDIRECT_COUNT_EXT = unboundKhrProc("vkCmdDrawMeshTasksIndirectCountEXT", DESC_CMD_DRAW_MESH_TASKS_INDIRECT_COUNT_EXT);
    private static final MethodHandle UNBOUND_CMD_BEGIN_RENDERING = unboundKhrProc("vkCmdBeginRendering", DESC_CMD_BEGIN_RENDERING);
    private static final MethodHandle UNBOUND_CMD_END_RENDERING = unboundKhrProc("vkCmdEndRendering", DESC_CMD_END_RENDERING);
    private static final MutableCallSite CS_CMD_TRACE_RAYS_KHR = new MutableCallSite(UNBOUND_CMD_TRACE_RAYS_KHR);
    private static final MutableCallSite CS_CMD_BUILD_AS_KHR = new MutableCallSite(UNBOUND_CMD_BUILD_AS_KHR);
    private static final MutableCallSite CS_CMD_COPY_AS_KHR = new MutableCallSite(UNBOUND_CMD_COPY_AS_KHR);
    private static final MutableCallSite CS_CMD_WRITE_AS_PROPS_KHR = new MutableCallSite(UNBOUND_CMD_WRITE_AS_PROPS_KHR);
    private static final MutableCallSite CS_GET_AS_BUILD_SIZES_KHR = new MutableCallSite(UNBOUND_GET_AS_BUILD_SIZES_KHR);
    private static final MutableCallSite CS_GET_AS_DEVICE_ADDR_KHR = new MutableCallSite(UNBOUND_GET_AS_DEVICE_ADDR_KHR);
    private static final MutableCallSite CS_CMD_PUSH_DESCRIPTOR_SET_KHR = new MutableCallSite(UNBOUND_CMD_PUSH_DESCRIPTOR_SET_KHR);
    private static final MutableCallSite CS_CMD_DRAW_MESH_TASKS_EXT = new MutableCallSite(UNBOUND_CMD_DRAW_MESH_TASKS_EXT);
    private static final MutableCallSite CS_CMD_DRAW_MESH_TASKS_INDIRECT_EXT = new MutableCallSite(UNBOUND_CMD_DRAW_MESH_TASKS_INDIRECT_EXT);
    private static final MutableCallSite CS_CMD_DRAW_MESH_TASKS_INDIRECT_COUNT_EXT = new MutableCallSite(UNBOUND_CMD_DRAW_MESH_TASKS_INDIRECT_COUNT_EXT);
    private static final MutableCallSite CS_CMD_BEGIN_RENDERING = new MutableCallSite(UNBOUND_CMD_BEGIN_RENDERING);
    private static final MutableCallSite CS_CMD_END_RENDERING = new MutableCallSite(UNBOUND_CMD_END_RENDERING);
    private static final MethodHandle MH_CMD_TRACE_RAYS_KHR = CS_CMD_TRACE_RAYS_KHR.dynamicInvoker();
    private static final MethodHandle MH_CMD_BUILD_AS_KHR = CS_CMD_BUILD_AS_KHR.dynamicInvoker();
    private static final MethodHandle MH_CMD_COPY_AS_KHR = CS_CMD_COPY_AS_KHR.dynamicInvoker();
    private static final MethodHandle MH_CMD_WRITE_AS_PROPS_KHR = CS_CMD_WRITE_AS_PROPS_KHR.dynamicInvoker();
    private static final MethodHandle MH_GET_AS_BUILD_SIZES_KHR = CS_GET_AS_BUILD_SIZES_KHR.dynamicInvoker();
    private static final MethodHandle MH_GET_AS_DEVICE_ADDR_KHR = CS_GET_AS_DEVICE_ADDR_KHR.dynamicInvoker();
    private static final MethodHandle MH_CMD_PUSH_DESCRIPTOR_SET_KHR = CS_CMD_PUSH_DESCRIPTOR_SET_KHR.dynamicInvoker();
    private static final MethodHandle MH_CMD_DRAW_MESH_TASKS_EXT = CS_CMD_DRAW_MESH_TASKS_EXT.dynamicInvoker();
    private static final MethodHandle MH_CMD_DRAW_MESH_TASKS_INDIRECT_EXT = CS_CMD_DRAW_MESH_TASKS_INDIRECT_EXT.dynamicInvoker();
    private static final MethodHandle MH_CMD_DRAW_MESH_TASKS_INDIRECT_COUNT_EXT = CS_CMD_DRAW_MESH_TASKS_INDIRECT_COUNT_EXT.dynamicInvoker();
    private static final MethodHandle MH_CMD_BEGIN_RENDERING = CS_CMD_BEGIN_RENDERING.dynamicInvoker();
    private static final MethodHandle MH_CMD_END_RENDERING = CS_CMD_END_RENDERING.dynamicInvoker();
    // Dynamic fallback handles ONLY used if a caller passes an explicit pfn before bindDeviceProcs()
    private static final MethodHandle DYN_CMD_TRACE_RAYS_KHR = bindDynamicCritical(DESC_CMD_TRACE_RAYS_KHR);
    private static final MethodHandle DYN_CMD_BUILD_AS_KHR = bindDynamicCritical(DESC_CMD_BUILD_AS_KHR);
    private static final MethodHandle DYN_CMD_COPY_AS_KHR = bindDynamicCritical(DESC_CMD_COPY_AS_KHR);
    private static final MethodHandle DYN_CMD_WRITE_AS_PROPS_KHR = bindDynamicCritical(DESC_CMD_WRITE_AS_PROPS_KHR);
    private static final MethodHandle DYN_GET_AS_BUILD_SIZES_KHR = bindDynamicCritical(DESC_GET_AS_BUILD_SIZES_KHR);
    private static final MethodHandle DYN_GET_AS_DEVICE_ADDR_KHR = bindDynamicCritical(DESC_GET_AS_DEVICE_ADDR_KHR);
    private static final MethodHandle DYN_CMD_DRAW_MESH_TASKS_EXT = bindDynamicCritical(DESC_CMD_DRAW_MESH_TASKS_EXT);
    private static final int BIT_TRACE_RAYS = 1 << 0;
    private static final int BIT_BUILD_AS = 1 << 1;
    private static final int BIT_COPY_AS = 1 << 2;
    private static final int BIT_WRITE_AS_PROPS = 1 << 3;
    private static final int BIT_GET_AS_BUILD_SIZES = 1 << 4;
    private static final int BIT_GET_AS_DEVICE_ADDR = 1 << 5;
    private static final int BIT_PUSH_DESCRIPTOR = 1 << 6;
    private static final int BIT_MESH_TASKS = 1 << 7;
    private static final int BIT_MESH_TASKS_INDIRECT = 1 << 8;
    private static final int BIT_MESH_TASKS_INDIRECT_COUNT = 1 << 9;
    private static final int BIT_DYNAMIC_RENDERING = 1 << 10;
    private static final MutableCallSite[] ALL_SITES = {
            CS_BEGIN_CMD, CS_END_CMD, CS_RESET_CMD, CS_RESET_FENCES, CS_GET_FENCE_STATUS,
            CS_GET_SEMAPHORE_COUNTER, CS_GET_QUERY_POOL_RESULTS, CS_GET_BUFFER_DEVICE_ADDRESS,
            CS_MAP_MEMORY, CS_UNMAP_MEMORY, CS_UPDATE_DESCRIPTOR_SETS,
            CS_CMD_BEGIN_RENDER_PASS, CS_CMD_END_RENDER_PASS, CS_CMD_BIND_PIPELINE,
            CS_CMD_BIND_DESCRIPTOR_SETS, CS_CMD_PUSH_CONSTANTS, CS_CMD_BIND_VERTEX_BUFFERS,
            CS_CMD_BIND_INDEX_BUFFER, CS_CMD_DRAW, CS_CMD_DRAW_INDEXED, CS_CMD_DRAW_INDIRECT,
            CS_CMD_DRAW_INDEXED_INDIRECT, CS_CMD_DRAW_INDEXED_INDIRECT_COUNT, CS_CMD_SET_VIEWPORT, CS_CMD_SET_SCISSOR,
            CS_CMD_CLEAR_ATTACHMENTS, CS_CMD_CLEAR_COLOR_IMAGE, CS_CMD_COPY_BUFFER, CS_CMD_COPY_IMAGE,
            CS_CMD_COPY_BUFFER_TO_IMAGE, CS_CMD_BLIT_IMAGE, CS_CMD_FILL_BUFFER,
            CS_CMD_UPDATE_BUFFER, CS_CMD_PIPELINE_BARRIER, CS_CMD_DISPATCH,
            CS_CMD_DISPATCH_INDIRECT, CS_CMD_RESET_QUERY_POOL, CS_CMD_WRITE_TIMESTAMP,
            CS_CMD_TRACE_RAYS_KHR, CS_CMD_BUILD_AS_KHR, CS_CMD_COPY_AS_KHR,
            CS_CMD_WRITE_AS_PROPS_KHR, CS_GET_AS_BUILD_SIZES_KHR, CS_GET_AS_DEVICE_ADDR_KHR,
            CS_CMD_PUSH_DESCRIPTOR_SET_KHR,
            CS_CMD_DRAW_MESH_TASKS_EXT, CS_CMD_DRAW_MESH_TASKS_INDIRECT_EXT,
            CS_CMD_DRAW_MESH_TASKS_INDIRECT_COUNT_EXT,
            CS_CMD_BEGIN_RENDERING, CS_CMD_END_RENDERING
    };
    private static volatile int khrBoundMask = 0;

    private static volatile int directIcdBoundCount = 0;

    private static MethodHandle unboundKhrProc(String name, FunctionDescriptor desc) {
        MethodType targetType = desc.toMethodType();
        MethodHandle thrower = MethodHandles.throwException(targetType.returnType(), IllegalStateException.class);
        MethodHandle bound = MethodHandles.insertArguments(
                thrower, 0, new IllegalStateException("Vulkan KHR RT device proc not bound: " + name));
        return MethodHandles.dropArguments(bound, 0, targetType.parameterArray());
    }

    /**
     * Binds all 43 hot device-level Vulkan commands (37 core + 6 KHR Ray Tracing / Acceleration Structure
     * extension procs) straight to the GPU ICD via {@code vkGetDeviceProcAddr} and publishes them
     * atomically through {@link MutableCallSite#syncAll} for HotSpot C2 constant-folding.
     */
    public static int bindDeviceProcs(MemorySegment device, java.lang.foreign.Arena arena) {
        if (device == null || device.equals(MemorySegment.NULL)) return 0;
        int bound = 0;
        bound += bindSite(CS_BEGIN_CMD, device, "vkBeginCommandBuffer", DESC_BEGIN_CMD, arena);
        bound += bindSite(CS_END_CMD, device, "vkEndCommandBuffer", DESC_END_CMD, arena);
        bound += bindSite(CS_RESET_CMD, device, "vkResetCommandBuffer", DESC_RESET_CMD, arena);
        bound += bindSite(CS_RESET_FENCES, device, "vkResetFences", DESC_RESET_FENCES, arena);
        bound += bindSite(CS_GET_FENCE_STATUS, device, "vkGetFenceStatus", DESC_GET_FENCE_STATUS, arena);
        bound += bindSite(CS_GET_SEMAPHORE_COUNTER, device, "vkGetSemaphoreCounterValue", DESC_GET_SEMAPHORE_COUNTER, arena);
        bound += bindSite(CS_GET_QUERY_POOL_RESULTS, device, "vkGetQueryPoolResults", DESC_GET_QUERY_POOL_RESULTS, arena);
        bound += bindSite(CS_GET_BUFFER_DEVICE_ADDRESS, device, "vkGetBufferDeviceAddress", DESC_GET_BUFFER_DEVICE_ADDRESS, arena);
        bound += bindSite(CS_MAP_MEMORY, device, "vkMapMemory", DESC_MAP_MEMORY, arena);
        bound += bindSite(CS_UNMAP_MEMORY, device, "vkUnmapMemory", DESC_UNMAP_MEMORY, arena);
        bound += bindSite(CS_UPDATE_DESCRIPTOR_SETS, device, "vkUpdateDescriptorSets", DESC_UPDATE_DESCRIPTOR_SETS, arena);
        bound += bindSite(CS_CMD_BEGIN_RENDER_PASS, device, "vkCmdBeginRenderPass", DESC_CMD_BEGIN_RENDER_PASS, arena);
        bound += bindSite(CS_CMD_END_RENDER_PASS, device, "vkCmdEndRenderPass", DESC_CMD_END_RENDER_PASS, arena);
        bound += bindSite(CS_CMD_BIND_PIPELINE, device, "vkCmdBindPipeline", DESC_CMD_BIND_PIPELINE, arena);
        bound += bindSite(CS_CMD_BIND_DESCRIPTOR_SETS, device, "vkCmdBindDescriptorSets", DESC_CMD_BIND_DESCRIPTOR_SETS, arena);
        bound += bindSite(CS_CMD_PUSH_CONSTANTS, device, "vkCmdPushConstants", DESC_CMD_PUSH_CONSTANTS, arena);
        bound += bindSite(CS_CMD_BIND_VERTEX_BUFFERS, device, "vkCmdBindVertexBuffers", DESC_CMD_BIND_VERTEX_BUFFERS, arena);
        bound += bindSite(CS_CMD_BIND_INDEX_BUFFER, device, "vkCmdBindIndexBuffer", DESC_CMD_BIND_INDEX_BUFFER, arena);
        bound += bindSite(CS_CMD_DRAW, device, "vkCmdDraw", DESC_CMD_DRAW, arena);
        bound += bindSite(CS_CMD_DRAW_INDEXED, device, "vkCmdDrawIndexed", DESC_CMD_DRAW_INDEXED, arena);
        bound += bindSite(CS_CMD_DRAW_INDIRECT, device, "vkCmdDrawIndirect", DESC_CMD_DRAW_INDIRECT, arena);
        bound += bindSite(CS_CMD_DRAW_INDEXED_INDIRECT, device, "vkCmdDrawIndexedIndirect", DESC_CMD_DRAW_INDEXED_INDIRECT, arena);
        bound += bindSite(CS_CMD_DRAW_INDEXED_INDIRECT_COUNT, device, "vkCmdDrawIndexedIndirectCount", DESC_CMD_DRAW_INDEXED_INDIRECT_COUNT, arena);
        bound += bindSite(CS_CMD_SET_VIEWPORT, device, "vkCmdSetViewport", DESC_CMD_SET_VIEWPORT, arena);
        bound += bindSite(CS_CMD_SET_SCISSOR, device, "vkCmdSetScissor", DESC_CMD_SET_SCISSOR, arena);
        bound += bindSite(CS_CMD_CLEAR_ATTACHMENTS, device, "vkCmdClearAttachments", DESC_CMD_CLEAR_ATTACHMENTS, arena);
        bound += bindSite(CS_CMD_CLEAR_COLOR_IMAGE, device, "vkCmdClearColorImage", DESC_CMD_CLEAR_COLOR_IMAGE, arena);
        bound += bindSite(CS_CMD_COPY_BUFFER, device, "vkCmdCopyBuffer", DESC_CMD_COPY_BUFFER, arena);
        bound += bindSite(CS_CMD_COPY_IMAGE, device, "vkCmdCopyImage", DESC_CMD_COPY_IMAGE, arena);
        bound += bindSite(CS_CMD_COPY_BUFFER_TO_IMAGE, device, "vkCmdCopyBufferToImage", DESC_CMD_COPY_BUFFER_TO_IMAGE, arena);
        bound += bindSite(CS_CMD_BLIT_IMAGE, device, "vkCmdBlitImage", DESC_CMD_BLIT_IMAGE, arena);
        bound += bindSite(CS_CMD_FILL_BUFFER, device, "vkCmdFillBuffer", DESC_CMD_FILL_BUFFER, arena);
        bound += bindSite(CS_CMD_UPDATE_BUFFER, device, "vkCmdUpdateBuffer", DESC_CMD_UPDATE_BUFFER, arena);
        bound += bindSite(CS_CMD_PIPELINE_BARRIER, device, "vkCmdPipelineBarrier", DESC_CMD_PIPELINE_BARRIER, arena);
        bound += bindSite(CS_CMD_DISPATCH, device, "vkCmdDispatch", DESC_CMD_DISPATCH, arena);
        bound += bindSite(CS_CMD_DISPATCH_INDIRECT, device, "vkCmdDispatchIndirect", DESC_CMD_DISPATCH_INDIRECT, arena);
        bound += bindSite(CS_CMD_RESET_QUERY_POOL, device, "vkCmdResetQueryPool", DESC_CMD_RESET_QUERY_POOL, arena);
        bound += bindSite(CS_CMD_WRITE_TIMESTAMP, device, "vkCmdWriteTimestamp", DESC_CMD_WRITE_TIMESTAMP, arena);

        int khrMask = 0;
        if (bindSite(CS_CMD_TRACE_RAYS_KHR, device, "vkCmdTraceRaysKHR", DESC_CMD_TRACE_RAYS_KHR, arena) == 1) {
            bound++;
            khrMask |= BIT_TRACE_RAYS;
        }
        if (bindSite(CS_CMD_BUILD_AS_KHR, device, "vkCmdBuildAccelerationStructuresKHR", DESC_CMD_BUILD_AS_KHR, arena) == 1) {
            bound++;
            khrMask |= BIT_BUILD_AS;
        }
        if (bindSite(CS_CMD_COPY_AS_KHR, device, "vkCmdCopyAccelerationStructureKHR", DESC_CMD_COPY_AS_KHR, arena) == 1) {
            bound++;
            khrMask |= BIT_COPY_AS;
        }
        if (bindSite(CS_CMD_WRITE_AS_PROPS_KHR, device, "vkCmdWriteAccelerationStructuresPropertiesKHR", DESC_CMD_WRITE_AS_PROPS_KHR, arena) == 1) {
            bound++;
            khrMask |= BIT_WRITE_AS_PROPS;
        }
        if (bindSite(CS_GET_AS_BUILD_SIZES_KHR, device, "vkGetAccelerationStructureBuildSizesKHR", DESC_GET_AS_BUILD_SIZES_KHR, arena) == 1) {
            bound++;
            khrMask |= BIT_GET_AS_BUILD_SIZES;
        }
        if (bindSite(CS_GET_AS_DEVICE_ADDR_KHR, device, "vkGetAccelerationStructureDeviceAddressKHR", DESC_GET_AS_DEVICE_ADDR_KHR, arena) == 1) {
            bound++;
            khrMask |= BIT_GET_AS_DEVICE_ADDR;
        }
        if (bindSite(CS_CMD_PUSH_DESCRIPTOR_SET_KHR, device, "vkCmdPushDescriptorSet", DESC_CMD_PUSH_DESCRIPTOR_SET_KHR, arena) == 1
                || bindSite(CS_CMD_PUSH_DESCRIPTOR_SET_KHR, device, "vkCmdPushDescriptorSetKHR", DESC_CMD_PUSH_DESCRIPTOR_SET_KHR, arena) == 1) {
            bound++;
            khrMask |= BIT_PUSH_DESCRIPTOR;
        }
        if (bindSite(CS_CMD_DRAW_MESH_TASKS_EXT, device, "vkCmdDrawMeshTasksEXT", DESC_CMD_DRAW_MESH_TASKS_EXT, arena) == 1) {
            bound++;
            khrMask |= BIT_MESH_TASKS;
        }
        if (bindSite(CS_CMD_DRAW_MESH_TASKS_INDIRECT_EXT, device, "vkCmdDrawMeshTasksIndirectEXT", DESC_CMD_DRAW_MESH_TASKS_INDIRECT_EXT, arena) == 1) {
            bound++;
            khrMask |= BIT_MESH_TASKS_INDIRECT;
        }
        if (bindSite(CS_CMD_DRAW_MESH_TASKS_INDIRECT_COUNT_EXT, device, "vkCmdDrawMeshTasksIndirectCountEXT", DESC_CMD_DRAW_MESH_TASKS_INDIRECT_COUNT_EXT, arena) == 1) {
            bound++;
            khrMask |= BIT_MESH_TASKS_INDIRECT_COUNT;
        }
        int dynBegin = bindSite(CS_CMD_BEGIN_RENDERING, device, "vkCmdBeginRendering", DESC_CMD_BEGIN_RENDERING, arena);
        if (dynBegin == 0) {
            dynBegin = bindSite(CS_CMD_BEGIN_RENDERING, device, "vkCmdBeginRenderingKHR", DESC_CMD_BEGIN_RENDERING, arena);
        }
        int dynEnd = bindSite(CS_CMD_END_RENDERING, device, "vkCmdEndRendering", DESC_CMD_END_RENDERING, arena);
        if (dynEnd == 0) {
            dynEnd = bindSite(CS_CMD_END_RENDERING, device, "vkCmdEndRenderingKHR", DESC_CMD_END_RENDERING, arena);
        }
        if (dynBegin == 1 && dynEnd == 1) {
            bound += 2;
            khrMask |= BIT_DYNAMIC_RENDERING;
        }

        MutableCallSite.syncAll(ALL_SITES);
        khrBoundMask = khrMask;
        directIcdBoundCount = bound;
        return bound;
    }

    private static int bindSite(MutableCallSite site, MemorySegment device, String name,
                                FunctionDescriptor desc, java.lang.foreign.Arena arena) {
        MethodHandle h = resolveIcd(device, name, desc, arena);
        if (h != null) {
            site.setTarget(h);
            return 1;
        }
        return 0;
    }

    public static void resetDeviceProcs() {
        CS_BEGIN_CMD.setTarget(LOADER_BEGIN_CMD);
        CS_END_CMD.setTarget(LOADER_END_CMD);
        CS_RESET_CMD.setTarget(LOADER_RESET_CMD);
        CS_RESET_FENCES.setTarget(LOADER_RESET_FENCES);
        CS_GET_FENCE_STATUS.setTarget(LOADER_GET_FENCE_STATUS);
        CS_GET_SEMAPHORE_COUNTER.setTarget(LOADER_GET_SEMAPHORE_COUNTER);
        CS_GET_QUERY_POOL_RESULTS.setTarget(LOADER_GET_QUERY_POOL_RESULTS);
        CS_GET_BUFFER_DEVICE_ADDRESS.setTarget(LOADER_GET_BUFFER_DEVICE_ADDRESS);
        CS_MAP_MEMORY.setTarget(LOADER_MAP_MEMORY);
        CS_UNMAP_MEMORY.setTarget(LOADER_UNMAP_MEMORY);
        CS_UPDATE_DESCRIPTOR_SETS.setTarget(LOADER_UPDATE_DESCRIPTOR_SETS);
        CS_CMD_BEGIN_RENDER_PASS.setTarget(LOADER_CMD_BEGIN_RENDER_PASS);
        CS_CMD_END_RENDER_PASS.setTarget(LOADER_CMD_END_RENDER_PASS);
        CS_CMD_BIND_PIPELINE.setTarget(LOADER_CMD_BIND_PIPELINE);
        CS_CMD_BIND_DESCRIPTOR_SETS.setTarget(LOADER_CMD_BIND_DESCRIPTOR_SETS);
        CS_CMD_PUSH_CONSTANTS.setTarget(LOADER_CMD_PUSH_CONSTANTS);
        CS_CMD_BIND_VERTEX_BUFFERS.setTarget(LOADER_CMD_BIND_VERTEX_BUFFERS);
        CS_CMD_BIND_INDEX_BUFFER.setTarget(LOADER_CMD_BIND_INDEX_BUFFER);
        CS_CMD_DRAW.setTarget(LOADER_CMD_DRAW);
        CS_CMD_DRAW_INDEXED.setTarget(LOADER_CMD_DRAW_INDEXED);
        CS_CMD_DRAW_INDIRECT.setTarget(LOADER_CMD_DRAW_INDIRECT);
        CS_CMD_DRAW_INDEXED_INDIRECT.setTarget(LOADER_CMD_DRAW_INDEXED_INDIRECT);
        CS_CMD_DRAW_INDEXED_INDIRECT_COUNT.setTarget(LOADER_CMD_DRAW_INDEXED_INDIRECT_COUNT);
        CS_CMD_SET_VIEWPORT.setTarget(LOADER_CMD_SET_VIEWPORT);
        CS_CMD_SET_SCISSOR.setTarget(LOADER_CMD_SET_SCISSOR);
        CS_CMD_CLEAR_ATTACHMENTS.setTarget(LOADER_CMD_CLEAR_ATTACHMENTS);
        CS_CMD_CLEAR_COLOR_IMAGE.setTarget(LOADER_CMD_CLEAR_COLOR_IMAGE);
        CS_CMD_COPY_BUFFER.setTarget(LOADER_CMD_COPY_BUFFER);
        CS_CMD_COPY_IMAGE.setTarget(LOADER_CMD_COPY_IMAGE);
        CS_CMD_COPY_BUFFER_TO_IMAGE.setTarget(LOADER_CMD_COPY_BUFFER_TO_IMAGE);
        CS_CMD_BLIT_IMAGE.setTarget(LOADER_CMD_BLIT_IMAGE);
        CS_CMD_FILL_BUFFER.setTarget(LOADER_CMD_FILL_BUFFER);
        CS_CMD_UPDATE_BUFFER.setTarget(LOADER_CMD_UPDATE_BUFFER);
        CS_CMD_PIPELINE_BARRIER.setTarget(LOADER_CMD_PIPELINE_BARRIER);
        CS_CMD_DISPATCH.setTarget(LOADER_CMD_DISPATCH);
        CS_CMD_DISPATCH_INDIRECT.setTarget(LOADER_CMD_DISPATCH_INDIRECT);
        CS_CMD_RESET_QUERY_POOL.setTarget(LOADER_CMD_RESET_QUERY_POOL);
        CS_CMD_WRITE_TIMESTAMP.setTarget(LOADER_CMD_WRITE_TIMESTAMP);
        CS_CMD_TRACE_RAYS_KHR.setTarget(UNBOUND_CMD_TRACE_RAYS_KHR);
        CS_CMD_BUILD_AS_KHR.setTarget(UNBOUND_CMD_BUILD_AS_KHR);
        CS_CMD_COPY_AS_KHR.setTarget(UNBOUND_CMD_COPY_AS_KHR);
        CS_CMD_WRITE_AS_PROPS_KHR.setTarget(UNBOUND_CMD_WRITE_AS_PROPS_KHR);
        CS_GET_AS_BUILD_SIZES_KHR.setTarget(UNBOUND_GET_AS_BUILD_SIZES_KHR);
        CS_GET_AS_DEVICE_ADDR_KHR.setTarget(UNBOUND_GET_AS_DEVICE_ADDR_KHR);
        CS_CMD_PUSH_DESCRIPTOR_SET_KHR.setTarget(UNBOUND_CMD_PUSH_DESCRIPTOR_SET_KHR);
        CS_CMD_DRAW_MESH_TASKS_EXT.setTarget(UNBOUND_CMD_DRAW_MESH_TASKS_EXT);
        CS_CMD_DRAW_MESH_TASKS_INDIRECT_EXT.setTarget(UNBOUND_CMD_DRAW_MESH_TASKS_INDIRECT_EXT);
        CS_CMD_DRAW_MESH_TASKS_INDIRECT_COUNT_EXT.setTarget(UNBOUND_CMD_DRAW_MESH_TASKS_INDIRECT_COUNT_EXT);
        CS_CMD_BEGIN_RENDERING.setTarget(UNBOUND_CMD_BEGIN_RENDERING);
        CS_CMD_END_RENDERING.setTarget(UNBOUND_CMD_END_RENDERING);
        MutableCallSite.syncAll(ALL_SITES);
        khrBoundMask = 0;
        directIcdBoundCount = 0;
    }

    public static int getDirectIcdBoundCount() {
        return directIcdBoundCount;
    }

    public static int getKhrRtBoundCount() {
        return Integer.bitCount(khrBoundMask);
    }

    public static boolean isKhrRayTracingBound() {
        int allKhr = BIT_TRACE_RAYS | BIT_BUILD_AS | BIT_COPY_AS
                | BIT_WRITE_AS_PROPS | BIT_GET_AS_BUILD_SIZES | BIT_GET_AS_DEVICE_ADDR;
        return (khrBoundMask & allKhr) == allKhr;
    }

    public static int getTotalFastCallSiteCount() {
        return ALL_SITES.length;
    }

    private static MethodHandle resolveIcd(MemorySegment device, String name, FunctionDescriptor desc, java.lang.foreign.Arena arena) {
        try {
            MemorySegment pfn = VulkanDlssUpscaler.getInstance().invokeInterposedGetDeviceProcAddr(device, arena.allocateFrom(name));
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

    public static int getFenceStatus(long device, long fence) {
        try {
            return (int) MH_GET_FENCE_STATUS.invokeExact(device, fence);
        } catch (Throwable t) {
            throw new RuntimeException(t);
        }
    }

    public static int getSemaphoreCounterValue(long device, long semaphore, long pValue) {
        try {
            return (int) MH_GET_SEMAPHORE_COUNTER.invokeExact(device, semaphore, pValue);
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

    public static void updateDescriptorSets(long device, int writeCount, long pWrites, int copyCount, long pCopies) {
        try {
            MH_UPDATE_DESCRIPTOR_SETS.invokeExact(device, writeCount, pWrites, copyCount, pCopies);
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

    public static void cmdDraw(long cmd, int vertexCount, int instanceCount, int firstVertex, int firstInstance) {
        try {
            MH_CMD_DRAW.invokeExact(cmd, vertexCount, instanceCount, firstVertex, firstInstance);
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

    public static void cmdDrawIndirect(long cmd, long buffer, long offset, int drawCount, int stride) {
        try {
            MH_CMD_DRAW_INDIRECT.invokeExact(cmd, buffer, offset, drawCount, stride);
        } catch (Throwable t) {
            throw new RuntimeException(t);
        }
    }

    public static void cmdDrawIndexedIndirect(long cmd, long buffer, long offset, int drawCount, int stride) {
        try {
            MH_CMD_DRAW_INDEXED_INDIRECT.invokeExact(cmd, buffer, offset, drawCount, stride);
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

    public static void cmdClearColorImage(long cmd, long image, int imageLayout, long pColor, int rangeCount, long pRanges) {
        try {
            MH_CMD_CLEAR_COLOR_IMAGE.invokeExact(cmd, image, imageLayout, pColor, rangeCount, pRanges);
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

    public static void cmdCopyBufferToImage(long cmd, long srcBuffer, long dstImage, int dstImageLayout,
                                            int regionCount, long pRegions) {
        try {
            MH_CMD_COPY_BUFFER_TO_IMAGE.invokeExact(cmd, srcBuffer, dstImage, dstImageLayout, regionCount, pRegions);
        } catch (Throwable t) {
            throw new RuntimeException(t);
        }
    }

    public static void cmdBlitImage(long cmd, long srcImage, int srcLayout, long dstImage, int dstLayout,
                                    int regionCount, long pRegions, int filter) {
        try {
            MH_CMD_BLIT_IMAGE.invokeExact(cmd, srcImage, srcLayout, dstImage, dstLayout, regionCount, pRegions, filter);
        } catch (Throwable t) {
            throw new RuntimeException(t);
        }
    }

    public static void cmdFillBuffer(long cmd, long dstBuffer, long dstOffset, long size, int data) {
        try {
            MH_CMD_FILL_BUFFER.invokeExact(cmd, dstBuffer, dstOffset, size, data);
        } catch (Throwable t) {
            throw new RuntimeException(t);
        }
    }

    public static void cmdUpdateBuffer(long cmd, long dstBuffer, long dstOffset, long dataSize, long pData) {
        try {
            MH_CMD_UPDATE_BUFFER.invokeExact(cmd, dstBuffer, dstOffset, dataSize, pData);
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

    public static void cmdDispatchIndirect(long cmd, long buffer, long offset) {
        try {
            MH_CMD_DISPATCH_INDIRECT.invokeExact(cmd, buffer, offset);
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

    public static void cmdTraceRaysKHR(long cmd,
                                       long pRaygen, long pMiss, long pHit, long pCallable,
                                       int width, int height, int depth) {
        try {
            MH_CMD_TRACE_RAYS_KHR.invokeExact(
                    cmd, pRaygen, pMiss, pHit, pCallable, width, height, depth);
        } catch (Throwable t) {
            if (t instanceof RuntimeException re) throw re;
            throw new RuntimeException(t);
        }
    }

    public static void cmdTraceRaysKHR(MemorySegment pfnTraceRays, long cmd,
                                       long pRaygen, long pMiss, long pHit, long pCallable,
                                       int width, int height, int depth) {
        if ((khrBoundMask & BIT_TRACE_RAYS) != 0) {
            cmdTraceRaysKHR(cmd, pRaygen, pMiss, pHit, pCallable, width, height, depth);
            return;
        }
        try {
            DYN_CMD_TRACE_RAYS_KHR.invokeExact(
                    pfnTraceRays, cmd, pRaygen, pMiss, pHit, pCallable, width, height, depth);
        } catch (Throwable t) {
            throw new RuntimeException(t);
        }
    }

    public static void cmdBuildAccelerationStructuresKHR(long cmd, int infoCount,
                                                         long pInfos, long ppBuildRangeInfos) {
        try {
            MH_CMD_BUILD_AS_KHR.invokeExact(cmd, infoCount, pInfos, ppBuildRangeInfos);
        } catch (Throwable t) {
            if (t instanceof RuntimeException re) throw re;
            throw new RuntimeException(t);
        }
    }

    public static void cmdBuildAccelerationStructuresKHR(MemorySegment pfnBuildAs, long cmd,
                                                         int infoCount, long pInfos, long ppBuildRangeInfos) {
        if ((khrBoundMask & BIT_BUILD_AS) != 0) {
            cmdBuildAccelerationStructuresKHR(cmd, infoCount, pInfos, ppBuildRangeInfos);
            return;
        }
        try {
            DYN_CMD_BUILD_AS_KHR.invokeExact(pfnBuildAs, cmd, infoCount, pInfos, ppBuildRangeInfos);
        } catch (Throwable t) {
            throw new RuntimeException(t);
        }
    }

    public static void cmdCopyAccelerationStructureKHR(long cmd, long pCopyInfo) {
        try {
            MH_CMD_COPY_AS_KHR.invokeExact(cmd, pCopyInfo);
        } catch (Throwable t) {
            if (t instanceof RuntimeException re) throw re;
            throw new RuntimeException(t);
        }
    }

    public static void cmdCopyAccelerationStructureKHR(MemorySegment pfnCopyAs, long cmd, long pCopyInfo) {
        if ((khrBoundMask & BIT_COPY_AS) != 0) {
            cmdCopyAccelerationStructureKHR(cmd, pCopyInfo);
            return;
        }
        try {
            DYN_CMD_COPY_AS_KHR.invokeExact(pfnCopyAs, cmd, pCopyInfo);
        } catch (Throwable t) {
            throw new RuntimeException(t);
        }
    }

    public static void cmdWriteAccelerationStructuresPropertiesKHR(
            long cmd, int asCount, long pAccelerationStructures,
            int queryType, long queryPool, int firstQuery) {
        try {
            MH_CMD_WRITE_AS_PROPS_KHR.invokeExact(
                    cmd, asCount, pAccelerationStructures, queryType, queryPool, firstQuery);
        } catch (Throwable t) {
            if (t instanceof RuntimeException re) throw re;
            throw new RuntimeException(t);
        }
    }

    public static void cmdWriteAccelerationStructuresPropertiesKHR(
            MemorySegment pfnWriteProps, long cmd, int asCount, long pAccelerationStructures,
            int queryType, long queryPool, int firstQuery) {
        if ((khrBoundMask & BIT_WRITE_AS_PROPS) != 0) {
            cmdWriteAccelerationStructuresPropertiesKHR(
                    cmd, asCount, pAccelerationStructures, queryType, queryPool, firstQuery);
            return;
        }
        try {
            DYN_CMD_WRITE_AS_PROPS_KHR.invokeExact(
                    pfnWriteProps, cmd, asCount, pAccelerationStructures, queryType, queryPool, firstQuery);
        } catch (Throwable t) {
            throw new RuntimeException(t);
        }
    }

    public static void getAccelerationStructureBuildSizesKHR(
            long device, int buildType, long pBuildInfo, long pMaxPrimitiveCounts, long pSizeInfo) {
        try {
            MH_GET_AS_BUILD_SIZES_KHR.invokeExact(
                    device, buildType, pBuildInfo, pMaxPrimitiveCounts, pSizeInfo);
        } catch (Throwable t) {
            if (t instanceof RuntimeException re) throw re;
            throw new RuntimeException(t);
        }
    }

    public static void getAccelerationStructureBuildSizesKHR(
            MemorySegment pfnGetBuildSizes, long device, int buildType,
            long pBuildInfo, long pMaxPrimitiveCounts, long pSizeInfo) {
        if ((khrBoundMask & BIT_GET_AS_BUILD_SIZES) != 0) {
            getAccelerationStructureBuildSizesKHR(
                    device, buildType, pBuildInfo, pMaxPrimitiveCounts, pSizeInfo);
            return;
        }
        try {
            DYN_GET_AS_BUILD_SIZES_KHR.invokeExact(
                    pfnGetBuildSizes, device, buildType, pBuildInfo, pMaxPrimitiveCounts, pSizeInfo);
        } catch (Throwable t) {
            throw new RuntimeException(t);
        }
    }

    public static long getAccelerationStructureDeviceAddressKHR(long device, long pInfo) {
        try {
            return (long) MH_GET_AS_DEVICE_ADDR_KHR.invokeExact(device, pInfo);
        } catch (Throwable t) {
            if (t instanceof RuntimeException re) throw re;
            throw new RuntimeException(t);
        }
    }

    public static boolean isPushDescriptorBound() {
        return (khrBoundMask & BIT_PUSH_DESCRIPTOR) != 0;
    }

    public static boolean isMeshTasksBound() {
        return (khrBoundMask & BIT_MESH_TASKS) != 0;
    }

    public static boolean isMeshTasksIndirectBound() {
        return (khrBoundMask & BIT_MESH_TASKS_INDIRECT) != 0;
    }

    public static boolean isMeshTasksIndirectCountBound() {
        return (khrBoundMask & BIT_MESH_TASKS_INDIRECT_COUNT) != 0;
    }

    public static boolean isDynamicRenderingBound() {
        return (khrBoundMask & BIT_DYNAMIC_RENDERING) != 0;
    }

    public static void cmdDrawMeshTasksEXT(long cmd, int groupCountX, int groupCountY, int groupCountZ) {
        try {
            MH_CMD_DRAW_MESH_TASKS_EXT.invokeExact(cmd, groupCountX, groupCountY, groupCountZ);
        } catch (Throwable t) {
            if (t instanceof RuntimeException re) throw re;
            throw new RuntimeException(t);
        }
    }

    public static void cmdDrawMeshTasksEXT(MemorySegment pfn, long cmd, int groupCountX, int groupCountY, int groupCountZ) {
        if ((khrBoundMask & BIT_MESH_TASKS) != 0) {
            cmdDrawMeshTasksEXT(cmd, groupCountX, groupCountY, groupCountZ);
            return;
        }
        try {
            DYN_CMD_DRAW_MESH_TASKS_EXT.invokeExact(pfn, cmd, groupCountX, groupCountY, groupCountZ);
        } catch (Throwable t) {
            throw new RuntimeException(t);
        }
    }

    public static void cmdDrawMeshTasksIndirectEXT(long cmd, long buffer, long offset, int drawCount, int stride) {
        try {
            MH_CMD_DRAW_MESH_TASKS_INDIRECT_EXT.invokeExact(cmd, buffer, offset, drawCount, stride);
        } catch (Throwable t) {
            if (t instanceof RuntimeException re) throw re;
            throw new RuntimeException(t);
        }
    }

    public static void cmdDrawMeshTasksIndirectCountEXT(
            long cmd, long buffer, long offset, long countBuffer, long countOffset, int maxDrawCount, int stride) {
        try {
            MH_CMD_DRAW_MESH_TASKS_INDIRECT_COUNT_EXT.invokeExact(
                    cmd, buffer, offset, countBuffer, countOffset, maxDrawCount, stride);
        } catch (Throwable t) {
            if (t instanceof RuntimeException re) throw re;
            throw new RuntimeException(t);
        }
    }

    public static void cmdBeginRendering(long cmd, long pRenderingInfo) {
        try {
            MH_CMD_BEGIN_RENDERING.invokeExact(cmd, pRenderingInfo);
        } catch (Throwable t) {
            if (t instanceof RuntimeException re) throw re;
            throw new RuntimeException(t);
        }
    }

    public static void cmdEndRendering(long cmd) {
        try {
            MH_CMD_END_RENDERING.invokeExact(cmd);
        } catch (Throwable t) {
            if (t instanceof RuntimeException re) throw re;
            throw new RuntimeException(t);
        }
    }

    public static void cmdDrawIndexedIndirectCount(long cmd, long buffer, long offset,
                                                   long countBuffer, long countBufferOffset,
                                                   int maxDrawCount, int stride) {
        try {
            MH_CMD_DRAW_INDEXED_INDIRECT_COUNT.invokeExact(
                    cmd, buffer, offset, countBuffer, countBufferOffset, maxDrawCount, stride);
        } catch (Throwable t) {
            throw new RuntimeException(t);
        }
    }

    public static void cmdPushDescriptorSetKHR(long cmd, int pipelineBindPoint, long layout,
                                               int set, int descriptorWriteCount, long pDescriptorWrites) {
        try {
            MH_CMD_PUSH_DESCRIPTOR_SET_KHR.invokeExact(
                    cmd, pipelineBindPoint, layout, set, descriptorWriteCount, pDescriptorWrites);
        } catch (Throwable t) {
            throw new RuntimeException(t);
        }
    }

    public static long getAccelerationStructureDeviceAddressKHR(MemorySegment pfnGetAddr, long device, long pInfo) {
        if ((khrBoundMask & BIT_GET_AS_DEVICE_ADDR) != 0) {
            return getAccelerationStructureDeviceAddressKHR(device, pInfo);
        }
        try {
            return (long) DYN_GET_AS_DEVICE_ADDR_KHR.invokeExact(pfnGetAddr, device, pInfo);
        } catch (Throwable t) {
            throw new RuntimeException(t);
        }
    }
}
