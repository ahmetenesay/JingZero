package net.caffeinemc.lithium.mixin.shapes.precompute_shape_arrays;

import net.minecraft.world.phys.shapes.CubePointRange;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Replaces runtime division with precomputed reciprocal multiplication in {@link CubePointRange#getDouble(int)}.
 * Ported from CaffeineMC Lithium ({@code shapes/precompute_shape_arrays}, LGPLv3).
 */
@Mixin(value = CubePointRange.class, remap = false)
public class CubePointRangeMixin {
    @Shadow(aliases = {"f_82758_"})
    @Final
    private int parts;

    @Unique
    private double lithium$scale;

    @Inject(method = "<init>(I)V", at = @At("RETURN"))
    private void lithium$initScale(int sectionCount, CallbackInfo ci) {
        this.lithium$scale = 1.0D / this.parts;
    }

    /**
     * @author JellySquid / Lithium
     * @reason Replace double division with multiplication by precomputed inverse
     */
    @Overwrite
    public double getDouble(int position) {
        return position * this.lithium$scale;
    }
}
