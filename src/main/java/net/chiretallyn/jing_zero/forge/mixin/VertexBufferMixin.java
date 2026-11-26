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

    @Shadow
    private VertexFormat format;

    @Shadow
    private int indexCount;

    @Shadow
    private VertexFormat.Mode mode;

    @Shadow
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
    private boolean jingZero$closed = false;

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

    @Unique
    private synchronized void jingZero$clearBuffers() {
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
        jingZero$chunkBlas = null;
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

            jingZero$clearBuffers();
            this.jingZero$arena = Arena.ofShared();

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

            // 1. Pack 36-byte vertices (pos:12, color:16, uv:8) + 4-byte per-vertex UV2 lightmap (blockLight | skyLight<<16)
            this.jingZero$bakedVertexCount = vertexCount;
            this.jingZero$bakedVertices = this.jingZero$arena.allocate((long) vertexCount * 36L, 16L);
            this.jingZero$bakedLights = this.jingZero$arena.allocate((long) vertexCount * 4L, 16L);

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

                int blockLight = 0;
                int skyLight = 240;
                if (uv2Offset >= 0 && srcBase + uv2Offset + 4 <= bufCap) {
                    blockLight = srcBuf.getShort(srcBase + uv2Offset) & 0xFFFF;
                    skyLight = srcBuf.getShort(srcBase + uv2Offset + 2) & 0xFFFF;
                }
                int packedLight = (blockLight & 0xFFFF) | ((skyLight & 0xFFFF) << 16);
                this.jingZero$bakedLights.set(ValueLayout.JAVA_INT, (long) v * 4L, packedLight);

                long dstBase = (long) v * 36L;
                this.jingZero$bakedVertices.set(ValueLayout.JAVA_FLOAT, dstBase, x);
                this.jingZero$bakedVertices.set(ValueLayout.JAVA_FLOAT, dstBase + 4L, y);
                this.jingZero$bakedVertices.set(ValueLayout.JAVA_FLOAT, dstBase + 8L, z);
                this.jingZero$bakedVertices.set(ValueLayout.JAVA_FLOAT, dstBase + 12L, r);
                this.jingZero$bakedVertices.set(ValueLayout.JAVA_FLOAT, dstBase + 16L, g);
                this.jingZero$bakedVertices.set(ValueLayout.JAVA_FLOAT, dstBase + 20L, b);
                this.jingZero$bakedVertices.set(ValueLayout.JAVA_FLOAT, dstBase + 24L, a);
                this.jingZero$bakedVertices.set(ValueLayout.JAVA_FLOAT, dstBase + 28L, u);
                this.jingZero$bakedVertices.set(ValueLayout.JAVA_FLOAT, dstBase + 32L, vertV);
            }

            // 2. Pack 32-bit indices
            int finalIndexCount = 0;
            if (drawState.sequentialIndex() || drawState.mode() == VertexFormat.Mode.QUADS) {
                int quadCount = vertexCount / 4;
                finalIndexCount = quadCount * 6;
                this.jingZero$bakedIndices = this.jingZero$arena.allocate((long) finalIndexCount * 4L, 16L);
                for (int q = 0; q < quadCount; q++) {
                    int b = q * 4;
                    long idxBase = (long) q * 24L;
                    this.jingZero$bakedIndices.set(ValueLayout.JAVA_INT, idxBase, b);
                    this.jingZero$bakedIndices.set(ValueLayout.JAVA_INT, idxBase + 4L, b + 1);
                    this.jingZero$bakedIndices.set(ValueLayout.JAVA_INT, idxBase + 8L, b + 2);
                    this.jingZero$bakedIndices.set(ValueLayout.JAVA_INT, idxBase + 12L, b + 2);
                    this.jingZero$bakedIndices.set(ValueLayout.JAVA_INT, idxBase + 16L, b + 3);
                    this.jingZero$bakedIndices.set(ValueLayout.JAVA_INT, idxBase + 20L, b);
                }
            } else if (drawState.mode() == VertexFormat.Mode.TRIANGLE_FAN && vertexCount >= 3) {
                int triCount = vertexCount - 2;
                finalIndexCount = triCount * 3;
                this.jingZero$bakedIndices = this.jingZero$arena.allocate((long) finalIndexCount * 4L, 16L);
                for (int t = 0; t < triCount; t++) {
                    long idxBase = (long) t * 12L;
                    this.jingZero$bakedIndices.set(ValueLayout.JAVA_INT, idxBase, 0);
                    this.jingZero$bakedIndices.set(ValueLayout.JAVA_INT, idxBase + 4L, t + 1);
                    this.jingZero$bakedIndices.set(ValueLayout.JAVA_INT, idxBase + 8L, t + 2);
                }
            } else if (drawState.mode() == VertexFormat.Mode.TRIANGLE_STRIP && vertexCount >= 3) {
                int triCount = vertexCount - 2;
                finalIndexCount = triCount * 3;
                this.jingZero$bakedIndices = this.jingZero$arena.allocate((long) finalIndexCount * 4L, 16L);
                for (int t = 0; t < triCount; t++) {
                    long idxBase = (long) t * 12L;
                    if ((t & 1) == 0) {
                        this.jingZero$bakedIndices.set(ValueLayout.JAVA_INT, idxBase, t);
                        this.jingZero$bakedIndices.set(ValueLayout.JAVA_INT, idxBase + 4L, t + 1);
                        this.jingZero$bakedIndices.set(ValueLayout.JAVA_INT, idxBase + 8L, t + 2);
                    } else {
                        this.jingZero$bakedIndices.set(ValueLayout.JAVA_INT, idxBase, t + 1);
                        this.jingZero$bakedIndices.set(ValueLayout.JAVA_INT, idxBase + 4L, t);
                        this.jingZero$bakedIndices.set(ValueLayout.JAVA_INT, idxBase + 8L, t + 2);
                    }
                }
            } else if (idxCount > 0) {
                ByteBuffer idxBuf = renderedBuffer.indexBuffer();
                finalIndexCount = idxCount;
                this.jingZero$bakedIndices = this.jingZero$arena.allocate((long) finalIndexCount * 4L, 16L);
                if (drawState.indexType() == VertexFormat.IndexType.SHORT) {
                    for (int i = 0; i < idxCount; i++) {
                        int idx = idxBuf.getShort(i * 2) & 0xFFFF;
                        this.jingZero$bakedIndices.set(ValueLayout.JAVA_INT, (long) i * 4L, idx);
                    }
                } else {
                    for (int i = 0; i < idxCount; i++) {
                        int idx = idxBuf.getInt(i * 4);
                        this.jingZero$bakedIndices.set(ValueLayout.JAVA_INT, (long) i * 4L, idx);
                    }
                }
            } else {
                finalIndexCount = vertexCount;
                this.jingZero$bakedIndices = this.jingZero$arena.allocate((long) finalIndexCount * 4L, 16L);
                for (int i = 0; i < vertexCount; i++) {
                    this.jingZero$bakedIndices.set(ValueLayout.JAVA_INT, (long) i * 4L, i);
                }
            }
            this.jingZero$bakedIndexCount = finalIndexCount;
            this.indexCount = finalIndexCount;

            // 3. Build hardware BLAS for Ray Tracing if Vulkan context is ready
            VulkanContext ctx = VulkanContext.getInstance();
            if (ctx.isInitialized() && finalIndexCount >= 3) {
                try {
                    this.jingZero$chunkBlas = new VulkanBLAS(ctx.getDevice());
                    this.jingZero$chunkBlas.buildFromHostMesh(
                            this.jingZero$bakedVertices,
                            this.jingZero$bakedLights,
                            vertexCount,
                            36,
                            this.jingZero$bakedIndices,
                            finalIndexCount / 3
                    );
                } catch (Throwable t) {
                    org.slf4j.LoggerFactory.getLogger(VertexBufferMixin.class)
                            .warn("[VertexBufferMixin] Chunk BLAS build failed: {}", t.getMessage());
                    this.jingZero$chunkBlas = null;
                }
            }
        } finally {
            renderedBuffer.release();
        }
    }

    /**
     * @author JingZero
     * @reason Dispatch pre-baked chunk mesh to VulkanDrawBridge and register BLAS into active frame TLAS
     */
    @Overwrite(aliases = {"m_231227_", "_drawWithShader"})
    private synchronized void _drawWithShader(Matrix4f modelView, Matrix4f projection, ShaderInstance shader) {
        if (this.jingZero$bakedVertexCount <= 0 || this.jingZero$bakedIndexCount <= 0 ||
                this.jingZero$bakedVertices == null || this.jingZero$bakedIndices == null) {
            return;
        }

        try {
            Matrix4f effectiveMv = new Matrix4f(modelView);
            if (shader != null && shader.CHUNK_OFFSET != null) {
                java.nio.FloatBuffer coBuf = shader.CHUNK_OFFSET.getFloatBuffer();
                if (coBuf != null && coBuf.capacity() >= 3) {
                    effectiveMv.translate(coBuf.get(0), coBuf.get(1), coBuf.get(2));
                }
            }

            Matrix4f mvp = new Matrix4f(projection).mul(effectiveMv);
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

            boolean rtReady = net.chiretallyn.jing_zero.shader.ShaderSystem.getInstance().isRtReady();
            boolean isChunkMesh = (shader != null && shader.CHUNK_OFFSET != null);
            boolean skipChunkInRt = rtReady && isChunkMesh && this.jingZero$chunkBlas != null && this.jingZero$chunkBlas.isBuilt();

            boolean skipVanillaSkyInRt = rtReady
                    && net.minecraft.client.Minecraft.getInstance().level != null
                    && shader == net.minecraft.client.renderer.GameRenderer.getPositionShader();

            if (!skipChunkInRt && !skipVanillaSkyInRt) {
                VulkanDrawBridge drawBridge = VulkanDrawBridge.getInstance();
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
        } catch (Throwable t) {
            org.slf4j.LoggerFactory.getLogger(VertexBufferMixin.class)
                    .error("[VertexBufferMixin] Error drawing chunk mesh:", t);
        }
    }

    /**
     * @author JingZero
     * @reason Dispatch drawing to _drawWithShader reading applied ShaderInstance ModelView/Projection uniforms
     */
    @Overwrite(aliases = {"m_85925_", "draw"})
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
    @Overwrite(aliases = {"m_85934_", "bind"})
    public void bind() {
        // Pure Vulkan 1.4: Zero OpenGL state binding
    }

    /**
     * @author JingZero
     * @reason Suppress OpenGL VAO/VBO unbind in pure Vulkan mode
     */
    @Overwrite(aliases = {"m_85937_", "unbind"})
    public static void unbind() {
        // Pure Vulkan 1.4: Zero OpenGL state unbinding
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
    @Overwrite(aliases = {"m_85939_", "isInvalid"})
    public synchronized boolean isInvalid() {
        return this.jingZero$closed;
    }
}
