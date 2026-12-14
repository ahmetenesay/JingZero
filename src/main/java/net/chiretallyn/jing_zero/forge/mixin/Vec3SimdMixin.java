package net.chiretallyn.jing_zero.forge.mixin;

import jdk.incubator.vector.DoubleVector;
import jdk.incubator.vector.VectorMask;
import jdk.incubator.vector.VectorOperators;
import jdk.incubator.vector.VectorSpecies;
import net.chiretallyn.jing_zero.math.AdaptiveVectorLaneSelector;
import net.chiretallyn.jing_zero.safety.NaNForbidEngine;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;

/**
 * Adaptive-Width Java Vector API ({@code jdk.incubator.vector}) Mixin for {@link Vec3}.
 * <p>
 * Selects strictly {@code 256-bit} ({@code AVX2}: 4 FP64 lanes, 75% occupancy in 1 YMM register)
 * or {@code 128-bit} ({@code SSE4.2/NEON}) via {@link AdaptiveVectorLaneSelector#DOUBLE_SPECIES_VEC3}
 * — NEVER wasting 512-bit ZMM registers on 3-component vectors — with zero-allocation ThreadLocal
 * scratch buffers and {@link NaNForbidEngine} hygiene.
 */
@Mixin(value = Vec3.class, remap = false)
public abstract class Vec3SimdMixin {

    private static final VectorSpecies<Double> VEC3_SP = AdaptiveVectorLaneSelector.DOUBLE_SPECIES_VEC3;
    private static final boolean USE_4_LANE = VEC3_SP.length() >= 4;
    private static final VectorMask<Double> MASK_XYZ = USE_4_LANE
            ? VectorMask.fromValues(VEC3_SP, true, true, true, false)
            : null;
    private static final ThreadLocal<double[]> SCRATCH = ThreadLocal.withInitial(() -> new double[12]);

    @Shadow(aliases = {"f_82479_"})
    @Final
    public double x;

    @Shadow(aliases = {"f_82480_"})
    @Final
    public double y;

    @Shadow(aliases = {"f_82481_"})
    @Final
    public double z;

    /**
     * @author JingZero
     * @reason Adaptive 256/128-bit Vector API FMA dot product (zero 512-bit waste)
     */
    @Overwrite(aliases = {"m_82526_"})
    public double dot(Vec3 other) {
        if (USE_4_LANE) {
            double[] buf = SCRATCH.get();
            buf[0] = this.x;
            buf[1] = this.y;
            buf[2] = this.z;
            buf[3] = 0.0;
            buf[4] = other.x;
            buf[5] = other.y;
            buf[6] = other.z;
            buf[7] = 0.0;
            DoubleVector va = DoubleVector.fromArray(VEC3_SP, buf, 0);
            DoubleVector vb = DoubleVector.fromArray(VEC3_SP, buf, 4);
            double res = va.mul(vb).reduceLanes(VectorOperators.ADD, MASK_XYZ);
            return NaNForbidEngine.flushSubnormalAndNegZero(res);
        }
        double res = Math.fma(this.x, other.x, Math.fma(this.y, other.y, this.z * other.z));
        return NaNForbidEngine.flushSubnormalAndNegZero(res);
    }

    /**
     * @author JingZero
     * @reason Adaptive 256/128-bit Vector API normalize with NaN/zero guard
     */
    @Overwrite(aliases = {"m_82541_"})
    public Vec3 normalize() {
        if (USE_4_LANE) {
            double[] buf = SCRATCH.get();
            buf[0] = this.x;
            buf[1] = this.y;
            buf[2] = this.z;
            buf[3] = 0.0;
            DoubleVector v = DoubleVector.fromArray(VEC3_SP, buf, 0);
            double lenSq = v.mul(v).reduceLanes(VectorOperators.ADD, MASK_XYZ);
            if (lenSq < 1.0E-8 || !Double.isFinite(lenSq)) {
                return Vec3.ZERO;
            }
            double invLen = 1.0 / Math.sqrt(lenSq);
            v.mul(invLen).intoArray(buf, 8);
            return new Vec3(
                    NaNForbidEngine.flushSubnormalAndNegZero(buf[8]),
                    NaNForbidEngine.flushSubnormalAndNegZero(buf[9]),
                    NaNForbidEngine.flushSubnormalAndNegZero(buf[10]));
        }
        double lenSq = Math.fma(this.x, this.x, Math.fma(this.y, this.y, this.z * this.z));
        if (lenSq < 1.0E-8 || !Double.isFinite(lenSq)) {
            return Vec3.ZERO;
        }
        double inv = 1.0 / Math.sqrt(lenSq);
        return new Vec3(this.x * inv, this.y * inv, this.z * inv);
    }

    /**
     * @author JingZero
     * @reason Adaptive 256/128-bit Vector API FMA cross product
     */
    @Overwrite(aliases = {"m_82537_"})
    public Vec3 cross(Vec3 other) {
        if (USE_4_LANE) {
            double[] buf = SCRATCH.get();
            // (y, z, x) * (oz, ox, oy) - (z, x, y) * (oy, oz, ox)
            buf[0] = this.y;
            buf[1] = this.z;
            buf[2] = this.x;
            buf[3] = 0.0;
            buf[4] = other.z;
            buf[5] = other.x;
            buf[6] = other.y;
            buf[7] = 0.0;
            DoubleVector pos = DoubleVector.fromArray(VEC3_SP, buf, 0)
                    .mul(DoubleVector.fromArray(VEC3_SP, buf, 4));
            buf[0] = this.z;
            buf[1] = this.x;
            buf[2] = this.y;
            buf[3] = 0.0;
            buf[4] = other.y;
            buf[5] = other.z;
            buf[6] = other.x;
            buf[7] = 0.0;
            DoubleVector neg = DoubleVector.fromArray(VEC3_SP, buf, 0)
                    .mul(DoubleVector.fromArray(VEC3_SP, buf, 4));
            pos.sub(neg).intoArray(buf, 8);
            return new Vec3(
                    NaNForbidEngine.flushSubnormalAndNegZero(buf[8]),
                    NaNForbidEngine.flushSubnormalAndNegZero(buf[9]),
                    NaNForbidEngine.flushSubnormalAndNegZero(buf[10]));
        }
        return new Vec3(
                Math.fma(this.y, other.z, -this.z * other.y),
                Math.fma(this.z, other.x, -this.x * other.z),
                Math.fma(this.x, other.y, -this.y * other.x));
    }

    /**
     * @author JingZero
     * @reason Adaptive 256/128-bit Vector API FMA linear interpolation
     */
    @Overwrite(aliases = {"m_165921_"})
    public Vec3 lerp(Vec3 to, double delta) {
        if (USE_4_LANE) {
            double[] buf = SCRATCH.get();
            buf[0] = this.x;
            buf[1] = this.y;
            buf[2] = this.z;
            buf[3] = 0.0;
            buf[4] = to.x;
            buf[5] = to.y;
            buf[6] = to.z;
            buf[7] = 0.0;
            DoubleVector va = DoubleVector.fromArray(VEC3_SP, buf, 0);
            DoubleVector vb = DoubleVector.fromArray(VEC3_SP, buf, 4);
            vb.sub(va).fma(DoubleVector.broadcast(VEC3_SP, delta), va).intoArray(buf, 8);
            return new Vec3(buf[8], buf[9], buf[10]);
        }
        return new Vec3(
                Math.fma(delta, to.x - this.x, this.x),
                Math.fma(delta, to.y - this.y, this.y),
                Math.fma(delta, to.z - this.z, this.z));
    }

    /**
     * @author JingZero
     * @reason Adaptive 256/128-bit Vector API distanceToSqr
     */
    @Overwrite(aliases = {"m_82557_"})
    public double distanceToSqr(Vec3 other) {
        if (USE_4_LANE) {
            double[] buf = SCRATCH.get();
            buf[0] = other.x;
            buf[1] = other.y;
            buf[2] = other.z;
            buf[3] = 0.0;
            buf[4] = this.x;
            buf[5] = this.y;
            buf[6] = this.z;
            buf[7] = 0.0;
            DoubleVector diff = DoubleVector.fromArray(VEC3_SP, buf, 0)
                    .sub(DoubleVector.fromArray(VEC3_SP, buf, 4));
            return diff.mul(diff).reduceLanes(VectorOperators.ADD, MASK_XYZ);
        }
        double dx = other.x - this.x;
        double dy = other.y - this.y;
        double dz = other.z - this.z;
        return Math.fma(dx, dx, Math.fma(dy, dy, dz * dz));
    }

    /**
     * @author JingZero
     * @reason Adaptive 256/128-bit Vector API component-wise multiply
     */
    @Overwrite(aliases = {"m_82559_"})
    public Vec3 multiply(Vec3 factor) {
        if (USE_4_LANE) {
            double[] buf = SCRATCH.get();
            buf[0] = this.x;
            buf[1] = this.y;
            buf[2] = this.z;
            buf[3] = 0.0;
            buf[4] = factor.x;
            buf[5] = factor.y;
            buf[6] = factor.z;
            buf[7] = 0.0;
            DoubleVector.fromArray(VEC3_SP, buf, 0)
                    .mul(DoubleVector.fromArray(VEC3_SP, buf, 4))
                    .intoArray(buf, 8);
            return new Vec3(buf[8], buf[9], buf[10]);
        }
        return new Vec3(this.x * factor.x, this.y * factor.y, this.z * factor.z);
    }
}
