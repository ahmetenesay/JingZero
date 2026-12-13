package net.chiretallyn.jing_zero.forge.mixin;

import com.mojang.blaze3d.platform.InputConstants;
import org.spongepowered.asm.mixin.Mixin;

/**
 * Target marker mixin for {@link InputConstants.Type} enabling {@link JingZeroMixinPlugin}
 * to rewrite static {@code org.lwjgl.glfw.GLFW.glfwGetKeyName} calls directly to
 * {@link net.chiretallyn.jing_zero.vulkan.PanamaGlfwBridge#glfwGetKeyName(int, int)}.
 */
@Mixin(value = InputConstants.Type.class, remap = false)
public abstract class InputConstantsTypeMixin {
}
