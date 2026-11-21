package net.chiretallyn.jing_zero.forge.mixin;

import net.chiretallyn.jing_zero.world.math.MklWorldMath;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.PotentialCalculator;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Arrays;

/**
 * Accelerates Minecraft's {@link PotentialCalculator} N-body Coulomb mob-spawn potential sum
 * using flat SoA primitive arrays and Intel oneMKL ({@code vdInvSqrt} + {@code cblas_ddot}).
 */
@Mixin(value = PotentialCalculator.class, remap = false)
public abstract class PotentialCalculatorMixin {

    @Unique private double[] jz$xs = new double[16];
    @Unique private double[] jz$ys = new double[16];
    @Unique private double[] jz$zs = new double[16];
    @Unique private double[] jz$charges = new double[16];
    @Unique private int jz$count = 0;

    @Inject(method = {"addCharge", "m_47192_"}, at = @At("HEAD"), cancellable = true)
    private void onAddCharge(BlockPos pos, double charge, CallbackInfo ci) {
        if (charge != 0.0D) {
            if (jz$count == jz$xs.length) {
                int next = jz$xs.length * 2;
                jz$xs = Arrays.copyOf(jz$xs, next);
                jz$ys = Arrays.copyOf(jz$ys, next);
                jz$zs = Arrays.copyOf(jz$zs, next);
                jz$charges = Arrays.copyOf(jz$charges, next);
            }
            jz$xs[jz$count] = pos.getX();
            jz$ys[jz$count] = pos.getY();
            jz$zs[jz$count] = pos.getZ();
            jz$charges[jz$count] = charge;
            jz$count++;
        }
        ci.cancel();
    }

    @Inject(method = {"getPotentialEnergyChange", "m_47195_"}, at = @At("HEAD"), cancellable = true)
    private void onGetPotentialEnergyChange(BlockPos pos, double charge, CallbackInfoReturnable<Double> cir) {
        cir.setReturnValue(MklWorldMath.computePotentialEnergyChange(
                jz$xs, jz$ys, jz$zs, jz$charges, jz$count,
                pos.getX(), pos.getY(), pos.getZ(), charge));
    }
}
