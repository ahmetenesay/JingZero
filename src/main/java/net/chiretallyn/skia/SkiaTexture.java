package net.chiretallyn.skia;

import net.chiretallyn.jing_zero.vulkan.Vulkan2DRenderer;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.server.packs.resources.ResourceManager;

import java.lang.foreign.*;
import java.lang.invoke.MethodHandle;
import java.util.Locale;

/**
 * Bare-Metal texture backed by a Skia off-heap native raster buffer.
 * Pure Project Panama FFM implementation (ZERO LWJGL imports or bindings).
 * Communicates directly with native system drivers via Panama downcalls and Vulkan 2D DMA.
 */
public class SkiaTexture extends AbstractTexture {

    private static final Linker LINKER = Linker.nativeLinker();
    private static MethodHandle glBindTextureHandle = null;
    private static MethodHandle glTexImage2DHandle = null;
    private static MethodHandle glTexSubImage2DHandle = null;
    private static MethodHandle glTexParameteriHandle = null;

    static {
        try {
            String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
            SymbolLookup glLookup;
            if (os.contains("win")) {
                glLookup = SymbolLookup.libraryLookup("opengl32.dll", Arena.global());
            } else {
                glLookup = SymbolLookup.loaderLookup();
            }

            glLookup.find("glBindTexture").ifPresent(addr ->
                    glBindTextureHandle = LINKER.downcallHandle(addr,
                            FunctionDescriptor.ofVoid(ValueLayout.JAVA_INT, ValueLayout.JAVA_INT)));

            glLookup.find("glTexParameteri").ifPresent(addr ->
                    glTexParameteriHandle = LINKER.downcallHandle(addr,
                            FunctionDescriptor.ofVoid(ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT)));

            glLookup.find("glTexImage2D").ifPresent(addr ->
                    glTexImage2DHandle = LINKER.downcallHandle(addr,
                            FunctionDescriptor.ofVoid(ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                                    ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                                    ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.ADDRESS)));

            glLookup.find("glTexSubImage2D").ifPresent(addr ->
                    glTexSubImage2DHandle = LINKER.downcallHandle(addr,
                            FunctionDescriptor.ofVoid(ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                                    ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT,
                                    ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.ADDRESS)));
        } catch (Throwable ignored) {}
    }

    private final int width;
    private final int height;
    private boolean initialized = false;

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

    @Override
    public void load(ResourceManager resourceManager) {
        // Procedural runtime texture backed by Bare-Metal Vulkan 1.4 & Panama FFM
    }

    /**
     * Uploads the native off-heap Skia raster buffer directly via Panama FFM (Zero LWJGL).
     */
    public void updateAndUpload(MemorySegment pixelBuffer) {
        if (pixelBuffer == null || pixelBuffer.equals(MemorySegment.NULL)) {
            return;
        }

        // 1. Upload to Bare-Metal Vulkan 1.4 staging pipeline
        try {
            Vulkan2DRenderer.getInstance().uploadPixels(pixelBuffer, width, height);
        } catch (Throwable ignored) {}

        // 2. Pure Panama FFM direct driver upload (Zero LWJGL)
        int texId = getId();
        if (texId <= 0) return;

        try {
            // CRITICAL: Reset OpenGL pixel unpack parameters and unbind any PBO.
            // Minecraft's font and atlas renderers leave dirty GL_UNPACK_ROW_LENGTH / GL_UNPACK_SKIP_*
            // states which cause the GPU driver (nvoglv64.dll) to read past off-heap memory boundaries.
            com.mojang.blaze3d.platform.GlStateManager._glBindBuffer(0x88EC, 0); // GL_PIXEL_UNPACK_BUFFER = 0
            com.mojang.blaze3d.platform.GlStateManager._pixelStore(0x0CF2, 0);   // GL_UNPACK_ROW_LENGTH = 0
            com.mojang.blaze3d.platform.GlStateManager._pixelStore(0x0CF3, 0);   // GL_UNPACK_SKIP_ROWS = 0
            com.mojang.blaze3d.platform.GlStateManager._pixelStore(0x0CF4, 0);   // GL_UNPACK_SKIP_PIXELS = 0
            com.mojang.blaze3d.platform.GlStateManager._pixelStore(0x0CF5, 4);   // GL_UNPACK_ALIGNMENT = 4

            com.mojang.blaze3d.platform.GlStateManager._bindTexture(texId);

            if (!initialized) {
                if (glTexParameteriHandle != null) {
                    // GL_TEXTURE_MIN_FILTER (0x2801) = GL_LINEAR (0x2601)
                    // GL_TEXTURE_MAG_FILTER (0x2800) = GL_LINEAR (0x2601)
                    // GL_TEXTURE_WRAP_S (0x2802) = GL_CLAMP_TO_EDGE (0x812F)
                    // GL_TEXTURE_WRAP_T (0x2803) = GL_CLAMP_TO_EDGE (0x812F)
                    glTexParameteriHandle.invokeExact(0x0DE1, 0x2801, 0x2601);
                    glTexParameteriHandle.invokeExact(0x0DE1, 0x2800, 0x2601);
                    glTexParameteriHandle.invokeExact(0x0DE1, 0x2802, 0x812F);
                    glTexParameteriHandle.invokeExact(0x0DE1, 0x2803, 0x812F);
                }
                if (glTexImage2DHandle != null) {
                    // GL_RGBA8 = 0x8058, GL_RGBA = 0x1908, GL_UNSIGNED_BYTE = 0x1401
                    glTexImage2DHandle.invokeExact(0x0DE1, 0, 0x8058, width, height, 0, 0x1908, 0x1401, MemorySegment.NULL);
                }
                initialized = true;
            }

            if (glTexSubImage2DHandle != null) {
                glTexSubImage2DHandle.invokeExact(0x0DE1, 0, 0, 0, width, height, 0x1908, 0x1401, pixelBuffer);
            }

            // Restore clean texture state
            com.mojang.blaze3d.platform.GlStateManager._bindTexture(0);
        } catch (Throwable ignored) {}
    }

    @Override
    public void close() {
        initialized = false;
        super.close();
    }
}
