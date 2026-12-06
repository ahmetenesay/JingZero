package net.chiretallyn.jing_zero.forge.mixin;

import com.mojang.blaze3d.Blaze3D;
import net.chiretallyn.jing_zero.vulkan.PanamaGlfwBridge;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;

/**
 * Pure {@code @Overwrite} Mixin routing {@link Blaze3D#getTime()} directly to {@link PanamaGlfwBridge#glfwGetTime()}.
 */
@Mixin(value = Blaze3D.class, remap = false)
public abstract class Blaze3DMixin {

    /**
     * @author JingZero
     * @reason Route Blaze3D monotonic clock directly to Panama GLFW
     */
    @Overwrite
    public static double getTime() {
        return PanamaGlfwBridge.glfwGetTime();
    }
}
