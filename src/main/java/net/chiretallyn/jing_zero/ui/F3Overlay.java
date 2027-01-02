package net.chiretallyn.jing_zero.ui;

import net.chiretallyn.jing_zero.vulkan.VulkanContext;
import net.chiretallyn.jing_zero.vulkan.VulkanDrawBridge;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.phys.BlockHitResult;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * JingZero Dual-Pane F3 Telemetry &amp; Live Hardware Monitor.
 * <p>
 * Decoupled 100 FPS Independent Async Context Architecture:
 * <ul>
 *   <li>The Minecraft Render Thread NEVER executes Skia rasterization; it only publishes a lightweight
 *       world/camera telemetry snapshot (~100 ns) and emits a single Vulkan quad composite call.</li>
 *   <li>An independent daemon context thread ({@code JingZero-F3-AsyncContext}, fixed 10 ms = 100 FPS)
 *       renders {@link TelemetryOverlay} into a double-buffered off-heap Panama staging ring and swaps the
 *       completed buffer lock-free for non-blocking Vulkan DMA upload on the next frame.</li>
 *   <li>All telemetry graphs, vector panels, and typography composite via a single
 *       {@link VulkanDrawBridge#recordSkiaTexturedQuad} call (ZERO Blaze3D, ZERO OpenGL).</li>
 * </ul>
 */
public class F3Overlay {

    public static final ResourceLocation FRAME_TEXTURE_ID = ResourceLocation.fromNamespaceAndPath("jing_zero", "textures/gui_f3/telemetry_frame.png");
    public static final ResourceLocation OVERLAY_TEXTURE_ID = ResourceLocation.fromNamespaceAndPath("jing_zero", "textures/gui_f3/telemetry_content.png");

    /**
     * Independent F3 Skia context cadence: 100 FPS (10 ms period), decoupled from main game FPS.
     */
    private static final long F3_CONTEXT_PERIOD_MS = 10L;
    private static final AtomicReference<TelemetryOverlay.TelemetryData> latestSnapshot = new AtomicReference<>(null);
    private static final AtomicBoolean overlayShouldRender = new AtomicBoolean(false);
    private static int currentW = 0;
    private static int currentH = 0;
    private static final Object LIFECYCLE_LOCK = new Object();
    private static volatile AsyncF3Bundle activeBundle;
    private static volatile SkiaTexture overlayTexture;
    private static volatile ScheduledExecutorService f3ContextExecutor;

    private static Block lastHitBlockRef = null;
    private static String lastHitBlockName = "None";

    private static void ensureAsyncContextStarted() {
        if (f3ContextExecutor == null) {
            synchronized (LIFECYCLE_LOCK) {
                if (f3ContextExecutor == null) {
                    ScheduledExecutorService exec = Executors.newSingleThreadScheduledExecutor(r -> {
                        Thread t = new Thread(() -> {
                            net.chiretallyn.jing_zero.threading.CpuThreadScheduler.pinCurrentThreadForBackground();
                            r.run();
                        }, "JingZero-F3-AsyncContext");
                        t.setDaemon(true);
                        t.setPriority(Thread.NORM_PRIORITY - 2);
                        return t;
                    });
                    exec.scheduleAtFixedRate(F3Overlay::runAsyncF3Tick, 0L, F3_CONTEXT_PERIOD_MS, TimeUnit.MILLISECONDS);
                    f3ContextExecutor = exec;
                }
            }
        }
    }

    private static void runAsyncF3Tick() {
        try {
            if (!overlayShouldRender.get()) {
                return;
            }
            AsyncF3Bundle bundle = activeBundle;
            TelemetryOverlay.TelemetryData snap = latestSnapshot.get();
            if (bundle == null || snap == null || bundle.closed.get()) {
                return;
            }
            bundle.rasterizeOnce(snap);
        } catch (Throwable ignored) {
        }
    }

    private static void ensureResolution(int physW, int physH) {
        if (activeBundle == null || overlayTexture == null || currentW != physW || currentH != physH) {
            synchronized (LIFECYCLE_LOCK) {
                if (activeBundle == null || overlayTexture == null || currentW != physW || currentH != physH) {
                    AsyncF3Bundle oldBundle = activeBundle;
                    SkiaTexture oldTex = overlayTexture;
                    activeBundle = null;

                    if (oldTex != null) {
                        try {
                            oldTex.close();
                        } catch (Throwable ignored) {
                        }
                    }

                    currentW = physW;
                    currentH = physH;
                    overlayTexture = new SkiaTexture(physW, physH);
                    activeBundle = new AsyncF3Bundle(physW, physH);

                    if (oldBundle != null) {
                        // Dispose outside Render Thread to prevent closing mid-Skia draw stall
                        Thread.ofVirtual().name("JingZero-F3-Cleanup").start(oldBundle::closeAsyncSafe);
                    }
                }
            }
        }
    }

    /**
     * Returns the current active {@link TelemetryOverlay} instance, or {@code null} if
     * it has not been initialised yet (before the first F3 render frame).
     */
    public static TelemetryOverlay getTelemetryOverlay() {
        AsyncF3Bundle b = activeBundle;
        return b != null ? b.overlay : null;
    }

    public static void render(GuiGraphics guiGraphics, Font font, int screenWidth, int screenHeight,
                              List<String> gameInfo, List<String> systemInfo) {
        Minecraft mc = Minecraft.getInstance();
        com.mojang.blaze3d.platform.Window window = mc.getWindow();
        if (window == null) return;

        int physW = window.getWidth();
        int physH = window.getHeight();
        if (physW <= 0 || physH <= 0) return;

        JZTelemetryController.tick(mc.options.renderDebug);
        boolean active = JZTelemetryController.shouldRenderOverlay();
        overlayShouldRender.set(active);
        if (!active) return;

        try {
            VulkanContext vkCtx = VulkanContext.getInstance();
            if (!vkCtx.isInitialized() && window.getWindow() != 0L) {
                vkCtx.init(window.getWindow(), physW, physH);
            }
        } catch (Throwable ignored) {
        }

        ensureResolution(physW, physH);
        ensureAsyncContextStarted();

        // 1. Publish lightweight TelemetryData snapshot for the independent 100 FPS async Skia thread
        TelemetryOverlay.TelemetryData data = new TelemetryOverlay.TelemetryData();
        data.screenWidth = physW;
        data.screenHeight = physH;
        data.physicalWidth = physW;
        data.physicalHeight = physH;
        data.fps = mc.getFps();

        if (gameInfo != null && !gameInfo.isEmpty()) data.gameInfo.addAll(gameInfo);
        if (systemInfo != null && !systemInfo.isEmpty()) data.systemInfo.addAll(systemInfo);

        LocalPlayer player = mc.player;
        ClientLevel level = mc.level;

        if (player != null && level != null) {
            data.playerX = player.getX();
            data.playerY = player.getY();
            data.playerZ = player.getZ();
            data.yaw = Math.toRadians(player.getYRot());
            data.pitch = Math.toRadians(player.getXRot());
            data.flyMode = player.getAbilities().flying;
            data.flySpeed = player.getAbilities().getFlyingSpeed();
            data.isSpectator = player.isSpectator();
            data.selectedSlot = player.getInventory().selected;
            data.chunkX = player.chunkPosition().x;
            data.chunkZ = player.chunkPosition().z;
            data.timeOfDay = (level.getDayTime() % 24000L) / 24000.0f;
            data.moonPhase = level.getMoonPhase() % 8;

            if (mc.hitResult instanceof BlockHitResult bHit && bHit.getType() == BlockHitResult.Type.BLOCK) {
                Block block = level.getBlockState(bHit.getBlockPos()).getBlock();
                if (block != lastHitBlockRef) {
                    lastHitBlockRef = block;
                    var key = net.minecraftforge.registries.ForgeRegistries.BLOCKS.getKey(block);
                    lastHitBlockName = key != null ? key.toString() : "None";
                }
                data.activeBlockName = lastHitBlockName;
            } else {
                data.activeBlockName = "None";
            }
        }
        latestSnapshot.set(data);

        // 2. Upload the latest completed async 100 FPS Skia buffer via non-blocking Vulkan DMA
        AsyncF3Bundle bundle = activeBundle;
        SkiaTexture tex = overlayTexture;
        if (bundle != null && tex != null) {
            long gen = bundle.readyGen.get();
            MemorySegment ready = bundle.readyBuffer.get();
            if (ready != null && gen != bundle.uploadedGen.get()) {
                tex.updateAndUpload(ready);
                bundle.uploadedGen.set(gen);
            }
        }

        // 3. Composite directly via Bare-Metal Vulkan quad (ZERO guiGraphics.blit, ZERO Blaze3D)
        if (tex != null && tex.isInitialized()) {
            if (guiGraphics != null) {
                guiGraphics.flush();
            }
            VulkanDrawBridge.getInstance().recordSkiaTexturedQuad(
                    tex.getVulkanTextureId(),
                    0.0f, 0.0f,
                    (float) screenWidth, (float) screenHeight,
                    screenWidth, screenHeight);
        }
    }

    public static void render(GuiGraphics guiGraphics, Font font, int screenWidth, int screenHeight) {
        render(guiGraphics, font, screenWidth, screenHeight, null, null);
    }

    private static final class AsyncF3Bundle {
        final int width;
        final int height;
        final long byteSize;
        final TelemetryOverlay overlay;
        final Arena stagingArena;
        final MemorySegment[] stagingBuffers;
        final AtomicInteger writeIndex = new AtomicInteger(0);
        final AtomicReference<MemorySegment> readyBuffer = new AtomicReference<>(null);
        final AtomicLong readyGen = new AtomicLong(0L);
        final AtomicLong uploadedGen = new AtomicLong(-1L);
        final AtomicBoolean closed = new AtomicBoolean(false);
        final Object workerExecLock = new Object();

        AsyncF3Bundle(int width, int height) {
            this.width = width;
            this.height = height;
            this.byteSize = (long) width * (long) height * 4L;
            this.overlay = new TelemetryOverlay(width, height);
            this.stagingArena = Arena.ofShared();
            this.stagingBuffers = new MemorySegment[]{
                    this.stagingArena.allocate(this.byteSize, 64),
                    this.stagingArena.allocate(this.byteSize, 64)
            };
        }

        void rasterizeOnce(TelemetryOverlay.TelemetryData snapshot) {
            if (closed.get() || snapshot == null) return;
            synchronized (workerExecLock) {
                if (closed.get()) return;
                overlay.renderOverlay(snapshot);
                int idx = writeIndex.getAndIncrement() & 1;
                MemorySegment dst = stagingBuffers[idx];
                if (overlay.copyPixelBufferTo(dst, byteSize)) {
                    readyBuffer.set(dst);
                    readyGen.incrementAndGet();
                }
            }
        }

        void closeAsyncSafe() {
            if (closed.compareAndSet(false, true)) {
                synchronized (workerExecLock) {
                    try {
                        overlay.close();
                    } catch (Throwable ignored) {
                    }
                    try {
                        stagingArena.close();
                    } catch (Throwable ignored) {
                    }
                }
            }
        }
    }
}
