package net.chiretallyn.jing_zero.forge.mixin;

import com.mojang.blaze3d.platform.Monitor;
import com.mojang.blaze3d.platform.VideoMode;
import net.chiretallyn.jing_zero.vulkan.PanamaGlfwBridge;
import org.lwjgl.glfw.GLFWVidMode;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;

import java.util.List;

/**
 * Pure {@code @Overwrite} Mixin routing {@link Monitor} directly to {@link PanamaGlfwBridge}.
 */
@Mixin(value = Monitor.class, remap = false)
public abstract class MonitorMixin {

    @Shadow
    @Final
    private long monitor;
    @Shadow
    @Final
    private List<VideoMode> videoModes;
    @Shadow
    private VideoMode currentMode;
    @Shadow
    private int x;
    @Shadow
    private int y;

    /**
     * @author JingZero
     * @reason Query monitor video modes and position directly via Panama GLFW
     */
    @Overwrite(aliases = {"m_84942_"})
    public void refreshVideoModes() {
        this.videoModes.clear();
        GLFWVidMode.Buffer buffer = PanamaGlfwBridge.glfwGetVideoModes(this.monitor);
        if (buffer != null) {
            int limit = PanamaGlfwBridge.getVideoModeBufferLimit(buffer);
            for (int i = limit - 1; i >= 0; --i) {
                PanamaGlfwBridge.positionVideoModeBuffer(buffer, i);
                VideoMode mode = new VideoMode(buffer);
                if (mode.getRedBits() >= 8 && mode.getGreenBits() >= 8 && mode.getBlueBits() >= 8) {
                    this.videoModes.add(mode);
                }
            }
        }
        int[] ax = new int[1];
        int[] ay = new int[1];
        PanamaGlfwBridge.glfwGetMonitorPos(this.monitor, ax, ay);
        this.x = ax[0];
        this.y = ay[0];
        GLFWVidMode cur = PanamaGlfwBridge.glfwGetVideoMode(this.monitor);
        if (cur != null) {
            this.currentMode = new VideoMode(cur);
        }
    }
}
