package net.chiretallyn.jing_zero.forge.mixin;

import jdk.incubator.vector.FloatVector;
import jdk.incubator.vector.IntVector;
import jdk.incubator.vector.VectorOperators;
import jdk.incubator.vector.VectorSpecies;
import net.chiretallyn.jing_zero.math.AdaptiveVectorLaneSelector;
import net.minecraft.util.FastColor;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;

/**
 * Adaptive-Width Java Vector API ({@code jdk.incubator.vector}) Mixin for {@link FastColor.ARGB32}.
 * <p>
 * Uses strictly <b>128-bit ({@code SSE4.2 / NEON})</b> {@link AdaptiveVectorLaneSelector#INT_SPECIES_4}
 * and {@link AdaptiveVectorLaneSelector#FLOAT_SPECIES_4} — matching the 4 ARGB channels
 * {@code (A, R, G, B)} with <b>100% lane occupancy</b> and zero 256/512-bit register waste!
 */
@Mixin(value = FastColor.ARGB32.class, remap = false)
public abstract class FastColorSimdMixin {

    private static final VectorSpecies<Integer> INT4_SP = AdaptiveVectorLaneSelector.INT_SPECIES_4;
    private static final VectorSpecies<Float> FLOAT4_SP = AdaptiveVectorLaneSelector.FLOAT_SPECIES_4;
    private static final IntVector SHIFTS = IntVector.fromArray(INT4_SP, new int[]{24, 16, 8, 0}, 0);
    private static final IntVector MASK_FF = IntVector.broadcast(INT4_SP, 0xFF);
    private static final IntVector DIV_255_MUL = IntVector.broadcast(INT4_SP, 32897); // exact floor(x/255) for x in [0..65025]: (x * 32897) >>> 23
    private static final ThreadLocal<int[]> SCRATCH_INT = ThreadLocal.withInitial(() -> new int[4]);

    /**
     * @author JingZero
     * @reason Exact 128-bit 4-lane ARGB32 channel multiply (100% SSE4.2/NEON occupancy, division-free)
     */
    @Overwrite(aliases = {"m_13657_"})
    public static int multiply(int packedA, int packedB) {
        IntVector va = IntVector.broadcast(INT4_SP, packedA).lanewise(VectorOperators.LSHR, SHIFTS).and(MASK_FF);
        IntVector vb = IntVector.broadcast(INT4_SP, packedB).lanewise(VectorOperators.LSHR, SHIFTS).and(MASK_FF);
        // Exact integer division by 255 for all products p in [0..65025]: (p * 32897) >>> 23 == p / 255
        IntVector res = va.mul(vb).mul(DIV_255_MUL).lanewise(VectorOperators.LSHR, 23);
        int[] out = SCRATCH_INT.get();
        res.intoArray(out, 0);
        return (out[0] << 24) | (out[1] << 16) | (out[2] << 8) | out[3];
    }

    /**
     * @author JingZero
     * @reason Exact 128-bit 4-lane ARGB32 linear channel interpolation (100% SSE4.2/NEON occupancy)
     */
    @Overwrite(aliases = {"m_269105_"})
    public static int lerp(float delta, int min, int max) {
        IntVector va = IntVector.broadcast(INT4_SP, min).lanewise(VectorOperators.LSHR, SHIFTS).and(MASK_FF);
        IntVector vb = IntVector.broadcast(INT4_SP, max).lanewise(VectorOperators.LSHR, SHIFTS).and(MASK_FF);
        FloatVector fDiff = (FloatVector) vb.sub(va).convert(VectorOperators.I2F, 0);
        FloatVector prod = fDiff.mul(delta);
        IntVector trunc = (IntVector) prod.convert(VectorOperators.F2I, 0);
        FloatVector truncF = (FloatVector) trunc.convert(VectorOperators.I2F, 0);
        IntVector step = trunc.sub(1, prod.lt(truncF).cast(INT4_SP));
        IntVector outVec = va.add(step);
        int[] out = SCRATCH_INT.get();
        outVec.intoArray(out, 0);
        return ((out[0] & 0xFF) << 24) | ((out[1] & 0xFF) << 16) | ((out[2] & 0xFF) << 8) | (out[3] & 0xFF);
    }
}
