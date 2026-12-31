package net.chiretallyn.jing_zero.vulkan;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexFormatElement;
import net.chiretallyn.vulkan.*;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import net.chiretallyn.jing_zero.math.GpuDataVectorAccelerator;
import net.chiretallyn.jing_zero.math.MklMath;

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

    public static final long VERTEX_BUFFER_CAPACITY = 128L * 1024L * 1024L; // Default baseline per frame slot
    public static final long INDEX_BUFFER_CAPACITY = 32L * 1024L * 1024L;  // Default baseline per frame slot
    // Reserve tail headroom so fullscreen HWRT composite + Skia overlay quads NEVER fail on Blaze3D overflow!
    private static final long FULLSCREEN_HEADROOM_VERTS = 64L;
    private static final long FULLSCREEN_HEADROOM_INDICES = 96L;
    private volatile long activeVertexBufferCapacity = VERTEX_BUFFER_CAPACITY;
    private volatile long activeIndexBufferCapacity = INDEX_BUFFER_CAPACITY;
    private static final int FRAME_SLOTS = VulkanContext.MAX_FRAMES_IN_FLIGHT;
    // Column-major Vulkan Z-remap matrix: z_vk = 0.5 * z_gl + 0.5 (translate(0,0,0.5) * scale(1,1,0.5))
    private static final float[] VK_Z_REMAP_COL = {
            1.0f, 0.0f, 0.0f, 0.0f,
            0.0f, 1.0f, 0.0f, 0.0f,
            0.0f, 0.0f, 0.5f, 0.0f,
            0.0f, 0.0f, 0.5f, 1.0f
    };

    private MemorySegment device = MemorySegment.NULL;
    private MemorySegment physicalDevice = MemorySegment.NULL;

    // Double-buffered host/ReBAR mapped streaming slots
    private final net.chiretallyn.jing_zero.memory.VulkanVramCleaner.VulkanBufferCarrier[] vertexCarriers =
            new net.chiretallyn.jing_zero.memory.VulkanVramCleaner.VulkanBufferCarrier[FRAME_SLOTS];
    private final net.chiretallyn.jing_zero.memory.VulkanVramCleaner.VulkanBufferCarrier[] indexCarriers =
            new net.chiretallyn.jing_zero.memory.VulkanVramCleaner.VulkanBufferCarrier[FRAME_SLOTS];
    private final MemorySegment[] slotMappedVertices = new MemorySegment[FRAME_SLOTS];
    private final MemorySegment[] slotMappedIndices = new MemorySegment[FRAME_SLOTS];
    private final long[] slotRebarBytes = new long[FRAME_SLOTS];
    private final boolean[] slotUsedRebar = new boolean[FRAME_SLOTS];
    private int activeSlot = 0;

    // Active aliases for current frame slot
    private MemorySegment vertexBuffer = MemorySegment.NULL;
    private MemorySegment mappedVertices = MemorySegment.NULL;
    private MemorySegment indexBuffer = MemorySegment.NULL;
    private MemorySegment mappedIndices = MemorySegment.NULL;

    private long currentVertexOffset = 0L; // count of vertices
    private long currentIndexOffset = 0L;  // count of 32-bit indices

    // Live Blaze3D pipeline state synchronized via GlStateManagerMixin
    private volatile boolean stateBlendEnabled = true;
    private volatile boolean stateAdditiveBlend = false;
    private volatile boolean stateDepthTest = false;
    private volatile boolean stateDepthWrite = false;
    private volatile int stateDepthCompareOp = 3; // VK_COMPARE_OP_LESS_OR_EQUAL
    private volatile boolean statePolygonOffset = false;
    private volatile boolean stateScissorEnabled = false;
    private volatile int stateScissorX = 0;
    private volatile int stateScissorY = 0;
    private volatile int stateScissorW = 0;
    private volatile int stateScissorH = 0;
    private volatile boolean worldRenderPhase = false;
    private static final byte BATCH_FLAG_FLUSH_MESHLETS = 4;
    private static final byte BATCH_FLAG_PRE_WORLD_DEPTH_CLEAR = 8;
    private final long startTimeNanos = System.nanoTime();
    private volatile boolean worldPhaseSeenThisFrame = false;
    private boolean meshletMarkerEmittedThisFrame = false;
    private net.chiretallyn.jing_zero.memory.VulkanVramCleaner.VulkanImageCarrier offscreenDepthCarrier = null;

    // Zero-GC Structure-of-Arrays (SoA) batch pool with automatic consecutive draw-call coalescing
    private int batchCapacity = 2048;
    private int batchCount = 0;
    private int rawRecordedDrawsThisFrame = 0;
    private int[] batchFirstIndex = new int[batchCapacity];
    private int[] batchIndexCount = new int[batchCapacity];
    private int[] batchVertexOffset = new int[batchCapacity];
    private float[] batchMvp16 = new float[batchCapacity * 16];
    private float[] batchColorMod4 = new float[batchCapacity * 4];
    private int[] batchTextureId = new int[batchCapacity];
    private int[] batchPipelineKey = new int[batchCapacity];
    private int[] batchShaderMode = new int[batchCapacity];
    private float[] batchAlphaCutout = new float[batchCapacity];
    private int offscreenDepthW = 0;
    private int[] batchTargetFboTexId = new int[batchCapacity]; // 0 = swapchain, >0 = offscreen RenderTarget color texId
    private int offscreenDepthH = 0;

    private static final byte BATCH_FLAG_DEPTH_CLEAR = 1;
    private static final byte BATCH_FLAG_VERTEX_BUFFER = 2;
    private static final byte BATCH_FLAG_WORLD_OR_VIEWMODEL = 16;
    private static final byte BATCH_FLAG_GUI_ITEM = 32;
    private byte[] batchFlags = new byte[batchCapacity]; // bit 0 = isDepthClear, bit 1 = isVertexBufferBatch, bit 2 = flushMeshlets, bit 3 = preWorldDepthClear
    private int[] batchOffscreenSeq = new int[batchCapacity];
    private boolean[] batchScissorEnabled = new boolean[batchCapacity];
    private int[] batchScissorX = new int[batchCapacity];
    private int[] batchScissorY = new int[batchCapacity];
    private int[] batchScissorW = new int[batchCapacity];
    private int[] batchScissorH = new int[batchCapacity];

    private final float[] tempMvp = new float[16];
    private final float[] tempColorMod = new float[4];
    private final float[] tempRawMvp = new float[16];
    private final float[] tempMeshletVp = new float[16];
    private int overflowSkipCount = 0;
    private volatile boolean recordingVertexBuffer = false;
    private volatile boolean skiaOverlayActive = false;
    private volatile int skiaGaneshOverlayTexId = 0;
    private volatile long skiaGaneshOverlayImageAddr = 0L;
    private volatile boolean guiItemPbrActive = false;
    private volatile boolean leftSwapchainInColorAttachment = false;

    // Persistent TBBMalloc-backed command recording structs (ZERO per-frame Arena allocation in flush()!)
    private final Arena persistentFlushArena = net.chiretallyn.jing_zero.memory.TbbArena.ofShared();
    private final MemorySegment pRenderPassBegin;
    private final MemorySegment pClearValues;
    private final MemorySegment pViewport;
    private final MemorySegment pScissor;
    private final MemorySegment pClearAtt;
    private final MemorySegment pClearRect;
    private final MemorySegment pVboBind;
    private final MemorySegment pVboOffset;
    private final MemorySegment pDescSetPtr;
    private final MemorySegment pPushConstants;

    public void setRecordingVertexBuffer(boolean recording) {
        this.recordingVertexBuffer = recording;
    }

    public void setSkiaOverlayActive(boolean active) {
        this.skiaOverlayActive = active;
    }

    public void setSkiaGaneshOverlay(int texId, long imageAddr) {
        this.skiaGaneshOverlayTexId = texId;
        this.skiaGaneshOverlayImageAddr = imageAddr;
    }

    public void setGuiItemPbrActive(boolean active) {
        this.guiItemPbrActive = active;
    }

    public boolean consumeLeftSwapchainInColorAttachment() {
        boolean val = this.leftSwapchainInColorAttachment;
        this.leftSwapchainInColorAttachment = false;
        return val;
    }

    private VulkanDrawBridge() {
        this.pRenderPassBegin = VkRenderPassBeginInfo.allocate(persistentFlushArena);
        this.pClearValues = VkClearValue.allocateArray(2, persistentFlushArena);
        MemorySegment clearColor = VkClearValue.color(VkClearValue.asSlice(pClearValues, 0));
        VkClearColorValue.float32(clearColor, 0, 0.058f);
        VkClearColorValue.float32(clearColor, 1, 0.066f);
        VkClearColorValue.float32(clearColor, 2, 0.102f);
        VkClearColorValue.float32(clearColor, 3, 1.0f);
        MemorySegment clearDepth = VkClearValue.depthStencil(VkClearValue.asSlice(pClearValues, 1));
        VkClearDepthStencilValue.depth(clearDepth, 1.0f);
        VkClearDepthStencilValue.stencil(clearDepth, 0);
        VkRenderPassBeginInfo.sType(pRenderPassBegin, Vulkan.VK_STRUCTURE_TYPE_RENDER_PASS_BEGIN_INFO());
        VkRenderPassBeginInfo.pNext(pRenderPassBegin, MemorySegment.NULL);
        VkRenderPassBeginInfo.clearValueCount(pRenderPassBegin, 2);
        VkRenderPassBeginInfo.pClearValues(pRenderPassBegin, pClearValues);

        this.pViewport = VkViewport.allocate(persistentFlushArena);
        VkViewport.x(pViewport, 0.0f);
        VkViewport.minDepth(pViewport, 0.0f);
        VkViewport.maxDepth(pViewport, 1.0f);

        this.pScissor = VkRect2D.allocate(persistentFlushArena);
        VkOffset2D.x(VkRect2D.offset(pScissor), 0);
        VkOffset2D.y(VkRect2D.offset(pScissor), 0);

        this.pClearAtt = VkClearAttachment.allocate(persistentFlushArena);
        VkClearAttachment.aspectMask(pClearAtt, 2 /* VK_IMAGE_ASPECT_DEPTH_BIT */);
        VkClearAttachment.colorAttachment(pClearAtt, 0);
        MemorySegment attDepthVal = VkClearValue.depthStencil(VkClearAttachment.clearValue(pClearAtt));
        VkClearDepthStencilValue.depth(attDepthVal, 1.0f);
        VkClearDepthStencilValue.stencil(attDepthVal, 0);

        this.pClearRect = VkClearRect.allocate(persistentFlushArena);
        MemorySegment crRect = VkClearRect.rect(pClearRect);
        VkOffset2D.x(VkRect2D.offset(crRect), 0);
        VkOffset2D.y(VkRect2D.offset(crRect), 0);
        VkClearRect.baseArrayLayer(pClearRect, 0);
        VkClearRect.layerCount(pClearRect, 1);

        this.pVboBind = persistentFlushArena.allocate(ValueLayout.JAVA_LONG);
        this.pVboOffset = persistentFlushArena.allocate(ValueLayout.JAVA_LONG);
        this.pVboOffset.set(ValueLayout.JAVA_LONG, 0L, 0L);
        this.pDescSetPtr = persistentFlushArena.allocate(ValueLayout.JAVA_LONG);
        this.pPushConstants = persistentFlushArena.allocate(MemoryLayout.sequenceLayout(24, ValueLayout.JAVA_FLOAT));
    }

    private void ensureBatchCapacity(int needed) {
        if (needed <= batchCapacity) return;
        int newCap = Math.max(needed, batchCapacity * 2);
        batchFirstIndex = java.util.Arrays.copyOf(batchFirstIndex, newCap);
        batchIndexCount = java.util.Arrays.copyOf(batchIndexCount, newCap);
        batchVertexOffset = java.util.Arrays.copyOf(batchVertexOffset, newCap);
        batchMvp16 = java.util.Arrays.copyOf(batchMvp16, newCap * 16);
        batchColorMod4 = java.util.Arrays.copyOf(batchColorMod4, newCap * 4);
        batchTextureId = java.util.Arrays.copyOf(batchTextureId, newCap);
        batchPipelineKey = java.util.Arrays.copyOf(batchPipelineKey, newCap);
        batchShaderMode = java.util.Arrays.copyOf(batchShaderMode, newCap);
        batchAlphaCutout = java.util.Arrays.copyOf(batchAlphaCutout, newCap);
        batchFlags = java.util.Arrays.copyOf(batchFlags, newCap);
        batchTargetFboTexId = java.util.Arrays.copyOf(batchTargetFboTexId, newCap);
        batchOffscreenSeq = java.util.Arrays.copyOf(batchOffscreenSeq, newCap);
        batchScissorEnabled = java.util.Arrays.copyOf(batchScissorEnabled, newCap);
        batchScissorX = java.util.Arrays.copyOf(batchScissorX, newCap);
        batchScissorY = java.util.Arrays.copyOf(batchScissorY, newCap);
        batchScissorW = java.util.Arrays.copyOf(batchScissorW, newCap);
        batchScissorH = java.util.Arrays.copyOf(batchScissorH, newCap);
        batchCapacity = newCap;
    }

    private static boolean arraysEqualRange(float[] a, int aOff, float[] b, int bOff, int len) {
        for (int i = 0; i < len; i++) {
            if (Float.floatToRawIntBits(a[aOff + i]) != Float.floatToRawIntBits(b[bOff + i])) {
                return false;
            }
        }
        return true;
    }

    public synchronized void init(MemorySegment device, MemorySegment physicalDevice) {
        this.device = device;
        this.physicalDevice = physicalDevice;
        this.activeVertexBufferCapacity = net.chiretallyn.jing_zero.memory.VulkanVramCleaner.computeDynamicDrawBridgeVertexBytes();
        this.activeIndexBufferCapacity = net.chiretallyn.jing_zero.memory.VulkanVramCleaner.computeDynamicDrawBridgeIndexBytes();

        allocateBuffers();
        int rebarCount = 0;
        for (boolean r : slotUsedRebar) if (r) rebarCount++;
        LOGGER.info("[VulkanDrawBridge] Initialized {}x double-buffered streaming slots ({}MB VBO, {}MB IBO/slot, rebarSlots={}/{}).",
                FRAME_SLOTS, activeVertexBufferCapacity / (1024L * 1024L), activeIndexBufferCapacity / (1024L * 1024L),
                rebarCount, FRAME_SLOTS);
    }

    public void setBlendEnabled(boolean enabled) {
        this.stateBlendEnabled = enabled;
        if (!enabled) {
            this.stateAdditiveBlend = false;
        }
    }

    public void setBlendFactors(int srcFactor, int dstFactor) {
        // GL_ONE = 1 triggers additive blending only when dstFactor == 1 and srcFactor is ONE (1) or SRC_ALPHA (770)
        this.stateAdditiveBlend = (dstFactor == 1 && (srcFactor == 1 || srcFactor == 770));
    }

    public void setDepthTestEnabled(boolean enabled) {
        this.stateDepthTest = enabled;
    }

    public void setDepthWriteEnabled(boolean enabled) {
        this.stateDepthWrite = enabled;
    }

    public void setPolygonOffsetEnabled(boolean enabled) {
        this.statePolygonOffset = enabled;
    }

    public void setScissorEnabled(boolean enabled) {
        this.stateScissorEnabled = enabled;
    }

    public void setScissorBox(int x, int y, int width, int height) {
        this.stateScissorX = x;
        this.stateScissorY = y;
        this.stateScissorW = Math.max(0, width);
        this.stateScissorH = Math.max(0, height);
    }

    public void setWorldRenderPhase(boolean active) {
        this.worldRenderPhase = active;
        if (active) {
            this.worldPhaseSeenThisFrame = true;
        }
    }

    public void setDepthFunc(int glDepthFunc) {
        this.stateDepthCompareOp = switch (glDepthFunc) {
            case 512 /* GL_NEVER */    -> 0;
            case 513 /* GL_LESS */     -> 1;
            case 514 /* GL_EQUAL */    -> 2;
            case 515 /* GL_LEQUAL */   -> 3;
            case 516 /* GL_GREATER */  -> 4;
            case 517 /* GL_NOTEQUAL */ -> 5;
            case 518 /* GL_GEQUAL */   -> 6;
            case 519 /* GL_ALWAYS */   -> 7;
            default -> 3;
        };
    }

    public synchronized void recordClearMask(int glMask) {
        if (worldRenderPhase) {
            return;
        }
        if ((glMask & 0x0100 /* GL_DEPTH_BUFFER_BIT */) != 0) {
            ensureBatchCapacity(batchCount + 1);
            int idx = batchCount++;
            batchFirstIndex[idx] = 0;
            batchIndexCount[idx] = 0;
            batchVertexOffset[idx] = 0;
            batchTextureId[idx] = 0;
            batchPipelineKey[idx] = 0;
            batchShaderMode[idx] = 0;
            batchAlphaCutout[idx] = 0f;
            batchFlags[idx] = worldPhaseSeenThisFrame
                    ? BATCH_FLAG_DEPTH_CLEAR
                    : (byte) (BATCH_FLAG_DEPTH_CLEAR | BATCH_FLAG_PRE_WORLD_DEPTH_CLEAR);
            batchTargetFboTexId[idx] = 0;
            batchOffscreenSeq[idx] = 0;
        }
    }

    /**
     * Discards buffered frame draw batches without recording to GPU when swapchain acquisition is skipped/resized.
     */
    public synchronized void discardPendingFrame() {
        currentVertexOffset = 0L;
        currentIndexOffset = 0L;
        batchCount = 0;
        rawRecordedDrawsThisFrame = 0;
        this.skiaOverlayActive = false;
        this.guiItemPbrActive = false;
        this.recordingVertexBuffer = false;
        stateAdditiveBlend = false;
        stateBlendEnabled = true;
        stateDepthTest = false;
        stateDepthWrite = false;
        statePolygonOffset = false;
        worldRenderPhase = false;
        worldPhaseSeenThisFrame = false;
        meshletMarkerEmittedThisFrame = false;
        VulkanGraphicsPipeline.getInstance().clearQueuedMeshlets();
        VulkanGlBridge.discardPendingOffscreenOps();
        net.chiretallyn.jing_zero.shader.ShaderSystem.getInstance().resetFrameFlag();
    }

    /**
     * Records a 2D Skia-rendered textured quad in exact GUI Z-order (e.g. container PNG backgrounds emitted
     * BEFORE inventory items!) directly into the Vulkan streaming VBO/IBO with zero Blaze3D/GuiGraphics blit leakage.
     */
    public synchronized void recordSkiaTexturedQuad(int textureId, float x, float y, float w, float h,
                                                    int guiWidth, int guiHeight) {
        if (textureId <= 0 || w <= 0f || h <= 0f || guiWidth <= 0 || guiHeight <= 0) return;
        if (device.equals(MemorySegment.NULL) || mappedVertices == null || mappedVertices.equals(MemorySegment.NULL)) {
            VulkanContext ctx = VulkanContext.getInstance();
            if (ctx.isInitialized()) {
                init(ctx.getDevice(), ctx.getPhysicalDeviceInfo().device());
            } else {
                return;
            }
        }
        if ((currentVertexOffset + 4L) * 36L > activeVertexBufferCapacity
                || (currentIndexOffset + 6L) * 4L > activeIndexBufferCapacity) {
            return;
        }

        // Convert GUI screen coords [0..guiWidth] x [0..guiHeight] -> Vulkan NDC [-1..1]
        // Note: viewport uses negative height flip matching MC GL projection (y=+1 top, y=-1 bottom)
        float ndcX0 = (x / (float) guiWidth) * 2.0f - 1.0f;
        float ndcX1 = ((x + w) / (float) guiWidth) * 2.0f - 1.0f;
        float ndcYTop = 1.0f - (y / (float) guiHeight) * 2.0f;
        float ndcYBot = 1.0f - ((y + h) / (float) guiHeight) * 2.0f;

        int baseV = (int) currentVertexOffset;
        int firstI = (int) currentIndexOffset;

        writeQuadVertex(baseV,     ndcX0, ndcYBot, 0.5f, 0.0f, 1.0f);
        writeQuadVertex(baseV + 1, ndcX1, ndcYBot, 0.5f, 1.0f, 1.0f);
        writeQuadVertex(baseV + 2, ndcX1, ndcYTop, 0.5f, 1.0f, 0.0f);
        writeQuadVertex(baseV + 3, ndcX0, ndcYTop, 0.5f, 0.0f, 0.0f);

        long iOff = currentIndexOffset * 4L;
        mappedIndices.set(ValueLayout.JAVA_INT, iOff,       baseV);
        mappedIndices.set(ValueLayout.JAVA_INT, iOff + 4L,  baseV + 1);
        mappedIndices.set(ValueLayout.JAVA_INT, iOff + 8L,  baseV + 2);
        mappedIndices.set(ValueLayout.JAVA_INT, iOff + 12L, baseV + 2);
        mappedIndices.set(ValueLayout.JAVA_INT, iOff + 16L, baseV + 3);
        mappedIndices.set(ValueLayout.JAVA_INT, iOff + 20L, baseV);

        currentVertexOffset += 4L;
        currentIndexOffset += 6L;

        // Identity MVP + pure white modulator + alpha blend + no depth write/test so items render cleanly on top
        rawRecordedDrawsThisFrame++;
        int stateKey = VulkanGraphicsPipeline.makeStateKey(
                VulkanGraphicsPipeline.BLEND_ALPHA, false, false, 3, false);
        tempMvp[0] = 1f; tempMvp[1] = 0f; tempMvp[2] = 0f; tempMvp[3] = 0f;
        tempMvp[4] = 0f; tempMvp[5] = 1f; tempMvp[6] = 0f; tempMvp[7] = 0f;
        tempMvp[8] = 0f; tempMvp[9] = 0f; tempMvp[10] = 1f; tempMvp[11] = 0f;
        tempMvp[12] = 0f; tempMvp[13] = 0f; tempMvp[14] = 0f; tempMvp[15] = 1f;
        tempColorMod[0] = 1f; tempColorMod[1] = 1f; tempColorMod[2] = 1f; tempColorMod[3] = 1f;

        appendOrCoalesceBatch(firstI, 6, 0, tempMvp, tempColorMod, textureId, stateKey, 0, 0.002f, (byte) 0, 0);
    }

    private void writeQuadVertex(int vertexIdx, float x, float y, float z, float u, float v) {
        long off = (long) vertexIdx * 36L;
        mappedVertices.set(ValueLayout.JAVA_FLOAT, off,       x);
        mappedVertices.set(ValueLayout.JAVA_FLOAT, off + 4L,  y);
        mappedVertices.set(ValueLayout.JAVA_FLOAT, off + 8L,  z);
        mappedVertices.set(ValueLayout.JAVA_FLOAT, off + 12L, 1.0f);
        mappedVertices.set(ValueLayout.JAVA_FLOAT, off + 16L, 1.0f);
        mappedVertices.set(ValueLayout.JAVA_FLOAT, off + 20L, 1.0f);
        mappedVertices.set(ValueLayout.JAVA_FLOAT, off + 24L, 1.0f);
        mappedVertices.set(ValueLayout.JAVA_FLOAT, off + 28L, u);
        mappedVertices.set(ValueLayout.JAVA_FLOAT, off + 32L, v);
    }
    private long lastDrawnDiagLogNanos = 0L;

    private void appendOrCoalesceBatch(int firstIndex, int indexCount, int vertexOffset,
                                       float[] mvp16, float[] colorMod4, int textureId,
                                       int stateKey, int shaderMode, float alphaCutout, byte flags,
                                       int targetFboTexId) {
        boolean scOn = this.stateScissorEnabled;
        int scX = this.stateScissorX;
        int scY = this.stateScissorY;
        int scW = this.stateScissorW;
        int scH = this.stateScissorH;
        if (batchCount > 0) {
            int prev = batchCount - 1;
            if ((batchFlags[prev] & (BATCH_FLAG_DEPTH_CLEAR | BATCH_FLAG_FLUSH_MESHLETS)) == 0
                    && batchTargetFboTexId[prev] == targetFboTexId
                    && batchFlags[prev] == flags
                    && batchTextureId[prev] == textureId
                    && batchPipelineKey[prev] == stateKey
                    && batchShaderMode[prev] == shaderMode
                    && batchVertexOffset[prev] == vertexOffset
                    && batchScissorEnabled[prev] == scOn
                    && (!scOn || (batchScissorX[prev] == scX && batchScissorY[prev] == scY
                    && batchScissorW[prev] == scW && batchScissorH[prev] == scH))
                    && Float.floatToRawIntBits(batchAlphaCutout[prev]) == Float.floatToRawIntBits(alphaCutout)
                    && (batchFirstIndex[prev] + batchIndexCount[prev] == firstIndex)
                    && arraysEqualRange(batchColorMod4, prev * 4, colorMod4, 0, 4)
                    && arraysEqualRange(batchMvp16, prev * 16, mvp16, 0, 16)) {
                batchIndexCount[prev] += indexCount;
                return;
            }
        }
        ensureBatchCapacity(batchCount + 1);
        int idx = batchCount++;
        batchFirstIndex[idx] = firstIndex;
        batchIndexCount[idx] = indexCount;
        batchVertexOffset[idx] = vertexOffset;
        System.arraycopy(mvp16, 0, batchMvp16, idx * 16, 16);
        System.arraycopy(colorMod4, 0, batchColorMod4, idx * 4, 4);
        batchTextureId[idx] = textureId;
        batchPipelineKey[idx] = stateKey;
        batchShaderMode[idx] = shaderMode;
        batchAlphaCutout[idx] = alphaCutout;
        batchFlags[idx] = flags;
        batchTargetFboTexId[idx] = targetFboTexId;
        batchOffscreenSeq[idx] = (targetFboTexId > 0) ? VulkanGlBridge.nextOffscreenOpSeq() : 0;
        batchScissorEnabled[idx] = scOn;
        batchScissorX[idx] = scX;
        batchScissorY[idx] = scY;
        batchScissorW[idx] = scW;
        batchScissorH[idx] = scH;
    }

    private void selectSlot(int slot) {
        this.activeSlot = Math.floorMod(slot, FRAME_SLOTS);
        var vc = vertexCarriers[this.activeSlot];
        var ic = indexCarriers[this.activeSlot];
        this.vertexBuffer = (vc != null) ? vc.buffer() : MemorySegment.NULL;
        this.mappedVertices = (slotMappedVertices[this.activeSlot] != null) ? slotMappedVertices[this.activeSlot] : MemorySegment.NULL;
        this.indexBuffer = (ic != null) ? ic.buffer() : MemorySegment.NULL;
        this.mappedIndices = (slotMappedIndices[this.activeSlot] != null) ? slotMappedIndices[this.activeSlot] : MemorySegment.NULL;
    }

    private MemorySegment mapCarrier(net.chiretallyn.jing_zero.memory.VulkanVramCleaner.VulkanBufferCarrier carrier,
                                     long sizeBytes, Arena arena) {
        MemorySegment mapped = carrier.mapPersistent(device, sizeBytes, arena);
        if (mapped.equals(MemorySegment.NULL)) {
            throw new IllegalStateException("mapPersistent failed in VulkanDrawBridge");
        }
        return mapped;
    }

    private void allocateBuffers() {
        destroyBuffers();

        VulkanContext ctx = VulkanContext.getInstance();
        try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
            for (int s = 0; s < FRAME_SLOTS; s++) {
                var vboAlloc = ctx.allocateStreamingBuffer(activeVertexBufferCapacity, 128 /* VK_BUFFER_USAGE_VERTEX_BUFFER_BIT */);
                vertexCarriers[s] = vboAlloc.carrier();
                slotMappedVertices[s] = mapCarrier(vboAlloc.carrier(), activeVertexBufferCapacity, arena);

                var iboAlloc = ctx.allocateStreamingBuffer(activeIndexBufferCapacity, 64 /* VK_BUFFER_USAGE_INDEX_BUFFER_BIT */);
                indexCarriers[s] = iboAlloc.carrier();
                slotMappedIndices[s] = mapCarrier(iboAlloc.carrier(), activeIndexBufferCapacity, arena);

                slotRebarBytes[s] = vboAlloc.reservedRebarBytes() + iboAlloc.reservedRebarBytes();
                slotUsedRebar[s] = vboAlloc.usedRebar() || iboAlloc.usedRebar();
            }
            selectSlot(0);
        }
    }

    /**
     * Intercepts and records a Blaze3D RenderedBuffer batch into Vulkan mapped memory.
     */
    public synchronized void recordDraw(BufferBuilder.RenderedBuffer renderedBuffer, Object mvp) {
        recordDraw(renderedBuffer, mvp, 0);
    }

    private static final Logger GLITCH_DIAG_LOGGER = LogManager.getLogger("JingZero-GlitchDiag");

    private void remapGlintVerticesToItemSpace(long startVert, int count) {
        float minX = Float.POSITIVE_INFINITY, maxX = Float.NEGATIVE_INFINITY;
        float minY = Float.POSITIVE_INFINITY, maxY = Float.NEGATIVE_INFINITY;
        float minZ = Float.POSITIVE_INFINITY, maxZ = Float.NEGATIVE_INFINITY;
        for (int i = 0; i < count; i++) {
            long vOff = (startVert + i) * 36L;
            float x = mappedVertices.get(ValueLayout.JAVA_FLOAT, vOff);
            float y = mappedVertices.get(ValueLayout.JAVA_FLOAT, vOff + 4L);
            float z = mappedVertices.get(ValueLayout.JAVA_FLOAT, vOff + 8L);
            if (x < minX) minX = x;
            if (x > maxX) maxX = x;
            if (y < minY) minY = y;
            if (y > maxY) maxY = y;
            if (z < minZ) minZ = z;
            if (z > maxZ) maxZ = z;
        }
        float sx = maxX - minX;
        float sy = maxY - minY;
        float sz = maxZ - minZ;
        if (sx > 24.0f || sy > 24.0f) {
            // Coalesced multi-slot GUI glint batch: tile smoothly per 16x16 slot
            for (int i = 0; i < count; i++) {
                long vOff = (startVert + i) * 36L;
                float x = mappedVertices.get(ValueLayout.JAVA_FLOAT, vOff);
                float y = mappedVertices.get(ValueLayout.JAVA_FLOAT, vOff + 4L);
                mappedVertices.set(ValueLayout.JAVA_FLOAT, vOff + 28L, x * 0.0625f);
                mappedVertices.set(ValueLayout.JAVA_FLOAT, vOff + 32L, y * 0.0625f);
            }
            return;
        }
        // Choose the two dominant geometry axes so flat items, 3D blocks, and armor wrap cleanly without stretching
        int uAxis = 0;
        int vAxis = 1;
        if (sz > sx && sx <= sy) {
            uAxis = 2;
            vAxis = 1;
        } else if (sz > sy && sy < sx) {
            uAxis = 0;
            vAxis = 2;
        }
        float uMin = (uAxis == 0) ? minX : (uAxis == 1 ? minY : minZ);
        float uSpan = Math.max(1e-4f, (uAxis == 0) ? sx : (uAxis == 1 ? sy : sz));
        float vMin = (vAxis == 0) ? minX : (vAxis == 1 ? minY : minZ);
        float vSpan = Math.max(1e-4f, (vAxis == 0) ? sx : (vAxis == 1 ? sy : sz));
        for (int i = 0; i < count; i++) {
            long vOff = (startVert + i) * 36L;
            float uCoord = mappedVertices.get(ValueLayout.JAVA_FLOAT, vOff + (uAxis * 4L));
            float vCoord = mappedVertices.get(ValueLayout.JAVA_FLOAT, vOff + (vAxis * 4L));
            mappedVertices.set(ValueLayout.JAVA_FLOAT, vOff + 28L, (uCoord - uMin) / uSpan);
            mappedVertices.set(ValueLayout.JAVA_FLOAT, vOff + 32L, (vCoord - vMin) / vSpan);
        }
    }

    /**
     * Records a pre-baked 36-byte packed vertex mesh (e.g. from VertexBuffer / ChunkRenderDispatcher)
     * directly into the Vulkan streaming frame buffer with zero re-parsing.
     *
     * @param srcVertices  Off-heap MemorySegment containing 36-byte packed vertices (float3 pos, float4 color, float2 uv)
     * @param vertexCount  Number of vertices
     * @param srcIndices   Off-heap MemorySegment containing 32-bit indices
     * @param indexCount   Number of indices
     * @param mvp          Model-View-Projection matrix for this chunk / batch
     * @param textureId    Bound OpenGL/Vulkan texture ID
     */
    public synchronized void recordRawMesh(MemorySegment srcVertices, int vertexCount,
                                           MemorySegment srcIndices, int indexCount,
                                           Object mvp, int textureId) {
        if (srcVertices == null || vertexCount <= 0 || srcIndices == null || indexCount <= 0) return;
        if (device.equals(MemorySegment.NULL) || mappedVertices == null || mappedVertices.equals(MemorySegment.NULL)) {
            VulkanContext ctx = VulkanContext.getInstance();
            if (ctx.isInitialized()) {
                init(ctx.getDevice(), ctx.getPhysicalDeviceInfo().device());
            } else {
                return;
            }
        }

        long vertBytes = (long) vertexCount * 36L;
        long idxBytes = (long) indexCount * 4L;

        if ((currentVertexOffset + FULLSCREEN_HEADROOM_VERTS) * 36L + vertBytes > activeVertexBufferCapacity ||
                (currentIndexOffset + FULLSCREEN_HEADROOM_INDICES) * 4L + idxBytes > activeIndexBufferCapacity) {
            if ((++overflowSkipCount & 4095) == 1) {
                LOGGER.warn("[VulkanDrawBridge] Buffer overflow protection triggered for raw mesh (skipped={}), skipping.", overflowSkipCount);
            }
            return;
        }

        int baseVertIndex = (int) currentVertexOffset;
        int batchFirstIndex = (int) currentIndexOffset;

        // 1. Direct copy 36-byte vertices
        MemorySegment.copy(srcVertices, 0L, mappedVertices, currentVertexOffset * 36L, vertBytes);

        // 2. Vector API + TBB 32-bit index rebasing
        net.chiretallyn.jing_zero.math.GpuDataVectorAccelerator.rebaseIndicesInt32(
                srcIndices, 0L, mappedIndices, currentIndexOffset * 4L, indexCount, baseVertIndex);

        // 3. Record Batch
        int effectiveTexId = textureId;
        if (effectiveTexId <= 0) {
            try {
                effectiveTexId = com.mojang.blaze3d.systems.RenderSystem.getShaderTexture(0);
            } catch (Throwable ignored) {}
        }
        if (effectiveTexId <= 0) {
            effectiveTexId = net.chiretallyn.jing_zero.vulkan.texture.VulkanTextureManager.getInstance().getUnit0BoundTexture();
        }
        int blockAtlasTexId = net.chiretallyn.jing_zero.vulkan.texture.VulkanTextureManager.getInstance().getBlockAtlasTextureId();
        if (effectiveTexId > 0 && effectiveTexId == blockAtlasTexId
                && isFullSheetBlockAtlasSpan(currentVertexOffset, vertexCount)) {
            return;
        }

        recordBatchInternal(batchFirstIndex, indexCount, mvp, effectiveTexId);

        currentVertexOffset += vertexCount;
        currentIndexOffset += indexCount;
    }

    private boolean isFullSheetBlockAtlasSpan(long baseVertexOffset, int vertexCount) {
        if (vertexCount < 3) {
            return false;
        }
        // Check up to 256 vertices in strided chunks so large non-full/HUD batches never leak the full atlas sheet
        int sampleCount = Math.min(vertexCount, 256);
        int step = Math.max(1, vertexCount / sampleCount);
        float minU = Float.POSITIVE_INFINITY, maxU = Float.NEGATIVE_INFINITY;
        float minV = Float.POSITIVE_INFINITY, maxV = Float.NEGATIVE_INFINITY;
        for (int i = 0; i < vertexCount; i += step) {
            long vBase = (baseVertexOffset + (long) i) * 36L;
            float u = mappedVertices.get(ValueLayout.JAVA_FLOAT, vBase + 28L);
            float v = mappedVertices.get(ValueLayout.JAVA_FLOAT, vBase + 32L);
            if (u < minU) minU = u;
            if (u > maxU) maxU = u;
            if (v < minV) minV = v;
            if (v > maxV) maxV = v;
        }
        return (maxU - minU) > 0.40f || (maxV - minV) > 0.40f;
    }

    public synchronized int submitTerrainMeshlets(
            MemorySegment srcVertices,
            int vertexCount,
            MemorySegment srcIndices,
            int indexCount,
            Object mvp) {
        return submitTerrainMeshlets(srcVertices, vertexCount, srcIndices, indexCount, mvp, 0);
    }

    public synchronized int submitTerrainMeshlets(
            MemorySegment srcVertices,
            int vertexCount,
            MemorySegment srcIndices,
            int indexCount,
            Object mvp,
            int textureId) {
        return submitTerrainMeshlets(srcVertices, vertexCount, srcIndices, indexCount, mvp, textureId, 0f, 0f, 0f);
    }

    /**
     * Queues opaque terrain chunk meshlets specifically for the Faz 2 Hybrid Meshlet Primary G-Buffer Pass
     * (runs before HWRT RayGen without adding a forward swapchain raster batch marker).
     */
    public synchronized int submitCachedHybridGbufferMeshlets(
            VulkanGraphicsPipeline.CachedChunkMeshlets cached,
            Object camViewProj,
            int textureId,
            float relOffX,
            float relOffY,
            float relOffZ) {
        if (cached == null) {
            return 0;
        }
        VulkanGraphicsPipeline pipe = VulkanGraphicsPipeline.getInstance();
        float[] mat = null;
        if (camViewProj != null && !pipe.isQueuedMeshletViewProjSet()) {
            MklMath.extractMatrix4x4ColMajorInto(camViewProj, tempRawMvp);
            GpuDataVectorAccelerator.multiplyMat4ColumnMajor(VK_Z_REMAP_COL, 0, tempRawMvp, 0, tempMeshletVp, 0);
            mat = tempMeshletVp;
        }
        return pipe.queueCachedChunkMeshlets(
                cached, mat, textureId, relOffX, relOffY, relOffZ);
    }

    public synchronized int submitCachedTerrainMeshlets(
            VulkanGraphicsPipeline.CachedChunkMeshlets cached,
            Object camViewProj,
            int textureId,
            float relOffX,
            float relOffY,
            float relOffZ) {
        if (cached == null) {
            return 0;
        }
        VulkanGraphicsPipeline pipe = VulkanGraphicsPipeline.getInstance();
        float[] mat = null;
        if (camViewProj != null && !pipe.isQueuedMeshletViewProjSet()) {
            MklMath.extractMatrix4x4ColMajorInto(camViewProj, tempRawMvp);
            GpuDataVectorAccelerator.multiplyMat4ColumnMajor(VK_Z_REMAP_COL, 0, tempRawMvp, 0, tempMeshletVp, 0);
            mat = tempMeshletVp;
        }
        int added = pipe.queueCachedChunkMeshlets(
                cached, mat, textureId, relOffX, relOffY, relOffZ);
        if (added > 0 && !meshletMarkerEmittedThisFrame) {
            meshletMarkerEmittedThisFrame = true;
            ensureBatchCapacity(batchCount + 1);
            int idx = batchCount++;
            batchFirstIndex[idx] = 0;
            batchIndexCount[idx] = 0;
            batchVertexOffset[idx] = 0;
            batchTextureId[idx] = 0;
            batchPipelineKey[idx] = 0;
            batchShaderMode[idx] = 0;
            batchAlphaCutout[idx] = 0f;
            batchFlags[idx] = BATCH_FLAG_FLUSH_MESHLETS;
            batchTargetFboTexId[idx] = 0;
            batchOffscreenSeq[idx] = 0;
        }
        return added;
    }

    public synchronized int submitHybridGbufferMeshlets(
            MemorySegment srcVertices,
            int vertexCount,
            MemorySegment srcIndices,
            int indexCount,
            Object camViewProj,
            int textureId,
            float relOffX,
            float relOffY,
            float relOffZ) {
        if (srcVertices == null || srcIndices == null || vertexCount <= 0 || indexCount < 3 || camViewProj == null) {
            return 0;
        }
        MklMath.extractMatrix4x4ColMajorInto(camViewProj, tempRawMvp);
        float[] mat = new float[16];
        GpuDataVectorAccelerator.multiplyMat4ColumnMajor(VK_Z_REMAP_COL, 0, tempRawMvp, 0, mat, 0);
        return VulkanGraphicsPipeline.getInstance().queueTerrainMeshlets(
                srcVertices, vertexCount, srcIndices, indexCount, mat, textureId, relOffX, relOffY, relOffZ);
    }

    public synchronized int submitTerrainMeshlets(
            MemorySegment srcVertices,
            int vertexCount,
            MemorySegment srcIndices,
            int indexCount,
            Object camViewProj,
            int textureId,
            float relOffX,
            float relOffY,
            float relOffZ) {
        if (srcVertices == null || srcIndices == null || vertexCount <= 0 || indexCount < 3 || camViewProj == null) {
            return 0;
        }
        MklMath.extractMatrix4x4ColMajorInto(camViewProj, tempRawMvp);
        float[] mat = new float[16];
        GpuDataVectorAccelerator.multiplyMat4ColumnMajor(VK_Z_REMAP_COL, 0, tempRawMvp, 0, mat, 0);
        int added = VulkanGraphicsPipeline.getInstance().queueTerrainMeshlets(
                srcVertices, vertexCount, srcIndices, indexCount, mat, textureId, relOffX, relOffY, relOffZ);
        if (added > 0 && !meshletMarkerEmittedThisFrame) {
            meshletMarkerEmittedThisFrame = true;
            ensureBatchCapacity(batchCount + 1);
            int idx = batchCount++;
            batchFirstIndex[idx] = 0;
            batchIndexCount[idx] = 0;
            batchVertexOffset[idx] = 0;
            batchTextureId[idx] = 0;
            batchPipelineKey[idx] = 0;
            batchShaderMode[idx] = 0;
            batchAlphaCutout[idx] = 0f;
            batchFlags[idx] = BATCH_FLAG_FLUSH_MESHLETS;
            batchTargetFboTexId[idx] = 0;
            batchOffscreenSeq[idx] = 0;
        }
        return added;
    }
    private long lastGlitchDiagLogNanos = 0L;

    private void recordBatchInternal(int firstIndex, int indexCount, Object mvp, int effectiveTexId) {
        if (indexCount <= 0) return;
        rawRecordedDrawsThisFrame++;
        MklMath.extractMatrix4x4ColMajorInto(mvp, tempRawMvp);
        GpuDataVectorAccelerator.multiplyMat4ColumnMajor(VK_Z_REMAP_COL, 0, tempRawMvp, 0, tempMvp, 0);

        tempColorMod[0] = 1.0f;
        tempColorMod[1] = 1.0f;
        tempColorMod[2] = 1.0f;
        tempColorMod[3] = 1.0f;
        try {
            float[] sc = com.mojang.blaze3d.systems.RenderSystem.getShaderColor();
            if (sc != null && sc.length >= 4) {
                tempColorMod[0] = sc[0];
                tempColorMod[1] = sc[1];
                tempColorMod[2] = sc[2];
                tempColorMod[3] = sc[3];
            }
        } catch (Throwable ignored) {}

        int blendMode;
        if (!stateBlendEnabled) {
            blendMode = VulkanGraphicsPipeline.BLEND_NONE;
        } else if (stateAdditiveBlend) {
            blendMode = VulkanGraphicsPipeline.BLEND_ADDITIVE;
        } else {
            blendMode = VulkanGraphicsPipeline.BLEND_ALPHA;
        }

        int shaderMode = net.chiretallyn.jing_zero.vulkan.texture.VulkanTextureManager
                .getInstance().resolveShaderMode(effectiveTexId);
        // Route Minecraft's PNG enchantment glint passes to our procedural Storm-Vortex Electric Glint (shaderMode = 6)
        boolean isGlintPass = (shaderMode == 6);
        if (!isGlintPass) {
            try {
                var activeShader = com.mojang.blaze3d.systems.RenderSystem.getShader();
                if (activeShader != null && activeShader.getName() != null
                        && activeShader.getName().toLowerCase(java.util.Locale.ROOT).contains("glint")) {
                    isGlintPass = true;
                }
            } catch (Throwable ignored) {
            }
        }
        float alphaCutout;
        if (isGlintPass) {
            shaderMode = 6;
            var vCfg = net.chiretallyn.jing_zero.ui.video.JZVideoConfig.getInstance();
            int rgb = vCfg.resolveEnchantGlintRgb();
            tempColorMod[0] = ((rgb >> 16) & 0xFF) / 255.0f;
            tempColorMod[1] = ((rgb >> 8) & 0xFF) / 255.0f;
            tempColorMod[2] = (rgb & 0xFF) / 255.0f;
            tempColorMod[3] = vCfg.enchantGlintIntensity;
            blendMode = VulkanGraphicsPipeline.BLEND_ADDITIVE;
            // Re-use unused alphaCutout push slot to carry independent virtual glint resolution (512..2048)
            alphaCutout = (float) vCfg.resolveEnchantGlintResolution();
        } else {
            if (guiItemPbrActive && shaderMode == 0 && effectiveTexId > 0) {
                shaderMode = 5; // Inventory 2D/3D Item IBL + GGX PBR shading
            }
            if (shaderMode != 0 || blendMode == VulkanGraphicsPipeline.BLEND_ADDITIVE) {
                alphaCutout = 0.002f;
            } else if (!stateBlendEnabled && stateDepthWrite) {
                // Cutout blocks (leaves/grass/crops) drawn opaque with depth write use 0.5 cutout threshold
                alphaCutout = 0.5f;
            } else {
                alphaCutout = 0.004f;
            }
        }

        int stateKey = VulkanGraphicsPipeline.makeStateKey(
                blendMode, stateDepthTest, stateDepthWrite, stateDepthCompareOp, statePolygonOffset
        );
        byte flags = recordingVertexBuffer ? BATCH_FLAG_VERTEX_BUFFER : (byte) 0;
        if (guiItemPbrActive) {
            flags |= BATCH_FLAG_GUI_ITEM;
        } else if (worldRenderPhase
                || net.chiretallyn.jing_zero.entity.GpuEntityModelCompiler.getInstance().isWorldOrViewmodelActive()) {
            flags |= BATCH_FLAG_WORLD_OR_VIEWMODEL;
        }
        int targetFboTex = VulkanGlBridge.getActiveOffscreenColorTexId();
        appendOrCoalesceBatch(firstIndex, indexCount, 0, tempMvp, tempColorMod,
                effectiveTexId, stateKey, shaderMode, alphaCutout, flags, targetFboTex);
    }
    private int glitchDiagSuppressedCount = 0;

    /**
     * Intercepts and records a Blaze3D RenderedBuffer batch with associated texture into Vulkan mapped memory.
     */
    public synchronized void recordDraw(BufferBuilder.RenderedBuffer renderedBuffer, Object mvp, int textureId) {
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

        // Check buffer capacity (preserving tail headroom for fullscreen RT composite & Skia overlay quads)
        if ((currentVertexOffset + vertexCount + FULLSCREEN_HEADROOM_VERTS) * 36L > activeVertexBufferCapacity ||
                (currentIndexOffset + Math.max(indexCount, vertexCount * 6L / 4L) + FULLSCREEN_HEADROOM_INDICES) * 4L > activeIndexBufferCapacity) {
            if ((++overflowSkipCount & 4095) == 1) {
                LOGGER.warn("[VulkanDrawBridge] Buffer overflow protection triggered (skipped={}), skipping batch.", overflowSkipCount);
            }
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

        // 1. Unpack & write 36-byte vertices via Vector API + TBB (zero division LUT)
        int safeVertCount = (srcStride > 0) ? Math.min(vertexCount, bufCap / srcStride) : 0;
        if (safeVertCount > 0) {
            MemorySegment srcSeg = MemorySegment.ofBuffer(srcBuf);
            net.chiretallyn.jing_zero.math.GpuDataVectorAccelerator.unpackBlaze3dVertices36(
                    srcSeg, 0L, srcStride, safeVertCount,
                    posOffset, colorOffset, uvOffset, -1,
                    mappedVertices, currentVertexOffset * 36L,
                    null, 0L);
        }

        // 2. Unpack & write 32-bit indices via Vector API SIMD + TBB
        int batchFirstIndex = (int) currentIndexOffset;
        int finalIndexCount = 0;

        if (drawState.sequentialIndex() || drawState.mode() == VertexFormat.Mode.QUADS) {
            int quadCount = vertexCount / 4;
            net.chiretallyn.jing_zero.math.GpuDataVectorAccelerator.generateQuadIndices(
                    mappedIndices, currentIndexOffset * 4L, quadCount, baseVertIndex);
            finalIndexCount = quadCount * 6;
        } else if (drawState.mode() == VertexFormat.Mode.TRIANGLE_FAN && vertexCount >= 3) {
            int triCount = vertexCount - 2;
            for (int t = 0; t < triCount; t++) {
                long idxBase = (currentIndexOffset + t * 3L) * 4L;
                mappedIndices.set(ValueLayout.JAVA_INT, idxBase, baseVertIndex);
                mappedIndices.set(ValueLayout.JAVA_INT, idxBase + 4L, baseVertIndex + t + 1);
                mappedIndices.set(ValueLayout.JAVA_INT, idxBase + 8L, baseVertIndex + t + 2);
            }
            finalIndexCount = triCount * 3;
        } else if (drawState.mode() == VertexFormat.Mode.TRIANGLE_STRIP && vertexCount >= 3) {
            int triCount = vertexCount - 2;
            for (int t = 0; t < triCount; t++) {
                long idxBase = (currentIndexOffset + t * 3L) * 4L;
                if ((t & 1) == 0) {
                    mappedIndices.set(ValueLayout.JAVA_INT, idxBase, baseVertIndex + t);
                    mappedIndices.set(ValueLayout.JAVA_INT, idxBase + 4L, baseVertIndex + t + 1);
                    mappedIndices.set(ValueLayout.JAVA_INT, idxBase + 8L, baseVertIndex + t + 2);
                } else {
                    mappedIndices.set(ValueLayout.JAVA_INT, idxBase, baseVertIndex + t + 1);
                    mappedIndices.set(ValueLayout.JAVA_INT, idxBase + 4L, baseVertIndex + t);
                    mappedIndices.set(ValueLayout.JAVA_INT, idxBase + 8L, baseVertIndex + t + 2);
                }
            }
            finalIndexCount = triCount * 3;
        } else if (indexCount > 0) {
            ByteBuffer idxBuf = renderedBuffer.indexBuffer();
            finalIndexCount = indexCount;
            MemorySegment idxSeg = MemorySegment.ofBuffer(idxBuf);
            if (drawState.indexType() == VertexFormat.IndexType.SHORT) {
                net.chiretallyn.jing_zero.math.GpuDataVectorAccelerator.rebaseIndicesUint16ToInt32(
                        idxSeg, 0L, mappedIndices, currentIndexOffset * 4L, indexCount, baseVertIndex);
            } else {
                net.chiretallyn.jing_zero.math.GpuDataVectorAccelerator.rebaseIndicesInt32(
                        idxSeg, 0L, mappedIndices, currentIndexOffset * 4L, indexCount, baseVertIndex);
            }
        } else {
            net.chiretallyn.jing_zero.math.GpuDataVectorAccelerator.generateSequentialIndices(
                    mappedIndices, currentIndexOffset * 4L, vertexCount, baseVertIndex);
            finalIndexCount = vertexCount;
        }

        // 3. Record Batch (with automatic 1K KTX2 slice routing for block-atlas quads like TerrainParticle breaking chips!)
        int effectiveTexId = 0;
        if (uvOffset >= 0) {
            effectiveTexId = textureId;
            if (effectiveTexId <= 0) {
                try {
                    effectiveTexId = com.mojang.blaze3d.systems.RenderSystem.getShaderTexture(0);
                } catch (Throwable ignored) {}
            }
            if (effectiveTexId <= 0) {
                effectiveTexId = net.chiretallyn.jing_zero.vulkan.texture.VulkanTextureManager.getInstance().getUnit0BoundTexture();
            }
        }

        int blockAtlasTexId = net.chiretallyn.jing_zero.vulkan.texture.VulkanTextureManager.getInstance().getBlockAtlasTextureId();
        boolean isGlintDraw = net.chiretallyn.jing_zero.vulkan.texture.VulkanTextureManager.getInstance().isGlintTexture(effectiveTexId);
        if (!isGlintDraw) {
            try {
                var activeShader = com.mojang.blaze3d.systems.RenderSystem.getShader();
                if (activeShader != null && activeShader.getName() != null
                        && activeShader.getName().toLowerCase(java.util.Locale.ROOT).contains("glint")) {
                    isGlintDraw = true;
                }
            } catch (Throwable ignored) {
            }
        }
        if (isGlintDraw && safeVertCount > 0) {
            // Remap glint UVs directly from local geometry bounds so the Storm-Vortex cyclone wraps
            // cleanly across the full item/mesh regardless of texture resolution (16x .. 1024x) or atlas sub-rect!
            remapGlintVerticesToItemSpace(currentVertexOffset, safeVertCount);
        }
        boolean isBlockAtlasQuads = (!isGlintDraw && effectiveTexId > 0 && effectiveTexId == blockAtlasTexId
                && uvOffset >= 0 && (drawState.sequentialIndex() || drawState.mode() == VertexFormat.Mode.QUADS)
                && vertexCount >= 4 && (vertexCount % 4) == 0);

        if (isBlockAtlasQuads) {
            // HARD GUARD: During HWRT world / first-person viewmodel rendering (outside GUI hotbar/inventory),
            // never route stray vanilla block/held-item quads through 2D KTX2 slices on top of RT_COMPOSITE_TEX_ID!
            if (!guiItemPbrActive
                    && (worldRenderPhase || net.chiretallyn.jing_zero.entity.GpuEntityModelCompiler.getInstance().isWorldOrViewmodelActive())
                    && net.chiretallyn.jing_zero.shader.ShaderSystem.getInstance().isWorldCompositePipelineActive()) {
                return;
            }
            net.chiretallyn.jing_zero.vulkan.texture.VulkanPbrMaterialManager pbrMgr =
                    net.chiretallyn.jing_zero.vulkan.texture.VulkanPbrMaterialManager.getInstance();
            int quadCount = vertexCount / 4;
            int runTexId = -1;
            int runFirstIndex = batchFirstIndex;
            int runIndexCount = 0;

            for (int q = 0; q < quadCount; q++) {
                long qVertBase = (currentVertexOffset + (long) q * 4L) * 36L;
                float u0 = mappedVertices.get(ValueLayout.JAVA_FLOAT, qVertBase + 28L);
                float v0 = mappedVertices.get(ValueLayout.JAVA_FLOAT, qVertBase + 32L);
                float u1 = mappedVertices.get(ValueLayout.JAVA_FLOAT, qVertBase + 36L + 28L);
                float v1 = mappedVertices.get(ValueLayout.JAVA_FLOAT, qVertBase + 36L + 32L);
                float u2 = mappedVertices.get(ValueLayout.JAVA_FLOAT, qVertBase + 72L + 28L);
                float v2 = mappedVertices.get(ValueLayout.JAVA_FLOAT, qVertBase + 72L + 32L);
                float u3 = mappedVertices.get(ValueLayout.JAVA_FLOAT, qVertBase + 108L + 28L);
                float v3 = mappedVertices.get(ValueLayout.JAVA_FLOAT, qVertBase + 108L + 32L);

                float minU = Math.min(Math.min(u0, u1), Math.min(u2, u3));
                float maxU = Math.max(Math.max(u0, u1), Math.max(u2, u3));
                float minV = Math.min(Math.min(v0, v1), Math.min(v2, v3));
                float maxV = Math.max(Math.max(v0, v1), Math.max(v2, v3));
                if ((maxU - minU) > 0.22f || (maxV - minV) > 0.22f) {
                    if ((worldRenderPhase || guiItemPbrActive) && canLogGlitchDiag()) {
                        String shName = "?";
                        try {
                            var sh = com.mojang.blaze3d.systems.RenderSystem.getShader();
                            if (sh != null && sh.getName() != null) shName = sh.getName();
                        } catch (Throwable ignored) {
                        }
                        GLITCH_DIAG_LOGGER.warn("[GlitchDiag] Suppressed oversized block-atlas quad: shader={} texId={} uvSpan=({}x{}) worldPhase={} guiItemPbr={}",
                                shName, effectiveTexId, String.format("%.2f", maxU - minU), String.format("%.2f", maxV - minV),
                                worldRenderPhase, guiItemPbrActive);
                    }
                    // Flush active run BEFORE skipping an oversized/full-sheet atlas quad so the next
                    // matching quad never absorbs the skipped quad's index range and flashes the atlas!
                    if (runIndexCount > 0) {
                        recordBatchInternal(runFirstIndex, runIndexCount, mvp, runTexId);
                        runIndexCount = 0;
                        runTexId = -1;
                    }
                    continue;
                }

                float uMid = 0.25f * (u0 + u1 + u2 + u3);
                float vMid = 0.25f * (v0 + v1 + v2 + v3);

                int quadTexId = effectiveTexId;
                var ktx2Entry = pbrMgr.resolveAtlasTriangleMaterial(uMid, vMid);
                if (ktx2Entry != null && ktx2Entry.binding() != null && ktx2Entry.binding().has5ChannelArray()) {
                    // Compute actual quad geometric normal so 3D GUI items & particles resolve exact top/bottom/side faces
                    float px0 = mappedVertices.get(ValueLayout.JAVA_FLOAT, qVertBase);
                    float py0 = mappedVertices.get(ValueLayout.JAVA_FLOAT, qVertBase + 4L);
                    float pz0 = mappedVertices.get(ValueLayout.JAVA_FLOAT, qVertBase + 8L);
                    float px1 = mappedVertices.get(ValueLayout.JAVA_FLOAT, qVertBase + 36L);
                    float py1 = mappedVertices.get(ValueLayout.JAVA_FLOAT, qVertBase + 40L);
                    float pz1 = mappedVertices.get(ValueLayout.JAVA_FLOAT, qVertBase + 44L);
                    float px2 = mappedVertices.get(ValueLayout.JAVA_FLOAT, qVertBase + 72L);
                    float py2 = mappedVertices.get(ValueLayout.JAVA_FLOAT, qVertBase + 76L);
                    float pz2 = mappedVertices.get(ValueLayout.JAVA_FLOAT, qVertBase + 80L);
                    float e1x = px1 - px0, e1y = py1 - py0, e1z = pz1 - pz0;
                    float e2x = px2 - px0, e2y = py2 - py0, e2z = pz2 - pz0;
                    float qnx = e1y * e2z - e1z * e2y;
                    float qny = e1z * e2x - e1x * e2z;
                    float qnz = e1x * e2y - e1y * e2x;
                    int slice = ktx2Entry.resolveFaceSlice(qnx, qny, qnz);
                    int ktx2TexId = (slice > 0) ? pbrMgr.getOrCreate2dDiffuseSliceTextureId(slice) : 0;
                    if (ktx2TexId > 0 && net.chiretallyn.jing_zero.vulkan.texture.VulkanTextureManager.getInstance().hasTexture(ktx2TexId)) {
                        quadTexId = ktx2TexId;
                        boolean preColoredFoliage = (ktx2Entry.binding().pbrFlags()
                                & net.chiretallyn.jing_zero.vulkan.texture.VulkanPbrMaterialManager.PBR_FLAG_FOLIAGE_TINT) != 0;
                        for (int k = 0; k < 4; k++) {
                            long vOff = qVertBase + (long) k * 36L;
                            float origU = mappedVertices.get(ValueLayout.JAVA_FLOAT, vOff + 28L);
                            float origV = mappedVertices.get(ValueLayout.JAVA_FLOAT, vOff + 32L);
                            mappedVertices.set(ValueLayout.JAVA_FLOAT, vOff + 28L, ktx2Entry.normalizeU(origU));
                            mappedVertices.set(ValueLayout.JAVA_FLOAT, vOff + 32L, ktx2Entry.normalizeV(origV));
                            if (preColoredFoliage) {
                                // Minesharp KTX2 grass/leaves carry authored color; keep light brightness without double-green tint
                                float cr = mappedVertices.get(ValueLayout.JAVA_FLOAT, vOff + 12L);
                                float cg = mappedVertices.get(ValueLayout.JAVA_FLOAT, vOff + 16L);
                                float cb = mappedVertices.get(ValueLayout.JAVA_FLOAT, vOff + 20L);
                                float shade = Math.max(cr, Math.max(cg, cb));
                                mappedVertices.set(ValueLayout.JAVA_FLOAT, vOff + 12L, shade);
                                mappedVertices.set(ValueLayout.JAVA_FLOAT, vOff + 16L, shade);
                                mappedVertices.set(ValueLayout.JAVA_FLOAT, vOff + 20L, shade);
                            }
                        }
                    }
                }

                if (runTexId == -1) {
                    runTexId = quadTexId;
                    runFirstIndex = batchFirstIndex + q * 6;
                    runIndexCount = 6;
                } else if (quadTexId == runTexId) {
                    runIndexCount += 6;
                } else {
                    recordBatchInternal(runFirstIndex, runIndexCount, mvp, runTexId);
                    runTexId = quadTexId;
                    runFirstIndex = batchFirstIndex + q * 6;
                    runIndexCount = 6;
                }
            }
            if (runIndexCount > 0) {
                recordBatchInternal(runFirstIndex, runIndexCount, mvp, runTexId);
            }
        } else {
            if (effectiveTexId > 0 && effectiveTexId == blockAtlasTexId && uvOffset >= 0
                    && isFullSheetBlockAtlasSpan(currentVertexOffset, safeVertCount)) {
                return;
            }
            recordBatchInternal(batchFirstIndex, finalIndexCount, mvp, effectiveTexId);
        }

        currentVertexOffset += vertexCount;
        currentIndexOffset += finalIndexCount;
    }

    private boolean canLogGlitchDiag() {
        long now = System.nanoTime();
        if (now - lastGlitchDiagLogNanos >= 500_000_000L) {
            lastGlitchDiagLogNanos = now;
            return true;
        }
        return false;
    }

    /**
     * Checks whether a recorded 2D batch lies completely inside the bottom hotbar/offhand band
     * (Vulkan NDC y in [-1.1, -0.60], where y=+1 is top and y=-1 is bottom of the viewport).
     */
    private boolean isBatchInBottomHotbarBand(int batchIdx) {
        int idxCount = batchIndexCount[batchIdx];
        if (idxCount < 3 || mappedVertices == null || mappedIndices == null) return false;
        int firstIdx = batchFirstIndex[batchIdx];
        int baseVert = batchVertexOffset[batchIdx];
        int mBase = batchIdx * 16;
        float m10 = batchMvp16[mBase + 1], m11 = batchMvp16[mBase + 5], m12 = batchMvp16[mBase + 9], m13 = batchMvp16[mBase + 13];
        float m30 = batchMvp16[mBase + 3], m31 = batchMvp16[mBase + 7], m32 = batchMvp16[mBase + 11], m33 = batchMvp16[mBase + 15];
        int step = Math.max(1, idxCount / 16);
        int valid = 0;
        float maxY = Float.NEGATIVE_INFINITY;
        long maxVerts = activeVertexBufferCapacity / 36L;
        long maxIdxs = activeIndexBufferCapacity / 4L;
        for (int k = 0; k < idxCount; k += step) {
            long iPos = (long) firstIdx + k;
            if (iPos < 0 || iPos >= maxIdxs) break;
            long vi = (long) mappedIndices.get(ValueLayout.JAVA_INT, iPos * 4L) + baseVert;
            if (vi < 0 || vi >= maxVerts) continue;
            long vOff = vi * 36L;
            float x = mappedVertices.get(ValueLayout.JAVA_FLOAT, vOff);
            float y = mappedVertices.get(ValueLayout.JAVA_FLOAT, vOff + 4L);
            float z = mappedVertices.get(ValueLayout.JAVA_FLOAT, vOff + 8L);
            float cw = m30 * x + m31 * y + m32 * z + m33;
            if (Math.abs(cw) < 1e-5f) continue;
            float ny = (m10 * x + m11 * y + m12 * z + m13) / cw;
            if (ny > maxY) maxY = ny;
            valid++;
        }
        return valid >= 3 && maxY <= -0.60f;
    }

    /**
     * Estimates screen-space NDC bounding span [spanX, spanY] (2.0 = full viewport width/height)
     * for a recorded draw batch using its MVP matrix and up to 16 sampled vertices.
     */
    private float estimateBatchNdcCoverage(int batchIdx) {
        int idxCount = batchIndexCount[batchIdx];
        if (idxCount < 3 || mappedVertices == null || mappedIndices == null) return 0f;
        int firstIdx = batchFirstIndex[batchIdx];
        int baseVert = batchVertexOffset[batchIdx];
        int mBase = batchIdx * 16;
        float m00 = batchMvp16[mBase], m01 = batchMvp16[mBase + 4], m02 = batchMvp16[mBase + 8], m03 = batchMvp16[mBase + 12];
        float m10 = batchMvp16[mBase + 1], m11 = batchMvp16[mBase + 5], m12 = batchMvp16[mBase + 9], m13 = batchMvp16[mBase + 13];
        float m30 = batchMvp16[mBase + 3], m31 = batchMvp16[mBase + 7], m32 = batchMvp16[mBase + 11], m33 = batchMvp16[mBase + 15];
        float minX = Float.POSITIVE_INFINITY, maxX = Float.NEGATIVE_INFINITY;
        float minY = Float.POSITIVE_INFINITY, maxY = Float.NEGATIVE_INFINITY;
        int step = Math.max(1, idxCount / 16);
        int valid = 0;
        long maxVerts = activeVertexBufferCapacity / 36L;
        long maxIdxs = activeIndexBufferCapacity / 4L;
        for (int k = 0; k < idxCount; k += step) {
            long iPos = (long) firstIdx + k;
            if (iPos < 0 || iPos >= maxIdxs) break;
            long vi = (long) mappedIndices.get(ValueLayout.JAVA_INT, iPos * 4L) + baseVert;
            if (vi < 0 || vi >= maxVerts) continue;
            long vOff = vi * 36L;
            float x = mappedVertices.get(ValueLayout.JAVA_FLOAT, vOff);
            float y = mappedVertices.get(ValueLayout.JAVA_FLOAT, vOff + 4L);
            float z = mappedVertices.get(ValueLayout.JAVA_FLOAT, vOff + 8L);
            float cw = m30 * x + m31 * y + m32 * z + m33;
            if (Math.abs(cw) < 1e-5f) continue;
            float nx = Math.max(-1.2f, Math.min(1.2f, (m00 * x + m01 * y + m02 * z + m03) / cw));
            float ny = Math.max(-1.2f, Math.min(1.2f, (m10 * x + m11 * y + m12 * z + m13) / cw));
            if (nx < minX) minX = nx;
            if (nx > maxX) maxX = nx;
            if (ny < minY) minY = ny;
            if (ny > maxY) maxY = ny;
            valid++;
        }
        if (valid < 3 || maxX <= minX || maxY <= minY) return 0f;
        float fx = Math.min(1.0f, (maxX - minX) * 0.5f);
        float fy = Math.min(1.0f, (maxY - minY) * 0.5f);
        return fx * fy;
    }

    /**
     * Flushes all recorded draw batches using Vulkan 1.4 Dynamic Rendering (or legacy VkRenderPass fallback)
     * and transitions the swapchain image layout cleanly for Skia Ganesh or presentation.
     */
    public synchronized void flush(MemorySegment cmd, int imageIndex, int width, int height) {
        VulkanGraphicsPipeline pipe = VulkanGraphicsPipeline.getInstance();
        VulkanContext ctx = VulkanContext.getInstance();
        boolean useDynamicRendering = ctx.isDynamicRenderingEnabled();
        MemorySegment colorView = pipe.getColorImageView(imageIndex);
        MemorySegment swapImage = ctx.getSwapchainImage(imageIndex);
        if (!pipe.isInitialized()
                || (useDynamicRendering
                ? (colorView.equals(MemorySegment.NULL) || swapImage.equals(MemorySegment.NULL))
                : pipe.getFramebuffer(imageIndex).equals(MemorySegment.NULL))) {
            return;
        }

        var prof = net.chiretallyn.jing_zero.profiler.JzProfilerManager.getInstance();
        long profT0 = prof.begin(net.chiretallyn.jing_zero.profiler.ProfilerDomain.JZ_VULKAN, "VulkanDrawBridge::flush");
        boolean dynamicRenderingBegun = false;
        boolean legacyRenderPassBegun = false;
        try {
            long cmdAddr = cmd.address();
            var offscreenTexMgr = net.chiretallyn.jing_zero.vulkan.texture.VulkanTextureManager.getInstance();
            var offscreenClears = VulkanGlBridge.drainPendingClears();
            var offscreenBlits = VulkanGlBridge.drainPendingBlits();
            float offscreenTimeSec = (float) ((System.nanoTime() - startTimeNanos) * 1e-9);

            // Execute offscreen RenderTarget clears, Dynamic Rendering FBO passes, and PostChain FBO->FBO blits
            // Only emit GPU pass timestamps/labels when actual offscreen work exists this frame!
            if (useDynamicRendering) {
                boolean hasOffscreenWork = !offscreenClears.isEmpty() || !offscreenBlits.isEmpty();
                if (!hasOffscreenWork) {
                    for (int b = 0; b < batchCount; b++) {
                        if (batchTargetFboTexId[b] > 0) {
                            hasOffscreenWork = true;
                            break;
                        }
                    }
                }
                if (hasOffscreenWork) {
                    var gpuProf = VulkanGpuProfiler.getInstance();
                    int slot = VulkanContext.getInstance().getCurrentFrame();
                    gpuProf.beginPass(cmd, slot, VulkanGpuProfiler.GpuPass.OFFSCREEN_2D);
                    try {
                        executeOffscreenRenderTargets(cmd, cmdAddr, pipe, offscreenTexMgr,
                                offscreenClears, offscreenBlits, offscreenTimeSec);
                    } finally {
                        gpuProf.endPass(cmd, slot, VulkanGpuProfiler.GpuPass.OFFSCREEN_2D);
                    }
                }
            }

            final int ganeshTexId = this.skiaGaneshOverlayTexId;
            final long ganeshImgAddr = this.skiaGaneshOverlayImageAddr;
            final boolean hasGaneshOverlay = (ganeshTexId > 0 && ganeshImgAddr != 0L && offscreenTexMgr.hasTexture(ganeshTexId));

            if (useDynamicRendering) {
                // Transition swapchain color (UNDEFINED -> COLOR_ATTACHMENT_OPTIMAL), depth, AND optional offscreen
                // Ganesh Skia overlay (COLOR_ATTACHMENT_OPTIMAL -> SHADER_READ_ONLY_OPTIMAL) in ONE coalesced barrier!
                VulkanBatchCallScheduler sched = VulkanBatchCallScheduler.getInstance();
                MemorySegment bars = sched.borrowImageBarrierArray(3);
                VulkanBatchCallScheduler.writeImageBarrier(bars, 0, swapImage.address(),
                        0 /* UNDEFINED */, 2 /* COLOR_ATTACHMENT_OPTIMAL */,
                        0, Vulkan.VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT() | Vulkan.VK_ACCESS_COLOR_ATTACHMENT_READ_BIT(),
                        1 /* COLOR */, 0, 1, 0, 1);
                MemorySegment depthImg = pipe.getDepthImage();
                int barCount = 1;
                if (depthImg != null && !depthImg.equals(MemorySegment.NULL)) {
                    VulkanBatchCallScheduler.writeImageBarrier(bars, barCount, depthImg.address(),
                            0 /* UNDEFINED */, 3 /* DEPTH_STENCIL_ATTACHMENT_OPTIMAL */,
                            Vulkan.VK_ACCESS_DEPTH_STENCIL_ATTACHMENT_WRITE_BIT(),
                            Vulkan.VK_ACCESS_DEPTH_STENCIL_ATTACHMENT_WRITE_BIT() | Vulkan.VK_ACCESS_DEPTH_STENCIL_ATTACHMENT_READ_BIT(),
                            2 /* DEPTH */, 0, 1, 0, 1);
                    barCount++;
                }
                int dstStageMask = Vulkan.VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT()
                        | Vulkan.VK_PIPELINE_STAGE_EARLY_FRAGMENT_TESTS_BIT()
                        | Vulkan.VK_PIPELINE_STAGE_LATE_FRAGMENT_TESTS_BIT();
                if (hasGaneshOverlay) {
                    VulkanBatchCallScheduler.writeImageBarrier(bars, barCount, ganeshImgAddr,
                            2 /* COLOR_ATTACHMENT_OPTIMAL */, 5 /* SHADER_READ_ONLY_OPTIMAL */,
                            Vulkan.VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT(), Vulkan.VK_ACCESS_SHADER_READ_BIT(),
                            1 /* COLOR */, 0, 1, 0, 1);
                    barCount++;
                    dstStageMask |= Vulkan.VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT();
                }
                VulkanFastCmd.cmdPipelineBarrier(cmdAddr,
                        Vulkan.VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT()
                                | Vulkan.VK_PIPELINE_STAGE_EARLY_FRAGMENT_TESTS_BIT()
                                | Vulkan.VK_PIPELINE_STAGE_LATE_FRAGMENT_TESTS_BIT(),
                        dstStageMask,
                        0, 0, 0L, 0, 0L, barCount, bars.address());
                sched.recordBarrierBatch(barCount);

                pipe.beginDynamicRendering(cmd, colorView, pipe.getDepthImageView(),
                        width, height, true, 0.058f, 0.066f, 0.102f, 1.0f, true);
                dynamicRenderingBegun = true;
            } else {
                if (hasGaneshOverlay) {
                    VulkanBatchCallScheduler sched = VulkanBatchCallScheduler.getInstance();
                    MemorySegment bar = sched.borrowImageBarrierArray(1);
                    VulkanBatchCallScheduler.writeImageBarrier(bar, 0, ganeshImgAddr,
                            2 /* COLOR_ATTACHMENT_OPTIMAL */, 5 /* SHADER_READ_ONLY_OPTIMAL */,
                            Vulkan.VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT(), Vulkan.VK_ACCESS_SHADER_READ_BIT(),
                            1 /* COLOR */, 0, 1, 0, 1);
                    VulkanFastCmd.cmdPipelineBarrier(cmdAddr,
                            Vulkan.VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT(),
                            Vulkan.VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT(),
                            0, 0, 0L, 0, 0L, 1, bar.address());
                }
                // Fallback Legacy Render Pass
                VkRenderPassBeginInfo.renderPass(pRenderPassBegin, pipe.getRenderPass());
                VkRenderPassBeginInfo.framebuffer(pRenderPassBegin, pipe.getFramebuffer(imageIndex));
                MemorySegment renderArea = VkRenderPassBeginInfo.renderArea(pRenderPassBegin);
                VkOffset2D.x(VkRect2D.offset(renderArea), 0);
                VkOffset2D.y(VkRect2D.offset(renderArea), 0);
                VkExtent2D.width(VkRect2D.extent(renderArea), width);
                VkExtent2D.height(VkRect2D.extent(renderArea), height);
                VulkanFastCmd.cmdBeginRenderPass(cmdAddr, pRenderPassBegin.address(), 0 /* VK_SUBPASS_CONTENTS_INLINE */);
                legacyRenderPassBegun = true;
            }

            // 2. Set Dynamic Viewport & Scissor
            VkViewport.y(pViewport, (float) height);
            VkViewport.width(pViewport, (float) width);
            VkViewport.height(pViewport, -(float) height);
            VulkanFastCmd.cmdSetViewport(cmdAddr, 0, 1, pViewport.address());

            VkExtent2D.width(VkRect2D.extent(pScissor), width);
            VkExtent2D.height(VkRect2D.extent(pScissor), height);
            VulkanFastCmd.cmdSetScissor(cmdAddr, 0, 1, pScissor.address());

            MemorySegment crRect = VkClearRect.rect(pClearRect);
            VkExtent2D.width(VkRect2D.extent(crRect), width);
            VkExtent2D.height(VkRect2D.extent(crRect), height);

            // 3. Render Coalesced Batches + Terrain Meshlets
            net.chiretallyn.jing_zero.shader.ShaderSystem ss = net.chiretallyn.jing_zero.shader.ShaderSystem.getInstance();
            net.minecraft.client.Minecraft mcSafe = null;
            try {
                mcSafe = net.minecraft.client.Minecraft.getInstance();
            } catch (Throwable ignored) {
            }
            boolean inWorldNow = (mcSafe != null && mcSafe.level != null);
            boolean rtActive = ss.didRtProduceFrame()
                    || (ss.hasValidRtCompositeForInWorld()
                    && inWorldNow
                    && ss.isWorldCompositePipelineActive());
            boolean skiaActive = this.skiaOverlayActive;
            boolean meshletActive = pipe.hasQueuedMeshlets() && pipe.isMeshletPipelineReady();
            if (inWorldNow && ctx.isRayTracingEnabled() && !rtActive && canLogGlitchDiag()) {
                GLITCH_DIAG_LOGGER.warn("[GlitchDiag] RT_INACTIVE_IN_WORLD didRt={} hasValidComp={} rtReady={} batches={} meshletActive={} offscreenBlits={}",
                        ss.didRtProduceFrame(), ss.hasValidRtCompositeForInWorld(), ss.isRtReady(),
                        batchCount, meshletActive, offscreenBlits.size());
            }
            int emittedDrawCalls = 0;

            if (batchCount > 0 || rtActive || skiaActive || hasGaneshOverlay || (!rtActive && meshletActive)) {
                long currentPipelineAddr = 0L;
                long pipeLayoutAddr = pipe.getPipelineLayout().address();

                pVboBind.set(ValueLayout.JAVA_LONG, 0L, vertexBuffer.address());
                VulkanFastCmd.cmdBindVertexBuffers(cmdAddr, 0, 1, pVboBind.address(), pVboOffset.address());
                VulkanFastCmd.cmdBindIndexBuffer(cmdAddr, indexBuffer.address(), 0L, 1 /* VK_INDEX_TYPE_UINT32 */);

                net.chiretallyn.jing_zero.vulkan.texture.VulkanTextureManager texMgr =
                        net.chiretallyn.jing_zero.vulkan.texture.VulkanTextureManager.getInstance();
                MemorySegment defaultSet = texMgr.getDefaultDescriptorSet();
                long currentBoundSetAddr = 0L;
                float timeSec = (float) ((System.nanoTime() - startTimeNanos) * 1e-9);

                boolean flushedMeshletsInline = false;
                if (rtActive) {
                    MemorySegment[] quadState = emitFullscreenQuad(
                            cmdAddr, pipe, texMgr, pDescSetPtr, pPushConstants, timeSec,
                            net.chiretallyn.jing_zero.vulkan.texture.VulkanTextureManager.RT_COMPOSITE_TEX_ID,
                            VulkanGraphicsPipeline.BLEND_NONE, 3);
                    if (quadState != null) {
                        currentPipelineAddr = quadState[0].address();
                        currentBoundSetAddr = quadState[1].address();
                        emittedDrawCalls++;
                    }
                } else if (meshletActive) {
                    boolean hasInlineMarker = false;
                    for (int b = 0; b < batchCount; b++) {
                        if ((batchFlags[b] & BATCH_FLAG_FLUSH_MESHLETS) != 0) {
                            hasInlineMarker = true;
                            break;
                        }
                    }
                    if (!hasInlineMarker) {
                        emittedDrawCalls += pipe.recordMeshletTerrainPass(cmd);
                        VulkanFastCmd.cmdBindVertexBuffers(cmdAddr, 0, 1, pVboBind.address(), pVboOffset.address());
                        VulkanFastCmd.cmdBindIndexBuffer(cmdAddr, indexBuffer.address(), 0L, 1 /* VK_INDEX_TYPE_UINT32 */);
                        currentPipelineAddr = 0L;
                        currentBoundSetAddr = 0L;
                        flushedMeshletsInline = true;
                    }
                }

                int lastPushIdx = -1;
                int lastHasTex = -1;
                boolean lastScissorOn = false;
                int lastScX = 0, lastScY = 0, lastScW = width, lastScH = height;
                int diagBlockAtlasId = texMgr.getBlockAtlasTextureId();
                boolean inGuiScreen = (mcSafe != null && mcSafe.screen != null);
                long nowDiagNs = System.nanoTime();
                boolean logTopDrawnNow = rtActive && !ss.isComputePtActiveMode() && inWorldNow && !inGuiScreen
                        && (nowDiagNs - lastDrawnDiagLogNanos >= 2_000_000_000L);
                int topTex0 = 0, topMode0 = 0, topIdx0 = 0;
                float topCov0 = 0f;
                for (int b = 0; b < batchCount; b++) {
                    if (batchTargetFboTexId[b] > 0) {
                        continue;
                    }
                    byte bFlags = batchFlags[b];
                    if ((bFlags & BATCH_FLAG_FLUSH_MESHLETS) != 0) {
                        if (!rtActive && meshletActive && !flushedMeshletsInline) {
                            emittedDrawCalls += pipe.recordMeshletTerrainPass(cmd);
                            VulkanFastCmd.cmdBindVertexBuffers(cmdAddr, 0, 1, pVboBind.address(), pVboOffset.address());
                            VulkanFastCmd.cmdBindIndexBuffer(cmdAddr, indexBuffer.address(), 0L, 1 /* VK_INDEX_TYPE_UINT32 */);
                            currentPipelineAddr = 0L;
                            currentBoundSetAddr = 0L;
                            lastPushIdx = -1;
                            flushedMeshletsInline = true;
                        }
                        continue;
                    }
                    int sMode = batchShaderMode[b];
                    if (rtActive && !ss.isComputePtActiveMode() && ((bFlags & BATCH_FLAG_VERTEX_BUFFER) != 0 || sMode == 1 || sMode == 2)) {
                        continue;
                    }
                    // Suppress ALL textured 3D world & first-person viewmodel Blaze3D fallback draws over HWRT
                    // (eliminates fullscreen held-item/TNT KTX2 & grey-white flashes behind crosshair while keeping untextured 3D block outline lines!)
                    // Keep entities, held items, and translucent overlays visible in Compute PT mode (Mode 1).
                    if (rtActive && !ss.isComputePtActiveMode() && (bFlags & BATCH_FLAG_WORLD_OR_VIEWMODEL) != 0 && batchTextureId[b] > 0) {
                        continue;
                    }
                    if ((bFlags & BATCH_FLAG_DEPTH_CLEAR) != 0) {
                        if ((bFlags & BATCH_FLAG_PRE_WORLD_DEPTH_CLEAR) != 0 && (rtActive || meshletActive)) {
                            continue;
                        }
                        VulkanFastCmd.cmdClearAttachments(cmdAddr, 1, pClearAtt.address(), 1, pClearRect.address());
                        continue;
                    }

                    int texId = batchTextureId[b];
                    // Multi-frame ring-safe slot sync: block oversized world/viewmodel & atlas flashes in HWRT!
                    if (rtActive && !ss.isComputePtActiveMode() && inWorldNow) {
                        // ANY untextured 3D world/viewmodel cube/mesh (idxCount=72 seen 1974x in GlitchDiag!)
                        // MUST be suppressed in HWRT regardless of screen coverage (only thin block outline <= 24 idx stays!).
                        if (!inGuiScreen && texId == 0 && (bFlags & BATCH_FLAG_WORLD_OR_VIEWMODEL) != 0 && batchIndexCount[b] >= 30) {
                            continue;
                        }
                        if (texId > 0
                                && texId != net.chiretallyn.jing_zero.vulkan.texture.VulkanTextureManager.RT_COMPOSITE_TEX_ID
                                && texId != net.chiretallyn.jing_zero.vulkan.texture.VulkanTextureManager.MOON_CUSTOM_TEX_ID
                                && !texMgr.hasTexture(texId)) {
                            glitchDiagSuppressedCount++;
                            if (canLogGlitchDiag()) {
                                GLITCH_DIAG_LOGGER.warn("[GlitchDiag] MISSING_TEX_WHITE_FLASH_BLOCKED texId={} idxCount={} flags=0x{} sMode={} totalBlocked={}",
                                        texId, batchIndexCount[b], Integer.toHexString(bFlags & 0xFF), sMode, glitchDiagSuppressedCount);
                            }
                            continue;
                        }
                        boolean isBlockAtlasTex = (texId > 0 && texId == diagBlockAtlasId);
                        boolean isKtx2SliceTex = (texId >= net.chiretallyn.jing_zero.vulkan.texture.VulkanTextureManager.KTX2_SLICE_TEX_BASE_ID
                                && texId < net.chiretallyn.jing_zero.vulkan.texture.VulkanTextureManager.SKIA_IMAGE_TEX_BASE_ID);
                        if (isBlockAtlasTex || isKtx2SliceTex) {
                            // Unconditionally block stray block-atlas AND 2D KTX2 slice draws originating from 3D world/viewmodel passes in HWRT.
                            if ((bFlags & BATCH_FLAG_WORLD_OR_VIEWMODEL) != 0) {
                                glitchDiagSuppressedCount++;
                                if (canLogGlitchDiag()) {
                                    GLITCH_DIAG_LOGGER.warn("[GlitchDiag] WORLD_TEX_FLASH_BLOCKED texId={} ktx2={} idxCount={} flags=0x{} sMode={} totalBlocked={}",
                                            texId, isKtx2SliceTex, batchIndexCount[b], Integer.toHexString(bFlags & 0xFF), sMode, glitchDiagSuppressedCount);
                                }
                                continue;
                            }
                            // HARD RULE: block-atlas / KTX2 slice quads are ONLY ever allowed as GUI/hotbar item icons.
                            // Anything else (no GUI_ITEM flag) is deleted unconditionally, regardless of size or position.
                            float cov = estimateBatchNdcCoverage(b);
                            boolean outsideHotbar = !inGuiScreen && !isBatchInBottomHotbarBand(b);
                            float maxAllowedCov = inGuiScreen ? 0.055f : 0.015f;
                            if (((bFlags & BATCH_FLAG_GUI_ITEM) == 0) || cov > maxAllowedCov || outsideHotbar) {
                                glitchDiagSuppressedCount++;
                                if (canLogGlitchDiag()) {
                                    GLITCH_DIAG_LOGGER.warn("[GlitchDiag] ATLAS_OR_KTX2_FLASH_BLOCKED texId={} ktx2={} cov={} outsideHotbar={} idxCount={} flags=0x{} sMode={} inGui={} totalBlocked={}",
                                            texId, isKtx2SliceTex, String.format("%.3f", cov), outsideHotbar, batchIndexCount[b],
                                            Integer.toHexString(bFlags & 0xFF), sMode, inGuiScreen, glitchDiagSuppressedCount);
                                }
                                continue;
                            }
                        } else if (!inGuiScreen && texId > 0
                                && texId != net.chiretallyn.jing_zero.vulkan.texture.VulkanTextureManager.RT_COMPOSITE_TEX_ID
                                && texId != net.chiretallyn.jing_zero.vulkan.texture.VulkanTextureManager.MOON_CUSTOM_TEX_ID
                                && texId < net.chiretallyn.jing_zero.vulkan.texture.VulkanTextureManager.SKIA_GANESH_OVERLAY_TEX_BASE) {
                            float cov = estimateBatchNdcCoverage(b);
                            if (cov > 0.16f) {
                                glitchDiagSuppressedCount++;
                                if (canLogGlitchDiag()) {
                                    GLITCH_DIAG_LOGGER.warn("[GlitchDiag] OVERSIZED_TEX_FLASH_BLOCKED texId={} cov={} idxCount={} flags=0x{} sMode={} totalBlocked={}",
                                            texId, String.format("%.3f", cov), batchIndexCount[b],
                                            Integer.toHexString(bFlags & 0xFF), sMode, glitchDiagSuppressedCount);
                                }
                                continue;
                            }
                            if (logTopDrawnNow && cov > topCov0) {
                                topCov0 = cov;
                                topTex0 = texId;
                                topMode0 = sMode;
                                topIdx0 = batchIndexCount[b];
                            }
                        }
                        if (!inGuiScreen && texId == 0 && (bFlags & BATCH_FLAG_WORLD_OR_VIEWMODEL) != 0 && batchIndexCount[b] >= 6) {
                            float cov = estimateBatchNdcCoverage(b);
                            if (cov > 0.12f) {
                                glitchDiagSuppressedCount++;
                                if (canLogGlitchDiag()) {
                                    GLITCH_DIAG_LOGGER.warn("[GlitchDiag] GRAY_WORLD_QUAD_FLASH_BLOCKED cov={} idxCount={} flags=0x{} color=({},{},{},{}) totalBlocked={}",
                                            String.format("%.2f", cov), batchIndexCount[b], Integer.toHexString(bFlags & 0xFF),
                                            String.format("%.2f", batchColorMod4[b * 4]), String.format("%.2f", batchColorMod4[b * 4 + 1]),
                                            String.format("%.2f", batchColorMod4[b * 4 + 2]), String.format("%.2f", batchColorMod4[b * 4 + 3]),
                                            glitchDiagSuppressedCount);
                                }
                                continue;
                            }
                        }
                    }

                    MemorySegment targetPipe = pipe.getOrCreatePipeline(batchPipelineKey[b]);
                    long targetPipeAddr = (targetPipe != null) ? targetPipe.address() : 0L;
                    if (targetPipeAddr != 0L && targetPipeAddr != currentPipelineAddr) {
                        VulkanFastCmd.cmdBindPipeline(cmdAddr, 0 /* GRAPHICS */, targetPipeAddr);
                        currentPipelineAddr = targetPipeAddr;
                    }

                    MemorySegment targetSet = defaultSet;
                    int hasTex = 0;
                    if (sMode == 2 && texMgr.hasMoonCustomDescriptor()) {
                        targetSet = texMgr.getMoonDescriptorSet();
                        hasTex = 1;
                    } else if (texId > 0) {
                        if (texId == net.chiretallyn.jing_zero.vulkan.texture.VulkanTextureManager.RT_COMPOSITE_TEX_ID
                                || texId == net.chiretallyn.jing_zero.vulkan.texture.VulkanTextureManager.MOON_CUSTOM_TEX_ID
                                || texMgr.hasTexture(texId)) {
                            targetSet = texMgr.getDescriptorSet(texId);
                            hasTex = 1;
                        } else {
                            // Never paint solid white defaultSet for an unregistered texture ID!
                            if (canLogGlitchDiag()) {
                                GLITCH_DIAG_LOGGER.warn("[GlitchDiag] MISSING_TEX_SKIPPED_UI texId={} idxCount={} flags=0x{}",
                                        texId, batchIndexCount[b], Integer.toHexString(bFlags & 0xFF));
                            }
                            continue;
                        }
                    }

                    long targetSetAddr = (targetSet != null) ? targetSet.address() : 0L;
                    if (targetSetAddr != 0L && targetSetAddr != currentBoundSetAddr) {
                        pDescSetPtr.set(ValueLayout.JAVA_LONG, 0L, targetSetAddr);
                        VulkanFastCmd.cmdBindDescriptorSets(cmdAddr, 0, pipeLayoutAddr, 0, 1, pDescSetPtr.address(), 0, 0L);
                        currentBoundSetAddr = targetSetAddr;
                    }

                    // Skip redundant 96-byte push-constant upload if identical to last emitted batch
                    boolean pushChanged = (lastPushIdx < 0
                            || lastHasTex != hasTex
                            || batchShaderMode[lastPushIdx] != sMode
                            || Float.floatToRawIntBits(batchAlphaCutout[lastPushIdx]) != Float.floatToRawIntBits(batchAlphaCutout[b])
                            || !arraysEqualRange(batchColorMod4, lastPushIdx * 4, batchColorMod4, b * 4, 4)
                            || !arraysEqualRange(batchMvp16, lastPushIdx * 16, batchMvp16, b * 16, 16));

                    if (pushChanged) {
                        MemorySegment.copy(batchMvp16, b * 16, pPushConstants, ValueLayout.JAVA_FLOAT, 0L, 16);
                        MemorySegment.copy(batchColorMod4, b * 4, pPushConstants, ValueLayout.JAVA_FLOAT, 64L, 4);
                        pPushConstants.setAtIndex(ValueLayout.JAVA_INT, 20, hasTex);
                        pPushConstants.setAtIndex(ValueLayout.JAVA_INT, 21, sMode);
                        pPushConstants.setAtIndex(ValueLayout.JAVA_FLOAT, 22, timeSec);
                        pPushConstants.setAtIndex(ValueLayout.JAVA_FLOAT, 23, batchAlphaCutout[b]);
                        VulkanFastCmd.cmdPushConstants(cmdAddr, pipeLayoutAddr,
                                1 /* VERTEX */ | 16 /* FRAGMENT */, 0, 96, pPushConstants.address());
                        lastPushIdx = b;
                        lastHasTex = hasTex;
                    }

                    // Apply per-batch scissor (OpenGL bottom-left origin -> Vulkan top-left origin, clamped to viewport)
                    boolean scOn = batchScissorEnabled[b];
                    int scX = 0, scY = 0, scW = width, scH = height;
                    if (scOn) {
                        int x0 = Math.max(0, Math.min(width, batchScissorX[b]));
                        int y0 = Math.max(0, Math.min(height, height - (batchScissorY[b] + batchScissorH[b])));
                        int x1 = Math.max(x0, Math.min(width, batchScissorX[b] + batchScissorW[b]));
                        int y1 = Math.max(y0, Math.min(height, height - batchScissorY[b]));
                        scX = x0;
                        scY = y0;
                        scW = x1 - x0;
                        scH = y1 - y0;
                        if (scW <= 0 || scH <= 0) {
                            continue;
                        }
                    }
                    if (scOn != lastScissorOn || scX != lastScX || scY != lastScY || scW != lastScW || scH != lastScH) {
                        VkOffset2D.x(VkRect2D.offset(pScissor), scX);
                        VkOffset2D.y(VkRect2D.offset(pScissor), scY);
                        VkExtent2D.width(VkRect2D.extent(pScissor), scW);
                        VkExtent2D.height(VkRect2D.extent(pScissor), scH);
                        VulkanFastCmd.cmdSetScissor(cmdAddr, 0, 1, pScissor.address());
                        lastScissorOn = scOn;
                        lastScX = scX;
                        lastScY = scY;
                        lastScW = scW;
                        lastScH = scH;
                    }

                    VulkanFastCmd.cmdDrawIndexed(cmdAddr, batchIndexCount[b], 1, batchFirstIndex[b], batchVertexOffset[b], 0);
                    emittedDrawCalls++;
                }

                if (logTopDrawnNow && topTex0 > 0) {
                    lastDrawnDiagLogNanos = nowDiagNs;
                    GLITCH_DIAG_LOGGER.info("[GlitchDiag-TopInWorld2D] texId={} sMode={} cov={} idxCount={} suppressedTotal={}",
                            topTex0, topMode0, String.format("%.3f", topCov0), topIdx0, glitchDiagSuppressedCount);
                }

                // Restore full-viewport scissor before fullscreen offscreen / Skia overlay composites
                if (lastScissorOn) {
                    VkOffset2D.x(VkRect2D.offset(pScissor), 0);
                    VkOffset2D.y(VkRect2D.offset(pScissor), 0);
                    VkExtent2D.width(VkRect2D.extent(pScissor), width);
                    VkExtent2D.height(VkRect2D.extent(pScissor), height);
                    VulkanFastCmd.cmdSetScissor(cmdAddr, 0, 1, pScissor.address());
                }

                // Composite any offscreen RenderTarget / PostChain blits targeted to main backbuffer
                // (skipped when HWRT owns the 3D main viewport so stale MainRenderTarget/PostChain blits never flash fullscreen!)
                if (!rtActive) {
                    int skipBlockAtlasId = texMgr.getBlockAtlasTextureId();
                    for (var blit : offscreenBlits) {
                        if (blit.toMainScreen() && blit.srcTexId() != skipBlockAtlasId && texMgr.hasTexture(blit.srcTexId())) {
                            emitFullscreenQuad(
                                    cmdAddr, pipe, texMgr, pDescSetPtr, pPushConstants, timeSec,
                                    blit.srcTexId(), VulkanGraphicsPipeline.BLEND_ALPHA, 0);
                            emittedDrawCalls++;
                        }
                    }
                }

                // Composite Skia 2D Vector UI Overlay cleanly on top of scene & GUI batches
                if (hasGaneshOverlay) {
                    emitFullscreenQuad(
                            cmdAddr, pipe, texMgr, pDescSetPtr, pPushConstants, timeSec,
                            ganeshTexId, VulkanGraphicsPipeline.BLEND_PREMUL, 0);
                    emittedDrawCalls++;
                } else if (skiaActive && texMgr.hasTexture(net.chiretallyn.jing_zero.vulkan.texture.VulkanTextureManager.SKIA_2D_OVERLAY_TEX_ID)) {
                    emitFullscreenQuad(
                            cmdAddr, pipe, texMgr, pDescSetPtr, pPushConstants, timeSec,
                            net.chiretallyn.jing_zero.vulkan.texture.VulkanTextureManager.SKIA_2D_OVERLAY_TEX_ID,
                            VulkanGraphicsPipeline.BLEND_ALPHA, 0);
                    emittedDrawCalls++;
                }
            }

            VulkanBatchCallScheduler.getInstance().recordDrawStats(
                    rawRecordedDrawsThisFrame, emittedDrawCalls,
                    currentVertexOffset * 36L + currentIndexOffset * 4L);

            // 4. End Render Pass / Dynamic Rendering, run optional post-tonemap LDR DeepDVC, & ALWAYS transition
            //    swapchain directly to PRESENT_SRC_KHR inside the main command buffer (ZERO post-submit stalls!)
            var swapchainObj = ctx.getSwapchain();
            boolean inMenuOrGui = false;
            try {
                var mcInst = net.minecraft.client.Minecraft.getInstance();
                inMenuOrGui = (mcInst != null && mcInst.screen != null);
            } catch (Throwable ignored) {
            }
            // Never apply Streamline DeepDVC over open menus/settings/inventories, and never run
            // sl.deepdvc.dll 2.14.16 in-place over BGRA8 swapchain UI (prevents progressive menu &
            // stationary sky/bread gamma runaway).
            boolean runPostTonemapDeepDvc = useDynamicRendering && rtActive && !inMenuOrGui && ss.isDeepDvcEnabled()
                    && swapchainObj != null && (swapchainObj.getImageUsageFlags() & 8 /* STORAGE_BIT */) != 0
                    && colorView != null && !colorView.equals(MemorySegment.NULL)
                    && VulkanDlssUpscaler.getInstance().isReady()
                    && !VulkanDlssUpscaler.getInstance().hasFailedBind();
            if (useDynamicRendering) {
                pipe.endDynamicRendering(cmd);
                dynamicRenderingBegun = false;
                VulkanBatchCallScheduler sched = VulkanBatchCallScheduler.getInstance();
                if (runPostTonemapDeepDvc) {
                    // Transition tonemapped LDR UNORM swapchain COLOR_ATTACHMENT_OPTIMAL -> GENERAL for DeepDVC
                    MemorySegment preDvc = sched.borrowImageBarrierArray(1);
                    VulkanBatchCallScheduler.writeImageBarrier(preDvc, 0, swapImage.address(),
                            2 /* COLOR_ATTACHMENT_OPTIMAL */, 1 /* GENERAL */,
                            Vulkan.VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT(),
                            Vulkan.VK_ACCESS_SHADER_READ_BIT() | Vulkan.VK_ACCESS_SHADER_WRITE_BIT(),
                            1 /* COLOR */, 0, 1, 0, 1);
                    VulkanFastCmd.cmdPipelineBarrier(cmdAddr,
                            Vulkan.VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT(),
                            Vulkan.VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT(),
                            0, 0, 0L, 0, 0L, 1, preDvc.address());
                    VulkanDlssUpscaler.getInstance().executeDeepDvc(
                            cmd, swapImage, colorView, 0L,
                            width, height, swapchainObj.getImageFormat(), swapchainObj.getImageUsageFlags(),
                            0.0f, 0.0f, false, (float) Math.toRadians(70.0), ss.getFrameCounter());
                    // Transition swapchain GENERAL -> PRESENT_SRC_KHR (and restore Ganesh overlay if active)
                    MemorySegment bars = sched.borrowImageBarrierArray(2);
                    VulkanBatchCallScheduler.writeImageBarrier(bars, 0, swapImage.address(),
                            1 /* GENERAL */, 1000001002 /* PRESENT_SRC_KHR */,
                            Vulkan.VK_ACCESS_SHADER_WRITE_BIT(), 0,
                            1 /* COLOR */, 0, 1, 0, 1);
                    int postCount = 1;
                    int srcStage = Vulkan.VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT();
                    int dstStage = Vulkan.VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT();
                    if (hasGaneshOverlay) {
                        VulkanBatchCallScheduler.writeImageBarrier(bars, 1, ganeshImgAddr,
                                5 /* SHADER_READ_ONLY_OPTIMAL */, 2 /* COLOR_ATTACHMENT_OPTIMAL */,
                                Vulkan.VK_ACCESS_SHADER_READ_BIT(), Vulkan.VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT(),
                                1 /* COLOR */, 0, 1, 0, 1);
                        postCount = 2;
                        srcStage |= Vulkan.VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT();
                        dstStage |= Vulkan.VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT();
                    }
                    VulkanFastCmd.cmdPipelineBarrier(cmdAddr,
                            srcStage, dstStage,
                            0, 0, 0L, 0, 0L, postCount, bars.address());
                    sched.recordBarrierBatch(postCount + 1);
                } else {
                    MemorySegment bars = sched.borrowImageBarrierArray(2);
                    VulkanBatchCallScheduler.writeImageBarrier(bars, 0, swapImage.address(),
                            2 /* COLOR_ATTACHMENT_OPTIMAL */, 1000001002 /* PRESENT_SRC_KHR */,
                            Vulkan.VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT(), 0,
                            1 /* COLOR */, 0, 1, 0, 1);
                    int postCount = 1;
                    int srcStage = Vulkan.VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT();
                    int dstStage = Vulkan.VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT();
                    if (hasGaneshOverlay) {
                        VulkanBatchCallScheduler.writeImageBarrier(bars, 1, ganeshImgAddr,
                                5 /* SHADER_READ_ONLY_OPTIMAL */, 2 /* COLOR_ATTACHMENT_OPTIMAL */,
                                Vulkan.VK_ACCESS_SHADER_READ_BIT(), Vulkan.VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT(),
                                1 /* COLOR */, 0, 1, 0, 1);
                        postCount = 2;
                        srcStage |= Vulkan.VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT();
                        dstStage |= Vulkan.VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT();
                    }
                    VulkanFastCmd.cmdPipelineBarrier(cmdAddr,
                            srcStage, dstStage,
                            0, 0, 0L, 0, 0L, postCount, bars.address());
                    sched.recordBarrierBatch(postCount);
                }
                this.leftSwapchainInColorAttachment = false;
            } else {
                VulkanFastCmd.cmdEndRenderPass(cmdAddr);
                legacyRenderPassBegun = false;
                if (hasGaneshOverlay) {
                    VulkanBatchCallScheduler sched = VulkanBatchCallScheduler.getInstance();
                    MemorySegment bar = sched.borrowImageBarrierArray(1);
                    VulkanBatchCallScheduler.writeImageBarrier(bar, 0, ganeshImgAddr,
                            5 /* SHADER_READ_ONLY_OPTIMAL */, 2 /* COLOR_ATTACHMENT_OPTIMAL */,
                            Vulkan.VK_ACCESS_SHADER_READ_BIT(), Vulkan.VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT(),
                            1 /* COLOR */, 0, 1, 0, 1);
                    VulkanFastCmd.cmdPipelineBarrier(cmdAddr,
                            Vulkan.VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT(),
                            Vulkan.VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT(),
                            0, 0, 0L, 0, 0L, 1, bar.address());
                }
                this.leftSwapchainInColorAttachment = false;
            }
        } finally {
            // Safety invariant (VUID-vkEndCommandBuffer-commandBuffer-00060): never leave an open render pass on exception
            if (dynamicRenderingBegun) {
                try {
                    pipe.endDynamicRendering(cmd);
                } catch (Throwable ignored) {
                }
            } else if (legacyRenderPassBegun) {
                try {
                    VulkanFastCmd.cmdEndRenderPass(cmd.address());
                } catch (Throwable ignored) {
                }
            }
            // 5. Reset frame state and sync streaming slot cleanly with VulkanContext frame ring
            currentVertexOffset = 0L;
            currentIndexOffset = 0L;
            batchCount = 0;
            rawRecordedDrawsThisFrame = 0;
            this.skiaOverlayActive = false;
            this.skiaGaneshOverlayTexId = 0;
            this.skiaGaneshOverlayImageAddr = 0L;
            this.guiItemPbrActive = false;
            this.recordingVertexBuffer = false;
            int nextSlot = (ctx.isInitialized() ? ((ctx.getCurrentFrame() + 1) % FRAME_SLOTS) : ((activeSlot + 1) % FRAME_SLOTS));
            selectSlot(nextSlot);
            stateAdditiveBlend = false;
            stateBlendEnabled = true;
            stateDepthTest = false;
            stateDepthWrite = false;
            statePolygonOffset = false;
            worldRenderPhase = false;
            worldPhaseSeenThisFrame = false;
            meshletMarkerEmittedThisFrame = false;
            pipe.clearQueuedMeshlets();
            VulkanGlBridge.discardPendingOffscreenOps();
            net.chiretallyn.jing_zero.shader.ShaderSystem.getInstance().resetFrameFlag();
            prof.end(net.chiretallyn.jing_zero.profiler.ProfilerDomain.JZ_VULKAN, profT0, "VulkanDrawBridge::flush");
        }
    }

    private MemorySegment ensureOffscreenDepthView(MemorySegment cmd, long cmdAddr, int reqW, int reqH) {
        VulkanContext ctx = VulkanContext.getInstance();
        if (!ctx.isInitialized() || reqW <= 0 || reqH <= 0) {
            return MemorySegment.NULL;
        }
        boolean reallocated = false;
        if (offscreenDepthCarrier == null || offscreenDepthW < reqW || offscreenDepthH < reqH) {
            int newW = Math.max(reqW, Math.max(offscreenDepthW, 1920));
            int newH = Math.max(reqH, Math.max(offscreenDepthH, 1080));
            final var oldCarrier = offscreenDepthCarrier;
            offscreenDepthCarrier = null;
            if (oldCarrier != null) {
                ctx.deferCleanup(oldCarrier::close);
            }
            offscreenDepthCarrier = ctx.createImageCarrier(
                    newW, newH, 126 /* VK_FORMAT_D32_SFLOAT */,
                    32 /* VK_IMAGE_USAGE_DEPTH_STENCIL_ATTACHMENT_BIT */, 1);
            offscreenDepthW = newW;
            offscreenDepthH = newH;
            reallocated = true;
        }
        if (offscreenDepthCarrier == null) {
            return MemorySegment.NULL;
        }
        if (reallocated) {
            var sched = VulkanBatchCallScheduler.getInstance();
            MemorySegment bar = sched.borrowImageBarrierArray(1);
            VulkanBatchCallScheduler.writeImageBarrier(bar, 0, offscreenDepthCarrier.image().address(),
                    0 /* UNDEFINED */, 3 /* DEPTH_STENCIL_ATTACHMENT_OPTIMAL */,
                    0, Vulkan.VK_ACCESS_DEPTH_STENCIL_ATTACHMENT_WRITE_BIT() | Vulkan.VK_ACCESS_DEPTH_STENCIL_ATTACHMENT_READ_BIT(),
                    2 /* DEPTH */, 0, 1, 0, 1);
            VulkanFastCmd.cmdPipelineBarrier(cmdAddr,
                    Vulkan.VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT(),
                    Vulkan.VK_PIPELINE_STAGE_EARLY_FRAGMENT_TESTS_BIT(),
                    0, 0, 0L, 0, 0L, 1, bar.address());
        }
        return offscreenDepthCarrier.imageView();
    }

    private void executeOffscreenRenderTargets(
            MemorySegment cmd,
            long cmdAddr,
            VulkanGraphicsPipeline pipe,
            net.chiretallyn.jing_zero.vulkan.texture.VulkanTextureManager texMgr,
            java.util.List<VulkanGlBridge.PendingOffscreenClear> clears,
            java.util.List<VulkanGlBridge.PendingOffscreenBlit> blits,
            float timeSec) {
        int firstOffB = -1;
        for (int b = 0; b < batchCount; b++) {
            if (batchTargetFboTexId[b] > 0) {
                firstOffB = b;
                break;
            }
        }
        if (clears.isEmpty() && blits.isEmpty() && firstOffB < 0) {
            return;
        }

        var sched = VulkanBatchCallScheduler.getInstance();
        int ci = 0;
        int li = 0;
        int bi = (firstOffB >= 0) ? firstOffB : batchCount;
        boolean boundOffscreenBuffers = false;
        MemorySegment defaultSet = texMgr.getDefaultDescriptorSet();
        long pipeLayoutAddr = pipe.getPipelineLayout().address();

        try (Arena tmpArena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
            while (ci < clears.size() || li < blits.size() || bi < batchCount) {
                while (bi < batchCount && batchTargetFboTexId[bi] <= 0) {
                    bi++;
                }
                int clearSeq = (ci < clears.size()) ? clears.get(ci).opSeq() : Integer.MAX_VALUE;
                int blitSeq = (li < blits.size()) ? blits.get(li).opSeq() : Integer.MAX_VALUE;
                int drawSeq = (bi < batchCount) ? batchOffscreenSeq[bi] : Integer.MAX_VALUE;

                if (clearSeq == Integer.MAX_VALUE && blitSeq == Integer.MAX_VALUE && drawSeq == Integer.MAX_VALUE) {
                    break;
                }

                if (clearSeq <= blitSeq && clearSeq <= drawSeq) {
                    var c = clears.get(ci++);
                    MemorySegment img = texMgr.getTextureImage(c.texId());
                    if (img.equals(MemorySegment.NULL)) continue;
                    MemorySegment bar = sched.borrowImageBarrierArray(1);
                    VulkanBatchCallScheduler.writeImageBarrier(bar, 0, img.address(), 5, 7,
                            Vulkan.VK_ACCESS_SHADER_READ_BIT(), Vulkan.VK_ACCESS_TRANSFER_WRITE_BIT(), 1, 0, 1, 0, 1);
                    VulkanFastCmd.cmdPipelineBarrier(cmdAddr,
                            Vulkan.VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT(), 4096,
                            0, 0, 0L, 0, 0L, 1, bar.address());

                    MemorySegment cv = VkClearColorValue.allocate(tmpArena);
                    VkClearColorValue.float32(cv, 0, c.r());
                    VkClearColorValue.float32(cv, 1, c.g());
                    VkClearColorValue.float32(cv, 2, c.b());
                    VkClearColorValue.float32(cv, 3, c.a());
                    MemorySegment rng = VkImageSubresourceRange.allocate(tmpArena);
                    VkImageSubresourceRange.aspectMask(rng, 1);
                    VkImageSubresourceRange.baseMipLevel(rng, 0);
                    VkImageSubresourceRange.levelCount(rng, 1);
                    VkImageSubresourceRange.baseArrayLayer(rng, 0);
                    VkImageSubresourceRange.layerCount(rng, 1);
                    VulkanFastCmd.cmdClearColorImage(cmdAddr, img.address(), 7, cv.address(), 1, rng.address());

                    VulkanBatchCallScheduler.writeImageBarrier(bar, 0, img.address(), 7, 5,
                            Vulkan.VK_ACCESS_TRANSFER_WRITE_BIT(), Vulkan.VK_ACCESS_SHADER_READ_BIT(), 1, 0, 1, 0, 1);
                    VulkanFastCmd.cmdPipelineBarrier(cmdAddr,
                            4096, Vulkan.VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT(),
                            0, 0, 0L, 0, 0L, 1, bar.address());
                } else if (blitSeq <= drawSeq) {
                    var blit = blits.get(li++);
                    if (!blit.toMainScreen()) {
                        texMgr.recordImageBlit(cmd, blit.srcTexId(), blit.sx0(), blit.sy0(), blit.sx1(), blit.sy1(),
                                blit.dstTexId(), blit.dx0(), blit.dy0(), blit.dx1(), blit.dy1(), blit.linearFilter());
                    }
                } else {
                    int fboTexId = batchTargetFboTexId[bi];
                    int nextBarrierSeq = Math.min(clearSeq, blitSeq);
                    MemorySegment fboImg = texMgr.getTextureImage(fboTexId);
                    MemorySegment fboView = texMgr.getTextureImageView(fboTexId);
                    int fw = texMgr.getTextureWidth(fboTexId);
                    int fh = texMgr.getTextureHeight(fboTexId);

                    if (fboImg.equals(MemorySegment.NULL) || fboView.equals(MemorySegment.NULL) || fw <= 0 || fh <= 0) {
                        while (bi < batchCount && (batchTargetFboTexId[bi] <= 0
                                || (batchTargetFboTexId[bi] == fboTexId && batchOffscreenSeq[bi] < nextBarrierSeq))) {
                            bi++;
                        }
                        continue;
                    }

                    if (!boundOffscreenBuffers) {
                        pVboBind.set(ValueLayout.JAVA_LONG, 0L, vertexBuffer.address());
                        VulkanFastCmd.cmdBindVertexBuffers(cmdAddr, 0, 1, pVboBind.address(), pVboOffset.address());
                        VulkanFastCmd.cmdBindIndexBuffer(cmdAddr, indexBuffer.address(), 0L, 1);
                        boundOffscreenBuffers = true;
                    }

                    MemorySegment depthView = ensureOffscreenDepthView(cmd, cmdAddr, fw, fh);
                    MemorySegment bar = sched.borrowImageBarrierArray(1);
                    VulkanBatchCallScheduler.writeImageBarrier(bar, 0, fboImg.address(), 5, 2,
                            Vulkan.VK_ACCESS_SHADER_READ_BIT(),
                            Vulkan.VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT() | Vulkan.VK_ACCESS_COLOR_ATTACHMENT_READ_BIT(),
                            1, 0, 1, 0, 1);
                    VulkanFastCmd.cmdPipelineBarrier(cmdAddr,
                            Vulkan.VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT(),
                            Vulkan.VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT(),
                            0, 0, 0L, 0, 0L, 1, bar.address());

                    pipe.beginDynamicRendering(cmd, fboView, depthView, fw, fh, false, 0f, 0f, 0f, 0f, true);

                    VkViewport.y(pViewport, (float) fh);
                    VkViewport.width(pViewport, (float) fw);
                    VkViewport.height(pViewport, -(float) fh);
                    VulkanFastCmd.cmdSetViewport(cmdAddr, 0, 1, pViewport.address());
                    VkExtent2D.width(VkRect2D.extent(pScissor), fw);
                    VkExtent2D.height(VkRect2D.extent(pScissor), fh);
                    VulkanFastCmd.cmdSetScissor(cmdAddr, 0, 1, pScissor.address());

                    long curPipe = 0L;
                    long curSet = 0L;
                    while (bi < batchCount) {
                        if (batchTargetFboTexId[bi] <= 0) {
                            bi++;
                            continue;
                        }
                        if (batchTargetFboTexId[bi] != fboTexId || batchOffscreenSeq[bi] >= nextBarrierSeq) {
                            break;
                        }
                        int b = bi++;
                        if ((batchFlags[b] & BATCH_FLAG_DEPTH_CLEAR) != 0) continue;

                        MemorySegment tp = pipe.getOrCreatePipeline(batchPipelineKey[b]);
                        long tpAddr = (tp != null) ? tp.address() : 0L;
                        if (tpAddr != 0L && tpAddr != curPipe) {
                            VulkanFastCmd.cmdBindPipeline(cmdAddr, 0, tpAddr);
                            curPipe = tpAddr;
                        }
                        int texId = batchTextureId[b];
                        MemorySegment ts = (texId > 0 && texMgr.hasTexture(texId))
                                ? texMgr.getDescriptorSet(texId) : defaultSet;
                        int hasTex = (texId > 0) ? 1 : 0;
                        long tsAddr = (ts != null) ? ts.address() : 0L;
                        if (tsAddr != 0L && tsAddr != curSet) {
                            pDescSetPtr.set(ValueLayout.JAVA_LONG, 0L, tsAddr);
                            VulkanFastCmd.cmdBindDescriptorSets(cmdAddr, 0, pipeLayoutAddr, 0, 1, pDescSetPtr.address(), 0, 0L);
                            curSet = tsAddr;
                        }
                        MemorySegment.copy(batchMvp16, b * 16, pPushConstants, ValueLayout.JAVA_FLOAT, 0L, 16);
                        MemorySegment.copy(batchColorMod4, b * 4, pPushConstants, ValueLayout.JAVA_FLOAT, 64L, 4);
                        pPushConstants.setAtIndex(ValueLayout.JAVA_INT, 20, hasTex);
                        pPushConstants.setAtIndex(ValueLayout.JAVA_INT, 21, batchShaderMode[b]);
                        pPushConstants.setAtIndex(ValueLayout.JAVA_FLOAT, 22, timeSec);
                        pPushConstants.setAtIndex(ValueLayout.JAVA_FLOAT, 23, batchAlphaCutout[b]);
                        VulkanFastCmd.cmdPushConstants(cmdAddr, pipeLayoutAddr, 1 | 16, 0, 96, pPushConstants.address());
                        VulkanFastCmd.cmdDrawIndexed(cmdAddr, batchIndexCount[b], 1, batchFirstIndex[b], batchVertexOffset[b], 0);
                    }

                    pipe.endDynamicRendering(cmd);

                    VulkanBatchCallScheduler.writeImageBarrier(bar, 0, fboImg.address(), 2, 5,
                            Vulkan.VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT(), Vulkan.VK_ACCESS_SHADER_READ_BIT(),
                            1, 0, 1, 0, 1);
                    VulkanFastCmd.cmdPipelineBarrier(cmdAddr,
                            Vulkan.VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT(),
                            Vulkan.VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT(),
                            0, 0, 0L, 0, 0L, 1, bar.address());
                }
            }
        }
    }

    private MemorySegment[] emitFullscreenQuad(
            long cmdAddr,
            VulkanGraphicsPipeline pipe,
            net.chiretallyn.jing_zero.vulkan.texture.VulkanTextureManager texMgr,
            MemorySegment pSets,
            MemorySegment pPushValues,
            float timeSec,
            int textureId,
            int blendMode,
            int shaderMode) {
        if ((currentVertexOffset * 36L + 144L) > activeVertexBufferCapacity
                || (currentIndexOffset * 4L + 24L) > activeIndexBufferCapacity) {
            return null;
        }
        int baseV = (int) currentVertexOffset;
        int firstI = (int) currentIndexOffset;
        float[][] corners = {
                {-1f, -1f, 0f, 1f},
                { 1f, -1f, 1f, 1f},
                { 1f,  1f, 1f, 0f},
                {-1f,  1f, 0f, 0f}
        };
        for (int c = 0; c < 4; c++) {
            long vOff = (currentVertexOffset + c) * 36L;
            mappedVertices.set(ValueLayout.JAVA_FLOAT, vOff, corners[c][0]);
            mappedVertices.set(ValueLayout.JAVA_FLOAT, vOff + 4L, corners[c][1]);
            mappedVertices.set(ValueLayout.JAVA_FLOAT, vOff + 8L, 0.5f);
            mappedVertices.set(ValueLayout.JAVA_FLOAT, vOff + 12L, 1f);
            mappedVertices.set(ValueLayout.JAVA_FLOAT, vOff + 16L, 1f);
            mappedVertices.set(ValueLayout.JAVA_FLOAT, vOff + 20L, 1f);
            mappedVertices.set(ValueLayout.JAVA_FLOAT, vOff + 24L, 1f);
            mappedVertices.set(ValueLayout.JAVA_FLOAT, vOff + 28L, corners[c][2]);
            mappedVertices.set(ValueLayout.JAVA_FLOAT, vOff + 32L, corners[c][3]);
        }
        int[] qIdx = {0, 1, 2, 2, 3, 0};
        for (int k = 0; k < 6; k++) {
            mappedIndices.set(ValueLayout.JAVA_INT, (currentIndexOffset + k) * 4L, baseV + qIdx[k]);
        }
        currentVertexOffset += 4;
        currentIndexOffset += 6;

        boolean writeRtDepth = (shaderMode == 3);
        int compKey = VulkanGraphicsPipeline.makeStateKey(blendMode, writeRtDepth, writeRtDepth, 7, false);
        MemorySegment compPipe = pipe.getOrCreatePipeline(compKey);
        VulkanFastCmd.cmdBindPipeline(cmdAddr, 0, compPipe.address());

        MemorySegment texSet = texMgr.getDescriptorSet(textureId);
        pSets.set(ValueLayout.JAVA_LONG, 0, texSet.address());
        VulkanFastCmd.cmdBindDescriptorSets(cmdAddr, 0, pipe.getPipelineLayout().address(), 0, 1, pSets.address(), 0, 0L);

        float[] id = {1,0,0,0, 0,1,0,0, 0,0,1,0, 0,0,0,1};
        for (int i = 0; i < 16; i++) pPushValues.setAtIndex(ValueLayout.JAVA_FLOAT, i, id[i]);
        if (shaderMode == 3) {
            net.chiretallyn.jing_zero.shader.ShaderSystem ss = net.chiretallyn.jing_zero.shader.ShaderSystem.getInstance();
            pPushValues.setAtIndex(ValueLayout.JAVA_FLOAT, 16, ss.getCompositeRcasSharpness());
            pPushValues.setAtIndex(ValueLayout.JAVA_FLOAT, 17, ss.getCompositeVignetteStrength());
            pPushValues.setAtIndex(ValueLayout.JAVA_FLOAT, 18, ss.getCompositeBloomIntensity());
            pPushValues.setAtIndex(ValueLayout.JAVA_FLOAT, 19, ss.getCompositeAaPostMode());
            pPushValues.setAtIndex(ValueLayout.JAVA_INT, 20, 1);
            pPushValues.setAtIndex(ValueLayout.JAVA_INT, 21, shaderMode);
            pPushValues.setAtIndex(ValueLayout.JAVA_FLOAT, 22, timeSec);
            pPushValues.setAtIndex(ValueLayout.JAVA_FLOAT, 23, ss.getCompositeContrast());
        } else {
            for (int i = 0; i < 4; i++) pPushValues.setAtIndex(ValueLayout.JAVA_FLOAT, 16 + i, 1.0f);
            pPushValues.setAtIndex(ValueLayout.JAVA_INT, 20, 1);
            pPushValues.setAtIndex(ValueLayout.JAVA_INT, 21, shaderMode);
            pPushValues.setAtIndex(ValueLayout.JAVA_FLOAT, 22, timeSec);
            pPushValues.setAtIndex(ValueLayout.JAVA_FLOAT, 23, 0.0f);
        }
        VulkanFastCmd.cmdPushConstants(cmdAddr, pipe.getPipelineLayout().address(), 1 | 16, 0, 96, pPushValues.address());
        VulkanFastCmd.cmdDrawIndexed(cmdAddr, 6, 1, firstI, 0, 0);
        return new MemorySegment[]{compPipe, texSet};
    }

    public synchronized void destroyBuffers() {
        var dma = VulkanContext.getInstance().getDmaEngine();
        for (int s = 0; s < FRAME_SLOTS; s++) {
            if (slotMappedVertices[s] != null && !slotMappedVertices[s].equals(MemorySegment.NULL)
                    && vertexCarriers[s] != null && !device.equals(MemorySegment.NULL)) {
                vertexCarriers[s].unmapIfNeeded(device);
            }
            slotMappedVertices[s] = MemorySegment.NULL;
            if (vertexCarriers[s] != null) {
                vertexCarriers[s].close();
                vertexCarriers[s] = null;
            }

            if (slotMappedIndices[s] != null && !slotMappedIndices[s].equals(MemorySegment.NULL)
                    && indexCarriers[s] != null && !device.equals(MemorySegment.NULL)) {
                indexCarriers[s].unmapIfNeeded(device);
            }
            slotMappedIndices[s] = MemorySegment.NULL;
            if (indexCarriers[s] != null) {
                indexCarriers[s].close();
                indexCarriers[s] = null;
            }

            if (slotRebarBytes[s] > 0L) {
                dma.releaseRebar(slotRebarBytes[s]);
                slotRebarBytes[s] = 0L;
            }
            slotUsedRebar[s] = false;
        }
        vertexBuffer = MemorySegment.NULL;
        mappedVertices = MemorySegment.NULL;
        indexBuffer = MemorySegment.NULL;
        mappedIndices = MemorySegment.NULL;
        if (offscreenDepthCarrier != null) {
            offscreenDepthCarrier.close();
            offscreenDepthCarrier = null;
        }
        offscreenDepthW = 0;
        offscreenDepthH = 0;
    }
}
