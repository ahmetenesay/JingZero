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

    public static final long VERTEX_BUFFER_CAPACITY = 128L * 1024L * 1024L; // 128 MB per frame slot (256 MB total double-buffered)
    public static final long INDEX_BUFFER_CAPACITY  = 32L * 1024L * 1024L;  // 32 MB per frame slot (64 MB total double-buffered)
    private static final int FRAME_SLOTS = VulkanContext.MAX_FRAMES_IN_FLIGHT;
    private static final Matrix4f VK_Z_REMAP = new Matrix4f().translate(0.0f, 0.0f, 0.5f).scale(1.0f, 1.0f, 0.5f);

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
    private volatile boolean worldRenderPhase = false;
    private final long startTimeNanos = System.nanoTime();

    private final List<DrawBatch> recordedBatches = new ArrayList<>();
    private final float[] tempMvp = new float[16];
    private final Matrix4f tempZRemappedMvp = new Matrix4f();
    private int overflowSkipCount = 0;
    private volatile boolean recordingVertexBuffer = false;
    private volatile boolean skiaOverlayActive = false;
    private volatile boolean guiItemPbrActive = false;

    public void setRecordingVertexBuffer(boolean recording) {
        this.recordingVertexBuffer = recording;
    }

    public void setSkiaOverlayActive(boolean active) {
        this.skiaOverlayActive = active;
    }

    public void setGuiItemPbrActive(boolean active) {
        this.guiItemPbrActive = active;
    }

    public record DrawBatch(
            int firstIndex,
            int indexCount,
            int vertexOffset,
            float[] mvp,
            float[] colorModulator,
            int textureId,
            int pipelineStateKey,
            int shaderMode,
            float alphaCutout,
            boolean isDepthClear,
            boolean isVertexBufferBatch
    ) {}

    private VulkanDrawBridge() {}

    public synchronized void init(MemorySegment device, MemorySegment physicalDevice) {
        this.device = device;
        this.physicalDevice = physicalDevice;

        allocateBuffers();
        int rebarCount = 0;
        for (boolean r : slotUsedRebar) if (r) rebarCount++;
        LOGGER.info("[VulkanDrawBridge] Initialized {}x double-buffered streaming slots ({}MB VBO, {}MB IBO/slot, rebarSlots={}/{}).",
                FRAME_SLOTS, VERTEX_BUFFER_CAPACITY / (1024L * 1024L), INDEX_BUFFER_CAPACITY / (1024L * 1024L),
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

    public void setWorldRenderPhase(boolean active) {
        this.worldRenderPhase = active;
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
        if ((glMask & 0x0100 /* GL_DEPTH_BUFFER_BIT */) != 0 && !recordedBatches.isEmpty()) {
            recordedBatches.add(new DrawBatch(0, 0, 0, null, null, 0, 0, 0, 0f, true, false));
        }
    }

    private void recordBatchInternal(int firstIndex, int indexCount, Matrix4f mvp, int effectiveTexId) {
        float[] mvpFloats = new float[16];
        VK_Z_REMAP.mul(mvp, tempZRemappedMvp);
        tempZRemappedMvp.get(mvpFloats);

        float[] colorMod = {1.0f, 1.0f, 1.0f, 1.0f};
        try {
            float[] sc = com.mojang.blaze3d.systems.RenderSystem.getShaderColor();
            if (sc != null && sc.length >= 4) {
                colorMod[0] = sc[0];
                colorMod[1] = sc[1];
                colorMod[2] = sc[2];
                colorMod[3] = sc[3];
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
        if (guiItemPbrActive && shaderMode == 0 && effectiveTexId > 0) {
            shaderMode = 5; // Inventory 2D/3D Item IBL + GGX PBR shading
        }

        float alphaCutout;
        if (shaderMode != 0 || blendMode == VulkanGraphicsPipeline.BLEND_ADDITIVE) {
            alphaCutout = 0.002f;
        } else if (!stateBlendEnabled && stateDepthWrite) {
            // Cutout blocks (leaves/grass/crops) drawn opaque with depth write use 0.5 cutout threshold
            alphaCutout = 0.5f;
        } else {
            alphaCutout = 0.004f;
        }

        int stateKey = VulkanGraphicsPipeline.makeStateKey(
                blendMode, stateDepthTest, stateDepthWrite, stateDepthCompareOp, statePolygonOffset
        );
        recordedBatches.add(new DrawBatch(
                firstIndex, indexCount, 0, mvpFloats, colorMod, effectiveTexId,
                stateKey, shaderMode, alphaCutout, false, recordingVertexBuffer
        ));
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
        MemorySegment pData = arena.allocate(Vulkan.C_POINTER);
        int res = VulkanFastCmd.mapMemory(device.address(), carrier.memory().address(), 0L, sizeBytes, 0, pData.address());
        if (res != Vulkan.VK_SUCCESS()) {
            throw new IllegalStateException("vkMapMemory failed in VulkanDrawBridge: " + res);
        }
        return MemorySegment.ofAddress(pData.get(ValueLayout.JAVA_LONG, 0)).reinterpret(sizeBytes);
    }

    private void allocateBuffers() {
        destroyBuffers();

        VulkanContext ctx = VulkanContext.getInstance();
        try (Arena arena = net.chiretallyn.jing_zero.memory.TbbArena.ofConfined()) {
            for (int s = 0; s < FRAME_SLOTS; s++) {
                var vboAlloc = ctx.allocateStreamingBuffer(VERTEX_BUFFER_CAPACITY, 128 /* VK_BUFFER_USAGE_VERTEX_BUFFER_BIT */);
                vertexCarriers[s] = vboAlloc.carrier();
                slotMappedVertices[s] = mapCarrier(vboAlloc.carrier(), VERTEX_BUFFER_CAPACITY, arena);

                var iboAlloc = ctx.allocateStreamingBuffer(INDEX_BUFFER_CAPACITY, 64 /* VK_BUFFER_USAGE_INDEX_BUFFER_BIT */);
                indexCarriers[s] = iboAlloc.carrier();
                slotMappedIndices[s] = mapCarrier(iboAlloc.carrier(), INDEX_BUFFER_CAPACITY, arena);

                slotRebarBytes[s] = vboAlloc.reservedRebarBytes() + iboAlloc.reservedRebarBytes();
                slotUsedRebar[s] = vboAlloc.usedRebar() || iboAlloc.usedRebar();
            }
            selectSlot(0);
        }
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
        } else if (drawState.mode() == VertexFormat.Mode.TRIANGLE_FAN && vertexCount >= 3) {
            // Convert TRIANGLE_FAN (sky dome, sunrise/sunset glow fan) -> TRIANGLE_LIST
            int triCount = vertexCount - 2;
            for (int t = 0; t < triCount; t++) {
                long idxBase = (currentIndexOffset + t * 3L) * 4L;
                mappedIndices.set(ValueLayout.JAVA_INT, idxBase, baseVertIndex);
                mappedIndices.set(ValueLayout.JAVA_INT, idxBase + 4L, baseVertIndex + t + 1);
                mappedIndices.set(ValueLayout.JAVA_INT, idxBase + 8L, baseVertIndex + t + 2);
            }
            finalIndexCount = triCount * 3;
        } else if (drawState.mode() == VertexFormat.Mode.TRIANGLE_STRIP && vertexCount >= 3) {
            // Convert TRIANGLE_STRIP -> TRIANGLE_LIST preserving winding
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
                effectiveTexId = net.chiretallyn.jing_zero.vulkan.texture.VulkanTextureManager.getInstance().getBoundTexture();
            }
        }

        int blockAtlasTexId = net.chiretallyn.jing_zero.vulkan.texture.VulkanTextureManager.getInstance().getBlockAtlasTextureId();
        boolean isBlockAtlasQuads = (effectiveTexId > 0 && effectiveTexId == blockAtlasTexId
                && uvOffset >= 0 && (drawState.sequentialIndex() || drawState.mode() == VertexFormat.Mode.QUADS)
                && vertexCount >= 4 && (vertexCount % 4) == 0);

        if (isBlockAtlasQuads) {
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
                    int ktx2TexId = pbrMgr.getOrCreate2dDiffuseSliceTextureId(slice);
                    if (ktx2TexId > 0) {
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
            recordBatchInternal(batchFirstIndex, finalIndexCount, mvp, effectiveTexId);
        }

        currentVertexOffset += vertexCount;
        currentIndexOffset += finalIndexCount;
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
                                           Matrix4f mvp, int textureId) {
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

        if ((currentVertexOffset * 36L + vertBytes) > VERTEX_BUFFER_CAPACITY ||
            (currentIndexOffset * 4L + idxBytes) > INDEX_BUFFER_CAPACITY) {
            if ((++overflowSkipCount & 4095) == 1) {
                LOGGER.warn("[VulkanDrawBridge] Buffer overflow protection triggered for raw mesh (skipped={}), skipping.", overflowSkipCount);
            }
            return;
        }

        int baseVertIndex = (int) currentVertexOffset;
        int batchFirstIndex = (int) currentIndexOffset;

        // 1. Direct copy 36-byte vertices
        MemorySegment.copy(srcVertices, 0L, mappedVertices, currentVertexOffset * 36L, vertBytes);

        // 2. Adjust and write 32-bit indices
        long dstIdxBase = currentIndexOffset * 4L;
        for (int i = 0; i < indexCount; i++) {
            int originalIdx = srcIndices.get(ValueLayout.JAVA_INT, (long) i * 4L);
            mappedIndices.set(ValueLayout.JAVA_INT, dstIdxBase + (long) i * 4L, baseVertIndex + originalIdx);
        }

        // 3. Record Batch
        int effectiveTexId = textureId;
        if (effectiveTexId <= 0) {
            try {
                effectiveTexId = com.mojang.blaze3d.systems.RenderSystem.getShaderTexture(0);
            } catch (Throwable ignored) {}
        }
        if (effectiveTexId <= 0) {
            effectiveTexId = net.chiretallyn.jing_zero.vulkan.texture.VulkanTextureManager.getInstance().getBoundTexture();
        }

        recordBatchInternal(batchFirstIndex, indexCount, mvp, effectiveTexId);

        currentVertexOffset += vertexCount;
        currentIndexOffset += indexCount;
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
                // 1. Begin Render Pass (Clear Color + D32 Depth = 1.0f)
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

                MemorySegment clearValues = VkClearValue.allocateArray(2, arena);
                MemorySegment clearColorVal = VkClearValue.asSlice(clearValues, 0);
                MemorySegment clearColor = VkClearValue.color(clearColorVal);
                VkClearColorValue.float32(clearColor, 0, 0.058f);
                VkClearColorValue.float32(clearColor, 1, 0.066f);
                VkClearColorValue.float32(clearColor, 2, 0.102f);
                VkClearColorValue.float32(clearColor, 3, 1.0f);

                MemorySegment clearDepthVal = VkClearValue.asSlice(clearValues, 1);
                MemorySegment clearDepthStencil = VkClearValue.depthStencil(clearDepthVal);
                VkClearDepthStencilValue.depth(clearDepthStencil, 1.0f);
                VkClearDepthStencilValue.stencil(clearDepthStencil, 0);

                VkRenderPassBeginInfo.clearValueCount(beginInfo, 2);
                VkRenderPassBeginInfo.pClearValues(beginInfo, clearValues);

                long cmdAddr = cmd.address();
                VulkanFastCmd.cmdBeginRenderPass(cmdAddr, beginInfo.address(), 0 /* VK_SUBPASS_CONTENTS_INLINE */);

                // 2. Set Dynamic Viewport & Scissor (Negative height flips coordinate space matching Minecraft GL)
                MemorySegment viewport = VkViewport.allocate(arena);
                VkViewport.x(viewport, 0.0f);
                VkViewport.y(viewport, (float) height);
                VkViewport.width(viewport, (float) width);
                VkViewport.height(viewport, -(float) height);
                VkViewport.minDepth(viewport, 0.0f);
                VkViewport.maxDepth(viewport, 1.0f);
                VulkanFastCmd.cmdSetViewport(cmdAddr, 0, 1, viewport.address());

                MemorySegment scissor = VkRect2D.allocate(arena);
                MemorySegment scOffset = VkRect2D.offset(scissor);
                VkOffset2D.x(scOffset, 0);
                VkOffset2D.y(scOffset, 0);
                MemorySegment scExtent = VkRect2D.extent(scissor);
                VkExtent2D.width(scExtent, width);
                VkExtent2D.height(scExtent, height);
                VulkanFastCmd.cmdSetScissor(cmdAddr, 0, 1, scissor.address());

                // Pre-allocate reusable clear-depth attachment structs
                MemorySegment clearAtt = VkClearAttachment.allocate(arena);
                VkClearAttachment.aspectMask(clearAtt, 2 /* VK_IMAGE_ASPECT_DEPTH_BIT */);
                VkClearAttachment.colorAttachment(clearAtt, 0);
                MemorySegment attClearVal = VkClearAttachment.clearValue(clearAtt);
                MemorySegment attDepthVal = VkClearValue.depthStencil(attClearVal);
                VkClearDepthStencilValue.depth(attDepthVal, 1.0f);
                VkClearDepthStencilValue.stencil(attDepthVal, 0);

                MemorySegment clearRect = VkClearRect.allocate(arena);
                MemorySegment crRect = VkClearRect.rect(clearRect);
                VkOffset2D.x(VkRect2D.offset(crRect), 0);
                VkOffset2D.y(VkRect2D.offset(crRect), 0);
                VkExtent2D.width(VkRect2D.extent(crRect), width);
                VkExtent2D.height(VkRect2D.extent(crRect), height);
                VkClearRect.baseArrayLayer(clearRect, 0);
                VkClearRect.layerCount(clearRect, 1);

                // 3. Render Batches (Composite Ray-Traced + KTX2 Skybox HDR Buffer first if RT ran this frame)
                boolean rtActive = net.chiretallyn.jing_zero.shader.ShaderSystem.getInstance().didRtProduceFrame();
                boolean skiaActive = this.skiaOverlayActive;
                if (!recordedBatches.isEmpty() || rtActive || skiaActive) {
                    MemorySegment currentPipeline = MemorySegment.NULL;

                    MemorySegment pBuffers = arena.allocate(ValueLayout.JAVA_LONG);
                    pBuffers.set(ValueLayout.JAVA_LONG, 0, vertexBuffer.address());

                    MemorySegment pOffsets = arena.allocate(ValueLayout.JAVA_LONG);
                    pOffsets.set(ValueLayout.JAVA_LONG, 0, 0L);

                    VulkanFastCmd.cmdBindVertexBuffers(cmdAddr, 0, 1, pBuffers.address(), pOffsets.address());
                    VulkanFastCmd.cmdBindIndexBuffer(cmdAddr, indexBuffer.address(), 0L, 1 /* VK_INDEX_TYPE_UINT32 */);

                    net.chiretallyn.jing_zero.vulkan.texture.VulkanTextureManager texMgr =
                            net.chiretallyn.jing_zero.vulkan.texture.VulkanTextureManager.getInstance();
                    MemorySegment defaultSet = texMgr.getDefaultDescriptorSet();
                    MemorySegment currentBoundSet = MemorySegment.NULL;
                    MemorySegment pSets = arena.allocate(ValueLayout.JAVA_LONG);

                    // 96 bytes = 24 floats (MVP[16] + colorModulator[4] + hasTex, shaderMode, timeSec, alphaCutout)
                    MemorySegment pPushValues = arena.allocate(MemoryLayout.sequenceLayout(24, ValueLayout.JAVA_FLOAT));
                    float timeSec = (float) ((System.nanoTime() - startTimeNanos) * 1e-9);

                    if (rtActive) {
                        MemorySegment[] quadState = emitFullscreenQuad(
                                cmdAddr, pipe, texMgr, pSets, pPushValues, timeSec,
                                net.chiretallyn.jing_zero.vulkan.texture.VulkanTextureManager.RT_COMPOSITE_TEX_ID,
                                VulkanGraphicsPipeline.BLEND_NONE, 3);
                        if (quadState != null) {
                            currentPipeline = quadState[0];
                            currentBoundSet = quadState[1];
                        }
                    }

                    for (DrawBatch batch : recordedBatches) {
                        if (rtActive && (batch.isVertexBufferBatch() || batch.shaderMode() == 1 || batch.shaderMode() == 2)) {
                            continue;
                        }
                        if (batch.isDepthClear()) {
                            VulkanFastCmd.cmdClearAttachments(cmdAddr, 1, clearAtt.address(), 1, clearRect.address());
                            continue;
                        }

                        MemorySegment targetPipe = pipe.getOrCreatePipeline(batch.pipelineStateKey());
                        if (!targetPipe.equals(currentPipeline) && !targetPipe.equals(MemorySegment.NULL)) {
                            VulkanFastCmd.cmdBindPipeline(cmdAddr, 0 /* VK_PIPELINE_BIND_POINT_GRAPHICS */, targetPipe.address());
                            currentPipeline = targetPipe;
                        }

                        for (int i = 0; i < 16; i++) {
                            pPushValues.setAtIndex(ValueLayout.JAVA_FLOAT, i, batch.mvp[i]);
                        }
                        for (int i = 0; i < 4; i++) {
                            pPushValues.setAtIndex(ValueLayout.JAVA_FLOAT, 16 + i, batch.colorModulator[i]);
                        }

                        MemorySegment targetSet = defaultSet;
                        int hasTex = 0;
                        if (batch.shaderMode() == 2 && texMgr.hasMoonCustomDescriptor()) {
                            targetSet = texMgr.getMoonDescriptorSet();
                            hasTex = 1;
                        } else if (batch.textureId() > 0) {
                            if (batch.textureId() == net.chiretallyn.jing_zero.vulkan.texture.VulkanTextureManager.RT_COMPOSITE_TEX_ID
                                    || batch.textureId() == net.chiretallyn.jing_zero.vulkan.texture.VulkanTextureManager.MOON_CUSTOM_TEX_ID
                                    || texMgr.hasTexture(batch.textureId())) {
                                targetSet = texMgr.getDescriptorSet(batch.textureId());
                                hasTex = 1;
                            } else {
                                targetSet = defaultSet;
                                hasTex = 1;
                            }
                        }

                        if (!targetSet.equals(currentBoundSet) && !targetSet.equals(MemorySegment.NULL)) {
                            pSets.set(ValueLayout.JAVA_LONG, 0, targetSet.address());
                            VulkanFastCmd.cmdBindDescriptorSets(cmdAddr, 0 /* VK_PIPELINE_BIND_POINT_GRAPHICS */,
                                    pipe.getPipelineLayout().address(), 0, 1, pSets.address(), 0, 0L);
                            currentBoundSet = targetSet;
                        }

                        pPushValues.setAtIndex(ValueLayout.JAVA_INT, 20, hasTex);
                        pPushValues.setAtIndex(ValueLayout.JAVA_INT, 21, batch.shaderMode());
                        pPushValues.setAtIndex(ValueLayout.JAVA_FLOAT, 22, timeSec);
                        pPushValues.setAtIndex(ValueLayout.JAVA_FLOAT, 23, batch.alphaCutout());

                        VulkanFastCmd.cmdPushConstants(cmdAddr, pipe.getPipelineLayout().address(),
                                1 /* VK_SHADER_STAGE_VERTEX_BIT */ | 16 /* VK_SHADER_STAGE_FRAGMENT_BIT */,
                                0, 96, pPushValues.address());
                        VulkanFastCmd.cmdDrawIndexed(cmdAddr, batch.indexCount, 1, batch.firstIndex, batch.vertexOffset, 0);
                    }

                    // Composite Skia 2D Vector UI Overlay cleanly on top of scene & GUI batches
                    if (skiaActive && texMgr.hasTexture(net.chiretallyn.jing_zero.vulkan.texture.VulkanTextureManager.SKIA_2D_OVERLAY_TEX_ID)) {
                        emitFullscreenQuad(
                                cmdAddr, pipe, texMgr, pSets, pPushValues, timeSec,
                                net.chiretallyn.jing_zero.vulkan.texture.VulkanTextureManager.SKIA_2D_OVERLAY_TEX_ID,
                                VulkanGraphicsPipeline.BLEND_ALPHA, 0);
                    }
                }

                // 4. End Render Pass (Automatically transitions image to VK_IMAGE_LAYOUT_PRESENT_SRC_KHR)
                VulkanFastCmd.cmdEndRenderPass(cmdAddr);
            } finally {
                // 5. Reset frame state and advance double-buffered streaming slot
                currentVertexOffset = 0L;
                currentIndexOffset = 0L;
                recordedBatches.clear();
                this.skiaOverlayActive = false;
                selectSlot((activeSlot + 1) % FRAME_SLOTS);
                stateAdditiveBlend = false;
                stateBlendEnabled = true;
                stateDepthTest = false;
                stateDepthWrite = false;
                statePolygonOffset = false;
                worldRenderPhase = false;
                net.chiretallyn.jing_zero.shader.ShaderSystem.getInstance().resetFrameFlag();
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
        if ((currentVertexOffset * 36L + 144L) > VERTEX_BUFFER_CAPACITY
                || (currentIndexOffset * 4L + 24L) > INDEX_BUFFER_CAPACITY) {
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
                Vulkan.vkUnmapMemory(device, vertexCarriers[s].memory());
            }
            slotMappedVertices[s] = MemorySegment.NULL;
            if (vertexCarriers[s] != null) {
                vertexCarriers[s].close();
                vertexCarriers[s] = null;
            }

            if (slotMappedIndices[s] != null && !slotMappedIndices[s].equals(MemorySegment.NULL)
                    && indexCarriers[s] != null && !device.equals(MemorySegment.NULL)) {
                Vulkan.vkUnmapMemory(device, indexCarriers[s].memory());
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
    }
}
