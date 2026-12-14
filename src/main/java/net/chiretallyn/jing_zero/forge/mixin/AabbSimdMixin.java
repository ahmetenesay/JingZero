package net.chiretallyn.jing_zero.forge.mixin;

import jdk.incubator.vector.DoubleVector;
import jdk.incubator.vector.VectorMask;
import jdk.incubator.vector.VectorOperators;
import jdk.incubator.vector.VectorSpecies;
import net.chiretallyn.jing_zero.math.AdaptiveVectorLaneSelector;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;

/**
 * Adaptive-Width Java Vector API ({@code jdk.incubator.vector}) Mixin for {@link AABB}.
 * <p>
 * Accelerates 3D bounding-box intersection and Arvo squared-distance queries using
 * {@link AdaptiveVectorLaneSelector#DOUBLE_SPECIES_VEC3} (256-bit YMM on AVX2+, 128-bit fallback,
 * never wasting 512-bit ZMM registers on 3-axis bounds).
 */
@Mixin(value = AABB.class, remap = false)
public abstract class AabbSimdMixin {

    private static final VectorSpecies<Double> VEC3_SP = AdaptiveVectorLaneSelector.DOUBLE_SPECIES_VEC3;
    private static final boolean USE_4_LANE = VEC3_SP.length() >= 4;
    private static final VectorMask<Double> MASK_XYZ = USE_4_LANE
            ? VectorMask.fromValues(VEC3_SP, true, true, true, false)
            : null;
    private static final DoubleVector V_ZERO = USE_4_LANE ? DoubleVector.zero(VEC3_SP) : null;
    private static final ThreadLocal<double[]> SCRATCH = ThreadLocal.withInitial(() -> new double[16]);

    @Shadow(aliases = {"f_82288_"})
    @Final
    public double minX;
    @Shadow(aliases = {"f_82289_"})
    @Final
    public double minY;
    @Shadow(aliases = {"f_82290_"})
    @Final
    public double minZ;
    @Shadow(aliases = {"f_82291_"})
    @Final
    public double maxX;
    @Shadow(aliases = {"f_82292_"})
    @Final
    public double maxY;
    @Shadow(aliases = {"f_82293_"})
    @Final
    public double maxZ;

    /**
     * @author JingZero
     * @reason Adaptive 256/128-bit Vector API branchless 3-axis AABB overlap test
     */
    @Overwrite(aliases = {"m_82314_"})
    public boolean intersects(double oMinX, double oMinY, double oMinZ, double oMaxX, double oMaxY, double oMaxZ) {
        if (USE_4_LANE) {
            double[] buf = SCRATCH.get();
            buf[0] = this.minX;
            buf[1] = this.minY;
            buf[2] = this.minZ;
            buf[3] = 0.0;
            buf[4] = this.maxX;
            buf[5] = this.maxY;
            buf[6] = this.maxZ;
            buf[7] = 1.0;
            buf[8] = oMinX;
            buf[9] = oMinY;
            buf[10] = oMinZ;
            buf[11] = 0.0;
            buf[12] = oMaxX;
            buf[13] = oMaxY;
            buf[14] = oMaxZ;
            buf[15] = 1.0;
            DoubleVector vMinA = DoubleVector.fromArray(VEC3_SP, buf, 0);
            DoubleVector vMaxA = DoubleVector.fromArray(VEC3_SP, buf, 4);
            DoubleVector vMinB = DoubleVector.fromArray(VEC3_SP, buf, 8);
            DoubleVector vMaxB = DoubleVector.fromArray(VEC3_SP, buf, 12);
            // (minA < maxB) && (minB < maxA) across lanes 0..2; lane 3 is (0<1)&&(0<1) == true
            return vMinA.lt(vMaxB).and(vMinB.lt(vMaxA)).allTrue();
        }
        return this.minX < oMaxX && this.maxX > oMinX
                && this.minY < oMaxY && this.maxY > oMinY
                && this.minZ < oMaxZ && this.maxZ > oMinZ;
    }

    /**
     * @author JingZero
     * @reason Adaptive 256/128-bit Vector API Arvo box-to-point squared distance
     */
    @Overwrite(aliases = {"m_272282_"})
    public double distanceToSqr(Vec3 vec) {
        if (USE_4_LANE) {
            double[] buf = SCRATCH.get();
            buf[0] = this.minX;
            buf[1] = this.minY;
            buf[2] = this.minZ;
            buf[3] = 0.0;
            buf[4] = this.maxX;
            buf[5] = this.maxY;
            buf[6] = this.maxZ;
            buf[7] = 0.0;
            buf[8] = vec.x;
            buf[9] = vec.y;
            buf[10] = vec.z;
            buf[11] = 0.0;
            DoubleVector vMin = DoubleVector.fromArray(VEC3_SP, buf, 0);
            DoubleVector vMax = DoubleVector.fromArray(VEC3_SP, buf, 4);
            DoubleVector vP = DoubleVector.fromArray(VEC3_SP, buf, 8);
            DoubleVector d = V_ZERO.max(vMin.sub(vP)).max(vP.sub(vMax));
            return d.mul(d).reduceLanes(VectorOperators.ADD, MASK_XYZ);
        }
        double dx = Math.max(Math.max(this.minX - vec.x, vec.x - this.maxX), 0.0);
        double dy = Math.max(Math.max(this.minY - vec.y, vec.y - this.maxY), 0.0);
        double dz = Math.max(Math.max(this.minZ - vec.z, vec.z - this.maxZ), 0.0);
        return Math.fma(dx, dx, Math.fma(dy, dy, dz * dz));
    }
}
