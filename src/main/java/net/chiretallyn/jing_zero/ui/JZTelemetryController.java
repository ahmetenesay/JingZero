package net.chiretallyn.jing_zero.ui;

import net.chiretallyn.glfw.GLFW;
import net.chiretallyn.glfw.GlfwLoader;
import net.chiretallyn.jing_zero.memory.TbbArena;
import net.minecraft.client.Minecraft;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/**
 * Coordinates the interactive CRT F3 Telemetry Overlay:
 * <ul>
 *   <li>Top-to-bottom CRT frame slide + inverse-fade glass ease-in ({@link #getCrtSlideProgress()}, {@link #getGlassFadeInAlpha()}).</li>
 *   <li>Hold-{@code Alt} cursor unlock inside F3 without disturbing camera look or world interaction.</li>
 *   <li>Hitboxes &amp; two-phase transitions for expanding the 4 top-right hardware graphs into Task-Manager detail views.</li>
 *   <li>{@code ESC} close back to main F3 overlay with smooth fade-out.</li>
 * </ul>
 */
public final class JZTelemetryController {

    public static final int CARD_CPU = 0;
    public static final int CARD_MEMORY = 1;
    public static final int CARD_GPU = 2;
    public static final int CARD_DISK = 3;
    // Hitbox arrays updated each render pass by TelemetryOverlay (left, top, right, bottom)
    private static final float[][] cardBounds = new float[4][4];
    private static final float[] pill0Bounds = new float[4];
    private static final float[] pill1Bounds = new float[4];
    private static final float[] pill3Bounds = new float[4];
    private static final float[] backPillBounds = new float[4];
    private static final float[][] gpuEngineBounds = new float[4][4];
    private static final boolean[] gpuEngineBoundsActive = new boolean[4];
    private static final float[][] gpuSubPillBounds = new float[5][4];
    private static final boolean[] gpuSubPillActive = new boolean[5];
    private static volatile boolean targetF3Open = false;
    private static volatile float f3OpenProgress = 0.0f; // 0 = closed, 1 = open
    private static volatile int selectedCardIndex = -1;
    private static volatile boolean targetDetailOpen = false;
    private static volatile float detailProgress = 0.0f; // 0 = main 4-card view, 1 = expanded view
    // View modes: CPU (default = Mantiksal Cekirdekler + Kernel Times), GPU (default = Coklu Motorlar)
    private static volatile boolean cpuLogicalCoresMode = true;
    private static volatile boolean cpuKernelTimesEnabled = true;
    private static volatile boolean gpuMultiEngineMode = true;
    private static volatile int selectedGpuEngineIndex = -1; // -1 = all 4 engines (2x2), 0..3 = solo engine
    // Cursor release state while holding Alt in F3
    private static volatile boolean altCursorUnlocked = false;
    private static volatile float cursorPhysX = -1f;
    private static volatile float cursorPhysY = -1f;
    private static volatile int hoveredCardIndex = -1;
    private static volatile int hoveredPillIndex = -1; // 0 = mode0, 1 = mode1, 2 = back
    private static volatile int hoveredGpuEngineIndex = -1; // 0..3 engine card
    private static volatile int hoveredGpuSubPillIndex = -1; // 0..4 sub-tab (-1 = none)
    private static volatile boolean pill0Active = false;
    private static volatile boolean pill1Active = false;
    private static volatile boolean pill3Active = false;
    private static volatile boolean backPillActive = false;

    private static long lastFrameNs = 0L;
    private static long lastRenderedOverlayFrameId = -1L;
    private static long currentFrameCounter = 0L;

    private JZTelemetryController() {
    }

    public static void beginRenderTick() {
        currentFrameCounter++;
    }

    public static void markOverlayRenderedThisFrame() {
        lastRenderedOverlayFrameId = currentFrameCounter;
    }

    public static boolean wasOverlayRenderedThisFrame() {
        return lastRenderedOverlayFrameId == currentFrameCounter;
    }

    /**
     * Called every frame to sync F3 open/close targets, Alt-cursor lock state, and animation curves.
     */
    public static void tick(boolean mcRenderDebug) {
        long now = System.nanoTime();
        float dt = (lastFrameNs == 0L) ? (1.0f / 60.0f) : Math.max(0.0005f, Math.min(0.05f, (now - lastFrameNs) * 1e-9f));
        lastFrameNs = now;

        targetF3Open = mcRenderDebug;
        if (targetF3Open) {
            f3OpenProgress = Math.min(1.0f, f3OpenProgress + dt / 0.42f);
        } else {
            f3OpenProgress = Math.max(0.0f, f3OpenProgress - dt / 0.30f);
            if (f3OpenProgress <= 0.001f) {
                f3OpenProgress = 0.0f;
                targetDetailOpen = false;
                detailProgress = 0.0f;
                selectedCardIndex = -1;
            }
        }

        if (targetDetailOpen && targetF3Open) {
            detailProgress = Math.min(1.0f, detailProgress + dt / 0.42f);
        } else {
            detailProgress = Math.max(0.0f, detailProgress - dt / 0.34f);
            if (detailProgress <= 0.001f && !targetDetailOpen) {
                detailProgress = 0.0f;
                selectedCardIndex = -1;
            }
        }

        syncAltCursorState();
    }

    private static void syncAltCursorState() {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.getWindow() == null) return;
        long winHandle = mc.getWindow().getWindow();
        if (winHandle == 0L) return;

        GlfwLoader.ensureLoaded();
        MemorySegment winSeg = MemorySegment.ofAddress(winHandle);
        boolean altPressed = net.chiretallyn.jing_zero.ffm.UniversalNativeFastBridge.isGlfwFastAvailable()
                ? (net.chiretallyn.jing_zero.ffm.UniversalNativeFastBridge.glfwGetKey(winHandle, GLFW.GLFW_KEY_LEFT_ALT()) == GLFW.GLFW_PRESS()
                || net.chiretallyn.jing_zero.ffm.UniversalNativeFastBridge.glfwGetKey(winHandle, GLFW.GLFW_KEY_RIGHT_ALT()) == GLFW.GLFW_PRESS())
                : (GLFW.glfwGetKey(winSeg, GLFW.GLFW_KEY_LEFT_ALT()) == GLFW.GLFW_PRESS()
                || GLFW.glfwGetKey(winSeg, GLFW.GLFW_KEY_RIGHT_ALT()) == GLFW.GLFW_PRESS());
        boolean wantUnlock = mc.screen == null && mc.level != null && targetF3Open && altPressed;

        if (wantUnlock != altCursorUnlocked) {
            altCursorUnlocked = wantUnlock;
            if (wantUnlock) {
                GLFW.glfwSetInputMode(winSeg, GLFW.GLFW_CURSOR(), GLFW.GLFW_CURSOR_NORMAL());
            } else if (mc.screen == null && mc.level != null && mc.mouseHandler != null) {
                mc.mouseHandler.grabMouse();
            }
        }

        if (altCursorUnlocked) {
            double cursorX = 0.0;
            double cursorY = 0.0;
            try (Arena arena = TbbArena.ofConfined()) {
                MemorySegment px = arena.allocate(ValueLayout.JAVA_DOUBLE);
                MemorySegment py = arena.allocate(ValueLayout.JAVA_DOUBLE);
                GLFW.glfwGetCursorPos(winSeg, px, py);
                cursorX = px.get(ValueLayout.JAVA_DOUBLE, 0);
                cursorY = py.get(ValueLayout.JAVA_DOUBLE, 0);
            }
            int winW = Math.max(1, mc.getWindow().getScreenWidth());
            int winH = Math.max(1, mc.getWindow().getScreenHeight());
            int fbW = Math.max(1, mc.getWindow().getWidth());
            int fbH = Math.max(1, mc.getWindow().getHeight());
            cursorPhysX = (float) (cursorX * ((double) fbW / (double) winW));
            cursorPhysY = (float) (cursorY * ((double) fbH / (double) winH));
            updateHoverState(cursorPhysX, cursorPhysY);
        } else {
            cursorPhysX = -1f;
            cursorPhysY = -1f;
            hoveredCardIndex = -1;
            hoveredPillIndex = -1;
            hoveredGpuEngineIndex = -1;
            hoveredGpuSubPillIndex = -1;
        }
    }

    private static void updateHoverState(float x, float y) {
        hoveredGpuEngineIndex = -1;
        hoveredGpuSubPillIndex = -1;
        if (!targetDetailOpen && detailProgress <= 0.05f) {
            int found = -1;
            for (int i = 0; i < 4; i++) {
                if (contains(cardBounds[i], x, y)) {
                    found = i;
                    break;
                }
            }
            hoveredCardIndex = found;
            hoveredPillIndex = -1;
        } else if (targetDetailOpen && detailProgress >= 0.35f) {
            hoveredCardIndex = -1;
            if (backPillActive && contains(backPillBounds, x, y)) {
                hoveredPillIndex = 2;
            } else if (pill0Active && contains(pill0Bounds, x, y)) {
                hoveredPillIndex = 0;
            } else if (pill1Active && contains(pill1Bounds, x, y)) {
                hoveredPillIndex = 1;
            } else if (pill3Active && contains(pill3Bounds, x, y)) {
                hoveredPillIndex = 3;
            } else {
                hoveredPillIndex = -1;
                if (selectedCardIndex == CARD_GPU && gpuMultiEngineMode) {
                    for (int s = 0; s < 5; s++) {
                        if (gpuSubPillActive[s] && contains(gpuSubPillBounds[s], x, y)) {
                            hoveredGpuSubPillIndex = s;
                            break;
                        }
                    }
                    if (hoveredGpuSubPillIndex < 0) {
                        for (int e = 0; e < 4; e++) {
                            if (gpuEngineBoundsActive[e] && contains(gpuEngineBounds[e], x, y)) {
                                hoveredGpuEngineIndex = e;
                                break;
                            }
                        }
                    }
                }
            }
        } else {
            hoveredCardIndex = -1;
            hoveredPillIndex = -1;
        }
    }

    public static boolean isAltCursorUnlocked() {
        return altCursorUnlocked;
    }

    public static boolean shouldRenderOverlay() {
        return targetF3Open || f3OpenProgress > 0.001f;
    }

    public static float getF3OpenProgress() {
        return f3OpenProgress;
    }

    /**
     * Top-to-bottom frame slide curve: smooth cubic ease-out.
     */
    public static float getCrtSlideProgress() {
        return easeOutCubic(f3OpenProgress);
    }

    /**
     * Inverse fade-in alpha for interior glass items after frame slides in.
     */
    public static float getGlassFadeInAlpha() {
        float t = smoothstep(0.18f, 1.0f, f3OpenProgress);
        return t * t;
    }

    public static int getSelectedCardIndex() {
        return selectedCardIndex;
    }

    public static boolean isTargetDetailOpen() {
        return targetDetailOpen;
    }

    public static float getDetailProgress() {
        return detailProgress;
    }

    /**
     * Phase 1: all non-clicked glass items fade out smoothly over detailProgress [0..0.35].
     */
    public static float getOtherGlassItemsAlpha() {
        if (selectedCardIndex < 0) return 1.0f;
        float t = Math.max(0.0f, Math.min(1.0f, detailProgress / 0.35f));
        return 1.0f - easeOutCubic(t);
    }

    /**
     * Phase 2: selected card rectangle smoothly expands over detailProgress [0.25..1.0].
     */
    public static float getSelectedExpandLerp() {
        if (selectedCardIndex < 0) return 0.0f;
        float t = Math.max(0.0f, Math.min(1.0f, (detailProgress - 0.25f) / 0.75f));
        return easeInOutCubic(t);
    }

    /**
     * Smooth fade out of compact mini-card text as the box expands.
     */
    public static float getMiniCardContentAlpha() {
        if (selectedCardIndex < 0) return 1.0f;
        return 1.0f - smoothstep(0.12f, 0.42f, detailProgress);
    }

    /**
     * Smooth fade in of Task-Manager detail view once the box opens into the glass.
     */
    public static float getDetailViewContentAlpha() {
        if (selectedCardIndex < 0) return 0.0f;
        return smoothstep(0.50f, 0.96f, detailProgress);
    }

    public static boolean isCpuLogicalCoresMode() {
        return cpuLogicalCoresMode;
    }

    public static boolean isCpuKernelTimesEnabled() {
        return cpuKernelTimesEnabled;
    }

    public static boolean isGpuMultiEngineMode() {
        return gpuMultiEngineMode;
    }

    public static int getSelectedGpuEngineIndex() {
        return selectedGpuEngineIndex;
    }

    public static int getHoveredGpuEngineIndex() {
        return hoveredGpuEngineIndex;
    }

    public static int getHoveredGpuSubPillIndex() {
        return hoveredGpuSubPillIndex;
    }

    public static int getHoveredCardIndex() {
        return hoveredCardIndex;
    }

    public static int getHoveredPillIndex() {
        return hoveredPillIndex;
    }

    public static void setCardBounds(int idx, float left, float top, float right, float bottom) {
        if (idx < 0 || idx >= 4) return;
        cardBounds[idx][0] = left;
        cardBounds[idx][1] = top;
        cardBounds[idx][2] = right;
        cardBounds[idx][3] = bottom;
    }

    public static void clearDetailPills() {
        pill0Active = false;
        pill1Active = false;
        pill3Active = false;
        backPillActive = false;
        for (int i = 0; i < 4; i++) gpuEngineBoundsActive[i] = false;
        for (int i = 0; i < 5; i++) gpuSubPillActive[i] = false;
    }

    public static void setGpuEngineBounds(int engineIdx, float left, float top, float right, float bottom) {
        if (engineIdx < 0 || engineIdx >= 4) return;
        gpuEngineBounds[engineIdx][0] = left;
        gpuEngineBounds[engineIdx][1] = top;
        gpuEngineBounds[engineIdx][2] = right;
        gpuEngineBounds[engineIdx][3] = bottom;
        gpuEngineBoundsActive[engineIdx] = true;
    }

    public static void setGpuSubPillBounds(int subIdx, float left, float top, float right, float bottom) {
        if (subIdx < 0 || subIdx >= 5) return;
        gpuSubPillBounds[subIdx][0] = left - 2f;
        gpuSubPillBounds[subIdx][1] = top - 2f;
        gpuSubPillBounds[subIdx][2] = right + 2f;
        gpuSubPillBounds[subIdx][3] = bottom + 2f;
        gpuSubPillActive[subIdx] = true;
    }

    public static void setPillBounds(int pillIdx, float left, float top, float right, float bottom) {
        float pad = 3.0f;
        if (pillIdx == 0) {
            pill0Bounds[0] = left - pad;
            pill0Bounds[1] = top - pad;
            pill0Bounds[2] = right + pad;
            pill0Bounds[3] = bottom + pad;
            pill0Active = true;
        } else if (pillIdx == 1) {
            pill1Bounds[0] = left - pad;
            pill1Bounds[1] = top - pad;
            pill1Bounds[2] = right + pad;
            pill1Bounds[3] = bottom + pad;
            pill1Active = true;
        } else if (pillIdx == 2) {
            backPillBounds[0] = left - pad;
            backPillBounds[1] = top - pad;
            backPillBounds[2] = right + pad;
            backPillBounds[3] = bottom + pad;
            backPillActive = true;
        } else if (pillIdx == 3) {
            pill3Bounds[0] = left - pad;
            pill3Bounds[1] = top - pad;
            pill3Bounds[2] = right + pad;
            pill3Bounds[3] = bottom + pad;
            pill3Active = true;
        }
    }

    /**
     * Handles left mouse click when Alt cursor mode is active inside F3. Returns true if consumed.
     */
    public static boolean handleMousePress(int button, int action) {
        if (!altCursorUnlocked || action != GLFW.GLFW_PRESS() || button != GLFW.GLFW_MOUSE_BUTTON_LEFT()) {
            return altCursorUnlocked;
        }
        float x = cursorPhysX;
        float y = cursorPhysY;
        if (!targetDetailOpen && detailProgress <= 0.15f) {
            for (int i = 0; i < 4; i++) {
                if (contains(cardBounds[i], x, y)) {
                    selectedCardIndex = i;
                    targetDetailOpen = true;
                    return true;
                }
            }
        } else if (targetDetailOpen && detailProgress >= 0.35f) {
            if (backPillActive && contains(backPillBounds, x, y)) {
                targetDetailOpen = false;
                return true;
            }
            if (selectedCardIndex == CARD_CPU) {
                if (pill0Active && contains(pill0Bounds, x, y)) {
                    cpuLogicalCoresMode = false;
                    return true;
                }
                if (pill1Active && contains(pill1Bounds, x, y)) {
                    cpuLogicalCoresMode = true;
                    return true;
                }
                if (pill3Active && contains(pill3Bounds, x, y)) {
                    cpuKernelTimesEnabled = !cpuKernelTimesEnabled;
                    return true;
                }
            } else if (selectedCardIndex == CARD_GPU) {
                if (pill0Active && contains(pill0Bounds, x, y)) {
                    gpuMultiEngineMode = false;
                    selectedGpuEngineIndex = -1;
                    return true;
                }
                if (pill1Active && contains(pill1Bounds, x, y)) {
                    gpuMultiEngineMode = true;
                    selectedGpuEngineIndex = -1;
                    return true;
                }
                if (gpuMultiEngineMode) {
                    for (int s = 0; s < 5; s++) {
                        if (gpuSubPillActive[s] && contains(gpuSubPillBounds[s], x, y)) {
                            selectedGpuEngineIndex = s - 1; // 0 -> -1 (All), 1..4 -> 0..3
                            return true;
                        }
                    }
                    for (int e = 0; e < 4; e++) {
                        if (gpuEngineBoundsActive[e] && contains(gpuEngineBounds[e], x, y)) {
                            selectedGpuEngineIndex = (selectedGpuEngineIndex == e) ? -1 : e;
                            return true;
                        }
                    }
                }
            }
        }
        return true;
    }

    /**
     * Handles ESC key press inside F3. Returns true if an expanded detail view was closed cleanly.
     */
    public static boolean handleEscapeKey() {
        Minecraft mc = Minecraft.getInstance();
        if (mc != null && mc.screen == null && targetF3Open && (targetDetailOpen || detailProgress > 0.01f)) {
            targetDetailOpen = false;
            return true;
        }
        return false;
    }

    public static void openCardForTest(int idx) {
        targetF3Open = true;
        f3OpenProgress = 1.0f;
        selectedCardIndex = idx;
        targetDetailOpen = true;
        detailProgress = 1.0f;
    }

    private static boolean contains(float[] rect, float x, float y) {
        return x >= rect[0] && x <= rect[2] && y >= rect[1] && y <= rect[3];
    }

    private static float easeOutCubic(float t) {
        float inv = 1.0f - Math.max(0.0f, Math.min(1.0f, t));
        return 1.0f - inv * inv * inv;
    }

    private static float easeInOutCubic(float t) {
        float x = Math.max(0.0f, Math.min(1.0f, t));
        return x < 0.5f ? 4.0f * x * x * x : 1.0f - (float) Math.pow(-2.0 * x + 2.0, 3.0) / 2.0f;
    }

    private static float smoothstep(float e0, float e1, float x) {
        float t = Math.max(0.0f, Math.min(1.0f, (x - e0) / (e1 - e0)));
        return t * t * (3.0f - 2.0f * t);
    }
}
