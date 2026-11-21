package net.chiretallyn.jing_zero.forge.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.levelgen.feature.FeaturePlaceContext;
import net.minecraft.world.level.levelgen.feature.OreFeature;
import net.minecraft.world.level.levelgen.feature.configurations.OreConfiguration;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Prevents 32-bit integer overflow infinite loops in {@link OreFeature} when generating
 * chunks near {@link Integer#MAX_VALUE} / {@link Integer#MIN_VALUE} during extreme
 * coordinate teleportation (e.g. quadrillion $10^{15}$ blocks).
 */
@Mixin(value = OreFeature.class, remap = false)
public abstract class OreFeatureMixin {

    @Inject(method = {"place", "m_142674_"}, at = @At("HEAD"), cancellable = true)
    private void onPlace(FeaturePlaceContext<OreConfiguration> context, CallbackInfoReturnable<Boolean> cir) {
        BlockPos origin = context.origin();
        long x = origin.getX();
        long z = origin.getZ();
        long margin = Math.max(64L, (long) context.config().size * 2L + 16L);
        if (x - margin <= (long) Integer.MIN_VALUE || x + margin >= (long) Integer.MAX_VALUE
                || z - margin <= (long) Integer.MIN_VALUE || z + margin >= (long) Integer.MAX_VALUE) {
            cir.setReturnValue(false);
        }
    }

    @Inject(method = {"doPlace", "m_225171_"}, at = @At("HEAD"), cancellable = true)
    private void onDoPlace(
            WorldGenLevel level,
            RandomSource random,
            OreConfiguration config,
            double minX,
            double maxX,
            double minZ,
            double maxZ,
            double minY,
            double maxY,
            int pX,
            int pY,
            int pZ,
            int pWidth,
            int pHeight,
            CallbackInfoReturnable<Boolean> cir) {
        long lx = pX;
        long lz = pZ;
        long lw = Math.max(1L, pWidth);
        if (lx <= (long) Integer.MIN_VALUE || lx + lw >= (long) Integer.MAX_VALUE
                || lz <= (long) Integer.MIN_VALUE || lz + lw >= (long) Integer.MAX_VALUE) {
            cir.setReturnValue(false);
        }
    }
}
