package net.chiretallyn.jing_zero.forge.mixin;

import com.mojang.datafixers.util.Pair;
import net.chiretallyn.jing_zero.world.math.MklWorldMath;
import net.minecraft.world.level.biome.Climate;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;

/**
 * Accelerates 7-dimensional climate parameter-box fitness search in {@link Climate.ParameterList}
 * via Intel oneMKL FP64 VML SoA buffers ({@link MklWorldMath#findClosestClimateIndex}).
 */
@Mixin(value = Climate.ParameterList.class, remap = false)
public abstract class ClimateParameterListMixin<T> {

    @Shadow(aliases = {"f_186846_", "values"})
    @Final
    private List<Pair<Climate.ParameterPoint, T>> values;

    @Unique private volatile boolean jz$compiled = false;
    @Unique private double[] jz$minParams;
    @Unique private double[] jz$maxParams;
    @Unique private double[] jz$offsetSq;
    @Unique private Object[] jz$payloads;

    @Unique
    private void jz$ensureCompiled() {
        if (jz$compiled) return;
        synchronized (this) {
            if (jz$compiled) return;
            int n = values.size();
            double[] mins = new double[6 * n];
            double[] maxs = new double[6 * n];
            double[] offSq = new double[n];
            Object[] payloads = new Object[n];
            for (int i = 0; i < n; i++) {
                Pair<Climate.ParameterPoint, T> pair = values.get(i);
                Climate.ParameterPoint pp = pair.getFirst();
                mins[0 * n + i] = pp.temperature().min();
                maxs[0 * n + i] = pp.temperature().max();
                mins[1 * n + i] = pp.humidity().min();
                maxs[1 * n + i] = pp.humidity().max();
                mins[2 * n + i] = pp.continentalness().min();
                maxs[2 * n + i] = pp.continentalness().max();
                mins[3 * n + i] = pp.erosion().min();
                maxs[3 * n + i] = pp.erosion().max();
                mins[4 * n + i] = pp.depth().min();
                maxs[4 * n + i] = pp.depth().max();
                mins[5 * n + i] = pp.weirdness().min();
                maxs[5 * n + i] = pp.weirdness().max();
                double off = pp.offset();
                offSq[i] = off * off;
                payloads[i] = pair.getSecond();
            }
            this.jz$minParams = mins;
            this.jz$maxParams = maxs;
            this.jz$offsetSq = offSq;
            this.jz$payloads = payloads;
            this.jz$compiled = true;
        }
    }

    @SuppressWarnings("unchecked")
    @Inject(method = {"findValueBruteForce", "m_204254_"}, at = @At("HEAD"), cancellable = true)
    private void onFindValueBruteForce(Climate.TargetPoint target, CallbackInfoReturnable<T> cir) {
        if (values == null || values.isEmpty()) return;
        jz$ensureCompiled();
        int idx = MklWorldMath.findClosestClimateIndex(
                jz$minParams, jz$maxParams, jz$offsetSq, jz$payloads.length,
                target.temperature(), target.humidity(), target.continentalness(),
                target.erosion(), target.depth(), target.weirdness());
        if (idx >= 0) {
            cir.setReturnValue((T) jz$payloads[idx]);
        }
    }

    @SuppressWarnings("unchecked")
    @Inject(method = {"findValue", "m_204252_"}, at = @At("HEAD"), cancellable = true)
    private void onFindValueSmallTable(Climate.TargetPoint target, CallbackInfoReturnable<T> cir) {
        // For compact parameter lists (e.g. Nether, End, modded biomes <= 64 entries), flat MKL SIMD beats RTree pointer chasing
        if (values == null || values.isEmpty() || values.size() > 64) return;
        jz$ensureCompiled();
        int idx = MklWorldMath.findClosestClimateIndex(
                jz$minParams, jz$maxParams, jz$offsetSq, jz$payloads.length,
                target.temperature(), target.humidity(), target.continentalness(),
                target.erosion(), target.depth(), target.weirdness());
        if (idx >= 0) {
            cir.setReturnValue((T) jz$payloads[idx]);
        }
    }
}
