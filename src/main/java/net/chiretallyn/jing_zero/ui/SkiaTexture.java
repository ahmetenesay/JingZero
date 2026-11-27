package net.chiretallyn.jing_zero.ui;

import net.chiretallyn.jing_zero.vulkan.texture.VulkanTextureManager;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.server.packs.resources.ResourceManager;

import java.lang.foreign.MemorySegment;

/**
 * Bare-Metal texture backed by a Skia off-heap native raster buffer.
 * Pure Project Panama FFM implementation (ZERO LWJGL, ZERO Blaze3D, ZERO OpenGL).
 * Allocates an exact-size Vulkan Skia texture ID directly from {@link VulkanTextureManager}
 * and uploads via the zero-stall batched DMA staging ring.
 */
public class SkiaTexture extends AbstractTexture {

    private final int width;
    private final int height;
    private volatile int vulkanTextureId = -1;
    private volatile boolean initialized = false;

    public SkiaTexture(int width, int height) {
        this.width = width;
        this.height = height;
    }

    public int getWidth() {
        return width;
    }

    public int getHeight() {
        return height;
    }

    public int getVulkanTextureId() {
        if (vulkanTextureId <= 0) {
            vulkanTextureId = VulkanTextureManager.getInstance().allocateSkiaImageTextureId();
        }
        return vulkanTextureId;
    }

    @Override
    public void load(ResourceManager resourceManager) {
        // Procedural runtime texture backed by Bare-Metal Vulkan 1.4 & Panama FFM
    }

    /**
     * Uploads the native off-heap Skia raster buffer directly to the batched Vulkan 2D DMA pipeline.
     */
    public void updateAndUpload(MemorySegment pixelBuffer) {
        if (pixelBuffer == null || pixelBuffer.equals(MemorySegment.NULL) || width <= 0 || height <= 0) {
            return;
        }

        try {
            VulkanTextureManager vkTex = VulkanTextureManager.getInstance();
            if (!vkTex.isInitialized()) {
                return;
            }
            int texId = getVulkanTextureId();
            if (texId <= 0) {
                return;
            }
            if (!this.initialized || !vkTex.hasTexture(texId)) {
                vkTex.prepareTexture(texId, width, height);
            }
            vkTex.uploadSubImage(texId, 0, 0, 0, width, height, 6408 /* GL_RGBA */, pixelBuffer.address());
            this.initialized = true;
        } catch (Throwable ignored) {}
    }

    public boolean isInitialized() {
        return initialized;
    }

    @Override
    public void close() {
        this.initialized = false;
        if (this.vulkanTextureId > 0) {
            VulkanTextureManager.getInstance().deleteTexture(this.vulkanTextureId);
            this.vulkanTextureId = -1;
        }
        if (this.id != -1) {
            VulkanTextureManager.getInstance().deleteTexture(this.id);
        }
        super.close();
    }
}
