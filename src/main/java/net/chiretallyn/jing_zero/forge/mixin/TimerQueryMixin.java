package net.chiretallyn.jing_zero.forge.mixin;

import com.mojang.blaze3d.systems.TimerQuery;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;

import java.util.Optional;

/**
 * <h1>TimerQueryMixin</h1>
 * Neutralizes legacy OpenGL timer queries under Pure Bare-Metal Vulkan 1.4.
 * Prevents {@link NullPointerException} from {@code GL.getCapabilities()} in {@code TimerQueryLazyLoader}.
 */
@Mixin(value = TimerQuery.class, remap = false)
public abstract class TimerQueryMixin {

    /**
     * @author JingZero
     * @reason Pure Vulkan timing mode (bypasses legacy OpenGL timer queries)
     */
    @Overwrite
    public static Optional<TimerQuery> getInstance() {
        return Optional.empty();
    }
}
