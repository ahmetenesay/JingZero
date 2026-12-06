package net.chiretallyn.jing_zero.forge.mixin;

import com.mojang.blaze3d.platform.Monitor;
import com.mojang.blaze3d.platform.ScreenManager;
import com.mojang.blaze3d.platform.Window;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import net.chiretallyn.jing_zero.vulkan.PanamaGlfwBridge;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;

import javax.annotation.Nullable;

/**
 * Pure {@code @Overwrite} Mixin routing {@link ScreenManager} directly to {@link PanamaGlfwBridge}.
 */
@Mixin(value = ScreenManager.class, remap = false)
public abstract class ScreenManagerMixin {

    @Shadow
    @Final
    private Long2ObjectMap<Monitor> monitors;

    @Shadow
    @Nullable
    public abstract Monitor getMonitor(long monitor);

    /**
     * @author JingZero
     * @reason Find best monitor directly via Panama GLFW
     */
    @Overwrite(aliases = {"m_85276_"})
    @Nullable
    public Monitor findBestMonitor(Window window) {
        long wm = PanamaGlfwBridge.glfwGetWindowMonitor(window.getWindow());
        if (wm != 0L) {
            return this.getMonitor(wm);
        }
        int wx0 = window.getX();
        int wx1 = wx0 + window.getWidth();
        int wy0 = window.getY();
        int wy1 = wy0 + window.getHeight();
        int bestArea = -1;
        Monitor best = null;
        long primary = PanamaGlfwBridge.glfwGetPrimaryMonitor();
        for (Monitor m : this.monitors.values()) {
            int mx0 = m.getX();
            int mx1 = mx0 + m.getCurrentMode().getWidth();
            int my0 = m.getY();
            int my1 = my0 + m.getCurrentMode().getHeight();
            int ix0 = ScreenManager.clamp(wx0, mx0, mx1);
            int ix1 = ScreenManager.clamp(wx1, mx0, mx1);
            int iy0 = ScreenManager.clamp(wy0, my0, my1);
            int iy1 = ScreenManager.clamp(wy1, my0, my1);
            int area = Math.max(0, ix1 - ix0) * Math.max(0, iy1 - iy0);
            if (area > bestArea) {
                best = m;
                bestArea = area;
            } else if (area == bestArea && primary == m.getMonitor()) {
                best = m;
            }
        }
        return best;
    }

    /**
     * @author JingZero
     * @reason Clear monitor callback directly via Panama GLFW
     */
    @Overwrite(aliases = {"m_85275_"})
    public void shutdown() {
        PanamaGlfwBridge.glfwSetMonitorCallback(null);
    }
}
