package net.chiretallyn.jing_zero.memory;

import net.chiretallyn.jing_zero.ui.PanamaStbSkiaBridge;
import net.chiretallyn.jing_zero.vulkan.PanamaGlfwBridge;

/**
 * Pure telemetry summary for zero-LWJGL / zero-AWT Mixin execution.
 *
 * <p>All {@code com.mojang.*} and {@code net.minecraft.*} redirections are performed
 * strictly via SpongePowered Mixins ({@code @Redirect} / {@code @Overwrite}); zero
 * runtime {@code ClassFileTransformer} interception is used on Minecraft classes.
 */
public final class LwjglZeroGuard {

    private LwjglZeroGuard() {
    }

    public static String summary() {
        return "ZeroLwjglTelemetry[panamaGlfwCalls=" + PanamaGlfwBridge.getCallCount()
                + ", skiaFontCalls=" + PanamaStbSkiaBridge.getSkiaFontCallCount()
                + ", skiaImageCalls=" + PanamaStbSkiaBridge.getSkiaImageCallCount()
                + "]";
    }
}
