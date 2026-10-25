package net.chiretallyn.jing_zero.vulkan;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexFormatElement;
import net.chiretallyn.vulkan.*;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.joml.Matrix4f;

import java.lang.foreign.Arena;
import java.lang.foreign.MemoryLayout;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

/**
 * Bare-Metal Vulkan 1.4 Draw Dispatcher & Dynamic Vertex/Index Streaming Engine (Zero OpenGL).
 * <p>
 * Directly captures Blaze3D RenderedBuffer submissions from BufferUploader, translates
 * vertex layouts into standard 36-byte packed Vulkan vertices (vec3 pos, vec4 color, vec2 uv),
 * writes them into host-coherent memory, and flushes them via native vkCmdDrawIndexed.
 */
public final class VulkanDrawBridge {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-Vulkan");
    private static final VulkanDrawBridge INSTANCE = new VulkanDrawBridge();

    public static VulkanDrawBridge getInstance() {
        return INSTANCE;
    }

    public static final long VERTEX_BUFFER_CAPACITY = 16L * 1024L * 1024L; // 16 MB
    public static final long INDEX_BUFFER_CAPACITY = 8L * 1024L * 1024L;   // 8 MB

    private MemorySegment device = MemorySegment.NULL;
    private MemorySegment physicalDevice = MemorySegment.NULL;

    // Host-visible mapped streaming buffers
    private MemorySegment vertexBuffer = MemorySegment.NULL;
    private MemorySegment vertexMemory = MemorySegment.NULL;
    private MemorySegment mappedVertices = MemorySegment.NULL;

    private MemorySegment indexBuffer = MemorySegment.NULL;
    private MemorySegment indexMemory = MemorySegment.NULL;
    private MemorySegment mappedIndices = MemorySegment.NULL;

    private long currentVertexOffset = 0L; // count of vertices
    private long currentIndexOffset = 0L;  // count of 32-bit indices

    private final List<DrawBatch> recordedBatches = new ArrayList<>();
    private final float[] tempMvp = new float[16];

    public record DrawBatch(int firstIndex, int indexCount, int vertexOffset, float[] mvp, int textureId) {}

    private VulkanDrawBridge() {}

    public synchronized void init(MemorySegment device, MemorySegment physicalDevice) {
        this.device = device;
        this.physicalDevice = physicalDevice;

        allocateBuffers();
        LOGGER.info("[VulkanDrawBridge] Initialized dynamic streaming buffers (16MB VBO, 8MB IBO).");
    }

    private void allocateBuffers() {
        destroyBuffers();

        try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
            MemorySegment vkAlloc = net.chiretallyn.jing_zero.memory.TbbVulkanCallbacks.callbacksSegment();

            // 1. Allocate Vertex Buffer (USAGE: VERTEX_BUFFER_BIT = 128)
            long vboSize = VERTEX_BUFFER_CAPACITY;
            MemorySegment vboInfo = VkBufferCreateInfo.allocate(arena);
            VkBufferCreateInfo.sType(vboInfo, Vulkan.VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO());
            VkBufferCreateInfo.pNext(vboInfo, MemorySegment.NULL);
            VkBufferCreateInfo.flags(vboInfo, 0);
            VkBufferCreateInfo.size(vboInfo, vboSize);
            VkBufferCreateInfo.usage(vboInfo, 128 /* VK_BUFFER_USAGE_VERTEX_BUFFER_BIT */);
            VkBufferCreateInfo.sharingMode(vboInfo, 0 /* VK_SHARING_MODE_EXCLUSIVE */);

            MemorySegment pVbo = arena.allocate(Vulkan.C_POINTER);
            int res = Vulkan.vkCreateBuffer(device, vboInfo, vkAlloc, pVbo);
            if (res != Vulkan.VK_SUCCESS()) throw new IllegalStateException("vkCreateBuffer VBO failed: " + res);
            this.vertexBuffer = MemorySegment.ofAddress(pVbo.get(ValueLayout.JAVA_LONG, 0));

            MemorySegment vboReqs = VkMemoryRequirements.allocate(arena);
            Vulkan.vkGetBufferMemoryRequirements(device, this.vertexBuffer, vboReqs);
            int vboMemType = findMemoryType(VkMemoryRequirements.memoryTypeBits(vboReqs), 2 /* HOST_VISIBLE */ | 4 /* HOST_COHERENT */);

            MemorySegment vboAllocInfo = VkMemoryAllocateInfo.allocate(arena);
            VkMemoryAllocateInfo.sType(vboAllocInfo, Vulkan.VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO());
            VkMemoryAllocateInfo.pNext(vboAllocInfo, MemorySegment.NULL);
            VkMemoryAllocateInfo.allocationSize(vboAllocInfo, VkMemoryRequirements.size(vboReqs));
            VkMemoryAllocateInfo.memoryTypeIndex(vboAllocInfo, vboMemType);

            MemorySegment pVboMem = arena.allocate(Vulkan.C_POINTER);
            res = Vulkan.vkAllocateMemory(device, vboAllocInfo, vkAlloc, pVboMem);
            if (res != Vulkan.VK_SUCCESS()) throw new IllegalStateException("vkAllocateMemory VBO failed: " + res);
            this.vertexMemory = MemorySegment.ofAddress(pVboMem.get(ValueLayout.JAVA_LONG, 0));
            Vulkan.vkBindBufferMemory(device, this.vertexBuffer, this.vertexMemory, 0L);

            MemorySegment pVboData = arena.allocate(Vulkan.C_POINTER);
            Vulkan.vkMapMemory(device, this.vertexMemory, 0L, vboSize, 0, pVboData);
            this.mappedVertices = MemorySegment.ofAddress(pVboData.get(ValueLayout.JAVA_LONG, 0)).reinterpret(vboSize);

            // 2. Allocate Index Buffer (USAGE: INDEX_BUFFER_BIT = 64)
            long iboSize = INDEX_BUFFER_CAPACITY;
            MemorySegment iboInfo = VkBufferCreateInfo.allocate(arena);
            VkBufferCreateInfo.sType(iboInfo, Vulkan.VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO());
            VkBufferCreateInfo.pNext(iboInfo, MemorySegment.NULL);
            VkBufferCreateInfo.flags(iboInfo, 0);
            VkBufferCreateInfo.size(iboInfo, iboSize);
            VkBufferCreateInfo.usage(iboInfo, 64 /* VK_BUFFER_USAGE_INDEX_BUFFER_BIT */);
            VkBufferCreateInfo.sharingMode(iboInfo, 0 /* VK_SHARING_MODE_EXCLUSIVE */);

            MemorySegment pIbo = arena.allocate(Vulkan.C_POINTER);
            res = Vulkan.vkCreateBuffer(device, iboInfo, vkAlloc, pIbo);
            if (res != Vulkan.VK_SUCCESS()) throw new IllegalStateException("vkCreateBuffer IBO failed: " + res);
            this.indexBuffer = MemorySegment.ofAddress(pIbo.get(ValueLayout.JAVA_LONG, 0));

            MemorySegment iboReqs = VkMemoryRequirements.allocate(arena);
            Vulkan.vkGetBufferMemoryRequirements(device, this.indexBuffer, iboReqs);
            int iboMemType = findMemoryType(VkMemoryRequirements.memoryTypeBits(iboReqs), 2 /* HOST_VISIBLE */ | 4 /* HOST_COHERENT */);

            MemorySegment iboAllocInfo = VkMemoryAllocateInfo.allocate(arena);
            VkMemoryAllocateInfo.sType(iboAllocInfo, Vulkan.VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO());
            VkMemoryAllocateInfo.pNext(iboAllocInfo, MemorySegment.NULL);
            VkMemoryAllocateInfo.allocationSize(iboAllocInfo, VkMemoryRequirements.size(iboReqs));
            VkMemoryAllocateInfo.memoryTypeIndex(iboAllocInfo, iboMemType);

            MemorySegment pIboMem = arena.allocate(Vulkan.C_POINTER);
            res = Vulkan.vkAllocateMemory(device, iboAllocInfo, vkAlloc, pIboMem);
            if (res != Vulkan.VK_SUCCESS()) throw new IllegalStateException("vkAllocateMemory IBO failed: " + res);
            this.indexMemory = MemorySegment.ofAddress(pIboMem.get(ValueLayout.JAVA_LONG, 0));
            Vulkan.vkBindBufferMemory(device, this.indexBuffer, this.indexMemory, 0L);

            MemorySegment pIboData = arena.allocate(Vulkan.C_POINTER);
            Vulkan.vkMapMemory(device, this.indexMemory, 0L, iboSize, 0, pIboData);
            this.mappedIndices = MemorySegment.ofAddress(pIboData.get(ValueLayout.JAVA_LONG, 0)).reinterpret(iboSize);
        }
    }

    private int findMemoryType(int typeFilter, int properties) {
        try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
            MemorySegment memProps = VkPhysicalDeviceMemoryProperties.allocate(arena);
            Vulkan.vkGetPhysicalDeviceMemoryProperties(physicalDevice, memProps);

            int typeCount = VkPhysicalDeviceMemoryProperties.memoryTypeCount(memProps);
            MemorySegment memTypes = VkPhysicalDeviceMemoryProperties.memoryTypes(memProps);

            for (int i = 0; i < typeCount; i++) {
                if ((typeFilter & (1 << i)) != 0) {
                    MemorySegment typeSlice = VkMemoryType.asSlice(memTypes, i);
                    int flags = VkMemoryType.propertyFlags(typeSlice);
                    if ((flags & properties) == properties) {
                        return i;
                    }
                }
            }
        }
        return -1;
    }

    /**
     * Intercepts and records a Blaze3D RenderedBuffer batch into Vulkan mapped memory.
     */
    public synchronized void recordDraw(BufferBuilder.RenderedBuffer renderedBuffer, Matrix4f mvp) {
        recordDraw(renderedBuffer, mvp, 0);
    }

    /**
     * Intercepts and records a Blaze3D RenderedBuffer batch with associated texture into Vulkan mapped memory.
     */
    public synchronized void recordDraw(BufferBuilder.RenderedBuffer renderedBuffer, Matrix4f mvp, int textureId) {
        if (renderedBuffer == null || renderedBuffer.isEmpty()) return;
        if (device.equals(MemorySegment.NULL) || mappedVertices == null || mappedVertices.equals(MemorySegment.NULL)) {
            VulkanContext ctx = VulkanContext.getInstance();
            if (ctx.isInitialized()) {
                init(ctx.getDevice(), ctx.getPhysicalDeviceInfo().device());
            } else {
                return;
            }
        }

        BufferBuilder.DrawState drawState = renderedBuffer.drawState();
        int vertexCount = drawState.vertexCount();
        int indexCount = drawState.indexCount();
        if (vertexCount <= 0) return;

        // Check buffer capacity
        if ((currentVertexOffset + vertexCount) * 36L > VERTEX_BUFFER_CAPACITY ||
            (currentIndexOffset + Math.max(indexCount, vertexCount * 6L / 4L)) * 4L > INDEX_BUFFER_CAPACITY) {
            LOGGER.warn("[VulkanDrawBridge] Buffer overflow protection triggered, skipping batch.");
            return;
        }

        VertexFormat format = drawState.format();
        int posOffset = -1;
        int colorOffset = -1;
        int uvOffset = -1;

        List<VertexFormatElement> elements = format.getElements();
        for (int i = 0; i < elements.size(); i++) {
            VertexFormatElement elem = elements.get(i);
            if (elem.getUsage() == VertexFormatElement.Usage.POSITION) {
                posOffset = format.getOffset(i);
            } else if (elem.getUsage() == VertexFormatElement.Usage.COLOR) {
                colorOffset = format.getOffset(i);
            } else if (elem.getUsage() == VertexFormatElement.Usage.UV && elem.getIndex() == 0) {
                uvOffset = format.getOffset(i);
            }
        }

        int srcStride = format.getVertexSize();
        ByteBuffer srcBuf = renderedBuffer.vertexBuffer();
        int baseVertIndex = (int) currentVertexOffset;

        int bufCap = srcBuf.capacity();

        // 1. Unpack & write 36-byte vertices (pos:12, color:16, uv:8)
        for (int v = 0; v < vertexCount; v++) {
            int srcBase = v * srcStride;
            float x = (posOffset >= 0 && srcBase + posOffset + 12 <= bufCap) ? srcBuf.getFloat(srcBase + posOffset) : 0f;
            float y = (posOffset >= 0 && srcBase + posOffset + 12 <= bufCap) ? srcBuf.getFloat(srcBase + posOffset + 4) : 0f;
            float z = (posOffset >= 0 && srcBase + posOffset + 12 <= bufCap) ? srcBuf.getFloat(srcBase + posOffset + 8) : 0f;

            float r = 1.0f, g = 1.0f, b = 1.0f, a = 1.0f;
            if (colorOffset >= 0 && srcBase + colorOffset + 4 <= bufCap) {
                r = (srcBuf.get(srcBase + colorOffset) & 0xFF) / 255.0f;
                g = (srcBuf.get(srcBase + colorOffset + 1) & 0xFF) / 255.0f;
                b = (srcBuf.get(srcBase + colorOffset + 2) & 0xFF) / 255.0f;
                a = (srcBuf.get(srcBase + colorOffset + 3) & 0xFF) / 255.0f;
            }

            float u = (uvOffset >= 0 && srcBase + uvOffset + 8 <= bufCap) ? srcBuf.getFloat(srcBase + uvOffset) : 0f;
            float vertV = (uvOffset >= 0 && srcBase + uvOffset + 8 <= bufCap) ? srcBuf.getFloat(srcBase + uvOffset + 4) : 0f;

            long dstBase = (currentVertexOffset + v) * 36L;
            mappedVertices.set(ValueLayout.JAVA_FLOAT, dstBase, x);
            mappedVertices.set(ValueLayout.JAVA_FLOAT, dstBase + 4L, y);
            mappedVertices.set(ValueLayout.JAVA_FLOAT, dstBase + 8L, z);
            mappedVertices.set(ValueLayout.JAVA_FLOAT, dstBase + 12L, r);
            mappedVertices.set(ValueLayout.JAVA_FLOAT, dstBase + 16L, g);
            mappedVertices.set(ValueLayout.JAVA_FLOAT, dstBase + 20L, b);
            mappedVertices.set(ValueLayout.JAVA_FLOAT, dstBase + 24L, a);
            mappedVertices.set(ValueLayout.JAVA_FLOAT, dstBase + 28L, u);
            mappedVertices.set(ValueLayout.JAVA_FLOAT, dstBase + 32L, vertV);
        }

        // 2. Unpack & write 32-bit indices
        int batchFirstIndex = (int) currentIndexOffset;
        int finalIndexCount = 0;

        if (drawState.sequentialIndex() || drawState.mode() == VertexFormat.Mode.QUADS) {
            int quadCount = vertexCount / 4;
            for (int q = 0; q < quadCount; q++) {
                int b = baseVertIndex + q * 4;
                long idxBase = (currentIndexOffset + q * 6L) * 4L;
                mappedIndices.set(ValueLayout.JAVA_INT, idxBase, b);
                mappedIndices.set(ValueLayout.JAVA_INT, idxBase + 4L, b + 1);
                mappedIndices.set(ValueLayout.JAVA_INT, idxBase + 8L, b + 2);
                mappedIndices.set(ValueLayout.JAVA_INT, idxBase + 12L, b + 2);
                mappedIndices.set(ValueLayout.JAVA_INT, idxBase + 16L, b + 3);
                mappedIndices.set(ValueLayout.JAVA_INT, idxBase + 20L, b);
            }
            finalIndexCount = quadCount * 6;
        } else if (indexCount > 0) {
            ByteBuffer idxBuf = renderedBuffer.indexBuffer();
            finalIndexCount = indexCount;
            if (drawState.indexType() == VertexFormat.IndexType.SHORT) {
                for (int i = 0; i < indexCount; i++) {
                    int idx = baseVertIndex + (idxBuf.getShort(i * 2) & 0xFFFF);
                    mappedIndices.set(ValueLayout.JAVA_INT, (currentIndexOffset + i) * 4L, idx);
                }
            } else {
                for (int i = 0; i < indexCount; i++) {
                    int idx = baseVertIndex + idxBuf.getInt(i * 4);
                    mappedIndices.set(ValueLayout.JAVA_INT, (currentIndexOffset + i) * 4L, idx);
                }
            }
        } else {
            // Direct non-indexed vertices
            for (int i = 0; i < vertexCount; i++) {
                mappedIndices.set(ValueLayout.JAVA_INT, (currentIndexOffset + i) * 4L, baseVertIndex + i);
            }
            finalIndexCount = vertexCount;
        }

        // 3. Record Batch
        int effectiveTexId = 0;
        if (uvOffset >= 0) {
            effectiveTexId = textureId;
            if (effectiveTexId <= 0) {
                try {
                    effectiveTexId = com.mojang.blaze3d.systems.RenderSystem.getShaderTexture(0);
                } catch (Throwable ignored) {}
            }
            if (effectiveTexId <= 0) {
                effectiveTexId = net.chiretallyn.jing_zero.vulkan.texture.VulkanTextureManager.getInstance().getBoundTexture();
            }
        }
        float[] mvpFloats = new float[16];
        mvp.get(mvpFloats);
        recordedBatches.add(new DrawBatch(batchFirstIndex, finalIndexCount, 0, mvpFloats, effectiveTexId));

        currentVertexOffset += vertexCount;
        currentIndexOffset += finalIndexCount;
    }

    /**
     * Flushes all recorded draw batches inside a native VkRenderPass and transitions swapchain image to PRESENT.
     */
    public synchronized void flush(MemorySegment cmd, int imageIndex, int width, int height) {
        VulkanGraphicsPipeline pipe = VulkanGraphicsPipeline.getInstance();
        if (!pipe.isInitialized() || pipe.getFramebuffer(imageIndex).equals(MemorySegment.NULL)) {
            return;
        }

        try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
            try {
                // 1. Begin Render Pass (Hardware Clear to Cyberpunk Dark Background #0F111A)
                MemorySegment beginInfo = VkRenderPassBeginInfo.allocate(arena);
                VkRenderPassBeginInfo.sType(beginInfo, Vulkan.VK_STRUCTURE_TYPE_RENDER_PASS_BEGIN_INFO());
                VkRenderPassBeginInfo.pNext(beginInfo, MemorySegment.NULL);
                VkRenderPassBeginInfo.renderPass(beginInfo, pipe.getRenderPass());
                VkRenderPassBeginInfo.framebuffer(beginInfo, pipe.getFramebuffer(imageIndex));

                MemorySegment renderArea = VkRenderPassBeginInfo.renderArea(beginInfo);
                MemorySegment raOffset = VkRect2D.offset(renderArea);
                VkOffset2D.x(raOffset, 0);
                VkOffset2D.y(raOffset, 0);
                MemorySegment raExtent = VkRect2D.extent(renderArea);
                VkExtent2D.width(raExtent, width);
                VkExtent2D.height(raExtent, height);

                MemorySegment clearValue = VkClearValue.allocate(arena);
                MemorySegment clearColor = VkClearValue.color(clearValue);
                VkClearColorValue.float32(clearColor, 0, 0.058f);
                VkClearColorValue.float32(clearColor, 1, 0.066f);
                VkClearColorValue.float32(clearColor, 2, 0.102f);
                VkClearColorValue.float32(clearColor, 3, 1.0f);

                VkRenderPassBeginInfo.clearValueCount(beginInfo, 1);
                VkRenderPassBeginInfo.pClearValues(beginInfo, clearValue);

                Vulkan.vkCmdBeginRenderPass(cmd, beginInfo, 0 /* VK_SUBPASS_CONTENTS_INLINE */);

                // 2. Set Dynamic Viewport & Scissor (Negative height flips coordinate space matching Minecraft GL)
                MemorySegment viewport = VkViewport.allocate(arena);
                VkViewport.x(viewport, 0.0f);
                VkViewport.y(viewport, (float) height);
                VkViewport.width(viewport, (float) width);
                VkViewport.height(viewport, -(float) height);
                VkViewport.minDepth(viewport, 0.0f);
                VkViewport.maxDepth(viewport, 1.0f);
                Vulkan.vkCmdSetViewport(cmd, 0, 1, viewport);

                MemorySegment scissor = VkRect2D.allocate(arena);
                MemorySegment scOffset = VkRect2D.offset(scissor);
                VkOffset2D.x(scOffset, 0);
                VkOffset2D.y(scOffset, 0);
                MemorySegment scExtent = VkRect2D.extent(scissor);
                VkExtent2D.width(scExtent, width);
                VkExtent2D.height(scExtent, height);
                Vulkan.vkCmdSetScissor(cmd, 0, 1, scissor);

                // 3. Render Batches
                if (!recordedBatches.isEmpty()) {
                    Vulkan.vkCmdBindPipeline(cmd, 0 /* VK_PIPELINE_BIND_POINT_GRAPHICS */, pipe.getPipeline());

                    MemorySegment pBuffers = arena.allocate(ValueLayout.JAVA_LONG);
                    pBuffers.set(ValueLayout.JAVA_LONG, 0, vertexBuffer.address());

                    MemorySegment pOffsets = arena.allocate(ValueLayout.JAVA_LONG);
                    pOffsets.set(ValueLayout.JAVA_LONG, 0, 0L);

                    Vulkan.vkCmdBindVertexBuffers(cmd, 0, 1, pBuffers, pOffsets);
                    Vulkan.vkCmdBindIndexBuffer(cmd, indexBuffer, 0L, 1 /* VK_INDEX_TYPE_UINT32 */);

                    net.chiretallyn.jing_zero.vulkan.texture.VulkanTextureManager texMgr =
                            net.chiretallyn.jing_zero.vulkan.texture.VulkanTextureManager.getInstance();
                    MemorySegment defaultSet = texMgr.getDefaultDescriptorSet();
                    MemorySegment currentBoundSet = MemorySegment.NULL;

                    // 80 bytes: 16 floats MVP (64 bytes) + hasTexture (4 bytes int) + padding (12 bytes)
                    MemorySegment pPushValues = arena.allocate(MemoryLayout.sequenceLayout(20, ValueLayout.JAVA_FLOAT));

                    for (DrawBatch batch : recordedBatches) {
                        for (int i = 0; i < 16; i++) {
                            pPushValues.setAtIndex(ValueLayout.JAVA_FLOAT, i, batch.mvp[i]);
                        }

                        MemorySegment targetSet = defaultSet;
                        int hasTex = 0;
                        if (batch.textureId() > 0) {
                            if (texMgr.hasTexture(batch.textureId())) {
                                targetSet = texMgr.getDescriptorSet(batch.textureId());
                                hasTex = 1;
                            } else {
                                targetSet = defaultSet;
                                hasTex = 1;
                            }
                        }

                        if (!targetSet.equals(currentBoundSet) && !targetSet.equals(MemorySegment.NULL)) {
                            MemorySegment pSets = arena.allocate(ValueLayout.JAVA_LONG);
                            pSets.set(ValueLayout.JAVA_LONG, 0, targetSet.address());
                            Vulkan.vkCmdBindDescriptorSets(cmd, 0 /* VK_PIPELINE_BIND_POINT_GRAPHICS */,
                                    pipe.getPipelineLayout(), 0, 1, pSets, 0, MemorySegment.NULL);
                            currentBoundSet = targetSet;
                        }

                        pPushValues.setAtIndex(ValueLayout.JAVA_INT, 16, hasTex);

                        Vulkan.vkCmdPushConstants(cmd, pipe.getPipelineLayout(),
                                1 /* VK_SHADER_STAGE_VERTEX_BIT */ | 16 /* VK_SHADER_STAGE_FRAGMENT_BIT */,
                                0, 80, pPushValues);
                        Vulkan.vkCmdDrawIndexed(cmd, batch.indexCount, 1, batch.firstIndex, batch.vertexOffset, 0);
                    }
                }

                // 4. End Render Pass (Automatically transitions image to VK_IMAGE_LAYOUT_PRESENT_SRC_KHR)
                Vulkan.vkCmdEndRenderPass(cmd);
            } finally {
                // 5. Reset frame state
                currentVertexOffset = 0L;
                currentIndexOffset = 0L;
                recordedBatches.clear();
            }
        }
    }

    public synchronized void destroyBuffers() {
        if (!device.equals(MemorySegment.NULL)) {
            MemorySegment vkAlloc = net.chiretallyn.jing_zero.memory.TbbVulkanCallbacks.callbacksSegment();
            if (!mappedVertices.equals(MemorySegment.NULL)) {
                Vulkan.vkUnmapMemory(device, vertexMemory);
                mappedVertices = MemorySegment.NULL;
            }
            if (!vertexBuffer.equals(MemorySegment.NULL)) {
                Vulkan.vkDestroyBuffer(device, vertexBuffer, vkAlloc);
                Vulkan.vkFreeMemory(device, vertexMemory, vkAlloc);
                vertexBuffer = MemorySegment.NULL;
                vertexMemory = MemorySegment.NULL;
            }

            if (!mappedIndices.equals(MemorySegment.NULL)) {
                Vulkan.vkUnmapMemory(device, indexMemory);
                mappedIndices = MemorySegment.NULL;
            }
            if (!indexBuffer.equals(MemorySegment.NULL)) {
                Vulkan.vkDestroyBuffer(device, indexBuffer, vkAlloc);
                Vulkan.vkFreeMemory(device, indexMemory, vkAlloc);
                indexBuffer = MemorySegment.NULL;
                indexMemory = MemorySegment.NULL;
            }
        }
    }
}
