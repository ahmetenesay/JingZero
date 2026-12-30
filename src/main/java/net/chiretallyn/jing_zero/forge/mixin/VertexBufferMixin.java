package net.chiretallyn.jing_zero.forge.mixin;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexFormatElement;
import net.chiretallyn.jing_zero.entity.GpuEntityModelCompiler;
import net.chiretallyn.jing_zero.vulkan.VulkanContext;
import net.chiretallyn.jing_zero.vulkan.VulkanDrawBridge;
import net.chiretallyn.jing_zero.vulkan.rt.VulkanBLAS;
import net.chiretallyn.jing_zero.vulkan.rt.VulkanTLAS;
import net.minecraft.client.renderer.ShaderInstance;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.ByteBuffer;
import java.util.List;

/**
 * <h1>VertexBufferMixin</h1>
 * Bytecode hook for Minecraft's Blaze3D {@link VertexBuffer}.
 * <p>
 * Completely replaces legacy OpenGL VBO/VAO allocation and {@code glDrawElements} calls with
 * JingZero's <b>Bare-Metal Vulkan 1.4 Geometry & Hardware Ray Tracing BLAS/TLAS Pipeline</b>:
 * <ul>
 *   <li><b>Upload Phase:</b> Captures {@link BufferBuilder.RenderedBuffer} voxel meshes, packs them
 *       once into 36-byte Vulkan vertex records (FP32 pos, RGBA color, UV) in off-heap shared memory,
 *       and builds a static hardware {@link VulkanBLAS} for Vulkan 1.4 HWRT.</li>
 *   <li><b>Draw Phase:</b> Dispatches pre-baked geometry directly into {@link VulkanDrawBridge#recordRawMesh}
 *       and registers the chunk's {@link VulkanBLAS} into the active {@link VulkanTLAS} for ray tracing.</li>
 *   <li><b>Zero OpenGL:</b> Neutralizes {@code bind()}, {@code unbind()}, and legacy GL state mutations.</li>
 * </ul>
 */
@Mixin(value = VertexBuffer.class, remap = false)
public abstract class VertexBufferMixin implements AutoCloseable, net.chiretallyn.jing_zero.vulkan.rt.JingZeroVertexBufferAccess {

    @Shadow(aliases = {"f_85917_", "format"})
    private VertexFormat format;

    @Shadow(aliases = {"f_166863_", "indexCount"})
    private int indexCount;

    @Shadow(aliases = {"f_166864_", "mode"})
    private VertexFormat.Mode mode;

    @Shadow(aliases = {"f_166861_", "indexType"})
    private VertexFormat.IndexType indexType;

    @Unique
    private Arena jingZero$arena = null;

    @Unique
    private MemorySegment jingZero$bakedVertices = MemorySegment.NULL;

    @Unique
    private MemorySegment jingZero$bakedIndices = MemorySegment.NULL;

    @Unique
    private MemorySegment jingZero$bakedLights = MemorySegment.NULL;

    @Unique
    private int jingZero$bakedVertexCount = 0;

    @Unique
    private int jingZero$bakedIndexCount = 0;

    @Unique
    private VulkanBLAS jingZero$chunkBlas = null;

    @Unique
    private net.chiretallyn.jing_zero.vulkan.VulkanGraphicsPipeline.CachedChunkMeshlets jingZero$cachedMeshlets = null;

    @Unique
    private boolean jingZero$closed = false;

    @Unique
    private int jingZero$uploadGeneration = 0;

    @Unique
    private static final ThreadLocal<Matrix4f> JZ_TEMP_MAT_A = ThreadLocal.withInitial(Matrix4f::new);

    @Unique
    private static final ThreadLocal<Matrix4f> JZ_TEMP_MAT_B = ThreadLocal.withInitial(Matrix4f::new);

    @Unique
    private Arena jingZero$pendingArena = null;

    @Unique
    private MemorySegment jingZero$pendingVertices = MemorySegment.NULL;

    @Unique
    private MemorySegment jingZero$pendingIndices = MemorySegment.NULL;

    @Unique
    private MemorySegment jingZero$pendingLights = MemorySegment.NULL;

    @Unique
    private int jingZero$pendingVertexCount = 0;

    @Unique
    private int jingZero$pendingIndexCount = 0;

    @Unique
    private volatile boolean jingZero$gpuUploadPending = false;

    @Override
    public synchronized VulkanBLAS jingZero$getChunkBlas() {
        return this.jingZero$chunkBlas;
    }

    @Override
    public synchronized int jingZero$getBakedVertexCount() {
        return this.jingZero$bakedVertexCount;
    }

    @Override
    public synchronized int jingZero$getBakedIndexCount() {
        return this.jingZero$bakedIndexCount;
    }

    @Override
    public synchronized void jingZero$releaseChunkBlas() {
        if (this.jingZero$chunkBlas != null || this.jingZero$arena != null) {
            jingZero$clearBuffers();
        }
    }

    @Override
    public synchronized boolean jingZero$processDeferredGpuBuild(int expectedGeneration) {
        if (this.jingZero$closed || !this.jingZero$gpuUploadPending || this.jingZero$uploadGeneration != expectedGeneration) {
            return false;
        }
        this.jingZero$gpuUploadPending = false;
        VulkanContext ctx = VulkanContext.getInstance();
        Arena srcArena = this.jingZero$pendingArena;
        MemorySegment srcVerts = this.jingZero$pendingVertices;
        MemorySegment srcIndices = this.jingZero$pendingIndices;
        MemorySegment srcLights = this.jingZero$pendingLights;
        int srcVertCount = this.jingZero$pendingVertexCount;
        int srcIdxCount = this.jingZero$pendingIndexCount;

        if (!ctx.isInitialized() || srcVertCount <= 0 || srcIdxCount < 3
                || srcVerts == null || srcVerts.equals(MemorySegment.NULL)
                || srcIndices == null || srcIndices.equals(MemorySegment.NULL)) {
            jingZero$clearPendingBuffers();
            return false;
        }

        // Build replacement GPU meshlets & BLAS BEFORE touching the currently rendered chunk buffers
        // so chunk updates swap atomically with ZERO mid-update holes or blinking!
        net.chiretallyn.jing_zero.vulkan.VulkanGraphicsPipeline.CachedChunkMeshlets newMeshlets = null;
        try {
            newMeshlets = net.chiretallyn.jing_zero.vulkan.VulkanGraphicsPipeline.buildCachedChunkMeshlets(
                    srcVerts, srcLights, srcVertCount, srcIndices, srcIdxCount);
        } catch (Throwable ignored) {
            newMeshlets = null;
        }

        // Eliminate duplicate per-section terrain BLAS builds when Intel oneTBB Full-Column Macro Greedy Mesher owns HWRT!
        boolean isTerrainBlockFormat = (this.format == com.mojang.blaze3d.vertex.DefaultVertexFormat.BLOCK);
        boolean macroOwnsTerrainRt = isTerrainBlockFormat
                && ctx.isRayTracingEnabled()
                && net.chiretallyn.jing_zero.ui.work.JZWorkStrategyConfig.getInstance().tbbParallelChunkLoading;
        VulkanBLAS newBlas = null;
        if (!macroOwnsTerrainRt) {
            try {
                newBlas = new VulkanBLAS(ctx.getDevice());
                newBlas.buildFromHostMesh(
                        srcVerts,
                        srcLights,
                        srcVertCount,
                        36,
                        srcIndices,
                        srcIdxCount / 3
                );
            } catch (Throwable t) {
                org.slf4j.LoggerFactory.getLogger(VertexBufferMixin.class)
                        .warn("[VertexBufferMixin] Deferred chunk BLAS build failed: {}", t.getMessage());
                if (newBlas != null) {
                    try {
                        newBlas.destroy();
                    } catch (Throwable ignored) {
                    }
                }
                newBlas = null;
            }
        }

        // Atomic swap: detach old GPU/CPU buffers and promote newly built buffers in one step
        net.chiretallyn.jing_zero.vulkan.VulkanGraphicsPipeline.CachedChunkMeshlets oldMeshlets = this.jingZero$cachedMeshlets;
        VulkanBLAS oldBlas = this.jingZero$chunkBlas;
        Arena oldArena = this.jingZero$arena;

        this.jingZero$cachedMeshlets = newMeshlets;
        this.jingZero$chunkBlas = newBlas;
        this.jingZero$arena = srcArena;
        this.jingZero$bakedVertices = srcVerts;
        this.jingZero$bakedIndices = srcIndices;
        this.jingZero$bakedLights = srcLights;
        this.jingZero$bakedVertexCount = srcVertCount;
        this.jingZero$bakedIndexCount = srcIdxCount;

        // Clear pending slots without closing srcArena (ownership transferred to active jingZero$arena)
        this.jingZero$pendingArena = null;
        this.jingZero$pendingVertices = MemorySegment.NULL;
        this.jingZero$pendingIndices = MemorySegment.NULL;
        this.jingZero$pendingLights = MemorySegment.NULL;
        this.jingZero$pendingVertexCount = 0;
        this.jingZero$pendingIndexCount = 0;

        if (oldMeshlets != null) {
            try {
                oldMeshlets.close();
            } catch (Throwable ignored) {
            }
        }
        if (oldBlas != null) {
            try {
                oldBlas.destroy();
            } catch (Throwable ignored) {
            }
        }
        if (oldArena != null) {
            try {
                oldArena.close();
            } catch (Throwable ignored) {
            }
        }
        return true;
    }

    /**
     * @author JingZero
     * @reason Suppress OpenGL VAO/VBO unbind in pure Vulkan mode
     */
    @Overwrite(aliases = {"m_85931_", "unbind"})
    public static void unbind() {
        // Pure Vulkan 1.4: Zero OpenGL state unbinding
    }

    /**
     * @author JingZero
     * @reason Capture chunk voxel mesh, bake into 36-byte Vulkan format, and build VulkanBLAS
     */
    @Overwrite(aliases = {"m_231221_", "upload"})
    public synchronized void upload(BufferBuilder.RenderedBuffer renderedBuffer) {
        if (renderedBuffer == null || renderedBuffer.isEmpty()) {
            if (renderedBuffer != null) {
                renderedBuffer.release();
            }
            jingZero$clearBuffers();
            return;
        }

        try {
            BufferBuilder.DrawState drawState = renderedBuffer.drawState();
            if (drawState.indexOnly()) {
                // Translucent chunk camera-distance resort updates ONLY the index buffer;
                // hardware Ray Tracing BLAS stays 100% valid — never wipe glass/water BLAS on resort!
                return;
            }
            int vertexCount = drawState.vertexCount();
            int idxCount = drawState.indexCount();
            if (vertexCount <= 0) {
                jingZero$clearBuffers();
                return;
            }

            // Keep the previously rendered chunk meshlets & BLAS live until deferred GPU build finishes!
            // Only discard any superseded unbuilt pending staging arena.
            jingZero$clearPendingBuffers();
            Arena stageArena = net.chiretallyn.jing_zero.memory.TbbArena.ofShared();
            this.jingZero$pendingArena = stageArena;

            VertexFormat fmt = drawState.format();
            this.format = fmt;
            this.mode = drawState.mode();
            this.indexType = drawState.indexType();

            int posOffset = -1;
            int colorOffset = -1;
            int uvOffset = -1;
            int uv2Offset = -1;

            List<VertexFormatElement> elements = fmt.getElements();
            for (int i = 0; i < elements.size(); i++) {
                VertexFormatElement elem = elements.get(i);
                if (elem.getUsage() == VertexFormatElement.Usage.POSITION) {
                    posOffset = fmt.getOffset(i);
                } else if (elem.getUsage() == VertexFormatElement.Usage.COLOR) {
                    colorOffset = fmt.getOffset(i);
                } else if (elem.getUsage() == VertexFormatElement.Usage.UV && elem.getIndex() == 0) {
                    uvOffset = fmt.getOffset(i);
                } else if (elem.getUsage() == VertexFormatElement.Usage.UV && elem.getIndex() == 2) {
                    uv2Offset = fmt.getOffset(i);
                }
            }

            int srcStride = fmt.getVertexSize();
            ByteBuffer srcBuf = renderedBuffer.vertexBuffer();
            int bufCap = srcBuf.capacity();

            // 1. Pack 36-byte vertices (pos:12, color:16, uv:8) + 4-byte per-vertex UV2 lightmap via Vector API + TBB
            this.jingZero$pendingVertexCount = vertexCount;
            this.jingZero$pendingVertices = stageArena.allocate((long) vertexCount * 36L, 16L);
            this.jingZero$pendingLights = stageArena.allocate((long) vertexCount * 4L, 16L);

            int safeVertCount = (srcStride > 0) ? Math.min(vertexCount, bufCap / srcStride) : 0;
            if (safeVertCount > 0) {
                MemorySegment srcSeg = MemorySegment.ofBuffer(srcBuf);
                net.chiretallyn.jing_zero.math.GpuDataVectorAccelerator.unpackBlaze3dVertices36(
                        srcSeg, 0L, srcStride, safeVertCount,
                        posOffset, colorOffset, uvOffset, uv2Offset,
                        this.jingZero$pendingVertices, 0L,
                        this.jingZero$pendingLights, 0L);
            }

            // 2. Pack 32-bit indices via SIMD Vector API + TBB
            int finalIndexCount = 0;
            if (drawState.sequentialIndex() || drawState.mode() == VertexFormat.Mode.QUADS) {
                int quadCount = vertexCount / 4;
                finalIndexCount = quadCount * 6;
                this.jingZero$pendingIndices = stageArena.allocate((long) finalIndexCount * 4L, 16L);
                net.chiretallyn.jing_zero.math.GpuDataVectorAccelerator.generateQuadIndices(
                        this.jingZero$pendingIndices, 0L, quadCount, 0);
            } else if (drawState.mode() == VertexFormat.Mode.TRIANGLE_FAN && vertexCount >= 3) {
                int triCount = vertexCount - 2;
                finalIndexCount = triCount * 3;
                this.jingZero$pendingIndices = stageArena.allocate((long) finalIndexCount * 4L, 16L);
                for (int t = 0; t < triCount; t++) {
                    long idxBase = (long) t * 12L;
                    this.jingZero$pendingIndices.set(ValueLayout.JAVA_INT, idxBase, 0);
                    this.jingZero$pendingIndices.set(ValueLayout.JAVA_INT, idxBase + 4L, t + 1);
                    this.jingZero$pendingIndices.set(ValueLayout.JAVA_INT, idxBase + 8L, t + 2);
                }
            } else if (drawState.mode() == VertexFormat.Mode.TRIANGLE_STRIP && vertexCount >= 3) {
                int triCount = vertexCount - 2;
                finalIndexCount = triCount * 3;
                this.jingZero$pendingIndices = stageArena.allocate((long) finalIndexCount * 4L, 16L);
                for (int t = 0; t < triCount; t++) {
                    long idxBase = (long) t * 12L;
                    if ((t & 1) == 0) {
                        this.jingZero$pendingIndices.set(ValueLayout.JAVA_INT, idxBase, t);
                        this.jingZero$pendingIndices.set(ValueLayout.JAVA_INT, idxBase + 4L, t + 1);
                        this.jingZero$pendingIndices.set(ValueLayout.JAVA_INT, idxBase + 8L, t + 2);
                    } else {
                        this.jingZero$pendingIndices.set(ValueLayout.JAVA_INT, idxBase, t + 1);
                        this.jingZero$pendingIndices.set(ValueLayout.JAVA_INT, idxBase + 4L, t);
                        this.jingZero$pendingIndices.set(ValueLayout.JAVA_INT, idxBase + 8L, t + 2);
                    }
                }
            } else if (idxCount > 0) {
                ByteBuffer idxBuf = renderedBuffer.indexBuffer();
                finalIndexCount = idxCount;
                this.jingZero$pendingIndices = stageArena.allocate((long) finalIndexCount * 4L, 16L);
                MemorySegment idxSeg = MemorySegment.ofBuffer(idxBuf);
                if (drawState.indexType() == VertexFormat.IndexType.SHORT) {
                    net.chiretallyn.jing_zero.math.GpuDataVectorAccelerator.rebaseIndicesUint16ToInt32(
                            idxSeg, 0L, this.jingZero$pendingIndices, 0L, idxCount, 0);
                } else {
                    net.chiretallyn.jing_zero.math.GpuDataVectorAccelerator.rebaseIndicesInt32(
                            idxSeg, 0L, this.jingZero$pendingIndices, 0L, idxCount, 0);
                }
            } else {
                finalIndexCount = vertexCount;
                this.jingZero$pendingIndices = stageArena.allocate((long) finalIndexCount * 4L, 16L);
                net.chiretallyn.jing_zero.math.GpuDataVectorAccelerator.generateSequentialIndices(
                        this.jingZero$pendingIndices, 0L, vertexCount, 0);
            }
            this.jingZero$pendingIndexCount = finalIndexCount;
            this.indexCount = finalIndexCount;

            // 3. Defer heavy Meshlet + hardware BLAS builds to a strict time-budgeted Render-Thread queue
            // while keeping the old mesh visible until atomic swap completes (zero chunk-update holes!).
            VulkanContext ctx = VulkanContext.getInstance();
            if (ctx.isInitialized() && finalIndexCount >= 3) {
                int gen = ++this.jingZero$uploadGeneration;
                this.jingZero$gpuUploadPending = true;
                net.chiretallyn.jing_zero.vulkan.rt.ChunkGpuUploadQueue.enqueue(this, gen);
            } else if (this.jingZero$arena == null) {
                // Non-Vulkan or pre-init fallback: promote immediately
                this.jingZero$arena = this.jingZero$pendingArena;
                this.jingZero$bakedVertices = this.jingZero$pendingVertices;
                this.jingZero$bakedIndices = this.jingZero$pendingIndices;
                this.jingZero$bakedLights = this.jingZero$pendingLights;
                this.jingZero$bakedVertexCount = this.jingZero$pendingVertexCount;
                this.jingZero$bakedIndexCount = this.jingZero$pendingIndexCount;
                this.jingZero$pendingArena = null;
                this.jingZero$pendingVertices = MemorySegment.NULL;
                this.jingZero$pendingIndices = MemorySegment.NULL;
                this.jingZero$pendingLights = MemorySegment.NULL;
                this.jingZero$pendingVertexCount = 0;
                this.jingZero$pendingIndexCount = 0;
            }
        } finally {
            renderedBuffer.release();
        }
    }

    @Unique
    private synchronized void jingZero$clearPendingBuffers() {
        this.jingZero$gpuUploadPending = false;
        if (jingZero$pendingArena != null) {
            try {
                jingZero$pendingArena.close();
            } catch (Throwable ignored) {
            }
            jingZero$pendingArena = null;
        }
        jingZero$pendingVertices = MemorySegment.NULL;
        jingZero$pendingIndices = MemorySegment.NULL;
        jingZero$pendingLights = MemorySegment.NULL;
        jingZero$pendingVertexCount = 0;
        jingZero$pendingIndexCount = 0;
    }

    @Unique
    private synchronized void jingZero$clearBuffers() {
        this.jingZero$uploadGeneration++;
        jingZero$clearPendingBuffers();
        if (jingZero$cachedMeshlets != null) {
            try {
                jingZero$cachedMeshlets.close();
            } catch (Throwable ignored) {
            }
            jingZero$cachedMeshlets = null;
        }
        if (jingZero$chunkBlas != null) {
            try {
                jingZero$chunkBlas.destroy();
            } catch (Throwable ignored) {
            }
            jingZero$chunkBlas = null;
        }
        if (jingZero$arena != null) {
            try {
                jingZero$arena.close();
            } catch (Throwable ignored) {}
            jingZero$arena = null;
        }
        jingZero$bakedVertices = MemorySegment.NULL;
        jingZero$bakedIndices = MemorySegment.NULL;
        jingZero$bakedLights = MemorySegment.NULL;
        jingZero$bakedVertexCount = 0;
        jingZero$bakedIndexCount = 0;
    }

    /**
     * @author JingZero
     * @reason Dispatch pre-baked chunk mesh to VulkanDrawBridge and register BLAS into active frame TLAS
     */
    @Overwrite(aliases = {"m_166876_", "_drawWithShader"})
    private synchronized void _drawWithShader(Matrix4f modelView, Matrix4f projection, ShaderInstance shader) {
        if (this.jingZero$bakedVertexCount <= 0 || this.jingZero$bakedIndexCount <= 0 ||
                this.jingZero$bakedVertices == null || this.jingZero$bakedIndices == null) {
            return;
        }

        try {
            int textureId = RenderSystem.getShaderTexture(0);
            if (textureId <= 0) {
                textureId = net.chiretallyn.jing_zero.vulkan.texture.VulkanTextureManager.getInstance().getBoundTexture();
            }
            if (textureId <= 0) {
                try {
                    textureId = net.minecraft.client.Minecraft.getInstance().getModelManager()
                            .getAtlas(net.minecraft.client.renderer.texture.TextureAtlas.LOCATION_BLOCKS).getId();
                } catch (Throwable ignored) {}
            }

            boolean rtReady = net.chiretallyn.jing_zero.shader.ShaderSystem.getInstance().isWorldCompositePipelineActive();
            boolean isChunkMesh = (shader != null && shader.CHUNK_OFFSET != null);
            boolean macroTerrainOwned = isChunkMesh
                    && net.chiretallyn.jing_zero.ui.work.JZWorkStrategyConfig.getInstance().tbbParallelChunkLoading
                    && net.chiretallyn.jing_zero.terrain.TerrainRenderEngine.getInstance().hasAnyMacroColumns();
            boolean skipChunkInRt = rtReady && isChunkMesh
                    && ((this.jingZero$chunkBlas != null && this.jingZero$chunkBlas.isBuilt()) || macroTerrainOwned);

            // Faz 2 Hybrid Meshlet Primary G-Buffer: when HWRT is active AND VK_EXT_mesh_shader G-Buffer is ready,
            // feed BOTH opaque solid AND alpha-cutout terrain chunks (leaves/grass/flowers/crops) to RTX hardware raster units!
            if (skipChunkInRt
                    && (shader == net.minecraft.client.renderer.GameRenderer.getRendertypeSolidShader()
                    || shader == net.minecraft.client.renderer.GameRenderer.getRendertypeCutoutShader()
                    || shader == net.minecraft.client.renderer.GameRenderer.getRendertypeCutoutMippedShader())
                    && net.chiretallyn.jing_zero.vulkan.VulkanGraphicsPipeline.getInstance().isHybridMeshletGbufferPipelineReady()) {
                if (this.jingZero$cachedMeshlets != null) {
                    float offX = 0f, offY = 0f, offZ = 0f;
                    java.nio.FloatBuffer coBuf = shader.CHUNK_OFFSET.getFloatBuffer();
                    if (coBuf != null && coBuf.capacity() >= 3) {
                        offX = coBuf.get(0);
                        offY = coBuf.get(1);
                        offZ = coBuf.get(2);
                    }
                    // Zero per-chunk Matrix4f allocation: skip matrix multiply entirely once frame VP is already set!
                    Matrix4f camViewProj = null;
                    if (!net.chiretallyn.jing_zero.vulkan.VulkanGraphicsPipeline.getInstance().isQueuedMeshletViewProjSet()) {
                        camViewProj = JZ_TEMP_MAT_A.get().set(projection).mul(modelView);
                    }
                    VulkanDrawBridge.getInstance().submitCachedHybridGbufferMeshlets(
                            this.jingZero$cachedMeshlets, camViewProj, textureId, offX, offY, offZ);
                }
                return;
            }

            boolean skipVanillaSkyInRt = rtReady
                    && net.minecraft.client.Minecraft.getInstance().level != null
                    && shader == net.minecraft.client.renderer.GameRenderer.getPositionShader();

            if (!skipChunkInRt && !skipVanillaSkyInRt) {
                VulkanDrawBridge drawBridge = VulkanDrawBridge.getInstance();
                boolean dispatchedMeshlets = false;
                if (isChunkMesh && !rtReady
                        && shader != net.minecraft.client.renderer.GameRenderer.getRendertypeTranslucentShader()
                        && net.chiretallyn.jing_zero.vulkan.VulkanGraphicsPipeline.getInstance().isMeshletPipelineReady()) {
                    if (this.jingZero$cachedMeshlets != null) {
                        float offX = 0f, offY = 0f, offZ = 0f;
                        if (shader.CHUNK_OFFSET != null) {
                            java.nio.FloatBuffer coBuf = shader.CHUNK_OFFSET.getFloatBuffer();
                            if (coBuf != null && coBuf.capacity() >= 3) {
                                offX = coBuf.get(0);
                                offY = coBuf.get(1);
                                offZ = coBuf.get(2);
                            }
                        }
                        Matrix4f camViewProj = JZ_TEMP_MAT_A.get().set(projection).mul(modelView);
                        dispatchedMeshlets = drawBridge.submitCachedTerrainMeshlets(
                                this.jingZero$cachedMeshlets, camViewProj, textureId, offX, offY, offZ) > 0;
                    }
                }
                if (!dispatchedMeshlets) {
                    Matrix4f effectiveMv = JZ_TEMP_MAT_A.get().set(modelView);
                    if (shader != null && shader.CHUNK_OFFSET != null) {
                        java.nio.FloatBuffer coBuf = shader.CHUNK_OFFSET.getFloatBuffer();
                        if (coBuf != null && coBuf.capacity() >= 3) {
                            effectiveMv.translate(coBuf.get(0), coBuf.get(1), coBuf.get(2));
                        }
                    }
                    Matrix4f mvp = JZ_TEMP_MAT_B.get().set(projection).mul(effectiveMv);
                    drawBridge.setRecordingVertexBuffer(true);
                    try {
                        drawBridge.recordRawMesh(
                                this.jingZero$bakedVertices,
                                this.jingZero$bakedVertexCount,
                                this.jingZero$bakedIndices,
                                this.jingZero$bakedIndexCount,
                                mvp,
                                textureId
                        );
                    } finally {
                        drawBridge.setRecordingVertexBuffer(false);
                    }
                }
            }
        } catch (Throwable t) {
            org.slf4j.LoggerFactory.getLogger(VertexBufferMixin.class)
                    .error("[VertexBufferMixin] Error drawing chunk mesh:", t);
        }
    }

    /**
     * @author JingZero
     * @reason Dispatch drawing to _drawWithShader reading applied ShaderInstance ModelView/Projection uniforms
     */
    @Overwrite(aliases = {"m_166882_", "draw"})
    public synchronized void draw() {
        ShaderInstance shader = RenderSystem.getShader();
        Matrix4f modelView = RenderSystem.getModelViewMatrix();
        Matrix4f projection = RenderSystem.getProjectionMatrix();

        if (shader != null) {
            if (shader.MODEL_VIEW_MATRIX != null) {
                java.nio.FloatBuffer mvBuf = shader.MODEL_VIEW_MATRIX.getFloatBuffer();
                if (mvBuf != null && mvBuf.capacity() >= 16) {
                    modelView = new Matrix4f().set(mvBuf);
                }
            }
            if (shader.PROJECTION_MATRIX != null) {
                java.nio.FloatBuffer projBuf = shader.PROJECTION_MATRIX.getFloatBuffer();
                if (projBuf != null && projBuf.capacity() >= 16) {
                    projection = new Matrix4f().set(projBuf);
                }
            }
        }

        _drawWithShader(modelView, projection, shader);
    }

    /**
     * @author JingZero
     * @reason Suppress OpenGL VAO/VBO bind in pure Vulkan mode
     */
    @Overwrite(aliases = {"m_85921_", "bind"})
    public void bind() {
        // Pure Vulkan 1.4: Zero OpenGL state binding
    }

    /**
     * @author JingZero
     * @reason Reclaim off-heap arena and BLAS on vertex buffer release
     */
    @Overwrite(aliases = {"close"})
    public synchronized void close() {
        this.jingZero$closed = true;
        jingZero$clearBuffers();
    }

    /**
     * @author JingZero
     * @reason Valid until explicitly closed; never report un-uploaded chunk buffers as invalid
     */
    @Overwrite(aliases = {"m_231230_", "isInvalid"})
    public synchronized boolean isInvalid() {
        return this.jingZero$closed;
    }
}
