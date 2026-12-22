package me.steinborn.lazydfu.mixin;

import net.minecraft.SharedConstants;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;

@Mixin(value = SharedConstants.class, remap = false)
public class SharedConstantsMixin {
    /**
     * @author Andrew Steinborn
     * @reason Disables any possibility of enabling DFU "optimizations"
     */
    @Overwrite(aliases = {"m_214358_"})
    public static void enableDataFixerOptimizations() {
        // Turn this method into a no-op.
    }
}
