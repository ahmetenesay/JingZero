package net.chiretallyn.jing_zero.forge.mixin;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.platform.NativeImage;
import net.chiretallyn.jing_zero.memory.JZMemoryEngine;
import net.chiretallyn.jing_zero.vulkan.VulkanGlBridge;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;

import javax.annotation.Nullable;
import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.List;
import java.util.function.Consumer;

/**
 * <h1>GlStateManagerMixin</h1>
 * 100% Bare-Metal Pure Vulkan Neutralization Patch for Minecraft's {@link GlStateManager}.
 * <p>
 * Completely replaces all legacy OpenGL native driver downcalls (LWJGL {@code org.lwjgl.opengl.*})
 * with high-performance off-heap zero-overhead no-ops and safe ID generators.
 * <p>
 * Ensures that Minecraft runs in 100% pure Vulkan bare-metal mode (GLFW_NO_API)
 * with ZERO OpenGL context, ZERO LWJGL OpenGL dependencies, and ZERO driver collisions.
 */
@Mixin(value = GlStateManager.class, remap = false)
public abstract class GlStateManagerMixin {

    // =========================================================================
    // TEXTURE MANAGEMENT (SAFE VIRTUAL IDS & BYPASS)
    // =========================================================================

    @Overwrite
    public static int _genTexture() {
        return VulkanGlBridge.nextId();
    }

    @Overwrite
    public static void _genTextures(int[] textures) {
        if (textures == null) return;
        for (int i = 0; i < textures.length; i++) {
            textures[i] = VulkanGlBridge.nextId();
        }
    }

    @Overwrite
    public static void _deleteTexture(int texture) {
        net.chiretallyn.jing_zero.vulkan.texture.VulkanTextureManager.getInstance().deleteTexture(texture);
    }

    @Overwrite
    public static void _deleteTextures(int[] textures) {
        if (textures == null) return;
        for (int t : textures) {
            net.chiretallyn.jing_zero.vulkan.texture.VulkanTextureManager.getInstance().deleteTexture(t);
        }
    }

    @Overwrite
    public static void _bindTexture(int texture) {
        net.chiretallyn.jing_zero.vulkan.texture.VulkanTextureManager.getInstance().bindTexture(texture);
    }

    @Overwrite
    public static int _getActiveTexture() {
        return 33984; // GL_TEXTURE0
    }

    @Overwrite
    public static void _activeTexture(int texture) {}

    @Overwrite
    public static void glActiveTexture(int texture) {}

    @Overwrite
    public static void _texParameter(int target, int pname, float param) {}

    @Overwrite
    public static void _texParameter(int target, int pname, int param) {}

    @Overwrite
    public static int _getTexLevelParameter(int target, int level, int pname) {
        return 16;
    }

    @Overwrite
    public static void _texImage2D(int target, int level, int internalFormat, int width, int height, int border, int format, int type, @Nullable IntBuffer pixels) {
        int texId = net.chiretallyn.jing_zero.vulkan.texture.VulkanTextureManager.getInstance().getBoundTexture();
        if (width <= 0 || height <= 0) return;
        net.chiretallyn.jing_zero.vulkan.texture.VulkanTextureManager.getInstance().prepareTexture(texId, width, height);
        if (pixels != null && pixels.hasRemaining()) {
            try {
                long addr = JZMemoryEngine.getBufferAddress(pixels);
                if (addr != 0) {
                    net.chiretallyn.jing_zero.vulkan.texture.VulkanTextureManager.getInstance().uploadSubImage(texId, level, 0, 0, width, height, addr);
                }
            } catch (Throwable ignored) {}
        }
    }

    @Overwrite
    public static void _texSubImage2D(int target, int level, int xOffset, int yOffset, int width, int height, int format, int type, long pixels) {
        int texId = net.chiretallyn.jing_zero.vulkan.texture.VulkanTextureManager.getInstance().getBoundTexture();
        if (pixels != 0 && width > 0 && height > 0) {
            net.chiretallyn.jing_zero.vulkan.texture.VulkanTextureManager.getInstance().uploadSubImage(texId, level, xOffset, yOffset, width, height, pixels);
        }
    }

    @Overwrite
    public static void _glCopyTexSubImage2D(int target, int level, int xOffset, int yOffset, int x, int y, int width, int height) {}

    @Overwrite
    public static void upload(int level, int xOffset, int yOffset, int width, int height, NativeImage.Format format, IntBuffer buffer, Consumer<IntBuffer> copyConsumer) {}

    @Overwrite
    public static void _getTexImage(int target, int level, int format, int type, long pixels) {}

    // =========================================================================
    // FRAMEBUFFER & RENDERBUFFER MANAGEMENT (VULKAN SWAPCHAIN REDIRECTION)
    // =========================================================================

    @Overwrite
    public static int glGenFramebuffers() {
        return VulkanGlBridge.nextId();
    }

    @Overwrite
    public static int glGenRenderbuffers() {
        return VulkanGlBridge.nextId();
    }

    @Overwrite
    public static void _glBindFramebuffer(int target, int framebuffer) {}

    @Overwrite
    public static void _glBlitFrameBuffer(int srcX0, int srcY0, int srcX1, int srcY1, int dstX0, int dstY0, int dstX1, int dstY1, int mask, int filter) {}

    @Overwrite
    public static void _glBindRenderbuffer(int target, int renderbuffer) {}

    @Overwrite
    public static void _glDeleteRenderbuffers(int renderbuffer) {}

    @Overwrite
    public static void _glDeleteFramebuffers(int framebuffer) {}

    @Overwrite
    public static void _glRenderbufferStorage(int target, int internalformat, int width, int height) {}

    @Overwrite
    public static void _glFramebufferRenderbuffer(int target, int attachment, int renderbuffertarget, int renderbuffer) {}

    @Overwrite
    public static int glCheckFramebufferStatus(int target) {
        return 0x8CD5; // GL_FRAMEBUFFER_COMPLETE (36053)
    }

    @Overwrite
    public static void _glFramebufferTexture2D(int target, int attachment, int textarget, int texture, int level) {}

    @Overwrite
    public static int getBoundFramebuffer() {
        return 1;
    }

    // =========================================================================
    // SHADERS & UNIFORMS (BYPASS FOR NATIVE SPIR-V)
    // =========================================================================

    @Overwrite
    public static int glCreateShader(int type) {
        return VulkanGlBridge.nextId();
    }

    @Overwrite
    public static void glShaderSource(int shader, List<String> source) {}

    @Overwrite
    public static void glCompileShader(int shader) {}

    @Overwrite
    public static int glGetShaderi(int shader, int pname) {
        return 1; // GL_TRUE
    }

    @Overwrite
    public static void glAttachShader(int program, int shader) {}

    @Overwrite
    public static void glDeleteShader(int shader) {}

    @Overwrite
    public static int glCreateProgram() {
        return VulkanGlBridge.nextId();
    }

    @Overwrite
    public static void glDeleteProgram(int program) {}

    @Overwrite
    public static void glLinkProgram(int program) {}

    @Overwrite
    public static int glGetProgrami(int program, int pname) {
        return 1; // GL_TRUE
    }

    @Overwrite
    public static void _glUseProgram(int program) {}

    @Overwrite
    public static int _glGetUniformLocation(int program, CharSequence name) {
        return VulkanGlBridge.nextId();
    }

    @Overwrite
    public static void _glUniform1(int location, IntBuffer values) {}

    @Overwrite
    public static void _glUniform1i(int location, int value) {}

    @Overwrite
    public static void _glUniform1(int location, FloatBuffer values) {}

    @Overwrite
    public static void _glUniform2(int location, IntBuffer values) {}

    @Overwrite
    public static void _glUniform2(int location, FloatBuffer values) {}

    @Overwrite
    public static void _glUniform3(int location, IntBuffer values) {}

    @Overwrite
    public static void _glUniform3(int location, FloatBuffer values) {}

    @Overwrite
    public static void _glUniform4(int location, IntBuffer values) {}

    @Overwrite
    public static void _glUniform4(int location, FloatBuffer values) {}

    @Overwrite
    public static void _glUniformMatrix2(int location, boolean transpose, FloatBuffer values) {}

    @Overwrite
    public static void _glUniformMatrix3(int location, boolean transpose, FloatBuffer values) {}

    @Overwrite
    public static void _glUniformMatrix4(int location, boolean transpose, FloatBuffer values) {}

    @Overwrite
    public static int _glGetAttribLocation(int program, CharSequence name) {
        return VulkanGlBridge.nextId();
    }

    @Overwrite
    public static void _glBindAttribLocation(int program, int index, CharSequence name) {}

    @Overwrite
    public static String glGetShaderInfoLog(int shader, int maxLength) {
        return "";
    }

    @Overwrite
    public static String glGetProgramInfoLog(int program, int maxLength) {
        return "";
    }

    // =========================================================================
    // BUFFERS & VAOS (BYPASS FOR VULKAN MEMORY CARRIER)
    // =========================================================================

    @Overwrite
    public static int _glGenBuffers() {
        return VulkanGlBridge.nextId();
    }

    @Overwrite
    public static int _glGenVertexArrays() {
        return VulkanGlBridge.nextId();
    }

    @Overwrite
    public static void _glBindBuffer(int target, int buffer) {}

    @Overwrite
    public static void _glBindVertexArray(int array) {}

    @Overwrite
    public static void _glBufferData(int target, ByteBuffer data, int usage) {}

    @Overwrite
    public static void _glBufferData(int target, long size, int usage) {}

    @Overwrite
    public static ByteBuffer _glMapBuffer(int target, int access) {
        return VulkanGlBridge.getDummyMapBuffer();
    }

    @Overwrite
    public static void _glUnmapBuffer(int target) {}

    @Overwrite
    public static void _glDeleteBuffers(int buffer) {}

    @Overwrite
    public static void _glDeleteVertexArrays(int array) {}

    @Overwrite
    public static void _vertexAttribPointer(int index, int size, int type, boolean normalized, int stride, long pointer) {}

    @Overwrite
    public static void _vertexAttribIPointer(int index, int size, int type, int stride, long pointer) {}

    @Overwrite
    public static void _enableVertexAttribArray(int index) {}

    @Overwrite
    public static void _disableVertexAttribArray(int index) {}

    @Overwrite
    public static void _drawElements(int mode, int count, int type, long indices) {}

    // =========================================================================
    // STATE MACHINE & VIEWPORT (NO-OP / VULKAN PIPELINE MANAGED)
    // =========================================================================

    @Overwrite
    public static void _disableScissorTest() {}

    @Overwrite
    public static void _enableScissorTest() {}

    @Overwrite
    public static void _scissorBox(int x, int y, int width, int height) {}

    @Overwrite
    public static void _disableDepthTest() {}

    @Overwrite
    public static void _enableDepthTest() {}

    @Overwrite
    public static void _depthFunc(int depthFunc) {}

    @Overwrite
    public static void _depthMask(boolean flag) {}

    @Overwrite
    public static void _disableBlend() {}

    @Overwrite
    public static void _enableBlend() {}

    @Overwrite
    public static void _blendFunc(int sfactor, int dfactor) {}

    @Overwrite
    public static void _blendFuncSeparate(int srcRGB, int dstRGB, int srcAlpha, int dstAlpha) {}

    @Overwrite
    public static void glBlendFuncSeparate(int srcRGB, int dstRGB, int srcAlpha, int dstAlpha) {}

    @Overwrite
    public static void _blendEquation(int mode) {}

    @Overwrite
    public static void _enableCull() {}

    @Overwrite
    public static void _disableCull() {}

    @Overwrite
    public static void _polygonMode(int face, int mode) {}

    @Overwrite
    public static void _enablePolygonOffset() {}

    @Overwrite
    public static void _disablePolygonOffset() {}

    @Overwrite
    public static void _polygonOffset(float factor, float units) {}

    @Overwrite
    public static void _enableColorLogicOp() {}

    @Overwrite
    public static void _disableColorLogicOp() {}

    @Overwrite
    public static void _logicOp(int op) {}

    @Overwrite
    public static void _viewport(int x, int y, int width, int height) {}

    @Overwrite
    public static void _colorMask(boolean red, boolean green, boolean blue, boolean alpha) {}

    @Overwrite
    public static void _stencilFunc(int func, int ref, int mask) {}

    @Overwrite
    public static void _stencilMask(int mask) {}

    @Overwrite
    public static void _stencilOp(int fail, int zfail, int zpass) {}

    @Overwrite
    public static void _clearDepth(double depth) {}

    @Overwrite
    public static void _clearColor(float red, float green, float blue, float alpha) {}

    @Overwrite
    public static void _clearStencil(int stencil) {}

    @Overwrite
    public static void _clear(int mask, boolean checkError) {}

    @Overwrite
    public static void _glDrawPixels(int width, int height, int format, int type, long pixels) {}

    @Overwrite
    public static void _pixelStore(int pname, int param) {
        net.chiretallyn.jing_zero.vulkan.texture.VulkanTextureManager.getInstance().pixelStore(pname, param);
    }

    @Overwrite
    public static void _readPixels(int x, int y, int width, int height, int format, int type, ByteBuffer pixels) {}

    @Overwrite
    public static void _readPixels(int x, int y, int width, int height, int format, int type, long pixels) {}

    @Overwrite
    public static void setupLevelDiffuseLighting(Vector3f light0, Vector3f light1, Matrix4f modelView) {}

    @Overwrite
    public static void setupGuiFlatDiffuseLighting(Vector3f light0, Vector3f light1) {}

    @Overwrite
    public static void setupGui3DDiffuseLighting(Vector3f light0, Vector3f light1) {}

    // =========================================================================
    // QUERIES & ERROR HANDLING
    // =========================================================================

    @Overwrite
    public static int _getError() {
        return 0; // GL_NO_ERROR
    }

    @Overwrite
    public static String _getString(int name) {
        return switch (name) {
            case 7936 -> "JingZero / Intel / NVIDIA"; // GL_VENDOR
            case 7937 -> "JingZero Pure Bare-Metal Vulkan 1.4"; // GL_RENDERER
            case 7938 -> "4.6.0 Vulkan 1.4 Native"; // GL_VERSION
            case 7939 -> "GL_ARB_direct_state_access GL_KHR_debug"; // GL_EXTENSIONS
            default -> "JingZero-Vulkan";
        };
    }

    @Overwrite
    public static int _getInteger(int pname) {
        return switch (pname) {
            case 3379 -> 16384; // GL_MAX_TEXTURE_SIZE
            case 34921 -> 16;   // GL_MAX_VERTEX_ATTRIBS
            case 34930 -> 16;   // GL_MAX_TEXTURE_IMAGE_UNITS
            default -> 16384;
        };
    }
}
