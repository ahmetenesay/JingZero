package net.chiretallyn.jing_zero.vulkan;

import net.chiretallyn.jing_zero.memory.JZMemoryEngine;
import net.chiretallyn.jing_zero.vulkan.texture.VulkanTextureManager;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * <h1>VulkanGlBridge</h1>
 * Full OpenGL-emulation state coordinator under Pure Vulkan 1.4.
 * Tracks offscreen {@code RenderTarget} FBOs, renderbuffers, shader programs, uniform caches,
 * viewport/clear states, and queues offscreen clears &amp; {@code PostChain} FBO blits for
 * execution inside {@link VulkanDrawBridge}.
 */
public final class VulkanGlBridge {

    private static final int GL_READ_FRAMEBUFFER = 0x8CA8;
    private static final int GL_DRAW_FRAMEBUFFER = 0x8CA9;
    private static final int GL_FRAMEBUFFER = 0x8D40;
    private static final int GL_COLOR_ATTACHMENT0 = 0x8CE0;
    private static final int GL_DEPTH_ATTACHMENT = 0x8D00;
    private static final int GL_LINEAR = 0x2601;
    private static final Map<Integer, FramebufferState> FRAMEBUFFERS = new ConcurrentHashMap<>();
    private static final Map<Integer, RenderbufferState> RENDERBUFFERS = new ConcurrentHashMap<>();
    private static final Map<Integer, Map<String, Integer>> PROGRAM_UNIFORM_LOCS = new ConcurrentHashMap<>();
    private static final Map<Integer, float[]> UNIFORM_FLOATS = new ConcurrentHashMap<>();

    private static final AtomicInteger ID_GENERATOR = new AtomicInteger(100);
    private static final AtomicInteger OFFSCREEN_OP_SEQ = new AtomicInteger(0);
    private static final Map<Integer, int[]> UNIFORM_INTS = new ConcurrentHashMap<>();
    private static final List<PendingOffscreenClear> PENDING_CLEARS = new ArrayList<>();
    private static final List<PendingOffscreenBlit> PENDING_BLITS = new ArrayList<>();
    private static volatile ByteBuffer mapBuffer = JZMemoryEngine.createDirectByteBuffer(32 * 1024 * 1024);
    private static volatile int boundDrawFbo = 0;
    private static volatile int boundReadFbo = 0;
    private static volatile int boundRenderbuffer = 0;
    private static volatile int activeProgram = 0;
    private static volatile int viewportX = 0;
    private static volatile int viewportY = 0;
    private static volatile int viewportW = 1920;
    private static volatile int viewportH = 1080;
    private static volatile float clearR = 0.0f;
    private static volatile float clearG = 0.0f;
    private static volatile float clearB = 0.0f;
    private static volatile float clearA = 0.0f;
    private static volatile double clearDepth = 1.0;

    public static int genFramebuffer() {
        int id = nextId();
        FRAMEBUFFERS.put(id, new FramebufferState(id));
        return id;
    }

    public static int genRenderbuffer() {
        int id = nextId();
        RENDERBUFFERS.put(id, new RenderbufferState(id));
        return id;
    }

    public static void bindFramebuffer(int target, int framebuffer) {
        if (target == GL_READ_FRAMEBUFFER) {
            boundReadFbo = framebuffer;
        } else if (target == GL_DRAW_FRAMEBUFFER) {
            boundDrawFbo = framebuffer;
        } else {
            boundDrawFbo = framebuffer;
            boundReadFbo = framebuffer;
        }
    }

    public static void deleteFramebuffer(int framebuffer) {
        FRAMEBUFFERS.remove(framebuffer);
        if (boundDrawFbo == framebuffer) boundDrawFbo = 0;
        if (boundReadFbo == framebuffer) boundReadFbo = 0;
    }

    private VulkanGlBridge() {}

    public static int nextId() {
        return ID_GENERATOR.getAndIncrement();
    }

    public static synchronized ByteBuffer getDummyMapBuffer() {
        if (mapBuffer == null) {
            mapBuffer = JZMemoryEngine.createDirectByteBuffer(32 * 1024 * 1024);
        }
        mapBuffer.clear();
        return mapBuffer;
    }

    public static int getBoundFramebuffer() {
        return boundDrawFbo;
    }

    public static void bindRenderbuffer(int target, int renderbuffer) {
        boundRenderbuffer = renderbuffer;
    }

    public static void deleteRenderbuffer(int renderbuffer) {
        RENDERBUFFERS.remove(renderbuffer);
        if (boundRenderbuffer == renderbuffer) boundRenderbuffer = 0;
    }

    public static void renderbufferStorage(int target, int internalFormat, int width, int height) {
        if (boundRenderbuffer <= 0) return;
        RenderbufferState rbo = RENDERBUFFERS.computeIfAbsent(boundRenderbuffer, RenderbufferState::new);
        rbo.internalFormat = internalFormat;
        rbo.width = Math.max(1, width);
        rbo.height = Math.max(1, height);
    }

    public static void framebufferRenderbuffer(int target, int attachment, int rbTarget, int renderbuffer) {
        int fboId = (target == GL_READ_FRAMEBUFFER) ? boundReadFbo : boundDrawFbo;
        if (fboId <= 0) return;
        FramebufferState fb = FRAMEBUFFERS.computeIfAbsent(fboId, FramebufferState::new);
        if (attachment == GL_DEPTH_ATTACHMENT) {
            fb.depthRboId = renderbuffer;
            RenderbufferState rbo = RENDERBUFFERS.get(renderbuffer);
            if (rbo != null && rbo.width > 0 && rbo.height > 0) {
                fb.width = rbo.width;
                fb.height = rbo.height;
            }
        }
    }

    public static void framebufferTexture2D(int target, int attachment, int textarget, int texture, int level) {
        int fboId = (target == GL_READ_FRAMEBUFFER) ? boundReadFbo : boundDrawFbo;
        if (fboId <= 0 || texture <= 0) return;
        FramebufferState fb = FRAMEBUFFERS.computeIfAbsent(fboId, FramebufferState::new);
        if (attachment == GL_COLOR_ATTACHMENT0) {
            fb.colorTexId = texture;
            VulkanTextureManager tm = VulkanTextureManager.getInstance();
            int tw = tm.getTextureWidth(texture);
            int th = tm.getTextureHeight(texture);
            if (tw > 0 && th > 0) {
                fb.width = tw;
                fb.height = th;
            }
            if (!isMainScreenFbo(fboId) && fb.width > 0 && fb.height > 0) {
                tm.prepareOffscreenRenderTargetTexture(texture, fb.width, fb.height);
            }
        } else if (attachment == GL_DEPTH_ATTACHMENT) {
            fb.depthTexId = texture;
        }
    }

    public static void viewport(int x, int y, int width, int height) {
        viewportX = x;
        viewportY = y;
        if (width > 0 && height > 0) {
            viewportW = width;
            viewportH = height;
        }
    }

    public static int getViewportX() {
        return viewportX;
    }

    public static int getViewportY() {
        return viewportY;
    }

    public static int getViewportWidth() {
        return viewportW;
    }

    public static int getViewportHeight() {
        return viewportH;
    }

    public static void clearColor(float r, float g, float b, float a) {
        clearR = r;
        clearG = g;
        clearB = b;
        clearA = a;
    }

    public static void clearDepth(double depth) {
        clearDepth = depth;
    }

    public static double getClearDepth() {
        return clearDepth;
    }

    public static int nextOffscreenOpSeq() {
        return OFFSCREEN_OP_SEQ.getAndIncrement();
    }

    public static void recordColorClearIfOffscreen() {
        int texId = getActiveOffscreenColorTexId();
        if (texId > 0) {
            int seq = OFFSCREEN_OP_SEQ.getAndIncrement();
            synchronized (PENDING_CLEARS) {
                PENDING_CLEARS.add(new PendingOffscreenClear(seq, texId, clearR, clearG, clearB, clearA));
            }
        }
    }

    public static void blitFramebuffer(
            int srcX0, int srcY0, int srcX1, int srcY1,
            int dstX0, int dstY0, int dstX1, int dstY1,
            int mask, int filter) {
        if ((mask & 0x4000 /* GL_COLOR_BUFFER_BIT */) == 0) return;
        FramebufferState srcFb = FRAMEBUFFERS.get(boundReadFbo);
        if (srcFb == null || srcFb.colorTexId <= 0 || isMainScreenFbo(boundReadFbo)) {
            return;
        }
        boolean toMain = (boundDrawFbo <= 0 || isMainScreenFbo(boundDrawFbo));
        int dstTexId = 0;
        if (!toMain) {
            FramebufferState dstFb = FRAMEBUFFERS.get(boundDrawFbo);
            if (dstFb == null || dstFb.colorTexId <= 0) return;
            dstTexId = dstFb.colorTexId;
            VulkanTextureManager tm = VulkanTextureManager.getInstance();
            int dw = Math.max(1, Math.max(dstFb.width, Math.abs(dstX1 - dstX0)));
            int dh = Math.max(1, Math.max(dstFb.height, Math.abs(dstY1 - dstY0)));
            tm.prepareOffscreenRenderTargetTexture(dstTexId, dw, dh);
        }
        int seq = OFFSCREEN_OP_SEQ.getAndIncrement();
        synchronized (PENDING_BLITS) {
            PENDING_BLITS.add(new PendingOffscreenBlit(
                    seq,
                    srcFb.colorTexId, srcX0, srcY0, srcX1, srcY1,
                    dstTexId, dstX0, dstY0, dstX1, dstY1,
                    filter == GL_LINEAR, toMain));
        }
    }

    public static int getActiveOffscreenColorTexId() {
        int fbo = boundDrawFbo;
        if (fbo <= 0 || isMainScreenFbo(fbo)) {
            return 0;
        }
        FramebufferState fb = FRAMEBUFFERS.get(fbo);
        if (fb == null || fb.colorTexId <= 0) {
            return 0;
        }
        VulkanTextureManager tm = VulkanTextureManager.getInstance();
        int targetW = fb.width > 0 ? fb.width : Math.max(1, viewportW);
        int targetH = fb.height > 0 ? fb.height : Math.max(1, viewportH);
        if (tm.getTextureWidth(fb.colorTexId) != targetW || tm.getTextureHeight(fb.colorTexId) != targetH) {
            tm.prepareOffscreenRenderTargetTexture(fb.colorTexId, targetW, targetH);
        }
        return fb.colorTexId;
    }

    private static boolean isMainScreenFbo(int fboId) {
        if (fboId <= 0) return true;
        try {
            var mc = net.minecraft.client.Minecraft.getInstance();
            if (mc != null && mc.getMainRenderTarget() != null) {
                return mc.getMainRenderTarget().frameBufferId == fboId;
            }
        } catch (Throwable ignored) {
        }
        return fboId == 1;
    }

    public static List<PendingOffscreenClear> drainPendingClears() {
        synchronized (PENDING_CLEARS) {
            if (PENDING_CLEARS.isEmpty()) return List.of();
            List<PendingOffscreenClear> copy = new ArrayList<>(PENDING_CLEARS);
            PENDING_CLEARS.clear();
            return copy;
        }
    }

    public static List<PendingOffscreenBlit> drainPendingBlits() {
        synchronized (PENDING_BLITS) {
            if (PENDING_BLITS.isEmpty()) return List.of();
            List<PendingOffscreenBlit> copy = new ArrayList<>(PENDING_BLITS);
            PENDING_BLITS.clear();
            return copy;
        }
    }

    public static void discardPendingOffscreenOps() {
        synchronized (PENDING_CLEARS) {
            PENDING_CLEARS.clear();
        }
        synchronized (PENDING_BLITS) {
            PENDING_BLITS.clear();
        }
        OFFSCREEN_OP_SEQ.set(0);
    }

    public static void useProgram(int program) {
        activeProgram = program;
    }

    public static int getActiveProgram() {
        return activeProgram;
    }

    public static void deleteProgram(int program) {
        PROGRAM_UNIFORM_LOCS.remove(program);
        if (activeProgram == program) activeProgram = 0;
    }

    public static int getUniformLocation(int program, CharSequence name) {
        if (name == null) return nextId();
        Map<String, Integer> locs = PROGRAM_UNIFORM_LOCS.computeIfAbsent(program, k -> new ConcurrentHashMap<>());
        return locs.computeIfAbsent(name.toString(), k -> nextId());
    }

    public static void setUniform1i(int location, int value) {
        UNIFORM_INTS.put(location, new int[]{value});
    }

    public static void setUniformInts(int location, IntBuffer values) {
        if (values == null) return;
        int rem = values.remaining();
        int[] arr = new int[rem];
        values.mark();
        values.get(arr);
        values.reset();
        UNIFORM_INTS.put(location, arr);
    }

    public static void setUniformFloats(int location, FloatBuffer values) {
        if (values == null) return;
        int rem = values.remaining();
        float[] arr = new float[rem];
        values.mark();
        values.get(arr);
        values.reset();
        UNIFORM_FLOATS.put(location, arr);
    }

    public static float[] getUniformFloats(int location) {
        return UNIFORM_FLOATS.get(location);
    }

    public static int[] getUniformInts(int location) {
        return UNIFORM_INTS.get(location);
    }

    public static final class FramebufferState {
        public final int fboId;
        public int colorTexId = 0;
        public int depthTexId = 0;
        public int depthRboId = 0;
        public int width = 0;
        public int height = 0;

        FramebufferState(int fboId) {
            this.fboId = fboId;
        }
    }

    public static final class RenderbufferState {
        public final int rboId;
        public int internalFormat = 0;
        public int width = 0;
        public int height = 0;

        RenderbufferState(int rboId) {
            this.rboId = rboId;
        }
    }

    public record PendingOffscreenBlit(
            int opSeq,
            int srcTexId, int sx0, int sy0, int sx1, int sy1,
            int dstTexId, int dx0, int dy0, int dx1, int dy1,
            boolean linearFilter, boolean toMainScreen
    ) {
    }

    public record PendingOffscreenClear(int opSeq, int texId, float r, float g, float b, float a) {
    }
}
