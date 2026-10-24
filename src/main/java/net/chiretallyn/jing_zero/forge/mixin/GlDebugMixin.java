package net.chiretallyn.jing_zero.forge.mixin;

import com.mojang.blaze3d.platform.GlDebug;
import net.chiretallyn.jing_zero.NativeAPIEventHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;

import java.lang.foreign.MemorySegment;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;

/**
 * Bytecode patch for Minecraft's {@link GlDebug} subsystem.
 * <p>
 * Completely replaces legacy OpenGL error handling with JingZero's
 * {@link NativeAPIEventHandler}, silencing OpenGL crashes and routing all graphics
 * telemetry through pure Panama FFM and official brand colors.
 */
@Mixin(value = GlDebug.class, remap = false)
public class GlDebugMixin {

    /**
     * @author JingZero
     * @reason Intercept OpenGL debug logs and route directly through JingZero NativeAPIEventHandler
     */
    @Overwrite(aliases = {"printDebugLog"})
    private static void printDebugLog(int source, int type, int id, int severity, int length, long messagePtr, long userParam) {
        String msg = "OpenGL debug event [id=" + id + "]";
        if (messagePtr != 0L && length > 0) {
            try {
                byte[] bytes = new byte[length];
                MemorySegment seg = MemorySegment.ofAddress(messagePtr).reinterpret(length);
                MemorySegment.copy(seg, 0L, MemorySegment.ofArray(bytes), 0L, length);
                msg = new String(bytes, StandardCharsets.UTF_8).trim();
            } catch (Throwable t) {
                msg = "Failed reading message at 0x" + Long.toHexString(messagePtr);
            }
        }

        NativeAPIEventHandler.handleGlDebugError(id, type, severity, msg);
    }

    /**
     * @author JingZero
     * @reason Suppress OpenGL debug callback setup in bare-metal Vulkan mode
     */
    @Overwrite(aliases = {"enableDebugCallback"})
    public static void enableDebugCallback(int verbosity, boolean synchronous) {
        NativeAPIEventHandler.info(NativeAPIEventHandler.NativeAPI.VULKAN,
                "OpenGL KHR_debug callback suppressed (JingZero Bare-Metal Vulkan pipeline active).");
    }

    /**
     * @author JingZero
     * @reason Return empty message list or clean telemetry messages
     */
    @Overwrite(aliases = {"getLastOpenGlDebugMessages"})
    public static List<String> getLastOpenGlDebugMessages() {
        return Collections.emptyList();
    }
}
